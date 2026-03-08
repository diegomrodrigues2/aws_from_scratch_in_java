# Documento de Requisitos — Data Plane Traffic Enforcement

## Introdução

Este documento define os requisitos para a integração do Data Plane no caminho real de dados da plataforma. Atualmente, o PacketPipeline existe e está implementado com todos os handlers (Classification, NACL, Routing, SecurityGroup, Forwarding), mas nenhum componente o invoca quando um pacote real chega a uma instância. O MappingService, ConntrackTable, FlowLogger e CompiledAttachmentState também estão prontos, porém desconectados do fluxo de tráfego.

A lacuna se manifesta em dois pontos de integração:

1. **Tráfego Norte-Sul (Gateway → Instância):** Requisições HTTP que chegam pelo API Gateway são roteadas pelo RoutingFilter até a instância destino, mas as regras VPC (Security Groups, NACLs) não são aplicadas antes do encaminhamento.

2. **Tráfego Leste-Oeste (Instância → Instância):** Quando uma VM envia tráfego para outra VM, o HostAgent e o RuntimeAdapter apenas gerenciam o ciclo de vida — não há interceptação de rede, construção de PacketContext nem invocação do PacketPipeline.

Este módulo fecha essa lacuna criando os componentes de interceptação, o tipo de dados VirtualPacket, os hooks de rede no VMMProvider, o método forwardPacket() no RuntimeAdapter, e a lógica de overlay (VXLAN) para tráfego cross-host.

## Glossário

- **PacketPipeline**: Cadeia de processamento do Data Plane que aplica classificação, roteamento, policy enforcement e forwarding em sequência (Chain of Responsibility); já implementada em `com.mycloud.vpc.data`
- **PacketContext**: Contexto mutável que acompanha um pacote através do PacketPipeline; contém IPs, protocolo, portas, NetworkContext e a decisão final (FlowAction)
- **FlowAction**: Enum que representa a decisão final do pipeline — ACCEPT (pacote permitido) ou REJECT (pacote descartado)
- **VpcEnforcementFilter**: Novo GatewayFilter inserido na cadeia do API Gateway com order 45, responsável por aplicar regras VPC ao tráfego norte-sul antes do encaminhamento
- **VirtualPacket**: Novo record que representa um pacote de rede virtual com campos L3/L4 (sourceIp, destinationIp, protocol, sourcePort, destinationPort, payload)
- **RuntimeAdapter**: Componente que traduz operações de ciclo de vida do ControlPlane em chamadas ao VMMProvider; será estendido com o método forwardPacket() para encaminhamento de pacotes
- **HostAgent**: Agente no host que reconcilia o estado desejado das instâncias; será estendido com onEgressPacket() para conectar interceptação de rede ao pipeline
- **VMMProvider**: Interface de abstração do runtime de virtualização; será estendida com hooks de interceptação de rede (interceptEgress, deliverPacket)
- **MappingService**: Serviço que resolve (VNI, privateIp) → hostId para forwarding no overlay; já implementado em `com.mycloud.vpc.control`
- **AttachmentRepository**: Repositório de Attachments (ENIs lógicas); usado para buscar o Attachment associado a uma instância
- **Attachment**: Interface lógica de rede (ENI) com IP privado, MAC, Security Groups e pertencimento a uma Subnet
- **ConntrackTable**: Tabela de rastreamento de conexões para enforcement stateful de Security Groups; já implementada
- **FlowLogger**: Componente de auditoria que emite registros de fluxo; já implementado
- **VXLAN**: Protocolo de encapsulamento overlay que transporta frames L2 sobre UDP/IP, usando VNI para isolamento multi-tenant
- **VTEP (VXLAN Tunnel Endpoint)**: Ponto de terminação do túnel VXLAN em cada host; encapsula e desencapsula pacotes overlay
- **Tráfego Norte-Sul**: Tráfego que entra ou sai da VPC através do API Gateway (externo → instância)
- **Tráfego Leste-Oeste**: Tráfego entre instâncias dentro da mesma VPC (instância → instância)
- **RoutingFilter**: GatewayFilter existente (order 40) que resolve a instância destino via LoadBalancer e armazena o ServiceInstance no atributo `routing.targetInstance`
- **ServiceInstance**: Registro de instância de serviço no ServiceRegistry, contendo host, porta e metadados
- **GatewayFilter**: Interface do pipeline do API Gateway (Chain of Responsibility); implementações processam request/response e delegam ao próximo filtro via FilterChain
- **FilterChain**: Cadeia de filtros do Gateway; chamar doFilter() passa o controle ao próximo filtro

---

## Requisitos

### Requisito 1: Tipo de Dados VirtualPacket

**User Story:** Como desenvolvedor da plataforma, eu quero um tipo de dados imutável que represente um pacote de rede virtual com campos L3/L4, para que os componentes de interceptação e encaminhamento possam trocar informações de pacote de forma tipada e segura.

#### Critérios de Aceitação

1. THE VirtualPacket SHALL ser um record Java imutável contendo os campos: sourceIp (String), destinationIp (String), protocol (String), sourcePort (int), destinationPort (int) e payload (byte[]).
2. WHEN um VirtualPacket é criado com sourceIp ou destinationIp nulo ou vazio, THE VirtualPacket SHALL lançar IllegalArgumentException com mensagem descritiva.
3. WHEN um VirtualPacket é criado com protocol nulo ou vazio, THE VirtualPacket SHALL lançar IllegalArgumentException com mensagem descritiva.
4. WHEN um VirtualPacket é criado com sourcePort ou destinationPort fora do range 0–65535, THE VirtualPacket SHALL lançar IllegalArgumentException com mensagem descritiva.
5. THE VirtualPacket SHALL retornar uma cópia defensiva do array payload para preservar imutabilidade.

---

### Requisito 2: Hooks de Interceptação de Rede no VMMProvider

**User Story:** Como desenvolvedor da plataforma, eu quero que o VMMProvider exponha hooks para interceptar tráfego de egress e entregar pacotes a instâncias, para que o Data Plane possa aplicar regras VPC ao tráfego leste-oeste.

#### Critérios de Aceitação

1. THE VMMProvider SHALL expor o método interceptEgress(String instanceId, Consumer<VirtualPacket> callback) que registra um callback invocado quando a instância envia um pacote de rede.
2. THE VMMProvider SHALL expor o método deliverPacket(String instanceId, VirtualPacket packet) que entrega um pacote à interface de rede virtual da instância destino.
3. IF o instanceId fornecido a interceptEgress não corresponde a uma VM conhecida, THEN THE VMMProvider SHALL lançar VMMException com mensagem descritiva.
4. IF o instanceId fornecido a deliverPacket não corresponde a uma VM em estado RUNNING, THEN THE VMMProvider SHALL lançar VMMException com mensagem descritiva.
5. WHEN interceptEgress é chamado para uma instância que já possui callback registrado, THE VMMProvider SHALL substituir o callback anterior pelo novo.

---

### Requisito 3: Encaminhamento de Pacotes no RuntimeAdapter

**User Story:** Como desenvolvedor da plataforma, eu quero que o RuntimeAdapter conecte a interceptação de egress da VM ao PacketPipeline e encaminhe pacotes aceitos ao destino correto, para que o tráfego leste-oeste passe pelo enforcement de regras VPC.

#### Critérios de Aceitação

1. THE RuntimeAdapter SHALL expor o método forwardPacket(String sourceInstanceId, VirtualPacket packet) que constrói um PacketContext e invoca PacketPipeline.processPacket().
2. WHEN forwardPacket é invocado, THE RuntimeAdapter SHALL identificar o Attachment da instância de origem via AttachmentRepository (busca por workloadId) e definir o sourceAttachmentId no PacketContext.
3. WHEN o PacketPipeline retorna FlowAction.REJECT, THE RuntimeAdapter SHALL descartar o pacote e registrar a rejeição via FlowLogger.
4. WHEN o PacketPipeline retorna FlowAction.ACCEPT, THE RuntimeAdapter SHALL resolver o hostId de destino via MappingService.resolve(vni, destinationIp).
5. WHEN o destino está no mesmo host, THE RuntimeAdapter SHALL entregar o pacote via VMMProvider.deliverPacket(destinationInstanceId, packet).
6. WHEN o destino está em host diferente, THE RuntimeAdapter SHALL encaminhar o pacote via overlay VXLAN ao HostAgent remoto.
7. IF o MappingService não encontra mapeamento para o destino, THEN THE RuntimeAdapter SHALL descartar o pacote e registrar o evento como rejeição no FlowLogger.

---

### Requisito 4: Integração do HostAgent com Interceptação de Rede

**User Story:** Como desenvolvedor da plataforma, eu quero que o HostAgent conecte os hooks de interceptação de rede do VMMProvider ao RuntimeAdapter, para que todo tráfego de egress das VMs passe pelo pipeline de enforcement.

#### Critérios de Aceitação

1. WHEN uma instância transiciona para o estado RUNNING, THE HostAgent SHALL registrar um callback de interceptação de egress via VMMProvider.interceptEgress() que delega ao RuntimeAdapter.forwardPacket().
2. WHEN uma instância é terminada ou parada, THE HostAgent SHALL remover o callback de interceptação de egress da instância.
3. THE HostAgent SHALL expor o método onEgressPacket(String instanceId, VirtualPacket packet) que delega ao RuntimeAdapter.forwardPacket().
4. IF o RuntimeAdapter.forwardPacket() lança exceção durante o processamento, THEN THE HostAgent SHALL registrar o erro e descartar o pacote sem afetar a estabilidade da instância de origem.

---

### Requisito 5: VpcEnforcementFilter para Tráfego Norte-Sul

**User Story:** Como desenvolvedor da plataforma, eu quero um GatewayFilter que aplique regras VPC ao tráfego norte-sul antes do encaminhamento, para que requisições HTTP que chegam pelo Gateway sejam submetidas ao enforcement de Security Groups e NACLs.

#### Critérios de Aceitação

1. THE VpcEnforcementFilter SHALL implementar GatewayFilter com order 45, executando após o RoutingFilter (order 40) e antes do encaminhamento efetivo.
2. WHEN o VpcEnforcementFilter é invocado, THE VpcEnforcementFilter SHALL obter o ServiceInstance destino do atributo de request `routing.targetInstance` definido pelo RoutingFilter.
3. WHEN o ServiceInstance destino é obtido, THE VpcEnforcementFilter SHALL identificar o Attachment da instância destino via AttachmentRepository (busca por workloadId usando o instanceId do ServiceInstance).
4. WHEN o Attachment é identificado, THE VpcEnforcementFilter SHALL construir um PacketContext com: sourceIp extraído do header X-Forwarded-For, destinationIp do privateIpAddress do Attachment, protocol "TCP", sourcePort 0 (indisponível em L7) e destinationPort extraído do header Host ou da porta padrão 80.
5. WHEN o PacketPipeline retorna FlowAction.ACCEPT, THE VpcEnforcementFilter SHALL chamar chain.doFilter() para continuar o processamento normal.
6. WHEN o PacketPipeline retorna FlowAction.REJECT, THE VpcEnforcementFilter SHALL definir o status da resposta como 403 e o body como "VPC policy denied" sem chamar chain.doFilter().
7. IF o atributo `routing.targetInstance` não está presente na request, THEN THE VpcEnforcementFilter SHALL chamar chain.doFilter() sem aplicar enforcement (passthrough para requests sem roteamento).
8. IF o Attachment da instância destino não é encontrado no AttachmentRepository, THEN THE VpcEnforcementFilter SHALL chamar chain.doFilter() sem aplicar enforcement e registrar um warning.
9. IF o header X-Forwarded-For não está presente, THEN THE VpcEnforcementFilter SHALL usar "0.0.0.0" como sourceIp no PacketContext.

---

### Requisito 6: Lógica de Overlay VXLAN para Tráfego Cross-Host

**User Story:** Como desenvolvedor da plataforma, eu quero que pacotes destinados a instâncias em hosts remotos sejam encapsulados via VXLAN e entregues ao HostAgent do host destino, para que o tráfego leste-oeste funcione entre hosts diferentes.

#### Critérios de Aceitação

1. THE RuntimeAdapter SHALL encapsular pacotes cross-host em formato VXLAN contendo o VNI da VirtualNetwork de origem e o VirtualPacket como payload.
2. WHEN um pacote VXLAN é recebido pelo HostAgent, THE HostAgent SHALL desencapsular o pacote, extrair o VNI e o VirtualPacket, e entregar ao destino via VMMProvider.deliverPacket().
3. IF o HostAgent recebe um pacote VXLAN com VNI desconhecido (sem mapeamento local), THEN THE HostAgent SHALL descartar o pacote e registrar o evento via FlowLogger.
4. THE RuntimeAdapter SHALL utilizar o hostId retornado pelo MappingService.resolve() para determinar o endereço do VTEP de destino.

---

### Requisito 7: Auditoria e Observabilidade do Enforcement

**User Story:** Como operador da plataforma, eu quero que todas as decisões de enforcement (aceitar/rejeitar) sejam registradas e mensuráveis, para que eu possa auditar o tráfego e monitorar a saúde do Data Plane.

#### Critérios de Aceitação

1. WHEN o VpcEnforcementFilter rejeita uma requisição, THE VpcEnforcementFilter SHALL registrar o evento via FlowLogger incluindo sourceIp, destinationIp, protocolo e motivo da rejeição.
2. WHEN o RuntimeAdapter descarta um pacote por rejeição do pipeline, THE RuntimeAdapter SHALL registrar o evento via FlowLogger incluindo sourceInstanceId, destinationIp e motivo da rejeição.
3. THE VpcEnforcementFilter SHALL registrar métricas de pacotes processados e rejeitados via MetricsCollector com os nomes "vpc.enforcement.gateway.processed" e "vpc.enforcement.gateway.rejected".
4. THE RuntimeAdapter SHALL registrar métricas de pacotes processados e rejeitados via MetricsCollector com os nomes "vpc.enforcement.eastwest.processed" e "vpc.enforcement.eastwest.rejected".
5. WHEN o FlowLogger está habilitado para o Attachment envolvido, THE PacketPipeline SHALL emitir FlowLogRecord para cada pacote processado (comportamento já existente, validado pela integração).

---

### Requisito 8: Resiliência e Tratamento de Erros

**User Story:** Como desenvolvedor da plataforma, eu quero que falhas no pipeline de enforcement não derrubem instâncias nem bloqueiem o Gateway, para que o sistema permaneça estável mesmo em cenários de erro.

#### Critérios de Aceitação

1. IF o PacketPipeline lança exceção durante processamento no VpcEnforcementFilter, THEN THE VpcEnforcementFilter SHALL definir o status da resposta como 500 e o body como "Internal enforcement error" sem chamar chain.doFilter().
2. IF o PacketPipeline lança exceção durante processamento no RuntimeAdapter.forwardPacket(), THEN THE RuntimeAdapter SHALL descartar o pacote e registrar o erro sem propagar a exceção ao VMMProvider.
3. IF o AttachmentRepository não está disponível durante o processamento do VpcEnforcementFilter, THEN THE VpcEnforcementFilter SHALL chamar chain.doFilter() (fail-open) e registrar um warning.
4. IF a comunicação overlay VXLAN falha ao enviar pacote cross-host, THEN THE RuntimeAdapter SHALL descartar o pacote e registrar o erro via FlowLogger.
