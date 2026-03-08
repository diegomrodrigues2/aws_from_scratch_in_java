# Plano de Implementação: C++ Storage Engine

## Visão Geral

Implementação incremental do C++ Storage Engine, partindo do contrato Proto e modelos de dados, passando pelos componentes core (WAL, BTree, Crypto, Recovery), servidor gRPC, cliente Java e finalizando com build system e containerização. Cada tarefa constrói sobre as anteriores, garantindo que não haja código órfão.

## Tarefas

- [x] 1. Definir contrato Proto e modelos de dados C++
  - [x] 1.1 Criar `proto/storage_node.proto` com serviço `StorageNodeService` (8 RPCs), enums (`OperationType`, `AttributeType`, `NodeHealth`) e todas as mensagens de domínio (`WalEntryProto`, `ItemResultProto`, `AttributeValueProto`, `SortKeyRangeProto`, `StorageNodeStatusProto`) e request/response
    - Utilizar `google.protobuf.Empty` para RPCs sem payload
    - Configurar `option java_package` e `option java_multiple_files`
    - _Requisitos: 1.1, 1.2, 1.3, 1.4_

  - [x] 1.2 Criar estrutura de diretórios `storage-node/src/model/` e implementar `Types.h` (enums `OperationType`, `AttributeType`, `NodeHealth`), `WalEntry.h/.cpp`, `ItemResult.h/.cpp`, `StorageNodeStatus.h/.cpp` e `SortKeyRange.h/.cpp` com structs, `operator==` e comentários Doxygen
    - Mapear tipos Java fielmente: `int64_t`, `std::string`, `std::map`, scoped enums
    - _Requisitos: 1.2, 1.3, 9.1, 9.2, 9.3, 9.4, 9.6_

- [x] 2. Implementar EncryptionManager (AES-256-GCM)
  - [x] 2.1 Criar `storage-node/src/crypto/EncryptionManager.h/.cpp` com construtor que recebe chave hex, métodos `isEnabled()`, `encrypt()` e `decrypt()` usando OpenSSL AES-256-GCM
    - Formato criptografado: `[12 bytes IV][N bytes ciphertext][16 bytes GCM tag]`
    - Modo passthrough se chave ausente ou inválida, com log de warning
    - RAII para contextos OpenSSL
    - _Requisitos: 5.1, 5.2, 5.3, 5.4, 5.5, 9.5, 9.6_

  - [x] 2.2 Escrever teste de propriedade para round-trip encrypt/decrypt
    - **Propriedade 12: Round-trip de criptografia (encrypt → decrypt)**
    - **Valida: Requisitos 5.3**

  - [x] 2.3 Escrever teste de propriedade para dados no disco não conterem plaintext
    - **Propriedade 11: Criptografia em repouso (dados no disco não contêm plaintext)**
    - **Valida: Requisitos 5.1, 5.2**

  - [x] 2.4 Escrever testes unitários para EncryptionManager
    - Encrypt/decrypt de dados conhecidos
    - Modo passthrough quando chave não configurada
    - Chave inválida (tamanho errado) → modo passthrough com warning
    - _Requisitos: 5.1, 5.3, 5.5_

- [x] 3. Implementar WriteAheadLog (WAL)
  - [x] 3.1 Criar `storage-node/src/wal/WalSerializer.h/.cpp` com serialização/deserialização binária de `WalEntry` via Protobuf
    - _Requisitos: 2.2, 9.2_

  - [x] 3.2 Criar `storage-node/src/wal/WriteAheadLog.h/.cpp` com WAL append-only: `append()` (serializa, calcula CRC32, criptografa, escreve + fsync), `read()` (busca por offset, descriptografa, verifica CRC32), `truncatePrefix()`, `latestLsn()`, `sizeBytes()`, `loadIndex()`, `readFrom()`
    - Formato no disco: `[4 bytes tamanho][N bytes payload][4 bytes CRC32]`
    - Índice em memória `vector<int64_t>` para acesso O(1) por LSN
    - RAII para file descriptor, mutex para thread safety
    - Integrar `EncryptionManager` para criptografia transparente
    - _Requisitos: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.8, 9.5, 9.6_

  - [x] 3.3 Escrever teste de propriedade para round-trip WAL (append → read)
    - **Propriedade 1: Round-trip WAL (append → read)**
    - **Valida: Requisitos 2.2, 2.3, 10.6**

  - [x] 3.4 Escrever teste de propriedade para ReadWAL com LSN inválido
    - **Propriedade 2: ReadWAL com LSN inválido retorna NOT_FOUND**
    - **Valida: Requisitos 2.4**

  - [x] 3.5 Escrever teste de propriedade para truncatePrefix
    - **Propriedade 3: TruncatePrefix remove entradas anteriores**
    - **Valida: Requisitos 2.6**

  - [x] 3.6 Escrever teste de propriedade para integridade CRC32
    - **Propriedade 4: Integridade CRC32 do WAL**
    - **Valida: Requisitos 2.7**

  - [x] 3.7 Escrever testes unitários para WAL
    - Append e read de uma entrada específica
    - Read com LSN 0 e LSN negativo → exceção/NOT_FOUND
    - Read com LSN além do último → exceção/NOT_FOUND
    - Corrupção de checksum → DATA_LOSS
    - TruncatePrefix com LSN = 1 (remove tudo)
    - WAL vazio: latestLsn() == 0
    - _Requisitos: 2.1, 2.2, 2.3, 2.4, 2.7, 2.8_

- [x] 4. Checkpoint — Verificar componentes core (Crypto + WAL)
  - Ensure all tests pass, ask the user if questions arise.

- [x] 5. Implementar BTreeStore
  - [x] 5.1 Criar `storage-node/src/btree/BTreeStore.h/.cpp` com `std::map<string, std::map<string, AttributeMap>>`: `put()`, `get()` (retorna `std::optional<ItemResult>`), `remove()`, `rangeScan()` (endKey vazio = sem limite superior), `clear()`, `serialize()`, `deserialize()`
    - `shared_mutex` para readers-writer lock
    - SortKey null mapeado para string vazia `""`
    - _Requisitos: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 9.5_

  - [x] 5.2 Escrever teste de propriedade para consistência put/get (last-write-wins)
    - **Propriedade 5: Consistência put/get (last-write-wins)**
    - **Valida: Requisitos 3.2, 3.3, 10.4**

  - [x] 5.3 Escrever teste de propriedade para GetItem inexistente
    - **Propriedade 6: GetItem para chave inexistente retorna found=false**
    - **Valida: Requisitos 3.4**

  - [x] 5.4 Escrever teste de propriedade para DeleteItem idempotente
    - **Propriedade 7: DeleteItem remove item e é idempotente**
    - **Valida: Requisitos 3.5**

  - [x] 5.5 Escrever teste de propriedade para RangeScan
    - **Propriedade 8: RangeScan retorna itens corretos e ordenados**
    - **Valida: Requisitos 3.6, 3.7**

  - [x] 5.6 Escrever testes unitários para BTreeStore
    - Put e get de um item específico
    - Get de chave inexistente → found=false
    - Delete de chave inexistente → sucesso
    - RangeScan com partição vazia → lista vazia
    - RangeScan com endKey vazio → todos a partir de startKey
    - SortKey null (string vazia) → armazenado e recuperável
    - _Requisitos: 3.2, 3.3, 3.4, 3.5, 3.6, 3.7_

- [x] 6. Implementar CrashRecoveryManager
  - [x] 6.1 Criar `storage-node/src/recovery/CrashRecoveryManager.h/.cpp` com `recover()` (lê checkpoint.meta, reaplica WAL a partir do lastCheckpointLsn), `checkpoint()` (serializa BTree, persiste snapshot criptografado, atualiza checkpoint.meta), `lastCheckpointLsn()`
    - Entradas com checksum inválido: log warning e ignorar
    - Formato checkpoint.meta: JSON com `lastCheckpointLsn` e `timestamp`
    - _Requisitos: 4.1, 4.2, 4.3, 4.5, 4.6, 9.5_

  - [x] 6.2 Escrever teste de propriedade para durabilidade via crash recovery
    - **Propriedade 9: Durabilidade via crash recovery**
    - **Valida: Requisitos 4.2, 10.5, NF-2.1**

  - [x] 6.3 Escrever teste de propriedade para checkpoint LSN
    - **Propriedade 10: Checkpoint registra LSN correto**
    - **Valida: Requisitos 4.3**

  - [x] 6.4 Escrever testes unitários para CrashRecoveryManager
    - Recovery com WAL vazio → BTree permanece vazio
    - Recovery com entradas PUT_ITEM → BTree reconstruído
    - Recovery com entrada corrompida → entrada ignorada, recovery continua
    - Checkpoint seguido de recovery → apenas entradas após checkpoint reaplicadas
    - _Requisitos: 4.1, 4.2, 4.5, 4.6_

- [x] 7. Checkpoint — Verificar componentes core (BTree + Recovery)
  - Ensure all tests pass, ask the user if questions arise.

- [x] 8. Implementar StatusReporter e servidor gRPC C++
  - [x] 8.1 Criar `storage-node/src/grpc/StatusReporter.h/.cpp` com `getStatus()` (retorna `StorageNodeStatus` com nodeId, availabilityZone, health, diskUsageBytes, walSizeBytes, lastCheckpointLSN, uptimeMs) e `setHealth()`
    - _Requisitos: 6.3, 9.4_

  - [x] 8.2 Criar `storage-node/src/grpc/StorageNodeServiceImpl.h/.cpp` implementando os 8 RPCs do `StorageNodeService`: delegar para WAL, BTree, CrashRecoveryManager e StatusReporter
    - Traduzir exceções C++ em códigos gRPC (NOT_FOUND, DATA_LOSS, UNAVAILABLE, INTERNAL, INVALID_ARGUMENT)
    - Flag `ready_` = false durante crash recovery → rejeitar com UNAVAILABLE
    - Logging estruturado por operação (tipo, duração, resultado)
    - _Requisitos: 4.4, 6.1, 6.2, 6.3, 6.4, 6.5, 6.6_

  - [x] 8.3 Criar `storage-node/src/main.cpp` — entry point que lê variáveis de ambiente (`NODE_ID`, `PORT`, `ENCRYPTION_KEY`, `DATA_DIR`), instancia componentes, executa crash recovery, inicia servidor gRPC
    - Health = STARTING durante recovery, HEALTHY após
    - _Requisitos: 6.1, 6.4, 8.4_

  - [x] 8.4 Escrever teste de propriedade para GetStatus campos obrigatórios
    - **Propriedade 13: GetStatus retorna todos os campos obrigatórios**
    - **Valida: Requisitos 6.3**

  - [x] 8.5 Escrever teste de integração C++ (gRPC local)
    - Ciclo completo via gRPC local: AppendWAL → ReadWAL → PutItem → GetItem → DeleteItem → RangeScan → GetStatus → Checkpoint
    - Health = STARTING durante recovery, HEALTHY após
    - _Requisitos: 10.2_

- [x] 9. Checkpoint — Verificar servidor gRPC C++ completo
  - Ensure all tests pass, ask the user if questions arise.

- [x] 10. Implementar GrpcStorageNodeAdapter (cliente Java)
  - [x] 10.1 Atualizar `pom.xml` com dependências gRPC (`grpc-netty-shaded`, `grpc-protobuf`, `grpc-stub`, `protobuf-java`) e configurar `protobuf-maven-plugin` para gerar código Java a partir de `proto/storage_node.proto`
    - _Requisitos: 8.7_

  - [x] 10.2 Implementar `GrpcStorageNodeAdapter` substituindo stubs por chamadas gRPC reais: criar `ManagedChannel`, `BlockingStub` com deadline configurável (padrão 5s), implementar os 8 métodos do `StorageNodeAdapter`
    - Conversores Java → Proto (`toProto`) e Proto → Java (`fromProto`) para todos os tipos de domínio
    - Tradução de `StatusRuntimeException` para `RuntimeException` Java com mensagem descritiva
    - Método `shutdown()` para fechar o `ManagedChannel`
    - _Requisitos: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, NF-3.2_

  - [x] 10.3 Escrever teste de propriedade Java para round-trip Java↔Protobuf
    - **Propriedade 14: Round-trip Java↔Protobuf para objetos de domínio**
    - **Valida: Requisitos 1.5, 7.3, 7.6, 7.7, 7.8**

  - [x] 10.4 Escrever teste de propriedade Java para tradução de erros gRPC
    - **Propriedade 15: Tradução de erros gRPC para exceções Java**
    - **Valida: Requisitos 7.4**

- [x] 11. Configurar build system CMake e containerização com finch
  - [x] 11.1 Criar `storage-node/CMakeLists.txt` com 3 targets: `storage_engine_lib` (biblioteca estática), `storage_node` (executável servidor), `storage_node_tests` (testes Google Test + RapidCheck)
    - FetchContent para gRPC, Protobuf, Google Test, RapidCheck
    - Geração de código C++ a partir de `proto/storage_node.proto`
    - Flags `-Wall -Wextra -Werror`, padrão C++17
    - _Requisitos: 8.1, 8.6_

  - [x] 11.2 Criar `Dockerfile.storage-node` com multi-stage build: stage de compilação (toolchain C++, CMake, gRPC, Protobuf, OpenSSL) e stage de runtime mínimo
    - Variáveis de ambiente: `DATA_DIR=/data`, `PORT=9090`
    - Build e execução via `finch build` e `finch run`
    - _Requisitos: 8.2, 8.3, 8.4, 8.5_

- [x] 12. Integração final e wiring
  - [x] 12.1 Verificar que `StorageNodeManager` Java consegue lançar container C++ via finch com as variáveis de ambiente corretas (`NODE_ID`, `PORT`, `ENCRYPTION_KEY`, `DATA_DIR`) e que `GrpcStorageNodeAdapter` conecta ao container
    - Garantir compatibilidade com variáveis de ambiente existentes
    - Manter `MockStorageNodeAdapter` funcional para testes sem container
    - _Requisitos: NF-3.1, NF-3.2, NF-3.4_

  - [x] 12.2 Escrever teste de integração Java↔C++ via finch container
    - Ciclo completo: finch build → finch run → GrpcStorageNodeAdapter conecta → appendWAL → readWAL → putItem → getItem → deleteItem → rangeScan → getStatus → checkpoint → finch stop
    - _Requisitos: 10.3, NF-3.1_

- [x] 13. Checkpoint final — Verificar integração completa
  - Ensure all tests pass, ask the user if questions arise.

## Notas

- Tarefas marcadas com `*` são opcionais e podem ser puladas para um MVP mais rápido
- Cada tarefa referencia requisitos específicos para rastreabilidade
- Checkpoints garantem validação incremental
- Testes de propriedade validam propriedades universais de corretude (RapidCheck para C++, jqwik para Java)
- Testes unitários validam exemplos específicos e edge cases
- Todo build e execução de containers usa `finch` (não docker)

- [x] 14. Implementar PageManager (armazenamento page-based em disco)
  - [x] 14.1 Criar `storage-node/src/pagefile/Page.h` com structs `PageHeader`, `Page`, `PageFileHeader` e enum `PageType` (HEADER, INTERNAL, LEAF, FREE), constantes `PAGE_SIZE=4096` e `INVALID_PAGE_ID`
    - _Requisitos: 11.1, 11.2, 11.3_

  - [x] 14.2 Criar `storage-node/src/pagefile/PageManager.h/.cpp` com métodos `allocatePage()`, `readPage()`, `writePage()`, `freePage()`, `readHeader()`, `writeHeader()`, `fileSizeBytes()`
    - `allocatePage()`: verifica FreeList primeiro; se vazia, estende o arquivo
    - `readPage()`: verifica CRC32; lança `std::runtime_error("DATA_LOSS: page X corrupted")` se inválido
    - `writePage()`: calcula e armazena CRC32 antes de escrever
    - `freePage()`: adiciona à FreeList e persiste PageFileHeader com fsync
    - `writeHeader()`: serializa PageFileHeader na PageId 0 com fsync
    - RAII para file descriptor; mutex para thread safety
    - _Requisitos: 11.1, 11.2, 11.4, 11.5, 11.6, 11.10, 9.5, 9.6_

  - [x] 14.3 Escrever teste de propriedade para persistência direta (put → restart → get)
    - **Propriedade 16: Persistência direta (put → restart → get sem WAL replay)**
    - **Valida: Requisitos 11.9**

  - [x] 14.4 Escrever teste de propriedade para CRC32 detectar corrupção de página
    - **Propriedade 17: CRC32 de página detecta corrupção**
    - **Valida: Requisitos 11.6**

  - [x] 14.5 Escrever teste de propriedade para FreeList reutilizar páginas liberadas
    - **Propriedade 18: FreeList reutiliza páginas liberadas**
    - **Valida: Requisitos 11.4, 11.5**

  - [x] 14.6 Escrever testes unitários para PageManager (`page_manager_test.cpp`)
    - Criar PageManager em diretório temporário → `btree.db` criado com PageFileHeader válido
    - `allocatePage()` → retorna PageId 1 (PageId 0 é o header)
    - `writePage()` + `readPage()` com mesma página → dados idênticos (round-trip)
    - `freePage()` + `allocatePage()` → PageId reutilizado da FreeList
    - Corromper bytes de página no disco → `readPage()` lança exceção DATA_LOSS
    - `readHeader()` + `writeHeader()` → round-trip do PageFileHeader
    - _Requisitos: 11.1, 11.2, 11.4, 11.6_

- [x] 15. Implementar BufferPool (cache LRU de páginas)
  - [x] 15.1 Criar `storage-node/src/pagefile/BufferPool.h/.cpp` com métodos `getPage()`, `markDirty()`, `flushAll()`, `evict()`, `cacheSize()`, `dirtyCount()`
    - LRU via `std::list<uint64_t>` + `std::unordered_map` para iteradores (eviction O(1))
    - `getPage()`: cache hit → retorna sem I/O; cache miss → lê via PageManager, insere no cache
    - `evict()`: seleciona LRU; se DirtyPage, faz flush via PageManager antes de remover
    - `flushAll()`: escreve todas DirtyPages via PageManager
    - `std::shared_mutex` para thread safety (leituras concorrentes permitidas)
    - Capacidade configurável via `BUFFER_POOL_SIZE` (padrão: 256)
    - _Requisitos: 12.1, 12.2, 12.3, 12.4, 12.5, 12.7, 9.5, 9.6_

  - [x] 15.2 Escrever teste de propriedade para coalescência de writes
    - **Propriedade 19: BufferPool coalescência de writes**
    - **Valida: Requisitos 12.8**

  - [x] 15.3 Escrever testes unitários para BufferPool (`buffer_pool_test.cpp`)
    - `getPage()` com cache vazio → lê do disco (cache miss), insere no cache
    - `getPage()` com página já no cache → retorna sem I/O adicional (cache hit)
    - `markDirty()` + `flushAll()` → página escrita no disco exatamente uma vez
    - Cache cheio (N páginas) + `getPage()` de nova página → evicta LRU
    - Cache cheio com DirtyPage LRU → flush antes de evict
    - `flushAll()` com cache vazio → no-op sem erros
    - _Requisitos: 12.1, 12.2, 12.3, 12.4, 12.5, 12.8_

- [x] 16. Atualizar BTreeStore para usar PageManager + BufferPool
  - [x] 16.1 Refatorar `storage-node/src/btree/BTreeStore.h/.cpp` substituindo `std::map` por navegação page-by-page via `BufferPool` + `PageManager`
    - Chave composta `(partitionKey, sortKey)` concatenada com separador `\x00`
    - Navegação: root → InternalPages → LeafPage via `findLeafPage()`
    - `put()`: navega até LeafPage, insere/atualiza, marca página como dirty; split se cheia
    - `get()`: navega até LeafPage, busca chave, retorna `std::optional<ItemResult>`
    - `remove()`: navega até LeafPage, remove chave, marca dirty
    - `rangeScan()`: navega até LeafPage inicial, itera folhas no range
    - `clear()`: reinicializa PageFile (recria PageFileHeader com rootPageId inválido)
    - _Requisitos: 11.7, 11.8, 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7_

  - [x] 16.2 Atualizar `storage-node/CMakeLists.txt` para incluir `src/pagefile/` nos targets de compilação
    - Adicionar `PageManager.cpp` e `BufferPool.cpp` à `storage_engine_lib`
    - Adicionar `page_manager_test.cpp` e `buffer_pool_test.cpp` ao target `storage_node_tests`
    - _Requisitos: 8.1_

- [x] 17. Atualizar CrashRecoveryManager para integração WAL + PageFile
  - [x] 17.1 Refatorar `storage-node/src/recovery/CrashRecoveryManager.h/.cpp` adicionando `BufferPool` e `PageManager` como dependências
    - Adicionar método `isPageFileValid()`: verifica existência do `btree.db` e CRC32 do PageFileHeader
    - Atualizar `recover()`: se PageFile válido → carrega estado + replaya WAL com LSN > lastCheckpointLsn; se inválido → `btree.clear()` + replaya WAL completo
    - Atualizar `checkpoint()`: executa na ordem: `bufferPool.flushAll()` → fsync `btree.db` → `saveCheckpointMeta()` → `wal.truncatePrefix(checkpointLsn)`
    - _Requisitos: 13.1, 13.2, 13.3, 13.4, 13.5, 13.6, 4.2, 4.3, 4.6_

  - [x] 17.2 Escrever teste de propriedade para recovery inteligente
    - **Propriedade 20: Recovery inteligente não replaya entradas já no PageFile**
    - **Valida: Requisitos 13.2, 13.6**

  - [x] 17.3 Escrever testes unitários adicionais para CrashRecoveryManager
    - Recovery com `btree.db` válido + WAL pós-checkpoint → apenas entradas novas reaplicadas
    - Recovery com `btree.db` corrompido (CRC32 inválido) → fallback para WAL completo
    - Recovery com `btree.db` ausente → fallback para WAL completo
    - Checkpoint → `flushAll` chamado antes de `saveCheckpointMeta`
    - _Requisitos: 13.2, 13.4, 13.5, 13.6_

  - [x] 17.4 Atualizar `storage-node/src/main.cpp` para instanciar `PageManager` e `BufferPool` e injetá-los no `BTreeStore` e `CrashRecoveryManager`
    - Ler `BUFFER_POOL_SIZE` da variável de ambiente (padrão: 256)
    - _Requisitos: 8.4, 12.1_

- [x] 18. Checkpoint — Verificar persistência em disco completa
  - Garantir que todos os testes passam: `page_manager_test.cpp`, `buffer_pool_test.cpp`, testes atualizados de `btree_test.cpp` e `recovery_test.cpp`
  - Verificar ciclo completo: put → checkpoint → restart → get (sem WAL replay)
  - Verificar recovery inteligente: put → checkpoint → put → crash → recovery → get
  - Perguntar ao usuário se surgirem dúvidas
