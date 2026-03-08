# Plano de Implementação: Documentação Didática do Módulo Compute

## Visão Geral

Produzir três documentos didáticos que cobrem o módulo `com.mycloud.compute` de forma progressiva: do problema que resolve até como estendê-lo. Os documentos são escritos em Markdown com diagramas Mermaid e exemplos de código Java retirados da implementação real.

## Tarefas

- [x] 1. Criar `docs/compute/compute-internals.md` — Seções 1 e 2: Contexto e Arquitetura Geral
  - [x] 1.1 Escrever Seção 1: "Por que Compute? O Problema da Orquestração Multi-Tenant"
    - Explicar o problema de múltiplos tenants precisando de instâncias isoladas em infraestrutura compartilhada
    - Analogia com um hotel (quartos privados, recepção que coordena check-in/check-out)
    - Introduzir o conceito de instância como unidade de computação virtualizada
    - Mostrar como o módulo implementa um serviço EC2-like e como se integra com o módulo VPC
    - _Requisito: 1.1, 1.2_
  - [x] 1.2 Escrever Seção 2: "Arquitetura Geral — Os Componentes e Seus Papéis"
    - Metáfora da construtora (balcão de atendimento → jurídico → gerente → engenheiro → mestre de obras)
    - Diagrama Mermaid de alto nível com todos os componentes e seus relacionamentos
    - Tabela com os 6 padrões GoF utilizados e o papel de cada um
    - Explicar a integração com o módulo VPC via NetworkProvider (Adapter Pattern)
    - _Requisito: 1.3, 1.4, 1.5, 1.6_

- [x] 2. Criar Seção 3: "Entidades de Domínio — O Vocabulário do Sistema"
  - [x] 2.1 Documentar `InstanceId` e `InstanceType`
    - InstanceId: value object imutável com prefixo `i-`, gerado via UUID
    - InstanceType: define recursos (vCPUs, memória, hardwareProfile) — analogia com tamanhos de camiseta
    - Mostrar os records Java com comentários em cada campo
    - _Requisito: 2.3, 2.4_
  - [x] 2.2 Documentar `ENI` e os componentes do aggregate
    - ENI: "a placa de rede virtual" — IP privado, IP público opcional, MAC como identidade permanente
    - ComputeComponent: "o motor" — vCPUs, memória, hypervisor
    - NetworkComponent: "a conexão" — lista de ENIs, ENI primária
    - StorageComponent: "o disco" — block device mappings, volumes
    - ContextComponent: "o passaporte" — MetadataProfile, userData
    - _Requisito: 2.2, 2.5_
  - [x] 2.3 Documentar `InstanceAggregate` como Aggregate Root (DDD)
    - Explicar o padrão Aggregate Root: por que todas as mutações passam pelo aggregate
    - Mostrar a composição: InstanceAggregate = InstanceId + accountId + region + AZ + state + 4 componentes + tags
    - Diagrama de composição mostrando as partes do InstanceAggregate
    - Explicar o `InstanceAggregateBuilder` e por que o construtor é package-private
    - Mostrar `toSummary()` como projeção read-only
    - _Requisito: 2.1, 2.6_

- [x] 3. Criar Seção 4: "Lifecycle — A Máquina de Estados (State Pattern)"
  - [x] 3.1 Explicar o padrão State com analogia e diagrama
    - Analogia: semáforo inteligente (cada luz tem regras sobre para qual luz pode mudar)
    - Mostrar todos os 6 estados com uma frase descrevendo cada um
    - Diagrama Mermaid de transições de estado com todas as transições válidas
    - _Requisito: 3.1, 3.2, 3.3_
  - [x] 3.2 Documentar `InstanceStateHandler` e os handlers concretos
    - Mostrar a interface `InstanceStateHandler` com `allowedTransitions()`, `onEnter()`, `onExit()`
    - Documentar cada handler: PendingStateHandler, RunningStateHandler, StoppingStateHandler, StoppedStateHandler, ShuttingDownStateHandler, TerminatedStateHandler
    - Mostrar as transições permitidas de cada estado em uma tabela
    - _Requisito: 3.4_
  - [x] 3.3 Documentar `InstanceStateMachine.transition()` com fluxo anotado
    - Passo 1: buscar handler do estado atual
    - Passo 2: verificar se a transição é permitida (lança InvalidInstanceTransitionException se não)
    - Passo 3: chamar onExit no estado atual
    - Passo 4: atualizar o estado no aggregate
    - Passo 5: chamar onEnter no novo estado
    - Passo 6: persistir LifecycleEvent no repositório
    - Passo 7: notificar todos os LifecycleObservers
    - Exemplo completo: instância passando por todos os estados até TERMINATED
    - _Requisito: 3.5, 3.6, 3.7_

- [x] 4. Criar Seção 5: "Admission Control — O Portão de Entrada"
  - [x] 4.1 Explicar o problema de idempotência e o fluxo de admissão
    - Problema: sem idempotência, reenvio de requisição cria instâncias duplicadas
    - Analogia: departamento jurídico que verifica se o contrato já foi assinado antes de processar
    - Mostrar o fluxo de 6 passos com pseudocódigo anotado
    - _Requisito: 4.1, 4.2_
  - [x] 4.2 Documentar `ClientToken`, `IdempotencyStore` e validações
    - Explicar o ClientToken: o que é, como é usado, o que acontece com payloads diferentes
    - Mostrar o `IdempotencyStore.acquireProcessingLock()` e por que o lock é necessário (race condition)
    - Mostrar as 5 validações de parâmetros com as exceções lançadas
    - Explicar por que o LaunchRequest é persistido antes de qualquer efeito colateral
    - _Requisito: 4.3, 4.4, 4.5, 4.6_

- [x] 5. Criar Seção 6: "Placement — Onde a Instância Vai Rodar (Strategy Pattern)"
  - [x] 5.1 Explicar o padrão Strategy com analogia e mostrar a interface
    - Analogia: GPS com diferentes algoritmos de rota (menor distância, menor tempo, evitar pedágios)
    - Mostrar a interface `PlacementStrategy` com `name()` e `score()`
    - Mostrar as duas implementações: SpreadStrategy (distribui entre hosts) e BinPackStrategy (consolida em menos hosts)
    - _Requisito: 5.1, 5.2_
  - [x] 5.2 Documentar as duas fases do placement e o PlacementLease
    - Fase 1 — Filtro: listar os 6 hard constraints com exemplos de quando cada um elimina um host
    - Fase 2 — Score: como a estratégia ranqueia os candidatos sobreviventes
    - PlacementLease: "o contrato de reserva" — adquirido via LockManager, tem TTL, deve ser liberado
    - Mostrar o que acontece quando nenhum host satisfaz as constraints (InsufficientCapacityException)
    - _Requisito: 5.3, 5.4, 5.5, 5.6_

- [x] 6. Criar Seção 7: "Orchestrator — O Maestro do Provisionamento"
  - [x] 6.1 Documentar o diagrama de estados do workflow
    - Diagrama Mermaid com todos os estados: ACCEPTED → ADMITTED → RESOLVED → SCHEDULED → ALLOCATED → PROVISIONING → BOOTING → RUNNING
    - Estados de erro: ROLLBACK_PENDING → FAILED
    - Mostrar os WorkflowEvents como trilha de auditoria
    - _Requisito: 6.1, 6.6_
  - [x] 6.2 Documentar as fases ACCEPTED → RESOLVED
    - ACCEPTED: requisição recebida, evento registrado
    - ADMITTED: AdmissionService.admit() — idempotência, autorização, validação
    - RESOLVED: resolução de InstanceType, Image, AZ padrão da Subnet
    - _Requisito: 6.2_
  - [x] 6.3 Documentar as fases SCHEDULED → ALLOCATED
    - SCHEDULED: PlacementService.schedule() com retry para falhas transientes
    - ALLOCATED: criação de ENI via NetworkProvider, alocação de volumes via StorageService, construção do InstanceAggregate, persistência
    - Mostrar o código de `allocateResources()` com comentários em cada etapa
    - _Requisito: 6.3, 6.7_
  - [x] 6.4 Documentar as fases PROVISIONING → RUNNING e o rollback
    - PROVISIONING: entrega do DesiredInstanceSpec ao HostAgent via `agent.reconcile()`
    - BOOTING: polling de convergência via `agent.getObservedState()` até RUNNING ou timeout
    - RUNNING: transição de estado via InstanceStateMachine
    - Rollback: o que é liberado (lease → ENI → volumes) e em que ordem
    - _Requisito: 6.4, 6.5_

- [x] 7. Criar Seção 8: "HostAgent e ReconciliationLoop — O Agente no Host (Template Method)"
  - [x] 7.1 Explicar o padrão Template Method com analogia
    - Analogia: receita de bolo (a sequência de passos é fixa — misturar, assar, decorar — mas cada passo pode ser customizado)
    - Mostrar a classe abstrata `ReconciliationLoop` com o template method `reconcile()`
    - Explicar o mecanismo de idempotência: `shouldSkip()` compara versões
    - _Requisito: 7.1, 7.2, 7.3_
  - [x] 7.2 Documentar os 4 passos implementados pelo HostAgent
    - prepare: no-op no mock (em produção: pre-pull image, pre-alocar disco)
    - execute: `runtimeAdapter.converge(desired)` — cria/inicia/para/termina a VM
    - monitor: `runtimeAdapter.getVMStatus()` → `toInstanceState()` → registra ObservedInstanceState
    - report: notifica o ControlPlane via `stateReporter.accept(observed)`
    - _Requisito: 7.4_
  - [x] 7.3 Documentar interação com VMMProvider e HeartbeatPublisher
    - Mostrar como o HostAgent registra callback de egresso quando instância entra em RUNNING
    - Explicar o HeartbeatPublisher: frequência, o que publica no ServiceRegistry
    - Mostrar o cenário de partição de rede: VMs continuam rodando, heartbeats param, HealthMonitor detecta zombie
    - _Requisito: 7.5, 7.6, 7.7_

- [x] 8. Criar Seção 9: "API de Compute — Fachada e Command Pattern"
  - [x] 8.1 Explicar o padrão Command com analogia e mostrar a interface
    - Analogia: controle remoto (cada botão encapsula uma ação — você não precisa saber como a TV muda de canal)
    - Mostrar a interface `ComputeCommand<R>` com os três métodos
    - Explicar os benefícios: logging, auditoria, undo, fila de comandos
    - _Requisito: 8.1, 8.2_
  - [x] 8.2 Documentar os Commands e a ComputeAPI
    - Listar todos os 7 Commands com uma frase sobre cada um
    - Mostrar o fluxo de RunInstancesCommand.execute() em detalhe
    - Explicar o CommandContext: principal, timestamp, parâmetros
    - Mostrar como a ComputeAPI integra métricas via ComputeMetrics
    - _Requisito: 8.3, 8.4, 8.5, 8.6_

- [x] 9. Criar Seção 10: "Health Monitoring — Detecção de Zombies"
  - [x] 9.1 Documentar o ZombieDetector e o HealthMonitor
    - Explicar o que é uma instância zombie e por que é um problema
    - Mostrar o fluxo: recordHeartbeat → detectZombies → emitir LifecycleEvent
    - Explicar o threshold de degradação: N checks consecutivos → InstanceHealthDegraded
    - Mostrar o fluxo de reconexão de host: onHostReconnected reseta contadores
    - _Requisito: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6_

- [x] 10. Criar Seção 11: "VMM — Abstração sobre o Runtime (Adapter Pattern)"
  - [x] 10.1 Explicar o padrão Adapter e mostrar a interface VMMProvider
    - Analogia: adaptador de tomada (permite conectar aparelhos com plugues diferentes)
    - Mostrar a interface `VMMProvider` com seus métodos principais
    - Explicar o `RuntimeAdapter` como camada de tradução entre DesiredInstanceSpec e VMMProvider
    - _Requisito: 10.1, 10.2, 10.3_
  - [x] 10.2 Documentar as implementações e o VMStatus
    - MockVMMProvider: para testes — simula VMs em memória
    - ContainerVMMProvider: usa containers como VMs (via CLIExecutor)
    - Mostrar o mapeamento VMStatus → InstanceState
    - Mostrar como adicionar um novo VMMProvider via VMMProviderFactory
    - _Requisito: 10.4, 10.5, 10.6_

- [x] 11. Criar Seção 12: "Integração com VPC e Observabilidade"
  - [x] 11.1 Documentar o NetworkProvider e o ciclo de vida da ENI
    - Mostrar a interface NetworkProvider com seus 3 métodos
    - Explicar a tradução Attachment (VPC) → ENI (compute) feita pelo VpcNetworkProvider
    - Mostrar o ciclo de vida: create → attach → (instância roda) → release on terminate
    - _Requisito: 12.1, 12.2, 12.3, 12.4_
  - [x] 11.2 Documentar métricas e Golden Signals
    - Listar os pontos de coleta de métricas: ComputeAPI, Orchestrator, HealthMonitor, MeteringService
    - Explicar os WorkflowEvents como trilha de auditoria
    - Mapear para Golden Signals: latência, tráfego, erros, saturação
    - _Requisito: 13.1, 13.2, 13.3, 13.4_

- [x] 12. Criar `docs/compute/compute-extension-guide.md` — Guia de Extensão
  - [x] 12.1 Guia: adicionar um novo ComputeCommand
    - Passo 1: implementar `ComputeCommand<R>`
    - Passo 2: implementar `actionName()`, `execute()`, `getContext()`
    - Passo 3: adicionar método na `ComputeAPI` que instancia e executa o command
    - Exemplo: `TagInstancesCommand` que adiciona tags a uma instância
    - _Requisito: 14.1_
  - [x] 12.2 Guia: implementar uma nova PlacementStrategy
    - Mostrar a interface `PlacementStrategy`
    - Exemplo: `LatencyAwareStrategy` que prefere hosts na mesma AZ que o cliente
    - Como injetar no `PlacementService`
    - _Requisito: 14.2_
  - [x] 12.3 Guia: adicionar um novo VMMProvider e LifecycleObserver
    - Mostrar a interface `VMMProvider` e `VMMProviderFactory`
    - Exemplo: `KVMVMMProvider` que usa KVM em vez de containers
    - Mostrar a interface `LifecycleObserver` e um exemplo de observer para auditoria
    - _Requisito: 14.3, 14.4_

- [x] 13. Criar `docs/compute/compute-glossary.md` — Glossário Técnico
  - [x] 13.1 Escrever glossário com todos os termos do domínio
    - Incluir termos de infraestrutura: Instância, HostAgent, VMM, ENI, AMI, AZ, PlacementGroup
    - Incluir termos do sistema: InstanceAggregate, DesiredInstanceSpec, ObservedInstanceState, WorkflowState, PlacementLease, ClientToken
    - Incluir padrões GoF usados: Command, State, Strategy, Template Method, Observer, Adapter, Factory
    - Incluir termos de DDD: Aggregate Root, Value Object, Repository, Domain Event
    - _Requisito: todos_

## Notas

- Toda documentação em Português (pt-BR), alinhado com o idioma do projeto
- Exemplos de código devem ser retirados da implementação real em `src/main/java/com/mycloud/compute/`
- Diagramas Mermaid devem ser testados para garantir que renderizam
- A documentação deve ser autocontida — um leitor sem acesso ao código deve conseguir entender o sistema
- Referências cruzadas entre seções são encorajadas (ex: "como vimos na Seção 4...")
- Cada padrão GoF deve ser explicado com analogia antes de mostrar o código
- Seguir o mesmo nível de detalhe e estilo da documentação VPC em `docs/vpc/`
