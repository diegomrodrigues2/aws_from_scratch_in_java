# Documento de Requisitos — S3-Like Object Storage

## Introdução

Este documento define os requisitos para o módulo de **Object Storage S3-Like**, um sistema de armazenamento de objetos distribuído que transforma intenção declarativa de buckets e operações em payloads imutáveis, replicados, versionados e acessíveis via API REST com consistência forte. O sistema implementa a semântica do S3 moderno: namespace global de buckets, consistência forte para PUT/GET/HEAD/DELETE/LIST, listagem lexicográfica com prefix/delimiter, versionamento com delete markers, multipart upload, checksums, range reads e workflows assíncronos para lifecycle, replicação e notificações.

A arquitetura segue separação rigorosa entre quatro planos: **Global Control Plane** (BucketDirectory — diretório global de nomes baseado em consenso), **Regional Metadata Plane** (Java — fonte da verdade fortemente consistente para metadados de objetos, shardado por key-ranges lexicográficos dentro de cada bucket), **Regional Data Plane** (C++ — storage nodes que gerenciam payloads imutáveis com erasure coding e checksums) e **Async Plane** (ChangeLog por shard/bucket para replicação, lifecycle, notificações e GC). A execução real de I/O de disco será delegada aos storage nodes C++ em containers, mas toda a infraestrutura de controle, contratos e ciclo de vida será implementada de forma real e pronta para integração futura com erasure coding e placement avançado.

O módulo será construído como pacote `com.mycloud.storage` e integra-se ao framework de fundação cloud existente: API Gateway (`com.mycloud.gateway`) para cadeia de filtros, IAM (`com.mycloud.core.identity`, `com.mycloud.security`) para autenticação/autorização, Service Discovery (`com.mycloud.discovery`) para registro de storage nodes, Load Balancer (`com.mycloud.balancer`) para roteamento de requests, Distributed Locks (`com.mycloud.lock`) para leases de partição de metadados, Observability (`com.mycloud.observability`) para métricas, VPC (`com.mycloud.vpc`) para isolamento de rede dos storage nodes e Compute (`com.mycloud.compute`) para orquestração de containers de storage nodes.

O sistema utiliza exclusivamente padrões de projeto GoF e a biblioteca padrão do Java. Persistência segue o padrão Repository com implementações InMemory. Testes utilizam jqwik para property-based testing. Containers de storage nodes utilizam `finch` como runtime de container.

## Glossário

- **Bucket**: Contêiner lógico de objetos identificado por nome globalmente único; pertence a uma região específica e a um tenant (conta); contém configuração de versionamento, lifecycle e replicação
- **BucketName**: Nome globalmente único do bucket dentro de uma partition; entre 3 e 63 caracteres, apenas letras minúsculas, números, hífens e pontos
- **BucketId**: Identificador interno único e durável do bucket, gerado pelo BucketDirectory no momento da criação
- **BucketDirectory**: Serviço do Global Control Plane que mantém o diretório global de nomes de buckets com unicidade garantida por consenso; armazena bucket_name, bucket_id, owner, home_region, versioning_state, lifecycle_cfg_ref, replication_cfg_ref, status
- **Object**: Unidade de dados armazenada em um Bucket; composto por chave (key), payload (dados), metadados de sistema e metadados de usuário
- **ObjectKey**: Identificador único de um objeto dentro de um bucket; string UTF-8 de até 1024 bytes; define a posição lexicográfica do objeto para listagem
- **ObjectVersion**: Registro imutável de uma versão específica de um objeto; contém version_id, manifest_id, metadados, tags, estado (PREPARED, COMMITTED, GC_ELIGIBLE) e indicador de delete marker
- **ObjectHead**: Registro que aponta para a versão corrente de um objeto; responde "qual é a versão visível agora?" para GET/HEAD/LIST
- **DeleteMarker**: Versão especial inserida por DELETE em bucket com versionamento habilitado; torna o objeto logicamente invisível sem apagar versões anteriores
- **VersionId**: Identificador único e imutável de uma versão de objeto dentro de um bucket; gerado pelo Metadata Plane no momento do commit
- **Manifest**: Descritor imutável que referencia os blocos de dados (chunks/fragments) que compõem o payload de uma versão de objeto no Data Plane
- **ManifestId**: Identificador único do Manifest no Data Plane
- **MetadataPartition**: Unidade interna de escala e replicação do Metadata Plane; cobre uma faixa lexicográfica disjunta e contígua de ObjectKeys dentro de um bucket; cada partição pertence a um ReplicationGroup
- **MetadataShard**: Instância de consenso que gerencia uma MetadataPartition; mantém WAL replicado com quorum commit para consistência forte
- **ReplicationGroup**: Conjunto de réplicas (normalmente 3 em AZs distintas) que armazenam os metadados de uma MetadataPartition e participam do consenso
- **Leader**: Réplica eleita dentro de um ReplicationGroup que serve writes e leituras fortemente consistentes; mantém liderança via lease renovável
- **Follower**: Réplica não-líder dentro de um ReplicationGroup que replica WAL entries do líder
- **StorageNode**: Processo C++ executado em container que hospeda o storage engine de payloads imutáveis; gerencia chunks, erasure coding, checksums e I/O de disco
- **StorageNodeAdapter**: Componente Java que implementa o padrão Adapter/Facade para traduzir operações do Metadata Plane em chamadas gRPC ao StorageNode C++
- **ErasureCoding**: Técnica de codificação (Reed-Solomon) que divide dados em fragmentos de dados e paridade distribuídos entre failure domains (AZs), permitindo reconstrução após perda de fragmentos
- **Chunk**: Fragmento de dados de tamanho fixo que compõe um payload; unidade de armazenamento no Data Plane
- **ETag**: Hash (MD5 ou checksum composto) que identifica univocamente o conteúdo de um objeto ou parte de multipart upload
- **MultipartUpload**: Mecanismo para upload de objetos grandes em partes independentes; cada parte é armazenada temporariamente até CompleteMultipartUpload montar o manifesto final
- **UploadId**: Identificador único de uma sessão de multipart upload
- **PartNumber**: Número sequencial (1 a 10.000) que identifica uma parte dentro de um multipart upload; define a ordem de concatenação
- **ContinuationToken**: Token opaco retornado por ListObjectsV2 para paginação; encapsula bucket_id, prefix, last_key_seen e snapshot_ts
- **StorageClass**: Classificação de armazenamento que define durabilidade, disponibilidade e custo (STANDARD, INFREQUENT_ACCESS, GLACIER)
- **ChangeLog**: Log de mudanças por shard/bucket que alimenta workflows assíncronos (replicação, lifecycle, notificações, GC)
- **ChangeLogEntry**: Registro individual no ChangeLog contendo bucket_id, object_key, version_id, operation_type, manifest_ref, timestamp
- **LifecycleRule**: Regra declarativa que define transições de StorageClass e expiração de objetos/versões baseada em idade ou prefixo
- **LifecycleEvaluator**: Worker assíncrono que escaneia metadados e materializa ações de lifecycle elegíveis em filas de execução
- **ReplicationRule**: Regra declarativa que define replicação cross-region (CRR) ou same-region (SRR) de objetos entre buckets
- **ReplicationWorker**: Worker assíncrono que consome ChangeLog e replica objetos para buckets de destino
- **HLC (Hybrid Logical Clock)**: Relógio lógico-físico usado para ordenação causal de eventos no Metadata Plane
- **ControlPlane**: Conjunto de serviços que gerenciam o namespace global de buckets (BucketDirectory)
- **MetadataPlane**: Conjunto de serviços Java que gerenciam metadados de objetos, versionamento, listagem, multipart uploads e consistência forte
- **DataPlane**: Frota de StorageNodes C++ em containers que gerenciam payloads imutáveis, chunks, erasure coding e I/O de disco
- **AsyncPlane**: Conjunto de workers que consomem ChangeLog para executar lifecycle, replicação, notificações e GC
- **AvailabilityZone (AZ)**: Domínio de falha isolado dentro de uma região
- **Region**: Agrupamento geográfico de Availability Zones
- **Scrubber**: Worker de verificação contínua de integridade que compara checksums entre fragmentos e repara corrupção silenciosa
- **GarbageCollector (GC)**: Worker assíncrono que remove payloads órfãos (versões GC_ELIGIBLE, partes de multipart abortado) do Data Plane

---

## Requisitos

### Requisito 1: Namespace Global de Buckets (BucketDirectory)

**User Story:** Como um cliente da plataforma, eu quero criar, descrever e deletar buckets com nomes globalmente únicos associados a uma região, para que eu possa organizar meus objetos em contêineres lógicos com identidade global e localidade regional.

#### Critérios de Aceitação

1. WHEN uma requisição CreateBucket é recebida com um BucketName e uma Region, THE BucketDirectory SHALL verificar unicidade global do nome via consenso e registrar o bucket com bucket_id, owner_tenant_id, home_region, versioning_state=Disabled e status=CREATING.
2. THE BucketDirectory SHALL validar que o BucketName contém entre 3 e 63 caracteres, utiliza apenas letras minúsculas, números, hífens e pontos, não começa nem termina com hífen ou ponto, e não tem formato de endereço IP.
3. IF uma requisição CreateBucket especifica um BucketName que já existe no diretório global, THEN THE BucketDirectory SHALL rejeitar a requisição com erro BucketAlreadyExists.
4. WHEN um bucket é criado com sucesso no BucketDirectory, THE MetadataPlane SHALL inicializar as MetadataPartitions iniciais na região home do bucket e transicionar o status para ACTIVE.
5. WHEN uma requisição HeadBucket é recebida, THE BucketDirectory SHALL retornar o status, região, owner e configuração do bucket sem listar objetos.
6. WHEN uma requisição DeleteBucket é recebida para um bucket em estado ACTIVE, THE BucketDirectory SHALL verificar que o bucket está vazio (zero objetos e zero multipart uploads em andamento), transicionar para DELETING, liberar MetadataPartitions e remover o registro do diretório global.
7. IF uma requisição DeleteBucket é recebida para um bucket que contém objetos ou multipart uploads em andamento, THEN THE BucketDirectory SHALL rejeitar a requisição com erro BucketNotEmpty.
8. THE BucketDirectory SHALL integrar-se ao API Gateway existente via cadeia de filtros (Chain of Responsibility) para autenticação, autorização e rate limiting.
9. THE BucketDirectory SHALL utilizar o padrão State (GoF) para encapsular o comportamento específico de cada estado do ciclo de vida do bucket (CREATING, ACTIVE, DELETING).
10. THE BucketDirectoryEntrySerializer SHALL serializar um objeto BucketDirectoryEntry em formato JSON válido.
11. THE BucketDirectoryEntryParser SHALL parsear uma string JSON válida em um objeto BucketDirectoryEntry estruturado.
12. FOR ALL objetos BucketDirectoryEntry válidos, serializar para JSON e parsear de volta SHALL produzir objetos BucketDirectoryEntry equivalentes ao original (propriedade round-trip).

---

### Requisito 2: Operações de Objeto com Consistência Forte (PUT, GET, HEAD, DELETE)

**User Story:** Como um cliente da plataforma, eu quero armazenar, recuperar, inspecionar e deletar objetos com garantia de consistência forte (read-after-write), para que eu tenha certeza de que qualquer leitura após uma escrita confirmada retorna o dado mais recente.

#### Critérios de Aceitação

1. WHEN uma requisição PutObject é recebida com bucket, ObjectKey e payload, THE MetadataPlane SHALL: (a) resolver o MetadataShard por (bucket_id, key), (b) alocar version_id e criar ObjectVersion(state=PREPARED) invisível para leitura, (c) delegar escrita do payload ao DataPlane via StorageNodeAdapter, (d) após ack de durabilidade do DataPlane, fazer CAS de ObjectHead.current_version_id e marcar ObjectVersion.state=COMMITTED, (e) publicar evento no ChangeLog.
2. WHEN uma requisição GetObject é recebida com bucket e ObjectKey, THE MetadataPlane SHALL ler ObjectHead de forma linearizável, resolver o manifest_id da versão corrente e delegar leitura do payload ao DataPlane via StorageNodeAdapter.
3. WHEN uma requisição HeadObject é recebida com bucket e ObjectKey, THE MetadataPlane SHALL retornar metadados do objeto (ETag, size_bytes, content_type, last_modified, storage_class, checksum, metadados de usuário) sem transferir o payload.
4. WHEN uma requisição DeleteObject é recebida em bucket sem versionamento, THE MetadataPlane SHALL marcar a ObjectVersion como GC_ELIGIBLE e atualizar ObjectHead para is_deleted_current=true, delegando remoção do payload ao GC assíncrono.
5. WHEN uma requisição DeleteObject é recebida em bucket com versionamento habilitado e sem versionId especificado, THE MetadataPlane SHALL inserir um DeleteMarker como nova versão corrente sem apagar versões anteriores.
6. WHEN uma requisição DeleteObject é recebida com versionId explícito, THE MetadataPlane SHALL remover a versão específica (marcar como GC_ELIGIBLE) sem afetar outras versões.
7. THE MetadataPlane SHALL garantir read-after-write consistency: uma leitura (GET, HEAD, LIST) executada após confirmação de escrita (PUT, DELETE) SHALL retornar o estado mais recente committed.
8. WHEN uma requisição PutObject inclui cabeçalhos condicionais (If-None-Match, If-Match), THE MetadataPlane SHALL verificar a condição atomicamente no MetadataShard antes de aplicar a escrita.
9. IF a condição de uma escrita condicional não é satisfeita, THEN THE MetadataPlane SHALL rejeitar a operação com erro PreconditionFailed sem modificar o objeto.
10. THE MetadataPlane SHALL validar que o tamanho do payload de PutObject não excede 5GB para upload simples; payloads maiores devem usar multipart upload.
11. IF o objeto solicitado em GetObject ou HeadObject não existe ou está marcado como deletado (is_deleted_current=true), THEN THE MetadataPlane SHALL retornar erro NoSuchKey.
12. THE MetadataPlane SHALL utilizar o padrão Command (GoF) para encapsular cada operação de objeto como um objeto, permitindo logging, auditoria e serialização no log de consenso.
13. THE ObjectHeadSerializer SHALL serializar um objeto ObjectHead em formato JSON válido.
14. THE ObjectHeadParser SHALL parsear uma string JSON válida em um objeto ObjectHead estruturado.
15. FOR ALL objetos ObjectHead válidos, serializar para JSON e parsear de volta SHALL produzir objetos ObjectHead equivalentes ao original (propriedade round-trip).
16. THE ObjectVersionSerializer SHALL serializar um objeto ObjectVersion em formato JSON válido.
17. THE ObjectVersionParser SHALL parsear uma string JSON válida em um objeto ObjectVersion estruturado.
18. FOR ALL objetos ObjectVersion válidos, serializar para JSON e parsear de volta SHALL produzir objetos ObjectVersion equivalentes ao original (propriedade round-trip).

---

### Requisito 3: Listagem Lexicográfica (ListObjectsV2)

**User Story:** Como um cliente da plataforma, eu quero listar objetos em um bucket em ordem lexicográfica com suporte a prefix, delimiter e paginação, para que eu possa navegar pseudo-diretórios e iterar sobre grandes conjuntos de objetos de forma eficiente.

#### Critérios de Aceitação

1. WHEN uma requisição ListObjectsV2 é recebida com bucket, THE MetadataPlane SHALL retornar ObjectKeys em ordem lexicográfica crescente, varrendo apenas ObjectHead (versão corrente, não deletada).
2. WHEN um prefix é especificado, THE MetadataPlane SHALL retornar apenas objetos cujo ObjectKey começa com o prefix fornecido.
3. WHEN um delimiter é especificado (tipicamente "/"), THE MetadataPlane SHALL agrupar ObjectKeys que compartilham um prefixo comum até o delimiter em CommonPrefixes, simulando pseudo-diretórios.
4. THE MetadataPlane SHALL respeitar o parâmetro MaxKeys (padrão: 1000, máximo: 1000) e retornar no máximo MaxKeys objetos por página.
5. WHEN o número de objetos elegíveis excede MaxKeys, THE MetadataPlane SHALL retornar IsTruncated=true e um ContinuationToken opaco para a próxima página.
6. WHEN um ContinuationToken é fornecido, THE MetadataPlane SHALL retomar a listagem a partir da posição codificada no token, garantindo consistência com o snapshot do momento da primeira requisição.
7. THE ContinuationToken SHALL encapsular pelo menos: bucket_id, prefix, last_key_seen e snapshot_ts; o formato interno é opaco para o cliente.
8. THE MetadataPlane SHALL garantir consistência forte para LIST: objetos committed antes do início da listagem SHALL aparecer nos resultados.
9. THE MetadataPlane SHALL suportar listagem eficiente via range scan nas MetadataPartitions, aproveitando o particionamento lexicográfico por key-range.
10. IF o bucket especificado não existe, THEN THE MetadataPlane SHALL retornar erro NoSuchBucket.
11. THE ListObjectsV2ResponseSerializer SHALL serializar um objeto ListObjectsV2Response em formato JSON válido.
12. THE ListObjectsV2ResponseParser SHALL parsear uma string JSON válida em um objeto ListObjectsV2Response estruturado.
13. FOR ALL objetos ListObjectsV2Response válidos, serializar para JSON e parsear de volta SHALL produzir objetos ListObjectsV2Response equivalentes ao original (propriedade round-trip).

---

### Requisito 4: Versionamento de Objetos e Delete Markers

**User Story:** Como um cliente da plataforma, eu quero habilitar versionamento em um bucket para preservar todas as versões de cada objeto, para que eu possa recuperar versões anteriores e proteger dados contra exclusões acidentais.

#### Critérios de Aceitação

1. WHEN uma requisição PutBucketVersioning é recebida com status=Enabled, THE BucketDirectory SHALL atualizar versioning_state do bucket para Enabled; uma vez habilitado, o versionamento pode ser suspenso mas não desabilitado.
2. WHEN uma requisição PutBucketVersioning é recebida com status=Suspended, THE BucketDirectory SHALL atualizar versioning_state para Suspended; novos writes geram version_id=null mas versões existentes são preservadas.
3. WHILE versionamento está Enabled, WHEN um PutObject é executado para uma ObjectKey existente, THE MetadataPlane SHALL criar uma nova ObjectVersion com version_id único, atualizar ObjectHead.current_version_id para a nova versão e manter a versão anterior como noncurrent.
4. WHILE versionamento está Enabled, WHEN um DeleteObject é executado sem versionId, THE MetadataPlane SHALL inserir um DeleteMarker como nova versão corrente; o objeto torna-se logicamente invisível para GET e LIST sem versionId.
5. WHEN uma requisição GetObject é recebida com versionId explícito, THE MetadataPlane SHALL retornar a versão específica solicitada, independentemente de ser current ou noncurrent.
6. WHEN uma requisição ListObjectVersions é recebida, THE MetadataPlane SHALL retornar todas as versões (incluindo delete markers) de objetos no bucket, ordenadas por ObjectKey e version_id.
7. THE MetadataPlane SHALL garantir que cada versão armazenada é o objeto inteiro (não delta), e que version_ids são únicos e imutáveis dentro do bucket.
8. THE MetadataPlane SHALL tratar writes concorrentes para a mesma ObjectKey como versões independentes preservadas, sem conflito.
9. IF uma requisição GetObject sem versionId é executada para um objeto cuja versão corrente é um DeleteMarker, THEN THE MetadataPlane SHALL retornar erro NoSuchKey com indicação de delete marker.
10. THE VersioningConfigSerializer SHALL serializar um objeto VersioningConfig em formato JSON válido.
11. THE VersioningConfigParser SHALL parsear uma string JSON válida em um objeto VersioningConfig estruturado.
12. FOR ALL objetos VersioningConfig válidos, serializar para JSON e parsear de volta SHALL produzir objetos VersioningConfig equivalentes ao original (propriedade round-trip).

---

### Requisito 5: Multipart Upload

**User Story:** Como um cliente da plataforma, eu quero fazer upload de objetos grandes em partes independentes e paralelas, para que eu possa otimizar throughput, retomar uploads interrompidos e suportar objetos de até 5TB.

#### Critérios de Aceitação

1. WHEN uma requisição CreateMultipartUpload é recebida com bucket e ObjectKey, THE MetadataPlane SHALL gerar um UploadId único, registrar o MultipartUpload com estado INITIATED e alocar um tentative_version_id.
2. WHEN uma requisição UploadPart é recebida com UploadId e PartNumber, THE DataPlane SHALL armazenar o payload da parte como chunk temporário referenciado em MultipartPart, retornando ETag da parte.
3. THE MetadataPlane SHALL suportar PartNumbers de 1 a 10.000; cada parte (exceto a última) deve ter tamanho mínimo de 5MB.
4. WHEN uma requisição UploadPart é recebida com um PartNumber já existente para o mesmo UploadId, THE DataPlane SHALL sobrescrever a parte anterior com o novo payload.
5. WHEN uma requisição CompleteMultipartUpload é recebida com a lista de (PartNumber, ETag), THE MetadataPlane SHALL: (a) validar que todos os PartNumbers e ETags correspondem a partes armazenadas, (b) concatenar as partes em ordem crescente de PartNumber para montar o Manifest final, (c) criar ObjectVersion(state=COMMITTED) e atualizar ObjectHead, (d) publicar evento no ChangeLog.
6. IF a validação de CompleteMultipartUpload falha (PartNumber inexistente, ETag incompatível, ordem inválida), THEN THE MetadataPlane SHALL rejeitar a requisição com erro InvalidPart ou InvalidPartOrder.
7. WHEN uma requisição AbortMultipartUpload é recebida, THE MetadataPlane SHALL marcar o MultipartUpload como ABORTED e enfileirar remoção dos chunks temporários no GC assíncrono.
8. WHEN uma requisição ListMultipartUploads é recebida, THE MetadataPlane SHALL retornar todos os multipart uploads em andamento no bucket.
9. WHEN uma requisição ListParts é recebida com UploadId, THE MetadataPlane SHALL retornar todas as partes armazenadas para o upload, ordenadas por PartNumber.
10. THE MetadataPlane SHALL garantir que o payload de um multipart upload não fica visível para GET/HEAD/LIST até CompleteMultipartUpload ser executado com sucesso.
11. THE MultipartUploadSerializer SHALL serializar um objeto MultipartUpload em formato JSON válido.
12. THE MultipartUploadParser SHALL parsear uma string JSON válida em um objeto MultipartUpload estruturado.
13. FOR ALL objetos MultipartUpload válidos, serializar para JSON e parsear de volta SHALL produzir objetos MultipartUpload equivalentes ao original (propriedade round-trip).
14. THE MultipartPartSerializer SHALL serializar um objeto MultipartPart em formato JSON válido.
15. THE MultipartPartParser SHALL parsear uma string JSON válida em um objeto MultipartPart estruturado.
16. FOR ALL objetos MultipartPart válidos, serializar para JSON e parsear de volta SHALL produzir objetos MultipartPart equivalentes ao original (propriedade round-trip).

---

### Requisito 6: Metadata Plane — Particionamento Lexicográfico e Consenso por Shard

**User Story:** Como o Metadata Plane da plataforma, eu quero que metadados de objetos sejam particionados por key-ranges lexicográficos dentro de cada bucket com consenso por shard, para que LIST seja eficiente, a consistência forte seja garantida e o sistema escale horizontalmente.

#### Critérios de Aceitação

1. THE MetadataService SHALL manter um PartitionMap como TreeMap indexado por (bucket_id, range_start), suportando operações floor/ceiling para resolução de "dado um ObjectKey, qual MetadataPartition cobre esse range" em O(log N).
2. THE MetadataService SHALL armazenar, para cada MetadataPartition: bucket_id, range_start, range_end, shard_id, ReplicationGroup (lista de réplicas com AZ e status), líder atual, epoch e split_state.
3. WHEN uma MetadataPartition sofre split, migração ou failover de líder, THE MetadataService SHALL atualizar o PartitionMap atomicamente e incrementar o epoch.
4. THE MetadataService SHALL suportar notificação de mudanças aos request routers via padrão Observer (GoF) para invalidação proativa de caches.
5. THE MetadataShard SHALL manter um WAL replicado com quorum commit (2 de 3 réplicas) via protocolo de consenso, garantindo que writes confirmados são duráveis em pelo menos 2 AZs.
6. THE Leader de cada MetadataShard SHALL manter liderança via lease renovável usando Distributed Locks (`com.mycloud.lock`); o lease tem duração configurável (padrão: 10 segundos).
7. WHEN o lease de um líder expira sem renovação, THE MetadataService SHALL iniciar nova eleição entre as réplicas saudáveis do ReplicationGroup, priorizando réplicas com WAL mais atualizado.
8. THE MetadataService SHALL registrar storage nodes de metadados via integração com o Service Discovery existente (`com.mycloud.discovery`).
9. IF o MetadataService recebe uma consulta para um bucket inexistente, THEN THE MetadataService SHALL retornar erro NoSuchBucket.
10. THE PartitionMapSerializer SHALL serializar um objeto PartitionMap em formato JSON válido.
11. THE PartitionMapParser SHALL parsear uma string JSON válida em um objeto PartitionMap estruturado.
12. FOR ALL objetos PartitionMap válidos, serializar para JSON e parsear de volta SHALL produzir objetos PartitionMap equivalentes ao original (propriedade round-trip).

---

### Requisito 7: Data Plane — Storage Nodes C++ com Payloads Imutáveis

**User Story:** Como um arquiteto da plataforma, eu quero que o Data Plane execute como processos C++ em containers leves que gerenciam payloads imutáveis com erasure coding e checksums, para que o I/O de disco e a codificação de redundância sejam otimizados em linguagem nativa enquanto o Metadata Plane Java gerencia coordenação e consistência.

#### Critérios de Aceitação

1. THE StorageNodeManager SHALL utilizar o módulo de compute existente (`com.mycloud.compute`, operação RunInstances) para lançar containers de storage nodes C++ em AZs distintas, com isolamento de rede via VPC (`com.mycloud.vpc`).
2. THE StorageNode C++ SHALL armazenar payloads como chunks imutáveis com tamanho configurável (padrão: 64MB); cada chunk é identificado por um hash de conteúdo (content-addressed).
3. THE StorageNode C++ SHALL implementar erasure coding (Reed-Solomon) configurável (padrão: 6 fragmentos de dados + 3 fragmentos de paridade distribuídos entre 3 AZs), permitindo reconstrução após perda de até 3 fragmentos.
4. THE StorageNode C++ SHALL validar checksums (CRC32C ou SHA-256) em cada operação de escrita e leitura, detectando corrupção silenciosa.
5. THE StorageNode C++ SHALL suportar operações: writeChunk, readChunk, readChunkRange (para Range GET), deleteChunk, getChunkStatus, verifyChecksum.
6. THE StorageNode C++ SHALL suportar Range reads eficientes: dado um offset e length dentro de um chunk, retornar apenas os bytes solicitados sem ler o chunk inteiro.
7. WHEN um StorageNode falha ou fica irresponsivo, THE StorageNodeManager SHALL detectar a falha via health checks periódicos e iniciar substituição lançando um novo container.
8. THE StorageNodeManager SHALL registrar cada StorageNode no Service Discovery (`com.mycloud.discovery`) ao lançamento e desregistrar ao término.
9. THE StorageNodeAdapter (Java) SHALL expor uma interface estável com operações: writePayload, readPayload, readPayloadRange, deletePayload, getPayloadStatus, verifyIntegrity.
10. THE StorageNodeAdapter SHALL utilizar o padrão Abstract Factory (GoF) para criar instâncias de adaptadores concretos (GrpcStorageNodeAdapter para produção, MockStorageNodeAdapter para testes).
11. THE MockStorageNodeAdapter SHALL simular chunks, erasure coding, checksums e falhas configuráveis para permitir testes realistas do pipeline de escrita/leitura sem containers C++ reais.
12. THE StorageNodeAdapter SHALL utilizar o padrão Adapter/Facade (GoF) para traduzir operações do Metadata Plane Java em chamadas gRPC ao StorageNode C++, isolando o domínio Java dos detalhes de transporte.
13. THE StorageNodeStatusSerializer SHALL serializar um objeto StorageNodeStatus em formato JSON válido.
14. THE StorageNodeStatusParser SHALL parsear uma string JSON válida em um objeto StorageNodeStatus estruturado.
15. FOR ALL objetos StorageNodeStatus válidos, serializar para JSON e parsear de volta SHALL produzir objetos StorageNodeStatus equivalentes ao original (propriedade round-trip).

---

### Requisito 8: Request Router com Roteamento por Key-Range

**User Story:** Como um cliente da plataforma, eu quero que minhas requisições sejam roteadas para o MetadataShard correto com latência mínima, para que operações de leitura e escrita tenham performance previsível independentemente do número de partições.

#### Critérios de Aceitação

1. WHEN uma requisição de operação (PutObject, GetObject, HeadObject, DeleteObject) é recebida, THE RequestRouter SHALL resolver o bucket no BucketDirectory, extrair o ObjectKey e consultar o PartitionMap cacheado localmente para resolver o MetadataShard e o líder da partição de destino.
2. THE RequestRouter SHALL manter um cache local do PartitionMap com refresh assíncrono periódico, evitando comportamento bi-modal.
3. WHEN o cache local do PartitionMap sofre cache miss, THE RequestRouter SHALL consultar o MetadataService e atualizar o cache antes de rotear a requisição.
4. THE RequestRouter SHALL rotear writes (PutObject, DeleteObject) e leituras (GetObject, HeadObject) exclusivamente para o líder do MetadataShard de destino, garantindo consistência forte.
5. IF o líder do MetadataShard de destino está indisponível ou o lease expirou, THEN THE RequestRouter SHALL invalidar a entrada do cache, reconsultar o MetadataService e rotear para o novo líder.
6. THE RequestRouter SHALL aplicar autenticação e autorização via integração com IAM (PEP/PDP) antes de rotear qualquer requisição.
7. THE RequestRouter SHALL integrar-se ao API Gateway existente via cadeia de filtros (Chain of Responsibility) para processamento de requisições.
8. WHEN uma requisição ListObjectsV2 é recebida, THE RequestRouter SHALL identificar os MetadataShards que cobrem o prefix solicitado e coordenar a listagem entre shards, mantendo ordem lexicográfica global.
9. THE RequestRouter SHALL aplicar rate limiting por partitioned prefix, suportando 3.500 PUT/COPY/POST/DELETE e 5.500 GET/HEAD por segundo por prefixo particionado.
10. IF o rate limit por prefixo é excedido, THEN THE RequestRouter SHALL rejeitar a requisição com erro SlowDown (HTTP 503).

---

### Requisito 9: Auto-Split de MetadataPartitions por Tamanho e Throughput

**User Story:** Como o Metadata Plane da plataforma, eu quero que MetadataPartitions sejam automaticamente divididas quando excedem limites de tamanho ou throughput, para que o sistema escale horizontalmente sem intervenção manual e sem downtime, e que hotspots em prefixos sequenciais sejam mitigados.

#### Critérios de Aceitação

1. WHEN uma MetadataPartition excede o limite de tamanho configurável (padrão: 10GB de metadados), THE AutoAdmin SHALL iniciar um PartitionSplit, dividindo a partição em duas partições-filhas com key-ranges lexicográficos disjuntos.
2. WHEN uma MetadataPartition excede o limite de throughput sustentado configurável (padrão: 5.500 GET/HEAD/s ou 3.500 PUT/DELETE/s), THE AutoAdmin SHALL iniciar um PartitionSplit por throughput (split-for-heat).
3. THE AutoAdmin SHALL escolher o ponto de split com base na distribuição de chaves observada (proxy para padrão de acesso), não necessariamente no meio do key-range, para mitigar hotspots em prefixos sequenciais.
4. WHEN um PartitionSplit é iniciado, THE AutoAdmin SHALL: (a) criar duas partições-filhas com novos ReplicationGroups, (b) copiar snapshot + tail do WAL para as filhas, (c) atualizar o PartitionMap no MetadataService atomicamente, (d) invalidar caches dos RequestRouters.
5. THE AutoAdmin SHALL garantir que o PartitionSplit não causa downtime: durante o split, a partição original continua servindo requisições até que as filhas estejam prontas e o cutover seja atômico.
6. IF um PartitionSplit falha durante a execução, THEN THE AutoAdmin SHALL reverter para a partição original sem perda de dados.
7. THE AutoAdmin SHALL utilizar o padrão Template Method (GoF) para definir o esqueleto do processo de split, permitindo que sub-etapas (snapshot, copy, cutover, cleanup) sejam customizáveis.
8. THE AutoAdmin SHALL monitorar continuamente tamanho e throughput de cada MetadataPartition via métricas coletadas dos MetadataShards.
9. THE AutoAdmin SHALL respeitar um cooldown configurável entre splits consecutivos da mesma partição (padrão: 5 minutos) para evitar instabilidade.

---

### Requisito 10: ChangeLog e Processamento Assíncrono (Async Plane)

**User Story:** Como um arquiteto da plataforma, eu quero que todas as mutações de metadados publiquem eventos em um ChangeLog por shard, para que workflows assíncronos (lifecycle, replicação, notificações, GC) sejam alimentados de forma desacoplada do caminho síncrono de commit.

#### Critérios de Aceitação

1. WHEN uma operação de escrita (PutObject, DeleteObject, CompleteMultipartUpload) é committed no MetadataShard, THE MetadataPlane SHALL publicar um ChangeLogEntry contendo: bucket_id, object_key, version_id, operation_type (PUT, DELETE, DELETE_MARKER, COMPLETE_MULTIPART), manifest_ref, source_region, timestamp_hlc.
2. THE ChangeLog SHALL ser particionado por MetadataShard, garantindo ordenação de eventos dentro de cada shard.
3. THE ChangeLog SHALL reter entradas por período configurável (padrão: 7 dias) para permitir replay e recuperação de consumidores.
4. THE AsyncPlane SHALL suportar múltiplos consumidores independentes do ChangeLog: LifecycleEvaluator, ReplicationWorker, NotificationPublisher, GarbageCollector.
5. THE AsyncPlane SHALL utilizar o padrão Observer (GoF) para desacoplar a publicação de eventos no ChangeLog dos consumidores assíncronos.
6. EACH consumidor do ChangeLog SHALL manter um checkpoint de posição de leitura, permitindo retomada após falha sem reprocessamento completo.
7. THE ChangeLog SHALL garantir entrega at-least-once aos consumidores; consumidores devem ser idempotentes.
8. THE ChangeLogEntrySerializer SHALL serializar um objeto ChangeLogEntry em formato JSON válido.
9. THE ChangeLogEntryParser SHALL parsear uma string JSON válida em um objeto ChangeLogEntry estruturado.
10. FOR ALL objetos ChangeLogEntry válidos, serializar para JSON e parsear de volta SHALL produzir objetos ChangeLogEntry equivalentes ao original (propriedade round-trip).

---

### Requisito 11: Lifecycle — Transições de Storage Class e Expiração

**User Story:** Como um cliente da plataforma, eu quero configurar regras de lifecycle que transicionem objetos entre storage classes e expirem versões automaticamente, para que eu possa otimizar custos de armazenamento sem intervenção manual.

#### Critérios de Aceitação

1. WHEN uma requisição PutBucketLifecycleConfiguration é recebida, THE BucketDirectory SHALL validar e armazenar as LifecycleRules associadas ao bucket, cada regra contendo: id, status (Enabled/Disabled), filter (prefix e/ou tags), transitions (dias → StorageClass), expiration (dias para versão corrente), noncurrent_version_expiration (dias para versões noncurrent).
2. THE LifecycleEvaluator SHALL consumir o ChangeLog e escanear ObjectHead e ObjectVersion por ranges, materializando ações elegíveis em filas de execução: TransitionQueue, ExpireCurrentQueue, ExpireNonCurrentQueue.
3. WHEN uma ação de Transition é elegível (objeto atingiu idade configurada), THE LifecycleEvaluator SHALL enfileirar a transição de StorageClass do objeto.
4. WHEN uma ação de Expiration é elegível em bucket com versionamento, THE LifecycleEvaluator SHALL criar um DeleteMarker como nova versão corrente (não apagar permanentemente).
5. WHEN uma ação de NoncurrentVersionExpiration é elegível, THE LifecycleEvaluator SHALL marcar versões noncurrent como GC_ELIGIBLE para remoção permanente pelo GarbageCollector.
6. THE LifecycleEvaluator SHALL respeitar a regra de que objetos com replication_status=PENDING não devem ser transicionados nem expirados.
7. THE LifecycleEvaluator SHALL operar de forma eventualmente consistente: atraso entre elegibilidade e execução é esperado e documentado.
8. THE LifecycleEvaluator SHALL utilizar o padrão Strategy (GoF) para permitir troca de algoritmos de avaliação de elegibilidade (por idade, por tamanho, por tags) em tempo de configuração.
9. THE LifecycleRuleSerializer SHALL serializar um objeto LifecycleRule em formato JSON válido.
10. THE LifecycleRuleParser SHALL parsear uma string JSON válida em um objeto LifecycleRule estruturado.
11. FOR ALL objetos LifecycleRule válidos, serializar para JSON e parsear de volta SHALL produzir objetos LifecycleRule equivalentes ao original (propriedade round-trip).

---

### Requisito 12: Replicação Cross-Region (CRR) e Same-Region (SRR)

**User Story:** Como um cliente da plataforma, eu quero configurar replicação automática e assíncrona de objetos entre buckets em regiões diferentes (CRR) ou na mesma região (SRR), para que eu tenha redundância geográfica e compliance com requisitos de localidade de dados.

#### Critérios de Aceitação

1. WHEN uma requisição PutBucketReplication é recebida, THE BucketDirectory SHALL validar e armazenar as ReplicationRules, exigindo que versionamento esteja habilitado tanto no bucket de origem quanto no de destino.
2. THE ReplicationWorker SHALL consumir o ChangeLog do bucket de origem e, para cada objeto elegível conforme as ReplicationRules, replicar o payload e metadados para o bucket de destino.
3. THE ReplicationWorker SHALL gravar o payload/manifesto na região destino, recriar a ObjectVersion e marcar replication_status=COMPLETED na origem.
4. THE MetadataPlane SHALL manter replication_status por versão de objeto com estados: PENDING, COMPLETED, FAILED, REPLICA.
5. THE ReplicationWorker SHALL ser idempotente: replicar a mesma versão múltiplas vezes não deve criar versões duplicadas no destino; o destino deve guardar source_region e source_version_id para deduplicação.
6. THE ReplicationWorker SHALL respeitar a regra de que DELETE de uma versão específica (versionId explícito) não é replicado, protegendo contra exclusões maliciosas cross-region.
7. THE ReplicationWorker SHALL suportar replicação de delete markers como configuração opcional por regra.
8. IF a replicação de um objeto falha após retries configuráveis, THEN THE ReplicationWorker SHALL marcar replication_status=FAILED e emitir métrica de falha.
9. THE ReplicationWorker SHALL expor métricas de replicação: bytes pendentes, operações pendentes e latência de replicação via integração com Observability (`com.mycloud.observability`).
10. THE ReplicationRuleSerializer SHALL serializar um objeto ReplicationRule em formato JSON válido.
11. THE ReplicationRuleParser SHALL parsear uma string JSON válida em um objeto ReplicationRule estruturado.
12. FOR ALL objetos ReplicationRule válidos, serializar para JSON e parsear de volta SHALL produzir objetos ReplicationRule equivalentes ao original (propriedade round-trip).

---

### Requisito 13: Garbage Collection de Payloads Órfãos

**User Story:** Como um operador da plataforma, eu quero que payloads órfãos (versões GC_ELIGIBLE, partes de multipart abortado, chunks sem referência) sejam removidos automaticamente do Data Plane, para que o armazenamento não cresça indefinidamente com dados inacessíveis.

#### Critérios de Aceitação

1. THE GarbageCollector SHALL consumir o ChangeLog e identificar ObjectVersions com state=GC_ELIGIBLE cujo grace period configurável (padrão: 24 horas) tenha expirado.
2. WHEN uma ObjectVersion GC_ELIGIBLE é identificada após o grace period, THE GarbageCollector SHALL solicitar remoção do Manifest e chunks associados ao DataPlane via StorageNodeAdapter.
3. THE GarbageCollector SHALL identificar MultipartUploads com estado ABORTED ou INITIATED cujo timeout configurável (padrão: 7 dias) tenha expirado, e remover chunks temporários associados.
4. THE GarbageCollector SHALL operar de forma idempotente: tentativas repetidas de remoção do mesmo chunk não devem causar erro.
5. THE GarbageCollector SHALL manter métricas de bytes recuperados, chunks removidos e taxa de erro via integração com Observability (`com.mycloud.observability`).
6. THE GarbageCollector SHALL respeitar a regra de que chunks referenciados por pelo menos uma ObjectVersion com state=COMMITTED não podem ser removidos (reference counting ou mark-and-sweep).
7. IF a remoção de um chunk falha, THEN THE GarbageCollector SHALL reenfileirar a remoção para retry com backoff exponencial.

---

### Requisito 14: Scrubber — Verificação Contínua de Integridade

**User Story:** Como um operador da plataforma, eu quero que a integridade dos dados armazenados seja verificada continuamente via checksums, para que corrupção silenciosa seja detectada e reparada antes que múltiplas cópias se deteriorem.

#### Critérios de Aceitação

1. THE Scrubber SHALL executar verificação periódica de integridade em todos os chunks armazenados nos StorageNodes, comparando checksums armazenados com checksums recalculados dos dados em disco.
2. WHEN o Scrubber detecta um chunk com checksum inválido, THE Scrubber SHALL reconstruir o chunk a partir dos fragmentos de erasure coding saudáveis e substituir o chunk corrompido.
3. IF o Scrubber não consegue reconstruir um chunk (fragmentos insuficientes), THEN THE Scrubber SHALL emitir alerta crítico e marcar o chunk como DEGRADED.
4. THE Scrubber SHALL priorizar verificação de chunks com maior tempo desde a última verificação (round-robin por idade).
5. THE Scrubber SHALL limitar o consumo de I/O para não degradar performance de operações normais de leitura/escrita (throttling configurável).
6. THE Scrubber SHALL manter métricas de chunks verificados, corrupções detectadas, reparos bem-sucedidos e falhas de reparo via integração com Observability (`com.mycloud.observability`).

---

### Requisito 15: Checksums e Validação de Integridade End-to-End

**User Story:** Como um cliente da plataforma, eu quero que checksums sejam validados em cada operação de upload e download, para que eu tenha garantia de integridade end-to-end dos meus dados.

#### Critérios de Aceitação

1. WHEN uma requisição PutObject ou UploadPart inclui um cabeçalho de checksum (Content-MD5, x-amz-checksum-crc32, x-amz-checksum-sha256), THE MetadataPlane SHALL validar o checksum contra o payload recebido antes de confirmar a escrita.
2. IF o checksum fornecido pelo cliente não corresponde ao payload recebido, THEN THE MetadataPlane SHALL rejeitar a operação com erro BadDigest.
3. THE DataPlane SHALL calcular e armazenar checksums (CRC32C) para cada chunk no momento da escrita, independentemente de o cliente ter fornecido checksum.
4. WHEN uma requisição GetObject é executada, THE DataPlane SHALL verificar checksums dos chunks lidos antes de retornar o payload ao cliente.
5. IF um chunk falha na verificação de checksum durante GetObject, THEN THE DataPlane SHALL tentar reconstruir o chunk via erasure coding e, se bem-sucedido, retornar o payload reconstruído; se falhar, retornar erro InternalError.
6. THE MetadataPlane SHALL armazenar o ETag (MD5 para upload simples, hash composto para multipart) e checksum_alg/checksum_value no ObjectVersion para verificação futura.
7. THE MetadataPlane SHALL suportar múltiplos algoritmos de checksum: CRC32, CRC32C, SHA-1, SHA-256.

---

### Requisito 16: Operações de API (Command Pattern)

**User Story:** Como um cliente da plataforma, eu quero interagir com o sistema via operações de API bem definidas (PutObject, GetObject, DeleteObject, ListObjectsV2, CreateMultipartUpload, etc.), para que eu possa gerenciar meus objetos de forma programática.

#### Critérios de Aceitação

1. THE StorageAPI SHALL expor as seguintes operações de bucket: CreateBucket, HeadBucket, DeleteBucket, ListBuckets, PutBucketVersioning, GetBucketVersioning, PutBucketLifecycleConfiguration, GetBucketLifecycleConfiguration, PutBucketReplication, GetBucketReplication.
2. THE StorageAPI SHALL expor as seguintes operações de objeto: PutObject, GetObject, HeadObject, DeleteObject, DeleteObjects (batch), CopyObject, ListObjectsV2, ListObjectVersions.
3. THE StorageAPI SHALL expor as seguintes operações de multipart: CreateMultipartUpload, UploadPart, CompleteMultipartUpload, AbortMultipartUpload, ListMultipartUploads, ListParts.
4. THE StorageAPI SHALL utilizar o padrão Command (GoF) para encapsular cada operação como um objeto, permitindo logging, auditoria e desfazimento.
5. WHEN CopyObject é invocado, THE StorageAPI SHALL copiar metadados e payload de um objeto de origem para um destino (mesmo bucket ou bucket diferente na mesma região), criando nova versão no destino sem transferir dados pelo cliente.
6. WHEN DeleteObjects (batch) é invocado com uma lista de ObjectKeys, THE StorageAPI SHALL processar cada deleção individualmente e retornar resultado por objeto (sucesso ou erro), sem que a falha de um objeto impeça a deleção dos demais.
7. THE StorageAPI SHALL integrar-se ao API Gateway existente, utilizando a cadeia de filtros (Chain of Responsibility) para autenticação, autorização e rate limiting.
8. IF uma operação é invocada para um bucket ou objeto inexistente, THEN THE StorageAPI SHALL retornar erro descritivo (NoSuchBucket, NoSuchKey) com código HTTP apropriado.
9. THE StorageAPI SHALL suportar Range GET via cabeçalho Range, retornando apenas os bytes solicitados do payload com código HTTP 206 Partial Content.
10. WHEN uma requisição GetObject inclui cabeçalho Range, THE DataPlane SHALL ler apenas os chunks necessários e retornar os bytes do range solicitado, suportando paralelismo por byte range.

---

### Requisito 17: Padrões de Projeto GoF Aplicados

**User Story:** Como um desenvolvedor da plataforma, eu quero que a arquitetura utilize padrões GoF de forma consistente e documentada, para que o código seja extensível, manutenível e compreensível.

#### Critérios de Aceitação

1. THE StorageNodeAdapterFactory SHALL utilizar o padrão Abstract Factory para criar famílias de adaptadores de storage (GrpcStorageNodeAdapter, MockStorageNodeAdapter) intercambiáveis por ambiente.
2. THE LifecycleEvaluator SHALL utilizar o padrão Strategy para permitir troca de algoritmos de avaliação de elegibilidade (por idade, por tamanho, por tags) em tempo de configuração.
3. THE BucketDirectory SHALL utilizar o padrão State para encapsular o comportamento específico de cada estado do ciclo de vida do bucket (CREATING, ACTIVE, DELETING).
4. THE AsyncPlane SHALL utilizar o padrão Observer para desacoplar publicação de eventos no ChangeLog dos consumidores assíncronos (LifecycleEvaluator, ReplicationWorker, NotificationPublisher, GarbageCollector).
5. THE StorageAPI SHALL utilizar o padrão Command para encapsular cada operação de API como um objeto com suporte a logging e auditoria.
6. THE ObjectBuilder SHALL utilizar o padrão Builder para construção passo a passo da configuração completa de um ObjectVersion (metadados, tags, checksum, manifest, storage class).
7. THE RequestRouter SHALL integrar-se ao API Gateway existente via padrão Chain of Responsibility para processamento de requisições através de filtros configuráveis (AuthN, AuthZ, RateLimit, Routing).
8. THE AutoAdmin SHALL utilizar o padrão Template Method para definir o esqueleto dos processos de split, heal e migração de MetadataPartitions, permitindo que sub-etapas sejam customizáveis.
9. THE StorageNodeAdapter SHALL utilizar o padrão Adapter/Facade para traduzir operações do Metadata Plane Java em chamadas gRPC ao StorageNode C++, isolando o domínio Java dos detalhes de transporte.
10. THE MetadataService SHALL utilizar o padrão Observer para notificar RequestRouters sobre mudanças no PartitionMap (splits, failovers, migrações).

---

## Requisitos Não-Funcionais

### Requisito NF-1: Latência de Operações

**User Story:** Como um cliente da plataforma, eu quero que operações de leitura e escrita respondam com latência baixa e previsível, para que minha aplicação tenha performance consistente em escala.

#### Critérios de Aceitação

1. WHEN uma operação HeadObject é executada, THE MetadataPlane SHALL responder em menos de 50ms no percentil 95 (p95).
2. WHEN uma operação GetObject é executada para um objeto hot (presente em cache do DataPlane), THE DataPlane SHALL entregar o primeiro byte (TTFB) em menos de 100ms no percentil 95 (p95).
3. WHEN uma operação PutObject (single object, até 5MB) é executada, THE MetadataPlane SHALL confirmar a escrita em menos de 200ms no percentil 95 (p95).
4. THE RequestRouter SHALL completar roteamento (resolução de bucket + lookup no PartitionMap cacheado) em menos de 5ms no percentil 99.
5. THE MetadataService SHALL responder a consultas de PartitionMap em menos de 10ms no percentil 99.

### Requisito NF-2: Throughput por Prefixo Particionado

**User Story:** Como um cliente da plataforma, eu quero que o sistema suporte alta taxa de requisições por prefixo, para que minha aplicação escale sem throttling em padrões de acesso intensivos.

#### Critérios de Aceitação

1. THE StorageService SHALL suportar pelo menos 3.500 requisições PUT/COPY/POST/DELETE por segundo por prefixo particionado.
2. THE StorageService SHALL suportar pelo menos 5.500 requisições GET/HEAD por segundo por prefixo particionado.
3. THE AutoAdmin SHALL executar split dinâmico de MetadataPartitions para redistribuir carga quando um prefixo excede os limites de throughput.

### Requisito NF-3: Durabilidade

**User Story:** Como um cliente da plataforma, eu quero que meus dados sejam armazenados com durabilidade de 99.999999999% (11 nines), para que a probabilidade de perda de dados seja negligível.

#### Critérios de Aceitação

1. THE DataPlane SHALL armazenar payloads com erasure coding (Reed-Solomon) distribuído entre pelo menos 3 Availability Zones, permitindo reconstrução após perda de uma AZ inteira.
2. THE Scrubber SHALL verificar continuamente a integridade de chunks e reparar corrupção silenciosa antes que múltiplos fragmentos se deteriorem.
3. THE MetadataPlane SHALL garantir que um write confirmado ao cliente está persistido em WAL de pelo menos 2 réplicas em AZs distintas.
4. THE StorageNode SHALL aplicar checksums em todas as operações de escrita e leitura para detectar corrupção silenciosa (silent data errors).

### Requisito NF-4: Disponibilidade

**User Story:** Como um cliente da plataforma, eu quero que o sistema mantenha disponibilidade de 99.9% mensal, para que minha aplicação tenha acesso confiável aos dados armazenados.

#### Critérios de Aceitação

1. THE StorageService SHALL ter como meta de disponibilidade 99.9% (SLO) de uptime mensal para operações de leitura e escrita.
2. WHEN uma AZ inteira fica indisponível, THE MetadataPlane SHALL manter quórum de escrita (2 de 3 réplicas) e continuar servindo operações sem interrupção.
3. WHEN uma AZ inteira fica indisponível, THE DataPlane SHALL reconstruir chunks a partir de fragmentos de erasure coding nas AZs saudáveis.
4. THE MetadataService SHALL completar failover de líder (detecção + eleição + início de serviço) em menos de 15 segundos (SLO).

### Requisito NF-5: Segurança e Isolamento

**User Story:** Como um arquiteto de segurança, eu quero que o sistema garanta isolamento multi-tenant, criptografia e autenticação forte, para que dados de um tenant não sejam acessíveis por outro e dados em repouso estejam protegidos.

#### Critérios de Aceitação

1. THE RequestRouter SHALL integrar-se ao sistema IAM existente (`com.mycloud.core.identity`, `com.mycloud.security`) para autenticação e autorização de todas as operações.
2. THE StorageNode SHALL criptografar todos os dados em repouso com AES-256; chaves de criptografia são gerenciadas por bucket.
3. THE StorageNodeAdapter SHALL utilizar mTLS para comunicação entre o Metadata Plane Java e os StorageNodes C++, garantindo autenticação mútua e criptografia em trânsito.
4. THE StorageService SHALL garantir isolamento de dados entre tenants: operações de um tenant não podem acessar buckets ou objetos de outro tenant.
5. THE StorageNode containers SHALL executar em VPCs isoladas via integração com o módulo VPC (`com.mycloud.vpc`).

### Requisito NF-6: Observabilidade

**User Story:** Como um operador da plataforma, eu quero métricas, logs e eventos estruturados sobre operações, partições e saúde do sistema, para que eu possa monitorar performance e diagnosticar problemas.

#### Critérios de Aceitação

1. THE StorageService SHALL expor métricas dos Four Golden Signals (Latência, Tráfego, Erros, Saturação) via integração com o MetricsCollector existente (`com.mycloud.observability`).
2. THE StorageService SHALL expor métricas por bucket: NumberOfObjects, BucketSizeBytes, AllRequests, GetRequests, PutRequests, DeleteRequests, 4xxErrors, 5xxErrors, FirstByteLatency, TotalRequestLatency.
3. THE StorageService SHALL expor métricas por MetadataPartition: tamanho em bytes, throughput consumido, status de líder, lag de replicação.
4. THE AutoAdmin SHALL emitir eventos estruturados para cada operação de split, heal, migração e failover, consultáveis por bucket e intervalo de tempo.
5. THE ReplicationWorker SHALL expor métricas de replicação: ReplicationLatency, BytesPendingReplication, OperationsPendingReplication, OperationsFailedReplication.
6. THE GarbageCollector SHALL expor métricas de GC: BytesReclaimed, ChunksDeleted, OrphanedMultipartPartsDeleted.
