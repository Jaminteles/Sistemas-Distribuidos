# Seminário #01 — Tema 12
## Consistência contínua em termos do login do usuário

Disciplina: Sistemas Distribuídos — Prof. Leonardo Barreto Campos
Referência: TANENBAUM & STEEN, *Sistemas Distribuídos: princípios e paradigmas*, Cap. 07, p. 168.

---

### 1. O que o tema pede

> O cliente fará uma requisição de download a um arquivo `.txt` que contém uma relação de preços
> do mercado de ações. Este arquivo estará armazenado tanto no servidor quanto na máquina de
> réplica, porém, a atualização de replicação será **imediatamente após o login** do cliente no
> servidor. O cliente **NÃO** deverá baixar versões inconsistentes independentemente da máquina
> (servidor ou réplica).

Ou seja: o **login é o gatilho da replicação** e a *conit* (unidade de consistência — a relação de
preços) precisa estar mutuamente consistente entre as duas máquinas em todo download feito pelo
cliente.

### 2. Como a solução garante isso

| Requisito do tema | Como foi implementado |
|---|---|
| Arquivo `.txt` com preços de ações nas duas máquinas | `dados/servidor/acoes_vN.txt` e `dados/replica/acoes_vN.txt` |
| Os dados mudam com o tempo (senão não haveria inconsistência a tratar) | Thread `simularMercado()` no servidor altera os preços a cada 3 s |
| Replicação **imediatamente após o login** | `Servidor.tratarLogin()` congela um *snapshot* e chama `replicar()` **antes** de responder ao cliente |
| Cliente **nunca** baixa versão inconsistente | Quatro travas, descritas abaixo |

As quatro travas que impedem uma leitura inconsistente:

1. **Escrita síncrona antes da liberação.** O servidor só marca a versão `vN` como válida e só
   responde `OK` ao login depois de receber o `ACK` da réplica. Enquanto a réplica não confirmar,
   a versão não existe para leitura em nenhuma das duas máquinas.
2. **Login recusado se a réplica estiver fora.** Sem `ACK`, o login falha com
   `ERRO replica indisponivel ... download bloqueado`. É preferível negar o acesso a entregar um
   arquivo que a réplica não tem — o tema exige consistência, não disponibilidade.
3. **Versão presa à sessão (*session token*).** O login devolve `token` + `versão`. Tanto o
   servidor quanto a réplica só entregam **aquela** versão para **aquele** token. Os preços
   continuam mudando durante a sessão, mas quem logou na `v3` lê `v3` nas duas máquinas — o que
   corresponde à garantia de *consistência de cliente* (monotonic reads / read-your-writes) do
   Cap. 7.
4. **Conferência de SHA-256 nas três pontas.** A réplica confere o hash ao receber a cópia; o
   cliente confere o hash do arquivo baixado contra o hash prometido no login e **descarta** o
   arquivo se divergir — venha ele do servidor ou da réplica.

Como efeito colateral das travas 1 e 3, **download sem login é recusado nas duas máquinas**
(a réplica só conhece os tokens que o servidor registrou nela).

### 3. Arquitetura

```
   Cliente  ──1. LOGIN usuário/senha──────────────►  Servidor (cópia primária)
                                                        │
                                                        │ 2. REPLICAR vN + SHA-256
                                                        │    SESSAO token vN
                                                        ▼
                                                     Réplica
                                                        │
            ◄────────── 3. ACK vN ───────────────────── ┘
   Cliente  ◄──4. OK token vN hash host:porta ────── Servidor
   Cliente  ──5. DOWNLOAD token vN───────────────►  Servidor **ou** Réplica
            ◄── ARQUIVO vN + hash (bytes idênticos nas duas máquinas)
```

### 4. Arquivos do projeto

| Arquivo | Papel |
|---|---|
| [src/Servidor.java](src/Servidor.java) | Cópia primária, autenticação, simulação do mercado, replicação no login |
| [src/Replica.java](src/Replica.java) | Máquina de réplica: recebe as versões e serve downloads autorizados |
| [src/Cliente.java](src/Cliente.java) | Menu interativo, download e validação de consistência |
| [src/Protocolo.java](src/Protocolo.java) | Constantes do protocolo, SHA-256, envio/recepção de arquivo, log |

Pastas criadas em tempo de execução: `dados/servidor`, `dados/replica`, `dados/cliente`.

### 5. Protocolo (TCP, mensagens de texto via `writeUTF`)

**Cliente → Servidor**

| Mensagem | Resposta |
|---|---|
| `LOGIN <usuário> <senha>` | `OK <token> <versão> <sha256> <hostReplica> <portaReplica>` ou `ERRO <motivo>` |
| `DOWNLOAD <token> <versão>` | `ARQUIVO <versão> <sha256>` + `int` tamanho + bytes, ou `ERRO <motivo>` |
| `STATUS` | `OK versao_replicada=... atualizacoes_pendentes=... sessoes_ativas=...` |
| `LOGOUT <token>` | `OK sessao encerrada` |

**Servidor → Réplica**

| Mensagem | Resposta |
|---|---|
| `REPLICAR <versão> <sha256>` + arquivo | `ACK <versão> <sha256>` ou `ERRO hash divergente` |
| `SESSAO <token> <usuário> <versão>` | `ACK sessao registrada` |
| `ENCERRA <token>` | `ACK sessao encerrada` |

**Cliente → Réplica**: `DOWNLOAD <token> <versão>` e `STATUS`, com as mesmas respostas do servidor.

### 6. Usuários cadastrados

| Usuário | Senha |
|---|---|
| `cliente` | `123` |
| `investidor` | `bolsa` |
| `admin` | `admin` |

### 7. Como compilar e executar

Compilação (uma vez, em qualquer das máquinas):

```bash
javac -encoding UTF-8 -d bin src/Protocolo.java src/Servidor.java src/Replica.java src/Cliente.java
```

**Execução em duas máquinas** (como pede o enunciado). Suponha
`SERVIDOR = 192.168.0.10` e `RÉPLICA = 192.168.0.20`:

Máquina da réplica:

```bash
java -cp bin Replica 24001
```

Máquina do servidor (informe o endereço da réplica):

```bash
java -cp bin Servidor 24000 192.168.0.20 24001
```

Cliente (pode ser qualquer uma das máquinas):

```bash
java -cp bin Cliente 192.168.0.10 24000
```

**Execução em uma única máquina** (para testes), em três terminais:

```bash
java -cp bin Replica
```

```bash
java -cp bin Servidor
```

```bash
java -cp bin Cliente
```

> Lembre-se de liberar as portas 24000 e 24001 no firewall do Windows ao apresentar no laboratório.

### 8. Roteiro sugerido para a apresentação / vídeo

1. Suba a réplica e o servidor. Mostre no terminal do servidor a thread `MERCADO` alterando os
   preços a cada 3 s e o contador `atualizacoes_pendentes` crescendo — a réplica está ficando
   desatualizada.
2. No cliente, escolha a **opção 5** (baixar sem login): servidor e réplica recusam.
3. **Opção 1** — faça o login. Mostre nos três terminais, na mesma fração de segundo:
   `Login ACEITO` → `REPLICAR v1` → `ACK` → `Sessao autorizada`. Este é o gatilho do Tema 12.
4. **Opções 2 e 3** — baixe do servidor e da réplica. Os dois arquivos têm o **mesmo SHA-256** e o
   mesmo conteúdo, embora os preços vivos já tenham mudado várias vezes desde o login.
5. **Opção 4** — compare os estados: `versao_replicada` do servidor igual a `versao_local` da
   réplica.
6. Faça um **novo login** em outro cliente: nasce a `v2`. O cliente antigo, ainda preso à `v1`,
   continua lendo `v1` idêntica nas duas máquinas (consistência do cliente).
7. **Derrube a réplica** (Ctrl+C) e tente logar de novo: o servidor recusa o login em vez de
   entregar dado potencialmente inconsistente.

### 9. Observações de projeto

- Foi usado **TCP** (`Socket`/`ServerSocket`) em vez do UDP do exemplo da disciplina porque o tema
  exige transferência íntegra de arquivo e confirmação (`ACK`) da replicação.
- A replicação é do tipo **push, síncrona, iniciada pelo servidor (cópia primária)** — é o que o
  livro chama de protocolo de escrita remota com atualização propagada antes de liberar a leitura.
- O histórico de versões é mantido em memória e em disco (`acoes_vN.txt`), o que permite que
  sessões antigas continuem lendo a versão com que fizeram login.
