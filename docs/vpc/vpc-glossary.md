# Glossário Técnico — Módulo VPC

> Termos organizados em categorias e, dentro de cada categoria, em ordem alfabética.
> Referências cruzadas indicadas como **Ver também**.
> Escrito em Português (pt-BR).

---

## Termos de Rede e Infraestrutura

### AZ (Availability Zone)

Zona de disponibilidade — uma localização física isolada dentro de uma região de data center.
No módulo VPC, cada `Subnet` é vinculada a uma AZ no momento da criação (`azId`), garantindo
que os recursos alocados nela residam fisicamente naquela zona. Isso permite que o tenant
projete topologias tolerantes a falhas distribuindo subnets em AZs distintas.

**Ver também:** ENI, Subnet.

---

### CIDR (Classless Inter-Domain Routing)

Notação para representar blocos de endereços IP na forma `endereço/prefixo`
(ex.: `10.0.0.0/16`). O prefixo indica quantos bits são fixos (a parte de rede); os bits
restantes identificam hosts individuais. No módulo VPC, o `CidrBlock` é um value object
imutável que valida e encapsula essa notação, aceitando apenas blocos RFC 1918 com prefixo
entre `/16` e `/28`.

**Ver também:** LPM, RFC 1918.

---

### Conntrack (Connection Tracking)

Mecanismo de rastreamento de conexões que permite ao firewall lembrar o estado de fluxos
ativos. No módulo VPC, a `ConntrackTable` armazena entradas indexadas pelo 5-tuple + VNI;
quando um pacote de retorno chega, o `DefaultSGEvaluator` consulta a tabela e o permite
automaticamente sem precisar de uma regra explícita de egress. Isso é o que torna os
Security Groups **stateful**.

**Ver também:** 5-tuple, SecurityGroup, DefaultSGEvaluator.

---

### ENI (Elastic Network Interface)

Interface de rede elástica — o contrato de dados que o módulo de compute (`com.mycloud.compute`)
usa para representar uma interface de rede anexada a uma instância. O `VpcNetworkProvider`
(padrão Adapter) traduz o `Attachment` rico do módulo VPC para o `ENI` simples do compute,
desacoplando os dois módulos.

**Ver também:** Attachment, Adapter (padrão GoF).

---

### LPM (Longest Prefix Match)

Algoritmo de roteamento que, dado um endereço IP de destino, seleciona a rota cujo prefixo
CIDR é o mais específico (mais longo) dentre todas as rotas que cobrem aquele endereço.
Por exemplo, para o destino `10.0.1.5`, a rota `10.0.1.0/24` vence sobre `10.0.0.0/16`
porque `/24 > /16`. No módulo VPC, a `CompiledRouteTable` pré-ordena as rotas por prefixo
decrescente e o método `longestPrefixMatch` percorre a lista retornando a primeira
correspondência.

**Ver também:** CIDR, CompiledRouteTable, RoutingHandler.

---

### Overlay Network

Rede virtual construída sobre uma rede física subjacente (underlay). Os pacotes dos tenants
são encapsulados em pacotes da rede física, permitindo que múltiplas redes lógicas isoladas
coexistam sobre a mesma infraestrutura. No módulo VPC, o overlay é implementado via VXLAN,
onde cada tenant possui seu próprio namespace identificado pelo VNI.

**Ver também:** VXLAN, VNI, VTEP.

---

### RFC 1918

Documento da IETF que define os blocos de endereços IP reservados para uso privado
(não roteáveis na internet pública): `10.0.0.0/8`, `172.16.0.0/12` e `192.168.0.0/16`.
O `CidrBlock` do módulo VPC valida que todo bloco fornecido pertence a um desses ranges,
impedindo que tenants usem endereços públicos em suas redes privadas.

**Ver também:** CIDR, CidrBlock.

---

### 5-tuple

Conjunto de cinco campos que identifica unicamente um fluxo de rede: endereço IP de origem,
endereço IP de destino, protocolo (TCP/UDP/ICMP), porta de origem e porta de destino.
No módulo VPC, o 5-tuple é combinado com o VNI para formar a chave da `ConntrackTable`
(`"vni:srcIp:dstIp:proto:srcPort:dstPort"`), garantindo unicidade global entre tenants.

**Ver também:** Conntrack, VNI, FlowContext.

---

### VTEP (VXLAN Tunnel Endpoint)

Ponto de terminação do túnel VXLAN — o componente responsável por encapsular pacotes do
tenant em frames UDP/IP da rede física (encap) e desencapsular frames recebidos de volta
para pacotes do tenant (decap). Cada host físico que executa workloads de tenants possui
um VTEP. O `ForwardingHandler` resolve o VTEP de destino consultando o `MappingService`.

**Ver também:** VXLAN, MappingService, ForwardingHandler.

---

### VXLAN (Virtual Extensible LAN)

Protocolo de encapsulamento de rede (RFC 7348) que estende redes Layer 2 sobre redes Layer 3
usando UDP como transporte. Cada frame Ethernet do tenant é encapsulado em um pacote UDP
com um cabeçalho VXLAN contendo o VNI de 24 bits. Isso permite até ~16 milhões de redes
virtuais isoladas sobre a mesma infraestrutura física.

**Ver também:** VNI, VTEP, Overlay Network.

---

### VNI (VXLAN Network Identifier)

Identificador numérico de 24 bits (valores de 1 a 16.777.215) que distingue redes virtuais
de tenants distintos no overlay VXLAN. É o equivalente ao "número do apartamento" na
analogia do prédio: dois tenants podem usar o mesmo bloco CIDR `10.0.0.0/16` sem conflito
porque o VNI os separa em namespaces distintos. No módulo VPC, o VNI é alocado atomicamente
pelo `VpcService` usando um `LockManager` para evitar condições de corrida.

**Ver também:** VXLAN, NetworkContext, LockManager.

---

## Termos do Sistema

### CompiledAttachmentState

Snapshot imutável e versionado do estado derivado de um `Attachment`, produzido pelo
`RuleCompiler` (padrão Visitor). Contém a `CompiledRouteTable`, as regras de Security Group
compiladas e as regras de NACL compiladas — tudo o que o Data Plane precisa para processar
pacotes daquele Attachment sem consultar o estado declarativo. A imutabilidade garante
thread-safety: o Data Plane consome versões completas sem locks.

**Ver também:** RuleCompiler, Visitor (padrão GoF), Control Plane.

---

### Control Plane

Plano de compilação — responsável por transformar o estado declarativo (Intent Plane) em
estado derivado otimizado para o Data Plane. No módulo VPC, o Control Plane é composto
pelo `RuleCompiler` (que usa o padrão Visitor para compilar regras) e pelo `MappingService`
(que mantém o mapeamento lógico→físico dos Attachments). Analogia: a cozinha do restaurante
que transforma o pedido do cliente em um prato pronto para ser servido.

**Ver também:** Intent Plane, Data Plane, RuleCompiler, MappingService.

---

### Data Plane

Plano de execução — responsável por processar pacotes em tempo real usando o estado derivado
já compilado pelo Control Plane. No módulo VPC, o Data Plane é implementado pelo
`PacketPipeline` (padrão Chain of Responsibility) com seus cinco handlers. Opera sem
consultar o banco de dados ou o estado declarativo, garantindo baixa latência. Analogia:
o garçom que entrega o prato ao cliente.

**Ver também:** Control Plane, Intent Plane, PacketPipeline, Chain of Responsibility (padrão GoF).

---

### FlowContext

Record imutável que representa o contexto de um fluxo ativo no `FlowCache`. Contém o
`CompiledAttachmentState` resolvido, o `NextHop` determinado pelo `RoutingHandler` e a
decisão de `FlowAction` (ALLOW/REJECT). Quando um pacote subsequente do mesmo fluxo
(mesmo 5-tuple + VNI) chega, o pipeline consulta o cache e aplica o `FlowContext` diretamente,
evitando a reavaliação completa da cadeia (fast-path).

**Ver também:** 5-tuple, FlowCache, PacketPipeline, NetworkContext.

---

### FlowLogRecord

Registro de observabilidade emitido pelo `FlowLogger` para cada pacote processado pelo
pipeline (quando o flow logging está habilitado). Captura: timestamp, VNI, 5-tuple,
`FlowAction` (ALLOW/REJECT), handler que tomou a decisão e latência de processamento.
Pode ser habilitado por escopo: `VirtualNetwork`, `Subnet` ou `Attachment` individual.

**Ver também:** FlowLogger, PacketPipeline, Data Plane.

---

### Intent Plane

Plano declarativo — onde o tenant expressa o que quer: topologia de rede, políticas de
segurança, regras de roteamento. No módulo VPC, o Intent Plane é a fachada `VpcService`
(padrão Facade), que expõe operações como `createVirtualNetwork`, `createSubnet` e
`createAttachment`. O estado declarativo é armazenado nos repositórios e serve como
fonte da verdade para o Control Plane. Analogia: o cardápio e o pedido do cliente no
restaurante.

**Ver também:** Control Plane, Data Plane, VpcService, Facade (padrão GoF).

---

### MappingEntry

Entrada no `MappingService` que associa um endereço lógico `(VNI, privateIp)` a uma
localização física `(hostIp, vtepPort)`. A chave de lookup é a string `"vni:privateIp"`,
garantindo unicidade global entre tenants. O `ForwardingHandler` consulta o `MappingService`
para resolver o VTEP de destino antes de encaminhar o pacote.

**Ver também:** MappingService, VTEP, ForwardingHandler, Observer (padrão GoF).

---

### NetworkContext

Par `(VNI, attachmentId)` que serve como "chave de identidade" de um fluxo no módulo VPC.
O `ClassificationHandler` deriva o `NetworkContext` a partir do `attachmentId` presente no
pacote recebido, e todos os handlers subsequentes o usam para consultar o estado correto
(rotas, regras de SG, NACL) do tenant correto.

**Ver também:** VNI, ClassificationHandler, FlowContext.

---

### PacketContext

Objeto mutável que carrega o estado de processamento de um pacote ao longo da cadeia de
handlers do `PacketPipeline`. Contém o pacote bruto, o `NetworkContext` derivado, o
`CompiledAttachmentState` resolvido, o `NextHop` determinado e a decisão final
(`FlowAction`). Cada handler lê e/ou escreve campos do `PacketContext` para comunicar
informações aos handlers seguintes.

**Ver também:** PacketPipeline, Chain of Responsibility (padrão GoF), FlowContext.

---

## Padrões GoF Utilizados

### Adapter

Padrão estrutural que converte a interface de uma classe em outra interface esperada pelo
cliente, permitindo que classes incompatíveis trabalhem juntas. No módulo VPC, o
`VpcNetworkProvider` implementa o padrão Adapter: traduz o `Attachment` (entidade rica do
módulo VPC) para o `ENI` (contrato simples do módulo compute), desacoplando os dois módulos.
Analogia: um adaptador de tomada que permite conectar um plugue europeu em uma tomada
brasileira.

**Ver também:** ENI, Attachment, VpcNetworkProvider.

---

### Chain of Responsibility

Padrão comportamental que encadeia objetos receptores e passa uma requisição ao longo da
cadeia até que um objeto a trate. No módulo VPC, o `PacketPipeline` implementa esse padrão:
cada `PipelineHandler` processa um aspecto do pacote e decide se passa para o próximo ou
rejeita. Analogia: a linha de segurança em um aeroporto, onde cada etapa (check-in,
documentos, raio-X) pode barrar o passageiro ou deixá-lo avançar.

**Ver também:** PacketPipeline, PipelineHandler, Data Plane.

---

### Facade

Padrão estrutural que fornece uma interface simplificada para um subsistema complexo.
No módulo VPC, o `VpcService` atua como fachada do Intent Plane: expõe operações de alto
nível (`createVirtualNetwork`, `createSubnet`, `createAttachment`) que internamente
coordenam múltiplos repositórios, o `LockManager`, o `RuleCompiler` e o `MappingService`.
O cliente não precisa conhecer esses detalhes internos.

**Ver também:** Intent Plane, VpcService.

---

### Observer

Padrão comportamental que define uma dependência um-para-muitos entre objetos: quando um
objeto muda de estado, todos os seus dependentes são notificados automaticamente. No módulo
VPC, o `MappingService` notifica `MappingObserver`s registrados quando um mapeamento é
criado ou removido. O `VpcService` também emite `TopologyEvent`s para notificar consumidores
(como o módulo compute) sobre mudanças na topologia.

**Ver também:** MappingService, MappingEntry, TopologyEvent.

---

### Strategy

Padrão comportamental que define uma família de algoritmos, encapsula cada um deles e os
torna intercambiáveis. No módulo VPC, a interface `SecurityGroupEvaluator` define o contrato
de avaliação de Security Groups; o `DefaultSGEvaluator` é a implementação padrão (stateful,
com conntrack). Implementações alternativas podem ser injetadas no `SecurityGroupHandler`
sem alterar o pipeline.

**Ver também:** SecurityGroupHandler, DefaultSGEvaluator, ConntrackTable.

---

### Visitor

Padrão comportamental que permite adicionar operações a uma hierarquia de objetos sem
modificar as classes existentes. No módulo VPC, o `RuleCompiler` implementa a interface
`IntentVisitor` e visita cada entidade do Intent Plane (`VirtualNetwork`, `Subnet`,
`RouteDomain`, `SecurityGroup`, `NetworkAcl`, `Attachment`) para compilar o
`CompiledAttachmentState`. Cada entidade implementa `accept(IntentVisitor)`, delegando
a operação ao visitor. Analogia: um inspetor sanitário que visita diferentes tipos de
estabelecimentos e aplica checklists específicos para cada tipo.

**Ver também:** RuleCompiler, CompiledAttachmentState, Control Plane.

---

*Glossário gerado como parte da documentação didática do módulo `com.mycloud.vpc`.*
*Para o contexto completo, consulte [`vpc-internals.md`](./vpc-internals.md) e
[`vpc-extension-guide.md`](./vpc-extension-guide.md).*
