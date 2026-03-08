# Design — VPC Network Virtualization

## Visão Geral

Este documento descreve o design técnico do módulo de **Virtualização de Rede VPC** (`com.mycloud.vpc`), um sistema que transforma intenção declarativa de topologia de rede em conectividade virtual isolada, roteável e protegida por políticas. O módulo implementa overlay networking com isolamento multi-tenant via VNI (VXLAN Network Identifier), roteamento por Longest Prefix Match, Security Groups stateful e Network ACLs stateless.

A arquitetura segue separação rigorosa em três planos:

- **Intent Plane** — armazena o estado declarativo desejado (VirtualNetworks, Subnets, Attachments, RouteDomains, SecurityGroups, NetworkAcls)
- **Control Plane** — compila estado derivado, resolve adjacência, valida invariantes e distribui artefatos para bordas
- **Data Plane** — classifica, roteia e aplica políticas a pacotes usando estado derivado já compilado

### Decisões de Design Chave

1. **Novo módulo `com.mycloud.vpc`**: Substitui os records simples em `com.mycloud.compute.network` (VPC, Subnet, ENI, SecurityGroup, SecurityGroupRule). O módulo de compute passa a ser consumidor via interface `NetworkProvider` (Adapter pattern).

2. **Três planos separados**: Intent Plane (estado canônico), Control Plane (compilação e resolução), Data Plane (execução). Estado derivado (`CompiledAttachmentState`) é a ponte entre Control e Data Plane.

3. **VNI como boundary de isolamento**: Cada VirtualNetwork recebe um VNI único de 24 bits. Dois tenants podem usar CIDRs sobrepostos porque o VNI distingue os namespaces.

4. **Compilação incremental via Visitor**: O `RuleCompiler` (Visitor pattern) percorre entidades declarativas e produz `CompiledAttachmentState` imutável e versionado. Recompilação é escopo-limitada ao delta de mudança.

5. **PacketPipeline extensível**: Chain of Responsibility com handlers: Classification → NACL → Routing → SecurityGroup → Forwarding. Suporta adição/remoção de handlers sem alterar existentes.

6. **FlowContext cache**: Primeiro pacote de um fluxo percorre o pipeline completo; pacotes subsequentes usam fast-path via cache indexado por 5-tuple + NetworkContext.

7. **MappingService com Observer**: Resolve endpoints lógicos em localizações concretas (host/VTEP). Notifica bordas sobre mudanças de mapeamento.

8. **Serialização round-trip**: Todas as entidades possuem Serializer/Parser JSON com propriedade round-trip garantida.

### Padrões GoF Aplicados

| Padrão | Componente | Propósito |
|--------|-----------|-----------|
| **Chain of Responsibility** | PacketPipeline | Encadeia handlers de processamento de pacotes |
| **Visitor** | RuleCompiler | Percorre árvore de entidades declarativas para compilar estado derivado |
| **Observer** | MappingService, TopologyEvents | Notifica bordas sobre mudanças de mapeamento e topologia |
| **Strategy** | SecurityGroupEvaluator | Permite troca do algoritmo de avaliação de regras |
| **Adapter** | NetworkProvider | Traduz entre modelo VPC e modelo compute |
| **Builder** | VirtualNetworkBuilder, AttachmentBuilder | Construção validada de entidades complexas |

### Integração com Infraestrutura Existente

- **IAM** (`com.mycloud.core.identity`, `com.mycloud.security`) — URNs no formato `URN(orgId, accountId, "vpc:virtual-network", vnId)`, autorização via PEP/PDP
- **Service Discovery** (`com.mycloud.discovery`) — Registro de VpcService como serviço descobrível
- **Observability** (`com.mycloud.observability`) — Métricas de rede via MetricsCollector (pacotes processados, rejeitados, latência do pipeline, cache hit rate)
- **Distributed Locks** (`com.mycloud.lock`) — Alocação atômica de VNI e IP addresses

---

## Arquitetura

### Diagrama de Componentes de Alto Nível

```mermaid
graph TB
    subgraph "Consumidores"
        COMPUTE[Compute Module<br/>com.mycloud.compute]
        CLI[CLI / SDK]
    end

    subgraph "Intent Plane (com.mycloud.vpc.intent)"
        VPCSVC[VpcService<br/>Fachada do Intent Plane]
        VN_REPO[VirtualNetworkRepository]
        SUB_REPO[SubnetRepository]
        ATT_REPO[AttachmentRepository]
        RD_REPO[RouteDomainRepository]
        SG_REPO[SecurityGroupRepository]
        NACL_REPO[NetworkAclRepository]
    end

    subgraph "Control Plane (com.mycloud.vpc.control)"
        RC[RuleCompiler<br/>Visitor Pattern]
        MS[MappingService<br/>Observer Pattern]
        CAS_REPO[CompiledStateRepository]
    end

    subgraph "Data Plane (com.mycloud.vpc.data)"
        PP[PacketPipeline<br/>Chain of Responsibility]
        CLASS_H[ClassificationHandler]
        NACL_H[NetworkAclHandler]
        ROUTE_H[RoutingHandler]
        SG_H[SecurityGroupHandler<br/>Strategy Pattern]
        FWD_H[ForwardingHandler]
        FC[FlowContext Cache]
        CT[ConntrackTable]
        FL[FlowLogger]
    end

    subgraph "Integração"
        NP[NetworkProvider<br/>Adapter Pattern]
    end

    subgraph "Infraestrutura Existente"
        IAM[IAM / PEP<br/>com.mycloud.security]
        OBS[MetricsCollector<br/>com.mycloud.observability]
        LOCK[LockManager<br/>com.mycloud.lock]
        SD[ServiceRegistry<br/>com.mycloud.discovery]
    end

    CLI --> VPCSVC
    COMPUTE --> NP
    NP --> VPCSVC

    VPCSVC --> VN_REPO
    VPCSVC --> SUB_REPO
    VPCSVC --> ATT_REPO
    VPCSVC --> RD_REPO
    VPCSVC --> SG_REPO
    VPCSVC --> NACL_REPO

    VPCSVC --> RC
    RC --> CAS_REPO
    RC --> MS
    MS --> PP

    PP --> CLASS_H --> NACL_H --> ROUTE_H --> SG_H --> FWD_H
    SG_H --> CT
    PP --> FC
    PP --> FL

    VPCSVC --> IAM
    VPCSVC --> LOCK
    PP --> OBS
    VPCSVC --> SD
```

### Fluxo End-to-End: Criação de VirtualNetwork e Primeiro Pacote

```mermaid
sequenceDiagram
    participant T as Tenant
    participant VS as VpcService
    participant RC as RuleCompiler
    participant MS as MappingService
    participant PP as PacketPipeline
    participant FC as FlowCache

    Note over T,FC: Fase 1 — Intent Plane (Criação de Topologia)
    T->>VS: createVirtualNetwork(cidr)
    VS->>VS: Validar CIDR RFC 1918, alocar VNI
    VS->>VS: Criar RouteDomain padrão (rota LOCAL)
    VS->>VS: Criar SecurityGroup padrão + NetworkAcl padrão
    VS-->>T: VirtualNetwork criada

    T->>VS: createSubnet(vnId, cidr, az)
    VS->>VS: Validar CIDR ⊂ VN CIDR, sem overlap
    VS-->>T: Subnet criada

    T->>VS: createAttachment(subnetId, sgIds)
    VS->>VS: Alocar IP, gerar MAC
    VS->>MS: registerMapping(vni, ip, hostId)
    VS->>RC: compile(attachment)

    Note over T,FC: Fase 2 — Control Plane (Compilação)
    RC->>RC: Visit VirtualNetwork → Subnet → RouteDomain → SG → NACL
    RC->>RC: Produzir CompiledAttachmentState (imutável, versionado)
    RC->>MS: Notificar bordas (Observer)

    Note over T,FC: Fase 3 — Data Plane (Processamento de Pacote)
    T->>PP: processPacket(packet)
    PP->>FC: lookup(5-tuple, networkContext)
    FC-->>PP: cache miss
    PP->>PP: Classification → NACL → Routing(LPM) → SG(stateful) → Forwarding
    PP->>FC: cacheFlow(5-tuple, networkContext, decision)
    PP-->>T: Pacote encaminhado

    T->>PP: processPacket(nextPacket, same flow)
    PP->>FC: lookup(5-tuple, networkContext)
    FC-->>PP: cache hit → fast-path
    PP-->>T: Pacote encaminhado (fast-path)
```

### Estrutura de Pacotes

```
com.mycloud.vpc
├── intent/                           # Intent Plane — estado declarativo
│   ├── VpcService.java               # Fachada principal
│   ├── VirtualNetwork.java           # Domínio de rede isolado
│   ├── Subnet.java                   # Partição topológica
│   ├── Attachment.java               # Interface lógica de rede (ENI)
│   ├── RouteDomain.java              # Tabela de rotas
│   ├── RouteEntry.java               # Entrada de rota (cidr → NextHopIntent)
│   ├── NextHopIntent.java            # Destino lógico de rota
│   ├── NextHopType.java              # Enum: LOCAL, GATEWAY, PEERING, BLACKHOLE
│   ├── SecurityGroup.java            # Política stateful por Attachment
│   ├── SecurityGroupRule.java        # Regra de ingress/egress
│   ├── NetworkAcl.java               # Política stateless por Subnet
│   ├── NetworkAclRule.java           # Regra numerada ALLOW/DENY
│   ├── RuleDirection.java            # Enum: INGRESS, EGRESS
│   ├── RuleAction.java               # Enum: ALLOW, DENY
│   ├── NetworkContext.java           # Chave composta (VNI + attachmentId)
│   └── CidrBlock.java               # Value object para CIDR com validação
├── control/                          # Control Plane — compilação e resolução
│   ├── RuleCompiler.java             # Visitor pattern
│   ├── IntentVisitor.java            # Interface Visitor
│   ├── IntentElement.java            # Interface Element (accept)
│   ├── CompiledAttachmentState.java  # Estado derivado imutável
│   ├── CompiledRouteTable.java       # Tabela LPM-ready
│   ├── MappingService.java           # Resolução de adjacência
│   ├── MappingEntry.java             # (VNI, IP) → hostId
│   ├── MappingObserver.java          # Observer para mudanças de mapeamento
│   └── TopologyEvent.java            # Eventos de topologia
├── data/                             # Data Plane — processamento de pacotes
│   ├── PacketPipeline.java           # Chain of Responsibility
│   ├── PipelineHandler.java          # Interface Handler
│   ├── PacketContext.java            # Contexto do pacote no pipeline
│   ├── ClassificationHandler.java    # Identifica Attachment e NetworkContext
│   ├── NetworkAclHandler.java        # Avalia NACL stateless
│   ├── RoutingHandler.java           # LPM routing
│   ├── SecurityGroupHandler.java     # Avalia SG stateful
│   ├── ForwardingHandler.java        # Encaminhamento final
│   ├── SecurityGroupEvaluator.java   # Interface Strategy
│   ├── DefaultSGEvaluator.java       # Implementação padrão
│   ├── FlowContext.java              # Cache de fluxo (5-tuple)
│   ├── ConntrackEntry.java           # Rastreamento de conexão stateful
│   ├── ConntrackTable.java           # Tabela de conntrack
│   ├── FlowAction.java              # Enum: ACCEPT, REJECT
│   ├── FlowLogRecord.java           # Registro de log de fluxo
│   └── FlowLogger.java              # Emissor de flow logs
├── integration/                      # Integração com compute
│   └── NetworkProvider.java          # Adapter pattern
├── repository/                       # Repositórios (InMemory)
│   ├── VirtualNetworkRepository.java
│   ├── InMemoryVirtualNetworkRepository.java
│   ├── SubnetRepository.java
│   ├── InMemorySubnetRepository.java
│   ├── AttachmentRepository.java
│   ├── InMemoryAttachmentRepository.java
│   ├── RouteDomainRepository.java
│   ├── InMemoryRouteDomainRepository.java
│   ├── SecurityGroupRepository.java
│   ├── InMemorySecurityGroupRepository.java
│   ├── NetworkAclRepository.java
│   ├── InMemoryNetworkAclRepository.java
│   ├── CompiledStateRepository.java
│   └── InMemoryCompiledStateRepository.java
└── serialization/                    # Serialização JSON
    ├── VirtualNetworkSerializer.java
    ├── VirtualNetworkParser.java
    ├── SubnetSerializer.java
    ├── SubnetParser.java
    ├── AttachmentSerializer.java
    ├── AttachmentParser.java
    ├── RouteDomainSerializer.java
    ├── RouteDomainParser.java
    ├── SecurityGroupSerializer.java
    ├── SecurityGroupParser.java
    ├── NetworkAclSerializer.java
    ├── NetworkAclParser.java
    ├── PacketContextSerializer.java
    ├── PacketContextParser.java
    ├── FlowLogRecordSerializer.java
    └── FlowLogRecordParser.java
```

---

## Componentes e Interfaces

### Intent Plane

#### 1. CidrBlock (Value Object)

```java
package com.mycloud.vpc.intent;

/**
 * Value object imutável para blocos CIDR com validação embutida.
 * Encapsula parsing, validação RFC 1918 e operações de contenção/overlap.
 */
public record CidrBlock(String cidr, int networkAddress, int prefixLength) {

    /** Cria CidrBlock a partir de notação CIDR (ex: "10.0.0.0/16"). */
    public static CidrBlock parse(String cidr) { /* valida formato, extrai network e prefix */ }

    /** Verifica se este CIDR está contido dentro de outro. */
    public boolean isContainedIn(CidrBlock parent) { /* ... */ }

    /** Verifica se este CIDR sobrepõe outro. */
    public boolean overlaps(CidrBlock other) { /* ... */ }

    /** Verifica se pertence aos ranges RFC 1918. */
    public boolean isRfc1918() { /* ... */ }

    /** Verifica se o prefixo está entre /16 e /28. */
    public boolean hasValidPrefixLength() { /* ... */ }

    /** Verifica se um IP (int) está contido neste CIDR. */
    public boolean containsIp(int ipAddress) { /* ... */ }

    /** Retorna o número total de endereços no bloco. */
    public int totalAddresses() { /* ... */ }

    /** Retorna o endereço de broadcast (último endereço). */
    public int broadcastAddress() { /* ... */ }
}
```

#### 2. VirtualNetwork (Entidade de Domínio)

```java
package com.mycloud.vpc.intent;

/**
 * Domínio de rede virtual isolado por tenant.
 * Boundary de tenancy identificado por VNI único.
 */
public record VirtualNetwork(
    String virtualNetworkId,
    String accountId,
    int vni,                          // VXLAN Network Identifier (24-bit, 1–16777215)
    CidrBlock cidrBlock,
    String defaultRouteDomainId,
    String defaultSecurityGroupId,
    String defaultNetworkAclId,
    String region,
    long createdAt
) {}
```

#### 3. Subnet (Entidade de Domínio)

```java
package com.mycloud.vpc.intent;

/**
 * Partição topológica dentro de uma VirtualNetwork.
 * Domínio de reachability local associado a uma AZ e um RouteDomain.
 */
public record Subnet(
    String subnetId,
    String virtualNetworkId,
    CidrBlock cidrBlock,
    String availabilityZone,
    String routeDomainId,
    String networkAclId,
    long createdAt
) {}
```

#### 4. Attachment (Entidade de Domínio)

```java
package com.mycloud.vpc.intent;

import java.util.List;

/**
 * Interface lógica de rede (equivalente a ENI).
 * Unidade atômica de identidade de rede com IP, MAC e Security Groups.
 */
public record Attachment(
    String attachmentId,
    String subnetId,
    String virtualNetworkId,
    String availabilityZone,
    String privateIpAddress,
    String macAddress,
    List<String> securityGroupIds,
    boolean isPrimary,
    String workloadId,                // nullable — pode existir sem workload
    long createdAt
) {}
```

#### 5. RouteDomain e RouteEntry

```java
package com.mycloud.vpc.intent;

import java.util.List;

/**
 * Tabela de decisão topológica com rotas avaliadas por Longest Prefix Match.
 */
public record RouteDomain(
    String routeDomainId,
    String virtualNetworkId,
    List<RouteEntry> routes,
    boolean isDefault,
    long createdAt
) {}

/**
 * Entrada individual de rota: destino CIDR → NextHopIntent.
 */
public record RouteEntry(
    CidrBlock destinationCidr,
    NextHopIntent nextHop
) {}

/**
 * Destino lógico de uma rota, desacoplado do transporte concreto.
 */
public record NextHopIntent(
    NextHopType type,
    String targetId                   // nullable para LOCAL e BLACKHOLE
) {}

public enum NextHopType {
    LOCAL,
    GATEWAY,
    PEERING,
    BLACKHOLE
}
```

#### 6. SecurityGroup e SecurityGroupRule

```java
package com.mycloud.vpc.intent;

import java.util.List;

/**
 * Política stateful de firewall associada a Attachments.
 * Regras de ingress e egress; deny implícito.
 */
public record SecurityGroup(
    String securityGroupId,
    String virtualNetworkId,
    String groupName,
    String description,
    List<SecurityGroupRule> ingressRules,
    List<SecurityGroupRule> egressRules,
    boolean isDefault,
    long createdAt
) {}

/**
 * Regra individual de SecurityGroup.
 */
public record SecurityGroupRule(
    String ruleId,
    String protocol,              // "tcp", "udp", "icmp", "-1" (all)
    int portRangeStart,
    int portRangeEnd,
    CidrBlock cidrBlock,
    RuleAction action
) {}
```

#### 7. NetworkAcl e NetworkAclRule

```java
package com.mycloud.vpc.intent;

import java.util.List;

/**
 * Política stateless de perímetro associada a Subnets.
 * Regras numeradas avaliadas em ordem crescente de ruleNumber.
 */
public record NetworkAcl(
    String networkAclId,
    String virtualNetworkId,
    List<NetworkAclRule> ingressRules,
    List<NetworkAclRule> egressRules,
    boolean isDefault,
    long createdAt
) {}

/**
 * Regra individual de NetworkAcl com prioridade numérica.
 */
public record NetworkAclRule(
    int ruleNumber,
    RuleDirection direction,
    String protocol,
    int portRangeStart,
    int portRangeEnd,
    CidrBlock cidrBlock,
    RuleAction action
) {}

public enum RuleDirection { INGRESS, EGRESS }
public enum RuleAction { ALLOW, DENY }
```

#### 8. NetworkContext (Value Object)

```java
package com.mycloud.vpc.intent;

/**
 * Chave composta que identifica univocamente o domínio lógico de um fluxo.
 * Toda decisão de forwarding e policy é escopada a um NetworkContext.
 */
public record NetworkContext(
    int vni,
    String attachmentId
) {}
```

#### 9. VpcService (Fachada do Intent Plane)

```java
package com.mycloud.vpc.intent;

/**
 * Fachada principal do Intent Plane.
 * Coordena criação, validação e exclusão de entidades de topologia.
 * Delega compilação ao RuleCompiler e resolução ao MappingService.
 */
public class VpcService {

    // --- VirtualNetwork ---
    public VirtualNetwork createVirtualNetwork(String accountId, String cidr, String region) { /* ... */ }
    public void deleteVirtualNetwork(String virtualNetworkId) { /* ... */ }

    // --- Subnet ---
    public Subnet createSubnet(String virtualNetworkId, String cidr, String az) { /* ... */ }
    public Subnet createSubnet(String virtualNetworkId, String cidr, String az,
                               String routeDomainId, String networkAclId) { /* ... */ }
    public void deleteSubnet(String subnetId) { /* ... */ }

    // --- Attachment ---
    public Attachment createAttachment(String subnetId, List<String> securityGroupIds,
                                       boolean isPrimary) { /* ... */ }
    public void deleteAttachment(String attachmentId) { /* ... */ }
    public Attachment attachToWorkload(String attachmentId, String workloadId) { /* ... */ }
    public Attachment detachFromWorkload(String attachmentId) { /* ... */ }

    // --- RouteDomain ---
    public RouteDomain createRouteDomain(String virtualNetworkId) { /* ... */ }
    public void addRoute(String routeDomainId, String destinationCidr, NextHopIntent nextHop) { /* ... */ }
    public void removeRoute(String routeDomainId, String destinationCidr) { /* ... */ }
    public void associateSubnetToRouteDomain(String subnetId, String routeDomainId) { /* ... */ }

    // --- SecurityGroup ---
    public SecurityGroup createSecurityGroup(String virtualNetworkId, String name,
                                              String description) { /* ... */ }
    public void addSecurityGroupRule(String sgId, SecurityGroupRule rule,
                                      RuleDirection direction) { /* ... */ }

    // --- NetworkAcl ---
    public NetworkAcl createNetworkAcl(String virtualNetworkId) { /* ... */ }
    public void addNetworkAclRule(String naclId, NetworkAclRule rule) { /* ... */ }
    public void associateSubnetToNetworkAcl(String subnetId, String networkAclId) { /* ... */ }
}
```

### Control Plane

#### 10. IntentElement e IntentVisitor (Visitor Pattern — GoF)

```java
package com.mycloud.vpc.control;

/**
 * Interface Element do Visitor pattern.
 * Implementada por todas as entidades declarativas do Intent Plane.
 */
public interface IntentElement {
    void accept(IntentVisitor visitor);
}

/**
 * Interface Visitor (GoF) para percorrer a árvore de entidades declarativas.
 * O RuleCompiler implementa esta interface para produzir estado derivado.
 */
public interface IntentVisitor {
    void visit(VirtualNetwork vn);
    void visit(Subnet subnet);
    void visit(RouteDomain routeDomain);
    void visit(SecurityGroup sg);
    void visit(NetworkAcl nacl);
    void visit(Attachment attachment);
}
```

#### 11. RuleCompiler (Visitor Pattern — GoF)

```java
package com.mycloud.vpc.control;

/**
 * Compila estado declarativo em estado derivado otimizado para o Data Plane.
 * Utiliza Visitor pattern para percorrer entidades e produzir CompiledAttachmentState.
 *
 * Compilação incremental: recompila apenas Attachments afetados por mudanças.
 */
public class RuleCompiler implements IntentVisitor {

    /**
     * Compila estado derivado para um Attachment específico.
     * Percorre: VirtualNetwork → Subnet → RouteDomain → SecurityGroups → NetworkAcl
     * Produz CompiledAttachmentState imutável e versionado.
     */
    public CompiledAttachmentState compile(Attachment attachment) { /* ... */ }

    /**
     * Recompila todos os Attachments afetados por mudança em um RouteDomain.
     * Escopo: Attachments nas Subnets associadas ao RouteDomain modificado.
     */
    public List<CompiledAttachmentState> recompileForRouteDomain(String routeDomainId) { /* ... */ }

    /**
     * Recompila todos os Attachments afetados por mudança em um SecurityGroup.
     * Escopo: Attachments que referenciam o SecurityGroup modificado.
     */
    public List<CompiledAttachmentState> recompileForSecurityGroup(String sgId) { /* ... */ }

    /**
     * Recompila todos os Attachments afetados por mudança em uma NetworkAcl.
     * Escopo: Attachments nas Subnets associadas à NetworkAcl modificada.
     */
    public List<CompiledAttachmentState> recompileForNetworkAcl(String naclId) { /* ... */ }

    // --- Visitor methods ---
    @Override public void visit(VirtualNetwork vn) { /* coleta VNI e CIDR */ }
    @Override public void visit(Subnet subnet) { /* coleta AZ e associações */ }
    @Override public void visit(RouteDomain rd) { /* compila tabela LPM */ }
    @Override public void visit(SecurityGroup sg) { /* expande regras */ }
    @Override public void visit(NetworkAcl nacl) { /* ordena regras por ruleNumber */ }
    @Override public void visit(Attachment att) { /* agrega tudo em CompiledAttachmentState */ }
}
```

#### 12. CompiledAttachmentState (Estado Derivado Imutável)

```java
package com.mycloud.vpc.control;

import java.util.List;

/**
 * Estado derivado imutável e versionado para consumo pelo Data Plane.
 * Ponte entre Control Plane e Data Plane.
 */
public record CompiledAttachmentState(
    String attachmentId,
    NetworkContext networkContext,
    CompiledRouteTable routeTable,            // LPM-ready
    List<SecurityGroupRule> expandedSgRules,   // União de todos os SGs
    List<NetworkAclRule> orderedNaclRules,      // Ordenadas por ruleNumber
    long version,                              // Monotonicamente crescente
    long compiledAt
) {}

/**
 * Tabela de rotas compilada para lookup LPM eficiente.
 * Rotas ordenadas por prefixo decrescente (mais específico primeiro).
 */
public record CompiledRouteTable(
    List<RouteEntry> sortedRoutes              // Ordenadas por prefixLength desc
) {
    /**
     * Seleciona a rota mais específica (longest prefix match) para o IP destino.
     * Determinístico: mesmo destino + mesmas rotas = mesma RouteEntry.
     */
    public RouteEntry longestPrefixMatch(int destinationIp) { /* ... */ }
}
```

#### 13. MappingService (Observer Pattern — GoF)

```java
package com.mycloud.vpc.control;

import java.util.Optional;
import java.util.List;

/**
 * Serviço de resolução de adjacência para overlay.
 * Traduz (VNI, IP) → localização concreta (hostId/VTEP).
 * Utiliza Observer pattern para notificar bordas sobre mudanças.
 */
public class MappingService {

    /** Registra ou atualiza mapeamento de um Attachment. */
    public void register(int vni, String privateIp, String hostId) { /* ... */ }

    /** Remove mapeamento de um Attachment. */
    public void deregister(int vni, String privateIp) { /* ... */ }

    /** Resolve localização concreta. O(1) via HashMap. */
    public Optional<MappingEntry> resolve(int vni, String privateIp) { /* ... */ }

    /** Registra observer para notificações de mudança. */
    public void addObserver(MappingObserver observer) { /* ... */ }

    /** Remove observer. */
    public void removeObserver(MappingObserver observer) { /* ... */ }
}

public record MappingEntry(int vni, String privateIp, String hostId, long updatedAt) {}

/**
 * Observer (GoF) para notificações de mudanças de mapeamento.
 */
public interface MappingObserver {
    void onMappingChanged(MappingEntry entry);
    void onMappingRemoved(int vni, String privateIp);
}
```

### Data Plane

#### 14. PipelineHandler e PacketPipeline (Chain of Responsibility — GoF)

```java
package com.mycloud.vpc.data;

/**
 * Interface Handler do Chain of Responsibility.
 * Cada handler processa um aspecto do pacote e decide se passa ao próximo.
 */
public interface PipelineHandler {
    /** Nome do handler para logging e métricas. */
    String name();

    /**
     * Processa o pacote. Retorna true se o pipeline deve continuar,
     * false se o pacote foi rejeitado ou consumido.
     */
    boolean handle(PacketContext ctx);

    /** Define o próximo handler na cadeia. */
    void setNext(PipelineHandler next);

    /** Retorna o próximo handler, ou null se for o último. */
    PipelineHandler getNext();
}

/**
 * Pipeline de processamento de pacotes.
 * Encadeia handlers: Classification → NACL → Routing → SG → Forwarding.
 * Suporta adição/remoção de handlers sem alterar existentes (OCP).
 */
public class PacketPipeline {

    /** Processa um pacote através do pipeline completo ou via fast-path. */
    public FlowAction processPacket(PacketContext ctx) { /* ... */ }

    /** Adiciona handler ao final da cadeia. */
    public void addHandler(PipelineHandler handler) { /* ... */ }

    /** Remove handler por nome. */
    public void removeHandler(String handlerName) { /* ... */ }
}
```

#### 15. PacketContext (Contexto do Pacote)

```java
package com.mycloud.vpc.data;

/**
 * Representação do pacote transitando pelo pipeline.
 * Acumula decisões de cada handler.
 */
public record PacketContext(
    String sourceIp,
    String destinationIp,
    String protocol,
    int sourcePort,
    int destinationPort,
    NetworkContext networkContext,         // preenchido pelo ClassificationHandler
    String sourceAttachmentId,
    String destinationAttachmentId,       // resolvido pelo RoutingHandler
    NextHopIntent resolvedNextHop,        // resolvido pelo RoutingHandler
    FlowAction action,                    // decisão final
    String rejectionReason                // preenchido se rejeitado
) {}
```

#### 16. SecurityGroupEvaluator (Strategy Pattern — GoF)

```java
package com.mycloud.vpc.data;

/**
 * Interface Strategy (GoF) para avaliação de regras de SecurityGroup.
 * Permite troca do algoritmo de avaliação sem alterar o SecurityGroupHandler.
 */
public interface SecurityGroupEvaluator {
    /**
     * Avalia se o pacote é permitido pelas regras do SecurityGroup.
     * Considera ConntrackEntry para comportamento stateful.
     */
    FlowAction evaluate(PacketContext ctx, List<SecurityGroupRule> rules,
                         ConntrackTable conntrack);
}

/**
 * Implementação padrão: avalia regras como união (OR lógico para ALLOW).
 * Cria ConntrackEntry para fluxos permitidos.
 */
public class DefaultSGEvaluator implements SecurityGroupEvaluator { /* ... */ }
```

#### 17. ConntrackTable e ConntrackEntry

```java
package com.mycloud.vpc.data;

/**
 * Tabela de rastreamento de conexão para enforcement stateful de SecurityGroups.
 * Indexada por 5-tuple + NetworkContext.
 */
public class ConntrackTable {
    /** Registra fluxo estabelecido. */
    public void track(ConntrackEntry entry) { /* ... */ }

    /** Verifica se existe entrada para o fluxo reverso (tráfego de retorno). */
    public boolean hasReverseFlow(PacketContext ctx) { /* ... */ }

    /** Remove entradas expiradas. */
    public void expireEntries(long maxAgeMs) { /* ... */ }
}

public record ConntrackEntry(
    String sourceIp,
    String destinationIp,
    String protocol,
    int sourcePort,
    int destinationPort,
    NetworkContext networkContext,
    long createdAt,
    long lastSeenAt
) {}
```

#### 18. FlowContext (Cache de Fluxo)

```java
package com.mycloud.vpc.data;

/**
 * Cache de decisões de fluxo para fast-path.
 * Indexado por 5-tuple + NetworkContext.
 * Evita reavaliação completa do pipeline para pacotes do mesmo fluxo.
 */
public record FlowContext(
    String sourceIp,
    String destinationIp,
    String protocol,
    int sourcePort,
    int destinationPort,
    NetworkContext networkContext,
    FlowAction action,
    NextHopIntent resolvedNextHop,
    long createdAt,
    long lastUsedAt
) {}

public enum FlowAction { ACCEPT, REJECT }
```

#### 19. FlowLogRecord e FlowLogger

```java
package com.mycloud.vpc.data;

/**
 * Registro de log de fluxo para auditoria e diagnóstico.
 */
public record FlowLogRecord(
    NetworkContext networkContext,
    String sourceIp,
    String destinationIp,
    String protocol,
    int sourcePort,
    int destinationPort,
    FlowAction action,
    long packetCount,
    long byteCount,
    long timestamp
) {}

/**
 * Emissor de flow logs. Suporta configuração por VirtualNetwork, Subnet ou Attachment.
 */
public class FlowLogger {
    /** Habilita flow logging para o escopo especificado. */
    public void enableForVirtualNetwork(String vnId) { /* ... */ }
    public void enableForSubnet(String subnetId) { /* ... */ }
    public void enableForAttachment(String attachmentId) { /* ... */ }

    /** Registra um flow log record. */
    public void log(FlowLogRecord record) { /* ... */ }
}
```

### Integração com Compute

#### 20. NetworkProvider (Adapter Pattern — GoF)

```java
package com.mycloud.vpc.integration;

import com.mycloud.compute.network.ENI;
import java.util.List;

/**
 * Adapter (GoF) que traduz entre o modelo de domínio do VPC (Attachment, VirtualNetwork, Subnet)
 * e o modelo esperado pelo compute (ENI, VPC record, Subnet record).
 *
 * O módulo de compute invoca esta interface para operações de rede,
 * sem acoplamento direto às estruturas internas do VPC.
 */
public interface NetworkProvider {

    /** Cria Attachment primário e retorna como ENI para o compute. */
    ENI createAttachment(String subnetId, List<String> securityGroupIds);

    /** Cria Attachment secundário e retorna como ENI para o compute. */
    ENI createSecondaryAttachment(String subnetId, List<String> securityGroupIds);

    /** Libera (remove) um Attachment. */
    void releaseAttachment(String attachmentId);

    /** Anexa Attachment a um workload (instância). */
    ENI attachToWorkload(String attachmentId, String workloadId);

    /** Desanexa Attachment de um workload (preserva IP e identidade). */
    ENI detachFromWorkload(String attachmentId);

    /** Libera todos os Attachments de um workload. */
    void releaseWorkloadAttachments(String workloadId);
}
```

### Repositórios

#### 21. VirtualNetworkRepository (Exemplo de Interface)

```java
package com.mycloud.vpc.repository;

import java.util.List;
import java.util.Optional;

/**
 * Contrato de persistência para VirtualNetwork.
 * Segue o padrão Repository existente no projeto.
 */
public interface VirtualNetworkRepository {
    Optional<VirtualNetwork> findById(String virtualNetworkId);
    List<VirtualNetwork> findByAccountId(String accountId);
    void save(VirtualNetwork vn);
    void delete(String virtualNetworkId);
    boolean existsByVni(int vni);
}
```

Todos os demais repositórios seguem o mesmo padrão: `findById`, `findByX`, `save`, `delete`, com implementações InMemory usando `ConcurrentHashMap`.

### Diagrama de Interação: Compilação Incremental após Mudança de SecurityGroup

```mermaid
sequenceDiagram
    participant T as Tenant
    participant VS as VpcService
    participant SG_REPO as SGRepository
    participant ATT_REPO as AttachmentRepository
    participant RC as RuleCompiler
    participant CAS_REPO as CompiledStateRepository
    participant MS as MappingService

    T->>VS: addSecurityGroupRule(sgId, rule, INGRESS)
    VS->>SG_REPO: save(updatedSG)
    VS->>ATT_REPO: findBySecurityGroupId(sgId)
    ATT_REPO-->>VS: [att1, att2, att3]

    loop Para cada Attachment afetado
        VS->>RC: compile(attachment)
        RC->>RC: Visit VN → Subnet → RD → SG → NACL
        RC-->>VS: CompiledAttachmentState (v+1)
        VS->>CAS_REPO: save(compiledState)
    end

    VS->>MS: notifyObservers(TopologyEvent.SG_CHANGED)
```

---

## Modelos de Dados

### Diagrama de Entidades

```mermaid
erDiagram
    VirtualNetwork ||--|{ Subnet : "contém"
    VirtualNetwork ||--|| RouteDomain : "main route table"
    VirtualNetwork ||--|| SecurityGroup : "default SG"
    VirtualNetwork ||--|| NetworkAcl : "default NACL"
    Subnet }|--|| RouteDomain : "associada a"
    Subnet }|--|| NetworkAcl : "associada a"
    Subnet ||--|{ Attachment : "contém"
    Attachment }|--|{ SecurityGroup : "associado a"
    SecurityGroup ||--|{ SecurityGroupRule : "define"
    NetworkAcl ||--|{ NetworkAclRule : "define"
    RouteDomain ||--|{ RouteEntry : "contém"
    RouteEntry ||--|| NextHopIntent : "aponta para"
    Attachment ||--|| CompiledAttachmentState : "compilado em"
    CompiledAttachmentState ||--|| CompiledRouteTable : "contém"
    MappingService ||--|{ MappingEntry : "mantém"
    PacketPipeline ||--|{ PipelineHandler : "encadeia"
    ConntrackTable ||--|{ ConntrackEntry : "rastreia"
```

### Tabelas de Entidades

| Entidade | Campos Chave | Invariantes |
|----------|-------------|-------------|
| **VirtualNetwork** | virtualNetworkId, accountId, vni, cidrBlock | VNI único globalmente; CIDR RFC 1918 /16–/28 |
| **Subnet** | subnetId, virtualNetworkId, cidrBlock, az | CIDR ⊂ VN CIDR; sem overlap intra-VN; 1 AZ, 1 RouteDomain, 1 NACL |
| **Attachment** | attachmentId, subnetId, privateIp, macAddress | IP único intra-Subnet; pelo menos 1 SG; primeiros 4 + último IP reservados |
| **RouteDomain** | routeDomainId, virtualNetworkId, routes | Rota LOCAL imutável; LPM determinístico |
| **RouteEntry** | destinationCidr, nextHop | Prefixo exato substitui anterior |
| **SecurityGroup** | securityGroupId, virtualNetworkId, rules | Deny implícito; stateful via conntrack |
| **NetworkAcl** | networkAclId, virtualNetworkId, rules | Avaliação por ruleNumber crescente; deny implícito; stateless |
| **CompiledAttachmentState** | attachmentId, version, routeTable, sgRules, naclRules | Imutável; versionado monotonicamente |
| **MappingEntry** | (vni, privateIp) → hostId | Lookup O(1); atualizado em create/migrate/remove |
| **FlowContext** | (5-tuple, networkContext) → action | Cache de decisão; expirável |
| **ConntrackEntry** | (5-tuple, networkContext) | Rastreia fluxos estabelecidos para SG stateful |
| **FlowLogRecord** | networkContext, 5-tuple, action, counts, timestamp | Imutável; emitido por escopo configurável |
