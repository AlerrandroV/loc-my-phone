package io.github.alerrandrov.locmyphone

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.telephony.SmsManager
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/**
 * Envio de SMS com confirmação: cada mensagem entra numa fila persistente e só
 * sai dela quando o Android confirma o envio. Se falhar (sem sinal, sem crédito),
 * é reenviada automaticamente a cada poucos minutos.
 */
object Sms {
    private const val ACTION_SENT = "io.github.alerrandrov.locmyphone.SMS_SENT"
    private const val MAX_ATTEMPTS = 12
    private const val RETRY_MS = 3 * 60_000L
    private val lock = Any()

    /** Texto compatível com o alfabeto GSM (160 caracteres por SMS em vez de 70). */
    fun sanitize(s: String): String {
        val noAccents = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        return noAccents.map { c -> if (c == '\n' || c.code in 0x20..0x7E) c else ' ' }
            .joinToString("")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex(" ?\\n ?"), "\n")
            .trim()
    }

    fun send(ctx: Context, number: String, text: String, retry: Boolean = true): Boolean {
        if (number.isBlank() || !Device.has(ctx, Manifest.permission.SEND_SMS)) return false
        val clean = sanitize(text).take(459) // até 3 partes
        if (clean.isEmpty()) return false
        if (!retry) return rawSend(ctx, number, clean, null)
        val id = System.currentTimeMillis()
        synchronized(lock) {
            val q = load(ctx)
            q.put(JSONObject().put("id", id).put("to", number).put("text", clean)
                .put("attempts", 1).put("ts", id).put("state", "pending"))
            save(ctx, q)
        }
        scheduleRetry(ctx) // cobre o caso de nunca chegar confirmação
        return rawSend(ctx, number, clean, id)
    }

    private fun manager(ctx: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java)
        else @Suppress("DEPRECATION") SmsManager.getDefault()

    private fun rawSend(ctx: Context, number: String, text: String, id: Long?): Boolean = try {
        val sm = manager(ctx)
        val parts = sm.divideMessage(text)
        val sent = if (id == null) null else ArrayList(parts.indices.map { i ->
            PendingIntent.getBroadcast(
                ctx, ((id % 100_000).toInt() * 10 + i),
                Intent(ctx, SmsSentReceiver::class.java).setAction(ACTION_SENT).putExtra("id", id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        })
        if (parts.size > 1) sm.sendMultipartTextMessage(number, null, parts, sent, null)
        else sm.sendTextMessage(number, null, text, sent?.firstOrNull(), null)
        true
    } catch (e: Exception) {
        Log.w("LocMyPhone", "SMS falhou", e)
        if (id != null) onResult(ctx, id, false)
        false
    }

    fun onResult(ctx: Context, id: Long, ok: Boolean) {
        synchronized(lock) {
            val q = load(ctx)
            val out = JSONArray()
            for (i in 0 until q.length()) {
                val m = q.getJSONObject(i)
                if (m.getLong("id") != id) { out.put(m); continue }
                if (ok) continue // entregue à operadora: sai da fila
                if (m.getInt("attempts") >= MAX_ATTEMPTS) continue // desiste
                out.put(m.put("state", "failed"))
            }
            save(ctx, out)
        }
        if (!ok) scheduleRetry(ctx)
    }

    /** Reenvia o que falhou. Retorna quantas mensagens continuam na fila. */
    fun retryPending(ctx: Context): Int {
        val toSend = mutableListOf<JSONObject>()
        val now = System.currentTimeMillis()
        val remaining: Int
        synchronized(lock) {
            val q = load(ctx)
            val out = JSONArray()
            for (i in 0 until q.length()) {
                val m = q.getJSONObject(i)
                val stale = m.getString("state") == "pending" && now - m.getLong("ts") > 10 * 60_000L
                if (m.getString("state") == "failed" || stale) {
                    if (m.getInt("attempts") >= MAX_ATTEMPTS) continue
                    m.put("attempts", m.getInt("attempts") + 1).put("ts", now).put("state", "pending")
                    toSend += m
                }
                out.put(m)
            }
            save(ctx, out)
            remaining = out.length()
        }
        toSend.forEach { rawSend(ctx, it.getString("to"), it.getString("text"), it.getLong("id")) }
        return remaining
    }

    fun pendingCount(ctx: Context) = synchronized(lock) { load(ctx).length() }

    fun scheduleRetry(ctx: Context) {
        val pi = PendingIntent.getForegroundService(
            ctx, 7, Intent(ctx, GuardService::class.java).setAction(GuardService.ACTION_SMS_RETRY),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        ctx.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + RETRY_MS, pi,
        )
    }

    private fun load(ctx: Context): JSONArray =
        runCatching { JSONArray(Prefs(ctx).smsQueue.ifBlank { "[]" }) }.getOrDefault(JSONArray())

    private fun save(ctx: Context, q: JSONArray) {
        // Mantém no máximo 30 mensagens.
        val trimmed = if (q.length() <= 30) q else JSONArray().apply {
            for (i in q.length() - 30 until q.length()) put(q.get(i))
        }
        Prefs(ctx).smsQueue = trimmed.toString()
    }
}

/** Recebe do Android o resultado do envio de cada SMS. */
class SmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1L)
        if (id < 0) return
        Sms.onResult(ctx, id, resultCode == Activity.RESULT_OK)
    }
}
