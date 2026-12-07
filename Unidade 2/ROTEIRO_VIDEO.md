# Roteiro do vídeo — Seminário #02, Tema 2.2: Token Ring

Duração alvo: **8 a 9 minutos**. Dupla: **Eduardo (E)** e **Jamínteles (J)** — os dois falam
(a nota da implementação exige que os dois participem).

---

## Antes de gravar (checklist)

- [ ] Fechar Java que sobrou: `taskkill /F /IM java.exe`
- [ ] Terminal com fonte grande (zoom ~150%) e largo, para os logs não quebrarem linha
- [ ] Deixar abertos: `README.md` (diagrama da seção 5), `src/Processo.java`, `src/Recurso.java`
- [ ] Ensaiar as quatro demos uma vez (somam ~3 min)

---

## 1. Abertura — 0:00 a 0:30 (E)

**Tela:** README.md, topo.

> "Olá, somos Eduardo e Jamínteles. Nosso tema é o 2.2 do Seminário 2: exclusão mútua com o
> algoritmo Token Ring, da seção 6.3 do Tanenbaum. Implementamos em Java, com os processos
> conversando por sockets TCP."

## 2. O problema, ao vivo — 0:30 a 1:30 (J)

**Tela:** terminal.

```
java -cp bin Simulacao 4 --sem-exclusao --tempo 15
```

> "Vários processos querem usar o mesmo recurso. O nosso recurso é um contador: cada acesso lê o
> valor, trabalha um pouco e grava o valor mais um. Aqui os quatro processos acessam quando querem,
> sem nenhum algoritmo."

Quando aparecer `VIOLACAO` e `INCREMENTO PERDIDO`:

> "Olha: dois processos dentro ao mesmo tempo. Os dois leram o mesmo valor e um incremento se perdeu."

No resumo (`FALHOU`):

> "No final o contador ficou menor que o número de gravações. É isso que a exclusão mútua tem que
> evitar — e num sistema distribuído, só com troca de mensagens."

## 3. O algoritmo — 1:30 a 2:30 (E)

**Tela:** README, seção 2 e o diagrama da seção 5.

> "Os processos formam um anel lógico: P0, P1, P2, P3 e volta para P0. Cada um conhece o anel
> inteiro. Um único token circula. Quem recebe o token e quer a região crítica entra, usa o recurso,
> sai e só depois passa o token. Quem não quer, passa direto. E ninguém entra duas vezes com o mesmo
> token."

> "Isso dá três garantias: exclusão mútua, porque só existe um token; sem inanição, porque todo
> mundo é atendido em no máximo uma volta; e sem deadlock, porque ninguém fica esperando ninguém."

> "O livro aponta dois problemas: a queda de um processo e a perda do token."

## 4. O código — 2:30 a 4:00 (J)

**Tela:** `src/Processo.java`, rolando até cada método.

1. **`usarToken`** — "Quando o token chega: se quer a região crítica, entra; senão, repassa."
2. **`passarToken`** — "Para passar o token, espera um `ACK` por até 2 segundos. Sem resposta, o
   sucessor é considerado morto e o token vai para o próximo. Por isso todos conhecem o anel inteiro."
3. **`monitorarToken`** — "P0 é o monitor. Calculamos o pior caso de uma volta. Se P0 passar disso
   sem ver o token, considera perdido. Antes de criar o novo, avisa todos a nova **geração**; um token
   de geração antiga que apareça é descartado. Assim nunca há dois tokens válidos."
4. **`src/Recurso.java`, `entrar` e `gravar`** — "O Recurso é o fiscal: não sabe nada de token, só
   conta quem está dentro e confere se algum incremento se perdeu."

## 5. Demonstração com Token Ring — 4:00 a 5:30 (E executa, J narra)

```
java -cp bin Simulacao 4 --falhas --tempo 65
```

| Tempo | O que aparece | Fala |
|---|---|---|
| 0–3 s | Os 4 processos sobem; `Criei o TOKEN (geracao 1)` | "Os quatro subiram e P0 criou o token." |
| 3–20 s | Token girando, `ENTRANDO`/`SAINDO`, RECURSO com `dentro=1` | "O token passa em ordem. Quem entra aparece no Recurso sempre com `dentro=1`." |
| 20 s | `ROTEIRO: derrubando P2` → `P1: P2 NAO respondeu ... pulando` | "Derrubamos P2. P1 não recebeu ACK e mandou direto para P3." |
| 35 s | `P1 vai perder o proximo token` → `XXX TOKEN PERDIDO` | "Agora P1 recebe o token e não repassa: o token sumiu. O anel parou." |
| ~50 s | `TOKEN PERDIDO` → `Avisei a nova geracao 2` → `Gerando token novo` | "P0 passou do limite de 15 s, avisou a nova geração e criou o token 2. O anel volta, sem P2." |
| 65 s | RESUMO com `OK` | "Zero violações e o contador bate com o número de gravações. A média de mensagens por entrada também aparece aqui." |

## 6. Token atrasado — 5:30 a 7:00 (J executa, E narra)

```
java -cp bin Simulacao 4 --atrasar-ficha --tempo 50
```

> "E se o token não tinha se perdido, só atrasou na rede? Aos 20 segundos, o token que P1 manda
> fica preso. P0 acha que perdeu, avisa a geração 2 e cria outro. Quando o velho finalmente chega…"
> (apontar `Token ANTIGO ... DESCARTADO`) "…é descartado. Resumo: OK."

```
java -cp bin Simulacao 4 --atrasar-ficha --sem-geracao --tempo 50
```

> "Agora o mesmo caso sem o controle de geração: o token velho é aceito, ficam dois tokens no anel…"
> (apontar `VIOLACAO` / `INCREMENTO PERDIDO`) "…e a exclusão mútua quebra. Por isso a geração existe."

Mostrar o arquivo: `type dados\recurso_compartilhado.txt` — "uma linha por acesso: quem leu o quê e gravou o quê."

## 7. Comparação e limitações — 7:00 a 8:00 (E)

**Tela:** README, seção 4 (tabela).

> "Comparando com o livro: o centralizado gasta 3 mensagens, mas o coordenador é ponto único de
> falha. O distribuído gasta 2(n−1) e trava se qualquer processo cair. O Token Ring gasta de 1 a
> infinitas mensagens — infinitas porque, se ninguém quer entrar, o token fica girando à toa — e o
> atraso vai de 0 a n−1 passagens."

> "A limitação principal é a perda do token: no caso geral não dá para saber se ele sumiu ou se
> alguém só está demorando. Só conseguimos detectar porque limitamos a região crítica a 2 segundos.
> E se o próprio P0 cair, ninguém mais regenera o token; aí seria preciso eleger um novo monitor."

## 8. Fechamento — 8:00 a 8:15 (J)

> "Então: um token, um anel, exclusão mútua garantida, e os problemas do livro tratados — queda de
> processo, perda e atraso do token. Os comandos estão no README e no COMANDOS.md. Obrigado!"

---

### Dicas

- Os eventos das demos são automáticos: se atrasar um pouco, é só narrar quando aparecerem.
- Na demo `--sem-geracao` as violações dependem do sorteio; se não aparecer nenhuma, rode de novo.
- Se aparecer `Address already in use`, rodar `taskkill /F /IM java.exe` e começar de novo.
- Gravar cada demo num take separado facilita: se algo der errado, regrava só aquela parte.
