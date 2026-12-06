import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Seminario #01 - Tema 12: Consistencia continua em termos do login do usuario.
 *
 * CLIENTE.
 *
 * Fluxo da demonstracao:
 *  1. Tenta baixar sem login  -> as duas maquinas recusam;
 *  2. Faz login no servidor   -> o servidor replica na hora e devolve o token,
 *                                o numero da versao e o SHA-256 dela;
 *  3. Baixa do servidor e/ou da replica -> o cliente confere o SHA-256 recebido
 *     contra o que o servidor prometeu no login. Se divergir, o arquivo e
 *     descartado (o cliente nunca guarda versao inconsistente).
 *
 * Uso: java Cliente [hostServidor] [portaServidor]
 */
public class Cliente {

    private static String hostServidor = "localhost";
    private static int portaServidor = Protocolo.PORTA_SERVIDOR;

    /* ---------------- estado da sessao ---------------- */
    private static String token = null;
    private static String usuario = null;
    private static int versaoDaSessao = -1;
    private static String hashDaSessao = null;
    private static String hostReplica = null;
    private static int portaReplica = Protocolo.PORTA_REPLICA;

    private static final Path PASTA = Paths.get("dados", "cliente");

    private static Socket socketServidor;
    private static DataInputStream doServidor;
    private static DataOutputStream paraServidor;

    public static void main(String[] args) throws Exception {
        if (args.length >= 1) hostServidor = args[0];
        if (args.length >= 2) portaServidor = Integer.parseInt(args[1]);

        Files.createDirectories(PASTA);
        BufferedReader teclado = new BufferedReader(new InputStreamReader(System.in));

        System.out.println("=======================================================");
        System.out.println(" Seminario #01 - Tema 12");
        System.out.println(" Consistencia continua em termos do login do usuario");
        System.out.println("=======================================================");

        try {
            socketServidor = new Socket(hostServidor, portaServidor);
            doServidor = new DataInputStream(socketServidor.getInputStream());
            paraServidor = new DataOutputStream(socketServidor.getOutputStream());
            Protocolo.log("CLIENTE", "Conectado ao servidor " + hostServidor + ":" + portaServidor);
        } catch (IOException e) {
            Protocolo.log("CLIENTE", "Nao foi possivel conectar ao servidor: " + e.getMessage());
            return;
        }

        boolean executando = true;
        while (executando) {
            menu();
            String opcao = teclado.readLine();
            if (opcao == null) break;
            System.out.println();

            switch (opcao.trim()) {
                case "1":
                    login(teclado);
                    break;
                case "2":
                    baixarDoServidor();
                    break;
                case "3":
                    baixarDaReplica();
                    break;
                case "4":
                    consultarEstado();
                    break;
                case "5":
                    tentarDownloadSemLogin();
                    break;
                case "0":
                    logout();
                    executando = false;
                    break;
                default:
                    System.out.println("Opcao invalida.");
            }
            System.out.println();
        }

        socketServidor.close();
        Protocolo.log("CLIENTE", "Encerrado.");
    }

    private static void menu() {
        System.out.println("-------------------------------------------------------");
        if (token == null) {
            System.out.println("Sessao: (sem login)");
        } else {
            System.out.println("Sessao: " + usuario + " | token " + token
                    + " | versao presa: v" + versaoDaSessao);
        }
        System.out.println("1 - Login no servidor (dispara a replicacao imediata)");
        System.out.println("2 - Baixar a relacao de acoes DO SERVIDOR");
        System.out.println("3 - Baixar a relacao de acoes DA REPLICA");
        System.out.println("4 - Consultar o estado do servidor e da replica");
        System.out.println("5 - Tentar baixar SEM login (demonstracao da recusa)");
        System.out.println("0 - Sair");
        System.out.print("Opcao: ");
    }

    /* ------------------------------------------------------------------ */
    /* 1 - Login                                                           */
    /* ------------------------------------------------------------------ */
    private static void login(BufferedReader teclado) throws IOException {
        System.out.print("Usuario: ");
        String u = teclado.readLine();
        System.out.print("Senha: ");
        String s = teclado.readLine();

        paraServidor.writeUTF(Protocolo.LOGIN + " " + u + " " + s);
        paraServidor.flush();

        String resposta = doServidor.readUTF();
        if (!resposta.startsWith(Protocolo.OK)) {
            System.out.println(">> LOGIN RECUSADO: " + resposta);
            return;
        }

        // OK <token> <versao> <hash> <hostReplica> <portaReplica>
        String[] p = resposta.split("\\s+");
        token = p[1];
        versaoDaSessao = Integer.parseInt(p[2]);
        hashDaSessao = p[3];
        hostReplica = p[4];
        portaReplica = Integer.parseInt(p[5]);
        usuario = u;

        System.out.println(">> LOGIN ACEITO.");
        System.out.println("   O servidor replicou a relacao de acoes NO ATO DO LOGIN.");
        System.out.println("   Versao mutuamente consistente: v" + versaoDaSessao);
        System.out.println("   SHA-256 da versao: " + hashDaSessao);
        System.out.println("   Replica indicada pelo servidor: " + hostReplica + ":" + portaReplica);
    }

    /* ------------------------------------------------------------------ */
    /* 2 e 3 - Downloads                                                   */
    /* ------------------------------------------------------------------ */
    private static void baixarDoServidor() throws IOException {
        if (token == null) {
            System.out.println(">> Faca o login primeiro (opcao 1).");
            return;
        }
        paraServidor.writeUTF(Protocolo.DOWNLOAD + " " + token + " " + versaoDaSessao);
        paraServidor.flush();
        receberEValidar(doServidor, "do SERVIDOR", "servidor");
    }

    private static void baixarDaReplica() throws IOException {
        if (token == null) {
            System.out.println(">> Faca o login primeiro (opcao 1).");
            return;
        }
        try (Socket socket = new Socket(hostReplica, portaReplica);
             DataOutputStream saida = new DataOutputStream(socket.getOutputStream());
             DataInputStream entrada = new DataInputStream(socket.getInputStream())) {
            saida.writeUTF(Protocolo.DOWNLOAD + " " + token + " " + versaoDaSessao);
            saida.flush();
            receberEValidar(entrada, "da REPLICA", "replica");
        } catch (IOException e) {
            System.out.println(">> Falha ao falar com a replica: " + e.getMessage());
        }
    }

    /**
     * Recebe o arquivo e so o grava se o SHA-256 bater com o que o servidor
     * prometeu no login. E esta checagem que garante, do lado do cliente, que
     * nenhuma versao inconsistente e aceita - venha ela do servidor ou da
     * replica.
     */
    private static void receberEValidar(DataInputStream entrada, String origem, String sufixo)
            throws IOException {
        String resposta = entrada.readUTF();
        if (!resposta.startsWith(Protocolo.ARQUIVO)) {
            System.out.println(">> DOWNLOAD RECUSADO " + origem + ": " + resposta);
            return;
        }

        String[] p = resposta.split("\\s+");
        int versao = Integer.parseInt(p[1]);
        String hashInformado = p[2];
        byte[] conteudo = Protocolo.receberArquivo(entrada);
        String hashCalculado = Protocolo.sha256(conteudo);

        System.out.println(">> Arquivo recebido " + origem + " (v" + versao + ", "
                + conteudo.length + " bytes).");

        if (!hashCalculado.equals(hashInformado)) {
            System.out.println(">> DESCARTADO: o arquivo chegou corrompido (hash nao confere).");
            return;
        }
        if (versao != versaoDaSessao || !hashCalculado.equals(hashDaSessao)) {
            System.out.println(">> DESCARTADO: versao INCONSISTENTE com a acordada no login.");
            System.out.println("   Esperado: v" + versaoDaSessao + " / " + hashDaSessao);
            System.out.println("   Recebido: v" + versao + " / " + hashCalculado);
            return;
        }

        Path destino = PASTA.resolve("acoes_v" + versao + "_" + sufixo + ".txt");
        Files.write(destino, conteudo);
        System.out.println(">> CONSISTENTE: confere com a versao acordada no login.");
        System.out.println("   SHA-256: " + hashCalculado);
        System.out.println("   Salvo em: " + destino.toAbsolutePath());
        System.out.println("---------------- conteudo ----------------");
        System.out.println(new String(conteudo, StandardCharsets.UTF_8).trim());
        System.out.println("------------------------------------------");
    }

    /* ------------------------------------------------------------------ */
    /* 4 - Estado das duas maquinas                                        */
    /* ------------------------------------------------------------------ */
    private static void consultarEstado() throws IOException {
        paraServidor.writeUTF(Protocolo.STATUS);
        paraServidor.flush();
        System.out.println("SERVIDOR: " + doServidor.readUTF());

        if (hostReplica == null) {
            System.out.println("REPLICA : (endereco so e informado pelo servidor apos o login)");
            return;
        }
        try (Socket socket = new Socket(hostReplica, portaReplica);
             DataOutputStream saida = new DataOutputStream(socket.getOutputStream());
             DataInputStream entrada = new DataInputStream(socket.getInputStream())) {
            saida.writeUTF(Protocolo.STATUS);
            saida.flush();
            System.out.println("REPLICA : " + entrada.readUTF());
        } catch (IOException e) {
            System.out.println("REPLICA : indisponivel (" + e.getMessage() + ")");
        }
    }

    /* ------------------------------------------------------------------ */
    /* 5 - Demonstracao: download sem login e recusado nas duas maquinas   */
    /* ------------------------------------------------------------------ */
    private static void tentarDownloadSemLogin() throws IOException {
        String tokenFalso = "00000000";
        System.out.println("Tentando baixar com um token invalido (simula cliente sem login):");

        paraServidor.writeUTF(Protocolo.DOWNLOAD + " " + tokenFalso + " 1");
        paraServidor.flush();
        System.out.println("SERVIDOR respondeu: " + doServidor.readUTF());

        String host = (hostReplica != null) ? hostReplica : "localhost";
        try (Socket socket = new Socket(host, portaReplica);
             DataOutputStream saida = new DataOutputStream(socket.getOutputStream());
             DataInputStream entrada = new DataInputStream(socket.getInputStream())) {
            saida.writeUTF(Protocolo.DOWNLOAD + " " + tokenFalso + " 1");
            saida.flush();
            System.out.println("REPLICA  respondeu: " + entrada.readUTF());
        } catch (IOException e) {
            System.out.println("REPLICA  indisponivel (" + e.getMessage() + ")");
        }
    }

    private static void logout() {
        if (token == null) return;
        try {
            paraServidor.writeUTF(Protocolo.LOGOUT + " " + token);
            paraServidor.flush();
            System.out.println("SERVIDOR: " + doServidor.readUTF());
        } catch (IOException e) {
            Protocolo.log("CLIENTE", "Falha no logout: " + e.getMessage());
        }
    }
}
