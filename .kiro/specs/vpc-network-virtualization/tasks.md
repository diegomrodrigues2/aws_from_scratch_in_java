# Implementation Plan: VPC Network Virtualization

## Overview

Incremental implementation of the `com.mycloud.vpc` module following the three-plane architecture (Intent → Control → Data). Each task builds on previous steps, starting with foundational value objects and domain entities, progressing through repositories and the Intent Plane facade, then Control Plane compilation, and finally Data Plane packet processing. Serialization and integration are wired in at the end.

## Tasks

- [x] 1. Implement foundational value objects and enums
  - [x] 1.1 Create `CidrBlock` value object with CIDR parsing, RFC 1918 validation, prefix length validation (/16–/28), containment, overlap, and IP address operations
    - File: `src/main/java/com/mycloud/vpc/intent/CidrBlock.java`
    - Implement `parse(String)`, `isContainedIn(CidrBlock)`, `overlaps(CidrBlock)`, `isRfc1918()`, `hasValidPrefixLength()`, `containsIp(int)`, `totalAddresses()`, `broadcastAddress()`
    - _Requirements: 1.2, 1.3, 2.1, 2.2_
  - [x] 1.2 Create enums: `NextHopType`, `RuleDirection`, `RuleAction`, `FlowAction`
    - Files: `src/main/java/com/mycloud/vpc/intent/NextHopType.java`, `RuleDirection.java`, `RuleAction.java`, `src/main/java/com/mycloud/vpc/data/FlowAction.java`
    - _Requirements: 4.4, 6.1, 5.1_
  - [x] 1.3 Create domain records: `NetworkContext`, `NextHopIntent`, `RouteEntry`, `SecurityGroupRule`, `NetworkAclRule`
    - Files under `src/main/java/com/mycloud/vpc/intent/`
    - _Requirements: 4.1, 5.1, 6.1_
  - [x] 1.4 Create domain records: `VirtualNetwork`, `Subnet`, `Attachment`, `RouteDomain`, `SecurityGroup`, `NetworkAcl`
    - Files under `src/main/java/com/mycloud/vpc/intent/`
    - _Requirements: 1.1–1.7, 2.1–2.6, 3.1–3.5, 4.1–4.6, 5.1–5.7, 6.1–6.6_
  - [x] 1.5 Write property tests for `CidrBlock`
    - **Property 1: CidrBlock parse round-trip — parse(cidr).cidr() equals original string for valid CIDRs**
    - **Property 2: Containment transitivity — if A ⊂ B and B ⊂ C then A ⊂ C**
    - **Property 3: Overlap symmetry — A.overlaps(B) iff B.overlaps(A)**
    - **Property 4: RFC 1918 ranges — only 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16 pass isRfc1918()**
    - **Validates: Requirements 1.2, 1.3, 2.1, 2.2**

- [x] 2. Checkpoint — Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [x] 3. Implement repository interfaces and InMemory implementations
  - [x] 3.1 Create repository interfaces: `VirtualNetworkRepository`, `SubnetRepository`, `AttachmentRepository`, `RouteDomainRepository`, `SecurityGroupRepository`, `NetworkAclRepository`, `CompiledStateRepository`
    - Files under `src/main/java/com/mycloud/vpc/repository/`
    - Each with `findById`, `save`, `delete`, and domain-specific query methods (e.g., `findByVirtualNetworkId`, `findBySubnetId`, `existsByVni`)
    - _Requirements: 1.1, 1.8, 2.7, 3.3_
  - [x] 3.2 Create InMemory implementations for all repositories using `ConcurrentHashMap`
    - Files: `InMemoryVirtualNetworkRepository.java`, `InMemorySubnetRepository.java`, `InMemoryAttachmentRepository.java`, `InMemoryRouteDomainRepository.java`, `InMemorySecurityGroupRepository.java`, `InMemoryNetworkAclRepository.java`, `InMemoryCompiledStateRepository.java`
    - _Requirements: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1_

- [x] 4. Implement VpcService — VirtualNetwork and Subnet management
  - [x] 4.1 Implement `VpcService.createVirtualNetwork` with CIDR validation (RFC 1918, /16–/28), atomic VNI allocation via LockManager, auto-creation of default RouteDomain (with LOCAL route), default SecurityGroup, and default NetworkAcl
    - File: `src/main/java/com/mycloud/vpc/intent/VpcService.java`
    - Wire to VirtualNetworkRepository, RouteDomainRepository, SecurityGroupRepository, NetworkAclRepository
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.6, 1.7_
  - [x] 4.2 Implement `VpcService.deleteVirtualNetwork` with dependency check (no Subnets, Attachments, or custom RouteDomains)
    - Reject with descriptive error listing dependent resources if any exist
    - _Requirements: 1.8, 1.9_
  - [x] 4.3 Implement `VpcService.createSubnet` with CIDR containment validation, overlap detection, AZ binding, default RouteDomain/NetworkAcl association, and reserved address calculation (first 4 + last)
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6_
  - [x] 4.4 Implement `VpcService.deleteSubnet` with active Attachment check
    - Reject with error listing existing Attachments if any
    - _Requirements: 2.7, 2.8_
  - [x] 4.5 Write unit tests for VirtualNetwork lifecycle (create, delete, validation errors, VNI uniqueness, default resource creation)
    - _Requirements: 1.1–1.9_
  - [x] 4.6 Write unit tests for Subnet lifecycle (create, delete, CIDR containment, overlap rejection, reserved addresses)
    - _Requirements: 2.1–2.8_

- [x] 5. Implement VpcService — Attachment management
  - [x] 5.1 Implement `VpcService.createAttachment` with automatic IP allocation (respecting reserved addresses), MAC generation, default SecurityGroup association, primary/secondary support
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.9_
  - [x] 5.2 Implement `VpcService.deleteAttachment`, `attachToWorkload` (AZ validation), and `detachFromWorkload` (preserve IP/MAC identity)
    - _Requirements: 3.6, 3.7, 3.8_
  - [x] 5.3 Write unit tests for Attachment lifecycle (create, delete, IP allocation, IP exhaustion, hot-attach/detach, AZ validation)
    - _Requirements: 3.1–3.9_

- [x] 6. Implement VpcService — RouteDomain management
  - [x] 6.1 Implement `VpcService.createRouteDomain`, `addRoute` (with LOCAL route protection and same-prefix replacement), `removeRoute` (with LOCAL route protection), and `associateSubnetToRouteDomain`
    - _Requirements: 4.1, 4.3, 4.4, 4.5, 4.6, 4.7_
  - [x] 6.2 Write unit tests for RouteDomain (LOCAL route immutability, route replacement, subnet association)
    - _Requirements: 4.1–4.7_

- [x] 7. Implement VpcService — SecurityGroup and NetworkAcl management
  - [x] 7.1 Implement `VpcService.createSecurityGroup` and `addSecurityGroupRule` with ingress/egress direction support
    - _Requirements: 5.1, 5.6_
  - [x] 7.2 Implement `VpcService.createNetworkAcl`, `addNetworkAclRule`, and `associateSubnetToNetworkAcl`
    - _Requirements: 6.1, 6.4, 6.5_
  - [x] 7.3 Write unit tests for SecurityGroup and NetworkAcl management
    - _Requirements: 5.1, 5.6, 6.1, 6.4, 6.5_

- [x] 8. Checkpoint — Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [x] 9. Implement Control Plane — RuleCompiler (Visitor pattern)
  - [x] 9.1 Create `IntentElement` and `IntentVisitor` interfaces; make domain entities implement `IntentElement.accept()`
    - Files: `src/main/java/com/mycloud/vpc/control/IntentElement.java`, `IntentVisitor.java`
    - Update `VirtualNetwork`, `Subnet`, `RouteDomain`, `SecurityGroup`, `NetworkAcl`, `Attachment` to implement `IntentElement`
    - _Requirements: 8.1_
  - [x] 9.2 Implement `CompiledRouteTable` with `longestPrefixMatch(int destinationIp)` — routes sorted by prefix length descending, deterministic selection
    - File: `src/main/java/com/mycloud/vpc/control/CompiledRouteTable.java`
    - _Requirements: 4.2, 4.11_
  - [x] 9.3 Implement `CompiledAttachmentState` record — immutable, versioned, containing routeTable, expandedSgRules, orderedNaclRules, networkContext
    - File: `src/main/java/com/mycloud/vpc/control/CompiledAttachmentState.java`
    - _Requirements: 8.5, 8.6_
  - [x] 9.4 Implement `RuleCompiler` with Visitor methods: `compile(Attachment)` traverses VN → Subnet → RouteDomain → SGs → NACL to produce `CompiledAttachmentState`; incremental recompilation methods `recompileForRouteDomain`, `recompileForSecurityGroup`, `recompileForNetworkAcl`
    - File: `src/main/java/com/mycloud/vpc/control/RuleCompiler.java`
    - Validate invariants: every Subnet has exactly one RouteDomain, every Attachment has at least one SG, every Subnet has exactly one NACL
    - _Requirements: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7_
  - [x] 9.5 Write property test for `CompiledRouteTable.longestPrefixMatch`
    - **Property 5: LPM determinism — same destination + same routes always yields same RouteEntry**
    - **Property 6: LPM specificity — if route A has longer prefix than route B and both match, A is selected**
    - **Validates: Requirements 4.2, 4.11**
  - [x] 9.6 Write unit tests for `RuleCompiler` (compile single attachment, incremental recompilation for RouteDomain/SG/NACL changes, invariant validation)
    - _Requirements: 8.1–8.7_

- [x] 10. Implement Control Plane — MappingService (Observer pattern)
  - [x] 10.1 Implement `MappingEntry` record, `MappingObserver` interface, and `TopologyEvent`
    - Files: `src/main/java/com/mycloud/vpc/control/MappingEntry.java`, `MappingObserver.java`, `TopologyEvent.java`
    - _Requirements: 7.1, 7.6_
  - [x] 10.2 Implement `MappingService` with `register`, `deregister`, `resolve` (O(1) HashMap lookup), `addObserver`, `removeObserver`, and observer notification
    - File: `src/main/java/com/mycloud/vpc/control/MappingService.java`
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7_
  - [x] 10.3 Wire `VpcService` to `MappingService` — register mapping on Attachment creation, deregister on removal
    - _Requirements: 7.2, 7.3_
  - [x] 10.4 Wire `VpcService` to `RuleCompiler` — trigger compilation on Attachment creation, trigger incremental recompilation on RouteDomain/SG/NACL changes
    - _Requirements: 4.7, 8.2, 8.3, 8.4_
  - [x] 10.5 Write unit tests for `MappingService` (register, deregister, resolve, unknown mapping, observer notification)
    - _Requirements: 7.1–7.7_

- [x] 11. Checkpoint — Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [x] 12. Implement Data Plane — PacketPipeline (Chain of Responsibility)
  - [x] 12.1 Create `PipelineHandler` interface and `PacketContext` record
    - Files: `src/main/java/com/mycloud/vpc/data/PipelineHandler.java`, `PacketContext.java`
    - _Requirements: 9.1, 9.2_
  - [x] 12.2 Implement `ConntrackEntry` record and `ConntrackTable` with `track`, `hasReverseFlow`, and `expireEntries`
    - Files: `src/main/java/com/mycloud/vpc/data/ConntrackEntry.java`, `ConntrackTable.java`
    - _Requirements: 5.2, 5.4_
  - [x] 12.3 Implement `FlowContext` record and flow cache (ConcurrentHashMap indexed by 5-tuple + NetworkContext)
    - File: `src/main/java/com/mycloud/vpc/data/FlowContext.java`
    - _Requirements: 9.8, 9.9_
  - [x] 12.4 Implement `ClassificationHandler` — identifies source Attachment, derives NetworkContext (VNI + attachmentId)
    - File: `src/main/java/com/mycloud/vpc/data/ClassificationHandler.java`
    - _Requirements: 9.2_
  - [x] 12.5 Implement `NetworkAclHandler` — evaluates NACL rules in ruleNumber ascending order, stops at first match, deny implicit
    - File: `src/main/java/com/mycloud/vpc/data/NetworkAclHandler.java`
    - _Requirements: 6.2, 6.3, 6.6, 9.5_
  - [x] 12.6 Implement `RoutingHandler` — consults compiled RouteDomain via LPM, resolves NextHopIntent, handles BLACKHOLE
    - File: `src/main/java/com/mycloud/vpc/data/RoutingHandler.java`
    - _Requirements: 4.2, 9.3_
  - [x] 12.7 Implement `SecurityGroupEvaluator` interface (Strategy) and `DefaultSGEvaluator` — evaluates rules as union (OR for ALLOW), checks ConntrackTable for stateful return traffic, creates ConntrackEntry for allowed flows
    - Files: `src/main/java/com/mycloud/vpc/data/SecurityGroupEvaluator.java`, `DefaultSGEvaluator.java`
    - _Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7_
  - [x] 12.8 Implement `SecurityGroupHandler` — delegates to `SecurityGroupEvaluator` (Strategy pattern), wires ConntrackTable
    - File: `src/main/java/com/mycloud/vpc/data/SecurityGroupHandler.java`
    - _Requirements: 5.7, 9.4_
  - [x] 12.9 Implement `ForwardingHandler` — resolves destination via MappingService, performs final forwarding decision
    - File: `src/main/java/com/mycloud/vpc/data/ForwardingHandler.java`
    - _Requirements: 7.4, 7.5_
  - [x] 12.10 Implement `PacketPipeline` — chains handlers (Classification → NACL → Routing → SG → Forwarding), supports `addHandler`/`removeHandler` (OCP), integrates FlowContext cache for fast-path, stops pipeline on rejection
    - File: `src/main/java/com/mycloud/vpc/data/PacketPipeline.java`
    - _Requirements: 9.1, 9.6, 9.7, 9.8, 9.9_
  - [x] 12.11 Write property test for NACL evaluation ordering
    - **Property 7: NACL rule ordering — for any set of NACL rules, evaluation always selects the rule with the lowest ruleNumber that matches**
    - **Validates: Requirements 6.2, 6.3**
  - [x] 12.12 Write property test for SecurityGroup stateful behavior
    - **Property 8: Conntrack symmetry — if a flow (A→B) is allowed and tracked, the reverse flow (B→A) is permitted by conntrack regardless of explicit rules**
    - **Validates: Requirements 5.2, 5.3, 5.4**
  - [x] 12.13 Write unit tests for PacketPipeline end-to-end (full pipeline traversal, fast-path cache hit, rejection at each stage, handler add/remove)
    - _Requirements: 9.1–9.9_

- [x] 13. Checkpoint — Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [x] 14. Implement Observability — FlowLogger and metrics integration
  - [x] 14.1 Implement `FlowLogRecord` record and `FlowLogger` with per-VirtualNetwork, per-Subnet, and per-Attachment flow logging configuration
    - Files: `src/main/java/com/mycloud/vpc/data/FlowLogRecord.java`, `FlowLogger.java`
    - _Requirements: 11.1, 11.2, 11.3_
  - [x] 14.2 Wire `FlowLogger` into `PacketPipeline` — emit FlowLogRecords for flows within enabled scopes
    - _Requirements: 11.3_
  - [x] 14.3 Integrate with `MetricsCollector` from `com.mycloud.observability` — expose metrics: packets processed, packets rejected, pipeline latency, FlowContext cache hit rate
    - _Requirements: 11.4_
  - [x] 14.4 Write unit tests for FlowLogger (enable/disable per scope, record emission)
    - _Requirements: 11.1–11.4_

- [x] 15. Implement Integration — NetworkProvider adapter
  - [x] 15.1 Implement `NetworkProvider` interface and adapter class that translates between VPC domain model (Attachment, VirtualNetwork, Subnet) and compute model (ENI, VPC record, Subnet record)
    - File: `src/main/java/com/mycloud/vpc/integration/NetworkProvider.java` (interface + implementation)
    - Implement: `createAttachment`, `createSecondaryAttachment`, `releaseAttachment`, `attachToWorkload`, `detachFromWorkload`, `releaseWorkloadAttachments`
    - _Requirements: 10.1, 10.2, 10.3, 10.4_
  - [x] 15.2 Wire topology event emission (AttachmentCreated, AttachmentRemoved, SubnetChanged) via Observer pattern for compute and other consumers
    - _Requirements: 10.6_
  - [x] 15.3 Write unit tests for NetworkProvider adapter (create primary/secondary, release, attach/detach, model translation)
    - _Requirements: 10.1–10.6_

- [x] 16. Checkpoint — Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [x] 17. Implement Serialization — JSON round-trip for all entities
  - [x] 17.1 Implement `VirtualNetworkSerializer` / `VirtualNetworkParser` for JSON round-trip
    - Files: `src/main/java/com/mycloud/vpc/serialization/VirtualNetworkSerializer.java`, `VirtualNetworkParser.java`
    - _Requirements: 1.10, 1.11_
  - [x] 17.2 Implement `SubnetSerializer` / `SubnetParser` for JSON round-trip
    - Files: `src/main/java/com/mycloud/vpc/serialization/SubnetSerializer.java`, `SubnetParser.java`
    - _Requirements: 2.9, 2.10_
  - [x] 17.3 Implement `AttachmentSerializer` / `AttachmentParser` for JSON round-trip
    - Files: `src/main/java/com/mycloud/vpc/serialization/AttachmentSerializer.java`, `AttachmentParser.java`
    - _Requirements: 3.10, 3.11_
  - [x] 17.4 Implement `RouteDomainSerializer` / `RouteDomainParser` for JSON round-trip (including nested RouteEntries and NextHopIntent)
    - Files: `src/main/java/com/mycloud/vpc/serialization/RouteDomainSerializer.java`, `RouteDomainParser.java`
    - _Requirements: 4.8, 4.9_
  - [x] 17.5 Implement `SecurityGroupSerializer` / `SecurityGroupParser` for JSON round-trip (including nested rules)
    - Files: `src/main/java/com/mycloud/vpc/serialization/SecurityGroupSerializer.java`, `SecurityGroupParser.java`
    - _Requirements: 5.8, 5.9_
  - [x] 17.6 Implement `NetworkAclSerializer` / `NetworkAclParser` for JSON round-trip (including nested rules)
    - Files: `src/main/java/com/mycloud/vpc/serialization/NetworkAclSerializer.java`, `NetworkAclParser.java`
    - _Requirements: 6.7, 6.8_
  - [x] 17.7 Implement `PacketContextSerializer` / `PacketContextParser` for JSON round-trip
    - Files: `src/main/java/com/mycloud/vpc/serialization/PacketContextSerializer.java`, `PacketContextParser.java`
    - _Requirements: 9.10, 9.11_
  - [x] 17.8 Implement `FlowLogRecordSerializer` / `FlowLogRecordParser` for JSON round-trip
    - Files: `src/main/java/com/mycloud/vpc/serialization/FlowLogRecordSerializer.java`, `FlowLogRecordParser.java`
    - _Requirements: 11.5, 11.6_
  - [x] 17.9 Write property tests for JSON round-trip of all entities (jqwik)
    - **Property 9: VirtualNetwork round-trip — serialize then parse produces equivalent object**
    - **Property 10: Subnet round-trip — serialize then parse produces equivalent object**
    - **Property 11: Attachment round-trip — serialize then parse produces equivalent object**
    - **Property 12: RouteDomain round-trip — serialize then parse produces equivalent object**
    - **Property 13: SecurityGroup round-trip — serialize then parse produces equivalent object**
    - **Property 14: NetworkAcl round-trip — serialize then parse produces equivalent object**
    - **Property 15: PacketContext round-trip — serialize then parse produces equivalent object**
    - **Property 16: FlowLogRecord round-trip — serialize then parse produces equivalent object**
    - **Validates: Requirements 1.12, 2.11, 3.12, 4.10, 5.10, 6.9, 9.12, 11.7**

- [x] 18. Wire VpcService to ServiceRegistry and IAM
  - [x] 18.1 Register `VpcService` with `ServiceRegistry` from `com.mycloud.discovery`; integrate PEP/PDP authorization checks from `com.mycloud.security` for all mutating operations
    - _Requirements: 10.5_
  - [x] 18.2 Write unit tests for IAM integration (authorized vs unauthorized operations)
    - _Requirements: 10.5_

- [x] 19. Final checkpoint — Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

## Notes

- Tasks marked with `*` are optional and can be skipped for faster MVP
- Each task references specific requirements for traceability
- Checkpoints ensure incremental validation between major phases
- Property tests (jqwik) validate universal correctness properties: CidrBlock invariants, LPM determinism, NACL ordering, conntrack symmetry, and JSON round-trip
- Unit tests validate specific examples, edge cases, and error conditions
- The implementation language is Java (pure Java, no external dependencies beyond jqwik for testing)
- All repositories use InMemory implementations with ConcurrentHashMap
- Domain entities are Java records (immutable by default)
