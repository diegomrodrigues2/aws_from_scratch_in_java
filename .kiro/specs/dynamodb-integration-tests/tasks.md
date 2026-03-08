# Implementation Plan: DynamoDB Integration & Functional Test Suite

## Overview

This plan implements a comprehensive integration and functional test suite for the DynamoDB-Like Key-Value Store. The suite validates the full stack end-to-end: Java Control Plane → GAC → MetadataService → WritePipeline/ReadPipeline → GrpcStorageNodeAdapter → C++ StorageNode running as finch containers launched via `com.mycloud.compute.ComputeServiceFactory`.

All tests are implemented in Java using JUnit 5 and jqwik for property-based testing. The suite is organized into discrete test groups covering table lifecycle, item operations, queries, consistency modes, indexes, streams, transactions, admission control, failure scenarios, and full-stack validation.

Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

## Tasks

- [x] 1. Set up test infrastructure and base classes
  - [x] 1.1 Create package structure and base test classes
    - Create `com.mycloud.dynamodb.integration` package structure
    - Implement `BaseIntegrationTest` with cluster lifecycle, unique table name generation, and `@AfterEach` cleanup
    - Implement `BasePropertyTest` extending `BaseIntegrationTest` with jqwik configuration
    - _Requirements: 1.1, 1.2, 1.3, 1.4, NF-2.1, NF-2.2_

  - [x] 1.2 Implement TestClusterManager for cluster lifecycle
    - Implement `TestClusterManager` wrapping `ComputeServiceFactory` with `ContainerVMMProviderFactory`
    - Implement `startCluster(int nodeCount)` launching StorageNodes via compute module with NODE_ID, PORT, DATA_DIR, AZ env vars
    - Implement Service Discovery registration for each launched node
    - Implement `teardown()` terminating all instances via `terminateVM` and verifying no orphaned finch containers
    - Implement `replaceNode(String instanceId)` for crash/failover scenarios
    - Implement `client()` returning configured `DynamoDBClient`
    - _Requirements: 1.1, 1.4, 1.6, 16.1, 16.2, 16.3, 16.7_

  - [x] 1.3 Implement ClusterHealthPoller for health monitoring
    - Implement `waitForHealthy(List<String> instanceIds, Duration timeout)` polling GetStatus gRPC
    - Implement `waitForState(String instanceId, NodeHealth target, Duration timeout)`
    - Throw descriptive exceptions on timeout including last known health status per node
    - _Requirements: 1.2, 1.5, NF-3.2_

  - [x] 1.4 Implement test helper utilities
    - Implement `StreamConsumerHelper` with `consume()` and `consumeByType()` methods
    - Implement `ThrottleDriver` with `drive()` method returning `ThrottleResult`
    - Implement `ConcurrentTestDriver` with `run()` method managing thread pools
    - Implement `PartitionKeyGenerator` with `samePartition()`, `distributed()`, and `hotPartition()` methods
    - _Requirements: 9.2, 11.1, 18.1, 18.2_

  - [x] 1.5 Create test configuration and data models
    - Implement `ClusterConfig` record with nodeCount, timeouts, imageTag, extraEnvVars
    - Implement `ThrottleResult` and `ConcurrentResult` records
    - Implement `TestClusterState` record
    - _Requirements: 1.7, NF-1.3_

- [x] 2. Implement jqwik Arbitrary providers for property tests
  - [x] 2.1 Create Arbitrary providers for domain objects
    -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Implement `TableDefinitionArbitrary` generating valid table definitions with key schema, throughput, optional LSI/GSI
    - Implement `ItemArbitrary` generating valid items with primary key + 0-25 attributes, sizes up to 400KB
    - Implement `WALEntryArbitrary` generating valid WAL entries with LSN, operation type, payload
    - Implement `PartitionMapArbitrary` generating valid partition maps with 1-64 partitions, disjoint key ranges
    - Implement `TokenBucketStateArbitrary` generating valid token bucket states
    - Implement `StreamRecordArbitrary` generating valid stream records for all 4 StreamViewTypes
    - Implement `StorageNodeStatusArbitrary` generating valid storage node status objects
    - Implement `ConditionExpressionArbitrary` generating valid condition expressions
    - _Requirements: 2.7, 3.7, 6.6, 20.1, 20.2, 20.3, 20.4, 20.5, 20.6, 20.8_
    


- [x] 3. Implement table lifecycle tests (Requirement 2)
  - [x] 3.1 Implement CreateTable success and state transition tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying CreateTable with valid parameters transitions to ACTIVE within 30s
    - Write test verifying CreateTable with composite key returns correct key schema in DescribeTable
    - _Requirements: 2.1, 2.6_

  - [x] 3.2 Implement CreateTable error handling tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying CreateTable with existing name returns TableAlreadyExists
    - Write test verifying CreateTable with invalid name returns ValidationException
    - _Requirements: 2.2, 2.3_

  - [x] 3.3 Implement DeleteTable tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying DeleteTable on ACTIVE table transitions through DELETING and completes
    - Write test verifying DeleteTable on CREATING table returns error
    - _Requirements: 2.4, 2.5_

  - [x] 3.4 Write property test for table lifecycle round-trip
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Use `TableDefinitionArbitrary` to generate valid table names
    - Verify CreateTable → DescribeTable → DeleteTable completes without error for all generated names
    - _Requirements: 2.7_

- [x] 4. Implement item CRUD operation tests (Requirement 3)
  - [x] 4.1 Implement PutItem and GetItem tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying PutItem followed by GetItem returns identical attributes
    - Write test verifying PutItem on existing key replaces item
    - Write test verifying PutItem with item >400KB returns ValidationException
    - _Requirements: 3.1, 3.2, 3.6_

  - [x] 4.2 Implement DeleteItem tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying DeleteItem followed by GetItem returns empty response
    - Write test verifying DeleteItem on non-existent item succeeds
    - _Requirements: 3.3, 3.4_

  - [x] 4.3 Implement UpdateItem tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying UpdateItem with update expression modifies only targeted attributes
    - _Requirements: 3.5_

  - [x] 4.4 Write property test for item round-trip
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Use `ItemArbitrary` to generate valid items
    - Verify PutItem → GetItem returns equivalent item for all generated items
    - _Requirements: 3.7_

  - [x] 4.5 Write property test for last-write-wins
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Generate sequences of PutItem operations on same key
    - Verify GetItem always returns value from most recent PutItem
    - _Requirements: 3.8_

- [x] 5. Implement Query operation tests (Requirement 4)
  - [x] 5.1 Implement basic Query tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying Query with PartitionKey only returns all items ordered by SortKey ascending
    - Write test verifying Query with empty PartitionKey returns empty result
    - Write test verifying Query with ProjectionExpression returns only projected attributes
    - _Requirements: 4.1, 4.4, 4.5_

  - [x] 5.2 Implement Query with SortKey conditions
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying Query with begins-with condition returns correct filtered results
    - Write test verifying Query with between condition returns items in inclusive range
    - _Requirements: 4.2, 4.3_

  - [x] 5.3 Write property test for Query order-independence
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Insert items under same PartitionKey in random order
    - Verify Query returns same set regardless of insertion order
    - _Requirements: 4.6_

  - [x] 5.4 Write property test for Query range metamorphic property
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Verify count of items in range Query ≤ total count under PartitionKey
    - _Requirements: 4.7_

- [x] 6. Implement consistency mode tests (Requirement 5)
  - [x] 6.1 Implement strong consistency tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying PutItem followed by GetItem with ConsistentRead=true returns just-written value
    - Write test verifying ConsistentRead=true routes to partition leader (via metrics/tracing)
    - Write test verifying ConsistentRead=true after leader failover routes to new leader
    - _Requirements: 5.1, 5.2, 5.4_

  - [x] 6.2 Implement eventual consistency tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying ConsistentRead=false may be served by any replica
    - Write test verifying ConsistentRead returns committed value even if one replica unavailable
    - _Requirements: 5.3, 5.5_

  - [x] 6.3 Write property test for monotonic read consistency
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Generate sequences of writes followed by ConsistentRead on same key
    - Verify read never returns value older than most recently committed write
    - _Requirements: 5.6_

- [x] 7. Implement conditional write tests (Requirement 6)
  - [x] 7.1 Implement attribute_not_exists condition tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying PutItem with attribute_not_exists succeeds on non-existent key
    - Write test verifying PutItem with attribute_not_exists fails with ConditionalCheckFailedException on existing key
    - _Requirements: 6.1, 6.2_

  - [x] 7.2 Implement attribute_exists and comparison condition tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying UpdateItem with attribute_exists succeeds on existing item
    - Write test verifying DeleteItem with comparison condition fails when condition not satisfied
    - _Requirements: 6.3, 6.4_

  - [x] 7.3 Write property test for conditional write mutual exclusion
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Submit two concurrent PutItem with attribute_not_exists on same key
    - Verify exactly one succeeds and other returns ConditionalCheckFailedException
    - _Requirements: 6.5_

  - [x] 7.4 Write property test for condition evaluation correctness
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Use `ItemArbitrary` and `ConditionExpressionArbitrary` to generate test cases
    - Verify outcome matches model-based evaluation of condition against item state
    - _Requirements: 6.6_

- [x] 8. Implement Local Secondary Index tests (Requirement 7)
  - [x] 8.1 Implement LSI creation and query tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying table with LSI returns correct LSI definition in DescribeTable
    - Write test verifying PutItem on base table immediately reflected in LSI query with ConsistentRead=true
    - Write test verifying DeleteItem on base table removes item from LSI query results
    - _Requirements: 7.1, 7.2, 7.3_

  - [x] 8.2 Implement LSI consistency and projection tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying LSI query with ConsistentRead=true returns current base table state
    - Write test verifying LSI query with KEYS_ONLY projection returns only key attributes
    - Write test verifying write exceeding 10GB item collection limit returns ItemCollectionSizeLimitExceededException
    - _Requirements: 7.4, 7.5, 7.6_

  - [x] 8.3 Write property test for LSI index completeness
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write items to base table
    - Verify all items queryable via LSI using LSI sort key value
    - _Requirements: 7.7_

- [x] 9. Implement Global Secondary Index tests (Requirement 8)
  - [x] 9.1 Implement GSI creation and async propagation tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying table with GSI returns GSI with own throughput and key schema in DescribeTable
    - Write test verifying PutItem on base table propagates to GSI within 5s timeout
    - Write test verifying DeleteItem on base table propagates to GSI within timeout
    - _Requirements: 8.1, 8.2, 8.3_

  - [x] 9.2 Implement GSI consistency and sparse index tests
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write test verifying GSI query with ConsistentRead=true returns error
    - _Requirements: 8.4_

  - [x] 9.3 Write property test for GSI eventual completeness
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write batch of items to base table
    - Verify GSI reflects all writes after propagation completes
    - _Requirements: 8.5_

  - [x] 9.4 Write property test for GSI CDC delivery
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write items containing GSI partition key attribute
    - Verify items eventually appear in GSI query results
    - _Requirements: 8.6_

  - [x] 9.5 Write property test for GSI sparse index behavior
      -  Also, make sure to check the statuses of the nodes in finch, always do full cycle tests and make sure you can retrieve the data after its inserted so the tests can simulate the dynamodb running in production.

    - Write items without GSI partition key attribute
    - Verify items never appear in GSI query results
    - _Requirements: 8.7_

- [x] 10. Checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

<!-- 


- [ ] 11. Implement DynamoDB Streams tests (Requirement 9)
  - [-] 11.1 Implement stream enable and shard tests
    - Write test verifying streams-enabled table returns at least one OPEN StreamShard in DescribeStream
    - _Requirements: 9.1_

  - [ ] 11.2 Implement stream record generation tests
    - Write test verifying PutItem generates INSERT StreamRecord within 5s
    - Write test verifying UpdateItem generates MODIFY StreamRecord with old and new images when StreamViewType is NEW_AND_OLD_IMAGES
    - Write test verifying DeleteItem generates REMOVE StreamRecord with old image when StreamViewType is OLD_IMAGE
    - _Requirements: 9.2, 9.3, 9.4_

  - [ ] 11.3 Implement StreamViewType tests
    - Write test verifying KEYS_ONLY StreamRecords contain only primary key attributes
    - Write test verifying NEW_IMAGE StreamRecords contain only new item image
    - _Requirements: 9.5, 9.6_

  - [ ] 11.4 Implement stream ordering and split tests
    - Write test verifying partition split closes parent shard and opens two child shards with correct lineage
    - _Requirements: 9.8_

  - [ ] 11.5 Write property test for per-item stream ordering
    - Modify multiple items in sequence
    - Verify StreamRecords for same item appear in same order as modifications
    - _Requirements: 9.7_

  - [ ] 11.6 Write property test for sequence number monotonicity
    - Consume StreamRecords from shard
    - Verify sequence numbers are strictly monotonically increasing within shard
    - _Requirements: 9.9_

- [ ] 12. Implement multi-item transaction tests (Requirement 10)
  - [ ] 12.1 Implement TransactWriteItems atomicity tests
    - Write test verifying TransactWriteItems with Put/Update/Delete across partitions is atomic (all or none)
    - Write test verifying TransactWriteItems with failing ConditionCheck aborts entire transaction with TransactionCanceledException
    - _Requirements: 10.1, 10.3_

  - [ ] 12.2 Implement TransactGetItems tests
    - Write test verifying TransactGetItems returns consistent snapshot across partitions
    - _Requirements: 10.2_

  - [ ] 12.3 Implement transaction validation tests
    - Write test verifying TransactWriteItems with >100 items returns ValidationException
    - Write test verifying TransactWriteItems exceeding 4MB returns ValidationException
    - _Requirements: 10.5, 10.6_

  - [ ] 12.4 Implement transaction crash recovery test
    - Write test verifying transaction is committed or rolled back completely after coordinator failure mid-transaction
    - _Requirements: 10.7_

  - [ ] 12.5 Write property test for transaction serializability
    - Submit two concurrent TransactWriteItems on overlapping items
    - Verify exactly one succeeds and other aborted with TransactionCanceledException
    - _Requirements: 10.4_

  - [ ] 12.6 Write property test for transaction confluence
    - Submit pairs of non-overlapping TransactWriteItems
    - Verify both succeed regardless of execution order
    - _Requirements: 10.8_

- [ ] 13. Implement Global Admission Control tests (Requirement 11)
  - [ ] 13.1 Implement throttling tests
    - Write test using `ThrottleDriver` verifying requests exceeding provisioned WCU receive ProvisionedThroughputExceededException
    - Write test verifying burst capacity absorbs short spikes after 300s below provisioned rate
    - Write test verifying provisioned throughput update takes effect within 5s
    - _Requirements: 11.1, 11.2, 11.3_

  - [ ] 13.2 Implement hot partition and capacity unit tests
    - Write test verifying GAC enforces table-level throughput limit even with hot partition
    - Write test verifying ConsistentRead of 4KB item consumes exactly 1 RCU
    - Write test verifying eventually consistent read of 4KB item consumes 0.5 RCU
    - Write test verifying write of 1KB item consumes exactly 1 WCU
    - Write test verifying write of 2KB item consumes exactly 2 WCU
    - _Requirements: 11.4, 11.5, 11.6_

  - [ ] 13.3 Write property test for no false positive throttling
    - Generate sequences of requests within provisioned throughput
    - Verify no request is throttled
    - _Requirements: 11.7_

- [ ] 14. Implement leader election and failover tests (Requirement 12)
  - [ ] 14.1 Implement leader failover tests
    - Write test using `replaceNode()` verifying new leader elected within 15s after leader termination
    - Write test verifying ConsistentRead rejected by old leader after lease expires
    - Write test verifying partition does not serve writes during election window when lease expires
    - _Requirements: 12.1, 12.2, 12.3_

  - [ ] 14.2 Implement leader election preference and availability tests
    - Write test verifying MetadataService PartitionMap updated with new leader after election
    - Write test verifying follower with highest LSN preferred as new leader
    - Write test verifying partition marked UNAVAILABLE when all replicas terminated
    - Write test verifying partition returns to ACTIVE after replicas restarted
    - _Requirements: 12.4, 12.5, 12.6, 12.7_

- [ ] 15. Implement crash recovery tests (Requirement 13)
  - [ ] 15.1 Implement WAL replay tests
    - Write test verifying item present after node restart and WAL replay when write acknowledged before crash
    - Write test verifying node reports NodeHealth.STARTING during WAL replay and transitions to HEALTHY after completion
    - Write test verifying node rejects gRPC requests with UNAVAILABLE while in STARTING state
    - _Requirements: 13.1, 13.2, 13.3_

  - [ ] 15.2 Implement WAL corruption and checkpoint tests
    - Write test verifying recovery skips corrupted WAL entry with bad CRC32 and continues with subsequent entries
    - Write test verifying recovery after checkpoint replays only WAL entries with LSN > checkpoint LSN
    - _Requirements: 13.4, 13.5, 13.6_

  - [ ] 15.3 Write property test for crash recovery durability
    - Generate sequences of writes followed by simulated crash (SIGKILL via terminateVM)
    - Verify all acknowledged writes present after recovery
    - _Requirements: 13.7_

- [ ] 16. Implement auto-split tests (Requirement 14)
  - [ ] 16.1 Implement size-based and throughput-based split tests
    - Write test verifying partition splits when data size exceeds 10GB threshold
    - Write test verifying partition splits when sustained throughput exceeds threshold (3000 RCU/s or 1000 WCU/s)
    - _Requirements: 14.1, 14.2_

  - [ ] 16.2 Implement split zero-downtime and correctness tests
    - Write test verifying table continues serving reads/writes without errors during split
    - Write test verifying all items accessible via two child partitions after split completes
    - Write test verifying split failure reverts to original partition without data loss
    - Write test verifying AutoAdmin respects cooldown period between splits
    - _Requirements: 14.3, 14.4, 14.6, 14.7_

  - [ ] 16.3 Write property test for split key range completeness
    - Verify two child partitions together cover exactly same key range as parent
    - _Requirements: 14.5_

- [ ] 17. Implement log replica tests (Requirement 15)
  - [ ] 17.1 Implement log replica provisioning tests
    - Write test verifying AutoAdmin provisions LogReplica within 30s when storage replica terminated
    - Write test verifying writes succeed with quorum from two storage replicas + LogReplica
    - Write test verifying LogReplica provisioned in different AZ from remaining storage replicas
    - _Requirements: 15.1, 15.2, 15.3_

  - [ ] 17.2 Implement log replica rebuild and removal tests
    - Write test verifying AutoAdmin rebuilds full storage replica while LogReplica active
    - Write test verifying LogReplica removed after full replica rebuild completes
    - Write test verifying LogReplica does not serve read requests
    - _Requirements: 15.4, 15.5, 15.6_

  - [ ] 17.3 Write property test for log replica write durability
    - Submit writes while LogReplica is quorum-completing member
    - Verify writes durable and readable after LogReplica removed and full replica takes over
    - _Requirements: 15.7_

- [ ] 18. Checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 19. Implement StorageNode lifecycle tests (Requirement 16)
  - [ ] 19.1 Implement StorageNode launch and registration tests
    - Write test verifying `StorageNodeManager` launches nodes via `ComputeServiceFactory.runInstances` with `ContainerVMMProviderFactory`
    - Write test verifying launched node registered in Service Discovery with nodeId, host, port, AZ
    - Write test verifying container started with correct env vars: NODE_ID, PORT, DATA_DIR, ENCRYPTION_KEY
    - _Requirements: 16.1, 16.2, 16.3_

  - [ ] 19.2 Implement StorageNode health monitoring and replacement tests
    - Write test verifying unhealthy node terminated and replaced via compute module
    - Write test verifying terminated node deregistered from Service Discovery
    - Write test verifying replacement node joins ReplicationGroup and begins WAL catch-up
    - Write test verifying `terminateVM` removes finch container with no orphans
    - _Requirements: 16.4, 16.5, 16.6, 16.7_

- [ ] 20. Implement write pipeline Multi-Paxos tests (Requirement 17)
  - [ ] 20.1 Implement quorum commit tests
    - Write test verifying write not acknowledged until 2 of 3 replicas persist WAL entry
    - Write test verifying writes succeed when one replica delayed but 2 form quorum
    - Write test verifying writes return retryable error when two replicas unavailable
    - Write test verifying all quorum replicas have WAL entry with same LSN and content
    - _Requirements: 17.1, 17.2, 17.3, 17.4_

  - [ ] 20.2 Implement write timeout and error handling tests
    - Write test verifying write timeout before quorum returns retryable error with no partial visibility
    - _Requirements: 17.7_

  - [ ] 20.3 Write property test for LSN monotonicity
    - Generate sequences of writes to same partition
    - Verify LSNs strictly monotonically increasing across all replicas
    - _Requirements: 17.5_

  - [ ] 20.4 Write property test for WAL round-trip
    - Write WAL entries and read back via readWAL
    - Verify content identical to what was written
    - _Requirements: 17.6_

- [ ] 21. Implement concurrent operations stress tests (Requirement 18)
  - [ ] 21.1 Implement multi-threaded write tests using ConcurrentTestDriver
    - Write test with 50 threads × 100 PutItem on distinct keys verifying all 5000 items present
    - Write test with 50 threads interleaving PutItem/GetItem on shared keys verifying no torn reads
    - _Requirements: 18.1, 18.2_

  - [ ] 21.2 Implement concurrent conditional write and transaction tests
    - Write test with 20 threads executing ConditionalWrite on same key verifying exactly one succeeds
    - Write test with 10 threads submitting TransactWriteItems on overlapping items verifying serializability
    - _Requirements: 18.3, 18.4_

  - [ ] 21.3 Implement concurrent operations during failure tests
    - Write test verifying concurrent reads/writes during PartitionSplit succeed without errors
    - Write test verifying concurrent writes during leader failover succeed or return retryable error
    - _Requirements: 18.5, 18.6_

  - [ ] 21.4 Write property test for concurrent serializability invariant
    - Generate concurrent write workloads
    - Verify final table state equivalent to some valid serial execution
    - _Requirements: 18.7_

- [ ] 22. Implement error scenario tests (Requirement 19)
  - [ ] 22.1 Implement validation error tests
    - Write test verifying GetItem on non-existent table returns ResourceNotFoundException
    - Write test verifying PutItem with missing primary key returns ValidationException
    - Write test verifying Query with invalid FilterExpression returns ValidationException before storage access
    - Write test verifying TransactWriteItems with duplicate items returns ValidationException
    - _Requirements: 19.1, 19.2, 19.5, 19.6_

  - [ ] 22.2 Implement node failure and retry tests
    - Write test verifying Control Plane retries on healthy replica when node unreachable mid-request
    - Write test verifying gRPC call exceeding 5s deadline throws retryable exception without double-apply
    - Write test verifying RequestRouter stops routing to node reporting NodeHealth.UNHEALTHY
    - Write test verifying StorageNode returns DATA_LOSS status on corrupted WAL entry during normal operation
    - _Requirements: 19.3, 19.4, 19.7, 19.8_

- [ ] 23. Implement serializer/parser round-trip property tests (Requirement 20)
  - [ ] 23.1 Write property tests for Java serializer round-trips
    - Use `TableDefinitionArbitrary`: verify serialize → parse produces equivalent object
    - Use `PartitionMapArbitrary`: verify serialize → parse produces equivalent object
    - Use `WALEntryArbitrary`: verify serialize → parse produces equivalent object
    - Use `ItemArbitrary`: verify serialize → parse produces equivalent object
    - Use `TokenBucketStateArbitrary`: verify serialize → parse produces equivalent object
    - Use `StreamRecordArbitrary`: verify serialize → parse produces equivalent object
    - Use `StorageNodeStatusArbitrary`: verify serialize → parse produces equivalent object
    - _Requirements: 20.1, 20.2, 20.3, 20.4, 20.5, 20.6, 20.8_

  - [ ] 23.2 Write property test for cross-language gRPC round-trip
    - Use `WALEntryArbitrary`: verify Java → Protobuf → Java via GrpcStorageNodeAdapter produces equivalent object
    - _Requirements: 20.7_

- [ ] 24. Implement end-to-end full stack validation tests (Requirement 21)
  - [ ] 24.1 Implement comprehensive full-stack scenario
    - Write test executing CreateTable → PutItem → GetItem (strong) → UpdateItem → Query → DeleteItem → DescribeTable → DeleteTable
    - Verify correct behavior at each step with requests flowing through all layers
    - _Requirements: 21.1_

  - [ ] 24.2 Implement full-stack LSI and GSI scenario
    - Write test creating table with one LSI and one GSI
    - Write 100 items and query via base table, LSI, and GSI
    - Verify consistent results across all three access patterns
    - _Requirements: 21.2_

  - [ ] 24.3 Implement full-stack streams scenario
    - Write test enabling DynamoDB Streams, writing 50 items
    - Verify 50 StreamRecords with correct content consumable from stream shards
    - _Requirements: 21.3_

  - [ ] 24.4 Implement full-stack transaction with failure scenario
    - Write test executing TransactWriteItems across 3 partitions
    - Kill one StorageNodeInstance mid-transaction via `replaceNode()`
    - Verify transaction fully committed or fully aborted after recovery
    - _Requirements: 21.4_

  - [ ] 24.5 Implement full-stack auto-split scenario
    - Write test driving partition to auto-split by exceeding size threshold
    - Verify all items remain accessible and PartitionMap reflects two child partitions
    - _Requirements: 21.5_

  - [ ] 24.6 Implement full-stack leader failover scenario
    - Write test killing leader, waiting for failover, submitting writes during election
    - Verify acknowledged writes durable after new leader established
    - _Requirements: 21.6_

  - [ ] 24.7 Implement resource leak verification
    - Write test verifying no finch containers left running beyond expected TestCluster nodes after full-stack scenario
    - _Requirements: 21.7, NF-2.3_

- [ ] 25. Final checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

## Notes

- Tasks marked with `*` are optional property-based tests and can be skipped for faster MVP
- All StorageNodes MUST be launched via `com.mycloud.compute.ComputeServiceFactory` with `ContainerVMMProviderFactory` using finch runtime
- Direct finch CLI calls from test code are strictly prohibited
- Each test references specific requirements for traceability
- Checkpoints ensure incremental validation at reasonable breaks
- Property tests use jqwik with minimum 100 iterations each
- Full battery target: < 30 minutes; smoke subset (Requirements 1-5, 21): < 5 minutes
- Test isolation via UUID-suffixed table names and `@AfterEach` cleanup
- Failure messages must include container logs via `finch logs <instanceId>` for diagnosis -->
