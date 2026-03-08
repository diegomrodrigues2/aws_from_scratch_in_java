# Documento de Requisitos — VPC Network Virtualization

## Introdução

Este documento define os requisitos para o módulo de **Virtualização de Rede VPC**, um sistema standalone que transforma intenção declarativa de topologia de rede em conectividade virtual isolada, roteável e protegida por políticas. O módulo implementa a semântica de uma Virtual Private Cloud: domínios de rede isolados por tenant, sub-redes como boundaries de reachability local, tabelas de rota com Longest Prefix Match, Security Groups stateful por interface e Network ACLs stateless por sub-rede.

A arquitetura segue separação rigorosa em três planos: **Intent Plane** (estado declarativo de topologia e políticas), **Control Plane** (compilação de estado derivado, resolução de adjacência, distribuição para bordas) e **Data Plane** (classificação, forwarding e enforcement de pacotes). O sistema utiliza overlay networking com identificador de segmento (VNI) para isolamento multi-tenant sobre infraestrutura compartilhada.

O módulo será construído como pacote independente (`com.mycloud.vpc`) e substituirá os records simples atualmente em `com.mycloud.compute.network` (VPC, Subnet, ENI, SecurityGroup, SecurityGroupRule), que passam a ser consumidores do novo módulo. A integração com o módulo de compute existente será feita via interfaces bem definidas, preservando o desacoplamento entre rede e computação.

O sistema integra-se ao framework de fundação cloud existente (IAM, Service Discovery, Observability, Distributed Locks) e utiliza exclusivamente padrões de projeto GoF e a biblioteca padrão do Java. Persistência segue o padrão Repository com implementações InMemory. Testes utilizam jqwik para property-based testing.

## Glossário

- **VirtualNetwork**: Domínio de rede virtual isolado por tenant, equivalente a uma VPC; boundary de tenancy que contém sub-redes, attachments, route domains e policies; identificado por um VNI (VXLAN Network Identifier) único para isolamento no overlay
- **VNI (VXLAN Network Identifier)**: Identificador numérico de 24 bits que isola o tráfego de uma VirtualNetwork no overlay; dois tenants distintos podem usar CIDRs sobrepostos porque o VNI distingue os contextos
- **Subnet**: Partição topológica dentro de uma VirtualNetwork; domínio de reachability local associado a exatamente uma Availability Zone e um RouteDomain; o CIDR é a projeção de endereçamento dessa partição
- **Attachment**: Interface lógica de rede (equivalente a ENI) que conecta um workload ou gateway à topologia virtual; unidade atômica de identidade de rede com IP, MAC, Security Groups e pertencimento a uma Subnet
- **RouteDomain**: Tabela de decisão topológica associada a uma ou mais Subnets; resolve "dado um destino, qual NextHopIntent se aplica" via Longest Prefix Match
- **RouteEntry**: Entrada individual em um RouteDomain composta por (destinationCidr, NextHopIntent); a rota mais específica vence
- **NextHopIntent**: Destino lógico de uma rota; pode ser LOCAL (mesma VirtualNetwork), GATEWAY (egress), PEERING (inter-VPC) ou outro target lógico; desacoplado do transporte concreto
- **SecurityGroup**: Política stateful de firewall associada a um Attachment; regras de ingress e egress avaliadas por match em (protocolo, porta, origem/destino); tráfego de retorno de conexão permitida é aceito automaticamente
- **NetworkAcl**: Política stateless de perímetro associada a uma Subnet; regras numeradas de ALLOW/DENY avaliadas em ordem crescente de prioridade, parando na primeira correspondência
- **NetworkAclRule**: Entrada individual em uma NetworkAcl composta por (ruleNumber, direction, protocol, portRange, cidrBlock, action)
- **NetworkContext**: Chave composta (VNI + attachmentId) que identifica univocamente o domínio lógico de um fluxo; toda decisão de forwarding e policy é escopada a um NetworkContext
- **MappingService**: Serviço de resolução de adjacência que traduz "attachment lógico de destino" em localização concreta (host/VTEP) no plano de dados
- **RuleCompiler**: Componente do Control Plane que transforma estado declarativo (route tables, SGs, NACLs) em estado derivado otimizado para consumo pelo Data Plane (Visitor pattern)
- **FlowContext**: Unidade transitória que representa um fluxo já classificado no Data Plane; indexado por 5-tuple (srcIP, dstIP, protocol, srcPort, dstPort) dentro de um NetworkContext
- **ConntrackEntry**: Registro de estado de conexão no Data Plane para enforcement stateful de Security Groups; rastreia fluxos estabelecidos para permitir tráfego de retorno
- **PacketPipeline**: Cadeia de processamento do Data Plane que aplica classificação, roteamento, policy enforcement e forwarding em sequência (Chain of Responsibility pattern)
- **IntentPlane**: Plano declarativo que armazena o estado desejado da topologia (VirtualNetworks, Subnets, Attachments, RouteDomains, Policies)
- **ControlPlane**: Plano que traduz intenção em estado operacional derivado; valida invariantes, compila regras, resolve adjacência e distribui estado para bordas
- **DataPlane**: Plano executivo que classifica, roteia e aplica políticas a pacotes usando estado derivado já compilado
- **CIDR**: Notação Classless Inter-Domain Routing para blocos de endereços IP (ex: 10.0.0.0/16)
- **LPM (Longest Prefix Match)**: Algoritmo de seleção de rota que escolhe a entrada com o prefixo mais específico (maior máscara) que corresponde ao destino
- **AvailabilityZone (AZ)**: Domínio de falha isolado dentro de uma região

---

## Requisitos

### Requisito 1: Gestão de VirtualNetwork e Isolamento Multi-Tenant

**User Story:** Como um tenant da plataforma, eu quero criar redes virtuais isoladas com espaço de endereçamento próprio, para que meus recursos de rede operem em um domínio lógico independente de outros tenants.

#### Critérios de Aceitação

1. WHEN uma requisição de criação de VirtualNetwork é recebida com um CIDR block válido, THE VpcService SHALL criar uma VirtualNetwork com um VNI único alocado automaticamente.
2. THE VpcService SHALL validar que o CIDR block fornecido pertence aos ranges privados RFC 1918 (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16) e que o prefixo está entre /16 e /28.
3. IF o CIDR block fornecido é inválido ou está fora dos ranges permitidos, THEN THE VpcService SHALL rejeitar a criação com erro descritivo indicando a violação.
4. THE VpcService SHALL garantir unicidade de VNI: dois VirtualNetworks distintos nunca compartilham o mesmo VNI.
5. THE VpcService SHALL suportar VirtualNetworks com CIDRs sobrepostos entre tenants distintos, porque o VNI isola os namespaces de endereçamento.
6. WHEN uma VirtualNetwork é criada, THE VpcService SHALL criar automaticamente um RouteDomain padrão (main route table) com uma rota LOCAL para o CIDR da VirtualNetwork.
7. WHEN uma VirtualNetwork é criada, THE VpcService SHALL criar automaticamente um SecurityGroup padrão e uma NetworkAcl padrão.
8. WHEN uma requisição de exclusão de VirtualNetwork é recebida, THE VpcService SHALL verificar que não existem Subnets, Attachments ou RouteDomains customizados associados antes de permitir a exclusão.
9. IF uma VirtualNetwork contém recursos dependentes ao ser excluída, THEN THE VpcService SHALL rejeitar a exclusão com erro listando os recursos dependentes.
10. THE VirtualNetworkSerializer SHALL serializar um objeto VirtualNetwork em formato JSON válido.
11. THE VirtualNetworkParser SHALL parsear uma string JSON válida em um objeto VirtualNetwork estruturado.
12. FOR ALL objetos VirtualNetwork válidos, serializar para JSON e parsear de volta SHALL produzir objetos VirtualNetwork equivalentes ao original (propriedade round-trip).

---

### Requisito 2: Subnets como Domínios de Reachability Local

**User Story:** Como um tenant da plataforma, eu quero criar sub-redes dentro da minha VirtualNetwork associadas a Availability Zones específicas, para que eu possa particionar a topologia por domínio de falha e controlar o roteamento por segmento.

#### Critérios de Aceitação

1. WHEN uma Subnet é criada, THE VpcService SHALL validar que o CIDR da Subnet está contido dentro do CIDR da VirtualNetwork pai.
2. THE VpcService SHALL impedir criação de Subnets com CIDRs sobrepostos dentro da mesma VirtualNetwork.
3. THE Subnet SHALL estar associada a exatamente uma Availability Zone e a exatamente uma VirtualNetwork.
4. WHEN uma Subnet é criada sem RouteDomain explícito, THE VpcService SHALL associar a Subnet ao RouteDomain padrão (main route table) da VirtualNetwork.
5. WHEN uma Subnet é criada sem NetworkAcl explícita, THE VpcService SHALL associar a Subnet à NetworkAcl padrão da VirtualNetwork.
6. THE VpcService SHALL reservar os primeiros 4 endereços e o último endereço de cada bloco CIDR de Subnet (endereço de rede, gateway, DNS, reservado futuro e broadcast).
7. THE VpcService SHALL impedir exclusão de uma Subnet que contenha Attachments ativos.
8. IF uma Subnet com Attachments ativos é excluída, THEN THE VpcService SHALL rejeitar a exclusão com erro indicando os Attachments existentes.
9. THE SubnetSerializer SHALL serializar um objeto Subnet em formato JSON válido.
10. THE SubnetParser SHALL parsear uma string JSON válida em um objeto Subnet estruturado.
11. FOR ALL objetos Subnet válidos, serializar para JSON e parsear de volta SHALL produzir objetos Subnet equivalentes ao original (propriedade round-trip).

---

### Requisito 3: Attachment (ENI) como Unidade Atômica de Identidade de Rede

**User Story:** Como um tenant da plataforma, eu quero criar interfaces de rede virtuais com identidade própria (IP, MAC, Security Groups), para que eu possa conectar workloads à topologia virtual e gerenciar o ciclo de vida de rede independentemente do compute.

#### Critérios de Aceitação

1. WHEN um Attachment é criado em uma Subnet, THE VpcService SHALL alocar automaticamente um endereço IP privado único do bloco CIDR da Subnet, respeitando os endereços reservados.
2. THE Attachment SHALL possuir identidade própria: attachmentId, endereço IP privado, endereço MAC, lista de Security Groups associados, subnetId, virtualNetworkId e availabilityZone.
3. THE VpcService SHALL impedir alocação de endereços IP duplicados dentro da mesma Subnet.
4. WHEN um Attachment é criado sem Security Group explícito, THE VpcService SHALL associar o SecurityGroup padrão da VirtualNetwork.
5. THE VpcService SHALL suportar Attachments primários e secundários; um workload pode ter múltiplos Attachments na mesma Availability Zone.
6. WHEN um Attachment secundário é anexado a um workload, THE VpcService SHALL validar que a Subnet do Attachment está na mesma Availability Zone do workload.
7. WHEN um Attachment é desanexado de um workload (hot-detach), THE VpcService SHALL preservar o Attachment como recurso independente com seu IP e identidade intactos.
8. WHEN um Attachment é reanexado a outro workload (hot-attach), THE VpcService SHALL validar compatibilidade de AZ e atualizar a associação sem alterar IP ou MAC.
9. IF não há endereços IP disponíveis na Subnet ao criar um Attachment, THEN THE VpcService SHALL rejeitar a criação com erro de exaustão de endereços.
10. THE AttachmentSerializer SHALL serializar um objeto Attachment em formato JSON válido.
11. THE AttachmentParser SHALL parsear uma string JSON válida em um objeto Attachment estruturado.
12. FOR ALL objetos Attachment válidos, serializar para JSON e parsear de volta SHALL produzir objetos Attachment equivalentes ao original (propriedade round-trip).

---

### Requisito 4: RouteDomain e Roteamento por Longest Prefix Match

**User Story:** Como um tenant da plataforma, eu quero configurar tabelas de rota com regras de encaminhamento por prefixo, para que eu possa controlar a topologia de conectividade entre sub-redes, gateways e domínios externos.

#### Critérios de Aceitação

1. THE RouteDomain SHALL conter uma lista ordenável de RouteEntries, cada uma composta por (destinationCidr, NextHopIntent).
2. WHEN um pacote precisa ser roteado, THE RouteDomain SHALL selecionar a RouteEntry com o prefixo mais específico (longest prefix match) que corresponde ao endereço de destino.
3. THE VpcService SHALL impedir remoção ou modificação da rota LOCAL padrão que cobre o CIDR da VirtualNetwork.
4. THE VpcService SHALL suportar os seguintes tipos de NextHopIntent: LOCAL (tráfego intra-VPC), GATEWAY (egress para rede externa), PEERING (inter-VPC) e BLACKHOLE (descarte explícito).
5. WHEN uma RouteEntry é adicionada com destinationCidr que conflita com uma rota existente de mesmo prefixo exato, THE VpcService SHALL substituir a rota anterior pela nova.
6. THE VpcService SHALL permitir associar um RouteDomain a múltiplas Subnets, mas cada Subnet deve ter exatamente um RouteDomain efetivo.
7. WHEN uma Subnet é reassociada a um RouteDomain diferente, THE VpcService SHALL notificar o ControlPlane para recompilar o estado derivado das bordas afetadas.
8. THE RouteDomainSerializer SHALL serializar um objeto RouteDomain (incluindo todas as RouteEntries) em formato JSON válido.
9. THE RouteDomainParser SHALL parsear uma string JSON válida em um objeto RouteDomain estruturado.
10. FOR ALL objetos RouteDomain válidos, serializar para JSON e parsear de volta SHALL produzir objetos RouteDomain equivalentes ao original (propriedade round-trip).
11. FOR ALL conjuntos de RouteEntries em um RouteDomain, a seleção por LPM SHALL ser determinística: dado o mesmo destino e o mesmo conjunto de rotas, o resultado é sempre a mesma RouteEntry.

---

### Requisito 5: Security Groups — Política Stateful por Attachment

**User Story:** Como um tenant da plataforma, eu quero definir regras de firewall stateful associadas às minhas interfaces de rede, para que eu possa controlar o tráfego de ingress e egress por protocolo, porta e origem/destino com rastreamento automático de conexão.

#### Critérios de Aceitação

1. THE SecurityGroup SHALL definir regras de ingress e egress compostas por (protocolo, portRangeStart, portRangeEnd, cidrBlock, action).
2. WHEN um pacote de ingress corresponde a uma regra ALLOW de um SecurityGroup associado ao Attachment de destino, THE SecurityGroupEvaluator SHALL permitir o pacote e criar uma ConntrackEntry para o fluxo.
3. WHEN um pacote de egress corresponde a uma regra ALLOW de um SecurityGroup associado ao Attachment de origem, THE SecurityGroupEvaluator SHALL permitir o pacote e criar uma ConntrackEntry para o fluxo.
4. WHEN um pacote de retorno corresponde a uma ConntrackEntry existente (fluxo já estabelecido), THE SecurityGroupEvaluator SHALL permitir o pacote independentemente das regras explícitas de ingress/egress (comportamento stateful).
5. IF um pacote não corresponde a nenhuma regra ALLOW e não possui ConntrackEntry associada, THEN THE SecurityGroupEvaluator SHALL negar o pacote (deny implícito).
6. THE VpcService SHALL suportar associação de múltiplos SecurityGroups a um único Attachment; as regras de todos os grupos associados são avaliadas como união (OR lógico para ALLOW).
7. THE SecurityGroupEvaluator SHALL utilizar o padrão Strategy (GoF) para permitir troca do algoritmo de avaliação de regras.
8. THE SecurityGroupSerializer SHALL serializar um objeto SecurityGroup (incluindo todas as regras) em formato JSON válido.
9. THE SecurityGroupParser SHALL parsear uma string JSON válida em um objeto SecurityGroup estruturado.
10. FOR ALL objetos SecurityGroup válidos, serializar para JSON e parsear de volta SHALL produzir objetos SecurityGroup equivalentes ao original (propriedade round-trip).

---

### Requisito 6: Network ACLs — Política Stateless por Subnet

**User Story:** Como um tenant da plataforma, eu quero definir listas de controle de acesso stateless no perímetro das minhas sub-redes, para que eu tenha uma camada adicional de segurança com regras explícitas de ALLOW/DENY avaliadas por prioridade.

#### Critérios de Aceitação

1. THE NetworkAcl SHALL conter regras numeradas (NetworkAclRule) com campos: ruleNumber, direction (INGRESS/EGRESS), protocol, portRangeStart, portRangeEnd, cidrBlock e action (ALLOW/DENY).
2. WHEN um pacote cruza o perímetro de uma Subnet, THE NetworkAclEvaluator SHALL avaliar as regras na direção correspondente (INGRESS ou EGRESS) em ordem crescente de ruleNumber, parando na primeira correspondência.
3. IF nenhuma regra corresponde ao pacote, THEN THE NetworkAclEvaluator SHALL negar o pacote (deny implícito via regra catch-all de número máximo).
4. THE NetworkAcl padrão criada com a VirtualNetwork SHALL conter regras que permitem todo tráfego de ingress e egress (ALLOW ALL).
5. THE VpcService SHALL suportar associação de uma NetworkAcl a múltiplas Subnets, mas cada Subnet deve ter exatamente uma NetworkAcl efetiva.
6. THE NetworkAclEvaluator SHALL ser stateless: cada pacote é avaliado independentemente, sem rastreamento de conexão.
7. THE NetworkAclSerializer SHALL serializar um objeto NetworkAcl (incluindo todas as regras) em formato JSON válido.
8. THE NetworkAclParser SHALL parsear uma string JSON válida em um objeto NetworkAcl estruturado.
9. FOR ALL objetos NetworkAcl válidos, serializar para JSON e parsear de volta SHALL produzir objetos NetworkAcl equivalentes ao original (propriedade round-trip).

---

### Requisito 7: MappingService — Resolução de Adjacência para Overlay

**User Story:** Como o Control Plane da plataforma, eu quero um serviço de resolução que traduza endpoints lógicos em localizações concretas no overlay, para que o Data Plane possa encaminhar pacotes sem flooding e sem depender de broadcast.

#### Critérios de Aceitação

1. THE MappingService SHALL manter um mapeamento de (VNI, IP privado do Attachment) para localização concreta (hostId/VTEP endpoint).
2. WHEN um Attachment é criado ou migrado, THE MappingService SHALL atualizar o mapeamento correspondente.
3. WHEN um Attachment é removido, THE MappingService SHALL remover o mapeamento correspondente.
4. WHEN o Data Plane precisa resolver o destino concreto de um pacote intra-VPC, THE MappingService SHALL retornar a localização do host que hospeda o Attachment de destino.
5. IF o MappingService não encontra mapeamento para o par (VNI, IP destino), THEN THE MappingService SHALL retornar indicação de destino desconhecido, permitindo que o Data Plane descarte o pacote.
6. THE MappingService SHALL utilizar o padrão Observer (GoF) para notificar bordas do Data Plane sobre mudanças de mapeamento.
7. THE MappingService SHALL suportar lookup em O(1) via estrutura hash indexada por (VNI, IP).

---

### Requisito 8: RuleCompiler — Compilação de Estado Derivado (Visitor Pattern)

**User Story:** Como o Control Plane da plataforma, eu quero um compilador que transforme o estado declarativo (route tables, Security Groups, Network ACLs) em estado derivado otimizado, para que o Data Plane consuma artefatos prontos para decisão sem resolver lógica de alto nível a cada pacote.

#### Critérios de Aceitação

1. THE RuleCompiler SHALL utilizar o padrão Visitor (GoF) para percorrer a árvore de entidades declarativas (VirtualNetwork, Subnet, RouteDomain, SecurityGroup, NetworkAcl) e produzir estado derivado por Attachment.
2. WHEN o estado declarativo de um RouteDomain é alterado, THE RuleCompiler SHALL recompilar apenas os Attachments nas Subnets associadas ao RouteDomain modificado (compilação incremental).
3. WHEN o estado declarativo de um SecurityGroup é alterado, THE RuleCompiler SHALL recompilar apenas os Attachments que referenciam o SecurityGroup modificado.
4. WHEN o estado declarativo de uma NetworkAcl é alterada, THE RuleCompiler SHALL recompilar apenas os Attachments nas Subnets associadas à NetworkAcl modificada.
5. THE RuleCompiler SHALL produzir um CompiledAttachmentState por Attachment, contendo: tabela de rotas resolvida (LPM-ready), regras de SecurityGroup expandidas, regras de NetworkAcl ordenadas e NetworkContext.
6. THE RuleCompiler SHALL garantir que o CompiledAttachmentState é imutável e versionado; o Data Plane consome versões completas, não mutações parciais.
7. THE RuleCompiler SHALL validar invariantes durante a compilação: toda Subnet tem exatamente um RouteDomain, todo Attachment tem pelo menos um SecurityGroup, toda Subnet tem exatamente uma NetworkAcl.

---

### Requisito 9: PacketPipeline — Processamento de Pacotes no Data Plane (Chain of Responsibility)

**User Story:** Como o Data Plane da plataforma, eu quero um pipeline de processamento de pacotes com etapas encadeadas, para que classificação, roteamento, enforcement de políticas e forwarding sejam aplicados em sequência determinística e extensível.

#### Critérios de Aceitação

1. THE PacketPipeline SHALL utilizar o padrão Chain of Responsibility (GoF) para encadear as seguintes etapas de processamento: Classification → NetworkAclEvaluation → Routing → SecurityGroupEvaluation → Forwarding.
2. WHEN um pacote entra no pipeline, THE ClassificationHandler SHALL identificar o Attachment de origem e derivar o NetworkContext (VNI + attachmentId) antes de qualquer outra decisão.
3. WHEN a etapa de Routing é executada, THE RoutingHandler SHALL consultar o RouteDomain compilado do Attachment de origem e selecionar o NextHopIntent via LPM.
4. WHEN a etapa de SecurityGroupEvaluation é executada, THE SecurityGroupHandler SHALL verificar as regras stateful do Attachment e o ConntrackEntry do fluxo.
5. WHEN a etapa de NetworkAclEvaluation é executada, THE NetworkAclHandler SHALL verificar as regras stateless da Subnet do Attachment.
6. IF qualquer etapa do pipeline rejeita o pacote (policy deny, rota BLACKHOLE, destino desconhecido), THEN THE PacketPipeline SHALL interromper o processamento e registrar o motivo da rejeição.
7. THE PacketPipeline SHALL suportar adição e remoção de handlers sem alterar os handlers existentes (Open/Closed Principle).
8. WHEN o primeiro pacote de um fluxo completa o pipeline com sucesso, THE DataPlane SHALL criar um FlowContext em cache indexado por 5-tuple e NetworkContext.
9. WHEN pacotes subsequentes do mesmo fluxo são recebidos, THE DataPlane SHALL consultar o FlowContext em cache para fast-path, evitando reavaliação completa do pipeline.
10. THE PacketContextSerializer SHALL serializar um objeto PacketContext (representação do pacote no pipeline) em formato JSON válido.
11. THE PacketContextParser SHALL parsear uma string JSON válida em um objeto PacketContext estruturado.
12. FOR ALL objetos PacketContext válidos, serializar para JSON e parsear de volta SHALL produzir objetos PacketContext equivalentes ao original (propriedade round-trip).

---

### Requisito 10: Integração com Módulo de Compute Existente

**User Story:** Como um desenvolvedor da plataforma, eu quero que o módulo VPC exponha interfaces claras para o módulo de compute, para que a criação de instâncias EC2-like consuma o VPC como serviço de rede sem acoplamento direto às estruturas internas.

#### Critérios de Aceitação

1. THE VpcModule SHALL expor uma interface NetworkProvider que o módulo de compute utiliza para operações de rede: createAttachment, releaseAttachment, attachToWorkload, detachFromWorkload.
2. WHEN o módulo de compute solicita criação de uma ENI primária via NetworkProvider, THE VpcModule SHALL criar um Attachment primário na Subnet especificada e retornar os dados de rede necessários (IP, MAC, SecurityGroups).
3. WHEN o módulo de compute solicita liberação de ENIs de uma instância via NetworkProvider, THE VpcModule SHALL desanexar e opcionalmente remover os Attachments associados.
4. THE NetworkProvider SHALL traduzir entre o modelo de domínio do VPC (Attachment, VirtualNetwork, Subnet) e o modelo esperado pelo compute (ENI, VPC record, Subnet record), atuando como Adapter (GoF).
5. THE VpcModule SHALL manter compatibilidade com os repositórios existentes do compute (VpcRepository, SubnetRepository, ENIRepository, SecurityGroupRepository) durante a fase de migração, delegando persistência ao novo modelo interno.
6. THE VpcModule SHALL emitir eventos de topologia (AttachmentCreated, AttachmentRemoved, SubnetChanged) via padrão Observer para que o módulo de compute e outros consumidores reajam a mudanças de rede.

---

### Requisito 11: Observabilidade e Flow Logging

**User Story:** Como um operador da plataforma, eu quero que o módulo VPC produza logs de fluxo e métricas de rede, para que eu possa auditar tráfego, diagnosticar problemas de conectividade e monitorar a saúde da rede virtual.

#### Critérios de Aceitação

1. THE VpcModule SHALL produzir FlowLogRecords para cada fluxo processado pelo PacketPipeline, contendo: NetworkContext, sourceIP, destinationIP, protocol, sourcePort, destinationPort, action (ACCEPT/REJECT), packetCount, byteCount e timestamp.
2. THE VpcModule SHALL suportar configuração de flow logging por VirtualNetwork, por Subnet ou por Attachment individual.
3. WHEN flow logging está habilitado para um escopo, THE PacketPipeline SHALL emitir FlowLogRecords para todos os fluxos que transitam por Attachments dentro desse escopo.
4. THE VpcModule SHALL integrar-se ao módulo de Observability existente (MetricsCollector, GoldenSignals) para expor métricas de rede: pacotes processados, pacotes rejeitados, latência do pipeline e taxa de cache hit do FlowContext.
5. THE FlowLogRecordSerializer SHALL serializar um objeto FlowLogRecord em formato JSON válido.
6. THE FlowLogRecordParser SHALL parsear uma string JSON válida em um objeto FlowLogRecord estruturado.
7. FOR ALL objetos FlowLogRecord válidos, serializar para JSON e parsear de volta SHALL produzir objetos FlowLogRecord equivalentes ao original (propriedade round-trip).
