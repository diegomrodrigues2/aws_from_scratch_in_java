# Plano de Implementação: Compute Web Console

## Visão Geral

Implementação do Compute Web Console em duas camadas: backend Java (`ComputeHandler` + integração no `DataPlaneHttpServer`) e frontend React/Cloudscape (três páginas + componentes compartilhados). As tarefas seguem ordem incremental — cada passo integra ao anterior, sem código órfão.

## Tarefas

- [x] 1. Criar interfaces e funções TypeScript do módulo de compute
  - [x] 1.1 Criar `webapp/src/api/compute.ts` com todas as interfaces e tipos
    - Definir `InstanceState`, `InstanceSummary`, `InstanceStatus`, `DescribeInstancesResponse`, `DescribeInstanceStatusResponse`, `RunInstancesRequest`, `BlockDeviceMappingRequest`, `RunInstancesResponse`, `InstanceActionResponse`
    - Implementar funções de chamada à API: `describeInstances`, `describeInstanceStatus`, `runInstances`, `stopInstances`, `startInstances`, `rebootInstances`, `terminateInstances` usando `apiGet`/`apiPost` de `client.ts`
    - Implementar a função pura `getEnabledActions(selectedStates: InstanceState[])` conforme lógica do design
    - _Requisitos: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1, 7.1, 15.1–15.6_

  - [x] 1.2 Escrever teste de propriedade para `getEnabledActions`
    - **Propriedade 7: Habilitação de ações é determinística pelo estado das instâncias selecionadas**
    - **Valida: Requisitos 15.1, 15.2, 15.3, 15.4, 15.5, 15.6**
    - Usar `fast-check` com `fc.array(fc.constantFrom(...ALL_STATES))` para cobrir todas as combinações de estados
    - Verificar: RUNNING → {stop, reboot, terminate}; STOPPED → {start, terminate}; transitórios → {terminate}; TERMINATED → {}; mistos → {terminate}; vazio → {}

  - [x] 1.3 Escrever teste de propriedade para confirmação de terminate
    - **Propriedade 9: Botão de confirmação de terminate desabilitado até texto correto**
    - **Valida: Requisito 14.3**
    - Usar `fc.string()` para verificar que `isTerminateConfirmEnabled(text)` retorna `true` se e somente se `text === 'terminate'`

- [x] 2. Criar componente `InstanceStateIndicator`
  - [x] 2.1 Criar `webapp/src/components/compute/InstanceStateIndicator.tsx`
    - Implementar mapeamento `STATE_TYPE: Record<InstanceState, StatusIndicatorProps.Type>` conforme design
    - Renderizar `StatusIndicator` do Cloudscape com o tipo e label correspondentes ao estado
    - _Requisitos: 9.3, 11.2_

  - [x] 2.2 Escrever teste de propriedade para `InstanceStateIndicator`
    - **Propriedade 8: InstanceStateIndicator mapeia todos os estados para um tipo de StatusIndicator válido**
    - **Valida: Requisito 9.3**
    - Verificar que cada valor de `InstanceState` produz um tipo dentro de `['success', 'in-progress', 'stopped', 'error']`

- [x] 3. Implementar `ComputeHandler` no backend
  - [x] 3.1 Criar `com.mycloud.web.handlers.ComputeHandler`
    - Estender `HandlerTemplate`, injetar `ComputeAPI` via construtor
    - Definir `ADMIN_PRINCIPAL` como `ServicePrincipal` com role `admin`
    - Implementar `supportedMethods()` retornando `Set.of("GET", "POST")`
    - Implementar `validate()` verificando que `path[2]` é `"instances"`
    - Implementar `execute()` com switch em `method + ":" + sub` para rotear para os handlers internos
    - _Requisitos: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1, 7.1, 12.4, 13.1–13.5_

  - [x] 3.2 Implementar `handleDescribeInstances` no `ComputeHandler`
    - Extrair query params `state` (split por vírgula → `Set<InstanceState>`), `instanceIds` (split por vírgula), e `tag:Key=Value`
    - Invocar `computeAPI.describeInstances(instanceIds, tagFilters, stateFilters, null, ADMIN_PRINCIPAL)`
    - Serializar lista de `InstanceSummary` para `Map` e retornar no envelope `ApiResponse` com campo `Instances`
    - _Requisitos: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6_

  - [x] 3.3 Implementar `handleDescribeInstanceStatus` no `ComputeHandler`
    - Extrair query param `instanceIds` (split por vírgula)
    - Invocar `computeAPI.describeInstanceStatus(instanceIds, ADMIN_PRINCIPAL)`
    - Serializar lista de `InstanceStatus` para `Map` e retornar no envelope `ApiResponse` com campo `Statuses`
    - _Requisitos: 7.1, 7.2, 7.3, 7.4_

  - [x] 3.4 Implementar `handleRunInstances` no `ComputeHandler`
    - Ler body da requisição, parsear JSON via `JsonParser`
    - Implementar `buildLaunchRequest(Map)` com validação de campos obrigatórios e regras de `MinCount`/`MaxCount`
    - Implementar `parseBlockDeviceMappings`, `parseStringList`, `parseTagMap`, `computePayloadHash`
    - Invocar `computeAPI.runInstances(launchRequest, ADMIN_PRINCIPAL)` e retornar `InstanceIds` no `ApiResponse`
    - Envolver em try/catch para mapear `IllegalStateException` → `WebException("InvalidStateTransition")` e `IllegalArgumentException` → `ValidationException`
    - _Requisitos: 2.1, 2.2, 2.3, 2.4, 2.5, 13.1–13.5_

  - [x] 3.5 Implementar `handleStopInstances`, `handleStartInstances`, `handleRebootInstances`, `handleTerminateInstances`
    - Ler body, parsear `InstanceIds` (lista de strings), validar que não está vazia
    - Invocar a operação correspondente na `ComputeAPI` com `ADMIN_PRINCIPAL`
    - Retornar `InstanceIds` processados no `ApiResponse`
    - Envolver em try/catch para mapear exceções conforme tabela de erros do design
    - Logar operação com requestId e instanceIds
    - _Requisitos: 3.1, 3.2, 3.3, 4.1, 4.2, 4.3, 5.1, 5.2, 5.3, 6.1, 6.2, 6.3, 13.1–13.5_

  - [x] 3.6 Escrever testes unitários para `ComputeHandler`
    - Testar cada rota com `ComputeAPI` mockado: GET instances (com e sem filtros), GET status, POST run, POST stop/start/reboot/terminate
    - Testar casos de borda: body vazio, `InstanceIds` lista vazia, `MinCount=0`, `MaxCount < MinCount`, JSON malformado
    - _Requisitos: 1.1–1.6, 2.1–2.5, 3.1–3.3, 4.1–4.3, 5.1–5.3, 6.1–6.3, 7.1–7.4_

- [x] 4. Escrever testes de propriedade para o backend
  - [x] 4.1 Escrever teste de propriedade para round-trip de serialização de `InstanceSummary`
    - **Propriedade 5: Round-trip de serialização de InstanceSummary**
    - **Valida: Requisitos 8.1, 8.2, 8.3, 8.5**
    - Usar `@ForAll InstanceSummary` com `@Property(tries = 100)` via jqwik
    - Verificar que `JsonParser.parse(JsonSerializer.serialize(summaryToMap(s)))` produz Map com mesmos valores

  - [x] 4.2 Escrever teste de propriedade para round-trip de `LaunchRequest`
    - **Propriedade 6: Round-trip de deserialização de LaunchRequest**
    - **Valida: Requisito 8.4**
    - Gerar bodies JSON válidos com campos obrigatórios e opcionais aleatórios
    - Verificar que `buildLaunchRequest(JsonParser.parse(json))` preserva todos os campos presentes

  - [x] 4.3 Escrever teste de propriedade para validação de campos obrigatórios
    - **Propriedade 3: Validação de campos obrigatórios ausentes retorna 400**
    - **Valida: Requisitos 2.3, 2.4, 3.2, 4.2, 5.2, 6.2**
    - Gerar bodies com subconjuntos aleatórios de campos obrigatórios ausentes
    - Verificar que o handler retorna HTTP 400 com código `ValidationException` e não modifica estado

  - [x] 4.4 Escrever teste de propriedade para mapeamento de exceções da `ComputeAPI`
    - **Propriedade 4: Exceções da ComputeAPI são mapeadas para respostas de erro corretas**
    - **Valida: Requisitos 13.1, 13.2, 13.3, 13.4**
    - Usar `@ForAll String message` para verificar que `IllegalStateException` → 400 `InvalidStateTransition`, `IllegalArgumentException` → 400 `ValidationException`

  - [x] 4.5 Escrever teste de propriedade para filtros de `DescribeInstances`
    - **Propriedade 1: Filtros de DescribeInstances preservam apenas instâncias correspondentes**
    - **Valida: Requisitos 1.2, 1.3, 1.4**
    - Usar `@ForAll List<InstanceSummary>` e `@ForAll InstanceState` para verificar que todas as instâncias retornadas satisfazem o filtro e nenhuma correspondente é omitida

  - [x] 4.6 Escrever teste de propriedade para operações de ciclo de vida
    - **Propriedade 2: Operações de ciclo de vida retornam os IDs submetidos**
    - **Valida: Requisitos 3.1, 4.1, 5.1, 6.1**
    - Usar `@ForAll List<String> instanceIds` (não-vazia) para verificar que stop/start/reboot/terminate retornam exatamente os mesmos IDs

- [x] 5. Checkpoint — Verificar backend
  - Garantir que todos os testes do backend passam. Verificar que `ComputeHandler` compila sem erros. Perguntar ao usuário se há dúvidas antes de prosseguir para o frontend.

- [x] 6. Integrar `ComputeHandler` no `DataPlaneHttpServer`
  - [x] 6.1 Atualizar `DataPlaneHttpServer` para instanciar `ComputeAPI` e registrar `ComputeHandler`
    - No construtor, criar `ComputeServiceConfig` com `lockManager`, `serviceRegistry`, `loadBalancer` do contexto existente
    - Chamar `ComputeServiceFactory.create(computeConfig)` para obter `ComputeServiceContext`
    - Extrair `computeAPI` do contexto e instanciar `new ComputeHandler(computeAPI)`
    - Registrar com `dispatcher.register("/api/compute", computeHandler)`
    - _Requisitos: 12.4_

- [x] 7. Implementar `ComputeInstancesPage`
  - [x] 7.1 Criar `webapp/src/pages/compute/ComputeInstancesPage.tsx`
    - Implementar tabela Cloudscape com colunas: Instance ID (link), State (`InstanceStateIndicator`), Instance Type, vCPUs, Memory (MB), Private IP, Public IP, Availability Zone, Created At
    - Implementar seleção múltipla via `selectionType="multi"` e estado `selectedItems`
    - Implementar botões de ação no header ("Stop", "Start", "Reboot", "Terminate") habilitados via `getEnabledActions`
    - Implementar botão "Launch Instance" navegando para `/compute/launch`
    - Implementar `PropertyFilter` ou `TextFilter` para filtrar por estado
    - Implementar `LoadingSpinner` durante carregamento e `ErrorAlert` em caso de erro
    - Implementar botão de refresh manual
    - _Requisitos: 9.1, 9.2, 9.3, 9.4, 9.5, 9.7, 9.8, 9.9, 9.10_

  - [x] 7.2 Implementar ações de ciclo de vida e modais de confirmação na `ComputeInstancesPage`
    - Implementar modal de confirmação para "Stop" (listar instâncias afetadas + botão confirmar)
    - Implementar modal de confirmação para "Terminate" (campo de texto, botão habilitado apenas quando texto === `"terminate"`)
    - Implementar handlers de ação que chamam `stopInstances`/`startInstances`/`rebootInstances`/`terminateInstances` e recarregam a tabela após resposta
    - Usar estado local `useState` para controle dos modais (sem componente separado)
    - _Requisitos: 9.5, 9.6, 14.1, 14.2, 14.3, 14.4_

  - [x] 7.3 Escrever testes unitários para `ComputeInstancesPage`
    - Testar renderização da tabela com dados mockados
    - Testar exibição de `LoadingSpinner` e `ErrorAlert`
    - Testar habilitação/desabilitação de botões de ação conforme seleção
    - Testar abertura e comportamento dos modais de confirmação
    - _Requisitos: 9.1–9.10, 14.1–14.4_

- [x] 8. Implementar `ComputeLaunchPage`
  - [x] 8.1 Criar `webapp/src/pages/compute/ComputeLaunchPage.tsx`
    - Implementar formulário Cloudscape com campos obrigatórios: Instance Type, Image ID, Subnet ID, Min Count, Max Count
    - Implementar campos opcionais: Security Group IDs (TokenGroup), User Data (Textarea), Placement Group ID, Availability Zone, Tags (AttributeEditor)
    - Implementar seção de Block Device Mappings (AttributeEditor) com campos: Device Name, Size GB, Volume Type, Delete on Termination
    - Implementar validação frontend: Min Count ≥ 1, Max Count ≥ Min Count
    - Implementar submissão via `runInstances`, exibir `Flashbar` com IDs criados em caso de sucesso e navegar para `/compute`
    - Exibir `ErrorAlert` em caso de erro sem limpar o formulário
    - Implementar botão "Cancel" navegando para `/compute`
    - _Requisitos: 10.1, 10.2, 10.3, 10.4, 10.5, 10.6, 10.7, 10.8_

  - [x] 8.2 Escrever testes unitários para `ComputeLaunchPage`
    - Testar validação de formulário (Min Count < 1, Max Count < Min Count)
    - Testar submissão com sucesso (Flashbar + navegação)
    - Testar exibição de erro sem limpar formulário
    - Testar botão Cancel
    - _Requisitos: 10.4–10.8_

- [x] 9. Implementar `ComputeDetailPage`
  - [x] 9.1 Criar `webapp/src/pages/compute/ComputeDetailPage.tsx`
    - Carregar dados via `describeInstances?instanceIds={id}` e `describeInstanceStatus?instanceIds={id}` em paralelo
    - Implementar seção "Resumo" com `ColumnLayout`: Instance ID, State (`InstanceStateIndicator`), Instance Type, Account ID, Region, Availability Zone, Created At formatado
    - Implementar seção "Rede": Private IP, Public IP
    - Implementar seção "Saúde": Health, Applied Version, Error (se houver), Error Is Transient, Last Reported At formatado
    - Implementar seção "Tags" com `KeyValuePairs` ou `Table`
    - Implementar `BreadcrumbGroup`: Compute > Instances > {instanceId}
    - Implementar `LoadingSpinner` durante carregamento e `ErrorAlert` em caso de erro
    - _Requisitos: 11.1, 11.2, 11.3, 11.4, 11.5, 11.8, 11.9_

  - [x] 9.2 Implementar botões de ação e modais de confirmação na `ComputeDetailPage`
    - Implementar botões "Stop", "Start", "Reboot", "Terminate" no header, habilitados via `getEnabledActions([instance.State])`
    - Implementar modal de confirmação para "Stop" e "Terminate" (mesma lógica da `ComputeInstancesPage`)
    - Implementar handlers que chamam a API, exibem `LoadingSpinner` durante processamento e recarregam dados após resposta
    - _Requisitos: 11.6, 11.7, 14.1, 14.2, 14.3, 14.4_

  - [x] 9.3 Escrever testes unitários para `ComputeDetailPage`
    - Testar carregamento e renderização das quatro seções
    - Testar habilitação de botões conforme estado da instância
    - Testar comportamento dos modais de confirmação
    - Testar `LoadingSpinner` e `ErrorAlert`
    - _Requisitos: 11.1–11.9, 14.1–14.4_

- [x] 10. Integrar rotas e navegação
  - [x] 10.1 Atualizar `webapp/src/components/AppLayout.tsx` para adicionar item "Compute"
    - Adicionar item `{ type: 'link', text: 'Compute', href: '/compute' }` após "Dashboard" e antes de "Services" na `SideNavigation`
    - _Requisitos: 12.1, 12.2_

  - [x] 10.2 Atualizar `webapp/src/App.tsx` para registrar rotas de compute
    - Adicionar `<Route path="/compute" element={<ComputeInstancesPage />} />`
    - Adicionar `<Route path="/compute/launch" element={<ComputeLaunchPage />} />`
    - Adicionar `<Route path="/compute/instances/:instanceId" element={<ComputeDetailPage />} />`
    - _Requisitos: 12.3_

- [x] 11. Checkpoint final — Garantir que todos os testes passam
  - Garantir que todos os testes unitários e de propriedade passam. Verificar que a navegação entre páginas funciona corretamente. Perguntar ao usuário se há dúvidas ou ajustes necessários.

## Notas

- Tarefas marcadas com `*` são opcionais e podem ser puladas para um MVP mais rápido
- Cada tarefa referencia os requisitos específicos para rastreabilidade
- Os testes de propriedade usam **jqwik** no backend e **fast-check** no frontend
- A função `getEnabledActions` é implementada em `compute.ts` e reutilizada em `ComputeInstancesPage` e `ComputeDetailPage`
- Modais de confirmação são implementados como estado local (`useState`) em cada página, sem componente separado
- O `ComputeHandler` usa um único `ADMIN_PRINCIPAL` fixo para todas as operações
