# Design — Documentação Didática do Módulo VPC

## Visão Geral

Este documento descreve o design da documentação didática do módulo `com.mycloud.vpc`. O objetivo é produzir um conjunto de documentos que expliquem o módulo de forma progressiva — do conceito ao código — para dois públicos principais:

1. **Desenvolvedores contribuidores**: precisam entender o design para modificar ou estender o módulo com segurança.
2. **Estudantes de sistemas distribuídos**: querem aprender como virtualização de rede é implementada na prática, com padrões de projeto reais.

A documentação será organizada em um único arquivo principal (`vpc-internals.md`) com seções progressivas, complementado por um guia de extensão (`vpc-extension-guide.md`) e um glossário técnico (`vpc-glossary.md`).

---

## Estrutura da Documentação

```
docs/vpc/
├── vpc-internals.md          # Documento principal — arquitetura e funcionamento
├── vpc-extension-guide.md    # Guia prático de extensão e contribuição
└── vpc-glossary.md           # Glossário técnico de termos
```

---

## Conteúdo de `vpc-internals.md`

### Seção 1: Por que VPC? O Problema do Isolamento Multi-Tenant

Explica o problema fundamental: múltiplos tenants compartilhando a mesma infraestrutura física precisam de isolamento de rede. Apresenta a analogia com apartamentos em um prédio (infraestrutura compartilhada, espaços privados isolados). Introduz o VNI como o "número do apartamento" que distingue tenants mesmo quando usam o mesmo espaço de endereçamento.

### Seção 2: Os Três Planos — Uma Metáfora

Usa a metáfora de um restaurante:
- **Intent Plane** = o cardápio e o pedido do cliente (o que você quer)
- **Control Plane** = a cozinha preparando o prato (transformando o pedido em algo executável)
- **Data Plane** = o garçom entregando o prato (execução em tempo real)

Inclui diagrama Mermaid de alto nível mostrando os três planos e seus componentes principais.

### Seção 3: Entidades de Domínio — O Vocabulário do Sistema

Para cada entidade, apresenta:
1. Analogia do mundo real
2. Record Java com comentários
3. Invariantes que o sistema garante

Ordem: CidrBlock → VirtualNetwork → Subnet → Attachment → RouteDomain → SecurityGroup → NetworkAcl → NetworkContext

### Seção 4: Intent Plane — VpcService em Detalhe

Explica o VpcService como fachada (Facade pattern implícito). Mostra os fluxos principais com pseudocódigo anotado. Explica o LockManager para alocação atômica de VNI. Mostra o padrão de "authorized overloads" para IAM.

### Seção 5: Control Plane — RuleCompiler (Visitor Pattern)

Explica o Visitor pattern com a analogia de um inspetor visitando diferentes tipos de estabelecimentos. Mostra o fluxo de compilação passo a passo. Explica CompiledAttachmentState como "snapshot otimizado para o Data Plane". Detalha LPM com exemplo numérico.

### Seção 6: Control Plane — MappingService (Observer Pattern)

Explica o Observer pattern com a analogia de um serviço de notificações. Mostra o ciclo de vida de um mapeamento. Explica por que O(1) lookup importa no Data Plane.

### Seção 7: Data Plane — PacketPipeline (Chain of Responsibility)

Explica o Chain of Responsibility com a analogia de uma linha de segurança em um aeroporto. Descreve cada handler em detalhe. Explica o fast-path via FlowCache. Inclui diagrama de sequência do fluxo completo.

### Seção 8: Security Groups vs Network ACLs

Tabela comparativa. Explica stateful vs stateless com exemplo de TCP handshake. Detalha ConntrackTable e DefaultSGEvaluator.

### Seção 9: Observabilidade

Flow logging e métricas. Mapeamento para Golden Signals.

---

## Conteúdo de `vpc-extension-guide.md`

Guia prático com exemplos de código para:
- Adicionar um novo PipelineHandler
- Implementar um SecurityGroupEvaluator alternativo
- Adicionar um novo NextHopType
- Criar um novo repositório

---

## Conteúdo de `vpc-glossary.md`

Glossário técnico com definições precisas de todos os termos do domínio.

---

## Princípios de Escrita

1. **Progressivo**: cada seção assume que o leitor leu as anteriores
2. **Concreto antes de abstrato**: analogia → conceito → código
3. **Código real**: usar o código implementado, não pseudocódigo genérico
4. **Diagramas Mermaid**: para fluxos e relações entre componentes
5. **Exemplos executáveis**: snippets que podem ser copiados e rodados nos testes existentes
