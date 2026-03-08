# Documento de Requisitos — DataPlane Web Interface

## Introdução

Este documento define os requisitos para a **DataPlane Web Interface**, uma camada de exposição HTTP e um frontend web para o Data Plane do framework My Own AWS. O objetivo é permitir a visualização e interação com todos os componentes do Data Plane (Service Discovery, IAM, Observabilidade, Rate Limiting, Locks, API Gateway, Load Balancer, SLO) via uma interface web moderna.

A solução é composta por:
1. **Servidor HTTP Java** — implementado from scratch usando apenas `com.sun.net.httpserver` (JDK built-in), sem dependências externas, expondo endpoints REST com respostas no estilo JSON da AWS.
2. **Frontend React/TypeScript** — aplicação SPA usando AWS Cloudscape Design System para visualização dos dados do Data Plane.
3. **Docker Compose** — orquestração de dois containers (backend Java + frontend React) para execução local.

A implementação segue os padrões GoF (Facade, Strategy, Template Method, Chain of Responsibility) e princípios de Clean Code.

## Glossário

- **HttpServer**: Servidor HTTP built-in do JDK (`com.sun.net.httpserver.HttpServer`) usado como base para os endpoints REST
- **HttpHandler**: Interface do JDK que processa requisições HTTP individuais, implementada por cada endpoint
- **RouteDispatcher**: Componente central que roteia requisições HTTP para o HttpHandler correto baseado no path e método HTTP
- **JsonSerializer**: Componente responsável por serializar objetos Java em strings JSON no formato AWS-style, implementado from scratch
- **JsonParser**: Componente responsável por parsear strings JSON de request bodies em estruturas de dados Java, implementado from scratch
- **ApiResponse**: Envelope padronizado de resposta HTTP no estilo AWS, contendo campos como `RequestId`, `ResponseMetadata` e payload
- **ApiError**: Envelope padronizado de erro HTTP no estilo AWS, contendo campos como `Error.Code`, `Error.Message` e `RequestId`
- **DataPlaneHttpServer**: Classe principal que inicializa o HttpServer, registra todos os handlers e inicia o Data Plane
- **HandlerTemplate**: Classe abstrata (Template Method) que padroniza o ciclo de vida de processamento de requisições HTTP (parse → validate → execute → serialize)
- **CloudscapeApp**: Aplicação frontend React/TypeScript usando Cloudscape Design System
- **CORS**: Cross-Origin Resource Sharing — headers HTTP que permitem requisições cross-origin do frontend para o backend

---

## Requisitos

### Requisito 1: Servidor HTTP Embarcado (From Scratch)

**User Story:** Como um desenvolvedor, eu quero um servidor HTTP embarcado no Java usando apenas APIs do JDK, para que eu possa expor os dados do Data Plane via REST sem dependências externas.

#### Critérios de Aceitação

1. THE DataPlaneHttpServer SHALL inicializar um HttpServer na porta configurável (padrão 8080) usando exclusivamente `com.sun.net.httpserver.HttpServer` do JDK.
2. WHEN o DataPlaneHttpServer é iniciado, THE DataPlaneHttpServer SHALL inicializar o DataPlane via DataPlaneFactory e registrar todos os HttpHandlers no HttpServer.
3. THE RouteDispatcher SHALL rotear cada requisição HTTP para o HttpHandler correspondente baseado no path e método HTTP da requisição.
4. IF uma requisição é recebida para um path não registrado, THEN THE RouteDispatcher SHALL retornar um ApiError com HTTP status 404 e código `ResourceNotFoundException`.
5. IF uma requisição é recebida com um método HTTP não suportado pelo handler, THEN THE RouteDispatcher SHALL retornar um ApiError com HTTP status 405 e código `MethodNotAllowedException`.
6. THE DataPlaneHttpServer SHALL suportar CORS respondendo a requisições OPTIONS com os headers `Access-Control-Allow-Origin`, `Access-Control-Allow-Methods` e `Access-Control-Allow-Headers`.
7. WHEN o DataPlaneHttpServer recebe um sinal de shutdown, THE DataPlaneHttpServer SHALL encerrar o HttpServer graciosamente aguardando até 5 segundos para requisições em andamento.

---

### Requisito 2: Formato de Resposta AWS-Style

**User Story:** Como um desenvolvedor, eu quero que as respostas da API sigam o formato JSON da AWS, para que eu tenha consistência e familiaridade com o padrão de APIs cloud.

#### Critérios de Aceitação

1. THE ApiResponse SHALL conter os campos `RequestId` (UUID único por requisição), `ResponseMetadata` (objeto com `RequestId` e `HTTPStatusCode`) e o payload específico do recurso.
2. THE ApiError SHALL conter os campos `Error.Code` (string identificadora do erro), `Error.Message` (descrição legível do erro) e `RequestId`.
3. THE JsonSerializer SHALL serializar objetos Java em strings JSON válidas sem uso de bibliotecas externas.
4. THE JsonParser SHALL parsear strings JSON válidas em estruturas Map/List Java sem uso de bibliotecas externas.
5. FOR ALL objetos Java serializáveis, serializar para JSON via JsonSerializer e parsear de volta via JsonParser SHALL produzir estruturas equivalentes ao original (propriedade round-trip).
6. IF uma string JSON com sintaxe inválida é fornecida, THEN THE JsonParser SHALL retornar um erro descritivo indicando a posição e natureza do erro de sintaxe.
7. THE JsonSerializer SHALL formatar datas em ISO-8601 e valores numéricos sem perda de precisão.

---

### Requisito 3: Template Method para Handlers HTTP

**User Story:** Como um desenvolvedor, eu quero um padrão consistente de processamento de requisições HTTP, para que todos os endpoints sigam o mesmo ciclo de vida e reduzam duplicação de código.

#### Critérios de Aceitação

1. THE HandlerTemplate SHALL definir o ciclo de vida de processamento como uma sequência fixa: extrair parâmetros → validar entrada → executar lógica de negócio → serializar resposta.
2. WHEN um HttpHandler concreto estende HandlerTemplate, THE HttpHandler SHALL implementar apenas os métodos abstratos específicos da lógica de negócio, herdando o tratamento de erros e serialização.
3. IF uma exceção não tratada ocorre durante o processamento, THEN THE HandlerTemplate SHALL capturar a exceção, logar o erro e retornar um ApiError com HTTP status 500 e código `InternalServiceError`.
4. IF a validação de entrada falha, THEN THE HandlerTemplate SHALL retornar um ApiError com HTTP status 400 e código `ValidationException`.
5. THE HandlerTemplate SHALL adicionar o header `Content-Type: application/json` e o header `X-Amzn-RequestId` com o UUID da requisição em todas as respostas.

---

### Requisito 4: Endpoints de Service Discovery

**User Story:** Como um operador da cloud, eu quero endpoints HTTP para consultar serviços registrados e suas instâncias, para que eu possa monitorar o estado do Service Discovery via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição GET é recebida em `/api/services`, THE ServiceDiscoveryHandler SHALL retornar a lista de todas as instâncias de serviço registradas no ServiceRegistry, agrupadas por serviceId.
2. WHEN uma requisição GET é recebida em `/api/services/{serviceId}`, THE ServiceDiscoveryHandler SHALL retornar todas as instâncias do serviço especificado com seus metadados (host, port, version, status, metadata).
3. WHEN uma requisição GET é recebida em `/api/services/{serviceId}/instances/{instanceId}`, THE ServiceDiscoveryHandler SHALL retornar os detalhes completos da instância específica.
4. IF o serviceId ou instanceId solicitado não existir, THEN THE ServiceDiscoveryHandler SHALL retornar um ApiError com HTTP status 404 e código `ServiceNotFoundException`.
5. THE ServiceDiscoveryHandler SHALL incluir o campo `HealthStatus` (HEALTHY, UNHEALTHY, UNKNOWN) para cada instância retornada.

---

### Requisito 5: Endpoints de Observabilidade (Métricas e SLOs)

**User Story:** Como um operador da cloud, eu quero endpoints HTTP para consultar métricas Golden Signals e status de SLOs, para que eu possa monitorar a saúde dos serviços via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição GET é recebida em `/api/metrics`, THE MetricsHandler SHALL retornar a lista de todos os serviços com métricas registradas no MetricsCollector.
2. WHEN uma requisição GET é recebida em `/api/metrics/{serviceName}`, THE MetricsHandler SHALL retornar os Golden Signals (latency, traffic, errors, saturation) do serviço especificado com valores de percentil p50, p95 e p99 e taxas calculadas.
3. IF o serviceName solicitado não possuir métricas registradas, THEN THE MetricsHandler SHALL retornar um ApiError com HTTP status 404 e código `MetricsNotFoundException`.
4. WHEN uma requisição GET é recebida em `/api/slos`, THE SLOHandler SHALL retornar a lista de todas as configurações de SLO registradas no SLOEvaluator com seu status de compliance atual.
5. THE MetricsHandler SHALL retornar timestamps em formato ISO-8601 e valores numéricos com precisão de até 3 casas decimais.

---

### Requisito 6: Endpoints de IAM (Policies e Principals)

**User Story:** Como um administrador de segurança, eu quero endpoints HTTP para consultar políticas IAM e principals, para que eu possa auditar permissões via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição GET é recebida em `/api/iam/policies/{policyId}`, THE IAMHandler SHALL retornar a política especificada com seus statements (Effect, Actions, Resources, Conditions).
2. WHEN uma requisição GET é recebida em `/api/iam/principals/{principalId}/policies`, THE IAMHandler SHALL retornar todas as políticas associadas ao principal especificado (diretas e via roles).
3. WHEN uma requisição POST é recebida em `/api/iam/evaluate` com body contendo `PrincipalId`, `Action` e `ResourceUrn`, THE IAMHandler SHALL avaliar a decisão de autorização via PDP e retornar o resultado (Allow ou Deny) com a justificativa.
4. IF o policyId ou principalId solicitado não existir, THEN THE IAMHandler SHALL retornar um ApiError com HTTP status 404 e código `PolicyNotFoundException` ou `PrincipalNotFoundException`.

---

### Requisito 7: Endpoints de Rate Limiting

**User Story:** Como um operador da cloud, eu quero endpoints HTTP para consultar o estado do rate limiting, para que eu possa monitorar o consumo de cotas via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição GET é recebida em `/api/ratelimit/tiers`, THE RateLimitHandler SHALL retornar a configuração de todos os tiers (free, standard, premium) com seus limites por nível (global, service, endpoint, user).
2. WHEN uma requisição POST é recebida em `/api/ratelimit/check` com body contendo `AccountId`, `ServiceName`, `Endpoint` e `UserId`, THE RateLimitHandler SHALL verificar o estado atual do rate limiting e retornar se a requisição seria permitida ou bloqueada, com tokens restantes.
3. IF o tier da account não estiver configurado, THEN THE RateLimitHandler SHALL retornar um ApiError com HTTP status 400 e código `InvalidTierException`.

---

### Requisito 8: Endpoints de Distributed Locks

**User Story:** Como um operador da cloud, eu quero endpoints HTTP para consultar o estado dos locks distribuídos, para que eu possa monitorar contenção de recursos via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição GET é recebida em `/api/locks/{lockKey}`, THE LockHandler SHALL retornar o estado atual do lock especificado (holder, fencingToken, expiresAt, createdAt, isExpired).
2. IF o lockKey solicitado não possuir lease ativa, THEN THE LockHandler SHALL retornar um ApiError com HTTP status 404 e código `LockNotFoundException`.
3. THE LockHandler SHALL retornar timestamps (expiresAt, createdAt) em formato ISO-8601.

---

### Requisito 9: Endpoints de API Gateway (Rotas)

**User Story:** Como um operador da cloud, eu quero endpoints HTTP para consultar as rotas configuradas no API Gateway, para que eu possa visualizar o roteamento de requisições via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição GET é recebida em `/api/gateway/routes`, THE GatewayHandler SHALL retornar todas as rotas configuradas no RouteTable com seus campos (path, method, targetService, version, headers).
2. WHEN uma requisição GET é recebida em `/api/gateway/routes/{path}`, THE GatewayHandler SHALL retornar todas as configurações de método para o path especificado.
3. IF o path solicitado não possuir rotas configuradas, THEN THE GatewayHandler SHALL retornar um ApiError com HTTP status 404 e código `RouteNotFoundException`.

---

### Requisito 10: Endpoint de Health Check e Status do DataPlane

**User Story:** Como um operador da cloud, eu quero um endpoint de health check que retorne o status geral do Data Plane, para que eu possa verificar se todos os componentes estão operacionais.

#### Critérios de Aceitação

1. WHEN uma requisição GET é recebida em `/api/health`, THE HealthHandler SHALL retornar o status de cada componente do DataPlane (ServiceRegistry, LockManager, MetricsCollector, AuthenticationService, PDP, RateLimiter, LoadBalancer, APIGateway, SLOEvaluator, InterServiceAuthenticator).
2. THE HealthHandler SHALL retornar HTTP status 200 com status `HEALTHY` quando todos os componentes estiverem inicializados, e HTTP status 503 com status `DEGRADED` quando algum componente for null.
3. THE HealthHandler SHALL incluir o campo `Timestamp` em formato ISO-8601 e o campo `Version` com a versão do framework.

---

### Requisito 11: Frontend React com Cloudscape Design System

**User Story:** Como um operador da cloud, eu quero uma interface web moderna usando Cloudscape (tema AWS), para que eu possa visualizar e interagir com os dados do Data Plane de forma intuitiva.

#### Critérios de Aceitação

1. THE CloudscapeApp SHALL ser uma aplicação React com TypeScript usando Cloudscape Design System como biblioteca de componentes visuais.
2. THE CloudscapeApp SHALL exibir um layout com navegação lateral (SideNavigation) contendo links para cada seção: Dashboard, Services, Metrics, IAM, Rate Limiting, Locks, Gateway.
3. THE CloudscapeApp SHALL exibir uma página Dashboard com cards de resumo mostrando a quantidade de serviços registrados, status de saúde geral, total de rotas e alertas de SLO.
4. THE CloudscapeApp SHALL exibir a página Services com uma tabela (Table) listando todas as instâncias de serviço com colunas: ServiceId, InstanceId, Host, Port, Version, Status.
5. THE CloudscapeApp SHALL exibir a página Metrics com gráficos ou indicadores visuais dos Golden Signals (latency, traffic, errors, saturation) por serviço.
6. THE CloudscapeApp SHALL exibir a página IAM com visualização de políticas e formulário para testar avaliação de autorização (Principal, Action, Resource).
7. THE CloudscapeApp SHALL exibir a página Rate Limiting com a configuração de tiers e formulário para verificar estado de rate limiting.
8. THE CloudscapeApp SHALL exibir a página Locks com detalhes de locks ativos e seu estado de expiração.
9. THE CloudscapeApp SHALL exibir a página Gateway com tabela de rotas configuradas.
10. THE CloudscapeApp SHALL consumir dados exclusivamente via chamadas HTTP (fetch) aos endpoints do backend Java.
11. THE CloudscapeApp SHALL exibir estados de loading (Spinner) durante chamadas à API e estados de erro (Alert/Flashbar) quando a API retornar erros.

---

### Requisito 12: Containerização e Docker Compose

**User Story:** Como um desenvolvedor, eu quero um docker-compose que suba o backend Java e o frontend React em containers separados, para que eu possa rodar toda a stack localmente com um único comando.

#### Critérios de Aceitação

1. THE Dockerfile do backend SHALL compilar o projeto Java com Maven e gerar uma imagem baseada em JDK 17 que executa o DataPlaneHttpServer na porta 8080.
2. THE Dockerfile do frontend SHALL compilar a aplicação React e servir os arquivos estáticos via servidor HTTP leve (nginx ou serve) na porta 3000.
3. THE docker-compose.yml SHALL definir dois serviços: `dataplane` (backend Java na porta 8080) e `webapp` (frontend React na porta 3000).
4. THE docker-compose.yml SHALL configurar uma rede compartilhada entre os dois containers para comunicação interna.
5. WHEN o comando `docker-compose up` é executado, THE docker-compose SHALL iniciar ambos os containers e a aplicação SHALL estar acessível em `http://localhost:3000`.
6. THE Dockerfile do backend SHALL utilizar multi-stage build para minimizar o tamanho da imagem final.
7. THE Dockerfile do frontend SHALL utilizar multi-stage build com estágio de build (node) e estágio de produção (nginx).

---

### Requisito 13: Serialização/Deserialização JSON From Scratch

**User Story:** Como um desenvolvedor, eu quero um serializador e parser JSON implementados from scratch, para que o backend não dependa de bibliotecas externas como Jackson ou Gson.

#### Critérios de Aceitação

1. THE JsonSerializer SHALL serializar tipos primitivos Java (String, int, long, double, boolean, null) em seus equivalentes JSON.
2. THE JsonSerializer SHALL serializar coleções Java (List, Set, Collection) em arrays JSON.
3. THE JsonSerializer SHALL serializar Maps Java (Map<String, ?>) em objetos JSON.
4. THE JsonSerializer SHALL serializar objetos Java (via reflexão de getters ou records) em objetos JSON com nomes de campo em PascalCase (estilo AWS).
5. THE JsonParser SHALL parsear objetos JSON em `Map<String, Object>`.
6. THE JsonParser SHALL parsear arrays JSON em `List<Object>`.
7. THE JsonParser SHALL parsear strings JSON com escape sequences (`\"`, `\\`, `\/`, `\n`, `\t`, `\r`, `\b`, `\f`, `\uXXXX`) corretamente.
8. FOR ALL objetos Map<String, Object> contendo tipos suportados, serializar via JsonSerializer e parsear via JsonParser SHALL produzir Maps equivalentes ao original (propriedade round-trip).
9. IF uma string JSON contém sintaxe inválida, THEN THE JsonParser SHALL lançar uma exceção com mensagem indicando a posição (linha e coluna) e o caractere inesperado.
10. THE JsonSerializer SHALL produzir JSON formatado (pretty-print) quando solicitado, e JSON compacto (sem espaços extras) por padrão.
