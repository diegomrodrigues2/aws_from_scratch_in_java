# Design Document — DynamoDB Integration & Functional Test Suite

## Overview

This document describes the design for a comprehensive integration and functional test suite that validates the full DynamoDB-Like Key-Value Store stack end-to-end. The suite is implemented in Java using JUnit 5 and jqwik, organized under the package `com.mycloud.dynamodb.integration`.

The suite exercises every layer of the stack: Java Control Plane → GAC → MetadataService → WritePipeline/ReadPipeline → GrpcStorageNodeAdapter → C++ StorageNode running as a finch container launched via `com.mycloud.compute.ComputeServiceFactory` with `ContainerVMMProviderFactory`. Direct finch CLI calls from test code are strictly prohibited.

Key design goals:
- Full battery completes in < 30 minutes; smoke subset in < 5 minutes
- Complete test isolation via UUID-suffixed table names and `@AfterEach` cleanup
- All storage nodes managed exclusively through the compute module
- Property-based tests via jqwik with minimum 100 iterations each
- Actionable failure messages including container logs on failure

---

## Architecture

```mermaid
graph TD
    subgraph Test Layer
        TC[TestClusterManager]
        TH[Test Helper Utilities]
        PT[Property Tests - jqwik]
        IT[Integration Tests - JUnit 5]
    end

    subgraph Infrastructure Helpers
        CHP[ClusterHealthPoller]
        SCH[StreamConsumerHelper]
        TD2[ThrottleDriver]
        CTD[ConcurrentTestDriver]
        PKG[PartitionKeyGenerator]
    end

    subgraph Compute Module
        CSF[ComputeServiceFactory]
        CVMM[ContainerVMMProviderFactory]
        FC[finch containers]
    end

    subgraph Control Plane
        AG[API Gateway / RequestRouter]
        GAC[Global Admission Control]
        MS[MetadataService]
        WP[WritePipeline - Multi-Paxos]
        RP[ReadPipeline]
        GRPC[GrpcStorageNodeAdapter]
    end

    subgraph Storage
        SN1[StorageNode 1 - AZ-a]
        SN2[StorageNode 2 - AZ-b]
        SN3[StorageNode 3 - AZ-c]
    end

    TC --> CSF
    CSF --> CVMM
    CVMM --> FC
    FC --> SN1
    FC --> SN2
    FC --> SN3

    IT --> TC
    PT --> TC
    TH --> CHP
    TH --> SCH
    TH --> TD2
    TH --> CTD
    TH --> PKG

    IT --> AG
    PT --> AG
    AG --> GAC
    GAC --> MS
    MS --> WP
    MS --> RP
    WP --> GRPC
    RP --> GRPC
    GRPC --> SN1
    GRPC --> SN2
    GRPC --> SN3
```

### Test Execution Flow

```mermaid
sequenceDiagram
    participant T as Test
    participant TCM as TestClusterManager
    participant CSF as ComputeServiceFactory
    participant CHP as ClusterHealthPoller
    participant CP as ControlPlane

    T->>TCM: @BeforeAll startCluster(3)
    TCM->>CSF: runInstances(storageNodeSpec) x3
    CSF-->>TCM: [instanceId1, instanceId2, instanceId3]
    TCM->>CHP: waitForHealthy(instances, 60s)
    CHP->>CP: GetStatus(nodeId) [poll]
    CP-->>CHP: NodeHealth.HEALTHY
    CHP-->>TCM: all healthy
    TCM-->>T: cluster ready

    T->>CP: CreateTable / PutItem / etc.
    CP-->>T: response

    T->>TCM: @AfterAll teardown()
    TCM->>CSF: terminateVM(instanceId) x3
    TCM->>TCM: verify finch ps -a (no orphans)
```

---

## Components and Interfaces

### TestClusterManager

Central lifecycle manager for the test cluster. Wraps `ComputeServiceFactory`, `ContainerVMMProviderFactory`, and `DynamoDBServiceContext`.

```java
public class TestClusterManager {
    // Starts N StorageNodeInstances via compute module, waits for HEALTHY
    public void startCluster(int nodeCount);

    // Terminates all instances, verifies no orphaned containers
    public void teardown();

    // Terminates one node and launches a replacement; used by crash/failover tests
    public String replaceNode(String instanceId);

    // Returns the DynamoDB client connected to the Control Plane
    public DynamoDBClient client();

    // Returns all active instance IDs
    public List<String> instanceIds();
}
```

**Cluster startup sequence:**
1. Instantiate `ComputeServiceFactory` with `ContainerVMMProviderFactory`
2. Call `runInstances` for each node, passing `NODE_ID`, `PORT`, `DATA_DIR`, `AZ` env vars
3. Register each node in Service Discovery
4. Poll `GetStatus` gRPC via `ClusterHealthPoller` until `NodeHealth.HEALTHY` or 60s timeout
5. Initialize `DynamoDBServiceContext` pointing at the cluster

### ClusterHealthPoller

Polls `GetStatus` gRPC on each node until all report `NodeHealth.HEALTHY` or a timeout elapses.

```java
public class ClusterHealthPoller {
    // Blocks until all nodes are HEALTHY or throws with last known status per node
    public void waitForHealthy(List<String> instanceIds, Duration timeout);

    // Blocks until a single node reaches a target health state
    public void waitForState(String instanceId, NodeHealth target, Duration timeout);
}
```

### StreamConsumerHelper

Wraps `GetShardIterator` + `GetRecords` polling to consume stream records in tests.

```java
public class StreamConsumerHelper {
    // Polls until expectedCount records are received or timeout elapses
    public List<StreamRecord> consume(String streamArn, int expectedCount, Duration timeout);

    // Returns records filtered by eventType
    public List<StreamRecord> consumeByType(String streamArn, StreamEventType type, Duration timeout);
}
```

### ThrottleDriver

Submits requests at a controlled rate to trigger GAC throttling behavior.

```java
public class ThrottleDriver {
    // Submits writes at requestsPerSecond rate for durationSeconds
    // Returns counts of successes and ProvisionedThroughputExceededException
    public ThrottleResult drive(DynamoDBClient client, String tableName,
                                 int requestsPerSecond, int durationSeconds);
}
```

### ConcurrentTestDriver

Manages thread pools for multi-threaded stress tests.

```java
public class ConcurrentTestDriver {
    // Runs taskFactory.get() on threadCount threads, each executing iterationsPerThread times
    // Collects all exceptions; fails if any unexpected exception occurs
    public ConcurrentResult run(int threadCount, int iterationsPerThread,
                                 Supplier<Runnable> taskFactory);
}
```

### PartitionKeyGenerator

Generates partition keys with controlled hash distribution to target specific partitions or spread load.

```java
public class PartitionKeyGenerator {
    // Generates keys that hash to the same partition
    public List<String> samePartition(int count);

    // Generates keys spread across all partitions
    public List<String> distributed(int count);

    // Generates keys that will trigger a hot-partition scenario
    public List<String> hotPartition(int count, double hotFraction);
}
```

### Test Base Classes

```java
// Base for all integration tests — handles table name generation and cleanup
@TestInstance(Lifecycle.PER_CLASS)
public abstract class BaseIntegrationTest {
    protected TestClusterManager cluster;
    protected DynamoDBClient client;

    // Generates a unique table name: <prefix>-<UUID>
    protected String uniqueTableName(String prefix);

    @AfterEach
    void cleanup(); // deletes all tables created in this test
}

// Base for property tests — adds jqwik configuration
public abstract class BasePropertyTest extends BaseIntegrationTest {
    // Shared Arbitrary providers for domain objects
}
```

---

## Data Models

### Test Configuration

```java
public record ClusterConfig(
    int nodeCount,           // 1, 3, or 5
    Duration healthTimeout,  // default 60s
    Duration gsiPropagationTimeout, // default 5s
    String baseImageTag,     // finch image for StorageNode
    Map<String, String> extraEnvVars
) {}
```

### Test Result Types

```java
public record ThrottleResult(
    int successCount,
    int throttledCount,
    Duration elapsed
) {}

public record ConcurrentResult(
    int successCount,
    int failureCount,
    List<Throwable> exceptions
) {}
```

### jqwik Arbitrary Providers

Custom `Arbitrary` providers for domain objects used in property tests:

| Provider | Generates |
|---|---|
| `TableDefinitionArbitrary` | Valid `TableDefinition` with key schema, throughput, optional LSI/GSI |
| `ItemArbitrary` | Valid `Item` with primary key + 0–25 attributes, sizes up to 400KB |
| `WALEntryArbitrary` | Valid `WALEntry` with LSN, operation type, payload |
| `PartitionMapArbitrary` | Valid `PartitionMap` with 1–64 partitions, disjoint key ranges |
| `TokenBucketStateArbitrary` | Valid `TokenBucketState` with capacity, tokens, refill rate |
| `StreamRecordArbitrary` | Valid `StreamRecord` for all 4 StreamViewTypes |
| `StorageNodeStatusArbitrary` | Valid `StorageNodeStatus` with health, LSN, AZ |
| `ConditionExpressionArbitrary` | Valid condition expressions (attribute_exists, comparisons) |

### Test Cluster State

```java
public record TestClusterState(
    List<StorageNodeInstance> nodes,
    Map<String, String> tableNames,   // logical name → actual UUID-suffixed name
    String controlPlaneEndpoint
) {}
```

---

## Correctness Properties

*A property is a characteristic or behavior that should hold true across all valid executions of a system — essentially, a formal statement about what the system should do. Properties serve as the bridge between human-readable specifications and machine-verifiable correctness guarantees.*

