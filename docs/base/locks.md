# Subsistema Distributed Lock

## 1. Visão Geral

O subsistema de Distributed Lock do *My Own AWS — Cloud Foundation Framework* é responsável por garantir exclusão mútua sobre recursos compartilhados, prevenir condições de corrida em ambientes concorrentes e fornecer tokens de fencing para proteção contra processos zumbi. Ele reside no pacote `com.mycloud.lock`.

As responsabilidades principais são:

- **Aquisição de lock** (REQ 6.1) — concede um `Lease` com `FencingToken` ao primeiro solicitante de uma chave livre.
- **Rejeição de concorrentes** (REQ 6.2) — rejeita aquisição enquanto outro holder mantém o lock ativo; libera a chave quando o holder chama `release`.
- **Renovação de lease** (REQ 6.3) — o holder pode estender o prazo de expiração antes que o lease expire.
- **Evicção lazy por expiração** (REQ 6.4) — leases expirados são detectados e substituídos na próxima chamada a `acquire`, sem thread de varredura em background.
- **Monotonicidade do FencingToken** (REQ 6.5) — cada nova concessão incrementa um contador global `AtomicLong`, garantindo ordem total entre tokens.
- **Validação de token** (REQ 6.6) — `validateFencingToken` rejeita tokens obsoletos (valor menor que o token atual do lease).
- **Independência entre chaves** (REQ 6.7) — locks em chaves distintas não interferem entre si.
- **Incremento de token após expiração** (REQ 6.8) — quando um novo holder adquire uma chave após expiração, um novo token é emitido.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class LockManager {
        -LockRepository lockRepository
        -AtomicLong fencingTokenCounter
        +acquire(key, holderId, leaseDurationMs) LockResult
        +renew(key, holderId, extensionMs) boolean
        +release(key, holderId) boolean
        +validateFencingToken(key, token) boolean
    }

    class Lease {
        +String lockKey
        +String holderId
        +FencingToken fencingToken
        +long expiresAt
        +long createdAt
        +isExpired() boolean
        +withExtendedExpiry(newExpiresAt) Lease
    }

    class FencingToken {
        +long value
        +getValue() long
        +isNewerThan(other) boolean
        +compareTo(other) int
    }

    class LockResult {
        +boolean acquired
        +Lease lease
        +String reason
        +granted(lease)$ LockResult
        +rejected(reason)$ LockResult
    }

    class LockRepository {
        <<interface>>
        +save(lease)
        +findByKey(lockKey) Optional
        +delete(lockKey)
    }

    class InMemoryLockRepository {
        -ConcurrentHashMap~String, Lease~ store
        +save(lease)
        +findByKey(lockKey) Optional
        +delete(lockKey)
    }

    LockManager --> LockRepository : usa
    LockManager ..> LockResult : retorna
    LockManager ..> Lease : gerencia
    LockResult --> Lease : contém
    Lease --> FencingToken : carrega
    InMemoryLockRepository ..|> LockRepository : implementa
```

- `Lease` é imutável. O método `withExtendedExpiry` retorna uma nova instância preservando o mesmo `FencingToken`, sem alterar o objeto original.
- `FencingToken` é imutável e implementa `Comparable<FencingToken>`, permitindo ordenação natural por valor.
- `LockResult` é um record com semântica clara: quando `acquired=true`, `lease` é não-nulo e `reason` é nulo; quando `acquired=false`, `lease` é nulo e `reason` explica a rejeição.
- `LockRepository` abstrai o armazenamento, permitindo substituição por implementações distribuídas em produção.

---

## 3. Ciclo de Vida de um Lock

Um lock percorre os seguintes estados ao longo de sua existência no `LockManager`:

```mermaid
stateDiagram-v2
    [*] --> ATIVO : acquire() — chave livre
    ATIVO --> ATIVO : renew() pelo holder\n(antes da expiração)
    ATIVO --> EXPIRADO : tempo decorrido\n> leaseDurationMs
    EXPIRADO --> ATIVO : acquire() por novo holder\n(evicção lazy + novo token)
    ATIVO --> [*] : release() pelo holder
    EXPIRADO --> [*] : release() — no-op\n(holder não é mais dono)
```

**Transições:**

| Evento | Estado anterior | Estado novo | FencingToken |
|---|---|---|---|
| `acquire()` — chave livre | — | `ATIVO` | novo token emitido |
| `acquire()` — mesmo holder, lease ativo | `ATIVO` | `ATIVO` | token preservado |
| `acquire()` — holder diferente, lease ativo | `ATIVO` | `ATIVO` | rejeitado (sem mudança) |
| `acquire()` — lease expirado | `EXPIRADO` | `ATIVO` | novo token emitido |
| `renew()` — pelo holder, antes da expiração | `ATIVO` | `ATIVO` | token preservado |
| `renew()` — lease expirado ou holder errado | qualquer | inalterado | rejeitado (sem mudança) |
| `release()` — pelo holder | `ATIVO` | removido | — |
| `release()` — por não-holder | qualquer | inalterado | rejeitado (sem mudança) |

---

## 4. LockManager

### 4.1 Aquisição de Lock (REQ 6.1, 6.2, 6.7, 6.8)

`acquire(key, holderId, leaseDurationMs)` verifica se a chave está livre ou expirada. Se livre, cria um novo `Lease` com um `FencingToken` incrementado e persiste no repositório. Se o mesmo holder já detém o lock ativo, retorna sucesso sem incrementar o token. Se outro holder detém o lock ativo, retorna `LockResult.rejected`.

```mermaid
flowchart TD
    Start([acquire]) --> NullCheck{key ou holderId\nsão nulos?}
    NullCheck -- Sim --> NPE[Lança NullPointerException]
    NullCheck -- Não --> Find[lockRepository.findByKey(key)]
    Find --> Exists{Lease existe?}
    Exists -- Não --> Grant[Emitir novo FencingToken\nCriar Lease\nlockRepository.save\nRetornar granted]
    Exists -- Sim --> Expired{lease.isExpired?}
    Expired -- Sim --> Grant
    Expired -- Não --> SameHolder{holderId == lease.holderId?}
    SameHolder -- Sim --> GrantSame[Retornar granted\ncom lease existente\nsem novo token]
    SameHolder -- Não --> Reject[Retornar rejected\ncom motivo]
```

**Comportamentos importantes:**
- O contador `AtomicLong` é incrementado a cada nova concessão, inclusive após expiração. Não é incrementado em re-aquisição pelo mesmo holder.
- A expiração é avaliada de forma lazy: não há thread de varredura; o lease expirado é detectado e substituído apenas na próxima chamada a `acquire`.
- Locks em chaves distintas são completamente independentes — adquirir `key-A` não interfere em `key-B` (REQ 6.7).

### 4.2 Renovação e Liberação (REQ 6.2, 6.3)

`renew(key, holderId, extensionMs)` estende o prazo do lease se o chamador for o holder e o lease ainda não tiver expirado. Retorna `false` em qualquer outro caso. Internamente, cria um novo `Lease` via `withExtendedExpiry`, preservando o mesmo `FencingToken`.

`release(key, holderId)` remove o lease do repositório se o chamador for o holder. Retorna `false` se não houver lease ou se o chamador não for o holder.

```mermaid
sequenceDiagram
    participant Caller
    participant LockManager
    participant Repository as LockRepository

    Caller->>LockManager: renew(key, holderId, extensionMs)
    LockManager->>Repository: findByKey(key)
    alt lease existe, não expirado e holder correto
        LockManager->>Repository: save(lease.withExtendedExpiry(now + extensionMs))
        LockManager-->>Caller: true
    else lease inexistente, expirado ou holder errado
        LockManager-->>Caller: false
    end

    Caller->>LockManager: release(key, holderId)
    LockManager->>Repository: findByKey(key)
    alt lease existe e holder correto
        LockManager->>Repository: delete(key)
        LockManager-->>Caller: true
    else lease inexistente ou holder errado
        LockManager-->>Caller: false
    end
```

### 4.3 Validação de FencingToken (REQ 6.6)

`validateFencingToken(key, token)` verifica se o token apresentado é válido para a chave informada. Usa semântica `>=`: um token é aceito se seu valor for maior ou igual ao valor do token do lease atual. Retorna `false` se não houver lease para a chave.

```mermaid
flowchart TD
    Start([validateFencingToken]) --> Find[lockRepository.findByKey(key)]
    Find --> Exists{Lease existe?}
    Exists -- Não --> RetFalse[Retornar false]
    Exists -- Sim --> Compare{"token.value >=\nlease.fencingToken.value?"}
    Compare -- Sim --> RetTrue[Retornar true]
    Compare -- Não --> RetFalse2[Retornar false]
```

**Semântica `>=`:** um token igual ao token atual é aceito, pois representa o holder legítimo do lease vigente. Tokens com valor menor indicam operações de processos zumbi que detinham um lease anterior e devem ser rejeitados.

---

## 5. FencingToken

O `FencingToken` é o mecanismo central de prevenção de processos zumbi (*zombie prevention*). Em sistemas distribuídos, um processo pode pausar (GC, rede lenta, swap) e acordar acreditando ainda deter o lock, quando na verdade o lease já expirou e outro processo assumiu o recurso.

O padrão de fencing resolve isso da seguinte forma:

1. Cada nova concessão de lock emite um token com valor estritamente maior que todos os anteriores (contador global `AtomicLong`).
2. O holder inclui seu `FencingToken` em toda operação sobre o recurso protegido.
3. O recurso (ou o `LockManager` via `validateFencingToken`) rejeita operações com tokens obsoletos (valor menor que o token atual).

```mermaid
sequenceDiagram
    participant P1 as Processo A (zumbi)
    participant P2 as Processo B (holder atual)
    participant LM as LockManager
    participant R as Recurso Protegido

    P1->>LM: acquire(key) → token=1
    Note over P1: Processo A pausa (GC / rede)
    Note over LM: Lease de A expira
    P2->>LM: acquire(key) → token=2
    P2->>R: operação com token=2 ✓
    P1->>R: operação com token=1 ✗ (rejeitado)
    Note over R: validateFencingToken: 1 < 2 → false
```

**Propriedades do `FencingToken`:**
- `value` deve ser `>= 0`; o construtor rejeita valores negativos.
- `isNewerThan(other)` retorna `true` se `this.value > other.value`.
- `compareTo` segue a ordem natural dos valores (`Long.compare`).
- Imutável: `equals`, `hashCode` e `toString` baseados em `value`.

---

## 6. LockRepository

`LockRepository` abstrai o armazenamento de leases, permitindo que o `LockManager` opere sem conhecer detalhes de persistência.

```mermaid
classDiagram
    class LockRepository {
        <<interface>>
        +save(lease)
        +findByKey(lockKey) Optional~Lease~
        +delete(lockKey)
    }

    class InMemoryLockRepository {
        -ConcurrentHashMap~String, Lease~ store
        +save(lease)
        +findByKey(lockKey) Optional~Lease~
        +delete(lockKey)
    }

    InMemoryLockRepository ..|> LockRepository : implementa
```

`InMemoryLockRepository` usa `ConcurrentHashMap<String, Lease>` com chave sendo o `lockKey`. Todas as operações são O(1) e thread-safe. Adequada para nó único e testes; para produção distribuída, deve ser substituída por implementação baseada em store externo (ex.: Redis, etcd, ZooKeeper).

**Semântica das operações:**

| Método | Comportamento |
|---|---|
| `save` | Cria ou substitui o lease pela chave `lockKey` |
| `findByKey` | Retorna `Optional.empty()` se não houver lease para a chave |
| `delete` | Remove o lease; no-op silencioso se a chave não existir |

---

## 7. Testes

| Classe de teste | Nested class | O que valida |
|---|---|---|
| `LockManagerTest` | `AcquireTests` | Aquisição em chave livre concede lock (REQ 6.1); resultado granted contém lease não-nulo; lease carrega FencingToken positivo; aquisição por holder diferente é rejeitada (REQ 6.2); resultado rejected contém motivo não-nulo; chaves independentes não se bloqueiam (REQ 6.7); mesmo holder re-adquirindo retorna sucesso; re-aquisição pelo mesmo holder não incrementa FencingToken; rejeição de `key` nulo; rejeição de `holderId` nulo. |
| `LockManagerTest` | `RenewTests` | Renovação pelo holder antes da expiração retorna `true` (REQ 6.3); renovação estende o `expiresAt` do lease; renovação por não-holder retorna `false`; renovação em lease expirado retorna `false`; renovação em chave sem lease retorna `false`. |
| `LockManagerTest` | `ReleaseTests` | Liberação pelo holder remove o lease (REQ 6.2); após liberação, outro holder pode adquirir; liberação por não-holder retorna `false`; liberação em chave sem lease retorna `false`. |
| `LockManagerTest` | `ExpiryTests` | Após expiração, novo holder pode adquirir (evicção lazy — REQ 6.4); FencingToken é incrementado quando novo holder adquire após expiração (REQ 6.8). |
| `LockManagerTest` | `FencingTokenMonotonicityTests` | FencingTokens são monotonicamente crescentes em concessões sucessivas na mesma chave (REQ 6.5); tokens em chaves diferentes também são globalmente ordenados (contador `AtomicLong` único). |
| `LockManagerTest` | `ValidateFencingTokenTests` | Token atual é aceito (semântica `>=` — REQ 6.6); token obsoleto (valor < atual) é rejeitado; token igual ao token do lease atual é aceito; `validateFencingToken` retorna `false` quando não há lease. |
| `LockManagerTest` | `ConstructorValidationTests` | Construtor rejeita repositório nulo (`NullPointerException`). |
