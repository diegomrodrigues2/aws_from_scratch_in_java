# Glossário do Módulo DynamoDB — `com.mycloud.dynamodb`

> Escrito em Português (pt-BR). Termos em ordem alfabética.
> Referências cruzadas indicadas com → (ver também).

---

## Introdução

Este glossário define os termos técnicos usados no módulo `com.mycloud.dynamodb` e na documentação associada. Cada entrada inclui uma definição técnica concisa e, quando relevante, referências cruzadas para termos relacionados.

---

## A

**AutoAdmin**
Subsistema de controle autônomo que monitora a saúde das partições e executa operações de manutenção sem intervenção manual: auto-split quando uma partição excede limites de tamanho ou throughput, healing quando réplicas ficam indisponíveis, e gerenciamento de LogReplicas. Implementa os padrões Template Method e Strategy (GoF). → ver Partition, SplitStrategy, LogReplica, Healing

---

## B

**BufferPool**
Cache LRU (Least Recently Used) de páginas do B-Tree em memória, implementado no C++ Storage Engine. Mantém até 256 páginas em cache, rastreia páginas modificadas (dirty tracking) e as persiste no PageManager durante o flushAll() antes de um checkpoint. Reduz I/O de disco por coalescência de writes. → ver PageManager, BTreeStore, Checkpoint

**BTreeStore**
Estrutura de dados B-Tree persistida em disco via PageManager e BufferPool, implementada no C++ Storage Engine. Armazena itens como pares (chave composta → valor serializado) em LeafPages. Suporta operações put, get, remove e rangeScan ordenado por SortKey. A chave composta é `partitionKey + '\x00' + sortKey`. → ver PageManager, BufferPool, WAL

---

## C

**CDC (Change Data Capture)**
Mecanismo que captura todas as mudanças (INSERT, MODIFY, REMOVE) aplicadas à tabela base e as propaga para consumidores downstream: IndexManager (para atualização de GSIs) e StreamManager (para DynamoDB Streams). Implementado via padrão Observer (GoF) no CDCPipeline. → ver CDCPipeline, GSI, DynamoDB Streams

**CDCPipeline**
Componente Java que agrega consumidores CDC e faz fan-out de eventos de commit para cada um. Implementa CDCConsumer e é registrado no WritePipeline como observer. Falhas em consumidores individuais são isoladas — os demais continuam sendo notificados. → ver CDC, CDCConsumer, WritePipeline

**Checkpoint**
Operação que persiste o estado atual do B-Tree em disco e trunca o WAL, reduzindo o tempo de crash recovery na próxima inicialização. Sequência: BufferPool.flushAll() → fsync(btree.db) → salva checkpoint.meta → truncatePrefix(WAL). Coordenado pelo CrashRecoveryManager. → ver WAL, CrashRecoveryManager, BufferPool

**ConsistentRead**
Modo de leitura que garante linearizabilidade: o cliente lê o valor mais recente commitado. Sempre roteado para o líder da partição, que verifica a validade do lease antes de servir. Custa 1 RCU por item ≤ 4 KB. Não disponível em GSIs. → ver EventuallyConsistentRead, Lease, ReadPipeline, RCU

**Control Plane**
Conjunto de serviços Java (`com.mycloud.dynamodb`) que gerenciam roteamento, metadados, consenso, admissão, ciclo de vida de tabelas/partições, transações e CDC. Comunica-se com o Storage Engine via gRPC. → ver Storage Engine, gRPC

**CrashRecoveryManager**
Componente C++ que coordena a recuperação após crash do Storage Engine. Na inicialização: lê checkpoint.meta, valida btree.db (CRC32), carrega o PageFile se válido, e replaya as entradas WAL posteriores ao último checkpoint. → ver WAL, BTreeStore, Checkpoint, PageManager

---

## D

**DynamoDB Streams**
Log de mudanças particionado em shards com retenção de 24 horas. Cada mudança na tabela base gera um StreamRecord com sequenceNumber, eventType, chaves e imagens anterior/posterior (conforme StreamViewType configurado). Consumido via API describeStream → getShardIterator → getRecords. → ver StreamManager, StreamRecord, StreamShard, CDC

---

## E

**EncryptionManager**
Componente C++ que gerencia criptografia AES-256-GCM para dados em repouso no WAL e no B-Tree. Recebe a chave via variável de ambiente ENCRYPTION_KEY (string hexadecimal de 64 chars = 32 bytes). Opera em modo passthrough se a chave estiver ausente ou inválida. Formato: [12 bytes IV][N bytes ciphertext][16 bytes GCM tag]. → ver WAL, AES-256-GCM

**EventuallyConsistentRead**
Modo de leitura que pode retornar valores ligeiramente desatualizados (stale), mas com menor custo (0.5 RCU por item ≤ 4 KB) e menor latência. Roteado para qualquer réplica saudável via round-robin. Único modo disponível em GSIs. → ver ConsistentRead, RCU, GSI

---

## F

**finch**
Runtime de container utilizado para build e execução dos containers do Storage Engine, substituindo docker em todo o projeto. Usa Lima (Linux VM) e containerd como backend, com suporte nativo a ARM64 (Apple Silicon). CLI compatível com docker: `finch build`, `finch run`, `finch stop`. → ver Storage Engine, StorageNodeManager

---

## G

**GAC**
→ ver GlobalAdmissionControl

**GlobalAdmissionControl (GAC)**
Serviço central que controla o throughput provisionado por tabela usando token buckets. Mantém buckets separados de RCU e WCU por tabela. Burst capacity de 300 segundos: uma tabela com 100 WCU pode acumular até 30.000 tokens em repouso. Integrado ao RequestRouter via DynamoDBAdmissionFilter. → ver TokenBucket, RCU, WCU, RequestRouter

**GoF**
Gang of Four — autores do livro clássico "Design Patterns: Elements of Reusable Object-Oriented Software" (Gamma, Helm, Johnson, Vlissides, 1994). O módulo aplica 9 padrões GoF: State, Builder, Abstract Factory, Adapter/Facade, Command, Observer, Chain of Responsibility, Template Method, Strategy. → ver dynamodb-internals.md Seção 15

**gRPC**
Framework de RPC de alta performance usado para comunicação entre o Java Control Plane e o C++ Storage Engine. O contrato é definido em `proto/storage_node.proto` com 8 RPCs. Cada chamada tem deadline de 5 segundos. → ver storage_node.proto, GrpcStorageNodeAdapter, Protobuf

**GSI (Global Secondary Index)**
Índice secundário global com PartitionKey e SortKey independentes da tabela base. Mantido assincronamente via CDCPipeline após cada commit. Suporta apenas EventuallyConsistentRead. Limite: 20 GSIs por tabela. Throughput provisionado independente. → ver LSI, CDCPipeline, IndexManager, EventuallyConsistentRead

---

## I

**IndexManager**
Componente Java que gerencia LSIs e GSIs. Para LSIs: atualiza sincronamente na mesma chamada onWriteCommitted. Para GSIs: propaga assincronamente via CDCPipeline. Implementa CDCConsumer (Observer). Armazena índices como TreeMap em memória. → ver LSI, GSI, CDCConsumer

**Item**
Unidade atômica de dados armazenada em uma Table. Identificado univocamente pela chave primária (PartitionKey + SortKey opcional). Pode ter qualquer conjunto de atributos além das chaves (schema-free). Limite de 400 KB por item. → ver Table, PartitionKey, SortKey, AttributeValue

---

## L

**Leader**
Réplica eleita dentro de um ReplicationGroup que serve writes e leituras fortemente consistentes (ConsistentRead). Eleita via LeaderElectionService usando lock distribuído com lease. Preferência para réplica com maior lastCommittedLSN. → ver LeaderElectionService, Lease, ReplicationGroup, Replica

**LeaderElectionService**
Serviço Java que elege e gerencia líderes para ReplicationGroups via protocolo de lease baseado em Multi-Paxos. Garante at-most-one leader via lock distribuído. Notifica observers (MetadataService, RequestRouters, AutoAdmin) via padrão Observer (GoF). → ver Leader, Lease, Multi-Paxos, LeaderChangeObserver

**Lease**
Mecanismo de liderança temporária com prazo de expiração (padrão 10 segundos). O líder renova periodicamente via LockManager. Um novo líder só começa a servir após o lease anterior expirar completamente (fencing), prevenindo split-brain. → ver Leader, LeaderElectionService, Split-Brain

**LogReplica**
Réplica leve que persiste apenas o WAL recente, sem manter uma cópia completa do B-Tree. Adicionada pelo AutoAdmin para recuperar quorum rapidamente (<30s) após falha de uma réplica, sem precisar copiar gigabytes de dados. Removida quando uma réplica completa é provisionada. → ver AutoAdmin, ReplicationGroup, WAL, Healing

**LSI (Local Secondary Index)**
Índice secundário local com mesma PartitionKey da tabela base e SortKey alternativo. Mantido sincronamente na mesma transação WAL que a tabela base. Suporta ConsistentRead. Limite: 5 LSIs por tabela, 10 GB por item collection (por PartitionKey). → ver GSI, IndexManager, ConsistentRead

**LSN (Log Sequence Number)**
Número sequencial monotonicamente crescente que identifica cada entrada no WAL de uma partição. Atribuído pelo WritePipeline (Java) e pelo WriteAheadLog (C++). Garante ordenação total: todas as réplicas aplicam operações na mesma ordem de LSN. Usado no crash recovery para determinar o ponto de replay. → ver WAL, WritePipeline, CrashRecoveryManager

---

## M

**MetadataService (MemDS)**
Serviço in-memory Java que mantém o PartitionMap para todas as tabelas. Cada tabela tem um TreeMap<Long, PartitionInfo> indexado por keyRangeStart, permitindo lookup O(log N) via floorEntry(hash). Notifica observers (RequestRouters) via padrão Observer (GoF) quando o mapa muda. → ver PartitionMap, PartitionMapObserver, RequestRouter

**Multi-Paxos**
Protocolo de consenso distribuído usado para replicação do WAL com quorum (2/3). O líder propõe entradas consecutivas sem fase de Prepare (otimização do caso comum). Garante ordenação total via LSN. Escolhido em vez de Raft (mais simples) ou Dynamo leaderless (sem líder) por suas garantias de consistência forte e eficiência no caso sem falhas. → ver WritePipeline, WAL, LSN, Quorum

---

## P

**PageFile**
Arquivo de dados em disco (`btree.db`) dividido em páginas de tamanho fixo (4096 bytes). Gerenciado pelo PageManager. A PageId 0 é reservada para o PageFileHeader (rootPageId, totalPages, freeList). Cada página tem CRC32 para detecção de corrupção silenciosa. → ver PageManager, BufferPool, BTreeStore

**Partition**
Unidade interna de escala e replicação. Cobre uma faixa disjunta e contígua do key-range lógico da tabela (definida por KeyRange com startHash e endHash). Cada partição é gerenciada por um ReplicationGroup. Dividida pelo AutoAdmin quando excede 10 GB ou 3000 RCU/s. → ver ReplicationGroup, KeyRange, AutoAdmin, PartitionMap

**PartitionMap**
Mapeamento que associa key-ranges a PartitionInfo (ReplicationGroup, líder, réplicas). Implementado como TreeMap<Long, PartitionInfo> no MetadataService, indexado por keyRangeStart. Lookup O(log N) via floorEntry(hash). Versionado — cada atualização incrementa a versão. → ver MetadataService, PartitionInfo, KeyRange

**Protobuf**
Formato de serialização binária usado no contrato gRPC entre o Java Control Plane e o C++ Storage Engine. Definido em `proto/storage_node.proto`. Tipos Java são convertidos para Protobuf pelos conversores em GrpcStorageNodeAdapter. → ver gRPC, storage_node.proto, GrpcStorageNodeAdapter

---

## Q

**Quorum**
Número mínimo de réplicas que devem confirmar (ACK) uma operação para que ela seja considerada commitada. Com 3 réplicas, quorum = 2 (maioria = floor(3/2) + 1). Garante que mesmo com 1 réplica falhando, o sistema continua operando. → ver Multi-Paxos, WritePipeline, ReplicationGroup

---

## R

**RCU (Read Capacity Unit)**
Unidade de medida de throughput de leitura. 1 RCU = 1 ConsistentRead de item ≤ 4 KB, ou 2 EventuallyConsistentReads de item ≤ 4 KB. Itens maiores consomem múltiplos RCUs: ceil(sizeBytes / 4096). Controlado pelo GlobalAdmissionControl via TokenBucket. → ver WCU, GlobalAdmissionControl, TokenBucket, ConsistentRead

**ReplicationGroup**
Conjunto de réplicas (normalmente 3 em AZs distintas) que armazenam os dados de uma partição e participam do consenso Multi-Paxos. Tem um líder eleito que serve writes e ConsistentReads. Identificado por groupId. → ver Replica, Leader, Multi-Paxos, Partition

**Replica**
Instância individual de armazenamento dentro de um ReplicationGroup. Tem um papel (LEADER, FOLLOWER, LOG_REPLICA), status (HEALTHY, UNHEALTHY, BOOTSTRAPPING) e lastCommittedLSN. Hospedada em um StorageNode (container C++ rodando via finch). → ver ReplicationGroup, StorageNode, LogReplica

**RequestRouter**
Ponto de entrada do data plane Java. Autentica, autoriza, aplica admission control (GAC) e roteia cada operação para a partição correta. Mantém cache local do PartitionMap com invalidação proativa via Observer. Implementa PartitionMapObserver. → ver MetadataService, GlobalAdmissionControl, PartitionMap

---

## S

**Storage Engine**
Processo C++ executado em container finch que hospeda WAL, B-Tree e lógica de criptografia para uma réplica de partição. Expõe 8 RPCs via gRPC (storage_node.proto). Não conhece tabelas, contas ou throughput — recebe comandos precisos do Control Plane. → ver WAL, BTreeStore, gRPC, finch

**StorageNodeManager**
Componente Java que gerencia o ciclo de vida dos containers de Storage Engine: lançamento via ComputeAPI (RunInstances com finch), health checks periódicos, substituição automática de nós unhealthy, e registro/deregistro no Service Discovery. → ver finch, ComputeAPI, StorageNode

**SplitStrategy**
Interface do padrão Strategy (GoF) que encapsula o algoritmo de decisão de split de partição. Implementações: SizeBasedSplitStrategy (>10 GB) e ThroughputBasedSplitStrategy (>3000 RCU/s ou >1000 WCU/s). Injetada no AutoAdmin. → ver AutoAdmin, Partition, Strategy

**Split-Brain**
Situação em que duas réplicas acreditam ser o líder simultaneamente e aceitam escritas independentes, causando divergência de estado. Prevenido pelo mecanismo de lease: um novo líder só serve após o lease anterior expirar completamente. → ver Lease, Leader, LeaderElectionService

---

## T

**Table**
Coleção de itens identificada por nome único por conta e região. Contém definição de primary key (KeySchema), throughput provisionado, índices (LSI/GSI) e configuração de streams. Ciclo de vida: CREATING → ACTIVE → UPDATING → DELETING. → ver Item, KeySchema, Partition, TableManager

**TokenBucket**
Estrutura de controle de taxa que acumula tokens ao longo do tempo (na taxa de RCU/WCU provisionados) e consome tokens por operação. Burst capacity de 300 segundos: tokens acumulados em repouso podem ser consumidos em rajada. Usado pelo GlobalAdmissionControl. → ver GlobalAdmissionControl, RCU, WCU

---

## W

**WAL (Write-Ahead Log)**
Log sequencial append-only persistido em disco com fsync por registro. Base de durabilidade e replicação do sistema. Cada entrada tem: tamanho (4 bytes), payload Protobuf (opcionalmente criptografado AES-256-GCM), CRC32 (4 bytes). Indexado em memória por LSN para acesso O(1). → ver LSN, CrashRecoveryManager, WriteAheadLog, Multi-Paxos

**WCU (Write Capacity Unit)**
Unidade de medida de throughput de escrita. 1 WCU = 1 write de item ≤ 1 KB. Itens maiores consomem múltiplos WCUs: ceil(sizeBytes / 1024). Controlado pelo GlobalAdmissionControl via TokenBucket. → ver RCU, GlobalAdmissionControl, TokenBucket
