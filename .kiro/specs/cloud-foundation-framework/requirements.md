# Documento de Requisitos — My Own AWS: Cloud Foundation Framework

## Introdução

Este documento define os requisitos para o **My Own AWS**, um framework de fundação de infraestrutura cloud distribuída implementado em Java puro (sem dependências externas). O projeto constitui o "kernel" da cloud, fornecendo abstrações, primitivas de sistemas distribuídos e mecanismos de controle centralizados.

O sistema é composto por um **Data Plane Centralizado** responsável por SSO, IAM, Rate Limiting, Service Discovery, Distributed Lock, Load Balancer, API Gateway e Observabilidade. Todos os serviços se auto-registram no Service Discovery e estendem uma classe base (`BaseCloudService`).

A implementação utiliza exclusivamente padrões de projeto GoF (Gang of Four) e a biblioteca padrão do Java.

## Glossário

- **CloudResource**: Classe base abstrata que representa qualquer recurso gerenciado na cloud (instâncias, buckets, filas, etc.)
- **URN**: Uniform Resource Name — identificador único de recurso no formato `urn:mycloud:<org>:<account>:<resource-type>:<resource-id>`
- **Organization**: Entidade raiz da hierarquia de identidade, agrupa múltiplas Accounts
- **Account**: Unidade de isolamento lógico dentro de uma Organization, contém Users, ServicePrincipals e Resources
- **User**: Identidade humana autenticada vinculada a uma Account
- **ServicePrincipal**: Identidade de máquina/serviço vinculada a uma Account, usada para comunicação machine-to-machine
- **Principal**: Termo genérico para User ou ServicePrincipal — qualquer entidade que pode ser autenticada e autorizada
- **Policy**: Documento que define permissões (Allow/Deny) para um Principal sobre Actions em Resources
- **PEP (Policy Enforcement Point)**: Componente leve em cada serviço que intercepta requisições e consulta o PDP
- **PDP (Policy Decision Point)**: Componente centralizado que avalia políticas e retorna decisões de autorização
- **VectorClock**: Estrutura de dados que rastreia a ordenação causal parcial de eventos em um sistema distribuído
- **TokenBucket**: Algoritmo de rate limiting que permite rajadas controladas de tráfego
- **LeakyBucket**: Algoritmo de rate limiting que processa requisições a uma taxa constante
- **ServiceRegistry**: Registro central de instâncias de serviço ativas e seus metadados
- **Lease**: Lock temporário com expiração automática, renovável via heartbeat
- **FencingToken**: Token monotonicamente crescente que previne operações de clientes "zumbis" após expiração de lock
- **CircuitBreaker**: Padrão que previne falhas em cascata ao interromper chamadas para serviços degradados
- **JWT (JSON Web Token)**: Token auto-contido e assinado digitalmente para sessões stateless
- **JWKS (JSON Web Key Set)**: Conjunto de chaves públicas para verificação de assinaturas JWT
- **SLO (Service Level Objective)**: Meta quantitativa de qualidade de serviço (ex: latência p95 < 10ms)
- **ErrorBudget**: Margem de erro permitida derivada do SLO (ex: 0.1% de erros em 30 dias)
- **GoldenSignals**: Quatro sinais fundamentais de monitoramento — Latência, Tráfego, Erros, Saturação
- **DataPlane**: Componente centralizado que processa requisições em tempo real (autenticação, autorização, rate limiting, roteamento)
- **ControlPlane**: Componente administrativo para configuração e gerenciamento de políticas, rotas e serviços
- **BaseCloudService**: Classe abstrata que todos os serviços devem estender, fornecendo auto-registro, health check e lifecycle hooks
- **Quorum**: Estratégia de consenso onde a maioria dos nós deve concordar para confirmar uma operação
- **PrimaryBackup**: Estratégia de replicação onde um nó primário processa escritas e replicas recebem cópias
- **StateMachine**: Máquina de estados finita que governa o ciclo de vida de recursos (PROVISIONING → ACTIVE → DELETING → FAILED)
- **mTLS**: Mutual TLS — autenticação bidirecional entre serviços via certificados
- **GoF**: Gang of Four — conjunto de 23 padrões de projeto clássicos de software orientado a objetos

---

## Requisitos

### Requisito 1: Modelo de Identidade e Hierarquia de Recursos

**User Story:** Como um operador da cloud, eu quero uma hierarquia clara de identidade e recursos (Organization → Account → Principal → Resource), para que eu possa organizar, isolar e identificar univocamente cada entidade no sistema.

#### Critérios de Aceitação

1. THE CloudResource SHALL possuir um identificador URN único no formato `urn:mycloud:<org-id>:<account-id>:<resource-type>:<resource-id>`.
2. THE CloudResource SHALL manter referências imutáveis para a Organization e Account proprietárias.
3. WHEN uma Organization é criada, THE IdentityService SHALL atribuir um identificador único à Organization e registrá-la no ServiceRegistry.
4. WHEN uma Account é criada dentro de uma Organization, THE IdentityService SHALL vincular a Account à Organization pai e atribuir um identificador único à Account.
5. WHEN um User é criado dentro de uma Account, THE IdentityService SHALL vincular o User à Account pai e gerar credenciais iniciais.
6. WHEN um ServicePrincipal é criado dentro de uma Account, THE IdentityService SHALL vincular o ServicePrincipal à Account pai e gerar um par de credenciais client_id/client_secret.
7. THE URNParser SHALL converter uma string URN válida em um objeto URN estruturado com campos org-id, account-id, resource-type e resource-id.
8. THE URNFormatter SHALL formatar um objeto URN estruturado de volta para a representação string no formato canônico.
9. FOR ALL objetos URN válidos, parsear a string formatada e comparar com o objeto original SHALL produzir objetos equivalentes (propriedade round-trip).
10. IF um URN com formato inválido é fornecido, THEN THE URNParser SHALL retornar um erro descritivo indicando a posição e natureza da violação de formato.
11. THE IdentityService SHALL impedir a criação de duas entidades com o mesmo identificador dentro do mesmo escopo (Organization, Account ou Resource).

---

### Requisito 2: Motor de Políticas IAM (Identity and Access Management)

**User Story:** Como um administrador de segurança, eu quero um motor de políticas que avalie permissões baseado em papéis (RBAC) e atributos (ABAC), para que eu possa controlar o acesso granular de Principals a Actions em Resources.

#### Critérios de Aceitação

1. THE PDP SHALL avaliar uma requisição de autorização composta por (Principal, Action, Resource) e retornar uma decisão Allow ou Deny.
2. WHEN uma Policy contém uma regra Deny explícita para a combinação (Principal, Action, Resource), THE PDP SHALL retornar Deny independentemente de regras Allow existentes (Deny prevalece sobre Allow).
3. WHEN nenhuma Policy concede Allow explícito para a combinação (Principal, Action, Resource), THE PDP SHALL retornar Deny (deny-by-default).
4. THE PDP SHALL suportar avaliação de políticas baseadas em papéis (RBAC), onde um Role agrega um conjunto de permissões e é atribuído a Principals.
5. THE PDP SHALL suportar avaliação de políticas baseadas em atributos (ABAC), onde condições dinâmicas (tags do recurso, horário, IP de origem) são avaliadas em tempo de decisão.
6. WHEN um Principal possui múltiplos Roles, THE PDP SHALL computar a união de todas as permissões dos Roles atribuídos antes de avaliar a decisão.
7. THE PEP SHALL interceptar cada requisição de serviço e consultar o PDP antes de permitir a execução da ação.
8. WHILE o PDP estiver indisponível, THE PEP SHALL negar todas as requisições e retornar um erro de serviço indisponível (fail-closed).
9. THE PolicySerializer SHALL serializar um objeto Policy em formato JSON válido.
10. THE PolicyParser SHALL parsear uma string JSON válida em um objeto Policy estruturado.
11. FOR ALL objetos Policy válidos, serializar para JSON e parsear de volta SHALL produzir objetos Policy equivalentes ao original (propriedade round-trip).
12. IF uma Policy com sintaxe JSON inválida é fornecida, THEN THE PolicyParser SHALL retornar um erro descritivo indicando a posição e natureza do erro de sintaxe.

---

### Requisito 3: SSO e Autenticação (Single Sign-On)

**User Story:** Como um usuário da cloud, eu quero autenticar uma única vez e acessar múltiplos serviços sem re-autenticação, para que eu tenha uma experiência fluida e segura.

#### Critérios de Aceitação

1. WHEN um User fornece credenciais válidas, THE AuthenticationService SHALL emitir um JWT access_token assinado digitalmente contendo claims de identidade (sub, org_id, account_id, roles) e um refresh_token.
2. WHEN um ServicePrincipal fornece client_id e client_secret válidos via fluxo Client Credentials, THE AuthenticationService SHALL emitir um JWT access_token com claims de identidade do ServicePrincipal.
3. THE AuthenticationService SHALL assinar JWTs usando algoritmo HMAC-SHA256 com chave simétrica gerenciada internamente.
4. WHEN um JWT access_token é apresentado a qualquer serviço, THE TokenValidator SHALL verificar a assinatura, a expiração (claim exp) e o emissor (claim iss) antes de aceitar o token.
5. IF um JWT access_token expirado é apresentado, THEN THE TokenValidator SHALL rejeitar o token e retornar erro de token expirado.
6. IF um JWT access_token com assinatura inválida é apresentado, THEN THE TokenValidator SHALL rejeitar o token e retornar erro de assinatura inválida.
7. WHEN um refresh_token válido é apresentado, THE AuthenticationService SHALL emitir um novo access_token sem exigir re-autenticação.
8. IF um refresh_token expirado ou revogado é apresentado, THEN THE AuthenticationService SHALL rejeitar a renovação e exigir re-autenticação completa.
9. THE AuthenticationService SHALL manter uma blacklist de tokens revogados consultável em O(1) via estrutura hash.
10. WHEN um token é revogado, THE AuthenticationService SHALL adicionar o token à blacklist e rejeitar usos subsequentes do token revogado.
11. THE JWTSerializer SHALL codificar um objeto JWT (header, payload, signature) em formato Base64URL com separadores de ponto.
12. THE JWTParser SHALL decodificar uma string JWT Base64URL válida em um objeto JWT estruturado.
13. FOR ALL objetos JWT válidos, codificar para string e decodificar de volta SHALL produzir objetos JWT equivalentes ao original (propriedade round-trip).
14. THE AuthenticationService SHALL publicar as chaves públicas de verificação via endpoint JWKS para permitir validação distribuída de tokens.

---

### Requisito 4: Rate Limiting Multi-nível

**User Story:** Como um operador da cloud, eu quero limitar a taxa de requisições em múltiplos níveis (global, por account, por user, por serviço), para que eu possa garantir fairness entre tenants e proteger o sistema contra sobrecarga.

#### Critérios de Aceitação

1. THE RateLimiter SHALL suportar o algoritmo Token Bucket, permitindo rajadas controladas até o limite do bucket e reposição a uma taxa configurável.
2. THE RateLimiter SHALL suportar o algoritmo Leaky Bucket, processando requisições a uma taxa constante configurável.
3. THE RateLimiter SHALL avaliar limites em quatro níveis hierárquicos na ordem: global → per-account → per-user → per-service, aplicando o limite mais restritivo.
4. WHEN uma requisição excede o limite de taxa em qualquer nível, THE RateLimiter SHALL rejeitar a requisição com código HTTP 429 (Too Many Requests).
5. WHEN uma requisição é rejeitada por rate limiting, THE RateLimiter SHALL incluir headers de resposta indicando o limite total (X-RateLimit-Limit), requisições restantes (X-RateLimit-Remaining) e tempo até reset (X-RateLimit-Reset).
6. THE RateLimiter SHALL manter o estado de contadores em um cache distribuído compartilhado entre instâncias do DataPlane.
7. WHEN o cache distribuído estiver indisponível, THE RateLimiter SHALL operar em modo fail-open, permitindo requisições e registrando um alerta de degradação.
8. THE RateLimiter SHALL suportar configuração de limites diferenciados por tier de Account (ex: free, standard, premium) com quotas proporcionais.
9. WHEN um Token Bucket é inicializado com capacidade C e taxa de reposição R, THE TokenBucket SHALL conter exatamente C tokens disponíveis.
10. WHEN N tokens são consumidos de um Token Bucket com capacidade C, THE TokenBucket SHALL conter exatamente (C - N) tokens, limitado ao mínimo de zero.
11. WHEN um Token Bucket com tokens abaixo da capacidade C aguarda T unidades de tempo, THE TokenBucket SHALL repor min(R * T, C - tokens_atuais) tokens, sem exceder a capacidade C.

---

### Requisito 5: Service Discovery e Auto-Registro

**User Story:** Como um desenvolvedor de serviços, eu quero que meus serviços se registrem automaticamente no Service Discovery ao iniciar e sejam removidos ao parar, para que o roteamento de requisições seja sempre atualizado.

#### Critérios de Aceitação

1. WHEN um serviço que estende BaseCloudService é iniciado, THE BaseCloudService SHALL registrar automaticamente a instância no ServiceRegistry com metadados (endereço, porta, versão, health endpoint).
2. WHILE um serviço está ativo, THE BaseCloudService SHALL enviar heartbeats periódicos ao ServiceRegistry em intervalo configurável.
3. IF o ServiceRegistry não recebe heartbeat de uma instância por um período superior ao timeout configurado, THEN THE ServiceRegistry SHALL marcar a instância como unhealthy e removê-la do pool de instâncias ativas.
4. WHEN um serviço que estende BaseCloudService é encerrado graciosamente, THE BaseCloudService SHALL enviar uma requisição de deregistro ao ServiceRegistry.
5. THE ServiceRegistry SHALL manter um catálogo de todas as instâncias ativas, consultável por nome de serviço, tags e status de saúde.
6. WHEN um cliente consulta o ServiceRegistry por um nome de serviço, THE ServiceRegistry SHALL retornar a lista de instâncias ativas e saudáveis daquele serviço.
7. THE ServiceRegistry SHALL suportar descoberta client-side, onde o cliente recebe a lista de instâncias e aplica balanceamento local.
8. THE ServiceRegistry SHALL suportar descoberta server-side, onde o LoadBalancer consulta o registro e roteia a requisição.
9. THE HealthChecker SHALL executar probes ativos (HTTP GET no endpoint /healthz) em instâncias registradas em intervalo configurável.
10. IF uma instância falha em N probes de saúde consecutivos, THEN THE HealthChecker SHALL notificar o ServiceRegistry para remover a instância do pool ativo.
11. THE ServiceRegistry SHALL emitir eventos de mudança de topologia (instância registrada, removida, status alterado) para observadores registrados via padrão Observer.

---

### Requisito 6: Distributed Lock (Locks Distribuídos)

**User Story:** Como um desenvolvedor de serviços distribuídos, eu quero adquirir locks distribuídos com leases e fencing tokens, para que eu possa coordenar acesso exclusivo a recursos compartilhados sem risco de operações concorrentes conflitantes.

#### Critérios de Aceitação

1. WHEN um serviço solicita um lock para uma chave específica, THE LockManager SHALL conceder o lock se a chave não estiver bloqueada, retornando um Lease com tempo de expiração e um FencingToken monotonicamente crescente.
2. WHEN um serviço solicita um lock para uma chave já bloqueada por outro serviço, THE LockManager SHALL rejeitar a solicitação e retornar informação de que o lock está ocupado.
3. WHILE um Lease está ativo, THE LockManager SHALL permitir que o detentor do lock renove o Lease via heartbeat antes da expiração.
4. IF um Lease expira sem renovação, THEN THE LockManager SHALL liberar automaticamente o lock e tornar a chave disponível para outros solicitantes.
5. THE LockManager SHALL gerar FencingTokens monotonicamente crescentes, garantindo que cada novo lock para a mesma chave receba um token com valor superior ao anterior.
6. WHEN uma operação protegida por lock é executada, THE LockManager SHALL validar que o FencingToken apresentado é igual ou superior ao último token emitido para aquela chave, rejeitando operações com tokens obsoletos.
7. THE LockManager SHALL suportar granularidade de lock por chave individual, permitindo locks independentes para recursos distintos sem contenção desnecessária.
8. IF o LockManager detecta que o detentor de um lock não renovou o Lease e o Lease expirou, THEN THE LockManager SHALL incrementar o FencingToken antes de conceder o lock a um novo solicitante.

---

### Requisito 7: Load Balancer

**User Story:** Como um operador da cloud, eu quero um load balancer que distribua requisições entre instâncias saudáveis usando múltiplos algoritmos, para que eu possa garantir alta disponibilidade e distribuição justa de carga.

#### Critérios de Aceitação

1. THE LoadBalancer SHALL suportar o algoritmo Round Robin, distribuindo requisições sequencialmente entre instâncias ativas.
2. THE LoadBalancer SHALL suportar o algoritmo Weighted Round Robin, distribuindo requisições proporcionalmente aos pesos configurados de cada instância.
3. THE LoadBalancer SHALL suportar o algoritmo Least Connections, direcionando requisições para a instância com menor número de conexões ativas.
4. THE LoadBalancer SHALL suportar o algoritmo Consistent Hashing, direcionando requisições com a mesma chave de hash para a mesma instância, minimizando redistribuição quando instâncias são adicionadas ou removidas.
5. WHEN o LoadBalancer recebe uma requisição, THE LoadBalancer SHALL consultar o ServiceRegistry para obter a lista de instâncias saudáveis do serviço de destino.
6. IF nenhuma instância saudável está disponível para o serviço de destino, THEN THE LoadBalancer SHALL retornar erro HTTP 503 (Service Unavailable).
7. THE LoadBalancer SHALL integrar um CircuitBreaker por instância de destino, monitorando taxa de erros e latência.
8. WHEN o CircuitBreaker de uma instância atinge o limiar de falhas configurado, THE LoadBalancer SHALL remover temporariamente a instância do pool de roteamento (estado OPEN do CircuitBreaker).
9. WHEN o CircuitBreaker está no estado OPEN e o tempo de recuperação configurado expira, THE LoadBalancer SHALL transicionar o CircuitBreaker para estado HALF-OPEN e enviar uma requisição de teste à instância.
10. WHEN uma requisição de teste no estado HALF-OPEN é bem-sucedida, THE LoadBalancer SHALL transicionar o CircuitBreaker para estado CLOSED e reincluir a instância no pool de roteamento.
11. IF uma requisição de teste no estado HALF-OPEN falha, THEN THE LoadBalancer SHALL retornar o CircuitBreaker ao estado OPEN e reiniciar o timer de recuperação.

---

### Requisito 8: API Gateway

**User Story:** Como um desenvolvedor de aplicações, eu quero um ponto de entrada único (API Gateway) que centralize roteamento, autenticação, rate limiting e circuit breaking, para que eu possa expor serviços de forma segura e consistente.

#### Critérios de Aceitação

1. THE APIGateway SHALL atuar como ponto de entrada único para todas as requisições externas ao sistema.
2. WHEN uma requisição é recebida, THE APIGateway SHALL rotear a requisição para o serviço de destino baseado no path da URL, método HTTP e headers configurados na tabela de rotas.
3. WHEN uma requisição é recebida, THE APIGateway SHALL delegar a validação do JWT access_token ao TokenValidator antes de encaminhar a requisição ao serviço de destino.
4. IF a validação do JWT falha, THEN THE APIGateway SHALL rejeitar a requisição com código HTTP 401 (Unauthorized) sem encaminhá-la ao serviço de destino.
5. WHEN uma requisição é autenticada com sucesso, THE APIGateway SHALL delegar a verificação de autorização ao PEP/PDP antes de encaminhar a requisição.
6. IF a verificação de autorização retorna Deny, THEN THE APIGateway SHALL rejeitar a requisição com código HTTP 403 (Forbidden).
7. WHEN uma requisição é autenticada e autorizada, THE APIGateway SHALL delegar a verificação de rate limiting ao RateLimiter antes de encaminhar a requisição.
8. WHEN uma requisição passa por todas as verificações (autenticação, autorização, rate limiting), THE APIGateway SHALL encaminhar a requisição ao LoadBalancer para roteamento ao serviço de destino.
9. THE APIGateway SHALL suportar versionamento de API via prefixo de path (ex: /v1/, /v2/) mapeando versões diferentes para serviços ou configurações distintas.
10. THE RouteConfigParser SHALL parsear uma configuração de rotas em formato JSON em uma tabela de rotas estruturada.
11. THE RouteConfigSerializer SHALL serializar uma tabela de rotas estruturada em formato JSON válido.
12. FOR ALL tabelas de rotas válidas, serializar para JSON e parsear de volta SHALL produzir tabelas de rotas equivalentes ao original (propriedade round-trip).
13. IF uma configuração de rotas com formato inválido é fornecida, THEN THE RouteConfigParser SHALL retornar um erro descritivo indicando a rota e o campo com problema.

---

### Requisito 9: Máquina de Estados do Ciclo de Vida de Recursos

**User Story:** Como um operador da cloud, eu quero que cada recurso siga um ciclo de vida bem definido com transições de estado controladas e eventos emitidos, para que eu possa rastrear e reagir a mudanças de estado de forma confiável.

#### Critérios de Aceitação

1. THE StateMachine SHALL definir os estados válidos de um CloudResource como: PROVISIONING, ACTIVE, DELETING e FAILED.
2. THE StateMachine SHALL permitir apenas as seguintes transições de estado: PROVISIONING → ACTIVE, PROVISIONING → FAILED, ACTIVE → DELETING, ACTIVE → FAILED, DELETING → FAILED.
3. WHEN uma transição de estado válida é solicitada, THE StateMachine SHALL atualizar o estado do CloudResource e emitir um evento de transição contendo (resource_urn, estado_anterior, estado_novo, timestamp).
4. IF uma transição de estado inválida é solicitada, THEN THE StateMachine SHALL rejeitar a transição e retornar um erro indicando o estado atual e a transição inválida tentada.
5. WHEN um CloudResource é criado, THE StateMachine SHALL inicializar o recurso no estado PROVISIONING.
6. THE StateMachine SHALL manter um histórico ordenado de todas as transições de estado de cada CloudResource.
7. FOR ALL sequências de transições válidas aplicadas a um CloudResource, o estado final do recurso SHALL ser determinístico e consistente com a última transição aplicada.
8. THE StateMachine SHALL notificar observadores registrados (via padrão Observer) sobre cada transição de estado bem-sucedida.

---

### Requisito 10: Vector Clocks e Consistência Causal

**User Story:** Como um desenvolvedor de serviços distribuídos, eu quero rastrear a ordenação causal de eventos usando Vector Clocks, para que eu possa detectar conflitos e garantir consistência eventual forte nos metadados de recursos.

#### Critérios de Aceitação

1. THE VectorClock SHALL manter um mapa de contadores lógicos indexados por identificador de nó, onde cada contador representa o número de eventos observados naquele nó.
2. WHEN um evento local ocorre em um nó, THE VectorClock SHALL incrementar o contador do nó local em exatamente 1.
3. WHEN um nó envia uma mensagem, THE VectorClock SHALL anexar uma cópia do VectorClock atual do nó remetente à mensagem.
4. WHEN um nó recebe uma mensagem com um VectorClock anexado, THE VectorClock SHALL atualizar cada entrada do clock local para o máximo entre o valor local e o valor recebido, e então incrementar o contador do nó local em 1.
5. THE VectorClock SHALL determinar a relação causal entre dois eventos: happened-before (a < b), happened-after (a > b) ou concurrent (a || b).
6. WHEN dois eventos são determinados como concurrent pelo VectorClock, THE ConflictDetector SHALL sinalizar um conflito para resolução.
7. THE VectorClockSerializer SHALL serializar um VectorClock em formato JSON (mapa de node_id → counter).
8. THE VectorClockParser SHALL parsear uma string JSON válida em um objeto VectorClock.
9. FOR ALL objetos VectorClock válidos, serializar para JSON e parsear de volta SHALL produzir objetos VectorClock equivalentes ao original (propriedade round-trip).
10. FOR ALL pares de VectorClocks (a, b), se a happened-before b e b happened-before c, THEN a SHALL ser determinado como happened-before c (transitividade).
11. FOR ALL VectorClocks a, a operação merge(a, a) SHALL produzir um VectorClock equivalente a a (idempotência do merge).

---

### Requisito 11: Replicação e Consenso

**User Story:** Como um operador da cloud, eu quero abstrações de replicação e consenso configuráveis (Quorum ou Primary-Backup), para que eu possa garantir durabilidade e disponibilidade dos dados distribuídos.

#### Critérios de Aceitação

1. THE ReplicationManager SHALL suportar a estratégia Quorum, onde uma operação de escrita é confirmada quando a maioria (⌊N/2⌋ + 1) dos nós de um grupo de N réplicas confirma a escrita.
2. THE ReplicationManager SHALL suportar a estratégia Primary-Backup, onde o nó primário processa todas as escritas e replica assincronamente para os nós de backup.
3. WHEN a estratégia Quorum é configurada e uma escrita é submetida, THE ReplicationManager SHALL aguardar confirmação de pelo menos ⌊N/2⌋ + 1 réplicas antes de confirmar a escrita ao cliente.
4. IF a estratégia Quorum é configurada e o número de confirmações recebidas é inferior a ⌊N/2⌋ + 1 dentro do timeout configurado, THEN THE ReplicationManager SHALL retornar erro de escrita ao cliente.
5. WHEN a estratégia Primary-Backup é configurada e o nó primário falha, THE ReplicationManager SHALL eleger um novo primário entre os nós de backup disponíveis.
6. THE ReplicationManager SHALL ser configurável via padrão Strategy, permitindo trocar a estratégia de replicação sem alterar o código dos serviços consumidores.
7. FOR ALL operações de escrita confirmadas com sucesso na estratégia Quorum, uma leitura subsequente com quorum de leitura (⌊N/2⌋ + 1) SHALL retornar o valor escrito ou um valor mais recente.

---

### Requisito 12: Métricas e Observabilidade

**User Story:** Como um operador da cloud, eu quero coletar e consultar métricas baseadas nos Four Golden Signals (Latência, Tráfego, Erros, Saturação) com suporte a SLOs, para que eu possa monitorar a saúde do sistema e tomar decisões operacionais informadas.

#### Critérios de Aceitação

1. THE MetricsCollector SHALL coletar métricas de Latência (tempo de resposta por requisição) para cada serviço registrado.
2. THE MetricsCollector SHALL coletar métricas de Tráfego (número de requisições por segundo) para cada serviço registrado.
3. THE MetricsCollector SHALL coletar métricas de Erros (taxa de respostas com código HTTP >= 400) para cada serviço registrado.
4. THE MetricsCollector SHALL coletar métricas de Saturação (utilização de recursos: threads ativas, memória heap, conexões abertas) para cada serviço registrado.
5. THE MetricsCollector SHALL armazenar métricas em séries temporais com resolução mínima de 1 segundo.
6. THE SLOEvaluator SHALL calcular o cumprimento de SLOs configurados (ex: latência p95 < 10ms) com base nas métricas coletadas em janelas de tempo configuráveis.
7. THE SLOEvaluator SHALL calcular o ErrorBudget restante como a diferença entre o objetivo do SLO e a taxa de violação observada na janela de tempo.
8. WHEN o ErrorBudget de um SLO atinge zero, THE SLOEvaluator SHALL emitir um alerta de esgotamento de budget para observadores registrados.
9. THE MetricsCollector SHALL expor métricas via endpoint HTTP /metrics em formato texto chave-valor legível.
10. THE BaseCloudService SHALL integrar automaticamente o MetricsCollector, coletando os Four Golden Signals sem configuração adicional por parte do desenvolvedor do serviço.

---

### Requisito 13: Segurança Inter-serviço

**User Story:** Como um arquiteto de segurança, eu quero que toda comunicação entre serviços seja autenticada mutuamente via mTLS ou tokens de curta duração, para que eu possa garantir Zero Trust na comunicação interna.

#### Critérios de Aceitação

1. THE InterServiceAuthenticator SHALL suportar autenticação mútua via mTLS, onde ambos os lados da comunicação apresentam e verificam certificados.
2. THE InterServiceAuthenticator SHALL suportar autenticação via tokens JWT de curta duração (TTL configurável, padrão de 5 minutos) emitidos pelo AuthenticationService para ServicePrincipals.
3. WHEN um serviço inicia comunicação com outro serviço, THE InterServiceAuthenticator SHALL anexar automaticamente as credenciais de autenticação (certificado mTLS ou JWT) à requisição.
4. WHEN um serviço recebe uma requisição de outro serviço, THE InterServiceAuthenticator SHALL verificar as credenciais antes de processar a requisição.
5. IF as credenciais inter-serviço são inválidas ou ausentes, THEN THE InterServiceAuthenticator SHALL rejeitar a requisição com erro de autenticação.
6. THE CertificateManager SHALL gerenciar o ciclo de vida de certificados mTLS (geração, rotação, revogação) usando a biblioteca de criptografia padrão do Java (java.security).
7. WHEN um certificado mTLS se aproxima da expiração (dentro de um limiar configurável), THE CertificateManager SHALL gerar e distribuir um novo certificado automaticamente.

---

### Requisito 14: Padrões de Projeto GoF

**User Story:** Como um desenvolvedor do framework, eu quero que a arquitetura utilize padrões GoF de forma consistente e documentada, para que o código seja extensível, manutenível e compreensível sem dependências externas.

#### Critérios de Aceitação

1. THE ReplicationManager SHALL utilizar o padrão Strategy para permitir troca de algoritmos de replicação (Quorum, PrimaryBackup) em tempo de configuração.
2. THE LoadBalancer SHALL utilizar o padrão Strategy para permitir troca de algoritmos de balanceamento (RoundRobin, WeightedRoundRobin, LeastConnections, ConsistentHashing) em tempo de configuração.
3. THE RateLimiter SHALL utilizar o padrão Strategy para permitir troca de algoritmos de rate limiting (TokenBucket, LeakyBucket) em tempo de configuração.
4. THE StateMachine SHALL utilizar o padrão State para encapsular o comportamento específico de cada estado do ciclo de vida de recursos.
5. THE ServiceRegistry, StateMachine e SLOEvaluator SHALL utilizar o padrão Observer para notificar componentes interessados sobre mudanças de estado.
6. THE APIGateway SHALL utilizar o padrão Chain of Responsibility para processar requisições através de uma cadeia configurável de filtros (autenticação, autorização, rate limiting, roteamento).
7. THE CloudResourceFactory SHALL utilizar o padrão Abstract Factory para criar instâncias de diferentes tipos de CloudResource sem acoplar o código cliente às classes concretas.
8. THE DataPlane SHALL utilizar o padrão Singleton para garantir uma única instância dos componentes centralizados (ServiceRegistry, LockManager, MetricsCollector).
9. THE BaseCloudService SHALL utilizar o padrão Template Method para definir o esqueleto do ciclo de vida do serviço (inicialização, registro, health check, encerramento) permitindo que subclasses customizem etapas específicas.
10. THE PolicyEvaluator SHALL utilizar o padrão Composite para avaliar políticas compostas (AND, OR de múltiplas condições) de forma recursiva e uniforme.

---

### Requisito 15: Extensibilidade via BaseCloudService

**User Story:** Como um desenvolvedor de novos serviços, eu quero estender uma classe base (BaseCloudService) que forneça auto-registro, health check, métricas e lifecycle hooks, para que eu possa criar novos serviços sem modificar o core do framework.

#### Critérios de Aceitação

1. THE BaseCloudService SHALL definir um contrato (Template Method) com hooks para: onInitialize(), onStart(), onHealthCheck(), onStop().
2. WHEN um serviço que estende BaseCloudService é iniciado, THE BaseCloudService SHALL executar a sequência: onInitialize() → registro no ServiceRegistry → onStart() → início do heartbeat e coleta de métricas.
3. WHEN um serviço que estende BaseCloudService é encerrado, THE BaseCloudService SHALL executar a sequência: parar heartbeat → onStop() → deregistro do ServiceRegistry.
4. THE BaseCloudService SHALL fornecer implementação padrão de onHealthCheck() que retorna status saudável, permitindo que subclasses sobrescrevam com verificações customizadas.
5. WHEN um novo serviço é criado estendendo BaseCloudService, THE BaseCloudService SHALL fornecer auto-registro, health check, coleta de métricas e autenticação inter-serviço sem necessidade de alteração no core do framework.
6. THE BaseCloudService SHALL expor um endpoint HTTP /healthz que delega para o método onHealthCheck() da subclasse.
7. IF o método onInitialize() de uma subclasse lança uma exceção, THEN THE BaseCloudService SHALL abortar a inicialização, registrar o erro e transicionar o serviço para estado FAILED.

---

## Requisitos Não-Funcionais

### Requisito NF-1: Performance

**User Story:** Como um operador da cloud, eu quero que o overhead combinado de IAM e Rate Limiting seja inferior a 10ms no percentil 95 para requisições locais, para que o DataPlane não se torne um gargalo.

#### Critérios de Aceitação

1. WHEN uma requisição local passa pelo PEP (avaliação IAM) e RateLimiter, THE DataPlane SHALL completar ambas as verificações em menos de 10ms no percentil 95.
2. THE PDP SHALL utilizar estruturas de dados com lookup O(1) (hash tables) para avaliação de políticas RBAC.
3. THE RateLimiter SHALL utilizar operações atômicas para atualização de contadores, evitando locks de longa duração.

### Requisito NF-2: Consistência Distribuída

**User Story:** Como um arquiteto de sistemas, eu quero consistência eventual forte para metadados de recursos com detecção de divergência via Vector Clocks, para que o sistema tolere partições de rede sem perder integridade.

#### Critérios de Aceitação

1. THE ReplicationManager SHALL garantir que todas as réplicas convergem para o mesmo estado após cessarem as atualizações (consistência eventual).
2. THE VectorClock SHALL detectar divergências entre réplicas e sinalizar conflitos para resolução.

### Requisito NF-3: Escalabilidade

**User Story:** Como um operador da cloud, eu quero que o control plane seja stateless e horizontalmente escalável, para que eu possa adicionar instâncias sob demanda sem reconfiguração.

#### Critérios de Aceitação

1. THE DataPlane SHALL operar de forma stateless, armazenando todo estado distribuído em stores de baixa latência acessíveis por todas as instâncias.
2. WHEN uma nova instância do DataPlane é adicionada, THE DataPlane SHALL começar a processar requisições sem necessidade de migração de estado ou reconfiguração manual.

### Requisito NF-4: Segurança

**User Story:** Como um arquiteto de segurança, eu quero que toda comunicação inter-serviço utilize mTLS ou tokens de curta duração, para que o sistema opere sob princípios Zero Trust.

#### Critérios de Aceitação

1. THE InterServiceAuthenticator SHALL garantir que nenhuma comunicação inter-serviço ocorra sem autenticação mútua verificada.
2. THE AuthenticationService SHALL utilizar exclusivamente a biblioteca de criptografia padrão do Java (java.security, javax.crypto) sem dependências externas.

### Requisito NF-5: Extensibilidade

**User Story:** Como um arquiteto do framework, eu quero que novos serviços sejam adicionados estendendo BaseCloudService sem alterações no core, para que o framework evolua de forma aberta e fechada (Open-Closed Principle).

#### Critérios de Aceitação

1. WHEN um novo serviço é adicionado ao sistema, THE BaseCloudService SHALL fornecer todas as capacidades do framework (registro, métricas, autenticação, health check) sem modificação de código existente no core.
2. THE framework SHALL utilizar interfaces e classes abstratas para todos os pontos de extensão, permitindo substituição de implementações via padrão Strategy ou Template Method.
