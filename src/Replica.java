import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

/**
 * Seminario #01 - Tema 12: Consistencia continua em termos do login do usuario.
 *
 * MAQUINA DE REPLICA.
 *
 * Nao gera dados: apenas guarda as versoes que o servidor empurra no instante
 * do login e as devolve ao cliente. As duas regras que impedem o cliente de
 * baixar uma versao inconsistente daqui sao:
 *
 *  1. So atende DOWNLOAD de um token de sessao que o servidor registrou aqui
 *     (ou seja, sem login no servidor nao ha leitura na replica);
 *  2. So entrega a versao exata presa aquela sessao, conferindo o SHA-256
 *     recebido do servidor antes de responder.
 *
 * Uso: java Replica [porta]
 */
public class Replica {

    private static int porta = Protocolo.PORTA_REPLICA;

    /** Versoes ja replicadas: versao -> conteudo do arquivo. */
    private static final Map<Integer, byte[]> COPIAS = new HashMap<>();
    /** Assinatura informada pelo servidor: versao -> SHA-256. */
    private static final Map<Integer, String> ASSINATURAS = new HashMap<>();
    /** Sessoes autorizadas pelo servidor: token -> versao. */
    private static final Map<String, Integer> SESSOES = new HashMap<>();

    private static int versaoAtual = 0;

    private static final Path PASTA = Paths.get("dados", "replica");
    private static final Object TRAVA = new Object();

    public static void main(String[] args) throws Exception {
        if (args.length >= 1) porta = Integer.parseInt(args[0]);

        Files.createDirectories(PASTA);

        Protocolo.log("REPLICA", "Tema 12 - maquina de replica no ar");
        Protocolo.log("REPLICA", "Escutando na porta " + porta);
        Protocolo.log("REPLICA", "Aguardando a replicacao disparada pelo login do cliente...");

        try (ServerSocket socketServidor = new ServerSocket(porta)) {
            while (true) {
                Socket conexao = socketServidor.accept();
                new Thread(() -> atender(conexao), "conexao").start();
            }
        }
    }

    private static void atender(Socket conexao) {
        String par = conexao.getInetAddress().getHostAddress() + ":" + conexao.getPort();
        try (Socket c = conexao;
             DataInputStream entrada = new DataInputStream(c.getInputStream());
             DataOutputStream saida = new DataOutputStream(c.getOutputStream())) {

            while (true) {
                String linha;
                try {
                    linha = entrada.readUTF();
                } catch (IOException fim) {
                    break;
                }
                String[] p = linha.trim().split("\\s+");
                String comando = p[0].toUpperCase();

                switch (comando) {
                    case Protocolo.REPLICAR:
                        tratarReplicar(p, entrada, saida, par);
                        break;
                    case Protocolo.SESSAO:
                        tratarSessao(p, saida);
                        break;
                    case Protocolo.ENCERRA:
                        tratarEncerra(p, saida);
                        break;
                    case Protocolo.DOWNLOAD:
                        tratarDownload(p, saida, par);
                        break;
                    case Protocolo.STATUS:
                        tratarStatus(saida);
                        break;
                    case Protocolo.PING:
                        saida.writeUTF(Protocolo.OK + " replica ativa");
                        saida.flush();
                        break;
                    default:
                        saida.writeUTF(Protocolo.ERRO + " comando desconhecido: " + comando);
                        saida.flush();
                }
            }
        } catch (IOException e) {
            Protocolo.log("REPLICA", "Erro na conexao com " + par + ": " + e.getMessage());
        }
    }

    /** REPLICAR versao hash + arquivo (vem do servidor, logo apos o login). */
    private static void tratarReplicar(String[] p, DataInputStream entrada,
                                       DataOutputStream saida, String par) throws IOException {
        int versao = Integer.parseInt(p[1]);
        String hashInformado = p[2];
        byte[] conteudo = Protocolo.receberArquivo(entrada);
        String hashCalculado = Protocolo.sha256(conteudo);

        if (!hashCalculado.equals(hashInformado)) {
            // Copia corrompida no caminho: recusar e melhor do que guardar lixo.
            Protocolo.log("REPLICA", "v" + versao + " RECUSADA: SHA-256 nao confere.");
            saida.writeUTF(Protocolo.ERRO + " hash divergente, replicacao recusada");
            saida.flush();
            return;
        }

        synchronized (TRAVA) {
            COPIAS.put(versao, conteudo);
            ASSINATURAS.put(versao, hashCalculado);
            versaoAtual = Math.max(versaoAtual, versao);
            Files.write(PASTA.resolve("acoes_v" + versao + ".txt"), conteudo);
        }

        Protocolo.log("REPLICA", "v" + versao + " recebida de " + par + " ("
                + conteudo.length + " bytes, SHA-256 " + Protocolo.resumoCurto(hashCalculado)
                + "). Copia gravada e conferida.");
        saida.writeUTF(Protocolo.ACK + " " + versao + " " + hashCalculado);
        saida.flush();
    }

    /** SESSAO token usuario versao (o servidor autoriza o cliente a ler aqui). */
    private static void tratarSessao(String[] p, DataOutputStream saida) throws IOException {
        String token = p[1];
        String usuario = p[2];
        int versao = Integer.parseInt(p[3]);

        synchronized (TRAVA) {
            if (!COPIAS.containsKey(versao)) {
                saida.writeUTF(Protocolo.ERRO + " versao v" + versao + " ainda nao replicada");
                saida.flush();
                return;
            }
            SESSOES.put(token, versao);
        }
        Protocolo.log("REPLICA", "Sessao " + token + " (" + usuario + ") autorizada a ler v"
                + versao + ".");
        saida.writeUTF(Protocolo.ACK + " sessao registrada");
        saida.flush();
    }

    private static void tratarEncerra(String[] p, DataOutputStream saida) throws IOException {
        synchronized (TRAVA) {
            if (SESSOES.remove(p[1]) != null) {
                Protocolo.log("REPLICA", "Sessao " + p[1] + " encerrada.");
            }
        }
        saida.writeUTF(Protocolo.ACK + " sessao encerrada");
        saida.flush();
    }

    /** DOWNLOAD token versao (vem do cliente). */
    private static void tratarDownload(String[] p, DataOutputStream saida, String par)
            throws IOException {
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
            Integer versaoDaSessao = SESSOES.get(token);
            if (versaoDaSessao == null) {
                Protocolo.log("REPLICA", "Download RECUSADO para " + par
                        + ": sessao nao autorizada pelo servidor (sem login).");
                saida.writeUTF(Protocolo.ERRO + " sessao nao autorizada: faca login no servidor");
                saida.flush();
                return;
            }
            if (versaoDaSessao != versaoPedida) {
                Protocolo.log("REPLICA", "Download RECUSADO: sessao presa a v" + versaoDaSessao
                        + ", cliente pediu v" + versaoPedida + ".");
                saida.writeUTF(Protocolo.ERRO + " versao fora da sessao: esta sessao so pode ler v"
                        + versaoDaSessao);
                saida.flush();
                return;
            }
            byte[] conteudo = COPIAS.get(versaoDaSessao);
            if (conteudo == null) {
                // Cinto de seguranca: nunca servir algo que nao foi replicado.
                Protocolo.log("REPLICA", "Download RECUSADO: v" + versaoDaSessao
                        + " nao existe nesta maquina.");
                saida.writeUTF(Protocolo.ERRO + " copia inexistente nesta replica");
                saida.flush();
                return;
            }
            String hash = ASSINATURAS.get(versaoDaSessao);
            Protocolo.log("REPLICA", "Enviando v" + versaoDaSessao + " para " + par + " ("
                    + conteudo.length + " bytes, SHA-256 " + Protocolo.resumoCurto(hash) + ").");
            Protocolo.enviarArquivo(saida,
                    Protocolo.ARQUIVO + " " + versaoDaSessao + " " + hash, conteudo);
        }
    }

    private static void tratarStatus(DataOutputStream saida) throws IOException {
        synchronized (TRAVA) {
            String hash = ASSINATURAS.get(versaoAtual);
            saida.writeUTF(Protocolo.OK + " versao_local=v" + versaoAtual
                    + " hash=" + (hash == null ? "-" : Protocolo.resumoCurto(hash))
                    + " copias_armazenadas=" + COPIAS.size()
                    + " sessoes_autorizadas=" + SESSOES.size());
            saida.flush();
        }
    }
}
