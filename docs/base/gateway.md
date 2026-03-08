# Subsistema API Gateway

## 1. Visão Geral

O subsistema de API Gateway do *My Own AWS — Cloud Foundation Framework* é o ponto de entrada único para todas as requisições externas. Ele reside nos pacotes `com.mycloud.gateway.core`, `com.mycloud.gateway.filters`, `com.mycloud.gateway.routing` e `com.mycloud.gateway.repository`.

As responsabilidades principais são:

- **Ponto de entrada único** (REQ 8.1) — toda requisição externa passa obrigatoriamente pelo `APIGateway` antes de chegar a qualquer serviço interno.
- **Resolução de rota por caminho e método** (REQ 8.2) — o `RouteTable` mapeia `(path, method)` para um `RouteConfig`, com suporte a método curinga `"*"`.
- **Validação de JWT antes do encaminhamento** (REQ 8.3) — o `AuthenticationFilter` extrai e valida o Bearer token antes de qualquer outro processamento.
- **HTTP 401 em falha de autenticação** (REQ 8.4) — requisições sem token válido são rejeitadas imediatamente com status 401.
- **Verificação de autorização após autenticação** (REQ 8.5) — o `AuthorizationFilter` consulta o `PolicyEnforcementPoint` com base na identidade do JWT.
- **HTTP 403 em negação de autorização** (REQ 8.6) — requisições sem permissão são rejeitadas com status 403.
- **Rate limiting com HTTP 429** (REQ 8.7) — o `RateLimitFilter` aplica limites por identidade, tier e serviço antes do encaminhamento.
- **Encaminhamento ao LoadBalancer** (REQ 8.8) — o `RoutingFilter` delega ao `LoadBalancer` após todos os checks passarem.
- **Versionamento de API via prefixo `/vN/`** (REQ 8.9) — o `RouteTable` extrai e preserva a versão da rota resolvida.
- **Desserialização de rotas** (REQ 8.10) — `RouteConfigCodec.deserialize` converte JSON em lista de `RouteConfig`.
- **Serialização de rotas** (REQ 8.11) — `RouteConfigCodec.serialize` converte lista de `RouteConfig` em JSON.
- **Round-trip de RouteConfig** (REQ 8.12) — serializar e desserializar produz configuração equivalente à original.
- **Erros de parse descritivos** (REQ 8.13) — `RouteConfigParseException` indica o identificador da rota, o campo e a posição do erro.
- **Padrão Chain of Responsibility** (REQ 14.6) — o `FilterChain` implementa o padrão GoF, permitindo que cada filtro decida se delega ao próximo.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class APIGateway {
        -RouteTable routeTable
        -List~GatewayFilter~ filters
        +String ATTR_ROUTE_CONFIG
        +handle(request) GatewayResponse
    }

    class FilterChain {
        -List~GatewayFilter~ filters
        -int cursor
        +doFilter(request, response)
        +getFilters() List~GatewayFilter~
    }

    class GatewayFilter {
        <<interface>>
        +doFilter(request, response, chain)
        +getOrder() int
    }

    class GatewayRequest {
        -String method
        -String path
        -Map~String,String~ headers
        -byte[] body
        -Map~String,Object~ attributes
        +getHeader(name) String
        +setAttribute(key, value)
        +getAttribute(key) Object
    }

    class GatewayResponse {
        -int statusCode
        -Map~String,String~ headers
        -byte[] body
        +setStatusCode(int)
        +setHeader(name, value)
        +setBody(String)
        +setBody(byte[])
    }

    class GatewayException {
        -int statusCode
        +getStatusCode() int
    }

    class RouteTable {
        -RouteConfigRepository repository
        +register(RouteConfig)
        +resolve(path, method) Optional~RouteConfig~
    }

    class RouteConfig {
        <<record>>
        +String path
        +String method
        +String targetService
        +String version
        +Map~String,String~ headers
    }

    class RouteConfigCodec {
        +serialize(List~RouteConfig~) String
        +deserialize(String) List~RouteConfig~
    }

    class RouteConfigParseException {
        -String routeId
        -String fieldName
        +getRouteId() String
        +getFieldName() String
    }

    class RouteConfigRepository {
        <<interface>>
        +save(RouteConfig)
        +findByPathAndMethod(path, method) Optional~RouteConfig~
        +findByPath(path) Map~String,RouteConfig~
        +findAll() Collection~RouteConfig~
        +delete(path, method)
    }

    class InMemoryRouteConfigRepository {
        -ConcurrentHashMap store
        +save(RouteConfig)
        +findByPathAndMethod(path, method) Optional~RouteConfig~
        +findByPath(path) Map~String,RouteConfig~
        +findAll() Collection~RouteConfig~
        +delete(path, method)
    }

    APIGateway --> RouteTable : consulta
    APIGateway --> FilterChain : cria por requisição
    APIGateway ..> GatewayException : captura
    FilterChain --> GatewayFilter : executa em ordem
    RouteTable --> RouteConfigRepository : usa
    RouteConfigCodec ..> RouteConfigParseException : lança
    InMemoryRouteConfigRepository ..|> RouteConfigRepository : implementa
    GatewayFilter ..> GatewayRequest : lê/escreve atributos
    GatewayFilter ..> GatewayResponse : escreve resposta
    GatewayFilter ..> FilterChain : delega ou termina
```

- `GatewayRequest` é parcialmente imutável: método, caminho, headers e body são imutáveis; o mapa de atributos é mutável e compartilhado entre todos os filtros da cadeia.
- `GatewayResponse` é totalmente mutável: qualquer filtro pode escrever o status, headers e body.
- `GatewayException` carrega o `statusCode` HTTP para que o `APIGateway` possa traduzir exceções em respostas de erro sem vazar detalhes internos.
- `RouteConfig` é um record imutável; o campo `version` é nullable e `headers` tem como padrão um mapa vazio.
- `FilterChain` é uma instância por requisição — o cursor é zerado a cada nova chamada a `handle`, garantindo isolamento entre requisições concorrentes.

---

## 3. Pipeline de Filtros

O `FilterChain` implementa o padrão Chain of Responsibility (GoF). Os filtros são ordenados de forma crescente por `getOrder()` na construção da cadeia. Cada filtro pode:

1. Processar a requisição e chamar `chain.doFilter()` para delegar ao próximo filtro.
2. Escrever uma resposta de erro e **não** chamar `chain.doFilter()`, encerrando a cadeia imediatamente.

A ordem padrão dos filtros é: **AuthenticationFilter (10) → AuthorizationFilter (20) → RateLimitFilter (30) → RoutingFilter (40)**.

### 3.1 AuthenticationFilter (REQ 8.3, 8.4)

Responsável por validar o Bearer token JWT antes de qualquer outra verificação. Ordem de execução: **10**.

```mermaid
flowchart TD
    Start([doFilter]) --> Header["Ler header Authorization"]
    Header --> Missing{Header presente?}
    Missing -- Não --> Write401A["Escrever 401\nNão chama chain"]
    Missing -- Sim --> Bearer{Prefixo Bearer?}
    Bearer -- Não --> Write401B["Escrever 401\nNão chama chain"]
    Bearer -- Sim --> Extract["Extrair token"]
    Extract --> Empty{Token vazio?}
    Empty -- Sim --> Write401C["Escrever 401\nNão chama chain"]
    Empty -- Não --> Validate["TokenValidator.validate(token)"]
    Validate --> Expired{Token expirado?}
    Expired -- Sim --> Write401D["Escrever 401\nNão chama chain"]
    Expired -- Não --> Sig{Assinatura válida?}
    Sig -- Não --> Write401E["Escrever 401\nNão chama chain"]
    Sig -- Sim --> Store["setAttribute(ATTR_JWT_PAYLOAD, payload)"]
    Store --> Next["chain.doFilter(request, response)"]
```

**Comportamento:**
- Extrai o token do header `Authorization` com prefixo `Bearer `.
- Rejeita com 401: header ausente, prefixo não-Bearer, token vazio, token expirado, assinatura incorreta.
- Em caso de sucesso, armazena o `JWTPayload` como atributo `AuthenticationFilter.ATTR_JWT_PAYLOAD = "jwt.payload"` para uso pelos filtros subsequentes.
- Não chama `chain.doFilter()` em nenhum caso de falha — a cadeia é encerrada imediatamente.

### 3.2 AuthorizationFilter (REQ 8.5, 8.6)

Verifica se a identidade autenticada tem permissão para executar a ação sobre o recurso. Ordem de execução: **20**.

```mermaid
flowchart TD
    Start([doFilter]) --> ReadJWT["Ler atributo ATTR_JWT_PAYLOAD"]
    ReadJWT --> HasJWT{JWTPayload presente?}
    HasJWT -- Não --> Write401["Escrever 401\nNão chama chain"]
    HasJWT -- Sim --> BuildAction["action = 'gateway:' + method.toUpperCase()"]
    BuildAction --> BuildURN["resource URN:\norgId/accountId do payload\nresourceType='api'\nresourceId=segmentos do path"]
    BuildURN --> PEP["PolicyEnforcementPoint\n.enforce(AuthorizationRequest)"]
    PEP --> Denied{AccessDeniedException?}
    Denied -- Sim --> Write403["Escrever 403\nNão chama chain"]
    Denied -- Não --> Next["chain.doFilter(request, response)"]
```

**Comportamento:**
- Lê o `JWTPayload` do atributo `"jwt.payload"` definido pelo `AuthenticationFilter`.
- Se o atributo estiver ausente (filtro de autenticação pulado), escreve 401.
- Deriva a ação como `"gateway:" + method.toUpperCase()` (ex.: `"gateway:GET"`).
- Deriva o URN do recurso a partir de `orgId` e `accountId` do payload, com `resourceType="api"` e `resourceId` formado pelos segmentos do path unidos com `":"`.
- Em caso de `AccessDeniedException` do PEP, escreve 403 e encerra a cadeia.

### 3.3 RateLimitFilter (REQ 8.7, 4.3, 4.4, 4.5)

Aplica controle de taxa antes do encaminhamento. Ordem de execução: **30**.

```mermaid
flowchart TD
    Start([doFilter]) --> ReadJWT["Ler JWTPayload do atributo\n(fallback: 'unknown'/'anonymous')"]
    ReadJWT --> ReadTier["Ler X-Account-Tier\n(fallback: 'free')"]
    ReadTier --> ResolveSvc["Resolver nome do serviço\ndo primeiro segmento não-versão do path"]
    ResolveSvc --> Evaluate["RateLimiter.evaluate(context)"]
    Evaluate --> SetHeaders["SEMPRE definir:\nX-RateLimit-Limit\nX-RateLimit-Remaining\nX-RateLimit-Reset"]
    SetHeaders --> Allowed{allowed?}
    Allowed -- Não --> Write429["Escrever 429\nNão chama chain"]
    Allowed -- Sim --> Next["chain.doFilter(request, response)"]
```

**Comportamento:**
- Lê a identidade do `JWTPayload`; se ausente, usa `"unknown"` como `userId` e `"anonymous"` como `accountId`.
- Resolve o tier a partir do header `X-Account-Tier`; se ausente, usa `"free"`.
- Extrai o nome do serviço do primeiro segmento do path que não seja um prefixo de versão (ex.: `/v1/storage/objects` → `"storage"`).
- Os três headers de rate limiting (`X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset`) são **sempre** definidos na resposta, independentemente de aprovação ou rejeição.
- Em caso de limite excedido, escreve 429 e encerra a cadeia.

### 3.4 RoutingFilter (REQ 8.2, 8.8, 7.5, 7.6)

Encaminha a requisição ao serviço de destino via `LoadBalancer`. Ordem de execução: **40**.

```mermaid
flowchart TD
    Start([doFilter]) --> ResolveSvc["Resolver nome do serviço\ndo primeiro segmento não-versão do path"]
    ResolveSvc --> ReadKey["Ler X-Routing-Key\n(nullable)"]
    ReadKey --> Route["LoadBalancer.route(serviceName, requestKey)"]
    Route --> Unavailable{ServiceUnavailableException?}
    Unavailable -- Sim --> Write503["Escrever 503\nNão chama chain"]
    Unavailable -- Não --> Store["setAttribute(ATTR_TARGET_INSTANCE, instance)"]
    Store --> Set200["Definir status 200"]
    Set200 --> Next["chain.doFilter(request, response)"]
```

**Comportamento:**
- Extrai o nome do serviço do primeiro segmento não-versão do path, da mesma forma que o `RateLimitFilter`.
- Usa o header `X-Routing-Key` como chave de hash consistente para o `LoadBalancer`; o valor pode ser nulo.
- Em caso de sucesso, armazena o `ServiceInstance` selecionado como atributo `RoutingFilter.ATTR_TARGET_INSTANCE = "routing.targetInstance"`.
- Em caso de `ServiceUnavailableException` (nenhuma instância saudável disponível), escreve 503 e encerra a cadeia.

---

## 4. Roteamento e Versionamento

### 4.1 Algoritmo de Resolução do RouteTable

O `RouteTable` resolve uma rota a partir do par `(path, method)` em até cinco etapas:

```mermaid
flowchart TD
    Start([resolve: path, method]) --> Strip["Extrair prefixo /vN\ncapturar versão (ex.: 'v1')"]
    Strip --> Lookup["repository.findByPath(canonicalPath)"]
    Lookup --> Found{Entradas encontradas?}
    Found -- Não --> Empty([Optional.empty])
    Found -- Sim --> ExactMethod["Buscar método exato\n(case-insensitive)"]
    ExactMethod --> ExactFound{Encontrado?}
    ExactFound -- Sim --> HasVersion{Versão presente?}
    ExactFound -- Não --> Wildcard["Buscar método curinga '*'"]
    Wildcard --> WildFound{Encontrado?}
    WildFound -- Não --> Empty
    WildFound -- Sim --> HasVersion
    HasVersion -- Sim --> WithVersion["Retornar RouteConfig\ncom version preenchida"]
    HasVersion -- Não --> AsIs["Retornar RouteConfig\ncom version = null"]
    WithVersion --> Result([Optional~RouteConfig~])
    AsIs --> Result
```

**Detalhes:**
- O prefixo de versão `/vN` (ex.: `/v1`, `/v2`, `/v3`) é removido antes da busca no repositório. O caminho canônico armazenado não inclui o prefixo de versão.
- A comparação de método é case-insensitive.
- O método curinga `"*"` serve como fallback quando nenhuma entrada com o método exato é encontrada.
- Se a requisição incluía um prefixo de versão, o `RouteConfig` retornado tem o campo `version` preenchido (ex.: `"v1"`); caso contrário, `version` é `null`.

### 4.2 Versionamento de API (REQ 8.9)

O versionamento é transparente para os serviços de destino: o `RouteTable` extrai a versão do path e a armazena no `RouteConfig`, mas o path canônico registrado no repositório não contém o prefixo `/vN`.

| Requisição | Caminho canônico buscado | Versão extraída |
|---|---|---|
| `GET /v1/users` | `/users` | `"v1"` |
| `GET /v2/users` | `/users` | `"v2"` |
| `GET /v3/orders` | `/orders` | `"v3"` |
| `GET /users` | `/users` | `null` |

Isso permite que uma única entrada no `RouteTable` sirva múltiplas versões da mesma rota, com a versão disponível como metadado no `RouteConfig` para uso pelos filtros ou pelo serviço de destino.

---

## 5. RouteConfigCodec

O `RouteConfigCodec` é responsável pela serialização e desserialização de listas de `RouteConfig` em JSON puro, sem dependências externas (REQ 8.10, 8.11, 8.12, 8.13).

### 5.1 Formato JSON

```json
[
  {
    "path": "/users",
    "method": "GET",
    "targetService": "user-service",
    "version": "v1",
    "headers": { "X-Custom": "value" }
  },
  {
    "path": "/orders",
    "method": "*",
    "targetService": "order-service",
    "version": null,
    "headers": {}
  }
]
```

- `path`, `method` e `targetService` são obrigatórios.
- `version` é opcional; ausente ou `null` desserializa para `null`.
- `headers` é opcional; ausente desserializa para mapa vazio.

### 5.2 Serialização (REQ 8.11)

`RouteConfigCodec.serialize(List<RouteConfig>)` produz um array JSON com todos os campos, incluindo `version: null` e `headers: {}` quando aplicável. Caracteres especiais em strings são escapados (`"`, `\`, `\n`, `\r`, `\t`).

### 5.3 Desserialização (REQ 8.10)

`RouteConfigCodec.deserialize(String)` usa um parser JSON escrito à mão que:

1. Lê o array externo `[...]`.
2. Para cada objeto, lê os campos conhecidos e ignora campos desconhecidos.
3. Valida a presença dos campos obrigatórios (`path`, `method`, `targetService`).
4. Lança `RouteConfigParseException` com informações precisas em caso de erro.

### 5.4 Tratamento de Erros (REQ 8.13)

`RouteConfigParseException` carrega três informações para facilitar o diagnóstico:

| Campo | Exemplo | Descrição |
|---|---|---|
| `routeId` | `"index:0"` ou `"/users"` | Identificador da rota onde ocorreu o erro |
| `fieldName` | `"targetService"` | Campo que causou o erro |
| `message` | `"missing required field \"targetService\""` | Descrição do erro com posição quando aplicável |

Exemplos de erros descritivos:
- Campo obrigatório ausente: `RouteConfigParseException(routeId="index:0", fieldName="path", message="missing required field \"path\"")`
- String não terminada: `"unterminated string starting at position 42"`
- Escape inválido: `"unknown escape sequence '\\x' at position 17"`
- Caractere inesperado: `"expected '{' but found '[' at position 5"`

---

## 6. RouteConfigRepository

`RouteConfigRepository` é a interface que abstrai o armazenamento das configurações de rota, permitindo substituir a implementação em memória por uma persistente sem alterar o `RouteTable`.

```mermaid
classDiagram
    class RouteConfigRepository {
        <<interface>>
        +save(RouteConfig)
        +findByPathAndMethod(path, method) Optional~RouteConfig~
        +findByPath(path) Map~String,RouteConfig~
        +findAll() Collection~RouteConfig~
        +delete(path, method)
    }

    class InMemoryRouteConfigRepository {
        -ConcurrentHashMap~String, ConcurrentHashMap~String,RouteConfig~~ store
        +save(RouteConfig)
        +findByPathAndMethod(path, method) Optional~RouteConfig~
        +findByPath(path) Map~String,RouteConfig~
        +findAll() Collection~RouteConfig~
        +delete(path, method)
    }

    InMemoryRouteConfigRepository ..|> RouteConfigRepository : implementa
```

**Contrato da interface:**

| Método | Comportamento |
|---|---|
| `save(config)` | Cria ou substitui a entrada para `(path, method)` |
| `findByPathAndMethod(path, method)` | Retorna `Optional.empty()` se não encontrado; comparação de método é case-insensitive |
| `findByPath(path)` | Retorna mapa `method → RouteConfig` para o path; mapa vazio se não encontrado |
| `findAll()` | Retorna todas as rotas registradas como coleção não modificável |
| `delete(path, method)` | Remove a entrada; remove o path do mapa externo se ficar vazio |

**`InMemoryRouteConfigRepository`:**
- Estrutura interna: `ConcurrentHashMap<String, ConcurrentHashMap<String, RouteConfig>>` — dois níveis: path → método(maiúsculo) → `RouteConfig`.
- Todas as operações são O(1) e thread-safe via `ConcurrentHashMap`.
- `delete` remove o mapa interno de métodos quando ele fica vazio, evitando acúmulo de entradas vazias.
- Adequada para ambientes de nó único e testes; para produção distribuída, deve ser substituída por implementação com persistência externa.

---

## 7. Fluxo Completo

O diagrama abaixo mostra o caminho de uma requisição desde a entrada no `APIGateway` até a resposta final, passando por todos os componentes do pipeline.

```mermaid
sequenceDiagram
    participant Client as Cliente
    participant GW as APIGateway
    participant RT as RouteTable
    participant Auth as AuthenticationFilter
    participant Authz as AuthorizationFilter
    participant RL as RateLimitFilter
    participant Routing as RoutingFilter
    participant LB as LoadBalancer

    Client->>GW: handle(request)
    GW->>RT: resolve(path, method)
    RT-->>GW: Optional~RouteConfig~

    alt Rota não encontrada
        GW-->>Client: 404 Not Found
    else Rota encontrada
        GW->>GW: setAttribute(ATTR_ROUTE_CONFIG, routeConfig)
        GW->>GW: new FilterChain(filters)

        GW->>Auth: doFilter(request, response, chain)
        alt JWT inválido ou ausente
            Auth-->>Client: 401 Unauthorized
        else JWT válido
            Auth->>Auth: setAttribute(ATTR_JWT_PAYLOAD, payload)
            Auth->>Authz: chain.doFilter → doFilter(request, response, chain)

            alt Acesso negado pelo PEP
                Authz-->>Client: 403 Forbidden
            else Acesso permitido
                Authz->>RL: chain.doFilter → doFilter(request, response, chain)

                RL->>RL: Definir X-RateLimit-* headers
                alt Limite excedido
                    RL-->>Client: 429 Too Many Requests
                else Dentro do limite
                    RL->>Routing: chain.doFilter → doFilter(request, response, chain)

                    Routing->>LB: route(serviceName, requestKey)
                    alt Nenhuma instância disponível
                        LB-->>Routing: ServiceUnavailableException
                        Routing-->>Client: 503 Service Unavailable
                    else Instância disponível
                        LB-->>Routing: ServiceInstance
                        Routing->>Routing: setAttribute(ATTR_TARGET_INSTANCE, instance)
                        Routing-->>Client: 200 OK
                    end
                end
            end
        end
    end
```

**Pontos-chave do fluxo:**
- O `APIGateway` captura qualquer `GatewayException` lançada durante a execução da cadeia e a traduz em resposta HTTP usando o `statusCode` da exceção.
- Os atributos `ATTR_ROUTE_CONFIG` e `ATTR_JWT_PAYLOAD` são o mecanismo de comunicação entre o `APIGateway`/filtros anteriores e os filtros posteriores.
- Cada filtro que rejeita a requisição escreve diretamente na `GatewayResponse` e não chama `chain.doFilter()` — a cadeia para imediatamente.

---

## 8. Testes

| Classe de teste | O que valida |
|---|---|
| `APIGatewayTest.SingleEntryPointTests` | Resposta nunca é nula para qualquer requisição (REQ 8.1); retorna 404 quando nenhuma rota corresponde ao path/método; lança `NullPointerException` para requisição nula. |
| `APIGatewayTest.RouteResolutionTests` | GET resolve corretamente para rota registrada (REQ 8.2); POST retorna 404 quando apenas GET está registrado; método curinga `"*"` aceita qualquer método; atributo `ATTR_ROUTE_CONFIG` é definido na requisição após resolução bem-sucedida. |
| `APIGatewayTest.AuthenticationFilterTests` | 401 em header `Authorization` ausente (REQ 8.4); 401 em header malformado (sem prefixo Bearer); 401 em token expirado; 401 em assinatura incorreta; JWT válido passa para o próximo filtro (REQ 8.3); `JWTPayload` armazenado como atributo `"jwt.payload"`. |
| `APIGatewayTest.AuthorizationFilterTests` | 403 quando PEP nega acesso (REQ 8.6); requisição prossegue quando PEP permite (REQ 8.5); filtros downstream não são alcançados após 403. |
| `APIGatewayTest.RateLimitFilterTests` | 429 quando limite está esgotado (REQ 8.7); headers `X-RateLimit-*` sempre presentes na resposta, mesmo em rejeição; filtros downstream não são alcançados após 429. |
| `APIGatewayTest.RoutingFilterTests` | 200 no caminho feliz com instância disponível (REQ 8.8); 503 quando nenhuma instância saudável está disponível (REQ 7.6); atributo `ATTR_TARGET_INSTANCE` armazenado na requisição após roteamento bem-sucedido. |
| `APIGatewayTest.ApiVersioningTests` | `/v1/users`, `/v2/users` e `/v3/orders` resolvem corretamente para rotas registradas sem prefixo de versão (REQ 8.9); campo `version` extraído e preenchido no `RouteConfig` retornado; path sem prefixo de versão resulta em `version = null`. |
| `APIGatewayTest.FullPipelineTests` | Pipeline completo retorna 200 no caminho feliz; pipeline para em 401 antes de atingir filtros de autorização e rate limiting; pipeline para em 403 antes de atingir rate limiting e roteamento; pipeline para em 429 antes de atingir roteamento. |
| `APIGatewayTest.FilterChainTests` | Filtros executados em ordem crescente de `getOrder()` (REQ 14.6); cadeia vazia não lança exceção; encerramento antecipado impede execução dos filtros seguintes; lista nula de filtros lança `NullPointerException`; `getFilters()` retorna lista ordenada. |
