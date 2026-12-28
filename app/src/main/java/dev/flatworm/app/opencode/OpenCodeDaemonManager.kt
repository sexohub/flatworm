package dev.flatworm.app.opencode

import android.content.Context
import dev.flatworm.app.BuildConfig
import dev.flatworm.app.core.Prefs
import dev.flatworm.app.linux.Distro
import dev.flatworm.app.linux.EnvironmentHealth
import dev.flatworm.app.linux.EnvironmentManager
import dev.flatworm.app.linux.ProotLauncher
import dev.flatworm.app.linux.ProotResult
import dev.flatworm.app.linux.RootfsPaths
import dev.flatworm.app.util.sanitizeLogText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Application-scoped supervisor for the nightly OpenCode V2 server (LAN only).
 *
 * Lifecycle: BootReceiver -> FlatwormForegroundService -> [onServiceStarted]
 * (and [onServiceDestroyed] when the service dies). The manager:
 *  - waits for a live Wi-Fi IPv4 (ConnectivityManager/LinkProperties, no location);
 *  - checks the environment and that OpenCode V2 (not V1) is installed;
 *  - configures hostname=<wifi ip>, port=49374, remote=false and a persisted
 *    random password, then launches a long-lived proot holder
 *    (`opencode service start` + stop-sentinel loop);
 *  - supervises via `opencode api GET /api/info` inside the guest, restarting
 *    with backoff if the holder/daemon dies;
 *  - reconfigures and restarts when the Wi-Fi IPv4 changes, stops cleanly when
 *    Wi-Fi is lost or the setting is disabled, and holds a partial WakeLock +
 *    WifiLock only while the server is starting/active.
 *
 * Pairing links are generated on demand ([requestPairCode]) and kept only in
 * memory for their 5-minute lifetime. `--remote` / OpenTunnel are never used.
 */
class OpenCodeDaemonManager(
    context: Context,
    private val prefs: Prefs,
    private val paths: RootfsPaths,
    private val launcher: ProotLauncher,
    private val environment: EnvironmentManager,
) {
    private val observer = WifiNetworkObserver(context) { signal() }
    private val locks = ServerLocks(context)
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val events = Channel<Unit>(Channel.CONFLATED)
    private val commandMutex = Mutex()

    private val _status = MutableStateFlow(OpenCodeServerStatus())
    val status: StateFlow<OpenCodeServerStatus> = _status.asStateFlow()
    private val _pair = MutableStateFlow(OpenCodePairState())
    val pair: StateFlow<OpenCodePairState> = _pair.asStateFlow()

    @Volatile
    private var serviceStarted = false

    @Volatile
    private var activeIp: String? = null

    @Volatile
    private var activeDistro: Distro? = null

    @Volatile
    private var lastHolderMarker: String? = null

    @Volatile
    private var lastError: String = DEFAULT_ERROR

    private var supervisorJob: Job? = null
    private var pairJob: Job? = null
    private var pairExpiryJob: Job? = null
    private var cleanupJob: Job? = null
    private var holder: HolderHandle? = null
    private var failureCount = 0

    private class HolderHandle(val process: Process) {
        val alive: Boolean get() = runCatching { process.isAlive }.getOrDefault(false)
    }

    /** Called from the foreground service. Idempotent; safe to call on every onStartCommand. */
    fun onServiceStarted() {
        if (!BuildConfig.NIGHTLY) return
        if (serviceStarted && supervisorJob?.isActive == true) {
            signal()
            return
        }
        serviceStarted = true
        observer.start()
        supervisorJob?.cancel()
        supervisorJob = managerScope.launch {
            try {
                supervise()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                releaseLocks()
                publish(
                    OpenCodeServerState.ERROR,
                    "Error del servidor OpenCode: ${sanitizeLogText(t.message ?: t.javaClass.simpleName)}",
                )
            }
        }
        signal()
    }

    /** Wake the supervisor when the pref changes or the service sends a check. */
    fun onSettingChanged() {
        if (BuildConfig.NIGHTLY) signal()
    }

    /** Called from the foreground service's onDestroy. Stops holder, locks and observers. */
    fun onServiceDestroyed() {
        if (!BuildConfig.NIGHTLY) return
        serviceStarted = false
        observer.stop()
        supervisorJob?.cancel()
        supervisorJob = null
        pairJob?.cancel()
        pairJob = null
        pairExpiryJob?.cancel()
        pairExpiryJob = null
        _pair.value = OpenCodePairState()
        activeIp = null
        locks.release()
        // Synchronous sentinel write makes the holder exit even if the process
        // dies before the asynchronous cleanup below finishes.
        writeStopSentinel()
        publish(OpenCodeServerState.DETENIDO, "Servidor OpenCode desactivado", url = null)
        val distro = activeDistro ?: runCatching { environment.readMarker()?.distro }.getOrNull()
        activeDistro = null
        cleanupJob?.cancel()
        cleanupJob = managerScope.launch {
            stopHolderInternal(distro, timeoutMs = STOP_ON_DESTROY_TIMEOUT_MS)
        }
    }

    /**
     * Stops the holder synchronously (from a coroutine) before the rootfs is
     * wiped by "Desinstalar entorno", so no process is running over deleted files.
     */
    suspend fun prepareForRootfsWipe() {
        if (!BuildConfig.NIGHTLY) return
        serviceStarted = false
        observer.stop()
        supervisorJob?.cancel()
        supervisorJob = null
        pairJob?.cancel()
        pairJob = null
        pairExpiryJob?.cancel()
        pairExpiryJob = null
        _pair.value = OpenCodePairState()
        activeIp = null
        locks.release()
        writeStopSentinel()
        publish(OpenCodeServerState.DETENIDO, "Servidor OpenCode desactivado", url = null)
        stopHolderInternal(activeDistro ?: runCatching { environment.readMarker()?.distro }.getOrNull(), timeoutMs = STOP_ON_DESTROY_TIMEOUT_MS)
        activeDistro = null
    }

    /** Runs `opencode pair --url http://<wifi-ip>:49374` on user request only. */
    fun requestPairCode() {
        if (!BuildConfig.NIGHTLY) return
        if (pairJob?.isActive == true) return
        val ip = activeIp
        if (_status.value.state != OpenCodeServerState.ACTIVO || ip == null) {
            _pair.value = OpenCodePairState(error = "El servidor no está activo")
            return
        }
        _pair.value = OpenCodePairState(loading = true)
        pairJob = managerScope.launch {
            val outcome = try {
                val distro = activeDistro ?: environment.readMarker()?.distro
                when {
                    !serviceStarted -> null
                    observer.currentWifiIpv4() != ip || _status.value.state != OpenCodeServerState.ACTIVO ->
                        "La red Wi-Fi cambió; espera a que el servidor se reactive"
                    distro == null -> "Entorno Linux no disponible"
                    else -> {
                        val result = runGuest(distro, buildPairScript(ip), timeoutSeconds = 35)
                        val link = PairLinkParser.parse(
                            result.stdout + "\n" + result.stderr,
                            expectedIp = ip,
                            port = OpenCodeV2.PORT,
                        )
                        if (!result.success || link == null) "No se pudo generar el enlace de emparejamiento" else link
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                "No se pudo generar el enlace de emparejamiento"
            }
            if (!serviceStarted || _status.value.state != OpenCodeServerState.ACTIVO || activeIp != ip) {
                _pair.value = OpenCodePairState()
                return@launch
            }
            when {
                outcome == null -> _pair.value = OpenCodePairState()
                outcome.startsWith("http://") -> {
                    val now = System.currentTimeMillis()
                    _pair.value = OpenCodePairState(
                        link = outcome,
                        generatedAt = now,
                        expiresAt = now + OpenCodeV2.PAIR_TTL_MS,
                    )
                    pairExpiryJob?.cancel()
                    pairExpiryJob = managerScope.launch {
                        delay(OpenCodeV2.PAIR_TTL_MS)
                        if (_pair.value.link == outcome) _pair.value = OpenCodePairState(expired = true)
                    }
                }
                else -> _pair.value = OpenCodePairState(error = outcome)
            }
        }
    }

    // ------------------------------------------------------------------
    // Supervisor loop
    // ------------------------------------------------------------------

    private suspend fun supervise() {
        while (currentCoroutineContext().isActive && serviceStarted) {
            if (!prefs.openCodeServerAutostart()) {
                shutdownFor(OpenCodeServerState.DETENIDO, "Servidor OpenCode desactivado")
                awaitEvent(IDLE_RECHECK_MS)
                continue
            }

            val wifiIp = observer.currentWifiIpv4()
            if (wifiIp == null) {
                shutdownFor(OpenCodeServerState.ESPERANDO_WIFI, "En espera de Wi-Fi")
                awaitEvent(IDLE_RECHECK_MS)
                continue
            }

            // While the holder is alive on the same IP, avoid an extra rootfs
            // health proot on every poll: the authenticated /api/info check is
            // the liveness proof. Re-check the environment before (re)starting.
            val activeHolderAlive = holder?.alive == true
            var distro: Distro
            var healthy: Boolean? = null
            if (activeHolderAlive && activeIp == wifiIp && activeDistro != null) {
                distro = activeDistro!!
                healthy = checkHealthy(distro, wifiIp)
                if (!healthy && serviceStarted && prefs.openCodeServerAutostart() && observer.currentWifiIpv4() == wifiIp) {
                    // A single slow/failed API call should not kill live sessions.
                    delay(1_500L)
                    healthy = checkHealthy(distro, wifiIp)
                }
            } else {
                val health = checkEnvironmentHealth()
                if (health !is EnvironmentHealth.Ready) {
                    val (state, message) = when (health) {
                        EnvironmentHealth.NotInstalled -> OpenCodeServerState.DETENIDO to "Entorno Linux no instalado"
                        is EnvironmentHealth.Broken ->
                            OpenCodeServerState.ERROR to "Entorno dañado: ${sanitizeLogText(health.message)}"
                        else -> OpenCodeServerState.ERROR to "No se pudo comprobar el entorno Linux"
                    }
                    shutdownFor(state, message)
                    awaitEvent(ENV_RECHECK_MS)
                    continue
                }
                distro = health.marker.distro
                activeDistro = distro
            }

            // DHCP/IP change: stop the old holder before reconfiguring hostname.
            var ipChanged = false
            if (activeIp != null && activeIp != wifiIp) {
                publish(OpenCodeServerState.INICIANDO, "Cambió la dirección Wi-Fi; reiniciando…", url = null)
                stopHolderInternal(distro)
                activeIp = null
                healthy = null
                ipChanged = true
                releaseLocks()
            }

            val freshWifi = observer.currentWifiIpv4()
            val action = planServerAction(
                enabled = serviceStarted && prefs.openCodeServerAutostart(),
                environmentReady = true,
                wifiIpv4 = freshWifi,
                activeIp = activeIp,
                holderRunning = holder?.alive == true,
                healthy = healthy,
            )
            if (freshWifi != wifiIp) continue

            when (action) {
                OpenCodeServerAction.DISABLED,
                OpenCodeServerAction.WAIT_FOR_WIFI,
                OpenCodeServerAction.WAIT_FOR_ENVIRONMENT,
                -> continue

                OpenCodeServerAction.KEEP_ACTIVE -> {
                    failureCount = 0
                    locks.acquire()
                    publish(
                        OpenCodeServerState.ACTIVO,
                        "Servidor OpenCode activo en la Wi-Fi local",
                        url = "http://$wifiIp:${OpenCodeV2.PORT}",
                    )
                    awaitEvent(HEALTH_INTERVAL_MS)
                }

                OpenCodeServerAction.CHECK_HEALTH -> {
                    locks.acquire()
                    publish(OpenCodeServerState.INICIANDO, "Comprobando el servidor OpenCode…", url = null)
                    delay(1_000L)
                }

                OpenCodeServerAction.START_SERVER -> {
                    clearPair()
                    locks.acquire()
                    val startingMessage = when {
                        ipChanged || (activeIp != null && activeIp != wifiIp) -> "Cambió la dirección Wi-Fi; reiniciando…"
                        activeIp != null -> "Reiniciando servidor OpenCode…"
                        else -> "Iniciando servidor OpenCode…"
                    }
                    publish(OpenCodeServerState.INICIANDO, startingMessage, url = null)
                    val started = startServer(distro, wifiIp)
                    if (!serviceStarted) {
                        stopHolderInternal(distro)
                        return
                    }
                    if (!prefs.openCodeServerAutostart() || observer.currentWifiIpv4() != wifiIp) continue
                    if (started) {
                        activeIp = wifiIp
                        failureCount = 0
                        locks.acquire()
                        publish(
                            OpenCodeServerState.ACTIVO,
                            "Servidor OpenCode activo en la Wi-Fi local",
                            url = "http://$wifiIp:${OpenCodeV2.PORT}",
                        )
                        awaitEvent(HEALTH_INTERVAL_MS)
                    } else {
                        activeIp = null
                        releaseLocks()
                        failureCount++
                        publish(OpenCodeServerState.ERROR, lastError, url = null)
                        awaitEvent(serverBackoffMs(failureCount))
                    }
                }
            }
        }
    }

    private suspend fun shutdownFor(state: OpenCodeServerState, message: String) {
        val current = _status.value.state
        val needsStop = holder != null || activeIp != null ||
            current == OpenCodeServerState.ACTIVO || current == OpenCodeServerState.INICIANDO
        if (needsStop) {
            stopHolderInternal(activeDistro)
            activeIp = null
        }
        clearPair()
        releaseLocks()
        publish(state, message, url = null)
    }

    // ------------------------------------------------------------------
    // Start / stop primitives
    // ------------------------------------------------------------------

    private suspend fun startServer(distro: Distro, ip: String): Boolean {
        // Stop any previous holder and clean stale daemons before reconfiguring.
        stopHolderInternal(distro)
        if (!serviceStarted || !prefs.openCodeServerAutostart() || observer.currentWifiIpv4() != ip) return false
        if (!paths.rootfsDir.isDirectory) {
            lastError = "Entorno Linux no instalado"
            return false
        }

        val version = runGuest(distro, buildVersionCheckScript(), timeoutSeconds = 20)
        if (!version.success || !OpenCodeV2.isV2(version.stdout)) {
            lastError = "OpenCode V2 no está instalado en el entorno"
            return false
        }

        val password = prefs.openCodeServerPassword()
        val settings = runCatching {
            OpenCodeServiceSettings(hostname = ip, password = password, port = OpenCodeV2.PORT)
        }.getOrNull()
        if (settings == null) {
            lastError = "La configuración del servidor no es válida"
            return false
        }
        val configured = runGuest(distro, buildConfigureScript(settings), timeoutSeconds = 30)
        if (!configured.success) {
            lastError = "No se pudo configurar OpenCode: " +
                redactSecret(sanitizeLogText(configured.failureDetail(160)), password)
            return false
        }
        if (!serviceStarted || !prefs.openCodeServerAutostart() || observer.currentWifiIpv4() != ip) return false

        runCatching {
            val dir = File(paths.rootfsDir, "root/.flatworm")
            dir.mkdirs()
            File(dir, "stop").delete()
            File(dir, "holder.pid").delete()
        }
        lastHolderMarker = null

        var startedHolder: HolderHandle? = null
        commandMutex.withLock {
            if (!serviceStarted || !prefs.openCodeServerAutostart() || observer.currentWifiIpv4() != ip) return false
            val process = try {
                launcher.startLongRunning(distro, buildHolderScript()) { line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("FLATWORM_")) lastHolderMarker = trimmed
                }
            } catch (t: Throwable) {
                lastError = "No se pudo lanzar OpenCode: ${sanitizeLogText(t.message ?: t.javaClass.simpleName)}"
                null
            }
            if (process != null) {
                val handle = HolderHandle(process)
                holder = handle
                startedHolder = handle
            }
        }
        val handle = startedHolder ?: return false

        val deadline = System.currentTimeMillis() + STARTUP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!serviceStarted) {
                stopHolderInternal(distro)
                return false
            }
            if (!prefs.openCodeServerAutostart() || observer.currentWifiIpv4() != ip) {
                stopHolderInternal(distro)
                return false
            }
            if (!handle.alive) {
                val marker = lastHolderMarker
                lastError = when {
                    marker?.contains("FLATWORM_PORT_IN_USE") == true ->
                        "El puerto ${OpenCodeV2.PORT} está ocupado por otro proceso"
                    marker?.contains("FLATWORM_START_FAILED") == true ->
                        "OpenCode no pudo iniciar el servicio"
                    else -> "El proceso de OpenCode terminó durante el arranque"
                }
                stopHolderInternal(distro)
                return false
            }
            if (checkHealthy(distro, ip) && handle.alive) {
                lastHolderMarker = null
                return true
            }
            delay(1_000L)
        }
        lastError = "Tiempo de espera agotado al iniciar OpenCode"
        stopHolderInternal(distro)
        return false
    }

    /**
     * Stops the tracked holder (sentinel -> wait -> force kill fallback) and
     * always runs the idempotent guest cleanup so no daemon or stale holder
     * survives, even after a previous process crash.
     */
    private suspend fun stopHolderInternal(distro: Distro?, timeoutMs: Long = STOP_TIMEOUT_MS) {
        commandMutex.withLock {
            val current = holder
            holder = null
            writeStopSentinel()
            if (current != null) {
                val exited = withContext(Dispatchers.IO) {
                    runCatching { current.process.waitFor(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
                }
                if (!exited) {
                    runCatching { current.process.destroyForcibly() }
                }
            }
            val targetDistro = distro ?: activeDistro ?: runCatching { environment.readMarker()?.distro }.getOrNull()
            if (targetDistro != null && paths.rootfsDir.isDirectory) {
                try {
                    launcher.execute(targetDistro, buildCleanupScript(), timeoutSeconds = 25, workingDirGuest = "/root")
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    // Best effort: the sentinel is still in place and the holder
                    // was force-killed above if it had not exited.
                }
            }
            clearPairLocked()
        }
    }

    private suspend fun checkHealthy(distro: Distro, ip: String): Boolean {
        if (!paths.rootfsDir.isDirectory) return false
        val result = try {
            runGuest(distro, buildHealthCheckScript(), timeoutSeconds = 15)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            return false
        }
        if (!result.success) return false
        val info = parseApiInfo(result.stdout) ?: return false
        return info.serves(ip, OpenCodeV2.PORT)
    }

    private suspend fun checkEnvironmentHealth(): EnvironmentHealth? = try {
        withContext(Dispatchers.IO) { environment.checkHealth() }
    } catch (c: CancellationException) {
        throw c
    } catch (_: Throwable) {
        null
    }

    private suspend fun runGuest(distro: Distro, script: String, timeoutSeconds: Long): ProotResult =
        commandMutex.withLock {
            launcher.execute(
                distro = distro,
                script = script,
                timeoutSeconds = timeoutSeconds,
                workingDirGuest = "/root",
            )
        }

    // ------------------------------------------------------------------
    // Small helpers
    // ------------------------------------------------------------------

    private fun writeStopSentinel() {
        if (!paths.rootfsDir.isDirectory) return
        runCatching {
            val dir = File(paths.rootfsDir, "root/.flatworm")
            dir.mkdirs()
            File(dir, "stop").writeText("stop\n")
        }
    }

    private fun clearPair() {
        if (BuildConfig.NIGHTLY) {
            pairExpiryJob?.cancel()
            pairExpiryJob = null
            if (_pair.value != OpenCodePairState()) _pair.value = OpenCodePairState()
        }
    }

    private fun clearPairLocked() {
        pairJob?.cancel()
        clearPair()
    }

    private fun releaseLocks() {
        locks.release()
    }

    private fun signal() {
        events.trySend(Unit)
    }

    private suspend fun awaitEvent(timeoutMs: Long) {
        withTimeoutOrNull(timeoutMs) { events.receive() }
    }

    private fun publish(state: OpenCodeServerState, message: String, url: String? = null) {
        val safeMessage = sanitizeLogText(message).replace('\n', ' ').trim().take(300)
        val safeUrl = url?.takeIf { state == OpenCodeServerState.ACTIVO }
        val previous = _status.value
        if (previous.state == state && previous.message == safeMessage && previous.url == safeUrl && previous.updatedAt != 0L) {
            return
        }
        _status.value = OpenCodeServerStatus(
            state = state,
            message = safeMessage,
            url = safeUrl,
            updatedAt = System.currentTimeMillis(),
        )
    }

    private companion object {
        const val STARTUP_TIMEOUT_MS = 45_000L
        const val HEALTH_INTERVAL_MS = 10_000L
        const val IDLE_RECHECK_MS = 60_000L
        const val ENV_RECHECK_MS = 30_000L
        const val STOP_TIMEOUT_MS = 8_000L
        const val STOP_ON_DESTROY_TIMEOUT_MS = 5_000L
        const val DEFAULT_ERROR = "No se pudo iniciar el servidor OpenCode"
    }
}
