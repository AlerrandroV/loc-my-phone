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
    /**
     * Chat IDs de administradores do Telegram, separados por vírgula (a mesma chave de
     * quando só havia um, então configurações antigas continuam valendo).
     */
    var chatId: String
        get() = str("chat_id")
        set(v) { putStr("chat_id", parseChatIds(v).joinToString(", ")) }
    var smsPin: String get() = str("sms_pin"); set(v) { putStr("sms_pin", v.trim()) }
    /**
     * Senha de resgate do Telegram: de QUALQUER conta, enviar "acesso <senha>" ao bot concede
     * acesso vitalício (vira administrador fixo). Útil se o dono perder acesso às contas de admin.
     * Vazia = recurso desligado.
     */
    var accessPassword: String get() = str("access_pw"); set(v) { putStr("access_pw", v.trim()) }
    /** Números de administradores (recebem os alertas por SMS), separados por vírgula. */
    var trustedNumber: String
        get() = str("trusted")
        set(v) { putStr("trusted", parsePhones(v).joinToString(", ")) }

    val chatIds: List<String> get() = parseChatIds(chatId)
    val trustedNumbers: List<String> get() = parsePhones(trustedNumber)
    /** Primeiro número da lista (exibido como contato do dono na tela). */
    val primaryNumber: String get() = trustedNumbers.firstOrNull() ?: ""

    fun isAdminChat(chat: String) = chat in chatIds
    fun isAdminNumber(number: String) = trustedNumbers.any { samePhone(it, number) }

    // --- Nomes dos administradores (opcionais), guardados por valor (chat ID ou número) ---
    private var adminNamesJson: String get() = str("admin_names"); set(v) { putStr("admin_names", v) }

    private fun namesMap(): MutableMap<String, String> {
        val o = runCatching { org.json.JSONObject(adminNamesJson.ifBlank { "{}" }) }.getOrDefault(org.json.JSONObject())
        val m = mutableMapOf<String, String>()
        o.keys().forEach { m[it] = o.optString(it) }
        return m
    }

    private fun saveNames(m: Map<String, String>) {
        adminNamesJson = org.json.JSONObject(m as Map<*, *>).toString()
    }

    /** Nome dado a um administrador (chat ID exato, ou número por comparação flexível). */
    fun adminName(value: String): String? {
        namesMap()[value]?.takeIf { it.isNotBlank() }?.let { return it }
        // número pode estar salvo com/sem +55: procura por samePhone
        return namesMap().entries.firstOrNull { samePhone(it.key, value) && it.value.isNotBlank() }?.value
    }

    /** "Nome (valor)" ou só o valor, para exibir em listas e mensagens. */
    fun adminLabel(value: String): String =
        adminName(value)?.let { "$it ($value)" } ?: value

    fun setAdminName(value: String, name: String) {
        val m = namesMap()
        if (name.isBlank()) m.remove(value) else m[value] = name.trim()
        saveNames(m)
    }

    private fun clearName(value: String) {
        val m = namesMap()
        var changed = m.remove(value) != null
        // remove também entradas equivalentes por número
        val it = m.keys.iterator()
        while (it.hasNext()) { if (samePhone(it.next(), value)) { it.remove(); changed = true } }
        if (changed) saveNames(m)
    }

    /** Retorna false se já estava na lista. [name] opcional. */
    fun addChatId(id: String, name: String = ""): Boolean {
        val isNew = id !in chatIds
        if (isNew) chatId = (chatIds + id).joinToString(",")
        if (name.isNotBlank()) setAdminName(id, name)
        return isNew
    }

    fun removeChatId(id: String): Boolean {
        if (id !in chatIds) return false
        chatId = chatIds.filter { it != id }.joinToString(",")
        clearName(id)
        return true
    }

    fun addNumber(n: String, name: String = ""): Boolean {
        val clean = cleanPhone(n)
        if (clean.isEmpty()) return false
        val isNew = !isAdminNumber(clean)
        if (isNew) trustedNumber = (trustedNumbers + clean).joinToString(",")
        if (name.isNotBlank()) setAdminName(clean, name)
        return isNew
    }

    fun removeNumber(n: String): Boolean {
        val list = trustedNumbers
        val left = list.filterNot { samePhone(it, n) }
        if (left.size == list.size) return false
        trustedNumber = left.joinToString(",")
        clearName(cleanPhone(n))
        return true
    }

    companion object {
        const val DEFAULT_MAP_URL = "https://alerrandrov.github.io/loc-my-phone/docs/"
        const val DEFAULT_REPO = "AlerrandroV/loc-my-phone"
        private val CHAT_ID = Regex("-?\\d{1,20}")

        fun parseChatIds(s: String): List<String> =
            s.split(Regex("[,;\\s]+")).map { it.trim() }.filter { CHAT_ID.matches(it) }.distinct()

        /** Mantém só dígitos e o "+" inicial: "+55 (11) 99999-0000" → "+5511999990000". */
        fun cleanPhone(s: String): String {
            val t = s.trim()
            val digits = t.filter { it.isDigit() }
            return if (digits.isEmpty()) "" else if (t.startsWith("+")) "+$digits" else digits
        }

        fun parsePhones(s: String): List<String> {
            val out = mutableListOf<String>()
            s.split(Regex("[,;\\n]+")).map { cleanPhone(it) }.filter { it.length >= 3 }.forEach { n ->
                if (out.none { samePhone(it, n) }) out += n
            }
            return out
        }

        /**
         * Compara números ignorando formatação e prefixos (+55, 0, operadora): o mesmo
         * celular chega como "+5511999990000" ou "11999990000" conforme a operadora.
         */
        fun samePhone(a: String, b: String): Boolean {
            val da = a.filter { it.isDigit() }
            val db = b.filter { it.isDigit() }
            if (da.isEmpty() || db.isEmpty()) return false
            if (da.length < 8 || db.length < 8) return da == db
            return da.takeLast(8) == db.takeLast(8)
        }
    }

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

    // Apps cujas notificações não são encaminhadas
    private var notifIgnoredRaw: String get() = str("notif_ignored"); set(v) { putStr("notif_ignored", v) }
    val notifIgnored: List<String>
        get() = notifIgnoredRaw.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    fun isIgnored(pkg: String) = pkg in notifIgnored

    /** Retorna os que entraram (os que já estavam ficam de fora). */
    @Synchronized
    fun ignoreApps(pkgs: Collection<String>): List<String> {
        val cur = notifIgnored
        val added = pkgs.filter { it !in cur }.distinct()
        if (added.isNotEmpty()) notifIgnoredRaw = (cur + added).joinToString(",")
        return added
    }

    @Synchronized
    fun unignoreApps(pkgs: Collection<String>): List<String> {
        val cur = notifIgnored
        val removed = pkgs.filter { it in cur }.distinct()
        if (removed.isNotEmpty()) notifIgnoredRaw = (cur - removed.toSet()).joinToString(",")
        return removed
    }

    /** Últimos apps que mostraram notificação (mais recente primeiro), para facilitar a escolha. */
    val recentNotifApps: List<String>
        get() = str("notif_recent").split(',').filter { it.isNotEmpty() }

    @Synchronized
    fun noteNotifApp(pkg: String) {
        val cur = recentNotifApps
        if (cur.firstOrNull() == pkg) return
        putStr("notif_recent", (listOf(pkg) + (cur - pkg)).take(30).joinToString(","))
    }

    // Supergrupo de notificações (um tópico por app)
    /** Chat ID do supergrupo que recebe as notificações; vazio = vão para os administradores. */
    var notifGroup: String get() = str("notif_group"); set(v) { putStr("notif_group", v.trim()) }
    /** Tópico para apps sem tópico próprio (0 = tópico "Geral"). */
    var notifDefaultTopic: Long get() = long("notif_topic_def", 0L); set(v) { putLong("notif_topic_def", v) }
    /** Cria sozinho um tópico para cada app novo (o bot precisa poder gerenciar tópicos). */
    var notifAutoTopic: Boolean get() = bool("notif_auto_topic", false); set(v) { putBool("notif_auto_topic", v) }
    private var notifTopicsJson: String get() = str("notif_topics"); set(v) { putStr("notif_topics", v) }

    /** Pacote → ID do tópico. */
    val notifTopics: Map<String, Long>
        get() = runCatching {
            val o = org.json.JSONObject(notifTopicsJson.ifBlank { "{}" })
            o.keys().asSequence().associateWith { o.getLong(it) }
        }.getOrDefault(emptyMap())

    @Synchronized
    fun setTopic(pkg: String, thread: Long) {
        val o = org.json.JSONObject(notifTopics as Map<*, *>)
        o.put(pkg, thread)
        notifTopicsJson = o.toString()
    }

    @Synchronized
    fun removeTopic(pkg: String): Boolean {
        val m = notifTopics
        if (pkg !in m) return false
        notifTopicsJson = org.json.JSONObject((m - pkg) as Map<*, *>).toString()
        return true
    }

    @Synchronized
    fun clearTopics() { notifTopicsJson = "" }

    // Anti-remoção / disfarce
    /** Ícone escondido da tela inicial (reabre pelo código secreto no discador ou por comando). */
    var disguised: Boolean get() = bool("disguised", false); set(v) { putBool("disguised", v) }
    /** Disfarce do launcher: "none" (padrão) ou "calculator" (vira uma calculadora funcional). */
    var disguiseMode: String get() = str("disguise_mode").ifBlank { "none" }; set(v) { putStr("disguise_mode", v) }
    val calcMode: Boolean get() = disguiseMode == "calculator"
    /** Sequência digitada antes do "=" que, na calculadora, pede a digital e abre o app. */
    var calcSecret: String get() = str("calc_secret"); set(v) { putStr("calc_secret", v.trim()) }
    /** Reagir na hora se tentarem tirar o administrador ou desinstalar (foto + modo furto). */
    var reactOnTamper: Boolean get() = bool("react_tamper", true); set(v) { putBool("react_tamper", v) }
    /** Janela em que o dono está mexendo no app (não dispara a autodefesa). */
    var maintenanceUntil: Long get() = long("maint_until", 0L); set(v) { putLong("maint_until", v) }
    fun inMaintenance() = System.currentTimeMillis() < maintenanceUntil
    /** Liga a janela de manutenção por [min] minutos (dono autenticado no app). */
    fun beginMaintenance(min: Int = 5) { maintenanceUntil = System.currentTimeMillis() + min * 60_000L }

    // Histórico de localização offline (ver LocHistory)
    var locHistory: String get() = str("loc_hist"); set(v) { putStr("loc_hist", v) }
    /** Horário (s) do último ponto já enviado ao Telegram como trajeto. */
    var locHistoryReportedTo: Long get() = long("loc_hist_sent", 0L); set(v) { putLong("loc_hist_sent", v) }
    /** Intervalo (min) da gravação contínua do histórico, com ou sem internet; 0 = desligada. */
    var histIntervalMin: Int
        get() = int("hist_min", 15)
        set(v) { putInt("hist_min", if (v <= 0) 0 else v.coerceIn(5, 240)) }
    // Atualização automática pelo GitHub Releases
    /** Se instala sozinho quando há Shizuku/root; senão, só avisa. */
    var autoUpdate: Boolean get() = bool("auto_update", false); set(v) { putBool("auto_update", v) }
    /** Repositório "dono/nome" de onde vêm os releases. */
    var updateRepo: String
        get() = str("update_repo").ifBlank { DEFAULT_REPO }
        set(v) { putStr("update_repo", v.trim()) }
    var lastUpdateCheck: Long get() = long("last_upd_check", 0L); set(v) { putLong("last_upd_check", v) }
    /** Última versão já avisada (não repete o aviso a cada verificação). */
    var lastNotifiedVersion: String get() = str("last_upd_ver"); set(v) { putStr("last_upd_ver", v.trim()) }

    /** Endereço da página do mapa (GitHub Pages). */
    var mapPageUrl: String
        get() = str("map_url").ifBlank { DEFAULT_MAP_URL }
        set(v) { putStr("map_url", v.trim()) }

    var lockOverlay: Boolean get() = bool("lock_overlay", false); set(v) { putBool("lock_overlay", v) }
    var lockMessage: String get() = str("lock_msg"); set(v) { putStr("lock_msg", v) }

    val telegramReady: Boolean get() = botToken.isNotBlank() && chatIds.isNotEmpty()
}
