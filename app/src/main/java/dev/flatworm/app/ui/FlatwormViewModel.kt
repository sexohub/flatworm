package dev.flatworm.app.ui

import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import dev.flatworm.app.BuildConfig
import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.agents.AgentStatus
import dev.flatworm.app.core.AppContainer
import dev.flatworm.app.files.ExportRequest
import dev.flatworm.app.files.FileIntentAction
import dev.flatworm.app.files.FileIntentRequest
import dev.flatworm.app.files.FileMimeTypes
import dev.flatworm.app.files.FolderZipper
import dev.flatworm.app.files.GuestEntry
import dev.flatworm.app.files.GuestFsException
import dev.flatworm.app.files.GuestPath
import dev.flatworm.app.files.ResolvedShareItem
import dev.flatworm.app.files.SafExporter
import dev.flatworm.app.files.SensitivePaths
import dev.flatworm.app.files.ShareCache
import dev.flatworm.app.files.ShareCandidate
import dev.flatworm.app.files.ShareFile
import dev.flatworm.app.files.SharePlan
import dev.flatworm.app.files.SharePlanner
import dev.flatworm.app.files.TrashEntry
import dev.flatworm.app.files.ZipSource
import dev.flatworm.app.linux.AgentPhase
import dev.flatworm.app.linux.DeviceAbi
import dev.flatworm.app.linux.DeviceArch
import dev.flatworm.app.linux.Distro
import dev.flatworm.app.linux.EnvironmentHealth
import dev.flatworm.app.linux.InstallEvent
import dev.flatworm.app.linux.InstallStep
import dev.flatworm.app.service.BatteryHelper
import dev.flatworm.app.service.FlatwormForegroundService
import dev.flatworm.app.service.ServicePhase
import dev.flatworm.app.terminal.SpecialKey
import dev.flatworm.app.terminal.TerminalModifiers
import dev.flatworm.app.terminal.TerminalSessionManager
import dev.flatworm.app.terminal.TerminalTabKind
import dev.flatworm.app.terminal.specialKeyBytes
import dev.flatworm.app.util.sanitizeLogText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Single ViewModel driving the 3-state screen machine:
 *
 *   Loading -> Setup (not installed / broken) -> Projects -> Terminal
 *
 * It owns all UI actions: setup with live progress, live agent probing,
 * project CRUD, terminal tab lifecycle, boot service controls and battery
 * guidance. Terminal sessions themselves live in the application-scoped
 * [TerminalSessionManager], so rotation or navigating away never kills them.
 */
class FlatwormViewModel(private val container: AppContainer) : ViewModel() {

    private val manager: TerminalSessionManager = container.terminalManager
    private val env = container.environment
    private val prefs = container.prefs
    private val fileSystem = container.files
    private val shareCache = container.shareCache
    private val deviceAbi: DeviceAbi? = DeviceArch.current()

    private val _state = MutableStateFlow(FlatwormUiState())
    val state: StateFlow<FlatwormUiState> = _state.asStateFlow()

    /** Remembers the selected tab per project while the process lives. */
    private val activeTabByProject = mutableMapOf<String, String>()

    private var installJob: Job? = null
    private var agentInstallJob: Job? = null
    private var filesLoadJob: Job? = null
    private var fileJob: Job? = null
    private var undoJob: Job? = null

    init {
        val initialAgents = AgentCatalog.all.associate { spec ->
            spec.id to AgentStatus(spec.id, AgentStatus.State.UNKNOWN)
        }
        _state.value = FlatwormUiState(
            selectedDistro = prefs.preferredDistro(),
            selectedAgents = prefs.selectedAgents(),
            openWith = prefs.openWith(),
            bootAutostart = prefs.bootAutostart(),
            openCodeAutostart = BuildConfig.NIGHTLY && prefs.openCodeServerAutostart(),
            agents = initialAgents,
        )

        viewModelScope.launch {
            container.serviceStatus.status.collect { status ->
                _state.update { it.copy(service = status) }
            }
        }
        viewModelScope.launch {
            container.openCodeDaemon.status.collect { status ->
                _state.update { it.copy(openCodeServer = status) }
            }
        }
        viewModelScope.launch {
            container.openCodeDaemon.pair.collect { pair ->
                _state.update { it.copy(openCodePair = pair) }
            }
        }
        viewModelScope.launch {
            manager.tabs.collect { tabs ->
                _state.update { st ->
                    st.copy(
                        tabs = tabs,
                        // Keep the "N sesiones" badge in sync when the reaper or
                        // an external close removes tabs while Projects is visible.
                        projects = st.projects.map { project ->
                            project.copy(sessionCount = tabs[project.name]?.size ?: 0)
                        },
                    )
                }
            }
        }
        refreshEnvironment(initial = true)
    }

    // ------------------------------------------------------------------
    // Environment: loading, health check, setup
    // ------------------------------------------------------------------

    private fun refreshEnvironment(initial: Boolean = false) {
        viewModelScope.launch {
            if (initial) {
                _state.update {
                    it.copy(
                        screen = Screen.Loading,
                        environment = it.environment.copy(phase = EnvPhase.CHECKING),
                    )
                }
            }
            val health = withContext(Dispatchers.IO) { env.checkHealth() }
            when (health) {
                EnvironmentHealth.NotInstalled -> {
                    goSetup(EnvironmentUi(phase = EnvPhase.NOT_INSTALLED))
                    syncServiceStart()
                }

                is EnvironmentHealth.Broken -> {
                    goSetup(
                        EnvironmentUi(
                            phase = EnvPhase.BROKEN,
                            installedDistro = health.marker?.distro,
                            healthError = health.message,
                        ),
                    )
                    syncServiceStart()
                }

                is EnvironmentHealth.Ready -> {
                    val marker = health.marker
                    manager.setVisibleProject(null)
                    _state.update { st ->
                        st.copy(
                            screen = if (st.screen is Screen.Terminal) st.screen else Screen.Projects,
                            activeProject = if (st.screen is Screen.Terminal) st.activeProject else null,
                            activeTabId = if (st.screen is Screen.Terminal) st.activeTabId else null,
                            environment = EnvironmentUi(phase = EnvPhase.READY, installedDistro = marker.distro),
                            selectedDistro = marker.distro,
                        )
                    }
                    onProjectsShown()
                    syncServiceStart()
                }
            }
            refreshBatteryStatus()
        }
    }

    private fun goSetup(environment: EnvironmentUi) {
        if (manager.tabs.value.isNotEmpty()) {
            manager.closeAllTabs()
        }
        activeTabByProject.clear()
        cancelFileTasks()
        _state.update {
            it.copy(
                screen = Screen.Setup,
                environment = environment,
                activeProject = null,
                activeTabId = null,
                tabs = emptyMap(),
                environmentInfo = null,
                files = FilesUi(),
            )
        }
    }

    /** True when either the boot check or (nightly) the OpenCode LAN server needs the FGS. */
    private fun shouldRunService(): Boolean {
        val st = _state.value
        return st.bootAutostart || (BuildConfig.NIGHTLY && st.openCodeAutostart)
    }

    /** Starts the boot service when autostart is enabled; otherwise keeps it stopped. */
    private fun syncServiceStart() {
        if (shouldRunService()) {
            runCatching {
                FlatwormForegroundService.start(container.appContext, FlatwormForegroundService.ACTION_START)
            }.onFailure { t ->
                container.serviceStatus.update(
                    ServicePhase.ERROR,
                    "No se pudo iniciar el servicio: ${t.message ?: t.javaClass.simpleName}",
                )
            }
        } else {
            FlatwormForegroundService.stop(container.appContext)
            container.serviceStatus.update(ServicePhase.STOPPED, "Arranque automático desactivado")
        }
    }

    fun selectDistro(distro: Distro) {
        if (_state.value.install.running) return
        // Agents that cannot run on the chosen libc are unchecked, never left
        // silently selected for an install that would fail.
        val allowed = _state.value.selectedAgents.filter { id ->
            AgentCatalog.byId(id)?.supports(distro) == true
        }.toSet()
        prefs.setPreferredDistro(distro)
        prefs.setSelectedAgents(allowed)
        _state.update { it.copy(selectedDistro = distro, selectedAgents = allowed) }
    }

    fun toggleAgent(agentId: String) {
        val current = _state.value
        if (current.install.running) return
        val spec = AgentCatalog.byId(agentId) ?: return
        if (!spec.supports(current.selectedDistro)) return
        val next = if (agentId in current.selectedAgents) {
            current.selectedAgents - agentId
        } else {
            current.selectedAgents + agentId
        }
        prefs.setSelectedAgents(next)
        _state.update { it.copy(selectedAgents = next) }
    }

    /**
     * Runs the full setup: download + extract + configure + base packages +
     * selected agents. Progress and logs stream into [FlatwormUiState.install].
     */
    fun install() {
        val current = _state.value
        if (current.install.running) return
        val abi = deviceAbi
        if (abi == null) {
            _state.update {
                it.copy(install = it.install.copy(error = "Esta arquitectura no está soportada (se requiere arm64, armhf, x86_64 o x86)."))
            }
            return
        }
        val distro = current.selectedDistro
        val agents = current.selectedAgents.filter { AgentCatalog.byId(it)?.supports(distro) == true }.toSet()
        prefs.setPreferredDistro(distro)
        prefs.setSelectedAgents(agents)

        _state.update {
            it.copy(
                screen = Screen.Setup,
                environment = it.environment.copy(phase = EnvPhase.INSTALLING, healthError = null),
                install = InstallUi(
                    running = true,
                    log = listOf("Iniciando ${distro.displayName} para ${abi.label}…"),
                ),
            )
        }

        installJob?.cancel()
        installJob = viewModelScope.launch {
            try {
                val summary = env.installFresh(distro, abi, agents) { event -> handleInstallEvent(event) }
                _state.update {
                    it.copy(
                        install = it.install.copy(running = false, step = null, failedAgents = summary.failedAgents),
                        environment = EnvironmentUi(phase = EnvPhase.READY, installedDistro = distro),
                        selectedDistro = distro,
                        agents = summary.statuses,
                        screen = Screen.Projects,
                        activeProject = null,
                        activeTabId = null,
                        environmentInfo = null,
                    )
                }
                refreshProjects()
                refreshEnvironmentInfo()
                syncServiceStart()
                refreshBatteryStatus()
                val failedNames = summary.failedAgents.keys.mapNotNull { AgentCatalog.byId(it)?.title }
                _state.update {
                    it.copy(
                        notice = if (failedNames.isEmpty()) {
                            "Entorno ${distro.shortName} listo."
                        } else {
                            "Entorno listo, pero no se verificaron: ${failedNames.joinToString()}."
                        },
                    )
                }
            } catch (c: CancellationException) {
                recoverFailedSetup(cancelled = true, message = null)
            } catch (t: Throwable) {
                recoverFailedSetup(cancelled = false, message = sanitizeLogText(t.message ?: t.javaClass.simpleName))
            }
        }
    }

    /**
     * Handles a cancelled/failed setup run. The rootfs installer wipes partial
     * base installs itself, but once the base marker exists (failure or cancel
     * during the agents phase) that environment is valid and must be kept:
     * telling the user "not installed" while a working rootfs sits on disk
     * would be wrong and the next attempt would needlessly re-download it.
     */
    private suspend fun recoverFailedSetup(cancelled: Boolean, message: String?) {
        val health = withContext(NonCancellable) { runCatching { env.checkHealth() }.getOrNull() }
        if (health is EnvironmentHealth.Ready) {
            val marker = health.marker
            _state.update { st ->
                st.copy(
                    screen = Screen.Projects,
                    environment = EnvironmentUi(phase = EnvPhase.READY, installedDistro = marker.distro),
                    selectedDistro = marker.distro,
                    activeProject = null,
                    activeTabId = null,
                    environmentInfo = null,
                    install = st.install.copy(
                        running = false,
                        step = null,
                        log = (st.install.log + (message?.let { "✗ $it" } ?: "Instalación de agentes cancelada; el entorno base quedó instalado."))
                            .takeLast(MAX_LOG_LINES),
                    ),
                    notice = if (cancelled) {
                        "Instalación de agentes cancelada. El entorno base quedó listo."
                    } else {
                        "El entorno base quedó listo, pero hubo un problema con los agentes: ${message ?: "error desconocido"}"
                    },
                )
            }
            refreshProjects()
            refreshEnvironmentInfo()
            refreshAgentsLive()
            syncServiceStart()
            refreshBatteryStatus()
            return
        }

        _state.update { st ->
            st.copy(
                screen = Screen.Setup,
                environment = EnvironmentUi(phase = EnvPhase.NOT_INSTALLED),
                activeProject = null,
                activeTabId = null,
                tabs = emptyMap(),
                environmentInfo = null,
                install = st.install.copy(
                    running = false,
                    step = null,
                    error = if (cancelled) st.install.error else (message ?: "Error desconocido"),
                    log = (st.install.log + if (cancelled) "Instalación cancelada. No se dejó nada a medias." else "✗ ${message.orEmpty()}")
                        .takeLast(MAX_LOG_LINES),
                ),
            )
        }
        syncServiceStart()
    }

    fun cancelInstall() {
        installJob?.cancel()
    }

    fun dismissInstallError() {
        _state.update { it.copy(install = it.install.copy(error = null)) }
    }

    private fun handleInstallEvent(event: InstallEvent) {
        when (event) {
            is InstallEvent.Progress -> _state.update { st ->
                st.copy(install = st.install.copy(step = event.step))
            }

            is InstallEvent.Log -> {
                val line = sanitizeLogText(event.line).trimEnd().take(300)
                if (line.isBlank()) return
                _state.update { st ->
                    st.copy(install = st.install.copy(log = (st.install.log + line).takeLast(MAX_LOG_LINES)))
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Projects: list, live probing, system card
    // ------------------------------------------------------------------

    /** Called whenever the Projects surface becomes visible. */
    fun onProjectsShown() {
        refreshProjects()
        refreshAgentsLive()
        refreshEnvironmentInfo()
        refreshBatteryStatus()
    }

    private fun refreshProjects() {
        viewModelScope.launch {
            val names = withContext(Dispatchers.IO) { container.projectStore.list() }
            _state.update { st ->
                st.copy(
                    projects = names.map { name -> ProjectUi(name, manager.tabsOf(name).size) },
                    projectsLoaded = true,
                    tabs = manager.tabs.value,
                )
            }
        }
    }

    /** Live probes every agent inside the real environment. */
    fun refreshAgentsLive() {
        val distro = _state.value.environment.installedDistro ?: return
        if (_state.value.probingAgents) return
        _state.update { st ->
            st.copy(
                probingAgents = true,
                agents = st.agents.mapValues { (_, status) ->
                    if (status.state == AgentStatus.State.UNKNOWN) status.copy(state = AgentStatus.State.PROBING) else status
                },
            )
        }
        viewModelScope.launch {
            val result = runCatching { env.probeAgents(distro) }
            _state.update { st ->
                val statuses = result.getOrElse { t ->
                    AgentCatalog.all.associate { spec ->
                        spec.id to AgentStatus(
                            agentId = spec.id,
                            state = AgentStatus.State.UNKNOWN,
                            detail = "No se pudo sondear: ${t.message ?: t.javaClass.simpleName}",
                            checkedAt = System.currentTimeMillis(),
                        )
                    }
                }
                st.copy(agents = statuses, probingAgents = false)
            }
        }
    }

    private fun refreshEnvironmentInfo() {
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) {
                val marker = env.readMarker() ?: return@withContext null
                runCatching { env.readInfo(marker) }.getOrNull()
            }
            _state.update { it.copy(environmentInfo = info) }
        }
    }

    /** Installs one or more agents into an existing environment (system card / retry banner). */
    fun installAgents(agentIds: Set<String>) {
        val current = _state.value
        if (current.agentInstall.installing.isNotEmpty() || agentIds.isEmpty()) return
        val distro = current.environment.installedDistro ?: return
        val ordered = AgentCatalog.all.filter { it.id in agentIds && it.supports(distro) }.map { it.id }.toSet()
        if (ordered.isEmpty()) {
            _state.update { it.copy(notice = "Ningún agente seleccionado está disponible en ${distro.shortName}.") }
            return
        }
        _state.update {
            it.copy(agentInstall = AgentInstallUi(installing = ordered, step = "Preparando instalación…"))
        }
        agentInstallJob?.cancel()
        agentInstallJob = viewModelScope.launch {
            try {
                val batch = env.installAgents(distro, ordered) { event -> handleAgentInstallEvent(event) }
                _state.update { st ->
                    val failedTitles = batch.failures.keys.mapNotNull { AgentCatalog.byId(it)?.title }
                    st.copy(
                        agents = batch.statuses,
                        agentInstall = AgentInstallUi(),
                        install = st.install.copy(
                            failedAgents = (st.install.failedAgents - batch.installed.toSet()) + batch.failures,
                        ),
                        notice = if (batch.failures.isEmpty()) {
                            "Agentes instalados y verificados."
                        } else {
                            "No se pudieron verificar: ${failedTitles.joinToString()}."
                        },
                    )
                }
                refreshEnvironmentInfo()
                if (shouldRunService()) {
                    runCatching {
                        FlatwormForegroundService.start(container.appContext, FlatwormForegroundService.ACTION_CHECK)
                    }
                }
            } catch (c: CancellationException) {
                _state.update { it.copy(agentInstall = AgentInstallUi(), notice = "Instalación de agentes cancelada.") }
                refreshAgentsLive()
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        agentInstall = AgentInstallUi(),
                        notice = "Error al instalar agentes: ${sanitizeLogText(t.message ?: t.javaClass.simpleName)}",
                    )
                }
                refreshAgentsLive()
            }
        }
    }

    fun retryFailedAgents() {
        installAgents(_state.value.install.failedAgents.keys)
    }

    private fun handleAgentInstallEvent(event: InstallEvent) {
        when (event) {
            is InstallEvent.Progress -> {
                val step = event.step as? InstallStep.Agent ?: return
                val text = when (step.phase) {
                    AgentPhase.INSTALLING -> "Instalando ${step.title}…"
                    AgentPhase.VERIFYING -> "Verificando ${step.title}…"
                    AgentPhase.INSTALLED -> "${step.title} instalado."
                    AgentPhase.FAILED -> "${step.title} no quedó operativo."
                }
                _state.update { st -> st.copy(agentInstall = st.agentInstall.copy(step = text)) }
            }

            is InstallEvent.Log -> Unit
        }
    }

    /** Re-checks the environment, agents, service and battery exemption. */
    fun checkEnvironmentNow() {
        refreshEnvironment(initial = false)
        if (shouldRunService()) {
            runCatching { FlatwormForegroundService.start(container.appContext, FlatwormForegroundService.ACTION_CHECK) }
        }
    }

    fun requestUninstall() {
        _state.update { it.copy(uninstallConfirm = true) }
    }

    fun dismissUninstall() {
        _state.update { it.copy(uninstallConfirm = false) }
    }

    fun uninstallEnvironment() {
        _state.update { it.copy(uninstallConfirm = false) }
        viewModelScope.launch {
            installJob?.cancel()
            agentInstallJob?.cancel()
            cancelFileTasks()
            // Shells and the OpenCode server are rooted in the rootfs we are about to delete.
            manager.closeAllTabs()
            activeTabByProject.clear()
            if (BuildConfig.NIGHTLY) {
                runCatching { container.openCodeDaemon.prepareForRootfsWipe() }
            }
            val result = runCatching { env.uninstall() }
            result.onSuccess {
                _state.update { st ->
                    st.copy(
                        screen = Screen.Setup,
                        environment = EnvironmentUi(phase = EnvPhase.NOT_INSTALLED),
                        selectedDistro = st.selectedDistro,
                        agents = AgentCatalog.all.associate { spec ->
                            spec.id to AgentStatus(spec.id, AgentStatus.State.UNKNOWN)
                        },
                        tabs = emptyMap(),
                        activeTabId = null,
                        activeProject = null,
                        environmentInfo = null,
                        install = InstallUi(),
                        agentInstall = AgentInstallUi(),
                        files = FilesUi(),
                        notice = "Entorno desinstalado. Tus proyectos se conservan.",
                    )
                }
                refreshProjects()
                syncServiceStart()
            }.onFailure { t ->
                _state.update { it.copy(notice = "No se pudo desinstalar: ${t.message ?: "error desconocido"}") }
            }
        }
    }

    // ------------------------------------------------------------------
    // Project CRUD
    // ------------------------------------------------------------------

    fun openCreateDialog() {
        _state.update { it.copy(createDialog = true) }
    }

    fun dismissCreateDialog() {
        _state.update { it.copy(createDialog = false) }
    }

    fun createProject(rawName: String) {
        val trimmed = rawName.trim()
        _state.update { it.copy(createDialog = false) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { container.projectStore.create(trimmed) }
            result.onSuccess { created ->
                refreshProjects()
                _state.update { it.copy(notice = "Proyecto «$created» creado.") }
                // openProject() checks the cached project list, which is
                // refreshed asynchronously; the folder was just created on disk,
                // so open it directly instead of racing the refresh.
                openProjectNow(created)
            }.onFailure { t ->
                _state.update { it.copy(notice = t.message ?: "No se pudo crear el proyecto.") }
            }
        }
    }

    fun requestRename(name: String) {
        _state.update { it.copy(renameTarget = name) }
    }

    fun dismissRename() {
        _state.update { it.copy(renameTarget = null) }
    }

    fun renameProject(oldName: String, rawNewName: String) {
        _state.update { it.copy(renameTarget = null) }
        viewModelScope.launch {
            // A shell whose cwd was renamed is unusable; close those sessions first.
            manager.closeProjectTabs(oldName)
            activeTabByProject.remove(oldName)
            val result = withContext(Dispatchers.IO) { container.projectStore.rename(oldName, rawNewName) }
            result.onSuccess { newName ->
                refreshProjects()
                _state.update {
                    it.copy(
                        tabs = manager.tabs.value,
                        notice = if (newName != oldName) "Proyecto renombrado a «$newName»." else null,
                    )
                }
            }.onFailure { t ->
                refreshProjects()
                _state.update { it.copy(tabs = manager.tabs.value, notice = t.message ?: "No se pudo renombrar.") }
            }
        }
    }

    fun requestDelete(name: String) {
        _state.update { it.copy(deleteTarget = name) }
    }

    fun dismissDelete() {
        _state.update { it.copy(deleteTarget = null) }
    }

    fun deleteProject(name: String) {
        _state.update { it.copy(deleteTarget = null) }
        viewModelScope.launch {
            manager.closeProjectTabs(name)
            activeTabByProject.remove(name)
            val result = withContext(Dispatchers.IO) { container.projectStore.delete(name) }
            result.onSuccess {
                refreshProjects()
                refreshEnvironmentInfo()
                _state.update {
                    it.copy(tabs = manager.tabs.value, notice = "Proyecto «$name» eliminado.")
                }
            }.onFailure { t ->
                refreshProjects()
                _state.update { it.copy(tabs = manager.tabs.value, notice = t.message ?: "No se pudo eliminar.") }
            }
        }
    }

    /** "Open with" preference for fresh terminals (agent id or null = shell). */
    fun selectOpenWith(agentId: String?) {
        if (agentId != null && _state.value.agents[agentId]?.installed != true) return
        prefs.setOpenWith(agentId)
        _state.update { it.copy(openWith = agentId) }
    }

    // ------------------------------------------------------------------
    // Terminal
    // ------------------------------------------------------------------

    fun openProject(name: String) {
        if (_state.value.projects.none { it.name == name }) {
            _state.update { it.copy(notice = "El proyecto «$name» ya no existe.") }
            refreshProjects()
            return
        }
        openProjectNow(name)
    }

    /**
     * Opens (or resumes) [name] without consulting the cached project list.
     * Used by [openProject] after its existence check and by [createProject]
     * for a folder that was just created on disk.
     */
    private fun openProjectNow(name: String) {
        val current = _state.value
        val distro = current.environment.installedDistro ?: return
        val existing = manager.tabsOf(name)
        try {
            if (existing.isEmpty()) {
                val kind = defaultTabKind(current, distro) ?: TerminalTabKind.Shell
                val tab = manager.createTab(name, distro, kind)
                activeTabByProject[name] = tab.id
            } else {
                val active = activeTabByProject[name]?.takeIf { id -> existing.any { it.id == id } }
                    ?: existing.last().id
                activeTabByProject[name] = active
                manager.setActiveTab(name, active)
            }
        } catch (t: Throwable) {
            _state.update {
                it.copy(notice = "No se pudo abrir la terminal: ${sanitizeLogText(t.message ?: t.javaClass.simpleName)}")
            }
            return
        }
        manager.setVisibleProject(name)
        _state.update {
            it.copy(
                screen = Screen.Terminal(name),
                activeProject = name,
                activeTabId = activeTabByProject[name],
                tabs = manager.tabs.value,
                files = it.files.copy(open = false, selection = emptySet()),
            )
        }
    }

    private fun defaultTabKind(st: FlatwormUiState, distro: Distro): TerminalTabKind? {
        val id = st.effectiveOpenWith ?: return null
        val spec = AgentCatalog.byId(id) ?: return null
        val status = st.agents[id] ?: return null
        val path = status.path ?: return null
        return if (status.installed && spec.supports(distro)) {
            TerminalTabKind.Agent(spec.id, spec.title, path)
        } else {
            null
        }
    }

    /** Opens another tab in the active project: plain shell when [agentId] is null. */
    fun newTab(agentId: String?) {
        val current = _state.value
        val project = (current.screen as? Screen.Terminal)?.project ?: return
        val distro = current.environment.installedDistro ?: return

        val kind: TerminalTabKind = if (agentId == null) {
            TerminalTabKind.Shell
        } else {
            val spec = AgentCatalog.byId(agentId)
            val status = current.agents[agentId]
            val path = status?.path
            if (spec != null && status?.installed == true && path != null && spec.supports(distro)) {
                TerminalTabKind.Agent(spec.id, spec.title, path)
            } else {
                _state.update { it.copy(notice = "${spec?.title ?: "El agente"} no está disponible ahora mismo.") }
                refreshAgentsLive()
                return
            }
        }

        try {
            val tab = manager.createTab(project, distro, kind)
            activeTabByProject[project] = tab.id
            manager.setActiveTab(project, tab.id)
            if (_state.value.files.open) closeFilesPane()
            _state.update {
                it.copy(
                    activeTabId = tab.id,
                    tabs = manager.tabs.value,
                    files = it.files.copy(open = false, selection = emptySet()),
                )
            }
        } catch (t: Throwable) {
            _state.update {
                it.copy(notice = "No se pudo abrir la pestaña: ${sanitizeLogText(t.message ?: t.javaClass.simpleName)}")
            }
        }
    }

    fun selectTab(tabId: String) {
        val project = (_state.value.screen as? Screen.Terminal)?.project ?: return
        activeTabByProject[project] = tabId
        manager.setActiveTab(project, tabId)
        if (_state.value.files.open) closeFilesPane()
        _state.update { it.copy(activeTabId = tabId, files = it.files.copy(open = false, selection = emptySet())) }
    }

    /** Ask before killing a tab with a live process; exited tabs close immediately. */
    fun requestCloseTab(tabId: String) {
        val tab = manager.tabsOf((_state.value.screen as? Screen.Terminal)?.project ?: return)
            .firstOrNull { it.id == tabId } ?: return
        val session = manager.sessionFor(tabId)
        // TerminalSession reports isRunning() == true while its pid is still 0
        // (created but not yet initialized by a TerminalView), and
        // finishIfRunning() would then call Os.kill(0, SIGKILL), signalling our
        // own process group. Only a positive pid means a real process.
        val pid = runCatching { session?.pid ?: -1 }.getOrDefault(-1)
        val running = pid > 0 && runCatching { session?.isRunning == true }.getOrDefault(false)
        if (!tab.exited && running) {
            _state.update { it.copy(closeTabTarget = tabId) }
        } else {
            closeTabDirect(tabId)
        }
    }

    fun confirmCloseTab() {
        val tabId = _state.value.closeTabTarget
        _state.update { it.copy(closeTabTarget = null) }
        if (tabId != null) closeTabDirect(tabId)
    }

    fun dismissCloseTab() {
        _state.update { it.copy(closeTabTarget = null) }
    }

    private fun closeTabDirect(tabId: String) {
        val project = (_state.value.screen as? Screen.Terminal)?.project ?: return
        manager.closeTab(tabId)
        val remaining = manager.tabsOf(project)
        if (remaining.isEmpty()) {
            activeTabByProject.remove(project)
            leaveTerminal()
            return
        }
        val next = activeTabByProject[project]?.takeIf { id -> remaining.any { it.id == id } }
            ?: remaining.last().id
        activeTabByProject[project] = next
        manager.setActiveTab(project, next)
        _state.update { it.copy(activeTabId = next, tabs = manager.tabs.value) }
    }

    /** System back / top-bar back in the terminal: sessions keep running in the background. */
    fun leaveTerminal() {
        if (_state.value.screen !is Screen.Terminal) return
        cancelFileTasks()
        manager.setVisibleProject(null)
        _state.update {
            it.copy(
                screen = Screen.Projects,
                activeProject = null,
                activeTabId = null,
                tabs = manager.tabs.value,
                files = it.files.copy(
                    open = false,
                    selection = emptySet(),
                    createDialog = null,
                    renameTarget = null,
                    deleteTargets = emptyList(),
                    busy = null,
                    intentRequest = null,
                    exportRequest = null,
                    activeExport = null,
                    sensitiveConfirm = null,
                    undo = null,
                    showTrash = false,
                    trash = TrashUi(),
                ),
            )
        }
        onProjectsShown()
    }

    fun sessionFor(tabId: String): TerminalSession? = manager.sessionFor(tabId)

    fun attachTerminalView(tabId: String, view: TerminalView) = manager.attachView(tabId, view)

    fun detachTerminalView(tabId: String, view: TerminalView) = manager.detachView(tabId, view)

    fun sendSpecialKey(tabId: String, key: SpecialKey, modifiers: TerminalModifiers) {
        val session = manager.sessionFor(tabId) ?: return
        val cursorAppMode = runCatching { session.emulator?.isCursorKeysApplicationMode() == true }.getOrDefault(false)
        val bytes = specialKeyBytes(key, modifiers.ctrl, modifiers.alt, cursorAppMode)
        if (bytes.isNotEmpty()) session.write(bytes, 0, bytes.size)
        modifiers.consume()
    }

    fun sendLine(tabId: String, line: String) {
        manager.sendLine(tabId, line)
    }

    // ------------------------------------------------------------------
    // Files (nightly only): browse guest tree, share, ZIP, SAF export
    // ------------------------------------------------------------------

    private fun cancelFileTasks() {
        fileJob?.cancel()
        fileJob = null
        filesLoadJob?.cancel()
        filesLoadJob = null
        undoJob?.cancel()
        undoJob = null
    }

    fun toggleFilesPane() {
        if (!BuildConfig.NIGHTLY) return
        val files = _state.value.files
        if (files.open) {
            closeFilesPane()
        } else {
            _state.update { it.copy(files = it.files.copy(open = true)) }
            loadFiles(files.path)
        }
    }

    fun closeFilesPane() {
        cancelFileTasks()
        _state.update {
            it.copy(
                files = it.files.copy(
                    open = false,
                    selection = emptySet(),
                    createDialog = null,
                    renameTarget = null,
                    deleteTargets = emptyList(),
                    busy = null,
                    intentRequest = null,
                    exportRequest = null,
                    activeExport = null,
                    sensitiveConfirm = null,
                    undo = null,
                    showTrash = false,
                    trash = TrashUi(),
                ),
            )
        }
    }

    private fun loadFiles(path: String) {
        val normalized = GuestPath.normalize(path) ?: return
        filesLoadJob?.cancel()
        _state.update { st ->
            // Keep the current rows only when refreshing the same folder; when
            // navigating, stale entries from the previous folder must not be
            // shown (or tappable) under the new breadcrumb.
            val entries = if (st.files.path == normalized) st.files.entries else emptyList()
            st.copy(
                files = st.files.copy(
                    path = normalized,
                    entries = entries,
                    loading = true,
                    error = null,
                    selection = emptySet(),
                ),
            )
        }
        filesLoadJob = viewModelScope.launch {
            val result = try {
                Result.success(withContext(Dispatchers.IO) { fileSystem.list(normalized) })
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Result.failure(t)
            }
            _state.update { st ->
                if (st.files.path != normalized) return@update st
                result.fold(
                    onSuccess = { entries ->
                        val paths = entries.mapTo(HashSet()) { it.guestPath }
                        st.copy(
                            files = st.files.copy(
                                entries = entries,
                                loading = false,
                                error = null,
                                selection = st.files.selection.filterTo(HashSet()) { it in paths },
                            ),
                        )
                    },
                    onFailure = { t ->
                        st.copy(
                            files = st.files.copy(
                                entries = emptyList(),
                                loading = false,
                                error = t.message ?: "No se pudo leer la carpeta.",
                            ),
                        )
                    },
                )
            }
        }
    }

    fun filesRefresh() {
        val files = _state.value.files
        if (files.showTrash) loadTrash() else loadFiles(files.path)
    }

    fun filesNavigate(path: String) {
        if (!_state.value.files.open) return
        loadFiles(path)
    }

    fun filesUp() {
        val parent = GuestPath.parent(_state.value.files.path) ?: return
        loadFiles(parent)
    }

    /** System back inside Archivos: selection -> up one folder -> back to the terminal. */
    fun filesHandleBack() {
        val files = _state.value.files
        if (!files.open) return
        // Open dialogs consume back through their AlertDialog first; ignore
        // here too so navigation never happens underneath a modal.
        if (files.createDialog != null || files.renameTarget != null ||
            files.deleteTargets.isNotEmpty() || files.sensitiveConfirm != null
        ) {
            return
        }
        if (files.showTrash) {
            if (files.trash.emptyConfirm) return
            closeTrash()
            return
        }
        when {
            files.selection.isNotEmpty() -> _state.update { it.copy(files = it.files.copy(selection = emptySet())) }
            files.busy != null -> Unit
            files.path == GuestPath.ROOT -> closeFilesPane()
            else -> {
                val parent = GuestPath.parent(files.path)
                if (parent != null) loadFiles(parent) else closeFilesPane()
            }
        }
    }

    fun filesToggleSelection(entry: GuestEntry) {
        _state.update { st ->
            val current = st.files.selection
            val next = if (entry.guestPath in current) current - entry.guestPath else current + entry.guestPath
            st.copy(files = st.files.copy(selection = next))
        }
    }

    fun filesClearSelection() {
        _state.update { it.copy(files = it.files.copy(selection = emptySet())) }
    }

    fun filesRequestCreate(kind: FileCreateKind) {
        if (!_state.value.files.open) return
        _state.update { it.copy(files = it.files.copy(createDialog = kind)) }
    }

    fun filesDismissCreate() {
        _state.update { it.copy(files = it.files.copy(createDialog = null)) }
    }

    fun filesCreate(rawName: String) {
        val kind = _state.value.files.createDialog ?: return
        val parent = _state.value.files.path
        _state.update { it.copy(files = it.files.copy(createDialog = null)) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    when (kind) {
                        FileCreateKind.FOLDER -> fileSystem.createDirectory(parent, rawName)
                        FileCreateKind.FILE -> fileSystem.createFile(parent, rawName)
                    }
                }
            }
            result.onSuccess {
                _state.update {
                    it.copy(notice = if (kind == FileCreateKind.FOLDER) "Carpeta creada." else "Archivo creado.")
                }
                if (_state.value.files.path == parent) loadFiles(parent)
            }.onFailure { t ->
                _state.update { it.copy(notice = t.message ?: "No se pudo crear.") }
            }
        }
    }

    fun filesRequestRename(entry: GuestEntry) {
        _state.update { it.copy(files = it.files.copy(renameTarget = entry, selection = emptySet())) }
    }

    fun filesDismissRename() {
        _state.update { it.copy(files = it.files.copy(renameTarget = null)) }
    }

    fun filesRename(rawNewName: String) {
        val target = _state.value.files.renameTarget ?: return
        val parent = _state.value.files.path
        _state.update { it.copy(files = it.files.copy(renameTarget = null)) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { fileSystem.rename(target.guestPath, rawNewName) }
            }
            result.onSuccess { newPath ->
                _state.update { it.copy(notice = "Renombrado a «${GuestPath.nameOf(newPath)}».") }
                if (_state.value.files.path == parent) loadFiles(parent)
            }.onFailure { t ->
                _state.update { it.copy(notice = t.message ?: "No se pudo renombrar.") }
            }
        }
    }

    fun filesRequestDelete(entries: List<GuestEntry>) {
        if (entries.isEmpty()) return
        val blocked = entries.filter { GuestPath.isProtectedFromModify(it.guestPath) }
        if (blocked.isNotEmpty()) {
            val message = if (blocked.size == 1) {
                val only = blocked.first()
                if (GuestPath.parent(only.guestPath) == GuestPath.PROJECTS) {
                    "«${only.name}» es un proyecto: se renombra o elimina desde la pantalla de Proyectos."
                } else {
                    "«${only.name}» es una carpeta del sistema y no se puede eliminar desde Archivos."
                }
            } else {
                "La selección incluye carpetas protegidas y no se puede eliminar desde Archivos."
            }
            _state.update { it.copy(notice = message) }
            return
        }
        _state.update { it.copy(files = it.files.copy(deleteTargets = entries, selection = emptySet())) }
    }

    fun filesDismissDelete() {
        _state.update { it.copy(files = it.files.copy(deleteTargets = emptyList())) }
    }

    fun filesConfirmDelete() {
        val targets = _state.value.files.deleteTargets
        val parent = _state.value.files.path
        _state.update { it.copy(files = it.files.copy(deleteTargets = emptyList())) }
        if (targets.isEmpty()) return
        undoJob?.cancel()
        undoJob = null
        _state.update { it.copy(files = it.files.copy(undo = null)) }
        viewModelScope.launch {
            val batchId = UUID.randomUUID().toString()
            val outcome = withContext(Dispatchers.IO) {
                var moved = 0
                var firstFailure: String? = null
                for (entry in targets) {
                    runCatching { fileSystem.trash(entry.guestPath, batchId) }
                        .onSuccess { moved++ }
                        .onFailure { t ->
                            if (firstFailure == null) {
                                firstFailure = t.message ?: "No se pudo mover «${entry.name}» a la papelera."
                            }
                        }
                }
                moved to firstFailure
            }
            val moved = outcome.first
            val failure = outcome.second
            val notice = when {
                failure != null && moved == 0 -> failure
                failure != null ->
                    "$moved ${if (moved == 1) "elemento movido" else "elementos movidos"} a la papelera; " +
                        "${targets.size - moved} fallaron: $failure"
                targets.size == 1 -> "«${targets.first().name}» movido a la papelera."
                else -> "$moved elementos movidos a la papelera."
            }
            _state.update { st ->
                st.copy(
                    notice = notice,
                    files = st.files.copy(undo = if (moved > 0) FileUndo(batchId, moved) else null),
                )
            }
            if (moved > 0) {
                undoJob = viewModelScope.launch {
                    delay(UNDO_TIMEOUT_MS)
                    _state.update { st ->
                        if (st.files.undo?.batchId == batchId) {
                            st.copy(files = st.files.copy(undo = null))
                        } else {
                            st
                        }
                    }
                }
            }
            if (_state.value.files.path == parent && !_state.value.files.showTrash) loadFiles(parent)
        }
    }

    fun filesUndoDelete() {
        val undo = _state.value.files.undo ?: return
        undoJob?.cancel()
        undoJob = null
        _state.update { it.copy(files = it.files.copy(undo = null)) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { fileSystem.restoreTrashBatch(undo.batchId) }
            }
            result.onSuccess { restored ->
                val message = when {
                    restored.failed == 0 && restored.restored == 1 -> "Elemento restaurado."
                    restored.failed == 0 -> "${restored.restored} elementos restaurados."
                    restored.restored > 0 -> "Se restauraron ${restored.restored}; falló: ${restored.firstError}"
                    else -> restored.firstError ?: "No se pudo restaurar."
                }
                _state.update { it.copy(notice = message) }
                val files = _state.value.files
                if (files.open && !files.showTrash) loadFiles(files.path)
            }.onFailure { t ->
                _state.update { it.copy(notice = t.message ?: "No se pudo deshacer.") }
            }
        }
    }

    // ------------------------------------------------------------------
    // Papelera de Archivos
    // ------------------------------------------------------------------

    fun openTrash() {
        if (!_state.value.files.open) return
        fileJob?.cancel()
        fileJob = null
        undoJob?.cancel()
        undoJob = null
        _state.update {
            it.copy(
                files = it.files.copy(
                    showTrash = true,
                    selection = emptySet(),
                    createDialog = null,
                    renameTarget = null,
                    deleteTargets = emptyList(),
                    sensitiveConfirm = null,
                    undo = null,
                    trash = TrashUi(loading = true),
                ),
            )
        }
        loadTrash()
    }

    fun closeTrash() {
        val files = _state.value.files
        if (!files.showTrash) return
        _state.update { it.copy(files = it.files.copy(showTrash = false, trash = TrashUi())) }
        if (_state.value.files.open) loadFiles(files.path)
    }

    private fun loadTrash() {
        filesLoadJob?.cancel()
        _state.update { it.copy(files = it.files.copy(trash = it.files.trash.copy(loading = true, error = null))) }
        filesLoadJob = viewModelScope.launch {
            val result = try {
                Result.success(withContext(Dispatchers.IO) { fileSystem.listTrash() })
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Result.failure(t)
            }
            _state.update { st ->
                if (!st.files.showTrash) return@update st
                result.fold(
                    onSuccess = { entries ->
                        st.copy(
                            files = st.files.copy(
                                trash = st.files.trash.copy(entries = entries, loading = false, error = null),
                            ),
                        )
                    },
                    onFailure = { t ->
                        st.copy(
                            files = st.files.copy(
                                trash = st.files.trash.copy(
                                    entries = emptyList(),
                                    loading = false,
                                    error = t.message ?: "No se pudo leer la papelera.",
                                ),
                            ),
                        )
                    },
                )
            }
        }
    }

    fun restoreTrashEntry(entry: TrashEntry) {
        if (!_state.value.files.showTrash) return
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { fileSystem.restoreFromTrash(entry.id) }
            }
            result.onSuccess {
                _state.update { it.copy(notice = "«${entry.name}» restaurado.") }
                if (_state.value.files.showTrash) loadTrash()
            }.onFailure { t ->
                _state.update { it.copy(notice = t.message ?: "No se pudo restaurar «${entry.name}».") }
            }
        }
    }

    fun filesRequestEmptyTrash() {
        _state.update { it.copy(files = it.files.copy(trash = it.files.trash.copy(emptyConfirm = true))) }
    }

    fun filesDismissEmptyTrash() {
        _state.update { it.copy(files = it.files.copy(trash = it.files.trash.copy(emptyConfirm = false))) }
    }

    fun filesConfirmEmptyTrash() {
        _state.update { it.copy(files = it.files.copy(trash = it.files.trash.copy(emptyConfirm = false))) }
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { fileSystem.emptyTrash() } }
            result.onSuccess {
                _state.update { it.copy(notice = "Papelera vaciada.") }
                if (_state.value.files.showTrash) loadTrash()
            }.onFailure { t ->
                _state.update { it.copy(notice = t.message ?: "No se pudo vaciar la papelera.") }
            }
        }
    }

    /** Tap on a regular file: open it with another app through ACTION_VIEW. */
    fun filesOpenWith(entry: GuestEntry) {
        if (!BuildConfig.NIGHTLY) return
        if (entry.isDirectory) {
            _state.update { it.copy(notice = "Las carpetas se comparten como ZIP; no se pueden abrir con otra app.") }
            return
        }
        if (entry.isBroken) {
            _state.update { it.copy(notice = "El enlace «${entry.name}» está roto.") }
            return
        }
        if (!entry.isFile) {
            _state.update { it.copy(notice = "«${entry.name}» no es un archivo normal.") }
            return
        }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { fileSystem.resolveForShare(entry.guestPath) }
            }
            result.onSuccess { item ->
                if (!_state.value.files.open || _state.value.files.showTrash) return@onSuccess
                if (item.isDirectory) {
                    _state.update { it.copy(notice = "Las carpetas no se pueden abrir con otra app.") }
                    return@onSuccess
                }
                _state.update {
                    it.copy(
                        files = it.files.copy(
                            intentRequest = FileIntentRequest(
                                action = FileIntentAction.VIEW,
                                files = listOf(ShareFile(item.hostFile.absolutePath, item.name)),
                                mimeType = mimeForName(item.name),
                                chooserTitle = "Abrir con",
                            ),
                        ),
                    )
                }
            }.onFailure { t ->
                _state.update { it.copy(notice = t.message ?: "No se pudo abrir «${entry.name}».") }
            }
        }
    }

    fun consumeFileIntent() {
        _state.update { it.copy(files = it.files.copy(intentRequest = null)) }
    }

    /**
     * Shares files as-is, or zips the whole selection when it contains folders
     * (Android's share sheet cannot send directories).
     */
    fun filesShare(entries: List<GuestEntry>) {
        startFileAction(entries, SensitiveActionKind.SHARE, confirmedSensitive = false)
    }

    /**
     * "Guardar en el teléfono": single file -> SAF document, single folder ->
     * SAF tree copy, several items -> ZIP document.
     */
    fun filesSaveToPhone(entries: List<GuestEntry>) {
        startFileAction(entries, SensitiveActionKind.SAVE, confirmedSensitive = false)
    }

    /** User accepted sharing/saving despite sensitive-looking files. */
    fun confirmSensitiveAction() {
        val confirm = _state.value.files.sensitiveConfirm ?: return
        _state.update { it.copy(files = it.files.copy(sensitiveConfirm = null)) }
        startFileAction(confirm.entries, confirm.kind, confirmedSensitive = true)
    }

    fun dismissSensitiveConfirm() {
        _state.update { it.copy(files = it.files.copy(sensitiveConfirm = null)) }
    }

    private fun startFileAction(
        entries: List<GuestEntry>,
        kind: SensitiveActionKind,
        confirmedSensitive: Boolean,
    ) {
        if (!BuildConfig.NIGHTLY || entries.isEmpty()) return
        if (fileJob?.isActive == true || _state.value.files.busy != null) return
        if (kind == SensitiveActionKind.SAVE) {
            val current = _state.value.files
            if (current.exportRequest != null || current.activeExport != null) return
        }
        val usable = entries.filterNot { it.isBroken }
        if (usable.isEmpty()) {
            _state.update {
                it.copy(
                    notice = if (kind == SensitiveActionKind.SHARE) {
                        "No hay archivos que compartir."
                    } else {
                        "No hay archivos que guardar."
                    },
                )
            }
            return
        }
        startFileTask {
            val items = withContext(Dispatchers.IO) { usable.map { fileSystem.resolveForShare(it.guestPath) } }
            if (!_state.value.files.open || _state.value.files.showTrash) return@startFileTask
            if (!confirmedSensitive) {
                val matches = withContext(Dispatchers.IO) { findSensitiveMatches(items) }
                if (matches.isNotEmpty()) {
                    _state.update { st ->
                        st.copy(
                            files = st.files.copy(
                                sensitiveConfirm = SensitiveConfirm(kind = kind, entries = usable, matches = matches),
                            ),
                        )
                    }
                    return@startFileTask
                }
            }
            when (kind) {
                SensitiveActionKind.SHARE -> executeShare(items)
                SensitiveActionKind.SAVE -> executeSaveToPhone(items)
            }
        }
    }

    private suspend fun executeShare(items: List<ResolvedShareItem>) {
        when (val plan = SharePlanner.plan(items.map { ShareCandidate(it.name, it.isDirectory) })) {
            null -> throw GuestFsException("No hay archivos que compartir.")
            is SharePlan.SendFiles -> {
                _state.update { st ->
                    st.copy(
                        files = st.files.copy(
                            busy = null,
                            intentRequest = FileIntentRequest(
                                action = FileIntentAction.SEND,
                                files = items.map { ShareFile(it.hostFile.absolutePath, it.name) },
                                mimeType = commonMimeForNames(items.map { it.name }),
                                chooserTitle = "Compartir con",
                            ),
                        ),
                    )
                }
            }

            is SharePlan.Zip -> {
                val zip = createZip(items, plan.zipName)
                if (!_state.value.files.open || _state.value.files.showTrash) {
                    runCatching { zip.delete() }
                    return
                }
                _state.update { st ->
                    st.copy(
                        files = st.files.copy(
                            busy = null,
                            intentRequest = FileIntentRequest(
                                action = FileIntentAction.SEND,
                                files = listOf(ShareFile(zip.absolutePath, zip.name)),
                                mimeType = "application/zip",
                                chooserTitle = "Compartir con",
                            ),
                        ),
                    )
                }
            }
        }
    }

    private suspend fun executeSaveToPhone(items: List<ResolvedShareItem>) {
        val request = when {
            items.size == 1 && items[0].isDirectory -> ExportRequest.SaveFolder(
                hostPath = items[0].hostFile.absolutePath,
                folderName = ShareCache.sanitizeFileName(items[0].name),
            )

            items.size == 1 -> ExportRequest.SaveFile(
                hostPath = items[0].hostFile.absolutePath,
                suggestedName = ShareCache.sanitizeFileName(items[0].name),
                mimeType = mimeForName(items[0].name),
            )

            else -> {
                val zip = createZip(items, ShareCache.suggestZipName(items.map { it.name }))
                ExportRequest.SaveZip(zipPath = zip.absolutePath, suggestedName = zip.name)
            }
        }
        if (!_state.value.files.open || _state.value.files.showTrash) {
            if (request is ExportRequest.SaveZip) runCatching { File(request.zipPath).delete() }
            return
        }
        _state.update { st -> st.copy(files = st.files.copy(busy = null, exportRequest = request)) }
    }

    /** Looks for credential-like paths in the selection and inside selected folders. */
    private fun findSensitiveMatches(items: List<ResolvedShareItem>): List<String> {
        val found = LinkedHashSet<String>()
        for (item in items) {
            val resolvedGuest = runCatching { fileSystem.resolve(item.guestPath).guestPath }.getOrNull()
            if (SensitivePaths.isSensitive(item.guestPath) ||
                (resolvedGuest != null && SensitivePaths.isSensitive(resolvedGuest))
            ) {
                found.add(item.guestPath)
            }
            if (item.isDirectory) {
                found.addAll(SensitivePaths.scanFolder(item.hostFile, item.guestPath, maxMatches = MAX_SENSITIVE_REPORTED))
            }
            if (found.size >= MAX_SENSITIVE_REPORTED) break
        }
        return found.take(MAX_SENSITIVE_REPORTED)
    }

    fun onFileExportLaunched() {
        _state.update { st ->
            val request = st.files.exportRequest ?: return@update st
            st.copy(files = st.files.copy(exportRequest = null, activeExport = request))
        }
    }

    fun cancelFileExport() {
        _state.update {
            it.copy(files = it.files.copy(exportRequest = null, activeExport = null, busy = null))
        }
    }

    /** Result of ACTION_CREATE_DOCUMENT / ACTION_OPEN_DOCUMENT_TREE: copies the pending export. */
    fun completeFileExport(uri: Uri) {
        if (!BuildConfig.NIGHTLY) return
        val request = _state.value.files.activeExport ?: return
        if (fileJob?.isActive == true) return
        _state.update {
            it.copy(
                files = it.files.copy(
                    activeExport = null,
                    busy = FileBusy(title = "Guardando en el teléfono…", detail = request.suggestedName, cancellable = false),
                ),
            )
        }
        fileJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val resolver = container.appContext.contentResolver
                    when (request) {
                        is ExportRequest.SaveFile -> SafExporter.copyFile(resolver, File(request.hostPath), uri)
                        is ExportRequest.SaveZip -> {
                            SafExporter.copyFile(resolver, File(request.zipPath), uri)
                            runCatching { File(request.zipPath).delete() }
                        }
                        is ExportRequest.SaveFolder -> SafExporter.copyFolder(resolver, File(request.hostPath), uri, request.folderName)
                    }
                }
            }
            result.onSuccess {
                _state.update {
                    it.copy(
                        files = it.files.copy(busy = null),
                        notice = if (request is ExportRequest.SaveFolder) "Carpeta guardada en el teléfono." else "Archivo guardado en el teléfono.",
                    )
                }
            }.onFailure { t ->
                _state.update {
                    it.copy(
                        files = it.files.copy(busy = null),
                        notice = t.message?.takeIf { message -> message.isNotBlank() } ?: "No se pudo guardar en el teléfono.",
                    )
                }
            }
            fileJob = null
        }
    }

    fun filesCancelBusy() {
        val busy = _state.value.files.busy ?: return
        if (!busy.cancellable) return
        fileJob?.cancel()
        fileJob = null
        _state.update {
            it.copy(files = it.files.copy(busy = null), notice = "Preparación del ZIP cancelada.")
        }
    }

    private fun startFileTask(task: suspend () -> Unit) {
        fileJob?.cancel()
        fileJob = viewModelScope.launch {
            try {
                task()
            } catch (c: CancellationException) {
                _state.update { it.copy(files = it.files.copy(busy = null)) }
                throw c
            } catch (t: Throwable) {
                _state.update { st ->
                    st.copy(
                        files = st.files.copy(busy = null),
                        notice = if (st.files.open) (t.message ?: "No se pudo completar la operación.") else st.notice,
                    )
                }
            }
        }
    }

    private suspend fun createZip(items: List<ResolvedShareItem>, zipName: String): File {
        _state.update {
            it.copy(files = it.files.copy(busy = FileBusy(title = "Preparando ZIP…", detail = zipName, cancellable = true)))
        }
        val coroutine = currentCoroutineContext()
        var lastUpdate = 0L
        return withContext(Dispatchers.IO) {
            shareCache.prepare()
            val target = shareCache.newZipFile(zipName)
            try {
                FolderZipper.zip(
                    sources = items.map { ZipSource(it.hostFile, it.name) },
                    target = target,
                    onProgress = { progress ->
                        val now = System.currentTimeMillis()
                        val finished = progress.doneFiles == 0 || progress.doneFiles == progress.totalFiles
                        if (finished || now - lastUpdate >= PROGRESS_THROTTLE_MS) {
                            lastUpdate = now
                            val fraction = when {
                                progress.totalBytes > 0L ->
                                    (progress.doneBytes.toFloat() / progress.totalBytes.toFloat()).coerceIn(0f, 1f)
                                progress.totalFiles > 0 ->
                                    (progress.doneFiles.toFloat() / progress.totalFiles.toFloat()).coerceIn(0f, 1f)
                                else -> 0f
                            }
                            _state.update { st ->
                                val busy = st.files.busy ?: return@update st
                                st.copy(
                                    files = st.files.copy(
                                        busy = busy.copy(
                                            detail = if (progress.totalFiles > 0) {
                                                "${progress.doneFiles} de ${progress.totalFiles} archivos"
                                            } else {
                                                zipName
                                            },
                                            progress = fraction,
                                        ),
                                    ),
                                )
                            }
                        }
                    },
                    isCancelled = { !coroutine.isActive },
                )
            } catch (t: Throwable) {
                runCatching { target.delete() }
                throw t
            }
            target
        }
    }

    private fun mimeForName(name: String): String =
        FileMimeTypes.forName(name) { ext -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }

    private fun commonMimeForNames(names: List<String>): String =
        FileMimeTypes.commonForNames(names) { ext -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }

    // ------------------------------------------------------------------
    // Boot service + battery guidance
    // ------------------------------------------------------------------

    fun openServiceSheet() {
        refreshBatteryStatus()
        _state.update { it.copy(showServiceSheet = true) }
    }

    fun dismissServiceSheet() {
        _state.update { it.copy(showServiceSheet = false) }
    }

    fun setBootAutostart(enabled: Boolean) {
        prefs.setBootAutostart(enabled)
        _state.update { it.copy(bootAutostart = enabled) }
        if (shouldRunService()) {
            runCatching {
                FlatwormForegroundService.start(container.appContext, FlatwormForegroundService.ACTION_START)
            }.onFailure { t ->
                _state.update { it.copy(notice = "No se pudo iniciar el servicio: ${t.message ?: t.javaClass.simpleName}") }
            }
        } else {
            FlatwormForegroundService.stop(container.appContext)
            container.serviceStatus.update(ServicePhase.STOPPED, "Arranque automático desactivado")
        }
    }

    // ------------------------------------------------------------------
    // Nightly: OpenCode V2 LAN server
    // ------------------------------------------------------------------

    fun setOpenCodeAutostart(enabled: Boolean) {
        if (!BuildConfig.NIGHTLY) return
        prefs.setOpenCodeServerAutostart(enabled)
        _state.update { it.copy(openCodeAutostart = enabled) }
        container.openCodeDaemon.onSettingChanged()
        if (enabled) {
            // Starting the FGS from the foreground UI is allowed; the manager
            // starts the holder once Wi-Fi + environment + OpenCode V2 are ready.
            runCatching {
                FlatwormForegroundService.start(container.appContext, FlatwormForegroundService.ACTION_START)
            }.onFailure { t ->
                _state.update { it.copy(notice = "No se pudo iniciar el servicio: ${t.message ?: t.javaClass.simpleName}") }
            }
        } else if (!shouldRunService()) {
            FlatwormForegroundService.stop(container.appContext)
            container.serviceStatus.update(ServicePhase.STOPPED, "Arranque automático desactivado")
        }
    }

    /** "Detener servidor": turns the opt-in off and kills the holder cleanly. */
    fun stopOpenCodeServer() {
        setOpenCodeAutostart(false)
    }

    fun generateOpenCodePair() {
        if (!BuildConfig.NIGHTLY) return
        container.openCodeDaemon.requestPairCode()
    }

    fun postNotice(message: String) {
        _state.update { it.copy(notice = message) }
    }

    fun startServiceNow() {
        runCatching {
            FlatwormForegroundService.start(container.appContext, FlatwormForegroundService.ACTION_CHECK)
        }.onFailure { t ->
            _state.update { it.copy(notice = "No se pudo iniciar el servicio: ${t.message ?: t.javaClass.simpleName}") }
        }
    }

    fun stopServiceNow() {
        FlatwormForegroundService.stop(container.appContext)
        container.serviceStatus.update(ServicePhase.STOPPED, "Servicio detenido")
    }

    fun refreshBatteryStatus() {
        val ignoring = BatteryHelper.isIgnoringBatteryOptimizations(container.appContext)
        _state.update { it.copy(batteryIgnoring = ignoring, batteryChecked = true) }
    }

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }

    companion object {
        private const val MAX_LOG_LINES = 250
        private const val PROGRESS_THROTTLE_MS = 120L
        private const val UNDO_TIMEOUT_MS = 10_000L
        private const val MAX_SENSITIVE_REPORTED = 8

        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { FlatwormViewModel(container) }
        }
    }
}
