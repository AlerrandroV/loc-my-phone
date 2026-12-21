package io.github.alerrandrov.locmyphone

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Mostra uma mensagem do dono por cima da tela de bloqueio. Mesma linguagem da
 * sobreposição: fundo escuro calmo, a mensagem como conteúdo principal e o contato
 * do dono como ação ("Ligar para o dono", via discador).
 */
class MessageActivity : Activity() {
    companion object {
        const val EXTRA_TEXT = "text"
    }

    private val BG = 0xFF0D0E11.toInt()
    private val LINE = 0x14FFFFFF
    private val T1 = 0xFFF2F3F5.toInt()
    private val T2 = 0xFFA0A4AD.toInt()
    private val T3 = 0xFF6B6F78.toInt()
    private val ACCENT = 0xFFE6A23C.toInt()
    private val BTN = 0xFFF2F3F5.toInt()
    private val BTN_T = 0xFF111317.toInt()

    private fun dp(v: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.decorView.setBackgroundColor(BG)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        setContentView(build())
    }

    private fun build(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(24), dp(32), dp(24), dp(28))
        }

        // Topo: cadeado + rótulo.
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_lock)
            imageTintList = ColorStateList.valueOf(ACCENT)
        }, LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) })
        top.addView(tv("Mensagem do dono", 12f, T3))
        root.addView(top, wrap().apply { bottomMargin = dp(28) })

        // Mensagem (conteúdo principal): cresce e empurra o contato para o rodapé.
        root.addView(tv(intent.getStringExtra(EXTRA_TEXT).orEmpty(), 21f, T1).apply {
            setLineSpacing(dp(5).toFloat(), 1f)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Rodapé: contato + ações.
        addDivider(root)
        val n = Prefs(this).primaryNumber
        if (n.isNotBlank()) {
            root.addView(tv("Dono do aparelho", 12f, T3))
            root.addView(tv(n, 17f, T1).apply {
                fontFeatureSettings = "tnum"
                letterSpacing = 0.01f
                setPadding(0, dp(2), 0, 0)
            })
            root.addView(callButton(n), wrap().apply { topMargin = dp(16); height = dp(48) })
        }
        root.addView(ghostButton("Fechar") { finish() }, wrap().apply { topMargin = dp(10); height = dp(48) })

        return root
    }

    private fun tv(text: String, sp: Float, color: Int, medium: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sp
            setTextColor(color)
            if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    private fun wrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
    )

    private fun addDivider(root: LinearLayout) {
        root.addView(View(this).apply { setBackgroundColor(LINE) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(20); bottomMargin = dp(20)
            })
    }

    private fun callButton(number: String): View {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            background = GradientDrawable().apply { setColor(BTN); cornerRadius = dp(12).toFloat() }
            setOnClickListener {
                runCatching {
                    val digits = number.filter { it == '+' || it.isDigit() }
                    startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
        b.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_phone)
            imageTintList = ColorStateList.valueOf(BTN_T)
        }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
        b.addView(tv("Ligar para o dono", 15f, BTN_T, medium = true))
        return b
    }

    private fun ghostButton(text: String, onClick: () -> Unit): View =
        TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(T2)
            gravity = Gravity.CENTER
            isClickable = true
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), LINE)
            }
            setOnClickListener { onClick() }
        }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }
}
