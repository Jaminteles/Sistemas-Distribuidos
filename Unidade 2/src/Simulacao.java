import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * Seminario #02 - Tema 2.2: Exclusao Mutua - Algoritmo Token Ring.
 *
 * SIMULACAO EM UMA MAQUINA SO: sobe o Recurso e N Processos (cada um com o
 * seu proprio ServerSocket, conversando por TCP via localhost - exatamente o
 * mesmo codigo usado quando eles estao em maquinas diferentes).
 *
 * Uso: java Simulacao [n] [--falhas]
 *   n         numero de processos no anel (padrao 4)
 *   --falhas  roteiro automatico: aos 25 s derruba P2 (queda de processo);
 *             aos 45 s faz P1 perder o token (perda de token).
 *
 * Comandos no console:  <id> p   pede a regiao critica para o processo <id>
 *                       <id> l   faz o processo <id> perder o proximo token
 *                       <id> x   derruba o processo <id>
 *                       <id> s   status do processo <id>
 *                       a        liga/desliga o modo automatico de todos
 *                       q        encerra a simulacao
 */
public class Simulacao {

    public static void main(String[] args) throws Exception {
        int n = 4;
        boolean falhas = false;
        for (String a : args) {
            if ("--falhas".equalsIgnoreCase(a)) {
                falhas = true;
            } else {
                n = Integer.parseInt(a);
            }
        }
        if (n < 2) {
            System.out.println("Use pelo menos 2 processos.");
            return;
        }

        Recurso recurso = new Recurso(Protocolo.PORTA_RECURSO);
        Thread tRecurso = new Thread(recurso, "recurso");
        tRecurso.setDaemon(true);
        tRecurso.start();
        Protocolo.dormir(300);

        List<InetSocketAddress> anel = Protocolo.anel(Protocolo.anelLocal(n));
        InetSocketAddress endRecurso = Protocolo.endereco("localhost:" + Protocolo.PORTA_RECURSO);
        List<Processo> processos = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Processo p = new Processo(i, anel, endRecurso, true);
            p.iniciar();
            processos.add(p);
        }

        Protocolo.log("SIM", "Anel: P0 -> P1 -> ... -> P" + (n - 1) + " -> P0 | todos em modo automatico");
        System.out.println("Comandos: '<id> p' pedir SC | '<id> l' perder token | '<id> x' derrubar | "
                + "'<id> s' status | 'a' automatico | 'q' sair");

        if (falhas) {
            final int total = n;
            Thread roteiro = new Thread(() -> {
                Protocolo.dormir(25_000);
                int vitima = Math.min(2, total - 1);
                Protocolo.log("SIM", ">>>>>> ROTEIRO: derrubando P" + vitima + " (queda de processo) <<<<<<");
                processos.get(vitima).derrubar();
                Protocolo.dormir(20_000);
                Protocolo.log("SIM", ">>>>>> ROTEIRO: P1 vai perder o proximo token (perda de token) <<<<<<");
                processos.get(1).perderProximoToken();
            }, "roteiro");
            roteiro.setDaemon(true);
            roteiro.start();
        }

        BufferedReader teclado = new BufferedReader(new InputStreamReader(System.in));
        String linha;
        while ((linha = teclado.readLine()) != null) {
            String[] p = linha.trim().toLowerCase().split("\\s+");
            try {
                if (p[0].equals("q")) {
                    break;
                } else if (p[0].equals("a")) {
                    for (Processo pr : processos) {
                        pr.alternarAutomatico();
                    }
                } else if (p.length == 2) {
                    Processo alvo = processos.get(Integer.parseInt(p[0]));
                    switch (p[1]) {
                        case "p": alvo.pedirRegiaoCritica(); break;
                        case "l": alvo.perderProximoToken(); break;
                        case "x": alvo.derrubar(); break;
                        case "s": alvo.status(); break;
                        default: System.out.println("Comando desconhecido");
                    }
                } else if (!p[0].isEmpty()) {
                    System.out.println("Comandos: '<id> p' | '<id> l' | '<id> x' | '<id> s' | 'a' | 'q'");
                }
            } catch (RuntimeException e) {
                System.out.println("Comando invalido: " + e.getMessage());
            }
        }
        Protocolo.log("SIM", "Fim. Recurso: " + recurso.resumo());
        System.exit(0);
    }
}
