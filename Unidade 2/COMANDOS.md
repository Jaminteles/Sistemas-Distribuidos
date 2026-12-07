# COLA — Tema 2.2 Token Ring — comandos na ordem

Portas: **RECURSO = 25000** | **P0 = 25001** | **P1 = 25002** | **P2 = 25003** | **P3 = 25004**
Tudo é rodado de dentro da pasta `Unidade 2`.

---

## PARTE 0 — Compilar (só se mexeu no código; a pasta bin já vai pronta)

```
javac --release 17 -encoding UTF-8 -d bin src/*.java
```

---

## PARTE 1 — Demonstração rápida numa máquina só (vídeo)

```
java -cp bin Simulacao 4 --falhas
```

| Momento | O que mostrar |
|---|---|
| 0–3 s | Os 4 processos sobem, cada um mostra seu sucessor. P0 cria o token |
| 3–25 s | Token girando P0→P1→P2→P3→P0; a **volta** aumenta em P0. Quem entra na SC aparece no RECURSO com `dentro=1` |
| 25 s | `ROTEIRO: derrubando P2` → P1 mostra `P2 NAO respondeu (sem ACK) ... pulando` e passa direto para P3 |
| 45 s | `ROTEIRO: P1 vai perder o proximo token` → `XXX TOKEN PERDIDO` → o anel fica parado |
| ~21 s depois | P0: `TOKEN PERDIDO. Gerando token novo, geracao 2` → o anel volta a girar sem P2 |
| `q` | Resumo final: `violacoes=0` |

Durante a execução também dá para digitar: `3 p` (P3 pede a SC), `0 s` (status de P0),
`a` (desliga o automático de todos e pedir na mão com `<id> p`).

Mostre o arquivo compartilhado no final (linhas de cada processo nunca se misturam):

```
type dados\recurso_compartilhado.txt
```

---

## PARTE 2 — Um terminal por processo (apresentação ao vivo)

Abra **4 terminais** (Recurso + 3 processos). A lista do anel tem que ser **igual** em todos.

### Terminal 1 — RECURSO (sempre primeiro)

```
java -cp bin Recurso 25000
```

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

Comandos em cada processo:

| Tecla | Efeito |
|---|---|
| `p` + Enter | Pede a região crítica — entra quando o token chegar |
| `a` + Enter | Liga/desliga pedidos automáticos |
| `l` + Enter | Perde o próximo token que chegar (simula perda) |
| `s` + Enter | Status (com/sem token, geração, entradas) |
| `x` + Enter | Derruba o processo (simula queda) |

Roteiro: `p` em P1 e P2 ao mesmo tempo → mostrar que entram **um de cada vez, na ordem do anel**.
Depois `x` em P2 → P1 pula P2. Depois `l` em P1 → P0 regenera o token.

---

## PARTE 3 — Em máquinas diferentes (opcional)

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

---

## SE DER PROBLEMA

| Erro | Solução |
|---|---|
| `Address already in use` | Sobrou Java rodando: `taskkill /F /IM java.exe` |
| `recurso inacessivel` | O Recurso não está rodando ou o IP/porta está errado — o processo simula a SC localmente, mas sem o fiscal |
| Todos dizem `NAO respondeu` | Os outros processos ainda não subiram, ou firewall. P0 por último |
| `UnsupportedClassVersionError` | Java do lab é mais velho: recompile (Parte 0) |

---

## SE PERGUNTAREM

**"Como vocês garantem exclusão mútua?"**
Só existe um token e só quem o segura entra. O Recurso conta quem está dentro e nunca passou de 1
(`violacoes=0`).

**"E se dois processos pedirem ao mesmo tempo?"**
Não há disputa: cada um espera o token chegar. Entra primeiro quem está antes na ordem do anel a
partir da posição atual do token.

**"Tem inanição?"**
Não. O token passa por todos em ordem; quem pediu espera no máximo uma volta (n−1 passagens).
Um processo não pode reentrar com o mesmo token.

**"Quantas mensagens por entrada?"**
De 1 a ∞. Se todos querem, 1 mensagem por entrada. Se ninguém quer, o token gira para sempre
gastando mensagem sem ninguém entrar — essa é a desvantagem.

**"Qual o atraso para entrar?"**
De 0 (o token acabou de chegar) a n−1 passagens (acabou de sair).

**"E se um processo cair?"**
Quem passa o token espera ACK por 2 s. Sem ACK, pula para o próximo do anel. Por isso todo processo
conhece o anel inteiro, não só o sucessor.

**"E se o token se perder?"**
É o problema mais difícil: não dá para saber se ele sumiu ou se alguém só está demorando na região
crítica. Como limitamos a SC a 3 s, calculamos o pior caso de uma volta (~21 s com 4 processos); se P0
passar disso sem ver o token, cria outro com **geração maior**, e qualquer token antigo que reapareça
é descartado.

**"E se P0 (o monitor) cair?"**
O anel continua funcionando (os outros pulam P0), mas ninguém mais regenera um token perdido. A
solução seria eleger um novo monitor — tema dos algoritmos de eleição (Valentão / Anel).

**"Por que TCP?"**
Precisamos da confirmação de entrega do token (ACK) e de não perder/duplicar a mensagem do token.

**"Token Ring x Centralizado x Distribuído?"**
Centralizado: 3 msgs, mas o coordenador é ponto único de falha. Distribuído (Ricart-Agrawala):
2(n−1) msgs e qualquer queda trava o algoritmo. Token Ring: sem coordenador, sem inanição, mas
gasta mensagens com o token girando à toa e tem o problema da perda do token.

**"E se o processo cair e voltar? O token é o mesmo?"**
Sim. Se P2 cai, P1 pula ele; quando P2 volta, P1 tenta primeiro o sucessor imediato, recebe ACK e
P2 volta para o anel com o **mesmo token** (mesma geração). Só muda de geração se o token se
**perdeu** (por exemplo, o processo caiu segurando o token).

**"E se P0 cair e voltar? Ele não cria um segundo token?"**
Não. Ao subir, P0 pergunta aos outros (`SONDA`) se já viram algum token. Se viram, ele não cria —
dois tokens quebrariam a exclusão mútua. Testamos: sem essa sonda, o fiscal acusou várias violações.

### Teste: derrubar e religar um processo (modo um terminal por processo)

1. Com o anel girando, `x` em P2 → P1 mostra `P2 NAO respondeu ... pulando`.
2. Suba P2 de novo com o mesmo comando → ele recebe `TOKEN (geracao 1, ...)`: mesmo token.
3. `x` em P0 e suba P0 de novo → `Ja existe token no anel (geracao 1): NAO vou criar outro`.
4. Se P0 caiu segurando o token: depois de ~17–21 s aparece `Gerando token novo, geracao 2`.
5. No Recurso: `violacoes=0` o tempo todo.
