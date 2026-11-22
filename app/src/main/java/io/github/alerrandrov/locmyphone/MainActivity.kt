package io.github.alerrandrov.locmyphone

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Tela de configuração. Protegida pela senha/biometria do aparelho. */
class MainActivity : Activity() {

    companion object {
        private const val REQ_AUTH = 1
        private const val REQ_PERMS = 2
        private const val REQ_BG_LOC = 3
        private const val REQ_ADMIN = 4
    }

    private lateinit var prefs: Prefs
    private var unlocked = false

    private lateinit var status: TextView
    private lateinit var token: EditText
    private lateinit var chat: EditText
    private lateinit var pin: EditText
    private lateinit var trusted: EditText
    private lateinit var threshold: EditText
    private lateinit var interval: EditText
    private lateinit var smsInterval: EditText
    private lateinit var autoSim: CheckBox
    private lateinit var autoFailed: CheckBox
    private lateinit var blockQs: CheckBox
    private lateinit var blockReset: CheckBox
    private lateinit var blockAirplane: CheckBox
    private lateinit var fwdNotif: CheckBox
    private lateinit var wipeUninstall: CheckBox
    private lateinit var wipeAppsLabel: TextView
    private var wipeSelection: MutableList<String> = mutableListOf()
    private lateinit var toggle: Button
    private lateinit var stolenBtn: Button
    private lateinit var doBtn: Button
    private lateinit var shizukuStatus: TextView

    private val shizukuListener = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ ->
        runOnUiThread { if (::status.isInitialized) refresh() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        runCatching { rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuListener) }
        unlocked = savedInstanceState?.getBoolean("unlocked") == true
        if (unlocked) build() else authenticate()
    }

    override fun onDestroy() {
        runCatching { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuListener) }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("unlocked", unlocked)
    }

    @Suppress("DEPRECATION")
    private fun authenticate() {
        val km = getSystemService(KeyguardManager::class.java)
        val i = if (km.isDeviceSecure) {
            km.createConfirmDeviceCredentialIntent("Loc My Phone", "Confirme sua identidade para abrir as configurações")
        } else null
        if (i != null) startActivityForResult(i, REQ_AUTH) else {
            unlocked = true
            build()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_AUTH) {
            if (resultCode == RESULT_OK) {
                unlocked = true
                build()
            } else finish()
        } else if (unlocked) refresh()
    }

    override fun onResume() {
        super.onResume()
        if (unlocked && ::status.isInitialized) refresh()
    }

    // ------------------------------------------------------------------ UI

    private fun build() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(32))
        }
        fun section(t: String) = root.addView(TextView(this).apply {
            text = t
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(20), 0, dp(4))
        })
        fun note(t: String) = root.addView(TextView(this).apply {
            text = t
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(0, dp(2), 0, dp(6))
        })
        fun field(hint: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT) = EditText(this).apply {
            this.hint = hint
            setText(value)
            inputType = type
            root.addView(this)
        }
        fun check(label: String, value: Boolean) = CheckBox(this).apply {
            text = label
            isChecked = value
            root.addView(this)
        }
        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
            root.addView(this)
        }
        fun row(vararg buttons: Pair<String, () -> Unit>) {
            val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.forEach { (label, cb) ->
                l.addView(Button(this).apply {
                    text = label
                    isAllCaps = false
                    setOnClickListener { cb() }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            root.addView(l)
        }

        status = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(8), 0, dp(8))
            setTextIsSelectable(true)
        }
        root.addView(status)
        toggle = button("") { toggleProtection() }
        stolenBtn = button("") {
            if (prefs.stolen) {
                prefs.stolen = false
                Enforcer.exitStolen(this)
                if (GuardService.running) GuardService.start(this)
            }
            refresh()
        }

        section("1. Telegram (controle pela internet)")
        note("Crie um bot com o @BotFather, cole o token abaixo, mande qualquer mensagem ao bot e toque em \"Detectar chat ID\".")
        token = field("Token do bot (123456:ABC…)", prefs.botToken, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        chat = field("Seu chat ID", prefs.chatId, InputType.TYPE_CLASS_TEXT)
        row("Detectar chat ID" to { detectChat() }, "Testar" to { testTelegram() })

        section("2. SMS (funciona sem internet)")
        note("De qualquer celular, envie \"<PIN> local\" para o seu número e receba a posição GPS por SMS. O número de confiança recebe alertas quando o aparelho estiver offline e é avisado se trocarem o chip.")
        pin = field("PIN secreto do SMS (mín. 4 caracteres)", prefs.smsPin, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        trusted = field("Número de confiança (ex.: +5511999999999)", prefs.trustedNumber, InputType.TYPE_CLASS_PHONE)

        section("3. Gatilhos de suspeita de furto")
        autoSim = check("Ativar modo furto se o chip for trocado/removido", prefs.autoStolenSim)
        autoFailed = check("Ativar modo furto após senhas erradas (tira foto do intruso)", prefs.autoStolenFailed)
        threshold = field("Nº de senhas erradas", prefs.failedThreshold.toString(), InputType.TYPE_CLASS_NUMBER)
        interval = field("Modo furto: enviar localização a cada (min)", prefs.reportIntervalMin.toString(), InputType.TYPE_CLASS_NUMBER)
        smsInterval = field("Offline: SMS de localização a cada (min)", prefs.smsIntervalMin.toString(), InputType.TYPE_CLASS_NUMBER)

        section("4. Proteções extras (exigem Device Owner)")
        blockQs = check("Travar barra de status/atalhos rápidos com a tela bloqueada (impede ativar modo avião)", prefs.blockQsLocked)
        blockReset = check("Bloquear sempre reset de fábrica e modo seguro", prefs.blockReset)
        blockAirplane = check("Bloquear sempre o modo avião", prefs.blockAirplaneAlways)

        section("4b. Notificações")
        fwdNotif = check("Espelhar as notificações do aparelho no Telegram (exige \"acesso a notificações\")", prefs.forwardNotifications)

        section("4c. Apps a remover no furto")
        note(
            "No modo furto, estes apps (mensagens, banco…) são removidos automaticamente. Com Shizuku/root " +
                "são desinstalados; só com Device Owner os dados são apagados e o app é ocultado (volta ao sair do furto).",
        )
        wipeUninstall = check("Desinstalar (desmarcado: apenas apagar dados / ocultar)", prefs.wipeAppsUninstall)
        wipeSelection = prefs.wipeAppList.toMutableList()
        wipeAppsLabel = TextView(this).apply { setPadding(0, dp(4), 0, dp(4)) }
        root.addView(wipeAppsLabel)
        updateWipeLabel()
        button("Escolher apps…") { chooseWipeApps() }

        button("💾 Salvar") { if (save()) toast("Salvo") }

        section("5. Permissões")
        button("Permissões básicas (localização, SMS, câmera, microfone, galeria, telefone, notificações)") { requestBasic() }
        button("Localização em segundo plano (\"Permitir o tempo todo\")") { requestBackgroundLocation() }
        button("Ativar administrador do dispositivo") { requestAdmin() }
        button("Ignorar otimização de bateria") { requestBattery() }
        button("Permitir sobreposição (foto/mensagem com o app fechado)") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        button("Acesso a notificações (espelho no Telegram)") {
            runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                .onFailure { toast("Abra em Configurações → Apps → Acesso a notificações") }
        }
        button("Acessibilidade (controle da tela sem Shizuku/root + autodefesa)") {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                .onFailure { toast("Abra em Configurações → Acessibilidade → Loc My Phone") }
        }
        note("Android 13+: se as permissões de SMS aparecerem bloqueadas (\"configuração restrita\"), abra Informações do app → ⋮ → \"Permitir configurações restritas\".")

        section("6. Shizuku (poderes de adb sem root e sem computador)")
        note(
            "Instale o app Shizuku, ligue a Depuração sem fio nas Opções do desenvolvedor e inicie o " +
                "Shizuku pelo próprio app dele. Com ele você pode, sem computador:\n" +
                "• conceder todas as permissões de uma vez (inclusive as \"restritas\" de SMS);\n" +
                "• ativar o Device Owner;\n" +
                "• enquanto o Shizuku estiver rodando: ligar dados móveis, tirar do modo avião e controlar a " +
                "tela pelo Telegram (print, toques, digitação).\n" +
                "Sem root, o Shizuku para quando o celular reinicia; as permissões e o Device Owner continuam.",
        )
        shizukuStatus = TextView(this).apply { setPadding(0, dp(4), 0, dp(4)) }
        root.addView(shizukuStatus)
        button("1. Autorizar este app no Shizuku") { toast(ShizukuSetup.requestPermission()); refresh() }
        button("2. Conceder todas as permissões via Shizuku") {
            runShizuku("Permissões") { ShizukuSetup.grantAll(this) }
        }
        button("3. Ativar Device Owner via Shizuku") { confirmSetDo() }

        section("7. Device Owner (recomendado)")
        note(
            "Dá ao app poder para impedir o modo avião, ligar Wi-Fi e GPS, travar os atalhos rápidos " +
                "na tela de bloqueio e bloquear reset/desinstalação. Configure pelo computador com o adb " +
                "(é preciso remover temporariamente as contas em Configurações → Contas). Use o botão do " +
                "Shizuku acima ou, de um computador:\n\n" +
                "adb shell dpm set-device-owner $packageName/.AdminReceiver\n\n" +
                "Dados móveis não podem ser ligados nem pelo Device Owner: só com Shizuku ativo ou root.",
        )
        doBtn = button("Remover Device Owner (antes de desinstalar)") { confirmReleaseDo() }

        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    private fun refresh() {
        val perms = listOf(
            "Localização" to Locator.hasPermission(this),
            "Local. 2º plano" to (Build.VERSION.SDK_INT < 29 || Device.has(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION)),
            "SMS" to (Device.has(this, Manifest.permission.RECEIVE_SMS) && Device.has(this, Manifest.permission.SEND_SMS)),
            "Câmera" to Device.has(this, Manifest.permission.CAMERA),
            "Microfone" to Recorder.hasPermission(this),
            "Galeria" to Gallery.hasPermission(this),
            "Telefone/SIM" to Device.has(this, Manifest.permission.READ_PHONE_STATE),
            "Acesso notificações" to notifAccessOn(),
            "Acessibilidade" to A11yService.connected(),
            "Administrador" to Enforcer.isAdmin(this),
            "Bateria livre" to getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
            "Sobreposição" to Device.overlayAllowed(this),
            "Device Owner" to Enforcer.isDeviceOwner(this),
            "Root" to Shell.rootAvailable(),
            "Shizuku" to Shell.shizukuGranted(),
        )
        status.text = buildString {
            append(if (prefs.enabled && GuardService.running) "🟢 PROTEÇÃO ATIVA" else if (prefs.enabled) "🟡 Proteção ativada (serviço iniciando)" else "⚪ Proteção desligada")
            if (prefs.stolen) append("\n🚨 MODO FURTO ATIVO")
            append("\n\n")
            perms.forEach { (n, ok) -> append(if (ok) "✅ " else "❌ ").append(n).append('\n') }
        }.trim()
        toggle.text = if (prefs.enabled) "⏹ Desativar proteção" else "▶️ Ativar proteção"
        stolenBtn.visibility = if (prefs.stolen) View.VISIBLE else View.GONE
        stolenBtn.text = "Sair do modo furto"
        doBtn.visibility = if (Enforcer.isDeviceOwner(this)) View.VISIBLE else View.GONE
        shizukuStatus.text = "Estado: " + Shell.shizukuStatus() +
            if (Shell.rootAvailable()) " · root disponível" else ""
    }

    private fun save(): Boolean {
        val p = pin.text.toString().trim()
        if (p.isNotEmpty() && (p.length < 4 || p.contains(' '))) {
            toast("O PIN precisa ter pelo menos 4 caracteres e não pode ter espaços")
            return false
        }
        prefs.botToken = token.text.toString()
        prefs.chatId = chat.text.toString()
        prefs.smsPin = p
        prefs.trustedNumber = trusted.text.toString()
        prefs.autoStolenSim = autoSim.isChecked
        prefs.autoStolenFailed = autoFailed.isChecked
        prefs.failedThreshold = threshold.text.toString().toIntOrNull() ?: 3
        prefs.reportIntervalMin = interval.text.toString().toIntOrNull() ?: 5
        prefs.smsIntervalMin = smsInterval.text.toString().toIntOrNull() ?: 15
        prefs.blockQsLocked = blockQs.isChecked
        prefs.blockReset = blockReset.isChecked
        prefs.blockAirplaneAlways = blockAirplane.isChecked
        prefs.forwardNotifications = fwdNotif.isChecked
        prefs.wipeAppsUninstall = wipeUninstall.isChecked
        prefs.wipeApps = wipeSelection.joinToString(",")
        Thread { Enforcer.applyBaseline(this) }.start()
        return true
    }

    private fun toggleProtection() {
        if (!save()) return
        if (prefs.enabled) {
            prefs.enabled = false
            GuardService.stop(this)
            Thread { Enforcer.applyBaseline(this) }.start()
        } else {
            if (!prefs.telegramReady && prefs.smsPin.isBlank()) {
                toast("Configure o Telegram e/ou o PIN de SMS primeiro")
                return
            }
            prefs.enabled = true
            GuardService.start(this)
        }
        status.postDelayed({ refresh() }, 800)
    }

    // ------------------------------------------------------------------ Telegram

    private fun detectChat() {
        val t = token.text.toString().trim()
        if (t.isBlank()) return toast("Cole o token primeiro")
        if (GuardService.running) {
            return toast("Com a proteção ativa, o bot responde com seu chat ID: mande qualquer mensagem a ele.")
        }
        Thread {
            val msg = try {
                val updates = Telegram.getUpdates(t, -1, 0)
                if (updates.length() == 0) "Nenhuma mensagem. Envie algo ao bot e tente de novo."
                else {
                    val m = updates.getJSONObject(updates.length() - 1).optJSONObject("message")
                    val c = m?.getJSONObject("chat")
                    if (c == null) "Mensagem inválida" else {
                        val id = c.getLong("id").toString()
                        runOnUiThread { chat.setText(id) }
                        "Chat de ${c.optString("first_name")} detectado: $id"
                    }
                }
            } catch (e: Exception) {
                "Erro: ${e.message}"
            }
            runOnUiThread { toast(msg) }
        }.start()
    }

    private fun testTelegram() {
        if (!save()) return
        Thread {
            val msg = try {
                val me = Telegram.getMe(prefs.botToken)
                Telegram.sendMessage(prefs.botToken, prefs.chatId, "✅ Loc My Phone conectado.\n\n" + Commands.HELP)
                "OK! Bot @${me.optString("username")} enviou uma mensagem."
            } catch (e: Exception) {
                "Erro: ${e.message}"
            }
            runOnUiThread { toast(msg) }
        }.start()
    }

    // ------------------------------------------------------------------ permissões

    private fun updateWipeLabel() {
        wipeAppsLabel.text = if (wipeSelection.isEmpty()) "Nenhum app selecionado."
        else "${wipeSelection.size} app(s): " + wipeSelection.joinToString(", ") { AppRemover.label(this, it) }
    }

    private fun chooseWipeApps() {
        val pm = packageManager
        val toast = Toast.makeText(this, "Carregando apps…", Toast.LENGTH_SHORT).also { it.show() }
        Thread {
            // Apps com tela inicial (launcher), fora o próprio, ordenados por nome.
            val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = runCatching { pm.queryIntentActivities(launch, 0) }.getOrNull().orEmpty()
                .map { it.activityInfo.packageName }
                .toSortedSet()
                .filter { it != packageName }
                .map { it to AppRemover.label(this, it) }
                .sortedBy { it.second.lowercase() }
            runOnUiThread {
                toast.cancel()
                if (apps.isEmpty()) return@runOnUiThread toast("Não consegui listar os apps.")
                val labels = apps.map { "${it.second}\n${it.first}" }.toTypedArray()
                val checked = apps.map { it.first in wipeSelection }.toBooleanArray()
                AlertDialog.Builder(this)
                    .setTitle("Apps a remover no furto")
                    .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                    .setPositiveButton("OK") { _, _ ->
                        wipeSelection = apps.filterIndexed { i, _ -> checked[i] }.map { it.first }.toMutableList()
                        updateWipeLabel()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }.start()
    }

    private fun notifAccessOn(): Boolean = runCatching {
        Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.split(':')?.any { it.contains(packageName) } == true
    }.getOrDefault(false)

    private fun requestBasic() {
        val list = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
        )
        if (Build.VERSION.SDK_INT >= 33) {
            list += Manifest.permission.POST_NOTIFICATIONS
            list += Manifest.permission.READ_MEDIA_IMAGES
            list += Manifest.permission.READ_MEDIA_VIDEO
        } else {
            list += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        requestPermissions(list.toTypedArray(), REQ_PERMS)
    }

    private fun requestBackgroundLocation() {
        if (!Locator.hasPermission(this)) return toast("Conceda primeiro a localização básica")
        if (Build.VERSION.SDK_INT >= 29) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQ_BG_LOC)
        }
    }

    @Suppress("DEPRECATION")
    private fun requestAdmin() {
        if (Enforcer.isAdmin(this)) return toast("Já é administrador")
        val i = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, Enforcer.admin(this))
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.admin_desc))
        startActivityForResult(i, REQ_ADMIN)
    }

    @android.annotation.SuppressLint("BatteryLife")
    private fun requestBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) return toast("Já liberado")
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
        if (GuardService.running) GuardService.start(this) // re-registra o serviço com as novas permissões
    }

    private fun runShizuku(title: String, block: () -> String) {
        Thread {
            val out = block()
            runOnUiThread {
                AlertDialog.Builder(this).setTitle(title).setMessage(out).setPositiveButton("OK", null).show()
                refresh()
                if (GuardService.running) GuardService.start(this)
            }
        }.start()
    }

    private fun confirmSetDo() {
        if (Enforcer.isDeviceOwner(this)) return toast("O app já é Device Owner")
        AlertDialog.Builder(this)
            .setTitle("Ativar Device Owner?")
            .setMessage(
                "Antes, remova TODAS as contas do aparelho (Google, Samsung, WhatsApp não conta) em " +
                    "Configurações → Contas. Depois de ativar, pode adicioná-las de volta.\n\n" +
                    "Para desinstalar o app no futuro, use \"Remover Device Owner\" aqui no app.",
            )
            .setPositiveButton("Ativar") { _, _ -> runShizuku("Device Owner") { ShizukuSetup.setDeviceOwner(this) } }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmReleaseDo() {
        AlertDialog.Builder(this)
            .setTitle("Remover Device Owner?")
            .setMessage("As proteções avançadas (bloqueio do modo avião, reset etc.) deixam de funcionar. Para voltar será preciso o adb de novo.")
            .setPositiveButton("Remover") { _, _ ->
                toast(Enforcer.releaseDeviceOwner(this))
                refresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
