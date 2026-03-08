# Subsistema Load Balancer

## 1. Visão Geral

O subsistema de Load Balancer do *My Own AWS — Cloud Foundation Framework* é responsável por distribuir requisições entre instâncias saudáveis de um serviço, proteger instâncias degradadas de sobrecarga e prevenir falhas em cascata. Ele reside no pacote `com.mycloud.balancer`.

As responsabilidades principais são:

- **Round Robin** (REQ 7.1) — distribuição sequencial entre instâncias ativas via contador atômico.
- **Weighted Round Robin** (REQ 7.2) — distribuição proporcional a pesos configuráveis por instância.
- **Least Connections** (REQ 7.3) — roteamento para a instância com menor número de conexões ativas.
- **Consistent Hashing** (REQ 7.4) — mesma chave de requisição sempre mapeia para a mesma instância, minimizando redistribuição quando instâncias entram ou saem.
- **Integração com ServiceRegistry** (REQ 7.5) — consulta instâncias `HEALTHY` antes de cada roteamento.
- **HTTP 503 sem instâncias disponíveis** (REQ 7.6) — lança `ServiceUnavailableException` quando nenhuma instância passa pelo filtro.
- **Circuit Breaker por instância** (REQ 7.7–7.11) — monitora falhas e latência por destino; remove temporariamente instâncias degradadas do pool de roteamento.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class LoadBalancer {
        -ServiceRegistry serviceRegistry
        -BalancingStrategy strategy
        -ConcurrentHashMap circuitBreakers
        -int failureThreshold
        -long recoveryTimeoutMs
        +route(serviceName, requestKey) ServiceInstance
        +recordSuccess(instance)
        +recordFailure(instance)
        +getCircuitBreaker(instanceId) CircuitBreaker
    }

    class BalancingStrategy {
        <<interface>>
        +select(instances, requestKey) ServiceInstance
    }

    class RoundRobinStrategy {
        -AtomicInteger counter
        +select(instances, requestKey) ServiceInstance
    }

    class WeightedRoundRobinStrategy {
        -Map weights
        -AtomicInteger counter
        +select(instances, requestKey) ServiceInstance
    }

    class LeastConnectionsStrategy {
        -ConcurrentHashMap connectionCounts
        +select(instances, requestKey) ServiceInstance
        +incrementConnections(instanceId)
        +decrementConnections(instanceId)
        +getConnectionCount(instanceId) int
    }

    class ConsistentHashingStrategy {
        -int virtualNodes
        -TreeMap ring
        -List cachedInstanceIds
        +select(instances, requestKey) ServiceInstance
    }

    class CircuitBreaker {
        -CircuitState state
        -int failureThreshold
        -long recoveryTimeoutMs
        -AtomicInteger failureCount
        -long lastFailureTime
        +allowRequest() boolean
        +recordSuccess()
        +recordFailure()
        +getState() CircuitState
    }

    class CircuitState {
        <<enum>>
        CLOSED
        OPEN
        HALF_OPEN
    }

    class ServiceUnavailableException {
        -String serviceName
        +getServiceName() String
    }

    LoadBalancer --> BalancingStrategy : usa
    LoadBalancer --> CircuitBreaker : gerencia por instância
    LoadBalancer --> ServiceRegistry : consulta
    LoadBalancer ..> ServiceUnavailableException : lança
    RoundRobinStrategy ..|> BalancingStrategy : implementa
    WeightedRoundRobinStrategy ..|> BalancingStrategy : implementa
    LeastConnectionsStrategy ..|> BalancingStrategy : implementa
    ConsistentHashingStrategy ..|> BalancingStrategy : implementa
    CircuitBreaker --> CircuitState : estado atual
```

- `BalancingStrategy` é uma interface Strategy (GoF): o algoritmo de seleção é intercambiável sem alterar o `LoadBalancer`.
- `CircuitBreaker` é criado lazily por `instanceId` na primeira chamada a `route` ou `getCircuitBreaker`.
- `ServiceUnavailableException` carrega o `serviceName` para facilitar diagnóstico e logging.

---

## 3. Algoritmos de Balanceamento

### 3.1 Round Robin (REQ 7.1)

Distribui requisições sequencialmente entre todas as instâncias disponíveis usando um `AtomicInteger` com aritmética de módulo. Thread-safe sem locks explícitos.

```mermaid
flowchart LR
    Request([Requisição]) --> Counter["index = |counter++| % N"]
    Counter --> Select["instances.get(index)"]
    Select --> Instance([Instância selecionada])
```

**Comportamento:**
- A chave de requisição (`requestKey`) é ignorada — o Round Robin é stateless em relação ao conteúdo da requisição.
- Lista vazia retorna `null`; lista com um único elemento sempre retorna esse elemento.
- O contador nunca é resetado; o módulo garante o ciclo independentemente do valor absoluto.

### 3.2 Weighted Round Robin (REQ 7.2)

Distribui requisições proporcionalmente a pesos configurados por `instanceId`. Internamente, constrói uma lista expandida onde cada instância aparece `weight` vezes, e aplica Round Robin sobre ela.

```mermaid
flowchart TD
    Start([select]) --> Build["buildExpandedList(instances)"]
    Build --> Expand["Para cada instância:\nadicionar weight vezes à lista"]
    Expand --> RR["index = |counter++| % expanded.size()"]
    RR --> Return["expanded.get(index)"]
```

**Comportamento:**
- Instâncias sem entrada explícita no mapa de pesos recebem peso `1` (padrão).
- Pesos menores ou iguais a zero são tratados como `1` (proteção contra configuração inválida).
- A lista expandida é reconstruída a cada chamada — simples e correto para listas pequenas.

**Exemplo com pesos `{A: 1, B: 3}`:**

| Chamada | Lista expandida | Selecionada |
|---|---|---|
| 1ª | [A, B, B, B] | A |
| 2ª | [A, B, B, B] | B |
| 3ª | [A, B, B, B] | B |
| 4ª | [A, B, B, B] | B |
| 5ª | [A, B, B, B] | A (wrap) |

### 3.3 Least Connections (REQ 7.3)

Roteia para a instância com menor número de conexões ativas. Contadores são mantidos por `instanceId` em `ConcurrentHashMap<String, AtomicInteger>`.

```mermaid
flowchart TD
    Start([select]) --> Scan["Para cada instância:\nler connectionCounts.get(instanceId)"]
    Scan --> Min["Selecionar instância com menor contagem"]
    Min --> Return([Instância selecionada])
```

**Responsabilidade do chamador:** o `LoadBalancer` não incrementa/decrementa automaticamente os contadores. O chamador deve invocar `incrementConnections(instanceId)` antes de enviar a requisição e `decrementConnections(instanceId)` quando ela concluir.

**Comportamento:**
- Instâncias sem entrada no mapa têm contagem `0` (computada lazily via `computeIfAbsent`).
- `decrementConnections` nunca vai abaixo de zero (`Math.max(0, current - 1)`).
- Em caso de empate, a primeira instância na lista com a menor contagem é selecionada.

### 3.4 Consistent Hashing (REQ 7.4)

Mapeia cada instância para múltiplas posições em um anel de hash virtual (`TreeMap<Long, ServiceInstance>`). Para uma dada `requestKey`, encontra o nó mais próximo no sentido horário. Isso garante que a mesma chave sempre mapeia para a mesma instância enquanto o conjunto de instâncias não muda, e minimiza redistribuição quando instâncias são adicionadas ou removidas.

```mermaid
flowchart TD
    Start([select]) --> Rebuild{Lista mudou?}
    Rebuild -- Sim --> Build["Reconstruir anel:\npara cada instância,\nadicionar virtualNodes posições"]
    Rebuild -- Não --> Hash
    Build --> Hash["hash(requestKey)"]
    Hash --> Ceiling["ring.ceilingEntry(hash)"]
    Ceiling --> Null{entry == null?}
    Null -- Sim --> First["ring.firstEntry() (wrap-around)"]
    Null -- Não --> Return([Instância selecionada])
    First --> Return
```

**Detalhes de implementação:**
- Cada instância ocupa `virtualNodes` posições no anel (padrão: 150). Mais nós virtuais = distribuição mais uniforme.
- O hash é calculado com MD5 sobre `instanceId + "#" + i` para os nós virtuais, e sobre `requestKey` para a requisição.
- O anel é reconstruído quando a lista de instâncias muda (detectado por comparação de IDs ordenados).
- `requestKey == null` é tratado como string vazia — não lança exceção.

### 3.5 Comparativo das Estratégias

| Estratégia | Distribuição | Afinidade | Caso de uso típico |
|---|---|---|---|
| Round Robin | Uniforme | Nenhuma | Serviços stateless homogêneos |
| Weighted Round Robin | Proporcional ao peso | Nenhuma | Instâncias com capacidades diferentes |
| Least Connections | Dinâmica por carga | Nenhuma | Requisições com duração variável |
| Consistent Hashing | Baseada em hash | Por chave | Cache, sessões, sharding por usuário |

---

## 4. Algoritmo de Roteamento do LoadBalancer

O `LoadBalancer.route` combina a consulta ao `ServiceRegistry` com a filtragem por `CircuitBreaker` antes de delegar à estratégia de seleção.

```mermaid
flowchart TD
    Start([route: serviceName, requestKey]) --> NullCheck{serviceName == null?}
    NullCheck -- Sim --> NPE[Lança NullPointerException]
    NullCheck -- Não --> Registry["serviceRegistry.getHealthyInstances(serviceName)"]
    Registry --> Filter["Filtrar por CircuitBreaker:\ninstâncias onde allowRequest() == true"]
    Filter --> Empty{Lista vazia?}
    Empty -- Sim --> Throw["Lança ServiceUnavailableException\n(HTTP 503)"]
    Empty -- Não --> Select["strategy.select(routableInstances, requestKey)"]
    Select --> Return([ServiceInstance selecionada])
```

**Fluxo de feedback após o roteamento:**

```mermaid
sequenceDiagram
    participant Caller
    participant LB as LoadBalancer
    participant CB as CircuitBreaker(instanceId)

    Caller->>LB: route(serviceName, requestKey)
    LB-->>Caller: ServiceInstance

    alt Requisição bem-sucedida
        Caller->>LB: recordSuccess(instance)
        LB->>CB: recordSuccess()
    else Requisição falhou
        Caller->>LB: recordFailure(instance)
        LB->>CB: recordFailure()
    end
```

---

## 5. Circuit Breaker (REQ 7.7–7.11)

O `CircuitBreaker` implementa o State Pattern (GoF): o comportamento de `allowRequest`, `recordSuccess` e `recordFailure` varia conforme o estado atual.

### 5.1 Estados e Transições

```mermaid
stateDiagram-v2
    [*] --> CLOSED : new CircuitBreaker()

    CLOSED --> CLOSED : recordSuccess()\nou recordFailure()\n(abaixo do threshold)
    CLOSED --> OPEN : recordFailure()\n(failures >= threshold)

    OPEN --> OPEN : allowRequest()\n(timeout não expirou)
    OPEN --> HALF_OPEN : allowRequest()\n(timeout expirou)

    HALF_OPEN --> CLOSED : recordSuccess()
    HALF_OPEN --> OPEN : recordFailure()
```

**Tabela de transições:**

| Estado atual | Evento | Estado novo | Efeito |
|---|---|---|---|
| `CLOSED` | `recordFailure()` (abaixo do threshold) | `CLOSED` | Incrementa contador |
| `CLOSED` | `recordFailure()` (atinge threshold) | `OPEN` | Registra `lastFailureTime` |
| `CLOSED` | `recordSuccess()` | `CLOSED` | Sem efeito |
| `OPEN` | `allowRequest()` (timeout não expirou) | `OPEN` | Retorna `false` |
| `OPEN` | `allowRequest()` (timeout expirou) | `HALF_OPEN` | Retorna `true` (probe) |
| `HALF_OPEN` | `recordSuccess()` | `CLOSED` | Zera contador de falhas |
| `HALF_OPEN` | `recordFailure()` | `OPEN` | Reinicia timer de recuperação |

### 5.2 Semântica de `allowRequest`

```mermaid
flowchart TD
    Start([allowRequest]) --> IsClosed{state == CLOSED?}
    IsClosed -- Sim --> RetTrue([true])
    IsClosed -- Não --> IsOpen{state == OPEN?}
    IsOpen -- Não --> RetHalfOpen["true (HALF_OPEN permite probe)"]
    IsOpen -- Sim --> Elapsed{"recoveryTimeout\nexpirou?"}
    Elapsed -- Não --> RetFalse([false])
    Elapsed -- Sim --> Transition[Transicionar para HALF_OPEN]
    Transition --> RetTrue2([true])
```

### 5.3 Parâmetros de Configuração

| Parâmetro | Padrão no LoadBalancer | Descrição |
|---|---|---|
| `failureThreshold` | 5 | Falhas consecutivas para abrir o circuito |
| `recoveryTimeoutMs` | 30 000 ms | Tempo em OPEN antes de tentar HALF_OPEN |

O construtor do `CircuitBreaker` rejeita `failureThreshold <= 0` e `recoveryTimeoutMs < 0` com `IllegalArgumentException`.

### 5.4 Thread-Safety

- `state` é `volatile` — leituras sempre veem o valor mais recente.
- `failureCount` é `AtomicInteger` — incrementos são atômicos.
- `lastFailureTime` é `volatile` — escrita e leitura são atômicas para `long` em JVMs modernas.
- `transitionTo` é `synchronized` — garante que apenas uma thread realiza a transição de estado por vez.

---

## 6. ServiceUnavailableException (REQ 7.6)

`ServiceUnavailableException` é lançada por `LoadBalancer.route` quando nenhuma instância saudável com circuito aberto está disponível. Corresponde a **HTTP 503 Service Unavailable**.

```java
public class ServiceUnavailableException extends Exception {
    private final String serviceName;

    public ServiceUnavailableException(String serviceName) {
        super("No healthy instance available for service: " + serviceName);
        this.serviceName = serviceName;
    }

    public String getServiceName() { return serviceName; }
}
```

A exceção carrega o `serviceName` para que a camada HTTP possa incluir o nome do serviço na resposta de erro e nos logs.

---

## 7. Integração com ServiceRegistry

O `LoadBalancer` depende do `ServiceRegistry` exclusivamente via `getHealthyInstances(serviceName)`, que retorna apenas instâncias com `HealthStatus.HEALTHY`. Isso garante que instâncias marcadas como `UNHEALTHY` pelo heartbeat timeout ou pelo `HealthChecker` nunca recebem tráfego, independentemente do estado do `CircuitBreaker`.

```mermaid
sequenceDiagram
    participant LB as LoadBalancer
    participant SR as ServiceRegistry
    participant CB as CircuitBreaker(inst-1)
    participant CB2 as CircuitBreaker(inst-2)
    participant Strat as BalancingStrategy

    LB->>SR: getHealthyInstances("svc-a")
    SR-->>LB: [inst-1, inst-2]
    LB->>CB: allowRequest()
    CB-->>LB: true
    LB->>CB2: allowRequest()
    CB2-->>LB: false (OPEN)
    LB->>Strat: select([inst-1], requestKey)
    Strat-->>LB: inst-1
    LB-->>Caller: inst-1
```

**Dois filtros independentes:**

| Filtro | Responsável | Critério |
|---|---|---|
| Saúde da instância | `ServiceRegistry` | `HealthStatus.HEALTHY` (heartbeat + probes) |
| Disponibilidade do circuito | `CircuitBreaker` | `allowRequest() == true` |

Uma instância só recebe tráfego se passar pelos dois filtros simultaneamente.

---

## 8. Testes

| Classe de teste | O que valida |
|---|---|
| `LoadBalancerTest.RoundRobinTests` | Ciclo sequencial pelas instâncias (REQ 7.1); wrap-around na quarta chamada; instância única sempre retornada; lista vazia retorna `null`; `requestKey` ignorado. |
| `LoadBalancerTest.WeightedRoundRobinTests` | Instância mais pesada recebe mais requisições (REQ 7.2); pesos iguais produzem round-robin; instância sem peso explícito usa padrão `1`; lista vazia retorna `null`. |
| `LoadBalancerTest.LeastConnectionsTests` | Seleção da instância com zero conexões (REQ 7.3); seleção da instância com menor contagem após incrementos; decremento torna instância preferida; contagem não vai abaixo de zero; lista vazia retorna `null`. |
| `LoadBalancerTest.ConsistentHashingTests` | Mesma chave sempre mapeia para a mesma instância (REQ 7.4); chaves diferentes podem mapear para instâncias diferentes; `null` como chave não lança exceção; instância única sempre selecionada; lista vazia retorna `null`. |
| `LoadBalancerTest.LoadBalancerRoutingTests` | Roteamento retorna instância saudável do registry (REQ 7.5); lança `ServiceUnavailableException` com lista vazia (REQ 7.6); exceção carrega o `serviceName`; lança 503 quando todos os circuitos estão OPEN; rejeita `serviceName` nulo. |
| `LoadBalancerTest.CircuitBreakerTests` | Novo `CircuitBreaker` inicia em CLOSED (REQ 7.7); CLOSED permite requisições; CLOSED→OPEN ao atingir threshold (REQ 7.8); OPEN bloqueia requisições; OPEN→HALF_OPEN após timeout (REQ 7.9); OPEN não transiciona antes do timeout; HALF_OPEN→CLOSED em sucesso (REQ 7.10); HALF_OPEN→OPEN em falha (REQ 7.11); timer reinicia após retorno ao OPEN; sucesso em CLOSED não muda estado; construtor rejeita threshold ≤ 0 e timeout < 0. |
| `LoadBalancerTest.LoadBalancerCircuitBreakerTests` | `LoadBalancer` cria `CircuitBreaker` por instância (REQ 7.7); instância excluída do roteamento quando circuito OPEN (REQ 7.8); instância reincluída após recuperação para CLOSED (REQ 7.10); circuito retorna a OPEN após probe falho em HALF_OPEN (REQ 7.11). |
| `LoadBalancerTest.LoadBalancerConstructorTests` | Rejeição de `serviceRegistry` nulo; rejeição de `strategy` nulo; rejeição de `failureThreshold` ≤ 0; rejeição de `recoveryTimeoutMs` < 0. |
