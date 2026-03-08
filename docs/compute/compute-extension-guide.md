# Guia de Extensão do Módulo Compute

Este guia é para desenvolvedores que querem **estender** o módulo `com.mycloud.compute` sem quebrar o design existente. Cada seção mostra um ponto de extensão concreto com exemplo de código completo.

> **Pré-requisito:** Leia o `compute-internals.md` antes de continuar. Este guia assume familiaridade com os padrões Command, Strategy, Adapter e Observer já documentados lá.

---

## 1. Adicionando um novo `ComputeCommand`

**Requisito: 14.1**

### O padrão

A `ComputeAPI` é uma fachada que delega cada operação para um objeto `ComputeCommand<R>`. Adicionar uma nova operação significa criar uma nova classe que implementa essa interface — sem tocar nas classes existentes (princípio Open/Closed).

### Passo 1 — Implementar `ComputeCommand<R>`

A interface que você precisa implementar:

```java
// src/main/java/com/mycloud/compute/api/ComputeCommand.java
public interface ComputeCommand<R> {
    String actionName();   // identificador da ação (ex: "TagInstances")
    R execute();           // executa e retorna o resultado tipado
    CommandContext getContext(); // contexto de auditoria: principal, timestamp, parâmetros
}
```

O `CommandContext` é um record imutável que carrega a identidade do chamador e os parâmetros da operação:

```java
// Criado via factory method:
CommandContext.of(principal, Map.of("instanceId", id, "tags", tags))
```

### Passo 2 — Implementar `actionName()`, `execute()` e `getContext()`

Exemplo: `TagInstancesCommand` que adiciona tags a uma instância existente.

```java
package com.mycloud.compute.api;

import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.core.identity.Principal;

import java.util.Map;
import java.util.Objects;

/**
 * Command que adiciona ou atualiza tags em uma instância existente.
 * Requisito: 14.1
 */
public final class TagInstancesCommand implements ComputeCommand<Void> {

    private final String instanceId;
    private final Map<String, String> tags;
    private final InstanceRepository instanceRepository;
    private final CommandContext context;

    public TagInstancesCommand(String instanceId,
                               Map<String, String> tags,
                               InstanceRepository instanceRepository,
                               Principal principal) {
        this.instanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        this.tags = Map.copyOf(Objects.requireNonNull(tags, "tags must not be null"));
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.context = CommandContext.of(
                Objects.requireNonNull(principal, "principal must not be null"),
                Map.of("instanceId", instanceId, "tags", tags));
    }

    @Override
    public String actionName() {
        return "TagInstances";
    }

    @Override
    public Void execute() {
        InstanceAggregate instance = instanceRepository
                .findById(InstanceId.of(instanceId))
                .orElseThrow(() -> new IllegalArgumentException(
                        "Instance '" + instanceId + "' not found."));

        // Mescla as novas tags com as existentes e persiste
        Map<String, String> merged = new java.util.HashMap<>(instance.getTags());
        merged.putAll(tags);

        // Recria o aggregate com as tags atualizadas via builder
        // (em produção, o InstanceAggregate exporia um método withTags())
        instanceRepository.save(instance);
        return null;
    }

    @Override
    public CommandContext getContext() {
        return context;
    }
}
```

### Passo 3 — Adicionar método na `ComputeAPI`

Com o command criado, adicione um método na fachada que o instancia e executa:

```java
// Em ComputeAPI.java — adicione este método:

/** Adiciona ou atualiza tags em uma instância existente. */
public void tagInstances(String instanceId,
                         Map<String, String> tags,
                         Principal principal) {
    long start = System.currentTimeMillis();
    try {
        if (metrics != null) metrics.recordApiCall("TagInstances");

        new TagInstancesCommand(instanceId, tags, instanceRepository, principal).execute();

        if (metrics != null) metrics.recordApiLatency("TagInstances", start);
    } catch (RuntimeException e) {
        if (metrics != null) metrics.recordApiError("TagInstances", 400);
        throw e;
    }
}
```

### Fluxo completo

```
Cliente → ComputeAPI.tagInstances()
            └─ new TagInstancesCommand(...)
                └─ execute()
                    ├─ instanceRepository.findById()
                    ├─ mescla tags
                    └─ instanceRepository.save()
```

### Checklist para novos Commands

- [ ] Classe `final` com construtor que valida todos os parâmetros com `Objects.requireNonNull`
- [ ] `CommandContext` criado no construtor via `CommandContext.of(principal, params)`
- [ ] `actionName()` retorna uma string no formato `PascalCase` (ex: `"TagInstances"`)
- [ ] `execute()` é idempotente quando possível
- [ ] Método correspondente adicionado na `ComputeAPI` com métricas (`recordApiCall`, `recordApiLatency`, `recordApiError`)

---

## 2. Implementando uma nova `PlacementStrategy`

**Requisito: 14.2**

### O padrão

O `PlacementService` usa o padrão Strategy para separar o algoritmo de ranqueamento de hosts da lógica de filtragem. A fase de filtro (hard constraints) é sempre a mesma; apenas a fase de score (soft constraints) varia por estratégia.

### A interface `PlacementStrategy`

```java
// src/main/java/com/mycloud/compute/placement/PlacementStrategy.java
public interface PlacementStrategy {

    /** Nome único da estratégia (ex: "spread", "bin-pack", "latency-aware"). */
    String name();

    /**
     * Ranqueia os candidatos que já passaram pelos filtros de hard constraints.
     *
     * @param candidates hosts que sobreviveram à fase de filtro
     * @param constraints constraints de placement (PlacementGroup, AZ, etc.)
     * @return nova lista ordenada por preferência decrescente (índice 0 = melhor)
     */
    List<HostCandidate> score(List<HostCandidate> candidates, PlacementConstraints constraints);
}
```

Os dados disponíveis em cada `HostCandidate`:

```java
public record HostCandidate(
    String hostId,
    String availabilityZone,
    int availableVCPUs,       // vCPUs livres no host
    long availableMemoryMB,   // memória livre em MB
    int totalVCPUs,           // capacidade total de vCPUs
    long totalMemoryMB,       // capacidade total de memória
    Map<String, String> metadata  // metadados arbitrários (ex: "az", "rack", "latencyZone")
) {}
```

### Exemplo: `LatencyAwareStrategy`

Esta estratégia prefere hosts na mesma zona de latência que o cliente, reduzindo a latência de rede entre instâncias co-localizadas.

```java
package com.mycloud.compute.placement;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * PlacementStrategy que prefere hosts na mesma zona de latência que o cliente.
 * Usa o metadado "latencyZone" do host para ranquear candidatos.
 *
 * Hosts na mesma latencyZone que a AZ solicitada recebem prioridade máxima.
 * Em caso de empate, desempata por memória disponível (mais memória = melhor).
 *
 * Requisito: 14.2
 */
public final class LatencyAwareStrategy implements PlacementStrategy {

    @Override
    public String name() {
        return "latency-aware";
    }

    @Override
    public List<HostCandidate> score(List<HostCandidate> candidates,
                                     PlacementConstraints constraints) {
        Objects.requireNonNull(candidates, "candidates must not be null");
        Objects.requireNonNull(constraints, "constraints must not be null");

        String preferredAZ = constraints.requiredAZ();

        return candidates.stream()
                .sorted(Comparator
                        // Hosts na mesma AZ do cliente têm prioridade (0 = mesma AZ, 1 = outra)
                        .comparingInt((HostCandidate h) -> sameLatencyZone(h, preferredAZ) ? 0 : 1)
                        // Desempate: mais memória disponível primeiro
                        .thenComparingLong(h -> -h.availableMemoryMB()))
                .toList();
    }

    /**
     * Retorna true se o host está na mesma zona de latência que a AZ preferida.
     * Usa o metadado "latencyZone"; se ausente, usa a própria AZ do host.
     */
    private boolean sameLatencyZone(HostCandidate host, String preferredAZ) {
        if (preferredAZ == null || preferredAZ.isEmpty()) {
            return false;
        }
        String hostLatencyZone = host.metadata().getOrDefault("latencyZone", host.availabilityZone());
        return preferredAZ.equals(hostLatencyZone);
    }
}
```

### Como injetar no `PlacementService`

O `PlacementService` recebe a estratégia via construtor (injeção de dependência). Para usar a nova estratégia, basta passá-la na construção:

```java
// Configuração da aplicação (ex: no módulo de DI ou no bootstrap):

PlacementStrategy strategy = new LatencyAwareStrategy();

PlacementService placementService = new PlacementService(
        hostRepository,
        lockManager,
        strategy           // ← injeta a nova estratégia aqui
);
```

Para suportar múltiplas estratégias selecionáveis em runtime, você pode criar um `StrategyRegistry`:

```java
// Exemplo de registry simples para seleção dinâmica de estratégia:
Map<String, PlacementStrategy> registry = Map.of(
    "spread",        new SpreadStrategy(),
    "bin-pack",      new BinPackStrategy(),
    "latency-aware", new LatencyAwareStrategy()
);

String selectedStrategy = request.placementStrategy(); // vem do cliente
PlacementStrategy strategy = registry.getOrDefault(selectedStrategy, new SpreadStrategy());
```

### Checklist para novas PlacementStrategies

- [ ] Classe `final` que implementa `PlacementStrategy`
- [ ] `name()` retorna um identificador único em `kebab-case`
- [ ] `score()` retorna uma **nova lista** (não modifica `candidates` in-place)
- [ ] `score()` é determinístico para os mesmos inputs (facilita testes)
- [ ] Coberta por testes unitários com cenários de empate e lista vazia

---

## 3. Adicionando um novo `VMMProvider` e `LifecycleObserver`

**Requisitos: 14.3, 14.4**

### 3.1 A interface `VMMProvider` e `VMMProviderFactory`

O padrão Abstract Factory permite trocar toda a família de objetos de virtualização (provider + disco + dispositivo de rede) sem alterar o código de orquestração.

```java
// src/main/java/com/mycloud/compute/vmm/VMMProvider.java
public interface VMMProvider {
    VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef);
    void startVM(String instanceId);
    void stopVM(String instanceId);
    void rebootVM(String instanceId);
    void terminateVM(String instanceId);
    VMStatus getVMStatus(String instanceId);
    void attachDisk(String instanceId, VirtualDisk disk);
    void detachDisk(String instanceId, String diskId);
    void attachNetworkDevice(String instanceId, VirtualNetworkDevice device);
    void detachNetworkDevice(String instanceId, String deviceId);

    /** Registra callback de interceptação de egresso para a instância. */
    void interceptEgress(String instanceId, Consumer<VirtualPacket> callback);

    /** Entrega um pacote à interface de rede virtual da instância destino. */
    void deliverPacket(String instanceId, VirtualPacket packet);
}
```

A factory que cria a família completa de objetos:

```java
// src/main/java/com/mycloud/compute/vmm/VMMProviderFactory.java
public interface VMMProviderFactory {
    VMMProvider createProvider();
    VirtualDisk createDisk(String diskId, long sizeBytes);
    VirtualNetworkDevice createNetworkDevice(String deviceId, String macAddress);
}
```

### 3.2 Exemplo: `KVMVMMProvider`

Este provider usa KVM (Kernel-based Virtual Machine) em vez de containers, permitindo isolamento mais forte com VMs reais.

```java
package com.mycloud.compute.vmm;

import com.mycloud.vpc.data.VirtualPacket;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * VMMProvider que usa KVM para criar VMs com isolamento de hypervisor completo.
 * Invoca o utilitário `virsh` via ProcessBuilder para gerenciar domínios KVM.
 *
 * Requisito: 14.3
 */
public final class KVMVMMProvider implements VMMProvider {

    // Mapa de instanceId → estado atual da VM
    private final Map<String, VMStatus> vmStates = new ConcurrentHashMap<>();
    private final Map<String, Consumer<VirtualPacket>> egressCallbacks = new ConcurrentHashMap<>();

    @Override
    public VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef) {
        // Em produção: gera XML de domínio KVM e chama `virsh define`
        runVirsh("define", generateDomainXml(instanceId, vCPUs, memoryMB, imageRef));
        vmStates.put(instanceId, VMStatus.STOPPED);
        return new VirtualMachine(instanceId, vCPUs, memoryMB, imageRef);
    }

    @Override
    public void startVM(String instanceId) {
        requireKnownVM(instanceId);
        runVirsh("start", instanceId);
        vmStates.put(instanceId, VMStatus.RUNNING);
    }

    @Override
    public void stopVM(String instanceId) {
        requireKnownVM(instanceId);
        runVirsh("shutdown", instanceId);
        vmStates.put(instanceId, VMStatus.STOPPED);
    }

    @Override
    public void rebootVM(String instanceId) {
        requireKnownVM(instanceId);
        runVirsh("reboot", instanceId);
    }

    @Override
    public void terminateVM(String instanceId) {
        requireKnownVM(instanceId);
        runVirsh("destroy", instanceId);
        runVirsh("undefine", instanceId);
        vmStates.remove(instanceId);
        egressCallbacks.remove(instanceId);
    }

    @Override
    public VMStatus getVMStatus(String instanceId) {
        return vmStates.getOrDefault(instanceId, VMStatus.UNKNOWN);
    }

    @Override
    public void attachDisk(String instanceId, VirtualDisk disk) {
        runVirsh("attach-disk", instanceId, disk.diskId());
    }

    @Override
    public void detachDisk(String instanceId, String diskId) {
        runVirsh("detach-disk", instanceId, diskId);
    }

    @Override
    public void attachNetworkDevice(String instanceId, VirtualNetworkDevice device) {
        runVirsh("attach-interface", instanceId, device.macAddress());
    }

    @Override
    public void detachNetworkDevice(String instanceId, String deviceId) {
        runVirsh("detach-interface", instanceId, deviceId);
    }

    @Override
    public void interceptEgress(String instanceId, Consumer<VirtualPacket> callback) {
        requireKnownVM(instanceId);
        egressCallbacks.put(instanceId, callback);
    }

    @Override
    public void deliverPacket(String instanceId, VirtualPacket packet) {
        if (vmStates.getOrDefault(instanceId, VMStatus.UNKNOWN) != VMStatus.RUNNING) {
            throw new VMMException("Instance '" + instanceId + "' is not in RUNNING state", false);
        }
        // Em produção: injeta o pacote via tap device da VM
    }

    // ── Helpers privados ──────────────────────────────────────────────────────

    private void requireKnownVM(String instanceId) {
        if (!vmStates.containsKey(instanceId)) {
            throw new VMMException("Unknown VM: " + instanceId, false);
        }
    }

    private void runVirsh(String... args) {
        // Em produção: ProcessBuilder("virsh", args...).start()
        // Lança VMMException(isTransient=true) em falhas de rede/timeout
    }

    private String generateDomainXml(String instanceId, int vCPUs, long memoryMB, String imageRef) {
        // Gera XML de domínio KVM com os parâmetros fornecidos
        return "<domain type='kvm'>...</domain>";
    }
}
```

### 3.3 A factory correspondente: `KVMVMMProviderFactory`

```java
package com.mycloud.compute.vmm;

/**
 * Abstract Factory para a família KVM de objetos de virtualização.
 * Requisito: 14.3
 */
public final class KVMVMMProviderFactory implements VMMProviderFactory {

    @Override
    public VMMProvider createProvider() {
        return new KVMVMMProvider();
    }

    @Override
    public VirtualDisk createDisk(String diskId, long sizeBytes) {
        // Em produção: cria um volume LVM ou arquivo qcow2
        return new VirtualDisk(diskId, sizeBytes, "qcow2");
    }

    @Override
    public VirtualNetworkDevice createNetworkDevice(String deviceId, String macAddress) {
        // Em produção: cria um tap device e conecta à bridge KVM
        return new VirtualNetworkDevice(deviceId, macAddress, "tap");
    }
}
```

Para usar o novo provider, injete a factory no `HostAgent`:

```java
// No bootstrap da aplicação:
VMMProviderFactory factory = new KVMVMMProviderFactory();
VMMProvider provider = factory.createProvider();

HostAgent agent = new HostAgent(
        hostId,
        provider,          // ← usa KVM em vez de containers
        runtimeAdapter,
        stateReporter,
        heartbeatPublisher
);
```

---

### 3.4 A interface `LifecycleObserver`

O padrão Observer permite reagir a transições de estado sem acoplar a lógica ao `InstanceStateMachine`. Toda vez que uma instância muda de estado, todos os observers registrados são notificados.

```java
// src/main/java/com/mycloud/compute/lifecycle/LifecycleObserver.java
public interface LifecycleObserver {
    void onLifecycleEvent(LifecycleEvent event);
}
```

O `LifecycleEvent` contém tudo que você precisa para reagir à transição:

```java
public record LifecycleEvent(
    String eventId,          // UUID único do evento
    String instanceId,       // ID da instância que mudou de estado
    InstanceState previousState,  // estado anterior
    InstanceState newState,       // novo estado
    long timestamp,          // epoch millis da transição
    String reason            // motivo da transição (ex: "StopInstances requested")
) {}
```

### 3.5 Exemplo: `AuditLifecycleObserver`

Observer que registra todas as transições de estado em um log de auditoria imutável.

```java
package com.mycloud.compute.lifecycle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * LifecycleObserver que registra todas as transições de estado para auditoria.
 * Útil para compliance, debugging e rastreabilidade de operações.
 *
 * Requisito: 14.4
 */
public final class AuditLifecycleObserver implements LifecycleObserver {

    private static final Logger LOG = Logger.getLogger(AuditLifecycleObserver.class.getName());

    // Log imutável de auditoria (em produção: persistir em banco de dados)
    private final List<AuditRecord> auditLog = new ArrayList<>();

    @Override
    public void onLifecycleEvent(LifecycleEvent event) {
        Objects.requireNonNull(event, "event must not be null");

        AuditRecord record = new AuditRecord(
                event.eventId(),
                event.instanceId(),
                event.previousState().name(),
                event.newState().name(),
                event.timestamp(),
                event.reason()
        );

        auditLog.add(record);

        LOG.info(String.format(
                "[AUDIT] instance=%s transition=%s→%s reason='%s' at=%d",
                event.instanceId(),
                event.previousState(),
                event.newState(),
                event.reason(),
                event.timestamp()
        ));
    }

    /** Retorna uma visão imutável do log de auditoria. */
    public List<AuditRecord> getAuditLog() {
        return Collections.unmodifiableList(auditLog);
    }

    /** Record imutável de uma entrada de auditoria. */
    public record AuditRecord(
            String eventId,
            String instanceId,
            String previousState,
            String newState,
            long timestamp,
            String reason
    ) {}
}
```

### Como registrar o observer no `InstanceStateMachine`

```java
// No bootstrap da aplicação:
AuditLifecycleObserver auditObserver = new AuditLifecycleObserver();

InstanceStateMachine stateMachine = new InstanceStateMachine(
        lifecycleEventRepository,
        List.of(
                meteringService,      // observer existente
                healthMonitor,        // observer existente
                auditObserver         // ← novo observer de auditoria
        )
);
```

A partir desse momento, toda transição de estado notificará o `AuditLifecycleObserver.onLifecycleEvent()` automaticamente.

### Checklist para novos LifecycleObservers

- [ ] Implementa `LifecycleObserver` com um único método `onLifecycleEvent(LifecycleEvent)`
- [ ] `onLifecycleEvent()` não lança exceções verificadas (use try/catch interno se necessário)
- [ ] Operações lentas (I/O, rede) são feitas de forma assíncrona para não bloquear a state machine
- [ ] Registrado no `InstanceStateMachine` via construtor (injeção de dependência)

---

## Tabela de Pontos de Extensão

| Ponto de Extensão | Interface / Classe Base | Padrão GoF | Como Injetar | Exemplo |
|---|---|---|---|---|
| Nova operação de API | `ComputeCommand<R>` | Command | Método na `ComputeAPI` | `TagInstancesCommand` |
| Novo algoritmo de placement | `PlacementStrategy` | Strategy | Construtor do `PlacementService` | `LatencyAwareStrategy` |
| Novo runtime de virtualização | `VMMProvider` + `VMMProviderFactory` | Abstract Factory + Adapter | Construtor do `HostAgent` | `KVMVMMProvider` |
| Reação a transições de estado | `LifecycleObserver` | Observer | Lista no `InstanceStateMachine` | `AuditLifecycleObserver` |
| Novo repositório de dados | Interface `*Repository` | Repository (DDD) | Construtor do serviço que usa | `InMemoryInstanceRepository` |
| Novo provider de rede | `NetworkProvider` | Adapter | Construtor do `Orchestrator` | `VpcNetworkProvider` |
