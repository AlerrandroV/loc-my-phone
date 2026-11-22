package io.github.alerrandrov.locmyphone

import android.Manifest
import android.content.Context
import android.os.Build
import android.telephony.SmsManager
import android.util.Log

object Sms {
    fun send(ctx: Context, number: String, text: String): Boolean {
        if (number.isBlank() || !Device.has(ctx, Manifest.permission.SEND_SMS)) return false
        return try {
            val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java)
            else @Suppress("DEPRECATION") SmsManager.getDefault()
            val parts = sm.divideMessage(text)
            if (parts.size > 1) sm.sendMultipartTextMessage(number, null, parts, null, null)
            else sm.sendTextMessage(number, null, text, null, null)
            true
        } catch (e: Exception) {
            Log.w("LocMyPhone", "SMS falhou", e)
            false
        }
    }
}
