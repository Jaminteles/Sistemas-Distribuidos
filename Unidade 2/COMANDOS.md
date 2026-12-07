# COLA — Tema 2.2 Token Ring — comandos na ordem

Portas: **RECURSO = 25000** | **P0 = 25001** | **P1 = 25002** | **P2 = 25003** | **P3 = 25004**
Tudo é rodado de dentro da pasta `Unidade 2`. A pasta `bin` já vai compilada para **Java 8**.

---

## PARTE 0 — Compilar (só se mexeu no código)

```
javac -encoding UTF-8 -d bin src/Processo.java src/Protocolo.java src/Recurso.java src/Simulacao.java
```

---

## PARTE 1 — Demonstração numa máquina só (vídeo), na ordem

### 1) Sem o algoritmo: o problema existe (15 s)

```
java -cp bin Simulacao 4 --sem-exclusao --tempo 15
```

Cada processo usa o recurso quando quer, sem token. Mostrar:
- `!!!!! VIOLACAO DA EXCLUSAO MUTUA` no RECURSO;
- `!!!!! INCREMENTO PERDIDO: P2 leu 7, mas outro processo ja tinha gravado 8`;
- no resumo: `FALHOU: N incremento(s) perdido(s)` — o contador ficou menor que o número de gravações.

### 2) Com Token Ring + queda de processo + perda do token (65 s)

```
java -cp bin Simulacao 4 --falhas --tempo 65
```

| Momento | O que mostrar |
|---|---|
| 0–3 s | Os 4 processos sobem, cada um mostra seu sucessor. P0 cria o token |
| 3–20 s | Token girando P0→P1→P2→P3→P0 (o log tem recuo por processo). Quem entra na SC aparece no RECURSO com `dentro=1` |
| 20 s | `ROTEIRO: derrubando P2` → P1: `P2 NAO respondeu (sem ACK) ... pulando` → `Token -> P3` |
| 35 s | `P1 vai perder o proximo token` → `XXX TOKEN PERDIDO` → o anel para |
| ~15 s depois | P0: `TOKEN PERDIDO` → `Avisei a nova geracao 2 a: P1 P3` → `Gerando token novo, geracao 2` → anel volta sem P2 |
| 65 s | RESUMO: entradas por processo, mensagens por entrada, `OK: contador final = numero de gravacoes e 0 violacoes` |

### 3) Token atrasado (não perdido): o velho é descartado (50 s)

```
java -cp bin Simulacao 4 --atrasar-ficha --tempo 50
```

| Momento | O que mostrar |
|---|---|
| 20 s | `Token para P2 ficou PRESO na rede (atraso simulado de 19 s)` |
| ~15 s depois | P0 acha que perdeu, avisa todos (`NOVA_GERACAO`) e cria a geração 2 |
| ~19 s depois | `A mensagem ATRASADA (token geracao 1) finalmente chegou em P2` → P2: `Token ANTIGO ... DESCARTADO` |
| 50 s | RESUMO com `OK` e 0 violações: nunca existiram dois tokens válidos |

### 4) O mesmo caso SEM o controle de geração: surgem dois tokens (50 s)

```
java -cp bin Simulacao 4 --atrasar-ficha --sem-geracao --tempo 50
```

O token atrasado é aceito → dois tokens no anel → aparecem `VIOLACAO` e `INCREMENTO PERDIDO`,
e o resumo termina com `FALHOU`. É o contraexemplo: mostra por que a geração é necessária.

Mostrar o arquivo compartilhado no final (`P2 leu 4 e gravou 5`, uma linha por acesso):

```
type dados\recurso_compartilhado.txt
```

Comandos durante a execução (Simulacao): `2 p` (P2 pede a SC), `1 l` (P1 perde o próximo token),
`1 d` (o próximo token que P1 passar fica preso na rede), `3 x` (derruba P3), `0 s` (status de P0),
`a` (liga/desliga o automático de todos), `q` (encerra e mostra o resumo).

---

## PARTE 2 — Um terminal por processo (apresentação ao vivo)

Abra **4 terminais** (Recurso + 3 processos). A lista do anel tem que ser **igual** em todos.

### Terminal 1 — RECURSO (sempre primeiro)

```
java -cp bin Recurso 25000
```

(`s` + Enter no Recurso mostra o resumo e a verificação do contador.)

### Terminais 2, 3, 4 — processos (P0 por último: ele cria o token 3 s depois de subir)

```
java -cp bin Processo 1 localhost:25001,localhost:25002,localhost:25003 localhost:25000
```

```
java -cp bin Processo 2 localhost:25001,localhost:25002,localhost:25003 localhost:25000
```

```
java -cp bin Processo 0 localhost:25001,localhost:25002,localhost:25003 localhost:25000
```

Acrescente `--auto` no fim para o processo pedir a SC sozinho.

Comandos em cada processo:

| Tecla | Efeito |
|---|---|
| `p` + Enter | Pede a região crítica — entra quando o token chegar |
| `a` + Enter | Liga/desliga pedidos automáticos |
| `l` + Enter | Perde o próximo token que chegar (simula perda) |
| `d` + Enter | O próximo token que este processo passar fica preso na rede e chega atrasado |
| `s` + Enter | Status (com/sem token, geração, entradas, tokens recebidos) |
| `x` + Enter | Derruba o processo (simula queda) |

Roteiro: `p` em P1 e P2 ao mesmo tempo → mostrar que entram **um de cada vez, na ordem do anel**.
Depois `x` em P2 → P1 pula P2. Depois `l` em P1 → P0 regenera o token.

---

## PARTE 3 — Em máquinas diferentes

Troque `localhost` pelos IPs. Exemplo com Recurso + P0 na máquina A e P1, P2 na máquina B:

```
ipconfig
```

Firewall (PowerShell COMO ADMINISTRADOR, nas duas máquinas):

```
New-NetFirewallRule -DisplayName "SD Token Ring" -Direction Inbound -Protocol TCP -LocalPort 25000-25010 -Action Allow -Profile Any
```

Máquina A:

```
java -cp bin Recurso 25000
```

```
java -cp bin Processo 0 IP_A:25001,IP_B:25002,IP_B:25003 IP_A:25000
```

Máquina B (dois terminais):

```
java -cp bin Processo 1 IP_A:25001,IP_B:25002,IP_B:25003 IP_A:25000
```

```
java -cp bin Processo 2 IP_A:25001,IP_B:25002,IP_B:25003 IP_A:25000
```

Testar conexão: `Test-NetConnection IP_DA_OUTRA -Port 25001`

**Se o professor tirar o cabo de rede:** deixe o Recurso e o P0 na máquina que **não** vai perder
o cabo. Quem está com o token não recebe ACK do outro lado e fica com ele, tentando de novo; se
passar de ~15 s, P0 gera a geração 2. Se o cabo sair com alguém de B dentro da região crítica, o
Recurso espera 7 s (`TIMEOUT_SC`) e libera a vaga — sem violação falsa. Ao voltar o cabo, o anel
volta a girar e o token velho é descartado.

---

## SE DER PROBLEMA

| Erro | Solução |
|---|---|
| `Address already in use` | Sobrou Java rodando: `taskkill /F /IM java.exe` |
| `recurso inacessivel` | O Recurso não está rodando ou o IP/porta está errado — o processo simula a SC localmente, mas sem o fiscal |
| Todos dizem `NAO respondeu` | Os outros processos ainda não subiram, ou firewall. P0 por último |
| `UnsupportedClassVersionError` | Recompile (Parte 0) com o Java da máquina |

---

## SE PERGUNTAREM

**"Como vocês garantem exclusão mútua?"**
Só existe um token e só quem o segura entra. O Recurso conta quem está dentro (nunca passou de 1)
e o contador final é igual ao número de gravações: nenhum incremento se perdeu.

**"Como provam que funciona?"**
Rodando sem o algoritmo (`--sem-exclusao`): aparecem violações e o contador fica menor que o
número de gravações. Com o Token Ring: 0 violações e contador = gravações.

**"E se dois processos pedirem ao mesmo tempo?"**
Não há disputa: cada um espera o token chegar. Entra primeiro quem está antes na ordem do anel a
partir da posição atual do token.

**"Tem inanição?"**
Não. O token passa por todos em ordem; quem pediu espera no máximo uma volta (n−1 passagens).
Um processo não pode reentrar com o mesmo token.

**"Quantas mensagens por entrada?"**
De 1 a ∞. Se todos querem, 1 mensagem por entrada. Se ninguém quer, o token gira para sempre
gastando mensagem sem ninguém entrar. O resumo final mostra a média medida.

**"Qual o atraso para entrar?"**
De 0 (o token acabou de chegar) a n−1 passagens (acabou de sair).

**"E se um processo cair?"**
Quem passa o token espera ACK por 2 s. Sem ACK, pula para o próximo do anel. Por isso todo processo
conhece o anel inteiro, não só o sucessor.

**"E se o token se perder?"**
É o problema mais difícil: não dá para saber se ele sumiu ou se alguém só está demorando na região
crítica. Como limitamos a SC a 2 s, calculamos o pior caso de uma volta (~15 s com 4 processos); se P0
passar disso sem ver o token, considera perdido.

**"E se o token não tinha se perdido, só atrasou? Não ficam dois?"**
Não. Antes de soltar o token novo, P0 avisa todos (`NOVA_GERACAO g`). Quem receber um token de
geração menor descarta; quem estiver segurando um que ficou velho não repassa. Mostramos isso com
`--atrasar-ficha`, e com `--sem-geracao` mostramos que, sem esse controle, surgem dois tokens.

**"E se P0 (o monitor) cair?"**
O anel continua funcionando (os outros pulam P0), mas ninguém mais regenera um token perdido. A
solução seria eleger um novo monitor — tema dos algoritmos de eleição (Valentão / Anel).

**"E se P0 cair e voltar? Ele não cria um segundo token?"**
Não. Ao subir, P0 pergunta aos outros (`SONDA`) se já viram algum token. Se viram, ele não cria.

**"E se o cabo de rede sair?"**
É uma partição: cada lado acha que o outro caiu. O anel se recupera quando o cabo volta, e o token
de geração antiga é descartado. Existe uma janela curta logo após religar em que o token velho
ainda não foi descartado — é a limitação apontada pelo livro: com a rede dividida, não dá para
distinguir token perdido de token do outro lado.

**"Por que TCP?"**
Precisamos da confirmação de entrega do token (ACK) e de não perder/duplicar a mensagem do token.

**"Token Ring x Centralizado x Distribuído?"**
Centralizado: 3 msgs, mas o coordenador é ponto único de falha. Distribuído (Ricart-Agrawala):
2(n−1) msgs e qualquer queda trava o algoritmo. Token Ring: sem coordenador, sem inanição, mas
gasta mensagens com o token girando à toa e tem o problema da perda do token.
