# Design Técnico — S3-Like Object Storage

## Overview

Este documento descreve o design técnico do módulo `com.mycloud.storage`, um sistema de armazenamento de objetos distribuído que implementa a semântica do S3 moderno. O sistema transforma intenção declarativa de buckets e operações em payloads imutáveis, replicados, versionados e acessíveis via API REST com consistência forte.

A arquitetura segue separação rigorosa entre quatro planos: **Global Control Plane** (BucketDirectory — diretório global de nomes baseado em consenso), **Regional Metadata Plane** (Java — fonte da verdade fortemente consistente para metadados de objetos, shardado por key-ranges lexicográficos dentro de cada bucket), **Regional Data Plane** (C++ — storage nodes que gerenciam payloads imutáveis com erasure coding e checksums em containers `finch`) e **Async Plane** (ChangeLog por shard/bucket para replicação, lifecycle, notificações e GC).

O módulo integra-se ao framework existente: API Gateway (`com.mycloud.gateway`) para cadeia de filtros (Chain of Responsibility), IAM (`com.mycloud.core.identity`, `com.mycloud.security`) para autenticação/autorização, Service Discovery (`com.mycloud.discovery`) para registro de storage nodes, Load Balancer (`com.mycloud.balancer`) para roteamento, Distributed Locks (`com.mycloud.lock`) para leases de partição, Observability (`com.mycloud.observability`) para métricas, VPC (`com.mycloud.vpc`) para isolamento de rede e Compute (`com.mycloud.compute`) para orquestração de containers de storage nodes.

### Decisões de Design Chave

1. **Quatro planos separados**: Global Control Plane (BucketDirectory), Regional Metadata Plane (Java), Regional Data Plane (C++ em containers `finch`) e Async Plane (ChangeLog + workers). Essa separação permite escalar cada plano independentemente e reduzir blast radius.
2. **Consenso por shard de metadados**: Multi-Paxos com líder por ReplicationGroup, quorum WAL commit (2/3 réplicas em AZs distintas) para consistência forte.
3. **Particionamento lexicográfico por key-range**: Preserva `LIST prefix=...` como range scan natural, com split/merge adaptativo por tamanho e throughput.
4. **Payloads imutáveis com erasure coding**: Reed-Solomon (6+3) distribuído entre 3 AZs, checksums CRC32C em cada operação de I/O.
5. **Commit em duas fases para PUT**: ObjectVersion(PREPARED) → escrita no DataPlane → CAS de ObjectHead + ObjectVersion(COMMITTED). Garante read-after-write consistency.
6. **GoF exclusivamente**: Todos os padrões de extensibilidade usam padrões GoF documentados.
7. **InMemory Repositories**: Persistência via padrão Repository com implementações InMemory, consistente com o framework existente.
8. **`finch` como container runtime**: Storage nodes C++ executam em containers gerenciados via `finch`, não docker.
9. **State pattern para ciclo de vida de bucket**: Encapsula comportamento por estado (CREATING, ACTIVE, DELETING).
10. **ChangeLog desacoplado do commit**: Workflows assíncronos (lifecycle, replicação, GC, notificações) consomem ChangeLog sem afetar latência do caminho síncrono.

---

## Architecture

### Diagrama de Componentes de Alto Nível

```mermaid
graph TB
    subgraph "Client Layer"
        CLIENT[Client Application]
    end

    subgraph "API Gateway (com.mycloud.gateway)"
        GW[FilterChain<br/>AuthN → AuthZ → RateLimit → Routing]
    end

    subgraph "Global Control Plane (com.mycloud.storage)"
        BD[BucketDirectory<br/>State Pattern]
    end

    subgraph "Regional Metadata Plane (com.mycloud.storage)"
        RR[RequestRouter<br/>Chain of Responsibility]
        MS[MetadataService<br/>Observer Pattern]
        
        subgraph "Per-Shard Components"
            MSH[MetadataShard<br/>Multi-Paxos / WAL]
            LE[LeaderElectionService]
            OPS[ObjectOperationService<br/>Command Pattern]
        end

        subgraph "Multipart"
            MPS[MultipartService]
        end

        subgraph "Control Plane Regional"
            AA[AutoAdmin<br/>Template Method]
            SNM[StorageNodeManager]
        end
    end

    subgraph "Regional Data Plane (C++ in finch containers)"
        SN1[StorageNode AZ-1<br/>Erasure Coding + Checksums]
        SN2[StorageNode AZ-2<br/>Erasure Coding + Checksums]
        SN3[StorageNode AZ-3<br/>Erasure Coding + Checksums]
    end

    subgraph "Async Plane (com.mycloud.storage)"
        CL[ChangeLog<br/>Per-Shard]
        LE_EVAL[LifecycleEvaluator<br/>Strategy Pattern]
        RW[ReplicationWorker]
        GC[GarbageCollector]
        NP[NotificationPublisher]
        SCR[Scrubber]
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
    RR --> BD
    RR --> MS
    RR --> MSH
    RR --> MPS
    MSH --> OPS
    OPS --> SN1
    OPS --> SN2
    OPS --> SN3
    MSH --> CL
    CL --> LE_EVAL
    CL --> RW
    CL --> GC
    CL --> NP
    SCR --> SN1
    SCR --> SN2
    SCR --> SN3
    AA --> MS
    AA --> SNM
    SNM --> CMP
    SNM --> SD
    SNM --> VPC
    LE --> LK
    LE --> MS
    RR --> IAM
    MS --> OBS
    AA --> OBS
    GC --> OBS
    RW --> OBS
end
```

### Fluxo de PutObject (Upload Simples)

```mermaid
sequenceDiagram
    participant C as Client
    participant GW as API Gateway
    participant RR as RequestRouter
    participant BD as BucketDirectory
    participant MS as MetadataService
    participant L as Leader (MetadataShard)
    participant F1 as Follower-1
    participant F2 as Follower-2
    participant SNA as StorageNodeAdapter
    participant SN as StorageNode C++

    C->>GW: PutObject(bucket, key, payload)
    GW->>GW: AuthN → AuthZ → RateLimit
    GW->>RR: Forward request
    RR->>BD: resolveBucket(bucketName)
    BD-->>RR: BucketDirectoryEntry(bucket_id, region, versioning_state)
    RR->>MS: lookupPartition(bucket_id, objectKey)
    MS-->>RR: PartitionInfo(shard_id, leader)
    RR->>L: PutObject Command

    L->>L: Allocate version_id, create ObjectVersion(PREPARED)
    par Replicate WAL (PREPARED)
        L->>F1: AppendWAL(PREPARED entry)
        L->>F2: AppendWAL(PREPARED entry)
    end
    F1-->>L: ACK
    Note over L: Quorum reached (2/3)

    L->>SNA: writePayload(manifest, payload, checksum)
    SNA->>SN: writeChunk(data, erasure_params)
    SN-->>SNA: ACK (durability confirmed)
    SNA-->>L: Payload durable

    L->>L: CAS ObjectHead.current_version_id = version_id
    L->>L: Mark ObjectVersion.state = COMMITTED
    par Replicate WAL (COMMITTED)
        L->>F1: AppendWAL(COMMITTED entry)
        L->>F2: AppendWAL(COMMITTED entry)
    end
    F1-->>L: ACK
    L->>L: Publish ChangeLogEntry

    L-->>RR: Success(ETag, version_id)
    RR-->>GW: 200 OK
    GW-->>C: 200 OK (ETag, version_id)
    F2-->>L: ACK (late, already committed)
```

### Fluxo de GetObject

```mermaid
sequenceDiagram
    participant C as Client
    participant RR as RequestRouter
    participant BD as BucketDirectory
    participant MS as MetadataService
    participant L as Leader (MetadataShard)
    participant SNA as StorageNodeAdapter
    participant SN as StorageNode C++

    C->>RR: GetObject(bucket, key, [versionId], [Range])
    RR->>BD: resolveBucket(bucketName)
    BD-->>RR: BucketDirectoryEntry
    RR->>MS: lookupPartition(bucket_id, objectKey)
    MS-->>RR: PartitionInfo(leader)
    RR->>L: GetObject Command

    L->>L: Verify lease valid
    L->>L: Read ObjectHead (linearizable)
    alt is_deleted_current = true AND no versionId
        L-->>RR: NoSuchKey (delete marker)
    else
        L->>L: Resolve manifest_id from ObjectVersion
        L->>SNA: readPayload(manifest_id, [range])
        SNA->>SN: readChunk(chunk_id, [offset, length])
        SN->>SN: Verify checksum
        SN-->>SNA: Chunk data
        SNA-->>L: Payload bytes
        L-->>RR: ObjectData(payload, metadata, ETag)
    end
    RR-->>C: 200 OK / 206 Partial Content
```

### Fluxo de ListObjectsV2

```mermaid
sequenceDiagram
    participant C as Client
    participant RR as RequestRouter
    participant BD as BucketDirectory
    participant MS as MetadataService
    participant S1 as Shard-1 Leader
    participant S2 as Shard-2 Leader

    C->>RR: ListObjectsV2(bucket, prefix, delimiter, maxKeys, continuationToken)
    RR->>BD: resolveBucket(bucketName)
    BD-->>RR: BucketDirectoryEntry
    RR->>MS: resolvePartitionsForPrefix(bucket_id, prefix)
    MS-->>RR: List[PartitionInfo] covering prefix range

    par Range scan across shards
        RR->>S1: rangeScan(prefix, delimiter, maxKeys, startKey)
        RR->>S2: rangeScan(prefix, delimiter, maxKeys, startKey)
    end
    S1-->>RR: ObjectKeys + CommonPrefixes (shard-1)
    S2-->>RR: ObjectKeys + CommonPrefixes (shard-2)

    RR->>RR: Merge results in lexicographic order
    RR->>RR: Apply maxKeys limit
    RR->>RR: Generate ContinuationToken if truncated

    RR-->>C: ListObjectsV2Response(contents, commonPrefixes, isTruncated, continuationToken)
```

### Fluxo de CompleteMultipartUpload

```mermaid
sequenceDiagram
    participant C as Client
    participant RR as RequestRouter
    participant L as Leader (MetadataShard)
    participant SNA as StorageNodeAdapter
    participant SN as StorageNode C++

    C->>RR: CompleteMultipartUpload(bucket, key, uploadId, parts[])
    RR->>L: CompleteMultipartUpload Command

    L->>L: Lookup MultipartUpload by uploadId
    L->>L: Validate all (partNumber, ETag) match stored parts
    alt Validation fails
        L-->>RR: InvalidPart / InvalidPartOrder
    else
        L->>SNA: assembleManifest(parts in order)
        SNA->>SN: Concatenate chunks → final Manifest
        SN-->>SNA: Final manifest_id
        SNA-->>L: Manifest assembled

        L->>L: Create ObjectVersion(COMMITTED, manifest_id)
        L->>L: CAS ObjectHead.current_version_id
        L->>L: Mark MultipartUpload state = COMPLETED
        L->>L: Publish ChangeLogEntry

        L-->>RR: Success(ETag, version_id)
    end
    RR-->>C: 200 OK (ETag, version_id)
```

### Fluxo de DeleteObject com Versionamento

```mermaid
sequenceDiagram
    participant C as Client
    participant RR as RequestRouter
    participant L as Leader (MetadataShard)

    C->>RR: DeleteObject(bucket, key, [versionId])
    RR->>L: DeleteObject Command

    alt Versioning Enabled AND no versionId
        L->>L: Create DeleteMarker as new ObjectVersion
        L->>L: Update ObjectHead.current_version_id = deleteMarker
        L->>L: Set ObjectHead.is_deleted_current = true
        L->>L: Publish ChangeLogEntry(DELETE_MARKER)
        L-->>RR: Success(deleteMarker version_id)
    else Versioning Enabled AND versionId specified
        L->>L: Lookup ObjectVersion by versionId
        L->>L: Mark ObjectVersion.state = GC_ELIGIBLE
        alt Was current version
            L->>L: Update ObjectHead to previous version
        end
        L->>L: Publish ChangeLogEntry(DELETE)
        L-->>RR: Success
    else Versioning Disabled
        L->>L: Mark ObjectVersion.state = GC_ELIGIBLE
        L->>L: Set ObjectHead.is_deleted_current = true
        L->>L: Publish ChangeLogEntry(DELETE)
        L-->>RR: Success
    end
    RR-->>C: 204 No Content
```

---

## Components and Interfaces

### Estrutura de Pacotes

```
com.mycloud.storage
├── api                          # StorageAPI, Commands (Command Pattern)
│   ├── StorageAPI
│   ├── command
│   │   ├── StorageCommand (interface)
│   │   ├── PutObjectCommand
│   │   ├── GetObjectCommand
│   │   ├── HeadObjectCommand
│   │   ├── DeleteObjectCommand
│   │   ├── DeleteObjectsCommand
│   │   ├── CopyObjectCommand
│   │   ├── ListObjectsV2Command
│   │   ├── ListObjectVersionsCommand
│   │   ├── CreateBucketCommand
│   │   ├── HeadBucketCommand
│   │   ├── DeleteBucketCommand
│   │   ├── ListBucketsCommand
│   │   ├── PutBucketVersioningCommand
│   │   ├── GetBucketVersioningCommand
│   │   ├── PutBucketLifecycleCommand
│   │   ├── GetBucketLifecycleCommand
│   │   ├── PutBucketReplicationCommand
│   │   ├── GetBucketReplicationCommand
│   │   ├── CreateMultipartUploadCommand
│   │   ├── UploadPartCommand
│   │   ├── CompleteMultipartUploadCommand
│   │   ├── AbortMultipartUploadCommand
│   │   ├── ListMultipartUploadsCommand
│   │   └── ListPartsCommand
│   └── filter
│       └── StorageAdmissionFilter (GatewayFilter)
├── controlplane                 # BucketDirectory, State Pattern
│   ├── BucketDirectory
│   ├── state
│   │   ├── BucketState (interface)
│   │   ├── CreatingState
│   │   ├── ActiveState
│   │   └── DeletingState
│   └── BucketStateMachine
├── metadata                     # Metadata Plane
│   ├── MetadataService
│   ├── MetadataShard
│   ├── PartitionMap
│   ├── ObjectOperationService
│   ├── MultipartService
│   └── VersioningService
├── dataplane                    # Data Plane adapters
│   ├── StorageNodeAdapter (interface)
│   ├── StorageNodeAdapterFactory (Abstract Factory)
│   ├── GrpcStorageNodeAdapter
│   ├── MockStorageNodeAdapter
│   ├── StorageNodeManager
│   └── manifest
│       ├── Manifest
│       └── ManifestBuilder
├── routing                      # Request routing
│   ├── RequestRouter
│   └── PartitionMapCache
├── election                     # Leader election
│   ├── LeaderElectionService
│   └── LeaderChangeObserver (interface)
├── async                        # Async Plane
│   ├── changelog
│   │   ├── ChangeLog
│   │   ├── ChangeLogEntry
│   │   └── ChangeLogConsumer (interface)
│   ├── lifecycle
│   │   ├── LifecycleEvaluator
│   │   ├── LifecycleStrategy (interface — Strategy Pattern)
│   │   ├── AgeBasedStrategy
│   │   ├── SizeBasedStrategy
│   │   └── TagBasedStrategy
│   ├── replication
│   │   └── ReplicationWorker
│   ├── gc
│   │   └── GarbageCollector
│   ├── notification
│   │   └── NotificationPublisher
│   └── scrubber
│       └── Scrubber
├── autoadmin                    # Auto-split, heal
│   ├── AutoAdmin
│   ├── SplitStrategy (interface — Strategy Pattern)
│   ├── SizeBasedSplitStrategy
│   ├── ThroughputBasedSplitStrategy
│   └── PartitionSplitTemplate (Template Method)
├── model                        # Domain objects
│   ├── BucketDirectoryEntry
│   ├── ObjectHead
│   ├── ObjectVersion
│   ├── MultipartUpload
│   ├── MultipartPart
│   ├── MetadataPartition
│   ├── ReplicationGroup
│   ├── Replica
│   ├── StorageNodeStatus
│   ├── ChangeLogEntry
│   ├── LifecycleRule
│   ├── ReplicationRule
│   ├── VersioningConfig
│   ├── ListObjectsV2Response
│   ├── ContinuationToken
│   └── enums
│       ├── BucketStatus
│       ├── VersioningState
│       ├── ObjectVersionState
│       ├── StorageClass
│       ├── ChecksumAlgorithm
│       ├── OperationType
│       ├── ReplicaRole
│       ├── ReplicaStatus
│       ├── MultipartUploadState
│       ├── SplitState
│       ├── ReplicationStatus
│       └── NodeHealth
├── repository                   # Repository interfaces + InMemory
│   ├── BucketDirectoryRepository
│   ├── ObjectHeadRepository
│   ├── ObjectVersionRepository
│   ├── MultipartUploadRepository
│   ├── MultipartPartRepository
│   ├── MetadataPartitionRepository
│   ├── ChangeLogRepository
│   ├── LifecycleRuleRepository
│   ├── ReplicationRuleRepository
│   └── inmemory
│       ├── InMemoryBucketDirectoryRepository
│       ├── InMemoryObjectHeadRepository
│       ├── InMemoryObjectVersionRepository
│       ├── InMemoryMultipartUploadRepository
│       ├── InMemoryMultipartPartRepository
│       ├── InMemoryMetadataPartitionRepository
│       ├── InMemoryChangeLogRepository
│       ├── InMemoryLifecycleRuleRepository
│       └── InMemoryReplicationRuleRepository
└── serialization                # Serializers/Parsers (round-trip)
    ├── BucketDirectoryEntrySerializer / BucketDirectoryEntryParser
    ├── ObjectHeadSerializer / ObjectHeadParser
    ├── ObjectVersionSerializer / ObjectVersionParser
    ├── MultipartUploadSerializer / MultipartUploadParser
    ├── MultipartPartSerializer / MultipartPartParser
    ├── PartitionMapSerializer / PartitionMapParser
    ├── StorageNodeStatusSerializer / StorageNodeStatusParser
    ├── ChangeLogEntrySerializer / ChangeLogEntryParser
    ├── LifecycleRuleSerializer / LifecycleRuleParser
    ├── ReplicationRuleSerializer / ReplicationRuleParser
    ├── ListObjectsV2ResponseSerializer / ListObjectsV2ResponseParser
    └── VersioningConfigSerializer / VersioningConfigParser
```

### 1. BucketDirectory (Requisito 1)

Gerencia o namespace global de buckets com unicidade garantida por consenso. Encapsula o ciclo de vida do bucket via State pattern.

- **Padrão GoF**: State (comportamento por estado do bucket)
- **Integração**: API Gateway (Chain of Responsibility), MetadataService, IAM
- **Interface**:

```java
public class BucketDirectory {
    BucketDirectoryEntry createBucket(CreateBucketRequest request);
    BucketDirectoryEntry headBucket(String bucketName);
    void deleteBucket(String bucketName, String tenantId);
    List<BucketDirectoryEntry> listBuckets(String tenantId);
    void putBucketVersioning(String bucketName, VersioningState state);
    VersioningConfig getBucketVersioning(String bucketName);
    void putBucketLifecycleConfiguration(String bucketName, List<LifecycleRule> rules);
    List<LifecycleRule> getBucketLifecycleConfiguration(String bucketName);
    void putBucketReplication(String bucketName, List<ReplicationRule> rules);
    List<ReplicationRule> getBucketReplication(String bucketName);
}
```

- Validação de BucketName: 3-63 chars, `[a-z0-9.-]`, não começa/termina com hífen ou ponto, não formato IP
- Unicidade global via `BucketDirectoryRepository`
- State pattern: `BucketState` interface com implementações `CreatingState`, `ActiveState`, `DeletingState`

```java
public interface BucketState {
    BucketStatus getStatus();
    void onCreateCompleted(BucketStateMachine context);
    void onDeleteRequested(BucketStateMachine context);
    void onDeleteCompleted(BucketStateMachine context);
    boolean allowsOperations();
}

public class BucketStateMachine {
    private BucketState currentState;
    void transitionTo(BucketState newState);
    BucketStatus getStatus();
    boolean allowsOperations();
}
```

### 2. RequestRouter (Requisito 8)

Ponto de entrada do Metadata Plane. Resolve bucket, consulta PartitionMap cacheado e roteia para o líder do MetadataShard correto.

- **Padrão GoF**: Chain of Responsibility (via GatewayFilter)
- **Integração**: API Gateway FilterChain, IAM, BucketDirectory, MetadataService
- **Interface**:

```java
public class RequestRouter {
    OperationResult route(StorageCommand command);
    ListObjectsV2Response routeList(ListObjectsV2Command command);
}

public class StorageAdmissionFilter implements GatewayFilter {
    void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain);
    int getOrder(); // 35 — entre RateLimit(30) e Routing(40)
}
```

- Cache local do PartitionMap com refresh assíncrono periódico
- Invalidação proativa via Observer do MetadataService
- Rate limiting por prefixo particionado: 3.500 PUT/COPY/POST/DELETE e 5.500 GET/HEAD por segundo
- Writes e reads → líder (consistência forte)

### 3. MetadataService (Requisito 6)

Serviço de metadados que mantém o PartitionMap como TreeMap indexado por (bucket_id, range_start).

- **Padrão GoF**: Observer (notificação de mudanças aos RequestRouters)
- **Integração**: Service Discovery, RequestRouter (Observer), Distributed Locks
- **Interface**:

```java
public class MetadataService {
    PartitionInfo lookupPartition(String bucketId, String objectKey);
    List<PartitionInfo> resolvePartitionsForPrefix(String bucketId, String prefix);
    void updatePartitionMap(String bucketId, PartitionMapUpdate update);
    void registerObserver(PartitionMapObserver observer);
    void notifyObservers(PartitionMapChangeEvent event);
    void initializePartitions(String bucketId, String region);
}
```

- `TreeMap<PartitionMapKey, MetadataPartition>` indexado por (bucket_id, range_start)
- Lookup via `floorEntry(key)` → O(log N)
- Atualização atômica com incremento de epoch
- Armazena para cada partição: bucket_id, range_start, range_end, shard_id, ReplicationGroup, líder, epoch, split_state

### 4. ObjectOperationService (Requisito 2)

Executa operações CRUD sobre objetos dentro de um MetadataShard. Cada operação é encapsulada como Command.

- **Padrão GoF**: Command (cada operação como objeto no log de consenso)
- **Integração**: StorageNodeAdapter, MetadataShard (WAL), ChangeLog
- **Interface**:

```java
public class ObjectOperationService {
    PutObjectResult putObject(PutObjectRequest request, PartitionContext context);
    GetObjectResult getObject(GetObjectRequest request, PartitionContext context);
    HeadObjectResult headObject(HeadObjectRequest request, PartitionContext context);
    DeleteObjectResult deleteObject(DeleteObjectRequest request, PartitionContext context);
    DeleteObjectsResult deleteObjects(DeleteObjectsRequest request, PartitionContext context);
    CopyObjectResult copyObject(CopyObjectRequest request, PartitionContext context);
}
```

- PutObject: PREPARED → writePayload → CAS ObjectHead + COMMITTED → ChangeLog
- GetObject: read ObjectHead (linearizable) → resolve manifest → readPayload
- DeleteObject: versioning-aware (delete marker vs GC_ELIGIBLE)
- Conditional writes: If-None-Match, If-Match verificados atomicamente no shard
- Validação: payload ≤ 5GB para upload simples

### 5. MultipartService (Requisito 5)

Gerencia o ciclo de vida de multipart uploads.

- **Integração**: StorageNodeAdapter, ObjectOperationService, ChangeLog
- **Interface**:

```java
public class MultipartService {
    CreateMultipartUploadResult createMultipartUpload(CreateMultipartUploadRequest request);
    UploadPartResult uploadPart(UploadPartRequest request);
    CompleteMultipartUploadResult completeMultipartUpload(CompleteMultipartUploadRequest request);
    void abortMultipartUpload(AbortMultipartUploadRequest request);
    ListMultipartUploadsResult listMultipartUploads(ListMultipartUploadsRequest request);
    ListPartsResult listParts(ListPartsRequest request);
}
```

- CreateMultipartUpload: gera UploadId, registra MultipartUpload(INITIATED), aloca tentative_version_id
- UploadPart: armazena chunk temporário, retorna ETag; sobrescreve parte existente com mesmo PartNumber
- CompleteMultipartUpload: valida (PartNumber, ETag), concatena partes, cria ObjectVersion(COMMITTED)
- AbortMultipartUpload: marca ABORTED, enfileira remoção de chunks no GC
- PartNumbers: 1 a 10.000; cada parte (exceto última) ≥ 5MB

### 6. VersioningService (Requisito 4)

Gerencia a lógica de versionamento de objetos.

- **Integração**: BucketDirectory, ObjectOperationService
- **Interface**:

```java
public class VersioningService {
    ObjectVersion createNewVersion(String bucketId, String objectKey, String manifestId,
                                    VersioningState versioningState);
    DeleteMarkerResult insertDeleteMarker(String bucketId, String objectKey);
    ObjectVersion getSpecificVersion(String bucketId, String objectKey, String versionId);
    List<ObjectVersion> listVersions(String bucketId, String prefix, int maxKeys);
}
```

- Versioning Enabled: cada PUT cria nova versão, DELETE insere delete marker
- Versioning Suspended: novos writes geram version_id=null, versões existentes preservadas
- Cada versão é o objeto inteiro (não delta)
- version_ids únicos e imutáveis dentro do bucket

### 7. StorageNodeAdapter (Requisito 7)

Traduz operações do Metadata Plane Java em chamadas gRPC ao StorageNode C++.

- **Padrão GoF**: Abstract Factory (StorageNodeAdapterFactory), Adapter/Facade
- **Integração**: StorageNode C++ (gRPC), Compute, VPC
- **Interface**:

```java
public interface StorageNodeAdapter {
    WritePayloadResult writePayload(String manifestId, byte[] payload, ChecksumAlgorithm algorithm, String expectedChecksum);
    byte[] readPayload(String manifestId);
    byte[] readPayloadRange(String manifestId, long offset, long length);
    void deletePayload(String manifestId);
    PayloadStatus getPayloadStatus(String manifestId);
    boolean verifyIntegrity(String manifestId);
}

public interface StorageNodeAdapterFactory {  // Abstract Factory
    StorageNodeAdapter create(StorageNodeConfig config);
}
```

- `GrpcStorageNodeAdapter` para produção (mTLS para comunicação segura)
- `MockStorageNodeAdapter` para testes (simula chunks, erasure coding, checksums, falhas configuráveis)

### 8. StorageNodeManager (Requisito 7)

Orquestra containers de storage nodes C++ via módulo de compute.

- **Integração**: Compute (`RunInstances`), Service Discovery, VPC
- **Interface**:

```java
public class StorageNodeManager {
    StorageNodeInfo launchStorageNode(String availabilityZone, StorageNodeConfig config);
    void terminateStorageNode(String nodeId);
    StorageNodeStatus healthCheck(String nodeId);
    void replaceUnhealthyNode(String nodeId);
    List<StorageNodeInfo> listStorageNodes(String availabilityZone);
}
```

- Lança containers via `com.mycloud.compute` com isolamento VPC
- Registra/desregistra no Service Discovery
- Health checks periódicos com substituição automática
- Containers executam com `finch` como runtime

### 9. LeaderElectionService (Requisito 6)

Eleição de líder por ReplicationGroup via lease renovável.

- **Padrão GoF**: Observer (notificação de mudanças de liderança)
- **Integração**: Distributed Locks (`com.mycloud.lock`), MetadataService
- **Interface**:

```java
public class LeaderElectionService {
    ElectionResult electLeader(String replicationGroupId);
    boolean renewLease(String replicationGroupId, String leaderId);
    void registerObserver(LeaderChangeObserver observer);
    void notifyObservers(LeaderChangeEvent event);
}

public interface LeaderChangeObserver {
    void onLeaderChanged(LeaderChangeEvent event);
}
```

- Lease via `LockManager.acquire()` com duração configurável (padrão: 10s)
- Prioriza réplicas com WAL mais atualizado
- Notifica MetadataService e RequestRouters via Observer

### 10. AutoAdmin (Requisito 9)

Subsistema de controle para auto-split de MetadataPartitions.

- **Padrão GoF**: Template Method (esqueleto de split), Strategy (algoritmos de split)
- **Integração**: MetadataService, Observability
- **Interface**:

```java
public class AutoAdmin {
    void monitorPartitions();
    SplitResult splitPartition(String partitionId, SplitStrategy strategy);
}

public interface SplitStrategy {  // Strategy pattern
    String chooseSplitPoint(PartitionMetrics metrics, KeyDistribution distribution);
}

public abstract class PartitionSplitTemplate {  // Template Method
    public final SplitResult execute(String partitionId) {
        MetadataPartition[] children = createChildPartitions(partitionId);
        copySnapshot(partitionId, children);
        tailWAL(partitionId, children);
        atomicCutover(partitionId, children);
        cleanup(partitionId);
        return new SplitResult(children);
    }
    protected abstract MetadataPartition[] createChildPartitions(String partitionId);
    protected abstract void copySnapshot(String partitionId, MetadataPartition[] children);
    protected abstract void tailWAL(String partitionId, MetadataPartition[] children);
    protected abstract void atomicCutover(String partitionId, MetadataPartition[] children);
    protected abstract void cleanup(String partitionId);
}
```

- Split por tamanho (>10GB) e por throughput (>5.500 GET/HEAD/s ou >3.500 PUT/DELETE/s)
- Split point baseado na distribuição de chaves observada (não necessariamente meio do range)
- Cooldown configurável entre splits (padrão: 5 min)
- Rollback se split falha durante execução

### 11. ChangeLog e Consumidores Assíncronos (Requisito 10)

Log de mudanças por shard que alimenta workflows assíncronos.

- **Padrão GoF**: Observer (desacoplamento publicação/consumo)
- **Interface**:

```java
public class ChangeLog {
    void publish(ChangeLogEntry entry);
    List<ChangeLogEntry> consume(String consumerId, String shardId, long afterPosition, int limit);
    void checkpoint(String consumerId, String shardId, long position);
}

public interface ChangeLogConsumer {
    void onEntries(List<ChangeLogEntry> entries);
    String getConsumerId();
}
```

- Particionado por MetadataShard
- Retenção configurável (padrão: 7 dias)
- Entrega at-least-once; consumidores devem ser idempotentes
- Consumidores: LifecycleEvaluator, ReplicationWorker, NotificationPublisher, GarbageCollector

### 12. LifecycleEvaluator (Requisito 11)

Worker assíncrono que avalia elegibilidade de lifecycle e materializa ações.

- **Padrão GoF**: Strategy (algoritmos de avaliação de elegibilidade)
- **Integração**: ChangeLog, ObjectHeadRepository, ObjectVersionRepository, Observability
- **Interface**:

```java
public class LifecycleEvaluator implements ChangeLogConsumer {
    void evaluate(String bucketId);
    void onEntries(List<ChangeLogEntry> entries);
}

public interface LifecycleStrategy {  // Strategy pattern
    boolean isEligible(ObjectHead head, ObjectVersion version, LifecycleRule rule);
}
```

- Estratégias: AgeBasedStrategy, SizeBasedStrategy, TagBasedStrategy
- Ações: TransitionQueue (StorageClass), ExpireCurrentQueue (delete marker), ExpireNonCurrentQueue (GC_ELIGIBLE)
- Objetos com replication_status=PENDING não são transicionados nem expirados
- Operação eventualmente consistente

### 13. ReplicationWorker (Requisito 12)

Worker assíncrono que replica objetos entre buckets.

- **Integração**: ChangeLog, StorageNodeAdapter, BucketDirectory, Observability
- **Interface**:

```java
public class ReplicationWorker implements ChangeLogConsumer {
    void onEntries(List<ChangeLogEntry> entries);
    ReplicationResult replicateObject(String sourceBucketId, String objectKey, String versionId,
                                       String destinationBucketId);
}
```

- Idempotente: deduplicação via source_region + source_version_id no destino
- DELETE de versão específica não é replicado (proteção contra exclusões maliciosas)
- Delete marker replication configurável por regra
- Métricas: bytes pendentes, operações pendentes, latência de replicação
- Retries com backoff exponencial; marca FAILED após retries esgotados

### 14. GarbageCollector (Requisito 13)

Worker assíncrono que remove payloads órfãos.

- **Integração**: ChangeLog, StorageNodeAdapter, Observability
- **Interface**:

```java
public class GarbageCollector implements ChangeLogConsumer {
    void onEntries(List<ChangeLogEntry> entries);
    void collectEligibleVersions();
    void collectOrphanedMultipartParts();
}
```

- Grace period configurável (padrão: 24h) antes de remoção
- MultipartUploads ABORTED/INITIATED com timeout (padrão: 7 dias)
- Idempotente: remoção repetida do mesmo chunk não causa erro
- Reference counting: chunks referenciados por ObjectVersion COMMITTED não são removidos
- Retry com backoff exponencial em caso de falha

### 15. Scrubber (Requisito 14)

Worker de verificação contínua de integridade.

- **Integração**: StorageNodeAdapter, Observability
- **Interface**:

```java
public class Scrubber {
    void verifyChunkIntegrity(String chunkId);
    void repairCorruptedChunk(String chunkId);
    void runFullScan();
}
```

- Verificação periódica de checksums em todos os chunks
- Reconstrução via erasure coding quando checksum inválido
- Alerta crítico se reconstrução impossível (fragmentos insuficientes)
- Round-robin por idade (prioriza chunks com maior tempo desde última verificação)
- Throttling configurável para não degradar I/O normal

### 16. StorageAPI (Requisito 16)

Ponto de entrada da API que encapsula cada operação como Command.

- **Padrão GoF**: Command (cada operação como objeto)
- **Integração**: API Gateway (Chain of Responsibility), RequestRouter
- **Interface**:

```java
public class StorageAPI {
    // Bucket operations
    CreateBucketResult createBucket(CreateBucketRequest request);
    HeadBucketResult headBucket(HeadBucketRequest request);
    DeleteBucketResult deleteBucket(DeleteBucketRequest request);
    ListBucketsResult listBuckets(ListBucketsRequest request);
    void putBucketVersioning(PutBucketVersioningRequest request);
    GetBucketVersioningResult getBucketVersioning(GetBucketVersioningRequest request);
    void putBucketLifecycleConfiguration(PutBucketLifecycleRequest request);
    GetBucketLifecycleResult getBucketLifecycleConfiguration(GetBucketLifecycleRequest request);
    void putBucketReplication(PutBucketReplicationRequest request);
    GetBucketReplicationResult getBucketReplication(GetBucketReplicationRequest request);

    // Object operations
    PutObjectResult putObject(PutObjectRequest request);
    GetObjectResult getObject(GetObjectRequest request);
    HeadObjectResult headObject(HeadObjectRequest request);
    DeleteObjectResult deleteObject(DeleteObjectRequest request);
    DeleteObjectsResult deleteObjects(DeleteObjectsRequest request);
    CopyObjectResult copyObject(CopyObjectRequest request);
    ListObjectsV2Result listObjectsV2(ListObjectsV2Request request);
    ListObjectVersionsResult listObjectVersions(ListObjectVersionsRequest request);

    // Multipart operations
    CreateMultipartUploadResult createMultipartUpload(CreateMultipartUploadRequest request);
    UploadPartResult uploadPart(UploadPartRequest request);
    CompleteMultipartUploadResult completeMultipartUpload(CompleteMultipartUploadRequest request);
    AbortMultipartUploadResult abortMultipartUpload(AbortMultipartUploadRequest request);
    ListMultipartUploadsResult listMultipartUploads(ListMultipartUploadsRequest request);
    ListPartsResult listParts(ListPartsRequest request);
}

public interface StorageCommand {  // Command pattern
    OperationResult execute();
    String getOperationType();
    String getBucketName();
}
```

- Range GET via cabeçalho Range → HTTP 206 Partial Content
- DeleteObjects (batch): processa individualmente, retorna resultado por objeto
- CopyObject: copia metadados e payload sem transferir pelo cliente

### 17. Serializers/Parsers (Requisitos 1-7, 10-12)

Cada domain object possui um par Serializer/Parser para JSON round-trip.

```java
// Padrão repetido para cada domain object
public class BucketDirectoryEntrySerializer {
    String serialize(BucketDirectoryEntry entry);
}
public class BucketDirectoryEntryParser {
    BucketDirectoryEntry parse(String json);
}
```

Domain objects com serialização: `BucketDirectoryEntry`, `ObjectHead`, `ObjectVersion`, `MultipartUpload`, `MultipartPart`, `PartitionMap`, `StorageNodeStatus`, `ChangeLogEntry`, `LifecycleRule`, `ReplicationRule`, `ListObjectsV2Response`, `VersioningConfig`.

---

## Data Models

### Core Domain Objects — Control Plane

```mermaid
classDiagram
    class BucketDirectoryEntry {
        -String bucketName
        -String bucketId
        -String ownerTenantId
        -String homeRegion
        -VersioningState versioningState
        -String lifecycleCfgRef
        -String replicationCfgRef
        -BucketStatus status
        -long createdAt
    }

    class VersioningConfig {
        -String bucketId
        -VersioningState state
        -long updatedAt
    }

    class BucketStateMachine {
        -BucketState currentState
        +transitionTo(BucketState)
        +getStatus() BucketStatus
        +allowsOperations() boolean
    }

    class BucketState {
        <<interface>>
        +getStatus() BucketStatus
        +onCreateCompleted(BucketStateMachine)
        +onDeleteRequested(BucketStateMachine)
        +onDeleteCompleted(BucketStateMachine)
        +allowsOperations() boolean
    }

    class CreatingState {
        +getStatus() BucketStatus
        +onCreateCompleted(BucketStateMachine)
    }

    class ActiveState {
        +getStatus() BucketStatus
        +onDeleteRequested(BucketStateMachine)
        +allowsOperations() boolean
    }

    class DeletingState {
        +getStatus() BucketStatus
        +onDeleteCompleted(BucketStateMachine)
    }

    BucketDirectoryEntry --> BucketStateMachine
    BucketStateMachine --> BucketState
    BucketState <|.. CreatingState
    BucketState <|.. ActiveState
    BucketState <|.. DeletingState
```

### Core Domain Objects — Metadata Plane

```mermaid
classDiagram
    class ObjectHead {
        -String bucketId
        -String objectKey
        -String currentVersionId
        -boolean isDeletedCurrent
        -String etag
        -ChecksumAlgorithm checksumAlg
        -String checksumValue
        -long sizeBytes
        -StorageClass storageClass
        -long lastModifiedHlc
    }

    class ObjectVersion {
        -String bucketId
        -String objectKey
        -String versionId
        -ObjectVersionState state
        -String manifestId
        -boolean isDeleteMarker
        -Map~String,String~ metadataBlob
        -Map~String,String~ tagsBlob
        -String aclBlobOrRef
        -long createdHlc
        -String sourceRegion
        -ReplicationStatus replicationStatus
    }

    class MultipartUpload {
        -String uploadId
        -String bucketId
        -String objectKey
        -String tentativeVersionId
        -ChecksumAlgorithm checksumAlg
        -Map~String,String~ metadataBlob
        -long initiatedAt
        -MultipartUploadState state
    }

    class MultipartPart {
        -String uploadId
        -int partNumber
        -String tempManifestId
        -String etag
        -String checksum
        -long sizeBytes
    }

    class MetadataPartition {
        -String bucketId
        -String rangeStart
        -String rangeEnd
        -String shardId
        -long epoch
        -SplitState splitState
        -ReplicationGroup replicationGroup
    }

    class ReplicationGroup {
        -String groupId
        -String shardId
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

    class ContinuationToken {
        -String bucketId
        -String prefix
        -String lastKeySeen
        -long snapshotTs
    }

    class ListObjectsV2Response {
        -String bucketName
        -String prefix
        -String delimiter
        -int maxKeys
        -boolean isTruncated
        -String continuationToken
        -String nextContinuationToken
        -List~ObjectHead~ contents
        -List~String~ commonPrefixes
        -int keyCount
    }

    ObjectHead "1" --> "*" ObjectVersion : versions
    ObjectHead --> ContinuationToken : pagination
    MultipartUpload "1" --> "*" MultipartPart : parts
    MetadataPartition --> ReplicationGroup
    ReplicationGroup --> "*" Replica
    ListObjectsV2Response --> "*" ObjectHead : contents
```

### Async Plane Domain Objects

```mermaid
classDiagram
    class ChangeLogEntry {
        -String entryId
        -String bucketId
        -String objectKey
        -String versionId
        -OperationType operationType
        -String manifestRef
        -String sourceRegion
        -long timestampHlc
        -String shardId
        -long sequenceNumber
    }

    class LifecycleRule {
        -String ruleId
        -String bucketId
        -boolean enabled
        -String filterPrefix
        -Map~String,String~ filterTags
        -List~Transition~ transitions
        -int expirationDays
        -int noncurrentVersionExpirationDays
    }

    class Transition {
        -int days
        -StorageClass targetStorageClass
    }

    class ReplicationRule {
        -String ruleId
        -String sourceBucketId
        -String destinationBucketId
        -String destinationRegion
        -boolean enabled
        -String filterPrefix
        -boolean replicateDeleteMarkers
        -int maxRetries
    }

    class StorageNodeStatus {
        -String nodeId
        -String availabilityZone
        -NodeHealth health
        -long diskUsageBytes
        -long totalDiskBytes
        -long chunksStored
        -long lastHealthCheckAt
        -long uptimeMs
    }

    LifecycleRule --> "*" Transition
```

### Enumerations

```java
enum BucketStatus { CREATING, ACTIVE, DELETING }
enum VersioningState { DISABLED, ENABLED, SUSPENDED }
enum ObjectVersionState { PREPARED, COMMITTED, GC_ELIGIBLE }
enum StorageClass { STANDARD, INFREQUENT_ACCESS, GLACIER }
enum ChecksumAlgorithm { CRC32, CRC32C, SHA1, SHA256 }
enum OperationType { PUT, DELETE, DELETE_MARKER, COMPLETE_MULTIPART }
enum ReplicaRole { LEADER, FOLLOWER }
enum ReplicaStatus { HEALTHY, UNHEALTHY, BOOTSTRAPPING, DECOMMISSIONING }
enum MultipartUploadState { INITIATED, COMPLETED, ABORTED }
enum SplitState { NONE, SPLITTING, SPLIT_COMPLETE }
enum ReplicationStatus { PENDING, COMPLETED, FAILED, REPLICA }
enum NodeHealth { HEALTHY, UNHEALTHY, STARTING, STOPPING }
```

### Repository Interfaces

Seguindo o padrão do framework existente (interface + InMemory implementation):

```java
public interface BucketDirectoryRepository {
    Optional<BucketDirectoryEntry> findByName(String bucketName);
    List<BucketDirectoryEntry> findByOwner(String tenantId);
    void save(BucketDirectoryEntry entry);
    void delete(String bucketName);
    boolean existsByName(String bucketName);
}

public interface ObjectHeadRepository {
    Optional<ObjectHead> findByBucketAndKey(String bucketId, String objectKey);
    List<ObjectHead> rangeScan(String bucketId, String startKey, String endKey, int limit);
    List<ObjectHead> rangeScanWithPrefix(String bucketId, String prefix, String afterKey, int limit);
    void save(ObjectHead head);
    void delete(String bucketId, String objectKey);
    long countByBucket(String bucketId);
}

public interface ObjectVersionRepository {
    Optional<ObjectVersion> findByBucketKeyAndVersion(String bucketId, String objectKey, String versionId);
    List<ObjectVersion> findByBucketAndKey(String bucketId, String objectKey);
    List<ObjectVersion> findByState(String bucketId, ObjectVersionState state);
    void save(ObjectVersion version);
    void delete(String bucketId, String objectKey, String versionId);
}

public interface MultipartUploadRepository {
    Optional<MultipartUpload> findById(String uploadId);
    List<MultipartUpload> findByBucket(String bucketId);
    List<MultipartUpload> findByState(MultipartUploadState state);
    void save(MultipartUpload upload);
    void delete(String uploadId);
}

public interface MultipartPartRepository {
    Optional<MultipartPart> findByUploadAndPart(String uploadId, int partNumber);
    List<MultipartPart> findByUpload(String uploadId);
    void save(MultipartPart part);
    void deleteByUpload(String uploadId);
}

public interface MetadataPartitionRepository {
    Optional<MetadataPartition> findByShard(String shardId);
    List<MetadataPartition> findByBucket(String bucketId);
    void save(MetadataPartition partition);
    void delete(String shardId);
}

public interface ChangeLogRepository {
    void append(ChangeLogEntry entry);
    List<ChangeLogEntry> readAfter(String shardId, long afterSequenceNumber, int limit);
    void checkpoint(String consumerId, String shardId, long position);
    long getCheckpoint(String consumerId, String shardId);
    void expireBefore(String shardId, long beforeTimestamp);
}

public interface LifecycleRuleRepository {
    List<LifecycleRule> findByBucket(String bucketId);
    void save(LifecycleRule rule);
    void deleteByBucket(String bucketId);
}

public interface ReplicationRuleRepository {
    List<ReplicationRule> findBySourceBucket(String sourceBucketId);
    void save(ReplicationRule rule);
    void deleteBySourceBucket(String sourceBucketId);
}
```

### GoF Patterns Summary (Requisito 17)

| Padrão | Componente | Propósito |
|--------|-----------|-----------|
| **State** | BucketDirectory / BucketStateMachine | Comportamento por estado do ciclo de vida do bucket (CREATING, ACTIVE, DELETING) |
| **Builder** | ObjectVersionBuilder | Construção passo a passo de ObjectVersion (metadados, tags, checksum, manifest, storage class) |
| **Abstract Factory** | StorageNodeAdapterFactory | Criação de famílias de adaptadores (GrpcStorageNodeAdapter vs MockStorageNodeAdapter) |
| **Adapter/Facade** | StorageNodeAdapter | Tradução Metadata Plane Java → gRPC StorageNode C++ |
| **Command** | StorageAPI, ObjectOperationService | Cada operação de API encapsulada como objeto com logging e auditoria |
| **Observer** | MetadataService, LeaderElectionService, ChangeLog | Notificação de mudanças no PartitionMap, liderança e eventos assíncronos |
| **Chain of Responsibility** | RequestRouter via API Gateway | Pipeline de filtros (AuthN, AuthZ, RateLimit, Admission, Routing) |
| **Template Method** | AutoAdmin / PartitionSplitTemplate | Esqueleto do processo de split com sub-etapas customizáveis |
| **Strategy** | AutoAdmin (SplitStrategy), LifecycleEvaluator (LifecycleStrategy) | Algoritmos de split (Size, Throughput) e avaliação de lifecycle (Age, Size, Tags) |

### Integração com Serviços da Plataforma

| Serviço | Pacote | Uso no S3-Like |
|---------|--------|----------------|
| API Gateway | `com.mycloud.gateway` | Chain of Responsibility para filtros (AuthN, AuthZ, RateLimit, StorageAdmission) |
| IAM | `com.mycloud.core.identity`, `com.mycloud.security` | Autenticação JWT, autorização ABAC via PEP/PDP |
| Service Discovery | `com.mycloud.discovery` | Registro/descoberta de StorageNodes e MetadataShards |
| Load Balancer | `com.mycloud.balancer` | Roteamento de requisições para StorageNodes |
| Distributed Locks | `com.mycloud.lock` | Leases de liderança de MetadataShard (padrão: 10s) |
| Observability | `com.mycloud.observability` | Métricas Four Golden Signals, métricas por bucket e partição |
| VPC | `com.mycloud.vpc` | Isolamento de rede dos containers de StorageNodes |
| Compute | `com.mycloud.compute` | Orquestração de containers de StorageNodes C++ via `finch` |

---
