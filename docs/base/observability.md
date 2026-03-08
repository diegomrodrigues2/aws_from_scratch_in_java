# Subsistema de Observabilidade

## 1. Visão Geral

O subsistema de Observabilidade do *My Own AWS — Cloud Foundation Framework* é responsável por coletar, armazenar e avaliar os Quatro Sinais Dourados (latência, tráfego, erros, saturação) por serviço, expor métricas em formato texto e avaliar SLOs com gerenciamento de error budget. Ele reside no pacote `com.mycloud.observability`.

As responsabilidades principais são:

- **Coleta de métricas** (REQ 12.1) — `MetricsCollector` registra latência, requisições, erros e saturação por serviço.
- **Série temporal thread-safe** (REQ 12.2) — `TimeSeries` armazena pontos com retenção configurável e evicção automática de pontos expirados.
- **Quatro Sinais Dourados** (REQ 12.3) — `GoldenSignals` agrega quatro `TimeSeries` (latência, tráfego, erros, saturação) com retenção padrão de 5 minutos.
- **Percentis e taxas** (REQ 12.4) — `TimeSeries` calcula `percentile(p, windowMs)` e `rate(windowMs)` sobre janelas de tempo configuráveis.
- **Exposição de métricas** (REQ 12.5) — `MetricsCollector.exposeMetrics()` retorna formato texto `chave=valor` com p50, p95, p99 para latência, rate para tráfego/erros e p99 para saturação.
- **Avaliação de SLO** (REQ 12.6) — `SLOEvaluator.evaluateSLO()` retorna compliance [0,1] para uma configuração de SLO.
- **Error budget** (REQ 12.7) — `SLOEvaluator.getErrorBudgetRemaining()` calcula orçamento restante e dispara alertas quando esgotado.
- **Observer Pattern** (REQ 12.8) — `AlertObserver` é notificado quando o error budget atinge zero.
- **Métricas suportadas** (REQ 12.9) — `latency.pXX`, `errors.rate`, `traffic.rate`, `saturation.pXX`.
- **Repositório de métricas** (REQ 12.10) — `MetricsRepository` abstrai persistência; `InMemoryMetricsRepository` usa `ConcurrentHashMap`.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class MetricPoint {
        <<record>>
        +String name
        +double value
        +long timestamp
        +Map~String, String~ labels
    }

    class TimeSeries {
        -String name
        -ConcurrentLinkedDeque~MetricPoint~ points
        -long retentionMs
        +record(double value, Map labels)
        +percentile(double p, long windowMs) double
        +rate(long windowMs) double
    }

    class GoldenSignals {
        -TimeSeries latency
        -TimeSeries traffic
        -TimeSeries errors
        -TimeSeries saturation
        +getLatency() TimeSeries
        +getTraffic() TimeSeries
        +getErrors() TimeSeries
        +getSaturation() TimeSeries
    }

    class MetricsCollector {
        -MetricsRepository repository
        +recordLatency(String service, double ms)
        +recordRequest(String service)
        +recordError(String service, int statusCode)
        +recordSaturation(String service, double utilization)
        +exposeMetrics() String
        +getGoldenSignals(String service) Optional~GoldenSignals~
    }

    class SLOEvaluator {
        -MetricsCollector metrics
        -List~AlertObserver~ alertObservers
        +addObserver(AlertObserver)
        +removeObserver(AlertObserver)
        +evaluateSLO(String service, SLOConfig) double
        +getErrorBudgetRemaining(String service, SLOConfig) double
    }

    class SLOConfig {
        <<record>>
        +String metric
        +double target
        +long windowMs
    }

    class Alert {
        <<record>>
        +String service
        +String sloName
        +String message
        +long timestamp
    }

    class AlertObserver {
        <<interface>>
        +onAlert(Alert)
    }

    class MetricsRepository {
        <<interface>>
        +findByService(String) Optional~GoldenSignals~
        +save(String, GoldenSignals)
        +findAllServiceNames() Set~String~
    }

    class InMemoryMetricsRepository {
        -ConcurrentHashMap~String, GoldenSignals~ store
    }

    GoldenSignals --> TimeSeries : agrega 4x
    TimeSeries --> MetricPoint : armazena
    MetricsCollector --> MetricsRepository : usa
    MetricsCollector --> GoldenSignals : gerencia
    SLOEvaluator --> MetricsCollector : consulta
    SLOEvaluator --> AlertObserver : notifica
    SLOEvaluator ..> SLOConfig : recebe
    SLOEvaluator ..> Alert : emite
    InMemoryMetricsRepository ..|> MetricsRepository : implementa
```

- `MetricPoint` é um record imutável com nome, valor, timestamp e labels.
- `TimeSeries` é thread-safe via `ConcurrentLinkedDeque`. Evicção de pontos expirados ocorre a cada chamada a `record()`.
- `GoldenSignals` cria quatro `TimeSeries` com retenção padrão de 5 minutos (300.000 ms).
- `SLOConfig` é um record com métrica alvo, threshold e janela de observação.
- `Alert` é um record emitido quando o error budget é esgotado.

---

## 3. Fluxo de Coleta de Métricas

```mermaid
flowchart TD
    Service[Serviço] -->|recordLatency| MC[MetricsCollector]
    Service -->|recordRequest| MC
    Service -->|recordError| MC
    Service -->|recordSaturation| MC
    MC --> Repo[MetricsRepository]
    MC --> GS[GoldenSignals]
    GS --> TSLat[TimeSeries latency]
    GS --> TSTraf[TimeSeries traffic]
    GS --> TSErr[TimeSeries errors]
    GS --> TSSat[TimeSeries saturation]
    TSLat --> Points[MetricPoint...]
```

**Comportamento do `record()`:**

1. Cria um novo `MetricPoint` com `System.currentTimeMillis()`.
2. Adiciona ao final da deque (`addLast`).
3. Evicta pontos com `timestamp < now - retentionMs` do início da deque.

---

## 4. MetricsCollector

### 4.1 Registro de Métricas (REQ 12.1, 12.3)

O `MetricsCollector` recebe um `MetricsRepository` via construtor. Para cada serviço, cria (ou reutiliza) um `GoldenSignals` e delega o registro para a `TimeSeries` correspondente.

```mermaid
sequenceDiagram
    participant Caller
    participant MC as MetricsCollector
    participant Repo as MetricsRepository
    participant GS as GoldenSignals
    participant TS as TimeSeries

    Caller->>MC: recordLatency("my-svc", 15.0)
    MC->>Repo: findByService("my-svc")
    alt GoldenSignals não existe
        MC->>GS: new GoldenSignals("my-svc")
        MC->>Repo: save("my-svc", signals)
    end
    MC->>GS: getLatency()
    GS-->>MC: TimeSeries
    MC->>TS: record(15.0, emptyMap)
```

| Método | Sinal Dourado | Labels |
|---|---|---|
| `recordLatency(service, ms)` | latency | nenhum |
| `recordRequest(service)` | traffic | nenhum |
| `recordError(service, statusCode)` | errors | `status=<code>` |
| `recordSaturation(service, utilization)` | saturation | nenhum |

### 4.2 Exposição de Métricas (REQ 12.5)

`exposeMetrics()` itera sobre todos os serviços registrados e produz saída texto com janela padrão de 60 segundos:

```
my-service.latency.p50=5.0
my-service.latency.p95=12.5
my-service.latency.p99=20.0
my-service.traffic.rate=100.0
my-service.errors.rate=2.5
my-service.saturation.p99=0.85
```

---

## 5. TimeSeries — Percentis e Taxas

### 5.1 Percentil (REQ 12.4)

`percentile(p, windowMs)` coleta valores dentro da janela, ordena e retorna o valor na posição `ceil(p * size) - 1`. Retorna `0.0` se não houver pontos na janela.

### 5.2 Taxa (REQ 12.4)

`rate(windowMs)` conta pontos na janela e divide por `windowMs / 1000.0` para obter eventos por segundo. Retorna `0.0` se não houver pontos.

```mermaid
flowchart TD
    Start([percentile/rate]) --> Collect[Coletar pontos com\ntimestamp >= now - windowMs]
    Collect --> Empty{Lista vazia?}
    Empty -- Sim --> RetZero[Retornar 0.0]
    Empty -- Não --> IsPercentile{É percentile?}
    IsPercentile -- Sim --> Sort[Ordenar valores]
    Sort --> Index["index = ceil(p * size) - 1"]
    Index --> RetVal[Retornar values.get(index)]
    IsPercentile -- Não --> Count[count / (windowMs / 1000.0)]
    Count --> RetRate[Retornar rate]
```

---

## 6. SLOEvaluator — Avaliação de SLO e Error Budget

### 6.1 Avaliação de Compliance (REQ 12.6, 12.9)

`evaluateSLO(service, config)` retorna um valor em `[0.0, 1.0]`:

- **Sem dados** → retorna `1.0` (assume compliance).
- **`latency.pXX`** → compliance binária: `1.0` se o percentil medido ≤ target, `0.0` caso contrário.
- **`errors.rate`** / **`traffic.rate`** → `1.0` se a taxa atual ≤ target, `0.0` caso contrário.
- **`saturation.pXX`** → `1.0` se o percentil medido ≤ target, `0.0` caso contrário.

```mermaid
flowchart TD
    Start([evaluateSLO]) --> GetSignals[getGoldenSignals(service)]
    GetSignals --> HasData{Dados existem?}
    HasData -- Não --> Ret1[Retornar 1.0]
    HasData -- Sim --> CheckMetric{Tipo de métrica?}
    CheckMetric -->|latency.pXX| LatComp["percentile <= target?\n1.0 : 0.0"]
    CheckMetric -->|errors.rate| RateComp["rate <= target?\n1.0 : 0.0"]
    CheckMetric -->|traffic.rate| RateComp
    CheckMetric -->|saturation.pXX| SatComp["percentile <= target?\n1.0 : 0.0"]
```

### 6.2 Error Budget (REQ 12.7, 12.8)

`getErrorBudgetRemaining(service, config)`:

```
errorBudget = 1.0 - target
violationRate = 1.0 - compliance
remaining = max(0.0, errorBudget - violationRate)
```

Quando `remaining == 0.0`, dispara `Alert` para todos os `AlertObserver`s registrados.

```mermaid
sequenceDiagram
    participant Caller
    participant SLO as SLOEvaluator
    participant MC as MetricsCollector
    participant Obs as AlertObserver

    Caller->>SLO: getErrorBudgetRemaining("svc", config)
    SLO->>SLO: evaluateSLO("svc", config)
    SLO->>MC: getGoldenSignals("svc")
    MC-->>SLO: GoldenSignals
    SLO-->>SLO: compliance = 0.0
    Note over SLO: remaining = max(0, errorBudget - 1.0) = 0.0
    SLO->>Obs: onAlert(Alert)
    SLO-->>Caller: 0.0
```

---

## 7. MetricsRepository

`MetricsRepository` abstrai o armazenamento de `GoldenSignals` por nome de serviço.

```mermaid
classDiagram
    class MetricsRepository {
        <<interface>>
        +findByService(String) Optional~GoldenSignals~
        +save(String, GoldenSignals)
        +findAllServiceNames() Set~String~
    }

    class InMemoryMetricsRepository {
        -ConcurrentHashMap~String, GoldenSignals~ store
        +findByService(String) Optional~GoldenSignals~
        +save(String, GoldenSignals)
        +findAllServiceNames() Set~String~
    }

    InMemoryMetricsRepository ..|> MetricsRepository : implementa
```

`InMemoryMetricsRepository` usa `ConcurrentHashMap<String, GoldenSignals>`. Todas as operações são O(1) e thread-safe. Adequada para nó único e testes.

| Método | Comportamento |
|---|---|
| `findByService` | Retorna `Optional.empty()` se não houver sinais para o serviço |
| `save` | Cria ou substitui os sinais pela chave do serviço |
| `findAllServiceNames` | Retorna o conjunto de chaves registradas |

---

## 8. Testes

> **Nota:** A Task 17.3 (testes de observabilidade) é opcional e ainda não foi implementada. Os testes abaixo são os planejados para cobertura completa do subsistema.

| Classe de teste (planejada) | O que valida |
|---|---|
| `TimeSeriesTest` | Registro de pontos e evicção automática por retenção (REQ 12.2); cálculo de percentil com janela de tempo (REQ 12.4); cálculo de rate com janela de tempo; retorno de 0.0 quando não há pontos na janela; thread-safety em operações concorrentes. |
| `GoldenSignalsTest` | Criação dos quatro sinais com retenção padrão de 5 minutos (REQ 12.3); acesso independente a cada TimeSeries. |
| `MetricsCollectorTest` | Registro de latência, requisição, erro e saturação por serviço (REQ 12.1); criação automática de GoldenSignals para serviço novo; exposição de métricas em formato texto com p50/p95/p99 e rates (REQ 12.5); janela padrão de 60 segundos. |
| `SLOEvaluatorTest` | Compliance 1.0 quando não há dados (REQ 12.6); compliance binária para latência, erros, tráfego e saturação (REQ 12.9); cálculo de error budget restante (REQ 12.7); disparo de alerta quando budget atinge zero (REQ 12.8); registro e remoção de observers. |
