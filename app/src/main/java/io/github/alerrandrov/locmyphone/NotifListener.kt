package io.github.alerrandrov.locmyphone

import android.app.Notification
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Espelha as notificações do aparelho no canal do Telegram. Quando ligado,
 * encaminha todas (sem filtro) – útil para ver códigos de SMS/apps de quem
 * estiver com o celular. Exige a permissão de "acesso a notificações".
 */
class NotifListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val prefs = Prefs(this)
        if (!prefs.enabled || !prefs.forwardNotifications) return
        if (sbn.packageName == packageName) return // ignora as próprias
        prefs.noteNotifApp(sbn.packageName)
        if (prefs.isIgnored(sbn.packageName)) return // app na lista de ignorados
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        val app = appLabel(sbn.packageName)
        val msg = buildString {
            append("🔔 ").append(app)
            if (title.isNotEmpty()) append("\n").append(title)
            if (text.isNotEmpty()) append("\n").append(text)
        }.take(1000)
        GuardService.start(this, GuardService.ACTION_NOTIFY) {
            it.putExtra(GuardService.EXTRA_TEXT, msg)
            it.putExtra(GuardService.EXTRA_PKG, sbn.packageName)
            it.putExtra(GuardService.EXTRA_LABEL, app)
        }
    }

    private fun appLabel(pkg: String): String = runCatching {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    companion object {
        fun component(pkg: String) = "$pkg/io.github.alerrandrov.locmyphone.NotifListener"
    }
}
