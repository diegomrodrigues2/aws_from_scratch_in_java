# Subsistema de Identidade e URN

## 1. Visão Geral

O subsistema de Identidade e URN do *My Own AWS — Cloud Foundation Framework* é responsável por modelar a hierarquia multi-tenant (Organization → Account → Principal), identificar recursos de forma única via URN e fornecer a base de autenticação para usuários humanos e serviços. Ele reside no pacote `com.mycloud.core.identity`.

As responsabilidades principais são:

- **Formato URN canônico** (REQ 1.7) — toda entidade do sistema é identificável por um URN no formato `urn:mycloud:<org-id>:<account-id>:<resource-type>:<resource-id>`.
- **Parsing de URN** (REQ 1.7) — `URNCodec.parse()` converte uma string URN em um objeto `URN` estruturado, validando esquema, namespace e segmentos não-vazios.
- **Formatação de URN** (REQ 1.8) — `URNCodec.format()` produz a representação canônica a partir de um objeto `URN`.
- **Round-trip** (REQ 1.9) — para todo URN válido, `parse(format(urn)) == urn`.
- **Erros descritivos** (REQ 1.10) — `URNParseException` inclui posição (zero-based) e descrição da violação para diagnóstico preciso.
- **Unicidade de identificadores** (REQ 1.11) — dentro de uma `Organization`, IDs de `Account` são únicos; dentro de uma `Account`, IDs de `Principal` são únicos.
- **Hierarquia multi-tenant** (REQ 1.1–1.6) — `Organization` agrupa `Account`s; cada `Account` contém `Principal`s (`User` ou `ServicePrincipal`).
- **ABAC via atributos** (REQ 1.4) — `User` carrega um `Map<String, String> attributes` para controle de acesso baseado em atributos.
- **Identidade de máquina** (REQ 1.5) — `ServicePrincipal` autentica via `clientId`/`clientSecretHash` para comunicação machine-to-machine.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class URN {
        -String orgId
        -String accountId
        -String resourceType
        -String resourceId
        +getOrgId() String
        +getAccountId() String
        +getResourceType() String
        +getResourceId() String
        +equals(Object) boolean
        +hashCode() int
        +toString() String
    }

    class URNCodec {
        -URNCodec()
        +parse(String)$ URN
        +format(URN)$ String
    }

    class URNParseException {
        -int position
        -String violation
        +getPosition() int
        +getViolation() String
    }

    class Principal {
        <<interface>>
        +getId() String
        +getAccountId() String
        +getOrgId() String
        +getRoles() Set~String~
    }

    class Organization {
        -String id
        -String name
        -Map~String, Account~ accounts
        +getId() String
        +getName() String
        +getAccounts() Map
        +addAccount(Account)
    }

    class Account {
        -String id
        -String orgId
        -String tier
        -Map~String, Principal~ principals
        +getId() String
        +getOrgId() String
        +getTier() String
        +getPrincipals() Map
        +addPrincipal(Principal)
    }

    class User {
        -String id
        -String accountId
        -String orgId
        -Set~String~ roles
        -Map~String, String~ attributes
        +getAttributes() Map
    }

    class ServicePrincipal {
        -String id
        -String accountId
        -String orgId
        -String clientId
        -String clientSecretHash
        -Set~String~ roles
        +getClientId() String
        +getClientSecretHash() String
    }

    Organization "1" --> "*" Account : contém
    Account "1" --> "*" Principal : contém
    User ..|> Principal : implementa
    ServicePrincipal ..|> Principal : implementa
    URN ..> URNCodec : toString() delega
    URNCodec ..> URNParseException : lança
```

- `URN` é imutável (`final`). `equals`/`hashCode` baseiam-se nos quatro campos (`orgId`, `accountId`, `resourceType`, `resourceId`). `toString()` delega para `URNCodec.format()`.
- `URNCodec` é uma classe utilitária com construtor privado — não pode ser instanciada. Métodos estáticos `parse` e `format`.
- `URNParseException` estende `Exception` (checked). Carrega `position` (zero-based) e `violation` (descrição legível) para diagnóstico.
- `Organization` e `Account` usam `HashMap` interno com visão imutável via `Collections.unmodifiableMap`.
- `User` e `ServicePrincipal` armazenam `roles` como `Set` imutável e validam todos os campos via `Objects.requireNonNull`.

---

## 3. Formato e Parsing do URN

O URN segue o formato canônico com exatamente 6 segmentos separados por `:`:

```
urn:mycloud:<org-id>:<account-id>:<resource-type>:<resource-id>
```

```mermaid
flowchart TD
    Start([parse]) --> NullCheck{urnString\né null?}
    NullCheck -- Sim --> ThrowNull[Lança URNParseException\nposition=0, violation='null input']
    NullCheck -- Não --> Split["split(':', -1)"]
    Split --> SegCount{segments.length\n== 6?}
    SegCount -- Não --> ThrowSeg[Lança URNParseException\ncom contagem esperada vs real]
    SegCount -- Sim --> CheckScheme{"segments[0]\n== 'urn'?"}
    CheckScheme -- Não --> ThrowScheme[Lança URNParseException\nposition=0, 'scheme must be urn']
    CheckScheme -- Sim --> CheckNS{"segments[1]\n== 'mycloud'?"}
    CheckNS -- Não --> ThrowNS[Lança URNParseException\nposition=4, 'namespace must be mycloud']
    CheckNS -- Sim --> CheckOrgId{"segments[2]\nnão-vazio?"}
    CheckOrgId -- Não --> ThrowOrg[Lança URNParseException\n'org-id must not be empty']
    CheckOrgId -- Sim --> CheckAccId{"segments[3]\nnão-vazio?"}
    CheckAccId -- Não --> ThrowAcc[Lança URNParseException\n'account-id must not be empty']
    CheckAccId -- Sim --> CheckResType{"segments[4]\nnão-vazio?"}
    CheckResType -- Não --> ThrowType[Lança URNParseException\n'resource-type must not be empty']
    CheckResType -- Sim --> CheckResId{"segments[5]\nnão-vazio?"}
    CheckResId -- Não --> ThrowId[Lança URNParseException\n'resource-id must not be empty']
    CheckResId -- Sim --> Return["Retorna new URN(\nsegments[2], segments[3],\nsegments[4], segments[5])"]
```

**Semântica do position:** cada violação reporta a posição (zero-based) do caractere no input onde o erro foi detectado. Para segmentos extras, aponta para o `:` excedente. Para segmentos faltantes, aponta para o final da string.

---

## 4. Hierarquia Multi-Tenant

A hierarquia de identidade segue o modelo `Organization → Account → Principal`:

```mermaid
flowchart TD
    Org[Organization] --> Acc1[Account 'free']
    Org --> Acc2[Account 'premium']
    Acc1 --> U1[User]
    Acc1 --> SP1[ServicePrincipal]
    Acc2 --> U2[User]
    Acc2 --> SP2[ServicePrincipal]
```

### 4.1 Organization (REQ 1.1)

Entidade raiz do tenant. Agrupa múltiplas `Account`s sob um único identificador. O mapa interno `accounts` usa o `id` da conta como chave — adicionar uma conta com ID já existente sobrescreve a anterior (REQ 1.11).

### 4.2 Account (REQ 1.2, 1.3)

Unidade de isolamento lógico dentro de uma `Organization`. Possui um `tier` (`"free"`, `"standard"`, `"premium"`) que influencia limites de rate limiting e funcionalidades disponíveis. Contém `Principal`s (usuários e service principals) com unicidade por ID (REQ 1.11).

### 4.3 User (REQ 1.4)

Identidade humana autenticada. Implementa `Principal`. Carrega:
- `roles` — conjunto imutável de papéis para RBAC.
- `attributes` — mapa imutável de atributos arbitrários para ABAC (ex.: `department=engineering`).

### 4.4 ServicePrincipal (REQ 1.5)

Identidade de máquina/serviço para comunicação machine-to-machine. Autentica via `clientId`/`clientSecretHash`. Implementa `Principal` com o mesmo contrato de `roles`.

---

## 5. Round-Trip e Imutabilidade

A propriedade fundamental do subsistema URN é o round-trip (REQ 1.9):

```mermaid
sequenceDiagram
    participant App
    participant URNCodec
    participant URN

    App->>URN: new URN(orgId, accountId, resourceType, resourceId)
    App->>URNCodec: format(urn)
    URNCodec-->>App: "urn:mycloud:org:acc:type:id"
    App->>URNCodec: parse("urn:mycloud:org:acc:type:id")
    URNCodec-->>App: URN parsed
    Note over App: original.equals(parsed) == true
```

**Garantias de imutabilidade:**
- `URN` é `final` — não pode ser estendida.
- Todos os campos são `final` e validados via `Objects.requireNonNull` no construtor.
- `equals`/`hashCode` baseiam-se em todos os quatro campos, garantindo que dois URNs com os mesmos valores são considerados iguais.

---

## 6. Testes

| Classe de teste | O que valida |
|---|---|
| `URNCodecTest` | Parsing de URN bem-formado popula todos os campos (REQ 1.7); parsing com caracteres especiais e segmentos de um caractere; formatação produz string canônica com 6 segmentos e prefixo `urn:mycloud` (REQ 1.8); input nulo lança exceção na posição 0 com violação 'null' (REQ 1.10); poucos segmentos lança exceção mencionando 6 esperados; segmentos extras lançam exceção; scheme errado lança na posição 0 com violação 'scheme'; namespace errado lança na posição 4 com violação 'namespace'; org-id, account-id, resource-type e resource-id vazios lançam exceções com violação descritiva e posição correta; URNs com mesmos campos são iguais (REQ 1.11); URNs com qualquer campo diferente não são iguais; unicidade de Account dentro de Organization; unicidade de Principal dentro de Account; Organizations distintas podem ter Accounts com mesmo ID sem conflito. |
| `URNRoundTripPropertyTest` | Teste de propriedade (REQ 1.9): para 1.000 URNs gerados aleatoriamente com seed fixa, `URNCodec.parse(URNCodec.format(urn))` produz objeto equivalente ao original. Usa caracteres válidos de segmento URN (alfanuméricos, `-`, `.`, `_`, `~`) com comprimento 1–20. |
