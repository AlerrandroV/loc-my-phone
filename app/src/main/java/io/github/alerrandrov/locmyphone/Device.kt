package io.github.alerrandrov.locmyphone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/** Informações do aparelho e utilidades. */
object Device {

    fun has(ctx: Context, perm: String) = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun networkName(ctx: Context): String {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "sem rede"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "dados móveis"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "outra"
        }
    }

    @SuppressLint("MissingPermission")
    fun mobileDataOn(ctx: Context): Boolean = runCatching {
        ctx.getSystemService(TelephonyManager::class.java).isDataEnabled
    }.getOrDefault(false)

    fun battery(ctx: Context): String {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "$pct%" + if (bm.isCharging) " (carregando)" else ""
    }

    fun simState(ctx: Context): Int =
        runCatching { ctx.getSystemService(TelephonyManager::class.java).simState }
            .getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)

    /**
     * Impressão digital dos chips ativos. O subscriptionId é novo para cada chip
     * nunca visto antes pelo aparelho, então serve para detectar troca de SIM.
     * Retorna null quando não dá para saber (sem permissão ou SIM ainda carregando).
     */
    @SuppressLint("MissingPermission")
    fun simFingerprint(ctx: Context): String? {
        if (!has(ctx, Manifest.permission.READ_PHONE_STATE)) return null
        when (simState(ctx)) {
            TelephonyManager.SIM_STATE_ABSENT -> return ""
            TelephonyManager.SIM_STATE_READY -> {}
            else -> return null
        }
        val sm = ctx.getSystemService(SubscriptionManager::class.java) ?: return null
        val subs = runCatching { sm.activeSubscriptionInfoList }.getOrNull() ?: return null
        if (subs.isEmpty()) return null
        return subs.map {
            val mccMnc = if (Build.VERSION.SDK_INT >= 29) "${it.mccString}${it.mncString}"
            else @Suppress("DEPRECATION") "${it.mcc}${it.mnc}"
            "${it.subscriptionId}:$mccMnc"
        }.sorted().joinToString(",")
    }

    @SuppressLint("MissingPermission")
    fun simDescription(ctx: Context): String {
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        if (has(ctx, Manifest.permission.READ_PHONE_STATE)) {
            val subs = runCatching {
                ctx.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList
            }.getOrNull()
            if (!subs.isNullOrEmpty()) {
                return subs.joinToString("; ") {
                    "slot ${it.simSlotIndex + 1}: ${it.carrierName} (${it.countryIso.uppercase()})"
                }
            }
        }
        return when (simState(ctx)) {
            TelephonyManager.SIM_STATE_ABSENT -> "sem chip"
            TelephonyManager.SIM_STATE_PIN_REQUIRED -> "chip bloqueado por PIN"
            else -> tm.simOperatorName.ifBlank { "desconhecido" }
        }
    }

    fun overlayAllowed(ctx: Context) = Settings.canDrawOverlays(ctx)

    fun canLaunchFromBackground(ctx: Context) = overlayAllowed(ctx) || Enforcer.isDeviceOwner(ctx)

    fun setTorch(ctx: Context, on: Boolean): String {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "sem flash"
        return runCatching { cm.setTorchMode(id, on); if (on) "lanterna ligada" else "lanterna desligada" }
            .getOrElse { "falhou: ${it.message}" }
    }

    fun status(ctx: Context): String {
        val p = Prefs(ctx)
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        val lm = ctx.getSystemService(LocationManager::class.java)
        fun yn(b: Boolean) = if (b) "✅" else "❌"
        return buildString {
            appendLine("📱 ${Build.MANUFACTURER} ${Build.MODEL} – Android ${Build.VERSION.RELEASE}")
            appendLine("🔋 Bateria: ${battery(ctx)}")
            appendLine("🌐 Rede: ${networkName(ctx)}")
            appendLine("✈️ Modo avião: ${if (Enforcer.isAirplaneOn(ctx)) "LIGADO" else "desligado"}")
            appendLine("📶 Wi-Fi: ${if (wm.isWifiEnabled) "ligado" else "desligado"} | Dados: ${if (mobileDataOn(ctx)) "ligados" else "desligados"}")
            appendLine("🛰 GPS: ${if (lm.isLocationEnabled) "ligado" else "desligado"}")
            appendLine("💳 SIM: ${simDescription(ctx)}")
            appendLine("🚨 Modo furto: ${if (p.stolen) "ATIVO" else "desligado"}")
            if (p.wipeAppList.isNotEmpty()) appendLine("🧹 Apps p/ remover no furto: ${p.wipeAppList.size}")
            appendLine("⏱ Rastreamento: ${if (p.trackIntervalMin > 0) "a cada ${p.trackIntervalMin} min" else "desligado"}")
            appendLine("🔐 Admin ${yn(Enforcer.isAdmin(ctx))} | Device Owner ${yn(Enforcer.isDeviceOwner(ctx))} | Shizuku ${yn(Shell.shizukuGranted())} | Root ${yn(Shell.rootAvailable())}")
            appendLine("❗ Senhas erradas seguidas: ${p.failedCount}")
            if (p.lastLocation.isNotBlank()) append("Última posição: ${p.lastLocation}")
        }.trim()
    }
}
