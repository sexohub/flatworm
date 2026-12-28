package dev.flatworm.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.flatworm.app.BuildConfig
import dev.flatworm.app.FlatwormApp

/**
 * Starts the foreground service when the device finishes booting, and after an
 * app update. BOOT_COMPLETED is an explicit exemption from Android 12+'s
 * background-FGS-start restriction, so this is allowed even from the background.
 *
 * If the user disabled "Iniciar al encender" in the app, the receiver only
 * records the boot and does nothing else.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val isBoot = action == Intent.ACTION_BOOT_COMPLETED || action == ACTION_QUICKBOOT_POWERON
        val isUpdate = action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!isBoot && !isUpdate) return

        val app = context.applicationContext as? FlatwormApp ?: return
        val container = app.container
        if (isBoot) container.serviceStatus.recordBoot()

        // Nightly: the OpenCode LAN server opt-in also needs the foreground
        // service at boot even if the generic boot check was turned off.
        val wantsOpenCodeServer = BuildConfig.NIGHTLY && container.prefs.openCodeServerAutostart()
        if (!container.prefs.bootAutostart() && !wantsOpenCodeServer) {
            container.serviceStatus.update(ServicePhase.STOPPED, "Arranque automático desactivado")
            return
        }

        try {
            FlatwormForegroundService.start(
                context = container.appContext,
                action = if (isBoot) FlatwormForegroundService.ACTION_BOOT else FlatwormForegroundService.ACTION_START,
            )
        } catch (t: Throwable) {
            // e.g. ForegroundServiceStartNotAllowedException on an OEM ROM.
            container.serviceStatus.update(
                ServicePhase.ERROR,
                "Android bloqueó el inicio automático: ${t.message ?: t.javaClass.simpleName}",
            )
        }
    }

    private companion object {
        const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    }
}
