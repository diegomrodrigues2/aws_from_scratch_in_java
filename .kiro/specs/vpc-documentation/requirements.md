# Documento de Requisitos — Documentação Didática do Módulo VPC

## Introdução

Este documento define os requisitos para a criação de uma **documentação didática e detalhada** do módulo `com.mycloud.vpc`, implementado como parte do projeto `cloud_from_scratch`. O objetivo é produzir material educativo que explique, de forma progressiva e acessível, como o módulo funciona internamente — desde os conceitos fundamentais de rede virtual até os padrões de projeto GoF aplicados e o fluxo completo de um pacote no Data Plane.

A documentação deve ser útil tanto para desenvolvedores que vão **contribuir** com o módulo quanto para estudantes que querem **aprender** como sistemas de virtualização de rede são construídos na prática. O material deve conectar teoria (conceitos de redes, padrões GoF) com a implementação concreta em Java.

---

## Glossário

- **Intent Plane**: Plano declarativo — onde o tenant expressa o que quer (topologia, políticas)
- **Control Plane**: Plano de compilação — transforma intenção em estado derivado otimizado
- **Data Plane**: Plano de execução — processa pacotes usando o estado derivado já compilado
- **VNI**: VXLAN Network Identifier — número de 24 bits que isola redes de tenants distintos
- **LPM**: Longest Prefix Match — algoritmo de roteamento que escolhe a rota mais específica
- **Conntrack**: Connection Tracking — rastreamento de conexões para enforcement stateful
- **GoF**: Gang of Four — autores do livro clássico de padrões de projeto

---

## Requisitos

### Requisito 1: Visão Geral e Contexto

**User Story:** Como leitor da documentação, eu quero entender o propósito do módulo VPC e como ele se encaixa no sistema maior, para que eu tenha contexto antes de mergulhar nos detalhes técnicos.

#### Critérios de Aceitação

1. A documentação SHALL apresentar o problema que o módulo resolve: isolamento multi-tenant de rede sobre infraestrutura compartilhada.
2. A documentação SHALL explicar a analogia com AWS VPC para leitores familiarizados com cloud computing.
3. A documentação SHALL apresentar os três planos (Intent, Control, Data) com uma metáfora intuitiva antes de entrar em detalhes técnicos.
4. A documentação SHALL incluir um diagrama de alto nível mostrando como os três planos se relacionam.
5. A documentação SHALL listar os padrões GoF utilizados com uma frase explicando o papel de cada um.

---

### Requisito 2: Conceitos Fundamentais de Rede Virtual

**User Story:** Como leitor da documentação, eu quero entender os conceitos de rede virtual (VirtualNetwork, Subnet, Attachment, RouteDomain, SecurityGroup, NetworkAcl) antes de ver o código, para que eu possa relacionar os termos técnicos com o que eles representam no mundo real.

#### Critérios de Aceitação

1. A documentação SHALL explicar cada entidade de domínio com uma analogia do mundo real.
2. A documentação SHALL mostrar o record Java de cada entidade com comentários explicando cada campo.
3. A documentação SHALL explicar o conceito de VNI e por que ele permite CIDRs sobrepostos entre tenants.
4. A documentação SHALL explicar o `CidrBlock` como value object: o que valida, como funciona o parsing, e por que os primeiros 4 + último endereço de uma Subnet são reservados.
5. A documentação SHALL apresentar um diagrama ER simplificado mostrando as relações entre entidades.
6. A documentação SHALL explicar o `NetworkContext` (VNI + attachmentId) como a "chave de identidade" de um fluxo.

---

### Requisito 3: Intent Plane — VpcService em Detalhe

**User Story:** Como desenvolvedor, eu quero entender como o VpcService funciona como fachada do Intent Plane, para que eu saiba como criar e gerenciar recursos de rede programaticamente.

#### Critérios de Aceitação

1. A documentação SHALL mostrar o fluxo completo de `createVirtualNetwork`: validação de CIDR, alocação atômica de VNI via LockManager, criação automática de RouteDomain/SecurityGroup/NetworkAcl padrão.
2. A documentação SHALL explicar por que a alocação de VNI usa um LockManager (concorrência) e como o lock é adquirido e liberado.
3. A documentação SHALL mostrar o fluxo de `createSubnet` com as validações: CIDR contido no VN, sem overlap, AZ binding.
4. A documentação SHALL mostrar o fluxo de `createAttachment` com alocação de IP (respeitando endereços reservados) e geração de MAC.
5. A documentação SHALL explicar o padrão de "authorized overloads" — como o VpcService expõe versões com `Principal` para enforcement IAM.
6. A documentação SHALL mostrar como o VpcService emite `TopologyEvent` via Observer para notificar consumidores.
7. A documentação SHALL incluir um exemplo de código completo criando uma topologia simples (VN → Subnet → Attachment).

---

### Requisito 4: Control Plane — RuleCompiler (Visitor Pattern)

**User Story:** Como desenvolvedor, eu quero entender como o RuleCompiler usa o padrão Visitor para transformar estado declarativo em estado derivado, para que eu compreenda a separação entre "o que o tenant quer" e "o que o Data Plane precisa".

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Visitor (GoF) com uma analogia antes de mostrar o código.
2. A documentação SHALL mostrar a interface `IntentElement` e `IntentVisitor` e como as entidades implementam `accept()`.
3. A documentação SHALL descrever o fluxo de compilação: VN → Subnet → RouteDomain → SecurityGroups → NACL → Attachment.
4. A documentação SHALL explicar o `CompiledAttachmentState` — o que contém, por que é imutável, e o que significa "versionado".
5. A documentação SHALL explicar a `CompiledRouteTable` e o algoritmo LPM: como as rotas são ordenadas por prefixo decrescente e como `longestPrefixMatch` funciona.
6. A documentação SHALL explicar a compilação incremental: por que recompilar apenas os Attachments afetados (e não todos) é importante para performance.
7. A documentação SHALL mostrar os três métodos de recompilação incremental (`recompileForRouteDomain`, `recompileForSecurityGroup`, `recompileForNetworkAcl`) com exemplos de quando cada um é chamado.
8. A documentação SHALL mostrar as invariantes validadas durante a compilação e o que acontece quando são violadas.

---

### Requisito 5: Control Plane — MappingService (Observer Pattern)

**User Story:** Como desenvolvedor, eu quero entender como o MappingService resolve endpoints lógicos em localizações físicas no overlay, para que eu compreenda como o Data Plane sabe para onde encaminhar pacotes sem flooding.

#### Critérios de Aceitação

1. A documentação SHALL explicar o problema que o MappingService resolve: sem ele, o Data Plane precisaria de broadcast para descobrir onde está cada Attachment.
2. A documentação SHALL explicar o padrão Observer (GoF) com uma analogia antes de mostrar o código.
3. A documentação SHALL mostrar a estrutura do `MappingEntry` e a chave de lookup `"vni:privateIp"`.
4. A documentação SHALL explicar por que o lookup é O(1) (ConcurrentHashMap) e quando isso importa.
5. A documentação SHALL mostrar o ciclo de vida de um mapeamento: register (createAttachment) → resolve (ForwardingHandler) → deregister (deleteAttachment).
6. A documentação SHALL mostrar como adicionar um `MappingObserver` e o que acontece quando um mapeamento muda.

---

### Requisito 6: Data Plane — PacketPipeline (Chain of Responsibility)

**User Story:** Como desenvolvedor, eu quero entender como o PacketPipeline processa pacotes através de uma cadeia de handlers, para que eu compreenda cada etapa de decisão que um pacote atravessa.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Chain of Responsibility (GoF) com uma analogia antes de mostrar o código.
2. A documentação SHALL mostrar a interface `PipelineHandler` e a classe `AbstractPipelineHandler`.
3. A documentação SHALL descrever cada handler em ordem, explicando o que faz e quando rejeita:
   - `ClassificationHandler`: identifica Attachment e deriva NetworkContext
   - `NetworkAclHandler`: avalia NACL stateless por ruleNumber crescente
   - `RoutingHandler`: LPM routing, rejeita BLACKHOLE
   - `SecurityGroupHandler`: avalia SG stateful via ConntrackTable
   - `ForwardingHandler`: resolve destino via MappingService
4. A documentação SHALL explicar o mecanismo de fast-path: como o `FlowCache` evita reavaliação completa para pacotes do mesmo fluxo.
5. A documentação SHALL mostrar um diagrama de sequência do fluxo completo de um pacote (primeiro pacote + pacote subsequente via cache).
6. A documentação SHALL explicar como adicionar/remover handlers sem alterar os existentes (Open/Closed Principle).
7. A documentação SHALL mostrar como o `PacketPipeline` integra métricas via `MetricsCollector`.

---

### Requisito 7: Security Groups e ConntrackTable — Enforcement Stateful

**User Story:** Como desenvolvedor, eu quero entender como os Security Groups funcionam de forma stateful, para que eu compreenda a diferença entre SG e NACL e como o rastreamento de conexão funciona.

#### Critérios de Aceitação

1. A documentação SHALL explicar a diferença entre stateful (SG) e stateless (NACL) com um exemplo concreto de tráfego de retorno.
2. A documentação SHALL mostrar o padrão Strategy (GoF) aplicado ao `SecurityGroupEvaluator`.
3. A documentação SHALL explicar o algoritmo do `DefaultSGEvaluator`: verificação de conntrack primeiro, depois avaliação de regras como união (OR para ALLOW), deny implícito.
4. A documentação SHALL mostrar a estrutura da `ConntrackTable` e como a chave de lookup é construída (5-tuple + VNI).
5. A documentação SHALL explicar `hasReverseFlow`: como o tráfego de retorno é detectado invertendo src/dst.
6. A documentação SHALL mostrar um exemplo completo: pacote TCP SYN permitido → ConntrackEntry criada → pacote de retorno permitido via conntrack.

---

### Requisito 8: Network ACLs — Enforcement Stateless

**User Story:** Como desenvolvedor, eu quero entender como as Network ACLs funcionam como camada de segurança stateless no perímetro das subnets, para que eu compreenda quando usar NACL vs Security Group.

#### Critérios de Aceitação

1. A documentação SHALL explicar o modelo de avaliação stateless: cada pacote é avaliado independentemente, sem memória de conexões anteriores.
2. A documentação SHALL mostrar como as regras são ordenadas por `ruleNumber` crescente e por que a primeira correspondência vence.
3. A documentação SHALL explicar a regra catch-all implícita (deny no ruleNumber 32767) e a NACL padrão (ALLOW ALL).
4. A documentação SHALL mostrar um exemplo de NACL com regras conflitantes e qual vence.
5. A documentação SHALL comparar NACL vs Security Group em uma tabela: escopo, stateful/stateless, avaliação, caso de uso.

---

### Requisito 9: Integração com Compute — NetworkProvider (Adapter Pattern)

**User Story:** Como desenvolvedor do módulo de compute, eu quero entender como o NetworkProvider desacopla o compute do VPC, para que eu saiba como criar instâncias sem depender das estruturas internas do módulo VPC.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Adapter (GoF) com uma analogia antes de mostrar o código.
2. A documentação SHALL mostrar a interface `NetworkProvider` e seus métodos.
3. A documentação SHALL explicar a tradução entre `Attachment` (VPC) e `ENI` (compute).
4. A documentação SHALL mostrar o ciclo de vida de uma ENI do ponto de vista do compute: create → attach → detach → release.
5. A documentação SHALL explicar os `TopologyEvent`s emitidos e como o compute pode reagir a mudanças de rede.

---

### Requisito 10: Serialização JSON e Property-Based Testing

**User Story:** Como desenvolvedor, eu quero entender como a serialização JSON funciona e por que property-based testing é usado para validá-la, para que eu possa adicionar novos serializadores corretamente.

#### Critérios de Aceitação

1. A documentação SHALL explicar o padrão Serializer/Parser adotado e por que cada entidade tem seu próprio par.
2. A documentação SHALL mostrar um exemplo de serialização e parsing de `VirtualNetwork`.
3. A documentação SHALL explicar o conceito de "propriedade round-trip" e por que ela é importante.
4. A documentação SHALL explicar property-based testing com jqwik: o que é, como difere de testes unitários, e como as propriedades são definidas.
5. A documentação SHALL listar as 16 propriedades testadas (CidrBlock, LPM, NACL ordering, conntrack, round-trip) com uma frase explicando cada uma.

---

### Requisito 11: Observabilidade — Flow Logging e Métricas

**User Story:** Como operador da plataforma, eu quero entender como o módulo VPC expõe observabilidade, para que eu possa monitorar e diagnosticar problemas de rede.

#### Critérios de Aceitação

1. A documentação SHALL explicar o `FlowLogRecord` e quais informações ele captura.
2. A documentação SHALL mostrar como habilitar flow logging por escopo (VirtualNetwork, Subnet, Attachment).
3. A documentação SHALL listar as métricas expostas via `MetricsCollector`: packets processed, packets rejected, pipeline latency, cache hit rate.
4. A documentação SHALL explicar como as métricas se mapeiam para os Golden Signals (latência, tráfego, erros, saturação).

---

### Requisito 12: Guia de Extensão e Contribuição

**User Story:** Como desenvolvedor que quer estender o módulo, eu quero um guia prático de como adicionar novos handlers, novos tipos de NextHop, ou novos avaliadores de SG, para que eu possa contribuir sem quebrar o design existente.

#### Critérios de Aceitação

1. A documentação SHALL mostrar como adicionar um novo `PipelineHandler` (implementar interface, registrar no pipeline).
2. A documentação SHALL mostrar como adicionar um novo `NextHopType` e o que precisa ser atualizado (enum, RoutingHandler, serialização).
3. A documentação SHALL mostrar como implementar um `SecurityGroupEvaluator` alternativo (Strategy pattern).
4. A documentação SHALL mostrar como adicionar um novo repositório seguindo o padrão existente (interface + InMemory).
5. A documentação SHALL listar os pontos de extensão do sistema com uma frase sobre cada um.
