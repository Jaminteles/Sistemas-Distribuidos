import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Seminario #01 - Tema 12: Consistencia continua em termos do login do usuario.
 *
 * SERVIDOR (maquina principal / detentora da copia primaria).
 *
 * Responsabilidades:
 *  1. Manter a relacao de precos do mercado de acoes (arquivo .txt), que sofre
 *     atualizacoes continuas simuladas por uma thread (o mercado "anda").
 *  2. Autenticar o cliente. IMEDIATAMENTE APOS O LOGIN, congelar uma versao
 *     (snapshot) da relacao de precos e replica-la para a maquina de replica.
 *  3. So liberar o download depois que a replica confirmar (ACK) o recebimento.
 *     Se a replica nao confirmar, o login e RECUSADO - assim o cliente nunca
 *     tem como baixar uma versao inconsistente, nem do servidor nem da replica.
 *  4. Servir o download sempre pela versao presa a sessao do cliente (token),
 *     e nao pelos precos "vivos", que continuam mudando durante a sessao.
 *
 * Uso: java Servidor [portaServidor] [hostReplica] [portaReplica]
 */
public class Servidor {

    /* ---------------- configuracao ---------------- */
    private static int portaServidor = Protocolo.PORTA_SERVIDOR;
    private static String hostReplica = "localhost";
    private static int portaReplica = Protocolo.PORTA_REPLICA;

    /* ---------------- usuarios cadastrados ---------------- */
    private static final Map<String, String> USUARIOS = new HashMap<>();
    static {
        USUARIOS.put("cliente", "123");
        USUARIOS.put("investidor", "bolsa");
        USUARIOS.put("admin", "admin");
    }

    /* ---------------- estado do mercado (dados vivos) ---------------- */
    private static final Map<String, Double> PRECOS = new LinkedHashMap<>();
    static {
        PRECOS.put("PETR4", 38.42);
        PRECOS.put("VALE3", 61.15);
        PRECOS.put("ITUB4", 33.07);
        PRECOS.put("BBDC4", 14.88);
        PRECOS.put("ABEV3", 12.36);
        PRECOS.put("MGLU3", 9.74);
        PRECOS.put("WEGE3", 52.90);
        PRECOS.put("B3SA3", 11.23);
    }

    /** Numero de atualizacoes de preco desde a ultima replicacao (desvio). */
    private static int atualizacoesPendentes = 0;

    /* ---------------- estado da replicacao ---------------- */
    private static int versaoAtual = 0;
    private static String hashVersaoAtual = "";
    /** Historico de versoes congeladas: versao -> conteudo do arquivo. */
    private static final Map<Integer, byte[]> HISTORICO = new HashMap<>();
    /** Sessoes ativas: token -> versao presa naquele login. */
    private static final Map<String, Sessao> SESSOES = new HashMap<>();

    private static final Path PASTA = Paths.get("dados", "servidor");
    private static final Object TRAVA = new Object();

    private static class Sessao {
        final String usuario;
        final int versao;

        Sessao(String usuario, int versao) {
            this.usuario = usuario;
            this.versao = versao;
        }
    }

    /* ================================================================== */
    public static void main(String[] args) throws Exception {
        if (args.length >= 1) portaServidor = Integer.parseInt(args[0]);
        if (args.length >= 2) hostReplica = args[1];
        if (args.length >= 3) portaReplica = Integer.parseInt(args[2]);

        Files.createDirectories(PASTA);

        Protocolo.log("SERVIDOR", "Tema 12 - consistencia continua por login do usuario");
        Protocolo.log("SERVIDOR", "Escutando na porta " + portaServidor);
        Protocolo.log("SERVIDOR", "Replica configurada em " + hostReplica + ":" + portaReplica);

        new Thread(Servidor::simularMercado, "mercado").start();

        try (ServerSocket socketServidor = new ServerSocket(portaServidor)) {
            while (true) {
                Socket conexao = socketServidor.accept();
                new Thread(() -> atender(conexao), "cliente").start();
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* Thread do mercado: os precos mudam o tempo todo.                    */
    /* E justamente isso que deixa a replica desatualizada entre um login  */
    /* e outro - e o que o Tema 12 corrige no instante do login.           */
    /* ------------------------------------------------------------------ */
    private static void simularMercado() {
        Random sorteio = new Random();
        while (true) {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                return;
            }
            synchronized (TRAVA) {
                for (Map.Entry<String, Double> acao : PRECOS.entrySet()) {
                    double variacao = (sorteio.nextInt(41) - 20) / 100.0; // -0,20 a +0,20
                    double novo = Math.max(0.01, acao.getValue() + variacao);
                    acao.setValue(Math.round(novo * 100.0) / 100.0);
                }
                atualizacoesPendentes++;
                Protocolo.log("MERCADO", "Precos atualizados. Desvio acumulado desde a ultima "
                        + "replicacao: " + atualizacoesPendentes + " atualizacao(oes). "
                        + "Versao replicada: v" + versaoAtual);
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* Atendimento ao cliente                                              */
    /* ------------------------------------------------------------------ */
    private static void atender(Socket conexao) {
        String par = conexao.getInetAddress().getHostAddress() + ":" + conexao.getPort();
        Protocolo.log("SERVIDOR", "Conexao aberta com o cliente " + par);
        try (Socket c = conexao;
             DataInputStream entrada = new DataInputStream(c.getInputStream());
             DataOutputStream saida = new DataOutputStream(c.getOutputStream())) {

            while (true) {
                String linha;
                try {
                    linha = entrada.readUTF();
                } catch (IOException fim) {
                    break; // cliente desconectou
                }
                String[] p = linha.trim().split("\\s+");
                String comando = p[0].toUpperCase();

                switch (comando) {
                    case Protocolo.LOGIN:
                        tratarLogin(p, saida, par);
                        break;
                    case Protocolo.DOWNLOAD:
                        tratarDownload(p, saida);
                        break;
                    case Protocolo.STATUS:
                        tratarStatus(saida);
                        break;
                    case Protocolo.LOGOUT:
                        tratarLogout(p, saida);
                        break;
                    default:
                        saida.writeUTF(Protocolo.ERRO + " comando desconhecido: " + comando);
                        saida.flush();
                }
            }
        } catch (IOException e) {
            Protocolo.log("SERVIDOR", "Erro na conexao com " + par + ": " + e.getMessage());
        }
        Protocolo.log("SERVIDOR", "Conexao encerrada com o cliente " + par);
    }

    /**
     * LOGIN usuario senha
     *
     * Coracao do Tema 12: autenticou, replica na hora e so responde OK depois
     * do ACK da replica.
     */
    private static void tratarLogin(String[] p, DataOutputStream saida, String par)
            throws IOException {
        if (p.length < 3) {
            saida.writeUTF(Protocolo.ERRO + " uso: LOGIN <usuario> <senha>");
            saida.flush();
            return;
        }
        String usuario = p[1];
        String senha = p[2];

        if (!senha.equals(USUARIOS.get(usuario))) {
            Protocolo.log("SERVIDOR", "Login NEGADO para " + usuario + " (" + par + ")");
            saida.writeUTF(Protocolo.ERRO + " usuario ou senha invalidos");
            saida.flush();
            return;
        }

        synchronized (TRAVA) {
            Protocolo.log("SERVIDOR", "Login ACEITO para " + usuario + ". Disparando a "
                    + "replicacao imediata (gatilho do Tema 12).");

            // 1) congela a versao corrente dos precos vivos
            int versao = versaoAtual + 1;
            byte[] conteudo = montarArquivo(versao);
            String hash = Protocolo.sha256(conteudo);

            // 2) empurra a versao congelada para a replica e espera o ACK
            String token = UUID.randomUUID().toString().substring(0, 8);
            boolean replicou = replicar(versao, hash, conteudo, token, usuario);

            if (!replicou) {
                // Sem replica confirmada nao ha como garantir que as duas maquinas
                // entreguem o mesmo arquivo -> o acesso e recusado.
                Protocolo.log("SERVIDOR", "REPLICACAO FALHOU. Login de " + usuario
                        + " recusado para nao expor versoes inconsistentes.");
                saida.writeUTF(Protocolo.ERRO + " replica indisponivel: o sistema nao pode "
                        + "garantir consistencia mutua, download bloqueado");
                saida.flush();
                return;
            }

            // 3) so agora a versao passa a valer para leitura
            versaoAtual = versao;
            hashVersaoAtual = hash;
            atualizacoesPendentes = 0;
            HISTORICO.put(versao, conteudo);
            Path arquivo = PASTA.resolve("acoes_v" + versao + ".txt");
            Files.write(arquivo, conteudo);
            SESSOES.put(token, new Sessao(usuario, versao));

            Protocolo.log("SERVIDOR", "Versao v" + versao + " confirmada nas duas maquinas "
                    + "(SHA-256 " + Protocolo.resumoCurto(hash) + "). Sessao " + token
                    + " presa a v" + versao + ".");

            saida.writeUTF(Protocolo.OK + " " + token + " " + versao + " " + hash + " "
                    + hostReplica + " " + portaReplica);
            saida.flush();
        }
    }

    /** DOWNLOAD token versao */
    private static void tratarDownload(String[] p, DataOutputStream saida) throws IOException {
        if (p.length < 3) {
            saida.writeUTF(Protocolo.ERRO + " uso: DOWNLOAD <token> <versao>");
            saida.flush();
            return;
        }
        String token = p[1];
        int versaoPedida;
        try {
            versaoPedida = Integer.parseInt(p[2]);
        } catch (NumberFormatException e) {
            saida.writeUTF(Protocolo.ERRO + " versao invalida");
            saida.flush();
            return;
        }

        synchronized (TRAVA) {
            Sessao sessao = SESSOES.get(token);
            if (sessao == null) {
                Protocolo.log("SERVIDOR", "Download RECUSADO: sessao inexistente (sem login).");
                saida.writeUTF(Protocolo.ERRO + " sessao inexistente: faca login antes do download");
                saida.flush();
                return;
            }
            if (sessao.versao != versaoPedida) {
                Protocolo.log("SERVIDOR", "Download RECUSADO: sessao presa a v" + sessao.versao
                        + ", cliente pediu v" + versaoPedida + ".");
                saida.writeUTF(Protocolo.ERRO + " versao fora da sessao: esta sessao so pode ler v"
                        + sessao.versao);
                saida.flush();
                return;
            }
            byte[] conteudo = HISTORICO.get(sessao.versao);
            String hash = Protocolo.sha256(conteudo);
            Protocolo.log("SERVIDOR", "Enviando v" + sessao.versao + " para " + sessao.usuario
                    + " (" + conteudo.length + " bytes, SHA-256 " + Protocolo.resumoCurto(hash)
                    + ").");
            Protocolo.enviarArquivo(saida,
                    Protocolo.ARQUIVO + " " + sessao.versao + " " + hash, conteudo);
        }
    }

    private static void tratarStatus(DataOutputStream saida) throws IOException {
        synchronized (TRAVA) {
            saida.writeUTF(Protocolo.OK + " versao_replicada=v" + versaoAtual
                    + " hash=" + (hashVersaoAtual.isEmpty() ? "-" : Protocolo.resumoCurto(hashVersaoAtual))
                    + " atualizacoes_pendentes=" + atualizacoesPendentes
                    + " sessoes_ativas=" + SESSOES.size());
            saida.flush();
        }
    }

    private static void tratarLogout(String[] p, DataOutputStream saida) throws IOException {
        if (p.length >= 2) {
            synchronized (TRAVA) {
                Sessao sessao = SESSOES.remove(p[1]);
                if (sessao != null) {
                    Protocolo.log("SERVIDOR", "Logout de " + sessao.usuario + " (sessao "
                            + p[1] + ").");
                    avisarReplicaFimDeSessao(p[1]);
                }
            }
        }
        saida.writeUTF(Protocolo.OK + " sessao encerrada");
        saida.flush();
    }

    /* ------------------------------------------------------------------ */
    /* Replicacao                                                          */
    /* ------------------------------------------------------------------ */

    /**
     * Empurra a versao congelada para a maquina de replica e espera o ACK.
     * Tambem registra na replica o token da sessao, para que a replica tambem
     * exija login e sirva exatamente a mesma versao.
     */
    private static boolean replicar(int versao, String hash, byte[] conteudo,
                                    String token, String usuario) {
        try (Socket socket = new Socket(hostReplica, portaReplica);
             DataOutputStream saida = new DataOutputStream(socket.getOutputStream());
             DataInputStream entrada = new DataInputStream(socket.getInputStream())) {

            socket.setSoTimeout(5000);
            Protocolo.log("REPLICACAO", "Enviando v" + versao + " para " + hostReplica + ":"
                    + portaReplica + " (" + conteudo.length + " bytes).");
            Protocolo.enviarArquivo(saida, Protocolo.REPLICAR + " " + versao + " " + hash, conteudo);

            String resposta = entrada.readUTF();
            if (!resposta.startsWith(Protocolo.ACK)) {
                Protocolo.log("REPLICACAO", "Replica respondeu: " + resposta);
                return false;
            }
            Protocolo.log("REPLICACAO", "ACK recebido: " + resposta);

            saida.writeUTF(Protocolo.SESSAO + " " + token + " " + usuario + " " + versao);
            saida.flush();
            String respostaSessao = entrada.readUTF();
            if (!respostaSessao.startsWith(Protocolo.ACK)) {
                Protocolo.log("REPLICACAO", "Replica recusou a sessao: " + respostaSessao);
                return false;
            }
            Protocolo.log("REPLICACAO", "Sessao " + token + " autorizada tambem na replica.");
            return true;

        } catch (IOException e) {
            Protocolo.log("REPLICACAO", "Falha ao replicar: " + e.getMessage());
            return false;
        }
    }

    private static void avisarReplicaFimDeSessao(String token) {
        try (Socket socket = new Socket(hostReplica, portaReplica);
             DataOutputStream saida = new DataOutputStream(socket.getOutputStream());
             DataInputStream entrada = new DataInputStream(socket.getInputStream())) {
            socket.setSoTimeout(3000);
            saida.writeUTF(Protocolo.ENCERRA + " " + token);
            saida.flush();
            entrada.readUTF();
        } catch (IOException e) {
            Protocolo.log("REPLICACAO", "Nao foi possivel avisar o fim da sessao: "
                    + e.getMessage());
        }
    }

    /* ------------------------------------------------------------------ */
    /* Arquivo .txt com a relacao de precos                                */
    /* ------------------------------------------------------------------ */
    private static byte[] montarArquivo(int versao) {
        String carimbo = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss").format(new Date());
        StringBuilder sb = new StringBuilder();
        sb.append("# RELACAO DE PRECOS - MERCADO DE ACOES\n");
        sb.append("# Versao: ").append(versao).append('\n');
        sb.append("# Congelada no login em: ").append(carimbo).append('\n');
        sb.append("# CODIGO;PRECO\n");
        for (Map.Entry<String, Double> acao : PRECOS.entrySet()) {
            sb.append(acao.getKey()).append(';')
              .append(String.format("R$ %.2f", acao.getValue()).replace('.', ','))
              .append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
}
