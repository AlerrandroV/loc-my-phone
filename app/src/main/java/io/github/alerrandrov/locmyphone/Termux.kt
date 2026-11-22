package io.github.alerrandrov.locmyphone

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Integração com o Termux pela API oficial RUN_COMMAND.
 *
 * Requisitos no aparelho (uma vez):
 *  1. Instalar o Termux (de preferência pelo F-Droid/GitHub, não da Play Store).
 *  2. Em ~/.termux/termux.properties, definir: allow-external-apps = true
 *     e rodar `termux-reload-settings`.
 *
 * O comando roda em segundo plano no ambiente do Termux (com os pacotes
 * instalados lá) e a saída volta por um PendingIntent, que encaminhamos ao Telegram.
 */
object Termux {
    private const val PKG = "com.termux"
    private const val SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION = "com.termux.RUN_COMMAND"
    private const val BASH = "/data/data/com.termux/files/usr/bin/bash"
    private const val WORKDIR = "/data/data/com.termux/files/home"

    // Chaves do bundle de resultado da API do Termux.
    const val RESULT_BUNDLE = "result"
    private const val R_STDOUT = "stdout"
    private const val R_STDERR = "stderr"
    private const val R_EXIT = "exitCode"
    private const val R_ERRMSG = "errmsg"

    fun installed(ctx: Context): Boolean = runCatching {
        ctx.packageManager.getPackageInfo(PKG, 0); true
    }.getOrDefault(false)

    /** Dispara o comando. Retorna a mensagem de status imediata (a saída vem depois). */
    fun run(ctx: Context, command: String): String {
        if (!installed(ctx)) return "Termux não está instalado."
        val resultPi = PendingIntent.getBroadcast(
            ctx, command.hashCode(),
            Intent(ctx, TermuxResultReceiver::class.java),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val i = Intent().apply {
            component = ComponentName(PKG, SERVICE)
            action = ACTION
            putExtra("com.termux.RUN_COMMAND_PATH", BASH)
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", command))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", WORKDIR)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
            putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", resultPi)
        }
        return try {
            ctx.startForegroundService(i)
            "⏳ Termux executando: $command\n(a saída chega em seguida)"
        } catch (e: Exception) {
            "Falhou ao chamar o Termux: ${e.message}\n" +
                "Confirme que o Termux está instalado e que allow-external-apps = true."
        }
    }

    fun formatResult(bundle: Bundle?, command: String): String {
        if (bundle == null) return "Termux: resultado vazio."
        val stdout = bundle.getString(R_STDOUT, "").trim()
        val stderr = bundle.getString(R_STDERR, "").trim()
        val exit = bundle.getInt(R_EXIT, -1)
        val errmsg = bundle.getString(R_ERRMSG, "").trim()
        return buildString {
            append("🐧 Termux [saída $exit]\n")
            if (stdout.isNotEmpty()) append(stdout.take(3500))
            if (stderr.isNotEmpty()) append("\n⚠️ stderr:\n").append(stderr.take(500))
            if (errmsg.isNotEmpty()) append("\n❌ ").append(errmsg.take(300))
            if (stdout.isEmpty() && stderr.isEmpty() && errmsg.isEmpty()) append("(sem saída)")
        }
    }
}

/** Recebe a saída do comando do Termux e encaminha ao Telegram. */
class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val bundle = intent.getBundleExtra(Termux.RESULT_BUNDLE)
        val text = Termux.formatResult(bundle, "")
        GuardService.start(ctx, GuardService.ACTION_TERMUX_RESULT) {
            it.putExtra(GuardService.EXTRA_TEXT, text)
        }
    }
}
