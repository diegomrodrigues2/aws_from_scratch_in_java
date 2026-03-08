# Implementation Plan: Container Runtime Provider

## Overview

Replace the in-memory `MockVMMProvider` with a container-based `ContainerVMMProvider` that delegates VM lifecycle operations to Finch/nerdctl CLI via `ProcessBuilder`. Implementation proceeds bottom-up: config → CLI executor → product classes → provider → factory → integration → deployment topology. All new classes go in `com.mycloud.compute.vmm`. Tests use jqwik for property-based testing and JUnit 5 for unit tests.

## Tasks

- [x] 1. Implement ContainerRuntimeConfig and CLIExecutor
  - [x] 1.1 Create `ContainerRuntimeConfig` in `src/main/java/com/mycloud/compute/vmm/ContainerRuntimeConfig.java`
    - Immutable class with `cliBinary` (default `"finch"`) and `timeoutSeconds` (default `30`)
    - Default no-arg constructor delegates to `this("finch", 30)`
    - Validate `cliBinary` is non-null and non-blank in constructor; throw `IllegalArgumentException` otherwise
    - _Requirements: 1.1, 1.2, 1.3_

  - [x] 1.2 Write property test for config validation in `src/test/java/com/mycloud/compute/vmm/ContainerRuntimeConfigTest.java`
    - **Property 1: Config validation rejects invalid CLI binary names**
    - **Validates: Requirement 1.2**
    - Also add unit tests for default values (Req 1.1) and immutability (Req 1.3)

  - [x] 1.3 Create `CLIExecutor` in `src/main/java/com/mycloud/compute/vmm/CLIExecutor.java`
    - Package-private class, takes `ContainerRuntimeConfig` in constructor
    - `String execute(String... args)` method: prepends CLI binary, starts `ProcessBuilder`, captures stdout/stderr separately
    - On timeout: destroy process, throw `VMMException(transient=true)`
    - On non-zero exit: classify stderr for transient patterns (`"connection refused"`, `"daemon not running"`, `"timeout"`), throw `VMMException` with appropriate transient flag
    - On `IOException`: wrap in `VMMException(transient=true)`
    - On `InterruptedException`: throw `VMMException(transient=true)`, re-set interrupt flag
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 12.1, 12.2, 12.3, 12.4_

  - [x] 1.4 Write property test for CLI error classification in `src/test/java/com/mycloud/compute/vmm/CLIExecutorErrorClassificationTest.java`
    - **Property 2: CLI error classification by stderr content**
    - **Validates: Requirements 2.3, 2.4, 2.5**
    - Also add unit tests for timeout (Req 2.2), interrupted (Req 12.1), IOException (Req 12.4), image not found (Req 12.2), name conflict (Req 12.3)

- [x] 2. Checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [x] 3. Implement product classes (VirtualMachine, VirtualDisk, VirtualNetworkDevice)
  - [x] 3.1 Create `ContainerVirtualMachine` in `src/main/java/com/mycloud/compute/vmm/ContainerVirtualMachine.java`
    - Implements `VirtualMachine` interface
    - Fields: `instanceId`, `vCPUs`, `memoryMB`, `imageRef`, `AtomicReference<VMStatus> status`
    - Package-private `setStatus(VMStatus)` method for provider to update state
    - _Requirements: 3.2, 4.2, 5.2, 6.2, 7.2, 11.1_

  - [x] 3.2 Create `ContainerVirtualDisk` in `src/main/java/com/mycloud/compute/vmm/ContainerVirtualDisk.java`
    - Implements `VirtualDisk` interface
    - Fields: `diskId`, `sizeBytes`, `AtomicBoolean attached`
    - Package-private `setAttached(boolean)` method
    - Volume mount path derived as `/mnt/<diskId>`
    - _Requirements: 9.1_

  - [x] 3.3 Create `ContainerVirtualNetworkDevice` in `src/main/java/com/mycloud/compute/vmm/ContainerVirtualNetworkDevice.java`
    - Implements `VirtualNetworkDevice` interface
    - Fields: `deviceId`, `macAddress`, `AtomicBoolean attached`
    - Package-private `setAttached(boolean)` method
    - _Requirements: 10.1_

  - [x] 3.4 Write property test for factory product attributes in `src/test/java/com/mycloud/compute/vmm/ContainerVMMProviderFactoryTest.java`
    - **Property 7: Factory product attribute preservation**
    - **Validates: Requirements 9.1, 10.1**

- [x] 4. Implement ContainerVMMProvider
  - [x] 4.1 Create `ContainerVMMProvider` in `src/main/java/com/mycloud/compute/vmm/ContainerVMMProvider.java`
    - Implements `VMMProvider` interface
    - State Registry: three `ConcurrentHashMap` fields for VMs, attached disks (per instance), attached network devices (per instance)
    - Package-private constructor accepting `CLIExecutor` for testability
    - Implement `createVM`: validate no duplicate instanceId, build `run -d --name ...` command with `--volume` flags for pre-registered disks, execute via CLI, store `ContainerVirtualMachine` with status `STOPPED`
    - Implement `startVM`: validate instanceId exists, execute `start`, update status to `RUNNING`
    - Implement `stopVM`: validate instanceId exists, execute `stop`, update status to `STOPPED`
    - Implement `rebootVM`: validate instanceId exists, execute `restart`, update status to `RUNNING`
    - Implement `terminateVM`: validate instanceId exists, execute `rm -f`, set status `TERMINATED`, remove VM and all associated disks/networks from registry
    - Implement `getVMStatus`: execute `inspect --format '{{.State.Status}}'`, map CLI status string to `VMStatus`; on container-not-found error return `TERMINATED`; propagate transient errors
    - Implement `attachDisk`/`detachDisk`: type-check for `ContainerVirtualDisk`, validate instanceId, register/unregister in disk registry, update attached flag
    - Implement `attachNetworkDevice`/`detachNetworkDevice`: type-check for `ContainerVirtualNetworkDevice`, validate instanceId, execute `network connect/disconnect` if running, register/unregister in network registry, update attached flag
    - All operations on unknown instanceId throw `VMMException(transient=false)`
    - _Requirements: 3.1–3.5, 4.1–4.3, 5.1–5.3, 6.1–6.3, 7.1–7.4, 8.1–8.8, 9.2–9.5, 10.2–10.7, 11.1, 11.2_

  - [x] 4.2 Write property tests for lifecycle in `src/test/java/com/mycloud/compute/vmm/ContainerVMMProviderLifecycleTest.java`
    - **Property 3: Lifecycle command construction**
    - **Validates: Requirements 3.1, 4.1, 5.1, 6.1, 7.1**
    - Use a stub CLIExecutor that records commands

  - [x] 4.3 Write property tests for state transitions in `src/test/java/com/mycloud/compute/vmm/ContainerVMMProviderLifecycleTest.java`
    - **Property 4: Lifecycle state transitions in registry**
    - **Validates: Requirements 3.2, 4.2, 5.2, 6.2, 7.2**

  - [x] 4.4 Write property test for terminate cleanup in `src/test/java/com/mycloud/compute/vmm/ContainerVMMProviderLifecycleTest.java`
    - **Property 5: Terminate removes VM and all associated resources**
    - **Validates: Requirements 7.2, 7.3**

  - [x] 4.5 Write property test for pre-registered volumes in `src/test/java/com/mycloud/compute/vmm/ContainerVMMProviderLifecycleTest.java`
    - **Property 10: Pre-registered volumes included in create command**
    - **Validates: Requirement 3.5**

  - [x] 4.6 Write property test for transient error propagation in `src/test/java/com/mycloud/compute/vmm/ContainerVMMProviderLifecycleTest.java`
    - **Property 11: Transient CLI errors propagate as transient VMMExceptions**
    - **Validates: Requirements 3.4, 8.8**

  - [x] 4.7 Write property test for status mapping in `src/test/java/com/mycloud/compute/vmm/ContainerVMMProviderStatusMappingTest.java`
    - **Property 6: CLI status string to VMStatus mapping**
    - **Validates: Requirements 8.2, 8.3, 8.4, 8.5, 8.6**

  - [x] 4.8 Write property test for disk round trip in `src/test/java/com/mycloud/compute/vmm/ContainerVMMProviderDiskTest.java`
    - **Property 8: Disk attach/detach round trip**
    - **Validates: Requirements 9.3, 9.4**
    - Also add unit tests for type-check rejection (Req 9.2) and unknown instanceId (Req 9.5)

  - [x] 4.9 Write property test for network device round trip in `src/test/java/com/mycloud/compute/vmm/ContainerVMMProviderNetworkTest.java`
    - **Property 9: Network device attach/detach round trip**
    - **Validates: Requirements 10.3, 10.4, 10.5, 10.6**
    - Also add unit tests for type-check rejection (Req 10.2) and unknown instanceId (Req 10.7)

- [x] 5. Checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [x] 6. Implement ContainerVMMProviderFactory and factory registration
  - [x] 6.1 Create `ContainerVMMProviderFactory` in `src/main/java/com/mycloud/compute/vmm/ContainerVMMProviderFactory.java`
    - Implements `VMMProviderFactory` interface
    - No-arg constructor uses default `ContainerRuntimeConfig`; overloaded constructor accepts custom config
    - `createProvider()`: execute `<cli> info` via CLIExecutor to verify runtime availability; throw `VMMException` with descriptive message if unavailable; return new `ContainerVMMProvider`
    - `createDisk(diskId, sizeBytes)`: return new `ContainerVirtualDisk`
    - `createNetworkDevice(deviceId, macAddress)`: return new `ContainerVirtualNetworkDevice`
    - _Requirements: 9.1, 10.1, 14.1, 14.2_

  - [x] 6.2 Write unit tests for factory runtime check in `src/test/java/com/mycloud/compute/vmm/ContainerVMMProviderFactoryTest.java`
    - Test that `createProvider()` throws `VMMException` when runtime is unavailable (Req 14.2)
    - Test that `createProvider()` succeeds when runtime is reachable (Req 14.1)

  - [x] 6.3 Modify `ComputeServiceConfig` in `src/main/java/com/mycloud/compute/ComputeServiceConfig.java`
    - Add optional `java.util.function.Supplier<VMMProviderFactory> vmmProviderFactorySupplier` parameter (nullable)
    - Add backward-compatible 6-arg constructor that delegates to the new 7-arg constructor with `null` supplier
    - _Requirements: 13.1_

  - [x] 6.4 Modify `ComputeServiceFactory.seedDemoData()` in `src/main/java/com/mycloud/compute/ComputeServiceFactory.java`
    - Replace hardcoded `new MockVMMProviderFactory()` with: use `config.vmmProviderFactorySupplier().get()` when supplier is non-null, otherwise default to `new MockVMMProviderFactory()`
    - Pass the config through to `seedDemoData` or resolve the factory in `create()` and pass it down
    - _Requirements: 13.2, 13.3, 13.4_

  - [x] 6.5 Write unit tests for factory registration in `src/test/java/com/mycloud/compute/vmm/ComputeServiceConfigFactoryTest.java`
    - Test that default config (no supplier) results in `MockVMMProviderFactory` being used (Req 13.3)
    - Test that provided supplier is used when present (Req 13.2)
    - Test backward compatibility of 6-arg constructor (Req 13.1)

- [x] 7. Checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [x] 8. Update deployment topology for host-native backend
  - [x] 8.1 Modify `docker-compose.yml`
    - Remove the `dataplane` service definition
    - Remove the `mycloud-net` network definition
    - Remove `depends_on` and `networks` from `webapp` service
    - Add `extra_hosts: ["host.docker.internal:host-gateway"]` to `webapp` service
    - _Requirements: 15.1, 15.2, 15.4, 15.7_

  - [x] 8.2 Modify `webapp/nginx.conf`
    - Change `proxy_pass` target from `http://dataplane:8080` to `http://host.docker.internal:8080`
    - _Requirements: 15.3_

- [x] 9. Final checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

## Notes

- Tasks marked with `*` are optional and can be skipped for faster MVP
- Each task references specific requirements for traceability
- Property tests use jqwik `@Property` with `@ForAll` and custom `Arbitrary` providers
- `CLIExecutor` is injected via package-private constructor in `ContainerVMMProvider` to enable testing with a stub executor
- `Dockerfile.backend` is preserved as-is (Req 15.5) — no task needed since no changes are required
- Req 15.6 describes a developer workflow instruction, not a code task
