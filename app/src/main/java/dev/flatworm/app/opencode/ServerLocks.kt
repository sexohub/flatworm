package dev.flatworm.app.opencode

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager

/**
 * Keeps the CPU and Wi-Fi radio awake while the OpenCode LAN server is active.
 * Both locks are non-reference-counted and released whenever the server stops,
 * waits for Wi-Fi or errors out, so idle battery drain is bounded to the time
 * the server is actually meant to be reachable.
 */
class ServerLocks(context: Context) {
    private val appContext = context.applicationContext
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    // No timeout: the server is meant to stay reachable for hours while active;
    // release() is called by the manager whenever it leaves INICIANDO/ACTIVO.
    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    @Synchronized
    fun acquire() {
        if (wakeLock == null) {
            runCatching {
                val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "flatworm:opencode-server")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()?.let { wakeLock = it }
        }
        if (wifiLock == null) {
            runCatching {
                val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wm?.createWifiLock(mode, "flatworm:opencode-wifi")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()?.let { wifiLock = it }
        }
    }

    @Synchronized
    fun release() {
        runCatching { wifiLock?.release() }
        wifiLock = null
        runCatching { wakeLock?.release() }
        wakeLock = null
    }

    @Synchronized
    fun isHeld(): Boolean = wakeLock != null || wifiLock != null
}
