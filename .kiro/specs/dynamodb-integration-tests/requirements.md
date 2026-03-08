# Requirements Document — DynamoDB Integration & Functional Test Suite

## Introduction

This document defines the requirements for a comprehensive integration and functional test suite that validates the full DynamoDB-Like Key-Value Store stack end-to-end. The test suite exercises every feature of the system by driving real requests through the Java Control Plane (`com.mycloud.dynamodb`), which routes them to C++ StorageNodes running as compute instances launched via the `com.mycloud.compute` module using the `ContainerVMMProvider` (finch runtime).

The test suite is the authoritative correctness oracle for the entire distributed system. It validates not only happy-path behavior but also failure modes, consistency guarantees, admission control, auto-scaling, crash recovery, and concurrent access patterns. All storage nodes MUST be launched as compute instances via `com.mycloud.compute.ComputeServiceFactory` configured with `ContainerVMMProviderFactory` — direct container management (e.g., calling finch CLI directly from tests) is prohibited.

The test suite is implemented in Java using JUnit 5 and jqwik for property-based tests. Container lifecycle is managed exclusively through the compute module. The suite is organized into test groups that can be run independently or as a full regression battery.

## Glossary

- **TestSuite**: The complete collection of integration and functional tests defined in this document
- **FullStackTest**: A test that exercises the complete path from client API call through Control Plane to C++ StorageNode and back
- **ComputeModule**: The `com.mycloud.compute` module used to launch StorageNodes as compute instances via `ContainerVMMProviderFactory`
- **StorageNodeInstance**: A C++ StorageNode process running inside a finch container launched as a compute instance via the ComputeModule
- **TestCluster**: The set of StorageNodeInstances and Control Plane components started for a test scenario
- **TestTable**: A DynamoDB table created within a test for the purpose of exercising specific functionality
- **TestItem**: An item inserted into a TestTable during a test scenario
- **PartitionKeyGenerator**: A test utility that generates PartitionKey values with controlled hash distribution
- **SortKeyRange**: An inclusive interval of sort key values used in Query and RangeScan operations
- **ConsistencyMode**: Either STRONG (ConsistentRead=true, routed to leader) or EVENTUAL (ConsistentRead=false, routed to any replica)
- **ThrottleScenario**: A test scenario that deliberately exceeds provisioned throughput to validate GAC behavior
- **CrashScenario**: A test scenario that terminates a StorageNodeInstance mid-operation to validate crash recovery
- **FailoverScenario**: A test scenario that kills the leader of a ReplicationGroup to validate leader election and failover
- **SplitScenario**: A test scenario that drives a partition past its size or throughput threshold to trigger auto-split
- **StreamConsumer**: A test component that reads StreamRecords from a DynamoDBStream shard
- **TransactionScenario**: A test scenario that executes TransactWriteItems or TransactGetItems across multiple partitions
- **PropertyTest**: A jqwik-based test that verifies a correctness property over a large space of generated inputs
- **RoundTripProperty**: A PropertyTest that verifies serialize→deserialize (or write→read) produces an equivalent object
- **IdempotenceProperty**: A PropertyTest that verifies applying an operation twice produces the same result as applying it once
- **MonotonicityProperty**: A PropertyTest that verifies LSNs and sequence numbers are strictly increasing

---

## Requirements

### Requirement 1: Test Infrastructure — Cluster Bootstrap via Compute Module

**User Story:** As a test engineer, I want a reusable test infrastructure that boots a full TestCluster using the compute module, so that every integration test runs against a realistic stack with StorageNodes launched as compute instances via finch.

#### Acceptance Criteria

1. THE TestSuite SHALL launch all StorageNodeInstances exclusively via `com.mycloud.compute.ComputeServiceFactory` configured with `ContainerVMMProviderFactory`, using `finch` as the container runtime — direct finch CLI calls from test code are prohibited.
2. WHEN a TestCluster is started, THE TestSuite SHALL wait until all StorageNodeInstances report `NodeHealth.HEALTHY` via `GetStatus` gRPC before executing any test assertions.
3. THE TestSuite SHALL provide a `@BeforeAll` cluster setup that starts a minimum of 3 StorageNodeInstances in distinct simulated AvailabilityZones, forming at least one complete ReplicationGroup.
4. THE TestSuite SHALL provide a `@AfterAll` cluster teardown that terminates all StorageNodeInstances via the compute module (`terminateVM`) and verifies no finch containers remain running after teardown.
5. WHEN a StorageNodeInstance fails to reach `NodeHealth.HEALTHY` within 60 seconds of launch, THE TestSuite SHALL fail the test with a descriptive message identifying the node and its last reported health status.
6. THE TestSuite SHALL expose a `replaceNode(instanceId)` helper that terminates a StorageNodeInstance via the compute module and launches a replacement, used by crash and failover test scenarios.
7. THE TestSuite SHALL support parameterized cluster sizes (1-node, 3-node, 5-node) to enable both minimal and full-replication test scenarios.

---

### Requirement 2: Table Lifecycle — Create, Describe, Delete, State Transitions

**User Story:** As a test engineer, I want tests that validate the full table lifecycle, so that CreateTable, DescribeTable, and DeleteTable behave correctly across all state transitions.

#### Acceptance Criteria

1. WHEN a CreateTable request is submitted with a valid name, PartitionKey definition, and provisioned throughput, THE TestSuite SHALL assert that DescribeTable returns status `ACTIVE` within 30 seconds.
2. WHEN a CreateTable request is submitted with a name that already exists in the same account, THE TestSuite SHALL assert that the response is `TableAlreadyExists` and no duplicate table is created.
3. WHEN a CreateTable request is submitted with an invalid name (fewer than 3 characters, more than 255 characters, or containing illegal characters), THE TestSuite SHALL assert that the response is `ValidationException`.
4. WHEN a DeleteTable request is submitted for an `ACTIVE` table, THE TestSuite SHALL assert that the table transitions through `DELETING` and is no longer returned by DescribeTable after deletion completes.
5. WHEN a DeleteTable request is submitted for a table in `CREATING` state, THE TestSuite SHALL assert that the response is an error indicating the current state.
6. WHEN a table is created with a composite primary key (PartitionKey + SortKey), THE TestSuite SHALL assert that DescribeTable returns the correct key schema including both key attributes.
7. FOR ALL valid table names generated by the property test, THE TestSuite SHALL assert that CreateTable followed by DescribeTable followed by DeleteTable completes without error (round-trip lifecycle property).

---

### Requirement 3: Item Operations — PutItem, GetItem, DeleteItem, UpdateItem

**User Story:** As a test engineer, I want tests that validate all item CRUD operations end-to-end through the full stack, so that data written to the Control Plane is correctly stored in and retrieved from the C++ StorageNode.

#### Acceptance Criteria

1. WHEN a PutItem request is submitted with a primary key and attributes, THE TestSuite SHALL assert that a subsequent GetItem with the same primary key returns an item with identical attributes.
2. WHEN a PutItem request is submitted for a key that already exists, THE TestSuite SHALL assert that the item is replaced and GetItem returns only the new attributes.
3. WHEN a DeleteItem request is submitted for an existing item, THE TestSuite SHALL assert that a subsequent GetItem returns an empty response.
4. WHEN a DeleteItem request is submitted for a non-existent item, THE TestSuite SHALL assert that the response is success with no error.
5. WHEN an UpdateItem request is submitted with an update expression that modifies specific attributes, THE TestSuite SHALL assert that GetItem returns the item with only the targeted attributes changed and all other attributes preserved.
6. WHEN a PutItem request is submitted with an item whose total size exceeds 400KB, THE TestSuite SHALL assert that the response is `ValidationException` and no item is stored.
7. FOR ALL items generated by the property test with valid primary keys and attribute maps, THE TestSuite SHALL assert that PutItem followed by GetItem returns an equivalent item (round-trip property).
8. FOR ALL sequences of PutItem operations on the same key, THE TestSuite SHALL assert that GetItem always returns the value from the most recent PutItem (last-write-wins property).

---

### Requirement 4: Query Operations with Sort Key Ranges

**User Story:** As a test engineer, I want tests that validate Query operations with sort key conditions, so that range scans return correctly ordered and filtered results from the C++ StorageNode B-Tree.

#### Acceptance Criteria

1. WHEN a Query request is submitted with a PartitionKey and no SortKey condition, THE TestSuite SHALL assert that all items with that PartitionKey are returned, ordered by SortKey ascending.
2. WHEN a Query request is submitted with a PartitionKey and a SortKey begins-with condition, THE TestSuite SHALL assert that only items whose SortKey starts with the specified prefix are returned.
3. WHEN a Query request is submitted with a PartitionKey and a SortKey between condition, THE TestSuite SHALL assert that only items within the inclusive range are returned, ordered by SortKey ascending.
4. WHEN a Query request is submitted with a PartitionKey that has no items, THE TestSuite SHALL assert that an empty result set is returned without error.
5. WHEN a Query request is submitted with a ProjectionExpression, THE TestSuite SHALL assert that only the projected attributes are present in each returned item.
6. FOR ALL sets of items inserted under the same PartitionKey, THE TestSuite SHALL assert that Query returns exactly the same set of items regardless of insertion order (order-independence property).
7. FOR ALL SortKeyRange values, THE TestSuite SHALL assert that the count of items returned by a range Query is less than or equal to the total count of items under that PartitionKey (metamorphic property).

---

### Requirement 5: Consistency Modes — Strong vs. Eventual Reads

**User Story:** As a test engineer, I want tests that validate strong and eventual consistency semantics, so that ConsistentRead=true always returns the latest committed value and reads are routed to the correct replica.

#### Acceptance Criteria

1. WHEN a PutItem is executed and immediately followed by a GetItem with ConsistentRead=true, THE TestSuite SHALL assert that the returned item reflects the just-written value (linearizability).
2. WHEN a GetItem is executed with ConsistentRead=true, THE TestSuite SHALL assert via metrics or tracing that the request was routed exclusively to the partition leader.
3. WHEN a GetItem is executed with ConsistentRead=false, THE TestSuite SHALL assert that the request may be served by any healthy replica in the ReplicationGroup.
4. WHEN a leader's lease expires and a new leader is elected, THE TestSuite SHALL assert that ConsistentRead=true requests are rejected by the old leader and successfully served by the new leader after failover completes.
5. WHEN a write is committed (quorum of 2/3 replicas acknowledged), THE TestSuite SHALL assert that a subsequent ConsistentRead returns the committed value even if one replica is temporarily unavailable.
6. FOR ALL sequences of writes followed by ConsistentRead on the same key, THE TestSuite SHALL assert that the read never returns a value older than the most recently committed write (monotonic read property).

---

### Requirement 6: Conditional Writes (Compare-and-Set)

**User Story:** As a test engineer, I want tests that validate ConditionalWrite semantics, so that attribute_exists, attribute_not_exists, and comparison conditions are enforced atomically.

#### Acceptance Criteria

1. WHEN a PutItem with a condition `attribute_not_exists(pk)` is submitted for a key that does not exist, THE TestSuite SHALL assert that the item is created successfully.
2. WHEN a PutItem with a condition `attribute_not_exists(pk)` is submitted for a key that already exists, THE TestSuite SHALL assert that the response is `ConditionalCheckFailedException` and the existing item is unchanged.
3. WHEN an UpdateItem with a condition `attribute_exists(pk)` is submitted for an existing item, THE TestSuite SHALL assert that the update is applied.
4. WHEN a DeleteItem with a condition comparing an attribute value is submitted and the condition is not satisfied, THE TestSuite SHALL assert that the response is `ConditionalCheckFailedException` and the item is not deleted.
5. WHEN two concurrent PutItem requests with `attribute_not_exists(pk)` are submitted for the same key simultaneously, THE TestSuite SHALL assert that exactly one succeeds and the other returns `ConditionalCheckFailedException` (mutual exclusion property).
6. FOR ALL pairs of (item state, condition expression) generated by the property test, THE TestSuite SHALL assert that the outcome (success or ConditionalCheckFailedException) is consistent with evaluating the condition against the item state (model-based property).

---

### Requirement 7: Local Secondary Index (LSI) — Synchronous Consistency

**User Story:** As a test engineer, I want tests that validate LSI behavior, so that writes to the base table are immediately reflected in LSI queries with both strong and eventual consistency.

#### Acceptance Criteria

1. WHEN a table is created with an LSI definition, THE TestSuite SHALL assert that DescribeTable returns the LSI definition with correct key schema and projection type.
2. WHEN a PutItem is executed on the base table, THE TestSuite SHALL assert that an immediate Query on the LSI with ConsistentRead=true returns the item indexed by the LSI sort key.
3. WHEN a DeleteItem is executed on the base table, THE TestSuite SHALL assert that a subsequent Query on the LSI no longer returns the deleted item.
4. WHEN a Query is executed on an LSI with ConsistentRead=true, THE TestSuite SHALL assert that the result is consistent with the current state of the base table (strong consistency guarantee for LSI).
5. WHEN a Query is executed on an LSI with projection type KEYS_ONLY, THE TestSuite SHALL assert that returned items contain only the primary key and LSI key attributes.
6. WHEN writes cause an item collection to exceed 10GB, THE TestSuite SHALL assert that the write is rejected with `ItemCollectionSizeLimitExceededException`.
7. FOR ALL items written to the base table, THE TestSuite SHALL assert that the item is queryable via the LSI using its LSI sort key value (index completeness property).

---

### Requirement 8: Global Secondary Index (GSI) — Asynchronous CDC Propagation

**User Story:** As a test engineer, I want tests that validate GSI behavior, so that writes to the base table are eventually propagated to the GSI via the CDCPipeline and GSI queries return correct results.

#### Acceptance Criteria

1. WHEN a table is created with a GSI definition, THE TestSuite SHALL assert that DescribeTable returns the GSI with its own provisioned throughput and key schema.
2. WHEN a PutItem is executed on the base table, THE TestSuite SHALL assert that within a configurable propagation timeout (default: 5 seconds), a Query on the GSI returns the item indexed by the GSI partition key.
3. WHEN a DeleteItem is executed on the base table, THE TestSuite SHALL assert that within the propagation timeout, a Query on the GSI no longer returns the deleted item.
4. WHEN a Query is submitted on a GSI with ConsistentRead=true, THE TestSuite SHALL assert that the response is an error indicating strong consistency is not supported on GSI.
5. WHEN the CDCPipeline propagates a batch of writes to the GSI, THE TestSuite SHALL assert that the GSI reflects all writes in the batch after propagation completes (eventual completeness property).
6. FOR ALL items written to the base table that contain the GSI partition key attribute, THE TestSuite SHALL assert that the item eventually appears in GSI query results (CDC delivery property).
7. FOR ALL items written to the base table that do not contain the GSI partition key attribute, THE TestSuite SHALL assert that the item never appears in GSI query results (sparse index property).

---

### Requirement 9: DynamoDB Streams — Enable, Write, Consume, StreamViewTypes

**User Story:** As a test engineer, I want tests that validate DynamoDB Streams end-to-end, so that every item modification generates a correctly structured StreamRecord consumable via the Streams API.

#### Acceptance Criteria

1. WHEN streams are enabled on a table, THE TestSuite SHALL assert that DescribeStream returns at least one StreamShard with status OPEN.
2. WHEN a PutItem is executed on a streams-enabled table, THE TestSuite SHALL assert that a StreamRecord with eventType INSERT appears in the corresponding StreamShard within 5 seconds.
3. WHEN an UpdateItem is executed on a streams-enabled table, THE TestSuite SHALL assert that a StreamRecord with eventType MODIFY appears, containing both the old and new item images when StreamViewType is NEW_AND_OLD_IMAGES.
4. WHEN a DeleteItem is executed on a streams-enabled table, THE TestSuite SHALL assert that a StreamRecord with eventType REMOVE appears, containing the old item image when StreamViewType is OLD_IMAGE.
5. WHEN StreamViewType is KEYS_ONLY, THE TestSuite SHALL assert that StreamRecords contain only the primary key attributes and no item images.
6. WHEN StreamViewType is NEW_IMAGE, THE TestSuite SHALL assert that StreamRecords contain only the new item image and no old image.
7. WHEN multiple items are modified in sequence, THE TestSuite SHALL assert that StreamRecords for the same item appear in the same order as the modifications (per-item ordering property).
8. WHEN a partition splits, THE TestSuite SHALL assert that the StreamShard for the original partition is closed and two child shards are opened with correct parent lineage.
9. FOR ALL StreamRecords consumed from a shard, THE TestSuite SHALL assert that sequence numbers are strictly monotonically increasing within the shard (monotonicity property).

---

### Requirement 10: Multi-Item Transactions — TransactWriteItems and TransactGetItems

**User Story:** As a test engineer, I want tests that validate multi-item transaction semantics, so that TransactWriteItems is atomic across partitions and TransactGetItems returns a serializable snapshot.

#### Acceptance Criteria

1. WHEN a TransactWriteItems request containing Put, Update, and Delete operations across multiple partitions is submitted, THE TestSuite SHALL assert that either all operations are applied or none are applied (atomicity property).
2. WHEN a TransactGetItems request is submitted for keys spanning multiple partitions, THE TestSuite SHALL assert that the returned snapshot is consistent: no item reflects a partial write from a concurrent transaction.
3. WHEN a TransactWriteItems request includes a ConditionCheck that fails, THE TestSuite SHALL assert that the entire transaction is aborted with `TransactionCanceledException` and the cancellation reasons identify the failing item.
4. WHEN two concurrent TransactWriteItems requests target overlapping items, THE TestSuite SHALL assert that exactly one succeeds and the other is aborted with `TransactionCanceledException` (serializability property).
5. WHEN a TransactWriteItems request contains more than 100 items, THE TestSuite SHALL assert that the response is `ValidationException`.
6. WHEN a TransactWriteItems request exceeds 4MB total size, THE TestSuite SHALL assert that the response is `ValidationException`.
7. WHEN a coordinator node fails mid-transaction after the prepare phase, THE TestSuite SHALL assert that the transaction is either committed or rolled back completely upon recovery — no partial state is visible (durability of abort/commit decision).
8. FOR ALL pairs of non-overlapping TransactWriteItems requests, THE TestSuite SHALL assert that both succeed regardless of execution order (confluence property).

---

### Requirement 11: Global Admission Control — Throttling and Burst Capacity

**User Story:** As a test engineer, I want tests that validate GAC token bucket behavior, so that requests are throttled when provisioned throughput is exceeded and burst capacity absorbs short spikes correctly.

#### Acceptance Criteria

1. WHEN requests are submitted at a rate exceeding the provisioned WCU of a table, THE TestSuite SHALL assert that excess requests receive `ProvisionedThroughputExceededException` and the accepted request rate does not exceed the provisioned limit.
2. WHEN requests are submitted at a rate below the provisioned throughput for 300 seconds, THE TestSuite SHALL assert that a subsequent burst of requests up to the accumulated burst capacity is accepted without throttling.
3. WHEN the provisioned throughput of a table is updated, THE TestSuite SHALL assert that the new limit takes effect within 5 seconds and subsequent requests are throttled at the new rate.
4. WHEN a table has multiple partitions and traffic is concentrated on one partition (hot partition), THE TestSuite SHALL assert that the GAC still enforces the table-level throughput limit and does not throttle based on per-partition limits alone.
5. WHEN RCU consumption is measured, THE TestSuite SHALL assert that a ConsistentRead of a 4KB item consumes exactly 1 RCU and an eventually consistent read of the same item consumes 0.5 RCU.
6. WHEN WCU consumption is measured, THE TestSuite SHALL assert that a write of a 1KB item consumes exactly 1 WCU and a write of a 2KB item consumes exactly 2 WCU.
7. FOR ALL sequences of requests that stay within provisioned throughput, THE TestSuite SHALL assert that no request is throttled (no false positives property).

---

### Requirement 12: Leader Election and Failover

**User Story:** As a test engineer, I want tests that validate leader election and failover behavior, so that the system recovers from leader failures within the SLO and never serves stale reads from a deposed leader.

#### Acceptance Criteria

1. WHEN the leader StorageNodeInstance of a ReplicationGroup is terminated via the compute module, THE TestSuite SHALL assert that a new leader is elected and begins serving writes within 15 seconds.
2. WHEN a new leader is elected, THE TestSuite SHALL assert that ConsistentRead requests are rejected by the old leader (if it recovers) until its lease expires.
3. WHEN a leader's lease expires without renewal, THE TestSuite SHALL assert that the LeaderElectionService initiates a new election and the partition does not serve writes during the election window.
4. WHEN a new leader is elected, THE TestSuite SHALL assert that the MetadataService PartitionMap is updated with the new leader and RequestRouter caches are invalidated.
5. WHEN a follower with the highest LSN is present during an election, THE TestSuite SHALL assert that it is preferred as the new leader candidate over followers with lower LSNs.
6. WHEN all replicas of a ReplicationGroup are simultaneously terminated, THE TestSuite SHALL assert that the partition is marked UNAVAILABLE and write requests return an appropriate error.
7. WHEN a previously unavailable partition recovers (replicas restarted via compute module), THE TestSuite SHALL assert that the partition returns to ACTIVE state and resumes serving requests.

---

### Requirement 13: Crash Recovery — WAL Replay and State Reconstruction

**User Story:** As a test engineer, I want tests that validate crash recovery of the C++ StorageNode, so that no committed data is lost when a container is killed and restarted as a new compute instance.

#### Acceptance Criteria

1. WHEN a StorageNodeInstance is terminated via the compute module immediately after a PutItem write is acknowledged (quorum reached), THE TestSuite SHALL assert that after the node is restarted and WAL replay completes, the written item is present in the B-Tree.
2. WHEN a StorageNodeInstance is restarted, THE TestSuite SHALL assert that it reports `NodeHealth.STARTING` during WAL replay and transitions to `NodeHealth.HEALTHY` only after recovery completes.
3. WHEN a StorageNodeInstance is restarted, THE TestSuite SHALL assert that it rejects gRPC operation requests with `UNAVAILABLE` while in `NodeHealth.STARTING` state.
4. WHEN crash recovery replays WAL entries, THE TestSuite SHALL assert that the reconstructed B-Tree state is equivalent to the state immediately before the crash for all writes whose WAL append returned success.
5. WHEN a WAL entry has a corrupted CRC32, THE TestSuite SHALL assert that the StorageNode logs a warning, skips the corrupted entry, and continues recovery with subsequent entries.
6. WHEN a Checkpoint is executed followed by a crash, THE TestSuite SHALL assert that recovery replays only WAL entries with LSN greater than the checkpoint LSN, not the full WAL.
7. FOR ALL sequences of writes followed by a simulated crash (SIGKILL via compute module terminate), THE TestSuite SHALL assert that all writes acknowledged before the crash are present after recovery (durability property).

---

### Requirement 14: Auto-Split — Size-Based and Throughput-Based

**User Story:** As a test engineer, I want tests that validate automatic partition splitting, so that partitions split correctly when size or throughput thresholds are exceeded and traffic migrates without downtime.

#### Acceptance Criteria

1. WHEN a partition's data size exceeds the configured split threshold (default: 10GB), THE TestSuite SHALL assert that AutoAdmin initiates a PartitionSplit and the PartitionMap is updated with two child partitions covering disjoint key ranges.
2. WHEN a partition's sustained throughput exceeds the configured split threshold (default: 3000 RCU/s or 1000 WCU/s), THE TestSuite SHALL assert that AutoAdmin initiates a throughput-based PartitionSplit.
3. WHEN a PartitionSplit is in progress, THE TestSuite SHALL assert that the table continues to serve reads and writes without returning errors to clients (zero-downtime split).
4. WHEN a PartitionSplit completes, THE TestSuite SHALL assert that all items previously in the parent partition are accessible via the two child partitions and no items are lost.
5. WHEN a PartitionSplit completes, THE TestSuite SHALL assert that the two child partitions together cover exactly the same key range as the parent partition (key range completeness property).
6. WHEN a PartitionSplit fails mid-execution, THE TestSuite SHALL assert that the system reverts to the original partition without data loss and the PartitionMap reflects the original state.
7. WHEN a partition splits, THE TestSuite SHALL assert that the AutoAdmin respects the cooldown period and does not initiate another split on the same partition within the configured cooldown window.

---

### Requirement 15: Log Replicas — Quorum Recovery

**User Story:** As a test engineer, I want tests that validate log replica provisioning and quorum recovery, so that a ReplicationGroup recovers write availability within the SLO when a storage replica fails.

#### Acceptance Criteria

1. WHEN one storage replica in a 3-node ReplicationGroup is terminated via the compute module, THE TestSuite SHALL assert that AutoAdmin provisions a LogReplica within 30 seconds to restore quorum.
2. WHEN a LogReplica is active, THE TestSuite SHALL assert that write operations (PutItem, UpdateItem, DeleteItem) continue to succeed with quorum acknowledgment from the two remaining storage replicas and the LogReplica.
3. WHEN a LogReplica is active, THE TestSuite SHALL assert that it is provisioned in a different simulated AvailabilityZone from the two remaining healthy storage replicas.
4. WHEN a LogReplica is active, THE TestSuite SHALL assert that AutoAdmin concurrently rebuilds a full storage replica to replace the failed one.
5. WHEN the full storage replica rebuild completes and synchronizes, THE TestSuite SHALL assert that the LogReplica is removed from the ReplicationGroup and the MetadataService reflects a 3-node group again.
6. WHEN a LogReplica is active, THE TestSuite SHALL assert that it does not serve read requests — reads are served only by storage replicas.
7. FOR ALL write operations submitted while a LogReplica is the quorum-completing member, THE TestSuite SHALL assert that those writes are durable and readable after the LogReplica is removed and the full replica takes over.

---

### Requirement 16: StorageNode Lifecycle via Compute Module

**User Story:** As a test engineer, I want tests that validate the full StorageNode lifecycle managed through the compute module, so that launch, health monitoring, and replacement all work correctly via ContainerVMMProvider and finch.

#### Acceptance Criteria

1. WHEN `StorageNodeManager` launches a StorageNodeInstance, THE TestSuite SHALL assert that the underlying compute operation uses `RunInstances` via `ComputeServiceFactory` configured with `ContainerVMMProviderFactory`, resulting in a finch container running the C++ StorageEngine.
2. WHEN a StorageNodeInstance is launched, THE TestSuite SHALL assert that it is registered in the Service Discovery (`com.mycloud.discovery`) with its nodeId, host, port, and AZ.
3. WHEN a StorageNodeInstance is launched, THE TestSuite SHALL assert that the container is started with the correct environment variables: `NODE_ID`, `PORT`, `DATA_DIR`, and optionally `ENCRYPTION_KEY`.
4. WHEN `StorageNodeManager` detects an unhealthy StorageNodeInstance via periodic health checks, THE TestSuite SHALL assert that it terminates the instance via the compute module and launches a replacement.
5. WHEN a StorageNodeInstance is terminated, THE TestSuite SHALL assert that it is deregistered from Service Discovery.
6. WHEN a replacement StorageNodeInstance is launched, THE TestSuite SHALL assert that it joins the ReplicationGroup and begins WAL catch-up from the current leader.
7. WHEN `terminateVM` is called on a StorageNodeInstance via the compute module, THE TestSuite SHALL assert that the finch container is removed and no orphaned containers remain (verified via `finch ps -a`).

---

### Requirement 17: Write Pipeline — Multi-Paxos Quorum WAL Commit

**User Story:** As a test engineer, I want tests that validate the Multi-Paxos write pipeline, so that writes are only acknowledged after quorum commit and LSN ordering is maintained across all replicas.

#### Acceptance Criteria

1. WHEN a PutItem is submitted, THE TestSuite SHALL assert that the write is not acknowledged until at least 2 of 3 replicas have persisted the WAL entry (quorum commit).
2. WHEN one replica is artificially delayed (via network simulation or compute module pause), THE TestSuite SHALL assert that writes still succeed as long as the remaining 2 replicas form a quorum.
3. WHEN two replicas are simultaneously unavailable, THE TestSuite SHALL assert that write operations return a retryable error indicating quorum cannot be reached.
4. WHEN a write is committed, THE TestSuite SHALL assert that all replicas that were part of the quorum have the WAL entry with the same LSN and identical content.
5. FOR ALL sequences of writes to the same partition, THE TestSuite SHALL assert that LSNs are strictly monotonically increasing across all replicas (LSN monotonicity property).
6. FOR ALL WAL entries written and read back via `readWAL`, THE TestSuite SHALL assert that the content is identical to what was written (WAL round-trip property).
7. WHEN a write times out before quorum is reached, THE TestSuite SHALL assert that the error is classified as retryable and the item is not partially visible to readers.

---

### Requirement 18: Concurrent Operations — Multi-Threaded Stress

**User Story:** As a test engineer, I want multi-threaded stress tests that exercise the system under concurrent load, so that race conditions, deadlocks, and data corruption are detected under realistic concurrency.

#### Acceptance Criteria

1. WHEN 50 concurrent threads each execute 100 PutItem operations on distinct keys, THE TestSuite SHALL assert that all 5000 items are present and correct after all threads complete (no lost writes under concurrency).
2. WHEN 50 concurrent threads each execute interleaved PutItem and GetItem operations on a shared set of keys, THE TestSuite SHALL assert that no GetItem ever returns a partially written item (no torn reads).
3. WHEN 20 concurrent threads each execute ConditionalWrite (attribute_not_exists) on the same key, THE TestSuite SHALL assert that exactly one thread succeeds and all others receive `ConditionalCheckFailedException`.
4. WHEN 10 concurrent threads each submit a TransactWriteItems touching overlapping items, THE TestSuite SHALL assert that all committed transactions are serializable and no data corruption occurs.
5. WHEN concurrent reads and writes are executed on the same partition during a PartitionSplit, THE TestSuite SHALL assert that no request returns an error due to the split and all data remains accessible.
6. WHEN concurrent writes are executed while a leader failover is in progress, THE TestSuite SHALL assert that writes either succeed or return a retryable error — no write is silently lost.
7. FOR ALL concurrent write workloads, THE TestSuite SHALL assert that the final state of the table is equivalent to some valid serial execution of the same operations (serializability invariant).

---

### Requirement 19: Error Scenarios — Node Failures, Invalid Operations, Edge Cases

**User Story:** As a test engineer, I want tests that validate system behavior under error conditions, so that failures are handled gracefully, errors are correctly classified, and the system never enters a corrupt state.

#### Acceptance Criteria

1. WHEN a GetItem is submitted for a table that does not exist, THE TestSuite SHALL assert that the response is `ResourceNotFoundException`.
2. WHEN a PutItem is submitted with a missing required primary key attribute, THE TestSuite SHALL assert that the response is `ValidationException` with a message identifying the missing attribute.
3. WHEN a StorageNodeInstance becomes unreachable mid-request (terminated via compute module), THE TestSuite SHALL assert that the Control Plane retries on a healthy replica and the client receives either a successful response or a retryable error — never a silent failure.
4. WHEN a gRPC call from `GrpcStorageNodeAdapter` to a StorageNode exceeds the 5-second deadline, THE TestSuite SHALL assert that the adapter throws a retryable exception and the operation is not applied twice on retry.
5. WHEN a Query is submitted with an invalid FilterExpression syntax, THE TestSuite SHALL assert that the response is `ValidationException` before any storage access occurs.
6. WHEN a TransactWriteItems request contains duplicate items (same primary key appearing twice), THE TestSuite SHALL assert that the response is `ValidationException`.
7. WHEN a StorageNode reports `NodeHealth.UNHEALTHY` via GetStatus, THE TestSuite SHALL assert that the RequestRouter stops routing requests to that node within the health check interval.
8. WHEN a WAL entry with a corrupted CRC32 is encountered during normal operation (not crash recovery), THE TestSuite SHALL assert that the StorageNode returns `DATA_LOSS` gRPC status and the Control Plane marks the replica as unhealthy.

---

### Requirement 20: Serializer/Parser Round-Trip Properties

**User Story:** As a test engineer, I want property-based round-trip tests for every serializer/parser pair in the system, so that no data is lost or corrupted during serialization across the Java Control Plane and gRPC boundary.

#### Acceptance Criteria

1. FOR ALL valid `TableDefinition` objects generated by jqwik, THE TestSuite SHALL assert that `TableDefinitionSerializer.serialize` followed by `TableDefinitionParser.parse` produces an equivalent object (round-trip property).
2. FOR ALL valid `PartitionMap` objects generated by jqwik, THE TestSuite SHALL assert that `PartitionMapSerializer.serialize` followed by `PartitionMapParser.parse` produces an equivalent object (round-trip property).
3. FOR ALL valid `WALEntry` objects generated by jqwik, THE TestSuite SHALL assert that `WALEntrySerializer.serialize` followed by `WALEntryParser.parse` produces an equivalent object (round-trip property).
4. FOR ALL valid `Item` objects generated by jqwik, THE TestSuite SHALL assert that `ItemSerializer.serialize` followed by `ItemParser.parse` produces an equivalent object (round-trip property).
5. FOR ALL valid `TokenBucketState` objects generated by jqwik, THE TestSuite SHALL assert that `TokenBucketStateSerializer.serialize` followed by `TokenBucketStateParser.parse` produces an equivalent object (round-trip property).
6. FOR ALL valid `StreamRecord` objects generated by jqwik, THE TestSuite SHALL assert that `StreamRecordSerializer.serialize` followed by `StreamRecordParser.parse` produces an equivalent object (round-trip property).
7. FOR ALL valid `WALEntry` objects generated by jqwik, THE TestSuite SHALL assert that converting to Protobuf and back to Java via `GrpcStorageNodeAdapter` produces an equivalent object (cross-language round-trip property).
8. FOR ALL valid `StorageNodeStatus` objects generated by jqwik, THE TestSuite SHALL assert that `StorageNodeStatusSerializer.serialize` followed by `StorageNodeStatusParser.parse` produces an equivalent object (round-trip property).

---

### Requirement 21: End-to-End Full Stack Validation

**User Story:** As a test engineer, I want a comprehensive end-to-end test that exercises every layer of the stack in a single scenario, so that integration between all components is validated as a whole.

#### Acceptance Criteria

1. THE TestSuite SHALL include a full-stack scenario that executes in sequence: CreateTable → PutItem → GetItem (strong) → UpdateItem → Query → DeleteItem → DescribeTable → DeleteTable, asserting correct behavior at each step with requests flowing through API Gateway → RequestRouter → GAC → MetadataService → WritePipeline/ReadPipeline → GrpcStorageNodeAdapter → C++ StorageNode running as a compute instance.
2. THE TestSuite SHALL include a full-stack scenario that creates a table with one LSI and one GSI, writes 100 items, queries via base table, LSI, and GSI, and asserts consistent results across all three access patterns.
3. THE TestSuite SHALL include a full-stack scenario that enables DynamoDB Streams, writes 50 items, and asserts that 50 StreamRecords with correct content are consumable from the stream shards.
4. THE TestSuite SHALL include a full-stack scenario that executes a TransactWriteItems across 3 partitions, kills one StorageNodeInstance mid-transaction, and asserts that the transaction is either fully committed or fully aborted after recovery.
5. THE TestSuite SHALL include a full-stack scenario that drives a partition to auto-split by writing items until the size threshold is exceeded, then asserts that all items remain accessible and the PartitionMap reflects two child partitions.
6. THE TestSuite SHALL include a full-stack scenario that kills the leader, waits for failover, submits writes during the election window (expecting retryable errors), then asserts all acknowledged writes are durable after the new leader is established.
7. WHEN the full-stack end-to-end scenario completes, THE TestSuite SHALL assert that no finch containers are left running beyond the expected TestCluster nodes (no resource leaks).

---

## Non-Functional Requirements

### Requirement NF-1: Test Execution Time

**User Story:** As a developer, I want the integration test suite to complete within a reasonable time, so that it can be run as part of a CI pipeline without blocking development.

#### Acceptance Criteria

1. THE TestSuite SHALL complete the full battery (all 21 requirement groups) in less than 30 minutes on a standard development machine with finch available.
2. THE TestSuite SHALL complete the smoke subset (Requirements 1–5, 21) in less than 5 minutes, suitable for pre-commit validation.
3. WHEN individual test scenarios require waiting for async operations (CDC propagation, auto-split, failover), THE TestSuite SHALL use polling with configurable timeouts rather than fixed sleeps, keeping idle wait time minimal.

### Requirement NF-2: Test Isolation and Repeatability

**User Story:** As a developer, I want each test to be fully isolated and repeatable, so that tests do not interfere with each other and failures are deterministic.

#### Acceptance Criteria

1. THE TestSuite SHALL create a unique table name per test using a UUID suffix, ensuring no cross-test table collisions.
2. THE TestSuite SHALL clean up all created tables, items, and compute instances after each test, regardless of whether the test passed or failed.
3. WHEN a test fails, THE TestSuite SHALL capture and log the StorageNode container logs (via `finch logs <instanceId>`) and Control Plane logs to aid diagnosis.
4. THE TestSuite SHALL be runnable multiple times in sequence on the same machine without requiring manual cleanup between runs.

### Requirement NF-3: Observability of Test Failures

**User Story:** As a developer, I want clear, actionable failure messages from the test suite, so that I can diagnose root causes quickly without reading raw container logs.

#### Acceptance Criteria

1. WHEN a test assertion fails, THE TestSuite SHALL include in the failure message: the operation attempted, the expected result, the actual result, and the current state of the relevant StorageNodeInstances.
2. WHEN a TestCluster fails to start within the timeout, THE TestSuite SHALL include the output of `finch ps -a` and the last 50 lines of each StorageNode container log in the failure message.
3. THE TestSuite SHALL emit structured log entries for each major test step (cluster start, table create, item write, assertion) to enable post-mortem analysis.
