package dev.flatworm.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.flatworm.app.BuildConfig
import dev.flatworm.app.FlatwormApp
import dev.flatworm.app.core.AppContainer
import dev.flatworm.app.linux.EnvironmentHealth
import dev.flatworm.app.opencode.OpenCodeServerStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Persistent foreground service. It does three things:
 *  1. Runs at boot (started by [BootReceiver]) with a clear ongoing notification.
 *  2. Checks that the Linux environment really works (live proot health check)
 *     and publishes ACTIVE / WAITING / ERROR for the UI.
 *  3. Keeps the app process alive with a higher priority while agents run in
 *     terminal tabs (Android may still kill it — it is not a guarantee).
 *
 * Nightly only: it also drives [dev.flatworm.app.opencode.OpenCodeDaemonManager]
 * so the opt-in OpenCode V2 LAN server starts at boot once Wi-Fi + environment
 * are ready, and is stopped cleanly when the service is destroyed. The
 * notification mirrors the server state and its LAN URL when active.
 *
 * It is declared as `specialUse`: Android 15 forbids starting several FGS
 * types (dataSync, camera, mediaPlayback...) from BOOT_COMPLETED, but not this one.
 */
class FlatwormForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var checkJob: Job? = null
    private var notificationJob: Job? = null
    private var foregroundStarted = false
    private val container: AppContainer get() = (application as FlatwormApp).container

    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannels(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must promote within 5 seconds of startForegroundService(), including
        // when the system restarts us with a null intent (START_STICKY).
        val starting = ServiceStatus(
            phase = ServicePhase.STARTING,
            message = "Comprobando el entorno Linux…",
            updatedAt = System.currentTimeMillis(),
        )
        promote(starting, serverStatus())
        foregroundStarted = true
        container.serviceStatus.update(ServicePhase.STARTING, starting.message)

        if (notificationJob == null) {
            notificationJob = scope.launch {
                combine(
                    container.serviceStatus.status,
                    container.openCodeDaemon.status,
                ) { service, openCode -> service to openCode }
                    .collect { (service, openCode) ->
                        if (foregroundStarted) {
                            promote(service, if (BuildConfig.NIGHTLY) openCode else null)
                        }
                    }
            }
        }

        container.openCodeDaemon.onServiceStarted()

        checkJob?.cancel()
        checkJob = scope.launch {
            val result = withContext(Dispatchers.IO) { evaluate() }
            if (!isActive) return@launch
            container.serviceStatus.update(result.phase, result.message, healthCheckNow = result.healthCheck)
            if (foregroundStarted) {
                promote(container.serviceStatus.status.value, serverStatus())
            }
        }
        return START_STICKY
    }

    private fun serverStatus(): OpenCodeServerStatus? =
        if (BuildConfig.NIGHTLY) container.openCodeDaemon.status.value else null

    private suspend fun evaluate(): CheckResult {
        return try {
            when (val health = container.environment.checkHealth()) {
                EnvironmentHealth.NotInstalled -> CheckResult(
                    ServicePhase.WAITING,
                    "Entorno Linux no instalado. Completa la configuración en la app.",
                    healthCheck = false,
                )

                is EnvironmentHealth.Broken -> CheckResult(
                    ServicePhase.ERROR,
                    "Entorno dañado: ${health.message}",
                    healthCheck = true,
                )

                is EnvironmentHealth.Ready -> {
                    val statuses = container.environment.probeAgents(health.marker.distro)
                    val installed = statuses.values.count { it.installed }
                    val agents = when (installed) {
                        0 -> "sin agentes instalados"
                        1 -> "1 agente listo"
                        else -> "$installed agentes listos"
                    }
                    CheckResult(
                        ServicePhase.ACTIVE,
                        "${health.marker.distro.displayName} · $agents",
                        healthCheck = true,
                    )
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            CheckResult(ServicePhase.ERROR, "Error inesperado: ${t.message ?: t.javaClass.simpleName}", healthCheck = true)
        }
    }

    private fun promote(status: ServiceStatus, server: OpenCodeServerStatus?) {
        val notification = Notifications.buildServiceNotification(this, status, server)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, Notifications.SERVICE_NOTIFICATION_ID, notification, type)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the task away must not stop the environment check service.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        foregroundStarted = false
        checkJob?.cancel()
        notificationJob?.cancel()
        notificationJob = null
        // Stop the OpenCode holder before cancelling the service scope. The
        // manager's own scope finishes the cleanup and writes the stop sentinel.
        container.openCodeDaemon.onServiceDestroyed()
        scope.cancel()
        container.serviceStatus.update(ServicePhase.STOPPED, "Servicio detenido")
        super.onDestroy()
    }

    private data class CheckResult(val phase: ServicePhase, val message: String, val healthCheck: Boolean)

    companion object {
        const val ACTION_BOOT = "dev.flatworm.app.action.BOOT"
        const val ACTION_START = "dev.flatworm.app.action.START"
        const val ACTION_CHECK = "dev.flatworm.app.action.CHECK"

        fun start(context: Context, action: String = ACTION_START) {
            val intent = Intent(context, FlatwormForegroundService::class.java).setAction(action)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, FlatwormForegroundService::class.java)) }
        }
    }
}
