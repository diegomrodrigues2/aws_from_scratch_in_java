# My Own AWS - Cloud from Scratch (Java + C++)

Este projeto é uma implementação educacional e experimental de uma infraestrutura de nuvem resiliente e distribuída, construída do zero. Ele busca replicar a semântica de serviços centrais da AWS (como S3, EC2, VPC, IAM e DynamoDB) utilizando Java para o Control/Metadata Plane e C++ para o Data Plane de alta performance.

## 🚀 Visão Geral

O projeto está dividido em subsistemas que colaboram para oferecer uma experiência de nuvem consistente, com foco em:
- **Multi-tenancy**: Isolamento rigoroso entre contas e organizações.
- **Consistência**: Leitura após escrita e modelos de consistência forte/eventual onde apropriado.
- **Resiliência**: Design preparado para particionamento e falhas de nós.
- **Segurança**: Modelo de autorização granular (IAM) com suporte a RBAC e ABAC.

## 🏗️ Arquitetura do Projeto

A estrutura de diretórios reflete a separação de responsabilidades:

- `/src/main/java/com/mycloud`: Core do sistema em Java.
    - `core`: Modelos de domínio fundamentais (Identity, URN, Policy).
    - `security/iam`: Motor de autorização (PDP/PEP) com suporte a políticas JSON.
    - `storage`: Implementação síncrona e assíncrona do serviço de objetos (S3-like).
    - `compute`: Orquestração de instâncias e ciclo de vida de computação (EC2-like).
    - `vpc`: Virtual Private Cloud, redes virtuais e grupos de segurança.
    - `dynamodb`: Banco de dados NoSQL com suporte a tabelas e índices.
    - `gateway`: Ponto de entrada único para as APIs, com filtros de admissão e roteamento.
- `/storage-node`: Implementação do Data Plane em **C++**.
    - Focado em armazenamento eficiente de bytes, utilizando B-Trees e I/O de baixa latência.
    - Integração via gRPC com o plano de metadados em Java.
- `/webapp`: Console de gerenciamento em **React + TypeScript**.
    - Interface visual premium para gerenciar recursos de storage, computação e rede.
- `/docs`: Documentação técnica detalhada de cada módulo.

## 🛠️ Principais Módulos

### 1. Storage (`com.mycloud.storage`)
Inspirado no S3, gerencia buckets e objetos. Suporta multipart upload, versionamento, delete markers e políticas de lifecycle. O sistema separa o `ObjectHead` (visão atual) do `ObjectVersion` (histórico imutável).

### 2. IAM & Security (`com.mycloud.security.iam`)
Implementa um motor de decisão baseado em URNs (`urn:mycloud:org:account:type:id`). As políticas suportam condições ABAC complexas usando o padrão Composite para avaliações lógicas aninhadas.

### 3. Compute & VPC
Gerenciamento de instâncias e redes virtuais. O plano de VPC lida com subnets, tabelas de rotas e segurança de tráfego, enquanto o Compute coordena o placement e o estado das instâncias.

### 4. DynamoDB
Um motor de Key-Value store distribuído, com suporte a schemas flexíveis e operações atômicas.

## 🚦 Como Iniciar (Docker)

O projeto está configurado para subir via Docker Compose, orquestrando o backend Java, o storage node C++ e o console web:

```powershell
docker-compose up --build
```

As APIs estarão disponíveis através do Gateway, e o Console Web poderá ser acessado no navegador.

## 📖 Documentação Adicional

Para detalhes profundos sobre o design interno, consulte a pasta `/docs`:
- [Internals do Storage](docs/storage/storage-internals.md)
- [Subsistema IAM](docs/base/iam.md)
- [Arquitetura do Gateway](docs/base/gateway.md)

---
*Este é um projeto em constante evolução com fins de aprendizado em sistemas distribuídos e engenharia de software de alta escala.*
