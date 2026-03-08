# Glossário Técnico — Módulo Compute

> Escrito em Português (pt-BR). Termos organizados alfabeticamente dentro de cada categoria.
> Referências cruzadas indicadas com → (ver também).

---

## Sumário

- [Termos de Infraestrutura](#termos-de-infraestrutura)
  - [AMI / Image](#ami--image)
  - [AZ (Availability Zone)](#az-availability-zone)
  - [ENI (Elastic Network Interface)](#eni-elastic-network-interface)
  - [HostAgent](#hostagent)
  - [Instância](#instância)
  - [PlacementGroup](#placementgroup)
  - [VMM (Virtual Machine Monitor)](#vmm-virtual-machine-monitor)
- [Termos do Sistema](#termos-do-sistema)
  - [AdmissionResult](#admissionresult)
  - [ClientToken](#clienttoken)
  - [DesiredInstanceSpec](#desiredinstancespec)
  - [InstanceAggregate](#instanceaggregate)
  - [LaunchRequest](#launchrequest)
  - [LifecycleEvent](#lifecycleevent)
  - [ObservedInstanceState](#observedinstancestate)
  - [PlacementLease](#placementlease)
  - [UsageRecord](#usagerecord)
  - [WorkflowEvent](#workflowevent)
  - [WorkflowState](#workflowstate)
- [Padrões GoF Utilizados](#padrões-gof-utilizados)
  - [Adapter](#adapter)
  - [Command](#command)
  - [Factory (Abstract Factory)](#factory-abstract-factory)
  - [Observer](#observer)
  - [State](#state)
  - [Strategy](#strategy)
  - [Template Method](#template-method)
- [Termos de DDD](#termos-de-ddd)
  - [Aggregate Root](#aggregate-root)
  - [Domain Event](#domain-event)
  - [Repository](#repository)
  - [Value Object](#value-object)
- [Outros Termos Técnicos](#outros-termos-técnicos)
  - [Control Plane](#control-plane)
  - [Data Plane](#data-plane)
  - [Golden Signals](#golden-signals)
  - [Heartbeat](#heartbeat)
  - [HostCandidate](#hostcandidate)
  - [Idempotência](#idempotência)
  - [IMDS (Instance Metadata Service)](#imds-instance-metadata-service)
  - [IMDSv2](#imdsv2)
  - [PlacementConstraints](#placementconstraints)
  - [Reconciliation Loop](#reconciliation-loop)
  - [RuntimeAdapter](#runtimeadapter)
  - [SSRF](#ssrf)
  - [VMStatus](#vmstatus)
  - [VMMProvider](#vmmprovider)
  - [Zombie (instância)](#zombie-instância)

---

## Termos de Infraestrutura

### AMI / Image

**Definição:** AMI (Amazon Machine Image) é o modelo de sistema operacional e software pré-instalado usado para inicializar uma instância. No sistema, é referenciada pelo campo `imageId` no `LaunchRequest` e pelo campo `imageRef` no `DesiredInstanceSpec`. Define qual sistema operacional e quais pacotes estarão disponíveis na instância ao iniciar.

**Onde aparece:** `LaunchRequest.imageId`, `DesiredInstanceSpec.imageRef`, validado pelo `AdmissionService` antes de admitir um pedido.

**Ver também:** → [Instância](#instância), → [LaunchRequest](#launchrequest), → [DesiredInstanceSpec](#desiredinstancespec)

---

### AZ (Availability Zone)

**Definição:** Zona de disponibilidade — um domínio de falha isolado dentro de uma região. Instâncias, ENIs e volumes são sempre provisionados em uma AZ específica. A AZ é usada como hard constraint no placement: uma instância não pode ter uma ENI em AZ diferente da sua.

**Onde aparece:** `InstanceAggregate.availabilityZone`, `ENI.availabilityZone`, `PlacementConstraints.requiredAZ`, `HostCandidate.availabilityZone`, `Volume.availabilityZone`.

**Ver também:** → [PlacementGroup](#placementgroup), → [PlacementConstraints](#placementconstraints), → [ENI (Elastic Network Interface)](#eni-elastic-network-interface)

---

### ENI (Elastic Network Interface)

**Definição:** Interface de rede virtual com identidade própria. Possui um `macAddress` permanente (nunca muda enquanto a ENI existir), um `privateIpAddress` fixo alocado pelo módulo VPC, e um `publicIpAddress` opcional. A ENI tem ciclo de vida independente da instância: é criada antes dela (fase `ALLOCATED`) e pode ser liberada separadamente no rollback.

**Onde aparece:** `com.mycloud.compute.network.ENI` (record Java), `NetworkComponent.enis`, `VpcNetworkProvider.toENI()`, `NetworkProvider.createAttachment()`.

**Ver também:** → [NetworkProvider](#outros-termos-técnicos), → [InstanceAggregate](#instanceaggregate), → [Reconciliation Loop](#reconciliation-loop)

---

### HostAgent

**Definição:** Agente que roda no host físico e é responsável por reconciliar o estado desejado (recebido do Control Plane via `DesiredInstanceSpec`) com o estado real das VMs. Estende `ReconciliationLoop` (padrão Template Method) e publica heartbeats periódicos para o `ServiceRegistry`. Opera de forma autônoma: mesmo durante partições de rede, as VMs continuam rodando.

**Onde aparece:** `com.mycloud.compute.agent.HostAgent`, `ComputeServiceContext.hostAgents`, `ComputeServiceFactory`.

**Ver também:** → [DesiredInstanceSpec](#desiredinstancespec), → [ObservedInstanceState](#observedinstancestate), → [Reconciliation Loop](#reconciliation-loop), → [Heartbeat](#heartbeat), → [Zombie (instância)](#zombie-instância)

---

### Instância

**Definição:** Unidade fundamental de computação virtualizada no sistema — análoga a uma EC2 instance da AWS. É um ambiente de execução isolado com recursos dedicados de CPU, memória, armazenamento e rede. Do ponto de vista do tenant, é uma máquina virtual com tipo, imagem, interface de rede e ciclo de vida bem definido (`PENDING → RUNNING → STOPPED → TERMINATED`).

**Onde aparece:** Representada pelo `InstanceAggregate` no domínio; identificada pelo `InstanceId` (prefixo `i-`).

**Ver também:** → [InstanceAggregate](#instanceaggregate), → [WorkflowState](#workflowstate), → [LifecycleEvent](#lifecycleevent)

---

### PlacementGroup

**Definição:** Agrupamento lógico de instâncias que define uma política de co-localização. No modo `SPREAD`, garante que instâncias do mesmo grupo sejam distribuídas em hosts físicos diferentes, aumentando a resiliência a falhas de hardware. Usado como hard constraint na Fase 1 do `PlacementService`.

**Onde aparece:** `LaunchRequest.placementGroupId`, `PlacementConstraints.placementGroupId`, filtro de hard constraint no `PlacementService`.

**Ver também:** → [PlacementConstraints](#placementconstraints), → [PlacementLease](#placementlease), → [AZ (Availability Zone)](#az-availability-zone)

---

### VMM (Virtual Machine Monitor)

**Definição:** Camada de abstração sobre o runtime de virtualização (containers, KVM, etc.). No sistema, é representado pela interface `VMMProvider`, que define operações como `createVM`, `startVM`, `stopVM`, `terminateVM`, `getVMStatus`, `interceptEgress` e `deliverPacket`. Permite trocar o runtime sem alterar o restante do sistema.

**Onde aparece:** `com.mycloud.compute.vmm.VMMProvider` (interface), `MockVMMProvider`, `ContainerVMMProvider`, `VMMProviderFactory`.

**Ver também:** → [VMMProvider](#vmmprovider), → [RuntimeAdapter](#runtimeadapter), → [VMStatus](#vmstatus)

---

## Termos do Sistema

### AdmissionResult

**Definição:** Record imutável retornado pelo `AdmissionService.admit()` em caso de sucesso. Contém o `LaunchRequest` persistido, a lista de `instanceIds` pré-alocados e o flag `fromCache` (indica se o resultado veio do `IdempotencyStore`, ou seja, se foi uma requisição duplicada com o mesmo `ClientToken`).

**Onde aparece:** `com.mycloud.compute.admission.AdmissionResult`, retornado por `AdmissionService.admit()`, consumido pelo `Orchestrator`.

**Ver também:** → [LaunchRequest](#launchrequest), → [ClientToken](#clienttoken), → [Idempotência](#idempotência)

---

### ClientToken

**Definição:** Token de idempotência fornecido pelo cliente no `LaunchRequest`. Garante que requisições duplicadas (reenvios por timeout, por exemplo) não criem instâncias duplicadas. Se o mesmo `ClientToken` chegar duas vezes com payloads idênticos, o sistema retorna o resultado cacheado. Se chegar com payloads diferentes, lança `IdempotentParameterMismatchException`.

**Onde aparece:** `LaunchRequest.clientToken`, `IdempotencyStore`, `AdmissionService`.

**Ver também:** → [Idempotência](#idempotência), → [LaunchRequest](#launchrequest), → [AdmissionResult](#admissionresult)

---

### DesiredInstanceSpec

**Definição:** Contrato declarativo, versionado e idempotente enviado pelo Control Plane ao `HostAgent`. Especifica o estado que o agente deve convergir: `instanceId`, `version`, `vCPUs`, `memoryMB`, `imageRef`, volumes, ENIs, `MetadataProfile`, `desiredState` e `bootParams`. O `HostAgent` compara a versão recebida com a versão já aplicada para decidir se deve re-executar a reconciliação.

**Onde aparece:** `com.mycloud.compute.agent.DesiredInstanceSpec` (record Java), enviado pelo `Orchestrator` ao `HostAgent.reconcile()`.

**Ver também:** → [ObservedInstanceState](#observedinstancestate), → [HostAgent](#hostagent), → [Reconciliation Loop](#reconciliation-loop)

---

### InstanceAggregate

**Definição:** Aggregate Root (DDD) que encapsula todo o estado de uma instância. É o único ponto de entrada para leitura e mutação: toda alteração passa por ele, garantindo consistência entre suas partes (`ComputeComponent`, `NetworkComponent`, `StorageComponent`, `ContextComponent`). Construído exclusivamente via `InstanceAggregateBuilder`; o construtor é package-private para impedir criação direta.

**Onde aparece:** `com.mycloud.compute.instance.InstanceAggregate`, `InstanceRepository`, `Orchestrator`, `InstanceStateMachine`.

**Ver também:** → [Aggregate Root](#aggregate-root), → [InstanceId (Value Object)](#value-object), → [WorkflowState](#workflowstate)

---

### LaunchRequest

**Definição:** Record imutável que representa a intenção de criar uma ou mais instâncias. Persistido pelo `AdmissionService` antes de qualquer efeito colateral, garantindo que a intenção seja durável mesmo que o sistema falhe durante o provisionamento. Contém todos os parâmetros do pedido: `accountId`, `instanceTypeId`, `imageId`, `subnetId`, `minCount`, `maxCount`, `clientToken`, `blockDeviceMappings`, `tags`, entre outros.

**Onde aparece:** `com.mycloud.compute.admission.LaunchRequest` (record Java), `AdmissionService`, `LaunchRequestRepository`, `LaunchRequestSerializer`/`LaunchRequestParser`.

**Ver também:** → [ClientToken](#clienttoken), → [AdmissionResult](#admissionresult), → [Idempotência](#idempotência)

---

### LifecycleEvent

**Definição:** Registro imutável de uma transição de estado no ciclo de vida de uma instância. Contém `eventId`, `instanceId`, `previousState`, `newState`, `timestamp` e `reason`. Persistido pelo `InstanceStateMachine` a cada transição bem-sucedida e usado para notificar os `LifecycleObserver`s registrados.

**Onde aparece:** `com.mycloud.compute.lifecycle.LifecycleEvent` (record Java), `LifecycleEventRepository`, `InstanceStateMachine.transition()`, `MeteringService`, `HealthMonitor`.

**Ver também:** → [Domain Event](#domain-event), → [Observer (padrão)](#observer), → [WorkflowEvent](#workflowevent)

---

### ObservedInstanceState

**Definição:** Relatório do `HostAgent` ao Control Plane sobre o estado real observado de uma instância. Contém `instanceId`, `currentPhase` (o `InstanceState` atual), `health`, `appliedVersion` (versão do spec já aplicada), `effectiveAllocations`, `error` (nullable) e `errorIsTransient`. O `Orchestrator` usa esse relatório para decidir se a instância convergiu para o estado desejado ou se houve falha.

**Onde aparece:** `com.mycloud.compute.agent.ObservedInstanceState` (record Java), retornado por `HostAgent.getObservedState()`, consumido pelo `Orchestrator` durante o polling de convergência.

**Ver também:** → [DesiredInstanceSpec](#desiredinstancespec), → [HostAgent](#hostagent), → [WorkflowState](#workflowstate)

---

### PlacementLease

**Definição:** Reserva transacional de capacidade em um host específico, com prazo de expiração (`expiresAt`). Adquirida pelo `PlacementService` via `LockManager` antes de confirmar o placement. Deve ser confirmada antes de expirar, caso contrário a capacidade reservada é liberada automaticamente. Evita o problema de double-booking: dois workflows concorrentes não podem reservar o mesmo host simultaneamente.

**Onde aparece:** `com.mycloud.compute.placement.PlacementLease` (record Java), `PlacementService.schedule()`, `Orchestrator` (libera no rollback).

**Ver também:** → [Idempotência](#idempotência), → [HostCandidate](#hostcandidate), → [PlacementConstraints](#placementconstraints)

---

### UsageRecord

**Definição:** Registro imutável de consumo de recursos para fins de faturamento e auditoria. Armazenado de forma append-only (nunca mutado após criação). Contém `recordId`, `instanceId`, `resourceType` (`UsageType`), `accountId`, `startTimestamp`, `endTimestamp`, `quantity`, `unit` e `metadata`. Emitido pelo `MeteringService` a cada transição de estado relevante (ex: instância entra em `RUNNING`, sai de `RUNNING`).

**Onde aparece:** `com.mycloud.compute.metering.UsageRecord` (record Java), `MeteringService`, `UsageRecordRepository`.

**Ver também:** → [LifecycleEvent](#lifecycleevent), → [Observer (padrão)](#observer), → [Golden Signals](#golden-signals)

---

### WorkflowEvent

**Definição:** Registro imutável de uma transição de estado no workflow de provisionamento do `Orchestrator`. Contém `eventId`, `instanceId`, `previousState` (`WorkflowState`), `newState` (`WorkflowState`), `timestamp` e `reason`. Forma a trilha de auditoria completa do processo de `RunInstances`, do `ACCEPTED` ao `RUNNING` (ou `FAILED`).

**Onde aparece:** `com.mycloud.compute.orchestration.WorkflowEvent` (record Java), `WorkflowEventRepository`, `Orchestrator`.

**Ver também:** → [WorkflowState](#workflowstate), → [Domain Event](#domain-event), → [LifecycleEvent](#lifecycleevent)

---

### WorkflowState

**Definição:** Enum que representa os estados internos do pipeline de orquestração do `RunInstances`. Os estados em ordem são: `ACCEPTED → ADMITTED → RESOLVED → SCHEDULED → ALLOCATED → PROVISIONING → BOOTING → RUNNING`. Em caso de falha: `ROLLBACK_PENDING → FAILED`. Cada transição é registrada como um `WorkflowEvent`.

**Onde aparece:** `com.mycloud.compute.orchestration.WorkflowState` (enum Java), `WorkflowEvent.previousState`/`newState`, `Orchestrator`.

**Ver também:** → [WorkflowEvent](#workflowevent), → [Orchestrator (componente)](#control-plane), → [InstanceAggregate](#instanceaggregate)

---

## Padrões GoF Utilizados

### Adapter

**Definição:** Padrão estrutural que converte a interface de uma classe em outra interface esperada pelo cliente. No sistema, o `VpcNetworkProvider` atua como Adapter: traduz o `Attachment` (entidade rica do módulo VPC) para o `ENI` (contrato simples do módulo Compute). O módulo Compute nunca importa classes internas do VPC — ele só conhece a interface `NetworkProvider`.

**Onde aparece:** `NetworkProvider` (interface alvo), `VpcNetworkProvider` (Adapter), `VpcNetworkProvider.toENI()` (método de tradução). Também aplicado na camada VMM: `RuntimeAdapter` traduz `DesiredInstanceSpec` para operações do `VMMProvider`.

**Ver também:** → [ENI (Elastic Network Interface)](#eni-elastic-network-interface), → [RuntimeAdapter](#runtimeadapter), → [VMMProvider](#vmmprovider)

---

### Command

**Definição:** Padrão comportamental que encapsula uma requisição como um objeto, permitindo parametrização, logging, auditoria e extensão sem modificar a fachada. Na `ComputeAPI`, cada operação (RunInstances, StopInstances, etc.) é encapsulada em um objeto `ComputeCommand<R>` com três métodos: `actionName()`, `execute()` e `getContext()`. Adicionar uma nova operação não exige modificar a `ComputeAPI`.

**Onde aparece:** `ComputeCommand<R>` (interface), `RunInstancesCommand`, `StopInstancesCommand`, `StartInstancesCommand`, `RebootInstancesCommand`, `TerminateInstancesCommand`, `DescribeInstancesCommand`, `DescribeInstanceStatusCommand`, `ComputeAPI`.

**Ver também:** → [Control Plane](#control-plane), → [CommandContext (via getContext())](#command)

---

### Factory (Abstract Factory)

**Definição:** Padrão criacional que define uma interface para criar famílias de objetos relacionados sem especificar suas classes concretas. No sistema, `VMMProviderFactory` cria a família completa de objetos de virtualização: `VMMProvider`, `VirtualDisk` e `VirtualNetworkDevice`. Trocar a factory (ex: de `ContainerVMMProviderFactory` para `KVMVMMProviderFactory`) substitui toda a família de uma vez.

**Onde aparece:** `VMMProviderFactory` (interface Abstract Factory), `ContainerVMMProviderFactory`, `ComputeServiceFactory` (monta o sistema completo via composição explícita).

**Ver também:** → [VMMProvider](#vmmprovider), → [Adapter](#adapter)

---

### Observer

**Definição:** Padrão comportamental que define uma dependência um-para-muitos entre objetos: quando um objeto muda de estado, todos os seus dependentes são notificados automaticamente. No sistema, o `InstanceStateMachine` notifica todos os `LifecycleObserver`s registrados a cada transição bem-sucedida. Implementações incluem `MeteringService` (mede uso de recursos) e `HealthMonitor` (rastreia instâncias ativas).

**Onde aparece:** `LifecycleObserver` (interface), `InstanceStateMachine.addObserver()`, `MeteringService`, `HealthMonitor`, `ComputeServiceFactory` (registra os observers).

**Ver também:** → [LifecycleEvent](#lifecycleevent), → [State](#state), → [UsageRecord](#usagerecord)

---

### State

**Definição:** Padrão comportamental que permite a um objeto alterar seu comportamento quando seu estado interno muda. No sistema, a `InstanceStateMachine` usa o padrão State para garantir que apenas transições válidas ocorram no ciclo de vida de uma instância. Cada estado (`PENDING`, `RUNNING`, etc.) é representado por um `InstanceStateHandler` que define as transições permitidas e os callbacks `onEnter`/`onExit`.

**Onde aparece:** `InstanceStateMachine`, `InstanceStateHandler` (interface), `PendingStateHandler`, `RunningStateHandler`, `StoppingStateHandler`, `StoppedStateHandler`, `ShuttingDownStateHandler`, `TerminatedStateHandler`.

**Ver também:** → [Observer](#observer), → [LifecycleEvent](#lifecycleevent), → [WorkflowState](#workflowstate)

---

### Strategy

**Definição:** Padrão comportamental que define uma família de algoritmos, encapsula cada um deles e os torna intercambiáveis. No sistema, o `PlacementService` usa o padrão Strategy para separar o algoritmo de ranqueamento de hosts da lógica de filtragem. A interface `PlacementStrategy` define o método `score()`, com implementações `SpreadStrategy` (distribui entre hosts) e `BinPackStrategy` (consolida em menos hosts).

**Onde aparece:** `PlacementStrategy` (interface), `SpreadStrategy`, `BinPackStrategy`, `PlacementService` (recebe a estratégia via construtor).

**Ver também:** → [PlacementConstraints](#placementconstraints), → [HostCandidate](#hostcandidate), → [PlacementLease](#placementlease)

---

### Template Method

**Definição:** Padrão comportamental que define o esqueleto de um algoritmo em uma classe base, deixando que subclasses implementem passos específicos sem alterar a estrutura geral. No sistema, `ReconciliationLoop` define a sequência fixa `prepare → execute → monitor → report`, e o `HostAgent` implementa cada passo com a lógica específica do host físico.

**Onde aparece:** `ReconciliationLoop` (classe abstrata com o template method `reconcile()`), `HostAgent` (implementa os quatro passos).

**Ver também:** → [HostAgent](#hostagent), → [Reconciliation Loop](#reconciliation-loop), → [DesiredInstanceSpec](#desiredinstancespec)

---

## Termos de DDD

### Aggregate Root

**Definição:** No Domain-Driven Design, o Aggregate Root é o único ponto de entrada para um cluster de objetos de domínio (o Aggregate). Toda leitura e mutação passam por ele, garantindo que as invariantes do cluster sejam sempre respeitadas. No sistema, o `InstanceAggregate` é o Aggregate Root que encapsula o estado completo de uma instância — nenhum componente externo manipula `ComputeComponent`, `NetworkComponent`, `StorageComponent` ou `ContextComponent` diretamente.

**Onde aparece:** `InstanceAggregate` (Aggregate Root do domínio de instâncias), `InstanceAggregateBuilder` (único mecanismo de construção).

**Ver também:** → [InstanceAggregate](#instanceaggregate), → [Value Object](#value-object), → [Repository](#repository)

---

### Domain Event

**Definição:** Registro imutável de algo significativo que aconteceu no domínio. No sistema, dois tipos de Domain Events são usados: `LifecycleEvent` (transição de estado da instância, emitido pela `InstanceStateMachine`) e `WorkflowEvent` (transição de estado do workflow de provisionamento, emitido pelo `Orchestrator`). Ambos são append-only e formam trilhas de auditoria.

**Onde aparece:** `LifecycleEvent` (`com.mycloud.compute.lifecycle`), `WorkflowEvent` (`com.mycloud.compute.orchestration`), `UsageRecord` (evento de consumo de recursos no `MeteringService`).

**Ver também:** → [LifecycleEvent](#lifecycleevent), → [WorkflowEvent](#workflowevent), → [Observer](#observer)

---

### Repository

**Definição:** Padrão de DDD que abstrai o mecanismo de persistência de um Aggregate. Define uma interface orientada ao domínio (ex: `findById`, `save`, `findAll`) sem expor detalhes de armazenamento. No sistema, cada entidade principal tem sua própria interface de repositório com uma implementação `InMemory*` baseada em `ConcurrentHashMap`.

**Onde aparece:** `InstanceRepository`, `HostRepository`, `LifecycleEventRepository`, `LaunchRequestRepository`, `WorkflowEventRepository`, `UsageRecordRepository` — todos com implementações `InMemory*` em `com.mycloud.compute.repository`.

**Ver também:** → [Aggregate Root](#aggregate-root), → [InstanceAggregate](#instanceaggregate)

---

### Value Object

**Definição:** No DDD, um Value Object é definido pelos seus atributos, não por uma identidade separada. É imutável: uma vez criado, não pode ser alterado. Dois Value Objects com os mesmos atributos são considerados iguais. No sistema, `InstanceId` é o exemplo principal: imutável, com prefixo `i-`, gerado via UUID, com `equals`/`hashCode` baseados no valor. `InstanceType` (record Java) também é um Value Object.

**Onde aparece:** `InstanceId` (`com.mycloud.compute.instance.InstanceId`), `InstanceType` (record), `ENI` (record), `PlacementConstraints` (record), `HostCandidate` (record).

**Ver também:** → [Aggregate Root](#aggregate-root), → [InstanceAggregate](#instanceaggregate)

---

## Outros Termos Técnicos

### Control Plane

**Definição:** Camada responsável pela lógica de orquestração, decisão e controle do sistema. Recebe pedidos dos clientes, valida, decide onde provisionar e coordena o ciclo de vida das instâncias. No sistema, o Control Plane é composto por `ComputeAPI`, `AdmissionService`, `Orchestrator`, `PlacementService` e `InstanceStateMachine`.

**Onde aparece:** Diagrama de arquitetura em `compute-internals.md` (Seção 2), `ComputeServiceContext`.

**Ver também:** → [Data Plane](#data-plane), → [WorkflowState](#workflowstate), → [DesiredInstanceSpec](#desiredinstancespec)

---

### Data Plane

**Definição:** Camada responsável pela execução efetiva das operações no host físico. Opera de forma autônoma, recebendo especificações do Control Plane e reportando o estado observado de volta. No sistema, o Data Plane é composto pelo `HostAgent` e pelo `ReconciliationLoop`. As VMs continuam rodando mesmo durante partições de rede entre o Data Plane e o Control Plane.

**Onde aparece:** Diagrama de arquitetura em `compute-internals.md` (Seção 2), `HostAgent`, `ReconciliationLoop`.

**Ver também:** → [Control Plane](#control-plane), → [HostAgent](#hostagent), → [Zombie (instância)](#zombie-instância)

---

### Golden Signals

**Definição:** As quatro métricas fundamentais de observabilidade de sistemas distribuídos, definidas pelo Google SRE: latência, tráfego, erros e saturação. No módulo Compute: latência = tempo de workflow de provisionamento (`Orchestrator`); tráfego = número de chamadas de API (`ComputeAPI`); erros = falhas de API (`recordApiError`); saturação = contagem de instâncias zombie (`HealthMonitor`).

**Onde aparece:** `ComputeMetrics` (latência e tráfego de API), `HealthMonitor` (saturação via zombie count), `MeteringService` (uso de recursos).

**Ver também:** → [Heartbeat](#heartbeat), → [Zombie (instância)](#zombie-instância), → [UsageRecord](#usagerecord)

---

### Heartbeat

**Definição:** Sinal periódico publicado pelo `HostAgent` no `ServiceRegistry` para indicar que o host está vivo e operacional. O `HealthMonitor` monitora esses sinais: se um host para de publicar heartbeats por mais tempo que o threshold configurado, suas instâncias são marcadas como potenciais zombies. A frequência de publicação é configurável via `HeartbeatPublisher`.

**Onde aparece:** `HeartbeatPublisher` (`com.mycloud.compute.agent`), `HealthMonitor`, `ServiceRegistry`.

**Ver também:** → [Zombie (instância)](#zombie-instância), → [HostAgent](#hostagent), → [Golden Signals](#golden-signals)

---

### HostCandidate

**Definição:** Record imutável que representa um host físico candidato ao placement de uma instância. Contém `hostId`, `availabilityZone`, `availableVCPUs`, `availableMemoryMB`, `totalVCPUs`, `totalMemoryMB` e `metadata` (mapa de metadados arbitrários, como `latencyZone` ou `rack`). Usado pelo `PlacementService` nas fases de filtro e score.

**Onde aparece:** `com.mycloud.compute.placement.HostCandidate` (record Java), `PlacementService`, `PlacementStrategy.score()`.

**Ver também:** → [PlacementConstraints](#placementconstraints), → [PlacementLease](#placementlease), → [Strategy](#strategy)

---

### Idempotência

**Definição:** Propriedade de uma operação que pode ser executada múltiplas vezes com o mesmo resultado, sem efeitos colaterais adicionais. No sistema, o `AdmissionService` garante idempotência via `ClientToken` e `IdempotencyStore`: se o mesmo pedido chegar duas vezes, o segundo retorna o resultado cacheado sem criar instâncias duplicadas. O `ReconciliationLoop` também é idempotente: compara a versão do spec com a versão já aplicada antes de re-executar.

**Onde aparece:** `AdmissionService`, `IdempotencyStore`, `ClientToken`, `ReconciliationLoop.shouldSkip()`, `DesiredInstanceSpec.version`.

**Ver também:** → [ClientToken](#clienttoken), → [LaunchRequest](#launchrequest), → [Reconciliation Loop](#reconciliation-loop)

---

### IMDS (Instance Metadata Service)

**Definição:** Serviço acessível de dentro de uma instância em execução via `http://169.254.169.254/latest/meta-data/`. Expõe informações de identidade da instância: `instanceId`, `instanceType`, AZ, região, IPs, MAC, security groups e IAM role. Os dados são servidos a partir do `MetadataProfile` armazenado no `ContextComponent` da instância.

**Onde aparece:** `ContextComponent.metadataProfile`, `MetadataProfile` (record), `MetadataService`.

**Ver também:** → [IMDSv2](#imdsv2), → [SSRF](#ssrf), → [ContextComponent (via InstanceAggregate)](#instanceaggregate)

---

### IMDSv2

**Definição:** Versão 2 do Instance Metadata Service, que exige um token de sessão obtido via requisição `PUT` antes de acessar os metadados. Protege contra ataques de SSRF: um atacante que consegue fazer o servidor fazer requisições HTTP arbitrárias não consegue acessar os metadados sem primeiro obter o token. Controlado pelo campo `imdsV2Required` no `ContextComponent`.

**Onde aparece:** `ContextComponent.imdsV2Required`, `MetadataService`.

**Ver também:** → [IMDS (Instance Metadata Service)](#imds-instance-metadata-service), → [SSRF](#ssrf)

---

### PlacementConstraints

**Definição:** Record imutável que agrega todas as restrições usadas pelo `PlacementService` para filtrar e ranquear hosts candidatos. Contém: `requiredAZ` (AZ obrigatória), `placementGroupId` (grupo de placement), `requiredVCPUs`, `requiredMemoryMB`, `hardwareProfile` e `tenancy`. Campos nullable representam restrições opcionais (soft constraints).

**Onde aparece:** `com.mycloud.compute.placement.PlacementConstraints` (record Java), `PlacementService.schedule()`, `PlacementStrategy.score()`.

**Ver também:** → [HostCandidate](#hostcandidate), → [PlacementLease](#placementlease), → [Strategy](#strategy)

---

### Reconciliation Loop

**Definição:** Loop de controle que converge continuamente o estado real de uma instância para o estado desejado. Implementado como padrão Template Method na classe abstrata `ReconciliationLoop`, com quatro passos fixos: `prepare → execute → monitor → report`. O `HostAgent` implementa cada passo. O loop é idempotente: verifica a versão do spec antes de re-executar para evitar trabalho desnecessário.

**Onde aparece:** `ReconciliationLoop` (classe abstrata), `HostAgent` (implementação concreta), `DesiredInstanceSpec.version`, `ReconciliationLoop.shouldSkip()`.

**Ver também:** → [HostAgent](#hostagent), → [DesiredInstanceSpec](#desiredinstancespec), → [Template Method](#template-method)

---

### RuntimeAdapter

**Definição:** Camada de tradução entre o modelo de domínio do Control Plane (`DesiredInstanceSpec`, `InstanceState`) e as operações de baixo nível do `VMMProvider` (`createVM`, `startVM`, `VMStatus`). Implementa o padrão Adapter: o `HostAgent` fala com o `RuntimeAdapter` usando conceitos de domínio, e o `RuntimeAdapter` traduz para as chamadas específicas do provider de virtualização.

**Onde aparece:** `com.mycloud.compute.agent.RuntimeAdapter`, usado pelo `HostAgent` nos passos `execute` e `monitor` do `ReconciliationLoop`.

**Ver também:** → [Adapter](#adapter), → [VMMProvider](#vmmprovider), → [VMStatus](#vmstatus)

---

### SSRF

**Definição:** Server-Side Request Forgery — ataque em que um agente malicioso induz o servidor a fazer requisições HTTP para endereços internos. No contexto do IMDS, um atacante que explora uma vulnerabilidade SSRF em uma aplicação rodando na instância poderia acessar `http://169.254.169.254` e roubar credenciais IAM. O IMDSv2 mitiga esse risco ao exigir um token de sessão obtido via `PUT` (que a maioria dos ataques SSRF não consegue executar).

**Onde aparece:** Documentado em `ContextComponent.imdsV2Required`, `compute-internals.md` (Seção 3, ContextComponent).

**Ver também:** → [IMDSv2](#imdsv2), → [IMDS (Instance Metadata Service)](#imds-instance-metadata-service)

---

### VMStatus

**Definição:** Enum que representa o status de uma VM conforme reportado pelo `VMMProvider`. Valores: `CREATING`, `RUNNING`, `STOPPING`, `STOPPED`, `REBOOTING`, `TERMINATING`, `TERMINATED`, `ERROR`. O `RuntimeAdapter` mapeia esses valores para `InstanceState` (o estado de domínio), isolando o modelo de domínio dos detalhes do runtime de virtualização.

**Onde aparece:** `com.mycloud.compute.vmm.VMStatus` (enum Java), `VMMProvider.getVMStatus()`, `RuntimeAdapter.toInstanceState()`.

**Ver também:** → [VMMProvider](#vmmprovider), → [RuntimeAdapter](#runtimeadapter), → [State](#state)

---

### VMMProvider

**Definição:** Interface que abstrai o runtime de virtualização (containers, KVM, etc.). Define operações como `createVM`, `startVM`, `stopVM`, `rebootVM`, `terminateVM`, `getVMStatus`, `attachDisk`, `attachNetworkDevice`, `interceptEgress` e `deliverPacket`. Permite trocar o runtime sem alterar o restante do sistema. Implementações: `MockVMMProvider` (testes), `ContainerVMMProvider` (containers via `finch`).

**Onde aparece:** `com.mycloud.compute.vmm.VMMProvider` (interface), `MockVMMProvider`, `ContainerVMMProvider`, `VMMProviderFactory`, `HostAgent`.

**Ver também:** → [VMM (Virtual Machine Monitor)](#vmm-virtual-machine-monitor), → [RuntimeAdapter](#runtimeadapter), → [Factory (Abstract Factory)](#factory-abstract-factory)

---

### Zombie (instância)

**Definição:** Instância que o Control Plane acredita estar em estado `RUNNING`, mas cujo `HostAgent` parou de enviar heartbeats. Pode ocorrer por falha do host físico, partição de rede ou crash do agente. O `HealthMonitor` detecta zombies comparando o timestamp do último heartbeat com o threshold configurado e emite um `LifecycleEvent` com razão `ZOMBIE_DETECTED`. A VM pode continuar rodando no host mesmo após ser marcada como zombie.

**Onde aparece:** `HealthMonitor`, `ZombieDetector`, `HeartbeatPublisher`, `LifecycleEvent.reason = "ZOMBIE_DETECTED"`.

**Ver também:** → [Heartbeat](#heartbeat), → [HostAgent](#hostagent), → [Golden Signals](#golden-signals), → [Data Plane](#data-plane)

---

*Glossário gerado como parte da documentação didática do módulo `com.mycloud.compute`. Para contexto completo, consulte [compute-internals.md](./compute-internals.md) e [compute-extension-guide.md](./compute-extension-guide.md).*
