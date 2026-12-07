import java.util.Random;

/**
 * Inicia o anel inteiro em um só comando (cada processo é uma Thread com
 * seu próprio socket; a comunicação entre eles é só por mensagens TCP).
 *
 * Uso:
 *   java TokenRing                      -> 5 processos, 30 segundos
 *   java TokenRing 6 --tempo 40         -> 6 processos, 40 segundos
 *   java TokenRing 5 --falha 3          -> P3 cai no meio da execução
 *   java TokenRing 5 --perder-ficha     -> a ficha se perde na rede
 *   java TokenRing 5 --atrasar-ficha    -> a ficha chega atrasada, depois de já ter sido regenerada
 *   java TokenRing 5 --atrasar-ficha --sem-geracao
 *                                       -> mesmo caso SEM o controle de geração: surgem duas fichas
 *
 * Durante a execução também dá para digitar (e Enter):
 *   p       -> a próxima passagem da ficha se perde (o monitor P0 regenera)
 *   a       -> a próxima passagem fica presa na rede e chega DEPOIS da
 *              regeneração: mostra que a ficha antiga é descartada (nunca há duas)
 *   f 3     -> derruba o processo P3
 *   java TokenRing 5 --sem-exclusao     -> SEM o algoritmo (mostra a condição de corrida)
 */
public class TokenRing {

    public static void main(String[] args) throws Exception {
        int n = 5;
        int tempoSeg = 30;
        int falha = -1;
        boolean semExclusao = false;
        boolean perderFicha = false;
        boolean atrasarFicha = false;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--tempo":        tempoSeg = Integer.parseInt(args[++i]); break;
                case "--falha":        falha = Integer.parseInt(args[++i]); break;
                case "--sem-exclusao": semExclusao = true; break;
                case "--perder-ficha": perderFicha = true; break;
                case "--atrasar-ficha": atrasarFicha = true; break;
                case "--sem-geracao":  Processo.usarGeracao = false; break;
                default:               n = Integer.parseInt(args[i]);
            }
        }
        if (n < 2) { System.out.println("Use pelo menos 2 processos."); return; }
        if (falha == 0 || falha >= n) { System.out.println("--falha deve ser um id entre 1 e " + (n - 1)); return; }

        RecursoCompartilhado.inicializar();

        if (semExclusao) {
            rodarSemExclusao(n, tempoSeg);
            return;
        }

        Log.sistema("ALGORITMO TOKEN RING - " + n + " processos, " + tempoSeg + " s");
        StringBuilder anel = new StringBuilder();
        for (int i = 0; i < n; i++) anel.append("P").append(i).append(" -> ");
        Log.sistema("anel logico: " + anel + "P0");
        if (!Processo.usarGeracao) Log.sistema("ATENCAO: controle de geracao DESLIGADO (--sem-geracao)");
        Log.sistema("comandos: p = perder a ficha | a = atrasar a ficha | f <id> = derrubar processo  (+ Enter)");

        // 1) Todos os processos abrem seus sockets antes de a ficha existir
        Processo[] processos = new Processo[n];
        for (int i = 0; i < n; i++) processos[i] = new Processo(i, n);
        for (Processo p : processos) p.start();
        Processo.iniciarTeclado(processos);

        // 2) Na inicialização do anel, o processo 0 recebe a ficha
        processos[0].criarFicha();

        // 3) Deixa rodar. Se pedido: derruba um processo em 1/3 do tempo
        //    e/ou perde a ficha na metade do tempo.
        long inicio = System.currentTimeMillis();
        long fim = inicio + tempoSeg * 1000L;
        if (falha > 0) {
            Thread.sleep(tempoSeg * 1000L / 3);
            processos[falha].simularQueda();
        }
        if (perderFicha || atrasarFicha) {
            long ate = inicio + tempoSeg * 1000L / 3 - System.currentTimeMillis();
            if (ate > 0) Thread.sleep(ate);
            if (perderFicha) {
                Processo.perdaAgendada.set(true);
                Log.sistema("a proxima passagem da ficha vai se PERDER na rede");
            } else {
                Processo.atrasoAgendado.set(true);
                Log.sistema("a proxima passagem da ficha vai ficar PRESA na rede e chegar atrasada");
            }
        }
        long resta = fim - System.currentTimeMillis();
        if (resta > 0) Thread.sleep(resta);

        // 4) Encerra e mostra o resumo
        for (Processo p : processos) p.parar();
        for (Processo p : processos) p.join(3000);

        int totalAcessos = 0, totalFichas = 0;
        Log.sistema("RESUMO");
        for (Processo p : processos) {
            System.out.printf("   P%d: %2d acessos a regiao critica, recebeu a ficha %2d vezes%n",
                    p.getIdNoAnel(), p.getAcessos(), p.getFichasRecebidas());
            totalAcessos += p.getAcessos();
            totalFichas  += p.getFichasRecebidas();
        }
        imprimirVerificacao(totalAcessos);
        if (processos[0].getFichasRegeneradas() > 0) {
            System.out.println("   Fichas perdidas e regeneradas pelo monitor (P0): " + processos[0].getFichasRegeneradas());
        }
        if (totalAcessos > 0) {
            System.out.printf("   Mensagens (passagens da ficha) por entrada na RC: %.2f%n",
                    (double) totalFichas / totalAcessos);
        }
    }

    /** Mesmo recurso, mas cada processo entra quando quer: sem ficha, sem exclusão mútua. */
    private static void rodarSemExclusao(int n, int tempoSeg) throws Exception {
        Log.sistema("SEM EXCLUSAO MUTUA - " + n + " processos acessando livremente, " + tempoSeg + " s");
        final int[] acessos = new int[n];
        final boolean[] rodando = { true };
        Thread[] threads = new Thread[n];
        for (int i = 0; i < n; i++) {
            final int id = i;
            threads[i] = new Thread(() -> {
                Random r = new Random();
                while (rodando[0]) {
                    try {
                        Thread.sleep(r.nextInt(1500));
                        if (!rodando[0]) break;
                        Log.p(id, ">>> ENTROU na regiao critica");
                        int v = RecursoCompartilhado.usar(id, Processo.TEMPO_REGIAO_CRITICA_MS);
                        acessos[id]++;
                        Log.p(id, "<<< SAIU da regiao critica (contador = " + v + ")");
                    } catch (Exception e) { break; }
                }
            });
            threads[i].start();
        }
        Thread.sleep(tempoSeg * 1000L);
        rodando[0] = false;
        for (Thread t : threads) t.join();

        int total = 0;
        Log.sistema("RESUMO");
        for (int i = 0; i < n; i++) {
            System.out.printf("   P%d: %2d acessos a regiao critica%n", i, acessos[i]);
            total += acessos[i];
        }
        imprimirVerificacao(total);
    }

    private static void imprimirVerificacao(int totalAcessos) throws Exception {
        int contador = RecursoCompartilhado.lerContador();
        int violacoes = RecursoCompartilhado.violacoes.get();
        System.out.println("   Total de acessos: " + totalAcessos + "  |  Valor final do contador: " + contador
                + "  |  Violacoes detectadas: " + violacoes);
        if (contador == totalAcessos && violacoes == 0) {
            System.out.println("   OK: nenhum incremento perdido -> exclusao mutua garantida.");
        } else {
            System.out.println("   FALHOU: " + (totalAcessos - contador)
                    + " incremento(s) perdido(s) -> houve acesso simultaneo ao recurso.");
        }
    }
}
