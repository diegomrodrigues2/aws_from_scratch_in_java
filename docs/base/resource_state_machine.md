# Subsistema Resource State Machine

## 1. Visão Geral

O subsistema de Resource State Machine do *My Own AWS — Cloud Foundation Framework* é responsável por controlar o ciclo de vida de recursos de nuvem, garantindo que apenas transições válidas sejam executadas, registrando o histórico de transições e notificando observadores sobre mudanças de estado. Ele reside no pacote `com.mycloud.core.resource`.

As responsabilidades principais são:

- **Estado inicial PROVISIONING** (REQ 9.5) — todo `CloudResource` nasce no estado `PROVISIONING`.
- **Transições válidas** (REQ 9.1, 9.2) — apenas transições permitidas pelo handler do estado atual são aceitas.
- **Rejeição de transições inválidas** (REQ 9.4) — tentativas de transição não permitidas lançam `InvalidTransitionException` sem alterar o estado do recurso.
- **Emissão de eventos** (REQ 9.3) — cada transição bem-sucedida produz um `StateTransitionEvent` imutável com URN, estados anterior e novo, e timestamp.
- **Histórico ordenado** (REQ 9.6) — todos os eventos são persistidos via `ResourceStateRepository` e recuperáveis por URN em ordem cronológica.
- **Notificação via Observer** (REQ 9.8, 14.5) — observadores registrados recebem cada evento de transição bem-sucedida.
- **State Pattern por handler** (REQ 14.4) — cada estado delega a lógica de transições permitidas e hooks de ciclo de vida ao seu próprio `ResourceStateHandler`.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class ResourceStateMachine {
        -Map handlers
        -CopyOnWriteArrayList observers
        -ResourceStateRepository repository
        +transition(resource, targetState)
        +getHistory(resourceUrn) List
        +addObserver(observer)
    }

    class CloudResource {
        -URN urn
        -Organization organization
        -Account account
        -volatile ResourceState state
        +getUrn() URN
        +getOrganization() Organization
        +getAccount() Account
        +getState() ResourceState
        ~setState(newState)
    }

    class ResourceState {
        <<enum>>
        PROVISIONING
        ACTIVE
        DELETING
        FAILED
    }

    class ResourceStateHandler {
        <<interface>>
        +allowedTransitions() Set
        +onEnter(resource)
        +onExit(resource)
    }

    class ProvisioningStateHandler {
        +allowedTransitions() Set
        +onEnter(resource)
        +onExit(resource)
    }

    class ActiveStateHandler {
        +allowedTransitions() Set
        +onEnter(resource)
        +onExit(resource)
    }

    class DeletingStateHandler {
        +allowedTransitions() Set
        +onEnter(resource)
        +onExit(resource)
    }

    class FailedStateHandler {
        +allowedTransitions() Set
        +onEnter(resource)
        +onExit(resource)
    }

    class StateTransitionEvent {
        +URN resourceUrn
        +ResourceState previousState
        +ResourceState newState
        +long timestamp
    }

    class StateTransitionObserver {
        <<interface>>
        +onTransition(event)
    }

    class InvalidTransitionException {
        -ResourceState currentState
        -ResourceState attemptedState
        +getCurrentState() ResourceState
        +getAttemptedState() ResourceState
    }

    class ResourceStateRepository {
        <<interface>>
        +save(event)
        +findByUrn(resourceUrn) List
    }

    class InMemoryResourceStateRepository {
        -ConcurrentHashMap store
        +save(event)
        +findByUrn(resourceUrn) List
    }

    ResourceStateMachine --> ResourceStateHandler : delega por estado
    ResourceStateMachine --> ResourceStateRepository : persiste eventos
    ResourceStateMachine --> StateTransitionObserver : notifica
    ResourceStateMachine ..> StateTransitionEvent : emite
    ResourceStateMachine ..> InvalidTransitionException : lança
    CloudResource --> ResourceState : estado atual
    ProvisioningStateHandler ..|> ResourceStateHandler : implementa
    ActiveStateHandler ..|> ResourceStateHandler : implementa
    DeletingStateHandler ..|> ResourceStateHandler : implementa
    FailedStateHandler ..|> ResourceStateHandler : implementa
    InMemoryResourceStateRepository ..|> ResourceStateRepository : implementa
    StateTransitionEvent --> ResourceState : previousState / newState
```

- `CloudResource` é uma classe abstrata. O método `setState` é package-private, garantindo que apenas `ResourceStateMachine` pode alterar o estado de um recurso.
- `StateTransitionEvent` é um record imutável com URN do recurso, estados anterior e novo, e timestamp epoch-millis.
- `ResourceStateRepository` abstrai o armazenamento do histórico, permitindo substituição por implementações persistentes em produção.

---

## 3. Estados e Transições

### 3.1 Diagrama de Estados

```mermaid
stateDiagram-v2
    [*] --> PROVISIONING : new CloudResource()

    PROVISIONING --> ACTIVE : transition(ACTIVE)\nprovisioning concluído
    PROVISIONING --> FAILED : transition(FAILED)\nerro durante provisionamento

    ACTIVE --> DELETING : transition(DELETING)\nremoção solicitada
    ACTIVE --> FAILED : transition(FAILED)\nerro em operação

    DELETING --> FAILED : transition(FAILED)\nerro durante remoção

    FAILED --> [*] : estado terminal\nsem saída
```

### 3.2 Tabela de Transições

| Estado atual | Transições permitidas | Transições proibidas |
|---|---|---|
| `PROVISIONING` | `ACTIVE`, `FAILED` | `DELETING` |
| `ACTIVE` | `DELETING`, `FAILED` | `PROVISIONING` |
| `DELETING` | `FAILED` | `PROVISIONING`, `ACTIVE` |
| `FAILED` | nenhuma (terminal) | todas |

### 3.3 Semântica de Cada Estado

| Estado | Significado | Handler |
|---|---|---|
| `PROVISIONING` | Recurso em processo de criação e configuração | `ProvisioningStateHandler` |
| `ACTIVE` | Recurso totalmente operacional e disponível | `ActiveStateHandler` |
| `DELETING` | Recurso em processo de remoção | `DeletingStateHandler` |
| `FAILED` | Recurso em estado de falha irrecuperável (terminal) | `FailedStateHandler` |

---

## 4. Algoritmo de Transição

### 4.1 Fluxo de `transition`

```mermaid
flowchart TD
    Start([transition: resource, targetState]) --> NullCheck{resource ou\ntargetState == null?}
    NullCheck -- Sim --> NPE[Lança NullPointerException]
    NullCheck -- Não --> GetCurrent[currentState = resource.getState()]
    GetCurrent --> GetHandler[handler = handlers.get(currentState)]
    GetHandler --> Allowed{targetState em\nhandler.allowedTransitions?}
    Allowed -- Não --> Throw[Lança InvalidTransitionException\nestado do recurso não muda]
    Allowed -- Sim --> OnExit[handler.onExit(resource)]
    OnExit --> SetState[resource.setState(targetState)]
    SetState --> OnEnter[handlers.get(targetState).onEnter(resource)]
    OnEnter --> CreateEvent[Criar StateTransitionEvent\n(urn, currentState, targetState, now)]
    CreateEvent --> Save[repository.save(event)]
    Save --> Notify[notifyObservers(event)]
    Notify --> Done([Fim])
```

**Garantias importantes:**
- Se a transição for inválida, `InvalidTransitionException` é lançada antes de qualquer mutação — o estado do recurso permanece inalterado.
- `onExit` do estado atual é chamado antes de `setState`; `onEnter` do novo estado é chamado depois.
- O evento é persistido e os observadores são notificados somente após a mutação de estado ser concluída com sucesso.

### 4.2 Sequência Completa

```mermaid
sequenceDiagram
    participant Caller
    participant SM as ResourceStateMachine
    participant Handler as CurrentStateHandler
    participant Resource as CloudResource
    participant Repo as ResourceStateRepository
    participant Obs as StateTransitionObservers

    Caller->>SM: transition(resource, ACTIVE)
    SM->>Handler: allowedTransitions()
    Handler-->>SM: {ACTIVE, FAILED}
    SM->>Handler: onExit(resource)
    SM->>Resource: setState(ACTIVE)
    SM->>SM: handlers.get(ACTIVE).onEnter(resource)
    SM->>Repo: save(StateTransitionEvent)
    SM->>Obs: onTransition(event)
    SM-->>Caller: (void)
```

---

## 5. State Pattern — Handlers

Cada `ResourceStateHandler` encapsula o comportamento específico de um estado, seguindo o State Pattern (GoF). O `ResourceStateMachine` não contém lógica condicional sobre estados — toda a lógica de transições permitidas e hooks de ciclo de vida está nos handlers.

### 5.1 Interface `ResourceStateHandler`

```java
public interface ResourceStateHandler {
    Set<ResourceState> allowedTransitions();
    void onEnter(CloudResource resource);
    void onExit(CloudResource resource);
}
```

### 5.2 Handlers Concretos

| Handler | Estado | `allowedTransitions()` | `onEnter` / `onExit` |
|---|---|---|---|
| `ProvisioningStateHandler` | `PROVISIONING` | `{ACTIVE, FAILED}` | No-op |
| `ActiveStateHandler` | `ACTIVE` | `{DELETING, FAILED}` | No-op |
| `DeletingStateHandler` | `DELETING` | `{FAILED}` | No-op |
| `FailedStateHandler` | `FAILED` | `{}` (terminal) | No-op |

Os hooks `onEnter` e `onExit` são extensíveis: implementações concretas de `CloudResource` podem sobrescrever os handlers para executar lógica específica ao entrar ou sair de um estado (ex.: liberar recursos, registrar métricas).

---

## 6. InvalidTransitionException (REQ 9.4)

`InvalidTransitionException` é lançada quando a transição solicitada não está no conjunto `allowedTransitions()` do handler do estado atual. Ela carrega os estados atual e tentado para facilitar diagnóstico.

```java
public class InvalidTransitionException extends Exception {
    private final ResourceState currentState;
    private final ResourceState attemptedState;

    public InvalidTransitionException(ResourceState currentState, ResourceState attemptedState) {
        super(String.format(
                "Invalid transition: cannot move from %s to %s",
                currentState, attemptedState));
        this.currentState = currentState;
        this.attemptedState = attemptedState;
    }

    public ResourceState getCurrentState()  { return currentState; }
    public ResourceState getAttemptedState() { return attemptedState; }
}
```

**Garantia de atomicidade:** o estado do recurso não é alterado quando a exceção é lançada. Nenhum evento é emitido e nenhum observador é notificado.

---

## 7. Histórico de Transições (REQ 9.6)

`ResourceStateMachine.getHistory(URN)` retorna a lista ordenada cronologicamente de todos os `StateTransitionEvent` registrados para um dado recurso.

```mermaid
sequenceDiagram
    participant Caller
    participant SM as ResourceStateMachine
    participant Repo as ResourceStateRepository

    Caller->>SM: getHistory(urn)
    SM->>Repo: findByUrn(urn)
    Repo-->>SM: List<StateTransitionEvent>
    SM-->>Caller: List<StateTransitionEvent>
```

**Comportamentos:**
- Retorna lista vazia se nenhuma transição ocorreu para o URN informado.
- O histórico é isolado por URN — transições de outros recursos não aparecem.
- A ordem dos eventos reflete a ordem cronológica de execução das transições.

---

## 8. Observer Pattern (REQ 9.8, 14.5)

`ResourceStateMachine` mantém uma lista de `StateTransitionObserver` em `CopyOnWriteArrayList`, garantindo thread-safety sem locks durante a iteração de notificação.

```mermaid
sequenceDiagram
    participant SM as ResourceStateMachine
    participant O1 as Observer 1
    participant O2 as Observer 2
    participant ON as Observer N

    SM->>O1: onTransition(event)
    SM->>O2: onTransition(event)
    SM->>ON: onTransition(event)
```

**Contrato do observer:**
- `addObserver(observer)` — registra um novo observador; rejeita `null` com `NullPointerException`.
- Observadores recebem apenas eventos de transições bem-sucedidas — transições inválidas não geram notificação.
- Observadores adicionados após uma transição não recebem eventos passados.
- Todos os observadores registrados recebem o mesmo objeto `StateTransitionEvent` imutável.

---

## 9. ResourceStateRepository

`ResourceStateRepository` abstrai o armazenamento do histórico de transições, permitindo que o `ResourceStateMachine` opere sem conhecer detalhes de persistência.

```mermaid
classDiagram
    class ResourceStateRepository {
        <<interface>>
        +save(event)
        +findByUrn(resourceUrn) List
    }

    class InMemoryResourceStateRepository {
        -ConcurrentHashMap~URN, List~ store
        +save(event)
        +findByUrn(resourceUrn) List
    }

    InMemoryResourceStateRepository ..|> ResourceStateRepository : implementa
```

`InMemoryResourceStateRepository` usa `ConcurrentHashMap<URN, List<StateTransitionEvent>>`. A operação `save` é thread-safe via `computeIfAbsent`. `findByUrn` retorna uma cópia imutável da lista para evitar modificações externas. Adequada para nó único e testes; para produção, deve ser substituída por implementação com persistência durável.

---

## 10. Thread-Safety

| Componente | Mecanismo | Garantia |
|---|---|---|
| `CloudResource.state` | `volatile` | Leituras sempre veem o valor mais recente |
| `ResourceStateMachine.observers` | `CopyOnWriteArrayList` | Iteração thread-safe sem locks |
| `InMemoryResourceStateRepository.store` | `ConcurrentHashMap` | Operações de leitura e escrita atômicas |

A sequência `onExit → setState → onEnter → save → notify` não é atomicamente sincronizada entre threads concorrentes que operam sobre o mesmo recurso. Para uso em ambientes multi-thread com o mesmo recurso, a sincronização externa é responsabilidade do chamador.

---

## 11. Testes

| Classe de teste | O que valida |
|---|---|
| `ResourceStateMachineTest` (estado inicial) | Novo recurso inicia em `PROVISIONING` (REQ 9.5). |
| `ResourceStateMachineTest` (transições válidas) | `PROVISIONING→ACTIVE`, `PROVISIONING→FAILED`, `ACTIVE→DELETING`, `ACTIVE→FAILED`, `DELETING→FAILED` são aceitas (REQ 9.1, 9.2). |
| `ResourceStateMachineTest` (transições inválidas) | `FAILED→ACTIVE`, `FAILED→DELETING`, `FAILED→PROVISIONING`, `DELETING→ACTIVE`, `PROVISIONING→DELETING` lançam `InvalidTransitionException` (REQ 9.4); exceção carrega estados atual e tentado; estado do recurso não muda após tentativa inválida. |
| `ResourceStateMachineTest` (eventos) | Evento emitido com URN correto, estado anterior correto, estado novo correto e timestamp não-zero (REQ 9.3); transição inválida não emite evento. |
| `ResourceStateMachineTest` (histórico) | Lista vazia antes de qualquer transição; entrada única após uma transição; três entradas em ordem cronológica após três transições; histórico isolado por URN (REQ 9.6). |
| `ResourceStateMachineTest` (observers) | Múltiplos observers são todos notificados; observer recebe evento para cada transição bem-sucedida; observer adicionado após transição não recebe eventos passados (REQ 9.8). |
