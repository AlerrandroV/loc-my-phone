# Loc My Phone – antifurto Android

App antifurto para o seu próprio celular Android (9 ou superior), com **dois bots** que aceitam os
mesmos comandos:

- **Bot de SMS** – funciona **sem internet**. Os comandos chegam por SMS e a resposta volta por SMS
  (curta, sem emoji). Se a resposta não puder sair (sem sinal, sem crédito, remetente oculto), ela fica
  numa fila e é reenviada a cada 3 min, e uma cópia vai para o Telegram assim que houver internet.
- **Bot do Telegram** – quando há internet: botões, menu, fotos, prints e **controle remoto da tela**.

Sem servidor próprio e sem Google Play Services. Integração opcional com **Shizuku** para ter poderes
de adb sem root.

## O que ele faz

| Recurso | Como |
|---|---|
| Controle remoto pela internet | Bot do Telegram (só os chat IDs de administrador são obedecidos) |
| Atualização automática | Verifica releases do GitHub; com Shizuku/root instala sozinho, senão avisa (Telegram + notificação) |
| Resgate por senha | De qualquer conta no Telegram, `acesso <senha>` concede acesso vitalício — para quando o dono perde as contas de admin |
| Vários administradores | Cada um com um nome; listas de Telegram e de SMS, geridas no app ou pelos bots (`admin add tg <id> <nome>`, `admin add sms <nº> <nome>`) |
| Localização sem internet | GPS + resposta por SMS (`<PIN> local`) |
| Detecta furto | Troca/remoção do chip, N senhas erradas na tela de bloqueio, comando remoto |
| Modo furto | Bloqueia a tela, força Wi-Fi/GPS, desliga modo avião, trava atalhos rápidos, envia a posição a cada N min (Telegram ou SMS se offline) |
| Foto do intruso | Câmera frontal após senhas erradas ou por comando |
| Avisa troca de chip | Telegram + SMS enviado **pelo chip novo** aos números de administrador (revela o número do ladrão) |
| Sobrevive a reinício | Roda em Direct Boot: funciona mesmo antes de alguém desbloquear o aparelho |
| Fila offline | Mensagens do Telegram que não saíram são reenviadas quando a internet volta; SMS que falharam são reenviados automaticamente |
| Controle da tela | Print com botões, toques, gestos, digitação, abrir apps (Shizuku/root) ou cliques por texto e leitura da tela (acessibilidade) |
| Autodefesa | Serviço de acessibilidade volta à tela inicial quando tentam desinstalar o app ou desativar o admin (só no modo furto) |
| Bloqueio em sobreposição | Cobre a tela com um aviso em cima de todos os apps, que o ladrão não fecha (comando overlay/destravar) |
| Galeria | Lista e envia fotos e vídeos do aparelho pelo bot |
| Câmera | Foto frontal ou traseira, com ou sem flash |
| Microfone | Grava áudio por N segundos e envia ao Telegram |
| Canal de notificações | Espelha as notificações do aparelho no Telegram (ver códigos de SMS/apps) |
| Termux | Roda comandos no ambiente do Termux (RUN_COMMAND) e devolve a saída |
| Remover apps no furto | Desinstala (ou limpa/oculta) apps sensíveis — mensagens, banco — ao entrar em modo furto |
| Espelho SMS → Telegram | Todo comando recebido por SMS e sua resposta aparecem também no Telegram |

### Comandos

No Telegram (com ou sem `/`) ou por SMS no formato `<PIN> comando` (ex.: `4821 alarme 30`):

```
status              bateria, rede, SIM, modo avião…
local               localização atual
rastrear <min>      envia a localização a cada N minutos
parar               para o rastreamento
furto / normal      liga/desliga o modo furto
alarme [seg]        toca alarme no volume máximo (mesmo no silencioso)
silenciar           para o alarme
bloquear            bloqueia a tela
msg <texto>         mostra uma mensagem por cima da tela de bloqueio
foto [frente|tras]  tira foto e envia ao Telegram
conectar            desliga modo avião e liga Wi-Fi/dados/GPS
wifi on|off
dados on|off        (só com root)
lanterna on|off
apagar <PIN>        apaga TODO o aparelho (irreversível)
admins              lista os administradores
admin add tg <id> [nome]   autoriza outro chat do Telegram
admin add sms <nº> [nome]  adiciona número que recebe alertas (por SMS, sem número = o remetente)
admin del tg <id> · admin del sms <nº>   remove

# Controle da tela – Shizuku/root, ou acessibilidade
tela [grade]        print da tela (com "grade" mostra as coordenadas)
toque X Y           toca na tela
deslizar X1 Y1 X2 Y2 [ms]
rolar cima|baixo
clicar <texto>      clica no botão/elemento com esse texto (acessibilidade)
lertela             lê o texto da tela atual (acessibilidade)
digitar <texto>
tecla home|voltar|recentes|power|acordar|enter|apagar|volume+|volume-
overlay [texto]     cobre a tela com um aviso em cima de tudo
destravar           remove a sobreposição
abrir <pacote>      abre um app (veja os nomes com "apps")
apps                lista os apps instalados
sh <comando>        executa no shell (root > Shizuku > sem privilégio)

# Mídia e extras
foto [frente|tras] [flash]   foto da câmera (flash só na traseira)
audio [seg]         grava o microfone (padrão 15 s) e envia ao Telegram
galeria             lista as mídias recentes
galeria <nº>        envia a mídia nº (fotos <nº> / videos <nº> para filtrar)
notificacoes on|off espelha as notificações do aparelho no Telegram
remover             remove já os apps sensíveis configurados
termux <comando>    executa no ambiente do Termux
```

Fotos e vídeos vão como imagem/vídeo com prévia; áudio como faixa tocável. Arquivos acima de 50 MB
(limite do bot do Telegram) são avisados e não enviados. O espelho de notificações, quando ligado,
encaminha **todas** as notificações, sem filtro – útil para ver o código de verificação por SMS/WhatsApp
de quem estiver com o aparelho.

No Telegram há um teclado fixo com os comandos principais, o menu `/` e botões nos alertas. Cada print
da tela vem com botões (⬅️ Voltar, 🏠 Home, ⬆️⬇️ Rolar, 🔄 Atualizar…) e, depois de cada toque, o bot
manda um print novo – dá para navegar no celular só pelo chat.

Por SMS, `PIN ajuda` devolve a lista resumida. `PIN rastrear 10` faz o aparelho mandar a posição por SMS
para quem pediu enquanto estiver sem internet (no máximo a cada "intervalo de SMS" configurado).

## O que o Android permite (seja realista)

O Android bloqueia, de propósito, apps comuns de mexer em rádio. Por isso o app usa o que estiver
disponível:

| Ação | App comum + admin | **Device Owner** | Shizuku ativo | Root |
|---|:-:|:-:|:-:|:-:|
| Localizar, alarme, bloquear, foto, SMS, apagar | ✅ | ✅ | ✅ | ✅ |
| Impedir o modo avião (com tela bloqueada) | ❌ | ✅ | ❌ | – |
| Desligar o modo avião já ligado | ❌ | ✅ (Android 9+) | ✅ | ✅ |
| Ligar Wi-Fi | ❌ | ✅ | ✅ | ✅ |
| Ligar GPS | ❌ | ✅ (Android 11+) | ✅ | ✅ |
| **Ligar dados móveis** | ❌ | ❌ | ✅ | ✅ |
| Controle da tela (print, toques) | ❌ | ❌ | ✅ | ✅ |
| Travar atalhos rápidos com a tela bloqueada | ❌ | ✅ | – | – |
| Bloquear reset de fábrica / modo seguro / desinstalação | ❌ | ✅ | – | – |

**Shizuku sem root para de rodar quando o celular reinicia** (e para religar precisa de Wi-Fi e da
depuração sem fio). Por isso ele é ótimo para a **configuração** – o que ele faz nela é permanente – e um
bônus durante o uso, mas a defesa principal continua sendo o Device Owner. Dica: no app Shizuku, ative
"Iniciar na inicialização" (Android 13+, só funciona se o aparelho conectar a um Wi-Fi conhecido).

### Resgate por senha (acesso vitalício no Telegram)

Num furto, o dono pode perder o acesso a todas as contas de administrador (o ladrão troca senhas, bloqueia
contas). Para esse caso há a **senha de resgate**: defina uma em *Conexões → Telegram → Resgate por senha*
(ou pelo bot: `senhaacesso <senha>`). Depois, de **qualquer** conta do Telegram — um celular emprestado, por
exemplo — mande ao bot:

```
acesso <senha>
```

Aquele chat vira **administrador vitalício** na hora (fica fixo, como os outros). Diferente do SMS, não
precisa repetir a senha a cada comando. Tentativas erradas são engolidas em silêncio (não vazam a senha) e
limitadas a 5 por chat; os administradores atuais são avisados de que houve tentativa e de cada novo acesso
concedido. Deixe a senha em branco (ou `senhaacesso off`) para desligar o recurso.

### Anti-remoção e disfarce

Um ladrão que perceba o app pode tentar tirar o administrador e desinstalá-lo. Camadas de defesa, da mais
fraca para a mais forte:

1. **Esconder o ícone** (app → *Anti-remoção*, ou comando `esconder`/`mostrar`): some da gaveta de apps.
   Reabra discando **`*#*#562436#*#*`** no discador, ou mande `abrirapp` pelo bot. Um ladrão não desinstala
   o que não encontra — mas não impede quem for atrás.
2. **Reagir na hora** (ligado por padrão): se alguém abrir a tela de desinstalação, de *forçar parada* ou do
   administrador, o app tira uma **foto da câmera frontal**, manda a **localização** e **entra em modo furto
   na mesma hora** — você captura o ladrão antes que ele consiga remover o app. Enquanto *você* mexe no app
   (autenticado), a autodefesa fica suspensa por 5 minutos para não travar você. Sem Device Owner, isso
   depende da **Acessibilidade** concedida.
3. **Device Owner** é a única proteção que **de fato bloqueia** a desinstalação e a remoção do administrador
   (`setUninstallBlocked`, `DISALLOW_FACTORY_RESET`). As camadas acima são um atraso + flagrante; o bloqueio
   real é este. Ative-o (seção abaixo) para a proteção séria.

Honestidade: sem Device Owner, nenhum app Android consegue impedir totalmente a desinstalação — dá para
dificultar e reagir a tempo, mas um ladrão determinado (modo de segurança, desligar o aparelho, reset)
ainda pode. Por isso o Device Owner é tão recomendado.

### Histórico de localização (trajeto no mapa)

O app grava a posição **a cada 15 min, com ou sem internet** (e também a cada envio do rastreamento ou
do modo furto), num histórico compacto. No chat:

- `historico` – trajeto das últimas 24 h; `historico 6h`, `historico 90min`, `historico 2d`,
  `historico tudo` para outros períodos (a mensagem traz atalhos 1h · 6h · 24h · 7d);
- `historico gravar 10` muda o intervalo (5 a 240 min); `historico gravar off` desliga;
- `historico limpar` apaga tudo.

Se o aparelho ficar **sem internet** (inclusive com os dados ligados mas sem tráfego, ex.: sem crédito),
quando a conexão volta o bot manda sozinho o trajeto do período offline. O botão **🗺 Abrir trajeto no
mapa** abre a página [`docs/index.html`](docs/index.html) com os pontos no fragmento do link (depois do
`#`, que o navegador não envia ao servidor: a localização não passa pelo GitHub). Por SMS,
`PIN historico 6h` devolve um link com os pontos mais recentes que cabem na mensagem.

Formato: `#v=1&p=<t0>.<lat0>.<lon0>_<dt>.<dlat>.<dlon>_…` – lat/lon inteiros (graus × 100000, ~1 m),
horário em segundos; só o 1º ponto é absoluto, os demais são a diferença para o anterior; tudo em base 36.
Fica em torno de **10 caracteres por ponto**. Links longos são divididos em partes (um botão por parte).

Para publicar a página: **Settings → Pages → Deploy from a branch → `main` / `docs`**. O endereço padrão é
`https://alerrandrov.github.io/loc-my-phone/`; para usar outro: `historico url https://…`.

### Acessibilidade (controle da tela sem Shizuku/root)

O serviço de acessibilidade é a forma de controlar a interface **sem Shizuku nem root**, usando só uma
permissão concedida na tela (e que **continua ligada após reiniciar**). Com ele:

- `toque`, `deslizar`, `rolar` funcionam por gesto de software;
- `clicar <texto>` acha e clica no botão com aquele texto (ex.: `clicar Pagar`);
- `lertela` manda ao Telegram o texto da tela atual, inclusive de telas que saem pretas no print;
- `digitar` escreve no campo que estiver focado;
- **autodefesa** (só no modo furto): se abrirem as Configurações para desativar o administrador ou a tela
  para desinstalar o app, o serviço volta para a tela inicial automaticamente.

Conceda em **Configurações → Acessibilidade → Loc My Phone** (botão na seção Permissões) ou pelo botão
"Conceder todas as permissões via Shizuku". O controle da tela tenta primeiro Shizuku/root (que também
tiram print real) e, se não houver, usa a acessibilidade.

### Bloqueio em sobreposição

`overlay [texto]` cobre a tela com um aviso em tela cheia, por cima de qualquer app, que o ladrão não
consegue fechar (engole o botão Voltar). `destravar` remove. Usa a permissão de **sobreposição**
(`SYSTEM_ALERT_WINDOW`), então funciona mesmo sem Device Owner, e volta sozinho se o aparelho reiniciar
enquanto travado. Por escolha de projeto, ele sobe só por comando, não automaticamente no furto.

Limites que nenhum app resolve: desligar o aparelho pelo botão, tirar a bateria, reset pelo modo recovery
(contra isso, mantenha uma conta Google no aparelho – a proteção FRP impede o uso depois do reset) e
ficar sem sinal nenhum. A estratégia é **travar os atalhos rápidos** (Device Owner) para que, com a tela
bloqueada, ninguém consiga ligar o modo avião, e **avisar por SMS** quando estiver offline.

## Instalação

1. Baixe o APK em **Actions → último build → Artifacts** (ou em **Releases**, se criou uma tag `v*`).
2. Instale (permita "fontes desconhecidas").
3. No Android 13+: **Informações do app → ⋮ → Permitir configurações restritas** (senão o SMS fica bloqueado).
4. Abra o app e toque nos botões da seção **Permissões** (todas, incluindo "Permitir o tempo todo" na
   localização, administrador, bateria e sobreposição).

### Telegram

1. No Telegram, fale com **@BotFather** → `/newbot` → copie o token.
2. Cole o token no app, mande qualquer mensagem ao seu bot e toque em **Detectar chat ID**.
3. **Testar** → o bot deve mandar a lista de comandos.

**Mais administradores:** no app, seção *Telegram* → *Adicionar* (nome + chat ID) ou *Detectar* (usa o nome do
contato do Telegram). Ou faça pelo próprio bot, sem abrir o
app: a outra pessoa manda qualquer mensagem ao bot; ele não responde a ela, mas avisa os administradores
com o chat ID dela e um botão **✅ Autorizar como admin** (equivale a `admin add tg <chat ID>`). Cada
administrador pode ter um nome: `admin add tg 12345 Pai`, `admin add sms +5511... Esposa`; `admins` lista
todos por nome. No app, os administradores de SMS ficam na seção *SMS*, cada um com nome e botão de remover. Dá
para puxar um número **da agenda** (botão *Da agenda*) e **editar** qualquer administrador (lápis) para
trocar o nome ou o número/chat ID — útil quando o contato está salvo com um nome diferente do que você quer.
Não é possível remover o último administrador do Telegram. Toda mudança é avisada aos demais admins.

### SMS

Defina um **PIN** (≥ 4 caracteres, sem espaços) e um ou mais **números de administrador**, separados por
vírgula (de alguém da família ou seu segundo número). De qualquer celular, envie `PIN local` para o número
do aparelho. Os números da lista recebem os alertas por SMS (offline, troca de chip, modo furto).

Também dá para gerenciar por SMS: `PIN admin add sms +5511999999999`, `PIN admin del sms +55…`,
`PIN admin add tg <chat ID>` ou `PIN admins`. `PIN admin add sms` sem número adiciona quem mandou.

### Shizuku (recomendado para quem não tem root)

1. Instale o [Shizuku](https://shizuku.rikka.app/) e inicie-o pela **Depuração sem fio**
   (Opções do desenvolvedor; o próprio app do Shizuku explica o pareamento).
2. No Loc My Phone, seção **Shizuku**:
   1. **Autorizar este app no Shizuku**;
   2. **Conceder todas as permissões via Shizuku** – inclui localização "o tempo todo", SMS (contorna a
      "configuração restrita"), sobreposição, bateria, administrador e `WRITE_SECURE_SETTINGS`
      (permite ligar o GPS mesmo sem Device Owner). Tudo isso continua valendo após reiniciar;
   3. **Ativar Device Owner via Shizuku** – veja abaixo.

### Device Owner (recomendado)

O Android só aceita se **não houver contas** no aparelho: remova temporariamente as contas em
*Configurações → Contas*, ative e adicione-as de volta. Pode ser pelo botão do Shizuku no app ou por um
computador com `adb`:

```sh
adb shell dpm set-device-owner io.github.alerrandrov.locmyphone/.AdminReceiver
```

Para desinstalar depois, use o botão **Remover Device Owner** no app (com Device Owner o app bloqueia a
própria desinstalação).

Toque em **Ativar proteção** e pronto.

## Atualização automática (sem loja)

Como o app não está em loja, ele se atualiza pelos **Releases** do próprio repositório:

- A cada dia (e ~2 min após iniciar) o app consulta o último release em
  `https://api.github.com/repos/<dono>/<repo>/releases/latest`.
- Se houver uma versão mais nova que a instalada:
  - com **Shizuku/root** e a opção **“Atualizar automaticamente”** ligada (aba *Acesso → Atualizações*),
    o app **baixa e instala sozinho** (`pm install` via Shizuku/root, por stdin — não precisa de loja nem
    da tela de instalação). Depois do `MY_PACKAGE_REPLACED`, a proteção volta a rodar sozinha;
  - caso contrário, **apenas avisa**: mensagem no Telegram para os administradores e uma notificação
    tocável que abre a página do release para baixar à mão.
- Verificação manual: botão **“Verificar agora”** no app, ou comando `versao`/`atualizar` no bot.

Para publicar uma atualização, crie um **release com tag `vX.Y.Z`** (o workflow abaixo anexa o APK). A
comparação é numérica por componentes, então use versões crescentes. O repositório usado fica em
*Atualizações* (padrão `AlerrandroV/loc-my-phone`).

## Build (GitHub Actions)

Todo push gera o APK em `.github/workflows/build.yml`. Push de tag `v1.0.0` cria uma Release.

**Importante:** configure uma chave de assinatura fixa, senão cada build sai com uma chave diferente e o
Android não deixa atualizar por cima (e desinstalar um Device Owner dá trabalho). Uma única vez:

```sh
keytool -genkeypair -v -keystore release.jks -alias locmyphone -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 release.jks > release.jks.b64
```

Em **Settings → Secrets and variables → Actions** do repositório crie:

| Secret | Valor |
|---|---|
| `KEYSTORE_BASE64` | conteúdo de `release.jks.b64` |
| `KEYSTORE_PASSWORD` | senha do keystore |
| `KEY_ALIAS` | `locmyphone` |
| `KEY_PASSWORD` | senha da chave |

Guarde o `release.jks` em lugar seguro e **não** o coloque no repositório.

Depois de cadastrar os secrets, o APK que já está instalado (assinado com a chave temporária) precisa ser
desinstalado **uma última vez**; a partir daí todos os builds saem com a mesma chave e instalam por cima,
mantendo as configurações. Se o app for Device Owner, antes de desinstalar rode
`adb shell dpm remove-active-admin io.github.alerrandrov.locmyphone/.AdminReceiver`.

### Termux (opcional)

Para o comando `termux`:

1. Instale o **Termux** (do [F-Droid](https://f-droid.org/packages/com.termux/) ou GitHub – a versão da
   Play Store é antiga e não funciona).
2. No Termux, rode:
   ```sh
   mkdir -p ~/.termux && echo "allow-external-apps = true" >> ~/.termux/termux.properties
   termux-reload-settings
   ```
3. Pronto: `termux <comando>` roda no ambiente do Termux (com os pacotes instalados lá) e a saída volta
   pelo Telegram.

### Apps removidos no furto

Na tela do app, seção **"Apps a remover no furto"**, toque em **Escolher apps…** e marque os apps sensíveis
(WhatsApp, apps de banco, e-mail…). Ao entrar no modo furto, eles são tratados assim:

- **Com Shizuku ativo ou root:** o app é **desinstalado** (`pm uninstall --user 0`), apagando app e dados.
  Desmarque "Desinstalar" para apenas **limpar os dados** (`pm clear`) e deslogar, sem remover.
- **Só com Device Owner (sem Shizuku/root):** os dados são apagados e o app é **ocultado**; ao sair do modo
  furto (`normal`), os ocultados reaparecem (os desinstalados, não — precisam ser reinstalados).
- **Sem nenhum desses:** não é possível remover apps de terceiros; o app avisa.

Também dá para disparar na hora com o comando `remover`. A remoção acontece uma vez ao entrar no furto.

### Acesso a notificações

Para o espelho de notificações, conceda ao app o **acesso a notificações** (botão na seção Permissões, ou
automaticamente pelo botão "Conceder todas as permissões via Shizuku"). Depois ligue o recurso no app
(seção 4b) ou pelo bot com `notificacoes on`.

A tela de configuração é feita em **Jetpack Compose + Material 3**, com **cor dinâmica (Material You)** —
ela segue a cor do papel de parede/tema do sistema no Android 12+ e tem modo claro/escuro automático. O
build de release usa **R8** (minify + shrink), então o APK fica em ~2,3 MB mesmo com o Compose.

Build local: `./gradlew assembleRelease` (precisa do Android SDK).


#### Ignorar notificações de certos apps

- No Telegram, cada notificação encaminhada tem o botão **🔕 Ignorar**, com **↩️ Desfazer** na resposta.
- Comandos: `ignorar whatsapp, instagram` (nome do app ou pacote), `designorar <app>`, `ignorados`
  (lista os ignorados e os apps que notificaram por último). Também funcionam por SMS (`PIN ignorar …`).
- No app, seção **Notificações → Ignorar apps…**: a lista começa pelos apps que notificaram por último
  (inclui serviços do sistema sem ícone).

#### Notificações organizadas em supergrupo (um tópico por app)

Tudo isso também pode ser feito pelo app, na seção **Supergrupo de notificações**: detectar o grupo,
testar, ligar a criação automática, escolher o tópico padrão e vincular apps a tópicos (informando o ID
do tópico, ou deixando em branco para o bot criar um tópico por app). Os comandos abaixo fazem o mesmo
pelo chat.

Para não misturar as notificações com os comandos no chat dos administradores:

1. Crie um grupo no Telegram, ative os **Tópicos** (Editar grupo → Tópicos) e adicione o bot como
   **administrador** (com "Gerenciar tópicos", se quiser a criação automática).
2. No grupo, envie `/grupo`. A partir daí as notificações vão para lá.
3. Crie um tópico por app (ou para um grupo de apps) e, **dentro do tópico**, envie
   `/topico whatsapp` – aceita o nome do app ou o pacote, e vários separados por vírgula
   (`/topico com.whatsapp, com.whatsapp.w4b`). De fora do tópico: `topico <ID do tópico> <app>`.
4. Opcional: `/topico auto on` – o bot cria sozinho um tópico com o nome de cada app novo.

Apps sem tópico próprio vão para o tópico **Geral** (ou o definido com `/topico padrao` dentro de um
tópico). `/topicos` lista tudo; `topico del <app>` desfaz; `grupo off` volta a mandar para os admins.
Só os administradores (cujo ID de usuário está na lista de chat IDs) podem dar comandos no grupo; os
demais membros veem as notificações, mas são ignorados pelo bot.

## Segurança

- O bot só executa comandos dos chat IDs de administrador; os demais são ignorados (os admins são avisados).
- Comandos por SMS sempre exigem o PIN, mesmo vindos de um número de administrador (número de remetente pode ser falsificado).
- Comandos por SMS exigem o PIN; `apagar` exige o PIN de novo.
- A tela de configurações pede a senha/biometria do aparelho.
- O token fica no armazenamento privado do app.
