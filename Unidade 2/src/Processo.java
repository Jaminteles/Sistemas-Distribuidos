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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Seminario #02 - Tema 2.2: Exclusao Mutua - Algoritmo Token Ring
 * (TANENBAUM & STEEN, Sistemas Distribuidos, Cap. 6, secao 6.3).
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
 *     GERACAO maior. Tokens de geracao antiga que reaparecerem sao
 *     descartados, assim nunca existem dois tokens validos.
 *
 * Uso:
 *   java Processo <id> <anel> [hostRecurso:porta] [--auto]
 *
 *   <anel> = lista "host:porta" separada por virgula NA ORDEM DO ANEL.
 *            O processo <id> escuta na porta da posicao <id> da lista.
 *   ex.: java Processo 0 localhost:25001,localhost:25002,localhost:25003 localhost:25000
 */
public class Processo {

    /* ---------------- identidade e configuracao ---------------- */
    private final int id;
    private final List<InetSocketAddress> anel;
    private final InetSocketAddress recurso;
    private final String origem;
    private final Random aleatorio;

    /* ---------------- estado ---------------- */
    private volatile boolean querEntrar = false;   // pedido manual pendente
    private volatile boolean automatico;           // pede a SC sozinho de vez em quando
    private volatile boolean perderProximo = false; // simula perda do token
    private volatile boolean vivo = true;
    private volatile boolean comToken = false;
    private volatile int maiorGeracao = 0;
    private volatile long ultimoTokenVisto = System.currentTimeMillis();
    private volatile int entradasNaSC = 0;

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
                    if (existente > maiorGeracao) {
                        maiorGeracao = existente;
                    }
                    Protocolo.log(origem, "Ja existe token no anel (geracao " + existente
                            + "): NAO vou criar outro. Se ele tiver se perdido, o monitor regenera.");
                    return;
                }
                maiorGeracao = 1;
                Protocolo.log(origem, "*** Criei o TOKEN (geracao 1) ***");
                possuirToken(1, 1);
            });
        }
    }

    /** Pergunta a todos os outros a maior geracao de token que ja viram (0 = nunca viram token). */
    private int sondarAnel() {
        int maior = 0;
        for (int d = 1; d < anel.size(); d++) {
            InetSocketAddress a = anel.get(sucessor(d));
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(a.getHostString(), a.getPort()), Protocolo.TIMEOUT_ACK);
                s.setSoTimeout(Protocolo.TIMEOUT_ACK);
                DataOutputStream out = new DataOutputStream(s.getOutputStream());
                DataInputStream in = new DataInputStream(s.getInputStream());
                out.writeUTF(Protocolo.SONDA);
                out.flush();
                String[] r = in.readUTF().split(" ");
                maior = Math.max(maior, Integer.parseInt(r[1]));
            } catch (IOException | RuntimeException e) {
                // processo fora do ar: nao conta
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

    /* ================================================================== */
    /* Recepcao do token                                                   */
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
            if (Protocolo.SONDA.equals(msg[0])) {
                out.writeUTF(Protocolo.GERACAO + " " + maiorGeracao);
                return;
            }
            if (!Protocolo.TOKEN.equals(msg[0])) {
                out.writeUTF("ERRO mensagem desconhecida");
                return;
            }
            int geracao = Integer.parseInt(msg[1]);
            // cada vez que o token chega de volta em P0, completou-se uma volta no anel
            int volta = Integer.parseInt(msg[2]) + (id == 0 ? 1 : 0);

            out.writeUTF(Protocolo.ACK); // confirma ao antecessor: "recebi, pode esquecer o token"
            out.flush();

            if (geracao < maiorGeracao) {
                Protocolo.log(origem, "Token ANTIGO (geracao " + geracao + " < " + maiorGeracao
                        + ") descartado - ja existe um token mais novo no anel");
                return;
            }
            maiorGeracao = geracao;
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
        if (geracao < maiorGeracao) {
            Protocolo.log(origem, "Token geracao " + geracao + " ficou obsoleto, descartado");
            return;
        }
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
            regiaoCritica(volta);
        } else {
            Protocolo.log(origem, "Nao preciso da regiao critica, repassando");
            Protocolo.dormir(Protocolo.PASSO_TOKEN);
        }

        if (vivo) {
            passarToken(geracao, volta);
        }
    }

    /** Entrega o token ao sucessor; se ele nao der ACK, pula para o proximo. */
    private void passarToken(int geracao, int volta) {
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
            possuirToken(geracao, volta);
        });
    }

    private boolean enviarToken(int alvo, int geracao, int volta) {
        InetSocketAddress a = anel.get(alvo);
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(a.getHostString(), a.getPort()), Protocolo.TIMEOUT_ACK);
            s.setSoTimeout(Protocolo.TIMEOUT_ACK);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            DataInputStream in = new DataInputStream(s.getInputStream());
            out.writeUTF(Protocolo.TOKEN + " " + geracao + " " + volta);
            out.flush();
            return Protocolo.ACK.equals(in.readUTF());
        } catch (IOException e) {
            return false;
        }
    }

    /* ================================================================== */
    /* Regiao critica: uso do recurso compartilhado                         */
    /* ================================================================== */

    private void regiaoCritica(int volta) {
        entradasNaSC++;
        int duracao = Protocolo.SC_MIN + aleatorio.nextInt(Protocolo.SC_MAX - Protocolo.SC_MIN + 1);
        Protocolo.log(origem, "======> ENTRANDO na regiao critica (" + duracao + " ms)");

        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(recurso.getHostString(), recurso.getPort()), Protocolo.TIMEOUT_ACK);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            DataInputStream in = new DataInputStream(s.getInputStream());

            out.writeUTF(Protocolo.ENTRAR + " " + id);
            in.readUTF();
            int linhas = 3;
            for (int i = 1; i <= linhas && vivo; i++) {
                out.writeUTF(Protocolo.ESCREVER + " " + id + " linha " + i + "/" + linhas
                        + " (volta " + volta + ", acesso #" + entradasNaSC + ")");
                in.readUTF();
                Protocolo.dormir(duracao / linhas);
            }
            if (!vivo) {
                return; // caiu dentro da SC: fecha a conexao sem SAIR
            }
            out.writeUTF(Protocolo.SAIR + " " + id);
            in.readUTF();
        } catch (IOException e) {
            Protocolo.log(origem, "(recurso inacessivel: " + e.getMessage() + " - simulando o uso localmente)");
            Protocolo.dormir(duracao);
        }
        Protocolo.log(origem, "<====== SAINDO da regiao critica");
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
        return (long) anel.size() * (Protocolo.SC_MAX + Protocolo.PASSO_TOKEN) + 2L * Protocolo.TIMEOUT_ACK + 2000;
    }

    private void monitorarToken() {
        Protocolo.dormir(4000);
        while (vivo) {
            Protocolo.dormir(500);
            long semToken = System.currentTimeMillis() - ultimoTokenVisto;
            if (!comToken && semToken > limitePerda()) {
                int nova = maiorGeracao + 1;
                maiorGeracao = nova;
                ultimoTokenVisto = System.currentTimeMillis();
                Protocolo.log(origem, "!!! " + semToken / 1000 + " s sem ver o token (limite "
                        + limitePerda() / 1000 + " s): TOKEN PERDIDO. Gerando token novo, geracao " + nova + " !!!");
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

    /** Simula a queda do processo: para de aceitar conexoes e descarta o token. */
    public void derrubar() {
        vivo = false;
        Protocolo.log(origem, "##### PROCESSO DERRUBADO #####");
        try {
            servidor.close();
        } catch (IOException ignored) {
        }
        tratador.shutdownNow();
    }

    public void status() {
        Protocolo.log(origem, "status: " + (comToken ? "COM o token" : "sem o token")
                + " | geracao=" + maiorGeracao + " | pedido pendente=" + querEntrar
                + " | automatico=" + automatico + " | entradas na SC=" + entradasNaSC);
    }

    public int getId() {
        return id;
    }

    /* ================================================================== */
    /* main com console interativo                                          */
    /* ================================================================== */

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            System.out.println("Uso: java Processo <id> <anel> [hostRecurso:porta] [--auto]");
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
            } else {
                recurso = Protocolo.endereco(args[i]);
            }
        }

        Processo p = new Processo(id, anel, recurso, auto);
        p.iniciar();
        Protocolo.log(p.origem, "Recurso compartilhado em " + texto(recurso));
        System.out.println("Comandos: [p] pedir regiao critica | [a] liga/desliga automatico | "
                + "[l] perder o proximo token | [s] status | [x] derrubar/sair");

        BufferedReader teclado = new BufferedReader(new InputStreamReader(System.in));
        String linha;
        while ((linha = teclado.readLine()) != null) {
            switch (linha.trim().toLowerCase()) {
                case "p": p.pedirRegiaoCritica(); break;
                case "a": p.alternarAutomatico(); break;
                case "l": p.perderProximoToken(); break;
                case "s": p.status(); break;
                case "x":
                    p.derrubar();
                    System.exit(0);
                    break;
                case "":
                    break;
                default:
                    System.out.println("Comandos: p | a | l | s | x");
            }
        }
    }
}
