# Documento de Requisitos — Documentação Didática do Módulo DynamoDB

## Introdução

Este documento define os requisitos para a criação de uma **documentação didática e detalhada** do módulo `com.mycloud.dynamodb`, implementado como parte do projeto `cloud_from_scratch`. O objetivo é produzir material educativo que explique, de forma progressiva e acessível, como o módulo funciona internamente — desde os conceitos fundamentais de armazenamento distribuído até os padrões de projeto GoF aplicados, o protocolo Multi-Paxos, o contrato gRPC com o Storage Engine C++ e o fluxo completo de uma operação de escrita e leitura.

A documentação deve ser útil tanto para desenvolvedores que vão **contribuir** com o módulo quanto para estudantes que querem **aprender** como sistemas de armazenamento distribuído orientados a itens são construídos na prática. O material deve conectar teoria (consenso distribuído, controle de admissão, índices secundários, CDC) com a implementação concreta em Java e C++.

A documentação cobre dois componentes principais:
- **Java Control Plane** (`com.mycloud.dynamodb`): TableManager, RequestRouter, MetadataService, WritePipeline (Multi-Paxos), ReadPipeline, GlobalAdmissionControl, ItemOperationService, IndexManager (LSI/GSI), CDCPipeline, StreamManager, AutoAdmin, TransactionCoordinator, LeaderElectionService, StorageNodeManager
- **C++ Storage Engine** (`storage-node/`): WriteAheadLog, BTreeStore, EncryptionManager (AES-256-GCM), CrashRecoveryManager, StorageNodeServiceImpl (gRPC), PageManager, BufferPool

O output da documentação deve ser gerado em `docs/dynamodb/`, seguindo o mesmo formato e estilo da documentação existente em `docs/vpc/` e `docs/compute/`.

---

## Glossário

- **Control Plane**: Conjunto de serviços Java que gerenciam roteamento, metadados, consenso, admissão, ciclo de vida de tabelas/partições, transações e CDC
- **Storage Engine**: Processo C++ executado em container finch que hospeda WAL, B-Tree e lógica de criptografia para uma réplica de partição
- **Table**: Coleção de itens identificada por nome único por conta; contém definição de primary key, throughput provisionado, índices e configuração de streams
- **Item**: Unidade atômica de dados armazenada em uma Table; identificado univocamente pela primary key
- **Partition**: Unidade interna de escala e replicação; cobre uma faixa disjunta e contígua do key-range lógico da tabela
- **ReplicationGroup**: Conjunto de réplicas (normalmente 3 em AZs distintas) que armazenam os dados de uma partição e participam do consenso Multi-Paxos
- **Leader**: Réplica eleita dentro de um ReplicationGroup que serve writes e leituras fortemente consistentes
- **WAL (Write-Ahead Log)**: Log sequencial append-only persistido em disco com fsync por registro; base de durabilidade e replicação
- **Multi-Paxos**: Protocolo de consenso distribuído usado para replicação do WAL com quorum (2/3)
- **LSN (Log Sequence Number)**: Número sequencial monotonicamente crescente que identifica cada entrada no WAL
- **GAC (GlobalAdmissionControl)**: Serviço central que rastreia consumo total de capacidade por tabela e distribui tokens via token buckets
- **TokenBucket**: Estrutura de controle de taxa que acumula tokens ao longo do tempo e consome tokens por operação
- **MetadataService (MemDS)**: Serviço in-memory que mantém o PartitionMap com suporte a lookups O(log N) via TreeMap
- **PartitionMap**: Mapeamento que associa key-ranges a ReplicationGroups e seus líderes
- **LSI (Local Secondary Index)**: Índice secundário local com mesma PartitionKey e SortKey alternativo; mantido sincronamente
- **GSI (Global Secondary Index)**: Índice secundário global com PartitionKey e SortKey independentes; mantido assincronamente via CDC
- **CDC (Change Data Capture)**: Pipeline que captura mudanças na tabela base e propaga para GSIs e DynamoDB Streams
- **DynamoDB Stream**: Log de mudanças particionado em shards com retenção de 24 horas
- **AutoAdmin**: Subsistema de controle que monitora saúde de partições e executa auto-split, migração e healing
- **Lease**: Mecanismo de liderança temporária com prazo de expiração; o líder renova periodicamente
- **LogReplica**: Réplica leve que persiste apenas WAL recente (sem B-Tree); permite recuperação rápida de quórum
- **PageFile**: Arquivo de dados em disco dividido em páginas de tamanho fixo (4096 bytes)
- **BufferPool**: Cache em memória de páginas lidas do disco; gerencia eviction via política LRU
- **GoF**: Gang of Four — autores do livro clássico de padrões de projeto
- **finch**: Runtime de container utilizado para build e execução dos containers do StorageEngine (substitui docker em todo o projeto)
- **gRPC**: Framework de RPC de alta performance usado para comunicação entre Java Control Plane e C++ Storage Engine
- **Protobuf**: Formato de serialização binária usado no contrato gRPC entre Java e C++

---

## Requisitos

### Requisito 1: Visão Geral e Contexto

**User Story:** Como leitor da documentação, eu quero entender o propósito do módulo DynamoDB e como ele se encaixa no sistema maior, para que eu tenha contexto antes de mergulhar nos detalhes técnicos.

#### Critérios de Aceitação

1. A documentação SHALL apresentar o problema que o módulo resolve: armazenamento distribuído orientado a itens com particionamento, replicação e controle de admissão.
2. A documentação SHALL explicar a analogia com AWS DynamoDB (arquitetura 2022) para leitores familiarizados com cloud computing.
3. A documentação SHALL apresentar a separação entre Java Control Plane e C++ Storage Engine com uma metáfora intuitiva antes de entrar em detalhes técnicos.
4. A documentação SHALL incluir um diagrama de alto nível mostrando como os componentes se relacionam.
5. A documentação SHALL listar os padrões GoF utilizados com uma frase explicando o papel de cada um.
6. A documentação SHALL explicar por que o sistema usa Multi-Paxos (não Raft, não Dynamo 2007 leaderless) e o que isso implica para consistência e disponibilidade.

---

### Requisito 2: Conceitos Fundamentais — Tabelas, Itens e Particionamento

**User Story:** Como leitor da documentação, eu quero entender os conceitos de Table, Item, PartitionKey, SortKey e Partition antes de ver o código, para que eu possa relacionar os termos técnicos com o que eles representam no mundo real.

#### Critérios de Aceitação

1. A documentação SHALL explicar cada entidade de domínio (Table, Item, Partition, ReplicationGroup, Replica) com uma analogia do mundo real.
2. A documentação SHALL mostrar os modelos Java de cada entidade com comentários explicando cada campo.
3. A documentação SHALL explicar o conceito de hash partitioning: como a PartitionKey é hasheada para determinar a partição de destino.
4. A documentação SHALL explicar o PartitionMap como TreeMap indexado por key-range boundaries e como o lookup floor/ceiling funciona em O(log N).
5. A documentação SHALL apresentar um diagrama mostrando a relação entre Table → Partitions → ReplicationGroups → Replicas → StorageNodes.
6. A documentação SHALL explicar os estados do ciclo de vida de uma tabela (CREATING → ACTIVE → UPDATING → DELETING) e o padrão State (GoF) que os encapsula.

---

### Requisito 3: TableManager — Ciclo de Vida de Tabelas

**User Story:** Como desenvolvedor, eu quero entender como o TableManager gerencia o ciclo de vida de tabelas usando o padrão State, para que eu saiba como criar, descrever e deletar tabelas programaticamente.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão State (GoF) com uma analogia antes de mostrar o código.
2. A documentação SHALL mostrar o fluxo completo de CreateTable: validação de nome, alocação de partições iniciais, transição CREATING → ACTIVE.
3. A documentação SHALL mostrar o fluxo de DeleteTable com a transição para DELETING e liberação de recursos.
4. A documentação SHALL explicar como o TableManager integra-se ao API Gateway via Chain of Responsibility (filtros de AuthN, AuthZ, RateLimit).
5. A documentação SHALL mostrar o padrão Builder (GoF) aplicado à construção de TableDefinition.
6. A documentação SHALL mostrar um exemplo de código completo criando uma tabela com LSI e GSI.

---

### Requisito 4: MetadataService (MemDS) — Roteamento O(log N)

**User Story:** Como desenvolvedor, eu quero entender como o MetadataService mantém o PartitionMap e notifica mudanças via Observer, para que eu compreenda como o roteamento de requisições é resolvido sem consulta síncrona a cada operação.

#### Critérios de Aceitação

1. A documentação SHALL explicar o problema que o MetadataService resolve: sem ele, cada RequestRouter precisaria de broadcast para descobrir onde está cada partição.
2. A documentação SHALL explicar o padrão Observer (GoF) com uma analogia antes de mostrar o código.
3. A documentação SHALL mostrar a estrutura do PartitionMap como TreeMap e como a operação `floorEntry(hash)` resolve a partição em O(log N).
4. A documentação SHALL mostrar o ciclo de vida de um mapeamento: criação (CreateTable) → atualização (split/failover) → remoção (DeleteTable).
5. A documentação SHALL mostrar como adicionar um PartitionMapObserver e o que acontece quando o mapa muda (invalidação de cache nos RequestRouters).
6. A documentação SHALL explicar o versionamento do PartitionMap e por que ele é importante para detectar atualizações stale.

---

### Requisito 5: RequestRouter e GlobalAdmissionControl (GAC)

**User Story:** Como desenvolvedor, eu quero entender como o RequestRouter roteia requisições para a partição correta e como o GAC controla throughput via token buckets, para que eu compreenda o caminho completo de uma requisição desde o cliente até o storage node.

#### Critérios de Aceitação

1. A documentação SHALL mostrar o fluxo completo de uma requisição PutItem: AuthN → AuthZ → GAC → lookup PartitionMap → roteamento para líder → WritePipeline.
2. A documentação SHALL explicar o cache local do PartitionMap no RequestRouter: refresh assíncrono, invalidação proativa via Observer, comportamento em cache miss.
3. A documentação SHALL explicar o padrão Chain of Responsibility (GoF) aplicado ao pipeline de filtros do API Gateway.
4. A documentação SHALL explicar o mecanismo de token buckets do GAC: token bucket central por tabela, token buckets locais por RequestRouter, burst capacity de 300 segundos.
5. A documentação SHALL mostrar o cálculo de RCU/WCU: 1 RCU por item ≤4KB (ConsistentRead), 0.5 RCU (EventuallyConsistentRead), 1 WCU por item ≤1KB.
6. A documentação SHALL mostrar um diagrama de sequência do fluxo completo de PutItem (do cliente até o quorum WAL commit).
7. A documentação SHALL explicar a diferença de roteamento entre writes/ConsistentReads (sempre para o líder) e EventuallyConsistentReads (qualquer réplica saudável).

---

### Requisito 6: WritePipeline — Multi-Paxos e Quorum WAL Commit

**User Story:** Como desenvolvedor, eu quero entender como o WritePipeline implementa o protocolo Multi-Paxos para replicação com quorum WAL commit, para que eu compreenda as garantias de durabilidade e consistência do sistema.

#### Critérios de Aceitação

1. A documentação SHALL explicar o protocolo Multi-Paxos com uma analogia antes de mostrar o código: o que é um quorum, por que 2/3 é suficiente, o que acontece quando uma réplica falha.
2. A documentação SHALL mostrar o fluxo de um write: geração de WAL entry com LSN, envio paralelo às réplicas, espera por quorum (2/3 ACKs), aplicação no B-Tree local, confirmação ao cliente.
3. A documentação SHALL explicar o padrão Command (GoF) aplicado ao WritePipeline: cada operação encapsulada como WALEntry no log de Paxos.
4. A documentação SHALL mostrar o padrão Adapter/Facade (GoF) do StorageNodeAdapter: como ele traduz operações Java em chamadas gRPC ao StorageNode C++.
5. A documentação SHALL explicar o padrão Abstract Factory (GoF) do StorageNodeAdapterFactory: GrpcStorageNodeAdapter para produção, MockStorageNodeAdapter para testes.
6. A documentação SHALL mostrar o que acontece quando o quorum não é atingido dentro do timeout: erro retryable ao cliente, sem modificação do estado.
7. A documentação SHALL explicar a garantia de ordenação total: todas as réplicas aplicam operações na mesma ordem de LSN.

---

### Requisito 7: ReadPipeline — Consistência Forte e Eventual

**User Story:** Como desenvolvedor, eu quero entender como o ReadPipeline serve leituras com diferentes níveis de consistência, para que eu compreenda o trade-off entre frescor dos dados e latência/throughput.

#### Critérios de Aceitação

1. A documentação SHALL explicar a diferença entre ConsistentRead (linearizável, servido pelo líder) e EventuallyConsistentRead (servido por qualquer réplica, pode retornar valor stale).
2. A documentação SHALL mostrar como o líder verifica a validade do lease antes de servir uma ConsistentRead e o que acontece se o lease expirou.
3. A documentação SHALL explicar read-committed isolation: leituras retornam apenas valores de operações committed.
4. A documentação SHALL mostrar o suporte a ProjectionExpression para retornar apenas atributos solicitados.
5. A documentação SHALL mostrar um exemplo concreto: mesmo item lido via ConsistentRead vs EventuallyConsistentRead logo após um write — quando os resultados podem diferir.

---

### Requisito 8: LeaderElectionService e Lease Management

**User Story:** Como desenvolvedor, eu quero entender como o LeaderElectionService elege líderes via Multi-Paxos com lease renovável, para que eu compreenda como o sistema evita split-brain e garante failover controlado.

#### Critérios de Aceitação

1. A documentação SHALL explicar o problema do split-brain: o que acontece se dois nós acreditam ser o líder simultaneamente e como o lease previne isso.
2. A documentação SHALL mostrar o mecanismo de lease: duração configurável (padrão 10s), renovação periódica via Distributed Locks, fencing (novo líder só serve após expiração completa do lease anterior).
3. A documentação SHALL mostrar o padrão Observer (GoF) aplicado ao LeaderElectionService: notificação de MetadataService e RequestRouters sobre mudanças de liderança.
4. A documentação SHALL explicar a priorização de candidatos: réplicas com maior LSN committed são preferidas para minimizar perda de dados.
5. A documentação SHALL mostrar o que acontece quando todas as réplicas de um ReplicationGroup ficam irresponsivas: partição marcada como UNAVAILABLE, AutoAdmin notificado.

---

### Requisito 9: Storage Engine C++ — WAL, B-Tree e Crash Recovery

**User Story:** Como desenvolvedor, eu quero entender como o Storage Engine C++ implementa persistência durável com WAL, B-Tree e crash recovery, para que eu compreenda as garantias de durabilidade end-to-end do sistema.

#### Critérios de Aceitação

1. A documentação SHALL explicar a arquitetura do Storage Engine C++: componentes (WriteAheadLog, BTreeStore, EncryptionManager, CrashRecoveryManager, StorageNodeServiceImpl, PageManager, BufferPool) e suas responsabilidades.
2. A documentação SHALL mostrar o formato de uma entrada no WAL em disco: header com tamanho, payload serializado via Protobuf (opcionalmente criptografado AES-256-GCM), CRC32.
3. A documentação SHALL explicar o protocolo Write-Ahead: WAL append com fsync ANTES de aplicar no B-Tree, garantindo durabilidade mesmo em crash durante a escrita.
4. A documentação SHALL mostrar o fluxo de crash recovery: leitura do checkpoint.meta, carregamento do btree.db (se válido), replay do WAL a partir do lastCheckpointLSN.
5. A documentação SHALL explicar o sistema de páginas (PageFile): páginas de 4096 bytes, PageFileHeader na PageId 0, FreeList para reutilização, CRC32 por página.
6. A documentação SHALL explicar o BufferPool: cache LRU de páginas, dirty tracking, flushAll antes de checkpoint, coalescência de writes.
7. A documentação SHALL mostrar o fluxo de checkpoint: BufferPool::flushAll → fsync(btree.db) → salva checkpoint.meta → trunca WAL.
8. A documentação SHALL explicar a criptografia AES-256-GCM: formato `[12 bytes IV][N bytes ciphertext][16 bytes GCM tag]`, chave via variável de ambiente, modo passthrough se chave ausente.

---

### Requisito 10: Contrato gRPC — Java ↔ C++ (storage_node.proto)

**User Story:** Como desenvolvedor, eu quero entender o contrato gRPC que conecta o Java Control Plane ao C++ Storage Engine, para que eu saiba como os dois componentes se comunicam e como estender o contrato.

#### Critérios de Aceitação

1. A documentação SHALL mostrar o arquivo `storage_node.proto` completo com os 8 RPCs: AppendWAL, ReadWAL, PutItem, GetItem, DeleteItem, RangeScan, GetStatus, Checkpoint.
2. A documentação SHALL explicar o mapeamento de tipos Java → Protobuf: `long` → `int64`, `String` → `string`, `Map<String, AttributeValue>` → `map<string, AttributeValue>`, enums → enums Protobuf.
3. A documentação SHALL explicar a decisão de usar `string` para `AttributeValue.value` (NUMBER como texto, BINARY como base64) e por que isso simplifica a interoperabilidade cross-language.
4. A documentação SHALL mostrar o `GrpcStorageNodeAdapter` Java: gerenciamento de ManagedChannel, conversores Java↔Protobuf, deadline de 5s, tradução de erros gRPC para exceções Java.
5. A documentação SHALL mostrar o mapeamento de erros C++ → gRPC → Java: NOT_FOUND, DATA_LOSS, UNAVAILABLE, INTERNAL, DEADLINE_EXCEEDED.
6. A documentação SHALL mostrar como o container do Storage Engine é lançado via finch com as variáveis de ambiente: NODE_ID, PORT, ENCRYPTION_KEY, DATA_DIR.

---

### Requisito 11: Índices Secundários — LSI e GSI

**User Story:** Como desenvolvedor, eu quero entender como os índices secundários locais (LSI) e globais (GSI) funcionam, para que eu compreenda a diferença entre atualização síncrona e assíncrona e quando usar cada tipo.

#### Critérios de Aceitação

1. A documentação SHALL explicar a diferença fundamental entre LSI (mesma partição, SortKey alternativo, atualização síncrona, suporta ConsistentRead) e GSI (partições independentes, chaves independentes, atualização assíncrona via CDC, apenas EventuallyConsistentRead).
2. A documentação SHALL mostrar como o IndexManager atualiza o LSI sincronamente na mesma transação de WAL que a tabela base.
3. A documentação SHALL mostrar como o CDCPipeline captura mudanças e propaga assincronamente para GSIs via padrão Observer (GoF).
4. A documentação SHALL explicar os tipos de projeção: KEYS_ONLY, INCLUDE, ALL — e o impacto no tamanho do índice e no custo de leitura.
5. A documentação SHALL mostrar os limites: 5 LSIs/tabela, 20 GSIs/tabela, item collection limit de 10GB por PartitionKey (LSI).
6. A documentação SHALL mostrar um exemplo concreto: tabela de pedidos com LSI por data e GSI por status — quando usar cada um.

---

### Requisito 12: CDCPipeline e DynamoDB Streams

**User Story:** Como desenvolvedor, eu quero entender como o CDCPipeline captura mudanças e como o StreamManager expõe esses eventos via DynamoDB Streams, para que eu possa construir aplicações event-driven sobre o módulo.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Observer (GoF) aplicado ao CDCPipeline: recebe notificações do WritePipeline após quorum commit.
2. A documentação SHALL mostrar a estrutura de um StreamRecord: sequenceNumber, eventType (INSERT/MODIFY/REMOVE), chave, imagens anterior/posterior, timestamp.
3. A documentação SHALL explicar os StreamViewTypes: KEYS_ONLY, NEW_IMAGE, OLD_IMAGE, NEW_AND_OLD_IMAGES — e quando usar cada um.
4. A documentação SHALL mostrar o ciclo de vida de um shard: criação, split automático em alta atividade de writes, lineage parent/child.
5. A documentação SHALL mostrar como consumir um stream: describeStream → getShardIterator → getRecords em loop.
6. A documentação SHALL explicar a retenção de 24 horas e as implicações para consumidores lentos.

---

### Requisito 13: AutoAdmin — Auto-Split, Healing e Log Replicas

**User Story:** Como desenvolvedor, eu quero entender como o AutoAdmin monitora e mantém a saúde do sistema automaticamente, para que eu compreenda como o sistema se adapta a crescimento de dados e falhas de nós.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Template Method (GoF) aplicado ao AutoAdmin: esqueleto de operações (split, heal, migrate) com sub-etapas customizáveis.
2. A documentação SHALL explicar o padrão Strategy (GoF) para algoritmos de split: SizeBased (>10GB) e ThroughputBased (>3000 RCU/s ou >1000 WCU/s).
3. A documentação SHALL mostrar o fluxo de um partition split: snapshot → copy → cutover → cleanup, com atualização do PartitionMap e migração de tráfego.
4. A documentação SHALL explicar o conceito de LogReplica: réplica WAL-only adicionada em <30s para recuperar quórum rapidamente sem reconstruir o B-Tree completo.
5. A documentação SHALL mostrar o fluxo de healing: detecção de réplica unhealthy → lançamento de novo container via finch → bootstrap via LogReplica → promoção a Follower.
6. A documentação SHALL explicar o cooldown entre splits (padrão 5 min) e por que ele é necessário.

---

### Requisito 14: TransactionCoordinator — Transações Multi-Item

**User Story:** Como desenvolvedor, eu quero entender como o TransactionCoordinator coordena transações multi-item via protocolo de duas fases, para que eu saiba quando e como usar TransactWriteItems e TransactGetItems.

#### Critérios de Aceitação

1. A documentação SHALL explicar o protocolo prepare/commit com timestamp ordering: o que é prepare, o que é commit, o que acontece em abort.
2. A documentação SHALL mostrar os limites: 100 itens/transação, 4MB total — e por que esses limites existem.
3. A documentação SHALL mostrar o padrão Command (GoF) aplicado à TransactionCoordinator: transação como objeto com metadados persistidos para recovery.
4. A documentação SHALL mostrar um exemplo concreto de TransactWriteItems: transferência de saldo entre dois itens com ConditionalWrite.
5. A documentação SHALL explicar o TransactionCanceledException: motivos por item, quando é lançado, como o cliente deve reagir.

---

### Requisito 15: Padrões GoF Aplicados — Visão Consolidada

**User Story:** Como desenvolvedor estudando padrões de projeto, eu quero ver todos os padrões GoF aplicados no módulo em um único lugar, para que eu possa usar o módulo como referência de implementação de padrões em sistemas distribuídos reais.

#### Critérios de Aceitação

1. A documentação SHALL apresentar uma tabela consolidada com todos os padrões GoF: State, Builder, Abstract Factory, Adapter/Facade, Command, Observer, Chain of Responsibility, Template Method, Strategy.
2. A documentação SHALL mostrar para cada padrão: componente onde é aplicado, problema que resolve, trecho de código ilustrativo.
3. A documentação SHALL explicar por que cada padrão foi escolhido em vez de alternativas mais simples (ex: por que Command em vez de chamada direta, por que Abstract Factory em vez de new direto).
4. A documentação SHALL mostrar como os padrões interagem entre si: ex. Observer notifica componentes que usam Strategy para tomar decisões.

---

### Requisito 16: Property-Based Testing com jqwik e RapidCheck

**User Story:** Como desenvolvedor, eu quero entender como o property-based testing é usado para validar o módulo, para que eu possa adicionar novos testes de propriedade corretamente.

#### Critérios de Aceitação

1. A documentação SHALL explicar o conceito de property-based testing: o que é, como difere de testes unitários, e por que é especialmente valioso para sistemas distribuídos.
2. A documentação SHALL listar as propriedades testadas no Java (jqwik): round-trip de serialização para TableDefinition, PartitionMap, WALEntry, StorageNodeStatus, TokenBucketState, Item, GSIDefinition, StreamRecord.
3. A documentação SHALL listar as propriedades testadas no C++ (RapidCheck): round-trip WAL, ReadWAL LSN inválido, TruncatePrefix, integridade CRC32, consistência put/get, GetItem inexistente, DeleteItem idempotente, RangeScan correto, crash recovery, checkpoint LSN, criptografia em repouso, encrypt/decrypt round-trip, GetStatus campos, Java↔Protobuf round-trip.
4. A documentação SHALL mostrar um exemplo completo de teste de propriedade em jqwik (Java) e em RapidCheck (C++).
5. A documentação SHALL explicar por que round-trip de serialização é especialmente importante para parsers e serializers.

---

### Requisito 17: Containerização com finch e Integração com Compute

**User Story:** Como operador da plataforma, eu quero entender como os containers de storage node são construídos e gerenciados, para que eu possa operar e escalar o sistema.

#### Critérios de Aceitação

1. A documentação SHALL mostrar o Dockerfile.storage-node com multi-stage build: stage de compilação C++ e stage de runtime mínimo.
2. A documentação SHALL mostrar os comandos finch para build e execução: `finch build` e `finch run` com as variáveis de ambiente necessárias.
3. A documentação SHALL explicar como o StorageNodeManager Java lança containers via `com.mycloud.compute` (RunInstances) com isolamento de rede via VPC.
4. A documentação SHALL mostrar o ciclo de vida de um storage node: lançamento → registro no Service Discovery → health checks → substituição automática em falha.
5. A documentação SHALL explicar por que finch é usado em vez de docker e como isso afeta o build e execução dos containers.

---

### Requisito 18: Guia de Extensão e Contribuição

**User Story:** Como desenvolvedor que quer estender o módulo, eu quero um guia prático de como adicionar novos componentes, para que eu possa contribuir sem quebrar o design existente.

#### Critérios de Aceitação

1. A documentação SHALL mostrar como adicionar um novo tipo de operação de item (além de PutItem, GetItem, DeleteItem, UpdateItem, Query): o que precisa ser atualizado no Java e no proto.
2. A documentação SHALL mostrar como implementar um StorageNodeAdapter alternativo (padrão Abstract Factory): o que implementar, como registrar na factory.
3. A documentação SHALL mostrar como adicionar um novo algoritmo de split ao AutoAdmin (padrão Strategy): implementar SplitStrategy, registrar no AutoAdmin.
4. A documentação SHALL mostrar como adicionar um novo repositório seguindo o padrão existente (interface + InMemory implementation).
5. A documentação SHALL listar os pontos de extensão do sistema com uma frase sobre cada um: StorageNodeAdapterFactory, SplitStrategy, CDCConsumer, PartitionMapObserver, LeaderChangeObserver.
