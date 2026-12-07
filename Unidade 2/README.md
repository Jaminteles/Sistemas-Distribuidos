# Seminário #02 — Tema 2.2
## Exclusão Mútua: Algoritmo Token Ring

Disciplina: Sistemas Distribuídos — Prof. Leonardo Barreto Campos
Dupla: Eduardo Berlink e Jamínteles Desus
Referência: TANENBAUM & STEEN, *Sistemas Distribuídos: princípios e paradigmas*, Cap. 06 (Sincronização), seção 6.3 — Exclusão mútua.
Linguagem: Java (TCP via `ServerSocket`/`Socket`, mensagens `writeUTF`).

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
| **Perda do token** | Difícil de detectar: o tempo entre duas passagens do token é **ilimitado**; ficar sem vê-lo não prova que ele sumiu (alguém pode estar usando a região crítica há tempo). | P0 é o **monitor**. Calculamos o **pior caso** de uma volta (todos usando a SC pelo tempo máximo + timeouts). Se P0 ficar mais que isso sem ver o token, gera um **token novo com geração maior**. Tokens de geração antiga que reapareçam são **descartados** — nunca há dois tokens válidos. |
| **Processo volta depois de cair** | — | Ele é reincluído sozinho: na volta seguinte o antecessor tenta de novo o sucessor imediato e recebe ACK. O token continua **o mesmo** (mesma geração). |
| **P0 cai e volta** (o criador do token) | — | Ao subir, P0 manda `SONDA` aos outros. Se alguém já viu um token (`GERACAO g > 0`), P0 **não cria outro** — senão o anel teria dois tokens. Se P0 caiu segurando o token, o token sumiu com ele e o monitor gera a geração seguinte. |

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
   Pi ──ENTRAR / ESCREVER / SAIR──► Recurso (25000) ──► dados/recurso_compartilhado.txt
```

- `g` = **geração** do token (aumenta quando P0 regenera um token perdido).
- `v` = **volta** (aumenta toda vez que o token passa por P0) — mostra a ordem/justiça.
- O **Recurso** não participa do algoritmo, ele é o **fiscal**: conta quantos estão dentro da
  região crítica e escreveria `!!!!! VIOLACAO DA EXCLUSAO MUTUA` se fossem 2 ou mais. Com o Token
  Ring funcionando, **nunca aparece** — é a prova visual na apresentação.

### 6. Arquivos

| Arquivo | Papel |
|---|---|
| [src/Processo.java](src/Processo.java) | Um nó do anel: recebe/repassa o token, ACK, pula processo morto, região crítica, monitor de perda (P0), console interativo |
| [src/Recurso.java](src/Recurso.java) | Recurso compartilhado + fiscal de violações; grava `dados/recurso_compartilhado.txt` |
| [src/Simulacao.java](src/Simulacao.java) | Sobe o Recurso e N processos numa máquina só (para o vídeo); roteiro opcional de falhas |
| [src/Protocolo.java](src/Protocolo.java) | Portas, mensagens, tempos, log |
| [COMANDOS.md](COMANDOS.md) | Cola com os comandos na ordem para a apresentação |

### 7. Protocolo (TCP, uma linha `writeUTF` por mensagem)

| De → Para | Mensagem | Significado |
|---|---|---|
| Pi → sucessor | `TOKEN <geracao> <volta>` | Entrega do token |
| sucessor → Pi | `ACK` | "Recebi" — sem isso Pi considera o sucessor morto |
| P0 → outros | `SONDA` | P0 iniciando: "já existe token?" |
| outros → P0 | `GERACAO <g>` | Maior geração de token já vista (0 = nenhuma) |
| Pi → Recurso | `ENTRAR <id>` | Começou a usar o recurso |
| Pi → Recurso | `ESCREVER <id> <texto>` | Escreve uma linha no arquivo compartilhado |
| Pi → Recurso | `SAIR <id>` | Liberou o recurso |
| Recurso → Pi | `OK` | Confirmação |

Tempos (em `Protocolo.java`): `TIMEOUT_ACK` = 2 s, `PASSO_TOKEN` = 0,8 s (atraso proposital para
dar para acompanhar no terminal), região crítica entre 1,5 s e 3 s.
Limite de perda do token = `n × (SC_MAX + PASSO_TOKEN) + 2 × TIMEOUT_ACK + 2 s` (≈ 21 s com 4 processos).

### 8. Como rodar

Compilar (de dentro de `Unidade 2`):

```
javac --release 17 -encoding UTF-8 -d bin src/*.java
```

**Modo 1 — tudo numa máquina (recomendado para o vídeo):**

```
java -cp bin Simulacao 4 --falhas
```

Com `--falhas`: aos 25 s P2 é derrubado (queda de processo) e aos 45 s P1 perde o token (perda
de token). Comandos durante a execução: `2 p` (P2 pede a SC), `1 l` (P1 perde o próximo token),
`3 x` (derruba P3), `0 s` (status de P0), `a` (liga/desliga automático), `q` (sair).

**Modo 2 — um terminal (ou uma máquina) por processo:** ver [COMANDOS.md](COMANDOS.md).

### 9. Resultado de um teste real (4 processos, `--falhas`, 85 s)

```
[P0] *** Criei o TOKEN (geracao 1) ***
[P0] ======> ENTRANDO na regiao critica (1692 ms)
[RECURSO] >>> P0 ENTROU na regiao critica (dentro=1, acessos=1, violacoes=0)
[P0] Token -> P1 (ACK recebido)
...
[SIM] >>>>>> ROTEIRO: derrubando P2 (queda de processo) <<<<<<
[P1] P2 NAO respondeu (sem ACK). Considerando-o fora do anel e pulando...
[P1] Token -> P3 (ACK recebido)
...
[P1] XXX TOKEN PERDIDO (simulado): recebi e NAO vou repassar XXX
[P0] !!! 21 s sem ver o token (limite 21 s): TOKEN PERDIDO. Gerando token novo, geracao 2 !!!
[P0] Recebi o TOKEN (geracao 2, volta 1)
...
[SIM] Fim. Recurso: acessos=20, violacoes=0
```
