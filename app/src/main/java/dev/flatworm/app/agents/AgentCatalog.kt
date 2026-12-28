package dev.flatworm.app.agents

import dev.flatworm.app.BuildConfig
import dev.flatworm.app.linux.Distro
import dev.flatworm.app.opencode.OpenCodeV2

/** Result of a live probe against the real rootfs (never a cached state file). */
data class AgentStatus(
    val agentId: String,
    val state: State = State.UNKNOWN,
    /** Guest absolute path of the executable that answered, when found. */
    val path: String? = null,
    /** First line of `<binary> --version`, when it succeeded. */
    val version: String? = null,
    /** Why the probe failed, or rc/output for an UNUSABLE binary. */
    val detail: String? = null,
    val checkedAt: Long = 0L,
) {
    enum class State { UNKNOWN, PROBING, INSTALLED, MISSING, UNUSABLE }

    val installed: Boolean get() = state == State.INSTALLED
    val label: String
        get() = when (state) {
            State.INSTALLED -> version?.takeIf { it.isNotBlank() } ?: "instalado"
            State.MISSING -> "no instalado"
            State.UNUSABLE -> "binario no ejecutable"
            State.PROBING -> "comprobando…"
            State.UNKNOWN -> "sin comprobar"
        }
}

/**
 * A coding agent Flatworm knows how to install and probe.
 *
 * [installers] is an ordered list of strategies: the first command runs, then
 * the agent is probed for real; if no executable binary answers `--version`,
 * the next strategy is tried. That covers vendor scripts lying about exit
 * codes, glibc-only binaries on Alpine and installers that only write to a
 * private bin dir.
 *
 * [requiredVersionRegex], when set, makes the live probe reject binaries whose
 * first `--version` line does not match (e.g. OpenCode V2 nightly refusing a
 * leftover V1 `opencode-ai` binary).
 */
data class AgentSpec(
    val id: String,
    val title: String,
    val tagline: String,
    val binary: String,
    /** Guest absolute fallback locations, checked after `command -v`. */
    val fallbackPaths: List<String>,
    val debianInstallers: List<String>,
    val alpineInstallers: List<String>,
    /** Whether the agent needs Node.js/npm for at least one installer. */
    val usesNpm: Boolean,
    val requiredVersionRegex: String? = null,
    val requiredVersionHint: String? = null,
) {
    fun installers(distro: Distro): List<String> = when (distro) {
        Distro.DEBIAN -> debianInstallers
        Distro.ALPINE -> alpineInstallers
    }

    fun supports(distro: Distro): Boolean = installers(distro).isNotEmpty()
}

object AgentCatalog {
    /**
     * Catalog for the current flavor. The stable channel keeps its historical
     * OpenCode V1 spec untouched; nightly installs OpenCode V2 (`@opencode/cli`)
     * on both distros and requires a 2.x answer from the live probe.
     */
    val all: List<AgentSpec> = catalog(BuildConfig.NIGHTLY)

    fun catalog(nightly: Boolean): List<AgentSpec> = listOf(
        openCodeSpec(nightly),
        AgentSpec(
            id = "claude-code",
            title = "Claude Code",
            tagline = "Agente de Anthropic para trabajar en tu repositorio.",
            binary = "claude",
            fallbackPaths = listOf(
                "/root/.local/bin/claude",
                "/usr/local/bin/claude",
                "/usr/bin/claude",
            ),
            debianInstallers = listOf(
                "curl -fsSL https://claude.ai/install.sh | bash",
                "npm install -g @anthropic-ai/claude-code",
            ),
            alpineInstallers = listOf(
                "npm install -g @anthropic-ai/claude-code",
                "curl -fsSL https://claude.ai/install.sh | bash",
            ),
            usesNpm = true,
        ),
        AgentSpec(
            id = "antigravity",
            title = "Antigravity CLI",
            tagline = "Agente de Google (agy) para terminal. Binario glibc: solo Debian.",
            binary = "agy",
            fallbackPaths = listOf(
                "/root/.local/bin/agy",
                "/usr/local/bin/agy",
            ),
            debianInstallers = listOf(
                "curl -fsSL https://antigravity.google/cli/install.sh | bash",
            ),
            alpineInstallers = emptyList(),
            usesNpm = false,
        ),
        AgentSpec(
            id = "grok",
            title = "Grok CLI",
            tagline = "CLI de agentes de xAI para programar desde la terminal.",
            binary = "grok",
            fallbackPaths = listOf(
                "/root/.grok/bin/grok",
                "/root/.local/bin/grok",
                "/usr/local/bin/grok",
            ),
            debianInstallers = listOf(
                "curl -fsSL https://x.ai/cli/install.sh | bash",
                "npm install -g @xai-official/grok",
            ),
            alpineInstallers = listOf(
                "npm install -g @xai-official/grok",
                "curl -fsSL https://x.ai/cli/install.sh | bash",
            ),
            usesNpm = true,
        ),
        AgentSpec(
            id = "codex",
            title = "Codex CLI",
            tagline = "Agente de OpenAI para terminal (instalado vía npm).",
            binary = "codex",
            fallbackPaths = listOf(
                "/usr/local/bin/codex",
                "/usr/bin/codex",
                "/root/.local/bin/codex",
            ),
            debianInstallers = listOf(
                "npm install -g @openai/codex",
            ),
            alpineInstallers = listOf(
                "npm install -g @openai/codex",
            ),
            usesNpm = true,
        ),
    )

    private fun openCodeSpec(nightly: Boolean): AgentSpec {
        val fallbackPaths = listOf(
            "/root/.opencode/bin/opencode",
            "/root/.local/bin/opencode",
            "/usr/local/bin/opencode",
            "/usr/bin/opencode",
        )
        if (!nightly) {
            return AgentSpec(
                id = "opencode",
                title = "OpenCode",
                tagline = "Agente de código open source en terminal (TUI).",
                binary = "opencode",
                fallbackPaths = fallbackPaths,
                debianInstallers = listOf(
                    "curl -fsSL https://opencode.ai/install | bash",
                    "npm install -g opencode-ai",
                ),
                alpineInstallers = listOf(
                    "npm install -g opencode-ai",
                    "curl -fsSL https://opencode.ai/install | bash",
                ),
                usesNpm = true,
            )
        }

        // OpenCode V2 ships as @opencode/cli (npm, with musl builds) or via the
        // v2 install script. Remove V1 leftovers first: /root/.opencode/bin is
        // first on PATH, so a V1 binary there would shadow a fresh V2 install.
        val npmV2 = "rm -f /root/.opencode/bin/opencode /root/.local/bin/opencode; npm install -g @opencode/cli@2"
        val scriptV2 = "rm -f /usr/local/bin/opencode /root/.local/bin/opencode; curl -fsSL https://opencode.ai/v2/install | bash"
        return AgentSpec(
            id = "opencode",
            title = "OpenCode V2",
            tagline = "OpenCode V2 en terminal, con servidor y emparejamiento en tu Wi-Fi local.",
            binary = "opencode",
            fallbackPaths = fallbackPaths,
            debianInstallers = listOf(npmV2, scriptV2),
            alpineInstallers = listOf(npmV2, scriptV2),
            usesNpm = true,
            requiredVersionRegex = OpenCodeV2.VERSION_REGEX,
            requiredVersionHint = OpenCodeV2.VERSION_HINT,
        )
    }

    fun byId(id: String?): AgentSpec? = all.firstOrNull { it.id == id }

    /** Default selection on a fresh install. */
    val defaultSelection: Set<String> = setOf("opencode")
}
