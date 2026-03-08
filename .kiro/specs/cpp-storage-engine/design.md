# Documento de Design — C++ Storage Engine

## Visão Geral

Este documento descreve o design técnico do **C++ Storage Engine**, o componente de armazenamento de baixo nível do sistema DynamoDB-Like Key-Value Store. O Storage Engine é um processo C++17 que executa dentro de containers gerenciados via `finch`, comunicando-se com o Java Control Plane exclusivamente via gRPC.

O sistema é composto por dois processos principais:
1. **Java Control Plane** — orquestra partições, roteamento, consenso Multi-Paxos e gerenciamento de ciclo de vida dos storage nodes
2. **C++ Storage Engine** — implementa persistência durável (WAL + B-Tree), criptografia em repouso (AES-256) e crash recovery

A comunicação entre os dois é mediada por um contrato Protobuf (`storage_node.proto`) compartilhado, onde o Java atua como cliente gRPC (`GrpcStorageNodeAdapter`) e o C++ como servidor (`StorageNodeServiceImpl`).

### Decisões de Design Principais

1. **Contrato Proto compartilhado**: O arquivo `.proto` reside em `proto/` na raiz do projeto, acessível tanto pelo Maven (plugin protobuf) quanto pelo CMake
2. **Espelhamento Java↔C++**: A organização do código C++ espelha a estrutura Java — uma classe por par de arquivos `.h/.cpp`, nomes descritivos, separação clara de responsabilidades
3. **`std::map` como B-Tree**: Utiliza `std::map` (red-black tree) para manter consistência didática com o `TreeMap` do `MockStorageNodeAdapter` Java
4. **WAL append-only com fsync**: Cada entrada é serializada, criptografada (se habilitado), escrita em disco e sincronizada via `fsync` antes de confirmar ao chamador
5. **Finch como runtime de container**: Todo build e execução utiliza `finch` (não docker), consistente com o `StorageNodeManager` Java existente

## Arquitetura

### Diagrama de Arquitetura de Alto Nível

```mermaid
graph TB
    subgraph "Java Control Plane"
        SM[StorageNodeManager]
        GA[GrpcStorageNodeAdapter]
        WP[WritePipeline]
        RP[ReadPipeline]
    end

    subgraph "Container finch: storage-node"
        subgraph "C++ Storage Engine"
            GRPC[gRPC Server<br/>StorageNodeServiceImpl]
            WAL[WriteAheadLog]
            BT[BTreeStore]
            CR[CrashRecoveryManager]
            CRYPTO[EncryptionManager]
            SR[StatusReporter]
        end
        DISK[(Disco /data)]
    end

    WP --> GA
    RP --> GA
    SM -->|"finch run"| GRPC
    GA -->|"gRPC :9090"| GRPC

    GRPC --> WAL
    GRPC --> BT
    GRPC --> CR
    GRPC --> SR

    WAL -->|"encrypt → fsync"| DISK
    BT -->|"checkpoint snapshot"| DISK
    CR -->|"replay WAL"| BT
    CRYPTO -.->|"AES-256"| WAL
    CRYPTO -.->|"AES-256"| BT
```

### Fluxo de Inicialização do Storage Engine

```mermaid
sequenceDiagram
    participant SM as StorageNodeManager (Java)
    participant F as finch
    participant SE as StorageEngine (C++)
    participant WAL as WriteAheadLog
    participant BT as BTreeStore
    participant GRPC as gRPC Server

    SM->>F: finch run storage-node:latest<br/>-e NODE_ID=sn-xxx -e PORT=9090
    F->>SE: Inicia processo C++
    SE->>SE: Lê variáveis de ambiente<br/>(NODE_ID, PORT, ENCRYPTION_KEY, DATA_DIR)
    SE->>SE: health = STARTING
    SE->>WAL: Inicializa WAL (abre/cria arquivo)
    SE->>BT: Inicializa BTreeStore (vazio)
    SE->>SE: Verifica existência de WAL anterior
    alt WAL existe
        SE->>WAL: Lê checkpoint.meta → lastCheckpointLSN
        SE->>WAL: Lê entradas a partir de lastCheckpointLSN
        loop Para cada entrada válida
            WAL->>BT: Reaplica operação (put/delete)
        end
    end
    SE->>SE: health = HEALTHY
    SE->>GRPC: Inicia servidor gRPC na porta PORT
    GRPC-->>SM: Pronto para receber requisições
```

### Fluxo de Escrita (PutItem)

```mermaid
sequenceDiagram
    participant GA as GrpcStorageNodeAdapter (Java)
    participant GRPC as StorageNodeServiceImpl (C++)
    participant WAL as WriteAheadLog
    participant BT as BTreeStore
    participant DISK as Disco

    GA->>GRPC: PutItem(partitionKey, sortKey, attributes)
    GRPC->>WAL: append(WALEntry{PUT_ITEM, pk, sk, attrs})
    WAL->>WAL: Serializa entrada (Protobuf binário)
    WAL->>WAL: Calcula CRC32 checksum
    WAL->>WAL: Criptografa (AES-256, se habilitado)
    WAL->>DISK: write() + fsync()
    WAL-->>GRPC: LSN atribuído
    GRPC->>BT: put(partitionKey, sortKey, attributes)
    BT->>BT: std::map insert/update
    GRPC-->>GA: OK (Empty response)
```

### Estrutura de Diretórios do Projeto

```
projeto-raiz/
├── proto/
│   └── storage_node.proto              # Contrato gRPC compartilhado
├── storage-node/                        # Projeto C++
│   ├── CMakeLists.txt                   # Build system principal
│   ├── src/
│   │   ├── main.cpp                     # Entry point
│   │   ├── model/
│   │   │   ├── Types.h                  # Enums e tipos básicos (NodeHealth, OperationType, AttributeType)
│   │   │   ├── WalEntry.h / .cpp        # Modelo WALEntry
│   │   │   ├── ItemResult.h / .cpp      # Modelo ItemResult
│   │   │   └── StorageNodeStatus.h/.cpp # Modelo StorageNodeStatus
│   │   ├── wal/
│   │   │   ├── WriteAheadLog.h / .cpp   # WAL append-only com fsync
│   │   │   └── WalSerializer.h / .cpp   # Serialização binária de entradas
│   │   ├── btree/
│   │   │   └── BTreeStore.h / .cpp      # B-Tree via std::map
│   │   ├── crypto/
│   │   │   └── EncryptionManager.h/.cpp # AES-256 CBC/GCM
│   │   ├── recovery/
│   │   │   └── CrashRecoveryManager.h/.cpp # Recovery + Checkpoint
│   │   └── grpc/
│   │       ├── StorageNodeServiceImpl.h/.cpp # Implementação do serviço gRPC
│   │       └── StatusReporter.h / .cpp  # Coleta métricas para GetStatus
│   └── test/
│       ├── wal_test.cpp
│       ├── btree_test.cpp
│       ├── crypto_test.cpp
│       ├── recovery_test.cpp
│       └── integration_test.cpp
├── src/main/java/...                    # Java Control Plane (existente)
├── Dockerfile.storage-node              # Multi-stage build C++ via finch
├── pom.xml                              # Maven (atualizado com deps gRPC)
└── docker-compose.yml                   # Atualizado com serviço storage-node
```

## Componentes e Interfaces

### 1. Contrato Proto (`storage_node.proto`)

O arquivo `.proto` define o contrato gRPC compartilhado entre Java (cliente) e C++ (servidor). Reside em `proto/storage_node.proto` na raiz do projeto.

```protobuf
syntax = "proto3";
package storagenode;
option java_package = "com.mycloud.dynamodb.storage.grpc";
option java_multiple_files = true;

import "google/protobuf/empty.proto";

// Enums
enum OperationType {
    OPERATION_TYPE_UNSPECIFIED = 0;
    PUT_ITEM = 1;
    UPDATE_ITEM = 2;
    DELETE_ITEM = 3;
}

enum AttributeType {
    ATTRIBUTE_TYPE_UNSPECIFIED = 0;
    STRING = 1;
    NUMBER = 2;
    BINARY = 3;
}

enum NodeHealth {
    NODE_HEALTH_UNSPECIFIED = 0;
    HEALTHY = 1;
    UNHEALTHY = 2;
    STARTING = 3;
    STOPPING = 4;
}

```protobuf
// Mensagens de domínio
message AttributeValueProto {
    AttributeType type = 1;
    string value = 2;  // STRING e NUMBER como string; BINARY como base64
}

message WalEntryProto {
    int64 lsn = 1;
    string partition_id = 2;
    OperationType operation_type = 3;
    string partition_key = 4;
    string sort_key = 5;           // vazio se não aplicável
    map<string, AttributeValueProto> item = 6;
    int64 timestamp = 7;
    string checksum = 8;
}

message ItemResultProto {
    string partition_key = 1;
    string sort_key = 2;           // vazio se não aplicável
    map<string, AttributeValueProto> attributes = 3;
    bool found = 4;
}

message SortKeyRangeProto {
    string start_key = 1;
    string end_key = 2;            // vazio = sem limite superior
}

message StorageNodeStatusProto {
    string node_id = 1;
    string availability_zone = 2;
    NodeHealth health = 3;
    int64 disk_usage_bytes = 4;
    int64 wal_size_bytes = 5;
    int64 last_checkpoint_lsn = 6;
    int64 uptime_ms = 7;
}
```

```protobuf
// Mensagens de Request/Response
message AppendWalRequest {
    WalEntryProto entry = 1;
}

message ReadWalRequest {
    int64 lsn = 1;
}

message ReadWalResponse {
    WalEntryProto entry = 1;
}

message PutItemRequest {
    string partition_key = 1;
    string sort_key = 2;
    map<string, AttributeValueProto> item = 3;
}

message GetItemRequest {
    string partition_key = 1;
    string sort_key = 2;
}

message GetItemResponse {
    ItemResultProto result = 1;
}

message DeleteItemRequest {
    string partition_key = 1;
    string sort_key = 2;
}

message RangeScanRequest {
    string partition_key = 1;
    SortKeyRangeProto range = 2;
}

message RangeScanResponse {
    repeated ItemResultProto results = 1;
}

message GetStatusResponse {
    StorageNodeStatusProto status = 1;
}

// Serviço
service StorageNodeService {
    rpc AppendWAL(AppendWalRequest) returns (google.protobuf.Empty);
    rpc ReadWAL(ReadWalRequest) returns (ReadWalResponse);
    rpc PutItem(PutItemRequest) returns (google.protobuf.Empty);
    rpc GetItem(GetItemRequest) returns (GetItemResponse);
    rpc DeleteItem(DeleteItemRequest) returns (google.protobuf.Empty);
    rpc RangeScan(RangeScanRequest) returns (RangeScanResponse);
    rpc GetStatus(google.protobuf.Empty) returns (GetStatusResponse);
    rpc Checkpoint(google.protobuf.Empty) returns (google.protobuf.Empty);
}
```

**Decisão**: `AttributeValue.value` é serializado como `string` no proto. Para tipo `STRING` e `NUMBER`, o valor é a representação textual direta. Para `BINARY`, o valor é codificado em base64. Isso simplifica a interoperabilidade cross-language e evita o uso de `oneof` ou `bytes` com semântica ambígua.

### 2. WriteAheadLog (C++)

Responsável pela persistência durável e sequencial de entradas de WAL.

```cpp
/**
 * @brief WAL append-only com fsync por registro e índice em memória.
 *
 * Cada entrada é serializada via WalSerializer, opcionalmente criptografada
 * via EncryptionManager, e escrita em disco com fsync imediato.
 * Um índice em memória (vector<offset>) permite acesso O(1) por LSN.
 */
class WriteAheadLog {
public:
    explicit WriteAheadLog(const std::string& dataDir,
                           std::shared_ptr<EncryptionManager> crypto);

    /** Adiciona entrada ao WAL, executa fsync, retorna LSN atribuído. */
    int64_t append(const WalEntry& entry);

    /** Lê entrada por LSN. Lança std::out_of_range se LSN inválido. */
    WalEntry read(int64_t lsn) const;

    /** Remove entradas com LSN < prefixLsn. */
    void truncatePrefix(int64_t prefixLsn);

    /** Retorna o LSN mais recente (0 se vazio). */
    int64_t latestLsn() const;

    /** Retorna tamanho do arquivo WAL em bytes. */
    int64_t sizeBytes() const;

    /** Carrega índice de offsets a partir do arquivo WAL existente. */
    void loadIndex();

    /** Retorna todas as entradas a partir de startLsn (inclusive). */
    std::vector<WalEntry> readFrom(int64_t startLsn) const;

private:
    std::string walFilePath_;
    std::shared_ptr<EncryptionManager> crypto_;
    std::vector<int64_t> offsetIndex_;  // offsetIndex_[lsn-1] = byte offset
    int64_t nextLsn_;
    mutable std::mutex mutex_;
    int fd_;  // file descriptor gerenciado via RAII
};
```

**Formato de entrada no disco**:
```
[4 bytes: tamanho do payload]
[N bytes: payload (serializado, opcionalmente criptografado)]
[4 bytes: CRC32 do payload]
```

### 3. BTreeStore (C++)

Armazenamento key-value em memória usando `std::map`, espelhando o `TreeMap` do Java.

```cpp
/**
 * @brief B-Tree em memória indexado por chave composta (partitionKey, sortKey).
 *
 * Utiliza std::map<string, std::map<string, AttributeMap>> para manter
 * consistência didática com o TreeMap do MockStorageNodeAdapter Java.
 */
class BTreeStore {
public:
    using AttributeMap = std::map<std::string, AttributeValue>;

    /** Insere ou substitui item. sortKey vazio ("") para tabelas sem sort key. */
    void put(const std::string& partitionKey,
             const std::string& sortKey,
             const AttributeMap& attributes);

    /** Retorna item ou std::nullopt se não encontrado. */
    std::optional<ItemResult> get(const std::string& partitionKey,
                                   const std::string& sortKey) const;

    /** Remove item. No-op se não existe. */
    void remove(const std::string& partitionKey,
                const std::string& sortKey);

    /** Range scan inclusivo por sortKey dentro de uma partição. */
    std::vector<ItemResult> rangeScan(const std::string& partitionKey,
                                      const std::string& startKey,
                                      const std::string& endKey) const;

    /** Limpa todos os dados (usado em crash recovery). */
    void clear();

    /** Serializa estado completo para snapshot (checkpoint). */
    std::string serialize() const;

    /** Restaura estado a partir de snapshot. */
    void deserialize(const std::string& data);

private:
    std::map<std::string, std::map<std::string, AttributeMap>> data_;
    mutable std::shared_mutex mutex_;  // readers-writer lock
};
```

**Decisão**: `endKey` vazio na `rangeScan` significa sem limite superior, consistente com `SortKeyRange.endKey == null` no Java. O sortKey `null` do Java é mapeado para string vazia `""` no C++, espelhando o comportamento do `MockStorageNodeAdapter`.

### 4. EncryptionManager (C++)

Gerencia criptografia AES-256 para dados em repouso.

```cpp
/**
 * @brief Gerenciador de criptografia AES-256 para dados em repouso.
 *
 * Utiliza OpenSSL para criptografia AES-256-GCM (preferido) ou CBC.
 * A chave é recebida via variável de ambiente ENCRYPTION_KEY.
 * Se a chave não está configurada, opera em modo transparente (passthrough).
 */
class EncryptionManager {
public:
    /** Inicializa com chave da variável de ambiente. */
    explicit EncryptionManager(const std::string& keyHex);

    /** Retorna true se criptografia está habilitada. */
    bool isEnabled() const;

    /** Criptografa dados. Retorna dados inalterados se desabilitado. */
    std::vector<uint8_t> encrypt(const std::vector<uint8_t>& plaintext) const;

    /** Descriptografa dados. Retorna dados inalterados se desabilitado. */
    std::vector<uint8_t> decrypt(const std::vector<uint8_t>& ciphertext) const;

private:
    bool enabled_;
    std::vector<uint8_t> key_;  // 32 bytes para AES-256
};
```

**Decisão**: AES-256-GCM é preferido sobre CBC por fornecer autenticação integrada (AEAD), eliminando a necessidade de HMAC separado. O formato criptografado inclui: `[12 bytes IV][N bytes ciphertext][16 bytes GCM tag]`.

### 5. CrashRecoveryManager (C++)

Coordena crash recovery e checkpoint.

```cpp
/**
 * @brief Gerencia crash recovery (replay do WAL) e checkpoint (snapshot do BTree).
 *
 * Na inicialização, lê checkpoint.meta para determinar o último LSN committed,
 * depois reaplica entradas do WAL a partir desse ponto no BTreeStore.
 */
class CrashRecoveryManager {
public:
    CrashRecoveryManager(const std::string& dataDir,
                         std::shared_ptr<WriteAheadLog> wal,
                         std::shared_ptr<BTreeStore> btree,
                         std::shared_ptr<EncryptionManager> crypto);

    /** Executa crash recovery. Retorna número de entradas reaplicadas. */
    int64_t recover();

    /** Persiste snapshot do BTree e atualiza checkpoint.meta. */
    void checkpoint();

    /** Retorna o LSN do último checkpoint. */
    int64_t lastCheckpointLsn() const;

private:
    std::string dataDir_;
    std::shared_ptr<WriteAheadLog> wal_;
    std::shared_ptr<BTreeStore> btree_;
    std::shared_ptr<EncryptionManager> crypto_;
    int64_t checkpointLsn_;

    void loadCheckpointMeta();
    void saveCheckpointMeta();
    void replayEntry(const WalEntry& entry);
};
```

### 6. StorageNodeServiceImpl (C++ gRPC Server)

Implementação do serviço gRPC que delega para os componentes internos.

```cpp
/**
 * @brief Implementação do serviço gRPC StorageNodeService.
 *
 * Cada RPC delega para o componente apropriado (WAL, BTree, Recovery, Status).
 * Traduz exceções internas em códigos de erro gRPC apropriados.
 */
class StorageNodeServiceImpl final : public StorageNodeService::Service {
public:
    StorageNodeServiceImpl(std::shared_ptr<WriteAheadLog> wal,
                           std::shared_ptr<BTreeStore> btree,
                           std::shared_ptr<CrashRecoveryManager> recovery,
                           std::shared_ptr<StatusReporter> status);

    grpc::Status AppendWAL(grpc::ServerContext* ctx,
                           const AppendWalRequest* req,
                           google::protobuf::Empty* resp) override;

    grpc::Status ReadWAL(grpc::ServerContext* ctx,
                         const ReadWalRequest* req,
                         ReadWalResponse* resp) override;

    grpc::Status PutItem(grpc::ServerContext* ctx,
                         const PutItemRequest* req,
                         google::protobuf::Empty* resp) override;

    grpc::Status GetItem(grpc::ServerContext* ctx,
                         const GetItemRequest* req,
                         GetItemResponse* resp) override;

    grpc::Status DeleteItem(grpc::ServerContext* ctx,
                            const DeleteItemRequest* req,
                            google::protobuf::Empty* resp) override;

    grpc::Status RangeScan(grpc::ServerContext* ctx,
                           const RangeScanRequest* req,
                           RangeScanResponse* resp) override;

    grpc::Status GetStatus(grpc::ServerContext* ctx,
                           const google::protobuf::Empty* req,
                           GetStatusResponse* resp) override;

    grpc::Status Checkpoint(grpc::ServerContext* ctx,
                            const google::protobuf::Empty* req,
                            google::protobuf::Empty* resp) override;

private:
    std::shared_ptr<WriteAheadLog> wal_;
    std::shared_ptr<BTreeStore> btree_;
    std::shared_ptr<CrashRecoveryManager> recovery_;
    std::shared_ptr<StatusReporter> status_;
    std::atomic<bool> ready_;  // false durante crash recovery
};
```

### 7. StatusReporter (C++)

Coleta métricas do sistema para responder `GetStatus`.

```cpp
/**
 * @brief Coleta métricas de saúde e recursos do StorageEngine.
 */
class StatusReporter {
public:
    StatusReporter(const std::string& nodeId,
                   const std::string& availabilityZone,
                   std::shared_ptr<WriteAheadLog> wal,
                   std::shared_ptr<CrashRecoveryManager> recovery);

    /** Retorna status atual do nó. */
    StorageNodeStatus getStatus() const;

    /** Define o estado de saúde atual. */
    void setHealth(NodeHealth health);

private:
    std::string nodeId_;
    std::string availabilityZone_;
    std::shared_ptr<WriteAheadLog> wal_;
    std::shared_ptr<CrashRecoveryManager> recovery_;
    std::atomic<NodeHealth> health_;
    std::chrono::steady_clock::time_point startTime_;
};
```

### 8. GrpcStorageNodeAdapter (Java — Atualização)

O `GrpcStorageNodeAdapter` existente (atualmente stub) será implementado como cliente gRPC real.

```java
/**
 * Adapter que traduz chamadas do Control Plane Java em RPCs gRPC
 * ao StorageNodeService C++.
 *
 * Gerencia ManagedChannel, conversão Java↔Protobuf e deadline de 5s.
 */
public class GrpcStorageNodeAdapter implements StorageNodeAdapter {

    private final StorageNodeConfig config;
    private final ManagedChannel channel;
    private final StorageNodeServiceGrpc.StorageNodeServiceBlockingStub stub;
    private final long deadlineMs;  // padrão: 5000

    public GrpcStorageNodeAdapter(StorageNodeConfig config) { ... }
    public GrpcStorageNodeAdapter(StorageNodeConfig config, long deadlineMs) { ... }

    // Conversores Java → Proto
    private static WalEntryProto toProto(WALEntry entry) { ... }
    private static AttributeValueProto toProto(AttributeValue av) { ... }
    private static SortKeyRangeProto toProto(SortKeyRange range) { ... }

    // Conversores Proto → Java
    private static WALEntry fromProto(WalEntryProto proto) { ... }
    private static AttributeValue fromProto(AttributeValueProto proto) { ... }
    private static ItemResult fromProto(ItemResultProto proto) { ... }
    private static StorageNodeStatus fromProto(StorageNodeStatusProto proto) { ... }

    // Implementação dos 8 métodos do StorageNodeAdapter
    // Cada um: converte args → proto, chama stub com deadline, converte resposta
    // Em caso de StatusRuntimeException: traduz para RuntimeException Java

    /** Fecha o ManagedChannel. */
    public void shutdown() { ... }
}
```

**Decisão**: Utiliza `BlockingStub` (síncrono) para manter compatibilidade com a interface `StorageNodeAdapter` existente que é síncrona. Deadline configurável (padrão 5s) evita bloqueio indefinido.

### 9. Diagrama de Classes C++

```mermaid
classDiagram
    class StorageNodeServiceImpl {
        -shared_ptr~WriteAheadLog~ wal_
        -shared_ptr~BTreeStore~ btree_
        -shared_ptr~CrashRecoveryManager~ recovery_
        -shared_ptr~StatusReporter~ status_
        -atomic~bool~ ready_
        +AppendWAL() Status
        +ReadWAL() Status
        +PutItem() Status
        +GetItem() Status
        +DeleteItem() Status
        +RangeScan() Status
        +GetStatus() Status
        +Checkpoint() Status
    }

    class WriteAheadLog {
        -string walFilePath_
        -shared_ptr~EncryptionManager~ crypto_
        -vector~int64_t~ offsetIndex_
        -int64_t nextLsn_
        -mutex mutex_
        +append(WalEntry) int64_t
        +read(int64_t) WalEntry
        +truncatePrefix(int64_t) void
        +readFrom(int64_t) vector~WalEntry~
        +latestLsn() int64_t
        +sizeBytes() int64_t
    }

    class BTreeStore {
        -map data_
        -shared_mutex mutex_
        +put(string, string, AttributeMap) void
        +get(string, string) optional~ItemResult~
        +remove(string, string) void
        +rangeScan(string, string, string) vector~ItemResult~
        +clear() void
        +serialize() string
        +deserialize(string) void
    }

    class EncryptionManager {
        -bool enabled_
        -vector~uint8_t~ key_
        +isEnabled() bool
        +encrypt(vector) vector
        +decrypt(vector) vector
    }

    class CrashRecoveryManager {
        -string dataDir_
        -shared_ptr~WriteAheadLog~ wal_
        -shared_ptr~BTreeStore~ btree_
        -int64_t checkpointLsn_
        +recover() int64_t
        +checkpoint() void
        +lastCheckpointLsn() int64_t
    }

    class StatusReporter {
        -string nodeId_
        -atomic~NodeHealth~ health_
        +getStatus() StorageNodeStatus
        +setHealth(NodeHealth) void
    }

    StorageNodeServiceImpl --> WriteAheadLog
    StorageNodeServiceImpl --> BTreeStore
    StorageNodeServiceImpl --> CrashRecoveryManager
    StorageNodeServiceImpl --> StatusReporter
    WriteAheadLog --> EncryptionManager
    CrashRecoveryManager --> WriteAheadLog
    CrashRecoveryManager --> BTreeStore
    CrashRecoveryManager --> EncryptionManager
    StatusReporter --> WriteAheadLog
    StatusReporter --> CrashRecoveryManager
```

## Modelos de Dados

### Modelos C++ (espelhando Java)

Os modelos C++ espelham fielmente os modelos Java, com adaptações idiomáticas para C++17.

#### Mapeamento Java → C++

| Java | C++ | Notas |
|------|-----|-------|
| `long` | `int64_t` | Protobuf `int64` |
| `String` | `std::string` | UTF-8 |
| `String` (nullable) | `std::string` | Vazio `""` = null |
| `Map<String, AttributeValue>` | `std::map<std::string, AttributeValue>` | Ordenado |
| `enum OperationType` | `enum class OperationType` | Scoped enum |
| `enum NodeHealth` | `enum class NodeHealth` | Scoped enum |
| `enum AttributeType` | `enum class AttributeType` | Scoped enum |
| `Object value` (em AttributeValue) | `std::string value` | Sempre string; NUMBER como texto, BINARY como base64 |

#### Structs C++

```cpp
// Types.h — Enums
enum class OperationType { PUT_ITEM, UPDATE_ITEM, DELETE_ITEM };
enum class AttributeType { STRING, NUMBER, BINARY };
enum class NodeHealth { HEALTHY, UNHEALTHY, STARTING, STOPPING };

// AttributeValue — valor tipado
struct AttributeValue {
    AttributeType type;
    std::string value;

    bool operator==(const AttributeValue& other) const;
};

// WalEntry — entrada do Write-Ahead Log
struct WalEntry {
    int64_t lsn;
    std::string partitionId;
    OperationType operationType;
    std::string partitionKey;
    std::string sortKey;  // vazio = null
    std::map<std::string, AttributeValue> item;
    int64_t timestamp;
    std::string checksum;

    bool operator==(const WalEntry& other) const;
};

// ItemResult — resultado de leitura
struct ItemResult {
    std::string partitionKey;
    std::string sortKey;  // vazio = null
    std::map<std::string, AttributeValue> attributes;
    bool found;

    bool operator==(const ItemResult& other) const;
};

// StorageNodeStatus — status do nó
struct StorageNodeStatus {
    std::string nodeId;
    std::string availabilityZone;
    NodeHealth health;
    int64_t diskUsageBytes;
    int64_t walSizeBytes;
    int64_t lastCheckpointLsn;
    int64_t uptimeMs;

    bool operator==(const StorageNodeStatus& other) const;
};

// SortKeyRange — intervalo para range scan
struct SortKeyRange {
    std::string startKey;
    std::string endKey;  // vazio = sem limite superior

    bool operator==(const SortKeyRange& other) const;
};
```

### Formato de Persistência do WAL

Cada entrada no arquivo WAL segue o formato binário:

```
┌─────────────────────────────────────────────┐
│ Header (4 bytes): tamanho do payload (LE)   │
├─────────────────────────────────────────────┤
│ Payload (N bytes):                          │
│   WalEntry serializado via Protobuf         │
│   (opcionalmente criptografado AES-256-GCM) │
├─────────────────────────────────────────────┤
│ CRC32 (4 bytes): checksum do payload (LE)   │
└─────────────────────────────────────────────┘
```

O índice em memória (`offsetIndex_`) armazena o byte offset do início de cada entrada, permitindo acesso O(1) por LSN.

### Formato do Checkpoint

O checkpoint consiste em dois arquivos no `DATA_DIR`:

1. **`checkpoint.meta`** — JSON simples:
```json
{
    "lastCheckpointLsn": 42,
    "timestamp": 1700000000000
}
```

2. **`checkpoint.snapshot`** — Estado serializado do BTreeStore:
   - Formato: Protobuf binário contendo todos os itens do BTree
   - Opcionalmente criptografado via AES-256-GCM (mesmo mecanismo do WAL)

### Formato Criptografado (AES-256-GCM)

```
┌──────────────────────────────────────┐
│ IV (12 bytes): nonce aleatório       │
├──────────────────────────────────────┤
│ Ciphertext (N bytes): dados cifrados │
├──────────────────────────────────────┤
│ GCM Tag (16 bytes): autenticação     │
└──────────────────────────────────────┘
```

### Build System

#### CMakeLists.txt (C++)

O CMake gerencia três targets principais:
- **`storage_engine_lib`**: Biblioteca estática com WAL, BTree, Crypto, Recovery, Models
- **`storage_node`**: Executável do servidor gRPC (linka com `storage_engine_lib`)
- **`storage_node_tests`**: Testes Google Test (linka com `storage_engine_lib`)

Dependências externas gerenciadas via `FetchContent` ou pacotes do sistema:
- gRPC e Protobuf (geração de código C++ a partir do `.proto`)
- OpenSSL (AES-256-GCM)
- Google Test (testes)

#### pom.xml (Java — Atualizações)

Novas dependências Maven:
- `io.grpc:grpc-netty-shaded` — transporte gRPC
- `io.grpc:grpc-protobuf` — serialização Protobuf
- `io.grpc:grpc-stub` — stubs gerados
- `com.google.protobuf:protobuf-java` — runtime Protobuf

Plugin `protobuf-maven-plugin` configurado para gerar código Java a partir de `proto/storage_node.proto`.

#### Dockerfile.storage-node (Multi-stage com finch)

```dockerfile
# Stage 1: Build — toolchain C++ completo
FROM ubuntu:22.04 AS build
RUN apt-get update && apt-get install -y \
    build-essential cmake g++ git \
    libgrpc++-dev libprotobuf-dev protobuf-compiler-grpc \
    libssl-dev pkg-config
WORKDIR /app
COPY proto/ proto/
COPY storage-node/ storage-node/
WORKDIR /app/storage-node
RUN cmake -B build -DCMAKE_BUILD_TYPE=Release && cmake --build build -j$(nproc)

# Stage 2: Runtime — mínimo
FROM ubuntu:22.04
RUN apt-get update && apt-get install -y libgrpc++1 libprotobuf23 libssl3 && \
    rm -rf /var/lib/apt/lists/*
COPY --from=build /app/storage-node/build/storage_node /usr/local/bin/
RUN mkdir -p /data
ENV DATA_DIR=/data PORT=9090
EXPOSE 9090
ENTRYPOINT ["storage_node"]
```

Build e execução via finch:
```bash
finch build -t storage-node:latest -f Dockerfile.storage-node .
finch run -e NODE_ID=sn-001 -e PORT=9090 -e DATA_DIR=/data storage-node:latest
```

## Propriedades de Corretude

*Uma propriedade é uma característica ou comportamento que deve ser verdadeiro em todas as execuções válidas de um sistema — essencialmente, uma declaração formal sobre o que o sistema deve fazer. Propriedades servem como ponte entre especificações legíveis por humanos e garantias de corretude verificáveis por máquina.*

### Propriedade 1: Round-trip WAL (append → read)

*Para qualquer* `WalEntry` válida, executar `appendWAL` seguido de `readWAL` com o LSN retornado deve produzir uma `WalEntry` semanticamente equivalente à original.

**Valida: Requisitos 2.2, 2.3, 10.6**

### Propriedade 2: ReadWAL com LSN inválido retorna NOT_FOUND

*Para qualquer* LSN que seja menor que 1 ou maior que o LSN mais recente do WAL, `readWAL` deve retornar erro gRPC `NOT_FOUND`.

**Valida: Requisitos 2.4**

### Propriedade 3: TruncatePrefix remove entradas anteriores

*Para qualquer* WAL com N entradas e um LSN de corte `k` (1 ≤ k ≤ N), após `truncatePrefix(k)`, todas as entradas com LSN < k devem ser inacessíveis (NOT_FOUND) e todas as entradas com LSN ≥ k devem permanecer legíveis e inalteradas.

**Valida: Requisitos 2.6**

### Propriedade 4: Integridade CRC32 do WAL

*Para qualquer* `WalEntry` escrita no WAL, o checksum CRC32 armazenado deve corresponder ao CRC32 recalculado sobre o payload serializado da entrada.

**Valida: Requisitos 2.7**

### Propriedade 5: Consistência put/get (last-write-wins)

*Para qualquer* sequência de operações `putItem` com a mesma chave composta (partitionKey, sortKey), `getItem` com essa chave deve retornar o item da operação `putItem` mais recente.

**Valida: Requisitos 3.2, 3.3, 10.4**

### Propriedade 6: GetItem para chave inexistente retorna found=false

*Para qualquer* partitionKey e sortKey que não foram inseridos no BTree (ou foram deletados), `getItem` deve retornar um resultado com `found = false`.

**Valida: Requisitos 3.4**

### Propriedade 7: DeleteItem remove item e é idempotente

*Para qualquer* item inserido via `putItem`, executar `deleteItem` com a mesma chave deve fazer com que `getItem` subsequente retorne `found = false`. Executar `deleteItem` em chave inexistente deve retornar sucesso sem erro.

**Valida: Requisitos 3.5**

### Propriedade 8: RangeScan retorna itens corretos e ordenados

*Para qualquer* conjunto de itens em uma partição e qualquer `SortKeyRange` [startKey, endKey], `rangeScan` deve retornar exatamente os itens cujo sortKey está dentro do intervalo inclusivo, ordenados por sortKey ascendente. Se endKey é vazio, deve retornar todos os itens a partir de startKey.

**Valida: Requisitos 3.6, 3.7**

### Propriedade 9: Durabilidade via crash recovery

*Para qualquer* sequência de operações `appendWAL` seguida de crash (reinício do processo), o crash recovery deve reconstruir o BTree com estado equivalente ao estado antes do crash — ou seja, `getItem` e `rangeScan` devem retornar os mesmos resultados que retornariam antes do crash.

**Valida: Requisitos 4.2, 10.5, NF-2.1**

### Propriedade 10: Checkpoint registra LSN correto

*Para qualquer* sequência de operações `appendWAL` seguida de `checkpoint`, o `lastCheckpointLSN` reportado deve ser igual ao LSN da última entrada do WAL no momento do checkpoint.

**Valida: Requisitos 4.3**

### Propriedade 11: Criptografia em repouso (dados no disco não contêm plaintext)

*Para qualquer* dado persistido em disco (entradas de WAL e snapshots de checkpoint) quando criptografia está habilitada, os bytes brutos no arquivo não devem conter o payload serializado em plaintext.

**Valida: Requisitos 5.1, 5.2**

### Propriedade 12: Round-trip de criptografia (encrypt → decrypt)

*Para qualquer* sequência de bytes, `decrypt(encrypt(data))` deve produzir dados idênticos ao original.

**Valida: Requisitos 5.3**

### Propriedade 13: GetStatus retorna todos os campos obrigatórios

*Para qualquer* configuração de nó (nodeId, availabilityZone), `getStatus` deve retornar um `StorageNodeStatus` com todos os campos preenchidos: nodeId correspondente ao configurado, availabilityZone correspondente, health válido, e valores numéricos não-negativos para diskUsageBytes, walSizeBytes, lastCheckpointLSN e uptimeMs.

**Valida: Requisitos 6.3**

### Propriedade 14: Round-trip Java↔Protobuf para objetos de domínio

*Para qualquer* objeto de domínio Java válido (`WALEntry`, `AttributeValue`, `ItemResult`, `StorageNodeStatus`, `SortKeyRange`), converter para mensagem Protobuf e converter de volta para objeto Java deve produzir um objeto equivalente ao original.

**Valida: Requisitos 1.5, 7.3, 7.6, 7.7, 7.8**

### Propriedade 15: Tradução de erros gRPC para exceções Java

*Para qualquer* código de erro gRPC retornado pelo StorageEngine C++, o `GrpcStorageNodeAdapter` deve lançar uma `RuntimeException` Java com mensagem descritiva contendo informação sobre o erro original.

**Valida: Requisitos 7.4**

## Tratamento de Erros

### Mapeamento de Erros C++ → gRPC

| Situação | Código gRPC | Mensagem |
|----------|-------------|----------|
| LSN não encontrado no WAL | `NOT_FOUND` | `"WAL entry not found for LSN: {lsn}"` |
| Checksum CRC32 inválido na leitura | `DATA_LOSS` | `"WAL entry corrupted at LSN: {lsn}, checksum mismatch"` |
| Requisição durante crash recovery | `UNAVAILABLE` | `"Storage engine is recovering, please retry"` |
| Exceção interna inesperada | `INTERNAL` | `"Internal error processing {rpc_name}"` |
| Parâmetros inválidos (ex: partitionKey vazio) | `INVALID_ARGUMENT` | `"partitionKey must not be empty"` |

### Mapeamento de Erros gRPC → Java (GrpcStorageNodeAdapter)

| Código gRPC | Exceção Java | Comportamento |
|-------------|-------------|---------------|
| `NOT_FOUND` | `RuntimeException("WAL entry not found: LSN {lsn}")` | Propagada ao chamador |
| `DATA_LOSS` | `RuntimeException("Data corruption detected: {msg}")` | Propagada ao chamador |
| `UNAVAILABLE` | `RuntimeException("Storage node unavailable: {msg}")` | Propagada (retry pelo chamador) |
| `INTERNAL` | `RuntimeException("Storage node internal error: {msg}")` | Propagada ao chamador |
| `DEADLINE_EXCEEDED` | `RuntimeException("Storage node timeout after {ms}ms")` | Deadline de 5s configurável |

### Estratégia de Tratamento no C++

1. **Exceções C++ não cruzam a fronteira gRPC**: Cada método do `StorageNodeServiceImpl` captura todas as exceções C++ e as traduz em `grpc::Status` apropriado
2. **RAII para recursos**: File descriptors, locks e memória são gerenciados via RAII, garantindo cleanup mesmo em caso de exceção
3. **Logging estruturado**: Cada erro é logado com nível WARNING ou ERROR, incluindo tipo de operação, duração e detalhes do erro
4. **Fail-fast na inicialização**: Se o diretório de dados não é acessível ou o WAL está irrecuperavelmente corrompido, o processo termina com código de saída não-zero

### Tratamento de Criptografia

- **Chave ausente/inválida**: O `EncryptionManager` inicia em modo passthrough (sem criptografia), logando WARNING
- **Falha de descriptografia**: Se um bloco não pode ser descriptografado (chave errada, dados corrompidos), retorna `DATA_LOSS` via gRPC
- **IV/nonce**: Gerado aleatoriamente por operação de criptografia via OpenSSL `RAND_bytes`, garantindo unicidade

## Estratégia de Testes

### Abordagem Dual: Testes Unitários + Testes de Propriedade

A estratégia de testes combina duas abordagens complementares:

1. **Testes unitários**: Verificam exemplos específicos, edge cases e condições de erro
2. **Testes de propriedade (property-based testing)**: Verificam propriedades universais com entradas geradas aleatoriamente

Ambos são necessários para cobertura abrangente: testes unitários capturam bugs concretos em cenários específicos, enquanto testes de propriedade verificam corretude geral através de randomização.

### Bibliotecas de Teste

| Linguagem | Testes Unitários | Testes de Propriedade | Mínimo de Iterações |
|-----------|-----------------|----------------------|---------------------|
| C++ | Google Test (gtest) | [RapidCheck](https://github.com/emil-e/rapidcheck) | 100 por propriedade |
| Java | JUnit 5 | jqwik (já presente no pom.xml) | 100 por propriedade |

**Decisão**: RapidCheck é a biblioteca de property-based testing mais madura para C++, com integração nativa com Google Test via `rc::gtest`. O jqwik já está configurado no projeto Java.

### Testes Unitários C++ (Google Test)

Foco em exemplos específicos, edge cases e condições de erro. Evitar excesso de testes unitários — as propriedades cobrem a variação de inputs.

#### WAL (`wal_test.cpp`)
- Append e read de uma entrada específica
- Read com LSN 0 e LSN negativo → exceção/NOT_FOUND
- Read com LSN além do último → exceção/NOT_FOUND
- Corrupção de checksum → DATA_LOSS (edge case do Requisito 2.8)
- TruncatePrefix com LSN = 1 (remove tudo)
- WAL vazio: latestLsn() == 0

#### BTree (`btree_test.cpp`)
- Put e get de um item específico
- Get de chave inexistente → found=false
- Delete de chave inexistente → sucesso
- RangeScan com partição vazia → lista vazia
- RangeScan com endKey vazio → todos a partir de startKey (edge case do Requisito 3.7)
- SortKey null (string vazia) → armazenado e recuperável

#### Crypto (`crypto_test.cpp`)
- Encrypt/decrypt de dados conhecidos
- Modo passthrough quando chave não configurada (edge case do Requisito 5.5)
- Chave inválida (tamanho errado) → modo passthrough com warning

#### Recovery (`recovery_test.cpp`)
- Recovery com WAL vazio → BTree permanece vazio
- Recovery com entradas PUT_ITEM → BTree reconstruído
- Recovery com entrada corrompida → entrada ignorada, recovery continua (edge case do Requisito 4.5)
- Checkpoint seguido de recovery → apenas entradas após checkpoint são reaplicadas

#### Integração C++ (`integration_test.cpp`)
- Ciclo completo via gRPC local: AppendWAL → ReadWAL → PutItem → GetItem → DeleteItem → RangeScan → GetStatus → Checkpoint
- Health = STARTING durante recovery, HEALTHY após

### Testes de Propriedade C++ (RapidCheck + Google Test)

Cada teste de propriedade referencia a propriedade do design document via tag no comentário. Mínimo 100 iterações por teste.

```cpp
// Feature: cpp-storage-engine, Property 1: Round-trip WAL (append → read)
RC_GTEST_PROP(WalPropertyTest, AppendReadRoundTrip, ()) {
    auto entry = *rc::gen::arbitrary<WalEntry>();
    auto lsn = wal->append(entry);
    auto read = wal->read(lsn);
    RC_ASSERT(read == entry);
}

// Feature: cpp-storage-engine, Property 5: Consistência put/get (last-write-wins)
RC_GTEST_PROP(BTreePropertyTest, PutGetConsistency, ()) {
    auto ops = *rc::gen::container<std::vector<PutOp>>(rc::gen::arbitrary<PutOp>());
    // Aplica todas as operações, depois verifica que get retorna o último valor
    // para cada chave
}

// Feature: cpp-storage-engine, Property 8: RangeScan retorna itens corretos e ordenados
RC_GTEST_PROP(BTreePropertyTest, RangeScanCorrectness, ()) {
    // Gera itens aleatórios, insere, executa rangeScan com range aleatório
    // Verifica: resultado contém exatamente os itens no range, ordenados
}

// Feature: cpp-storage-engine, Property 12: Round-trip encrypt/decrypt
RC_GTEST_PROP(CryptoPropertyTest, EncryptDecryptRoundTrip, ()) {
    auto data = *rc::gen::arbitrary<std::vector<uint8_t>>();
    auto encrypted = crypto->encrypt(data);
    auto decrypted = crypto->decrypt(encrypted);
    RC_ASSERT(decrypted == data);
}
```

### Testes de Propriedade Java (jqwik)

```java
// Feature: cpp-storage-engine, Property 14: Round-trip Java↔Protobuf
@Property(tries = 100)
void walEntryRoundTrip(@ForAll("validWalEntries") WALEntry entry) {
    WalEntryProto proto = GrpcStorageNodeAdapter.toProto(entry);
    WALEntry roundTripped = GrpcStorageNodeAdapter.fromProto(proto);
    assertThat(roundTripped).isEqualTo(entry);
}

// Feature: cpp-storage-engine, Property 15: Tradução de erros gRPC
@Property(tries = 100)
void grpcErrorTranslation(@ForAll("grpcStatusCodes") Status.Code code) {
    // Simula erro gRPC e verifica que RuntimeException é lançada
}
```

### Teste de Integração Java↔C++ (JUnit 5)

```java
@Test
void fullCycleIntegration() {
    // 1. finch build -t storage-node:latest -f Dockerfile.storage-node .
    // 2. finch run -e NODE_ID=test-node -e PORT=9090 storage-node:latest
    // 3. Conecta GrpcStorageNodeAdapter ao container
    // 4. Executa ciclo: appendWAL → readWAL → putItem → getItem
    //    → deleteItem → rangeScan → getStatus → checkpoint
    // 5. finch stop + finch rm
}
```

### Mapeamento Propriedades → Testes

| Propriedade | Tipo | Linguagem | Arquivo de Teste |
|-------------|------|-----------|-----------------|
| 1: Round-trip WAL | Property (RapidCheck) | C++ | `wal_test.cpp` |
| 2: ReadWAL LSN inválido | Property (RapidCheck) | C++ | `wal_test.cpp` |
| 3: TruncatePrefix | Property (RapidCheck) | C++ | `wal_test.cpp` |
| 4: Integridade CRC32 | Property (RapidCheck) | C++ | `wal_test.cpp` |
| 5: Put/Get consistency | Property (RapidCheck) | C++ | `btree_test.cpp` |
| 6: GetItem inexistente | Property (RapidCheck) | C++ | `btree_test.cpp` |
| 7: DeleteItem idempotente | Property (RapidCheck) | C++ | `btree_test.cpp` |
| 8: RangeScan correto | Property (RapidCheck) | C++ | `btree_test.cpp` |
| 9: Crash recovery | Property (RapidCheck) | C++ | `recovery_test.cpp` |
| 10: Checkpoint LSN | Property (RapidCheck) | C++ | `recovery_test.cpp` |
| 11: Criptografia em repouso | Property (RapidCheck) | C++ | `crypto_test.cpp` |
| 12: Encrypt/decrypt round-trip | Property (RapidCheck) | C++ | `crypto_test.cpp` |
| 13: GetStatus campos | Property (RapidCheck) | C++ | `integration_test.cpp` |
| 14: Java↔Protobuf round-trip | Property (jqwik) | Java | `GrpcStorageNodeAdapterPropertyTest.java` |
| 15: Erro gRPC → exceção Java | Property (jqwik) | Java | `GrpcStorageNodeAdapterPropertyTest.java` |


---

## Componentes Adicionais: PageFile, BufferPool e Integração WAL+PageFile

### Decisões de Design para os Novos Componentes

1. **PageFile como persistência primária**: O `btree.db` passa a ser a fonte de verdade para dados committed após checkpoint. O WAL continua sendo necessário para durabilidade de operações recentes (entre checkpoints).
2. **BufferPool como camada de cache**: Toda leitura/escrita de página passa pelo BufferPool, que absorve I/O repetido e consolida writes antes de flush.
3. **CRC32 por página**: Cada página carrega seu próprio checksum, permitindo detecção granular de corrupção sem precisar verificar o arquivo inteiro.
4. **FreeList no PageFileHeader**: Páginas liberadas são reutilizadas antes de estender o arquivo, evitando fragmentação e crescimento desnecessário.
5. **Recovery inteligente**: Após um checkpoint bem-sucedido, o recovery carrega o `btree.db` e replaya apenas o WAL posterior ao `lastCheckpointLsn`, reduzindo o tempo de startup.

### Estrutura de Diretórios Atualizada

```
storage-node/
├── src/
│   ├── pagefile/
│   │   ├── Page.h                  # Structs: PageFileHeader, InternalPage, LeafPage, PageType
│   │   ├── PageManager.h / .cpp    # Aloca, lê, escreve e libera páginas no btree.db
│   │   └── BufferPool.h / .cpp     # Cache LRU de páginas com dirty tracking
│   ├── btree/
│   │   └── BTreeStore.h / .cpp     # Atualizado: usa PageManager + BufferPool
│   └── recovery/
│       └── CrashRecoveryManager.h / .cpp  # Atualizado: integração WAL + PageFile
└── test/
    ├── page_manager_test.cpp        # Testes unitários e de propriedade para PageManager
    └── buffer_pool_test.cpp         # Testes unitários e de propriedade para BufferPool
```

### 10. Modelos de Página (`Page.h`)

Define os tipos e estruturas de dados para o sistema de páginas.

```cpp
/**
 * @brief Tipos de página no PageFile.
 */
enum class PageType : uint32_t {
    HEADER   = 0,  ///< PageFileHeader (PageId 0)
    INTERNAL = 1,  ///< Nó interno da B-Tree (chaves de separação + PageIds filhos)
    LEAF     = 2,  ///< Nó folha da B-Tree (chaves compostas + AttributeMap)
    FREE     = 3,  ///< Página na FreeList (não contém dados válidos)
};

static constexpr uint32_t PAGE_SIZE = 4096;       ///< Tamanho fixo de página em bytes
static constexpr uint64_t INVALID_PAGE_ID = 0xFFFFFFFFFFFFFFFFULL;

/**
 * @brief Cabeçalho comum a todas as páginas (primeiros bytes de cada página).
 */
struct PageHeader {
    uint64_t pageId;      ///< Identificador único da página (0-based)
    PageType  type;       ///< Tipo da página
    uint32_t  crc32;      ///< CRC32 calculado sobre os bytes após este campo
    uint32_t  dataSize;   ///< Bytes de dados válidos no payload
};

/**
 * @brief Página completa: cabeçalho + payload de dados.
 * Tamanho total sempre igual a PAGE_SIZE (4096 bytes).
 */
struct Page {
    PageHeader header;
    std::array<uint8_t, PAGE_SIZE - sizeof(PageHeader)> data;
};

/**
 * @brief Conteúdo da PageId 0 — metadados do PageFile.
 * Serializado no campo `data` de uma Page com type=HEADER.
 */
struct PageFileHeader {
    uint32_t             formatVersion;   ///< Versão do formato (atualmente 1)
    uint64_t             rootPageId;      ///< PageId da raiz da B-Tree
    uint64_t             totalPages;      ///< Total de páginas alocadas no arquivo
    std::vector<uint64_t> freeList;       ///< PageIds disponíveis para reutilização
};
```

**Decisão**: O `PageHeader` é fixo e precede todos os dados da página. O CRC32 é calculado sobre todos os bytes após o campo `crc32` (ou seja, sobre `dataSize` + `data`), permitindo verificação de integridade sem conhecer o tipo da página.

### 11. PageManager

Gerencia o arquivo `btree.db` com operações de I/O em granularidade de página.

```cpp
/**
 * @brief Gerencia o arquivo btree.db dividido em páginas de PAGE_SIZE bytes.
 *
 * Responsável por alocar, ler, escrever e liberar páginas. Mantém a FreeList
 * no PageFileHeader (PageId 0) e garante consistência via CRC32 por página.
 * Todas as operações são síncronas; o BufferPool é responsável pelo cache.
 */
class PageManager {
public:
    /**
     * @brief Abre ou cria o arquivo btree.db no diretório especificado.
     * Se o arquivo não existe, inicializa com PageFileHeader na PageId 0.
     */
    explicit PageManager(const std::string& dataDir);
    ~PageManager();  // Fecha o file descriptor via RAII

    /**
     * @brief Aloca uma nova página. Reutiliza da FreeList se disponível;
     * caso contrário, estende o arquivo. Retorna o PageId alocado.
     */
    uint64_t allocatePage();

    /**
     * @brief Lê a página com o PageId especificado do disco.
     * Verifica CRC32; lança std::runtime_error com DATA_LOSS se inválido.
     */
    Page readPage(uint64_t pageId) const;

    /**
     * @brief Escreve a página no disco na posição correspondente ao PageId.
     * Calcula e armazena CRC32 antes de escrever.
     */
    void writePage(const Page& page);

    /**
     * @brief Libera a página, adicionando seu PageId à FreeList.
     * Persiste o PageFileHeader atualizado com fsync.
     */
    void freePage(uint64_t pageId);

    /** Lê e desserializa o PageFileHeader da PageId 0. */
    PageFileHeader readHeader() const;

    /**
     * @brief Serializa e persiste o PageFileHeader na PageId 0 com fsync.
     * Chamado após qualquer modificação na FreeList ou rootPageId.
     */
    void writeHeader(const PageFileHeader& header);

    /** Retorna o tamanho atual do arquivo btree.db em bytes. */
    int64_t fileSizeBytes() const;

private:
    std::string filePath_;
    int         fd_;          ///< File descriptor gerenciado via RAII
    mutable std::mutex mutex_;

    /** Calcula o byte offset de uma página no arquivo. */
    static int64_t pageOffset(uint64_t pageId);

    /** Calcula CRC32 sobre os bytes de dados da página (excluindo o campo crc32). */
    static uint32_t computeCrc32(const Page& page);
};
```

**Decisão**: O `PageManager` não faz cache — é uma camada de I/O pura. Todo cache é responsabilidade do `BufferPool`. Isso mantém separação clara de responsabilidades e facilita testes unitários de cada camada.

### 12. BufferPool

Cache LRU de páginas em memória com rastreamento de dirty pages.

```cpp
/**
 * @brief Cache LRU de páginas em memória com dirty tracking e flush para disco.
 *
 * Mantém até maxPages_ páginas em cache. Quando o cache está cheio, aplica
 * política LRU: a página menos recentemente usada é evictada, com flush
 * para disco se for DirtyPage. Thread-safe via std::shared_mutex.
 */
class BufferPool {
public:
    /**
     * @brief Inicializa o BufferPool com capacidade máxima configurável.
     * @param pageManager  Referência ao PageManager para I/O em disco.
     * @param maxPages     Capacidade máxima do cache (padrão: 256).
     */
    explicit BufferPool(std::shared_ptr<PageManager> pageManager,
                        size_t maxPages = 256);

    /**
     * @brief Retorna a página do cache (cache hit) ou lê do disco (cache miss).
     * Atualiza a posição LRU da página acessada.
     */
    Page getPage(uint64_t pageId);

    /**
     * @brief Marca a página como dirty (modificada, flush pendente).
     * A página deve estar no cache; lança std::logic_error se não estiver.
     */
    void markDirty(uint64_t pageId);

    /**
     * @brief Escreve todas as DirtyPages em disco via PageManager e executa fsync.
     * Chamado antes de checkpoint para garantir durabilidade do btree.db.
     */
    void flushAll();

    /**
     * @brief Evicta a página LRU do cache, fazendo flush se for DirtyPage.
     * Chamado internamente quando o cache está cheio.
     */
    void evict();

    /** Retorna o número de páginas atualmente no cache. */
    size_t cacheSize() const;

    /** Retorna o número de DirtyPages no cache. */
    size_t dirtyCount() const;

private:
    std::shared_ptr<PageManager>                    pageManager_;
    size_t                                          maxPages_;
    std::list<uint64_t>                             lruList_;   ///< Front = MRU, Back = LRU
    std::unordered_map<uint64_t, Page>              cache_;
    std::unordered_map<uint64_t, std::list<uint64_t>::iterator> lruPos_;
    std::unordered_set<uint64_t>                    dirtySet_;
    mutable std::shared_mutex                       mutex_;

    /** Move a página para o front da lista LRU (mais recentemente usada). */
    void touchPage(uint64_t pageId);
};
```

**Decisão**: A lista LRU é implementada com `std::list<uint64_t>` + `std::unordered_map` para iteradores, garantindo eviction O(1). O `std::shared_mutex` permite leituras concorrentes de páginas distintas enquanto serializa writes e evictions.

### 13. BTreeStore Atualizado

O `BTreeStore` é atualizado para usar `PageManager` + `BufferPool` em vez de `std::map` em memória.

```cpp
/**
 * @brief B-Tree persistida em disco via PageManager + BufferPool.
 *
 * Substitui a implementação em memória (std::map) por navegação page-by-page:
 * root → InternalPages → LeafPages. Todas as modificações marcam páginas como
 * dirty no BufferPool; o flush é responsabilidade do CrashRecoveryManager
 * durante checkpoint.
 */
class BTreeStore {
public:
    using AttributeMap = std::map<std::string, AttributeValue>;

    explicit BTreeStore(std::shared_ptr<BufferPool> bufferPool,
                        std::shared_ptr<PageManager> pageManager);

    void put(const std::string& partitionKey,
             const std::string& sortKey,
             const AttributeMap& attributes);

    std::optional<ItemResult> get(const std::string& partitionKey,
                                   const std::string& sortKey) const;

    void remove(const std::string& partitionKey,
                const std::string& sortKey);

    std::vector<ItemResult> rangeScan(const std::string& partitionKey,
                                      const std::string& startKey,
                                      const std::string& endKey) const;

    /** Limpa todos os dados e reinicializa o PageFile (usado em recovery do zero). */
    void clear();

private:
    std::shared_ptr<BufferPool>   bufferPool_;
    std::shared_ptr<PageManager>  pageManager_;
    mutable std::shared_mutex     mutex_;

    /** Navega da raiz até a LeafPage que contém (ou deveria conter) a chave. */
    uint64_t findLeafPage(const std::string& compositeKey) const;

    /** Divide uma página cheia, atualizando o pai e o PageFileHeader se necessário. */
    void splitPage(uint64_t pageId, uint64_t parentPageId);

    /** Serializa AttributeMap para bytes (Protobuf binário). */
    static std::vector<uint8_t> serializeAttributes(const AttributeMap& attrs);

    /** Desserializa bytes para AttributeMap. */
    static AttributeMap deserializeAttributes(const std::vector<uint8_t>& data);
};
```

**Decisão**: A chave composta `(partitionKey, sortKey)` é concatenada com separador `\x00` para navegação na B-Tree, garantindo ordenação lexicográfica correta. O split de páginas cheias segue o algoritmo clássico de B-Tree: cria nova página, redistribui chaves, atualiza o pai.

### 14. CrashRecoveryManager Atualizado

O `CrashRecoveryManager` é atualizado para integrar WAL + PageFile com recovery inteligente.

```cpp
/**
 * @brief Gerencia crash recovery e checkpoint com integração WAL + PageFile.
 *
 * Protocolo de recovery:
 * 1. Se btree.db existe e PageFileHeader tem CRC32 válido: carrega estado do PageFile
 *    e replaya apenas WAL com LSN > lastCheckpointLsn.
 * 2. Se btree.db não existe ou está corrompido: inicia BTree vazio e replaya WAL completo.
 *
 * Protocolo de checkpoint:
 * 1. BufferPool::flushAll() — persiste DirtyPages no btree.db
 * 2. fsync(btree.db) — garante durabilidade
 * 3. Salva checkpoint.meta com LSN atual
 * 4. Trunca WAL até checkpoint LSN
 */
class CrashRecoveryManager {
public:
    CrashRecoveryManager(const std::string& dataDir,
                         std::shared_ptr<WriteAheadLog> wal,
                         std::shared_ptr<BTreeStore> btree,
                         std::shared_ptr<BufferPool> bufferPool,
                         std::shared_ptr<PageManager> pageManager,
                         std::shared_ptr<EncryptionManager> crypto);

    /**
     * @brief Executa crash recovery. Retorna número de entradas WAL reaplicadas.
     * Detecta automaticamente se btree.db é válido para recovery inteligente.
     */
    int64_t recover();

    /**
     * @brief Executa checkpoint ordenado: flushAll → fsync → checkpoint.meta → truncateWAL.
     */
    void checkpoint();

    /** Retorna o LSN do último checkpoint bem-sucedido. */
    int64_t lastCheckpointLsn() const;

private:
    std::string                       dataDir_;
    std::shared_ptr<WriteAheadLog>    wal_;
    std::shared_ptr<BTreeStore>       btree_;
    std::shared_ptr<BufferPool>       bufferPool_;
    std::shared_ptr<PageManager>      pageManager_;
    std::shared_ptr<EncryptionManager> crypto_;
    int64_t                           checkpointLsn_;

    /** Verifica se o btree.db existe e tem PageFileHeader com CRC32 válido. */
    bool isPageFileValid() const;

    void loadCheckpointMeta();
    void saveCheckpointMeta();
    void replayEntry(const WalEntry& entry);
};
```

### 15. Diagrama de Classes Atualizado (Novos Componentes)

```mermaid
classDiagram
    class PageManager {
        -string filePath_
        -int fd_
        -mutex mutex_
        +allocatePage() uint64_t
        +readPage(uint64_t) Page
        +writePage(Page) void
        +freePage(uint64_t) void
        +readHeader() PageFileHeader
        +writeHeader(PageFileHeader) void
        +fileSizeBytes() int64_t
    }

    class BufferPool {
        -shared_ptr~PageManager~ pageManager_
        -size_t maxPages_
        -list~uint64_t~ lruList_
        -unordered_map cache_
        -unordered_set dirtySet_
        -shared_mutex mutex_
        +getPage(uint64_t) Page
        +markDirty(uint64_t) void
        +flushAll() void
        +evict() void
        +cacheSize() size_t
        +dirtyCount() size_t
    }

    class BTreeStore {
        -shared_ptr~BufferPool~ bufferPool_
        -shared_ptr~PageManager~ pageManager_
        -shared_mutex mutex_
        +put(string, string, AttributeMap) void
        +get(string, string) optional~ItemResult~
        +remove(string, string) void
        +rangeScan(string, string, string) vector~ItemResult~
        +clear() void
    }

    class CrashRecoveryManager {
        -shared_ptr~WriteAheadLog~ wal_
        -shared_ptr~BTreeStore~ btree_
        -shared_ptr~BufferPool~ bufferPool_
        -shared_ptr~PageManager~ pageManager_
        -int64_t checkpointLsn_
        +recover() int64_t
        +checkpoint() void
        +lastCheckpointLsn() int64_t
        -isPageFileValid() bool
    }

    BufferPool --> PageManager
    BTreeStore --> BufferPool
    BTreeStore --> PageManager
    CrashRecoveryManager --> BufferPool
    CrashRecoveryManager --> PageManager
```

### 16. Fluxo de Checkpoint Atualizado

```mermaid
sequenceDiagram
    participant GRPC as StorageNodeServiceImpl
    participant CRM as CrashRecoveryManager
    participant BP as BufferPool
    participant PM as PageManager
    participant WAL as WriteAheadLog
    participant DISK as Disco

    GRPC->>CRM: checkpoint()
    CRM->>BP: flushAll()
    loop Para cada DirtyPage
        BP->>PM: writePage(page)
        PM->>DISK: pwrite() na posição correta
    end
    BP-->>CRM: todas DirtyPages escritas
    CRM->>PM: fsync(btree.db)
    PM->>DISK: fsync()
    CRM->>CRM: saveCheckpointMeta(currentLsn)
    CRM->>WAL: truncatePrefix(checkpointLsn)
    WAL->>DISK: trunca arquivo WAL
    CRM-->>GRPC: checkpoint concluído
```

### 17. Fluxo de Recovery Inteligente

```mermaid
sequenceDiagram
    participant SE as StorageEngine (main)
    participant CRM as CrashRecoveryManager
    participant PM as PageManager
    participant BP as BufferPool
    participant WAL as WriteAheadLog
    participant BT as BTreeStore

    SE->>CRM: recover()
    CRM->>CRM: loadCheckpointMeta() → lastCheckpointLsn
    CRM->>PM: isPageFileValid() → verifica CRC32 do PageFileHeader
    alt btree.db válido
        Note over CRM,BT: Recovery inteligente: carrega PageFile + replaya WAL parcial
        CRM->>BP: páginas já disponíveis via PageManager
        CRM->>WAL: readFrom(lastCheckpointLsn + 1)
        loop Para cada WAL entry com LSN > lastCheckpointLsn
            WAL->>BT: replayEntry(entry)
        end
    else btree.db inválido ou ausente
        Note over CRM,BT: Fallback: reconstrói do zero a partir do WAL completo
        CRM->>BT: clear()
        CRM->>WAL: readFrom(1)
        loop Para cada WAL entry
            WAL->>BT: replayEntry(entry)
        end
    end
    CRM-->>SE: número de entradas reaplicadas
```

## Propriedades de Corretude (Novos Componentes)

### Propriedade 16: Persistência direta (put → restart → get sem WAL replay)

*Para qualquer* sequência de operações `put` seguida de `checkpoint` (que executa `flushAll` + fsync no `btree.db`), criar um novo `BTreeStore` + `PageManager` apontando para o mesmo `btree.db` (simulando restart) deve retornar todos os itens inseridos via `get`, sem necessidade de replay do WAL.

**Valida: Requisitos 11.9**

### Propriedade 17: CRC32 de página detecta corrupção

*Para qualquer* página escrita no `btree.db`, corromper qualquer byte do payload (exceto o campo `crc32` em si) e tentar ler a página via `PageManager::readPage` deve lançar exceção com mensagem contendo `DATA_LOSS`.

**Valida: Requisitos 11.6**

### Propriedade 18: FreeList reutiliza páginas liberadas

*Para qualquer* sequência de `allocatePage` seguida de `freePage` em um subconjunto das páginas alocadas, as próximas chamadas a `allocatePage` devem retornar PageIds da FreeList antes de estender o arquivo com novas páginas.

**Valida: Requisitos 11.4, 11.5**

### Propriedade 19: BufferPool coalescência de writes

*Para qualquer* sequência de N modificações na mesma página (via `markDirty`) antes de `flushAll`, o `PageManager::writePage` deve ser chamado exatamente uma vez para essa página durante o `flushAll`, independentemente de N.

**Valida: Requisitos 12.8**

### Propriedade 20: Recovery inteligente não replaya entradas já no PageFile

*Para qualquer* sequência de operações `put` seguida de `checkpoint` (que persiste no `btree.db` e registra `lastCheckpointLsn`), seguida de mais operações `put` e então crash recovery: o recovery deve carregar o estado do `btree.db` e reaplicar apenas as entradas do WAL com LSN > `lastCheckpointLsn`, produzindo estado equivalente ao estado antes do crash.

**Valida: Requisitos 13.2, 13.6**

## Tratamento de Erros (Novos Componentes)

### Mapeamento de Erros Adicionais C++ → gRPC

| Situação | Código gRPC | Mensagem |
|----------|-------------|----------|
| CRC32 inválido ao ler página | `DATA_LOSS` | `"DATA_LOSS: page {pageId} corrupted, CRC32 mismatch"` |
| PageId fora dos limites do arquivo | `INTERNAL` | `"Invalid pageId {pageId}: file has {total} pages"` |
| btree.db corrompido na inicialização | `UNAVAILABLE` | `"PageFile corrupted, rebuilding from WAL"` (log warning, não erro gRPC) |
| BufferPool: markDirty em página não cacheada | `INTERNAL` | `"Cannot mark dirty: page {pageId} not in cache"` |

### Estratégia de Tratamento para PageFile

1. **Corrupção de página durante operação normal**: Lança exceção C++ que é capturada pelo `StorageNodeServiceImpl` e traduzida em `DATA_LOSS` gRPC
2. **Corrupção do PageFileHeader na inicialização**: O `CrashRecoveryManager` detecta via `isPageFileValid()`, loga warning e executa fallback (rebuild do zero a partir do WAL)
3. **Escrita parcial durante crash**: Detectada via CRC32 na próxima leitura; o recovery replaya o WAL para restaurar o estado correto
4. **BufferPool cheio com todas as páginas dirty**: O `evict()` faz flush da página LRU antes de evictar, garantindo que o cache nunca bloqueie

## Estratégia de Testes (Novos Componentes)

### Testes Unitários C++ — PageManager (`page_manager_test.cpp`)

- Criar PageManager em diretório temporário → arquivo `btree.db` criado com PageFileHeader válido
- `allocatePage()` → retorna PageId 1 (PageId 0 é o header)
- `writePage()` + `readPage()` com mesma página → dados idênticos (round-trip)
- `freePage()` + `allocatePage()` → PageId reutilizado da FreeList
- Corromper bytes de uma página no disco → `readPage()` lança exceção DATA_LOSS
- `readHeader()` + `writeHeader()` → round-trip do PageFileHeader

### Testes Unitários C++ — BufferPool (`buffer_pool_test.cpp`)

- `getPage()` com cache vazio → lê do disco (cache miss), insere no cache
- `getPage()` com página já no cache → retorna sem I/O (cache hit)
- `markDirty()` + `flushAll()` → página escrita no disco exatamente uma vez
- Cache cheio (N páginas) + `getPage()` de nova página → evicta LRU
- Cache cheio com DirtyPage LRU → flush antes de evict
- `flushAll()` com cache vazio → no-op sem erros

### Testes de Propriedade C++ (RapidCheck)

```cpp
// Feature: cpp-storage-engine, Property 16: Persistência direta
RC_GTEST_PROP(PageManagerPropertyTest, DirectPersistence, ()) {
    // Gera sequência aleatória de puts, executa checkpoint,
    // cria novo BTreeStore+PageManager no mesmo arquivo,
    // verifica que todos os itens são recuperáveis
}

// Feature: cpp-storage-engine, Property 17: CRC32 detecta corrupção
RC_GTEST_PROP(PageManagerPropertyTest, Crc32DetectsCorruption, ()) {
    // Aloca e escreve página aleatória, corrompe byte aleatório no payload,
    // verifica que readPage lança exceção DATA_LOSS
}

// Feature: cpp-storage-engine, Property 18: FreeList reutiliza páginas
RC_GTEST_PROP(PageManagerPropertyTest, FreeListReuse, ()) {
    // Aloca N páginas aleatórias, libera subconjunto aleatório,
    // verifica que próximas alocações reutilizam PageIds da FreeList
}

// Feature: cpp-storage-engine, Property 19: Coalescência de writes
RC_GTEST_PROP(BufferPoolPropertyTest, WriteCoalescence, ()) {
    // Modifica mesma página N vezes (N aleatório), chama flushAll,
    // verifica que writePage foi chamado exatamente 1 vez para essa página
}

// Feature: cpp-storage-engine, Property 20: Recovery inteligente
RC_GTEST_PROP(RecoveryPropertyTest, IntelligentRecovery, ()) {
    // Sequência aleatória de puts → checkpoint → mais puts → simula crash,
    // executa recovery, verifica estado equivalente ao pré-crash
}
```

### Mapeamento Propriedades → Testes (Atualizado)

| Propriedade | Tipo | Linguagem | Arquivo de Teste |
|-------------|------|-----------|-----------------|
| 1: Round-trip WAL | Property (RapidCheck) | C++ | `wal_test.cpp` |
| 2: ReadWAL LSN inválido | Property (RapidCheck) | C++ | `wal_test.cpp` |
| 3: TruncatePrefix | Property (RapidCheck) | C++ | `wal_test.cpp` |
| 4: Integridade CRC32 WAL | Property (RapidCheck) | C++ | `wal_test.cpp` |
| 5: Put/Get consistency | Property (RapidCheck) | C++ | `btree_test.cpp` |
| 6: GetItem inexistente | Property (RapidCheck) | C++ | `btree_test.cpp` |
| 7: DeleteItem idempotente | Property (RapidCheck) | C++ | `btree_test.cpp` |
| 8: RangeScan correto | Property (RapidCheck) | C++ | `btree_test.cpp` |
| 9: Crash recovery | Property (RapidCheck) | C++ | `recovery_test.cpp` |
| 10: Checkpoint LSN | Property (RapidCheck) | C++ | `recovery_test.cpp` |
| 11: Criptografia em repouso | Property (RapidCheck) | C++ | `crypto_test.cpp` |
| 12: Encrypt/decrypt round-trip | Property (RapidCheck) | C++ | `crypto_test.cpp` |
| 13: GetStatus campos | Property (RapidCheck) | C++ | `integration_test.cpp` |
| 14: Java↔Protobuf round-trip | Property (jqwik) | Java | `GrpcStorageNodeAdapterPropertyTest.java` |
| 15: Erro gRPC → exceção Java | Property (jqwik) | Java | `GrpcStorageNodeAdapterPropertyTest.java` |
| 16: Persistência direta | Property (RapidCheck) | C++ | `page_manager_test.cpp` |
| 17: CRC32 página detecta corrupção | Property (RapidCheck) | C++ | `page_manager_test.cpp` |
| 18: FreeList reutiliza páginas | Property (RapidCheck) | C++ | `page_manager_test.cpp` |
| 19: Coalescência de writes | Property (RapidCheck) | C++ | `buffer_pool_test.cpp` |
| 20: Recovery inteligente | Property (RapidCheck) | C++ | `recovery_test.cpp` |
