# Documento de Design — My Own AWS: Cloud Foundation Framework

## Visão Geral

Este documento descreve o design técnico do **My Own AWS**, um framework de fundação de infraestrutura cloud distribuída implementado em Java puro (sem dependências externas). O sistema fornece um Data Plane centralizado que integra SSO, IAM, Rate Limiting, Service Discovery, Distributed Lock, Load Balancer, API Gateway e Observabilidade.

A arquitetura é orientada por padrões GoF (Gang of Four) e projetada para extensibilidade via `BaseCloudService` com Template Method. Todos os serviços se auto-registram no ServiceDiscovery e operam sob princípios Zero Trust.

### Princípios de Design

- **Pure Java**: Nenhuma dependência externa. Apenas `java.util`, `java.security`, `javax.crypto`, `java.net`, `java.io`, `java.util.concurrent`.
- **GoF Patterns**: Strategy, Observer, Chain of Responsibility, Template Method, State, Singleton, Abstract Factory, Composite.
- **Deny-by-Default**: Toda requisição é negada até que uma política explícita conceda acesso.
- **Fail-Closed (IAM) / Fail-Open (Rate Limiting)**: Comportamento de falha diferenciado por componente.
- **Stateless Data Plane**: Estado distribuído em stores compartilhados, permitindo escalabilidade horizontal.
- **Zero Trust**: Toda comunicação inter-serviço autenticada via mTLS ou JWT de curta duração.

---

## Arquitetura

### Diagrama de Arquitetura de Alto Nível

```mermaid
graph TB
    subgraph "Clientes Externos"
        CLI[CLI / SDK]
        WEB[Web Console]
    end

    subgraph "Data Plane (Singleton)"
        GW[API Gateway<br/>Chain of Responsibility]
        
        subgraph "Pipeline de Filtros"
            F1[AuthFilter<br/>JWT Validation]
            F2[AuthzFilter<br/>PEP → PDP]
            F3[RateLimitFilter<br/>Token/Leaky Bucket]
            F4[RoutingFilter<br/>Service Resolution]
        end
        
        IAM[IAM Policy Engine<br/>PDP + RBAC/ABAC]
        AUTH[Authentication Service<br/>SSO + JWT + JWKS]
        RL[Rate Limiter<br/>Strategy: TokenBucket/LeakyBucket]
        SD[Service Registry<br/>Observer Pattern]
        LB[Load Balancer<br/>Strategy: RR/WRR/LC/CH]
        DL[Lock Manager<br/>Leases + Fencing Tokens]
        MET[Metrics Collector<br/>Four Golden Signals]
        SLO[SLO Evaluator<br/>Error Budget]
    end

    subgraph "Serviços (estendem BaseCloudService)"
        S1[Serviço A]
        S2[Serviço B]
        S3[Serviço N...]
    end

    subgraph "Infraestrutura Distribuída"
        VC[Vector Clocks<br/>Causal Consistency]
        REP[Replication Manager<br/>Strategy: Quorum/PrimaryBackup]
        SM[State Machine<br/>State Pattern]
        ISA[Inter-Service Auth<br/>mTLS + JWT]
    end

    CLI --> GW
    WEB --> GW
    GW --> F1 --> F2 --> F3 --> F4
    F1 -.-> AUTH
    F2 -.-> IAM
    F3 -.-> RL
    F4 -.-> LB
    LB -.-> SD
    LB --> S1
    LB --> S2
    LB --> S3
    S1 -.-> ISA
    S2 -.-> ISA
    S1 -.-> DL
    S1 -.-> MET
    S1 -.-> VC
    S1 -.-> REP
    S1 -.-> SM
    MET -.-> SLO
```

### Diagrama de Pacotes

```mermaid
graph TB
    subgraph "com.mycloud"
        subgraph "core"
            CORE_ID[identity<br/>URN, Organization, Account,<br/>User, ServicePrincipal]
            CORE_RES[resource<br/>CloudResource, StateMachine,<br/>ResourceState]
            CORE_POL[policy<br/>Policy, PolicyStatement,<br/>Condition, Effect]
            CORE_REPO[repository<br/>UserRepository, PolicyRepository,<br/>AccountRepository, InMemory*]
        end
        
        subgraph "security"
            SEC_AUTH[auth<br/>AuthenticationService,<br/>TokenValidator, JWTCodec]
            SEC_IAM[iam<br/>PDP, PEP, RoleManager,<br/>PolicyEvaluator]
            SEC_REPO[repository<br/>RevokedTokenRepository,<br/>InMemoryRevokedTokenRepository]
            SEC_INTER[interservice<br/>InterServiceAuthenticator,<br/>CertificateManager]
        end
        
        subgraph "gateway"
            GW_CORE[core<br/>APIGateway, FilterChain]
            GW_FILT[filters<br/>AuthFilter, AuthzFilter,<br/>RateLimitFilter, RoutingFilter]
            GW_ROUTE[routing<br/>RouteConfig, RouteTable,<br/>RouteConfigCodec]
        end
        
        subgraph "discovery"
            DISC[ServiceRegistry, ServiceInstance,<br/>HealthChecker, TopologyEvent]
        end
        
        subgraph "balancer"
            BAL[LoadBalancer, CircuitBreaker,<br/>RoundRobin, WeightedRoundRobin,<br/>LeastConnections, ConsistentHashing]
        end
        
        subgraph "ratelimit"
            RATE[RateLimiter, TokenBucket,<br/>LeakyBucket, RateLimitConfig,<br/>TierConfig]
        end
        
        subgraph "lock"
            LOCK[LockManager, Lease,<br/>FencingToken, LockEntry]
        end
        
        subgraph "distributed"
            DIST_VC[clock<br/>VectorClock, CausalOrder,<br/>ConflictDetector]
            DIST_REP[replication<br/>ReplicationManager,<br/>QuorumStrategy, PrimaryBackupStrategy]
        end
        
        subgraph "observability"
            OBS[MetricsCollector, SLOEvaluator,<br/>ErrorBudget, TimeSeries,<br/>GoldenSignals]
        end
        
        subgraph "service"
            SVC[BaseCloudService,<br/>CloudResourceFactory,<br/>DataPlane]
        end
    end
```


### Estrutura de Pacotes Java

```
com.mycloud/
├── core/
│   ├── identity/          # URN, Organization, Account, User, ServicePrincipal, Principal
│   ├── resource/          # CloudResource, ResourceState, StateMachine, ResourceLifecycleEvent
│   ├── policy/            # Policy, PolicyStatement, Condition, Effect, PolicyEvaluator (Composite)
│   └── repository/        # UserRepository, ServicePrincipalRepository, OrganizationRepository,
│                          # AccountRepository, PolicyRepository + implementações InMemory*
├── security/
│   ├── auth/              # AuthenticationService, TokenValidator, JWTCodec, JWKSProvider, TokenBlacklist
│   ├── iam/               # PDP, PEP, RoleManager, ABACEvaluator, RBACEvaluator
│   ├── repository/        # RevokedTokenRepository + InMemoryRevokedTokenRepository
│   └── interservice/      # InterServiceAuthenticator, CertificateManager, mTLS
├── gateway/
│   ├── core/              # APIGateway, GatewayFilter (interface), FilterChain
│   ├── filters/           # AuthFilter, AuthzFilter, RateLimitFilter, RoutingFilter
│   └── routing/           # RouteConfig, RouteTable, RouteConfigCodec, VersionedRoute
├── discovery/             # ServiceRegistry, ServiceInstance, HealthChecker, TopologyEvent, TopologyObserver
├── balancer/              # LoadBalancer, BalancingStrategy, RoundRobin, WeightedRoundRobin,
│                          # LeastConnections, ConsistentHashing, CircuitBreaker, CircuitState
├── ratelimit/             # RateLimiter, RateLimitStrategy, TokenBucket, LeakyBucket,
│                          # RateLimitConfig, TierConfig, RateLimitResult
├── lock/                  # LockManager, Lease, FencingToken, LockEntry, LockResult
├── distributed/
│   ├── clock/             # VectorClock, CausalOrder, ConflictDetector, VectorClockCodec
│   └── replication/       # ReplicationManager, ReplicationStrategy, QuorumStrategy,
│                          # PrimaryBackupStrategy, ReplicaNode, WriteResult
├── observability/         # MetricsCollector, SLOEvaluator, ErrorBudget, TimeSeries,
│                          # GoldenSignals, MetricPoint, AlertObserver
└── service/               # BaseCloudService, CloudResourceFactory, DataPlane
```

---

## Componentes e Interfaces

### 1. Core — Identidade e Recursos

```java
// === Identidade ===

public final class URN {
    private final String orgId;
    private final String accountId;
    private final String resourceType;
    private final String resourceId;
    // Imutável, equals/hashCode baseado em todos os campos
}

public final class URNCodec {
    public static URN parse(String urnString) throws URNParseException { }
    public static String format(URN urn) { }
}

public interface Principal {
    String getId();
    String getAccountId();
    String getOrgId();
    Set<String> getRoles();
}

public class Organization {
    private final String id;
    private final String name;
    private final Map<String, Account> accounts;
}

public class Account {
    private final String id;
    private final String orgId;
    private final String tier; // "free", "standard", "premium"
    private final Map<String, Principal> principals;
}

public class User implements Principal {
    private final String id;
    private final String accountId;
    private final String orgId;
    private final Set<String> roles;
    private final Map<String, String> attributes; // Para ABAC
}

public class ServicePrincipal implements Principal {
    private final String id;
    private final String accountId;
    private final String orgId;
    private final String clientId;
    private final String clientSecretHash;
    private final Set<String> roles;
}
```

### 2. IAM — Policy Engine

```java
// === Políticas (Composite Pattern) ===

public enum Effect { ALLOW, DENY }

public interface PolicyCondition {
    boolean evaluate(AuthorizationContext context);
}

// Composite: AND/OR de condições
public class CompositeCondition implements PolicyCondition {
    public enum Operator { AND, OR }
    private final Operator operator;
    private final List<PolicyCondition> conditions;
    
    @Override
    public boolean evaluate(AuthorizationContext context) {
        return switch (operator) {
            case AND -> conditions.stream().allMatch(c -> c.evaluate(context));
            case OR  -> conditions.stream().anyMatch(c -> c.evaluate(context));
        };
    }
}

public class PolicyStatement {
    private final Effect effect;
    private final Set<String> actions;      // ex: "s3:GetObject", "ec2:StartInstance"
    private final Set<String> resources;    // URN patterns com wildcards
    private final PolicyCondition condition; // Nullable, para ABAC
}

public class Policy {
    private final String id;
    private final String name;
    private final List<PolicyStatement> statements;
}

// === PDP (Policy Decision Point) ===

public class PolicyDecisionPoint {
    private final PolicyRepository policyRepository; // delegado ao repositório

    public PolicyDecisionPoint(PolicyRepository policyRepository) { }

    public AuthorizationDecision evaluate(AuthorizationRequest request) {
        // 1. Coletar todas as políticas aplicáveis (principal + roles) via repositório
        // 2. Se qualquer Deny explícito → DENY
        // 3. Se qualquer Allow explícito (com condições satisfeitas) → ALLOW
        // 4. Default → DENY
    }
}

public record AuthorizationRequest(Principal principal, String action, URN resource, 
                                    Map<String, String> context) {}
public record AuthorizationDecision(Effect effect, String reason) {}

// === PEP (Policy Enforcement Point) ===

public class PolicyEnforcementPoint {
    private final PolicyDecisionPoint pdp;
    
    public void enforce(AuthorizationRequest request) throws AccessDeniedException {
        AuthorizationDecision decision = pdp.evaluate(request);
        if (decision.effect() == Effect.DENY) {
            throw new AccessDeniedException(decision.reason());
        }
    }
}

// === Serialização de Políticas ===

public final class PolicyCodec {
    public static String serialize(Policy policy) { }
    public static Policy deserialize(String json) throws PolicyParseException { }
}
```

### 3. SSO e Autenticação

```java
// === JWT ===

public class JWTHeader {
    private final String alg;  // "HS256"
    private final String typ;  // "JWT"
}

public class JWTPayload {
    private final String sub;       // Principal ID
    private final String iss;       // "mycloud"
    private final String orgId;
    private final String accountId;
    private final Set<String> roles;
    private final long iat;         // Issued at (epoch seconds)
    private final long exp;         // Expiration (epoch seconds)
    private final String jti;       // JWT ID (para blacklist)
}

public class JWT {
    private final JWTHeader header;
    private final JWTPayload payload;
    private final byte[] signature;
}

public final class JWTCodec {
    public static String encode(JWT jwt, byte[] secret) { }
    public static JWT decode(String token) throws JWTParseException { }
    public static boolean verify(String token, byte[] secret) { }
}

// === Authentication Service ===

public class AuthenticationService {
    private final byte[] signingKey;
    private final TokenBlacklist blacklist;
    private final long accessTokenTTL;            // Padrão: 15 min
    private final long refreshTokenTTL;           // Padrão: 24h
    private final UserRepository userRepository;
    private final ServicePrincipalRepository servicePrincipalRepository;
    
    public AuthResult authenticateUser(String userId, String password) { }
    public AuthResult authenticateServicePrincipal(String clientId, String clientSecret) { }
    public AuthResult refreshToken(String refreshToken) { }
    public void revokeToken(String jti) { }
    public Map<String, Object> getJWKS() { }
}

public class TokenValidator {
    private final byte[] verificationKey;
    private final TokenBlacklist blacklist;
    
    public JWTPayload validate(String token) throws TokenValidationException { }
}

public record AuthResult(String accessToken, String refreshToken, long expiresIn) {}
```

### 4. Rate Limiting

```java
// === Strategy Pattern ===

public interface RateLimitStrategy {
    RateLimitResult tryConsume(String key, int tokens);
    void reset(String key);
}

public class TokenBucketStrategy implements RateLimitStrategy {
    private final int capacity;
    private final double refillRate; // tokens por segundo
    private final ConcurrentHashMap<String, TokenBucketState> buckets;
    
    @Override
    public RateLimitResult tryConsume(String key, int tokens) { }
}

public class LeakyBucketStrategy implements RateLimitStrategy {
    private final int capacity;
    private final double leakRate; // requisições por segundo
    private final ConcurrentHashMap<String, LeakyBucketState> buckets;
    
    @Override
    public RateLimitResult tryConsume(String key, int tokens) { }
}

public record RateLimitResult(boolean allowed, int limit, int remaining, long resetAt) {}

// === Rate Limiter Multi-nível ===

public class RateLimiter {
    private final RateLimitStrategy strategy;
    private final Map<String, TierConfig> tierConfigs; // free, standard, premium
    
    // Avalia: global → per-account → per-user → per-service
    public RateLimitResult evaluate(RateLimitContext context) { }
}

public record RateLimitContext(String orgId, String accountId, String userId, 
                                String serviceName, String tier) {}
public record TierConfig(int globalLimit, int accountLimit, int userLimit, int serviceLimit) {}
```

### 5. Service Discovery

```java
// === Observer Pattern ===

public interface TopologyObserver {
    void onTopologyChange(TopologyEvent event);
}

public record TopologyEvent(EventType type, ServiceInstance instance, long timestamp) {
    public enum EventType { REGISTERED, DEREGISTERED, HEALTH_CHANGED }
}

public record ServiceInstance(String serviceId, String instanceId, String host, int port,
                               String version, String healthEndpoint, 
                               Map<String, String> metadata, HealthStatus status) {}

public enum HealthStatus { HEALTHY, UNHEALTHY, UNKNOWN }

// === Service Registry (Singleton) ===

public class ServiceRegistry {
    private final ConcurrentHashMap<String, Map<String, ServiceInstance>> registry;
    private final List<TopologyObserver> observers;
    private final long heartbeatTimeoutMs;
    
    public void register(ServiceInstance instance) { }
    public void deregister(String serviceId, String instanceId) { }
    public void heartbeat(String serviceId, String instanceId) { }
    public List<ServiceInstance> getHealthyInstances(String serviceId) { }
    public void addObserver(TopologyObserver observer) { }
    private void notifyObservers(TopologyEvent event) { }
}

// === Health Checker ===

public class HealthChecker implements Runnable {
    private final ServiceRegistry registry;
    private final int probeIntervalMs;
    private final int failureThreshold;
    
    public HealthStatus probe(ServiceInstance instance) { }
}
```


### 6. Distributed Lock

```java
public class FencingToken implements Comparable<FencingToken> {
    private final long value; // Monotonicamente crescente
    
    public boolean isNewerThan(FencingToken other) {
        return this.value > other.value;
    }
}

public class Lease {
    private final String lockKey;
    private final String holderId;
    private final FencingToken fencingToken;
    private final long expiresAt;       // epoch millis
    private final long createdAt;
    
    public boolean isExpired() { return System.currentTimeMillis() > expiresAt; }
}

public record LockResult(boolean acquired, Lease lease, String reason) {}

public class LockManager {
    private final ConcurrentHashMap<String, LockEntry> locks;
    private final AtomicLong fencingTokenCounter;
    
    public LockResult acquire(String key, String holderId, long leaseDurationMs) { }
    public boolean renew(String key, String holderId, long extensionMs) { }
    public boolean release(String key, String holderId) { }
    public boolean validateFencingToken(String key, FencingToken token) { }
}
```

### 7. Load Balancer

```java
// === Strategy Pattern ===

public interface BalancingStrategy {
    ServiceInstance select(List<ServiceInstance> instances, String requestKey);
}

public class RoundRobinStrategy implements BalancingStrategy {
    private final AtomicInteger counter = new AtomicInteger(0);
    @Override
    public ServiceInstance select(List<ServiceInstance> instances, String requestKey) { }
}

public class WeightedRoundRobinStrategy implements BalancingStrategy {
    private final Map<String, Integer> weights;
    @Override
    public ServiceInstance select(List<ServiceInstance> instances, String requestKey) { }
}

public class LeastConnectionsStrategy implements BalancingStrategy {
    private final ConcurrentHashMap<String, AtomicInteger> connectionCounts;
    @Override
    public ServiceInstance select(List<ServiceInstance> instances, String requestKey) { }
}

public class ConsistentHashingStrategy implements BalancingStrategy {
    private final TreeMap<Long, ServiceInstance> ring;
    private final int virtualNodes;
    @Override
    public ServiceInstance select(List<ServiceInstance> instances, String requestKey) { }
}

// === Circuit Breaker (State Pattern) ===

public enum CircuitState { CLOSED, OPEN, HALF_OPEN }

public class CircuitBreaker {
    private volatile CircuitState state;
    private final int failureThreshold;
    private final long recoveryTimeoutMs;
    private final AtomicInteger failureCount;
    private volatile long lastFailureTime;
    
    public boolean allowRequest() { }
    public void recordSuccess() { }
    public void recordFailure() { }
    public CircuitState getState() { }
}

// === Load Balancer ===

public class LoadBalancer {
    private final ServiceRegistry serviceRegistry;
    private final BalancingStrategy strategy;
    private final ConcurrentHashMap<String, CircuitBreaker> circuitBreakers;
    
    public ServiceInstance route(String serviceName, String requestKey) 
        throws ServiceUnavailableException { }
}
```

### 8. API Gateway — Chain of Responsibility

```java
// === Filter Chain ===

public interface GatewayFilter {
    void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain) 
        throws GatewayException;
    int getOrder(); // Ordem de execução
}

public class FilterChain {
    private final List<GatewayFilter> filters;
    private int currentIndex;
    
    public void doFilter(GatewayRequest request, GatewayResponse response) 
        throws GatewayException { }
}

// Filtros concretos
public class AuthenticationFilter implements GatewayFilter { /* valida JWT */ }
public class AuthorizationFilter implements GatewayFilter { /* consulta PEP/PDP */ }
public class RateLimitFilter implements GatewayFilter { /* consulta RateLimiter */ }
public class RoutingFilter implements GatewayFilter { /* resolve rota e encaminha via LB */ }

// === API Gateway ===

public class APIGateway {
    private final FilterChain filterChain;
    private final RouteTable routeTable;
    
    public GatewayResponse handle(GatewayRequest request) { }
}

// === Route Config ===

public record RouteConfig(String path, String method, String targetService, 
                           String version, Map<String, String> headers) {}

public class RouteTable {
    private final Map<String, Map<String, RouteConfig>> routes; // path → method → config
    
    public Optional<RouteConfig> resolve(String path, String method) { }
}

public final class RouteConfigCodec {
    public static String serialize(List<RouteConfig> routes) { }
    public static List<RouteConfig> deserialize(String json) throws RouteConfigParseException { }
}
```

### 9. State Machine — Ciclo de Vida de Recursos

```java
// === State Pattern ===

public enum ResourceState { PROVISIONING, ACTIVE, DELETING, FAILED }

public interface ResourceStateHandler {
    Set<ResourceState> allowedTransitions();
    void onEnter(CloudResource resource);
    void onExit(CloudResource resource);
}

public class ProvisioningStateHandler implements ResourceStateHandler {
    @Override
    public Set<ResourceState> allowedTransitions() {
        return Set.of(ResourceState.ACTIVE, ResourceState.FAILED);
    }
}

public class ActiveStateHandler implements ResourceStateHandler {
    @Override
    public Set<ResourceState> allowedTransitions() {
        return Set.of(ResourceState.DELETING, ResourceState.FAILED);
    }
}

public class DeletingStateHandler implements ResourceStateHandler {
    @Override
    public Set<ResourceState> allowedTransitions() {
        return Set.of(ResourceState.FAILED);
    }
}

public class FailedStateHandler implements ResourceStateHandler {
    @Override
    public Set<ResourceState> allowedTransitions() {
        return Set.of(); // Estado terminal
    }
}

// === State Machine ===

public record StateTransitionEvent(URN resourceUrn, ResourceState previousState, 
                                    ResourceState newState, long timestamp) {}

public interface StateTransitionObserver {
    void onTransition(StateTransitionEvent event);
}

public class ResourceStateMachine {
    private final Map<ResourceState, ResourceStateHandler> handlers;
    private final List<StateTransitionObserver> observers;
    private final Map<URN, List<StateTransitionEvent>> history;
    
    public void transition(CloudResource resource, ResourceState targetState) 
        throws InvalidTransitionException { }
    public List<StateTransitionEvent> getHistory(URN resourceUrn) { }
    public void addObserver(StateTransitionObserver observer) { }
}
```

### 10. Vector Clocks e Consistência Causal

```java
public class VectorClock {
    private final Map<String, Long> clock; // nodeId → counter
    
    public VectorClock increment(String nodeId) { }
    public VectorClock merge(VectorClock other) { }
    public CausalOrder compareTo(VectorClock other) { }
}

public enum CausalOrder { HAPPENED_BEFORE, HAPPENED_AFTER, CONCURRENT }

public class ConflictDetector {
    public boolean isConflict(VectorClock a, VectorClock b) {
        return a.compareTo(b) == CausalOrder.CONCURRENT;
    }
}

public final class VectorClockCodec {
    public static String serialize(VectorClock clock) { }
    public static VectorClock deserialize(String json) throws VectorClockParseException { }
}
```

### 11. Replicação e Consenso

```java
// === Strategy Pattern ===

public interface ReplicationStrategy {
    WriteResult replicate(byte[] data, List<ReplicaNode> replicas) throws ReplicationException;
}

public class QuorumStrategy implements ReplicationStrategy {
    private final long timeoutMs;
    
    @Override
    public WriteResult replicate(byte[] data, List<ReplicaNode> replicas) {
        int quorum = (replicas.size() / 2) + 1;
        // Envia para todos, aguarda quorum confirmações
    }
}

public class PrimaryBackupStrategy implements ReplicationStrategy {
    @Override
    public WriteResult replicate(byte[] data, List<ReplicaNode> replicas) {
        // Primário processa, replica assincronamente para backups
    }
}

public class ReplicationManager {
    private ReplicationStrategy strategy; // Trocável via Strategy
    private final List<ReplicaNode> replicas;
    
    public void setStrategy(ReplicationStrategy strategy) { this.strategy = strategy; }
    public WriteResult write(byte[] data) throws ReplicationException { }
}

public record ReplicaNode(String nodeId, String host, int port, boolean isPrimary) {}
public record WriteResult(boolean success, int confirmations, int required) {}
```

### 12. Observabilidade

```java
public record MetricPoint(String name, double value, long timestamp, Map<String, String> labels) {}

public class TimeSeries {
    private final String name;
    private final ConcurrentLinkedDeque<MetricPoint> points;
    private final long retentionMs;
    
    public void record(double value, Map<String, String> labels) { }
    public double percentile(double p, long windowMs) { }
    public double rate(long windowMs) { }
}

public class GoldenSignals {
    private final TimeSeries latency;
    private final TimeSeries traffic;
    private final TimeSeries errors;
    private final TimeSeries saturation;
}

public class MetricsCollector {
    private final ConcurrentHashMap<String, GoldenSignals> serviceMetrics;
    
    public void recordLatency(String service, double ms) { }
    public void recordRequest(String service) { }
    public void recordError(String service, int statusCode) { }
    public void recordSaturation(String service, double utilization) { }
    public String exposeMetrics() { } // Formato texto chave-valor para /metrics
}

public interface AlertObserver {
    void onAlert(Alert alert);
}

public class SLOEvaluator {
    private final MetricsCollector metrics;
    private final List<AlertObserver> alertObservers;
    
    public double evaluateSLO(String service, SLOConfig config) { }
    public double getErrorBudgetRemaining(String service, SLOConfig config) { }
}

public record SLOConfig(String metric, double target, long windowMs) {}
public record Alert(String service, String sloName, String message, long timestamp) {}
```

### 13. Segurança Inter-serviço

```java
public class InterServiceAuthenticator {
    private final CertificateManager certManager;
    private final AuthenticationService authService;
    
    public void attachCredentials(ServiceRequest request, AuthMode mode) { }
    public boolean verifyCredentials(ServiceRequest request) { }
}

public enum AuthMode { MTLS, JWT_SHORT_LIVED }

public class CertificateManager {
    private final KeyStore keyStore;
    private final long certTTLMs;
    private final long renewalThresholdMs;
    
    public KeyPair generateKeyPair() { }
    public X509Certificate generateCertificate(String serviceId, KeyPair keyPair) { }
    public boolean isNearExpiration(X509Certificate cert) { }
    public X509Certificate rotateCertificate(String serviceId) { }
}
```

### 14. BaseCloudService — Template Method

```java
// === Template Method Pattern ===

public abstract class BaseCloudService {
    private final String serviceId;
    private final String instanceId;
    private final ServiceRegistry serviceRegistry;
    private final MetricsCollector metricsCollector;
    private final InterServiceAuthenticator authenticator;
    private final ScheduledExecutorService scheduler;
    private volatile ResourceState state;
    
    // Template Method: define o esqueleto do ciclo de vida
    public final void start() {
        try {
            state = ResourceState.PROVISIONING;
            onInitialize();
            serviceRegistry.register(buildServiceInstance());
            onStart();
            state = ResourceState.ACTIVE;
            startHeartbeat();
            startMetricsCollection();
        } catch (Exception e) {
            state = ResourceState.FAILED;
            log("Initialization failed: " + e.getMessage());
        }
    }
    
    public final void stop() {
        stopHeartbeat();
        onStop();
        serviceRegistry.deregister(serviceId, instanceId);
    }
    
    // Hooks para subclasses
    protected abstract void onInitialize() throws Exception;
    protected abstract void onStart();
    protected void onHealthCheck() { /* default: healthy */ }
    protected abstract void onStop();
    
    // Endpoint /healthz
    public final HealthStatus healthCheck() {
        try {
            onHealthCheck();
            return HealthStatus.HEALTHY;
        } catch (Exception e) {
            return HealthStatus.UNHEALTHY;
        }
    }
}

// === Abstract Factory ===

public interface CloudResourceFactory {
    CloudResource create(String type, URN urn, Map<String, String> properties);
}

// === Data Plane (Singleton) ===

public final class DataPlane {
    private static volatile DataPlane instance;
    
    private final ServiceRegistry serviceRegistry;
    private final LockManager lockManager;
    private final MetricsCollector metricsCollector;
    private final AuthenticationService authService;
    private final PolicyDecisionPoint pdp;
    private final RateLimiter rateLimiter;
    private final LoadBalancer loadBalancer;
    private final APIGateway apiGateway;
    
    public static DataPlane getInstance() {
        if (instance == null) {
            synchronized (DataPlane.class) {
                if (instance == null) {
                    instance = new DataPlane();
                }
            }
        }
        return instance;
    }
}
```


### 15. Camada de Repositório

Todos os componentes com estado persistente delegam leitura e escrita a interfaces de repositório. Isso desacopla a lógica de negócio do mecanismo de armazenamento, permitindo trocar a implementação (in-memory → banco de dados) sem alterar os serviços.

**Convenções:**
- Interfaces sem prefixo, no pacote `com.mycloud.*.repository`
- Implementações in-memory com prefixo `InMemory`, usando `ConcurrentHashMap` para thread-safety
- Contratos mínimos: apenas os métodos necessários para o componente consumidor

```java
// Pacote com.mycloud.core.repository

public interface UserRepository {
    Optional<User> findById(String userId);
    Optional<String> findPasswordHash(String userId);
    void save(User user, String passwordHash);
    void delete(String userId);
}

public interface ServicePrincipalRepository {
    Optional<ServicePrincipal> findById(String id);
    Optional<ServicePrincipal> findByClientId(String clientId);
    void save(ServicePrincipal sp);
    void delete(String id);
}

public interface PolicyRepository {
    Optional<Policy> findById(String policyId);
    Set<Policy> findByPrincipalId(String principalId);
    Set<Policy> findByRole(String role);
    void save(Policy policy);
    void attachToPrincipal(String policyId, String principalId);
    void attachToRole(String policyId, String role);
    void delete(String policyId);
}

// Pacote com.mycloud.security.repository

public interface RevokedTokenRepository {
    void save(String jti, long expiryEpochSecond);
    boolean existsById(String jti);
    void deleteExpired();
}
```

**Componentes futuros** devem seguir o mesmo padrão ao introduzir estado:

| Componente | Interface | Pacote |
|---|---|---|
| Rate Limiting | `RateLimitStateRepository` | `com.mycloud.ratelimit.repository` |
| Service Discovery | `ServiceInstanceRepository` | `com.mycloud.discovery.repository` |
| Distributed Lock | `LockRepository` | `com.mycloud.lock.repository` |
| State Machine | `ResourceStateRepository` | `com.mycloud.core.repository` |
| Observabilidade | `MetricsRepository` | `com.mycloud.observability.repository` |

---

## Diagramas de Interação

### Fluxo de Requisição no API Gateway (Chain of Responsibility)

```mermaid
sequenceDiagram
    participant C as Cliente
    participant GW as APIGateway
    participant AF as AuthFilter
    participant AZF as AuthzFilter
    participant RLF as RateLimitFilter
    participant RF as RoutingFilter
    participant TV as TokenValidator
    participant PDP as PDP
    participant RL as RateLimiter
    participant LB as LoadBalancer
    participant S as Serviço

    C->>GW: HTTP Request
    GW->>AF: doFilter()
    AF->>TV: validate(token)
    TV-->>AF: JWTPayload
    AF->>AZF: chain.doFilter()
    AZF->>PDP: evaluate(principal, action, resource)
    PDP-->>AZF: ALLOW
    AZF->>RLF: chain.doFilter()
    RLF->>RL: evaluate(context)
    RL-->>RLF: allowed=true
    RLF->>RF: chain.doFilter()
    RF->>LB: route(serviceName, key)
    LB-->>RF: ServiceInstance
    RF->>S: forward(request)
    S-->>RF: response
    RF-->>GW: GatewayResponse
    GW-->>C: HTTP Response
```

### Fluxo de Autenticação (User + ServicePrincipal)

```mermaid
sequenceDiagram
    participant U as User/ServicePrincipal
    participant AS as AuthenticationService
    participant BL as TokenBlacklist
    participant TV as TokenValidator

    Note over U,AS: Autenticação Inicial
    U->>AS: authenticate(credentials)
    AS->>AS: Validar credenciais
    AS->>AS: Gerar JWT (HMAC-SHA256)
    AS-->>U: {access_token, refresh_token, expires_in}

    Note over U,TV: Uso do Token
    U->>TV: request + access_token
    TV->>TV: Verificar assinatura
    TV->>TV: Verificar expiração
    TV->>BL: isRevoked(jti)?
    BL-->>TV: false
    TV-->>U: JWTPayload válido

    Note over U,AS: Renovação
    U->>AS: refresh(refresh_token)
    AS->>AS: Validar refresh_token
    AS-->>U: {new_access_token, expires_in}

    Note over U,AS: Revogação
    U->>AS: revoke(jti)
    AS->>BL: add(jti)
    BL-->>AS: OK
```

### Fluxo de Service Discovery e Auto-Registro

```mermaid
sequenceDiagram
    participant S as BaseCloudService
    participant SR as ServiceRegistry
    participant HC as HealthChecker
    participant OBS as TopologyObservers
    participant LB as LoadBalancer

    Note over S,SR: Inicialização
    S->>S: onInitialize()
    S->>SR: register(instance)
    SR->>OBS: notify(REGISTERED)
    OBS-->>LB: atualizar pool
    S->>S: onStart()
    
    Note over S,SR: Heartbeat Loop
    loop A cada N segundos
        S->>SR: heartbeat(serviceId, instanceId)
        SR->>SR: atualizar lastSeen
    end

    Note over HC,SR: Health Probing
    loop A cada M segundos
        HC->>S: GET /healthz
        S->>S: onHealthCheck()
        S-->>HC: HEALTHY/UNHEALTHY
        alt Falha N vezes consecutivas
            HC->>SR: markUnhealthy(instance)
            SR->>OBS: notify(HEALTH_CHANGED)
        end
    end

    Note over S,SR: Encerramento Gracioso
    S->>S: onStop()
    S->>SR: deregister(serviceId, instanceId)
    SR->>OBS: notify(DEREGISTERED)
```

### Diagrama de Estados — Circuit Breaker

```mermaid
stateDiagram-v2
    [*] --> CLOSED
    
    CLOSED --> OPEN: Falhas >= threshold
    CLOSED --> CLOSED: Sucesso (reset counter)
    
    OPEN --> HALF_OPEN: Timeout de recuperação expirado
    
    HALF_OPEN --> CLOSED: Requisição de teste bem-sucedida
    HALF_OPEN --> OPEN: Requisição de teste falhou
```

### Diagrama de Estados — Ciclo de Vida de Recursos

```mermaid
stateDiagram-v2
    [*] --> PROVISIONING: Recurso criado
    
    PROVISIONING --> ACTIVE: Provisionamento concluído
    PROVISIONING --> FAILED: Erro no provisionamento
    
    ACTIVE --> DELETING: Deleção solicitada
    ACTIVE --> FAILED: Erro em operação
    
    DELETING --> FAILED: Erro na deleção
    
    FAILED --> [*]: Estado terminal
```

### Fluxo de Rate Limiting Multi-nível

```mermaid
flowchart TD
    REQ[Requisição] --> G{Limite Global?}
    G -->|Dentro| A{Limite Account?}
    G -->|Excedido| R429[429 Too Many Requests]
    A -->|Dentro| U{Limite User?}
    A -->|Excedido| R429
    U -->|Dentro| S{Limite Service?}
    U -->|Excedido| R429
    S -->|Dentro| OK[Requisição Permitida]
    S -->|Excedido| R429
    
    R429 --> H[Headers: X-RateLimit-Limit,<br/>X-RateLimit-Remaining,<br/>X-RateLimit-Reset]
```

### Fluxo de Distributed Lock com Fencing Tokens

```mermaid
sequenceDiagram
    participant S1 as Serviço A
    participant LM as LockManager
    participant S2 as Serviço B
    participant RES as Recurso Protegido

    S1->>LM: acquire("resource-x", "svc-a", 30s)
    LM-->>S1: Lease{token=42, expires=T+30s}
    
    S1->>RES: write(data, fencingToken=42)
    RES->>RES: Validar token >= lastToken
    RES-->>S1: OK

    Note over S1,LM: Lease expira sem renovação
    LM->>LM: Liberar lock, incrementar token

    S2->>LM: acquire("resource-x", "svc-b", 30s)
    LM-->>S2: Lease{token=43, expires=T+60s}

    Note over S1: Serviço A (zombie) tenta operar
    S1->>RES: write(data, fencingToken=42)
    RES->>RES: 42 < 43 (lastToken)
    RES-->>S1: REJECTED (stale token)

    S2->>RES: write(data, fencingToken=43)
    RES-->>S2: OK
```

---

## Modelos de Dados

### Entidades Core

| Entidade | Campos | Tipo | Descrição |
|----------|--------|------|-----------|
| **URN** | orgId, accountId, resourceType, resourceId | `String` (imutável) | Identificador único: `urn:mycloud:<org>:<account>:<type>:<id>` |
| **Organization** | id, name, accounts | `String, String, Map<String, Account>` | Raiz da hierarquia |
| **Account** | id, orgId, tier, principals | `String, String, String, Map<String, Principal>` | Unidade de isolamento |
| **User** | id, accountId, orgId, roles, attributes | `String, String, String, Set<String>, Map<String,String>` | Identidade humana |
| **ServicePrincipal** | id, accountId, orgId, clientId, clientSecretHash, roles | `String` × 5 + `Set<String>` | Identidade de máquina |

### Entidades de Segurança

| Entidade | Campos | Tipo | Descrição |
|----------|--------|------|-----------|
| **Policy** | id, name, statements | `String, String, List<PolicyStatement>` | Documento de permissões |
| **PolicyStatement** | effect, actions, resources, condition | `Effect, Set<String>, Set<String>, PolicyCondition` | Regra individual |
| **JWT** | header, payload, signature | `JWTHeader, JWTPayload, byte[]` | Token auto-contido |
| **JWTPayload** | sub, iss, orgId, accountId, roles, iat, exp, jti | Diversos | Claims do token |

### Entidades de Infraestrutura

| Entidade | Campos | Tipo | Descrição |
|----------|--------|------|-----------|
| **ServiceInstance** | serviceId, instanceId, host, port, version, healthEndpoint, metadata, status | Record | Instância registrada |
| **Lease** | lockKey, holderId, fencingToken, expiresAt, createdAt | `String, String, FencingToken, long, long` | Lock temporário |
| **FencingToken** | value | `long` | Token monotônico crescente |
| **VectorClock** | clock | `Map<String, Long>` | Mapa nodeId → counter |
| **RouteConfig** | path, method, targetService, version, headers | Record | Configuração de rota |

### Entidades de Observabilidade

| Entidade | Campos | Tipo | Descrição |
|----------|--------|------|-----------|
| **MetricPoint** | name, value, timestamp, labels | Record | Ponto de métrica |
| **GoldenSignals** | latency, traffic, errors, saturation | `TimeSeries` × 4 | Quatro sinais de ouro |
| **SLOConfig** | metric, target, windowMs | Record | Configuração de SLO |
| **ErrorBudget** | sloConfig, consumed, remaining | `SLOConfig, double, double` | Orçamento de erro |
| **Alert** | service, sloName, message, timestamp | Record | Alerta emitido |

### Aplicação dos Padrões GoF

| Padrão | Componente | Aplicação |
|--------|-----------|-----------|
| **Strategy** | LoadBalancer | RoundRobin, WeightedRR, LeastConnections, ConsistentHashing |
| **Strategy** | RateLimiter | TokenBucket, LeakyBucket |
| **Strategy** | ReplicationManager | Quorum, PrimaryBackup |
| **Observer** | ServiceRegistry | TopologyObserver para mudanças de topologia |
| **Observer** | StateMachine | StateTransitionObserver para transições de estado |
| **Observer** | SLOEvaluator | AlertObserver para alertas de esgotamento de budget |
| **Chain of Responsibility** | APIGateway | AuthFilter → AuthzFilter → RateLimitFilter → RoutingFilter |
| **Template Method** | BaseCloudService | onInitialize(), onStart(), onHealthCheck(), onStop() |
| **State** | StateMachine | ProvisioningState, ActiveState, DeletingState, FailedState |
| **State** | CircuitBreaker | CLOSED, OPEN, HALF_OPEN |
| **Singleton** | DataPlane | ServiceRegistry, LockManager, MetricsCollector |
| **Abstract Factory** | CloudResourceFactory | Criação de tipos de CloudResource |
| **Composite** | PolicyEvaluator | CompositeCondition (AND/OR de condições) |

