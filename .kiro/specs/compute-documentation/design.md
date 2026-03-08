# Design — Documentação Didática do Módulo Compute

## Visão Geral

Este documento descreve o design da documentação didática do módulo `com.mycloud.compute`. O objetivo é produzir um conjunto de documentos que expliquem o módulo de forma progressiva — do conceito ao código — para dois públicos principais:

1. **Desenvolvedores contribuidores**: precisam entender o design para modificar ou estender o módulo com segurança.
2. **Estudantes de sistemas distribuídos**: querem aprender como um serviço de computação em nuvem (EC2-like) é implementado na prática, com padrões de projeto reais.

A documentação será organizada em um único arquivo principal (`compute-internals.md`) com seções progressivas, complementado por um guia de extensão (`compute-extension-guide.md`) e um glossário técnico (`compute-glossary.md`).

---

## Estrutura da Documentação

```
docs/compute/
├── compute-internals.md          # Documento principal — arquitetura e funcionamento
├── compute-extension-guide.md    # Guia prático de extensão e contribuição
└── compute-glossary.md           # Glossário técnico de termos
```

---

## Conteúdo de `compute-internals.md`

### Seção 1: Por que Compute? O Problema da Orquestração Multi-Tenant

Explica o problema fundamental: múltiplos tenants precisam de instâncias de computação isoladas sobre infraestrutura física compartilhada. Apresenta a analogia com um hotel (quartos privados em prédio compartilhado, recepção que coordena check-in/check-out). Introduz o conceito de instância como unidade de computação virtualizada e como o módulo implementa um serviço EC2-like.

### Seção 2: Arquitetura Geral — Os Componentes e Seus Papéis

Usa a metáfora de uma construtora:
- **ComputeAPI** = o balcão de atendimento (recebe pedidos dos clientes)
- **AdmissionService** = o departamento jurídico (valida, autoriza, garante que não há pedidos duplicados)
- **Orchestrator** = o gerente de obras (coordena todas as etapas do provisionamento)
- **PlacementService** = o engenheiro de terrenos (decide onde construir)
- **HostAgent** = o mestre de obras no canteiro (executa o que o gerente mandou)
- **InstanceStateMachine** = o diário de obra (registra cada mudança de estado)

Inclui diagrama Mermaid de alto nível mostrando os componentes e seus relacionamentos. Tabela com os padrões GoF utilizados e o papel de cada um.

### Seção 3: Entidades de Domínio — O Vocabulário do Sistema

Para cada entidade, apresenta:
1. Analogia do mundo real
2. Código Java com comentários
3. Invariantes que o sistema garante

Ordem: `InstanceId` → `InstanceType` → `ENI` → `ComputeComponent` → `NetworkComponent` → `StorageComponent` → `ContextComponent` → `InstanceAggregate`

Diagrama de composição do `InstanceAggregate` mostrando suas partes.

### Seção 4: Lifecycle — A Máquina de Estados (State Pattern)

Explica o padrão State (GoF) com a analogia de um semáforo inteligente (cada luz tem regras sobre para qual luz pode mudar). Mostra o diagrama de transições de estado. Detalha a interface `InstanceStateHandler` e cada implementação concreta. Explica o `InstanceStateMachine.transition()` passo a passo. Mostra como o Observer é combinado com o State para notificar `LifecycleObserver`s.

### Seção 5: Admission Control — O Portão de Entrada

Explica o problema de idempotência em sistemas distribuídos (o que acontece se o cliente reenviar a mesma requisição?). Mostra o fluxo de 6 passos do `AdmissionService`. Explica o `ClientToken` e o `IdempotencyStore`. Detalha as validações de parâmetros. Explica por que o `LaunchRequest` é persistido antes de qualquer efeito colateral.

### Seção 6: Placement — Onde a Instância Vai Rodar (Strategy Pattern)

Explica o padrão Strategy (GoF) com a analogia de um GPS que pode usar diferentes algoritmos de rota (menor distância, menor tempo, evitar pedágios). Mostra a interface `PlacementStrategy` e as duas implementações. Descreve as duas fases: filtro (hard constraints) e score (soft constraints). Explica o `PlacementLease` como reserva transacional via `LockManager`.

### Seção 7: Orchestrator — O Maestro do Provisionamento

Explica o workflow de provisionamento como uma máquina de estados. Mostra o diagrama de estados do workflow com todas as transições. Descreve cada fase em detalhe com o código relevante. Explica o mecanismo de rollback. Mostra como os `WorkflowEvent`s formam uma trilha de auditoria.

### Seção 8: HostAgent e ReconciliationLoop — O Agente no Host (Template Method)

Explica o padrão Template Method (GoF) com a analogia de uma receita de bolo (a sequência de passos é fixa, mas cada passo pode ser customizado). Mostra a classe abstrata `ReconciliationLoop` com o template method `reconcile()`. Descreve cada passo implementado pelo `HostAgent`. Explica a interação com o `VMMProvider` para criar/iniciar/parar VMs. Explica o `HeartbeatPublisher` e sua importância para detecção de zombies.

### Seção 9: API de Compute — Fachada e Command Pattern

Explica o padrão Command (GoF) com a analogia de um controle remoto (cada botão encapsula uma ação). Mostra a interface `ComputeCommand<R>`. Lista todos os Commands com uma frase sobre cada um. Mostra o fluxo de `RunInstancesCommand` em detalhe. Explica o `CommandContext` para auditoria.

### Seção 10: Health Monitoring — Detecção de Zombies

Explica o problema de instâncias zombie em sistemas distribuídos. Mostra o fluxo de detecção via `ZombieDetector`. Explica o threshold de degradação e os eventos emitidos. Mostra o fluxo de reconexão de host.

### Seção 11: VMM — Abstração sobre o Runtime (Adapter Pattern)

Explica o padrão Adapter (GoF) com a analogia de um adaptador de tomada (permite conectar aparelhos com plugues diferentes). Mostra a interface `VMMProvider`. Explica o `RuntimeAdapter` como camada de tradução. Mostra as duas implementações: `MockVMMProvider` e `ContainerVMMProvider`.

### Seção 12: Integração com VPC e Observabilidade

Explica como o `NetworkProvider` desacopla o compute do VPC. Mostra o ciclo de vida de uma ENI. Lista os pontos de coleta de métricas. Explica os Golden Signals aplicados ao módulo.

---

## Conteúdo de `compute-extension-guide.md`

Guia prático com exemplos de código para:
- Adicionar um novo `ComputeCommand`
- Implementar uma nova `PlacementStrategy`
- Adicionar um novo `VMMProvider`
- Adicionar um novo `LifecycleObserver`
- Adicionar um novo repositório

---

## Conteúdo de `compute-glossary.md`

Glossário técnico com definições precisas de todos os termos do domínio.

---

## Princípios de Escrita

1. **Progressivo**: cada seção assume que o leitor leu as anteriores
2. **Concreto antes de abstrato**: analogia → conceito → código
3. **Código real**: usar o código implementado, não pseudocódigo genérico
4. **Diagramas Mermaid**: para fluxos e relações entre componentes
5. **Exemplos executáveis**: snippets que podem ser copiados e rodados nos testes existentes
