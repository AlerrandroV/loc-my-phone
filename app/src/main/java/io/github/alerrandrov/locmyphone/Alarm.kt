package io.github.alerrandrov.locmyphone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

/** Toca um alarme no volume máximo, mesmo com o aparelho no silencioso. */
object Alarm {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null

    fun start(ctx: Context, seconds: Int) {
        handler.post {
            stopNow()
            val am = ctx.getSystemService(AudioManager::class.java)
            runCatching {
                am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
            }
            val ok = runCatching {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    setDataSource(ctx, uri)
                    isLooping = true
                    prepare()
                    start()
                }
            }.onSuccess { player = it }.isSuccess
            if (!ok) {
                // Antes do primeiro desbloqueio o toque pode não estar acessível: usa um tom gerado.
                runCatching {
                    tone = ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME).also {
                        it.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, seconds * 1000)
                    }
                }
            }
            handler.postDelayed({ stopNow() }, seconds * 1000L)
        }
    }

    fun stop() = handler.post { stopNow() }

    private fun stopNow() {
        handler.removeCallbacksAndMessages(null)
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        tone?.let { runCatching { it.stopTone() }; it.release() }
        tone = null
    }
}
