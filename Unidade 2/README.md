# Seminário #02 — Tema 2.2
## Exclusão Mútua: Algoritmo Token Ring

Disciplina: Sistemas Distribuídos — Prof. Leonardo Barreto Campos
Dupla: Eduardo Berlink e Jamínteles Desus
Referência: TANENBAUM & STEEN, *Sistemas Distribuídos: princípios e paradigmas*, Cap. 06 (Sincronização), seção 6.3.5 — Algoritmo Token Ring.
Linguagem: Java 8+ (TCP via `ServerSocket`/`Socket`, mensagens `writeUTF`).

---

### 1. O problema

Vários processos de um sistema distribuído querem usar um **recurso compartilhado** (um arquivo,
uma impressora, um registro de banco). Se dois usarem ao mesmo tempo, o resultado se corrompe.
**Exclusão mútua** = garantir que, a cada instante, **no máximo um** processo está na
**região crítica** (o trecho de código que usa o recurso).

Não há memória compartilhada nem relógio global: a coordenação tem que ser feita só com **troca
de mensagens**.

### 2. O algoritmo Token Ring (como no livro)

1. Os processos são organizados num **anel lógico** (a ordem é de software, não precisa ter nada a
   ver com a rede física). Cada processo conhece a ordem do anel, logo sabe quem é seu **sucessor**.
2. Na inicialização, o processo **P0 cria o token** (uma mensagem especial).
3. O token circula: **P0 → P1 → … → Pn−1 → P0 → …**
4. Quem recebe o token:
   - **se quer** entrar na região crítica → entra, faz o trabalho, sai e **só então** repassa o token;
   - **se não quer** → repassa o token imediatamente.
5. Um processo **não pode** entrar uma segunda vez com o mesmo token: precisa passá-lo adiante.

Por que funciona:

| Propriedade | Motivo |
|---|---|
| **Exclusão mútua** | Só existe **um** token e só quem o segura entra na região crítica |
| **Sem inanição (starvation)** | O token roda em ordem fixa: todo processo que pediu entra em no máximo **uma volta** |
| **Sem deadlock** | Ninguém espera por ninguém; o token nunca para de girar |

### 3. Os problemas apontados pelo livro — e como tratamos

| Problema | O que o livro diz | Nossa implementação |
|---|---|---|
| **Queda de um processo** | Exigir que quem recebe o token confirme (ACK). Se não confirmar, está morto: removê-lo e passar o token ao próximo. Por isso **todos precisam conhecer o anel inteiro**. | `passarToken()` envia `TOKEN` e espera `ACK` por até 2 s. Sem ACK, o log mostra `P2 NAO respondeu ... pulando` e o token vai para P3. Se o processo voltar, ele é reincluído naturalmente na volta seguinte. |
| **Perda do token** | Difícil de detectar: o tempo entre duas passagens do token é **ilimitado**; ficar sem vê-lo não prova que ele sumiu (alguém pode estar usando a região crítica há tempo). | P0 é o **monitor**. Calculamos o **pior caso** de uma volta (todos usando a SC pelo tempo máximo + timeouts). Se P0 ficar mais que isso sem ver o token, cria um **token novo com geração maior**. |
| **Token que só atrasou** (e reaparece) | Consequência do item anterior: se o token não tinha sumido, regenerar cria **dois tokens**. | Antes de soltar o token novo, P0 **avisa todos** (`NOVA_GERACAO g`) e espera o ACK. Quem receber um token de geração menor o **descarta**; quem estiver segurando um que ficou velho **não o repassa**. Demonstrado com `--atrasar-ficha`; com `--sem-geracao` mostramos que, sem isso, surgem dois tokens e violações. |
| **Processo volta depois de cair** | — | É reincluído sozinho: na volta seguinte o antecessor tenta de novo o sucessor imediato e recebe ACK. O token continua **o mesmo** (mesma geração). |
| **P0 cai e volta** (o criador do token) | — | Ao subir, P0 manda `SONDA` aos outros. Se alguém já viu um token (`GERACAO g > 0`), P0 **não cria outro**. Se P0 caiu segurando o token, o monitor gera a geração seguinte. |
| **Rede cai no meio da região crítica** (ex.: cabo desconectado) | — | Recurso e processo esperam no máximo `TIMEOUT_SC` (7 s) por uma mensagem. Depois disso o Recurso considera que o processo caiu dentro da SC e libera a vaga — sem acusar violação falsa nos acessos seguintes. |

> Observação para a banca: a regeneração só é segura porque **limitamos** o tempo máximo de uso da
> região crítica (`SC_MAX`). Num sistema real, sem esse limite, a perda do token não pode ser
> detectada com certeza — exatamente o que o Tanenbaum aponta.

### 4. Comparação com os outros algoritmos (tabela do livro)

| Algoritmo | Mensagens por entrada/saída | Atraso antes da entrada (em nº de mensagens) | Problemas |
|---|---|---|---|
| Centralizado | 3 | 2 | Queda do coordenador |
| Descentralizado | 3mk (k = 1, 2, …) | 2m | Inanição, baixa eficiência |
| Distribuído | 2(n − 1) | 2(n − 1) | Queda de qualquer processo |
| **Token Ring** | **1 a ∞** | **0 a n − 1** | **Perda do token, queda de processo** |

- **1 a ∞ mensagens:** se todos querem entrar, cada passagem do token serve uma entrada (1 msg);
  se ninguém quer, o token gira para sempre gastando mensagens sem nenhuma entrada (∞).
  O resumo final da simulação mostra a média medida (mensagens por entrada).
- **0 a n−1 de atraso:** 0 se o token acabou de chegar em quem pediu; n−1 se ele acabou de sair
  (precisa dar a volta inteira).

### 5. Arquitetura da implementação

```
          TOKEN g v / ACK              TOKEN g v / ACK
   ┌──────► P0 (25001) ─────────────► P1 (25002) ──────┐
   │        (cria o token e                             │
   │         monitora perda)                            ▼
   P3 (25004) ◄──────────────────────────────── P2 (25003)
          TOKEN g v / ACK

   Quem está com o token e quer a região crítica:
   Pi ──ENTRAR / LER / GRAVAR / SAIR──► Recurso (25000) ──► dados/contador.txt
                                                         └─► dados/recurso_compartilhado.txt
```

- `g` = **geração** do token (aumenta quando P0 regenera um token perdido).
- `v` = **volta** (aumenta toda vez que o token passa por P0) — mostra a ordem/justiça.
- O **Recurso** é um **contador** em arquivo. Cada acesso faz **ler → trabalhar → gravar +1**. Se dois
  processos entrarem juntos, os dois leem o mesmo valor e um incremento se perde. Por isso, no fim:
  **contador = número de gravações ⇔ exclusão mútua respeitada**.
- O Recurso não participa do algoritmo, ele é o **fiscal**: conta quantos estão dentro e escreve
  `!!!!! VIOLACAO DA EXCLUSAO MUTUA` se forem 2 ou mais, e `INCREMENTO PERDIDO` quando alguém grava
  por cima de outro. Com o Token Ring funcionando, **nunca aparece**.

### 6. Arquivos

| Arquivo | Papel |
|---|---|
| [src/Processo.java](src/Processo.java) | Um nó do anel: recebe/repassa o token, ACK, pula processo morto, região crítica, monitor de perda e aviso de nova geração (P0), console interativo |
| [src/Recurso.java](src/Recurso.java) | Contador compartilhado + fiscal de violações e incrementos perdidos |
| [src/Simulacao.java](src/Simulacao.java) | Sobe o Recurso e N processos numa máquina só (para o vídeo); roteiros de falha; resumo final |
| [src/Protocolo.java](src/Protocolo.java) | Portas, mensagens, tempos, log (com recuo por processo) |
| [COMANDOS.md](COMANDOS.md) | Cola com os comandos na ordem da apresentação e respostas para a banca |
| [ROTEIRO_VIDEO.md](ROTEIRO_VIDEO.md) | Roteiro do vídeo, com falas e tempos |
| [QUEDA_DE_REDE.md](QUEDA_DE_REDE.md) | Tutorial para simular a queda de internet com duas máquinas |

### 7. Protocolo (TCP, uma linha `writeUTF` por mensagem)

| De → Para | Mensagem | Significado |
|---|---|---|
| Pi → sucessor | `TOKEN <geracao> <volta>` | Entrega do token |
| sucessor → Pi | `ACK` | "Recebi" — sem isso Pi considera o sucessor morto |
| P0 → outros | `SONDA` | P0 iniciando: "já existe token?" |
| outros → P0 | `GERACAO <g>` | Maior geração de token já vista (0 = nenhuma) |
| P0 → outros | `NOVA_GERACAO <g>` | Antes de regenerar: "a geração válida agora é g" (resposta `ACK`) |
| Pi → Recurso | `ENTRAR <id>` | Começou a usar o recurso |
| Pi → Recurso | `LER` | Lê o contador → `VALOR <v>` |
| Pi → Recurso | `GRAVAR <v>` | Grava o novo valor do contador |
| Pi → Recurso | `SAIR <id>` | Liberou o recurso |
| Recurso → Pi | `OK` | Confirmação |

Tempos (em `Protocolo.java`): `TIMEOUT_ACK` = 2 s, `PASSO_TOKEN` = 0,8 s (atraso proposital para
dar para acompanhar no terminal), região crítica entre 1 e 2 s, `TIMEOUT_SC` = 7 s.
Limite de perda do token = `n × (SC_MAX + PASSO_TOKEN) + 2 × TIMEOUT_ACK` (≈ 15 s com 4 processos).

### 8. Como rodar

A pasta `bin` já vai compilada para Java 8. Para recompilar (de dentro de `Unidade 2`):

```
javac -encoding UTF-8 -d bin src/Processo.java src/Protocolo.java src/Recurso.java src/Simulacao.java
```

**Modo 1 — tudo numa máquina (vídeo):**

```
java -cp bin Simulacao 4 --sem-exclusao --tempo 15                # sem o algoritmo: condição de corrida
java -cp bin Simulacao 4 --falhas --tempo 65                      # queda de P2 (20 s) e perda do token (35 s)
java -cp bin Simulacao 4 --atrasar-ficha --tempo 50               # token atrasado é descartado
java -cp bin Simulacao 4 --atrasar-ficha --sem-geracao --tempo 50 # sem o controle: dois tokens
```

Sem `--tempo`, roda até digitar `q`. Comandos durante a execução: `2 p` (P2 pede a SC),
`1 l` (P1 perde o próximo token), `1 d` (o próximo token que P1 passar fica preso na rede),
`3 x` (derruba P3), `0 s` (status de P0), `a` (liga/desliga automático), `q` (sair com resumo).

**Modo 2 — um terminal (ou uma máquina) por processo:** ver [COMANDOS.md](COMANDOS.md).

### 9. Resultados dos testes (4 processos)

| Execução | Resultado |
|---|---|
| `--sem-exclusao --tempo 15` | 27 violações; 28 gravações, mas o contador ficou em 8 → **FALHOU** (20 incrementos perdidos). É o problema que o algoritmo resolve. |
| `--falhas --tempo 65` | P2 cai e é pulado; P1 perde o token; P0 avisa a geração 2 a P1 e P3 e cria o token novo. **0 violações**, contador = 15 gravações. 2,94 mensagens por entrada. |
| `--atrasar-ficha --tempo 50` | O token velho chega 5 s depois da geração 2 e P2 o **descarta**. **0 violações**, contador = 14 gravações. |
| `--atrasar-ficha --sem-geracao --tempo 50` | O token velho é aceito: **dois tokens** no anel → 5 violações e 2 incrementos perdidos. É o contraexemplo esperado. |
| Um processo por JVM (Recurso + P0, P1, P2, sem teclado) | Funciona com stdin fechado. P0 derrubado e religado: a `SONDA` impediu um segundo token; como o token caiu junto com P0, o monitor criou a geração 2. |
| Cliente que entra na SC e para de responder (simula cabo desconectado) | Após 7 s o Recurso registra `ficou 7 s sem responder` e libera a vaga; os acessos seguintes não acusam violação. |

Trecho do log com `--atrasar-ficha`:

```
[P1] *** Token para P2 ficou PRESO na rede (atraso simulado de 19 s) ***
[P0] !!! 15 s sem ver o token (limite 15 s): TOKEN PERDIDO !!!
[P0] Avisei a nova geracao 2 a: P1 P2 P3
[P0] Gerando token novo, geracao 2
[P1] *** A mensagem ATRASADA (token geracao 1) finalmente chegou em P2 ***
[P2] !!! Token ANTIGO (geracao 1 < 2) DESCARTADO - continua existindo um token so
...
OK: contador final (14) = numero de gravacoes (14) e 0 violacoes -> exclusao mutua garantida
```
