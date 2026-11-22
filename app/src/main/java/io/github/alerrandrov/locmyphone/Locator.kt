package io.github.alerrandrov.locmyphone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.HandlerThread
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Localização via LocationManager (GPS + rede), sem Google Play Services.
 * O GPS funciona sem internet, por isso a posição pode ser enviada por SMS.
 */
object Locator {

    fun hasPermission(ctx: Context) = Device.has(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ||
        Device.has(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)

    @SuppressLint("MissingPermission")
    fun current(ctx: Context, timeoutMs: Long = 45_000): Location? {
        if (!hasPermission(ctx)) return null
        Enforcer.ensureLocationOn(ctx)
        val lm = ctx.getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }

        val best = AtomicReference<Location?>(null)
        if (providers.isNotEmpty()) {
            val done = CountDownLatch(1)
            val thread = HandlerThread("locator").apply { start() }
            val listener = object : LocationListener {
                override fun onLocationChanged(l: Location) {
                    val b = best.get()
                    if (b == null || l.accuracy <= b.accuracy) best.set(l)
                    if (l.provider == LocationManager.GPS_PROVIDER && l.accuracy <= 25f) done.countDown()
                }

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
                override fun onProviderEnabled(p: String) {}
                override fun onProviderDisabled(p: String) {}
            }
            try {
                providers.forEach { lm.requestLocationUpdates(it, 0L, 0f, listener, thread.looper) }
                done.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
            } finally {
                runCatching { lm.removeUpdates(listener) }
                thread.quitSafely()
            }
        }

        val result = best.get() ?: lastKnown(ctx, lm)
        if (result != null) Prefs(ctx).lastLocation = describe(result, sms = true)
        return result
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(ctx: Context, lm: LocationManager): Location? {
        if (!hasPermission(ctx)) return null
        return lm.allProviders
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
    }

    fun mapsUrl(l: Location) = "https://maps.google.com/?q=%.6f,%.6f".format(Locale.US, l.latitude, l.longitude)

    fun describe(l: Location?, sms: Boolean): String {
        if (l == null) return if (sms) "LOC: indisponivel" else "📍 Localização indisponível (GPS desligado ou sem sinal)."
        val time = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date(l.time))
        val acc = l.accuracy.toInt()
        val speed = if (l.hasSpeed() && l.speed > 1f) " vel %.0f km/h".format(Locale.US, l.speed * 3.6f) else ""
        return if (sms) {
            "LOC %.6f,%.6f +-%dm %s %s%s %s".format(
                Locale.US, l.latitude, l.longitude, acc, l.provider, time, speed, mapsUrl(l),
            )
        } else {
            "📍 %.6f, %.6f\nPrecisão: ±%d m (%s)%s\nHorário: %s\n%s".format(
                Locale.US, l.latitude, l.longitude, acc, l.provider, speed, time, mapsUrl(l),
            )
        }
    }
}
