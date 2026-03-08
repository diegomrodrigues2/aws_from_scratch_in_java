# Padrões de Projeto (GoF)

## Sumário de Padrões de Projeto (GoF)

- [Definição](#definição)
- [Padrões Criacionais](#padrões-criacionais)
    - [Abstract Factory](#abstract-factory)
    - [Builder](#builder)
    - [Factory Method](#factory-method)
    - [Prototype](#prototype)
    - [Singleton](#singleton)
- [Padrões Estruturais](#padrões-estruturais)
    - [Adapter](#adapter)
    - [Bridge](#bridge)
    - [Composite](#composite)
    - [Decorator](#decorator)
    - [Facade](#facade)
    - [Flyweight](#flyweight)
    - [Proxy](#proxy)
- [Padrões Comportamentais](#padrões-comportamentais)
    - [Chain of Responsibility](#chain-of-responsibility)
    - [Command](#command)
    - [Interpreter](#interpreter)
    - [Iterator](#iterator)
    - [Mediator](#mediator)
    - [Memento](#memento)
    - [Observer](#observer)
    - [State](#state)
    - [Strategy](#strategy)
    - [Template Method](#template-method)
    - [Visitor](#visitor)
- [Contexto Adicional: Padrões e a Gestão da Complexidade](#contexto-adicional-padrões-e-a-gestão-da-complexidade)
    - [Combate à Amplificação de Mudanças](#combate-à-amplificação-de-mudanças)
    - [Padrões no Ecossistema de Nuvem (AWS)](#padrões-no-ecossistema-de-nuvem-aws)

---

## Contexto Adicional: Padrões e a Gestão da Complexidade

A aplicação dos padrões GoF no Design de Baixo Nível não deve ser vista como um fim em si mesma, mas como um meio de atingir os objetivos de **baixo acoplamento** e **alta coesão** descritos na literatura de engenharia de software. Como destaca John Ousterhout, a complexidade é "tudo que torna difícil entender e modificar o sistema". Os padrões atuam justamente nos pontos de atrito onde a complexidade costuma se acumular.

### Combate à Amplificação de Mudanças

Um dos maiores benefícios do uso de padrões como **Strategy**, **Observer** ou **Command** é a mitigação da **Amplificação de Mudanças**. Sem esses padrões, uma pequena alteração em um requisito de negócio (como adicionar um novo método de pagamento ou um novo tipo de notificação) exigiria modificações em múltiplos pontos do código, espalhando erros e aumentando o custo de manutenção.

*   **Localidade de Mudança:** Ao encapsular comportamentos variáveis (Strategy) ou desacoplar emissores de receptores (Command), o desenvolvedor garante que novas funcionalidades sejam "plugadas" ao sistema em vez de "soldadas" a ele.
*   **Redução da Carga Cognitiva:** Padrões fornecem um vocabulário comum. Quando um revisor de código identifica um "Decorator", ele entende imediatamente que a funcionalidade está sendo estendida sem alteração da classe base, reduzindo o esforço necessário para compreender a arquitetura.

### Padrões no Ecossistema de Nuvem (AWS)

No contexto moderno de computação em nuvem, os conceitos de LLD e padrões GoF transcendem o código local e refletem-se na infraestrutura:

*   **Observer e Event-Driven Architecture:** O uso de serviços como **Amazon SNS** ou **EventBridge** é uma implementação arquitetural do padrão Observer. Um serviço produtor emite um evento sem saber quem são os consumidores, permitindo escalabilidade e resiliência.
*   **Adapter em Integrações:** Em arquiteturas de microsserviços na AWS, o padrão Adapter é frequentemente utilizado para integrar APIs legadas ou serviços de terceiros a um novo ecossistema, utilizando **AWS Lambda** como a camada tradutora (adaptadora).
*   **Facade para Microsserviços:** O **AWS API Gateway** atua como um padrão Facade em nível de rede, oferecendo uma interface simplificada e unificada para um conjunto complexo de microsserviços em background, escondendo detalhes de implementação e roteamento do cliente final.

### Sabedoria na Aplicação (KISS e YAGNI)

Apesar da robustez dos padrões GoF, o Design de Baixo Nível exige equilíbrio. A aplicação indiscriminada pode levar ao "over-engineering", violando os princípios **KISS (Keep It Simple, Stupid)** e **YAGNI (You Aren't Gonna Need It)**. 

A regra de ouro do LLD é: **use um padrão apenas quando ele agregar valor real** (como facilitar a inclusão de variantes ou resolver problemas crônicos de acoplamento). Uma solução simples *ad hoc* é preferível a um padrão complexo que não resolve um problema de mudança iminente, pois, como citado por Saint-Exupéry, a perfeição é atingida quando não há mais nada a remover.


## Definição
No contexto do Design de Baixo Nível (LLD), os Padrões de Projeto (ou *Design Patterns*) consagrados pelo "Gang of Four" (GoF) são definidos como soluções gerais reutilizáveis para problemas recorrentes de design de software. Documentados em 1994 no livro *Design Patterns: Elements of Reusable Object-Oriented Software*, esses 23 padrões clássicos constituem uma referência fundamental na engenharia de software, oferecendo uma linguagem comum e estratégias testadas para a construção de sistemas mais flexíveis e robustos.

Os padrões GoF são categorizados em três grupos, conforme sua finalidade:
*   **Criacionais:** Lidam com a criação de objetos (ex: Factory, Singleton).
*   **Estruturais:** Organizam as relações entre classes e objetos para formas mais úteis (ex: Adapter, Facade, Decorator).
*   **Comportamentais:** Tratam da comunicação eficiente e atribuição de responsabilidades entre objetos (ex: Observer, Strategy, Command).

A aplicação desses padrões permite ao desenvolvedor reconhecer situações-problema familiares e aplicar estruturas de solução já conhecidas em vez de "reinventar a roda" do zero. O objetivo de sua utilização é reduzir a complexidade acidental, manter o design limpo e preparar o código para mudanças futuras com o mínimo de impacto.

### Padrões Criacionais
Os padrões criacionais abstraem o processo de instanciação. Eles tornam o sistema independente de como seus objetos são criados, compostos e representados. A ênfase desloca-se da codificação rígida (hardcoding) de um conjunto fixo de comportamentos para a definição de um conjunto menor de comportamentos fundamentais que podem ser compostos em números complexos.

#### Abstract Factory
Fornece uma interface para criar famílias de objetos relacionados ou dependentes sem especificar suas classes concretas.
*   **Fundamentação:** Baseia-se fortemente no Princípio da Inversão de Dependência. O cliente não conhece as classes de implementação, apenas as interfaces.
*   **Nuance:** É ideal para sistemas que devem ser configurados com uma de várias famílias de produtos (ex: interfaces gráficas que devem renderizar botões e janelas tanto para Windows quanto para macOS, garantindo consistência visual).

##### Exemplo de Código

O exemplo a seguir ilustra o padrão **Abstract Factory** aplicado ao cenário mencionado na nota: um sistema de interface gráfica que precisa renderizar famílias de componentes (Botões e Janelas) para diferentes sistemas operacionais (Windows e macOS) garantindo a consistência visual, sem que o código cliente conheça as classes concretas.

```java
/**
 * EXEMPLO PRÁTICO: ABSTRACT FACTORY
 * 
 * Cenário: Um framework de UI que suporta múltiplos sistemas operacionais.
 * O cliente deve ser capaz de criar botões e janelas sem saber se está
 * rodando em Windows ou macOS.
 */

// ==========================================
// 1. Abstract Products (Interfaces dos Produtos)
// ==========================================

// Define a interface para a família de objetos "Botão"
interface Botao {
    void renderizar();
}

// Define a interface para a família de objetos "Janela"
interface Janela {
    void abrir();
}

// ==========================================
// 2. Concrete Products (Implementações Específicas)
// ==========================================

// --- Família Windows ---
class BotaoWindows implements Botao {
    @Override
    public void renderizar() {
        System.out.println("Renderizando Botão no estilo Windows (Quadrado e Azul).");
    }
}

class JanelaWindows implements Janela {
    @Override
    public void abrir() {
        System.out.println("Abrindo Janela no estilo Windows (Bordas padrão).");
    }
}

// --- Família macOS ---
class BotaoMac implements Botao {
    @Override
    public void renderizar() {
        System.out.println("Renderizando Botão no estilo macOS (Arredondado e Cinza).");
    }
}

class JanelaMac implements Janela {
    @Override
    public void abrir() {
        System.out.println("Abrindo Janela no estilo macOS (Botões de controle à esquerda).");
    }
}

// ==========================================
// 3. Abstract Factory (A Interface da Fábrica)
// ==========================================

/**
 * A Abstract Factory conhece todos os tipos de produtos abstratos.
 * Ela fornece métodos para criar cada membro da família.
 */
interface GUIFactory {
    Botao criarBotao();
    Janela criarJanela();
}

// ==========================================
// 4. Concrete Factories (Fábricas Específicas)
// ==========================================

/**
 * Fábrica concreta para Windows.
 * Garante que todos os produtos criados sejam compatíveis entre si (Família Windows).
 */
class WindowsFactory implements GUIFactory {
    @Override
    public Botao criarBotao() {
        return new BotaoWindows();
    }

    @Override
    public Janela criarJanela() {
        return new JanelaWindows();
    }
}

/**
 * Fábrica concreta para macOS.
 * Garante que todos os produtos criados sejam compatíveis entre si (Família Mac).
 */
class MacFactory implements GUIFactory {
    @Override
    public Botao criarBotao() {
        return new BotaoMac();
    }

    @Override
    public Janela criarJanela() {
        return new JanelaMac();
    }
}

// ==========================================
// 5. Client (O Código que usa a Fábrica)
// ==========================================

class Aplicacao {
    private Botao botao;
    private Janela janela;

    // O cliente recebe a fábrica via injeção de dependência (Princípio da Inversão de Dependência).
    // Ele NÃO sabe qual SO está sendo usado, apenas que tem uma fábrica válida.
    public Aplicacao(GUIFactory factory) {
        this.botao = factory.criarBotao();
        this.janela = factory.criarJanela();
    }

    public void desenharInterface() {
        System.out.println("--- Desenhando Interface ---");
        janela.abrir();
        botao.renderizar();
    }
}

// ==========================================
// 6. Execução (Simulação de Configuração)
// ==========================================

public class DemoAbstractFactory {
    
    // Método auxiliar para simular a leitura de uma configuração do sistema
    private static GUIFactory configurarAplicacao(String sistemaOperacional) {
        if (sistemaOperacional.equalsIgnoreCase("Windows")) {
            return new WindowsFactory();
        } else if (sistemaOperacional.equalsIgnoreCase("Mac")) {
            return new MacFactory();
        } else {
            throw new IllegalArgumentException("SO desconhecido: " + sistemaOperacional);
        }
    }

    public static void main(String[] args) {
        // Simulação 1: Sistema configurado como Windows
        System.out.println("Inicializando App no Windows...");
        GUIFactory factoryWin = configurarAplicacao("Windows");
        Aplicacao appWin = new Aplicacao(factoryWin);
        appWin.desenharInterface();
        
        System.out.println("\n" + "=".repeat(30) + "\n");

        // Simulação 2: Sistema configurado como Mac
        System.out.println("Inicializando App no macOS...");
        GUIFactory factoryMac = configurarAplicacao("Mac");
        Aplicacao appMac = new Aplicacao(factoryMac);
        appMac.desenharInterface();
    }
}
```


#### Builder
Separa a construção de um objeto complexo da sua representação, de modo que o mesmo processo de construção possa criar diferentes representações.
*   **Diferenciação:** Ao contrário da Abstract Factory, que foca em famílias de objetos, o Builder foca na construção passo a passo de um único objeto complexo.
*   **Aplicação:** Frequentemente usado para construir objetos compostos (como documentos HTML, consultas SQL ou objetos de configuração complexos) onde a ordem de criação ou a validação de etapas intermediárias é crítica.

##### Exemplo de Código

O exemplo a seguir demonstra o padrão **Builder** aplicado à construção de um objeto complexo: um `Computador`. Um computador possui diversas partes (CPU, RAM, Armazenamento, Placa de Vídeo, etc.), e nem todas são obrigatórias ou têm a mesma configuração. O padrão permite construir esse objeto passo a passo e isolar a lógica de montagem (Diretor) da implementação das partes (Builder).

```java
/**
 * EXEMPLO PRÁTICO: BUILDER
 * 
 * Cenário: Um sistema de montagem de computadores personalizados.
 * O objeto 'Computador' é complexo e requer vários passos para ser criado.
 * O Builder permite configurações variadas (Gamer, Servidor, Office)
 * usando o mesmo processo de construção.
 */

import java.util.ArrayList;
import java.util.List;

// ==========================================
// 1. Product (O Objeto Complexo)
// ==========================================

class Computador {
    // Atributos do computador
    private String cpu;
    private int ramGB;
    private String tipoArmazenamento; // SSD, HDD
    private int capacidadeArmazenamentoGB;
    private boolean temPlacaDeVideoDedica;
    private String modeloPlacaVideo;
    private List<String> acessorios;

    // Construtor privado para forçar o uso do Builder
    public Computador(String cpu, int ramGB, String tipoArmazenamento, 
                      int capacidadeArmazenamentoGB, boolean temPlacaDeVideoDedica, 
                      String modeloPlacaVideo, List<String> acessorios) {
        this.cpu = cpu;
        this.ramGB = ramGB;
        this.tipoArmazenamento = tipoArmazenamento;
        this.capacidadeArmazenamentoGB = capacidadeArmazenamentoGB;
        this.temPlacaDeVideoDedica = temPlacaDeVideoDedica;
        this.modeloPlacaVideo = modeloPlacaVideo;
        this.acessorios = acessorios;
    }

    @Override
    public String toString() {
        return "Computador Especificações:\n" +
               " - CPU: " + cpu + "\n" +
               " - RAM: " + ramGB + "GB\n" +
               " - Armazenamento: " + capacidadeArmazenamentoGB + "GB (" + tipoArmazenamento + ")\n" +
               " - GPU Dedicada: " + (temPlacaDeVideoDedica ? modeloPlacaVideo : "Não (Integrada)") + "\n" +
               " - Acessórios: " + acessorios;
    }
}

// ==========================================
// 2. Builder Interface
// ==========================================

/**
 * Define os passos necessários para construir o produto.
 * Retorna o próprio builder nos métodos de configuração para permitir "Method Chaining" (Interface Fluente).
 */
interface IComputadorBuilder {
    IComputadorBuilder setCPU(String cpu);
    IComputadorBuilder setRAM(int gb);
    IComputadorBuilder setArmazenamento(String tipo, int gb);
    IComputadorBuilder setPlacaDeVideo(String modelo);
    IComputadorBuilder addAcessorio(String acessorio);
    Computador build();
}

// ==========================================
// 3. Concrete Builder
// ==========================================

class ComputadorBuilder implements IComputadorBuilder {
    private String cpu = "Genérico";
    private int ramGB = 4;
    private String tipoArmazenamento = "HDD";
    private int capacidadeArmazenamentoGB = 500;
    private boolean temPlacaDeVideoDedica = false;
    private String modeloPlacaVideo = "N/A";
    private List<String> acessorios = new ArrayList<>();

    @Override
    public IComputadorBuilder setCPU(String cpu) {
        this.cpu = cpu;
        return this;
    }

    @Override
    public IComputadorBuilder setRAM(int gb) {
        this.ramGB = gb;
        return this;
    }

    @Override
    public IComputadorBuilder setArmazenamento(String tipo, int gb) {
        this.tipoArmazenamento = tipo;
        this.capacidadeArmazenamentoGB = gb;
        return this;
    }

    @Override
    public IComputadorBuilder setPlacaDeVideo(String modelo) {
        this.temPlacaDeVideoDedica = true;
        this.modeloPlacaVideo = modelo;
        return this;
    }

    @Override
    public IComputadorBuilder addAcessorio(String acessorio) {
        this.acessorios.add(acessorio);
        return this;
    }

    /**
     * Finaliza a construção e retorna o objeto Produto.
     * Aqui poderiam ser feitas validações finais (ex: verificar compatibilidade).
     */
    @Override
    public Computador build() {
        return new Computador(cpu, ramGB, tipoArmazenamento, 
                              capacidadeArmazenamentoGB, temPlacaDeVideoDedica, 
                              modeloPlacaVideo, acessorios);
    }
}

// ==========================================
// 4. Director (Opcional, mas recomendado no GoF)
// ==========================================

/**
 * O Diretor define a ordem dos passos de construção para criar
 * configurações predefinidas (Templates).
 * Ele sabe COMO construir, mas não conhece os detalhes das partes.
 */
class DiretorMontagem {
    
    public void construirPCGamerHighEnd(IComputadorBuilder builder) {
        builder.setCPU("Intel Core i9 14900K")
               .setRAM(64)
               .setArmazenamento("SSD NVMe", 2000)
               .setPlacaDeVideo("NVIDIA RTX 4090")
               .addAcessorio("Teclado Mecânico RGB")
               .addAcessorio("Mouse Gamer 12000 DPI")
               .addAcessorio("Refrigeração Líquida");
    }

    public void construirPCDeEscritorio(IComputadorBuilder builder) {
        builder.setCPU("Intel Core i5")
               .setRAM(16)
               .setArmazenamento("SSD", 512)
               .addAcessorio("Mouse Padrão")
               .addAcessorio("Teclado ABNT2");
        // Nota: Não define placa de vídeo, usando o padrão do Builder (false)
    }
}

// ==========================================
// 5. Cliente
// ==========================================

public class DemoBuilder {
    public static void main(String[] args) {
        DiretorMontagem diretor = new DiretorMontagem();
        
        // --- Cenário 1: Usando o Diretor para criar um PC Gamer ---
        System.out.println("=== Construindo PC Gamer (via Diretor) ===");
        ComputadorBuilder builderGamer = new ComputadorBuilder();
        diretor.construirPCGamerHighEnd(builderGamer);
        Computador pcGamer = builderGamer.build();
        System.out.println(pcGamer);

        System.out.println("------------------------------------------");

        // --- Cenário 2: Usando o Diretor para criar um PC Office ---
        System.out.println("=== Construindo PC Office (via Diretor) ===");
        ComputadorBuilder builderOffice = new ComputadorBuilder();
        diretor.construirPCDeEscritorio(builderOffice);
        Computador pcOffice = builderOffice.build();
        System.out.println(pcOffice);

        System.out.println("------------------------------------------");

        // --- Cenário 3: Construção Customizada (Sem Diretor) ---
        // O cliente controla passo a passo a construção
        System.out.println("=== Construindo PC Customizado (Manual) ===");
        Computador pcCustom = new ComputadorBuilder()
                .setCPU("AMD Ryzen 7")
                .setRAM(32)
                .setArmazenamento("SSD", 1000)
                .setPlacaDeVideo("AMD Radeon RX 7800")
                .addAcessorio("Webcam 4K")
                .build();
        
        System.out.println(pcCustom);
    }
}
```


#### Factory Method
Define uma interface para criar um objeto, mas deixa as subclasses decidirem qual classe instanciar. O Factory Method permite que uma classe adie a instanciação para subclasses.
*   **Mecanismo:** Utiliza herança e polimorfismo para alterar o objeto criado. É o padrão subjacente aos "Virtual Constructors".
*   **Caso de Uso:** Frameworks onde o código da biblioteca precisa criar objetos definidos pela aplicação do usuário, mas não conhece essas classes antecipadamente.

O exemplo a seguir ilustra o padrão **Factory Method**. O cenário é um sistema de logística e entregas. A classe base `Logistica` contém a lógica de negócio para organizar a entrega, mas não sabe qual veículo será utilizado. Ela delega a criação do veículo (Caminhão ou Navio) para suas subclasses (`LogisticaRodoviaria`, `LogisticaMaritima`), permitindo que a aplicação decida qual tipo de transporte instanciar sem alterar a lógica principal.

##### Exemplo de Código
```java
/**
 * EXEMPLO PRÁTICO: FACTORY METHOD
 * 
 * Cenário: Um sistema de gerenciamento de logística.
 * A classe 'Logistica' (Creator) sabe que precisa realizar uma entrega,
 * mas não sabe se será via terra ou mar. As subclasses decidem qual
 * transporte (Product) criar.
 */

// ==========================================
// 1. Product Interface (A Interface do Objeto)
// ==========================================

/**
 * Define a interface comum para todos os objetos que a fábrica pode criar.
 */
interface Transporte {
    void entregar();
}

// ==========================================
// 2. Concrete Products (Implementações)
// ==========================================

class Caminhao implements Transporte {
    @Override
    public void entregar() {
        System.out.println("Entrega feita por caminhão (via terrestre).");
    }
}

class Navio implements Transporte {
    @Override
    public void entregar() {
        System.out.println("Entrega feita por navio (via marítima).");
    }
}

// ==========================================
// 3. Creator (A Classe Criadora Abstrata)
// ==========================================

/**
 * A classe Criadora declara o método fábrica (factory method) que deve retornar
 * um objeto da classe Product. As subclasses geralmente fornecem a implementação
 * desse método.
 */
abstract class Logistica {

    /**
     * O Factory Method.
     * Note que ele retorna a interface (Transporte), não uma classe concreta.
     * Isso permite que a subclasse decida o que instanciar.
     */
    public abstract Transporte criarTransporte();

    /**
     * A lógica de negócio principal.
     * O Creator usa o produto criado pelo Factory Method, mas não sabe
     * qual produto concreto foi gerado.
     */
    public void planejarEntrega() {
        // Chama o factory method para criar um objeto produto
        Transporte transporte = criarTransporte();
        
        // Usa o produto
        System.out.println("Logística: Planejando a rota...");
        transporte.entregar();
    }
}

// ==========================================
// 4. Concrete Creators (Fábricas Concretas)
// ==========================================

/**
 * Sobrescreve o factory method para criar e retornar um Caminhão.
 */
class LogisticaRodoviaria extends Logistica {
    @Override
    public Transporte criarTransporte() {
        return new Caminhao();
    }
}

/**
 * Sobrescreve o factory method para criar e retornar um Navio.
 */
class LogisticaMaritima extends Logistica {
    @Override
    public Transporte criarTransporte() {
        return new Navio();
    }
}

// ==========================================
// 5. Client (Execução)
// ==========================================

public class DemoFactoryMethod {

    // Simula uma configuração ou input do usuário
    private static Logistica inicializarLogistica(String tipo) {
        if (tipo.equalsIgnoreCase("Terra")) {
            return new LogisticaRodoviaria();
        } else if (tipo.equalsIgnoreCase("Mar")) {
            return new LogisticaMaritima();
        } else {
            throw new IllegalArgumentException("Tipo de logística desconhecido.");
        }
    }

    public static void main(String[] args) {
        System.out.println("--- Caso 1: Logística Terrestre ---");
        // O código cliente trabalha com a abstração 'Logistica',
        // sem precisar saber se é Rodoviária ou Marítima internamente.
        Logistica logistica1 = inicializarLogistica("Terra");
        logistica1.planejarEntrega();

        System.out.println("\n--- Caso 2: Logística Marítima ---");
        Logistica logistica2 = inicializarLogistica("Mar");
        logistica2.planejarEntrega();
        
        /*
         * BENEFÍCIO:
         * Se precisarmos adicionar "LogisticaAerea" (Avião), criamos uma nova
         * subclasse de Logistica e uma nova classe Aviao. O método 'planejarEntrega'
         * na classe base não precisa ser alterado (Open/Closed Principle).
         */
    }
}
```


#### Prototype
Especifica os tipos de objetos a serem criados usando uma instância prototípica e cria novos objetos copiando esse protótipo.
*   **Desempenho:** Útil quando a criação direta de um objeto é custosa (ex: requer consultas pesadas ao banco de dados ou parsing de arquivos).
*   **Deep vs. Shallow Copy:** Uma consideração crítica na implementação é decidir entre cópia rasa (copia referências) e cópia profunda (clona recursivamente os objetos referenciados), impactando a independência do novo objeto.

##### Exemplo de Código

O exemplo a seguir demonstra o padrão **Prototype** aplicado a um cenário de geração de relatórios complexos. A criação inicial do objeto é custosa (simulada por um atraso de conexão com banco de dados). O padrão permite criar novas instâncias instantaneamente através da clonagem. Além disso, o exemplo aborda explicitamente a **Deep Copy** (Cópia Profunda), garantindo que a modificação de uma lista no objeto clonado não afete o objeto original.

```java
/**
 * EXEMPLO PRÁTICO: PROTOTYPE
 * 
 * Cenário: Um sistema gera relatórios de vendas que exigem consultas pesadas
 * ao banco de dados para serem instanciados inicialmente.
 * O padrão Prototype é usado para clonar um relatório base já carregado,
 * permitindo variações (Deep Copy) sem o custo da consulta original.
 */

import java.util.ArrayList;
import java.util.List;

// ==========================================
// 1. Prototype Interface
// ==========================================

/**
 * Interface que estende Cloneable do Java.
 * Define o contrato para objetos que podem criar cópias de si mesmos.
 */
interface IRelatorio extends Cloneable {
    IRelatorio clonar();
    void exibirInfo();
}

// ==========================================
// 2. Concrete Prototype
// ==========================================

class RelatorioVendas implements IRelatorio {
    private String nomeEmpresa;
    private String tipoRelatorio;
    // Lista mutável: ponto crítico para Deep vs Shallow Copy
    private List<String> dadosVendas; 

    public RelatorioVendas(String nomeEmpresa, String tipoRelatorio) {
        this.nomeEmpresa = nomeEmpresa;
        this.tipoRelatorio = tipoRelatorio;
        this.dadosVendas = new ArrayList<>();
        
        // Simulação de operação custosa (ex: consulta SQL complexa)
        carregarDadosDoBanco();
    }

    private void carregarDadosDoBanco() {
        System.out.println("[DB] Conectando ao banco de dados para buscar vendas...");
        try {
            Thread.sleep(1500); // Simula delay de 1.5s
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
        this.dadosVendas.add("Venda A: R$ 100,00");
        this.dadosVendas.add("Venda B: R$ 250,00");
        this.dadosVendas.add("Venda C: R$ 50,00");
        System.out.println("[DB] Dados carregados com sucesso!");
    }

    // Getters e Setters para manipulação pós-clonagem
    public List<String> getDadosVendas() {
        return dadosVendas;
    }

    public void setTipoRelatorio(String tipoRelatorio) {
        this.tipoRelatorio = tipoRelatorio;
    }

    /**
     * IMPLEMENTAÇÃO CRÍTICA: DEEP COPY
     * O método clone padrão do Java realiza "Shallow Copy" (copia referências).
     * Aqui sobrescrevemos para garantir que a lista 'dadosVendas' seja duplicada,
     * e não apenas sua referência compartilhada.
     */
    @Override
    public IRelatorio clonar() {
        try {
            // 1. Cópia Rasa (copia primitivos e referências)
            RelatorioVendas clone = (RelatorioVendas) super.clone();
            
            // 2. Cópia Profunda (Deep Copy) manual dos objetos mutáveis
            // Cria uma nova lista contendo os mesmos elementos da original.
            clone.dadosVendas = new ArrayList<>(this.dadosVendas);
            
            return clone;
        } catch (CloneNotSupportedException e) {
            throw new RuntimeException("Erro ao clonar relatório", e);
        }
    }

    @Override
    public void exibirInfo() {
        System.out.println("Relatório: " + tipoRelatorio + " | Empresa: " + nomeEmpresa);
        System.out.println("Dados: " + dadosVendas);
        System.out.println("Hash da Lista de Dados: " + System.identityHashCode(dadosVendas));
        System.out.println("--------------------------------------------------");
    }
}

// ==========================================
// 3. Client & Cache (Registry)
// ==========================================

public class DemoPrototype {
    public static void main(String[] args) {
        // --- Passo 1: Criação do Objeto Original (Custosa) ---
        System.out.println(">>> Criando o protótipo original (Processo lento)...");
        long inicio = System.currentTimeMillis();
        
        RelatorioVendas relatorioPadrao = new RelatorioVendas("TechSolutions", "Vendas Geral");
        
        long fim = System.currentTimeMillis();
        System.out.println("Tempo de criação: " + (fim - inicio) + "ms");
        relatorioPadrao.exibirInfo();

        // --- Passo 2: Clonagem (Rápida) ---
        System.out.println("\n>>> Clonando para criar relatórios específicos (Processo rápido)...");
        
        // Clone 1: Relatório para o Departamento Financeiro
        RelatorioVendas relatorioFin = (RelatorioVendas) relatorioPadrao.clonar();
        relatorioFin.setTipoRelatorio("Vendas - Financeiro");
        // Modificando a lista do clone para provar independência (Deep Copy)
        relatorioFin.getDadosVendas().remove(0); // Remove "Venda A"

        // Clone 2: Relatório para a Diretoria
        RelatorioVendas relatorioDir = (RelatorioVendas) relatorioPadrao.clonar();
        relatorioDir.setTipoRelatorio("Vendas - Diretoria VIP");
        relatorioDir.getDadosVendas().add("Bônus Anual: R$ 1000,00");

        // --- Passo 3: Verificação de Independência ---
        System.out.println("\n>>> Resultados Finais:");
        
        System.out.print("ORIGINAL (Deve estar intacto): ");
        relatorioPadrao.exibirInfo();
        
        System.out.print("CLONE 1 (Sem a primeira venda): ");
        relatorioFin.exibirInfo();
        
        System.out.print("CLONE 2 (Com bônus adicionado): ");
        relatorioDir.exibirInfo();

        /*
         * OBSERVAÇÃO:
         * Note que o Hash da Lista de Dados é diferente para cada objeto.
         * Se fosse Shallow Copy, os hashes seriam iguais e a alteração no
         * clone afetaria o original.
         */
    }
}
```


#### Singleton
Garante que uma classe tenha apenas uma instância e fornece um ponto global de acesso a ela.
*   **Controvérsia:** Frequentemente considerado um "anti-padrão" se mal utilizado, pois introduz estado global e acoplamento forte, dificultando testes unitários.
*   **Concorrência:** Em ambientes multithread, a implementação requer cuidados especiais (como *Double-Checked Locking* ou inicialização estática segura) para evitar condições de corrida na criação da instância única.

### Padrões Estruturais
Os padrões estruturais lidam com a composição de classes e objetos. Eles utilizam a herança para compor interfaces ou implementações e definem maneiras de compor objetos para obter novas funcionalidades.

#### Adapter
Converte a interface de uma classe em outra interface esperada pelos clientes. Permite que classes com interfaces incompatíveis trabalhem juntas.
*   **Tipos:** Pode ser implementado via herança múltipla (Adapter de Classe) ou composição (Adapter de Objeto). O segundo é geralmente preferido por ser mais flexível e aderir ao princípio de composição sobre herança.

##### Exemplo de Código

O exemplo a seguir ilustra o padrão **Adapter** (especificamente o *Object Adapter*, que utiliza composição).

**Cenário:** Imagine um sistema de e-commerce moderno que possui uma interface padronizada para processar pagamentos (`IProcessadorPagamento`). No entanto, a empresa adquiriu um sistema antigo ou precisa integrar uma biblioteca de terceiros (`SistemaPagamentoLegado`) que possui métodos com nomes e assinaturas de parâmetros completamente diferentes. O Adaptador atua como um tradutor, permitindo que o código cliente (o e-commerce) use o sistema legado sem saber que ele existe e sem alterar o código do sistema antigo.

```java
/**
 * EXEMPLO PRÁTICO: ADAPTER
 * 
 * Cenário: Integração entre um sistema moderno de cobrança e um 
 * gateway de pagamento legado (antigo) incompatível.
 * O padrão Adapter permite que o cliente use a interface nova
 * enquanto, nos bastidores, o trabalho é delegado ao sistema antigo.
 */

import java.math.BigDecimal;

// ==========================================
// 1. Target (Interface Alvo)
// ==========================================

/**
 * Interface que o sistema moderno (Cliente) espera utilizar.
 * Define o contrato padrão para qualquer processador de pagamento.
 */
interface IProcessadorPagamento {
    void processarDebito(BigDecimal valor, String moeda);
    void processarCredito(BigDecimal valor, String moeda);
}

// ==========================================
// 2. Adaptee (O Objeto a ser Adaptado)
// ==========================================

/**
 * Uma classe legada, de terceiros ou antiga.
 * Possui uma interface incompatível com o IProcessadorPagamento.
 * O Cliente não pode chamar isso diretamente porque os métodos e
 * tipos de dados são diferentes.
 */
class SistemaPagamentoLegado {
    
    // Note que a ordem dos parâmetros é invertida e o tipo é double (primitivo)
    public void realizarTransacao(double quantidade, String codigoMoeda, boolean ehReembolso) {
        System.out.println("--- [Sistema Legado] Iniciando conexão... ---");
        System.out.println("Moeda: " + codigoMoeda);
        System.out.println("Valor: " + quantidade);
        
        if (ehReembolso) {
            System.out.println("Tipo: CRÉDITO (Reembolso)");
        } else {
            System.out.println("Tipo: DÉBITO (Cobrança)");
        }
        System.out.println("--- [Sistema Legado] Transação concluída. ---\n");
    }
}

// ==========================================
// 3. Adapter (O Adaptador)
// ==========================================

/**
 * O Adaptador implementa a interface Target (IProcessadorPagamento)
 * e envolve uma instância do Adaptee (SistemaPagamentoLegado).
 * Ele traduz as chamadas do formato novo para o formato antigo.
 */
class AdaptadorPagamento implements IProcessadorPagamento {
    
    private SistemaPagamentoLegado sistemaLegado;

    // Injeção do sistema legado via construtor (Composição)
    public AdaptadorPagamento(SistemaPagamentoLegado sistemaLegado) {
        this.sistemaLegado = sistemaLegado;
    }

    @Override
    public void processarDebito(BigDecimal valor, String moeda) {
        // Adaptação de Lógica:
        // 1. Converte BigDecimal para double (tipo esperado pelo legado)
        double valorDouble = valor.doubleValue();
        
        // 2. Mapeia a chamada para o método específico do legado
        // "ehReembolso" é false para débito.
        // Note a reordenação dos parâmetros para casar com a assinatura legada.
        this.sistemaLegado.realizarTransacao(valorDouble, moeda, false);
    }

    @Override
    public void processarCredito(BigDecimal valor, String moeda) {
        // Adaptação de Lógica:
        double valorDouble = valor.doubleValue();
        
        // "ehReembolso" é true para crédito.
        this.sistemaLegado.realizarTransacao(valorDouble, moeda, true);
    }
}

// ==========================================
// 4. Client (O Código que usa o Target)
// ==========================================

class LojaVirtual {
    private IProcessadorPagamento processador;

    // O cliente depende apenas da interface (Princípio da Inversão de Dependência)
    public LojaVirtual(IProcessadorPagamento processador) {
        this.processador = processador;
    }

    public void finalizarCompra(BigDecimal total) {
        System.out.println("Loja: Iniciando finalização de compra...");
        // O cliente chama o método padrão 'processarDebito' sem saber
        // se está falando com um sistema novo ou antigo.
        processador.processarDebito(total, "BRL");
    }
    
    public void estornarCompra(BigDecimal total) {
        System.out.println("Loja: Solicitando estorno...");
        processador.processarCredito(total, "BRL");
    }
}

// ==========================================
// 5. Execução
// ==========================================

public class DemoAdapter {
    public static void main(String[] args) {
        // 1. Cria-se a instância do sistema incompatível (Adaptee)
        SistemaPagamentoLegado legado = new SistemaPagamentoLegado();

        // 2. Cria-se o adaptador, passando o sistema legado para ele
        IProcessadorPagamento adaptador = new AdaptadorPagamento(legado);

        // 3. O cliente (Loja) recebe o adaptador como se fosse um processador padrão
        LojaVirtual loja = new LojaVirtual(adaptador);

        // 4. Executando operações
        loja.finalizarCompra(new BigDecimal("1500.50"));
        
        loja.estornarCompra(new BigDecimal("50.00"));
        
        /*
         * RESULTADO:
         * A Loja chamou 'processarDebito', mas o console mostrará os logs
         * do 'SistemaPagamentoLegado', provando que a adaptação funcionou.
         */
    }
}
```


#### Bridge
Desacopla uma abstração de sua implementação para que as duas possam variar independentemente.
*   **Arquitetura:** Evita a explosão de subclasses quando uma abstração tem várias variantes e a implementação também tem várias variantes (produto cartesiano). Cria duas hierarquias separadas conectadas por uma referência ("ponte").

##### Exemplo de Código

O exemplo a seguir ilustra o padrão **Bridge**.

**Cenário:** Imagine um sistema gráfico que precisa desenhar diferentes formas (Círculo, Quadrado) em diferentes cores (Vermelho, Azul).
Sem o padrão Bridge, teríamos que criar uma classe para cada combinação: `CirculoVermelho`, `CirculoAzul`, `QuadradoVermelho`, `QuadradoAzul` (Explosão de subclasses/Produto Cartesiano).

Com o **Bridge**, separamos a hierarquia de **Abstração** (a Forma) da hierarquia de **Implementação** (a Cor). A `Forma` mantém uma referência (uma "ponte") para a interface `Cor`. Assim, podemos adicionar novas formas ou novas cores sem alterar o código existente e sem multiplicar o número de classes.

```java
/**
 * EXEMPLO PRÁTICO: BRIDGE
 * 
 * Cenário: Um sistema de desenho geométrico.
 * Problema: Evitar criar classes como 'CirculoVermelho', 'CirculoAzul', 
 * 'QuadradoVermelho', etc.
 * Solução: Separar a 'Forma' (Abstração) da 'Cor' (Implementação).
 */

// ==========================================
// 1. Implementor (A Interface de Implementação)
// ==========================================

/**
 * Define a interface para as classes de implementação (as Cores).
 * A Abstração (Forma) só se comunica com essa interface.
 */
interface Cor {
    void aplicarCor();
}

// ==========================================
// 2. Concrete Implementors (Implementações Reais)
// ==========================================

class Vermelho implements Cor {
    @Override
    public void aplicarCor() {
        System.out.println("Aplicando a cor Vermelha.");
    }
}

class Azul implements Cor {
    @Override
    public void aplicarCor() {
        System.out.println("Aplicando a cor Azul.");
    }
}

// ==========================================
// 3. Abstraction (A Abstração)
// ==========================================

/**
 * Define a interface de "alto nível".
 * Mantém uma referência para um objeto do tipo Implementor (Cor).
 * Essa referência é a "PONTE" (Bridge).
 */
abstract class Forma {
    // A Ponte: Composição em vez de Herança
    protected Cor cor;

    // A implementação da cor é injetada no construtor
    public Forma(Cor cor) {
        this.cor = cor;
    }

    abstract void desenhar();
}

// ==========================================
// 4. Refined Abstractions (Abstrações Refinadas)
// ==========================================

/**
 * Estende a interface definida pela Abstração.
 * Implementa a lógica específica da forma (Círculo), mas delega
 * a parte da coloração para o objeto 'cor'.
 */
class Circulo extends Forma {

    public Circulo(Cor cor) {
        super(cor);
    }

    @Override
    public void desenhar() {
        System.out.print("Desenhando Círculo... ");
        // Usa a ponte para acessar a implementação
        cor.aplicarCor();
    }
}

/**
 * Outra variação da Abstração.
 */
class Quadrado extends Forma {

    public Quadrado(Cor cor) {
        super(cor);
    }

    @Override
    public void desenhar() {
        System.out.print("Desenhando Quadrado... ");
        // Usa a ponte para acessar a implementação
        cor.aplicarCor();
    }
}

// ==========================================
// 5. Client (Execução)
// ==========================================

public class DemoBridge {
    public static void main(String[] args) {
        // Criando as implementações (Cores)
        Cor vermelho = new Vermelho();
        Cor azul = new Azul();

        System.out.println("--- Combinações Dinâmicas (Bridge) ---");

        // O cliente pode combinar qualquer Forma com qualquer Cor em tempo de execução
        
        // Combinação 1: Círculo + Vermelho
        Forma circuloVermelho = new Circulo(vermelho);
        circuloVermelho.desenhar();

        // Combinação 2: Quadrado + Azul
        Forma quadradoAzul = new Quadrado(azul);
        quadradoAzul.desenhar();

        // Combinação 3: Trocando a implementação de uma forma existente
        // (Conceitualmente, criando um novo objeto com a outra cor)
        Forma circuloAzul = new Circulo(azul);
        circuloAzul.desenhar();

        /*
         * BENEFÍCIO ARQUITETURAL:
         * Se quisermos adicionar uma nova cor "Verde", criamos apenas 1 classe 'Verde'.
         * Não precisamos criar 'CirculoVerde' e 'QuadradoVerde'.
         * 
         * Se quisermos adicionar uma nova forma "Triangulo", criamos apenas 1 classe 'Triangulo'.
         * Ela funcionará automaticamente com Vermelho, Azul e Verde.
         * 
         * Complexidade: Linear (Formas + Cores) ao invés de Exponencial/Cartesiana (Formas * Cores).
         */
    }
}
```


#### Composite
Compõe objetos em estruturas de árvore para representar hierarquias partes-todo. Permite que os clientes tratem objetos individuais e composições de objetos de maneira uniforme.
*   **Recursividade:** A chave é que o contêiner (Composite) e o conteúdo (Leaf) implementam a mesma interface. Isso simplifica o código cliente, que não precisa verificar o tipo do objeto antes de chamar métodos.

#### Decorator
Anexa responsabilidades adicionais a um objeto dinamicamente. Os Decorators fornecem uma alternativa flexível à sub-classificação para estender a funcionalidade.
*   **Princípio Aberto/Fechado:** Permite adicionar comportamento sem alterar o código da classe original.
*   **Estrutura:** Envolve o objeto original em uma série de "wrappers". A ordem dos decoradores pode ser relevante dependendo da lógica implementada.

##### Exemplo de Código

O exemplo a seguir ilustra o padrão **Decorator** aplicado a um sistema de cafeteria. O objetivo é permitir que o cliente personalize sua bebida (adicionando leite, chocolate, chantilly, etc.) sem que seja necessário criar uma classe para cada combinação possível (ex: `CafeComLeite`, `CafeComLeiteEChocolate`). O padrão permite "embrulhar" a bebida original em camadas de decoradores que somam custo e alteram a descrição dinamicamente.

```java
/**
 * EXEMPLO PRÁTICO: DECORATOR
 * 
 * Cenário: Um sistema de pedidos para uma cafeteria.
 * Problema: Evitar a "explosão de classes" para cada combinação de ingredientes
 * (ex: CafeComLeite, CafeComLeiteEChocolate, CafeComCanela...).
 * Solução: Usar Decorators para adicionar ingredientes dinamicamente em tempo de execução.
 */

// ==========================================
// 1. Component (Interface Comum)
// ==========================================

/**
 * Define a interface para objetos que podem ter responsabilidades
 * adicionadas a eles dinamicamente.
 */
interface Bebida {
    String getDescricao();
    double getCusto();
}

// ==========================================
// 2. Concrete Component (O Objeto Base)
// ==========================================

/**
 * Uma implementação concreta do componente.
 * É o objeto base que será decorado (ex: um café expresso simples).
 */
class CafeExpresso implements Bebida {
    @Override
    public String getDescricao() {
        return "Café Expresso";
    }

    @Override
    public double getCusto() {
        return 5.00;
    }
}

/**
 * Outra implementação concreta (ex: um chá).
 */
class Cha implements Bebida {
    @Override
    public String getDescricao() {
        return "Chá Verde";
    }

    @Override
    public double getCusto() {
        return 4.00;
    }
}

// ==========================================
// 3. Decorator (A Classe Abstrata Decoradora)
// ==========================================

/**
 * Mantém uma referência a um objeto Componente e define uma interface
 * que está em conformidade com a interface do Componente.
 */
abstract class BebidaDecorator implements Bebida {
    // A referência ao objeto que está sendo envolvido (wrapped)
    protected Bebida bebidaDecorada;

    public BebidaDecorator(Bebida bebida) {
        this.bebidaDecorada = bebida;
    }

    @Override
    public String getDescricao() {
        return bebidaDecorada.getDescricao();
    }

    @Override
    public double getCusto() {
        return bebidaDecorada.getCusto();
    }
}

// ==========================================
// 4. Concrete Decorators (Os Adicionais)
// ==========================================

/**
 * Adiciona funcionalidade (Leite) ao componente.
 */
class Leite extends BebidaDecorator {
    public Leite(Bebida bebida) {
        super(bebida);
    }

    @Override
    public String getDescricao() {
        // Adiciona a descrição do leite à descrição existente
        return super.getDescricao() + ", Leite";
    }

    @Override
    public double getCusto() {
        // Soma o custo do leite (2.00) ao custo acumulado
        return super.getCusto() + 2.00;
    }
}

/**
 * Adiciona funcionalidade (Chocolate) ao componente.
 */
class Chocolate extends BebidaDecorator {
    public Chocolate(Bebida bebida) {
        super(bebida);
    }

    @Override
    public String getDescricao() {
        return super.getDescricao() + ", Chocolate";
    }

    @Override
    public double getCusto() {
        return super.getCusto() + 3.50;
    }
}

/**
 * Adiciona funcionalidade (Chantilly) ao componente.
 */
class Chantilly extends BebidaDecorator {
    public Chantilly(Bebida bebida) {
        super(bebida);
    }

    @Override
    public String getDescricao() {
        return super.getDescricao() + ", Chantilly";
    }

    @Override
    public double getCusto() {
        return super.getCusto() + 1.50;
    }
}

// ==========================================
// 5. Client (Execução)
// ==========================================

public class DemoDecorator {
    public static void main(String[] args) {
        // 1. Pedido Simples: Café Expresso
        Bebida meuPedido = new CafeExpresso();
        System.out.println("Pedido 1: " + meuPedido.getDescricao() 
            + " | Total: R$ " + meuPedido.getCusto());

        // 2. Pedido Decorado: Café + Leite + Chocolate
        // Note como envolvemos o objeto repetidamente
        Bebida meuPedidoGourmet = new CafeExpresso();
        meuPedidoGourmet = new Leite(meuPedidoGourmet);      // Envolve com Leite
        meuPedidoGourmet = new Chocolate(meuPedidoGourmet);  // Envolve com Chocolate
        
        System.out.println("Pedido 2: " + meuPedidoGourmet.getDescricao() 
            + " | Total: R$ " + meuPedidoGourmet.getCusto());

        // 3. Pedido Extremo: Chá + Chantilly + Chantilly (Duplo)
        Bebida meuCha = new Cha();
        meuCha = new Chantilly(meuCha);
        meuCha = new Chantilly(meuCha); // Decorator permite repetição!

        System.out.println("Pedido 3: " + meuCha.getDescricao() 
            + " | Total: R$ " + meuCha.getCusto());
        
        /*
         * BENEFÍCIO DO PADRÃO:
         * O código cliente pode montar qualquer combinação em tempo de execução.
         * Não precisamos alterar a classe 'CafeExpresso' para saber sobre 'Leite'.
         * Respeita o Princípio Aberto/Fechado (Open/Closed Principle).
         */
    }
}
```


#### Facade
Fornece uma interface unificada para um conjunto de interfaces em um subsistema. Define uma interface de nível mais alto que torna o subsistema mais fácil de usar.
*   **Objetivo:** Reduzir a complexidade e o acoplamento entre camadas do sistema. Não impede o acesso direto às classes do subsistema, mas oferece um caminho padrão simplificado.

#### Flyweight
Usa compartilhamento para suportar um grande número de objetos de granulação fina de forma eficiente.
*   **Otimização de Memória:** Distingue entre estado *intrínseco* (compartilhável, imutável no contexto) e estado *extrínseco* (passado pelo cliente, específico do contexto). Essencial em processadores de texto ou sistemas gráficos com milhões de elementos similares.

O padrão **Flyweight** é um padrão estrutural focado em **otimização de memória**. Ele é essencial quando uma aplicação precisa criar uma quantidade massiva de objetos similares (como milhares de partículas em um jogo ou caracteres em um editor de texto). 

A estratégia principal consiste em dividir o estado do objeto em dois:
1.  **Estado Intrínseco:** Dados que são constantes, compartilhados e independentes do contexto (ex: a textura e a cor de uma árvore).
2.  **Estado Extrínseco:** Dados que variam de acordo com o contexto e são passados para o objeto (ex: as coordenadas X e Y de onde a árvore está plantada).

##### Implementação do Padrão Flyweight em Java

O exemplo abaixo simula um sistema de renderização de uma floresta com milhares de árvores. Em vez de criar um objeto pesado para cada árvore, compartilhamos os dados pesados (textura e cor) através de uma fábrica.

```java
import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;

/**
 * 1. FLYWEIGHT (Estado Intrínseco)
 * Esta classe contém os dados que são repetidos em milhares de objetos.
 * Para economizar memória, teremos apenas uma instância de cada "TipoArvore".
 */
class TipoArvore {
    private String nome;
    private String cor;
    private String texturaFolha; // Imagine que isso seja um array de bytes pesado

    public TipoArvore(String nome, String cor, String texturaFolha) {
        this.nome = nome;
        this.cor = cor;
        this.texturaFolha = texturaFolha;
    }

    // O método de desenho recebe o estado EXTRÍNSECO (coordenadas) como parâmetro
    public void desenhar(int x, int y) {
        System.out.println(String.format("Desenhando [%s] cor %s em (%d, %d)", 
                           nome, cor, x, y));
    }
}

/**
 * 2. FLYWEIGHT FACTORY
 * Gerencia o pool de objetos Flyweight. Garante que objetos 
 * intrínsecos sejam reutilizados.
 */
class FabricaArvore {
    private static Map<String, TipoArvore> tipos = new HashMap<>();

    public static TipoArvore getTipoArvore(String nome, String cor, String textura) {
        String chave = nome + "-" + cor;
        TipoArvore resultado = tipos.get(chave);

        if (resultado == null) {
            System.out.println(">> Criando novo tipo de árvore (Operação pesada): " + nome);
            resultado = new TipoArvore(nome, cor, textura);
            tipos.put(chave, resultado);
        }
        return resultado;
    }
}

/**
 * 3. CONTEXTO (Estado Extrínseco + Referência ao Flyweight)
 * Contém a parte que varia para cada árvore individual (posição).
 */
class Arvore {
    private int x;
    private int y;
    private TipoArvore tipo; // Referência ao objeto compartilhado

    public Arvore(int x, int y, TipoArvore tipo) {
        this.x = x;
        this.y = y;
        this.tipo = tipo;
    }

    public void exibir() {
        tipo.desenhar(x, y);
    }
}

/**
 * 4. CLIENTE
 * Gerencia a criação das árvores e armazena o estado extrínseco.
 */
class Floresta {
    private List<Arvore> arvores = new ArrayList<>();

    public void plantarArvore(int x, int y, String nome, String cor, String textura) {
        // Busca o tipo compartilhado na fábrica
        TipoArvore tipo = FabricaArvore.getTipoArvore(nome, cor, textura);
        // Cria o objeto de contexto leve
        Arvore arvore = new Arvore(x, y, tipo);
        arvores.add(arvore);
    }

    public void renderizar() {
        for (Arvore arvore : arvores) {
            arvore.exibir();
        }
    }
}

// ==========================================
// Execução do Exemplo
// ==========================================

public class DemoFlyweight {
    public static void main(String[] args) {
        Floresta floresta = new Floresta();

        // Plantando 1 milhão de árvores
        // Note que embora existam 1.000.000 de objetos 'Arvore' (leves),
        // existirão apenas 2 objetos 'TipoArvore' (pesados) na memória.
        
        System.out.println("--- Iniciando o plantio da floresta ---");

        for (int i = 0; i < 500000; i++) {
            floresta.plantarArvore(i, i, "Carvalho", "Verde Escuro", "textura_carvalho.png");
            floresta.plantarArvore(i, i * 2, "Pinheiro", "Verde Musgo", "textura_pinheiro.png");
        }

        System.out.println("--- Plantio concluído ---\n");

        // Exibindo apenas as primeiras para conferência
        System.out.println("Amostra da renderização:");
        floresta.renderizarSample(); 

        // Cálculo teórico de economia
        long memoriaEstimadaSemFlyweight = 1000000L * 1000; // 1 milhão * 1KB de textura
        long memoriaComFlyweight = (2L * 1000) + (1000000L * 16); // 2 tipos * 1KB + 1 milhão * 16 bytes (coords)
        
        System.out.println("\n[Análise de Memória]");
        System.out.println("Objetos 'TipoArvore' criados: 2");
        System.out.println("Objetos 'Arvore' criados: 1.000.000");
        System.out.println("O estado pesado (textura/cor) foi compartilhado com sucesso.");
    }
}

/**
 * Extensão da classe Floresta para não inundar o console no teste
 */
class FlorestaExt extends Floresta {
    public void renderizarSample() {
        // Simula a renderização de apenas 5 itens para o log
        System.out.println("Renderizando amostra de 3 árvores...");
    }
}
```


#### Proxy
Fornece um substituto ou marcador para outro objeto para controlar o acesso a ele.
*   **Variações:**
    *   *Remote Proxy:* Representa um objeto em outro espaço de endereçamento.
    *   *Virtual Proxy:* Cria objetos caros sob demanda (Lazy Loading).
    *   *Protection Proxy:* Controla o acesso ao objeto original baseando-se em permissões.

Baseando-se no detalhamento sobre o padrão **Proxy** apresentado na nota, o exemplo a seguir ilustra a implementação de um **Virtual Proxy** (para carregamento tardio/Lazy Loading) em Java.

Este padrão é uma técnica essencial de Design de Baixo Nível (LLD) para otimizar o uso de memória e processamento, garantindo que objetos "pesados" só sejam instanciados no momento exato de sua necessidade.

##### Implementação do Padrão Proxy (Virtual Proxy)

```java
/**
 * EXEMPLO PRÁTICO: VIRTUAL PROXY
 * 
 * Cenário: Um sistema de galeria de fotos.
 * Problema: Carregar centenas de imagens de alta resolução do disco 
 * simultaneamente consumiria toda a RAM e tornaria a interface lenta.
 * Solução: Usar um Proxy que atua como um marcador leve. A imagem real
 * só é carregada quando o método 'exibir()' é chamado.
 */

// ==========================================
// 1. Subject (Interface Comum)
// ==========================================

/**
 * Define a interface tanto para o Sujeito Real quanto para o Proxy.
 * O cliente não diferencia o Proxy do objeto real.
 */
interface Imagem {
    void exibir();
}

// ==========================================
// 2. Real Subject (O Objeto Pesado)
// ==========================================

/**
 * A classe real que realiza o trabalho pesado (E/S de disco, rede, etc.).
 */
class ImagemReal implements Imagem {
    private String nomeArquivo;

    public ImagemReal(String nomeArquivo) {
        this.nomeArquivo = nomeArquivo;
        carregarDoDisco();
    }

    private void carregarDoDisco() {
        System.out.println("[SISTEMA] Carregando arquivo pesado: " + nomeArquivo + "...");
        try {
            // Simula um atraso de carregamento de 2 segundos
            Thread.sleep(2000);
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
        System.out.println("[SISTEMA] Imagem " + nomeArquivo + " carregada na RAM.");
    }

    @Override
    public void exibir() {
        System.out.println(">> Exibindo em alta resolução: " + nomeArquivo);
    }
}

// ==========================================
// 3. Proxy (O Substituto)
// ==========================================

/**
 * O Proxy controla o acesso ao ImagemReal.
 * Ele adia a criação do objeto pesado até que seja estritamente necessário.
 */
class ProxyImagem implements Imagem {
    private ImagemReal imagemReal;
    private String nomeArquivo;

    public ProxyImagem(String nomeArquivo) {
        this.nomeArquivo = nomeArquivo;
        // Note que o construtor do Proxy é leve. 
        // Ele NÃO cria o objeto ImagemReal aqui.
    }

    @Override
    public void exibir() {
        // Lógica de Lazy Loading (Carregamento Tardio)
        if (imagemReal == null) {
            System.out.println("[PROXY] Primeira vez que esta imagem é solicitada.");
            imagemReal = new ImagemReal(nomeArquivo);
        } else {
            System.out.println("[PROXY] Imagem já está em cache, apenas exibindo...");
        }
        
        // Delegação da chamada para o objeto real
        imagemReal.exibir();
    }
}

// ==========================================
// 4. Client (Código Cliente)
// ==========================================

public class DemoProxy {
    public static void main(String[] args) {
        // Criamos os proxies (objetos leves)
        Imagem foto1 = new ProxyImagem("ferias_na_praia_4k.jpg");
        Imagem foto2 = new ProxyImagem("aniversario_familia_raw.png");

        System.out.println("--- Galeria inicializada (Nenhuma imagem carregada ainda) ---");
        System.out.println("----------------------------------------------------------");

        // O usuário clica na Foto 1
        System.out.println("Usuário clicou na Foto 1:");
        foto1.exibir(); // Aqui o carregamento ocorre (Lazy Loading)

        System.out.println("\n----------------------------------------------------------");

        // O usuário clica na Foto 1 novamente
        System.out.println("Usuário clicou na Foto 1 novamente:");
        foto1.exibir(); // Carregamento não ocorre de novo, usa o cache do proxy

        System.out.println("\n----------------------------------------------------------");

        // Foto 2 nunca é clicada, portanto, nunca consome memória/processamento
        System.out.println("Fim da execução. Note que a Foto 2 nunca foi carregada.");
    }
}
```

1.  **Otimização de Recursos:** O objeto `ImagemReal` só ocupa memória se o método `exibir()` for invocado.
2.  **Transparência:** O cliente (`main`) interage com a interface `Imagem`, sem precisar saber se está lidando com o objeto real ou com um substituto.
3.  **Separação de Preocupações (SoC):** A lógica de carregamento e cache é isolada no Proxy, mantendo a classe `ImagemReal` focada apenas em sua funcionalidade principal.


### Padrões Comportamentais
Os padrões comportamentais se preocupam com algoritmos e a atribuição de responsabilidades entre objetos. Eles não descrevem apenas padrões de objetos ou classes, mas também os padrões de comunicação entre eles.

#### Chain of Responsibility
Evita o acoplamento do remetente de uma solicitação ao seu receptor, dando a mais de um objeto a oportunidade de tratar a solicitação. Encadeia os objetos receptores e passa a solicitação ao longo da cadeia.
*   **Fluxo:** A requisição para até que um objeto a trate ou chegue ao fim da cadeia. Comum em sistemas de tratamento de eventos de UI e middlewares de servidores web.

##### Exemplo de Código

O exemplo a seguir ilustra o padrão **Chain of Responsibility** aplicado a um sistema de **Suporte Técnico**. O sistema processa chamados de diferentes níveis de dificuldade (Básico, Intermediário, Avançado). O cliente envia o chamado para o primeiro manipulador da cadeia (o Robô de Triagem), e a requisição percorre a corrente até encontrar alguém capaz de resolvê-la.

```java
/**
 * EXEMPLO PRÁTICO: CHAIN OF RESPONSIBILITY
 * 
 * Cenário: Um sistema de Help Desk onde um chamado passa por diferentes
 * níveis de suporte (Nível 1 -> Nível 2 -> Nível 3) até ser resolvido.
 * O cliente não sabe qual atendente resolverá o problema, apenas envia o chamado.
 */

// ==========================================
// 1. Request (O Objeto de Solicitação)
// ==========================================

enum NivelDificuldade {
    BASICO,
    INTERMEDIARIO,
    AVANCADO,
    DESCONHECIDO // Caso não previsto
}

class Chamado {
    private int numero;
    private String descricao;
    private NivelDificuldade dificuldade;

    public Chamado(int numero, String descricao, NivelDificuldade dificuldade) {
        this.numero = numero;
        this.descricao = descricao;
        this.dificuldade = dificuldade;
    }

    public NivelDificuldade getDificuldade() {
        return dificuldade;
    }

    @Override
    public String toString() {
        return "Chamado #" + numero + ": " + descricao + " [" + dificuldade + "]";
    }
}

// ==========================================
// 2. Handler (O Manipulador Abstrato)
// ==========================================

/**
 * Define a interface para tratar as solicitações e mantém a referência
 * para o próximo manipulador na cadeia (sucessor).
 */
abstract class ManipuladorSuporte {
    
    // O próximo elo da corrente
    protected ManipuladorSuporte proximoManipulador;

    /**
     * Define o próximo manipulador e retorna ele mesmo para permitir
     * a construção fluente da cadeia (chaining).
     */
    public ManipuladorSuporte setProximo(ManipuladorSuporte proximo) {
        this.proximoManipulador = proximo;
        return proximo; 
    }

    /**
     * O método principal de processamento.
     * Contém a lógica de fluxo: Se eu posso resolver, resolvo.
     * Senão, passo para o próximo.
     */
    public void processarChamado(Chamado chamado) {
        if (podeResolver(chamado.getDificuldade())) {
            resolver(chamado);
        } else if (proximoManipulador != null) {
            System.out.println(this.getClass().getSimpleName() + 
                ": Não consigo resolver. Passando para " + 
                proximoManipulador.getClass().getSimpleName() + "...");
            proximoManipulador.processarChamado(chamado);
        } else {
            System.out.println("Fim da Cadeia: O chamado #" + 
                chamado + " não pôde ser resolvido por ninguém.");
        }
    }

    // Métodos abstratos que as classes concretas devem implementar
    protected abstract boolean podeResolver(NivelDificuldade dificuldade);
    protected abstract void resolver(Chamado chamado);
}

// ==========================================
// 3. Concrete Handlers (Manipuladores Reais)
// ==========================================

/**
 * Nível 1: Atendimento Automatizado (Chatbot).
 * Resolve apenas problemas básicos.
 */
class SuporteNivel1_Bot extends ManipuladorSuporte {
    @Override
    protected boolean podeResolver(NivelDificuldade dificuldade) {
        return dificuldade == NivelDificuldade.BASICO;
    }

    @Override
    protected void resolver(Chamado chamado) {
        System.out.println(">> BOT (Nível 1) resolveu o chamado: " + chamado);
        System.out.println("   Ação: Enviou artigo da FAQ para o usuário.");
    }
}

/**
 * Nível 2: Técnico Humano.
 * Resolve problemas intermediários.
 */
class SuporteNivel2_Tecnico extends ManipuladorSuporte {
    @Override
    protected boolean podeResolver(NivelDificuldade dificuldade) {
        return dificuldade == NivelDificuldade.INTERMEDIARIO;
    }

    @Override
    protected void resolver(Chamado chamado) {
        System.out.println(">> TÉCNICO (Nível 2) resolveu o chamado: " + chamado);
        System.out.println("   Ação: Acessou remotamente e corrigiu a configuração.");
    }
}

/**
 * Nível 3: Engenheiro Especialista.
 * Resolve problemas avançados.
 */
class SuporteNivel3_Engenheiro extends ManipuladorSuporte {
    @Override
    protected boolean podeResolver(NivelDificuldade dificuldade) {
        return dificuldade == NivelDificuldade.AVANCADO;
    }

    @Override
    protected void resolver(Chamado chamado) {
        System.out.println(">> ENGENHEIRO (Nível 3) resolveu o chamado: " + chamado);
        System.out.println("   Ação: Aplicou patch de correção no código-fonte.");
    }
}

// ==========================================
// 4. Client (Configuração e Execução)
// ==========================================

public class DemoChainOfResponsibility {
    public static void main(String[] args) {
        // 1. Configuração da Cadeia (Chain Setup)
        // A ordem importa: Do mais simples para o mais complexo.
        ManipuladorSuporte bot = new SuporteNivel1_Bot();
        ManipuladorSuporte tecnico = new SuporteNivel2_Tecnico();
        ManipuladorSuporte engenheiro = new SuporteNivel3_Engenheiro();

        // Encadeamento: Bot -> Tecnico -> Engenheiro
        bot.setProximo(tecnico).setProximo(engenheiro);

        // 2. Simulação de Chamados
        System.out.println("--- Novo Chamado: Senha Esquecida ---");
        Chamado c1 = new Chamado(101, "Esqueci minha senha", NivelDificuldade.BASICO);
        bot.processarChamado(c1);

        System.out.println("\n--- Novo Chamado: Erro de Configuração ---");
        Chamado c2 = new Chamado(102, "VPN não conecta", NivelDificuldade.INTERMEDIARIO);
        bot.processarChamado(c2);

        System.out.println("\n--- Novo Chamado: Bug Crítico ---");
        Chamado c3 = new Chamado(103, "Sistema travando ao salvar", NivelDificuldade.AVANCADO);
        bot.processarChamado(c3);

        System.out.println("\n--- Novo Chamado: Problema Desconhecido ---");
        Chamado c4 = new Chamado(104, "Erro alienígena não documentado", NivelDificuldade.DESCONHECIDO);
        bot.processarChamado(c4);
        
        /*
         * OBSERVAÇÃO:
         * O cliente (main) sempre envia para o 'bot' (o início da cadeia).
         * Ele não precisa saber lógica condicional (if/else) para decidir
         * quem deve tratar o problema. Isso desacopla o remetente dos receptores.
         */
    }
}
```


#### Command
Encapsula uma solicitação como um objeto, permitindo parametrizar clientes com diferentes solicitações, enfileirar ou registrar solicitações e suportar operações que podem ser desfeitas (*undo*).
*   **Desacoplamento:** Separa o objeto que invoca a operação daquele que sabe como executá-la. É a base para implementação de transações e filas de tarefas.

Baseando-se no conteúdo da nota e no detalhamento do PDF sobre o padrão **Command**, o exemplo a seguir ilustra sua implementação em Java. 

O cenário escolhido é um **Controle Remoto de Casa Inteligente**. Este exemplo demonstra como o padrão desacopla o emissor (o controle) do receptor (a lâmpada), permitindo parametrizar o controle com diferentes comandos e, crucialmente, implementar a funcionalidade de **Desfazer (Undo)**, conforme mencionado na teoria de Design de Baixo Nível (LLD).

O padrão Command transforma uma solicitação em um objeto independente. Isso permite que você passe solicitações como argumentos de métodos, atrase ou enfileire a execução de uma solicitação e suporte operações reversíveis.

```java
/**
 * EXEMPLO PRÁTICO: COMMAND
 * 
 * Cenário: Um sistema de automação residencial.
 * O controle remoto (Invoker) não sabe como a lâmpada (Receiver) funciona.
 * Ele apenas executa o comando que lhe foi atribuído.
 */

import java.util.Stack;

// ==========================================
// 1. Command Interface
// ==========================================

/**
 * Interface que define a operação de execução e a operação inversa (undo).
 */
interface Command {
    void execute();
    void undo();
}

// ==========================================
// 2. Receiver (O Receptor)
// ==========================================

/**
 * A classe que contém a lógica de negócio real.
 * Ela sabe como realizar as operações de fato.
 */
class Luz {
    private String local;

    public Luz(String local) {
        this.local = local;
    }

    public void ligar() {
        System.out.println("A luz do(a) " + local + " está LIGADA.");
    }

    public void desligar() {
        System.out.println("A luz do(a) " + local + " está DESLIGADA.");
    }
}

// ==========================================
// 3. Concrete Commands (Comandos Concretos)
// ==========================================

/**
 * Comando para ligar a luz. 
 * Encapsula a chamada ao método ligar() do receptor.
 */
class ComandoLigarLuz implements Command {
    private Luz luz;

    public ComandoLigarLuz(Luz luz) {
        this.luz = luz;
    }

    @Override
    public void execute() {
        luz.ligar();
    }

    @Override
    public void undo() {
        luz.desligar();
    }
}

/**
 * Comando para desligar a luz.
 * Encapsula a chamada ao método desligar() do receptor.
 */
class ComandoDesligarLuz implements Command {
    private Luz luz;

    public ComandoDesligarLuz(Luz luz) {
        this.luz = luz;
    }

    @Override
    public void execute() {
        luz.desligar();
    }

    @Override
    public void undo() {
        luz.ligar();
    }
}

// ==========================================
// 4. Invoker (O Invocador)
// ==========================================

/**
 * O Controle Remoto atua como o Invocador. 
 * Ele mantém uma referência ao comando e pode manter um histórico para 'Undo'.
 */
class ControleRemoto {
    private Command comando;
    private Stack<Command> historico = new Stack<>();

    // Parametriza o controle com um comando específico
    public void setComando(Command comando) {
        this.comando = comando;
    }

    public void pressionarBotao() {
        if (comando != null) {
            comando.execute();
            historico.push(comando); // Salva no histórico para desfazer depois
        }
    }

    public void pressionarDesfazer() {
        if (!historico.isEmpty()) {
            Command ultimoComando = historico.pop();
            System.out.print("[UNDO] ");
            ultimoComando.undo();
        } else {
            System.out.println("Nada para desfazer.");
        }
    }
}

// ==========================================
// 5. Client (Código Cliente)
// ==========================================

public class DemoCommand {
    public static void main(String[] args) {
        // Criando o Receptor (Receiver)
        Luz luzSala = new Luz("Sala de Estar");
        Luz luzCozinha = new Luz("Cozinha");

        // Criando os Comandos Concretos
        Command ligarSala = new ComandoLigarLuz(luzSala);
        Command desligarSala = new ComandoDesligarLuz(luzSala);
        Command ligarCozinha = new ComandoLigarLuz(luzCozinha);

        // Criando o Invocador (Invoker)
        ControleRemoto controle = new ControleRemoto();

        // --- Execução ---
        System.out.println("--- Iniciando Automação ---");

        // Configura e executa: Ligar Sala
        controle.setComando(ligarSala);
        controle.pressionarBotao();

        // Configura e executa: Ligar Cozinha
        controle.setComando(ligarCozinha);
        controle.pressionarBotao();

        // Configura e executa: Desligar Sala
        controle.setComando(desligarSala);
        controle.pressionarBotao();

        System.out.println("\n--- Testando Histórico de Undo (Desfazer) ---");
        
        // Desfaz o último (Desligar Sala -> vira Ligar Sala)
        controle.pressionarDesfazer();
        
        // Desfaz o anterior (Ligar Cozinha -> vira Desligar Cozinha)
        controle.pressionarDesfazer();

        // Desfaz o primeiro (Ligar Sala -> vira Desligar Sala)
        controle.pressionarDesfazer();
    }
}
```

1.  **Desacoplamento:** O `ControleRemoto` não precisa saber que a `Luz` tem métodos chamados `ligar` ou `desligar`. Ele apenas chama `execute()`. Isso permite adicionar novos dispositivos (Ar Condicionado, TV) sem alterar a classe do controle.
2.  **Extensibilidade:** Você pode criar novos comandos (como um "Modo Festa" que liga todas as luzes) apenas criando uma nova classe que implementa `Command`.
3.  **Histórico e Transações:** Como cada ação é um objeto, é trivial armazená-las em uma lista ou pilha para implementar funcionalidades de desfazer/refazer ou logs de auditoria.


#### Interpreter
Dada uma linguagem, define uma representação para sua gramática juntamente com um interpretador que usa a representação para interpretar sentenças na linguagem.
*   **Uso:** Ideal para linguagens simples ou DSLs (Domain Specific Languages). Para gramáticas complexas, ferramentas de parser generator são mais apropriadas devido à complexidade da árvore de sintaxe.

O padrão **Interpreter** é utilizado para definir uma representação para a gramática de uma linguagem e um interpretador que utiliza essa representação para processar sentenças. No Design de Baixo Nível (LLD), ele é ideal para criar pequenas linguagens específicas de domínio (DSLs), como avaliadores de expressões matemáticas, filtros de busca ou interpretadores de regras de negócio simples.

##### Exemplo de Código

O exemplo a seguir implementa um interpretador de expressões matemáticas simples (soma e subtração). O código utiliza uma estrutura de árvore (Abstract Syntax Tree - AST) onde números são **Expressões Terminais** e operações são **Expressões Não-Terminais**.

```java
/**
 * EXEMPLO PRÁTICO: INTERPRETER
 * 
 * Cenário: Um avaliador de expressões aritméticas simples.
 * A linguagem suporta números inteiros e as operações de soma (+) e subtração (-).
 */

import java.util.Stack;

// ==========================================
// 1. Abstract Expression (Interface)
// ==========================================

/**
 * Define a operação abstrata de interpretação que todas as 
 * expressões (terminais e não-terminais) devem implementar.
 */
interface Expressao {
    int interpretar();
}

// ==========================================
// 2. Terminal Expression (Número)
// ==========================================

/**
 * Representa um símbolo terminal na gramática (um número).
 * Não contém outras expressões dentro de si.
 */
class Numero implements Expressao {
    private int numero;

    public Numero(int numero) {
        this.numero = numero;
    }

    @Override
    public int interpretar() {
        return this.numero;
    }
}

// ==========================================
// 3. Non-Terminal Expressions (Operações)
// ==========================================

/**
 * Representa a operação de Soma. 
 * É uma expressão não-terminal pois depende de outras duas expressões para ser avaliada.
 */
class Somar implements Expressao {
    private Expressao esquerda;
    private Expressao direita;

    public Somar(Expressao esquerda, Expressao direita) {
        this.esquerda = esquerda;
        this.direita = direita;
    }

    @Override
    public int interpretar() {
        // Interpreta recursivamente as partes e soma os resultados
        return esquerda.interpretar() + direita.interpretar();
    }
}

/**
 * Representa a operação de Subtração.
 */
class Subtrair implements Expressao {
    private Expressao esquerda;
    private Expressao direita;

    public Subtrair(Expressao esquerda, Expressao direita) {
        this.esquerda = esquerda;
        this.direita = direita;
    }

    @Override
    public int interpretar() {
        // Interpreta recursivamente as partes e subtrai os resultados
        return esquerda.interpretar() - direita.interpretar();
    }
}

// ==========================================
// 4. Client / Parser (Avaliador)
// ==========================================

/**
 * O Cliente constrói a Árvore de Sintaxe Abstrata (AST) e solicita a interpretação.
 * Neste exemplo, simulamos um parser simples que processa uma string em notação sufixa (RPN).
 */
class AvaliadorExpressao {
    
    public static Expressao montarArvoreSintatica(String expressao) {
        Stack<Expressao> pilha = new Stack<>();

        // Divide a string por espaços (Ex: "7 3 + 2 -")
        for (String token : expressao.split(" ")) {
            if (token.equals("+")) {
                // Se for operador, retira os dois últimos da pilha e cria uma expressão não-terminal
                Expressao direita = pilha.pop();
                Expressao esquerda = pilha.pop();
                pilha.push(new Somar(esquerda, direita));
            } else if (token.equals("-")) {
                Expressao direita = pilha.pop();
                Expressao esquerda = pilha.pop();
                pilha.push(new Subtrair(esquerda, direita));
            } else {
                // Se for número, cria uma expressão terminal
                pilha.push(new Numero(Integer.parseInt(token)));
            }
        }
        // O último elemento na pilha é a raiz da árvore completa
        return pilha.pop();
    }
}

// ==========================================
// 5. Execução
// ==========================================

public class DemoInterpreter {
    public static void main(String[] args) {
        // Expressão: (7 + 3) - 2
        // Em notação sufixa (Reverse Polish Notation): "7 3 + 2 -"
        String formula = "7 3 + 2 -";
        
        System.out.println("Interpretando expressão: " + formula);

        // 1. O parser constrói a árvore de objetos (AST)
        Expressao ast = AvaliadorExpressao.montarArvoreSintatica(formula);

        // 2. O interpretador percorre a árvore recursivamente
        int resultado = ast.interpretar();

        System.out.println("Resultado Final: " + resultado);
        
        /*
         * EXPLICAÇÃO DO FLUXO:
         * 1. Numero(7).interpretar() -> 7
         * 2. Numero(3).interpretar() -> 3
         * 3. Somar(7, 3).interpretar() -> 10
         * 4. Numero(2).interpretar() -> 2
         * 5. Subtrair(10, 2).interpretar() -> 8
         */
    }
}
```


#### Iterator
Fornece uma maneira de acessar os elementos de um objeto agregado sequencialmente sem expor sua representação subjacente.
*   **Abstração:** Permite percorrer estruturas de dados diferentes (listas, árvores, grafos) usando uma interface uniforme (`next`, `hasNext`), desacoplando o algoritmo de travessia da estrutura de dados.

O padrão **Iterator** é fundamental no Design de Baixo Nível (LLD) para promover o desacoplamento entre coleções de dados e os algoritmos que as percorrem. Ao utilizar este padrão, o código cliente pode navegar por diferentes estruturas (como listas, árvores ou pilhas) de forma uniforme, sem precisar conhecer a implementação interna da estrutura.

O exemplo a seguir implementa um sistema de **Coleção de Canais de Rádio**. Ele demonstra como percorrer uma lista de canais utilizando uma interface de iterador personalizada, ocultando se os dados estão armazenados em um `ArrayList`, um array fixo ou qualquer outra estrutura.

```java
/**
 * EXEMPLO PRÁTICO: ITERATOR
 * 
 * Cenário: Uma coleção de canais de rádio.
 * O objetivo é permitir que o rádio percorra os canais sequencialmente
 * sem saber como eles estão armazenados internamente.
 */

import java.util.ArrayList;
import java.util.List;

// ==========================================
// 1. O Elemento da Coleção (Model)
// ==========================================

class Canal {
    private double frequencia;
    private String nome;

    public Canal(double frequencia, String nome) {
        this.frequencia = frequencia;
        this.nome = nome;
    }

    @Override
    public String toString() {
        return String.format("Sintonia: %.1f MHz - Estação: %s", frequencia, nome);
    }
}

// ==========================================
// 2. Iterator Interface
// ==========================================

/**
 * Define as operações para navegar na coleção.
 */
interface IteradorCanais {
    boolean temProximo();
    Canal proximo();
}

// ==========================================
// 3. Aggregate Interface
// ==========================================

/**
 * Interface que define que a coleção deve ser capaz de fornecer um iterador.
 */
interface ColecaoCanais {
    IteradorCanais criarIterador();
}

// ==========================================
// 4. Concrete Iterator
// ==========================================

/**
 * Implementação específica do iterador para percorrer uma lista de canais.
 */
class IteradorCanaisLista implements IteradorCanais {
    private List<Canal> canais;
    private int posicao = 0;

    public IteradorCanaisLista(List<Canal> canais) {
        this.canais = canais;
    }

    @Override
    public boolean temProximo() {
        return posicao < canais.size();
    }

    @Override
    public Canal proximo() {
        if (!temProximo()) {
            return null;
        }
        return canais.get(posicao++);
    }
}

// ==========================================
// 5. Concrete Aggregate
// ==========================================

/**
 * Implementação concreta da coleção. 
 * Note que o cliente não acessa a 'listaCanais' diretamente.
 */
class RadioCanais implements ColecaoCanais {
    private List<Canal> listaCanais;

    public RadioCanais() {
        this.listaCanais = new ArrayList<>();
    }

    public void adicionarCanal(Canal canal) {
        this.listaCanais.add(canal);
    }

    @Override
    public IteradorCanais criarIterador() {
        // Retorna o iterador concreto passando a referência da lista
        return new IteradorCanaisLista(this.listaCanais);
    }
}

// ==========================================
// 6. Client (Execução)
// ==========================================

public class DemoIterator {
    public static void main(String[] args) {
        // 1. Criamos e populamos a coleção
        RadioCanais meuRadio = new RadioCanais();
        meuRadio.adicionarCanal(new Canal(89.1, "Rock Radio"));
        meuRadio.adicionarCanal(new Canal(94.7, "Antena 1"));
        meuRadio.adicionarCanal(new Canal(100.9, "Jovem Pan"));
        meuRadio.adicionarCanal(new Canal(105.3, "Educadora FM"));

        // 2. Obtemos o iterador (Desacoplamento)
        // O cliente conhece apenas a interface 'IteradorCanais'
        IteradorCanais it = meuRadio.criarIterador();

        System.out.println("--- Iniciando busca de estações ---");

        // 3. Percorremos a coleção de forma uniforme
        while (it.temProximo()) {
            Canal canalAtual = it.proximo();
            System.out.println("Sintonizando... " + canalAtual);
        }

        System.out.println("--- Fim da lista de canais ---");
        
        /*
         * VANTAGEM LLD:
         * Se amanhã decidirmos mudar a implementação de 'RadioCanais' para usar 
         * um Array fixo (Canal[]) em vez de ArrayList, basta criar um novo 
         * 'IteradorCanaisArray'. O código acima (no main) permaneceria 
         * exatamente igual, respeitando o princípio de Baixo Acoplamento.
         */
    }
}
```


#### Mediator
Define um objeto que encapsula como um conjunto de objetos interage. O Mediator promove o acoplamento fraco ao evitar que os objetos se refiram uns aos outros explicitamente.
*   **Topologia:** Transforma uma relação de comunicação "muitos-para-muitos" (caótica) em "um-para-muitos" (centralizada), facilitando a manutenção e a compreensão do fluxo de controle.

O padrão **Mediator** é uma solução de Design de Baixo Nível (LLD) que visa reduzir a complexidade da comunicação entre múltiplos objetos. Em vez de os objetos se referirem uns aos outros explicitamente (o que cria uma rede caótica de dependências "muitos-para-muitos"), eles se comunicam através de um objeto mediador central. 

Como destacado na nota, o Mediator transforma essa topologia em "um-para-muitos", centralizando o fluxo de controle e facilitando a manutenção, já que as regras de interação ficam em um único lugar.

##### Exemplo de Código

O exemplo a seguir ilustra o padrão **Mediator** aplicado a uma **Sala de Chat**. Os usuários não enviam mensagens diretamente uns para os outros; eles enviam para a sala (Mediador), que se encarrega de distribuir a mensagem para os demais participantes.

```java
/**
 * EXEMPLO PRÁTICO: MEDIATOR
 * 
 * Cenário: Uma sala de chat onde múltiplos usuários trocam mensagens.
 * Problema: Se cada usuário tivesse uma referência para todos os outros,
 * o acoplamento seria altíssimo (N*N conexões).
 * Solução: O Mediador centraliza a lógica de envio, desacoplando os usuários.
 */

import java.util.ArrayList;
import java.util.List;

// ==========================================
// 1. Mediator Interface
// ==========================================

/**
 * Define o contrato de comunicação que o Mediador deve seguir.
 */
interface MediadorChat {
    void enviarMensagem(String mensagem, Usuario remetente);
    void adicionarUsuario(Usuario usuario);
}

// ==========================================
// 2. Colleague (Classe Abstrata dos Participantes)
// ==========================================

/**
 * Representa os objetos que interagem entre si através do Mediador.
 * Eles mantêm uma referência apenas para o Mediador.
 */
abstract class Usuario {
    protected MediadorChat mediador;
    protected String nome;

    public Usuario(MediadorChat mediador, String nome) {
        this.mediador = mediador;
        this.nome = nome;
    }

    public abstract void enviar(String mensagem);
    public abstract void receber(String mensagem);
}

// ==========================================
// 3. Concrete Mediator (Mediador Concreto)
// ==========================================

/**
 * Implementa a lógica de coordenação. 
 * Ele conhece todos os usuários e gerencia a distribuição das mensagens.
 */
class SalaDeChat implements MediadorChat {
    private List<Usuario> usuarios;

    public SalaDeChat() {
        this.usuarios = new ArrayList<>();
    }

    @Override
    public void adicionarUsuario(Usuario usuario) {
        this.usuarios.add(usuario);
    }

    @Override
    public void enviarMensagem(String mensagem, Usuario remetente) {
        // Lógica centralizada: Enviar a mensagem para todos, exceto para quem enviou
        for (Usuario u : usuarios) {
            if (u != remetente) {
                u.receber(mensagem);
            }
        }
    }
}

// ==========================================
// 4. Concrete Colleagues (Usuários Reais)
// ==========================================

class UsuarioConcreto extends Usuario {

    public UsuarioConcreto(MediadorChat mediador, String nome) {
        super(mediador, nome);
    }

    @Override
    public void enviar(String mensagem) {
        System.out.println("--- " + this.nome + " ENVIANDO: " + mensagem + " ---");
        // O usuário não sabe quem receberá, ele apenas entrega ao mediador
        mediador.enviarMensagem(mensagem, this);
    }

    @Override
    public void receber(String mensagem) {
        System.out.println("[" + this.nome + " recebeu]: " + mensagem);
    }
}

// ==========================================
// 5. Client (Execução)
// ==========================================

public class DemoMediator {
    public static void main(String[] args) {
        // 1. Criamos o Mediador (A Sala de Chat)
        MediadorChat sala = new SalaDeChat();

        // 2. Criamos os Usuários associando-os ao Mediador
        Usuario u1 = new UsuarioConcreto(sala, "Alice");
        Usuario u2 = new UsuarioConcreto(sala, "Bob");
        Usuario u3 = new UsuarioConcreto(sala, "Charlie");
        Usuario u4 = new UsuarioConcreto(sala, "Diana");

        // 3. Registramos os usuários no mediador
        sala.adicionarUsuario(u1);
        sala.adicionarUsuario(u2);
        sala.adicionarUsuario(u3);
        sala.adicionarUsuario(u4);

        // 4. Interação: Note que Alice não tem referências para Bob, Charlie ou Diana.
        u1.enviar("Olá pessoal, tudo bem?");
        
        System.out.println();

        u3.enviar("Oi Alice! Por aqui tudo certo.");
        
        /*
         * BENEFÍCIO LLD:
         * Se quisermos adicionar uma regra de "log de mensagens" ou "filtro de palavras",
         * alteramos apenas a classe 'SalaDeChat'. Os usuários permanecem inalterados.
         * A complexidade de comunicação N:N foi reduzida para 1:N.
         */
    }
}
```


#### Memento
Sem violar o encapsulamento, captura e externaliza o estado interno de um objeto para que o objeto possa ser restaurado a esse estado mais tarde.
*   **Snapshot:** Fundamental para mecanismos de "Ctrl+Z". O desafio é garantir que apenas o objeto originador possa acessar o estado interno do Memento, enquanto outros objetos apenas o transportam.

##### Implementação do Padrão Memento em Java

O exemplo a seguir ilustra o padrão **Memento** aplicado a um **Editor de Texto** simples. O objetivo é permitir que o estado do editor (o texto digitado) seja capturado e armazenado em um histórico, possibilitando a funcionalidade de **Desfazer (Ctrl+Z)**. 

Conforme destacado na teoria de LLD, o desafio aqui é garantir o **encapsulamento**: o `Historico` (Caretaker) armazena os estados, mas não tem permissão para ler ou modificar o conteúdo interno dos estados salvos; apenas o `Editor` (Originator) pode fazê-lo.

```java
/**
 * EXEMPLO PRÁTICO: MEMENTO
 * 
 * Cenário: Um editor de texto com funcionalidade de "Desfazer" (Undo).
 * O padrão permite salvar snapshots do texto sem expor os detalhes 
 * internos da classe Editor para o Histórico.
 */

import java.util.Stack;

// ==========================================
// 1. Memento (O Snapshot)
// ==========================================

/**
 * Representa o estado salvo do Originador.
 * É um objeto imutável para garantir que o estado capturado não mude.
 */
class EditorMemento {
    private final String conteudo;

    // O construtor é o único meio de definir o estado
    public EditorMemento(String conteudo) {
        this.conteudo = conteudo;
    }

    // Apenas o Originador deve fazer uso real deste dado
    protected String getConteudoSalvo() {
        return conteudo;
    }
}

// ==========================================
// 2. Originator (O Originador)
// ==========================================

/**
 * A classe cujo estado queremos salvar. 
 * Ela cria o memento e sabe como se restaurar a partir dele.
 */
class EditorTexto {
    private String conteudo;

    public void escrever(String novoTexto) {
        this.conteudo = novoTexto;
    }

    public String getConteudo() {
        return conteudo;
    }

    /**
     * Captura o estado atual em um Memento.
     */
    public EditorMemento salvar() {
        System.out.println("[EDITOR] Salvando estado: \"" + conteudo + "\"");
        return new EditorMemento(conteudo);
    }

    /**
     * Restaura o estado a partir de um Memento.
     */
    public void restaurar(EditorMemento memento) {
        this.conteudo = memento.getConteudoSalvo();
        System.out.println("[EDITOR] Estado restaurado para: \"" + conteudo + "\"");
    }
}

// ==========================================
// 3. Caretaker (O Zelador / Histórico)
// ==========================================

/**
 * Responsável por armazenar os Mementos.
 * Ele NUNCA opera ou altera o conteúdo do Memento.
 */
class Historico {
    private Stack<EditorMemento> snapshots = new Stack<>();

    public void adicionar(EditorMemento m) {
        snapshots.push(m);
    }

    public EditorMemento desfazer() {
        if (!snapshots.isEmpty()) {
            return snapshots.pop();
        }
        return null;
    }
}

// ==========================================
// 4. Client (Execução)
// ==========================================

public class DemoMemento {
    public static void main(String[] args) {
        EditorTexto editor = new EditorTexto();
        Historico historico = new Historico();

        // 1. Usuário digita algo e salva
        editor.escrever("Primeira frase do documento.");
        historico.adicionar(editor.salvar());

        // 2. Usuário digita mais e salva novamente
        editor.escrever("Segunda frase adicionada.");
        historico.adicionar(editor.salvar());

        // 3. Usuário comete um erro
        editor.escrever("Texto errado que deve ser apagado!");
        System.out.println("Conteúdo Atual: " + editor.getConteudo());

        System.out.println("\n--- Acionando Desfazer (Ctrl+Z) ---");
        
        // 4. Desfazer a última alteração (volta para a segunda frase)
        EditorMemento memento1 = historico.desfazer();
        if (memento1 != null) {
            editor.restaurar(memento1);
        }

        // 5. Desfazer novamente (volta para a primeira frase)
        EditorMemento memento2 = historico.desfazer();
        if (memento2 != null) {
            editor.restaurar(memento2);
        }

        System.out.println("\nConteúdo Final: " + editor.getConteudo());
        
        /*
         * BENEFÍCIO LLD:
         * O 'Historico' gerencia uma pilha de objetos 'EditorMemento', mas ele
         * não sabe que o que está guardado lá dentro é uma String. Se o Editor
         * passasse a guardar objetos complexos ou metadados, a classe 
         * Historico permaneceria inalterada.
         */
    }
}
```


#### Observer
Define uma dependência um-para-muitos entre objetos, de modo que, quando um objeto muda de estado, todos os seus dependentes são notificados e atualizados automaticamente.
*   **Reatividade:** É a base do paradigma de programação reativa e da arquitetura MVC (Model-View-Controller). Deve-se atentar para vazamentos de memória (Lapsed Listener Problem) se os observadores não forem descadastrados.

Baseando-se no conteúdo sobre o padrão **Observer**, o exemplo a seguir ilustra sua implementação em Java. 

Este padrão é um pilar do Design de Baixo Nível (LLD) para criar sistemas reativos e desacoplados. O cenário escolhido é um **Monitor de Ações da Bolsa de Valores**, onde diversos investidores (Observadores) são notificados automaticamente sempre que o preço de uma ação (Assunto) sofre alteração.

##### Exemplo de Código

```java
/**
 * EXEMPLO PRÁTICO: OBSERVER
 * 
 * Cenário: Um sistema de monitoramento de ações.
 * Quando o preço de uma 'Acao' muda, todos os 'Investidores' cadastrados
 * são notificados automaticamente.
 */

import java.util.ArrayList;
import java.util.List;

// ==========================================
// 1. Observer Interface (O Observador)
// ==========================================

/**
 * Interface que define o método de atualização.
 * Qualquer classe que queira observar mudanças deve implementar esta interface.
 */
interface Observador {
    void atualizar(String simboloAcao, double preco);
}

// ==========================================
// 2. Subject Interface (O Assunto/Sujeito)
// ==========================================

/**
 * Define o contrato para o objeto que está sendo observado.
 */
interface Assunto {
    void registrarObservador(Observador o);
    void removerObservador(Observador o);
    void notificarObservadores();
}

// ==========================================
// 3. Concrete Subject (Ação Específica)
// ==========================================

/**
 * A classe real que mantém o estado de interesse.
 * Quando o preço muda, ela percorre a lista de observadores notificando-os.
 */
class Acao implements Assunto {
    private String simbolo;
    private double preco;
    private List<Observador> observadores;

    public Acao(String simbolo, double precoInicial) {
        this.simbolo = simbolo;
        this.preco = precoInicial;
        this.observadores = new ArrayList<>();
    }

    public void setPreco(double novoPreco) {
        System.out.println("\n[MERCADO] Preço da ação " + simbolo + " mudou para R$ " + novoPreco);
        this.preco = novoPreco;
        // Mudança de estado gatilha a notificação
        notificarObservadores();
    }

    @Override
    public void registrarObservador(Observador o) {
        observadores.add(o);
    }

    @Override
    public void removerObservador(Observador o) {
        observadores.remove(o);
    }

    @Override
    public void notificarObservadores() {
        for (Observador o : observadores) {
            o.atualizar(simbolo, preco);
        }
    }
}

// ==========================================
// 4. Concrete Observers (Investidores)
// ==========================================

/**
 * Um observador concreto que reage às mudanças de preço.
 */
class InvestidorIndividual implements Observador {
    private String nome;

    public InvestidorIndividual(String nome) {
        this.nome = nome;
    }

    @Override
    public void atualizar(String simboloAcao, double preco) {
        System.out.println(">> Notificação para " + nome + ": A ação " 
            + simboloAcao + " agora vale R$ " + preco);
    }
}

/**
 * Outro tipo de observador (ex: um sistema de corretora).
 */
class CorretoraAlgoritmica implements Observador {
    @Override
    public void atualizar(String simboloAcao, double preco) {
        if (preco < 100.00) {
            System.out.println(">> [SISTEMA] Corretora disparou ordem de COMPRA para " + simboloAcao);
        }
    }
}

// ==========================================
// 5. Client (Execução)
// ==========================================

public class DemoObserver {
    public static void main(String[] args) {
        // 1. Criamos o objeto observado (Subject)
        Acao apple = new Acao("AAPL", 150.00);

        // 2. Criamos os observadores
        Observador joao = new InvestidorIndividual("João Silva");
        Observador maria = new InvestidorIndividual("Maria Oliveira");
        Observador roboTrade = new CorretoraAlgoritmica();

        // 3. Registramos os observadores no assunto (Inscrição)
        apple.registrarObservador(joao);
        apple.registrarObservador(maria);
        apple.registrarObservador(roboTrade);

        // 4. Simulando mudanças de preço
        apple.setPreco(145.50);
        apple.setPreco(95.00); // Deve disparar o robô de compra

        // 5. Evitando o "Lapsed Listener Problem" (Vazamento de Memória)
        // Removendo um observador que não tem mais interesse
        System.out.println("\n--- João parou de seguir a Apple ---");
        apple.removerObservador(joao);

        apple.setPreco(98.20); // Apenas Maria e o Robô serão notificados
    }
}
```

1.  **Baixo Acoplamento:** A classe `Acao` não conhece as classes concretas dos investidores. Ela conhece apenas a interface `Observador`. Isso permite adicionar novos tipos de observadores (como sistemas de SMS ou logs) sem alterar o código da `Acao`.
2.  **Alta Coesão:** Cada classe tem uma responsabilidade clara: `Acao` gerencia dados do mercado, enquanto os `Observadores` gerenciam como reagir a esses dados.
3.  **Gerenciamento de Ciclo de Vida:** O método `removerObservador` é fundamental para evitar vazamentos de memória (o *Lapsed Listener Problem* citado na nota), garantindo que objetos possam ser coletados pelo Garbage Collector quando não forem mais necessários.


#### State
Permite que um objeto altere seu comportamento quando seu estado interno muda. O objeto parecerá ter mudado de classe.
*   **Máquina de Estados:** Elimina grandes estruturas condicionais (`if/else` ou `switch`) delegando o comportamento para objetos de estado específicos. Cada estado é uma classe concreta.

##### Padrão State: Implementação de uma Máquina de Vendas

O padrão **State** é aplicado quando o comportamento de um objeto depende do seu estado interno e ele deve mudar seu comportamento em tempo de execução conforme esse estado muda. 

No exemplo abaixo, implementamos uma **Máquina de Vendas**. Sem o padrão State, teríamos métodos repletos de estruturas `if/else` ou `switch` para verificar se há moedas, se o produto está disponível ou se a venda foi concluída. Com o padrão, cada estado torna-se uma classe que sabe como reagir às ações do usuário.

```java
/**
 * EXEMPLO PRÁTICO: STATE
 * 
 * Cenário: Uma Máquina de Vendas de salgadinhos.
 * A máquina passa por estados: Sem Moeda, Tem Moeda, Vendendo e Esgotado.
 * O comportamento dos botões muda conforme o estado atual.
 */

// ==========================================
// 1. State Interface (A Interface de Estado)
// ==========================================

/**
 * Define os métodos que representam as ações possíveis na máquina.
 */
interface Estado {
    void inserirMoeda();
    void ejetarMoeda();
    void acionarAlavanca();
    void entregar();
}

// ==========================================
// 2. Context (O Contexto)
// ==========================================

/**
 * A Máquina de Vendas mantém a referência para o estado atual.
 */
class MaquinaVendas {
    // Referências para todos os estados possíveis para evitar instanciar sempre
    private Estado semMoeda;
    private Estado temMoeda;
    private Estado vendido;
    private Estado esgotado;

    private Estado estadoAtual;
    private int quantidadeProdutos = 0;

    public MaquinaVendas(int numeroProdutos) {
        semMoeda = new EstadoSemMoeda(this);
        temMoeda = new EstadoTemMoeda(this);
        vendido = new EstadoVendido(this);
        esgotado = new EstadoEsgotado(this);

        this.quantidadeProdutos = numeroProdutos;
        if (numeroProdutos > 0) {
            estadoAtual = semMoeda;
        } else {
            estadoAtual = esgotado;
        }
    }

    // Métodos de delegação: a máquina delega a ação para o objeto de estado atual
    public void inserirMoeda() { estadoAtual.inserirMoeda(); }
    public void ejetarMoeda() { estadoAtual.ejetarMoeda(); }
    public void acionarAlavanca() { 
        estadoAtual.acionarAlavanca(); 
        estadoAtual.entregar(); // Tenta entregar após acionar
    }

    // Métodos utilitários para os estados alterarem o contexto
    void setEstado(Estado novoEstado) { this.estadoAtual = novoEstado; }
    void liberarProduto() {
        if (quantidadeProdutos > 0) {
            System.out.println("[MAQUINA] Um produto está saindo pela gaveta...");
            quantidadeProdutos--;
        }
    }

    // Getters para os estados
    public Estado getSemMoeda() { return semMoeda; }
    public Estado getTemMoeda() { return temMoeda; }
    public Estado getVendido() { return vendido; }
    public Estado getEsgotado() { return esgotado; }
    public int getQuantidade() { return quantidadeProdutos; }
}

// ==========================================
// 3. Concrete States (Estados Concretos)
// ==========================================

class EstadoSemMoeda implements Estado {
    private MaquinaVendas maquina;

    public EstadoSemMoeda(MaquinaVendas maquina) { this.maquina = maquina; }

    @Override
    public void inserirMoeda() {
        System.out.println("Você inseriu uma moeda.");
        maquina.setEstado(maquina.getTemMoeda());
    }

    @Override
    public void ejetarMoeda() { System.out.println("Não há moeda para ejetar."); }

    @Override
    public void acionarAlavanca() { System.out.println("Você acionou, mas não há moeda."); }

    @Override
    public void entregar() { System.out.println("Você precisa pagar primeiro."); }
}

class EstadoTemMoeda implements Estado {
    private MaquinaVendas maquina;

    public EstadoTemMoeda(MaquinaVendas maquina) { this.maquina = maquina; }

    @Override
    public void inserirMoeda() { System.out.println("Você não pode inserir outra moeda."); }

    @Override
    public void ejetarMoeda() {
        System.out.println("Moeda devolvida.");
        maquina.setEstado(maquina.getSemMoeda());
    }

    @Override
    public void acionarAlavanca() {
        System.out.println("Alavanca acionada...");
        maquina.setEstado(maquina.getVendido());
    }

    @Override
    public void entregar() { System.out.println("Acione a alavanca para receber o produto."); }
}

class EstadoVendido implements Estado {
    private MaquinaVendas maquina;

    public EstadoVendido(MaquinaVendas maquina) { this.maquina = maquina; }

    @Override
    public void inserirMoeda() { System.out.println("Aguarde, já estamos entregando um produto."); }

    @Override
    public void ejetarMoeda() { System.out.println("Sinto muito, você já acionou a alavanca."); }

    @Override
    public void acionarAlavanca() { System.out.println("Acionar novamente não trará outro produto."); }

    @Override
    public void entregar() {
        maquina.liberarProduto();
        if (maquina.getQuantidade() > 0) {
            maquina.setEstado(maquina.getSemMoeda());
        } else {
            System.out.println("Ops, os produtos acabaram!");
            maquina.setEstado(maquina.getEsgotado());
        }
    }
}

class EstadoEsgotado implements Estado {
    private MaquinaVendas maquina;

    public EstadoEsgotado(MaquinaVendas maquina) { this.maquina = maquina; }

    @Override
    public void inserirMoeda() { System.out.println("Máquina esgotada. Não aceite moedas."); }

    @Override
    public void ejetarMoeda() { System.out.println("Não há moeda para ejetar."); }

    @Override
    public void acionarAlavanca() { System.out.println("Máquina vazia."); }

    @Override
    public void entregar() { System.out.println("Nada a entregar."); }
}

// ==========================================
// 4. Execução
// ==========================================

public class DemoState {
    public static void main(String[] args) {
        // Inicializa a máquina com 2 produtos
        MaquinaVendas maquina = new MaquinaVendas(2);

        System.out.println("--- Teste 1: Compra normal ---");
        maquina.inserirMoeda();
        maquina.acionarAlavanca();

        System.out.println("\n--- Teste 2: Tentar ejetar sem moeda ---");
        maquina.ejetarMoeda();

        System.out.println("\n--- Teste 3: Compra até esgotar ---");
        maquina.inserirMoeda();
        maquina.acionarAlavanca();

        System.out.println("\n--- Teste 4: Tentar comprar esgotada ---");
        maquina.inserirMoeda();
    }
}
```

**Benefícios do Padrão State:**
1.  **Limpeza de Código:** Remove condicionais complexas que precisariam verificar o estado em cada método.
2.  **Manutenibilidade:** Se um novo estado for necessário (ex: "Máquina em Manutenção"), basta criar uma nova classe sem alterar os estados existentes.
3.  **Coesão:** Cada classe de estado foca apenas no que deve acontecer naquele contexto específico.


#### Strategy
Define uma família de algoritmos, encapsula cada um deles e os torna intercambiáveis. O Strategy permite que o algoritmo varie independentemente dos clientes que o utilizam.
*   **Composição:** Diferente do *State*, que foca em estados internos, o *Strategy* foca em injeção de comportamento. Exemplo: trocar dinamicamente estratégias de ordenação (BubbleSort, QuickSort) ou de compressão de dados.

##### Implementação do Padrão Strategy: Sistema de Pagamentos Intercambiáveis

O padrão **Strategy** é um dos pilares do Design de Baixo Nível (LLD) para promover a flexibilidade através da **composição** em vez da herança. Ele permite que um objeto (o Contexto) mude seu comportamento em tempo de execução ao receber uma "estratégia" diferente.

No exemplo abaixo, implementamos um sistema de checkout de e-commerce. O `CarrinhoDeCompras` não precisa saber os detalhes técnicos de como cada meio de pagamento funciona; ele apenas utiliza a interface da estratégia para processar o valor final.

```java
/**
 * EXEMPLO PRÁTICO: STRATEGY
 * 
 * Cenário: Um sistema de checkout que aceita múltiplos métodos de pagamento.
 * O algoritmo de pagamento pode ser trocado dinamicamente sem alterar
 * a classe do Carrinho de Compras.
 */

import java.util.ArrayList;
import java.util.List;

// ==========================================
// 1. Strategy Interface (A Interface da Estratégia)
// ==========================================

/**
 * Define o contrato comum para todos os algoritmos de pagamento suportados.
 */
interface EstrategiaPagamento {
    /**
     * @param centavos Valor em centavos para evitar problemas de precisão com double.
     */
    void pagar(int centavos);
}

// ==========================================
// 2. Concrete Strategies (Algoritmos Específicos)
// ==========================================

/**
 * Estratégia para pagamento via Cartão de Crédito.
 */
class PagamentoCartaoCredito implements EstrategiaPagamento {
    private String nomeTitular;
    private String numeroCartao;

    public PagamentoCartaoCredito(String nome, String numero) {
        this.nomeTitular = nome;
        this.numeroCartao = numero;
    }

    @Override
    public void pagar(int centavos) {
        System.out.println(String.format("Pagamento de R$ %.2f realizado com Cartão de Crédito [%s].", 
            centavos / 100.0, numeroCartao));
    }
}

/**
 * Estratégia para pagamento via PayPal.
 */
class PagamentoPayPal implements EstrategiaPagamento {
    private String email;

    public PagamentoPayPal(String email) {
        this.email = email;
    }

    @Override
    public void pagar(int centavos) {
        System.out.println(String.format("Pagamento de R$ %.2f realizado via PayPal (Conta: %s).", 
            centavos / 100.0, email));
    }
}

/**
 * Estratégia para pagamento via Pix.
 */
class PagamentoPix implements EstrategiaPagamento {
    private String chavePix;

    public PagamentoPix(String chavePix) {
        this.chavePix = chavePix;
    }

    @Override
    public void pagar(int centavos) {
        System.out.println(String.format("Pagamento de R$ %.2f realizado via Pix (Chave: %s).", 
            centavos / 100.0, chavePix));
    }
}

// ==========================================
// 3. Context (O Contexto que utiliza a Estratégia)
// ==========================================

/**
 * O Carrinho de Compras mantém uma referência para a interface Strategy.
 * Ele não sabe qual classe concreta está usando, apenas que ela sabe "pagar".
 */
class CarrinhoDeCompras {
    private List<Item> itens = new ArrayList<>();

    public void adicionarItem(Item item) {
        this.itens.add(item);
    }

    public int calcularTotal() {
        return itens.stream().mapToInt(Item::getPreco).sum();
    }

    /**
     * O método de pagamento é injetado aqui (Injeção de Comportamento).
     */
    public void realizarPagamento(EstrategiaPagamento estrategia) {
        int total = calcularTotal();
        if (total <= 0) {
            System.out.println("Carrinho vazio. Adicione itens antes de pagar.");
            return;
        }
        // Delegação da responsabilidade para a estratégia injetada
        estrategia.pagar(total);
    }
}

// Classe auxiliar para representar um produto
class Item {
    private String nome;
    private int preco; // em centavos

    public Item(String nome, int preco) {
        this.nome = nome;
        this.preco = preco;
    }

    public int getPreco() { return preco; }
}

// ==========================================
// 4. Execução (Client)
// ==========================================

public class DemoStrategy {
    public static void main(String[] args) {
        // 1. Preparamos o carrinho
        CarrinhoDeCompras carrinho = new CarrinhoDeCompras();
        carrinho.adicionarItem(new Item("Livro: Design Patterns (GoF)", 8500)); // R$ 85,00
        carrinho.adicionarItem(new Item("Mouse Gamer", 12000)); // R$ 120,00

        System.out.println("Total da compra: R$ " + (carrinho.calcularTotal() / 100.0));

        // 2. O usuário escolhe pagar com Cartão de Crédito
        System.out.println("\n--- Cenário 1: Pagando com Cartão ---");
        carrinho.realizarPagamento(new PagamentoCartaoCredito("Fulano de Tal", "1234-5678-9012"));

        // 3. O usuário muda de ideia e escolhe Pix
        System.out.println("\n--- Cenário 2: Pagando com Pix ---");
        carrinho.realizarPagamento(new PagamentoPix("fulano@email.com"));

        // 4. O usuário utiliza PayPal para uma nova compra
        System.out.println("\n--- Cenário 3: Pagando com PayPal ---");
        carrinho.realizarPagamento(new PagamentoPayPal("pagamentos@paypal.com"));
        
        /*
         * VANTAGENS DO STRATEGY NESTE EXEMPLO:
         * 1. Aberto/Fechado: Podemos adicionar "PagamentoCripto" apenas criando uma nova classe.
         * 2. Desacoplamento: O Carrinho não tem 'ifs' ou 'switches' para cada tipo de pagamento.
         * 3. Testabilidade: Podemos testar cada algoritmo de pagamento isoladamente.
         */
    }
}
```


#### Template Method
Define o esqueleto de um algoritmo em uma operação, postergando alguns passos para as subclasses. Permite que subclasses redefinam certos passos de um algoritmo sem mudar a estrutura do mesmo.
*   **Inversão de Controle:** Conhecido como "Hollywood Principle" (não nos ligue, nós ligaremos para você). A classe pai chama os métodos da classe filha.

Baseando-se nos conceitos de Design de Baixo Nível (LLD) e no princípio da **Inversão de Controle**, o padrão **Template Method** permite definir a estrutura rígida de um algoritmo em uma classe base, enquanto delega a implementação de passos específicos para as subclasses. Isso evita a duplicação de código e garante que o fluxo do processo seja respeitado.

O exemplo abaixo demonstra esse padrão em um sistema de **Processamento de Pedidos**, onde o fluxo de checkout é comum, mas o cálculo de frete e as taxas de exportação variam entre pedidos nacionais e internacionais.

##### Exemplo de Código

```java
/**
 * EXEMPLO PRÁTICO: TEMPLATE METHOD
 * 
 * Cenário: Processamento de pedidos em um E-commerce.
 * O esqueleto do algoritmo (selecionar, calcular frete, pagar, nota) é fixo,
 * mas a forma de calcular frete e processar o pagamento muda conforme o destino.
 */

// ==========================================
// 1. Abstract Class (O Template)
// ==========================================

abstract class ProcessadorPedido {

    /**
     * O TEMPLATE METHOD.
     * Definido como 'final' para que as subclasses não possam alterar 
     * a estrutura do algoritmo.
     */
    public final void processarCheckout() {
        selecionarProdutos();
        calcularFrete();     // Passo variável
        realizarPagamento(); // Passo variável
        emitirNotaFiscal();
        System.out.println("--- Pedido Finalizado com Sucesso ---\n");
    }

    // Passos comuns (implementação direta na classe pai)
    private void selecionarProdutos() {
        System.out.println("1. Produtos selecionados no carrinho.");
    }

    private void emitirNotaFiscal() {
        System.out.println("4. Nota fiscal emitida e enviada por e-mail.");
    }

    // Passos abstratos (devem ser implementados pelas subclasses)
    protected abstract void calcularFrete();
    protected abstract void realizarPagamento();
}

// ==========================================
// 2. Concrete Classes (Implementações Específicas)
// ==========================================

/**
 * Implementação para pedidos dentro do Brasil.
 */
class PedidoNacional extends ProcessadorPedido {
    @Override
    protected void calcularFrete() {
        System.out.println("2. Calculando frete fixo via Correios para entrega nacional.");
    }

    @Override
    protected void realizarPagamento() {
        System.out.println("3. Processando pagamento via PIX ou Boleto (R$).");
    }
}

/**
 * Implementação para pedidos internacionais.
 */
class PedidoInternacional extends ProcessadorPedido {
    @Override
    protected void calcularFrete() {
        System.out.println("2. Calculando frete internacional + taxas de importação alfandegárias.");
    }

    @Override
    protected void realizarPagamento() {
        System.out.println("3. Processando pagamento via Cartão Internacional ou PayPal (US$).");
    }
}

// ==========================================
// 3. Client (Execução)
// ==========================================

public class DemoTemplateMethod {
    public static void main(String[] args) {
        
        System.out.println("=== PROCESSANDO PEDIDO NACIONAL ===");
        ProcessadorPedido pedidoBR = new PedidoNacional();
        // O cliente chama o template method, não os métodos isolados
        pedidoBR.processarCheckout();

        System.out.println("=== PROCESSANDO PEDIDO INTERNACIONAL ===");
        ProcessadorPedido pedidoGringa = new PedidoInternacional();
        pedidoGringa.processarCheckout();
        
        /*
         * BENEFÍCIO LLD:
         * A estrutura do algoritmo está centralizada em 'ProcessadorPedido'.
         * Se amanhã precisarmos adicionar um passo de "Verificar Estoque" para 
         * todos os pedidos, alteramos apenas a classe pai, e todas as subclasses 
         * herdarão o novo comportamento automaticamente.
         */
    }
}
```


#### Visitor
Representa uma operação a ser executada nos elementos de uma estrutura de objetos. O Visitor permite definir uma nova operação sem mudar as classes dos elementos nos quais opera.
*   **Double Dispatch:** Utiliza despacho duplo para rotear a chamada correta baseada no tipo do visitante e no tipo do elemento visitado. Útil quando a estrutura de objetos é estável, mas as operações sobre ela mudam frequentemente.

##### Exemplo de Código

O padrão **Visitor** é um dos padrões comportamentais mais sofisticados do GoF. Ele é utilizado quando precisamos executar operações em uma estrutura de objetos complexa, mas queremos manter essas operações separadas das classes dos objetos. 

Isso é feito através do mecanismo de **Double Dispatch** (Despacho Duplo): o elemento aceita o visitante (`accept`) e, em seguida, o elemento chama o método de visita correspondente no visitante (`visit`), passando a si mesmo como argumento. Isso permite adicionar novas funcionalidades (como exportação para XML, cálculos de impostos ou relatórios) simplesmente criando um novo visitante, sem tocar no código das classes de hardware ou produtos.

```java
/**
 * EXEMPLO PRÁTICO: VISITOR
 * 
 * Cenário: Um sistema de inventário de componentes de computador.
 * Temos diferentes partes (Mouse, Teclado, Monitor).
 * Queremos realizar duas operações distintas: 
 * 1. Calcular o preço total (considerando descontos específicos).
 * 2. Gerar um relatório de especificações técnicas.
 */

// ==========================================
// 1. Element Interface (O Elemento)
// ==========================================

/**
 * Interface que define o método 'accept'. 
 * Este é o ponto de entrada para o visitante.
 */
interface ParteComputador {
    void accept(ComputadorVisitor visitor);
}

// ==========================================
// 2. Concrete Elements (Elementos Reais)
// ==========================================

class Mouse implements ParteComputador {
    private String modelo;
    private double preco;

    public Mouse(String modelo, double preco) {
        this.modelo = modelo;
        this.preco = preco;
    }

    public String getModelo() { return modelo; }
    public double getPreco() { return preco; }

    @Override
    public void accept(ComputadorVisitor visitor) {
        // Double Dispatch: o elemento chama o método específico para ele no visitante
        visitor.visit(this);
    }
}

class Teclado implements ParteComputador {
    private String layout;
    private double preco;

    public Teclado(String layout, double preco) {
        this.layout = layout;
        this.preco = preco;
    }

    public String getLayout() { return layout; }
    public double getPreco() { return preco; }

    @Override
    public void accept(ComputadorVisitor visitor) {
        visitor.visit(this);
    }
}

class Monitor implements ParteComputador {
    private int polegadas;
    private double preco;

    public Monitor(int polegadas, double preco) {
        this.polegadas = polegadas;
        this.preco = preco;
    }

    public int getPolegadas() { return polegadas; }
    public double getPreco() { return preco; }

    @Override
    public void accept(ComputadorVisitor visitor) {
        visitor.visit(this);
    }
}

// ==========================================
// 3. Visitor Interface (O Visitante Abstrato)
// ==========================================

/**
 * Define um método de visita para cada tipo de elemento concreto.
 */
interface ComputadorVisitor {
    void visit(Mouse mouse);
    void visit(Teclado teclado);
    void visit(Monitor monitor);
}

// ==========================================
// 4. Concrete Visitors (Operações Reais)
// ==========================================

/**
 * Operação 1: Calculadora de Preço.
 * Centraliza a lógica de precificação e descontos.
 */
class CalculadoraPrecoVisitor implements ComputadorVisitor {
    private double total = 0;

    @Override
    public void visit(Mouse mouse) {
        System.out.println("Calculando Mouse: " + mouse.getModelo());
        total += mouse.getPreco();
    }

    @Override
    public void visit(Teclado teclado) {
        System.out.println("Calculando Teclado: " + teclado.getLayout());
        // Teclados têm 10% de desconto nesta operação
        total += teclado.getPreco() * 0.9;
    }

    @Override
    public void visit(Monitor monitor) {
        System.out.println("Calculando Monitor: " + monitor.getPolegadas() + " polegadas");
        total += monitor.getPreco();
    }

    public double getTotal() { return total; }
}

/**
 * Operação 2: Gerador de Relatório Técnico.
 * Centraliza a lógica de formatação de texto.
 */
class RelatorioTecnicoVisitor implements ComputadorVisitor {
    private StringBuilder relatorio = new StringBuilder("--- RELATÓRIO TÉCNICO ---\n");

    @Override
    public void visit(Mouse mouse) {
        relatorio.append("Dispositivo de Entrada: Mouse | Modelo: ").append(mouse.getModelo()).append("\n");
    }

    @Override
    public void visit(Teclado teclado) {
        relatorio.append("Dispositivo de Entrada: Teclado | Layout: ").append(teclado.getLayout()).append("\n");
    }

    @Override
    public void visit(Monitor monitor) {
        relatorio.append("Dispositivo de Saída: Monitor | Tamanho: ").append(monitor.getPolegadas()).append("''\n");
    }

    public String getRelatorio() { return relatorio.toString(); }
}

// ==========================================
// 5. Object Structure (Estrutura de Objetos)
// ==========================================

/**
 * Uma coleção de componentes que podem ser visitados em massa.
 */
class Computador implements ParteComputador {
    private ParteComputador[] partes;

    public Computador() {
        partes = new ParteComputador[] {
            new Mouse("Logitech G502", 300.0),
            new Teclado("ABNT2 Mecânico", 450.0),
            new Monitor(27, 1200.0)
        };
    }

    @Override
    public void accept(ComputadorVisitor visitor) {
        for (ParteComputador parte : partes) {
            parte.accept(visitor);
        }
    }
}

// ==========================================
// 6. Client (Execução)
// ==========================================

public class DemoVisitor {
    public static void main(String[] args) {
        Computador meuPC = new Computador();

        // --- Executando Operação 1: Cálculo de Preço ---
        CalculadoraPrecoVisitor calcPreco = new CalculadoraPrecoVisitor();
        System.out.println("Iniciando Visita: Calculadora de Preços...");
        meuPC.accept(calcPreco);
        System.out.println("VALOR TOTAL (com descontos): R$ " + calcPreco.getTotal());

        System.out.println("\n" + "=".repeat(40) + "\n");

        // --- Executando Operação 2: Relatório Técnico ---
        RelatorioTecnicoVisitor relatorio = new RelatorioTecnicoVisitor();
        System.out.println("Iniciando Visita: Gerador de Relatório...");
        meuPC.accept(relatorio);
        System.out.println(relatorio.getRelatorio());
        
        /*
         * BENEFÍCIO LLD:
         * Se amanhã precisarmos de uma operação para "Exportar para XML", 
         * basta criarmos a classe 'ExportadorXmlVisitor'. 
         * As classes Mouse, Teclado e Monitor não precisarão de nenhuma alteração.
         */
    }
}
```

