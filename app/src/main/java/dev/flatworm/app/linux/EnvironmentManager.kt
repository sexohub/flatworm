package dev.flatworm.app.linux

import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.agents.AgentManager
import dev.flatworm.app.agents.AgentSpec
import dev.flatworm.app.agents.AgentStatus
import dev.flatworm.app.util.treeSizeBytes
import dev.flatworm.app.util.tailLines
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

sealed interface EnvironmentHealth {
    data object NotInstalled : EnvironmentHealth
    data class Ready(val marker: InstallMarker) : EnvironmentHealth
    data class Broken(val message: String, val marker: InstallMarker?) : EnvironmentHealth
}

data class EnvironmentInfo(
    val distro: Distro,
    val prettyName: String,
    val arch: String,
    val packageCount: Int,
    val systemBytes: Long,
    val projectsBytes: Long,
    val freeBytes: Long,
)

data class AgentBatchResult(
    val installed: List<String>,
    val failures: Map<String, String>,
    val statuses: Map<String, AgentStatus>,
)

/**
 * Facade over the Linux runtime used by the ViewModel and the boot service:
 * health check, base + agent installation (serialized by one mutex), agent
 * probing, system facts and uninstall.
 */
class EnvironmentManager(
    private val paths: RootfsPaths,
    private val installer: RootfsInstaller,
    private val launcher: ProotLauncher,
    private val agentManager: AgentManager,
) {
    private val installMutex = Mutex()

    fun readMarker(): InstallMarker? = installer.readMarker()

    /**
     * Real readiness check: a marker alone is not trusted. We run a command
     * through proot and require the expected output, so a broken loader,
     * missing bash or damaged rootfs is reported as Broken.
     */
    suspend fun checkHealth(): EnvironmentHealth {
        val marker = withContext(Dispatchers.IO) { installer.readMarker() } ?: return EnvironmentHealth.NotInstalled
        if (!launcher.binariesReady()) {
            return EnvironmentHealth.Broken("Faltan libproot.so / libproot-loader.so para esta ABI.", marker)
        }
        val probe = launcher.execute(
            distro = marker.distro,
            script = "printf 'FLATWORM_OK\\n'",
            timeoutSeconds = 40,
            workingDirGuest = "/root",
        )
        return if (probe.success && probe.stdout.contains("FLATWORM_OK")) {
            EnvironmentHealth.Ready(marker)
        } else {
            EnvironmentHealth.Broken(
                "El entorno no respondió: ${probe.failureDetail(300).ifBlank { "código ${probe.exitCode}" }}",
                marker,
            )
        }
    }

    /**
     * Fresh setup: wipes any previous rootfs, installs [distro]'s base and then
     * the selected agents. Agent failures are collected, not thrown: a broken
     * installer must not discard a working base system.
     */
    suspend fun installFresh(
        distro: Distro,
        abi: DeviceAbi,
        agentIds: Set<String>,
        onEvent: (InstallEvent) -> Unit,
    ): InstallSummary = installMutex.withLock {
        installer.installBase(
            distro = distro,
            abi = abi,
            onStep = { onEvent(InstallEvent.Progress(it)) },
            onLog = { onEvent(InstallEvent.Log(it)) },
        )
        val specs = AgentCatalog.all.filter { it.id in agentIds }
        val batch = installAgentSpecs(distro, specs, onEvent)
        InstallSummary(
            distro = distro,
            installedAgents = batch.installed,
            failedAgents = batch.failures,
            statuses = batch.statuses,
        )
    }

    /** Installs additional (or failed) agents into an existing environment. */
    suspend fun installAgents(
        distro: Distro,
        agentIds: Set<String>,
        onEvent: (InstallEvent) -> Unit,
    ): AgentBatchResult = installMutex.withLock {
        val specs = AgentCatalog.all.filter { it.id in agentIds }
        installAgentSpecs(distro, specs, onEvent)
    }

    private suspend fun installAgentSpecs(
        distro: Distro,
        specs: List<AgentSpec>,
        onEvent: (InstallEvent) -> Unit,
    ): AgentBatchResult {
        val installed = mutableListOf<String>()
        val failures = linkedMapOf<String, String>()

        for (spec in specs) {
            if (!spec.supports(distro)) {
                failures[spec.id] = "${spec.title} no está disponible en ${distro.shortName}."
                onEvent(InstallEvent.Progress(InstallStep.Agent(spec.id, spec.title, AgentPhase.FAILED)))
                continue
            }
            onEvent(InstallEvent.Progress(InstallStep.Agent(spec.id, spec.title, AgentPhase.INSTALLING)))
            val result = agentManager.install(
                distro = distro,
                spec = spec,
                onPhase = { text ->
                    onEvent(InstallEvent.Log("→ $text"))
                    if (text.startsWith("Verificando")) {
                        onEvent(InstallEvent.Progress(InstallStep.Agent(spec.id, spec.title, AgentPhase.VERIFYING)))
                    }
                },
                onLog = { line -> onEvent(InstallEvent.Log(line)) },
            )
            if (result.installed) {
                installed += spec.id
                onEvent(InstallEvent.Progress(InstallStep.Agent(spec.id, spec.title, AgentPhase.INSTALLED)))
            } else {
                failures[spec.id] = result.detail ?: "No se pudo verificar el binario."
                onEvent(InstallEvent.Progress(InstallStep.Agent(spec.id, spec.title, AgentPhase.FAILED)))
                onEvent(InstallEvent.Log("✗ ${spec.title}: ${failures[spec.id]}"))
            }
        }

        // Final live probe of every catalog agent, not only the ones touched.
        val statuses = agentManager.probe(distro, AgentCatalog.all)
        return AgentBatchResult(installed, failures, statuses)
    }

    suspend fun probeAgents(distro: Distro): Map<String, AgentStatus> =
        agentManager.probe(distro, AgentCatalog.all)

    suspend fun uninstall() {
        installMutex.withLock { installer.wipe() }
    }

    /** Reads OS name, package count and disk usage straight off the rootfs. */
    suspend fun readInfo(marker: InstallMarker): EnvironmentInfo = withContext(Dispatchers.IO) {
        val rootfs = paths.rootfsDir
        val prettyName = File(rootfs, "etc/os-release")
            .takeIf { it.isFile }
            ?.useLines { lines ->
                lines.firstOrNull { it.startsWith("PRETTY_NAME=") }
                    ?.substringAfter('=')
                    ?.trim()
                    ?.trim('"')
            }
            ?.takeIf { it.isNotBlank() }
            ?: marker.distro.displayName

        val packageCount = when (marker.distro) {
            Distro.ALPINE -> File(rootfs, "lib/apk/db/installed").let { file ->
                if (!file.isFile) 0 else runCatching {
                    file.useLines { lines -> lines.count { it.startsWith("P:") } }
                }.getOrDefault(0)
            }

            Distro.DEBIAN -> File(rootfs, "var/lib/dpkg/status").let { file ->
                if (!file.isFile) 0 else runCatching {
                    file.useLines { lines -> lines.count { it == "Status: install ok installed" } }
                }.getOrDefault(0)
            }
        }

        EnvironmentInfo(
            distro = marker.distro,
            prettyName = prettyName,
            arch = marker.arch,
            packageCount = packageCount,
            systemBytes = treeSizeBytes(rootfs.toPath()),
            projectsBytes = treeSizeBytes(paths.projectsDir.toPath()),
            freeBytes = paths.baseDir.usableSpace,
        )
    }

    fun logTail(output: String, maxLines: Int = 8): List<String> = tailLines(output, maxLines)
}
