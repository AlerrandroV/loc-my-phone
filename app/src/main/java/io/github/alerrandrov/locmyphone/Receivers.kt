package io.github.alerrandrov.locmyphone

import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserHandle
import android.provider.Telephony

/** Liga o serviço após reiniciar (inclusive antes do primeiro desbloqueio). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> if (Prefs(ctx).enabled) GuardService.start(ctx)
        }
    }
}

/**
 * Comandos por SMS – funcionam sem internet. Formato: "<PIN> <comando>",
 * ex.: "1234 local". Só o PIN já basta para pedir a localização.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val p = Prefs(ctx)
        val pin = p.smsPin
        if (!p.enabled || pin.length < 4) return
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        msgs.groupBy { it.originatingAddress ?: "" }.forEach { (from, parts) ->
            if (from.isBlank()) return@forEach
            val body = parts.joinToString("") { it.messageBody ?: "" }.trim()
            val first = body.substringBefore(' ')
            if (!first.equals(pin, ignoreCase = true)) return@forEach
            val cmd = body.substringAfter(' ', "").trim().ifEmpty { "local" }
            GuardService.start(ctx, GuardService.ACTION_EXEC) {
                it.putExtra(GuardService.EXTRA_CMD, cmd)
                it.putExtra(GuardService.EXTRA_SMS_FROM, from)
            }
        }
    }
}

/** Código secreto no discador (*#*#562436#*#*): reabre o app mesmo com o ícone escondido. */
class SecretCodeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == "android.provider.Telephony.SECRET_CODE") Disguise.openSettings(ctx)
    }
}

/** Administrador do dispositivo: detecta senhas erradas e tentativas de desativação. */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onPasswordFailed(ctx: Context, intent: Intent, user: UserHandle) {
        val p = Prefs(ctx)
        val n = p.failedCount + 1
        p.failedCount = n
        val th = p.failedThreshold
        if (p.enabled && n >= th && (n - th) % th == 0) {
            GuardService.start(ctx, GuardService.ACTION_INTRUDER)
        }
    }

    override fun onPasswordSucceeded(ctx: Context, intent: Intent, user: UserHandle) {
        Prefs(ctx).failedCount = 0
    }

    override fun onDisableRequested(ctx: Context, intent: Intent): CharSequence {
        val p = Prefs(ctx)
        if (p.enabled) {
            // Mexida no dono (durante a manutenção) só avisa; senão reage na hora.
            if (p.reactOnTamper && !p.inMaintenance()) {
                GuardService.start(ctx, GuardService.ACTION_TAMPER) {
                    it.putExtra(GuardService.EXTRA_TEXT, "tentativa de desativar o administrador")
                }
            } else {
                GuardService.start(ctx, GuardService.ACTION_ALERT) {
                    it.putExtra(GuardService.EXTRA_TEXT, "⚠️ Alguém abriu a tela para desativar o administrador do Loc My Phone.")
                }
            }
        }
        return "Desativar o administrador desliga a proteção antifurto e dispara o alerta de furto."
    }
}
