import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Seminario #02 - Tema 2.2: Exclusao Mutua - Algoritmo Token Ring
 * (TANENBAUM & STEEN, Sistemas Distribuidos, Cap. 6, secao 6.3.5).
 *
 * Um PROCESSO do anel logico.
 *
 * Ideia do algoritmo:
 *  - Os processos sao organizados em um ANEL LOGICO: cada um conhece a ordem
 *    do anel e, portanto, o seu sucessor (P0 -> P1 -> ... -> Pn-1 -> P0).
 *  - Existe um unico TOKEN circulando. Na inicializacao, P0 cria o token.
 *  - Quem recebe o token:
 *      * se quer entrar na regiao critica, entra, faz o trabalho, sai;
 *      * em seguida (ou imediatamente, se nao queria entrar) repassa o token
 *        ao sucessor.
 *  - Sem o token ninguem entra; como so ha um token, so um entra por vez
 *    (exclusao mutua). Como o token roda em ordem, todo mundo e atendido em
 *    no maximo uma volta (sem inanicao / starvation).
 *  - Um processo NAO pode entrar de novo com o mesmo token: tem que passa-lo
 *    adiante primeiro.
 *
 * Os dois problemas citados pelo livro tambem foram tratados:
 *  1. QUEDA DE PROCESSO: quem passa o token exige um ACK do sucessor. Se o
 *     ACK nao vier dentro de TIMEOUT_ACK, o sucessor e considerado morto e o
 *     token vai para o proximo do anel (por isso todos conhecem o anel todo).
 *  2. PERDA DO TOKEN: e dificil de detectar, porque o tempo entre duas
 *     passagens do token e ilimitado. Aqui P0 faz o papel de monitor: se ele
 *     fica tempo demais sem ver o token (mais do que uma volta completa no
 *     pior caso), assume que o token se perdeu e gera um token NOVO com uma
 *     GERACAO maior. Para nunca existirem dois tokens validos:
 *       a) antes de soltar o token novo, P0 avisa todos (NOVA_GERACAO g);
 *       b) quem receber um token de geracao menor que a que conhece o descarta;
 *       c) quem estiver com um token que ficou velho nao o repassa.
 *     Assim, se o token "perdido" estava so atrasado e reaparecer, ele morre
 *     no primeiro processo que tocar.
 *
 * Uso:
 *   java Processo <id> <anel> [hostRecurso:porta] [--auto] [--sem-geracao]
 *
 *   <anel> = lista "host:porta" separada por virgula NA ORDEM DO ANEL.
 *            O processo <id> escuta na porta da posicao <id> da lista.
 *   ex.: java Processo 0 localhost:25001,localhost:25002,localhost:25003 localhost:25000
 */
public class Processo {

    /** false = desliga o controle de geracao (--sem-geracao): so para mostrar o que da errado sem ele. */
    public static volatile boolean usarGeracao = true;

    /* ---------------- identidade e configuracao ---------------- */
    private final int id;
    private final List<InetSocketAddress> anel;
    private final InetSocketAddress recurso;
    private final String origem;
    private final Random aleatorio;

    /* ---------------- estado ---------------- */
    private volatile boolean querEntrar = false;     // pedido manual pendente
    private volatile boolean automatico;             // pede a SC sozinho de vez em quando
    private volatile boolean perderProximo = false;  // simula perda do token
    private volatile boolean atrasarProximo = false; // simula token preso na rede
    private volatile boolean vivo = true;
    private volatile boolean comToken = false;
    private volatile int maiorGeracao = 0;
    private volatile long ultimoTokenVisto = System.currentTimeMillis();

    /* ---------------- estatisticas ---------------- */
    private volatile int entradasNaSC = 0;
    private volatile int tokensRecebidos = 0;
    private volatile int tokensRegenerados = 0;

    private ServerSocket servidor;
    /** Uma unica thread trata o token: o processo nunca "segura" dois tokens em paralelo. */
    private final ExecutorService tratador = Executors.newSingleThreadExecutor();

    public Processo(int id, List<InetSocketAddress> anel, InetSocketAddress recurso, boolean automatico) {
        if (id < 0 || id >= anel.size()) {
            throw new IllegalArgumentException("id " + id + " fora do anel de " + anel.size() + " processos");
        }
        this.id = id;
        this.anel = anel;
        this.recurso = recurso;
        this.automatico = automatico;
        this.origem = "P" + id;
        this.aleatorio = new Random(System.nanoTime() + id * 7919L);
    }

    /* ================================================================== */
    /* Inicializacao                                                       */
    /* ================================================================== */

    public void iniciar() throws IOException {
        int porta = anel.get(id).getPort();
        servidor = new ServerSocket(porta);
        Protocolo.log(origem, "Escutando na porta " + porta + " | sucessor: P" + sucessor(1) + " ("
                + texto(anel.get(sucessor(1))) + ") | anel com " + anel.size() + " processos"
                + (automatico ? " | modo AUTOMATICO" : ""));

        Thread receptor = new Thread(this::aceitarConexoes, origem + "-receptor");
        receptor.setDaemon(true);
        receptor.start();

        if (id == 0) {
            // P0 cria o primeiro token e vigia se ele se perde.
            Thread monitor = new Thread(this::monitorarToken, origem + "-monitor");
            monitor.setDaemon(true);
            monitor.start();
            tratador.submit(() -> {
                Protocolo.dormir(3000); // tempo para os outros processos subirem
                // Se P0 caiu e voltou, o token antigo pode estar girando ainda.
                // Criar outro geraria DOIS tokens -> violacao da exclusao mutua.
                int existente = sondarAnel();
                ultimoTokenVisto = System.currentTimeMillis();
                if (existente > 0) {
                    atualizarGeracao(existente);
                    Protocolo.log(origem, "Ja existe token no anel (geracao " + existente
                            + "): NAO vou criar outro. Se ele tiver se perdido, o monitor regenera.");
                    return;
                }
                atualizarGeracao(1);
                Protocolo.log(origem, "*** Criei o TOKEN (geracao 1) ***");
                possuirToken(1, 1);
            });
        }
    }

    /** Pergunta a todos os outros a maior geracao de token que ja viram (0 = nunca viram token). */
    private int sondarAnel() {
        int maior = 0;
        for (int d = 1; d < anel.size(); d++) {
            String r = enviar(sucessor(d), Protocolo.SONDA);
            if (r != null && r.startsWith(Protocolo.GERACAO + " ")) {
                try {
                    maior = Math.max(maior, Integer.parseInt(r.split(" ")[1]));
                } catch (RuntimeException ignored) {
                    // resposta estranha: nao conta
                }
            }
        }
        return maior;
    }

    private static String texto(InetSocketAddress a) {
        return a.getHostString() + ":" + a.getPort();
    }

    private int sucessor(int distancia) {
        return (id + distancia) % anel.size();
    }

    /** A geracao so aumenta. */
    private synchronized void atualizarGeracao(int g) {
        if (g > maiorGeracao) {
            maiorGeracao = g;
        }
    }

    private boolean obsoleto(int geracao) {
        return usarGeracao && geracao < maiorGeracao;
    }

    /* ================================================================== */
    /* Recepcao de mensagens                                               */
    /* ================================================================== */

    private void aceitarConexoes() {
        while (vivo) {
            try {
                Socket s = servidor.accept();
                receber(s);
            } catch (IOException e) {
                if (vivo) {
                    Protocolo.log(origem, "Erro aceitando conexao: " + e.getMessage());
                }
            }
        }
    }

    private void receber(Socket s) {
        try (Socket sock = s;
             DataInputStream in = new DataInputStream(sock.getInputStream());
             DataOutputStream out = new DataOutputStream(sock.getOutputStream())) {
            sock.setSoTimeout(Protocolo.TIMEOUT_ACK);
            String[] msg = in.readUTF().split(" ");
            switch (msg[0]) {
                case Protocolo.SONDA:
                    out.writeUTF(Protocolo.GERACAO + " " + maiorGeracao);
                    return;
                case Protocolo.NOVA_GERACAO:
                    int nova = Integer.parseInt(msg[1]);
                    atualizarGeracao(nova);
                    out.writeUTF(Protocolo.ACK);
                    Protocolo.log(origem, "Aviso do monitor: a geracao valida agora e " + nova
                            + " (tokens mais antigos serao descartados)");
                    return;
                case Protocolo.TOKEN:
                    break;
                default:
                    out.writeUTF("ERRO mensagem desconhecida");
                    return;
            }
            int geracao = Integer.parseInt(msg[1]);
            // cada vez que o token chega de volta em P0, completou-se uma volta no anel
            int volta = Integer.parseInt(msg[2]) + (id == 0 ? 1 : 0);

            out.writeUTF(Protocolo.ACK); // confirma ao antecessor: "recebi, pode esquecer o token"
            out.flush();

            if (obsoleto(geracao)) {
                Protocolo.log(origem, "!!! Token ANTIGO (geracao " + geracao + " < " + maiorGeracao
                        + ") DESCARTADO - continua existindo um token so");
                return;
            }
            atualizarGeracao(geracao);
            ultimoTokenVisto = System.currentTimeMillis();
            tratador.submit(() -> possuirToken(geracao, volta));
        } catch (IOException | RuntimeException e) {
            Protocolo.log(origem, "Mensagem invalida recebida: " + e.getMessage());
        }
    }

    /* ================================================================== */
    /* O coracao do algoritmo                                              */
    /* ================================================================== */

    private void possuirToken(int geracao, int volta) {
        if (!vivo) {
            return;
        }
        if (obsoleto(geracao)) {
            Protocolo.log(origem, "Token geracao " + geracao + " ficou obsoleto, descartado");
            return;
        }
        tokensRecebidos++;
        usarToken(geracao, volta);
    }

    private void usarToken(int geracao, int volta) {
        comToken = true;
        ultimoTokenVisto = System.currentTimeMillis();

        if (perderProximo) {
            perderProximo = false;
            comToken = false;
            Protocolo.log(origem, "XXX TOKEN PERDIDO (simulado): recebi e NAO vou repassar XXX");
            return;
        }

        Protocolo.log(origem, "Recebi o TOKEN (geracao " + geracao + ", volta " + volta + ")");

        boolean pedirAgora = querEntrar || (automatico && aleatorio.nextInt(100) < 50);
        if (pedirAgora) {
            querEntrar = false;
            regiaoCritica();
        } else {
            Protocolo.log(origem, "Nao preciso da regiao critica, repassando");
            Protocolo.dormir(Protocolo.PASSO_TOKEN);
        }

        if (!vivo) {
            return;
        }
        if (obsoleto(geracao)) {
            // Enquanto eu estava com ele, o monitor criou uma geracao nova.
            comToken = false;
            Protocolo.log(origem, "!!! Meu token (geracao " + geracao + ") ficou VELHO (valida: "
                    + maiorGeracao + "): destruo em vez de repassar");
            return;
        }
        passarToken(geracao, volta);
    }

    /** Entrega o token ao sucessor; se ele nao der ACK, pula para o proximo. */
    private void passarToken(int geracao, int volta) {
        if (atrasarProximo) {
            atrasarProximo = false;
            comToken = false;
            final int alvo = sucessor(1);
            final long atraso = limitePerda() + 4000;
            Protocolo.log(origem, "*** Token para P" + alvo + " ficou PRESO na rede (atraso simulado de "
                    + atraso / 1000 + " s) ***");
            Thread rede = new Thread(() -> {
                Protocolo.dormir(atraso);
                Protocolo.log(origem, "*** A mensagem ATRASADA (token geracao " + geracao
                        + ") finalmente chegou em P" + alvo + " ***");
                enviarToken(alvo, geracao, volta);
            }, origem + "-rede-atrasada");
            rede.setDaemon(true);
            rede.start();
            return;
        }

        for (int d = 1; d < anel.size(); d++) {
            int alvo = sucessor(d);
            if (enviarToken(alvo, geracao, volta)) {
                comToken = false;
                Protocolo.log(origem, "Token -> P" + alvo + " (ACK recebido)");
                return;
            }
            Protocolo.log(origem, "P" + alvo + " NAO respondeu (sem ACK). Considerando-o fora do anel e pulando...");
        }
        // Ninguem respondeu: sou o unico vivo. Fico com o token e tento de novo depois.
        Protocolo.log(origem, "Nenhum outro processo respondeu - fico com o token e tento novamente");
        comToken = false;
        tratador.submit(() -> {
            Protocolo.dormir(Protocolo.TIMEOUT_ACK);
            if (vivo && !obsoleto(geracao)) {
                usarToken(geracao, volta);
            }
        });
    }

    private boolean enviarToken(int alvo, int geracao, int volta) {
        return Protocolo.ACK.equals(enviar(alvo, Protocolo.TOKEN + " " + geracao + " " + volta));
    }

    /** Manda uma mensagem a outro processo do anel e devolve a resposta (null = sem resposta). */
    private String enviar(int alvo, String mensagem) {
        InetSocketAddress a = anel.get(alvo);
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(a.getHostString(), a.getPort()), Protocolo.TIMEOUT_ACK);
            s.setSoTimeout(Protocolo.TIMEOUT_ACK);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            DataInputStream in = new DataInputStream(s.getInputStream());
            out.writeUTF(mensagem);
            out.flush();
            return in.readUTF();
        } catch (IOException e) {
            return null;
        }
    }

    /* ================================================================== */
    /* Regiao critica: uso do recurso compartilhado                         */
    /* ================================================================== */

    /** Le o contador, "trabalha" e grava valor + 1. E o trecho que precisa de exclusao mutua. */
    private void regiaoCritica() {
        entradasNaSC++;
        int duracao = Protocolo.SC_MIN + aleatorio.nextInt(Protocolo.SC_MAX - Protocolo.SC_MIN + 1);
        Protocolo.log(origem, "======> ENTRANDO na regiao critica (" + duracao + " ms)");

        boolean conectou = false;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(recurso.getHostString(), recurso.getPort()), Protocolo.TIMEOUT_ACK);
            conectou = true;
            // se a rede cair no meio da SC, nao fica travado segurando o token
            s.setSoTimeout(Protocolo.TIMEOUT_SC);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            DataInputStream in = new DataInputStream(s.getInputStream());

            out.writeUTF(Protocolo.ENTRAR + " " + id);
            in.readUTF();
            out.writeUTF(Protocolo.LER);
            int valor = Integer.parseInt(in.readUTF().split(" ")[1]);
            Protocolo.dormir(duracao); // "trabalhando" com o valor lido
            if (!vivo) {
                return; // caiu dentro da SC: fecha a conexao sem SAIR
            }
            out.writeUTF(Protocolo.GRAVAR + " " + (valor + 1));
            in.readUTF();
            out.writeUTF(Protocolo.SAIR + " " + id);
            in.readUTF();
            Protocolo.log(origem, "<====== SAINDO da regiao critica (leu " + valor + ", gravou " + (valor + 1) + ")");
        } catch (IOException | RuntimeException e) {
            if (conectou) {
                // a conexao caiu no meio do uso: sai logo para nao atrasar ainda mais o token
                Protocolo.log(origem, "(conexao com o recurso caiu no meio da regiao critica: " + e.getMessage() + ")");
            } else {
                Protocolo.log(origem, "(recurso inacessivel: " + e.getMessage() + " - simulando o uso localmente)");
                Protocolo.dormir(duracao);
            }
            Protocolo.log(origem, "<====== SAINDO da regiao critica");
        }
    }

    /** Modo --sem-exclusao da Simulacao: usa o recurso SEM esperar o token. */
    public void usarRecursoSemToken() {
        regiaoCritica();
    }

    /* ================================================================== */
    /* Deteccao de perda do token (somente P0)                              */
    /* ================================================================== */

    /**
     * Pior caso de uma volta: todos usam a SC pelo tempo maximo, mais folga
     * para alguns timeouts de ACK (processos mortos sendo pulados). Se passar disso sem ver o token,
     * P0 conclui que ele se perdeu.
     */
    private long limitePerda() {
        return (long) anel.size() * (Protocolo.SC_MAX + Protocolo.PASSO_TOKEN) + 2L * Protocolo.TIMEOUT_ACK;
    }

    private void monitorarToken() {
        Protocolo.dormir(4000);
        while (vivo) {
            Protocolo.dormir(500);
            long semToken = System.currentTimeMillis() - ultimoTokenVisto;
            if (!comToken && semToken > limitePerda()) {
                int nova = maiorGeracao + 1;
                atualizarGeracao(nova);
                tokensRegenerados++;
                ultimoTokenVisto = System.currentTimeMillis();
                Protocolo.log(origem, "!!! " + semToken / 1000 + " s sem ver o token (limite "
                        + limitePerda() / 1000 + " s): TOKEN PERDIDO !!!");
                if (usarGeracao) {
                    // Antes de soltar o token novo, todos passam a conhecer a nova geracao:
                    // se o token antigo so estava atrasado e reaparecer, quem recebe descarta.
                    StringBuilder avisados = new StringBuilder();
                    for (int d = 1; d < anel.size(); d++) {
                        int alvo = sucessor(d);
                        if (Protocolo.ACK.equals(enviar(alvo, Protocolo.NOVA_GERACAO + " " + nova))) {
                            avisados.append(" P").append(alvo);
                        }
                    }
                    Protocolo.log(origem, "Avisei a nova geracao " + nova + " a:"
                            + (avisados.length() == 0 ? " ninguem" : avisados.toString()));
                } else {
                    Protocolo.log(origem, "(controle de geracao DESLIGADO: ninguem foi avisado)");
                }
                Protocolo.log(origem, "Gerando token novo, geracao " + nova);
                tratador.submit(() -> possuirToken(nova, 1));
            }
        }
    }

    /* ================================================================== */
    /* Comandos (usados pelo console e pela Simulacao)                      */
    /* ================================================================== */

    public void pedirRegiaoCritica() {
        querEntrar = true;
        Protocolo.log(origem, "Pedido de regiao critica registrado - aguardando o token chegar...");
    }

    public void alternarAutomatico() {
        automatico = !automatico;
        Protocolo.log(origem, "Modo automatico " + (automatico ? "LIGADO" : "DESLIGADO"));
    }

    public void perderProximoToken() {
        perderProximo = true;
        Protocolo.log(origem, "O proximo token que chegar aqui sera PERDIDO (simulacao)");
    }

    public void atrasarProximoToken() {
        atrasarProximo = true;
        Protocolo.log(origem, "O proximo token que eu passar vai ficar PRESO na rede e chegar atrasado (simulacao)");
    }

    /** Simula a queda do processo: para de aceitar conexoes e descarta o token. */
    public void derrubar() {
        vivo = false;
        comToken = false;
        Protocolo.log(origem, "##### PROCESSO DERRUBADO #####");
        try {
            if (servidor != null) {
                servidor.close();
            }
        } catch (IOException ignored) {
        }
        tratador.shutdownNow();
    }

    public void status() {
        Protocolo.log(origem, "status: " + (comToken ? "COM o token" : "sem o token")
                + " | geracao=" + maiorGeracao + " | pedido pendente=" + querEntrar
                + " | automatico=" + automatico + " | entradas na SC=" + entradasNaSC
                + " | tokens recebidos=" + tokensRecebidos);
    }

    public int getId() {
        return id;
    }

    public int getEntradas() {
        return entradasNaSC;
    }

    public int getTokensRecebidos() {
        return tokensRecebidos;
    }

    public int getTokensRegenerados() {
        return tokensRegenerados;
    }

    /* ================================================================== */
    /* main com console interativo                                          */
    /* ================================================================== */

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("Uso: java Processo <id> <anel> [hostRecurso:porta] [--auto] [--sem-geracao]");
            System.out.println("ex.: java Processo 0 " + Protocolo.anelLocal(3) + " localhost:" + Protocolo.PORTA_RECURSO);
            return;
        }
        int id = Integer.parseInt(args[0]);
        List<InetSocketAddress> anel = Protocolo.anel(args[1]);
        InetSocketAddress recurso = Protocolo.endereco("localhost:" + Protocolo.PORTA_RECURSO);
        boolean auto = false;
        for (int i = 2; i < args.length; i++) {
            if ("--auto".equalsIgnoreCase(args[i])) {
                auto = true;
            } else if ("--sem-geracao".equalsIgnoreCase(args[i])) {
                usarGeracao = false;
            } else {
                recurso = Protocolo.endereco(args[i]);
            }
        }

        Processo p = new Processo(id, anel, recurso, auto);
        p.iniciar();
        Protocolo.log(p.origem, "Recurso compartilhado em " + texto(recurso)
                + (usarGeracao ? "" : " | ATENCAO: controle de geracao DESLIGADO"));
        System.out.println("Comandos: [p] pedir regiao critica | [a] liga/desliga automatico | "
                + "[l] perder o proximo token | [d] atrasar o proximo token | [s] status | [x] derrubar/sair");

        BufferedReader teclado = new BufferedReader(new InputStreamReader(System.in));
        String linha;
        while ((linha = teclado.readLine()) != null) {
            switch (linha.trim().toLowerCase()) {
                case "p": p.pedirRegiaoCritica(); break;
                case "a": p.alternarAutomatico(); break;
                case "l": p.perderProximoToken(); break;
                case "d": p.atrasarProximoToken(); break;
                case "s": p.status(); break;
                case "x":
                    p.derrubar();
                    System.exit(0);
                    break;
                case "":
                    break;
                default:
                    System.out.println("Comandos: p | a | l | d | s | x");
            }
        }
        // Sem teclado (stdin fechado, ex.: rodando em segundo plano): o processo continua no anel.
        Protocolo.log(p.origem, "(sem teclado: continuo no anel, sem comandos)");
        new CountDownLatch(1).await();
    }
}
