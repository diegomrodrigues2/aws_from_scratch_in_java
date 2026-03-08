# Subsistema SSO — Single Sign-On e Autenticação

## 1. Visão Geral

O subsistema SSO do *My Own AWS — Cloud Foundation Framework* é responsável por autenticar entidades (usuários e serviços), emitir tokens de acesso assinados e validar credenciais em requisições subsequentes. Ele reside no pacote `com.mycloud.security.auth` e opera sobre as identidades definidas em `com.mycloud.core.identity` (`User` e `ServicePrincipal`).

As responsabilidades principais são:

- **Autenticação de usuários** (REQ 3.1) — valida `userId`/`password` via hash SHA-256 e emite par de tokens (acesso + refresh).
- **Autenticação de serviços** (REQ 3.2) — valida `clientId`/`clientSecret` via Client Credentials e emite par de tokens.
- **Emissão de JWTs** — tokens assinados com HMAC-SHA256, contendo claims de identidade (`sub`, `orgId`, `accountId`, `roles`).
- **Validação de tokens** (REQ 3.4–3.6) — cadeia de cinco verificações em ordem determinística.
- **Refresh de tokens** (REQ 3.7–3.8) — reemissão de access token a partir de um refresh token válido.
- **Revogação** (REQ 3.9–3.10) — blacklist O(1) baseada em `ConcurrentHashMap`.
- **JWKS** (REQ 3.14) — publicação de metadados da chave de assinatura para validadores internos.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class AuthenticationService {
        +long DEFAULT_ACCESS_TOKEN_TTL
        +long DEFAULT_REFRESH_TOKEN_TTL
        +authenticateUser(userId, password) AuthResult
        +authenticateServicePrincipal(clientId, clientSecret) AuthResult
        +refreshToken(refreshToken) AuthResult
        +revokeToken(jti)
        +getJWKS() Map
        +hashPassword(password)$ String
    }

    class TokenValidator {
        +validate(token) JWTPayload
    }

    class TokenBlacklist {
        +revoke(jti, expiry)
        +isRevoked(jti) boolean
        +purgeExpired()
        +size() int
    }

    class JWT {
        +JWTHeader header
        +JWTPayload payload
        +byte[] signature
        +getSignature() byte[]
    }

    class JWTHeader {
        +String alg
        +String typ
        +hs256()$ JWTHeader
    }

    class JWTPayload {
        +String sub
        +String iss
        +String orgId
        +String accountId
        +Set~String~ roles
        +long iat
        +long exp
        +String jti
        +isExpired() boolean
    }

    class AuthResult {
        +String accessToken
        +String refreshToken
        +long expiresIn
    }

    class TokenValidationException {
        +Reason reason
        +getReason() Reason
    }

    class Reason {
        <<enumeration>>
        EXPIRED
        INVALID_SIGNATURE
        INVALID_ISSUER
        REVOKED
        MALFORMED
    }

    class AuthenticationException {
    }

    class JWTParseException {
    }

    AuthenticationService --> TokenBlacklist : usa
    AuthenticationService --> JWT : emite
    TokenValidator --> TokenBlacklist : consulta
    TokenValidator --> JWTCodec : usa
    TokenValidator ..> TokenValidationException : lança
    TokenValidationException --> Reason : possui
    AuthenticationService ..> AuthenticationException : lança
    JWT --> JWTHeader : contém
    JWT --> JWTPayload : contém
    JWTCodec ..> JWTParseException : lança
    AuthResult --o AuthenticationService : retornado por
```

- `JWT` é imutável; o array `signature` é copiado defensivamente no construtor e em `getSignature()`.
- `JWTPayload` expõe `roles` como `Set` imutável via `Collections.unmodifiableSet`.
- `AuthenticationService` armazena `userStore`, `passwordHashes` e `servicePrincipalStore` como mapas imutáveis.

---

## 3. JWT — Estrutura do Token

Um JWT neste subsistema segue o formato compacto de três partes separadas por `.`:

```
Base64URL(header) . Base64URL(payload) . Base64URL(signature)
```

Cada parte é codificada em Base64URL sem padding (`=`). A assinatura cobre exatamente os bytes da string `"header.payload"` (as duas primeiras partes já codificadas, concatenadas com `.`).

```mermaid
graph LR
    subgraph Token Compacto
        H["Base64URL(header)"] -->|"."| P["Base64URL(payload)"] -->|"."| S["Base64URL(signature)"]
    end

    subgraph Header JSON
        H1["{\"alg\":\"HS256\",\"typ\":\"JWT\"}"]
    end

    subgraph Payload JSON
        P1["sub, iss, org_id, account_id\nroles, iat, exp, jti"]
    end

    subgraph Assinatura
        S1["HMAC-SHA256(header.payload, secret)"]
    end

    H1 --> H
    P1 --> P
    S1 --> S
```

**Claims do payload:**

| Campo | Tipo | Descrição |
|---|---|---|
| `sub` | String | Identificador do principal (`userId` ou `id` do ServicePrincipal) |
| `iss` | String | Emissor — sempre `"mycloud"` |
| `org_id` | String | Identificador da organização |
| `account_id` | String | Identificador da conta |
| `roles` | Array de String | Papéis atribuídos ao principal |
| `iat` | Long | Epoch-second de emissão |
| `exp` | Long | Epoch-second de expiração |
| `jti` | String | UUID único do token (usado na blacklist) |

**TTLs padrão:**

- Access token: `DEFAULT_ACCESS_TOKEN_TTL = 15 * 60L` segundos (15 minutos).
- Refresh token: `DEFAULT_REFRESH_TOKEN_TTL = 24 * 60 * 60L` segundos (24 horas).

---

## 4. JWTCodec — Codificação e Verificação

`JWTCodec` é uma classe utilitária final (construtor privado, métodos estáticos) que centraliza encode, decode e verify. A serialização/desserialização JSON é manual — sem dependências externas.

**Operações:**

- `encode(jwt, secret)` — serializa header e payload para JSON, codifica cada parte em Base64URL, computa a assinatura HMAC-SHA256 sobre `"header.payload"` e retorna a string compacta.
- `decode(token)` — divide o token em três partes, decodifica Base64URL, desserializa JSON e retorna um `JWT`. **Não verifica a assinatura.**
- `verify(token, secret)` — recomputa o HMAC esperado e compara com a assinatura do token usando `MessageDigest.isEqual`, garantindo comparação em tempo constante (resistência a timing attacks).

**Serialização JSON manual:**

Caracteres especiais em valores de string são escapados: `"` → `\"`, `\` → `\\`, `\n` → `\n`, `\r` → `\r`, `\t` → `\t`. O parser de desserialização extrai campos por busca de chave literal, sem construir uma árvore DOM.

```mermaid
sequenceDiagram
    participant Caller
    participant JWTCodec
    participant Mac as javax.crypto.Mac

    Caller->>JWTCodec: encode(jwt, secret)
    JWTCodec->>JWTCodec: serializeHeader(header) → JSON
    JWTCodec->>JWTCodec: serializePayload(payload) → JSON
    JWTCodec->>JWTCodec: Base64URL(headerJSON) + "." + Base64URL(payloadJSON)
    JWTCodec->>Mac: HmacSHA256(signingInput, secret)
    Mac-->>JWTCodec: signatureBytes
    JWTCodec-->>Caller: "header.payload.Base64URL(signature)"

    Caller->>JWTCodec: verify(token, secret)
    JWTCodec->>JWTCodec: splitToken → [h, p, s]
    JWTCodec->>Mac: HmacSHA256("h.p", secret)
    Mac-->>JWTCodec: expectedSignature
    JWTCodec->>JWTCodec: MessageDigest.isEqual(expected, actual)
    JWTCodec-->>Caller: true / false
```

---

## 5. Fluxo de Autenticação

O `AuthenticationService` suporta dois fluxos de autenticação. Em ambos, o resultado é um `AuthResult` contendo access token, refresh token e `expiresIn` (TTL do access token em segundos).

```mermaid
sequenceDiagram
    participant Cliente
    participant AuthService as AuthenticationService
    participant Store as userStore / passwordHashes
    participant JWTCodec

    alt Autenticação de User (REQ 3.1)
        Cliente->>AuthService: authenticateUser(userId, password)
        AuthService->>Store: userStore.get(userId)
        Store-->>AuthService: User (ou null → AuthenticationException)
        AuthService->>AuthService: hashPassword(password) → SHA-256 hex
        AuthService->>Store: passwordHashes.get(userId)
        Store-->>AuthService: expectedHash
        AuthService->>AuthService: expectedHash.equals(hash)?
        note over AuthService: falha → AuthenticationException
        AuthService->>JWTCodec: encode(accessJWT, signingKey)
        AuthService->>JWTCodec: encode(refreshJWT, signingKey)
        JWTCodec-->>AuthService: accessToken, refreshToken
        AuthService-->>Cliente: AuthResult(accessToken, refreshToken, expiresIn)
    else Autenticação de ServicePrincipal (REQ 3.2)
        Cliente->>AuthService: authenticateServicePrincipal(clientId, clientSecret)
        AuthService->>Store: servicePrincipalStore.get(clientId)
        Store-->>AuthService: ServicePrincipal (ou null → AuthenticationException)
        AuthService->>AuthService: hashPassword(clientSecret) → SHA-256 hex
        AuthService->>AuthService: sp.getClientSecretHash().equals(hash)?
        note over AuthService: falha → AuthenticationException
        AuthService->>JWTCodec: encode(accessJWT, signingKey)
        AuthService->>JWTCodec: encode(refreshJWT, signingKey)
        JWTCodec-->>AuthService: accessToken, refreshToken
        AuthService-->>Cliente: AuthResult(accessToken, refreshToken, expiresIn)
    end
```

O hash de senha é computado com SHA-256 via `MessageDigest`, produzindo uma string hexadecimal em minúsculas. O método estático `hashPassword(password)` é público e pode ser usado para pré-computar hashes ao registrar credenciais.

---

## 6. Validação de Token (TokenValidator)

`TokenValidator` executa uma cadeia de cinco verificações em ordem fixa. A primeira falha interrompe a cadeia e lança `TokenValidationException` com o `Reason` correspondente.

```mermaid
flowchart TD
    Start([validate: token]) --> Parse[1. JWTCodec.decode]
    Parse -->|JWTParseException| MALFORMED([Lança MALFORMED])
    Parse -->|OK| Verify[2. JWTCodec.verify\nassinatura HMAC-SHA256]
    Verify -->|false| INVALID_SIG([Lança INVALID_SIGNATURE])
    Verify -->|true| Expiry[3. payload.isExpired\nSystem.currentTimeMillis / 1000 > exp]
    Expiry -->|true| EXPIRED([Lança EXPIRED])
    Expiry -->|false| Issuer[4. payload.getIss\ndeve ser igual a "mycloud"]
    Issuer -->|diferente| INVALID_ISS([Lança INVALID_ISSUER])
    Issuer -->|igual| Blacklist[5. blacklist.isRevoked\njti na blacklist?]
    Blacklist -->|true| REVOKED([Lança REVOKED])
    Blacklist -->|false| OK([Retorna JWTPayload])
```

**Razões de falha:**

| Reason | Condição |
|---|---|
| `MALFORMED` | Token não é um JWT Base64URL válido com 3 partes |
| `INVALID_SIGNATURE` | HMAC-SHA256 calculado não corresponde à assinatura do token |
| `EXPIRED` | `System.currentTimeMillis() / 1000L > exp` |
| `INVALID_ISSUER` | `iss` ≠ `"mycloud"` |
| `REVOKED` | `jti` presente na `TokenBlacklist` |

---

## 7. Refresh e Revogação

### Refresh Token

O refresh token é um JWT normal, mas com um marcador especial no campo `roles`: o valor `"refresh"` é adicionado ao conjunto de papéis do principal. Isso permite que validadores distingam refresh tokens de access tokens sem um campo dedicado.

O fluxo de `refreshToken(refreshToken)` valida o token internamente (parse → assinatura → expiração → blacklist) e, se válido, reemite um novo par de tokens com os mesmos claims de identidade (`sub`, `orgId`, `accountId`, `roles` originais).

```mermaid
sequenceDiagram
    participant Cliente
    participant AuthService as AuthenticationService
    participant JWTCodec
    participant Blacklist as TokenBlacklist

    Cliente->>AuthService: refreshToken(refreshToken)
    AuthService->>JWTCodec: decode(refreshToken)
    JWTCodec-->>AuthService: JWT (ou JWTParseException → AuthenticationException)
    AuthService->>JWTCodec: verify(refreshToken, signingKey)
    JWTCodec-->>AuthService: true / false
    note over AuthService: false → AuthenticationException
    AuthService->>AuthService: payload.isExpired()?
    note over AuthService: true → AuthenticationException
    AuthService->>Blacklist: isRevoked(jti)?
    Blacklist-->>AuthService: true / false
    note over AuthService: true → AuthenticationException
    AuthService->>JWTCodec: encode(novo accessJWT, signingKey)
    AuthService->>JWTCodec: encode(novo refreshJWT, signingKey)
    JWTCodec-->>AuthService: novos tokens
    AuthService-->>Cliente: AuthResult(newAccessToken, newRefreshToken, expiresIn)
```

### Revogação

`revokeToken(jti)` adiciona o `jti` à blacklist com expiry calculado como `now + refreshTokenTTL`. A limpeza de entradas expiradas é feita de forma lazy via `purgeExpired()`.

---

## 8. TokenBlacklist — Revogação O(1)

`TokenBlacklist` é uma classe final que mantém um `ConcurrentHashMap<String, Long>` mapeando `jti` → epoch-second de expiração. Todas as operações são thread-safe sem sincronização explícita.

```mermaid
flowchart LR
    subgraph TokenBlacklist
        Map["ConcurrentHashMap\njti → expiry"]
    end

    Revoke["revoke(jti, expiry)"] -->|"put(jti, expiry)"| Map
    Check["isRevoked(jti)"] -->|"containsKey(jti) → O(1)"| Map
    Purge["purgeExpired()"] -->|"removeIf(expiry < now)"| Map
```

**Estratégia de limpeza lazy:** entradas não são removidas automaticamente na expiração. `purgeExpired()` deve ser chamado periodicamente (por exemplo, por um scheduler externo) para evitar crescimento ilimitado de memória. O método `size()` retorna o número atual de entradas, incluindo as já expiradas que ainda não foram purgadas.

---

## 9. JWKS

`getJWKS()` retorna um mapa imutável representando o documento JWKS (*JSON Web Key Set*) da chave de assinatura:

```json
{
  "keys": [
    {
      "kty": "oct",
      "alg": "HS256",
      "use": "sig",
      "kid": "mycloud-signing-key-1"
    }
  ]
}
```

Como HMAC-SHA256 é um algoritmo simétrico, a chave em si **não é exposta** — apenas os metadados. O campo `kty: "oct"` (octet sequence) indica chave simétrica. O `kid` permite que validadores internos identifiquem qual chave usar sem precisar tentar múltiplas chaves.

Este endpoint é destinado exclusivamente a validadores internos do sistema; a chave de assinatura nunca deve ser distribuída externamente.

---

## 10. Testes

| Classe de teste | O que valida |
|---|---|
| `JWTRoundTripPropertyTest` | Propriedade de round-trip (REQ 3.13): para 500 JWTs válidos gerados aleatoriamente com secrets aleatórios de 16–64 bytes, `JWTCodec.decode(JWTCodec.encode(jwt, secret))` produz objeto equivalente ao original. Valida header (`alg`, `typ`) e todos os claims do payload (`sub`, `iss`, `orgId`, `accountId`, `roles`, `iat`, `exp`, `jti`). |
| `AuthenticationServiceTest` | 19 testes unitários cobrindo: autenticação de User com credenciais válidas e inválidas (REQ 3.1); autenticação de ServicePrincipal via Client Credentials (REQ 3.2); validação de token válido pelo `TokenValidator` (REQ 3.4); rejeição de token expirado com reason `EXPIRED` (REQ 3.5); rejeição de token com assinatura inválida e token adulterado com reason `INVALID_SIGNATURE` (REQ 3.6); refresh token válido emite novo access token com mesmos claims de identidade (REQ 3.7); rejeição de refresh token expirado e revogado (REQ 3.8); blacklist O(1) e rejeição de token revogado com reason `REVOKED` (REQ 3.9/3.10). |
