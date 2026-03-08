Sim. A primeira distinção importante é esta: se você quer construir algo “DynamoDB-like”, precisa separar o que veio do **Dynamo original (SOSP 2007)** do que existe no **DynamoDB moderno**. O paper do Dynamo descreve um sistema **leaderless**, com **consistent hashing**, **N/R/W quorums**, **sloppy quorum**, **hinted handoff** e **vector clocks**. Já o paper do DynamoDB de 2022 afirma explicitamente que o serviço público “shared most of the name of the previous Dynamo system but little of its architecture”; o DynamoDB atual usa **partições com grupos de replicação**, **Multi-Paxos**, **líder por partição**, e um plano de controle fortemente automatizado. 

Então, do ponto de vista de engenharia, o melhor caminho é pensar em dois alvos possíveis. Se você quer reproduzir o “espírito Dynamo” acadêmico, você implementa um KV store AP, com quóruns configuráveis e reconciliação de conflitos no read path. Se você quer algo mais próximo do DynamoDB atual, você implementa um serviço de tabela gerenciado, com **hash partitioning**, **replicação multi-AZ**, **consenso por partição**, leitura forte opcional e mecanismos agressivos contra hotspots. O segundo é o que mais se encaixa no seu pedido. 

A base do sistema é o **modelo de dados orientado a item**. Cada item tem uma primary key composta por **partition key** ou por **partition key + sort key**. No DynamoDB, o valor da partition key é usado como entrada para uma função de hash interna; esse hash, e o sort key quando existe, determina onde o item será armazenado. A tabela é dividida em múltiplas partições para atender requisitos de throughput e armazenamento; no paper de 2022, cada partição cobre uma **faixa disjunta e contígua do key-range**, embora o roteamento lógico comece no hash da partition key. Para construir isso do zero, o desenho correto é: você define um espaço de chaves lógico (tipicamente hash de 64 ou 128 bits), particiona esse espaço em ranges, e mantém um **partition map** em um serviço de metadados. O request router consulta esse mapa e encaminha cada operação para o grupo de replicação da partição correta. ([Documentação AWS][1])

Em termos de **System Design**, o núcleo deve ter pelo menos cinco subsistemas. Primeiro, um **request routing service**: autentica, autoriza, aplica rate/admission control e resolve a rota via metadata. Segundo, um **metadata service**: mantém a tabela de mapeamento de ranges → partições → réplicas. Terceiro, os **storage nodes**, que armazenam os dados e hospedam réplicas de várias partições. Quarto, um **autoadmin/control plane**, que monitora saúde, executa split/merge/migration de partições e substitui réplicas ruins. Quinto, um subsistema de **admission control/capacidade**, para impedir sobrecarga e lidar com workloads desbalanceados. Esse decomposition é muito próximo do descrito no paper do DynamoDB 2022. 

Para o **caminho de escrita**, o design moderno mais sólido é: cada partição pertence a um **replication group** com múltiplas réplicas distribuídas em AZs diferentes. Esse grupo usa **Multi-Paxos** (ou Raft, se você estiver implementando do zero e quiser reduzir complexidade) para eleger um líder e serializar writes. No DynamoDB atual, só o **líder** da partição serve writes e leituras fortemente consistentes; quando recebe um write, ele gera um registro no **write-ahead log (WAL)**, envia esse log às réplicas e só confirma a operação quando um **quórum** persiste o registro localmente. Isso é uma arquitetura CP por partição, não leaderless. Para um clone from scratch, esse é o desenho mais pragmático: write = append no WAL do líder, replicate log entries, commit em quorum, aplicar no armazenamento local, responder ao cliente. 

Para o **caminho de leitura**, você precisa suportar dois modos. O modo **strongly consistent** deve ler do líder (ou de uma réplica que tenha comprovadamente aplicado ao menos o commit index exigido). O modo **eventually consistent** pode ler de qualquer réplica, aceitando staleness. Isso espelha o comportamento documentado: no DynamoDB, tabelas e LSIs suportam leitura eventual e forte; GSIs e streams são apenas eventualmente consistentes. Para um sistema próprio, isso implica que seu protocolo de leitura precisa carregar um read timestamp, term/index, ou lease de liderança para garantir linearizability nas strong reads. ([Documentação AWS][2])

Agora, sobre **quóruns**, há duas leituras diferentes do problema. No **Dynamo original**, quórum é exposto de forma clássica via parâmetros **N, R, W**: N é o fator de replicação; R, o mínimo de réplicas para um read; W, o mínimo para um write; e configurar **R + W > N** produz um sistema “quorum-like”. Esse modelo vem com latência dependente da réplica mais lenta dentre as necessárias e, em caso de falha, o sistema usa **sloppy quorum**: lê/escreve nos primeiros N nós saudáveis, mesmo que não sejam exatamente os donos naturais da chave, e depois usa hinted handoff. ([All Things Distributed][3])

Já em um **DynamoDB-like moderno**, o quórum existe, mas fica “embutido” no protocolo de consenso do grupo de replicação. O paper de 2022 descreve que um write é confirmado quando um quórum persiste o WAL, e afirma que, no caso de uma partição regional, um **healthy write quorum** consiste em **dois de três réplicas em AZs diferentes**. Em outras palavras: do ponto de vista do produto, você não expõe R/W ao cliente; do ponto de vista interno, você ainda depende de quórum para commit. Se você estiver construindo do zero para uso real, esta abordagem é superior para oferecer semântica previsível e reduzir complexidade na camada de aplicação. 

Sobre **replicação multi-AZ**, o requisito fundamental é isolar falha de rack/host/AZ sem perder write availability em falhas simples. A documentação oficial diz que as partições do DynamoDB são automaticamente replicadas em múltiplas Availability Zones dentro da região. O paper de 2022 mostra a forma prática disso: três réplicas por partição em AZs distintas, com quórum 2/3 para write. Em um design próprio, a topologia mínima recomendada é exatamente essa: **3 réplicas / 3 AZs / 1 líder + 2 followers**, com WAL replicado, failover controlado por lease e detecção de falha que evite eleições espúrias. ([Documentação AWS][1])

No nível de **Low Level Design**, cada réplica de partição deveria ter pelo menos: um módulo de **WAL append**, um módulo de **replication sender/receiver**, um **state machine applier**, um **storage engine local** (LSM-tree é a escolha mais comum em KV stores; o paper de 2022 menciona B-tree para as réplicas de storage), um **lease manager**, um **failure detector**, e um **snapshot/checkpoint manager**. O líder precisa manter também um **replication progress table** por follower (match index, next index, lag, health). O request router, por sua vez, precisa de um cache local do partition map e de lógica para invalidar/recarregar rotas quando uma partição sofre split, move ou failover. O próprio paper de 2022 enfatiza que os routers dependem fortemente do metadata map e que cache ruim pode desestabilizar o sistema. 

O ponto mais delicado do seu tema é **hot partitions**. A documentação oficial é clara: um mau desenho de partition key pode criar partições “quentes”, gerando throttling e uso ineficiente da capacidade. O problema estrutural é simples: você particiona pelo hash da partition key; se poucas chaves concentram muito tráfego, poucas partições recebem a maior parte das requisições. No DynamoDB, isso é tratado em três camadas: boa modelagem de chave, burst capacity e adaptive capacity. Para um sistema from scratch, você deve tratar isso desde o início como problema de **roteamento + modelagem + controle de admissão**, não apenas como “mais máquinas”. ([Documentação AWS][4])

A primeira defesa é **key design**. Se o acesso é uniformemente distribuído, o hash cumpre seu papel. Se não é, você precisa introduzir **write sharding** deliberado: por exemplo, transformar uma chave lógica quente (`customer#123`) em várias chaves físicas (`customer#123#00..0F`) e agregar no read path. A própria documentação da AWS insiste que você deve projetar a aplicação para atividade uniforme entre partition keys. Em termos de produto, isso significa que seu SDK e seu modelador de acesso deveriam expor padrões explícitos para random suffixing, time bucketing, tenant bucketing e segmentação de item collections. ([Documentação AWS][5])

A segunda defesa é **adaptive capacity**. Externamente, a documentação do DynamoDB descreve adaptive capacity como um mecanismo que aumenta automaticamente a throughput capacity de partições mais quentes, desde que o tráfego total não exceda a capacidade total da tabela nem o máximo da partição. A mesma documentação afirma que, se alguns itens recebem tráfego desproporcional, o sistema pode rebalancear de modo que itens muito acessados não fiquem na mesma partição, chegando até a isolar um item muito quente em uma partição própria. Também informa, como referência de implementação atual, que uma partição individual sofre throttling acima de **3000 reads** ou **1000 writes** por segundo, e que esse mesmo teto é o máximo por item isolado quando adaptive capacity o separa. Esses números são do serviço da AWS, não leis universais; para o seu sistema, eles servem como baseline de engenharia, não como regra obrigatória. ([Documentação AWS][6])

A terceira defesa, mais sofisticada, é o que o paper de 2022 chama de **Global Admission Control (GAC)**. Isso é especialmente relevante porque resolve uma limitação clássica do adaptive capacity reativo. O paper afirma que o DynamoDB introduziu adaptive capacity para lidar com picos duradouros e workloads skewed, mas depois o substituiu internamente por GAC: um serviço centralizado em **token buckets** que rastreia o consumo total de capacidade da tabela e distribui tokens aos request routers, permitindo que cargas não uniformes atinjam o máximo suportado por partições sem prender a decisão de admissão a um orçamento rígido por partição. Esse é um insight arquitetural muito importante: se você acopla demais “capacidade permitida” à partição, você agrava hot spots e throughput dilution; se você controla admissão no front door (router) com visão global, você preserva isolamento sem sufocar partições quentes desnecessariamente. 

Na prática, para construir isso do zero, eu usaria uma evolução em três etapas. Primeiro, um **MVP** com partições estáticas, 3 réplicas por partição, Raft/Multi-Paxos por grupo, e sem rebalancing automático além de split manual. Segundo, uma versão com **split automático por tamanho e por throughput**, metadata service robusto e migration online. Terceiro, uma versão com **admission control global**, burst budget, detecção automática de hot keys e isolamento de itens quentes. Isso segue a mesma trajetória conceitual narrada no paper do DynamoDB: partição como unidade de escala, depois mitigação de skew, depois desacoplamento do admission control rígido por partição. 

Há também um ponto de LLD que costuma ser subestimado: **split/merge de partição sem downtime**. Quando uma partição cresce demais em storage ou throughput, você precisa criar partições-filhas, atualizar metadata e migrar tráfego gradualmente. O paper de 2022 afirma que partições podem ser divididas e migradas elasticamente à medida que a tabela cresce ou a carga aumenta. Em implementação própria, isso exige um protocolo de reconfiguração: congelar o range lógico, criar filhas, copiar snapshot + tail do WAL, publicar nova versão do partition map, permitir dual-read/dual-write transitório se necessário, e invalidar caches dos routers. Sem isso, sua escalabilidade horizontal quebra exatamente no momento de maior crescimento. 

Se você quiser aproximar-se mais do **Dynamo original** (e não do DynamoDB moderno), a arquitetura muda bastante. Você abandona líder por partição, usa **consistent hashing com virtual nodes**, define uma preference list de N nós por chave, usa **R/W** configuráveis, aplica **sloppy quorum** sob falha, mantém **hinted handoff** para reentrega posterior e usa **vector clocks** para capturar causalidade e devolver múltiplas versões em conflitos. Isso produz um sistema mais “always writeable”, mais disponível para escrita em condições degradadas, mas empurra resolução de conflitos para a aplicação e complica o modelo mental dos clientes. ([All Things Distributed][3])

Portanto, a recomendação arquitetural, se o objetivo é um serviço realmente utilizável e previsível, é esta: construa um **DynamoDB-like moderno**, não uma cópia do Dynamo de 2007. Em termos práticos, isso significa: particionamento por hash da partition key; ranges lógicos mantidos em metadata; replication groups por partição; 3 réplicas em AZs distintas; líder por partição; WAL + quorum de commit; strong read no líder, eventual read em qualquer réplica; autosplit; hot key detection; admission control global; autoadmin para healing e rebalance. Esse conjunto é o ponto de equilíbrio mais realista entre disponibilidade, previsibilidade, simplicidade operacional e escalabilidade. 

Se quiser, no próximo passo eu posso transformar isso em uma arquitetura completa de implementação com:

1. diagrama de componentes,
2. protocolo de write/read em pseudofluxo,
3. estrutura de classes/módulos (LLD),
4. e uma versão “AWS-native” desse mesmo sistema.

[1]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/HowItWorks.Partitions.html "Partitions and data distribution in DynamoDB - Amazon DynamoDB"
[2]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/HowItWorks.ReadConsistency.html "DynamoDB read consistency - Amazon DynamoDB"
[3]: https://www.allthingsdistributed.com/files/amazon-dynamo-sosp2007.pdf "Microsoft Word - sosp067-decandia1.doc"
[4]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-partition-key-uniform-load.html "Designing partition keys to distribute your workload in DynamoDB - Amazon DynamoDB"
[5]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/bp-partition-key-design.html "Best practices for designing and using partition keys effectively in DynamoDB - Amazon DynamoDB"
[6]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/burst-adaptive-capacity.html "DynamoDB burst and adaptive capacity - Amazon DynamoDB"

Para aprofundar “de verdade” na arquitetura do DynamoDB, vale tomar como base primária o paper de 2022 (USENIX ATC) porque ele descreve explicitamente a arquitetura interna moderna — e deixa claro que o DynamoDB “herdou o nome”, mas não a arquitetura do Dynamo de 2007. 

1. Objetivos de produto que moldam a arquitetura (por que o desenho é assim)

O DynamoDB foi otimizado para (a) latência baixa e previsível em escala, (b) alta disponibilidade e durabilidade, (c) experiência “single-tenant” sobre uma implementação multi-tenant, e (d) operação totalmente gerenciada, com automação de provisionamento/recuperação/upgrade/backups. O paper afirma como objetivo “completar todas as requisições com latências de poucos milissegundos (low single-digit ms)” e enfatiza “latências previsíveis” mesmo quando tabelas crescem de MB para centenas de TB. 

Essa combinação (previsibilidade + multi-tenant + “serverless/managed”) empurra o projeto para três escolhas arquiteturais-chave:

a) A API e o modelo de acesso são deliberadamente restritos (Get/Put/Query com chaves), porque isso permite caminhos de execução altamente otimizados e previsíveis em p99/p999. 
b) A unidade primária de escala é “partition” (partição interna), com automação de split/repartition, roteamento por metadados e replicação multi-AZ. 
c) Para consistência forte (quando solicitada), o DynamoDB moderno usa consenso/leader por grupo de replicação (não é o modelo “leaderless + R/W tunável” do Dynamo 2007). 

2. Componentes “macro” (microservices) e responsabilidades

O paper descreve que o DynamoDB é composto por “dezenas de microservices” e destaca como centrais: (1) serviço de metadados, (2) request routing service (roteadores), (3) storage nodes (nós de armazenamento) e (4) autoadmin (controle/automação). 

Na prática, você pode pensar em dois planos: data plane e control plane.

Data plane (caminho do request):
• Request routers: fazem autenticação/autorização e encaminham a requisição para os nós corretos (inclui roteamento e, como veremos, rate/admission control). 
• Storage service: frota de storage nodes; cada node hospeda muitas réplicas de partições diferentes (multi-tenant “na veia”). 
• Replication group por partição: conjunto de réplicas (normalmente 3 em AZs diferentes) que armazenam os dados/commit log e participam do consenso. 

Control plane (automação/gerência):
• Metadata service: mantém informação de roteamento (tabelas, índices, replication groups, etc.). 
• Autoadmin: “sistema nervoso central”; monitora saúde de frota e de partições, executa requests de control plane, substitui réplicas ruins, faz scaling, split/move, etc. 

3. Partições: o que são, como os dados são distribuídos, e por que isso importa

DynamoDB armazena dados em “partitions” internas. A documentação oficial define partição como uma alocação de storage (SSD) replicada automaticamente em múltiplas AZs na região. ([Documentação AWS][1])

A distribuição de itens começa no partition key: o valor do partition key entra em uma função de hash interna; o hash determina a partição (e com sort key, o par hash+sort define a posição). Isso aparece tanto no Developer Guide quanto no paper. ([Documentação AWS][1])

O paper adiciona um detalhe importante de “representação física”: uma tabela é dividida em múltiplas partições e cada partição “hosteia uma parte disjunta e contígua do key-range” da tabela, e cada partição tem múltiplas réplicas distribuídas em AZs diferentes. 
Na prática, isso é compatível com o modelo “hash partitioning + mapeamento para ranges/owners” usado por vários sistemas: você tem um espaço lógico de chaves e um mapa (metadata) que diz qual replication group atende aquele range.

4. Replicação + consenso: replication group, Multi-Paxos, líder por partição

Aqui está a principal diferença para o Dynamo 2007.

No DynamoDB moderno, as réplicas de uma partição formam um replication group que usa Multi-Paxos para eleição de líder e consenso. Um líder mantém liderança renovando um lease; e apenas o líder serve writes e leituras fortemente consistentes. 

Write path (interno, de forma simplificada):

1. Router encaminha a operação para o líder da partição.
2. O líder gera um registro de write-ahead log (WAL) e replica para as réplicas.
3. O write é reconhecido quando um quórum persiste o log localmente. 

Read path:
• Eventually consistent: qualquer réplica pode servir.
• Strongly consistent: o líder serve (e isso é explicitamente afirmado no paper). 

Do ponto de vista de LLD, isso implica que cada replica precisa de: persistência de WAL, mecanismo de replicação/ack, e aplicação ordenada das entradas (state machine). O paper também afirma que as storage replicas mantêm “write-ahead logs e a B-tree que armazena o key-value”. 

5. “Log replicas”: um truque arquitetural para disponibilidade/durabilidade

Um detalhe bem característico do DynamoDB (paper 2022) é a existência de “log replicas” adicionais. Elas são “análogas a acceptors em Paxos” e “não armazenam os dados key-value”; persistem apenas entradas recentes do WAL. 

Por que isso existe? Porque reconstruir uma storage replica “completa” pode levar minutos (cópia de B-tree + WAL). Já adicionar uma log replica leva segundos, pois só precisa copiar WAL recente e não a B-tree. 
Em termos de disponibilidade, isso permite “curar” rapidamente um replication group que perdeu uma réplica, mantendo quórum de write sem esperar a reconstrução completa.

O paper descreve explicitamente a condição: para DynamoDB, um write quorum saudável “consiste em 2 de 3 réplicas em AZs diferentes”; se uma réplica fica irresponsiva, o líder adiciona uma log replica para recuperar rapidamente o quórum e minimizar indisponibilidade de writes/consistent reads. 

6. Detecção de falhas e “gray failures” (o que quebra sistemas distribuídos na prática)

Em sistemas com líder + lease, failover mal-feito vira indisponibilidade.

O paper detalha que um novo líder precisa esperar expirar o lease do antigo antes de servir tráfego, o que pode gerar alguns segundos de indisponibilidade para writes/consistent reads. Isso torna failure detection “rápida e robusta” um componente crítico, e o texto discute “gray network failures” (quando parte do sistema não consegue falar com o líder, mas outras partes conseguem). 

Esse ponto é essencial para um “DynamoDB-like”: você não está só lidando com crash-stop; você está lidando com degradação parcial e assimetria de conectividade, que causa falsos positivos e eleições desnecessárias.

7. Metadata e roteamento: MemDS e o problema de “cascading failures”

O roteamento depende de metadados (qual nó hospeda qual partição/replica líder). Em escala, metadados viram gargalo e fonte de instabilidade.

O paper descreve um problema concreto: se o cache local dos request routers fica inefetivo, a taxa de lookups de metadata dispara e pode causar “cascading failures”. Para mitigar risco e custo, DynamoDB construiu um datastore in-memory chamado MemDS, que replica metadados em memória por toda a frota e escala horizontalmente para a taxa de requests do sistema. 

Ele também descreve o detalhe de estrutura de dados: MemDS encapsula uma “Perkle tree” (híbrido de Patricia + Merkle) que suporta lookup por chave/prefixo e algumas operações de range. 
Outro detalhe arquitetural interessante: para evitar comportamento “bi-modal” de cache (cache hit = zero tráfego no backend, cache miss = pico), eles introduzem um cache em que mesmo cache hit dispara refresh assíncrono, mantendo tráfego mais constante para MemDS e reduzindo risco de colapso quando caches ficam ruins. 

8. Escalabilidade: split por tamanho vs split por consumo (e o efeito “throughput dilution”)

A ideia de partição como unidade de escala parece simples, mas cria duas dores:

• Hot partitions: tráfego concentrado em uma região de chave.
• Throughput dilution: quando uma partição é dividida por tamanho e o throughput “alocado” é dividido igualmente, a porção quente pode acabar com menos capacidade do que antes do split. 

O paper descreve explicitamente esse problema e como ele motivou a evolução de mecanismos de controle de admissão e re-particionamento. 

No on-demand, o paper afirma que o sistema escala “splitando partições por consumo”; a decisão de split é baseada em tráfego, e o ponto de split no key-range é escolhido com base na distribuição de chaves observada (proxy para o padrão de acesso), mais efetivo do que dividir no “meio do range”. 

9. Admission control e “hot partitions”: de token buckets locais ao Global Admission Control (GAC)

Você pediu explicitamente “hot partitions” e “adaptive capacity”. Aqui é onde a arquitetura fica mais rica.

Externamente (docs), o DynamoDB fala de:
• Burst capacity: acumular capacidade não usada por até 5 minutos e usar em picos. ([Documentação AWS][2])
• Adaptive capacity: reequilibrar para acomodar padrões desiguais, isolando itens quentes quando possível e reduzindo throttling, respeitando a capacidade total da tabela e limites por partição. ([Documentação AWS][2])
E há limites por partição citados na doc: 3.000 RCUs/s e 1.000 WCUs/s por partição (com observações sobre tamanho do item) e throttling acima disso. ([Documentação AWS][2])

Internamente (paper), eles contam a evolução:
• No começo, a admissão era acoplada à partição e ao nó, com token buckets por partição e por nó; bursting retinha capacidade não usada por até 300 segundos. 
• Adaptive capacity melhorou, mas era reativa (entrava depois do throttling).
• Para “desacoplar” admissão da partição e permitir que partições “burst always” sem perder isolamento, o DynamoDB substituiu adaptive capacity por Global Admission Control (GAC): um serviço central que rastreia o consumo total (tokens) e abastece token buckets locais nos request routers; além disso, eles mantêm token buckets por partição como defense-in-depth para evitar que uma aplicação consuma recursos excessivos dos storage nodes. 

Essa decisão é bem profunda do ponto de vista de arquitetura: em vez de “cada partição decide sua própria admissão com orçamento rígido”, você passa a ter um controle global que distribui tokens e deixa a partição usar capacidade ociosa quando existe, sem sacrificar isolamento entre workloads.

10. Durabilidade: WAL em 3 réplicas + arquivamento em S3 + verificação contínua

O paper é explícito: write-ahead logs são “centrais” para durabilidade e crash recovery; ficam armazenados nas três réplicas de cada partição e são periodicamente arquivados no S3 (11 nines). 

Eles também descrevem mecanismos de integridade/defense-in-depth: arquivos de log e manifest são enviados com checksum; agentes verificam integridade inclusive baixando logs já arquivados para comparar com a cópia local; e há scrub/verification comparando checksums do “replica live” com snapshots gerados a partir dos logs arquivados. 

Backups e PITR: o paper afirma que backups/restores não afetam performance/availability porque são construídos usando WAL arquivado no S3; backups são consistentes (multi-partição) até o segundo; e o point-in-time restore permite restaurar qualquer ponto nos últimos 35 dias, usando snapshots + WAL conforme necessário. 

11. Transações (ACID): request router → transaction coordinator → storage nodes, com timestamp ordering e 2 fases

Aqui eu recomendo usar o paper específico de transações (Amazon Science, 2023), porque ele detalha o protocolo.

Arquitetura: um request router recebe a operação transacional, autentica/autorização e encaminha para um fleet de transaction coordinators; o coordinator quebra a transação em operações por item e executa um protocolo distribuído com os storage nodes que detêm esses itens. 

Ordem/serializabilidade: o coordinator atribui timestamps às transações (timestamp ordering) e, desde que elas “pareçam executar no seu timestamp”, serializabilidade é alcançada. O paper diz que os clocks dos coordinators são sincronizados via AWS time-sync service (na ordem de poucos microsegundos), mas mesmo assim mensagens podem chegar fora de ordem; os storage nodes lidam com isso armazenando timestamps. 

Write transactions: o paper descreve um protocolo em duas fases (prepare/commit). Na fase prepare, o coordinator envia mensagens aos “primary storage nodes” dos itens; cada storage node aceita se precondições/sistema forem satisfeitos, se o timestamp for maior que o “last write timestamp” do item, e se não houver outra transação concorrente já aceita para o mesmo item; se todos aceitam, o coordinator comita e os storage nodes aplicam as writes e atualizam timestamps. 
O paper também descreve um truque para deletes: em vez de tombstones por item, mantém um “partition-level max delete timestamp”, para eficiência. 

Read transactions: para evitar “transformar reads em writes”, eles usam um protocolo “writeless” em duas fases: na primeira fase, lê valores e LSN (log sequence number) comprometido; na segunda, relê e valida que os LSNs não mudaram; caso mudem, rejeita. 

Esse conjunto dá uma visão bem concreta de LLD: existe um coordenador, existe um ledger/metadata de transação em voo (o paper descreve persistência de metadados por transação in-flight) e existe lógica de detecção/rejeição de conflitos distribuídos por item. 

12. Índices secundários (GSI): um “store” separado com partições próprias e modelo de projeção

No DynamoDB, GSI é um mecanismo de “replicação parcial” de atributos para uma estrutura organizada por uma chave alternativa.

A doc oficial diz: um GSI contém uma seleção de atributos do item da tabela-base, mas organizados por uma primary key diferente; toda GSI precisa de partition key (e sort key opcional); e queries em GSI não conseguem “buscar atributos no base table” — só o que foi projetado (projected attributes). ([Documentação AWS][3])

A doc também explicita que o throughput provisionado do GSI é separado do throughput da tabela-base (em provisioned), e que writes na tabela atualizam os GSIs também. ([Documentação AWS][3])
E a doc de partições reforça: GSIs também são compostos de partições, e os dados do índice são armazenados separadamente da base table. ([Documentação AWS][1])

Arquiteturalmente, isso significa que (i) o write path tem um fan-out interno para manter índice e base consistentes (ao menos eventual/assíncrono em muitos cenários), e (ii) o índice tem seus próprios hotspots, pois tem sua própria partition key e seu próprio particionamento.

13. Streams: shards, retenção, e garantias de ordem “por shard”

O DynamoDB Streams é CDC (change data capture) com sharding.

A doc oficial diz que stream records são organizados em shards; cada shard é um container de múltiplos records; records em um shard são removidos após 24h; shards podem splitar automaticamente em resposta a alta atividade de writes; e, por haver lineage (parent/child), a aplicação precisa processar parent antes de child para manter ordem correta (o adapter do Kinesis pode tratar isso). ([Documentação AWS][4])

Isso é importante porque as garantias de ordenação são, na prática, limitadas ao contexto do shard/lineage: você ganha paralelismo, mas não uma ordem total global.

14. Global Tables (multi-região): replicação, consistência e resolução de conflitos

As docs oficiais descrevem global tables como replicação entre regiões (réplicas em ≥2 regiões) e dizem que writes em uma região são automaticamente replicados para as demais. ([Documentação AWS][5])

Para consistência, a doc de global tables (versão atual) diz que MREC (eventual multi-região) replica assincronamente “tipicamente em ~1s ou menos”. ([Documentação AWS][5])
Quanto a conflitos, a doc também afirma explicitamente que global tables usam “last writer wins” para reconciliação entre updates concorrentes em regiões diferentes, para convergir a um estado onde todas as réplicas ficam idênticas (best effort para determinar o último writer). ([Documentação AWS][6])

Fechando: o “modelo mental” correto da arquitetura interna

Se eu resumir o DynamoDB moderno em uma frase de arquitetura: é um serviço de tabela/itens particionado, com roteamento por metadados altamente escalável (MemDS + caches), onde cada partição é um replication group multi-AZ com líder e consenso (Multi-Paxos + leases), writes são WAL-replicated e commitam em quórum, consistent reads passam pelo líder, eventual reads podem ir a qualquer réplica; e o sistema “sobrevive” a skew/hotspots e multi-tenancy com admission control global (GAC) e automação agressiva de split/move/heal no autoadmin. 

Se você quiser, eu aprofundo ainda mais em um desses eixos (com nível LLD/pseudocódigo e estruturas de dados):
A) protocolo de replicação/consenso + leases + failover/gray failures,
B) metadata/routing (MemDS/Perkle/cache strategy),
C) escalabilidade/hot partitions (GAC + split-for-consumption + limites por partição),
D) transações (timestamp ordering + 2-phase + leituras com LSN).

[1]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/HowItWorks.Partitions.html "Partitions and data distribution in DynamoDB - Amazon DynamoDB"
[2]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/burst-adaptive-capacity.html "DynamoDB burst and adaptive capacity - Amazon DynamoDB"
[3]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/GSI.html "Using Global Secondary Indexes in DynamoDB - Amazon DynamoDB"
[4]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Streams.html "Change data capture for DynamoDB Streams - Amazon DynamoDB"
[5]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/V2globaltables_HowItWorks.html "How DynamoDB global tables work - Amazon DynamoDB"
[6]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/globaltables_HowItWorks.html "Global tables: How it works - Amazon DynamoDB"

A arquitetura “real” do DynamoDB moderno pode ser entendida como um data plane extremamente otimizado (para latência previsível) acoplado a um control plane altamente automatizado (para gestão de partições, healing e evolução contínua). O paper do DynamoDB (USENIX ATC 2022) é a melhor referência primária para isso e, inclusive, enfatiza que o DynamoDB “compartilha pouco da arquitetura” do Dynamo de 2007 (apesar do nome). 

1. Visão de sistema: quem são os componentes e o que cada um faz

Em alto nível, o DynamoDB é composto por “dezenas de microservices” e a espinha dorsal é formada por quatro blocos: (i) request routers, (ii) um serviço de metadados, (iii) uma frota de storage nodes (onde vivem as réplicas de partições) e (iv) um subsistema de autoadmin (automação operacional). 

A separação mais útil para raciocinar (system design) é:

Data plane (por request, no caminho crítico):

* Request Router: autentica, autoriza, aplica limites/admission control, resolve roteamento para a partição correta e encaminha para o líder ou para uma réplica adequada. 
* Storage Nodes: hospedam “storage replicas” (réplicas completas que mantêm dados + WAL) de muitas partições diferentes, o que dá multi-tenancy no nível do nó. 
* (Opcional mas importante) Log Nodes: hospedam “log replicas”, que persistem WAL recente sem armazenar a B-tree completa, acelerando recuperação de quórum. 

Control plane (gestão contínua, fora do hot path):

* Metadata Service: mantém o “mapa” de partições e seus replication groups/owners; ele precisa escalar na mesma ordem de grandeza do throughput do serviço, porque roteadores dependem dele. 
* Autoadmin: executa split/move de partições, substitui réplicas ruins, gerencia deploys sem janelas de manutenção e orquestra healing/failover. 

2. Partições: o modelo de distribuição e por que ele existe

O DynamoDB “esconde” particionamento do usuário, mas internamente ele é a unidade primária de escalabilidade. A documentação descreve partição como uma alocação de storage (SSD) automaticamente replicada em múltiplas AZs; e também diz que o serviço aloca partições adicionais quando (a) você aumenta throughput provisionado além do que as partições existentes suportam ou (b) quando uma partição enche e precisa de mais storage. ([Documentação AWS][1])

Distribuição por chave:

* O valor da partition key entra numa função de hash interna; o hash determina a partição que armazenará o item. ([Documentação AWS][1])
* Para chave composta (partition + sort key), o hash continua sendo da partition key, mas itens com a mesma partition key formam uma “item collection” ordenada por sort key e otimizada para queries por range. ([Documentação AWS][1])

O paper de 2022 descreve a decomposição física como “uma tabela é dividida em múltiplas partições” e cada partição hospeda uma porção “disjunta e contígua” do key-range lógico e tem múltiplas réplicas distribuídas em AZs diferentes. 

Implicação de design: a escolha da partition key (cardinalidade, skew) é diretamente uma escolha de balanceamento de carga. O próprio Developer Guide recomenda chaves com muitos valores distintos para manter distribuição uniforme. ([Documentação AWS][1])

3. Replicação e consistência: replication group por partição, líder, quórum e caminhos de leitura

Aqui está o “coração” do DynamoDB moderno: cada partição pertence a um replication group multi-AZ e, na operação normal, há um líder por partição.

A explicação prática (e didática) aparece no blog oficial da AWS: para redundância, cada partição tem seus dados espalhados em três nós — um nó líder que recebe todos os writes e dois nós followers; leituras fortemente consistentes (SC) vão ao líder para obter o dado mais recente, enquanto leituras eventualmente consistentes (EC) podem ir a qualquer um dos três nós. ([Amazon Web Services, Inc.][2])

O paper do DynamoDB 2022 formaliza o lado de “protocolo”: o sistema usa um replication group por partição com consenso (ele descreve liderança via lease e dependência de quórum saudável para writes e consistent reads). Ele também explicita a definição de quórum saudável para escrita no caso regional: 2 de 3 réplicas em AZs diferentes. 

Do ponto de vista “semântico” do produto, a documentação oficial é clara:

* Tabelas e LSIs suportam EC (default) e SC (via parâmetro ConsistentRead). ([Documentação AWS][3])
* GSIs e Streams são sempre eventualmente consistentes (não há SC). ([Documentação AWS][3])
* O DynamoDB garante “read-committed isolation” (leituras retornam apenas valores committed; não expõem writes que falharam). ([Documentação AWS][3])

4. Disponibilidade e falhas: leases, gray failures e “log replicas” como mecanismo de healing rápido

Com líder por partição, o risco típico é indisponibilidade durante failover: o paper descreve que o líder mantém liderança renovando um lease e que um novo líder precisa esperar expirar o lease do antigo para servir writes/consistent reads, o que pode introduzir segundos de indisponibilidade. A consequência é que failure detection precisa lidar com “gray failures” (falhas parciais e assimétricas), senão você cria eleições desnecessárias e instabilidade. 

O elemento arquitetural mais característico para reduzir indisponibilidade é o uso de “log replicas”. O paper descreve log replicas como análogas a acceptors em Paxos: elas não armazenam a B-tree de dados, apenas persistem o WAL recente. A grande vantagem operacional: adicionar uma log replica é rápido (segundos), enquanto reconstruir uma storage replica completa pode levar minutos. Isso permite recuperar quórum de write rapidamente quando uma réplica fica ruim/inacessível. 

Além disso, o DynamoDB investe em testes contínuos de resiliência: o paper menciona power-off tests regulares (desligando nós aleatoriamente com tráfego realista) e validação de integridade lógica ao final. 

5. Metadados e roteamento: MemDS, cache strategy e prevenção de cascatas

Em qualquer sistema particionado, o gargalo “invisível” tende a ser metadados. O paper relata um problema real: quando novos request routers entram ou quando caches ficam inefetivos, a taxa de lookups de metadados pode crescer abruptamente e causar instabilidade (“cascading failures”). 

A resposta arquitetural foi construir o MemDS, um datastore em memória para metadados, replicado/particionado e capaz de servir lookups na mesma ordem de grandeza do throughput do DynamoDB. O paper também descreve a estrutura usada (Perkle tree, combinando propriedades de Patricia + Merkle) e um detalhe de cache importante: mesmo cache hits podem disparar refresh assíncrono para evitar tráfego bi-modal e reduzir picos súbitos no serviço de metadados. 

System design takeaway: “metadata lookup” não é um detalhe; ele é parte do orçamento de latência e do orçamento de estabilidade. Se você desenha o sistema assumindo que cache será sempre bom, você cria um modo de falha catastrófico.

6. Escalabilidade e hot partitions: split (size/heat), limites por partição e admission control global (GAC)

Hot partition é o problema central de sistemas “hash partitioned”: se a carga se concentra em poucas keys (ou em uma item collection), você satura uma partição enquanto outras ficam ociosas. A própria doc explica que throttling ocorre quando uma partição recebe mais que 3000 reads/s ou 1000 writes/s e descreve burst/adaptive capacity como mecanismos para reduzir throttling por picos e por acesso desbalanceado. ([Documentação AWS][4])

Eixos de mitigação no DynamoDB (visão de arquitetura):

(1) Split por storage e por throughput
A doc de partições diz que o DynamoDB aloca partições adicionais quando você aumenta throughput provisionado além da capacidade atual, ou quando uma partição enche de storage. O processo é automático e transparente, mantendo a tabela disponível. ([Documentação AWS][1])

(2) “Split for heat” (adaptar-se a tráfego sustentado)
O blog oficial de scaling descreve um comportamento crucial: partições podem dividir-se “por calor” quando há tráfego alto sustentado, inclusive dividindo dentro de uma item collection usando sort key para escolher um split point. Ele também nota uma implicação: se você usa LSI, pode limitar a capacidade do sistema de se beneficiar desse split dentro de uma item collection (porque LSI acopla a coleção). ([Amazon Web Services, Inc.][2])

(3) Por que EC escala mais que SC em partição única
O mesmo blog oferece um insight de performance: como SC lê sempre do líder, o teto “por partição” tende a refletir o teto do líder; já EC pode ser distribuído pelas três réplicas, elevando a taxa possível (em teoria, 3× para reads quando todas as réplicas estão saudáveis). ([Amazon Web Services, Inc.][2])

(4) Burst capacity e adaptive capacity (visão externa) vs evolução interna
A doc diz que burst acumula até 5 minutos (300s) de capacidade não usada e pode ser consumida rapidamente em picos; e que adaptive capacity “aumenta automaticamente” a capacidade efetiva para partições quentes (desde que não exceda o total provisionado e o máximo por partição). ([Documentação AWS][4])

O paper, por outro lado, descreve uma evolução interna mais sofisticada: inicialmente a admissão era feita no storage node com múltiplos token buckets (por partição e por nó). Depois, para lidar melhor com skew e reduzir limitações de “bursts só quando há folga no nó”, o DynamoDB introduziu um Global Admission Control (GAC), que mantém contabilidade de consumo total e distribui tokens aos request routers; ainda assim, mantém limites por partição como defense-in-depth para proteger storage nodes. 

System design takeaway: a “capacidade” não é só particionamento físico; é também política de admissão. GAC é, essencialmente, um desacoplamento entre “onde está o dado” e “onde decido permitir o tráfego”, para reduzir throttling artificial e, ao mesmo tempo, preservar isolamento multi-tenant.

7. Durabilidade e correção: WAL replicado, S3 como camada de retenção e defesa contra corrupção silenciosa

No DynamoDB, o write-ahead log (WAL) é a peça central de durabilidade e recovery. O paper descreve que logs são mantidos nas storage replicas e também arquivados periodicamente no S3 (usando as durabilidades do S3). 

Para correção, um tema forte do paper é “silent data errors”: corrupção silenciosa por falhas de mídia/CPU/memória que não se manifesta como crash. A abordagem é “defense in depth” com checksums e validações em múltiplos pontos, incluindo verificação de integridade de logs/manifests e checagens contínuas. 

Backups e PITR também são ancorados em snapshots + WAL: o paper explica que PITR permite restaurar para um ponto nos últimos 35 dias; snapshots periódicos são gerados e enviados ao S3, e o restore aplica logs até o timestamp desejado. 

8. Índices secundários: GSI/LSI como “tabelas derivadas” e a consequência em consistência e custo

Do ponto de vista de arquitetura, um GSI é uma estrutura separada, com partições próprias e storage separado do base table (a doc diz isso explicitamente). ([Documentação AWS][1])

Do ponto de vista de semântica e custo operacional:

* GSIs são atualizados de forma eventualmente consistente; a doc diz que a propagação ocorre tipicamente em frações de segundo, mas pode atrasar em falhas; portanto a aplicação precisa tolerar staleness em queries no GSI. ([Documentação AWS][5])
* Em provisioned mode, GSI tem RCUs/WCUs separados; e se o GSI não tiver write capacity suficiente para acompanhar as atualizações disparadas pelo base table, os writes na tabela podem ser throttled. Isso é “write amplification” explícita: cada write pode virar múltiplos writes internos (tabela + índices). ([Documentação AWS][5])
* Por design de produto, SC não é suportado em GSIs, apenas em tabelas e LSIs. ([Documentação AWS][3])

System design takeaway: índices no DynamoDB não são “metadados”; são pipelines de replicação derivada com seu próprio particionamento, seus próprios hotspots e seus próprios limites de capacidade.

9. DynamoDB Streams (CDC): sharding, retenção e garantias de ordem “por shard”

Streams são o mecanismo de change data capture do DynamoDB. A documentação descreve que a retenção é de 24 horas (e que, ao desabilitar o stream, ele ainda fica legível por 24 horas antes de expirar). ([Documentação AWS][6])

A doc também descreve a dinâmica de shards com “parent/child”: você pode descobrir shards filhos a partir de um parent shard via DescribeStream + ShardFilter, e consumidores devem transicionar do shard pai para os filhos respeitando lineage. Isso importa porque shards podem mudar ao longo do tempo (por splits) e você precisa manter consistência do processamento por sequência. ([Documentação AWS][6])

Além disso, streams são eventualmente consistentes (mesma restrição de consistência da doc de read consistency). ([Documentação AWS][3])

10. Global Tables (multi-região): replicação assíncrona e resolução de conflitos “last writer wins”

Global Tables implementa multi-active replication entre regiões, mas com consistência eventual. A doc de read consistency afirma que alterações são replicadas “tipicamente dentro de um segundo” e que a consistência é eventual. ([Documentação AWS][3])

Quanto a conflitos, a doc é explícita: quando o mesmo item é atualizado em regiões diferentes aproximadamente ao mesmo tempo, a reconciliação é “last writer wins” com best effort para determinar o último writer; todas as réplicas convergem para um estado idêntico. ([Documentação AWS][7])

Ela também aponta o que isso significa para system design: para evitar conflitos, você pode forçar writes em uma região (active-passive), particionar usuários por região (odd/even), e evitar updates não idempotentes do tipo “x = x + 1” (preferindo writes determinísticos). ([Documentação AWS][7])

11. Transações: como o DynamoDB adiciona ACID sem “virar um RDBMS”

O DynamoDB adicionou transações mantendo o modelo de key-value e evitando os custos típicos de locking pesado. O paper de transações (USENIX ATC 2023) descreve que o sistema usa um protocolo de timestamp ordering (transações são ordenadas serialmente por timestamps) e explora a semântica de KV store para manter baixa latência. 

Arquiteturalmente, a execução passa por um transaction coordinator (um serviço/frota separada) que orquestra os nós de storage para o read-set e write-set. A serialização por timestamps garante serializabilidade desde que as operações “pareçam ocorrer” no instante do timestamp atribuído. 

De forma high-level, o desenho tem dois fluxos principais:

* Transações de escrita: um protocolo em duas fases (prepare/commit) coordenado centralmente, com validações por item/partição para detectar conflitos e garantir atomicidade. 
* Transações de leitura (“writeless”): um protocolo em duas fases sem escrever “locks/ledgers” no caminho de leitura, reduzindo latência/custo; ele valida consistência (por metadados/versões) entre as duas fases e aborta se detectar interferência. 

System design takeaway: DynamoDB preserva o caminho rápido de operações single-item e adiciona transações como um “overlay” coordenado, com ordering por timestamp e validações específicas do modelo KV, em vez de replicar as técnicas clássicas de 2PL como padrão geral. 

12. O modelo mental final (em termos de arquitetura)

Se você estiver guardando só um “mapa” do DynamoDB moderno, ele seria este:

* Tabela → muitas partições; partição é unidade de escala e de isolamento parcial. 
* Partição → replication group multi-AZ com líder (writes + SC reads) e followers (EC reads). ([Amazon Web Services, Inc.][2])
* Writes → WAL + quórum; durabilidade reforçada por arquivamento/restore via S3. 
* Hotspots → mitigados por split for heat + capacidade elástica + admission control global (GAC), mantendo limites locais como proteção. ([Amazon Web Services, Inc.][2])
* Roteamento → depende criticamente de metadados (MemDS) e de cache strategy estável para evitar cascatas. 
* Features derivadas (GSI/Streams/Global Tables/Transações) → implementadas como pipelines/overlays com semânticas e limites próprios (principalmente consistência eventual fora de tabela/LSI). ([Documentação AWS][3])

Se você me disser qual “recorte” você quer priorizar para o seu objetivo de implementação (ex.: somente regional, sem Global Tables; ou com transações; ou com GSI/streams), eu consigo condensar essa arquitetura em um blueprint de system design “buildable” com decisões explícitas e trade-offs (ainda em nível high-level, sem pseudocódigo).

[1]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/HowItWorks.Partitions.html "Partitions and data distribution in DynamoDB - Amazon DynamoDB"
[2]: https://aws.amazon.com/blogs/database/part-2-scaling-dynamodb-how-partitions-hot-keys-and-split-for-heat-impact-performance/ "Scaling DynamoDB: How partitions, hot keys, and split for heat impact performance (Part 2: Querying) | AWS Database Blog"
[3]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/HowItWorks.ReadConsistency.html "DynamoDB read consistency - Amazon DynamoDB"
[4]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/burst-adaptive-capacity.html "DynamoDB burst and adaptive capacity - Amazon DynamoDB"
[5]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/GSI.html "Using Global Secondary Indexes in DynamoDB - Amazon DynamoDB"
[6]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Streams.html "Change data capture for DynamoDB Streams - Amazon DynamoDB"
[7]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/globaltables_HowItWorks.html "Global tables: How it works - Amazon DynamoDB"

O DynamoDB moderno é melhor entendido como um serviço de banco NoSQL gerenciado em que o “produto” (API simples, latência previsível, operação sem intervenção do cliente) é obtido pela combinação de um data plane extremamente enxuto com um control plane agressivamente automatizado. O paper do DynamoDB descreve que o serviço é composto por dezenas de microservices e identifica como núcleo um serviço de metadados, um serviço de request routing, a frota de storage nodes e um serviço de autoadmin, que juntos sustentam roteamento, execução no caminho crítico e toda a gestão operacional contínua. 

A unidade de escala interna é a partição. A documentação oficial define partição como uma alocação de storage para a tabela, suportada por SSD e replicada automaticamente em múltiplas Availability Zones dentro de uma região. A criação de uma tabela envolve a alocação inicial de partições suficientes para atender ao throughput provisionado e, depois disso, o DynamoDB aloca partições adicionais quando você aumenta throughput além do que as partições atuais suportam ou quando alguma partição atinge limite de storage; esse gerenciamento ocorre em background e a tabela permanece disponível. ([Documentação AWS][1]) O particionamento é dirigido pela chave: o valor da partition key alimenta uma função de hash interna e a saída determina em qual partição o item fica; em chaves compostas, itens com a mesma partition key ficam agrupados e ordenados por sort key para viabilizar queries por intervalo. ([Documentação AWS][1])

Em cima desse particionamento, cada partição forma um replication group distribuído em múltiplas AZs. O paper descreve que as réplicas de uma partição usam Multi-Paxos para eleição de líder e consenso; o líder mantém a liderança renovando um lease e, de forma crucial, apenas o líder serve writes e leituras fortemente consistentes. Quando um write chega ao líder, ele gera um registro de write-ahead log (WAL) e envia aos peers; a operação só é confirmada quando um quórum persiste esse registro localmente. Leituras eventualmente consistentes podem ser atendidas por qualquer réplica do grupo, enquanto leituras fortemente consistentes passam pelo líder, e um líder recém-eleito só começa a servir writes/consistent reads após expirar o lease do líder anterior.  Do ponto de vista do contrato exposto ao cliente, o Developer Guide reforça que tables e LSIs suportam leituras eventual (padrão) e forte (via `ConsistentRead`), enquanto GSIs e Streams ficam restritos a eventual; além disso, o DynamoDB oferece read-committed isolation, ou seja, leituras retornam apenas valores committed e não expõem efeitos de writes que falharam. ([Documentação AWS][2])

Esse desenho (líder + quórum) desloca boa parte do desafio para disponibilidade durante falhas e para “healing” rápido de grupos degradados. O paper define que a disponibilidade de escrita de uma partição depende de ter um líder saudável e um write quorum saudável; no caso regional, um write quorum saudável é “2 de 3” réplicas em AZs diferentes.  Para reduzir o tempo em que um grupo fica com quórum comprometido, o DynamoDB introduz “log replicas”: elas não armazenam a estrutura completa de dados (por exemplo, a B-tree do key-value), apenas persistem entradas recentes do WAL e são análogas a acceptors em Paxos; como não exigem copiar a árvore de dados, podem ser adicionadas em segundos para recompor quórum enquanto uma storage replica completa pode levar minutos para ser reparada. 

Em paralelo, o sistema precisa rotear cada request para a partição correta e, muitas vezes, para o líder correto. Isso torna metadados e cache de roteamento parte do orçamento de estabilidade, não só do orçamento de latência. O paper relata que, para mitigar risco de escala/availability em metadados, o DynamoDB construiu o MemDS, um datastore distribuído em memória que replica metadados por toda a frota e escala horizontalmente para atender a taxa de requests do serviço; internamente ele usa uma estrutura “Perkle” (híbrido de Patricia tree e Merkle tree) e suporta lookups por chave/prefixo e algumas operações de range. O mesmo trecho descreve uma estratégia de cache relevante: mesmo quando há cache hit no router, o sistema dispara refresh assíncrono para evitar comportamento bi-modal (cache bom = quase zero tráfego no backend; cache ruim = avalanche) e reduzir risco de falhas em cascata quando o cache degrada. 

O outro pilar de previsibilidade em escala é controle de capacidade e admissão, especialmente em workloads skewed. No nível “externo” (documentação), o DynamoDB usa burst capacity e adaptive capacity para minimizar throttling: ele retém até 5 minutos (300s) de capacidade não utilizada para absorver picos, e descreve que throttling ocorre se uma única partição exceder 3000 operações de leitura/s ou 1000 operações de escrita/s; adaptive capacity aumenta automaticamente e instantaneamente a capacidade efetiva de partições mais quentes, desde que o tráfego não exceda a capacidade total da tabela nem o máximo por partição, e pode “isolar itens frequentemente acessados” para reduzir colisões de hot items na mesma partição. ([Documentação AWS][3]) No nível “interno” (paper), a história é mais interessante: inicialmente a admissão era feita em storage nodes com token buckets por partição (alocado e burst) e por nó, com burst retido por até 300s; adaptive capacity aplicava boosts quando observava throttling sob consumo total ainda dentro do provisionado.  Em seguida, para reduzir a natureza reativa e o acoplamento “capacidade por partição = decisão de admissão”, o DynamoDB substituiu adaptive capacity por Global Admission Control (GAC): um serviço central que rastreia consumo total em “tokens”, enquanto cada request router mantém um token bucket local para decidir admissão e reabastece tokens periodicamente; ainda assim, o sistema mantém buckets por partição como defense-in-depth para evitar que um único workload consuma recursos excessivos do nó. 

Hot partitions e “split for heat” aparecem como a consequência prática do particionamento por hash e do fato de que a carga real raramente é uniforme. Um insight operacional útil, relatado em blog oficial, é que cada partição tem dados espalhados por três nós (um líder que recebe writes e dois followers), e que leituras fortemente consistentes vão sempre ao líder, enquanto leituras eventualmente consistentes podem ser distribuídas entre as três réplicas; isso muda o teto efetivo de throughput por partição dependendo do modo de leitura e do número de réplicas ativas. ([Amazon Web Services, Inc.][4]) No mesmo texto, “split for heat” é descrito como a capacidade de, sob tráfego sustentado alto em uma partição, o DynamoDB dividir essa partição em duas novas, dobrando a capacidade disponível para o subconjunto de itens que estava “quente”; o ponto de split é escolhido com base em padrões recentes de tráfego (não necessariamente no meio) e, quando não há LSI, o sistema pode inclusive dividir dentro de uma item collection usando sort key como parte do ponto de corte, enquanto a presença de LSI restringe splits para entre item collections. ([Amazon Web Services, Inc.][4]) O mesmo relato também observa que, no cutover, pode haver uma curta janela de erro interno para writes/strong reads associada à mudança de liderança para o novo líder da partição, o que é um lembrete de que “reconfiguração” é um evento real no sistema (mesmo que raro e mitigado). ([Amazon Web Services, Inc.][4])

Durabilidade e correção não ficam “implícitas” no quórum; o DynamoDB investe em redundância e verificação contínua. O paper descreve o uso extensivo de checksums para detectar silent data errors (corrupção silenciosa em storage/CPU/memória), aplicando checksums em log entries, mensagens e arquivos, e validações em transfers para impedir que erros se propaguem.  Ele também descreve logs arquivados em S3 com manifests e verificações adicionais, além de um processo de scrub/continuous verification que compara as três réplicas live e confronta o estado live com uma cópia reconstruída offline a partir do histórico de logs no S3.  Para recuperação lógica, o paper diz que backups/restores são construídos a partir de WAL arquivado no S3 e não impactam performance/availability, e que point-in-time restore permite restaurar para qualquer instante nos últimos 35 dias, combinando snapshots periódicos das partições (subidos ao S3) com aplicação de logs até o timestamp desejado.  Na dimensão de disponibilidade, o paper também relata testes regulares de resiliência (power-off tests com tráfego realista) e validação de consistência lógica ao final desses testes. 

Quando você adiciona recursos “derivados”, como GSI e Streams, é importante internalizar que eles são pipelines e estruturas próprias, com semântica e gargalos próprios. O Developer Guide deixa explícito que GSIs também são compostos por partições, com dados armazenados separadamente da base table. ([Documentação AWS][1]) E o documento de GSI descreve que índices são sincronizados automaticamente com a tabela base de forma assíncrona, em um modelo eventualmente consistente: aplicações não escrevem diretamente no índice; mudanças são propagadas normalmente em fração de segundo, mas podem atrasar em cenários de falha, e por isso o cliente deve tolerar resultados “não up-to-date”. ([Documentação AWS][5]) Do ponto de vista de capacidade, o mesmo texto explica que, em provisioned mode, a capacidade do GSI é separada da tabela base e que insuficiência de write capacity no índice pode levar a throttling de writes na tabela base (porque o write “real” inclui também manter o índice). ([Documentação AWS][5])

DynamoDB Streams, por sua vez, é CDC em cima das mudanças de itens: a documentação descreve um log com retenção de até 24 horas, contendo uma sequência ordenada de modificações em nível de item, com garantias de que cada record aparece exatamente uma vez no stream e que, para cada item, os records aparecem na mesma sequência das modificações reais. ([Documentação AWS][6]) O stream é particionado em shards efêmeros que podem splitar automaticamente para aumentar paralelismo sob alto volume de writes; shards têm lineage (parent/child), e consumidores devem processar o parent antes dos children para manter ordem. ([Documentação AWS][6])

Na camada multi-região (Global Tables), o “high level” é replicação automática entre réplicas regionais, mas a consistência e a resolução de conflitos definem o comportamento real. A documentação descreve que conflitos entre updates concorrentes do mesmo item em regiões diferentes são reconciliados com “last writer wins”, e sugere práticas para evitar conflitos (por exemplo, restringir writes a uma região, particionar usuários por região, e evitar updates não idempotentes do tipo `x = x + 1`). ([Documentação AWS][7]) A documentação atual também formaliza dois modos: multi-Region eventual consistency (MREC), com replicação assíncrona tipicamente em ~1s e resolução LWW por timestamp interno, e multi-Region strong consistency (MRSC), em que writes são replicados de forma síncrona para pelo menos uma outra região antes de retornar sucesso e em que o desenho envolve exatamente três regiões, com opção de “witness” gerenciado pela AWS. ([Documentação AWS][8])

Transações são o exemplo de como o DynamoDB adiciona uma feature “pesada” sem transformar o caminho comum (Get/Put) em algo caro. O paper de transações descreve que transações são submetidas como uma única requisição (single-shot), são coordenadas por uma frota de transaction coordinators, e usam um protocolo de timestamp ordering para definir a ordem serial; o sistema evita locks e não introduz MVCC (permanece single-version), preferindo um controle otimista e mantendo operações não transacionais no caminho direto aos storage nodes (bypass do coordinator), mas ainda serializadas em relação a transações multi-item.  Em termos de system design, a leitura correta é: transações existem como um “overlay” coordenado, com um mecanismo de ordenação global (timestamps) e participação dos storage nodes por item, preservando o princípio arquitetural de desempenho previsível para as operações mais frequentes. 

Juntando tudo em um único modelo mental: o DynamoDB escala e mantém previsibilidade porque reduz o hot path a roteamento determinístico + execução em partição, porque cada partição é um replication group multi-AZ com líder (writes/strong reads) e followers (eventual reads), porque o sistema trata metadados e admissão como problemas de primeira classe (MemDS/Perkle/cache e GAC/token buckets), e porque o control plane (autoadmin) está constantemente reconfigurando e curando o sistema (splits, relocations, healing com log replicas) sem exigir janelas de manutenção. 

[1]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/HowItWorks.Partitions.html "Partitions and data distribution in DynamoDB - Amazon DynamoDB"
[2]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/HowItWorks.ReadConsistency.html "DynamoDB read consistency - Amazon DynamoDB"
[3]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/burst-adaptive-capacity.html "DynamoDB burst and adaptive capacity - Amazon DynamoDB"
[4]: https://aws.amazon.com/blogs/database/part-2-scaling-dynamodb-how-partitions-hot-keys-and-split-for-heat-impact-performance/ "Scaling DynamoDB: How partitions, hot keys, and split for heat impact performance (Part 2: Querying) | AWS Database Blog"
[5]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/GSI.html "Using Global Secondary Indexes in DynamoDB - Amazon DynamoDB"
[6]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Streams.html "Change data capture for DynamoDB Streams - Amazon DynamoDB"
[7]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/globaltables_HowItWorks.html "Global tables: How it works - Amazon DynamoDB"
[8]: https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/V2globaltables_HowItWorks.html "How DynamoDB global tables work - Amazon DynamoDB"
