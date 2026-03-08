# Internals do Módulo Compute — `com.mycloud.compute`

> **Documento progressivo**: cada seção assume que o leitor leu as anteriores.
> Escrito em Português (pt-BR). Exemplos de código extraídos da implementação real.

---

## Seção 1: Por que Compute? O Problema da Orquestração Multi-Tenant

### O problema

Imagine um data center com dezenas de servidores físicos potentes, compartilhados por centenas de clientes diferentes. Cada cliente precisa de suas próprias máquinas virtuais — com seus próprios recursos de CPU e memória, seu próprio sistema operacional, seu próprio endereço de rede — sem que nenhum deles consiga interferir nos recursos dos outros.

Esse é o problema central que o módulo `com.mycloud.compute` resolve: **orquestração de instâncias de computação virtualizada sobre infraestrutura física compartilhada para múltiplos tenants**.

Não basta apenas criar uma VM. É preciso:

- **Validar** se o pedido é legítimo e não duplicado
- **Decidir** em qual servidor físico a instância vai rodar
- **Alocar** recursos de rede (IP, MAC) via módulo VPC
- **Provisionar** a VM no host escolhido
- **Monitorar** se a instância continua saudável
- **Liberar** todos os recursos quando a instância for encerrada

Cada uma dessas etapas envolve múltiplos componentes, decisões distribuídas e possibilidade de falha. O módulo Compute orquestra tudo isso de forma confiável e consistente.

### A analogia do hotel

Para entender o sistema, pense em um **hotel de luxo**:

- O **prédio** é a infraestrutura física compartilhada — servidores, memória, disco, rede.
- Cada **quarto** é uma instância de computação — um espaço privado e isolado para um hóspede (tenant).
- A **recepção** é o `ComputeAPI` — o balcão onde os hóspedes fazem pedidos.
- O **departamento de reservas** é o `AdmissionService` — verifica se o pedido é válido, se o hóspede tem crédito, e se não é uma reserva duplicada.
- O **gerente de alocação de quartos** é o `PlacementService` — decide em qual andar e qual quarto o hóspede vai ficar, baseado na disponibilidade e nas preferências.
- O **gerente geral** é o `Orchestrator` — coordena todo o processo de check-in, do pedido até a entrega da chave.
- O **zelador de cada andar** é o `HostAgent` — executa fisicamente o que o gerente mandou: prepara o quarto, verifica se está pronto, reporta problemas.

Quando um hóspede faz check-in:
1. A recepção recebe o pedido
2. O departamento de reservas valida e registra
3. O gerente de alocação escolhe o quarto
4. O gerente geral coordena a preparação
5. O zelador prepara o quarto fisicamente
6. A chave é entregue ao hóspede

Quando o hóspede faz check-out, o processo inverso acontece: o zelador limpa o quarto, os recursos são liberados, e o quarto fica disponível para o próximo hóspede.

### O conceito de instância

Uma **instância** é a unidade fundamental de computação virtualizada no sistema. Ela é análoga a uma EC2 instance da AWS: um ambiente de execução isolado com recursos dedicados de CPU, memória, armazenamento e rede.

Do ponto de vista do tenant, uma instância é uma máquina virtual com:
- Um **tipo** que define seus recursos (`t3.micro`, `m5.large`, etc.)
- Uma **imagem** que define seu sistema operacional (`ami-ubuntu-22`, `ami-amazon-linux-2`, etc.)
- Uma **interface de rede** com IP privado e MAC address únicos
- Um **ciclo de vida** bem definido: `PENDING → RUNNING → STOPPED → TERMINATED`

Do ponto de vista do sistema, uma instância é representada pelo `InstanceAggregate` — o Aggregate Root (DDD) que encapsula todo o estado e garante que todas as mutações passem por ele:

```java
// InstanceAggregate.java — Aggregate Root (DDD)
// Construído exclusivamente via InstanceAggregateBuilder
public final class InstanceAggregate {

    private final InstanceId instanceId;      // "i-a1b2c3d4..." — identificador único
    private final String accountId;           // "tenant-xyz" — quem é o dono
    private final String region;              // "us-east-1" — onde está provisionada
    private final String availabilityZone;    // "us-east-1a" — domínio de falha
    private InstanceState state;              // PENDING, RUNNING, STOPPED, TERMINATED...
    private final ComputeComponent compute;   // vCPUs, memória, tipo de instância
    private final NetworkComponent network;   // ENIs, interface primária
    private final StorageComponent storage;   // volumes, block device mappings
    private final ContextComponent context;   // metadados, userData
    private final Map<String, String> tags;   // "Name" → "web-server"
    private final long createdAt;             // timestamp de criação
}
```

O `InstanceId` é um **value object** imutável com prefixo `i-` seguido de um UUID sem hífens:

```java
// InstanceId.java — value object imutável
public final class InstanceId {

    /** Gera um novo ID único: "i-a1b2c3d4e5f6..." */
    public static InstanceId generate() {
        return new InstanceId("i-" + UUID.randomUUID().toString().replace("-", ""));
    }

    /** Reconstrói a partir de uma string existente — valida o prefixo "i-" */
    public static InstanceId of(String value) {
        if (!value.startsWith("i-")) {
            throw new IllegalArgumentException("InstanceId must start with 'i-': " + value);
        }
        return new InstanceId(value);
    }
}
```

### O serviço EC2-like

O módulo implementa um subconjunto das operações da API EC2 da AWS, exposto pela `ComputeAPI`:

| Operação | Equivalente AWS | O que faz |
|----------|----------------|-----------|
| `RunInstances` | `ec2:RunInstances` | Lança uma ou mais instâncias |
| `StopInstances` | `ec2:StopInstances` | Para instâncias (preserva disco) |
| `StartInstances` | `ec2:StartInstances` | Reinicia instâncias paradas |
| `RebootInstances` | `ec2:RebootInstances` | Reinicia instâncias em execução |
| `TerminateInstances` | `ec2:TerminateInstances` | Encerra e destrói instâncias |
| `DescribeInstances` | `ec2:DescribeInstances` | Lista instâncias com filtros |
| `DescribeInstanceStatus` | `ec2:DescribeInstanceStatus` | Consulta saúde das instâncias |

As rotas HTTP são registradas automaticamente pelo `ComputeServiceFactory`:

```
POST /compute/RunInstances
POST /compute/StopInstances
POST /compute/StartInstances
POST /compute/RebootInstances
POST /compute/TerminateInstances
GET  /compute/DescribeInstances
GET  /compute/DescribeInstanceStatus
```

### Integração com o módulo VPC

Uma instância sem rede não serve para nada. O módulo Compute precisa alocar endereços IP, MAC addresses e interfaces de rede — mas não quer depender dos detalhes internos do módulo VPC.

A solução é o padrão **Adapter** (GoF): a interface `NetworkProvider` define o contrato que o Compute precisa, e o `VpcNetworkProvider` implementa esse contrato traduzindo entre os dois modelos de domínio.

```java
// NetworkProvider.java — interface que o Compute enxerga
// Requisito 1.6: desacopla Compute do VPC via Adapter Pattern
public interface NetworkProvider {

    /** Cria uma interface de rede na subnet e retorna como ENI */
    ENI createAttachment(String subnetId, List<String> securityGroupIds, boolean isPrimary);

    /** Associa uma interface existente a uma instância */
    ENI attachToWorkload(String attachmentId, String workloadId);

    /** Libera todas as interfaces de uma instância (chamado no terminate) */
    void releaseWorkloadAttachments(String workloadId);

    // ... outros métodos
}
```

O `VpcNetworkProvider` implementa essa interface traduzindo o `Attachment` (entidade rica do VPC) para o `ENI` (contrato simples do Compute):

```java
// VpcNetworkProvider.java — padrão Adapter: Attachment (VPC) → ENI (Compute)
private ENI toENI(Attachment attachment) {
    return new ENI(
        attachment.attachmentId(),   // eniId
        attachment.workloadId(),     // instanceId
        attachment.subnetId(),       // subnetId
        attachment.virtualNetworkId(), // vpcId
        attachment.availabilityZone(), // az
        attachment.privateIpAddress(), // IP privado alocado pelo VPC
        null,                        // publicIpAddress — não gerenciado pelo VPC
        attachment.macAddress(),     // MAC gerado automaticamente
        attachment.securityGroupIds(), // security groups associados
        attachment.isPrimary(),      // true se é a interface principal
        attachment.createdAt()       // timestamp
    );
}
```

Essa separação tem uma consequência importante: o módulo Compute **nunca importa classes internas do VPC** (como `VirtualNetwork`, `Subnet`, `RouteDomain`). Ele só conhece a interface `NetworkProvider` e o record `ENI`. Se o módulo VPC mudar sua implementação interna, o Compute não precisa ser alterado — apenas o `VpcNetworkProvider` precisa ser atualizado.

```mermaid
graph LR
    subgraph Compute["Módulo Compute"]
        OR[Orchestrator]
        NP[NetworkProvider<br/>interface]
    end

    subgraph VPC["Módulo VPC"]
        VP[VpcNetworkProvider<br/>Adapter]
        VS[VpcService]
        AT[Attachment]
    end

    OR -->|"createAttachment()"| NP
    NP -.->|"implementa"| VP
    VP -->|"delega"| VS
    VS -->|"produz"| AT
    VP -->|"toENI(attachment)"| ENI

    style NP fill:#e8f4f8,stroke:#2196F3
    style VP fill:#fff3e0,stroke:#FF9800
```

### Como tudo é montado

O `ComputeServiceFactory` é o ponto de entrada que instancia e conecta todos os componentes. Ele segue o padrão de **composição explícita**: cada dependência é criada e injetada manualmente, sem framework de injeção de dependência.

```java
// ComputeServiceFactory.java — monta o sistema completo
public static ComputeServiceContext create(ComputeServiceConfig config) {

    // 1. Repositórios em memória (ConcurrentHashMap)
    InMemoryInstanceRepository instanceRepo = new InMemoryInstanceRepository();
    // ...

    // 2. Módulo VPC: VpcService + NetworkProvider (Adapter)
    VpcService vpcService = new VpcService(vnRepo, subnetRepo, attachmentRepo, ...);
    NetworkProvider networkProvider = new VpcNetworkProvider(vpcService, attachmentRepo);

    // 3. Máquina de estados + observadores
    InstanceStateMachine stateMachine = new InstanceStateMachine(lifecycleEventRepo);
    stateMachine.addObserver(meteringService); // Observer: mede uso de recursos

    // 4. Serviços de suporte
    AdmissionService admissionService = new AdmissionService(...);
    PlacementService placementService = new PlacementService(hostRepo, lockManager, new SpreadStrategy());

    // 5. Orchestrator: coordena tudo
    Orchestrator orchestrator = new Orchestrator(
        admissionService, placementService, networkProvider, storageService,
        metadataService, stateMachine, instanceRepo, ...);

    // 6. API pública
    ComputeAPI computeAPI = new ComputeAPI(orchestrator, stateMachine, instanceRepo, ...);

    return new ComputeServiceContext(orchestrator, stateMachine, meteringService,
                                     healthMonitor, computeAPI, List.of(), instanceRepo);
}
```

O resultado é um `ComputeServiceContext` — um record imutável que agrupa todos os componentes prontos para uso:

```java
// ComputeServiceContext.java — todos os componentes montados
public record ComputeServiceContext(
    Orchestrator orchestrator,           // coordena provisionamento
    InstanceStateMachine stateMachine,   // gerencia ciclo de vida
    MeteringService meteringService,     // mede uso de recursos
    HealthMonitor healthMonitor,         // detecta instâncias zombie
    ComputeAPI computeAPI,               // API pública (EC2-like)
    List<HostAgent> hostAgents,          // agentes nos hosts físicos
    InstanceRepository instanceRepository // acesso às instâncias
) {}
```

> As seções seguintes detalham cada componente em profundidade, começando pela arquitetura geral e os padrões de projeto utilizados.

---

## Seção 2: Arquitetura Geral — Os Componentes e Seus Papéis

> **Requisitos cobertos:** 1.3, 1.4, 1.5, 1.6

### A metáfora da construtora

Antes de ver código, vamos entender o sistema como uma **construtora** que recebe pedidos de clientes para construir casas (instâncias) em terrenos (hosts físicos) de um condomínio compartilhado.

| Componente | Papel na construtora | Responsabilidade técnica |
|---|---|---|
| **ComputeAPI** | Balcão de atendimento | Recebe pedidos dos clientes, despacha para o Command correto, registra métricas |
| **AdmissionService** | Departamento jurídico | Valida o pedido, verifica autorização, garante que não há contratos duplicados (idempotência) |
| **Orchestrator** | Gerente de obras | Coordena todas as etapas do provisionamento, do pedido até a entrega |
| **PlacementService** | Engenheiro de terrenos | Decide em qual host físico a instância vai rodar, usando filtros e estratégias de pontuação |
| **HostAgent** | Mestre de obras no canteiro | Executa o que o gerente mandou: cria, inicia, para e monitora VMs no host físico |
| **InstanceStateMachine** | Diário de obra | Registra cada mudança de estado da instância, garante que só transições válidas ocorram |

Quando um cliente pede `RunInstances`:

1. O **balcão de atendimento** (`ComputeAPI`) recebe o pedido e cria um `RunInstancesCommand`
2. O **departamento jurídico** (`AdmissionService`) valida, autoriza e registra a intenção
3. O **gerente de obras** (`Orchestrator`) coordena o workflow completo
4. O **engenheiro de terrenos** (`PlacementService`) escolhe o host com capacidade disponível
5. O **mestre de obras** (`HostAgent`) cria a VM e reporta quando ela está rodando
6. O **diário de obra** (`InstanceStateMachine`) registra cada transição: `PENDING → RUNNING`

### Diagrama de alto nível

```mermaid
graph TD
    Client(["Cliente / HTTP"])

    subgraph API["Camada de API"]
        CA["ComputeAPI\n(balcão de atendimento)"]
        CMD["Commands\nRunInstances · Stop · Start\nReboot · Terminate · Describe"]
    end

    subgraph Control["Control Plane"]
        AS["AdmissionService\n(departamento jurídico)"]
        OR["Orchestrator\n(gerente de obras)"]
        PS["PlacementService\n(engenheiro de terrenos)"]
        SM["InstanceStateMachine\n(diário de obra)"]
        LO["LifecycleObserver\n(Observer)"]
    end

    subgraph Data["Data Plane"]
        HA["HostAgent\n(mestre de obras)"]
        RL["ReconciliationLoop\n(Template Method)"]
    end

    subgraph VPC["Módulo VPC"]
        NP["NetworkProvider\n(interface — Adapter)"]
        VP["VpcNetworkProvider\n(implementação)"]
        VS["VpcService"]
    end

    subgraph Repos["Repositórios"]
        IR["InstanceRepository"]
        HR["HostRepository"]
        LR["LifecycleEventRepository"]
    end

    Client -->|"POST /compute/RunInstances"| CA
    CA --> CMD
    CMD -->|"admit()"| AS
    AS -->|"admitido"| OR
    OR -->|"schedule()"| PS
    OR -->|"createAttachment()"| NP
    NP -.->|"implementa"| VP
    VP -->|"delega"| VS
    OR -->|"reconcile(spec)"| HA
    HA --> RL
    HA -->|"transition(RUNNING)"| SM
    SM -->|"notifica"| LO
    SM -->|"append(event)"| LR
    OR -->|"save(aggregate)"| IR
    PS -->|"findAll()"| HR

    style CA fill:#e3f2fd,stroke:#1565C0
    style AS fill:#fce4ec,stroke:#c62828
    style OR fill:#e8f5e9,stroke:#2e7d32
    style PS fill:#fff8e1,stroke:#f57f17
    style HA fill:#f3e5f5,stroke:#6a1b9a
    style SM fill:#e0f2f1,stroke:#00695c
    style NP fill:#fff3e0,stroke:#e65100
    style VP fill:#fff3e0,stroke:#e65100
```

### Os 6 padrões GoF utilizados

O módulo aplica seis padrões clássicos do livro *Design Patterns* (Gang of Four). Cada um resolve um problema específico de design:

| Padrão GoF | Onde é aplicado | Problema que resolve |
|---|---|---|
| **Command** | `ComputeAPI` + classes `*Command` | Encapsula cada operação de API como um objeto, permitindo logging, auditoria e extensão sem modificar a fachada |
| **State** | `InstanceStateMachine` + `InstanceStateHandler` | Garante que só transições válidas ocorram no ciclo de vida da instância (`PENDING → RUNNING`, etc.) |
| **Strategy** | `PlacementService` + `PlacementStrategy` | Permite trocar o algoritmo de seleção de host (`SpreadStrategy` vs `BinPackStrategy`) sem alterar o serviço |
| **Template Method** | `ReconciliationLoop` + `HostAgent` | Define a sequência fixa de passos do loop de reconciliação (`prepare → execute → monitor → report`), deixando cada passo ser customizado |
| **Observer** | `InstanceStateMachine` + `LifecycleObserver` | Notifica componentes interessados (`MeteringService`, `HealthMonitor`) a cada transição de estado, sem acoplamento direto |
| **Adapter** | `NetworkProvider` + `VpcNetworkProvider` | Desacopla o módulo Compute do módulo VPC: traduz `Attachment` (VPC) para `ENI` (Compute) |

### Command: cada operação como um objeto

A `ComputeAPI` não implementa a lógica das operações diretamente. Ela cria um objeto `Command` para cada chamada e delega a execução:

```java
// ComputeAPI.java — cada operação vira um Command
public List<String> runInstances(LaunchRequest request, Principal principal) {
    if (metrics != null) metrics.recordApiCall("RunInstances");
    // Cria o Command e executa — a lógica fica encapsulada no Command
    List<String> instanceIds = new RunInstancesCommand(request, admissionService, principal).execute();
    // Orquestração assíncrona em thread separada
    Thread orchestrationThread = new Thread(
        () -> orchestrator.orchestrate(request, principal),
        "orchestrator-" + request.requestId());
    orchestrationThread.setDaemon(true);
    orchestrationThread.start();
    return instanceIds;
}
```

Isso significa que adicionar uma nova operação (`TagInstances`, por exemplo) não exige modificar a `ComputeAPI` — basta criar um novo `*Command` e adicionar um método que o instancia.

### State: o diário de obra que rejeita entradas inválidas

A `InstanceStateMachine` usa o padrão State para garantir que transições inválidas sejam rejeitadas antes de qualquer efeito colateral. Cada estado sabe para quais estados pode ir:

```java
// InstanceStateMachine.java — fluxo de transition()
public void transition(InstanceAggregate instance, InstanceState targetState, String reason) {
    InstanceState currentState = instance.getState();
    InstanceStateHandler currentHandler = handlers.get(currentState);

    // 1. Valida se a transição é permitida
    if (!currentHandler.allowedTransitions().contains(targetState)) {
        throw new InvalidInstanceTransitionException(
            instance.getInstanceId().getValue(), currentState, targetState);
    }

    // 2. Notifica saída do estado atual
    currentHandler.onExit(instance);

    // 3. Muda o estado no aggregate
    instance.setState(targetState);

    // 4. Notifica entrada no novo estado
    handlers.get(targetState).onEnter(instance);

    // 5. Persiste o evento no repositório
    LifecycleEvent event = new LifecycleEvent(/* ... */);
    repository.append(event);

    // 6. Notifica todos os LifecycleObservers (padrão Observer)
    for (LifecycleObserver observer : observers) {
        observer.onLifecycleEvent(event);
    }
}
```

### Strategy: o engenheiro que pode usar diferentes critérios

O `PlacementService` usa o padrão Strategy para separar o algoritmo de seleção de host da lógica de filtragem. A interface é simples:

```java
// PlacementStrategy.java — interface do padrão Strategy
public interface PlacementStrategy {
    String name();  // "spread" ou "bin-pack"

    // Recebe os candidatos que passaram nos filtros e os ordena por preferência
    List<HostCandidate> score(List<HostCandidate> candidates, PlacementConstraints constraints);
}
```

O `PlacementService` aplica dois passos:
- **Fase 1 — Filtro (hard constraints):** elimina hosts sem capacidade, na AZ errada, em manutenção, com tenancy incompatível ou hardware profile diferente
- **Fase 2 — Score (soft constraints):** a `PlacementStrategy` ranqueia os candidatos sobreviventes

### Observer: o diário que avisa quem precisa saber

O `LifecycleObserver` é notificado a cada transição bem-sucedida. O `MeteringService` usa isso para medir uso de recursos; o `HealthMonitor` usa para rastrear instâncias ativas:

```java
// LifecycleObserver.java — interface do padrão Observer
// Implementações: MeteringService, HealthMonitor, Orchestrator
public interface LifecycleObserver {
    void onLifecycleEvent(LifecycleEvent event);
}
```

O registro de observers é feito no `ComputeServiceFactory`:

```java
// ComputeServiceFactory.java — registra o MeteringService como observer
InstanceStateMachine stateMachine = new InstanceStateMachine(lifecycleEventRepo);
stateMachine.addObserver(meteringService); // notificado a cada transição
```

### Template Method: a receita de reconciliação

O `HostAgent` estende `ReconciliationLoop`, que define a sequência fixa de passos. O `HostAgent` implementa cada passo com a lógica específica do host:

```
ReconciliationLoop.reconcile()  ← template method (sequência fixa)
    ├── prepare()    ← HostAgent: no-op no mock; em produção: pre-pull image
    ├── execute()    ← HostAgent: runtimeAdapter.converge(desired)
    ├── monitor()    ← HostAgent: runtimeAdapter.getVMStatus() → ObservedInstanceState
    └── report()     ← HostAgent: stateReporter.accept(observed)
```

### Integração com o módulo VPC via Adapter Pattern

O módulo Compute precisa alocar interfaces de rede (ENIs) para cada instância, mas não deve depender das estruturas internas do módulo VPC. A solução é o padrão **Adapter**:

```mermaid
graph LR
    subgraph Compute["Módulo Compute"]
        OR2["Orchestrator"]
        NP2["NetworkProvider\n(interface)"]
    end

    subgraph VPC2["Módulo VPC"]
        VP2["VpcNetworkProvider\n(Adapter)"]
        VS2["VpcService"]
        AT["Attachment\n(entidade VPC)"]
    end

    ENI2["ENI\n(entidade Compute)"]

    OR2 -->|"createAttachment(subnetId, sgIds, true)"| NP2
    NP2 -.->|"implementa"| VP2
    VP2 -->|"vpcService.createAttachment()"| VS2
    VS2 -->|"produz"| AT
    VP2 -->|"toENI(attachment)"| ENI2

    style NP2 fill:#e8f4f8,stroke:#1565C0
    style VP2 fill:#fff3e0,stroke:#e65100
```

O `VpcNetworkProvider` traduz o `Attachment` (entidade rica do VPC) para o `ENI` (contrato simples do Compute):

```java
// VpcNetworkProvider.java — tradução Attachment → ENI (padrão Adapter)
private ENI toENI(Attachment attachment) {
    return new ENI(
        attachment.attachmentId(),      // eniId
        attachment.workloadId(),        // instanceId associada
        attachment.subnetId(),          // subnet onde foi criada
        attachment.virtualNetworkId(),  // VPC
        attachment.availabilityZone(),  // AZ
        attachment.privateIpAddress(),  // IP privado alocado pelo VPC
        null,                           // publicIpAddress — não gerenciado pelo VPC
        attachment.macAddress(),        // MAC gerado automaticamente
        attachment.securityGroupIds(),  // security groups associados
        attachment.isPrimary(),         // true se é a interface principal
        attachment.createdAt()          // timestamp de criação
    );
}
```

A consequência prática: o módulo Compute **nunca importa classes internas do VPC** (`VirtualNetwork`, `Subnet`, `RouteDomain`). Ele só conhece a interface `NetworkProvider` e o record `ENI`. Se o módulo VPC mudar sua implementação interna, apenas o `VpcNetworkProvider` precisa ser atualizado — o restante do Compute permanece intacto.

### Como tudo é montado: o ComputeServiceFactory

O `ComputeServiceFactory` instancia e conecta todos os componentes manualmente, sem framework de injeção de dependência. A ordem de construção reflete as dependências:

```java
// ComputeServiceFactory.java — composição explícita de todos os componentes
public static ComputeServiceContext create(ComputeServiceConfig config) {

    // 1. Repositórios em memória (ConcurrentHashMap)
    InMemoryInstanceRepository instanceRepo = new InMemoryInstanceRepository();
    // ... outros repositórios

    // 2. Módulo VPC: VpcService + NetworkProvider (Adapter)
    VpcService vpcService = new VpcService(vnRepo, subnetRepo, attachmentRepo, ...);
    NetworkProvider networkProvider = new VpcNetworkProvider(vpcService, attachmentRepo);

    // 3. Máquina de estados + observers (State + Observer)
    InstanceStateMachine stateMachine = new InstanceStateMachine(lifecycleEventRepo);
    stateMachine.addObserver(meteringService);

    // 4. Serviços de suporte
    AdmissionService admissionService = new AdmissionService(...);
    PlacementService placementService = new PlacementService(
        hostRepo, lockManager, new SpreadStrategy()); // Strategy injetada aqui

    // 5. Orchestrator: coordena tudo
    Orchestrator orchestrator = new Orchestrator(
        admissionService, placementService, networkProvider,
        storageService, metadataService, stateMachine, instanceRepo, ...);

    // 6. API pública (Command Pattern)
    ComputeAPI computeAPI = new ComputeAPI(orchestrator, stateMachine, instanceRepo, ...);

    return new ComputeServiceContext(
        orchestrator, stateMachine, meteringService,
        healthMonitor, computeAPI, List.of(), instanceRepo);
}
```

> As seções seguintes detalham cada componente em profundidade, começando pelas entidades de domínio que formam o vocabulário do sistema.

---

## Seção 3: Entidades de Domínio — O Vocabulário do Sistema

> **Requisitos cobertos:** 2.3, 2.4

Antes de entender como o sistema funciona, precisamos conhecer o vocabulário que ele usa. As entidades de domínio são os "substantivos" do sistema — os objetos que carregam estado, têm identidade e são manipulados pelos "verbos" (serviços e comandos).

Esta seção apresenta as entidades na ordem em que fazem sentido: primeiro os blocos mais simples (`InstanceId`, `InstanceType`), depois as partes que compõem uma instância completa.

---

### `InstanceId` — A Identidade Imutável de uma Instância

#### Analogia

Pense no `InstanceId` como o **número de série gravado no chassi de um carro**. Ele é atribuído uma única vez na fábrica, nunca muda, e identifica aquele veículo específico para sempre — independentemente de quem seja o dono, de qual cor o carro foi pintado, ou de quantas peças foram trocadas. O número de série não tem "comportamento" próprio; ele apenas existe para identificar.

No sistema, o `InstanceId` é um **value object** (objeto de valor, no vocabulário do DDD): não tem identidade além do seu próprio valor, é imutável após a criação, e dois `InstanceId`s com o mesmo valor são considerados iguais.

#### O que é um Value Object?

No Domain-Driven Design (DDD), um **value object** é um objeto definido pelos seus atributos, não por uma identidade separada. Ao contrário de uma entidade (que tem um ID que persiste mesmo quando seus atributos mudam), um value object *é* o seu valor.

Consequências práticas:
- **Imutabilidade**: uma vez criado, não pode ser alterado. Se precisar de um ID diferente, cria-se um novo objeto.
- **Igualdade por valor**: dois `InstanceId`s com o mesmo `value` são iguais (`equals` e `hashCode` baseados no valor).
- **Sem efeitos colaterais**: pode ser passado livremente entre componentes sem risco de mutação inesperada.

#### O código real

```java
package com.mycloud.compute.instance;

import java.util.Objects;
import java.util.UUID;

/**
 * Value object que representa o identificador único de uma instância.
 * Formato: i-{uuid-sem-hífens}
 *
 * Exemplos válidos:
 *   i-a1b2c3d4e5f6789012345678901234ab
 *   i-00000000000000000000000000000001
 */
public final class InstanceId {

    // O prefixo "i-" é uma convenção inspirada na AWS EC2.
    // Permite identificar visualmente que uma string é um InstanceId
    // (em vez de, por exemplo, um accountId ou um subnetId).
    private static final String PREFIX = "i-";

    // O único campo: o valor completo do ID, incluindo o prefixo.
    // É final — não pode ser alterado após a construção.
    private final String value;

    // Construtor privado: ninguém de fora pode criar um InstanceId diretamente.
    // Toda criação passa pelos factory methods estáticos abaixo.
    private InstanceId(String value) {
        this.value = Objects.requireNonNull(value, "value must not be null");
    }

    /**
     * Gera um novo InstanceId único.
     *
     * Usa UUID v4 (aleatório) com os hífens removidos para compactar.
     * Exemplo de saída: "i-a1b2c3d4e5f6789012345678901234ab"
     *
     * Este é o método usado pelo Orchestrator ao criar uma nova instância.
     */
    public static InstanceId generate() {
        return new InstanceId(PREFIX + UUID.randomUUID().toString().replace("-", ""));
    }

    /**
     * Reconstrói um InstanceId a partir de uma string já existente.
     *
     * Usado ao carregar instâncias do repositório: o valor foi persistido
     * como string e precisa ser reconstituído como objeto.
     *
     * Lança IllegalArgumentException se a string não começar com "i-",
     * garantindo que IDs inválidos nunca entrem no sistema.
     */
    public static InstanceId of(String value) {
        Objects.requireNonNull(value, "value must not be null");
        if (!value.startsWith(PREFIX)) {
            throw new IllegalArgumentException(
                "InstanceId must start with '" + PREFIX + "': " + value);
        }
        return new InstanceId(value);
    }

    /** Retorna o valor completo, incluindo o prefixo: "i-a1b2c3..." */
    public String getValue() {
        return value;
    }

    // Igualdade baseada no valor — dois InstanceIds com o mesmo value são iguais.
    // Isso é o que define um value object: identidade = valor.
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof InstanceId other)) return false;
        return Objects.equals(value, other.value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(value);
    }

    // toString() retorna apenas o valor — facilita logging e serialização.
    // System.out.println(instanceId) imprime "i-a1b2c3..." diretamente.
    @Override
    public String toString() {
        return value;
    }
}
```

#### Por que o construtor é privado?

O construtor `private InstanceId(String value)` força toda criação a passar pelos factory methods `generate()` ou `of()`. Isso garante dois invariantes:

1. **`generate()`** sempre produz um ID único e bem-formado — ninguém pode criar um `InstanceId` com valor vazio ou sem o prefixo.
2. **`of(String)`** valida o prefixo antes de aceitar o valor — IDs malformados são rejeitados na fronteira do sistema, não silenciosamente aceitos.

#### Invariantes garantidos pelo sistema

| Invariante | Como é garantido |
|---|---|
| Todo `InstanceId` começa com `i-` | `of()` lança exceção se não começar; `generate()` sempre adiciona o prefixo |
| O valor nunca é `null` | `Objects.requireNonNull` no construtor |
| Dois IDs com o mesmo valor são iguais | `equals` e `hashCode` baseados em `value` |
| O valor nunca muda após a criação | Campo `final`, sem setter |

---

### `InstanceType` — O Tamanho da Camiseta da Instância

#### Analogia

Quando você compra uma camiseta, não especifica "quero 65 cm de largura e 75 cm de comprimento". Você escolhe um **tamanho** — P, M, G, GG — que já define um conjunto de medidas pré-estabelecidas. O fabricante garante que toda camiseta "M" tem as mesmas dimensões.

O `InstanceType` funciona da mesma forma: em vez de o cliente especificar "quero exatamente 2 vCPUs e 4096 MB de RAM", ele escolhe um tipo pré-definido — `t3.micro`, `m5.large`, `c5.xlarge` — que já define todos os recursos. O sistema garante que toda instância `t3.micro` tem exatamente os mesmos recursos.

Essa abordagem tem vantagens práticas:
- **Previsibilidade**: o cliente sabe exatamente o que vai receber.
- **Planejamento de capacidade**: o sistema sabe quantos recursos cada tipo consome, facilitando o placement.
- **Precificação simples**: cada tipo tem um preço fixo por hora.

#### O código real

```java
package com.mycloud.compute.instance;

/**
 * Definição imutável de um "shape" de computação: vCPU, memória e perfil de hardware.
 *
 * É um record Java — imutável por definição, com equals/hashCode/toString gerados
 * automaticamente com base em todos os campos.
 *
 * Exemplos de uso:
 *   InstanceType micro = new InstanceType("t3.micro", 2, 1024, "x86_64", "standard");
 *   InstanceType large  = new InstanceType("m5.large", 2, 8192, "x86_64", "standard");
 */
public record InstanceType(

    // O identificador do tipo — convenção "família.tamanho" inspirada na AWS.
    // Exemplos: "t3.micro", "m5.large", "c5.xlarge", "r5.2xlarge"
    // O prefixo indica a família: t = burstable, m = general purpose,
    // c = compute optimized, r = memory optimized, g = GPU.
    String typeId,

    // Número de vCPUs (virtual CPUs) alocados para a instância.
    // Determina o paralelismo de processamento disponível.
    // Exemplos: t3.micro = 2, m5.large = 2, c5.xlarge = 4
    int vCPUs,

    // Memória RAM em megabytes (MB).
    // Exemplos: t3.micro = 1024 MB (1 GB), m5.large = 8192 MB (8 GB)
    long memoryMB,

    // Arquitetura do processador: "x86_64" ou "arm64".
    // Determina quais imagens (AMIs) são compatíveis com este tipo.
    String architecture,

    // Perfil de hardware: "standard", "gpu", "fpga", etc.
    // Usado pelo PlacementService como hard constraint:
    // uma instância com hardwareProfile "gpu" só pode rodar em hosts
    // que também tenham hardwareProfile "gpu".
    String hardwareProfile

) {}
```

#### Por que `record` e não `class`?

O `InstanceType` é declarado como `record` Java (introduzido no Java 16). Records são a forma idiomática de representar **dados imutáveis** na linguagem:

- Todos os campos são `final` automaticamente — não há setters.
- `equals()`, `hashCode()` e `toString()` são gerados automaticamente com base em todos os campos.
- O construtor canônico é gerado automaticamente.
- A sintaxe é concisa: 10 linhas em vez de ~50 com uma classe tradicional.

Para um value object como `InstanceType` — que é puro dado, sem comportamento — o `record` é a escolha ideal.

#### Os campos em detalhe

| Campo | Tipo | Papel no sistema |
|---|---|---|
| `typeId` | `String` | Identificador legível por humanos; usado em logs, APIs e configuração |
| `vCPUs` | `int` | Hard constraint no placement: o host precisa ter pelo menos `vCPUs` disponíveis |
| `memoryMB` | `long` | Hard constraint no placement: o host precisa ter pelo menos `memoryMB` disponíveis |
| `architecture` | `String` | Compatibilidade com imagens: uma imagem `arm64` não roda em instância `x86_64` |
| `hardwareProfile` | `String` | Hard constraint no placement: instâncias GPU só vão para hosts GPU |

#### A analogia dos tamanhos de camiseta aplicada

| Família | Analogia | Característica principal | Exemplos de tipos |
|---|---|---|---|
| **t** (burstable) | Camiseta básica | CPU com créditos de burst; barata para cargas intermitentes | `t3.micro`, `t3.small`, `t3.medium` |
| **m** (general purpose) | Camiseta padrão | Equilíbrio entre CPU e memória; uso geral | `m5.large`, `m5.xlarge`, `m5.2xlarge` |
| **c** (compute optimized) | Camiseta esportiva | Mais vCPUs por MB de RAM; para cargas CPU-intensivas | `c5.large`, `c5.xlarge` |
| **r** (memory optimized) | Camiseta oversized | Mais RAM por vCPU; para bancos de dados e caches | `r5.large`, `r5.xlarge` |
| **g** (GPU) | Uniforme especializado | Hardware GPU dedicado; para ML e renderização | `g4dn.xlarge` |

#### Como os tipos são usados no placement

O `PlacementService` usa os campos de `InstanceType` como **hard constraints** na Fase 1 do algoritmo de seleção de host. Um host é eliminado dos candidatos se:

```
host.availableVCPUs()  < instanceType.vCPUs()       → host sem CPU suficiente
host.availableMemoryMB() < instanceType.memoryMB()  → host sem memória suficiente
host.hardwareProfile() != instanceType.hardwareProfile() → perfil incompatível
```

Somente os hosts que passam em todos os filtros chegam à Fase 2 (score), onde a `PlacementStrategy` escolhe o melhor candidato.

#### Invariantes garantidos pelo sistema

| Invariante | Como é garantido |
|---|---|
| `vCPUs >= 1` | Validado pelo `AdmissionService` antes de qualquer efeito colateral |
| `memoryMB >= 1` | Validado pelo `AdmissionService` antes de qualquer efeito colateral |
| O `typeId` existe no catálogo | `AdmissionService` verifica existência antes de admitir o pedido |
| Imutabilidade total | `record` Java — todos os campos são `final` por definição |

---

### `ENI` — A Placa de Rede Virtual

> **Requisitos cobertos:** 2.5

#### Analogia

Pense na `ENI` (Elastic Network Interface) como a **placa de rede de um computador**. Quando você compra um notebook, a placa de rede vem soldada na placa-mãe — ela tem um endereço MAC único gravado em hardware, que nunca muda. O endereço IP, por outro lado, pode mudar: você pode conectar em redes diferentes, receber um IP diferente do DHCP, ou configurar um IP estático. A placa de rede é a **identidade permanente** da conexão; o IP é apenas o endereço atual.

No sistema, a `ENI` funciona da mesma forma: o `macAddress` é a identidade permanente da interface — ele nunca muda enquanto a ENI existir. O `privateIpAddress` é alocado pelo módulo VPC quando a ENI é criada e permanece fixo durante a vida da instância. O `publicIpAddress` é opcional — nem toda instância precisa ser acessível pela internet.

Uma propriedade importante: a ENI tem **vida própria**, independente da instância. Ela é criada antes da instância existir (na fase `ALLOCATED` do workflow), e pode ser liberada separadamente no rollback. Isso permite que o módulo Compute gerencie recursos de rede de forma transacional.

#### O código real

```java
package com.mycloud.compute.network;

import java.util.List;

/**
 * Elastic Network Interface — interface de rede virtual com identidade própria.
 *
 * É um record Java: imutável, com equals/hashCode/toString gerados automaticamente.
 * Criada pelo NetworkProvider (VpcNetworkProvider) e armazenada no NetworkComponent
 * da instância.
 *
 * Nota: publicIpAddress é nullable — instâncias em subnets privadas não têm IP público.
 */
public record ENI(

    // Identificador único da ENI — gerado pelo módulo VPC.
    // Formato: o mesmo que o attachmentId do Attachment VPC.
    // Exemplo: "eni-a1b2c3d4e5f6..."
    String eniId,

    // ID da instância à qual esta ENI está associada.
    // Preenchido pelo VpcNetworkProvider.attachToWorkload() após a instância ser criada.
    String instanceId,

    // ID da subnet onde a ENI foi criada.
    // Determina o range de IPs privados disponíveis e a AZ da ENI.
    String subnetId,

    // ID da VPC (Virtual Private Cloud) à qual a subnet pertence.
    String vpcId,

    // Availability Zone onde a ENI reside.
    // Deve coincidir com a AZ da instância — uma instância não pode ter
    // uma ENI em uma AZ diferente da sua.
    String availabilityZone,

    // Endereço IP privado alocado pelo módulo VPC.
    // Permanece fixo durante toda a vida da ENI.
    // Exemplo: "10.0.1.42"
    String privateIpAddress,

    // Endereço IP público — NULLABLE.
    // null para instâncias em subnets privadas (sem rota para internet gateway).
    // Exemplo: "54.23.11.200" (quando presente)
    String publicIpAddress,

    // Endereço MAC — a identidade permanente da ENI.
    // Gerado automaticamente pelo módulo VPC no momento da criação.
    // Nunca muda enquanto a ENI existir.
    // Exemplo: "02:42:ac:11:00:02"
    String macAddress,

    // Lista de IDs de security groups associados a esta ENI.
    // Controlam o tráfego de entrada e saída da instância.
    // Gerenciados pelo módulo VPC.
    List<String> securityGroupIds,

    // true se esta é a interface de rede primária da instância.
    // Toda instância tem exatamente uma ENI primária.
    // A ENI primária determina o IP privado principal da instância.
    boolean isPrimary,

    // Timestamp de criação em milissegundos (epoch).
    long createdAt

) {}
```

#### O ciclo de vida de uma ENI

A ENI percorre três fases durante o provisionamento de uma instância:

```
1. CRIAÇÃO (fase ALLOCATED do Orchestrator)
   NetworkProvider.createAttachment(subnetId, sgIds, isPrimary=true)
   → VPC aloca IP privado e MAC
   → ENI existe, mas ainda não está associada a nenhuma instância

2. ASSOCIAÇÃO (ainda na fase ALLOCATED)
   NetworkProvider.attachToWorkload(eniId, instanceId)
   → ENI.instanceId é preenchido
   → ENI é armazenada no NetworkComponent da instância

3. LIBERAÇÃO (fase TERMINATE ou ROLLBACK)
   NetworkProvider.releaseWorkloadAttachments(instanceId)
   → IP privado é devolvido ao pool da subnet
   → MAC é liberado
   → ENI deixa de existir
```

#### Invariantes garantidos pelo sistema

| Invariante | Como é garantido |
|---|---|
| Toda instância tem exatamente uma ENI primária | `NetworkComponent.getPrimaryEni()` lança exceção se não houver nenhuma |
| O `macAddress` nunca muda | `ENI` é um `record` imutável; para "mudar" o MAC, seria necessário criar uma nova ENI |
| O `privateIpAddress` é único dentro da subnet | Garantido pelo módulo VPC no momento da alocação |
| `publicIpAddress` pode ser `null` | Documentado explicitamente no Javadoc do record |
| A AZ da ENI coincide com a AZ da instância | Verificado pelo `PlacementService` como hard constraint |

---

### `ComputeComponent` — O Motor da Instância

#### Analogia

Se a instância é um carro, o `ComputeComponent` é o **motor**: define a potência (vCPUs), a capacidade do tanque (memória) e qual tipo de combustível usa (o provider de virtualização). Você não troca o motor enquanto o carro está rodando — o `ComputeComponent` é definido no momento da criação da instância e não muda durante seu ciclo de vida.

O campo `vmmProviderRef` é especialmente interessante: em vez de referenciar diretamente uma implementação de VMM (o que criaria acoplamento entre o modelo de domínio e a camada de infraestrutura), ele armazena apenas uma **string lógica** — `"mock"`, `"container"`, `"kvm"` — que é resolvida em tempo de execução pelo `VMMProviderFactory`. O modelo de domínio não sabe nada sobre como as VMs são criadas; ele apenas registra qual provider deve ser usado.

#### O código real

```java
package com.mycloud.compute.instance;

/**
 * Encapsula o "shape" de computação de uma instância: tipo, vCPUs, memória
 * e referência ao provider de virtualização.
 *
 * O vmmProviderRef é um identificador lógico (ex: "mock", "container", "kvm")
 * resolvido em tempo de execução pelo VMMProviderFactory — mantido como String
 * para evitar acoplamento entre o modelo de domínio e o pacote vmm.
 */
public final class ComputeComponent {

    // O tipo de instância que originou este componente.
    // Contém os valores canônicos de vCPUs e memória do catálogo.
    // Exemplo: InstanceType("t3.micro", 2, 1024, "x86_64", "standard")
    private final InstanceType instanceType;

    // Número de vCPUs alocados para esta instância específica.
    // Normalmente igual a instanceType.vCPUs(), mas pode ser diferente
    // em casos de configuração customizada.
    // Invariante: vCPUs > 0 (validado no construtor)
    private final int vCPUs;

    // Memória RAM alocada em megabytes.
    // Normalmente igual a instanceType.memoryMB(), mas pode ser diferente
    // em casos de configuração customizada.
    // Invariante: memoryMB > 0 (validado no construtor)
    private final long memoryMB;

    // Referência lógica ao provider de virtualização.
    // Valores possíveis: "mock" (testes), "container" (ContainerVMMProvider),
    // "kvm" (futuro KVMVMMProvider).
    // Resolvido pelo VMMProviderFactory em tempo de execução.
    // Invariante: não pode ser null nem blank (validado no construtor)
    private final String vmmProviderRef;

    public ComputeComponent(InstanceType instanceType, int vCPUs, long memoryMB, String vmmProviderRef) {
        // Validações no construtor garantem que nenhum ComputeComponent inválido
        // seja criado — fail-fast em vez de falhar silenciosamente mais tarde.
        if (instanceType == null) throw new IllegalArgumentException("instanceType must not be null");
        if (vCPUs <= 0) throw new IllegalArgumentException("vCPUs must be positive");
        if (memoryMB <= 0) throw new IllegalArgumentException("memoryMB must be positive");
        if (vmmProviderRef == null || vmmProviderRef.isBlank())
            throw new IllegalArgumentException("vmmProviderRef must not be blank");
        this.instanceType = instanceType;
        this.vCPUs = vCPUs;
        this.memoryMB = memoryMB;
        this.vmmProviderRef = vmmProviderRef;
    }

    public InstanceType getInstanceType() { return instanceType; }
    public int getVCPUs()                 { return vCPUs; }
    public long getMemoryMB()             { return memoryMB; }
    public String getVmmProviderRef()     { return vmmProviderRef; }
}
```

#### Por que `final class` e não `record`?

O `ComputeComponent` é uma `final class` em vez de um `record`. A razão é que ele tem **validações no construtor** que precisam ser expressas explicitamente. Um `record` Java gera um construtor canônico simples — para adicionar validações, seria necessário um construtor compacto, o que funciona mas é menos legível para quem não conhece a sintaxe. A `final class` com construtor explícito torna as invariantes visíveis e óbvias.

O modificador `final` garante que ninguém pode criar uma subclasse de `ComputeComponent` — o que poderia contornar as validações do construtor.

#### Invariantes garantidos pelo sistema

| Invariante | Como é garantido |
|---|---|
| `vCPUs > 0` | Verificado no construtor com `IllegalArgumentException` |
| `memoryMB > 0` | Verificado no construtor com `IllegalArgumentException` |
| `instanceType != null` | Verificado no construtor com `IllegalArgumentException` |
| `vmmProviderRef` não é blank | Verificado no construtor com `IllegalArgumentException` |
| Imutabilidade | Todos os campos são `final`; não há setters |

---

### `NetworkComponent` — A Conexão da Instância

#### Analogia

O `NetworkComponent` é o **painel de conexões de rede** da instância — o lugar onde todas as placas de rede (ENIs) estão plugadas. Uma instância pode ter múltiplas ENIs (por exemplo, uma para tráfego público e outra para comunicação interna entre serviços), mas sempre há uma **ENI primária** que define o endereço IP principal da instância.

Pense em um servidor de rack com múltiplas portas de rede: a porta 1 (primária) é a que aparece no DNS e nos logs; as outras são para tráfego especializado. O `NetworkComponent` gerencia esse painel.

#### O código real

```java
package com.mycloud.compute.instance;

import com.mycloud.compute.network.ENI;
import java.util.List;

/**
 * Encapsula a configuração de rede de uma instância: a lista de ENIs.
 * As associações de security groups são gerenciadas pelo módulo VPC
 * via securityGroupIds de cada ENI.
 */
public final class NetworkComponent {

    // Lista imutável de ENIs associadas a esta instância.
    // Criada com List.copyOf() — qualquer tentativa de modificar a lista
    // original após a construção não afeta o NetworkComponent.
    // Invariante: não pode ser null nem vazia (toda instância tem ao menos uma ENI)
    private final List<ENI> enis;

    public NetworkComponent(List<ENI> enis) {
        if (enis == null || enis.isEmpty())
            throw new IllegalArgumentException("enis must not be null or empty");
        // List.copyOf() cria uma cópia imutável — defensive copy
        this.enis = List.copyOf(enis);
    }

    /** Retorna a lista completa de ENIs (imutável). */
    public List<ENI> getEnis() { return enis; }

    /**
     * Retorna a ENI primária da instância.
     *
     * A ENI primária é a que tem isPrimary() == true.
     * Lança IllegalStateException se nenhuma ENI for marcada como primária —
     * isso indica um bug no Orchestrator (que deveria sempre criar uma ENI primária).
     */
    public ENI getPrimaryEni() {
        return enis.stream()
                .filter(ENI::isPrimary)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No primary ENI found"));
    }
}
```

#### Como o `NetworkComponent` é construído

O `Orchestrator` cria o `NetworkComponent` na fase `ALLOCATED` do workflow, após alocar a ENI via `NetworkProvider`:

```java
// Orchestrator.java — fase ALLOCATED (simplificado)
ENI primaryEni = networkProvider.createAttachment(subnetId, securityGroupIds, true);
ENI attachedEni = networkProvider.attachToWorkload(primaryEni.eniId(), instanceId.getValue());

// NetworkComponent recebe a lista de ENIs alocadas
NetworkComponent networkComponent = new NetworkComponent(List.of(attachedEni));
```

#### Invariantes garantidos pelo sistema

| Invariante | Como é garantido |
|---|---|
| Toda instância tem ao menos uma ENI | Construtor lança exceção se a lista for vazia |
| A lista de ENIs é imutável após a criação | `List.copyOf()` no construtor |
| Sempre existe exatamente uma ENI primária | `getPrimaryEni()` lança `IllegalStateException` se não houver |

---

### `StorageComponent` — O Disco da Instância

#### Analogia

O `StorageComponent` é o **gerenciador de discos** da instância. Pense em um computador com múltiplos HDs: você tem o disco do sistema operacional (obrigatório, geralmente `/dev/xvda`), e pode ter discos adicionais para dados (`/dev/xvdb`, `/dev/xvdc`). Cada disco tem um tamanho, um tipo (SSD ou HDD) e uma política de ciclo de vida (apagar quando a instância for terminada, ou preservar).

O `StorageComponent` mantém dois conceitos relacionados mas distintos:

- **`BlockDeviceMapping`**: a **intenção** declarada no momento do lançamento — "quero um disco de 20 GB do tipo `gp3` em `/dev/xvda`, que seja apagado quando a instância terminar". É a especificação.
- **`Volume`**: o **recurso real** alocado pelo `StorageService` — um volume com ID próprio, estado (`AVAILABLE`, `IN_USE`), e ciclo de vida independente. É a implementação.

#### O código real

```java
package com.mycloud.compute.instance;

import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.compute.storage.Volume;
import java.util.List;

/**
 * Encapsula a configuração de armazenamento de uma instância:
 * os BlockDeviceMappings declarados no lançamento e os Volumes resolvidos.
 */
public final class StorageComponent {

    // Mapeamentos de dispositivos de bloco declarados no LaunchRequest.
    // Cada mapping especifica: nome do dispositivo, tamanho, tipo e política de deleção.
    // Invariante: não pode ser null nem vazia (toda instância tem ao menos um disco)
    private final List<BlockDeviceMapping> blockDeviceMappings;

    // Volumes reais alocados pelo StorageService com base nos blockDeviceMappings.
    // Cada Volume tem seu próprio ID, estado e ciclo de vida.
    // Pode ser vazia se os volumes ainda não foram alocados (estado intermediário).
    private final List<Volume> volumes;

    public StorageComponent(List<BlockDeviceMapping> blockDeviceMappings, List<Volume> volumes) {
        if (blockDeviceMappings == null || blockDeviceMappings.isEmpty())
            throw new IllegalArgumentException("blockDeviceMappings must not be null or empty");
        if (volumes == null)
            throw new IllegalArgumentException("volumes must not be null");
        // List.copyOf() garante imutabilidade — defensive copy
        this.blockDeviceMappings = List.copyOf(blockDeviceMappings);
        this.volumes = List.copyOf(volumes);
    }

    public List<BlockDeviceMapping> getBlockDeviceMappings() { return blockDeviceMappings; }
    public List<Volume> getVolumes()                         { return volumes; }
}
```

#### Os tipos de armazenamento em detalhe

O `BlockDeviceMapping` declara a intenção de cada disco:

```java
// BlockDeviceMapping.java — a especificação de um disco
public record BlockDeviceMapping(
    String deviceName,          // "/dev/xvda" (raiz), "/dev/xvdb" (dados)
    String volumeId,            // null se for um volume novo; ID se for um existente
    String snapshotId,          // null se não partir de snapshot; ID do snapshot se sim
    long sizeGB,                // tamanho em gigabytes — ex: 20, 100, 500
    String volumeType,          // "gp3" (SSD propósito geral), "io2" (SSD alta performance),
                                // "st1" (HDD throughput), "sc1" (HDD frio)
    boolean deleteOnTermination // true: volume é apagado quando a instância termina
                                // false: volume persiste após o término da instância
) {}
```

O `Volume` é o recurso real com ciclo de vida próprio:

```java
// Volume.java — o recurso de armazenamento real
public record Volume(
    String volumeId,            // "vol-a1b2c3..." — identificador único
    String accountId,           // tenant dono do volume
    String availabilityZone,    // deve coincidir com a AZ da instância
    long sizeGB,                // tamanho real alocado
    String volumeType,          // "gp3", "io2", "st1", "sc1"
    String attachedInstanceId,  // null se não estiver anexado a nenhuma instância
    String deviceName,          // "/dev/xvda" — onde está montado na instância
    VolumeState state,          // AVAILABLE, CREATING, IN_USE, DELETING, DELETED, ERROR
    String sourceImageId,       // null se não foi criado a partir de uma imagem
    long createdAt              // timestamp de criação
) {}
```

#### Invariantes garantidos pelo sistema

| Invariante | Como é garantido |
|---|---|
| Toda instância tem ao menos um `BlockDeviceMapping` | Construtor lança exceção se a lista for vazia |
| As listas são imutáveis após a criação | `List.copyOf()` no construtor |
| A AZ do volume coincide com a AZ da instância | Verificado pelo `StorageService` no momento da alocação |

---

### `ContextComponent` — O Passaporte da Instância

#### Analogia

O `ContextComponent` é o **passaporte e o briefing de missão** da instância. Assim como um passaporte contém informações de identidade que o portador pode apresentar em qualquer fronteira, o `MetadataProfile` contém as informações que a instância pode consultar sobre si mesma via IMDS (Instance Metadata Service) — o serviço acessível em `http://169.254.169.254` de dentro da instância.

O `userData` é o "briefing de missão": um script ou configuração que o sistema operacional da instância executa na primeira inicialização. É como uma carta de instruções entregue ao hóspede no check-in: "configure o servidor web, instale as dependências, registre-se no cluster".

#### O código real

```java
package com.mycloud.compute.instance;

import com.mycloud.compute.metadata.MetadataProfile;

/**
 * Encapsula o contexto de metadados da instância:
 * o MetadataProfile servido pelo IMDS e se IMDSv2 é obrigatório.
 */
public final class ContextComponent {

    // O perfil completo de metadados da instância.
    // Servido pelo IMDS (Instance Metadata Service) em http://169.254.169.254/latest/meta-data/
    // Contém: instanceId, instanceType, AZ, region, IPs, MAC, security groups, IAM role.
    // Invariante: não pode ser null
    private final MetadataProfile metadataProfile;

    // Se true, o IMDS exige IMDSv2 (token-based) — mais seguro contra SSRF.
    // Se false, aceita tanto IMDSv1 (sem token) quanto IMDSv2.
    // Recomendação de segurança: sempre usar true em produção.
    private final boolean imdsV2Required;

    public ContextComponent(MetadataProfile metadataProfile, boolean imdsV2Required) {
        if (metadataProfile == null)
            throw new IllegalArgumentException("metadataProfile must not be null");
        this.metadataProfile = metadataProfile;
        this.imdsV2Required = imdsV2Required;
    }

    public MetadataProfile getMetadataProfile() { return metadataProfile; }
    public boolean isImdsV2Required()           { return imdsV2Required; }
}
```

#### O `MetadataProfile` em detalhe

O `MetadataProfile` é o record que agrega todas as informações de identidade da instância:

```java
// MetadataProfile.java — o "passaporte" completo da instância
public record MetadataProfile(
    String instanceId,        // "i-a1b2c3..." — quem sou eu
    String instanceType,      // "t3.micro" — qual é meu shape
    String availabilityZone,  // "us-east-1a" — onde estou
    String region,            // "us-east-1" — em qual região
    String privateIpAddress,  // "10.0.1.42" — meu IP interno
    String publicIpAddress,   // "54.23.11.200" — meu IP externo (NULLABLE)
    String macAddress,        // "02:42:ac:11:00:02" — meu MAC
    List<String> securityGroups, // ["sg-web", "sg-ssh"] — meus grupos de segurança
    String iamRole,           // "arn:aws:iam::123:role/MyRole" — minha role IAM (NULLABLE)
    String userData,          // script de inicialização em base64 (NULLABLE)
    long version              // versão do perfil — incrementada a cada atualização
) {}
```

#### Como o IMDS usa o `MetadataProfile`

Quando uma instância em execução faz uma requisição HTTP para `http://169.254.169.254/latest/meta-data/instance-id`, o IMDS:

1. Identifica a instância pela origem da requisição (IP de origem)
2. Busca o `ContextComponent` da instância no repositório
3. Retorna o campo correspondente do `MetadataProfile`

O `userData` é acessível em `http://169.254.169.254/latest/user-data` e é tipicamente um script shell ou cloud-init que o sistema operacional executa na primeira inicialização:

```bash
# Exemplo de userData (decodificado de base64)
#!/bin/bash
apt-get update -y
apt-get install -y nginx
systemctl enable nginx
systemctl start nginx
echo "Servidor web configurado com sucesso" >> /var/log/init.log
```

#### IMDSv2 — Segurança contra SSRF

O campo `imdsV2Required` controla se o IMDS aceita requisições sem token (IMDSv1) ou exige um token de sessão (IMDSv2). O IMDSv2 protege contra ataques de **Server-Side Request Forgery (SSRF)**: um atacante que consegue fazer o servidor fazer requisições HTTP arbitrárias não consegue acessar os metadados da instância sem primeiro obter um token de sessão via `PUT`.

```
IMDSv1 (inseguro): GET http://169.254.169.254/latest/meta-data/iam/security-credentials/
IMDSv2 (seguro):
  1. PUT http://169.254.169.254/latest/api/token  (TTL: 21600 segundos)
     → retorna TOKEN
  2. GET http://169.254.169.254/latest/meta-data/iam/security-credentials/
     Header: X-aws-ec2-metadata-token: TOKEN
```

#### Invariantes garantidos pelo sistema

| Invariante | Como é garantido |
|---|---|
| `metadataProfile != null` | Verificado no construtor com `IllegalArgumentException` |
| O `instanceId` no perfil coincide com o `InstanceId` do aggregate | Verificado pelo `Orchestrator` ao construir o `ContextComponent` |
| `userData` pode ser `null` | Documentado no Javadoc do `MetadataProfile` |
| `publicIpAddress` pode ser `null` | Documentado no Javadoc do `MetadataProfile` |

---

### `InstanceAggregate` — O Aggregate Root (DDD)

> **Requisitos cobertos:** 2.1, 2.6

#### O padrão Aggregate Root

No Domain-Driven Design (DDD), um **Aggregate** é um cluster de objetos de domínio tratados como uma unidade coesa. O **Aggregate Root** é o único ponto de entrada para esse cluster: toda leitura e toda mutação passam por ele. Objetos externos nunca manipulam as partes internas diretamente — eles sempre passam pelo root.

Por que isso importa? Imagine que você pudesse alterar o `ComputeComponent` de uma instância diretamente, sem passar pelo `InstanceAggregate`. Nada impediria que alguém mudasse os vCPUs sem atualizar o `MetadataProfile` correspondente — o sistema ficaria em estado inconsistente. O Aggregate Root é a **barreira de consistência**: ele garante que todas as invariantes do cluster sejam respeitadas a cada mutação.

A analogia prática: pense no `InstanceAggregate` como o **prontuário médico de um paciente**. O prontuário agrega todas as informações — exames, diagnósticos, medicamentos, histórico. Você não pode alterar um exame diretamente no arquivo; toda atualização passa pelo médico responsável (o aggregate root), que garante que o prontuário permaneça consistente. Nenhuma parte do prontuário tem sentido fora do contexto do paciente.

#### A composição completa

O `InstanceAggregate` é composto por 10 campos que juntos representam o estado completo de uma instância:

```java
package com.mycloud.compute.instance;

import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.LifecycleEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Aggregate Root para uma instância de computação (DDD).
 * Composto por ComputeComponent, NetworkComponent, StorageComponent e ContextComponent.
 * Todas as mutações passam pelo aggregate root.
 * Construído exclusivamente via InstanceAggregateBuilder.
 */
public final class InstanceAggregate {

    // ── Identidade e localização ─────────────────────────────────────────────

    private final InstanceId instanceId;       // "i-a1b2c3..." — identificador único (value object)
    private final String accountId;            // "tenant-xyz" — quem é o dono da instância
    private final String region;               // "us-east-1" — região onde está provisionada
    private final String availabilityZone;     // "us-east-1a" — domínio de falha isolado

    // ── Estado mutável ───────────────────────────────────────────────────────

    private InstanceState state;               // PENDING → RUNNING → STOPPED → TERMINATED
                                               // Único campo mutável — alterado via setState()

    // ── Os 4 componentes do aggregate ────────────────────────────────────────

    private final ComputeComponent compute;    // "o motor" — vCPUs, memória, vmmProviderRef
    private final NetworkComponent network;    // "a conexão" — lista de ENIs, ENI primária
    private final StorageComponent storage;    // "o disco" — block device mappings, volumes
    private final ContextComponent context;    // "o passaporte" — MetadataProfile, userData

    // ── Metadados ────────────────────────────────────────────────────────────

    private final Map<String, String> tags;    // "Name" → "web-server", "Env" → "prod"
    private final List<LifecycleEvent> lifecycleHistory; // histórico de transições de estado
    private final long createdAt;              // timestamp de criação em milissegundos

    /** Package-private: construído apenas pelo InstanceAggregateBuilder. */
    InstanceAggregate(InstanceAggregateBuilder builder) {
        this.instanceId        = builder.instanceId;
        this.accountId         = builder.accountId;
        this.region            = builder.region;
        this.availabilityZone  = builder.availabilityZone;
        this.state             = InstanceState.PENDING;   // sempre começa em PENDING
        this.compute           = builder.compute;
        this.network           = builder.network;
        this.storage           = builder.storage;
        this.context           = builder.context;
        this.tags              = Map.copyOf(builder.tags != null ? builder.tags : Map.of());
        this.lifecycleHistory  = new ArrayList<>();
        this.createdAt         = builder.createdAt > 0
                                     ? builder.createdAt
                                     : System.currentTimeMillis();
    }
}
```

Dois pontos merecem atenção:

1. **`state` é o único campo mutável.** Todos os outros são `final`. O estado da instância muda ao longo do ciclo de vida (`PENDING → RUNNING → STOPPED → TERMINATED`), mas a identidade, a localização e os componentes são imutáveis após a criação.

2. **O construtor é `package-private`.** Nenhuma classe fora do pacote `com.mycloud.compute.instance` pode instanciar um `InstanceAggregate` diretamente. A única forma de criar um é via `InstanceAggregateBuilder.build()`.

#### Diagrama de composição

```mermaid
classDiagram
    class InstanceAggregate {
        +InstanceId instanceId
        +String accountId
        +String region
        +String availabilityZone
        +InstanceState state
        +Map~String,String~ tags
        +long createdAt
        +setState(InstanceState)
        +recordLifecycleEvent(LifecycleEvent)
        +toSummary() InstanceSummary
    }

    class ComputeComponent {
        +InstanceType instanceType
        +int vCPUs
        +long memoryMB
        +String vmmProviderRef
    }

    class NetworkComponent {
        +List~ENI~ enis
        +getPrimaryEni() ENI
    }

    class StorageComponent {
        +List~BlockDeviceMapping~ blockDeviceMappings
        +List~Volume~ volumes
    }

    class ContextComponent {
        +MetadataProfile metadataProfile
        +boolean imdsV2Required
    }

    class InstanceType {
        +String typeId
        +int vCPUs
        +long memoryMB
        +String architecture
        +String hardwareProfile
    }

    class ENI {
        +String eniId
        +String privateIpAddress
        +String macAddress
        +boolean isPrimary
    }

    class InstanceSummary {
        +String instanceId
        +InstanceState state
        +String privateIpAddress
        +int vCPUs
        +long memoryMB
    }

    InstanceAggregate *-- ComputeComponent : compute
    InstanceAggregate *-- NetworkComponent : network
    InstanceAggregate *-- StorageComponent : storage
    InstanceAggregate *-- ContextComponent : context
    InstanceAggregate ..> InstanceSummary : toSummary()
    ComputeComponent *-- InstanceType
    NetworkComponent *-- ENI
```

#### As mutações do aggregate

O `InstanceAggregate` expõe apenas duas operações de escrita, e ambas são chamadas exclusivamente pela `InstanceStateMachine` — nunca diretamente por outros componentes:

```java
// InstanceAggregate.java — as duas únicas mutações

/**
 * Atualiza o estado da instância.
 * Chamado pela InstanceStateMachine APÓS validar que a transição é permitida.
 * Nunca deve ser chamado diretamente por outros componentes.
 */
public void setState(InstanceState newState) {
    this.state = Objects.requireNonNull(newState, "newState must not be null");
}

/**
 * Registra um LifecycleEvent no histórico imutável.
 * Chamado pela InstanceStateMachine APÓS uma transição bem-sucedida.
 * O histórico cresce monotonicamente — eventos nunca são removidos.
 */
public void recordLifecycleEvent(LifecycleEvent event) {
    lifecycleHistory.add(Objects.requireNonNull(event, "event must not be null"));
}
```

Essa disciplina é o coração do padrão Aggregate Root: **nenhum componente externo altera o estado da instância diretamente**. O fluxo sempre é:

```
Chamador → InstanceStateMachine.transition() → valida → InstanceAggregate.setState()
                                                       → InstanceAggregate.recordLifecycleEvent()
```

#### O `InstanceAggregateBuilder` — construção segura e validada

Como o construtor do `InstanceAggregate` é `package-private`, a única forma de criar uma instância é via `InstanceAggregateBuilder`. O builder segue o padrão GoF Builder: acumula os campos via métodos encadeados e só constrói o objeto quando `build()` é chamado — momento em que todas as validações de consistência são executadas.

```java
// InstanceAggregateBuilder.java — construção passo a passo com validação
public final class InstanceAggregateBuilder {

    // Campos acessados package-privately pelo InstanceAggregate
    InstanceId instanceId;
    String accountId;
    String region;
    String availabilityZone;
    ComputeComponent compute;
    NetworkComponent network;
    StorageComponent storage;
    ContextComponent context;
    Map<String, String> tags;
    long createdAt;

    // Campos extras para validação cruzada (não vão para o aggregate diretamente)
    private InstanceType instanceType;  // para validar compatibilidade de arquitetura
    private Image image;                // para validar compatibilidade de arquitetura

    // Métodos encadeados — cada um retorna o próprio builder (fluent API)
    public InstanceAggregateBuilder instanceId(InstanceId instanceId) { ... }
    public InstanceAggregateBuilder accountId(String accountId) { ... }
    public InstanceAggregateBuilder region(String region) { ... }
    // ... demais setters

    /**
     * Constrói o InstanceAggregate após executar todas as validações de consistência.
     * Lança IllegalStateException se qualquer validação falhar.
     */
    public InstanceAggregate build() {
        validateRequiredFields();       // campos obrigatórios presentes?
        validatePrimaryEni();           // existe ao menos uma ENI primária?
        validateRootDisk();             // existe ao menos um BlockDeviceMapping?
        validateAzConsistency();        // AZ da ENI == AZ dos volumes == AZ declarada?
        validateArchitectureCompatibility(); // arquitetura do InstanceType == arquitetura da Image?
        return new InstanceAggregate(this);
    }
}
```

**Por que o construtor é `package-private`?**

Se o construtor fosse `public`, qualquer código poderia criar um `InstanceAggregate` sem passar pelas validações do builder — por exemplo, criando uma instância sem ENI primária, ou com volumes em uma AZ diferente da instância. O construtor `package-private` torna o builder o **único caminho válido** para a criação, garantindo que nenhum `InstanceAggregate` inválido entre no sistema.

As quatro validações do builder protegem invariantes críticas:

| Validação | O que verifica | Exceção se falhar |
|---|---|---|
| `validateRequiredFields()` | Todos os campos obrigatórios estão presentes | `IllegalStateException` |
| `validatePrimaryEni()` | Existe ao menos uma ENI com `isPrimary() == true` | `IllegalStateException` |
| `validateRootDisk()` | Existe ao menos um `BlockDeviceMapping` (disco raiz) | `IllegalStateException` |
| `validateAzConsistency()` | AZ da ENI primária == AZ de todos os volumes == `availabilityZone` declarada | `IllegalStateException` |
| `validateArchitectureCompatibility()` | Arquitetura do `InstanceType` == arquitetura da `Image` (quando ambos fornecidos) | `IllegalStateException` |

**Exemplo de uso no `Orchestrator`:**

```java
// Orchestrator.java — fase ALLOCATED: construção do InstanceAggregate
InstanceAggregate instance = new InstanceAggregateBuilder()
    .instanceId(instanceId)
    .accountId(request.accountId())
    .region(config.region())
    .availabilityZone(resolvedAz)
    .compute(new ComputeComponent(instanceType, instanceType.vCPUs(),
                                  instanceType.memoryMB(), config.vmmProvider()))
    .network(new NetworkComponent(List.of(attachedEni)))
    .storage(new StorageComponent(request.blockDeviceMappings(), allocatedVolumes))
    .context(new ContextComponent(metadataProfile, request.imdsV2Required()))
    .tags(request.tags())
    .instanceType(instanceType)   // para validação de arquitetura
    .image(resolvedImage)         // para validação de arquitetura
    .build();                     // ← aqui todas as validações são executadas
```

Se qualquer validação falhar, o `build()` lança `IllegalStateException` antes de qualquer recurso ser persistido — o Orchestrator captura a exceção e inicia o rollback.

#### `toSummary()` — projeção read-only

O `InstanceAggregate` é rico em detalhes internos: componentes, histórico de eventos, referências a objetos complexos. Mas a maioria dos consumidores — APIs, dashboards, logs — precisa apenas de um subconjunto dessas informações em formato simples.

O método `toSummary()` resolve isso: ele produz um `InstanceSummary`, um `record` Java imutável com apenas os campos mais relevantes para consumo externo:

```java
// InstanceAggregate.java — projeção read-only
/**
 * Retorna um snapshot consolidado e read-only do estado da instância.
 * Use este método para expor dados da instância para APIs e dashboards —
 * nunca exponha o InstanceAggregate diretamente para camadas externas.
 */
public InstanceSummary toSummary() {
    return new InstanceSummary(
        instanceId.getValue(),                      // "i-a1b2c3..."
        accountId,                                  // "tenant-xyz"
        region,                                     // "us-east-1"
        availabilityZone,                           // "us-east-1a"
        state,                                      // RUNNING
        compute.getInstanceType().typeId(),          // "t3.micro"
        compute.getVCPUs(),                         // 2
        compute.getMemoryMB(),                      // 1024
        network.getPrimaryEni().privateIpAddress(), // "10.0.1.42"
        network.getPrimaryEni().publicIpAddress(),  // "54.23.11.200" ou null
        tags,                                       // {"Name": "web-server"}
        createdAt                                   // 1700000000000L
    );
}
```

O `InstanceSummary` é um `record` Java — imutável por definição:

```java
// InstanceSummary.java — projeção read-only do estado da instância
public record InstanceSummary(
    String instanceId,       // identificador da instância
    String accountId,        // tenant dono
    String region,           // região
    String availabilityZone, // AZ
    InstanceState state,     // estado atual
    String instanceTypeId,   // "t3.micro"
    int vCPUs,               // número de vCPUs
    long memoryMB,           // memória em MB
    String privateIpAddress, // IP privado da ENI primária
    String publicIpAddress,  // IP público (nullable)
    Map<String, String> tags,// tags da instância
    long createdAt           // timestamp de criação
) {}
```

**Por que `toSummary()` em vez de expor o aggregate diretamente?**

Expor o `InstanceAggregate` para camadas externas (controllers, serializers, APIs) criaria acoplamento entre a representação interna e a representação pública. Se o aggregate mudar internamente — por exemplo, adicionando um novo componente — todas as camadas externas precisariam ser atualizadas. O `InstanceSummary` é um **contrato estável**: a representação pública pode evoluir independentemente da estrutura interna do aggregate.

Além disso, o `InstanceSummary` é um `record` imutável — não há risco de um consumidor externo modificar acidentalmente o estado da instância ao receber a projeção.

#### Invariantes garantidos pelo aggregate

| Invariante | Como é garantido |
|---|---|
| Todo `InstanceAggregate` começa em `PENDING` | Hardcoded no construtor: `this.state = InstanceState.PENDING` |
| Nenhum aggregate é criado sem ENI primária | `validatePrimaryEni()` no builder |
| Nenhum aggregate é criado sem disco raiz | `validateRootDisk()` no builder |
| AZ da ENI == AZ dos volumes == AZ declarada | `validateAzConsistency()` no builder |
| Arquitetura do tipo == arquitetura da imagem | `validateArchitectureCompatibility()` no builder |
| Mutações de estado passam pela `InstanceStateMachine` | Convenção arquitetural: `setState()` é `public` mas só chamado pela state machine |
| O histórico de eventos cresce monotonicamente | `lifecycleHistory` é uma `ArrayList` sem método de remoção exposto |
| Tags são imutáveis após a criação | `Map.copyOf()` no construtor |

---

> **Próxima seção:** agora que conhecemos o vocabulário do sistema — as entidades que carregam estado — estamos prontos para entender como esse estado evolui ao longo do tempo. A **Seção 4** detalha o ciclo de vida de uma instância: a máquina de estados que governa as transições de `PENDING` até `TERMINATED`, implementada com o padrão State (GoF).

---

## Seção 4: Lifecycle — A Máquina de Estados (State Pattern)

> **Requisitos cobertos:** 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7

Uma instância de computação não existe em um único estado fixo — ela nasce, executa, pode ser pausada, reiniciada e eventualmente destruída. Gerenciar essas transições de forma segura e previsível é o papel da `InstanceStateMachine`, que aplica o padrão **State** (GoF) combinado com o padrão **Observer** (GoF).

---

### O Padrão State — A Analogia do Semáforo Inteligente

Imagine um **semáforo inteligente** em uma esquina movimentada. Ele tem três luzes: verde, amarelo e vermelho. Cada luz tem regras rígidas sobre para qual luz pode mudar:

- **Verde** só pode ir para **amarelo** (não pode pular direto para vermelho)
- **Amarelo** só pode ir para **vermelho**
- **Vermelho** só pode ir para **verde**

Se alguém tentasse fazer o semáforo ir de verde direto para vermelho, o controlador rejeitaria o comando — essa transição não existe no protocolo. O semáforo não precisa de uma lista gigante de `if/else` para verificar isso; cada luz *sabe* para onde pode ir.

O padrão **State** (GoF) aplica exatamente essa ideia ao código: em vez de um `switch` central que verifica o estado atual e decide o que fazer, cada estado é representado por um objeto que encapsula seu próprio comportamento e suas próprias transições permitidas.

No módulo Compute, o "semáforo" é a `InstanceStateMachine`, e cada "luz" é um `InstanceStateHandler` concreto. Quando alguém tenta fazer uma transição inválida — por exemplo, de `TERMINATED` para `RUNNING` — o handler do estado atual rejeita imediatamente, sem precisar de lógica centralizada.

```
Sem o padrão State (problemático):
    if (state == PENDING && target == RUNNING) { ... }
    else if (state == PENDING && target == STOPPING) { throw ... }
    else if (state == RUNNING && target == STOPPING) { ... }
    // ... dezenas de combinações, difícil de manter

Com o padrão State (limpo):
    handlers.get(currentState).allowedTransitions().contains(targetState)
    // cada handler sabe o que é permitido — lógica distribuída e coesa
```

---

### Os 6 Estados do Ciclo de Vida

Uma instância percorre até 6 estados distintos ao longo de sua existência. Cada estado representa uma fase bem definida:

| Estado | Descrição |
|---|---|
| `PENDING` | A instância foi criada e está sendo provisionada — recursos alocados, VM ainda não iniciou |
| `RUNNING` | A VM está em execução e respondendo — estado operacional normal |
| `STOPPING` | Foi solicitada uma parada graceful — a VM está sendo desligada, disco preservado |
| `STOPPED` | A VM está desligada, mas os recursos de disco permanecem alocados — pode ser reiniciada |
| `SHUTTING_DOWN` | Foi solicitado o encerramento definitivo — recursos sendo liberados, processo irreversível |
| `TERMINATED` | A instância foi destruída — estado terminal, sem retorno possível |

> **Nota:** `STOPPING` e `STOPPED` preservam o disco da instância, permitindo reinicialização posterior. `SHUTTING_DOWN` e `TERMINATED` são irreversíveis — todos os recursos são liberados.

---

### Diagrama de Transições de Estado

O diagrama abaixo mostra todas as transições válidas. Setas representam transições permitidas; ausência de seta significa que a transição é proibida e lançará `InvalidInstanceTransitionException`.

```mermaid
stateDiagram-v2
    [*] --> PENDING : instância criada pelo Orchestrator

    PENDING --> RUNNING : VM inicializou com sucesso (HostAgent reporta RUNNING)
    PENDING --> SHUTTING_DOWN : abort precoce (falha no provisionamento)

    RUNNING --> STOPPING : StopInstances solicitado (parada graceful)
    RUNNING --> SHUTTING_DOWN : TerminateInstances solicitado (encerramento forçado)

    STOPPING --> STOPPED : VM desligou com sucesso

    STOPPED --> PENDING : StartInstances solicitado (reinicialização)
    STOPPED --> SHUTTING_DOWN : TerminateInstances solicitado (encerrar instância parada)

    SHUTTING_DOWN --> TERMINATED : recursos liberados, VM destruída

    TERMINATED --> [*] : estado terminal — sem retorno
```

**Leitura do diagrama:**
- `PENDING → RUNNING` é o caminho feliz do provisionamento
- `RUNNING → STOPPING → STOPPED → PENDING` é o ciclo de stop/start (disco preservado)
- Qualquer estado pode ir para `SHUTTING_DOWN` (exceto `TERMINATED`), que sempre leva a `TERMINATED`
- `TERMINATED` não tem saída — é o estado final absoluto

---

### `InstanceStateHandler` — A Interface do Padrão State

Cada estado é representado por uma classe que implementa `InstanceStateHandler`. A interface define três responsabilidades:

```java
// InstanceStateHandler.java — interface do padrão State (GoF)
// Cada estado concreto implementa esta interface
public interface InstanceStateHandler {

    /**
     * Retorna os estados para os quais esta transição é permitida.
     * É aqui que cada estado "sabe" para onde pode ir.
     */
    Set<InstanceState> allowedTransitions();

    /**
     * Hook invocado quando a instância ENTRA neste estado.
     * Usado para efeitos colaterais de entrada (ex: iniciar timer, registrar log).
     * No-op por padrão — implementações concretas sobrescrevem se necessário.
     */
    void onEnter(InstanceAggregate instance);

    /**
     * Hook invocado quando a instância SAI deste estado.
     * Usado para limpeza antes da transição (ex: cancelar timer, liberar lock).
     * No-op por padrão — implementações concretas sobrescrevem se necessário.
     */
    void onExit(InstanceAggregate instance);
}
```

Os hooks `onEnter` e `onExit` são pontos de extensão: hoje são no-op, mas permitem adicionar comportamento específico por estado sem modificar a máquina de estados central. Por exemplo, um `RunningStateHandler` poderia iniciar um timer de billing em `onEnter` e pará-lo em `onExit`.

---

### Handlers Concretos — Transições Permitidas por Estado

A tabela abaixo resume as transições permitidas de cada handler concreto, extraídas diretamente do código-fonte:

| Handler | Estado | Transições Permitidas | Justificativa |
|---|---|---|---|
| `PendingStateHandler` | `PENDING` | `RUNNING`, `SHUTTING_DOWN` | Boot bem-sucedido ou abort precoce |
| `RunningStateHandler` | `RUNNING` | `STOPPING`, `SHUTTING_DOWN` | Parada graceful ou encerramento forçado |
| `StoppingStateHandler` | `STOPPING` | `STOPPED` | Apenas o sucesso da parada |
| `StoppedStateHandler` | `STOPPED` | `PENDING`, `SHUTTING_DOWN` | Reinicialização ou encerramento definitivo |
| `ShuttingDownStateHandler` | `SHUTTING_DOWN` | `TERMINATED` | Apenas a conclusão do encerramento |
| `TerminatedStateHandler` | `TERMINATED` | *(nenhuma)* | Estado terminal — sem saída |

Cada handler é uma classe simples e focada. Veja o `PendingStateHandler` como exemplo:

```java
// PendingStateHandler.java — handler do estado PENDING
public class PendingStateHandler implements InstanceStateHandler {

    // Conjunto imutável de transições permitidas — definido uma única vez
    private static final Set<InstanceState> ALLOWED =
            Set.of(InstanceState.RUNNING, InstanceState.SHUTTING_DOWN);

    @Override
    public Set<InstanceState> allowedTransitions() {
        return ALLOWED;  // PENDING pode ir para RUNNING ou SHUTTING_DOWN
    }

    @Override
    public void onEnter(InstanceAggregate instance) {
        // hook para extensão futura — ex: registrar timestamp de início de boot
    }

    @Override
    public void onExit(InstanceAggregate instance) {
        // hook para extensão futura — ex: calcular duração do provisionamento
    }
}
```

E o `StoppedStateHandler`, que permite reinicialização:

```java
// StoppedStateHandler.java — handler do estado STOPPED
public class StoppedStateHandler implements InstanceStateHandler {

    private static final Set<InstanceState> ALLOWED =
            Set.of(InstanceState.PENDING, InstanceState.SHUTTING_DOWN);
    //              ↑ reiniciar           ↑ encerrar definitivamente

    @Override
    public Set<InstanceState> allowedTransitions() {
        return ALLOWED;
    }

    // onEnter e onExit são no-op — hooks para extensão futura
}
```

---

### `InstanceStateMachine.transition()` — O Fluxo Anotado

O método `transition()` é o coração da máquina de estados. Ele orquestra 6 passos em sequência, garantindo que cada transição seja válida, registrada e notificada:

```java
// InstanceStateMachine.java — método transition() com fluxo anotado
public void transition(InstanceAggregate instance,
                       InstanceState targetState,
                       String reason) {

    // ── Passo 1: Identificar o estado atual e seu handler ──────────────────
    InstanceState currentState = instance.getState();
    InstanceStateHandler currentHandler = handlers.get(currentState);
    // handlers é um EnumMap imutável: PENDING→PendingStateHandler, etc.

    // ── Passo 2: Validar se a transição é permitida ────────────────────────
    if (!currentHandler.allowedTransitions().contains(targetState)) {
        // Lança exceção ANTES de qualquer efeito colateral
        // Garante que transições inválidas nunca corrompem o estado
        throw new InvalidInstanceTransitionException(
                instance.getInstanceId().getValue(), currentState, targetState);
    }

    // ── Passo 3: Notificar saída do estado atual ───────────────────────────
    currentHandler.onExit(instance);
    // Hook de saída: limpeza, cancelamento de timers, etc.

    // ── Passo 4: Atualizar o estado no aggregate ───────────────────────────
    InstanceState previousState = currentState;
    instance.setState(targetState);
    // setState() é chamado no InstanceAggregate — mutação passa pelo Aggregate Root

    // ── Passo 5: Notificar entrada no novo estado ──────────────────────────
    handlers.get(targetState).onEnter(instance);
    // Hook de entrada: inicialização, timers, etc.

    // ── Passo 6: Persistir o evento no repositório ─────────────────────────
    LifecycleEvent event = new LifecycleEvent(
            UUID.randomUUID().toString(),  // eventId único
            instance.getInstanceId().getValue(),
            previousState,                 // de onde veio
            targetState,                   // para onde foi
            System.currentTimeMillis(),    // timestamp da transição
            reason                         // motivo legível por humanos
    );
    repository.append(event);
    // Trilha de auditoria imutável — cada transição fica registrada para sempre

    // ── Passo 7: Notificar todos os LifecycleObservers ─────────────────────
    for (LifecycleObserver observer : observers) {
        observer.onLifecycleEvent(event);
    }
    // MeteringService: inicia/para billing
    // HealthMonitor: rastreia instâncias ativas
    // Orchestrator: avança o workflow de provisionamento
}
```

**Por que a validação vem primeiro?** Se a transição for inválida, a exceção é lançada antes de qualquer `onExit`, `setState` ou persistência. Isso garante que o sistema nunca fica em estado inconsistente — ou a transição acontece completamente, ou não acontece.

**Por que usar `CopyOnWriteArrayList` para os observers?** A lista de observers pode ser modificada (via `addObserver`/`removeObserver`) enquanto o loop de notificação está em execução em outra thread. O `CopyOnWriteArrayList` garante que iterações sobre a lista são sempre seguras, sem `ConcurrentModificationException`.

---

### Observer + State — A Combinação que Fecha o Ciclo

O padrão **Observer** (GoF) é o complemento natural do padrão State aqui. A `InstanceStateMachine` não precisa saber *quem* se importa com as transições — ela apenas notifica todos os observers registrados após cada transição bem-sucedida.

```java
// LifecycleObserver.java — interface do padrão Observer (GoF)
// Implementações: MeteringService, HealthMonitor, Orchestrator
public interface LifecycleObserver {
    void onLifecycleEvent(LifecycleEvent event);
}
```

O `LifecycleEvent` carrega tudo que um observer precisa saber:

```java
// LifecycleEvent.java — registro imutável de uma transição
public record LifecycleEvent(
        String eventId,          // UUID único do evento
        String instanceId,       // qual instância transitou
        InstanceState previousState, // de onde veio
        InstanceState newState,      // para onde foi
        long timestamp,          // quando aconteceu (epoch ms)
        String reason            // por que aconteceu (para auditoria)
) {}
```

Os observers são registrados no `ComputeServiceFactory` durante a montagem do sistema:

```java
// ComputeServiceFactory.java — registro de observers
InstanceStateMachine stateMachine = new InstanceStateMachine(lifecycleEventRepo);
stateMachine.addObserver(meteringService);  // mede uso de recursos por estado
// stateMachine.addObserver(healthMonitor); // rastreia instâncias ativas
// stateMachine.addObserver(orchestrator);  // avança o workflow
```

Cada observer reage de forma independente ao mesmo evento:

- **`MeteringService`**: quando recebe `PENDING → RUNNING`, começa a contabilizar uso de vCPU e memória; quando recebe `RUNNING → STOPPING`, para a contagem.
- **`HealthMonitor`**: quando recebe `PENDING → RUNNING`, registra a instância como ativa para monitoramento de heartbeat; quando recebe `* → TERMINATED`, remove do rastreamento.
- **`Orchestrator`**: quando recebe `PENDING → RUNNING` durante o provisionamento, sabe que o `HostAgent` convergiu e pode avançar o workflow para o estado final.

Essa separação é o benefício central do Observer: adicionar um novo comportamento (ex: enviar notificação por email quando uma instância termina) não requer modificar a `InstanceStateMachine` — basta implementar `LifecycleObserver` e registrá-lo.

---

### Exemplo Completo — Do PENDING ao TERMINATED

Veja como uma instância percorre o ciclo de vida completo, desde o provisionamento até o encerramento definitivo:

```java
// Exemplo: ciclo de vida completo de uma instância
// (simplificado — em produção, cada transição é disparada por componentes diferentes)

InstanceStateMachine stateMachine = new InstanceStateMachine(lifecycleEventRepo);
stateMachine.addObserver(meteringService);

// A instância começa em PENDING (definido no construtor do InstanceAggregate)
InstanceAggregate instance = new InstanceAggregateBuilder()
        .instanceId(InstanceId.generate())
        .accountId("tenant-xyz")
        // ... outros campos
        .build();
// instance.getState() == PENDING

// ── Passo 1: HostAgent reporta que a VM inicializou ───────────────────────
stateMachine.transition(instance, InstanceState.RUNNING, "VM boot completed");
// instance.getState() == RUNNING
// MeteringService.onLifecycleEvent() → inicia billing

// ── Passo 2: Usuário solicita StopInstances ────────────────────────────────
stateMachine.transition(instance, InstanceState.STOPPING, "user requested stop");
// instance.getState() == STOPPING

// ── Passo 3: HostAgent confirma que a VM desligou ─────────────────────────
stateMachine.transition(instance, InstanceState.STOPPED, "VM shutdown confirmed");
// instance.getState() == STOPPED
// MeteringService.onLifecycleEvent() → para billing de CPU/memória

// ── Passo 4: Usuário solicita TerminateInstances ──────────────────────────
stateMachine.transition(instance, InstanceState.SHUTTING_DOWN, "user requested terminate");
// instance.getState() == SHUTTING_DOWN
// Orchestrator inicia liberação de ENI, volumes, PlacementLease

// ── Passo 5: Todos os recursos foram liberados ────────────────────────────
stateMachine.transition(instance, InstanceState.TERMINATED, "all resources released");
// instance.getState() == TERMINATED
// HealthMonitor.onLifecycleEvent() → remove do rastreamento de heartbeat

// ── Tentativa de transição inválida (demonstração) ────────────────────────
try {
    stateMachine.transition(instance, InstanceState.RUNNING, "tentativa inválida");
} catch (InvalidInstanceTransitionException e) {
    // "Invalid transition for instance 'i-abc...': TERMINATED → RUNNING is not allowed"
    // A exceção é lançada pelo TerminatedStateHandler, que tem allowedTransitions() vazio
}

// ── Histórico completo de eventos ─────────────────────────────────────────
List<LifecycleEvent> history = stateMachine.getHistory(instance.getInstanceId().getValue());
// [
//   LifecycleEvent(PENDING → RUNNING,  "VM boot completed"),
//   LifecycleEvent(RUNNING → STOPPING, "user requested stop"),
//   LifecycleEvent(STOPPING → STOPPED, "VM shutdown confirmed"),
//   LifecycleEvent(STOPPED → SHUTTING_DOWN, "user requested terminate"),
//   LifecycleEvent(SHUTTING_DOWN → TERMINATED, "all resources released")
// ]
```

O histórico de eventos é uma trilha de auditoria imutável: cada transição fica registrada no `LifecycleEventRepository` com timestamp e motivo, permitindo reconstruir exatamente o que aconteceu com qualquer instância ao longo de sua vida.

---

### Resumo do Padrão State no Módulo Compute

```mermaid
graph TD
    subgraph StateMachine["InstanceStateMachine"]
        TM["transition(instance, target, reason)"]
        HM["handlers: EnumMap&lt;InstanceState, InstanceStateHandler&gt;"]
        OB["observers: CopyOnWriteArrayList&lt;LifecycleObserver&gt;"]
    end

    subgraph Handlers["Handlers Concretos (padrão State)"]
        PH["PendingStateHandler\nallowed: RUNNING, SHUTTING_DOWN"]
        RH["RunningStateHandler\nallowed: STOPPING, SHUTTING_DOWN"]
        STH["StoppingStateHandler\nallowed: STOPPED"]
        SDH["StoppedStateHandler\nallowed: PENDING, SHUTTING_DOWN"]
        SHH["ShuttingDownStateHandler\nallowed: TERMINATED"]
        TH["TerminatedStateHandler\nallowed: (nenhuma)"]
    end

    subgraph Observers["Observers (padrão Observer)"]
        MS["MeteringService\nbilling por estado"]
        HMO["HealthMonitor\nrastreia instâncias ativas"]
        OR["Orchestrator\navança workflow"]
    end

    TM -->|"handlers.get(currentState)"| HM
    HM --> PH
    HM --> RH
    HM --> STH
    HM --> SDH
    HM --> SHH
    HM --> TH
    TM -->|"observer.onLifecycleEvent(event)"| OB
    OB --> MS
    OB --> HMO
    OB --> OR

    style TM fill:#e0f2f1,stroke:#00695c
    style PH fill:#e3f2fd,stroke:#1565C0
    style RH fill:#e8f5e9,stroke:#2e7d32
    style TH fill:#fce4ec,stroke:#c62828
```

> **Próxima seção:** A Seção 5 detalha o **Admission Control** — como o `AdmissionService` garante idempotência e autorização antes de qualquer efeito colateral no provisionamento.

---

## Seção 5: Admission Control — O Portão de Entrada

### O problema: o que acontece quando a rede falha?

Imagine que você envia uma requisição `RunInstances` para criar 3 instâncias. A rede falha logo depois — você não sabe se o servidor recebeu o pedido ou não. O que você faz? **Reenvia a requisição.**

Sem um mecanismo de proteção, o servidor processaria o pedido duas vezes e criaria **6 instâncias** em vez de 3. Em um sistema de nuvem com centenas de clientes e milhares de requisições por segundo, esse tipo de duplicação seria catastrófico.

Esse é o problema de **idempotência**: a propriedade de que executar a mesma operação múltiplas vezes produz o mesmo resultado que executá-la uma única vez.

```
Sem idempotência:
  Cliente → RunInstances(count=3) → 3 instâncias criadas
  Cliente → RunInstances(count=3) → mais 3 instâncias criadas  ← PROBLEMA

Com idempotência:
  Cliente → RunInstances(count=3, clientToken="abc") → 3 instâncias criadas
  Cliente → RunInstances(count=3, clientToken="abc") → mesmas 3 instâncias retornadas  ← CORRETO
```

### A analogia do departamento jurídico

O `AdmissionService` funciona como o **departamento jurídico de uma construtora**:

Antes de assinar qualquer contrato de obra, o jurídico:
1. **Verifica se o contrato já foi assinado** — se sim, devolve uma cópia sem processar novamente
2. **Confere se o cliente tem autorização** — crédito, permissões, documentação em ordem
3. **Valida os termos do contrato** — o terreno existe? O tipo de construção é válido?
4. **Registra o contrato como intenção imutável** — antes de qualquer obra começar
5. **Arquiva o registro** — para que futuras consultas encontrem o contrato já processado

Só depois de tudo isso o gerente de obras (`Orchestrator`) recebe o sinal para começar.

---

### O fluxo de admissão em 6 passos

O método `AdmissionService.admit()` executa exatamente 6 passos em sequência. Veja o pseudocódigo anotado com o código real:

```java
public AdmissionResult admit(LaunchRequest request, Principal principal) {

    // ── Passo 1: Adquirir lock de processamento ──────────────────────────────
    // Impede que duas threads processem o mesmo ClientToken simultaneamente.
    // Se o lock não for adquirido, outro thread já está processando — rejeita.
    LockResult lock = idempotencyStore.acquireProcessingLock(
            request.accountId(), request.region(), request.clientToken());

    if (!lock.acquired()) {
        throw new AdmissionException(
                "ClientToken '" + request.clientToken() + "' is currently being processed. Retry shortly.");
    }

    try {
        // ── Passo 2: Verificar idempotência ──────────────────────────────────
        // Busca no store se esse ClientToken já foi processado antes.
        Optional<IdempotencyRecord> existing = idempotencyStore.find(
                request.accountId(), request.region(), request.clientToken());

        if (existing.isPresent()) {
            IdempotencyRecord record = existing.get();
            if (!record.payloadHash().equals(request.payloadHash())) {
                // Mesmo token, payload diferente → erro semântico
                throw new IdempotentParameterMismatchException(request.clientToken());
            }
            // Mesmo token, mesmo payload → retorna resultado cacheado
            return deserializeCachedResult(record, request);
        }

        // ── Passo 3: Autorização via PEP/PDP ─────────────────────────────────
        // Verifica se o principal tem permissão compute:RunInstances no recurso.
        enforceAuthorization(principal, request);

        // ── Passo 4: Validar parâmetros ───────────────────────────────────────
        // Verifica se InstanceType, Image, Subnet existem e se os counts são válidos.
        validateParameters(request);

        // ── Passo 5: Persistir LaunchRequest como intenção imutável ──────────
        // ANTES de qualquer efeito colateral (criar ENI, alocar volume, etc.)
        launchRequestRepository.save(request);

        // ── Passo 6: Alocar IDs e armazenar registro de idempotência ─────────
        List<String> instanceIds = allocateInstanceIds(request.minCount());
        String resultJson = buildResultJson(instanceIds);
        idempotencyStore.save(
                request.accountId(), request.region(), request.clientToken(),
                request.payloadHash(), resultJson);

        return new AdmissionResult(request, instanceIds, false);

    } finally {
        // Lock sempre liberado — mesmo em caso de exceção
        idempotencyStore.releaseProcessingLock(
                request.accountId(), request.region(), request.clientToken());
    }
}
```

O diagrama abaixo mostra o fluxo de decisão:

```mermaid
flowchart TD
    A[admit chamado] --> B[Passo 1: acquireProcessingLock]
    B --> C{Lock adquirido?}
    C -- Não --> D[AdmissionException: retry shortly]
    C -- Sim --> E[Passo 2: idempotencyStore.find]
    E --> F{Registro existe?}
    F -- Sim, hash diferente --> G[IdempotentParameterMismatchException]
    F -- Sim, hash igual --> H[Retorna resultado cacheado]
    F -- Não --> I[Passo 3: enforceAuthorization]
    I --> J{Autorizado?}
    J -- Não --> K[AccessDeniedException]
    J -- Sim --> L[Passo 4: validateParameters]
    L --> M{Parâmetros válidos?}
    M -- Não --> N[AdmissionException]
    M -- Sim --> O[Passo 5: launchRequestRepository.save]
    O --> P[Passo 6: allocateInstanceIds + idempotencyStore.save]
    P --> Q[AdmissionResult retornado]
    D & G & K & N & H & Q --> R[finally: releaseProcessingLock]
```

---

### ClientToken: o mecanismo de idempotência

O `ClientToken` é uma **string opaca fornecida pelo cliente** que identifica unicamente uma requisição lógica. É o cliente quem gera e controla esse token — tipicamente um UUID.

```java
// LaunchRequest.java
public record LaunchRequest(
        String requestId,      // ID interno gerado pelo sistema
        String accountId,      // conta do cliente
        String region,         // região AWS-like (ex: "us-east-1")
        String clientToken,    // ← token de idempotência fornecido pelo cliente
        String instanceTypeId,
        String imageId,
        String subnetId,
        // ...
        String payloadHash     // hash canônico de todos os parâmetros relevantes
) {}
```

**Como funciona na prática:**

| Cenário | ClientToken | payloadHash | Resultado |
|---------|-------------|-------------|-----------|
| Primeira requisição | `"req-abc-123"` | `"hash-xyz"` | Processado normalmente |
| Retry idêntico | `"req-abc-123"` | `"hash-xyz"` | Resultado cacheado retornado |
| Mesmo token, parâmetros diferentes | `"req-abc-123"` | `"hash-diferente"` | `IdempotentParameterMismatchException` |
| Token novo | `"req-def-456"` | qualquer | Processado normalmente |

**O que é `IdempotentParameterMismatchException`?**

Quando o mesmo `ClientToken` chega com um `payloadHash` diferente, o sistema detecta uma inconsistência semântica: o cliente está tentando usar o mesmo "número de protocolo" para dois contratos diferentes. Isso é um erro do cliente, não uma falha transiente:

```java
// IdempotentParameterMismatchException.java
public class IdempotentParameterMismatchException extends Exception {

    public IdempotentParameterMismatchException(String clientToken) {
        super("ClientToken '" + clientToken
                + "' already exists with a different payload. "
                + "Idempotent requests must use identical parameters.");
    }
}
```

> **Regra de ouro**: se você quer reenviar uma requisição com segurança, use o **mesmo** `ClientToken` com os **mesmos** parâmetros. Se quiser criar instâncias diferentes, use um `ClientToken` novo.

---

### IdempotencyStore e o lock de processamento

O `IdempotencyStore` é o repositório que guarda os registros de idempotência. Ele usa um `ConcurrentHashMap` para lookup O(1) e integra com o `LockManager` para evitar race conditions.

```java
// IdempotencyStore.java
public final class IdempotencyStore {

    /** TTL padrão: 24 horas. Registros expirados são removidos lazily. */
    public static final long DEFAULT_TTL_MS = 24L * 60 * 60 * 1000;

    /** Duração do lock enquanto uma requisição está sendo processada: 30 segundos. */
    private static final long PROCESSING_LOCK_MS = 30_000L;

    private final Map<String, IdempotencyRecord> store = new ConcurrentHashMap<>();
    private final LockManager lockManager;
    private final long ttlMs;

    public LockResult acquireProcessingLock(String accountId, String region, String clientToken) {
        // Chave do lock: escopo completo para evitar colisões entre contas/regiões
        String lockKey = "idempotency:" + accountId + ":" + region + ":" + clientToken;
        return lockManager.acquire(lockKey, LOCK_HOLDER, PROCESSING_LOCK_MS);
    }
}
```

**Por que o lock é necessário?**

Sem o lock, duas threads poderiam processar o mesmo `ClientToken` simultaneamente:

```
Thread A: find("req-abc") → vazio → começa a processar...
Thread B: find("req-abc") → vazio → começa a processar...  ← race condition!
Thread A: save("req-abc", resultado-A)
Thread B: save("req-abc", resultado-B)  ← sobrescreve resultado-A!
```

Com o lock, apenas uma thread processa por vez:

```
Thread A: acquireProcessingLock("req-abc") → adquirido ✓
Thread B: acquireProcessingLock("req-abc") → não adquirido → AdmissionException (retry)
Thread A: processa, salva resultado, releaseProcessingLock
Thread B: (no retry) acquireProcessingLock("req-abc") → adquirido ✓
Thread B: find("req-abc") → encontrado → retorna resultado cacheado
```

O lock tem TTL de **30 segundos** — se o processo morrer no meio do processamento, o lock expira automaticamente e outro thread pode tentar novamente.

**O `IdempotencyRecord`** armazena tudo que é necessário para reconstruir a resposta:

```java
// IdempotencyRecord.java
public record IdempotencyRecord(
        String accountId,
        String region,
        String clientToken,
        String payloadHash,   // para detectar IdempotentParameterMismatch
        String resultJson,    // resultado serializado para retornar no cache
        long createdAt,
        long expiresAt        // TTL: createdAt + 24h
) {
    /** Registros expirados são removidos lazily no próximo find(). */
    public boolean isExpired() {
        return System.currentTimeMillis() > expiresAt;
    }
}
```

---

### As 5 validações de parâmetros

O `validateParameters()` executa 5 verificações em sequência. Qualquer falha lança `AdmissionException` com uma mensagem descritiva:

```java
private void validateParameters(LaunchRequest request) throws AdmissionException {

    // Validação 1: InstanceType existe no catálogo
    if (instanceTypeRepository.findById(request.instanceTypeId()).isEmpty()) {
        throw new AdmissionException(
                "Invalid parameter 'instanceTypeId': instance type '"
                        + request.instanceTypeId() + "' does not exist.");
    }

    // Validação 2: Image (AMI) existe e está disponível
    if (imageRepository.findById(request.imageId()).isEmpty()) {
        throw new AdmissionException(
                "Invalid parameter 'imageId': image '"
                        + request.imageId() + "' does not exist or is unavailable.");
    }

    // Validação 3: Subnet existe no módulo VPC
    if (subnetRepository.findById(request.subnetId()).isEmpty()) {
        throw new AdmissionException(
                "Invalid parameter 'subnetId': subnet '"
                        + request.subnetId() + "' does not exist.");
    }

    // Validação 4: minCount >= 1
    if (request.minCount() < 1) {
        throw new AdmissionException(
                "Invalid parameter 'minCount': must be at least 1, got " + request.minCount() + ".");
    }

    // Validação 5: maxCount >= minCount
    if (request.maxCount() < request.minCount()) {
        throw new AdmissionException(
                "Invalid parameter 'maxCount': must be >= minCount (" + request.minCount()
                        + "), got " + request.maxCount() + ".");
    }
}
```

Resumindo em uma tabela:

| # | Parâmetro | Condição de erro | Exceção |
|---|-----------|-----------------|---------|
| 1 | `instanceTypeId` | Tipo não existe no catálogo | `AdmissionException` |
| 2 | `imageId` | Imagem não existe ou indisponível | `AdmissionException` |
| 3 | `subnetId` | Subnet não existe no VPC | `AdmissionException` |
| 4 | `minCount` | `minCount < 1` | `AdmissionException` |
| 5 | `maxCount` | `maxCount < minCount` | `AdmissionException` |

> **Nota**: a autorização (Passo 3) acontece **antes** das validações de parâmetros (Passo 4). Isso é intencional: não faz sentido revelar se um `instanceTypeId` existe para um cliente que não tem permissão de criar instâncias.

---

### Por que o LaunchRequest é persistido antes de qualquer efeito colateral?

O Passo 5 — `launchRequestRepository.save(request)` — acontece **antes** de qualquer operação que modifique o estado do sistema (criar ENI, alocar volume, iniciar VM).

Isso garante duas propriedades fundamentais:

**1. Rastreabilidade**: se o sistema falhar após a persistência mas antes de completar o provisionamento, o `LaunchRequest` serve como evidência da intenção do cliente. O `Orchestrator` pode consultar requisições pendentes e retomar o trabalho.

**2. Imutabilidade da intenção**: o `LaunchRequest` é um record Java — imutável por design. Uma vez persistido, ele representa exatamente o que o cliente pediu, sem modificações. Isso é essencial para auditoria e para o mecanismo de idempotência (o `payloadHash` é calculado sobre os campos do record).

```
Linha do tempo de uma requisição bem-sucedida:

t=0  admit() chamado
t=1  lock adquirido
t=2  idempotency check: não encontrado
t=3  autorização: aprovada
t=4  validação: parâmetros OK
t=5  ← LaunchRequest persistido (ponto de não-retorno)
t=6  instanceIds alocados
t=7  idempotency record salvo
t=8  lock liberado
t=9  AdmissionResult retornado ao Orchestrator
t=10 Orchestrator começa o provisionamento (efeitos colaterais)
```

Se o sistema falhar em t=10 ou depois, o `LaunchRequest` em t=5 garante que o `Orchestrator` pode recuperar e continuar. Se falhar antes de t=5, nenhum estado foi modificado — a requisição pode ser reenviada com segurança.

---

> **Próxima seção**: agora que a requisição foi admitida e os IDs de instância foram alocados, o `Orchestrator` precisa decidir **onde** essas instâncias vão rodar. Isso é responsabilidade do `PlacementService`, que usa o padrão Strategy para selecionar o host ideal — veja a **Seção 6: Placement — Onde a Instância Vai Rodar**.

---

## Seção 6: Placement — Onde a Instância Vai Rodar (Strategy Pattern)

A admissão garantiu que a requisição é válida e idempotente. Os IDs de instância foram alocados. Agora vem a pergunta mais concreta: **em qual máquina física essa instância vai rodar?**

Essa é a responsabilidade do `PlacementService`. Ele implementa um algoritmo de duas fases — filtro e pontuação — e emite um `PlacementLease` que reserva capacidade no host escolhido de forma transacional.

---

### 6.1 O Padrão Strategy — Algoritmos Intercambiáveis

#### A Analogia do GPS

Imagine um aplicativo de GPS que oferece três modos de rota:

- **Menor distância**: minimiza quilômetros percorridos
- **Menor tempo**: prefere vias rápidas mesmo que mais longas
- **Evitar pedágios**: exclui rodovias pagas, mesmo que mais lentas

O destino é o mesmo. O mapa é o mesmo. O que muda é o **algoritmo de decisão** sobre qual caminho seguir. Você pode trocar o modo sem mudar o aplicativo — o GPS não precisa saber qual algoritmo está ativo, só precisa chamar "calcular rota".

O padrão **Strategy** (GoF) formaliza exatamente isso: define uma família de algoritmos, encapsula cada um em uma classe separada, e os torna intercambiáveis. O contexto (o GPS, o `PlacementService`) delega a decisão para a estratégia configurada.

No placement de instâncias, o "destino" é encontrar um host adequado. O que muda é **como os candidatos são ranqueados** após o filtro:

| Estratégia | Objetivo | Analogia |
|---|---|---|
| `SpreadStrategy` | Distribuir instâncias em hosts diferentes | GPS "evitar congestionamento" |
| `BinPackStrategy` | Concentrar instâncias em menos hosts | GPS "menor distância" |

#### A Interface `PlacementStrategy`

```java
/**
 * Strategy (GoF) for scoring host candidates during placement.
 * Implementations define how candidates are ranked after the filtering phase.
 */
public interface PlacementStrategy {

    /** Unique name of this strategy (e.g. "spread", "bin-pack"). */
    String name();

    /**
     * Ranks the already-filtered host candidates from most to least preferred.
     *
     * @param candidates hosts that passed all hard-constraint filters
     * @param constraints placement constraints (PlacementGroup, AZ, etc.)
     * @return a new list ordered by descending preference (index 0 = best)
     */
    List<HostCandidate> score(List<HostCandidate> candidates, PlacementConstraints constraints);
}
```

Dois métodos, responsabilidade única: identificar-se (`name()`) e ranquear candidatos (`score()`). O `PlacementService` não sabe qual implementação está ativa — ele só chama `strategy.score(candidates, constraints)`.

---

### 6.2 As Duas Implementações

#### `SpreadStrategy` — Distribuir para Maximizar Tolerância a Falhas

O objetivo é colocar cada nova instância em um host diferente. Se um host falhar, apenas as instâncias naquele host são afetadas — as demais continuam rodando em outros hosts.

**Heurística de pontuação**: prefere hosts com **mais** vCPUs disponíveis (menos utilizados). Assim, cada instância tende a cair em um host diferente enquanto houver capacidade.

```java
public final class SpreadStrategy implements PlacementStrategy {

    @Override
    public String name() {
        return "spread";
    }

    /**
     * Ordena por vCPUs disponíveis decrescente (mais capacidade livre primeiro).
     * Empates: memória disponível decrescente, depois hostId para determinismo.
     */
    @Override
    public List<HostCandidate> score(List<HostCandidate> candidates, PlacementConstraints constraints) {
        List<HostCandidate> sorted = new ArrayList<>(candidates);
        sorted.sort(
            Comparator.comparingInt(HostCandidate::availableVCPUs).reversed()
                .thenComparing(Comparator.comparingLong(HostCandidate::availableMemoryMB).reversed())
                .thenComparing(HostCandidate::hostId)
        );
        return sorted;
    }
}
```

**Quando usar**: workloads que precisam de alta disponibilidade — se um host cair, o impacto é minimizado porque as instâncias estão espalhadas.

#### `BinPackStrategy` — Consolidar para Minimizar Fragmentação

O objetivo é encher os hosts mais utilizados antes de usar novos hosts. Isso reduz a fragmentação de recursos: em vez de ter 10 hosts com 20% de utilização cada, você tem 2 hosts com 100% e 8 hosts livres (que podem ser desligados para economizar energia).

**Heurística de pontuação**: prefere hosts com **menos** vCPUs disponíveis (mais utilizados). Assim, hosts parcialmente cheios são completados antes de novos hosts serem usados.

```java
public final class BinPackStrategy implements PlacementStrategy {

    @Override
    public String name() {
        return "bin-pack";
    }

    /**
     * Ordena por vCPUs disponíveis crescente (menos capacidade livre primeiro).
     * Empates: memória disponível crescente, depois hostId para determinismo.
     */
    @Override
    public List<HostCandidate> score(List<HostCandidate> candidates, PlacementConstraints constraints) {
        List<HostCandidate> sorted = new ArrayList<>(candidates);
        sorted.sort(
            Comparator.comparingInt(HostCandidate::availableVCPUs)
                .thenComparingLong(HostCandidate::availableMemoryMB)
                .thenComparing(HostCandidate::hostId)
        );
        return sorted;
    }
}
```

**Quando usar**: ambientes de desenvolvimento ou batch onde disponibilidade não é crítica, mas eficiência de recursos importa.

#### Comparação Visual

```
Fleet com 4 hosts (cada um com 8 vCPUs):

Após colocar 4 instâncias de 2 vCPUs cada:

SpreadStrategy (espalhar):          BinPackStrategy (consolidar):
┌──────────┐ ┌──────────┐           ┌──────────┐ ┌──────────┐
│ host-1   │ │ host-2   │           │ host-1   │ │ host-2   │
│ ██░░░░░░ │ │ ██░░░░░░ │           │ ████████ │ │ ░░░░░░░░ │
│ 2/8 vCPU │ │ 2/8 vCPU │           │ 8/8 vCPU │ │ 0/8 vCPU │
└──────────┘ └──────────┘           └──────────┘ └──────────┘
┌──────────┐ ┌──────────┐           ┌──────────┐ ┌──────────┐
│ host-3   │ │ host-4   │           │ host-3   │ │ host-4   │
│ ██░░░░░░ │ │ ██░░░░░░ │           │ ░░░░░░░░ │ │ ░░░░░░░░ │
│ 2/8 vCPU │ │ 2/8 vCPU │           │ 0/8 vCPU │ │ 0/8 vCPU │
└──────────┘ └──────────┘           └──────────┘ └──────────┘

4 hosts utilizados                  1 host utilizado, 3 podem ser desligados
```

---

### 6.3 Fase 1 — Filtro: Hard Constraints

Antes de qualquer ranqueamento, o `PlacementService` elimina hosts que **não podem** receber a instância. Essas são as *hard constraints* — restrições absolutas, sem negociação.

O método `filter()` aplica seis verificações em sequência via stream:

```java
private List<HostCandidate> filter(
        List<HostCandidate> all,
        PlacementConstraints constraints,
        PlacementGroup group) {

    Set<String> usedByGroup = group != null && group.type() == PlacementGroupType.SPREAD
            ? placementGroupHosts.getOrDefault(group.groupId(), Set.of())
            : Set.of();

    return all.stream()
            .filter(h -> hasEnoughCapacity(h, constraints))   // 1. Capacidade
            .filter(h -> matchesAZ(h, constraints))           // 2. Availability Zone
            .filter(h -> !isUnderMaintenance(h))              // 3. Manutenção
            .filter(h -> matchesTenancy(h, constraints))      // 4. Tenancy
            .filter(h -> matchesHardwareProfile(h, constraints)) // 5. Hardware profile
            .filter(h -> !usedByGroup.contains(h.hostId()))   // 6. PlacementGroup SPREAD
            .collect(Collectors.toList());
}
```

Cada filtro tem uma razão clara para eliminar um host:

#### Filtro 1 — Capacidade de vCPUs e Memória

```java
private boolean hasEnoughCapacity(HostCandidate host, PlacementConstraints constraints) {
    return host.availableVCPUs() >= constraints.requiredVCPUs()
            && host.availableMemoryMB() >= constraints.requiredMemoryMB();
}
```

**Exemplo de eliminação**: instância `t3.large` precisa de 2 vCPUs e 8.192 MB. Um host com 1 vCPU disponível ou 4.096 MB disponíveis é eliminado imediatamente — não há como comprimir recursos físicos.

#### Filtro 2 — Availability Zone

```java
private boolean matchesAZ(HostCandidate host, PlacementConstraints constraints) {
    String requiredAZ = constraints.requiredAZ();
    return requiredAZ == null || requiredAZ.isEmpty()
            || requiredAZ.equals(host.availabilityZone());
}
```

**Exemplo de eliminação**: cliente pediu `az=us-east-1a`. Um host em `us-east-1b` é eliminado. A AZ determina a proximidade física com outros recursos (banco de dados, load balancer) — colocar a instância na AZ errada aumentaria latência de rede.

#### Filtro 3 — Manutenção

```java
private boolean isUnderMaintenance(HostCandidate host) {
    return "true".equalsIgnoreCase(host.metadata().get("maintenance"));
}
```

**Exemplo de eliminação**: um host com `metadata["maintenance"] = "true"` está sendo atualizado pelo time de infraestrutura. Colocar uma nova instância nele seria problemático — o host pode ser reiniciado a qualquer momento.

#### Filtro 4 — Tenancy

```java
private boolean matchesTenancy(HostCandidate host, PlacementConstraints constraints) {
    String requiredTenancy = constraints.tenancy();
    if (requiredTenancy == null || requiredTenancy.isEmpty()) {
        return true;
    }
    String hostTenancy = host.metadata().getOrDefault("tenancy", "default");
    return requiredTenancy.equals(hostTenancy);
}
```

**Exemplo de eliminação**: cliente com requisito de compliance pediu `tenancy=dedicated` (host exclusivo para o tenant). Um host com `tenancy=default` (compartilhado) é eliminado — instâncias de outros tenants já rodam nele.

#### Filtro 5 — Hardware Profile

```java
private boolean matchesHardwareProfile(HostCandidate host, PlacementConstraints constraints) {
    String requiredProfile = constraints.hardwareProfile();
    if (requiredProfile == null || requiredProfile.isEmpty()) {
        return true;
    }
    String hostProfile = host.metadata().getOrDefault("hardwareProfile", "general");
    return requiredProfile.equals(hostProfile);
}
```

**Exemplo de eliminação**: instância do tipo `p3.2xlarge` (GPU) requer `hardwareProfile=gpu`. Um host com `hardwareProfile=general` (sem GPU) é eliminado — o workload de machine learning não conseguiria rodar.

#### Filtro 6 — PlacementGroup SPREAD

```java
Set<String> usedByGroup = group != null && group.type() == PlacementGroupType.SPREAD
        ? placementGroupHosts.getOrDefault(group.groupId(), Set.of())
        : Set.of();

// ...
.filter(h -> !usedByGroup.contains(h.hostId()))
```

**Exemplo de eliminação**: um `PlacementGroup` do tipo `SPREAD` garante que cada instância do grupo fique em um host diferente. Se `host-3` já tem uma instância do grupo `pg-web-tier`, ele é eliminado para as próximas instâncias do mesmo grupo — mesmo que tenha capacidade sobrando.

#### Resumo dos Filtros

| # | Filtro | Condição de eliminação | Motivo |
|---|---|---|---|
| 1 | Capacidade | `availableVCPUs < required` ou `availableMemoryMB < required` | Recursos físicos insuficientes |
| 2 | Availability Zone | `host.az != constraints.az` | Proximidade de rede com outros recursos |
| 3 | Manutenção | `metadata["maintenance"] == "true"` | Host pode ser reiniciado a qualquer momento |
| 4 | Tenancy | `host.tenancy != constraints.tenancy` | Isolamento de tenant (compliance) |
| 5 | Hardware Profile | `host.hardwareProfile != constraints.hardwareProfile` | Hardware incompatível com o workload |
| 6 | PlacementGroup SPREAD | Host já usado por outra instância do grupo | Garantia de distribuição em hosts distintos |

---

### 6.4 Fase 2 — Score: Ranqueamento dos Candidatos

Após o filtro, os hosts sobreviventes são **todos tecnicamente aptos** para receber a instância. A Fase 2 decide qual deles é o **mais preferível** de acordo com a estratégia configurada.

```java
// Phase 2: score
List<HostCandidate> ranked = strategy.score(candidates, constraints);
```

O `PlacementService` delega completamente para a estratégia. Ele não sabe se é `SpreadStrategy` ou `BinPackStrategy` — só recebe a lista ordenada de volta.

Após o ranqueamento, o serviço tenta adquirir um lock no host de maior preferência (índice 0). Se o lock falhar (outro thread está colocando uma instância no mesmo host simultaneamente), ele tenta o próximo candidato, e assim por diante:

```java
// Tenta cada candidato em ordem de preferência até conseguir um lock
for (HostCandidate host : ranked) {
    String lockKey = "placement:" + host.hostId() + ":" + instanceId;
    LockResult result = lockManager.acquire(lockKey, HOLDER_ID, leaseDurationMs);

    if (result.acquired()) {
        // Lock adquirido — emite o PlacementLease
        long now = System.currentTimeMillis();
        return new PlacementLease(
                UUID.randomUUID().toString(),
                host.hostId(),
                instanceId,
                constraints.requiredVCPUs(),
                constraints.requiredMemoryMB(),
                now + leaseDurationMs,
                now,
                lockKey
        );
    }
}
```

---

### 6.5 O `PlacementLease` — O Contrato de Reserva

Imagine que você encontrou o apartamento perfeito e quer garantir que ninguém mais o alugue enquanto você assina o contrato. Você paga um sinal — uma reserva com prazo. Se você não assinar dentro do prazo, a reserva expira e o apartamento fica disponível novamente.

O `PlacementLease` é exatamente isso: uma **reserva transacional de capacidade** em um host específico.

```java
/**
 * Reserva transacional de capacidade em um host, com prazo de expiração.
 * Deve ser confirmada antes de expiresAt ou a capacidade é liberada.
 */
public record PlacementLease(
        String leaseId,          // identificador único da reserva
        String hostId,           // host reservado
        String instanceId,       // instância que reservou
        int reservedVCPUs,       // vCPUs reservadas
        long reservedMemoryMB,   // memória reservada em MB
        long expiresAt,          // timestamp de expiração (epoch ms)
        long createdAt,          // timestamp de criação (epoch ms)
        String lockKey           // chave do lock no LockManager
) {
    /** Retorna true se a reserva já passou do prazo de expiração. */
    public boolean isExpired() {
        return System.currentTimeMillis() > expiresAt;
    }
}
```

#### Por que o Lease é Necessário?

Sem o lease, haveria um problema clássico de concorrência: **double-booking**.

```
Cenário sem lease (problemático):

Thread A: filtra hosts → host-5 tem 4 vCPUs livres → escolhe host-5
Thread B: filtra hosts → host-5 tem 4 vCPUs livres → escolhe host-5
Thread A: coloca instância-1 no host-5 (usa 4 vCPUs)
Thread B: coloca instância-2 no host-5 (usa 4 vCPUs)
Resultado: host-5 com -4 vCPUs disponíveis → overcommit!
```

O `LockManager` garante que apenas um thread por vez pode reservar capacidade em um host para uma instância específica. O lock é adquirido **antes** de emitir o lease e liberado apenas quando:

1. O `Orchestrator` confirma que a instância foi provisionada com sucesso (o host agent assumiu a responsabilidade), ou
2. O rollback libera o lease explicitamente via `PlacementService.release(lease)`, ou
3. O TTL expira (60 segundos por padrão) — proteção contra crashes do Orchestrator

#### Ciclo de Vida do Lease

```
PlacementService.schedule()
        │
        ▼
LockManager.acquire(lockKey)  ←── TTL: 60s
        │
        ▼
PlacementLease emitido
        │
        ├─── Sucesso ──► Orchestrator confirma provisionamento
        │                       │
        │                       ▼
        │               PlacementService.release(lease)
        │               LockManager.release(lockKey)
        │
        └─── Falha ───► Orchestrator chama release() no rollback
                                │
                                ▼
                        LockManager.release(lockKey)
                        (ou TTL expira automaticamente)
```

---

### 6.6 Quando Nenhum Host Satisfaz as Constraints

Se a Fase 1 eliminar todos os hosts, a lista de candidatos fica vazia. O `PlacementService` lança `InsufficientCapacityException` com uma mensagem detalhada:

```java
if (candidates.isEmpty()) {
    throw new InsufficientCapacityException(
            "No host satisfies placement constraints for instance '" + instanceId
                    + "': requiredVCPUs=" + constraints.requiredVCPUs()
                    + ", requiredMemoryMB=" + constraints.requiredMemoryMB()
                    + ", az=" + constraints.requiredAZ()
                    + ", tenancy=" + constraints.tenancy()
                    + ", hardwareProfile=" + constraints.hardwareProfile());
}
```

Há também um segundo cenário de falha: todos os candidatos passaram no filtro, mas o `LockManager` não conseguiu adquirir lock em nenhum deles (todos estão sendo usados por outros threads simultaneamente):

```java
// Todos os candidatos ranqueados foram tentados, nenhum lock adquirido
throw new InsufficientCapacityException(
        "Could not acquire placement lock for instance '" + instanceId
                + "': all candidate hosts are currently locked.");
```

```java
/**
 * Lançada quando nenhum host satisfaz todas as hard constraints de placement.
 */
public final class InsufficientCapacityException extends Exception {

    public InsufficientCapacityException(String message) {
        super(message);
    }
}
```

O `Orchestrator` captura essa exceção e decide se deve:
- **Retentar** (falha transiente — todos os hosts estavam temporariamente bloqueados)
- **Falhar o workflow** com estado `FAILED` (falha permanente — capacidade genuinamente insuficiente)

---

### 6.7 Visão Geral do Fluxo Completo

```mermaid
flowchart TD
    A[PlacementService.schedule] --> B[hostRepository.findAll]
    B --> C[Fase 1: Filtro]

    C --> C1{Capacidade OK?}
    C1 -- Não --> ELIM1[Eliminar host]
    C1 -- Sim --> C2{AZ correta?}

    C2 -- Não --> ELIM2[Eliminar host]
    C2 -- Sim --> C3{Em manutenção?}

    C3 -- Sim --> ELIM3[Eliminar host]
    C3 -- Não --> C4{Tenancy OK?}

    C4 -- Não --> ELIM4[Eliminar host]
    C4 -- Sim --> C5{Hardware OK?}

    C5 -- Não --> ELIM5[Eliminar host]
    C5 -- Sim --> C6{PlacementGroup SPREAD?}

    C6 -- Host já usado --> ELIM6[Eliminar host]
    C6 -- OK --> PASS[Host sobrevive ao filtro]

    PASS --> D{Candidatos vazios?}
    D -- Sim --> FAIL[InsufficientCapacityException]
    D -- Não --> E[Fase 2: strategy.score]

    E --> F[Tentar lock no melhor candidato]
    F --> G{Lock adquirido?}
    G -- Sim --> H[Emitir PlacementLease]
    G -- Não --> I{Mais candidatos?}
    I -- Sim --> F
    I -- Não --> FAIL2[InsufficientCapacityException\ntodos os hosts bloqueados]
```

---

### 6.8 `PlacementConstraints` e `HostCandidate`

Para completar o vocabulário do placement, dois records auxiliares:

```java
/**
 * Constraints usadas para filtrar e pontuar candidatos durante o placement.
 * Campos nulos representam constraints opcionais (sem restrição).
 */
public record PlacementConstraints(
        String requiredAZ,          // AZ obrigatória (null = qualquer AZ)
        String placementGroupId,    // ID do PlacementGroup (null = sem grupo)
        int requiredVCPUs,          // vCPUs mínimas necessárias
        long requiredMemoryMB,      // memória mínima necessária em MB
        String hardwareProfile,     // perfil de hardware (null = qualquer)
        String tenancy              // tenancy requerida (null = qualquer)
) {}
```

```java
/**
 * Representa um host físico candidato ao placement,
 * incluindo capacidade disponível atual e metadados.
 */
public record HostCandidate(
        String hostId,              // identificador único do host
        String availabilityZone,    // AZ onde o host está localizado
        int availableVCPUs,         // vCPUs livres no momento
        long availableMemoryMB,     // memória livre em MB no momento
        int totalVCPUs,             // capacidade total de vCPUs do host
        long totalMemoryMB,         // capacidade total de memória do host
        Map<String, String> metadata // metadados: tenancy, hardwareProfile, maintenance
) {}
```

Os metadados do `HostCandidate` são a fonte de verdade para os filtros de manutenção, tenancy e hardware profile. O `HostRepository` é responsável por manter esses dados atualizados conforme o estado real dos hosts muda.

---

### 6.9 `PlacementGroup` — Agrupamento Lógico de Instâncias

```java
/**
 * Agrupamento lógico que influencia a estratégia de placement.
 */
public record PlacementGroup(
        String groupId,
        String groupName,
        PlacementGroupType type
) {}

public enum PlacementGroupType {
    CLUSTER,    // instâncias devem compartilhar a mesma AZ (baixa latência)
    SPREAD,     // cada instância deve ficar em um host distinto (alta disponibilidade)
    PARTITION   // instâncias divididas em partições, cada partição em hosts distintos
}
```

O tipo `SPREAD` é o único com lógica ativa no filtro atual — o `PlacementService` rastreia quais hosts já foram usados por cada grupo e os exclui para instâncias subsequentes do mesmo grupo.

---

> **Próxima seção**: com o `PlacementLease` em mãos, o `Orchestrator` sabe exatamente em qual host a instância vai rodar. Agora começa a fase de alocação de recursos: criar a ENI, alocar volumes, construir o `InstanceAggregate` e entregar o `DesiredInstanceSpec` ao `HostAgent`. Veja a **Seção 7: Orchestrator — O Maestro do Provisionamento**.

---

## Seção 7: Orchestrator — O Maestro do Provisionamento

Se a `ComputeAPI` é o balcão de atendimento e o `PlacementService` é o engenheiro de terrenos, o `Orchestrator` é o **gerente de obras**: ele recebe o pedido aprovado, coordena cada equipe na ordem certa, e garante que — se algo der errado no meio do caminho — tudo seja desfeito de forma limpa.

O `Orchestrator` implementa o workflow de `RunInstances` como uma **máquina de estados finita**. Cada fase tem um estado bem definido, e toda transição é registrada como um `WorkflowEvent` imutável — formando uma trilha de auditoria completa do provisionamento.

---

### 7.1 Diagrama de Estados do Workflow

O workflow percorre oito estados no caminho feliz, mais dois estados de erro para o caminho de rollback:

```mermaid
stateDiagram-v2
    [*] --> ACCEPTED : RunInstances recebido

    ACCEPTED --> ADMITTED : AdmissionService.admit() ✓
    ACCEPTED --> FAILED : admit() lança exceção

    ADMITTED --> RESOLVED : InstanceType + Image + AZ resolvidos

    RESOLVED --> SCHEDULED : PlacementService.schedule() ✓
    RESOLVED --> ROLLBACK_PENDING : InsufficientCapacityException

    SCHEDULED --> ALLOCATED : ENI + volumes criados, InstanceAggregate persistido
    SCHEDULED --> ROLLBACK_PENDING : falha na alocação de recursos

    ALLOCATED --> PROVISIONING : DesiredInstanceSpec entregue ao HostAgent
    ALLOCATED --> ROLLBACK_PENDING : HostAgent não encontrado

    PROVISIONING --> BOOTING : agent.reconcile() iniciado
    PROVISIONING --> ROLLBACK_PENDING : falha no reconcile()

    BOOTING --> RUNNING : agent.getObservedState() == RUNNING
    BOOTING --> ROLLBACK_PENDING : timeout de convergência

    ROLLBACK_PENDING --> FAILED : recursos liberados (lease → ENI → volumes)

    RUNNING --> [*]
    FAILED --> [*]
```

#### WorkflowEvents como trilha de auditoria

Cada seta no diagrama acima corresponde a um `WorkflowEvent` registrado pelo `Orchestrator`. O record é imutável e contém tudo que é necessário para reconstruir o histórico de um provisionamento:

```java
public record WorkflowEvent(
        String eventId,       // UUID único do evento
        String instanceId,    // null para eventos globais (ex: ACCEPTED, RESOLVED)
        WorkflowState previousState,  // estado de origem
        WorkflowState newState,       // estado de destino
        long timestamp,       // epoch millis
        String reason         // mensagem legível explicando a transição
) {}
```

Para consultar todos os eventos de uma instância específica:

```java
List<WorkflowEvent> eventos = orchestrator.getWorkflowEvents("i-abc123");
// Retorna todos os WorkflowEvents filtrados por instanceId, em ordem de inserção
```

Eventos globais (não vinculados a uma instância, como `ACCEPTED` e `RESOLVED`) são consultados passando `null`:

```java
List<WorkflowEvent> globais = orchestrator.getWorkflowEvents(null);
```

---

### 7.2 Fases ACCEPTED → RESOLVED

#### ACCEPTED — A Requisição Chegou

O workflow começa assim que o `Orchestrator.orchestrate()` é chamado. O primeiro ato é registrar que a requisição foi recebida:

```java
public OrchestratorResult orchestrate(LaunchRequest launchRequest, Principal principal)
        throws OrchestratorException {

    // Registra imediatamente que a requisição foi aceita para processamento
    recordTransition(null, null, WorkflowState.ACCEPTED, "RunInstances request received");

    // ... continua com runWorkflow()
}
```

Neste ponto, nenhum recurso foi alocado ainda. O `WorkflowEvent` de `ACCEPTED` serve como âncora temporal: mesmo que o workflow falhe logo em seguida, há registro de quando a requisição chegou.

#### ADMITTED — Passando pelo Portão de Entrada

A primeira fase real é a admissão. O `Orchestrator` delega inteiramente ao `AdmissionService`, que cuida de idempotência, autorização e validação de parâmetros (como vimos na Seção 5):

```java
private AdmissionResult admit(LaunchRequest launchRequest, Principal principal)
        throws OrchestratorException {
    try {
        AdmissionResult result = admissionService.admit(launchRequest, principal);
        recordTransition(null, WorkflowState.ACCEPTED, WorkflowState.ADMITTED,
                "Admission succeeded: " + result.instanceIds().size() + " instance(s)");
        return result;
    } catch (Exception e) {
        // Qualquer falha na admissão vai direto para FAILED (sem rollback — nada foi alocado)
        recordTransition(null, WorkflowState.ACCEPTED, WorkflowState.FAILED,
                "Admission failed: " + e.getMessage());
        throw new OrchestratorException("Admission failed: " + e.getMessage(),
                WorkflowState.ACCEPTED, e);
    }
}
```

O `AdmissionResult` contém a lista de `instanceIds` gerados — um por instância solicitada (entre `minCount` e `maxCount`). Esses IDs são usados em todas as fases seguintes.

> Se a admissão falhar (ex: `ClientToken` com payload diferente, `InstanceType` inválido, falta de autorização), o workflow vai direto para `FAILED` — sem rollback, pois nenhum recurso foi alocado.

#### RESOLVED — Resolvendo os Defaults

Após a admissão, o `Orchestrator` resolve os valores que podem ter sido omitidos na requisição:

```java
// Resolve o InstanceType pelo ID (ex: "t2.micro")
InstanceType instanceType = instanceTypeRepository.findById(request.instanceTypeId())
        .orElseThrow(() -> new OrchestratorException(
                "InstanceType not found: " + request.instanceTypeId(),
                WorkflowState.ADMITTED));

// Resolve a Image pelo ID (ex: "ami-ubuntu-22.04")
Image image = imageRepository.findById(request.imageId())
        .orElseThrow(() -> new OrchestratorException(
                "Image not found: " + request.imageId(),
                WorkflowState.ADMITTED));

// Resolve a AZ: usa a explícita se fornecida, senão deriva da Subnet
String resolvedAZ = request.availabilityZone() != null && !request.availabilityZone().isBlank()
        ? request.availabilityZone()
        : subnetRepository.findById(request.subnetId())
                .map(subnet -> subnet.availabilityZone())
                .orElseThrow(() -> new OrchestratorException(
                        "Subnet not found: " + request.subnetId(),
                        WorkflowState.ADMITTED));

recordTransition(null, WorkflowState.ADMITTED, WorkflowState.RESOLVED,
        "Defaults resolved: AZ=" + resolvedAZ);
```

A resolução da AZ a partir da Subnet é importante: o cliente pode não especificar uma AZ explicitamente, mas toda Subnet pertence a uma AZ. O `Orchestrator` usa essa informação para garantir que o placement aconteça na AZ correta.

---

### 7.3 Fases SCHEDULED → ALLOCATED

#### SCHEDULED — Encontrando um Host

Com os recursos resolvidos, o `Orchestrator` chama o `PlacementService` para encontrar um host adequado. Esta fase inclui lógica de **retry para falhas transientes**:

```java
private PlacementLease scheduleWithRetry(
        String instanceId,
        InstanceType instanceType,
        LaunchRequest request,
        String resolvedAZ) throws Exception {

    // Monta as constraints a partir do InstanceType e da requisição
    PlacementConstraints constraints = new PlacementConstraints(
            resolvedAZ,
            request.placementGroupId(),
            instanceType.vCPUs(),       // vCPUs necessários
            instanceType.memoryMB(),    // memória necessária
            instanceType.hardwareProfile(),
            null);

    Exception lastException = null;
    for (int attempt = 0; attempt <= maxRetries; attempt++) {  // padrão: até 3 tentativas
        try {
            PlacementLease lease = placementService.schedule(instanceId, constraints, null);

            // Lease expirado imediatamente = falha transiente, tenta novamente
            if (lease.isExpired()) {
                placementService.release(lease);
                lastException = new RuntimeException("PlacementLease expired immediately");
                continue;
            }
            return lease;  // sucesso

        } catch (InsufficientCapacityException e) {
            // Falha não-transiente: não há hosts com capacidade suficiente
            // Não adianta tentar novamente — lança imediatamente
            throw e;
        } catch (Exception e) {
            // Falha transiente (ex: lock timeout, race condition): tenta novamente
            lastException = e;
        }
    }
    throw lastException != null ? lastException
            : new RuntimeException("Placement failed after " + maxRetries + " retries");
}
```

A distinção entre falhas transientes e não-transientes é fundamental:

| Tipo de falha | Exemplo | Comportamento |
|---|---|---|
| **Transiente** | Lease expirou, lock timeout | Retry até `maxRetries` (padrão: 3) |
| **Não-transiente** | `InsufficientCapacityException` | Lança imediatamente → rollback |

Após o scheduling bem-sucedido, o `Orchestrator` registra a transição com o `hostId` escolhido:

```java
recordTransition(instanceId, WorkflowState.RESOLVED, WorkflowState.SCHEDULED,
        "Placed on host: " + lease.hostId());
```

#### ALLOCATED — Criando os Recursos

Esta é a fase mais densa do workflow. O método `allocateResources()` executa quatro etapas em sequência para cada instância:

```java
private void allocateResources(
        List<String> instanceIds,
        InstanceType instanceType,
        Image image,
        LaunchRequest request,
        String resolvedAZ,
        Map<String, InstanceContext> contexts) throws Exception {

    for (String instanceId : instanceIds) {
        InstanceContext ctx = contexts.get(instanceId);

        // ── Etapa 1: Criar a ENI primária via NetworkProvider (módulo VPC) ──────
        // createAttachment cria a interface de rede na subnet especificada
        ENI eni = networkProvider.createAttachment(
                request.subnetId(), request.securityGroupIds(), true);
        // attachToWorkload associa a ENI a esta instância específica
        eni = networkProvider.attachToWorkload(eni.eniId(), instanceId);
        ctx.eni = eni;

        // ── Etapa 2: Resolver e alocar volumes de armazenamento ──────────────────
        // Usa os BDMs da requisição, ou o BDM padrão derivado da Image
        List<BlockDeviceMapping> bdms = effectiveBdms(request, image);
        List<Volume> volumes = storageService.resolveAndAttach(
                instanceId, resolvedAZ, request.accountId(), bdms);
        ctx.volumes = volumes;
        ctx.blockDeviceMappings = bdms;

        // ── Etapa 3: Construir o MetadataProfile (dados expostos via IMDS) ───────
        MetadataProfile profile = new MetadataProfile(
                instanceId,
                instanceType.typeId(),
                resolvedAZ,
                request.region(),
                eni.privateIpAddress(),   // IP privado da ENI
                eni.publicIpAddress(),    // IP público (pode ser null)
                eni.macAddress(),         // MAC address permanente
                eni.securityGroupIds(),
                null,
                request.userData(),       // script de inicialização do cliente
                1L);                      // versão inicial do metadata
        ctx.metadataProfile = profile;

        // ── Etapa 4: Construir e persistir o InstanceAggregate ───────────────────
        InstanceAggregate aggregate = new InstanceAggregateBuilder()
                .instanceId(InstanceId.of(instanceId))
                .accountId(request.accountId())
                .region(request.region())
                .availabilityZone(resolvedAZ)
                .compute(new ComputeComponent(instanceType, instanceType.vCPUs(),
                        instanceType.memoryMB(), "mock"))
                .network(new NetworkComponent(List.of(eni)))
                .storage(new StorageComponent(bdms, volumes))
                .context(new ContextComponent(profile, true))
                .instanceType(instanceType)
                .image(image)
                .tags(request.tags() != null ? request.tags() : Map.of())
                .build();

        instanceRepository.save(aggregate);  // persiste no repositório
        ctx.aggregate = aggregate;

        recordTransition(instanceId, WorkflowState.SCHEDULED, WorkflowState.ALLOCATED,
                "ENI and volumes allocated");
    }
}
```

O `InstanceContext` é uma classe interna mutável que acumula os recursos alocados para cada instância durante o workflow. Ela é essencial para o rollback: se qualquer etapa falhar, o `Orchestrator` sabe exatamente o que já foi criado e precisa ser liberado.

```java
private static final class InstanceContext {
    PlacementLease lease;           // reserva de capacidade no host
    ENI eni;                        // interface de rede alocada
    List<Volume> volumes;           // volumes de armazenamento
    List<BlockDeviceMapping> blockDeviceMappings;
    MetadataProfile metadataProfile;
    InstanceAggregate aggregate;    // o aggregate persistido
}
```

---

### 7.4 Fases PROVISIONING → RUNNING e Rollback

#### PROVISIONING — Entregando o Spec ao HostAgent

Com o `InstanceAggregate` persistido e o `PlacementLease` ativo, o `Orchestrator` monta o `DesiredInstanceSpec` — o contrato declarativo que diz ao `HostAgent` o que ele deve criar:

```java
DesiredInstanceSpec spec = new DesiredInstanceSpec(
        instanceId,
        1L,                          // versão inicial do spec
        instanceType.vCPUs(),        // recursos de CPU
        instanceType.memoryMB(),     // recursos de memória
        image.imageId(),             // imagem a ser usada
        volumeIds,                   // IDs dos volumes alocados
        eniIds,                      // IDs das ENIs alocadas
        ctx.metadataProfile,         // dados do IMDS
        InstanceState.RUNNING,       // estado desejado
        Map.of()                     // parâmetros de boot adicionais
);
```

O `DesiredInstanceSpec` é **imutável e versionado** — o campo `version` permite ao `HostAgent` detectar specs desatualizados e ignorá-los (idempotência). Como vimos na Seção 7.1, o `HostAgent` usa `shouldSkip()` para comparar a versão do spec recebido com a versão já aplicada.

Em seguida, o `Orchestrator` localiza o `HostAgent` correto e entrega o spec:

```java
// Verifica se o lease ainda é válido antes de provisionar
if (ctx.lease.isExpired()) {
    // Lease expirou enquanto alocávamos recursos — re-agenda no mesmo host ou em outro
    PlacementLease newLease = scheduleWithRetry(instanceId, instanceType, request, resolvedAZ);
    ctx.lease = newLease;
}

// Localiza o HostAgent pelo hostId do lease
HostAgent agent = hostAgents.get(ctx.lease.hostId());
if (agent == null) {
    throw new OrchestratorException(
            "No HostAgent registered for host: " + ctx.lease.hostId(),
            WorkflowState.PROVISIONING);
}

recordTransition(instanceId, WorkflowState.ALLOCATED, WorkflowState.PROVISIONING,
        "DesiredInstanceSpec delivered to HostAgent on host: " + ctx.lease.hostId());

// Entrega o spec — o HostAgent inicia a reconciliação de forma assíncrona
agent.reconcile(spec, null);
```

#### BOOTING — Aguardando a Convergência

Após o `agent.reconcile()`, a VM está sendo criada no host. O `Orchestrator` entra em um **loop de polling** que verifica periodicamente o estado observado pelo `HostAgent`:

```java
private void waitForConvergence(String instanceId, HostAgent agent, InstanceContext ctx)
        throws OrchestratorException {

    long deadline = System.currentTimeMillis() + convergenceTimeoutMs; // padrão: 5 segundos

    while (System.currentTimeMillis() < deadline) {
        ObservedInstanceState observed = agent.getObservedState(instanceId);

        if (observed != null && observed.currentPhase() == InstanceState.RUNNING) {
            // HostAgent confirmou que a VM está RUNNING
            // Transiciona o InstanceAggregate via InstanceStateMachine
            instanceStateMachine.transition(ctx.aggregate, InstanceState.RUNNING,
                    "HostAgent confirmed convergence");
            return;  // sucesso — sai do loop
        }

        // Ainda não convergiu — aguarda antes de verificar novamente
        Thread.sleep(CONVERGENCE_POLL_INTERVAL_MS);  // padrão: 100ms
    }

    // Timeout: a VM não convergiu dentro do prazo
    throw new OrchestratorException(
            "Convergence timeout for instance: " + instanceId
                    + " after " + convergenceTimeoutMs + "ms",
            WorkflowState.BOOTING);
}
```

O loop de polling tem dois resultados possíveis:

- **Sucesso**: `ObservedInstanceState.currentPhase() == RUNNING` → chama `instanceStateMachine.transition()` para mover o `InstanceAggregate` para `RUNNING` e retorna.
- **Timeout**: após `convergenceTimeoutMs` ms sem convergência → lança `OrchestratorException` com estado `BOOTING` → dispara rollback.

#### RUNNING — A Instância Está Viva

Quando o `InstanceStateMachine.transition()` é chamado com `InstanceState.RUNNING`, ele executa o fluxo completo que vimos na Seção 4:

1. Valida que a transição `PENDING → RUNNING` é permitida
2. Chama `onExit()` no `PendingStateHandler`
3. Atualiza o estado no `InstanceAggregate`
4. Chama `onEnter()` no `RunningStateHandler` (que registra o callback de egresso no `VMMProvider`)
5. Persiste um `LifecycleEvent` no repositório
6. Notifica todos os `LifecycleObserver`s registrados (ex: `MeteringService`, `HealthMonitor`)

Após isso, o `Orchestrator` registra a transição global e retorna o resultado:

```java
recordTransition(null, WorkflowState.BOOTING, WorkflowState.RUNNING,
        "All instances converged to RUNNING");

return new OrchestratorResult(instanceIds, WorkflowState.RUNNING);
```

O `OrchestratorResult` é um record imutável com a lista de IDs provisionados e o estado final:

```java
public record OrchestratorResult(
        List<String> instanceIds,  // IDs das instâncias provisionadas
        WorkflowState finalState   // RUNNING em caso de sucesso
) {}
```

#### Rollback — Desfazendo em Ordem Inversa

Se qualquer fase após `SCHEDULED` falhar, o `Orchestrator` executa o rollback. A ordem de liberação é **inversa à ordem de alocação** — o que foi criado por último é liberado primeiro:

```java
private void releaseInstanceResources(
        String instanceId,
        InstanceContext ctx,
        LaunchRequest request) {

    // 1º: Libera o PlacementLease — devolve a capacidade reservada no host
    if (ctx.lease != null) {
        try {
            placementService.release(ctx.lease);
        } catch (Exception ignored) {}  // rollback é best-effort
    }

    // 2º: Libera a ENI — devolve o IP e a interface de rede ao módulo VPC
    try {
        networkProvider.releaseWorkloadAttachments(instanceId);
    } catch (Exception ignored) {}

    // 3º: Libera os volumes — aplica a política de deleteOnTermination de cada BDM
    if (ctx.blockDeviceMappings != null) {
        try {
            storageService.handleTermination(instanceId, ctx.blockDeviceMappings);
        } catch (Exception ignored) {}
    }
}
```

A ordem de liberação é: **lease → ENI → volumes**. Isso garante que:

1. O host recupera capacidade imediatamente (o lease é o recurso mais "escasso")
2. A ENI é liberada antes dos volumes (a rede é mais fácil de realocar)
3. Os volumes são liberados por último (respeitando a política `deleteOnTermination` de cada BDM)

> Cada liberação é envolvida em `try/catch` com `ignored` — o rollback é **best-effort**. Se a liberação de um recurso falhar, o `Orchestrator` continua tentando liberar os demais. Falhas de rollback são registradas nos logs, mas não propagadas.

Após liberar todos os recursos, o workflow transiciona para `FAILED`:

```java
recordTransition(null, WorkflowState.ROLLBACK_PENDING, WorkflowState.FAILED,
        "Rollback complete");
```

---

### 7.5 Visão Consolidada do Workflow

O diagrama abaixo resume o fluxo completo, mostrando quais componentes são chamados em cada fase:

```mermaid
sequenceDiagram
    participant C as ComputeAPI
    participant O as Orchestrator
    participant A as AdmissionService
    participant P as PlacementService
    participant N as NetworkProvider
    participant S as StorageService
    participant R as InstanceRepository
    participant H as HostAgent

    C->>O: orchestrate(launchRequest, principal)
    Note over O: ACCEPTED

    O->>A: admit(launchRequest, principal)
    A-->>O: AdmissionResult(instanceIds)
    Note over O: ADMITTED

    O->>O: resolveInstanceType() + resolveImage() + resolveAZ()
    Note over O: RESOLVED

    O->>P: schedule(instanceId, constraints)
    P-->>O: PlacementLease(hostId)
    Note over O: SCHEDULED

    O->>N: createAttachment(subnetId, sgIds, true)
    N-->>O: ENI(eniId, privateIp, ...)
    O->>N: attachToWorkload(eniId, instanceId)
    O->>S: resolveAndAttach(instanceId, az, accountId, bdms)
    S-->>O: List<Volume>
    O->>R: save(InstanceAggregate)
    Note over O: ALLOCATED

    O->>H: reconcile(DesiredInstanceSpec)
    Note over O: PROVISIONING → BOOTING

    loop polling (100ms)
        O->>H: getObservedState(instanceId)
        H-->>O: ObservedInstanceState(RUNNING)
    end

    O->>O: instanceStateMachine.transition(RUNNING)
    Note over O: RUNNING

    O-->>C: OrchestratorResult(instanceIds, RUNNING)
```

---

> **Próxima seção**: com a instância em `RUNNING`, o `HostAgent` assume o controle. Ele mantém a VM viva, publica heartbeats e reconcilia continuamente o estado real com o estado desejado. Veja a **Seção 8: HostAgent e ReconciliationLoop — O Agente no Host (Template Method)**.

---

## Seção 8: HostAgent e ReconciliationLoop — O Agente no Host (Template Method)

### 8.1 O Padrão Template Method — A Receita de Bolo

#### A analogia

Imagine uma **receita de bolo**. Toda receita segue a mesma sequência de passos: preparar os ingredientes, misturar a massa, assar, decorar. Essa sequência é **fixa** — você não pode decorar antes de assar. Mas cada passo pode ser **customizado**: a massa pode ser de chocolate ou baunilha, o recheio pode variar, a decoração pode ser simples ou elaborada.

O padrão **Template Method** (GoF) funciona exatamente assim:

- Uma **classe abstrata** define o algoritmo como uma sequência fixa de passos (o "esqueleto da receita").
- As **subclasses** implementam cada passo com o comportamento concreto desejado.
- O método principal (`reconcile()`) é declarado `final` — ninguém pode mudar a ordem dos passos.

No módulo Compute, a "receita" é o loop de reconciliação do `HostAgent`: a sequência `prepare → execute → monitor → report` é sempre a mesma, mas cada passo pode ser implementado de forma diferente para ambientes distintos (mock, produção, KVM, containers).

#### A classe abstrata `ReconciliationLoop`

```java
/**
 * Template Method (GoF) para o loop de reconciliação do HostAgent.
 * Define o esqueleto do algoritmo; os sub-passos são customizáveis pelas subclasses.
 *
 * Requirements: 7.2, 7.3, 7.4
 */
public abstract class ReconciliationLoop {

    /**
     * Template method — define a ordem fixa dos passos de reconciliação.
     * Pula a reconciliação se a versão do spec já foi aplicada (idempotência).
     *
     * @param desired  o spec desejado enviado pelo ControlPlane
     * @param current  o último estado observado (pode ser null na primeira reconciliação)
     */
    public final void reconcile(DesiredInstanceSpec desired, ObservedInstanceState current) {
        if (shouldSkip(desired, current)) {
            return;                    // ← idempotência: nada a fazer
        }
        prepare(desired);              // Passo 1: preparar recursos locais
        execute(desired, current);     // Passo 2: convergir o estado da VM
        monitor(desired);              // Passo 3: observar o estado real
        report(desired);               // Passo 4: reportar ao ControlPlane
    }

    /** Prepara recursos locais (discos, rede) antes da execução. */
    protected abstract void prepare(DesiredInstanceSpec desired);

    /** Executa a convergência (criar/iniciar/parar/terminar a VM). */
    protected abstract void execute(DesiredInstanceSpec desired, ObservedInstanceState current);

    /** Monitora a saúde após a convergência. */
    protected abstract void monitor(DesiredInstanceSpec desired);

    /** Reporta o ObservedInstanceState de volta ao ControlPlane. */
    protected abstract void report(DesiredInstanceSpec desired);
}
```

Repare que `reconcile()` é `final`: nenhuma subclasse pode sobrescrever a ordem dos passos. Isso garante que o contrato do loop seja sempre respeitado.

#### O mecanismo de idempotência: `shouldSkip()`

Antes de executar qualquer passo, o loop verifica se o trabalho já foi feito:

```java
/**
 * Verificação de idempotência: pula se a versão do spec já foi aplicada.
 * Requisito 7.4: o HostAgent ignora specs com a mesma versão (sem efeitos colaterais).
 */
protected boolean shouldSkip(DesiredInstanceSpec desired, ObservedInstanceState current) {
    return current != null && current.appliedVersion() >= desired.version();
}
```

Cada `DesiredInstanceSpec` carrega um campo `version` — um número monotonicamente crescente atribuído pelo ControlPlane a cada mudança de intenção. O `ObservedInstanceState` registra a `appliedVersion` — a versão do spec que foi efetivamente aplicada.

Se `appliedVersion >= version`, o agente já processou esse spec (ou um mais recente). Não há nada a fazer — o método retorna imediatamente sem criar VMs, sem chamar o VMM, sem efeitos colaterais.

Isso torna o loop **idempotente**: chamar `reconcile()` múltiplas vezes com o mesmo spec é seguro e não produz efeitos duplicados.

```
ControlPlane envia spec v=3
    ↓
shouldSkip(v=3, appliedVersion=3) → true  → SKIP (já aplicado)
shouldSkip(v=3, appliedVersion=2) → false → EXECUTA (versão nova)
shouldSkip(v=3, appliedVersion=null) → false → EXECUTA (primeira vez)
```

---

### 8.2 Os 4 Passos Implementados pelo `HostAgent`

O `HostAgent` é a subclasse concreta de `ReconciliationLoop`. Ele implementa os quatro passos abstratos com a lógica real de gerenciamento de VMs.

#### Passo 1 — `prepare`: Preparação de Recursos Locais

```java
@Override
protected void prepare(DesiredInstanceSpec desired) {
    // Em uma implementação real: pre-pull da imagem, pré-alocação de disco local, etc.
    // No provider mock, nenhuma preparação é necessária.
}
```

No ambiente de mock (testes), `prepare` é um no-op. Em produção, este passo seria responsável por:

- **Pre-pull da imagem**: baixar a imagem da VM do repositório de imagens antes de tentar criar a VM (evita timeout durante a criação).
- **Pré-alocação de disco**: reservar espaço em disco local para os volumes da instância.
- **Configuração de rede local**: preparar interfaces de rede virtuais (veth pairs, bridges).

O passo `prepare` é executado **antes** de qualquer operação no VMM, garantindo que os recursos locais estejam prontos quando `execute` for chamado.

#### Passo 2 — `execute`: Convergência via `RuntimeAdapter`

```java
@Override
protected void execute(DesiredInstanceSpec desired, ObservedInstanceState current) {
    try {
        runtimeAdapter.converge(desired);   // ← delega ao RuntimeAdapter
    } catch (VMMException e) {
        // Registra estado de erro e re-lança para pular monitor/report
        ObservedInstanceState errorState = new ObservedInstanceState(
            desired.instanceId(),
            current != null ? current.currentPhase() : InstanceState.PENDING,
            "DEGRADED",
            current != null ? current.appliedVersion() : 0L,
            Map.of(),
            e.getMessage(),
            e.isTransient(),   // ← distingue erro transiente de erro fatal
            System.currentTimeMillis()
        );
        observedStates.put(desired.instanceId(), errorState);
        throw e;  // re-lança: monitor e report são pulados em erros fatais
    }
}
```

O `RuntimeAdapter.converge()` é o coração da convergência. Ele compara o estado atual da VM com o estado desejado no `DesiredInstanceSpec` e aplica as operações necessárias:

```java
public void converge(DesiredInstanceSpec spec) {
    VMStatus current = vmmProvider.getVMStatus(spec.instanceId());

    switch (spec.desiredState()) {
        case RUNNING -> {
            if (current == VMStatus.TERMINATED || current == null) {
                vmmProvider.createVM(spec.instanceId(), spec.vCPUs(),
                                     spec.memoryMB(), spec.imageRef());
            }
            if (current != VMStatus.RUNNING) {
                vmmProvider.startVM(spec.instanceId());
            }
        }
        case STOPPED -> {
            if (current == VMStatus.RUNNING) {
                vmmProvider.stopVM(spec.instanceId());
            }
        }
        case TERMINATED -> {
            if (current != VMStatus.TERMINATED) {
                vmmProvider.terminateVM(spec.instanceId());
            }
        }
        default -> { /* PENDING, STOPPING, SHUTTING_DOWN — sem ação direta no VMM */ }
    }
}
```

A lógica é declarativa: o `RuntimeAdapter` não diz "crie a VM agora" — ele diz "o estado desejado é RUNNING; faça o que for necessário para chegar lá". Se a VM já está RUNNING, nenhuma operação é executada.

#### Passo 3 — `monitor`: Observação do Estado Real

```java
@Override
protected void monitor(DesiredInstanceSpec desired) {
    String instanceId = desired.instanceId();

    // 1. Consulta o VMM sobre o estado real da VM
    VMStatus vmStatus = runtimeAdapter.getVMStatus(instanceId);

    // 2. Traduz VMStatus → InstanceState (vocabulário do ControlPlane)
    InstanceState phase = runtimeAdapter.toInstanceState(vmStatus);

    // 3. Determina saúde: HEALTHY se RUNNING, OK caso contrário
    String health = (vmStatus == VMStatus.RUNNING) ? "HEALTHY" : "OK";

    // 4. Registra callback de egresso quando instância entra em RUNNING
    if (vmStatus == VMStatus.RUNNING && !registeredEgressCallbacks.contains(instanceId)) {
        vmmProvider.interceptEgress(instanceId, pkt -> onEgressPacket(instanceId, pkt));
        registeredEgressCallbacks.add(instanceId);
    }

    // 5. Remove callback quando instância é terminada ou parada
    if ((vmStatus == VMStatus.TERMINATED || vmStatus == VMStatus.STOPPED)
            && registeredEgressCallbacks.contains(instanceId)) {
        removeEgressCallback(instanceId);
    }

    // 6. Constrói e armazena o ObservedInstanceState
    ObservedInstanceState observed = new ObservedInstanceState(
        instanceId,
        phase,
        health,
        desired.version(),          // ← marca a versão como aplicada
        Map.of("vmStatus", vmStatus.name()),
        null,                       // sem erro
        false,
        System.currentTimeMillis()
    );
    observedStates.put(instanceId, observed);
}
```

A tradução `VMStatus → InstanceState` é feita pelo `RuntimeAdapter.toInstanceState()`:

```java
public InstanceState toInstanceState(VMStatus vmStatus) {
    return switch (vmStatus) {
        case CREATING    -> InstanceState.PENDING;
        case RUNNING,
             REBOOTING   -> InstanceState.RUNNING;
        case STOPPING    -> InstanceState.STOPPING;
        case STOPPED     -> InstanceState.STOPPED;
        case TERMINATING -> InstanceState.SHUTTING_DOWN;
        case TERMINATED  -> InstanceState.TERMINATED;
        case ERROR       -> InstanceState.SHUTTING_DOWN;
    };
}
```

O `VMStatus` é o vocabulário interno do VMM (ex: `CREATING`, `REBOOTING`). O `InstanceState` é o vocabulário do ControlPlane (ex: `PENDING`, `RUNNING`). O `RuntimeAdapter` faz essa tradução, isolando o ControlPlane dos detalhes do VMM.

#### Passo 4 — `report`: Notificação ao ControlPlane

```java
@Override
protected void report(DesiredInstanceSpec desired) {
    ObservedInstanceState observed = observedStates.get(desired.instanceId());
    if (observed != null && stateReporter != null) {
        stateReporter.accept(observed);   // ← notifica o ControlPlane
    }
}
```

O `stateReporter` é um `Consumer<ObservedInstanceState>` injetado pelo ControlPlane via `setStateReporter()`. Ele é o canal de comunicação de volta: o `HostAgent` empurra o estado observado para o ControlPlane, que então decide se precisa acionar a `InstanceStateMachine` para transicionar o estado da instância.

```
HostAgent                          ControlPlane
    │                                   │
    │  ObservedInstanceState(RUNNING)   │
    │──────────────────────────────────>│
    │                                   │
    │                    instanceStateMachine.transition(RUNNING)
    │                                   │
```

O `ObservedInstanceState` carrega:

| Campo | Descrição |
|---|---|
| `instanceId` | Identificador da instância |
| `currentPhase` | Estado atual (`InstanceState`) |
| `health` | `HEALTHY`, `OK`, ou `DEGRADED` |
| `appliedVersion` | Versão do spec que foi aplicada |
| `effectiveAllocations` | Alocações efetivas (ex: `vmStatus=RUNNING`) |
| `error` | Mensagem de erro (null se sem erro) |
| `errorIsTransient` | Se o erro é transiente (retry) ou fatal |
| `timestamp` | Timestamp da observação |

---

### 8.3 Interação com `VMMProvider` e `HeartbeatPublisher`

#### Registro do Callback de Egresso

Quando uma instância entra em `RUNNING`, o `HostAgent` precisa interceptar os pacotes de rede que saem da VM para aplicar as políticas de segurança do VPC (Security Groups, ACLs). Isso é feito via `vmmProvider.interceptEgress()`:

```java
// Dentro de monitor() — executado a cada ciclo de reconciliação
if (vmStatus == VMStatus.RUNNING && !registeredEgressCallbacks.contains(instanceId)) {
    vmmProvider.interceptEgress(instanceId, pkt -> onEgressPacket(instanceId, pkt));
    registeredEgressCallbacks.add(instanceId);
}
```

O `interceptEgress()` registra um callback no VMM: toda vez que a VM emitir um pacote de rede, o VMM chama `onEgressPacket()` antes de entregar o pacote ao destino.

```java
public void onEgressPacket(String instanceId, VirtualPacket packet) {
    try {
        runtimeAdapter.forwardPacket(instanceId, packet);
    } catch (Exception e) {
        // Captura qualquer exceção para proteger a estabilidade da VM de origem
        LOGGER.severe("Erro ao processar pacote de egresso da instância " + instanceId
                + ": " + e.getMessage() + " — pacote descartado");
    }
}
```

O `RuntimeAdapter.forwardPacket()` então:
1. Busca o `Attachment` da instância de origem
2. Constrói um `PacketContext` com os metadados do pacote
3. Invoca o `PacketPipeline` (que aplica Security Groups e ACLs)
4. Se aceito: resolve o destino via `MappingService` e entrega localmente ou via VXLAN
5. Se rejeitado: descarta e registra no `FlowLogger`

O callback é removido quando a instância para ou é terminada:

```java
if ((vmStatus == VMStatus.TERMINATED || vmStatus == VMStatus.STOPPED)
        && registeredEgressCallbacks.contains(instanceId)) {
    removeEgressCallback(instanceId);
}
```

#### `HeartbeatPublisher` — O Sinal de Vida do Agente

O `HeartbeatPublisher` é responsável por enviar sinais periódicos ao ControlPlane, provando que o `HostAgent` está vivo e operacional:

```java
/**
 * Envia heartbeats periódicos ao ControlPlane via ServiceRegistry.
 * Intervalo padrão: 30 segundos (configurável).
 *
 * Requirements: 7.6
 */
public class HeartbeatPublisher {

    static final long DEFAULT_INTERVAL_SECONDS = 30L;

    public void start() {
        heartbeatTask = scheduler.scheduleAtFixedRate(
            this::sendHeartbeat,
            0L,
            intervalSeconds,
            TimeUnit.SECONDS
        );
    }

    void sendHeartbeat() {
        try {
            serviceRegistry.heartbeat(serviceId, instanceId);
        } catch (Exception e) {
            // Falha de heartbeat não é fatal; o agente continua operando autonomamente
        }
    }
}
```

A cada 30 segundos (por padrão), o `HeartbeatPublisher` chama `serviceRegistry.heartbeat()`, que atualiza o timestamp do último heartbeat do host no `ServiceRegistry`.

O que o heartbeat publica no `ServiceRegistry`:

| Campo | Valor |
|---|---|
| `serviceId` | `"host-agent"` (constante `HostAgent.SERVICE_ID`) |
| `instanceId` | ID do host físico (ex: `"host-1"`) |
| Timestamp | Atualizado a cada heartbeat |

O `HostAgent` também se registra no `ServiceRegistry` ao iniciar, com metadados de capacidade:

```java
public void start(String host, int port, Map<String, String> metadata) {
    ServiceInstance registration = new ServiceInstance(
        SERVICE_ID,
        hostId,
        host,
        port,
        "1.0.0",
        "/health",
        metadata,          // ← az, vcpus_total, memory_total_mb, etc.
        HealthStatus.HEALTHY
    );
    serviceRegistry.register(registration);
    heartbeatPublisher.start();
}
```

Os metadados de capacidade (AZ, total de vCPUs, total de memória) são usados pelo `PlacementService` para filtrar hosts candidatos durante o placement de novas instâncias.

#### Cenário de Partição de Rede — O Agente Zombie

Um dos cenários mais críticos em sistemas distribuídos é a **partição de rede**: o host físico perde conectividade com o ControlPlane, mas continua funcionando localmente.

```
Situação normal:
  HostAgent ──heartbeat──> ControlPlane  (a cada 30s)
  HostAgent ──state──────> ControlPlane  (após cada reconciliação)

Partição de rede (t=0):
  HostAgent  ✗  ControlPlane  (rede cortada)

  HostAgent continua:
    - VMs continuam rodando normalmente
    - Loop de reconciliação continua executando
    - Tentativas de heartbeat falham silenciosamente
    - Tentativas de report falham silenciosamente

  ControlPlane observa:
    - Nenhum heartbeat recebido do host
    - Após threshold (ex: 3 × intervalo = 90s), HealthMonitor detecta zombie
    - Emite LifecycleEvent(ZOMBIE_DETECTED) para as instâncias do host
```

O comportamento do `HeartbeatPublisher` durante a partição é intencional:

```java
void sendHeartbeat() {
    try {
        serviceRegistry.heartbeat(serviceId, instanceId);
    } catch (Exception e) {
        // Falha de heartbeat não é fatal; o agente continua operando autonomamente
        // ← sem re-throw, sem parar o agente, sem parar as VMs
    }
}
```

A falha de heartbeat é **silenciosa**: o agente não para, não mata as VMs, não entra em modo de pânico. As VMs continuam rodando normalmente — afinal, a partição de rede é um problema de controle, não um problema das VMs em si.

Quando a rede se reconecta:

```
Reconexão (t=T):
  HostAgent ──heartbeat──> ControlPlane  (retomado automaticamente)
  ControlPlane:
    - HealthMonitor.onHostReconnected(hostId) é chamado
    - Contadores de degradação são resetados
    - Estado das instâncias é reconciliado com o estado observado pelo HostAgent
```

O diagrama completo do cenário de partição:

```mermaid
sequenceDiagram
    participant H as HostAgent
    participant CP as ControlPlane
    participant HM as HealthMonitor
    participant VM as VMs no Host

    Note over H,VM: Operação normal
    H->>CP: heartbeat (t=0s)
    H->>CP: heartbeat (t=30s)
    H->>CP: heartbeat (t=60s)

    Note over H,CP: ⚡ Partição de rede (t=75s)

    H--xCP: heartbeat falha (t=90s) — silencioso
    H--xCP: heartbeat falha (t=120s) — silencioso
    H--xCP: heartbeat falha (t=150s) — silencioso

    Note over VM: VMs continuam rodando normalmente

    HM->>HM: detectZombies() — threshold atingido
    HM->>CP: LifecycleEvent(ZOMBIE_DETECTED, hostId)

    Note over H,CP: ✅ Rede reconectada (t=200s)

    H->>CP: heartbeat retomado
    CP->>HM: onHostReconnected(hostId)
    HM->>HM: resetar contadores de degradação
    H->>CP: ObservedInstanceState (reconciliação)
```

Este design garante que **a falha do plano de controle não afeta o plano de dados**: as VMs continuam rodando mesmo que o ControlPlane esteja inacessível. O HostAgent opera de forma autônoma, e o ControlPlane reconverge o estado quando a conectividade é restaurada.

---

> **Próxima seção**: agora que entendemos como o `HostAgent` opera no host, vamos subir um nível e ver como a `ComputeAPI` expõe as operações de compute para os clientes. A **Seção 9: API de Compute — Fachada e Command Pattern** mostra como o padrão Command encapsula cada operação e como adicionar novas operações sem modificar a fachada.

---

## Seção 9: API de Compute — Fachada e Command Pattern

### 9.1 O Padrão Command — "O Controle Remoto"

#### A analogia

Pense em um **controle remoto de TV**. Cada botão encapsula uma ação completa: você pressiona "mudar canal" sem precisar saber se a TV usa infravermelho, Bluetooth ou Wi-Fi, sem saber como o sintonizador funciona internamente, e sem precisar coordenar os circuitos de vídeo e áudio manualmente.

O botão *é* o comando. Ele sabe o que fazer, carrega os parâmetros necessários (para qual canal mudar), e pode ser enfileirado, registrado em log, ou até desfeito — tudo sem que quem apertou o botão precise saber nada disso.

O padrão **Command** (GoF) aplica exatamente essa ideia ao código:

> Encapsule uma requisição como um objeto, permitindo parametrizar clientes com diferentes requisições, enfileirar ou registrar requisições, e suportar operações desfazíveis.

No módulo Compute, cada operação da API (`RunInstances`, `StopInstances`, etc.) é um objeto `ComputeCommand<R>` independente. A `ComputeAPI` é o "controle remoto" — ela recebe a chamada do cliente, instancia o command correto, e o executa.

#### A interface `ComputeCommand<R>`

```java
/**
 * Interface Command (GoF) para operações da ComputeAPI.
 * Cada operação é encapsulada como um objeto, habilitando
 * logging, auditoria e undo.
 *
 * @param <R> o tipo do resultado retornado pelo comando
 */
public interface ComputeCommand<R> {

    /** Identificador da ação (ex: "RunInstances", "StopInstances"). */
    String actionName();

    /** Executa o comando e retorna o resultado tipado. */
    R execute();

    /** Contexto de auditoria: principal, timestamp, parâmetros. */
    CommandContext getContext();
}
```

Os três métodos formam um contrato simples e poderoso:

| Método | Responsabilidade |
|---|---|
| `actionName()` | Identifica o comando para logs e métricas |
| `execute()` | Contém toda a lógica da operação |
| `getContext()` | Fornece contexto de auditoria imutável |

#### Por que usar Command aqui?

Sem o padrão Command, a `ComputeAPI` seria uma classe monolítica com toda a lógica de cada operação misturada em um único lugar. Com o padrão, cada operação vive em sua própria classe, com responsabilidade única (SRP). Os benefícios concretos são:

**Logging e auditoria uniformes**: a `ComputeAPI` pode registrar `actionName()` e `getContext()` antes e depois de qualquer `execute()`, sem duplicar código em cada operação.

**Fila de comandos**: commands são objetos — podem ser serializados, enfileirados e executados de forma assíncrona ou em lote.

**Undo/replay**: como o `CommandContext` captura todos os parâmetros no momento da criação, é possível reproduzir ou reverter operações a partir do log de auditoria.

**Extensibilidade sem modificação**: adicionar uma nova operação significa criar uma nova classe que implementa `ComputeCommand<R>` — a `ComputeAPI` não precisa ser modificada (princípio Open/Closed).

---

### 9.2 O `CommandContext` — O Passaporte de Cada Operação

Cada command carrega um `CommandContext` imutável criado no momento da instanciação:

```java
/**
 * Contexto de auditoria imutável carregado por todo ComputeCommand.
 * Captura a identidade do chamador, o timestamp de invocação e os
 * parâmetros da operação para fins de logging e auditoria.
 */
public record CommandContext(
        Principal principal,   // quem está executando a operação
        long timestamp,        // quando o comando foi criado (epoch ms)
        Map<String, Object> parameters  // parâmetros da operação (cópia imutável)
) {
    public CommandContext {
        Objects.requireNonNull(principal, "principal must not be null");
        parameters = parameters != null ? Map.copyOf(parameters) : Map.of();
    }

    /** Factory de conveniência usando o tempo atual do sistema. */
    public static CommandContext of(Principal principal, Map<String, Object> parameters) {
        return new CommandContext(principal, System.currentTimeMillis(), parameters);
    }
}
```

O `CommandContext` é criado no construtor do command — antes de `execute()` ser chamado. Isso garante que o contexto de auditoria reflita o estado no momento em que a operação foi *solicitada*, não quando foi *executada* (que pode ser diferente em cenários assíncronos).

**Exemplo**: o `RunInstancesCommand` captura no contexto:

```java
this.context = CommandContext.of(
    principal,
    Map.of(
        "requestId",      launchRequest.requestId(),
        "instanceTypeId", launchRequest.instanceTypeId(),
        "imageId",        launchRequest.imageId(),
        "minCount",       launchRequest.minCount(),
        "maxCount",       launchRequest.maxCount()
    )
);
```

Esses parâmetros ficam disponíveis para qualquer sistema de auditoria que consuma o command — sem precisar inspecionar o `LaunchRequest` original.

---

### 9.3 Os 7 Commands Implementados

O módulo implementa sete commands, cobrindo todas as operações do ciclo de vida de uma instância:

| Command | Tipo de retorno | O que faz |
|---|---|---|
| `RunInstancesCommand` | `List<String>` | Admite o `LaunchRequest` e retorna os IDs das instâncias pré-alocadas; o provisionamento continua de forma assíncrona |
| `StopInstancesCommand` | `List<String>` | Transiciona instâncias `RUNNING → STOPPING → STOPPED` |
| `StartInstancesCommand` | `List<String>` | Transiciona instâncias `STOPPED → PENDING` (reinicia o workflow de provisionamento) |
| `RebootInstancesCommand` | `List<String>` | Ciclo completo de reboot: `RUNNING → STOPPING → STOPPED → PENDING → RUNNING` |
| `TerminateInstancesCommand` | `List<String>` | Transiciona para `SHUTTING_DOWN → TERMINATED` e libera volumes conforme política `DeleteOnTermination` |
| `DescribeInstancesCommand` | `List<InstanceSummary>` | Retorna resumos de instâncias filtrados por IDs, tags, estados ou VPC |
| `DescribeInstanceStatusCommand` | `List<InstanceStatus>` | Retorna o estado de saúde observado pelo `HostAgent` para cada instância |

---

### 9.4 Fluxo Detalhado: `RunInstancesCommand.execute()`

O `RunInstancesCommand` é o command mais importante — é o ponto de entrada para criar novas instâncias. Seu fluxo é intencionalmente simples:

```java
/**
 * Admite o LaunchRequest e retorna os IDs das instâncias alocadas.
 * Retorna imediatamente — o provisionamento continua de forma assíncrona.
 */
@Override
public List<String> execute() {
    try {
        AdmissionResult result = admissionService.admit(launchRequest, context.principal());
        return result.instanceIds();
    } catch (RuntimeException e) {
        throw e;
    } catch (Exception e) {
        throw new RuntimeException("RunInstances failed: " + e.getMessage(), e);
    }
}
```

O command delega inteiramente para o `AdmissionService.admit()` — que, como vimos na Seção 5, executa as 6 etapas de admissão (lock, idempotência, autorização, validação, persistência do `LaunchRequest`, registro de idempotência).

O resultado é um `AdmissionResult` contendo os IDs das instâncias pré-alocadas. O command retorna esses IDs **imediatamente**, sem esperar que as instâncias entrem em estado `RUNNING`.

O provisionamento assíncrono é iniciado pela `ComputeAPI` após o command retornar:

```mermaid
sequenceDiagram
    participant Cliente
    participant ComputeAPI
    participant RunInstancesCommand
    participant AdmissionService
    participant Orchestrator

    Cliente->>ComputeAPI: runInstances(request, principal)
    ComputeAPI->>RunInstancesCommand: new RunInstancesCommand(...)
    ComputeAPI->>RunInstancesCommand: execute()
    RunInstancesCommand->>AdmissionService: admit(launchRequest, principal)
    AdmissionService-->>RunInstancesCommand: AdmissionResult(instanceIds)
    RunInstancesCommand-->>ComputeAPI: List<String> instanceIds
    ComputeAPI->>Orchestrator: orchestrate(request, principal) [thread daemon]
    ComputeAPI-->>Cliente: instanceIds (retorno imediato)

    Note over Orchestrator: provisionamento continua<br/>de forma assíncrona
```

Esse design é fundamental para a experiência do usuário: a API responde em milissegundos, enquanto o provisionamento (que pode levar segundos) acontece em background.

---

### 9.5 A `ComputeAPI` — A Fachada

A `ComputeAPI` é o ponto de entrada único para todas as operações de compute. Ela implementa o padrão **Facade** (GoF): esconde a complexidade interna (múltiplos commands, métricas, autorização) atrás de uma interface simples.

```java
/**
 * Fachada que despacha operações da API de compute para os objetos
 * Command apropriados. Integra autorização IAM e métricas de observabilidade.
 */
public final class ComputeAPI {

    private final Orchestrator orchestrator;
    private final InstanceStateMachine stateMachine;
    private final InstanceRepository instanceRepository;
    private final StorageService storageService;
    private final AdmissionService admissionService;
    private final PolicyEnforcementPoint pep;
    private final ComputeMetrics metrics;

    // ... construtor com injeção de dependências ...
}
```

O padrão de cada método da `ComputeAPI` é uniforme — instanciar o command, executar, registrar métricas:

```java
public List<String> stopInstances(List<String> instanceIds, Principal principal) {
    long start = System.currentTimeMillis();
    try {
        if (metrics != null) metrics.recordApiCall("StopInstances");          // 1. tráfego
        List<String> result = new StopInstancesCommand(
                instanceIds, instanceRepository, stateMachine, principal, pep).execute();
        if (metrics != null) metrics.recordApiLatency("StopInstances", start); // 2. latência
        return result;
    } catch (RuntimeException e) {
        if (metrics != null) metrics.recordApiError("StopInstances", 400);    // 3. erros
        throw e;
    }
}
```

Esse padrão se repete para todos os 7 métodos, garantindo que **toda operação** seja automaticamente instrumentada com métricas — sem que os commands precisem saber nada sobre observabilidade.

---

### 9.6 Métricas via `ComputeMetrics` — Os Golden Signals

A `ComputeMetrics` é uma fachada sobre o `MetricsCollector` genérico, expondo métodos específicos para o domínio de compute:

```java
/**
 * Fachada para registrar métricas dos Quatro Golden Signals para a API de compute.
 * Envolve um MetricsCollector e fornece métodos de registro específicos para compute.
 */
public final class ComputeMetrics {

    static final String SERVICE_NAME = "compute-api";

    private final MetricsCollector metricsCollector;

    /** Registra uma chamada de API (sinal de tráfego). */
    public void recordApiCall(String operation) {
        metricsCollector.recordRequest(SERVICE_NAME);
    }

    /** Calcula o tempo decorrido desde startTimeMs e registra a latência. */
    public void recordApiLatency(String operation, long startTimeMs) {
        long elapsedMs = System.currentTimeMillis() - startTimeMs;
        metricsCollector.recordLatency(SERVICE_NAME, elapsedMs);
    }

    /** Registra um erro de API com o código HTTP correspondente. */
    public void recordApiError(String operation, int statusCode) {
        metricsCollector.recordError(SERVICE_NAME, statusCode);
    }

    /** Registra a saturação de instâncias como razão running/max. */
    public void recordInstanceSaturation(int runningInstances, int maxInstances) {
        double saturation = maxInstances > 0 ? (double) runningInstances / maxInstances : 0.0;
        metricsCollector.recordSaturation(SERVICE_NAME, saturation);
    }
}
```

O mapeamento para os **Quatro Golden Signals** é direto:

| Golden Signal | Método `ComputeMetrics` | O que mede |
|---|---|---|
| **Tráfego** | `recordApiCall(operation)` | Número de chamadas por operação |
| **Latência** | `recordApiLatency(operation, start)` | Tempo de resposta de cada operação |
| **Erros** | `recordApiError(operation, statusCode)` | Taxa de erros por operação |
| **Saturação** | `recordInstanceSaturation(running, max)` | Proporção de instâncias em uso |

A `ComputeAPI` chama `recordApiCall` antes de executar o command, `recordApiLatency` após o sucesso, e `recordApiError` no bloco `catch` — garantindo que erros nunca passem sem registro.

---

### 9.7 Diagrama de Colaboração

O diagrama abaixo mostra como os componentes colaboram em uma chamada típica:

```mermaid
classDiagram
    class ComputeAPI {
        -Orchestrator orchestrator
        -InstanceStateMachine stateMachine
        -InstanceRepository instanceRepository
        -StorageService storageService
        -AdmissionService admissionService
        -PolicyEnforcementPoint pep
        -ComputeMetrics metrics
        +runInstances(request, principal) List~String~
        +stopInstances(ids, principal) List~String~
        +startInstances(ids, principal) List~String~
        +rebootInstances(ids, principal) List~String~
        +terminateInstances(ids, principal) List~String~
        +describeInstances(...) List~InstanceSummary~
        +describeInstanceStatus(...) List~InstanceStatus~
    }

    class ComputeCommand~R~ {
        <<interface>>
        +actionName() String
        +execute() R
        +getContext() CommandContext
    }

    class CommandContext {
        +principal Principal
        +timestamp long
        +parameters Map~String,Object~
        +of(principal, params) CommandContext
    }

    class ComputeMetrics {
        +recordApiCall(operation)
        +recordApiLatency(operation, start)
        +recordApiError(operation, statusCode)
        +recordInstanceSaturation(running, max)
    }

    ComputeAPI ..> ComputeCommand : instancia e executa
    ComputeAPI --> ComputeMetrics : delega métricas
    ComputeCommand --> CommandContext : carrega contexto
    RunInstancesCommand ..|> ComputeCommand
    StopInstancesCommand ..|> ComputeCommand
    StartInstancesCommand ..|> ComputeCommand
    RebootInstancesCommand ..|> ComputeCommand
    TerminateInstancesCommand ..|> ComputeCommand
    DescribeInstancesCommand ..|> ComputeCommand
    DescribeInstanceStatusCommand ..|> ComputeCommand
```

---

### 9.8 Ponto de Extensão — Adicionando um Novo Command

Para adicionar uma nova operação à API, o processo é cirúrgico e não requer modificar nenhuma classe existente:

**Passo 1**: Criar a classe do command implementando `ComputeCommand<R>`:

```java
public final class TagInstancesCommand implements ComputeCommand<Void> {

    private final List<String> instanceIds;
    private final Map<String, String> tags;
    private final InstanceRepository instanceRepository;
    private final CommandContext context;

    public TagInstancesCommand(List<String> instanceIds,
                               Map<String, String> tags,
                               InstanceRepository instanceRepository,
                               Principal principal) {
        this.instanceIds = List.copyOf(instanceIds);
        this.tags = Map.copyOf(tags);
        this.instanceRepository = instanceRepository;
        this.context = CommandContext.of(principal,
                Map.of("instanceIds", instanceIds, "tags", tags));
    }

    @Override
    public String actionName() { return "TagInstances"; }

    @Override
    public Void execute() {
        for (String id : instanceIds) {
            instanceRepository.findById(InstanceId.of(id)).ifPresent(instance -> {
                tags.forEach(instance::addTag);
                instanceRepository.save(instance);
            });
        }
        return null;
    }

    @Override
    public CommandContext getContext() { return context; }
}
```

**Passo 2**: Adicionar o método correspondente na `ComputeAPI`, seguindo o padrão uniforme de métricas:

```java
public void tagInstances(List<String> instanceIds,
                         Map<String, String> tags,
                         Principal principal) {
    long start = System.currentTimeMillis();
    try {
        if (metrics != null) metrics.recordApiCall("TagInstances");
        new TagInstancesCommand(instanceIds, tags, instanceRepository, principal).execute();
        if (metrics != null) metrics.recordApiLatency("TagInstances", start);
    } catch (RuntimeException e) {
        if (metrics != null) metrics.recordApiError("TagInstances", 400);
        throw e;
    }
}
```

Nenhuma outra classe precisa ser modificada. O novo command herda automaticamente o padrão de logging, métricas e auditoria da fachada.

---

> **Próxima seção**: agora que entendemos como a `ComputeAPI` expõe as operações via Command Pattern, vamos ver como o sistema monitora a saúde das instâncias em produção. A **Seção 10: Health Monitoring — Detecção de Zombies** explica como o `HealthMonitor` e o `ZombieDetector` identificam instâncias que pararam de enviar heartbeats e como alertas de degradação são emitidos.

---

## Seção 10: Health Monitoring — Detecção de Zombies

> **Requisitos cobertos:** 9.1, 9.2, 9.3, 9.4, 9.5, 9.6

### O problema: instâncias que "morrem sem avisar"

Em um sistema distribuído, falhas silenciosas são as mais perigosas. Uma instância pode estar marcada como `RUNNING` no banco de dados enquanto o host físico que a executa travou, perdeu conectividade de rede ou simplesmente parou de responder — sem jamais enviar uma notificação de encerramento.

Esse tipo de instância é chamado de **zombie**: ela existe no estado do sistema, consome recursos alocados (IP, memória reservada, slots de capacidade no host), mas não está de fato executando nenhuma carga útil. Do ponto de vista do tenant, a instância parece estar rodando; do ponto de vista do host, ela não existe mais.

Os problemas causados por zombies incluem:

- **Vazamento de recursos**: CPU, memória e IPs ficam alocados indefinidamente para instâncias que não existem mais.
- **Cobrança incorreta**: o `MeteringService` continua medindo uso de uma instância que não está rodando.
- **Capacidade fantasma**: o `PlacementService` pode rejeitar novos provisionamentos por achar que o host está cheio, quando na verdade os recursos estão presos em zombies.
- **SLA comprometido**: o tenant acredita que sua carga está sendo executada quando não está.

A solução é o mecanismo de **heartbeat + detecção periódica**: cada `HostAgent` envia batimentos cardíacos regulares ao sistema central. Se um host para de enviar heartbeats por mais tempo do que o limite configurado, todas as instâncias `RUNNING` naquele host são marcadas como zombies.

---

### Os dois componentes: `ZombieDetector` e `HealthMonitor`

O subsistema de health monitoring é dividido em duas classes com responsabilidades distintas:

| Componente | Responsabilidade |
|---|---|
| **`ZombieDetector`** | Rastreia heartbeats por host e detecta quais instâncias estão em hosts silenciosos. Emite `LifecycleEvent` com razão `ZombieDetected`. |
| **`HealthMonitor`** | Orquestra o ciclo completo de verificação de saúde: delega detecção de zombies ao `ZombieDetector`, avalia degradação de saúde por instância, e gerencia reconexão de hosts. Expõe métricas e implementa o padrão Observer. |

Essa separação segue o **Princípio da Responsabilidade Única (SRP)**: o `ZombieDetector` sabe apenas sobre heartbeats e timeouts; o `HealthMonitor` sabe sobre o ciclo de vida completo de monitoramento.

---

### Fluxo de detecção de zombies

O fluxo completo envolve três etapas: registro de heartbeat, detecção periódica e emissão de evento.

#### Etapa 1 — `recordHeartbeat`: o host prova que está vivo

Cada vez que um `HostAgent` envia um sinal de vida, o `HealthMonitor` registra o timestamp:

```java
// HealthMonitor.java — Requisito 9.1
public void recordHeartbeat(String hostId, long timestamp) {
    zombieDetector.recordHeartbeat(hostId, timestamp);  // delega ao ZombieDetector
    metricsCollector.recordRequest(SERVICE_NAME);       // registra métrica de atividade
}
```

Internamente, o `ZombieDetector` armazena o timestamp em um `ConcurrentHashMap<String, Long>` (hostId → último heartbeat):

```java
// ZombieDetector.java — mapa de heartbeats thread-safe
private final ConcurrentHashMap<String, Long> lastHeartbeats = new ConcurrentHashMap<>();

public void recordHeartbeat(String hostId, long timestamp) {
    lastHeartbeats.put(hostId, timestamp);
}
```

O uso de `ConcurrentHashMap` garante que múltiplos `HostAgent`s possam registrar heartbeats simultaneamente sem condições de corrida.

#### Etapa 2 — `detectZombies`: varredura periódica

O método `detectZombies` é chamado periodicamente por um scheduler externo. Ele percorre todas as instâncias em estado `RUNNING` e verifica se o host de cada uma enviou um heartbeat recente:

```java
// ZombieDetector.java — Requisito 9.2
public List<String> detectZombies(long currentTimeMs) {
    List<String> detected = new ArrayList<>();

    List<InstanceAggregate> runningInstances =
            instanceRepository.findByState(InstanceState.RUNNING);

    for (InstanceAggregate instance : runningInstances) {
        String instanceId = instance.getInstanceId().getValue();
        String hostId = resolveHostId(instance);  // lê tag "hostId" da instância

        Long lastBeat = lastHeartbeats.get(hostId);
        boolean isZombie = lastBeat == null
                || (currentTimeMs - lastBeat) > zombieTimeoutMs;

        if (isZombie) {
            emitZombieEvent(instanceId, currentTimeMs);
            detected.add(instanceId);
            // atualiza métricas internas
            zombieCount++;
            totalDetectionTimeMs += (lastBeat != null ? currentTimeMs - lastBeat : zombieTimeoutMs);
            detectionEvents++;
        }
    }

    return detected;
}
```

Uma instância é considerada zombie em dois casos:
1. **Nunca houve heartbeat** do host (`lastBeat == null`) — o host nunca se registrou.
2. **O último heartbeat é antigo demais** — `currentTimeMs - lastBeat > zombieTimeoutMs`.

O timeout padrão é de **5 minutos** (`DEFAULT_ZOMBIE_TIMEOUT_MS = 5 * 60 * 1000L`), mas pode ser configurado via construtor para facilitar testes.

#### Etapa 3 — emissão do `LifecycleEvent` com razão `ZOMBIE_DETECTED`

Quando uma instância zombie é detectada, um `LifecycleEvent` diagnóstico é emitido. Importante: **o estado da instância não muda** — o evento é apenas uma notificação para que os observers tomem as ações necessárias (alertar operadores, acionar remediação automática, etc.):

```java
// ZombieDetector.java — emissão do evento diagnóstico
private void emitZombieEvent(String instanceId, long timestamp) {
    LifecycleEvent event = new LifecycleEvent(
            UUID.randomUUID().toString(),
            instanceId,
            InstanceState.RUNNING,   // fromState: continua RUNNING
            InstanceState.RUNNING,   // toState: não muda — é um evento diagnóstico
            timestamp,
            "ZombieDetected"         // razão que identifica o tipo de evento
    );
    for (LifecycleObserver observer : observers) {
        observer.onLifecycleEvent(event);  // notifica todos os observers
    }
}
```

O diagrama abaixo resume o fluxo completo:

```mermaid
sequenceDiagram
    participant Scheduler
    participant HealthMonitor
    participant ZombieDetector
    participant InstanceRepository
    participant Observer

    Note over Scheduler: Executa periodicamente (ex: a cada 60s)
    Scheduler->>HealthMonitor: runHealthCheck(observedStates, currentTimeMs)
    HealthMonitor->>ZombieDetector: detectZombies(currentTimeMs)
    ZombieDetector->>InstanceRepository: findByState(RUNNING)
    InstanceRepository-->>ZombieDetector: [instância-A, instância-B, ...]

    loop Para cada instância RUNNING
        ZombieDetector->>ZombieDetector: resolveHostId(instance)
        ZombieDetector->>ZombieDetector: lastHeartbeats.get(hostId)
        alt Host silencioso (timeout excedido)
            ZombieDetector->>Observer: onLifecycleEvent(ZombieDetected)
        end
    end

    ZombieDetector-->>HealthMonitor: [instanceIds detectados como zombie]
    HealthMonitor->>Observer: onLifecycleEvent(ZombieDetected) [re-notifica]
```

---

### Degradação de saúde: N verificações consecutivas

Além da detecção de zombies (baseada em heartbeats do host), o `HealthMonitor` também monitora a **saúde reportada** de cada instância individualmente, via `ObservedInstanceState` — o estado observado que o `HostAgent` reporta após cada ciclo de reconciliação.

#### O limiar de degradação

Uma instância é considerada **degradada** quando seu `ObservedInstanceState` reporta saúde diferente de `HEALTHY` (ou quando não há estado observado). Porém, uma única verificação ruim pode ser um falso positivo (pico de carga, latência de rede momentânea). Por isso, o `HealthMonitor` só emite o evento `InstanceHealthDegraded` após **N verificações consecutivas** com saúde não-saudável:

```java
// HealthMonitor.java — Requisito 9.4 e 9.5
void evaluateInstanceHealth(String instanceId,
                            ObservedInstanceState observed,
                            long currentTimeMs) {
    boolean isDegraded = observed == null
            || !"HEALTHY".equalsIgnoreCase(observed.health())
            || observed.error() != null;

    if (isDegraded) {
        // Incrementa o contador de verificações degradadas consecutivas
        int count = degradedCheckCounts.merge(instanceId, 1, Integer::sum);
        if (count >= degradedThreshold) {
            emitHealthDegradedEvent(instanceId, currentTimeMs);
            // Reseta o contador para não emitir eventos em cada verificação subsequente
            degradedCheckCounts.put(instanceId, 0);
        }
    } else {
        // Verificação saudável: reseta o contador
        degradedCheckCounts.remove(instanceId);
    }
}
```

O threshold padrão é **3 verificações consecutivas** (`DEFAULT_DEGRADED_THRESHOLD = 3`), configurável via construtor. O comportamento é:

| Verificação | Estado reportado | Contador | Evento emitido? |
|---|---|---|---|
| 1ª | `UNHEALTHY` | 1 | Não |
| 2ª | `UNHEALTHY` | 2 | Não |
| 3ª | `UNHEALTHY` | 3 | **Sim** — `InstanceHealthDegraded` |
| 4ª | `HEALTHY` | 0 (resetado) | Não |
| 5ª | `UNHEALTHY` | 1 | Não |

O evento `InstanceHealthDegraded` também é um evento diagnóstico — o estado da instância permanece `RUNNING`. Ele sinaliza que a instância precisa de atenção, mas não a encerra automaticamente:

```java
// HealthMonitor.java — emissão do evento de degradação
private void emitHealthDegradedEvent(String instanceId, long timestamp) {
    LifecycleEvent event = new LifecycleEvent(
            UUID.randomUUID().toString(),
            instanceId,
            InstanceState.RUNNING,
            InstanceState.RUNNING,
            timestamp,
            "InstanceHealthDegraded"  // razão que identifica degradação
    );
    notifyObservers(event);
}
```

---

### Reconexão de host: `onHostReconnected`

Quando um host que estava silencioso volta a enviar heartbeats, o sistema precisa reconciliar o estado. O método `onHostReconnected` trata esse cenário:

```java
// HealthMonitor.java — Requisito 9.6
public void onHostReconnected(String hostId,
                              long timestamp,
                              Map<String, ObservedInstanceState> observedStates) {
    // 1. Registra o novo heartbeat no ZombieDetector
    zombieDetector.onHostReconnected(hostId, timestamp);

    // 2. Reseta contadores de degradação para instâncias saudáveis no host reconectado
    for (String instanceId : observedStates.keySet()) {
        ObservedInstanceState state = observedStates.get(instanceId);
        if (state != null && "HEALTHY".equalsIgnoreCase(state.health())) {
            degradedCheckCounts.remove(instanceId);
        }
    }

    metricsCollector.recordRequest(SERVICE_NAME);
}
```

O fluxo de reconexão:

```mermaid
sequenceDiagram
    participant HostAgent
    participant HealthMonitor
    participant ZombieDetector

    Note over HostAgent: Host volta após período de silêncio
    HostAgent->>HealthMonitor: onHostReconnected(hostId, timestamp, observedStates)
    HealthMonitor->>ZombieDetector: onHostReconnected(hostId, timestamp)
    ZombieDetector->>ZombieDetector: recordHeartbeat(hostId, timestamp)
    Note over ZombieDetector: Próxima varredura não marcará\neste host como zombie

    loop Para cada instância no host reconectado
        alt Estado observado é HEALTHY
            HealthMonitor->>HealthMonitor: degradedCheckCounts.remove(instanceId)
            Note over HealthMonitor: Contador de degradação zerado
        end
    end
```

Isso garante que instâncias que estavam acumulando contagens de degradação durante a ausência do host não disparem eventos `InstanceHealthDegraded` imediatamente após a reconexão, desde que o host reporte-as como saudáveis.

---

### O padrão Observer no `HealthMonitor`

O `HealthMonitor` implementa o padrão **Observer** (GoF) para notificar consumidores sobre eventos de saúde sem acoplamento direto. Qualquer componente que implemente `LifecycleObserver` pode se registrar e receber notificações:

```java
// HealthMonitor.java — gerenciamento de observers
public void addObserver(LifecycleObserver observer) {
    observers.add(observer);           // registra no HealthMonitor
    zombieDetector.addObserver(observer); // propaga ao ZombieDetector também
}

public void removeObserver(LifecycleObserver observer) {
    observers.remove(observer);
    zombieDetector.removeObserver(observer);
}
```

Quando `addObserver` é chamado, o observer é registrado **tanto no `HealthMonitor` quanto no `ZombieDetector`**. Isso garante que eventos emitidos diretamente pelo `ZombieDetector` (durante `detectZombies`) também cheguem aos observers, sem que o `HealthMonitor` precise intermediar cada notificação individual.

A lista de observers usa `CopyOnWriteArrayList`, que é thread-safe para leituras concorrentes — importante porque o scheduler pode chamar `runHealthCheck` enquanto outro thread registra um novo observer:

```java
// Ambas as classes usam CopyOnWriteArrayList para thread safety
private final CopyOnWriteArrayList<LifecycleObserver> observers = new CopyOnWriteArrayList<>();
```

O diagrama abaixo mostra como o padrão Observer conecta os componentes:

```mermaid
graph TD
    HM["HealthMonitor\n(Subject)"]
    ZD["ZombieDetector\n(Subject)"]
    MS["MeteringService\n(Observer)"]
    OR["Orchestrator\n(Observer)"]
    EXT["Outros Observers\n(Observer)"]

    HM -->|"notifyObservers(InstanceHealthDegraded)"| MS
    HM -->|"notifyObservers(InstanceHealthDegraded)"| OR
    HM -->|"notifyObservers(InstanceHealthDegraded)"| EXT
    ZD -->|"onLifecycleEvent(ZombieDetected)"| MS
    ZD -->|"onLifecycleEvent(ZombieDetected)"| OR
    ZD -->|"onLifecycleEvent(ZombieDetected)"| EXT

    style HM fill:#e8f5e9,stroke:#2e7d32
    style ZD fill:#e3f2fd,stroke:#1565C0
    style MS fill:#fff8e1,stroke:#f57f17
    style OR fill:#fce4ec,stroke:#c62828
```

O registro dos observers é feito no `ComputeServiceFactory` durante a montagem do sistema:

```java
// ComputeServiceFactory.java — registro de observers no HealthMonitor
HealthMonitor healthMonitor = new HealthMonitor(zombieDetector, instanceRepo, metricsCollector);
healthMonitor.addObserver(meteringService);   // MeteringService recebe eventos de saúde
healthMonitor.addObserver(orchestrator);      // Orchestrator pode acionar remediação
```

---

### Métricas expostas

O `HealthMonitor` expõe duas métricas operacionais, delegadas ao `ZombieDetector` (Requisito 9.6):

| Métrica | Método | Descrição |
|---|---|---|
| **Contagem de zombies** | `getZombieCount()` | Total acumulado de instâncias detectadas como zombie desde a inicialização do sistema |
| **Tempo médio de detecção** | `getAverageDetectionTimeMs()` | Média em milissegundos entre o último heartbeat recebido e o momento da detecção do zombie |

```java
// HealthMonitor.java — delegação de métricas ao ZombieDetector
public long getZombieCount() {
    return zombieDetector.getZombieCount();
}

public long getAverageDetectionTimeMs() {
    return zombieDetector.getAverageDetectionTimeMs();
}
```

Internamente, o `ZombieDetector` mantém três contadores:

```java
// ZombieDetector.java — contadores de métricas
private long zombieCount = 0L;          // total de zombies detectados
private long totalDetectionTimeMs = 0L; // soma dos tempos de detecção
private long detectionEvents = 0L;      // número de eventos de detecção

// Cálculo da média: evita divisão por zero
public long getAverageDetectionTimeMs() {
    return detectionEvents == 0 ? 0L : totalDetectionTimeMs / detectionEvents;
}
```

O tempo de detecção de cada zombie é calculado como `currentTimeMs - lastBeat` (ou `zombieTimeoutMs` se nunca houve heartbeat), representando quanto tempo o host ficou silencioso antes de ser detectado.

---

### Visão geral do subsistema

```mermaid
graph TD
    subgraph HealthSubsystem["Subsistema de Health Monitoring"]
        HM["HealthMonitor"]
        ZD["ZombieDetector"]
        HB["lastHeartbeats\nConcurrentHashMap"]
        DC["degradedCheckCounts\nConcurrentHashMap"]
    end

    subgraph Inputs["Entradas"]
        HA["HostAgent\n(heartbeats)"]
        OS["ObservedInstanceState\n(saúde por instância)"]
        SCH["Scheduler\n(trigger periódico)"]
    end

    subgraph Outputs["Saídas"]
        ZE["LifecycleEvent\nZombieDetected"]
        DE["LifecycleEvent\nInstanceHealthDegraded"]
        MT["Métricas\nzombieCount\navgDetectionTime"]
    end

    HA -->|"recordHeartbeat(hostId, ts)"| HM
    HM --> ZD
    ZD --> HB
    SCH -->|"runHealthCheck(states, ts)"| HM
    OS --> HM
    HM --> DC
    ZD -->|"emite"| ZE
    HM -->|"emite"| DE
    HM -->|"expõe"| MT

    style HM fill:#e8f5e9,stroke:#2e7d32
    style ZD fill:#e3f2fd,stroke:#1565C0
    style ZE fill:#fce4ec,stroke:#c62828
    style DE fill:#fff3e0,stroke:#e65100
```

---

> **Próxima seção:** A Seção 11 aborda o subsistema de virtualização — o **VMM (Virtual Machine Manager)** e o padrão **Adapter** que desacopla o `HostAgent` dos diferentes hipervisores suportados (KVM, Xen, mock). Lá veremos como o `RuntimeAdapter` abstrai as diferenças entre backends de virtualização, permitindo que o mesmo `HostAgent` funcione em ambientes heterogêneos.

---

## Seção 11: VMM — Abstração sobre o Runtime (Adapter Pattern)

> **Requisitos cobertos:** 10.1, 10.2, 10.3, 10.4, 10.5, 10.6

O módulo Compute precisa criar, iniciar, parar e encerrar máquinas virtuais — mas não quer depender de um hipervisor específico. Em desenvolvimento, queremos simular VMs em memória sem precisar de um runtime real. Em produção, queremos usar containers (via `finch`). No futuro, talvez queiramos usar KVM ou Firecracker. O código do `HostAgent` e do `Orchestrator` não deve mudar quando trocamos o backend de virtualização.

Esse é exatamente o problema que o padrão **Adapter** (GoF) resolve.

---

### 11.1 O Padrão Adapter — A Analogia do Adaptador de Tomada

#### Analogia

Imagine que você viajou para outro país e levou seu carregador de notebook. O problema: a tomada do quarto tem um formato diferente do seu plugue. A solução é um **adaptador de tomada**: um pequeno dispositivo que fica entre o plugue do seu carregador e a tomada do país, traduzindo um formato para o outro. Você não precisa trocar o carregador nem reformar a tomada — o adaptador faz a tradução.

No sistema, o padrão Adapter funciona da mesma forma:

- O **carregador** é o `HostAgent` — ele sabe o que quer fazer (criar VM, iniciar, parar), mas não sabe como o runtime específico funciona.
- A **tomada** é o runtime de virtualização — pode ser um mock em memória, um container via `finch`, ou um hipervisor KVM.
- O **adaptador** é a interface `VMMProvider` — define o contrato que o `HostAgent` usa, independentemente de qual runtime está por baixo.

```
HostAgent                VMMProvider              Implementação
(carregador)  ────────►  (adaptador)  ────────►   (tomada)
                         interface                 MockVMMProvider
                                                   ContainerVMMProvider
                                                   KVMVMMProvider (futuro)
```

O `HostAgent` nunca sabe se está falando com um mock ou com containers reais. Ele só conhece a interface `VMMProvider`.

---

### 11.2 A Interface `VMMProvider`

A interface `VMMProvider` define o contrato completo que qualquer backend de virtualização deve implementar. Ela cobre o ciclo de vida das VMs, gerenciamento de discos e dispositivos de rede, e interceptação de tráfego de rede:

```java
// VMMProvider.java — contrato estável para o runtime de virtualização
// Implementações: MockVMMProvider (testes/dev), ContainerVMMProvider (produção)
public interface VMMProvider {

    // ── Ciclo de vida da VM ──────────────────────────────────────────────────

    /** Cria a VM com os recursos especificados. Retorna um objeto VirtualMachine. */
    VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef);

    /** Inicia uma VM criada (STOPPED → RUNNING). */
    void startVM(String instanceId);

    /** Para uma VM em execução (RUNNING → STOPPED). Preserva o estado em disco. */
    void stopVM(String instanceId);

    /** Reinicia uma VM (RUNNING → REBOOTING → RUNNING). */
    void rebootVM(String instanceId);

    /** Encerra e destrói a VM permanentemente (qualquer estado → TERMINATED). */
    void terminateVM(String instanceId);

    /** Retorna o status atual da VM como VMStatus. */
    VMStatus getVMStatus(String instanceId);

    // ── Gerenciamento de discos e rede ───────────────────────────────────────

    /** Anexa um disco virtual à VM. */
    void attachDisk(String instanceId, VirtualDisk disk);

    /** Desanexa um disco da VM pelo ID. */
    void detachDisk(String instanceId, String diskId);

    /** Anexa um dispositivo de rede virtual à VM. */
    void attachNetworkDevice(String instanceId, VirtualNetworkDevice device);

    /** Desanexa um dispositivo de rede da VM pelo ID. */
    void detachNetworkDevice(String instanceId, String deviceId);

    // ── Interceptação de tráfego de rede ────────────────────────────────────

    /**
     * Registra um callback de egresso para a instância.
     * O callback é invocado sempre que a VM envia um pacote de rede.
     * Se já havia um callback registrado, ele é substituído.
     */
    void interceptEgress(String instanceId, Consumer<VirtualPacket> callback);

    /**
     * Entrega um pacote à interface de rede virtual da instância de destino.
     * Lança VMMException se a instância não estiver em estado RUNNING.
     */
    void deliverPacket(String instanceId, VirtualPacket packet);
}
```

Todas as operações podem lançar `VMMException`. O campo `isTransient()` indica se o erro é transitório (pode ser retentado) ou terminal (não adianta tentar de novo):

```java
// VMMException.java — distingue erros transitórios de terminais
public class VMMException extends RuntimeException {

    private final boolean transient_;

    /** true = erro transitório (ex: timeout, daemon não disponível) → pode retentar */
    /** false = erro terminal (ex: VM não encontrada, tipo incompatível) → não retentar */
    public boolean isTransient() {
        return transient_;
    }
}
```

---

### 11.3 O `RuntimeAdapter` — A Camada de Tradução

O `VMMProvider` fala a linguagem do runtime de virtualização: `createVM`, `startVM`, `stopVM`. Mas o `HostAgent` recebe um `DesiredInstanceSpec` — uma especificação declarativa do estado desejado. Quem faz a tradução entre esses dois mundos é o `RuntimeAdapter`.

```java
// DesiredInstanceSpec.java — especificação declarativa enviada pelo ControlPlane ao HostAgent
public record DesiredInstanceSpec(
    String instanceId,    // qual instância
    long version,         // versão do spec (para idempotência)
    int vCPUs,            // recursos de CPU
    long memoryMB,        // recursos de memória
    String imageRef,      // imagem a usar (ex: "ami-ubuntu-22")
    List<String> volumes, // IDs dos volumes a anexar
    List<String> enis,    // IDs das ENIs a conectar
    MetadataProfile metadataProfile, // metadados IMDS
    InstanceState desiredState,      // estado alvo: RUNNING, STOPPED, TERMINATED
    Map<String, String> bootParams   // parâmetros de boot adicionais
) {}
```

O `RuntimeAdapter.converge()` lê o `desiredState` do spec e decide quais operações do `VMMProvider` chamar:

```java
// RuntimeAdapter.java — traduz DesiredInstanceSpec em chamadas VMMProvider
public void converge(DesiredInstanceSpec spec) {
    VMStatus current = vmmProvider.getVMStatus(spec.instanceId());

    switch (spec.desiredState()) {
        case RUNNING -> {
            // Se a VM não existe ainda, cria primeiro
            if (current == VMStatus.TERMINATED || current == null) {
                vmmProvider.createVM(
                    spec.instanceId(), spec.vCPUs(), spec.memoryMB(), spec.imageRef());
            }
            // Se não está rodando, inicia
            if (current != VMStatus.RUNNING) {
                vmmProvider.startVM(spec.instanceId());
            }
        }
        case STOPPED -> {
            // Para apenas se estiver rodando
            if (current == VMStatus.RUNNING) {
                vmmProvider.stopVM(spec.instanceId());
            }
        }
        case TERMINATED -> {
            // Encerra se ainda não foi encerrada
            if (current != VMStatus.TERMINATED) {
                vmmProvider.terminateVM(spec.instanceId());
            }
        }
        default -> { /* PENDING, STOPPING, SHUTTING_DOWN — sem ação direta no VMM */ }
    }
}
```

Essa lógica é **idempotente**: chamar `converge()` múltiplas vezes com o mesmo spec não causa efeitos colaterais duplicados. Se a VM já está no estado desejado, nenhuma operação é executada.

O `RuntimeAdapter` também traduz o `VMStatus` (vocabulário do VMM) para `InstanceState` (vocabulário do domínio Compute):

```java
// RuntimeAdapter.java — mapeamento VMStatus → InstanceState
public InstanceState toInstanceState(VMStatus vmStatus) {
    return switch (vmStatus) {
        case CREATING              -> InstanceState.PENDING;
        case RUNNING, REBOOTING    -> InstanceState.RUNNING;
        case STOPPING              -> InstanceState.STOPPING;
        case STOPPED               -> InstanceState.STOPPED;
        case TERMINATING           -> InstanceState.SHUTTING_DOWN;
        case TERMINATED            -> InstanceState.TERMINATED;
        case ERROR                 -> InstanceState.SHUTTING_DOWN;
    };
}
```

O diagrama abaixo mostra como o `HostAgent`, o `RuntimeAdapter` e o `VMMProvider` se relacionam:

```mermaid
graph TD
    subgraph ControlPlane["Control Plane"]
        OR["Orchestrator"]
        SPEC["DesiredInstanceSpec\n(declarativo, versionado)"]
    end

    subgraph DataPlane["Data Plane — Host"]
        HA["HostAgent\n(Template Method)"]
        RA["RuntimeAdapter\n(tradução)"]
    end

    subgraph VMM["Camada VMM (Adapter Pattern)"]
        VP["VMMProvider\n(interface)"]
        MK["MockVMMProvider\n(testes)"]
        CT["ContainerVMMProvider\n(produção)"]
        KV["KVMVMMProvider\n(futuro)"]
    end

    OR -->|"reconcile(spec)"| HA
    HA -->|"converge(spec)"| RA
    RA -->|"createVM / startVM / stopVM / terminateVM"| VP
    VP -.->|"implementa"| MK
    VP -.->|"implementa"| CT
    VP -.->|"implementa"| KV
    RA -->|"getVMStatus()"| VP
    RA -->|"toInstanceState(vmStatus)"| HA

    style VP fill:#e8f4f8,stroke:#1565C0
    style RA fill:#fff3e0,stroke:#e65100
    style MK fill:#e8f5e9,stroke:#2e7d32
    style CT fill:#f3e5f5,stroke:#6a1b9a
    style KV fill:#fce4ec,stroke:#c62828,stroke-dasharray: 5 5
```

---

### 11.4 O `VMStatus` e o Mapeamento para `InstanceState`

O `VMStatus` é o vocabulário interno do VMM — os estados que o runtime de virtualização conhece. O `InstanceState` é o vocabulário do domínio Compute — os estados que o `InstanceAggregate` e a API expõem para os tenants.

```java
// VMStatus.java — estados do runtime de virtualização
public enum VMStatus {
    CREATING,    // container/VM sendo criado (finch run em andamento)
    RUNNING,     // container/VM em execução
    STOPPING,    // container/VM sendo parado
    STOPPED,     // container/VM parado (estado preservado)
    REBOOTING,   // container/VM reiniciando
    TERMINATING, // container/VM sendo destruído
    TERMINATED,  // container/VM destruído (não existe mais)
    ERROR        // estado de erro — runtime reportou falha
}
```

A tabela abaixo mostra o mapeamento completo entre os dois vocabulários:

| `VMStatus` (runtime) | `InstanceState` (domínio) | Significado |
|---|---|---|
| `CREATING` | `PENDING` | VM sendo criada — ainda não está pronta |
| `RUNNING` | `RUNNING` | VM em execução — pronta para receber tráfego |
| `REBOOTING` | `RUNNING` | Reinicializando — tratado como RUNNING pelo domínio |
| `STOPPING` | `STOPPING` | VM sendo parada — transição em andamento |
| `STOPPED` | `STOPPED` | VM parada — pode ser reiniciada |
| `TERMINATING` | `SHUTTING_DOWN` | VM sendo destruída — irreversível |
| `TERMINATED` | `TERMINATED` | VM destruída — não existe mais |
| `ERROR` | `SHUTTING_DOWN` | Erro no runtime — tratado como encerramento |

O mapeamento `REBOOTING → RUNNING` e `ERROR → SHUTTING_DOWN` são decisões de design: do ponto de vista do tenant, uma VM reiniciando ainda está "rodando" (o serviço pode ter uma breve interrupção, mas a instância não mudou de estado); e um erro no runtime é tratado como início de encerramento para acionar o fluxo de limpeza de recursos.

---

### 11.5 As Implementações: `MockVMMProvider` e `ContainerVMMProvider`

#### `MockVMMProvider` — Para Testes e Desenvolvimento

O `MockVMMProvider` simula VMs inteiramente em memória, usando `ConcurrentHashMap` para armazenar o estado. Não há processos reais, não há containers, não há I/O de rede. É a implementação usada em todos os testes unitários e de integração do módulo Compute.

```java
// MockVMMProvider.java — simula VMs em memória com ConcurrentHashMap
public class MockVMMProvider implements VMMProvider {

    private final MockVMMConfig config;  // configuração de falhas injetadas
    private final Map<String, MockVirtualMachine> vms = new ConcurrentHashMap<>();
    private final Map<String, Map<String, MockVirtualDisk>> attachedDisks = new ConcurrentHashMap<>();
    private final Map<String, Map<String, MockVirtualNetworkDevice>> attachedNetDevices = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Consumer<VirtualPacket>> egressCallbacks = new ConcurrentHashMap<>();

    @Override
    public VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef) {
        config.checkFailure("createVM"); // lança VMMException se configurado para falhar
        MockVirtualMachine vm = new MockVirtualMachine(instanceId, vCPUs, memoryMB, imageRef);
        vm.setStatus(VMStatus.STOPPED);  // criada mas ainda não iniciada
        vms.put(instanceId, vm);
        attachedDisks.put(instanceId, new ConcurrentHashMap<>());
        attachedNetDevices.put(instanceId, new ConcurrentHashMap<>());
        return vm;
    }

    @Override
    public void startVM(String instanceId) {
        config.checkFailure("startVM");
        MockVirtualMachine vm = requireVM(instanceId);
        vm.setStatus(VMStatus.RUNNING); // transição imediata — sem latência real
    }

    @Override
    public VMStatus getVMStatus(String instanceId) {
        config.checkFailure("getVMStatus");
        MockVirtualMachine vm = vms.get(instanceId);
        return vm != null ? vm.getStatus() : VMStatus.TERMINATED; // VM não encontrada = TERMINATED
    }

    // ... outros métodos seguem o mesmo padrão
}
```

Um recurso poderoso do `MockVMMProvider` é a **injeção de falhas** via `MockVMMConfig`. Isso permite testar cenários de erro sem precisar de um runtime real:

```java
// MockVMMConfig.java — configura falhas por operação
MockVMMConfig config = new MockVMMConfig()
    .failOn("startVM", true)   // startVM lança VMMException transitória (retentável)
    .failOn("createVM", false); // createVM lança VMMException terminal (não retentar)

MockVMMProvider provider = new MockVMMProvider(config);

// Agora provider.startVM("i-abc") lança VMMException(isTransient=true)
// E provider.createVM("i-abc", ...) lança VMMException(isTransient=false)
```

O `MockVMMProvider` também suporta simulação de tráfego de egresso para testes de rede:

```java
// Simula um pacote enviado pela VM — dispara o callback de egresso registrado
provider.simulateEgress("i-abc123", new VirtualPacket(srcIp, dstIp, protocol, ...));
```

#### `ContainerVMMProvider` — Para Produção (via `finch`)

O `ContainerVMMProvider` usa containers como VMs, delegando cada operação ao CLI do runtime de containers via `CLIExecutor`. Por padrão, o CLI configurado é `finch` (conforme a regra do projeto).

```java
// ContainerVMMProvider.java — usa containers como VMs via CLI (finch)
public class ContainerVMMProvider implements VMMProvider {

    private final ConcurrentHashMap<String, ContainerVirtualMachine> vms = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ContainerVirtualDisk>> attachedDisks;
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ContainerVirtualNetworkDevice>> attachedNetDevices;
    private final CLIExecutor cli; // executa comandos finch via ProcessBuilder

    @Override
    public VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef) {
        List<String> cmd = new ArrayList<>();
        cmd.add("run");
        cmd.add("-d");
        cmd.add("--name");   cmd.add(instanceId);
        cmd.add("--cpus");   cmd.add(String.valueOf(vCPUs));
        cmd.add("--memory"); cmd.add(memoryMB + "m");

        // Inclui volumes pré-registrados como flags --volume
        ConcurrentHashMap<String, ContainerVirtualDisk> preRegisteredDisks = attachedDisks.get(instanceId);
        if (preRegisteredDisks != null) {
            for (ContainerVirtualDisk disk : preRegisteredDisks.values()) {
                cmd.add("--volume");
                cmd.add(disk.getDiskId() + ":" + disk.getMountPath());
            }
        }

        cmd.add(imageRef);
        cmd.add("sleep"); cmd.add("infinity"); // mantém o container vivo

        cli.execute(cmd.toArray(new String[0])); // executa: finch run -d --name i-abc ...
        // ...
    }

    @Override
    public VMStatus getVMStatus(String instanceId) {
        try {
            // finch inspect --format {{.State.Status}} i-abc123
            String output = cli.execute("inspect", "--format", "{{.State.Status}}", instanceId);
            return mapCliStatus(output.trim()); // "running" → VMStatus.RUNNING
        } catch (VMMException e) {
            if (!e.isTransient() && isContainerNotFound(e.getMessage())) {
                return VMStatus.TERMINATED; // container não existe = TERMINATED
            }
            throw e;
        }
    }

    // Mapeamento do status do CLI para VMStatus
    private VMStatus mapCliStatus(String cliStatus) {
        return switch (cliStatus.toLowerCase()) {
            case "running"           -> VMStatus.RUNNING;
            case "exited", "stopped" -> VMStatus.STOPPED;
            case "created"           -> VMStatus.CREATING;
            case "restarting"        -> VMStatus.REBOOTING;
            case "paused"            -> VMStatus.STOPPED;
            default                  -> VMStatus.ERROR;
        };
    }
}
```

O `CLIExecutor` encapsula a execução de processos via `ProcessBuilder`, com timeout configurável e classificação automática de erros transitórios:

```java
// CLIExecutor.java — executa comandos finch com timeout e classificação de erros
class CLIExecutor {

    // Padrões que indicam erros transitórios (retentáveis)
    private static final List<String> TRANSIENT_PATTERNS = List.of(
        "connection refused",
        "daemon not running",
        "timeout"
    );

    String execute(String... args) throws VMMException {
        List<String> command = buildCommand(args); // prepend "finch"
        Process process = startProcess(command);

        boolean finished = process.waitFor(config.timeoutSeconds(), TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            throw new VMMException("CLI command timed out after " + config.timeoutSeconds() + "s", true);
        }

        if (process.exitValue() != 0) {
            String stderr = readStream(process.errorReader());
            boolean isTransient = isTransientError(stderr); // verifica padrões conhecidos
            throw new VMMException("CLI command failed: " + stderr, isTransient);
        }

        return readStream(process.inputReader()); // retorna stdout
    }
}
```

A configuração do CLI é feita via `ContainerRuntimeConfig`:

```java
// ContainerRuntimeConfig.java — configuração imutável do runtime de containers
public final class ContainerRuntimeConfig {

    // Padrão: "finch" com timeout de 30 segundos
    public ContainerRuntimeConfig() {
        this("finch", 30);
    }

    public ContainerRuntimeConfig(String cliBinary, int timeoutSeconds) {
        // cliBinary: "finch" (padrão), "nerdctl", ou outro CLI compatível
        // timeoutSeconds: tempo máximo de espera por comando
    }
}
```

---

### 11.6 Os Produtos da Fábrica: `VirtualMachine`, `VirtualDisk` e `VirtualNetworkDevice`

Além do `VMMProvider`, a camada VMM define três interfaces de produto que representam os recursos gerenciados:

```java
// VirtualMachine.java — representa uma VM gerenciada pelo VMMProvider
public interface VirtualMachine {
    String getInstanceId(); // ID da instância associada
    VMStatus getStatus();   // status atual da VM
    int getVCPUs();         // número de vCPUs alocadas
    long getMemoryMB();     // memória em MB alocada
    String getImageRef();   // referência da imagem usada
}

// VirtualDisk.java — representa um disco virtual
public interface VirtualDisk {
    String getDiskId();   // identificador único do disco
    long getSizeBytes();  // tamanho em bytes
    boolean isAttached(); // true se está anexado a uma VM
}

// VirtualNetworkDevice.java — representa um dispositivo de rede virtual
public interface VirtualNetworkDevice {
    String getDeviceId();   // identificador único do dispositivo
    String getMacAddress(); // endereço MAC do dispositivo
    boolean isAttached();   // true se está anexado a uma VM
}
```

Cada implementação de `VMMProvider` tem suas próprias implementações concretas desses produtos:

| Interface | MockVMMProvider | ContainerVMMProvider |
|---|---|---|
| `VirtualMachine` | `MockVirtualMachine` | `ContainerVirtualMachine` |
| `VirtualDisk` | `MockVirtualDisk` | `ContainerVirtualDisk` |
| `VirtualNetworkDevice` | `MockVirtualNetworkDevice` | `ContainerVirtualNetworkDevice` |

Essa separação garante que os produtos de uma família sejam sempre compatíveis entre si: você não pode anexar um `MockVirtualDisk` a uma VM gerenciada pelo `ContainerVMMProvider` (o código lança `VMMException` com mensagem "Incompatible disk type").

---

### 11.7 Como Adicionar um Novo `VMMProvider` via `VMMProviderFactory`

O ponto de extensão para novos backends de virtualização é a interface `VMMProviderFactory`. Ela segue o padrão **Abstract Factory** (GoF): cada fábrica cria uma família coesa de objetos (`VMMProvider` + `VirtualDisk` + `VirtualNetworkDevice`) que são compatíveis entre si.

```java
// VMMProviderFactory.java — Abstract Factory para famílias de objetos VMM
public interface VMMProviderFactory {

    /** Cria o VMMProvider desta família. */
    VMMProvider createProvider();

    /** Cria um disco virtual com o ID e tamanho especificados. */
    VirtualDisk createDisk(String diskId, long sizeBytes);

    /** Cria um dispositivo de rede virtual com o ID e MAC especificados. */
    VirtualNetworkDevice createNetworkDevice(String deviceId, String macAddress);
}
```

Para adicionar um novo provider (por exemplo, `KVMVMMProvider` para usar KVM em vez de containers), siga estes passos:

**Passo 1 — Implementar as interfaces de produto:**

```java
// KVMVirtualMachine.java — produto concreto para KVM
public class KVMVirtualMachine implements VirtualMachine {
    // implementação usando libvirt ou QEMU API
}

// KVMVirtualDisk.java — disco KVM (imagem qcow2)
public class KVMVirtualDisk implements VirtualDisk {
    // implementação usando qemu-img
}

// KVMVirtualNetworkDevice.java — dispositivo de rede KVM (tap interface)
public class KVMVirtualNetworkDevice implements VirtualNetworkDevice {
    // implementação usando ip tuntap
}
```

**Passo 2 — Implementar o `VMMProvider`:**

```java
// KVMVMMProvider.java — implementação usando KVM/QEMU
public class KVMVMMProvider implements VMMProvider {

    @Override
    public VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef) {
        // virsh define --file /tmp/vm-{instanceId}.xml
        // ...
    }

    @Override
    public void startVM(String instanceId) {
        // virsh start {instanceId}
    }

    @Override
    public VMStatus getVMStatus(String instanceId) {
        // virsh domstate {instanceId} → mapear para VMStatus
    }

    // ... implementar todos os métodos da interface VMMProvider
}
```

**Passo 3 — Implementar a `VMMProviderFactory`:**

```java
// KVMVMMProviderFactory.java — fábrica para a família KVM
public class KVMVMMProviderFactory implements VMMProviderFactory {

    @Override
    public VMMProvider createProvider() {
        // Verifica se o KVM está disponível: virsh version
        // Lança VMMException se não estiver
        return new KVMVMMProvider();
    }

    @Override
    public VirtualDisk createDisk(String diskId, long sizeBytes) {
        return new KVMVirtualDisk(diskId, sizeBytes);
    }

    @Override
    public VirtualNetworkDevice createNetworkDevice(String deviceId, String macAddress) {
        return new KVMVirtualNetworkDevice(deviceId, macAddress);
    }
}
```

**Passo 4 — Injetar no `HostAgent`:**

```java
// ComputeServiceFactory.java (ou configuração equivalente)
VMMProviderFactory factory = new KVMVMMProviderFactory(); // troca aqui
VMMProvider vmmProvider = factory.createProvider();
RuntimeAdapter runtimeAdapter = new RuntimeAdapter(vmmProvider);

HostAgent hostAgent = new HostAgent(hostId, vmmProvider, runtimeAdapter, serviceRegistry, ...);
```

O `HostAgent` e o `RuntimeAdapter` não precisam de nenhuma alteração — eles só conhecem as interfaces `VMMProvider`, `VirtualDisk` e `VirtualNetworkDevice`. Toda a lógica específica do KVM fica encapsulada na nova família de classes.

---

### Visão Geral da Camada VMM

```mermaid
graph TD
    subgraph Factories["Fábricas (Abstract Factory)"]
        MF["MockVMMProviderFactory\n(testes)"]
        CF["ContainerVMMProviderFactory\n(produção)"]
        KF["KVMVMMProviderFactory\n(futuro)"]
    end

    subgraph Providers["Providers (Adapter)"]
        MP["MockVMMProvider"]
        CP["ContainerVMMProvider"]
        KP["KVMVMMProvider"]
    end

    subgraph Products["Produtos"]
        direction LR
        VM["VirtualMachine"]
        VD["VirtualDisk"]
        VN["VirtualNetworkDevice"]
    end

    subgraph Runtime["Runtimes Reais"]
        MEM["Memória\n(ConcurrentHashMap)"]
        FINCH["finch CLI\n(containers)"]
        KVM["KVM/QEMU\n(hipervisor)"]
    end

    MF -->|"createProvider()"| MP
    CF -->|"createProvider()"| CP
    KF -->|"createProvider()"| KP

    MF -->|"createDisk / createNetworkDevice"| Products
    CF -->|"createDisk / createNetworkDevice"| Products
    KF -->|"createDisk / createNetworkDevice"| Products

    MP -->|"delega"| MEM
    CP -->|"CLIExecutor"| FINCH
    KP -->|"virsh/libvirt"| KVM

    style MP fill:#e8f5e9,stroke:#2e7d32
    style CP fill:#f3e5f5,stroke:#6a1b9a
    style KP fill:#fce4ec,stroke:#c62828,stroke-dasharray: 5 5
    style MF fill:#e8f5e9,stroke:#2e7d32
    style CF fill:#f3e5f5,stroke:#6a1b9a
    style KF fill:#fce4ec,stroke:#c62828,stroke-dasharray: 5 5
```

---

> **Próxima seção:** A Seção 12 aborda a **Integração com VPC e Observabilidade** — como o módulo Compute se conecta ao módulo VPC para gerenciar ENIs, e como métricas, `WorkflowEvent`s e os Golden Signals permitem monitorar e diagnosticar o sistema em produção.

---

## Seção 12: Integração com VPC e Observabilidade

Esta seção cobre os dois temas que fecham o ciclo do módulo Compute: como ele se conecta ao módulo VPC para gerenciar interfaces de rede, e como expõe observabilidade para operadores monitorarem o sistema em produção.

---

### 12.1 NetworkProvider — Desacoplando Compute do VPC

#### O problema do acoplamento

O módulo Compute precisa criar e liberar interfaces de rede (ENIs) para cada instância. Mas o módulo VPC tem seu próprio modelo de domínio: `Attachment`, `VirtualNetwork`, `Subnet`. Se o Compute dependesse diretamente dessas classes, qualquer mudança no VPC quebraria o Compute — e vice-versa.

A solução é o **padrão Adapter (GoF)**: definir uma interface no lado do Compute que fala a linguagem do Compute (`ENI`), e implementá-la com uma classe que traduz para o VPC.

```
Compute                          VPC
──────────────────────────────────────────────────────
Orchestrator
    │
    │ usa
    ▼
NetworkProvider (interface)      ← fronteira do módulo
    │
    │ implementado por
    ▼
VpcNetworkProvider ──────────────► VpcService
                   traduz          (domínio VPC)
    Attachment ←──────────────────► ENI
```

#### A interface `NetworkProvider`

```java
// NetworkProvider.java — interface no pacote vpc.integration
// O compute só conhece esta interface; nunca importa classes do módulo VPC diretamente.
public interface NetworkProvider {

    /**
     * Cria um Attachment na subnet indicada e retorna como ENI.
     * isPrimary=true → interface primária da instância.
     */
    ENI createAttachment(String subnetId, List<String> securityGroupIds, boolean isPrimary);

    /**
     * Cria um Attachment secundário e já o associa ao workload.
     */
    ENI createSecondaryAttachment(String subnetId, String workloadId);

    /**
     * Associa um Attachment existente a um workload (instância).
     * Retorna a ENI atualizada com o workloadId preenchido.
     */
    ENI attachToWorkload(String attachmentId, String workloadId);

    /**
     * Desassocia um Attachment do workload, preservando IP e MAC.
     */
    void detachFromWorkload(String attachmentId);

    /**
     * Libera (deleta) um Attachment específico.
     */
    void releaseAttachment(String attachmentId);

    /**
     * Libera TODOS os Attachments associados ao workload.
     * Chamado no rollback e no terminate da instância.
     */
    void releaseWorkloadAttachments(String workloadId);
}
```

Os três métodos centrais do ciclo de vida são `createAttachment`, `attachToWorkload` e `releaseWorkloadAttachments` — os demais são auxiliares para cenários de múltiplas interfaces.

#### A tradução `Attachment` → `ENI`

O `VpcNetworkProvider` implementa a interface delegando para o `VpcService` e traduzindo o modelo VPC para o modelo Compute:

```java
// VpcNetworkProvider.java — o Adapter concreto
public class VpcNetworkProvider implements NetworkProvider {

    private final VpcService vpcService;
    private final AttachmentRepository attachmentRepository;

    @Override
    public ENI createAttachment(String subnetId, List<String> securityGroupIds, boolean isPrimary) {
        // Chama o VPC para criar o Attachment no domínio VPC
        Attachment attachment = vpcService.createAttachment(subnetId, securityGroupIds, isPrimary);
        // Traduz para ENI — o único tipo que o Compute conhece
        return toENI(attachment);
    }

    @Override
    public ENI attachToWorkload(String attachmentId, String workloadId) {
        Attachment attachment = vpcService.attachToWorkload(attachmentId, workloadId);
        return toENI(attachment);
    }

    @Override
    public void releaseWorkloadAttachments(String workloadId) {
        // Busca todos os Attachments do workload no repositório VPC
        List<Attachment> attachments = attachmentRepository.findByWorkloadId(workloadId);
        for (Attachment attachment : attachments) {
            vpcService.deleteAttachment(attachment.attachmentId());
        }
    }

    // ── Tradução (núcleo do Adapter) ──────────────────────────────────────────

    private ENI toENI(Attachment attachment) {
        return new ENI(
            attachment.attachmentId(),    // eniId — mesmo ID do Attachment no VPC
            attachment.workloadId(),      // instanceId associada
            attachment.subnetId(),
            attachment.virtualNetworkId(),
            attachment.availabilityZone(),
            attachment.privateIpAddress(),
            null,                         // publicIpAddress — gerenciado fora do VPC
            attachment.macAddress(),      // MAC permanente — identidade da ENI
            Collections.unmodifiableList(attachment.securityGroupIds()),
            attachment.isPrimary(),
            attachment.createdAt()
        );
    }
}
```

O campo `macAddress` merece atenção: ele é a **identidade permanente** da ENI. Mesmo que o IP mude, o MAC permanece o mesmo — o que permite que o sistema operacional dentro da instância reconheça a interface após uma parada e reinício.

#### Ciclo de vida da ENI do ponto de vista do Compute

```mermaid
sequenceDiagram
    participant O as Orchestrator
    participant NP as NetworkProvider
    participant VPC as VpcService

    Note over O: Fase ALLOCATED — provisionamento

    O->>NP: createAttachment(subnetId, sgIds, isPrimary=true)
    NP->>VPC: createAttachment(...)
    VPC-->>NP: Attachment {attachmentId, privateIp, mac, ...}
    NP-->>O: ENI {eniId, privateIp, mac, ...}

    O->>NP: attachToWorkload(eni.eniId(), instanceId)
    NP->>VPC: attachToWorkload(attachmentId, instanceId)
    VPC-->>NP: Attachment atualizado com workloadId
    NP-->>O: ENI atualizada

    Note over O: ENI incorporada ao InstanceAggregate
    Note over O: Instância roda (RUNNING)

    Note over O: Fase TERMINATE — encerramento

    O->>NP: releaseWorkloadAttachments(instanceId)
    NP->>VPC: findByWorkloadId(instanceId) → lista de Attachments
    loop para cada Attachment
        NP->>VPC: deleteAttachment(attachmentId)
    end
    Note over O: ENI liberada — IP e MAC devolvidos ao pool
```

O fluxo completo em código, extraído do `Orchestrator.allocateResources()`:

```java
// Orchestrator.java — fase ALLOCATED
private void allocateResources(...) throws Exception {
    for (String instanceId : instanceIds) {

        // Passo 1: criar a ENI primária na subnet solicitada
        ENI eni = networkProvider.createAttachment(
                request.subnetId(), request.securityGroupIds(), true);

        // Passo 2: associar a ENI à instância (workload)
        eni = networkProvider.attachToWorkload(eni.eniId(), instanceId);

        // Passo 3: alocar volumes de armazenamento
        List<Volume> volumes = storageService.resolveAndAttach(
                instanceId, resolvedAZ, request.accountId(), bdms);

        // Passo 4: construir o InstanceAggregate com todos os recursos alocados
        InstanceAggregate aggregate = new InstanceAggregateBuilder()
                .instanceId(InstanceId.of(instanceId))
                .network(new NetworkComponent(List.of(eni)))  // ENI incorporada aqui
                .storage(new StorageComponent(bdms, volumes))
                // ... demais campos
                .build();

        instanceRepository.save(aggregate);

        recordTransition(instanceId, SCHEDULED, ALLOCATED, "ENI and volumes allocated");
    }
}
```

#### Rollback: liberando a ENI em caso de falha

Se qualquer fase posterior ao `ALLOCATED` falhar (ex.: o `HostAgent` não consegue provisionar a VM), o `Orchestrator` executa o rollback na ordem inversa da alocação:

```java
// Orchestrator.java — rollback de recursos
private void rollbackResources(InstanceContext ctx) {
    // 1. Liberar o PlacementLease (devolver capacidade ao host)
    if (ctx.lease != null) {
        ctx.lease.release();
    }

    // 2. Liberar a ENI (devolver IP e MAC ao pool VPC)
    if (ctx.eni != null) {
        networkProvider.releaseWorkloadAttachments(ctx.instanceId);
    }

    // 3. Liberar os volumes de armazenamento
    if (ctx.volumes != null) {
        storageService.releaseVolumes(ctx.instanceId);
    }
}
```

A ordem importa: o lease é liberado primeiro para que o host fique disponível para outras instâncias o mais rápido possível, antes de liberar os recursos de rede e armazenamento.

---

### 12.2 Observabilidade — Métricas e Golden Signals

Um sistema de computação em nuvem sem observabilidade é uma caixa preta. O módulo Compute expõe métricas em quatro pontos distintos, mapeados diretamente para os **Four Golden Signals** do SRE (Site Reliability Engineering): latência, tráfego, erros e saturação.

#### Os quatro pontos de coleta

```mermaid
graph LR
    subgraph API["ComputeAPI\n(tráfego + latência + erros)"]
        CM["ComputeMetrics\nrecordApiCall\nrecordApiLatency\nrecordApiError"]
    end

    subgraph ORCH["Orchestrator\n(latência de workflow)"]
        WE["WorkflowEvents\nauditoria de cada fase"]
    end

    subgraph HM["HealthMonitor\n(saturação)"]
        ZC["zombieCount\navgDetectionTimeMs"]
    end

    subgraph MS["MeteringService\n(uso de recursos)"]
        UR["UsageRecords\nINSTANCE_RUNNING\nVOLUME_ATTACHED\nPUBLIC_IP_ALLOCATED"]
    end

    API --> ORCH --> HM --> MS
```

#### 1. `ComputeAPI` — tráfego, latência e erros

A `ComputeAPI` envolve cada operação com chamadas ao `ComputeMetrics`:

```java
// ComputeMetrics.java — fachada sobre MetricsCollector
public final class ComputeMetrics {

    /** Tráfego: conta cada chamada de API recebida. */
    public void recordApiCall(String operation) {
        metricsCollector.recordRequest(SERVICE_NAME);
    }

    /** Latência: calcula o tempo decorrido desde startTimeMs e registra. */
    public void recordApiLatency(String operation, long startTimeMs) {
        long elapsedMs = System.currentTimeMillis() - startTimeMs;
        metricsCollector.recordLatency(SERVICE_NAME, elapsedMs);
    }

    /** Erros: registra falhas com o código HTTP correspondente. */
    public void recordApiError(String operation, int statusCode) {
        metricsCollector.recordError(SERVICE_NAME, statusCode);
    }

    /** Saturação: razão instâncias em execução / capacidade máxima. */
    public void recordInstanceSaturation(int runningInstances, int maxInstances) {
        double saturation = maxInstances > 0
                ? (double) runningInstances / maxInstances
                : 0.0;
        metricsCollector.recordSaturation(SERVICE_NAME, saturation);
    }
}
```

Cada `ComputeCommand` segue o mesmo padrão ao ser executado pela `ComputeAPI`:

```java
// ComputeAPI.java — padrão de instrumentação por operação
public RunInstancesResult runInstances(RunInstancesRequest request) {
    long startTime = System.currentTimeMillis();
    metrics.recordApiCall("RunInstances");
    try {
        RunInstancesCommand cmd = new RunInstancesCommand(request, admissionService);
        RunInstancesResult result = cmd.execute();
        metrics.recordApiLatency("RunInstances", startTime);
        return result;
    } catch (Exception e) {
        metrics.recordApiError("RunInstances", 500);
        throw e;
    }
}
```

#### 2. `Orchestrator` — auditoria via `WorkflowEvent`

Cada transição de fase no workflow de provisionamento gera um `WorkflowEvent` imutável:

```java
// WorkflowEvent.java — registro de auditoria de cada transição
public record WorkflowEvent(
        String eventId,       // UUID único do evento
        String instanceId,    // instância sendo provisionada
        WorkflowState previousState,  // estado anterior (ex.: SCHEDULED)
        WorkflowState newState,       // estado novo (ex.: ALLOCATED)
        long timestamp,       // epoch millis da transição
        String reason         // descrição legível (ex.: "ENI and volumes allocated")
) {}
```

Os `WorkflowEvent`s formam uma **trilha de auditoria completa** do provisionamento. Para diagnosticar por que uma instância ficou presa em `PROVISIONING`, basta consultar os eventos:

```
eventId=abc  instanceId=i-001  ACCEPTED → ADMITTED      "admission passed"
eventId=def  instanceId=i-001  ADMITTED → RESOLVED      "instance type resolved"
eventId=ghi  instanceId=i-001  RESOLVED → SCHEDULED     "host-42 selected"
eventId=jkl  instanceId=i-001  SCHEDULED → ALLOCATED    "ENI and volumes allocated"
eventId=mno  instanceId=i-001  ALLOCATED → PROVISIONING "spec delivered to host-42"
             ← sem evento PROVISIONING → BOOTING após 30s → timeout detectado
```

O `Orchestrator` registra cada transição com `recordTransition()`:

```java
// Orchestrator.java — registro de WorkflowEvent a cada fase
private void recordTransition(String instanceId,
                               WorkflowState from,
                               WorkflowState to,
                               String reason) {
    WorkflowEvent event = new WorkflowEvent(
            UUID.randomUUID().toString(),
            instanceId,
            from,
            to,
            System.currentTimeMillis(),
            reason
    );
    workflowEventRepository.append(event);
}
```

#### 3. `HealthMonitor` — saturação via contagem de zombies

O `HealthMonitor` expõe duas métricas de saturação:

```java
// HealthMonitor.java — métricas de saúde
public long getZombieCount() {
    return zombieDetector.getZombieCount();
}

public long getAverageDetectionTimeMs() {
    return zombieDetector.getAverageDetectionTimeMs();
}
```

- `zombieCount`: número de instâncias que o ControlPlane acredita estar `RUNNING` mas cujo `HostAgent` parou de enviar heartbeats. Um valor crescente indica problema sistêmico (partição de rede, falha de host).
- `averageDetectionTimeMs`: tempo médio entre a última heartbeat e a detecção do zombie. Mede a eficácia do monitoramento.

Internamente, cada zombie detectado também gera um `LifecycleEvent` com razão `ZOMBIE_DETECTED` e registra um erro no `MetricsCollector`:

```java
// HealthMonitor.java — emissão de evento e métrica ao detectar zombie
for (String zombieId : zombies) {
    notifyObservers(new LifecycleEvent(
            UUID.randomUUID().toString(),
            zombieId,
            InstanceState.RUNNING,
            InstanceState.RUNNING,
            currentTimeMs,
            ZombieDetector.ZOMBIE_REASON   // "ZOMBIE_DETECTED"
    ));
    metricsCollector.recordError(SERVICE_NAME, 503);  // sinal de erro
}
```

#### 4. `MeteringService` — uso de recursos via Observer

O `MeteringService` implementa `LifecycleObserver` e é notificado a cada transição de estado da `InstanceStateMachine`. Ele emite `UsageRecord`s imutáveis para três tipos de recurso:

```java
// UsageRecord.java — registro imutável de consumo de recurso
public record UsageRecord(
        String recordId,
        String instanceId,
        UsageType resourceType,   // INSTANCE_RUNNING, VOLUME_ATTACHED, PUBLIC_IP_ALLOCATED
        String accountId,
        long startTimestamp,      // epoch millis — início do uso
        long endTimestamp,        // epoch millis — fim do uso
        long quantity,            // segundos faturados (mínimo: 60s)
        String unit,              // "seconds"
        Map<String, String> metadata  // ex.: {"billingAdjusted": "true"}
) {}
```

```java
// UsageType.java — tipos de recurso medidos
public enum UsageType {
    INSTANCE_RUNNING,       // segundos com a instância em RUNNING
    VOLUME_ATTACHED,        // segundos com volume EBS anexado
    PUBLIC_IP_ALLOCATED     // segundos com IP público alocado
}
```

O fluxo de medição:

```mermaid
sequenceDiagram
    participant SM as InstanceStateMachine
    participant MS as MeteringService
    participant UR as UsageRecordRepository

    SM->>MS: onLifecycleEvent(PENDING → RUNNING)
    Note over MS: registra startTime = now()

    Note over SM: instância roda por N segundos

    SM->>MS: onLifecycleEvent(RUNNING → STOPPING)
    MS->>MS: billedSeconds = max(rawSeconds, 60)
    MS->>UR: append(UsageRecord INSTANCE_RUNNING)
    MS->>UR: append(UsageRecord VOLUME_ATTACHED) ← um por volume
    MS->>UR: append(UsageRecord PUBLIC_IP_ALLOCATED) ← se tiver IP público
```

A regra de **mínimo de 60 segundos** (`MIN_BILLING_SECONDS`) garante que instâncias de curtíssima duração (ex.: falha imediata após boot) ainda gerem um registro de cobrança mínimo.

#### Mapeamento para os Golden Signals

| Golden Signal | Fonte no Compute | Métrica | Como interpretar |
|---|---|---|---|
| **Latência** | `ComputeAPI` + `Orchestrator` | `recordApiLatency` / tempo entre `WorkflowEvent`s | Latência alta em `SCHEDULED→ALLOCATED` indica contenção de capacidade |
| **Tráfego** | `ComputeAPI` | `recordApiCall` por operação | Pico de `RunInstances` pode indicar auto-scaling em cascata |
| **Erros** | `ComputeAPI` + `HealthMonitor` | `recordApiError` / `recordError(503)` | Erros 503 do `HealthMonitor` = zombies detectados |
| **Saturação** | `HealthMonitor` + `ComputeAPI` | `zombieCount` / `recordInstanceSaturation` | `zombieCount > 0` exige investigação imediata; saturação > 0.9 indica necessidade de mais hosts |

#### Diagrama consolidado de observabilidade

```mermaid
graph TD
    subgraph Sinais["Four Golden Signals"]
        LAT["Latência\nquão lento?"]
        TRA["Tráfego\nquanto?"]
        ERR["Erros\nquantos falham?"]
        SAT["Saturação\nquão cheio?"]
    end

    subgraph Fontes["Fontes no Compute"]
        API["ComputeAPI\nrecordApiLatency\nrecordApiCall\nrecordApiError"]
        ORCH["Orchestrator\nWorkflowEvents\n(tempo entre fases)"]
        HM["HealthMonitor\nzombieCount\navgDetectionTimeMs"]
        MS["MeteringService\nUsageRecords\n(uso por tenant)"]
    end

    API -->|"latência por operação"| LAT
    ORCH -->|"latência de workflow"| LAT
    API -->|"chamadas por operação"| TRA
    API -->|"erros HTTP"| ERR
    HM -->|"503 por zombie"| ERR
    HM -->|"zombieCount"| SAT
    API -->|"running/max ratio"| SAT
    MS -->|"segundos por tenant"| TRA
```

---

### Resumo da Seção 12

O módulo Compute se integra ao VPC através da interface `NetworkProvider`, que aplica o padrão Adapter para traduzir entre `Attachment` (domínio VPC) e `ENI` (domínio Compute). Isso garante que os dois módulos evoluam de forma independente.

A observabilidade é construída em camadas: a `ComputeAPI` instrumenta cada operação com os três sinais de API (tráfego, latência, erros); o `Orchestrator` registra `WorkflowEvent`s como trilha de auditoria; o `HealthMonitor` expõe a contagem de zombies como sinal de saturação; e o `MeteringService` produz `UsageRecord`s para faturamento e análise de uso por tenant.

Juntos, esses quatro pontos de coleta cobrem os **Four Golden Signals** e permitem diagnosticar qualquer problema de provisionamento — desde uma API lenta até um host silencioso com instâncias zombie.

---

> **Esta é a última seção de `compute-internals.md`.** Para aprender como estender o módulo — adicionando novos `ComputeCommand`s, `PlacementStrategy`s, `VMMProvider`s ou `LifecycleObserver`s — consulte o **[Guia de Extensão](./compute-extension-guide.md)**. Para definições precisas de todos os termos usados neste documento, consulte o **[Glossário Técnico](./compute-glossary.md)**.
