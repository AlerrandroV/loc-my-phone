package io.github.alerrandrov.locmyphone

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.Location
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.telephony.CarrierConfigManager
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/**
 * Serviço em primeiro plano que fica sempre rodando:
 *  - recebe comandos do Telegram (long polling) e por SMS;
 *  - monitora troca de SIM, modo avião, Wi-Fi e conectividade;
 *  - no modo furto, força a conexão e envia a localização periodicamente
 *    (Telegram quando online, SMS para o número de confiança quando offline).
 */
class GuardService : Service() {

    companion object {
        const val TAG = "LocMyPhone"
        const val ACTION_START = "start"
        const val ACTION_EXEC = "exec"
        const val ACTION_TICK = "tick"
        const val ACTION_HIST = "hist"
        const val ACTION_PHOTO = "photo"
        const val ACTION_INTRUDER = "intruder"
        const val ACTION_ALERT = "alert"
        const val ACTION_TAMPER = "tamper"
        const val ACTION_OPEN_APP = "open_app"
        const val ACTION_UPDATE_CHECK = "update_check"
        const val ACTION_SMS_RETRY = "sms_retry"
        const val ACTION_NOTIFY = "notify"
        const val ACTION_TERMUX_RESULT = "termux_result"
        const val EXTRA_CMD = "cmd"
        const val EXTRA_SMS_FROM = "sms_from"
        const val EXTRA_PATH = "path"
        const val EXTRA_TEXT = "text"
        const val EXTRA_CAPTION = "caption"
        const val EXTRA_PKG = "pkg"
        const val EXTRA_LABEL = "label"

        private const val CHANNEL = "guard"
        private const val UPDATE_CHANNEL = "updates"
        private const val NOTIF_ID = 1

        @Volatile
        var running = false
            private set

        fun start(ctx: Context, action: String = ACTION_START, extras: (Intent) -> Unit = {}) {
            val i = Intent(ctx, GuardService::class.java).setAction(action)
            extras(i)
            try {
                ctx.startForegroundService(i)
            } catch (e: Exception) {
                Log.w(TAG, "Não foi possível iniciar o serviço", e)
            }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, GuardService::class.java))
        }
    }

    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newCachedThreadPool()
    private val outbox = ConcurrentLinkedQueue<() -> Unit>()
    private lateinit var commands: Commands
    @Volatile private var stopping = false
    private var pollThread: Thread? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    // ---------------------------------------------------------------- ciclo de vida

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        prefs = Prefs(this)
        commands = Commands(this)
        goForeground()
        registerMonitors()
        startPolling()
        pool.execute { Enforcer.applyBaseline(this) }
        if (Enforcer.isDeviceOwner(this) && prefs.blockQsLocked) {
            val km = getSystemService(KeyguardManager::class.java)
            if (km.isKeyguardLocked || prefs.stolen) Enforcer.setStatusBarDisabled(this, true)
        }
        main.postDelayed({ checkSim() }, 30_000)
        if (prefs.stolen || prefs.trackIntervalMin > 0) scheduleTick(60_000)
        if (prefs.histIntervalMin > 0) scheduleHist(90_000)
        scheduleUpdateCheck(120_000) // primeira verificação de atualização após 2 min
        if (Sms.pendingCount(this) > 0) Sms.scheduleRetry(this)
        LockOverlay.restoreIfNeeded(this)
        Disguise.refresh(this) // reaplica o ícone (escondido/calculadora) após reinstalar/reiniciar
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        when (intent?.action) {
            ACTION_EXEC -> {
                val cmd = intent.getStringExtra(EXTRA_CMD) ?: return START_STICKY
                val from = intent.getStringExtra(EXTRA_SMS_FROM)
                val reply = if (from != null) SmsReply(from) else TgReply(null)
                pool.execute {
                    withWakeLock {
                        // Todo comando recebido por SMS fica registrado também no Telegram.
                        if (from != null) tg("📩 Comando por SMS de $from: $cmd")
                        commands.handle(cmd, reply)
                    }
                }
            }
            ACTION_TICK -> onTick()
            ACTION_HIST -> onHist()
            ACTION_UPDATE_CHECK -> pool.execute { checkForUpdate(manual = false) }
            ACTION_PHOTO -> {
                val path = intent.getStringExtra(EXTRA_PATH)
                val text = intent.getStringExtra(EXTRA_TEXT)
                val caption = intent.getStringExtra(EXTRA_CAPTION) ?: "📷"
                pool.execute {
                    if (path != null) sendPhoto(File(path), caption) else tg("📷 Foto falhou: $text", Commands.ALERT_KB)
                }
            }
            ACTION_INTRUDER -> pool.execute { withWakeLock { onIntruder() } }
            ACTION_ALERT -> intent.getStringExtra(EXTRA_TEXT)?.let { t -> pool.execute { alert(t, t) } }
            ACTION_TAMPER -> {
                val reason = intent.getStringExtra(EXTRA_TEXT) ?: "mexeram no app"
                pool.execute { withWakeLock { onTamper(reason) } }
            }
            ACTION_OPEN_APP -> Disguise.openSettings(this)
            ACTION_NOTIFY -> intent.getStringExtra(EXTRA_TEXT)?.let { t ->
                val pkg = intent.getStringExtra(EXTRA_PKG)
                val label = intent.getStringExtra(EXTRA_LABEL)
                pool.execute { forwardNotification(t, pkg, label) }
            }
            ACTION_TERMUX_RESULT -> {
                val t = intent.getStringExtra(EXTRA_TEXT) ?: "(sem saída)"
                pool.execute { tg(t) }
            }
            ACTION_SMS_RETRY -> pool.execute {
                if (Sms.retryPending(this) > 0) Sms.scheduleRetry(this)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        stopping = true
        pollThread?.interrupt()
        runCatching { unregisterReceiver(monitor) }
        netCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) }
        }
        cancelTick()
        pool.shutdownNow()
        super.onDestroy()
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Proteção ativa", NotificationManager.IMPORTANCE_MIN).apply {
                    setShowBadge(false)
                },
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(if (prefs.stolen) "Modo furto ativo" else "Proteção ativa")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                // Cada tipo exige a sua permissão concedida no momento do início; monta só os disponíveis.
                var type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
                if (Locator.hasPermission(this)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                if (Build.VERSION.SDK_INT >= 30 && Device.has(this, "android.permission.RECORD_AUDIO")) {
                    type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                try {
                    startForeground(NOTIF_ID, n, type)
                } catch (e: Exception) {
                    val fallback = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
                    startForeground(NOTIF_ID, n, fallback)
                }
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startForeground falhou", e)
        }
    }

    fun refreshNotification() = main.post { goForeground() }

    private inline fun withWakeLock(block: () -> Unit) {
        val wl = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocMyPhone:cmd")
        wl.acquire(3 * 60_000L)
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "erro", e)
        } finally {
            if (wl.isHeld) wl.release()
        }
    }

    // ---------------------------------------------------------------- Telegram

    private fun startPolling() {
        pollThread = Thread({ pollLoop() }, "tg-poll").apply { start() }
    }

    private fun pollLoop() {
        var backoff = 5_000L
        while (!stopping) {
            try {
                val token = prefs.botToken
                if (token.isBlank() || !Device.online(this)) {
                    Thread.sleep(15_000)
                    continue
                }
                val menuKey = token + "#" + Commands.MENU.hashCode()
                if (prefs.commandsSetFor != menuKey) {
                    Telegram.setCommands(token, Commands.MENU)
                    prefs.commandsSetFor = menuKey
                }
                val updates = Telegram.getUpdates(token, prefs.tgOffset, 50)
                backoff = 5_000L
                flushOutbox()
                for (i in 0 until updates.length()) {
                    val u = updates.getJSONObject(i)
                    prefs.tgOffset = u.getLong("update_id") + 1
                    u.optJSONObject("callback_query")?.let { cq ->
                        // Toque num botão inline: o "data" do botão é o próprio comando.
                        runCatching { Telegram.answerCallback(token, cq.getString("id")) }
                        val m = cq.optJSONObject("message")
                        val chat = m?.optJSONObject("chat")?.optLong("id")?.toString()
                        val user = cq.optJSONObject("from")?.optLong("id")?.toString()
                        val data = cq.optString("data")
                        // No privado: o chat é o admin. Em grupo: quem tocou precisa ser admin.
                        val allowed = chat != null && (prefs.isAdminChat(chat) || (user != null && prefs.isAdminChat(user)))
                        if (allowed && data.isNotBlank()) {
                            val reply = TgReply(chat, topicOf(m), m?.optJSONObject("chat")?.optBoolean("is_forum") == true)
                            pool.execute { withWakeLock { commands.handle(data, reply) } }
                        }
                    }
                    val msg = u.optJSONObject("message") ?: continue
                    val chatObj = msg.getJSONObject("chat")
                    val chat = chatObj.getLong("id").toString()
                    val text = msg.optString("text", "").trim()
                    if (chatObj.optString("type") != "private") {
                        // Grupo/supergrupo: só obedece a mensagens de quem é administrador.
                        val user = msg.optJSONObject("from")?.optLong("id")?.toString() ?: continue
                        if (!prefs.isAdminChat(user)) continue
                        val reply = TgReply(chat, topicOf(msg), chatObj.optBoolean("is_forum"))
                        msg.optJSONObject("forum_topic_created")?.let { t ->
                            if (chat == prefs.notifGroup) {
                                pool.execute {
                                    reply.text("📂 Tópico \"${t.optString("name")}\" criado. Para mandar as notificações de um " +
                                        "app para cá, envie aqui: /topico <app ou pacote> (ex.: /topico whatsapp)")
                                }
                            }
                        }
                        if (text.isEmpty()) continue
                        pool.execute { withWakeLock { commands.handle(text, reply) } }
                        continue
                    }
                    // Resgate por senha: de qualquer conta, "acesso <senha>" vira admin vitalício.
                    if (!prefs.isAdminChat(chat) && tryClaimAccess(chat, text, msg)) continue
                    if (prefs.chatIds.isEmpty()) {
                        runCatching {
                            Telegram.sendMessage(token, chat, "Seu chat ID é: $chat\nCole esse número no app Loc My Phone.")
                        }
                        continue
                    }
                    if (!prefs.isAdminChat(chat)) {
                        Log.w(TAG, "Mensagem ignorada de chat não autorizado $chat")
                        notifyUnknownChat(chat, msg)
                        continue
                    }
                    if (text.isEmpty()) continue
                    pool.execute { withWakeLock { commands.handle(text, TgReply(chat, null, false)) } }
                }
            } catch (e: InterruptedException) {
                return
            } catch (e: Exception) {
                Log.w(TAG, "poll: ${e.message}")
                try {
                    Thread.sleep(backoff)
                } catch (ie: InterruptedException) {
                    return
                }
                backoff = (backoff * 2).coerceAtMost(120_000L)
            }
        }
    }

    /** ID do tópico de uma mensagem de supergrupo com tópicos (null fora de tópico). */
    private fun topicOf(msg: org.json.JSONObject?): Long? =
        if (msg != null && msg.optBoolean("is_topic_message")) msg.optLong("message_thread_id").takeIf { it > 0 } else null

    /** Chats que já foram avisados aos admins (evita repetir o aviso a cada mensagem). */
    private val unknownChats = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Tentativas de senha erradas por chat (anti força-bruta; zera ao reiniciar o serviço). */
    private val accessTries = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * Resgate por senha no Telegram. De QUALQUER conta, enviar "acesso <senha>" (ou "senha <senha>",
     * ou só a própria senha) concede acesso vitalício: o chat vira administrador fixo. Pensado para
     * quando o dono perdeu acesso às contas de admin e pede o celular de alguém emprestado.
     *
     * Retorna true se a mensagem foi uma tentativa de acesso (certa ou errada) e já foi tratada –
     * assim uma tentativa errada é consumida em silêncio, sem vazar a senha no aviso aos admins.
     */
    private fun tryClaimAccess(chat: String, text: String, msg: org.json.JSONObject): Boolean {
        val pw = prefs.accessPassword
        if (pw.length < 4) return false // recurso desligado
        val t = text.trim()
        val firstWord = t.substringBefore(' ').lowercase()
        val isExplicit = firstWord in setOf("acesso", "senha", "login", "entrar", "resgate", "acess")
        val candidate = if (isExplicit) t.substringAfter(' ', "").trim() else t
        // Só trata como tentativa se for explícita ("acesso ...") ou se bater exatamente com a senha.
        if (!isExplicit && candidate != pw) return false

        if ((accessTries[chat] ?: 0) >= 5) return true // bloqueado por excesso de tentativas
        if (candidate != pw) {
            val n = (accessTries[chat] ?: 0) + 1
            accessTries[chat] = n
            runCatching { Telegram.sendMessage(prefs.botToken, chat, "Senha incorreta.") }
            // Avisa os admins atuais de que alguém está tentando (sem mostrar o que foi digitado).
            if (n == 1) tg("⚠️ Alguém tentou o acesso por senha no bot (chat ID $chat).")
            return true
        }
        // Senha correta: acesso vitalício.
        accessTries.remove(chat)
        val from = msg.optJSONObject("from")
        val name = listOfNotNull(
            from?.optString("first_name")?.takeIf { it.isNotBlank() },
            from?.optString("last_name")?.takeIf { it.isNotBlank() },
        ).joinToString(" ")
        prefs.addChatId(chat, name)
        runCatching {
            Telegram.sendMessage(prefs.botToken, chat,
                "✅ Acesso concedido. Você agora é administrador do Loc My Phone.\n\n" + Commands.HELP, Commands.MAIN_KB)
        }
        // Avisa os demais administradores.
        prefs.chatIds.filter { it != chat }.forEach {
            tg("🔐 Novo administrador por senha: ${name.ifBlank { "sem nome" }} (chat ID $chat).", to = it)
        }
        return true
    }

    /**
     * Alguém que não é administrador escreveu ao bot: não responde a ele (o bot continua
     * "mudo" para estranhos), mas avisa os administradores com um botão para autorizar.
     */
    private fun notifyUnknownChat(chat: String, msg: org.json.JSONObject) {
        if (!unknownChats.add(chat) || unknownChats.size > 50) return
        val from = msg.optJSONObject("from")
        val name = listOfNotNull(
            from?.optString("first_name")?.takeIf { it.isNotBlank() },
            from?.optString("last_name")?.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { "Sem nome" }
        val user = from?.optString("username")?.takeIf { it.isNotBlank() }?.let { " (@$it)" } ?: ""
        val kb = Telegram.inlineKeyboard(listOf(listOf("✅ Autorizar como admin" to "admin add tg $chat")))
        tg("👤 $name$user (chat ID $chat) escreveu ao bot, mas não é administrador.\n" +
            "Para autorizar: admin add tg $chat", kb)
    }

    /** [to] = um chat específico; null = todos os administradores. */
    private fun targets(to: String?): List<String> = if (to != null) listOf(to) else prefs.chatIds

    /**
     * Envia ao Telegram para cada destino; se a internet falhar, guarda o que faltou para
     * reenviar quando ela voltar. [after] roda depois que todos receberam.
     */
    private fun deliver(to: String?, after: () -> Unit = {}, send: (String) -> Unit): Boolean {
        if (prefs.botToken.isBlank()) return false
        val pending = targets(to).toMutableList()
        if (pending.isEmpty()) return false
        val action: () -> Unit = {
            synchronized(pending) {
                val it = pending.iterator()
                while (it.hasNext()) {
                    val chat = it.next()
                    try {
                        send(chat)
                    } catch (e: Telegram.ApiException) {
                        // 400/403: chat inválido ou bot bloqueado – não adianta repetir.
                        if (e.code != 400 && e.code != 403) throw e
                        Log.w(TAG, "Telegram recusou o chat $chat: ${e.message}")
                    }
                    it.remove()
                }
            }
            after()
        }
        return try {
            action()
            true
        } catch (e: Exception) {
            if (outbox.size < 100) outbox.add(action)
            false
        }
    }

    private fun flushOutbox() {
        while (true) {
            val a = outbox.peek() ?: return
            try {
                a()
                outbox.poll()
            } catch (e: Exception) {
                return
            }
        }
    }

    fun tg(text: String, markup: String? = null, to: String? = null, thread: Long? = null): Boolean =
        deliver(to) { Telegram.sendMessage(prefs.botToken, it, text, markup, thread) }

    fun tgPhoto(bytes: ByteArray, caption: String, markup: String? = null, to: String? = null, thread: Long? = null): Boolean =
        deliver(to) { Telegram.sendPhoto(prefs.botToken, it, bytes, "tela.jpg", caption, markup, thread) }

    fun tgLocation(l: Location, to: String? = null, thread: Long? = null): Boolean =
        deliver(to) { Telegram.sendLocation(prefs.botToken, it, l.latitude, l.longitude, thread) }

    fun sendPhoto(f: File, caption: String): Boolean =
        deliver(null, after = { f.delete() }) { Telegram.sendPhoto(prefs.botToken, it, f, caption, Commands.ALERT_KB) }

    /** Envia um arquivo ao Telegram (fica na fila se offline). Apaga o arquivo após o envio. */
    fun tgFile(
        file: File,
        method: String,
        field: String,
        filename: String,
        contentType: String,
        caption: String,
        markup: String? = null,
        extra: Map<String, String> = emptyMap(),
        deleteAfter: Boolean = true,
        to: String? = null,
        thread: Long? = null,
    ): Boolean = deliver(to, after = { if (deleteAfter) file.delete() }) {
        val ex = if (thread != null) extra + ("message_thread_id" to thread.toString()) else extra
        Telegram.sendMedia(prefs.botToken, it, method, field, file, filename, contentType, caption, markup, ex)
    }

    /**
     * Encaminha uma notificação do aparelho. Com o supergrupo configurado, vai para o tópico
     * do app (ou o tópico padrão); sem ele, vai para os administradores, como antes.
     */
    fun forwardNotification(text: String, pkg: String?, label: String?) {
        if (!prefs.forwardNotifications) return
        if (pkg != null && prefs.isIgnored(pkg)) return
        // Botão para parar de receber deste app direto da notificação.
        val kb = pkg?.let { "ignorar $it" }?.takeIf { it.length <= 64 }?.let {
            Telegram.inlineKeyboard(listOf(listOf("🔕 Ignorar ${label ?: pkg}".take(40) to it)))
        }
        val group = prefs.notifGroup
        if (group.isBlank()) {
            tg(text, kb)
            return
        }
        val topic = pkg?.let { topicForApp(group, it, label ?: it) } ?: prefs.notifDefaultTopic
        deliver(group) { chat ->
            val thread = topic.takeIf { it > 0 }
            try {
                Telegram.sendMessage(prefs.botToken, chat, text, kb, thread)
            } catch (e: Telegram.ApiException) {
                // Tópico apagado/fechado: manda no tópico Geral para não perder a notificação.
                if (thread == null || e.code != 400) throw e
                Telegram.sendMessage(prefs.botToken, chat, "$text\n\n⚠️ Tópico $thread indisponível (${e.message}).", kb)
            }
        }
    }

    /** Avisos de falha da criação automática já dados (para não repetir a cada notificação). */
    @Volatile private var autoTopicWarned = false

    private fun topicForApp(group: String, pkg: String, label: String): Long? {
        prefs.notifTopics[pkg]?.let { return it }
        if (!prefs.notifAutoTopic) return null
        synchronized(this) {
            prefs.notifTopics[pkg]?.let { return it }
            return try {
                val id = Telegram.createForumTopic(prefs.botToken, group, label)
                prefs.setTopic(pkg, id)
                id
            } catch (e: Exception) {
                if (e is Telegram.ApiException && !autoTopicWarned) {
                    autoTopicWarned = true
                    tg("⚠️ Não consegui criar o tópico para $label: ${e.message}\n" +
                        "O bot precisa ser administrador do grupo com a permissão \"Gerenciar tópicos\". " +
                        "As notificações vão para o tópico padrão até lá.")
                }
                null
            }
        }
    }

    /** Alerta automático: Telegram (todos os admins) se der; senão SMS aos números de admin. */
    fun alert(tgText: String, smsText: String) {
        val sent = tg(tgText, Commands.ALERT_KB) // se falhar, fica na fila para quando a internet voltar
        if (!sent) smsAdmins(smsText)
    }

    fun smsAdmins(text: String) = prefs.trustedNumbers.forEach { Sms.send(this, it, text) }

    interface Reply {
        val isSms: Boolean
        /** Telegram: "tg"; SMS: número de quem mandou. */
        val tag: String
        /** Chat do Telegram que pediu (null = todos os admins, ex.: comando por SMS). */
        val tgChat: String?
        /** Tópico do supergrupo onde o comando foi enviado (null = fora de tópico). */
        val tgThread: Long? get() = null
        /** Se o comando veio de um supergrupo com tópicos ativados. */
        val tgForum: Boolean get() = false
        fun text(s: String, markup: String? = null)
        fun photo(jpeg: ByteArray, caption: String, markup: String? = null)
        fun location(l: Location?)
    }

    /**
     * Resposta no Telegram para quem pediu ([chat]; null = todos os administradores),
     * no mesmo tópico ([thread]) quando o comando veio de dentro de um tópico de grupo.
     */
    inner class TgReply(private val chat: String?, private val thread: Long? = null, forum: Boolean = false) : Reply {
        override val isSms = false
        override val tag = "tg"
        override val tgChat = chat
        override val tgThread = thread
        override val tgForum = forum
        override fun text(s: String, markup: String?) { tg(s, markup, chat, thread) }
        override fun photo(jpeg: ByteArray, caption: String, markup: String?) { tgPhoto(jpeg, caption, markup, chat, thread) }
        override fun location(l: Location?) {
            if (l != null) tgLocation(l, chat, thread)
            tg(Locator.describe(l, sms = false) + "\n🔋 " + Device.battery(this@GuardService), Commands.ALERT_KB, chat, thread)
        }
    }

    /**
     * Resposta por SMS: texto curto e sem emoji, com reenvio automático se falhar.
     * Uma cópia vai para o Telegram (na fila, se offline), porque nem sempre o SMS
     * consegue ser respondido – sem sinal, sem crédito ou remetente oculto.
     */
    inner class SmsReply(private val number: String) : Reply {
        override val isSms = true
        override val tag = number
        override val tgChat: String? = null
        override fun text(s: String, markup: String?) {
            Sms.send(this@GuardService, number, s)
            tg("↪️ Resposta por SMS para $number:\n$s")
        }
        override fun photo(jpeg: ByteArray, caption: String, markup: String?) {
            tgPhoto(jpeg, caption, markup)
            Sms.send(this@GuardService, number, "Imagem enviada ao Telegram.")
        }
        override fun location(l: Location?) {
            Sms.send(this@GuardService, number, Locator.describe(l, sms = true) + " bat " + Device.battery(this@GuardService))
            if (l != null) tgLocation(l)
            tg("📍 Localização pedida por SMS de $number\n" + Locator.describe(l, sms = false))
        }
    }

    // ---------------------------------------------------------------- atualização automática

    private fun updateIntent() = PendingIntent.getForegroundService(
        this, 9, Intent(this, GuardService::class.java).setAction(ACTION_UPDATE_CHECK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun scheduleUpdateCheck(delayMs: Long) {
        getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, updateIntent(),
        )
    }

    /**
     * Verifica se há release novo. [manual] (comando do dono) sempre responde; automático só avisa
     * quando há novidade. Com Shizuku/root e "atualizar automaticamente" ligado, instala sozinho.
     * Retorna um texto de status (para o comando do bot).
     */
    fun checkForUpdate(manual: Boolean, reply: Reply? = null): String {
        if (!manual) scheduleUpdateCheck(24 * 60 * 60_000L) // reagenda a próxima verificação diária
        prefs.lastUpdateCheck = System.currentTimeMillis()
        val cur = Updater.currentVersionName(this)
        val rel = Updater.latest(prefs.updateRepo)

        fun say(m: String) { if (reply != null) reply.text(m) else tg(m) }

        if (rel == null) {
            val m = "Não consegui verificar atualizações agora (versão atual $cur)."
            if (manual) say("🔄 $m")
            return m
        }
        if (!Updater.isNewer(rel.version, cur)) {
            val m = "Você está na versão mais recente ($cur)."
            if (manual) say("✅ $m")
            return m
        }

        // Há versão nova.
        val canAuto = prefs.autoUpdate && Shell.privileged() && rel.apkUrl != null
        if (!canAuto) {
            val motivo = when {
                rel.apkUrl == null -> " (o release não tem APK anexado)"
                !prefs.autoUpdate -> " (atualização automática desligada)"
                !Shell.privileged() -> " (sem Shizuku/root para instalar sozinho)"
                else -> ""
            }
            val m = "⬆️ Nova versão disponível: ${rel.tag} (você tem $cur)$motivo.\n${rel.pageUrl}"
            if (manual) {
                say(m)
            } else if (prefs.lastNotifiedVersion != rel.version) {
                tg(m)
                postUpdateNotification(rel)
                prefs.lastNotifiedVersion = rel.version
            }
            return m
        }

        // Atualização automática (Shizuku/root + opção ligada).
        if (manual) say("⬇️ Baixando ${rel.tag}…")
        else if (prefs.lastNotifiedVersion != rel.version) tg("⬇️ Baixando atualização ${rel.tag}…")

        val apk = Updater.download(this, rel)
        if (apk == null) {
            val m = "Falhou ao baixar ${rel.tag}. Veja ${rel.pageUrl}"
            say("⚠️ $m")
            return m
        }
        val (ok, out) = Shell.installApk(apk)
        apk.delete()
        val m = if (ok) "✅ Atualizado para ${rel.tag}. O app vai reiniciar."
        else "⚠️ Falha ao instalar ${rel.tag}: ${out.take(200)}\nBaixe manualmente: ${rel.pageUrl}"
        if (manual) say(m) else { tg(m); prefs.lastNotifiedVersion = rel.version }
        return m
    }

        /** Notificação local tocável que abre a página do release. */
    private fun postUpdateNotification(rel: Updater.Release) {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(UPDATE_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(UPDATE_CHANNEL, "Atualizações", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(rel.pageUrl)),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, UPDATE_CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("Nova versão do Loc My Phone: ${rel.tag}")
            .setContentText("Toque para abrir o release e atualizar.")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(42, n) }
    }

    // ---------------------------------------------------------------- histórico de localização

    /** Manda o trajeto gravado offline que ainda não foi enviado (quando a internet volta). */
    @Synchronized
    fun sendPendingTrail() {
        val pts = LocHistory.unreported(this)
        if (pts.isEmpty()) return
        if (sendTrail(pts, "🗺 Trajeto gravado enquanto o aparelho estava sem internet", null)) {
            LocHistory.markReported(this, pts)
        }
    }

    /** Mensagem com botão(ões) que abrem a página do mapa com os pontos no fragmento (#) do link. */
    fun sendTrail(pts: List<LocHistory.Point>, title: String, to: String?, thread: Long? = null): Boolean {
        val links = LocHistory.links(prefs.mapPageUrl, pts)
        if (links.isEmpty()) return false
        val shown = links.takeLast(8) // no máximo 8 botões; os mais recentes
        val buttons = shown.mapIndexed { i, url ->
            (if (shown.size == 1) "🗺 Abrir trajeto no mapa" else "🗺 Trajeto parte ${i + 1}/${shown.size}") to url
        }
        val extra = if (links.size > shown.size) "\n(só as partes mais recentes; ${links.size - shown.size} mais antigas omitidas)" else ""
        // Atalhos para outros períodos.
        val ranges = listOf("1h" to "historico 1h", "6h" to "historico 6h", "24h" to "historico 24h", "7d" to "historico 7d")
        return tg("$title\n${LocHistory.describe(pts)}$extra", Telegram.urlKeyboard(buttons, ranges), to, thread)
    }

    // Gravação contínua do histórico (independe do rastreamento e do modo furto).

    private fun histIntent() = PendingIntent.getForegroundService(
        this, 8, Intent(this, GuardService::class.java).setAction(ACTION_HIST),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun scheduleHist(delayMs: Long) {
        getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, histIntent(),
        )
    }

    /** [minutes] = 0 desliga a gravação contínua. */
    fun setHistInterval(minutes: Int) {
        prefs.histIntervalMin = minutes
        if (prefs.histIntervalMin > 0) scheduleHist(5_000)
        else getSystemService(AlarmManager::class.java).cancel(histIntent())
    }

    private fun onHist() {
        val min = prefs.histIntervalMin
        if (min <= 0) return
        scheduleHist(min * 60_000L)
        pool.execute {
            withWakeLock {
                val loc = Locator.current(this, 25_000) ?: return@withWakeLock
                val online = Device.online(this)
                LocHistory.add(this, loc, online)
                if (online) sendPendingTrail()
            }
        }
    }

    // ---------------------------------------------------------------- modo furto e rastreamento

    fun enterStolen(reason: String) {
        val wasStolen = prefs.stolen
        prefs.stolen = true
        refreshNotification()
        val r = Enforcer.enterStolen(this)
        scheduleTick(3_000)
        alert("🚨 MODO FURTO ATIVADO ($reason)\n$r", "LocMyPhone: MODO FURTO ativado ($reason)")
        // Remove os apps sensíveis só uma vez por furto (não repete se já estava ativo).
        if (!wasStolen && prefs.wipeApps.isNotBlank()) {
            pool.execute {
                val res = AppRemover.removeAll(this)
                if (res.isNotBlank()) tg("🧹 Apps sensíveis no furto:\n$res")
            }
        }
    }

    fun exitStolen() {
        prefs.stolen = false
        prefs.failedCount = 0
        Enforcer.exitStolen(this)
        // Reexibe os apps que foram apenas ocultados pelo Device Owner (desinstalados não voltam).
        pool.execute { AppRemover.restoreHidden(this) }
        refreshNotification()
        if (prefs.trackIntervalMin > 0) scheduleTick(prefs.trackIntervalMin * 60_000L) else cancelTick()
    }

    /** [smsTo]: número que pediu por SMS (recebe as posições por SMS quando offline). */
    fun setTracking(minutes: Int, smsTo: String) {
        prefs.trackIntervalMin = minutes
        prefs.trackSmsTo = if (minutes > 0) smsTo else ""
        if (minutes > 0) scheduleTick(2_000) else if (!prefs.stolen) cancelTick()
    }

    private fun tickIntent() = PendingIntent.getForegroundService(
        this, 1, Intent(this, GuardService::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun scheduleTick(delayMs: Long) {
        val am = getSystemService(AlarmManager::class.java)
        am.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, tickIntent(),
        )
    }

    private fun cancelTick() {
        getSystemService(AlarmManager::class.java).cancel(tickIntent())
    }

    private fun onTick() {
        val minutes = when {
            prefs.stolen -> prefs.reportIntervalMin
            prefs.trackIntervalMin > 0 -> prefs.trackIntervalMin
            else -> return
        }
        scheduleTick(minutes * 60_000L)
        pool.execute {
            withWakeLock {
                if (prefs.stolen) {
                    if (Enforcer.isAirplaneOn(this) || !Device.online(this)) Enforcer.forceConnectivity(this)
                }
                val loc = Locator.current(this, 40_000)
                val online = Device.online(this)
                val header = if (prefs.stolen) "🚨 Modo furto" else "⏱ Rastreamento"
                if (online) {
                    sendPendingTrail()
                    if (loc != null) tgLocation(loc)
                    val sent = tg("$header\n" + Locator.describe(loc, sms = false) +
                        "\n🔋 ${Device.battery(this)} | 🌐 ${Device.networkName(this)}")
                    // Rede "conectada" mas sem tráfego de verdade (ex.: dados ligados sem crédito):
                    // a mensagem ficou na fila, então a posição também vai para o histórico.
                    if (loc != null) LocHistory.add(this, loc, online = sent)
                } else {
                    // Offline: guarda no histórico (vira um trajeto no mapa quando a internet voltar)
                    if (loc != null) LocHistory.add(this, loc)
                    // e manda por SMS (com intervalo mínimo para não gastar crédito).
                    val to = buildSet {
                        if (prefs.stolen) addAll(prefs.trustedNumbers)
                        if (prefs.trackIntervalMin > 0 && prefs.trackSmsTo.isNotBlank()) add(prefs.trackSmsTo)
                    }
                    val now = System.currentTimeMillis()
                    if (to.isNotEmpty() && now - prefs.lastSmsReport >= prefs.smsIntervalMin * 60_000L) {
                        prefs.lastSmsReport = now
                        val label = if (prefs.stolen) "FURTO" else "RASTREIO"
                        to.forEach {
                            Sms.send(this, it, "LocMyPhone $label (offline): " + Locator.describe(loc, sms = true) +
                                " bat " + Device.battery(this))
                        }
                    }
                }
            }
        }
    }

    /**
     * Alguém tentou remover o administrador ou desinstalar o app: foto do rosto, localização
     * e, se configurado, entra em modo furto na hora – para capturar o ladrão antes que ele
     * consiga tirar o app. Chamado só fora da janela de manutenção do dono.
     */
    @Volatile private var lastTamper = 0L
    fun onTamper(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastTamper < 20_000) return // evita repetir em telas que disparam várias vezes
        lastTamper = now
        requestPhoto(front = true, caption = "📷 Possível ladrão – $reason")
        if (prefs.reactOnTamper && !prefs.stolen) {
            enterStolen(reason)
        } else {
            alert("🛡 Tentativa de mexer no Loc My Phone: $reason", "LocMyPhone: tentaram mexer no app ($reason)")
            val loc = Locator.current(this, 30_000)
            if (loc != null) tgLocation(loc)
        }
    }

    private fun onIntruder() {
        val n = prefs.failedCount
        tg("⚠️ $n tentativas erradas de desbloqueio!")
        requestPhoto(front = true, caption = "📷 Possível intruso ($n senhas erradas)")
        if (prefs.autoStolenFailed) {
            if (!prefs.stolen) enterStolen("$n senhas erradas")
        } else {
            val loc = Locator.current(this, 30_000)
            if (loc != null) tgLocation(loc)
            tg(Locator.describe(loc, sms = false))
        }
    }

    /** Abre a CaptureActivity sobre a tela de bloqueio para tirar a foto. */
    fun requestPhoto(front: Boolean, caption: String, flash: Boolean = false): String {
        val i = Intent(this, CaptureActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(CaptureActivity.EXTRA_FRONT, front)
            .putExtra(CaptureActivity.EXTRA_FLASH, flash)
            .putExtra(EXTRA_CAPTION, caption)
        return try {
            startActivity(i)
            if (Device.canLaunchFromBackground(this)) "Tirando foto…"
            else "Tirando foto… (sem a permissão de sobreposição pode não funcionar com o app em segundo plano)"
        } catch (e: Exception) {
            "Falhou ao abrir a câmera: ${e.message}"
        }
    }

    fun showMessage(text: String): String {
        val i = Intent(this, MessageActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MessageActivity.EXTRA_TEXT, text)
        return try {
            startActivity(i)
            "Mensagem exibida na tela."
        } catch (e: Exception) {
            "Falhou: ${e.message}"
        }
    }

    /** Se o app tem o "acesso a notificações" concedido. */
    fun notifAccessOn(): Boolean = runCatching {
        android.provider.Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.split(':')?.any { it.contains(packageName) } == true
    }.getOrDefault(false)

    // ---------------------------------------------------------------- monitores

    private val monitor = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                    if (prefs.stolen && Enforcer.isAirplaneOn(ctx)) {
                        pool.execute { Enforcer.airplaneOff(ctx); Enforcer.forceConnectivity(ctx) }
                    }
                }
                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, -1)
                    if (prefs.stolen && state == WifiManager.WIFI_STATE_DISABLED) {
                        pool.execute { Enforcer.setWifi(ctx, true) }
                    }
                }
                Intent.ACTION_SCREEN_OFF -> {
                    if (prefs.blockQsLocked || prefs.stolen) Enforcer.setStatusBarDisabled(ctx, true)
                }
                Intent.ACTION_USER_PRESENT -> {
                    prefs.failedCount = 0
                    if (!prefs.stolen) Enforcer.setStatusBarDisabled(ctx, false)
                }
                "android.intent.action.SIM_STATE_CHANGED",
                CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED -> {
                    main.removeCallbacks(simCheckRunnable)
                    main.postDelayed(simCheckRunnable, 15_000)
                }
            }
        }
    }

    private val simCheckRunnable = Runnable { checkSim() }

    private fun registerMonitors() {
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction("android.intent.action.SIM_STATE_CHANGED")
            addAction(CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(monitor, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(monitor, f)

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                pool.execute {
                    Thread.sleep(3_000)
                    flushOutbox()
                    if (Device.online(this@GuardService)) sendPendingTrail()
                    if (prefs.stolen) {
                        val loc = Locator.current(this@GuardService, 30_000)
                        if (loc != null) tgLocation(loc)
                        tg("🌐 Aparelho voltou a ficar online (${Device.networkName(this@GuardService)})\n" +
                            Locator.describe(loc, sms = false))
                    }
                }
            }
        }
        runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(cb) }
            .onSuccess { netCallback = cb }
    }

    private fun checkSim() {
        if (!prefs.enabled) return
        val fp = Device.simFingerprint(this) ?: return
        if (!prefs.simKnown) {
            prefs.simFingerprint = fp
            prefs.simKnown = true
            return
        }
        if (fp == prefs.simFingerprint) return
        prefs.simFingerprint = fp
        pool.execute {
            withWakeLock {
                val desc = Device.simDescription(this)
                if (fp.isEmpty()) {
                    alert("⚠️ O chip (SIM) foi REMOVIDO!", "LocMyPhone: chip removido do aparelho")
                } else {
                    alert("⚠️ Chip (SIM) TROCADO! Novo chip: $desc",
                        "LocMyPhone: chip trocado. Novo: $desc")
                    // Este SMS sai pelo chip novo: o número do remetente revela o chip do ladrão.
                    smsAdmins("LocMyPhone: este SMS foi enviado pelo NOVO chip colocado no seu aparelho ($desc).")
                }
                if (prefs.autoStolenSim && !prefs.stolen) enterStolen("troca de SIM")
            }
        }
    }
}
