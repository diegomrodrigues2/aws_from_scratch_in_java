# Plano de Implementação: Documentação Didática do Módulo DynamoDB

## Visão Geral

Este plano cobre a criação de documentação técnica completa para o módulo `com.mycloud.dynamodb`, seguindo o formato progressivo estabelecido em `docs/vpc/`. A documentação será escrita em Português (pt-BR) e cobrirá todos os componentes do Java Control Plane, C++ Storage Engine, contrato gRPC, padrões GoF aplicados e property-based testing.

## Tarefas

- [x] 1. Criar estrutura base e dynamodb-internals.md — Seções 1-4
  - [x] 1.1 Criar diretório docs/dynamodb/ e arquivo dynamodb-internals.md com cabeçalho
    - Criar estrutura de diretório
    - Adicionar cabeçalho progressivo no estilo VPC
    - _Requisitos: 1.1, 1.2, 1.3_

  - [x] 1.2 Escrever Seção 1: Visão Geral e Contexto
    - Explicar o problema de armazenamento distribuído orientado a itens
    - Apresentar analogia com AWS DynamoDB (arquitetura 2022)
    - Explicar separação Java Control Plane / C++ Storage Engine com metáfora
    - Incluir diagrama de alto nível dos componentes
    - Listar os 9 padrões GoF com papel de cada um
    - Explicar escolha de Multi-Paxos vs Raft/Dynamo leaderless
    - _Requisitos: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6_

  - [x] 1.3 Escrever Seção 2: Conceitos Fundamentais — Tabelas, Itens e Particionamento
    - Explicar entidades de domínio (Table, Item, Partition, ReplicationGroup, Replica) com analogias
    - Mostrar modelos Java com comentários explicativos
    - Explicar hash partitioning e determinação de partição via PartitionKey
    - Explicar PartitionMap como TreeMap com lookup O(log N)
    - Incluir diagrama Table → Partitions → ReplicationGroups → Replicas → StorageNodes
    - Explicar ciclo de vida de tabela e padrão State (GoF)
    - _Requisitos: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6_

  - [x] 1.4 Escrever Seção 3: TableManager — Ciclo de Vida de Tabelas
    - Explicar padrão State (GoF) com analogia
    - Mostrar fluxo CreateTable completo (validação → alocação → CREATING → ACTIVE)
    - Mostrar fluxo DeleteTable (transição DELETING → liberação)
    - Explicar integração com API Gateway via Chain of Responsibility
    - Mostrar padrão Builder (GoF) para TableDefinition
    - Incluir exemplo completo criando tabela com LSI e GSI
    - _Requisitos: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6_

  - [x] 1.5 Escrever Seção 4: MetadataService (MemDS) — Roteamento O(log N)
    - Explicar problema resolvido pelo MetadataService
    - Explicar padrão Observer (GoF) com analogia
    - Mostrar estrutura PartitionMap como TreeMap e operação floorEntry
    - Mostrar ciclo de vida de mapeamento (criação → atualização → remoção)
    - Mostrar como adicionar PartitionMapObserver e invalidação de cache
    - Explicar versionamento do PartitionMap
    - _Requisitos: 4.1, 4.2, 4.3, 4.4, 4.5, 4.6_

- [x] 2. Checkpoint — Validar seções 1-4
  - Revisar clareza das explicações e progressão didática
  - Verificar que todos os requisitos 1-4 foram cobertos
  - Perguntar ao usuário se há dúvidas ou ajustes necessários

- [x] 3. Continuar dynamodb-internals.md — Seções 5-8
  - [x] 3.1 Escrever Seção 5: RequestRouter e GlobalAdmissionControl (GAC)
    - Mostrar fluxo completo PutItem (AuthN → AuthZ → GAC → lookup → roteamento → WritePipeline)
    - Explicar cache local do PartitionMap no RequestRouter
    - Explicar padrão Chain of Responsibility no API Gateway
    - Explicar mecanismo de token buckets (central + local, burst capacity 300s)
    - Mostrar cálculo RCU/WCU (1 RCU ≤4KB ConsistentRead, 0.5 RCU Eventually, 1 WCU ≤1KB)
    - Incluir diagrama de sequência PutItem completo
    - Explicar diferença de roteamento writes/ConsistentReads vs EventuallyConsistentReads
    - _Requisitos: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7_

  - [x] 3.2 Escrever Seção 6: WritePipeline — Multi-Paxos e Quorum WAL Commit
    - Explicar protocolo Multi-Paxos com analogia (quorum, 2/3, falha de réplica)
    - Mostrar fluxo write completo (WAL entry + LSN → envio paralelo → quorum → B-Tree → confirmação)
    - Explicar padrão Command (GoF) aplicado ao WritePipeline
    - Mostrar padrão Adapter/Facade do StorageNodeAdapter (Java → gRPC)
    - Mostrar padrão Abstract Factory do StorageNodeAdapterFactory
    - Explicar comportamento quando quorum não é atingido
    - Explicar garantia de ordenação total via LSN
    - _Requisitos: 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.7_

  - [x] 3.3 Escrever Seção 7: ReadPipeline — Consistência Forte e Eventual
    - Explicar diferença ConsistentRead (linearizável, líder) vs EventuallyConsistentRead (qualquer réplica, stale)
    - Mostrar verificação de lease pelo líder antes de servir ConsistentRead
    - Explicar read-committed isolation
    - Mostrar suporte a ProjectionExpression
    - Incluir exemplo concreto mostrando quando resultados podem diferir
    - _Requisitos: 7.1, 7.2, 7.3, 7.4, 7.5_

  - [x] 3.4 Escrever Seção 8: LeaderElectionService e Lease Management
    - Explicar problema de split-brain e como lease previne
    - Mostrar mecanismo de lease (duração 10s, renovação, fencing)
    - Mostrar padrão Observer aplicado ao LeaderElectionService
    - Explicar priorização de candidatos por LSN committed
    - Mostrar comportamento quando todas réplicas ficam irresponsivas
    - _Requisitos: 8.1, 8.2, 8.3, 8.4, 8.5_

- [x] 4. Checkpoint — Validar seções 5-8
  - Revisar fluxos de write/read e eleição de líder
  - Verificar que todos os requisitos 5-8 foram cobertos
  - Perguntar ao usuário se há dúvidas ou ajustes necessários

- [x] 5. Continuar dynamodb-internals.md — Seções 9-12
  - [x] 5.1 Escrever Seção 9: Storage Engine C++ — WAL, B-Tree e Crash Recovery
    - Explicar arquitetura Storage Engine C++ e responsabilidades dos componentes
    - Mostrar formato entrada WAL em disco (header + payload Protobuf + CRC32)
    - Explicar protocolo Write-Ahead (WAL fsync ANTES de B-Tree)
    - Mostrar fluxo crash recovery (checkpoint.meta → btree.db → replay WAL)
    - Explicar sistema de páginas (PageFile 4096 bytes, header, FreeList, CRC32)
    - Explicar BufferPool (cache LRU, dirty tracking, flushAll, coalescência)
    - Mostrar fluxo checkpoint (flushAll → fsync → checkpoint.meta → truncate WAL)
    - Explicar criptografia AES-256-GCM (formato IV + ciphertext + tag, chave env var)
    - _Requisitos: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.7, 9.8_

  - [x] 5.2 Escrever Seção 10: Contrato gRPC — Java ↔ C++ (storage_node.proto)
    - Mostrar arquivo storage_node.proto completo com 8 RPCs
    - Explicar mapeamento tipos Java → Protobuf
    - Explicar decisão de usar string para AttributeValue.value
    - Mostrar GrpcStorageNodeAdapter Java (ManagedChannel, conversores, deadline 5s)
    - Mostrar mapeamento erros C++ → gRPC → Java
    - Mostrar lançamento container via finch com variáveis de ambiente
    - _Requisitos: 10.1, 10.2, 10.3, 10.4, 10.5, 10.6_

  - [x] 5.3 Escrever Seção 11: Índices Secundários — LSI e GSI
    - Explicar diferença fundamental LSI vs GSI (síncrono/assíncrono, consistência)
    - Mostrar como IndexManager atualiza LSI sincronamente
    - Mostrar como CDCPipeline propaga mudanças para GSI via Observer
    - Explicar tipos de projeção (KEYS_ONLY, INCLUDE, ALL)
    - Mostrar limites (5 LSIs, 20 GSIs, 10GB item collection)
    - Incluir exemplo concreto (tabela pedidos com LSI por data, GSI por status)
    - _Requisitos: 11.1, 11.2, 11.3, 11.4, 11.5, 11.6_

  - [x] 5.4 Escrever Seção 12: CDCPipeline e DynamoDB Streams
    - Explicar padrão Observer aplicado ao CDCPipeline
    - Mostrar estrutura StreamRecord (sequenceNumber, eventType, chave, imagens, timestamp)
    - Explicar StreamViewTypes (KEYS_ONLY, NEW_IMAGE, OLD_IMAGE, NEW_AND_OLD_IMAGES)
    - Mostrar ciclo de vida shard (criação, split, lineage)
    - Mostrar como consumir stream (describeStream → getShardIterator → getRecords)
    - Explicar retenção 24h e implicações
    - _Requisitos: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6_

- [x] 6. Checkpoint — Validar seções 9-12
  - Revisar explicações de Storage Engine e integração Java/C++
  - Verificar que todos os requisitos 9-12 foram cobertos
  - Perguntar ao usuário se há dúvidas ou ajustes necessários

- [x] 7. Finalizar dynamodb-internals.md — Seções 13-16
  - [x] 7.1 Escrever Seção 13: AutoAdmin — Auto-Split, Healing e Log Replicas
    - Explicar padrão Template Method aplicado ao AutoAdmin
    - Explicar padrão Strategy para algoritmos de split (SizeBased, ThroughputBased)
    - Mostrar fluxo partition split (snapshot → copy → cutover → cleanup)
    - Explicar conceito LogReplica (WAL-only, recuperação rápida de quórum)
    - Mostrar fluxo healing (detecção → lançamento container → bootstrap → promoção)
    - Explicar cooldown entre splits (5 min)
    - _Requisitos: 13.1, 13.2, 13.3, 13.4, 13.5, 13.6_

  - [x] 7.2 Escrever Seção 14: TransactionCoordinator — Transações Multi-Item
    - Explicar protocolo prepare/commit com timestamp ordering
    - Mostrar limites (100 itens, 4MB) e justificativa
    - Mostrar padrão Command aplicado ao TransactionCoordinator
    - Incluir exemplo concreto TransactWriteItems (transferência saldo)
    - Explicar TransactionCanceledException (motivos, quando lançado, reação)
    - _Requisitos: 14.1, 14.2, 14.3, 14.4, 14.5_

  - [x] 7.3 Escrever Seção 15: Padrões GoF Aplicados — Visão Consolidada
    - Criar tabela consolidada com todos os 9 padrões GoF
    - Para cada padrão: componente, problema resolvido, trecho de código
    - Explicar por que cada padrão foi escolhido vs alternativas simples
    - Mostrar como padrões interagem (ex: Observer notifica componentes com Strategy)
    - _Requisitos: 15.1, 15.2, 15.3, 15.4_

  - [x] 7.4 Escrever Seção 16: Property-Based Testing com jqwik e RapidCheck
    - Explicar conceito property-based testing e valor para sistemas distribuídos
    - Listar propriedades testadas em Java (jqwik) — 8 round-trips
    - Listar propriedades testadas em C++ (RapidCheck) — 15 propriedades
    - Mostrar exemplo completo teste jqwik (Java) e RapidCheck (C++)
    - Explicar importância de round-trip para parsers/serializers
    - _Requisitos: 16.1, 16.2, 16.3, 16.4, 16.5_

- [x] 8. Criar dynamodb-extension-guide.md
  - [x] 8.1 Criar arquivo dynamodb-extension-guide.md com estrutura base
    - Criar arquivo com cabeçalho
    - Adicionar introdução explicando propósito do guia
    - _Requisitos: 18.1, 18.2, 18.3, 18.4, 18.5_

  - [x] 8.2 Escrever seção: Como adicionar novo tipo de operação de item
    - Mostrar o que atualizar no Java (ItemOperationService, RequestRouter)
    - Mostrar o que atualizar no proto (storage_node.proto)
    - Mostrar o que atualizar no C++ (StorageNodeServiceImpl)
    - Incluir exemplo completo passo a passo
    - _Requisitos: 18.1_

  - [x] 8.3 Escrever seção: Como implementar StorageNodeAdapter alternativo
    - Explicar padrão Abstract Factory aplicado
    - Mostrar interface StorageNodeAdapter a implementar
    - Mostrar como registrar na StorageNodeAdapterFactory
    - Incluir exemplo MockStorageNodeAdapter
    - _Requisitos: 18.2_

  - [x] 8.4 Escrever seção: Como adicionar algoritmo de split ao AutoAdmin
    - Explicar padrão Strategy aplicado
    - Mostrar interface SplitStrategy a implementar
    - Mostrar como registrar no AutoAdmin
    - Incluir exemplo CustomSplitStrategy
    - _Requisitos: 18.3_

  - [x] 8.5 Escrever seção: Como adicionar novo repositório
    - Mostrar padrão interface + InMemory implementation
    - Listar convenções de nomenclatura
    - Incluir exemplo completo CustomRepository
    - _Requisitos: 18.4_

  - [x] 8.6 Escrever seção: Pontos de extensão do sistema
    - Listar todos os pontos de extensão com descrição
    - StorageNodeAdapterFactory, SplitStrategy, CDCConsumer, PartitionMapObserver, LeaderChangeObserver
    - Explicar quando usar cada ponto de extensão
    - _Requisitos: 18.5_

- [x] 9. Criar dynamodb-glossary.md
  - [x] 9.1 Criar arquivo dynamodb-glossary.md com estrutura alfabética
    - Criar arquivo com cabeçalho
    - Adicionar introdução explicando propósito do glossário
    - Estruturar em ordem alfabética
    - _Requisitos: Glossário do requirements.md_

  - [x] 9.2 Adicionar entradas do glossário — A-G
    - AutoAdmin, BufferPool, CDC, Control Plane, finch, GAC, GoF, gRPC, GSI
    - Cada entrada com definição técnica concisa
    - Referências cruzadas quando relevante
    - _Requisitos: Glossário do requirements.md_

  - [x] 9.3 Adicionar entradas do glossário — I-P
    - Item, Leader, Lease, LogReplica, LSI, LSN, MetadataService, Multi-Paxos, PageFile, Partition, PartitionMap, Protobuf
    - Cada entrada com definição técnica concisa
    - Referências cruzadas quando relevante
    - _Requisitos: Glossário do requirements.md_

  - [x] 9.4 Adicionar entradas do glossário — R-W
    - ReplicationGroup, Storage Engine, Table, TokenBucket, WAL
    - Cada entrada com definição técnica concisa
    - Referências cruzadas quando relevante
    - _Requisitos: Glossário do requirements.md_

- [x] 10. Escrever Seção 17 em dynamodb-internals.md: Containerização com finch
  - [x] 10.1 Escrever seção completa sobre containerização
    - Mostrar Dockerfile.storage-node com multi-stage build
    - Mostrar comandos finch build e finch run com variáveis de ambiente
    - Explicar como StorageNodeManager lança containers via com.mycloud.compute
    - Mostrar ciclo de vida storage node (lançamento → registro → health checks → substituição)
    - Explicar por que finch é usado em vez de docker
    - _Requisitos: 17.1, 17.2, 17.3, 17.4, 17.5_

- [x] 11. Checkpoint final — Revisão completa da documentação
  - Revisar consistência entre os três documentos
  - Verificar que todos os 18 requisitos foram cobertos
  - Validar que o estilo progressivo foi mantido
  - Verificar referências cruzadas entre documentos
  - Perguntar ao usuário se há ajustes finais necessários

## Notas

- Toda documentação deve ser escrita em Português (pt-BR)
- Seguir o estilo progressivo de docs/vpc/ (cada seção assume leitura das anteriores)
- Usar analogias e metáforas antes de apresentar código técnico
- Incluir trechos de código reais com comentários explicativos
- Manter tom didático e acessível sem perder rigor técnico
- Checkpoints permitem validação incremental com o usuário
- Referências a requisitos garantem rastreabilidade completa
