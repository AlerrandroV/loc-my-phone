package io.github.alerrandrov.locmyphone

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Cobre a tela com uma sobreposição em cima de todos os apps, que não pode ser
 * dispensada pelo ladrão (só sai pelo comando "destravar"). Usa SYSTEM_ALERT_WINDOW,
 * então funciona mesmo sem Device Owner.
 */
object LockOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null

    fun isShowing() = view != null

    fun show(ctx: Context, message: String): String {
        if (!Device.overlayAllowed(ctx)) return "Falhou: falta a permissão de sobreposição."
        main.post {
            if (view != null) (view as? Container)?.setMessage(message) else add(ctx.applicationContext, message)
        }
        Prefs(ctx).let { it.lockOverlay = true; it.lockMessage = message }
        return "🔒 Tela travada por sobreposição. Envie \"destravar\" para liberar."
    }

    fun hide(ctx: Context): String {
        Prefs(ctx).lockOverlay = false
        main.post {
            view?.let { v ->
                runCatching { ctx.applicationContext.getSystemService(WindowManager::class.java).removeView(v) }
            }
            view = null
        }
        return "🔓 Sobreposição removida."
    }

    /** Rechama ao iniciar o serviço, se estava travado. */
    fun restoreIfNeeded(ctx: Context) {
        val p = Prefs(ctx)
        if (p.lockOverlay && view == null) show(ctx, p.lockMessage.ifBlank { defaultMessage(ctx) })
    }

    fun defaultMessage(ctx: Context): String {
        val n = Prefs(ctx).primaryNumber
        return "APARELHO BLOQUEADO\n\nEste celular foi reportado como perdido/furtado." +
            if (n.isNotBlank()) "\n\nContato do dono: $n" else ""
    }

    private fun add(ctx: Context, message: String) {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            PixelFormat.OPAQUE,
        )
        val container = Container(ctx, message)
        runCatching {
            wm.addView(container, lp)
            view = container
        }
    }

    /** View que consome todos os toques e teclas, impedindo o uso por baixo. */
    private class Container(ctx: Context, message: String) : LinearLayout(ctx) {
        private val label: TextView

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F2000000"))
            val pad = (28 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            isClickable = true
            isFocusableInTouchMode = true
            label = TextView(ctx).apply {
                setTextColor(Color.WHITE)
                textSize = 24f
                gravity = Gravity.CENTER
                text = message
            }
            addView(label)
        }

        fun setMessage(m: String) { label.text = m }

        // Engole o botão Voltar.
        override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean = true
    }
}
