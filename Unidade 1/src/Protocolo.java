import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Seminario #01 - Tema 12: Consistencia continua em termos do login do usuario.
 *
 * Constantes e utilitarios compartilhados por Servidor, Replica e Cliente.
 *
 * Todas as mensagens de controle trafegam como uma unica linha de texto
 * (DataOutputStream.writeUTF). Quando ha um arquivo no corpo da resposta, a
 * linha de controle e seguida de um int com o tamanho e dos bytes do arquivo.
 */
public final class Protocolo {

    private Protocolo() {
    }

    /* ------------------------------------------------------------------ */
    /* Portas padrao                                                       */
    /* ------------------------------------------------------------------ */
    public static final int PORTA_SERVIDOR = 24000;
    public static final int PORTA_REPLICA = 24001;

    /* ------------------------------------------------------------------ */
    /* Comandos Cliente -> Servidor / Cliente -> Replica                   */
    /* ------------------------------------------------------------------ */
    public static final String LOGIN = "LOGIN";        // LOGIN <usuario> <senha>
    public static final String DOWNLOAD = "DOWNLOAD";  // DOWNLOAD <token> <versao>
    public static final String STATUS = "STATUS";      // STATUS [<token>]
    public static final String LOGOUT = "LOGOUT";      // LOGOUT <token>

    /* ------------------------------------------------------------------ */
    /* Comandos Servidor -> Replica                                        */
    /* ------------------------------------------------------------------ */
    public static final String REPLICAR = "REPLICAR";  // REPLICAR <versao> <hash> + payload
    public static final String SESSAO = "SESSAO";      // SESSAO <token> <usuario> <versao>
    public static final String ENCERRA = "ENCERRA";    // ENCERRA <token>
    public static final String PING = "PING";

    /* ------------------------------------------------------------------ */
    /* Respostas                                                           */
    /* ------------------------------------------------------------------ */
    public static final String OK = "OK";
    public static final String ERRO = "ERRO";
    public static final String ARQUIVO = "ARQUIVO";    // ARQUIVO <versao> <hash> + payload
    public static final String ACK = "ACK";

    /* ------------------------------------------------------------------ */
    /* Utilitarios                                                         */
    /* ------------------------------------------------------------------ */

    /** Assinatura SHA-256 usada para provar que duas copias sao identicas. */
    public static String sha256(byte[] dados) {
        try {
            byte[] resumo = MessageDigest.getInstance("SHA-256").digest(dados);
            StringBuilder sb = new StringBuilder();
            for (byte b : resumo) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 indisponivel", e);
        }
    }

    /** Assinatura abreviada, para caber no log do terminal. */
    public static String resumoCurto(String hash) {
        return hash.substring(0, 12) + "...";
    }

    public static String agora() {
        return new SimpleDateFormat("HH:mm:ss").format(new Date());
    }

    public static void log(String origem, String mensagem) {
        System.out.println("[" + agora() + "][" + origem + "] " + mensagem);
    }

    /** Envia uma linha de controle seguida do arquivo. */
    public static void enviarArquivo(DataOutputStream saida, String linhaControle, byte[] arquivo)
            throws IOException {
        saida.writeUTF(linhaControle);
        saida.writeInt(arquivo.length);
        saida.write(arquivo);
        saida.flush();
    }

    /** Le o corpo (arquivo) que segue uma linha de controle. */
    public static byte[] receberArquivo(DataInputStream entrada) throws IOException {
        int tamanho = entrada.readInt();
        byte[] arquivo = new byte[tamanho];
        entrada.readFully(arquivo);
        return arquivo;
    }
}
