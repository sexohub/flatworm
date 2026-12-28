package dev.flatworm.app.agents

import dev.flatworm.app.linux.Distro
import dev.flatworm.app.linux.GuestBootstrap
import dev.flatworm.app.linux.ProotLauncher
import dev.flatworm.app.linux.RootfsPaths
import dev.flatworm.app.util.sanitizeLogText
import dev.flatworm.app.util.shQuote
import dev.flatworm.app.util.tailLines
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths

data class AgentInstallResult(
    val spec: AgentSpec,
    val status: AgentStatus,
    val detail: String?,
) {
    val installed: Boolean get() = status.installed
}

/**
 * Installs agents and checks them against the real environment.
 *
 * Live probing is the source of truth: the manager runs a login shell inside
 * proot, looks for the binary on the live PATH (plus known fallback paths) and
 * executes `<binary> --version`. Exit codes or files left by the installer are
 * never taken as proof of installation.
 */
class AgentManager(
    private val paths: RootfsPaths,
    private val launcher: ProotLauncher,
) {

    /** Probes every spec in one proot invocation and returns a status per agent. */
    suspend fun probe(
        distro: Distro,
        specs: List<AgentSpec> = AgentCatalog.all,
    ): Map<String, AgentStatus> {
        if (specs.isEmpty()) return emptyMap()
        GuestBootstrap.ensure(paths)
        val result = launcher.execute(
            distro = distro,
            script = buildProbeScript(specs),
            timeoutSeconds = 75 + specs.size * 30L,
            workingDirGuest = "/root",
        )
        val now = System.currentTimeMillis()
        val parsed = parseProbeOutput(result.stdout, specs, now).toMutableMap()
        if (parsed.values.none { it.state != AgentStatus.State.UNKNOWN }) {
            val detail = if (result.success) "El sondeo no devolvió resultados" else result.failureDetail(300)
            specs.forEach { spec ->
                parsed[spec.id] = AgentStatus(spec.id, AgentStatus.State.UNKNOWN, detail = detail, checkedAt = now)
            }
        } else if (!result.success) {
            // Keep what answered, annotate the ones that did not.
            specs.forEach { spec ->
                val status = parsed[spec.id]
                if (status == null || status.state == AgentStatus.State.UNKNOWN) {
                    parsed[spec.id] = AgentStatus(
                        spec.id,
                        AgentStatus.State.UNKNOWN,
                        detail = result.failureDetail(300),
                        checkedAt = now,
                    )
                }
            }
        }
        parsed.values.forEach { status ->
            val spec = specs.firstOrNull { it.id == status.agentId }
            if (spec != null && status.installed) linkIntoLocalBin(spec, status)
        }
        return parsed
    }

    suspend fun probeOne(distro: Distro, spec: AgentSpec): AgentStatus =
        probe(distro, listOf(spec))[spec.id]
            ?: AgentStatus(spec.id, AgentStatus.State.UNKNOWN, detail = "Sin resultado", checkedAt = System.currentTimeMillis())

    /**
     * Installs [spec], trying each strategy until a live probe confirms an
     * executable binary. Returns the final probe status either way.
     */
    suspend fun install(
        distro: Distro,
        spec: AgentSpec,
        onPhase: (String) -> Unit = {},
        onLog: (String) -> Unit = {},
    ): AgentInstallResult {
        GuestBootstrap.ensure(paths)
        val attempts = spec.installers(distro)
        if (attempts.isEmpty()) {
            return AgentInstallResult(
                spec = spec,
                status = AgentStatus(spec.id, AgentStatus.State.MISSING, detail = "No soportado en ${distro.shortName}"),
                detail = "${spec.title} no está disponible en ${distro.shortName}.",
            )
        }

        var lastDetail: String? = null
        attempts.forEachIndexed { index, rawCommand ->
            val attempt = index + 1
            onPhase("Instalando ${spec.title} ($attempt/${attempts.size})…")
            onLog("$ ${describeCommand(rawCommand)}")
            val command = buildString {
                append("set -o pipefail; ")
                if (requiresNode(rawCommand)) append(ensureNodeSnippet(distro))
                append(rawCommand)
            }
            val result = launcher.execute(
                distro = distro,
                script = command,
                timeoutSeconds = 900,
                workingDirGuest = "/root",
            )
            tailLines(result.stdout, maxLines = 6).forEach(onLog)
            tailLines(result.stderr, maxLines = 8).forEach(onLog)
            onLog("· código de salida ${if (result.timedOut) "timeout" else result.exitCode.toString()}")

            onPhase("Verificando ${spec.title}…")
            val status = probeOne(distro, spec)
            if (status.installed) {
                onLog("✓ ${spec.title} ejecutable en ${status.path} (${status.version ?: "sin versión"})")
                return AgentInstallResult(spec, status, detail = null)
            }

            lastDetail = when {
                status.state == AgentStatus.State.UNUSABLE ->
                    "El binario ${status.path ?: spec.binary} existe pero no funciona: ${status.detail ?: "fallo al ejecutar --version"}"
                result.timedOut -> result.failureDetail(400)
                else -> result.failureDetail(400).ifBlank { "No se encontró '${spec.binary}' tras ejecutar el instalador." }
            }
            onLog("✗ ${spec.title} no quedó operativo: ${lastDetail.lineSequence().firstOrNull().orEmpty()}")
        }

        val finalStatus = probeOne(distro, spec)
        return AgentInstallResult(
            spec = spec,
            status = finalStatus,
            detail = lastDetail ?: "No se pudo verificar '${spec.binary}'.",
        )
    }

    private fun buildProbeScript(specs: List<AgentSpec>): String = buildString {
        appendLine("set +e")
        appendLine(". /usr/local/lib/flatworm/probe.sh")
        specs.forEach { spec ->
            val regex = spec.requiredVersionRegex
            if (regex != null) {
                // Subshell keeps the per-agent version requirement from leaking
                // into the next fw_probe call.
                append("( FW_VERSION_REGEX=").append(shQuote(regex))
                append("; FW_VERSION_HINT=").append(shQuote(spec.requiredVersionHint ?: "versión no admitida"))
                append("; fw_probe ")
            } else {
                append("fw_probe ")
            }
            append(shQuote(spec.id)).append(' ')
            append(shQuote(spec.binary))
            spec.fallbackPaths.forEach { append(' ').append(shQuote(it)) }
            appendLine(if (regex != null) " )" else "")
        }
    }

    /**
     * Creates a stable symlink in `/root/.local/bin` pointing at the resolved
     * binary so shells that rebuild PATH from vendor rc files still find it.
     * Never replaces a real file that already lives there.
     */
    private fun linkIntoLocalBin(spec: AgentSpec, status: AgentStatus) {
        val guestPath = status.path ?: return
        if (!guestPath.startsWith("/")) return
        val rootfs = paths.rootfsDir.toPath().toAbsolutePath().normalize()
        val hostTarget = rootfs.resolve(guestPath.removePrefix("/")).normalize()
        val dest = rootfs.resolve("root/.local/bin/${spec.binary}").normalize()
        if (!hostTarget.startsWith(rootfs) || hostTarget == dest) return
        if (!Files.exists(hostTarget)) return
        if (Files.exists(dest, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(dest)) return
        runCatching {
            Files.createDirectories(dest.parent)
            if (Files.isSymbolicLink(dest)) Files.deleteIfExists(dest)
            val target: Path = if (hostTarget.startsWith(dest.parent)) {
                dest.parent.relativize(hostTarget)
            } else {
                // Fall back to the guest-absolute target; proot resolves it inside the rootfs.
                Paths.get(guestPath)
            }
            Files.createSymbolicLink(dest, target)
        }
    }

    private fun ensureNodeSnippet(distro: Distro): String = when (distro) {
        Distro.DEBIAN ->
            "if ! command -v npm >/dev/null 2>&1; then " +
                "export DEBIAN_FRONTEND=noninteractive; " +
                "apt-get update -qq >/dev/null 2>&1; " +
                "apt-get install -y -qq --no-install-recommends nodejs npm >/dev/null 2>&1; " +
                "fi; "
        Distro.ALPINE ->
            "if ! command -v npm >/dev/null 2>&1; then apk add --no-cache nodejs npm >/dev/null 2>&1; fi; "
    }

    private fun describeCommand(command: String): String =
        command.replace(Regex("\\s+"), " ").trim()

    companion object {
        const val PROBE_PREFIX = "FW_PROBE"

        private val NPM_INSTALL = Regex("""(^|[;&|]\s*)npm\s+install\b""")

        /**
         * True when the command invokes `npm install`, even after a cleanup
         * prefix (e.g. `rm -f ...; npm install -g @opencode/cli@2`), so the
         * Node.js guard runs before it on Debian.
         */
        fun requiresNode(command: String): Boolean = NPM_INSTALL.containsMatchIn(command)

        /**
         * Parses the tab-separated lines printed by `fw_probe`:
         * `FW_PROBE<TAB>id<TAB>OK|UNUSABLE|MISSING<TAB>path<TAB>detail`.
         */
        fun parseProbeOutput(
            stdout: String,
            specs: List<AgentSpec>,
            now: Long = System.currentTimeMillis(),
        ): Map<String, AgentStatus> {
            val known = specs.associateBy { it.id }
            val parsed = mutableMapOf<String, AgentStatus>()
            stdout.lineSequence().forEach { rawLine ->
                val line = rawLine.trimEnd('\r')
                if (!line.startsWith("$PROBE_PREFIX\t")) return@forEach
                val parts = line.split('\t')
                if (parts.size < 3) return@forEach
                val id = parts[1]
                if (id !in known) return@forEach
                val state = parts[2]
                val path = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
                val detail = parts.getOrNull(4)?.trim()?.takeIf { it.isNotEmpty() }
                parsed[id] = when (state) {
                    "OK" -> AgentStatus(
                        agentId = id,
                        state = AgentStatus.State.INSTALLED,
                        path = path,
                        version = detail,
                        checkedAt = now,
                    )
                    "UNUSABLE" -> AgentStatus(
                        agentId = id,
                        state = AgentStatus.State.UNUSABLE,
                        path = path,
                        detail = sanitizeLogText(detail ?: "el binario no respondió a --version"),
                        checkedAt = now,
                    )
                    else -> AgentStatus(agentId = id, state = AgentStatus.State.MISSING, checkedAt = now)
                }
            }
            // Specs with no probe line stay UNKNOWN and are filled in by probe().
            return specs.associate { spec ->
                spec.id to (parsed[spec.id] ?: AgentStatus(spec.id, AgentStatus.State.UNKNOWN, checkedAt = now))
            }
        }
    }
}
