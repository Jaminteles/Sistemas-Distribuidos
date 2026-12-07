import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/**
 * Seminario #02 - Tema 2.2: Exclusao Mutua - Algoritmo Token Ring.
 *
 * RECURSO COMPARTILHADO: um CONTADOR guardado em arquivo. Cada uso da regiao
 * critica faz  LER o valor -> "trabalhar" um pouco -> GRAVAR valor + 1.
 * Se dois processos entrarem ao mesmo tempo, os dois leem o mesmo valor e um
 * incremento se perde (condicao de corrida). Por isso, no final:
 *     contador == numero de gravacoes  ->  exclusao mutua respeitada
 *     contador <  numero de gravacoes  ->  houve acesso simultaneo
 *
 * Ele NAO participa do algoritmo: nao sabe nada de token. Ele e o "fiscal":
 * conta quantos processos estao dentro da regiao critica ao mesmo tempo e,
 * se passar de 1, grita VIOLACAO.
 *
 * Arquivos: dados/contador.txt (o valor) e dados/recurso_compartilhado.txt
 * (uma linha por acesso: "P2 leu 4 e gravou 5").
 *
 * Uso: java Recurso [porta]     (digite s + Enter para ver o resumo)
 */
public class Recurso implements Runnable {

    private static final String ORIGEM = "RECURSO";

    private final int porta;
    private final Path arquivoLog = Paths.get("dados", "recurso_compartilhado.txt");
    private final Path arquivoContador = Paths.get("dados", "contador.txt");

    private int dentro = 0;          // processos dentro da regiao critica agora
    private int totalAcessos = 0;
    private int violacoes = 0;
    private int gravacoes = 0;
    /** O valor compartilhado. LER e GRAVAR sao mensagens separadas: sem exclusao mutua, ha corrida. */
    private volatile int contador = 0;
    private volatile ServerSocket servidor;

    public Recurso(int porta) {
        this.porta = porta;
    }

    public static void main(String[] args) {
        int porta = args.length > 0 ? Integer.parseInt(args[0]) : Protocolo.PORTA_RECURSO;
        final Recurso r = new Recurso(porta);
        Thread console = new Thread(() -> {
            BufferedReader teclado = new BufferedReader(new InputStreamReader(System.in));
            try {
                String linha;
                while ((linha = teclado.readLine()) != null) {
                    if (linha.trim().equalsIgnoreCase("s")) {
                        Protocolo.log(ORIGEM, r.resumo());
                        Protocolo.log(ORIGEM, r.verificacao());
                    }
                }
            } catch (IOException ignored) {
                // sem teclado: segue rodando
            }
        }, "recurso-console");
        console.setDaemon(true);
        console.start();
        r.run();
    }

    @Override
    public void run() {
        try {
            Files.createDirectories(arquivoLog.getParent());
            Files.write(arquivoLog, ("# Recurso compartilhado - cada linha e um acesso de quem tinha o token"
                    + System.lineSeparator()).getBytes(StandardCharsets.UTF_8));
            Files.write(arquivoContador, "0".getBytes(StandardCharsets.UTF_8));
            servidor = new ServerSocket(porta);
            Protocolo.log(ORIGEM, "Escutando na porta " + porta + " | contador = 0 | arquivo: "
                    + arquivoLog.toAbsolutePath());
            while (!servidor.isClosed()) {
                Socket s = servidor.accept();
                new Thread(() -> atender(s), "recurso-" + s.getPort()).start();
            }
        } catch (IOException e) {
            if (servidor == null || !servidor.isClosed()) {
                Protocolo.log(ORIGEM, "ERRO: " + e.getMessage());
            }
        }
    }

    public void parar() {
        try {
            if (servidor != null) {
                servidor.close();
            }
        } catch (IOException ignored) {
        }
    }

    /** Uma conexao = um uso da regiao critica (ENTRAR, LER, GRAVAR, SAIR). */
    private void atender(Socket s) {
        String quem = "?";
        boolean entrou = false;
        int lido = -1;
        try (Socket sock = s;
             DataInputStream in = new DataInputStream(sock.getInputStream());
             DataOutputStream out = new DataOutputStream(sock.getOutputStream())) {
            // Sem isso, se a rede do processo cair no meio da SC (cabo desconectado),
            // o Recurso ficaria esperando para sempre e o contaria "dentro" - e todo
            // acesso seguinte apareceria como VIOLACAO falsa.
            sock.setSoTimeout(Protocolo.TIMEOUT_SC);

            while (true) {
                String[] p = in.readUTF().split(" ", 3);
                switch (p[0]) {
                    case Protocolo.ENTRAR:
                        quem = "P" + p[1];
                        entrou = true;
                        entrar(quem);
                        out.writeUTF(Protocolo.OK);
                        break;
                    case Protocolo.LER:
                        lido = contador;
                        out.writeUTF(Protocolo.VALOR + " " + lido);
                        break;
                    case Protocolo.GRAVAR:
                        gravar(quem, lido, Integer.parseInt(p[1]));
                        out.writeUTF(Protocolo.OK);
                        break;
                    case Protocolo.SAIR:
                        out.writeUTF(Protocolo.OK);
                        sair(quem, false);
                        entrou = false;
                        return;
                    default:
                        out.writeUTF("ERRO comando desconhecido");
                }
            }
        } catch (EOFException e) {
            // conexao caiu sem SAIR: processo morreu dentro da regiao critica
        } catch (SocketTimeoutException e) {
            Protocolo.log(ORIGEM, quem + " ficou " + Protocolo.TIMEOUT_SC / 1000
                    + " s sem responder (rede caiu?) - liberando o recurso");
        } catch (IOException | RuntimeException e) {
            Protocolo.log(ORIGEM, "Conexao com " + quem + " falhou: " + e.getMessage());
        }
        if (entrou) {
            sair(quem, true);
        }
    }

    private synchronized void entrar(String quem) {
        dentro++;
        totalAcessos++;
        if (dentro > 1) {
            violacoes++;
            Protocolo.log(ORIGEM, "!!!!! VIOLACAO DA EXCLUSAO MUTUA: " + quem + " entrou com "
                    + (dentro - 1) + " processo(s) ja dentro !!!!!");
        } else {
            Protocolo.log(ORIGEM, ">>> " + quem + " ENTROU na regiao critica (dentro=" + dentro
                    + ", acessos=" + totalAcessos + ", violacoes=" + violacoes + ")");
        }
    }

    private synchronized void gravar(String quem, int lido, int novo) {
        if (contador != lido) {
            Protocolo.log(ORIGEM, "!!!!! INCREMENTO PERDIDO: " + quem + " leu " + lido
                    + ", mas outro processo ja tinha gravado " + contador + " - vai sobrescrever com " + novo);
        }
        contador = novo;
        gravacoes++;
        String linha = "[" + Protocolo.agora() + "] " + quem + " leu " + lido + " e gravou " + novo
                + System.lineSeparator();
        try {
            Files.write(arquivoContador, String.valueOf(novo).getBytes(StandardCharsets.UTF_8));
            Files.write(arquivoLog, linha.getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        } catch (IOException e) {
            Protocolo.log(ORIGEM, "ERRO ao gravar no arquivo: " + e.getMessage());
        }
    }

    private synchronized void sair(String quem, boolean caiu) {
        dentro--;
        Protocolo.log(ORIGEM, "<<< " + quem + (caiu ? " CAIU dentro da regiao critica" : " SAIU da regiao critica")
                + " (dentro=" + dentro + ", contador=" + contador + ")");
    }

    public synchronized String resumo() {
        return "acessos=" + totalAcessos + ", gravacoes=" + gravacoes + ", contador=" + contador
                + ", violacoes=" + violacoes;
    }

    /** Prova final: contador == numero de gravacoes e nenhuma violacao. */
    public synchronized String verificacao() {
        if (contador == gravacoes && violacoes == 0) {
            return "OK: contador final (" + contador + ") = numero de gravacoes (" + gravacoes
                    + ") e 0 violacoes -> exclusao mutua garantida";
        }
        return "FALHOU: " + (gravacoes - contador) + " incremento(s) perdido(s) e " + violacoes
                + " violacao(oes) -> houve acesso simultaneo ao recurso";
    }
}
