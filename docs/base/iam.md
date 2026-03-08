# Subsistema IAM — Identity and Access Management

## 1. Visão Geral

O subsistema IAM do *My Own AWS — Cloud Foundation Framework* é responsável por identificar entidades (usuários e serviços), representar políticas de acesso e tomar decisões de autorização. Ele é dividido em dois pacotes principais: `com.mycloud.core.identity` e `com.mycloud.core.policy`, que definem o modelo de domínio, e `com.mycloud.security.iam`, que implementa o motor de autorização (PDP/PEP).

---

## 2. Hierarquia de Identidade

A hierarquia de identidade segue um modelo de três níveis: uma **Organization** agrupa múltiplas **Account**s, e cada conta contém um conjunto de **Principal**s — que podem ser `User` (identidade humana) ou `ServicePrincipal` (identidade de máquina/serviço).

```mermaid
erDiagram
    Organization {
        string id
        string name
    }
    Account {
        string id
        string orgId
        string tier
    }
    User {
        string id
        string accountId
        string orgId
        Set roles
        Map attributes
    }
    ServicePrincipal {
        string id
        string accountId
        string orgId
        string clientId
        string clientSecretHash
        Set roles
    }
    Principal {
        string id
        string accountId
        string orgId
        Set roles
    }

    Organization ||--o{ Account : "possui"
    Account ||--o{ Principal : "contém"
    User ||--|| Principal : "implementa"
    ServicePrincipal ||--|| Principal : "implementa"
```

- `Organization` é a raiz do tenant. Expõe seus accounts via mapa imutável.
- `Account` representa uma unidade de isolamento lógico. O campo `tier` aceita os valores `"free"`, `"standard"` ou `"premium"`.
- `User` carrega atributos arbitrários (`Map<String, String>`) usados para avaliação ABAC.
- `ServicePrincipal` autentica via `clientId`/`clientSecret` (armazenado como hash). Não possui atributos ABAC.
- Ambos implementam a interface `Principal`, que expõe `getId()`, `getAccountId()`, `getOrgId()` e `getRoles()`.

---

## 3. URN — Identificador de Recurso

Todo recurso no sistema é identificado por um **URN** (*Uniform Resource Name*) com formato canônico fixo de seis segmentos separados por `:`:

```
urn:mycloud:<org-id>:<account-id>:<resource-type>:<resource-id>
```

Exemplo: `urn:mycloud:minha-org:minha-conta:s3:bucket-producao`

`URN` é uma classe final imutável. `equals`/`hashCode` são implementados sobre todos os quatro campos de dados (`orgId`, `accountId`, `resourceType`, `resourceId`). `toString()` delega para `URNCodec.format()`.

A classe utilitária `URNCodec` (construtor privado, métodos estáticos) centraliza parse e formatação:

- `URNCodec.parse(String)` — divide a string por `:`, valida exatamente 6 segmentos, verifica que o primeiro segmento é `"urn"` e o segundo é `"mycloud"`, e que os quatro campos restantes são não-vazios. Lança `URNParseException` com posição (zero-based) e descrição da violação em caso de erro.
- `URNCodec.format(URN)` — concatena os campos com `:` para produzir a string canônica.

`URNParseException` estende `Exception` e expõe `getPosition()` (posição do caractere onde a violação foi detectada) e `getViolation()` (descrição legível da violação).

```mermaid
graph LR
    subgraph Formato URN
        S0["urn"] -->|":"| S1["mycloud"] -->|":"| S2["org-id"] -->|":"| S3["account-id"] -->|":"| S4["resource-type"] -->|":"| S5["resource-id"]
    end

    Input["String de entrada"] --> Parse["URNCodec.parse()"]
    Parse -->|"6 segmentos válidos"| URNObj["URN (objeto)"]
    Parse -->|"violação"| Exc["URNParseException\n(position, violation)"]

    URNObj --> Format["URNCodec.format()"]
    Format --> Output["String canônica"]
```

---

## 4. Modelo de Políticas

Uma **Policy** é um documento nomeado que contém uma lista de **PolicyStatement**s. Cada statement define:

- `effect` — `Effect.ALLOW` ou `Effect.DENY`.
- `actions` — conjunto de padrões de ação (ex: `"s3:GetObject"`, `"ec2:*"`).
- `resources` — conjunto de padrões URN (ex: `"urn:mycloud:org1:*:s3:*"`).
- `condition` — uma `PolicyCondition` opcional (nullable) para avaliação ABAC.

`Policy`, `PolicyStatement` e `AuthorizationContext` são classes finais com campos imutáveis.

```mermaid
classDiagram
    class Policy {
        +String id
        +String name
        +List~PolicyStatement~ statements
    }

    class PolicyStatement {
        +Effect effect
        +Set~String~ actions
        +Set~String~ resources
        +PolicyCondition condition
        +boolean hasCondition()
    }

    class Effect {
        <<enumeration>>
        ALLOW
        DENY
    }

    class PolicyCondition {
        <<interface>>
        +boolean evaluate(AuthorizationContext)
    }

    class CompositeCondition {
        +Operator operator
        +List~PolicyCondition~ conditions
        +boolean evaluate(AuthorizationContext)
    }

    class AuthorizationContext {
        +Principal principal
        +String action
        +URN resource
        +Map principalAttributes
        +Map environmentAttributes
        +String getAttribute(String key)
    }

    Policy "1" --> "*" PolicyStatement : contém
    PolicyStatement --> Effect : possui
    PolicyStatement --> PolicyCondition : condition (nullable)
    CompositeCondition ..|> PolicyCondition : implementa
    CompositeCondition --> PolicyCondition : filhos
    PolicyCondition ..> AuthorizationContext : avalia
```

`AuthorizationContext.getAttribute(key)` busca primeiro em `principalAttributes` e, se não encontrar, em `environmentAttributes`.

---

## 5. Composite Pattern — Condições ABAC

`CompositeCondition` implementa o padrão *Composite*: permite combinar múltiplas `PolicyCondition`s com operadores lógicos `AND` ou `OR`, de forma recursiva e aninhada.

- `AND` — usa `Stream.allMatch`: todas as condições filhas devem ser satisfeitas.
- `OR` — usa `Stream.anyMatch`: basta uma condição filha ser satisfeita.

O aninhamento pode ser arbitrariamente profundo, permitindo expressar regras ABAC complexas como: *"(departamento = engenharia AND clearance = alto) OR (papel = admin)"*.

```mermaid
graph TD
    Root["CompositeCondition OR"]
    Root --> A["CompositeCondition AND"]
    Root --> B["Condição: papel = admin"]
    A --> C["Condição: departamento = engenharia"]
    A --> D["Condição: clearance = alto"]
```

No exemplo acima, o acesso é concedido se o principal for admin **ou** se pertencer ao departamento de engenharia **e** tiver clearance alto.

---

## 6. Motor de Autorização (PDP/PEP)

O motor de autorização é composto por dois componentes:

- **PolicyDecisionPoint (PDP)** — avalia a requisição contra as políticas e retorna uma `AuthorizationDecision`.
- **PolicyEnforcementPoint (PEP)** — intercepta a requisição, delega ao PDP e lança `AccessDeniedException` se o acesso for negado.

`AuthorizationRequest` é um record com campos `principal`, `action`, `resource` (URN) e `context` (mapa de atributos de ambiente, copiado como imutável no construtor compacto).

`AuthorizationDecision` é um record com `effect` (Effect) e `reason` (String).

```mermaid
sequenceDiagram
    participant Cliente
    participant PEP as PolicyEnforcementPoint
    participant PDP as PolicyDecisionPoint

    Cliente->>PEP: enforce(AuthorizationRequest)
    PEP->>PDP: evaluate(request)
    PDP->>PDP: collectApplicablePolicies(principal)
    note over PDP: políticas diretas + union de roles (RBAC)
    PDP->>PDP: buildContext(request)
    loop Para cada statement aplicável
        PDP->>PDP: matchesAction(statement, action)
        PDP->>PDP: matchesResource(statement, resourceUrn)
        PDP->>PDP: condition.evaluate(context) [se presente]
    end
    PDP-->>PEP: AuthorizationDecision(effect, reason)
    alt effect = ALLOW
        PEP-->>Cliente: retorna normalmente
    else effect = DENY
        PEP-->>Cliente: lança AccessDeniedException(reason)
    end
```

---

## 7. Algoritmo de Decisão

O PDP implementa um algoritmo **deny-by-default** com as seguintes regras de precedência:

1. Coleta todas as políticas aplicáveis ao principal: políticas diretas (`principalPolicies`) mais a união de todas as políticas dos roles atribuídos ao principal (`rolePolicies`) — RBAC.
2. Para cada statement cujo padrão de `action` e `resource` faz match com a requisição:
   - Se o statement possui condição ABAC e ela não é satisfeita, o statement é ignorado.
   - Se o `effect` é `DENY` → retorna `DENY` imediatamente (Deny prevalece sobre Allow).
   - Se o `effect` é `ALLOW` → marca `anyAllow = true` e continua.
3. Se `anyAllow` for verdadeiro ao final → retorna `ALLOW`.
4. Caso contrário → retorna `DENY` (deny-by-default).

```mermaid
flowchart TD
    Start([Início: evaluate]) --> Collect[Coletar políticas aplicáveis\ndiretas + union de roles]
    Collect --> BuildCtx[Construir AuthorizationContext]
    BuildCtx --> LoopPolicy[Para cada Policy]
    LoopPolicy --> LoopStmt[Para cada PolicyStatement]
    LoopStmt --> MatchAction{action faz match?}
    MatchAction -- Não --> NextStmt[Próximo statement]
    MatchAction -- Sim --> MatchResource{resource faz match?}
    MatchResource -- Não --> NextStmt
    MatchResource -- Sim --> HasCond{Tem condição ABAC?}
    HasCond -- Sim --> EvalCond{condition.evaluate?}
    EvalCond -- Falso --> NextStmt
    EvalCond -- Verdadeiro --> CheckEffect
    HasCond -- Não --> CheckEffect{effect = DENY?}
    CheckEffect -- Sim --> ReturnDeny([Retorna DENY\nexplícito])
    CheckEffect -- Não --> SetAllow[anyAllow = true]
    SetAllow --> NextStmt
    NextStmt --> LoopStmt
    LoopStmt --> LoopPolicy
    LoopPolicy --> AnyAllow{anyAllow?}
    AnyAllow -- Sim --> ReturnAllow([Retorna ALLOW])
    AnyAllow -- Não --> ReturnDefault([Retorna DENY\ndefault])
```

---

## 8. Fail-Closed (PEP)

O PEP implementa comportamento **fail-closed**: se o PDP lançar qualquer exceção durante a avaliação (por exemplo, por indisponibilidade), o PEP captura a exceção e lança `AccessDeniedException` com a mensagem `"PDP unavailable — access denied (fail-closed): ..."`. Nenhuma requisição é aprovada silenciosamente em caso de falha do PDP.

```mermaid
flowchart LR
    Req[enforce] --> TryPDP[pdp.evaluate]
    TryPDP -->|ALLOW| OK[Retorna normalmente]
    TryPDP -->|DENY| Denied[Lança AccessDeniedException\ncom reason do PDP]
    TryPDP -->|Exceção| FailClosed[Lança AccessDeniedException\n'PDP unavailable — fail-closed']
```

`AccessDeniedException` estende `Exception` e carrega apenas a mensagem descritiva.

---

## 9. Serialização de Políticas (PolicyCodec)

`PolicyCodec` é uma classe utilitária final (construtor privado) que serializa e desserializa `Policy` para/de JSON usando apenas Java puro — sem dependências externas.

**Formato JSON:**

```json
{
  "id": "politica-leitura",
  "name": "Leitura S3 com ABAC",
  "statements": [
    {
      "effect": "ALLOW",
      "actions": ["s3:GetObject", "s3:ListBucket"],
      "resources": ["urn:mycloud:org1:acc1:s3:*"],
      "condition": {
        "type": "composite",
        "operator": "AND",
        "conditions": [
          {
            "type": "composite",
            "operator": "OR",
            "conditions": []
          }
        ]
      }
    },
    {
      "effect": "DENY",
      "actions": ["s3:DeleteObject"],
      "resources": ["urn:mycloud:org1:acc1:s3:*"],
      "condition": null
    }
  ]
}
```

**Serialização** (`serialize`): constrói o JSON manualmente com `StringBuilder`. Condições do tipo `CompositeCondition` são serializadas com o discriminador `"type":"composite"` e o operador `"AND"` ou `"OR"`. Condições nulas são serializadas como `null`. Tipos de condição desconhecidos também são serializados como `null`. Caracteres especiais em strings (`"`, `\`, `\n`, `\r`, `\t`) são escapados corretamente.

**Desserialização** (`deserialize`): utiliza um parser recursivo-descendente manual implementado na classe interna privada `JsonParser`. O parser rastreia a posição atual (`pos`) no input para gerar mensagens de erro descritivas. Campos desconhecidos são ignorados graciosamente. Campos obrigatórios ausentes (`id`, `name`, `statements`, `effect`, `actions`, `resources`) lançam `PolicyParseException`.

`PolicyParseException` estende `Exception` e expõe `getPosition()` (posição zero-based no JSON onde o erro foi detectado) e `getNature()` (descrição da natureza do erro).

---

## 10. Glob Matching

O PDP utiliza glob matching para comparar padrões de `actions` e `resources` com os valores concretos da requisição. Dois metacaracteres são suportados:

- `*` — corresponde a qualquer sequência de caracteres (incluindo vazia).
- `?` — corresponde a exatamente um caractere qualquer.

O algoritmo é implementado recursivamente em `PolicyDecisionPoint.globMatchesRecursive`. Estrelas consecutivas são tratadas como uma única `*`.

Exemplos de padrões e correspondências:

| Padrão | Corresponde a | Não corresponde a |
|---|---|---|
| `s3:*` | `s3:GetObject`, `s3:PutObject` | `ec2:DescribeInstances` |
| `s3:Get*` | `s3:GetObject`, `s3:GetBucketAcl` | `s3:PutObject` |
| `ec2:Describe?nstances` | `ec2:DescribeInstances` | `ec2:DescribeAllInstances` |
| `urn:mycloud:org1:*:s3:*` | qualquer bucket S3 na org1 | recursos de outras orgs |
| `*` | qualquer string | — |

---

## 11. Testes

| Classe de teste | O que valida |
|---|---|
| `URNCodecTest` | Parse de URNs válidos, formatação canônica, erros descritivos com posição e violação para entradas inválidas, igualdade estrutural de URNs e unicidade de identificadores dentro do mesmo escopo. |
| `URNRoundTripPropertyTest` | Propriedade de round-trip: para 1.000 URNs válidos gerados aleatoriamente, `parse(format(urn))` produz um objeto equivalente ao original. |
| `PolicyCodecTest` | Serialização de políticas com todos os campos, efeitos ALLOW/DENY, condição nula, `CompositeCondition` AND/OR; desserialização de JSON válido e inválido com verificação de posição e natureza do erro. |
| `PolicyRoundTripPropertyTest` | Propriedade de round-trip: para 500 políticas geradas aleatoriamente (incluindo condições compostas aninhadas), `deserialize(serialize(policy))` produz uma política estruturalmente equivalente à original. |
| `PolicyDecisionPointTest` | Deny-by-default, Deny explícito prevalece sobre Allow, RBAC (permissões via roles e união de múltiplos roles), ABAC com condições simples e compostas AND/OR, comportamento do PEP (lança `AccessDeniedException` no deny), fail-closed do PEP quando o PDP lança exceção, e glob matching de actions e resources. |
