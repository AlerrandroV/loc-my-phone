package io.github.alerrandrov.locmyphone

import android.content.Context
import android.content.pm.PackageManager

/**
 * Remoção dos apps sensíveis (mensagens, banco…) quando o aparelho é dado como furtado.
 *
 * Estratégia por app, na ordem do mais eficaz para o disponível:
 *  1. Shizuku/root: `pm uninstall --user 0` – desinstala o app e apaga os dados.
 *     (ou `pm clear` se o dono preferir apenas deslogar sem remover).
 *  2. Device Owner (sem shell): limpa os dados e oculta o app. Reversível ao sair do furto,
 *     e sobrevive a reinício porque o Device Owner é permanente.
 */
object AppRemover {

    fun label(ctx: Context, pkg: String): String = runCatching {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    fun installed(ctx: Context, pkg: String): Boolean = runCatching {
        ctx.packageManager.getApplicationInfo(pkg, 0); true
    }.getOrDefault(false)

    /** Remove todos os apps configurados; retorna um relatório linha a linha. */
    fun removeAll(ctx: Context): String {
        val pkgs = Prefs(ctx).wipeAppList
        if (pkgs.isEmpty()) return ""
        return pkgs.joinToString("\n") { remove(ctx, it) }
    }

    fun remove(ctx: Context, pkg: String): String {
        val name = label(ctx, pkg)
        if (!installed(ctx, pkg)) return "• $name: já ausente"
        val uninstall = Prefs(ctx).wipeAppsUninstall

        // 1. Shell privilegiado (Shizuku ou root).
        if (Shell.privileged()) {
            val r = if (uninstall) Shell.run("pm uninstall --user 0 $pkg")
            else Shell.run("pm clear $pkg")
            if (r.ok) return "• $name: " + (if (uninstall) "desinstalado" else "dados apagados") + " (${Shell.privilegedLabel()})"
        }

        // 2. Device Owner, sem shell: limpa os dados e oculta.
        if (Enforcer.isDeviceOwner(ctx)) {
            val r = Enforcer.hideAndClear(ctx, pkg)
            if (r) return "• $name: dados apagados e app oculto (Device Owner)"
        }

        return "• $name: ❌ sem privilégio para remover (precisa Shizuku ativo, root ou Device Owner)"
    }

    /** Desfaz a ocultação feita pelo Device Owner (ao sair do modo furto). */
    fun restoreHidden(ctx: Context) {
        if (!Enforcer.isDeviceOwner(ctx)) return
        Prefs(ctx).wipeAppList.forEach { Enforcer.setHidden(ctx, it, false) }
    }
}
