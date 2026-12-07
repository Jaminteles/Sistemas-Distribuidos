# Tutorial — Simular a queda de internet (cabo de rede)

Numa máquina só não dá para simular queda de internet: tudo passa por `localhost`, que não depende
da rede. É preciso **duas máquinas** (ver também a Parte 3 do [COMANDOS.md](COMANDOS.md)).

Tudo é rodado de dentro da pasta `Unidade 2`.

---

## 1. Preparar as duas máquinas

Descubra o IP de cada máquina:

```powershell
ipconfig
```

Libere o firewall (PowerShell **como administrador**, nas duas máquinas, só na primeira vez):

```powershell
New-NetFirewallRule -DisplayName "SD Token Ring" -Direction Inbound -Protocol TCP -LocalPort 25000-25010 -Action Allow -Profile Any
```

Teste a conexão entre elas:

```powershell
Test-NetConnection IP_DA_OUTRA -Port 25001
```

## 2. Subir o anel

Deixe o **Recurso e o P0 na máquina A**, que **não** vai perder a rede. P1 e P2 ficam na
**máquina B**. Troque `IP_A` e `IP_B` pelos IPs de verdade. A lista do anel tem que ser igual em todos.

**Máquina A** — um terminal para cada comando, nesta ordem:

```powershell
java -cp bin Recurso 25000
```

**Máquina B** — um terminal para cada:

```powershell
java -cp bin Processo 1 IP_A:25001,IP_B:25002,IP_B:25003 IP_A:25000 --auto
```

```powershell
java -cp bin Processo 2 IP_A:25001,IP_B:25002,IP_B:25003 IP_A:25000 --auto
```

**Máquina A** — por último (P0 cria o token 3 s depois de subir):

```powershell
java -cp bin Processo 0 IP_A:25001,IP_B:25002,IP_B:25003 IP_A:25000 --auto
```

Espere o token dar algumas voltas antes de derrubar a rede.

## 3. Derrubar a rede da máquina B

Escolha uma das formas:

**a) Tirar o cabo** (ou desligar o Wi-Fi).

**b) Desativar a placa de rede por comando** — PowerShell aberto **como administrador** na máquina B.

Veja o nome da placa:

```powershell
Get-NetAdapter
```

Desative (troque `Ethernet` pelo nome da sua placa; Wi-Fi costuma se chamar `Wi-Fi`):

```powershell
Disable-NetAdapter -Name "Ethernet" -Confirm:$false
```

Espere uns 15 a 20 segundos e religue:

```powershell
Enable-NetAdapter -Name "Ethernet"
```

## 4. O que deve aparecer

| Situação | Log |
|---|---|
| O token estava na máquina A | P0: `P1 NAO respondeu`, `P2 NAO respondeu`, `Nenhum outro processo respondeu - fico com o token e tento novamente`, repetindo |
| O token estava na máquina B | Depois de ~12 s (limite com 3 processos), P0: `TOKEN PERDIDO`, `Avisei a nova geracao 2 a: ninguem`, `Gerando token novo, geracao 2` |
| Alguém de B estava na região crítica | Recurso, depois de 7 s: `ficou 7 s sem responder (rede caiu?) - liberando o recurso` |
| A rede volta | O token volta a passar por P1 e P2. Um token de geração 1 que reapareça é descartado quando chega em P0 |

No final, digite `s` + Enter no terminal do Recurso para ver o resumo e a verificação do contador.

## 5. Se perguntarem

**"O que acontece quando a rede cai?"**
É uma partição: cada lado acha que o outro caiu. Quem está com o token não recebe ACK e fica com
ele, tentando de novo. Se o token ficou do outro lado, P0 passa do limite sem vê-lo e cria a
geração 2. Quando a rede volta, o anel se reconecta e o token velho é descartado.

**"Pode haver dois tokens?"**
Por um instante, sim. Os processos da máquina B não recebem o aviso da geração 2 (estão sem
rede), então o token velho só é descartado quando chega em P0. Logo depois de religar existe uma
janela curta em que dois processos podem entrar juntos. É a limitação que o Tanenbaum aponta: com
a rede dividida, não dá para distinguir token perdido de token do outro lado.

**"E se o processo estava usando o recurso quando a rede caiu?"**
O Recurso espera no máximo 7 s (`TIMEOUT_SC`) por uma mensagem. Depois disso considera que o
processo caiu dentro da região crítica e libera a vaga, sem acusar violação falsa nos acessos
seguintes.

## 6. Dicas

- Ensaie uma vez antes. No Windows, sem rede, às vezes P1 e P2 também param de se enxergar, mesmo
  estando na mesma máquina. O algoritmo aguenta, mas os logs da máquina B mudam.
- Se aparecer `Address already in use`, rode `taskkill /F /IM java.exe` e comece de novo.
- Numa máquina só, o mais parecido é o `x` (derrubar processo). A diferença é que o `x` fecha a
  conexão na hora, e a queda de rede deixa o processo em silêncio.
