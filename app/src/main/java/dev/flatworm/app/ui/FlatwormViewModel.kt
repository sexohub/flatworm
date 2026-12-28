package dev.flatworm.app.ui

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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private val deviceAbi: DeviceAbi? = DeviceArch.current()

    private val _state = MutableStateFlow(FlatwormUiState())
    val state: StateFlow<FlatwormUiState> = _state.asStateFlow()

    /** Remembers the selected tab per project while the process lives. */
    private val activeTabByProject = mutableMapOf<String, String>()

    private var installJob: Job? = null
    private var agentInstallJob: Job? = null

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
        _state.update {
            it.copy(
                screen = Screen.Setup,
                environment = environment,
                activeProject = null,
                activeTabId = null,
                tabs = emptyMap(),
                environmentInfo = null,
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
            _state.update { it.copy(activeTabId = tab.id, tabs = manager.tabs.value) }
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
        _state.update { it.copy(activeTabId = tabId) }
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
        manager.setVisibleProject(null)
        _state.update {
            it.copy(
                screen = Screen.Projects,
                activeProject = null,
                activeTabId = null,
                tabs = manager.tabs.value,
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

        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { FlatwormViewModel(container) }
        }
    }
}
