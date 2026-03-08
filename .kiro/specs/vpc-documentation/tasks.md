# Plano de Implementação: Documentação Didática do Módulo VPC

## Visão Geral

Produzir três documentos didáticos que cobrem o módulo `com.mycloud.vpc` de forma progressiva: do problema que resolve até como estendê-lo. Os documentos são escritos em Markdown com diagramas Mermaid e exemplos de código Java retirados da implementação real.

## Tarefas

- [x] 1. Criar `docs/vpc/vpc-internals.md` — Seções 1 e 2: Contexto e Metáfora dos Três Planos
  - [x] 1.1 Escrever Seção 1: "Por que VPC? O Problema do Isolamento Multi-Tenant"
    - Explicar o problema de múltiplos tenants em infraestrutura compartilhada
    - Analogia com apartamentos em um prédio
    - Introduzir VNI como mecanismo de isolamento (dois tenants podem usar 10.0.0.0/16 porque o VNI distingue os namespaces)
    - Mostrar que o módulo substitui os records simples em `com.mycloud.compute.network`
    - _Requisito: 1.1, 1.2_
  - [x] 1.2 Escrever Seção 2: "Os Três Planos — Uma Metáfora"
    - Metáfora do restaurante (pedido → cozinha → entrega)
    - Diagrama Mermaid de alto nível com os três planos e componentes principais
    - Tabela com os 6 padrões GoF utilizados e o papel de cada um
    - _Requisito: 1.3, 1.4, 1.5_

- [x] 2. Criar Seção 3: "Entidades de Domínio — O Vocabulário do Sistema"
  - [x] 2.1 Documentar `CidrBlock` como value object
    - Explicar o que é CIDR e por que é um value object (imutável, sem identidade)
    - Mostrar o record com comentários em cada campo
    - Explicar as validações: RFC 1918, prefixo /16–/28, host bits zerados
    - Mostrar como funciona `isContainedIn`, `overlaps`, `containsIp` com exemplos numéricos
    - Explicar os 5 endereços reservados em cada Subnet (rede, gateway, DNS, reservado, broadcast)
    - _Requisito: 2.4_
  - [x] 2.2 Documentar `VirtualNetwork`, `Subnet`, `Attachment`
    - Para cada: analogia do mundo real + record Java comentado + invariantes
    - VirtualNetwork: "o apartamento privado do tenant" — VNI como número do apartamento
    - Subnet: "um cômodo dentro do apartamento" — AZ como andar do prédio
    - Attachment: "a tomada de rede" — IP e MAC como identidade permanente
    - _Requisito: 2.1, 2.2, 2.3_
  - [x] 2.3 Documentar `RouteDomain`, `SecurityGroup`, `NetworkAcl`, `NetworkContext`
    - RouteDomain: "o mapa de rotas" — rota LOCAL imutável como regra fundamental
    - SecurityGroup: "o porteiro stateful" — lembra quem entrou para deixar sair
    - NetworkAcl: "a lista de acesso stateless" — avalia cada pacote do zero
    - NetworkContext: "a chave de identidade de um fluxo" — VNI + attachmentId
    - Diagrama ER simplificado mostrando relações entre entidades
    - _Requisito: 2.1, 2.5, 2.6_

- [x] 3. Criar Seção 4: "Intent Plane — VpcService em Detalhe"
  - [x] 3.1 Documentar `createVirtualNetwork` com fluxo anotado
    - Passo 1: validação de CIDR (RFC 1918 + prefixo)
    - Passo 2: aquisição de lock para alocação atômica de VNI
    - Passo 3: criação do RouteDomain padrão com rota LOCAL
    - Passo 4: criação do SecurityGroup padrão (regras vazias)
    - Passo 5: criação da NetworkAcl padrão (ALLOW ALL + catch-all DENY 32767)
    - Explicar por que o LockManager é necessário (race condition sem lock)
    - _Requisito: 3.1, 3.2_
  - [x] 3.2 Documentar `createSubnet` e `createAttachment`
    - createSubnet: validação de containment, overlap detection, AZ binding
    - createAttachment: alocação de IP (loop de firstUsable até broadcast-1), geração de MAC
    - Mostrar como o VpcService chama MappingService e RuleCompiler após criar Attachment
    - _Requisito: 3.3, 3.4_
  - [x] 3.3 Documentar authorized overloads e TopologyEvents
    - Mostrar o padrão de overload com `Principal` para enforcement IAM
    - Explicar `VpcAuthorizationHelper.authorizeResource`
    - Mostrar os três tipos de TopologyEvent: ATTACHMENT_CREATED, ATTACHMENT_REMOVED, SUBNET_CHANGED
    - Exemplo de código completo: criar VN → Subnet → Attachment
    - _Requisito: 3.5, 3.6, 3.7_

- [x] 4. Criar Seção 5: "Control Plane — RuleCompiler (Visitor Pattern)"
  - [x] 4.1 Explicar o padrão Visitor com analogia
    - Analogia: inspetor sanitário que visita diferentes tipos de estabelecimentos (restaurante, farmácia, escola) e aplica checklists diferentes para cada tipo
    - Mostrar `IntentElement.accept()` e `IntentVisitor` com o código real
    - Explicar por que o Visitor desacopla o algoritmo de compilação das entidades
    - _Requisito: 4.1, 4.2_
  - [x] 4.2 Documentar o fluxo de compilação passo a passo
    - Mostrar o método `compile(Attachment)` com comentários em cada etapa
    - Explicar o "contexto de compilação" (campos currentVn, currentSubnet, etc.)
    - Mostrar como cada `visit()` acumula informações
    - Explicar as invariantes validadas e as exceções lançadas
    - _Requisito: 4.3, 4.8_
  - [x] 4.3 Documentar `CompiledAttachmentState` e `CompiledRouteTable`
    - Explicar por que o estado derivado é imutável (thread-safety, snapshot consistente)
    - Explicar o versionamento monotônico (AtomicLong) e por que o Data Plane consome versões completas
    - Mostrar o algoritmo LPM com exemplo numérico: rotas 10.0.0.0/16, 10.0.1.0/24, 0.0.0.0/0 — qual vence para 10.0.1.5?
    - _Requisito: 4.4, 4.5_
  - [x] 4.4 Documentar compilação incremental
    - Explicar por que recompilar todos os Attachments seria ineficiente
    - Mostrar os três métodos de recompilação incremental com o escopo de cada um
    - Diagrama mostrando: mudança em SG → quais Attachments são recompilados
    - _Requisito: 4.6, 4.7_

- [x] 5. Criar Seção 6: "Control Plane — MappingService (Observer Pattern)"
  - [x] 5.1 Explicar o problema e o padrão Observer
    - Problema: sem MappingService, o Data Plane precisaria de ARP/flooding para descobrir destinos
    - Analogia Observer: sistema de notificações push (como push notifications no celular)
    - Mostrar `MappingObserver` interface e como registrar um observer
    - _Requisito: 5.1, 5.2_
  - [x] 5.2 Documentar o ciclo de vida de um mapeamento
    - Mostrar a chave de lookup `"vni:privateIp"` e por que é única globalmente
    - Fluxo: createAttachment → register → resolve (ForwardingHandler) → deleteAttachment → deregister
    - Explicar por que ConcurrentHashMap garante O(1) e thread-safety
    - _Requisito: 5.3, 5.4, 5.5, 5.6_

- [x] 6. Criar Seção 7: "Data Plane — PacketPipeline (Chain of Responsibility)"
  - [x] 6.1 Explicar o padrão Chain of Responsibility com analogia
    - Analogia: linha de segurança em aeroporto (check-in → documentos → raio-X → embarque)
    - Cada etapa pode barrar o passageiro (pacote) ou deixar passar para a próxima
    - Mostrar `PipelineHandler` interface e `AbstractPipelineHandler`
    - _Requisito: 6.1, 6.2_
  - [x] 6.2 Documentar cada handler em detalhe
    - **ClassificationHandler**: identifica Attachment pelo attachmentId, deriva NetworkContext (VNI + attachmentId)
    - **NetworkAclHandler**: busca CompiledAttachmentState, avalia regras NACL por ruleNumber crescente, primeira correspondência vence
    - **RoutingHandler**: LPM na CompiledRouteTable, rejeita BLACKHOLE, define resolvedNextHop
    - **SecurityGroupHandler**: delega para SecurityGroupEvaluator (Strategy), verifica ConntrackTable primeiro
    - **ForwardingHandler**: resolve destino via MappingService, rejeita se destino desconhecido
    - _Requisito: 6.3_
  - [x] 6.3 Documentar fast-path via FlowCache
    - Explicar o que é um "fluxo" (5-tuple + NetworkContext)
    - Mostrar como o primeiro pacote popula o cache e os subsequentes usam fast-path
    - Mostrar a estrutura do `FlowContext` record
    - Diagrama de sequência: primeiro pacote (slow-path) vs segundo pacote (fast-path)
    - _Requisito: 6.4, 6.5_
  - [x] 6.4 Documentar extensibilidade e métricas
    - Mostrar como `addHandler`/`removeHandler` funcionam sem alterar handlers existentes (OCP)
    - Listar as 4 métricas: packets processed, packets rejected, pipeline latency, cache hit rate
    - Mostrar como o `MetricsCollector` é injetado (null-safe)
    - _Requisito: 6.6, 6.7_

- [x] 7. Criar Seção 8: "Security Groups vs Network ACLs"
  - [x] 7.1 Documentar a diferença stateful vs stateless
    - Exemplo concreto: TCP handshake (SYN → SYN-ACK → ACK)
    - Com SG stateful: SYN permitido → ConntrackEntry criada → SYN-ACK permitido automaticamente
    - Com NACL stateless: SYN permitido pela regra de ingress → SYN-ACK precisa de regra de egress explícita
    - _Requisito: 7.1, 8.1_
  - [x] 7.2 Documentar `DefaultSGEvaluator` e `ConntrackTable`
    - Mostrar o padrão Strategy: interface `SecurityGroupEvaluator` + `DefaultSGEvaluator`
    - Algoritmo do DefaultSGEvaluator: conntrack check → rule evaluation → implicit deny
    - Mostrar a chave da ConntrackTable: `"vni:srcIp:dstIp:proto:srcPort:dstPort"`
    - Explicar `hasReverseFlow`: inverte src/dst para detectar tráfego de retorno
    - Exemplo completo: SYN → ConntrackEntry → SYN-ACK via conntrack
    - _Requisito: 7.2, 7.3, 7.4, 7.5, 7.6_
  - [x] 7.3 Documentar NetworkAcl e tabela comparativa
    - Mostrar avaliação por ruleNumber crescente com exemplo de regras conflitantes
    - Explicar a regra catch-all (ruleNumber 32767) e a NACL padrão (ALLOW ALL)
    - Tabela comparativa SG vs NACL: escopo, stateful/stateless, avaliação, caso de uso
    - _Requisito: 8.2, 8.3, 8.4, 8.5_

- [x] 8. Criar Seção 9: "Observabilidade — Flow Logging e Métricas"
  - [x] 8.1 Documentar FlowLogger e FlowLogRecord
    - Mostrar os campos do FlowLogRecord e o que cada um representa
    - Mostrar como habilitar por escopo: enableForVirtualNetwork, enableForSubnet, enableForAttachment
    - Explicar como o PacketPipeline verifica `isEnabledForAttachment` antes de emitir
    - _Requisito: 11.1, 11.2, 11.3_
  - [x] 8.2 Documentar métricas e Golden Signals
    - Listar as 4 métricas com seus nomes de métrica (`vpc.pipeline.*`)
    - Mapear para Golden Signals: latency (pipeline latency), traffic (packets processed), errors (packets rejected), saturation (cache hit rate)
    - _Requisito: 11.3, 11.4_

- [x] 9. Criar `docs/vpc/vpc-extension-guide.md` — Guia de Extensão
  - [x] 9.1 Guia: adicionar um novo PipelineHandler
    - Passo 1: implementar `AbstractPipelineHandler`
    - Passo 2: implementar `name()` e `handle(PacketContext)`
    - Passo 3: registrar no pipeline na ordem correta
    - Exemplo: `RateLimitHandler` que rejeita pacotes acima de um threshold
    - _Requisito: 12.1_
  - [x] 9.2 Guia: implementar um SecurityGroupEvaluator alternativo
    - Mostrar a interface `SecurityGroupEvaluator`
    - Exemplo: `StrictSGEvaluator` que não usa conntrack (stateless)
    - Como injetar no `SecurityGroupHandler`
    - _Requisito: 12.3_
  - [x] 9.3 Guia: adicionar um novo NextHopType e repositório
    - Mostrar o que precisa ser atualizado ao adicionar um NextHopType (enum, RoutingHandler, serialização)
    - Mostrar o padrão de repositório: interface + InMemoryImpl com ConcurrentHashMap
    - _Requisito: 12.2, 12.4_

- [ ] 10. Criar `docs/vpc/vpc-glossary.md` — Glossário Técnico
  - [x] 10.1 Escrever glossário com todos os termos do domínio
    - Incluir: VNI, VXLAN, CIDR, LPM, Conntrack, 5-tuple, Overlay Network, VTEP, AZ, ENI
    - Incluir termos do sistema: Intent Plane, Control Plane, Data Plane, CompiledAttachmentState, FlowContext, NetworkContext
    - Incluir padrões GoF usados: Visitor, Observer, Chain of Responsibility, Strategy, Adapter
    - _Requisito: todos_


## Notas

- Toda documentação em Português (pt-BR), alinhado com o idioma do projeto
- Exemplos de código devem ser retirados da implementação real em `src/main/java/com/mycloud/vpc/`
- Diagramas Mermaid devem ser testados para garantir que renderizam
- A documentação deve ser autocontida — um leitor sem acesso ao código deve conseguir entender o sistema
- Referências cruzadas entre seções são encorajadas (ex: "como vimos na Seção 5...")
- Cada padrão GoF deve ser explicado com analogia antes de mostrar o código
