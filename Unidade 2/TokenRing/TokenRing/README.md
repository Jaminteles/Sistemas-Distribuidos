# Algoritmo Token Ring – Exclusão Mútua (Java)

Implementação do algoritmo da seção 6.3.5 de *Sistemas Distribuídos* (Tanenbaum & Van Steen).

Os processos formam um **anel lógico**. Uma **ficha (token)** circula de P(k) para P(k+1 mod n)
por mensagens TCP ponto a ponto. Só quem está com a ficha pode usar o recurso compartilhado.

## Arquivos

| Arquivo | Papel |
|---|---|
| `src/Processo.java` | Um nó do anel: escuta em uma porta, recebe a ficha, usa o recurso (ou não) e repassa. Confirma o recebimento com `ACK` e pula sucessores que caíram. |
| `src/RecursoCompartilhado.java` | Contador em arquivo (`ler → trabalhar → gravar +1`). Detecta violação da exclusão mútua. |
| `src/TokenRing.java` | Inicia o anel inteiro, simula falhas e imprime o resumo. |
| `src/Log.java` | Saída com horário e recuo por processo. |

## Compilar (Java 8 ou superior)

```
javac -encoding UTF-8 -d bin src/*.java
```

## Executar

```
java -cp bin TokenRing                    # 5 processos, 30 s
java -cp bin TokenRing 6 --tempo 40       # 6 processos, 40 s
java -cp bin TokenRing 5 --falha 3        # P3 cai no meio; o anel pula P3
java -cp bin TokenRing 5 --sem-exclusao   # SEM o algoritmo: mostra a condição de corrida
java -cp bin TokenRing 5 --perder-ficha   # a ficha se perde na rede
java -cp bin TokenRing 5 --atrasar-ficha  # a ficha chega atrasada, depois da regeneração: é descartada
java -cp bin TokenRing 5 --atrasar-ficha --sem-geracao   # mesmo caso sem o controle: surgem 2 fichas
```

Durante a execução, digite no terminal (e Enter):

* `p` – a próxima passagem da ficha se perde na rede;
* `a` – a próxima passagem fica presa na rede e só chega depois que o monitor criou a ficha nova;
* `f 3` – derruba o processo P3.

## Perda da ficha

O P0 é o **monitor**. O pior caso de uma volta no anel é
`n × (400 + 800 + 200) ms + 2 s` (7,6 s com 4 processos). Se a ficha não passar pelo P0
nesse tempo, ele a considera perdida e cria uma nova com **geração + 1**.
Para nunca existirem duas fichas válidas:

1. antes de soltar a ficha nova, o monitor avisa todos (`GERACAO g`) e espera o `ACK` de cada um;
2. quem receber uma ficha de geração menor que a que conhece a descarta;
3. quem estiver com uma ficha que ficou velha não a repassa.
Se o dono da ficha morreu dentro da região crítica, o monitor também libera o recurso.

No modo um processo por terminal, dá para simular de duas formas: digite `p` no terminal de
um processo, ou feche (Ctrl+C) o terminal do processo que está com a ficha.
Limitação: se o próprio P0 cair, ninguém regenera a ficha (isso exigiria uma eleição, seção 6.5).

Um processo por terminal (mais "distribuído"; inicie o P0 por último, pois ele cria a ficha):

```
java -cp bin Processo 1 3
java -cp bin Processo 2 3
java -cp bin Processo 0 3
```

Portas usadas: 5000 + id (5000, 5001, ...). Para rodar em máquinas diferentes, troque
`HOST` em `Processo.java` por uma tabela de IPs.

## Como provar que funciona

Ao final, o programa compara o **total de acessos** com o **valor final do contador**:

* com Token Ring: valores iguais e 0 violações;
* com `--sem-exclusao`: o contador fica menor (incrementos perdidos) e aparecem violações.

O arquivo `recurso_log.txt` mostra cada acesso (`P2 leu 4 e gravou 5`).
