# Guia de Extensão do Módulo VPC

Este guia mostra como estender o módulo `com.mycloud.vpc` sem quebrar o design existente.
Cada seção apresenta um ponto de extensão com passos numerados e um exemplo completo funcional.

---

## 1. Adicionar um novo `PipelineHandler`

> **Requisito:** 12.1

O `PacketPipeline` usa o padrão **Chain of Responsibility**: cada handler processa um aspecto
do pacote e decide se passa para o próximo ou rejeita. Para adicionar um novo handler, você
não precisa modificar nenhum handler existente — apenas implementar a interface e registrar
no pipeline (Open/Closed Principle).

### Passo 1 — Estender `AbstractPipelineHandler`

`AbstractPipelineHandler` já gerencia o ponteiro `next`, então você só precisa implementar
`name()` e `handle(PacketContext)`:

```java
// src/main/java/com/mycloud/vpc/data/AbstractPipelineHandler.java (existente)
public abstract class AbstractPipelineHandler implements PipelineHandler {

    private PipelineHandler next;

    @Override
    public void setNext(PipelineHandler next) { this.next = next; }

    @Override
    public PipelineHandler getNext() { return next; }
}
```

### Passo 2 — Implementar `name()` e `handle(PacketContext)`

- `name()` retorna um identificador único usado em logs e métricas.
- `handle(PacketContext ctx)` retorna `true` para continuar a cadeia, `false` para rejeitar.
- Para rejeitar, defina `ctx.setAction(FlowAction.REJECT)` e `ctx.setRejectionReason(...)`.
- Para continuar, chame `getNext().handle(ctx)` (ou retorne `true` se for o último).

### Passo 3 — Registrar no pipeline na ordem correta

Use `pipeline.addHandler(handler)` — os handlers são encadeados na ordem de inserção.
A ordem padrão é: `ClassificationHandler → NetworkAclHandler → RoutingHandler →
SecurityGroupHandler → ForwardingHandler`. Insira seu handler na posição adequada.

### Exemplo completo: `RateLimitHandler`

Este handler rejeita pacotes de uma origem que excede um threshold de requisições por segundo.

```java
package com.mycloud.vpc.data;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Rejeita pacotes de origens que excedem o threshold de pacotes por segundo.
 * Deve ser inserido após o ClassificationHandler (que popula sourceAttachmentId).
 */
public class RateLimitHandler extends AbstractPipelineHandler {

    private final int maxPacketsPerSecond;
    private final ConcurrentHashMap<String, WindowCounter> counters = new ConcurrentHashMap<>();

    public RateLimitHandler(int maxPacketsPerSecond) {
        this.maxPacketsPerSecond = maxPacketsPerSecond;
    }

    @Override
    public String name() {
        return "RateLimitHandler";
    }

    @Override
    public boolean handle(PacketContext ctx) {
        String sourceId = ctx.getSourceAttachmentId();
        if (sourceId == null) {
            // ClassificationHandler ainda não rodou — deixa passar
            PipelineHandler next = getNext();
            return next == null || next.handle(ctx);
        }

        WindowCounter counter = counters.computeIfAbsent(sourceId, id -> new WindowCounter());
        if (counter.increment() > maxPacketsPerSecond) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("RateLimitHandler: threshold excedido para " + sourceId);
            return false;
        }

        PipelineHandler next = getNext();
        return next == null || next.handle(ctx);
    }

    /** Contador de janela deslizante de 1 segundo. */
    private static class WindowCounter {
        private final AtomicLong count = new AtomicLong(0);
        private volatile long windowStart = System.currentTimeMillis();

        long increment() {
            long now = System.currentTimeMillis();
            if (now - windowStart >= 1000) {
                count.set(0);
                windowStart = now;
            }
            return count.incrementAndGet();
        }
    }
}
```

**Registrando no pipeline** (após `ClassificationHandler`, antes de `NetworkAclHandler`):

```java
PacketPipeline pipeline = new PacketPipeline(flowCache);

// Ordem: Classification → RateLimit → NACL → Routing → SG → Forwarding
pipeline.addHandler(new ClassificationHandler(attachmentRepo, vnRepo));
pipeline.addHandler(new RateLimitHandler(1000));          // novo handler
pipeline.addHandler(new NetworkAclHandler(compiledStateRepo));
pipeline.addHandler(new RoutingHandler(compiledStateRepo));
pipeline.addHandler(new SecurityGroupHandler(compiledStateRepo, evaluator, conntrack));
pipeline.addHandler(new ForwardingHandler(mappingService));
```

> **Dica:** Para remover o handler sem alterar os demais, use
> `pipeline.removeHandler("RateLimitHandler")`.

---

## 2. Implementar um `SecurityGroupEvaluator` alternativo

> **Requisito:** 12.3

O `SecurityGroupHandler` delega a avaliação de regras para um `SecurityGroupEvaluator`
(padrão **Strategy**). Isso permite trocar o algoritmo de avaliação sem modificar o handler.

### A interface `SecurityGroupEvaluator`

```java
// src/main/java/com/mycloud/vpc/data/SecurityGroupEvaluator.java (existente)
public interface SecurityGroupEvaluator {

    /**
     * Avalia se o pacote é permitido pelas regras fornecidas.
     *
     * @return ACCEPT se permitido, REJECT se negado
     */
    FlowAction evaluate(PacketContext ctx, List<SecurityGroupRule> rules, ConntrackTable conntrack);
}
```

O `DefaultSGEvaluator` existente é **stateful**: verifica a `ConntrackTable` primeiro e
cria entradas para novos fluxos permitidos. Se você quiser um avaliador **stateless** —
que avalia cada pacote independentemente, sem memória de conexões — basta implementar
a interface sem usar o `conntrack`.

### Exemplo completo: `StrictSGEvaluator` (stateless)

Este avaliador não usa conntrack: cada pacote é avaliado pelas regras do zero.
Tráfego de retorno (ex.: SYN-ACK) precisa de uma regra de egress explícita.

```java
package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.RuleAction;
import com.mycloud.vpc.intent.SecurityGroupRule;
import java.util.List;

/**
 * Avaliador stateless de Security Group.
 * Não usa ConntrackTable — cada pacote é avaliado pelas regras do zero.
 * Útil para ambientes que exigem auditoria completa de cada pacote.
 */
public class StrictSGEvaluator implements SecurityGroupEvaluator {

    @Override
    public FlowAction evaluate(PacketContext ctx, List<SecurityGroupRule> rules,
                               ConntrackTable conntrack) {
        // Sem verificação de conntrack — avalia regras diretamente
        for (SecurityGroupRule rule : rules) {
            if (rule.action() == RuleAction.ALLOW && matchesRule(rule, ctx)) {
                return FlowAction.ACCEPT;
            }
        }
        // Deny implícito
        return FlowAction.REJECT;
    }

    private boolean matchesRule(SecurityGroupRule rule, PacketContext ctx) {
        if (!"-1".equals(rule.protocol()) && !rule.protocol().equals(ctx.getProtocol())) {
            return false;
        }
        if (ctx.getDestinationPort() < rule.portRangeStart()
                || ctx.getDestinationPort() > rule.portRangeEnd()) {
            return false;
        }
        try {
            int srcIpInt = ipToInt(ctx.getSourceIp());
            return rule.cidrBlock().containsIp(srcIpInt);
        } catch (Exception e) {
            return false;
        }
    }

    private static int ipToInt(String ip) {
        String[] parts = ip.split("\\.");
        int result = 0;
        for (String part : parts) {
            result = (result << 8) | Integer.parseInt(part);
        }
        return result;
    }
}
```

### Como injetar no `SecurityGroupHandler`

O `SecurityGroupHandler` recebe o `SecurityGroupEvaluator` via construtor — basta passar
a implementação desejada:

```java
// Usando o avaliador padrão (stateful)
SecurityGroupEvaluator defaultEvaluator = new DefaultSGEvaluator();
SecurityGroupHandler sgHandler = new SecurityGroupHandler(
    compiledStateRepo, defaultEvaluator, conntrack);

// Trocando para o avaliador estrito (stateless)
SecurityGroupEvaluator strictEvaluator = new StrictSGEvaluator();
SecurityGroupHandler sgHandlerStrict = new SecurityGroupHandler(
    compiledStateRepo, strictEvaluator, conntrack);
```

> **Atenção:** O `StrictSGEvaluator` não cria entradas na `ConntrackTable`, então tráfego
> de retorno (ex.: respostas TCP) será rejeitado a menos que haja uma regra explícita
> permitindo-o. Isso é o comportamento esperado para um avaliador stateless.

---

## 3. Adicionar um novo `NextHopType` e repositório

> **Requisitos:** 12.2, 12.4

### 3.1 Adicionar um novo `NextHopType`

O enum `NextHopType` define os tipos de destino de uma rota. Os tipos existentes são:

```java
// src/main/java/com/mycloud/vpc/intent/NextHopType.java (existente)
public enum NextHopType {
    LOCAL,      // tráfego intra-VPC
    GATEWAY,    // egresso via gateway externo
    PEERING,    // tráfego inter-VPC (VPC peering)
    BLACKHOLE   // descarte explícito
}
```

Suponha que você queira adicionar `NAT` para suportar NAT Gateway. Há três lugares a atualizar:

**1. O enum `NextHopType`** — adicione o novo valor:

```java
public enum NextHopType {
    LOCAL,
    GATEWAY,
    PEERING,
    BLACKHOLE,
    NAT         // novo: encaminha para um NAT Gateway
}
```

**2. O `RoutingHandler`** — adicione o tratamento do novo tipo no método `handle()`:

```java
// Trecho do RoutingHandler.handle() — adicione o case NAT
NextHopIntent nextHop = routeOpt.get().nextHop();

switch (nextHop.type()) {
    case BLACKHOLE -> {
        ctx.setAction(FlowAction.REJECT);
        ctx.setRejectionReason("BLACKHOLE route for destination: " + ctx.getDestinationIp());
        return false;
    }
    case NAT -> {
        // NAT: define o targetId como o ID do NAT Gateway para o ForwardingHandler resolver
        ctx.setResolvedNextHop(nextHop);
        // Aqui você pode adicionar lógica específica de NAT, como reescrever o IP de origem
    }
    default -> ctx.setResolvedNextHop(nextHop);
}
```

**3. A serialização** — o `RouteDomainSerializer` e `RouteDomainParser` já usam
`NextHopType.name()` e `NextHopType.valueOf()`, então **nenhuma alteração é necessária**
nesses arquivos. O novo valor `NAT` será serializado como a string `"NAT"` e desserializado
corretamente pelo `valueOf()`.

```java
// RouteDomainSerializer — já funciona com o novo tipo (sem alteração)
m.put("nextHopType", route.nextHop().type().name()); // serializa "NAT"

// RouteDomainParser — já funciona com o novo tipo (sem alteração)
NextHopType type = NextHopType.valueOf(str(m, "nextHopType")); // desserializa "NAT"
```

> **Resumo das alterações para um novo `NextHopType`:**
>
> | Arquivo | O que fazer |
> |---|---|
> | `NextHopType.java` | Adicionar o novo valor ao enum |
> | `RoutingHandler.java` | Adicionar tratamento do novo tipo |
> | `RouteDomainSerializer.java` | Nenhuma alteração necessária |
> | `RouteDomainParser.java` | Nenhuma alteração necessária |

### 3.2 Criar um novo repositório

O padrão de repositório do módulo é: **interface de domínio + implementação InMemory com
`ConcurrentHashMap`**. Isso desacopla o domínio da persistência e facilita testes.

Suponha que você queira adicionar um repositório para `NatGateway`:

**1. Defina a entidade de domínio:**

```java
package com.mycloud.vpc.intent;

/**
 * Representa um NAT Gateway associado a uma Subnet pública.
 */
public record NatGateway(
    String natGatewayId,
    String virtualNetworkId,
    String subnetId,
    String publicIp,
    long createdAt
) {}
```

**2. Defina a interface do repositório:**

```java
package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.NatGateway;
import java.util.List;
import java.util.Optional;

/**
 * Repositório para persistência de {@link NatGateway}.
 */
public interface NatGatewayRepository {

    Optional<NatGateway> findById(String natGatewayId);

    void save(NatGateway natGateway);

    void delete(String natGatewayId);

    List<NatGateway> findByVirtualNetworkId(String virtualNetworkId);
}
```

**3. Implemente com `ConcurrentHashMap`:**

```java
package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.NatGateway;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Implementação InMemory de {@link NatGatewayRepository}.
 * Thread-safe via ConcurrentHashMap — sem necessidade de sincronização explícita.
 */
public class InMemoryNatGatewayRepository implements NatGatewayRepository {

    private final ConcurrentHashMap<String, NatGateway> store = new ConcurrentHashMap<>();

    @Override
    public Optional<NatGateway> findById(String natGatewayId) {
        return Optional.ofNullable(store.get(natGatewayId));
    }

    @Override
    public void save(NatGateway natGateway) {
        store.put(natGateway.natGatewayId(), natGateway);
    }

    @Override
    public void delete(String natGatewayId) {
        store.remove(natGatewayId);
    }

    @Override
    public List<NatGateway> findByVirtualNetworkId(String virtualNetworkId) {
        return store.values().stream()
                .filter(ng -> virtualNetworkId.equals(ng.virtualNetworkId()))
                .collect(Collectors.toList());
    }
}
```

> **Por que `ConcurrentHashMap`?** O Data Plane processa pacotes em múltiplas threads
> simultaneamente. O `ConcurrentHashMap` garante operações atômicas de leitura e escrita
> sem locks explícitos, mantendo O(1) para `get()` e `put()` — essencial para o throughput
> do pipeline.

---

## Pontos de Extensão — Resumo

| Ponto de Extensão | Interface/Classe Base | Como Registrar |
|---|---|---|
| Novo handler no pipeline | `AbstractPipelineHandler` | `pipeline.addHandler(handler)` |
| Novo avaliador de SG | `SecurityGroupEvaluator` | Injetar no construtor do `SecurityGroupHandler` |
| Novo tipo de NextHop | `NextHopType` (enum) | Adicionar valor + tratar no `RoutingHandler` |
| Novo repositório | Interface própria | Implementar com `ConcurrentHashMap` |
| Novo observer de mapeamento | `MappingObserver` | `mappingService.addObserver(observer)` |
| Novo observer de topologia | `TopologyEventObserver` | `vpcService.addTopologyObserver(observer)` |
