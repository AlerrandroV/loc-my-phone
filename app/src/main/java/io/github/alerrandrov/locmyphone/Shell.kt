package io.github.alerrandrov.locmyphone

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Execução de comandos de shell com o maior privilégio disponível:
 *  1. root (`su`)
 *  2. Shizuku (roda como o usuário "shell" do adb, sem root)
 *  3. shell comum do app (quase sem poder)
 */
object Shell {

    enum class Backend(val label: String) { ROOT("root"), SHIZUKU("Shizuku"), APP("sem privilégio") }

    class Result(val code: Int, val bytes: ByteArray, val backend: Backend) {
        val ok get() = code == 0
        val text get() = String(bytes, Charsets.UTF_8)
    }

    // ------------------------------------------------------------ root

    fun rootAvailable(): Boolean {
        val dirs = (System.getenv("PATH") ?: "").split(':') +
            listOf("/system/bin", "/system/xbin", "/sbin", "/su/bin", "/debug_ramdisk")
        return dirs.any { it.isNotBlank() && File(it, "su").exists() }
    }

    // ------------------------------------------------------------ Shizuku

    /** Serviço do Shizuku rodando (pode estar sem permissão para este app). */
    fun shizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() && !Shizuku.isPreV11() }.getOrDefault(false)

    fun shizukuGranted(): Boolean = shizukuRunning() &&
        runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    /** "root" ou "adb" conforme o Shizuku foi iniciado. */
    fun shizukuMode(): String = runCatching { if (Shizuku.getUid() == 0) "root" else "adb" }.getOrDefault("?")

    fun shizukuStatus(): String = when {
        !shizukuRunning() -> "Shizuku não está rodando"
        !shizukuGranted() -> "Shizuku rodando, falta autorizar este app"
        else -> "Shizuku ativo (${shizukuMode()})"
    }

    private val newProcess by lazy {
        Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java,
        ).apply { isAccessible = true }
    }

    private fun shizukuProcess(cmd: String): Process =
        newProcess.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process

    // ------------------------------------------------------------ execução

    /** Melhor backend disponível agora. */
    fun best(): Backend = when {
        rootAvailable() -> Backend.ROOT
        shizukuGranted() -> Backend.SHIZUKU
        else -> Backend.APP
    }

    fun privileged(): Boolean = best() != Backend.APP

    fun privilegedLabel(): String = when (best()) {
        Backend.ROOT -> "root"
        Backend.SHIZUKU -> "Shizuku (${shizukuMode()})"
        Backend.APP -> "nenhum"
    }

    fun run(cmd: String, backend: Backend = best(), timeoutSec: Long = 30): Result {
        return try {
            val p = when (backend) {
                Backend.ROOT -> ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
                Backend.SHIZUKU -> shizukuProcess("$cmd 2>&1")
                Backend.APP -> ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            }
            val out = ByteArrayOutputStream()
            val reader = Thread {
                runCatching {
                    val buf = ByteArray(16 * 1024)
                    val input = p.inputStream
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (out.size() < 32 * 1024 * 1024) out.write(buf, 0, n)
                    }
                }
            }.apply { start() }
            runCatching { p.outputStream.close() }
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroy()
                reader.join(1000)
                return Result(-1, out.toByteArray() + "\n[tempo esgotado]".toByteArray(), backend)
            }
            reader.join(5000)
            Result(p.exitValue(), out.toByteArray(), backend)
        } catch (e: Throwable) {
            val msg = (e.cause ?: e).let { it.message ?: it.toString() }
            Result(-1, msg.toByteArray(), backend)
        }
    }

    /** Executa só se houver root ou Shizuku; devolve true se o comando deu certo. */
    fun privOk(cmd: String): Boolean = privileged() && run(cmd).ok

    /**
     * Instala um APK usando o privilégio disponível (root/Shizuku), passando os bytes por stdin
     * (`pm install -S <tamanho>`) para não depender de permissões de leitura do arquivo pelo shell.
     * Retorna (sucesso, saída). Sem privilégio, retorna (false, ...).
     */
    fun installApk(file: File): Pair<Boolean, String> {
        val backend = best()
        if (backend == Backend.APP) return false to "sem Shizuku/root"
        val size = file.length()
        if (size <= 0) return false to "arquivo vazio"
        val cmd = "pm install -r -d -S $size 2>&1"
        return try {
            val p = when (backend) {
                Backend.ROOT -> ProcessBuilder("su", "-c", cmd).start()
                else -> shizukuProcess(cmd)
            }
            // Escreve o APK no stdin num thread; lê a saída neste.
            val writer = Thread {
                runCatching { file.inputStream().use { it.copyTo(p.outputStream) }; p.outputStream.close() }
            }.apply { start() }
            val out = runCatching { p.inputStream.bufferedReader().readText() }.getOrDefault("")
            writer.join(10_000)
            val code = if (p.waitFor(120, TimeUnit.SECONDS)) p.exitValue() else { p.destroy(); -1 }
            val ok = code == 0 && out.contains("Success", ignoreCase = true)
            ok to out.trim().ifBlank { if (ok) "Success" else "falha ($code)" }
        } catch (e: Throwable) {
            false to ((e.cause ?: e).message ?: "erro")
        }
    }
}
