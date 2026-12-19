package io.github.alerrandrov.locmyphone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Serviço de acessibilidade: controle da interface SEM Shizuku/root (toques, gestos,
 * clicar por texto, ler a tela) e autodefesa no modo furto (volta à tela inicial quando
 * tentam desinstalar o app ou desativar o administrador).
 *
 * Diferente do Shizuku, continua ligado após reiniciar o aparelho.
 */
class A11yService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val prefs = Prefs(this)
        // Autodefesa: no modo furto, ou sempre que "reagir se mexerem" estiver ligado.
        if (!prefs.enabled || (!prefs.stolen && !prefs.reactOnTamper)) return
        // Não atrapalha o dono enquanto ele mexe no app (janela de manutenção).
        if (prefs.inMaintenance()) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        // Tela de desinstalação (package installer): volta para a Home.
        if (pkg.contains("packageinstaller") || pkg.contains("packageverifier")) {
            defend("tentativa de desinstalação", prefs)
            return
        }
        // Configurações mostrando a tela do administrador/deste app: volta para a Home.
        if (pkg.contains("settings")) {
            val root = rootInActiveWindow ?: return
            val txt = collectText(root, StringBuilder(), 0).toString().lowercase()
            val suspeito = ("loc my phone" in txt || "administrador" in txt || "device admin" in txt ||
                "desativar" in txt || "desinstalar" in txt || "force stop" in txt || "forçar parada" in txt)
            if (suspeito) defend("tela de configurações sensível", prefs)
        }
    }

    private fun defend(reason: String, prefs: Prefs) {
        performGlobalAction(GLOBAL_ACTION_HOME)
        if (prefs.stolen) {
            // Já em furto: só volta para a Home e registra.
            GuardService.start(this, GuardService.ACTION_ALERT) {
                it.putExtra(GuardService.EXTRA_TEXT, "🛡 Autodefesa: bloqueei o acesso ($reason).")
            }
        } else {
            // Primeira mexida: reage na hora (foto + modo furto, conforme configurado).
            GuardService.start(this, GuardService.ACTION_TAMPER) {
                it.putExtra(GuardService.EXTRA_TEXT, reason)
            }
        }
    }

    // ------------------------------------------------------------ ações remotas

    fun tap(x: Int, y: Int): Boolean = gesture {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        it.addStroke(GestureDescription.StrokeDescription(path, 0, 60))
    }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Int): Boolean = gesture {
        val path = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
        it.addStroke(GestureDescription.StrokeDescription(path, 0, ms.toLong().coerceIn(50, 5_000)))
    }

    private fun gesture(build: (GestureDescription.Builder) -> Unit): Boolean {
        val b = GestureDescription.Builder()
        build(b)
        val desc = b.build()
        val latch = CountDownLatch(1)
        var ok = false
        main.post {
            val dispatched = dispatchGesture(desc, object : GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { ok = true; latch.countDown() }
                override fun onCancelled(d: GestureDescription?) { ok = false; latch.countDown() }
            }, null)
            if (!dispatched) latch.countDown()
        }
        latch.await(6, TimeUnit.SECONDS)
        return ok
    }

    fun scroll(up: Boolean): Boolean {
        val b = android.graphics.Rect()
        rootInActiveWindow?.getBoundsInScreen(b)
        val w = if (b.width() > 0) b.width() else resources.displayMetrics.widthPixels
        val h = if (b.height() > 0) b.height() else resources.displayMetrics.heightPixels
        val x = w / 2
        return if (up) swipe(x, h * 3 / 10, x, h * 7 / 10, 300) else swipe(x, h * 7 / 10, x, h * 3 / 10, 300)
    }

    /** Escreve no campo com foco (se houver um editável focado). */
    fun setText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findNode(root) { it.isEditable }
            ?: return false
        val args = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun recents() = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun notifications() = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    /** Clica no primeiro elemento cujo texto/descrição contém [text]. */
    fun clickByText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = text.lowercase()
        val node = findNode(root) { n ->
            (n.text?.toString()?.lowercase()?.contains(target) == true ||
                n.contentDescription?.toString()?.lowercase()?.contains(target) == true)
        } ?: return false
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            n = n.parent
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /** Texto visível na tela atual. */
    fun readScreen(): String {
        val root = rootInActiveWindow ?: return "(tela vazia ou protegida)"
        val sb = collectText(root, StringBuilder(), 0)
        return sb.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }
            .distinct().joinToString("\n").ifBlank { "(sem texto legível)" }
    }

    private fun findNode(
        node: AccessibilityNodeInfo?,
        pred: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        node ?: return null
        if (pred(node)) return node
        for (i in 0 until node.childCount) {
            val r = findNode(node.getChild(i), pred)
            if (r != null) return r
        }
        return null
    }

    private fun collectText(node: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int): StringBuilder {
        if (node == null || depth > 40 || sb.length > 6_000) return sb
        node.text?.let { if (it.isNotBlank()) sb.append(it).append('\n') }
        node.contentDescription?.let { if (it.isNotBlank()) sb.append(it).append('\n') }
        for (i in 0 until node.childCount) collectText(node.getChild(i), sb, depth + 1)
        return sb
    }

    companion object {
        @Volatile
        var instance: A11yService? = null
            private set

        fun connected() = instance != null

        fun component(pkg: String) = "$pkg/io.github.alerrandrov.locmyphone.A11yService"
    }
}
