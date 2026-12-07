import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Um processo do anel lógico (Tanenbaum, Sistemas Distribuídos, seção 6.3.5).
 *
 * Cada processo:
 *   - escuta em uma porta TCP própria (PORTA_BASE + id);
 *   - sabe apenas quem vem depois dele no anel: (id + 1) mod n;
 *   - só pode usar o recurso compartilhado enquanto estiver com a FICHA (token);
 *   - ao terminar (ou se não precisar do recurso), passa a ficha ao sucessor;
 *   - não pode usar o recurso de novo com a mesma ficha.
 *
 * Os dois problemas apontados pelo livro:
 *
 * 1) PROCESSO QUE CAI: quem recebe a ficha responde "ACK". Se o sucessor não
 *    confirmar, ele é considerado morto e a ficha vai para o seguinte do anel.
 *
 * 2) FICHA PERDIDA: o processo 0 é o MONITOR. Ele sabe quanto tempo, no pior
 *    caso, a ficha leva para dar uma volta no anel. Se ela não passar por ele
 *    nesse tempo, ele a considera perdida e cria uma nova, com GERAÇÃO + 1.
 *
 *    Para NUNCA existirem duas fichas válidas ao mesmo tempo:
 *      a) antes de soltar a ficha nova, o monitor avisa TODOS os processos
 *         ("GERACAO g") e espera a confirmação de cada um;
 *      b) quem receber uma ficha de geração menor que a que conhece a descarta;
 *      c) quem estiver com uma ficha e descobrir que ela ficou velha não a repassa.
 *    Assim, se a ficha "perdida" estava só atrasada e reaparecer, ela morre
 *    no primeiro processo que tocar.
 */
public class Processo extends Thread {

    public static final int    PORTA_BASE = 5000;
    public static final String HOST       = "127.0.0.1";

    // Atrasos artificiais apenas para a saída ficar legível na apresentação.
    static final int    ATRASO_PASSAGEM_MS      = 400;
    static final int    TEMPO_REGIAO_CRITICA_MS = 800;
    static final int    TIMEOUT_MS              = 1000;
    static final double CHANCE_QUERER_RECURSO   = 0.5;

    /**
     * Simulação de perda: o próximo processo que for passar a ficha "perde"
     * a mensagem na rede. Compartilhado entre os processos da mesma JVM.
     */
    public static final AtomicBoolean perdaAgendada = new AtomicBoolean(false);

    /**
     * Simulação de ATRASO: a próxima mensagem com a ficha fica presa na rede
     * por mais tempo que o limite do monitor e só depois é entregue.
     * Serve para mostrar que a ficha antiga é descartada (nunca há duas).
     */
    public static final AtomicBoolean atrasoAgendado = new AtomicBoolean(false);

    /** false = desliga o controle de geração (só para mostrar o que dá errado sem ele). */
    public static volatile boolean usarGeracao = true;

    private final int id;   // posição no anel
    private final int n;    // tamanho do anel

    /** A ficha chega aqui (vinda da thread que escuta a rede): {passagem, geracao}. */
    private final BlockingQueue<int[]> caixaDeEntrada = new LinkedBlockingQueue<>();
    private final ServerSocket servidor;
    private final Random sorteio = new Random();

    private volatile boolean ativo = true;          // false = fim da execução
    private volatile boolean quedaAgendada = false; // simulação de queda do processo
    private volatile boolean comFicha = false;      // está processando a ficha agora?

    /** Maior geração de ficha que este processo já viu. Fichas mais antigas são descartadas. */
    private volatile int geracaoAtual = 0;

    /** Só o monitor (P0) usa: última vez que a ficha passou por ele. */
    private volatile long ultimaVezQueViAFicha = System.currentTimeMillis();
    private final long limitePerdaMs;

    // Estatísticas
    private int acessos = 0;
    private int fichasRecebidas = 0;
    private int fichasRegeneradas = 0;

    public Processo(int id, int n) throws IOException {
        super("P" + id);
        this.id = id;
        this.n = n;
        // Pior caso de uma volta: cada processo usa o recurso e espera o atraso,
        // mais folga para pular processos mortos (timeouts).
        this.limitePerdaMs = (long) n * (ATRASO_PASSAGEM_MS + TEMPO_REGIAO_CRITICA_MS + 200) + 2L * TIMEOUT_MS;

        servidor = new ServerSocket();
        servidor.setReuseAddress(true);
        servidor.bind(new InetSocketAddress(HOST, PORTA_BASE + id));

        Thread ouvinte = new Thread(this::escutar, "ouvinte-P" + id);
        ouvinte.setDaemon(true);
        ouvinte.start();

        if (id == 0) {
            Thread monitor = new Thread(this::monitorarFicha, "monitor-P0");
            monitor.setDaemon(true);
            monitor.start();
        }
    }

    /** Usado apenas pelo processo 0 na inicialização do anel. */
    public void criarFicha() {
        geracaoAtual = 1;
        ultimaVezQueViAFicha = System.currentTimeMillis();
        Log.p(id, "anel inicializado: CRIEI a ficha (geracao 1)");
        caixaDeEntrada.add(new int[] {0, 1});
    }

    // ------------------------------------------------------------------
    // Laço principal do algoritmo
    // ------------------------------------------------------------------
    @Override
    public void run() {
        try {
            while (ativo) {
                // A queda simulada só acontece quando o processo NÃO está com a ficha.
                // (Se o processo morrer com a ficha, ela se perde: use Ctrl+C no
                //  modo um-processo-por-terminal para ver o monitor recuperá-la.)
                if (quedaAgendada && caixaDeEntrada.isEmpty()) {
                    morrer();
                    break;
                }

                // 1. Espera a ficha chegar do vizinho anterior
                int[] ficha = caixaDeEntrada.poll(200, TimeUnit.MILLISECONDS);
                if (ficha == null) continue;
                int passagem = ficha[0], geracao = ficha[1];

                // Ficha de geração antiga: já foi substituída por uma nova
                if (usarGeracao && geracao < geracaoAtual) {
                    Log.p(id, "!!! descartou ficha ANTIGA (geracao " + geracao
                            + "; a valida e a " + geracaoAtual + ") -> continua existindo so UMA ficha");
                    continue;
                }
                atualizarGeracao(geracao);
                comFicha = true;
                fichasRecebidas++;
                if (id == 0) ultimaVezQueViAFicha = System.currentTimeMillis();
                Log.p(id, "recebeu a ficha (passagem #" + passagem + ", geracao " + geracao + ")");

                // 2. Com a ficha na mão: precisa do recurso?
                if (sorteio.nextDouble() < CHANCE_QUERER_RECURSO) {
                    entrarNaRegiaoCritica();
                } else {
                    Log.p(id, "nao precisa do recurso, apenas repassa");
                }

                // 3. Passa a ficha adiante (nunca reutiliza a mesma ficha)
                Thread.sleep(ATRASO_PASSAGEM_MS);
                if (usarGeracao && geracao < geracaoAtual) {
                    // Enquanto eu estava com ela, o monitor criou uma geração nova
                    Log.p(id, "!!! minha ficha (geracao " + geracao + ") ficou VELHA; destruo em vez de repassar");
                } else if (ativo) {
                    passarFicha(passagem + 1, geracao);
                }
                comFicha = false;
            }
        } catch (InterruptedException e) {
            // encerramento
        }
    }

    private void entrarNaRegiaoCritica() {
        Log.p(id, ">>> ENTROU na regiao critica");
        try {
            int valor = RecursoCompartilhado.usar(id, TEMPO_REGIAO_CRITICA_MS);
            acessos++;
            Log.p(id, "<<< SAIU da regiao critica (contador = " + valor + ")");
        } catch (IOException e) {
            Log.p(id, "erro ao usar o recurso: " + e.getMessage());
        }
    }

    /**
     * Envia a ficha ao sucessor. Se ele não confirmar (ACK), considera que
     * caiu e tenta o próximo: (id+1), (id+2), ... mod n.
     */
    private void passarFicha(int passagem, int geracao) {
        // Simulação: a mensagem com a ficha some na rede
        if (perdaAgendada.compareAndSet(true, false)) {
            Log.p(id, "*** a mensagem com a ficha para P" + ((id + 1) % n)
                    + " se PERDEU na rede (falha simulada) ***");
            return;
        }

        // Simulação: a mensagem com a ficha fica presa na rede e chega bem depois
        if (atrasoAgendado.compareAndSet(true, false)) {
            final int destino = (id + 1) % n;
            final long atraso = limitePerdaMs + 4000;
            Log.p(id, "*** a mensagem com a ficha para P" + destino + " ficou PRESA na rede (atraso simulado de "
                    + (atraso / 1000.0) + " s) ***");
            Thread atrasada = new Thread(() -> {
                try { Thread.sleep(atraso); } catch (InterruptedException e) { return; }
                if (!ativo) return;
                Log.p(id, "*** a mensagem ATRASADA (ficha geracao " + geracao + ") finalmente chegou a P" + destino + " ***");
                enviarFicha(destino, passagem, geracao);
            }, "rede-atrasada");
            atrasada.setDaemon(true);
            atrasada.start();
            return;
        }

        for (int salto = 1; salto < n; salto++) {
            int destino = (id + salto) % n;
            if (enviarFicha(destino, passagem, geracao)) {
                Log.p(id, "passou a ficha para P" + destino);
                return;
            }
            if (!ativo) return;
            Log.p(id, "P" + destino + " NAO confirmou o recebimento (caiu?) -> pulando para o proximo do anel");
        }
        // Ninguém respondeu: sou o único vivo, fico com a ficha.
        Log.p(id, "nenhum outro processo respondeu; mantenho a ficha");
        caixaDeEntrada.add(new int[] {passagem, geracao});
    }

    /** Mensagem ponto-a-ponto: "TOKEN <passagem> <geracao>" e espera "ACK". */
    private boolean enviarFicha(int destino, int passagem, int geracao) {
        return enviar(destino, "TOKEN " + passagem + " " + geracao);
    }

    /** Envia uma mensagem e espera "ACK". */
    private boolean enviar(int destino, String mensagem) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(HOST, PORTA_BASE + destino), TIMEOUT_MS);
            s.setSoTimeout(TIMEOUT_MS);
            PrintWriter out = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            out.println(mensagem);
            return "ACK".equals(in.readLine());
        } catch (IOException e) {
            return false;   // conexão recusada ou sem resposta
        }
    }

    // ------------------------------------------------------------------
    // Monitor da ficha (só no P0): detecta a perda e regenera
    // ------------------------------------------------------------------
    private void monitorarFicha() {
        while (ativo) {
            try { Thread.sleep(250); } catch (InterruptedException e) { return; }
            if (!ativo || quedaAgendada || geracaoAtual == 0) continue;   // anel ainda não começou
            if (comFicha || !caixaDeEntrada.isEmpty()) continue;          // a ficha está comigo

            long semVer = System.currentTimeMillis() - ultimaVezQueViAFicha;
            if (semVer > limitePerdaMs) {
                int nova = geracaoAtual + 1;
                atualizarGeracao(nova);
                fichasRegeneradas++;
                ultimaVezQueViAFicha = System.currentTimeMillis();
                Log.p(id, "!!! MONITOR: a ficha nao passa por mim ha " + (semVer / 1000.0)
                        + " s (limite " + (limitePerdaMs / 1000.0) + " s) -> considero PERDIDA");
                if (RecursoCompartilhado.liberarMarcadorOrfao()) {
                    Log.p(id, "!!! MONITOR: o dono da ficha morreu dentro da regiao critica; liberei o recurso");
                }
                // Antes de soltar a ficha nova, todos passam a conhecer a nova geração.
                // Assim a ficha antiga, se reaparecer, é descartada por quem a receber.
                StringBuilder avisados = new StringBuilder();
                for (int j = 1; j < n && usarGeracao; j++) {
                    if (enviar(j, "GERACAO " + nova)) avisados.append(" P").append(j);
                }
                if (usarGeracao) {
                    Log.p(id, "!!! MONITOR: avisei a nova geracao " + nova + " a:" + avisados
                            + "  (fichas com geracao menor serao descartadas)");
                } else {
                    Log.p(id, "!!! MONITOR: (controle de geracao desligado: ninguem foi avisado)");
                }
                Log.p(id, "!!! MONITOR: criei uma ficha NOVA (geracao " + nova + ")");
                caixaDeEntrada.add(new int[] {0, nova});
            }
        }
    }

    // ------------------------------------------------------------------
    // Thread que escuta a rede
    // ------------------------------------------------------------------
    private void escutar() {
        while (ativo) {
            try (Socket s = servidor.accept()) {
                if (quedaAgendada) continue;   // "morto": não confirma nada
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                PrintWriter out = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true);
                String msg = in.readLine();
                if (msg != null && msg.startsWith("TOKEN ")) {
                    String[] partes = msg.trim().split(" ");
                    int passagem = Integer.parseInt(partes[1]);
                    int geracao  = partes.length > 2 ? Integer.parseInt(partes[2]) : 1;
                    out.println("ACK");        // confirma o recebimento
                    caixaDeEntrada.put(new int[] {passagem, geracao});
                } else if (msg != null && msg.startsWith("GERACAO ")) {
                    int g = Integer.parseInt(msg.substring(8).trim());
                    atualizarGeracao(g);
                    out.println("ACK");
                    Log.p(id, "aviso do monitor: geracao valida agora e " + g);
                }
            } catch (IOException e) {
                if (!ativo) break;
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    /** A geração só aumenta. */
    private synchronized void atualizarGeracao(int g) {
        if (g > geracaoAtual) geracaoAtual = g;
    }

    // ------------------------------------------------------------------
    // Controle (usado pelo TokenRing para a demonstração)
    // ------------------------------------------------------------------
    public void simularQueda() {
        Log.p(id, "*** FALHA SIMULADA: este processo vai cair ***");
        quedaAgendada = true;
    }

    private void morrer() {
        ativo = false;
        fecharServidor();
        Log.p(id, "*** CAIU (nao responde mais) ***");
    }

    public void parar() {
        ativo = false;
        fecharServidor();
        interrupt();
    }

    private void fecharServidor() {
        try { servidor.close(); } catch (IOException ignorada) { }
    }

    public int  getIdNoAnel()          { return id; }
    public int  getAcessos()           { return acessos; }
    public int  getFichasRecebidas()   { return fichasRecebidas; }
    public int  getFichasRegeneradas() { return fichasRegeneradas; }
    public boolean estaAtivo()         { return ativo && !quedaAgendada; }

    // ------------------------------------------------------------------
    // Modo "um processo por terminal":  java Processo <id> <n>
    // Digite  p + Enter  no terminal para este processo perder a ficha
    // na próxima vez que for repassá-la.
    // ------------------------------------------------------------------
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("Uso: java Processo <id> <n>");
            System.out.println("Abra n terminais. Inicie P1..P(n-1) primeiro e o P0 por ultimo (ele cria a ficha).");
            return;
        }
        int id = Integer.parseInt(args[0]);
        int n  = Integer.parseInt(args[1]);
        if (id == 0) RecursoCompartilhado.inicializar();

        final Processo p = new Processo(id, n);
        Log.p(id, "escutando na porta " + (PORTA_BASE + id) + "; meu sucessor e P" + ((id + 1) % n)
                + "   (digite p + Enter para perder a ficha, a + Enter para atrasa-la)");
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
            Log.p(id, "encerrado. Acessos a regiao critica: " + p.getAcessos()
                    + ", fichas recebidas: " + p.getFichasRecebidas())));
        iniciarTeclado(null);
        p.start();
        if (id == 0) p.criarFicha();
        p.join();
    }

    /**
     * Lê comandos digitados durante a execução:
     *   p        -> a próxima passagem da ficha se perde na rede
     *   a        -> a próxima passagem fica presa na rede e chega depois da regeneração
     *   f <id>   -> derruba o processo <id> (só no modo TokenRing)
     */
    static void iniciarTeclado(Processo[] processos) {
        Thread t = new Thread(() -> {
            BufferedReader teclado = new BufferedReader(new InputStreamReader(System.in));
            try {
                String linha;
                while ((linha = teclado.readLine()) != null) {
                    linha = linha.trim();
                    if (linha.equalsIgnoreCase("p")) {
                        perdaAgendada.set(true);
                        Log.sistema("comando: a proxima passagem da ficha vai se PERDER");
                    } else if (linha.equalsIgnoreCase("a")) {
                        atrasoAgendado.set(true);
                        Log.sistema("comando: a proxima passagem da ficha vai ficar PRESA na rede e chegar atrasada");
                    } else if (linha.startsWith("f ") && processos != null) {
                        int alvo = Integer.parseInt(linha.substring(2).trim());
                        if (alvo > 0 && alvo < processos.length) processos[alvo].simularQueda();
                        else Log.sistema("use f <id> com id entre 1 e " + (processos.length - 1));
                    }
                }
            } catch (IOException | NumberFormatException ignorada) { }
        }, "teclado");
        t.setDaemon(true);
        t.start();
    }
}
