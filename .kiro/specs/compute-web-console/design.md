# Design — Compute Web Console

## Visão Geral

O **Compute Web Console** expõe as operações da `ComputeAPI` via endpoints REST no backend Java e páginas React/Cloudscape no frontend. A solução segue os padrões já estabelecidos no projeto: `HandlerTemplate` no backend e `apiGet`/`apiPost` no frontend.

A integração ocorre em duas camadas:

1. **Backend** — `ComputeHandler` registrado no `RouteDispatcher` em `/api/compute`, fazendo roteamento interno por segmentos de path e método HTTP, delegando para `ComputeAPI`.
2. **Frontend** — Três páginas React (`ComputeInstancesPage`, `ComputeLaunchPage`, `ComputeDetailPage`) integradas ao `AppLayout` existente.


## Arquitetura

### Diagrama de Componentes

```mermaid
graph TB
    subgraph Frontend ["Frontend (React/Cloudscape)"]
        APP[App.tsx<br/>BrowserRouter + Routes]
        NAV[AppLayout.tsx<br/>SideNavigation]
        CIP[ComputeInstancesPage]
        CLP[ComputeLaunchPage]
        CDP[ComputeDetailPage]
        ISI[InstanceStateIndicator]
        CLI[client.ts<br/>apiGet / apiPost]
        APP --> NAV
        APP --> CIP
        APP --> CLP
        APP --> CDP
        CIP --> ISI
        CDP --> ISI
        CIP --> CLI
        CLP --> CLI
        CDP --> CLI
    end

    subgraph Backend ["Backend (Java / JDK HttpServer)"]
        SRV[DataPlaneHttpServer<br/>port 8080]
        RD[RouteDispatcher]
        CH[ComputeHandler<br/>/api/compute/*]
        CAPI[ComputeAPI]
        SRV --> RD
        RD --> CH
        CH --> CAPI
    end

    CLI -->|HTTP REST| SRV
```

### Diagrama de Sequência — DescribeInstances

```mermaid
sequenceDiagram
    participant UI as ComputeInstancesPage
    participant CLI as client.ts
    participant CH as ComputeHandler
    participant CAPI as ComputeAPI

    UI->>CLI: apiGet("/api/compute/instances?state=RUNNING")
    CLI->>CH: GET /api/compute/instances?state=RUNNING
    CH->>CH: extractParameters() → {state: "RUNNING"}
    CH->>CH: validate() — sem validação obrigatória
    CH->>CAPI: describeInstances([], {}, {RUNNING}, null, ADMIN_PRINCIPAL)
    CAPI-->>CH: List<InstanceSummary>
    CH->>CH: serializeToMap(summaries)
    CH-->>CLI: 200 {"RequestId":"...","Instances":[...]}
    CLI-->>UI: DescribeInstancesResponse
    UI->>UI: renderiza tabela
```

### Diagrama de Sequência — RunInstances

```mermaid
sequenceDiagram
    participant UI as ComputeLaunchPage
    participant CLI as client.ts
    participant CH as ComputeHandler
    participant CAPI as ComputeAPI

    UI->>CLI: apiPost("/api/compute/instances/run", body)
    CLI->>CH: POST /api/compute/instances/run
    CH->>CH: readRequestBody() → JSON string
    CH->>CH: JsonParser.parse() → Map
    CH->>CH: validate() — campos obrigatórios
    CH->>CH: buildLaunchRequest(map)
    CH->>CAPI: runInstances(launchRequest, ADMIN_PRINCIPAL)
    CAPI-->>CH: List<String> instanceIds
    CH-->>CLI: 200 {"RequestId":"...","InstanceIds":["i-abc","i-def"]}
    CLI-->>UI: RunInstancesResponse
    UI->>UI: Flashbar com IDs + navega para /compute
```


## Componentes e Interfaces

### Backend

#### ComputeHandler

Único handler que cobre todos os sub-paths de `/api/compute`. O roteamento interno é feito inspecionando `path[2]` (ex: `instances`) e `path[3]` (ex: `run`, `stop`, `status`) combinados com o método HTTP.

```java
package com.mycloud.web.handlers;

/**
 * Handler HTTP para todas as operações de compute em /api/compute/*.
 * Faz roteamento interno por segmentos de path e método HTTP.
 *
 * Rotas suportadas:
 *   GET  /api/compute/instances          → describeInstances
 *   GET  /api/compute/instances/status   → describeInstanceStatus
 *   POST /api/compute/instances/run      → runInstances
 *   POST /api/compute/instances/stop     → stopInstances
 *   POST /api/compute/instances/start    → startInstances
 *   POST /api/compute/instances/reboot   → rebootInstances
 *   POST /api/compute/instances/terminate → terminateInstances
 */
public final class ComputeHandler extends HandlerTemplate {

    private static final Principal ADMIN_PRINCIPAL = new ServicePrincipal(
        "web-console", "system", "system", "web-console", "", Set.of("admin")
    );

    private final ComputeAPI computeAPI;
    private final JsonParser jsonParser;

    public ComputeHandler(ComputeAPI computeAPI) { ... }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET", "POST");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        // Validação de rota — path[2] deve ser "instances"
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) throws Exception {
        String method = exchange.getRequestMethod().toUpperCase();
        String sub = params.getOrDefault("path[3]", ""); // run, stop, start, reboot, terminate, status

        return switch (method + ":" + sub) {
            case "GET:"        -> handleDescribeInstances(params);
            case "GET:status"  -> handleDescribeInstanceStatus(params);
            case "POST:run"    -> handleRunInstances(exchange);
            case "POST:stop"   -> handleStopInstances(exchange);
            case "POST:start"  -> handleStartInstances(exchange);
            case "POST:reboot" -> handleRebootInstances(exchange);
            case "POST:terminate" -> handleTerminateInstances(exchange);
            default -> throw new ValidationException("InvalidAction", "Ação não reconhecida: " + sub);
        };
    }
}
```

**Decisão de design**: Um único handler com roteamento interno (em vez de múltiplos handlers) foi escolhido porque:
- Todos os sub-paths compartilham o mesmo `ComputeAPI` e `ADMIN_PRINCIPAL`
- O `RouteDispatcher` usa longest-prefix matching — registrar `/api/compute` captura todos os sub-paths
- Reduz boilerplate de registro no `DataPlaneHttpServer`

#### Integração com DataPlaneHttpServer

O `DataPlaneHttpServer` precisa instanciar a `ComputeAPI`. Como o projeto não possui ainda um `ComputeServiceContext` exposto pelo `DataPlaneFactory`, a instanciação será feita diretamente no construtor do servidor, usando `ComputeServiceFactory.create(config)`.

```java
// Em DataPlaneHttpServer(int port):
ComputeServiceConfig computeConfig = new ComputeServiceConfig(
    ctx.lockManager(),
    ctx.serviceRegistry(),
    ctx.loadBalancer(),
    ctx.pep(),           // opcional
    ctx.metricsCollector() // opcional
);
ComputeServiceContext computeCtx = ComputeServiceFactory.create(computeConfig);
ComputeAPI computeAPI = computeCtx.computeAPI();

dispatcher.register("/api/compute", new ComputeHandler(computeAPI));
```

**Decisão de design**: Não modificar `DataPlaneFactory` nem `DataPlaneContext` para expor compute — isso mantém o escopo da mudança mínimo e evita quebrar os 8 handlers existentes. O `ComputeServiceFactory` é chamado diretamente no servidor.

#### Principal Padrão (Admin)

Como a camada web não possui autenticação, todas as operações usam um `ServicePrincipal` fixo com role `admin`:

```java
private static final Principal ADMIN_PRINCIPAL = new ServicePrincipal(
    "web-console",   // id
    "system",        // accountId
    "system",        // orgId
    "web-console",   // clientId
    "",              // clientSecretHash (não usado)
    Set.of("admin")  // roles
);
```

**Decisão de design**: `ServicePrincipal` é a implementação mais adequada para um serviço interno sem usuário humano. O role `admin` garante que o PEP (se configurado) não bloqueie operações legítimas do console.


#### Serialização JSON

O `JsonSerializer` usa reflexão sobre getters e converte para PascalCase automaticamente. Os records Java (`InstanceSummary`, `InstanceStatus`) expõem seus campos via métodos acessores gerados pelo compilador (ex: `instanceId()` → `InstanceId`).

Para **deserialização** (body de RunInstances), o `JsonParser` produz `Map<String, Object>`. O `ComputeHandler` extrai os campos manualmente:

```java
private LaunchRequest buildLaunchRequest(Map<String, Object> body) {
    requireField(body, "InstanceTypeId");
    requireField(body, "ImageId");
    requireField(body, "SubnetId");
    requireField(body, "MinCount");
    requireField(body, "MaxCount");

    int minCount = ((Number) body.get("MinCount")).intValue();
    int maxCount = ((Number) body.get("MaxCount")).intValue();
    if (minCount < 1) throw new ValidationException("ValidationException", "MinCount deve ser >= 1");
    if (maxCount < minCount) throw new ValidationException("ValidationException", "MaxCount deve ser >= MinCount");

    return new LaunchRequest(
        UUID.randomUUID().toString(),   // requestId
        "system",                        // accountId
        "us-east-1",                     // region
        UUID.randomUUID().toString(),   // clientToken
        (String) body.get("InstanceTypeId"),
        (String) body.get("ImageId"),
        (String) body.get("SubnetId"),
        parseStringList(body, "SecurityGroupIds"),
        parseBlockDeviceMappings(body),
        (String) body.getOrDefault("UserData", null),
        minCount,
        maxCount,
        (String) body.getOrDefault("PlacementGroupId", null),
        (String) body.getOrDefault("AvailabilityZone", null),
        parseTagMap(body),
        System.currentTimeMillis(),
        computePayloadHash(body)
    );
}
```

#### Tratamento de Erros

O `HandlerTemplate` já captura exceções genéricas e retorna 500. O `ComputeHandler` mapeia exceções específicas da `ComputeAPI`:

```java
// No bloco execute(), envolvendo a chamada à ComputeAPI:
try {
    return computeAPI.stopInstances(instanceIds, ADMIN_PRINCIPAL);
} catch (IllegalStateException e) {
    throw new WebException("InvalidStateTransition", e.getMessage());
} catch (IllegalArgumentException e) {
    throw new ValidationException("ValidationException", e.getMessage());
}
```

### Frontend

#### InstanceStateIndicator

Componente compartilhado que mapeia `InstanceState` para a cor do `StatusIndicator` do Cloudscape:

```typescript
// webapp/src/components/compute/InstanceStateIndicator.tsx
type InstanceState = 'PENDING' | 'RUNNING' | 'STOPPING' | 'STOPPED' | 'SHUTTING_DOWN' | 'TERMINATED';

const STATE_TYPE: Record<InstanceState, StatusIndicatorProps.Type> = {
  RUNNING:       'success',   // verde
  PENDING:       'in-progress', // amarelo
  STOPPING:      'in-progress', // amarelo
  STOPPED:       'stopped',   // cinza
  SHUTTING_DOWN: 'error',     // vermelho
  TERMINATED:    'error',     // vermelho
};
```

**Decisão de design**: Componente separado (não inline) para garantir consistência visual entre `ComputeInstancesPage` e `ComputeDetailPage`.

#### Lógica de Habilitação de Ações

Função pura que determina quais ações estão habilitadas dado um conjunto de estados selecionados:

```typescript
function getEnabledActions(selectedStates: InstanceState[]): {
  stop: boolean; start: boolean; reboot: boolean; terminate: boolean;
} {
  if (selectedStates.length === 0)
    return { stop: false, start: false, reboot: false, terminate: false };

  const allTerminated = selectedStates.every(s => s === 'TERMINATED');
  if (allTerminated)
    return { stop: false, start: false, reboot: false, terminate: false };

  const allRunning = selectedStates.every(s => s === 'RUNNING');
  const allStopped = selectedStates.every(s => s === 'STOPPED');
  const allTransient = selectedStates.every(
    s => s === 'PENDING' || s === 'STOPPING' || s === 'SHUTTING_DOWN'
  );

  return {
    stop:      allRunning,
    start:     allStopped,
    reboot:    allRunning,
    terminate: !allTerminated,
  };
}
```

**Decisão de design**: Função pura facilita testes unitários e é reutilizada em `ComputeInstancesPage` e `ComputeDetailPage`.

#### Modais de Confirmação

Implementados como estado local (`useState`) dentro de cada página, sem componente separado:

```typescript
// Estado do modal de terminate
const [terminateModal, setTerminateModal] = useState<{
  visible: boolean;
  confirmText: string;
}>({ visible: false, confirmText: '' });
```

**Decisão de design**: Modais inline (não componente separado) porque cada página tem contexto diferente (lista vs. detalhe) e o estado do modal é simples o suficiente para não justificar extração.


## Modelos de Dados

### Backend — Records Java existentes

```java
// InstanceSummary (existente em com.mycloud.compute.instance)
record InstanceSummary(
    String instanceId, String accountId, String region, String availabilityZone,
    InstanceState state, String instanceTypeId, int vCPUs, long memoryMB,
    String privateIpAddress, String publicIpAddress,
    Map<String, String> tags, long createdAt
)

// InstanceStatus (existente em com.mycloud.compute.api)
record InstanceStatus(
    String instanceId, InstanceState state, String health,
    long appliedVersion, String error, boolean errorIsTransient, long lastReportedAt
)

// LaunchRequest (existente em com.mycloud.compute.admission)
record LaunchRequest(
    String requestId, String accountId, String region, String clientToken,
    String instanceTypeId, String imageId, String subnetId,
    List<String> securityGroupIds, List<BlockDeviceMapping> blockDeviceMappings,
    String userData, int minCount, int maxCount,
    String placementGroupId, String availabilityZone,
    Map<String, String> tags, long createdAt, String payloadHash
)

// BlockDeviceMapping (existente em com.mycloud.compute.storage)
record BlockDeviceMapping(
    String deviceName, String volumeId, String snapshotId,
    int sizeGB, String volumeType, boolean deleteOnTermination
)
```

### Frontend — Interfaces TypeScript

```typescript
// webapp/src/api/compute.ts

export type InstanceState =
  | 'PENDING' | 'RUNNING' | 'STOPPING'
  | 'STOPPED' | 'SHUTTING_DOWN' | 'TERMINATED';

export interface InstanceSummary {
  InstanceId: string;
  AccountId: string;
  Region: string;
  AvailabilityZone: string;
  State: InstanceState;
  InstanceTypeId: string;
  VCPUs: number;
  MemoryMB: number;
  PrivateIpAddress: string;
  PublicIpAddress: string;
  Tags: Record<string, string>;
  CreatedAt: number; // epoch millis
}

export interface InstanceStatus {
  InstanceId: string;
  State: InstanceState;
  Health: string;
  AppliedVersion: number;
  Error: string | null;
  ErrorIsTransient: boolean;
  LastReportedAt: number; // epoch millis
}

export interface DescribeInstancesResponse {
  RequestId: string;
  Instances: InstanceSummary[];
}

export interface DescribeInstanceStatusResponse {
  RequestId: string;
  Statuses: InstanceStatus[];
}

export interface RunInstancesRequest {
  InstanceTypeId: string;
  ImageId: string;
  SubnetId: string;
  MinCount: number;
  MaxCount: number;
  SecurityGroupIds?: string[];
  UserData?: string;
  PlacementGroupId?: string;
  AvailabilityZone?: string;
  Tags?: Record<string, string>;
  BlockDeviceMappings?: BlockDeviceMappingRequest[];
}

export interface BlockDeviceMappingRequest {
  DeviceName: string;
  SizeGB: number;
  VolumeType: string;
  DeleteOnTermination: boolean;
}

export interface RunInstancesResponse {
  RequestId: string;
  InstanceIds: string[];
}

export interface InstanceActionResponse {
  RequestId: string;
  InstanceIds: string[];
}
```

### Formatos JSON dos Endpoints

**GET /api/compute/instances**
```json
{
  "RequestId": "a1b2c3d4-...",
  "ResponseMetadata": { "RequestId": "a1b2c3d4-...", "HTTPStatusCode": 200 },
  "Instances": [
    {
      "InstanceId": "i-abc123",
      "AccountId": "system",
      "Region": "us-east-1",
      "AvailabilityZone": "us-east-1a",
      "State": "RUNNING",
      "InstanceTypeId": "m5.large",
      "VCPUs": 2,
      "MemoryMB": 8192,
      "PrivateIpAddress": "10.0.1.5",
      "PublicIpAddress": "54.1.2.3",
      "Tags": { "Name": "web-server-1" },
      "CreatedAt": 1700000000000
    }
  ]
}
```

**POST /api/compute/instances/run** (request)
```json
{
  "InstanceTypeId": "m5.large",
  "ImageId": "ami-12345678",
  "SubnetId": "subnet-abc",
  "MinCount": 1,
  "MaxCount": 2,
  "Tags": { "Name": "my-instance" }
}
```

**POST /api/compute/instances/run** (response)
```json
{
  "RequestId": "a1b2c3d4-...",
  "ResponseMetadata": { "RequestId": "a1b2c3d4-...", "HTTPStatusCode": 200 },
  "InstanceIds": ["i-abc123", "i-def456"]
}
```

**POST /api/compute/instances/stop|start|reboot|terminate** (request)
```json
{ "InstanceIds": ["i-abc123", "i-def456"] }
```

**POST /api/compute/instances/stop|start|reboot|terminate** (response)
```json
{
  "RequestId": "a1b2c3d4-...",
  "ResponseMetadata": { "RequestId": "a1b2c3d4-...", "HTTPStatusCode": 200 },
  "InstanceIds": ["i-abc123", "i-def456"]
}
```

**GET /api/compute/instances/status**
```json
{
  "RequestId": "a1b2c3d4-...",
  "ResponseMetadata": { "RequestId": "a1b2c3d4-...", "HTTPStatusCode": 200 },
  "Statuses": [
    {
      "InstanceId": "i-abc123",
      "State": "RUNNING",
      "Health": "healthy",
      "AppliedVersion": 3,
      "Error": null,
      "ErrorIsTransient": false,
      "LastReportedAt": 1700000001000
    }
  ]
}
```

**Erro (qualquer endpoint)**
```json
{
  "RequestId": "a1b2c3d4-...",
  "Error": {
    "Code": "ValidationException",
    "Message": "Campo obrigatório ausente: InstanceTypeId"
  }
}
```


## Propriedades de Corretude

*Uma propriedade é uma característica ou comportamento que deve ser verdadeiro em todas as execuções válidas de um sistema — essencialmente, uma declaração formal sobre o que o sistema deve fazer. Propriedades servem como ponte entre especificações legíveis por humanos e garantias de corretude verificáveis por máquina.*

### Propriedade 1: Filtros de DescribeInstances preservam apenas instâncias correspondentes

*Para qualquer* conjunto de instâncias registradas e qualquer combinação de filtros (estado, instanceIds, tags), todas as instâncias retornadas pelo endpoint `GET /api/compute/instances` devem satisfazer todos os filtros aplicados, e nenhuma instância que satisfaça os filtros deve ser omitida.

**Valida: Requisitos 1.2, 1.3, 1.4**

### Propriedade 2: Operações de ciclo de vida retornam os IDs submetidos

*Para qualquer* lista não-vazia de instanceIds válidos, invocar stop/start/reboot/terminate via POST deve retornar exatamente os mesmos instanceIds no campo `InstanceIds` da resposta (quando a operação é válida para o estado atual).

**Valida: Requisitos 3.1, 4.1, 5.1, 6.1**

### Propriedade 3: Validação de campos obrigatórios ausentes retorna 400

*Para qualquer* requisição POST em que um ou mais campos obrigatórios estejam ausentes ou inválidos (InstanceIds vazio, MinCount < 1, MaxCount < MinCount), o handler deve retornar HTTP 400 com código `ValidationException` e a lista de instâncias não deve ser modificada.

**Valida: Requisitos 2.3, 2.4, 3.2, 4.2, 5.2, 6.2**

### Propriedade 4: Exceções da ComputeAPI são mapeadas para respostas de erro corretas

*Para qualquer* operação que cause a `ComputeAPI` a lançar `IllegalStateException`, o handler deve retornar HTTP 400 com código `InvalidStateTransition`; para `IllegalArgumentException`, deve retornar HTTP 400 com código `ValidationException`; para exceções inesperadas, deve retornar HTTP 500 com código `InternalServiceError`.

**Valida: Requisitos 13.1, 13.2, 13.3, 13.4**

### Propriedade 5: Round-trip de serialização de InstanceSummary

*Para qualquer* `InstanceSummary` válido, serializar via `JsonSerializer` e parsear o JSON resultante via `JsonParser` deve produzir um `Map` com os mesmos valores nos campos `InstanceId`, `AccountId`, `Region`, `AvailabilityZone`, `State`, `InstanceTypeId`, `VCPUs`, `MemoryMB`, `PrivateIpAddress`, `PublicIpAddress`, `Tags`, `CreatedAt`.

**Valida: Requisitos 8.1, 8.2, 8.3, 8.5**

### Propriedade 6: Round-trip de deserialização de LaunchRequest

*Para qualquer* `LaunchRequest` válido construído a partir de um body JSON, serializar os campos do request em JSON e parsear novamente deve produzir os mesmos valores para todos os campos obrigatórios e opcionais presentes.

**Valida: Requisito 8.4**

### Propriedade 7: Habilitação de ações é determinística pelo estado das instâncias selecionadas

*Para qualquer* conjunto de instâncias selecionadas, a função `getEnabledActions` deve retornar exatamente o conjunto de ações habilitadas conforme as regras: RUNNING → {stop, reboot, terminate}; STOPPED → {start, terminate}; PENDING/STOPPING/SHUTTING_DOWN → {terminate}; TERMINATED → {}; estados mistos (não-terminados) → {terminate}; nenhuma seleção → {}.

**Valida: Requisitos 15.1, 15.2, 15.3, 15.4, 15.5, 15.6**

### Propriedade 8: InstanceStateIndicator mapeia todos os estados para um tipo de StatusIndicator

*Para qualquer* valor de `InstanceState`, o componente `InstanceStateIndicator` deve retornar um `StatusIndicator` com um tipo não-nulo e consistente com o mapeamento definido (RUNNING → success, PENDING/STOPPING → in-progress, STOPPED → stopped, SHUTTING_DOWN/TERMINATED → error).

**Valida: Requisito 9.3**

### Propriedade 9: Botão de confirmação de terminate desabilitado até texto correto

*Para qualquer* string digitada no campo de confirmação do modal de terminate, o botão de confirmação deve estar habilitado se e somente se a string for exatamente `"terminate"` (case-sensitive).

**Valida: Requisito 14.3**


## Tratamento de Erros

### Backend

| Situação | Exceção | HTTP | Código |
|---|---|---|---|
| Campo obrigatório ausente | `ValidationException` | 400 | `ValidationException` |
| MinCount/MaxCount inválido | `ValidationException` | 400 | `ValidationException` |
| JSON malformado no body | `ValidationException` | 400 | `ValidationException` |
| Transição de estado inválida | `IllegalStateException` → `WebException` | 400 | `InvalidStateTransition` |
| Parâmetro inválido na ComputeAPI | `IllegalArgumentException` → `ValidationException` | 400 | `ValidationException` |
| Rota não reconhecida | `ValidationException` | 400 | `InvalidAction` |
| Exceção inesperada | capturada pelo `HandlerTemplate` | 500 | `InternalServiceError` |

O `ComputeHandler` envolve chamadas à `ComputeAPI` em blocos try/catch que convertem exceções de domínio para as exceções web correspondentes, que o `HandlerTemplate` já sabe tratar.

### Frontend

- `LoadingSpinner` exibido durante qualquer chamada assíncrona (`isLoading` state)
- `ErrorAlert` exibido quando `apiGet`/`apiPost` lança `ApiError`
- Formulário de launch não é limpo em caso de erro (permite correção e resubmissão)
- Ações de ciclo de vida na página de listagem recarregam a tabela após sucesso ou exibem `ErrorAlert` em caso de falha


## Estratégia de Testes

### Abordagem Dual

Os testes são divididos em duas categorias complementares:

- **Testes unitários**: verificam exemplos específicos, casos de borda e condições de erro
- **Testes de propriedade**: verificam propriedades universais sobre todos os inputs possíveis

### Testes de Propriedade (Backend — Java)

Biblioteca: **jqwik** (já disponível no projeto via JUnit 5).

Cada teste de propriedade deve rodar no mínimo **100 iterações** e ser anotado com o identificador da propriedade correspondente:

```java
// Tag format: Feature: compute-web-console, Property N: <texto>

@Property(tries = 100)
// Feature: compute-web-console, Property 5: Round-trip de serialização de InstanceSummary
void instanceSummarySerializationRoundTrip(@ForAll InstanceSummary summary) {
    JsonSerializer serializer = new JsonSerializer();
    JsonParser parser = new JsonParser();
    String json = serializer.serialize(summaryToMap(summary));
    Map<String, Object> parsed = parser.parse(json);
    assertThat(parsed.get("InstanceId")).isEqualTo(summary.instanceId());
    assertThat(parsed.get("State")).isEqualTo(summary.state().name());
    // ... demais campos
}

@Property(tries = 100)
// Feature: compute-web-console, Property 1: Filtros de DescribeInstances
void describeInstancesFilterByState(
    @ForAll List<InstanceSummary> allInstances,
    @ForAll InstanceState filterState
) {
    List<InstanceSummary> result = filterByState(allInstances, Set.of(filterState));
    assertThat(result).allMatch(s -> s.state() == filterState);
}

@Property(tries = 100)
// Feature: compute-web-console, Property 4: Mapeamento de exceções
void illegalStateExceptionMapsToInvalidStateTransition(@ForAll String message) {
    ComputeAPI mockApi = mock(ComputeAPI.class);
    when(mockApi.stopInstances(any(), any())).thenThrow(new IllegalStateException(message));
    // ... verifica que o handler retorna 400 com InvalidStateTransition
}
```

### Testes de Propriedade (Frontend — TypeScript)

Biblioteca: **fast-check** (adicionar como devDependency).

```typescript
// Feature: compute-web-console, Property 7: Habilitação de ações por estado
test('getEnabledActions é determinístico por estado', () => {
  fc.assert(fc.property(
    fc.array(fc.constantFrom(...ALL_STATES), { minLength: 1 }),
    (states) => {
      const actions = getEnabledActions(states);
      const allTerminated = states.every(s => s === 'TERMINATED');
      if (allTerminated) {
        expect(actions).toEqual({ stop: false, start: false, reboot: false, terminate: false });
      } else if (states.every(s => s === 'RUNNING')) {
        expect(actions.stop).toBe(true);
        expect(actions.reboot).toBe(true);
        expect(actions.terminate).toBe(true);
        expect(actions.start).toBe(false);
      }
      // ... demais casos
    }
  ), { numRuns: 100 });
});

// Feature: compute-web-console, Property 9: Confirmação de terminate
test('botão de terminate habilitado apenas com texto exato', () => {
  fc.assert(fc.property(
    fc.string(),
    (text) => {
      const enabled = text === 'terminate';
      expect(isTerminateConfirmEnabled(text)).toBe(enabled);
    }
  ), { numRuns: 100 });
});

// Feature: compute-web-console, Property 8: InstanceStateIndicator
test('todos os estados mapeiam para um tipo válido de StatusIndicator', () => {
  const validTypes = ['success', 'in-progress', 'stopped', 'error'];
  ALL_STATES.forEach(state => {
    expect(validTypes).toContain(STATE_TYPE[state]);
  });
});
```

### Testes Unitários

**Backend**:
- `ComputeHandlerTest`: exemplos concretos para cada rota (GET instances, POST run, POST stop, etc.)
- Casos de borda: body JSON vazio, InstanceIds lista vazia, MinCount=0, MaxCount < MinCount
- Integração: `ComputeHandler` com `ComputeAPI` mockado

**Frontend**:
- `ComputeInstancesPage.test.tsx`: renderização da tabela, exibição de LoadingSpinner/ErrorAlert
- `ComputeLaunchPage.test.tsx`: validação de formulário, submissão com sucesso e erro
- `ComputeDetailPage.test.tsx`: carregamento de dados, seções de resumo/rede/saúde/tags
- `InstanceStateIndicator.test.tsx`: renderização para cada estado

