# Subsistema Rate Limiting

## 1. Visão Geral

O subsistema de rate limiting do *My Own AWS — Cloud Foundation Framework* é responsável por controlar a taxa de requisições aceitas por organização, conta, usuário e serviço. Ele reside no pacote `com.mycloud.ratelimit` e opera sobre o contexto de identidade definido em `RateLimitContext`.

As responsabilidades principais são:

- **Controle de rajadas** (REQ 4.1) — algoritmo Token Bucket com capacidade `C` e taxa de reposição `R` tokens/segundo.
- **Taxa constante** (REQ 4.2) — algoritmo Leaky Bucket com taxa de vazamento configurável.
- **Avaliação hierárquica** (REQ 4.3) — quatro níveis em cascata: global → per-account → per-user → per-service; o limite mais restritivo prevalece.
- **Rejeição com HTTP 429** (REQ 4.4) — quando qualquer nível da hierarquia esgota seu limite.
- **Headers de resposta** (REQ 4.5) — `X-RateLimit-Limit`, `X-RateLimit-Remaining` e `X-RateLimit-Reset` populados a partir de `RateLimitResult`.
- **Estado compartilhado** (REQ 4.6) — `RateLimitStateRepository` abstrai o armazenamento do estado dos buckets.
- **Fail-open** (REQ 4.7) — quando o repositório está indisponível, a requisição é aprovada com log de aviso.
- **Configuração por tier** (REQ 4.8) — limites diferenciados para `free`, `standard` e `premium` via `TierConfig`.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class RateLimiter {
        -String DEFAULT_TIER
        -RateLimitStrategy strategy
        -RateLimitStateRepository repository
        -Map~String,TierConfig~ tierConfigs
        +evaluate(context) RateLimitResult
        -evaluateHierarchy(context) RateLimitResult
        -checkLevel(key, limit) RateLimitResult
        -failOpen(cause) RateLimitResult
    }

    class RateLimitStrategy {
        <<interface>>
        +tryConsume(key, tokens) RateLimitResult
        +reset(key)
    }

    class TokenBucketStrategy {
        -int capacity
        -double refillRate
        -ConcurrentHashMap buckets
        +tryConsume(key, tokens) RateLimitResult
        +reset(key)
    }

    class LeakyBucketStrategy {
        -int capacity
        -double leakRate
        -ConcurrentHashMap buckets
        +tryConsume(key, tokens) RateLimitResult
        +reset(key)
    }

    class RateLimitResult {
        +boolean allowed
        +int limit
        +int remaining
        +long resetAt
    }

    class RateLimitContext {
        +String orgId
        +String accountId
        +String userId
        +String serviceName
        +String tier
    }

    class TierConfig {
        +int globalLimit
        +int accountLimit
        +int userLimit
        +int serviceLimit
    }

    class RateLimitStateRepository {
        <<interface>>
        +get(key) Optional~BucketState~
        +put(key, state)
        +remove(key)
    }

    class InMemoryRateLimitStateRepository {
        -ConcurrentHashMap store
        +get(key) Optional~BucketState~
        +put(key, state)
        +remove(key)
    }

    class BucketState {
        +double tokens
        +long lastUpdatedMs
    }

    RateLimiter --> RateLimitStrategy : usa
    RateLimiter --> RateLimitStateRepository : usa
    RateLimiter --> TierConfig : consulta
    RateLimiter ..> RateLimitContext : recebe
    RateLimiter ..> RateLimitResult : retorna
    TokenBucketStrategy ..|> RateLimitStrategy : implementa
    LeakyBucketStrategy ..|> RateLimitStrategy : implementa
    InMemoryRateLimitStateRepository ..|> RateLimitStateRepository : implementa
    RateLimitStateRepository ..> BucketState : armazena
```

- `RateLimitResult` é um record imutável com os quatro campos necessários para popular os headers HTTP de resposta.
- `RateLimitContext` é um record imutável que carrega a identidade da requisição: organização, conta, usuário, serviço e tier.
- `TierConfig` é um record imutável com os quatro limites configuráveis por tier.
- `BucketState` é um record interno de `RateLimitStateRepository` que persiste o estado do bucket entre requisições.

---

## 3. Algoritmos de Rate Limiting

### 3.1 Token Bucket (REQ 4.1)

O Token Bucket mantém um balde com capacidade máxima `C` tokens. Cada requisição consome 1 token. Tokens são repostos continuamente à taxa `R` tokens/segundo, até o limite `C`.

**Inicialização** (REQ 4.9): o balde começa com exatamente `C` tokens — ou seja, a primeira rajada de até `C` requisições é aceita imediatamente.

**Consumo** (REQ 4.10): consumir `N` tokens resulta em `max(0, atual - N)` tokens restantes.

**Reposição** (REQ 4.11): a cada chamada, o tempo decorrido `T` desde a última reposição é calculado e `min(R * T, C - atual)` tokens são adicionados ao balde.

A operação é atômica via `ConcurrentHashMap.compute`, garantindo thread-safety sem locks explícitos.

```mermaid
flowchart TD
    Start([tryConsume: key, tokens]) --> GetBucket[Obter ou criar bucket\ninicializado com C tokens]
    GetBucket --> CalcTime[Calcular T = agora - lastRefillTime]
    CalcTime --> Refill["Repor min(R×T, C−atual) tokens"]
    Refill --> Check{atual ≥ tokens?}
    Check -- Sim --> Consume["atual = atual − tokens\nallowed = true"]
    Check -- Não --> Deny["atual inalterado\nallowed = false"]
    Consume --> Result[Retorna RateLimitResult\nallowed, limit=C, remaining, resetAt]
    Deny --> Result
```

### 3.2 Leaky Bucket (REQ 4.2)

O Leaky Bucket modela uma fila com capacidade `C`. Requisições enchem o balde; o balde vaza à taxa constante `leakRate` requisições/segundo. Uma requisição é aceita somente se `nível atual + tokens ≤ C`.

Ao contrário do Token Bucket, o Leaky Bucket não permite rajadas: a taxa de saída é sempre constante, independentemente de períodos de inatividade anteriores.

A operação também é atômica via `ConcurrentHashMap.compute`.

```mermaid
flowchart TD
    Start([tryConsume: key, tokens]) --> GetBucket[Obter ou criar bucket\nnível = 0]
    GetBucket --> CalcLeak["Calcular vazamento:\nnível = max(0, nível − leakRate×T)"]
    CalcLeak --> Check{"nível + tokens ≤ C?"}
    Check -- Sim --> Accept["nível = nível + tokens\nallowed = true"]
    Check -- Não --> Reject["nível inalterado\nallowed = false"]
    Accept --> Result[Retorna RateLimitResult\nallowed, limit=C, remaining, resetAt]
    Reject --> Result
```

### 3.3 Comparativo

| Característica | Token Bucket | Leaky Bucket |
|---|---|---|
| Permite rajadas | Sim — até `C` tokens acumulados | Não — taxa de saída sempre constante |
| Reposição | Proporcional ao tempo decorrido | Vazamento proporcional ao tempo decorrido |
| Caso de uso típico | APIs que toleram picos pontuais | Serviços que exigem taxa uniforme |
| Parâmetro principal | `capacity` (C) + `refillRate` (R) | `capacity` (C) + `leakRate` |

---

## 4. Avaliação Multi-nível (REQ 4.3)

O `RateLimiter` avalia a requisição em quatro níveis hierárquicos em cascata. O primeiro nível que rejeitar a requisição interrompe a avaliação e retorna `allowed = false`. Somente se todos os quatro níveis aprovarem a requisição ela é aceita.

**Chaves compostas por nível:**

| Nível | Chave |
|---|---|
| Global | `global:<orgId>` |
| Por conta | `account:<orgId>:<accountId>` |
| Por usuário | `user:<orgId>:<accountId>:<userId>` |
| Por serviço | `service:<orgId>:<accountId>:<serviceName>` |

```mermaid
flowchart TD
    Start([evaluate: RateLimitContext]) --> Tier[resolveTierConfig\npor context.tier]
    Tier --> Global["checkLevel(globalKey, config.globalLimit)"]
    Global -->|allowed = false| Reject429([Retorna RateLimitResult\nallowed = false])
    Global -->|allowed = true| Account["checkLevel(accountKey, config.accountLimit)"]
    Account -->|allowed = false| Reject429
    Account -->|allowed = true| User["checkLevel(userKey, config.userLimit)"]
    User -->|allowed = false| Reject429
    User -->|allowed = true| Service["checkLevel(serviceKey, config.serviceLimit)"]
    Service --> Return([Retorna RateLimitResult\ndo nível de serviço])
```

**Fluxo interno de `checkLevel`:**

```mermaid
sequenceDiagram
    participant RateLimiter
    participant Repository as RateLimitStateRepository
    participant Strategy as RateLimitStrategy

    RateLimiter->>Repository: get(key)
    Repository-->>RateLimiter: Optional~BucketState~
    note over RateLimiter: se presente → sincroniza estado na strategy (best-effort)
    RateLimiter->>Strategy: tryConsume(key, 1)
    Strategy-->>RateLimiter: RateLimitResult
    RateLimiter->>Repository: put(key, BucketState(remaining, now))
    RateLimiter-->>RateLimiter: retorna RateLimitResult
```

---

## 5. Configuração por Tier (REQ 4.8)

Cada tier possui um `TierConfig` com quatro limites independentes. O tier é resolvido a partir de `RateLimitContext.tier()`; se o tier não for encontrado no mapa de configurações, o tier `"free"` é usado como padrão.

```mermaid
flowchart LR
    Context["RateLimitContext.tier()"] --> Resolve{tierConfigs.get}
    Resolve -->|encontrado| Config["TierConfig\nglobalLimit, accountLimit\nuserLimit, serviceLimit"]
    Resolve -->|não encontrado| Default["TierConfig do tier 'free'\n(DEFAULT_TIER)"]
    Config --> Hierarchy[Avaliação hierárquica]
    Default --> Hierarchy
```

Exemplo de configuração típica por tier:

| Tier | globalLimit | accountLimit | userLimit | serviceLimit |
|---|---|---|---|---|
| `free` | 100 | 50 | 20 | 10 |
| `standard` | 1000 | 500 | 200 | 100 |
| `premium` | 10000 | 5000 | 2000 | 1000 |

Os valores concretos são definidos na inicialização do `RateLimiter` e podem variar por implantação.

---

## 6. Headers de Resposta (REQ 4.5)

O `RateLimitResult` retornado por `RateLimiter.evaluate` contém todos os dados necessários para popular os headers HTTP padrão de rate limiting:

| Header | Campo em `RateLimitResult` | Descrição |
|---|---|---|
| `X-RateLimit-Limit` | `limit` | Limite máximo de tokens do nível mais restritivo |
| `X-RateLimit-Remaining` | `remaining` | Tokens restantes após o consumo |
| `X-RateLimit-Reset` | `resetAt` | Epoch-millisecond estimado para reposição completa |

Quando `allowed = false`, a camada HTTP deve responder com **HTTP 429 Too Many Requests** (REQ 4.4) e incluir os três headers acima para que o cliente saiba quando poderá tentar novamente.

---

## 7. Fail-Open (REQ 4.7)

Se qualquer exceção for lançada durante `evaluateHierarchy` — por exemplo, por indisponibilidade do `RateLimitStateRepository` — o `RateLimiter` captura a exceção, registra um aviso em nível `WARNING` com a mensagem `"operating in fail-open mode"` e retorna um `RateLimitResult` permissivo.

```mermaid
flowchart LR
    Eval[evaluateHierarchy] -->|OK| Result[RateLimitResult normal]
    Eval -->|Exceção| FailOpen["failOpen(cause)\nlog WARNING"]
    FailOpen --> Permissive["RateLimitResult\nallowed=true\nlimit=MAX_VALUE\nremaining=MAX_VALUE\nresetAt=now+60s"]
```

O comportamento fail-open é uma decisão deliberada de disponibilidade: em caso de falha de infraestrutura, o sistema prefere aceitar requisições a bloquear o tráfego legítimo. Isso contrasta com o comportamento fail-closed do subsistema IAM, onde a segurança prevalece sobre a disponibilidade.

---

## 8. RateLimitStateRepository (REQ 4.6)

`RateLimitStateRepository` é a interface que abstrai o armazenamento do estado dos buckets. Ela permite que o estado seja compartilhado entre múltiplas instâncias do serviço (por exemplo, via Redis ou outro cache distribuído), garantindo que os limites sejam aplicados de forma consistente em ambientes com múltiplos nós.

```mermaid
classDiagram
    class RateLimitStateRepository {
        <<interface>>
        +get(key) Optional~BucketState~
        +put(key, state)
        +remove(key)
    }

    class BucketState {
        +double tokens
        +long lastUpdatedMs
    }

    class InMemoryRateLimitStateRepository {
        -ConcurrentHashMap~String,BucketState~ store
        +get(key) Optional~BucketState~
        +put(key, state)
        +remove(key)
    }

    RateLimitStateRepository ..> BucketState : usa
    InMemoryRateLimitStateRepository ..|> RateLimitStateRepository : implementa
```

- `get(key)` — retorna `Optional.empty()` se a chave não existir.
- `put(key, state)` — cria ou substitui o estado associado à chave.
- `remove(key)` — remove o estado; utilizado por `RateLimitStrategy.reset(key)`.

`InMemoryRateLimitStateRepository` é a implementação padrão, baseada em `ConcurrentHashMap`. Todas as operações são O(1) e thread-safe. É adequada para ambientes de nó único ou testes; para produção distribuída, deve ser substituída por uma implementação baseada em cache externo.

---

## 9. Testes

| Classe de teste | O que valida |
|---|---|
| `TokenBucketStrategyTest` | Inicialização com exatamente `C` tokens (REQ 4.9); consumo reduz tokens corretamente (REQ 4.10); reposição de `min(R×T, C−atual)` após intervalo de tempo (REQ 4.11); rejeição quando tokens insuficientes; `reset` remove o estado do bucket. |
| `LeakyBucketStrategyTest` | Aceitação quando `nível + tokens ≤ C`; rejeição quando capacidade excedida (REQ 4.2); vazamento proporcional ao tempo decorrido; `reset` remove o estado do bucket. |
| `RateLimiterTest` | Avaliação hierárquica em quatro níveis (REQ 4.3); rejeição no nível global interrompe a cadeia; rejeição no nível de conta, usuário e serviço; resolução de tier com fallback para `"free"` (REQ 4.8); fail-open quando repositório lança exceção (REQ 4.7); chaves compostas corretas por nível. |
| `InMemoryRateLimitStateRepositoryTest` | Operações get/put/remove com semântica correta; `get` retorna `Optional.empty()` para chave inexistente; thread-safety básica. |
| Testes de integração multi-nível *(opcionais — tarefa 5.3, ainda não implementados)* | Cenários end-to-end combinando tier `premium` vs `free`, múltiplos usuários na mesma conta, e comportamento de headers HTTP 429 com os três campos de `RateLimitResult`. |
