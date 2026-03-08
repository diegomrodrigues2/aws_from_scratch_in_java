# Subsistema Replicação e Consenso

## 1. Visão Geral

O subsistema de Replicação do *My Own AWS — Cloud Foundation Framework* é responsável por propagar escritas de dados para múltiplos nós de réplica, garantindo durabilidade e tolerância a falhas em um ambiente distribuído. Ele reside no pacote `com.mycloud.distributed.replication`.

As responsabilidades principais são:

- **Replicação por quórum** (REQ 11.1, 11.3) — `QuorumStrategy` confirma uma escrita somente quando ⌊N/2⌋ + 1 réplicas respondem com sucesso.
- **Replicação primário-backup** (REQ 11.2) — `PrimaryBackupStrategy` processa a escrita de forma síncrona no nó primário e propaga de forma assíncrona para os backups.
- **Tolerância a timeout** (REQ 11.4) — `QuorumStrategy` lança `ReplicationException` se o quórum não for atingido dentro do tempo configurado.
- **Eleição de novo primário** (REQ 11.5) — `PrimaryBackupStrategy` promove o primeiro backup disponível quando o primário original falha.
- **Troca de estratégia em tempo de execução** (REQ 11.6, 14.1) — `ReplicationManager` aplica o padrão Strategy, permitindo substituir a estratégia de replicação sem alterar o código consumidor.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class ReplicationStrategy {
        <<interface>>
        +replicate(data, replicas) WriteResult
    }

    class ReplicaNode {
        <<final>>
        -String nodeId
        -String host
        -int port
        -boolean isPrimary
        -Function~byte[], Boolean~ writeHandler
        +ReplicaNode(nodeId, host, port, isPrimary)
        +ReplicaNode(nodeId, host, port, isPrimary, writeHandler)
        +write(data) boolean
        +withPrimary(primary) ReplicaNode
        +getNodeId() String
        +getHost() String
        +getPort() int
        +isPrimary() boolean
    }

    class WriteResult {
        <<record>>
        +boolean success
        +int confirmations
        +int required
    }

    class ReplicationException {
        +ReplicationException(message)
        +ReplicationException(message, cause)
    }

    class QuorumStrategy {
        -long timeoutMs
        +QuorumStrategy(timeoutMs)
        +replicate(data, replicas) WriteResult
        +getTimeoutMs() long
    }

    class PrimaryBackupStrategy {
        +PrimaryBackupStrategy()
        +replicate(data, replicas) WriteResult
        +shutdown()
    }

    class ReplicationManager {
        -ReplicationStrategy strategy
        -List~ReplicaNode~ replicas
        +ReplicationManager(strategy, replicas)
        +setStrategy(strategy)
        +write(data) WriteResult
        +getReplicas() List~ReplicaNode~
        +getStrategy() ReplicationStrategy
    }

    ReplicationStrategy <|.. QuorumStrategy : implementa
    ReplicationStrategy <|.. PrimaryBackupStrategy : implementa
    ReplicationManager --> ReplicationStrategy : delega
    ReplicationManager --> ReplicaNode : mantém lista
    QuorumStrategy ..> ReplicaNode : contata
    PrimaryBackupStrategy ..> ReplicaNode : contata
    QuorumStrategy ..> WriteResult : retorna
    PrimaryBackupStrategy ..> WriteResult : retorna
    QuorumStrategy ..> ReplicationException : lança
    PrimaryBackupStrategy ..> ReplicationException : lança
```

- `ReplicaNode` é imutável. O método `withPrimary(boolean)` retorna uma nova instância com o campo `isPrimary` alterado, sem modificar o objeto original.
- `WriteResult` é um `record` Java; seus campos `confirmations` e `required` permitem ao chamador inspecionar o resultado detalhado da operação.
- `ReplicationManager` armazena uma cópia defensiva da lista de réplicas recebida no construtor e expõe apenas uma visão não-modificável via `getReplicas()`.
- `ReplicationException` é uma exceção verificada (*checked*), forçando o tratamento explícito de falhas de replicação.

---

## 3. Estratégia de Replicação

O padrão Strategy (REQ 14.1) desacopla o algoritmo de replicação do gerenciador. `ReplicationManager` conhece apenas a interface `ReplicationStrategy`, podendo operar com qualquer implementação sem alteração de código.

```mermaid
flowchart TD
    Client([Código consumidor]) --> RM[ReplicationManager.write]
    RM --> Strategy{Estratégia atual}
    Strategy -- QuorumStrategy --> QS[Contata todas as réplicas\nconcorrentemente]
    Strategy -- PrimaryBackupStrategy --> PBS[Escreve no primário\nsincronamente]
    QS --> QR{Quórum\natingido?}
    QR -- Sim --> OK1[WriteResult success=true]
    QR -- Não --> EX1[ReplicationException]
    PBS --> PF{Primário\nbem-sucedido?}
    PF -- Sim --> Async[Propaga para backups\nassincronamente]
    Async --> OK2[WriteResult success=true]
    PF -- Não --> Elect[Elege novo primário]
    Elect --> NP{Novo primário\nbem-sucedido?}
    NP -- Sim --> OK3[WriteResult success=true]
    NP -- Não --> EX2[ReplicationException]
```

**Regras de validação do `ReplicationManager`:**

| Situação | Exceção lançada |
|---|---|
| `strategy` nulo no construtor | `NullPointerException` |
| `replicas` nulo no construtor | `NullPointerException` |
| `replicas` vazio no construtor | `IllegalArgumentException` |
| `strategy` nulo em `setStrategy` | `NullPointerException` |
| `data` nulo em `write` | `NullPointerException` |

---

## 4. QuorumStrategy

### 4.1 Cálculo do Quórum (REQ 11.1, 11.3)

Para `N` réplicas, o quórum mínimo é `Q = ⌊N/2⌋ + 1`. A escrita é confirmada assim que `Q` réplicas respondem com sucesso, independentemente das demais.

```mermaid
flowchart TD
    Start([replicate data, replicas]) --> Calc["Q = ⌊N/2⌋ + 1"]
    Calc --> Submit[Submete escrita para\ntodas as N réplicas\nconcorrentemente]
    Submit --> Wait{Aguarda confirmações\naté timeout}
    Wait --> Enough{confirmações ≥ Q?}
    Enough -- Sim --> Return["WriteResult(true, confirmações, Q)"]
    Enough -- Não --> Throw["ReplicationException:\n'Quorum not reached: got X/N confirmations,\nrequired Q within Tms'"]
```

**Tabela de casos:**

| N (réplicas) | Q (quórum) | Confirmações obtidas | Resultado |
|---|---|---|---|
| 1 | 1 | 1 | `success=true` |
| 3 | 2 | 3 | `success=true` |
| 3 | 2 | 2 | `success=true` |
| 3 | 2 | 1 | `ReplicationException` |
| 5 | 3 | 3 | `success=true` |
| 5 | 3 | 2 | `ReplicationException` |

### 4.2 Tolerância a Falhas e Timeout (REQ 11.4)

Falhas individuais de réplicas são toleradas: enquanto o quórum ainda for atingível, a estratégia continua aguardando confirmações. O timeout é configurado no construtor (`timeoutMs` deve ser positivo). Se o quórum não for atingido dentro do prazo, `ReplicationException` é lançada com a mensagem detalhada.

```mermaid
sequenceDiagram
    participant QS as QuorumStrategy
    participant R1 as Réplica 1
    participant R2 as Réplica 2
    participant R3 as Réplica 3

    QS->>R1: write(data) [async]
    QS->>R2: write(data) [async]
    QS->>R3: write(data) [async]

    R1-->>QS: true (confirmação 1)
    R3-->>QS: true (confirmação 2 = quórum atingido)
    Note over QS: Retorna WriteResult(true, 2, 2)\nsem aguardar R2

    Note over R2: falha ou lento — ignorado
```

**Comportamentos importantes:**
- O `ExecutorService` interno contata todas as réplicas em paralelo.
- A estratégia retorna assim que o quórum é atingido, sem aguardar as réplicas restantes.
- Em caso de `InterruptedException`, a flag de interrupção da thread é restaurada e `ReplicationException` é lançada.

---

## 5. PrimaryBackupStrategy

### 5.1 Escrita no Primário e Propagação Assíncrona (REQ 11.2)

O nó primário processa a escrita de forma síncrona. Somente após a confirmação do primário os backups recebem os dados de forma assíncrona (*fire-and-forget*). Falhas nos backups são silenciosamente toleradas.

```mermaid
sequenceDiagram
    participant PBS as PrimaryBackupStrategy
    participant P as Primário
    participant B1 as Backup 1
    participant B2 as Backup 2

    PBS->>P: write(data) [síncrono]
    P-->>PBS: true

    PBS->>B1: write(data) [assíncrono]
    PBS->>B2: write(data) [assíncrono]
    Note over PBS: Retorna WriteResult(true, 1, 1)\nimediatamente após o primário confirmar

    B1-->>PBS: true (ignorado)
    B2-->>PBS: false (ignorado silenciosamente)
```

### 5.2 Eleição de Novo Primário (REQ 11.5)

Quando o primário falha, `PrimaryBackupStrategy` realiza uma eleição *lazy*: o primeiro nó da lista cujo `nodeId` difere do primário falho é promovido via `withPrimary(true)`, enquanto o primário falho é rebaixado via `withPrimary(false)`.

```mermaid
flowchart TD
    Start([replicate data, replicas]) --> FindPrimary{Encontra nó\ncom isPrimary=true}
    FindPrimary -- Não encontrado --> EX1[ReplicationException:\nsem primário]
    FindPrimary -- Encontrado --> WritePrimary[primary.write(data)]
    WritePrimary --> PrimaryOK{Sucesso?}
    PrimaryOK -- Sim --> AsyncBackups[Propaga para backups\nassincronamente]
    AsyncBackups --> Return["WriteResult(true, 1, 1)"]
    PrimaryOK -- Não --> FindBackup{Existe backup\ndisponível?}
    FindBackup -- Não --> EX2[ReplicationException:\nsem backup disponível]
    FindBackup -- Sim --> Elect["Promove backup:\nwithPrimary(true)\nRebaixa falho:\nwithPrimary(false)"]
    Elect --> WriteNew[novosPrimario.write(data)]
    WriteNew --> NewOK{Sucesso?}
    NewOK -- Sim --> Return2["WriteResult(true, 1, 1)"]
    NewOK -- Não --> EX3[ReplicationException:\nnovo primário também falhou]
```

**Casos de erro:**

| Situação | Exceção lançada |
|---|---|
| Lista de réplicas vazia | `ReplicationException` |
| Nenhum nó com `isPrimary=true` | `ReplicationException` |
| Primário falha e não há backup | `ReplicationException` |
| Primário falha e novo primário eleito também falha | `ReplicationException` |

O método `shutdown()` encerra o `CachedThreadPool` interno, liberando os recursos de threads utilizados para a propagação assíncrona.

---

## 6. ReplicationManager

`ReplicationManager` é o ponto de entrada do subsistema. Ele implementa o padrão Strategy (REQ 14.1), delegando toda a lógica de replicação à estratégia configurada e permitindo a troca em tempo de execução via `setStrategy` (REQ 11.6).

```mermaid
sequenceDiagram
    participant Client as Código consumidor
    participant RM as ReplicationManager
    participant S1 as QuorumStrategy
    participant S2 as PrimaryBackupStrategy

    Client->>RM: write(data)
    RM->>S1: replicate(data, replicas)
    S1-->>RM: WriteResult(true, ...)
    RM-->>Client: WriteResult(true, ...)

    Client->>RM: setStrategy(PrimaryBackupStrategy)
    Note over RM: Estratégia substituída sem\nalteração no código consumidor

    Client->>RM: write(data)
    RM->>S2: replicate(data, replicas)
    S2-->>RM: WriteResult(true, ...)
    RM-->>Client: WriteResult(true, ...)
```

**Contrato da API:**

| Método | Comportamento |
|---|---|
| `ReplicationManager(strategy, replicas)` | Armazena cópia defensiva de `replicas`; valida nulos e lista vazia |
| `setStrategy(strategy)` | Substitui a estratégia atual; lança `NullPointerException` se nulo |
| `write(data)` | Delega a `strategy.replicate(data, replicas)`; lança `NullPointerException` se `data` nulo |
| `getReplicas()` | Retorna `List.copyOf` — visão não-modificável da lista interna |
| `getStrategy()` | Retorna a estratégia atualmente configurada |

---

## 7. Propriedades de Corretude

### 7.1 Quórum como Maioria Absoluta (REQ 11.1, 11.3)

**Propriedade formal:** para todo conjunto de `N` réplicas e quórum `Q = ⌊N/2⌋ + 1`,

```
confirmações >= Q  →  WriteResult.success == true
confirmações < Q   →  ReplicationException lançada
```

Essa propriedade garante que qualquer dois quóruns de um mesmo conjunto de `N` nós se intersectam em pelo menos um nó, assegurando consistência entre escritas consecutivas.

### 7.2 Eleição Determinística de Primário (REQ 11.5)

**Propriedade formal:** após falha do primário, se existir pelo menos um backup disponível,

```
novosPrimario.nodeId != primarioFalho.nodeId
novosPrimario.isPrimary() == true
primarioFalho.isPrimary() == false
```

A eleição é determinística: sempre o primeiro nó elegível na lista é promovido, garantindo comportamento previsível e testável.

### 7.3 Isolamento da Estratégia (REQ 11.6, 14.1)

**Propriedade formal:** após `setStrategy(s2)`,

```
manager.getStrategy() == s2
manager.write(data)  →  s2.replicate(data, replicas)
```

A troca de estratégia não afeta a lista de réplicas nem o estado externo do gerenciador. O código consumidor não precisa ser alterado para operar com a nova estratégia.

---

## 8. Testes

| Classe de teste | O que valida |
|---|---|
| `ReplicationManagerTest.quorum_writeSucceeds_whenMajorityConfirms` | 3 nós todos bem-sucedidos; quórum=2 é atingido e `WriteResult.success` é `true` (REQ 11.1, 11.3). |
| `ReplicationManagerTest.quorum_writeSucceeds_withExactlyQuorumConfirmations` | 5 nós, 3 confirmam e 2 falham; quórum=3 é atingido exatamente (REQ 11.1, 11.3). |
| `ReplicationManagerTest.quorum_throwsReplicationException_whenQuorumNotReachedWithinTimeout` | 3 nós, apenas 1 confirma; `ReplicationException` é lançada por quórum insuficiente (REQ 11.4). |
| `ReplicationManagerTest.quorum_throwsReplicationException_whenAllNodesFail` | Todos os 3 nós falham; `ReplicationException` é lançada (REQ 11.4). |
| `ReplicationManagerTest.quorum_throwsReplicationException_whenNodesAreSlowerThanTimeout` | Nós dormem 500 ms com timeout de 50 ms; `ReplicationException` é lançada por expiração do prazo (REQ 11.4). |
| `ReplicationManagerTest.primaryBackup_writeSucceeds_primaryProcessesSynchronously` | Confirmações do primário são contadas de forma síncrona antes do retorno (REQ 11.2). |
| `ReplicationManagerTest.primaryBackup_backupsReceiveDataAsynchronously` | `CountDownLatch` verifica que ambos os backups recebem os dados de forma assíncrona (REQ 11.2). |
| `ReplicationManagerTest.primaryBackup_writeSucceeds_withSinglePrimaryNode` | Único nó primário sem backups; escrita bem-sucedida (REQ 11.2). |
| `ReplicationManagerTest.primaryBackup_electsNewPrimary_whenOriginalPrimaryFails` | Primário falha; primeiro backup é promovido e escrita é concluída com sucesso (REQ 11.5). |
| `ReplicationManagerTest.primaryBackup_throwsReplicationException_whenAllNodesFail` | Todos os nós falham; `ReplicationException` é lançada (REQ 11.5). |
| `ReplicationManagerTest.primaryBackup_throwsReplicationException_whenNoPrimaryAndNoBackupAvailable` | Único nó falha; `ReplicationException` é lançada por ausência de backup (REQ 11.5). |
| `ReplicationManagerTest.setStrategy_switchesFromQuorumToPrimaryBackup` | `assertInstanceOf` confirma nova estratégia após troca; escrita bem-sucedida (REQ 11.6). |
| `ReplicationManagerTest.setStrategy_switchesFromPrimaryBackupToQuorum` | Troca inversa de `PrimaryBackupStrategy` para `QuorumStrategy` (REQ 11.6). |
| `ReplicationManagerTest.setStrategy_throwsNullPointerException_whenStrategyIsNull` | `setStrategy(null)` lança `NullPointerException` (REQ 11.6). |
| `ReplicationManagerTest.setStrategy_newStrategyIsUsedForSubsequentWrites` | Quórum falha; troca para `PrimaryBackupStrategy`; escrita subsequente bem-sucedida (REQ 11.6). |
| `ReplicationManagerTest.constructor_throwsNullPointerException_whenStrategyIsNull` | Construtor com `strategy=null` lança `NullPointerException`. |
| `ReplicationManagerTest.constructor_throwsNullPointerException_whenReplicasIsNull` | Construtor com `replicas=null` lança `NullPointerException`. |
| `ReplicationManagerTest.constructor_throwsIllegalArgumentException_whenReplicasIsEmpty` | Construtor com lista vazia lança `IllegalArgumentException`. |
