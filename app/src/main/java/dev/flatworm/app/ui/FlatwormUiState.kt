package dev.flatworm.app.ui

import dev.flatworm.app.agents.AgentStatus
import dev.flatworm.app.files.ExportRequest
import dev.flatworm.app.files.FileIntentRequest
import dev.flatworm.app.files.GuestEntry
import dev.flatworm.app.files.GuestPath
import dev.flatworm.app.files.TrashEntry
import dev.flatworm.app.linux.Distro
import dev.flatworm.app.linux.EnvironmentInfo
import dev.flatworm.app.linux.InstallStep
import dev.flatworm.app.opencode.OpenCodePairState
import dev.flatworm.app.opencode.OpenCodeServerStatus
import dev.flatworm.app.service.ServiceStatus
import dev.flatworm.app.terminal.TerminalTabInfo

/** The three product surfaces (plus a brief loading state while checking the rootfs). */
sealed interface Screen {
    data object Loading : Screen
    data object Setup : Screen
    data object Projects : Screen
    data class Terminal(val project: String) : Screen
}

enum class EnvPhase { CHECKING, NOT_INSTALLED, INSTALLING, READY, BROKEN }

data class EnvironmentUi(
    val phase: EnvPhase = EnvPhase.CHECKING,
    val installedDistro: Distro? = null,
    val healthError: String? = null,
)

data class ProjectUi(val name: String, val sessionCount: Int)

data class InstallUi(
    val running: Boolean = false,
    val step: InstallStep? = null,
    val log: List<String> = emptyList(),
    val error: String? = null,
    /** Agents selected during setup that did not survive the live verification. */
    val failedAgents: Map<String, String> = emptyMap(),
)

data class AgentInstallUi(
    val installing: Set<String> = emptySet(),
    val step: String? = null,
)

enum class FileCreateKind { FOLDER, FILE }

enum class SensitiveActionKind { SHARE, SAVE }

/** Confirmation shown when the selection looks like credentials/keys. */
data class SensitiveConfirm(
    val kind: SensitiveActionKind,
    val entries: List<GuestEntry>,
    val matches: List<String>,
)

/** Snackbar-like inline undo for the last batch moved to the trash. */
data class FileUndo(val batchId: String, val count: Int)

data class TrashUi(
    val entries: List<TrashEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val emptyConfirm: Boolean = false,
)

/** Modal progress for ZIP creation / SAF export. */
data class FileBusy(
    val title: String,
    val detail: String? = null,
    /** 0..1 when known; null renders an indeterminate bar. */
    val progress: Float? = null,
    val cancellable: Boolean = true,
)

/**
 * Nightly-only "Archivos" pane inside [Screen.Terminal]. Transient requests
 * ([intentRequest], [exportRequest]) are consumed by the root composable which
 * owns the system chooser / SAF launchers.
 */
data class FilesUi(
    val open: Boolean = false,
    val path: String = GuestPath.HOME,
    val entries: List<GuestEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    /** Guest paths selected in the current folder. */
    val selection: Set<String> = emptySet(),
    val createDialog: FileCreateKind? = null,
    val renameTarget: GuestEntry? = null,
    val deleteTargets: List<GuestEntry> = emptyList(),
    val busy: FileBusy? = null,
    val intentRequest: FileIntentRequest? = null,
    /** Ready to be picked up by the SAF launcher. */
    val exportRequest: ExportRequest? = null,
    /** SAF picker already launched; waiting for its result. */
    val activeExport: ExportRequest? = null,
    /** Pending confirmation for sharing/exporting sensitive-looking files. */
    val sensitiveConfirm: SensitiveConfirm? = null,
    /** Last delete batch that can still be undone for a few seconds. */
    val undo: FileUndo? = null,
    /** Papelera sub-view inside the Archivos pane. */
    val showTrash: Boolean = false,
    val trash: TrashUi = TrashUi(),
)

data class FlatwormUiState(
    val screen: Screen = Screen.Loading,
    val environment: EnvironmentUi = EnvironmentUi(),
    val selectedDistro: Distro = Distro.DEBIAN,
    val selectedAgents: Set<String> = emptySet(),
    val install: InstallUi = InstallUi(),
    /** Live probe result per agent id (all catalog entries get an entry). */
    val agents: Map<String, AgentStatus> = emptyMap(),
    val probingAgents: Boolean = false,
    val agentInstall: AgentInstallUi = AgentInstallUi(),
    val projects: List<ProjectUi> = emptyList(),
    val projectsLoaded: Boolean = false,
    /** Remembered "Open with" choice for new terminals: agent id or null = shell. */
    val openWith: String? = null,
    val tabs: Map<String, List<TerminalTabInfo>> = emptyMap(),
    val activeTabId: String? = null,
    val activeProject: String? = null,
    val environmentInfo: EnvironmentInfo? = null,
    val service: ServiceStatus = ServiceStatus(),
    val bootAutostart: Boolean = true,
    /** Nightly only: opt-in OpenCode V2 LAN server. */
    val openCodeAutostart: Boolean = false,
    val openCodeServer: OpenCodeServerStatus = OpenCodeServerStatus(),
    val openCodePair: OpenCodePairState = OpenCodePairState(),
    val batteryIgnoring: Boolean = false,
    val batteryChecked: Boolean = false,
    val showServiceSheet: Boolean = false,
    val createDialog: Boolean = false,
    val renameTarget: String? = null,
    val deleteTarget: String? = null,
    val closeTabTarget: String? = null,
    val uninstallConfirm: Boolean = false,
    val notice: String? = null,
    /** Nightly only: browser/share state for the Archivos tab. */
    val files: FilesUi = FilesUi(),
) {
    val activeProjectTabs: List<TerminalTabInfo>
        get() = activeProject?.let { tabs[it] }.orEmpty()

    val activeTab: TerminalTabInfo?
        get() = activeProjectTabs.firstOrNull { it.id == activeTabId } ?: activeProjectTabs.lastOrNull()

    /** The remembered agent, but only if it is installed right now; otherwise a plain shell. */
    val effectiveOpenWith: String?
        get() = openWith?.takeIf { agents[it]?.installed == true }
}
