# Guia de Extensão do Módulo DynamoDB — `com.mycloud.dynamodb`

> Escrito em Português (pt-BR). Assume leitura prévia de `dynamodb-internals.md`.
> Este guia mostra como estender o módulo sem quebrar o design existente.

---

## Introdução

O módulo DynamoDB foi projetado com extensibilidade em mente. Os 9 padrões GoF aplicados criam pontos de extensão bem definidos onde você pode adicionar comportamento novo sem modificar código existente — seguindo o princípio Open/Closed.

Este guia cobre os 5 cenários de extensão mais comuns:

1. Adicionar um novo tipo de operação de item
2. Implementar um `StorageNodeAdapter` alternativo
3. Adicionar um algoritmo de split ao `AutoAdmin`
4. Adicionar um novo repositório
5. Pontos de extensão disponíveis no sistema

---

## 1. Como adicionar um novo tipo de operação de item

### Contexto

As operações de item atuais são: `PutItem`, `GetItem`, `DeleteItem`, `UpdateItem`, `Query`. Para adicionar uma nova operação (ex: `BatchWriteItem` ou `ScanItem`), você precisa atualizar 4 lugares.

### Passo a passo

**Passo 1: Criar a classe de request/result em `api/`**

```java
// src/main/java/com/mycloud/dynamodb/api/ScanRequest.java
public class ScanRequest implements DynamoDBOperation {
    private final String tableId;
    private final String filterExpression;       // ex: "status = :s"
    private final Map<String, AttributeValue> expressionAttributeValues;
    private final String projectionExpression;   // atributos a retornar
    private final int limit;                     // máximo de itens

    @Override
    public String getTableId() { return tableId; }

    @Override
    public String getPartitionKey() { return ""; } // Scan não tem PK fixa
}

public class ScanResult {
    private final List<Map<String, AttributeValue>> items;
    private final String lastEvaluatedKey; // para paginação
}
```

**Passo 2: Implementar o `WriteCommand` (se for escrita) ou adicionar ao `ItemOperationService`**

Para operações de leitura como `Scan`, adicione ao `ItemOperationService`:

```java
// ItemOperationService.java — adicionar método scan
public ScanResult scan(ScanRequest request) {
    // Itera todas as partições da tabela via MetadataService
    List<PartitionInfo> partitions = metadataService.listPartitions(request.getTableId());
    List<Map<String, AttributeValue>> allItems = new ArrayList<>();

    for (PartitionInfo partition : partitions) {
        PartitionContext ctx = buildContext(partition);
        // Usa ReadPipeline com range scan sem filtro de PK
        QueryResult result = readPipeline.query(
            new QueryRequest(request.getTableId(), "", false,
                request.getProjectionExpression(), Map.of()), ctx);
        allItems.addAll(result.getItems());
        if (allItems.size() >= request.getLimit()) break;
    }

    return new ScanResult(allItems.subList(0, Math.min(allItems.size(), request.getLimit())), null);
}
```

**Passo 3: Atualizar o `RequestRouter` para rotear a nova operação**

```java
// RequestRouter.java — adicionar case no dispatch()
private OperationResult dispatch(DynamoDBOperation operation, PartitionInfo partition) {
    // ... cases existentes ...
    if (operation instanceof ScanRequest req) {
        // Scan é eventually consistent por padrão
        return OperationResult.success(itemOperationService.scan(req));
    }
    // ...
}

// Adicionar resolveAction() para IAM
private String resolveAction(DynamoDBOperation op) {
    // ...
    if (op instanceof ScanRequest) return "dynamodb:Scan";
    // ...
}
```

**Passo 4: Atualizar o proto (se a operação precisar de suporte no C++)**

Para operações que precisam de um novo RPC no Storage Engine, adicione ao `storage_node.proto`:

```protobuf
// proto/storage_node.proto — novo RPC
message ScanRequest {
    string filter_expression = 1;
    int32  limit             = 2;
}

message ScanResponse {
    repeated ItemResultProto results = 1;
    string last_evaluated_key        = 2;
}

service StorageNodeService {
    // ... RPCs existentes ...
    rpc Scan(ScanRequest) returns (ScanResponse);
}
```

E implemente no C++ (`StorageNodeServiceImpl.cpp`) e no Java (`GrpcStorageNodeAdapter.java`).

---

## 2. Como implementar um StorageNodeAdapter alternativo

### Contexto

O padrão **Abstract Factory** (GoF) permite criar implementações alternativas do `StorageNodeAdapter` sem alterar nenhum código que o usa. Casos de uso: adapter para testes de caos, adapter com métricas detalhadas, adapter para um storage engine diferente.

### Passo a passo

**Passo 1: Implementar a interface `StorageNodeAdapter`**

```java
// Exemplo: adapter com injeção de falhas para testes de caos
public class ChaosStorageNodeAdapter implements StorageNodeAdapter {

    private final StorageNodeAdapter delegate; // adapter real por baixo
    private final double failureProbability;   // 0.0 a 1.0

    public ChaosStorageNodeAdapter(StorageNodeAdapter delegate, double failureProbability) {
        this.delegate = delegate;
        this.failureProbability = failureProbability;
    }

    @Override
    public void appendWAL(WALEntry entry) {
        if (Math.random() < failureProbability) {
            throw new RuntimeException("ChaosAdapter: simulated AppendWAL failure");
        }
        delegate.appendWAL(entry);
    }

    @Override
    public ItemResult getItem(String partitionKey, String sortKey) {
        return delegate.getItem(partitionKey, sortKey); // leituras nunca falham
    }

    @Override
    public void putItem(String pk, String sk, Map<String, AttributeValue> item) {
        if (Math.random() < failureProbability) {
            throw new RuntimeException("ChaosAdapter: simulated PutItem failure");
        }
        delegate.putItem(pk, sk, item);
    }

    @Override
    public void deleteItem(String pk, String sk) { delegate.deleteItem(pk, sk); }

    @Override
    public List<ItemResult> rangeScan(String pk, SortKeyRange range) {
        return delegate.rangeScan(pk, range);
    }

    @Override
    public WALEntry readWAL(long lsn) { return delegate.readWAL(lsn); }

    @Override
    public StorageNodeStatus getStatus() { return delegate.getStatus(); }

    @Override
    public void checkpoint() { delegate.checkpoint(); }
}
```

**Passo 2: Criar a fábrica correspondente**

```java
// Implementa StorageNodeAdapterFactory — Abstract Factory
public class ChaosStorageNodeAdapterFactory implements StorageNodeAdapterFactory {

    private final StorageNodeAdapterFactory realFactory;
    private final double failureProbability;

    public ChaosStorageNodeAdapterFactory(StorageNodeAdapterFactory realFactory,
                                           double failureProbability) {
        this.realFactory = realFactory;
        this.failureProbability = failureProbability;
    }

    @Override
    public StorageNodeAdapter create(StorageNodeConfig config) {
        StorageNodeAdapter real = realFactory.create(config);
        return new ChaosStorageNodeAdapter(real, failureProbability);
    }
}
```

**Passo 3: Registrar na fábrica ao montar o sistema**

```java
// DynamoDBServiceFactory.java ou teste de integração
StorageNodeAdapterFactory factory = isChaosTest
    ? new ChaosStorageNodeAdapterFactory(new GrpcStorageNodeAdapterFactory(), 0.3)
    : new GrpcStorageNodeAdapterFactory();

StorageNodeManager storageNodeManager = new StorageNodeManager(
    computeAPI, admissionService, instanceRepository,
    instanceStateMachine, storageService, serviceRegistry,
    factory, systemPrincipal);
```

---

## 3. Como adicionar um algoritmo de split ao AutoAdmin

### Contexto

O padrão **Strategy** (GoF) permite adicionar novos critérios de split sem modificar o `AutoAdmin`. Exemplo: split baseado em distribuição de chaves quentes (hot keys).

### Passo a passo

**Passo 1: Implementar a interface `SplitStrategy`**

```java
// Exemplo: split baseado em hot keys (chaves com acesso desproporcional)
public class HotKeyBasedSplitStrategy implements SplitStrategy {

    private static final double HOT_KEY_RATIO_THRESHOLD = 0.8; // 80% do tráfego em 20% das chaves

    @Override
    public boolean shouldSplit(PartitionMetrics metrics) {
        // Dispara se a distribuição de chaves for muito desigual
        return metrics.getKeyDistributionSkew() > HOT_KEY_RATIO_THRESHOLD;
    }

    @Override
    public long chooseSplitPoint(PartitionMetrics metrics, KeyDistribution distribution) {
        // Divide no ponto que equilibra o tráfego, não o tamanho
        return distribution.getMedianAccessPoint();
    }
}
```

**Passo 2: Registrar no `AutoAdmin.monitorPartitions()`**

```java
// AutoAdmin.java — adicionar a nova estratégia à lista
public void monitorPartitions() {
    List<SplitStrategy> strategies = List.of(
        new SizeBasedSplitStrategy(),
        new ThroughputBasedSplitStrategy(),
        new HotKeyBasedSplitStrategy()  // ← nova estratégia
    );
    // ... resto do método inalterado
}
```

Ou, para maior flexibilidade, injete as estratégias via construtor:

```java
// AutoAdmin com estratégias injetáveis
public class AutoAdmin {
    private final List<SplitStrategy> splitStrategies;

    public AutoAdmin(..., List<SplitStrategy> splitStrategies) {
        this.splitStrategies = splitStrategies;
    }
}

// Na montagem do sistema
AutoAdmin autoAdmin = new AutoAdmin(
    partitionRepository, replicationGroupRepository,
    metadataService, storageNodeManager, metricsCollector,
    List.of(
        new SizeBasedSplitStrategy(),
        new ThroughputBasedSplitStrategy(),
        new HotKeyBasedSplitStrategy()
    ));
```

---

## 4. Como adicionar um novo repositório

### Contexto

O módulo usa o padrão **interface + InMemory implementation**: cada repositório tem uma interface que define o contrato e uma implementação `InMemory` para testes. Para adicionar um novo repositório (ex: para métricas de partição), siga a mesma convenção.

### Passo a passo

**Passo 1: Definir a interface em `repository/`**

```java
// src/main/java/com/mycloud/dynamodb/repository/PartitionMetricsRepository.java
public interface PartitionMetricsRepository {

    /** Salva ou atualiza as métricas de uma partição. */
    void save(PartitionMetrics metrics);

    /** Retorna as métricas de uma partição, ou Optional.empty() se não existir. */
    Optional<PartitionMetrics> findById(String partitionId);

    /** Retorna todas as partições com consumo de WCU acima do threshold. */
    List<PartitionMetrics> findByWcuAbove(long wcuThreshold);

    /** Remove as métricas de uma partição. */
    void delete(String partitionId);
}
```

**Passo 2: Criar a implementação InMemory**

```java
// src/main/java/com/mycloud/dynamodb/repository/InMemoryPartitionMetricsRepository.java
public class InMemoryPartitionMetricsRepository implements PartitionMetricsRepository {

    private final ConcurrentHashMap<String, PartitionMetrics> store = new ConcurrentHashMap<>();

    @Override
    public void save(PartitionMetrics metrics) {
        store.put(metrics.getPartitionId(), metrics);
    }

    @Override
    public Optional<PartitionMetrics> findById(String partitionId) {
        return Optional.ofNullable(store.get(partitionId));
    }

    @Override
    public List<PartitionMetrics> findByWcuAbove(long wcuThreshold) {
        return store.values().stream()
            .filter(m -> m.getConsumedWCU() > wcuThreshold)
            .collect(Collectors.toList());
    }

    @Override
    public void delete(String partitionId) {
        store.remove(partitionId);
    }
}
```

**Convenções de nomenclatura a seguir:**

| Elemento | Convenção | Exemplo |
|---|---|---|
| Interface | `{Entidade}Repository` | `PartitionMetricsRepository` |
| Implementação InMemory | `InMemory{Entidade}Repository` | `InMemoryPartitionMetricsRepository` |
| Pacote | `com.mycloud.dynamodb.repository` | — |
| Método de busca por ID | `findById(String id)` retorna `Optional<T>` | — |
| Método de listagem | `findBy{Critério}(...)` retorna `List<T>` | `findByWcuAbove(long)` |
| Método de persistência | `save(T entity)` | — |
| Método de remoção | `delete(String id)` | — |

---

## 5. Pontos de extensão do sistema

| Ponto de extensão | Interface/Classe | Quando usar |
|---|---|---|
| `StorageNodeAdapterFactory` | `StorageNodeAdapterFactory` | Trocar o backend de storage (gRPC real, mock, chaos, métricas) |
| `SplitStrategy` | `SplitStrategy` | Adicionar critério de split de partição (tamanho, throughput, hot keys) |
| `CDCConsumer` | `CDCConsumer` | Reagir a commits de escrita (GSI updater, stream recorder, auditoria, replicação) |
| `PartitionMapObserver` | `PartitionMapObserver` | Reagir a mudanças no mapa de partições (invalidação de cache, monitoramento) |
| `LeaderChangeObserver` | `LeaderChangeObserver` | Reagir a mudanças de liderança (atualizar routing, alertas, métricas) |

### Registrando um CDCConsumer customizado

```java
// Exemplo: consumer de auditoria que registra todas as escritas
public class AuditCDCConsumer implements CDCConsumer {
    private final AuditLog auditLog;

    @Override
    public void onWriteCommitted(WALEntry entry, PartitionContext context) {
        auditLog.record(AuditEvent.builder()
            .partitionId(entry.getPartitionId())
            .operation(entry.getOperationType().name())
            .partitionKey(entry.getPartitionKey())
            .lsn(entry.getLsn())
            .timestamp(entry.getTimestamp())
            .build());
    }
}

// Registro no CDCPipeline
cdcPipeline.registerConsumer(new AuditCDCConsumer(auditLog));
```

### Registrando um PartitionMapObserver customizado

```java
// Exemplo: observer que emite métricas de mudanças no mapa
public class PartitionMapMetricsObserver implements PartitionMapObserver {
    private final MetricsCollector metrics;

    @Override
    public void onPartitionMapChanged(PartitionMapChangeEvent event) {
        metrics.recordRequest("dynamodb.partition-map." + event.getUpdateType().toLowerCase());
    }
}

// Registro no MetadataService
metadataService.registerObserver(new PartitionMapMetricsObserver(metricsCollector));
```

### Registrando um LeaderChangeObserver customizado

```java
// Exemplo: observer que alerta quando uma partição fica sem líder
public class PartitionAvailabilityObserver implements LeaderChangeObserver {
    private final AlertService alertService;

    @Override
    public void onLeaderChanged(LeaderChangeEvent event) {
        if (event.isPartitionUnavailable()) {
            alertService.sendAlert(
                "CRITICAL: partição " + event.getPartitionId()
                + " do grupo " + event.getReplicationGroupId()
                + " está UNAVAILABLE — sem réplicas saudáveis");
        }
    }
}

// Registro no LeaderElectionService
leaderElectionService.registerObserver(new PartitionAvailabilityObserver(alertService));
```
