package dev.flatworm.app.service

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ServicePhase {
    /** The foreground service is not running. */
    STOPPED,

    /** Started; checking binaries / rootfs. */
    STARTING,

    /** Running, but there is no Linux environment configured yet. */
    WAITING,

    /** Running and the Linux environment answered a live health check. */
    ACTIVE,

    /** Running, but the environment is broken or the check failed. */
    ERROR,
}

data class ServiceStatus(
    val phase: ServicePhase = ServicePhase.STOPPED,
    val message: String = "Servicio detenido",
    val updatedAt: Long = 0L,
    val lastHealthCheckAt: Long? = null,
    val lastBootAt: Long? = null,
) {
    val running: Boolean get() = phase != ServicePhase.STOPPED
}

/**
 * Single source of truth for what the boot foreground service is doing.
 * Persisted so the app can show the last known state immediately on open,
 * and exposed as a StateFlow the UI collects.
 */
class ServiceStatusRepository(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("flatworm_service", Context.MODE_PRIVATE)
    private val _status = MutableStateFlow(load())
    val status: StateFlow<ServiceStatus> = _status.asStateFlow()

    @Synchronized
    fun update(
        phase: ServicePhase,
        message: String,
        now: Long = System.currentTimeMillis(),
        healthCheckNow: Boolean = false,
    ) {
        val previous = _status.value
        val next = previous.copy(
            phase = phase,
            message = message,
            updatedAt = now,
            lastHealthCheckAt = if (healthCheckNow) now else previous.lastHealthCheckAt,
        )
        sp.edit()
            .putString(KEY_PHASE, phase.name)
            .putString(KEY_MESSAGE, message)
            .putLong(KEY_UPDATED_AT, now)
            .putLong(KEY_HEALTH_AT, next.lastHealthCheckAt ?: 0L)
            .apply()
        _status.value = next
    }

    @Synchronized
    fun recordBoot(now: Long = System.currentTimeMillis()) {
        sp.edit().putLong(KEY_BOOT_AT, now).apply()
        _status.value = _status.value.copy(lastBootAt = now)
    }

    private fun load(): ServiceStatus {
        val phase = runCatching {
            ServicePhase.valueOf(sp.getString(KEY_PHASE, null) ?: ServicePhase.STOPPED.name)
        }.getOrDefault(ServicePhase.STOPPED)
        val healthAt = sp.getLong(KEY_HEALTH_AT, 0L).takeIf { it > 0 }
        val bootAt = sp.getLong(KEY_BOOT_AT, 0L).takeIf { it > 0 }
        return ServiceStatus(
            phase = phase,
            message = sp.getString(KEY_MESSAGE, null) ?: "Servicio detenido",
            updatedAt = sp.getLong(KEY_UPDATED_AT, 0L),
            lastHealthCheckAt = healthAt,
            lastBootAt = bootAt,
        )
    }

    private companion object {
        const val KEY_PHASE = "phase"
        const val KEY_MESSAGE = "message"
        const val KEY_UPDATED_AT = "updated_at"
        const val KEY_HEALTH_AT = "last_health_at"
        const val KEY_BOOT_AT = "last_boot_at"
    }
}
