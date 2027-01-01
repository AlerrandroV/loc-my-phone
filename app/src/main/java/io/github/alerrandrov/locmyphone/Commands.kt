package io.github.alerrandrov.locmyphone

import java.text.Normalizer

/**
 * Interpretador de comandos – o mesmo para os dois "bots":
 *  - SMS: funciona sem internet; respostas curtas, sem emoji, e com cópia no Telegram.
 *  - Telegram: botões, fotos, prints da tela e controle remoto completo.
 */
class Commands(private val svc: GuardService) {

    private val prefs = Prefs(svc)

    companion object {
        val HELP = """
            🤖 Loc My Phone – comandos
            (no Telegram com ou sem "/"; por SMS: "<PIN> comando")

            📍 Localização
            local – posição atual (GPS funciona sem internet)
            historico [6h|2d|90min|tudo] – trajeto das últimas horas no mapa (padrão 24h)
            historico gravar <min>|off – gravação contínua (padrão a cada 15 min)
            historico limpar · historico url <endereço da página>
            rastrear <min> – envia a posição a cada N min
            parar – para o rastreamento

            🛡 Anti-remoção
            esconder / mostrar – esconde/mostra o ícone na tela inicial
            abrirapp – abre o painel do app (útil com o ícone escondido)
            (com o ícone escondido, reabra discando *#*#562436#*#*)

            🚨 Antifurto
            furto / normal – liga/desliga o modo furto
            alarme [seg] / silenciar
            bloquear – bloqueia a tela
            msg <texto> – mensagem na tela de bloqueio
            foto [frente|tras] [flash] – foto da câmera
            audio [seg] – grava o microfone (padrão 15s)
            notificacoes on|off – espelha as notificações no Telegram
            ignorar <app> [, app2] – para de encaminhar as notificações do app
            designorar <app> · ignorados – volta a encaminhar / lista
            remover – remove já os apps sensíveis configurados
            apagar <PIN> – APAGA O APARELHO (irreversível)

            📂 Notificações em supergrupo (um tópico por app)
            grupo – (enviado no grupo) passa a mandar as notificações para ele
            grupo off – notificações voltam para o chat dos admins
            topico <app> [, app2] – (dentro do tópico) manda as notificações do app para ele
            topico <ID do tópico> <app> – o mesmo, de fora do tópico
            topico padrao – apps sem tópico caem neste tópico
            topico auto on|off – o bot cria sozinho um tópico para cada app
            topico del <app> · topicos – remove / lista

            👥 Administradores
            admins – lista quem controla o aparelho
            admin add tg <chat ID> [nome] – autoriza outro chat do Telegram
            admin add sms <número> [nome] – adiciona número que recebe os alertas por SMS
            admin del tg <chat ID> · admin del sms <número> – remove
            senhaacesso <senha>|off – senha de resgate vitalício (Telegram)
            (de qualquer conta: "acesso <senha>" vira admin fixo)

            🖼 Galeria e mídia
            galeria – lista as mídias recentes
            galeria <nº> – envia a mídia nº da lista
            fotos <nº> · videos <nº> – só fotos / só vídeos

            🌐 Conectividade
            status – bateria, rede, SIM, modo avião…
            versao / atualizar – verifica se há release novo no GitHub
            conectar – tira do modo avião, liga Wi-Fi/dados/GPS
            wifi on|off · dados on|off · lanterna on|off

            🖥 Controle da tela (Shizuku/root; ou acessibilidade)
            tela [grade] – print da tela (grade mostra coordenadas)
            toque X Y · deslizar X1 Y1 X2 Y2 · rolar cima|baixo
            clicar <texto> – clica no botão com esse texto (acessibilidade)
            lertela – lê o texto da tela atual (acessibilidade)
            digitar <texto> · tecla home|voltar|recentes|power|acordar|enter
            overlay [texto] / destravar – cobre a tela com aviso em cima de tudo
            abrir <pacote> · apps – lista apps instalados
            sh <comando> – executa no shell
            termux <comando> – executa no ambiente do Termux
        """.trimIndent()

        const val SMS_HELP = "PIN + comando: local, rastrear 10, parar, status, furto, normal, " +
            "alarme 60, silenciar, bloquear, conectar, wifi on, dados on, foto, foto flash, audio 15, " +
            "galeria, historico 6h, esconder, mostrar, abrirapp, notificacoes on, msg texto, admins, admin add sms NUMERO (sem numero = o seu), " +
            "admin del sms NUMERO, admin add tg CHATID, apagar PIN"

        /** Menu "/" do Telegram. */
        val MENU = listOf(
            "local" to "Localização atual",
            "status" to "Estado do aparelho",
            "tela" to "Print da tela",
            "foto" to "Foto da câmera frontal",
            "audio" to "Gravar o microfone",
            "galeria" to "Listar/enviar mídias da galeria",
            "notificacoes" to "Espelhar notificações no Telegram",
            "termux" to "Rodar comando no Termux",
            "alarme" to "Tocar alarme",
            "silenciar" to "Parar alarme",
            "bloquear" to "Bloquear a tela",
            "conectar" to "Forçar conexão (avião/Wi-Fi/dados/GPS)",
            "rastrear" to "Rastrear a cada N min",
            "historico" to "Trajeto das últimas horas no mapa (ex.: /historico 6h)",
            "parar" to "Parar rastreamento",
            "furto" to "Ativar modo furto",
            "normal" to "Desativar modo furto",
            "admins" to "Ver/adicionar/remover administradores",
            "grupo" to "Usar este grupo para as notificações",
            "topico" to "Mandar as notificações de um app para este tópico",
            "ignorados" to "Apps com notificações ignoradas",
            "topicos" to "Listar os tópicos de notificação",
            "ajuda" to "Lista de comandos",
        )

        /** Teclado fixo do Telegram. */
        val MAIN_KB = Telegram.replyKeyboard(
            listOf(
                listOf("📍 local", "📊 status", "🖥 tela"),
                listOf("📷 foto", "🎙 audio", "🖼 galeria"),
                listOf("🔊 alarme", "🔇 silenciar", "🔒 bloquear"),
                listOf("🌐 conectar", "❓ ajuda"),
                listOf("🚨 furto", "✅ normal"),
            ),
        )

        /** Botões que acompanham cada print da tela. */
        val SCREEN_KB = Telegram.inlineKeyboard(
            listOf(
                listOf("⬅️ Voltar" to "tecla voltar", "🏠 Home" to "tecla home", "🗂 Recentes" to "tecla recentes"),
                listOf("⬆️ Rolar" to "rolar cima", "⬇️ Rolar" to "rolar baixo", "🔄 Atualizar" to "tela"),
                listOf("💡 Acordar" to "tecla acordar", "⏻ Power" to "tecla power", "🔢 Grade" to "tela grade"),
            ),
        )

        /** Botões que acompanham os alertas. */
        val ALERT_KB = Telegram.inlineKeyboard(
            listOf(
                listOf("📍 Local" to "local", "📷 Foto" to "foto", "🖥 Tela" to "tela"),
                listOf("🔊 Alarme" to "alarme", "🔒 Bloquear" to "bloquear", "🌐 Conectar" to "conectar"),
                listOf("🚨 Furto" to "furto", "✅ Normal" to "normal"),
            ),
        )

        private fun normalize(s: String) =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()
    }

    fun handle(raw: String, r: GuardService.Reply) {
        // Remove emoji/símbolos do início (vindos dos botões) e a "/" dos comandos do Telegram.
        val text = raw.trim().dropWhile { !it.isLetterOrDigit() }.trim()
        val cmd = normalize(text.substringBefore(' ').substringBefore('@'))
        val arg = text.substringAfter(' ', "").trim()
        val argN = normalize(arg)
        val nums = arg.split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
        fun onOff(): Boolean? = when (argN) {
            "on", "ligar", "liga", "1", "sim" -> true
            "off", "desligar", "desliga", "0", "nao" -> false
            else -> null
        }

        when (cmd) {
            "start", "ajuda", "help", "comandos", "menu" ->
                if (r.isSms) r.text(SMS_HELP) else r.text(HELP, MAIN_KB)

            "versao", "atualizar", "update", "versão" -> {
                if (!r.isSms) r.text("🔄 Verificando atualizações…")
                svc.checkForUpdate(manual = true, reply = r)
            }

            "status", "info" -> r.text(
                Device.status(svc) + if (r.isSms) "" else "\n🧰 Shell: ${Shell.privilegedLabel()} · ${Shell.shizukuStatus()}",
            )

            "local", "localizar", "onde", "loc", "locate", "gps" -> {
                if (!r.isSms) r.text("🔎 Obtendo localização…")
                r.location(Locator.current(svc))
            }

            "rastrear", "track" -> {
                val min = nums.firstOrNull()?.coerceIn(1, 240) ?: 5
                svc.setTracking(min, if (r.isSms) r.tag else "")
                r.text(
                    "⏱ Rastreamento a cada $min min. Envie \"parar\" para encerrar." +
                        if (r.isSms) " Sem internet, a posicao vem por SMS a cada ${maxOf(min, prefs.smsIntervalMin)} min." else "",
                )
            }

            "historico", "trajeto", "history", "percurso" -> doHistory(r, arg, argN)

            "parar", "stop" -> {
                svc.setTracking(0, "")
                r.text(if (prefs.stolen) "Rastreamento manual parado (o modo furto continua enviando)." else "Rastreamento parado.")
            }

            "esconder", "ocultar", "disfarcar", "hide" -> {
                prefs.disguised = true
                Disguise.apply(svc, true)
                r.text("🫥 Ícone escondido da tela inicial. Reabra o app discando *#*#${Disguise.SECRET_CODE}#*#* " +
                    "ou mande \"abrirapp\".")
            }

            "mostrar", "exibir", "revelar", "show" -> {
                prefs.disguised = false
                Disguise.apply(svc, false)
                r.text("👁 Ícone de volta à tela inicial.")
            }

            "calculadora", "calc", "calculator" -> {
                val a = arg.trim()
                when {
                    a.isEmpty() -> r.text(
                        "Disfarce de calculadora: ${if (prefs.calcMode) "ligado" else "desligado"}. " +
                            "Ligue com \"calculadora <código>\" e desligue com \"calculadora off\".",
                    )
                    a.lowercase() in setOf("off", "desligar", "nao", "não", "normal", "0") -> {
                        prefs.disguiseMode = "none"
                        Disguise.refresh(svc)
                        r.text("🧮 Disfarce de calculadora desligado; ícone normal de volta.")
                    }
                    else -> {
                        val code = a.removePrefix("on").trim().ifBlank { prefs.calcSecret }
                        if (code.length < 3) {
                            r.text("Defina um código de pelo menos 3 dígitos: calculadora <código>.")
                        } else {
                            prefs.calcSecret = code
                            prefs.disguiseMode = "calculator"
                            Disguise.refresh(svc)
                            r.text("🧮 Disfarce de calculadora ligado. Abra digitando $code e \"=\" (pede a digital/PIN).")
                        }
                    }
                }
            }

            "abrirapp", "painel", "openapp", "app" -> r.text(Disguise.openSettings(svc))

            "furto", "roubo", "roubado", "stolen", "perdido" -> {
                svc.enterStolen("comando remoto")
                if (r.isSms) r.text("MODO FURTO ativado.")
            }

            "normal", "recuperado" -> {
                svc.exitStolen()
                Alarm.stop()
                r.text("✅ Modo furto desativado.")
            }

            "alarme", "tocar", "ring", "sirene" -> {
                val sec = nums.firstOrNull()?.coerceIn(5, 600) ?: 60
                Alarm.start(svc, sec)
                r.text("🔊 Alarme tocando por $sec s.")
            }

            "silenciar", "silencio", "mute" -> {
                Alarm.stop()
                r.text("🔇 Alarme parado.")
            }

            "bloquear", "lock", "travar" -> r.text(
                if (Enforcer.lock(svc)) "🔒 Tela bloqueada." else "Falhou: ative o app como administrador.",
            )

            "msg", "mensagem", "mostrar" -> {
                if (arg.isBlank()) r.text("Uso: msg <texto>")
                else {
                    Enforcer.lock(svc)
                    r.text(svc.showMessage(arg))
                }
            }

            "foto", "photo", "camera" -> {
                val words = argN.split(Regex("\\s+"))
                val back = words.any { it in setOf("tras", "traseira", "back") }
                val flash = words.any { it in setOf("flash", "luz") }
                val front = !back
                val label = "📷 Foto ${if (front) "frontal" else "traseira"}${if (flash) " c/ flash" else ""}"
                val res = svc.requestPhoto(front, label, flash && back) // flash só faz sentido na traseira
                r.text(if (r.isSms) "$res A foto vai para o Telegram quando houver internet." else res)
            }

            "fotoflash", "flashfoto" -> {
                val res = svc.requestPhoto(front = false, caption = "📷 Foto traseira c/ flash", flash = true)
                r.text(if (r.isSms) "$res A foto vai para o Telegram." else res)
            }

            // ------------------------------------------------ galeria, áudio, notificações, termux
            "galeria", "gallery", "fotos", "videos", "midias" -> doGallery(r, cmd, arg, nums)

            "audio", "gravar", "mic", "microfone", "record" -> {
                if (!Recorder.hasPermission(svc)) return r.text("Sem permissão de microfone. Conceda nas permissões (ou via Shizuku).")
                val sec = nums.firstOrNull()?.coerceIn(1, 300) ?: 15
                r.text("🎙 Gravando $sec s de áudio…")
                val (file, err) = Recorder.record(svc, sec)
                if (file == null) return r.text("Falhou: $err")
                // m4a/AAC → sendAudio (sendVoice exigiria OGG/Opus). Toca no próprio chat.
                val ok = svc.tgFile(file, "sendAudio", "audio", "audio_${sec}s.m4a", "audio/mp4", "🎙 Áudio de $sec s", to = r.tgChat, thread = r.tgThread)
                r.text(if (ok) "🎙 Áudio enviado ao Telegram." else "🎙 Áudio gravado; vai ao Telegram quando houver internet.")
            }

            "notificacoes", "notificacao", "notif", "notifications" -> {
                val on = onOff()
                if (on == null) {
                    val state = if (prefs.forwardNotifications) "LIGADO" else "desligado"
                    val access = if (svc.notifAccessOn()) "✅ acesso concedido" else "❌ falta conceder \"acesso a notificações\" (botão no app ou \"sh\" via Shizuku)"
                    return r.text("🔔 Espelho de notificações: $state\n$access\nUse: notificacoes on|off")
                }
                prefs.forwardNotifications = on
                val extra = if (on && !svc.notifAccessOn())
                    "\n⚠️ Falta conceder o \"acesso a notificações\" ao app para que funcione."
                else ""
                r.text("🔔 Espelho de notificações " + (if (on) "LIGADO." else "desligado.") + extra)
            }

            "termux", "tmux" -> {
                if (arg.isBlank()) return r.text("Uso: termux <comando>. Ex.: termux pkg list-installed")
                r.text(Termux.run(svc, arg))
            }

            "remover", "apagarapps", "removerapps" -> {
                if (prefs.wipeApps.isBlank()) return r.text("Nenhum app configurado para remoção. Escolha na tela do app (seção 'Apps a remover no furto').")
                r.text("🧹 Removendo apps sensíveis…")
                val res = AppRemover.removeAll(svc)
                r.text(res.ifBlank { "Nada a remover." })
            }

            "conectar", "aviao", "internet", "rede" -> r.text("🌐 " + Enforcer.forceConnectivity(svc).trim())

            "wifi" -> {
                val on = onOff() ?: return r.text("Uso: wifi on|off")
                r.text("📶 Wi-Fi: " + Enforcer.setWifi(svc, on))
            }

            "dados" -> {
                val on = onOff() ?: return r.text("Uso: dados on|off")
                r.text("📶 Dados móveis: " + Enforcer.setData(svc, on))
            }

            "lanterna", "flash", "luz" -> r.text("🔦 " + Device.setTorch(svc, onOff() ?: true))

            // ------------------------------------------------ controle da tela
            "tela", "print", "screenshot", "screen" -> sendScreen(r, grid = argN.startsWith("grade"))

            "toque", "tap", "tocar_em" -> {
                if (nums.size < 2) return r.text("Uso: toque X Y (veja as coordenadas com \"tela grade\")")
                screenAction(r, RemoteScreen.tap(nums[0], nums[1]))
            }

            "deslizar", "swipe" -> {
                if (nums.size < 4) return r.text("Uso: deslizar X1 Y1 X2 Y2 [ms]")
                screenAction(r, RemoteScreen.swipe(nums[0], nums[1], nums[2], nums[3], nums.getOrElse(4) { 300 }))
            }

            "rolar", "scroll" -> screenAction(r, RemoteScreen.scroll(up = argN.startsWith("cima") || argN == "up"))

            "digitar", "escrever", "type" -> {
                if (arg.isEmpty()) return r.text("Uso: digitar <texto>")
                screenAction(r, RemoteScreen.type(arg))
            }

            "tecla", "key" -> {
                if (argN.isEmpty()) return r.text("Uso: tecla home|voltar|recentes|power|acordar|enter|apagar|volume+|volume-")
                screenAction(r, RemoteScreen.key(argN))
            }

            "clicar", "click", "clique" -> {
                if (arg.isEmpty()) return r.text("Uso: clicar <texto do botão> (ex.: clicar Confirmar)")
                screenAction(r, RemoteScreen.clickText(arg))
            }

            "lertela", "ler", "readscreen" -> r.text(RemoteScreen.readScreen())

            "overlay", "avisotela", "bloquearoverlay", "cadeado" -> {
                val msg = arg.ifBlank { LockOverlay.defaultMessage(svc) }
                r.text(LockOverlay.show(svc, msg))
            }

            "destravar", "unlock", "liberar", "removeroverlay" -> r.text(LockOverlay.hide(svc))

            "abrir", "open" -> {
                if (!RemoteScreen.isSafePackage(arg)) return r.text("Uso: abrir <nome.do.pacote> (veja com \"apps\")")
                screenAction(r, RemoteScreen.open(arg), delayMs = 2_000)
            }

            "apps" -> r.text("📱 Apps instalados:\n" + RemoteScreen.listApps())

            "shizuku" -> r.text("🧰 ${Shell.shizukuStatus()}\nShell privilegiado: ${Shell.privilegedLabel()}")

            "sh", "shell", "cmd" -> {
                if (arg.isBlank()) return r.text("Uso: sh <comando>")
                val res = Shell.run(arg)
                val header = "$ $arg  [${res.backend.label}, saída ${res.code}]\n"
                r.text(header + res.text.ifBlank { "(sem saída)" }.take(if (r.isSms) 300 else 3500))
            }

            "admins", "admin", "administradores", "administrador" -> doAdmin(r, arg)

            "senhaacesso", "senharesgate", "accesspw" -> {
                val v = arg.trim()
                when {
                    v.isEmpty() -> r.text("🔐 Senha de resgate: " +
                        (if (prefs.accessPassword.length >= 4) "definida." else "desligada.") +
                        "\nDefina com: senhaacesso <senha> (mín. 4). Desligar: senhaacesso off")
                    normalize(v) in setOf("off", "desligar", "remover", "nao") -> {
                        prefs.accessPassword = ""
                        r.text("🔐 Resgate por senha DESLIGADO.")
                    }
                    v.length < 4 || v.contains(' ') -> r.text("A senha precisa ter ao menos 4 caracteres e sem espaços.")
                    else -> {
                        prefs.accessPassword = v
                        r.text("🔐 Senha de resgate definida. De qualquer conta no Telegram: \"acesso $v\" concede acesso vitalício.")
                    }
                }
            }

            "grupo", "group", "supergrupo" -> doGroup(r, argN)

            "ignorar", "ignore", "bloquearapp", "mutar" -> {
                val w = argN.substringBefore(' ')
                if (w in setOf("del", "remover", "rm", "tirar")) doIgnore(r, arg.substringAfter(' ', ""), false)
                else doIgnore(r, arg, true)
            }

            "designorar", "unignore", "reativar", "desbloquearapp", "desmutar" -> doIgnore(r, arg, false)

            "ignorados", "ignorados_lista" -> r.text(ignoredList())

            "topico", "topic", "topicos", "topics" ->
                if (cmd == "topicos" || cmd == "topics") r.text(topicList()) else doTopic(r, arg)

            "apagar", "wipe", "formatar" -> {
                if (prefs.smsPin.length < 4 || arg != prefs.smsPin) {
                    r.text("⚠️ Para apagar TUDO envie: apagar <PIN do SMS>. Isto é irreversível.")
                } else {
                    r.text("🧨 Apagando o aparelho…")
                    Thread.sleep(5_000) // dá tempo da resposta sair
                    r.text(Enforcer.wipe(svc))
                }
            }

            else -> r.text("Comando desconhecido: \"$cmd\". Envie \"ajuda\".")
        }
    }

    // ------------------------------------------------------------ administradores

    private fun adminList(): String {
        val chats = prefs.chatIds
        val nums = prefs.trustedNumbers
        fun fmt(v: List<String>) = if (v.isEmpty()) "nenhum"
            else v.joinToString("\n") { "  • " + prefs.adminLabel(it) }
        return "👥 Administradores\n\n" +
            "📨 Telegram (${chats.size}):\n" + fmt(chats) + "\n\n" +
            "📱 SMS (${nums.size}):\n" + fmt(nums) + "\n\n" +
            "Comandos por SMS exigem o PIN, de qualquer número; os números da lista recebem os alertas."
    }

    private val ADMIN_USAGE = "Uso:\nadmins – lista\nadmin add tg <chat ID> [nome]\nadmin add sms <número> [nome]\n" +
        "admin del tg <chat ID>\nadmin del sms <número>"

    /**
     * admin [lista] | admin add|del tg|sms <valor>. Por SMS, "admin add sms" sem número
     * adiciona o próprio remetente. Toda mudança é avisada a todos os administradores.
     */
    private fun doAdmin(r: GuardService.Reply, arg: String) {
        val words = arg.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val op = words.getOrNull(0)?.let { normalize(it) }
        if (op == null || op in setOf("lista", "list", "listar", "ver")) return r.text(adminList())
        val add = when (op) {
            "add", "adicionar", "add+", "+", "novo", "incluir" -> true
            "del", "rm", "remover", "remove", "-", "tirar", "excluir" -> false
            else -> return r.text(ADMIN_USAGE)
        }
        val kind = words.getOrNull(1)?.let { normalize(it) }
        // Depois do tipo vem o valor (ID/número) e, no "add", o nome (o resto da frase).
        val rest = words.drop(2)
        val who = if (r.isSms) "SMS de ${r.tag}" else "chat ${r.tgChat ?: "?"}"
        val result: String = when (kind) {
            "tg", "telegram", "chat" -> {
                val id = rest.firstOrNull()?.let { Prefs.parseChatIds(it).firstOrNull() }
                    ?: return r.text("Informe o chat ID. Ex.: admin ${if (add) "add" else "del"} tg 123456789 Pai")
                val name = rest.drop(1).joinToString(" ").trim()
                if (add) {
                    val isNew = prefs.addChatId(id, name)
                    val label = prefs.adminLabel(id)
                    // Boas-vindas ao novo admin (só chega se ele já tiver escrito ao bot).
                    val ok = svc.tg("✅ Você agora é administrador do Loc My Phone.\n\n" + HELP, MAIN_KB, id)
                    (if (isNew) "✅ Telegram: $label adicionado." else "✏️ Telegram: nome atualizado para $label.") +
                        if (ok) "" else "\n⚠️ Ainda não consegui escrever a ele: peça para mandar uma mensagem ao bot."
                } else {
                    if (id !in prefs.chatIds) return r.text("O chat $id não está na lista.")
                    if (prefs.chatIds.size <= 1) return r.text("⚠️ Não dá para remover o último administrador do Telegram.")
                    val label = prefs.adminLabel(id)
                    prefs.removeChatId(id)
                    "🗑 Telegram: $label removido."
                }
            }
            "sms", "numero", "tel", "telefone", "celular" -> {
                val number = rest.firstOrNull()?.let { Prefs.cleanPhone(it) }?.takeIf { it.length >= 3 }
                    ?: (if (r.isSms) r.tag else "")
                if (number.length < 3) return r.text("Informe o número. Ex.: admin ${if (add) "add" else "del"} sms +5511999999999 Esposa")
                val name = rest.drop(1).joinToString(" ").trim()
                if (add) {
                    val isNew = prefs.addNumber(number, name)
                    val label = prefs.adminLabel(Prefs.cleanPhone(number))
                    if (isNew) "✅ SMS: $label passa a receber os alertas."
                    else "✏️ SMS: nome atualizado para $label."
                } else {
                    val label = prefs.adminLabel(Prefs.cleanPhone(number))
                    if (!prefs.removeNumber(number)) return r.text("O número $number não está na lista.")
                    "🗑 SMS: $label removido."
                }
            }
            else -> return r.text(ADMIN_USAGE)
        }
        r.text(result + "\n\n" + adminList())
        // Os outros admins ficam sabendo de qualquer mudança (quem pediu já recebeu acima).
        if (r.isSms) return // a resposta por SMS já é copiada a todos no Telegram
        val others = prefs.chatIds.filter { it != r.tgChat }
        others.forEach { svc.tg("👥 Mudança de administradores ($who):\n$result", to = it) }
    }

    // ------------------------------------------------------------ histórico de localização

    private fun doHistory(r: GuardService.Reply, arg: String, argN: String) {
        when {
            argN in setOf("limpar", "apagar", "zerar", "clear") -> {
                LocHistory.clear(svc)
                return r.text("🗺 Histórico de localização apagado.")
            }
            argN.startsWith("url") -> {
                val url = arg.substringAfter(' ', "").trim()
                if (url.isEmpty()) return r.text("🗺 Página do mapa: ${prefs.mapPageUrl}\nPara trocar: historico url https://…")
                if (!url.startsWith("https://")) return r.text("O endereço precisa começar com https://")
                prefs.mapPageUrl = url
                return r.text("🗺 Página do mapa: ${prefs.mapPageUrl}")
            }
        }
        // historico gravar <min>|off – gravação contínua (com ou sem internet)
        if (argN.startsWith("gravar") || argN.startsWith("intervalo")) {
            val v = normalize(arg.substringAfter(' ', "").trim())
            val min = when {
                v in setOf("off", "desligar", "0", "nao") -> 0
                v.toIntOrNull() != null -> v.toInt()
                else -> return r.text("📍 Gravação contínua: " + recordingLabel() +
                    "\nUse: historico gravar <minutos> (5 a 240) ou historico gravar off")
            }
            svc.setHistInterval(min)
            return r.text("📍 Gravação contínua do histórico: " + recordingLabel() + ".")
        }

        // Período: "6", "6h", "90min", "2d", "tudo". Sem nada = últimas 24 h.
        val all = argN in setOf("tudo", "all", "todo", "completo")
        val seconds: Long = if (all) Long.MAX_VALUE / 4 else parsePeriod(argN)
            ?: return r.text("Uso: historico [horas] – ex.: historico 6, historico 6h, historico 90min, " +
                "historico 2d, historico tudo")
        val label = if (all) "todo o histórico" else "últimas " + periodLabel(seconds)
        val pts = if (all) LocHistory.points(svc) else LocHistory.since(svc, seconds)
        if (pts.isEmpty()) {
            return r.text("🗺 Nenhuma posição gravada em $label.\nGravação contínua: ${recordingLabel()}" +
                if (prefs.histIntervalMin == 0) " (ligue com: historico gravar 15)" else "")
        }
        if (r.isSms) {
            // Link com os pontos mais recentes que cabem num SMS (até 3 partes).
            val link = LocHistory.latestLink(prefs.mapPageUrl, pts, 400)
            svc.sendTrail(pts, "🗺 Histórico ($label) pedido por SMS de ${r.tag}", null)
            return r.text(if (link != null) "Trajeto ($label): $link" else "Historico grande demais para SMS; enviado ao Telegram.")
        }
        svc.sendTrail(pts, "🗺 Histórico de localização – $label", r.tgChat, r.tgThread)
    }

    private fun recordingLabel() =
        prefs.histIntervalMin.let { if (it > 0) "a cada $it min" else "desligada" }

    /** "6" = 6 h; aceita sufixos min/m, h, d. Retorna segundos. */
    private fun parsePeriod(s: String): Long? {
        if (s.isBlank()) return 24 * 3600L
        val m = Regex("^(\\d{1,4})\\s*(min|m|minutos?|h|horas?|d|dias?)?$").find(s.trim()) ?: return null
        val n = m.groupValues[1].toLong().coerceAtLeast(1)
        return when (m.groupValues[2].firstOrNull()) {
            'm' -> n * 60
            'd' -> n * 86400
            else -> n * 3600
        }
    }

    private fun periodLabel(sec: Long): String = when {
        sec % 86400 == 0L -> "${sec / 86400} d"
        sec % 3600 == 0L -> "${sec / 3600} h"
        else -> "${sec / 60} min"
    }

    // ------------------------------------------------------------ notificações ignoradas

    private fun ignoredList(): String {
        val ign = prefs.notifIgnored
        val recent = prefs.recentNotifApps.filter { it !in ign }.take(10)
        return buildString {
            append("🔕 Notificações ignoradas (${ign.size}):")
            if (ign.isEmpty()) append(" nenhuma")
            ign.forEach { append("\n• ").append(appLabel(it)).append(" (").append(it).append(")") }
            if (recent.isNotEmpty()) {
                append("\n\nNotificaram por último: ")
                append(recent.joinToString(", ") { "${appLabel(it)} ($it)" })
            }
            append("\n\nUse: ignorar <app> · designorar <app>")
        }
    }

    private fun doIgnore(r: GuardService.Reply, text: String, add: Boolean) {
        if (text.isBlank()) return r.text(ignoredList())
        val (pkgs, errors) = resolveApps(text)
        val changed = if (add) prefs.ignoreApps(pkgs) else prefs.unignoreApps(pkgs)
        val same = pkgs - changed.toSet()
        val msg = buildString {
            if (changed.isNotEmpty()) {
                append(if (add) "🔕 Não vou mais encaminhar as notificações de: " else "🔔 Voltando a encaminhar: ")
                append(changed.joinToString(", ") { appLabel(it) })
            }
            if (same.isNotEmpty()) {
                append(if (add) "\nJá estavam ignorados: " else "\nNão estavam ignorados: ")
                append(same.joinToString(", ") { appLabel(it) })
            }
            errors.forEach { append("\n⚠️ ").append(it) }
        }.trim().ifEmpty { "Nada mudou." }
        // Botão para desfazer (quando cabe no limite de 64 bytes do Telegram).
        val undo = changed.singleOrNull()?.let { (if (add) "designorar " else "ignorar ") + it }?.takeIf { it.length <= 64 }
        if (undo != null && !r.isSms) r.text(msg, Telegram.inlineKeyboard(listOf(listOf("↩️ Desfazer" to undo))))
        else r.text(msg)
    }

    // ------------------------------------------------------------ supergrupo e tópicos

    private fun isGroup(chat: String?) = chat != null && chat.startsWith("-")

    private fun doGroup(r: GuardService.Reply, argN: String) {
        when {
            argN in setOf("off", "desligar", "remover", "sair", "nao") -> {
                prefs.notifGroup = ""
                r.text("📂 Supergrupo desligado: as notificações voltam para o chat dos administradores.")
            }
            Prefs.parseChatIds(argN).size == 1 && argN.startsWith("-") -> {
                prefs.notifGroup = argN
                r.text("📂 Notificações vão para o grupo $argN.\n" + topicList())
            }
            isGroup(r.tgChat) -> {
                prefs.notifGroup = r.tgChat!!
                val warn = if (r.tgForum) "" else "\n⚠️ Este grupo não está com os tópicos ativados " +
                    "(Editar grupo → Tópicos). Sem isso tudo cai no mesmo chat."
                r.text("📂 Este grupo passa a receber as notificações.$warn\n\n" +
                    "Agora crie um tópico para cada app e, dentro dele, envie: /topico <app> (ex.: /topico whatsapp). " +
                    "Ou ligue a criação automática: /topico auto on" +
                    if (prefs.forwardNotifications) "" else "\n\nObs.: o espelho está desligado. Ligue com /notificacoes on")
            }
            else -> r.text(
                "📂 Supergrupo: " + prefs.notifGroup.ifBlank { "nenhum (notificações vão para os admins)" } +
                    "\nPara configurar: adicione o bot a um supergrupo com tópicos, como administrador, e envie /grupo lá dentro.",
            )
        }
    }

    private fun appLabel(pkg: String): String = runCatching {
        val pm = svc.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    /**
     * Converte o texto em pacotes. Itens separados por vírgula; cada item é um pacote
     * (tem ".") ou o nome do app (ex.: "whatsapp", "mercado pago").
     * Retorna (pacotes, erros).
     */
    private fun resolveApps(text: String): Pair<List<String>, List<String>> {
        val pkgs = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val installed by lazy {
            runCatching { svc.packageManager.getInstalledApplications(0) }.getOrDefault(emptyList())
                .map { it.packageName to normalize(svc.packageManager.getApplicationLabel(it).toString()) }
        }
        for (piece in text.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val words = piece.split(Regex("\\s+"))
            if (words.all { it.contains('.') }) {
                words.forEach { if (RemoteScreen.isSafePackage(it)) pkgs += it else errors += "pacote inválido: $it" }
                continue
            }
            val q = normalize(piece)
            val exact = installed.filter { it.second == q }
            val found = exact.ifEmpty { installed.filter { it.second.contains(q) } }
            when {
                found.size == 1 -> pkgs += found[0].first
                found.isEmpty() -> errors += "nenhum app com o nome \"$piece\""
                else -> errors += "\"$piece\" é ambíguo: " +
                    found.take(6).joinToString(", ") { it.first } + " – use o nome do pacote"
            }
        }
        return pkgs.distinct() to errors
    }

    private fun topicList(): String {
        val group = prefs.notifGroup
        val topics = prefs.notifTopics
        return buildString {
            append("📂 Supergrupo: ").append(group.ifBlank { "nenhum (notificações vão para os admins)" })
            append("\nEspelho de notificações: ").append(if (prefs.forwardNotifications) "ligado" else "desligado")
            append("\nTópico padrão: ").append(prefs.notifDefaultTopic.takeIf { it > 0 }?.toString() ?: "Geral")
            append("\nCriação automática de tópicos: ").append(if (prefs.notifAutoTopic) "ligada" else "desligada")
            if (topics.isEmpty()) append("\n\nNenhum app com tópico próprio.")
            else {
                append("\n\nApps → tópico:")
                topics.entries.sortedBy { it.value }.forEach { (pkg, t) ->
                    append("\n• ").append(appLabel(pkg)).append(" (").append(pkg).append(") → ").append(t)
                }
            }
        }
    }

    private val TOPIC_USAGE = "Uso (dentro do tópico do grupo):\n/topico <app> [, outro app]\n" +
        "De fora: topico <ID do tópico> <app>\ntopico padrao [ID] · topico auto on|off\n" +
        "topico del <app> · topico limpar · topicos"

    private fun doTopic(r: GuardService.Reply, arg: String) {
        val first = arg.substringBefore(' ').let { normalize(it) }
        val rest = arg.substringAfter(' ', "").trim()
        if (arg.isBlank() || first in setOf("lista", "listar", "ver")) return r.text(topicList() + "\n\n" + TOPIC_USAGE)

        // Comando enviado num grupo diferente do configurado: avisa em vez de misturar.
        if (isGroup(r.tgChat)) {
            if (prefs.notifGroup.isBlank()) prefs.notifGroup = r.tgChat!!
            else if (prefs.notifGroup != r.tgChat) {
                return r.text("⚠️ As notificações estão configuradas para outro grupo (${prefs.notifGroup}). " +
                    "Envie /grupo aqui para usar este.")
            }
        }

        when (first) {
            "auto", "automatico" -> {
                val on = when (normalize(rest)) {
                    "on", "ligar", "liga", "1", "sim" -> true
                    "off", "desligar", "desliga", "0", "nao" -> false
                    else -> return r.text("Uso: topico auto on|off")
                }
                if (on && prefs.notifGroup.isBlank()) return r.text("Configure o grupo antes: envie /grupo dentro dele.")
                prefs.notifAutoTopic = on
                return r.text(
                    if (on) "📂 Criação automática ligada: cada app novo ganha um tópico com o nome dele. " +
                        "O bot precisa ser admin do grupo com a permissão \"Gerenciar tópicos\"."
                    else "📂 Criação automática desligada: apps sem tópico vão para o tópico padrão.",
                )
            }
            "padrao", "geral", "default" -> {
                val id = rest.toLongOrNull() ?: r.tgThread ?: 0L
                prefs.notifDefaultTopic = id
                return r.text("📂 Apps sem tópico próprio vão para " + if (id > 0) "o tópico $id." else "o tópico Geral.")
            }
            "del", "remover", "rm", "tirar", "excluir" -> {
                val (pkgs, errors) = resolveApps(rest)
                if (pkgs.isEmpty() && errors.isEmpty()) return r.text("Uso: topico del <app>")
                val removed = pkgs.filter { prefs.removeTopic(it) }
                val notMapped = pkgs - removed.toSet()
                return r.text(buildString {
                    if (removed.isNotEmpty()) append("🗑 Sem tópico próprio agora: ").append(removed.joinToString(", ") { appLabel(it) })
                    if (notMapped.isNotEmpty()) append("\nNão tinham tópico: ").append(notMapped.joinToString(", "))
                    errors.forEach { append("\n⚠️ ").append(it) }
                }.trim())
            }
            "limpar", "clear", "zerar" -> {
                prefs.clearTopics()
                return r.text("📂 Todos os vínculos de app → tópico foram removidos.")
            }
        }

        // topico [ID] <apps>
        val explicit = first.toLongOrNull()
        val thread = explicit ?: r.tgThread
        val appsText = if (explicit != null) rest else arg
        if (thread == null || thread <= 0) {
            return r.text("Envie o comando dentro do tópico do grupo, ou informe o ID: topico <ID do tópico> <app>.\n" +
                "(O ID aparece no link de uma mensagem do tópico: t.me/c/<grupo>/<ID do tópico>/<msg>)")
        }
        if (prefs.notifGroup.isBlank()) return r.text("Configure o grupo antes: envie /grupo dentro dele.")
        val (pkgs, errors) = resolveApps(appsText)
        if (pkgs.isEmpty()) {
            return r.text((errors.joinToString("\n") { "⚠️ $it" } + "\n\n" + TOPIC_USAGE).trim())
        }
        pkgs.forEach { prefs.setTopic(it, thread) }
        r.text(buildString {
            append("📂 Notificações de ").append(pkgs.joinToString(", ") { "${appLabel(it)} ($it)" })
            append(" vão para o tópico ").append(thread).append(".")
            errors.forEach { append("\n⚠️ ").append(it) }
            if (!prefs.forwardNotifications) append("\nObs.: o espelho está desligado. Ligue com /notificacoes on")
        })
    }

    /** Limite de upload de bot do Telegram. */
    private val TG_MAX = 50L * 1024 * 1024

    private fun doGallery(r: GuardService.Reply, cmd: String, arg: String, nums: List<Int>) {
        if (!Gallery.hasPermission(svc)) return r.text("Sem permissão para ler a galeria. Conceda nas permissões (ou via Shizuku).")
        val type: Boolean? = when (cmd) { "videos" -> true; "fotos" -> false; else -> null }
        // Sem número: lista as mídias recentes.
        if (nums.isEmpty()) {
            return r.text(Gallery.listText(Gallery.recent(svc, type, 20)))
        }
        val item = Gallery.get(svc, type, nums.first() - 1)
            ?: return r.text("Não achei a mídia nº ${nums.first()}. Use \"galeria\" para ver a lista.")
        if (item.size > TG_MAX) {
            return r.text("⚠️ ${item.name} tem ${Gallery.humanSize(item.size)} (acima do limite de 50 MB do Telegram). Não dá para enviar pelo bot.")
        }
        val file = Gallery.copyToTemp(svc, item) ?: return r.text("Falhou ao ler o arquivo.")
        val caption = "${if (item.video) "🎬" else "📷"} ${item.name} · ${Gallery.humanSize(item.size)}"
        val ok = if (item.video) {
            svc.tgFile(file, "sendVideo", "video", item.name, "video/mp4", caption, to = r.tgChat, thread = r.tgThread)
        } else {
            svc.tgFile(file, "sendPhoto", "photo", item.name, "image/jpeg", caption, to = r.tgChat, thread = r.tgThread)
        }
        r.text(if (ok) "Enviado ao Telegram: ${item.name}" else "Vai ao Telegram quando houver internet: ${item.name}")
    }

    private fun sendScreen(r: GuardService.Reply, grid: Boolean) {
        val (jpeg, caption) = RemoteScreen.screenshot(grid)
        if (jpeg == null) r.text(caption) else r.photo(jpeg, caption, SCREEN_KB)
    }

    /** Executa a ação e, no Telegram, devolve um print atualizado para continuar navegando. */
    private fun screenAction(r: GuardService.Reply, result: String, delayMs: Long = 900) {
        val ok = !result.startsWith("Falhou") && !result.startsWith("Controle") && !result.startsWith("Tecla desconhecida")
        if (!ok || r.isSms) return r.text(result)
        Thread.sleep(delayMs)
        val (jpeg, caption) = RemoteScreen.screenshot(grid = false)
        if (jpeg == null) r.text(result) else r.photo(jpeg, "$result\n$caption", SCREEN_KB)
    }
}
