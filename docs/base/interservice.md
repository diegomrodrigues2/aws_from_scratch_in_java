# Subsistema de Segurança Inter-serviço

## 1. Visão Geral

O subsistema de Segurança Inter-serviço do *My Own AWS — Cloud Foundation Framework* é responsável por autenticar comunicações entre serviços internos usando mTLS ou JWT de curta duração, gerenciar o ciclo de vida de certificados X.509 e garantir o modelo Zero Trust para chamadas service-to-service. Ele reside no pacote `com.mycloud.security.interservice`.

As responsabilidades principais são:

- **Autenticação mTLS** (REQ 13.1) — ambos os lados apresentam e verificam certificados X.509 mutuamente.
- **JWT de curta duração** (REQ 13.2) — tokens JWT com TTL padrão de 5 minutos para autenticação inter-serviço.
- **Anexar credenciais** (REQ 13.3) — `attachCredentials()` adiciona automaticamente certificado mTLS ou JWT ao `ServiceRequest` de saída.
- **Verificar credenciais** (REQ 13.4) — `verifyCredentials()` valida credenciais em requisições de entrada, detectando automaticamente o modo (certificado presente → mTLS, header JWT presente → JWT).
- **Rejeição de credenciais inválidas** (REQ 13.5) — requisições sem credenciais ou com credenciais inválidas são rejeitadas com `InterServiceAuthException`.
- **Gerenciamento de certificados** (REQ 13.6) — `CertificateManager` usa `java.security` para gerar pares de chaves RSA-2048, certificados X.509 v1 auto-assinados e armazená-los em `KeyStore`.
- **Rotação automática** (REQ 13.7) — certificados próximos da expiração são rotacionados automaticamente ao chamar `attachCredentials()`.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class AuthMode {
        <<enum>>
        MTLS
        JWT_SHORT_LIVED
    }

    class InterServiceAuthenticator {
        -CertificateManager certManager
        -AuthenticationService authService
        -TokenValidator tokenValidator
        -String serviceId
        -String clientId
        -String clientSecret
        +attachCredentials(ServiceRequest, AuthMode)
        +verifyCredentials(ServiceRequest) boolean
    }

    class CertificateManager {
        -KeyStore keyStore
        -long certTTLMs
        -long renewalThresholdMs
        -ConcurrentHashMap~String, X509Certificate~ activeCerts
        -ConcurrentHashMap~String, KeyPair~ activeKeyPairs
        +generateKeyPair() KeyPair
        +generateCertificate(String serviceId, KeyPair) X509Certificate
        +isNearExpiration(X509Certificate) boolean
        +rotateCertificate(String serviceId) X509Certificate
        +getActiveCertificate(String serviceId) X509Certificate
        +isValid(X509Certificate) boolean
        +createDefault()$ CertificateManager
    }

    class ServiceRequest {
        -String targetService
        -Map~String, String~ headers
        -X509Certificate clientCertificate
        +getTargetService() String
        +setHeader(String, String)
        +getHeader(String) String
        +getHeaders() Map
        +getClientCertificate() X509Certificate
        +setClientCertificate(X509Certificate)
    }

    class InterServiceAuthException {
        +InterServiceAuthException(String)
        +InterServiceAuthException(String, Throwable)
    }

    InterServiceAuthenticator --> CertificateManager : gerencia certificados
    InterServiceAuthenticator --> AuthenticationService : emite JWT
    InterServiceAuthenticator --> TokenValidator : valida JWT
    InterServiceAuthenticator ..> ServiceRequest : anota/verifica
    InterServiceAuthenticator ..> AuthMode : seleciona modo
    InterServiceAuthenticator ..> InterServiceAuthException : lança
    ServiceRequest ..> X509Certificate : carrega (opcional)
```

- `InterServiceAuthenticator` é `final` — não pode ser estendida. Todos os campos são validados via `Objects.requireNonNull` no construtor.
- `CertificateManager` é `final`. Usa `ConcurrentHashMap` para rastrear certificados e pares de chaves ativos por `serviceId`.
- `ServiceRequest` é `final`. Carrega headers (`X-Service-Token` para JWT, `X-Service-Id` para identificação) e opcionalmente um `X509Certificate`.
- `InterServiceAuthException` é checked (`extends Exception`), com suporte a causa encadeada.

---

## 3. Ciclo de Vida de Certificados

```mermaid
stateDiagram-v2
    [*] --> SEM_CERTIFICADO : serviço iniciado
    SEM_CERTIFICADO --> ATIVO : rotateCertificate()\ngera keyPair + cert
    ATIVO --> ATIVO : attachCredentials()\ncert válido → usa existente
    ATIVO --> PROXIMO_EXPIRACAO : tempo restante\n<= renewalThresholdMs
    PROXIMO_EXPIRACAO --> ATIVO : rotateCertificate()\ngera novo keyPair + cert
    ATIVO --> EXPIRADO : tempo decorrido\n> certTTLMs
    EXPIRADO --> ATIVO : rotateCertificate()
```

**Configurações padrão:**

| Parâmetro | Valor padrão | Descrição |
|---|---|---|
| `certTTLMs` | 24 horas (86.400.000 ms) | Validade do certificado |
| `renewalThresholdMs` | 1 hora (3.600.000 ms) | Limiar para rotação automática |
| Algoritmo de chave | RSA 2048 bits | Par de chaves gerado |
| Algoritmo de assinatura | SHA256withRSA | Assinatura do certificado |
| KeyStore | PKCS12 (in-memory) | Armazenamento de chaves e certificados |

---

## 4. InterServiceAuthenticator

### 4.1 Anexar Credenciais (REQ 13.3, 13.7)

`attachCredentials(request, mode)` adiciona credenciais ao `ServiceRequest` de saída conforme o modo selecionado:

```mermaid
flowchart TD
    Start([attachCredentials]) --> CheckMode{AuthMode?}
    CheckMode -->|MTLS| GetCert[getActiveCertificate(serviceId)]
    GetCert --> HasCert{Certificado\nexiste?}
    HasCert -- Não --> Rotate1[rotateCertificate(serviceId)]
    HasCert -- Sim --> NearExp{isNearExpiration?}
    NearExp -- Sim --> Rotate2[rotateCertificate(serviceId)]
    NearExp -- Não --> UseCert[Usar certificado existente]
    Rotate1 --> SetCert[request.setClientCertificate(cert)\nrequest.setHeader X-Service-Id]
    Rotate2 --> SetCert
    UseCert --> SetCert

    CheckMode -->|JWT_SHORT_LIVED| AuthSvc[authService.authenticateServicePrincipal\n(clientId, clientSecret)]
    AuthSvc --> SetJWT["request.setHeader(X-Service-Token, jwt)\nrequest.setHeader(X-Service-Id, serviceId)"]
```

**Comportamento mTLS:**
- Se não há certificado ativo para o `serviceId`, gera um novo via `rotateCertificate()`.
- Se o certificado está próximo da expiração (`isNearExpiration()` retorna `true`), rotaciona automaticamente (REQ 13.7).
- Anexa o certificado e o header `X-Service-Id` ao request.

**Comportamento JWT:**
- Emite um JWT de curta duração via `AuthenticationService.authenticateServicePrincipal()`.
- Anexa o token no header `X-Service-Token` e o `serviceId` no header `X-Service-Id`.

### 4.2 Verificar Credenciais (REQ 13.4, 13.5)

`verifyCredentials(request)` detecta automaticamente o tipo de credencial presente no request:

```mermaid
flowchart TD
    Start([verifyCredentials]) --> GetCert[request.getClientCertificate()]
    GetCert --> GetJWT["request.getHeader(X-Service-Token)"]
    GetJWT --> HasCert{Certificado\npresente?}
    HasCert -- Sim --> ValidCert{certManager.isValid(cert)?}
    ValidCert -- Sim --> RetTrue1[Retornar true]
    ValidCert -- Não --> ThrowMTLS[Lança InterServiceAuthException\n'certificate expired or not yet valid']
    HasCert -- Não --> HasJWT{JWT presente\ne não-vazio?}
    HasJWT -- Sim --> ValidJWT[tokenValidator.validate(token)]
    ValidJWT --> RetTrue2[Retornar true]
    HasJWT -- Não --> ThrowNone[Lança InterServiceAuthException\n'No inter-service credentials found']
```

**Detecção automática de modo:**
1. Se `clientCertificate != null` → verificação mTLS (valida que o certificado não está expirado).
2. Se header `X-Service-Token` presente e não-vazio → verificação JWT (delega para `TokenValidator`).
3. Se nenhum dos dois → rejeita com `InterServiceAuthException` (REQ 13.5).

---

## 5. CertificateManager

### 5.1 Geração de Certificados (REQ 13.6)

`generateCertificate(serviceId, keyPair)` constrói um certificado X.509 v1 auto-assinado usando codificação DER manual:

```mermaid
sequenceDiagram
    participant Caller
    participant CM as CertificateManager
    participant KPG as KeyPairGenerator
    participant KS as KeyStore

    Caller->>CM: generateKeyPair()
    CM->>KPG: initialize(RSA, 2048)
    KPG-->>CM: KeyPair
    CM-->>Caller: KeyPair

    Caller->>CM: generateCertificate(serviceId, keyPair)
    CM->>CM: buildSelfSignedCertificate(serviceId, keyPair)
    Note over CM: Codifica TBSCertificate em DER\nAssina com SHA256withRSA\nMonta certificado completo
    CM->>KS: setKeyEntry(serviceId, privateKey, cert)
    CM->>CM: activeCerts.put(serviceId, cert)
    CM-->>Caller: X509Certificate
```

**Estrutura do certificado:**
- Subject/Issuer DN: `CN=<serviceId>, O=MyCloud, C=US`
- Serial: BigInteger aleatório de 64 bits
- Validade: `now` até `now + certTTLMs`
- Chave pública: RSA 2048 bits

### 5.2 Rotação Automática (REQ 13.7)

`rotateCertificate(serviceId)` gera um novo par de chaves e certificado, substituindo o anterior no `KeyStore` e nos mapas internos.

`isNearExpiration(cert)` retorna `true` quando `notAfter - now <= renewalThresholdMs`.

---

## 6. ServiceRequest

`ServiceRequest` é o envelope para comunicação inter-serviço. Carrega:

| Campo/Header | Tipo | Descrição |
|---|---|---|
| `targetService` | String | Serviço de destino (obrigatório no construtor) |
| `X-Service-Token` | Header | JWT de curta duração (modo JWT) |
| `X-Service-Id` | Header | Identificador do serviço chamador |
| `clientCertificate` | X509Certificate | Certificado mTLS (modo MTLS, pode ser null) |

---

## 7. Testes

> **Nota:** A Task 18.2 (testes de segurança inter-serviço) é opcional e ainda não foi implementada. Os testes abaixo são os planejados para cobertura completa do subsistema.

| Classe de teste (planejada) | O que valida |
|---|---|
| `CertificateManagerTest` | Geração de par de chaves RSA-2048 (REQ 13.6); geração de certificado X.509 auto-assinado com CN correto; armazenamento no KeyStore; `isNearExpiration` retorna false para certificado recém-criado; `isNearExpiration` retorna true quando próximo da expiração; `rotateCertificate` gera novo certificado diferente do anterior (REQ 13.7); `isValid` retorna true para certificado válido e false para expirado; `createDefault()` cria instância funcional com KeyStore PKCS12. |
| `InterServiceAuthenticatorTest` | `attachCredentials` com MTLS anexa certificado e header X-Service-Id (REQ 13.3); `attachCredentials` com MTLS rotaciona certificado próximo da expiração (REQ 13.7); `attachCredentials` com JWT_SHORT_LIVED anexa token e headers (REQ 13.2, 13.3); `verifyCredentials` aceita certificado válido via mTLS (REQ 13.1, 13.4); `verifyCredentials` aceita JWT válido (REQ 13.4); `verifyCredentials` rejeita certificado expirado (REQ 13.5); `verifyCredentials` rejeita JWT inválido (REQ 13.5); `verifyCredentials` rejeita request sem credenciais (REQ 13.5); detecção automática de modo (cert → mTLS, header → JWT). |
| `ServiceRequestTest` | Construtor rejeita `targetService` nulo; `setHeader`/`getHeader` armazenam e recuperam valores; `getHeaders` retorna visão imutável; `setClientCertificate`/`getClientCertificate` funcionam corretamente. |
