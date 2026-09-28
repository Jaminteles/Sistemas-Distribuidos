# COLA — Tema 12 — comandos na ordem

Portas: **SERVIDOR = 24000** | **RÉPLICA = 24001**
Login: **cliente / 123** (ou `investidor` / `bolsa`, ou `admin` / `admin`)

Preencha antes de começar:

```
IP da máquina A (SERVIDOR) = ____________________
IP da máquina B (RÉPLICA)  = ____________________
```

---

## PARTE 1 — Preparação (uma vez em cada máquina)

### 1.1 Descobrir o IP (rode nas DUAS máquinas e anote acima)

```
ipconfig
```

Use o "Endereço IPv4" do Wi-Fi/Ethernet. Ignore qualquer `169.254.x.x`.

### 1.2 Liberar o firewall — PowerShell COMO ADMINISTRADOR

Na máquina A (servidor):

```
New-NetFirewallRule -DisplayName "SD Servidor" -Direction Inbound -Protocol TCP -LocalPort 24000 -Action Allow -Profile Any
```

Na máquina B (réplica):

```
New-NetFirewallRule -DisplayName "SD Replica" -Direction Inbound -Protocol TCP -LocalPort 24001 -Action Allow -Profile Any
```

### 1.3 Compilar (só se mexeu no código; a pasta bin já vai pronta)

```
javac --release 17 -encoding UTF-8 -d bin src/Protocolo.java src/Servidor.java src/Replica.java src/Cliente.java
```

---

## PARTE 2 — Subir o sistema (ORDEM IMPORTA)

### PASSO 1 — Máquina B (RÉPLICA) — SEMPRE PRIMEIRO

```
java -cp bin Replica 24001
```

Tem que aparecer: `[REPLICA] Escutando na porta 24001`

### PASSO 2 — Máquina A — testar se enxerga a réplica

Troque `IP_DA_B` pelo número real (ex.: 192.168.1.26):

```
Test-NetConnection IP_DA_B -Port 24001
```

Tem que aparecer: `TcpTestSucceeded : True`
Se der False, volte no 1.2 (firewall, como Administrador).

### PASSO 3 — Máquina A (SERVIDOR)

```
java -cp bin Servidor 24000 IP_DA_B 24001
```

CONFIRA A 3ª LINHA: `[SERVIDOR] Replica configurada em IP_DA_B:24001`
Se aparecer `localhost`, você esqueceu os argumentos. Ctrl+C e rode de novo.

### PASSO 4 — Cliente (na máquina B, fica mais bonito na apresentação)

```
java -cp bin Cliente IP_DA_A 24000
```

Tem que aparecer: `[CLIENTE] Conectado ao servidor IP_DA_A:24000`

---

## PARTE 3 — Roteiro da demonstração

Deixe o servidor rodando uns 15 segundos antes de logar (o contador
`[MERCADO] ... atualizacoes pendentes` sobe = a réplica está ficando desatualizada).

| Digite | O que mostrar |
|---|---|
| `5` | Servidor E réplica recusam download sem login |
| `1` + `cliente` + `123` | Os 3 terminais reagem no MESMO segundo: Login ACEITO → REPLICAR → ACK. O contador do mercado ZERA |
| `2` | Baixa do servidor — anote o SHA-256 |
| (espere 10s) | O mercado muda várias vezes |
| `3` | Baixa da réplica — MESMO SHA-256 |
| `4` | Servidor e réplica na mesma versão e mesmo hash |
| `1` de novo | Novo login = nova versão replicada na hora |
| `0` | Sair |

### Prova dos arquivos idênticos (na máquina do cliente)

```
Compare-Object (Get-Content dados/cliente/acoes_v1_servidor.txt) (Get-Content dados/cliente/acoes_v1_replica.txt)
```

Sem saída = idênticos byte a byte.

### Mostre o arquivo fisicamente na máquina B

```
type dados\replica\acoes_v1.txt
```

### TESTE FINAL (o mais forte) — derrubar a réplica

Ctrl+C no terminal da réplica, depois tente logar de novo no cliente:

```
>> LOGIN RECUSADO: ERRO replica indisponivel ... download bloqueado
```

(Demora até 5 segundos — é o timeout do socket, avise a banca.)

---

## SE DER PROBLEMA

| Erro | Solução |
|---|---|
| `Connection refused` | A réplica NÃO está rodando, ou o servidor está apontando pro IP errado. Veja a 3ª linha do log do servidor |
| `Connection timed out` (~5s) | Firewall. PowerShell COMO ADMINISTRADOR, passo 1.2 |
| `Address already in use` | Sobrou Java rodando: `taskkill /F /IM java.exe` e suba de novo |
| `Name resolution failed` | Você digitou "IP_DA_B" literalmente. Use o número |
| Ping não funciona | NORMAL. Ping é ICMP, bloqueado por padrão. Use o Test-NetConnection |
| `UnsupportedClassVersionError` | Java do lab é mais velho. Compile lá: passo 1.3 |
| Nada funciona entre as máquinas | Rede do lab isola os PCs. Plano B: hotspot do celular nas duas |

### Zerar tudo e recomeçar (nas duas máquinas)

```
taskkill /F /IM java.exe
```

---

## SE PERGUNTAREM

**"Quando o sistema NÃO deixa baixar?"**
7 casos: senha errada; réplica fora do ar (login recusado); cópia corrompida (hash não bate);
sem login/depois do logout (as duas máquinas recusam); versão diferente da do login
(as duas recusam); versão inexistente na réplica; e o cliente descarta se o SHA-256 não bater.

**"Os preços não mudam durante o login?"**
Mudam sim, o tempo todo. O que congela é a VERSÃO que a minha sessão lê. Para ver preços
novos é só logar de novo — o login é o gatilho da replicação, que é exatamente o Tema 12.

**"Onde está o 'não baixar versão inconsistente'?"**
Três travas: (1) a versão só passa a existir DEPOIS do ACK da réplica; (2) servidor e réplica
prendem a leitura ao token da sessão, então as duas entregam a mesma versão; (3) o cliente
confere o SHA-256 e descarta o arquivo se divergir.

**"Por que TCP e não UDP?"**
O tema exige transferência íntegra do arquivo e confirmação (ACK) da replicação.
