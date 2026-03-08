# Internals do Módulo DynamoDB — `com.mycloud.dynamodb`

> **Documento progressivo**: cada seção assume que o leitor leu as anteriores.
> Escrito em Português (pt-BR). Exemplos de código extraídos da implementação real.

---

## Seção 1: Visão Geral e Contexto

### O problema

Imagine que você precisa armazenar bilhões de registros de usuários, pedidos e eventos — e que qualquer um desses registros precisa ser lido ou escrito em menos de 10 milissegundos, independentemente de quantos outros registros existam. Bancos de dados relacionais tradicionais resolvem esse problema com índices B-Tree em um único servidor, mas chegam a um limite físico: um servidor só tem tanto disco e tanta CPU.

A solução é **particionar** os dados: dividir a coleção em fatias menores (partições) e distribuí-las por dezenas ou centenas de servidores. Cada servidor é responsável por uma fatia do espaço de chaves. Quando você lê ou escreve um item, o sistema descobre qual servidor tem a fatia correta e roteia a requisição diretamente para ele.

Mas particionamento sozinho não basta. Se o servidor que guarda sua fatia cair, você perde os dados. Por isso cada fatia é **replicada** em três servidores em zonas de disponibilidade distintas. E se três servidores guardam a mesma fatia, como garantir que todos concordam sobre o valor mais recente? É aqui que entra o **consenso distribuído**.

Esse é o problema central que o módulo `com.mycloud.dynamodb` resolve: **armazenamento distribuído orientado a itens com particionamento automático, replicação com consenso e controle de admissão por throughput provisionado**.

### A analogia com AWS DynamoDB (arquitetura 2022)

O módulo é inspirado na arquitetura do Amazon DynamoDB descrita publicamente em 2022. Os paralelos são diretos:

| Conceito AWS DynamoDB | Equivalente neste módulo |
|---|---|
| Storage Node | `StorageNodeManager` + container C++ |
| Paxos acceptor | `WritePipeline` + `StorageNodeAdapter` |
| B-Tree por partição | `BTreeStore` no C++ Storage Engine |
| Router | `RequestRouter` |
| Metadata service | `MetadataService` (MemDS) |
| Auto-admin | `AutoAdmin` |
| DynamoDB Streams | `StreamManager` + `CDCPipeline` |

A diferença principal é que este módulo é **educacional e autocontido**: todo o stack roda em processo único (Java Control Plane) mais containers finch (C++ Storage Engine), sem dependências de infraestrutura externa além do Service Discovery e Lock Manager já presentes no projeto.

### A separação Java Control Plane / C++ Storage Engine

Pense no sistema como um **restaurante de dois andares**:

- O **andar de cima** (Java Control Plane) é a recepção e a gerência: recebe pedidos dos clientes, verifica se têm reserva (autenticação/autorização), controla quantos pratos podem ser servidos por hora (GlobalAdmissionControl), decide qual mesa (partição) vai atender cada pedido e coordena o protocolo de consenso entre as réplicas.

- O **andar de baixo** (C++ Storage Engine) é a cozinha: recebe ordens precisas ("coloque este item na B-Tree", "persista esta entrada no WAL"), executa com máxima eficiência e durabilidade, e não sabe nada sobre clientes, autenticação ou throughput.

A comunicação entre os dois andares é feita via **gRPC** usando o contrato definido em `storage_node.proto`. O Java nunca acessa disco diretamente — ele delega tudo ao C++ via `StorageNodeAdapter`.

```
┌─────────────────────────────────────────────────────────────┐
│                   Java Control Plane                        │
│  TableManager  MetadataService  RequestRouter  WritePipeline│
│  ReadPipeline  GlobalAdmissionControl  AutoAdmin  CDC       │
└──────────────────────┬──────────────────────────────────────┘
                       │ gRPC (storage_node.proto)
┌──────────────────────▼──────────────────────────────────────┐
│              C++ Storage Engine (container finch)           │
│  WriteAheadLog  BTreeStore  BufferPool  PageManager         │
│  EncryptionManager  CrashRecoveryManager                    │
└─────────────────────────────────────────────────────────────┘
```

### Diagrama de alto nível dos componentes

```mermaid
graph TB
    subgraph CP["Java Control Plane"]
        TM[TableManager<br/>State Pattern]
        MS[MetadataService<br/>Observer Pattern]
        RR[RequestRouter<br/>Chain of Responsibility]
        GAC[GlobalAdmissionControl<br/>Token Buckets]
        WP[WritePipeline<br/>Multi-Paxos + Command]
        RP[ReadPipeline<br/>ConsistentRead / Eventual]
        LES[LeaderElectionService<br/>Observer Pattern]
        IM[IndexManager<br/>LSI/GSI]
        CDC[CDCPipeline<br/>Observer Pattern]
        SM[StreamManager<br/>DynamoDB Streams]
        AA[AutoAdmin<br/>Template Method + Strategy]
        TC[TransactionCoordinator<br/>2PC + Command]
        SNM[StorageNodeManager<br/>Facade]
    end

    subgraph SE["C++ Storage Engine (finch)"]
        WAL[WriteAheadLog<br/>WAL + CRC32 + AES-256-GCM]
        BT[BTreeStore<br/>B-Tree persistida]
        BP[BufferPool<br/>Cache LRU]
        PM[PageManager<br/>PageFile 4096 bytes]
        EM[EncryptionManager<br/>AES-256-GCM]
        CRM[CrashRecoveryManager<br/>Checkpoint + Replay]
    end

    RR --> GAC
    RR --> MS
    RR --> WP
    RR --> RP
    WP --> CDC
    CDC --> IM
    CDC --> SM
    WP -->|gRPC AppendWAL| WAL
    RP -->|gRPC GetItem/RangeScan| BT
    WAL --> EM
    WAL --> BT
    BT --> BP
    BP --> PM
    CRM --> WAL
    CRM --> BT
    TM --> MS
    LES --> MS
    AA --> SNM
    SNM -->|finch RunInstances| SE
```

### Os 9 padrões GoF utilizados

| Padrão | Componente | Papel |
|---|---|---|
| **State** | `TableStateHandler` | Encapsula comportamento por estado do ciclo de vida da tabela (CREATING → ACTIVE → UPDATING → DELETING) |
| **Builder** | `TableBuilder` | Constrói `Table` passo a passo com validação de campos obrigatórios |
| **Abstract Factory** | `StorageNodeAdapterFactory` | Cria adaptadores gRPC (produção) ou Mock (testes) sem expor a implementação |
| **Adapter/Facade** | `GrpcStorageNodeAdapter` | Traduz chamadas Java em RPCs gRPC para o C++ Storage Engine |
| **Command** | `WriteCommand` / `WALEntry` | Encapsula cada operação de escrita como objeto persistível no log de Paxos |
| **Observer** | `MetadataService`, `LeaderElectionService`, `CDCPipeline` | Notifica componentes de mudanças sem acoplamento direto |
| **Chain of Responsibility** | API Gateway (filtros AuthN → AuthZ → RateLimit → GAC) | Cada filtro decide processar ou passar adiante a requisição |
| **Template Method** | `AutoAdmin.splitPartition` | Define o esqueleto do algoritmo de split (snapshot → copy → cutover → cleanup) com etapas customizáveis |
| **Strategy** | `SplitStrategy` (`SizeBasedSplitStrategy`, `ThroughputBasedSplitStrategy`) | Algoritmos intercambiáveis para decidir quando e onde dividir uma partição |

### Por que Multi-Paxos e não Raft ou Dynamo leaderless?

Três abordagens comuns para consenso distribuído em sistemas de armazenamento:

**Dynamo leaderless (2007)**: qualquer réplica aceita escritas; conflitos são resolvidos por vector clocks ou last-write-wins. Maximiza disponibilidade mas complica a semântica de leitura — o cliente pode receber valores conflitantes e precisa resolvê-los.

**Raft**: protocolo de consenso com líder eleito, mais fácil de entender e implementar que Paxos clássico. Garante ordenação total e consistência forte. Amplamente usado (etcd, CockroachDB).

**Multi-Paxos**: protocolo de consenso com líder estável que otimiza o caso comum (sem falhas) eliminando a fase de Prepare para entradas consecutivas. É o que o DynamoDB original usa para replicação do WAL.

Este módulo usa **Multi-Paxos** pelas seguintes razões:

1. **Ordenação total via LSN**: cada entrada no WAL recebe um LSN monotonicamente crescente. Todas as réplicas aplicam operações na mesma ordem de LSN, garantindo consistência forte sem resolução de conflitos no cliente.

2. **Quorum 2/3**: com 3 réplicas em AZs distintas, o sistema tolera a falha de 1 réplica sem interrupção de serviço. Escritas completam assim que 2 réplicas confirmam (quorum).

3. **Líder com lease**: o líder serve leituras fortemente consistentes sem consultar as outras réplicas, porque o lease garante que nenhum outro líder foi eleito enquanto o lease é válido.

4. **Implicação para consistência**: escritas são linearizáveis (o cliente só recebe confirmação após quorum). Leituras podem ser fortemente consistentes (via líder com lease válido) ou eventualmente consistentes (via qualquer réplica saudável, com possível staleness).

---

## Seção 2: Conceitos Fundamentais — Tabelas, Itens e Particionamento

Antes de entrar nos fluxos de operação, precisamos dominar o vocabulário. As entidades de domínio são os **substantivos** do sistema.

```
Table → Partitions → ReplicationGroups → Replicas → StorageNodes
  └── Items (identificados por PartitionKey + SortKey opcional)
```

### 2.1 `Table` — A Coleção de Itens

#### Analogia

Uma `Table` é como uma **pasta de arquivo** com um índice. A pasta tem um nome único, define como os documentos são organizados (a chave primária) e tem uma capacidade máxima de documentos por hora que podem ser inseridos ou lidos (throughput provisionado).

#### O modelo Java comentado

```java
public class Table {
    private final String tableId;          // "tbl-abc123" — ID interno único
    private final String accountId;        // "tenant-xyz" — quem é o dono
    private final String region;           // "us-east-1" — onde está provisionada
    private final String tableName;        // "Pedidos" — nome visível ao usuário
    private final KeySchema keySchema;     // define PartitionKey e SortKey opcional
    private final ProvisionedThroughput throughput; // RCU e WCU por segundo
    private final TableStatus status;      // CREATING → ACTIVE → UPDATING → DELETING
    private final List<LSIDefinition> localSecondaryIndexes;  // até 5 LSIs
    private final List<GSIDefinition> globalSecondaryIndexes; // até 20 GSIs
    private final StreamSpecification streamSpec; // null se streams desabilitados
    private final long createdAt;          // timestamp epoch em ms
}
```

O `KeySchema` define a estrutura da chave primária:

```java
public class KeySchema {
    private final AttributeDefinition partitionKey; // obrigatório
    private final AttributeDefinition sortKey;      // nullable — tabela simples ou composta
}
```

Uma tabela **simples** tem apenas `partitionKey` (ex: `userId`). Uma tabela **composta** tem `partitionKey + sortKey` (ex: `userId + timestamp`), permitindo múltiplos itens por usuário ordenados por tempo.

### 2.2 `Item` — A Unidade Atômica de Dados

#### Analogia

Um `Item` é um **documento** dentro da pasta. Cada documento é identificado univocamente pela chave primária e pode ter qualquer conjunto de atributos — não há schema fixo além das chaves.

```java
public class Item {
    public static final int MAX_SIZE_BYTES = 400 * 1024; // limite de 400 KB por item

    private final String partitionKey;  // valor da PartitionKey (ex: "user-42")
    private final String sortKey;       // nullable (ex: "2024-01-15T10:30:00")
    private final Map<String, AttributeValue> attributes; // atributos livres
}
```

Cada `AttributeValue` tem um tipo e um valor:

```java
public class AttributeValue {
    private final AttributeType type;  // STRING, NUMBER, BINARY
    private final Object value;        // String para STRING e NUMBER; byte[] para BINARY
}
```

> **Por que NUMBER é armazenado como String?** Para preservar precisão arbitrária sem perda de dígitos significativos. O número `123456789012345678901234567890` não cabe em um `long` Java nem em um `double`. Armazenando como texto, o sistema preserva o valor exato e delega a interpretação numérica ao cliente.

### 2.3 `Partition` — A Unidade de Escala

#### Analogia

Uma `Partition` é uma **gaveta** dentro da pasta. Cada gaveta guarda documentos cujas chaves caem em um intervalo específico do espaço de hash. Quando a gaveta fica cheia (>10 GB) ou muito movimentada (>3000 RCU/s), o AutoAdmin divide a gaveta em duas.

```java
public class Partition {
    private final String partitionId;        // "partition-abc" — ID único
    private final String tableId;            // qual tabela pertence
    private final KeyRange keyRange;         // [startHash, endHash] — faixa de hashes coberta
    private final String replicationGroupId; // qual grupo de réplicas guarda esta partição
    private final PartitionStatus status;    // ACTIVE, SPLITTING, UNAVAILABLE
    private final long sizeBytes;            // tamanho atual em bytes
    private final long consumedRCU;          // RCU consumidas no último período
    private final long consumedWCU;          // WCU consumidas no último período
}
```

#### Hash partitioning: como a PartitionKey determina a partição

Quando você faz `PutItem` com `partitionKey = "user-42"`, o sistema precisa saber qual partição vai guardar esse item. O processo é:

```
1. hash = Math.abs("user-42".hashCode())
   → ex: hash = 3847291056

2. MetadataService.lookupPartition(tableId, hash)
   → TreeMap.floorEntry(3847291056)
   → retorna a partição cujo keyRange.startHash é o maior valor ≤ 3847291056
```

O `KeyRange` define os limites:

```java
public class KeyRange {
    private final long startHash; // inclusive
    private final long endHash;   // inclusive
}
```

Exemplo com 3 partições cobrindo o espaço de hash `[0, Long.MAX_VALUE]`:

```
Partição P1: [0,          3_000_000_000]  → itens com hash ≤ 3B
Partição P2: [3_000_000_001, 6_000_000_000]  → itens com hash entre 3B e 6B
Partição P3: [6_000_000_001, Long.MAX_VALUE]  → itens com hash > 6B
```

### 2.4 `ReplicationGroup` e `Replica` — A Tríade de Durabilidade

#### Analogia

Um `ReplicationGroup` é uma **equipe de três funcionários** que guardam cópias idênticas da mesma gaveta em andares diferentes do prédio (zonas de disponibilidade). Se um funcionário adoecer, os outros dois continuam atendendo. O **líder** da equipe é quem recebe os pedidos de escrita e coordena a replicação.

```java
public class ReplicationGroup {
    private final String groupId;      // "rg-xyz" — ID único
    private final String partitionId;  // qual partição este grupo replica
    private final List<Replica> replicas; // normalmente 3 réplicas em AZs distintas
    private final String leaderId;     // replicaId do líder atual (nullable antes da eleição)
    private final long mapVersion;     // versão do PartitionMap — incrementada a cada mudança
}

public class Replica {
    private final String replicaId;        // "replica-001"
    private final String storageNodeId;    // ID do container C++ que hospeda esta réplica
    private final String availabilityZone; // "az-1", "az-2", "az-3"
    private final ReplicaRole role;        // LEADER, FOLLOWER, LOG_REPLICA
    private final ReplicaStatus status;    // HEALTHY, UNHEALTHY, BOOTSTRAPPING
    private final long lastCommittedLSN;   // último LSN confirmado — usado na eleição de líder
}
```

### 2.5 Diagrama: Table → Partitions → ReplicationGroups → Replicas → StorageNodes

```mermaid
erDiagram
    Table {
        string tableId PK
        string tableName
        string keySchema
        string status
    }
    Partition {
        string partitionId PK
        string tableId FK
        long startHash
        long endHash
        string replicationGroupId FK
    }
    ReplicationGroup {
        string groupId PK
        string partitionId FK
        string leaderId
        long mapVersion
    }
    Replica {
        string replicaId PK
        string groupId FK
        string storageNodeId FK
        string availabilityZone
        string role
        long lastCommittedLSN
    }
    StorageNode {
        string nodeId PK
        string host
        int port
        string availabilityZone
    }

    Table ||--o{ Partition : "dividida em"
    Partition ||--|| ReplicationGroup : "replicada por"
    ReplicationGroup ||--|{ Replica : "composta de"
    Replica }o--|| StorageNode : "hospedada em"
```

### 2.6 Ciclo de vida de uma tabela e o padrão State (GoF)

Uma tabela passa por quatro estados ao longo de sua vida:

```
CREATING → ACTIVE → UPDATING → ACTIVE
                 ↘
               DELETING → (removida)
```

O padrão **State** (GoF) encapsula o comportamento permitido em cada estado. Em vez de um `switch` gigante em `TableManager`, cada estado tem seu próprio handler:

```java
// Interface do padrão State
public interface TableStateHandler {
    TableStatus getStatus();
    Table onEnter(Table table);    // ações ao entrar no estado
    Table onDescribe(Table table); // DescribeTable
    Table onDelete(Table table);   // DeleteTable — valida e transiciona para DELETING
    Table onUpdate(Table table);   // UpdateTable — valida e transiciona para UPDATING
}
```

Implementações concretas:

| Handler | Estado | Comportamento de `onDelete` |
|---|---|---|
| `CreatingStateHandler` | CREATING | Provisiona partições e ReplicationGroups |
| `ActiveStateHandler` | ACTIVE | Permite delete e update |
| `UpdatingStateHandler` | UPDATING | Rejeita delete (tabela em atualização) |
| `DeletingStateHandler` | DELETING | Libera partições, ReplicationGroups e entradas do MetadataService |

O `TableManager` mantém um `EnumMap<TableStatus, TableStateHandler>` e delega para o handler correto:

```java
// TableManager.java — delegação via State pattern
private final Map<TableStatus, TableStateHandler> handlers;

public void deleteTable(String accountId, String region, String tableName) {
    Table table = findTableOrThrow(accountId, region, tableName);
    TableStateHandler currentHandler = handlers.get(table.getStatus());
    table = currentHandler.onDelete(table); // valida estado e retorna com DELETING
    tableRepository.save(table);
    handlers.get(TableStatus.DELETING).onEnter(table); // libera recursos
    tableRepository.delete(table.getTableId());
}
```

---

## Seção 3: TableManager — Ciclo de Vida de Tabelas

### O padrão State na prática

Imagine um semáforo: ele tem estados (vermelho, amarelo, verde) e cada estado define quais ações são permitidas (parar, preparar, avançar). Você não precisa de um `if (cor == VERMELHO) { ... } else if (cor == AMARELO) { ... }` em cada lugar do código — o próprio estado sabe o que fazer.

O `TableManager` usa exatamente essa lógica. Cada estado da tabela tem um `TableStateHandler` que encapsula as regras daquele estado. O `TableManager` apenas delega para o handler correto.

### 3.1 Fluxo completo de `CreateTable`

```
Cliente → CreateTableRequest
    ↓
1. validateTableName()          — 3-255 chars, [a-zA-Z0-9._-]
    ↓
2. tableRepository.findByAccountAndName()  — verifica unicidade
    ↓
3. TableBuilder.build()         — constrói Table em estado CREATING
    ↓
4. handlers[CREATING].onEnter() — provisiona Partition + ReplicationGroup
    ↓
5. withStatus(ACTIVE)           — transiciona para ACTIVE
    ↓
6. handlers[ACTIVE].onEnter()   — no-op (estado ativo não precisa de ações)
    ↓
7. registerPartitionsInMetadata() — registra no MetadataService (notifica Observers)
    ↓
8. indexManager.createLocalSecondaryIndex() / createGlobalSecondaryIndex()
    ↓
9. toDescription(table)         — retorna TableDescription ao cliente
```

O `CreatingStateHandler` provisiona uma partição inicial cobrindo todo o espaço de hash `[0, Long.MAX_VALUE]` e um `ReplicationGroup` com 3 réplicas placeholder:

```java
// CreatingStateHandler.java — provisiona partição e grupo de replicação
@Override
public Table onEnter(Table table) {
    // Cria partição inicial cobrindo todo o key-range
    Partition partition = new Partition(
        generateId(), table.getTableId(),
        new KeyRange(0L, Long.MAX_VALUE),
        generateGroupId(), PartitionStatus.ACTIVE, 0L, 0L, 0L);
    partitionRepository.save(partition);

    // Cria ReplicationGroup com 3 réplicas em AZs distintas
    ReplicationGroup group = new ReplicationGroup(
        partition.getReplicationGroupId(), partition.getPartitionId(),
        List.of(replica("az-1"), replica("az-2"), replica("az-3")),
        null, 1L);
    replicationGroupRepository.save(group);
    return table;
}
```

### 3.2 Fluxo de `DeleteTable`

```
Cliente → DeleteTable(tableName)
    ↓
1. findTableOrThrow()           — lança ResourceNotFoundException se não existir
    ↓
2. handlers[ACTIVE].onDelete()  — valida que está em ACTIVE, retorna com DELETING
   (handlers[CREATING/UPDATING].onDelete() lança ValidationException)
    ↓
3. tableRepository.save(table)  — persiste estado DELETING
    ↓
4. handlers[DELETING].onEnter() — libera partições, ReplicationGroups e MetadataService
    ↓
5. tableRepository.delete()     — remove o registro da tabela
```

O `DeletingStateHandler` remove todas as partições do `MetadataService` (o que notifica os `RequestRouters` via Observer para invalidar seus caches) e depois deleta os registros dos repositórios:

```java
// DeletingStateHandler.java — limpeza de recursos
@Override
public Table onEnter(Table table) {
    List<Partition> partitions = partitionRepository.findByTableId(table.getTableId());
    for (Partition partition : partitions) {
        // Remove do MetadataService → notifica Observers (RequestRouters invalidam cache)
        metadataService.updatePartitionMap(table.getTableId(),
            new PartitionMapUpdate(partition.getPartitionId(),
                partition.getKeyRange().getStartHash(),
                null, PartitionMapUpdate.UpdateType.REMOVE));

        // Remove ReplicationGroup e Partition dos repositórios
        replicationGroupRepository.delete(partition.getReplicationGroupId());
        partitionRepository.delete(partition.getPartitionId());
    }
    return table;
}
```

### 3.3 Integração com o API Gateway via Chain of Responsibility

Antes de chegar ao `TableManager`, toda requisição passa por uma cadeia de filtros no API Gateway. O padrão **Chain of Responsibility** (GoF) encadeia handlers onde cada um pode processar ou passar adiante:

```
Requisição HTTP
    ↓
AuthenticationFilter   — verifica JWT/credenciais
    ↓
AuthorizationFilter    — verifica permissões IAM (dynamodb:CreateTable)
    ↓
RateLimitFilter        — limita requisições por segundo por conta
    ↓
DynamoDBAdmissionFilter — verifica tokens GAC para operações de item
    ↓
TableManager / RequestRouter
```

O `DynamoDBAdmissionFilter` é o ponto de integração entre o API Gateway e o `GlobalAdmissionControl`:

```java
// DynamoDBAdmissionFilter.java — integração GAC no pipeline de filtros
public class DynamoDBAdmissionFilter {
    private final GlobalAdmissionControl gac;

    public FilterResult filter(AuthenticatedOperation operation) {
        CapacityUnit unit = isWrite(operation) ? WRITE_CAPACITY_UNIT : READ_CAPACITY_UNIT;
        if (!gac.tryConsume(operation.getTableId(), unit, 1.0)) {
            throw new ProvisionedThroughputExceededException(operation.getTableId());
        }
        return FilterResult.PASS;
    }
}
```

### 3.4 O padrão Builder para `TableDefinition`

O `TableBuilder` implementa o padrão **Builder** (GoF): constrói um objeto complexo passo a passo, validando campos obrigatórios apenas no `build()`:

```java
// Uso do TableBuilder — fluent API
Table table = new TableBuilder()
    .accountId("tenant-xyz")
    .region("us-east-1")
    .tableName("Pedidos")
    .keySchema(
        new AttributeDefinition("pedidoId", AttributeType.STRING),
        new AttributeDefinition("timestamp", AttributeType.NUMBER))
    .throughput(1000L, 500L)  // 1000 RCU, 500 WCU
    .addLSI(new LSIDefinition("PorData",
        new AttributeDefinition("data", AttributeType.STRING),
        ProjectionType.ALL, List.of()))
    .addGSI(new GSIDefinition("PorStatus",
        new AttributeDefinition("status", AttributeType.STRING),
        new AttributeDefinition("timestamp", AttributeType.NUMBER),
        ProjectionType.INCLUDE, List.of("valor", "cliente"),
        new ProvisionedThroughput(200L, 100L)))
    .streamSpec(new StreamSpecification(true, StreamViewType.NEW_AND_OLD_IMAGES))
    .build(); // lança IllegalStateException se tableName, keySchema ou throughput for null
```

### 3.5 Exemplo completo: criando uma tabela com LSI e GSI

```java
// Cenário: tabela de pedidos com LSI por data e GSI por status do cliente
CreateTableRequest request = new CreateTableRequest(
    "tenant-xyz",
    "us-east-1",
    "Pedidos",
    new KeySchema(
        new AttributeDefinition("pedidoId", AttributeType.STRING),
        new AttributeDefinition("timestamp", AttributeType.NUMBER)),
    new ProvisionedThroughput(1000L, 500L),
    List.of(
        // LSI: mesma PartitionKey (pedidoId), SortKey alternativo (data)
        new LSIDefinition("PorData",
            new AttributeDefinition("data", AttributeType.STRING),
            ProjectionType.ALL, List.of())
    ),
    List.of(
        // GSI: PartitionKey independente (clienteId), SortKey (timestamp)
        new GSIDefinition("PorCliente",
            new AttributeDefinition("clienteId", AttributeType.STRING),
            new AttributeDefinition("timestamp", AttributeType.NUMBER),
            ProjectionType.INCLUDE, List.of("valor", "status"),
            new ProvisionedThroughput(200L, 100L))
    ),
    new StreamSpecification(true, StreamViewType.NEW_AND_OLD_IMAGES)
);

TableDescription desc = tableManager.createTable(request);
// desc.getStatus() == TableStatus.ACTIVE
// desc.getPartitionCount() == 1 (partição inicial cobrindo todo o key-range)
```

---

## Seção 4: MetadataService (MemDS) — Roteamento O(log N)

### O problema que o MetadataService resolve

Sem o `MetadataService`, cada `RequestRouter` precisaria perguntar a todos os storage nodes "você tem a partição para a chave X?" a cada requisição — um broadcast que escala pessimamente com o número de partições e servidores.

O `MetadataService` resolve isso mantendo um **mapa em memória** que associa faixas de hash a `PartitionInfo` (que inclui o `ReplicationGroup` e o líder atual). Qualquer `RequestRouter` pode resolver a partição correta em **O(log N)** com uma única consulta local ao seu cache, que é mantido sincronizado via Observer.

### O padrão Observer (GoF)

Imagine uma **lista de e-mail de notificações**: quando o mapa de partições muda (nova partição criada, split, failover), o `MetadataService` envia uma notificação para todos os assinantes. Cada `RequestRouter` é um assinante que, ao receber a notificação, invalida seu cache local para aquela tabela.

```java
// Interface Observer
public interface PartitionMapObserver {
    void onPartitionMapChanged(PartitionMapChangeEvent event);
}

// PartitionMapChangeEvent carrega o que mudou
public class PartitionMapChangeEvent {
    private final String tableId;      // qual tabela foi afetada
    private final String partitionId;  // qual partição mudou
    private final String updateType;   // "ADD", "UPDATE" ou "REMOVE"
    private final long newVersion;     // nova versão do mapa
}
```

O `RequestRouter` implementa `PartitionMapObserver` e se registra no `MetadataService` na construção:

```java
// RequestRouter.java — implementa Observer e invalida cache proativamente
public class RequestRouter implements PartitionMapObserver {

    @Override
    public void onPartitionMapChanged(PartitionMapChangeEvent event) {
        // Remove todas as entradas de cache para a tabela afetada
        String prefix = event.getTableId() + ":";
        partitionCache.keySet().removeIf(key -> key.startsWith(prefix));
        cacheVersions.remove(event.getTableId());
    }
}
```

### 4.1 A estrutura do PartitionMap como TreeMap

O `MetadataService` mantém um `TreeMap<Long, PartitionInfo>` por tabela, onde a chave é o `keyRangeStart` de cada partição:

```java
// MetadataService.java — estrutura interna
// Outer key: tableId; inner TreeMap key: keyRangeStart → PartitionInfo
private final ConcurrentHashMap<String, TreeMap<Long, PartitionInfo>> partitionMaps;
```

A operação `floorEntry(hash)` do `TreeMap` retorna a entrada cuja chave é o maior valor ≤ `hash` — exatamente a partição que cobre aquele hash:

```java
// MetadataService.java — lookup O(log N)
public PartitionInfo lookupPartition(String tableId, long partitionKeyHash) {
    TreeMap<Long, PartitionInfo> map = partitionMaps.get(tableId);
    synchronized (map) {
        Map.Entry<Long, PartitionInfo> entry = map.floorEntry(partitionKeyHash);
        if (entry == null) {
            throw new ResourceNotFoundException("No partition covers hash " + partitionKeyHash);
        }
        return entry.getValue();
    }
}
```

**Exemplo numérico** com 3 partições:

```
TreeMap:
  0L           → PartitionInfo(P1, keyRange=[0, 3_000_000_000])
  3_000_000_001L → PartitionInfo(P2, keyRange=[3B+1, 6_000_000_000])
  6_000_000_001L → PartitionInfo(P3, keyRange=[6B+1, Long.MAX_VALUE])

Consulta: floorEntry(3_847_291_056)
  → maior chave ≤ 3_847_291_056 é 3_000_000_001
  → retorna PartitionInfo(P2) ✓
```

### 4.2 Ciclo de vida de um mapeamento

| Evento | Operação no PartitionMap | Quem dispara |
|---|---|---|
| `CreateTable` | `ADD` — insere partição inicial `[0, Long.MAX_VALUE]` | `TableManager.registerPartitionsInMetadata()` |
| Partition split | `REMOVE` parent + `ADD` child1 + `ADD` child2 | `AutoAdmin.splitPartition()` |
| Failover (novo líder) | `UPDATE` — atualiza `leaderId` na `PartitionInfo` | `LeaderElectionService` via `AutoAdmin.updateMetadataServiceForGroup()` |
| `DeleteTable` | `REMOVE` — remove todas as partições da tabela | `DeletingStateHandler.onEnter()` |

Cada operação incrementa a versão do mapa e notifica todos os observers:

```java
// MetadataService.java — atualização atômica com notificação
public void updatePartitionMap(String tableId, PartitionMapUpdate update) {
    TreeMap<Long, PartitionInfo> map = partitionMaps.computeIfAbsent(
        tableId, id -> new TreeMap<>());

    long newVersion;
    synchronized (map) {
        switch (update.getUpdateType()) {
            case ADD, UPDATE -> map.put(update.getKeyRangeStart(), update.getPartitionInfo());
            case REMOVE      -> map.remove(update.getKeyRangeStart());
        }
        newVersion = versions.merge(tableId, 1L, Long::sum); // incrementa versão
    }

    // Notifica todos os RequestRouters registrados
    notifyObservers(new PartitionMapChangeEvent(
        tableId, update.getPartitionId(), update.getUpdateType().name(), newVersion));
}
```

### 4.3 Adicionando um PartitionMapObserver

Qualquer componente que precise reagir a mudanças no mapa de partições pode se registrar:

```java
// Exemplo: componente customizado que monitora mudanças
public class PartitionMonitor implements PartitionMapObserver {
    @Override
    public void onPartitionMapChanged(PartitionMapChangeEvent event) {
        System.out.println("Partição " + event.getPartitionId()
            + " da tabela " + event.getTableId()
            + " foi " + event.getUpdateType()
            + " (versão " + event.getNewVersion() + ")");
    }
}

// Registro no MetadataService
metadataService.registerObserver(new PartitionMonitor());
```

### 4.4 Versionamento do PartitionMap

Cada tabela tem uma versão monotonicamente crescente do seu `PartitionMap`. O `RequestRouter` armazena a versão junto com cada entrada de cache:

```java
// RequestRouter.java — cache com versão
private final ConcurrentHashMap<String, PartitionInfo> partitionCache;
private final ConcurrentHashMap<String, Long> cacheVersions; // tableId → versão

// Em cache miss: popula cache e registra versão atual
PartitionInfo info = metadataService.lookupPartition(tableId, hash);
partitionCache.put(cacheKey, info);
cacheVersions.put(tableId, metadataService.getVersion(tableId));
```

Um thread de background verifica periodicamente (a cada 30s) se a versão em cache está desatualizada e evicta entradas stale:

```java
// RequestRouter.java — evicção periódica de entradas stale
private void evictStaleEntries() {
    for (Map.Entry<String, Long> entry : cacheVersions.entrySet()) {
        String tableId = entry.getKey();
        long cachedVersion = entry.getValue();
        long currentVersion = metadataService.getVersion(tableId);
        if (currentVersion > cachedVersion) {
            // Versão desatualizada — remove todas as entradas desta tabela
            String prefix = tableId + ":";
            partitionCache.keySet().removeIf(k -> k.startsWith(prefix));
            cacheVersions.remove(tableId);
        }
    }
}
```

O versionamento garante que mesmo sem a notificação proativa do Observer (ex: em caso de falha temporária de comunicação), o cache será eventualmente invalidado pelo thread de background.

---

## Seção 5: RequestRouter e GlobalAdmissionControl (GAC)

### 5.1 Fluxo completo de uma requisição PutItem

```mermaid
sequenceDiagram
    participant C as Cliente
    participant GW as API Gateway<br/>(Chain of Responsibility)
    participant RR as RequestRouter
    participant GAC as GlobalAdmissionControl
    participant MS as MetadataService
    participant IOS as ItemOperationService
    participant WP as WritePipeline
    participant SN as StorageNode C++<br/>(líder)

    C->>GW: PutItem(tableId, partitionKey, item)
    GW->>GW: AuthenticationFilter — verifica JWT
    GW->>GW: AuthorizationFilter — verifica dynamodb:PutItem
    GW->>RR: route(PutItemRequest)
    RR->>GAC: tryConsume(tableId, WRITE_CAPACITY_UNIT, 1.0)
    GAC-->>RR: true (tokens disponíveis)
    RR->>MS: lookupPartition(tableId, hash(partitionKey))
    MS-->>RR: PartitionInfo(líder=replica-001)
    RR->>IOS: putItem(request)
    IOS->>WP: execute(PutItemCommand, partitionContext)
    WP->>SN: AppendWAL(entry, lsn=42) [réplica 1]
    WP->>SN: AppendWAL(entry, lsn=42) [réplica 2]
    WP->>SN: AppendWAL(entry, lsn=42) [réplica 3]
    Note over WP: quorum = 2/3 ACKs recebidos
    WP->>SN: PutItem(partitionKey, sortKey, item) [líder]
    SN-->>WP: OK
    WP-->>IOS: WriteResult(lsn=42, acks=3)
    IOS-->>RR: PutItemResult
    RR-->>C: 200 OK
```

### 5.2 Cache local do PartitionMap no RequestRouter

O `RequestRouter` mantém um `ConcurrentHashMap` local para evitar consultas ao `MetadataService` a cada requisição. A chave do cache é `tableId:hash`:

```java
// RequestRouter.java — resolução de partição com cache
private PartitionInfo resolvePartition(DynamoDBOperation operation) {
    long hash = Math.abs(operation.getPartitionKey().hashCode());
    String cacheKey = operation.getTableId() + ":" + hash;

    // Cache hit — retorna imediatamente sem consultar MetadataService
    PartitionInfo cached = partitionCache.get(cacheKey);
    if (cached != null) {
        return cached;
    }

    // Cache miss — consulta MetadataService e popula cache
    PartitionInfo info = metadataService.lookupPartition(operation.getTableId(), hash);
    partitionCache.put(cacheKey, info);
    cacheVersions.put(operation.getTableId(), metadataService.getVersion(operation.getTableId()));
    return info;
}
```

Três mecanismos mantêm o cache consistente:

1. **Invalidação proativa via Observer**: quando o `MetadataService` notifica uma mudança, o `RequestRouter` remove imediatamente todas as entradas da tabela afetada.
2. **Evicção periódica**: thread de background a cada 30s compara versões e evicta entradas stale.
3. **Cache miss**: se a entrada não existe, consulta o `MetadataService` e repopula.

### 5.3 Chain of Responsibility no API Gateway

O padrão **Chain of Responsibility** (GoF) encadeia filtros onde cada um pode processar ou passar adiante. A analogia é uma **fila de segurança no aeroporto**: cada checkpoint verifica um aspecto diferente (passaporte, bagagem, metal detector) e só deixa passar quem passou em todos.

```
Requisição
    ↓
[AuthenticationFilter]  → verifica JWT, extrai Principal
    ↓ (se autenticado)
[AuthorizationFilter]   → verifica permissão IAM via PolicyEnforcementPoint
    ↓ (se autorizado)
[RateLimitFilter]       → limita req/s por conta (token bucket global)
    ↓ (se não throttled)
[DynamoDBAdmissionFilter] → verifica RCU/WCU via GlobalAdmissionControl
    ↓ (se admitido)
RequestRouter / TableManager
```

Cada filtro lança uma exceção específica se rejeitar a requisição:
- `AuthenticationException` → HTTP 401
- `AccessDeniedException` → HTTP 403
- `RateLimitExceededException` → HTTP 429
- `ProvisionedThroughputExceededException` → HTTP 429

### 5.4 Token buckets do GAC: central + local, burst de 300s

O `GlobalAdmissionControl` mantém dois `TokenBucket` por tabela — um para RCU e um para WCU:

```java
// GlobalAdmissionControl.java — buckets por tabela
private final ConcurrentHashMap<String, TokenBucket> readBuckets;
private final ConcurrentHashMap<String, TokenBucket> writeBuckets;

public void initTable(String tableId, ProvisionedThroughput throughput) {
    readBuckets.put(tableId,  new TokenBucket(throughput.getReadCapacityUnits()));
    writeBuckets.put(tableId, new TokenBucket(throughput.getWriteCapacityUnits()));
}
```

O `TokenBucket` acumula tokens ao longo do tempo com uma janela de burst de **300 segundos** (5 minutos):

```java
// TokenBucket.java — burst capacity de 300s
public TokenBucket(double maxTokensPerSecond) {
    this.maxTokensPerSecond = maxTokensPerSecond;
    this.maxTokens = maxTokensPerSecond * 300; // burst window = 300s
    this.currentTokens = maxTokens;            // começa cheio
}
```

Isso significa que uma tabela com 100 WCU pode acumular até `100 × 300 = 30.000` tokens em repouso e absorver um burst de 30.000 escritas instantâneas antes de começar a throttle.

O consumo é feito com `refillBasedOnTime` antes de `tryConsume`:

```java
// GlobalAdmissionControl.java — consumo com refill baseado em tempo
public boolean tryConsume(String tableId, CapacityUnit unit, double amount) {
    TokenBucket bucket = bucketFor(tableId, unit);
    bucket.refillBasedOnTime(System.currentTimeMillis()); // adiciona tokens pelo tempo decorrido
    boolean granted = bucket.tryConsume(amount);
    if (granted) metricsCollector.recordRequest(METRICS_SERVICE);
    else         metricsCollector.recordError(METRICS_SERVICE, 429);
    return granted;
}
```

### 5.5 Cálculo de RCU/WCU

| Operação | Custo | Regra |
|---|---|---|
| ConsistentRead (item ≤ 4 KB) | 1 RCU | `ceil(max(1, sizeBytes) / 4096)` |
| ConsistentRead (item > 4 KB) | `ceil(size/4096)` RCU | Ex: 9 KB → 3 RCU |
| EventuallyConsistentRead | 0.5 RCU | Metade do custo de ConsistentRead |
| Write (item ≤ 1 KB) | 1 WCU | `ceil(max(1, sizeBytes) / 1024)` |
| Write (item > 1 KB) | `ceil(size/1024)` WCU | Ex: 3.5 KB → 4 WCU |

```java
// GlobalAdmissionControl.java — cálculo de custo
public double calculateReadCost(int itemSizeBytes, ConsistencyMode mode) {
    double blocks = Math.ceil(Math.max(1, itemSizeBytes) / (double) 4096);
    return mode == ConsistencyMode.STRONG ? blocks : blocks * 0.5;
}

public double calculateWriteCost(int itemSizeBytes) {
    return Math.ceil(Math.max(1, itemSizeBytes) / (double) 1024);
}
```

### 5.6 Roteamento: writes/ConsistentReads vs EventuallyConsistentReads

```java
// RequestRouter.java — regras de roteamento
private OperationResult dispatch(DynamoDBOperation operation, PartitionInfo partition) {
    // Writes → sempre para o líder (garantia de ordenação total)
    if (operation instanceof PutItemRequest req) {
        return OperationResult.success(itemOperationService.putItem(req));
    }
    if (operation instanceof GetItemRequest req) {
        if (!req.isConsistentRead()) {
            // EventuallyConsistentRead → qualquer réplica saudável (round-robin)
            selectHealthyReplica(partition, operation.getTableId());
        }
        // ConsistentRead → líder (implícito: ReadPipeline verifica lease)
        return OperationResult.success(itemOperationService.getItem(req));
    }
    if (operation instanceof QueryRequest req) {
        // Queries são eventually consistent por padrão → qualquer réplica
        selectHealthyReplica(partition, operation.getTableId());
        return OperationResult.success(itemOperationService.query(req));
    }
    // ...
}
```

A seleção de réplica para leituras eventuais usa round-robin com um contador atômico por tabela, garantindo distribuição uniforme de carga entre as réplicas saudáveis.

---

## Seção 6: WritePipeline — Multi-Paxos e Quorum WAL Commit

### 6.1 Multi-Paxos: a analogia do conselho de três juízes

Imagine um conselho de três juízes que precisam assinar uma sentença. A sentença só é válida se pelo menos dois dos três assinarem (quorum = 2/3). Se um juiz estiver ausente, os outros dois ainda podem assinar e a sentença é válida. Se dois juízes estiverem ausentes, não há quorum e a sentença não pode ser emitida.

No Multi-Paxos:
- Os **juízes** são as réplicas do `ReplicationGroup`
- A **sentença** é uma entrada no WAL (um `WALEntry` com um LSN)
- **Assinar** é persistir a entrada no WAL local com fsync
- O **presidente do conselho** é o líder — ele propõe as sentenças e coordena as assinaturas

O protocolo Multi-Paxos otimiza o caso comum (sem falhas): uma vez que o líder está estabelecido, ele pode propor entradas consecutivas sem a fase de Prepare — vai direto para Accept. Isso reduz a latência de escrita para uma única rodada de mensagens no caso feliz.

### 6.2 Fluxo completo de um write

```java
// WritePipeline.java — protocolo Multi-Paxos simplificado
public WriteResult execute(WriteCommand command, PartitionContext context) {
    String partitionId = context.getPartitionId();

    // Passo 1: atribui próximo LSN (monotonicamente crescente por partição)
    long lsn = nextLsn(partitionId);

    // Passo 2: serializa o comando como WALEntry
    WALEntry entry = command.toWALEntry(lsn);

    // Passo 3: envia em paralelo para todas as réplicas, conta ACKs
    List<StorageNodeAdapter> replicas = context.getReplicas();
    int ackCount = replicateToAll(entry, replicas);

    // Passo 4: verifica quorum (maioria = floor(n/2) + 1)
    int quorum = (replicas.size() / 2) + 1; // 3 réplicas → quorum = 2
    if (ackCount < quorum) {
        throw new TransientWriteFailureException(partitionId);
        // cliente pode fazer retry — nenhuma modificação de estado ocorreu
    }

    // Passo 5: aplica no B-Tree do líder (réplica 0 = líder)
    StorageNodeAdapter leader = replicas.get(0);
    command.apply(leader); // PutItem/DeleteItem/UpdateItem no B-Tree

    // Passo 6: notifica consumidores CDC (IndexManager, StreamManager)
    notifyCdcConsumers(entry, context);

    return WriteResult.success(lsn, ackCount);
}
```

O método `replicateToAll` envia o `WALEntry` para cada réplica via gRPC `AppendWAL`. Falhas individuais são silenciadas — apenas o contador de ACKs é decrementado:

```java
private int replicateToAll(WALEntry entry, List<StorageNodeAdapter> replicas) {
    int acks = 0;
    for (StorageNodeAdapter replica : replicas) {
        try {
            replica.appendWAL(entry); // gRPC AppendWAL com fsync no C++
            acks++;
        } catch (Exception ignored) {
            // réplica falhou — conta como no-ACK, não propaga exceção
        }
    }
    return acks;
}
```

### 6.3 O padrão Command (GoF) no WritePipeline

Cada operação de escrita é encapsulada como um objeto `WriteCommand` — o padrão **Command** (GoF). Isso permite que a operação seja serializada como `WALEntry` (para replicação e durabilidade) e depois aplicada no storage engine:

```java
// Interface Command
public interface WriteCommand {
    WALEntry toWALEntry(long lsn);          // serializa para o log de Paxos
    void apply(StorageNodeAdapter adapter); // aplica no B-Tree do líder
}

// Implementação concreta: PutItemCommand
public class PutItemCommand implements WriteCommand {
    private final String partitionId;
    private final String partitionKey;
    private final String sortKey;
    private final Map<String, AttributeValue> item;
    private final long timestamp;

    @Override
    public WALEntry toWALEntry(long lsn) {
        return new WALEntry(lsn, partitionId, OperationType.PUT_ITEM,
            partitionKey, sortKey, item, timestamp, computeChecksum());
    }

    @Override
    public void apply(StorageNodeAdapter adapter) {
        adapter.putItem(partitionKey, sortKey, item); // gRPC PutItem
    }
}
```

Outras implementações: `DeleteItemCommand`, `UpdateItemCommand`.

### 6.4 O padrão Adapter/Facade: StorageNodeAdapter

O `GrpcStorageNodeAdapter` implementa o padrão **Adapter/Facade** (GoF): ele traduz a interface Java `StorageNodeAdapter` em chamadas gRPC para o C++ Storage Engine, escondendo completamente os detalhes de transporte:

```java
// GrpcStorageNodeAdapter.java — Adapter Java → gRPC C++
public class GrpcStorageNodeAdapter implements StorageNodeAdapter {

    private final ManagedChannel channel;
    private final StorageNodeServiceGrpc.StorageNodeServiceBlockingStub stub;
    private final long deadlineMs = 5_000L; // deadline de 5s por chamada

    @Override
    public void appendWAL(WALEntry entry) {
        AppendWalRequest request = AppendWalRequest.newBuilder()
            .setEntry(toProto(entry)) // converte WALEntry Java → WalEntryProto
            .build();
        try {
            stubWithDeadline().appendWAL(request); // gRPC call com deadline 5s
        } catch (StatusRuntimeException e) {
            throw new RuntimeException(
                "AppendWAL failed [" + e.getStatus().getCode() + "]: "
                + e.getStatus().getDescription(), e);
        }
    }

    @Override
    public void putItem(String pk, String sk, Map<String, AttributeValue> item) {
        PutItemRequest.Builder builder = PutItemRequest.newBuilder()
            .setPartitionKey(pk)
            .setSortKey(sk != null ? sk : "");
        item.forEach((k, v) -> builder.putItem(k, toProto(v)));
        stubWithDeadline().putItem(builder.build());
    }
    // ... outros métodos
}
```

### 6.5 O padrão Abstract Factory: StorageNodeAdapterFactory

O `StorageNodeAdapterFactory` implementa o padrão **Abstract Factory** (GoF): permite trocar a implementação do adapter sem alterar o código que o usa:

```java
// Interface Abstract Factory
public interface StorageNodeAdapterFactory {
    StorageNodeAdapter create(StorageNodeConfig config);
}

// Fábrica de produção — cria adaptadores gRPC reais
public class GrpcStorageNodeAdapterFactory implements StorageNodeAdapterFactory {
    @Override
    public StorageNodeAdapter create(StorageNodeConfig config) {
        return new GrpcStorageNodeAdapter(config); // conecta ao C++ via gRPC
    }
}

// Fábrica de testes — cria adaptadores em memória
public class MockStorageNodeAdapterFactory implements StorageNodeAdapterFactory {
    @Override
    public StorageNodeAdapter create(StorageNodeConfig config) {
        return new MockStorageNodeAdapter(); // simula o C++ em memória
    }
}
```

O `WritePipeline` e o `ReadPipeline` recebem `StorageNodeAdapter` via `PartitionContext` — nunca instanciam diretamente. Isso permite que os testes de integração usem `MockStorageNodeAdapterFactory` sem precisar de containers C++ rodando.

### 6.6 Quando o quorum não é atingido

Se menos de 2 réplicas respondem dentro do timeout, o `WritePipeline` lança `TransientWriteFailureException`:

```java
if (ackCount < quorum) {
    throw new TransientWriteFailureException(partitionId);
    // Nenhuma modificação de estado ocorreu:
    // - O WAL das réplicas que responderam tem a entrada, mas sem quorum
    //   ela nunca será aplicada no B-Tree
    // - O cliente recebe um erro retryable (HTTP 503)
    // - O AutoAdmin detectará a partição degradada e iniciará healing
}
```

O cliente deve fazer retry com backoff exponencial. A operação é **idempotente** do ponto de vista do estado da tabela — nenhum item foi modificado.

### 6.7 Garantia de ordenação total via LSN

Todas as réplicas aplicam operações na **mesma ordem de LSN**. O LSN é atribuído pelo líder de forma monotonicamente crescente por partição:

```java
// WritePipeline.java — contador de LSN por partição
private final ConcurrentHashMap<String, AtomicLong> lsnCounters;

private long nextLsn(String partitionId) {
    return lsnCounters
        .computeIfAbsent(partitionId, id -> new AtomicLong(0L))
        .incrementAndGet();
}
```

Isso garante que:
- LSN 1 é sempre aplicado antes do LSN 2 em todas as réplicas
- Não há "buracos" na sequência — se o LSN 5 foi commitado, os LSNs 1-4 também foram
- O `CrashRecoveryManager` pode fazer replay do WAL a partir de qualquer LSN e chegar ao mesmo estado

---

## Seção 7: ReadPipeline — Consistência Forte e Eventual

### 7.1 ConsistentRead vs EventuallyConsistentRead

A analogia é um **placar de futebol ao vivo**:

- **ConsistentRead** é como ligar para o estádio e perguntar ao árbitro o placar exato neste momento. Você tem certeza absoluta que o número é correto, mas a ligação custa mais (vai sempre para o líder, que precisa verificar o lease).

- **EventuallyConsistentRead** é como ver o placar num site de notícias. Pode estar atrasado alguns segundos, mas é mais barato e você pode consultar qualquer repórter (qualquer réplica saudável).

| Característica | ConsistentRead | EventuallyConsistentRead |
|---|---|---|
| Roteamento | Sempre para o líder | Qualquer réplica saudável (round-robin) |
| Custo | 1 RCU por item ≤ 4 KB | 0.5 RCU por item ≤ 4 KB |
| Garantia | Linearizável — lê o valor mais recente commitado | Pode retornar valor stale (até alguns ms de atraso) |
| Verificação de lease | Sim — rejeita se lease expirado | Não |
| Suporte em GSI | Não | Sim (GSIs são sempre eventually consistent) |

### 7.2 Seleção do adapter e verificação de lease

```java
// ReadPipeline.java — seleção de adapter por modo de consistência
private StorageNodeAdapter selectAdapter(boolean consistentRead, PartitionContext context) {
    List<StorageNodeAdapter> replicas = context.getReplicas();

    if (consistentRead) {
        // Líder é sempre o primeiro na lista (índice 0)
        StorageNodeAdapter leader = replicas.get(0);

        // Verifica lease ANTES de servir — garante que não há outro líder ativo
        if (!leaderElectionService.isLeaseValid(context.getReplicationGroupId())) {
            throw new ResourceNotFoundException(
                "Leader lease expired for group: " + context.getReplicationGroupId());
            // O RequestRouter vai forçar re-eleição via AutoAdmin
        }
        return leader;
    }

    // Round-robin entre todas as réplicas para leituras eventuais
    int index = Math.abs(roundRobinCounter.getAndIncrement() % replicas.size());
    return replicas.get(index);
}
```

Se o lease expirou, o líder não pode servir leituras consistentes — ele pode ter sido substituído por um novo líder que já tem dados mais recentes. A exceção força o `RequestRouter` a re-resolver a partição e tentar novamente após a re-eleição.

### 7.3 Read-committed isolation

O `ReadPipeline` retorna apenas valores de operações **committed** — ou seja, operações que passaram pelo quorum WAL commit. Isso é garantido pela arquitetura: o `StorageNodeAdapter.getItem()` consulta o B-Tree do C++, que só contém itens aplicados após quorum confirmado pelo `WritePipeline`.

Não há leituras "sujas" (dirty reads) — um item em processo de escrita (WAL appendado mas quorum ainda não atingido) nunca aparece no B-Tree.

### 7.4 ProjectionExpression

O `ReadPipeline` suporta `ProjectionExpression` para retornar apenas os atributos solicitados, reduzindo o tráfego de rede e o consumo de RCU:

```java
// ReadPipeline.java — aplicação de projeção
private Map<String, AttributeValue> applyProjection(
        Map<String, AttributeValue> attributes, String projectionExpression) {

    if (projectionExpression == null || projectionExpression.isBlank()) {
        return attributes; // sem projeção — retorna tudo
    }

    // "nome,email,idade" → {"nome", "email", "idade"}
    Set<String> requestedKeys = Arrays.stream(projectionExpression.split(","))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .collect(Collectors.toSet());

    Map<String, AttributeValue> projected = new LinkedHashMap<>();
    for (String key : requestedKeys) {
        if (attributes.containsKey(key)) {
            projected.put(key, attributes.get(key));
        }
    }
    return Collections.unmodifiableMap(projected);
}
```

### 7.5 Exemplo concreto: quando ConsistentRead e EventuallyConsistentRead diferem

Cenário: dois clientes operam sobre o mesmo item `userId="user-42"`.

```
t=0ms: Cliente A faz PutItem(userId="user-42", saldo=100)
       → WritePipeline: LSN=10, quorum atingido, B-Tree do líder atualizado

t=1ms: Cliente B faz GetItem(userId="user-42", consistentRead=false)
       → round-robin seleciona réplica-2 (follower)
       → réplica-2 ainda não aplicou LSN=10 (replicação assíncrona em andamento)
       → retorna saldo=0 (valor anterior) ← STALE

t=2ms: Cliente C faz GetItem(userId="user-42", consistentRead=true)
       → vai para o líder, verifica lease válido
       → líder já tem LSN=10 aplicado no B-Tree
       → retorna saldo=100 ← CORRETO

t=5ms: réplica-2 aplica LSN=10
       → a partir daqui, EventuallyConsistentRead também retorna saldo=100
```

A janela de staleness é tipicamente de poucos milissegundos — o tempo de replicação do WAL entre o líder e os followers. Para a maioria das aplicações, essa diferença é aceitável em troca do custo reduzido (0.5 RCU vs 1 RCU) e da menor latência (sem verificação de lease).

---

## Seção 8: LeaderElectionService e Lease Management

### 8.1 O problema do split-brain

Imagine dois gerentes de banco que acreditam ser o responsável pela mesma conta ao mesmo tempo. O cliente A deposita R$100 com o gerente 1; o cliente B saca R$50 com o gerente 2. Se os dois gerentes não se comunicam, o saldo final pode ser inconsistente.

Em sistemas distribuídos, isso se chama **split-brain**: duas réplicas acreditam ser o líder simultaneamente e aceitam escritas independentes. O resultado é divergência de estado — as réplicas têm históricos diferentes e não há como reconciliar automaticamente.

O **lease** previne split-brain: o líder só pode servir escritas e leituras consistentes enquanto seu lease é válido. Quando o lease expira, o líder para de servir requisições. Um novo líder só começa a servir **após** o lease anterior ter expirado completamente — garantindo que nunca há dois líderes ativos ao mesmo tempo.

### 8.2 Mecanismo de lease

```java
// LeaderElectionService.java — constantes de lease
public static final long DEFAULT_LEASE_DURATION_MS = 10_000L; // 10 segundos

// Verificação de validade do lease
public boolean isLeaseValid(String replicationGroupId) {
    Long expiry = leaseExpiries.get(replicationGroupId);
    return expiry != null && System.currentTimeMillis() < expiry;
}

// Renovação do lease pelo líder atual
public boolean renewLease(String replicationGroupId, String leaderId) {
    String currentLeader = currentLeaders.get(replicationGroupId);
    if (!leaderId.equals(currentLeader)) {
        return false; // apenas o líder atual pode renovar
    }
    String lockKey = LOCK_KEY_PREFIX + replicationGroupId;
    boolean renewed = lockManager.renew(lockKey, leaderId, leaseDurationMs);
    if (renewed) {
        leaseExpiries.put(replicationGroupId,
            System.currentTimeMillis() + leaseDurationMs);
    }
    return renewed;
}
```

O ciclo de vida do lease:

```
1. Eleição: líder adquire lock distribuído com TTL=10s
   → leaseExpiry = now + 10s

2. Renovação periódica (a cada ~5s):
   → líder chama renewLease()
   → leaseExpiry = now + 10s (estendido)

3. Falha do líder:
   → líder para de renovar
   → lock expira após 10s
   → nova eleição pode ocorrer

4. Fencing:
   → novo líder só serve após leaseExpiry do líder anterior ter passado
   → garante que o líder antigo não está mais servindo
```

### 8.3 Fluxo de eleição com Observer

```java
// LeaderElectionService.java — eleição com notificação via Observer
public ElectionResult electLeader(String replicationGroupId) {
    ReplicationGroup group = replicationGroupRepository.findById(replicationGroupId)
        .orElseThrow(() -> new ResourceNotFoundException(...));

    // Filtra réplicas saudáveis
    List<Replica> healthyReplicas = group.getReplicas().stream()
        .filter(r -> r.getStatus() == ReplicaStatus.HEALTHY)
        .collect(Collectors.toList());

    if (healthyReplicas.isEmpty()) {
        return handleNoHealthyReplicas(group); // marca UNAVAILABLE, notifica AutoAdmin
    }

    // Prefere réplica com maior LSN commitado (minimiza perda de dados)
    Replica candidate = healthyReplicas.stream()
        .max(Comparator.comparingLong(Replica::getLastCommittedLSN))
        .orElseThrow();

    // Tenta adquirir lock distribuído
    String lockKey = LOCK_KEY_PREFIX + replicationGroupId;
    LockResult lockResult = lockManager.acquire(lockKey, candidate.getReplicaId(), leaseDurationMs);

    if (!lockResult.acquired()) {
        return ElectionResult.failure(replicationGroupId, "Could not acquire lock");
    }

    // Registra novo líder e expiry do lease
    currentLeaders.put(replicationGroupId, candidate.getReplicaId());
    leaseExpiries.put(replicationGroupId, lockResult.lease().getExpiresAt());

    // Notifica todos os observers (MetadataService, RequestRouters, AutoAdmin)
    notifyObservers(new LeaderChangeEvent(
        replicationGroupId, group.getPartitionId(),
        previousLeaderId, candidate.getReplicaId(),
        false)); // partitionUnavailable=false

    return ElectionResult.success(replicationGroupId, candidate.getReplicaId(),
        lockResult.lease().getExpiresAt());
}
```

O padrão **Observer** (GoF) é aplicado aqui: o `LeaderElectionService` notifica todos os `LeaderChangeObserver` registrados sem conhecer quem são. Os observers típicos são:

- `MetadataService`: atualiza o `leaderId` na `PartitionInfo` do mapa
- `RequestRouter`: invalida cache de partição para re-resolver o líder
- `AutoAdmin`: monitora mudanças para detectar instabilidade

### 8.4 Priorização por LSN commitado

A réplica com o maior `lastCommittedLSN` é preferida como candidata a líder. Isso minimiza a perda de dados em caso de falha:

```
Cenário: líder (LSN=100) falha após replicar para réplica-2 (LSN=100)
         mas antes de replicar para réplica-3 (LSN=98)

Candidatos saudáveis:
  réplica-2: lastCommittedLSN=100 ← preferida
  réplica-3: lastCommittedLSN=98

Eleição escolhe réplica-2 → nenhuma entrada WAL é perdida
```

Se réplica-2 também falhar e só réplica-3 estiver disponível, ela será eleita com LSN=98 — as entradas 99 e 100 são perdidas. Esse é o trade-off do quorum 2/3: tolera 1 falha sem perda de dados, mas não 2 falhas simultâneas.

### 8.5 Quando todas as réplicas ficam irresponsivas

```java
// LeaderElectionService.java — tratamento de partição sem réplicas saudáveis
private ElectionResult handleNoHealthyReplicas(ReplicationGroup group) {
    String replicationGroupId = group.getGroupId();

    // Remove líder atual e lease
    currentLeaders.remove(replicationGroupId);
    leaseExpiries.remove(replicationGroupId);

    // Notifica observers com partitionUnavailable=true
    notifyObservers(new LeaderChangeEvent(
        replicationGroupId, group.getPartitionId(),
        previousLeaderId, null,
        true)); // partitionUnavailable=true → AutoAdmin inicia healing

    return ElectionResult.failure(replicationGroupId,
        "No healthy replicas available in group: " + replicationGroupId);
}
```

Quando `partitionUnavailable=true` é recebido pelo `AutoAdmin`, ele inicia o processo de healing: lança novos containers de storage node via `StorageNodeManager` (usando finch), faz bootstrap via `LogReplica` e promove as novas réplicas a `FOLLOWER` assim que estiverem sincronizadas. Esse fluxo é detalhado na Seção 13.

---

## Seção 9: Storage Engine C++ — WAL, B-Tree e Crash Recovery

### 9.1 Arquitetura do Storage Engine C++

O Storage Engine é um processo C++ executado em container finch. Ele é responsável exclusivamente por **persistência durável** — não conhece tabelas, partições, contas ou throughput. Recebe comandos via gRPC e os executa com máxima eficiência.

```
StorageNodeServiceImpl (gRPC)
    ↓
WriteAheadLog          ← durabilidade: append + fsync + CRC32 + AES-256-GCM
    ↓ (após quorum)
BTreeStore             ← estrutura de dados: B-Tree em disco
    ↓
BufferPool             ← cache LRU de páginas em memória
    ↓
PageManager            ← I/O de páginas de 4096 bytes (btree.db)
    ↓
EncryptionManager      ← AES-256-GCM para dados em repouso
    ↑
CrashRecoveryManager   ← coordena recovery: checkpoint.meta + replay WAL
```

| Componente | Responsabilidade |
|---|---|
| `WriteAheadLog` | Append-only log com fsync por entrada, índice em memória LSN→offset, CRC32, criptografia opcional |
| `BTreeStore` | B-Tree de dois níveis (InternalPage + LeafPage) persistida via PageManager/BufferPool |
| `BufferPool` | Cache LRU de páginas; dirty tracking; flushAll antes de checkpoint |
| `PageManager` | I/O de páginas fixas de 4096 bytes; FreeList para reutilização; CRC32 por página |
| `EncryptionManager` | AES-256-GCM; modo passthrough se chave ausente |
| `CrashRecoveryManager` | Coordena recovery: carrega checkpoint.meta, valida btree.db, replaya WAL |

### 9.2 Formato de uma entrada WAL em disco

Cada entrada no arquivo `wal.log` tem o seguinte layout binário:

```
┌─────────────────────────────────────────────────────────────┐
│ [4 bytes] tamanho do payload (uint32, little-endian)        │
├─────────────────────────────────────────────────────────────┤
│ [N bytes] payload                                           │
│   = WalEntry serializado via Protobuf                       │
│   + opcionalmente criptografado AES-256-GCM                 │
│   (se criptografado: [12 bytes IV][ciphertext][16 bytes tag])│
├─────────────────────────────────────────────────────────────┤
│ [4 bytes] CRC32 do payload (uint32, little-endian)          │
└─────────────────────────────────────────────────────────────┘
```

O índice em memória `offsetIndex_[i]` armazena o byte offset da entrada com LSN `i+1`, permitindo seek O(1) por LSN:

```cpp
// WriteAheadLog.h — índice em memória
std::vector<int64_t> offsetIndex_; // offsetIndex_[i] = byte offset da entrada LSN (i+1)
int64_t nextLsn_;                  // próximo LSN a ser atribuído
```

### 9.3 Protocolo Write-Ahead: WAL fsync ANTES do B-Tree

A regra fundamental de durabilidade é: **o WAL deve ser persistido em disco (fsync) antes de qualquer modificação no B-Tree**. Isso garante que, em caso de crash durante a escrita, o estado pode ser recuperado pelo replay do WAL.

```cpp
// WriteAheadLog.cpp — append com fsync obrigatório
int64_t WriteAheadLog::append(const WalEntry& entry) {
    std::lock_guard<std::mutex> lock(mutex_);

    // 1. Serializa via Protobuf
    std::vector<uint8_t> payload = WalSerializer::serialize(entry);

    // 2. Criptografa se habilitado (AES-256-GCM)
    payload = crypto_->encrypt(payload);

    // 3. Calcula CRC32 do payload
    uint32_t crc = computeCrc32(payload);

    // 4. Escreve: [tamanho][payload][CRC32]
    writeToFile(payload, crc);

    // 5. fsync — garante persistência em disco ANTES de retornar
    if (fsync(fd_) != 0) {
        throw std::runtime_error("WAL fsync failed");
    }

    // 6. Registra offset no índice em memória
    offsetIndex_.push_back(currentOffset_);
    return nextLsn_++;
}
```

Somente após o `fsync` retornar com sucesso o `WritePipeline` Java conta o ACK desta réplica. Se o processo crashar após o `fsync` mas antes de aplicar no B-Tree, o `CrashRecoveryManager` vai reaplica a entrada via replay do WAL na próxima inicialização.

### 9.4 Fluxo de crash recovery

```
Inicialização do StorageNode:
    ↓
1. CrashRecoveryManager::recover()
    ↓
2. loadCheckpointMeta()
   → lê checkpoint.meta: {lastCheckpointLSN, timestamp}
    ↓
3. isPageFileValid()
   → verifica se btree.db existe e tem PageFileHeader com CRC32 válido
    ↓
4a. btree.db válido:
    → carrega estado do PageFile (B-Tree já tem dados até lastCheckpointLSN)
    → replaya WAL a partir de lastCheckpointLSN+1
    ↓
4b. btree.db inválido/ausente:
    → btree.clear() — reinicia B-Tree vazia
    → replaya WAL completo a partir do LSN 1
    ↓
5. Para cada entrada WAL no replay:
   PUT_ITEM/UPDATE_ITEM → btree.put(pk, sk, attributes)
   DELETE_ITEM          → btree.remove(pk, sk)
    ↓
6. Storage Engine pronto para servir requisições
```

```cpp
// CrashRecoveryManager.cpp — lógica de recovery
int64_t CrashRecoveryManager::recover() {
    loadCheckpointMeta(); // inicializa checkpointLsn_

    int64_t replayFrom;
    if (isPageFileValid()) {
        // B-Tree válido: replay apenas entradas pós-checkpoint
        replayFrom = checkpointLsn_ + 1;
    } else {
        // B-Tree inválido: replay completo
        btree_->clear();
        replayFrom = 1;
    }

    std::vector<WalEntry> entries = wal_->readFrom(replayFrom);
    for (const WalEntry& entry : entries) {
        replayEntry(entry); // aplica no B-Tree
    }
    return static_cast<int64_t>(entries.size());
}
```

### 9.5 Sistema de páginas: PageFile de 4096 bytes

O `PageManager` gerencia o arquivo `btree.db` como uma sequência de páginas de tamanho fixo:

```
btree.db:
┌──────────────────────────────────────────────────────────┐
│ PageId=0: PageFileHeader                                 │
│   formatVersion=1, rootPageId=5, totalPages=12           │
│   freeList=[3, 7] (páginas liberadas disponíveis)        │
├──────────────────────────────────────────────────────────┤
│ PageId=1: InternalPage (nó interno da B-Tree)            │
│   separatorKeys=["m", "t"], childPageIds=[2, 4, 6]       │
├──────────────────────────────────────────────────────────┤
│ PageId=2: LeafPage (folha da B-Tree)                     │
│   entries=[("a\x00sk1", item1), ("b\x00sk2", item2)]     │
├──────────────────────────────────────────────────────────┤
│ ...                                                      │
└──────────────────────────────────────────────────────────┘
```

Cada página tem 4096 bytes e inclui um CRC32 calculado sobre todos os bytes exceto o campo `crc32` em si. Na leitura, o `PageManager` verifica o CRC32 e lança `std::runtime_error("DATA_LOSS: page X corrupted")` se não bater.

A `FreeList` no `PageFileHeader` rastreia páginas liberadas (ex: após remoção de itens). Novas alocações reutilizam páginas da `FreeList` antes de estender o arquivo.

### 9.6 BufferPool: cache LRU com dirty tracking

O `BufferPool` mantém até 256 páginas em memória (configurável). Quando uma página é modificada, ela é marcada como **dirty**. Páginas dirty são escritas no `PageManager` apenas no `flushAll()` (antes do checkpoint) ou quando são evictadas do cache:

```cpp
// BufferPool.h — política LRU com dirty tracking
class BufferPool {
    std::list<uint64_t> lruList_;  // front=mais recente, back=candidato a evicção
    std::unordered_map<uint64_t,
        std::pair<CacheEntry, std::list<uint64_t>::iterator>> cache_;

    // Em cache miss: lê do PageManager e insere no cache
    // Se cache cheio: evicta o LRU (faz flush se dirty)
    Page getPage(uint64_t pageId);

    // Marca página como modificada em memória
    void markDirty(uint64_t pageId);

    // Escreve todas as páginas dirty no PageManager
    void flushAll();
};
```

A **coalescência de writes** é um benefício natural do BufferPool: se o mesmo item é atualizado 10 vezes em sequência, apenas a última versão é escrita em disco no `flushAll()` — as 9 versões intermediárias nunca saem da memória.

### 9.7 Fluxo de checkpoint

O checkpoint persiste o estado atual do B-Tree em disco e trunca o WAL, reduzindo o tempo de recovery na próxima inicialização:

```cpp
// CrashRecoveryManager.cpp — checkpoint em 4 passos
void CrashRecoveryManager::checkpoint() {
    // Passo 1: flush todas as páginas dirty para btree.db
    bufferPool_->flushAll();

    // Passo 2: fsync do btree.db — garante persistência
    pageManager_->writeHeader(pageManager_->readHeader()); // força fsync via writeHeader

    // Passo 3: salva checkpoint.meta com o LSN atual
    checkpointLsn_ = wal_->latestLsn();
    saveCheckpointMeta(); // persiste {lastCheckpointLSN, timestamp}

    // Passo 4: trunca o WAL — remove entradas com LSN < checkpointLsn_
    wal_->truncatePrefix(checkpointLsn_ + 1);
}
```

Após o checkpoint, o WAL contém apenas entradas posteriores ao último checkpoint. O recovery na próxima inicialização carrega o `btree.db` (que tem o estado até `checkpointLsn_`) e replaya apenas as entradas WAL posteriores.

### 9.8 Criptografia AES-256-GCM

O `EncryptionManager` protege os dados em repouso usando AES-256-GCM:

```
Formato criptografado:
┌──────────────────────────────────────────────────────────┐
│ [12 bytes] IV/nonce (gerado aleatoriamente por entrada)  │
├──────────────────────────────────────────────────────────┤
│ [N bytes]  ciphertext (payload Protobuf criptografado)   │
├──────────────────────────────────────────────────────────┤
│ [16 bytes] GCM authentication tag                        │
└──────────────────────────────────────────────────────────┘
```

A chave é fornecida via variável de ambiente `ENCRYPTION_KEY` como string hexadecimal de 64 caracteres (32 bytes para AES-256). Se a variável estiver ausente ou inválida, o `EncryptionManager` opera em **modo passthrough** — dados são armazenados sem criptografia e um aviso é emitido no stderr.

```cpp
// EncryptionManager.h — modo passthrough se chave ausente
explicit EncryptionManager(const std::string& keyHex) {
    if (keyHex.empty() || keyHex.size() != 64) {
        enabled_ = false; // modo passthrough
        std::cerr << "WARNING: encryption disabled (no valid key)\n";
        return;
    }
    key_ = hexDecode(keyHex); // 32 bytes
    enabled_ = true;
}
```

O IV é gerado aleatoriamente para cada entrada via `RAND_bytes` do OpenSSL, garantindo que duas entradas com o mesmo conteúdo produzam ciphertexts diferentes.

---

## Seção 10: Contrato gRPC — Java ↔ C++ (storage_node.proto)

### 10.1 O arquivo storage_node.proto completo

O contrato entre o Java Control Plane e o C++ Storage Engine é definido em `proto/storage_node.proto`. Ele define 8 RPCs que espelham exatamente a interface `StorageNodeAdapter` Java:

```protobuf
service StorageNodeService {
    // WAL operations
    rpc AppendWAL(AppendWalRequest)   returns (google.protobuf.Empty);
    rpc ReadWAL(ReadWalRequest)       returns (ReadWalResponse);

    // B-Tree / item operations
    rpc PutItem(PutItemRequest)       returns (google.protobuf.Empty);
    rpc GetItem(GetItemRequest)       returns (GetItemResponse);
    rpc DeleteItem(DeleteItemRequest) returns (google.protobuf.Empty);
    rpc RangeScan(RangeScanRequest)   returns (RangeScanResponse);

    // Status and maintenance
    rpc GetStatus(google.protobuf.Empty) returns (GetStatusResponse);
    rpc Checkpoint(google.protobuf.Empty) returns (google.protobuf.Empty);
}
```

A mensagem central é `WalEntryProto`, que espelha o `WALEntry` Java:

```protobuf
message WalEntryProto {
    int64  lsn            = 1;
    string partition_id   = 2;
    OperationType operation_type = 3;
    string partition_key  = 4;
    string sort_key       = 5;
    map<string, AttributeValueProto> item = 6;
    int64  timestamp      = 7;
    string checksum       = 8;
}

message AttributeValueProto {
    AttributeType type  = 1;
    string        value = 2; // NUMBER e BINARY como texto (ver 10.3)
}
```

### 10.2 Mapeamento de tipos Java → Protobuf

| Tipo Java | Tipo Protobuf | Observação |
|---|---|---|
| `long` | `int64` | LSN, timestamp, disk_usage_bytes |
| `String` | `string` | partitionKey, sortKey, nodeId |
| `Map<String, AttributeValue>` | `map<string, AttributeValueProto>` | atributos do item |
| `OperationType` (enum Java) | `OperationType` (enum proto) | PUT_ITEM, UPDATE_ITEM, DELETE_ITEM |
| `AttributeType` (enum Java) | `AttributeType` (enum proto) | STRING, NUMBER, BINARY |
| `NodeHealth` (enum Java) | `NodeHealth` (enum proto) | HEALTHY, UNHEALTHY, STARTING, STOPPING |
| `null` (sortKey ausente) | `""` (string vazia) | convenção: string vazia = ausente |

Os conversores Java↔Protobuf estão em `GrpcStorageNodeAdapter` como métodos estáticos:

```java
// GrpcStorageNodeAdapter.java — conversores
static WalEntryProto toProto(WALEntry entry) {
    WalEntryProto.Builder builder = WalEntryProto.newBuilder()
        .setLsn(entry.getLsn())
        .setPartitionId(entry.getPartitionId())
        .setOperationType(toProtoOperationType(entry.getOperationType()))
        .setPartitionKey(entry.getPartitionKey())
        .setSortKey(entry.getSortKey() != null ? entry.getSortKey() : "")
        .setTimestamp(entry.getTimestamp())
        .setChecksum(entry.getChecksum());
    entry.getItem().forEach((k, v) -> builder.putItem(k, toProto(v)));
    return builder.build();
}

static WALEntry fromProto(WalEntryProto proto) {
    String sortKey = proto.getSortKey().isEmpty() ? null : proto.getSortKey();
    Map<String, AttributeValue> item = new HashMap<>();
    proto.getItemMap().forEach((k, v) -> item.put(k, fromProto(v)));
    return new WALEntry(proto.getLsn(), proto.getPartitionId(),
        fromProtoOperationType(proto.getOperationType()),
        proto.getPartitionKey(), sortKey, item,
        proto.getTimestamp(), proto.getChecksum());
}
```

### 10.3 Por que `string` para `AttributeValue.value`

O campo `value` em `AttributeValueProto` é sempre `string`, mesmo para tipos `NUMBER` e `BINARY`:

- **NUMBER como texto**: preserva precisão arbitrária. O número `123456789012345678901234567890` não cabe em `int64` nem em `double`. Armazenando como string, o sistema preserva o valor exato. O cliente interpreta o número conforme necessário.

- **BINARY como base64**: dados binários arbitrários não são válidos em campos `string` Protobuf (que exige UTF-8). A convenção é codificar em base64 antes de armazenar no campo `value`.

Essa decisão simplifica a interoperabilidade: o C++ não precisa conhecer a semântica dos tipos — ele armazena e recupera strings opacas. A interpretação fica no Java.

### 10.4 GrpcStorageNodeAdapter: canal, deadline e tratamento de erros

```java
// GrpcStorageNodeAdapter.java — gerenciamento de canal e deadline
public class GrpcStorageNodeAdapter implements StorageNodeAdapter {

    private static final long DEFAULT_DEADLINE_MS = 5_000L; // 5 segundos

    private final ManagedChannel channel;
    private final StorageNodeServiceGrpc.StorageNodeServiceBlockingStub stub;

    public GrpcStorageNodeAdapter(StorageNodeConfig config) {
        this.channel = ManagedChannelBuilder
            .forAddress(config.getHost(), config.getPort())
            .usePlaintext() // TLS gerenciado pela camada VPC
            .build();
        this.stub = StorageNodeServiceGrpc.newBlockingStub(channel);
    }

    // Aplica deadline de 5s em cada chamada
    private StorageNodeServiceGrpc.StorageNodeServiceBlockingStub stubWithDeadline() {
        return stub.withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS);
    }

    // Tratamento uniforme de erros gRPC → exceções Java
    @Override
    public void appendWAL(WALEntry entry) {
        try {
            stubWithDeadline().appendWAL(
                AppendWalRequest.newBuilder().setEntry(toProto(entry)).build());
        } catch (StatusRuntimeException e) {
            throw new RuntimeException(
                "AppendWAL failed [" + e.getStatus().getCode() + "]: "
                + e.getStatus().getDescription(), e);
        }
    }
}
```

### 10.5 Mapeamento de erros C++ → gRPC → Java

| Situação no C++ | Código gRPC | Exceção Java |
|---|---|---|
| Item não encontrado | `NOT_FOUND` | `ResourceNotFoundException` |
| CRC32 inválido (corrupção) | `DATA_LOSS` | `RuntimeException("DATA_LOSS...")` |
| Storage node sobrecarregado | `UNAVAILABLE` | `TransientWriteFailureException` |
| Erro interno inesperado | `INTERNAL` | `RuntimeException` |
| Timeout de 5s excedido | `DEADLINE_EXCEEDED` | `RuntimeException("DEADLINE_EXCEEDED")` |

O `WritePipeline` trata `RuntimeException` de uma réplica como no-ACK — a réplica é considerada indisponível para aquela operação, mas o write pode continuar se o quorum for atingido com as outras réplicas.

### 10.6 Lançamento do container via finch

O `StorageNodeManager` lança containers do Storage Engine via `ComputeAPI.runInstances()`, que usa finch como runtime de container. As variáveis de ambiente são passadas via `userData`:

```java
// StorageNodeManager.java — userData para o container finch
private String buildUserData(String nodeId, int port,
                              String encryptionKey, String dataDir) {
    StringBuilder sb = new StringBuilder();
    sb.append("NODE_ID=").append(nodeId).append('\n');
    sb.append("PORT=").append(port).append('\n');
    if (encryptionKey != null && !encryptionKey.isEmpty()) {
        sb.append("ENCRYPTION_KEY=").append(encryptionKey).append('\n');
    }
    sb.append("DATA_DIR=").append(dataDir != null ? dataDir : "/data").append('\n');
    sb.append("RUNTIME=finch");
    return sb.toString();
}
```

Equivalente finch manual para desenvolvimento/debug:

```bash
finch build -t storage-node:latest -f Dockerfile.storage-node .

finch run -d \
  -e NODE_ID=sn-abc123 \
  -e PORT=9090 \
  -e ENCRYPTION_KEY=0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20 \
  -e DATA_DIR=/data \
  -p 9090:9090 \
  -v /local/data:/data \
  storage-node:latest
```

O `Dockerfile.storage-node` usa multi-stage build: o primeiro estágio compila o C++ com CMake e o segundo estágio copia apenas o binário para uma imagem Ubuntu mínima:

```dockerfile
FROM ubuntu:22.04 AS builder
RUN apt-get update && apt-get install -y build-essential cmake \
    libssl-dev libprotobuf-dev protobuf-compiler \
    libgrpc++-dev protobuf-compiler-grpc
WORKDIR /app/storage-node
COPY storage-node/ .
RUN cmake -B build -DCMAKE_BUILD_TYPE=Release \
    && cmake --build build --target storage_node -j$(nproc)

FROM ubuntu:22.04
# Copia apenas o binário compilado
COPY --from=builder /app/storage-node/build/storage_node /usr/local/bin/
RUN mkdir -p /data
ENV NODE_ID=storage-node-default PORT=9090 DATA_DIR=/data
EXPOSE 9090
CMD ["storage_node"]
```

---

## Seção 11: Índices Secundários — LSI e GSI

### 11.1 A diferença fundamental: LSI vs GSI

| Característica | LSI (Local Secondary Index) | GSI (Global Secondary Index) |
|---|---|---|
| PartitionKey | Mesma da tabela base | Independente (qualquer atributo) |
| SortKey | Alternativo (diferente da tabela base) | Independente (qualquer atributo) |
| Atualização | **Síncrona** — mesma transação WAL | **Assíncrona** — via CDCPipeline |
| Consistência de leitura | Suporta ConsistentRead | Apenas EventuallyConsistentRead |
| Limite por tabela | 5 LSIs | 20 GSIs |
| Item collection limit | 10 GB por PartitionKey | Sem limite por PartitionKey |
| Throughput | Compartilha com a tabela base | Throughput provisionado independente |

A analogia: um **LSI** é como um índice no verso de um livro organizado por capítulo (mesma partição, ordenação diferente). Um **GSI** é como um índice separado em outro livro, organizado por assunto (partição e ordenação completamente independentes).

### 11.2 LSI: atualização síncrona na mesma transação WAL

O `IndexManager` implementa `CDCConsumer` e é notificado pelo `WritePipeline` após cada commit. Para LSIs, a atualização é **síncrona** — ocorre na mesma chamada `onWriteCommitted`:

```java
// IndexManager.java — atualização síncrona de LSI
@Override
public void onWriteCommitted(WALEntry entry, PartitionContext context) {
    // LSI: atualização síncrona (forte consistência)
    for (Map.Entry<String, List<LSIDefinition>> tableEntry : lsiDefinitions.entrySet()) {
        String tableId = tableEntry.getKey();
        List<LSIDefinition> defs = new ArrayList<>(tableEntry.getValue());

        Map<String, AttributeValue> newItem =
            entry.getOperationType() == OperationType.DELETE_ITEM ? null : entry.getItem();

        ItemChangeEvent event = new ItemChangeEvent(
            tableId, entry.getPartitionKey(), entry.getSortKey(),
            null, newItem, entry.getOperationType());
        onItemChanged(event); // atualiza índice LSI em memória
    }

    // GSI: propagação assíncrona via CDC (ver 11.3)
    for (Map.Entry<String, List<GSIDefinition>> tableEntry : gsiDefinitions.entrySet()) {
        for (GSIDefinition gsi : tableEntry.getValue()) {
            propagateToGSI(tableEntry.getKey(), gsi, entry);
        }
    }
}
```

O LSI é armazenado como `TreeMap<String, Map<String, AttributeValue>>` indexado pelo valor do atributo LSI SortKey, permitindo range queries eficientes:

```java
// IndexManager.java — estrutura interna do LSI
// Chave do mapa externo: "tableId#indexName#partitionKey"
// Chave do TreeMap interno: valor do LSI SortKey
private final ConcurrentHashMap<String,
    TreeMap<String, Map<String, AttributeValue>>> lsiData;
```

### 11.3 GSI: propagação assíncrona via CDCPipeline e Observer

O `CDCPipeline` implementa o padrão **Observer** (GoF): recebe notificações do `WritePipeline` e as distribui para todos os consumidores registrados, incluindo o `IndexManager` para GSIs e o `StreamManager` para DynamoDB Streams:

```java
// CDCPipeline.java — fan-out para consumidores
public class CDCPipeline implements CDCConsumer {
    private final CopyOnWriteArrayList<CDCConsumer> consumers;

    @Override
    public void onWriteCommitted(WALEntry entry, PartitionContext context) {
        for (CDCConsumer consumer : consumers) {
            try {
                consumer.onWriteCommitted(entry, context); // IndexManager, StreamManager
            } catch (Exception e) {
                // falha isolada — outros consumidores continuam sendo notificados
                LOGGER.log(Level.SEVERE, "CDC consumer failed for lsn=" + entry.getLsn(), e);
            }
        }
    }
}
```

A propagação para GSI é **assíncrona** no sentido de que ocorre após o commit do WAL, não dentro da mesma transação. Isso significa que uma leitura do GSI logo após um write pode não ver o novo valor — daí a restrição de apenas `EventuallyConsistentRead` em GSIs.

### 11.4 Tipos de projeção

| Tipo | O que é armazenado no índice | Custo de leitura |
|---|---|---|
| `KEYS_ONLY` | Apenas as chaves do índice (PK + SK do índice) | Menor — índice menor |
| `INCLUDE` | Chaves + atributos especificados em `nonKeyAttributes` | Médio |
| `ALL` | Todos os atributos do item | Maior — duplica os dados |

```java
// IndexManager.java — projeção para GSI
private Map<String, AttributeValue> projectForGSI(
        Map<String, AttributeValue> item, GSIDefinition gsi) {
    if (gsi.getProjectionType() == ProjectionType.ALL) {
        return new HashMap<>(item); // copia todos os atributos
    }
    Map<String, AttributeValue> projected = new HashMap<>();
    // Sempre inclui as chaves do GSI
    String gsiPk = gsi.getPartitionKey().getAttributeName();
    if (item.containsKey(gsiPk)) projected.put(gsiPk, item.get(gsiPk));
    if (gsi.getSortKey() != null) {
        String gsiSk = gsi.getSortKey().getAttributeName();
        if (item.containsKey(gsiSk)) projected.put(gsiSk, item.get(gsiSk));
    }
    if (gsi.getProjectionType() == ProjectionType.INCLUDE) {
        // Inclui atributos adicionais especificados
        for (String attr : gsi.getNonKeyAttributes()) {
            if (item.containsKey(attr)) projected.put(attr, item.get(attr));
        }
    }
    return projected;
}
```

### 11.5 Limites

```java
// IndexManager.java — limites configuráveis
static final int DEFAULT_MAX_LSI_PER_TABLE = 5;
static final int DEFAULT_MAX_GSI_PER_TABLE = 20;
static final long DEFAULT_ITEM_COLLECTION_SIZE_LIMIT_BYTES = 10L * 1024 * 1024 * 1024; // 10 GB
```

O **item collection limit de 10 GB** aplica-se apenas a LSIs: todos os itens com o mesmo valor de PartitionKey (incluindo os dados do índice LSI) não podem ultrapassar 10 GB. Isso é verificado em cada `onItemChanged`:

```java
long estimatedSize = estimateCollectionSize(sortedEntries, projected);
if (estimatedSize > itemCollectionSizeLimitBytes) {
    throw new ItemCollectionSizeLimitExceededException(event.getPartitionKey());
}
```

### 11.6 Exemplo concreto: tabela de pedidos com LSI e GSI

```java
// Tabela: Pedidos
// PK: pedidoId (STRING)
// SK: timestamp (NUMBER)
// LSI "PorData": mesma PK, SK alternativo = data (STRING)
// GSI "PorStatus": PK = status (STRING), SK = timestamp (NUMBER)

// Inserindo um pedido
PutItemRequest put = new PutItemRequest("Pedidos",
    "pedido-001",           // partitionKey
    "1700000000000",        // sortKey (timestamp)
    Map.of(
        "pedidoId",  new AttributeValue(STRING, "pedido-001"),
        "timestamp", new AttributeValue(NUMBER, "1700000000000"),
        "data",      new AttributeValue(STRING, "2024-01-15"),
        "status",    new AttributeValue(STRING, "PENDENTE"),
        "valor",     new AttributeValue(NUMBER, "150.00"),
        "clienteId", new AttributeValue(STRING, "cliente-42")
    ));

// Consulta via LSI "PorData": todos os pedidos de "pedido-001" na data "2024-01-15"
// → ConsistentRead suportado (LSI é síncrono)
QueryRequest lsiQuery = new QueryRequest("Pedidos", "pedido-001",
    "PorData", Map.of(":lsiSk", new AttributeValue(STRING, "2024-01-15")),
    true); // consistentRead=true ✓

// Consulta via GSI "PorStatus": todos os pedidos com status "PENDENTE"
// → apenas EventuallyConsistentRead (GSI é assíncrono)
QueryRequest gsiQuery = new QueryRequest("Pedidos", "PENDENTE",
    "PorStatus", Map.of(),
    false); // consistentRead=false (obrigatório para GSI)
```

Quando usar cada um:
- **LSI**: quando você precisa de ConsistentRead e a query sempre filtra pela mesma PartitionKey da tabela base. Ex: "todos os pedidos do cliente X ordenados por data".
- **GSI**: quando você precisa filtrar por um atributo que não é a PartitionKey da tabela base. Ex: "todos os pedidos com status PENDENTE" — status não é a PK da tabela.

---

## Seção 12: CDCPipeline e DynamoDB Streams

### 12.1 Observer pattern no CDCPipeline

O `CDCPipeline` é o **hub de eventos** do sistema. Ele implementa `CDCConsumer` (Observer) e é registrado no `WritePipeline` como consumidor de commits. Internamente, mantém uma lista de consumidores downstream e faz fan-out para cada um:

```
WritePipeline
    ↓ onWriteCommitted(entry, context)
CDCPipeline (hub)
    ├── IndexManager.onWriteCommitted()  → atualiza LSI/GSI
    └── StreamManager.onWriteCommitted() → gera StreamRecord
```

A falha de um consumidor é isolada — os demais continuam sendo notificados. Isso garante que uma falha no `StreamManager` não impede a atualização dos GSIs, e vice-versa.

### 12.2 Estrutura de um StreamRecord

```java
public class StreamRecord {
    private final String sequenceNumber;              // "00000000000000000042" — ordenação global
    private final EventType eventType;                // INSERT, MODIFY, REMOVE
    private final Map<String, AttributeValue> keys;   // chaves do item (sempre presente)
    private final Map<String, AttributeValue> oldImage; // imagem anterior (nullable)
    private final Map<String, AttributeValue> newImage; // imagem nova (nullable)
    private final long timestamp;                     // epoch ms do commit
}
```

O `sequenceNumber` é formatado como string de 20 dígitos com zero-padding (`%020d`), garantindo ordenação lexicográfica correta. O `StreamManager` usa um `AtomicLong` global para gerar números sequenciais únicos.

O mapeamento de `OperationType` para `EventType`:

```java
// StreamManager.java — mapeamento de tipos
private EventType resolveEventType(OperationType op) {
    return switch (op) {
        case PUT_ITEM    -> EventType.INSERT;
        case UPDATE_ITEM -> EventType.MODIFY;
        case DELETE_ITEM -> EventType.REMOVE;
    };
}
```

### 12.3 StreamViewTypes: o que é armazenado em cada registro

| StreamViewType | `keys` | `oldImage` | `newImage` | Uso típico |
|---|---|---|---|---|
| `KEYS_ONLY` | ✓ | ✗ | ✗ | Saber que um item mudou, sem precisar do conteúdo |
| `NEW_IMAGE` | ✓ | ✗ | ✓ | Replicar estado atual para outro sistema |
| `OLD_IMAGE` | ✓ | ✓ | ✗ | Auditoria — saber o que foi removido/alterado |
| `NEW_AND_OLD_IMAGES` | ✓ | ✓ | ✓ | Diff completo — comparar antes e depois |

> **Limitação atual**: o WAL não carrega a imagem anterior do item (`oldImage`). Para `OLD_IMAGE` e `NEW_AND_OLD_IMAGES`, o `oldImage` é `null` nesta implementação. Em produção, o storage engine precisaria fazer um `GetItem` antes do `PutItem`/`DeleteItem` para capturar a imagem anterior.

### 12.4 Ciclo de vida de um shard

Cada partição tem exatamente um shard ativo no stream. Quando uma partição é dividida pelo `AutoAdmin`, o shard pai é fechado e dois shards filhos são criados:

```java
// StreamManager.java — split de shard
public void splitShard(String parentPartitionId,
                        String childPartitionId1, String childPartitionId2) {
    String parentShardId = getOrCreateShard(parentPartitionId);

    // Fecha o shard pai registrando seu endSequenceNumber
    shardEndSeq.put(parentShardId, formatSequenceNumber(sequenceCounter.get()));

    // Cria dois shards filhos com lineage parent/child
    String child1 = createChildShard(parentShardId, childPartitionId1);
    String child2 = createChildShard(parentShardId, childPartitionId2);
    // child1 e child2 têm shardParent[child] = parentShardId
}
```

O lineage parent/child é importante para consumidores que precisam processar eventos em ordem: eles devem processar o shard pai completamente antes de processar os filhos.

```
Shard pai (fechado):  [seq 1 ... seq 500]
                           ↙           ↘
Shard filho 1:  [seq 501 ...]    Shard filho 2: [seq 501 ...]
```

### 12.5 Como consumir um stream

```java
// Passo 1: habilitar stream na tabela (feito no CreateTable)
String streamId = streamManager.enableStream("Pedidos", StreamViewType.NEW_AND_OLD_IMAGES);

// Passo 2: descrever o stream para obter os shards
StreamDescription desc = streamManager.describeStream(streamId);
List<StreamShard> shards = desc.getShards();

// Passo 3: para cada shard, obter um iterador
for (StreamShard shard : shards) {
    // TRIM_HORIZON = desde o início do shard
    ShardIterator iterator = streamManager.getShardIterator(
        shard.getShardId(), IteratorType.TRIM_HORIZON);

    // Passo 4: ler registros em loop
    while (true) {
        GetRecordsResult result = streamManager.getRecords(iterator, 100);
        for (StreamRecord record : result.getRecords()) {
            System.out.println("Evento: " + record.getEventType()
                + " chave=" + record.getKeys()
                + " novo=" + record.getNewImage());
        }
        iterator = result.getNextIterator(); // avança o cursor
        if (result.getRecords().isEmpty()) {
            Thread.sleep(1000); // sem novos registros — aguarda
        }
    }
}
```

Tipos de iterador disponíveis:

| Tipo | Posição inicial |
|---|---|
| `TRIM_HORIZON` | Primeiro registro disponível (mais antigo não expirado) |
| `LATEST` | Próximo registro a ser escrito (ignora histórico) |
| `AT_SEQUENCE_NUMBER` | A partir do registro com o número especificado (inclusive) |
| `AFTER_SEQUENCE_NUMBER` | Após o registro com o número especificado (exclusive) |

### 12.6 Retenção de 24 horas

O `StreamManager` expira automaticamente registros com mais de 24 horas a cada chamada a `getRecords`:

```java
// StreamManager.java — expiração automática
private static final long RETENTION_MILLIS = 24L * 60 * 60 * 1000; // 24h

public GetRecordsResult getRecords(ShardIterator iterator, int limit) {
    // Expira registros antigos antes de retornar novos
    streamRepository.expireRecordsBefore(System.currentTimeMillis() - RETENTION_MILLIS);
    // ...
}
```

Implicações para consumidores lentos:
- Um consumidor que ficou parado por mais de 24 horas perderá eventos — eles já foram expirados.
- Use `TRIM_HORIZON` para começar do início disponível após uma pausa longa.
- Para garantir processamento completo, o consumidor deve processar registros em menos de 24 horas após sua criação.

---

## Seção 13: AutoAdmin — Auto-Split, Healing e Log Replicas

### 13.1 Template Method (GoF): o esqueleto do split

O padrão **Template Method** (GoF) define um algoritmo com etapas fixas, onde algumas etapas podem ser customizadas por subclasses. A analogia é uma **receita de bolo**: a sequência (misturar, assar, decorar) é sempre a mesma, mas os ingredientes e o tempo de forno variam.

O `AutoAdmin.splitPartition()` segue um esqueleto fixo de 4 etapas:

```
1. snapshot  → marca partição pai como SPLITTING
2. copy      → cria partições filhas e ReplicationGroups
3. cutover   → atualiza MetadataService atomicamente (REMOVE pai, ADD filhos)
4. cleanup   → persiste entidades nos repositórios, remove pai
```

Se qualquer etapa falhar, o pai é revertido para `ACTIVE` e o split é abortado sem deixar estado inconsistente.

### 13.2 Strategy (GoF): algoritmos de split intercambiáveis

O padrão **Strategy** (GoF) permite trocar o algoritmo de decisão de split sem alterar o `AutoAdmin`. Dois algoritmos estão implementados:

```java
// Interface Strategy
public interface SplitStrategy {
    boolean shouldSplit(PartitionMetrics metrics);
    long chooseSplitPoint(PartitionMetrics metrics, KeyDistribution distribution);
}

// Estratégia 1: baseada em tamanho
public class SizeBasedSplitStrategy implements SplitStrategy {
    private static final long SIZE_THRESHOLD_BYTES = 10L * 1024 * 1024 * 1024; // 10 GB

    @Override
    public boolean shouldSplit(PartitionMetrics metrics) {
        return metrics.getSizeBytes() > SIZE_THRESHOLD_BYTES;
    }
}

// Estratégia 2: baseada em throughput
public class ThroughputBasedSplitStrategy implements SplitStrategy {
    private static final long RCU_THRESHOLD = 3000L;
    private static final long WCU_THRESHOLD = 1000L;

    @Override
    public boolean shouldSplit(PartitionMetrics metrics) {
        return metrics.getConsumedRCU() > RCU_THRESHOLD
            || metrics.getConsumedWCU() > WCU_THRESHOLD;
    }
}
```

O `AutoAdmin.monitorPartitions()` avalia ambas as estratégias em sequência — a primeira que disparar inicia o split.

### 13.3 Fluxo completo de partition split

```java
// AutoAdmin.java — Template Method: splitPartition
public SplitResult splitPartition(String partitionId, SplitStrategy strategy) {
    Partition parent = partitionRepository.findById(partitionId).orElseThrow();

    // Passo 1: snapshot — marca pai como SPLITTING
    partitionRepository.save(withStatus(parent, PartitionStatus.SPLITTING));

    try {
        ReplicationGroup parentGroup =
            replicationGroupRepository.findById(parent.getReplicationGroupId()).orElseThrow();

        // Passo 2: copy — calcula ponto de split e cria filhos
        PartitionMetrics metrics = buildMetrics(parent);
        KeyDistribution dist = KeyDistribution.uniform(
            parent.getKeyRange().getStartHash(), parent.getKeyRange().getEndHash());
        long splitPoint = strategy.chooseSplitPoint(metrics, dist);

        // Cria duas partições filhas com key-ranges disjuntos
        KeyRange range1 = new KeyRange(parent.getKeyRange().getStartHash(), splitPoint);
        KeyRange range2 = new KeyRange(splitPoint + 1, parent.getKeyRange().getEndHash());
        Partition child1 = new Partition(newId(), parent.getTableId(), range1, newGroupId(), ...);
        Partition child2 = new Partition(newId(), parent.getTableId(), range2, newGroupId(), ...);

        // Passo 3: cutover — atualiza MetadataService atomicamente
        // Remove pai → notifica RequestRouters via Observer
        metadataService.updatePartitionMap(parent.getTableId(),
            new PartitionMapUpdate(partitionId, parent.getKeyRange().getStartHash(),
                null, UpdateType.REMOVE));
        // Adiciona filhos → RequestRouters passam a rotear para os filhos
        metadataService.updatePartitionMap(parent.getTableId(),
            new PartitionMapUpdate(child1.getPartitionId(), range1.getStartHash(),
                buildPartitionInfo(child1, group1), UpdateType.ADD));
        metadataService.updatePartitionMap(parent.getTableId(),
            new PartitionMapUpdate(child2.getPartitionId(), range2.getStartHash(),
                buildPartitionInfo(child2, group2), UpdateType.ADD));

        // Passo 4: cleanup — persiste e remove pai
        partitionRepository.save(withStatus(child1, PartitionStatus.ACTIVE));
        partitionRepository.save(withStatus(child2, PartitionStatus.ACTIVE));
        partitionRepository.delete(partitionId);

        lastSplitTime.put(partitionId, System.currentTimeMillis());
        return SplitResult.success(partitionId, child1.getPartitionId(),
            child2.getPartitionId(), splitPoint);

    } catch (Exception e) {
        // Reverte pai para ACTIVE — split abortado sem estado inconsistente
        partitionRepository.save(withStatus(parent, PartitionStatus.ACTIVE));
        return SplitResult.failure(partitionId, e.getMessage());
    }
}
```

### 13.4 LogReplica: recuperação rápida de quorum

Uma `LogReplica` é uma réplica **WAL-only**: ela persiste apenas as entradas recentes do WAL, sem manter uma cópia completa do B-Tree. Isso permite adicioná-la ao `ReplicationGroup` em menos de 30 segundos (sem precisar copiar gigabytes de dados), restaurando o quorum rapidamente após uma falha.

```java
// AutoAdmin.java — adição de LogReplica
public void addLogReplica(String replicationGroupId) {
    ReplicationGroup group = replicationGroupRepository.findById(replicationGroupId).orElseThrow();

    String logReplicaId = "lr-" + generateShortId();
    String az = pickAlternativeAz(group); // AZ diferente das réplicas existentes

    Replica logReplica = new Replica(
        logReplicaId, "sn-log-" + generateShortId(), az,
        ReplicaRole.LOG_REPLICA,      // papel especial: apenas WAL
        ReplicaStatus.BOOTSTRAPPING,  // ainda sincronizando
        0L);

    // Adiciona ao grupo — passa a participar do quorum Paxos como acceptor WAL
    List<Replica> updated = new ArrayList<>(group.getReplicas());
    updated.add(logReplica);
    replicationGroupRepository.save(new ReplicationGroup(
        group.getGroupId(), group.getPartitionId(), updated,
        group.getLeaderId(), group.getMapVersion() + 1));
}
```

Ciclo de vida da LogReplica:
1. **BOOTSTRAPPING**: sincroniza o WAL recente com o líder (segundos)
2. **HEALTHY**: participa do quorum como acceptor WAL — quorum restaurado
3. Quando uma réplica completa (com B-Tree) é provisionada, a LogReplica é removida

### 13.5 Fluxo de healing

```
1. Detecção: AutoAdmin.monitorPartitions() detecta réplica UNHEALTHY
   (via healthCheck() no StorageNodeManager)
    ↓
2. Lançamento: storageNodeManager.replaceUnhealthyNode(nodeId)
   → terminateStorageNode(nodeId) — para o container finch antigo
   → launchStorageNode(az, newConfig) — inicia novo container finch
    ↓
3. Bootstrap via LogReplica:
   → addLogReplica(replicationGroupId) — quorum restaurado em <30s
   → novo container sincroniza WAL com o líder
    ↓
4. Promoção:
   → quando lastCommittedLSN do novo nó alcança o líder
   → status muda de BOOTSTRAPPING para HEALTHY
   → LogReplica é removida (removeLogReplica)
    ↓
5. Notificação: MetadataService atualizado → RequestRouters invalidam cache
```

```java
// AutoAdmin.java — healing de réplicas unhealthy
public void healReplicationGroup(String replicationGroupId) {
    ReplicationGroup group = replicationGroupRepository.findById(replicationGroupId).orElseThrow();
    List<Replica> healed = new ArrayList<>();
    boolean changed = false;

    for (Replica replica : group.getReplicas()) {
        if (replica.getStatus() == ReplicaStatus.UNHEALTHY) {
            // Substitui o container finch do nó unhealthy
            var newNodeInfo = storageNodeManager.replaceUnhealthyNode(replica.getStorageNodeId());
            Replica replacement = new Replica(
                "replica-" + generateShortId(), newNodeInfo.getNodeId(),
                replica.getAvailabilityZone(), replica.getRole(),
                ReplicaStatus.BOOTSTRAPPING, 0L);
            healed.add(replacement);
            changed = true;
        } else {
            healed.add(replica);
        }
    }

    if (changed) {
        ReplicationGroup updated = new ReplicationGroup(
            group.getGroupId(), group.getPartitionId(), healed,
            group.getLeaderId(), group.getMapVersion() + 1);
        replicationGroupRepository.save(updated);
        updateMetadataServiceForGroup(updated); // notifica RequestRouters
    }
}
```

### 13.6 Cooldown entre splits

O `AutoAdmin` impõe um cooldown de **5 minutos** entre splits sucessivos da mesma partição. Isso evita cascatas de splits quando uma partição recém-dividida ainda está sob alta carga:

```java
// AutoAdmin.java — verificação de cooldown
public static final long DEFAULT_COOLDOWN_MS = 5L * 60 * 1000; // 5 minutos

public boolean isCooldownElapsed(String partitionId) {
    Long last = lastSplitTime.get(partitionId);
    if (last == null) return true; // nunca foi dividida — pode dividir
    return (System.currentTimeMillis() - last) > cooldownMs;
}
```

Sem o cooldown, uma partição com alta carga poderia ser dividida repetidamente em segundos, criando dezenas de partições minúsculas e sobrecarregando o `MetadataService` com atualizações.

---

## Seção 14: TransactionCoordinator — Transações Multi-Item

### 14.1 Protocolo prepare/commit com timestamp ordering

O `TransactionCoordinator` implementa um protocolo de **duas fases** (2PC — Two-Phase Commit) com timestamp ordering para garantir serialização:

**Fase 1 — Prepare**: valida todas as operações sem aplicar nenhuma. Verifica limites (100 itens, 4 MB), precondições (ConditionalWrite) e conflitos de timestamp. Se qualquer operação falhar na validação, a transação é cancelada com `TransactionCanceledException` listando os motivos por item.

**Fase 2 — Commit**: se todas as operações passaram no Prepare, aplica todas via `WritePipeline`. As operações são aplicadas em ordem, cada uma gerando um `WALEntry` com o timestamp da transação.

**Abort**: se o Prepare detectar falhas, nenhuma operação é aplicada. O estado da tabela permanece inalterado.

```java
// TransactionCoordinator.java — protocolo 2PC
public TransactWriteResult transactWriteItems(TransactWriteRequest request,
                                               List<PartitionContext> partitionContexts) {
    validateLimits(request); // verifica 100 itens e 4 MB

    String txId = UUID.randomUUID().toString();
    long txTimestamp = System.currentTimeMillis();

    // Persiste metadados in-flight para recovery em caso de crash do coordinator
    transactionRepository.saveInFlight(new TransactionMetadata(txId, txTimestamp, "PREPARING"));

    try {
        // Fase 1: Prepare — valida todas as operações
        List<String> cancellationReasons = prepare(request, partitionContexts, txTimestamp);
        if (!cancellationReasons.isEmpty()) {
            transactionRepository.delete(txId);
            throw new TransactionCanceledException(cancellationReasons);
        }

        // Fase 2: Commit — aplica todas as operações
        commit(request, partitionContexts, txTimestamp);

        transactionRepository.delete(txId);
        return new TransactWriteResult(true);

    } catch (TransactionCanceledException e) {
        transactionRepository.delete(txId);
        throw e; // propaga para o cliente
    }
}
```

### 14.2 Limites: 100 itens e 4 MB

```java
// TransactionCoordinator.java — limites configuráveis
static final int DEFAULT_MAX_ITEMS     = 100;
static final int DEFAULT_MAX_SIZE_BYTES = 4 * 1024 * 1024; // 4 MB

private void validateLimits(TransactWriteRequest request) {
    int count = request.getOperations().size();
    if (count > maxItems) {
        throw new ValidationException(
            "TransactWriteItems exceeds maximum item count: " + count + " > " + maxItems);
    }
    long totalSize = estimateTotalSize(request);
    if (totalSize > maxSizeBytes) {
        throw new ValidationException(
            "TransactWriteItems exceeds maximum size: " + totalSize + " bytes > " + maxSizeBytes);
    }
}
```

Por que esses limites existem:
- **100 itens**: limita o número de partições envolvidas na transação, reduzindo a janela de conflito e o tempo de bloqueio.
- **4 MB**: evita que uma única transação consuma toda a memória do coordinator e sobrecarregue o WAL.

### 14.3 Command pattern no TransactionCoordinator

Cada operação dentro da transação é encapsulada como um `WriteCommand` (padrão **Command**, GoF) e executada via `WritePipeline`. Os metadados da transação são persistidos no `TransactionRepository` para recovery:

```java
// TransactionCoordinator.java — commit via WritePipeline
private void applyOperation(DynamoDBOperation op, PartitionContext ctx, long txTimestamp) {
    if (op instanceof PutItemRequest put) {
        writePipeline.execute(
            new PutItemCommand(ctx.getPartitionId(), put.getPartitionKey(),
                null, put.getItem(), txTimestamp), ctx);

    } else if (op instanceof DeleteItemRequest delete) {
        writePipeline.execute(
            new DeleteItemCommand(ctx.getPartitionId(), delete.getPartitionKey(),
                delete.getSortKey(), txTimestamp), ctx);

    } else if (op instanceof UpdateItemRequest update) {
        writePipeline.execute(
            new UpdateItemCommand(ctx.getPartitionId(), update.getPartitionKey(),
                update.getSortKey(), update.getExpressionAttributeValues(), txTimestamp), ctx);
    }
}
```

### 14.4 Exemplo concreto: transferência de saldo

```java
// Cenário: transferir R$50 da conta "conta-A" para "conta-B"
// Ambas as contas estão na tabela "Contas" com PK=contaId

TransactWriteRequest transferencia = new TransactWriteRequest(List.of(
    // Debita R$50 da conta A (com condição: saldo >= 50)
    new UpdateItemRequest("Contas", "conta-A", null,
        "SET saldo = saldo - :valor",
        Map.of(":valor", new AttributeValue(NUMBER, "50"),
               ":minimo", new AttributeValue(NUMBER, "50")),
        "saldo >= :minimo"), // ConditionExpression

    // Credita R$50 na conta B
    new UpdateItemRequest("Contas", "conta-B", null,
        "SET saldo = saldo + :valor",
        Map.of(":valor", new AttributeValue(NUMBER, "50")),
        null) // sem condição
));

try {
    TransactWriteResult result = transactionCoordinator.transactWriteItems(
        transferencia, List.of(ctxContaA, ctxContaB));
    // Transferência concluída — ambas as contas atualizadas atomicamente

} catch (TransactionCanceledException e) {
    // Transferência cancelada — nenhuma conta foi modificada
    System.out.println("Motivos: " + e.getCancellationReasons());
    // Ex: ["Item 0: saldo insuficiente (saldo < 50)"]
}
```

### 14.5 TransactionCanceledException: motivos e reação do cliente

```java
public class TransactionCanceledException extends RuntimeException {
    private final List<String> cancellationReasons; // um motivo por item

    // Motivos comuns:
    // "Item 0: ConditionalCheckFailed — condição não satisfeita"
    // "Item 1: ItemSizeLimitExceeded — item excede 400 KB"
    // "Item 2: TransactionConflict — outro transaction em andamento"
}
```

Como o cliente deve reagir:
- **ConditionalCheckFailed**: a precondição não foi satisfeita (ex: saldo insuficiente). Não fazer retry automático — o estado do negócio precisa ser reavaliado.
- **TransactionConflict**: outro transaction está modificando o mesmo item. Fazer retry com backoff exponencial.
- **ValidationException** (antes do Prepare): os limites foram excedidos. Dividir a transação em partes menores.

O `TransactGetItems` usa `ConsistentRead=true` forçado para garantir isolamento serializável:

```java
// TransactionCoordinator.java — TransactGetItems com ConsistentRead forçado
public TransactGetResult transactGetItems(TransactGetRequest request, ...) {
    List<GetItemResult> results = new ArrayList<>();
    for (GetItemRequest get : request.getGets()) {
        // Força ConsistentRead independente do que o cliente pediu
        GetItemRequest consistentGet = new GetItemRequest(
            get.getTableId(), get.getPartitionKey(), get.getSortKey(),
            true, // consistentRead=true — sempre
            get.getProjectionExpression());
        results.add(itemOperationService.getItem(consistentGet));
    }
    return new TransactGetResult(results);
}
```

---

## Seção 15: Padrões GoF Aplicados — Visão Consolidada

### 15.1 Tabela consolidada

| Padrão | Componente | Problema resolvido |
|---|---|---|
| **State** | `TableStateHandler` + handlers concretos | Comportamento por estado do ciclo de vida da tabela sem `switch` gigante |
| **Builder** | `TableBuilder` | Construção passo a passo de `Table` com validação centralizada no `build()` |
| **Abstract Factory** | `StorageNodeAdapterFactory` | Troca de implementação (gRPC vs Mock) sem alterar o código que usa o adapter |
| **Adapter/Facade** | `GrpcStorageNodeAdapter` | Tradução da interface Java para chamadas gRPC ao C++, escondendo o transporte |
| **Command** | `WriteCommand` / `WALEntry` | Encapsulamento de operações de escrita como objetos serializáveis e reexecutáveis |
| **Observer** | `MetadataService`, `LeaderElectionService`, `CDCPipeline` | Notificação desacoplada de mudanças de estado para múltiplos consumidores |
| **Chain of Responsibility** | API Gateway (filtros AuthN → AuthZ → RateLimit → GAC) | Pipeline de validação onde cada filtro decide processar ou passar adiante |
| **Template Method** | `AutoAdmin.splitPartition()` | Esqueleto fixo do algoritmo de split com etapas customizáveis pela Strategy |
| **Strategy** | `SplitStrategy` (`SizeBasedSplitStrategy`, `ThroughputBasedSplitStrategy`) | Algoritmos intercambiáveis de decisão de split sem alterar o `AutoAdmin` |

### 15.2 Cada padrão com trecho de código

**State** — `TableStateHandler`:
```java
// Sem State: um switch em cada método do TableManager
// Com State: cada estado encapsula seu próprio comportamento
public interface TableStateHandler {
    Table onDelete(Table table); // ActiveStateHandler permite; CreatingStateHandler rejeita
    Table onUpdate(Table table);
}
// TableManager delega sem saber qual estado está ativo
TableStateHandler handler = handlers.get(table.getStatus());
table = handler.onDelete(table); // polimorfismo — sem if/switch
```

**Builder** — `TableBuilder`:
```java
// Sem Builder: construtor com 11 parâmetros — propenso a erros de ordem
// Com Builder: fluent API com validação centralizada
Table table = new TableBuilder()
    .tableName("Pedidos")
    .keySchema(pk, sk)
    .throughput(1000L, 500L)
    .addGSI(gsiDef)
    .build(); // lança IllegalStateException se campos obrigatórios ausentes
```

**Abstract Factory** — `StorageNodeAdapterFactory`:
```java
// Sem Abstract Factory: new GrpcStorageNodeAdapter() espalhado pelo código
// Com Abstract Factory: troca de implementação em um único lugar
StorageNodeAdapterFactory factory = isTest
    ? new MockStorageNodeAdapterFactory()   // testes: sem containers C++
    : new GrpcStorageNodeAdapterFactory();  // produção: gRPC real
StorageNodeAdapter adapter = factory.create(config); // mesmo código, comportamento diferente
```

**Adapter/Facade** — `GrpcStorageNodeAdapter`:
```java
// Sem Adapter: código Java cheio de lógica gRPC, Protobuf e tratamento de StatusRuntimeException
// Com Adapter: interface limpa, detalhes de transporte escondidos
adapter.appendWAL(entry);   // Java puro — sem saber que é gRPC por baixo
adapter.putItem(pk, sk, item);
adapter.getStatus();
```

**Command** — `WriteCommand` / `WALEntry`:
```java
// Sem Command: lógica de serialização e aplicação misturada no WritePipeline
// Com Command: cada operação sabe como se serializar e como se aplicar
WriteCommand cmd = new PutItemCommand(partitionId, pk, sk, item, timestamp);
WALEntry entry = cmd.toWALEntry(lsn);  // serializa para o log de Paxos
cmd.apply(leaderAdapter);              // aplica no B-Tree após quorum
```

**Observer** — `MetadataService`:
```java
// Sem Observer: MetadataService precisaria conhecer todos os RequestRouters para notificá-los
// Com Observer: desacoplamento total — MetadataService não sabe quem são os observers
metadataService.registerObserver(requestRouter1); // RequestRouter se registra
metadataService.registerObserver(requestRouter2);
// Quando o mapa muda:
metadataService.notifyObservers(event); // notifica todos sem conhecê-los
// Cada RequestRouter invalida seu cache independentemente
```

**Chain of Responsibility** — API Gateway:
```java
// Sem Chain: um método gigante com todos os checks misturados
// Com Chain: cada filtro tem uma responsabilidade única e pode ser adicionado/removido
FilterChain chain = new FilterChain(
    new AuthenticationFilter(),
    new AuthorizationFilter(),
    new RateLimitFilter(),
    new DynamoDBAdmissionFilter(gac)
);
chain.process(request); // cada filtro decide: processar ou lançar exceção
```

**Template Method** — `AutoAdmin.splitPartition()`:
```java
// Sem Template Method: lógica de split duplicada para cada tipo de split
// Com Template Method: esqueleto fixo, Strategy decide onde dividir
public SplitResult splitPartition(String partitionId, SplitStrategy strategy) {
    // Passo 1: snapshot (fixo)
    // Passo 2: strategy.chooseSplitPoint() ← customizável pela Strategy
    // Passo 3: cutover (fixo)
    // Passo 4: cleanup (fixo)
}
```

**Strategy** — `SplitStrategy`:
```java
// Sem Strategy: if/else no AutoAdmin para cada critério de split
// Com Strategy: algoritmo encapsulado, AutoAdmin não sabe qual está usando
SplitStrategy strategy = metrics.getSizeBytes() > THRESHOLD
    ? new SizeBasedSplitStrategy()
    : new ThroughputBasedSplitStrategy();
autoAdmin.splitPartition(partitionId, strategy); // mesmo código, decisão diferente
```

### 15.3 Por que cada padrão foi escolhido

**State vs switch**: um `switch` em `TableManager` cresceria a cada novo estado e misturaria lógica de estados diferentes no mesmo método. O State isola cada estado em sua própria classe — adicionar um novo estado (ex: `RESTORING`) não requer modificar os handlers existentes.

**Builder vs construtor**: `Table` tem 11 campos, alguns opcionais. Um construtor com 11 parâmetros é ilegível e propenso a erros de ordem. O Builder torna o código autoexplicativo e centraliza a validação.

**Abstract Factory vs `new` direto**: `new GrpcStorageNodeAdapter()` espalhado pelo código torna impossível testar sem containers C++ rodando. A factory permite injetar `MockStorageNodeAdapterFactory` nos testes sem alterar nenhum código de produção.

**Command vs chamada direta**: sem Command, o `WritePipeline` precisaria de um `if/else` para cada tipo de operação tanto na serialização quanto na aplicação. O Command encapsula ambas as responsabilidades no mesmo objeto.

**Observer vs chamada direta**: se o `MetadataService` chamasse diretamente `requestRouter.invalidateCache()`, ele precisaria conhecer todos os `RequestRouters` — um acoplamento forte que dificulta adicionar novos consumidores (ex: um monitor de métricas).

**Chain of Responsibility vs método único**: um método único de validação misturaria autenticação, autorização, rate limiting e admission control — difícil de testar, manter e reordenar. A Chain permite adicionar, remover e reordenar filtros sem alterar os outros.

**Template Method + Strategy**: o Template Method garante que o split sempre segue os 4 passos na ordem correta (evitando estados inconsistentes). A Strategy permite adicionar novos critérios de split (ex: `HotKeyBasedSplitStrategy`) sem modificar o `AutoAdmin`.

### 15.4 Como os padrões interagem

```
Observer (MetadataService) notifica RequestRouter
    → RequestRouter invalida cache
    → próxima requisição faz cache miss
    → RequestRouter consulta MetadataService (Observer novamente)

Template Method (AutoAdmin.splitPartition) usa Strategy (SplitStrategy)
    → Strategy decide o ponto de split
    → Template Method executa o cutover
    → cutover chama Observer (MetadataService.updatePartitionMap)
    → Observer notifica RequestRouters

Command (WriteCommand) é executado pelo WritePipeline
    → WritePipeline usa Abstract Factory (StorageNodeAdapterFactory)
    → Factory cria Adapter (GrpcStorageNodeAdapter)
    → Adapter traduz Command para gRPC
    → após commit, WritePipeline notifica CDCPipeline (Observer)
    → CDCPipeline notifica IndexManager e StreamManager (Observer)
```

---

## Seção 16: Property-Based Testing com jqwik e RapidCheck

### 16.1 O que é property-based testing e por que é valioso aqui

Testes unitários tradicionais verificam **exemplos específicos**: "dado este input, espero este output". Property-based testing (PBT) verifica **propriedades universais**: "para qualquer input válido, esta propriedade deve ser verdadeira".

A diferença é fundamental para sistemas distribuídos:

| Aspecto | Teste unitário | Property-based test |
|---|---|---|
| Input | Fixo, escolhido pelo desenvolvedor | Gerado aleatoriamente pelo framework |
| Cobertura | Casos que o desenvolvedor pensou | Casos que o desenvolvedor não pensou |
| Falhas encontradas | Bugs nos casos testados | Bugs em casos extremos (strings vazias, LSN=0, mapas com 1000 entradas) |
| Documentação | "Este input específico funciona" | "Esta propriedade vale para todos os inputs" |

Para serialização/deserialização (parsers, codecs, adaptadores Protobuf), a propriedade mais importante é o **round-trip**: `parse(serialize(x)) == x` para qualquer `x` válido. Um bug de round-trip significa que dados são corrompidos silenciosamente ao passar pela fronteira Java↔JSON ou Java↔Protobuf.

### 16.2 Propriedades testadas em Java (jqwik) — 8 round-trips

Todos os testes usam o framework **jqwik** com a anotação `@Property(tries = 100)` — cada propriedade é verificada com 100 inputs aleatórios gerados pelos `@Provide` arbitrários.

| Classe de teste | Propriedade verificada | Serializer/Parser |
|---|---|---|
| `TableDefinitionRoundTripPropertyTest` | `parse(serialize(Table)) == Table` | `TableDefinitionSerializer` / `TableDefinitionParser` |
| `WALEntryRoundTripPropertyTest` | `parse(serialize(WALEntry)) == WALEntry` | `WALEntrySerializer` / `WALEntryParser` |
| `PartitionMapRoundTripPropertyTest` | `parse(serialize(PartitionMap)) == PartitionMap` | `PartitionMapSerializer` / `PartitionMapParser` |
| `StorageNodeStatusRoundTripPropertyTest` | `parse(serialize(StorageNodeStatus)) == StorageNodeStatus` | `StorageNodeStatusSerializer` / `StorageNodeStatusParser` |
| `TokenBucketStateRoundTripPropertyTest` | `parse(serialize(TokenBucketState)) == TokenBucketState` | `TokenBucketStateSerializer` / `TokenBucketStateParser` |
| `ItemRoundTripPropertyTest` | `parse(serialize(Item)) == Item` | `ItemSerializer` / `ItemParser` |
| `GSIDefinitionRoundTripPropertyTest` | `parse(serialize(GSIDefinition)) == GSIDefinition` | `GSIDefinitionSerializer` / `GSIDefinitionParser` |
| `StreamRecordRoundTripPropertyTest` | `parse(serialize(StreamRecord)) == StreamRecord` | `StreamRecordSerializer` / `StreamRecordParser` |

### 16.3 Propriedades testadas em C++ (RapidCheck) — 15 propriedades

| Arquivo de teste | Propriedade | Requisito |
|---|---|---|
| `wal_test.cpp` | Round-trip WAL: `read(append(entry))` preserva todos os campos | Req 2.2, 2.3 |
| `wal_test.cpp` | ReadWAL com LSN inválido lança `std::out_of_range` | Req 2.4 |
| `wal_test.cpp` | `truncatePrefix(k)` remove entradas com LSN < k | Req 2.6 |
| `wal_test.cpp` | CRC32: payload corrompido lança `DATA_LOSS` | Req 2.7 |
| `btree_test.cpp` | Consistência put/get: `get(put(pk, sk, item))` retorna `item` | Req 3.x |
| `btree_test.cpp` | GetItem inexistente retorna `found=false` | Req 3.x |
| `btree_test.cpp` | DeleteItem idempotente: `delete(delete(pk, sk))` não lança | Req 3.x |
| `btree_test.cpp` | RangeScan correto: retorna apenas itens no intervalo, ordenados | Req 3.x |
| `recovery_test.cpp` | Crash recovery: estado após recovery == estado antes do crash | Req 4.x |
| `recovery_test.cpp` | Checkpoint LSN: após checkpoint, `lastCheckpointLsn() == latestLsn()` | Req 4.x |
| `crypto_test.cpp` | Criptografia em repouso: dados criptografados ≠ plaintext | Req 5.x |
| `crypto_test.cpp` | Round-trip encrypt/decrypt: `decrypt(encrypt(data)) == data` | Req 5.x |
| `integration_test.cpp` | GetStatus campos: todos os campos obrigatórios presentes e válidos | Req 6.x |
| `integration_test.cpp` | Java↔Protobuf round-trip: `fromProto(toProto(entry)) == entry` | Req 7.x |
| `page_manager_test.cpp` | CRC32 por página: página corrompida lança `DATA_LOSS` | Req 2.7 |

### 16.4 Exemplo completo: jqwik (Java)

```java
// WALEntryRoundTripPropertyTest.java
class WALEntryRoundTripPropertyTest {

    private final WALEntrySerializer serializer = new WALEntrySerializer();
    private final WALEntryParser parser = new WALEntryParser();

    @Property(tries = 100)
    void roundTripPreservesWALEntry(@ForAll("walEntries") WALEntry original) {
        String json = serializer.serialize(original);
        WALEntry parsed = parser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError(
                "Round-trip failed.\n  original: " + original + "\n  parsed:   " + parsed);
        }
    }

    @Provide
    Arbitrary<WALEntry> walEntries() {
        return Combinators.combine(
            Arbitraries.longs().between(0, Long.MAX_VALUE / 2),  // lsn
            id("part-"),                                          // partitionId
            Arbitraries.of(OperationType.values()),              // operationType
            safeString(),                                         // partitionKey
            safeString().optional().map(opt -> opt.orElse(null)),// sortKey (nullable)
            attributeMaps(),                                      // item
            Arbitraries.longs().between(0, Long.MAX_VALUE / 2),  // timestamp
            safeString()                                          // checksum
        ).as(WALEntry::new);
    }

    // Gera strings seguras (apenas a-z) para evitar problemas de encoding JSON
    private Arbitrary<String> safeString() {
        return Arbitraries.strings()
            .withCharRange('a', 'z')
            .ofMinLength(1).ofMaxLength(16);
    }

    private Arbitrary<Map<String, AttributeValue>> attributeMaps() {
        return attributeValue().list().ofMaxSize(5).map(entries -> {
            Map<String, AttributeValue> map = new LinkedHashMap<>();
            for (int i = 0; i < entries.size(); i++) {
                map.put("attr" + i, entries.get(i));
            }
            return map;
        });
    }
}
```

### 16.5 Exemplo completo: RapidCheck (C++)

```cpp
// wal_test.cpp — Property 1: Round-trip WAL
RC_GTEST_FIXTURE_PROP(WalTest, AppendReadRoundTrip, ()) {
    // Gera um WalEntry aleatório com strings ASCII printáveis
    const WalEntry original = *genWalEntry();

    auto wal = makeWal();
    const int64_t lsn = wal->append(original); // persiste com fsync

    const WalEntry readBack = wal->read(lsn);  // lê do disco

    // LSN é atribuído pelo WAL — compara todos os outros campos
    RC_ASSERT(readBack.partitionKey  == original.partitionKey);
    RC_ASSERT(readBack.sortKey       == original.sortKey);
    RC_ASSERT(readBack.partitionId   == original.partitionId);
    RC_ASSERT(readBack.operationType == original.operationType);
    RC_ASSERT(readBack.timestamp     == original.timestamp);
    RC_ASSERT(readBack.item          == original.item);
}

// Gerador de WalEntry com strings ASCII printáveis (0x20-0x7E)
// Necessário porque Protobuf exige UTF-8 válido nos campos string
static auto genWalEntry() {
    return rc::gen::build<WalEntry>(
        rc::gen::set(&WalEntry::partitionKey,  genAsciiString()),
        rc::gen::set(&WalEntry::sortKey,       genAsciiString()),
        rc::gen::set(&WalEntry::partitionId,   genAsciiString()),
        rc::gen::set(&WalEntry::timestamp,     rc::gen::arbitrary<int64_t>()),
        rc::gen::set(&WalEntry::operationType, rc::gen::element(
            OperationType::PUT_ITEM,
            OperationType::UPDATE_ITEM,
            OperationType::DELETE_ITEM))
    );
}
```

### 16.5 Por que round-trip é especialmente importante para parsers e serializers

Um bug de round-trip em um serializer pode ser silencioso e devastador:

1. **Corrupção silenciosa**: `serialize(item)` produz JSON válido, mas `parse(json)` retorna um objeto diferente. O sistema não lança exceção — simplesmente armazena dados errados.

2. **Fronteiras de sistema**: dados cruzam fronteiras Java↔JSON (API REST), Java↔Protobuf (gRPC para C++), Java↔disco (checkpoint). Cada fronteira é um ponto de falha potencial.

3. **Casos extremos**: strings com caracteres especiais (`\n`, `"`, `\u0000`), números muito grandes, mapas vazios, listas com 1000 elementos — casos que testes manuais raramente cobrem mas que o PBT gera automaticamente.

4. **Regressões**: uma mudança no serializer pode quebrar o round-trip para um subconjunto de inputs. O PBT detecta isso imediatamente na próxima execução.

Para executar os testes Java:
```bash
mvn test -pl . -Dtest="*RoundTripPropertyTest"
```

Para executar os testes C++ (via finch):
```bash
finch build -t storage-node-test -f storage-node/Dockerfile.test storage-node/
finch run --rm storage-node-test
```

---

## Seção 17: Containerização com finch e Integração com Compute

### 17.1 Dockerfile.storage-node com multi-stage build

O `Dockerfile.storage-node` usa **multi-stage build** para separar o ambiente de compilação C++ do runtime mínimo:

```dockerfile
# Estágio 1: compilação C++ com todas as dependências de build
FROM ubuntu:22.04 AS builder
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y \
    build-essential cmake git \
    libssl-dev zlib1g-dev \
    libprotobuf-dev protobuf-compiler \
    libgrpc++-dev protobuf-compiler-grpc \
    pkg-config ca-certificates \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY proto/ proto/
COPY storage-node/src/ storage-node/src/
COPY storage-node/CMakeLists.txt storage-node/

WORKDIR /app/storage-node
RUN cmake -B build -DCMAKE_BUILD_TYPE=Release \
    && cmake --build build --target storage_node -j$(nproc)

# Estágio 2: runtime mínimo — apenas o binário compilado
FROM ubuntu:22.04
RUN apt-get update && apt-get install -y \
    libssl3 libprotobuf23 libgrpc++1 \
    && rm -rf /var/lib/apt/lists/*

COPY --from=builder /app/storage-node/build/storage_node /usr/local/bin/storage_node
RUN mkdir -p /data

# Variáveis de ambiente com valores padrão
ENV NODE_ID=storage-node-default
ENV PORT=9090
ENV DATA_DIR=/data
# ENCRYPTION_KEY não tem padrão — ausente = modo passthrough (sem criptografia)

EXPOSE 9090
CMD ["sh", "-c", "/usr/local/bin/storage_node"]
```

O multi-stage build reduz drasticamente o tamanho da imagem final: o estágio de build inclui compiladores, headers e ferramentas (~2 GB); o estágio de runtime inclui apenas as bibliotecas dinâmicas necessárias (~200 MB).

### 17.2 Comandos finch para build e execução

```bash
# Build da imagem
finch build -t storage-node:latest -f Dockerfile.storage-node .

# Execução básica (sem criptografia, dados em /tmp/sn-data)
finch run -d \
  --name sn-001 \
  -e NODE_ID=sn-001 \
  -e PORT=9090 \
  -e DATA_DIR=/data \
  -p 9090:9090 \
  -v /tmp/sn-data:/data \
  storage-node:latest

# Execução com criptografia AES-256-GCM
finch run -d \
  --name sn-002 \
  -e NODE_ID=sn-002 \
  -e PORT=9091 \
  -e ENCRYPTION_KEY=0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20 \
  -e DATA_DIR=/data \
  -p 9091:9091 \
  -v /tmp/sn-002-data:/data \
  storage-node:latest

# Verificar logs
finch logs sn-001

# Parar e remover
finch stop sn-001 && finch rm sn-001
```

### 17.3 Como o StorageNodeManager lança containers via com.mycloud.compute

O `StorageNodeManager` não usa finch diretamente — ele delega para o `ComputeAPI.runInstances()`, que por sua vez usa finch como runtime de container via `ContainerVMMProvider`. Isso garante isolamento de rede via VPC e integração com o Service Discovery:

```java
// StorageNodeManager.java — lançamento via ComputeAPI (RunInstances)
public StorageNodeInfo launchStorageNode(String availabilityZone, StorageNodeConfig config) {
    LaunchRequest launchRequest = new LaunchRequest(
        UUID.randomUUID().toString(),   // requestId
        "system",                        // accountId
        availabilityZone,
        UUID.randomUUID().toString(),    // clientToken (idempotência)
        "storage-node.medium",           // instanceTypeId
        "storage-node:latest",           // imageId — imagem finch
        "subnet-storage-" + availabilityZone, // subnetId — isolamento VPC
        Collections.emptyList(),         // securityGroupIds
        Collections.emptyList(),         // blockDeviceMappings
        buildUserData(nodeId, port, encryptionKey, dataDir), // env vars para o container
        1, 1,                            // minCount, maxCount
        null, availabilityZone,
        Map.of("service", "dynamodb-storage-node",
               "nodeId", nodeId,
               "runtime", "finch"),      // tags
        System.currentTimeMillis(),
        UUID.randomUUID().toString()
    );

    List<String> instanceIds = computeAPI.runInstances(launchRequest, systemPrincipal);
    // O ComputeAPI usa ContainerVMMProvider que executa:
    // finch run -d -e NODE_ID=... -e PORT=... -e DATA_DIR=... storage-node:latest
    // ...
}
```

### 17.4 Ciclo de vida de um storage node

```
1. Lançamento (launchStorageNode)
   → ComputeAPI.runInstances() → finch run storage-node:latest
   → StorageNode inicializa: CrashRecoveryManager.recover()
   → status: NodeHealth.STARTING
    ↓
2. Registro no Service Discovery
   → serviceRegistry.register(ServiceInstance)
   → outros componentes podem descobrir o nó via ServiceRegistry
   → status: NodeHealth.STARTING → HEALTHY (após health check)
    ↓
3. Health checks periódicos (StorageNodeManager.healthCheck)
   → gRPC GetStatus → StorageNodeStatus{health, diskUsage, walSize, lastCheckpointLsn}
   → se UNHEALTHY: AutoAdmin.healReplicationGroup() é notificado
    ↓
4. Substituição automática em falha (replaceUnhealthyNode)
   → terminateStorageNode(nodeId) → finch stop + finch rm
   → serviceRegistry.deregister(nodeId)
   → launchStorageNode(az, newConfig) → novo container finch
   → novo nó faz bootstrap via LogReplica (WAL sync com líder)
```

### 17.5 Por que finch em vez de docker

O projeto usa **finch** como runtime de container em vez de docker por três razões:

1. **Compatibilidade com macOS Apple Silicon**: finch usa Lima (Linux VM) e containerd como backend, com suporte nativo a ARM64. Docker Desktop requer licença comercial para uso empresarial.

2. **Integração com o ecossistema do projeto**: o `ContainerVMMProvider` do módulo compute já está implementado para finch. Usar docker exigiria uma implementação alternativa ou adaptação.

3. **CLI compatível**: finch implementa a mesma interface de linha de comando que docker (`finch build`, `finch run`, `finch stop`, etc.), tornando a migração transparente para scripts e documentação.

A única diferença prática para o desenvolvedor é substituir `docker` por `finch` em todos os comandos. O comportamento é idêntico.

---
