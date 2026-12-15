package io.github.alerrandrov.locmyphone

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Mostra uma mensagem do dono por cima da tela de bloqueio. */
class MessageActivity : Activity() {
    companion object {
        const val EXTRA_TEXT = "text"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#B00020"))
            setPadding(pad, pad, pad, pad)
        }
        val text = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 26f
            gravity = Gravity.CENTER
        }
        layout.addView(text)
        val trusted = Prefs(this).primaryNumber
        if (trusted.isNotBlank()) {
            layout.addView(TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 18f
                gravity = Gravity.CENTER
                setPadding(0, pad, 0, pad)
                setText("Contato do dono: $trusted")
            })
        }
        layout.addView(Button(this).apply {
            setText("OK")
            setOnClickListener { finish() }
        })
        setContentView(layout)
        text.text = intent.getStringExtra(EXTRA_TEXT) ?: ""
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }
}
