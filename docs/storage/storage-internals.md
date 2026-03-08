# Internals do Módulo Storage — `com.mycloud.storage`

> **Documento progressivo**: cada seção assume que o leitor leu as anteriores.
> Escrito em Português (pt-BR), no mesmo estilo dos docs de `compute`, `dynamodb` e `vpc`.
> Este documento descreve a implementação real presente neste repositório.

> **Observação importante sobre o escopo atual**
> O design de alto nível do S3-like storage já separa Control Plane, Metadata Plane, Data Plane e Async Plane.
> Na build atual, porém, quase tudo roda dentro do processo Java com `InMemory*Repository` e `MockStorageNodeAdapter`.
> O contrato para um Data Plane externo existe (`StorageNodeAdapter`, `GrpcStorageNodeAdapter`), mas a integração gRPC ainda é um stub.

---

## Seção 1: Por que Storage? O Problema do S3-Like Multi-Tenant

O módulo `com.mycloud.storage` resolve um problema clássico de cloud: como oferecer armazenamento de objetos com semântica parecida com S3 para múltiplos tenants, preservando:

- namespace global de buckets
- leitura consistente após escrita
- listagem lexicográfica por prefixo
- versionamento com delete markers
- multipart upload
- verificação de integridade ponta a ponta
- workflows assíncronos para lifecycle, replicação, GC e scrubber

Uma operação aparentemente simples como `PutObject` exige várias decisões coordenadas:

1. descobrir se o bucket existe e está ativo
2. resolver qual partição de metadados é dona daquela `objectKey`
3. descobrir quem é o líder daquela partição
4. validar precondições (`If-Match`, `If-None-Match`) e checksum
5. persistir o payload no Data Plane
6. persistir a nova `ObjectVersion`
7. atualizar a `ObjectHead`, que define a versão visível
8. publicar uma entrada no `ChangeLog` para os workers assíncronos

Se qualquer etapa dessas for desenhada de forma errada, aparecem bugs típicos de storage distribuído:

- `GET` vendo uma versão antiga depois de um `PUT`
- `LIST` em ordem errada ou com paginação inconsistente
- `DELETE` apagando a versão errada
- multipart upload expondo payload antes do `Complete`
- replicação criando duplicatas
- GC removendo payload ainda referenciado

### A analogia do cartório com galpões

Pense no sistema como um **cartório central ligado a vários galpões**:

- o **`BucketDirectory`** é o cartório que registra nomes globais de buckets
- o **`MetadataService`** é o índice que diz em qual faixa lexicográfica cada chave cai
- a **`ObjectHead`** é a ficha visível do objeto: "qual versão vale agora?"
- a **`ObjectVersion`** é o documento histórico imutável de cada versão
- o **`StorageNodeAdapter`** é o operador que vai até o galpão buscar ou guardar bytes
- o **`ChangeLog`** é o livro-caixa que avisa os processos assíncronos sobre mutações já committed

O cliente não fala diretamente com o galpão.
Ele fala com a fachada `StorageAPI`, que usa `RequestRouter`, `BucketDirectory`, `MetadataService` e `ObjectOperationService` para chegar ao lugar certo.

### O que o módulo expõe

A fachada pública é `StorageAPI`.
Ela cobre três grupos de operações:

| Grupo | Operações principais |
|---|---|
| Buckets | `CreateBucket`, `HeadBucket`, `DeleteBucket`, `ListBuckets`, `Put/GetBucketVersioning`, `Put/GetBucketLifecycle`, `Put/GetBucketReplication` |
| Objetos | `PutObject`, `GetObject`, `HeadObject`, `DeleteObject`, `DeleteObjects`, `CopyObject`, `ListObjectsV2`, `ListObjectVersions` |
| Multipart | `CreateMultipartUpload`, `UploadPart`, `CompleteMultipartUpload`, `AbortMultipartUpload`, `ListMultipartUploads`, `ListParts` |

O `StorageServiceFactory` também registra as rotas base no gateway:

```text
/storage/buckets
/storage/objects
/storage/multipart
```

---

## Seção 2: Arquitetura Geral — Quatro Planos em uma Build In-Memory

Mesmo rodando em memória nesta build, a arquitetura já separa responsabilidades em quatro planos.

| Plano | Componentes principais | Papel |
|---|---|---|
| Global Control Plane | `BucketDirectory`, `BucketStateMachine` | namespace global de buckets, versionamento, lifecycle e replicação por bucket |
| Metadata Plane | `MetadataService`, `VersioningService`, `ObjectOperationService`, `MultipartService` | fonte da verdade dos metadados de objetos |
| Data Plane | `StorageNodeManager`, `StorageNodeAdapter`, `MockStorageNodeAdapter` | armazenamento e leitura do payload |
| Async Plane | `ChangeLog`, `LifecycleEvaluator`, `ReplicationWorker`, `GarbageCollector`, `Scrubber` | pós-processamento assíncrono sem impactar o caminho síncrono |

### Diagrama de alto nível

```mermaid
graph TD
    Client["Cliente / SDK / HTTP"]

    subgraph API["Camada de API"]
        SA["StorageAPI"]
        CMD["StorageCommand<br/>+ PartitionBoundCommand"]
        AF["StorageAdmissionFilter"]
    end

    subgraph Control["Control Plane"]
        BD["BucketDirectory<br/>State Pattern"]
        BSM["BucketStateMachine"]
    end

    subgraph Metadata["Metadata Plane"]
        RR["RequestRouter"]
        MS["MetadataService<br/>Observer"]
        VS["VersioningService"]
        OOS["ObjectOperationService"]
        MPS["MultipartService"]
        LES["LeaderElectionService"]
    end

    subgraph Data["Data Plane"]
        SNM["StorageNodeManager"]
        SNA["StorageNodeAdapter"]
        MOCK["MockStorageNodeAdapter"]
        GRPC["GrpcStorageNodeAdapter (stub)"]
    end

    subgraph Async["Async Plane"]
        CL["ChangeLog"]
        LE["LifecycleEvaluator"]
        RW["ReplicationWorker"]
        GC["GarbageCollector"]
        SCR["Scrubber"]
        AA["AutoAdmin"]
    end

    Client --> AF --> SA
    SA --> CMD
    CMD --> RR
    RR --> BD
    RR --> MS
    RR --> OOS
    SA --> MPS
    BD --> BSM
    OOS --> VS
    OOS --> SNM
    MPS --> SNM
    SNM --> SNA
    SNA -.implementa.-> MOCK
    SNA -.implementa.-> GRPC
    OOS --> CL
    CL --> LE
    CL --> RW
    CL --> GC
    AA --> MS
    SCR --> SNM
    LES --> MS
```

### Como o módulo é montado

O ponto central de composição é `StorageServiceFactory`.
Ele instancia explicitamente os repositórios, serviços, workers e a API pública:

```java
public static StorageServiceContext create(StorageServiceConfig config) {
    var bucketDirectoryRepository = new InMemoryBucketDirectoryRepository();
    var objectHeadRepository = new InMemoryObjectHeadRepository();
    var objectVersionRepository = new InMemoryObjectVersionRepository();
    var multipartUploadRepository = new InMemoryMultipartUploadRepository();
    var multipartPartRepository = new InMemoryMultipartPartRepository();
    var metadataPartitionRepository = new InMemoryMetadataPartitionRepository();
    var changeLogRepository = new InMemoryChangeLogRepository();

    var metadataService = new MetadataService(metadataPartitionRepository, serviceRegistry);
    var storageNodeManager = new StorageNodeManager(adapterFactory, serviceRegistry);
    var bucketDirectory = new BucketDirectory(...);
    var leaderElectionService = new LeaderElectionService(metadataService, lockManager);
    var versioningService = new VersioningService(objectVersionRepository);
    var changeLog = new ChangeLog(changeLogRepository);
    var objectOperationService = new ObjectOperationService(...);
    var multipartService = new MultipartService(...);
    var requestRouter = new RequestRouter(bucketDirectory, metadataService, config.pep());
    var lifecycleEvaluator = new LifecycleEvaluator(...);
    var replicationWorker = new ReplicationWorker(...);
    var garbageCollector = new GarbageCollector(...);
    var scrubber = new Scrubber(storageNodeManager, metricsCollector);
    var autoAdmin = new AutoAdmin(metadataService, storageNodeManager, metricsCollector);
    var storageApi = new StorageAPI(...);

    changeLog.registerConsumer(lifecycleEvaluator);
    changeLog.registerConsumer(replicationWorker);
    changeLog.registerConsumer(garbageCollector);

    return new StorageServiceContext(...);
}
```

Essa composição explícita segue o mesmo estilo dos outros módulos do projeto: não há framework de DI escondendo dependências.

### Os padrões GoF efetivamente usados

| Padrão GoF | Onde aparece | O problema que resolve |
|---|---|---|
| **Command** | `StorageAPI` + classes `*Command` | cada operação de API vira um objeto executável e rastreável |
| **State** | `BucketStateMachine` + `CreatingState`/`ActiveState`/`DeletingState` | encapsula o comportamento do ciclo de vida do bucket |
| **Strategy** | `LifecycleStrategy` e `SplitStrategy` | permite trocar algoritmos sem alterar o serviço coordenador |
| **Template Method** | `PartitionSplitTemplate` | fixa a sequência do split e deixa os hooks variáveis |
| **Observer** | `MetadataService`, `LeaderElectionService`, `ChangeLog` | desacopla mudança de estado de seus consumidores |
| **Adapter / Facade** | `StorageNodeAdapter` | isola o domínio Java do Data Plane |
| **Abstract Factory** | `StorageNodeAdapterFactory` | troca famílias de adaptadores por ambiente |
| **Builder** | `ObjectVersionBuilder`, `ManifestBuilder` | construção passo a passo de objetos ricos |
| **Chain of Responsibility** | `StorageAdmissionFilter` no gateway | encaixa a lógica de admissão no pipeline de filtros |

---

## Seção 3: O Modelo de Domínio — Head, Version e Partitions

O storage gira em torno de três conceitos:

1. **bucket**: namespace lógico
2. **head**: ponteiro para a versão visível
3. **version**: histórico imutável

### `BucketDirectoryEntry`: a identidade global do bucket

```java
public record BucketDirectoryEntry(
        String bucketName,
        String bucketId,
        String ownerTenantId,
        String homeRegion,
        VersioningState versioningState,
        String lifecycleCfgRef,
        String replicationCfgRef,
        BucketStatus status,
        long createdAt
) {}
```

Esse record representa o bucket no diretório global.
Ele não conhece payload nem partições.
Ele sabe apenas:

- quem é o dono
- em qual região o bucket mora
- em que estado está
- qual é o estado de versionamento

### `ObjectHead`: o que está visível agora

```java
public record ObjectHead(
        String bucketId,
        String objectKey,
        String currentVersionId,
        boolean deletedCurrent,
        String etag,
        ChecksumAlgorithm checksumAlg,
        String checksumValue,
        long sizeBytes,
        StorageClass storageClass,
        long lastModifiedHlc
) {}
```

A `ObjectHead` responde à pergunta:

> "Se eu fizer `GET bucket/key` sem `versionId`, o que devo ver?"

Ela aponta para a versão atual e guarda os metadados que precisam ser lidos rapidamente no caminho de `HEAD`, `GET` e `LIST`.

### `ObjectVersion`: o histórico imutável

```java
public record ObjectVersion(
        String bucketId,
        String objectKey,
        String versionId,
        ObjectVersionState state,
        String manifestId,
        boolean deleteMarker,
        Map<String, String> metadataBlob,
        Map<String, String> tagsBlob,
        String aclBlobOrRef,
        long createdHlc,
        String sourceRegion,
        ReplicationStatus replicationStatus,
        String etag,
        ChecksumAlgorithm checksumAlgorithm,
        String checksumValue,
        long sizeBytes,
        StorageClass storageClass,
        String sourceVersionId
) {}
```

Cada `ObjectVersion` é imutável.
Quando algo muda, o sistema grava uma nova versão ou recria o record com outro estado.

Os campos que merecem atenção são:

- `state`: `COMMITTED` ou `GC_ELIGIBLE` na prática atual
- `deleteMarker`: diferencia uma versão de payload de um tombstone lógico
- `replicationStatus`: `PENDING`, `COMPLETED`, `FAILED` ou `REPLICA`
- `sourceRegion` e `sourceVersionId`: usados para idempotência de replicação

### `ObjectHead` vs `ObjectVersion`

Essa é a separação estrutural mais importante do módulo:

- `ObjectVersion` preserva o histórico
- `ObjectHead` define a verdade visível do presente

Isso permite:

- listar apenas a visão atual do bucket
- recuperar versões antigas via `versionId`
- inserir delete markers sem destruir histórico
- reconstruir a `ObjectHead` quando a versão corrente é removida

### Partições: dono lexicográfico de uma faixa de chaves

O dono de uma faixa lexicográfica é `MetadataPartition`:

```java
public record MetadataPartition(
        String bucketId,
        String rangeStart,
        String rangeEnd,
        String shardId,
        long epoch,
        SplitState splitState,
        ReplicationGroup replicationGroup
) {
    public boolean covers(String key) { ... }
}
```

Quando a API precisa rotear uma operação de objeto, ela não fala em `TreeMap` ou em shard explicitamente.
Ela resolve um `PartitionInfo`, que é a visão operacional da partição:

```java
public record PartitionInfo(
        String bucketId,
        String shardId,
        String rangeStart,
        String rangeEnd,
        ReplicationGroup replicationGroup,
        long epoch,
        SplitState splitState
) {
    public String leaderId() { ... }
    public List<Replica> replicas() { ... }
}
```

E, a partir dele, deriva um `PartitionContext`, que contém exatamente o que o caminho síncrono precisa:

```java
public record PartitionContext(
        String bucketId,
        String shardId,
        String leaderReplicaId,
        String leaderNodeId,
        String leaderAvailabilityZone
) {}
```

### Multipart como estado temporário explícito

Enquanto um multipart não é completado, o payload final não existe como objeto.
O sistema persiste esse workflow em dois records:

- `MultipartUpload`: sessão lógica do upload
- `MultipartPart`: cada parte temporária escrita no Data Plane

Essa separação impede que um objeto parcialmente montado apareça em `GET` ou `LIST`.

---

## Seção 4: Como uma Requisição é Roteada

O caminho de entrada padrão é:

1. `StorageAPI` cria um `StorageCommand`
2. `RequestRouter` aplica IAM e resolve a partição
3. se o comando implementa `PartitionBoundCommand`, o router injeta um `PartitionContext`
4. o comando chama o serviço de domínio correto

### O contrato de comando

```java
public interface StorageCommand<R> {
    String operationName();
    String bucketName();
    default String objectKey() { return null; }
    default boolean isWriteOperation() { return false; }
    R execute();
}
```

Para operações dependentes de partição existe uma extensão do contrato:

```java
public interface PartitionBoundCommand<R> extends StorageCommand<R> {
    void bindPartitionContext(PartitionContext context);
}
```

As implementações concretas reaproveitam `AbstractPartitionBoundCommand`, que guarda o contexto já resolvido.

### Exemplo: `PutObjectCommand`

```java
public final class PutObjectCommand extends AbstractPartitionBoundCommand<PutObjectResult> {
    @Override
    public String operationName() { return "PutObject"; }

    @Override
    public String bucketName() { return request.bucketName(); }

    @Override
    public String objectKey() { return request.objectKey(); }

    @Override
    public boolean isWriteOperation() { return true; }

    @Override
    public PutObjectResult execute() {
        return objectOperationService.putObject(request, requirePartitionContext());
    }
}
```

### O `RequestRouter`

O router faz três coisas fundamentais:

1. valida autorização via `PolicyEnforcementPoint`
2. descobre o `bucketId` do bucket nominal
3. resolve e cacheia a partição responsável pela chave

```java
public <T> OperationResult<T> route(StorageCommand<T> command) {
    enforceIam(command);
    if (command instanceof PartitionBoundCommand<T> partitionBoundCommand && command.objectKey() != null) {
        String bucketId = bucketDirectory.requireActiveBucket(command.bucketName()).bucketId();
        PartitionInfo partitionInfo = resolvePartition(bucketId, command.objectKey());
        partitionBoundCommand.bindPartitionContext(PartitionContext.fromPartition(partitionInfo));
    }
    return OperationResult.success(command.execute());
}
```

### Cache de `PartitionMap`

O router mantém um `PartitionMapCache` local.
Cada entrada é versionada com o `version` do bucket no `MetadataService`.

Quando algo muda no mapa de partições:

- o `MetadataService` notifica seus `PartitionMapObserver`s
- o `RequestRouter` recebe um `PartitionMapChangeEvent`
- o cache daquele bucket é invalidado

Também existe uma limpeza periódica:

```java
this.refreshScheduler.scheduleAtFixedRate(this::evictStaleEntries, 30, 30, TimeUnit.SECONDS);
```

Isso reduz o risco de o router continuar usando uma visão velha depois de split ou failover de líder.

### `routeList`: intenção distribuída, implementação local

Para `ListObjectsV2`, o router já consulta todas as partições que cobrem um prefixo:

```java
for (PartitionInfo partitionInfo : metadataService.resolvePartitionsForPrefix(bucketId, command.prefix())) {
    cache.put(bucketId + "|" + partitionInfo.rangeStart(), partitionInfo, metadataService.getVersion(bucketId));
}
```

Na implementação atual, porém, a execução efetiva da lista ainda usa o índice global do `InMemoryObjectHeadRepository`, não um fan-out real para múltiplos shards.

Em outras palavras:

- a camada de roteamento já é multi-shard aware
- a execução da listagem ainda é otimizada para a build in-memory

Isso é importante porque documenta o estágio atual do módulo sem fingir que o fan-out distribuído já está completo.

---

## Seção 5: Caminho Síncrono de Objetos — PUT, GET, HEAD, DELETE e COPY

### 5.1 `PutObject`: persistir payload, depois apontar a head

O `ObjectOperationService.putObject()` é o coração do caminho síncrono:

```java
public PutObjectResult putObject(PutObjectRequest request, PartitionContext context, String forcedVersionId) {
    if (request.payload().length > SINGLE_UPLOAD_LIMIT_BYTES) {
        throw new PayloadTooLargeException(request.payload().length);
    }

    BucketDirectoryEntry bucket = bucketDirectory.requireActiveBucket(request.bucketName());
    ObjectHead currentHead = objectHeadRepository.findByBucketAndKey(bucket.bucketId(), request.objectKey()).orElse(null);
    checkPreconditions(currentHead, request);

    StorageNodeAdapter adapter = storageNodeManager.ensureAdapter(context.leaderNodeId(), context.leaderAvailabilityZone());
    WritePayloadResult payload = adapter.writePayload(...);

    if (bucket.versioningState() == VersioningState.DISABLED && currentHead != null) {
        objectVersionRepository.findByBucketKeyAndVersion(...).ifPresent(versioningService::markGcEligible);
    }

    ObjectVersion version = versioningService.createCommittedVersion(...);
    objectHeadRepository.save(new ObjectHead(...));
    publishChange(context, bucket.bucketId(), request.objectKey(), version.versionId(), OperationType.PUT, manifestId);
    return new PutObjectResult(...);
}
```

#### O que realmente acontece

1. valida limite de 5 GB para upload simples
2. valida precondições condicionais
3. escreve o payload no `StorageNodeAdapter`
4. em bucket sem versionamento, marca a versão corrente antiga como `GC_ELIGIBLE`
5. cria uma nova `ObjectVersion` já em estado `COMMITTED`
6. atualiza a `ObjectHead`
7. publica uma entrada no `ChangeLog`
8. responde ao cliente

#### Diferença importante em relação ao design aspiracional

O documento de design fala em `ObjectVersion(PREPARED)` seguida de commit em duas fases.
A implementação atual ainda não materializa esse estágio intermediário.

Hoje o fluxo é:

```text
writePayload -> createCommittedVersion -> save ObjectHead -> publish ChangeLog
```

Isso mantém a build simples e consistente para o ambiente in-memory, mas é um detalhe importante para quem está lendo o código real.

### 5.2 Checksums e precondições

O `PutObjectRequest` já carrega tudo que o caminho síncrono precisa:

```java
public record PutObjectRequest(
        String bucketName,
        String objectKey,
        byte[] payload,
        Map<String, String> metadata,
        Map<String, String> tags,
        String acl,
        ChecksumAlgorithm checksumAlgorithm,
        String expectedChecksum,
        String ifMatch,
        String ifNoneMatch,
        StorageClass storageClass
) {}
```

As precondições são verificadas de forma local contra a `ObjectHead` atual:

```java
if (request.ifMatch() != null) {
    if (currentHead == null || !request.ifMatch().equals(currentHead.etag())) {
        throw new PreconditionFailedException("If-Match precondition failed");
    }
}
if (request.ifNoneMatch() != null && "*".equals(request.ifNoneMatch()) && currentHead != null && !currentHead.deletedCurrent()) {
    throw new PreconditionFailedException("If-None-Match precondition failed");
}
```

O checksum fornecido pelo cliente é validado no `StorageNodeAdapter.writePayload()`.
No mock atual, o algoritmo padrão é `SHA256` se o request não informar outro.

### 5.3 `GetObject` e `HeadObject`

`GetObject` resolve primeiro qual versão deve ser lida:

- se `versionId` veio no request, usa essa versão
- senão, lê a `ObjectHead`
- se a `head` está marcada como deletada, retorna `NoSuchKey`

Depois disso, a leitura do payload é delegada ao adapter:

```java
byte[] payload = request.rangeStart() == null
        ? adapter.readPayload(version.manifestId())
        : adapter.readPayloadRange(version.manifestId(), request.rangeStart(), ...);
```

O `GetObjectResult` usa `statusCode=206` quando há range request.

`HeadObject`, por sua vez, não toca o payload.
Ele devolve:

- `ObjectHead`
- `ObjectVersion`

Isso é suficiente para expor tamanho, ETag, checksum, storage class e demais metadados.

### 5.4 `DeleteObject`: três comportamentos diferentes

O comportamento depende de duas perguntas:

1. o request trouxe `versionId`?
2. o bucket tem versionamento?

#### Caso A: delete de versão específica

Se `versionId` veio no request:

- a versão específica vira `GC_ELIGIBLE`
- se ela era a versão atual, a `ObjectHead` é reconstruída
- a operação publica `OperationType.DELETE`

#### Caso B: delete sem `versionId` em bucket versionado

Se o bucket está `ENABLED` ou `SUSPENDED`:

- o sistema cria um delete marker via `VersioningService.insertDeleteMarker()`
- a `ObjectHead` passa a apontar para esse marker
- `deletedCurrent=true`
- o objeto some de `GET` e `LIST`, mas o histórico continua intacto

#### Caso C: delete sem `versionId` em bucket sem versionamento

Se o bucket está `DISABLED`:

- a versão corrente vira `GC_ELIGIBLE`
- a `ObjectHead` é removida
- o payload físico será limpo depois pelo `GarbageCollector`

### 5.5 `CopyObject`: leitura + escrita sem passar pelo cliente

O `CopyObject` resolve separadamente a partição de origem e a de destino:

```java
PartitionContext sourceContext = PartitionContext.fromPartition(
        metadataService.lookupPartition(sourceBucket.bucketId(), request.sourceKey())
);
PartitionContext destinationContext = PartitionContext.fromPartition(
        metadataService.lookupPartition(destinationBucket.bucketId(), request.destinationKey())
);
```

Depois ele:

1. faz `GetObject` na origem
2. faz `PutObject` no destino com o mesmo payload
3. usa metadados e tags override quando fornecidos

Esse detalhe importa porque corrige o cenário de cópia entre buckets ou partições diferentes.

### 5.6 Consistência forte na prática atual

Na build atual, a consistência read-after-write vem da ordem síncrona do código:

1. o payload é escrito
2. a versão committed é persistida
3. a head é atualizada
4. só então a API responde

Isso faz com que `GET`, `HEAD` e `LIST` vejam a versão nova imediatamente depois do retorno do `PUT`.

---

## Seção 6: Listagem Lexicográfica, Prefix e Paginação

O suporte a listagem depende de um detalhe de implementação importante: o `InMemoryObjectHeadRepository` usa um `TreeMap<String, ObjectHead>` por bucket.

```java
private final ConcurrentHashMap<String, TreeMap<String, ObjectHead>> byBucket = new ConcurrentHashMap<>();
```

Isso torna naturais duas operações:

- `rangeScan(startKey, endKey, limit)`
- `rangeScanWithPrefix(prefix, afterKey, limit)`

### Como a lista é construída

O `ObjectOperationService.listObjectsV2()`:

1. normaliza `prefix`, `delimiter` e `maxKeys`
2. decodifica o continuation token, se existir
3. pede ao repositório um `rangeScanWithPrefix`
4. elimina objetos com `deletedCurrent=true`
5. decide se cada chave vai para `contents` ou `commonPrefixes`
6. gera o próximo token se a lista foi truncada

### `delimiter` e pseudo-diretórios

Quando `delimiter` está presente, o código trabalha sobre o trecho restante da chave:

```java
String remainder = head.objectKey().substring(Math.min(effectivePrefix.length(), head.objectKey().length()));
int delimiterIndex = remainder.indexOf(effectiveDelimiter);
if (delimiterIndex >= 0) {
    commonPrefixes.add(effectivePrefix + remainder.substring(0, delimiterIndex + effectiveDelimiter.length()));
    ...
}
```

Na prática:

- `prefix="images/"`
- `delimiter="/"`
- chave `images/2026/03/photo.jpg`

gera `commonPrefix = "images/2026/"`

### O token de continuação atual

Há um record `ContinuationToken` no domínio:

```java
public record ContinuationToken(
        String bucketId,
        String prefix,
        String lastKeySeen,
        long snapshotTs
) {}
```

Mas a implementação corrente da paginação usa um token inline em Base64:

```java
private String encodeToken(String bucketId, String prefix, String lastKey) {
    String raw = bucketId + "|" + prefix + "|" + lastKey + "|" + System.currentTimeMillis();
    return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
}
```

Então:

- o modelo de domínio já existe
- o token real ainda é serializado manualmente no serviço

Isso é outro bom exemplo de diferença entre o contrato arquitetural e a implementação atual.

### `ListObjectVersions`

`ListObjectVersions` não usa a `ObjectHead` como fonte única.
Ele faz:

1. range scan de `ObjectHead`s elegíveis
2. para cada `objectKey`, busca `VersioningService.listVersionsForKey()`
3. ordena por `createdHlc` decrescente

Isso devolve a visão histórica, incluindo delete markers e versões não correntes.

---

## Seção 7: Multipart Upload — Estado Temporário Até o Commit Final

Multipart é tratado como um workflow explícito, não como uma sequência informal de `PutObject`s.

### 7.1 Criação da sessão

`createMultipartUpload()`:

1. valida que o bucket está ativo
2. gera `uploadId`
3. pede ao `VersioningService` um `tentativeVersionId`
4. persiste um `MultipartUpload` com `state=INITIATED`

O detalhe importante é a semântica de `nextVersionId()`:

```java
public String nextVersionId(VersioningState versioningState) {
    if (versioningState == VersioningState.DISABLED || versioningState == VersioningState.SUSPENDED) {
        return "null-version-" + UUID.randomUUID();
    }
    return "version-" + UUID.randomUUID();
}
```

Ou seja:

- buckets versionados recebem um `version-*`
- buckets `DISABLED` e `SUSPENDED` ainda recebem um ID válido, mas com semântica de null-version

Isso evita objetos `ObjectVersion` inválidos com `versionId=null`.

### 7.2 Upload de partes

Cada `UploadPart`:

1. localiza o `MultipartUpload`
2. verifica se ele ainda está `INITIATED`
3. resolve a partição do objeto final
4. escreve a parte como payload temporário
5. salva um `MultipartPart`

O `tempManifestId` é determinístico:

```java
String tempManifestId = "multipart-" + upload.uploadId() + "-" + request.partNumber();
```

Isso torna natural sobrescrever uma parte já enviada com o mesmo `partNumber`.

### 7.3 `CompleteMultipartUpload`

O complete faz três validações essenciais:

1. a lista de partes não pode estar vazia
2. os `partNumber`s precisam estar em ordem crescente
3. toda parte, exceto a última, precisa ter pelo menos 5 MB

Trecho central:

```java
for (CompleteMultipartUploadRequest.PartETag partRef : request.parts()) {
    if (partRef.partNumber() <= previousPartNumber) {
        throw new InvalidPartOrderException("Parts must be supplied in ascending order");
    }
    MultipartPart storedPart = multipartPartRepository.findByUploadAndPart(upload.uploadId(), partRef.partNumber())
            .orElseThrow(() -> new InvalidPartException("Missing part " + partRef.partNumber()));
    if (!storedPart.etag().equals(partRef.etag())) {
        throw new InvalidPartException("ETag mismatch for part " + partRef.partNumber());
    }
    if (partRef.partNumber() != lastRequestedPart && storedPart.sizeBytes() < MIN_PART_SIZE_BYTES) {
        throw new InvalidPartException("Part " + partRef.partNumber() + " is smaller than 5 MB");
    }
    payload.writeBytes(adapter.readPayload(storedPart.tempManifestId()));
}
```

Depois disso, o serviço concatena todas as partes em memória e delega o commit final para `ObjectOperationService.putObject(...)`, reaproveitando o mesmo caminho síncrono do upload simples.

### 7.4 `AbortMultipartUpload`

O abort atual não apaga bytes imediatamente.
Ele apenas muda o estado para `ABORTED`.

Isso é intencional:

- o caminho síncrono continua rápido
- a limpeza física é delegada ao `GarbageCollector`

### 7.5 Invisibilidade antes do complete

Até que `CompleteMultipartUpload` seja chamado com sucesso:

- não existe `ObjectHead`
- não existe `ObjectVersion` committed do objeto final
- `GET` e `LIST` não enxergam o conteúdo parcial

Essa é uma das invariantes mais importantes do módulo.

---

## Seção 8: Control Plane de Buckets — Estado, Versionamento, Lifecycle e Replicação

### 8.1 Criação e remoção de buckets

`BucketDirectory.createBucket()`:

1. valida o nome
2. rejeita duplicatas globais
3. cria o bucket em estado `CREATING`
4. inicializa as partições de metadados
5. transiciona o bucket para `ACTIVE`
6. cria o `VersioningConfig` inicial

Os nomes válidos obedecem:

- 3 a 63 caracteres
- apenas minúsculas, números, `-` e `.`
- não podem começar ou terminar com `.` ou `-`
- não podem conter `..`
- não podem parecer endereço IP

### 8.2 State pattern do bucket

O estado do bucket é encapsulado por `BucketStateMachine`:

```java
public final class BucketStateMachine {
    private BucketState currentState;

    public void onCreateCompleted() { currentState.onCreateCompleted(this); }
    public void onDeleteRequested() { currentState.onDeleteRequested(this); }
    public void onDeleteCompleted() { currentState.onDeleteCompleted(this); }
}
```

As implementações concretas são simples e explícitas:

```java
public final class CreatingState implements BucketState {
    @Override
    public void onCreateCompleted(BucketStateMachine context) {
        context.transitionTo(new ActiveState());
    }
}

public final class ActiveState implements BucketState {
    @Override
    public void onDeleteRequested(BucketStateMachine context) {
        context.transitionTo(new DeletingState());
    }

    @Override
    public boolean allowsOperations() {
        return true;
    }
}
```

Isso evita espalhar `if (status == ...)` por todo o módulo.

### 8.3 Regras de deleção de bucket

`deleteBucket()` só prossegue se:

- o tenant chamador é o dono
- o bucket não tem `ObjectHead`s
- o bucket não tem multipart uploads em estado `INITIATED`

Se passar, o método:

1. muda o bucket para `DELETING`
2. apaga lifecycle rules
3. apaga replication rules
4. remove `VersioningConfig`
5. pede ao `MetadataService` para remover as partições do bucket
6. apaga o registro do diretório

### 8.4 Versionamento

O `BucketDirectory` controla a configuração de versionamento, mas quem cria e manipula versões é o `VersioningService`.

Regra importante:

> depois que um bucket entra em `ENABLED`, ele pode ir para `SUSPENDED`, mas não pode voltar para `DISABLED`

O `VersioningService` usa `ObjectVersionBuilder` para construir versões committed e delete markers:

```java
ObjectVersion version = new ObjectVersionBuilder()
        .bucketId(bucketId)
        .objectKey(objectKey)
        .versionId(versionId)
        .state(ObjectVersionState.COMMITTED)
        .manifestId(manifestId)
        .replicationStatus(ReplicationStatus.PENDING)
        .etag(etag)
        .checksum(checksumAlgorithm, checksumValue)
        .sizeBytes(sizeBytes)
        .storageClass(storageClass)
        .build();
```

### 8.5 Lifecycle e replicação por bucket

`BucketDirectory` também é o ponto de entrada para:

- `putBucketLifecycleConfiguration`
- `getBucketLifecycleConfiguration`
- `putBucketReplication`
- `getBucketReplication`

As regras são reescritas com `bucketId` já resolvido, o que impede referências cruzadas por nome no restante do módulo.

No caso de replicação há uma validação adicional:

- bucket de origem precisa ter versionamento ativo
- bucket de destino também precisa ter versionamento ativo
