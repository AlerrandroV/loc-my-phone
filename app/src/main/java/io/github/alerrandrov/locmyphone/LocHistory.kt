package io.github.alerrandrov.locmyphone

import android.content.Context
import android.location.Location
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Histórico de localização compacto. É gravado periodicamente (com ou sem internet) e nos
 * envios do rastreamento/modo furto. Os pontos gravados sem internet viram um trajeto
 * enviado automaticamente quando a conexão volta.
 *
 * Formato (o mesmo guardado no aparelho e posto no fragmento "#" do link da página do mapa):
 *   #v=1&p=<t0>.<lat0>.<lon0>_<dt>.<dlat>.<dlon>_<dt>.<dlat>.<dlon>...
 * - lat/lon são inteiros (graus × 100000, ~1 m de precisão), sem vírgula;
 * - t é o horário em segundos (Unix);
 * - o primeiro ponto é absoluto, os demais são só a diferença para o anterior;
 * - cada número vai em base 36 (0-9a-z, com "-" para negativos), o que encurta ainda mais.
 * A página (docs/index.html) faz o caminho inverso: soma as diferenças e divide por 100000.
 */
object LocHistory {
    const val SCALE = 100_000.0
    private const val MAX_POINTS = 2000
    /** Limite de tamanho por link (os botões do Telegram não aceitam URLs muito longas). */
    const val MAX_URL = 1900

    data class Point(val t: Long, val lat: Long, val lon: Long)

    private val lock = Any()

    fun encode(points: List<Point>): String {
        val sb = StringBuilder()
        var prev: Point? = null
        for (p in points) {
            if (prev == null) {
                sb.append(p.t.toString(36)).append('.').append(p.lat.toString(36)).append('.').append(p.lon.toString(36))
            } else {
                sb.append('_').append((p.t - prev.t).toString(36)).append('.')
                    .append((p.lat - prev.lat).toString(36)).append('.').append((p.lon - prev.lon).toString(36))
            }
            prev = p
        }
        return sb.toString()
    }

    fun decode(s: String): List<Point> {
        val out = mutableListOf<Point>()
        var prev: Point? = null
        for (chunk in s.split('_')) {
            val f = chunk.split('.')
            if (f.size != 3) continue
            val a = f.map { it.toLongOrNull(36) ?: return out }
            val p = if (prev == null) Point(a[0], a[1], a[2])
            else Point(prev.t + a[0], prev.lat + a[1], prev.lon + a[2])
            out += p
            prev = p
        }
        return out
    }

    fun points(ctx: Context): List<Point> = decode(Prefs(ctx).locHistory)

    /**
     * Grava uma posição. Ignora repetições paradas no mesmo lugar por pouco tempo.
     * [online]: a posição já foi/pode ser vista no chat, então não precisa entrar no
     * trajeto automático de "voltou a internet" (a não ser que já haja pontos offline pendentes).
     */
    fun add(ctx: Context, l: Location, online: Boolean = false) {
        val p = Point(
            (if (l.time > 0) l.time else System.currentTimeMillis()) / 1000,
            (l.latitude * SCALE).roundToLong(),
            (l.longitude * SCALE).roundToLong(),
        )
        synchronized(lock) {
            val prefs = Prefs(ctx)
            var list = decode(prefs.locHistory)
            val last = list.lastOrNull()
            if (last != null) {
                if (p.t <= last.t) return // mesma leitura (posição em cache)
                // Parado (< ~5 m) há menos de 30 min: não vale gastar espaço.
                if (abs(p.lat - last.lat) <= 5 && abs(p.lon - last.lon) <= 5 && p.t - last.t < 30 * 60) return
            }
            val nothingPending = last == null || last.t <= prefs.locHistoryReportedTo
            list = (list + p).takeLast(MAX_POINTS)
            prefs.locHistory = encode(list)
            if (online && nothingPending) prefs.locHistoryReportedTo = p.t
        }
    }

    fun clear(ctx: Context) = synchronized(lock) {
        Prefs(ctx).let { it.locHistory = ""; it.locHistoryReportedTo = 0L }
    }

    /** Pontos das últimas [seconds] segundos. */
    fun since(ctx: Context, seconds: Long): List<Point> {
        val from = System.currentTimeMillis() / 1000 - seconds
        return points(ctx).filter { it.t >= from }
    }

    /** Pontos ainda não enviados ao Telegram. */
    fun unreported(ctx: Context): List<Point> {
        val to = Prefs(ctx).locHistoryReportedTo
        return points(ctx).filter { it.t > to }
    }

    fun markReported(ctx: Context, points: List<Point>) {
        points.maxOfOrNull { it.t }?.let { Prefs(ctx).locHistoryReportedTo = it }
    }

    /**
     * Monta os links da página. Se não couber num só, divide em partes (cada uma começa
     * com um ponto absoluto, então abre sozinha).
     */
    fun links(baseUrl: String, points: List<Point>, maxUrl: Int = MAX_URL): List<String> {
        if (points.isEmpty()) return emptyList()
        val prefix = prefix(baseUrl)
        val budget = (maxUrl - prefix.length).coerceAtLeast(60)
        val parts = mutableListOf<String>()
        var cur = mutableListOf<Point>()
        for (p in points) {
            cur.add(p)
            if (encode(cur).length > budget && cur.size > 1) {
                cur.removeAt(cur.lastIndex)
                parts += prefix + encode(cur)
                cur = mutableListOf(p)
            }
        }
        if (cur.isNotEmpty()) parts += prefix + encode(cur)
        return parts
    }

    /** O link mais recente que cabe em [maxUrl] caracteres (para SMS). */
    fun latestLink(baseUrl: String, points: List<Point>, maxUrl: Int): String? {
        val prefix = prefix(baseUrl)
        var n = points.size
        while (n > 0) {
            val url = prefix + encode(points.takeLast(n))
            if (url.length <= maxUrl) return url
            n = if (n > 40) n * 3 / 4 else n - 1
        }
        return null
    }

    /**
     * Os dados vão no fragmento (#), não na query string (?): o navegador não envia o que
     * vem depois do "#" ao servidor, então a localização não passa pelo GitHub Pages.
     */
    private fun prefix(baseUrl: String) = baseUrl.substringBefore('#') + "#v=1&p="

    fun describe(points: List<Point>): String {
        if (points.isEmpty()) return "nenhum ponto"
        val fmt = java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale("pt", "BR"))
        val a = fmt.format(java.util.Date(points.first().t * 1000))
        val b = fmt.format(java.util.Date(points.last().t * 1000))
        return "${points.size} pontos, de $a a $b"
    }
}
