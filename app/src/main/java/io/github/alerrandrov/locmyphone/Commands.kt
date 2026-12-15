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
            rastrear <min> – envia a posição a cada N min
            parar – para o rastreamento

            🚨 Antifurto
            furto / normal – liga/desliga o modo furto
            alarme [seg] / silenciar
            bloquear – bloqueia a tela
            msg <texto> – mensagem na tela de bloqueio
            foto [frente|tras] [flash] – foto da câmera
            audio [seg] – grava o microfone (padrão 15s)
            notificacoes on|off – espelha as notificações no Telegram
            remover – remove já os apps sensíveis configurados
            apagar <PIN> – APAGA O APARELHO (irreversível)

            👥 Administradores
            admins – lista quem controla o aparelho
            admin add tg <chat ID> – autoriza outro chat do Telegram
            admin add sms <número> – adiciona número que recebe os alertas por SMS
            admin del tg <chat ID> · admin del sms <número> – remove

            🖼 Galeria e mídia
            galeria – lista as mídias recentes
            galeria <nº> – envia a mídia nº da lista
            fotos <nº> · videos <nº> – só fotos / só vídeos

            🌐 Conectividade
            status – bateria, rede, SIM, modo avião…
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
            "galeria, notificacoes on, msg texto, admins, admin add sms NUMERO (sem numero = o seu), " +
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
            "parar" to "Parar rastreamento",
            "furto" to "Ativar modo furto",
            "normal" to "Desativar modo furto",
            "admins" to "Ver/adicionar/remover administradores",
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

            "parar", "stop" -> {
                svc.setTracking(0, "")
                r.text(if (prefs.stolen) "Rastreamento manual parado (o modo furto continua enviando)." else "Rastreamento parado.")
            }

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
                val ok = svc.tgFile(file, "sendAudio", "audio", "audio_${sec}s.m4a", "audio/mp4", "🎙 Áudio de $sec s", to = r.tgChat)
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
        return "👥 Administradores\n" +
            "Telegram (${chats.size}): " + chats.joinToString(", ").ifEmpty { "nenhum" } + "\n" +
            "SMS (${nums.size}): " + nums.joinToString(", ").ifEmpty { "nenhum" } + "\n" +
            "Comandos por SMS exigem o PIN, de qualquer número; os números da lista recebem os alertas."
    }

    private val ADMIN_USAGE = "Uso:\nadmins – lista\nadmin add tg <chat ID>\nadmin add sms <número>\n" +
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
        val value = words.drop(2).joinToString(" ").trim()
        val who = if (r.isSms) "SMS de ${r.tag}" else "chat ${r.tgChat ?: "?"}"
        val result: String = when (kind) {
            "tg", "telegram", "chat" -> {
                val id = Prefs.parseChatIds(value).firstOrNull()
                    ?: return r.text("Informe o chat ID. Ex.: admin ${if (add) "add" else "del"} tg 123456789")
                if (add) {
                    if (!prefs.addChatId(id)) return r.text("O chat $id já é administrador.")
                    // Boas-vindas ao novo admin (só chega se ele já tiver escrito ao bot).
                    val ok = svc.tg("✅ Você agora é administrador do Loc My Phone.\n\n" + HELP, MAIN_KB, id)
                    "✅ Chat $id adicionado como administrador do Telegram." +
                        if (ok) "" else "\n⚠️ Ainda não consegui escrever a ele: peça para mandar uma mensagem ao bot."
                } else {
                    if (id !in prefs.chatIds) return r.text("O chat $id não está na lista.")
                    if (prefs.chatIds.size <= 1) return r.text("⚠️ Não dá para remover o último administrador do Telegram.")
                    prefs.removeChatId(id)
                    "🗑 Chat $id removido dos administradores do Telegram."
                }
            }
            "sms", "numero", "tel", "telefone", "celular" -> {
                val number = Prefs.cleanPhone(value).ifEmpty { if (r.isSms) r.tag else "" }
                if (number.length < 3) return r.text("Informe o número. Ex.: admin ${if (add) "add" else "del"} sms +5511999999999")
                if (add) {
                    if (!prefs.addNumber(number)) return r.text("O número $number já é administrador.")
                    "✅ Número $number adicionado: passa a receber os alertas por SMS."
                } else {
                    if (!prefs.removeNumber(number)) return r.text("O número $number não está na lista.")
                    "🗑 Número $number removido dos administradores."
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
            svc.tgFile(file, "sendVideo", "video", item.name, "video/mp4", caption, to = r.tgChat)
        } else {
            svc.tgFile(file, "sendPhoto", "photo", item.name, "image/jpeg", caption, to = r.tgChat)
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
