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

    private const val NEED = "Controle de tela precisa do Shizuku ativo ou de root."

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

    /** Retorna (JPEG, legenda) ou (null, erro). */
    fun screenshot(grid: Boolean): Pair<ByteArray?, String> {
        if (!Shell.privileged()) return null to NEED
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

    fun tap(x: Int, y: Int) = exec("input tap $x $y", "👆 Toque em $x,$y")

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Int = 300) =
        exec("input swipe $x1 $y1 $x2 $y2 $ms", "👉 Deslizou de $x1,$y1 até $x2,$y2")

    fun scroll(up: Boolean): String {
        val (w, h) = size() ?: return NEED
        val x = w / 2
        // "rolar baixo" = ver o conteúdo de baixo = dedo sobe.
        return if (up) swipe(x, h * 3 / 10, x, h * 7 / 10) else swipe(x, h * 7 / 10, x, h * 3 / 10)
    }

    fun type(text: String): String {
        // `input text` não aceita espaço literal: usa %s. Aspas simples são escapadas para o shell.
        val arg = text.replace(" ", "%s").replace("'", "'\\''")
        return exec("input text '$arg'", "⌨️ Digitado: $text")
    }

    fun key(name: String): String {
        val code = keys[name] ?: name.toIntOrNull()
            ?: return "Tecla desconhecida. Use: " + keys.keys.joinToString(", ")
        return exec("input keyevent $code", "⌨️ Tecla $name")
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
