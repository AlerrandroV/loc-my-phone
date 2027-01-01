package io.github.alerrandrov.locmyphone

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Cobre a tela com uma sobreposição em cima de todos os apps, que não pode ser
 * dispensada pelo ladrão (só sai pelo comando "destravar"). Usa SYSTEM_ALERT_WINDOW,
 * então funciona mesmo sem Device Owner.
 *
 * Desenho: fundo escuro calmo, um cadeado âmbar como único elemento com cor,
 * hierarquia de status/título/corpo e o contato do dono no rodapé. A sobreposição
 * continua "cega": engole todos os toques e o botão Voltar.
 */
object LockOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null

    private const val BG = 0xFF0D0E11.toInt()
    private const val LINE = 0x14FFFFFF
    private const val T1 = 0xFFF2F3F5.toInt()
    private const val T2 = 0xFFA0A4AD.toInt()
    private const val T3 = 0xFF6B6F78.toInt()
    private const val ACCENT = 0xFFE6A23C.toInt()

    fun isShowing() = view != null

    fun show(ctx: Context, message: String): String {
        if (!Device.overlayAllowed(ctx)) return "Falhou: falta a permissão de sobreposição."
        main.post {
            if (view != null) (view as? Container)?.setBody(message) else add(ctx.applicationContext, message)
        }
        Prefs(ctx).let { it.lockOverlay = true; it.lockMessage = message }
        return "Tela travada por sobreposição. Envie \"destravar\" para liberar."
    }

    fun hide(ctx: Context): String {
        Prefs(ctx).lockOverlay = false
        main.post {
            view?.let { v ->
                runCatching { ctx.applicationContext.getSystemService(WindowManager::class.java).removeView(v) }
            }
            view = null
        }
        return "Sobreposição removida."
    }

    /** Rechama ao iniciar o serviço, se estava travado. */
    fun restoreIfNeeded(ctx: Context) {
        val p = Prefs(ctx)
        if (p.lockOverlay && view == null) show(ctx, p.lockMessage.ifBlank { defaultMessage(ctx) })
    }

    /** Agora é apenas o corpo da mensagem; título, status e contato são fixos. */
    fun defaultMessage(ctx: Context): String =
        "Este celular foi reportado como perdido ou furtado."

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
        private val body: TextView

        private fun dp(v: Int) =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

        private fun tv(text: String, sp: Float, color: Int, medium: Boolean = false): TextView =
            TextView(context).apply {
                this.text = text
                textSize = sp
                setTextColor(color)
                if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            }

        init {
            orientation = VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(24), dp(28), dp(24), dp(28))
            isClickable = true
            isFocusableInTouchMode = true

            // Bloco central: cresce e centraliza na vertical, conteúdo à esquerda.
            val center = LinearLayout(ctx).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
            }

            center.addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_lock)
                imageTintList = ColorStateList.valueOf(ACCENT)
                layoutParams = LayoutParams(dp(44), dp(44)).apply { bottomMargin = dp(16) }
            })

            val eyebrow = LinearLayout(ctx).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            eyebrow.addView(View(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ACCENT) }
                layoutParams = LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) }
            })
            eyebrow.addView(tv("Bloqueado", 13f, T2))
            center.addView(eyebrow)

            center.addView(tv("Aparelho bloqueado", 24f, T1, medium = true).apply {
                (layoutParams as LayoutParams).topMargin = dp(12)
            })

            body = tv(message, 15f, T2).apply {
                (layoutParams as LayoutParams).topMargin = dp(8)
                maxWidth = dp(260)
                setLineSpacing(dp(4).toFloat(), 1f)
            }
            center.addView(body)

            addView(center)

            // Rodapé: contato do dono (texto; a sobreposição não aceita toques).
            val n = Prefs(ctx).primaryNumber
            if (n.isNotBlank()) {
                addView(View(ctx).apply {
                    setBackgroundColor(LINE)
                    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply { bottomMargin = dp(20) }
                })
                addView(tv("Dono do aparelho", 12f, T3))
                addView(tv(n, 17f, T1).apply {
                    fontFeatureSettings = "tnum"
                    letterSpacing = 0.01f
                    setPadding(0, dp(2), 0, 0)
                })
            }
        }

        fun setBody(m: String) { body.text = m }

        // Engole o botão Voltar.
        override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean = true
    }
}
