# Plano de Implementação: My Own AWS — Cloud Foundation Framework

## Visão Geral

Implementação incremental do framework de fundação cloud em Java puro (sem dependências externas). Cada tarefa constrói sobre as anteriores, começando pelas abstrações core e progredindo até a integração final no DataPlane. Todos os componentes utilizam padrões GoF conforme especificado no design.

## Tarefas

- [x] 1. Estrutura do projeto e interfaces core de identidade
  - [x] 1.1 Criar estrutura de pacotes e classes de identidade (URN, Organization, Account, User, ServicePrincipal, Principal)
    - Criar a árvore de pacotes `com.mycloud.core.identity`
    - Implementar `URN` como classe imutável com campos orgId, accountId, resourceType, resourceId, equals/hashCode
    - Implementar `Principal` (interface), `Organization`, `Account`, `User`, `ServicePrincipal`
    - Implementar `URNCodec` com métodos `parse(String)` e `format(URN)` incluindo validação de formato
    - Lançar `URNParseException` com posição e natureza da violação para URNs inválidos
    - _Requisitos: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.8, 1.10_

  - [x] 1.2 Escrever teste de propriedade para round-trip do URN
    - **Propriedade 1: Round-trip URN — para todo URN válido, `URNCodec.parse(URNCodec.format(urn))` produz objeto equivalente ao original**
    - **Valida: Requisito 1.9**

  - [x] 1.3 Escrever testes unitários para URNCodec
    - Testar parsing de URNs válidos e inválidos
    - Testar mensagens de erro descritivas com posição da violação
    - Testar unicidade de identificadores dentro do mesmo escopo
    - _Requisitos: 1.7, 1.8, 1.10, 1.11_

- [ ] 2. Motor de Políticas IAM (PDP, PEP, RBAC/ABAC)
  - [x] 2.1 Implementar modelo de políticas e PDP
    - Criar pacote `com.mycloud.core.policy` com `Effect`, `PolicyCondition`, `CompositeCondition` (Composite Pattern), `PolicyStatement`, `Policy`
    - Criar pacote `com.mycloud.security.iam` com `PolicyDecisionPoint`, `PolicyEnforcementPoint`
    - Implementar `AuthorizationRequest`, `AuthorizationDecision` como records
    - Implementar lógica deny-by-default: Deny explícito prevalece, sem Allow explícito → Deny
    - Implementar avaliação RBAC (união de permissões de múltiplos Roles)
    - Implementar avaliação ABAC com `CompositeCondition` (AND/OR recursivo)
    - PEP deve negar todas as requisições quando PDP indisponível (fail-closed)
    - Criar interface `PolicyRepository` e `InMemoryPolicyRepository` em `com.mycloud.core.repository`
    - `PolicyDecisionPoint` recebe `PolicyRepository` via construtor (sem maps diretos)
    - _Requisitos: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.8_

  - [x] 2.2 Implementar PolicyCodec (serialização/deserialização JSON)
    - Criar `PolicyCodec` com métodos `serialize(Policy)` e `deserialize(String)`
    - Lançar `PolicyParseException` com posição e natureza do erro de sintaxe para JSON inválido
    - _Requisitos: 2.9, 2.10, 2.12_

  - [x] 2.3 Escrever teste de propriedade para round-trip de Policy
    - **Propriedade 2: Round-trip Policy — para toda Policy válida, `PolicyCodec.deserialize(PolicyCodec.serialize(policy))` produz objeto equivalente ao original**
    - **Valida: Requisito 2.11**

  - [x] 2.4 Escrever testes unitários para PDP e PEP
    - Testar deny-by-default (sem políticas → Deny)
    - Testar Deny explícito prevalece sobre Allow
    - Testar RBAC com múltiplos Roles (união de permissões)
    - Testar ABAC com condições compostas (AND/OR)
    - Testar PEP fail-closed quando PDP indisponível
    - _Requisitos: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.8_

- [ ] 3. Checkpoint — Validar core de identidade e IAM
  - Garantir que todos os testes passam, perguntar ao usuário se houver dúvidas.

- [ ] 4. SSO e Autenticação (JWT, HMAC-SHA256, Blacklist, JWKS)
  - [x] 4.1 Implementar JWT e JWTCodec
    - Criar pacote `com.mycloud.security.auth`
    - Implementar `JWTHeader`, `JWTPayload`, `JWT` como classes imutáveis
    - Implementar `JWTCodec` com encode (Base64URL + HMAC-SHA256), decode e verify
    - Usar exclusivamente `javax.crypto.Mac` e `java.security` para assinatura
    - _Requisitos: 3.3, 3.11, 3.12_

  - [x] 4.2 Implementar AuthenticationService e TokenValidator
    - Implementar `AuthenticationService` com autenticação de User (userId/password) e ServicePrincipal (clientId/clientSecret)
    - Implementar `TokenBlacklist` delegando para `RevokedTokenRepository` (sem ConcurrentHashMap direto)
    - Implementar `TokenValidator` com verificação de assinatura, expiração (exp), emissor (iss) e blacklist
    - Implementar fluxo de refresh token e revogação
    - Implementar endpoint JWKS para publicação de chaves de verificação
    - Criar interfaces `UserRepository`, `ServicePrincipalRepository` em `com.mycloud.core.repository`
    - Criar interface `RevokedTokenRepository` e `InMemoryRevokedTokenRepository` em `com.mycloud.security.repository`
    - `AuthenticationService` recebe `UserRepository` e `ServicePrincipalRepository` via construtor
    - _Requisitos: 3.1, 3.2, 3.4, 3.5, 3.6, 3.7, 3.8, 3.9, 3.10, 3.14_

  - [x] 4.3 Escrever teste de propriedade para round-trip de JWT
    - **Propriedade 3: Round-trip JWT — para todo JWT válido, `JWTCodec.decode(JWTCodec.encode(jwt, secret))` produz objeto equivalente ao original**
    - **Valida: Requisito 3.13**

  - [x] 4.4 Escrever testes unitários para AuthenticationService e TokenValidator
    - Testar autenticação de User com credenciais válidas e inválidas
    - Testar autenticação de ServicePrincipal via Client Credentials
    - Testar rejeição de token expirado
    - Testar rejeição de token com assinatura inválida
    - Testar refresh token válido e expirado/revogado
    - Testar blacklist de tokens revogados
    - _Requisitos: 3.1, 3.2, 3.4, 3.5, 3.6, 3.7, 3.8, 3.9, 3.10_

- [ ] 5. Rate Limiting Multi-nível (TokenBucket, LeakyBucket, Strategy)
  - [x] 5.1 Implementar estratégias de Rate Limiting
    - Criar pacote `com.mycloud.ratelimit`
    - Implementar interface `RateLimitStrategy` (Strategy Pattern)
    - Implementar `TokenBucketStrategy` com capacidade C, taxa de reposição R, operações atômicas via `ConcurrentHashMap`
    - Implementar `LeakyBucketStrategy` com taxa constante configurável
    - Implementar `RateLimitResult` record com campos allowed, limit, remaining, resetAt
    - _Requisitos: 4.1, 4.2, 4.9, 4.10, 4.11, 14.3_

  - [x] 5.2 Implementar RateLimiter multi-nível
    - Implementar `RateLimiter` com avaliação hierárquica: global → per-account → per-user → per-service
    - Implementar `RateLimitContext` e `TierConfig` records
    - Suportar configuração diferenciada por tier de Account (free, standard, premium)
    - Incluir headers de resposta (X-RateLimit-Limit, X-RateLimit-Remaining, X-RateLimit-Reset)
    - Implementar modo fail-open quando cache distribuído indisponível
    - Criar interface `RateLimitStateRepository` e `InMemoryRateLimitStateRepository` em `com.mycloud.ratelimit.repository`
    - `RateLimiter` recebe `RateLimitStateRepository` via construtor (sem maps diretos de estado de bucket)
    - _Requisitos: 4.3, 4.4, 4.5, 4.6, 4.7, 4.8_

  - [x] 5.3 Escrever testes unitários para TokenBucket e LeakyBucket
    - Testar TokenBucket: inicialização com C tokens, consumo de N tokens resulta em (C-N), reposição limitada à capacidade
    - Testar LeakyBucket: taxa constante de processamento
    - Testar avaliação multi-nível (limite mais restritivo prevalece)
    - Testar modo fail-open
    - _Requisitos: 4.1, 4.2, 4.3, 4.7, 4.9, 4.10, 4.11_

- [ ] 6. Checkpoint — Validar autenticação e rate limiting
  - Garantir que todos os testes passam, perguntar ao usuário se houver dúvidas.

- [ ] 7. Service Discovery e Auto-Registro (Observer Pattern)
  - [x] 7.1 Implementar ServiceRegistry e modelo de instâncias
    - Criar pacote `com.mycloud.discovery`
    - Implementar `ServiceInstance` record, `HealthStatus` enum, `TopologyEvent` record
    - Implementar `TopologyObserver` interface (Observer Pattern)
    - Implementar `ServiceRegistry` (Singleton) com registro, deregistro, heartbeat
    - Implementar notificação de observadores em mudanças de topologia (REGISTERED, DEREGISTERED, HEALTH_CHANGED)
    - Implementar consulta por nome de serviço, tags e status de saúde
    - Suportar descoberta client-side e server-side
    - Criar interface `ServiceInstanceRepository` e `InMemoryServiceInstanceRepository` em `com.mycloud.discovery.repository`
    - `ServiceRegistry` recebe `ServiceInstanceRepository` via construtor (sem ConcurrentHashMap direto)
    - _Requisitos: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.8, 5.11, 14.5_

  - [x] 7.2 Implementar HealthChecker
    - Implementar `HealthChecker` (Runnable) com probes ativos (HTTP GET /healthz)
    - Configurar intervalo de probing e threshold de falhas consecutivas
    - Notificar ServiceRegistry para remover instância após N falhas consecutivas
    - _Requisitos: 5.9, 5.10_

  - [x] 7.3 Escrever testes unitários para ServiceRegistry e HealthChecker
    - Testar registro e deregistro de instâncias
    - Testar heartbeat e timeout de expiração
    - Testar notificação de observadores em eventos de topologia
    - Testar remoção de instância após falhas consecutivas de health check
    - _Requisitos: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.9, 5.10, 5.11_

- [ ] 8. Distributed Lock (Leases, Fencing Tokens)
  - [x] 8.1 Implementar LockManager com Leases e Fencing Tokens
    - Criar pacote `com.mycloud.lock`
    - Implementar `FencingToken` (Comparable, monotonicamente crescente via `AtomicLong`)
    - Implementar `Lease` com lockKey, holderId, fencingToken, expiresAt
    - Implementar `LockResult` record
    - Implementar `LockManager` com acquire, renew, release, validateFencingToken
    - Garantir que FencingToken é incrementado ao conceder lock após expiração de lease anterior
    - Suportar granularidade de lock por chave individual
    - Criar interface `LockRepository` e `InMemoryLockRepository` em `com.mycloud.lock.repository`
    - `LockManager` recebe `LockRepository` via construtor (sem ConcurrentHashMap direto de locks)
    - _Requisitos: 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.7, 6.8_

  - [x] 8.2 Escrever testes unitários para LockManager
    - Testar aquisição de lock em chave livre
    - Testar rejeição de lock em chave já bloqueada
    - Testar renovação de lease pelo detentor
    - Testar liberação automática após expiração de lease
    - Testar monotonia de FencingTokens
    - Testar rejeição de operação com FencingToken obsoleto
    - _Requisitos: 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.7, 6.8_

- [ ] 9. Checkpoint — Validar discovery, locks e rate limiting
  - Garantir que todos os testes passam, perguntar ao usuário se houver dúvidas.

- [ ] 10. Load Balancer (Strategy Pattern + Circuit Breaker)
  - [x] 10.1 Implementar estratégias de balanceamento
    - Criar pacote `com.mycloud.balancer`
    - Implementar interface `BalancingStrategy` (Strategy Pattern)
    - Implementar `RoundRobinStrategy` com `AtomicInteger` para distribuição sequencial
    - Implementar `WeightedRoundRobinStrategy` com pesos configuráveis por instância
    - Implementar `LeastConnectionsStrategy` com contadores atômicos de conexões
    - Implementar `ConsistentHashingStrategy` com `TreeMap` (hash ring) e nós virtuais
    - _Requisitos: 7.1, 7.2, 7.3, 7.4, 14.2_

  - [x] 10.2 Implementar CircuitBreaker (State Pattern)
    - Implementar `CircuitState` enum (CLOSED, OPEN, HALF_OPEN)
    - Implementar `CircuitBreaker` com transições de estado: CLOSED→OPEN (threshold de falhas), OPEN→HALF_OPEN (timeout), HALF_OPEN→CLOSED (sucesso) ou HALF_OPEN→OPEN (falha)
    - _Requisitos: 7.7, 7.8, 7.9, 7.10, 7.11, 14.4_

  - [x] 10.3 Implementar LoadBalancer integrando Strategy e CircuitBreaker
    - Implementar `LoadBalancer` que consulta ServiceRegistry para instâncias saudáveis
    - Integrar CircuitBreaker por instância de destino
    - Retornar HTTP 503 quando nenhuma instância saudável disponível
    - _Requisitos: 7.5, 7.6_

  - [x] 10.4 Escrever testes unitários para LoadBalancer e CircuitBreaker
    - Testar distribuição Round Robin sequencial
    - Testar distribuição proporcional Weighted Round Robin
    - Testar seleção por menor número de conexões
    - Testar Consistent Hashing (mesma chave → mesma instância)
    - Testar transições de estado do CircuitBreaker
    - Testar retorno 503 sem instâncias saudáveis
    - _Requisitos: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, 7.8, 7.9, 7.10, 7.11_

- [ ] 11. API Gateway (Chain of Responsibility)
  - [x] 11.1 Implementar FilterChain e filtros do pipeline
    - Criar pacote `com.mycloud.gateway.core` com `GatewayFilter` (interface), `FilterChain`, `GatewayRequest`, `GatewayResponse`, `GatewayException`
    - Criar pacote `com.mycloud.gateway.filters`
    - Implementar `AuthenticationFilter` — valida JWT via TokenValidator, rejeita com 401 se inválido
    - Implementar `AuthorizationFilter` — consulta PEP/PDP, rejeita com 403 se Deny
    - Implementar `RateLimitFilter` — consulta RateLimiter, rejeita com 429 se excedido
    - Implementar `RoutingFilter` — resolve rota e encaminha via LoadBalancer
    - _Requisitos: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7, 8.8, 14.6_

  - [x] 11.2 Implementar APIGateway e RouteTable
    - Criar pacote `com.mycloud.gateway.routing`
    - Implementar `RouteConfig` record, `RouteTable` com resolução por path + método HTTP
    - Implementar `APIGateway` que monta o FilterChain e processa requisições
    - Suportar versionamento de API via prefixo de path (/v1/, /v2/)
    - _Requisitos: 8.2, 8.9_

  - [x] 11.3 Implementar RouteConfigCodec (serialização/deserialização JSON)
    - Implementar `RouteConfigCodec` com serialize e deserialize
    - Lançar `RouteConfigParseException` com indicação da rota e campo com problema
    - _Requisitos: 8.10, 8.11, 8.13_

  - [x] 11.4 Escrever teste de propriedade para round-trip de RouteConfig
    - **Propriedade 4: Round-trip RouteConfig — para toda tabela de rotas válida, `RouteConfigCodec.deserialize(RouteConfigCodec.serialize(routes))` produz tabela equivalente ao original**
    - **Valida: Requisito 8.12**

  - [x] 11.5 Escrever testes unitários para APIGateway e FilterChain
    - Testar pipeline completo: autenticação → autorização → rate limiting → roteamento
    - Testar rejeição em cada etapa (401, 403, 429)
    - Testar resolução de rotas por path e método
    - Testar versionamento de API
    - _Requisitos: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7, 8.8, 8.9_

- [ ] 12. Checkpoint — Validar load balancer e API gateway
  - Garantir que todos os testes passam, perguntar ao usuário se houver dúvidas.

- [ ] 13. State Machine — Ciclo de Vida de Recursos (State Pattern)
  - [x] 13.1 Implementar ResourceStateMachine e StateHandlers
    - Criar pacote `com.mycloud.core.resource`
    - Implementar `ResourceState` enum (PROVISIONING, ACTIVE, DELETING, FAILED)
    - Implementar `ResourceStateHandler` interface com allowedTransitions(), onEnter(), onExit()
    - Implementar handlers concretos: `ProvisioningStateHandler`, `ActiveStateHandler`, `DeletingStateHandler`, `FailedStateHandler` (State Pattern)
    - Implementar `ResourceStateMachine` com transições controladas, histórico ordenado e notificação de observadores
    - Implementar `StateTransitionEvent` record e `StateTransitionObserver` interface (Observer Pattern)
    - Implementar `CloudResource` classe base abstrata com URN, estado e referências imutáveis a Organization/Account
    - Inicializar todo CloudResource no estado PROVISIONING
    - Criar interface `ResourceStateRepository` e `InMemoryResourceStateRepository` em `com.mycloud.core.repository`
    - `ResourceStateMachine` recebe `ResourceStateRepository` via construtor para persistir histórico de transições
    - _Requisitos: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.8, 14.4, 14.5_

  - [x] 13.2 Escrever teste de propriedade para determinismo da StateMachine
    - **Propriedade 5: Determinismo — para toda sequência de transições válidas, o estado final é determinístico e consistente com a última transição aplicada**
    - **Valida: Requisito 9.7**

  - [x] 13.3 Escrever testes unitários para ResourceStateMachine
    - Testar transições válidas: PROVISIONING→ACTIVE, PROVISIONING→FAILED, ACTIVE→DELETING, ACTIVE→FAILED, DELETING→FAILED
    - Testar rejeição de transições inválidas (ex: FAILED→ACTIVE)
    - Testar emissão de eventos de transição
    - Testar histórico ordenado de transições
    - Testar notificação de observadores
    - _Requisitos: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.8_

- [ ] 14. Vector Clocks e Consistência Causal
  - [x] 14.1 Implementar VectorClock, CausalOrder e ConflictDetector
    - Criar pacote `com.mycloud.distributed.clock`
    - Implementar `VectorClock` com mapa nodeId→counter, métodos increment(nodeId), merge(other), compareTo(other)
    - Implementar `CausalOrder` enum (HAPPENED_BEFORE, HAPPENED_AFTER, CONCURRENT)
    - Implementar `ConflictDetector` que sinaliza conflito quando dois VectorClocks são CONCURRENT
    - Implementar regra de merge: max(local, recebido) para cada entrada + incremento do nó local
    - _Requisitos: 10.1, 10.2, 10.3, 10.4, 10.5, 10.6_

  - [x] 14.2 Implementar VectorClockCodec (serialização/deserialização JSON)
    - Implementar `VectorClockCodec` com serialize e deserialize
    - Lançar `VectorClockParseException` para JSON inválido
    - _Requisitos: 10.7, 10.8_

  - [x] 14.3 Escrever teste de propriedade para round-trip de VectorClock
    - **Propriedade 6: Round-trip VectorClock — para todo VectorClock válido, `VectorClockCodec.deserialize(VectorClockCodec.serialize(vc))` produz objeto equivalente ao original**
    - **Valida: Requisito 10.9**

  - [x] 14.4 Escrever teste de propriedade para transitividade de happened-before
    - **Propriedade 7: Transitividade — para todos VectorClocks (a, b, c), se a happened-before b e b happened-before c, então a happened-before c**
    - **Valida: Requisito 10.10**

  - [x] 14.5 Escrever teste de propriedade para idempotência do merge
    - **Propriedade 8: Idempotência — para todo VectorClock a, `a.merge(a)` produz VectorClock equivalente a a**
    - **Valida: Requisito 10.11**

  - [x] 14.6 Escrever testes unitários para VectorClock e ConflictDetector
    - Testar incremento local
    - Testar merge de clocks de nós diferentes
    - Testar detecção de happened-before, happened-after e concurrent
    - Testar detecção de conflito
    - _Requisitos: 10.1, 10.2, 10.3, 10.4, 10.5, 10.6_

- [ ] 15. Replicação e Consenso (Strategy Pattern)
  - [x] 15.1 Implementar ReplicationManager com estratégias Quorum e PrimaryBackup
    - Criar pacote `com.mycloud.distributed.replication`
    - Implementar interface `ReplicationStrategy` (Strategy Pattern)
    - Implementar `QuorumStrategy` — escrita confirmada quando ⌊N/2⌋+1 réplicas confirmam, timeout configurável
    - Implementar `PrimaryBackupStrategy` — primário processa escritas, replica assincronamente para backups
    - Implementar `ReplicationManager` com setStrategy() para troca de estratégia em tempo de configuração
    - Implementar `ReplicaNode` record e `WriteResult` record
    - Implementar eleição de novo primário quando primário falha (PrimaryBackup)
    - _Requisitos: 11.1, 11.2, 11.3, 11.4, 11.5, 11.6, 14.1_

  - [x] 15.2 Escrever teste de propriedade para consistência de leitura após escrita com Quorum
    - **Propriedade 9: Consistência Quorum — para toda escrita confirmada com quorum, uma leitura subsequente com quorum retorna o valor escrito ou mais recente**
    - **Valida: Requisito 11.7**

  - [x] 15.3 Escrever testes unitários para ReplicationManager
    - Testar escrita com quorum atingido (sucesso)
    - Testar escrita com quorum não atingido dentro do timeout (falha)
    - Testar replicação assíncrona PrimaryBackup
    - Testar eleição de novo primário
    - Testar troca de estratégia via setStrategy()
    - _Requisitos: 11.1, 11.2, 11.3, 11.4, 11.5, 11.6_

- [ ] 16. Checkpoint — Validar state machine, vector clocks e replicação
  - Garantir que todos os testes passam, perguntar ao usuário se houver dúvidas.

- [x] 17. Observabilidade (Four Golden Signals, SLO, ErrorBudget)
  - [x] 17.1 Implementar MetricsCollector e TimeSeries
    - Criar pacote `com.mycloud.observability`
    - Implementar `MetricPoint` record, `TimeSeries` com `ConcurrentLinkedDeque`, retenção configurável
    - Implementar métodos percentile(p, windowMs) e rate(windowMs) em TimeSeries
    - Implementar `GoldenSignals` com quatro TimeSeries (latência, tráfego, erros, saturação)
    - Implementar `MetricsCollector` com recordLatency, recordRequest, recordError, recordSaturation
    - Implementar exposeMetrics() em formato texto chave-valor para endpoint /metrics
    - Resolução mínima de 1 segundo
    - Criar interface `MetricsRepository` e `InMemoryMetricsRepository` em `com.mycloud.observability.repository`
    - `MetricsCollector` recebe `MetricsRepository` via construtor para persistir séries temporais
    - _Requisitos: 12.1, 12.2, 12.3, 12.4, 12.5, 12.9_

  - [x] 17.2 Implementar SLOEvaluator e ErrorBudget
    - Implementar `SLOConfig` record, `Alert` record, `AlertObserver` interface (Observer Pattern)
    - Implementar `SLOEvaluator` com evaluateSLO() e getErrorBudgetRemaining()
    - Emitir alerta via AlertObserver quando ErrorBudget atinge zero
    - _Requisitos: 12.6, 12.7, 12.8, 14.5_

  - [ ]* 17.3 Escrever testes unitários para MetricsCollector e SLOEvaluator
    - Testar coleta dos Four Golden Signals
    - Testar cálculo de percentil e taxa
    - Testar avaliação de SLO e cálculo de ErrorBudget
    - Testar emissão de alerta quando budget esgotado
    - _Requisitos: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6, 12.7, 12.8_

- [x] 18. Segurança Inter-serviço (mTLS, JWT curta duração, CertificateManager)
  - [x] 18.1 Implementar InterServiceAuthenticator e CertificateManager
    - Criar pacote `com.mycloud.security.interservice`
    - Implementar `AuthMode` enum (MTLS, JWT_SHORT_LIVED)
    - Implementar `CertificateManager` usando `java.security.KeyStore`, `java.security.KeyPairGenerator`, `java.security.cert.X509Certificate`
    - Implementar geração de KeyPair, geração de certificado X509, detecção de proximidade de expiração, rotação automática
    - Implementar `InterServiceAuthenticator` com attachCredentials() e verifyCredentials()
    - Suportar autenticação mútua via mTLS e JWT de curta duração (TTL padrão 5 min)
    - _Requisitos: 13.1, 13.2, 13.3, 13.4, 13.5, 13.6, 13.7_

  - [ ]* 18.2 Escrever testes unitários para InterServiceAuthenticator e CertificateManager
    - Testar autenticação mTLS (certificados válidos e inválidos)
    - Testar autenticação via JWT de curta duração
    - Testar rejeição de credenciais ausentes ou inválidas
    - Testar rotação automática de certificado próximo da expiração
    - _Requisitos: 13.1, 13.2, 13.3, 13.4, 13.5, 13.6, 13.7_

- [ ] 19. Checkpoint — Validar observabilidade e segurança inter-serviço
  - Garantir que todos os testes passam, perguntar ao usuário se houver dúvidas.

- [x] 20. BaseCloudService (Template Method) e DataPlane (Singleton)
  - [x] 20.1 Implementar BaseCloudService com Template Method
    - Criar pacote `com.mycloud.service`
    - Implementar `BaseCloudService` abstrata com Template Method: start() → onInitialize() → register → onStart() → heartbeat + métricas
    - Implementar stop() → parar heartbeat → onStop() → deregister
    - Implementar onHealthCheck() padrão (retorna HEALTHY), sobrescrevível por subclasses
    - Implementar endpoint /healthz delegando para onHealthCheck()
    - Integrar automaticamente MetricsCollector (Four Golden Signals sem configuração adicional)
    - Integrar InterServiceAuthenticator para autenticação automática
    - Transicionar para FAILED se onInitialize() lançar exceção
    - Usar `ScheduledExecutorService` para heartbeat periódico
    - _Requisitos: 15.1, 15.2, 15.3, 15.4, 15.5, 15.6, 15.7, 12.10, 14.9_

  - [x] 20.2 Implementar CloudResourceFactory (Abstract Factory) e DataPlane (Singleton)
    - Implementar `CloudResourceFactory` interface (Abstract Factory Pattern)
    - Implementar `DataPlane` como Singleton (double-checked locking) agregando todos os componentes centralizados
    - Garantir instância única de ServiceRegistry, LockManager, MetricsCollector, AuthenticationService, PDP, RateLimiter, LoadBalancer, APIGateway
    - _Requisitos: 14.7, 14.8_

  - [ ]* 20.3 Escrever testes unitários para BaseCloudService e DataPlane
    - Testar ciclo de vida completo: start → register → heartbeat → stop → deregister
    - Testar transição para FAILED quando onInitialize() lança exceção
    - Testar health check padrão e customizado
    - Testar coleta automática de métricas
    - Testar Singleton do DataPlane (mesma instância em múltiplas chamadas)
    - _Requisitos: 15.1, 15.2, 15.3, 15.4, 15.5, 15.6, 15.7, 14.8_

- [x] 21. Integração final — Wiring de todos os componentes no DataPlane
  - [x] 21.1 Conectar todos os componentes no DataPlane e APIGateway
    - Instanciar e conectar: AuthenticationService → TokenValidator → AuthFilter
    - Conectar: PDP → PEP → AuthzFilter
    - Conectar: RateLimiter → RateLimitFilter
    - Conectar: ServiceRegistry → LoadBalancer → RoutingFilter
    - Montar FilterChain na ordem: AuthFilter → AuthzFilter → RateLimitFilter → RoutingFilter
    - Conectar MetricsCollector a todos os serviços via BaseCloudService
    - Conectar SLOEvaluator ao MetricsCollector
    - Conectar InterServiceAuthenticator ao BaseCloudService
    - Garantir que DataPlane.getInstance() retorna instância completamente inicializada
    - _Requisitos: 8.1, 8.8, 12.10, 14.6, 14.8, 14.9, NF-1, NF-3, NF-4, NF-5_

  - [ ]* 21.2 Escrever testes de integração para o fluxo completo do DataPlane
    - Testar fluxo completo: requisição → autenticação → autorização → rate limiting → roteamento → serviço
    - Testar rejeição em cada etapa do pipeline (401, 403, 429, 503)
    - Testar que novos serviços estendem BaseCloudService sem modificar o core (Open-Closed Principle)
    - Testar operação stateless do DataPlane
    - _Requisitos: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7, 8.8, NF-1, NF-3, NF-5_

- [ ] 22. Checkpoint final — Validação completa do framework
  - Garantir que todos os testes passam, perguntar ao usuário se houver dúvidas.

## Notas

- Tarefas marcadas com `*` são opcionais e podem ser puladas para um MVP mais rápido
- Cada tarefa referencia requisitos específicos para rastreabilidade
- Checkpoints garantem validação incremental a cada grupo de componentes
- Testes de propriedade validam propriedades universais de corretude (round-trip, transitividade, idempotência, determinismo)
- Testes unitários validam exemplos específicos e casos de borda
- Implementação usa exclusivamente Java puro: `java.util`, `java.security`, `javax.crypto`, `java.net`, `java.io`, `java.util.concurrent`
- Padrões GoF aplicados: Strategy (LB, RL, Replication), Observer (Registry, SM, SLO), Chain of Responsibility (Gateway), Template Method (BaseCloudService), State (SM, CircuitBreaker), Singleton (DataPlane), Abstract Factory (CloudResourceFactory), Composite (PolicyEvaluator)
