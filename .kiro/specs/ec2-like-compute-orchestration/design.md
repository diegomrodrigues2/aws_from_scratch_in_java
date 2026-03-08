# Design — EC2-Like Compute Orchestration

## Visão Geral

Este documento descreve o design técnico do sistema de **Orquestração de Computação EC2-Like**, uma plataforma distribuída que transforma intenção declarativa (`RunInstances`) em capacidade computacional isolada, alocada e faturável. O sistema é composto por um **Control Plane** (API, admissão, idempotência, scheduling, ciclo de vida, metering) e um **Data Plane** (host agents, runtime de VM mockado, networking, storage).

O design integra-se aos componentes de infraestrutura existentes:
- **API Gateway** (`com.mycloud.gateway`) — roteamento e cadeia de filtros (autenticação, autorização, rate limiting)
- **IAM/Identity** (`com.mycloud.core.identity`, `com.mycloud.security`) — autenticação JWT, autorização ABAC via PEP/PDP
- **Distributed Locks** (`com.mycloud.lock`) — reserva transacional de capacidade (PlacementLease), locking de idempotência
- **Service Discovery** (`com.mycloud.discovery`) — registro e descoberta de HostAgents
- **Load Balancer** (`com.mycloud.balancer`) — roteamento de requisições do control plane para HostAgents
- **Repository Pattern** (`com.mycloud.core.repository`) — persistência thread-safe com InMemory implementations
- **Observability** (`com.mycloud.observability`) — métricas Four Golden Signals

A execução de VMs é **mockada** nesta fase, mas toda a infraestrutura de controle é real e pronta para integração futura com hypervisors (KVM/Firecracker).

### Decisões de Design Chave

1. **Nova InstanceStateMachine**: O `ResourceStateMachine` existente possui apenas 4 estados (PROVISIONING, ACTIVE, DELETING, FAILED). O ciclo de vida EC2 requer 6 estados (Pending, Running, Stopping, Stopped, ShuttingDown, Terminated). Criamos uma nova `InstanceStateMachine` seguindo os mesmos padrões (State pattern, Observer pattern) mas com estados e transições específicos do EC2.

2. **Contrato Declarativo**: A comunicação entre Control Plane e HostAgent é via `DesiredInstanceSpec` (estado desejado) e `ObservedInstanceState` (estado real), com reconciliação contínua.

3. **Instância como Agregado DDD**: A `Instance` é modelada como Aggregate Root composta por ComputeComponent, NetworkComponent, StorageComponent e ContextComponent.

4. **Padrões GoF Aplicados**: Abstract Factory (VMM), Strategy (Scheduler), State (Lifecycle), Observer (Metering/Events), Command (API Operations), Builder (Instance Assembly), Chain of Responsibility (API Gateway), Template Method (ReconciliationLoop).

---

## Arquitetura

### Diagrama de Componentes de Alto Nível

```mermaid
graph TB
    subgraph "Clientes"
        CLI[CLI / SDK]
    end

    subgraph "API Layer (Existente)"
        GW[API Gateway<br/>com.mycloud.gateway]
        AUTH[AuthenticationFilter]
        AUTHZ[AuthorizationFilter]
        RL[RateLimitFilter]
        ROUTE[RoutingFilter]
    end

    subgraph "Control Plane (com.mycloud.compute)"
        subgraph "API & Commands"
            CAPI[ComputeAPI<br/>Command Pattern]
            CMD_RUN[RunInstancesCommand]
            CMD_STOP[StopInstancesCommand]
            CMD_TERM[TerminateInstancesCommand]
            CMD_START[StartInstancesCommand]
            CMD_DESC[DescribeInstancesCommand]
        end

        subgraph "Admission & Idempotency"
            ADM[AdmissionService]
            IDEMP[IdempotencyStore]
        end

        subgraph "Orchestration"
            ORCH[Orchestrator<br/>Workflow FSM]
            ISM[InstanceStateMachine<br/>State Pattern]
        end

        subgraph "Placement"
            PS[PlacementService]
            SCHED[Scheduler<br/>Strategy Pattern]
            SPREAD[SpreadStrategy]
            BINPACK[BinPackStrategy]
        end

        subgraph "Resource Services"
            NET[NetworkService]
            STOR[StorageService]
            IMG[ImageService]
            META[MetadataService]
        end

        subgraph "Metering"
            METER[MeteringService<br/>Observer Pattern]
        end

        subgraph "Health"
            HEALTH[HealthMonitor<br/>Zombie Detection]
        end
    end

    subgraph "Data Plane"
        subgraph "Host Agent"
            HA[HostAgent<br/>Template Method]
            RECON[ReconciliationLoop]
            RA[RuntimeAdapter]
            IMDS_LOCAL[IMDS Local Endpoint]
        end

        subgraph "VMM Provider (Abstract Factory)"
            VMMF[VMMProviderFactory]
            MOCK[MockVMMProvider]
            KVM_IF[KVMProvider Interface]
        end
    end

    subgraph "Infraestrutura Existente"
        LOCK[LockManager<br/>com.mycloud.lock]
        SD[ServiceRegistry<br/>com.mycloud.discovery]
        LB[LoadBalancer<br/>com.mycloud.balancer]
        OBS[MetricsCollector<br/>com.mycloud.observability]
    end

    CLI --> GW
    GW --> AUTH --> AUTHZ --> RL --> ROUTE
    ROUTE --> CAPI

    CAPI --> ADM
    ADM --> IDEMP
    ADM --> ORCH
    ORCH --> ISM
    ORCH --> PS
    PS --> SCHED
    SCHED --> SPREAD
    SCHED --> BINPACK
    ORCH --> NET
    ORCH --> STOR
    ORCH --> IMG
    ORCH --> META

    ISM --> METER
    PS --> LOCK
    IDEMP --> LOCK
    HA --> SD
    ORCH --> LB
    LB --> HA

    HA --> RECON
    RECON --> RA
    RA --> VMMF
    VMMF --> MOCK
    HA --> IMDS_LOCAL

    METER --> OBS
    HEALTH --> SD
```

### Fluxo End-to-End de RunInstances

```mermaid
sequenceDiagram
    participant C as Cliente
    participant GW as API Gateway
    participant API as ComputeAPI
    participant ADM as AdmissionService
    participant ORCH as Orchestrator
    participant PS as PlacementService
    participant NET as NetworkService
    participant STOR as StorageService
    participant LB as LoadBalancer
    participant HA as HostAgent
    participant VMM as VMMProvider

    C->>GW: POST /compute/RunInstances
    GW->>GW: AuthN → AuthZ → RateLimit → Route
    GW->>API: RunInstancesCommand
    API->>ADM: admit(LaunchRequest)
    ADM->>ADM: Idempotency check (LockManager)
    ADM->>ADM: Validate quotas, params
    ADM-->>API: Admitted + InstanceIds
    API-->>C: 200 OK {instanceIds} (async)

    API->>ORCH: orchestrate(LaunchRequest)
    ORCH->>ORCH: Resolve defaults (Subnet, Image, BDM)
    ORCH->>PS: schedule(InstanceRequirements)
    PS->>PS: Filter hosts → Score → Select
    PS->>PS: Acquire PlacementLease (LockManager)
    PS-->>ORCH: PlacementLease(hostId, expiry)

    ORCH->>NET: allocateENI(subnet, securityGroups)
    ORCH->>STOR: resolveVolumes(blockDeviceMapping)
    ORCH->>ORCH: Build DesiredInstanceSpec

    ORCH->>LB: route("host-agent", hostId)
    LB->>HA: deliverSpec(DesiredInstanceSpec)
    HA->>HA: ReconciliationLoop.reconcile()
    HA->>VMM: createVM(spec)
    VMM-->>HA: VM created (mock)
    HA->>VMM: startVM(instanceId)
    VMM-->>HA: VM running (mock)
    HA-->>ORCH: ObservedInstanceState(Running)
    ORCH->>ORCH: Confirm PlacementLease
    ORCH->>ORCH: InstanceStateMachine → Running
```

---

## Componentes e Interfaces

### Estrutura de Pacotes

```
com.mycloud.compute
├── api/                          # API Commands e ComputeAPI
│   ├── ComputeAPI.java
│   ├── ComputeCommand.java       # Interface Command (GoF)
│   ├── RunInstancesCommand.java
│   ├── StopInstancesCommand.java
│   ├── StartInstancesCommand.java
│   ├── RebootInstancesCommand.java
│   ├── TerminateInstancesCommand.java
│   ├── DescribeInstancesCommand.java
│   └── DescribeInstanceStatusCommand.java
├── admission/                    # Admissão e Idempotência
│   ├── AdmissionService.java
│   ├── IdempotencyStore.java
│   └── IdempotencyRecord.java
├── lifecycle/                    # Máquina de Estados
│   ├── InstanceState.java        # Enum: Pending, Running, Stopping, Stopped, ShuttingDown, Terminated
│   ├── InstanceStateMachine.java
│   ├── InstanceStateHandler.java # Interface State (GoF)
│   ├── PendingStateHandler.java
│   ├── RunningStateHandler.java
│   ├── StoppingStateHandler.java
│   ├── StoppedStateHandler.java
│   ├── ShuttingDownStateHandler.java
│   ├── TerminatedStateHandler.java
│   ├── LifecycleEvent.java
│   └── LifecycleObserver.java    # Interface Observer (GoF)
├── orchestration/                # Orquestração de Workflow
│   ├── Orchestrator.java
│   ├── WorkflowState.java        # Enum: Accepted, Admitted, Resolved, Scheduled, Allocated, Provisioning, Booting, Running, RollbackPending, Failed
│   └── WorkflowEvent.java
├── placement/                    # Scheduling e Placement
│   ├── PlacementService.java
│   ├── PlacementStrategy.java    # Interface Strategy (GoF)
│   ├── SpreadStrategy.java
│   ├── BinPackStrategy.java
│   ├── PlacementLease.java
│   ├── PlacementGroup.java
│   ├── PlacementGroupType.java   # Enum: Cluster, Spread, Partition
│   ├── HostCandidate.java
│   └── PlacementConstraints.java
├── network/                      # Composição de Rede
│   ├── NetworkService.java
│   ├── ENI.java
│   ├── VPC.java
│   ├── Subnet.java
│   ├── SecurityGroup.java
│   └── SecurityGroupRule.java
├── storage/                      # Armazenamento
│   ├── StorageService.java
│   ├── Volume.java
│   ├── Image.java
│   ├── BlockDeviceMapping.java
│   └── ImageService.java
├── instance/                     # Modelo de Domínio (Aggregate)
│   ├── InstanceAggregate.java    # Aggregate Root
│   ├── InstanceAggregateBuilder.java  # Builder (GoF)
│   ├── ComputeComponent.java
│   ├── NetworkComponent.java
│   ├── StorageComponent.java
│   ├── ContextComponent.java
│   ├── InstanceType.java
│   └── InstanceId.java
├── agent/                        # Host Agent (Data Plane)
│   ├── HostAgent.java
│   ├── ReconciliationLoop.java   # Template Method (GoF)
│   ├── DesiredInstanceSpec.java
│   ├── ObservedInstanceState.java
│   └── HeartbeatPublisher.java
├── vmm/                          # VMM Provider (Abstract Factory)
│   ├── VMMProviderFactory.java   # Abstract Factory (GoF)
│   ├── VMMProvider.java          # Interface do Provider
│   ├── VirtualMachine.java
│   ├── VirtualDisk.java
│   ├── VirtualNetworkDevice.java
│   ├── MockVMMProviderFactory.java
│   ├── MockVMMProvider.java
│   ├── MockVirtualMachine.java
│   ├── MockVirtualDisk.java
│   └── MockVirtualNetworkDevice.java
├── metadata/                     # IMDS
│   ├── MetadataService.java
│   ├── MetadataProfile.java
│   ├── IMDSHandler.java
│   └── IMDSToken.java
├── metering/                     # Medição e Billing
│   ├── MeteringService.java      # Observer (GoF)
│   ├── UsageRecord.java
│   └── UsageType.java
├── health/                       # Health Checking e Zombie Detection
│   ├── HealthMonitor.java
│   └── ZombieDetector.java
├── repository/                   # Repositórios (seguindo padrão existente)
│   ├── InstanceRepository.java
│   ├── InMemoryInstanceRepository.java
│   ├── LaunchRequestRepository.java
│   ├── InMemoryLaunchRequestRepository.java
│   ├── VolumeRepository.java
│   ├── InMemoryVolumeRepository.java
│   ├── ENIRepository.java
│   ├── InMemoryENIRepository.java
│   ├── ImageRepository.java
│   ├── InMemoryImageRepository.java
│   ├── HostRepository.java
│   ├── InMemoryHostRepository.java
│   ├── UsageRecordRepository.java
│   └── InMemoryUsageRecordRepository.java
└── serialization/                # Serialização JSON
    ├── LaunchRequestSerializer.java
    ├── LaunchRequestParser.java
    ├── LifecycleEventSerializer.java
    ├── LifecycleEventParser.java
    ├── DesiredInstanceSpecSerializer.java
    ├── DesiredInstanceSpecParser.java
    ├── ObservedInstanceStateSerializer.java
    ├── ObservedInstanceStateParser.java
    ├── SecurityGroupRuleSerializer.java
    ├── SecurityGroupRuleParser.java
    ├── BlockDeviceMappingSerializer.java
    ├── BlockDeviceMappingParser.java
    ├── UsageRecordSerializer.java
    └── UsageRecordParser.java
```


### Interfaces Principais

#### 1. ComputeCommand (Command Pattern — GoF)

```java
package com.mycloud.compute.api;

/**
 * Interface Command (GoF) para operações da ComputeAPI.
 * Cada operação é encapsulada como objeto, permitindo logging, auditoria e desfazimento.
 */
public interface ComputeCommand<R> {
    /** Identificador da ação (ex: "RunInstances", "StopInstances"). */
    String actionName();

    /** Executa o comando e retorna o resultado tipado. */
    R execute();

    /** Contexto de auditoria: principal, timestamp, parâmetros. */
    CommandContext getContext();
}
```

#### 2. InstanceStateHandler (State Pattern — GoF)

```java
package com.mycloud.compute.lifecycle;

import java.util.Set;

/**
 * Interface State (GoF) para comportamento específico de cada estado do ciclo de vida.
 * Segue o mesmo padrão do ResourceStateHandler existente em com.mycloud.core.resource.
 */
public interface InstanceStateHandler {
    /** Conjunto de estados para os quais a transição é permitida a partir deste estado. */
    Set<InstanceState> allowedTransitions();

    /** Callback executado ao entrar neste estado. */
    void onEnter(InstanceAggregate instance);

    /** Callback executado ao sair deste estado. */
    void onExit(InstanceAggregate instance);
}
```

#### 3. PlacementStrategy (Strategy Pattern — GoF)

```java
package com.mycloud.compute.placement;

import java.util.List;

/**
 * Interface Strategy (GoF) para algoritmos de colocação.
 * Permite troca de algoritmos em tempo de configuração sem alterar o PlacementService.
 */
public interface PlacementStrategy {
    /** Nome da estratégia (ex: "spread", "bin-pack"). */
    String name();

    /**
     * Ordena hosts candidatos por score, do mais adequado ao menos adequado.
     * @param candidates hosts já filtrados (capacidade, AZ, tenancy OK)
     * @param constraints restrições de placement (PlacementGroup, afinidade, etc.)
     * @return lista ordenada por score decrescente
     */
    List<HostCandidate> score(List<HostCandidate> candidates, PlacementConstraints constraints);
}
```

#### 4. VMMProviderFactory (Abstract Factory — GoF)

```java
package com.mycloud.compute.vmm;

/**
 * Abstract Factory (GoF) para criar famílias de objetos de runtime de virtualização.
 * Permite trocar o hypervisor (Mock, KVM, Firecracker) sem alterar o código de orquestração.
 */
public interface VMMProviderFactory {
    /** Cria uma instância do provider de virtualização. */
    VMMProvider createProvider();

    /** Cria um disco virtual. */
    VirtualDisk createDisk(String diskId, long sizeBytes);

    /** Cria um dispositivo de rede virtual. */
    VirtualNetworkDevice createNetworkDevice(String deviceId, String macAddress);
}
```

#### 5. VMMProvider (Interface do Runtime)

```java
package com.mycloud.compute.vmm;

/**
 * Interface estável do runtime de virtualização.
 * Implementações: MockVMMProvider (testes), KVMProvider (futuro).
 */
public interface VMMProvider {
    VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef);
    void startVM(String instanceId);
    void stopVM(String instanceId);
    void rebootVM(String instanceId);
    void terminateVM(String instanceId);
    VMStatus getVMStatus(String instanceId);
    void attachDisk(String instanceId, VirtualDisk disk);
    void detachDisk(String instanceId, String diskId);
    void attachNetworkDevice(String instanceId, VirtualNetworkDevice device);
    void detachNetworkDevice(String instanceId, String deviceId);
}
```

#### 6. ReconciliationLoop (Template Method — GoF)

```java
package com.mycloud.compute.agent;

/**
 * Template Method (GoF) para o loop de reconciliação do HostAgent.
 * Define o esqueleto do algoritmo; sub-etapas são customizáveis.
 */
public abstract class ReconciliationLoop {

    /** Método template — define a ordem das etapas. */
    public final void reconcile(DesiredInstanceSpec desired, ObservedInstanceState current) {
        if (shouldSkip(desired, current)) return;
        prepare(desired);
        execute(desired, current);
        monitor(desired);
        report(desired);
    }

    /** Verifica se o spec já está aplicado (idempotência por version). */
    protected boolean shouldSkip(DesiredInstanceSpec desired, ObservedInstanceState current) {
        return current != null && current.appliedVersion() >= desired.version();
    }

    /** Prepara recursos locais (discos, rede). */
    protected abstract void prepare(DesiredInstanceSpec desired);

    /** Executa convergência (create/start/stop/terminate VM). */
    protected abstract void execute(DesiredInstanceSpec desired, ObservedInstanceState current);

    /** Monitora saúde pós-convergência. */
    protected abstract void monitor(DesiredInstanceSpec desired);

    /** Reporta ObservedInstanceState ao ControlPlane. */
    protected abstract void report(DesiredInstanceSpec desired);
}
```

#### 7. LifecycleObserver (Observer Pattern — GoF)

```java
package com.mycloud.compute.lifecycle;

/**
 * Observer (GoF) para notificações de transições de estado.
 * Usado pelo MeteringService, HealthMonitor e Orchestrator.
 */
public interface LifecycleObserver {
    void onLifecycleEvent(LifecycleEvent event);
}
```


### Integração com Componentes Existentes

#### API Gateway (`com.mycloud.gateway`)

As operações de compute são registradas como rotas no `RouteTable` existente e processadas pela cadeia de filtros:

```java
// Registro de rotas no API Gateway
routeTable.register(new RouteConfig("POST", "/compute/RunInstances", "compute-api"));
routeTable.register(new RouteConfig("POST", "/compute/StopInstances", "compute-api"));
routeTable.register(new RouteConfig("POST", "/compute/StartInstances", "compute-api"));
routeTable.register(new RouteConfig("POST", "/compute/RebootInstances", "compute-api"));
routeTable.register(new RouteConfig("POST", "/compute/TerminateInstances", "compute-api"));
routeTable.register(new RouteConfig("GET",  "/compute/DescribeInstances", "compute-api"));
routeTable.register(new RouteConfig("GET",  "/compute/DescribeInstanceStatus", "compute-api"));
```

O fluxo de requisição passa por: `AuthenticationFilter` (order=10) → `AuthorizationFilter` (order=20) → `RateLimitFilter` (order=30) → `RoutingFilter` (order=40) → `ComputeAPI`.

#### IAM/Identity (`com.mycloud.core.identity`, `com.mycloud.security`)

Recursos de compute recebem URNs no formato:
```
URN(orgId, accountId, "compute:instance", instanceId)
URN(orgId, accountId, "compute:volume", volumeId)
URN(orgId, accountId, "compute:eni", eniId)
URN(orgId, accountId, "compute:image", imageId)
URN(orgId, accountId, "compute:security-group", sgId)
```

Autorização via `PolicyEnforcementPoint.enforce(AuthorizationRequest)`:
```java
AuthorizationRequest authReq = new AuthorizationRequest(
    principal,                    // do JWT validado pelo AuthenticationFilter
    "compute:RunInstances",       // action
    new URN(orgId, accountId, "compute:instance", "*"),  // resource
    Map.of("region", region)      // conditions
);
pep.enforce(authReq);  // throws UnauthorizedException
```

#### Distributed Locks (`com.mycloud.lock`)

Dois usos principais:

1. **PlacementLease**: Reserva transacional de capacidade em um host.
```java
LockResult result = lockManager.acquire(
    "placement:" + hostId + ":" + instanceId,  // key
    "placement-service",                        // holderId
    leaseTimeoutMs                              // leaseDurationMs
);
```

2. **Idempotency Locking**: Previne processamento concorrente do mesmo ClientToken.
```java
LockResult result = lockManager.acquire(
    "idempotency:" + accountId + ":" + clientToken,  // key
    "admission-service",                              // holderId
    processingTimeoutMs                               // leaseDurationMs
);
```

#### Service Discovery (`com.mycloud.discovery`)

Cada HostAgent se registra como `ServiceInstance`:
```java
ServiceInstance hostInstance = new ServiceInstance(
    hostId,           // instanceId
    "host-agent",     // serviceId
    hostAddress,      // host
    agentPort,        // port
    HealthStatus.UP,  // status
    Map.of(           // metadata
        "az", availabilityZone,
        "vcpus_total", String.valueOf(totalVCPUs),
        "vcpus_available", String.valueOf(availableVCPUs),
        "memory_total_mb", String.valueOf(totalMemoryMB),
        "memory_available_mb", String.valueOf(availableMemoryMB)
    )
);
serviceRegistry.register(hostInstance);
```

O PlacementService consulta hosts disponíveis:
```java
List<ServiceInstance> hosts = serviceRegistry.getHealthyInstances("host-agent");
List<ServiceInstance> azHosts = serviceRegistry.findByTags(Map.of("az", targetAZ));
```

#### Load Balancer (`com.mycloud.balancer`)

Roteamento de specs para HostAgents:
```java
ServiceInstance targetHost = loadBalancer.route("host-agent", hostId);
// Entrega o DesiredInstanceSpec ao host selecionado
```


---

## Modelos de Dados

### Diagrama de Entidades

```mermaid
erDiagram
    LaunchRequest ||--o{ InstanceAggregate : "gera"
    InstanceAggregate ||--|| ComputeComponent : "contém"
    InstanceAggregate ||--|| NetworkComponent : "contém"
    InstanceAggregate ||--|| StorageComponent : "contém"
    InstanceAggregate ||--|| ContextComponent : "contém"
    NetworkComponent ||--|{ ENI : "possui"
    ENI }|--|{ SecurityGroup : "associada a"
    SecurityGroup ||--|{ SecurityGroupRule : "define"
    StorageComponent ||--|{ BlockDeviceMapping : "mapeia"
    BlockDeviceMapping }|--|| Volume : "referencia"
    ContextComponent ||--|| MetadataProfile : "expõe"
    InstanceAggregate }|--|| InstanceType : "usa"
    InstanceAggregate }|--|| Image : "boot de"
    ENI }|--|| Subnet : "pertence a"
    Subnet }|--|| VPC : "dentro de"
    PlacementLease }|--|| HostCandidate : "reserva"
    InstanceAggregate ||--|{ LifecycleEvent : "emite"
    InstanceAggregate ||--|{ UsageRecord : "gera"
```

### Entidades Principais

#### LaunchRequest (Intenção Imutável)

```java
package com.mycloud.compute.admission;

/**
 * Registro imutável da intenção de criação de instâncias.
 * Persistido antes de qualquer efeito colateral.
 */
public record LaunchRequest(
    String requestId,
    String accountId,
    String region,
    String clientToken,           // para idempotência
    String instanceTypeId,
    String imageId,
    String subnetId,
    List<String> securityGroupIds,
    List<BlockDeviceMapping> blockDeviceMappings,
    String userData,              // base64-encoded
    int minCount,
    int maxCount,
    String placementGroupId,      // opcional
    String availabilityZone,      // opcional (pode ser resolvido)
    Map<String, String> tags,
    long createdAt,
    String payloadHash            // hash canônico para validação de idempotência
) {}
```

#### InstanceAggregate (Aggregate Root — DDD)

```java
package com.mycloud.compute.instance;

/**
 * Aggregate Root: compõe Compute, Network, Storage e Context.
 * Todas as mutações passam pela raiz do agregado.
 */
public class InstanceAggregate {
    private final InstanceId instanceId;
    private final String accountId;
    private final String region;
    private final String availabilityZone;
    private InstanceState state;
    private final ComputeComponent compute;
    private final NetworkComponent network;
    private final StorageComponent storage;
    private final ContextComponent context;
    private final Map<String, String> tags;
    private final List<LifecycleEvent> lifecycleHistory;
    private final long createdAt;

    // Construído exclusivamente via InstanceAggregateBuilder
    InstanceAggregate(InstanceAggregateBuilder builder) { /* ... */ }

    /** Projeção consolidada do estado de todos os sub-componentes. */
    public InstanceSummary toSummary() { /* ... */ }
}
```

#### InstanceAggregateBuilder (Builder — GoF)

```java
package com.mycloud.compute.instance;

/**
 * Builder (GoF) para construção passo a passo do InstanceAggregate.
 * Valida consistência entre sub-componentes antes de construir.
 */
public class InstanceAggregateBuilder {
    private InstanceId instanceId;
    private String accountId;
    private String region;
    private String availabilityZone;
    private InstanceType instanceType;
    private Image image;
    private List<ENI> enis;
    private List<BlockDeviceMapping> blockDeviceMappings;
    private MetadataProfile metadataProfile;
    private Map<String, String> tags;

    public InstanceAggregateBuilder instanceId(InstanceId id) { this.instanceId = id; return this; }
    public InstanceAggregateBuilder accountId(String id) { this.accountId = id; return this; }
    public InstanceAggregateBuilder region(String r) { this.region = r; return this; }
    public InstanceAggregateBuilder availabilityZone(String az) { this.availabilityZone = az; return this; }
    public InstanceAggregateBuilder instanceType(InstanceType t) { this.instanceType = t; return this; }
    public InstanceAggregateBuilder image(Image img) { this.image = img; return this; }
    public InstanceAggregateBuilder enis(List<ENI> enis) { this.enis = enis; return this; }
    public InstanceAggregateBuilder blockDeviceMappings(List<BlockDeviceMapping> bdm) { this.blockDeviceMappings = bdm; return this; }
    public InstanceAggregateBuilder metadataProfile(MetadataProfile mp) { this.metadataProfile = mp; return this; }
    public InstanceAggregateBuilder tags(Map<String, String> t) { this.tags = t; return this; }

    /**
     * Constrói o agregado após validação de consistência:
     * - AZ do Subnet da ENI == AZ dos Volumes == AZ do Compute
     * - InstanceType compatível com Image (arquitetura)
     * - Pelo menos uma ENI primária
     * - Pelo menos um BlockDeviceMapping (root disk)
     * @throws IllegalStateException se validação falhar
     */
    public InstanceAggregate build() {
        validateConsistency();
        return new InstanceAggregate(this);
    }

    private void validateConsistency() {
        // Valida AZ consistency entre compute, network e storage
        // Valida compatibilidade InstanceType ↔ Image
        // Valida presença de ENI primária e root disk
    }
}
```

#### InstanceState (Enum do Ciclo de Vida)

```java
package com.mycloud.compute.lifecycle;

public enum InstanceState {
    PENDING,
    RUNNING,
    STOPPING,
    STOPPED,
    SHUTTING_DOWN,
    TERMINATED
}
```

#### InstanceStateMachine

```java
package com.mycloud.compute.lifecycle;

/**
 * Máquina de estados do ciclo de vida da instância.
 * Segue os mesmos padrões do ResourceStateMachine existente (State + Observer),
 * mas com estados e transições específicos do EC2.
 *
 * Transições válidas:
 *   Pending → Running
 *   Pending → ShuttingDown
 *   Running → Stopping
 *   Running → ShuttingDown
 *   Stopping → Stopped
 *   Stopped → Pending (restart)
 *   Stopped → ShuttingDown
 *   ShuttingDown → Terminated
 */
public class InstanceStateMachine {
    private final Map<InstanceState, InstanceStateHandler> handlers;
    private final CopyOnWriteArrayList<LifecycleObserver> observers;
    private final LifecycleEventRepository repository;

    public void transition(InstanceAggregate instance, InstanceState targetState, String reason)
            throws InvalidInstanceTransitionException { /* ... */ }

    public List<LifecycleEvent> getHistory(InstanceId instanceId) { /* ... */ }
    public void addObserver(LifecycleObserver observer) { /* ... */ }
}
```


#### LifecycleEvent (Evento Imutável)

```java
package com.mycloud.compute.lifecycle;

public record LifecycleEvent(
    String eventId,
    String instanceId,
    InstanceState previousState,
    InstanceState newState,
    long timestamp,
    String reason
) {}
```

#### DesiredInstanceSpec (Contrato Declarativo)

```java
package com.mycloud.compute.agent;

/**
 * Contrato declarativo, versionado e idempotente do ControlPlane para o HostAgent.
 */
public record DesiredInstanceSpec(
    String instanceId,
    long version,
    int vCPUs,
    long memoryMB,
    String imageRef,
    List<ResolvedVolume> volumes,
    List<ResolvedENI> enis,
    MetadataProfile metadataProfile,
    InstanceState desiredState,
    Map<String, String> bootParams
) {}
```

#### ObservedInstanceState (Relatório do HostAgent)

```java
package com.mycloud.compute.agent;

/**
 * Estado real observado pelo HostAgent, publicado periodicamente ao ControlPlane.
 */
public record ObservedInstanceState(
    String instanceId,
    InstanceState currentPhase,
    HealthStatus health,
    long appliedVersion,
    Map<String, String> effectiveAllocations,
    String error,
    boolean errorIsTransient,
    long timestamp
) {}
```

#### ENI (Elastic Network Interface)

```java
package com.mycloud.compute.network;

public record ENI(
    String eniId,
    String instanceId,
    String subnetId,
    String vpcId,
    String availabilityZone,
    String privateIpAddress,
    String publicIpAddress,     // opcional
    String macAddress,
    List<String> securityGroupIds,
    boolean isPrimary,
    long createdAt
) {}
```

#### Volume (Armazenamento Persistente)

```java
package com.mycloud.compute.storage;

public record Volume(
    String volumeId,
    String accountId,
    String availabilityZone,
    long sizeGB,
    String volumeType,
    String attachedInstanceId,  // null se destacado
    String deviceName,          // ex: "/dev/sda1"
    VolumeState state,          // Available, InUse, Deleting, Deleted
    String sourceImageId,       // null se volume vazio
    long createdAt
) {}
```

#### SecurityGroupRule

```java
package com.mycloud.compute.network;

public record SecurityGroupRule(
    String ruleId,
    RuleDirection direction,    // INGRESS, EGRESS
    String protocol,            // "tcp", "udp", "icmp", "-1" (all)
    int portRangeStart,
    int portRangeEnd,
    String cidrBlock,           // ex: "10.0.0.0/24"
    RuleAction action           // ALLOW, DENY
) {}

public enum RuleDirection { INGRESS, EGRESS }
public enum RuleAction { ALLOW, DENY }
```

#### BlockDeviceMapping

```java
package com.mycloud.compute.storage;

public record BlockDeviceMapping(
    String deviceName,          // ex: "/dev/sda1"
    String volumeId,            // null se novo volume
    String snapshotId,          // null se volume vazio
    long sizeGB,
    String volumeType,
    boolean deleteOnTermination
) {}
```

#### UsageRecord (Medição Imutável)

```java
package com.mycloud.compute.metering;

public record UsageRecord(
    String recordId,
    String instanceId,
    UsageType resourceType,
    String accountId,
    long startTimestamp,
    long endTimestamp,
    long quantity,
    String unit,                // "seconds", "GB-seconds"
    Map<String, String> metadata
) {}

public enum UsageType {
    INSTANCE_RUNNING,
    VOLUME_ATTACHED,
    PUBLIC_IP_ALLOCATED
}
```

#### InstanceType (Shape de Compute)

```java
package com.mycloud.compute.instance;

public record InstanceType(
    String typeId,              // ex: "t3.micro", "m5.large"
    int vCPUs,
    long memoryMB,
    String architecture,        // "x86_64", "arm64"
    String hardwareProfile      // "general", "compute", "memory"
) {}
```

#### PlacementLease (Reserva Transacional)

```java
package com.mycloud.compute.placement;

public record PlacementLease(
    String leaseId,
    String hostId,
    String instanceId,
    int reservedVCPUs,
    long reservedMemoryMB,
    long expiresAt,
    long createdAt,
    String lockKey              // chave no LockManager
) {}
```

#### IdempotencyRecord

```java
package com.mycloud.compute.admission;

public record IdempotencyRecord(
    String accountId,
    String region,
    String clientToken,
    String payloadHash,
    String resultJson,          // resultado serializado do LaunchRequest original
    long createdAt,
    long expiresAt              // padrão: createdAt + 24h
) {}
```

#### MetadataProfile

```java
package com.mycloud.compute.metadata;

public record MetadataProfile(
    String instanceId,
    String instanceType,
    String availabilityZone,
    String region,
    List<String> privateIps,
    String publicIp,
    String macAddress,
    List<String> securityGroups,
    String iamRole,
    String userData,
    long version
) {}
```

#### IMDSToken

```java
package com.mycloud.compute.metadata;

public record IMDSToken(
    String tokenValue,
    String instanceId,
    long createdAt,
    long ttlSeconds,
    long expiresAt
) {}
```

#### Diagrama de Estados da Instância

```mermaid
stateDiagram-v2
    [*] --> Pending : RunInstances
    Pending --> Running : Boot completo
    Pending --> ShuttingDown : Falha ou TerminateInstances
    Running --> Stopping : StopInstances
    Running --> ShuttingDown : TerminateInstances
    Stopping --> Stopped : Stop completo
    Stopped --> Pending : StartInstances (restart)
    Stopped --> ShuttingDown : TerminateInstances
    ShuttingDown --> Terminated : Cleanup completo
    Terminated --> [*]
```

#### Diagrama de Estados do Workflow de Orquestração

```mermaid
stateDiagram-v2
    [*] --> Accepted : Requisição recebida
    Accepted --> Admitted : Idempotência + Quotas OK
    Admitted --> Resolved : Defaults resolvidos
    Resolved --> Scheduled : Host selecionado + Lease
    Scheduled --> Allocated : ENIs + Volumes reservados
    Allocated --> Provisioning : Spec entregue ao HostAgent
    Provisioning --> Booting : VM criada
    Booting --> Running : Convergência confirmada

    Accepted --> Failed : Validação falhou
    Admitted --> Failed : Resolução falhou
    Resolved --> Failed : Placement falhou
    Scheduled --> RollbackPending : Alocação falhou
    Allocated --> RollbackPending : Provisioning falhou
    Provisioning --> RollbackPending : Timeout de lease
    Booting --> RollbackPending : Boot falhou

    RollbackPending --> Failed : Rollback completo
```

