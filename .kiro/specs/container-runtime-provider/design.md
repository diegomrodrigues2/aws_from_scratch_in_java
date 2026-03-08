# Design Document: Container Runtime Provider

## Overview

This design describes the implementation of a container-based `VMMProvider` that replaces the in-memory `MockVMMProvider` with real container lifecycle management via Finch/nerdctl CLI. The new provider implements the existing `VMMProviderFactory` and `VMMProvider` Abstract Factory interfaces, mapping VM operations (create, start, stop, reboot, terminate, inspect) to container CLI commands executed through `ProcessBuilder`.

The architecture follows the same patterns established by the Mock implementation: a factory creates a provider and product objects (VM, disk, network device), the provider manages lifecycle via an internal state registry, and all errors are classified as transient or terminal via `VMMException.isTransient()`.

No existing interfaces or control plane components are modified. The only integration points are:
1. Adding a `VMMProviderFactory` supplier to `ComputeServiceConfig`
2. Using the configured factory in `ComputeServiceFactory.seedDemoData()`
3. Updating `docker-compose.yml` and `nginx.conf` for host-native backend execution

## Architecture

```mermaid
graph TD
    subgraph Control Plane [Unchanged]
        O[Orchestrator]
        HA[HostAgent]
        RA[RuntimeAdapter]
    end

    subgraph Container VMM Family [New]
        CF[ContainerVMMProviderFactory]
        CP[ContainerVMMProvider]
        CVM[ContainerVirtualMachine]
        CVD[ContainerVirtualDisk]
        CVND[ContainerVirtualNetworkDevice]
        CRC[ContainerRuntimeConfig]
        CE[CLIExecutor]
    end

    subgraph External
        CLI[finch / nerdctl CLI]
        CR[containerd Runtime]
    end

    HA -->|constructor injection| CF
    CF -->|createProvider| CP
    CF -->|createDisk| CVD
    CF -->|createNetworkDevice| CVND
    RA -->|VMMProvider interface| CP
    CP -->|delegates| CE
    CE -->|ProcessBuilder| CLI
    CLI --> CR
    CP -->|reads config| CRC
    CP -->|tracks state| CVM
```

### Key Design Decisions

1. **CLI delegation via ProcessBuilder**: No native containerd API binding. The CLI is the stable interface shared by both `finch` and `nerdctl`. This avoids external dependencies (Java 17, no libs).

2. **State Registry pattern**: Like `MockVMMProvider`, `ContainerVMMProvider` maintains an in-memory `ConcurrentHashMap` registry of `ContainerVirtualMachine`, attached disks, and network devices. The CLI is the source of truth for container status (`getVMStatus` calls `inspect`), but the registry tracks metadata the CLI doesn't expose (vCPUs, memoryMB, attached disks/networks).

3. **Pre-registration of disks/networks**: Disks and network devices can be attached before the container is created. They are stored in the registry and included as `--volume` flags or `network connect` commands at creation/start time. This matches the Orchestrator's workflow where resources are attached before the VM is started.

4. **Error classification at the CLI boundary**: The `CLIExecutor` classifies errors based on stderr content patterns. Transient errors (timeout, daemon unavailable, interrupted) allow retry; terminal errors (image not found, name conflict) do not.

## Components and Interfaces

### ContainerRuntimeConfig

Immutable configuration record for the container runtime provider.

```java
package com.mycloud.compute.vmm;

public final class ContainerRuntimeConfig {
    private final String cliBinary;      // "finch" or "nerdctl"
    private final int timeoutSeconds;    // default 30

    public ContainerRuntimeConfig(String cliBinary, int timeoutSeconds) { ... }
    public ContainerRuntimeConfig() { this("finch", 30); }

    public String cliBinary() { return cliBinary; }
    public int timeoutSeconds() { return timeoutSeconds; }
}
```

Validates that `cliBinary` is non-null and non-empty at construction time. Throws `IllegalArgumentException` otherwise.

### CLIExecutor

Internal component that wraps `ProcessBuilder` for executing container CLI commands.

```java
package com.mycloud.compute.vmm;

final class CLIExecutor {
    CLIExecutor(ContainerRuntimeConfig config) { ... }

    /** Executes a CLI command and returns stdout. Throws VMMException on failure. */
    String execute(String... args) throws VMMException { ... }
}
```

Behavior:
- Prepends the configured CLI binary to the args array
- Starts a `Process` via `ProcessBuilder`, captures stdout and stderr separately
- Waits for completion with the configured timeout
- On timeout: destroys the process, throws `VMMException(transient=true)`
- On non-zero exit: inspects stderr for transient patterns (`"connection refused"`, `"daemon not running"`, `"timeout"`), throws `VMMException` with appropriate transient flag
- On `IOException` starting the process: wraps in `VMMException(transient=true)`
- On `InterruptedException`: throws `VMMException(transient=true)`, re-sets interrupt flag

### ContainerVMMProviderFactory

```java
package com.mycloud.compute.vmm;

public class ContainerVMMProviderFactory implements VMMProviderFactory {
    public ContainerVMMProviderFactory() { this(new ContainerRuntimeConfig()); }
    public ContainerVMMProviderFactory(ContainerRuntimeConfig config) { ... }

    @Override public VMMProvider createProvider() { ... }       // verifies runtime via `cli info`
    @Override public VirtualDisk createDisk(String diskId, long sizeBytes) { ... }
    @Override public VirtualNetworkDevice createNetworkDevice(String deviceId, String macAddress) { ... }
}
```

`createProvider()` executes `<cli> info` to verify the runtime is reachable before returning a `ContainerVMMProvider`. Throws `VMMException` if the runtime is unavailable.

### ContainerVMMProvider

```java
package com.mycloud.compute.vmm;

public class ContainerVMMProvider implements VMMProvider {
    // State Registry
    private final ConcurrentHashMap<String, ContainerVirtualMachine> vms;
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ContainerVirtualDisk>> attachedDisks;
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ContainerVirtualNetworkDevice>> attachedNetDevices;
    private final CLIExecutor cli;
}
```


Operation mapping:

| VMMProvider Method | CLI Command | Post-State |
|---|---|---|
| `createVM(id, vCPUs, mem, image)` | `<cli> run -d --name <id> --cpus <vCPUs> --memory <mem>m [--volume ...] <image> sleep infinity` | STOPPED in registry |
| `startVM(id)` | `<cli> start <id>` | RUNNING |
| `stopVM(id)` | `<cli> stop <id>` | STOPPED |
| `rebootVM(id)` | `<cli> restart <id>` | RUNNING |
| `terminateVM(id)` | `<cli> rm -f <id>` | TERMINATED, removed from registry |
| `getVMStatus(id)` | `<cli> inspect --format '{{.State.Status}}' <id>` | Maps to VMStatus |
| `attachNetworkDevice(id, dev)` (running) | `<cli> network connect <devId> <id>` | Registered |
| `detachNetworkDevice(id, devId)` (running) | `<cli> network disconnect <devId> <id>` | Unregistered |

Status mapping from `inspect` output:

| CLI Status | VMStatus |
|---|---|
| `"running"` | `RUNNING` |
| `"exited"`, `"stopped"` | `STOPPED` |
| `"created"` | `CREATING` |
| `"restarting"` | `REBOOTING` |
| `"paused"` | `STOPPED` |
| Container not found | `TERMINATED` |

### ContainerVirtualMachine

```java
package com.mycloud.compute.vmm;

public class ContainerVirtualMachine implements VirtualMachine {
    private final String instanceId;
    private final int vCPUs;
    private final long memoryMB;
    private final String imageRef;
    private final AtomicReference<VMStatus> status;

    void setStatus(VMStatus newStatus) { status.set(newStatus); }
}
```

Follows the same pattern as `MockVirtualMachine`. Thread-safe status via `AtomicReference`.

### ContainerVirtualDisk

```java
package com.mycloud.compute.vmm;

public class ContainerVirtualDisk implements VirtualDisk {
    private final String diskId;
    private final long sizeBytes;
    private final AtomicBoolean attached;

    void setAttached(boolean value) { attached.set(value); }
}
```

Represents a named volume. The volume mount path is derived as `/mnt/<diskId>`.

### ContainerVirtualNetworkDevice

```java
package com.mycloud.compute.vmm;

public class ContainerVirtualNetworkDevice implements VirtualNetworkDevice {
    private final String deviceId;
    private final String macAddress;
    private final AtomicBoolean attached;

    void setAttached(boolean value) { attached.set(value); }
}
```

Represents a container network attachment. The `deviceId` maps to the network name used in `network connect/disconnect` commands.

### ComputeServiceConfig Changes

Add an optional `VMMProviderFactory` supplier:

```java
public record ComputeServiceConfig(
    LockManager lockManager,
    ServiceRegistry serviceRegistry,
    LoadBalancer loadBalancer,
    PolicyEnforcementPoint pep,
    MetricsCollector metricsCollector,
    RouteTable routeTable,
    java.util.function.Supplier<VMMProviderFactory> vmmProviderFactorySupplier  // new, nullable
) {
    // Backward-compatible constructor (existing 6-arg)
    public ComputeServiceConfig(LockManager lockManager, ServiceRegistry serviceRegistry,
            LoadBalancer loadBalancer, PolicyEnforcementPoint pep,
            MetricsCollector metricsCollector, RouteTable routeTable) {
        this(lockManager, serviceRegistry, loadBalancer, pep, metricsCollector, routeTable, null);
    }
}
```

### ComputeServiceFactory Changes

In `seedDemoData()`, replace the hardcoded `new MockVMMProviderFactory()` with the configured factory supplier:

```java
// Before:
HostAgent agent = new HostAgent(hostId, new MockVMMProviderFactory(), serviceRegistry);

// After:
VMMProviderFactory factory = config.vmmProviderFactorySupplier() != null
    ? config.vmmProviderFactorySupplier().get()
    : new MockVMMProviderFactory();
HostAgent agent = new HostAgent(hostId, factory, serviceRegistry);
```

### Deployment Topology Changes

**docker-compose.yml**: Remove `dataplane` service and `mycloud-net` network. Keep only `webapp` with `extra_hosts` mapping.

```yaml
services:
  webapp:
    build:
      context: .
      dockerfile: Dockerfile.frontend
    ports:
      - "3000:3000"
    extra_hosts:
      - "host.docker.internal:host-gateway"
```

**webapp/nginx.conf**: Proxy API to host backend.

```nginx
location /api/ {
    proxy_pass http://host.docker.internal:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
}
```

**Dockerfile.backend**: Preserved as-is for CI/production builds.

## Data Models

### State Registry Structure

```mermaid
classDiagram
    class ContainerVMMProvider {
        -ConcurrentHashMap~String, ContainerVirtualMachine~ vms
        -ConcurrentHashMap~String, ConcurrentHashMap~ attachedDisks
        -ConcurrentHashMap~String, ConcurrentHashMap~ attachedNetDevices
        -CLIExecutor cli
    }

    class ContainerVirtualMachine {
        -String instanceId
        -int vCPUs
        -long memoryMB
        -String imageRef
        -AtomicReference~VMStatus~ status
    }

    class ContainerVirtualDisk {
        -String diskId
        -long sizeBytes
        -AtomicBoolean attached
    }

    class ContainerVirtualNetworkDevice {
        -String deviceId
        -String macAddress
        -AtomicBoolean attached
    }

    ContainerVMMProvider "1" --> "*" ContainerVirtualMachine : vms registry
    ContainerVMMProvider "1" --> "*" ContainerVirtualDisk : per-instance disks
    ContainerVMMProvider "1" --> "*" ContainerVirtualNetworkDevice : per-instance networks
```

### CLIExecutor Result (Internal)

The `CLIExecutor` returns stdout as a `String` on success. On failure, it throws `VMMException` with:
- `message`: stderr content or timeout description
- `transient_`: determined by error classification logic
- `cause`: original `IOException` or `InterruptedException` when applicable

### Error Classification Rules

| Condition | transient_ | Rationale |
|---|---|---|
| CLI timeout exceeded | `true` | Temporary; retry may succeed |
| stderr contains "connection refused" | `true` | Daemon temporarily unavailable |
| stderr contains "daemon not running" | `true` | Daemon starting up |
| stderr contains "timeout" | `true` | Network/process timeout |
| `InterruptedException` | `true` | Thread interrupted; retry safe |
| `IOException` starting process | `true` | Temporary OS resource issue |
| stderr contains "not found" (image) | `false` | Image doesn't exist; won't self-resolve |
| stderr contains "already in use" / name conflict | `false` | Duplicate name; logic error |
| All other non-zero exits | `false` | Unknown terminal error |


## Correctness Properties

*A property is a characteristic or behavior that should hold true across all valid executions of a system — essentially, a formal statement about what the system should do. Properties serve as the bridge between human-readable specifications and machine-verifiable correctness guarantees.*

### Property 1: Config validation rejects invalid CLI binary names

*For any* string that is null or empty (including whitespace-only), constructing a `ContainerRuntimeConfig` with that string as the CLI binary name should throw an `IllegalArgumentException`, and the config should not be created.

**Validates: Requirements 1.2**

### Property 2: CLI error classification by stderr content

*For any* non-zero exit code and any stderr string, the `CLIExecutor` should throw a `VMMException` where `isTransient()` returns `true` if and only if the stderr contains at least one of the transient patterns ("connection refused", "daemon not running", "timeout"), and `false` otherwise. The exception message should contain the stderr content.

**Validates: Requirements 2.3, 2.4, 2.5**

### Property 3: Lifecycle command construction

*For any* valid instanceId, vCPUs, memoryMB, and imageRef, the CLI command constructed by each lifecycle operation should match the expected format:
- `createVM` → `<cli> run -d --name <instanceId> --cpus <vCPUs> --memory <memoryMB>m <imageRef> sleep infinity`
- `startVM` → `<cli> start <instanceId>`
- `stopVM` → `<cli> stop <instanceId>`
- `rebootVM` → `<cli> restart <instanceId>`
- `terminateVM` → `<cli> rm -f <instanceId>`

**Validates: Requirements 3.1, 4.1, 5.1, 6.1, 7.1**

### Property 4: Lifecycle state transitions in registry

*For any* registered VM in the State_Registry, executing a lifecycle operation should update the VM's status to the correct post-state: `createVM` → `STOPPED`, `startVM` → `RUNNING`, `stopVM` → `STOPPED`, `rebootVM` → `RUNNING`, `terminateVM` → `TERMINATED` (and removed from registry).

**Validates: Requirements 3.2, 4.2, 5.2, 6.2, 7.2**

### Property 5: Terminate removes VM and all associated resources

*For any* VM with any number of attached disks and network devices, calling `terminateVM` should remove the VM entry, all associated disk entries, and all associated network device entries from the State_Registry.

**Validates: Requirements 7.2, 7.3**

### Property 6: CLI status string to VMStatus mapping

*For any* known CLI status string from the set {"running", "exited", "stopped", "created", "restarting", "paused"}, the `ContainerVMMProvider` status mapping should return the correct `VMStatus`: "running"→RUNNING, "exited"/"stopped"→STOPPED, "created"→CREATING, "restarting"→REBOOTING, "paused"→STOPPED.

**Validates: Requirements 8.2, 8.3, 8.4, 8.5, 8.6**

### Property 7: Factory product attribute preservation

*For any* diskId and sizeBytes, `createDisk` should return a `ContainerVirtualDisk` whose `getDiskId()` equals the input diskId and `getSizeBytes()` equals the input sizeBytes. Similarly, *for any* deviceId and macAddress, `createNetworkDevice` should return a `ContainerVirtualNetworkDevice` whose `getDeviceId()` equals the input deviceId and `getMacAddress()` equals the input macAddress.

**Validates: Requirements 9.1, 10.1**

### Property 8: Disk attach/detach round trip

*For any* registered VM and any `ContainerVirtualDisk`, attaching the disk should make `isAttached()` return `true` and the disk should appear in the registry for that instance. Subsequently detaching the same disk should make `isAttached()` return `false` and the disk should no longer appear in the registry.

**Validates: Requirements 9.3, 9.4**

### Property 9: Network device attach/detach round trip

*For any* registered VM and any `ContainerVirtualNetworkDevice`, attaching the device should make `isAttached()` return `true` and the device should appear in the registry. Subsequently detaching the same device should make `isAttached()` return `false` and the device should no longer appear in the registry.

**Validates: Requirements 10.3, 10.4, 10.5, 10.6**

### Property 10: Pre-registered volumes included in create command

*For any* set of `ContainerVirtualDisk` instances attached to an instanceId before `createVM` is called, the resulting `run` command should include a `--volume <diskId>:/mnt/<diskId>` flag for each pre-registered disk.

**Validates: Requirements 3.5**

### Property 11: Transient CLI errors propagate as transient VMMExceptions

*For any* VMMProvider operation, when the underlying `CLIExecutor` throws a `VMMException` with `isTransient()` returning `true`, the provider should propagate a `VMMException` that also has `isTransient()` returning `true`.

**Validates: Requirements 3.4, 8.8**

## Error Handling

### Error Flow

```mermaid
flowchart TD
    A[VMMProvider operation called] --> B[CLIExecutor.execute]
    B --> C{Process started?}
    C -->|IOException| D[VMMException transient=true]
    C -->|Yes| E{Process completed in time?}
    E -->|Timeout| F[Destroy process → VMMException transient=true]
    E -->|InterruptedException| G[VMMException transient=true, re-set interrupt flag]
    E -->|Yes| H{Exit code == 0?}
    H -->|Yes| I[Return stdout]
    H -->|No| J{Stderr matches transient pattern?}
    J -->|Yes| K[VMMException transient=true]
    J -->|No| L[VMMException transient=false]
```

### Error Handling Strategy

1. **CLIExecutor** is the single error boundary. All process-level errors are caught here and converted to `VMMException` with appropriate transient classification.

2. **ContainerVMMProvider** adds registry-level validation errors (unknown instanceId, duplicate instanceId, incompatible type) as terminal `VMMException(transient=false)`. CLI errors from the executor are propagated unchanged.

3. **ContainerVMMProviderFactory.createProvider()** performs a health check (`cli info`). If the runtime is unreachable, it throws a `VMMException` with a descriptive message before any provider is returned.

4. **Unknown instance operations**: All lifecycle, disk, and network operations on an instanceId not in the State_Registry throw `VMMException(transient=false)`. This matches the `MockVMMProvider` behavior.

5. **Type safety**: `attachDisk` and `attachNetworkDevice` verify the product type matches (`instanceof ContainerVirtualDisk` / `ContainerVirtualNetworkDevice`). Mismatches throw `VMMException(transient=false)`.

## Testing Strategy

### Property-Based Testing

Library: **jqwik** (Java property-based testing framework, integrates with JUnit 5)

Each correctness property from the design document will be implemented as a single `@Property` test with a minimum of 100 tries. Tests will use jqwik's `@ForAll` annotation with custom `Arbitrary` providers for generating:
- Random instanceIds (alphanumeric strings)
- Random vCPUs (1-64), memoryMB (128-262144)
- Random imageRef strings
- Random diskId/sizeBytes, deviceId/macAddress
- Random stderr strings with/without transient patterns
- Random CLI status strings from the known set

Each property test will be tagged with a comment referencing the design property:
```java
// Feature: container-runtime-provider, Property 1: Config validation rejects invalid CLI binary names
@Property(tries = 100)
void configRejectsInvalidCliBinary(@ForAll("invalidCliBinaryNames") String cliBinary) { ... }
```

To test `ContainerVMMProvider` without real CLI execution, the `CLIExecutor` will be injected as a dependency (package-private constructor), allowing tests to substitute a mock/stub executor that records commands and returns configurable responses.

### Unit Testing

Unit tests complement property tests for:
- Specific examples: default config values (Req 1.1), factory defaults to Mock when no supplier (Req 13.3)
- Edge cases: duplicate createVM (Req 3.3), unknown instanceId across all operations (Req 4.3, 5.3, 6.3, 7.4, 9.5, 10.7), incompatible disk/network type (Req 9.2, 10.2), container not found on inspect (Req 8.7), runtime unavailable on createProvider (Req 14.2), interrupted process (Req 12.1), IOException on process start (Req 12.4)
- Integration: ComputeServiceConfig backward compatibility (Req 13.1), seedDemoData uses configured factory (Req 13.2)
- Deployment: docker-compose.yml structure validation (Req 15.1, 15.2, 15.4, 15.7), nginx.conf proxy target (Req 15.3)

### Test Organization

```
src/test/java/com/mycloud/compute/vmm/
├── ContainerRuntimeConfigTest.java          # Property 1 + default examples
├── CLIExecutorErrorClassificationTest.java  # Property 2 + edge cases (timeout, interrupt, IOException)
├── ContainerVMMProviderLifecycleTest.java   # Properties 3, 4, 5, 10, 11
├── ContainerVMMProviderStatusMappingTest.java # Property 6
├── ContainerVMMProviderFactoryTest.java     # Property 7 + runtime check examples
├── ContainerVMMProviderDiskTest.java        # Property 8 + type check edge cases
├── ContainerVMMProviderNetworkTest.java     # Property 9 + type check edge cases
└── ComputeServiceConfigFactoryTest.java     # Factory registration examples (Req 13)
```
