# Design Técnico — DynamoDB-Like Key-Value Store

## Overview

Este documento descreve o design técnico do módulo `com.mycloud.dynamodb`, um Key-Value Store distribuído orientado a itens que implementa a semântica do DynamoDB moderno (arquitetura 2022). O sistema transforma intenção declarativa de tabelas e operações em partições replicadas, roteadas e protegidas por controle de admissão global.

A arquitetura segue separação rigorosa entre **Java Control Plane** (API, roteamento, metadados, consenso, admissão, coordenação de transações, CDC/Streams, ciclo de vida) e **C++ Storage Engine** (WAL, B-Tree, criptografia, I/O de disco) executado como processos em containers orquestrados pelo módulo de compute existente, usando `finch` como runtime de container.

O módulo integra-se ao framework existente: API Gateway (Chain of Responsibility), IAM (AuthN/AuthZ), Service Discovery (registro de storage nodes), Load Balancer (roteamento), Distributed Locks (leases de partição), Observability (métricas), VPC (isolamento de rede) e Compute (orquestração de containers).

### Decisões de Design Chave

1. **Consenso por partição (não leaderless)**: Multi-Paxos com líder por ReplicationGroup, alinhado com a arquitetura DynamoDB 2022, não com o Dynamo 2007.
2. **Quorum WAL commit (2/3)**: Writes confirmados apenas quando 2 de 3 réplicas em AZs distintas persistem o WAL.
3. **GAC desacoplado da partição**: Controle de admissão global via token buckets nos RequestRouters, evitando throughput dilution.
4. **Log Replicas para healing rápido**: Réplicas leves (WAL-only) para recuperar quórum em segundos, não minutos.
5. **GoF exclusivamente**: Todos os padrões de extensibilidade usam padrões GoF documentados.
6. **InMemory Repositories**: Persistência via padrão Repository com implementações InMemory, consistente com o framework existente.
7. **finch como container runtime**: Storage nodes C++ executam em containers gerenciados via `finch`, não docker.

---

## Architecture

### Diagrama de Componentes de Alto Nível

```mermaid
graph TB
    subgraph "Client Layer"
        CLIENT[Client Application]
    end

    subgraph "API Gateway (com.mycloud.gateway)"
        GW[FilterChain<br/>AuthN → AuthZ → RateLimit → Admission → Routing]
    end

    subgraph "Data Plane (com.mycloud.dynamodb)"
        RR[RequestRouter]
        GAC[GlobalAdmissionControl]
        MDS[MetadataService / MemDS]
        
        subgraph "Per-Partition Components"
            WP[WritePipeline<br/>Multi-Paxos]
            RP[ReadPipeline]
            LE[LeaderElectionService]
            IOS[ItemOperationService]
        end
        
        subgraph "Index & Streams"
            IM[IndexManager<br/>LSI + GSI]
            CDC[CDCPipeline]
            SM[StreamManager]
        end
        
        subgraph "Control Plane"
            TM[TableManager]
            AA[AutoAdmin]
            TC[TransactionCoordinator]
            SNM[StorageNodeManager]
        end
    end

    subgraph "Storage Layer (C++ in finch containers)"
        SN1[StorageNode AZ-1<br/>WAL + B-Tree]
        SN2[StorageNode AZ-2<br/>WAL + B-Tree]
        SN3[StorageNode AZ-3<br/>WAL + B-Tree]
        LR[LogReplica<br/>WAL-only]
    end

    subgraph "Platform Services"
        IAM[IAM<br/>com.mycloud.security]
        SD[ServiceDiscovery<br/>com.mycloud.discovery]
        LK[DistributedLocks<br/>com.mycloud.lock]
        OBS[Observability<br/>com.mycloud.observability]
        VPC[VPC<br/>com.mycloud.vpc]
        CMP[Compute<br/>com.mycloud.compute]
    end

    CLIENT --> GW
    GW --> RR
    RR --> GAC
    RR --> MDS
    RR --> WP
    RR --> RP
    WP --> IOS
    RP --> IOS
    IOS --> IM
    WP --> CDC
    CDC --> SM
    CDC --> IM
    TM --> MDS
    TM --> SNM
    AA --> MDS
    AA --> SNM
    LE --> LK
    LE --> MDS
    SNM --> CMP
    SNM --> SD
    SNM --> VPC
    WP --> SN1
    WP --> SN2
    WP --> SN3
    WP --> LR
    RP --> SN1
    RP --> SN2
    RP --> SN3
    RR --> IAM
    GAC --> OBS
    AA --> OBS
end
```

### Fluxo de Write (PutItem)

```mermaid
sequenceDiagram
    participant C as Client
    participant GW as API Gateway
    participant RR as RequestRouter
    participant GAC as GAC
    participant MDS as MetadataService
    participant L as Leader
    participant F1 as Follower-1
    participant F2 as Follower-2

    C->>GW: PutItem(table, key, item)
    GW->>GW: AuthN → AuthZ → RateLimit
    GW->>RR: Forward request
    RR->>GAC: consumeTokens(table, WCU)
    GAC-->>RR: tokens granted
    RR->>MDS: lookupPartition(hash(partitionKey))
    MDS-->>RR: ReplicationGroup + leader
    RR->>L: PutItem Command
    L->>L: Generate WAL entry (LSN++)
    par Replicate WAL
        L->>F1: AppendWAL(entry)
        L->>F2: AppendWAL(entry)
    end
    F1-->>L: ACK
    Note over L: Quorum reached (2/3)
    L->>L: Apply to B-Tree
    L-->>RR: Success
    RR-->>GW: 200 OK
    GW-->>C: 200 OK
    F2-->>L: ACK (late, already committed)
```

### Fluxo de Read (GetItem — Consistent)

```mermaid
sequenceDiagram
    participant C as Client
    participant RR as RequestRouter
    participant GAC as GAC
    participant MDS as MetadataService
    participant L as Leader

    C->>RR: GetItem(key, ConsistentRead=true)
    RR->>GAC: consumeTokens(table, 1 RCU)
    GAC-->>RR: tokens granted
    RR->>MDS: lookupPartition(hash(partitionKey))
    MDS-->>RR: leader endpoint
    RR->>L: GetItem(key)
    L->>L: Verify lease valid
    L->>L: Read from B-Tree
    L-->>RR: Item data
    RR-->>C: Item
```

---

## Components and Interfaces

### 1. TableManager (Requisito 1)

Gerencia o ciclo de vida de tabelas (CREATING → ACTIVE → UPDATING → DELETING).

- **Padrão GoF**: State (comportamento por estado), Builder (construção de TableDefinition)
- **Integração**: API Gateway (Chain of Responsibility), MetadataService, StorageNodeManager
- **Interface**:

```java
public class TableManager {
    TableDefinition createTable(CreateTableRequest request);
    TableDescription describeTable(String accountId, String region, String tableName);
    void deleteTable(String accountId, String region, String tableName);
}
```

- Utiliza `ResourceStateMachine` existente adaptado com estados específicos do DynamoDB: `CREATING`, `ACTIVE`, `UPDATING`, `DELETING`
- Validação de nome: 3-255 chars, `[a-zA-Z0-9._-]`
- Unicidade por conta+região via `TableRepository`

### 2. RequestRouter (Requisito 2)

Ponto de entrada do data plane. Autentica, autoriza, aplica admission control e roteia para a partição correta.

- **Padrão GoF**: Chain of Responsibility (via GatewayFilter), Strategy (routing por tipo de operação)
- **Integração**: API Gateway FilterChain, IAM, GAC, MetadataService
- **Interface**:

```java
public class RequestRouter {
    OperationResult route(DynamoDBOperation operation);
}

public class DynamoDBAdmissionFilter implements GatewayFilter {
    void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain);
    int getOrder(); // 35 — entre RateLimit(30) e Routing(40)
}
```

- Cache local do PartitionMap com refresh assíncrono periódico
- Invalidação proativa via Observer do MetadataService
- Writes e ConsistentReads → líder; EventuallyConsistentReads → qualquer réplica saudável

### 3. MetadataService / MemDS (Requisito 3)

Serviço de metadados in-memory que mantém o PartitionMap.

- **Padrão GoF**: Observer (notificação de mudanças aos RequestRouters)
- **Integração**: Service Discovery, RequestRouter (Observer)
- **Interface**:

```java
public class MetadataService {
    PartitionInfo lookupPartition(String tableId, long partitionKeyHash);
    void updatePartitionMap(String tableId, PartitionMapUpdate update);
    void registerObserver(PartitionMapObserver observer);
    void notifyObservers(PartitionMapChangeEvent event);
}
```

- `TreeMap<Long, PartitionInfo>` indexado por key-range boundary
- Lookup via `floorEntry(hash)` → O(log N)
- Atualização atômica com versionamento incremental

### 4. WritePipeline (Requisito 4)

Coordena o protocolo Multi-Paxos para writes com quorum WAL commit.

- **Padrão GoF**: Command (cada operação encapsulada como WALEntry)
- **Integração**: StorageNodeAdapter (gRPC), LeaderElectionService
- **Interface**:

```java
public class WritePipeline {
    WriteResult execute(WriteCommand command, PartitionContext context);
}

public interface WriteCommand {  // Command pattern
    WALEntry toWALEntry(long lsn);
    void apply(StorageNodeAdapter adapter);
}
```

- LSN monotonicamente crescente por partição
- Quorum: 2 de 3 réplicas ACK antes de confirmar
- Timeout configurável para quorum; retorna erro retryable se não atingido
- Ordenação total: todas as réplicas aplicam na mesma ordem de LSN

### 5. ReadPipeline (Requisito 5)

Serve leituras com suporte a consistência forte e eventual.

- **Interface**:

```java
public class ReadPipeline {
    ReadResult getItem(GetItemRequest request, PartitionContext context);
    QueryResult query(QueryRequest request, PartitionContext context);
}
```

- ConsistentRead=true → líder (verifica lease válido)
- ConsistentRead=false → qualquer réplica saudável (round-robin)
- Read-committed isolation: apenas valores committed
- Suporte a ProjectionExpression

### 6. StorageNodeAdapter (Requisito 6)

Traduz operações do Control Plane Java em chamadas gRPC ao StorageNode C++.

- **Padrão GoF**: Abstract Factory (StorageNodeAdapterFactory), Adapter/Facade
- **Interface**:

```java
public interface StorageNodeAdapter {
    void appendWAL(WALEntry entry);
    WALEntry readWAL(long lsn);
    void putItem(String partitionKey, String sortKey, Map<String, AttributeValue> item);
    ItemResult getItem(String partitionKey, String sortKey);
    void deleteItem(String partitionKey, String sortKey);
    List<ItemResult> rangeScan(String partitionKey, SortKeyRange range);
    StorageNodeStatus getStatus();
    void checkpoint();
}

public interface StorageNodeAdapterFactory {  // Abstract Factory
    StorageNodeAdapter create(StorageNodeConfig config);
}
```

- `GrpcStorageNodeAdapter` para produção
- `MockStorageNodeAdapter` para testes (simula WAL, B-Tree, falhas configuráveis)

### 7. StorageNodeManager (Requisito 6)

Orquestra containers de storage nodes C++ via módulo de compute.

- **Integração**: Compute (`RunInstances`), Service Discovery, VPC
- **Interface**:

```java
public class StorageNodeManager {
    StorageNodeInfo launchStorageNode(String availabilityZone, StorageNodeConfig config);
    void terminateStorageNode(String nodeId);
    StorageNodeStatus healthCheck(String nodeId);
    void replaceUnhealthyNode(String nodeId);
}
```

- Lança containers via `com.mycloud.compute` com isolamento VPC
- Registra/desregistra no Service Discovery
- Health checks periódicos com substituição automática

### 8. LeaderElectionService (Requisito 7)

Eleição de líder por ReplicationGroup via Multi-Paxos com lease renovável.

- **Padrão GoF**: Observer (notificação de mudanças de liderança)
- **Integração**: Distributed Locks (`com.mycloud.lock`), MetadataService
- **Interface**:

```java
public class LeaderElectionService {
    ElectionResult electLeader(String replicationGroupId);
    boolean renewLease(String replicationGroupId, String leaderId);
    void registerObserver(LeaderChangeObserver observer);
}
```

- Lease via `LockManager.acquire()` com duração configurável (padrão: 10s)
- Fencing: novo líder só serve após expiração completa do lease anterior
- Prioriza réplicas com maior LSN committed
- Notifica MetadataService e RequestRouters via Observer

### 9. GlobalAdmissionControl (Requisito 8)

Controle de admissão global com token buckets centrais e locais.

- **Integração**: Observability (métricas de consumo/throttling)
- **Interface**:

```java
public class GlobalAdmissionControl {
    boolean tryConsume(String tableId, CapacityUnit unit, int amount);
    void adjustCapacity(String tableId, ProvisionedThroughput newThroughput);
    TokenBucketState getState(String tableId);
}

public class TokenBucket {
    boolean tryConsume(int tokens);
    void refill(int tokens);
    int availableTokens();
}
```

- Token bucket central por tabela (RCU + WCU separados)
- Token buckets locais por RequestRouter, reabastecidos periodicamente pelo GAC
- Burst capacity: acumula até 300 segundos de capacidade não utilizada
- Token buckets por partição como defense-in-depth
- RCU: 1 por item ≤4KB (ConsistentRead), 0.5 (EventuallyConsistentRead)
- WCU: 1 por item ≤1KB

### 10. ItemOperationService (Requisito 9)

Executa operações CRUD e queries sobre itens.

- **Padrão GoF**: Command (cada operação como objeto)
- **Interface**:

```java
public class ItemOperationService {
    PutItemResult putItem(PutItemRequest request);
    GetItemResult getItem(GetItemRequest request);
    DeleteItemResult deleteItem(DeleteItemRequest request);
    UpdateItemResult updateItem(UpdateItemRequest request);
    QueryResult query(QueryRequest request);
}
```

- ConditionalWrites (Compare-and-Set) com verificação atômica
- Validação de tamanho: item ≤ 400KB
- Cada operação serializada como Command no log de Paxos

### 11. IndexManager (Requisitos 10, 11)

Gerencia LSIs (síncronos) e GSIs (assíncronos via CDC).

- **Padrão GoF**: Observer (GSI recebe notificações da CDCPipeline)
- **Interface**:

```java
public class IndexManager {
    void createLocalSecondaryIndex(String tableId, LSIDefinition definition);
    void createGlobalSecondaryIndex(String tableId, GSIDefinition definition);
    QueryResult queryIndex(String tableId, String indexName, QueryRequest request);
    void onItemChanged(ItemChangeEvent event);  // LSI sync update
}
```

- LSI: mesma partição, SortKey alternativo, atualização síncrona no WAL, suporta ConsistentRead
- GSI: partições independentes, atualização assíncrona via CDC, apenas EventuallyConsistentRead
- Limites: 5 LSIs/tabela, 20 GSIs/tabela (configuráveis)
- Item collection limit: 10GB por PartitionKey (LSI)

### 12. CDCPipeline & StreamManager (Requisito 12)

Captura mudanças e propaga para GSIs e DynamoDB Streams.

- **Padrão GoF**: Observer (recebe notificações do WritePipeline)
- **Interface**:

```java
public class CDCPipeline {
    void onWriteCommitted(WALEntry entry, PartitionContext context);
    void registerConsumer(CDCConsumer consumer);
}

public class StreamManager {
    StreamDescription describeStream(String streamId);
    ShardIterator getShardIterator(String shardId, IteratorType type);
    GetRecordsResult getRecords(ShardIterator iterator, int limit);
}
```

- StreamRecord: sequenceNumber, eventType (INSERT/MODIFY/REMOVE), chave, imagens anterior/posterior, timestamp
- StreamViewType: KEYS_ONLY, NEW_IMAGE, OLD_IMAGE, NEW_AND_OLD_IMAGES
- Retenção: 24 horas
- Shard split com lineage parent/child em partition split

### 13. AutoAdmin (Requisitos 13, 14)

Subsistema de controle para auto-split, healing e log replicas.

- **Padrão GoF**: Template Method (esqueleto de split/heal/migrate), Strategy (algoritmos de split)
- **Interface**:

```java
public class AutoAdmin {
    void monitorPartitions();
    SplitResult splitPartition(String partitionId, SplitStrategy strategy);
    void addLogReplica(String replicationGroupId);
    void removeLogReplica(String replicationGroupId);
    void healReplicationGroup(String replicationGroupId);
}

public interface SplitStrategy {  // Strategy pattern
    long chooseSplitPoint(PartitionMetrics metrics, KeyDistribution distribution);
}
```

- Split por tamanho (>10GB) e por throughput (>3000 RCU/s ou >1000 WCU/s)
- Split point baseado na distribuição de chaves observada
- Cooldown configurável entre splits (padrão: 5 min)
- LogReplica: WAL-only, adicionada em <30s, máximo 1 por ReplicationGroup
- Template Method: snapshot → copy → cutover → cleanup

### 14. TransactionCoordinator (Requisito 15)

Coordena transações multi-item via protocolo de duas fases.

- **Padrão GoF**: Command (transação como objeto)
- **Interface**:

```java
public class TransactionCoordinator {
    TransactWriteResult transactWriteItems(TransactWriteRequest request);
    TransactGetResult transactGetItems(TransactGetRequest request);
}
```

- Protocolo prepare/commit com timestamp ordering
- Limites: 100 itens/transação, 4MB total
- Metadados de transações in-flight persistidos para recovery
- Abort com motivos por item (TransactionCanceledException)

### 15. Serializers/Parsers (Requisitos 1, 3, 4, 6, 8, 9, 11, 12)

Cada domain object possui um par Serializer/Parser para JSON round-trip.

```java
// Padrão repetido para cada domain object
public class TableDefinitionSerializer {
    String serialize(TableDefinition definition);
}
public class TableDefinitionParser {
    TableDefinition parse(String json);
}
```

Domain objects com serialização: `TableDefinition`, `PartitionMap`, `WALEntry`, `StorageNodeStatus`, `TokenBucketState`, `Item`, `GSIDefinition`, `StreamRecord`.

---

## Data Models

### Core Domain Objects

```mermaid
classDiagram
    class Table {
        -String tableId
        -String accountId
        -String region
        -String tableName
        -KeySchema keySchema
        -ProvisionedThroughput throughput
        -TableStatus status
        -List~LSIDefinition~ localSecondaryIndexes
        -List~GSIDefinition~ globalSecondaryIndexes
        -StreamSpecification streamSpec
        -long createdAt
    }

    class KeySchema {
        -AttributeDefinition partitionKey
        -AttributeDefinition sortKey
    }

    class AttributeDefinition {
        -String attributeName
        -AttributeType attributeType
    }

    class ProvisionedThroughput {
        -long readCapacityUnits
        -long writeCapacityUnits
    }

    class Partition {
        -String partitionId
        -String tableId
        -KeyRange keyRange
        -String replicationGroupId
        -PartitionStatus status
        -long sizeBytes
        -long consumedRCU
        -long consumedWCU
    }

    class KeyRange {
        -long startHash
        -long endHash
    }

    class ReplicationGroup {
        -String groupId
        -String partitionId
        -List~Replica~ replicas
        -String leaderId
        -long mapVersion
    }

    class Replica {
        -String replicaId
        -String storageNodeId
        -String availabilityZone
        -ReplicaRole role
        -ReplicaStatus status
        -long lastCommittedLSN
    }

    class Item {
        -Map~String, AttributeValue~ attributes
        -String partitionKey
        -String sortKey
    }

    class AttributeValue {
        -AttributeType type
        -Object value
    }

    class WALEntry {
        -long lsn
        -String partitionId
        -OperationType operationType
        -String partitionKey
        -String sortKey
        -Map~String, AttributeValue~ item
        -long timestamp
        -String checksum
    }

    Table --> KeySchema
    Table --> ProvisionedThroughput
    KeySchema --> AttributeDefinition
    Table "1" --> "*" Partition
    Partition --> KeyRange
    Partition --> ReplicationGroup
    ReplicationGroup --> "*" Replica
    Item --> "*" AttributeValue
```

### Index Models

```mermaid
classDiagram
    class LSIDefinition {
        -String indexName
        -AttributeDefinition sortKey
        -ProjectionType projectionType
        -List~String~ nonKeyAttributes
    }

    class GSIDefinition {
        -String indexName
        -AttributeDefinition partitionKey
        -AttributeDefinition sortKey
        -ProjectionType projectionType
        -List~String~ nonKeyAttributes
        -ProvisionedThroughput throughput
    }

    class StreamRecord {
        -String sequenceNumber
        -EventType eventType
        -Map~String, AttributeValue~ keys
        -Map~String, AttributeValue~ oldImage
        -Map~String, AttributeValue~ newImage
        -long timestamp
    }

    class StreamShard {
        -String shardId
        -String streamId
        -String parentShardId
        -SequenceNumberRange sequenceRange
        -List~StreamRecord~ records
    }

    class TokenBucketState {
        -String tableId
        -double availableReadTokens
        -double availableWriteTokens
        -double maxReadTokens
        -double maxWriteTokens
        -double readRefillRate
        -double writeRefillRate
        -long lastRefillTimestamp
    }

    class StorageNodeStatus {
        -String nodeId
        -String availabilityZone
        -NodeHealth health
        -long diskUsageBytes
        -long walSizeBytes
        -long lastCheckpointLSN
        -long uptimeMs
    }
```

### Enumerations

```java
enum TableStatus { CREATING, ACTIVE, UPDATING, DELETING }
enum PartitionStatus { ACTIVE, SPLITTING, MIGRATING, UNAVAILABLE }
enum ReplicaRole { LEADER, FOLLOWER, LOG_REPLICA }
enum ReplicaStatus { HEALTHY, UNHEALTHY, BOOTSTRAPPING, DECOMMISSIONING }
enum OperationType { PUT_ITEM, UPDATE_ITEM, DELETE_ITEM }
enum AttributeType { STRING, NUMBER, BINARY }
enum ProjectionType { KEYS_ONLY, INCLUDE, ALL }
enum EventType { INSERT, MODIFY, REMOVE }
enum StreamViewType { KEYS_ONLY, NEW_IMAGE, OLD_IMAGE, NEW_AND_OLD_IMAGES }
enum ConsistencyMode { STRONG, EVENTUAL }
enum NodeHealth { HEALTHY, UNHEALTHY, STARTING, STOPPING }
```

### Repository Interfaces

Seguindo o padrão do framework existente (interface + InMemory implementation):

```java
public interface TableRepository {
    Optional<Table> findByAccountAndName(String accountId, String region, String tableName);
    List<Table> findByAccount(String accountId, String region);
    void save(Table table);
    void delete(String tableId);
}

public interface PartitionRepository {
    List<Partition> findByTableId(String tableId);
    Optional<Partition> findById(String partitionId);
    void save(Partition partition);
    void delete(String partitionId);
}

public interface ReplicationGroupRepository {
    Optional<ReplicationGroup> findById(String groupId);
    void save(ReplicationGroup group);
    void delete(String groupId);
}

public interface StreamRepository {
    void saveRecord(String shardId, StreamRecord record);
    List<StreamRecord> getRecords(String shardId, String afterSequenceNumber, int limit);
    void expireRecordsBefore(long timestamp);
}

public interface TransactionRepository {
    void saveInFlight(TransactionMetadata metadata);
    Optional<TransactionMetadata> findById(String transactionId);
    void delete(String transactionId);
}
```

### GoF Patterns Summary (Requisito 16)

| Padrão | Componente | Propósito |
|--------|-----------|-----------|
| **State** | TableManager | Comportamento por estado do ciclo de vida da tabela |
| **Builder** | TableBuilder | Construção passo a passo de TableDefinition |
| **Abstract Factory** | StorageNodeAdapterFactory | Criação de adaptadores (Grpc vs Mock) |
| **Adapter/Facade** | StorageNodeAdapter | Tradução Control Plane → gRPC StorageNode |
| **Command** | WritePipeline, ItemOperationService, TransactionCoordinator | Operações como objetos no log de Paxos |
| **Observer** | MetadataService, LeaderElectionService, CDCPipeline, StreamManager, MeteringService | Notificação de mudanças |
| **Chain of Responsibility** | RequestRouter via API Gateway | Pipeline de filtros (AuthN, AuthZ, RateLimit, Admission) |
| **Template Method** | AutoAdmin | Esqueleto de split/heal/migrate com sub-etapas customizáveis |
| **Strategy** | AutoAdmin | Algoritmos de split (SizeBased, ThroughputBased) |

