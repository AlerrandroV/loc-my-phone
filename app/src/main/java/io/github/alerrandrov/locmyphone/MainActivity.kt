package io.github.alerrandrov.locmyphone

import android.Manifest
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * Tela de configuração em Jetpack Compose + Material 3 (cor dinâmica / Material You).
 * Protegida pela senha/biometria do aparelho.
 */
class MainActivity : ComponentActivity() {

    private lateinit var prefs: Prefs

    // Estado da UI (sobrevive a recomposições; lido também por save()).
    private var unlocked by mutableStateOf(false)
    private var tick by mutableIntStateOf(0) // incrementa para recarregar status/permissões
    private var selectedTab by mutableIntStateOf(0)

    private var token by mutableStateOf("")
    private var pin by mutableStateOf("")
    private var accessPw by mutableStateOf("")
    private var tgAdmins by mutableStateOf<List<String>>(emptyList())
    private var smsAdmins by mutableStateOf<List<String>>(emptyList())
    /** Diálogo de administrador (adicionar/editar); null = fechado. */
    private var adminDialog by mutableStateOf<AdminDialogSpec?>(null)

    /** [original] nulo = novo; preenchido = editando aquele valor. */
    private data class AdminDialogSpec(
        val kind: String, val original: String? = null,
        val initName: String = "", val initValue: String = "",
    )
    private var threshold by mutableStateOf("3")
    private var interval by mutableStateOf("5")
    private var smsInterval by mutableStateOf("15")
    private var autoSim by mutableStateOf(true)
    private var autoFailed by mutableStateOf(true)
    private var blockQs by mutableStateOf(true)
    private var blockReset by mutableStateOf(false)
    private var blockAirplane by mutableStateOf(false)
    private var fwdNotif by mutableStateOf(false)
    private var disguised by mutableStateOf(false)
    private var calcMode by mutableStateOf(false)
    private var calcSecret by mutableStateOf("")
    private var reactOnTamper by mutableStateOf(true)
    private var autoUpdate by mutableStateOf(false)
    private var wipeUninstall by mutableStateOf(true)
    private val wipeSelection = mutableStateListOf<String>()
    private var notifGroup by mutableStateOf("")
    private var autoTopic by mutableStateOf(false)
    private var defaultTopic by mutableStateOf("")
    private var topicMap by mutableStateOf<Map<String, Long>>(emptyMap())
    private var showTopicDialog by mutableStateOf(false)
    private var ignoredApps by mutableStateOf<List<String>>(emptyList())
    /** Para que o seletor de apps está aberto: remover no furto ou ignorar notificações. */
    private var pickerForIgnore by mutableStateOf(false)

    private var busy by mutableStateOf<String?>(null)
    private var info by mutableStateOf<Pair<String, String>?>(null)
    private var confirm by mutableStateOf<ConfirmSpec?>(null)
    private var pickerApps by mutableStateOf<List<Pair<String, String>>?>(null)
    private var showPicker by mutableStateOf(false)

    private data class ConfirmSpec(val title: String, val message: String, val action: () -> Unit)

    private val shizukuListener = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ -> tick++ }

    private val authLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) { unlocked = true; prefs.beginMaintenance() } else finish()
    }
    private val resultLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        tick++
        if (GuardService.running) GuardService.start(this)
    }
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        tick++
        if (GuardService.running) GuardService.start(this)
    }
    /** Escolher um contato da agenda (um número específico) para virar administrador de SMS. */
    private val contactLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val uri = res.data?.data ?: return@registerForActivityResult
        runCatching {
            contentResolver.query(
                uri,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME),
                null, null, null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    val number = Prefs.cleanPhone(c.getString(0) ?: "")
                    val name = c.getString(1) ?: ""
                    if (number.length >= 3) {
                        // Abre o diálogo já preenchido, para o dono conferir/editar o nome antes de salvar.
                        adminDialog = AdminDialogSpec("sms", null, name, number)
                    } else toast("Contato sem número válido")
                }
            }
        }.onFailure { toast("Não consegui ler o contato") }
    }

    private fun pickContact() = runCatching {
        contactLauncher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
    }.onFailure { toast("Nenhum app de contatos encontrado") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        loadFromPrefs()
        runCatching { rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuListener) }
        enableEdgeToEdge()
        setContent { AppTheme { Root() } }
        authenticateIfNeeded()
    }

    override fun onDestroy() {
        runCatching { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuListener) }
        super.onDestroy()
    }

    private fun authenticateIfNeeded() {
        val km = getSystemService(KeyguardManager::class.java)
        if (km.isDeviceSecure) {
            @Suppress("DEPRECATION")
            val i = km.createConfirmDeviceCredentialIntent(
                "Loc My Phone", "Confirme sua identidade para abrir as configurações",
            )
            if (i != null) authLauncher.launch(i) else { unlocked = true; prefs.beginMaintenance() }
        } else {
            unlocked = true
            prefs.beginMaintenance()
        }
    }

    /** Valores lidos por último dos campos que os bots também alteram (admins, grupo, tópicos). */
    private var loadedGroup = ""

    /**
     * Ao voltar para o app, pega o que foi mudado pelos comandos do Telegram/SMS – sem
     * descartar o que o usuário estiver editando (só atualiza campos não mexidos).
     */
    private fun refreshRemoteFields() {
        if (notifGroup == loadedGroup) notifGroup = prefs.notifGroup
        loadedGroup = prefs.notifGroup
        tgAdmins = prefs.chatIds
        smsAdmins = prefs.trustedNumbers
        topicMap = prefs.notifTopics
        ignoredApps = prefs.notifIgnored
    }

    private fun loadFromPrefs() {
        token = prefs.botToken
        pin = prefs.smsPin
        accessPw = prefs.accessPassword
        tgAdmins = prefs.chatIds
        smsAdmins = prefs.trustedNumbers
        threshold = prefs.failedThreshold.toString()
        interval = prefs.reportIntervalMin.toString()
        smsInterval = prefs.smsIntervalMin.toString()
        autoSim = prefs.autoStolenSim
        autoFailed = prefs.autoStolenFailed
        blockQs = prefs.blockQsLocked
        blockReset = prefs.blockReset
        blockAirplane = prefs.blockAirplaneAlways
        fwdNotif = prefs.forwardNotifications
        disguised = prefs.disguised
        calcMode = prefs.calcMode
        calcSecret = prefs.calcSecret
        reactOnTamper = prefs.reactOnTamper
        autoUpdate = prefs.autoUpdate
        wipeUninstall = prefs.wipeAppsUninstall
        wipeSelection.clear()
        wipeSelection.addAll(prefs.wipeAppList)
        notifGroup = prefs.notifGroup
        autoTopic = prefs.notifAutoTopic
        defaultTopic = prefs.notifDefaultTopic.takeIf { it > 0 }?.toString() ?: ""
        topicMap = prefs.notifTopics
        ignoredApps = prefs.notifIgnored
        loadedGroup = notifGroup
    }

    // ------------------------------------------------------------------ tema

    @Composable
    private fun AppTheme(content: @Composable () -> Unit) {
        val dark = isSystemInDarkTheme()
        val ctx = LocalContext.current
        val scheme = when {
            Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            dark -> darkColorScheme(primary = Color(0xFF8AB4F8))
            else -> lightColorScheme(primary = Color(0xFF1F6FEB))
        }
        MaterialTheme(colorScheme = scheme, content = content)
    }

    // ------------------------------------------------------------------ raiz

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Root() {
        // Recarrega status/permissões quando a tela volta ao primeiro plano.
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val obs = LifecycleEventObserver { _, e ->
                if (e == Lifecycle.Event.ON_RESUME) {
                    if (unlocked) prefs.beginMaintenance()
                    refreshRemoteFields(); tick++
                }
            }
            owner.lifecycle.addObserver(obs)
            onDispose { owner.lifecycle.removeObserver(obs) }
        }

        Surface(color = MaterialTheme.colorScheme.background) {
            if (!unlocked) {
                LockedScreen()
                return@Surface
            }
            val tabs = listOf(
                Triple("Status", Icons.Filled.Shield, 0),
                Triple("Conexões", Icons.Filled.Send, 1),
                Triple("Antifurto", Icons.Filled.Warning, 2),
                Triple("Notificações", Icons.Filled.Notifications, 3),
                Triple("Acesso", Icons.Filled.Key, 4),
            )
            Scaffold(
                topBar = {
                    Column {
                        CenterAlignedTopAppBar(title = {
                            Text("Loc My Phone", fontWeight = FontWeight.Bold)
                        })
                        ScrollableTabRow(
                            selectedTabIndex = selectedTab,
                            edgePadding = 8.dp,
                        ) {
                            tabs.forEach { (label, icon, i) ->
                                Tab(
                                    selected = selectedTab == i,
                                    onClick = { selectedTab = i },
                                    text = { Text(label, maxLines = 1) },
                                    icon = { Icon(icon, null) },
                                )
                            }
                        }
                    }
                },
            ) { pad ->
                // Cada aba rola de forma independente (estado de rolagem próprio).
                key(selectedTab) {
                    Column(
                        Modifier
                            .padding(pad)
                            .padding(horizontal = 16.dp)
                            .verticalScroll(rememberScrollState())
                            .fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Spacer(Modifier.height(4.dp))
                        when (selectedTab) {
                            0 -> {
                                StatusCard()
                                PermissionsCard()
                            }
                            1 -> {
                                TelegramCard()
                                SmsCard()
                            }
                            2 -> {
                                TriggersCard()
                                AntiRemovalCard()
                                WipeAppsCard()
                                ProtectionsCard()
                            }
                            3 -> {
                                NotificationsCard()
                                GroupCard()
                            }
                            else -> {
                                UpdatesCard()
                                PermissionsButtonsCard()
                                ShizukuCard()
                                DeviceOwnerCard()
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }

        busy?.let { LoadingDialog(it) }
        info?.let { (t, m) -> InfoDialog(t, m) { info = null } }
        confirm?.let { ConfirmDialog(it) }
        if (showPicker) AppPickerDialog()
        if (showTopicDialog) TopicDialog()
        adminDialog?.let { AdminDialog(it) }
    }

    @Composable
    private fun LockedScreen() {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Filled.Lock, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("Configurações protegidas", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                "Confirme a senha/biometria do aparelho para continuar.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = { authenticateIfNeeded() }) { Text("Desbloquear") }
        }
    }

    // ------------------------------------------------------------------ cards

    @Composable
    private fun SectionCard(title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                content()
            }
        }
    }

    @Composable
    private fun StatusCard() {
        tick // dependência para recompor
        val active = prefs.enabled && GuardService.running
        val container = when {
            prefs.stolen -> MaterialTheme.colorScheme.errorContainer
            active -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        }
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = container),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val title = when {
                    prefs.stolen -> "🚨 MODO FURTO ATIVO"
                    active -> "🟢 Proteção ativa"
                    prefs.enabled -> "🟡 Iniciando o serviço…"
                    else -> "⚪ Proteção desligada"
                }
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { toggleProtection() }, modifier = Modifier.weight(1f)) {
                        Icon(if (prefs.enabled) Icons.Filled.Stop else Icons.Filled.PlayArrow, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (prefs.enabled) "Desativar" else "Ativar")
                    }
                    if (prefs.stolen) {
                        FilledTonalButton(
                            onClick = {
                                prefs.stolen = false
                                Enforcer.exitStolen(this@MainActivity)
                                if (GuardService.running) GuardService.start(this@MainActivity)
                                tick++
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Sair do furto") }
                    }
                }
            }
        }
    }

    @Composable
    private fun PermissionsCard() {
        tick
        val perms = permsList()
        val faltando = perms.count { !it.second }
        SectionCard("Permissões concedidas", Icons.Filled.VerifiedUser) {
            FlowRowChips(perms)
            if (faltando > 0) {
                OutlinedButton(onClick = { selectedTab = 4 }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Key, null); Spacer(Modifier.width(6.dp))
                    Text("Conceder ($faltando pendente${if (faltando > 1) "s" else ""})")
                }
            }
        }
    }

    @Composable
    private fun FlowRowChips(perms: List<Pair<String, Boolean>>) {
        // Layout simples em coluna de linhas de 2 itens para caber em telas estreitas.
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            perms.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    pair.forEach { (name, ok) ->
                        AssistChip(
                            onClick = { selectedTab = 4 },
                            modifier = Modifier.weight(1f),
                            leadingIcon = {
                                Icon(
                                    if (ok) Icons.Filled.CheckCircle else Icons.Filled.Cancel,
                                    null,
                                    tint = if (ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                )
                            },
                            label = { Text(name, maxLines = 1) },
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    @Composable
    private fun TelegramCard() = SectionCard("Telegram (controle pela internet)", Icons.Filled.Send) {
        Text(
            "Crie um bot no @BotFather e cole o token. Depois toque em “Detectar” (com uma mensagem enviada " +
                "ao bot) para adicionar um administrador, ou adicione pelo chat ID.",
            style = MaterialTheme.typography.bodySmall,
        )
        Field(token, { token = it }, "Token do bot (123456:ABC…)", password = true)

        AdminSubList(
            title = "Administradores do Telegram",
            empty = "Nenhum. Toque em Detectar ou Adicionar.",
            items = tgAdmins,
            valueLabel = { "chat ID $it" },
            onEdit = { id -> adminDialog = AdminDialogSpec("tg", id) },
            onDelete = { id ->
                if (tgAdmins.size <= 1) toast("Deixe ao menos um administrador do Telegram")
                else { prefs.removeChatId(id); tgAdmins = prefs.chatIds }
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { detectChat() }, modifier = Modifier.weight(1f)) { Text("Detectar") }
            OutlinedButton(onClick = { adminDialog = AdminDialogSpec("tg") }, modifier = Modifier.weight(1f)) { Text("Adicionar") }
            OutlinedButton(onClick = { testTelegram() }, modifier = Modifier.weight(1f)) { Text("Testar") }
        }
        Spacer(Modifier.height(4.dp))
        Text("Resgate por senha", style = MaterialTheme.typography.titleSmall)
        Text(
            "Se você perder o acesso às suas contas de admin (furto), peça um celular emprestado, abra o " +
                "Telegram em qualquer conta, mande “acesso <senha>” ao bot e ganhe acesso vitalício. " +
                "Diferente do SMS, não precisa repetir a senha a cada comando. Deixe em branco para desativar.",
            style = MaterialTheme.typography.bodySmall,
        )
        Field(accessPw, { accessPw = it }, "Senha de resgate (mín. 4; vazio = desligado)", password = true)
        SaveButton()
    }

    @Composable
    private fun SmsCard() = SectionCard("SMS (funciona sem internet)", Icons.Filled.Sms) {
        Text(
            "De qualquer celular, envie “<PIN> local” para o seu número e receba a posição por SMS. Os números " +
                "de administrador recebem os alertas quando o aparelho está offline e se trocarem o chip.",
            style = MaterialTheme.typography.bodySmall,
        )
        Field(pin, { pin = it }, "PIN secreto do SMS (mín. 4 caracteres)", password = true)

        AdminSubList(
            title = "Administradores por SMS",
            empty = "Nenhum número cadastrado.",
            items = smsAdmins,
            valueLabel = { it },
            onEdit = { n -> adminDialog = AdminDialogSpec("sms", n) },
            onDelete = { n -> prefs.removeNumber(n); smsAdmins = prefs.trustedNumbers },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { pickContact() }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Contacts, null); Spacer(Modifier.width(6.dp)); Text("Da agenda")
            }
            OutlinedButton(onClick = { adminDialog = AdminDialogSpec("sms") }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.PersonAdd, null); Spacer(Modifier.width(6.dp)); Text("Manual")
            }
        }
        SaveButton()
    }

    /** Lista de administradores (Telegram ou SMS): nome + valor, com editar e remover. */
    @Composable
    private fun AdminSubList(
        title: String,
        empty: String,
        items: List<String>,
        valueLabel: (String) -> String,
        onEdit: (String) -> Unit,
        onDelete: (String) -> Unit,
    ) {
        tick
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (items.isEmpty()) {
            Text(empty, style = MaterialTheme.typography.bodyMedium)
        } else {
            items.forEach { value ->
                val name = prefs.adminName(value)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AccountCircle, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name ?: "Sem nome", style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (name != null) FontWeight.Medium else FontWeight.Normal)
                        Text(valueLabel(value), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    }
                    IconButton(onClick = { onEdit(value) }) { Icon(Icons.Filled.Edit, "Editar") }
                    IconButton(onClick = { onDelete(value) }) { Icon(Icons.Filled.Delete, "Remover") }
                }
            }
        }
    }

    /** Adiciona ou edita um administrador do Telegram (chat ID) ou de SMS (número), com nome. */
    @Composable
    private fun AdminDialog(spec: AdminDialogSpec) {
        val isTg = spec.kind == "tg"
        val editing = spec.original != null
        var name by remember { mutableStateOf(spec.initName.ifBlank { spec.original?.let { prefs.adminName(it) } ?: "" }) }
        var value by remember { mutableStateOf(spec.initValue.ifBlank { spec.original ?: "" }) }
        val titulo = when {
            editing -> "Editar administrador"
            isTg -> "Novo administrador do Telegram"
            else -> "Novo administrador por SMS"
        }
        AlertDialog(
            onDismissRequest = { adminDialog = null },
            title = { Text(titulo) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Nome (ex.: Eu, Esposa, Pai)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value, { value = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (isTg) "Chat ID (número)" else "Telefone (+5511999999999)") },
                        keyboardOptions = KeyboardOptions(keyboardType = if (isTg) KeyboardType.Number else KeyboardType.Phone))
                    if (isTg) Text(
                        "O chat ID é o número que o bot responde quando a pessoa manda uma mensagem a ele " +
                            "(ou use o botão Detectar).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (isTg) {
                        val id = Prefs.parseChatIds(value).firstOrNull()
                        if (id == null) { toast("Chat ID inválido"); return@TextButton }
                        prefs.addChatId(id)
                        prefs.setAdminName(id, name)
                        if (spec.original != null && spec.original != id) prefs.removeChatId(spec.original)
                        tgAdmins = prefs.chatIds
                    } else {
                        val n = Prefs.cleanPhone(value)
                        if (n.length < 3) { toast("Número inválido"); return@TextButton }
                        prefs.addNumber(n)
                        prefs.setAdminName(n, name)
                        if (spec.original != null && !Prefs.samePhone(spec.original, n)) prefs.removeNumber(spec.original)
                        smsAdmins = prefs.trustedNumbers
                    }
                    adminDialog = null
                }) { Text(if (editing) "Salvar" else "Adicionar") }
            },
            dismissButton = { TextButton(onClick = { adminDialog = null }) { Text("Cancelar") } },
        )
    }

    @Composable
    private fun TriggersCard() = SectionCard("Gatilhos de furto", Icons.Filled.Warning) {
        SwitchRow("Ativar furto se trocarem/removerem o chip", autoSim) { autoSim = it }
        SwitchRow("Ativar furto após senhas erradas (foto do intruso)", autoFailed) { autoFailed = it }
        Field(threshold, { threshold = it }, "Nº de senhas erradas", keyboard = KeyboardType.Number)
        Field(interval, { interval = it }, "Furto: enviar localização a cada (min)", keyboard = KeyboardType.Number)
        Field(smsInterval, { smsInterval = it }, "Offline: SMS de localização a cada (min)", keyboard = KeyboardType.Number)
        SaveButton()
    }

    @Composable
    private fun ProtectionsCard() = SectionCard("Proteções extras (Device Owner)", Icons.Filled.Shield) {
        SwitchRow("Travar atalhos rápidos com a tela bloqueada", blockQs) { blockQs = it }
        SwitchRow("Bloquear sempre reset de fábrica e modo seguro", blockReset) { blockReset = it }
        SwitchRow("Bloquear sempre o modo avião", blockAirplane) { blockAirplane = it }
        SaveButton()
    }

    @Composable
    private fun AntiRemovalCard() = SectionCard("Anti-remoção e disfarce", Icons.Filled.VisibilityOff) {
        Text(
            "Se o ladrão perceber o app, ele pode tentar tirar o administrador e desinstalar. Estas opções " +
                "dificultam isso. A proteção de verdade contra desinstalação é o Device Owner (seção abaixo).",
            style = MaterialTheme.typography.bodySmall,
        )
        SwitchRow("Reagir na hora se mexerem no app (foto + modo furto)", reactOnTamper) { reactOnTamper = it }
        SwitchRow("Esconder o ícone da tela inicial", disguised) { disguised = it }
        Text(
            "Com o ícone escondido, reabra o app discando *#*#${Disguise.SECRET_CODE}#*#* no discador, " +
                "ou mande “abrirapp” pelo bot. Enquanto você mexe aqui, a autodefesa fica suspensa por 5 min " +
                "para não travar você.",
            style = MaterialTheme.typography.bodySmall,
        )
        SwitchRow("Disfarçar o app como uma calculadora", calcMode) { calcMode = it }
        if (calcMode) {
            Field(
                calcSecret, { calcSecret = it },
                "Código secreto (digite e aperte = para abrir)",
                keyboard = KeyboardType.Number,
            )
            Text(
                "No modo calculadora o ícone vira “Calculadora” e abre uma calculadora de verdade. " +
                    "Digite o código secreto e “=”: o app pede sua digital (ou a credencial/PIN) e abre o " +
                    "painel. Qualquer outra conta é calculada normalmente.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Para o desbloqueio funcionar, cadastre uma digital no aparelho — ou defina um PIN em " +
                    "Conexões → SMS como alternativa. Esconder o ícone (acima) tem prioridade e remove " +
                    "também a calculadora.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (!A11yService.connected()) {
            Text(
                "⚠️ Para reagir sem Device Owner, conceda a Acessibilidade (seção Permissões).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        SaveButton()
    }

    @Composable
    private fun NotificationsCard() = SectionCard("Notificações", Icons.Filled.Notifications) {
        SwitchRow("Espelhar as notificações do aparelho no Telegram", fwdNotif) { fwdNotif = it }
        Text(
            "Exige conceder “acesso a notificações” (botão abaixo ou via Shizuku). Para separar por app em " +
                "tópicos de um supergrupo, veja a seção abaixo.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Apps ignorados (notificações não são encaminhadas)", style = MaterialTheme.typography.titleSmall)
        if (ignoredApps.isEmpty()) {
            Text("Nenhum.", style = MaterialTheme.typography.bodyMedium)
        } else {
            ignoredApps.forEach { pkg ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(AppRemover.label(this@MainActivity, pkg), style = MaterialTheme.typography.bodyMedium)
                        Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    }
                    IconButton(onClick = { prefs.unignoreApps(listOf(pkg)); ignoredApps = prefs.notifIgnored }) {
                        Icon(Icons.Filled.Delete, "Voltar a encaminhar")
                    }
                }
            }
        }
        OutlinedButton(onClick = { openPicker(forIgnore = true) }) {
            Icon(Icons.Filled.NotificationsOff, null); Spacer(Modifier.width(6.dp)); Text("Ignorar apps…")
        }
        Text(
            "Dica: cada notificação no Telegram tem o botão “🔕 Ignorar”, e há os comandos ignorar/designorar.",
            style = MaterialTheme.typography.bodySmall,
        )
        SaveButton()
    }

    @Composable
    private fun GroupCard() = SectionCard("Supergrupo de notificações (tópicos)", Icons.Filled.Forum) {
        Text(
            "Crie um grupo no Telegram, ative os Tópicos (Editar grupo → Tópicos) e adicione o bot como " +
                "administrador com “Gerenciar tópicos”. Mande uma mensagem no grupo e toque em “Detectar grupo”. " +
                "Vazio = notificações vão para o chat dos administradores.",
            style = MaterialTheme.typography.bodySmall,
        )
        Field(notifGroup, { notifGroup = it.trim() }, "Chat ID do supergrupo (-100…)")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { detectGroup() }, modifier = Modifier.weight(1f)) { Text("Detectar grupo") }
            OutlinedButton(onClick = { testGroup() }, modifier = Modifier.weight(1f)) { Text("Testar") }
        }
        SwitchRow("Criar um tópico automaticamente para cada app novo", autoTopic) { autoTopic = it }
        Field(defaultTopic, { defaultTopic = it.filter { c -> c.isDigit() } },
            "Tópico para apps sem tópico próprio (ID; vazio = Geral)", keyboard = KeyboardType.Number)

        Text("Apps com tópico próprio", style = MaterialTheme.typography.titleSmall)
        if (topicMap.isEmpty()) {
            Text("Nenhum.", style = MaterialTheme.typography.bodyMedium)
        } else {
            topicMap.entries.sortedWith(compareBy({ it.value }, { AppRemover.label(this@MainActivity, it.key).lowercase() }))
                .forEach { (pkg, t) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${AppRemover.label(this@MainActivity, pkg)} → tópico $t", style = MaterialTheme.typography.bodyMedium)
                            Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                        IconButton(onClick = { prefs.removeTopic(pkg); topicMap = prefs.notifTopics }) {
                            Icon(Icons.Filled.Delete, "Remover")
                        }
                    }
                }
        }
        OutlinedButton(onClick = { openTopicDialog() }) {
            Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Vincular apps a um tópico…")
        }
        SaveButton()
    }

    /**
     * Escolhe apps e o tópico. Com o ID vazio, o bot cria um tópico novo (com o nome do app)
     * para cada app escolhido.
     */
    @Composable
    private fun TopicDialog() {
        val apps = pickerApps
        val selected = remember { mutableStateListOf<String>() }
        var topic by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTopicDialog = false },
            title = { Text("Vincular apps a um tópico") },
            text = {
                Column {
                    OutlinedTextField(
                        value = topic,
                        onValueChange = { topic = it.filter { c -> c.isDigit() } },
                        label = { Text("ID do tópico (vazio = criar um por app)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Text(
                        "O ID aparece no link de uma mensagem do tópico: t.me/c/<grupo>/<ID do tópico>/<msg>. " +
                            "Ou envie /topico <app> dentro do tópico.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                    if (apps == null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(22.dp)); Spacer(Modifier.width(12.dp)); Text("Carregando apps…")
                        }
                    } else {
                        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                            apps.forEach { (pkg, name) ->
                                Row(
                                    Modifier.fillMaxWidth().clickableNoRipple {
                                        if (pkg in selected) selected.remove(pkg) else selected.add(pkg)
                                    },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = pkg in selected, onCheckedChange = {
                                        if (it) selected.add(pkg) else selected.remove(pkg)
                                    })
                                    Spacer(Modifier.width(4.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(name + (topicMap[pkg]?.let { " (tópico $it)" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                                        Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = apps != null && selected.isNotEmpty(),
                    onClick = {
                        showTopicDialog = false
                        linkTopic(selected.toList(), topic.toLongOrNull())
                    },
                ) { Text(if (topic.isBlank()) "Criar tópicos" else "Vincular") }
            },
            dismissButton = { TextButton(onClick = { showTopicDialog = false }) { Text("Cancelar") } },
        )
    }

    @Composable
    private fun WipeAppsCard() = SectionCard("Apps a remover no furto", Icons.Filled.DeleteForever) {
        Text(
            "No modo furto estes apps (mensagens, banco…) são removidos. Com Shizuku/root são desinstalados; " +
                "só com Device Owner os dados são apagados e o app é ocultado (volta ao sair do furto).",
            style = MaterialTheme.typography.bodySmall,
        )
        SwitchRow("Desinstalar (desligado: só apagar dados / ocultar)", wipeUninstall) { wipeUninstall = it }
        val label = if (wipeSelection.isEmpty()) "Nenhum app selecionado"
        else "${wipeSelection.size} app(s): " + wipeSelection.joinToString(", ") { AppRemover.label(this@MainActivity, it) }
        Text(label, style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { openPicker() }) {
            Icon(Icons.Filled.Apps, null); Spacer(Modifier.width(6.dp)); Text("Escolher apps…")
        }
        SaveButton()
    }

    @Composable
    private fun PermissionsButtonsCard() = SectionCard("Permissões", Icons.Filled.Key) {
        ActionButton("Permissões básicas (localização, SMS, câmera, microfone, galeria, telefone)") { requestBasic() }
        ActionButton("Localização em segundo plano (“o tempo todo”)") { requestBackgroundLocation() }
        ActionButton("Ativar administrador do dispositivo") { requestAdmin() }
        ActionButton("Ignorar otimização de bateria") { requestBattery() }
        ActionButton("Permitir sobreposição (foto/mensagem com o app fechado)") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        ActionButton("Acesso a notificações") {
            openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, "Configurações → Apps → Acesso a notificações")
        }
        ActionButton("Acessibilidade (controle sem Shizuku/root + autodefesa)") {
            openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS, "Configurações → Acessibilidade → Loc My Phone")
        }
        Text(
            "Android 13+: se o SMS aparecer bloqueado (“configuração restrita”), abra Informações do app → ⋮ → " +
                "“Permitir configurações restritas”.",
            style = MaterialTheme.typography.bodySmall,
        )
    }

    @Composable
    private fun ShizukuCard() {
        tick
        SectionCard("Shizuku (poderes de adb sem root)", Icons.Filled.Terminal) {
            Text(
                "Instale o Shizuku, ligue a Depuração sem fio e inicie o serviço. Com ele, sem computador: concede " +
                    "todas as permissões de uma vez, ativa o Device Owner e (enquanto roda) liga dados móveis, tira " +
                    "do modo avião e controla a tela.",
                style = MaterialTheme.typography.bodySmall,
            )
            val root = Shell.rootAvailable()
            AssistChip(
                onClick = {},
                leadingIcon = { Icon(Icons.Filled.Info, null) },
                label = { Text(Shell.shizukuStatus() + if (root) " · root disponível" else "") },
            )
            ActionButton("1. Autorizar este app no Shizuku") { toast(ShizukuSetup.requestPermission()); tick++ }
            ActionButton("2. Conceder todas as permissões via Shizuku") {
                runShizuku("Permissões") { ShizukuSetup.grantAll(this@MainActivity) }
            }
            ActionButton("3. Ativar Device Owner via Shizuku") { confirmSetDo() }
        }
    }

    @Composable
    private fun UpdatesCard() {
        tick
        SectionCard("Atualizações", Icons.Filled.SystemUpdate) {
            Text("Versão instalada: ${Updater.currentVersionName(this@MainActivity)}",
                style = MaterialTheme.typography.bodyMedium)
            Text(
                "O app não está em loja: ele verifica sozinho (a cada dia) se há um release novo no GitHub " +
                    "(${prefs.updateRepo}). Com Shizuku/root e a opção abaixo ligada, instala sozinho; " +
                    "senão, apenas avisa.",
                style = MaterialTheme.typography.bodySmall,
            )
            SwitchRow("Atualizar automaticamente (precisa Shizuku/root)", autoUpdate) { autoUpdate = it }
            if (autoUpdate && !Shell.privileged()) {
                Text("⚠️ Sem Shizuku/root agora: o app só vai avisar até isso estar disponível.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            OutlinedButton(onClick = { save(); checkUpdateNow() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(6.dp)); Text("Verificar agora")
            }
        }
    }

    private fun checkUpdateNow() {
        busy = "Verificando atualizações…"
        Thread {
            val cur = Updater.currentVersionName(this)
            val rel = Updater.latest(prefs.updateRepo)
            runOnUiThread {
                busy = null
                when {
                    rel == null -> info = "Atualização" to "Não consegui verificar agora. Versão instalada: $cur."
                    !Updater.isNewer(rel.version, cur) -> info = "Atualização" to "Você está na versão mais recente ($cur)."
                    prefs.autoUpdate && Shell.privileged() && rel.apkUrl != null -> autoInstall(rel)
                    else -> confirm = ConfirmSpec(
                        "Nova versão ${rel.tag}",
                        "Você tem $cur.\n\n" + rel.notes.take(300).ifBlank { "Toque em Abrir para ver o release." } +
                            "\n\nAbrir a página para baixar?",
                    ) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.pageUrl))) } }
                }
            }
        }.start()
    }

    private fun autoInstall(rel: Updater.Release) {
        busy = "Baixando ${rel.tag}…"
        Thread {
            val apk = Updater.download(this, rel)
            if (apk == null) {
                runOnUiThread { busy = null; info = "Atualização" to "Falhou ao baixar. Abra ${rel.pageUrl}" }
                return@Thread
            }
            runOnUiThread { busy = "Instalando ${rel.tag}…" }
            val (ok, out) = Shell.installApk(apk)
            apk.delete()
            runOnUiThread {
                busy = null
                info = "Atualização" to (if (ok) "✅ Atualizado para ${rel.tag}. O app vai reiniciar."
                else "⚠️ Falha ao instalar: ${out.take(200)}\nBaixe em ${rel.pageUrl}")
            }
        }.start()
    }

    @Composable
    private fun DeviceOwnerCard() {
        tick
        SectionCard("Device Owner (recomendado)", Icons.Filled.AdminPanelSettings) {
            Text(
                "Dá poder para impedir o modo avião, ligar Wi-Fi/GPS, travar atalhos rápidos e bloquear " +
                    "reset/desinstalação. Ative pelo botão do Shizuku acima ou, de um computador:\n\n" +
                    "adb shell dpm set-device-owner $packageName/.AdminReceiver\n\n" +
                    "Dados móveis não ligam nem pelo Device Owner: só com Shizuku ativo ou root.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (Enforcer.isDeviceOwner(this@MainActivity)) {
                ActionButton("Remover Device Owner (antes de desinstalar)") { confirmReleaseDo() }
            }
        }
    }

    // ------------------------------------------------------------------ widgets

    @Composable
    private fun Field(
        value: String,
        onChange: (String) -> Unit,
        label: String,
        password: Boolean = false,
        keyboard: KeyboardType = KeyboardType.Text,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        )
    }

    @Composable
    private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        Row(
            Modifier.fillMaxWidth().clickableNoRipple { onChange(!checked) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(8.dp))
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }

    @Composable
    private fun ActionButton(label: String, onClick: () -> Unit) {
        OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
            Text(label, textAlign = androidx.compose.ui.text.style.TextAlign.Start, modifier = Modifier.fillMaxWidth())
        }
    }

    @Composable
    private fun SaveButton() {
        Button(onClick = { if (save()) toast("Configurações salvas") }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Save, null); Spacer(Modifier.width(6.dp)); Text("Salvar")
        }
    }

    @Composable
    private fun LoadingDialog(text: String) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Aguarde") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp)); Spacer(Modifier.width(12.dp)); Text(text)
                }
            },
        )
    }

    @Composable
    private fun InfoDialog(title: String, message: String, onClose: () -> Unit) {
        AlertDialog(
            onDismissRequest = onClose,
            confirmButton = { TextButton(onClick = onClose) { Text("OK") } },
            title = { Text(title) },
            text = { Text(message) },
        )
    }

    @Composable
    private fun ConfirmDialog(spec: ConfirmSpec) {
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(spec.title) },
            text = { Text(spec.message) },
            confirmButton = {
                TextButton(onClick = { confirm = null; spec.action() }) { Text("Confirmar") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar") } },
        )
    }

    @Composable
    private fun AppPickerDialog() {
        val apps = pickerApps
        val forIgnore = pickerForIgnore
        val recent = remember { prefs.recentNotifApps.toSet() }
        val selected = remember {
            mutableStateListOf<String>().apply { addAll(if (forIgnore) prefs.notifIgnored else wipeSelection) }
        }
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text(if (forIgnore) "Ignorar notificações de…" else "Apps a remover no furto") },
            text = {
                if (apps == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp)); Spacer(Modifier.width(12.dp)); Text("Carregando apps…")
                    }
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        apps.forEach { (pkg, name) ->
                            Row(
                                Modifier.fillMaxWidth().clickableNoRipple {
                                    if (pkg in selected) selected.remove(pkg) else selected.add(pkg)
                                },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = pkg in selected, onCheckedChange = {
                                    if (it) selected.add(pkg) else selected.remove(pkg)
                                })
                                Spacer(Modifier.width(4.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        name + if (forIgnore && pkg in recent) " · notificou recentemente" else "",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = apps != null,
                    onClick = {
                        if (forIgnore) {
                            // Aplica na hora (como os comandos do bot), sem depender do "Salvar".
                            val now = prefs.notifIgnored
                            prefs.unignoreApps(now - selected.toSet())
                            prefs.ignoreApps(selected.toList())
                            ignoredApps = prefs.notifIgnored
                        } else {
                            wipeSelection.clear(); wipeSelection.addAll(selected)
                        }
                        showPicker = false
                    },
                ) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("Cancelar") } },
        )
    }

    private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
        this.then(Modifier.clickable(interactionSource = androidx.compose.foundation.interaction.MutableInteractionSource(), indication = null) { onClick() })

    // ------------------------------------------------------------------ dados / ações

    private fun permsList(): List<Pair<String, Boolean>> = listOf(
        "Localização" to Locator.hasPermission(this),
        "Local. 2º plano" to (Build.VERSION.SDK_INT < 29 || Device.has(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION)),
        "SMS" to (Device.has(this, Manifest.permission.RECEIVE_SMS) && Device.has(this, Manifest.permission.SEND_SMS)),
        "Câmera" to Device.has(this, Manifest.permission.CAMERA),
        "Microfone" to Recorder.hasPermission(this),
        "Galeria" to Gallery.hasPermission(this),
        "Telefone/SIM" to Device.has(this, Manifest.permission.READ_PHONE_STATE),
        "Notificações" to notifAccessOn(),
        "Acessibilidade" to A11yService.connected(),
        "Administrador" to Enforcer.isAdmin(this),
        "Bateria livre" to getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
        "Sobreposição" to Device.overlayAllowed(this),
        "Device Owner" to Enforcer.isDeviceOwner(this),
        "Root" to Shell.rootAvailable(),
        "Shizuku" to Shell.shizukuGranted(),
    )

    private fun save(): Boolean {
        val p = pin.trim()
        if (p.isNotEmpty() && (p.length < 4 || p.contains(' '))) {
            toast("O PIN precisa ter ao menos 4 caracteres e sem espaços")
            return false
        }
        prefs.botToken = token
        prefs.smsPin = p
        prefs.accessPassword = accessPw.trim()
        prefs.autoStolenSim = autoSim
        prefs.autoStolenFailed = autoFailed
        prefs.failedThreshold = threshold.toIntOrNull() ?: 3
        prefs.reportIntervalMin = interval.toIntOrNull() ?: 5
        prefs.smsIntervalMin = smsInterval.toIntOrNull() ?: 15
        prefs.blockQsLocked = blockQs
        prefs.blockReset = blockReset
        prefs.blockAirplaneAlways = blockAirplane
        prefs.forwardNotifications = fwdNotif
        prefs.reactOnTamper = reactOnTamper
        prefs.autoUpdate = autoUpdate
        if (calcMode && calcSecret.trim().length < 3) {
            toast("Defina um código secreto de pelo menos 3 dígitos para a calculadora.")
            return false
        }
        prefs.disguised = disguised
        prefs.calcSecret = calcSecret
        prefs.disguiseMode = if (calcMode) "calculator" else "none"
        Disguise.refresh(this)
        prefs.wipeAppsUninstall = wipeUninstall
        prefs.wipeApps = wipeSelection.joinToString(",")
        val g = notifGroup.trim()
        if (g.isNotEmpty() && !Regex("-\\d{5,20}").matches(g)) {
            toast("O chat ID do supergrupo começa com - (ex.: -1001234567890)")
            return false
        }
        prefs.notifGroup = g
        prefs.notifAutoTopic = autoTopic && g.isNotEmpty()
        prefs.notifDefaultTopic = defaultTopic.toLongOrNull() ?: 0L
        loadedGroup = prefs.notifGroup
        Thread { Enforcer.applyBaseline(this) }.start()
        tick++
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
        window.decorView.postDelayed({ tick++ }, 800)
    }

    private fun detectChat() {
        val t = token.trim()
        if (t.isBlank()) return toast("Cole o token primeiro")
        if (GuardService.running) {
            return toast("Com a proteção ativa, a pessoa manda uma mensagem ao bot e você usa “admin add tg”.")
        }
        busy = "Procurando mensagem no bot…"
        Thread {
            val msg = try {
                val updates = Telegram.getUpdates(t, -1, 0)
                if (updates.length() == 0) "Nenhuma mensagem. Envie algo ao bot e tente de novo."
                else {
                    val m = updates.getJSONObject(updates.length() - 1).optJSONObject("message")
                    val c = m?.getJSONObject("chat")
                    if (c == null) "Mensagem inválida" else {
                        val id = c.getLong("id").toString()
                        val nome = listOfNotNull(
                            c.optString("first_name").takeIf { it.isNotBlank() },
                            c.optString("last_name").takeIf { it.isNotBlank() },
                        ).joinToString(" ")
                        val novo = id !in prefs.chatIds
                        prefs.addChatId(id, nome)
                        runOnUiThread { tgAdmins = prefs.chatIds }
                        (if (novo) "Administrador adicionado: " else "Já estava na lista: ") +
                            (nome.ifBlank { "chat $id" }) + " ($id)"
                    }
                }
            } catch (e: Exception) {
                "Erro: ${e.message}"
            }
            runOnUiThread { busy = null; info = "Detectar administrador" to msg }
        }.start()
    }

    private fun testTelegram() {
        if (!save()) return
        busy = "Enviando mensagem de teste…"
        Thread {
            val msg = try {
                val me = Telegram.getMe(prefs.botToken)
                if (prefs.chatIds.isEmpty()) throw IllegalStateException("informe ao menos um chat ID")
                val res = prefs.chatIds.map { id ->
                    try {
                        Telegram.sendMessage(prefs.botToken, id, "✅ Loc My Phone conectado.\n\n" + Commands.HELP)
                        "✅ $id"
                    } catch (e: Exception) {
                        "❌ $id: ${e.message}"
                    }
                }
                "Bot @${me.optString("username")}:\n" + res.joinToString("\n")
            } catch (e: Exception) {
                "Erro: ${e.message}"
            }
            runOnUiThread { busy = null; info = "Testar Telegram" to msg }
        }.start()
    }

    private fun openPicker(forIgnore: Boolean = false) {
        pickerForIgnore = forIgnore
        showPicker = true
        // Para ignorar: primeiro os que notificaram por último e os já ignorados (inclui apps
        // sem ícone na tela inicial, como serviços do sistema).
        loadApps(if (forIgnore) (prefs.recentNotifApps + prefs.notifIgnored).distinct() else emptyList())
    }

    private fun openTopicDialog() {
        if (notifGroup.isBlank()) return toast("Informe ou detecte o supergrupo primeiro")
        showTopicDialog = true
        loadApps()
    }

    /** Detecta o supergrupo pela última mensagem recebida num grupo. */
    private fun detectGroup() {
        val t = token.trim()
        if (t.isBlank()) return toast("Configure o token do bot primeiro")
        if (GuardService.running) {
            return toast("Com a proteção ativa, envie /grupo dentro do grupo: o bot configura sozinho.")
        }
        busy = "Procurando mensagem de grupo…"
        Thread {
            val msg = try {
                val updates = Telegram.getUpdates(t, 0, 0)
                var found: org.json.JSONObject? = null
                for (i in updates.length() - 1 downTo 0) {
                    val u = updates.getJSONObject(i)
                    val m = u.optJSONObject("message") ?: u.optJSONObject("my_chat_member") ?: continue
                    val c = m.optJSONObject("chat") ?: continue
                    if (c.optString("type") == "supergroup" || c.optString("type") == "group") { found = c; break }
                }
                if (found == null) "Nenhuma mensagem de grupo encontrada. Envie algo no grupo (ex.: /grupo) e tente de novo."
                else {
                    val id = found.getLong("id").toString()
                    runOnUiThread { notifGroup = id }
                    "Grupo “${found.optString("title")}” detectado: $id" +
                        if (found.optBoolean("is_forum")) "" else
                            "\n\n⚠️ Os tópicos não estão ativados neste grupo (ou ele ainda não virou supergrupo)."
                }
            } catch (e: Exception) {
                "Erro: ${e.message}"
            }
            runOnUiThread { busy = null; info = "Detectar grupo" to msg }
        }.start()
    }

    private fun testGroup() {
        if (!save()) return
        if (prefs.notifGroup.isBlank()) return toast("Informe o chat ID do supergrupo")
        busy = "Enviando ao grupo…"
        Thread {
            val msg = try {
                Telegram.sendMessage(prefs.botToken, prefs.notifGroup,
                    "✅ Loc My Phone: as notificações vão chegar neste grupo.", null, prefs.notifDefaultTopic.takeIf { it > 0 })
                "Mensagem enviada ao grupo."
            } catch (e: Exception) {
                "Erro: ${e.message}"
            }
            runOnUiThread { busy = null; info = "Testar grupo" to msg }
        }.start()
    }

    /** Vincula os apps ao tópico [topic]; null = o bot cria um tópico por app. */
    private fun linkTopic(pkgs: List<String>, topic: Long?) {
        if (!save()) return
        if (topic != null) {
            pkgs.forEach { prefs.setTopic(it, topic) }
            topicMap = prefs.notifTopics
            return toast("${pkgs.size} app(s) vinculado(s) ao tópico $topic")
        }
        busy = "Criando tópicos…"
        Thread {
            val lines = pkgs.map { pkg ->
                val name = AppRemover.label(this, pkg)
                try {
                    val id = Telegram.createForumTopic(prefs.botToken, prefs.notifGroup, name)
                    prefs.setTopic(pkg, id)
                    "✅ $name → tópico $id"
                } catch (e: Exception) {
                    "❌ $name: ${e.message}"
                }
            }
            val hint = if (lines.any { it.startsWith("❌") })
                "\n\nO bot precisa ser administrador do grupo com a permissão “Gerenciar tópicos”, e os tópicos " +
                    "precisam estar ativados." else ""
            runOnUiThread { busy = null; topicMap = prefs.notifTopics; info = "Criar tópicos" to lines.joinToString("\n") + hint }
        }.start()
    }

    /** [first]: pacotes que aparecem no topo da lista, na ordem dada. */
    private fun loadApps(first: List<String> = emptyList()) {
        pickerApps = null
        Thread {
            val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val launcher = runCatching { packageManager.queryIntentActivities(launch, 0) }.getOrNull().orEmpty()
                .map { it.activityInfo.packageName }
                .toSortedSet()
                .filter { it != packageName && it !in first }
                .map { it to AppRemover.label(this, it) }
                .sortedBy { it.second.lowercase() }
            val top = first.filter { it != packageName }.map { it to AppRemover.label(this, it) }
            runOnUiThread { pickerApps = top + launcher }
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
        permLauncher.launch(list.toTypedArray())
    }

    private fun requestBackgroundLocation() {
        if (!Locator.hasPermission(this)) return toast("Conceda primeiro a localização básica")
        if (Build.VERSION.SDK_INT >= 29) {
            permLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        }
    }

    @Suppress("DEPRECATION")
    private fun requestAdmin() {
        if (Enforcer.isAdmin(this)) return toast("Já é administrador")
        val i = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, Enforcer.admin(this))
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.admin_desc))
        resultLauncher.launch(i)
    }

    @android.annotation.SuppressLint("BatteryLife")
    private fun requestBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) return toast("Já liberado")
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    private fun openSettings(action: String, fallback: String) {
        runCatching { startActivity(Intent(action)) }.onFailure { toast("Abra em $fallback") }
    }

    private fun runShizuku(title: String, block: () -> String) {
        busy = "Executando via Shizuku…"
        Thread {
            val out = block()
            runOnUiThread {
                busy = null
                info = title to out
                tick++
                if (GuardService.running) GuardService.start(this)
            }
        }.start()
    }

    private fun confirmSetDo() {
        if (Enforcer.isDeviceOwner(this)) return toast("O app já é Device Owner")
        confirm = ConfirmSpec(
            "Ativar Device Owner?",
            "Antes, remova TODAS as contas do aparelho (Google, Samsung…) em Configurações → Contas. " +
                "Depois de ativar, pode adicioná-las de volta. Para desinstalar no futuro, use “Remover Device Owner”.",
        ) { runShizuku("Device Owner") { ShizukuSetup.setDeviceOwner(this) } }
    }

    private fun confirmReleaseDo() {
        confirm = ConfirmSpec(
            "Remover Device Owner?",
            "As proteções avançadas (bloqueio do modo avião, reset etc.) deixam de funcionar. Para voltar será preciso o adb de novo.",
        ) { toast(Enforcer.releaseDeviceOwner(this)); tick++ }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
