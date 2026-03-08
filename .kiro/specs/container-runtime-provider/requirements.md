# Requirements Document

## Introduction

This feature replaces the in-memory `MockVMMProvider` with a container-based runtime provider that uses Finch (or nerdctl/containerd) to provide real process isolation via Linux containers. The new `ContainerVMMProvider` implements the existing `VMMProvider` and `VMMProviderFactory` Abstract Factory interfaces, mapping VM lifecycle operations to container CLI commands executed via `ProcessBuilder`. The existing control plane (HostAgent, RuntimeAdapter, Orchestrator, etc.) remains unchanged — only a new factory family is added and the `ComputeServiceFactory` is updated to accept a configurable factory.

## Glossary

- **Container_CLI**: The command-line tool used to manage containers. Supported values: `finch` and `nerdctl`. Both share the same command syntax (nerdctl-compatible).
- **ContainerVMMProvider**: The concrete `VMMProvider` implementation that delegates VM lifecycle operations to the Container_CLI via `ProcessBuilder`.
- **ContainerVMMProviderFactory**: The concrete `VMMProviderFactory` implementation that creates `ContainerVMMProvider`, `ContainerVirtualDisk`, and `ContainerVirtualNetworkDevice` instances.
- **ContainerRuntimeConfig**: An immutable configuration object that holds the CLI binary path, default command timeout, and other runtime settings for the ContainerVMMProvider.
- **ContainerVirtualMachine**: The concrete `VirtualMachine` implementation that tracks container state (instanceId, vCPUs, memoryMB, imageRef, status).
- **ContainerVirtualDisk**: The concrete `VirtualDisk` implementation representing a named volume managed by the Container_CLI.
- **ContainerVirtualNetworkDevice**: The concrete `VirtualNetworkDevice` implementation representing a container network attachment.
- **CLI_Executor**: An internal component responsible for executing Container_CLI commands via `ProcessBuilder`, capturing stdout/stderr, enforcing timeouts, and classifying errors as transient or terminal.
- **VMMException**: The existing runtime exception with a `transient_` flag. Transient errors (e.g., CLI timeout, temporary daemon unavailability) allow retry; terminal errors (e.g., image not found, invalid container ID) do not.
- **State_Registry**: A thread-safe `ConcurrentHashMap`-based in-memory registry that tracks container metadata (ContainerVirtualMachine, attached disks, attached network devices) for the ContainerVMMProvider.

## Requirements

### Requirement 1: Container Runtime Configuration

**User Story:** As a platform operator, I want to configure which container CLI binary to use and its runtime parameters, so that the provider works with both Finch and nerdctl without code changes.

#### Acceptance Criteria

1. THE ContainerRuntimeConfig SHALL accept a CLI binary name (defaulting to `finch`) and a command timeout in seconds (defaulting to 30).
2. WHEN the ContainerRuntimeConfig is constructed, THE ContainerRuntimeConfig SHALL validate that the CLI binary name is non-null and non-empty.
3. THE ContainerRuntimeConfig SHALL be immutable after construction.

### Requirement 2: CLI Command Execution

**User Story:** As a developer, I want a reliable mechanism to execute container CLI commands and capture their output, so that all VMMProvider operations can delegate to the container runtime.

#### Acceptance Criteria

1. WHEN a CLI command is executed, THE CLI_Executor SHALL invoke the Container_CLI binary via `ProcessBuilder`, capture stdout and stderr, and return the exit code along with the captured output.
2. WHEN a CLI command exceeds the configured timeout, THE CLI_Executor SHALL destroy the process and throw a VMMException with `transient_` set to `true`.
3. WHEN a CLI command returns a non-zero exit code, THE CLI_Executor SHALL throw a VMMException with the stderr content as the message.
4. WHEN a CLI command fails with a non-zero exit code and the stderr contains "connection refused", "daemon not running", or "timeout", THE CLI_Executor SHALL set `transient_` to `true` on the thrown VMMException.
5. WHEN a CLI command fails with a non-zero exit code and the stderr does not match any transient error pattern, THE CLI_Executor SHALL set `transient_` to `false` on the thrown VMMException.
6. THE CLI_Executor SHALL redirect the `ProcessBuilder` error stream so that stderr is captured separately from stdout.

### Requirement 3: Container Lifecycle — Create

**User Story:** As the RuntimeAdapter, I want to create a container with specified resource constraints and image, so that the container acts as an isolated compute instance.

#### Acceptance Criteria

1. WHEN `createVM(instanceId, vCPUs, memoryMB, imageRef)` is called, THE ContainerVMMProvider SHALL execute `<cli> run -d --name <instanceId> --cpus <vCPUs> --memory <memoryMB>m <imageRef> sleep infinity` via the CLI_Executor.
2. WHEN `createVM` is called, THE ContainerVMMProvider SHALL store a ContainerVirtualMachine in the State_Registry with status `STOPPED` after successful container creation.
3. WHEN `createVM` is called with an instanceId that already exists in the State_Registry, THE ContainerVMMProvider SHALL throw a VMMException with `transient_` set to `false`.
4. WHEN the CLI_Executor reports a transient error during `createVM`, THE ContainerVMMProvider SHALL propagate the VMMException with `transient_` set to `true`.
5. WHEN `createVM` is called, THE ContainerVMMProvider SHALL include all pre-registered volume mounts (from prior `attachDisk` calls for that instanceId) as `--volume` flags in the container run command.

### Requirement 4: Container Lifecycle — Start

**User Story:** As the RuntimeAdapter, I want to start a stopped container, so that the instance transitions to the RUNNING state.

#### Acceptance Criteria

1. WHEN `startVM(instanceId)` is called, THE ContainerVMMProvider SHALL execute `<cli> start <instanceId>` via the CLI_Executor.
2. WHEN `startVM` completes successfully, THE ContainerVMMProvider SHALL update the ContainerVirtualMachine status to `RUNNING` in the State_Registry.
3. WHEN `startVM` is called with an instanceId not present in the State_Registry, THE ContainerVMMProvider SHALL throw a VMMException with `transient_` set to `false`.

### Requirement 5: Container Lifecycle — Stop

**User Story:** As the RuntimeAdapter, I want to stop a running container, so that the instance transitions to the STOPPED state.

#### Acceptance Criteria

1. WHEN `stopVM(instanceId)` is called, THE ContainerVMMProvider SHALL execute `<cli> stop <instanceId>` via the CLI_Executor.
2. WHEN `stopVM` completes successfully, THE ContainerVMMProvider SHALL update the ContainerVirtualMachine status to `STOPPED` in the State_Registry.
3. WHEN `stopVM` is called with an instanceId not present in the State_Registry, THE ContainerVMMProvider SHALL throw a VMMException with `transient_` set to `false`.

### Requirement 6: Container Lifecycle — Reboot

**User Story:** As the RuntimeAdapter, I want to restart a container, so that the instance reboots without being destroyed.

#### Acceptance Criteria

1. WHEN `rebootVM(instanceId)` is called, THE ContainerVMMProvider SHALL execute `<cli> restart <instanceId>` via the CLI_Executor.
2. WHEN `rebootVM` completes successfully, THE ContainerVMMProvider SHALL update the ContainerVirtualMachine status to `RUNNING` in the State_Registry.
3. WHEN `rebootVM` is called with an instanceId not present in the State_Registry, THE ContainerVMMProvider SHALL throw a VMMException with `transient_` set to `false`.

### Requirement 7: Container Lifecycle — Terminate

**User Story:** As the RuntimeAdapter, I want to forcefully remove a container, so that the instance is permanently destroyed and resources are released.

#### Acceptance Criteria

1. WHEN `terminateVM(instanceId)` is called, THE ContainerVMMProvider SHALL execute `<cli> rm -f <instanceId>` via the CLI_Executor.
2. WHEN `terminateVM` completes successfully, THE ContainerVMMProvider SHALL update the ContainerVirtualMachine status to `TERMINATED` and remove the entry from the State_Registry.
3. WHEN `terminateVM` completes successfully, THE ContainerVMMProvider SHALL remove all associated disk and network device entries from the State_Registry.
4. WHEN `terminateVM` is called with an instanceId not present in the State_Registry, THE ContainerVMMProvider SHALL throw a VMMException with `transient_` set to `false`.

### Requirement 8: Container Status Inspection

**User Story:** As the RuntimeAdapter, I want to query the real container status from the runtime, so that the HostAgent can report accurate observed state.

#### Acceptance Criteria

1. WHEN `getVMStatus(instanceId)` is called, THE ContainerVMMProvider SHALL execute `<cli> inspect --format '{{.State.Status}}' <instanceId>` via the CLI_Executor.
2. WHEN the inspect command returns "running", THE ContainerVMMProvider SHALL return `VMStatus.RUNNING`.
3. WHEN the inspect command returns "exited" or "stopped", THE ContainerVMMProvider SHALL return `VMStatus.STOPPED`.
4. WHEN the inspect command returns "created", THE ContainerVMMProvider SHALL return `VMStatus.CREATING`.
5. WHEN the inspect command returns "restarting", THE ContainerVMMProvider SHALL return `VMStatus.REBOOTING`.
6. WHEN the inspect command returns "paused", THE ContainerVMMProvider SHALL return `VMStatus.STOPPED`.
7. WHEN the inspect command fails because the container does not exist, THE ContainerVMMProvider SHALL return `VMStatus.TERMINATED`.
8. WHEN the inspect command fails with a transient error, THE ContainerVMMProvider SHALL throw a VMMException with `transient_` set to `true`.

### Requirement 9: Volume (Disk) Management

**User Story:** As the Orchestrator, I want to attach and detach volumes to containers, so that instances have persistent storage.

#### Acceptance Criteria

1. THE ContainerVMMProviderFactory SHALL create ContainerVirtualDisk instances with the specified diskId and sizeBytes.
2. WHEN `attachDisk(instanceId, disk)` is called and the disk is not a ContainerVirtualDisk, THE ContainerVMMProvider SHALL throw a VMMException with `transient_` set to `false`.
3. WHEN `attachDisk(instanceId, disk)` is called, THE ContainerVMMProvider SHALL register the volume mount in the State_Registry for inclusion at container creation time.
4. WHEN `detachDisk(instanceId, diskId)` is called, THE ContainerVMMProvider SHALL remove the volume mount from the State_Registry and mark the disk as detached.
5. WHEN `attachDisk` or `detachDisk` is called with an instanceId not present in the State_Registry, THE ContainerVMMProvider SHALL throw a VMMException with `transient_` set to `false`.

### Requirement 10: Network Device Management

**User Story:** As the Orchestrator, I want to attach and detach network devices to containers, so that instances have network connectivity.

#### Acceptance Criteria

1. THE ContainerVMMProviderFactory SHALL create ContainerVirtualNetworkDevice instances with the specified deviceId and macAddress.
2. WHEN `attachNetworkDevice(instanceId, device)` is called and the device is not a ContainerVirtualNetworkDevice, THE ContainerVMMProvider SHALL throw a VMMException with `transient_` set to `false`.
3. WHEN `attachNetworkDevice(instanceId, device)` is called and the container is running, THE ContainerVMMProvider SHALL execute `<cli> network connect <deviceId> <instanceId>` via the CLI_Executor.
4. WHEN `attachNetworkDevice(instanceId, device)` is called and the container is not running, THE ContainerVMMProvider SHALL register the network device in the State_Registry for connection after the container starts.
5. WHEN `detachNetworkDevice(instanceId, deviceId)` is called and the container is running, THE ContainerVMMProvider SHALL execute `<cli> network disconnect <deviceId> <instanceId>` via the CLI_Executor.
6. WHEN `detachNetworkDevice(instanceId, deviceId)` is called, THE ContainerVMMProvider SHALL remove the network device from the State_Registry and mark the device as detached.
7. WHEN `attachNetworkDevice` or `detachNetworkDevice` is called with an instanceId not present in the State_Registry, THE ContainerVMMProvider SHALL throw a VMMException with `transient_` set to `false`.

### Requirement 11: Thread Safety

**User Story:** As the HostAgent, I want the ContainerVMMProvider to be thread-safe, so that concurrent reconciliation loops do not corrupt internal state.

#### Acceptance Criteria

1. THE ContainerVMMProvider SHALL use `ConcurrentHashMap` for the State_Registry to store container metadata, attached disks, and attached network devices.
2. THE ContainerVMMProvider SHALL ensure that all read-modify-write operations on the State_Registry are atomic or properly synchronized.

### Requirement 12: Error Classification

**User Story:** As the HostAgent, I want VMMExceptions to correctly classify errors as transient or terminal, so that the reconciliation loop can make informed retry decisions.

#### Acceptance Criteria

1. WHEN the Container_CLI process is interrupted during execution, THE CLI_Executor SHALL throw a VMMException with `transient_` set to `true`.
2. WHEN the Container_CLI returns an error indicating the image was not found, THE CLI_Executor SHALL throw a VMMException with `transient_` set to `false`.
3. WHEN the Container_CLI returns an error indicating a name conflict (container already exists), THE CLI_Executor SHALL throw a VMMException with `transient_` set to `false`.
4. WHEN an `IOException` occurs while starting the Container_CLI process, THE CLI_Executor SHALL throw a VMMException wrapping the cause with `transient_` set to `true`.

### Requirement 13: Factory Registration

**User Story:** As a platform operator, I want the ComputeServiceFactory to accept a configurable VMMProviderFactory, so that I can switch between MockVMMProviderFactory and ContainerVMMProviderFactory without modifying orchestration code.

#### Acceptance Criteria

1. THE ComputeServiceConfig SHALL accept an optional `VMMProviderFactory` supplier.
2. WHEN a VMMProviderFactory supplier is provided in ComputeServiceConfig, THE ComputeServiceFactory SHALL use the supplied factory when creating HostAgents.
3. WHEN no VMMProviderFactory supplier is provided in ComputeServiceConfig, THE ComputeServiceFactory SHALL default to using MockVMMProviderFactory.
4. THE ComputeServiceFactory SHALL pass the configured VMMProviderFactory to each HostAgent constructor without modifying any other control plane component.

### Requirement 14: Container Runtime Availability Check

**User Story:** As a platform operator, I want the provider to verify that the container runtime is available at startup, so that misconfiguration is detected early.

#### Acceptance Criteria

1. WHEN `ContainerVMMProviderFactory.createProvider()` is called, THE ContainerVMMProviderFactory SHALL execute `<cli> info` via the CLI_Executor to verify the container runtime is reachable.
2. IF the `<cli> info` command fails, THEN THE ContainerVMMProviderFactory SHALL throw a VMMException with a descriptive message indicating the runtime is unavailable.

### Requirement 15: Local Development Deployment Topology

**User Story:** As a developer, I want the Java backend to run directly on the host machine instead of inside a Docker container, so that the backend has direct access to the `finch` CLI and can manage containers on the host's container runtime.

#### Acceptance Criteria

1. THE docker-compose.yml SHALL define only the `webapp` service (frontend) and SHALL NOT define a `dataplane` service for local development.
2. THE `webapp` service in docker-compose.yml SHALL NOT declare a `depends_on` relationship to any backend service.
3. WHEN the `webapp` container starts, THE nginx configuration SHALL proxy API requests (path prefix `/api/`) to `host.docker.internal:8080` so that the frontend reaches the backend running on the host machine.
4. THE `webapp` service in docker-compose.yml SHALL include an `extra_hosts` mapping of `host.docker.internal` to `host-gateway` to ensure the host is reachable from within the container.
5. THE Dockerfile.backend SHALL be preserved in the repository for CI and production builds.
6. WHEN a developer starts the local development environment, THE developer SHALL start the Java backend on the host (via IDE or `java -jar`) before running `docker-compose up`, so that the backend is available at `localhost:8080` with direct access to the `finch` CLI.
7. THE docker-compose.yml SHALL NOT define a custom bridge network, since inter-container networking between frontend and backend is no longer required.

