package io.github.alerrandrov.locmyphone

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Controla como o app aparece na gaveta de apps, ligando/desligando "activity-alias":
 *   - .Launcher     -> abre a MainActivity com o ícone/nome do Loc My Phone (padrão);
 *   - .CalcLauncher -> abre a CalculatorActivity com cara de "Calculadora" (disfarce).
 *
 * Estados possíveis (ver [refresh]):
 *   - escondido (Prefs.disguised): nenhum ícone na gaveta;
 *   - calculadora (Prefs.calcMode): só o ícone de Calculadora;
 *   - normal: só o ícone do Loc My Phone.
 *
 * A MainActivity continua existindo, então o app pode ser reaberto por:
 *   - código secreto no discador: *#*#562436#*#*  (562436 = "LOCMP" no teclado);
 *   - comando "abrirapp" no Telegram ou "<PIN> abrirapp" por SMS;
 *   - no modo calculadora, digitando a sequência secreta e "=" (pede a digital).
 */
object Disguise {
    const val SECRET_CODE = "562436"

    private fun main(ctx: Context) = ComponentName(ctx, "${ctx.packageName}.Launcher")
    private fun calc(ctx: Context) = ComponentName(ctx, "${ctx.packageName}.CalcLauncher")

    private fun set(ctx: Context, cn: ComponentName, enabled: Boolean) {
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        runCatching {
            ctx.packageManager.setComponentEnabledSetting(cn, state, PackageManager.DONT_KILL_APP)
        }
    }

    /** Reaplica o estado do ícone a partir das preferências. */
    fun refresh(ctx: Context) {
        val p = Prefs(ctx)
        val hidden = p.disguised
        val calcMode = p.calcMode
        set(ctx, main(ctx), enabled = !hidden && !calcMode)
        set(ctx, calc(ctx), enabled = !hidden && calcMode)
    }

    /** Compatível com os chamadores antigos: ajusta "escondido" e reaplica tudo. */
    fun apply(ctx: Context, hidden: Boolean) {
        if (Prefs(ctx).disguised != hidden) Prefs(ctx).disguised = hidden
        refresh(ctx)
    }

    fun isHidden(ctx: Context): Boolean = runCatching {
        ctx.packageManager.getComponentEnabledSetting(main(ctx)) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED && !Prefs(ctx).calcMode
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
