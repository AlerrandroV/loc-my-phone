package io.github.alerrandrov.locmyphone

import java.text.Normalizer

/** Interpretador de comandos – o mesmo para Telegram e SMS. */
class Commands(private val svc: GuardService) {

    private val prefs = Prefs(svc)

    companion object {
        val HELP = """
            Comandos (no Telegram com ou sem "/"; por SMS: "<PIN> comando"):

            status – bateria, rede, SIM, modo avião…
            local – localização atual (GPS funciona sem internet)
            rastrear <min> – envia a localização a cada N minutos
            parar – para o rastreamento
            furto – ativa o MODO FURTO (bloqueia, força conexão, rastreia)
            normal – desativa o modo furto
            alarme [seg] – toca alarme no volume máximo (padrão 60s)
            silenciar – para o alarme
            bloquear – bloqueia a tela
            msg <texto> – mostra uma mensagem na tela
            foto [frente|tras] – tira foto e envia ao Telegram
            conectar – desliga modo avião e liga Wi-Fi/dados/GPS
            wifi on|off – liga/desliga Wi-Fi
            dados on|off – liga/desliga dados móveis (root)
            lanterna on|off
            sh <comando> – executa no shell (com root se houver)
            apagar <PIN> – APAGA TODO O APARELHO (irreversível)
        """.trimIndent()

        private fun normalize(s: String) =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()
    }

    fun handle(raw: String, r: GuardService.Reply) {
        val text = raw.trim()
        val cmd = normalize(text.substringBefore(' ').removePrefix("/").substringBefore('@'))
        val arg = text.substringAfter(' ', "").trim()
        val argN = normalize(arg)
        fun onOff(): Boolean? = when (argN) {
            "on", "ligar", "liga", "1", "sim" -> true
            "off", "desligar", "desliga", "0", "nao" -> false
            else -> null
        }

        when (cmd) {
            "start", "ajuda", "help", "comandos", "?" -> r.text(HELP)

            "status", "info" -> r.text(Device.status(svc))

            "local", "localizar", "onde", "loc", "locate", "gps" -> {
                if (!r.isSms) r.text("🔎 Obtendo localização…")
                r.location(Locator.current(svc))
            }

            "rastrear", "track" -> {
                val min = arg.toIntOrNull()?.coerceIn(1, 240) ?: 5
                svc.setTracking(min)
                r.text("⏱ Rastreamento a cada $min min. Use \"parar\" para encerrar.")
            }

            "parar", "stop" -> {
                svc.setTracking(0)
                r.text(if (prefs.stolen) "Rastreamento manual parado (modo furto continua enviando)." else "Rastreamento parado.")
            }

            "furto", "roubo", "roubado", "stolen", "perdido" -> {
                if (prefs.stolen) r.text("Modo furto já está ativo.")
                svc.enterStolen("comando remoto")
                if (r.isSms) r.text("MODO FURTO ativado.")
            }

            "normal", "ok", "recuperado" -> {
                svc.exitStolen()
                Alarm.stop()
                r.text("✅ Modo furto desativado.")
            }

            "alarme", "tocar", "ring", "sirene" -> {
                val sec = arg.toIntOrNull()?.coerceIn(5, 600) ?: 60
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
                val front = argN !in setOf("tras", "traseira", "back")
                val res = svc.requestPhoto(front, "📷 Foto ${if (front) "frontal" else "traseira"}")
                r.text(if (r.isSms) "$res A foto vai para o Telegram." else res)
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

            "lanterna", "flash", "luz" -> {
                val on = onOff() ?: true
                r.text("🔦 " + Device.setTorch(svc, on))
            }

            "sh", "shell", "cmd" -> {
                if (arg.isBlank()) return r.text("Uso: sh <comando>")
                val root = Root.available()
                val (code, out) = Root.run(arg, root)
                val header = "$ $arg  [${if (root) "root" else "sem root"}, saída $code]\n"
                r.text(header + out.ifBlank { "(sem saída)" }.take(if (r.isSms) 400 else 3500))
            }

            "apagar", "wipe", "formatar" -> {
                if (prefs.smsPin.length < 4 || arg != prefs.smsPin) {
                    r.text("⚠️ Para apagar TUDO envie: apagar <PIN do SMS>. Isto é irreversível.")
                } else {
                    r.text("🧨 Apagando o aparelho…")
                    Thread.sleep(3_000) // dá tempo da resposta sair
                    r.text(Enforcer.wipe(svc))
                }
            }

            else -> r.text("Comando desconhecido: \"$cmd\". Envie \"ajuda\".")
        }
    }
}
