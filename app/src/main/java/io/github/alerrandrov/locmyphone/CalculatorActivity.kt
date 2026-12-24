package io.github.alerrandrov.locmyphone

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.EditText
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs

/**
 * Calculadora 100% funcional que serve de disfarce para o Loc My Phone.
 * Ao digitar a sequência secreta e pressionar "=", pede a digital (ou a credencial
 * do aparelho / o PIN do app) e abre o painel. Qualquer outra conta é calculada
 * normalmente, então a tela se comporta como uma calculadora comum.
 */
class CalculatorActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CalculatorScreen(
                secret = { Prefs(this@CalculatorActivity).calcSecret },
                onSecret = { unlock() },
            )
        }
    }

    // ---- Desbloqueio ----

    private fun unlock() {
        val bm = BiometricManager.from(this)
        val canCred = Build.VERSION.SDK_INT >= 30 &&
            bm.canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
        val canStrong = bm.canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        val canWeak = bm.canAuthenticate(BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
        when {
            canCred -> prompt(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, withPin = false)
            canStrong -> prompt(BIOMETRIC_STRONG, withPin = true)
            canWeak -> prompt(BIOMETRIC_WEAK, withPin = true)
            else -> pinFallback()
        }
    }

    private fun prompt(authenticators: Int, withPin: Boolean) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                openApp()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                when (errorCode) {
                    BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_CANCELED -> Unit
                    else -> if (withPin) pinFallback()
                }
            }
        }
        val biometricPrompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback)
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Desbloquear")
            .setSubtitle("Confirme sua identidade")
            .setAllowedAuthenticators(authenticators)
        if (withPin) builder.setNegativeButtonText("Usar PIN")
        runCatching { biometricPrompt.authenticate(builder.build()) }
            .onFailure { if (withPin) pinFallback() }
    }

    /** Última camada: o PIN do app (o mesmo do SMS), quando não há biometria/credencial. */
    private fun pinFallback() {
        val pin = Prefs(this).smsPin
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "PIN"
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Desbloquear")
            .setView(input)
            .setPositiveButton("OK") { _, _ ->
                if (pin.isNotBlank() && input.text.toString().trim() == pin) openApp()
                else Toast.makeText(this, "Incorreto", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun openApp() {
        Prefs(this).beginMaintenance()
        runCatching { startActivity(Intent(this, MainActivity::class.java)) }
    }
}

// ================= UI da calculadora =================

private val BG = Color(0xFF17181C)
private val NUM = Color(0xFF2A2C33)
private val FN = Color(0xFF3A3D46)
private val OP = Color(0xFFF59E0B)
private val FG = Color(0xFFF2F3F5)

@Composable
private fun CalculatorScreen(secret: () -> String, onSecret: () -> Unit) {
    var expr by remember { mutableStateOf("") }
    var evaluated by remember { mutableStateOf(false) }

    fun endsWithOp() = expr.isNotEmpty() && expr.last() in "+-*/"

    fun inputDigit(d: String) {
        if (evaluated) { expr = ""; evaluated = false }
        expr += d
    }
    fun inputDot() {
        if (evaluated) { expr = "0"; evaluated = false }
        val tail = expr.takeLastWhile { it.isDigit() || it == '.' }
        if (!tail.contains('.')) expr += if (tail.isEmpty()) "0." else "."
    }
    fun inputOp(op: Char) {
        evaluated = false
        if (expr.isEmpty()) { if (op == '-') expr = "-"; return }
        expr = if (endsWithOp()) expr.dropLast(1) + op else expr + op
    }
    fun clearAll() { expr = ""; evaluated = false }
    fun negate() {
        val m = Regex("(\\d+\\.?\\d*)\$").find(expr) ?: return
        val start = m.range.first
        val before = expr.getOrNull(start - 1)
        val before2 = expr.getOrNull(start - 2)
        val isUnary = before == '-' && (start - 1 == 0 || before2 in setOf('+', '-', '*', '/'))
        expr = if (isUnary) expr.removeRange(start - 1, start)
        else expr.substring(0, start) + "-" + expr.substring(start)
    }
    fun percent() {
        val m = Regex("(\\d+\\.?\\d*)\$").find(expr) ?: return
        val n = m.value.toDoubleOrNull() ?: return
        expr = expr.substring(0, m.range.first) + Calc.fmt(n / 100.0)
    }
    fun equals() {
        val sec = secret()
        if (sec.isNotBlank() && Calc.canon(expr) == Calc.canon(sec)) { onSecret(); return }
        expr = Calc.fmt(Calc.eval(expr))
        evaluated = true
    }

    Column(modifier = Modifier.fillMaxSize().background(BG).padding(16.dp)) {
        Box(
            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp, vertical = 24.dp),
            contentAlignment = Alignment.BottomEnd,
        ) {
            Text(
                text = if (expr.isEmpty()) "0" else Calc.pretty(expr),
                color = FG,
                fontSize = 60.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
            )
        }

        val rows = listOf(
            listOf(Key("C", FN), Key("±", FN), Key("%", FN), Key("÷", OP)),
            listOf(Key("7", NUM), Key("8", NUM), Key("9", NUM), Key("×", OP)),
            listOf(Key("4", NUM), Key("5", NUM), Key("6", NUM), Key("−", OP)),
            listOf(Key("1", NUM), Key("2", NUM), Key("3", NUM), Key("+", OP)),
            listOf(Key("0", NUM, 2f), Key(".", NUM), Key("=", OP)),
        )
        rows.forEach { row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                row.forEach { k ->
                    CalcButton(k, Modifier.weight(k.span)) {
                        when (k.label) {
                            "C" -> clearAll()
                            "±" -> negate()
                            "%" -> percent()
                            "÷" -> inputOp('/')
                            "×" -> inputOp('*')
                            "−" -> inputOp('-')
                            "+" -> inputOp('+')
                            "." -> inputDot()
                            "=" -> equals()
                            else -> inputDigit(k.label)
                        }
                    }
                }
            }
        }
    }
}

private data class Key(val label: String, val bg: Color, val span: Float = 1f)

@Composable
private fun CalcButton(key: Key, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .padding(6.dp)
            .height(76.dp)
            .clip(RoundedCornerShape(38.dp))
            .background(key.bg)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(key.label, color = FG, fontSize = 30.sp)
    }
}

/** Avaliador simples (+ − × ÷ e menos unário) e formatação. */
object Calc {
    fun canon(s: String): String =
        s.replace(" ", "").replace('×', '*').replace('÷', '/').replace('−', '-').replace(',', '.')

    fun pretty(s: String): String =
        s.replace('*', '×').replace('/', '÷').replace('-', '−')

    fun eval(raw: String): Double = try {
        val v = Parser(canon(raw)).parse()
        if (v.isFinite()) v else Double.NaN
    } catch (e: Exception) {
        Double.NaN
    }

    fun fmt(d: Double): String {
        if (!d.isFinite()) return "Erro"
        if (d == d.toLong().toDouble() && abs(d) < 1e15) return d.toLong().toString()
        return BigDecimal(d).round(MathContext(12)).stripTrailingZeros().toPlainString()
    }

    private class Parser(val s: String) {
        var i = 0
        fun parse(): Double {
            if (s.isEmpty()) return 0.0
            val v = expr()
            if (i < s.length) throw IllegalStateException("resto")
            return v
        }
        private fun expr(): Double {
            var v = term()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) {
                val op = s[i++]; val t = term(); v = if (op == '+') v + t else v - t
            }
            return v
        }
        private fun term(): Double {
            var v = factor()
            while (i < s.length && (s[i] == '*' || s[i] == '/')) {
                val op = s[i++]; val f = factor(); v = if (op == '*') v * f else v / f
            }
            return v
        }
        private fun factor(): Double {
            if (i < s.length && s[i] == '-') { i++; return -factor() }
            if (i < s.length && s[i] == '+') { i++; return factor() }
            return number()
        }
        private fun number(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (i == start) throw NumberFormatException("num")
            return s.substring(start, i).toDouble()
        }
    }
}
