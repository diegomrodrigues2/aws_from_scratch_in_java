# Design — Data Plane Traffic Enforcement

## Visão Geral

Este design descreve a integração do `PacketPipeline` existente no caminho real de dados da plataforma, fechando a lacuna entre os componentes de enforcement já implementados e o tráfego efetivo das instâncias. A solução cobre dois fluxos:

1. **Norte-Sul (Gateway → Instância):** Um novo `VpcEnforcementFilter` (order 45) intercepta requisições HTTP após o `RoutingFilter` (order 40), constrói um `PacketContext` a partir dos headers HTTP e submete ao `PacketPipeline`. Requisições rejeitadas recebem HTTP 403.

2. **Leste-Oeste (Instância → Instância):** Novos hooks no `VMMProvider` (`interceptEgress`, `deliverPacket`) permitem que o `HostAgent` capture pacotes de egress das VMs. O `RuntimeAdapter.forwardPacket()` constrói o `PacketContext`, invoca o `PacketPipeline`, e encaminha pacotes aceitos — via entrega local (`deliverPacket`) ou overlay VXLAN para hosts remotos.

Um novo record imutável `VirtualPacket` serve como tipo de dados canônico para representar pacotes L3/L4 entre todos os componentes.

```mermaid
flowchart TB
    subgraph "Norte-Sul (Gateway)"
        GW[API Gateway] --> Auth[AuthFilter 10]
        Auth --> Authz[AuthzFilter 20]
        Authz --> RL[RateLimitFilter 30]
        RL --> RF[RoutingFilter 40]
        RF --> VEF[VpcEnforcementFilter 45]
        VEF --> PP1[PacketPipeline]
        PP1 -->|ACCEPT| FWD[chain.doFilter]
        PP1 -->|REJECT| R403[HTTP 403]
    end

    subgraph "Leste-Oeste (Instância)"
        VMA[VM-A] -->|egress| IE[VMMProvider.interceptEgress]
        IE --> HA[HostAgent.onEgressPacket]
        HA --> RA[RuntimeAdapter.forwardPacket]
        RA --> PP2[PacketPipeline]
        PP2 -->|REJECT| DROP[Drop + FlowLogger]
        PP2 -->|ACCEPT| MS[MappingService.resolve]
        MS -->|mesmo host| DP[VMMProvider.deliverPacket]
        MS -->|host diferente| VXLAN[Overlay VXLAN]
    end
```

## Arquitetura

### Princípios de Design

- **Reutilização:** O `PacketPipeline` existente (com todos os handlers) é reutilizado sem modificação. Apenas novos componentes de integração são criados.
- **Fail-open no Gateway:** Se o `AttachmentRepository` não está disponível, o `VpcEnforcementFilter` faz passthrough para não bloquear tráfego legítimo.
- **Fail-closed no East-West:** Se o `PacketPipeline` lança exceção, o pacote é descartado (segurança por padrão).
- **Imutabilidade:** `VirtualPacket` é um record Java imutável com cópia defensiva do payload.
- **Observabilidade:** Todas as decisões de enforcement são registradas via `FlowLogger` e métricas via `MetricsCollector`.

### Camadas

| Camada | Pacote | Componentes |
|--------|--------|-------------|
| Gateway | `com.mycloud.gateway.filters` | `VpcEnforcementFilter` |
| Agente | `com.mycloud.compute.agent` | `HostAgent` (extensão), `RuntimeAdapter` (extensão) |
| VMM | `com.mycloud.compute.vmm` | `VMMProvider` (extensão), `MockVMMProvider` (extensão) |
| Data Plane | `com.mycloud.vpc.data` | `VirtualPacket` (novo) |
| Control Plane | `com.mycloud.vpc.control` | `MappingService` (existente, sem alteração) |
| Observabilidade | `com.mycloud.observability` | `MetricsCollector` (existente, sem alteração) |

## Componentes e Interfaces

### 1. VirtualPacket (novo)

Record Java imutável em `com.mycloud.vpc.data` que representa um pacote de rede virtual com campos L3/L4.

```java
package com.mycloud.vpc.data;

public record VirtualPacket(
    String sourceIp,
    String destinationIp,
    String protocol,
    int sourcePort,
    int destinationPort,
    byte[] payload
) {
    // Compact constructor com validação
    public VirtualPacket {
        if (sourceIp == null || sourceIp.isBlank())
            throw new IllegalArgumentException("sourceIp must not be null or empty");
        if (destinationIp == null || destinationIp.isBlank())
            throw new IllegalArgumentException("destinationIp must not be null or empty");
        if (protocol == null || protocol.isBlank())
            throw new IllegalArgumentException("protocol must not be null or empty");
        if (sourcePort < 0 || sourcePort > 65535)
            throw new IllegalArgumentException("sourcePort must be 0-65535, got: " + sourcePort);
        if (destinationPort < 0 || destinationPort > 65535)
            throw new IllegalArgumentException("destinationPort must be 0-65535, got: " + destinationPort);
        payload = payload != null ? payload.clone() : new byte[0];
    }

    // Cópia defensiva no accessor
    @Override
    public byte[] payload() {
        return payload.clone();
    }
}
```

**Decisão de design:** Usar `record` garante imutabilidade dos campos primitivos e String. O `byte[] payload` requer cópia defensiva tanto no construtor quanto no accessor para preservar a imutabilidade semântica.

### 2. VMMProvider — Novos Métodos

Extensão da interface `VMMProvider` em `com.mycloud.compute.vmm` com dois novos métodos de interceptação de rede:

```java
// Adições à interface VMMProvider existente:

/**
 * Registra callback de interceptação de egress para a instância.
 * O callback é invocado quando a VM envia um pacote de rede.
 * Substitui callback anterior se já existir.
 *
 * @throws VMMException se instanceId não corresponde a uma VM conhecida
 */
void interceptEgress(String instanceId, Consumer<VirtualPacket> callback);

/**
 * Entrega um pacote à interface de rede virtual da instância destino.
 *
 * @throws VMMException se instanceId não corresponde a uma VM em estado RUNNING
 */
void deliverPacket(String instanceId, VirtualPacket packet);
```

**Decisão de design:** `interceptEgress` usa `Consumer<VirtualPacket>` para desacoplar o VMMProvider do HostAgent/RuntimeAdapter. O callback é substituído (não acumulado) para simplificar o ciclo de vida.

### 3. RuntimeAdapter — forwardPacket()

Novo método no `RuntimeAdapter` existente em `com.mycloud.compute.agent`:

```java
/**
 * Processa um pacote de egress: constrói PacketContext, invoca PacketPipeline,
 * e encaminha pacotes aceitos ao destino.
 */
public void forwardPacket(String sourceInstanceId, VirtualPacket packet) {
    // 1. Buscar Attachment da instância de origem via AttachmentRepository.findByWorkloadId()
    // 2. Construir PacketContext com campos do VirtualPacket + sourceAttachmentId
    // 3. Invocar PacketPipeline.processPacket(ctx)
    // 4. Se REJECT → descartar + FlowLogger
    // 5. Se ACCEPT → MappingService.resolve(vni, destinationIp)
    //    5a. Mesmo host → VMMProvider.deliverPacket()
    //    5b. Host diferente → encapsular VXLAN e enviar
}
```

**Dependências novas do RuntimeAdapter:**
- `PacketPipeline`
- `AttachmentRepository`
- `MappingService`
- `VirtualNetworkRepository` (para obter VNI a partir do virtualNetworkId do Attachment)
- `FlowLogger`
- `MetricsCollector`

### 4. HostAgent — Integração com Interceptação

Extensões ao `HostAgent` existente em `com.mycloud.compute.agent`:

```java
/**
 * Callback de egress que delega ao RuntimeAdapter.forwardPacket().
 * Captura exceções para não afetar a estabilidade da VM.
 */
public void onEgressPacket(String instanceId, VirtualPacket packet) {
    try {
        runtimeAdapter.forwardPacket(instanceId, packet);
    } catch (Exception e) {
        // Log error, drop packet, não propagar exceção
    }
}
```

**Integração no ciclo de vida:**
- Quando instância transiciona para RUNNING → `vmmProvider.interceptEgress(instanceId, pkt -> onEgressPacket(instanceId, pkt))`
- Quando instância é terminada/parada → remover callback (via novo método ou re-registrar com null)

### 5. VpcEnforcementFilter (novo)

Novo `GatewayFilter` em `com.mycloud.gateway.filters` com order 45:

```java
package com.mycloud.gateway.filters;

public final class VpcEnforcementFilter implements GatewayFilter {
    static final int ORDER = 45;

    private final PacketPipeline packetPipeline;
    private final AttachmentRepository attachmentRepository;
    private final FlowLogger flowLogger;
    private final MetricsCollector metricsCollector;

    @Override
    public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain) {
        metricsCollector.recordRequest("vpc.enforcement.gateway.processed");

        // 1. Obter ServiceInstance do atributo routing.targetInstance
        ServiceInstance target = (ServiceInstance) request.getAttribute("routing.targetInstance");
        if (target == null) {
            chain.doFilter(request, response); // passthrough
            return;
        }

        // 2. Buscar Attachment via AttachmentRepository.findByWorkloadId(target.instanceId())
        // 3. Construir PacketContext:
        //    - sourceIp: header X-Forwarded-For ou "0.0.0.0"
        //    - destinationIp: attachment.privateIpAddress()
        //    - protocol: "TCP"
        //    - sourcePort: 0
        //    - destinationPort: extraído do header Host ou 80
        // 4. PacketPipeline.processPacket(ctx)
        // 5. ACCEPT → chain.doFilter()
        // 6. REJECT → response 403 "VPC policy denied"
    }

    @Override
    public int getOrder() { return ORDER; }
}
```

### 6. Lógica de Overlay VXLAN

O encapsulamento VXLAN é implementado como um componente auxiliar dentro do `RuntimeAdapter`:

```mermaid
sequenceDiagram
    participant RA as RuntimeAdapter (Host A)
    participant MS as MappingService
    participant VXLAN as VXLAN Overlay
    participant HA_B as HostAgent (Host B)
    participant VMM_B as VMMProvider (Host B)

    RA->>MS: resolve(vni, destIp)
    MS-->>RA: MappingEntry(hostId=B)
    RA->>VXLAN: encapsulate(vni, packet)
    VXLAN->>HA_B: send(vxlanFrame)
    HA_B->>HA_B: decapsulate(vxlanFrame)
    HA_B->>VMM_B: deliverPacket(destInstanceId, packet)
```

**Encapsulamento:** O frame VXLAN contém:
- VNI (24-bit) da VirtualNetwork de origem
- VirtualPacket serializado como payload

**Desencapsulamento no HostAgent:**
- Extrair VNI e VirtualPacket do frame
- Validar que o VNI corresponde a uma VirtualNetwork conhecida localmente
- Entregar via `VMMProvider.deliverPacket()`

**Decisão de design:** A comunicação inter-host é abstraída por uma interface `VxlanTransport` para permitir diferentes implementações (UDP real, in-memory para testes). O `RuntimeAdapter` depende dessa abstração, não de uma implementação concreta.

```java
public interface VxlanTransport {
    void send(String destinationHostId, int vni, VirtualPacket packet);
}
```

### 7. MetricsCollector — Integração

Métricas registradas pelos novos componentes usando o `MetricsCollector` existente:

| Componente | Métrica | Tipo |
|-----------|---------|------|
| VpcEnforcementFilter | `vpc.enforcement.gateway.processed` | Traffic (recordRequest) |
| VpcEnforcementFilter | `vpc.enforcement.gateway.rejected` | Traffic (recordRequest) |
| RuntimeAdapter | `vpc.enforcement.eastwest.processed` | Traffic (recordRequest) |
| RuntimeAdapter | `vpc.enforcement.eastwest.rejected` | Traffic (recordRequest) |

## Modelos de Dados

### VirtualPacket

| Campo | Tipo | Validação | Descrição |
|-------|------|-----------|-----------|
| sourceIp | String | não nulo, não vazio | IP de origem L3 |
| destinationIp | String | não nulo, não vazio | IP de destino L3 |
| protocol | String | não nulo, não vazio | Protocolo (TCP, UDP, ICMP) |
| sourcePort | int | 0–65535 | Porta de origem L4 |
| destinationPort | int | 0–65535 | Porta de destino L4 |
| payload | byte[] | cópia defensiva | Dados do pacote |

### PacketContext (existente, sem alteração)

Construído a partir de `VirtualPacket` nos pontos de integração:

```java
// No RuntimeAdapter.forwardPacket():
PacketContext ctx = new PacketContext(
    packet.sourceIp(),
    packet.destinationIp(),
    packet.protocol(),
    packet.sourcePort(),
    packet.destinationPort()
);
ctx.setSourceAttachmentId(attachment.attachmentId());

// No VpcEnforcementFilter:
PacketContext ctx = new PacketContext(
    sourceIp,                          // X-Forwarded-For ou "0.0.0.0"
    attachment.privateIpAddress(),     // IP privado do Attachment destino
    "TCP",                             // Protocolo fixo (L7 gateway)
    0,                                 // sourcePort indisponível em L7
    destinationPort                    // Extraído do header Host ou 80
);
ctx.setSourceAttachmentId(attachment.attachmentId());
```

### VxlanFrame (novo, interno)

Estrutura lógica para encapsulamento VXLAN:

| Campo | Tipo | Descrição |
|-------|------|-----------|
| vni | int | VXLAN Network Identifier (24-bit) |
| packet | VirtualPacket | Pacote encapsulado |

### Mapeamento de Dependências entre Componentes

```mermaid
graph LR
    VEF[VpcEnforcementFilter] --> PP[PacketPipeline]
    VEF --> AR[AttachmentRepository]
    VEF --> FL[FlowLogger]
    VEF --> MC[MetricsCollector]

    RA[RuntimeAdapter] --> PP
    RA --> AR
    RA --> MS[MappingService]
    RA --> VNR[VirtualNetworkRepository]
    RA --> FL
    RA --> MC
    RA --> VT[VxlanTransport]
    RA --> VMM[VMMProvider]

    HA[HostAgent] --> RA
    HA --> VMM
    HA --> FL
```


## Propriedades de Corretude

*Uma propriedade é uma característica ou comportamento que deve ser verdadeiro em todas as execuções válidas de um sistema — essencialmente, uma declaração formal sobre o que o sistema deve fazer. Propriedades servem como ponte entre especificações legíveis por humanos e garantias de corretude verificáveis por máquina.*

### Property 1: Round-trip dos campos do VirtualPacket

*Para qualquer* conjunto válido de campos (sourceIp não vazio, destinationIp não vazio, protocol não vazio, sourcePort em 0–65535, destinationPort em 0–65535, payload arbitrário), criar um `VirtualPacket` e acessar seus campos deve retornar exatamente os mesmos valores fornecidos na construção.

**Validates: Requirements 1.1**

### Property 2: VirtualPacket rejeita entradas inválidas

*Para qualquer* combinação de campos onde sourceIp é nulo/vazio, OU destinationIp é nulo/vazio, OU protocol é nulo/vazio, OU sourcePort está fora de 0–65535, OU destinationPort está fora de 0–65535, a construção de um `VirtualPacket` deve lançar `IllegalArgumentException`.

**Validates: Requirements 1.2, 1.3, 1.4**

### Property 3: Cópia defensiva do payload do VirtualPacket

*Para qualquer* `VirtualPacket` com payload não vazio, modificar o array retornado por `payload()` não deve alterar o conteúdo retornado por chamadas subsequentes a `payload()`. Adicionalmente, modificar o array original passado ao construtor não deve alterar o conteúdo do record.

**Validates: Requirements 1.5**

### Property 4: interceptEgress rejeita instâncias desconhecidas

*Para qualquer* instanceId que não corresponde a uma VM registrada no VMMProvider, chamar `interceptEgress(instanceId, callback)` deve lançar `VMMException`.

**Validates: Requirements 2.3**

### Property 5: deliverPacket rejeita instâncias não-RUNNING

*Para qualquer* VM em estado diferente de RUNNING (STOPPED, TERMINATED, CREATING, etc.) e qualquer `VirtualPacket` válido, chamar `deliverPacket(instanceId, packet)` deve lançar `VMMException`.

**Validates: Requirements 2.4**

### Property 6: interceptEgress substitui callback anterior

*Para qualquer* instância em estado RUNNING, registrar um callback via `interceptEgress` e depois registrar um segundo callback deve resultar em apenas o segundo callback sendo invocado quando a VM envia um pacote.

**Validates: Requirements 2.5**

### Property 7: forwardPacket constrói PacketContext correto

*Para qualquer* `VirtualPacket` válido e qualquer instância com Attachment associado, `forwardPacket` deve construir um `PacketContext` cujos campos (sourceIp, destinationIp, protocol, sourcePort, destinationPort) correspondem exatamente aos campos do `VirtualPacket`, e cujo `sourceAttachmentId` corresponde ao `attachmentId` do Attachment da instância.

**Validates: Requirements 3.1, 3.2**

### Property 8: forwardPacket registra rejeição com log e métricas

*Para qualquer* `VirtualPacket` que resulta em `FlowAction.REJECT` no PacketPipeline, `forwardPacket` deve registrar o evento no `FlowLogger` (incluindo sourceInstanceId, destinationIp e motivo) e incrementar a métrica `vpc.enforcement.eastwest.rejected` no `MetricsCollector`.

**Validates: Requirements 3.3, 7.2, 7.4**

### Property 9: forwardPacket resolve destino via MappingService após ACCEPT

*Para qualquer* `VirtualPacket` que resulta em `FlowAction.ACCEPT` no PacketPipeline, `forwardPacket` deve invocar `MappingService.resolve(vni, destinationIp)` usando o VNI da VirtualNetwork associada ao Attachment de origem.

**Validates: Requirements 3.4, 6.4**

### Property 10: HostAgent registra/desregistra callback no ciclo de vida

*Para qualquer* instância, quando ela transiciona para RUNNING o HostAgent deve registrar um callback de egress via `interceptEgress`, e quando ela é terminada ou parada o callback deve ser removido.

**Validates: Requirements 4.1, 4.2**

### Property 11: HostAgent captura exceções do forwardPacket

*Para qualquer* exceção lançada por `RuntimeAdapter.forwardPacket()`, o `HostAgent.onEgressPacket()` deve capturar a exceção, registrar o erro, e não propagar a exceção ao chamador (VMMProvider).

**Validates: Requirements 4.4, 8.2**

### Property 12: VpcEnforcementFilter roteia baseado na decisão do pipeline

*Para qualquer* requisição com `routing.targetInstance` presente e Attachment encontrado, se o `PacketPipeline` retorna `ACCEPT` então `chain.doFilter()` deve ser chamado; se retorna `REJECT` então a resposta deve ter status 403 e body "VPC policy denied", e `chain.doFilter()` não deve ser chamado.

**Validates: Requirements 5.5, 5.6**

### Property 13: VpcEnforcementFilter constrói PacketContext correto a partir de HTTP

*Para qualquer* requisição HTTP com header `X-Forwarded-For` e `Host`, e com Attachment destino encontrado, o `PacketContext` construído deve ter: sourceIp igual ao valor de `X-Forwarded-For` (ou "0.0.0.0" se ausente), destinationIp igual ao `privateIpAddress` do Attachment, protocol "TCP", sourcePort 0, e destinationPort extraído do header `Host` (ou 80 se não especificado).

**Validates: Requirements 5.4, 5.9**

### Property 14: VpcEnforcementFilter registra rejeição com log e métricas

*Para qualquer* requisição rejeitada pelo `PacketPipeline` no `VpcEnforcementFilter`, o filtro deve registrar o evento no `FlowLogger` (incluindo sourceIp, destinationIp, protocolo e motivo) e incrementar a métrica `vpc.enforcement.gateway.rejected` no `MetricsCollector`.

**Validates: Requirements 7.1, 7.3**

### Property 15: Round-trip de encapsulamento/desencapsulamento VXLAN

*Para qualquer* VNI válido (1–16777215) e qualquer `VirtualPacket` válido, encapsular em formato VXLAN e depois desencapsular deve produzir o mesmo VNI e um `VirtualPacket` equivalente ao original.

**Validates: Requirements 6.1, 6.2**

### Property 16: VpcEnforcementFilter retorna 500 em exceção do pipeline

*Para qualquer* requisição onde o `PacketPipeline` lança exceção, o `VpcEnforcementFilter` deve definir status 500 e body "Internal enforcement error", sem chamar `chain.doFilter()`.

**Validates: Requirements 8.1**

### Property 17: VpcEnforcementFilter fail-open quando AttachmentRepository falha

*Para qualquer* requisição onde o `AttachmentRepository` lança exceção ou não está disponível, o `VpcEnforcementFilter` deve chamar `chain.doFilter()` (fail-open) e registrar um warning.

**Validates: Requirements 8.3**

## Tratamento de Erros

### Estratégia por Componente

| Componente | Cenário de Erro | Comportamento | Justificativa |
|-----------|----------------|---------------|---------------|
| VirtualPacket | Campos inválidos (null, vazio, fora de range) | `IllegalArgumentException` | Fail-fast na construção; erros de programação devem ser detectados imediatamente |
| VMMProvider.interceptEgress | instanceId desconhecido | `VMMException` | Chamador deve tratar; indica erro de programação ou race condition |
| VMMProvider.deliverPacket | VM não está RUNNING | `VMMException` | Pacote não pode ser entregue; chamador decide se descarta ou re-enfileira |
| RuntimeAdapter.forwardPacket | PacketPipeline lança exceção | Descarta pacote + log de erro | Fail-closed: na dúvida, não encaminha |
| RuntimeAdapter.forwardPacket | MappingService sem mapeamento | Descarta pacote + FlowLogger | Destino desconhecido = pacote não entregável |
| RuntimeAdapter.forwardPacket | VxlanTransport falha | Descarta pacote + FlowLogger | Rede overlay indisponível; pacote perdido |
| HostAgent.onEgressPacket | RuntimeAdapter lança exceção | Log de erro + descarta pacote | Protege estabilidade da VM de origem |
| VpcEnforcementFilter | PacketPipeline lança exceção | HTTP 500 "Internal enforcement error" | Fail-closed no gateway: não encaminha em caso de dúvida |
| VpcEnforcementFilter | AttachmentRepository indisponível | Passthrough (chain.doFilter) + warning | Fail-open: não bloqueia tráfego legítimo por falha de infraestrutura |
| VpcEnforcementFilter | routing.targetInstance ausente | Passthrough (chain.doFilter) | Request sem roteamento não precisa de enforcement VPC |
| HostAgent | VXLAN com VNI desconhecido | Descarta pacote + FlowLogger | VNI sem mapeamento local = pacote não pertence a este host |

### Padrões de Resiliência

1. **Fail-closed (East-West):** Qualquer erro no processamento de pacotes leste-oeste resulta em descarte do pacote. Segurança por padrão.
2. **Fail-open (Gateway, infraestrutura):** Falhas no `AttachmentRepository` resultam em passthrough para não bloquear tráfego legítimo.
3. **Fail-closed (Gateway, pipeline):** Exceções do `PacketPipeline` no gateway resultam em HTTP 500, não em passthrough.
4. **Isolamento de falhas:** Exceções no processamento de pacotes nunca propagam para a VM de origem ou para o VMMProvider.

## Estratégia de Testes

### Abordagem Dual

A estratégia de testes combina testes unitários e testes baseados em propriedades (property-based testing) para cobertura abrangente:

- **Testes unitários:** Verificam exemplos específicos, edge cases e condições de erro. Focam em cenários concretos de integração entre componentes.
- **Testes de propriedade:** Verificam propriedades universais que devem valer para todas as entradas válidas. Usam geração aleatória de dados para cobrir o espaço de entradas de forma ampla.

### Biblioteca de Property-Based Testing

O projeto já utiliza **jqwik 1.8.1** como biblioteca de property-based testing. Todos os testes de propriedade devem:
- Usar anotação `@Property` do jqwik
- Configurar mínimo de 100 iterações via `@Property(tries = 100)` ou mais
- Incluir comentário de tag referenciando a propriedade do design: `// Feature: dataplane-traffic-enforcement, Property {N}: {título}`
- Cada propriedade de corretude deve ser implementada por um ÚNICO teste de propriedade

### Plano de Testes

#### Testes de Propriedade (jqwik)

| Propriedade | Classe de Teste | Gerador |
|------------|----------------|---------|
| P1: Round-trip VirtualPacket | `VirtualPacketPropertyTest` | IPs válidos, protocolos, portas 0–65535, payloads aleatórios |
| P2: Rejeição de entradas inválidas | `VirtualPacketPropertyTest` | IPs nulos/vazios, protocolos nulos/vazios, portas fora de range |
| P3: Cópia defensiva do payload | `VirtualPacketPropertyTest` | Payloads aleatórios de tamanhos variados |
| P4: interceptEgress rejeita desconhecidos | `VMMProviderNetworkPropertyTest` | instanceIds aleatórios não registrados |
| P5: deliverPacket rejeita não-RUNNING | `VMMProviderNetworkPropertyTest` | VMs em estados não-RUNNING + VirtualPackets válidos |
| P6: Substituição de callback | `VMMProviderNetworkPropertyTest` | Pares de callbacks + VirtualPackets |
| P7: PacketContext correto no forwardPacket | `RuntimeAdapterForwardPropertyTest` | VirtualPackets + Attachments aleatórios |
| P8: Rejeição com log e métricas (E-W) | `RuntimeAdapterForwardPropertyTest` | VirtualPackets que resultam em REJECT |
| P9: Resolução MappingService após ACCEPT | `RuntimeAdapterForwardPropertyTest` | VirtualPackets que resultam em ACCEPT |
| P10: Registro/desregistro de callback | `HostAgentNetworkPropertyTest` | Instâncias com transições de estado |
| P11: Captura de exceções | `HostAgentNetworkPropertyTest` | Exceções aleatórias do forwardPacket |
| P12: Roteamento baseado em decisão | `VpcEnforcementFilterPropertyTest` | Requests + decisões ACCEPT/REJECT |
| P13: PacketContext correto no filtro | `VpcEnforcementFilterPropertyTest` | Headers HTTP variados |
| P14: Log e métricas de rejeição (N-S) | `VpcEnforcementFilterPropertyTest` | Requests rejeitadas |
| P15: Round-trip VXLAN | `VxlanTransportPropertyTest` | VNIs + VirtualPackets aleatórios |
| P16: HTTP 500 em exceção do pipeline | `VpcEnforcementFilterPropertyTest` | Exceções aleatórias do pipeline |
| P17: Fail-open em falha do repository | `VpcEnforcementFilterPropertyTest` | Exceções do AttachmentRepository |

#### Testes Unitários

| Componente | Cenário | Tipo |
|-----------|---------|------|
| VpcEnforcementFilter | getOrder() retorna 45 | Exemplo |
| VpcEnforcementFilter | Passthrough quando routing.targetInstance ausente | Exemplo |
| VpcEnforcementFilter | Passthrough quando Attachment não encontrado | Exemplo |
| RuntimeAdapter.forwardPacket | Entrega local (mesmo host) | Exemplo |
| RuntimeAdapter.forwardPacket | Encaminhamento VXLAN (host diferente) | Exemplo |
| RuntimeAdapter.forwardPacket | MappingService sem mapeamento → drop | Edge case |
| HostAgent | onEgressPacket delega ao RuntimeAdapter | Exemplo |
| HostAgent | Recepção de VXLAN com VNI desconhecido → drop | Edge case |
| VpcEnforcementFilter | X-Forwarded-For ausente → sourceIp "0.0.0.0" | Edge case |
| RuntimeAdapter | VxlanTransport falha → drop + log | Edge case |
