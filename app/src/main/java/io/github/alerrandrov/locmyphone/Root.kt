package io.github.alerrandrov.locmyphone

import java.io.File
import java.util.concurrent.TimeUnit

/** Execução de comandos de shell, com `su` quando o aparelho tem root. */
object Root {
    fun available(): Boolean {
        val dirs = (System.getenv("PATH") ?: "").split(':') +
            listOf("/system/bin", "/system/xbin", "/sbin", "/su/bin", "/debug_ramdisk")
        return dirs.any { it.isNotBlank() && File(it, "su").exists() }
    }

    /** Retorna (código de saída, saída combinada). */
    fun run(cmd: String, asRoot: Boolean, timeoutSec: Long = 30): Pair<Int, String> {
        return try {
            val pb = if (asRoot) ProcessBuilder("su", "-c", cmd) else ProcessBuilder("sh", "-c", cmd)
            pb.redirectErrorStream(true)
            val p = pb.start()
            val out = StringBuilder()
            val reader = Thread {
                runCatching {
                    p.inputStream.bufferedReader().forEachLine {
                        if (out.length < 20_000) out.append(it).append('\n')
                    }
                }
            }.apply { start() }
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroy()
                return -1 to (out.toString() + "\n[tempo esgotado]")
            }
            reader.join(2000)
            p.exitValue() to out.toString()
        } catch (e: Exception) {
            -1 to (e.message ?: e.toString())
        }
    }

    fun ok(cmd: String) = available() && run(cmd, true).first == 0
}
