package io.github.alerrandrov.locmyphone

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Verifica se há um release novo no GitHub e, se o dono permitir (opção "atualizar automaticamente")
 * e houver Shizuku/root, instala sozinho. Sem privilégio, apenas avisa (Telegram + notificação).
 *
 * O app não está em loja; a distribuição é por Releases do repositório. Faça um release com uma
 * tag "vX.Y.Z" (o workflow anexa o APK) para que os aparelhos instalados se atualizem.
 */
object Updater {
    private const val TAG = "LocMyPhone"

    data class Release(
        val tag: String,
        val version: String,   // tag sem o "v"
        val notes: String,
        val pageUrl: String,
        val apkUrl: String?,
        val apkName: String,
    )

    fun currentVersionName(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    /** Consulta o último release. Retorna null em erro de rede ou se não houver release. */
    fun latest(repo: String): Release? {
        val url = "https://api.github.com/repos/$repo/releases/latest"
        val json = runCatching { httpGet(url) }.getOrNull() ?: return null
        return runCatching {
            val o = JSONObject(json)
            val tag = o.optString("tag_name").ifBlank { return null }
            val assets = o.optJSONArray("assets")
            var apkUrl: String? = null
            var apkName = ""
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                    apkUrl = a.optString("browser_download_url"); apkName = a.optString("name"); break
                }
            }
            Release(tag, tag.removePrefix("v").removePrefix("V"), o.optString("body"),
                o.optString("html_url"), apkUrl, apkName.ifBlank { "LocMyPhone.apk" })
        }.getOrNull()
    }

    /** true se [latest] é mais novo que [current] (comparação numérica por componentes). */
    fun isNewer(latest: String, current: String): Boolean {
        val a = parts(latest); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun parts(v: String): List<Int> =
        Regex("\\d+").findAll(v).map { it.value.toIntOrNull() ?: 0 }.toList().ifEmpty { listOf(0) }

    /** Baixa o APK para o cache. Retorna o arquivo ou null. */
    fun download(ctx: Context, rel: Release): File? {
        val apkUrl = rel.apkUrl ?: return null
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, rel.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        return runCatching {
            val conn = open(apkUrl)
            conn.instanceFollowRedirects = true
            conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
            conn.disconnect()
            if (out.length() > 0) out else null
        }.getOrElse {
            Log.w(TAG, "download falhou", it); out.delete(); null
        }
    }

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("User-Agent", "LocMyPhone")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        return conn
    }

    private fun httpGet(url: String): String {
        val conn = open(url)
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            stream?.bufferedReader()?.use { it.readText() } ?: ""
        } finally {
            conn.disconnect()
        }
    }
}
