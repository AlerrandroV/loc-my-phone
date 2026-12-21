package io.github.alerrandrov.locmyphone

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Esconde ou mostra o ícone do app na tela inicial, ligando/desligando o
 * "activity-alias" .Launcher (a entrada da gaveta de apps). A MainActivity em si
 * continua existindo, então o app pode ser reaberto por:
 *   - código secreto no discador: *#*#562436#*#*  (562436 = "LOCMP" no teclado);
 *   - comando "abrirapp" no Telegram ou "<PIN> abrirapp" por SMS.
 *
 * Esconder o ícone é a defesa mais simples contra um ladrão casual: ele não
 * desinstala o que não encontra. Não substitui o Device Owner (ver README).
 */
object Disguise {
    const val SECRET_CODE = "562436"

    private fun alias(ctx: Context) = ComponentName(ctx, "${ctx.packageName}.Launcher")

    fun apply(ctx: Context, hidden: Boolean) {
        val state = if (hidden) PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        else PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        runCatching {
            ctx.packageManager.setComponentEnabledSetting(alias(ctx), state, PackageManager.DONT_KILL_APP)
        }
    }

    fun isHidden(ctx: Context): Boolean = runCatching {
        ctx.packageManager.getComponentEnabledSetting(alias(ctx)) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }.getOrDefault(false)

    /** Abre a tela de configurações do app (usado pelo código secreto e pelos comandos). */
    fun openSettings(ctx: Context): String = try {
        ctx.startActivity(
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        "Abrindo o painel do Loc My Phone…"
    } catch (e: Exception) {
        "Falhou ao abrir: ${e.message}"
    }
}
