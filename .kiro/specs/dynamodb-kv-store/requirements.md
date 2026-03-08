# Documento de Requisitos — DynamoDB-Like Key-Value Store

## Introdução

Este documento define os requisitos para o módulo de **Key-Value Store DynamoDB-Like**, um sistema de armazenamento distribuído orientado a itens que transforma intenção declarativa de tabelas e operações em partições replicadas, roteadas e protegidas por controle de admissão global. O sistema implementa a semântica do DynamoDB moderno (arquitetura 2022): hash partitioning com key-ranges, replication groups por partição com Multi-Paxos, líder por partição para writes e leituras fortemente consistentes, WAL replicado com quorum commit (2/3), metadata service com roteamento O(1), controle de admissão global (GAC) com token buckets, índices secundários (LSI síncrono, GSI assíncrono via CDC) e DynamoDB Streams.

A arquitetura segue separação rigorosa entre **Java Control Plane** (API, roteamento, metadados, consenso, admissão, coordenação de transações, CDC/Streams, ciclo de vida de tabelas e partições) e **C++ Storage Engine** (WAL, B-Tree, criptografia, I/O de disco) executado como processos em containers orquestrados pelo módulo de compute existente (`com.mycloud.compute`). A comunicação entre o Control Plane Java e os storage nodes C++ utiliza gRPC via padrão Adapter/Facade.

O módulo será construído como pacote `com.mycloud.dynamodb` e integra-se ao framework de fundação cloud existente: API Gateway (`com.mycloud.gateway`) para cadeia de filtros, IAM (`com.mycloud.core.identity`, `com.mycloud.security`) para autenticação/autorização, Service Discovery (`com.mycloud.discovery`) para registro de storage nodes, Load Balancer (`com.mycloud.balancer`) para roteamento de requests, Distributed Locks (`com.mycloud.lock`) para leases de partição, Observability (`com.mycloud.observability`) para métricas, VPC (`com.mycloud.vpc`) para isolamento de rede dos storage nodes e Compute (`com.mycloud.compute`) para orquestração de containers de storage nodes.

O sistema utiliza exclusivamente padrões de projeto GoF e a biblioteca padrão do Java. Persistência segue o padrão Repository com implementações InMemory. Testes utilizam jqwik para property-based testing. Containers de storage nodes utilizam `finch` como runtime de container.

## Glossário

- **Table**: Coleção de itens identificada por nome único por conta; contém definição de primary key, throughput provisionado, índices e configuração de streams
- **Item**: Unidade atômica de dados armazenada em uma Table; composto por atributos, identificado univocamente pela primary key (partition key ou partition key + sort key)
- **PartitionKey**: Atributo cujo valor alimenta a função de hash interna para determinar a partição de destino do item
- **SortKey**: Atributo opcional que, combinado com a PartitionKey, forma uma chave composta; itens com mesma PartitionKey são ordenados por SortKey dentro da partição
- **Partition**: Unidade interna de escala e replicação; cobre uma faixa disjunta e contígua do key-range lógico da tabela; cada partição pertence a um ReplicationGroup
- **PartitionMap**: Mapeamento mantido pelo MetadataService que associa key-ranges a ReplicationGroups e seus líderes; consultado pelos RequestRouters para roteamento O(1)
- **ReplicationGroup**: Conjunto de réplicas (normalmente 3 em AZs distintas) que armazenam os dados de uma partição e participam do consenso Multi-Paxos
- **Leader**: Réplica eleita dentro de um ReplicationGroup que serve writes e leituras fortemente consistentes; mantém liderança via lease renovável
- **Follower**: Réplica não-líder dentro de um ReplicationGroup que replica WAL entries do líder e serve leituras eventualmente consistentes
- **LogReplica**: Réplica leve que persiste apenas WAL recente (sem B-Tree); análoga a acceptor em Paxos; permite recuperação rápida de quórum (segundos vs. minutos)
- **WAL (Write-Ahead Log)**: Log sequencial de operações de escrita persistido antes da aplicação no storage engine; base de durabilidade e replicação
- **StorageNode**: Processo C++ executado em container que hospeda o storage engine (WAL + B-Tree) de uma ou mais réplicas de partição; comunica-se com o Control Plane via gRPC
- **StorageNodeAdapter**: Componente Java que implementa o padrão Adapter/Facade para traduzir operações do Control Plane em chamadas gRPC ao StorageNode C++
- **RequestRouter**: Serviço do data plane que autentica, autoriza, aplica controle de admissão e roteia requests para o líder ou réplica adequada via consulta ao PartitionMap
- **MetadataService (MemDS)**: Serviço in-memory que mantém o PartitionMap com suporte a lookups O(1) via TreeMap com operações floor/ceiling para resolução de key-range
- **GlobalAdmissionControl (GAC)**: Serviço central que rastreia consumo total de capacidade por tabela e distribui tokens aos RequestRouters via token buckets; desacopla decisão de admissão da partição individual
- **TokenBucket**: Estrutura de controle de taxa que acumula tokens ao longo do tempo e consome tokens por operação; suporta burst de até 300 segundos de capacidade não utilizada
- **Lease**: Mecanismo de liderança temporária com prazo de expiração; o líder renova periodicamente; um novo líder só assume após expiração do lease anterior
- **ConsistentRead**: Modo de leitura que retorna o valor mais recente committed, servido exclusivamente pelo líder da partição
- **EventuallyConsistentRead**: Modo de leitura que pode retornar valor ligeiramente desatualizado, servido por qualquer réplica do ReplicationGroup
- **ConditionalWrite**: Operação de escrita que só é aplicada se uma condição sobre o estado atual do item for satisfeita (Compare-and-Set)
- **LSI (Local Secondary Index)**: Índice secundário local com mesma PartitionKey da tabela base e SortKey alternativo; mantido sincronamente na mesma partição; suporta leitura forte e eventual
- **GSI (Global Secondary Index)**: Índice secundário global com PartitionKey e SortKey independentes da tabela base; mantido assincronamente via CDC em partições próprias; suporta apenas leitura eventual
- **CDCPipeline**: Pipeline de Change Data Capture que captura mudanças na tabela base e propaga para GSIs e DynamoDB Streams
- **DynamoDBStream**: Log de mudanças (CDC) particionado em shards com retenção de 24 horas; cada shard contém registros ordenados de modificações de itens
- **StreamShard**: Container de registros de mudança dentro de um DynamoDBStream; pode sofrer split automático sob alta atividade de writes; possui lineage parent/child
- **StreamRecord**: Registro individual de mudança em um DynamoDBStream contendo: chave do item, imagem anterior, imagem posterior, tipo de operação e timestamp
- **AutoAdmin**: Subsistema de controle que monitora saúde de partições e storage nodes, executa auto-split, migração, substituição de réplicas e healing
- **PartitionSplit**: Operação de dividir uma partição em duas partições-filhas quando o tamanho ou throughput excede limites; atualiza PartitionMap e migra tráfego
- **TransactionCoordinator**: Componente que coordena transações multi-item via protocolo de duas fases (prepare/commit) com timestamp ordering
- **AvailabilityZone (AZ)**: Domínio de falha isolado dentro de uma região
- **ControlPlane**: Conjunto de serviços Java que gerenciam roteamento, metadados, consenso, admissão, ciclo de vida de tabelas/partições, transações e CDC
- **DataPlane**: Frota de StorageNodes C++ em containers que executam I/O de disco, WAL e B-Tree

---

## Requisitos

### Requisito 1: Gestão de Tabelas (CreateTable, DeleteTable, DescribeTable)

**User Story:** Como um cliente da plataforma, eu quero criar, descrever e deletar tabelas de key-value com definição de schema de chave e throughput provisionado, para que eu possa gerenciar o ciclo de vida dos meus dados de forma declarativa.

#### Critérios de Aceitação

1. WHEN uma requisição CreateTable é recebida com nome de tabela, definição de PartitionKey (e SortKey opcional), e throughput provisionado (RCU/WCU), THE TableManager SHALL criar a tabela, alocar partições iniciais suficientes para o throughput solicitado e registrar a tabela no MetadataService.
2. THE TableManager SHALL validar que o nome da tabela é único dentro da conta e região, contém entre 3 e 255 caracteres e utiliza apenas caracteres alfanuméricos, hífens, pontos e underscores.
3. IF uma requisição CreateTable especifica um nome de tabela que já existe na mesma conta e região, THEN THE TableManager SHALL rejeitar a requisição com erro TableAlreadyExists.
4. WHEN uma tabela é criada, THE TableManager SHALL inicializar a tabela no estado CREATING e transicionar para ACTIVE quando todas as partições iniciais estiverem provisionadas e com ReplicationGroups saudáveis.
5. WHEN uma requisição DescribeTable é recebida, THE TableManager SHALL retornar o estado atual da tabela incluindo: nome, schema de chave, throughput provisionado, status, contagem de partições, definições de índices e configuração de streams.
6. WHEN uma requisição DeleteTable é recebida para uma tabela em estado ACTIVE, THE TableManager SHALL transicionar a tabela para DELETING, liberar todas as partições, ReplicationGroups e storage nodes associados, e remover a tabela do MetadataService.
7. IF uma requisição DeleteTable é recebida para uma tabela que não está em estado ACTIVE, THEN THE TableManager SHALL rejeitar a requisição com erro indicando o estado atual da tabela.
8. THE TableManager SHALL utilizar o padrão State (GoF) para encapsular o comportamento específico de cada estado do ciclo de vida da tabela (CREATING, ACTIVE, UPDATING, DELETING).
9. THE TableManager SHALL integrar-se ao API Gateway existente via cadeia de filtros (Chain of Responsibility) para autenticação, autorização e rate limiting.
10. THE TableDefinitionSerializer SHALL serializar um objeto TableDefinition em formato JSON válido.
11. THE TableDefinitionParser SHALL parsear uma string JSON válida em um objeto TableDefinition estruturado.
12. FOR ALL objetos TableDefinition válidos, serializar para JSON e parsear de volta SHALL produzir objetos TableDefinition equivalentes ao original (propriedade round-trip).

---

### Requisito 2: Request Router com Roteamento O(1) via Metadata Cacheado

**User Story:** Como um cliente da plataforma, eu quero que minhas requisições sejam roteadas para a partição correta com latência mínima, para que operações de leitura e escrita tenham performance previsível independentemente do número de partições.

#### Critérios de Aceitação

1. WHEN uma requisição de operação (PutItem, GetItem, DeleteItem, UpdateItem, Query) é recebida, THE RequestRouter SHALL extrair a PartitionKey, computar o hash e consultar o PartitionMap cacheado localmente para resolver o ReplicationGroup e o líder da partição de destino.
2. THE RequestRouter SHALL manter um cache local do PartitionMap com refresh assíncrono periódico, evitando comportamento bi-modal (cache hit = zero tráfego no MetadataService; cache miss = avalanche).
3. WHEN o cache local do PartitionMap sofre cache miss, THE RequestRouter SHALL consultar o MetadataService (MemDS) e atualizar o cache antes de rotear a requisição.
4. THE RequestRouter SHALL rotear writes e ConsistentReads exclusivamente para o líder da partição de destino.
5. THE RequestRouter SHALL rotear EventuallyConsistentReads para qualquer réplica saudável do ReplicationGroup, distribuindo carga entre réplicas.
6. IF o líder da partição de destino está indisponível ou o lease expirou, THEN THE RequestRouter SHALL invalidar a entrada do cache, reconsultar o MetadataService e rotear para o novo líder.
7. THE RequestRouter SHALL aplicar autenticação e autorização via integração com IAM (PEP/PDP) antes de rotear qualquer requisição.
8. THE RequestRouter SHALL consultar o GlobalAdmissionControl (GAC) para verificar disponibilidade de tokens antes de admitir a requisição.
9. IF o GAC indica que não há tokens disponíveis para a tabela, THEN THE RequestRouter SHALL rejeitar a requisição com erro de throttling (ProvisionedThroughputExceededException).
10. THE RequestRouter SHALL integrar-se ao API Gateway existente via cadeia de filtros (Chain of Responsibility) para processamento de requisições.

---

### Requisito 3: MetadataService (MemDS) — Serviço de Metadados In-Memory

**User Story:** Como o Control Plane da plataforma, eu quero um serviço de metadados in-memory que mantenha o mapeamento de key-ranges para partições e ReplicationGroups, para que o roteamento de requisições seja resolvido em O(1) e o sistema escale horizontalmente.

#### Critérios de Aceitação

1. THE MetadataService SHALL manter o PartitionMap como um TreeMap indexado por key-range boundaries, suportando operações floor/ceiling para resolução de "dado um hash de PartitionKey, qual partição cobre esse range" em O(log N).
2. THE MetadataService SHALL armazenar, para cada partição: key-range (início, fim), ReplicationGroup (lista de réplicas com AZ e status), líder atual, versão do mapa e status da partição.
3. WHEN uma partição sofre split, migração ou failover de líder, THE MetadataService SHALL atualizar o PartitionMap atomicamente e incrementar a versão.
4. THE MetadataService SHALL suportar notificação de mudanças aos RequestRouters via padrão Observer (GoF) para invalidação proativa de caches.
5. THE MetadataService SHALL suportar lookup por PartitionKey hash com complexidade O(log N) via operação floor no TreeMap.
6. THE MetadataService SHALL registrar storage nodes via integração com o Service Discovery existente (`com.mycloud.discovery`).
7. IF o MetadataService recebe uma consulta para uma tabela inexistente, THEN THE MetadataService SHALL retornar erro ResourceNotFoundException.
8. THE PartitionMapSerializer SHALL serializar um objeto PartitionMap em formato JSON válido.
9. THE PartitionMapParser SHALL parsear uma string JSON válida em um objeto PartitionMap estruturado.
10. FOR ALL objetos PartitionMap válidos, serializar para JSON e parsear de volta SHALL produzir objetos PartitionMap equivalentes ao original (propriedade round-trip).

---

### Requisito 4: Pipeline de Escrita via Multi-Paxos com Quorum WAL Commit

**User Story:** Como um cliente da plataforma, eu quero que minhas operações de escrita sejam duramente persistidas e replicadas em múltiplas AZs antes de confirmação, para que eu tenha garantia de durabilidade mesmo em caso de falha de uma AZ.

#### Critérios de Aceitação

1. WHEN uma operação de escrita (PutItem, DeleteItem, UpdateItem) é recebida pelo líder da partição, THE WritePipeline SHALL gerar um registro de WAL contendo a operação, atribuir um log sequence number (LSN) monotonicamente crescente e enviar o registro às réplicas do ReplicationGroup via protocolo Multi-Paxos.
2. THE WritePipeline SHALL confirmar a operação ao cliente somente quando um quórum de réplicas (2 de 3) tiver persistido o registro de WAL localmente.
3. WHEN o quórum de WAL commit é atingido, THE Leader SHALL aplicar a operação no storage engine local (B-Tree) e retornar sucesso ao cliente.
4. THE WritePipeline SHALL utilizar o padrão Command (GoF) para encapsular cada operação de escrita como um objeto no log de Paxos, permitindo replay, auditoria e replicação.
5. IF o líder não consegue atingir quórum de WAL commit dentro de um timeout configurável, THEN THE WritePipeline SHALL retornar erro ao cliente indicando falha de escrita transitória (retryable).
6. WHEN uma réplica follower recebe um registro de WAL, THE Follower SHALL persistir o registro no WAL local via StorageNodeAdapter (gRPC) e enviar acknowledgment ao líder.
7. THE WritePipeline SHALL garantir ordenação total de writes dentro de uma partição: todas as réplicas aplicam operações na mesma ordem de LSN.
8. THE StorageNodeAdapter SHALL utilizar o padrão Adapter/Facade (GoF) para traduzir operações do Control Plane Java em chamadas gRPC ao StorageNode C++.
9. THE WALEntrySerializer SHALL serializar um objeto WALEntry em formato JSON válido.
10. THE WALEntryParser SHALL parsear uma string JSON válida em um objeto WALEntry estruturado.
11. FOR ALL objetos WALEntry válidos, serializar para JSON e parsear de volta SHALL produzir objetos WALEntry equivalentes ao original (propriedade round-trip).

---

### Requisito 5: Modos de Leitura — Consistência Forte e Eventual

**User Story:** Como um cliente da plataforma, eu quero escolher entre leitura fortemente consistente e eventualmente consistente, para que eu possa balancear entre frescor dos dados e latência/throughput conforme minha necessidade.

#### Critérios de Aceitação

1. WHEN uma operação GetItem é recebida com ConsistentRead=true, THE ReadPipeline SHALL rotear a leitura exclusivamente para o líder da partição, que retorna o valor mais recente committed (linearizável).
2. WHEN uma operação GetItem é recebida com ConsistentRead=false (padrão), THE ReadPipeline SHALL rotear a leitura para qualquer réplica saudável do ReplicationGroup, aceitando staleness.
3. THE Leader SHALL verificar que seu lease está válido antes de servir uma ConsistentRead; IF o lease expirou, THEN THE Leader SHALL rejeitar a leitura e forçar re-eleição.
4. WHEN uma operação Query é recebida, THE ReadPipeline SHALL aplicar o mesmo critério de consistência (forte ou eventual) e retornar itens ordenados por SortKey dentro do range especificado.
5. THE ReadPipeline SHALL garantir read-committed isolation: leituras retornam apenas valores de operações committed e não expõem efeitos de writes que falharam ou estão em andamento.
6. THE ReadPipeline SHALL suportar projeção de atributos (ProjectionExpression) para retornar apenas os atributos solicitados, reduzindo payload de resposta.
7. IF o item solicitado não existe na partição, THEN THE ReadPipeline SHALL retornar resposta vazia sem erro.

---

### Requisito 6: Storage Engine C++ em Containers (WAL + B-Tree)

**User Story:** Como um arquiteto da plataforma, eu quero que o storage engine execute como processos C++ em containers leves orquestrados pelo módulo de compute existente, para que o I/O de disco, WAL e estruturas de dados sejam otimizados em linguagem nativa enquanto o Control Plane Java gerencia coordenação e consistência.

#### Critérios de Aceitação

1. THE StorageNodeManager SHALL utilizar o módulo de compute existente (`com.mycloud.compute`, operação RunInstances) para lançar containers de storage nodes C++ em AZs distintas, com isolamento de rede via VPC (`com.mycloud.vpc`).
2. THE StorageNode C++ SHALL implementar um WAL append-only com fsync por registro e suportar operações: appendEntry, getEntry, truncatePrefix, getLatestLSN.
3. THE StorageNode C++ SHALL implementar um B-Tree para armazenamento de key-value com operações: put, get, delete, rangeScan (por SortKey range dentro de uma PartitionKey).
4. THE StorageNode C++ SHALL suportar crash recovery: ao reiniciar, o StorageNode SHALL reconstruir o estado do B-Tree a partir do WAL, reaplicando entradas committed após o último checkpoint.
5. THE StorageNode C++ SHALL criptografar dados em repouso com AES-256 e suportar rotação de chaves sem downtime.
6. THE StorageNodeAdapter (Java) SHALL expor uma interface estável com operações: appendWAL, readWAL, putItem, getItem, deleteItem, rangeScan, getStatus, checkpoint.
7. WHEN um StorageNode falha ou fica irresponsivo, THE StorageNodeManager SHALL detectar a falha via health checks periódicos e iniciar substituição lançando um novo container.
8. THE StorageNodeManager SHALL registrar cada StorageNode no Service Discovery (`com.mycloud.discovery`) ao lançamento e desregistrar ao término.
9. THE StorageNodeAdapter SHALL utilizar o padrão Abstract Factory (GoF) para criar instâncias de adaptadores concretos (GrpcStorageNodeAdapter para produção, MockStorageNodeAdapter para testes).
10. THE MockStorageNodeAdapter SHALL simular WAL, B-Tree e falhas configuráveis para permitir testes realistas do pipeline de replicação sem containers C++ reais.
11. THE StorageNodeStatusSerializer SHALL serializar um objeto StorageNodeStatus em formato JSON válido.
12. THE StorageNodeStatusParser SHALL parsear uma string JSON válida em um objeto StorageNodeStatus estruturado.
13. FOR ALL objetos StorageNodeStatus válidos, serializar para JSON e parsear de volta SHALL produzir objetos StorageNodeStatus equivalentes ao original (propriedade round-trip).

---

### Requisito 7: Eleição de Líder e Lease Management por Partição

**User Story:** Como o Control Plane da plataforma, eu quero que cada partição tenha um líder eleito via Multi-Paxos com lease renovável, para que writes e leituras fortemente consistentes sejam serializados por um único nó e failover seja controlado sem split-brain.

#### Critérios de Aceitação

1. THE LeaderElectionService SHALL eleger um líder por ReplicationGroup via protocolo Multi-Paxos, garantindo que no máximo um líder esteja ativo por partição em qualquer instante.
2. THE Leader SHALL manter liderança renovando um lease periodicamente via Distributed Locks (`com.mycloud.lock`); o lease tem duração configurável (padrão: 10 segundos).
3. WHEN o lease de um líder expira sem renovação, THE LeaderElectionService SHALL iniciar nova eleição entre as réplicas saudáveis do ReplicationGroup.
4. THE LeaderElectionService SHALL garantir que um novo líder só comece a servir writes e ConsistentReads após a expiração completa do lease do líder anterior (fencing).
5. WHEN uma réplica detecta que o líder está irresponsivo (via failure detector com timeout configurável), THE Follower SHALL solicitar nova eleição ao LeaderElectionService.
6. THE LeaderElectionService SHALL priorizar réplicas com WAL mais atualizado (maior LSN committed) como candidatas a líder, minimizando perda de dados e tempo de catch-up.
7. WHEN um novo líder é eleito, THE LeaderElectionService SHALL atualizar o MetadataService com o novo líder e notificar os RequestRouters para invalidação de cache.
8. THE LeaderElectionService SHALL utilizar o padrão Observer (GoF) para notificar componentes interessados (MetadataService, RequestRouter, AutoAdmin) sobre mudanças de liderança.
9. IF todas as réplicas de um ReplicationGroup estão irresponsivas, THEN THE LeaderElectionService SHALL marcar a partição como UNAVAILABLE e notificar o AutoAdmin para healing.

---

### Requisito 8: Global Admission Control (GAC) com Token Buckets

**User Story:** Como um operador da plataforma, eu quero um controle de admissão global que distribua capacidade de forma justa entre partições e absorva picos de tráfego, para que hot partitions não causem throttling desnecessário enquanto houver capacidade total disponível na tabela.

#### Critérios de Aceitação

1. THE GlobalAdmissionControl SHALL manter um token bucket central por tabela que rastreia o consumo total de capacidade (RCU e WCU) e distribui tokens aos RequestRouters periodicamente.
2. EACH RequestRouter SHALL manter um token bucket local por tabela, reabastecido periodicamente pelo GAC central, para decisão de admissão sem consulta síncrona ao serviço central.
3. WHEN um RequestRouter recebe uma requisição, THE RequestRouter SHALL consumir tokens do bucket local correspondente à tabela; IF tokens insuficientes, THEN THE RequestRouter SHALL rejeitar com ProvisionedThroughputExceededException.
4. THE TokenBucket SHALL suportar burst capacity: acumular capacidade não utilizada por até 300 segundos (5 minutos) para absorver picos temporários de tráfego.
5. THE GlobalAdmissionControl SHALL manter token buckets por partição como defense-in-depth, impedindo que uma única partição consuma recursos excessivos do StorageNode.
6. THE GlobalAdmissionControl SHALL calcular o consumo de RCU considerando: 1 RCU por item de até 4KB para ConsistentRead, 0.5 RCU para EventuallyConsistentRead; e WCU considerando: 1 WCU por item de até 1KB para escrita.
7. WHEN o throughput provisionado de uma tabela é alterado, THE GlobalAdmissionControl SHALL ajustar os token buckets central e locais proporcionalmente.
8. THE GlobalAdmissionControl SHALL expor métricas de consumo, throttling e burst utilization via integração com Observability (`com.mycloud.observability`).
9. THE TokenBucketStateSerializer SHALL serializar um objeto TokenBucketState em formato JSON válido.
10. THE TokenBucketStateParser SHALL parsear uma string JSON válida em um objeto TokenBucketState estruturado.
11. FOR ALL objetos TokenBucketState válidos, serializar para JSON e parsear de volta SHALL produzir objetos TokenBucketState equivalentes ao original (propriedade round-trip).

---

### Requisito 9: Operações de Item (PutItem, GetItem, DeleteItem, UpdateItem, Query)

**User Story:** Como um cliente da plataforma, eu quero executar operações CRUD e queries sobre itens nas minhas tabelas, para que eu possa armazenar, recuperar, atualizar e consultar dados de forma programática.

#### Critérios de Aceitação

1. WHEN uma operação PutItem é recebida com uma primary key e atributos, THE ItemOperationService SHALL armazenar o item na partição correspondente, substituindo qualquer item existente com a mesma primary key.
2. WHEN uma operação GetItem é recebida com uma primary key, THE ItemOperationService SHALL retornar o item correspondente ou resposta vazia se o item não existir.
3. WHEN uma operação DeleteItem é recebida com uma primary key, THE ItemOperationService SHALL remover o item da partição correspondente; IF o item não existe, THEN THE ItemOperationService SHALL retornar sucesso sem erro.
4. WHEN uma operação UpdateItem é recebida com uma primary key e expressões de atualização, THE ItemOperationService SHALL aplicar as atualizações atomicamente ao item existente; IF o item não existe e a operação permite criação, THEN THE ItemOperationService SHALL criar o item.
5. WHEN uma operação Query é recebida com uma PartitionKey e condição opcional sobre SortKey, THE ItemOperationService SHALL retornar todos os itens que satisfazem a condição, ordenados por SortKey.
6. THE ItemOperationService SHALL suportar ConditionalWrites (Compare-and-Set): WHEN uma condição é especificada em PutItem, UpdateItem ou DeleteItem, THE ItemOperationService SHALL verificar a condição atomicamente antes de aplicar a operação.
7. IF a condição de um ConditionalWrite não é satisfeita, THEN THE ItemOperationService SHALL rejeitar a operação com erro ConditionalCheckFailedException sem modificar o item.
8. THE ItemOperationService SHALL utilizar o padrão Command (GoF) para encapsular cada operação como um objeto, permitindo logging, auditoria e serialização no log de Paxos.
9. THE ItemOperationService SHALL validar que o tamanho total do item (soma de todos os atributos) não excede 400KB.
10. IF o tamanho do item excede 400KB, THEN THE ItemOperationService SHALL rejeitar a operação com erro ValidationException indicando o limite excedido.
11. THE ItemSerializer SHALL serializar um objeto Item em formato JSON válido.
12. THE ItemParser SHALL parsear uma string JSON válida em um objeto Item estruturado.
13. FOR ALL objetos Item válidos, serializar para JSON e parsear de volta SHALL produzir objetos Item equivalentes ao original (propriedade round-trip).

---

### Requisito 10: Índices Secundários Locais (LSI) — Sincronização na Mesma Partição

**User Story:** Como um cliente da plataforma, eu quero criar índices secundários locais com SortKey alternativo sobre a mesma PartitionKey, para que eu possa consultar meus dados por diferentes critérios de ordenação com suporte a leitura fortemente consistente.

#### Critérios de Aceitação

1. WHEN uma tabela é criada com definição de LSI, THE IndexManager SHALL criar o índice local na mesma partição da tabela base, compartilhando o mesmo ReplicationGroup.
2. THE LSI SHALL utilizar a mesma PartitionKey da tabela base com um SortKey alternativo definido na criação da tabela.
3. WHEN um item é escrito na tabela base (PutItem, UpdateItem, DeleteItem), THE IndexManager SHALL atualizar o LSI sincronamente na mesma transação de WAL, garantindo consistência forte entre tabela base e LSI.
4. THE LSI SHALL suportar leituras fortemente consistentes (ConsistentRead=true) e eventualmente consistentes, com a mesma semântica da tabela base.
5. THE LSI SHALL suportar projeção de atributos configurável: KEYS_ONLY (apenas chaves), INCLUDE (chaves + atributos selecionados) ou ALL (todos os atributos).
6. WHEN uma operação Query é executada sobre um LSI, THE IndexManager SHALL retornar itens ordenados pelo SortKey do índice, respeitando o modo de consistência solicitado.
7. THE IndexManager SHALL limitar o número máximo de LSIs por tabela a 5 (configurável).
8. THE IndexManager SHALL impor um limite de 10GB por item collection (todos os itens com mesma PartitionKey, incluindo projeções de LSI) por partição.
9. IF uma escrita na tabela base causaria a item collection exceder 10GB, THEN THE IndexManager SHALL rejeitar a escrita com erro ItemCollectionSizeLimitExceededException.

---

### Requisito 11: Índices Secundários Globais (GSI) — Replicação Assíncrona via CDC

**User Story:** Como um cliente da plataforma, eu quero criar índices secundários globais com PartitionKey e SortKey independentes da tabela base, para que eu possa consultar meus dados por padrões de acesso completamente diferentes da chave primária.

#### Critérios de Aceitação

1. WHEN um GSI é criado para uma tabela, THE IndexManager SHALL criar partições independentes para o GSI com seu próprio PartitionMap, ReplicationGroups e throughput provisionado separado.
2. THE GSI SHALL utilizar PartitionKey e SortKey (opcional) independentes da tabela base, definidos na criação do índice.
3. WHEN um item é escrito na tabela base, THE CDCPipeline SHALL capturar a mudança e propagar assincronamente para os GSIs afetados, atualizando as projeções correspondentes.
4. THE GSI SHALL suportar apenas leituras eventualmente consistentes (ConsistentRead não é suportado em GSI).
5. IF uma operação Query com ConsistentRead=true é executada sobre um GSI, THEN THE IndexManager SHALL rejeitar a requisição com erro indicando que leitura forte não é suportada em GSI.
6. THE GSI SHALL suportar projeção de atributos configurável: KEYS_ONLY, INCLUDE ou ALL.
7. THE IndexManager SHALL limitar o número máximo de GSIs por tabela a 20 (configurável).
8. IF o throughput de escrita do GSI é insuficiente para acompanhar as atualizações propagadas pela CDCPipeline, THEN THE IndexManager SHALL aplicar backpressure na tabela base, podendo causar throttling de writes na tabela.
9. THE GSI SHALL utilizar o padrão Observer (GoF) para receber notificações de mudanças da CDCPipeline.
10. THE GSIDefinitionSerializer SHALL serializar um objeto GSIDefinition em formato JSON válido.
11. THE GSIDefinitionParser SHALL parsear uma string JSON válida em um objeto GSIDefinition estruturado.
12. FOR ALL objetos GSIDefinition válidos, serializar para JSON e parsear de volta SHALL produzir objetos GSIDefinition equivalentes ao original (propriedade round-trip).

---

### Requisito 12: DynamoDB Streams (CDC com Log de Mudanças Particionado)

**User Story:** Como um cliente da plataforma, eu quero habilitar um stream de mudanças sobre minha tabela, para que eu possa reagir a modificações de itens em tempo quase-real e construir pipelines de processamento de eventos.

#### Critérios de Aceitação

1. WHEN streams são habilitados para uma tabela, THE StreamManager SHALL criar um DynamoDBStream particionado em StreamShards, com um shard inicial por partição da tabela.
2. THE StreamRecord SHALL conter: sequenceNumber, eventType (INSERT, MODIFY, REMOVE), chave do item, imagem anterior do item (opcional), imagem posterior do item (opcional) e timestamp da mudança.
3. THE StreamManager SHALL suportar quatro modos de visualização (StreamViewType): KEYS_ONLY, NEW_IMAGE, OLD_IMAGE, NEW_AND_OLD_IMAGES.
4. WHEN um item é modificado na tabela base, THE CDCPipeline SHALL gerar um StreamRecord e publicá-lo no StreamShard correspondente à partição do item.
5. THE StreamManager SHALL garantir que, para cada item, os StreamRecords aparecem na mesma sequência das modificações reais (ordenação por item dentro do shard).
6. THE StreamManager SHALL reter StreamRecords por 24 horas; registros mais antigos são automaticamente expirados e removidos.
7. WHEN uma partição da tabela sofre split, THE StreamManager SHALL criar StreamShards filhos com lineage (parent/child), permitindo que consumidores transicionem do shard pai para os filhos respeitando a ordem.
8. THE StreamManager SHALL expor operações de consumo: DescribeStream (listar shards), GetShardIterator (obter posição de leitura) e GetRecords (ler registros a partir de uma posição).
9. THE StreamManager SHALL utilizar o padrão Observer (GoF) para receber notificações de mudanças do WritePipeline e gerar StreamRecords.
10. THE StreamRecordSerializer SHALL serializar um objeto StreamRecord em formato JSON válido.
11. THE StreamRecordParser SHALL parsear uma string JSON válida em um objeto StreamRecord estruturado.
12. FOR ALL objetos StreamRecord válidos, serializar para JSON e parsear de volta SHALL produzir objetos StreamRecord equivalentes ao original (propriedade round-trip).

---

### Requisito 13: Auto-Split de Partições por Tamanho e Throughput

**User Story:** Como o Control Plane da plataforma, eu quero que partições sejam automaticamente divididas quando excedem limites de tamanho ou throughput, para que a tabela escale horizontalmente sem intervenção manual e sem downtime.

#### Critérios de Aceitação

1. WHEN uma partição excede o limite de tamanho configurável (padrão: 10GB), THE AutoAdmin SHALL iniciar um PartitionSplit, dividindo a partição em duas partições-filhas com key-ranges disjuntos.
2. WHEN uma partição excede o limite de throughput sustentado configurável (padrão: 3000 RCU/s ou 1000 WCU/s), THE AutoAdmin SHALL iniciar um PartitionSplit por throughput (split-for-heat).
3. THE AutoAdmin SHALL escolher o ponto de split com base na distribuição de chaves observada (proxy para padrão de acesso), não necessariamente no meio do key-range.
4. WHEN um PartitionSplit é iniciado, THE AutoAdmin SHALL: (a) criar duas partições-filhas com novos ReplicationGroups, (b) copiar snapshot + tail do WAL para as filhas, (c) atualizar o PartitionMap no MetadataService atomicamente, (d) invalidar caches dos RequestRouters.
5. THE AutoAdmin SHALL garantir que o PartitionSplit não causa downtime: durante o split, a partição original continua servindo requisições até que as filhas estejam prontas e o cutover seja atômico.
6. IF um PartitionSplit falha durante a execução, THEN THE AutoAdmin SHALL reverter para a partição original sem perda de dados.
7. THE AutoAdmin SHALL utilizar o padrão Template Method (GoF) para definir o esqueleto do processo de split, permitindo que sub-etapas (snapshot, copy, cutover, cleanup) sejam customizáveis.
8. THE AutoAdmin SHALL monitorar continuamente tamanho e throughput de cada partição via métricas coletadas dos StorageNodes.
9. THE AutoAdmin SHALL respeitar um cooldown configurável entre splits consecutivos da mesma partição (padrão: 5 minutos) para evitar instabilidade.

---

### Requisito 14: Log Replicas para Recuperação Rápida de Quórum

**User Story:** Como o Control Plane da plataforma, eu quero adicionar log replicas leves (apenas WAL, sem B-Tree) quando uma réplica de storage fica irresponsiva, para que o quórum de escrita seja recuperado em segundos em vez de minutos.

#### Critérios de Aceitação

1. WHEN uma réplica de storage de um ReplicationGroup fica irresponsiva e o quórum de escrita está comprometido (menos de 2 de 3 réplicas saudáveis), THE AutoAdmin SHALL adicionar uma LogReplica ao ReplicationGroup.
2. THE LogReplica SHALL persistir apenas entradas recentes do WAL recebidas do líder, sem manter a B-Tree completa de dados.
3. THE LogReplica SHALL participar do protocolo de quórum Multi-Paxos como acceptor, contando para o quórum de WAL commit.
4. THE AutoAdmin SHALL provisionar uma LogReplica em uma AZ diferente das réplicas saudáveis restantes, mantendo tolerância a falha de AZ.
5. THE AutoAdmin SHALL completar a adição de uma LogReplica em menos de 30 segundos (SLO), pois não requer cópia de B-Tree.
6. WHILE uma LogReplica está ativa, THE AutoAdmin SHALL iniciar em paralelo a reconstrução de uma storage replica completa (com B-Tree) para substituir a réplica falha.
7. WHEN a storage replica completa está reconstruída e sincronizada, THE AutoAdmin SHALL remover a LogReplica do ReplicationGroup e atualizar o MetadataService.
8. THE AutoAdmin SHALL limitar o número máximo de LogReplicas simultâneas por ReplicationGroup a 1 (configurável).

---

### Requisito 15: Coordenação de Transações Multi-Item

**User Story:** Como um cliente da plataforma, eu quero executar transações atômicas que envolvem múltiplos itens em múltiplas partições, para que eu possa manter consistência entre itens relacionados sem implementar lógica de compensação na aplicação.

#### Critérios de Aceitação

1. WHEN uma operação TransactWriteItems é recebida com uma lista de operações de escrita (Put, Update, Delete, ConditionCheck) sobre múltiplos itens, THE TransactionCoordinator SHALL executar todas as operações atomicamente: todas são aplicadas ou nenhuma é aplicada.
2. WHEN uma operação TransactGetItems é recebida com uma lista de chaves, THE TransactionCoordinator SHALL retornar um snapshot consistente de todos os itens solicitados (serializable isolation).
3. THE TransactionCoordinator SHALL utilizar um protocolo de duas fases (prepare/commit) com timestamp ordering para garantir serializabilidade.
4. WHEN a fase prepare é executada, THE TransactionCoordinator SHALL enviar mensagens aos líderes das partições dos itens envolvidos; cada líder valida precondições, verifica que o timestamp é maior que o último write timestamp do item e que não há outra transação concorrente aceita para o mesmo item.
5. IF todos os líderes aceitam a fase prepare, THEN THE TransactionCoordinator SHALL enviar commit e os líderes aplicam as escritas atomicamente.
6. IF qualquer líder rejeita a fase prepare (conflito, precondição falha, timeout), THEN THE TransactionCoordinator SHALL abortar a transação e retornar erro TransactionCanceledException com motivos por item.
7. THE TransactionCoordinator SHALL limitar o número máximo de itens por transação a 100 (configurável).
8. THE TransactionCoordinator SHALL limitar o tamanho total da transação a 4MB (configurável).
9. THE TransactionCoordinator SHALL persistir metadados de transações in-flight para recovery em caso de falha do coordinator.
10. THE TransactionCoordinator SHALL utilizar o padrão Command (GoF) para encapsular cada transação como um objeto com suporte a logging e auditoria.

---

### Requisito 16: Padrões de Projeto GoF Aplicados

**User Story:** Como um desenvolvedor da plataforma, eu quero que a arquitetura utilize padrões GoF de forma consistente e documentada, para que o código seja extensível, manutenível e compreensível.

#### Critérios de Aceitação

1. THE StorageNodeAdapterFactory SHALL utilizar o padrão Abstract Factory para criar famílias de adaptadores de storage (GrpcStorageNodeAdapter, MockStorageNodeAdapter) intercambiáveis por ambiente.
2. THE AutoAdmin SHALL utilizar o padrão Strategy para permitir troca de algoritmos de compactação e split (SizeBased, ThroughputBased) em tempo de configuração.
3. THE TableManager SHALL utilizar o padrão State para encapsular o comportamento específico de cada estado do ciclo de vida da tabela (CREATING, ACTIVE, UPDATING, DELETING).
4. THE CDCPipeline SHALL utilizar o padrão Observer para notificar GSIs e DynamoDBStreams sobre mudanças na tabela base.
5. THE ItemOperationService SHALL utilizar o padrão Command para encapsular cada operação de API como um objeto no log de Paxos.
6. THE TableBuilder SHALL utilizar o padrão Builder para construção passo a passo da configuração completa de uma tabela (schema, throughput, índices, streams).
7. THE RequestRouter SHALL integrar-se ao API Gateway existente via padrão Chain of Responsibility para processamento de requisições através de filtros configuráveis (AuthN, AuthZ, RateLimit, Admission).
8. THE AutoAdmin SHALL utilizar o padrão Template Method para definir o esqueleto dos loops de reconciliação (split, heal, migrate), permitindo que sub-etapas sejam customizáveis.
9. THE StorageNodeAdapter SHALL utilizar o padrão Adapter/Facade para traduzir operações do Control Plane Java em chamadas gRPC ao StorageNode C++, isolando o domínio Java dos detalhes de transporte.
10. THE MeteringService SHALL utilizar o padrão Observer para receber notificações de operações executadas e gerar registros de consumo para billing.

---

## Requisitos Não-Funcionais

### Requisito NF-1: Latência de Operações

**User Story:** Como um cliente da plataforma, eu quero que operações de leitura e escrita respondam com latência baixa e previsível, para que minha aplicação tenha performance consistente em escala.

#### Critérios de Aceitação

1. WHEN uma operação GetItem (single item) é executada, THE ReadPipeline SHALL responder em menos de 10ms no percentil 99 (p99).
2. WHEN uma operação PutItem (single item) é executada, THE WritePipeline SHALL responder em menos de 20ms no percentil 99 (p99).
3. THE RequestRouter SHALL completar roteamento (hash + lookup no PartitionMap cacheado) em menos de 1ms no percentil 99.
4. THE MetadataService SHALL responder a consultas de PartitionMap em menos de 5ms no percentil 99.

### Requisito NF-2: Disponibilidade e Tolerância a Falhas

**User Story:** Como um operador da plataforma, eu quero que o sistema mantenha alta disponibilidade mesmo em caso de falha de uma AZ completa, para que clientes não percebam interrupção de serviço.

#### Critérios de Aceitação

1. THE DynamoDBService SHALL ter como meta de disponibilidade 99.99% (SLO) para operações de leitura e escrita.
2. WHEN uma AZ inteira fica indisponível, THE ReplicationGroup SHALL manter quórum de escrita (2 de 3 réplicas) e continuar servindo writes e reads sem interrupção, desde que as réplicas nas outras 2 AZs estejam saudáveis.
3. THE LeaderElectionService SHALL completar failover de líder (detecção + eleição + início de serviço) em menos de 15 segundos (SLO).
4. THE AutoAdmin SHALL detectar réplicas irresponsivas em menos de 30 segundos e iniciar healing automático.

### Requisito NF-3: Escalabilidade

**User Story:** Como um operador da plataforma, eu quero que o sistema escale horizontalmente com o número de tabelas, partições e throughput, para que a plataforma suporte crescimento contínuo.

#### Critérios de Aceitação

1. THE DynamoDBService SHALL suportar pelo menos 10.000 tabelas por conta e região.
2. THE DynamoDBService SHALL suportar auto-split de partições sem limite superior prático, escalando throughput e storage proporcionalmente.
3. THE MetadataService SHALL escalar horizontalmente para suportar a taxa de lookups proporcional ao throughput total do serviço.
4. THE GlobalAdmissionControl SHALL escalar o número de RequestRouters sem degradação de precisão na distribuição de tokens.

### Requisito NF-4: Segurança e Isolamento

**User Story:** Como um arquiteto de segurança, eu quero que o sistema garanta isolamento multi-tenant, criptografia e autenticação forte, para que dados de um tenant não sejam acessíveis por outro e dados em repouso estejam protegidos.

#### Critérios de Aceitação

1. THE RequestRouter SHALL integrar-se ao sistema IAM existente (`com.mycloud.core.identity`, `com.mycloud.security`) para autenticação e autorização de todas as operações.
2. THE StorageNode SHALL criptografar todos os dados em repouso com AES-256; chaves de criptografia são gerenciadas por tabela.
3. THE StorageNodeAdapter SHALL utilizar mTLS para comunicação entre o Control Plane Java e os StorageNodes C++, garantindo autenticação mútua e criptografia em trânsito.
4. THE DynamoDBService SHALL garantir isolamento de dados entre tenants: operações de um tenant não podem acessar tabelas ou itens de outro tenant.
5. THE StorageNode containers SHALL executar em VPCs isoladas via integração com o módulo VPC (`com.mycloud.vpc`).

### Requisito NF-5: Durabilidade

**User Story:** Como um cliente da plataforma, eu quero que meus dados sejam duráveis mesmo em caso de falhas de hardware, para que eu não perca dados após confirmação de escrita.

#### Critérios de Aceitação

1. THE WritePipeline SHALL garantir que um write confirmado ao cliente está persistido em WAL de pelo menos 2 réplicas em AZs distintas.
2. THE StorageNode SHALL aplicar checksums em WAL entries, mensagens de replicação e arquivos de dados para detectar corrupção silenciosa (silent data errors).
3. THE AutoAdmin SHALL executar verificação contínua de integridade comparando checksums entre réplicas do mesmo ReplicationGroup.

### Requisito NF-6: Observabilidade

**User Story:** Como um operador da plataforma, eu quero métricas, logs e eventos estruturados sobre operações, partições e saúde do sistema, para que eu possa monitorar performance e diagnosticar problemas.

#### Critérios de Aceitação

1. THE DynamoDBService SHALL expor métricas dos Four Golden Signals (Latência, Tráfego, Erros, Saturação) via integração com o MetricsCollector existente (`com.mycloud.observability`).
2. THE DynamoDBService SHALL expor métricas por tabela: ConsumedReadCapacityUnits, ConsumedWriteCapacityUnits, ThrottledRequests, SuccessfulRequestLatency.
3. THE DynamoDBService SHALL expor métricas por partição: tamanho em bytes, throughput consumido, status de líder, lag de replicação.
4. THE AutoAdmin SHALL emitir eventos estruturados para cada operação de split, heal, migração e failover, consultáveis por tabela e intervalo de tempo.
