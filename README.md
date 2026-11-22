# Loc My Phone – antifurto Android

App antifurto para o seu próprio celular Android (9 ou superior). Controle remoto pelo **Telegram** quando
o aparelho tem internet e localização por **SMS** quando não tem. Sem servidor próprio, sem Google Play
Services, sem dependências externas.

## O que ele faz

| Recurso | Como |
|---|---|
| Controle remoto pela internet | Bot do Telegram (só o seu chat ID é obedecido) |
| Localização sem internet | GPS + resposta por SMS (`<PIN> local`) |
| Detecta furto | Troca/remoção do chip, N senhas erradas na tela de bloqueio, comando remoto |
| Modo furto | Bloqueia a tela, força Wi-Fi/GPS, desliga modo avião, trava atalhos rápidos, envia a posição a cada N min (Telegram ou SMS se offline) |
| Foto do intruso | Câmera frontal após senhas erradas ou por comando |
| Avisa troca de chip | Telegram + SMS enviado **pelo chip novo** ao seu número de confiança (revela o número do ladrão) |
| Sobrevive a reinício | Roda em Direct Boot: funciona mesmo antes de alguém desbloquear o aparelho |
| Fila offline | Mensagens que não saíram são reenviadas quando a internet volta |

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
sh <comando>        executa no shell (com su se houver root)
apagar <PIN>        apaga TODO o aparelho (irreversível)
```

## O que o Android permite (seja realista)

O Android bloqueia, de propósito, apps comuns de mexer em rádio. Por isso o app tem três níveis:

| Ação | App comum + admin | **Device Owner** | Root |
|---|:-:|:-:|:-:|
| Localizar, alarme, bloquear, foto, SMS, apagar | ✅ | ✅ | ✅ |
| Impedir/desligar o modo avião | ❌ | ✅ (Android 9+) | ✅ |
| Ligar Wi-Fi | ❌ | ✅ | ✅ |
| Ligar GPS | ❌ | ✅ (Android 11+) | ✅ |
| Travar atalhos rápidos com a tela bloqueada | ❌ | ✅ | – |
| Bloquear reset de fábrica / modo seguro / desinstalação | ❌ | ✅ | – |
| **Ligar dados móveis** | ❌ | ❌ | ✅ |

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

### SMS

Defina um **PIN** (≥ 4 caracteres, sem espaços) e um **número de confiança** (de alguém da família ou
seu segundo número). De qualquer celular, envie `PIN local` para o número do aparelho.

### Device Owner (recomendado)

Precisa de um computador com `adb` e depuração USB ligada. O Android só aceita se **não houver contas**
no aparelho: remova temporariamente as contas em *Configurações → Contas*, rode o comando e adicione-as de
volta.

```sh
adb shell dpm set-device-owner io.github.alerrandrov.locmyphone/.AdminReceiver
```

Para desinstalar depois, use o botão **Remover Device Owner** no app (com Device Owner o app bloqueia a
própria desinstalação).

Toque em **Ativar proteção** e pronto.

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

Build local: `./gradlew assembleRelease` (precisa do Android SDK).

## Segurança

- O bot só executa comandos do chat ID configurado; os demais são ignorados.
- Comandos por SMS exigem o PIN; `apagar` exige o PIN de novo.
- A tela de configurações pede a senha/biometria do aparelho.
- O token fica no armazenamento privado do app.
