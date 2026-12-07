import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** Saída padronizada: horário + processo + mensagem. */
public class Log {
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    public static synchronized void p(int id, String msg) {
        // recuo proporcional ao id: facilita ver no vídeo quem está falando
        StringBuilder recuo = new StringBuilder();
        for (int i = 0; i < id; i++) recuo.append("  ");
        System.out.println(LocalTime.now().format(HORA) + " " + recuo + "[P" + id + "] " + msg);
    }

    public static synchronized void sistema(String msg) {
        System.out.println(LocalTime.now().format(HORA) + " ===== " + msg);
    }
}
