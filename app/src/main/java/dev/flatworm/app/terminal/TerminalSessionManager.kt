package dev.flatworm.app.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import dev.flatworm.app.linux.Distro
import dev.flatworm.app.linux.ProotLauncher
import dev.flatworm.app.linux.RootfsPaths
import dev.flatworm.app.linux.TerminalLaunch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.util.UUID

sealed interface TerminalTabKind {
    data object Shell : TerminalTabKind
    data class Agent(val agentId: String, val agentTitle: String, val binaryPath: String) : TerminalTabKind
}

data class TerminalTabInfo(
    val id: String,
    val project: String,
    val kind: TerminalTabKind,
    val number: Int,
    val title: String,
    val exited: Boolean,
    val createdAt: Long,
)

/**
 * Owns every live terminal session, across projects, for the lifetime of the
 * app process. Application-scoped, so rotation or moving between screens never
 * creates or kills a session.
 *
 * Sessions are real PTYs backed by proot + bash (see [ProotLauncher.interactiveCommand]).
 * A project can have several tabs (a shell, an agent, another shell...).
 * Leaving a project keeps its tabs running; they are only closed when the user
 * closes them, deletes/renames the project, or after [IDLE_TIMEOUT_MS] without
 * being reopened (the reaper backstop).
 *
 * All mutating methods must be called from the main thread.
 */
class TerminalSessionManager(
    context: Context,
    private val paths: RootfsPaths,
    private val launcher: ProotLauncher,
) {
    private val appContext = context.applicationContext

    private class LiveTab(
        val id: String,
        val project: String,
        val kind: TerminalTabKind,
        val number: Int,
        val session: TerminalSession,
        val title: String,
        val createdAt: Long,
    ) {
        var exited: Boolean = false
        var view: WeakReference<TerminalView>? = null

        fun toInfo() = TerminalTabInfo(
            id = id,
            project = project,
            kind = kind,
            number = number,
            title = title,
            exited = exited,
            createdAt = createdAt,
        )
    }

    private val tabsByProject = LinkedHashMap<String, MutableList<LiveTab>>()
    private val activeByProject = mutableMapOf<String, String>()
    private val lastViewedAt = mutableMapOf<String, Long>()
    private var visibleProject: String? = null

    private val _tabs = MutableStateFlow<Map<String, List<TerminalTabInfo>>>(emptyMap())
    val tabs: StateFlow<Map<String, List<TerminalTabInfo>>> = _tabs.asStateFlow()

    fun tabsOf(project: String): List<TerminalTabInfo> = tabsByProject[project]?.map { it.toInfo() } ?: emptyList()

    fun activeTabOf(project: String): String? = activeByProject[project]

    /** Called by the ViewModel when a project terminal becomes visible (or null). */
    fun setVisibleProject(project: String?) {
        val now = System.currentTimeMillis()
        val previous = visibleProject
        // The idle clock starts when the project STOPS being visible. Without
        // this, working in a terminal for over an hour and then going back
        // would make the project instantly eligible for the reaper.
        if (previous != null && previous != project && tabsByProject.containsKey(previous)) {
            lastViewedAt[previous] = now
        }
        visibleProject = project
        if (project != null) lastViewedAt[project] = now
    }

    fun setActiveTab(project: String, tabId: String) {
        activeByProject[project] = tabId
        lastViewedAt[project] = System.currentTimeMillis()
    }

    fun sessionFor(tabId: String): TerminalSession? = findTab(tabId)?.session

    /**
     * Creates and registers a new tab. The PTY is spawned when a TerminalView
     * attaches and initializes the emulator, which happens right away because
     * the new tab becomes the active one.
     */
    fun createTab(project: String, distro: Distro, kind: TerminalTabKind): TerminalTabInfo {
        val existing = tabsByProject.getOrPut(project) { mutableListOf() }
        // Smallest positive number not used by a tab of the same kind, so labels
        // stay unique after closing a tab in the middle (e.g. Shell 1, Shell 2).
        val usedNumbers = existing.filter { it.kind == kind }.map { it.number }.toSet()
        var number = 1
        while (number in usedNumbers) number++
        val title = when (kind) {
            TerminalTabKind.Shell -> "Shell"
            is TerminalTabKind.Agent -> kind.agentTitle
        }

        val launch = when (kind) {
            TerminalTabKind.Shell -> TerminalLaunch.Shell
            is TerminalTabKind.Agent -> TerminalLaunch.Agent(kind.agentId, kind.agentTitle, kind.binaryPath)
        }
        val command = launcher.interactiveCommand(distro, project, launch)
        val shellPath = command.argv.first()
        // Termux JNI passes args straight to execvp(), so argv[0] must be included.
        val args = command.argv.toTypedArray()
        val env = command.env.map { (key, value) -> "$key=$value" }.toTypedArray()

        val id = "tab-${UUID.randomUUID()}"
        val session = TerminalSession(
            shellPath,
            paths.baseDir.absolutePath,
            args,
            env,
            TRANSCRIPT_ROWS,
            TabSessionClient(id),
        )
        val tab = LiveTab(id, project, kind, number, session, title, System.currentTimeMillis())
        existing += tab
        activeByProject[project] = id
        lastViewedAt[project] = System.currentTimeMillis()
        publish()
        return tab.toInfo()
    }

    fun write(tabId: String, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        findTab(tabId)?.session?.write(bytes, 0, bytes.size)
    }

    fun sendLine(tabId: String, line: String) {
        write(tabId, (line + "\r").toByteArray(Charsets.UTF_8))
    }

    fun attachView(tabId: String, view: TerminalView) {
        val tab = findTab(tabId) ?: return
        tab.view = WeakReference(view)
        runCatching { view.onScreenUpdated() }
    }

    fun detachView(tabId: String, view: TerminalView) {
        val tab = findTab(tabId) ?: return
        if (tab.view?.get() === view) tab.view = null
    }

    /** Closes one tab and terminates its process; picks a new active tab if needed. */
    fun closeTab(tabId: String) {
        val tab = findTab(tabId) ?: return
        val project = tab.project
        terminate(tab)
        val list = tabsByProject[project] ?: return
        list.removeAll { it.id == tabId }
        if (list.isEmpty()) {
            tabsByProject.remove(project)
            activeByProject.remove(project)
            lastViewedAt.remove(project)
        } else if (activeByProject[project] == tabId) {
            activeByProject[project] = list.last().id
        }
        publish()
    }

    /** Renaming or deleting a project invalidates every shell rooted in its folder. */
    fun closeProjectTabs(project: String) {
        val list = tabsByProject.remove(project) ?: return
        list.forEach { terminate(it) }
        activeByProject.remove(project)
        lastViewedAt.remove(project)
        if (visibleProject == project) visibleProject = null
        publish()
    }

    fun closeAllTabs() {
        tabsByProject.values.flatten().forEach { terminate(it) }
        tabsByProject.clear()
        activeByProject.clear()
        lastViewedAt.clear()
        visibleProject = null
        publish()
    }

    /**
     * Backstop reaper: closes tabs of projects nobody has reopened for an hour.
     * The project currently on screen is never reaped.
     */
    fun reapIdleSessions(now: Long = System.currentTimeMillis()) {
        val idle = tabsByProject.keys.filter { project ->
            // A project without a timestamp is treated as just viewed, never reaped at once.
            project != visibleProject && now - (lastViewedAt[project] ?: now) > IDLE_TIMEOUT_MS
        }
        if (idle.isEmpty()) return
        idle.forEach { project ->
            val list = tabsByProject.remove(project) ?: return@forEach
            list.forEach { terminate(it) }
            activeByProject.remove(project)
            lastViewedAt.remove(project)
        }
        publish()
    }

    private fun terminate(tab: LiveTab) {
        val session = tab.session
        val pid = runCatching { session.pid }.getOrDefault(-1)
        if (pid > 0) {
            // Ask the guest foreground group to hang up first; then kill proot.
            // Killing the PTY session leader makes the kernel SIGHUP the guest
            // foreground process group, and --kill-on-exit cleans up the rest.
            runCatching { Os.kill(-pid, OsConstants.SIGHUP) }
            runCatching { session.finishIfRunning() }
        }
        // pid == 0 means the TerminalView never initialized this session, so no
        // process exists. Calling finishIfRunning() here would be dangerous:
        // TerminalSession.isRunning() returns true for 0 and its Os.kill(0,
        // SIGKILL) would signal every process in our own process group.
        tab.view = null
    }

    private fun findTab(tabId: String): LiveTab? {
        tabsByProject.values.forEach { list ->
            list.firstOrNull { it.id == tabId }?.let { return it }
        }
        return null
    }

    private fun publish() {
        _tabs.value = tabsByProject.mapValues { (_, list) -> list.map { it.toInfo() } }
    }

    /** TerminalSessionClient per tab: routes repaint requests to the attached view. */
    private inner class TabSessionClient(private val tabId: String) : TerminalSessionClient {

        private fun tab(): LiveTab? = findTab(tabId)

        override fun onTextChanged(changedSession: TerminalSession) {
            tab()?.view?.get()?.onScreenUpdated()
        }

        override fun onTitleChanged(changedSession: TerminalSession) = Unit

        override fun onSessionFinished(finishedSession: TerminalSession) {
            val current = tab() ?: return
            current.exited = true
            publish()
        }

        override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
            val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            runCatching { clipboard.setPrimaryClip(ClipData.newPlainText("flatworm", text)) }
        }

        override fun onPasteTextFromClipboard(session: TerminalSession) {
            val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            val text = runCatching {
                clipboard.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString()
            }.getOrNull() ?: return
            val bytes = text.toByteArray(Charsets.UTF_8)
            session.write(bytes, 0, bytes.size)
        }

        override fun onBell(session: TerminalSession) = Unit

        override fun onColorsChanged(session: TerminalSession) {
            tab()?.view?.get()?.onScreenUpdated()
        }

        override fun onTerminalCursorStateChange(state: Boolean) = Unit

        override fun getTerminalCursorStyle(): Int? = null

        override fun logError(tag: String, message: String) {
            Log.e(tag, message)
        }

        override fun logWarn(tag: String, message: String) {
            Log.w(tag, message)
        }

        override fun logInfo(tag: String, message: String) {
            Log.i(tag, message)
        }

        override fun logDebug(tag: String, message: String) {
            Log.d(tag, message)
        }

        override fun logVerbose(tag: String, message: String) {
            Log.v(tag, message)
        }

        override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) {
            Log.e(tag, message, e)
        }

        override fun logStackTrace(tag: String, e: Exception) {
            Log.e(tag, "stacktrace", e)
        }
    }

    companion object {
        const val TRANSCRIPT_ROWS = 4000
        const val IDLE_TIMEOUT_MS = 60 * 60 * 1000L
    }
}
