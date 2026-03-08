# Subsistema Service Discovery

## 1. Visão Geral

O subsistema de Service Discovery do *My Own AWS — Cloud Foundation Framework* é responsável por manter um catálogo atualizado de instâncias de serviço ativas, notificar componentes interessados sobre mudanças de topologia e remover instâncias que deixam de responder. Ele reside no pacote `com.mycloud.discovery`.

As responsabilidades principais são:

- **Auto-registro** (REQ 5.1) — instâncias se registram com metadados completos (host, porta, versão, health endpoint).
- **Heartbeat periódico** (REQ 5.2) — instâncias ativas renovam sua presença em intervalo configurável.
- **Evicção por timeout** (REQ 5.3) — instâncias sem heartbeat dentro do timeout são marcadas como `UNHEALTHY`.
- **Deregistro gracioso** (REQ 5.4) — instâncias encerradas corretamente se removem do catálogo.
- **Catálogo consultável** (REQ 5.5) — por nome de serviço, tags de metadados e status de saúde.
- **Descoberta client-side e server-side** (REQ 5.7, 5.8) — o cliente recebe a lista completa ou o LoadBalancer consulta diretamente.
- **Probes ativos** (REQ 5.9) — `HealthChecker` executa HTTP GET em `/healthz` em intervalo configurável.
- **Remoção por falhas consecutivas** (REQ 5.10) — após N falhas seguidas, a instância é deregistrada.
- **Eventos de topologia via Observer** (REQ 5.11) — `REGISTERED`, `DEREGISTERED` e `HEALTH_CHANGED` notificam observadores registrados.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class ServiceRegistry {
        -ServiceInstanceRepository repository
        -long heartbeatTimeoutMs
        -ConcurrentHashMap lastHeartbeats
        -CopyOnWriteArrayList observers
        +register(instance)
        +deregister(serviceId, instanceId)
        +heartbeat(serviceId, instanceId)
        +evictStaleInstances()
        +getHealthyInstances(serviceId) List
        +getAllInstances(serviceId) List
        +findAll() List
        +findByTags(tags) List
        +findByStatus(serviceId, status) List
        +addObserver(observer)
        +removeObserver(observer)
    }

    class ServiceInstance {
        +String serviceId
        +String instanceId
        +String host
        +int port
        +String version
        +String healthEndpoint
        +Map metadata
        +HealthStatus status
        +withStatus(status) ServiceInstance
    }

    class HealthStatus {
        <<enum>>
        HEALTHY
        UNHEALTHY
        UNKNOWN
    }

    class TopologyObserver {
        <<interface>>
        +onTopologyChange(event)
    }

    class TopologyEvent {
        +EventType type
        +ServiceInstance instance
        +long timestamp
    }

    class TopologyEvent.EventType {
        <<enum>>
        REGISTERED
        DEREGISTERED
        HEALTH_CHANGED
    }

    class HealthChecker {
        -ServiceRegistry registry
        -int probeIntervalMs
        -int failureThreshold
        -ConcurrentHashMap consecutiveFailures
        +run()
        +probe(instance) HealthStatus
        +getConsecutiveFailures(instanceId) int
        +getProbeIntervalMs() int
        +getFailureThreshold() int
    }

    class ServiceInstanceRepository {
        <<interface>>
        +save(instance)
        +delete(serviceId, instanceId)
        +findByServiceAndInstanceId(serviceId, instanceId) Optional
        +findByServiceId(serviceId) Collection
        +findAll() Collection
        +findByServiceIdAndStatus(serviceId, status) Collection
        +findByTags(tags) Collection
    }

    class InMemoryServiceInstanceRepository {
        -ConcurrentHashMap store
        +save(instance)
        +delete(serviceId, instanceId)
        +findByServiceAndInstanceId(serviceId, instanceId) Optional
        +findByServiceId(serviceId) Collection
        +findAll() Collection
        +findByServiceIdAndStatus(serviceId, status) Collection
        +findByTags(tags) Collection
    }

    ServiceRegistry --> ServiceInstanceRepository : usa
    ServiceRegistry --> TopologyObserver : notifica
    ServiceRegistry ..> TopologyEvent : emite
    ServiceRegistry ..> ServiceInstance : gerencia
    HealthChecker --> ServiceRegistry : consulta e deregistra
    TopologyEvent --> ServiceInstance : referencia
    TopologyEvent --> TopologyEvent.EventType : tipo
    ServiceInstance --> HealthStatus : status
    InMemoryServiceInstanceRepository ..|> ServiceInstanceRepository : implementa
```

- `ServiceInstance` é um record imutável. O método `withStatus` retorna uma nova instância com o status alterado, preservando imutabilidade.
- `TopologyEvent` é um record imutável com tipo, instância afetada e timestamp epoch-millis.
- `ServiceInstanceRepository` abstrai o armazenamento, permitindo substituição por implementações distribuídas em produção.

---

## 3. Ciclo de Vida de uma Instância

Uma instância percorre os seguintes estados ao longo de sua existência no registry:

```mermaid
stateDiagram-v2
    [*] --> HEALTHY : register()
    HEALTHY --> HEALTHY : heartbeat() dentro do timeout
    HEALTHY --> UNHEALTHY : evictStaleInstances()\n(sem heartbeat > timeout)
    UNHEALTHY --> HEALTHY : heartbeat() recebido
    HEALTHY --> [*] : deregister()
    UNHEALTHY --> [*] : deregister() ou\nHealthChecker N falhas
```

**Transições:**

| Evento | Estado anterior | Estado novo | Evento emitido |
|---|---|---|---|
| `register()` | — | `HEALTHY` | `REGISTERED` |
| `heartbeat()` (instância saudável) | `HEALTHY` | `HEALTHY` | nenhum |
| `heartbeat()` (instância degradada) | `UNHEALTHY` | `HEALTHY` | `HEALTH_CHANGED` |
| `evictStaleInstances()` | `HEALTHY` | `UNHEALTHY` | `HEALTH_CHANGED` |
| `deregister()` | qualquer | removida | `DEREGISTERED` |
| HealthChecker N falhas | qualquer | removida | `DEREGISTERED` |

---

## 4. ServiceRegistry

### 4.1 Registro e Deregistro (REQ 5.1, 5.4)

`register(instance)` persiste a instância no repositório, registra o timestamp do heartbeat inicial e emite `REGISTERED`. `deregister(serviceId, instanceId)` remove a instância somente se ela existir — caso contrário é um no-op silencioso — e emite `DEREGISTERED`.

```mermaid
sequenceDiagram
    participant Caller
    participant ServiceRegistry
    participant Repository as ServiceInstanceRepository
    participant Observers as TopologyObservers

    Caller->>ServiceRegistry: register(instance)
    ServiceRegistry->>Repository: save(instance)
    ServiceRegistry->>ServiceRegistry: lastHeartbeats.put(instanceId, now)
    ServiceRegistry->>Observers: onTopologyChange(REGISTERED)

    Caller->>ServiceRegistry: deregister(serviceId, instanceId)
    ServiceRegistry->>Repository: findByServiceAndInstanceId(...)
    alt instância existe
        ServiceRegistry->>Repository: delete(serviceId, instanceId)
        ServiceRegistry->>ServiceRegistry: lastHeartbeats.remove(instanceId)
        ServiceRegistry->>Observers: onTopologyChange(DEREGISTERED)
    else não existe
        ServiceRegistry-->>Caller: no-op
    end
```

### 4.2 Heartbeat e Evicção (REQ 5.2, 5.3)

`heartbeat(serviceId, instanceId)` atualiza o timestamp da instância. Se a instância estava `UNHEALTHY`, ela é restaurada para `HEALTHY` e um evento `HEALTH_CHANGED` é emitido.

`evictStaleInstances()` deve ser chamado periodicamente por um scheduler externo. Ele percorre todas as instâncias e marca como `UNHEALTHY` aquelas cujo último heartbeat excedeu `heartbeatTimeoutMs`.

```mermaid
flowchart TD
    Start([evictStaleInstances]) --> ForEach[Para cada instância no repositório]
    ForEach --> GetBeat[Obter lastHeartbeat da instância]
    GetBeat --> Check{"now − lastBeat > timeout\nou lastBeat == null?"}
    Check -- Não --> Next[Próxima instância]
    Check -- Sim --> IsHealthy{status == HEALTHY?}
    IsHealthy -- Não --> Next
    IsHealthy -- Sim --> Mark[Salvar instância com UNHEALTHY]
    Mark --> Notify[Emitir HEALTH_CHANGED]
    Notify --> Next
    Next --> Done([Fim])
```

### 4.3 Consultas (REQ 5.5, 5.6, 5.7, 5.8)

| Método | Descrição | Modo de descoberta |
|---|---|---|
| `getHealthyInstances(serviceId)` | Apenas instâncias `HEALTHY` | Server-side |
| `getAllInstances(serviceId)` | Todas as instâncias, independente do status | Client-side |
| `findByTags(tags)` | Instâncias que contêm todos os pares chave-valor informados | Ambos |
| `findByStatus(serviceId, status)` | Instâncias com status específico | Ambos |
| `findAll()` | Todas as instâncias de todos os serviços | Usado pelo HealthChecker |

---

## 5. HealthChecker (REQ 5.9, 5.10)

`HealthChecker` implementa `Runnable` e executa uma rodada de probes a cada chamada de `run()`. Cada probe é um HTTP GET no endpoint `/healthz` da instância. Respostas HTTP 2xx indicam `HEALTHY`; qualquer outro resultado ou exceção de I/O indica `UNHEALTHY`.

### 5.1 Lógica de Falhas Consecutivas

```mermaid
flowchart TD
    Start([run]) --> ForEach[Para cada instância em registry.findAll]
    ForEach --> Probe[probe(instance)]
    Probe --> Healthy{resultado == HEALTHY?}
    Healthy -- Sim --> Reset[consecutiveFailures.remove(instanceId)]
    Healthy -- Não --> Increment["failures = consecutiveFailures.merge(instanceId, 1, +)"]
    Increment --> Threshold{"failures >= failureThreshold?"}
    Threshold -- Não --> Next[Próxima instância]
    Threshold -- Sim --> Deregister[registry.deregister(serviceId, instanceId)]
    Deregister --> ClearCounter[consecutiveFailures.remove(instanceId)]
    ClearCounter --> Next
    Reset --> Next
    Next --> Done([Fim])
```

**Comportamentos importantes:**
- Um probe bem-sucedido zera o contador de falhas consecutivas, mesmo que a instância tenha acumulado falhas anteriores.
- Somente a instância que atingiu o threshold é deregistrada; outras instâncias do mesmo serviço não são afetadas.
- O deregistro via `HealthChecker` emite o evento `DEREGISTERED` normalmente, notificando todos os observadores.

### 5.2 Construção da URL de Probe

O `HealthChecker` constrói a URL de probe a partir dos campos de `ServiceInstance`:

- Se `healthEndpoint` já começa com `http://` ou `https://`, é usado diretamente.
- Caso contrário, a URL é montada como `http://<host>:<port><healthEndpoint>`.

### 5.3 Timeouts HTTP

| Parâmetro | Padrão | Descrição |
|---|---|---|
| `connectTimeoutMs` | 2000 ms | Timeout para estabelecer a conexão TCP |
| `readTimeoutMs` | 2000 ms | Timeout para receber a resposta HTTP |
| `probeIntervalMs` | configurável | Intervalo entre rodadas de probe (gerenciado pelo scheduler externo) |
| `failureThreshold` | configurável | Número de falhas consecutivas antes do deregistro |

---

## 6. Observer Pattern (REQ 5.11, 14.5)

`ServiceRegistry` mantém uma lista de `TopologyObserver` em `CopyOnWriteArrayList`, garantindo thread-safety sem locks durante a iteração de notificação.

```mermaid
sequenceDiagram
    participant Registry as ServiceRegistry
    participant O1 as Observer 1
    participant O2 as Observer 2
    participant ON as Observer N

    Registry->>O1: onTopologyChange(event)
    Registry->>O2: onTopologyChange(event)
    Registry->>ON: onTopologyChange(event)
```

**Contrato do observer:**
- `addObserver(observer)` — registra um novo observador; rejeita `null`.
- `removeObserver(observer)` — remove o observador; no-op se não estiver registrado.
- Observadores removidos não recebem eventos subsequentes.
- Todos os observadores registrados recebem o mesmo objeto `TopologyEvent` imutável.

---

## 7. ServiceInstanceRepository (REQ 5.5, 5.6, 5.7, 5.8)

`ServiceInstanceRepository` abstrai o armazenamento de instâncias, permitindo que o `ServiceRegistry` opere sem conhecer detalhes de persistência.

```mermaid
classDiagram
    class ServiceInstanceRepository {
        <<interface>>
        +save(instance)
        +delete(serviceId, instanceId)
        +findByServiceAndInstanceId(serviceId, instanceId) Optional
        +findByServiceId(serviceId) Collection
        +findAll() Collection
        +findByServiceIdAndStatus(serviceId, status) Collection
        +findByTags(tags) Collection
    }

    class InMemoryServiceInstanceRepository {
        -ConcurrentHashMap~String, ConcurrentHashMap~ store
        +save(instance)
        +delete(serviceId, instanceId)
        +findByServiceAndInstanceId(serviceId, instanceId) Optional
        +findByServiceId(serviceId) Collection
        +findAll() Collection
        +findByServiceIdAndStatus(serviceId, status) Collection
        +findByTags(tags) Collection
    }

    InMemoryServiceInstanceRepository ..|> ServiceInstanceRepository : implementa
```

`InMemoryServiceInstanceRepository` usa uma estrutura `ConcurrentHashMap<serviceId, ConcurrentHashMap<instanceId, ServiceInstance>>`. Todas as operações são O(1) para acesso por chave composta e thread-safe. Adequada para nó único e testes; para produção distribuída, deve ser substituída por implementação baseada em store externo.

**Semântica das operações:**

| Método | Comportamento |
|---|---|
| `save` | Cria ou substitui a instância pela chave composta `(serviceId, instanceId)` |
| `delete` | Remove a instância; remove o mapa do serviço se ficar vazio |
| `findByServiceAndInstanceId` | Retorna `Optional.empty()` se não encontrado |
| `findByTags` | Retorna todas as instâncias se `tags` for vazio ou nulo |

---

## 8. Singleton e Injeção de Dependência

`ServiceRegistry` expõe um Singleton via double-checked locking para uso no `DataPlane`:

```java
public static ServiceRegistry getInstance() {
    if (instance == null) {
        synchronized (ServiceRegistry.class) {
            if (instance == null) {
                instance = new ServiceRegistry(
                    new InMemoryServiceInstanceRepository(),
                    DEFAULT_HEARTBEAT_TIMEOUT_MS);
            }
        }
    }
    return instance;
}
```

Para testes, o construtor público aceita um `ServiceInstanceRepository` e um `heartbeatTimeoutMs` arbitrários, permitindo injeção de dependência sem o Singleton. O método `resetInstance()` (package-private) permite resetar o estado entre testes.

---

## 9. Testes

| Classe de teste | O que valida |
|---|---|
| `ServiceRegistryTest.RegistrationTests` | Registro aparece no pool saudável (REQ 5.1); múltiplas instâncias catalogadas (REQ 5.5); deregistro remove do pool (REQ 5.4); deregistro de instância inexistente é no-op; consulta por nome de serviço e por tags de metadados (REQ 5.5, 5.6). |
| `ServiceRegistryTest.HeartbeatTests` | Heartbeat mantém instância viva além do timeout (REQ 5.2); instância marcada `UNHEALTHY` após timeout (REQ 5.3); heartbeat restaura instância `UNHEALTHY` para `HEALTHY`; heartbeat em instância inexistente lança `IllegalArgumentException`. |
| `ServiceRegistryTest.ObserverTests` | Evento `REGISTERED` emitido no registro (REQ 5.11); evento `DEREGISTERED` emitido no deregistro; evento `HEALTH_CHANGED` emitido na evicção e na restauração via heartbeat; múltiplos observadores recebem o mesmo evento; observador removido não recebe eventos; evento carrega timestamp não-zero. |
| `ServiceRegistryTest.HealthCheckerTests` | Probe saudável zera contador de falhas (REQ 5.9); deregistro após N falhas consecutivas (REQ 5.10); instância não deregistrada antes do threshold; contador reseta após probe bem-sucedido; apenas a instância falhando é deregistrada; deregistro emite evento `DEREGISTERED`. Usa `ControllableHealthChecker` para evitar conexões HTTP reais. |
| `ServiceRegistryTest.ConstructorValidationTests` | Rejeição de repositório nulo; rejeição de timeout não-positivo para `ServiceRegistry`; rejeição de `probeIntervalMs` e `failureThreshold` não-positivos para `HealthChecker`. |
