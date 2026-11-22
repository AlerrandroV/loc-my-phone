package io.github.alerrandrov.locmyphone

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.UserManager
import android.provider.Settings

/**
 * Ações privilegiadas. Há três níveis de poder:
 *  - Administrador do dispositivo: bloquear tela, detectar senha errada, apagar.
 *  - Device Owner (via adb): bloquear modo avião, ligar Wi-Fi, ligar GPS, travar a
 *    barra de status (atalhos rápidos) na tela de bloqueio, impedir reset/desinstalação.
 *  - Shizuku (sem root) ou root: também liga dados móveis e desliga o modo avião
 *    diretamente, além de permitir controle de tela (toques, print).
 */
object Enforcer {

    fun admin(ctx: Context) = ComponentName(ctx, AdminReceiver::class.java)
    private fun dpm(ctx: Context) = ctx.getSystemService(DevicePolicyManager::class.java)

    fun isAdmin(ctx: Context) = runCatching { dpm(ctx).isAdminActive(admin(ctx)) }.getOrDefault(false)
    fun isDeviceOwner(ctx: Context) =
        runCatching { dpm(ctx).isDeviceOwnerApp(ctx.packageName) }.getOrDefault(false)

    /** Restrições aplicadas só no modo furto. */
    private fun stolenRestrictions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= 28) {
            add(UserManager.DISALLOW_AIRPLANE_MODE)
            add(UserManager.DISALLOW_CONFIG_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 33) add(UserManager.DISALLOW_CHANGE_WIFI_STATE)
        add(UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS)
        add(UserManager.DISALLOW_CONFIG_WIFI)
        add(UserManager.DISALLOW_FACTORY_RESET)
        add(UserManager.DISALLOW_SAFE_BOOT)
        add(UserManager.DISALLOW_USB_FILE_TRANSFER)
        add(UserManager.DISALLOW_DEBUGGING_FEATURES)
        add(UserManager.DISALLOW_ADD_USER)
        add(UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA)
    }

    /** Restrições permanentes escolhidas pelo dono nas configurações. */
    private fun baselineRestrictions(p: Prefs): Set<String> = buildSet {
        if (p.blockReset) {
            add(UserManager.DISALLOW_FACTORY_RESET)
            add(UserManager.DISALLOW_SAFE_BOOT)
        }
        if (p.blockAirplaneAlways && Build.VERSION.SDK_INT >= 28) add(UserManager.DISALLOW_AIRPLANE_MODE)
    }

    private fun setRestriction(ctx: Context, key: String, on: Boolean) {
        runCatching {
            if (on) dpm(ctx).addUserRestriction(admin(ctx), key)
            else dpm(ctx).clearUserRestriction(admin(ctx), key)
        }
    }

    /** Aplica a configuração permanente (chamado ao iniciar o serviço). */
    fun applyBaseline(ctx: Context) {
        if (!isDeviceOwner(ctx)) return
        val p = Prefs(ctx)
        val base = baselineRestrictions(p)
        val all = stolenRestrictions().toSet() + listOf(
            UserManager.DISALLOW_FACTORY_RESET, UserManager.DISALLOW_SAFE_BOOT,
        )
        if (!p.stolen) {
            all.forEach { setRestriction(ctx, it, it in base) }
        } else {
            base.forEach { setRestriction(ctx, it, true) }
        }
        runCatching { dpm(ctx).setUninstallBlocked(admin(ctx), ctx.packageName, p.enabled) }
    }

    fun enterStolen(ctx: Context): String {
        val r = StringBuilder()
        if (lock(ctx)) r.appendLine("• Tela bloqueada")
        if (isDeviceOwner(ctx)) {
            stolenRestrictions().forEach { setRestriction(ctx, it, true) }
            r.appendLine("• Restrições aplicadas (modo avião, Wi-Fi, rede, reset, modo seguro, USB)")
            if (setStatusBarDisabled(ctx, true)) r.appendLine("• Barra de status/atalhos travada")
        }
        r.append(forceConnectivity(ctx))
        return r.toString().trim()
    }

    fun exitStolen(ctx: Context) {
        if (!isDeviceOwner(ctx)) return
        val base = baselineRestrictions(Prefs(ctx))
        stolenRestrictions().forEach { setRestriction(ctx, it, it in base) }
        setStatusBarDisabled(ctx, false)
    }

    /** Tenta garantir que o aparelho fique conectado: sem modo avião, Wi-Fi, dados e GPS ligados. */
    fun forceConnectivity(ctx: Context): String {
        val r = StringBuilder()
        r.appendLine("• Modo avião: " + airplaneOff(ctx))
        r.appendLine("• Wi-Fi: " + setWifi(ctx, true))
        r.appendLine("• Dados móveis: " + setData(ctx, true))
        r.appendLine("• GPS: " + if (ensureLocationOn(ctx)) "ligado" else "desligado (sem permissão p/ ligar)")
        return r.toString()
    }

    fun isAirplaneOn(ctx: Context) =
        Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1

    fun airplaneOff(ctx: Context): String {
        if (!isAirplaneOn(ctx)) return "já desligado"
        if (isDeviceOwner(ctx) && Build.VERSION.SDK_INT >= 28) {
            // Ao aplicar DISALLOW_AIRPLANE_MODE o sistema desliga o modo avião se estiver ativo.
            setRestriction(ctx, UserManager.DISALLOW_AIRPLANE_MODE, true)
            val p = Prefs(ctx)
            if (!p.stolen && !p.blockAirplaneAlways) {
                Thread.sleep(1500)
                setRestriction(ctx, UserManager.DISALLOW_AIRPLANE_MODE, false)
            }
            Thread.sleep(500)
            if (!isAirplaneOn(ctx)) return "desligado (Device Owner)"
        }
        if (Shell.privileged()) {
            Shell.run("cmd connectivity airplane-mode disable || " +
                "(settings put global airplane_mode_on 0 && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false)")
            Thread.sleep(800)
            if (!isAirplaneOn(ctx)) return "desligado (${Shell.privilegedLabel()})"
        }
        return "ATIVO – não foi possível desligar (precisa Device Owner, Shizuku ou root)"
    }

    @Suppress("DEPRECATION")
    fun setWifi(ctx: Context, on: Boolean): String {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        if (wm.isWifiEnabled == on) return if (on) "já ligado" else "já desligado"
        // setWifiEnabled só funciona para Device Owner / app de sistema a partir do Android 10.
        val changing = isDeviceOwner(ctx) && Build.VERSION.SDK_INT >= 33
        if (changing) setRestriction(ctx, UserManager.DISALLOW_CHANGE_WIFI_STATE, false)
        val ok = runCatching { wm.setWifiEnabled(on) }.getOrDefault(false)
        if (changing && Prefs(ctx).stolen) setRestriction(ctx, UserManager.DISALLOW_CHANGE_WIFI_STATE, true)
        if (ok) return if (on) "ligado" else "desligado"
        if (Shell.privOk("svc wifi " + if (on) "enable" else "disable")) {
            return (if (on) "ligado" else "desligado") + " (${Shell.privilegedLabel()})"
        }
        return "falhou (precisa Device Owner, Shizuku ou root)"
    }

    fun setData(ctx: Context, on: Boolean): String {
        // O Android não permite que apps comuns (nem Device Owner) liguem os dados móveis.
        if (Device.mobileDataOn(ctx) == on) return "já " + (if (on) "ligado" else "desligado")
        if (Shell.privOk("svc data " + if (on) "enable" else "disable")) {
            return (if (on) "ligado" else "desligado") + " (${Shell.privilegedLabel()})"
        }
        return "não alterado (precisa Shizuku ativo ou root)"
    }

    fun ensureLocationOn(ctx: Context): Boolean {
        val lm = ctx.getSystemService(LocationManager::class.java)
        if (lm.isLocationEnabled) return true
        if (isDeviceOwner(ctx) && Build.VERSION.SDK_INT >= 30) {
            runCatching { dpm(ctx).setLocationEnabled(admin(ctx), true) }
        }
        if (!lm.isLocationEnabled && Device.has(ctx, "android.permission.WRITE_SECURE_SETTINGS")) {
            // Permissão concedida uma vez via Shizuku/adb; continua valendo após reiniciar.
            @Suppress("DEPRECATION")
            runCatching { Settings.Secure.putInt(ctx.contentResolver, Settings.Secure.LOCATION_MODE, Settings.Secure.LOCATION_MODE_HIGH_ACCURACY) }
            Thread.sleep(500)
        }
        if (!lm.isLocationEnabled && Shell.privileged()) {
            Shell.run("cmd location set-location-enabled true || settings put secure location_mode 3")
        }
        return lm.isLocationEnabled
    }

    fun setStatusBarDisabled(ctx: Context, disabled: Boolean): Boolean {
        if (!isDeviceOwner(ctx)) return false
        return runCatching { dpm(ctx).setStatusBarDisabled(admin(ctx), disabled) }.getOrDefault(false)
    }

    fun lock(ctx: Context): Boolean {
        if (!isAdmin(ctx)) return false
        return runCatching { dpm(ctx).lockNow(); true }.getOrDefault(false)
    }

    fun wipe(ctx: Context): String {
        if (!isAdmin(ctx)) return "Falhou: app não é administrador do dispositivo."
        return try {
            if (isDeviceOwner(ctx)) {
                runCatching { dpm(ctx).setUninstallBlocked(admin(ctx), ctx.packageName, false) }
                setRestriction(ctx, UserManager.DISALLOW_FACTORY_RESET, false)
            }
            if (Build.VERSION.SDK_INT >= 34 && isDeviceOwner(ctx)) dpm(ctx).wipeDevice(0)
            else dpm(ctx).wipeData(0)
            "Apagando o aparelho…"
        } catch (e: Exception) {
            "Falhou: ${e.message}"
        }
    }

    /** Device Owner: limpa os dados de um app e o oculta. */
    fun hideAndClear(ctx: Context, pkg: String): Boolean {
        if (!isDeviceOwner(ctx)) return false
        val cleared = runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                val latch = java.util.concurrent.CountDownLatch(1)
                dpm(ctx).clearApplicationUserData(admin(ctx), pkg, { it.run() }) { _, _ -> latch.countDown() }
                latch.await(10, java.util.concurrent.TimeUnit.SECONDS)
            }
            true
        }.getOrDefault(false)
        val hidden = setHidden(ctx, pkg, true)
        return cleared || hidden
    }

    fun setHidden(ctx: Context, pkg: String, hidden: Boolean): Boolean {
        if (!isDeviceOwner(ctx) || pkg == ctx.packageName) return false
        return runCatching { dpm(ctx).setApplicationHidden(admin(ctx), pkg, hidden); true }.getOrDefault(false)
    }

    /** Remove todas as restrições e o status de Device Owner (para desinstalar o app). */
    @Suppress("DEPRECATION")
    fun releaseDeviceOwner(ctx: Context): String {
        if (!isDeviceOwner(ctx)) return "O app não é Device Owner."
        (stolenRestrictions() + listOf(UserManager.DISALLOW_FACTORY_RESET, UserManager.DISALLOW_SAFE_BOOT))
            .forEach { setRestriction(ctx, it, false) }
        setStatusBarDisabled(ctx, false)
        runCatching { dpm(ctx).setUninstallBlocked(admin(ctx), ctx.packageName, false) }
        return try {
            dpm(ctx).clearDeviceOwnerApp(ctx.packageName)
            "Device Owner removido."
        } catch (e: Exception) {
            "Falhou: ${e.message}"
        }
    }
}
