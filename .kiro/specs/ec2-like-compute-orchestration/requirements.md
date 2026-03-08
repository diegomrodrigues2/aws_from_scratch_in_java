# Documento de Requisitos — EC2-Like Compute Orchestration

## Introdução

Este documento define os requisitos para o sistema de **Orquestração de Computação EC2-Like**, uma plataforma distribuída que transforma intenção declarativa em capacidade computacional isolada, alocada e faturável. O sistema converte requisições no estilo `RunInstances` em instâncias de máquinas virtuais (VMs) gerenciadas, com ciclo de vida completo, scheduling por restrições, composição de rede e storage, medição orientada a eventos e reconciliação contínua.

A arquitetura segue separação rigorosa entre **Control Plane** (API, admissão, idempotência, scheduling, ciclo de vida, metering) e **Data Plane** (host agents, runtime de VM, networking, storage). A execução real de VMs será **mockada** nesta fase, mas toda a infraestrutura de controle, contratos e ciclo de vida será implementada de forma real e pronta para integração futura com hypervisors (KVM/Firecracker).

O sistema integra-se ao framework de fundação cloud existente (IAM, Service Discovery, Load Balancer, API Gateway, Rate Limiting, State Machine, Distributed Locks) e utiliza exclusivamente padrões de projeto GoF e a biblioteca padrão do Java.

## Glossário

- **Instance**: Unidade de computação isolada exposta ao cliente; agregado composto por Compute, Network, Storage e Context (metadata)
- **InstanceId**: Identificador único e durável de uma Instance, persistido ao longo de todo o ciclo de vida
- **InstanceType**: Definição de shape de computação (vCPU, memória, perfil de hardware) que determina a capacidade alocada
- **LaunchRequest**: Registro imutável da intenção de criação de uma ou mais instâncias, incluindo todos os parâmetros fornecidos pelo cliente
- **ClientToken**: Token fornecido pelo cliente para garantir idempotência de operações de mutação (ex: RunInstances)
- **ControlPlane**: Conjunto de serviços que autenticam, autorizam, validam, agendam, orquestram e medem o ciclo de vida de instâncias
- **DataPlane**: Frota de hosts físicos (ou mockados) que materializam e sustentam instâncias conforme contratos declarativos do ControlPlane
- **HostAgent**: Agente local em cada host do DataPlane que reconcilia estado desejado vs. estado real das instâncias
- **DesiredInstanceSpec**: Contrato declarativo, versionado e idempotente enviado pelo ControlPlane ao HostAgent, descrevendo o estado desejado de uma instância
- **ObservedInstanceState**: Relatório publicado pelo HostAgent ao ControlPlane, descrevendo o estado real de uma instância no host
- **PlacementService**: Serviço do ControlPlane que resolve restrições de capacidade, topologia e afinidade para escolher o host-alvo
- **PlacementGroup**: Agrupamento lógico que influencia a colocação de instâncias (estratégias: Cluster, Spread, Partition)
- **PlacementLease**: Reserva transacional de capacidade em um host, com prazo de expiração, emitida pelo PlacementService
- **Scheduler**: Componente do PlacementService que aplica estratégias de colocação (Spread, BinPacking) via padrão Strategy
- **VMMProvider**: Abstração do runtime de virtualização (KVM, Firecracker, Mock) via padrão Abstract Factory
- **RuntimeAdapter**: Implementação concreta do VMMProvider que traduz operações de ciclo de vida em chamadas ao hypervisor
- **ENI (Elastic Network Interface)**: Interface de rede virtual associada a uma instância, com identidade de rede própria (IPs, MAC, Security Groups)
- **SecurityGroup**: Firewall virtual stateful associado a uma ENI, definindo regras de ingress e egress
- **VPC (Virtual Private Cloud)**: Rede virtual isolada que contém sub-redes e define o espaço de endereçamento
- **Subnet**: Segmento de rede dentro de uma VPC, associado a uma Availability Zone
- **BlockDeviceMapping**: Mapeamento entre dispositivos de bloco lógicos e volumes ou imagens, definido no lançamento da instância
- **Volume**: Unidade de armazenamento persistente em bloco, anexável e destacável de instâncias
- **Image (AMI)**: Template imutável de boot contendo sistema operacional, configuração e dados iniciais
- **IMDS (Instance Metadata Service)**: Serviço local por instância que expõe identidade, configuração e bootstrap ao guest via endpoint HTTP
- **LifecycleEvent**: Registro imutável de uma transição de estado no ciclo de vida de uma instância
- **UsageRecord**: Registro imutável de consumo de recursos (segundos de instância, volumes, IPs) para medição e billing
- **MeteringService**: Serviço que consolida eventos de uso em registros normalizados para faturamento
- **ReconciliationLoop**: Loop contínuo do HostAgent que compara DesiredInstanceSpec com estado real e converge
- **AvailabilityZone (AZ)**: Domínio de falha isolado dentro de uma região
- **Region**: Agrupamento geográfico de Availability Zones
- **Heartbeat**: Sinal periódico enviado pelo HostAgent ao ControlPlane indicando saúde e estado das instâncias
- **ZombieInstance**: Instância cujo HostAgent parou de enviar heartbeats por período superior ao timeout configurado
- **InstanceAggregate**: Modelo DDD que trata a Instance como raiz de agregado composta por ComputeComponent, NetworkComponent, StorageComponent e ContextComponent

---

## Requisitos

### Requisito 1: Provisionamento Idempotente (RunInstances)

**User Story:** Como um cliente da plataforma, eu quero provisionar instâncias de computação via API declarativa com garantia de idempotência, para que retries de rede não gerem alocações duplicadas.

#### Critérios de Aceitação

1. WHEN uma requisição RunInstances é recebida com um ClientToken, THE AdmissionService SHALL verificar se já existe um LaunchRequest com o mesmo ClientToken no mesmo escopo (Account, Region).
2. WHEN um LaunchRequest com o mesmo ClientToken já existe e o payload é equivalente, THE AdmissionService SHALL retornar o resultado do LaunchRequest original sem reexecutar o workflow.
3. IF um LaunchRequest com o mesmo ClientToken já existe mas o payload diverge, THEN THE AdmissionService SHALL rejeitar a requisição com erro de incompatibilidade de parâmetros (IdempotentParameterMismatch).
4. WHEN uma requisição RunInstances é admitida, THE AdmissionService SHALL persistir o LaunchRequest como intenção imutável antes de qualquer efeito colateral.
5. THE AdmissionService SHALL validar autenticação, autorização (via PEP/PDP do IAM existente), quotas de conta e throttling antes de admitir a requisição.
6. WHEN uma requisição RunInstances é admitida com sucesso, THE Orchestrator SHALL retornar imediatamente um InstanceId ao cliente, sem aguardar a materialização completa da instância.
7. THE LaunchRequestSerializer SHALL serializar um objeto LaunchRequest em formato JSON válido.
8. THE LaunchRequestParser SHALL parsear uma string JSON válida em um objeto LaunchRequest estruturado.
9. FOR ALL objetos LaunchRequest válidos, serializar para JSON e parsear de volta SHALL produzir objetos LaunchRequest equivalentes ao original (propriedade round-trip).
10. IF uma requisição RunInstances contém parâmetros inválidos (InstanceType inexistente, Image inválida, Subnet inexistente), THEN THE AdmissionService SHALL rejeitar a requisição com erro descritivo indicando o parâmetro e a natureza da violação.
11. THE IdempotencyStore SHALL indexar registros por (AccountId, Region, ClientToken) com lookup em O(1) via estrutura hash.
12. THE IdempotencyStore SHALL expirar registros de ClientToken após um período configurável (padrão: 24 horas).

---

### Requisito 2: Máquina de Estados do Ciclo de Vida da Instância

**User Story:** Como um operador da plataforma, eu quero que cada instância siga um ciclo de vida com estados explícitos e transições controladas, para que eu possa rastrear, pausar e reagir a mudanças de estado de forma confiável.

#### Critérios de Aceitação

1. THE InstanceStateMachine SHALL definir os seguintes estados válidos: Pending, Running, Stopping, Stopped, ShuttingDown, Terminated.
2. THE InstanceStateMachine SHALL permitir apenas as seguintes transições: Pending → Running, Pending → ShuttingDown, Running → Stopping, Running → ShuttingDown, Stopping → Stopped, Stopped → Pending (restart), Stopped → ShuttingDown, ShuttingDown → Terminated.
3. WHEN uma instância é criada via RunInstances, THE InstanceStateMachine SHALL inicializar a instância no estado Pending.
4. WHEN uma transição de estado válida é solicitada, THE InstanceStateMachine SHALL atualizar o estado da instância e emitir um LifecycleEvent contendo (InstanceId, estado_anterior, estado_novo, timestamp, razão).
5. IF uma transição de estado inválida é solicitada, THEN THE InstanceStateMachine SHALL rejeitar a transição e retornar um erro indicando o estado atual e a transição inválida tentada.
6. THE InstanceStateMachine SHALL utilizar o padrão State (GoF) para encapsular o comportamento específico de cada estado do ciclo de vida.
7. THE InstanceStateMachine SHALL manter um histórico ordenado e imutável de todos os LifecycleEvents de cada instância.
8. THE InstanceStateMachine SHALL notificar observadores registrados (via padrão Observer) sobre cada transição de estado bem-sucedida.
9. WHEN uma instância atinge o estado Terminated, THE InstanceStateMachine SHALL marcar a instância como imutável, impedindo qualquer transição adicional.
10. FOR ALL sequências de transições válidas aplicadas a uma instância, o estado final SHALL ser determinístico e consistente com a última transição aplicada.
11. THE LifecycleEventSerializer SHALL serializar um objeto LifecycleEvent em formato JSON válido.
12. THE LifecycleEventParser SHALL parsear uma string JSON válida em um objeto LifecycleEvent estruturado.
13. FOR ALL objetos LifecycleEvent válidos, serializar para JSON e parsear de volta SHALL produzir objetos LifecycleEvent equivalentes ao original (propriedade round-trip).

---

### Requisito 3: Scheduler com Estratégias de Colocação (Placement)

**User Story:** Como um operador da plataforma, eu quero um scheduler que resolva restrições de capacidade, topologia e afinidade usando estratégias configuráveis, para que instâncias sejam colocadas de forma otimizada e resiliente.

#### Critérios de Aceitação

1. THE PlacementService SHALL operar em duas fases: filtragem (eliminar hosts incompatíveis) e scoring (ordenar hosts candidatos).
2. WHEN a fase de filtragem é executada, THE PlacementService SHALL eliminar hosts com capacidade insuficiente (vCPU, memória), AZ incompatível, manutenção pendente, tenancy incompatível ou perfil de hardware inadequado.
3. THE Scheduler SHALL suportar a estratégia Spread, que distribui instâncias entre o maior número possível de hosts e domínios de falha distintos.
4. THE Scheduler SHALL suportar a estratégia BinPacking, que concentra instâncias nos hosts com maior utilização para minimizar fragmentação de recursos.
5. THE Scheduler SHALL utilizar o padrão Strategy (GoF) para permitir troca de algoritmos de colocação em tempo de configuração sem alterar o código do PlacementService.
6. WHEN o PlacementService seleciona um host, THE PlacementService SHALL emitir um PlacementLease transacional com prazo de expiração configurável.
7. IF o PlacementLease expira antes da confirmação de materialização pelo HostAgent, THEN THE PlacementService SHALL liberar a capacidade reservada e tornar o host disponível para outras alocações.
8. IF nenhum host satisfaz todas as restrições obrigatórias, THEN THE PlacementService SHALL rejeitar o placement com erro InsufficientCapacity descritivo.
9. WHEN um PlacementGroup do tipo Spread é especificado, THE PlacementService SHALL garantir que instâncias do grupo sejam distribuídas em hosts e domínios de falha distintos.
10. WHEN um PlacementGroup do tipo Cluster é especificado, THE PlacementService SHALL colocar instâncias na mesma Availability Zone e priorizar proximidade de rede.
11. THE PlacementService SHALL respeitar hard constraints (obrigatórias: capacidade, AZ, tenancy) e soft constraints (preferenciais: proximidade, fragmentação, afinidade) como categorias distintas.
12. THE PlacementService SHALL impedir overcommitment de memória: a soma de memória alocada a instâncias em um host não pode exceder a memória física disponível do host.

---

### Requisito 4: Abstração de VMM Provider (Abstract Factory)

**User Story:** Como um arquiteto da plataforma, eu quero uma abstração de runtime de virtualização que permita trocar o hypervisor (KVM, Firecracker, Mock) sem alterar o código de orquestração, para que o sistema seja extensível e testável.

#### Critérios de Aceitação

1. THE VMMProviderFactory SHALL utilizar o padrão Abstract Factory (GoF) para criar famílias de objetos de runtime (VirtualMachine, VirtualDisk, VirtualNetworkDevice) sem acoplar o código de orquestração às implementações concretas.
2. THE VMMProviderFactory SHALL suportar pelo menos duas famílias de implementação: MockVMMProvider (para testes e desenvolvimento) e uma interface preparada para KVMProvider (integração futura).
3. WHEN o HostAgent recebe um DesiredInstanceSpec, THE RuntimeAdapter SHALL traduzir as operações de ciclo de vida (create, start, stop, reboot, terminate) em chamadas ao VMMProvider configurado.
4. THE MockVMMProvider SHALL simular tempos de inicialização, transições de estado e falhas configuráveis para permitir testes realistas do pipeline de orquestração.
5. THE VMMProvider SHALL expor uma interface estável com operações: createVM, startVM, stopVM, rebootVM, terminateVM, getVMStatus, attachDisk, detachDisk, attachNetworkDevice, detachNetworkDevice.
6. WHEN uma operação do VMMProvider falha, THE RuntimeAdapter SHALL reportar o erro ao HostAgent com informação suficiente para distinguir erro transitório (retryable) de erro terminal.
7. THE VMMProviderFactory SHALL ser configurável via injeção de dependência, permitindo seleção do provider em tempo de inicialização do HostAgent.

---

### Requisito 5: Composição de Rede (ENI, VPC, Security Groups)

**User Story:** Como um cliente da plataforma, eu quero que cada instância possua interfaces de rede virtuais com identidade própria, isolamento via VPC e regras de firewall via Security Groups, para que eu tenha controle granular sobre conectividade e segurança.

#### Critérios de Aceitação

1. WHEN uma instância é lançada, THE NetworkService SHALL criar uma ENI primária associada à Subnet especificada, com endereço IP privado alocado automaticamente do bloco CIDR da Subnet.
2. THE ENI SHALL possuir identidade própria (ENI ID, MAC address, IPs privados, IP público opcional, Security Groups associados) como recurso de primeira classe no ControlPlane.
3. THE NetworkService SHALL suportar criação de ENIs secundárias, anexáveis e destacáveis de instâncias na mesma Availability Zone.
4. WHEN uma ENI é associada a um ou mais Security Groups, THE NetworkService SHALL aplicar as regras de ingress e egress como firewall stateful na interface.
5. THE SecurityGroup SHALL definir regras de ingress e egress compostas por (protocolo, porta_inicio, porta_fim, CIDR_origem_ou_destino, ação).
6. IF uma instância é lançada sem Security Group explícito, THEN THE NetworkService SHALL associar o Security Group padrão da VPC à ENI primária.
7. THE NetworkService SHALL garantir isolamento de tráfego entre VPCs distintas: instâncias em VPCs diferentes não podem se comunicar diretamente sem configuração explícita de peering ou gateway.
8. THE Subnet SHALL estar associada a exatamente uma Availability Zone e uma VPC.
9. THE NetworkService SHALL impedir alocação de endereços IP duplicados dentro da mesma Subnet.
10. THE SecurityGroupRuleSerializer SHALL serializar regras de Security Group em formato JSON válido.
11. THE SecurityGroupRuleParser SHALL parsear uma string JSON válida em regras de Security Group estruturadas.
12. FOR ALL conjuntos de regras de Security Group válidos, serializar para JSON e parsear de volta SHALL produzir conjuntos equivalentes ao original (propriedade round-trip).

---

### Requisito 6: Armazenamento Desacoplado (Block Device Mapping)

**User Story:** Como um cliente da plataforma, eu quero que o armazenamento seja desacoplado do compute, com mapeamento de dispositivos de bloco configurável no lançamento, para que eu possa gerenciar volumes independentemente do ciclo de vida da instância.

#### Critérios de Aceitação

1. WHEN uma instância é lançada com BlockDeviceMapping, THE StorageService SHALL resolver cada mapeamento em um Volume concreto (novo ou existente) e anexá-lo à instância.
2. THE Volume SHALL existir como recurso independente com ciclo de vida próprio, podendo ser criado, anexado, destacado e deletado independentemente da instância.
3. THE StorageService SHALL suportar criação de Volume a partir de uma Image (root disk) e criação de Volumes vazios com tamanho especificado.
4. WHEN uma instância é terminada, THE StorageService SHALL respeitar a flag DeleteOnTermination de cada BlockDeviceMapping: volumes com flag true são deletados; volumes com flag false são destacados e preservados.
5. THE StorageService SHALL impedir que um Volume seja anexado a mais de uma instância simultaneamente.
6. THE StorageService SHALL impedir que um Volume seja anexado a uma instância em Availability Zone diferente da AZ do Volume.
7. THE ImageService SHALL administrar templates imutáveis de boot (Images/AMIs) com metadados (nome, descrição, arquitetura, tamanho, owner).
8. THE BlockDeviceMappingSerializer SHALL serializar um objeto BlockDeviceMapping em formato JSON válido.
9. THE BlockDeviceMappingParser SHALL parsear uma string JSON válida em um objeto BlockDeviceMapping estruturado.
10. FOR ALL objetos BlockDeviceMapping válidos, serializar para JSON e parsear de volta SHALL produzir objetos BlockDeviceMapping equivalentes ao original (propriedade round-trip).
11. IF um Volume referenciado no BlockDeviceMapping não existe ou está indisponível, THEN THE StorageService SHALL rejeitar o lançamento com erro descritivo indicando o Volume e a razão.

---

### Requisito 7: Contrato Declarativo do Host Agent (Reconciliação)

**User Story:** Como um arquiteto da plataforma, eu quero que o contrato entre ControlPlane e HostAgent seja declarativo, versionado e idempotente, para que o sistema tolere falhas, retries e reconciliação após perda de conectividade.

#### Critérios de Aceitação

1. THE ControlPlane SHALL comunicar o estado desejado de cada instância ao HostAgent via DesiredInstanceSpec contendo: InstanceId, version, shape de compute (vCPU, memória), referência de Image, lista de Volumes resolvida, lista de ENIs resolvida, perfil de metadata e política de ciclo de vida.
2. THE HostAgent SHALL operar um ReconciliationLoop contínuo que compara o DesiredInstanceSpec com o estado real do host e converge para o estado desejado.
3. WHEN o HostAgent recebe um DesiredInstanceSpec com version superior à versão atual aplicada, THE HostAgent SHALL iniciar a convergência para o novo estado desejado.
4. WHEN o HostAgent recebe um DesiredInstanceSpec com version igual à versão já aplicada, THE HostAgent SHALL ignorar o spec sem efeitos colaterais (idempotência).
5. THE HostAgent SHALL publicar periodicamente um ObservedInstanceState ao ControlPlane contendo: InstanceId, fase atual, health, versão aplicada, alocações efetivas e erro (transitório ou terminal).
6. WHILE o HostAgent está ativo, THE HostAgent SHALL enviar Heartbeats periódicos ao ControlPlane em intervalo configurável (padrão: 30 segundos).
7. THE HostAgent SHALL operar de forma autônoma durante partições de rede: instâncias em estado Running devem continuar executando mesmo sem conectividade com o ControlPlane.
8. WHEN a conectividade com o ControlPlane é restaurada após uma partição, THE HostAgent SHALL reportar o ObservedInstanceState atualizado de todas as instâncias locais.
9. THE DesiredInstanceSpecSerializer SHALL serializar um objeto DesiredInstanceSpec em formato JSON válido.
10. THE DesiredInstanceSpecParser SHALL parsear uma string JSON válida em um objeto DesiredInstanceSpec estruturado.
11. FOR ALL objetos DesiredInstanceSpec válidos, serializar para JSON e parsear de volta SHALL produzir objetos DesiredInstanceSpec equivalentes ao original (propriedade round-trip).
12. THE ObservedInstanceStateSerializer SHALL serializar um objeto ObservedInstanceState em formato JSON válido.
13. THE ObservedInstanceStateParser SHALL parsear uma string JSON válida em um objeto ObservedInstanceState estruturado.
14. FOR ALL objetos ObservedInstanceState válidos, serializar para JSON e parsear de volta SHALL produzir objetos ObservedInstanceState equivalentes ao original (propriedade round-trip).

---

### Requisito 8: Instance Metadata Service (IMDS)

**User Story:** Como um guest (sistema operacional dentro da instância), eu quero acessar um serviço local de metadata que exponha identidade, configuração e bootstrap, para que eu possa realizar autodescoberta sem depender da API pública.

#### Critérios de Aceitação

1. THE IMDS SHALL expor um endpoint HTTP local por instância (endereço link-local 169.254.169.254) acessível apenas pelo guest da instância correspondente.
2. THE IMDS SHALL expor metadados da instância incluindo: InstanceId, InstanceType, AvailabilityZone, Region, IPs privados, IP público, MAC address, Security Groups, IAM role e user-data.
3. THE IMDS SHALL suportar o protocolo IMDSv2, onde o acesso a metadados exige um token de sessão obtido via requisição PUT com TTL configurável.
4. WHEN um token IMDSv2 é solicitado, THE IMDS SHALL emitir um token com TTL especificado pelo cliente (máximo configurável, padrão: 6 horas).
5. IF uma requisição de metadata é recebida sem token válido (IMDSv2 obrigatório), THEN THE IMDS SHALL rejeitar a requisição com erro HTTP 401.
6. IF um token IMDSv2 expirado é apresentado, THEN THE IMDS SHALL rejeitar a requisição e exigir obtenção de novo token.
7. THE IMDS SHALL servir o conteúdo de metadata a partir do MetadataProfile gerado pelo ControlPlane, sem consultar a API pública em tempo de requisição.
8. WHEN o MetadataProfile de uma instância é atualizado pelo ControlPlane, THE HostAgent SHALL atualizar o conteúdo servido pelo IMDS local sem reiniciar a instância.

---

### Requisito 9: Medição Orientada a Eventos (Metering) para Billing

**User Story:** Como um operador da plataforma, eu quero que o consumo de recursos seja medido continuamente a partir do estado observado do sistema, para que o billing seja preciso, auditável e reprocessável.

#### Critérios de Aceitação

1. WHEN uma instância transiciona para o estado Running, THE MeteringService SHALL iniciar a contagem de uso em incrementos de 1 segundo, com mínimo de 60 segundos.
2. WHEN uma instância transiciona de Running para qualquer outro estado, THE MeteringService SHALL encerrar a contagem de uso e emitir um UsageRecord imutável.
3. THE MeteringService SHALL produzir UsageRecords para cada tipo de recurso consumido: segundos de instância em Running, segundos de Volume anexado, tempo de IP público alocado.
4. THE MeteringService SHALL utilizar o padrão Observer (GoF) para receber notificações de transições de estado da InstanceStateMachine.
5. THE UsageRecord SHALL conter: RecordId, InstanceId, ResourceType, AccountId, StartTimestamp, EndTimestamp, Quantity, Unit e metadata adicional.
6. THE MeteringService SHALL armazenar UsageRecords de forma imutável e append-only, permitindo auditoria e reprocessamento.
7. THE UsageRecordSerializer SHALL serializar um objeto UsageRecord em formato JSON válido.
8. THE UsageRecordParser SHALL parsear uma string JSON válida em um objeto UsageRecord estruturado.
9. FOR ALL objetos UsageRecord válidos, serializar para JSON e parsear de volta SHALL produzir objetos UsageRecord equivalentes ao original (propriedade round-trip).
10. IF o MeteringService detecta uma lacuna entre o último UsageRecord e o estado atual observado, THEN THE MeteringService SHALL gerar UsageRecords retroativos para cobrir o período sem medição.

---

### Requisito 10: Instância como Agregado DDD (Instance Aggregate)

**User Story:** Como um desenvolvedor da plataforma, eu quero que a instância seja modelada como um Aggregate Root composto por quatro sub-componentes (Compute, Network, Storage, Context), para que a composição de recursos seja coesa e as invariantes do agregado sejam preservadas.

#### Critérios de Aceitação

1. THE InstanceAggregate SHALL ser composto por quatro sub-componentes: ComputeComponent (VMMProvider, vCPU, memória), NetworkComponent (ENIs, Security Groups), StorageComponent (BlockDeviceMapping, Volumes) e ContextComponent (IMDS, MetadataProfile).
2. THE InstanceAggregate SHALL atuar como Aggregate Root, garantindo que todas as mutações nos sub-componentes passem pela raiz do agregado.
3. THE InstanceAggregate SHALL utilizar o padrão Builder (GoF) para construção passo a passo da configuração completa da instância a partir dos parâmetros do LaunchRequest.
4. WHEN o InstanceAggregate é construído via Builder, THE Builder SHALL validar a consistência entre sub-componentes (ex: Subnet da ENI deve estar na mesma AZ do Volume, InstanceType deve ser compatível com a Image).
5. IF a validação de consistência do Builder falha, THEN THE Builder SHALL rejeitar a construção com erro descritivo indicando os sub-componentes incompatíveis.
6. THE InstanceAggregate SHALL expor o estado consolidado da instância como uma projeção dos estados de todos os sub-componentes.
7. FOR ALL InstanceAggregates válidos, a AZ do ComputeComponent, a AZ da Subnet do NetworkComponent e a AZ dos Volumes do StorageComponent SHALL ser idênticas.

---

### Requisito 11: Operações de API (Command Pattern)

**User Story:** Como um cliente da plataforma, eu quero interagir com o sistema via operações de API bem definidas (RunInstances, StopInstances, TerminateInstances, DescribeInstances), para que eu possa gerenciar o ciclo de vida das minhas instâncias de forma programática.

#### Critérios de Aceitação

1. THE ComputeAPI SHALL expor as seguintes operações: RunInstances, StopInstances, StartInstances, RebootInstances, TerminateInstances, DescribeInstances, DescribeInstanceStatus.
2. THE ComputeAPI SHALL utilizar o padrão Command (GoF) para encapsular cada operação como um objeto, permitindo logging, auditoria e desfazimento.
3. WHEN RunInstances é invocado, THE ComputeAPI SHALL criar um LaunchRequest, admitir a requisição, orquestrar o provisionamento e retornar os InstanceIds gerados.
4. WHEN StopInstances é invocado com uma lista de InstanceIds, THE ComputeAPI SHALL solicitar a transição de cada instância de Running para Stopping e então Stopped.
5. WHEN StartInstances é invocado com uma lista de InstanceIds em estado Stopped, THE ComputeAPI SHALL solicitar a transição de cada instância de Stopped para Pending e reiniciar o workflow de provisionamento.
6. WHEN TerminateInstances é invocado com uma lista de InstanceIds, THE ComputeAPI SHALL solicitar a transição de cada instância para ShuttingDown e então Terminated, liberando todos os recursos associados conforme política de DeleteOnTermination.
7. WHEN DescribeInstances é invocado, THE ComputeAPI SHALL retornar o estado atual e metadados das instâncias filtradas pelos critérios fornecidos (InstanceIds, tags, estados, VPC).
8. WHEN DescribeInstanceStatus é invocado, THE ComputeAPI SHALL retornar o status de saúde e eventos agendados das instâncias solicitadas.
9. THE ComputeAPI SHALL integrar-se ao API Gateway existente, utilizando a cadeia de filtros (Chain of Responsibility) para autenticação, autorização e rate limiting.
10. IF uma operação de mutação é invocada para uma instância em estado incompatível, THEN THE ComputeAPI SHALL rejeitar a operação com erro descritivo indicando o estado atual e a operação inválida.

---

### Requisito 12: Detecção de Instâncias Zumbi e Health Checking

**User Story:** Como um operador da plataforma, eu quero que o sistema detecte automaticamente instâncias cujos HostAgents pararam de reportar, para que instâncias zumbi sejam identificadas e tratadas sem intervenção manual.

#### Critérios de Aceitação

1. THE ControlPlane SHALL monitorar os Heartbeats recebidos de cada HostAgent e manter um registro do último heartbeat por host.
2. IF o ControlPlane não recebe Heartbeat de um HostAgent por período superior ao timeout configurável (padrão: 5 minutos), THEN THE ControlPlane SHALL marcar todas as instâncias daquele host como ZombieInstance.
3. WHEN uma instância é marcada como ZombieInstance, THE ControlPlane SHALL emitir um LifecycleEvent de tipo ZombieDetected e notificar observadores registrados.
4. THE ControlPlane SHALL executar health checks periódicos nas instâncias em estado Running, verificando a responsividade do HostAgent e o status reportado no ObservedInstanceState.
5. IF uma instância em estado Running reporta health degradado por N verificações consecutivas (N configurável), THEN THE ControlPlane SHALL emitir um evento de InstanceHealthDegraded.
6. WHEN um HostAgent que estava marcado como indisponível volta a enviar Heartbeats, THE ControlPlane SHALL reconciliar o estado das instâncias daquele host com base no ObservedInstanceState reportado.
7. THE ControlPlane SHALL manter métricas de instâncias zumbi detectadas, tempo médio de detecção e taxa de falsos positivos.

---

### Requisito 13: Fluxo End-to-End de RunInstances (Orquestração)

**User Story:** Como um arquiteto da plataforma, eu quero que o fluxo de RunInstances seja modelado como um workflow com estados intermediários explícitos e rollback em caso de falha, para que o provisionamento seja rastreável, resiliente e auditável.

#### Critérios de Aceitação

1. THE Orchestrator SHALL processar RunInstances através dos seguintes estados internos de workflow: Accepted → Admitted → Resolved → Scheduled → Allocated → Provisioning → Booting → Running.
2. WHEN o workflow atinge o estado Admitted, THE Orchestrator SHALL ter completado validação de idempotência, quotas e semântica.
3. WHEN o workflow atinge o estado Resolved, THE Orchestrator SHALL ter resolvido defaults de Subnet, Image, BlockDeviceMapping e MetadataProfile em configuração concreta.
4. WHEN o workflow atinge o estado Scheduled, THE PlacementService SHALL ter selecionado um host e emitido um PlacementLease.
5. WHEN o workflow atinge o estado Allocated, THE NetworkService e StorageService SHALL ter reservado ENIs, IPs e Volumes logicamente.
6. WHEN o workflow atinge o estado Provisioning, THE HostAgent SHALL ter recebido o DesiredInstanceSpec e iniciado a materialização.
7. WHEN o workflow atinge o estado Running, THE HostAgent SHALL ter confirmado convergência, metadata ativa e heartbeats estáveis.
8. IF uma falha ocorre em qualquer estado antes de Running, THEN THE Orchestrator SHALL transicionar o workflow para RollbackPending, liberar PlacementLease, IPs, Volumes transitórios e ENIs alocados, e transicionar para Failed.
9. THE Orchestrator SHALL registrar cada transição de estado do workflow como um evento imutável para auditoria.
10. IF o HostAgent não confirma Provisioning dentro do timeout do PlacementLease, THEN THE Orchestrator SHALL expirar o lease, reenfileirar a intenção e reexecutar o placement em outro host candidato.

---

### Requisito 14: Padrões de Projeto GoF Aplicados

**User Story:** Como um desenvolvedor da plataforma, eu quero que a arquitetura utilize padrões GoF de forma consistente e documentada, para que o código seja extensível, manutenível e compreensível.

#### Critérios de Aceitação

1. THE VMMProviderFactory SHALL utilizar o padrão Abstract Factory para criar famílias de objetos de runtime (VirtualMachine, VirtualDisk, VirtualNetworkDevice) intercambiáveis por provider.
2. THE Scheduler SHALL utilizar o padrão Strategy para permitir troca de algoritmos de colocação (Spread, BinPacking) em tempo de configuração.
3. THE InstanceStateMachine SHALL utilizar o padrão State para encapsular o comportamento específico de cada estado do ciclo de vida da instância.
4. THE MeteringService SHALL utilizar o padrão Observer para receber notificações de transições de estado e eventos de uso.
5. THE ComputeAPI SHALL utilizar o padrão Command para encapsular cada operação de API como um objeto com suporte a logging e auditoria.
6. THE InstanceAggregate SHALL utilizar o padrão Builder para construção passo a passo da configuração completa da instância.
7. THE ComputeAPI SHALL integrar-se ao API Gateway existente via padrão Chain of Responsibility para processamento de requisições através de filtros configuráveis.
8. THE HostAgent SHALL utilizar o padrão Template Method para definir o esqueleto do ReconciliationLoop, permitindo que sub-etapas (prepare, start, monitor, report) sejam customizáveis.

---

## Requisitos Não-Funcionais

### Requisito NF-1: Latência de API

**User Story:** Como um cliente da plataforma, eu quero que operações de leitura da API respondam com baixa latência, para que eu possa consultar o estado das minhas instâncias de forma responsiva.

#### Critérios de Aceitação

1. WHEN uma operação de leitura (DescribeInstances, DescribeInstanceStatus) é executada, THE ComputeAPI SHALL responder em menos de 100ms no percentil 99.
2. THE ComputeAPI SHALL utilizar estruturas de dados com lookup O(1) (hash tables) para consultas por InstanceId.
3. THE ComputeAPI SHALL suportar filtragem eficiente por tags, estados e VPC sem degradação linear proporcional ao número total de instâncias.

### Requisito NF-2: Tempo de Provisionamento

**User Story:** Como um cliente da plataforma, eu quero que o provisionamento de uma instância complete em tempo previsível, para que eu possa planejar deployments com confiança.

#### Critérios de Aceitação

1. WHEN RunInstances é invocado, THE Orchestrator SHALL completar o workflow de provisionamento (Accepted → Running) em menos de 10 segundos no percentil 95 (com MockVMMProvider).
2. THE PlacementService SHALL completar a fase de filtragem e scoring em menos de 50ms para frotas de até 10.000 hosts.

### Requisito NF-3: Escalabilidade

**User Story:** Como um operador da plataforma, eu quero que o sistema suporte alta densidade de instâncias e requisições, para que a plataforma escale com a demanda.

#### Critérios de Aceitação

1. THE ComputeAPI SHALL suportar pelo menos 5.000 requisições de leitura por segundo por região.
2. THE ControlPlane SHALL suportar gerenciamento de pelo menos 50.000 instâncias simultâneas por região.
3. THE ControlPlane SHALL operar de forma stateless, armazenando todo estado em stores de baixa latência acessíveis por todas as instâncias do ControlPlane.

### Requisito NF-4: Segurança e Isolamento

**User Story:** Como um arquiteto de segurança, eu quero que o sistema garanta isolamento multi-tenant e autenticação forte, para que dados e recursos de um tenant não sejam acessíveis por outro.

#### Critérios de Aceitação

1. THE ComputeAPI SHALL integrar-se ao sistema IAM existente (PEP/PDP) para autenticação e autorização de todas as operações.
2. THE NetworkService SHALL garantir isolamento de tráfego entre VPCs de tenants distintos.
3. THE IMDS SHALL garantir que metadados de uma instância sejam acessíveis apenas pelo guest daquela instância.
4. THE HostAgent SHALL executar instâncias de tenants distintos com isolamento de recursos (CPU, memória, rede) garantido pelo VMMProvider.

### Requisito NF-5: Resiliência e Disponibilidade

**User Story:** Como um operador da plataforma, eu quero que o ControlPlane mantenha alta disponibilidade e que o DataPlane opere autonomamente durante partições, para que instâncias em execução não sejam afetadas por falhas do ControlPlane.

#### Critérios de Aceitação

1. WHILE o ControlPlane está indisponível, THE HostAgent SHALL manter todas as instâncias em estado Running operacionais sem degradação.
2. WHEN a conectividade entre ControlPlane e HostAgent é restaurada, THE HostAgent SHALL reconciliar o estado de todas as instâncias locais com o ControlPlane.
3. THE Orchestrator SHALL suportar retry automático de workflows de provisionamento que falharam por erros transitórios, sem violar idempotência.
4. THE ControlPlane SHALL ter como meta de disponibilidade 99.95% (SLO).

### Requisito NF-6: Observabilidade

**User Story:** Como um operador da plataforma, eu quero métricas, logs e eventos estruturados sobre o ciclo de vida de instâncias, para que eu possa monitorar a saúde do sistema e diagnosticar problemas.

#### Critérios de Aceitação

1. THE ControlPlane SHALL expor métricas dos Four Golden Signals (Latência, Tráfego, Erros, Saturação) via integração com o MetricsCollector existente.
2. THE Orchestrator SHALL emitir eventos estruturados para cada transição de estado de workflow, consultáveis por InstanceId e intervalo de tempo.
3. THE HostAgent SHALL reportar métricas de utilização de recursos (CPU, memória, disco, rede) por instância ao ControlPlane.
