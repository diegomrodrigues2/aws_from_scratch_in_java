# Plano de Implementação: Data Plane Traffic Enforcement

## Visão Geral

Integração do `PacketPipeline` existente no caminho real de dados da plataforma. A implementação cobre dois fluxos: tráfego Norte-Sul via `VpcEnforcementFilter` no API Gateway, e tráfego Leste-Oeste via hooks de interceptação no `VMMProvider`, `RuntimeAdapter` e `HostAgent`. Um novo record `VirtualPacket` serve como tipo canônico de dados de pacote entre todos os componentes.

A linguagem de implementação é **Java**, consistente com todo o projeto existente.

## Tarefas

- [x] 1. Criar o record `VirtualPacket` em `com.mycloud.vpc.data`
  - Criar `src/main/java/com/mycloud/vpc/data/VirtualPacket.java` como record Java imutável
  - Implementar compact constructor com validação de todos os campos (sourceIp, destinationIp, protocol não nulos/vazios; sourcePort e destinationPort em 0–65535)
  - Implementar cópia defensiva do `payload` no construtor e no accessor `payload()`
  - _Requisitos: 1.1, 1.2, 1.3, 1.4, 1.5_

  - [x] 1.1 Escrever teste de propriedade P1: Round-trip dos campos do VirtualPacket
    - **Propriedade 1: Round-trip dos campos do VirtualPacket**
    - Criar `VirtualPacketPropertyTest` com `@Property(tries = 100)` usando jqwik
    - Gerar IPs válidos, protocolos, portas 0–65535 e payloads aleatórios; verificar que todos os campos retornados são idênticos aos fornecidos na construção
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 1: Round-trip dos campos do VirtualPacket`
    - **Valida: Requisito 1.1**

  - [x] 1.2 Escrever teste de propriedade P2: VirtualPacket rejeita entradas inválidas
    - **Propriedade 2: VirtualPacket rejeita entradas inválidas**
    - Na mesma classe `VirtualPacketPropertyTest`, gerar combinações com sourceIp nulo/vazio, destinationIp nulo/vazio, protocol nulo/vazio, portas fora de 0–65535; verificar que `IllegalArgumentException` é lançada em todos os casos
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 2: VirtualPacket rejeita entradas inválidas`
    - **Valida: Requisitos 1.2, 1.3, 1.4**

  - [x] 1.3 Escrever teste de propriedade P3: Cópia defensiva do payload
    - **Propriedade 3: Cópia defensiva do payload do VirtualPacket**
    - Na mesma classe `VirtualPacketPropertyTest`, gerar payloads aleatórios; verificar que modificar o array retornado por `payload()` não altera chamadas subsequentes, e que modificar o array original passado ao construtor não altera o record
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 3: Cópia defensiva do payload`
    - **Valida: Requisito 1.5**

- [x] 2. Estender a interface `VMMProvider` com hooks de interceptação de rede
  - Adicionar método `interceptEgress(String instanceId, Consumer<VirtualPacket> callback)` à interface `VMMProvider` em `com.mycloud.compute.vmm`
  - Adicionar método `deliverPacket(String instanceId, VirtualPacket packet)` à interface `VMMProvider`
  - Adicionar os imports necessários (`java.util.function.Consumer`, `com.mycloud.vpc.data.VirtualPacket`)
  - _Requisitos: 2.1, 2.2_

- [x] 3. Implementar os novos métodos no `MockVMMProvider`
  - Adicionar mapa `ConcurrentHashMap<String, Consumer<VirtualPacket>> egressCallbacks` ao `MockVMMProvider`
  - Implementar `interceptEgress`: validar que a VM existe (lançar `VMMException` se não encontrada), registrar/substituir o callback no mapa
  - Implementar `deliverPacket`: validar que a VM existe e está em `VMStatus.RUNNING` (lançar `VMMException` caso contrário), invocar o callback de egress da instância destino se registrado
  - Adicionar método auxiliar `simulateEgress(String instanceId, VirtualPacket packet)` para uso nos testes (dispara o callback registrado para a instância)
  - _Requisitos: 2.1, 2.2, 2.3, 2.4, 2.5_

  - [x] 3.1 Escrever teste de propriedade P4: interceptEgress rejeita instâncias desconhecidas
    - **Propriedade 4: interceptEgress rejeita instâncias desconhecidas**
    - Criar `VMMProviderNetworkPropertyTest`; gerar instanceIds aleatórios não registrados no provider; verificar que `interceptEgress` lança `VMMException`
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 4: interceptEgress rejeita instâncias desconhecidas`
    - **Valida: Requisito 2.3**

  - [x] 3.2 Escrever teste de propriedade P5: deliverPacket rejeita VMs não-RUNNING
    - **Propriedade 5: deliverPacket rejeita instâncias não-RUNNING**
    - Na mesma classe `VMMProviderNetworkPropertyTest`; criar VMs em estados não-RUNNING (STOPPED, TERMINATED, CREATING, etc.) e gerar VirtualPackets válidos; verificar que `deliverPacket` lança `VMMException`
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 5: deliverPacket rejeita instâncias não-RUNNING`
    - **Valida: Requisito 2.4**

  - [x] 3.3 Escrever teste de propriedade P6: interceptEgress substitui callback anterior
    - **Propriedade 6: interceptEgress substitui callback anterior**
    - Na mesma classe `VMMProviderNetworkPropertyTest`; registrar dois callbacks sequencialmente para a mesma instância RUNNING; disparar egress via `simulateEgress`; verificar que apenas o segundo callback é invocado
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 6: interceptEgress substitui callback anterior`
    - **Valida: Requisito 2.5**

- [x] 4. Criar a interface `VxlanTransport` em `com.mycloud.compute.agent`
  - Criar `src/main/java/com/mycloud/compute/agent/VxlanTransport.java` com o método `void send(String destinationHostId, int vni, VirtualPacket packet)`
  - _Requisitos: 6.1, 6.4_

- [x] 5. Implementar `RuntimeAdapter.forwardPacket()` e suas novas dependências
  - Adicionar ao construtor do `RuntimeAdapter` as novas dependências: `PacketPipeline`, `AttachmentRepository`, `MappingService`, `VirtualNetworkRepository`, `FlowLogger`, `MetricsCollector` e `VxlanTransport`
  - Criar um segundo construtor que mantém compatibilidade com o construtor existente `RuntimeAdapter(VMMProvider)` (para não quebrar o `HostAgent` atual)
  - Implementar `forwardPacket(String sourceInstanceId, VirtualPacket packet)`:
    1. Registrar métrica `vpc.enforcement.eastwest.processed` via `MetricsCollector`
    2. Buscar Attachment via `AttachmentRepository.findByWorkloadId(sourceInstanceId)` (primeiro resultado)
    3. Construir `PacketContext` com os campos do `VirtualPacket` e definir `sourceAttachmentId`
    4. Invocar `PacketPipeline.processPacket(ctx)`
    5. Se `REJECT`: registrar via `FlowLogger` e métrica `vpc.enforcement.eastwest.rejected`; retornar
    6. Se `ACCEPT`: resolver `MappingService.resolve(vni, destinationIp)` usando o VNI da `VirtualNetwork` do Attachment
    7. Se mesmo host (`hostId.equals(this.hostId)`): chamar `VMMProvider.deliverPacket(destinationInstanceId, packet)`
    8. Se host diferente: chamar `VxlanTransport.send(destinationHostId, vni, packet)`
    9. Se `MappingService` não encontra mapeamento: descartar e registrar via `FlowLogger`
    10. Capturar qualquer exceção: descartar pacote, registrar erro, não propagar
  - _Requisitos: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 7.2, 7.4, 8.2, 8.4_

  - [x] 5.1 Escrever teste de propriedade P7: forwardPacket constrói PacketContext correto
    - **Propriedade 7: forwardPacket constrói PacketContext correto**
    - Criar `RuntimeAdapterForwardPropertyTest`; gerar VirtualPackets válidos e Attachments aleatórios; verificar que o PacketContext passado ao pipeline tem campos idênticos ao VirtualPacket e sourceAttachmentId correto (usando mock do PacketPipeline que captura o contexto)
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 7: forwardPacket constrói PacketContext correto`
    - **Valida: Requisitos 3.1, 3.2**

  - [x] 5.2 Escrever teste de propriedade P8: forwardPacket registra rejeição com log e métricas
    - **Propriedade 8: forwardPacket registra rejeição com log e métricas**
    - Na mesma classe `RuntimeAdapterForwardPropertyTest`; configurar pipeline mock para retornar `REJECT`; verificar que `FlowLogger` recebe registro e `MetricsCollector` incrementa `vpc.enforcement.eastwest.rejected`
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 8: forwardPacket registra rejeição com log e métricas`
    - **Valida: Requisitos 3.3, 7.2, 7.4**

  - [x] 5.3 Escrever teste de propriedade P9: forwardPacket resolve destino via MappingService após ACCEPT
    - **Propriedade 9: forwardPacket resolve destino via MappingService após ACCEPT**
    - Na mesma classe `RuntimeAdapterForwardPropertyTest`; configurar pipeline mock para retornar `ACCEPT`; verificar que `MappingService.resolve` é invocado com o VNI correto da VirtualNetwork do Attachment de origem
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 9: forwardPacket resolve destino via MappingService após ACCEPT`
    - **Valida: Requisitos 3.4, 6.4**

  - [x] 5.4 Escrever testes unitários para `RuntimeAdapter.forwardPacket`
    - Criar `RuntimeAdapterForwardTest`
    - Testar entrega local (mesmo host): verificar que `VMMProvider.deliverPacket` é chamado
    - Testar encaminhamento VXLAN (host diferente): verificar que `VxlanTransport.send` é chamado com VNI e hostId corretos
    - Testar `MappingService` sem mapeamento: verificar que pacote é descartado e `FlowLogger` registra o evento
    - Testar falha do `VxlanTransport`: verificar que exceção é capturada e registrada via `FlowLogger`
    - _Requisitos: 3.5, 3.6, 3.7, 8.4_

- [x] 6. Checkpoint — Verificar que todos os testes passam até aqui
  - Garantir que todos os testes passam; perguntar ao usuário se houver dúvidas antes de continuar.

- [x] 7. Estender o `HostAgent` com integração de interceptação de rede
  - Adicionar campo `RuntimeAdapter runtimeAdapter` acessível (o campo já existe mas é criado internamente; refatorar para permitir injeção ou acesso ao método `forwardPacket`)
  - Implementar `onEgressPacket(String instanceId, VirtualPacket packet)`: delegar a `runtimeAdapter.forwardPacket(instanceId, packet)` dentro de try/catch; em caso de exceção, registrar o erro via logger e descartar o pacote sem propagar
  - Modificar o método `monitor()` (ou o ponto de transição para RUNNING no `execute()`): quando `vmStatus == VMStatus.RUNNING` e callback ainda não registrado, chamar `vmmProvider.interceptEgress(instanceId, pkt -> onEgressPacket(instanceId, pkt))`
  - Ao terminar/parar instância (TERMINATED ou STOPPED): remover callback chamando `vmmProvider.interceptEgress(instanceId, null)` ou equivalente suportado pelo `MockVMMProvider`
  - Adicionar tratamento de recepção de pacotes VXLAN: implementar método `receiveVxlan(int vni, VirtualPacket packet)` que valida o VNI localmente e entrega via `vmmProvider.deliverPacket()`; se VNI desconhecido, registrar via `FlowLogger` e descartar
  - _Requisitos: 4.1, 4.2, 4.3, 4.4, 6.2, 6.3, 8.2_

  - [x] 7.1 Escrever teste de propriedade P10: HostAgent registra/desregistra callback no ciclo de vida
    - **Propriedade 10: HostAgent registra/desregistra callback no ciclo de vida**
    - Criar `HostAgentNetworkPropertyTest`; gerar instâncias com transições de estado; verificar que ao transicionar para RUNNING o callback é registrado via `interceptEgress`, e ao terminar/parar o callback é removido
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 10: HostAgent registra/desregistra callback no ciclo de vida`
    - **Valida: Requisitos 4.1, 4.2**

  - [x] 7.2 Escrever teste de propriedade P11: HostAgent captura exceções do forwardPacket
    - **Propriedade 11: HostAgent captura exceções do forwardPacket**
    - Na mesma classe `HostAgentNetworkPropertyTest`; configurar `RuntimeAdapter` mock para lançar exceções aleatórias; verificar que `onEgressPacket` captura todas as exceções sem propagar ao chamador
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 11: HostAgent captura exceções do forwardPacket`
    - **Valida: Requisitos 4.4, 8.2**

  - [x] 7.3 Escrever testes unitários para `HostAgent` (rede)
    - Criar `HostAgentNetworkTest`
    - Testar que `onEgressPacket` delega ao `RuntimeAdapter.forwardPacket`
    - Testar recepção de VXLAN com VNI desconhecido: verificar descarte e log via `FlowLogger`
    - _Requisitos: 4.3, 6.2, 6.3_

- [x] 8. Criar o `VpcEnforcementFilter` em `com.mycloud.gateway.filters`
  - Criar `src/main/java/com/mycloud/gateway/filters/VpcEnforcementFilter.java` implementando `GatewayFilter`
  - Construtor recebe: `PacketPipeline`, `AttachmentRepository`, `FlowLogger`, `MetricsCollector`
  - Implementar `getOrder()` retornando `45`
  - Implementar `doFilter(GatewayRequest, GatewayResponse, FilterChain)`:
    1. Registrar métrica `vpc.enforcement.gateway.processed`
    2. Obter `ServiceInstance` do atributo `routing.targetInstance`; se ausente, chamar `chain.doFilter()` e retornar (passthrough)
    3. Buscar Attachment via `AttachmentRepository.findByWorkloadId(target.instanceId())`; se não encontrado, chamar `chain.doFilter()` com warning e retornar (fail-open)
    4. Extrair `sourceIp` do header `X-Forwarded-For` (ou `"0.0.0.0"` se ausente)
    5. Extrair `destinationPort` do header `Host` (parse da porta após `:`) ou usar `80`
    6. Construir `PacketContext` com sourceIp, `attachment.privateIpAddress()`, `"TCP"`, `0`, destinationPort; definir `sourceAttachmentId`
    7. Invocar `PacketPipeline.processPacket(ctx)` dentro de try/catch
    8. Se `ACCEPT`: chamar `chain.doFilter()`
    9. Se `REJECT`: registrar via `FlowLogger`, incrementar métrica `vpc.enforcement.gateway.rejected`, definir status 403 e body `"VPC policy denied"`
    10. Se exceção do pipeline: definir status 500 e body `"Internal enforcement error"` sem chamar chain
    11. Se `AttachmentRepository` lança exceção: chamar `chain.doFilter()` (fail-open) e registrar warning
  - _Requisitos: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.8, 5.9, 7.1, 7.3, 8.1, 8.3_

  - [x] 8.1 Escrever teste de propriedade P12: VpcEnforcementFilter roteia baseado na decisão do pipeline
    - **Propriedade 12: VpcEnforcementFilter roteia baseado na decisão do pipeline**
    - Criar `VpcEnforcementFilterPropertyTest`; gerar requests com `routing.targetInstance` presente e Attachment encontrado; para ACCEPT verificar que `chain.doFilter()` é chamado; para REJECT verificar status 403 e body correto sem chamar chain
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 12: VpcEnforcementFilter roteia baseado na decisão do pipeline`
    - **Valida: Requisitos 5.5, 5.6**

  - [x] 8.2 Escrever teste de propriedade P13: VpcEnforcementFilter constrói PacketContext correto a partir de HTTP
    - **Propriedade 13: VpcEnforcementFilter constrói PacketContext correto a partir de HTTP**
    - Na mesma classe `VpcEnforcementFilterPropertyTest`; gerar headers HTTP variados (com e sem `X-Forwarded-For`, com e sem porta no `Host`); verificar que o PacketContext tem os campos corretos conforme as regras de extração
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 13: VpcEnforcementFilter constrói PacketContext correto a partir de HTTP`
    - **Valida: Requisitos 5.4, 5.9**

  - [x] 8.3 Escrever teste de propriedade P14: VpcEnforcementFilter registra rejeição com log e métricas
    - **Propriedade 14: VpcEnforcementFilter registra rejeição com log e métricas**
    - Na mesma classe `VpcEnforcementFilterPropertyTest`; configurar pipeline para retornar REJECT; verificar que `FlowLogger` recebe registro com sourceIp, destinationIp, protocolo e motivo, e que `MetricsCollector` incrementa `vpc.enforcement.gateway.rejected`
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 14: VpcEnforcementFilter registra rejeição com log e métricas`
    - **Valida: Requisitos 7.1, 7.3**

  - [x] 8.4 Escrever teste de propriedade P16: VpcEnforcementFilter retorna 500 em exceção do pipeline
    - **Propriedade 16: VpcEnforcementFilter retorna 500 em exceção do pipeline**
    - Na mesma classe `VpcEnforcementFilterPropertyTest`; configurar pipeline para lançar exceção; verificar status 500 e body `"Internal enforcement error"` sem chamar chain
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 16: VpcEnforcementFilter retorna 500 em exceção do pipeline`
    - **Valida: Requisito 8.1**

  - [x] 8.5 Escrever teste de propriedade P17: VpcEnforcementFilter fail-open quando AttachmentRepository falha
    - **Propriedade 17: VpcEnforcementFilter fail-open quando AttachmentRepository falha**
    - Na mesma classe `VpcEnforcementFilterPropertyTest`; configurar `AttachmentRepository` para lançar exceção; verificar que `chain.doFilter()` é chamado (fail-open) e warning é registrado
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 17: VpcEnforcementFilter fail-open quando AttachmentRepository falha`
    - **Valida: Requisito 8.3**

  - [x] 8.6 Escrever testes unitários para `VpcEnforcementFilter`
    - Criar `VpcEnforcementFilterTest`
    - Testar que `getOrder()` retorna `45`
    - Testar passthrough quando `routing.targetInstance` está ausente
    - Testar passthrough (fail-open) quando Attachment não é encontrado
    - Testar que `X-Forwarded-For` ausente resulta em sourceIp `"0.0.0.0"`
    - _Requisitos: 5.1, 5.7, 5.8, 5.9_

- [x] 9. Criar a implementação in-memory de `VxlanTransport` para testes
  - Criar `InMemoryVxlanTransport` (em `src/test/java` ou como inner class nos testes) que armazena os pacotes enviados em uma lista para inspeção nos testes
  - Conectar `InMemoryVxlanTransport` ao `RuntimeAdapter` nos testes de integração
  - _Requisitos: 6.1, 6.4_

  - [x] 9.1 Escrever teste de propriedade P15: Round-trip de encapsulamento/desencapsulamento VXLAN
    - **Propriedade 15: Round-trip de encapsulamento/desencapsulamento VXLAN**
    - Criar `VxlanTransportPropertyTest`; gerar VNIs válidos (1–16777215) e VirtualPackets aleatórios; verificar que encapsular e desencapsular produz o mesmo VNI e VirtualPacket equivalente ao original
    - Incluir tag: `// Feature: dataplane-traffic-enforcement, Property 15: Round-trip de encapsulamento/desencapsulamento VXLAN`
    - **Valida: Requisitos 6.1, 6.2**

- [x] 10. Checkpoint final — Garantir que todos os testes passam
  - Garantir que todos os testes passam; perguntar ao usuário se houver dúvidas antes de encerrar.

## Notas

- Tarefas marcadas com `*` são opcionais e podem ser puladas para um MVP mais rápido
- Cada tarefa referencia requisitos específicos para rastreabilidade
- Os checkpoints garantem validação incremental
- Os testes de propriedade usam jqwik 1.8.1 (já presente no projeto) com `@Property(tries = 100)` mínimo
- O `PacketPipeline` existente é reutilizado sem modificação — apenas novos componentes de integração são criados
- Fail-open no Gateway (AttachmentRepository indisponível → passthrough); fail-closed no Leste-Oeste (qualquer erro → descarte)
