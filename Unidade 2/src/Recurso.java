import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/**
 * Seminario #02 - Tema 2.2: Exclusao Mutua - Algoritmo Token Ring.
 *
 * RECURSO COMPARTILHADO (o "arquivo"/"impressora" que so um processo pode usar
 * por vez).
 *
 * Ele NAO participa do algoritmo: nao sabe nada de token. Ele e o "fiscal".
 * Conta quantos processos estao dentro da regiao critica ao mesmo tempo e,
 * se algum dia esse numero passar de 1, grita VIOLACAO. Com o Token Ring
 * funcionando, o contador nunca passa de 1 - e essa e a prova da exclusao
 * mutua durante a apresentacao.
 *
 * Tudo o que os processos escrevem vai para dados/recurso_compartilhado.txt.
 *
 * Uso: java Recurso [porta]
 */
public class Recurso implements Runnable {

    private static final String ORIGEM = "RECURSO";

    private final int porta;
    private final Path arquivo = Paths.get("dados", "recurso_compartilhado.txt");

    private int dentro = 0;          // processos dentro da regiao critica agora
    private int totalAcessos = 0;
    private int violacoes = 0;
    private volatile ServerSocket servidor;

    public Recurso(int porta) {
        this.porta = porta;
    }

    public static void main(String[] args) {
        int porta = args.length > 0 ? Integer.parseInt(args[0]) : Protocolo.PORTA_RECURSO;
        new Recurso(porta).run();
    }

    @Override
    public void run() {
        try {
            Files.createDirectories(arquivo.getParent());
            Files.write(arquivo, ("# Recurso compartilhado - cada linha foi escrita por quem tinha o token\n")
                    .getBytes(StandardCharsets.UTF_8));
            servidor = new ServerSocket(porta);
            Protocolo.log(ORIGEM, "Escutando na porta " + porta + " | arquivo: " + arquivo.toAbsolutePath());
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

    /** Uma conexao = um uso da regiao critica (ENTRAR ... ESCREVER* ... SAIR). */
    private void atender(Socket s) {
        String quem = "?";
        boolean entrou = false;
        try (Socket sock = s;
             DataInputStream in = new DataInputStream(sock.getInputStream());
             DataOutputStream out = new DataOutputStream(sock.getOutputStream())) {

            while (true) {
                String linha = in.readUTF();
                String[] p = linha.split(" ", 3);
                switch (p[0]) {
                    case Protocolo.ENTRAR:
                        quem = "P" + p[1];
                        entrou = true;
                        entrar(quem);
                        out.writeUTF(Protocolo.OK);
                        break;
                    case Protocolo.ESCREVER:
                        escrever(quem, p.length > 2 ? p[2] : "");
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
        } catch (IOException e) {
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

    private synchronized void escrever(String quem, String texto) {
        String linha = "[" + Protocolo.agora() + "] " + quem + ": " + texto + System.lineSeparator();
        try {
            Files.write(arquivo, linha.getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        } catch (IOException e) {
            Protocolo.log(ORIGEM, "ERRO ao escrever no arquivo: " + e.getMessage());
        }
    }

    private synchronized void sair(String quem, boolean caiu) {
        dentro--;
        Protocolo.log(ORIGEM, "<<< " + quem + (caiu ? " CAIU dentro da regiao critica" : " SAIU da regiao critica")
                + " (dentro=" + dentro + ")");
    }

    public synchronized String resumo() {
        return "acessos=" + totalAcessos + ", violacoes=" + violacoes;
    }
}
