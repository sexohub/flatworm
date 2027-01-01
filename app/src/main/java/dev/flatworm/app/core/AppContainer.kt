package dev.flatworm.app.core

import android.content.Context
import dev.flatworm.app.BuildConfig
import dev.flatworm.app.agents.AgentManager
import dev.flatworm.app.files.GuestFileSystem
import dev.flatworm.app.files.ShareCache
import dev.flatworm.app.linux.EnvironmentManager
import dev.flatworm.app.linux.ProotLauncher
import dev.flatworm.app.linux.RootfsDownloader
import dev.flatworm.app.linux.RootfsInstaller
import dev.flatworm.app.linux.RootfsPaths
import dev.flatworm.app.opencode.OpenCodeDaemonManager
import dev.flatworm.app.projects.ProjectStore
import dev.flatworm.app.service.ServiceStatusRepository
import dev.flatworm.app.terminal.TerminalSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Manual dependency graph, application-scoped so terminal sessions survive
 * Activity recreation (rotation) and the user moving between screens.
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val prefs = Prefs(appContext)
    val paths = RootfsPaths(appContext)
    val downloader = RootfsDownloader()
    val launcher = ProotLauncher(paths)
    val rootfsInstaller = RootfsInstaller(paths, launcher, downloader)
    val agentManager = AgentManager(paths, launcher)
    val environment = EnvironmentManager(paths, rootfsInstaller, launcher, agentManager)
    val projectStore = ProjectStore(paths)
    /** Nightly "Archivos": direct guest filesystem access + ZIP share cache. */
    val files = GuestFileSystem(paths.rootfsDir, paths.projectsDir, paths.tmpDir)
    val shareCache = ShareCache(File(appContext.cacheDir, "share"))
    val terminalManager = TerminalSessionManager(appContext, paths, launcher)
    val serviceStatus = ServiceStatusRepository(appContext)
    val openCodeDaemon = OpenCodeDaemonManager(appContext, prefs, paths, launcher, environment)

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        paths.ensureLayout()
        // Old share ZIPs don't survive forever: prune cacheDir/share off the
        // main thread (nightly Archivos only; stable never writes there).
        if (BuildConfig.NIGHTLY) {
            appScope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { shareCache.prune() }
                    files.pruneTrash()
                }
            }
        }
        // Backstop: projects nobody reopened for an hour have their shells
        // closed (each one is a proot + PTY + shell living in memory).
        appScope.launch {
            while (isActive) {
                delay(60_000)
                terminalManager.reapIdleSessions()
            }
        }
    }
}
