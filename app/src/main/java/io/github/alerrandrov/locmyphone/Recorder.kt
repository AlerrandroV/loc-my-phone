package io.github.alerrandrov.locmyphone

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * Gravação de áudio pelo microfone. Grava por N segundos (chamada bloqueante,
 * sempre numa thread de trabalho) e devolve o arquivo .m4a.
 */
object Recorder {

    fun hasPermission(ctx: Context) = Device.has(ctx, "android.permission.RECORD_AUDIO")

    /** Grava [seconds] segundos; retorna (arquivo, null) ou (null, erro). */
    fun record(ctx: Context, seconds: Int): Pair<File?, String?> {
        if (!hasPermission(ctx)) return null to "Sem permissão de microfone."
        val dir = File(ctx.createDeviceProtectedStorageContext().cacheDir, "audio").apply { mkdirs() }
        val f = File(dir, "audio_${System.currentTimeMillis()}.m4a")
        val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            rec.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128_000)
                setAudioSamplingRate(44_100)
                setOutputFile(f.absolutePath)
                prepare()
                start()
            }
            Thread.sleep(seconds.coerceIn(1, 300) * 1000L)
            runCatching { rec.stop() }
            rec.release()
            if (f.exists() && f.length() > 0) f to null else null to "Gravação vazia (microfone em uso?)."
        } catch (e: Exception) {
            runCatching { rec.release() }
            f.delete()
            null to "Falhou: ${e.message}"
        }
    }
}
