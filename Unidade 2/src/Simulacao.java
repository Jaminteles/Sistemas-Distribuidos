import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Seminario #02 - Tema 2.2: Exclusao Mutua - Algoritmo Token Ring.
 *
 * SIMULACAO EM UMA MAQUINA SO: sobe o Recurso e N Processos (cada um com o
 * seu proprio ServerSocket, conversando por TCP via localhost - exatamente o
 * mesmo codigo usado quando eles estao em maquinas diferentes).
 *
 * Uso: java Simulacao [n] [--tempo s] [--falhas] [--atrasar-ficha] [--sem-geracao] [--sem-exclusao]
 *   n                numero de processos no anel (padrao 4)
 *   --tempo s        encerra sozinho depois de s segundos e mostra o resumo
 *                    (sem isso, roda ate digitar q)
 *   --falhas         aos 20 s derruba P2 (queda de processo);
 *                    aos 35 s faz P1 perder o token (perda de token)
 *   --atrasar-ficha  aos 20 s o token que P1 passar fica PRESO na rede e so chega
 *                    depois de P0 ja ter criado outro: o token velho e descartado
 *   --sem-geracao    desliga o controle de geracao (com --atrasar-ficha: surgem 2 tokens)
 *   --sem-exclusao   SEM o algoritmo: cada processo usa o recurso quando quer
 *                    (mostra a condicao de corrida; padrao 20 s)
 *
 * Comandos no console:  <id> p   pede a regiao critica para o processo <id>
 *                       <id> l   faz o processo <id> perder o proximo token
 *                       <id> d   o proximo token que <id> passar fica preso na rede
 *                       <id> x   derruba o processo <id>
 *                       <id> s   status do processo <id>
 *                       a        liga/desliga o modo automatico de todos
 *                       q        encerra a simulacao e mostra o resumo
 */
public class Simulacao {

    public static void main(String[] args) throws Exception {
        int n = 4;
        int tempo = 0;
        boolean falhas = false;
        boolean atrasar = false;
        boolean semExclusao = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i].toLowerCase()) {
                case "--falhas": falhas = true; break;
                case "--atrasar-ficha": atrasar = true; break;
                case "--sem-geracao": Processo.usarGeracao = false; break;
                case "--sem-exclusao": semExclusao = true; break;
                case "--tempo": tempo = Integer.parseInt(args[++i]); break;
                default: n = Integer.parseInt(args[i]);
            }
        }
        if (n < 2) {
            System.out.println("Use pelo menos 2 processos.");
            return;
        }
        if (semExclusao && tempo == 0) {
            tempo = 20;
        }

        Recurso recurso = new Recurso(Protocolo.PORTA_RECURSO);
        Thread tRecurso = new Thread(recurso, "recurso");
        tRecurso.setDaemon(true);
        tRecurso.start();
        Protocolo.dormir(300);

        List<InetSocketAddress> anel = Protocolo.anel(Protocolo.anelLocal(n));
        InetSocketAddress endRecurso = Protocolo.endereco("localhost:" + Protocolo.PORTA_RECURSO);
        final List<Processo> processos = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Processo p = new Processo(i, anel, endRecurso, true);
            if (!semExclusao) {
                p.iniciar();
            }
            processos.add(p);
        }

        if (semExclusao) {
            Protocolo.log("SIM", "SEM EXCLUSAO MUTUA: " + n + " processos usam o recurso quando querem, sem token ("
                    + tempo + " s)");
            for (final Processo p : processos) {
                Thread t = new Thread(() -> {
                    Random r = new Random();
                    while (true) {
                        Protocolo.dormir(r.nextInt(1500));
                        p.usarRecursoSemToken();
                    }
                }, "livre-P" + p.getId());
                t.setDaemon(true);
                t.start();
            }
        } else {
            Protocolo.log("SIM", "Anel: P0 -> P1 -> ... -> P" + (n - 1) + " -> P0 | todos em modo automatico"
                    + (tempo > 0 ? " | " + tempo + " s" : ""));
            if (!Processo.usarGeracao) {
                Protocolo.log("SIM", "ATENCAO: controle de geracao DESLIGADO (--sem-geracao)");
            }
            iniciarRoteiro(processos, falhas, atrasar);
        }

        System.out.println("Comandos: '<id> p' pedir SC | '<id> l' perder token | '<id> d' atrasar token | "
                + "'<id> x' derrubar | '<id> s' status | 'a' automatico | 'q' sair");

        CountDownLatch fim = new CountDownLatch(1);
        iniciarConsole(processos, fim);
        if (tempo > 0) {
            fim.await(tempo, TimeUnit.SECONDS);
        } else {
            fim.await();
        }
        resumo(processos, recurso, semExclusao);
        System.exit(0);
    }

    /** Falhas programadas para a demonstracao (tempos contados a partir do inicio). */
    private static void iniciarRoteiro(final List<Processo> processos, final boolean falhas, final boolean atrasar) {
        if (!falhas && !atrasar) {
            return;
        }
        final int n = processos.size();
        Thread roteiro = new Thread(() -> {
            long t0 = System.currentTimeMillis();
            if (falhas) {
                esperarAte(t0, 20_000);
                int vitima = Math.min(2, n - 1);
                Protocolo.log("SIM", ">>>>>> ROTEIRO: derrubando P" + vitima + " (queda de processo) <<<<<<");
                processos.get(vitima).derrubar();
                esperarAte(t0, 35_000);
                Protocolo.log("SIM", ">>>>>> ROTEIRO: P1 vai perder o proximo token (perda de token) <<<<<<");
                processos.get(1).perderProximoToken();
            }
            if (atrasar) {
                esperarAte(t0, falhas ? 60_000 : 20_000);
                Protocolo.log("SIM", ">>>>>> ROTEIRO: o proximo token que P1 passar vai ficar PRESO na rede <<<<<<");
                processos.get(1).atrasarProximoToken();
            }
        }, "roteiro");
        roteiro.setDaemon(true);
        roteiro.start();
    }

    private static void esperarAte(long t0, long ms) {
        long falta = t0 + ms - System.currentTimeMillis();
        if (falta > 0) {
            Protocolo.dormir(falta);
        }
    }

    private static void iniciarConsole(final List<Processo> processos, final CountDownLatch fim) {
        Thread console = new Thread(() -> {
            BufferedReader teclado = new BufferedReader(new InputStreamReader(System.in));
            try {
                String linha;
                while ((linha = teclado.readLine()) != null) {
                    String[] p = linha.trim().toLowerCase().split("\\s+");
                    try {
                        if (p[0].equals("q")) {
                            fim.countDown();
                            return;
                        } else if (p[0].equals("a")) {
                            for (Processo pr : processos) {
                                pr.alternarAutomatico();
                            }
                        } else if (p.length == 2) {
                            Processo alvo = processos.get(Integer.parseInt(p[0]));
                            switch (p[1]) {
                                case "p": alvo.pedirRegiaoCritica(); break;
                                case "l": alvo.perderProximoToken(); break;
                                case "d": alvo.atrasarProximoToken(); break;
                                case "x": alvo.derrubar(); break;
                                case "s": alvo.status(); break;
                                default: System.out.println("Comando desconhecido");
                            }
                        } else if (!p[0].isEmpty()) {
                            System.out.println("Comandos: '<id> p' | '<id> l' | '<id> d' | '<id> x' | '<id> s' | 'a' | 'q'");
                        }
                    } catch (RuntimeException e) {
                        System.out.println("Comando invalido: " + e.getMessage());
                    }
                }
            } catch (IOException ignored) {
                // sem teclado: a simulacao segue ate o --tempo acabar
            }
        }, "console");
        console.setDaemon(true);
        console.start();
    }

    private static void resumo(List<Processo> processos, Recurso recurso, boolean semExclusao) {
        Protocolo.log("SIM", "========== RESUMO ==========");
        int entradas = 0;
        int tokens = 0;
        for (Processo p : processos) {
            if (semExclusao) {
                System.out.printf("   P%d: %2d entradas na regiao critica%n", p.getId(), p.getEntradas());
            } else {
                System.out.printf("   P%d: %2d entradas na regiao critica, recebeu o token %2d vezes%n",
                        p.getId(), p.getEntradas(), p.getTokensRecebidos());
            }
            entradas += p.getEntradas();
            tokens += p.getTokensRecebidos();
        }
        System.out.println("   Total de entradas na regiao critica: " + entradas);
        if (!semExclusao && entradas > 0) {
            System.out.printf("   Mensagens (passagens do token) por entrada: %.2f%n", (double) tokens / entradas);
        }
        int regenerados = processos.get(0).getTokensRegenerados();
        if (regenerados > 0) {
            System.out.println("   Tokens perdidos e regenerados pelo monitor (P0): " + regenerados);
        }
        System.out.println("   Recurso: " + recurso.resumo());
        System.out.println("   " + recurso.verificacao());
    }
}
