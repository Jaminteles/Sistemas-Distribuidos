import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Recurso compartilhado usado para demonstrar a exclusão mútua.
 *
 * O recurso é um CONTADOR guardado em arquivo. Cada acesso faz:
 *     ler o valor  ->  "trabalhar" um pouco  ->  gravar valor + 1
 *
 * Se dois processos entrarem ao mesmo tempo, os dois leem o mesmo valor
 * e um incremento se perde (condição de corrida). Portanto:
 *     contador final == total de acessos   =>  exclusão mútua respeitada
 *     contador final <  total de acessos   =>  houve acesso simultâneo
 *
 * Além disso, um arquivo "marcador" é criado na entrada e apagado na saída.
 * Se alguém tentar criá-lo enquanto ele já existe, é uma VIOLAÇÃO detectada
 * na hora (Files.createFile é atômico no sistema de arquivos).
 */
public class RecursoCompartilhado {

    private static final Path CONTADOR = Paths.get("recurso_contador.txt");
    private static final Path LOG      = Paths.get("recurso_log.txt");
    private static final Path MARCADOR = Paths.get("regiao_critica.ocupada");

    /** Violações detectadas (vale para processos dentro da mesma JVM). */
    public static final AtomicInteger violacoes = new AtomicInteger();

    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    /** Zera o contador e o log. Chamado uma vez, antes de a ficha ser criada. */
    public static void inicializar() throws IOException {
        Files.deleteIfExists(MARCADOR);
        Files.write(CONTADOR, "0".getBytes(StandardCharsets.UTF_8));
        Files.write(LOG, new byte[0]);
        violacoes.set(0);
    }

    /**
     * Usa o recurso: é exatamente o trecho que precisa de exclusão mútua.
     * @return o novo valor do contador
     */
    public static int usar(int idProcesso, long duracaoMs) throws IOException {
        boolean violou = false;
        try {
            Files.createFile(MARCADOR);                 // "tranca" de verificação
        } catch (FileAlreadyExistsException e) {
            violou = true;
            violacoes.incrementAndGet();
            Log.p(idProcesso, "!!! VIOLACAO: entrou na regiao critica enquanto outro processo estava nela !!!");
        }

        try {
            int valor = lerContador();
            dormir(duracaoMs);                          // simula o trabalho com o recurso
            int novo = valor + 1;
            Files.write(CONTADOR, String.valueOf(novo).getBytes(StandardCharsets.UTF_8));
            String linha = LocalTime.now().format(HORA) + "  P" + idProcesso
                         + "  leu " + valor + " e gravou " + novo + System.lineSeparator();
            Files.write(LOG, linha.getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return novo;
        } finally {
            if (!violou) Files.deleteIfExists(MARCADOR);
        }
    }

    /**
     * Chamado pelo monitor ao regenerar a ficha: se o processo que tinha a
     * ficha morreu dentro da região crítica, o marcador ficou "órfão".
     * Como a ficha estava perdida, ninguém está na região crítica agora.
     */
    public static boolean liberarMarcadorOrfao() {
        try { return Files.deleteIfExists(MARCADOR); } catch (IOException e) { return false; }
    }

    public static int lerContador() throws IOException {
        // Sem exclusão mútua, a leitura pode pegar o arquivo no meio de uma escrita.
        for (int tentativa = 0; tentativa < 20; tentativa++) {
            try {
                String s = new String(Files.readAllBytes(CONTADOR), StandardCharsets.UTF_8).trim();
                if (!s.isEmpty()) return Integer.parseInt(s);
            } catch (NumberFormatException | NoSuchFileException ignorada) { }
            dormir(5);
        }
        return 0;
    }

    private static void dormir(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
