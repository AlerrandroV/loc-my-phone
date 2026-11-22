package io.github.alerrandrov.locmyphone

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Acesso à galeria (fotos e vídeos) via MediaStore.
 * Não precisa de root/Shizuku, só da permissão de leitura de mídia.
 */
object Gallery {

    data class Item(val uri: Uri, val name: String, val size: Long, val dateMs: Long, val video: Boolean)

    fun hasPermission(ctx: Context): Boolean = if (Build.VERSION.SDK_INT >= 33) {
        Device.has(ctx, "android.permission.READ_MEDIA_IMAGES") ||
            Device.has(ctx, "android.permission.READ_MEDIA_VIDEO")
    } else {
        Device.has(ctx, "android.permission.READ_EXTERNAL_STORAGE")
    }

    /** Mídias mais recentes (fotos, vídeos ou ambos), da mais nova para a mais antiga. */
    fun recent(ctx: Context, video: Boolean?, limit: Int = 20): List<Item> {
        val out = mutableListOf<Item>()
        val targets = when (video) {
            true -> listOf(true)
            false -> listOf(false)
            null -> listOf(false, true)
        }
        targets.forEach { isVideo ->
            val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val proj = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED,
            )
            runCatching {
                ctx.contentResolver.query(
                    collection, proj, null, null,
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
                )?.use { c ->
                    val idx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    val dIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                    var n = 0
                    while (c.moveToNext() && n < limit) {
                        out += Item(
                            ContentUris.withAppendedId(collection, c.getLong(idx)),
                            c.getString(nIdx) ?: "arquivo",
                            c.getLong(sIdx),
                            c.getLong(dIdx) * 1000L,
                            isVideo,
                        )
                        n++
                    }
                }
            }
        }
        return out.sortedByDescending { it.dateMs }.take(limit)
    }

    fun get(ctx: Context, video: Boolean?, index: Int): Item? =
        recent(ctx, video, maxOf(index + 1, 20)).getOrNull(index)

    /** Copia a mídia para um arquivo temporário (para enviar ao Telegram). */
    fun copyToTemp(ctx: Context, item: Item): File? {
        val dir = File(ctx.createDeviceProtectedStorageContext().cacheDir, "media").apply { mkdirs() }
        val f = File(dir, "${System.currentTimeMillis()}_${item.name.takeLast(60)}")
        return runCatching {
            ctx.contentResolver.openInputStream(item.uri)?.use { input ->
                f.outputStream().use { input.copyTo(it) }
            }
            f
        }.getOrNull()
    }

    fun humanSize(bytes: Long): String = when {
        bytes >= 1 shl 20 -> "%.1f MB".format(Locale.US, bytes / (1 shl 20).toDouble())
        bytes >= 1 shl 10 -> "%.0f KB".format(Locale.US, bytes / (1 shl 10).toDouble())
        else -> "$bytes B"
    }

    fun listText(items: List<Item>): String {
        if (items.isEmpty()) return "Galeria vazia ou sem permissão de leitura de mídia."
        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.US)
        return "🖼 Mídias recentes (use \"galeria <nº>\" para receber):\n" +
            items.mapIndexed { i, it ->
                "${i + 1}. ${if (it.video) "🎬" else "📷"} ${it.name} · ${humanSize(it.size)} · ${fmt.format(Date(it.dateMs))}"
            }.joinToString("\n")
    }
}
