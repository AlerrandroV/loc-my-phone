package io.github.alerrandrov.locmyphone

import android.content.Context
import android.os.Build
import rikka.shizuku.Shizuku

/**
 * Configuração única feita através do Shizuku (sem computador e sem root).
 * Tudo o que é feito aqui continua valendo depois de reiniciar, mesmo que o
 * Shizuku pare de rodar.
 */
object ShizukuSetup {
    const val REQ = 4242

    fun requestPermission(): String = when {
        !Shell.shizukuRunning() -> "Abra o app Shizuku e inicie o serviço (depuração sem fio) primeiro."
        Shell.shizukuGranted() -> "Já autorizado."
        else -> {
            Shizuku.requestPermission(REQ)
            "Autorize o Loc My Phone na janela do Shizuku."
        }
    }

    /** Concede todas as permissões que o app usa, inclusive as "restritas". */
    fun grantAll(ctx: Context): String {
        if (!Shell.shizukuGranted() && !Shell.rootAvailable()) return "Shizuku não está ativo/autorizado."
        val pkg = ctx.packageName
        val perms = buildList {
            add("android.permission.ACCESS_FINE_LOCATION")
            add("android.permission.ACCESS_COARSE_LOCATION")
            if (Build.VERSION.SDK_INT >= 29) add("android.permission.ACCESS_BACKGROUND_LOCATION")
            add("android.permission.RECEIVE_SMS")
            add("android.permission.SEND_SMS")
            add("android.permission.READ_PHONE_STATE")
            add("android.permission.CAMERA")
            add("android.permission.RECORD_AUDIO")
            if (Build.VERSION.SDK_INT >= 33) {
                add("android.permission.POST_NOTIFICATIONS")
                add("android.permission.READ_MEDIA_IMAGES")
                add("android.permission.READ_MEDIA_VIDEO")
            } else {
                add("android.permission.READ_EXTERNAL_STORAGE")
            }
            add("android.permission.WRITE_SECURE_SETTINGS")
        }
        val steps = mutableListOf<Pair<String, String>>()
        if (Build.VERSION.SDK_INT >= 33) {
            steps += "Liberar configurações restritas" to "appops set $pkg ACCESS_RESTRICTED_SETTINGS allow"
        }
        perms.forEach { steps += it.substringAfterLast('.') to "pm grant $pkg $it" }
        steps += "Sobreposição" to "appops set $pkg SYSTEM_ALERT_WINDOW allow"
        steps += "Sem otimização de bateria" to "dumpsys deviceidle whitelist +$pkg"
        steps += "Acesso a notificações" to "cmd notification allow_listener ${NotifListener.component(pkg)}"
        val a11y = A11yService.component(pkg)
        steps += "Acessibilidade" to
            "c=\$(settings get secure enabled_accessibility_services); " +
            "case \"\$c\" in *$a11y*) : ;; null|\"\") settings put secure enabled_accessibility_services $a11y ;; " +
            "*) settings put secure enabled_accessibility_services \"\$c:$a11y\" ;; esac; " +
            "settings put secure accessibility_enabled 1"
        if (!Enforcer.isAdmin(ctx)) {
            steps += "Administrador do dispositivo" to "dpm set-active-admin --user current $pkg/.AdminReceiver"
        }
        return steps.joinToString("\n") { (label, cmd) ->
            val r = Shell.run(cmd)
            (if (r.ok) "✅ " else "❌ ") + label + if (r.ok) "" else ": " + r.text.trim().take(120)
        }
    }

    /**
     * Torna o app Device Owner. O Android exige que não haja nenhuma conta
     * (Google, Samsung, etc.) cadastrada no aparelho neste momento.
     */
    fun setDeviceOwner(ctx: Context): String {
        if (Enforcer.isDeviceOwner(ctx)) return "O app já é Device Owner."
        if (!Shell.privileged()) return "Shizuku não está ativo/autorizado."
        val r = Shell.run("dpm set-device-owner ${ctx.packageName}/.AdminReceiver")
        val out = r.text.trim()
        return when {
            Enforcer.isDeviceOwner(ctx) -> "✅ Device Owner ativado! Já pode adicionar suas contas de volta."
            out.contains("accounts", ignoreCase = true) ->
                "❌ Existem contas no aparelho. Remova todas em Configurações → Contas, tente de novo e depois adicione-as de volta.\n\n$out"
            out.contains("already", ignoreCase = true) && out.contains("owner", ignoreCase = true) ->
                "❌ Já existe outro Device Owner ou perfil de trabalho neste aparelho.\n\n$out"
            else -> "❌ Falhou:\n$out"
        }
    }
}
