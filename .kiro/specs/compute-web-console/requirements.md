# Documento de Requisitos — Compute Web Console

## Introdução

Este documento define os requisitos para o **Compute Web Console**, uma interface web completa para gerenciamento de instâncias de computação no framework My Own AWS. O objetivo é expor as operações da `ComputeAPI` (RunInstances, StopInstances, StartInstances, RebootInstances, TerminateInstances, DescribeInstances, DescribeInstanceStatus) via endpoints REST no backend e páginas React/Cloudscape no frontend.

A solução se integra à infraestrutura existente:
1. **Backend** — Novos handlers HTTP em `com.mycloud.web.handlers` seguindo o padrão `HandlerTemplate`, registrados no `RouteDispatcher`, usando `JsonSerializer`/`JsonParser` e envelopes `ApiResponse`/`ApiError` (PascalCase, estilo AWS). Zero dependências externas.
2. **Frontend** — Novas páginas React/TypeScript usando Cloudscape Design System, integradas ao `AppLayout` existente, consumindo dados via `apiGet`/`apiPost` do `client.ts`.

## Glossário

- **ComputeAPI**: Facade Java que despacha operações de computação (run, stop, start, reboot, terminate, describe) para os Commands correspondentes
- **ComputeHandler**: Novo handler HTTP que faz a ponte entre requisições REST e a ComputeAPI, seguindo o padrão HandlerTemplate
- **InstanceSummary**: Record Java com projeção consolidada de uma instância (instanceId, accountId, region, availabilityZone, state, instanceTypeId, vCPUs, memoryMB, privateIpAddress, publicIpAddress, tags, createdAt)
- **InstanceStatus**: Record Java com status de saúde de uma instância (instanceId, state, health, appliedVersion, error, errorIsTransient, lastReportedAt)
- **InstanceState**: Enum com os estados do ciclo de vida: PENDING, RUNNING, STOPPING, STOPPED, SHUTTING_DOWN, TERMINATED
- **LaunchRequest**: Record Java com os parâmetros de lançamento de instâncias (instanceTypeId, imageId, subnetId, securityGroupIds, blockDeviceMappings, userData, minCount, maxCount, tags, etc.)
- **BlockDeviceMapping**: Record Java que mapeia dispositivo de bloco a volume (deviceName, volumeId, snapshotId, sizeGB, volumeType, deleteOnTermination)
- **ComputeInstancesPage**: Página React/Cloudscape que lista instâncias com filtros, seleção e ações de ciclo de vida
- **ComputeLaunchPage**: Página React/Cloudscape com formulário para lançar novas instâncias via RunInstances
- **ComputeDetailPage**: Página React/Cloudscape que exibe detalhes completos de uma instância específica
- **Principal**: Identidade do chamador usada para autorização nas operações da ComputeAPI

---

## Requisitos

### Requisito 1: Endpoint REST para Listar Instâncias (DescribeInstances)

**User Story:** Como um operador da cloud, eu quero um endpoint HTTP para listar e filtrar instâncias de computação, para que eu possa consultar o estado das instâncias via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição GET é recebida em `/api/compute/instances`, THE ComputeHandler SHALL invocar `ComputeAPI.describeInstances` e retornar a lista de InstanceSummary no formato ApiResponse com PascalCase.
2. WHEN a requisição GET em `/api/compute/instances` contém o query parameter `state` (valores separados por vírgula), THE ComputeHandler SHALL filtrar as instâncias retornadas pelos estados especificados (PENDING, RUNNING, STOPPING, STOPPED, SHUTTING_DOWN, TERMINATED).
3. WHEN a requisição GET em `/api/compute/instances` contém o query parameter `instanceIds` (valores separados por vírgula), THE ComputeHandler SHALL filtrar as instâncias retornadas pelos IDs especificados.
4. WHEN a requisição GET em `/api/compute/instances` contém query parameters de tag no formato `tag:Key=Value`, THE ComputeHandler SHALL filtrar as instâncias retornadas pelas tags especificadas.
5. THE ComputeHandler SHALL retornar cada InstanceSummary com os campos: `InstanceId`, `AccountId`, `Region`, `AvailabilityZone`, `State`, `InstanceTypeId`, `VCPUs`, `MemoryMB`, `PrivateIpAddress`, `PublicIpAddress`, `Tags`, `CreatedAt`.
6. IF nenhuma instância corresponder aos filtros, THEN THE ComputeHandler SHALL retornar uma lista vazia no campo `Instances` do ApiResponse (HTTP 200).

---

### Requisito 2: Endpoint REST para Lançar Instâncias (RunInstances)

**User Story:** Como um operador da cloud, eu quero um endpoint HTTP para lançar novas instâncias de computação, para que eu possa criar instâncias via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição POST é recebida em `/api/compute/instances/run` com body JSON contendo os campos obrigatórios (`InstanceTypeId`, `ImageId`, `SubnetId`, `MinCount`, `MaxCount`), THE ComputeHandler SHALL construir um LaunchRequest, invocar `ComputeAPI.runInstances` e retornar a lista de instanceIds criados no ApiResponse.
2. THE ComputeHandler SHALL aceitar os campos opcionais no body JSON: `SecurityGroupIds` (lista), `BlockDeviceMappings` (lista de objetos com `DeviceName`, `VolumeId`, `SnapshotId`, `SizeGB`, `VolumeType`, `DeleteOnTermination`), `UserData` (string), `PlacementGroupId`, `AvailabilityZone`, `Tags` (mapa chave-valor).
3. IF algum campo obrigatório estiver ausente no body JSON, THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e código `ValidationException` indicando o campo faltante.
4. IF o campo `MinCount` for menor que 1 ou `MaxCount` for menor que `MinCount`, THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e código `ValidationException`.
5. THE ComputeHandler SHALL gerar automaticamente os campos `RequestId`, `AccountId`, `Region`, `ClientToken`, `CreatedAt` e `PayloadHash` ao construir o LaunchRequest.

---

### Requisito 3: Endpoint REST para Parar Instâncias (StopInstances)

**User Story:** Como um operador da cloud, eu quero um endpoint HTTP para parar instâncias em execução, para que eu possa gerenciar o ciclo de vida das instâncias via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição POST é recebida em `/api/compute/instances/stop` com body JSON contendo `InstanceIds` (lista de strings), THE ComputeHandler SHALL invocar `ComputeAPI.stopInstances` e retornar a lista de instanceIds processados no ApiResponse.
2. IF o campo `InstanceIds` estiver ausente ou vazio no body JSON, THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e código `ValidationException`.
3. IF a ComputeAPI lançar uma exceção ao parar uma instância (estado inválido para transição), THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e a mensagem de erro da exceção.

---

### Requisito 4: Endpoint REST para Iniciar Instâncias (StartInstances)

**User Story:** Como um operador da cloud, eu quero um endpoint HTTP para iniciar instâncias paradas, para que eu possa retomar instâncias via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição POST é recebida em `/api/compute/instances/start` com body JSON contendo `InstanceIds` (lista de strings), THE ComputeHandler SHALL invocar `ComputeAPI.startInstances` e retornar a lista de instanceIds processados no ApiResponse.
2. IF o campo `InstanceIds` estiver ausente ou vazio no body JSON, THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e código `ValidationException`.
3. IF a ComputeAPI lançar uma exceção ao iniciar uma instância (estado inválido para transição), THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e a mensagem de erro da exceção.

---

### Requisito 5: Endpoint REST para Reiniciar Instâncias (RebootInstances)

**User Story:** Como um operador da cloud, eu quero um endpoint HTTP para reiniciar instâncias em execução, para que eu possa reiniciar instâncias via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição POST é recebida em `/api/compute/instances/reboot` com body JSON contendo `InstanceIds` (lista de strings), THE ComputeHandler SHALL invocar `ComputeAPI.rebootInstances` e retornar a lista de instanceIds processados no ApiResponse.
2. IF o campo `InstanceIds` estiver ausente ou vazio no body JSON, THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e código `ValidationException`.
3. IF a ComputeAPI lançar uma exceção ao reiniciar uma instância (estado inválido para transição), THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e a mensagem de erro da exceção.

---

### Requisito 6: Endpoint REST para Terminar Instâncias (TerminateInstances)

**User Story:** Como um operador da cloud, eu quero um endpoint HTTP para terminar instâncias, para que eu possa encerrar definitivamente instâncias via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição POST é recebida em `/api/compute/instances/terminate` com body JSON contendo `InstanceIds` (lista de strings), THE ComputeHandler SHALL invocar `ComputeAPI.terminateInstances` e retornar a lista de instanceIds processados no ApiResponse.
2. IF o campo `InstanceIds` estiver ausente ou vazio no body JSON, THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e código `ValidationException`.
3. IF a ComputeAPI lançar uma exceção ao terminar uma instância, THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e a mensagem de erro da exceção.

---

### Requisito 7: Endpoint REST para Status de Instâncias (DescribeInstanceStatus)

**User Story:** Como um operador da cloud, eu quero um endpoint HTTP para consultar o status de saúde das instâncias, para que eu possa monitorar a saúde e erros das instâncias via interface web.

#### Critérios de Aceitação

1. WHEN uma requisição GET é recebida em `/api/compute/instances/status`, THE ComputeHandler SHALL invocar `ComputeAPI.describeInstanceStatus` e retornar a lista de InstanceStatus no formato ApiResponse.
2. WHEN a requisição GET em `/api/compute/instances/status` contém o query parameter `instanceIds` (valores separados por vírgula), THE ComputeHandler SHALL filtrar os status retornados pelos IDs especificados.
3. THE ComputeHandler SHALL retornar cada InstanceStatus com os campos: `InstanceId`, `State`, `Health`, `AppliedVersion`, `Error`, `ErrorIsTransient`, `LastReportedAt`.
4. THE ComputeHandler SHALL formatar o campo `LastReportedAt` como timestamp numérico (epoch millis) consistente com o formato da ComputeAPI.

---

### Requisito 8: Serialização JSON dos Modelos de Compute

**User Story:** Como um desenvolvedor, eu quero que os modelos de compute (InstanceSummary, InstanceStatus, LaunchRequest) sejam serializados corretamente pelo JsonSerializer existente, para que o frontend receba dados no formato PascalCase AWS-style.

#### Critérios de Aceitação

1. THE JsonSerializer SHALL serializar records InstanceSummary em objetos JSON com campos PascalCase: `InstanceId`, `AccountId`, `Region`, `AvailabilityZone`, `State`, `InstanceTypeId`, `VCPUs`, `MemoryMB`, `PrivateIpAddress`, `PublicIpAddress`, `Tags`, `CreatedAt`.
2. THE JsonSerializer SHALL serializar o enum InstanceState como string JSON com o nome do enum (PENDING, RUNNING, STOPPING, STOPPED, SHUTTING_DOWN, TERMINATED).
3. THE JsonSerializer SHALL serializar records InstanceStatus em objetos JSON com campos PascalCase: `InstanceId`, `State`, `Health`, `AppliedVersion`, `Error`, `ErrorIsTransient`, `LastReportedAt`.
4. THE JsonParser SHALL parsear o body JSON de RunInstances em estruturas Map/List compatíveis com a construção de LaunchRequest e BlockDeviceMapping.
5. FOR ALL InstanceSummary serializados via JsonSerializer, parsear o JSON resultante via JsonParser SHALL produzir Maps com os mesmos valores (propriedade round-trip).

---

### Requisito 9: Página de Listagem de Instâncias (ComputeInstancesPage)

**User Story:** Como um operador da cloud, eu quero uma página web que liste todas as instâncias de computação com filtros e ações, para que eu possa monitorar e gerenciar instâncias de forma intuitiva.

#### Critérios de Aceitação

1. THE ComputeInstancesPage SHALL exibir uma tabela Cloudscape (Table) listando todas as instâncias com colunas: Instance ID, State, Instance Type, vCPUs, Memory (MB), Private IP, Public IP, Availability Zone, Created At.
2. THE ComputeInstancesPage SHALL exibir um componente de filtro (PropertyFilter ou TextFilter) que permita filtrar instâncias por estado (PENDING, RUNNING, STOPPING, STOPPED, SHUTTING_DOWN, TERMINATED).
3. THE ComputeInstancesPage SHALL exibir um badge colorido (StatusIndicator) para cada estado da instância: verde para RUNNING, amarelo para PENDING e STOPPING, cinza para STOPPED, vermelho para SHUTTING_DOWN e TERMINATED.
4. THE ComputeInstancesPage SHALL suportar seleção múltipla de instâncias na tabela via checkboxes.
5. WHEN uma ou mais instâncias estão selecionadas, THE ComputeInstancesPage SHALL exibir botões de ação no header da tabela: "Stop", "Start", "Reboot", "Terminate".
6. WHEN o operador clica em um botão de ação (Stop, Start, Reboot, Terminate), THE ComputeInstancesPage SHALL enviar uma requisição POST ao endpoint correspondente com os IDs das instâncias selecionadas e atualizar a tabela após a resposta.
7. THE ComputeInstancesPage SHALL exibir um botão "Launch Instance" que navega para a ComputeLaunchPage.
8. WHEN o operador clica no Instance ID de uma instância na tabela, THE ComputeInstancesPage SHALL navegar para a ComputeDetailPage da instância correspondente.
9. THE ComputeInstancesPage SHALL exibir LoadingSpinner durante o carregamento dos dados e ErrorAlert quando a API retornar erro.
10. THE ComputeInstancesPage SHALL suportar refresh manual dos dados via botão de refresh no header da tabela.

---

### Requisito 10: Página de Lançamento de Instâncias (ComputeLaunchPage)

**User Story:** Como um operador da cloud, eu quero um formulário web para lançar novas instâncias com todos os parâmetros necessários, para que eu possa criar instâncias de forma guiada e intuitiva.

#### Critérios de Aceitação

1. THE ComputeLaunchPage SHALL exibir um formulário Cloudscape (Form) com os campos obrigatórios: Instance Type (Select/Input), Image ID (Input), Subnet ID (Input), Min Count (Input numérico), Max Count (Input numérico).
2. THE ComputeLaunchPage SHALL exibir campos opcionais no formulário: Security Group IDs (TokenGroup/Input), User Data (Textarea), Placement Group ID (Input), Availability Zone (Input), Tags (AttributeEditor com pares Key/Value).
3. THE ComputeLaunchPage SHALL exibir uma seção de Block Device Mappings (AttributeEditor) permitindo adicionar múltiplos mapeamentos com campos: Device Name, Size (GB), Volume Type, Delete on Termination (Toggle).
4. THE ComputeLaunchPage SHALL validar no frontend que Min Count é pelo menos 1 e Max Count é maior ou igual a Min Count antes de submeter o formulário.
5. WHEN o operador submete o formulário com dados válidos, THE ComputeLaunchPage SHALL enviar uma requisição POST para `/api/compute/instances/run` com os dados do formulário em formato JSON PascalCase.
6. WHEN a API retorna sucesso, THE ComputeLaunchPage SHALL exibir uma notificação de sucesso (Flashbar) com os IDs das instâncias criadas e navegar para a ComputeInstancesPage.
7. IF a API retorna erro, THEN THE ComputeLaunchPage SHALL exibir a mensagem de erro em um componente ErrorAlert sem limpar o formulário.
8. THE ComputeLaunchPage SHALL exibir um botão "Cancel" que navega de volta para a ComputeInstancesPage sem submeter dados.

---

### Requisito 11: Página de Detalhes da Instância (ComputeDetailPage)

**User Story:** Como um operador da cloud, eu quero uma página web que exiba todos os detalhes de uma instância específica, para que eu possa inspecionar configuração, rede, armazenamento e saúde da instância.

#### Critérios de Aceitação

1. WHEN o operador navega para `/compute/instances/{instanceId}`, THE ComputeDetailPage SHALL carregar os dados da instância via GET `/api/compute/instances?instanceIds={instanceId}` e o status via GET `/api/compute/instances/status?instanceIds={instanceId}`.
2. THE ComputeDetailPage SHALL exibir uma seção "Resumo" (Container/ColumnLayout) com: Instance ID, State (com StatusIndicator colorido), Instance Type, Account ID, Region, Availability Zone, Created At (formatado).
3. THE ComputeDetailPage SHALL exibir uma seção "Rede" (Container) com: Private IP Address, Public IP Address.
4. THE ComputeDetailPage SHALL exibir uma seção "Saúde" (Container) com: Health status, Applied Version, Error (se houver), Error Is Transient, Last Reported At (formatado).
5. THE ComputeDetailPage SHALL exibir uma seção "Tags" (Table ou KeyValuePairs) com todas as tags da instância em formato chave-valor.
6. THE ComputeDetailPage SHALL exibir botões de ação no header: "Stop", "Start", "Reboot", "Terminate", habilitados conforme o estado atual da instância (Stop habilitado apenas para RUNNING, Start apenas para STOPPED, etc.).
7. WHEN o operador clica em um botão de ação, THE ComputeDetailPage SHALL enviar a requisição POST correspondente, exibir LoadingSpinner durante o processamento e recarregar os dados da instância após a resposta.
8. THE ComputeDetailPage SHALL exibir LoadingSpinner durante o carregamento inicial e ErrorAlert quando a API retornar erro.
9. THE ComputeDetailPage SHALL exibir um breadcrumb (BreadcrumbGroup) com navegação: Compute > Instances > {instanceId}.

---

### Requisito 12: Integração com Navegação Existente

**User Story:** Como um operador da cloud, eu quero que as páginas de compute estejam integradas na navegação lateral existente, para que eu possa acessar o gerenciamento de instâncias junto com os outros serviços do Data Plane.

#### Critérios de Aceitação

1. THE AppLayout SHALL incluir um novo item "Compute" na SideNavigation com href `/compute` que navega para a ComputeInstancesPage.
2. THE AppLayout SHALL posicionar o item "Compute" após o item "Dashboard" e antes do item "Services" na SideNavigation.
3. THE CloudscapeApp SHALL registrar as rotas React: `/compute` (ComputeInstancesPage), `/compute/launch` (ComputeLaunchPage), `/compute/instances/{instanceId}` (ComputeDetailPage).
4. THE RouteDispatcher SHALL registrar o ComputeHandler no path `/api/compute` para rotear todas as requisições de compute.

---

### Requisito 13: Tratamento de Erros e Validação no Backend

**User Story:** Como um desenvolvedor, eu quero que o ComputeHandler trate erros de forma consistente com os handlers existentes, para que o frontend receba mensagens de erro padronizadas.

#### Critérios de Aceitação

1. IF o body JSON de uma requisição POST contém sintaxe JSON inválida, THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e código `ValidationException` com mensagem descritiva.
2. IF a ComputeAPI lançar uma `IllegalStateException` (transição de estado inválida), THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e código `InvalidStateTransition`.
3. IF a ComputeAPI lançar uma `IllegalArgumentException` (parâmetro inválido), THEN THE ComputeHandler SHALL retornar um ApiError com HTTP status 400 e código `ValidationException`.
4. IF uma exceção inesperada ocorrer durante o processamento, THEN THE HandlerTemplate SHALL capturar a exceção e retornar um ApiError com HTTP status 500 e código `InternalServiceError`.
5. THE ComputeHandler SHALL logar todas as operações de ciclo de vida (run, stop, start, reboot, terminate) com o requestId e os instanceIds envolvidos.

---

### Requisito 14: Confirmação de Ações Destrutivas no Frontend

**User Story:** Como um operador da cloud, eu quero que ações destrutivas (terminate, stop) exijam confirmação, para que eu não execute operações irreversíveis acidentalmente.

#### Critérios de Aceitação

1. WHEN o operador clica no botão "Terminate" (na ComputeInstancesPage ou ComputeDetailPage), THE ComputeWebConsole SHALL exibir um modal de confirmação (Modal) solicitando que o operador digite "terminate" para confirmar a ação.
2. WHEN o operador clica no botão "Stop" (na ComputeInstancesPage ou ComputeDetailPage), THE ComputeWebConsole SHALL exibir um modal de confirmação (Modal) listando as instâncias afetadas e solicitando confirmação via botão.
3. THE ComputeWebConsole SHALL desabilitar o botão de confirmação no modal de terminate até que o operador digite exatamente "terminate" no campo de texto.
4. WHEN o operador cancela o modal de confirmação, THE ComputeWebConsole SHALL fechar o modal sem executar a ação.

---

### Requisito 15: Habilitação Condicional de Ações por Estado

**User Story:** Como um operador da cloud, eu quero que os botões de ação sejam habilitados apenas quando a ação é válida para o estado atual das instâncias selecionadas, para que eu não tente executar operações inválidas.

#### Critérios de Aceitação

1. WHILE as instâncias selecionadas estão no estado RUNNING, THE ComputeWebConsole SHALL habilitar os botões "Stop", "Reboot" e "Terminate", e desabilitar o botão "Start".
2. WHILE as instâncias selecionadas estão no estado STOPPED, THE ComputeWebConsole SHALL habilitar os botões "Start" e "Terminate", e desabilitar os botões "Stop" e "Reboot".
3. WHILE as instâncias selecionadas estão no estado PENDING, STOPPING ou SHUTTING_DOWN, THE ComputeWebConsole SHALL desabilitar os botões "Stop", "Start" e "Reboot", e habilitar apenas "Terminate".
4. WHILE as instâncias selecionadas estão no estado TERMINATED, THE ComputeWebConsole SHALL desabilitar todos os botões de ação.
5. WHILE nenhuma instância está selecionada, THE ComputeWebConsole SHALL desabilitar todos os botões de ação.
6. WHILE instâncias em estados mistos estão selecionadas, THE ComputeWebConsole SHALL habilitar apenas "Terminate" (ação válida para todos os estados não-terminados).
