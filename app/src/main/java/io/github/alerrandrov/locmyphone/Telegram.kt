package io.github.alerrandrov.locmyphone

import org.json.JSONArray
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Cliente mínimo da Bot API do Telegram (sem dependências). */
object Telegram {
    private const val BASE = "https://api.telegram.org/bot"

    class ApiException(val code: Int, msg: String) : IOException(msg)

    private fun open(token: String, method: String, readTimeoutMs: Int): HttpURLConnection {
        val conn = URL("$BASE$token/$method").openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = readTimeoutMs
        conn.requestMethod = "POST"
        conn.doOutput = true
        return conn
    }

    fun call(
        token: String,
        method: String,
        params: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 20_000,
    ): JSONObject {
        val conn = open(token, method, readTimeoutMs)
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
        val body = params.entries.joinToString("&") {
            URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return read(conn)
    }

    private fun read(conn: HttpURLConnection): JSONObject {
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            val json = try {
                JSONObject(text)
            } catch (e: Exception) {
                throw ApiException(code, "HTTP $code")
            }
            if (!json.optBoolean("ok")) {
                throw ApiException(code, json.optString("description", "HTTP $code"))
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

    fun getMe(token: String): JSONObject = call(token, "getMe").getJSONObject("result")

    fun getUpdates(token: String, offset: Long, timeoutSec: Int): JSONArray =
        call(
            token, "getUpdates",
            mapOf(
                "offset" to offset.toString(),
                "timeout" to timeoutSec.toString(),
                "allowed_updates" to "[\"message\"]",
            ),
            readTimeoutMs = (timeoutSec + 15) * 1000,
        ).getJSONArray("result")

    fun sendMessage(token: String, chatId: String, text: String) {
        // Limite do Telegram: 4096 caracteres por mensagem.
        text.chunked(4000).forEach {
            call(token, "sendMessage", mapOf("chat_id" to chatId, "text" to it))
        }
    }

    fun sendLocation(token: String, chatId: String, lat: Double, lon: Double) {
        call(
            token, "sendLocation",
            mapOf("chat_id" to chatId, "latitude" to lat.toString(), "longitude" to lon.toString()),
        )
    }

    fun sendPhoto(token: String, chatId: String, file: File, caption: String) {
        val boundary = "----locmyphone${System.currentTimeMillis()}"
        val conn = open(token, "sendPhoto", 60_000)
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        DataOutputStream(conn.outputStream).use { out ->
            fun field(name: String, value: String) {
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                out.write(value.toByteArray(Charsets.UTF_8))
                out.writeBytes("\r\n")
            }
            field("chat_id", chatId)
            field("caption", caption.take(1000))
            out.writeBytes("--$boundary\r\n")
            out.writeBytes("Content-Disposition: form-data; name=\"photo\"; filename=\"${file.name}\"\r\n")
            out.writeBytes("Content-Type: image/jpeg\r\n\r\n")
            file.inputStream().use { it.copyTo(out) }
            out.writeBytes("\r\n--$boundary--\r\n")
        }
        read(conn)
    }
}
