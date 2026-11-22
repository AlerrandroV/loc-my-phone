package io.github.alerrandrov.locmyphone

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.ByteArrayOutputStream

/**
 * Controle remoto da tela via shell privilegiado (Shizuku ou root):
 * print da tela, toques, gestos, digitação e teclas.
 */
object RemoteScreen {

    private const val NEED = "Controle de tela precisa do Shizuku ativo, root ou do serviço de acessibilidade."
    private const val NEED_SHOT = "Print da tela precisa do Shizuku ativo ou de root."

    private fun a11y() = A11yService.instance

    private val keys = mapOf(
        "home" to 3, "inicio" to 3, "voltar" to 4, "back" to 4,
        "recentes" to 187, "apps" to 187, "power" to 26, "energia" to 26,
        "menu" to 82, "enter" to 66, "ok" to 66, "apagar" to 67, "backspace" to 67,
        "acordar" to 224, "wake" to 224, "dormir" to 223, "sleep" to 223,
        "volume+" to 24, "volup" to 24, "volume-" to 25, "voldown" to 25,
        "notificacoes" to 83, "busca" to 84,
    )

    /** Largura × altura física da tela, via `wm size`. */
    fun size(): Pair<Int, Int>? {
        val out = Shell.run("wm size").text
        val m = Regex("(\\d+)x(\\d+)").findAll(out).lastOrNull() ?: return null
        return m.groupValues[1].toInt() to m.groupValues[2].toInt()
    }

    /** Alguma via de controle disponível (shell privilegiado ou acessibilidade). */
    fun controllable() = Shell.privileged() || A11yService.connected()

    /** Retorna (JPEG, legenda) ou (null, erro). */
    fun screenshot(grid: Boolean): Pair<ByteArray?, String> {
        if (!Shell.privileged()) return null to NEED_SHOT
        val r = Shell.run("screencap -p", timeoutSec = 20)
        val bmp = BitmapFactory.decodeByteArray(r.bytes, 0, r.bytes.size)
            ?: return null to "Falhou ao capturar a tela: " + r.text.take(200)
        val w = bmp.width
        val h = bmp.height
        val out = if (grid) drawGrid(bmp) else bmp
        val jpeg = ByteArrayOutputStream().use {
            out.compress(Bitmap.CompressFormat.JPEG, 80, it)
            it.toByteArray()
        }
        return jpeg to "🖥 Tela ${w}×$h – use: toque X Y | deslizar X1 Y1 X2 Y2 | digitar texto | tecla nome"
    }

    private fun drawGrid(src: Bitmap): Bitmap {
        val bmp = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(bmp)
        val step = if (bmp.width >= 1000) 200 else 100
        val line = Paint().apply { color = Color.argb(150, 255, 0, 80); strokeWidth = 2f }
        val text = Paint().apply {
            color = Color.YELLOW
            textSize = bmp.width / 30f
            isAntiAlias = true
            setShadowLayer(4f, 0f, 0f, Color.BLACK)
        }
        var x = step
        while (x < bmp.width) {
            c.drawLine(x.toFloat(), 0f, x.toFloat(), bmp.height.toFloat(), line)
            c.drawText("$x", x + 4f, text.textSize, text)
            x += step
        }
        var y = step
        while (y < bmp.height) {
            c.drawLine(0f, y.toFloat(), bmp.width.toFloat(), y.toFloat(), line)
            c.drawText("$y", 4f, y - 4f, text)
            y += step
        }
        return bmp
    }

    private fun exec(cmd: String, ok: String): String {
        if (!Shell.privileged()) return NEED
        val r = Shell.run(cmd)
        return if (r.ok) ok else "Falhou: " + r.text.trim().take(200)
    }

    /** Tenta via shell (Shizuku/root); se não houver, cai para a acessibilidade. */
    private fun shellOrA11y(cmd: String, ok: String, a11y: (A11yService) -> Boolean): String {
        if (Shell.privileged()) {
            val r = Shell.run(cmd)
            return if (r.ok) ok else "Falhou: " + r.text.trim().take(200)
        }
        val svc = a11y() ?: return NEED
        return if (a11y(svc)) "$ok (acessibilidade)" else "Falhou pela acessibilidade."
    }

    fun tap(x: Int, y: Int) = shellOrA11y("input tap $x $y", "👆 Toque em $x,$y") { it.tap(x, y) }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Int = 300) =
        shellOrA11y("input swipe $x1 $y1 $x2 $y2 $ms", "👉 Deslizou de $x1,$y1 até $x2,$y2") {
            it.swipe(x1, y1, x2, y2, ms)
        }

    fun scroll(up: Boolean): String {
        if (Shell.privileged()) {
            val (w, h) = size() ?: return NEED
            val x = w / 2
            return if (up) swipe(x, h * 3 / 10, x, h * 7 / 10) else swipe(x, h * 7 / 10, x, h * 3 / 10)
        }
        val svc = a11y() ?: return NEED
        return if (svc.scroll(up)) "↕️ Rolou (acessibilidade)" else "Falhou ao rolar."
    }

    fun type(text: String): String {
        if (Shell.privileged()) {
            // `input text` não aceita espaço literal: usa %s. Aspas simples são escapadas para o shell.
            val arg = text.replace(" ", "%s").replace("'", "'\\''")
            return exec("input text '$arg'", "⌨️ Digitado: $text")
        }
        val svc = a11y() ?: return NEED
        return if (svc.setText(text)) "⌨️ Digitado: $text (acessibilidade)"
        else "Falhou: toque antes num campo de texto (a acessibilidade escreve no campo focado)."
    }

    fun key(name: String): String {
        // Pela acessibilidade, as teclas de navegação viram ações globais.
        if (!Shell.privileged()) {
            val svc = a11y() ?: return NEED
            val done = when (name) {
                "voltar", "back" -> svc.back()
                "home", "inicio" -> svc.home()
                "recentes", "apps" -> svc.recents()
                "notificacoes" -> svc.notifications()
                else -> return "Pela acessibilidade só dá: voltar, home, recentes, notificacoes."
            }
            return if (done) "⌨️ Tecla $name (acessibilidade)" else "Falhou."
        }
        val code = keys[name] ?: name.toIntOrNull()
            ?: return "Tecla desconhecida. Use: " + keys.keys.joinToString(", ")
        return exec("input keyevent $code", "⌨️ Tecla $name")
    }

    fun clickText(text: String): String {
        val svc = a11y()
        if (svc != null && svc.clickByText(text)) return "👆 Cliquei em \"$text\" (acessibilidade)"
        if (svc == null && !Shell.privileged()) return NEED
        return "Não achei \"$text\" na tela (ou não é clicável)."
    }

    fun readScreen(): String {
        val svc = a11y() ?: return "Leitura da tela precisa do serviço de acessibilidade ligado."
        return "📄 Tela atual:\n" + svc.readScreen()
    }

    fun open(pkg: String): String =
        exec("monkey -p $pkg -c android.intent.category.LAUNCHER 1", "📱 Abrindo $pkg")

    fun listApps(): String {
        if (!Shell.privileged()) return NEED
        val r = Shell.run("pm list packages -3")
        return r.text.lines().map { it.removePrefix("package:").trim() }.filter { it.isNotEmpty() }
            .sorted().joinToString("\n").ifEmpty { "Nenhum app encontrado." }
    }

    fun isSafePackage(pkg: String) = Regex("[A-Za-z0-9_.]+").matches(pkg)
}
