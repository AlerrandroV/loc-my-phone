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
                "allowed_updates" to "[\"message\",\"callback_query\"]",
            ),
            readTimeoutMs = (timeoutSec + 15) * 1000,
        ).getJSONArray("result")

    /** [thread] = ID do tópico (message_thread_id) num supergrupo com tópicos. */
    fun sendMessage(token: String, chatId: String, text: String, markup: String? = null, thread: Long? = null) {
        // Limite do Telegram: 4096 caracteres por mensagem. O teclado vai na última parte.
        val chunks = text.chunked(4000)
        chunks.forEachIndexed { i, chunk ->
            val params = mutableMapOf("chat_id" to chatId, "text" to chunk)
            if (thread != null) params["message_thread_id"] = thread.toString()
            if (markup != null && i == chunks.lastIndex) params["reply_markup"] = markup
            call(token, "sendMessage", params)
        }
    }

    fun sendLocation(token: String, chatId: String, lat: Double, lon: Double, thread: Long? = null) {
        val params = mutableMapOf("chat_id" to chatId, "latitude" to lat.toString(), "longitude" to lon.toString())
        if (thread != null) params["message_thread_id"] = thread.toString()
        call(token, "sendLocation", params)
    }

    /**
     * Cria um tópico num supergrupo com tópicos ativados. O bot precisa ser administrador
     * com a permissão "Gerenciar tópicos". Retorna o message_thread_id.
     */
    fun createForumTopic(token: String, chatId: String, name: String): Long =
        call(token, "createForumTopic", mapOf("chat_id" to chatId, "name" to name.take(128)))
            .getJSONObject("result").getLong("message_thread_id")

    fun answerCallback(token: String, id: String, text: String = "") {
        call(token, "answerCallbackQuery", mapOf("callback_query_id" to id, "text" to text))
    }

    /** Menu "/" do Telegram. */
    fun setCommands(token: String, commands: List<Pair<String, String>>) {
        val arr = JSONArray()
        commands.forEach { (c, d) -> arr.put(JSONObject().put("command", c).put("description", d)) }
        call(token, "setMyCommands", mapOf("commands" to arr.toString()))
    }

    fun sendPhoto(token: String, chatId: String, file: File, caption: String, markup: String? = null) =
        sendPhoto(token, chatId, file.readBytes(), file.name, caption, markup)

    fun sendPhoto(
        token: String, chatId: String, bytes: ByteArray, name: String, caption: String, markup: String? = null,
        thread: Long? = null,
    ) {
        val boundary = "----locmyphone${System.currentTimeMillis()}"
        val conn = open(token, "sendPhoto", 60_000)
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        DataOutputStream(conn.outputStream).use { out ->
            fun field(n: String, value: String) {
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"$n\"\r\n\r\n")
                out.write(value.toByteArray(Charsets.UTF_8))
                out.writeBytes("\r\n")
            }
            field("chat_id", chatId)
            if (thread != null) field("message_thread_id", thread.toString())
            field("caption", caption.take(1000))
            if (markup != null) field("reply_markup", markup)
            out.writeBytes("--$boundary\r\n")
            out.writeBytes("Content-Disposition: form-data; name=\"photo\"; filename=\"$name\"\r\n")
            out.writeBytes("Content-Type: image/jpeg\r\n\r\n")
            out.write(bytes)
            out.writeBytes("\r\n--$boundary--\r\n")
        }
        read(conn)
    }

    /**
     * Envio genérico de mídia via multipart. [method] = sendPhoto/sendVideo/sendVoice/sendAudio/sendDocument,
     * [field] = photo/video/voice/audio/document. Streama do arquivo, então aguenta arquivos grandes.
     */
    fun sendMedia(
        token: String,
        chatId: String,
        method: String,
        field: String,
        file: File,
        filename: String,
        contentType: String,
        caption: String,
        markup: String? = null,
        extra: Map<String, String> = emptyMap(),
    ) {
        val boundary = "----locmyphone${System.currentTimeMillis()}"
        val conn = open(token, method, 120_000)
        conn.setChunkedStreamingMode(0)
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        DataOutputStream(conn.outputStream).use { out ->
            fun field(n: String, value: String) {
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"$n\"\r\n\r\n")
                out.write(value.toByteArray(Charsets.UTF_8))
                out.writeBytes("\r\n")
            }
            field("chat_id", chatId)
            if (caption.isNotEmpty()) field("caption", caption.take(1000))
            if (markup != null) field("reply_markup", markup)
            extra.forEach { (k, v) -> field(k, v) }
            out.writeBytes("--$boundary\r\n")
            out.writeBytes("Content-Disposition: form-data; name=\"$field\"; filename=\"$filename\"\r\n")
            out.writeBytes("Content-Type: $contentType\r\n\r\n")
            file.inputStream().use { it.copyTo(out) }
            out.writeBytes("\r\n--$boundary--\r\n")
        }
        read(conn)
    }

    // ------------------------------------------------------------ teclados

    /** Teclado fixo (botões embaixo do campo de texto). */
    fun replyKeyboard(rows: List<List<String>>): String {
        val kb = JSONArray()
        rows.forEach { r -> kb.put(JSONArray().apply { r.forEach { put(JSONObject().put("text", it)) } }) }
        return JSONObject().put("keyboard", kb).put("resize_keyboard", true).put("is_persistent", true).toString()
    }

    /** Botões que abrem links: pares (rótulo, URL), um por linha. */
    fun urlKeyboard(buttons: List<Pair<String, String>>): String {
        val kb = JSONArray()
        buttons.forEach { (label, url) -> kb.put(JSONArray().put(JSONObject().put("text", label).put("url", url))) }
        return JSONObject().put("inline_keyboard", kb).toString()
    }

    /** Botões de link (um por linha) seguidos de uma linha de botões de comando. */
    fun urlKeyboard(buttons: List<Pair<String, String>>, commands: List<Pair<String, String>>): String {
        val o = JSONObject(urlKeyboard(buttons))
        val row = JSONArray()
        commands.forEach { (label, data) -> row.put(JSONObject().put("text", label).put("callback_data", data.take(64))) }
        if (row.length() > 0) o.getJSONArray("inline_keyboard").put(row)
        return o.toString()
    }

    /** Botões dentro da mensagem: pares (rótulo, comando). */
    fun inlineKeyboard(rows: List<List<Pair<String, String>>>): String {
        val kb = JSONArray()
        rows.forEach { r ->
            kb.put(JSONArray().apply {
                r.forEach { (label, data) -> put(JSONObject().put("text", label).put("callback_data", data.take(64))) }
            })
        }
        return JSONObject().put("inline_keyboard", kb).toString()
    }
}
