# Subsistema DataPlane e BaseCloudService

## 1. Visão Geral

O subsistema DataPlane do *My Own AWS — Cloud Foundation Framework* é responsável por agregar todos os componentes de infraestrutura em um singleton central, fornecer uma classe base abstrata para serviços cloud com ciclo de vida padronizado (Template Method) e oferecer uma factory para criação de recursos. Ele reside no pacote `com.mycloud.service`.

As responsabilidades principais são:

- **Template Method para serviços** (REQ 15.1) — `BaseCloudService` define o esqueleto do ciclo de vida: `start()` → PROVISIONING → `onInitialize()` → registro → `onStart()` → ACTIVE → heartbeat + métricas.
- **Auto-registro no ServiceRegistry** (REQ 15.2) — ao iniciar, o serviço se registra automaticamente no `ServiceRegistry`.
- **Heartbeat periódico** (REQ 15.3) — `ScheduledExecutorService` envia heartbeat a cada 10 segundos.
- **Health check delegado** (REQ 15.4) — `healthCheck()` delega para `onHealthCheck()` e retorna HEALTHY ou UNHEALTHY.
- **Hooks abstratos** (REQ 15.5) — subclasses implementam `onInitialize()`, `onStart()`, `onStop()` e opcionalmente `onHealthCheck()`.
- **Transição para FAILED** (REQ 15.6) — se `onInitialize()` lança exceção, o estado transiciona para FAILED.
- **Coleta de métricas integrada** (REQ 15.7, 12.10) — `MetricsCollector` é injetado e utilizado para registrar métricas do serviço.
- **Abstract Factory para recursos** (REQ 14.7) — `CloudResourceFactory` define contrato para criação de `CloudResource` por tipo.
- **Singleton DataPlane** (REQ 14.8, NF-1) — `DataPlane` usa double-checked locking para garantir instância única no JVM.
- **Wiring completo via DataPlaneFactory** (REQ 14.9, 8.1, 8.8, NF-3, NF-4, NF-5) — `DataPlaneFactory` instancia e conecta todos os componentes na ordem correta.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class BaseCloudService {
        <<abstract>>
        -String serviceId
        -String instanceId (UUID)
        -String host
        -int port
        -String version
        -ServiceRegistry serviceRegistry
        -MetricsCollector metricsCollector
        -InterServiceAuthenticator authenticator
        -ScheduledExecutorService scheduler
        -ResourceState state
        +start()
        +stop()
        +healthCheck() HealthStatus
        +getState() ResourceState
        +getServiceId() String
        +getInstanceId() String
        #onInitialize()* throws Exception
        #onStart()*
        #onStop()*
        #onHealthCheck()
    }

    class CloudResourceFactory {
        <<interface>>
        +create(String type, URN urn, Map properties) CloudResource
    }

    class DataPlane {
        -ServiceRegistry serviceRegistry
        -LockManager lockManager
        -MetricsCollector metricsCollector
        -AuthenticationService authService
        -PolicyDecisionPoint pdp
        -RateLimiter rateLimiter
        -LoadBalancer loadBalancer
        -APIGateway apiGateway
        -SLOEvaluator sloEvaluator
        -InterServiceAuthenticator interServiceAuth
        +getInstance()$ DataPlane
        +initialize(...)$
        +resetInstance()$
    }

    class DataPlaneFactory {
        -DataPlaneFactory()
        +createAndInitialize()$ DataPlane
    }

    BaseCloudService --> ServiceRegistry : registra/heartbeat
    BaseCloudService --> MetricsCollector : coleta métricas
    BaseCloudService --> InterServiceAuthenticator : autentica
    DataPlane --> ServiceRegistry : agrega
    DataPlane --> LockManager : agrega
    DataPlane --> MetricsCollector : agrega
    DataPlane --> AuthenticationService : agrega
    DataPlane --> PolicyDecisionPoint : agrega
    DataPlane --> RateLimiter : agrega
    DataPlane --> LoadBalancer : agrega
    DataPlane --> APIGateway : agrega
    DataPlane --> SLOEvaluator : agrega
    DataPlane --> InterServiceAuthenticator : agrega
    DataPlaneFactory ..> DataPlane : cria e inicializa
```

- `BaseCloudService` é abstrata. O `instanceId` é gerado via `UUID.randomUUID()` no construtor. O estado inicial é `PROVISIONING`.
- `DataPlane` é `final` com construtor privado. O campo `instance` é `volatile` para garantir visibilidade entre threads.
- `DataPlaneFactory` é uma classe utilitária com construtor privado — não pode ser instanciada.
- `CloudResourceFactory` é uma interface (Abstract Factory) que recebe tipo, URN e propriedades.

---

## 3. Ciclo de Vida do BaseCloudService

```mermaid
stateDiagram-v2
    [*] --> PROVISIONING : new BaseCloudService()
    PROVISIONING --> PROVISIONING : start() chamado
    PROVISIONING --> ACTIVE : onInitialize() ✓\nregister ✓\nonStart() ✓
    PROVISIONING --> FAILED : onInitialize() lança exceção
    ACTIVE --> ACTIVE : heartbeat (10s)\nmétricas coletadas
    ACTIVE --> STOPPED : stop() chamado
    STOPPED --> [*]
    FAILED --> [*]
```

**Transições detalhadas:**

| Evento | Estado anterior | Estado novo | Ação |
|---|---|---|---|
| `new BaseCloudService(...)` | — | `PROVISIONING` | Gera UUID instanceId |
| `start()` — sucesso | `PROVISIONING` | `ACTIVE` | onInitialize → register → onStart → heartbeat |
| `start()` — falha em onInitialize | `PROVISIONING` | `FAILED` | Log de erro, sem registro |
| `stop()` | `ACTIVE` | desregistrado | stopHeartbeat → onStop → deregister |

---

## 4. BaseCloudService

### 4.1 Método start() — Template Method (REQ 15.1, 15.2, 15.3, 15.6)

`start()` é `final` e define o esqueleto do ciclo de vida:

```mermaid
flowchart TD
    Start([start]) --> SetProv[state = PROVISIONING]
    SetProv --> Init[onInitialize()]
    Init --> InitOk{Sucesso?}
    InitOk -- Não --> SetFailed[state = FAILED\nLog erro]
    InitOk -- Sim --> Register[serviceRegistry.register\n(ServiceInstance)]
    Register --> OnStart[onStart()]
    OnStart --> SetActive[state = ACTIVE]
    SetActive --> Heartbeat[Iniciar heartbeat\n(10s intervalo)]
    Heartbeat --> Metrics[recordRequest(serviceId)]
```

**Detalhes do registro:**
- Constrói um `ServiceInstance` com `serviceId`, `instanceId`, `host`, `port`, `version`, healthPath `/healthz` e status `HEALTHY`.
- O heartbeat usa `ScheduledExecutorService.scheduleAtFixedRate` com intervalo de 10 segundos.

### 4.2 Método stop() (REQ 15.5)

`stop()` é `final` e executa a sequência de desligamento:

```mermaid
sequenceDiagram
    participant Caller
    participant BCS as BaseCloudService
    participant Sched as ScheduledExecutorService
    participant SR as ServiceRegistry

    Caller->>BCS: stop()
    BCS->>Sched: shutdownNow()
    BCS->>BCS: onStop()
    BCS->>SR: deregister(serviceId, instanceId)
```

### 4.3 Health Check (REQ 15.4)

`healthCheck()` é `final` e delega para o hook `onHealthCheck()`:

```mermaid
flowchart TD
    Start([healthCheck]) --> Delegate[onHealthCheck()]
    Delegate --> Ok{Completou\nnormalmente?}
    Ok -- Sim --> Healthy[Retornar HEALTHY]
    Ok -- Não --> Unhealthy[Retornar UNHEALTHY]
```

A implementação padrão de `onHealthCheck()` não faz nada (retorna HEALTHY). Subclasses podem sobrescrever para verificar conexões, dependências, etc.

### 4.4 Hooks Abstratos (REQ 15.5)

| Hook | Obrigatório | Quando chamado | Propósito |
|---|---|---|---|
| `onInitialize()` | Sim | Antes do registro | Abrir conexões, carregar configuração |
| `onStart()` | Sim | Após registro, antes de ACTIVE | Iniciar trabalho em background |
| `onStop()` | Sim | Durante stop, antes de deregister | Liberar recursos |
| `onHealthCheck()` | Não (opcional) | Durante healthCheck() | Verificação customizada de saúde |

---

## 5. DataPlane — Singleton

### 5.1 Double-Checked Locking (REQ 14.8, NF-1)

`DataPlane` usa o padrão double-checked locking com campo `volatile` para garantir thread-safety na inicialização:

```mermaid
flowchart TD
    Start([getInstance]) --> Check1{instance == null?}
    Check1 -- Não --> Return[Retornar instance]
    Check1 -- Sim --> Sync[synchronized DataPlane.class]
    Sync --> Check2{instance == null?}
    Check2 -- Não --> Return2[Retornar instance]
    Check2 -- Sim --> Factory[DataPlaneFactory.createAndInitialize()]
    Factory --> Return3[Retornar instance]
```

**Auto-inicialização:** se `getInstance()` é chamado sem `initialize()` prévio, delega para `DataPlaneFactory.createAndInitialize()` que cria todos os componentes com implementações in-memory padrão.

### 5.2 Métodos initialize() (REQ 14.9)

Dois overloads de `initialize()`:
- **8 argumentos** — versão legada sem `SLOEvaluator` e `InterServiceAuthenticator` (ambos ficam `null`).
- **10 argumentos** — versão completa com todos os componentes.

Ambos usam double-checked locking e são no-op se a instância já foi inicializada.

`resetInstance()` é package-private e destinado exclusivamente a testes — permite reinicializar o singleton.

### 5.3 Componentes Agregados

| Componente | Tipo | Responsabilidade |
|---|---|---|
| `serviceRegistry` | `ServiceRegistry` | Descoberta de serviços e heartbeat |
| `lockManager` | `LockManager` | Locks distribuídos com fencing tokens |
| `metricsCollector` | `MetricsCollector` | Coleta dos Quatro Sinais Dourados |
| `authService` | `AuthenticationService` | Autenticação SSO/JWT |
| `pdp` | `PolicyDecisionPoint` | Decisões de autorização IAM |
| `rateLimiter` | `RateLimiter` | Rate limiting multi-nível por tier |
| `loadBalancer` | `LoadBalancer` | Balanceamento de carga com circuit breaker |
| `apiGateway` | `APIGateway` | Gateway com cadeia de filtros |
| `sloEvaluator` | `SLOEvaluator` | Avaliação de SLOs e error budget |
| `interServiceAuth` | `InterServiceAuthenticator` | Autenticação Zero Trust inter-serviço |

---

## 6. DataPlaneFactory — Wiring de Componentes

`DataPlaneFactory.createAndInitialize()` instancia e conecta todos os componentes na seguinte ordem:

```mermaid
flowchart TD
    R[1. Repositories\nInMemory implementations] --> O[2. Observability\nMetricsCollector + SLOEvaluator]
    O --> SD[3. Service Discovery\nServiceRegistry TTL=30s]
    SD --> DL[4. Distributed Lock\nLockManager]
    DL --> Auth[5. Auth Chain\nTokenBlacklist → AuthService → TokenValidator]
    Auth --> ISA[6. Inter-service Auth\nCertificateManager → InterServiceAuthenticator]
    ISA --> IAM[7. IAM\nPDP → PEP]
    IAM --> RL[8. Rate Limiting\nTokenBucketStrategy + TierConfigs]
    RL --> LB[9. Load Balancer\nRoundRobinStrategy]
    LB --> GF[10. Gateway Filters\nAuth → Authz → RateLimit → Routing]
    GF --> GW[11. APIGateway\nFilterChain + RouteTable]
    GW --> DP[12. DataPlane.initialize\n10 argumentos]
```

### 6.1 Configurações Padrão

| Configuração | Valor |
|---|---|
| Signing key | `"mycloud-default-signing-key-32bytes!!"` (HMAC-SHA256) |
| ServiceRegistry TTL | 30.000 ms |
| DataPlane service ID | `"dataplane"` |
| DataPlane client ID | `"dataplane-client"` |
| TokenBucket capacity | 1.000 tokens, refill 100.0/s |

### 6.2 Tier Configs para Rate Limiting

| Tier | Requests/s | Burst | Concurrent | Queue |
|---|---|---|---|---|
| `free` | 100 | 50 | 20 | 10 |
| `standard` | 500 | 200 | 100 | 50 |
| `premium` | 2.000 | 1.000 | 500 | 200 |

### 6.3 Cadeia de Filtros do Gateway (REQ 8.1, 8.8)

```mermaid
sequenceDiagram
    participant Client
    participant GW as APIGateway
    participant AuthF as AuthenticationFilter
    participant AuthzF as AuthorizationFilter
    participant RLF as RateLimitFilter
    participant RF as RoutingFilter
    participant Svc as Serviço Backend

    Client->>GW: request
    GW->>AuthF: filter(request)
    AuthF->>AuthzF: next(request)
    AuthzF->>RLF: next(request)
    RLF->>RF: next(request)
    RF->>Svc: route(request)
    Svc-->>RF: response
    RF-->>Client: response
```

---

## 7. CloudResourceFactory

`CloudResourceFactory` é uma interface (Abstract Factory — REQ 14.7) que define o contrato para criação de recursos cloud:

```mermaid
classDiagram
    class CloudResourceFactory {
        <<interface>>
        +create(String type, URN urn, Map~String, String~ properties) CloudResource
    }

    class CloudResource {
        <<abstract>>
    }

    CloudResourceFactory ..> CloudResource : cria
    CloudResourceFactory ..> URN : recebe
```

Implementações concretas são responsáveis por construir a subclasse apropriada de `CloudResource` com base no `type` (ex.: `"compute"`, `"storage"`).

---

## 8. Testes

> **Nota:** A Task 20.3 (testes do DataPlane e BaseCloudService) é opcional e ainda não foi implementada. Os testes abaixo são os planejados para cobertura completa do subsistema.

| Classe de teste (planejada) | O que valida |
|---|---|
| `BaseCloudServiceTest` | Ciclo de vida completo: start() transiciona de PROVISIONING para ACTIVE (REQ 15.1); registro automático no ServiceRegistry (REQ 15.2); heartbeat periódico a cada 10s (REQ 15.3); healthCheck() retorna HEALTHY quando onHealthCheck() não lança exceção (REQ 15.4); healthCheck() retorna UNHEALTHY quando onHealthCheck() lança exceção; hooks abstratos são chamados na ordem correta (REQ 15.5); falha em onInitialize() transiciona para FAILED (REQ 15.6); stop() executa stopHeartbeat → onStop → deregister; instanceId é UUID único por instância; métricas são registradas ao iniciar (REQ 15.7, 12.10). |
| `DataPlaneTest` | Singleton retorna mesma instância em chamadas consecutivas (REQ 14.8, NF-1); auto-inicialização via DataPlaneFactory quando getInstance() é chamado sem initialize() prévio; initialize() com 8 argumentos funciona (SLOEvaluator e InterServiceAuth ficam null); initialize() com 10 argumentos popula todos os componentes; chamadas subsequentes a initialize() são no-op; resetInstance() permite reinicialização para testes; todos os getters retornam componentes não-nulos após inicialização completa. |
| `DataPlaneFactoryTest` | createAndInitialize() retorna DataPlane funcional (REQ 14.9); todos os componentes são instanciados e conectados; cadeia de filtros do gateway na ordem correta (Auth → Authz → RateLimit → Routing — REQ 8.1, 8.8); tier configs para free/standard/premium estão corretos (NF-3, NF-4, NF-5). |
| `CloudResourceFactoryTest` | Interface define contrato create(type, URN, properties) (REQ 14.7); implementações concretas criam recursos do tipo correto. |
