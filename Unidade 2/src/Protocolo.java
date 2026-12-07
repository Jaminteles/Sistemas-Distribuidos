import java.net.InetSocketAddress;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Seminario #02 - Tema 2.2: Exclusao Mutua - Algoritmo Token Ring.
 *
 * Constantes e utilitarios compartilhados por Processo, Recurso e Simulacao.
 *
 * Todas as mensagens trafegam por TCP como uma unica linha de texto
 * (DataOutputStream.writeUTF / DataInputStream.readUTF).
 *
 *   Processo -> Processo (sucessor no anel)
 *     TOKEN <geracao> <volta>    entrega o token ao sucessor
 *     ACK                        sucessor confirma que recebeu o token
 *
 *   P0 -> demais processos (quando P0 inicia ou reinicia)
 *     SONDA                      "ja existe token no anel?"
 *     GERACAO <g>                resposta: maior geracao de token que ja vi (0 = nenhum)
 *
 *   Processo -> Recurso (dentro da regiao critica)
 *     ENTRAR <id>                processo comeca a usar o recurso
 *     ESCREVER <id> <texto>      processo escreve no arquivo compartilhado
 *     SAIR <id>                  processo libera o recurso
 *   Recurso -> Processo
 *     OK
 */
public final class Protocolo {

    private Protocolo() {
    }

    /* ------------------------------------------------------------------ */
    /* Portas padrao                                                       */
    /* ------------------------------------------------------------------ */
    public static final int PORTA_RECURSO = 25000;
    /** P0 escuta em 25001, P1 em 25002, P2 em 25003 ... */
    public static final int PORTA_BASE_PROCESSOS = 25001;

    /* ------------------------------------------------------------------ */
    /* Mensagens                                                           */
    /* ------------------------------------------------------------------ */
    public static final String TOKEN = "TOKEN";
    public static final String ACK = "ACK";
    public static final String ENTRAR = "ENTRAR";
    public static final String ESCREVER = "ESCREVER";
    public static final String SAIR = "SAIR";
    public static final String OK = "OK";
    /** P0 ao (re)iniciar pergunta aos outros: "ja existe token no anel?" */
    public static final String SONDA = "SONDA";
    public static final String GERACAO = "GERACAO";

    /* ------------------------------------------------------------------ */
    /* Tempos (ms)                                                         */
    /* ------------------------------------------------------------------ */
    /** Quanto tempo o processo espera o ACK do sucessor antes de pula-lo. */
    public static final int TIMEOUT_ACK = 2000;
    /** Atraso proposital entre receber e repassar o token (para dar para ver no terminal). */
    public static final int PASSO_TOKEN = 800;
    /** Tempo minimo e maximo de uso da regiao critica. */
    public static final int SC_MIN = 1500;
    public static final int SC_MAX = 3000;

    /* ------------------------------------------------------------------ */
    /* Utilitarios                                                         */
    /* ------------------------------------------------------------------ */

    /** "host:porta" -> InetSocketAddress (sem resolver DNS agora). */
    public static InetSocketAddress endereco(String hostPorta) {
        String s = hostPorta.trim();
        int i = s.lastIndexOf(':');
        if (i < 0) {
            throw new IllegalArgumentException("Endereco invalido (use host:porta): " + s);
        }
        return InetSocketAddress.createUnresolved(s.substring(0, i), Integer.parseInt(s.substring(i + 1)));
    }

    /** "h1:p1,h2:p2,h3:p3" -> lista ordenada = ordem do anel logico. */
    public static List<InetSocketAddress> anel(String lista) {
        List<InetSocketAddress> anel = new ArrayList<>();
        for (String parte : lista.split(",")) {
            if (!parte.isBlank()) {
                anel.add(endereco(parte));
            }
        }
        return anel;
    }

    /** Anel padrao todo em localhost: P0=25001, P1=25002, ... */
    public static String anelLocal(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("localhost:").append(PORTA_BASE_PROCESSOS + i);
        }
        return sb.toString();
    }

    public static String agora() {
        return new SimpleDateFormat("HH:mm:ss.SSS").format(new Date());
    }

    public static synchronized void log(String origem, String mensagem) {
        System.out.println("[" + agora() + "][" + origem + "] " + mensagem);
    }

    public static void dormir(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
