package dev.flatworm.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Helpers for the battery-optimisation guidance. Android (and especially OEM
 * skins) may kill a background process even with a foreground service; the app
 * can only tell the user what to whitelist and offer the right settings screen.
 */
object BatteryHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /** Opens the "allow unrestricted battery" system dialog, with a fallback to the list. */
    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(context: Context): Boolean {
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (start(context, direct)) return true
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return start(context, list)
    }

    fun openAppDetails(context: Context): Boolean {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return start(context, intent)
    }

    private fun start(context: Context, intent: Intent): Boolean =
        runCatching { context.startActivity(intent); true }.getOrDefault(false)

    /** A concrete hint for the manufacturer's autostart screen, when we know it. */
    fun manufacturerHint(manufacturer: String = Build.MANUFACTURER): String? {
        return when (manufacturer.lowercase()) {
            "xiaomi", "redmi", "poco" ->
                "MIUI / HyperOS: Ajustes → Aplicaciones → Flatworm → Ahorro de batería → Sin restricciones. Activa también «Inicio automático»."
            "huawei", "honor" ->
                "EMUI / HarmonyOS: Ajustes → Batería → Inicio de apps → Flatworm → Gestionar manualmente (permite autoarranque y ejecución en segundo plano)."
            "samsung" ->
                "One UI: Ajustes → Batería → Límites de uso en segundo plano → Aplicaciones que nunca entran en reposo → añade Flatworm."
            "oppo", "realme", "oneplus" ->
                "ColorOS / OxygenOS: Ajustes → Batería → Optimización de batería → Flatworm → No optimizar; permite el inicio automático."
            "vivo", "iqoo" ->
                "Funtouch / OriginOS: Ajustes → Batería → Consumo en segundo plano → permite Flatworm; activa el autoarranque."
            "motorola" ->
                "Motorola: Ajustes → Batería → Sin restricciones para Flatworm."
            "transsion", "tecno", "infinix", "itel" ->
                "HiOS / XOS: Ajustes → Batería → Ahorro de energía → Flatworm → Sin restricciones; activa el autoarranque."
            else -> null
        }
    }
}
