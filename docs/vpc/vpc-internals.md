# Internals do Módulo VPC — `com.mycloud.vpc`

> **Documento progressivo**: cada seção assume que o leitor leu as anteriores.
> Escrito em Português (pt-BR). Exemplos de código extraídos da implementação real.

---

## Seção 1: Por que VPC? O Problema do Isolamento Multi-Tenant

### O problema

Imagine um data center com centenas de servidores físicos compartilhados por dezenas de empresas diferentes. Cada empresa precisa de sua própria rede privada — com seus próprios endereços IP, suas próprias regras de firewall, seu próprio roteamento — sem que nenhuma delas consiga ver ou interferir no tráfego das outras.

Esse é o problema central que o módulo `com.mycloud.vpc` resolve: **isolamento de rede multi-tenant sobre infraestrutura física compartilhada**.

### A analogia do prédio de apartamentos

Pense em um prédio de apartamentos:

- O **prédio** é a infraestrutura física compartilhada (servidores, switches, cabos).
- Cada **apartamento** é a rede privada de um tenant — um espaço isolado com suas próprias regras.
- O **número do apartamento** é o VNI (VXLAN Network Identifier) — um identificador de 24 bits que distingue os tenants no overlay de rede.

Dois moradores podem ter exatamente o mesmo layout interno (sala, quarto, cozinha) sem conflito, porque o número do apartamento os separa. Da mesma forma, dois tenants podem usar o mesmo bloco de endereços `10.0.0.0/16` sem colisão, porque o VNI distingue os namespaces:

```
Tenant A: VNI=1001, CIDR=10.0.0.0/16  →  10.0.0.5 pertence ao Tenant A
Tenant B: VNI=1002, CIDR=10.0.0.0/16  →  10.0.0.5 pertence ao Tenant B
```

O Data Plane nunca faz lookup por IP puro — ele sempre usa o par `(VNI, IP)` como chave de identidade.

### O que o módulo substitui

Antes do módulo VPC, o compute usava records simples em `com.mycloud.compute.network` para representar interfaces de rede:

```java
// com.mycloud.compute.network — modelo simples, sem isolamento de tenant
public record ENI(
    String eniId,
    String instanceId,
    String subnetId,
    String vpcId,
    String availabilityZone,
    String privateIpAddress,
    String publicIpAddress,
    String macAddress,
    List<String> securityGroupIds,
    boolean isPrimary,
    long createdAt
) {}
```

Esse record é apenas um **contrato de dados** — ele não sabe nada sobre VNI, não valida CIDRs, não aloca IPs, não compila regras de firewall e não processa pacotes. É uma estrutura passiva.

O módulo VPC substitui essa visão simplificada por um sistema completo com três planos de responsabilidade distintos, que veremos na próxima seção. O `ENI` do compute continua existindo como **interface de integração** — o `VpcNetworkProvider` traduz o `Attachment` (entidade rica do VPC) para o `ENI` (contrato simples do compute):

```java
// VpcNetworkProvider.java — padrão Adapter: Attachment → ENI
private ENI toENI(Attachment attachment) {
    return new ENI(
        attachment.attachmentId(),
        attachment.workloadId(),
        attachment.subnetId(),
        attachment.virtualNetworkId(),
        attachment.availabilityZone(),
        attachment.privateIpAddress(),
        null,   // publicIpAddress — não gerenciado pelo módulo VPC
        attachment.macAddress(),
        Collections.unmodifiableList(attachment.securityGroupIds()),
        attachment.isPrimary(),
        attachment.createdAt()
    );
}
```

### Por que isso importa

Sem o VNI como mecanismo de isolamento, seria impossível:

1. **Suportar CIDRs sobrepostos** entre tenants — dois tenants com `10.0.0.0/16` colidiriam.
2. **Garantir que um pacote de um tenant não seja entregue a outro** — o Data Plane precisa do contexto de rede para tomar decisões corretas.
3. **Escalar o sistema** — sem um identificador de domínio, cada decisão de forwarding precisaria de contexto global, tornando o sistema opaco e propenso a falhas.

O `NetworkContext` encapsula exatamente esse par de identidade:

```java
// NetworkContext.java — a "chave de identidade" de um fluxo
public record NetworkContext(int vni, String attachmentId) {}
```

Todo pacote que entra no sistema é primeiro **classificado** — associado a um `NetworkContext` — antes de qualquer decisão de roteamento ou segurança. Sem esse contexto, o sistema não consegue garantir isolamento.

---

## Seção 2: Os Três Planos — Uma Metáfora

### A metáfora do restaurante

Para entender a arquitetura do módulo VPC, use a metáfora de um restaurante:

| Plano | Analogia | Responsabilidade |
|-------|----------|-----------------|
| **Intent Plane** | O cardápio e o pedido do cliente | Declarar o que você quer: topologia, políticas, endereçamento |
| **Control Plane** | A cozinha preparando o prato | Transformar a intenção em estado executável otimizado |
| **Data Plane** | O garçom entregando o prato | Executar decisões em tempo real, pacote a pacote |

O cliente (tenant) faz um pedido (cria uma VPC, uma subnet, um attachment). A cozinha (RuleCompiler, MappingService) prepara tudo com antecedência — compila as regras, resolve os endereços, monta as tabelas. O garçom (PacketPipeline) apenas executa o que já foi decidido, sem precisar voltar à cozinha a cada entrega.

Essa separação é fundamental: **o Data Plane nunca consulta o estado declarativo diretamente**. Ele consome apenas estado derivado já compilado pelo Control Plane. Isso garante performance e previsibilidade.

### Diagrama de alto nível

```mermaid
graph TB
    subgraph IP["Intent Plane — O que o tenant quer"]
        VS[VpcService<br/>Facade]
        VN[VirtualNetwork]
        SN[Subnet]
        AT[Attachment]
        RD[RouteDomain]
        SG[SecurityGroup]
        NA[NetworkAcl]
    end

    subgraph CP["Control Plane — Compilação e resolução"]
        RC[RuleCompiler<br/>Visitor]
        MS[MappingService<br/>Observer]
        CAS[CompiledAttachmentState]
        CRT[CompiledRouteTable]
        ME[MappingEntry]
    end

    subgraph DP["Data Plane — Execução em tempo real"]
        PP[PacketPipeline<br/>Chain of Responsibility]
        CH[ClassificationHandler]
        NH[NetworkAclHandler]
        RH[RoutingHandler]
        SH[SecurityGroupHandler]
        FH[ForwardingHandler]
        FC[FlowCache]
    end

    subgraph INT["Integração com Compute"]
        NP[NetworkProvider<br/>Adapter]
        ENI[ENI]
    end

    VS --> VN & SN & AT & RD & SG & NA
    AT -->|"accept(visitor)"| RC
    RD & SG & NA -->|"accept(visitor)"| RC
    RC -->|"produz"| CAS
    CAS --> CRT
    AT -->|"register(vni, ip)"| MS
    MS -->|"produz"| ME

    PP --> CH --> NH --> RH --> SH --> FH
    FH -->|"resolve(vni, ip)"| MS
    RH -->|"longestPrefixMatch"| CRT
    NH & SH -->|"consulta"| CAS
    PP -->|"fast-path"| FC

    VS -->|"TopologyEvent"| NP
    NP -->|"toENI(attachment)"| ENI
```

### Os três planos em detalhe

#### Intent Plane — "O que o tenant quer"

O Intent Plane é o plano **declarativo**. Aqui vivem as entidades que o tenant enxerga e manipula: `VirtualNetwork`, `Subnet`, `Attachment`, `RouteDomain`, `SecurityGroup` e `NetworkAcl`.

O ponto de entrada é o `VpcService`, que implementa o padrão **Facade** (GoF): ele coordena a criação, validação e deleção de entidades, escondendo a complexidade interna (alocação de VNI, compilação de regras, registro de mapeamentos).

```java
// VpcService.java — Facade do Intent Plane
public class VpcService {
    // Coordena todos os repositórios e serviços do Control Plane
    private final VirtualNetworkRepository virtualNetworkRepository;
    private final LockManager lockManager;
    private final MappingService mappingService;
    private RuleCompiler ruleCompiler;
    // ...
}
```

#### Control Plane — "A cozinha"

O Control Plane é o plano de **compilação**. Ele transforma o estado declarativo em estado derivado otimizado para o Data Plane.

Dois componentes principais:

- **`RuleCompiler`** (padrão Visitor): percorre a árvore de entidades (`VirtualNetwork → Subnet → RouteDomain → SecurityGroups → NetworkAcl → Attachment`) e produz um `CompiledAttachmentState` — um snapshot imutável e versionado com tudo que o Data Plane precisa para processar pacotes daquele attachment.

- **`MappingService`** (padrão Observer): mantém um mapa `(VNI, IP) → hostId` para resolução de destinos no overlay. Sem ele, o Data Plane precisaria de broadcast (ARP flooding) para descobrir onde está cada attachment.

#### Data Plane — "O garçom"

O Data Plane é o plano de **execução**. O `PacketPipeline` implementa o padrão **Chain of Responsibility** (GoF): cada pacote passa por uma cadeia de handlers, cada um podendo aceitar, rejeitar ou passar adiante.

```
ClassificationHandler → NetworkAclHandler → RoutingHandler → SecurityGroupHandler → ForwardingHandler
```

Para pacotes de fluxos já conhecidos, o `FlowCache` fornece um **fast-path**: o resultado da pipeline completa é cacheado pelo 5-tuple, evitando reavaliação a cada pacote.

### Os 6 padrões GoF utilizados

| Padrão | Componente | Papel no sistema |
|--------|-----------|-----------------|
| **Facade** | `VpcService` | Ponto de entrada único do Intent Plane; esconde a complexidade de coordenação entre repositórios, LockManager, MappingService e RuleCompiler |
| **Visitor** | `RuleCompiler` | Percorre a árvore de entidades declarativas sem acoplá-las ao algoritmo de compilação; cada `visit()` acumula estado para o `CompiledAttachmentState` |
| **Observer** | `MappingService` | Notifica consumidores (ex: edges do Data Plane) quando mapeamentos `(VNI, IP) → hostId` mudam, sem acoplamento direto entre produtor e consumidores |
| **Chain of Responsibility** | `PacketPipeline` | Encadeia handlers de processamento de pacotes; cada handler decide aceitar, rejeitar ou passar adiante, sem conhecer os demais |
| **Strategy** | `SecurityGroupEvaluator` | Permite trocar o algoritmo de avaliação de Security Groups sem alterar o `SecurityGroupHandler`; o `DefaultSGEvaluator` é a implementação padrão |
| **Adapter** | `VpcNetworkProvider` | Traduz entre o modelo do VPC (`Attachment`) e o modelo do compute (`ENI`), desacoplando os dois módulos |

> As seções seguintes detalham cada componente em profundidade, começando pelas entidades de domínio que formam o vocabulário do sistema.

---

## Seção 3: Entidades de Domínio — O Vocabulário do Sistema

Antes de entrar nos fluxos do Intent Plane ou nos algoritmos do Data Plane, precisamos dominar o vocabulário. As entidades de domínio são os **substantivos** do sistema — os objetos que o tenant cria, o Control Plane compila e o Data Plane consulta.

A ordem de apresentação é intencional: cada entidade depende das anteriores.

```
CidrBlock → VirtualNetwork → Subnet → Attachment
                ↓
         RouteDomain → SecurityGroup → NetworkAcl → NetworkContext
```

---

### 3.1 `CidrBlock` — O Value Object Fundamental

#### O que é CIDR?

CIDR (*Classless Inter-Domain Routing*) é a notação `endereço/prefixo` que define um bloco contíguo de endereços IP. Por exemplo, `10.0.0.0/16` representa os 65.536 endereços de `10.0.0.0` a `10.0.255.255`.

O número após a barra (`/16`) é o **comprimento do prefixo**: quantos bits da esquerda são fixos (a parte de rede). Os bits restantes são livres (a parte de host). Com `/16`, temos 16 bits fixos e 16 bits livres → 2¹⁶ = 65.536 endereços.

#### Por que é um value object?

`CidrBlock` é um **value object** no sentido do Domain-Driven Design: ele é **imutável** e sua identidade é definida pelo seu valor, não por um ID. Dois `CidrBlock`s com o mesmo CIDR são indistinguíveis — não faz sentido perguntar "qual dos dois é o original?".

Em Java, isso se traduz naturalmente em um `record`:

```java
// CidrBlock.java — value object imutável
public record CidrBlock(
    String cidr,           // representação textual: "10.0.0.0/16"
    int networkAddress,    // endereço de rede como inteiro de 32 bits: 0x0A000000
    int prefixLength       // comprimento do prefixo: 16
) {
    // Sem setters. Sem estado mutável. Sem identidade própria.
}
```

O campo `networkAddress` armazena o endereço como um `int` de 32 bits — a mesma representação que o hardware usa. Isso torna as operações de máscara e comparação extremamente eficientes (operações bitwise puras, sem parsing de string).

#### Validações ao fazer parse

O método `CidrBlock.parse(String)` é o único ponto de entrada. Ele aplica três camadas de validação:

**1. Formato:** a string deve ter exatamente um `/` separando o endereço IP do prefixo.

**2. RFC 1918 — apenas endereços privados:** o sistema só aceita os três blocos privados definidos pela RFC 1918:

| Bloco | Faixa | Uso típico |
|-------|-------|-----------|
| `10.0.0.0/8` | 10.0.0.0 – 10.255.255.255 | Redes corporativas grandes |
| `172.16.0.0/12` | 172.16.0.0 – 172.31.255.255 | Redes médias |
| `192.168.0.0/16` | 192.168.0.0 – 192.168.255.255 | Redes domésticas/pequenas |

Endereços públicos (como `8.8.8.0/24`) são rejeitados — o módulo VPC gerencia apenas redes privadas.

**3. Prefixo entre /16 e /28:** prefixos menores que `/16` criariam redes com mais de 65.536 endereços (muito grandes para gerenciar); prefixos maiores que `/28` criariam redes com menos de 16 endereços (muito pequenos para ser úteis após reservas).

**4. Host bits zerados:** o endereço de rede deve ter todos os bits de host zerados. `10.0.1.0/16` é inválido porque o bit do terceiro octeto está aceso — o correto seria `10.0.0.0/16`.

```java
// Exemplo de validação de host bits
int mask = prefixLengthToMask(prefixLength);  // /16 → 0xFFFF0000
if ((networkAddress & ~mask) != 0) {
    // networkAddress tem bits de host acesos → inválido
    throw new IllegalArgumentException("host bits must be zero");
}
```

#### Operações com exemplos numéricos

**`isContainedIn(parent)`** — verifica se este bloco está completamente dentro de outro:

```
Pergunta: 10.0.1.0/24 está contido em 10.0.0.0/16?

Máscara do pai (/16):  1111 1111 1111 1111 0000 0000 0000 0000  (0xFFFF0000)
Filho (10.0.1.0):      0000 1010 0000 0000 0000 0001 0000 0000
Filho & máscara pai:   0000 1010 0000 0000 0000 0000 0000 0000  = 10.0.0.0 ✓
Pai (10.0.0.0):        0000 1010 0000 0000 0000 0000 0000 0000  = 10.0.0.0 ✓
→ São iguais: 10.0.1.0/24 está contido em 10.0.0.0/16
```

**`overlaps(other)`** — verifica se dois blocos compartilham algum endereço:

```
Pergunta: 10.0.1.0/24 e 10.0.2.0/24 se sobrepõem?

Prefixo mais curto: min(24, 24) = 24
Máscara /24:  0xFFFFFF00
10.0.1.0 & 0xFFFFFF00 = 10.0.1.0
10.0.2.0 & 0xFFFFFF00 = 10.0.2.0
→ Diferentes: não se sobrepõem ✓

Pergunta: 10.0.0.0/16 e 10.0.1.0/24 se sobrepõem?

Prefixo mais curto: min(16, 24) = 16
Máscara /16:  0xFFFF0000
10.0.0.0 & 0xFFFF0000 = 10.0.0.0
10.0.1.0 & 0xFFFF0000 = 10.0.0.0
→ Iguais: se sobrepõem ✓ (a /24 está dentro da /16)
```

**`containsIp(int ipAddress)`** — verifica se um IP específico pertence ao bloco:

```
Pergunta: 10.0.1.5 pertence a 10.0.0.0/16?

Máscara /16:  0xFFFF0000
10.0.1.5 & 0xFFFF0000 = 10.0.0.0
Rede:         10.0.0.0
→ Iguais: 10.0.1.5 pertence a 10.0.0.0/16 ✓
```

#### Os 5 endereços reservados em cada Subnet

Quando uma Subnet é criada com CIDR `10.0.1.0/24`, os seguintes endereços são **reservados** e nunca alocados para Attachments:

| Offset | Endereço | Propósito |
|--------|----------|-----------|
| +0 | `10.0.1.0` | Endereço de rede (identifica o bloco) |
| +1 | `10.0.1.1` | Gateway padrão da subnet |
| +2 | `10.0.1.2` | Servidor DNS interno |
| +3 | `10.0.1.3` | Reservado para uso futuro |
| último | `10.0.1.255` | Endereço de broadcast |

O primeiro endereço alocável é `10.0.1.4` e o último é `10.0.1.254`. Para uma `/24`, isso deixa 251 endereços disponíveis (256 − 5 = 251).

O `VpcService` respeita essas reservas ao alocar IPs para Attachments: ele itera a partir do `firstUsable` (networkAddress + 4) até o `broadcastAddress - 1`, pulando endereços já em uso.

---

### 3.2 `VirtualNetwork` — O Apartamento Privado do Tenant

#### Analogia

Uma `VirtualNetwork` é o **apartamento privado do tenant** dentro do prédio compartilhado. Ela define um espaço de endereçamento isolado onde o tenant tem controle total: pode criar subnets, definir rotas, configurar firewalls.

O **VNI** (VXLAN Network Identifier) é o número do apartamento — um inteiro de 24 bits (1 a 16.777.215) único em toda a plataforma. Dois tenants podem usar o mesmo CIDR `10.0.0.0/16` sem conflito porque seus VNIs são diferentes. O Data Plane nunca faz lookup por IP puro — sempre usa o par `(VNI, IP)`.

#### O record comentado

```java
public record VirtualNetwork(
    String virtualNetworkId,      // "vn-abc123" — ID único da rede
    String accountId,             // "tenant-xyz" — quem é o dono
    int vni,                      // 1001 — número do apartamento (24 bits, único na plataforma)
    CidrBlock cidrBlock,          // 10.0.0.0/16 — espaço de endereçamento privado
    String defaultRouteDomainId,  // "rd-main" — tabela de rotas principal (criada automaticamente)
    String defaultSecurityGroupId,// "sg-default" — SG padrão (criado automaticamente)
    String defaultNetworkAclId,   // "nacl-default" — ACL padrão ALLOW ALL (criada automaticamente)
    String region,                // "us-east-1" — onde está provisionada
    long createdAt                // 1700000000000L — timestamp epoch em ms
) implements IntentElement {}
```

#### Invariantes garantidas pelo sistema

1. **VNI único**: o `VpcService` usa um `LockManager` para alocar VNIs atomicamente — dois tenants nunca recebem o mesmo VNI.
2. **CIDR RFC 1918**: apenas blocos privados com prefixo entre `/16` e `/28` são aceitos.
3. **Recursos padrão automáticos**: ao criar uma `VirtualNetwork`, o sistema cria automaticamente um `RouteDomain` (com rota LOCAL), um `SecurityGroup` (vazio) e uma `NetworkAcl` (ALLOW ALL). O tenant nunca recebe uma rede sem esses recursos.

---

### 3.3 `Subnet` — O Cômodo Dentro do Apartamento

#### Analogia

Uma `Subnet` é um **cômodo dentro do apartamento**. O apartamento (`VirtualNetwork`) tem um espaço total (`10.0.0.0/16`); cada cômodo (`Subnet`) ocupa uma parte desse espaço (`10.0.1.0/24`, `10.0.2.0/24`, etc.).

A **Availability Zone** (AZ) é o **andar do prédio** — um domínio de falha isolado. Subnets em AZs diferentes são fisicamente separadas: uma falha no "andar 1" não afeta o "andar 2". Isso é fundamental para alta disponibilidade.

#### O record comentado

```java
public record Subnet(
    String subnetId,           // "subnet-001" — ID único da subnet
    String virtualNetworkId,   // "vn-abc123" — qual apartamento ela pertence
    CidrBlock cidrBlock,       // 10.0.1.0/24 — o espaço deste cômodo
    String availabilityZone,   // "us-east-1a" — em qual andar está
    String routeDomainId,      // "rd-main" — qual mapa de rotas usa
    String networkAclId,       // "nacl-default" — qual lista de acesso usa
    long createdAt             // timestamp de criação
) implements IntentElement {}
```

#### Invariantes garantidas pelo sistema

1. **Containment**: o CIDR da Subnet deve estar completamente contido no CIDR da `VirtualNetwork` pai. `10.0.1.0/24` é válida dentro de `10.0.0.0/16`; `192.168.1.0/24` não é.
2. **Sem overlap**: duas Subnets na mesma `VirtualNetwork` não podem ter CIDRs sobrepostos. `10.0.1.0/24` e `10.0.1.128/25` se sobrepõem — a segunda está dentro da primeira.
3. **AZ binding**: a AZ é imutável após a criação. Um Attachment criado nessa Subnet herda a mesma AZ.

---

### 3.4 `Attachment` — A Tomada de Rede

#### Analogia

Um `Attachment` é a **tomada de rede** na parede do cômodo. É o ponto físico onde um workload (VM, container) se conecta à rede virtual. Assim como uma tomada tem uma posição fixa na parede (IP) e um identificador único (MAC), um Attachment tem um IP privado e um endereço MAC permanentes.

O ciclo de vida do Attachment é **independente do workload**: você pode criar a tomada antes de ligar o aparelho (`workloadId` nulo), e o aparelho pode ser trocado sem mudar a tomada (hot-detach/hot-attach).

#### O record comentado

```java
public record Attachment(
    String attachmentId,          // "att-001" — ID único do attachment
    String subnetId,              // "subnet-001" — em qual cômodo está a tomada
    String virtualNetworkId,      // "vn-abc123" — em qual apartamento
    String availabilityZone,      // "us-east-1a" — herdado da Subnet
    String privateIpAddress,      // "10.0.1.4" — IP fixo alocado do CIDR da Subnet
    String macAddress,            // "02:00:0a:00:01:04" — MAC gerado automaticamente
    List<String> securityGroupIds,// ["sg-web", "sg-default"] — firewalls associados
    boolean isPrimary,            // true se é a interface principal do workload
    String workloadId,            // "vm-xyz" ou null se não anexado
    long createdAt                // timestamp de criação
) implements IntentElement {}
```

#### Invariantes garantidas pelo sistema

1. **IP único por Subnet**: o `VpcService` aloca IPs sequencialmente a partir do `firstUsable` (networkAddress + 4), respeitando os 5 endereços reservados e verificando colisões.
2. **MAC único na plataforma**: o MAC é gerado com o prefixo `02:00:` (bit U/L aceso, indicando endereço administrado localmente) seguido dos 4 octetos do IP privado. Isso garante unicidade e facilita debugging.
3. **SecurityGroups não vazio**: a lista `securityGroupIds` nunca é vazia — todo Attachment tem ao menos o SecurityGroup padrão da VirtualNetwork.

---

### 3.5 `RouteDomain` — O Mapa de Rotas

#### Analogia

Um `RouteDomain` é o **mapa de rotas** do cômodo. Quando um pacote precisa sair da Subnet, o sistema consulta o RouteDomain para decidir para onde encaminhar: "destinos dentro da minha rede vão pelo caminho LOCAL; destinos externos vão pelo gateway; destinos bloqueados vão para o BLACKHOLE".

#### O record comentado

```java
public record RouteDomain(
    String routeDomainId,      // "rd-main" — ID único
    String virtualNetworkId,   // "vn-abc123" — qual rede pertence
    List<RouteEntry> routes,   // lista de rotas (sempre inclui a rota LOCAL)
    boolean isDefault,         // true se é a tabela principal da VirtualNetwork
    long createdAt             // timestamp de criação
) implements IntentElement {}
```

Cada `RouteEntry` mapeia um CIDR de destino para um `NextHopType`:

```java
public record RouteEntry(
    CidrBlock destinationCidr, // para onde se aplica: "10.0.0.0/16"
    NextHopIntent nextHop      // o que fazer: LOCAL, GATEWAY, PEERING, BLACKHOLE
) {}
```

Os quatro tipos de next hop:

| Tipo | Significado |
|------|-------------|
| `LOCAL` | Destino dentro da mesma VirtualNetwork — encaminhar via overlay |
| `GATEWAY` | Destino externo — encaminhar para um gateway de saída |
| `PEERING` | Destino em outra VirtualNetwork pareada |
| `BLACKHOLE` | Descartar silenciosamente — rota de bloqueio explícita |

#### A rota LOCAL imutável

O `RouteDomain` padrão é criado automaticamente com a `VirtualNetwork` e contém uma **rota LOCAL imutável** cobrindo o CIDR da rede:

```
VirtualNetwork CIDR: 10.0.0.0/16
Rota LOCAL automática: 10.0.0.0/16 → LOCAL
```

Essa rota não pode ser removida nem substituída. Ela garante que todo tráfego intra-VPC seja sempre roteado localmente, independente de outras rotas adicionadas pelo tenant.

O algoritmo de roteamento usa **LPM (Longest Prefix Match)**: a rota mais específica (maior prefixo) vence. Se o tenant adicionar `10.0.1.0/24 → BLACKHOLE`, pacotes para `10.0.1.5` serão descartados (a `/24` é mais específica que a `/16`), mas pacotes para `10.0.2.5` continuam sendo roteados via LOCAL (só a `/16` corresponde).

---

### 3.6 `SecurityGroup` — O Porteiro Stateful

#### Analogia

Um `SecurityGroup` é o **porteiro stateful** do Attachment. Ele é stateful porque **lembra quem entrou**: se uma conexão TCP foi permitida na entrada, o tráfego de retorno é automaticamente permitido na saída — sem precisar de regra explícita. O porteiro reconhece o rosto de quem já passou pela catraca.

#### O record comentado

```java
public record SecurityGroup(
    String securityGroupId,          // "sg-web" — ID único
    String virtualNetworkId,         // "vn-abc123" — qual rede pertence
    String groupName,                // "web-servers" — nome descritivo
    String description,              // "Permite HTTP/HTTPS de qualquer origem"
    List<SecurityGroupRule> ingressRules, // regras de entrada
    List<SecurityGroupRule> egressRules,  // regras de saída
    boolean isDefault,               // true se é o SG padrão da VirtualNetwork
    long createdAt                   // timestamp de criação
) implements IntentElement {}
```

Cada regra define o que é permitido:

```java
public record SecurityGroupRule(
    String ruleId,        // "rule-001"
    String protocol,      // "tcp", "udp", "icmp", "-1" (todos)
    int portRangeStart,   // 80 (HTTP)
    int portRangeEnd,     // 443 (HTTPS)
    CidrBlock cidrBlock,  // 0.0.0.0/0 (qualquer origem)
    RuleAction action     // ALLOW ou DENY
) {}
```

#### Invariantes e comportamento

1. **Deny implícito**: pacotes sem correspondência em nenhuma regra ALLOW são descartados. Não existe "ALLOW ALL" implícito.
2. **União de grupos**: um Attachment pode ter múltiplos SecurityGroups. As regras de todos são avaliadas como **OR lógico** — basta uma regra ALLOW em qualquer grupo para o pacote passar.
3. **Stateful via ConntrackTable**: o `SecurityGroupHandler` consulta a `ConntrackTable` antes de avaliar regras. Se o pacote é tráfego de retorno de uma conexão já estabelecida, ele passa sem avaliação de regras. Veremos isso em detalhe na Seção 8.

---

### 3.7 `NetworkAcl` — A Lista de Acesso Stateless

#### Analogia

Uma `NetworkAcl` é a **lista de acesso stateless** no perímetro da Subnet. Ao contrário do porteiro (SecurityGroup), ela é stateless: **não lembra quem entrou**. Cada pacote é avaliado do zero, independentemente de conexões anteriores. É como um segurança que verifica o documento de cada pessoa toda vez que passa pela porta — mesmo que já tenha visto aquela pessoa antes.

#### O record comentado

```java
public record NetworkAcl(
    String networkAclId,               // "nacl-001" — ID único
    String virtualNetworkId,           // "vn-abc123" — qual rede pertence
    List<NetworkAclRule> ingressRules, // regras de entrada, ordenadas por ruleNumber
    List<NetworkAclRule> egressRules,  // regras de saída, ordenadas por ruleNumber
    boolean isDefault,                 // true se é a NACL padrão da VirtualNetwork
    long createdAt                     // timestamp de criação
) implements IntentElement {}
```

Cada regra tem um número que define a prioridade:

```java
public record NetworkAclRule(
    int ruleNumber,         // 100 — menor número = maior prioridade
    RuleDirection direction,// INGRESS ou EGRESS
    String protocol,        // "tcp", "udp", "icmp", "-1"
    int portRangeStart,     // 0
    int portRangeEnd,       // 65535
    CidrBlock cidrBlock,    // 10.0.0.0/8
    RuleAction action       // ALLOW ou DENY
) {}
```

#### Avaliação por ruleNumber crescente

As regras são avaliadas em ordem crescente de `ruleNumber`. A **primeira correspondência vence** — as demais são ignoradas. Isso é diferente dos SecurityGroups, onde todas as regras são avaliadas como OR.

```
Exemplo de NACL com regras conflitantes:
  ruleNumber=100: DENY  tcp 0.0.0.0/0 porta 22
  ruleNumber=200: ALLOW tcp 0.0.0.0/0 porta 22
  ruleNumber=32767: DENY -1 0.0.0.0/0 (catch-all implícito)

Pacote: TCP porta 22 de 10.0.0.5
→ Avalia ruleNumber=100: corresponde → DENY → pacote descartado
→ ruleNumber=200 nunca é avaliada
```

A regra `ruleNumber=32767` é a **catch-all implícita**: nega todo tráfego que não correspondeu a nenhuma regra anterior. A NACL padrão criada com a `VirtualNetwork` tem regras ALLOW ALL antes dessa catch-all, efetivamente permitindo todo tráfego.

---

### 3.8 `NetworkContext` — A Chave de Identidade de um Fluxo

```java
// NetworkContext.java — a "chave de identidade" de um fluxo
public record NetworkContext(
    int vni,            // 1001 — em qual rede virtual estamos
    String attachmentId // "att-001" — de qual interface saiu/chegou o pacote
) {}
```

O `NetworkContext` é o **passaporte** de um pacote no sistema. Ele responde duas perguntas fundamentais:

1. **Em qual namespace de rede estamos?** → `vni` garante que pacotes de tenants diferentes nunca se misturem, mesmo com IPs idênticos.
2. **De qual interface veio o pacote?** → `attachmentId` permite buscar o `CompiledAttachmentState` com todas as regras compiladas para aquele attachment específico.

O `ClassificationHandler` (primeiro da pipeline) é responsável por derivar o `NetworkContext` a partir do pacote recebido. Sem esse contexto, nenhuma decisão de roteamento ou segurança pode ser tomada.

---

### 3.9 Diagrama ER — Relações entre Entidades

```mermaid
erDiagram
    VirtualNetwork {
        string virtualNetworkId PK
        string accountId
        int vni
        string cidrBlock
        string defaultRouteDomainId FK
        string defaultSecurityGroupId FK
        string defaultNetworkAclId FK
        string region
        long createdAt
    }

    Subnet {
        string subnetId PK
        string virtualNetworkId FK
        string cidrBlock
        string availabilityZone
        string routeDomainId FK
        string networkAclId FK
        long createdAt
    }

    Attachment {
        string attachmentId PK
        string subnetId FK
        string virtualNetworkId FK
        string availabilityZone
        string privateIpAddress
        string macAddress
        boolean isPrimary
        string workloadId
        long createdAt
    }

    RouteDomain {
        string routeDomainId PK
        string virtualNetworkId FK
        boolean isDefault
        long createdAt
    }

    RouteEntry {
        string destinationCidr
        string nextHopType
        string nextHopTarget
    }

    SecurityGroup {
        string securityGroupId PK
        string virtualNetworkId FK
        string groupName
        boolean isDefault
        long createdAt
    }

    SecurityGroupRule {
        string ruleId PK
        string protocol
        int portRangeStart
        int portRangeEnd
        string cidrBlock
        string action
    }

    NetworkAcl {
        string networkAclId PK
        string virtualNetworkId FK
        boolean isDefault
        long createdAt
    }

    NetworkAclRule {
        int ruleNumber PK
        string direction
        string protocol
        int portRangeStart
        int portRangeEnd
        string cidrBlock
        string action
    }

    VirtualNetwork ||--o{ Subnet : "contém"
    VirtualNetwork ||--|| RouteDomain : "tem padrão"
    VirtualNetwork ||--|| SecurityGroup : "tem padrão"
    VirtualNetwork ||--|| NetworkAcl : "tem padrão"
    VirtualNetwork ||--o{ RouteDomain : "possui"
    VirtualNetwork ||--o{ SecurityGroup : "possui"
    VirtualNetwork ||--o{ NetworkAcl : "possui"

    Subnet ||--o{ Attachment : "hospeda"
    Subnet }o--|| RouteDomain : "usa"
    Subnet }o--|| NetworkAcl : "usa"

    Attachment }o--o{ SecurityGroup : "associado a"

    RouteDomain ||--o{ RouteEntry : "contém"
    SecurityGroup ||--o{ SecurityGroupRule : "contém"
    NetworkAcl ||--o{ NetworkAclRule : "contém"
```

#### Lendo o diagrama

- Uma `VirtualNetwork` **contém** zero ou mais `Subnet`s, mas cada `Subnet` pertence a exatamente uma `VirtualNetwork`.
- Uma `Subnet` **usa** exatamente um `RouteDomain` e uma `NetworkAcl` (que podem ser compartilhados entre Subnets).
- Um `Attachment` **pertence** a exatamente uma `Subnet`, mas pode estar **associado** a múltiplos `SecurityGroup`s.
- `RouteDomain`, `SecurityGroup` e `NetworkAcl` pertencem a uma `VirtualNetwork` e podem ser compartilhados entre recursos dentro dela.

> Na próxima seção, veremos como o `VpcService` orquestra a criação dessas entidades, garantindo todas as invariantes descritas aqui.

---

## Seção 4: Intent Plane — VpcService em Detalhe

O `VpcService` é a **fachada** (padrão Facade, GoF) do Intent Plane. Ele é o único ponto de entrada para criar, modificar e deletar recursos de rede. Internamente, ele coordena repositórios, o `LockManager`, o `MappingService` e o `RuleCompiler` — mas o chamador não precisa saber nada disso.

```java
// VpcService.java — campos que revelam as dependências coordenadas
public class VpcService {
    private final VirtualNetworkRepository virtualNetworkRepository;
    private final SubnetRepository subnetRepository;
    private final AttachmentRepository attachmentRepository;
    private final RouteDomainRepository routeDomainRepository;
    private final SecurityGroupRepository securityGroupRepository;
    private final NetworkAclRepository networkAclRepository;
    private final LockManager lockManager;          // alocação atômica de VNI
    private final MappingService mappingService;    // registro no overlay (nullable)
    private RuleCompiler ruleCompiler;              // compilação de regras (nullable)
    private PolicyEnforcementPoint pep;             // enforcement IAM (nullable)
    private final List<TopologyEventObserver> topologyObservers; // padrão Observer
}
```

As dependências `mappingService`, `ruleCompiler` e `pep` são **opcionais** (nullable): quando ausentes, o serviço funciona em modo reduzido — útil para testes unitários que não precisam do Control Plane completo.

---

### 4.1 `createVirtualNetwork` — Fluxo Anotado

Criar uma `VirtualNetwork` envolve cinco passos distintos. Vamos percorrê-los com o código real anotado:

```java
public VirtualNetwork createVirtualNetwork(String accountId, String cidr, String region) {

    // ── Passo 1: Validação do CIDR ──────────────────────────────────────────
    // CidrBlock.parse() lança IllegalArgumentException se o formato for inválido.
    CidrBlock cidrBlock = CidrBlock.parse(cidr);

    // Rejeita endereços públicos: apenas RFC 1918 é permitido.
    if (!cidrBlock.isRfc1918()) {
        throw new IllegalArgumentException(
                "CIDR '" + cidr + "' is not within RFC 1918 private ranges "
                + "(10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16)");
    }
    // Rejeita prefixos fora do intervalo /16–/28.
    if (!cidrBlock.hasValidPrefixLength()) {
        throw new IllegalArgumentException(
                "CIDR '" + cidr + "' has invalid prefix length /" + cidrBlock.prefixLength()
                + "; must be between /16 and /28");
    }

    // ── Passo 2: Aquisição de lock para alocação atômica de VNI ─────────────
    // Um holderId único identifica esta instância do serviço nesta tentativa.
    String holderId = "vpc-service-" + UUID.randomUUID();
    LockResult lockResult = lockManager.acquire(VNI_LOCK_KEY, holderId, VNI_LOCK_DURATION_MS);
    if (!lockResult.acquired()) {
        throw new IllegalStateException(
                "Failed to acquire VNI allocation lock: " + lockResult.reason());
    }

    int vni;
    try {
        // allocateVni() varre o espaço [1, 16777215] e retorna o primeiro VNI livre.
        // Executado dentro do bloco protegido pelo lock.
        vni = allocateVni();
    } finally {
        // O lock é sempre liberado — mesmo se allocateVni() lançar exceção.
        lockManager.release(VNI_LOCK_KEY, holderId);
    }

    long now = System.currentTimeMillis();
    String vnId  = UUID.randomUUID().toString();
    String rdId  = UUID.randomUUID().toString();
    String sgId  = UUID.randomUUID().toString();
    String naclId = UUID.randomUUID().toString();

    // ── Passo 3: Criação do RouteDomain padrão com rota LOCAL ───────────────
    // A rota LOCAL cobre o CIDR inteiro da VN: todo tráfego intra-VPC é roteado
    // localmente pelo overlay. Essa rota é imutável — não pode ser removida.
    RouteEntry localRoute = new RouteEntry(
            cidrBlock, new NextHopIntent(NextHopType.LOCAL, null));
    RouteDomain defaultRd = new RouteDomain(rdId, vnId, List.of(localRoute), true, now);

    // ── Passo 4: Criação do SecurityGroup padrão (regras vazias) ────────────
    // O SG padrão começa sem regras: deny implícito em tudo.
    // O tenant adiciona regras explicitamente depois.
    SecurityGroup defaultSg = new SecurityGroup(
            sgId, vnId, "default", "Default security group",
            List.of(), List.of(), true, now);

    // ── Passo 5: Criação da NetworkAcl padrão (ALLOW ALL + catch-all DENY) ──
    // A NACL padrão permite todo tráfego (ruleNumber=100 ALLOW ALL) mas termina
    // com a catch-all obrigatória (ruleNumber=32767 DENY ALL).
    // Isso garante que toda NACL tenha sempre uma regra de negação final.
    CidrBlock allCidr = CidrBlock.parse("0.0.0.0/0");
    NetworkAclRule allowIngress = new NetworkAclRule(
            100, RuleDirection.INGRESS, "-1", 0, 65535, allCidr, RuleAction.ALLOW);
    NetworkAclRule denyIngress  = new NetworkAclRule(
            32767, RuleDirection.INGRESS, "-1", 0, 65535, allCidr, RuleAction.DENY);
    NetworkAclRule allowEgress  = new NetworkAclRule(
            100, RuleDirection.EGRESS, "-1", 0, 65535, allCidr, RuleAction.ALLOW);
    NetworkAclRule denyEgress   = new NetworkAclRule(
            32767, RuleDirection.EGRESS, "-1", 0, 65535, allCidr, RuleAction.DENY);
    NetworkAcl defaultNacl = new NetworkAcl(
            naclId, vnId,
            List.of(allowIngress, denyIngress),
            List.of(allowEgress, denyEgress),
            true, now);

    // Monta a VirtualNetwork referenciando os IDs dos recursos padrão.
    VirtualNetwork vn = new VirtualNetwork(
            vnId, accountId, vni, cidrBlock, rdId, sgId, naclId, region, now);

    // Persiste na ordem correta: recursos dependentes antes da VN.
    routeDomainRepository.save(defaultRd);
    securityGroupRepository.save(defaultSg);
    networkAclRepository.save(defaultNacl);
    virtualNetworkRepository.save(vn);

    return vn;
}
```

#### Por que o LockManager é necessário?

Sem o lock, dois threads concorrentes poderiam executar `allocateVni()` simultaneamente e ambos encontrar o mesmo VNI livre — resultando em duas `VirtualNetwork`s com o mesmo VNI. Isso quebraria o isolamento multi-tenant: pacotes de um tenant seriam entregues ao outro.

```
Sem lock — race condition:
  Thread A: varre VNIs → encontra VNI=1001 livre
  Thread B: varre VNIs → encontra VNI=1001 livre  ← mesmo VNI!
  Thread A: salva VN com VNI=1001
  Thread B: salva VN com VNI=1001  ← colisão silenciosa
  Resultado: dois tenants com VNI=1001 → isolamento quebrado

Com lock:
  Thread A: acquire("vpc:vni-allocation") → granted
  Thread B: acquire("vpc:vni-allocation") → rejected (lock held by Thread A)
  Thread A: aloca VNI=1001, salva, release()
  Thread B: acquire("vpc:vni-allocation") → granted (lock livre agora)
  Thread B: aloca VNI=1002 (1001 já está em uso)
  Resultado: VNIs únicos garantidos
```

O `LockManager` usa um `LockRepository` para persistir o lease e um `AtomicLong` para gerar `FencingToken`s monotônicos. O fencing token protege contra o cenário de "lock expirado mas holder antigo ainda operando": qualquer operação com token obsoleto é rejeitada.

```java
// LockManager.java — acquire com fencing token
public synchronized LockResult acquire(String key, String holderId, long leaseDurationMs) {
    Optional<Lease> existing = lockRepository.findByKey(key);

    if (existing.isPresent() && !existing.get().isExpired()) {
        Lease activeLease = existing.get();
        if (activeLease.getHolderId().equals(holderId)) {
            return LockResult.granted(activeLease); // re-aquisição pelo mesmo holder
        }
        return LockResult.rejected(
                "Lock for key '" + key + "' is held by '" + activeLease.getHolderId() + "'");
    }

    // Lock livre ou expirado — concede com novo fencing token
    FencingToken token = new FencingToken(fencingTokenCounter.incrementAndGet());
    long now = System.currentTimeMillis();
    Lease lease = new Lease(key, holderId, token, now + leaseDurationMs, now);
    lockRepository.save(lease);
    return LockResult.granted(lease);
}
```

O `VpcService` usa o lock com duração de **5 segundos** (`VNI_LOCK_DURATION_MS = 5_000L`) — tempo suficiente para varrer o espaço de VNIs e persistir a `VirtualNetwork`. O bloco `try/finally` garante que o lock seja sempre liberado, mesmo em caso de exceção.

---

### 4.2 `createSubnet` — Validação em Três Camadas

Criar uma `Subnet` é mais simples que criar uma `VirtualNetwork` — não há lock, não há alocação de VNI. Mas há três validações obrigatórias que garantem a integridade do espaço de endereçamento:

```java
public Subnet createSubnet(String virtualNetworkId, String cidr, String az,
                            String routeDomainId, String networkAclId) {

    // Busca a VN pai — lança exceção se não existir.
    VirtualNetwork vn = virtualNetworkRepository.findById(virtualNetworkId)
            .orElseThrow(() -> new IllegalArgumentException(
                    "VirtualNetwork not found: " + virtualNetworkId));

    CidrBlock subnetCidr = CidrBlock.parse(cidr);

    // ── Validação 1: Containment ─────────────────────────────────────────────
    // O CIDR da Subnet deve estar completamente dentro do CIDR da VN.
    // Ex: 10.0.1.0/24 é válida dentro de 10.0.0.0/16.
    //     192.168.1.0/24 seria rejeitada — não pertence ao espaço da VN.
    if (!subnetCidr.isContainedIn(vn.cidrBlock())) {
        throw new IllegalArgumentException(
                "Subnet CIDR " + cidr + " is not contained within VirtualNetwork CIDR "
                + vn.cidrBlock().cidr());
    }

    // ── Validação 2: Overlap detection ──────────────────────────────────────
    // Nenhuma Subnet existente na mesma VN pode se sobrepor com a nova.
    // Ex: se 10.0.1.0/24 já existe, 10.0.1.128/25 seria rejeitada
    //     (a /25 está dentro da /24 — elas se sobrepõem).
    for (Subnet existing : subnetRepository.findByVirtualNetworkId(virtualNetworkId)) {
        if (subnetCidr.overlaps(existing.cidrBlock())) {
            throw new IllegalArgumentException(
                    "Subnet CIDR " + cidr + " overlaps with existing subnet "
                    + existing.subnetId() + " (" + existing.cidrBlock().cidr() + ")");
        }
    }

    // ── Validação 3: AZ binding — RouteDomain e NetworkAcl devem existir ────
    // O routeDomainId e networkAclId são validados por existência.
    // A AZ em si é apenas uma string — o sistema não valida se a AZ existe
    // na plataforma; isso é responsabilidade da camada de compute.
    routeDomainRepository.findById(routeDomainId)
            .orElseThrow(() -> new IllegalArgumentException(
                    "RouteDomain not found: " + routeDomainId));
    networkAclRepository.findById(networkAclId)
            .orElseThrow(() -> new IllegalArgumentException(
                    "NetworkAcl not found: " + networkAclId));

    String subnetId = UUID.randomUUID().toString();
    long now = System.currentTimeMillis();
    Subnet subnet = new Subnet(
            subnetId, virtualNetworkId, subnetCidr, az, routeDomainId, networkAclId, now);
    subnetRepository.save(subnet);
    return subnet;
}
```

A sobrecarga simplificada `createSubnet(virtualNetworkId, cidr, az)` usa automaticamente o `defaultRouteDomainId` e `defaultNetworkAclId` da `VirtualNetwork` — o caminho feliz para a maioria dos casos de uso.

---

### 4.3 `createAttachment` — Alocação de IP e Geração de MAC

Criar um `Attachment` é a operação mais rica do Intent Plane: ela aloca um IP, gera um MAC, registra o mapeamento no overlay e dispara a compilação de regras.

```java
public Attachment createAttachment(String subnetId, List<String> securityGroupIds,
                                   boolean isPrimary) {

    Subnet subnet = subnetRepository.findById(subnetId)
            .orElseThrow(() -> new IllegalArgumentException("Subnet not found: " + subnetId));

    VirtualNetwork vn = virtualNetworkRepository.findById(subnet.virtualNetworkId())
            .orElseThrow(() -> new IllegalArgumentException(
                    "VirtualNetwork not found: " + subnet.virtualNetworkId()));

    // Se nenhum SG foi especificado, usa o SG padrão da VN.
    // Todo Attachment tem ao menos um SecurityGroup — nunca lista vazia.
    List<String> resolvedSgIds = (securityGroupIds == null || securityGroupIds.isEmpty())
            ? List.of(vn.defaultSecurityGroupId())
            : securityGroupIds;

    // ── Alocação de IP ───────────────────────────────────────────────────────
    // Itera de firstUsable (networkAddress + 4) até broadcast - 1.
    // Os primeiros 4 endereços são reservados (rede, gateway, DNS, reservado).
    // O último endereço (broadcast) também é reservado.
    //
    // Exemplo para 10.0.1.0/24:
    //   networkAddress = 10.0.1.0  (reservado — endereço de rede)
    //   +1 = 10.0.1.1              (reservado — gateway)
    //   +2 = 10.0.1.2              (reservado — DNS)
    //   +3 = 10.0.1.3              (reservado — uso futuro)
    //   firstUsable = 10.0.1.4     ← primeiro candidato
    //   ...
    //   broadcast - 1 = 10.0.1.254 ← último candidato
    //   broadcast = 10.0.1.255     (reservado — broadcast)
    CidrBlock cidr = subnet.cidrBlock();
    int firstUsable = cidr.networkAddress() + 4;
    int broadcast   = cidr.broadcastAddress();
    String allocatedIp = null;
    for (int ip = firstUsable; ip < broadcast; ip++) {
        String candidate = CidrBlock.intToIp(ip);
        // Verifica se o IP já está em uso por outro Attachment na mesma Subnet.
        if (!attachmentRepository.existsByIpInSubnet(subnetId, candidate)) {
            allocatedIp = candidate;
            break;
        }
    }
    if (allocatedIp == null) {
        throw new IllegalStateException("No available IP addresses in subnet: " + subnetId);
    }

    // ── Geração de MAC ───────────────────────────────────────────────────────
    // Prefixo 02: indica endereço administrado localmente (bit U/L = 1) e unicast
    // (bit I/G = 0). Os 5 bytes restantes são aleatórios.
    // Isso garante unicidade sem coordenação central e facilita debugging
    // (o prefixo 02: identifica imediatamente MACs gerados pelo sistema).
    Random random = new Random();
    byte[] macBytes = new byte[5];
    random.nextBytes(macBytes);
    String macAddress = String.format("02:%02x:%02x:%02x:%02x:%02x",
            macBytes[0] & 0xFF, macBytes[1] & 0xFF, macBytes[2] & 0xFF,
            macBytes[3] & 0xFF, macBytes[4] & 0xFF);

    String attachmentId = UUID.randomUUID().toString();
    long now = System.currentTimeMillis();
    Attachment attachment = new Attachment(
            attachmentId, subnetId, vn.virtualNetworkId(), subnet.availabilityZone(),
            allocatedIp, macAddress, resolvedSgIds, isPrimary, null, now);
    attachmentRepository.save(attachment);

    // ── Registro no MappingService (Control Plane) ───────────────────────────
    // Registra o par (VNI, IP) → "local" no overlay.
    // "local" indica que este Attachment está neste nó — o ForwardingHandler
    // usa esse mapeamento para saber para onde encaminhar pacotes.
    if (mappingService != null) {
        mappingService.register(vn.vni(), allocatedIp, "local");
    }

    // ── Compilação de regras (Control Plane) ─────────────────────────────────
    // O RuleCompiler percorre a árvore de entidades do Attachment e produz
    // um CompiledAttachmentState — o snapshot imutável que o Data Plane consome.
    if (ruleCompiler != null) {
        ruleCompiler.compile(attachment);
    }

    // ── Emissão de TopologyEvent (padrão Observer) ───────────────────────────
    // Notifica todos os observers registrados (ex: VpcNetworkProvider do compute).
    emitTopologyEvent(new TopologyEvent(EventType.ATTACHMENT_CREATED, attachmentId, now));

    return attachment;
}
```

#### Sequência de chamadas após criar um Attachment

```mermaid
sequenceDiagram
    participant C as Chamador
    participant VS as VpcService
    participant AR as AttachmentRepository
    participant MS as MappingService
    participant RC as RuleCompiler
    participant OB as TopologyObservers

    C->>VS: createAttachment(subnetId, sgIds, isPrimary)
    VS->>VS: valida Subnet e VN
    VS->>VS: aloca IP (loop firstUsable → broadcast-1)
    VS->>VS: gera MAC (02:xx:xx:xx:xx:xx)
    VS->>AR: save(attachment)
    VS->>MS: register(vni, ip, "local")
    VS->>RC: compile(attachment)
    VS->>OB: onTopologyEvent(ATTACHMENT_CREATED)
    VS-->>C: Attachment
```

---

### 4.4 Authorized Overloads — Enforcement IAM com `Principal`

O `VpcService` expõe dois conjuntos de métodos para cada operação:

| Versão | Assinatura | Quando usar |
|--------|-----------|-------------|
| **Interna** | `createVirtualNetwork(accountId, cidr, region)` | Chamadas internas, testes, automação sem contexto de usuário |
| **Autorizada** | `createVirtualNetwork(principal, accountId, cidr, region)` | Chamadas externas com contexto de usuário autenticado |

A versão autorizada simplesmente verifica a permissão IAM e delega para a versão interna:

```java
// VpcService.java — overload autorizado para createVirtualNetwork
public VirtualNetwork createVirtualNetwork(Principal principal, String accountId,
                                           String cidr, String region) {
    // Verifica se o principal tem permissão "vpc:CreateVirtualNetwork" na conta.
    VpcAuthorizationHelper.authorizeCreate(pep, principal, accountId, "vpc:CreateVirtualNetwork");
    // Delega para a implementação interna — sem duplicação de lógica.
    return createVirtualNetwork(accountId, cidr, region);
}

// Overload autorizado para createSubnet — verifica permissão no recurso pai (VN)
public Subnet createSubnet(Principal principal, String virtualNetworkId,
                            String cidr, String az) {
    VirtualNetwork vn = virtualNetworkRepository.findById(virtualNetworkId)
            .orElseThrow(() -> new IllegalArgumentException(
                    "VirtualNetwork not found: " + virtualNetworkId));
    VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
            "vpc:CreateSubnet", "vpc:virtual-network", virtualNetworkId);
    return createSubnet(virtualNetworkId, cidr, az);
}

// Overload autorizado para createAttachment — verifica permissão na Subnet
public Attachment createAttachment(Principal principal, String subnetId,
                                   List<String> securityGroupIds, boolean isPrimary) {
    Subnet subnet = subnetRepository.findById(subnetId)
            .orElseThrow(() -> new IllegalArgumentException("Subnet not found: " + subnetId));
    VirtualNetwork vn = virtualNetworkRepository.findById(subnet.virtualNetworkId())
            .orElseThrow(() -> new IllegalArgumentException(
                    "VirtualNetwork not found: " + subnet.virtualNetworkId()));
    VpcAuthorizationHelper.authorizeResource(pep, principal, vn.accountId(),
            "vpc:CreateAttachment", "vpc:subnet", subnetId);
    return createAttachment(subnetId, securityGroupIds, isPrimary);
}
```

#### Como `VpcAuthorizationHelper.authorizeResource` funciona

O helper constrói um `URN` (Uniform Resource Name) que identifica o recurso de forma única na plataforma e delega ao `PolicyEnforcementPoint` (PEP):

```java
// VpcAuthorizationHelper.java — método central de enforcement
public static void authorizeResource(PolicyEnforcementPoint pep,
                                     Principal principal,
                                     String accountId,
                                     String action,
                                     String resourceType,
                                     String resourceId) {
    enforceAction(pep, principal, action, accountId, resourceType, resourceId);
}

private static void enforceAction(PolicyEnforcementPoint pep, Principal principal,
                                  String action, String accountId,
                                  String resourceType, String resourceId) {
    if (pep == null) {
        return; // sem PEP configurado → enforcement desabilitado (modo interno/teste)
    }
    // Constrói o URN: "mycloud:accountId:resourceType:resourceId"
    // Ex: "mycloud:tenant-xyz:vpc:subnet:subnet-001"
    URN resource = new URN(ORG_ID, accountId, resourceType, resourceId);
    AuthorizationRequest authReq = new AuthorizationRequest(
            principal, action, resource, Map.of());
    try {
        pep.enforce(authReq); // lança AccessDeniedException se negado
    } catch (AccessDeniedException e) {
        throw new SecurityException(
                "Access denied for action '" + action + "': " + e.getMessage(), e);
    }
}
```

O padrão é elegante: quando `pep == null`, o enforcement é silenciosamente ignorado. Isso permite que o mesmo `VpcService` seja usado em testes unitários (sem PEP) e em produção (com PEP configurado via `setPolicyEnforcementPoint(pep)`).

---

### 4.5 `TopologyEvent` — Notificando Consumidores

Quando o estado da topologia muda, o `VpcService` emite um `TopologyEvent` para todos os observers registrados. Isso implementa o padrão **Observer** (GoF) — o `VpcService` é o *subject* e os consumidores (como o `VpcNetworkProvider` do módulo de compute) são os *observers*.

#### Os três tipos de evento

```java
// TopologyEvent.java
public record TopologyEvent(EventType type, String resourceId, long timestamp) {

    public enum EventType {
        /** Um novo Attachment foi criado e registrado no overlay. */
        ATTACHMENT_CREATED,
        /** Um Attachment existente foi removido do overlay. */
        ATTACHMENT_REMOVED,
        /** A configuração de uma Subnet mudou (ex: novo RouteDomain ou NetworkAcl). */
        SUBNET_CHANGED
    }
}
```

| Evento | Quando é emitido | `resourceId` contém |
|--------|-----------------|---------------------|
| `ATTACHMENT_CREATED` | Após `createAttachment()` persistir e registrar no overlay | `attachmentId` |
| `ATTACHMENT_REMOVED` | Após `deleteAttachment()` remover do repositório e do overlay | `attachmentId` |
| `SUBNET_CHANGED` | Após `associateSubnetToRouteDomain()` ou `associateSubnetToNetworkAcl()` | `subnetId` |

#### Registrando e recebendo eventos

```java
// TopologyEventObserver.java — interface do observer
public interface TopologyEventObserver {
    void onTopologyEvent(TopologyEvent event);
}

// Exemplo: observer que atualiza o estado de ENIs no módulo de compute
TopologyEventObserver computeObserver = event -> {
    switch (event.type()) {
        case ATTACHMENT_CREATED -> eniRegistry.onAttachmentCreated(event.resourceId());
        case ATTACHMENT_REMOVED -> eniRegistry.onAttachmentRemoved(event.resourceId());
        case SUBNET_CHANGED     -> eniRegistry.onSubnetChanged(event.resourceId());
    }
};

vpcService.addTopologyObserver(computeObserver);

// Para parar de receber eventos:
vpcService.removeTopologyObserver(computeObserver);
```

O `VpcService` usa uma `CopyOnWriteArrayList` para a lista de observers — thread-safe para leituras concorrentes (o caso comum) sem precisar de sincronização explícita.

---

### 4.6 Exemplo Completo: Criar VN → Subnet → Attachment

O trecho abaixo mostra o fluxo completo de criação de uma topologia simples, do zero até um `Attachment` pronto para receber tráfego:

```java
// Configuração do VpcService (tipicamente feita no bootstrap da aplicação)
VpcService vpcService = new VpcService(
        virtualNetworkRepository,
        subnetRepository,
        attachmentRepository,
        routeDomainRepository,
        securityGroupRepository,
        networkAclRepository,
        lockManager,
        mappingService);
vpcService.setRuleCompiler(ruleCompiler);

// ── Passo 1: Criar a VirtualNetwork ─────────────────────────────────────────
// O sistema aloca automaticamente um VNI único e cria RouteDomain,
// SecurityGroup e NetworkAcl padrão.
VirtualNetwork vn = vpcService.createVirtualNetwork(
        "tenant-acme",   // accountId
        "10.0.0.0/16",   // CIDR da rede privada
        "us-east-1");    // região

System.out.println("VN criada: " + vn.virtualNetworkId() + " (VNI=" + vn.vni() + ")");
// VN criada: vn-abc123 (VNI=1001)

// ── Passo 2: Criar uma Subnet na AZ "us-east-1a" ────────────────────────────
// O CIDR 10.0.1.0/24 está contido em 10.0.0.0/16 — validação passa.
// Usa o RouteDomain e NetworkAcl padrão da VN.
Subnet subnet = vpcService.createSubnet(
        vn.virtualNetworkId(),
        "10.0.1.0/24",
        "us-east-1a");

System.out.println("Subnet criada: " + subnet.subnetId() + " (" + subnet.cidrBlock().cidr() + ")");
// Subnet criada: subnet-001 (10.0.1.0/24)

// ── Passo 3: Criar um Attachment na Subnet ───────────────────────────────────
// O sistema aloca o primeiro IP disponível (10.0.1.4), gera um MAC,
// registra no MappingService e compila as regras via RuleCompiler.
Attachment attachment = vpcService.createAttachment(
        subnet.subnetId(),
        List.of(),  // usa o SecurityGroup padrão da VN
        true);      // isPrimary = true

System.out.println("Attachment criado: " + attachment.attachmentId());
System.out.println("  IP alocado: " + attachment.privateIpAddress());   // 10.0.1.4
System.out.println("  MAC gerado: " + attachment.macAddress());          // 02:xx:xx:xx:xx:xx
System.out.println("  AZ herdada: " + attachment.availabilityZone());   // us-east-1a

// ── Passo 4 (opcional): Associar a um workload ───────────────────────────────
// O Attachment pode existir sem workload — o workloadId é null até aqui.
// Quando a VM é criada, o compute associa o Attachment a ela.
Attachment attached = vpcService.attachToWorkload(
        attachment.attachmentId(),
        "vm-xyz-001");

System.out.println("Workload associado: " + attached.workloadId()); // vm-xyz-001

// ── Com Principal (versão autorizada) ────────────────────────────────────────
// Em produção, use os overloads com Principal para enforcement IAM.
Principal caller = new Principal("user-alice", "tenant-acme");

VirtualNetwork vnAuthorized = vpcService.createVirtualNetwork(
        caller,
        "tenant-acme",
        "10.1.0.0/16",
        "us-east-1");
// Lança SecurityException se "user-alice" não tiver permissão "vpc:CreateVirtualNetwork"
```

> Na próxima seção, veremos como o `RuleCompiler` transforma o `Attachment` recém-criado em um `CompiledAttachmentState` — o snapshot otimizado que o Data Plane usa para processar pacotes sem consultar o estado declarativo.

---

## Seção 5: Control Plane — RuleCompiler (Padrão Visitor)

Na seção anterior, vimos como o `VpcService` cria entidades declarativas e, ao final de `createAttachment`, chama `ruleCompiler.compile(attachment)`. Esta seção explica o que acontece dentro dessa chamada: como o `RuleCompiler` transforma o estado declarativo em um `CompiledAttachmentState` — o snapshot otimizado que o Data Plane consome para processar pacotes sem nunca consultar o Intent Plane.

---

### 5.1 O Padrão Visitor — A Analogia do Inspetor Sanitário

#### A analogia

Imagine um **inspetor sanitário** que precisa avaliar diferentes tipos de estabelecimentos: restaurantes, farmácias e escolas. Cada tipo tem um checklist diferente:

- **Restaurante**: temperatura dos alimentos, higiene da cozinha, validade dos produtos.
- **Farmácia**: armazenamento de medicamentos, controle de temperatura, licenças.
- **Escola**: qualidade da merenda, higiene dos banheiros, ventilação das salas.

O inspetor poderia perguntar a cada estabelecimento: "você é um restaurante, uma farmácia ou uma escola?" e então aplicar o checklist correto. Mas isso acoplaria o inspetor à lógica interna de cada tipo de estabelecimento.

A solução elegante é o **padrão Visitor**: cada estabelecimento sabe o que ele é e convida o inspetor a entrar da forma correta:

```
Restaurante.accept(inspetor) → inspetor.visitarRestaurante(this)
Farmácia.accept(inspetor)    → inspetor.visitarFarmácia(this)
Escola.accept(inspetor)      → inspetor.visitarEscola(this)
```

O inspetor implementa um método diferente para cada tipo. O estabelecimento não precisa saber o que o inspetor vai fazer — ele apenas abre a porta. O inspetor não precisa saber como identificar cada tipo — o próprio estabelecimento faz o despacho.

#### No módulo VPC

O `RuleCompiler` é o inspetor. As entidades (`VirtualNetwork`, `Subnet`, `RouteDomain`, `SecurityGroup`, `NetworkAcl`, `Attachment`) são os estabelecimentos. Cada entidade implementa `IntentElement` e sabe como convidar o compilador:

```java
// IntentElement.java — interface Element do padrão Visitor (GoF)
public interface IntentElement {
    void accept(IntentVisitor visitor);
}
```

```java
// IntentVisitor.java — interface Visitor (GoF)
// O RuleCompiler implementa esta interface para produzir CompiledAttachmentState
public interface IntentVisitor {
    void visit(VirtualNetwork vn);
    void visit(Subnet subnet);
    void visit(RouteDomain routeDomain);
    void visit(SecurityGroup sg);
    void visit(NetworkAcl nacl);
    void visit(Attachment attachment);
}
```

Cada entidade implementa `accept()` com uma única linha — o despacho duplo (*double dispatch*):

```java
// VirtualNetwork.java — implementação de accept()
@Override
public void accept(IntentVisitor visitor) {
    visitor.visit(this);  // "Sou uma VirtualNetwork — entre e faça seu trabalho"
}

// Subnet.java
@Override
public void accept(IntentVisitor visitor) {
    visitor.visit(this);  // "Sou uma Subnet"
}

// SecurityGroup.java
@Override
public void accept(IntentVisitor visitor) {
    visitor.visit(this);  // "Sou um SecurityGroup"
}
// ... e assim por diante para cada entidade
```

#### Por que o Visitor desacopla o algoritmo das entidades

Sem o Visitor, o `RuleCompiler` precisaria de um `instanceof` gigante:

```java
// ❌ Sem Visitor — acoplamento forte, violação do Open/Closed Principle
if (element instanceof VirtualNetwork vn) {
    // lógica de compilação para VN
} else if (element instanceof Subnet subnet) {
    // lógica de compilação para Subnet
} else if (element instanceof SecurityGroup sg) {
    // lógica de compilação para SG
}
// ... para cada tipo de entidade
```

Com o Visitor, o algoritmo de compilação fica **completamente separado** das entidades:

| Sem Visitor | Com Visitor |
|-------------|-------------|
| `RuleCompiler` conhece todos os tipos de entidade | Entidades conhecem apenas a interface `IntentVisitor` |
| Adicionar nova entidade exige modificar `RuleCompiler` | Adicionar nova entidade exige apenas implementar `accept()` |
| Adicionar novo algoritmo (ex: validador) exige modificar entidades | Adicionar novo algoritmo exige apenas nova implementação de `IntentVisitor` |
| Violação do Open/Closed Principle | Conforme com Open/Closed Principle |

Hoje o sistema tem apenas um `IntentVisitor` concreto: o `RuleCompiler`. Mas a interface permite adicionar outros no futuro — um `IntentValidator`, um `IntentSerializer`, um `IntentDiffer` — sem tocar nas entidades.


---

### 5.2 O Fluxo de Compilação Passo a Passo

#### O método `compile(Attachment)`

O método `compile()` é o coração do `RuleCompiler`. Ele percorre a árvore de entidades na ordem correta, acumulando estado em campos de contexto, e ao final produz um `CompiledAttachmentState` imutável e versionado.

```java
// RuleCompiler.java — campos de contexto de compilação
// Esses campos são resetados no início de cada compile() — não são thread-safe
private VirtualNetwork currentVn;       // capturado em visit(VirtualNetwork)
private Subnet currentSubnet;           // capturado em visit(Subnet)
private RouteDomain currentRouteDomain; // capturado em visit(RouteDomain)
private final List<SecurityGroupRule> accumulatedSgRules = new ArrayList<>();  // acumulado em visit(SecurityGroup)
private final List<NetworkAclRule>    accumulatedNaclRules = new ArrayList<>(); // acumulado em visit(NetworkAcl)
```

```java
public CompiledAttachmentState compile(Attachment attachment) {

    // ── Passo 0: Reset do contexto ───────────────────────────────────────────
    // Cada chamada a compile() começa do zero — sem resíduos de compilações anteriores.
    // IMPORTANTE: RuleCompiler não é thread-safe para chamadas concorrentes de compile().
    currentVn = null;
    currentSubnet = null;
    currentRouteDomain = null;
    accumulatedSgRules.clear();
    accumulatedNaclRules.clear();

    // ── Passo 1: Resolução das entidades necessárias ─────────────────────────
    // Falha rápido com mensagens descritivas se qualquer entidade estiver ausente.
    // Isso garante que o CompiledAttachmentState nunca seja produzido com dados incompletos.
    Subnet subnet = subnetRepo.findById(attachment.subnetId())
        .orElseThrow(() -> new IllegalStateException(
            "Subnet not found: " + attachment.subnetId()));

    VirtualNetwork vn = vnRepo.findById(subnet.virtualNetworkId())
        .orElseThrow(() -> new IllegalStateException(
            "VirtualNetwork not found: " + subnet.virtualNetworkId()));

    RouteDomain rd = routeDomainRepo.findById(subnet.routeDomainId())
        .orElseThrow(() -> new IllegalStateException(
            "RouteDomain not found: " + subnet.routeDomainId()));

    NetworkAcl nacl = naclRepo.findById(subnet.networkAclId())
        .orElseThrow(() -> new IllegalStateException(
            "NetworkAcl not found: " + subnet.networkAclId()));

    // ── Passo 2: Validação de invariante — ao menos um SecurityGroup ─────────
    // Um Attachment sem SecurityGroup é inválido: o deny implícito bloquearia
    // todo tráfego sem nenhuma regra para avaliar.
    if (attachment.securityGroupIds().isEmpty()) {
        throw new IllegalStateException(
            "Attachment must have at least one SecurityGroup: " + attachment.attachmentId());
    }

    // ── Passo 3: Travessia via Visitor — VN → Subnet → RouteDomain ──────────
    // Cada accept() dispara o visit() correspondente no RuleCompiler,
    // que captura o estado nos campos de contexto.
    vn.accept(this);      // → visit(VirtualNetwork): currentVn = vn
    subnet.accept(this);  // → visit(Subnet):         currentSubnet = subnet
    rd.accept(this);      // → visit(RouteDomain):    currentRouteDomain = rd

    // ── Passo 4: Travessia dos SecurityGroups — acumulação de regras ─────────
    // Cada SG contribui suas regras de ingress e egress para accumulatedSgRules.
    // A ordem dos SGs é a ordem da lista securityGroupIds do Attachment.
    for (String sgId : attachment.securityGroupIds()) {
        SecurityGroup sg = sgRepo.findById(sgId)
            .orElseThrow(() -> new IllegalStateException(
                "SecurityGroup not found: " + sgId));
        sg.accept(this);  // → visit(SecurityGroup): acumula regras em accumulatedSgRules
    }

    // ── Passo 5: Travessia da NetworkAcl ────────────────────────────────────
    nacl.accept(this);    // → visit(NetworkAcl): acumula regras em accumulatedNaclRules

    // ── Passo 6: Travessia do próprio Attachment ─────────────────────────────
    // O visit(Attachment) é um no-op — o contexto já foi capturado nos passos anteriores.
    // Existe para completude do protocolo Visitor.
    attachment.accept(this);

    // ── Passo 7: Construção do CompiledAttachmentState ───────────────────────
    // NetworkContext: par (VNI, attachmentId) — a chave de identidade do fluxo
    NetworkContext networkContext = new NetworkContext(vn.vni(), attachment.attachmentId());

    // CompiledRouteTable: rotas ordenadas por prefixo decrescente para LPM eficiente
    CompiledRouteTable routeTable = CompiledRouteTable.from(rd.routes());

    // Regras de SG: snapshot imutável (List.copyOf garante imutabilidade)
    List<SecurityGroupRule> sgRules = List.copyOf(accumulatedSgRules);

    // Regras de NACL: ordenadas por ruleNumber crescente (primeira correspondência vence)
    List<NetworkAclRule> naclRules = accumulatedNaclRules.stream()
        .sorted(Comparator.comparingInt(NetworkAclRule::ruleNumber))
        .collect(Collectors.toUnmodifiableList());

    // Versão monotônica: AtomicLong garante que cada compilação produz uma versão maior
    long version = versionCounter.incrementAndGet();
    long now = System.currentTimeMillis();

    CompiledAttachmentState state = new CompiledAttachmentState(
        attachment.attachmentId(), networkContext, routeTable, sgRules, naclRules, version, now);

    // Persiste o estado compilado para que o Data Plane possa consultá-lo
    compiledStateRepo.save(state);
    return state;
}
```

#### O contexto de compilação

Os campos de contexto (`currentVn`, `currentSubnet`, `currentRouteDomain`) são capturados pelos métodos `visit()` e ficam disponíveis para os `visit()` subsequentes:

```java
// RuleCompiler.java — métodos visit() que capturam contexto

@Override
public void visit(VirtualNetwork vn) {
    this.currentVn = vn;  // VNI e CIDR da rede ficam disponíveis para os próximos visits
}

@Override
public void visit(Subnet subnet) {
    this.currentSubnet = subnet;  // AZ e CIDR da subnet ficam disponíveis
}

@Override
public void visit(RouteDomain rd) {
    this.currentRouteDomain = rd;  // rotas ficam disponíveis para construir a CompiledRouteTable
}

@Override
public void visit(SecurityGroup sg) {
    // Acumula regras de ingress e egress de todos os SGs do Attachment
    accumulatedSgRules.addAll(sg.ingressRules());
    accumulatedSgRules.addAll(sg.egressRules());
}

@Override
public void visit(NetworkAcl nacl) {
    // Acumula regras de ingress e egress da NACL da Subnet
    accumulatedNaclRules.addAll(nacl.ingressRules());
    accumulatedNaclRules.addAll(nacl.egressRules());
}

@Override
public void visit(Attachment attachment) {
    // No-op: o contexto já foi capturado pelos visits anteriores.
    // O Attachment é visitado por completude do protocolo Visitor.
}
```

#### Invariantes validadas e exceções lançadas

| Invariante | Verificação | Exceção |
|-----------|-------------|---------|
| Subnet existe | `subnetRepo.findById(attachment.subnetId())` | `IllegalStateException: Subnet not found: <id>` |
| VirtualNetwork existe | `vnRepo.findById(subnet.virtualNetworkId())` | `IllegalStateException: VirtualNetwork not found: <id>` |
| RouteDomain existe | `routeDomainRepo.findById(subnet.routeDomainId())` | `IllegalStateException: RouteDomain not found: <id>` |
| NetworkAcl existe | `naclRepo.findById(subnet.networkAclId())` | `IllegalStateException: NetworkAcl not found: <id>` |
| Ao menos um SecurityGroup | `attachment.securityGroupIds().isEmpty()` | `IllegalStateException: Attachment must have at least one SecurityGroup: <id>` |
| Cada SecurityGroup existe | `sgRepo.findById(sgId)` dentro do loop | `IllegalStateException: SecurityGroup not found: <id>` |

Todas as exceções são `IllegalStateException` — indicam inconsistência no estado do repositório, não erros de entrada do usuário. Se o `VpcService` garantiu as invariantes ao criar as entidades, essas exceções nunca deveriam ocorrer em produção.


---

### 5.3 `CompiledAttachmentState` e `CompiledRouteTable`

#### O que é o `CompiledAttachmentState`

O `CompiledAttachmentState` é o **snapshot otimizado** que o Data Plane consome. Ele contém tudo que os handlers da pipeline precisam para processar qualquer pacote de um Attachment — sem precisar consultar repositórios, sem precisar resolver referências, sem precisar ordenar regras.

```java
// CompiledAttachmentState.java — o "prato pronto" que o Data Plane consome
public record CompiledAttachmentState(
    String attachmentId,                    // "att-001" — qual Attachment este estado representa
    NetworkContext networkContext,           // (VNI=1001, attachmentId="att-001") — chave de identidade
    CompiledRouteTable routeTable,          // rotas já ordenadas por prefixo decrescente (LPM-ready)
    List<SecurityGroupRule> expandedSgRules,// regras de todos os SGs, já achatadas em uma lista única
    List<NetworkAclRule> orderedNaclRules,  // regras da NACL, já ordenadas por ruleNumber crescente
    long version,                           // número monotônico — versão desta compilação
    long compiledAt                         // timestamp de quando foi compilado
) {}
```

#### Por que o estado derivado é imutável

O `CompiledAttachmentState` é um `record` Java — imutável por definição. Isso não é acidental: a imutabilidade resolve dois problemas críticos em sistemas concorrentes.

**Thread-safety sem locks**: o Data Plane processa pacotes em múltiplas threads simultaneamente. Se o `CompiledAttachmentState` fosse mutável, cada thread precisaria de um lock para ler as regras — criando contenção e degradando a performance. Com imutabilidade, qualquer número de threads pode ler o mesmo estado simultaneamente sem sincronização.

**Snapshot consistente**: quando o Control Plane recompila um Attachment (por exemplo, porque uma regra de SG mudou), ele produz um *novo* `CompiledAttachmentState` com uma versão maior. O Data Plane continua usando a versão antiga até que a nova seja publicada atomicamente. Nunca há um estado "meio compilado" visível para o Data Plane — ele sempre vê um snapshot completo e consistente.

```
Sem imutabilidade — estado inconsistente possível:
  Thread Data Plane: lê routeTable (versão antiga)
  Thread Control Plane: modifica routeTable no meio da leitura
  Thread Data Plane: lê sgRules (versão nova)
  Resultado: Data Plane usa routeTable antiga + sgRules novas → decisão incorreta

Com imutabilidade — sempre consistente:
  Control Plane: produz novo CompiledAttachmentState (versão 42) completo
  Control Plane: publica atomicamente (compiledStateRepo.save(state))
  Data Plane: lê versão 41 (completa) ou versão 42 (completa) — nunca um híbrido
```

#### O versionamento monotônico com `AtomicLong`

O campo `version` é incrementado pelo `AtomicLong versionCounter` do `RuleCompiler`:

```java
// RuleCompiler.java — contador de versão compartilhado entre todas as compilações
private final AtomicLong versionCounter = new AtomicLong(0);

// Dentro de compile():
long version = versionCounter.incrementAndGet(); // 1, 2, 3, ... nunca repete, nunca regride
```

O `AtomicLong` garante que cada chamada a `incrementAndGet()` retorna um valor estritamente maior que o anterior, mesmo com múltiplas threads chamando `compile()` concorrentemente para Attachments diferentes.

Por que o Data Plane consome **versões completas** e não deltas? Porque aplicar um delta exigiria conhecer o estado anterior — e o Data Plane pode ter perdido atualizações intermediárias (por exemplo, se o nó ficou offline por alguns segundos). Com versões completas, o Data Plane simplesmente substitui o estado antigo pelo novo, sem precisar rastrear o histórico de mudanças.

```
Exemplo de versionamento:
  Compilação inicial do att-001:          version=1  (SG com regra HTTP)
  Tenant adiciona regra HTTPS ao SG:      version=5  (SG com regras HTTP + HTTPS)
  Tenant remove regra HTTP do SG:         version=9  (SG com regra HTTPS apenas)

  Data Plane sempre usa a versão mais recente disponível.
  Se o nó perdeu as versões 2–8, ele vai direto de version=1 para version=9 — correto.
  Com deltas, precisaria aplicar: +HTTPS (v2), -HTTP (v9) — mas perdeu os deltas intermediários.
```

---

#### `CompiledRouteTable` e o Algoritmo LPM

```java
// CompiledRouteTable.java — tabela de rotas compilada para LPM eficiente
public record CompiledRouteTable(List<RouteEntry> sortedRoutes) {

    // Cria a tabela a partir de uma lista não ordenada de rotas.
    // Ordena por prefixo decrescente: /28 antes de /24 antes de /16 antes de /0
    public static CompiledRouteTable from(List<RouteEntry> routes) {
        List<RouteEntry> sorted = routes.stream()
            .sorted(Comparator.comparingInt(
                (RouteEntry r) -> r.destinationCidr().prefixLength()).reversed())
            .toList();
        return new CompiledRouteTable(sorted);
    }

    // Seleciona a rota mais específica (maior prefixo) para o IP de destino.
    // Determinístico: mesmo destino + mesmas rotas → sempre o mesmo RouteEntry.
    public Optional<RouteEntry> longestPrefixMatch(int destinationIp) {
        return sortedRoutes.stream()
            .filter(r -> r.destinationCidr().containsIp(destinationIp))
            .findFirst(); // a lista já está ordenada por prefixo decrescente → primeiro match = LPM
    }
}
```

#### O algoritmo LPM com exemplo numérico

**LPM (Longest Prefix Match)** é o algoritmo de roteamento que escolhe a rota mais específica — aquela com o maior comprimento de prefixo — para um dado destino. É o mesmo algoritmo usado por roteadores reais.

Considere a seguinte tabela de rotas de um `RouteDomain`:

| Rota | Prefixo | Next Hop | Faixa de endereços |
|------|---------|----------|-------------------|
| `10.0.0.0/16` | /16 | `LOCAL` | 10.0.0.0 – 10.0.255.255 |
| `10.0.1.0/24` | /24 | `BLACKHOLE` | 10.0.1.0 – 10.0.1.255 |
| `0.0.0.0/0` | /0 | `GATEWAY` | 0.0.0.0 – 255.255.255.255 |

Após `CompiledRouteTable.from()`, as rotas ficam ordenadas por prefixo **decrescente**:

```
sortedRoutes[0]: 10.0.1.0/24  → BLACKHOLE  (prefixo /24 — mais específico)
sortedRoutes[1]: 10.0.0.0/16  → LOCAL      (prefixo /16)
sortedRoutes[2]: 0.0.0.0/0    → GATEWAY    (prefixo /0  — menos específico, rota padrão)
```

**Pergunta: qual rota vence para o destino `10.0.1.5`?**

```
Destino: 10.0.1.5  (em binário: 0000 1010 . 0000 0000 . 0000 0001 . 0000 0101)

Avalia sortedRoutes[0]: 10.0.1.0/24
  Máscara /24:  1111 1111 . 1111 1111 . 1111 1111 . 0000 0000  (0xFFFFFF00)
  10.0.1.5 & máscara = 10.0.1.0
  Rede da rota  = 10.0.1.0
  10.0.1.0 == 10.0.1.0 → CORRESPONDE ✓

  → Primeira correspondência encontrada: 10.0.1.0/24 → BLACKHOLE
  → longestPrefixMatch retorna esta rota imediatamente (findFirst())
  → As rotas /16 e /0 nunca são avaliadas
```

**Resultado: `10.0.1.5` é descartado (BLACKHOLE).**

Agora, para o destino `10.0.2.5`:

```
Destino: 10.0.2.5

Avalia sortedRoutes[0]: 10.0.1.0/24
  10.0.2.5 & 0xFFFFFF00 = 10.0.2.0
  Rede da rota = 10.0.1.0
  10.0.2.0 ≠ 10.0.1.0 → não corresponde

Avalia sortedRoutes[1]: 10.0.0.0/16
  Máscara /16:  0xFFFF0000
  10.0.2.5 & 0xFFFF0000 = 10.0.0.0
  Rede da rota = 10.0.0.0
  10.0.0.0 == 10.0.0.0 → CORRESPONDE ✓

  → Primeira correspondência: 10.0.0.0/16 → LOCAL
```

**Resultado: `10.0.2.5` é roteado localmente (LOCAL).**

E para `8.8.8.8` (destino externo):

```
Destino: 8.8.8.8

Avalia sortedRoutes[0]: 10.0.1.0/24 → não corresponde (8.x ≠ 10.0.1.x)
Avalia sortedRoutes[1]: 10.0.0.0/16 → não corresponde (8.x ≠ 10.0.x)
Avalia sortedRoutes[2]: 0.0.0.0/0
  Máscara /0:  0x00000000
  8.8.8.8 & 0x00000000 = 0.0.0.0
  Rede da rota = 0.0.0.0
  0.0.0.0 == 0.0.0.0 → CORRESPONDE ✓ (rota padrão — corresponde a qualquer destino)

  → Primeira correspondência: 0.0.0.0/0 → GATEWAY
```

**Resultado: `8.8.8.8` é encaminhado para o gateway de saída.**

A eficiência do algoritmo vem da **pré-ordenação**: ao ordenar as rotas por prefixo decrescente uma única vez (no momento da compilação), o `longestPrefixMatch` faz uma varredura linear simples — sem ordenação em tempo de execução, sem estruturas de dados complexas. Para tabelas de roteamento típicas (dezenas de rotas), isso é mais que suficiente.


---

### 5.4 Compilação Incremental

#### Por que não recompilar tudo?

Imagine uma plataforma com 10.000 Attachments distribuídos em 500 VirtualNetworks. Um tenant modifica uma regra em um SecurityGroup que está associado a apenas 3 Attachments. Recompilar todos os 10.000 Attachments seria:

- **Ineficiente**: 9.997 compilações desnecessárias, cada uma fazendo múltiplas consultas a repositórios.
- **Lento**: o Data Plane ficaria com estado desatualizado por mais tempo enquanto a recompilação completa ocorre.
- **Não escalável**: o custo cresce linearmente com o número de Attachments na plataforma.

A solução é a **compilação incremental**: recompilar apenas os Attachments afetados pela mudança. O `RuleCompiler` expõe três métodos para isso, cada um com escopo diferente.

#### Os três métodos de recompilação incremental

```java
// RuleCompiler.java — métodos de recompilação incremental

/**
 * Recompila todos os Attachments em Subnets associadas ao RouteDomain modificado.
 * Chamado quando: uma rota é adicionada/removida/modificada em um RouteDomain.
 *
 * Escopo: Subnets que usam este RouteDomain → Attachments nessas Subnets
 */
public List<CompiledAttachmentState> recompileForRouteDomain(String routeDomainId) {
    return subnetRepo.findByRouteDomainId(routeDomainId).stream()
        .flatMap(subnet -> attachmentRepo.findBySubnetId(subnet.subnetId()).stream())
        .map(this::compile)
        .collect(Collectors.toList());
}

/**
 * Recompila todos os Attachments que referenciam o SecurityGroup modificado.
 * Chamado quando: uma regra é adicionada/removida/modificada em um SecurityGroup.
 *
 * Escopo: Attachments que têm este SG em sua lista securityGroupIds
 */
public List<CompiledAttachmentState> recompileForSecurityGroup(String sgId) {
    return attachmentRepo.findBySecurityGroupId(sgId).stream()
        .map(this::compile)
        .collect(Collectors.toList());
}

/**
 * Recompila todos os Attachments em Subnets associadas à NetworkAcl modificada.
 * Chamado quando: uma regra é adicionada/removida/modificada em uma NetworkAcl.
 *
 * Escopo: Subnets que usam esta NetworkAcl → Attachments nessas Subnets
 */
public List<CompiledAttachmentState> recompileForNetworkAcl(String naclId) {
    return subnetRepo.findByNetworkAclId(naclId).stream()
        .flatMap(subnet -> attachmentRepo.findBySubnetId(subnet.subnetId()).stream())
        .map(this::compile)
        .collect(Collectors.toList());
}
```

#### Escopo de cada método

| Método | Gatilho | Escopo de recompilação |
|--------|---------|----------------------|
| `recompileForRouteDomain(rdId)` | Rota adicionada/removida/modificada | Todas as Subnets que usam `rdId` → todos os Attachments nessas Subnets |
| `recompileForSecurityGroup(sgId)` | Regra de SG adicionada/removida/modificada | Todos os Attachments que têm `sgId` em `securityGroupIds` |
| `recompileForNetworkAcl(naclId)` | Regra de NACL adicionada/removida/modificada | Todas as Subnets que usam `naclId` → todos os Attachments nessas Subnets |

#### Diagrama: mudança em SecurityGroup → quais Attachments são recompilados

```mermaid
graph TD
    subgraph VN["VirtualNetwork vn-abc (VNI=1001)"]
        subgraph SN1["Subnet 10.0.1.0/24"]
            A1["Attachment att-001\nSGs: sg-web, sg-default"]
            A2["Attachment att-002\nSGs: sg-web, sg-default"]
        end
        subgraph SN2["Subnet 10.0.2.0/24"]
            A3["Attachment att-003\nSGs: sg-db, sg-default"]
            A4["Attachment att-004\nSGs: sg-default"]
        end
        SG_WEB["SecurityGroup sg-web\n(regra HTTP/HTTPS)"]
        SG_DB["SecurityGroup sg-db\n(regra PostgreSQL)"]
        SG_DEF["SecurityGroup sg-default\n(regras vazias)"]
    end

    CHANGE["Tenant adiciona regra\nHTTPS ao sg-web"]

    CHANGE -->|"recompileForSecurityGroup('sg-web')"| RC["RuleCompiler"]
    RC -->|"findBySecurityGroupId('sg-web')"| QUERY["att-001, att-002\n(únicos com sg-web)"]
    QUERY -->|"compile(att-001)"| CAS1["CompiledAttachmentState\natt-001 version=N+1"]
    QUERY -->|"compile(att-002)"| CAS2["CompiledAttachmentState\natt-002 version=N+2"]

    A3 -.->|"NÃO recompilado\n(não usa sg-web)"| SKIP1["❌ att-003 ignorado"]
    A4 -.->|"NÃO recompilado\n(não usa sg-web)"| SKIP2["❌ att-004 ignorado"]

    style CHANGE fill:#f9a825,color:#000
    style RC fill:#1565c0,color:#fff
    style CAS1 fill:#2e7d32,color:#fff
    style CAS2 fill:#2e7d32,color:#fff
    style SKIP1 fill:#616161,color:#fff
    style SKIP2 fill:#616161,color:#fff
```

Neste exemplo, a mudança em `sg-web` dispara a recompilação de apenas `att-001` e `att-002` — os únicos Attachments que referenciam `sg-web`. Os Attachments `att-003` e `att-004` não são afetados e permanecem com seus estados compilados anteriores.

#### Quem chama os métodos de recompilação incremental?

O `VpcService` é responsável por chamar o método correto após cada mutação:

```java
// VpcService.java — exemplo de chamada após modificar um SecurityGroup
public SecurityGroup addSecurityGroupRule(String sgId, SecurityGroupRule rule) {
    // ... lógica de adição da regra ...
    securityGroupRepository.save(updatedSg);

    // Recompila apenas os Attachments afetados
    if (ruleCompiler != null) {
        ruleCompiler.recompileForSecurityGroup(sgId);
    }
    return updatedSg;
}

// Após modificar um RouteDomain
public RouteDomain addRoute(String routeDomainId, RouteEntry route) {
    // ... lógica de adição da rota ...
    routeDomainRepository.save(updatedRd);

    if (ruleCompiler != null) {
        ruleCompiler.recompileForRouteDomain(routeDomainId);
    }
    return updatedRd;
}
```

> Na próxima seção, veremos o `MappingService` — o outro componente do Control Plane, responsável por resolver endpoints lógicos em localizações físicas no overlay usando o padrão Observer.


---

## Seção 6: Control Plane — MappingService (Padrão Observer)

### O problema: como o Data Plane sabe para onde enviar um pacote?

Imagine que o `ForwardingHandler` precisa encaminhar um pacote destinado a `10.0.1.5` dentro do VNI `1001`. A pergunta fundamental é: **em qual host físico esse Attachment está rodando?**

Sem um serviço de mapeamento, o Data Plane teria duas opções ruins:

| Opção | Mecanismo | Problema |
|---|---|---|
| **ARP/flooding** | Envia o pacote para todos os hosts e espera resposta | Gera tráfego de broadcast que escala mal — com 10.000 VMs, cada pacote desconhecido inundaria toda a rede |
| **Lookup centralizado** | Consulta um banco de dados a cada pacote | Latência adicional em cada decisão de forwarding — inaceitável para o Data Plane |

O `MappingService` resolve esse problema com uma abordagem diferente: **manter um índice local em memória**, atualizado em tempo real via padrão Observer, que permite lookup O(1) sem nenhuma consulta remota.

```
Sem MappingService:
  ForwardingHandler → "10.0.1.5 em VNI 1001?" → broadcast para todos os hosts → aguarda resposta

Com MappingService:
  ForwardingHandler → mappingService.resolve(1001, "10.0.1.5") → Optional<MappingEntry> → O(1), local
```

---

### O padrão Observer — notificações push

O padrão **Observer** (GoF) define uma relação de dependência um-para-muitos: quando um objeto (o *subject*) muda de estado, todos os seus dependentes (*observers*) são notificados automaticamente.

**Analogia**: pense nas notificações push do seu celular. Você não fica abrindo o aplicativo de e-mail a cada minuto para verificar se chegou algo novo (isso seria *polling*). Em vez disso, você se cadastra uma vez e o servidor te avisa quando há novidade — isso é *push*, o modelo Observer.

```
Modelo pull (sem Observer):
  Data Plane → "tem novidade?" → MappingService → "não" (99% das vezes)
  Data Plane → "tem novidade?" → MappingService → "não"
  Data Plane → "tem novidade?" → MappingService → "sim, 10.0.1.5 mudou para host-B"

Modelo push (com Observer):
  MappingService → onMappingChanged(entry) → ForwardingHandler (notificado imediatamente)
  MappingService → onMappingRemoved(vni, ip) → ForwardingHandler (notificado imediatamente)
```

No módulo VPC, o `MappingService` é o *subject* e qualquer componente que implemente `MappingObserver` pode se registrar para receber notificações.

---

### A interface `MappingObserver`

```java
// com.mycloud.vpc.control.MappingObserver
public interface MappingObserver {

    /**
     * Called when a mapping is registered or updated.
     *
     * @param entry the new or updated mapping entry
     */
    void onMappingChanged(MappingEntry entry);

    /**
     * Called when a mapping is removed.
     *
     * @param vni       the VXLAN Network Identifier of the removed mapping
     * @param privateIp the private IP address of the removed mapping
     */
    void onMappingRemoved(int vni, String privateIp);
}
```

Dois eventos são possíveis:
- **`onMappingChanged`**: disparado quando um Attachment é criado ou migrado para outro host. Recebe o `MappingEntry` completo com o novo `hostId`.
- **`onMappingRemoved`**: disparado quando um Attachment é deletado. Recebe apenas a chave `(vni, privateIp)` — o entry já não existe mais.

Para registrar um observer:

```java
MappingService mappingService = new MappingService();

// Implementação inline de exemplo
MappingObserver meuObserver = new MappingObserver() {
    @Override
    public void onMappingChanged(MappingEntry entry) {
        System.out.printf("Mapeamento atualizado: VNI=%d, IP=%s → host=%s%n",
                entry.vni(), entry.privateIp(), entry.hostId());
    }

    @Override
    public void onMappingRemoved(int vni, String privateIp) {
        System.out.printf("Mapeamento removido: VNI=%d, IP=%s%n", vni, privateIp);
    }
};

mappingService.addObserver(meuObserver);

// Para remover quando não for mais necessário:
mappingService.removeObserver(meuObserver);
```

---

### Sub-seção 6.2: Ciclo de Vida de um Mapeamento

### A estrutura do `MappingEntry`

```java
// com.mycloud.vpc.control.MappingEntry
public record MappingEntry(
    int vni,          // VXLAN Network Identifier — isola o namespace do tenant
    String privateIp, // IP privado do Attachment dentro do VNI
    String hostId,    // identificador do host físico onde o Attachment está rodando
    long updatedAt    // timestamp da última atualização (epoch ms)
) {}
```

É um record imutável — um snapshot do estado de um mapeamento em um instante de tempo. Quando um Attachment migra de host, um novo `MappingEntry` é criado e substitui o anterior no mapa.

---

### A chave de lookup: `"vni:privateIp"`

O `MappingService` usa uma `ConcurrentHashMap<String, MappingEntry>` internamente. A chave é construída concatenando o VNI e o IP privado:

```java
// MappingService.java
private static String key(int vni, String privateIp) {
    return vni + ":" + privateIp;
}
```

**Por que essa chave é única globalmente?**

O IP privado sozinho não é suficiente — dois tenants diferentes podem ter um Attachment com o IP `10.0.1.5`. O VNI é o que distingue os namespaces:

```
Chave "1001:10.0.1.5" → MappingEntry(vni=1001, privateIp="10.0.1.5", hostId="host-A", ...)
Chave "1002:10.0.1.5" → MappingEntry(vni=1002, privateIp="10.0.1.5", hostId="host-C", ...)
```

Mesmo que os dois tenants usem o mesmo bloco de endereços, as chaves são distintas. O par `(VNI, IP)` é a identidade global de um endpoint no overlay — o mesmo princípio que vimos na Seção 1 com a analogia do número do apartamento.

---

### Por que `ConcurrentHashMap` garante O(1) e thread-safety

O Data Plane processa pacotes em alta frequência — potencialmente milhões por segundo em produção. Cada pacote que passa pelo `ForwardingHandler` chama `mappingService.resolve()`. Portanto, o custo desse lookup precisa ser mínimo e previsível.

```java
// MappingService.java
private final ConcurrentHashMap<String, MappingEntry> mappings = new ConcurrentHashMap<>();

public Optional<MappingEntry> resolve(int vni, String privateIp) {
    return Optional.ofNullable(mappings.get(key(vni, privateIp)));  // O(1) amortizado
}
```

**Por que `ConcurrentHashMap` e não `HashMap` com `synchronized`?**

| Característica | `HashMap` + `synchronized` | `ConcurrentHashMap` |
|---|---|---|
| Leitura concorrente | Bloqueia todos os leitores | Sem bloqueio para leituras |
| Escrita concorrente | Bloqueia tudo | Bloqueia apenas o segmento afetado |
| Throughput | Baixo sob contenção | Alto — leituras nunca bloqueiam |
| Complexidade de lookup | O(1) amortizado | O(1) amortizado |

No Data Plane, múltiplas threads processam pacotes simultaneamente. Com `HashMap` + `synchronized`, todas as threads que chamam `resolve()` competiriam pelo mesmo lock — um gargalo severo. Com `ConcurrentHashMap`, leituras são completamente não-bloqueantes: cada thread lê o mapa sem interferir nas outras.

A lista de observers usa `CopyOnWriteArrayList` pelo mesmo motivo: iteração durante notificação é segura mesmo que outro thread adicione ou remova observers simultaneamente.

```java
// MappingService.java
// CopyOnWriteArrayList: iteração segura mesmo com add/remove concorrentes
private final List<MappingObserver> observers = new CopyOnWriteArrayList<>();
```

---

### O fluxo completo: do `createAttachment` ao `deregister`

O ciclo de vida de um mapeamento acompanha o ciclo de vida do Attachment correspondente. Veja como os dois se sincronizam:

```mermaid
sequenceDiagram
    participant Cliente
    participant VpcService
    participant MappingService
    participant ForwardingHandler
    participant Observer

    Note over Cliente,Observer: ── Criação ──
    Cliente->>VpcService: createAttachment(subnetId, ...)
    VpcService->>MappingService: register(vni, privateIp, "local")
    MappingService->>MappingService: mappings.put("vni:privateIp", entry)
    MappingService->>Observer: onMappingChanged(entry)

    Note over Cliente,Observer: ── Uso (Data Plane) ──
    ForwardingHandler->>MappingService: resolve(vni, dstIp)
    MappingService-->>ForwardingHandler: Optional<MappingEntry> → hostId

    Note over Cliente,Observer: ── Remoção ──
    Cliente->>VpcService: deleteAttachment(attachmentId)
    VpcService->>MappingService: deregister(vni, privateIp)
    MappingService->>MappingService: mappings.remove("vni:privateIp")
    MappingService->>Observer: onMappingRemoved(vni, privateIp)
```

**Passo a passo:**

**1. `createAttachment` → `register`**

Quando o `VpcService` cria um Attachment com sucesso, ele imediatamente registra o mapeamento:

```java
// VpcService.java — trecho de createAttachment
if (mappingService != null) {
    mappingService.register(vn.vni(), allocatedIp, "local");
}
```

O `hostId` `"local"` indica que o Attachment está no host atual. Em um sistema distribuído real, esse valor seria o identificador do host físico onde a VM foi alocada.

**2. `resolve` — ForwardingHandler consulta o mapeamento**

Durante o processamento de um pacote, o `ForwardingHandler` consulta o `MappingService` para descobrir o destino físico:

```java
// ForwardingHandler.java — trecho de handle()
int vni = ctx.getNetworkContext().vni();
Optional<MappingEntry> mapping = mappingService.resolve(vni, ctx.getDestinationIp());

if (mapping.isEmpty()) {
    ctx.setAction(FlowAction.REJECT);
    ctx.setRejectionReason("Unknown destination: " + ctx.getDestinationIp()
            + " in VNI " + vni);
    return false;
}

ctx.setDestinationAttachmentId(mapping.get().privateIp());
ctx.setAction(FlowAction.ACCEPT);
```

Se o destino não está no mapa — por exemplo, o Attachment ainda não foi criado, ou já foi deletado — o pacote é rejeitado com uma razão clara. Não há flooding, não há tentativa de descoberta: **destino desconhecido = rejeição imediata**.

**3. `deleteAttachment` → `deregister`**

Quando o `VpcService` deleta um Attachment, o mapeamento é removido:

```java
// VpcService.java — trecho de deleteAttachment
VirtualNetwork vn = virtualNetworkRepository.findById(att.virtualNetworkId()).orElse(null);
if (vn != null) {
    mappingService.deregister(vn.vni(), att.privateIpAddress());
}
```

A partir desse momento, qualquer pacote destinado ao IP desse Attachment será rejeitado pelo `ForwardingHandler` — o mapa não tem mais a entrada.

---

### Diagrama de estados de um mapeamento

```mermaid
stateDiagram-v2
    [*] --> Inexistente : Attachment não existe

    Inexistente --> Registrado : createAttachment\n→ register(vni, ip, hostId)
    Registrado --> Registrado : migração de host\n→ register(vni, ip, novoHostId)
    Registrado --> Inexistente : deleteAttachment\n→ deregister(vni, ip)

    state Registrado {
        [*] --> Ativo
        Ativo --> Ativo : resolve() retorna MappingEntry
    }

    state Inexistente {
        [*] --> Vazio
        Vazio --> Vazio : resolve() retorna Optional.empty()
    }
```

Note que `register` é idempotente: chamar `register` para uma chave já existente simplesmente substitui o entry anterior. Isso permite modelar a migração de um Attachment de um host para outro sem precisar de um método `update` separado — basta chamar `register` novamente com o novo `hostId`.

---

### Resumo da Seção 6

| Conceito | Detalhe |
|---|---|
| **Problema resolvido** | Descoberta de localização física de Attachments sem ARP/flooding |
| **Padrão GoF** | Observer — notificações push quando mapeamentos mudam |
| **Chave de lookup** | `"vni:privateIp"` — única globalmente porque combina namespace (VNI) com endereço |
| **Complexidade** | O(1) amortizado via `ConcurrentHashMap` |
| **Thread-safety** | `ConcurrentHashMap` para o mapa; `CopyOnWriteArrayList` para os observers |
| **Ciclo de vida** | `createAttachment` → `register` → `resolve` (Data Plane) → `deleteAttachment` → `deregister` |
| **Destino desconhecido** | `ForwardingHandler` rejeita o pacote imediatamente — sem flooding |

> Na próxima seção, veremos o `PacketPipeline` — o Data Plane em si, que usa o padrão Chain of Responsibility para processar pacotes através de uma sequência de handlers, incluindo o `ForwardingHandler` que acabamos de ver em ação.

---

## Seção 7: Data Plane — PacketPipeline (Chain of Responsibility)

> **Padrão GoF:** Chain of Responsibility — cada handler decide se processa o pacote ou o passa adiante.

### 7.1 A Analogia do Aeroporto

Imagine a linha de segurança de um aeroporto internacional. Um passageiro (o pacote) precisa passar por uma sequência de postos antes de embarcar:

```
[Check-in] → [Documentos] → [Raio-X] → [Embarque]
```

Cada posto tem uma responsabilidade única e pode tomar uma de duas decisões:

- **Barrar** o passageiro (rejeitar o pacote) — e a fila para imediatamente.
- **Liberar** para o próximo posto (passar o pacote adiante).

O passageiro não sabe quantos postos existem, nem o que cada um verifica. Cada posto não sabe o que os outros fazem — ele só sabe o que verificar e a quem passar se aprovar.

No `PacketPipeline`, o pacote percorre exatamente essa sequência:

```
[ClassificationHandler] → [NetworkAclHandler] → [RoutingHandler] → [SecurityGroupHandler] → [ForwardingHandler]
```

Cada handler é um "posto de segurança" especializado. Se qualquer um rejeitar, o pacote é descartado e os handlers seguintes nunca são chamados.

---

### 7.2 A Interface `PipelineHandler` e `AbstractPipelineHandler`

O contrato de cada handler é definido pela interface `PipelineHandler`:

```java
// PipelineHandler.java
public interface PipelineHandler {

    /** Nome do handler para logging e métricas. */
    String name();

    /**
     * Processa o contexto do pacote.
     *
     * @return true se o pipeline deve continuar, false se o pacote foi rejeitado
     */
    boolean handle(PacketContext ctx);

    /** Define o próximo handler na cadeia. */
    void setNext(PipelineHandler next);

    /** Retorna o próximo handler, ou null se este for o último. */
    PipelineHandler getNext();
}
```

O método `handle()` retorna `boolean`: `true` significa "aprovado, passe adiante"; `false` significa "rejeitado, pare aqui". O `PacketContext` é o objeto mutável que carrega o estado do pacote ao longo de toda a cadeia — cada handler lê e escreve campos nele.

Para evitar que cada handler reimplemente o gerenciamento do ponteiro `next`, a classe abstrata `AbstractPipelineHandler` cuida disso:

```java
// AbstractPipelineHandler.java
public abstract class AbstractPipelineHandler implements PipelineHandler {

    private PipelineHandler next;

    @Override
    public void setNext(PipelineHandler next) {
        this.next = next;
    }

    @Override
    public PipelineHandler getNext() {
        return next;
    }
}
```

Handlers concretos estendem `AbstractPipelineHandler` e implementam apenas `name()` e `handle()`. O padrão Template Method está implícito: a estrutura da cadeia é gerenciada pela classe base, e a lógica de negócio fica nos filhos.


---

### 7.3 Os Cinco Handlers em Detalhe

#### Handler 1: `ClassificationHandler` — "O Balcão de Check-in"

**Responsabilidade:** identificar quem é o passageiro (o Attachment de origem) e emitir o "cartão de embarque" (o `NetworkContext`).

Sem o `NetworkContext`, nenhum handler subsequente sabe em qual VNI o pacote está — é a identidade fundamental do fluxo.

```java
// ClassificationHandler.java — método handle()
@Override
public boolean handle(PacketContext ctx) {
    String attachmentId = ctx.getSourceAttachmentId();
    if (attachmentId == null) {
        reject(ctx, "No source attachment ID provided");
        return false;
    }

    Optional<Attachment> attachmentOpt = attachmentRepo.findById(attachmentId);
    if (attachmentOpt.isEmpty()) {
        reject(ctx, "Source attachment not found: " + attachmentId);
        return false;
    }

    Attachment attachment = attachmentOpt.get();

    Optional<VirtualNetwork> vnOpt = vnRepo.findById(attachment.virtualNetworkId());
    if (vnOpt.isEmpty()) {
        reject(ctx, "VirtualNetwork not found: " + attachment.virtualNetworkId());
        return false;
    }

    VirtualNetwork vn = vnOpt.get();
    // Deriva o NetworkContext: VNI (namespace) + attachmentId (identidade)
    ctx.setNetworkContext(new NetworkContext(vn.vni(), attachment.attachmentId()));

    PipelineHandler next = getNext();
    if (next != null) {
        return next.handle(ctx);
    }
    return true;
}
```

**Quando rejeita:**
- `attachmentId` não foi fornecido no `PacketContext`
- O Attachment não existe no repositório
- A `VirtualNetwork` dona do Attachment não existe

**O que produz:** `ctx.networkContext` preenchido com `(vni, attachmentId)` — a chave de identidade usada por todos os handlers seguintes e pelo `FlowCache`.

---

#### Handler 2: `NetworkAclHandler` — "O Controle de Documentos"

**Responsabilidade:** aplicar as regras de Network ACL (stateless) — verificar se o pacote tem "documentação" válida para entrar na subnet.

```java
// NetworkAclHandler.java — método handle()
@Override
public boolean handle(PacketContext ctx) {
    Optional<CompiledAttachmentState> stateOpt =
            compiledStateRepo.findByAttachmentId(ctx.getSourceAttachmentId());

    if (stateOpt.isEmpty()) {
        // Sem estado compilado — fail open (passa para o próximo handler)
        PipelineHandler next = getNext();
        return next == null || next.handle(ctx);
    }

    // Ordena as regras por ruleNumber crescente — primeira correspondência vence
    List<NetworkAclRule> sortedRules = stateOpt.get().orderedNaclRules().stream()
            .sorted(Comparator.comparingInt(NetworkAclRule::ruleNumber))
            .toList();

    for (NetworkAclRule rule : sortedRules) {
        if (matchesRule(rule, ctx)) {
            if (rule.action() == RuleAction.DENY) {
                ctx.setAction(FlowAction.REJECT);
                ctx.setRejectionReason("NetworkAcl DENY rule " + rule.ruleNumber());
                return false;
            }
            // ALLOW — continua para o próximo handler
            PipelineHandler next = getNext();
            return next == null || next.handle(ctx);
        }
    }

    // Nenhuma regra correspondeu — deny implícito (stateless)
    ctx.setAction(FlowAction.REJECT);
    ctx.setRejectionReason("NetworkAcl implicit deny (no matching rule)");
    return false;
}
```

**Algoritmo de avaliação:**
1. Busca o `CompiledAttachmentState` do Attachment de origem
2. Ordena as regras por `ruleNumber` crescente
3. Para cada regra, verifica protocolo + faixa de portas + CIDR de origem
4. **Primeira correspondência vence** — se for DENY, rejeita; se for ALLOW, passa adiante
5. Se nenhuma regra corresponder, **deny implícito** (comportamento stateless)

**Quando rejeita:**
- Uma regra DENY corresponde ao pacote
- Nenhuma regra corresponde (deny implícito)

---

#### Handler 3: `RoutingHandler` — "O Raio-X"

**Responsabilidade:** verificar se existe uma rota para o destino e qual é o próximo salto (next-hop). Rejeita rotas do tipo `BLACKHOLE`.

```java
// RoutingHandler.java — método handle()
@Override
public boolean handle(PacketContext ctx) {
    Optional<CompiledAttachmentState> stateOpt =
            compiledStateRepo.findByAttachmentId(ctx.getSourceAttachmentId());

    if (stateOpt.isEmpty()) {
        PipelineHandler next = getNext();
        return next == null || next.handle(ctx);
    }

    CompiledRouteTable routeTable = stateOpt.get().routeTable();
    int destIpInt = ipToInt(ctx.getDestinationIp());
    Optional<RouteEntry> routeOpt = routeTable.longestPrefixMatch(destIpInt);

    if (routeOpt.isEmpty()) {
        ctx.setAction(FlowAction.REJECT);
        ctx.setRejectionReason("No route to destination: " + ctx.getDestinationIp());
        return false;
    }

    NextHopIntent nextHop = routeOpt.get().nextHop();
    if (nextHop.type() == NextHopType.BLACKHOLE) {
        ctx.setAction(FlowAction.REJECT);
        ctx.setRejectionReason("BLACKHOLE route for destination: " + ctx.getDestinationIp());
        return false;
    }

    // Armazena o next-hop resolvido para uso pelo ForwardingHandler
    ctx.setResolvedNextHop(nextHop);

    PipelineHandler next = getNext();
    return next == null || next.handle(ctx);
}
```

**Algoritmo LPM (Longest Prefix Match):**

O `RoutingHandler` delega o LPM para a `CompiledRouteTable` (já vista na Seção 5). Exemplo com três rotas:

| Rota | Prefixo | Next-hop |
|---|---|---|
| LOCAL | `10.0.0.0/16` | LOCAL |
| Subnet específica | `10.0.1.0/24` | LOCAL |
| Default | `0.0.0.0/0` | GATEWAY |

Para o destino `10.0.1.5`: a rota `10.0.1.0/24` vence (prefixo mais longo = mais específico).

**Quando rejeita:**
- Nenhuma rota corresponde ao destino
- A rota correspondente tem next-hop `BLACKHOLE` (rota de descarte explícita)

**O que produz:** `ctx.resolvedNextHop` preenchido — o `ForwardingHandler` usa esse valor para decidir como encaminhar.

---

#### Handler 4: `SecurityGroupHandler` — "O Controle de Embarque"

**Responsabilidade:** aplicar as regras de Security Group (stateful) — o porteiro que lembra quem entrou para deixar sair automaticamente.

O `SecurityGroupHandler` usa o padrão **Strategy**: ele não implementa a lógica de avaliação diretamente — delega para um `SecurityGroupEvaluator` injetado. Isso permite trocar o algoritmo de avaliação sem alterar o handler.

```java
// SecurityGroupHandler.java — método handle()
@Override
public boolean handle(PacketContext ctx) {
    Optional<CompiledAttachmentState> stateOpt =
            compiledStateRepo.findByAttachmentId(ctx.getSourceAttachmentId());

    if (stateOpt.isEmpty()) {
        // Sem estado compilado — fail open
        PipelineHandler next = getNext();
        return next == null || next.handle(ctx);
    }

    List<SecurityGroupRule> sgRules = stateOpt.get().expandedSgRules();
    // Delega para o evaluator (Strategy) — passa também a ConntrackTable
    FlowAction result = evaluator.evaluate(ctx, sgRules, conntrack);

    if (result == FlowAction.REJECT) {
        ctx.setAction(FlowAction.REJECT);
        ctx.setRejectionReason("SecurityGroup denied the packet");
        return false;
    }

    PipelineHandler next = getNext();
    return next == null || next.handle(ctx);
}
```

O `DefaultSGEvaluator` (implementação padrão da Strategy) verifica primeiro a `ConntrackTable`: se o pacote é tráfego de retorno de uma conexão já estabelecida, ele é permitido automaticamente sem avaliar as regras. Isso é o que torna os Security Groups **stateful** — veremos os detalhes na Seção 8.

**Quando rejeita:**
- O `SecurityGroupEvaluator` retorna `REJECT` (nenhuma regra ALLOW corresponde e não há entrada de conntrack)

---

#### Handler 5: `ForwardingHandler` — "O Portão de Embarque"

**Responsabilidade:** resolver o destino físico via `MappingService` e tomar a decisão final de encaminhamento.

```java
// ForwardingHandler.java — método handle()
@Override
public boolean handle(PacketContext ctx) {
    if (ctx.getNetworkContext() == null) {
        ctx.setAction(FlowAction.REJECT);
        ctx.setRejectionReason("ForwardingHandler: missing NetworkContext");
        return false;
    }

    // Para next-hop LOCAL (ou não resolvido): resolve o destino via MappingService
    if (ctx.getResolvedNextHop() == null ||
            ctx.getResolvedNextHop().type() == NextHopType.LOCAL) {

        int vni = ctx.getNetworkContext().vni();
        Optional<MappingEntry> mapping = mappingService.resolve(vni, ctx.getDestinationIp());

        if (mapping.isEmpty()) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("Unknown destination: " + ctx.getDestinationIp()
                    + " in VNI " + vni);
            return false;
        }

        ctx.setDestinationAttachmentId(mapping.get().privateIp());
    }

    // Para GATEWAY/PEERING: aceita — encaminhamento externo está fora do escopo
    ctx.setAction(FlowAction.ACCEPT);
    return true;
}
```

**Quando rejeita:**
- O destino não está no `MappingService` (Attachment não existe ou foi deletado)
- `NetworkContext` está ausente (não deveria acontecer se o `ClassificationHandler` funcionou)

**Quando aceita sem consultar o MappingService:**
- Next-hop é `GATEWAY` ou `PEERING` — o encaminhamento externo está fora do escopo deste módulo.


---

### 7.4 Fast-Path via `FlowCache`

#### O que é um "fluxo"?

Um **fluxo** é identificado pelo **5-tuple** (cinco campos que identificam unicamente uma conversa de rede) combinado com o `NetworkContext`:

| Campo | Exemplo | Descrição |
|---|---|---|
| `sourceIp` | `10.0.0.5` | IP de origem |
| `destinationIp` | `10.0.1.10` | IP de destino |
| `protocol` | `TCP` | Protocolo de transporte |
| `sourcePort` | `54321` | Porta de origem (efêmera) |
| `destinationPort` | `443` | Porta de destino |
| `networkContext` | `vni=1001, att=att-abc` | Namespace + identidade do Attachment |

Dois pacotes pertencem ao mesmo fluxo se todos esses seis campos forem idênticos. Para um fluxo TCP estabelecido, centenas de pacotes podem ser trocados — e todos teriam exatamente a mesma decisão de roteamento e segurança.

#### O problema sem cache

Sem o `FlowCache`, cada pacote percorreria os cinco handlers completos: consulta ao repositório de Attachments, avaliação de NACL, LPM na tabela de rotas, avaliação de SG, lookup no MappingService. Para um fluxo de 1.000 pacotes, isso significa 1.000 avaliações completas — a maioria redundante.

#### A estrutura do `FlowContext`

O `FlowContext` é o record imutável que armazena a decisão cacheada:

```java
// FlowContext.java
public record FlowContext(
    String sourceIp,           // IP de origem do fluxo
    String destinationIp,      // IP de destino do fluxo
    String protocol,           // Protocolo (TCP, UDP, ICMP...)
    int sourcePort,            // Porta de origem
    int destinationPort,       // Porta de destino
    NetworkContext networkContext,  // VNI + attachmentId (namespace do fluxo)
    FlowAction action,         // Decisão: ACCEPT ou REJECT
    NextHopIntent resolvedNextHop, // Next-hop já resolvido pelo RoutingHandler
    long createdAt,            // Timestamp de criação (ms)
    long lastUsedAt            // Timestamp do último uso (ms)
) {}
```

O `FlowContext` captura não apenas a decisão (`action`) mas também o `resolvedNextHop` — assim o `ForwardingHandler` não precisa reconsultar o `MappingService` no fast-path.

#### Como o `FlowCache` funciona

A chave de lookup combina todos os seis campos do fluxo em uma string:

```java
// FlowCache.java — método key()
private static String key(NetworkContext ctx, String srcIp, String dstIp,
                           String proto, int srcPort, int dstPort) {
    return ctx.vni() + ":" + ctx.attachmentId() + ":" + srcIp + ":" + dstIp
        + ":" + proto + ":" + srcPort + ":" + dstPort;
}
```

Exemplo de chave para o fluxo acima:
```
1001:att-abc:10.0.0.5:10.0.1.10:TCP:54321:443
```

O cache usa `ConcurrentHashMap` internamente — lookup O(1) e thread-safe sem locks explícitos.

#### Slow-path vs Fast-path no `PacketPipeline`

```java
// PacketPipeline.java — método processPacket()
public FlowAction processPacket(PacketContext ctx) {
    long startMs = System.currentTimeMillis();

    // ① Fast-path: verifica o cache (requer NetworkContext — definido pelo ClassificationHandler)
    Optional<FlowContext> cached = flowCache.get(ctx);
    if (cached.isPresent()) {
        FlowContext fc = cached.get();
        ctx.setAction(fc.action());
        if (fc.resolvedNextHop() != null) {
            ctx.setResolvedNextHop(fc.resolvedNextHop());
        }
        FlowAction result = fc.action();
        emitFlowLog(ctx, result);
        recordMetrics(result, startMs, true);  // cacheHit = true
        return result;
    }

    // ② Slow-path: executa o pipeline completo
    handlers.get(0).handle(ctx);
    FlowAction result = ctx.getAction();

    // ③ Popula o cache com a decisão (se NetworkContext foi definido)
    if (ctx.getNetworkContext() != null) {
        long now = System.currentTimeMillis();
        FlowContext flowContext = new FlowContext(
            ctx.getSourceIp(), ctx.getDestinationIp(), ctx.getProtocol(),
            ctx.getSourcePort(), ctx.getDestinationPort(),
            ctx.getNetworkContext(), result, ctx.getResolvedNextHop(), now, now);
        flowCache.put(flowContext);
    }

    emitFlowLog(ctx, result);
    recordMetrics(result, startMs, false);  // cacheHit = false
    return result;
}
```

Note que o fast-path só funciona a partir do **segundo pacote** do fluxo: o primeiro sempre percorre o slow-path e popula o cache. Isso é intencional — a decisão precisa ser tomada ao menos uma vez antes de ser cacheada.

#### Diagrama de sequência: primeiro pacote (slow-path) vs segundo pacote (fast-path)

```mermaid
sequenceDiagram
    participant C as Cliente
    participant PP as PacketPipeline
    participant FC as FlowCache
    participant CH as ClassificationHandler
    participant NA as NetworkAclHandler
    participant RH as RoutingHandler
    participant SH as SecurityGroupHandler
    participant FH as ForwardingHandler

    Note over C,FH: Primeiro pacote — slow-path (cache miss)

    C->>PP: processPacket(ctx)
    PP->>FC: get(ctx)
    FC-->>PP: Optional.empty() (cache miss)

    PP->>CH: handle(ctx)
    CH->>CH: resolve Attachment → deriva NetworkContext
    CH->>NA: handle(ctx)
    NA->>NA: avalia regras NACL por ruleNumber
    NA->>RH: handle(ctx)
    RH->>RH: LPM na CompiledRouteTable
    RH->>SH: handle(ctx)
    SH->>SH: verifica ConntrackTable + avalia regras SG
    SH->>FH: handle(ctx)
    FH->>FH: resolve destino via MappingService
    FH-->>PP: true (ACCEPT)

    PP->>FC: put(FlowContext{..., ACCEPT, nextHop})
    PP-->>C: FlowAction.ACCEPT

    Note over C,FH: Segundo pacote do mesmo fluxo — fast-path (cache hit)

    C->>PP: processPacket(ctx)
    PP->>FC: get(ctx)
    FC-->>PP: Optional[FlowContext{ACCEPT, nextHop}] (cache hit)
    PP->>PP: ctx.setAction(ACCEPT), ctx.setResolvedNextHop(nextHop)
    PP-->>C: FlowAction.ACCEPT (sem chamar nenhum handler)
```

O fast-path elimina completamente as chamadas aos cinco handlers — nenhum repositório é consultado, nenhuma regra é avaliada. Para fluxos de longa duração (como uma sessão SSH ou uma transferência de arquivo), a grande maioria dos pacotes usa o fast-path.


---

### 7.5 Extensibilidade: Open/Closed Principle

O `PacketPipeline` foi projetado para ser **aberto para extensão, fechado para modificação** (Open/Closed Principle — OCP). Adicionar ou remover um handler não exige alterar nenhum handler existente.

#### Adicionando um handler

```java
// PacketPipeline.java — método addHandler()
public void addHandler(PipelineHandler handler) {
    handlers.add(handler);
    rebuildChain();  // reconstrói os ponteiros next automaticamente
}
```

O método `rebuildChain()` percorre a lista e reconecta os ponteiros `next` de cada handler:

```java
// PacketPipeline.java — método rebuildChain()
private void rebuildChain() {
    for (int i = 0; i < handlers.size() - 1; i++) {
        handlers.get(i).setNext(handlers.get(i + 1));
    }
    if (!handlers.isEmpty()) {
        handlers.get(handlers.size() - 1).setNext(null);
    }
}
```

#### Removendo um handler

```java
// PacketPipeline.java — método removeHandler()
public void removeHandler(String handlerName) {
    handlers.removeIf(h -> h.name().equals(handlerName));
    rebuildChain();
}
```

A remoção é feita pelo nome do handler (retornado por `name()`). Após a remoção, a cadeia é reconstruída automaticamente — os handlers restantes não precisam saber que um vizinho foi removido.

#### Exemplo: adicionando um `RateLimitHandler`

Para adicionar um handler de rate limiting entre o `ClassificationHandler` e o `NetworkAclHandler`, basta implementar `AbstractPipelineHandler` e inserir na posição correta:

```java
// Exemplo de extensão — sem modificar nenhum handler existente
PacketPipeline pipeline = new PacketPipeline(new FlowCache());
pipeline.addHandler(new ClassificationHandler(attachmentRepo, vnRepo));
pipeline.addHandler(new RateLimitHandler(maxPacketsPerSecond));  // novo handler
pipeline.addHandler(new NetworkAclHandler(compiledStateRepo));
pipeline.addHandler(new RoutingHandler(compiledStateRepo));
pipeline.addHandler(new SecurityGroupHandler(compiledStateRepo, evaluator, conntrack));
pipeline.addHandler(new ForwardingHandler(mappingService));
```

O `RateLimitHandler` só precisa implementar `name()` e `handle()` — toda a infraestrutura de encadeamento é herdada de `AbstractPipelineHandler`.

---

### 7.6 Métricas via `MetricsCollector`

O `PacketPipeline` expõe quatro métricas que cobrem os **Golden Signals** de observabilidade:

| Métrica | Nome (`vpc.pipeline.*`) | Golden Signal | O que mede |
|---|---|---|---|
| Pacotes processados | `packets.processed` | Tráfego | Volume total de pacotes que entraram no pipeline |
| Pacotes rejeitados | `packets.rejected` | Erros | Pacotes descartados por qualquer handler |
| Latência do pipeline | `latency.ms` | Latência | Tempo total de processamento por pacote (ms) |
| Taxa de cache hit | `cache.hits` | Saturação | Proporção de pacotes servidos pelo fast-path (0.0–1.0) |

#### Injeção null-safe do `MetricsCollector`

O `MetricsCollector` é **opcional** — o pipeline funciona normalmente sem ele. A injeção é feita via setter, e o código verifica `null` antes de emitir qualquer métrica:

```java
// PacketPipeline.java — método setMetricsCollector()
public void setMetricsCollector(MetricsCollector metricsCollector) {
    this.metricsCollector = metricsCollector;
}

// PacketPipeline.java — método recordMetrics()
private void recordMetrics(FlowAction result, long startMs, boolean cacheHit) {
    long total = totalPackets.incrementAndGet();
    if (cacheHit) {
        cacheHits.incrementAndGet();
    }

    if (metricsCollector == null) {
        return;  // métricas desabilitadas — retorna sem fazer nada
    }

    metricsCollector.recordRequest(METRIC_PROCESSED);

    if (result == FlowAction.REJECT) {
        metricsCollector.recordRequest(METRIC_REJECTED);
    }

    if (cacheHit) {
        metricsCollector.recordRequest(METRIC_CACHE_HITS);
    }

    double latencyMs = System.currentTimeMillis() - startMs;
    metricsCollector.recordLatency(METRIC_LATENCY, latencyMs);

    // Taxa de cache hit como métrica de saturação (0.0–1.0)
    double hitRate = total > 0 ? (double) cacheHits.get() / total : 0.0;
    metricsCollector.recordSaturation(METRIC_CACHE_HITS, hitRate);
}
```

Note que os contadores `totalPackets` e `cacheHits` são `AtomicLong` — incrementados mesmo quando o `MetricsCollector` é `null`. Isso garante que a taxa de cache hit seja calculada corretamente desde o início, mesmo que o coletor seja injetado depois de alguns pacotes já terem sido processados.

#### Configuração completa do pipeline

```java
// Exemplo de configuração completa com métricas e flow logging
FlowCache flowCache = new FlowCache();
PacketPipeline pipeline = new PacketPipeline(flowCache);

// Handlers na ordem correta
pipeline.addHandler(new ClassificationHandler(attachmentRepo, vnRepo));
pipeline.addHandler(new NetworkAclHandler(compiledStateRepo));
pipeline.addHandler(new RoutingHandler(compiledStateRepo));
pipeline.addHandler(new SecurityGroupHandler(compiledStateRepo, new DefaultSGEvaluator(), conntrack));
pipeline.addHandler(new ForwardingHandler(mappingService));

// Observabilidade (ambos opcionais — null-safe)
pipeline.setMetricsCollector(metricsCollector);
pipeline.setFlowLogger(flowLogger);
```

---

### Resumo da Seção 7

| Conceito | Detalhe |
|---|---|
| **Padrão GoF** | Chain of Responsibility — cada handler decide se processa ou passa adiante |
| **Interface base** | `PipelineHandler` — `handle()` retorna `boolean` (continua/para) |
| **Classe abstrata** | `AbstractPipelineHandler` — gerencia o ponteiro `next` |
| **Ordem dos handlers** | Classification → NetworkAcl → Routing → SecurityGroup → Forwarding |
| **ClassificationHandler** | Resolve Attachment → deriva `NetworkContext` (VNI + attachmentId) |
| **NetworkAclHandler** | Avalia NACL stateless por `ruleNumber` crescente; primeira correspondência vence |
| **RoutingHandler** | LPM na `CompiledRouteTable`; rejeita `BLACKHOLE` |
| **SecurityGroupHandler** | Delega para `SecurityGroupEvaluator` (Strategy); verifica `ConntrackTable` primeiro |
| **ForwardingHandler** | Resolve destino via `MappingService`; rejeita destino desconhecido |
| **FlowCache** | Cache de decisões por 5-tuple + `NetworkContext`; fast-path a partir do 2º pacote |
| **FlowContext** | Record imutável com decisão + next-hop resolvido + timestamps |
| **Extensibilidade** | `addHandler`/`removeHandler` + `rebuildChain` — OCP sem modificar handlers existentes |
| **Métricas** | 4 métricas cobrindo os Golden Signals; `MetricsCollector` injetado via setter (null-safe) |

> Na próxima seção, aprofundaremos o `SecurityGroupHandler` e a `ConntrackTable` — entendendo como o enforcement stateful funciona em detalhe, e como ele difere das Network ACLs stateless que vimos no `NetworkAclHandler`.


---

## Seção 8: Security Groups vs Network ACLs

Na Seção 7 vimos que o `SecurityGroupHandler` delega para um `SecurityGroupEvaluator` e que o `NetworkAclHandler` avalia regras por `ruleNumber` crescente. Nesta seção aprofundamos *por que* esses dois mecanismos existem lado a lado — e qual a diferença fundamental entre eles.

---

### 8.1 Stateful vs Stateless — O Conceito Central

A diferença mais importante entre Security Groups e Network ACLs não é a sintaxe das regras, mas o **modelo de memória**: um SG lembra conexões anteriores; uma NACL não.

#### A metáfora do porteiro vs a lista na porta

Imagine um clube noturno com dois controles de acesso:

- **Security Group = porteiro com memória**: quando você entra, ele anota seu rosto. Quando você sai mais tarde, ele reconhece você e deixa passar — sem precisar checar a lista novamente.
- **Network ACL = lista na porta**: cada vez que alguém passa pela porta (em qualquer direção), o segurança confere a lista do zero. Não importa se você já entrou antes — se seu nome não estiver na lista de saída, você não sai.

#### O TCP handshake como exemplo concreto

O protocolo TCP estabelece conexões em três etapas — o famoso *three-way handshake*:

```
Cliente (10.0.1.10:54321)          Servidor (10.0.2.20:443)
        │                                    │
        │──── SYN ──────────────────────────▶│  (1) Cliente inicia conexão
        │                                    │
        │◀─── SYN-ACK ───────────────────────│  (2) Servidor confirma
        │                                    │
        │──── ACK ──────────────────────────▶│  (3) Cliente confirma recebimento
        │                                    │
        │◀═══ dados ════════════════════════▶│  (4) Conexão estabelecida
```

Agora veja como cada mecanismo lida com esse fluxo:

##### Com Security Group (stateful)

```
Regra de ingress no SG do servidor:
  ALLOW tcp 0.0.0.0/0 porta 443

Pacote 1 — SYN (cliente → servidor):
  ✅ Regra de ingress corresponde → ACCEPT
  📝 ConntrackEntry criada:
     "vni:10.0.1.10:10.0.2.20:tcp:54321:443"

Pacote 2 — SYN-ACK (servidor → cliente):
  🔍 hasReverseFlow() verifica a chave invertida:
     "vni:10.0.2.20:10.0.1.10:tcp:443:54321"  ← encontrada!
  ✅ Tráfego de retorno → ACCEPT automático
  ❌ Nenhuma regra de egress necessária

Pacote 3 — ACK (cliente → servidor):
  🔍 hasReverseFlow() verifica:
     "vni:10.0.1.10:10.0.2.20:tcp:54321:443"  ← encontrada!
  ✅ ACCEPT automático via conntrack
```

**Resultado**: uma única regra de ingress na porta 443 é suficiente. O tráfego de retorno é permitido automaticamente.

##### Com Network ACL (stateless)

```
Regras de ingress na NACL da subnet do servidor:
  100  ALLOW tcp 0.0.0.0/0 porta 443
  *    DENY  all

Regras de egress na NACL da subnet do servidor:
  ???  (sem regra para portas efêmeras)

Pacote 1 — SYN (cliente → servidor):
  ✅ Regra 100 de ingress corresponde → ALLOW

Pacote 2 — SYN-ACK (servidor → cliente):
  🔍 Avalia regras de EGRESS do zero (sem memória)
  ❌ Nenhuma regra de egress para porta efêmera 54321
  ❌ Catch-all DENY → REJECT

Conexão falha! O SYN-ACK nunca chega ao cliente.
```

**Resultado**: para que o TCP funcione com NACL, é preciso uma regra de egress explícita para a faixa de portas efêmeras (tipicamente 1024–65535):

```
Regras de egress corrigidas:
  100  ALLOW tcp 0.0.0.0/0 portas 1024–65535   ← portas efêmeras
  *    DENY  all
```

> **Resumo**: SG é stateful — uma regra de ingress cobre o fluxo inteiro. NACL é stateless — você precisa de regras explícitas para *ambas* as direções de cada conexão.

---

### 8.2 O Padrão Strategy no SecurityGroupEvaluator

O `SecurityGroupHandler` não implementa a lógica de avaliação diretamente. Ele delega para uma interface — o padrão **Strategy** (GoF).

#### Por que Strategy aqui?

Sem Strategy, trocar o algoritmo de avaliação (por exemplo, para um avaliador mais restritivo em ambientes de alta segurança) exigiria modificar o `SecurityGroupHandler` — violando o Open/Closed Principle. Com Strategy, basta injetar uma implementação diferente.

#### A interface SecurityGroupEvaluator

```java
// src/main/java/com/mycloud/vpc/data/SecurityGroupEvaluator.java

/**
 * Strategy (GoF) for evaluating SecurityGroup rules.
 * Allows swapping the evaluation algorithm without changing SecurityGroupHandler.
 */
public interface SecurityGroupEvaluator {

    /**
     * Evaluates if the packet is permitted by the given rules.
     * Considers ConntrackTable for stateful return traffic.
     *
     * @return ACCEPT if permitted, REJECT if denied
     */
    FlowAction evaluate(PacketContext ctx, List<SecurityGroupRule> rules, ConntrackTable conntrack);
}
```

#### O SecurityGroupHandler como contexto do Strategy

```java
// src/main/java/com/mycloud/vpc/data/SecurityGroupHandler.java

public class SecurityGroupHandler extends AbstractPipelineHandler {

    private final CompiledStateRepository compiledStateRepo;
    private final SecurityGroupEvaluator evaluator;   // ← Strategy injetado
    private final ConntrackTable conntrack;

    public SecurityGroupHandler(CompiledStateRepository compiledStateRepo,
                                SecurityGroupEvaluator evaluator,
                                ConntrackTable conntrack) {
        this.compiledStateRepo = compiledStateRepo;
        this.evaluator = evaluator;
        this.conntrack = conntrack;
    }

    @Override
    public boolean handle(PacketContext ctx) {
        // ...busca CompiledAttachmentState...
        List<SecurityGroupRule> sgRules = stateOpt.get().expandedSgRules();

        // Delega completamente para o Strategy — sem lógica de avaliação aqui
        FlowAction result = evaluator.evaluate(ctx, sgRules, conntrack);

        if (result == FlowAction.REJECT) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("SecurityGroup denied the packet");
            return false;
        }

        PipelineHandler next = getNext();
        return next == null || next.handle(ctx);
    }
}
```

O `SecurityGroupHandler` é apenas o *contexto* do padrão Strategy: ele sabe *quando* avaliar (após routing, antes de forwarding) e *o que* avaliar (as `expandedSgRules` do `CompiledAttachmentState`), mas delega o *como* para o `SecurityGroupEvaluator`.

---

### 8.3 DefaultSGEvaluator — O Algoritmo em Detalhe

A implementação padrão do Strategy é o `DefaultSGEvaluator`. Seu algoritmo tem três etapas em ordem fixa:

```
1. Conntrack check  →  tráfego de retorno? ACCEPT imediato
2. Rule evaluation  →  alguma regra ALLOW corresponde? ACCEPT + registra fluxo
3. Implicit deny    →  nenhuma correspondência → REJECT
```

#### O código completo

```java
// src/main/java/com/mycloud/vpc/data/DefaultSGEvaluator.java

public class DefaultSGEvaluator implements SecurityGroupEvaluator {

    @Override
    public FlowAction evaluate(PacketContext ctx, List<SecurityGroupRule> rules,
                               ConntrackTable conntrack) {
        // Etapa 1: Stateful — tráfego de retorno de fluxo estabelecido é sempre permitido
        if (conntrack.hasReverseFlow(ctx)) {
            return FlowAction.ACCEPT;
        }

        // Etapa 2: Avalia regras como união (OR para ALLOW) — primeiro ALLOW vence
        for (SecurityGroupRule rule : rules) {
            if (rule.action() == RuleAction.ALLOW && matchesRule(rule, ctx)) {
                trackNewFlow(ctx, conntrack);   // registra o fluxo no conntrack
                return FlowAction.ACCEPT;
            }
        }

        // Etapa 3: Deny implícito — nenhuma regra ALLOW correspondeu
        return FlowAction.REJECT;
    }

    private void trackNewFlow(PacketContext ctx, ConntrackTable conntrack) {
        if (ctx.getNetworkContext() == null) return;
        long now = System.currentTimeMillis();
        ConntrackEntry entry = new ConntrackEntry(
            ctx.getSourceIp(),
            ctx.getDestinationIp(),
            ctx.getProtocol(),
            ctx.getSourcePort(),
            ctx.getDestinationPort(),
            ctx.getNetworkContext(),
            now,   // createdAt
            now    // lastSeenAt
        );
        conntrack.track(entry);
    }

    private boolean matchesRule(SecurityGroupRule rule, PacketContext ctx) {
        // "-1" significa todos os protocolos
        if (!"-1".equals(rule.protocol()) && !rule.protocol().equals(ctx.getProtocol())) {
            return false;
        }
        // Porta de destino deve estar dentro do range da regra
        if (ctx.getDestinationPort() < rule.portRangeStart()
                || ctx.getDestinationPort() > rule.portRangeEnd()) {
            return false;
        }
        // IP de origem deve estar contido no CIDR da regra
        try {
            int srcIpInt = ipToInt(ctx.getSourceIp());
            return rule.cidrBlock().containsIp(srcIpInt);
        } catch (Exception e) {
            return false;
        }
    }
}
```

#### Por que "union (OR para ALLOW)"?

Quando um Attachment tem múltiplos Security Groups, as regras de *todos* os grupos são concatenadas em `expandedSgRules`. A semântica é: se *qualquer* regra ALLOW de *qualquer* grupo corresponder, o pacote é aceito. Não existe DENY explícito em SG — o deny é sempre implícito (ausência de ALLOW).

Isso contrasta com NACLs, onde DENY é explícito e pode aparecer em qualquer posição da lista ordenada.

---

### 8.4 ConntrackTable — O Coração do Enforcement Stateful

A `ConntrackTable` é a estrutura que dá "memória" ao Security Group. Ela rastreia fluxos estabelecidos para que o tráfego de retorno seja permitido automaticamente.

#### A chave de lookup: 6-tuple

```java
// src/main/java/com/mycloud/vpc/data/ConntrackTable.java

private static String forwardKey(NetworkContext ctx, String srcIp, String dstIp,
                                  String proto, int srcPort, int dstPort) {
    return ctx.vni() + ":" + srcIp + ":" + dstIp + ":" + proto + ":" + srcPort + ":" + dstPort;
}
```

A chave combina o **VNI** (isolamento de tenant) com o **5-tuple** clássico de rede:

```
"42:10.0.1.10:10.0.2.20:tcp:54321:443"
  │   │          │        │    │     └── porta de destino
  │   │          │        │    └──────── porta de origem
  │   │          │        └───────────── protocolo
  │   │          └────────────────────── IP de destino
  │   └───────────────────────────────── IP de origem
  └───────────────────────────────────── VNI (namespace do tenant)
```

O VNI é essencial: dois tenants diferentes podem ter IPs idênticos (ambos usando `10.0.1.10`). Sem o VNI na chave, os fluxos de tenants distintos colidiriam na tabela.

#### ConntrackEntry — o registro imutável

```java
// src/main/java/com/mycloud/vpc/data/ConntrackEntry.java

public record ConntrackEntry(
    String sourceIp,
    String destinationIp,
    String protocol,
    int sourcePort,
    int destinationPort,
    NetworkContext networkContext,   // VNI + attachmentId
    long createdAt,                  // quando o fluxo foi estabelecido
    long lastSeenAt                  // para expiração por inatividade
) {}
```

O campo `lastSeenAt` permite que entradas antigas sejam removidas via `expireEntries(maxAgeMs)` — evitando que a tabela cresça indefinidamente para conexões TCP que foram encerradas sem FIN/RST.

#### hasReverseFlow — detectando tráfego de retorno

```java
// src/main/java/com/mycloud/vpc/data/ConntrackTable.java

public boolean hasReverseFlow(PacketContext ctx) {
    if (ctx.getNetworkContext() == null) return false;

    // Inverte src/dst para construir a chave do fluxo original
    String key = forwardKey(
        ctx.getNetworkContext(),
        ctx.getDestinationIp(), ctx.getSourceIp(),   // ← invertido
        ctx.getProtocol(),
        ctx.getDestinationPort(), ctx.getSourcePort() // ← invertido
    );
    return entries.containsKey(key);
}
```

A lógica é elegante: para saber se um pacote é tráfego de retorno, basta verificar se existe uma entrada com src e dst *invertidos*. Se o SYN original foi `10.0.1.10:54321 → 10.0.2.20:443`, o SYN-ACK de retorno é `10.0.2.20:443 → 10.0.1.10:54321`. Invertendo src/dst do SYN-ACK, chegamos exatamente à chave do SYN original.

#### Exemplo completo: TCP handshake pelo conntrack

```
═══════════════════════════════════════════════════════════════
PACOTE 1: SYN  (10.0.1.10:54321 → 10.0.2.20:443, VNI=42)
═══════════════════════════════════════════════════════════════

DefaultSGEvaluator.evaluate():
  1. conntrack.hasReverseFlow(ctx)
     → chave buscada: "42:10.0.2.20:10.0.1.10:tcp:443:54321"
     → não encontrada → false

  2. Avalia regras:
     Regra: ALLOW tcp 0.0.0.0/0 porta 443
     → protocolo "tcp" == "tcp" ✅
     → porta 443 ∈ [443, 443] ✅
     → 10.0.1.10 ∈ 0.0.0.0/0 ✅
     → MATCH!

  3. trackNewFlow():
     ConntrackEntry criada:
       sourceIp      = "10.0.1.10"
       destinationIp = "10.0.2.20"
       protocol      = "tcp"
       sourcePort    = 54321
       destinationPort = 443
       networkContext  = NetworkContext(vni=42, ...)

     Chave armazenada: "42:10.0.1.10:10.0.2.20:tcp:54321:443"

  → FlowAction.ACCEPT ✅

═══════════════════════════════════════════════════════════════
PACOTE 2: SYN-ACK  (10.0.2.20:443 → 10.0.1.10:54321, VNI=42)
═══════════════════════════════════════════════════════════════

DefaultSGEvaluator.evaluate():
  1. conntrack.hasReverseFlow(ctx)
     → inverte src/dst: chave buscada:
       "42:10.0.1.10:10.0.2.20:tcp:54321:443"
     → ENCONTRADA! ✅

  → FlowAction.ACCEPT ✅  (sem avaliar nenhuma regra)

═══════════════════════════════════════════════════════════════
PACOTE 3: ACK  (10.0.1.10:54321 → 10.0.2.20:443, VNI=42)
═══════════════════════════════════════════════════════════════

DefaultSGEvaluator.evaluate():
  1. conntrack.hasReverseFlow(ctx)
     → chave buscada: "42:10.0.2.20:10.0.1.10:tcp:443:54321"
     → ENCONTRADA! (mesma entrada do SYN-ACK) ✅

  → FlowAction.ACCEPT ✅  (sem avaliar nenhuma regra)
```

> **Observação**: o ACK do cliente também passa pelo `hasReverseFlow` com sucesso porque a entrada criada no SYN (`10.0.1.10 → 10.0.2.20`) é o "fluxo reverso" do ACK (`10.0.2.20 → 10.0.1.10` invertido = `10.0.1.10 → 10.0.2.20`). O conntrack cobre o fluxo inteiro com uma única entrada.

---

### 8.5 NetworkAcl — Enforcement Stateless no Perímetro

Enquanto o Security Group opera no nível do Attachment (instância), a Network ACL opera no nível da **Subnet** (perímetro). Cada pacote que entra ou sai de uma subnet é avaliado pela NACL associada — independentemente de qualquer conexão anterior.

#### O modelo de dados

```java
// src/main/java/com/mycloud/vpc/intent/NetworkAcl.java

public record NetworkAcl(
    String networkAclId,
    String virtualNetworkId,
    List<NetworkAclRule> ingressRules,   // regras de entrada na subnet
    List<NetworkAclRule> egressRules,    // regras de saída da subnet
    boolean isDefault,
    long createdAt
) implements IntentElement { ... }

// src/main/java/com/mycloud/vpc/intent/NetworkAclRule.java

public record NetworkAclRule(
    int ruleNumber,          // ordem de avaliação — menor número = maior prioridade
    RuleDirection direction, // INGRESS ou EGRESS
    String protocol,         // "tcp", "udp", "icmp", "-1" (todos)
    int portRangeStart,
    int portRangeEnd,
    CidrBlock cidrBlock,
    RuleAction action        // ALLOW ou DENY (explícito!)
) {}
```

Diferente do `SecurityGroupRule`, a `NetworkAclRule` tem um campo `action` que pode ser `DENY` explícito — e um `ruleNumber` que define a ordem de avaliação.

#### Avaliação por ruleNumber crescente — primeira correspondência vence

```java
// src/main/java/com/mycloud/vpc/data/NetworkAclHandler.java

List<NetworkAclRule> sortedRules = stateOpt.get().orderedNaclRules().stream()
        .sorted(Comparator.comparingInt(NetworkAclRule::ruleNumber))
        .toList();

for (NetworkAclRule rule : sortedRules) {
    if (matchesRule(rule, ctx)) {
        if (rule.action() == RuleAction.DENY) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("NetworkAcl DENY rule " + rule.ruleNumber());
            return false;
        }
        // ALLOW — continua para o próximo handler
        PipelineHandler next = getNext();
        return next == null || next.handle(ctx);
    }
}

// Nenhuma regra correspondeu — deny implícito (stateless)
ctx.setAction(FlowAction.REJECT);
ctx.setRejectionReason("NetworkAcl implicit deny (no matching rule)");
return false;
```

O loop para na **primeira** regra que corresponder — seja ALLOW ou DENY. Regras com `ruleNumber` menor têm prioridade absoluta sobre regras com número maior.

#### Exemplo com regras conflitantes

Considere esta NACL de ingress:

```
ruleNumber  protocolo  CIDR            portas    ação
──────────  ─────────  ──────────────  ────────  ──────
100         tcp        10.0.0.0/8      443–443   ALLOW
200         tcp        10.0.1.0/24     443–443   DENY
32767       all        0.0.0.0/0       0–65535   DENY   ← catch-all
```

Para o pacote `10.0.1.5 → porta 443`:

```
Regra 100: protocolo tcp ✅, porta 443 ✅, 10.0.1.5 ∈ 10.0.0.0/8 ✅
→ MATCH na regra 100 → ALLOW ✅

A regra 200 (DENY para 10.0.1.0/24) nunca é avaliada!
```

Isso é contra-intuitivo: a regra mais específica (10.0.1.0/24) tem número maior e perde para a regra mais ampla (10.0.0.0/8) com número menor. **Em NACLs, a ordem numérica é absoluta — não há "mais específico vence" como no LPM de rotas.**

Para bloquear `10.0.1.0/24` mas permitir o restante de `10.0.0.0/8`, a NACL correta seria:

```
ruleNumber  protocolo  CIDR            portas    ação
──────────  ─────────  ──────────────  ────────  ──────
100         tcp        10.0.1.0/24     443–443   DENY   ← bloqueia /24 primeiro
200         tcp        10.0.0.0/8      443–443   ALLOW  ← permite o restante do /8
32767       all        0.0.0.0/0       0–65535   DENY   ← catch-all
```

#### A regra catch-all (ruleNumber 32767)

O `VpcService` cria automaticamente uma regra catch-all com `ruleNumber = 32767` ao criar uma nova VirtualNetwork:

```
ruleNumber 32767  DENY  all  0.0.0.0/0  0–65535
```

Esta regra garante que pacotes sem correspondência sejam sempre negados — mesmo que o operador esqueça de adicionar um DENY explícito. É o "deny implícito" tornado explícito para garantir comportamento determinístico.

#### A NACL padrão (ALLOW ALL)

A NACL padrão criada com cada VirtualNetwork contém regras que permitem todo tráfego antes do catch-all:

```
Ingress:
  100   ALLOW  all  0.0.0.0/0  0–65535   ← permite tudo
  32767 DENY   all  0.0.0.0/0  0–65535   ← catch-all (nunca alcançado)

Egress:
  100   ALLOW  all  0.0.0.0/0  0–65535   ← permite tudo
  32767 DENY   all  0.0.0.0/0  0–65535   ← catch-all (nunca alcançado)
```

Isso permite que novos tenants comecem com conectividade total e restrinjam progressivamente — ao contrário de começar com tudo bloqueado e abrir porta por porta.

---

### 8.6 Tabela Comparativa: Security Group vs Network ACL

| Característica | Security Group | Network ACL |
|---|---|---|
| **Escopo** | Attachment (instância individual) | Subnet (todas as instâncias da subnet) |
| **Modelo** | Stateful — lembra conexões estabelecidas | Stateless — cada pacote avaliado do zero |
| **Tráfego de retorno** | Automático via `ConntrackTable` | Requer regra de egress explícita |
| **Avaliação de regras** | União (OR): qualquer ALLOW vence | Ordem numérica: primeiro match vence |
| **DENY explícito** | Não — deny é sempre implícito | Sim — `RuleAction.DENY` na regra |
| **Regras por direção** | `ingressRules` e `egressRules` separadas | `ingressRules` e `egressRules` separadas |
| **Múltiplos por recurso** | Sim — vários SGs por Attachment | Não — uma NACL por Subnet |
| **Padrão GoF** | Strategy (`SecurityGroupEvaluator`) | Chain of Responsibility (pipeline) |
| **Handler no pipeline** | `SecurityGroupHandler` (4ª posição) | `NetworkAclHandler` (2ª posição) |
| **Caso de uso principal** | Controle fino por instância (ex: permitir SSH apenas de um bastion) | Bloqueio de perímetro de subnet (ex: bloquear faixa de IPs suspeitos) |
| **Quando usar** | Regras de acesso entre serviços específicos | Políticas de rede amplas por subnet |

#### Quando usar cada um?

**Use Security Group quando:**
- Você precisa controlar acesso entre instâncias específicas (ex: apenas o servidor de aplicação pode acessar o banco de dados na porta 5432)
- O tráfego de retorno deve ser permitido automaticamente (conexões TCP normais)
- Você quer regras que seguem a instância independentemente de qual subnet ela esteja

**Use Network ACL quando:**
- Você quer uma camada de defesa adicional no perímetro da subnet
- Você precisa bloquear explicitamente faixas de IPs (ex: bloquear um range de IPs maliciosos para toda a subnet)
- Você quer garantias de segurança que não dependem da configuração correta dos SGs de cada instância

**Melhor prática — defesa em profundidade:**

```
Internet
    │
    ▼
[NACL da subnet pública]     ← 1ª linha: bloqueia IPs/portas indesejados
    │
    ▼
[Security Group do servidor] ← 2ª linha: permite apenas tráfego necessário
    │
    ▼
[NACL da subnet privada]     ← 3ª linha: isola a camada de dados
    │
    ▼
[Security Group do banco]    ← 4ª linha: apenas app servers na porta 5432
```

As duas camadas se complementam: NACLs fornecem proteção de perímetro ampla e rápida; SGs fornecem controle granular e stateful por instância.

---

### Resumo da Seção 8

| Conceito | Detalhe |
|---|---|
| **Stateful (SG)** | `ConntrackTable` lembra fluxos estabelecidos; tráfego de retorno é automático |
| **Stateless (NACL)** | Cada pacote avaliado independentemente; regras de egress explícitas necessárias |
| **Padrão Strategy** | `SecurityGroupEvaluator` + `DefaultSGEvaluator` — algoritmo de avaliação intercambiável |
| **Algoritmo DefaultSGEvaluator** | conntrack check → rule evaluation (OR/union) → implicit deny |
| **Chave ConntrackTable** | `"vni:srcIp:dstIp:proto:srcPort:dstPort"` — 6-tuple com isolamento por VNI |
| **hasReverseFlow** | Inverte src/dst para detectar tráfego de retorno de fluxo estabelecido |
| **ConntrackEntry** | Record imutável com `createdAt` + `lastSeenAt` para expiração por inatividade |
| **NACL ruleNumber** | Ordem crescente; primeiro match vence — independente de especificidade do CIDR |
| **DENY explícito** | Apenas em NACL; em SG o deny é sempre implícito (ausência de ALLOW) |
| **Catch-all 32767** | Regra DENY automática no ruleNumber máximo — garante deny implícito determinístico |
| **NACL padrão** | ALLOW ALL (regra 100) antes do catch-all — tenant começa com conectividade total |
| **Escopo** | SG → Attachment; NACL → Subnet |
| **Defesa em profundidade** | NACL (perímetro) + SG (instância) = duas camadas independentes de segurança |

> Na próxima seção, veremos como o módulo expõe observabilidade através de flow logging e métricas — permitindo que operadores monitorem e diagnostiquem o comportamento da rede em produção.

---

## Seção 9: Observabilidade — Flow Logging e Métricas

O módulo VPC expõe dois mecanismos de observabilidade: **flow logging** para auditoria e diagnóstico de fluxos individuais, e **métricas** para monitoramento operacional contínuo. Ambos são opcionais e injetados no `PacketPipeline` — se não configurados, o pipeline funciona normalmente sem overhead.

---

### 9.1 FlowLogRecord — O Que é Registrado

Cada evento de flow logging é representado por um `FlowLogRecord` imutável:

```java
public record FlowLogRecord(
    NetworkContext networkContext,  // VNI + attachmentId — identifica o tenant e a "tomada"
    String sourceIp,                // IP de origem do pacote
    String destinationIp,           // IP de destino do pacote
    String protocol,                // Protocolo: "TCP", "UDP", "ICMP"
    int sourcePort,                 // Porta de origem (0 para ICMP)
    int destinationPort,            // Porta de destino (0 para ICMP)
    FlowAction action,              // ACCEPT ou REJECT — decisão do pipeline
    long packetCount,               // Número de pacotes neste registro (1 por emissão)
    long byteCount,                 // Bytes transferidos (0 — não rastreado neste nível)
    long timestamp                  // Epoch millis do momento do processamento
) {}
```

O `NetworkContext` (VNI + attachmentId) é o campo mais importante: ele garante que registros de tenants diferentes nunca se confundam, mesmo que usem os mesmos IPs privados.

---

### 9.2 FlowLogger — Habilitando por Escopo

O `FlowLogger` suporta três escopos de habilitação independentes. Um fluxo é registrado quando **qualquer** dos escopos correspondentes está habilitado:

```java
FlowLogger logger = new FlowLogger();

// Habilitar para uma VirtualNetwork inteira (todos os Attachments da VN)
logger.enableForVirtualNetwork("vn-abc123");

// Habilitar para uma Subnet específica
logger.enableForSubnet("subnet-xyz789");

// Habilitar para um Attachment específico (granularidade máxima)
logger.enableForAttachment("att-001");
```

Os três escopos usam `ConcurrentHashMap.newKeySet()` internamente, garantindo thread-safety sem locks explícitos. Para desabilitar, os métodos simétricos `disableFor*` removem o ID do conjunto.

**Consultando registros:**

```java
List<FlowLogRecord> records = logger.getRecords(); // visão imutável
logger.clear(); // limpa todos os registros
```

---

### 9.3 Como o PacketPipeline Verifica o Escopo

O `PacketPipeline` verifica `isEnabledForAttachment` antes de emitir um registro. A verificação usa o `sourceAttachmentId` do `PacketContext`, que é preenchido pelo `ClassificationHandler` no início do pipeline:

```java
// Trecho de PacketPipeline.emitFlowLog()
private void emitFlowLog(PacketContext ctx, FlowAction result) {
    if (flowLogger != null
            && ctx.getNetworkContext() != null
            && ctx.getSourceAttachmentId() != null
            && flowLogger.isEnabledForAttachment(ctx.getSourceAttachmentId())) {
        FlowLogRecord record = new FlowLogRecord(
            ctx.getNetworkContext(),
            ctx.getSourceIp(),
            ctx.getDestinationIp(),
            ctx.getProtocol(),
            ctx.getSourcePort(),
            ctx.getDestinationPort(),
            result,
            1L,   // packetCount = 1 por pacote
            0L,   // byteCount = 0 (não rastreado neste nível)
            System.currentTimeMillis()
        );
        flowLogger.log(record);
    }
}
```

> **Nota:** A verificação atual usa apenas `isEnabledForAttachment`. Para habilitar logging por VN ou Subnet, o operador deve habilitar cada Attachment individualmente, ou estender `emitFlowLog` para consultar os três escopos em cascata.

O `emitFlowLog` é chamado tanto no fast-path (cache hit) quanto no slow-path (pipeline completo), garantindo que nenhum pacote seja omitido dos logs independentemente do caminho percorrido.

---

### 9.4 Métricas e Golden Signals

O `PacketPipeline` expõe quatro métricas via `MetricsCollector`, mapeadas diretamente para os **Four Golden Signals** do SRE:

| Métrica (`vpc.pipeline.*`) | Golden Signal | O que mede |
|---|---|---|
| `vpc.pipeline.packets.processed` | **Traffic** (tráfego) | Total de pacotes processados pelo pipeline |
| `vpc.pipeline.packets.rejected` | **Errors** (erros) | Pacotes rejeitados por qualquer handler |
| `vpc.pipeline.latency.ms` | **Latency** (latência) | Tempo de processamento por pacote (ms) |
| `vpc.pipeline.cache.hits` | **Saturation** (saturação) | Taxa de acerto do FlowCache (0.0–1.0) |

As constantes de nome de métrica estão definidas no próprio `PacketPipeline`:

```java
private static final String METRIC_PROCESSED = "vpc.pipeline.packets.processed";
private static final String METRIC_REJECTED   = "vpc.pipeline.packets.rejected";
private static final String METRIC_CACHE_HITS = "vpc.pipeline.cache.hits";
private static final String METRIC_LATENCY    = "vpc.pipeline.latency.ms";
```

**Como as métricas são registradas:**

```java
// Trecho de PacketPipeline.recordMetrics()
metricsCollector.recordRequest(METRIC_PROCESSED);          // traffic

if (result == FlowAction.REJECT) {
    metricsCollector.recordRequest(METRIC_REJECTED);       // errors
}

double latencyMs = System.currentTimeMillis() - startMs;
metricsCollector.recordLatency(METRIC_LATENCY, latencyMs); // latency

// Cache hit rate como saturação (0.0–1.0)
double hitRate = total > 0 ? (double) cacheHits.get() / total : 0.0;
metricsCollector.recordSaturation(METRIC_CACHE_HITS, hitRate); // saturation
```

A **saturação** é modelada como taxa de acerto do cache: quanto mais próxima de 1.0, menos o pipeline precisa executar o slow-path completo. Uma queda brusca nessa taxa pode indicar invalidação excessiva de cache (ex: recompilações frequentes do `RuleCompiler`).

**Configurando o pipeline com observabilidade:**

```java
PacketPipeline pipeline = new PacketPipeline(new FlowCache());

// Flow logging para um Attachment específico
FlowLogger logger = new FlowLogger();
logger.enableForAttachment("att-001");
pipeline.setFlowLogger(logger);

// Métricas via MetricsCollector
MetricsCollector metrics = new MetricsCollector(new InMemoryMetricsRepository());
pipeline.setMetricsCollector(metrics);

// Ambos são opcionais — passar null desabilita sem afetar o processamento
pipeline.setFlowLogger(null);       // desabilita flow logging
pipeline.setMetricsCollector(null); // desabilita métricas
```

---

### Resumo da Seção 9

| Conceito | Detalhe |
|---|---|
| **FlowLogRecord** | Record imutável com 5-tuple + NetworkContext + FlowAction + timestamp |
| **NetworkContext no log** | Garante isolamento entre tenants mesmo com IPs sobrepostos |
| **Escopos de habilitação** | `enableForVirtualNetwork`, `enableForSubnet`, `enableForAttachment` |
| **Thread-safety** | `ConcurrentHashMap.newKeySet()` para os conjuntos de escopos habilitados |
| **Verificação no pipeline** | `isEnabledForAttachment` checado antes de emitir — zero overhead se desabilitado |
| **Fast-path + slow-path** | `emitFlowLog` é chamado em ambos os caminhos — nenhum pacote é omitido |
| **`vpc.pipeline.packets.processed`** | Golden Signal: Traffic — volume de pacotes processados |
| **`vpc.pipeline.packets.rejected`** | Golden Signal: Errors — pacotes bloqueados por handlers |
| **`vpc.pipeline.latency.ms`** | Golden Signal: Latency — tempo de processamento por pacote |
| **`vpc.pipeline.cache.hits`** | Golden Signal: Saturation — taxa de acerto do FlowCache |
| **Injeção opcional** | `setFlowLogger(null)` e `setMetricsCollector(null)` desabilitam sem side effects |
