# Plano de Implementação: S3-Like Object Storage

## Visão Geral

Implementação incremental do módulo `com.mycloud.storage` — um sistema de armazenamento de objetos distribuído com semântica S3 moderna. A ordem de construção é: domain models e enums → exceções → repositories (interface + InMemory) → serializers/parsers com property tests incrementais → StorageNodeAdapter e StorageNodeManager → MetadataService e PartitionMap → LeaderElectionService → BucketDirectory com State Pattern → VersioningService → ObjectOperationService com Command Pattern → MultipartService → RequestRouter → ChangeLog e consumidores assíncronos (LifecycleEvaluator, ReplicationWorker, GarbageCollector, Scrubber) → AutoAdmin → StorageAPI e integração com API Gateway → wiring final. Cada etapa constrói sobre a anterior, garantindo integração incremental sem código órfão.

Containers de storage nodes utilizam `finch` como runtime. Testes utilizam jqwik para property-based testing.

## Tasks

- [ ] 1. Criar domain models, enums e estruturas de dados core
  - [ ] 1.1 Criar enums em `com.mycloud.storage.model.enums`
    - Criar `BucketStatus` (CREATING, ACTIVE, DELETING)
    - Criar `VersioningState` (DISABLED, ENABLED, SUSPENDED)
    - Criar `ObjectVersionState` (PREPARED, COMMITTED, GC_ELIGIBLE)
    - Criar `StorageClass` (STANDARD, INFREQUENT_ACCESS, GLACIER)
    - Criar `ChecksumAlgorithm` (CRC32, CRC32C, SHA1, SHA256)
    - Criar `OperationType` (PUT, DELETE, DELETE_MARKER, COMPLETE_MULTIPART)
    - Criar `ReplicaRole` (LEADER, FOLLOWER)
    - Criar `ReplicaStatus` (HEALTHY, UNHEALTHY, BOOTSTRAPPING, DECOMMISSIONING)
    - Criar `MultipartUploadState` (INITIATED, COMPLETED, ABORTED)
    - Criar `SplitState` (NONE, SPLITTING, SPLIT_COMPLETE)
    - Criar `ReplicationStatus` (PENDING, COMPLETED, FAILED, REPLICA)
    - Criar `NodeHealth` (HEALTHY, UNHEALTHY, STARTING, STOPPING)
    - _Requisitos: 1.9, 2.12, 4.1, 5.1, 7.3, 7.10, 10.1, 12.4, 13.1, 14.1, 15.7_

  - [ ] 1.2 Criar domain objects do Control Plane em `com.mycloud.storage.model`
    - Criar `BucketDirectoryEntry` (bucketName, bucketId, ownerTenantId, homeRegion, versioningState, lifecycleCfgRef, replicationCfgRef, status, createdAt)
    - Criar `VersioningConfig` (bucketId, state, updatedAt)
    - _Requisitos: 1.1, 1.2, 1.5, 4.1, 4.10_

  - [ ] 1.3 Criar domain objects do Metadata Plane em `com.mycloud.storage.model`
    - Criar `ObjectHead` (bucketId, objectKey, currentVersionId, isDeletedCurrent, etag, checksumAlg, checksumValue, sizeBytes, storageClass, lastModifiedHlc)
    - Criar `ObjectVersion` (bucketId, objectKey, versionId, state, manifestId, isDeleteMarker, metadataBlob, tagsBlob, aclBlobOrRef, createdHlc, sourceRegion, replicationStatus)
    - Criar `ContinuationToken` (bucketId, prefix, lastKeySeen, snapshotTs)
    - Criar `ListObjectsV2Response` (bucketName, prefix, delimiter, maxKeys, isTruncated, continuationToken, nextContinuationToken, contents, commonPrefixes, keyCount)
    - _Requisitos: 2.1, 2.2, 2.3, 2.13, 2.15, 3.1, 3.5, 3.7, 4.3, 4.6_

  - [ ] 1.4 Criar domain objects de partição e replicação em `com.mycloud.storage.model`
    - Criar `MetadataPartition` (bucketId, rangeStart, rangeEnd, shardId, epoch, splitState, replicationGroup)
    - Criar `ReplicationGroup` (groupId, shardId, replicas, leaderId, mapVersion)
    - Criar `Replica` (replicaId, storageNodeId, availabilityZone, role, status, lastCommittedLSN)
    - _Requisitos: 6.1, 6.2, 6.5, 6.6, 6.7_

  - [ ] 1.5 Criar domain objects de multipart upload em `com.mycloud.storage.model`
    - Criar `MultipartUpload` (uploadId, bucketId, objectKey, tentativeVersionId, checksumAlg, metadataBlob, initiatedAt, state)
    - Criar `MultipartPart` (uploadId, partNumber, tempManifestId, etag, checksum, sizeBytes)
    - _Requisitos: 5.1, 5.2, 5.3, 5.9_

  - [ ] 1.6 Criar domain objects do Async Plane em `com.mycloud.storage.model`
    - Criar `ChangeLogEntry` (entryId, bucketId, objectKey, versionId, operationType, manifestRef, sourceRegion, timestampHlc, shardId, sequenceNumber)
    - Criar `LifecycleRule` (ruleId, bucketId, enabled, filterPrefix, filterTags, transitions, expirationDays, noncurrentVersionExpirationDays) com inner class `Transition` (days, targetStorageClass)
    - Criar `ReplicationRule` (ruleId, sourceBucketId, destinationBucketId, destinationRegion, enabled, filterPrefix, replicateDeleteMarkers, maxRetries)
    - _Requisitos: 10.1, 10.2, 11.1, 12.1, 12.2_

  - [ ] 1.7 Criar domain objects do Data Plane em `com.mycloud.storage.model`
    - Criar `StorageNodeStatus` (nodeId, availabilityZone, health, diskUsageBytes, totalDiskBytes, chunksStored, lastHealthCheckAt, uptimeMs)
    - Criar `Manifest` e `ManifestBuilder` (Builder pattern GoF) em `com.mycloud.storage.dataplane.manifest`
    - _Requisitos: 7.1, 7.2, 7.13, 17.6_

  - [ ] 1.8 Criar request/response DTOs em `com.mycloud.storage.api`
    - Criar `CreateBucketRequest`, `CreateBucketResult`, `HeadBucketRequest`, `HeadBucketResult`
    - Criar `DeleteBucketRequest`, `DeleteBucketResult`, `ListBucketsRequest`, `ListBucketsResult`
    - Criar `PutBucketVersioningRequest`, `GetBucketVersioningRequest`, `GetBucketVersioningResult`
    - Criar `PutBucketLifecycleRequest`, `GetBucketLifecycleRequest`, `GetBucketLifecycleResult`
    - Criar `PutBucketReplicationRequest`, `GetBucketReplicationRequest`, `GetBucketReplicationResult`
    - Criar `PutObjectRequest`, `PutObjectResult`, `GetObjectRequest`, `GetObjectResult`
    - Criar `HeadObjectRequest`, `HeadObjectResult`, `DeleteObjectRequest`, `DeleteObjectResult`
    - Criar `DeleteObjectsRequest`, `DeleteObjectsResult`, `CopyObjectRequest`, `CopyObjectResult`
    - Criar `ListObjectsV2Command` DTO, `ListObjectVersionsRequest`, `ListObjectVersionsResult`
    - Criar `CreateMultipartUploadRequest`, `CreateMultipartUploadResult`
    - Criar `UploadPartRequest`, `UploadPartResult`
    - Criar `CompleteMultipartUploadRequest`, `CompleteMultipartUploadResult`
    - Criar `AbortMultipartUploadRequest`, `ListMultipartUploadsRequest`, `ListMultipartUploadsResult`
    - Criar `ListPartsRequest`, `ListPartsResult`
    - _Requisitos: 16.1, 16.2, 16.3_

  - [ ] 1.9 Criar hierarquia de exceções em `com.mycloud.storage.exception`
    - Criar `StorageException` (base)
    - Criar `BucketAlreadyExistsException`, `BucketNotEmptyException`, `NoSuchBucketException`
    - Criar `NoSuchKeyException`, `PreconditionFailedException`, `BadDigestException`
    - Criar `InvalidPartException`, `InvalidPartOrderException`
    - Criar `PayloadTooLargeException` (>5GB para upload simples)
    - Criar `SlowDownException` (rate limit excedido, HTTP 503)
    - Criar `InternalServiceErrorException`
    - _Requisitos: 1.3, 1.7, 2.8, 2.9, 2.11, 5.6, 8.10, 15.2_

- [ ] 2. Checkpoint - Verificar compilação dos domain models
  - Garantir que todos os domain models, enums, DTOs e exceções compilam sem erros. Perguntar ao usuário se há dúvidas.

- [ ] 3. Criar repositories (interface + InMemory)
  - [ ] 3.1 Criar repository interfaces em `com.mycloud.storage.repository`
    - Criar `BucketDirectoryRepository` (findByName, findByOwner, save, delete, existsByName)
    - Criar `ObjectHeadRepository` (findByBucketAndKey, rangeScan, rangeScanWithPrefix, save, delete, countByBucket)
    - Criar `ObjectVersionRepository` (findByBucketKeyAndVersion, findByBucketAndKey, findByState, save, delete)
    - Criar `MultipartUploadRepository` (findById, findByBucket, findByState, save, delete)
    - Criar `MultipartPartRepository` (findByUploadAndPart, findByUpload, save, deleteByUpload)
    - Criar `MetadataPartitionRepository` (findByShard, findByBucket, save, delete)
    - Criar `ChangeLogRepository` (append, readAfter, checkpoint, getCheckpoint, expireBefore)
    - Criar `LifecycleRuleRepository` (findByBucket, save, deleteByBucket)
    - Criar `ReplicationRuleRepository` (findBySourceBucket, save, deleteBySourceBucket)
    - _Requisitos: 1.1, 2.1, 3.1, 5.1, 6.1, 10.1, 11.1, 12.1_

  - [ ] 3.2 Criar implementações InMemory dos repositories em `com.mycloud.storage.repository.inmemory`
    - Criar `InMemoryBucketDirectoryRepository`
    - Criar `InMemoryObjectHeadRepository` com suporte a rangeScan via TreeMap
    - Criar `InMemoryObjectVersionRepository`
    - Criar `InMemoryMultipartUploadRepository`
    - Criar `InMemoryMultipartPartRepository`
    - Criar `InMemoryMetadataPartitionRepository`
    - Criar `InMemoryChangeLogRepository` com expiração por timestamp (7 dias)
    - Criar `InMemoryLifecycleRuleRepository`
    - Criar `InMemoryReplicationRuleRepository`
    - _Requisitos: 1.1, 2.1, 3.1, 5.1, 6.1, 10.3, 11.1, 12.1_

- [ ] 4. Criar serializers/parsers com property tests incrementais — Control Plane
  - [ ] 4.1 Criar `BucketDirectoryEntrySerializer` e `BucketDirectoryEntryParser` em `com.mycloud.storage.serialization`
    - Serializar `BucketDirectoryEntry` para JSON válido e parsear JSON de volta
    - _Requisitos: 1.10, 1.11_

  - [ ]* 4.2 Escrever teste de propriedade para round-trip BucketDirectoryEntry
    - **Property 1: Round-trip de serialização BucketDirectoryEntry**
    - Gerar BucketDirectoryEntry arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 1.10, 1.11, 1.12**

  - [ ] 4.3 Criar `VersioningConfigSerializer` e `VersioningConfigParser` em `com.mycloud.storage.serialization`
    - Serializar `VersioningConfig` para JSON válido e parsear JSON de volta
    - _Requisitos: 4.10, 4.11_

  - [ ]* 4.4 Escrever teste de propriedade para round-trip VersioningConfig
    - **Property 2: Round-trip de serialização VersioningConfig**
    - Gerar VersioningConfig arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 4.10, 4.11, 4.12**

- [ ] 5. Criar serializers/parsers com property tests incrementais — Metadata Plane
  - [ ] 5.1 Criar `ObjectHeadSerializer` e `ObjectHeadParser` em `com.mycloud.storage.serialization`
    - Serializar `ObjectHead` para JSON válido e parsear JSON de volta
    - _Requisitos: 2.13, 2.14_

  - [ ]* 5.2 Escrever teste de propriedade para round-trip ObjectHead
    - **Property 3: Round-trip de serialização ObjectHead**
    - Gerar ObjectHead arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 2.13, 2.14, 2.15**

  - [ ] 5.3 Criar `ObjectVersionSerializer` e `ObjectVersionParser` em `com.mycloud.storage.serialization`
    - Serializar `ObjectVersion` para JSON válido e parsear JSON de volta
    - _Requisitos: 2.16, 2.17_

  - [ ]* 5.4 Escrever teste de propriedade para round-trip ObjectVersion
    - **Property 4: Round-trip de serialização ObjectVersion**
    - Gerar ObjectVersion arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 2.16, 2.17, 2.18**

  - [ ] 5.5 Criar `ListObjectsV2ResponseSerializer` e `ListObjectsV2ResponseParser` em `com.mycloud.storage.serialization`
    - Serializar `ListObjectsV2Response` para JSON válido e parsear JSON de volta
    - _Requisitos: 3.11, 3.12_

  - [ ]* 5.6 Escrever teste de propriedade para round-trip ListObjectsV2Response
    - **Property 5: Round-trip de serialização ListObjectsV2Response**
    - Gerar ListObjectsV2Response arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 3.11, 3.12, 3.13**

  - [ ] 5.7 Criar `PartitionMapSerializer` e `PartitionMapParser` em `com.mycloud.storage.serialization`
    - Serializar `PartitionMap` (lista de MetadataPartition) para JSON válido e parsear JSON de volta
    - _Requisitos: 6.10, 6.11_

  - [ ]* 5.8 Escrever teste de propriedade para round-trip PartitionMap
    - **Property 6: Round-trip de serialização PartitionMap**
    - Gerar PartitionMap arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 6.10, 6.11, 6.12**

- [ ] 6. Criar serializers/parsers com property tests incrementais — Multipart e Data Plane
  - [ ] 6.1 Criar `MultipartUploadSerializer` e `MultipartUploadParser` em `com.mycloud.storage.serialization`
    - Serializar `MultipartUpload` para JSON válido e parsear JSON de volta
    - _Requisitos: 5.11, 5.12_

  - [ ]* 6.2 Escrever teste de propriedade para round-trip MultipartUpload
    - **Property 7: Round-trip de serialização MultipartUpload**
    - Gerar MultipartUpload arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 5.11, 5.12, 5.13**

  - [ ] 6.3 Criar `MultipartPartSerializer` e `MultipartPartParser` em `com.mycloud.storage.serialization`
    - Serializar `MultipartPart` para JSON válido e parsear JSON de volta
    - _Requisitos: 5.14, 5.15_

  - [ ]* 6.4 Escrever teste de propriedade para round-trip MultipartPart
    - **Property 8: Round-trip de serialização MultipartPart**
    - Gerar MultipartPart arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 5.14, 5.15, 5.16**

  - [ ] 6.5 Criar `StorageNodeStatusSerializer` e `StorageNodeStatusParser` em `com.mycloud.storage.serialization`
    - Serializar `StorageNodeStatus` para JSON válido e parsear JSON de volta
    - _Requisitos: 7.13, 7.14_

  - [ ]* 6.6 Escrever teste de propriedade para round-trip StorageNodeStatus
    - **Property 9: Round-trip de serialização StorageNodeStatus**
    - Gerar StorageNodeStatus arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 7.13, 7.14, 7.15**

- [ ] 7. Criar serializers/parsers com property tests incrementais — Async Plane
  - [ ] 7.1 Criar `ChangeLogEntrySerializer` e `ChangeLogEntryParser` em `com.mycloud.storage.serialization`
    - Serializar `ChangeLogEntry` para JSON válido e parsear JSON de volta
    - _Requisitos: 10.8, 10.9_

  - [ ]* 7.2 Escrever teste de propriedade para round-trip ChangeLogEntry
    - **Property 10: Round-trip de serialização ChangeLogEntry**
    - Gerar ChangeLogEntry arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 10.8, 10.9, 10.10**

  - [ ] 7.3 Criar `LifecycleRuleSerializer` e `LifecycleRuleParser` em `com.mycloud.storage.serialization`
    - Serializar `LifecycleRule` (incluindo lista de Transitions) para JSON válido e parsear JSON de volta
    - _Requisitos: 11.9, 11.10_

  - [ ]* 7.4 Escrever teste de propriedade para round-trip LifecycleRule
    - **Property 11: Round-trip de serialização LifecycleRule**
    - Gerar LifecycleRule arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 11.9, 11.10, 11.11**

  - [ ] 7.5 Criar `ReplicationRuleSerializer` e `ReplicationRuleParser` em `com.mycloud.storage.serialization`
    - Serializar `ReplicationRule` para JSON válido e parsear JSON de volta
    - _Requisitos: 12.10, 12.11_

  - [ ]* 7.6 Escrever teste de propriedade para round-trip ReplicationRule
    - **Property 12: Round-trip de serialização ReplicationRule**
    - Gerar ReplicationRule arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 12.10, 12.11, 12.12**

- [ ] 8. Checkpoint - Verificar repositories e serializers/parsers
  - Garantir que todos os repositories, serializers/parsers e property tests compilam e passam. Perguntar ao usuário se há dúvidas.

- [ ] 9. Implementar StorageNodeAdapter e StorageNodeManager
  - [ ] 9.1 Criar `StorageNodeAdapter` interface em `com.mycloud.storage.dataplane`
    - Definir operações: writePayload, readPayload, readPayloadRange, deletePayload, getPayloadStatus, verifyIntegrity
    - _Requisitos: 7.9_

  - [ ] 9.2 Criar `StorageNodeAdapterFactory` (Abstract Factory) em `com.mycloud.storage.dataplane`
    - Criar interface `StorageNodeAdapterFactory` com método `create(StorageNodeConfig)`
    - Criar `GrpcStorageNodeAdapterFactory` para produção
    - Criar `MockStorageNodeAdapterFactory` para testes
    - _Requisitos: 7.10, 17.1_

  - [ ] 9.3 Criar `MockStorageNodeAdapter` em `com.mycloud.storage.dataplane`
    - Implementar storage in-memory de chunks imutáveis com content-addressing (hash de conteúdo)
    - Simular erasure coding (Reed-Solomon 6+3) com fragmentos distribuídos entre 3 AZs
    - Implementar checksums CRC32C em cada operação de escrita e leitura
    - Suportar Range reads: dado offset e length, retornar apenas os bytes solicitados
    - Suportar falhas configuráveis (timeout, corrupção, disk full) para testes
    - _Requisitos: 7.2, 7.3, 7.4, 7.5, 7.6, 7.11_

  - [ ] 9.4 Criar `GrpcStorageNodeAdapter` (stub) em `com.mycloud.storage.dataplane`
    - Implementar adapter que traduz operações Java em chamadas gRPC ao StorageNode C++
    - Usar padrão Adapter/Facade para isolar domínio Java dos detalhes de transporte
    - Usar mTLS para comunicação segura
    - _Requisitos: 7.9, 7.12, 17.9, NF-5.3_

  - [ ] 9.5 Criar `StorageNodeManager` em `com.mycloud.storage.dataplane`
    - Implementar `launchStorageNode` via `com.mycloud.compute` (RunInstances) com isolamento VPC usando `finch` como container runtime
    - Implementar `terminateStorageNode` para desligar containers
    - Implementar health checks periódicos com detecção de falha e substituição automática
    - Registrar/desregistrar storage nodes no Service Discovery (`com.mycloud.discovery`)
    - _Requisitos: 7.1, 7.7, 7.8_

  - [ ] 9.6 Escrever testes unitários para MockStorageNodeAdapter
    - Testar writePayload/readPayload com chunks imutáveis e checksums
    - Testar readPayloadRange com offset e length
    - Testar verifyIntegrity com checksum válido e corrompido
    - Testar falhas configuráveis
    - _Requisitos: 7.2, 7.4, 7.5, 7.6, 7.11_

- [ ] 10. Implementar MetadataService e PartitionMap
  - [ ] 10.1 Criar `MetadataService` em `com.mycloud.storage.metadata`
    - Implementar PartitionMap como `TreeMap<PartitionMapKey, MetadataPartition>` indexado por (bucket_id, range_start)
    - Implementar `lookupPartition` via `floorEntry(key)` para resolução O(log N)
    - Implementar `resolvePartitionsForPrefix` para listagem multi-shard
    - Implementar `updatePartitionMap` com atualização atômica e incremento de epoch
    - Implementar `initializePartitions` para criação de partições iniciais de um bucket
    - Implementar padrão Observer: `registerObserver`, `notifyObservers` para invalidação proativa de caches dos RequestRouters
    - Integrar com Service Discovery (`com.mycloud.discovery`) para registro de metadata shards
    - Retornar `NoSuchBucketException` para buckets inexistentes
    - _Requisitos: 6.1, 6.2, 6.3, 6.4, 6.8, 6.9, 17.10_

  - [ ] 10.2 Escrever testes unitários para MetadataService
    - Testar lookup por (bucket_id, objectKey) com floorEntry
    - Testar resolvePartitionsForPrefix retorna shards corretos
    - Testar atualização atômica com incremento de epoch
    - Testar notificação de observers em mudanças de PartitionMap
    - Testar NoSuchBucketException para bucket inexistente
    - _Requisitos: 6.1, 6.3, 6.4, 6.9_

- [ ] 11. Implementar LeaderElectionService
  - [ ] 11.1 Criar `LeaderElectionService` em `com.mycloud.storage.election`
    - Implementar eleição de líder por ReplicationGroup via lease renovável usando `com.mycloud.lock` (LockManager.acquire) com duração configurável (padrão: 10s)
    - Priorizar réplicas com WAL mais atualizado como candidatas a líder
    - Implementar `renewLease` para renovação de liderança
    - Implementar padrão Observer: `registerObserver`, `notifyObservers` para notificar MetadataService e RequestRouters sobre mudanças de liderança
    - Criar interface `LeaderChangeObserver` com `onLeaderChanged(LeaderChangeEvent)`
    - _Requisitos: 6.5, 6.6, 6.7, 17.10_

  - [ ] 11.2 Escrever testes unitários para LeaderElectionService
    - Testar eleição com priorização por WAL mais atualizado
    - Testar renovação de lease
    - Testar expiração de lease e nova eleição
    - Testar notificação de observers
    - _Requisitos: 6.5, 6.6, 6.7_

- [ ] 12. Implementar BucketDirectory com State Pattern
  - [ ] 12.1 Criar state handlers em `com.mycloud.storage.controlplane.state`
    - Criar interface `BucketState` com métodos: getStatus, onCreateCompleted, onDeleteRequested, onDeleteCompleted, allowsOperations
    - Criar `CreatingState`: permite transição para ACTIVE via onCreateCompleted
    - Criar `ActiveState`: permite operações normais, permite transição para DELETING via onDeleteRequested
    - Criar `DeletingState`: permite transição para remoção via onDeleteCompleted
    - Criar `BucketStateMachine` que gerencia transições entre estados
    - _Requisitos: 1.9, 17.3_

  - [ ] 12.2 Criar `BucketDirectory` em `com.mycloud.storage.controlplane`
    - Implementar `createBucket`: validar BucketName (3-63 chars, `[a-z0-9.-]`, não começa/termina com hífen ou ponto, não formato IP), verificar unicidade global, registrar com status=CREATING, inicializar MetadataPartitions via MetadataService, transicionar para ACTIVE
    - Rejeitar com `BucketAlreadyExistsException` se nome duplicado
    - Implementar `headBucket`: retornar status, região, owner e configuração sem listar objetos
    - Implementar `deleteBucket`: verificar bucket vazio (zero objetos e zero multipart uploads), transicionar para DELETING, liberar MetadataPartitions, remover registro
    - Rejeitar com `BucketNotEmptyException` se bucket contém objetos ou multipart uploads
    - Implementar `listBuckets`: retornar buckets por tenant
    - Implementar `putBucketVersioning`: atualizar versioningState (Enabled ou Suspended; uma vez Enabled, não pode voltar a Disabled)
    - Implementar `getBucketVersioning`: retornar VersioningConfig
    - Implementar `putBucketLifecycleConfiguration` e `getBucketLifecycleConfiguration`
    - Implementar `putBucketReplication` (exigir versionamento Enabled em origem e destino) e `getBucketReplication`
    - Integrar com API Gateway via cadeia de filtros (Chain of Responsibility) para AuthN/AuthZ/RateLimit
    - _Requisitos: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.8, 4.1, 4.2, 11.1, 12.1_

  - [ ] 12.3 Escrever testes unitários para BucketDirectory
    - Testar criação com validação de nome e unicidade global
    - Testar transições de estado (CREATING → ACTIVE, ACTIVE → DELETING)
    - Testar rejeição de DeleteBucket em bucket não vazio
    - Testar HeadBucket retorna informações corretas
    - Testar PutBucketVersioning (Enabled, Suspended, rejeição de Disabled após Enabled)
    - Testar PutBucketReplication exige versionamento Enabled
    - _Requisitos: 1.1, 1.2, 1.3, 1.5, 1.6, 1.7, 4.1, 4.2, 12.1_

- [ ] 13. Checkpoint - Verificar componentes de infraestrutura
  - Garantir que StorageNodeAdapter, MetadataService, LeaderElectionService e BucketDirectory compilam e testes passam. Perguntar ao usuário se há dúvidas.

- [ ] 14. Implementar VersioningService
  - [ ] 14.1 Criar `VersioningService` em `com.mycloud.storage.metadata`
    - Implementar `createNewVersion`: criar ObjectVersion com version_id único, atualizar ObjectHead.current_version_id; se versionamento Suspended, gerar version_id=null
    - Implementar `insertDeleteMarker`: criar DeleteMarker como nova versão corrente, marcar ObjectHead.is_deleted_current=true
    - Implementar `getSpecificVersion`: retornar versão específica por versionId, independente de ser current ou noncurrent
    - Implementar `listVersions`: retornar todas as versões (incluindo delete markers) ordenadas por ObjectKey e version_id
    - Garantir que cada versão é o objeto inteiro (não delta) e version_ids são únicos e imutáveis
    - Tratar writes concorrentes para mesma ObjectKey como versões independentes preservadas
    - _Requisitos: 4.1, 4.2, 4.3, 4.4, 4.5, 4.6, 4.7, 4.8, 4.9_

  - [ ] 14.2 Escrever testes unitários para VersioningService
    - Testar criação de nova versão com versionamento Enabled
    - Testar criação com versionamento Suspended (version_id=null)
    - Testar inserção de DeleteMarker
    - Testar getSpecificVersion para versão current e noncurrent
    - Testar listVersions com ordenação correta
    - Testar que GetObject sem versionId para objeto com DeleteMarker retorna NoSuchKey
    - _Requisitos: 4.3, 4.4, 4.5, 4.6, 4.9_

- [ ] 15. Implementar ObjectOperationService com Command Pattern
  - [ ] 15.1 Criar `StorageCommand` interface e implementações em `com.mycloud.storage.api.command`
    - Criar interface `StorageCommand` com métodos `execute()`, `getOperationType()`, `getBucketName()`
    - Criar `PutObjectCommand`, `GetObjectCommand`, `HeadObjectCommand`, `DeleteObjectCommand`
    - Criar `DeleteObjectsCommand`, `CopyObjectCommand`
    - Criar `ListObjectsV2Command`, `ListObjectVersionsCommand`
    - _Requisitos: 2.12, 16.4, 16.5, 17.5_

  - [ ] 15.2 Criar `ObjectOperationService` em `com.mycloud.storage.metadata`
    - Implementar `putObject`: (a) resolver MetadataShard por (bucket_id, key), (b) alocar version_id e criar ObjectVersion(PREPARED), (c) delegar escrita ao DataPlane via StorageNodeAdapter, (d) após ack de durabilidade, CAS de ObjectHead.current_version_id e marcar COMMITTED, (e) publicar ChangeLogEntry
    - Implementar `getObject`: ler ObjectHead linearizável, resolver manifest_id, delegar leitura ao DataPlane; retornar NoSuchKey se is_deleted_current=true
    - Implementar `headObject`: retornar metadados (ETag, size_bytes, content_type, last_modified, storage_class, checksum, metadados de usuário) sem payload
    - Implementar `deleteObject`: versioning-aware (sem versionamento → GC_ELIGIBLE; com versionamento sem versionId → DeleteMarker; com versionId → GC_ELIGIBLE da versão específica)
    - Implementar `deleteObjects` (batch): processar cada deleção individualmente, retornar resultado por objeto
    - Implementar `copyObject`: copiar metadados e payload sem transferir pelo cliente
    - Implementar conditional writes: If-None-Match, If-Match verificados atomicamente no shard; rejeitar com PreconditionFailedException se condição não satisfeita
    - Validar payload ≤ 5GB para upload simples; rejeitar com PayloadTooLargeException
    - Validar checksums (Content-MD5, CRC32, SHA-256) contra payload; rejeitar com BadDigestException se incompatível
    - _Requisitos: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.8, 2.9, 2.10, 2.11, 15.1, 15.2, 15.6, 16.4, 16.5, 16.9_

  - [ ] 15.3 Escrever testes unitários para ObjectOperationService
    - Testar PutObject com commit em duas fases (PREPARED → COMMITTED)
    - Testar GetObject com objeto existente e inexistente (NoSuchKey)
    - Testar GetObject com delete marker retorna NoSuchKey
    - Testar HeadObject retorna metadados sem payload
    - Testar DeleteObject sem versionamento (GC_ELIGIBLE)
    - Testar DeleteObject com versionamento (DeleteMarker)
    - Testar DeleteObject com versionId explícito
    - Testar DeleteObjects batch com sucesso parcial
    - Testar CopyObject
    - Testar conditional writes (If-None-Match, If-Match) sucesso e falha
    - Testar rejeição de payload > 5GB
    - Testar validação de checksum (BadDigestException)
    - _Requisitos: 2.1, 2.4, 2.5, 2.6, 2.8, 2.9, 2.10, 2.11, 15.1, 15.2_

- [ ] 16. Implementar MultipartService
  - [ ] 16.1 Criar `MultipartService` em `com.mycloud.storage.metadata`
    - Implementar `createMultipartUpload`: gerar UploadId único, registrar MultipartUpload(INITIATED), alocar tentative_version_id
    - Implementar `uploadPart`: armazenar chunk temporário via StorageNodeAdapter, retornar ETag; sobrescrever parte existente com mesmo PartNumber
    - Implementar `completeMultipartUpload`: validar (PartNumber, ETag), concatenar partes em ordem crescente, montar Manifest final, criar ObjectVersion(COMMITTED), atualizar ObjectHead, publicar ChangeLogEntry
    - Rejeitar com `InvalidPartException` ou `InvalidPartOrderException` se validação falha
    - Implementar `abortMultipartUpload`: marcar ABORTED, enfileirar remoção de chunks no GC
    - Implementar `listMultipartUploads`: retornar uploads em andamento no bucket
    - Implementar `listParts`: retornar partes armazenadas para upload, ordenadas por PartNumber
    - Validar PartNumbers de 1 a 10.000; cada parte (exceto última) ≥ 5MB
    - Garantir que payload de multipart não fica visível até CompleteMultipartUpload
    - _Requisitos: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.8, 5.9, 5.10_

  - [ ] 16.2 Escrever testes unitários para MultipartService
    - Testar CreateMultipartUpload gera UploadId e registra INITIATED
    - Testar UploadPart armazena chunk e retorna ETag
    - Testar UploadPart sobrescreve parte existente com mesmo PartNumber
    - Testar CompleteMultipartUpload com validação e commit
    - Testar rejeição por InvalidPart e InvalidPartOrder
    - Testar AbortMultipartUpload marca ABORTED
    - Testar ListMultipartUploads e ListParts
    - Testar invisibilidade do payload antes de Complete
    - _Requisitos: 5.1, 5.2, 5.4, 5.5, 5.6, 5.7, 5.10_

- [ ] 17. Implementar ListObjectsV2 (Listagem Lexicográfica)
  - [ ] 17.1 Implementar lógica de listagem no `ObjectOperationService`
    - Implementar `listObjectsV2`: retornar ObjectKeys em ordem lexicográfica crescente, varrendo ObjectHead (versão corrente, não deletada)
    - Suportar prefix: retornar apenas objetos cujo ObjectKey começa com prefix
    - Suportar delimiter (tipicamente "/"): agrupar ObjectKeys em CommonPrefixes simulando pseudo-diretórios
    - Respeitar MaxKeys (padrão: 1000, máximo: 1000)
    - Retornar IsTruncated=true e ContinuationToken quando resultados excedem MaxKeys
    - Retomar listagem a partir de ContinuationToken com consistência de snapshot
    - Garantir consistência forte: objetos committed antes do início da listagem aparecem nos resultados
    - Suportar listagem eficiente via range scan nas MetadataPartitions
    - Retornar NoSuchBucketException se bucket não existe
    - _Requisitos: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 3.9, 3.10_

  - [ ] 17.2 Escrever testes unitários para ListObjectsV2
    - Testar listagem em ordem lexicográfica
    - Testar filtragem por prefix
    - Testar agrupamento por delimiter em CommonPrefixes
    - Testar paginação com MaxKeys e ContinuationToken
    - Testar consistência forte (objeto committed aparece na listagem)
    - Testar NoSuchBucketException
    - _Requisitos: 3.1, 3.2, 3.3, 3.4, 3.5, 3.10_

- [ ] 18. Checkpoint - Verificar operações de objeto e multipart
  - Garantir que VersioningService, ObjectOperationService, MultipartService e ListObjectsV2 compilam e testes passam. Perguntar ao usuário se há dúvidas.

- [ ] 19. Implementar RequestRouter com cache de PartitionMap
  - [ ] 19.1 Criar `StorageAdmissionFilter` em `com.mycloud.storage.api.filter`
    - Implementar `GatewayFilter` com order=35 (entre RateLimit(30) e Routing(40))
    - Aplicar rate limiting por prefixo particionado: 3.500 PUT/COPY/POST/DELETE e 5.500 GET/HEAD por segundo
    - Rejeitar com `SlowDownException` (HTTP 503) se rate limit excedido
    - _Requisitos: 8.9, 8.10, 16.7_

  - [ ] 19.2 Criar `RequestRouter` em `com.mycloud.storage.routing`
    - Implementar `route(StorageCommand)`: resolver bucket no BucketDirectory, extrair ObjectKey, consultar PartitionMap cacheado para resolver MetadataShard e líder
    - Implementar `routeList(ListObjectsV2Command)`: identificar MetadataShards que cobrem o prefix, coordenar listagem entre shards mantendo ordem lexicográfica global
    - Manter cache local do PartitionMap com refresh assíncrono periódico
    - Implementar invalidação proativa via Observer do MetadataService
    - Rotear writes e reads exclusivamente para líder (consistência forte)
    - Invalidar cache e reconsultar MetadataService se líder indisponível ou lease expirado
    - Aplicar autenticação e autorização via IAM (PEP/PDP) antes de rotear
    - Integrar com API Gateway via cadeia de filtros (Chain of Responsibility)
    - _Requisitos: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7, 8.8_

  - [ ] 19.3 Escrever testes unitários para RequestRouter
    - Testar roteamento de write para líder correto
    - Testar roteamento de read para líder (consistência forte)
    - Testar routeList com múltiplos shards e merge lexicográfico
    - Testar invalidação de cache e reconsulta ao MetadataService
    - Testar rejeição por rate limiting (SlowDownException)
    - _Requisitos: 8.1, 8.4, 8.5, 8.8, 8.9, 8.10_

- [ ] 20. Implementar ChangeLog e consumidores assíncronos
  - [ ] 20.1 Criar `ChangeLog` em `com.mycloud.storage.async.changelog`
    - Implementar `publish(ChangeLogEntry)`: publicar evento particionado por MetadataShard
    - Implementar `consume(consumerId, shardId, afterPosition, limit)`: consumir entradas após posição
    - Implementar `checkpoint(consumerId, shardId, position)`: salvar posição de leitura
    - Implementar retenção configurável (padrão: 7 dias) com expiração automática
    - Garantir entrega at-least-once; consumidores devem ser idempotentes
    - Implementar padrão Observer para desacoplar publicação dos consumidores
    - Criar interface `ChangeLogConsumer` com `onEntries(List<ChangeLogEntry>)` e `getConsumerId()`
    - _Requisitos: 10.1, 10.2, 10.3, 10.4, 10.5, 10.6, 10.7, 17.4_

  - [ ] 20.2 Escrever testes unitários para ChangeLog
    - Testar publish e consume com ordenação por shard
    - Testar checkpoint e retomada após falha
    - Testar retenção e expiração de entradas
    - Testar múltiplos consumidores independentes
    - _Requisitos: 10.1, 10.2, 10.3, 10.6_

- [ ] 21. Implementar LifecycleEvaluator com Strategy Pattern
  - [ ] 21.1 Criar `LifecycleStrategy` interface e implementações em `com.mycloud.storage.async.lifecycle`
    - Criar interface `LifecycleStrategy` com método `isEligible(ObjectHead, ObjectVersion, LifecycleRule)`
    - Criar `AgeBasedStrategy`: avaliação por idade do objeto
    - Criar `SizeBasedStrategy`: avaliação por tamanho do objeto
    - Criar `TagBasedStrategy`: avaliação por tags do objeto
    - _Requisitos: 11.8, 17.2_

  - [ ] 21.2 Criar `LifecycleEvaluator` em `com.mycloud.storage.async.lifecycle`
    - Implementar `ChangeLogConsumer` para consumir eventos do ChangeLog
    - Implementar `evaluate(bucketId)`: escanear ObjectHead e ObjectVersion por ranges
    - Materializar ações elegíveis em filas: TransitionQueue (StorageClass), ExpireCurrentQueue (delete marker), ExpireNonCurrentQueue (GC_ELIGIBLE)
    - Respeitar regra: objetos com replication_status=PENDING não são transicionados nem expirados
    - Operação eventualmente consistente
    - _Requisitos: 11.1, 11.2, 11.3, 11.4, 11.5, 11.6, 11.7_

  - [ ] 21.3 Escrever testes unitários para LifecycleEvaluator
    - Testar avaliação de elegibilidade por idade (AgeBasedStrategy)
    - Testar transição de StorageClass
    - Testar expiração com versionamento (cria DeleteMarker)
    - Testar NoncurrentVersionExpiration (marca GC_ELIGIBLE)
    - Testar que objetos com replication_status=PENDING são ignorados
    - _Requisitos: 11.2, 11.3, 11.4, 11.5, 11.6_

- [ ] 22. Implementar ReplicationWorker
  - [ ] 22.1 Criar `ReplicationWorker` em `com.mycloud.storage.async.replication`
    - Implementar `ChangeLogConsumer` para consumir eventos do ChangeLog do bucket de origem
    - Para cada objeto elegível conforme ReplicationRules: replicar payload e metadados para bucket de destino
    - Gravar payload/manifesto na região destino, recriar ObjectVersion, marcar replication_status=COMPLETED na origem
    - Idempotente: deduplicação via source_region + source_version_id no destino
    - DELETE de versão específica (versionId explícito) não é replicado (proteção contra exclusões maliciosas)
    - Delete marker replication configurável por regra
    - Retries com backoff exponencial; marcar FAILED após retries esgotados
    - Expor métricas: bytes pendentes, operações pendentes, latência de replicação via Observability
    - _Requisitos: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6, 12.7, 12.8, 12.9_

  - [ ] 22.2 Escrever testes unitários para ReplicationWorker
    - Testar replicação de objeto para bucket de destino
    - Testar idempotência (replicação duplicada não cria versão duplicada)
    - Testar que DELETE de versão específica não é replicado
    - Testar delete marker replication quando configurado
    - Testar marcação FAILED após retries esgotados
    - _Requisitos: 12.2, 12.3, 12.5, 12.6, 12.8_

- [ ] 23. Implementar GarbageCollector
  - [ ] 23.1 Criar `GarbageCollector` em `com.mycloud.storage.async.gc`
    - Implementar `ChangeLogConsumer` para consumir eventos do ChangeLog
    - Identificar ObjectVersions com state=GC_ELIGIBLE cujo grace period (padrão: 24h) expirou
    - Solicitar remoção de Manifest e chunks ao DataPlane via StorageNodeAdapter
    - Identificar MultipartUploads ABORTED/INITIATED com timeout (padrão: 7 dias) e remover chunks temporários
    - Idempotente: remoção repetida do mesmo chunk não causa erro
    - Reference counting: chunks referenciados por ObjectVersion COMMITTED não são removidos
    - Retry com backoff exponencial em caso de falha
    - Expor métricas: bytes recuperados, chunks removidos, taxa de erro via Observability
    - _Requisitos: 13.1, 13.2, 13.3, 13.4, 13.5, 13.6, 13.7_

  - [ ] 23.2 Escrever testes unitários para GarbageCollector
    - Testar coleta de versões GC_ELIGIBLE após grace period
    - Testar coleta de multipart uploads abortados após timeout
    - Testar idempotência de remoção
    - Testar que chunks referenciados por versão COMMITTED não são removidos
    - Testar retry com backoff em caso de falha
    - _Requisitos: 13.1, 13.2, 13.3, 13.4, 13.6_

- [ ] 24. Implementar Scrubber
  - [ ] 24.1 Criar `Scrubber` em `com.mycloud.storage.async.scrubber`
    - Implementar verificação periódica de integridade em todos os chunks via StorageNodeAdapter.verifyIntegrity
    - Quando checksum inválido detectado: reconstruir chunk via erasure coding e substituir corrompido
    - Se reconstrução impossível (fragmentos insuficientes): emitir alerta crítico e marcar chunk como DEGRADED
    - Priorizar verificação por round-robin por idade (maior tempo desde última verificação)
    - Throttling configurável para não degradar I/O normal
    - Expor métricas: chunks verificados, corrupções detectadas, reparos bem-sucedidos, falhas de reparo via Observability
    - _Requisitos: 14.1, 14.2, 14.3, 14.4, 14.5, 14.6_

  - [ ] 24.2 Escrever testes unitários para Scrubber
    - Testar detecção de chunk corrompido via checksum
    - Testar reconstrução via erasure coding
    - Testar alerta crítico quando reconstrução impossível
    - Testar priorização por idade (round-robin)
    - Testar throttling de I/O
    - _Requisitos: 14.1, 14.2, 14.3, 14.4, 14.5_

- [ ] 25. Checkpoint - Verificar workers assíncronos
  - Garantir que ChangeLog, LifecycleEvaluator, ReplicationWorker, GarbageCollector e Scrubber compilam e testes passam. Perguntar ao usuário se há dúvidas.

- [ ] 26. Implementar AutoAdmin (Auto-Split de MetadataPartitions)
  - [ ] 26.1 Criar `SplitStrategy` interface e implementações em `com.mycloud.storage.autoadmin`
    - Criar interface `SplitStrategy` com método `chooseSplitPoint(PartitionMetrics, KeyDistribution)`
    - Criar `SizeBasedSplitStrategy`: split quando partição > 10GB de metadados (configurável)
    - Criar `ThroughputBasedSplitStrategy`: split quando > 5.500 GET/HEAD/s ou > 3.500 PUT/DELETE/s (configurável)
    - Split point baseado na distribuição de chaves observada, não necessariamente no meio do key-range
    - _Requisitos: 9.1, 9.2, 9.3_

  - [ ] 26.2 Criar `PartitionSplitTemplate` (Template Method) em `com.mycloud.storage.autoadmin`
    - Implementar esqueleto do processo de split: createChildPartitions → copySnapshot → tailWAL → atomicCutover → cleanup
    - Sub-etapas abstratas customizáveis por subclasses
    - _Requisitos: 9.7, 17.8_

  - [ ] 26.3 Criar `AutoAdmin` em `com.mycloud.storage.autoadmin`
    - Implementar `monitorPartitions`: monitorar continuamente tamanho e throughput via métricas dos MetadataShards
    - Implementar `splitPartition` usando PartitionSplitTemplate
    - Criar partições-filhas com novos ReplicationGroups, atualizar PartitionMap atomicamente, invalidar caches dos RequestRouters
    - Garantir zero downtime durante split: partição original serve até cutover atômico
    - Reverter para partição original se split falha
    - Respeitar cooldown configurável entre splits (padrão: 5 min)
    - Emitir eventos estruturados para split, heal, migração e failover via Observability
    - _Requisitos: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.7, 9.8, 9.9_

  - [ ] 26.4 Escrever testes unitários para AutoAdmin
    - Testar split por tamanho e por throughput
    - Testar escolha de split point baseada em distribuição de chaves
    - Testar cooldown entre splits consecutivos
    - Testar rollback de split falho
    - Testar zero downtime durante split
    - _Requisitos: 9.1, 9.2, 9.3, 9.5, 9.6, 9.9_

- [ ] 27. Implementar StorageAPI e integração com API Gateway
  - [ ] 27.1 Criar `StorageAPI` em `com.mycloud.storage.api`
    - Expor operações de bucket: CreateBucket, HeadBucket, DeleteBucket, ListBuckets, PutBucketVersioning, GetBucketVersioning, PutBucketLifecycleConfiguration, GetBucketLifecycleConfiguration, PutBucketReplication, GetBucketReplication
    - Expor operações de objeto: PutObject, GetObject, HeadObject, DeleteObject, DeleteObjects, CopyObject, ListObjectsV2, ListObjectVersions
    - Expor operações de multipart: CreateMultipartUpload, UploadPart, CompleteMultipartUpload, AbortMultipartUpload, ListMultipartUploads, ListParts
    - Encapsular cada operação como Command (GoF) com logging e auditoria
    - Suportar Range GET via cabeçalho Range → HTTP 206 Partial Content
    - Retornar erros descritivos (NoSuchBucket, NoSuchKey) com código HTTP apropriado
    - Integrar com API Gateway via cadeia de filtros (Chain of Responsibility) para AuthN/AuthZ/RateLimit
    - _Requisitos: 16.1, 16.2, 16.3, 16.4, 16.5, 16.6, 16.7, 16.8, 16.9, 16.10_

  - [ ] 27.2 Escrever testes unitários para StorageAPI
    - Testar dispatch correto de cada operação para o Command correspondente
    - Testar Range GET retorna HTTP 206
    - Testar erros descritivos (NoSuchBucket, NoSuchKey)
    - Testar integração com cadeia de filtros
    - _Requisitos: 16.1, 16.4, 16.8, 16.9_

- [ ] 28. Checkpoint - Verificar AutoAdmin e StorageAPI
  - Garantir que AutoAdmin, StorageAPI e todos os testes passam. Perguntar ao usuário se há dúvidas.

- [ ] 29. Verificar e completar integração de todos os padrões GoF
  - [ ] 29.1 Verificar e completar padrões GoF
    - Verificar State pattern no BucketDirectory/BucketStateMachine (Requisito 17.3)
    - Verificar Builder pattern no ObjectVersionBuilder/ManifestBuilder (Requisito 17.6)
    - Verificar Abstract Factory no StorageNodeAdapterFactory (Requisito 17.1)
    - Verificar Adapter/Facade no StorageNodeAdapter (Requisito 17.9)
    - Verificar Command no StorageAPI e ObjectOperationService (Requisito 17.5)
    - Verificar Observer no MetadataService, LeaderElectionService, ChangeLog (Requisito 17.4, 17.10)
    - Verificar Chain of Responsibility no RequestRouter via API Gateway (Requisito 17.7)
    - Verificar Template Method no AutoAdmin/PartitionSplitTemplate (Requisito 17.8)
    - Verificar Strategy no AutoAdmin (SplitStrategy) e LifecycleEvaluator (LifecycleStrategy) (Requisito 17.2)
    - _Requisitos: 17.1, 17.2, 17.3, 17.4, 17.5, 17.6, 17.7, 17.8, 17.9, 17.10_

- [ ] 30. Implementar integração com Observability e wiring final
  - [ ] 30.1 Integrar métricas Four Golden Signals via `com.mycloud.observability`
    - Expor métricas de Latência, Tráfego, Erros, Saturação
    - Expor métricas por bucket: NumberOfObjects, BucketSizeBytes, AllRequests, GetRequests, PutRequests, DeleteRequests, 4xxErrors, 5xxErrors, FirstByteLatency, TotalRequestLatency
    - Expor métricas por MetadataPartition: tamanho em bytes, throughput consumido, status de líder, lag de replicação
    - Expor métricas de replicação: ReplicationLatency, BytesPendingReplication, OperationsPendingReplication, OperationsFailedReplication
    - Expor métricas de GC: BytesReclaimed, ChunksDeleted, OrphanedMultipartPartsDeleted
    - _Requisitos: NF-6.1, NF-6.2, NF-6.3, NF-6.4, NF-6.5, NF-6.6_

  - [ ] 30.2 Criar `StorageServiceConfig` e `StorageServiceContext` em `com.mycloud.storage`
    - Criar configuração central do módulo
    - Criar contexto de serviço que instancia e conecta todos os componentes
    - Wiring: BucketDirectory → MetadataService → StorageNodeManager → LeaderElectionService → VersioningService → ObjectOperationService → MultipartService → RequestRouter → ChangeLog → LifecycleEvaluator → ReplicationWorker → GarbageCollector → Scrubber → AutoAdmin → StorageAPI
    - Registrar `StorageAdmissionFilter` no API Gateway FilterChain
    - _Requisitos: 1.8, 8.7, 16.7, NF-4.1_

  - [ ] 30.3 Escrever testes de integração end-to-end
    - Testar fluxo completo: CreateBucket → PutObject → GetObject → HeadObject → DeleteObject → DeleteBucket
    - Testar versionamento end-to-end: PutBucketVersioning(Enabled) → PutObject (2x) → ListObjectVersions → GetObject(versionId) → DeleteObject (delete marker)
    - Testar multipart upload end-to-end: CreateMultipartUpload → UploadPart (3x) → CompleteMultipartUpload → GetObject
    - Testar ListObjectsV2 com prefix, delimiter e paginação
    - Testar CopyObject entre buckets
    - Testar Range GET com HTTP 206
    - Usar MockStorageNodeAdapter para simular Data Plane
    - _Requisitos: 1.1, 2.1, 2.2, 3.1, 4.1, 5.1, 5.5, 16.1, 16.9_

- [ ] 31. Checkpoint final - Verificar integração completa
  - Garantir que todos os testes passam, todos os componentes estão wired corretamente e o módulo `com.mycloud.storage` está funcional. Perguntar ao usuário se há dúvidas.

## Notas

- Tasks marcadas com `*` são opcionais e podem ser puladas para um MVP mais rápido
- Cada task referencia requisitos específicos para rastreabilidade
- Checkpoints garantem validação incremental
- Property tests (jqwik) validam propriedades universais de round-trip de serialização
- Testes unitários validam exemplos específicos e edge cases
- Containers de storage nodes utilizam `finch` como runtime (não docker)
- Todos os repositories usam implementações InMemory, consistente com o framework existente
