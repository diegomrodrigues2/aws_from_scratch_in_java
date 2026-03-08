# Plano de Implementação: DataPlane Web Interface

## Visão Geral

Implementação incremental da camada HTTP REST + frontend web para o Data Plane. A ordem de construção é: infraestrutura JSON → servidor HTTP e roteamento → handlers de domínio → frontend React → Docker. Cada etapa constrói sobre a anterior, garantindo que não haja código órfão.

## Tasks

- [x] 1. Implementar JsonSerializer e JsonParser (from scratch)
  - [x] 1.1 Criar `JsonSerializer` em `com.mycloud.web.json`
    - Implementar serialização de tipos primitivos (String, int, long, double, boolean, null)
    - Implementar serialização de coleções (List, Set, Collection) em arrays JSON
    - Implementar serialização de Maps em objetos JSON
    - Implementar serialização de objetos Java via reflexão de getters/records com nomes PascalCase (estilo AWS)
    - Implementar serialização de Instant/timestamps em ISO-8601 e enums como string
    - Implementar escape sequences para strings (`\"`, `\\`, `\/`, `\n`, `\t`, `\r`, `\b`, `\f`)
    - Implementar modo pretty-print e modo compacto (padrão)
    - _Requisitos: 2.3, 2.7, 13.1, 13.2, 13.3, 13.4, 13.10_

  - [x] 1.2 Criar `JsonParser` em `com.mycloud.web.json`
    - Implementar parsing de objetos JSON em `Map<String, Object>`
    - Implementar parsing de arrays JSON em `List<Object>`
    - Implementar parsing de strings com escape sequences (incluindo `\uXXXX`)
    - Implementar parsing de números (Long para inteiros, Double para decimais), booleanos e null
    - Lançar `JsonParseException` com mensagem indicando linha, coluna e caractere inesperado para JSON inválido
    - _Requisitos: 2.4, 2.6, 13.5, 13.6, 13.7, 13.9_

  - [x] 1.3 Criar hierarquia de exceções em `com.mycloud.web`
    - Criar `WebException` (base), `NotFoundException` (404), `ValidationException` (400), `MethodNotAllowedException` (405), `JsonParseException` (400)
    - Criar subclasses de NotFoundException: `ServiceNotFoundException`, `MetricsNotFoundException`, `PolicyNotFoundException`, `PrincipalNotFoundException`, `LockNotFoundException`, `RouteNotFoundException`
    - Criar `InvalidTierException` (400)
    - _Requisitos: 1.4, 1.5, 3.3, 3.4, 4.4, 5.3, 6.4, 7.3, 8.2, 9.3, 13.9_

  - [x] 1.4 Escrever testes de propriedade para round-trip JSON (Map)
    - **Property 1: Round-trip de serialização JSON (Map)**
    - **Valida: Requisitos 2.3, 2.4, 2.5, 13.1, 13.2, 13.3, 13.5, 13.6, 13.8**

  - [x] 1.5 Escrever teste de propriedade para round-trip de escape sequences
    - **Property 2: Round-trip de escape sequences em strings JSON**
    - **Valida: Requisitos 13.7**

  - [x] 1.6 Escrever teste de propriedade para JSON inválido
    - **Property 3: JSON inválido produz erro com posição**
    - **Valida: Requisitos 2.6, 13.9**

  - [x] 1.7 Escrever teste de propriedade para PascalCase
    - **Property 4: Serialização PascalCase para objetos Java**
    - **Valida: Requisitos 13.4**

  - [x] 1.8 Escrever teste de propriedade para pretty-print vs compacto
    - **Property 5: Pretty-print vs compacto são semanticamente equivalentes**
    - **Valida: Requisitos 13.10**

- [x] 2. Implementar ApiResponse, ApiError, HandlerTemplate e RouteDispatcher
  - [x] 2.1 Criar records `ApiResponse` e `ApiError` em `com.mycloud.web`
    - Implementar `ApiResponse` com campos `requestId`, `httpStatusCode`, `payload`
    - Implementar `ApiError` com campos `errorCode`, `errorMessage`, `requestId`
    - Garantir que a serialização via JsonSerializer produza o envelope AWS-style correto
    - _Requisitos: 2.1, 2.2_

  - [x] 2.2 Criar `HandlerTemplate` (Template Method) em `com.mycloud.web`
    - Implementar ciclo de vida fixo: extractParameters → validate → execute → serializeResponse → sendResponse
    - Implementar `extractParameters()` para extrair path params e query params do HttpExchange
    - Implementar `readRequestBody()` para leitura de body em requisições POST
    - Implementar tratamento de exceções: ValidationException → 400, NotFoundException → 404, Exception → 500
    - Adicionar headers `Content-Type: application/json` e `X-Amzn-RequestId` em todas as respostas
    - Definir métodos abstratos: `supportedMethods()`, `validate()`, `execute()`
    - _Requisitos: 3.1, 3.2, 3.3, 3.4, 3.5_

  - [x] 2.3 Criar `RouteDispatcher` em `com.mycloud.web`
    - Implementar roteamento por prefixo mais longo (Map de path → HandlerTemplate)
    - Retornar ApiError 404 (`ResourceNotFoundException`) para paths não registrados
    - Retornar ApiError 405 (`MethodNotAllowedException`) para métodos não suportados
    - Responder requisições OPTIONS com headers CORS
    - Adicionar headers CORS em todas as respostas (`Access-Control-Allow-Origin`, `Access-Control-Allow-Methods`, `Access-Control-Allow-Headers`)
    - _Requisitos: 1.3, 1.4, 1.5, 1.6_

  - [x] 2.4 Escrever testes de propriedade para envelope de resposta de sucesso
    - **Property 6: Envelope de resposta de sucesso contém campos obrigatórios**
    - **Valida: Requisitos 2.1, 3.5**

  - [x] 2.5 Escrever teste de propriedade para envelope de erro
    - **Property 7: Envelope de erro contém campos obrigatórios**
    - **Valida: Requisitos 2.2**

  - [x] 2.6 Escrever teste de propriedade para exceções não tratadas → HTTP 500
    - **Property 8: Exceções não tratadas resultam em HTTP 500**
    - **Valida: Requisitos 3.3**

  - [x] 2.7 Escrever teste de propriedade para validação → HTTP 400
    - **Property 9: Falha de validação resulta em HTTP 400**
    - **Valida: Requisitos 3.4**

  - [x] 2.8 Escrever teste de propriedade para roteamento correto
    - **Property 10: Roteamento correto de requisições**
    - **Valida: Requisitos 1.3**

  - [x] 2.9 Escrever teste de propriedade para 404/405
    - **Property 11: Path não registrado retorna 404, método não suportado retorna 405**
    - **Valida: Requisitos 1.4, 1.5**

  - [x] 2.10 Escrever teste de propriedade para CORS headers
    - **Property 12: CORS headers presentes em todas as respostas**
    - **Valida: Requisitos 1.6**

- [x] 3. Checkpoint — Garantir que infraestrutura JSON + HTTP está funcional
  - Ensure all tests pass, ask the user if questions arise.

- [x] 4. Implementar HealthHandler e DataPlaneHttpServer
  - [x] 4.1 Criar `HealthHandler` em `com.mycloud.web.handlers`
    - Estender `HandlerTemplate`, suportar GET em `/api/health`
    - Verificar se cada componente do DataPlane é não-null (ServiceRegistry, LockManager, MetricsCollector, AuthenticationService, PDP, RateLimiter, LoadBalancer, APIGateway, SLOEvaluator, InterServiceAuthenticator)
    - Retornar HTTP 200 com status `HEALTHY` quando todos inicializados, HTTP 503 com status `DEGRADED` quando algum for null
    - Incluir campos `Timestamp` (ISO-8601) e `Version`
    - _Requisitos: 10.1, 10.2, 10.3_

  - [x] 4.2 Criar `DataPlaneHttpServer` em `com.mycloud.web`
    - Inicializar DataPlane via `DataPlaneFactory.createAndInitialize()`
    - Criar HttpServer na porta configurável (padrão 8080)
    - Registrar RouteDispatcher como handler raiz no contexto `/api/`
    - Configurar ExecutorService para processamento paralelo
    - Registrar shutdown hook para encerramento gracioso (5s timeout)
    - Registrar HealthHandler no RouteDispatcher
    - _Requisitos: 1.1, 1.2, 1.7_

  - [x] 4.3 Escrever teste de propriedade para health check
    - **Property 20: Health check reflete estado real dos componentes**
    - **Valida: Requisitos 10.1, 10.2, 10.3**

- [x] 5. Implementar handlers de Service Discovery e Observabilidade
  - [x] 5.1 Criar `ServiceDiscoveryHandler` em `com.mycloud.web.handlers`
    - Estender `HandlerTemplate`, suportar GET em `/api/services`, `/api/services/{serviceId}`, `/api/services/{serviceId}/instances/{instanceId}`
    - Delegar ao `DataPlane.getServiceRegistry()` para listar, filtrar por serviceId e instanceId
    - Incluir campo `HealthStatus` (HEALTHY, UNHEALTHY, UNKNOWN) em cada instância
    - Retornar `ServiceNotFoundException` (404) quando serviceId ou instanceId não existir
    - _Requisitos: 4.1, 4.2, 4.3, 4.4, 4.5_

  - [x] 5.2 Criar `MetricsHandler` em `com.mycloud.web.handlers`
    - Estender `HandlerTemplate`, suportar GET em `/api/metrics` e `/api/metrics/{serviceName}`
    - Delegar ao `DataPlane.getMetricsCollector()` para listar serviços e obter Golden Signals
    - Calcular percentis (p50, p95, p99) e taxas (traffic rate, error rate)
    - Retornar timestamps em ISO-8601 e valores numéricos com até 3 casas decimais
    - Retornar `MetricsNotFoundException` (404) quando serviceName não possuir métricas
    - _Requisitos: 5.1, 5.2, 5.3, 5.5_

  - [x] 5.3 Criar `SLOHandler` em `com.mycloud.web.handlers`
    - Estender `HandlerTemplate`, suportar GET em `/api/slos`
    - Delegar ao `DataPlane.getSloEvaluator()` para obter compliance e error budget
    - Manter lista interna de SLOConfigs pré-configuradas (ou receber via construtor)
    - _Requisitos: 5.4_

  - [x] 5.4 Escrever teste de propriedade para Service Discovery agrupado
    - **Property 13: Service Discovery retorna instâncias agrupadas por serviceId**
    - **Valida: Requisitos 4.1, 4.5**

  - [x] 5.5 Escrever teste de propriedade para filtro por serviceId/instanceId
    - **Property 14: Service Discovery filtra corretamente por serviceId e instanceId**
    - **Valida: Requisitos 4.2, 4.3**

  - [x] 5.6 Escrever teste de propriedade para Golden Signals
    - **Property 15: Métricas Golden Signals contêm todos os campos obrigatórios**
    - **Valida: Requisitos 5.2, 5.5**

- [x] 6. Implementar handlers de IAM, Rate Limiting, Locks e Gateway
  - [x] 6.1 Criar `IAMHandler` em `com.mycloud.web.handlers`
    - Estender `HandlerTemplate`, suportar GET em `/api/iam/policies/{policyId}`, `/api/iam/principals/{principalId}/policies` e POST em `/api/iam/evaluate`
    - Delegar ao `DataPlane.getPdp()` e PolicyRepository para consultas e avaliação
    - Parsear body JSON com `JsonParser` para POST, construir `AuthorizationRequest` e retornar decisão (Allow/Deny + justificativa)
    - Retornar `PolicyNotFoundException` ou `PrincipalNotFoundException` (404) quando recurso não existir
    - _Requisitos: 6.1, 6.2, 6.3, 6.4_

  - [x] 6.2 Criar `RateLimitHandler` em `com.mycloud.web.handlers`
    - Estender `HandlerTemplate`, suportar GET em `/api/ratelimit/tiers` e POST em `/api/ratelimit/check`
    - Delegar ao `DataPlane.getRateLimiter()` e receber mapa de TierConfigs via construtor
    - Parsear body JSON com `JsonParser` para POST, construir `RateLimitContext` e retornar resultado (allowed, remaining, resetAt)
    - Retornar `InvalidTierException` (400) quando tier não estiver configurado
    - _Requisitos: 7.1, 7.2, 7.3_

  - [x] 6.3 Criar `LockHandler` em `com.mycloud.web.handlers`
    - Estender `HandlerTemplate`, suportar GET em `/api/locks/{lockKey}`
    - Delegar ao `DataPlane.getLockManager()` e LockRepository para buscar Lease
    - Retornar holder, fencingToken, expiresAt (ISO-8601), createdAt (ISO-8601), isExpired
    - Retornar `LockNotFoundException` (404) quando lockKey não possuir lease ativa
    - _Requisitos: 8.1, 8.2, 8.3_

  - [x] 6.4 Criar `GatewayHandler` em `com.mycloud.web.handlers`
    - Estender `HandlerTemplate`, suportar GET em `/api/gateway/routes` e `/api/gateway/routes/{path}`
    - Delegar ao `DataPlane.getApiGateway()` e RouteConfigRepository para listar rotas
    - Retornar rotas com campos: path, method, targetService, version, headers
    - Retornar `RouteNotFoundException` (404) quando path não possuir rotas configuradas
    - _Requisitos: 9.1, 9.2, 9.3_

  - [x] 6.5 Escrever teste de propriedade para avaliação IAM
    - **Property 16: Avaliação IAM retorna decisão válida**
    - **Valida: Requisitos 6.3**

  - [x] 6.6 Escrever teste de propriedade para rate limit check
    - **Property 17: Rate limit check retorna resultado consistente**
    - **Valida: Requisitos 7.2**

  - [x] 6.7 Escrever teste de propriedade para lock state
    - **Property 18: Lock state contém todos os campos obrigatórios**
    - **Valida: Requisitos 8.1, 8.3**

  - [x] 6.8 Escrever teste de propriedade para gateway routes
    - **Property 19: Gateway routes retorna todas as rotas configuradas**
    - **Valida: Requisitos 9.1**

- [x] 7. Checkpoint — Garantir que todos os handlers do backend estão funcionais
  - Ensure all tests pass, ask the user if questions arise.

- [x] 8. Registrar todos os handlers no DataPlaneHttpServer
  - Registrar ServiceDiscoveryHandler, MetricsHandler, SLOHandler, IAMHandler, RateLimitHandler, LockHandler, GatewayHandler no RouteDispatcher dentro do DataPlaneHttpServer
  - Garantir que cada handler recebe as dependências corretas (DataPlane, repositórios, configs) via construtor
  - Adicionar método `main()` para iniciar o servidor
  - _Requisitos: 1.2, 1.3_

- [x] 9. Implementar frontend React com Cloudscape Design System
  - [x] 9.1 Inicializar projeto React/TypeScript e configurar Cloudscape
    - Criar estrutura do projeto em `webapp/` com `package.json`, `tsconfig.json`
    - Instalar dependências: React, TypeScript, Cloudscape (`@cloudscape-design/components`, `@cloudscape-design/global-styles`)
    - Criar `src/index.tsx` (entry point) e `public/index.html`
    - _Requisitos: 11.1_

  - [x] 9.2 Criar API client e componentes compartilhados
    - Criar `src/api/client.ts` com funções `apiGet()` e `apiPost()` usando fetch
    - Criar `src/components/AppLayout.tsx` com Cloudscape AppLayout + SideNavigation (Dashboard, Services, Metrics, IAM, Rate Limiting, Locks, Gateway)
    - Criar `src/components/ErrorAlert.tsx` (Flashbar para erros de API)
    - Criar `src/components/LoadingSpinner.tsx` (Spinner durante chamadas)
    - _Requisitos: 11.2, 11.10, 11.11_

  - [x] 9.3 Criar `App.tsx` com roteamento e layout principal
    - Configurar React Router com rotas para cada página
    - Integrar AppLayout com SideNavigation
    - _Requisitos: 11.2_

  - [x] 9.4 Criar `DashboardPage.tsx`
    - Exibir cards de resumo com ColumnLayout: quantidade de serviços, status de saúde, total de rotas, alertas de SLO
    - Consumir dados de `/api/health`, `/api/services`, `/api/gateway/routes`, `/api/slos`
    - _Requisitos: 11.3_

  - [x] 9.5 Criar `ServicesPage.tsx`
    - Exibir tabela (Table) com colunas: ServiceId, InstanceId, Host, Port, Version, Status
    - Usar StatusIndicator para HealthStatus (verde=HEALTHY, vermelho=UNHEALTHY, cinza=UNKNOWN)
    - Consumir dados de `/api/services`
    - _Requisitos: 11.4_

  - [x] 9.6 Criar `MetricsPage.tsx`
    - Exibir Golden Signals (latency, traffic, errors, saturation) por serviço
    - Usar Container + KeyValuePairs e seletor de serviço via Select
    - Consumir dados de `/api/metrics` e `/api/metrics/{serviceName}`
    - _Requisitos: 11.5_

  - [x] 9.7 Criar `IAMPage.tsx`
    - Seção de visualização de políticas via ExpandableSection com statements
    - Formulário de avaliação com FormField + Input para PrincipalId, Action, ResourceUrn e Button para submeter
    - Consumir dados de `/api/iam/policies/{policyId}` e POST `/api/iam/evaluate`
    - _Requisitos: 11.6_

  - [x] 9.8 Criar `RateLimitPage.tsx`
    - Exibir tiers em Table e formulário de check com campos AccountId, ServiceName, Endpoint, UserId
    - Consumir dados de `/api/ratelimit/tiers` e POST `/api/ratelimit/check`
    - _Requisitos: 11.7_

  - [x] 9.9 Criar `LocksPage.tsx`
    - Exibir detalhes do lock com KeyValuePairs e StatusIndicator para expiração
    - Consumir dados de `/api/locks/{lockKey}`
    - _Requisitos: 11.8_

  - [x] 9.10 Criar `GatewayPage.tsx`
    - Exibir tabela com colunas Path, Method, TargetService, Version, Headers
    - Consumir dados de `/api/gateway/routes`
    - _Requisitos: 11.9_

- [x] 10. Checkpoint — Garantir que frontend compila e consome API corretamente
  - Ensure all tests pass, ask the user if questions arise.

- [x] 11. Configurar Docker e Docker Compose
  - [x] 11.1 Criar `Dockerfile.backend` (multi-stage)
    - Estágio 1: build com `maven:3.9-eclipse-temurin-17`, compilar projeto Java
    - Estágio 2: runtime com `eclipse-temurin:17-jre`, copiar artefato e expor porta 8080
    - _Requisitos: 12.1, 12.6_

  - [x] 11.2 Criar `Dockerfile.frontend` (multi-stage)
    - Estágio 1: build com `node:18-alpine`, instalar dependências e compilar React
    - Estágio 2: produção com `nginx:alpine`, copiar build e configurar nginx na porta 3000
    - Criar `webapp/nginx.conf` com proxy para API e configuração de SPA
    - _Requisitos: 12.2, 12.7_

  - [x] 11.3 Criar `docker-compose.yml`
    - Definir serviço `dataplane` (backend Java na porta 8080) e `webapp` (frontend React na porta 3000)
    - Configurar rede compartilhada `mycloud-net`
    - Configurar `depends_on` e variável de ambiente `REACT_APP_API_URL`
    - _Requisitos: 12.3, 12.4, 12.5_

- [x] 12. Checkpoint final — Garantir que toda a stack funciona
  - Ensure all tests pass, ask the user if questions arise.

## Notas

- Tasks marcadas com `*` são opcionais e podem ser puladas para um MVP mais rápido
- Cada task referencia requisitos específicos para rastreabilidade
- Checkpoints garantem validação incremental
- Testes de propriedade validam propriedades universais de corretude (jqwik)
- Backend usa Java 17 + Maven, sem dependências externas (exceto jqwik para testes)
- Frontend usa React + TypeScript + Cloudscape Design System
