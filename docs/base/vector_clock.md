# Subsistema Vector Clocks e Consistência Causal

## 1. Visão Geral

O subsistema de Vector Clocks do *My Own AWS — Cloud Foundation Framework* é responsável por rastrear a ordem causal de eventos em nós distribuídos, detectar conflitos entre versões concorrentes de dados e fornecer serialização portátil do estado do relógio para transmissão em mensagens. Ele reside no pacote `com.mycloud.distributed.clock`.

As responsabilidades principais são:

- **Manutenção do relógio lógico** (REQ 10.1) — cada `VectorClock` mantém um mapa `nodeId → contador` que cresce monotonicamente por nó.
- **Incremento local** (REQ 10.2) — ao produzir um evento, o nó incrementa seu próprio contador em exatamente 1.
- **Anexo ao enviar mensagem** (REQ 10.3) — o relógio atual é serializado e incluído na mensagem antes do envio.
- **Merge ao receber mensagem** (REQ 10.4) — ao receber, o nó toma o máximo elemento a elemento entre o relógio local e o recebido, depois incrementa seu próprio contador.
- **Ordenação causal** (REQ 10.5) — `compareTo` retorna `HAPPENED_BEFORE`, `HAPPENED_AFTER` ou `CONCURRENT`.
- **Detecção de conflito** (REQ 10.6) — `ConflictDetector` sinaliza conflito quando dois relógios são `CONCURRENT`.
- **Serialização para JSON** (REQ 10.7) — `VectorClockCodec.serialize` produz um objeto JSON plano `nodeId → contador`.
- **Desserialização de JSON** (REQ 10.8) — `VectorClockCodec.deserialize` reconstrói um `VectorClock` a partir de JSON, lançando `VectorClockParseException` com posição e descrição do erro em caso de entrada inválida.

---

## 2. Modelo de Dados

```mermaid
classDiagram
    class VectorClock {
        -Map~String, Long~ clock
        +VectorClock()
        +increment(nodeId) VectorClock
        +merge(other) VectorClock
        +merge(received, localNodeId) VectorClock
        +compareTo(other) CausalOrder
        +getCounter(nodeId) long
        +getClock() Map~String, Long~
        +equals(obj) boolean
        +hashCode() int
        +toString() String
        ~fromMap(entries)$ VectorClock
    }

    class CausalOrder {
        <<enum>>
        HAPPENED_BEFORE
        HAPPENED_AFTER
        CONCURRENT
    }

    class ConflictDetector {
        +isConflict(a, b)$ boolean
    }

    class VectorClockCodec {
        <<final>>
        +serialize(clock)$ String
        +deserialize(json)$ VectorClock
    }

    class VectorClockParseException {
        +int position
        +String nature
        +String message
    }

    VectorClock ..> CausalOrder : retorna em compareTo
    ConflictDetector ..> VectorClock : compara
    ConflictDetector ..> CausalOrder : usa CONCURRENT
    VectorClockCodec ..> VectorClock : serializa / desserializa
    VectorClockCodec ..> VectorClockParseException : lança
```

- `VectorClock` é imutável. Todos os métodos que alteram estado — `increment`, `merge(VectorClock)` e `merge(VectorClock, String)` — retornam uma nova instância sem modificar o objeto original.
- O mapa interno é exposto apenas via `getClock()`, que retorna uma visão não-modificável (`Collections.unmodifiableMap`).
- `VectorClockCodec` é uma classe utilitária `final` com apenas métodos estáticos; seu construtor é privado.
- `fromMap` é package-private e destinado exclusivamente ao `VectorClockCodec`, evitando que código externo construa relógios arbitrários sem passar pelas regras de incremento.

---

## 3. Ordenação Causal

Dois relógios vetoriais `a` e `b` se relacionam segundo as seguintes regras (REQ 10.5):

- **`a HAPPENED_BEFORE b`** — para todo nó `n`, `a[n] ≤ b[n]`, e existe pelo menos um nó `n` tal que `a[n] < b[n]`. Entradas ausentes valem 0.
- **`a HAPPENED_AFTER b`** — simétrico: `b HAPPENED_BEFORE a`.
- **`CONCURRENT`** — nenhuma das condições acima se aplica. Isso inclui o caso em que `a == b` (relógios idênticos não possuem ordem estrita).

```mermaid
flowchart TD
    Start([compareTo a, b]) --> CheckAleB{"∀n: a[n] ≤ b[n]?"}
    CheckAleB -- Não --> CheckBleA{"∀n: b[n] ≤ a[n]?"}
    CheckAleB -- Sim --> StrictA{"∃n: a[n] < b[n]?"}
    StrictA -- Sim --> HB[HAPPENED_BEFORE]
    StrictA -- Não --> CON1[CONCURRENT\n(relógios iguais)]
    CheckBleA -- Sim --> HA[HAPPENED_AFTER]
    CheckBleA -- Não --> CON2[CONCURRENT\n(divergência real)]
```

**Tabela de casos:**

| Situação | Resultado |
|---|---|
| `a = {A:1}`, `b = {A:2}` | `HAPPENED_BEFORE` |
| `a = {A:2}`, `b = {A:1}` | `HAPPENED_AFTER` |
| `a = {A:1}`, `b = {B:1}` | `CONCURRENT` |
| `a = {A:1, B:2}`, `b = {A:2, B:1}` | `CONCURRENT` |
| `a = {}`, `b = {A:1}` | `HAPPENED_BEFORE` |
| `a = {A:1}`, `b = {A:1}` | `CONCURRENT` (iguais) |
| `a = {A:1, B:1}`, `b = {A:2, B:2}` | `HAPPENED_BEFORE` |

---

## 4. VectorClock

### 4.1 Incremento Local (REQ 10.2, 10.3)

Antes de produzir um evento ou enviar uma mensagem, o nó chama `increment(nodeId)`. O método retorna um novo `VectorClock` com o contador do nó incrementado em exatamente 1. Se o nó ainda não possuía entrada no mapa, ela é criada com valor 1.

O relógio resultante deve ser anexado à mensagem antes do envio (REQ 10.3), de modo que o receptor possa aplicar a regra de merge.

```mermaid
flowchart TD
    Start([increment nodeId]) --> NullCheck{nodeId é nulo?}
    NullCheck -- Sim --> NPE[Lança NullPointerException]
    NullCheck -- Não --> Copy[Copia mapa interno]
    Copy --> Exists{nodeId já existe\nno mapa?}
    Exists -- Sim --> Inc["mapa[nodeId] = mapa[nodeId] + 1"]
    Exists -- Não --> Create["mapa[nodeId] = 1"]
    Inc --> Return[Retorna novo VectorClock\ncom mapa atualizado]
    Create --> Return
```

**Imutabilidade:** o mapa original nunca é modificado. `increment` cria uma cópia via `new HashMap<>(clock)` antes de aplicar a alteração.

### 4.2 Merge ao Receber Mensagem (REQ 10.4)

Ao receber uma mensagem, o nó receptor aplica `merge(received, localNodeId)`. A operação:

1. Coleta a união de todos os nós presentes em ambos os relógios.
2. Para cada nó, toma `max(local[n], received[n])` (entradas ausentes valem 0).
3. Incrementa o contador do `localNodeId` em 1 (regra de recebimento de mensagem).

```mermaid
sequenceDiagram
    participant NodeA as Nó A
    participant NodeB as Nó B

    Note over NodeA: clock = {A:1}
    NodeA->>NodeA: increment("A") → {A:2}
    NodeA->>NodeB: mensagem com clock {A:2}

    Note over NodeB: clock local = {B:1}
    NodeB->>NodeB: merge({A:2}, "B")
    Note over NodeB: max({B:1}, {A:2}) = {A:2, B:1}\n+ increment B → {A:2, B:2}

    Note over NodeB: clock = {A:2, B:2}
    NodeB->>NodeB: increment("B") → {A:2, B:3}
    NodeB->>NodeA: resposta com clock {A:2, B:3}

    Note over NodeA: clock local = {A:2}
    NodeA->>NodeA: merge({A:2, B:3}, "A")
    Note over NodeA: max({A:2}, {A:2, B:3}) = {A:2, B:3}\n+ increment A → {A:3, B:3}
```

**Comportamentos importantes:**
- Nós presentes apenas no relógio recebido são incorporados ao resultado com o valor recebido.
- Nós presentes apenas no relógio local são preservados com o valor local.
- O incremento do `localNodeId` ocorre sempre após o merge, independentemente de o nó já existir ou não no mapa resultante.

### 4.3 Merge sem Incremento Local

`merge(VectorClock other)` (sobrecarga de um argumento) realiza apenas o máximo elemento a elemento, sem incrementar nenhum contador. É usado internamente para verificações de idempotência e utilitários que precisam combinar relógios sem simular um evento de recebimento.

Esta variante satisfaz a propriedade de idempotência (REQ 10.11): `a.merge(a)` produz um relógio equivalente a `a`, pois `max(v, v) = v` para todo `v`.

---

## 5. ConflictDetector (REQ 10.6)

`ConflictDetector` expõe um único método estático `isConflict(VectorClock a, VectorClock b)` que retorna `true` quando os dois relógios são `CONCURRENT` — ou seja, quando nenhum aconteceu antes do outro. Esse é o critério formal de conflito em sistemas de replicação otimista.

```mermaid
flowchart TD
    Start([isConflict a, b]) --> Compare["a.compareTo(b)"]
    Compare --> IsConcurrent{"resultado ==\nCONCURRENT?"}
    IsConcurrent -- Sim --> RetTrue[Retorna true\n(conflito detectado)]
    IsConcurrent -- Não --> RetFalse[Retorna false\n(sem conflito)]
```

**Casos notáveis:**

| `a` | `b` | `isConflict` | Motivo |
|---|---|---|---|
| `{A:1}` | `{A:2}` | `false` | `a HAPPENED_BEFORE b` |
| `{A:2}` | `{A:1}` | `false` | `a HAPPENED_AFTER b` |
| `{A:1}` | `{B:1}` | `true` | divergência independente |
| `{A:1, B:2}` | `{A:2, B:1}` | `true` | divergência cruzada |
| `{A:1}` | `{A:1}` | `true` | relógios iguais são `CONCURRENT` |

Relógios iguais são considerados conflito porque não há como determinar qual versão é mais recente sem informação adicional — ambas representam o mesmo instante lógico em nós distintos.

---

## 6. VectorClockCodec (REQ 10.7, 10.8)

`VectorClockCodec` serializa e desserializa `VectorClock` para/de JSON usando um parser recursivo-descendente escrito em Java puro, sem dependências externas.

**Formato JSON:** objeto plano com chaves string (nodeId) e valores numéricos inteiros (contadores):

```json
{"node-a": 3, "node-b": 1, "node-c": 7}
```

### 6.1 Serialização (REQ 10.7)

`serialize(VectorClock clock)` itera sobre `clock.getClock().entrySet()` e constrói a string JSON manualmente via `StringBuilder`. Caracteres especiais nas chaves são escapados (`"`, `\`, `\n`, `\r`, `\t`). O relógio vazio serializa para `{}`.

### 6.2 Desserialização (REQ 10.8)

`deserialize(String json)` delega a um parser interno `JsonParser` que mantém um cursor de posição (`pos`) para rastrear o ponto exato de qualquer erro. O parser:

1. Espera `{` de abertura.
2. Para cada par: lê uma string JSON como nodeId, espera `:`, lê um inteiro como contador.
3. Aceita `,` entre pares; para ao encontrar `}`.
4. Reconstrói o `VectorClock` via `VectorClock.fromMap(entries)`.

Em caso de entrada inválida, lança `VectorClockParseException` com:

| Campo | Tipo | Descrição |
|---|---|---|
| `position` | `int` | Posição zero-based no JSON onde o erro foi detectado |
| `nature` | `String` | Descrição legível do tipo de erro |
| `message` | `String` | Mensagem completa incluindo posição e contexto |

**Casos de erro tratados:**

| Situação | `nature` |
|---|---|
| Entrada `null` | `"null input"` |
| `{` ausente no início | `"expected '{' but found ..."` |
| Chave não é string JSON | `"expected '\"' but found ..."` |
| `:` ausente após chave | `"expected ':' but found ..."` |
| Valor não é numérico | `"expected numeric value"` |
| String não terminada | `"unterminated string literal"` |
| Escape inválido dentro de string | `"unknown escape sequence"` |
| Fim de entrada inesperado | `"unexpected end of input"` |

---

## 7. Propriedades de Corretude

O subsistema é validado por três testes baseados em propriedades (PBT) que cobrem invariantes fundamentais dos relógios vetoriais.

### 7.1 Round-Trip (REQ 10.9) — Property 6

**Classe:** `VectorClockRoundTripPropertyTest`

**Propriedade formal:** para todo `VectorClock c` válido,

```
deserialize(serialize(c)).equals(c)
```

Serializar e imediatamente desserializar um relógio deve produzir um objeto equivalente ao original. A propriedade garante que nenhuma informação é perdida ou corrompida durante a codificação, e que o parser aceita toda saída válida do serializador.

### 7.2 Transitividade do Happened-Before (REQ 10.10) — Property 7

**Classe:** `VectorClockTransitivityPropertyTest`

**Propriedade formal:** para todos `a`, `b`, `c` tais que

```
a.compareTo(b) == HAPPENED_BEFORE  &&  b.compareTo(c) == HAPPENED_BEFORE
```

deve valer:

```
a.compareTo(c) == HAPPENED_BEFORE
```

A transitividade é uma exigência fundamental da relação de causalidade: se `a` causou `b` e `b` causou `c`, então `a` causou `c`. Sem essa propriedade, a ordenação causal não seria uma ordem parcial válida.

### 7.3 Idempotência do Merge (REQ 10.11) — Property 8

**Classe:** `VectorClockMergeIdempotencePropertyTest`

**Propriedade formal:** para todo `VectorClock a`,

```
a.merge(a).equals(a)
```

Fazer merge de um relógio consigo mesmo não deve alterar seu estado. Isso decorre diretamente de `max(v, v) = v` para todo `v ≥ 0`. A propriedade é relevante em cenários de reentrega de mensagens: processar a mesma mensagem duas vezes não deve avançar o relógio além do esperado quando se usa a variante sem incremento local.

---

## 8. Testes

| Classe de teste | O que valida |
|---|---|
| `VectorClockTest.emptyClockHasNoEntries` | Relógio criado com `new VectorClock()` possui mapa vazio (REQ 10.1). |
| `VectorClockTest.incrementOnEmptyClockCreatesEntryWithCounterOne` | `increment` em relógio vazio cria entrada com valor 1 (REQ 10.2). |
| `VectorClockTest.incrementOnExistingNodeIncrementsByExactlyOne` | `increment` em nó existente soma exatamente 1 ao contador atual (REQ 10.2). |
| `VectorClockTest.incrementOnDifferentNodesAreIndependent` | Incrementar nó A não altera o contador do nó B (REQ 10.1, 10.2). |
| `VectorClockTest.incrementIsImmutableOriginalUnchanged` | O relógio original não é modificado após `increment` (imutabilidade). |
| `VectorClockTest.mergeWithoutLocalNodeIdTakesElementWiseMax` | `merge(other)` produz o máximo elemento a elemento sem incrementar nenhum contador (REQ 10.11). |
| `VectorClockTest.mergeWithoutLocalNodeIdDoesNotIncrementAnyCounter` | Confirma que nenhum contador cresce além do máximo dos dois operandos na variante sem `localNodeId`. |
| `VectorClockTest.mergeWithLocalNodeIdTakesMaxThenIncrementsLocalNode` | `merge(received, localNodeId)` aplica o máximo e depois incrementa o nó local em 1 (REQ 10.4). |
| `VectorClockTest.mergeWithDisjointNodeSetsCombinesAllNodes` | Merge de relógios com conjuntos de nós disjuntos inclui todos os nós no resultado (REQ 10.4). |
| `VectorClockTest.happenedBeforeWhenAllEntriesLessOrEqualAndAtLeastOneStrictlyLess` | `compareTo` retorna `HAPPENED_BEFORE` na condição correta (REQ 10.5). |
| `VectorClockTest.happenedAfterIsSymmetricToHappenedBefore` | `a HAPPENED_BEFORE b` implica `b HAPPENED_AFTER a` (REQ 10.5). |
| `VectorClockTest.concurrentWhenNeitherHappenedBeforeNorAfter` | `compareTo` retorna `CONCURRENT` quando há divergência cruzada (REQ 10.5). |
| `VectorClockTest.equalClocksAreConcurrent` | Relógios idênticos retornam `CONCURRENT` (REQ 10.5). |
| `VectorClockTest.emptyClockHappenedBeforeNonEmptyClock` | Relógio vazio é `HAPPENED_BEFORE` qualquer relógio não-vazio (REQ 10.5). |
| `VectorClockTest.conflictDetectorReturnsTrueForConcurrentClocks` | `isConflict` retorna `true` para relógios concorrentes (REQ 10.6). |
| `VectorClockTest.conflictDetectorReturnsFalseWhenAHappenedBeforeB` | `isConflict` retorna `false` quando `a HAPPENED_BEFORE b` (REQ 10.6). |
| `VectorClockTest.conflictDetectorReturnsFalseWhenAHappenedAfterB` | `isConflict` retorna `false` quando `a HAPPENED_AFTER b` (REQ 10.6). |
| `VectorClockTest.conflictDetectorReturnsTrueForEqualClocks` | `isConflict` retorna `true` para relógios iguais (REQ 10.6). |
| `VectorClockTest.twoNodesDivergingIndependentlyProduceConcurrentClocks` | Dois nós que incrementam independentemente produzem relógios `CONCURRENT` (REQ 10.5, 10.6). |
| `VectorClockRoundTripPropertyTest` | Propriedade de round-trip: `deserialize(serialize(c)).equals(c)` para todo relógio gerado (REQ 10.9 — Property 6). |
| `VectorClockTransitivityPropertyTest` | Propriedade de transitividade: `a → b` e `b → c` implica `a → c` (REQ 10.10 — Property 7). |
| `VectorClockMergeIdempotencePropertyTest` | Propriedade de idempotência: `a.merge(a).equals(a)` para todo relógio gerado (REQ 10.11 — Property 8). |
