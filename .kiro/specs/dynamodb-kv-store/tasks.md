# Plano de Implementação: DynamoDB-Like Key-Value Store

## Visão Geral

Implementação incremental do módulo `com.mycloud.dynamodb` — um Key-Value Store distribuído com semântica DynamoDB 2022. A ordem de construção é: domain models e enums → repositories → serializers/parsers → componentes core (MetadataService, StorageNodeAdapter) → pipelines (Write, Read) → serviços de coordenação (TableManager, RequestRouter, LeaderElection, GAC) → operações de item → índices (LSI, GSI) → CDC/Streams → AutoAdmin → transações. Cada etapa constrói sobre a anterior, garantindo integração incremental sem código órfão.

Containers de storage nodes utilizam `finch` como runtime. Testes utilizam jqwik para property-based testing.

## Tasks

- [x] 1. Criar domain models, enums e estruturas de dados core
  - [x] 1.1 Criar enums em `com.mycloud.dynamodb.model`
    - Criar `TableStatus` (CREATING, ACTIVE, UPDATING, DELETING)
    - Criar `PartitionStatus` (ACTIVE, SPLITTING, MIGRATING, UNAVAILABLE)
    - Criar `ReplicaRole` (LEADER, FOLLOWER, LOG_REPLICA)
    - Criar `ReplicaStatus` (HEALTHY, UNHEALTHY, BOOTSTRAPPING, DECOMMISSIONING)
    - Criar `OperationType` (PUT_ITEM, UPDATE_ITEM, DELETE_ITEM)
    - Criar `AttributeType` (STRING, NUMBER, BINARY)
    - Criar `ProjectionType` (KEYS_ONLY, INCLUDE, ALL)
    - Criar `EventType` (INSERT, MODIFY, REMOVE)
    - Criar `StreamViewType` (KEYS_ONLY, NEW_IMAGE, OLD_IMAGE, NEW_AND_OLD_IMAGES)
    - Criar `ConsistencyMode` (STRONG, EVENTUAL)
    - Criar `NodeHealth` (HEALTHY, UNHEALTHY, STARTING, STOPPING)
    - _Requisitos: 1.8, 5.1, 5.2, 6.1, 7.1, 12.2, 12.3_

  - [x] 1.2 Criar domain objects core em `com.mycloud.dynamodb.model`
    - Criar `AttributeValue` (type, value)
    - Criar `AttributeDefinition` (attributeName, attributeType)
    - Criar `KeySchema` (partitionKey, sortKey)
    - Criar `ProvisionedThroughput` (readCapacityUnits, writeCapacityUnits)
    - Criar `KeyRange` (startHash, endHash)
    - Criar `Item` (attributes, partitionKey, sortKey) com validação de tamanho ≤ 400KB
    - _Requisitos: 1.1, 9.9, 9.10_

  - [x] 1.3 Criar domain objects de tabela e partição em `com.mycloud.dynamodb.model`
    - Criar `Table` (tableId, accountId, region, tableName, keySchema, throughput, status, LSIs, GSIs, streamSpec, createdAt)
    - Criar `Partition` (partitionId, tableId, keyRange, replicationGroupId, status, sizeBytes, consumedRCU, consumedWCU)
    - Criar `Replica` (replicaId, storageNodeId, availabilityZone, role, status, lastCommittedLSN)
    - Criar `ReplicationGroup` (groupId, partitionId, replicas, leaderId, mapVersion)
    - _Requisitos: 1.1, 1.4, 3.1, 3.2, 7.1_

  - [x] 1.4 Criar domain objects de WAL, storage e tokens em `com.mycloud.dynamodb.model`
    - Criar `WALEntry` (lsn, partitionId, operationType, partitionKey, sortKey, item, timestamp, checksum)
    - Criar `StorageNodeStatus` (nodeId, availabilityZone, health, diskUsageBytes, walSizeBytes, lastCheckpointLSN, uptimeMs)
    - Criar `TokenBucketState` (tableId, availableReadTokens, availableWriteTokens, maxReadTokens, maxWriteTokens, readRefillRate, writeRefillRate, lastRefillTimestamp)
    - _Requisitos: 4.1, 6.6, 8.1_

  - [x] 1.5 Criar domain objects de índices e streams em `com.mycloud.dynamodb.model`
    - Criar `LSIDefinition` (indexName, sortKey, projectionType, nonKeyAttributes)
    - Criar `GSIDefinition` (indexName, partitionKey, sortKey, projectionType, nonKeyAttributes, throughput)
    - Criar `StreamSpecification` (streamEnabled, streamViewType)
    - Criar `StreamRecord` (sequenceNumber, eventType, keys, oldImage, newImage, timestamp)
    - Criar `StreamShard` (shardId, streamId, parentShardId, sequenceRange, records)
    - _Requisitos: 10.1, 10.2, 10.5, 11.1, 11.2, 12.1, 12.2_

  - [x] 1.6 Criar request/response DTOs em `com.mycloud.dynamodb.api`
    - Criar `CreateTableRequest`, `TableDescription`, `PutItemRequest`, `PutItemResult`
    - Criar `GetItemRequest`, `GetItemResult`, `DeleteItemRequest`, `DeleteItemResult`
    - Criar `UpdateItemRequest`, `UpdateItemResult`, `QueryRequest`, `QueryResult`
    - Criar `TransactWriteRequest`, `TransactWriteResult`, `TransactGetRequest`, `TransactGetResult`
    - Criar `DynamoDBOperation` (base para operações roteáveis)
    - _Requisitos: 1.1, 1.5, 9.1, 9.2, 9.3, 9.4, 9.5, 15.1, 15.2_

  - [x] 1.7 Criar hierarquia de exceções em `com.mycloud.dynamodb.exception`
    - Criar `DynamoDBException` (base)
    - Criar `TableAlreadyExistsException`, `ResourceNotFoundException`, `ValidationException`
    - Criar `ProvisionedThroughputExceededException`, `ConditionalCheckFailedException`
    - Criar `TransactionCanceledException`, `ItemCollectionSizeLimitExceededException`
    - Criar `InternalServiceErrorException`, `TransientWriteFailureException`
    - _Requisitos: 1.3, 1.7, 2.9, 3.7, 4.5, 9.7, 9.10, 10.9, 15.6_

- [x] 2. Checkpoint - Verificar compilação dos domain models
  - Garantir que todos os domain models, enums, DTOs e exceções compilam sem erros. Perguntar ao usuário se há dúvidas.

- [x] 3. Criar repositories (interface + InMemory) e serializers/parsers
  - [x] 3.1 Criar repository interfaces em `com.mycloud.dynamodb.repository`
    - Criar `TableRepository` (findByAccountAndName, findByAccount, save, delete)
    - Criar `PartitionRepository` (findByTableId, findById, save, delete)
    - Criar `ReplicationGroupRepository` (findById, save, delete)
    - Criar `StreamRepository` (saveRecord, getRecords, expireRecordsBefore)
    - Criar `TransactionRepository` (saveInFlight, findById, delete)
    - _Requisitos: 1.1, 3.1, 12.1, 15.9_

  - [x] 3.2 Criar implementações InMemory dos repositories em `com.mycloud.dynamodb.repository`
    - Criar `InMemoryTableRepository`
    - Criar `InMemoryPartitionRepository`
    - Criar `InMemoryReplicationGroupRepository`
    - Criar `InMemoryStreamRepository` com expiração por timestamp (24h)
    - Criar `InMemoryTransactionRepository`
    - _Requisitos: 1.1, 3.1, 12.6, 15.9_

  - [x] 3.3 Criar serializers/parsers em `com.mycloud.dynamodb.serialization`
    - Criar `TableDefinitionSerializer` / `TableDefinitionParser`
    - Criar `PartitionMapSerializer` / `PartitionMapParser`
    - Criar `WALEntrySerializer` / `WALEntryParser`
    - Criar `StorageNodeStatusSerializer` / `StorageNodeStatusParser`
    - Criar `TokenBucketStateSerializer` / `TokenBucketStateParser`
    - Criar `ItemSerializer` / `ItemParser`
    - Criar `GSIDefinitionSerializer` / `GSIDefinitionParser`
    - Criar `StreamRecordSerializer` / `StreamRecordParser`
    - _Requisitos: 1.10, 1.11, 3.8, 3.9, 4.9, 4.10, 6.11, 6.12, 8.9, 8.10, 9.11, 9.12, 11.10, 11.11, 12.10, 12.11_

  - [x] 3.4 Escrever teste de propriedade para round-trip TableDefinition
    - **Property 1: Round-trip de serialização TableDefinition**
    - Gerar TableDefinition arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 1.10, 1.11, 1.12**

  - [x] 3.5 Escrever teste de propriedade para round-trip PartitionMap
    - **Property 2: Round-trip de serialização PartitionMap**
    - Gerar PartitionMap arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 3.8, 3.9, 3.10**

  - [x] 3.6 Escrever teste de propriedade para round-trip WALEntry
    - **Property 3: Round-trip de serialização WALEntry**
    - Gerar WALEntry arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 4.9, 4.10, 4.11**

  - [x] 3.7 Escrever teste de propriedade para round-trip StorageNodeStatus
    - **Property 4: Round-trip de serialização StorageNodeStatus**
    - Gerar StorageNodeStatus arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 6.11, 6.12, 6.13**

  - [x] 3.8 Escrever teste de propriedade para round-trip TokenBucketState
    - **Property 5: Round-trip de serialização TokenBucketState**
    - Gerar TokenBucketState arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 8.9, 8.10, 8.11**

  - [x] 3.9 Escrever teste de propriedade para round-trip Item
    - **Property 6: Round-trip de serialização Item**
    - Gerar Item arbitrário com jqwik (com atributos de tipos variados), serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 9.11, 9.12, 9.13**

  - [x] 3.10 Escrever teste de propriedade para round-trip GSIDefinition
    - **Property 7: Round-trip de serialização GSIDefinition**
    - Gerar GSIDefinition arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 11.10, 11.11, 11.12**

  - [x] 3.11 Escrever teste de propriedade para round-trip StreamRecord
    - **Property 8: Round-trip de serialização StreamRecord**
    - Gerar StreamRecord arbitrário com jqwik, serializar para JSON e parsear de volta; resultado deve ser equivalente ao original
    - **Valida: Requisitos 12.10, 12.11, 12.12**

- [x] 4. Checkpoint - Verificar repositories e serializers
  - Garantir que todos os testes passam e que serializers/parsers cobrem round-trip. Perguntar ao usuário se há dúvidas.

- [ ] 5. Implementar StorageNodeAdapter e StorageNodeManager
  - [x] 5.1 Criar `StorageNodeAdapter` interface em `com.mycloud.dynamodb.storage`
    - Definir operações: appendWAL, readWAL, putItem, getItem, deleteItem, rangeScan, getStatus, checkpoint
    - _Requisitos: 6.6, 4.8_

  - [x] 5.2 Criar `StorageNodeAdapterFactory` (Abstract Factory) em `com.mycloud.dynamodb.storage`
    - Criar interface `StorageNodeAdapterFactory` com método `create(StorageNodeConfig)`
    - Criar `GrpcStorageNodeAdapterFactory` para produção
    - Criar `MockStorageNodeAdapterFactory` para testes
    - _Requisitos: 6.9, 16.1_

  - [x] 5.3 Criar `MockStorageNodeAdapter` em `com.mycloud.dynamodb.storage`
    - Implementar WAL in-memory (append-only list com LSN)
    - Implementar B-Tree simulado via TreeMap para key-value storage
    - Implementar rangeScan por SortKey range dentro de PartitionKey
    - Suportar falhas configuráveis (timeout, crash, disk full) para testes de replicação
    - Implementar crash recovery: reconstruir estado do TreeMap a partir do WAL
    - _Requisitos: 6.2, 6.3, 6.4, 6.10_

  - [x] 5.4 Criar `GrpcStorageNodeAdapter` (stub) em `com.mycloud.dynamodb.storage`
    - Implementar adapter que traduz operações Java em chamadas gRPC ao StorageNode C++
    - Usar padrão Adapter/Facade para isolar domínio Java dos detalhes de transporte
    - _Requisitos: 4.8, 6.6, 16.9_

  - [x] 5.5 Criar `StorageNodeManager` em `com.mycloud.dynamodb.storage`
    - Implementar `launchStorageNode` via `com.mycloud.compute` (RunInstances) com isolamento VPC usando `finch` como container runtime
    - Implementar `terminateStorageNode` para desligar containers
    - Implementar health checks periódicos com detecção de falha e substituição automática
    - Registrar/desregistrar storage nodes no Service Discovery (`com.mycloud.discovery`)
    - _Requisitos: 6.1, 6.7, 6.8_

  - [x] 5.6 Escrever testes unitários para MockStorageNodeAdapter
    - Testar WAL append/read, B-Tree put/get/delete/rangeScan
    - Testar crash recovery (reconstrução do B-Tree a partir do WAL)
    - Testar falhas configuráveis
    - _Requisitos: 6.2, 6.3, 6.4, 6.10_

- [ ] 6. Implementar MetadataService (MemDS)
  - [x] 6.1 Criar `MetadataService` em `com.mycloud.dynamodb.metadata`
    - Implementar PartitionMap como `TreeMap<Long, PartitionInfo>` indexado por key-range boundary
    - Implementar `lookupPartition` via `floorEntry(hash)` para resolução O(log N)
    - Implementar `updatePartitionMap` com atualização atômica e versionamento incremental
    - Implementar padrão Observer: `registerObserver`, `notifyObservers` para invalidação proativa de caches dos RequestRouters
    - Integrar com Service Discovery (`com.mycloud.discovery`) para registro de storage nodes
    - Retornar `ResourceNotFoundException` para tabelas inexistentes
    - _Requisitos: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7_

  - [x] 6.2 Escrever testes unitários para MetadataService
    - Testar lookup por hash com floorEntry
    - Testar atualização atômica com incremento de versão
    - Testar notificação de observers em mudanças de PartitionMap
    - Testar ResourceNotFoundException para tabela inexistente
    - _Requisitos: 3.1, 3.3, 3.4, 3.5, 3.7_

- [ ] 7. Implementar LeaderElectionService e TokenBucket/GAC
  - [x] 7.1 Criar `LeaderElectionService` em `com.mycloud.dynamodb.consensus`
    - Implementar eleição de líder por ReplicationGroup via Multi-Paxos
    - Garantir no máximo um líder ativo por partição em qualquer instante
    - Implementar lease renovável via `com.mycloud.lock` (LockManager.acquire) com duração configurável (padrão: 10s)
    - Implementar fencing: novo líder só serve após expiração completa do lease anterior
    - Priorizar réplicas com maior LSN committed como candidatas a líder
    - Implementar padrão Observer: notificar MetadataService e RequestRouters sobre mudanças de liderança
    - Marcar partição como UNAVAILABLE se todas as réplicas irresponsivas e notificar AutoAdmin
    - _Requisitos: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, 7.8, 7.9_

  - [x] 7.2 Criar `TokenBucket` em `com.mycloud.dynamodb.admission`
    - Implementar token bucket com `tryConsume(tokens)`, `refill(tokens)`, `availableTokens()`
    - Suportar burst capacity: acumular até 300 segundos de capacidade não utilizada
    - _Requisitos: 8.1, 8.4_

  - [x] 7.3 Criar `GlobalAdmissionControl` em `com.mycloud.dynamodb.admission`
    - Implementar token bucket central por tabela (RCU + WCU separados)
    - Implementar token buckets por partição como defense-in-depth
    - Implementar distribuição periódica de tokens aos RequestRouters (buckets locais)
    - Calcular consumo: 1 RCU por item ≤4KB (ConsistentRead), 0.5 RCU (EventuallyConsistentRead), 1 WCU por item ≤1KB
    - Implementar `adjustCapacity` para alteração de throughput provisionado
    - Integrar com Observability (`com.mycloud.observability`) para métricas de consumo/throttling
    - _Requisitos: 8.1, 8.2, 8.3, 8.5, 8.6, 8.7, 8.8_

  - [x] 7.4 Escrever testes unitários para TokenBucket
    - Testar consumo e reabastecimento de tokens
    - Testar burst capacity (acumulação de 300s)
    - Testar rejeição quando tokens insuficientes
    - _Requisitos: 8.1, 8.3, 8.4_

  - [x] 7.5 Escrever testes unitários para LeaderElectionService
    - Testar eleição com priorização por LSN
    - Testar fencing (novo líder após expiração de lease)
    - Testar notificação de observers
    - Testar marcação UNAVAILABLE quando todas as réplicas irresponsivas
    - _Requisitos: 7.1, 7.3, 7.4, 7.6, 7.8, 7.9_

- [x] 8. Checkpoint - Verificar componentes de infraestrutura
  - Garantir que MetadataService, LeaderElectionService, StorageNodeAdapter, GAC e TokenBucket compilam e testes passam. Perguntar ao usuário se há dúvidas.

- [ ] 9. Implementar WritePipeline (Multi-Paxos com Quorum WAL Commit)
  - [x] 9.1 Criar `WriteCommand` interface e implementações em `com.mycloud.dynamodb.pipeline`
    - Criar interface `WriteCommand` com métodos `toWALEntry(lsn)` e `apply(StorageNodeAdapter)`
    - Criar `PutItemCommand`, `DeleteItemCommand`, `UpdateItemCommand` implementando WriteCommand (padrão Command GoF)
    - _Requisitos: 4.4, 9.8, 16.5_

  - [x] 9.2 Criar `WritePipeline` em `com.mycloud.dynamodb.pipeline`
    - Implementar `execute(WriteCommand, PartitionContext)` com protocolo Multi-Paxos
    - Gerar WALEntry com LSN monotonicamente crescente por partição
    - Enviar WALEntry às réplicas do ReplicationGroup via StorageNodeAdapter
    - Confirmar ao cliente somente quando quórum (2/3) persistiu WAL
    - Aplicar operação no storage engine local (B-Tree) após quórum
    - Retornar erro retryable (`TransientWriteFailureException`) se quórum não atingido dentro do timeout
    - Garantir ordenação total: todas as réplicas aplicam na mesma ordem de LSN
    - _Requisitos: 4.1, 4.2, 4.3, 4.5, 4.6, 4.7_

  - [x] 9.3 Escrever testes unitários para WritePipeline
    - Testar quorum commit com 2/3 réplicas ACK
    - Testar falha de quorum (timeout) retorna erro retryable
    - Testar ordenação total de LSN
    - Testar que follower persiste WAL e envia ACK
    - _Requisitos: 4.1, 4.2, 4.5, 4.7_

- [ ] 10. Implementar ReadPipeline
  - [x] 10.1 Criar `ReadPipeline` em `com.mycloud.dynamodb.pipeline`
    - Implementar `getItem(GetItemRequest, PartitionContext)` com suporte a ConsistentRead e EventuallyConsistentRead
    - ConsistentRead=true → rotear para líder, verificar lease válido antes de servir
    - ConsistentRead=false → rotear para qualquer réplica saudável (round-robin)
    - Rejeitar ConsistentRead se lease expirado e forçar re-eleição
    - Implementar `query(QueryRequest, PartitionContext)` com mesma semântica de consistência, retornando itens ordenados por SortKey
    - Garantir read-committed isolation: apenas valores committed
    - Suportar ProjectionExpression para retornar apenas atributos solicitados
    - Retornar resposta vazia (sem erro) se item não existe
    - _Requisitos: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7_

  - [x] 10.2 Escrever testes unitários para ReadPipeline
    - Testar ConsistentRead roteado para líder
    - Testar EventuallyConsistentRead roteado para qualquer réplica
    - Testar rejeição de ConsistentRead com lease expirado
    - Testar ProjectionExpression
    - Testar resposta vazia para item inexistente
    - _Requisitos: 5.1, 5.2, 5.3, 5.6, 5.7_

- [ ] 11. Implementar ItemOperationService
  - [x] 11.1 Criar `ItemOperationService` em `com.mycloud.dynamodb.operation`
    - Implementar `putItem`: armazenar item na partição, substituir se primary key já existe
    - Implementar `getItem`: retornar item ou resposta vazia
    - Implementar `deleteItem`: remover item, retornar sucesso mesmo se não existe
    - Implementar `updateItem`: aplicar atualizações atomicamente, criar item se não existe e operação permite
    - Implementar `query`: retornar itens por PartitionKey + condição SortKey, ordenados por SortKey
    - Implementar ConditionalWrites (Compare-and-Set): verificar condição atomicamente antes de aplicar
    - Rejeitar com `ConditionalCheckFailedException` se condição não satisfeita
    - Validar tamanho do item ≤ 400KB, rejeitar com `ValidationException` se exceder
    - Encapsular cada operação como Command para logging/auditoria no log de Paxos
    - _Requisitos: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.7, 9.8, 9.9, 9.10_

  - [x] 11.2 Escrever testes unitários para ItemOperationService
    - Testar PutItem com substituição de item existente
    - Testar GetItem com item existente e inexistente
    - Testar DeleteItem idempotente
    - Testar ConditionalWrite sucesso e falha
    - Testar validação de tamanho 400KB
    - Testar Query com ordenação por SortKey
    - _Requisitos: 9.1, 9.2, 9.3, 9.6, 9.7, 9.9, 9.10_

- [ ] 12. Implementar TableManager com State Pattern
  - [x] 12.1 Criar `TableBuilder` (Builder pattern) em `com.mycloud.dynamodb.table`
    - Implementar construção passo a passo de TableDefinition (schema, throughput, índices, streams)
    - _Requisitos: 16.6_

  - [x] 12.2 Criar state handlers em `com.mycloud.dynamodb.table`
    - Criar `TableStateHandler` interface
    - Criar `CreatingStateHandler`: provisionar partições e ReplicationGroups, transicionar para ACTIVE quando prontos
    - Criar `ActiveStateHandler`: permitir operações normais, DescribeTable, DeleteTable
    - Criar `UpdatingStateHandler`: aplicar alterações de throughput/índices
    - Criar `DeletingStateHandler`: liberar partições, ReplicationGroups, storage nodes, remover do MetadataService
    - _Requisitos: 1.4, 1.6, 1.7, 1.8, 16.3_

  - [x] 12.3 Criar `TableManager` em `com.mycloud.dynamodb.table`
    - Implementar `createTable`: validar nome (3-255 chars, `[a-zA-Z0-9._-]`), unicidade por conta+região, alocar partições iniciais, registrar no MetadataService
    - Rejeitar com `TableAlreadyExistsException` se nome duplicado
    - Implementar `describeTable`: retornar estado completo (nome, schema, throughput, status, partições, índices, streams)
    - Implementar `deleteTable`: transicionar para DELETING se ACTIVE, rejeitar com erro se outro estado
    - Integrar com API Gateway via Chain of Responsibility para AuthN/AuthZ/RateLimit
    - _Requisitos: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.9_

  - [x] 12.4 Escrever testes unitários para TableManager
    - Testar criação com validação de nome e unicidade
    - Testar transições de estado (CREATING → ACTIVE, ACTIVE → DELETING)
    - Testar rejeição de DeleteTable em estado não-ACTIVE
    - Testar DescribeTable retorna informações completas
    - _Requisitos: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7_

- [ ] 13. Implementar RequestRouter com cache de PartitionMap
  - [x] 13.1 Criar `DynamoDBAdmissionFilter` em `com.mycloud.dynamodb.routing`
    - Implementar `GatewayFilter` com order=35 (entre RateLimit(30) e Routing(40))
    - Consultar GAC para verificar disponibilidade de tokens antes de admitir
    - Rejeitar com `ProvisionedThroughputExceededException` se tokens insuficientes
    - _Requisitos: 2.8, 2.9, 2.10_

  - [x] 13.2 Criar `RequestRouter` em `com.mycloud.dynamodb.routing`
    - Implementar `route(DynamoDBOperation)`: extrair PartitionKey, computar hash, consultar PartitionMap cacheado
    - Manter cache local do PartitionMap com refresh assíncrono periódico
    - Implementar invalidação proativa via Observer do MetadataService
    - Rotear writes e ConsistentReads para líder; EventuallyConsistentReads para qualquer réplica saudável
    - Invalidar cache e reconsultar MetadataService se líder indisponível ou lease expirado
    - Integrar com IAM (PEP/PDP) para AuthN/AuthZ antes de rotear
    - Integrar com API Gateway via Chain of Responsibility
    - _Requisitos: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.10_

  - [x] 13.3 Escrever testes unitários para RequestRouter
    - Testar roteamento de write para líder
    - Testar roteamento de ConsistentRead para líder
    - Testar roteamento de EventuallyConsistentRead para réplica
    - Testar invalidação de cache e reconsulta ao MetadataService
    - Testar rejeição por throttling (GAC sem tokens)
    - _Requisitos: 2.1, 2.4, 2.5, 2.6, 2.9_

- [x] 14. Checkpoint - Verificar pipelines e serviços core
  - Garantir que WritePipeline, ReadPipeline, ItemOperationService, TableManager e RequestRouter compilam e testes passam. Perguntar ao usuário se há dúvidas.

- [ ] 15. Implementar IndexManager (LSI e GSI)
  - [x] 15.1 Criar `IndexManager` em `com.mycloud.dynamodb.index`
    - Implementar `createLocalSecondaryIndex`: criar LSI na mesma partição, mesma PartitionKey com SortKey alternativo
    - Implementar atualização síncrona de LSI na mesma transação de WAL (via WritePipeline)
    - Suportar ConsistentRead e EventuallyConsistentRead em LSI
    - Suportar projeção configurável: KEYS_ONLY, INCLUDE, ALL
    - Implementar `queryIndex` para LSI: retornar itens ordenados pelo SortKey do índice
    - Limitar máximo de 5 LSIs por tabela (configurável)
    - Impor limite de 10GB por item collection (mesma PartitionKey + projeções LSI)
    - Rejeitar escrita com `ItemCollectionSizeLimitExceededException` se exceder 10GB
    - _Requisitos: 10.1, 10.2, 10.3, 10.4, 10.5, 10.6, 10.7, 10.8, 10.9_

  - [x] 15.2 Implementar suporte a GSI no `IndexManager`
    - Implementar `createGlobalSecondaryIndex`: criar partições independentes com PartitionMap, ReplicationGroups e throughput separados
    - GSI com PartitionKey e SortKey independentes da tabela base
    - Suportar apenas EventuallyConsistentRead; rejeitar ConsistentRead com erro
    - Suportar projeção configurável: KEYS_ONLY, INCLUDE, ALL
    - Limitar máximo de 20 GSIs por tabela (configurável)
    - Implementar padrão Observer para receber notificações da CDCPipeline
    - Aplicar backpressure na tabela base se throughput do GSI insuficiente
    - _Requisitos: 11.1, 11.2, 11.3, 11.4, 11.5, 11.6, 11.7, 11.8, 11.9_

  - [x] 15.3 Escrever testes unitários para IndexManager (LSI)
    - Testar criação de LSI com projeção
    - Testar atualização síncrona de LSI em escrita
    - Testar query por SortKey alternativo
    - Testar limite de 5 LSIs por tabela
    - Testar limite de 10GB por item collection
    - _Requisitos: 10.1, 10.3, 10.6, 10.7, 10.8, 10.9_

  - [x] 15.4 Escrever testes unitários para IndexManager (GSI)
    - Testar criação de GSI com partições independentes
    - Testar rejeição de ConsistentRead em GSI
    - Testar limite de 20 GSIs por tabela
    - _Requisitos: 11.1, 11.4, 11.5, 11.7_

- [ ] 16. Implementar CDCPipeline e StreamManager
  - [x] 16.1 Criar `CDCPipeline` em `com.mycloud.dynamodb.cdc`
    - Implementar padrão Observer: receber notificações do WritePipeline quando write é committed
    - Implementar `onWriteCommitted(WALEntry, PartitionContext)`: capturar mudança e propagar
    - Implementar `registerConsumer(CDCConsumer)` para GSIs e StreamManager
    - Propagar mudanças assincronamente para GSIs afetados
    - _Requisitos: 11.3, 12.4, 16.4_

  - [x] 16.2 Criar `StreamManager` em `com.mycloud.dynamodb.stream`
    - Implementar criação de DynamoDBStream particionado em StreamShards (1 shard por partição)
    - Implementar geração de StreamRecord com: sequenceNumber, eventType, chave, imagens anterior/posterior, timestamp
    - Suportar 4 modos de visualização: KEYS_ONLY, NEW_IMAGE, OLD_IMAGE, NEW_AND_OLD_IMAGES
    - Garantir ordenação por item dentro do shard
    - Implementar retenção de 24 horas com expiração automática
    - Implementar shard split com lineage parent/child em partition split
    - Implementar operações de consumo: `describeStream`, `getShardIterator`, `getRecords`
    - Implementar padrão Observer para receber notificações do WritePipeline
    - _Requisitos: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6, 12.7, 12.8, 12.9_

  - [x] 16.3 Escrever testes unitários para CDCPipeline e StreamManager
    - Testar propagação de mudanças para consumers registrados
    - Testar geração de StreamRecord com campos corretos
    - Testar ordenação de records por item dentro do shard
    - Testar expiração de records após 24h
    - Testar shard split com lineage
    - Testar 4 modos de StreamViewType
    - _Requisitos: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6, 12.7_

- [x] 17. Checkpoint - Verificar índices e streams
  - Garantir que IndexManager, CDCPipeline e StreamManager compilam e testes passam. Perguntar ao usuário se há dúvidas.

- [ ] 18. Implementar AutoAdmin (Auto-Split, Log Replicas, Healing)
  - [x] 18.1 Criar `SplitStrategy` interface e implementações em `com.mycloud.dynamodb.admin`
    - Criar interface `SplitStrategy` com método `chooseSplitPoint(PartitionMetrics, KeyDistribution)`
    - Criar `SizeBasedSplitStrategy`: split quando partição > 10GB (configurável)
    - Criar `ThroughputBasedSplitStrategy`: split quando > 3000 RCU/s ou > 1000 WCU/s (configurável)
    - Split point baseado na distribuição de chaves observada, não necessariamente no meio do key-range
    - _Requisitos: 13.1, 13.2, 13.3, 16.2_

  - [x] 18.2 Criar `AutoAdmin` em `com.mycloud.dynamodb.admin`
    - Implementar `monitorPartitions`: monitorar continuamente tamanho e throughput via métricas dos StorageNodes
    - Implementar `splitPartition` com Template Method (GoF): snapshot → copy WAL tail → cutover atômico → cleanup
    - Criar partições-filhas com novos ReplicationGroups, atualizar PartitionMap atomicamente, invalidar caches
    - Garantir zero downtime durante split: partição original serve até cutover
    - Reverter para partição original se split falha
    - Respeitar cooldown configurável entre splits (padrão: 5 min)
    - _Requisitos: 13.1, 13.2, 13.4, 13.5, 13.6, 13.7, 13.8, 13.9_

  - [x] 18.3 Implementar Log Replicas no `AutoAdmin`
    - Implementar `addLogReplica`: adicionar LogReplica (WAL-only, sem B-Tree) ao ReplicationGroup quando quórum comprometido
    - LogReplica participa do quórum Multi-Paxos como acceptor
    - Provisionar em AZ diferente das réplicas saudáveis restantes
    - Completar adição em <30s (SLO)
    - Iniciar reconstrução de storage replica completa em paralelo
    - Remover LogReplica quando storage replica completa está sincronizada
    - Limitar máximo de 1 LogReplica por ReplicationGroup (configurável)
    - _Requisitos: 14.1, 14.2, 14.3, 14.4, 14.5, 14.6, 14.7, 14.8_

  - [x] 18.4 Implementar healing no `AutoAdmin`
    - Detectar réplicas irresponsivas via health checks
    - Iniciar substituição lançando novo container via StorageNodeManager
    - Atualizar MetadataService após healing
    - Emitir eventos estruturados para split, heal, migração e failover via Observability
    - _Requisitos: 6.7, 7.9, NF-2.4, NF-6.4_

  - [x] 18.5 Escrever testes unitários para AutoAdmin
    - Testar split por tamanho e por throughput
    - Testar cooldown entre splits
    - Testar rollback de split falho
    - Testar adição e remoção de LogReplica
    - Testar healing de réplica irresponsiva
    - _Requisitos: 13.1, 13.2, 13.6, 13.9, 14.1, 14.7_

- [x] 19. Implementar TransactionCoordinator
  - [x] 19.1 Criar `TransactionCoordinator` em `com.mycloud.dynamodb.transaction`
    - Implementar `transactWriteItems`: executar lista de operações (Put, Update, Delete, ConditionCheck) atomicamente via protocolo de duas fases (prepare/commit)
    - Fase prepare: enviar aos líderes das partições, validar precondições, verificar timestamp > último write timestamp, verificar ausência de transação concorrente
    - Se todos aceitam prepare → enviar commit, líderes aplicam atomicamente
    - Se qualquer líder rejeita → abortar com `TransactionCanceledException` com motivos por item
    - Implementar `transactGetItems`: retornar snapshot consistente (serializable isolation)
    - Limitar 100 itens/transação e 4MB total (configuráveis)
    - Persistir metadados de transações in-flight para recovery via TransactionRepository
    - Encapsular transação como Command para logging/auditoria
    - _Requisitos: 15.1, 15.2, 15.3, 15.4, 15.5, 15.6, 15.7, 15.8, 15.9, 15.10_

  - [x] 19.2 Escrever testes unitários para TransactionCoordinator
    - Testar commit atômico com múltiplos itens em múltiplas partições
    - Testar abort com motivos por item
    - Testar limites de 100 itens e 4MB
    - Testar TransactGetItems com snapshot consistente
    - Testar recovery de transação in-flight
    - _Requisitos: 15.1, 15.2, 15.5, 15.6, 15.7, 15.8, 15.9_

- [~] 20. Checkpoint - Verificar AutoAdmin e TransactionCoordinator
  - Garantir que AutoAdmin, TransactionCoordinator e todos os testes passam. Perguntar ao usuário se há dúvidas.

- [x] 21. Implementar GoF Patterns restantes e MeteringService
  - [x] 21.1 Criar `MeteringService` em `com.mycloud.dynamodb.metering`
    - Implementar padrão Observer para receber notificações de operações executadas
    - Gerar registros de consumo para billing (ConsumedReadCapacityUnits, ConsumedWriteCapacityUnits)
    - _Requisitos: 16.10_

  - [x] 21.2 Verificar e completar integração de todos os padrões GoF
    - Verificar State pattern no TableManager (Requisito 16.3)
    - Verificar Builder pattern no TableBuilder (Requisito 16.6)
    - Verificar Abstract Factory no StorageNodeAdapterFactory (Requisito 16.1)
    - Verificar Adapter/Facade no StorageNodeAdapter (Requisito 16.9)
    - Verificar Command no WritePipeline, ItemOperationService, TransactionCoordinator (Requisito 16.5)
    - Verificar Observer no MetadataService, LeaderElectionService, CDCPipeline, StreamManager, MeteringService (Requisito 16.4)
    - Verificar Chain of Responsibility no RequestRouter via API Gateway (Requisito 16.7)
    - Verificar Template Method no AutoAdmin (Requisito 16.8)
    - Verificar Strategy no AutoAdmin (Requisito 16.2)
    - _Requisitos: 16.1, 16.2, 16.3, 16.4, 16.5, 16.6, 16.7, 16.8, 16.9, 16.10_

- [x] 22. Implementar integração com Observability e wiring final
  - [x] 22.1 Integrar métricas Four Golden Signals via `com.mycloud.observability`
    - Expor métricas de Latência, Tráfego, Erros, Saturação
    - Expor métricas por tabela: ConsumedReadCapacityUnits, ConsumedWriteCapacityUnits, ThrottledRequests, SuccessfulRequestLatency
    - Expor métricas por partição: tamanho, throughput consumido, status de líder, lag de replicação
    - _Requisitos: NF-6.1, NF-6.2, NF-6.3_

  - [x] 22.2 Criar `DynamoDBServiceConfig` e `DynamoDBServiceContext` em `com.mycloud.dynamodb`
    - Criar configuração central do módulo (análogo a `ComputeServiceConfig`)
    - Criar contexto de serviço que instancia e conecta todos os componentes
    - Wiring: TableManager → MetadataService → StorageNodeManager → WritePipeline → ReadPipeline → ItemOperationService → IndexManager → CDCPipeline → StreamManager → AutoAdmin → TransactionCoordinator → RequestRouter → GAC → MeteringService
    - Registrar `DynamoDBAdmissionFilter` no API Gateway FilterChain
    - _Requisitos: 1.9, 2.10, NF-4.1_

  - [x] 22.3 Escrever testes de integração end-to-end
    - Testar fluxo completo: CreateTable → PutItem → GetItem (Consistent e Eventual) → Query → DeleteItem → DeleteTable
    - Testar ConditionalWrite end-to-end
    - Testar TransactWriteItems com múltiplos itens
    - Testar DynamoDB Streams: habilitar stream, escrever item, consumir StreamRecord
    - Usar MockStorageNodeAdapter para simular storage layer
    - _Requisitos: 1.1, 2.1, 4.1, 5.1, 9.1, 9.6, 12.1, 15.1_

- [~] 23. Checkpoint final - Verificar integração completa
  - Garantir que todos os testes passam, todos os componentes estão wired corretamente e o módulo `com.mycloud.dynamodb` está funcional. Perguntar ao usuário se há dúvidas.

## Notas

- Tasks marcadas com `*` são opcionais e podem ser puladas para um MVP mais rápido
- Cada task referencia requisitos específicos para rastreabilidade
- Checkpoints garantem validação incremental
- Property tests (jqwik) validam propriedades universais de round-trip de serialização
- Testes unitários validam exemplos específicos e edge cases
- Containers de storage nodes utilizam `finch` como runtime (não docker)
- Todos os repositories usam implementações InMemory, consistente com o framework existente
