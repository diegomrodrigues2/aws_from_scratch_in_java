# Documento de Requisitos — Documentação Didática do Módulo Compute

## Introdução

Este documento define os requisitos para a criação de uma **documentação didática e detalhada** do módulo `com.mycloud.compute`, implementado como parte do projeto `cloud_from_scratch`. O objetivo é produzir material educativo que explique, de forma progressiva e acessível, como o módulo funciona internamente — desde os conceitos fundamentais de computação em nuvem até os padrões de projeto GoF aplicados e o fluxo completo de provisionamento de uma instância.

A documentação deve ser útil tanto para desenvolvedores que vão **contribuir** com o módulo quanto para estudantes que querem **aprender** como serviços de computação em nuvem (EC2-like) são construídos na prática. O material deve conectar teoria (conceitos de virtualização, padrões GoF, DDD) com a implementação concreta em Java.

---

## Glossário

- **Instância**: Unidade de computação virtualizada — análoga a uma EC2 instance da AWS
- **InstanceAggregate**: Aggregate Root (DDD) que encapsula todo o estado de uma instância
- **Lifecycle**: Ciclo de vida de uma instância — sequência de estados desde PENDING até TERMINATED
- **HostAgent**: Agente que roda no host físico e reconcilia o estado desejado com o estado real
- **Reconciliation Loop**: Loop de controle que converge o estado real para o estado desejado
- **DesiredInstanceSpec**: Especificação imutável do que o ControlPlane quer que o HostAgent execute
- **ObservedInstanceState**: Relatório do HostAgent sobre o estado real observado de uma instância
- **Orchestrator**: Componente que coordena o workflow completo de RunInstances
- **WorkflowState**: Estado do workflow de provisionamento (Accepted → Running)
- **PlacementLease**: Reserva transacional de capacidade em um host específico
- **ENI**: Elastic Network Interface — interface de rede virtual com identidade própria
- **AdmissionService**: Portão de entrada que valida, autoriza e garante idempotência de RunInstances
- **ClientToken**: Token de idempotência fornecido pelo cliente para deduplicação de requisições
- **GoF**: Gang of Four — autores do livro clássico de padrões de projeto
- **DDD**: Domain-Driven Design — abordagem de modelagem centrada no domínio de negócio
- **VMM**: Virtual Machine Monitor — camada de abstração sobre o runtime de containers/VMs
- **IMDS**: Instance Metadata Service — serviço que expõe metadados para dentro da instância

---

## Requisitos

### Requisito 1: Visão Geral e Contexto

**User Story:** Como leitor da documentação, eu quero entender o propósito do módulo Compute e como ele se encaixa no sistema maior, para que eu tenha contexto antes de mergulhar nos detalhes técnicos.

#### Critérios de Aceitação

1. A documentação SHALL apresentar o problema que o módulo resolve: orquestração de instâncias de computação virtualizada sobre infraestrutura compartilhada.
2. A documentação SHALL explicar a analogia com AWS EC2 para leitores familiarizados com cloud computing.
3. A documentação SHALL apresentar os dois planos (Control Plane e Data Plane) com uma metáfora intuitiva antes de entrar em detalhes técnicos.
4. A documentação SHALL incluir um diagrama de alto nível mostrando como os componentes principais se relacionam.
5. A documentação SHALL listar os padrões GoF utilizados com uma frase explicando o papel de cada um.
6. A documentação SHALL explicar como o módulo Compute se integra com o módulo VPC via `NetworkProvider` (Adapter Pattern).

---

### Requisito 2: Entidades de Domínio — O Vocabulário do Sistema

**User Story:** Como leitor da documentação, eu quero entender as entidades de domínio (InstanceAggregate, InstanceId, InstanceType, ENI, etc.) antes de ver o código, para que eu possa relacionar os termos técnicos com o que eles representam no mundo real.

#### Critérios de Aceitação

1. A documentação SHALL explicar o `InstanceAggregate` como Aggregate Root (DDD): o que é, por que todas as mutações passam por ele, e como é composto por `ComputeComponent`, `NetworkComponent`, `StorageComponent` e `ContextComponent`.
2. A documentação SHALL mostrar o código Java de cada componente com comentários explicando cada campo.
3. A documentação SHALL explicar o `InstanceId` como value object: imutável, sem identidade externa, gerado com prefixo `i-`.
4. A documentação SHALL explicar o `InstanceType` e como ele define os recursos de uma instância (vCPUs, memória, perfil de hardware).
5. A documentação SHALL explicar a `ENI` (Elastic Network Interface) como a identidade de rede de uma instância: IP privado, IP público opcional, MAC address.
6. A documentação SHALL apresentar um diagrama mostrando a composição do `InstanceAggregate` e suas partes.

---

### Requisito 3: Lifecycle — A Máquina de Estados (State Pattern)

**User Story:** Como desenvolvedor, eu quero entender como o ciclo de vida de uma instância funciona como uma máquina de estados, para que eu compreenda quais transições são válidas e o que acontece em cada estado.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão State (GoF) com uma analogia antes de mostrar o código.
2. A documentação SHALL mostrar todos os estados (`PENDING`, `RUNNING`, `STOPPING`, `STOPPED`, `SHUTTING_DOWN`, `TERMINATED`) com uma frase descrevendo o que cada um significa.
3. A documentação SHALL mostrar o diagrama de transições de estado com todas as transições válidas.
4. A documentação SHALL explicar a interface `InstanceStateHandler` e como cada estado concreto implementa `allowedTransitions()`, `onEnter()` e `onExit()`.
5. A documentação SHALL mostrar o `InstanceStateMachine.transition()` com o fluxo anotado: validação → onExit → setState → onEnter → persistir evento → notificar observers.
6. A documentação SHALL explicar como o padrão Observer é combinado com o State: `LifecycleObserver` sendo notificado a cada transição bem-sucedida.
7. A documentação SHALL mostrar um exemplo completo: instância passando por PENDING → RUNNING → STOPPING → STOPPED → SHUTTING_DOWN → TERMINATED.

---

### Requisito 4: Admission Control — Portão de Entrada (Idempotência e Autorização)

**User Story:** Como desenvolvedor, eu quero entender como o `AdmissionService` valida e admite requisições de RunInstances, para que eu compreenda como idempotência, autorização e validação de parâmetros funcionam antes de qualquer efeito colateral.

#### Critérios de Aceitação

1. A documentação SHALL explicar o problema que o `AdmissionService` resolve: sem ele, requisições duplicadas criariam instâncias duplicadas.
2. A documentação SHALL mostrar o fluxo completo de admissão em 6 passos: lock → idempotency check → authorization → validation → persist LaunchRequest → store idempotency record.
3. A documentação SHALL explicar o `ClientToken` como mecanismo de idempotência: o que é, como é usado, e o que acontece quando o mesmo token chega duas vezes com payloads diferentes (`IdempotentParameterMismatchException`).
4. A documentação SHALL explicar o `IdempotencyStore` e por que o lock de processamento é necessário para evitar race conditions entre threads concorrentes.
5. A documentação SHALL mostrar as validações de parâmetros: `InstanceType` existe, `Image` existe, `Subnet` existe, `minCount >= 1`, `maxCount >= minCount`.
6. A documentação SHALL explicar por que o `LaunchRequest` é persistido como intenção imutável antes de qualquer efeito colateral.

---

### Requisito 5: Placement — Onde a Instância Vai Rodar (Strategy Pattern)

**User Story:** Como desenvolvedor, eu quero entender como o `PlacementService` seleciona um host para uma nova instância, para que eu compreenda o algoritmo de duas fases (filtro + score) e como o `PlacementLease` garante atomicidade.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Strategy (GoF) com uma analogia antes de mostrar o código.
2. A documentação SHALL mostrar a interface `PlacementStrategy` e as duas implementações: `SpreadStrategy` e `BinPackStrategy`.
3. A documentação SHALL descrever a Fase 1 (filtro — hard constraints): capacidade de vCPU/memória, AZ, manutenção, tenancy, hardware profile, PlacementGroup SPREAD.
4. A documentação SHALL descrever a Fase 2 (score — soft constraints): como a estratégia ranqueia os candidatos sobreviventes.
5. A documentação SHALL explicar o `PlacementLease` como reserva transacional: o que é, como é adquirido via `LockManager`, e por que é necessário para evitar double-booking.
6. A documentação SHALL mostrar o que acontece quando nenhum host satisfaz as constraints (`InsufficientCapacityException`).
7. A documentação SHALL mostrar como adicionar uma nova `PlacementStrategy` (ponto de extensão).

---

### Requisito 6: Orchestrator — O Maestro do Provisionamento

**User Story:** Como desenvolvedor, eu quero entender como o `Orchestrator` coordena o workflow completo de RunInstances, para que eu compreenda cada fase do provisionamento e como rollback funciona em caso de falha.

#### Critérios de Aceitação

1. A documentação SHALL mostrar o diagrama de estados do workflow: `ACCEPTED → ADMITTED → RESOLVED → SCHEDULED → ALLOCATED → PROVISIONING → BOOTING → RUNNING`.
2. A documentação SHALL descrever cada fase do workflow com o que acontece e quais componentes são chamados.
3. A documentação SHALL explicar a fase `ALLOCATED`: criação de ENI via `NetworkProvider`, alocação de volumes via `StorageService`, construção do `InstanceAggregate`, persistência no repositório.
4. A documentação SHALL explicar a fase `PROVISIONING → BOOTING → RUNNING`: entrega do `DesiredInstanceSpec` ao `HostAgent`, polling de convergência, transição de estado via `InstanceStateMachine`.
5. A documentação SHALL explicar o mecanismo de rollback: o que é liberado (lease, ENI, volumes) e em que ordem.
6. A documentação SHALL mostrar como o `Orchestrator` registra `WorkflowEvent`s para auditoria de cada transição.
7. A documentação SHALL explicar a lógica de retry para falhas transientes de placement (lease expirado).

---

### Requisito 7: HostAgent e ReconciliationLoop — O Agente no Host (Template Method)

**User Story:** Como desenvolvedor, eu quero entender como o `HostAgent` reconcilia o estado desejado com o estado real de VMs no host, para que eu compreenda o padrão Template Method e como o agente opera de forma autônoma.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Template Method (GoF) com uma analogia antes de mostrar o código.
2. A documentação SHALL mostrar a classe abstrata `ReconciliationLoop` com o método `reconcile()` como template method e os quatro passos: `prepare → execute → monitor → report`.
3. A documentação SHALL explicar o mecanismo de idempotência do loop: `shouldSkip()` compara a versão do spec com a versão já aplicada.
4. A documentação SHALL descrever cada passo implementado pelo `HostAgent`: prepare (no-op no mock), execute (converge via RuntimeAdapter), monitor (VMStatus → InstanceState), report (notifica ControlPlane).
5. A documentação SHALL explicar como o `HostAgent` intercepta pacotes de egresso via `vmmProvider.interceptEgress()` quando uma instância entra em RUNNING.
6. A documentação SHALL explicar o `HeartbeatPublisher`: o que publica, com que frequência, e por que é essencial para detecção de zombies.
7. A documentação SHALL mostrar como o `HostAgent` opera durante partições de rede: VMs continuam rodando, heartbeats param, HealthMonitor detecta zombie.

---

### Requisito 8: API de Compute — Fachada e Command Pattern

**User Story:** Como desenvolvedor, eu quero entender como a `ComputeAPI` expõe as operações de compute e como o padrão Command encapsula cada operação, para que eu saiba como adicionar novas operações sem modificar a fachada.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Command (GoF) com uma analogia antes de mostrar o código.
2. A documentação SHALL mostrar a interface `ComputeCommand<R>` com seus três métodos: `actionName()`, `execute()`, `getContext()`.
3. A documentação SHALL listar todos os Commands implementados: `RunInstancesCommand`, `StopInstancesCommand`, `StartInstancesCommand`, `RebootInstancesCommand`, `TerminateInstancesCommand`, `DescribeInstancesCommand`, `DescribeInstanceStatusCommand`.
4. A documentação SHALL mostrar o fluxo completo de `RunInstancesCommand.execute()`: delega para `AdmissionService.admit()` e retorna IDs imediatamente (provisionamento é assíncrono).
5. A documentação SHALL explicar o `CommandContext`: principal, timestamp, parâmetros — e como é usado para auditoria.
6. A documentação SHALL mostrar como a `ComputeAPI` integra métricas via `ComputeMetrics`: `recordApiCall`, `recordApiLatency`, `recordApiError`.
7. A documentação SHALL mostrar como adicionar um novo Command (ponto de extensão).

---

### Requisito 9: Health Monitoring — Detecção de Zombies e Instâncias Degradadas

**User Story:** Como desenvolvedor, eu quero entender como o `HealthMonitor` e o `ZombieDetector` monitoram a saúde das instâncias, para que eu compreenda como instâncias zumbi são detectadas e como alertas de degradação são emitidos.

#### Critérios de Aceitação

1. A documentação SHALL explicar o que é uma instância "zombie": uma instância que o ControlPlane acredita estar RUNNING mas cujo HostAgent parou de enviar heartbeats.
2. A documentação SHALL mostrar o fluxo de detecção de zombie: `recordHeartbeat` → `detectZombies` → emitir `LifecycleEvent` com razão `ZOMBIE_DETECTED`.
3. A documentação SHALL explicar o threshold de degradação: N checks consecutivos com health != HEALTHY disparam um evento `InstanceHealthDegraded`.
4. A documentação SHALL mostrar o fluxo de reconexão de host: `onHostReconnected` reseta contadores de degradação e reconcilia estado.
5. A documentação SHALL explicar como o `HealthMonitor` usa o padrão Observer para notificar consumidores sobre eventos de saúde.
6. A documentação SHALL listar as métricas expostas: zombie count, average detection time.

---

### Requisito 10: VMM — Abstração sobre o Runtime (Adapter Pattern)

**User Story:** Como desenvolvedor, eu quero entender como a camada VMM abstrai o runtime de containers/VMs, para que eu compreenda como trocar o provider sem alterar o restante do sistema.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Adapter (GoF) com uma analogia antes de mostrar o código.
2. A documentação SHALL mostrar a interface `VMMProvider` e seus métodos principais: `createVM`, `startVM`, `stopVM`, `terminateVM`, `getVMStatus`, `interceptEgress`, `deliverPacket`.
3. A documentação SHALL explicar o `RuntimeAdapter` como camada de tradução entre `DesiredInstanceSpec` e as operações do `VMMProvider`.
4. A documentação SHALL mostrar as duas implementações: `MockVMMProvider` (para testes) e `ContainerVMMProvider` (usando containers como VMs).
5. A documentação SHALL explicar o `VMStatus` e como ele é mapeado para `InstanceState` pelo `RuntimeAdapter`.
6. A documentação SHALL mostrar como adicionar um novo `VMMProvider` (ponto de extensão via `VMMProviderFactory`).

---

### Requisito 11: Serialização JSON e Repositórios

**User Story:** Como desenvolvedor, eu quero entender como a serialização JSON funciona e como os repositórios são organizados, para que eu possa adicionar novos serializadores e repositórios corretamente.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Serializer/Parser adotado: cada entidade tem seu próprio par `*Serializer` / `*Parser`.
2. A documentação SHALL mostrar um exemplo de serialização e parsing de `LaunchRequest`.
3. A documentação SHALL explicar o conceito de "propriedade round-trip" e por que ela é importante para serialização.
4. A documentação SHALL mostrar o padrão de repositório: interface + `InMemory*` com `ConcurrentHashMap`.
5. A documentação SHALL listar todos os repositórios com uma frase sobre o que cada um armazena.
6. A documentação SHALL mostrar como adicionar um novo repositório seguindo o padrão existente.

---

### Requisito 12: Integração com VPC — NetworkProvider (Adapter Pattern)

**User Story:** Como desenvolvedor do módulo de compute, eu quero entender como o `NetworkProvider` desacopla o compute do VPC, para que eu saiba como criar e liberar ENIs sem depender das estruturas internas do módulo VPC.

#### Critérios de Aceitação

1. A documentação SHALL mostrar a interface `NetworkProvider` e seus métodos: `createAttachment`, `attachToWorkload`, `releaseWorkloadAttachments`.
2. A documentação SHALL explicar a tradução entre `Attachment` (VPC) e `ENI` (compute) feita pelo `VpcNetworkProvider`.
3. A documentação SHALL mostrar o ciclo de vida de uma ENI do ponto de vista do compute: create → attach → (instância roda) → release on terminate.
4. A documentação SHALL explicar como o `Orchestrator` usa o `NetworkProvider` na fase `ALLOCATED` e como o rollback libera a ENI.

---

### Requisito 13: Observabilidade — Métricas e Auditoria

**User Story:** Como operador da plataforma, eu quero entender como o módulo Compute expõe observabilidade, para que eu possa monitorar e diagnosticar problemas de provisionamento.

#### Critérios de Aceitação

1. A documentação SHALL listar os pontos de coleta de métricas: `ComputeAPI` (por operação), `Orchestrator` (latência de workflow), `HealthMonitor` (zombies), `MeteringService` (uso de recursos).
2. A documentação SHALL explicar os `WorkflowEvent`s do `Orchestrator` como trilha de auditoria: o que cada evento contém e como consultá-los.
3. A documentação SHALL explicar o `MeteringService`: o que mede, quando emite `UsageRecord`s, e como se integra com o `InstanceStateMachine` via Observer.
4. A documentação SHALL mapear as métricas para os Golden Signals: latência (workflow latency), tráfego (API calls), erros (API errors), saturação (zombie count).

---

### Requisito 14: Guia de Extensão e Contribuição

**User Story:** Como desenvolvedor que quer estender o módulo, eu quero um guia prático de como adicionar novos Commands, novas PlacementStrategies, ou novos VMMProviders, para que eu possa contribuir sem quebrar o design existente.

#### Critérios de Aceitação

1. A documentação SHALL mostrar como adicionar um novo `ComputeCommand` (implementar interface, registrar na `ComputeAPI`).
2. A documentação SHALL mostrar como implementar uma nova `PlacementStrategy` (Strategy pattern).
3. A documentação SHALL mostrar como adicionar um novo `VMMProvider` (Adapter pattern via `VMMProviderFactory`).
4. A documentação SHALL mostrar como adicionar um novo `LifecycleObserver` para reagir a transições de estado.
5. A documentação SHALL listar os pontos de extensão do sistema com uma frase sobre cada um.
