# Documento de Design — DataPlane Web Interface

## Visão Geral

Este documento descreve o design técnico da **DataPlane Web Interface**, uma camada HTTP REST + frontend web para o Data Plane do framework "My Own AWS". A solução expõe todos os componentes do Data Plane (Service Discovery, IAM, Observabilidade, Rate Limiting, Locks, API Gateway, SLO) via endpoints REST com respostas no estilo AWS, consumidos por uma aplicação React/TypeScript com Cloudscape Design System.

A arquitetura segue três princípios fundamentais:
1. **Zero dependências externas no backend** — servidor HTTP via `com.sun.net.httpserver`, serialização JSON from scratch
2. **Padrões GoF consistentes** — Facade (DataPlane), Template Method (HandlerTemplate), Strategy (serialização), Chain of Responsibility (filtros existentes)
3. **Separação clara frontend/backend** — dois containers Docker independentes comunicando via REST/JSON

### Decisões de Design

| Decisão | Escolha | Justificativa |
|---------|---------|---------------|
| Servidor HTTP | `com.sun.net.httpserver.HttpServer` | Requisito: zero dependências externas |
| JSON | Serializer/Parser from scratch | Requisito: sem Jackson/Gson |
| Roteamento | RouteDispatcher com Map<String, HttpHandler> | Simples, sem regex complexo, O(1) lookup |
| Handler pattern | Template Method (abstract class) | Elimina duplicação do ciclo parse→validate→execute→serialize |
| Frontend | React + TypeScript + Cloudscape | Requisito: tema AWS |
| Containerização | Docker multi-stage + docker-compose | Requisito: stack local com um comando |

## Arquitetura

### Diagrama de Componentes

```mermaid
graph TB
    subgraph "Container: webapp (porta 3000)"
        NGINX[nginx]
        REACT[React App + Cloudscape]
        NGINX --> REACT
    end

    subgraph "Container: dataplane (porta 8080)"
        HTTP[HttpServer :8080]
        RD[RouteDispatcher]
        HTTP --> RD

        subgraph "Handlers (Template Method)"
            HH[HealthHandler]
            SDH[ServiceDiscoveryHandler]
            MH[MetricsHandler]
            SLOH[SLOHandler]
            IAMH[IAMHandler]
            RLH[RateLimitHandler]
            LH[LockHandler]
            GH[GatewayHandler]
        end

        RD --> HH
        RD --> SDH
        RD --> MH
        RD --> SLOH
        RD --> IAMH
        RD --> RLH
        RD --> LH
        RD --> GH

        subgraph "Infraestrutura"
            JS[JsonSerializer]
            JP[JsonParser]
            AR[ApiResponse]
            AE[ApiError]
        end

        subgraph "DataPlane (Singleton/Facade)"
            SR[ServiceRegistry]
            MC[MetricsCollector]
            SE[SLOEvaluator]
            PDP[PolicyDecisionPoint]
            RL[RateLimiter]
            LM[LockManager]
            AG[APIGateway/RouteTable]
            AS[AuthenticationService]
            ISA[InterServiceAuthenticator]
        end

        HH --> DataPlane
        SDH --> SR
        MH --> MC
        SLOH --> SE
        IAMH --> PDP
        RLH --> RL
        LH --> LM
        GH --> AG
    end

    REACT -- "HTTP/JSON (fetch)" --> HTTP
```

### Diagrama de Sequência — Fluxo de Requisição

```mermaid
sequenceDiagram
    participant Browser as React App
    participant HTTP as HttpServer
    participant RD as RouteDispatcher
    participant HT as HandlerTemplate
    participant H as ConcreteHandler
    participant DP as DataPlane
    participant JS as JsonSerializer

    Browser->>HTTP: GET /api/services
    HTTP->>RD: handle(HttpExchange)
    RD->>RD: lookup handler por path
    RD->>HT: handle(HttpExchange)
    HT->>HT: gerar RequestId (UUID)
    HT->>HT: extrair parâmetros
    HT->>H: validate(params)
    H-->>HT: ok
    HT->>H: execute(params)
    H->>DP: getServiceRegistry().findAll()
    DP-->>H: List<ServiceInstance>
    H-->>HT: resultado
    HT->>JS: serialize(ApiResponse)
    JS-->>HT: JSON string
    HT->>HTTP: write response (200, JSON)
    HTTP-->>Browser: HTTP 200 + JSON body
```


## Componentes e Interfaces

### 1. DataPlaneHttpServer (Ponto de Entrada)

Classe principal que inicializa o `HttpServer` do JDK, registra todos os handlers e gerencia o ciclo de vida.

```java
package com.mycloud.web;

public final class DataPlaneHttpServer {
    private final HttpServer server;
    private final DataPlane dataPlane;

    public DataPlaneHttpServer(int port);           // padrão 8080
    public void start();                             // inicia o servidor
    public void stop();                              // shutdown gracioso (5s timeout)
}
```

**Responsabilidades:**
- Inicializar `DataPlane` via `DataPlaneFactory.createAndInitialize()`
- Criar `HttpServer` na porta configurável
- Registrar `RouteDispatcher` como handler raiz no contexto `/api/`
- Configurar `ExecutorService` para processamento paralelo de requisições
- Registrar shutdown hook para encerramento gracioso

### 2. RouteDispatcher

Componente central de roteamento que mapeia paths + métodos HTTP para handlers concretos.

```java
package com.mycloud.web;

public final class RouteDispatcher implements HttpHandler {
    private final Map<String, HandlerTemplate> handlers;  // path → handler

    public void register(String path, HandlerTemplate handler);
    public void handle(HttpExchange exchange);  // implementa HttpHandler
}
```

**Lógica de roteamento:**
1. Extrair path da requisição (ex: `/api/services/my-svc`)
2. Fazer matching do path contra handlers registrados (prefixo mais longo vence)
3. Se path não encontrado → `ApiError(404, ResourceNotFoundException)`
4. Se método HTTP não suportado pelo handler → `ApiError(405, MethodNotAllowedException)`
5. Para requisições OPTIONS → responder com headers CORS
6. Delegar ao handler encontrado

**CORS Headers (todas as respostas):**
- `Access-Control-Allow-Origin: *`
- `Access-Control-Allow-Methods: GET, POST, OPTIONS`
- `Access-Control-Allow-Headers: Content-Type, X-Amzn-RequestId`

### 3. HandlerTemplate (Template Method — GoF)

Classe abstrata que define o ciclo de vida fixo de processamento de requisições HTTP.

```java
package com.mycloud.web;

public abstract class HandlerTemplate implements HttpHandler {

    // Template Method — sequência fixa
    public final void handle(HttpExchange exchange) {
        String requestId = UUID.randomUUID().toString();
        try {
            Map<String, String> params = extractParameters(exchange);
            validate(params);                          // hook — pode lançar ValidationException
            Object result = execute(params, exchange);  // hook — lógica de negócio
            String json = serializeResponse(requestId, result);
            sendResponse(exchange, 200, json, requestId);
        } catch (ValidationException e) {
            sendError(exchange, 400, "ValidationException", e.getMessage(), requestId);
        } catch (NotFoundException e) {
            sendError(exchange, 404, e.getCode(), e.getMessage(), requestId);
        } catch (Exception e) {
            sendError(exchange, 500, "InternalServiceError", e.getMessage(), requestId);
        }
    }

    // Métodos abstratos — implementados por cada handler concreto
    protected abstract Set<String> supportedMethods();
    protected abstract void validate(Map<String, String> params) throws ValidationException;
    protected abstract Object execute(Map<String, String> params, HttpExchange exchange);

    // Métodos concretos herdados
    protected Map<String, String> extractParameters(HttpExchange exchange);  // path params + query
    protected String readRequestBody(HttpExchange exchange);                  // para POST
}
```

**Ciclo de vida fixo:**
1. Gerar `RequestId` (UUID)
2. `extractParameters()` — extrair path params e query params
3. `validate()` — validar entrada (hook abstrato)
4. `execute()` — executar lógica de negócio (hook abstrato)
5. `serializeResponse()` — serializar resultado em ApiResponse JSON
6. `sendResponse()` — escrever resposta HTTP com headers

**Headers adicionados em todas as respostas:**
- `Content-Type: application/json`
- `X-Amzn-RequestId: {uuid}`

### 4. JsonSerializer (Serialização From Scratch)

Serializa objetos Java em strings JSON válidas sem bibliotecas externas.

```java
package com.mycloud.web.json;

public final class JsonSerializer {
    public String serialize(Object obj);                    // JSON compacto
    public String serializePretty(Object obj);              // JSON formatado (pretty-print)

    // Métodos internos para cada tipo
    private String serializeString(String s);               // com escape sequences
    private String serializeNumber(Number n);               // sem perda de precisão
    private String serializeBoolean(boolean b);
    private String serializeNull();
    private String serializeMap(Map<String, ?> map);        // → objeto JSON
    private String serializeCollection(Collection<?> col);  // → array JSON
    private String serializeObject(Object obj);             // via reflexão de getters/records
    private String serializeInstant(Instant instant);       // ISO-8601
}
```

**Regras de serialização:**
- `String` → JSON string com escape de `"`, `\`, `/`, `\n`, `\t`, `\r`, `\b`, `\f`
- `int`, `long`, `double` → JSON number sem perda de precisão
- `boolean` → `true`/`false`
- `null` → `null`
- `Map<String, ?>` → objeto JSON `{}`
- `List`, `Set`, `Collection` → array JSON `[]`
- Records/POJOs → objeto JSON via reflexão de getters, nomes em PascalCase (estilo AWS)
- `Instant`/`long` timestamps → string ISO-8601
- Enums → string com nome do valor

### 5. JsonParser (Parsing From Scratch)

Parseia strings JSON em estruturas `Map<String, Object>` / `List<Object>`.

```java
package com.mycloud.web.json;

public final class JsonParser {
    public Object parse(String json);                       // retorna Map, List, String, Number, Boolean ou null
    public Map<String, Object> parseObject(String json);    // conveniência — espera objeto raiz
    public List<Object> parseArray(String json);            // conveniência — espera array raiz
}
```

**Tipos de retorno do parser:**
- Objeto JSON `{}` → `Map<String, Object>`
- Array JSON `[]` → `List<Object>`
- String JSON → `String`
- Number JSON → `Long` (inteiros) ou `Double` (decimais)
- `true`/`false` → `Boolean`
- `null` → `null`

**Tratamento de erros:**
- JSON inválido → `JsonParseException` com mensagem indicando linha, coluna e caractere inesperado

### 6. ApiResponse e ApiError (Envelopes AWS-Style)

```java
package com.mycloud.web;

// Envelope de resposta de sucesso
public record ApiResponse(
    String requestId,
    int httpStatusCode,
    Object payload                // o recurso específico (Map, List, etc.)
) {}

// Formato JSON serializado:
// {
//   "RequestId": "uuid",
//   "ResponseMetadata": { "RequestId": "uuid", "HTTPStatusCode": 200 },
//   "Payload": { ... }
// }

// Envelope de erro
public record ApiError(
    String errorCode,             // ex: "ResourceNotFoundException"
    String errorMessage,          // ex: "Service 'xyz' not found"
    String requestId
) {}

// Formato JSON serializado:
// {
//   "Error": { "Code": "ResourceNotFoundException", "Message": "..." },
//   "RequestId": "uuid"
// }
```


### 7. Handlers Concretos

Cada handler estende `HandlerTemplate` e implementa apenas a lógica de negócio específica.

#### 7.1 HealthHandler

| Endpoint | Método | Descrição |
|----------|--------|-----------|
| `/api/health` | GET | Status de todos os componentes do DataPlane |

**Lógica:** Verifica se cada componente do DataPlane é não-null. Retorna HTTP 200 (`HEALTHY`) se todos inicializados, HTTP 503 (`DEGRADED`) se algum for null. Inclui `Timestamp` (ISO-8601) e `Version`.

#### 7.2 ServiceDiscoveryHandler

| Endpoint | Método | Descrição |
|----------|--------|-----------|
| `/api/services` | GET | Lista todas as instâncias agrupadas por serviceId |
| `/api/services/{serviceId}` | GET | Instâncias de um serviço específico |
| `/api/services/{serviceId}/instances/{instanceId}` | GET | Detalhes de uma instância |

**Lógica:** Delega ao `DataPlane.getServiceRegistry()`. Usa `findAll()` para listar, `getAllInstances(serviceId)` para filtrar por serviço, e filtra por instanceId para instância específica. Inclui `HealthStatus` em cada instância.

#### 7.3 MetricsHandler

| Endpoint | Método | Descrição |
|----------|--------|-----------|
| `/api/metrics` | GET | Lista serviços com métricas registradas |
| `/api/metrics/{serviceName}` | GET | Golden Signals de um serviço |

**Lógica:** Usa `DataPlane.getMetricsCollector()`. Para listar, obtém nomes de serviço via repositório. Para detalhes, obtém `GoldenSignals` e calcula percentis (p50, p95, p99) e taxas (traffic rate, error rate). Timestamps em ISO-8601, valores numéricos com até 3 casas decimais.

#### 7.4 SLOHandler

| Endpoint | Método | Descrição |
|----------|--------|-----------|
| `/api/slos` | GET | Lista SLOs com status de compliance |

**Lógica:** Usa `DataPlane.getSloEvaluator()`. Retorna configurações de SLO registradas com compliance atual calculada via `evaluateSLO()` e error budget via `getErrorBudgetRemaining()`.

**Nota de design:** O SLOEvaluator não mantém uma lista persistente de SLOConfigs. O handler manterá uma lista interna de SLOConfigs pré-configuradas (ou receberá via construtor) para poder iterar e avaliar cada uma.

#### 7.5 IAMHandler

| Endpoint | Método | Descrição |
|----------|--------|-----------|
| `/api/iam/policies/{policyId}` | GET | Detalhes de uma política |
| `/api/iam/principals/{principalId}/policies` | GET | Políticas de um principal |
| `/api/iam/evaluate` | POST | Avaliar decisão de autorização |

**Lógica:** Usa `DataPlane.getPdp()` e o `PolicyRepository` (acessível via injeção no handler). Para evaluate, parseia o body JSON com `JsonParser`, constrói `AuthorizationRequest` e retorna `AuthorizationDecision` (Allow/Deny + justificativa).

#### 7.6 RateLimitHandler

| Endpoint | Método | Descrição |
|----------|--------|-----------|
| `/api/ratelimit/tiers` | GET | Configuração de todos os tiers |
| `/api/ratelimit/check` | POST | Verificar estado do rate limiting |

**Lógica:** Usa `DataPlane.getRateLimiter()`. Para tiers, retorna a configuração de cada tier (free, standard, premium) com limites por nível. Para check, parseia body JSON, constrói `RateLimitContext` e retorna `RateLimitResult` (allowed, remaining, resetAt).

**Nota de design:** O `RateLimiter` não expõe diretamente o mapa de `TierConfig`. O handler receberá o mapa de tier configs via construtor (mesmo mapa usado na `DataPlaneFactory`).

#### 7.7 LockHandler

| Endpoint | Método | Descrição |
|----------|--------|-----------|
| `/api/locks/{lockKey}` | GET | Estado de um lock específico |

**Lógica:** Usa `DataPlane.getLockManager()` e o `LockRepository` (acessível via injeção). Busca `Lease` por key e retorna holder, fencingToken, expiresAt (ISO-8601), createdAt (ISO-8601), isExpired.

#### 7.8 GatewayHandler

| Endpoint | Método | Descrição |
|----------|--------|-----------|
| `/api/gateway/routes` | GET | Todas as rotas configuradas |
| `/api/gateway/routes/{path}` | GET | Configurações de método para um path |

**Lógica:** Usa `DataPlane.getApiGateway()` e o `RouteConfigRepository` (acessível via injeção). Retorna rotas com campos: path, method, targetService, version, headers.

### 8. Frontend React/TypeScript com Cloudscape

#### Estrutura do Projeto

```
webapp/
├── public/
│   └── index.html
├── src/
│   ├── App.tsx                    # Layout principal + roteamento
│   ├── index.tsx                  # Entry point
│   ├── api/
│   │   └── client.ts             # API client (fetch wrapper)
│   ├── pages/
│   │   ├── DashboardPage.tsx     # Cards de resumo
│   │   ├── ServicesPage.tsx      # Tabela de instâncias
│   │   ├── MetricsPage.tsx       # Golden Signals por serviço
│   │   ├── IAMPage.tsx           # Políticas + formulário evaluate
│   │   ├── RateLimitPage.tsx     # Tiers + formulário check
│   │   ├── LocksPage.tsx         # Locks ativos
│   │   └── GatewayPage.tsx       # Tabela de rotas
│   └── components/
│       ├── AppLayout.tsx          # Cloudscape AppLayout + SideNavigation
│       ├── ErrorAlert.tsx         # Flashbar para erros de API
│       └── LoadingSpinner.tsx     # Spinner durante chamadas
├── package.json
├── tsconfig.json
└── Dockerfile
```

#### API Client

```typescript
// src/api/client.ts
const BASE_URL = process.env.REACT_APP_API_URL || 'http://localhost:8080';

export async function apiGet<T>(path: string): Promise<T> {
    const response = await fetch(`${BASE_URL}${path}`);
    const data = await response.json();
    if (!response.ok) throw new ApiError(data.Error.Code, data.Error.Message);
    return data;
}

export async function apiPost<T>(path: string, body: object): Promise<T> {
    const response = await fetch(`${BASE_URL}${path}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
    });
    const data = await response.json();
    if (!response.ok) throw new ApiError(data.Error.Code, data.Error.Message);
    return data;
}
```

#### Páginas Principais

**DashboardPage:** Usa `Cards` do Cloudscape com `ColumnLayout`. Faz chamadas a `/api/health`, `/api/services`, `/api/gateway/routes`, `/api/slos` para montar os cards de resumo.

**ServicesPage:** Usa `Table` do Cloudscape com colunas ServiceId, InstanceId, Host, Port, Version, Status. Suporta `StatusIndicator` para HealthStatus (verde=HEALTHY, vermelho=UNHEALTHY, cinza=UNKNOWN).

**MetricsPage:** Usa `Container` + `KeyValuePairs` para exibir Golden Signals por serviço. Seletor de serviço via `Select` do Cloudscape.

**IAMPage:** Duas seções: (1) Visualização de políticas via `ExpandableSection` com statements; (2) Formulário de avaliação com `FormField` + `Input` para PrincipalId, Action, ResourceUrn e `Button` para submeter.

**RateLimitPage:** Exibe tiers em `Table` e formulário de check com campos AccountId, ServiceName, Endpoint, UserId.

**LocksPage:** Exibe detalhes do lock com `KeyValuePairs` e `StatusIndicator` para expiração.

**GatewayPage:** `Table` com colunas Path, Method, TargetService, Version, Headers.

### 9. Docker Setup

#### Dockerfile Backend (multi-stage)

```dockerfile
# Estágio 1: Build
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN mvn clean package -DskipTests

# Estágio 2: Runtime
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-cp", "app.jar", "com.mycloud.web.DataPlaneHttpServer"]
```

**Nota:** Como o projeto não gera um fat-jar por padrão, o Dockerfile copiará as classes compiladas e executará via classpath. Alternativa: configurar `maven-jar-plugin` com manifest.

#### Dockerfile Frontend (multi-stage)

```dockerfile
# Estágio 1: Build
FROM node:18-alpine AS build
WORKDIR /app
COPY webapp/package*.json ./
RUN npm ci
COPY webapp/ .
RUN npm run build

# Estágio 2: Produção
FROM nginx:alpine
COPY --from=build /app/build /usr/share/nginx/html
COPY webapp/nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 3000
```

#### docker-compose.yml

```yaml
version: '3.8'
services:
  dataplane:
    build:
      context: .
      dockerfile: Dockerfile.backend
    ports:
      - "8080:8080"
    networks:
      - mycloud-net

  webapp:
    build:
      context: .
      dockerfile: Dockerfile.frontend
    ports:
      - "3000:3000"
    depends_on:
      - dataplane
    environment:
      - REACT_APP_API_URL=http://dataplane:8080
    networks:
      - mycloud-net

networks:
  mycloud-net:
    driver: bridge
```

### 10. Padrões GoF Aplicados

| Padrão | Componente | Uso |
|--------|-----------|-----|
| **Singleton** | `DataPlane` | Instância única do Data Plane (já existente) |
| **Facade** | `DataPlane` | Ponto de acesso unificado a todos os componentes |
| **Template Method** | `HandlerTemplate` | Ciclo de vida fixo de processamento HTTP com hooks abstratos |
| **Strategy** | `JsonSerializer` | Estratégia de serialização por tipo (String, Number, Map, etc.) |
| **Chain of Responsibility** | `RouteDispatcher` | Roteamento de requisições para handlers por path matching |
| **Abstract Factory** | `DataPlaneFactory` | Criação e wiring de todos os componentes (já existente) |
| **Observer** | `SLOEvaluator` | Notificação de alertas quando error budget é exaurido (já existente) |


## Modelos de Dados

### Respostas da API (JSON AWS-Style)

#### Health Check Response

```json
{
  "RequestId": "550e8400-e29b-41d4-a716-446655440000",
  "ResponseMetadata": {
    "RequestId": "550e8400-e29b-41d4-a716-446655440000",
    "HTTPStatusCode": 200
  },
  "HealthCheck": {
    "Status": "HEALTHY",
    "Timestamp": "2024-01-15T10:30:00Z",
    "Version": "1.0.0",
    "Components": {
      "ServiceRegistry": "INITIALIZED",
      "LockManager": "INITIALIZED",
      "MetricsCollector": "INITIALIZED",
      "AuthenticationService": "INITIALIZED",
      "PolicyDecisionPoint": "INITIALIZED",
      "RateLimiter": "INITIALIZED",
      "LoadBalancer": "INITIALIZED",
      "APIGateway": "INITIALIZED",
      "SLOEvaluator": "INITIALIZED",
      "InterServiceAuthenticator": "INITIALIZED"
    }
  }
}
```

#### Service Discovery — Lista de Serviços

```json
{
  "RequestId": "...",
  "ResponseMetadata": { "RequestId": "...", "HTTPStatusCode": 200 },
  "Services": {
    "payment-service": [
      {
        "ServiceId": "payment-service",
        "InstanceId": "inst-001",
        "Host": "10.0.1.5",
        "Port": 8080,
        "Version": "2.1.0",
        "HealthStatus": "HEALTHY",
        "Metadata": { "region": "us-east-1" }
      }
    ]
  }
}
```

#### Metrics — Golden Signals

```json
{
  "RequestId": "...",
  "ResponseMetadata": { "RequestId": "...", "HTTPStatusCode": 200 },
  "Metrics": {
    "ServiceName": "payment-service",
    "Latency": { "P50": 5.123, "P95": 12.456, "P99": 25.789 },
    "Traffic": { "Rate": 150.500 },
    "Errors": { "Rate": 2.100 },
    "Saturation": { "P99": 0.750 },
    "Timestamp": "2024-01-15T10:30:00Z"
  }
}
```

#### SLO Status

```json
{
  "RequestId": "...",
  "ResponseMetadata": { "RequestId": "...", "HTTPStatusCode": 200 },
  "SLOs": [
    {
      "Metric": "latency.p95",
      "Target": 10.0,
      "WindowMs": 60000,
      "Compliance": 1.0,
      "ErrorBudgetRemaining": 0.01,
      "ServiceName": "payment-service"
    }
  ]
}
```

#### IAM — Política

```json
{
  "RequestId": "...",
  "ResponseMetadata": { "RequestId": "...", "HTTPStatusCode": 200 },
  "Policy": {
    "PolicyId": "policy-001",
    "Name": "S3ReadOnly",
    "Statements": [
      {
        "Effect": "ALLOW",
        "Actions": ["s3:GetObject", "s3:ListBucket"],
        "Resources": ["urn:mycloud:org1:*:s3:*"],
        "Condition": null
      }
    ]
  }
}
```

#### IAM — Avaliação de Autorização

```json
{
  "RequestId": "...",
  "ResponseMetadata": { "RequestId": "...", "HTTPStatusCode": 200 },
  "AuthorizationResult": {
    "Decision": "ALLOW",
    "Reason": "Access granted by policy"
  }
}
```

#### Rate Limit — Tiers

```json
{
  "RequestId": "...",
  "ResponseMetadata": { "RequestId": "...", "HTTPStatusCode": 200 },
  "Tiers": {
    "free": { "GlobalLimit": 100, "AccountLimit": 50, "UserLimit": 20, "ServiceLimit": 10 },
    "standard": { "GlobalLimit": 500, "AccountLimit": 200, "UserLimit": 100, "ServiceLimit": 50 },
    "premium": { "GlobalLimit": 2000, "AccountLimit": 1000, "UserLimit": 500, "ServiceLimit": 200 }
  }
}
```

#### Rate Limit — Check

```json
{
  "RequestId": "...",
  "ResponseMetadata": { "RequestId": "...", "HTTPStatusCode": 200 },
  "RateLimitResult": {
    "Allowed": true,
    "Remaining": 95,
    "Limit": 100,
    "ResetAt": "2024-01-15T10:31:00Z"
  }
}
```

#### Lock State

```json
{
  "RequestId": "...",
  "ResponseMetadata": { "RequestId": "...", "HTTPStatusCode": 200 },
  "Lock": {
    "LockKey": "resource-xyz",
    "Holder": "service-a",
    "FencingToken": 42,
    "ExpiresAt": "2024-01-15T10:35:00Z",
    "CreatedAt": "2024-01-15T10:30:00Z",
    "IsExpired": false
  }
}
```

#### Gateway Routes

```json
{
  "RequestId": "...",
  "ResponseMetadata": { "RequestId": "...", "HTTPStatusCode": 200 },
  "Routes": [
    {
      "Path": "/users",
      "Method": "GET",
      "TargetService": "user-service",
      "Version": "v1",
      "Headers": { "X-Custom": "value" }
    }
  ]
}
```

#### ApiError (Erro Padrão)

```json
{
  "Error": {
    "Code": "ResourceNotFoundException",
    "Message": "Service 'unknown-svc' not found"
  },
  "RequestId": "550e8400-e29b-41d4-a716-446655440000"
}
```

### Mapeamento Java → JSON (PascalCase AWS-Style)

| Campo Java | Campo JSON | Tipo JSON |
|-----------|-----------|-----------|
| `serviceId` | `ServiceId` | string |
| `instanceId` | `InstanceId` | string |
| `host` | `Host` | string |
| `port` | `Port` | number |
| `version` | `Version` | string |
| `status` (HealthStatus enum) | `HealthStatus` | string |
| `metadata` (Map) | `Metadata` | object |
| `expiresAt` (long epoch) | `ExpiresAt` | string (ISO-8601) |
| `createdAt` (long epoch) | `CreatedAt` | string (ISO-8601) |
| `fencingToken` (long) | `FencingToken` | number |
| `effect` (Effect enum) | `Decision` | string |
| `reason` | `Reason` | string |


## Propriedades de Corretude

*Uma propriedade é uma característica ou comportamento que deve ser verdadeiro em todas as execuções válidas de um sistema — essencialmente, uma declaração formal sobre o que o sistema deve fazer. Propriedades servem como ponte entre especificações legíveis por humanos e garantias de corretude verificáveis por máquina.*

### Property 1: Round-trip de serialização JSON (Map)

*Para qualquer* `Map<String, Object>` contendo tipos suportados (String, int, long, double, boolean, null, List, Map aninhados), serializar via `JsonSerializer` e parsear de volta via `JsonParser` deve produzir um Map equivalente ao original.

**Validates: Requirements 2.3, 2.4, 2.5, 13.1, 13.2, 13.3, 13.5, 13.6, 13.8**

### Property 2: Round-trip de escape sequences em strings JSON

*Para qualquer* string Java contendo caracteres especiais (incluindo `"`, `\`, `/`, `\n`, `\t`, `\r`, `\b`, `\f` e caracteres Unicode arbitrários), serializar via `JsonSerializer` e parsear de volta via `JsonParser` deve produzir a string original.

**Validates: Requirements 13.7**

### Property 3: JSON inválido produz erro com posição

*Para qualquer* string JSON com sintaxe inválida, o `JsonParser` deve lançar uma exceção cuja mensagem contém indicação de posição (linha e coluna) e o caractere inesperado.

**Validates: Requirements 2.6, 13.9**

### Property 4: Serialização PascalCase para objetos Java

*Para qualquer* objeto Java (record ou POJO com getters), o `JsonSerializer` deve produzir campos JSON em PascalCase (primeira letra maiúscula), de modo que um getter `getServiceId()` resulte no campo JSON `ServiceId`.

**Validates: Requirements 13.4**

### Property 5: Pretty-print vs compacto são semanticamente equivalentes

*Para qualquer* objeto Java serializável, o JSON produzido por `serializePretty()` e por `serialize()` devem, quando parseados pelo `JsonParser`, produzir estruturas equivalentes.

**Validates: Requirements 13.10**

### Property 6: Envelope de resposta de sucesso contém campos obrigatórios

*Para qualquer* resposta de sucesso gerada pelo `HandlerTemplate`, o JSON resultante deve conter os campos `RequestId` (UUID válido), `ResponseMetadata.RequestId` (igual ao RequestId raiz), `ResponseMetadata.HTTPStatusCode` (igual ao status HTTP da resposta), e os headers `Content-Type: application/json` e `X-Amzn-RequestId`.

**Validates: Requirements 2.1, 3.5**

### Property 7: Envelope de erro contém campos obrigatórios

*Para qualquer* resposta de erro gerada pelo `HandlerTemplate`, o JSON resultante deve conter os campos `Error.Code` (string não-vazia), `Error.Message` (string não-vazia) e `RequestId` (UUID válido).

**Validates: Requirements 2.2**

### Property 8: Exceções não tratadas resultam em HTTP 500

*Para qualquer* handler concreto que lance uma exceção não tratada durante `execute()`, o `HandlerTemplate` deve retornar HTTP status 500 com `Error.Code` igual a `InternalServiceError`.

**Validates: Requirements 3.3**

### Property 9: Falha de validação resulta em HTTP 400

*Para qualquer* handler concreto cuja `validate()` lance `ValidationException`, o `HandlerTemplate` deve retornar HTTP status 400 com `Error.Code` igual a `ValidationException`.

**Validates: Requirements 3.4**

### Property 10: Roteamento correto de requisições

*Para qualquer* path registrado no `RouteDispatcher` e método HTTP suportado pelo handler correspondente, o dispatcher deve delegar a requisição ao handler correto e retornar uma resposta de sucesso (não 404 nem 405).

**Validates: Requirements 1.3**

### Property 11: Path não registrado retorna 404, método não suportado retorna 405

*Para qualquer* path não registrado no `RouteDispatcher`, a resposta deve ser HTTP 404 com `Error.Code` `ResourceNotFoundException`. *Para qualquer* path registrado mas com método HTTP não suportado, a resposta deve ser HTTP 405 com `Error.Code` `MethodNotAllowedException`.

**Validates: Requirements 1.4, 1.5**

### Property 12: CORS headers presentes em todas as respostas

*Para qualquer* requisição HTTP processada pelo `RouteDispatcher`, a resposta deve conter os headers `Access-Control-Allow-Origin`, `Access-Control-Allow-Methods` e `Access-Control-Allow-Headers`.

**Validates: Requirements 1.6**

### Property 13: Service Discovery retorna instâncias agrupadas por serviceId

*Para qualquer* conjunto de instâncias de serviço registradas no `ServiceRegistry`, a resposta de `GET /api/services` deve conter todas as instâncias agrupadas por `serviceId`, e cada instância deve incluir o campo `HealthStatus`.

**Validates: Requirements 4.1, 4.5**

### Property 14: Service Discovery filtra corretamente por serviceId e instanceId

*Para qualquer* instância registrada com `serviceId` S e `instanceId` I, `GET /api/services/S` deve retornar uma lista contendo essa instância, e `GET /api/services/S/instances/I` deve retornar exatamente essa instância com todos os seus metadados.

**Validates: Requirements 4.2, 4.3**

### Property 15: Métricas Golden Signals contêm todos os campos obrigatórios

*Para qualquer* serviço com métricas registradas no `MetricsCollector`, a resposta de `GET /api/metrics/{serviceName}` deve conter os campos `Latency` (com P50, P95, P99), `Traffic` (com Rate), `Errors` (com Rate) e `Saturation` (com P99), com timestamps em ISO-8601 e valores numéricos com até 3 casas decimais.

**Validates: Requirements 5.2, 5.5**

### Property 16: Avaliação IAM retorna decisão válida

*Para qualquer* requisição POST em `/api/iam/evaluate` com `PrincipalId`, `Action` e `ResourceUrn` válidos, a resposta deve conter `Decision` com valor `ALLOW` ou `DENY` e um campo `Reason` não-vazio.

**Validates: Requirements 6.3**

### Property 17: Rate limit check retorna resultado consistente

*Para qualquer* requisição POST em `/api/ratelimit/check` com `AccountId`, `ServiceName`, `Endpoint` e `UserId` válidos, a resposta deve conter `Allowed` (boolean), `Remaining` (≥ 0), `Limit` (> 0) e `ResetAt` (timestamp ISO-8601).

**Validates: Requirements 7.2**

### Property 18: Lock state contém todos os campos obrigatórios

*Para qualquer* lock com lease ativa no `LockManager`, a resposta de `GET /api/locks/{lockKey}` deve conter `Holder`, `FencingToken`, `ExpiresAt` (ISO-8601), `CreatedAt` (ISO-8601) e `IsExpired` (boolean consistente com o timestamp atual).

**Validates: Requirements 8.1, 8.3**

### Property 19: Gateway routes retorna todas as rotas configuradas

*Para qualquer* conjunto de rotas registradas no `RouteConfigRepository`, a resposta de `GET /api/gateway/routes` deve conter todas as rotas com campos `Path`, `Method`, `TargetService`, `Version` e `Headers`.

**Validates: Requirements 9.1**

### Property 20: Health check reflete estado real dos componentes

*Para qualquer* configuração do `DataPlane`, o `HealthHandler` deve retornar `HEALTHY` (HTTP 200) quando todos os 10 componentes são não-null, e `DEGRADED` (HTTP 503) quando pelo menos um componente é null. A resposta deve incluir `Timestamp` (ISO-8601) e `Version`.

**Validates: Requirements 10.1, 10.2, 10.3**


## Tratamento de Erros

### Hierarquia de Exceções

```java
package com.mycloud.web;

// Exceção base para erros da web layer
public class WebException extends RuntimeException {
    private final int httpStatus;
    private final String errorCode;
    // ...
}

// Recurso não encontrado (404)
public class NotFoundException extends WebException {
    // Subclasses específicas:
    // ServiceNotFoundException, MetricsNotFoundException,
    // PolicyNotFoundException, PrincipalNotFoundException,
    // LockNotFoundException, RouteNotFoundException
}

// Validação de entrada falhou (400)
public class ValidationException extends WebException { }

// Método HTTP não suportado (405)
public class MethodNotAllowedException extends WebException { }

// Erro de parsing JSON (400)
public class JsonParseException extends WebException { }
```

### Estratégia de Tratamento por Camada

| Camada | Responsabilidade | Comportamento |
|--------|-----------------|---------------|
| **RouteDispatcher** | Path não encontrado, método não suportado | Retorna ApiError 404/405 diretamente |
| **HandlerTemplate** | Captura todas as exceções dos handlers | `ValidationException` → 400, `NotFoundException` → 404, qualquer outra → 500 |
| **Handlers concretos** | Lançam exceções tipadas | `NotFoundException` quando recurso não existe, `ValidationException` quando input inválido |
| **JsonParser** | Erro de sintaxe JSON | Lança `JsonParseException` com posição (linha, coluna) |
| **JsonSerializer** | Tipos não suportados | Lança `IllegalArgumentException` (capturada pelo HandlerTemplate como 500) |

### Códigos de Erro AWS-Style

| Código | HTTP Status | Quando |
|--------|-------------|--------|
| `ResourceNotFoundException` | 404 | Path não registrado no RouteDispatcher |
| `ServiceNotFoundException` | 404 | ServiceId não encontrado no ServiceRegistry |
| `MetricsNotFoundException` | 404 | ServiceName sem métricas no MetricsCollector |
| `PolicyNotFoundException` | 404 | PolicyId não encontrado no PolicyRepository |
| `PrincipalNotFoundException` | 404 | PrincipalId não encontrado |
| `LockNotFoundException` | 404 | LockKey sem lease ativa |
| `RouteNotFoundException` | 404 | Path sem rotas no RouteConfigRepository |
| `MethodNotAllowedException` | 405 | Método HTTP não suportado pelo handler |
| `ValidationException` | 400 | Input inválido (campos obrigatórios ausentes, formato incorreto) |
| `InvalidTierException` | 400 | Tier não configurado no RateLimiter |
| `InternalServiceError` | 500 | Exceção não tratada |

### Logging

- Erros 5xx: log nível `SEVERE` com stack trace completo
- Erros 4xx: log nível `WARNING` com mensagem do erro
- Requisições normais: log nível `INFO` com path, método, status e duração
- Usa `java.util.logging` (JDK built-in, sem dependências)

## Estratégia de Testes

### Abordagem Dual: Testes Unitários + Testes de Propriedade

A estratégia de testes combina testes unitários (exemplos específicos e edge cases) com testes de propriedade (validação universal via inputs gerados aleatoriamente). Ambos são complementares e necessários.

### Testes Unitários (JUnit 5)

Focam em exemplos específicos, edge cases e integração entre componentes:

- **JsonSerializer**: serialização de cada tipo primitivo, Maps aninhados, listas, objetos com getters, datas ISO-8601
- **JsonParser**: parsing de objetos simples, arrays, strings com escapes, números inteiros e decimais, booleanos, null
- **JsonParser (edge cases)**: JSON vazio `{}`, array vazio `[]`, strings vazias, números negativos, unicode escapes `\uXXXX`
- **JsonParser (erros)**: JSON truncado, vírgula extra, chave sem valor, aspas não fechadas
- **HandlerTemplate**: verificar ciclo de vida (ordem de chamadas), headers obrigatórios, tratamento de exceções
- **RouteDispatcher**: roteamento correto, 404 para path inexistente, 405 para método não suportado, CORS headers
- **Handlers concretos**: cada handler com dados de exemplo, verificando estrutura da resposta JSON
- **ApiResponse/ApiError**: verificar formato do envelope AWS-style

### Testes de Propriedade (jqwik)

Biblioteca escolhida: **jqwik** (framework de property-based testing para JUnit 5, integração nativa com JUnit Platform).

Configuração:
- Mínimo **100 iterações** por teste de propriedade
- Cada teste referencia a propriedade do design via tag no comentário

Formato de tag: `Feature: dataplane-web-interface, Property {N}: {título}`

#### Propriedades a Implementar

| # | Propriedade | Gerador |
|---|------------|---------|
| 1 | Round-trip JSON (Map) | Maps aleatórios com tipos suportados (String, int, long, double, boolean, null, List, Map) |
| 2 | Round-trip escape sequences | Strings com caracteres especiais (`"`, `\`, `\n`, `\t`, `\r`, `\b`, `\f`, Unicode) |
| 3 | JSON inválido → erro com posição | Strings aleatórias que não são JSON válido |
| 4 | PascalCase para getters | Records com nomes de campo aleatórios em camelCase |
| 5 | Pretty-print ≡ compacto | Maps aleatórios serializados em ambos os modos |
| 6 | Envelope de sucesso | Payloads aleatórios processados pelo HandlerTemplate |
| 7 | Envelope de erro | Códigos e mensagens de erro aleatórios |
| 8 | Exceção → HTTP 500 | Exceções aleatórias lançadas durante execute() |
| 9 | Validação → HTTP 400 | ValidationExceptions com mensagens aleatórias |
| 10 | Roteamento correto | Paths e métodos aleatórios do conjunto registrado |
| 11 | 404/405 para rotas inválidas | Paths aleatórios não registrados + métodos não suportados |
| 12 | CORS headers | Requisições aleatórias a qualquer path |
| 13 | Services agrupados por serviceId | Conjuntos aleatórios de ServiceInstance |
| 14 | Filtro por serviceId/instanceId | Instâncias aleatórias registradas e consultadas |
| 15 | Golden Signals completos | Métricas aleatórias registradas e consultadas |
| 16 | IAM evaluate → Allow/Deny | Políticas e requisições de autorização aleatórias |
| 17 | Rate limit check consistente | Contextos de rate limit aleatórios |
| 18 | Lock state completo | Leases aleatórias criadas e consultadas |
| 19 | Gateway routes completas | Rotas aleatórias registradas e consultadas |
| 20 | Health check reflete estado | DataPlane com componentes aleatoriamente null |

Cada propriedade deve ser implementada por um **único** teste de propriedade com a anotação `@Property(tries = 100)` do jqwik.

### Dependência Maven (jqwik)

```xml
<dependency>
    <groupId>net.jqwik</groupId>
    <artifactId>jqwik</artifactId>
    <version>1.8.2</version>
    <scope>test</scope>
</dependency>
```

### Estrutura de Testes

```
src/test/java/com/mycloud/web/
├── json/
│   ├── JsonSerializerTest.java          # Testes unitários
│   ├── JsonParserTest.java              # Testes unitários
│   └── JsonRoundTripPropertyTest.java   # Properties 1, 2, 3, 4, 5
├── handlers/
│   ├── HandlerTemplateTest.java         # Testes unitários + Properties 6, 7, 8, 9
│   ├── ServiceDiscoveryHandlerTest.java # Testes unitários + Properties 13, 14
│   ├── MetricsHandlerTest.java          # Testes unitários + Property 15
│   ├── IAMHandlerTest.java              # Testes unitários + Property 16
│   ├── RateLimitHandlerTest.java        # Testes unitários + Property 17
│   ├── LockHandlerTest.java            # Testes unitários + Property 18
│   ├── GatewayHandlerTest.java          # Testes unitários + Property 19
│   └── HealthHandlerTest.java           # Testes unitários + Property 20
├── RouteDispatcherTest.java             # Testes unitários + Properties 10, 11, 12
└── DataPlaneHttpServerTest.java         # Testes de integração
```
