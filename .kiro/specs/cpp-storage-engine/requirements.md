# Documento de Requisitos — C++ Storage Engine

## Introdução

Este documento define os requisitos para o **C++ Storage Engine**, o componente de armazenamento de baixo nível do sistema DynamoDB-Like Key-Value Store. O Storage Engine executa como processo C++ em containers gerenciados via `finch` (não docker), comunicando-se com o Java Control Plane via gRPC.

O Storage Engine implementa as estruturas de dados fundamentais de persistência: **Write-Ahead Log (WAL)** append-only com fsync por registro, **B-Tree** para armazenamento key-value ordenado, **crash recovery** via replay do WAL, **criptografia AES-256** em repouso e **checkpointing** para truncamento seguro do WAL. O componente expõe um serviço gRPC (`StorageNodeService`) que implementa exatamente o contrato definido pela interface Java `StorageNodeAdapter`: `appendWAL`, `readWAL`, `putItem`, `getItem`, `deleteItem`, `rangeScan`, `getStatus` e `checkpoint`.

A arquitetura C++ segue os mesmos princípios de organização do código Java existente: separação clara de responsabilidades, interfaces bem definidas, nomes descritivos e código didático. O projeto utiliza CMake como build system, gRPC/Protobuf para comunicação, e é empacotado como imagem de container construída e executada via `finch`.

O lado Java requer ajustes para integração: definição do contrato `.proto`, implementação do `GrpcStorageNodeAdapter` (atualmente stub com `UnsupportedOperationException`), adição de dependências gRPC ao `pom.xml` e criação do `Dockerfile.storage-node` para build do container C++.

## Glossário

- **StorageEngine**: Processo C++ executado em container finch que hospeda WAL, B-Tree e lógica de criptografia para uma réplica de partição
- **WAL (Write-Ahead Log)**: Log sequencial append-only persistido em disco com fsync por registro; base de durabilidade e crash recovery
- **BTree**: Estrutura de dados ordenada em disco para armazenamento key-value; suporta put, get, delete e rangeScan por SortKey
- **StorageNodeService**: Serviço gRPC exposto pelo StorageEngine que implementa o contrato definido pela interface Java StorageNodeAdapter
- **GrpcStorageNodeAdapter**: Classe Java cliente que traduz chamadas do Control Plane em RPCs gRPC ao StorageNodeService C++
- **ProtoContract**: Arquivo `.proto` que define mensagens e serviço gRPC compartilhado entre Java (cliente) e C++ (servidor)
- **Checkpoint**: Operação que persiste o estado atual do BTree em disco e registra o LSN mais recente committed, permitindo truncamento seguro do WAL
- **CrashRecovery**: Processo de reconstrução do estado do BTree a partir do WAL após reinício do StorageEngine
- **LSN (Log Sequence Number)**: Número sequencial monotonicamente crescente que identifica cada entrada no WAL
- **AttributeValue**: Valor tipado (STRING, NUMBER, BINARY) armazenado como atributo de um item
- **ItemResult**: Resultado de leitura contendo partitionKey, sortKey (opcional) e mapa de atributos
- **SortKeyRange**: Intervalo inclusivo de sort keys para operações de range scan; endKey nulo indica sem limite superior
- **StorageNodeStatus**: Objeto de status contendo nodeId, availabilityZone, health, diskUsageBytes, walSizeBytes, lastCheckpointLSN e uptimeMs
- **NodeHealth**: Enumeração de estados de saúde: HEALTHY, UNHEALTHY, STARTING, STOPPING
- **OperationType**: Enumeração de tipos de operação no WAL: PUT_ITEM, UPDATE_ITEM, DELETE_ITEM
- **Finch**: Runtime de container utilizado para build e execução dos containers do StorageEngine (substitui docker em todo o projeto)
- **PageFile**: Arquivo de dados em disco dividido em páginas de tamanho fixo (padrão: 4096 bytes); cada página é identificada por um PageId único
- **PageId**: Identificador inteiro de 64 bits que representa o índice de uma página dentro do PageFile (0-based)
- **Page**: Unidade atômica de I/O em disco com tamanho fixo; contém um cabeçalho com PageId, tipo e checksum, seguido de dados
- **InternalPage**: Página que armazena chaves de separação e PageIds dos filhos na B-Tree; usada para navegação
- **LeafPage**: Página que armazena pares chave-valor reais (partitionKey, sortKey, AttributeMap); usada para leitura de dados
- **BufferPool**: Cache em memória de páginas lidas do disco; gerencia eviction via política LRU e controla páginas sujas (dirty pages)
- **DirtyPage**: Página modificada em memória que ainda não foi escrita de volta ao disco (flush pendente)
- **PageManager**: Componente responsável por alocar, ler, escrever e liberar páginas no PageFile; interface entre BTree e disco
- **FreeList**: Lista de PageIds de páginas liberadas (deletadas) disponíveis para reutilização, persistida no cabeçalho do PageFile
- **PageFileHeader**: Primeira página do PageFile (PageId 0) contendo metadados: número de páginas, PageId da raiz da B-Tree, FreeList e versão do formato

---

## Requisitos

### Requisito 1: Definição do Contrato gRPC (Proto Contract)

**User Story:** Como um desenvolvedor da plataforma, eu quero um contrato gRPC formal compartilhado entre Java e C++, para que ambos os lados se comuniquem de forma tipada, versionada e interoperável.

#### Critérios de Aceitação

1. THE ProtoContract SHALL definir um arquivo `storage_node.proto` contendo o serviço `StorageNodeService` com exatamente 8 RPCs: `AppendWAL`, `ReadWAL`, `PutItem`, `GetItem`, `DeleteItem`, `RangeScan`, `GetStatus` e `Checkpoint`.
2. THE ProtoContract SHALL definir mensagens Protobuf para cada tipo do domínio Java: `WALEntry`, `AttributeValue`, `ItemResult`, `SortKeyRange`, `StorageNodeStatus`, `NodeHealth` e `OperationType`.
3. THE ProtoContract SHALL mapear os tipos Java fielmente: `long` para `int64`, `String` para `string`, `Map<String, AttributeValue>` para `map<string, AttributeValue>`, enums Java para enums Protobuf.
4. THE ProtoContract SHALL utilizar `google.protobuf.Empty` para RPCs sem payload de request ou response quando aplicável (Checkpoint request, AppendWAL response, PutItem response, DeleteItem response).
5. FOR ALL mensagens definidas no ProtoContract, serializar um objeto Java via Protobuf e deserializar no C++ SHALL produzir valores semanticamente equivalentes ao original (propriedade round-trip cross-language).

---

### Requisito 2: Implementação do WAL (Write-Ahead Log) em C++

**User Story:** Como o Control Plane Java, eu quero que o StorageEngine C++ persista entradas de WAL de forma durável e sequencial, para que operações de escrita sejam recuperáveis após falhas e a replicação Multi-Paxos funcione corretamente.

#### Critérios de Aceitação

1. THE StorageEngine SHALL implementar um WAL append-only que persiste cada entrada em disco com `fsync` por registro, garantindo durabilidade imediata.
2. WHEN uma requisição `AppendWAL` é recebida via gRPC, THE StorageEngine SHALL serializar a WALEntry, escrever no arquivo de WAL e executar `fsync` antes de retornar sucesso ao chamador.
3. WHEN uma requisição `ReadWAL` é recebida com um LSN, THE StorageEngine SHALL retornar a WALEntry correspondente ao LSN solicitado.
4. IF uma requisição `ReadWAL` especifica um LSN que não existe no WAL (menor que 1 ou maior que o LSN mais recente), THEN THE StorageEngine SHALL retornar erro gRPC `NOT_FOUND` com mensagem descritiva.
5. THE StorageEngine SHALL manter um índice em memória de offsets por LSN para acesso O(1) a entradas individuais do WAL.
6. THE StorageEngine SHALL suportar operação `truncatePrefix` que remove entradas do WAL anteriores a um LSN especificado, liberando espaço em disco após checkpoint.
7. THE StorageEngine SHALL calcular e armazenar um checksum (CRC32) por entrada de WAL para detecção de corrupção silenciosa.
8. WHEN uma entrada de WAL é lida, THE StorageEngine SHALL verificar o checksum e, IF o checksum não corresponde, THEN THE StorageEngine SHALL retornar erro gRPC `DATA_LOSS` indicando corrupção detectada.

---

### Requisito 3: Implementação do B-Tree em C++

**User Story:** Como o Control Plane Java, eu quero que o StorageEngine C++ armazene itens em uma estrutura B-Tree ordenada, para que operações de leitura pontual e range scan sejam eficientes e os dados persistam entre checkpoints.

#### Critérios de Aceitação

1. THE StorageEngine SHALL implementar um BTree em memória indexado por chave composta (partitionKey, sortKey) que suporta operações: put, get, delete e rangeScan.
2. WHEN uma requisição `PutItem` é recebida via gRPC com partitionKey, sortKey e mapa de atributos, THE StorageEngine SHALL inserir ou substituir o item no BTree.
3. WHEN uma requisição `GetItem` é recebida via gRPC com partitionKey e sortKey, THE StorageEngine SHALL retornar o ItemResult correspondente.
4. IF o item solicitado via `GetItem` não existe no BTree, THEN THE StorageEngine SHALL retornar resposta vazia (sem erro gRPC, campo `found` = false).
5. WHEN uma requisição `DeleteItem` é recebida via gRPC com partitionKey e sortKey, THE StorageEngine SHALL remover o item do BTree; IF o item não existe, THEN THE StorageEngine SHALL retornar sucesso sem erro.
6. WHEN uma requisição `RangeScan` é recebida com partitionKey e SortKeyRange, THE StorageEngine SHALL retornar todos os itens cujo sortKey está dentro do intervalo inclusivo especificado, ordenados por sortKey ascendente.
7. WHEN uma requisição `RangeScan` especifica SortKeyRange com endKey vazio, THE StorageEngine SHALL retornar todos os itens a partir de startKey até o final da partição, ordenados por sortKey ascendente.
8. THE StorageEngine SHALL utilizar `std::map` (red-black tree) como implementação do BTree, espelhando o uso de `TreeMap` no `MockStorageNodeAdapter` Java, mantendo o código didático e consistente entre as duas linguagens.

---

### Requisito 4: Crash Recovery e Checkpoint em C++

**User Story:** Como um arquiteto da plataforma, eu quero que o StorageEngine C++ reconstrua seu estado automaticamente após reinício, para que falhas de container não causem perda de dados committed.

#### Critérios de Aceitação

1. WHEN o StorageEngine inicia, THE StorageEngine SHALL verificar a existência de arquivos de WAL e, IF existem, SHALL executar crash recovery antes de aceitar requisições gRPC.
2. WHEN crash recovery é executado, THE StorageEngine SHALL ler todas as entradas do WAL a partir do último checkpoint LSN registrado e reaplicar cada entrada no BTree na ordem de LSN.
3. WHEN uma requisição `Checkpoint` é recebida via gRPC, THE StorageEngine SHALL persistir o estado atual do BTree em disco (snapshot) e registrar o LSN mais recente como checkpoint LSN.
4. WHILE crash recovery está em execução, THE StorageEngine SHALL reportar NodeHealth como STARTING e rejeitar requisições de operação com erro gRPC `UNAVAILABLE`.
5. IF uma entrada de WAL possui checksum inválido durante crash recovery, THEN THE StorageEngine SHALL registrar um log de warning e ignorar a entrada corrompida, continuando o recovery com as entradas subsequentes.
6. THE StorageEngine SHALL persistir o checkpoint LSN em um arquivo de metadados separado (`checkpoint.meta`) para que o recovery saiba a partir de qual ponto reaplicar o WAL.

---

### Requisito 5: Criptografia de Dados em Repouso (AES-256)

**User Story:** Como um arquiteto de segurança, eu quero que o StorageEngine C++ criptografe todos os dados persistidos em disco, para que dados em repouso estejam protegidos contra acesso não autorizado ao filesystem do container.

#### Critérios de Aceitação

1. THE StorageEngine SHALL criptografar todas as entradas de WAL antes de persistir em disco utilizando AES-256 em modo CBC ou GCM.
2. THE StorageEngine SHALL criptografar os snapshots de checkpoint do BTree utilizando AES-256.
3. THE StorageEngine SHALL descriptografar entradas de WAL e snapshots de checkpoint de forma transparente durante leitura e crash recovery.
4. THE StorageEngine SHALL receber a chave de criptografia via variável de ambiente (`ENCRYPTION_KEY`) passada ao container no lançamento, evitando armazenamento da chave em disco.
5. IF a chave de criptografia não está configurada ou é inválida, THEN THE StorageEngine SHALL iniciar em modo não-criptografado e registrar um log de warning indicando que criptografia está desabilitada.

---

### Requisito 6: Serviço gRPC do StorageEngine (Servidor C++)

**User Story:** Como o Control Plane Java, eu quero que o StorageEngine C++ exponha um serviço gRPC estável na porta configurável, para que o `GrpcStorageNodeAdapter` Java se conecte e execute operações de storage.

#### Critérios de Aceitação

1. THE StorageEngine SHALL iniciar um servidor gRPC na porta configurada via variável de ambiente `PORT` (padrão: 9090), escutando em todas as interfaces de rede do container.
2. THE StorageEngine SHALL implementar o serviço `StorageNodeService` definido no ProtoContract, delegando cada RPC para os componentes internos (WAL, BTree, StatusReporter).
3. WHEN uma requisição `GetStatus` é recebida, THE StorageEngine SHALL retornar um StorageNodeStatus contendo: nodeId (via variável de ambiente `NODE_ID`), availabilityZone, health atual, diskUsageBytes, walSizeBytes, lastCheckpointLSN e uptimeMs.
4. THE StorageEngine SHALL configurar o nodeId via variável de ambiente `NODE_ID` passada pelo `StorageNodeManager` Java no lançamento do container.
5. THE StorageEngine SHALL registrar logs estruturados (nível INFO, WARNING, ERROR) para cada operação gRPC recebida, incluindo tipo de operação, duração e resultado.
6. IF uma exceção interna ocorre durante processamento de um RPC, THEN THE StorageEngine SHALL retornar erro gRPC `INTERNAL` com mensagem descritiva sem expor detalhes de implementação.

---

### Requisito 7: Implementação do GrpcStorageNodeAdapter (Cliente Java)

**User Story:** Como um desenvolvedor da plataforma, eu quero que o `GrpcStorageNodeAdapter` Java funcione como cliente gRPC real, para que o Control Plane se comunique com os StorageNodes C++ em produção.

#### Critérios de Aceitação

1. THE GrpcStorageNodeAdapter SHALL substituir as implementações stub (que lançam `UnsupportedOperationException`) por chamadas gRPC reais ao `StorageNodeService` do StorageEngine C++.
2. THE GrpcStorageNodeAdapter SHALL criar e gerenciar um `ManagedChannel` gRPC para o host e porta especificados no `StorageNodeConfig`.
3. THE GrpcStorageNodeAdapter SHALL converter objetos do domínio Java (`WALEntry`, `AttributeValue`, `ItemResult`, `SortKeyRange`, `StorageNodeStatus`) para mensagens Protobuf e vice-versa.
4. IF o StorageEngine C++ retorna erro gRPC, THEN THE GrpcStorageNodeAdapter SHALL traduzir o erro para exceções Java apropriadas (`RuntimeException` com mensagem descritiva).
5. THE GrpcStorageNodeAdapter SHALL configurar deadline de 5 segundos (configurável) para cada chamada gRPC, evitando bloqueio indefinido.
6. THE GrpcStorageNodeAdapterSerializer SHALL serializar um objeto de request gRPC em formato Protobuf válido.
7. THE GrpcStorageNodeAdapterParser SHALL parsear uma resposta Protobuf em objetos do domínio Java.
8. FOR ALL objetos WALEntry válidos, converter para Protobuf e converter de volta para Java SHALL produzir objetos WALEntry equivalentes ao original (propriedade round-trip Java↔Protobuf).

---

### Requisito 8: Build System e Containerização com Finch

**User Story:** Como um desenvolvedor da plataforma, eu quero que o StorageEngine C++ seja compilado e empacotado como imagem de container via finch, para que o `StorageNodeManager` Java lance containers de storage node usando o módulo de compute existente.

#### Critérios de Aceitação

1. THE StorageEngine SHALL utilizar CMake como build system, com targets claros para: compilação da biblioteca de storage, compilação do servidor gRPC e compilação de testes.
2. THE StorageEngine SHALL ser empacotado em uma imagem de container definida por `Dockerfile.storage-node`, construída via `finch build` (não docker).
3. THE Dockerfile.storage-node SHALL utilizar multi-stage build: stage de compilação com toolchain C++ (gcc/g++, CMake, gRPC, Protobuf) e stage de runtime mínimo com apenas o binário e bibliotecas dinâmicas necessárias.
4. THE StorageEngine container SHALL aceitar configuração via variáveis de ambiente: `NODE_ID`, `PORT`, `ENCRYPTION_KEY`, `DATA_DIR` (diretório de dados, padrão: `/data`).
5. THE StorageEngine container SHALL expor um health check endpoint via gRPC `GetStatus` que o `StorageNodeManager` Java utiliza para monitoramento.
6. THE StorageEngine SHALL compilar com flags de warning rigorosas (`-Wall -Wextra -Werror`) e utilizar C++17 como padrão mínimo.
7. THE pom.xml Java SHALL ser atualizado com dependências gRPC: `grpc-java`, `protobuf-java`, `grpc-protobuf` e `grpc-stub`, com plugin `protobuf-maven-plugin` para geração de código a partir do `.proto`.

---

### Requisito 9: Organização e Qualidade do Código C++

**User Story:** Como um desenvolvedor da plataforma, eu quero que o código C++ siga padrões de organização e qualidade similares ao código Java existente, para que o projeto seja didático, manutenível e consistente entre as duas linguagens.

#### Critérios de Aceitação

1. THE StorageEngine SHALL organizar o código em diretórios que espelham a estrutura Java: `src/wal/` (WAL), `src/btree/` (BTree), `src/grpc/` (servidor gRPC e handlers), `src/crypto/` (criptografia), `src/model/` (modelos de dados) e `src/main.cpp` (entry point).
2. THE StorageEngine SHALL separar interfaces (headers `.h`) de implementações (`.cpp`), com cada classe em seu próprio par de arquivos, espelhando o padrão Java de uma classe por arquivo.
3. THE StorageEngine SHALL utilizar nomes descritivos em inglês para classes, métodos e variáveis, seguindo a convenção `PascalCase` para classes e `camelCase` para métodos e variáveis, consistente com o estilo do código Java.
4. THE StorageEngine SHALL incluir comentários Doxygen em todas as classes e métodos públicos, explicando propósito, parâmetros e valores de retorno.
5. THE StorageEngine SHALL utilizar RAII (Resource Acquisition Is Initialization) para gerenciamento de recursos (arquivos, locks, memória), evitando leaks e garantindo cleanup em caso de exceção.
6. THE StorageEngine SHALL utilizar smart pointers (`std::unique_ptr`, `std::shared_ptr`) em vez de raw pointers para ownership de objetos alocados no heap.
7. THE StorageEngine SHALL manter funções com no máximo 40 linhas e responsabilidade única, consistente com os princípios de Clean Code aplicados no código Java.

---

### Requisito 10: Testes do StorageEngine C++ e Integração Java↔C++

**User Story:** Como um desenvolvedor da plataforma, eu quero testes automatizados que validem o StorageEngine C++ isoladamente e a integração Java↔C++ via gRPC, para que regressões sejam detectadas rapidamente.

#### Critérios de Aceitação

1. THE StorageEngine SHALL incluir testes unitários em C++ (usando Google Test) para cada componente: WAL (append, read, truncate, checksum), BTree (put, get, delete, rangeScan), CrashRecovery (replay, checkpoint) e Crypto (encrypt, decrypt round-trip).
2. THE StorageEngine SHALL incluir um teste de integração C++ que inicia o servidor gRPC, executa operações via cliente gRPC local e valida respostas.
3. THE projeto Java SHALL incluir um teste de integração que inicia um container StorageEngine via finch, conecta o `GrpcStorageNodeAdapter` e executa o ciclo completo: appendWAL → readWAL → putItem → getItem → deleteItem → rangeScan → getStatus → checkpoint.
4. FOR ALL sequências de operações putItem seguidas de getItem com a mesma chave, THE StorageEngine SHALL retornar o item mais recente inserido (propriedade de consistência).
5. FOR ALL sequências de operações appendWAL seguidas de crash recovery (reinício do processo), THE StorageEngine SHALL reconstruir o BTree com estado equivalente ao estado antes do crash (propriedade de durabilidade).
6. FOR ALL objetos WALEntry válidos, appendWAL seguido de readWAL com o mesmo LSN SHALL retornar uma WALEntry equivalente ao original (propriedade round-trip WAL).

---

### Requisito 11: Armazenamento Page-Based em Disco (PageFile)

**User Story:** Como um arquiteto da plataforma, eu quero que o BTreeStore persista dados em um arquivo de páginas de tamanho fixo em disco, para que os dados sobrevivam a reinícios do processo sem depender exclusivamente do replay do WAL.

#### Critérios de Aceitação

1. THE PageManager SHALL gerenciar um arquivo `btree.db` no `DATA_DIR` dividido em páginas de tamanho fixo de 4096 bytes, onde cada página é endereçada por um PageId de 64 bits.
2. THE PageManager SHALL reservar a PageId 0 como PageFileHeader, armazenando: versão do formato (uint32), PageId da raiz da B-Tree, número total de páginas alocadas e a FreeList de páginas disponíveis para reutilização.
3. THE PageManager SHALL suportar dois tipos de página: InternalPage (chaves de separação + PageIds dos filhos) e LeafPage (chaves compostas + AttributeMap serializado via Protobuf).
4. WHEN uma nova página é alocada, THE PageManager SHALL primeiro verificar a FreeList e reutilizar uma página liberada; IF a FreeList estiver vazia, THEN THE PageManager SHALL estender o arquivo com uma nova página ao final.
5. WHEN uma página é liberada (após merge ou remoção de nó), THE PageManager SHALL adicionar o PageId à FreeList no PageFileHeader e persistir o cabeçalho atualizado em disco.
6. THE PageManager SHALL calcular e armazenar um CRC32 de 4 bytes no cabeçalho de cada página; WHEN uma página é lida, THE PageManager SHALL verificar o CRC32 e, IF inválido, THEN THE PageManager SHALL lançar exceção com mensagem `DATA_LOSS: page <PageId> corrupted`.
7. THE BTreeStore SHALL utilizar o PageManager para todas as operações de leitura e escrita de nós da B-Tree, substituindo o `std::map` em memória por navegação page-by-page a partir da raiz.
8. WHEN uma operação `put`, `remove` ou qualquer modificação estrutural é executada no BTreeStore, THE BTreeStore SHALL marcar as páginas modificadas como DirtyPages no BufferPool antes de retornar ao chamador.
9. FOR ALL sequências de operações put seguidas de reinício do processo (sem crash), THE BTreeStore SHALL recuperar todos os itens inseridos a partir do `btree.db` sem necessidade de replay do WAL (propriedade de persistência direta).
10. THE PageManager SHALL persistir o PageFileHeader com fsync após cada operação que modifica a FreeList ou o PageId da raiz, garantindo consistência do metadado em caso de crash.

---

### Requisito 12: Buffer Pool e Gerenciamento de Cache de Páginas

**User Story:** Como um arquiteto da plataforma, eu quero um buffer pool em memória que faça cache de páginas lidas do disco, para que operações repetidas na mesma página não gerem I/O desnecessário e a latência de leitura seja minimizada.

#### Critérios de Aceitação

1. THE BufferPool SHALL manter um cache em memória de até N páginas (configurável via `BUFFER_POOL_SIZE`, padrão: 256 páginas), onde cada entrada mapeia PageId → Page.
2. WHEN uma página é solicitada ao BufferPool e está presente no cache, THE BufferPool SHALL retorná-la sem realizar I/O em disco (cache hit).
3. WHEN uma página é solicitada ao BufferPool e não está no cache (cache miss), THE BufferPool SHALL ler a página do disco via PageManager, inserir no cache e retorná-la ao chamador.
4. WHEN o cache está cheio e uma nova página precisa ser inserida, THE BufferPool SHALL aplicar política de eviction LRU (Least Recently Used): selecionar a página menos recentemente usada e, IF for DirtyPage, SHALL escrevê-la em disco antes de removê-la do cache.
5. THE BufferPool SHALL expor operação `flushAll` que escreve todas as DirtyPages em disco via PageManager e executa fsync no arquivo `btree.db`, garantindo durabilidade antes de um checkpoint.
6. WHEN uma requisição `Checkpoint` é recebida, THE CrashRecoveryManager SHALL chamar `BufferPool::flushAll` antes de persistir o snapshot, garantindo que o `btree.db` reflita o estado mais recente.
7. THE BufferPool SHALL ser thread-safe, protegendo o cache e a lista LRU com `std::shared_mutex` (readers-writer lock), permitindo leituras concorrentes de páginas distintas.
8. FOR ALL sequências de operações que modificam a mesma página múltiplas vezes antes de um flush, THE BufferPool SHALL consolidar as modificações e realizar apenas uma escrita em disco (propriedade de coalescência de writes).

---

### Requisito 13: Integração WAL + PageFile para Durabilidade e Recovery

**User Story:** Como um arquiteto da plataforma, eu quero que o WAL e o PageFile trabalhem em conjunto para garantir durabilidade atômica, para que nem crash durante escrita no PageFile nem replay parcial do WAL deixem o sistema em estado inconsistente.

#### Critérios de Aceitação

1. THE StorageEngine SHALL seguir o protocolo Write-Ahead: WHEN uma operação de escrita é recebida, THE StorageEngine SHALL primeiro persistir a entrada no WAL com fsync, THEN aplicar a modificação no BTreeStore (que marca páginas como dirty no BufferPool).
2. WHEN crash recovery é executado e o `btree.db` existe, THE CrashRecoveryManager SHALL carregar o estado do PageFile via `BufferPool` e reaplicar apenas as entradas do WAL com LSN maior que o `lastCheckpointLsn`, evitando replay desnecessário de operações já persistidas no PageFile.
3. WHEN uma requisição `Checkpoint` é recebida, THE CrashRecoveryManager SHALL executar na ordem: (1) `BufferPool::flushAll` para persistir DirtyPages no `btree.db`, (2) fsync no `btree.db`, (3) registrar o LSN atual no `checkpoint.meta`, (4) truncar o WAL até o checkpoint LSN.
4. IF o `btree.db` não existe ou está corrompido (CRC32 inválido na PageFileHeader), THEN THE CrashRecoveryManager SHALL iniciar com BTree vazio e reaplicar todo o WAL desde o início, reconstruindo o PageFile do zero.
5. FOR ALL sequências de operações seguidas de crash durante `BufferPool::flushAll` (escrita parcial no PageFile), THE CrashRecoveryManager SHALL detectar a inconsistência via CRC32 das páginas corrompidas e reaplicar as entradas do WAL correspondentes para restaurar o estado correto.
6. THE StorageEngine SHALL garantir que após crash recovery completo, o estado do BTreeStore é equivalente ao estado imediatamente antes do crash para todas as operações cujo WAL append retornou sucesso ao chamador (propriedade de durabilidade end-to-end).

---

## Requisitos Não-Funcionais

### Requisito NF-4: Performance do PageFile e Buffer Pool

**User Story:** Como o Control Plane Java, eu quero que o acesso ao PageFile seja eficiente mesmo com dados que excedem a memória disponível, para que a latência de leitura não degrade com o crescimento do dataset.

#### Critérios de Aceitação

1. WHEN uma operação `GetItem` resulta em cache hit no BufferPool, THE StorageEngine SHALL responder em menos de 2ms no percentil 99 (p99).
2. WHEN uma operação `GetItem` resulta em cache miss e requer leitura do disco, THE StorageEngine SHALL realizar no máximo 4 leituras de página (altura típica da B-Tree) para localizar qualquer item.
3. THE BufferPool SHALL atingir taxa de cache hit superior a 90% para workloads com localidade temporal (acessos repetidos às mesmas chaves) com pool de 256 páginas.
4. WHEN `BufferPool::flushAll` é executado durante checkpoint, THE StorageEngine SHALL completar o flush de até 256 DirtyPages em menos de 500ms em disco SSD.

### Requisito NF-1: Latência de Operações do StorageEngine

**User Story:** Como o Control Plane Java, eu quero que operações do StorageEngine respondam com latência baixa, para que o pipeline de escrita Multi-Paxos com quorum não seja gargalado pelo storage.

#### Critérios de Aceitação

1. WHEN uma operação `GetItem` é executada, THE StorageEngine SHALL responder em menos de 5ms no percentil 99 (p99) para itens de até 4KB.
2. WHEN uma operação `AppendWAL` é executada (incluindo fsync), THE StorageEngine SHALL responder em menos de 10ms no percentil 99 (p99).
3. WHEN uma operação `RangeScan` é executada retornando até 100 itens, THE StorageEngine SHALL responder em menos de 20ms no percentil 99 (p99).

### Requisito NF-2: Confiabilidade e Durabilidade

**User Story:** Como um operador da plataforma, eu quero que o StorageEngine garanta durabilidade de dados committed e recuperação automática após falhas, para que o sistema mantenha as garantias de consistência do protocolo Multi-Paxos.

#### Critérios de Aceitação

1. THE StorageEngine SHALL garantir que uma entrada de WAL confirmada (AppendWAL retornou sucesso) sobrevive a crash do processo ou reinício do container.
2. THE StorageEngine SHALL completar crash recovery em menos de 30 segundos para WALs de até 1 milhão de entradas.
3. THE StorageEngine SHALL detectar corrupção silenciosa de dados via checksums em entradas de WAL e snapshots de checkpoint.

### Requisito NF-3: Compatibilidade com o Ecossistema Existente

**User Story:** Como um desenvolvedor da plataforma, eu quero que o StorageEngine C++ se integre sem fricção ao ecossistema Java existente, para que a adição do componente C++ não quebre builds, testes ou deploys existentes.

#### Critérios de Aceitação

1. THE StorageEngine container SHALL ser compatível com o `StorageNodeManager` Java existente, aceitando as mesmas variáveis de ambiente (`NODE_ID`, `PORT`, `RUNTIME=finch`) passadas via userData.
2. THE GrpcStorageNodeAdapter SHALL manter compatibilidade binária com a interface `StorageNodeAdapter` existente, sem alterar assinaturas de métodos.
3. THE build do StorageEngine C++ SHALL ser independente do build Maven Java, permitindo compilação e teste isolados.
4. THE projeto SHALL manter o `MockStorageNodeAdapter` funcional para testes Java que não requerem container C++ real.
