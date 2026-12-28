package dev.flatworm.app.linux

import dev.flatworm.app.agents.AgentStatus

/** Marker persisted after a rootfs has all of its base packages installed. */
data class InstallMarker(
    val distro: Distro,
    val abi: String,
    val arch: String,
    val createdAt: Long,
)

enum class AgentPhase { INSTALLING, VERIFYING, INSTALLED, FAILED }

/** Steps shown by the setup / system-card progress UI. */
sealed interface InstallStep {
    data class Download(val fraction: Float?) : InstallStep
    data object Extract : InstallStep
    data object Configure : InstallStep
    data class BasePackages(val label: String) : InstallStep
    data class Agent(val agentId: String, val title: String, val phase: AgentPhase) : InstallStep
}

sealed interface InstallEvent {
    data class Progress(val step: InstallStep) : InstallEvent
    data class Log(val line: String) : InstallEvent
}

/** Result of a full setup run (base environment + selected agents). */
data class InstallSummary(
    val distro: Distro,
    val installedAgents: List<String>,
    val failedAgents: Map<String, String>,
    val statuses: Map<String, AgentStatus>,
)
