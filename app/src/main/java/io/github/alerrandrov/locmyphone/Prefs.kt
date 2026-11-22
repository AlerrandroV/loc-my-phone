package io.github.alerrandrov.locmyphone

import android.content.Context
import android.content.SharedPreferences

/**
 * Configurações guardadas no armazenamento "device protected", que fica disponível
 * mesmo antes do primeiro desbloqueio após um reboot (Direct Boot). Assim o app
 * continua funcionando se o ladrão reiniciar o aparelho.
 */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.applicationContext
        .createDeviceProtectedStorageContext()
        .getSharedPreferences("guard", Context.MODE_PRIVATE)

    private fun str(k: String, def: String = "") = sp.getString(k, def) ?: def
    private fun putStr(k: String, v: String) = sp.edit().putString(k, v).commit()
    private fun bool(k: String, def: Boolean) = sp.getBoolean(k, def)
    private fun putBool(k: String, v: Boolean) = sp.edit().putBoolean(k, v).commit()
    private fun int(k: String, def: Int) = sp.getInt(k, def)
    private fun putInt(k: String, v: Int) = sp.edit().putInt(k, v).commit()
    private fun long(k: String, def: Long) = sp.getLong(k, def)
    private fun putLong(k: String, v: Long) = sp.edit().putLong(k, v).commit()

    // Canais
    var botToken: String get() = str("bot_token"); set(v) { putStr("bot_token", v.trim()) }
    var chatId: String get() = str("chat_id"); set(v) { putStr("chat_id", v.trim()) }
    var smsPin: String get() = str("sms_pin"); set(v) { putStr("sms_pin", v.trim()) }
    var trustedNumber: String get() = str("trusted"); set(v) { putStr("trusted", v.trim()) }

    // Estado
    var enabled: Boolean get() = bool("enabled", false); set(v) { putBool("enabled", v) }
    var stolen: Boolean get() = bool("stolen", false); set(v) { putBool("stolen", v) }
    var failedCount: Int get() = int("failed_count", 0); set(v) { putInt("failed_count", v) }
    var tgOffset: Long get() = long("tg_offset", 0L); set(v) { putLong("tg_offset", v) }
    var trackIntervalMin: Int get() = int("track_min", 0); set(v) { putInt("track_min", v) }
    var lastSmsReport: Long get() = long("last_sms", 0L); set(v) { putLong("last_sms", v) }
    var simFingerprint: String get() = str("sim_fp"); set(v) { putStr("sim_fp", v) }
    var simKnown: Boolean get() = bool("sim_known", false); set(v) { putBool("sim_known", v) }
    var lastLocation: String get() = str("last_loc"); set(v) { putStr("last_loc", v) }
    var smsQueue: String get() = str("sms_queue"); set(v) { putStr("sms_queue", v) }
    /** Número que pediu "rastrear" por SMS: recebe as posições por SMS enquanto estiver offline. */
    var trackSmsTo: String get() = str("track_sms_to"); set(v) { putStr("track_sms_to", v) }
    var commandsSetFor: String get() = str("cmds_set_for"); set(v) { putStr("cmds_set_for", v) }

    // Opções
    var autoStolenSim: Boolean get() = bool("auto_sim", true); set(v) { putBool("auto_sim", v) }
    var autoStolenFailed: Boolean get() = bool("auto_failed", true); set(v) { putBool("auto_failed", v) }
    var failedThreshold: Int get() = int("failed_th", 3); set(v) { putInt("failed_th", v.coerceIn(1, 20)) }
    var reportIntervalMin: Int get() = int("report_min", 5); set(v) { putInt("report_min", v.coerceIn(1, 120)) }
    var smsIntervalMin: Int get() = int("sms_min", 15); set(v) { putInt("sms_min", v.coerceIn(5, 240)) }
    var blockQsLocked: Boolean get() = bool("block_qs", true); set(v) { putBool("block_qs", v) }
    var blockReset: Boolean get() = bool("block_reset", false); set(v) { putBool("block_reset", v) }
    var blockAirplaneAlways: Boolean get() = bool("block_airplane", false); set(v) { putBool("block_airplane", v) }
    var forwardNotifications: Boolean get() = bool("fwd_notif", false); set(v) { putBool("fwd_notif", v) }
    /** Pacotes a remover no modo furto, separados por vírgula. */
    var wipeApps: String get() = str("wipe_apps"); set(v) { putStr("wipe_apps", v) }
    /** true = desinstalar; false = apenas limpar dados e ocultar (reversível). */
    var wipeAppsUninstall: Boolean get() = bool("wipe_uninstall", true); set(v) { putBool("wipe_uninstall", v) }

    val wipeAppList: List<String>
        get() = wipeApps.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    var lockOverlay: Boolean get() = bool("lock_overlay", false); set(v) { putBool("lock_overlay", v) }
    var lockMessage: String get() = str("lock_msg"); set(v) { putStr("lock_msg", v) }

    val telegramReady: Boolean get() = botToken.isNotBlank() && chatId.isNotBlank()
}
