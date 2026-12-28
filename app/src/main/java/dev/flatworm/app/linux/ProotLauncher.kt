package dev.flatworm.app.linux

import dev.flatworm.app.util.shQuote
import dev.flatworm.app.util.tailLines
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

data class ProotResult(
    val exitCode: Int = -1,
    val stdout: String = "",
    val stderr: String = "",
    val timedOut: Boolean = false,
    val error: String? = null,
) {
    val success: Boolean get() = error == null && !timedOut && exitCode == 0

    /** Human-readable reason for a failed run; prefers the tail of stderr. */
    fun failureDetail(maxChars: Int = 600): String {
        if (error != null) return error
        if (timedOut) return "Tiempo de espera agotado"
        val lines = tailLines(stderr.ifBlank { stdout }, maxLines = 8, maxLineLength = 200)
        val detail = lines.joinToString("\n").ifBlank { "código de salida $exitCode" }
        return if (detail.length <= maxChars) detail else detail.takeLast(maxChars)
    }
}

data class ProotCommand(
    val argv: List<String>,
    val env: Map<String, String>,
)

/** What an interactive terminal tab runs inside the project folder. */
sealed interface TerminalLaunch {
    data object Shell : TerminalLaunch
    data class Agent(val agentId: String, val title: String, val binaryPath: String) : TerminalLaunch
}

/**
 * Builds and runs the proot command line.
 *
 * Why every guest argv is wrapped in `/usr/bin/env -i ...`:
 * proot inherits its environment into the guest, but it also needs
 * PROOT_LOADER / PROOT_TMP_DIR itself. Starting the guest through `env -i`
 * gives the payload a clean, fully known environment (HOME, PATH, LANG...)
 * without leaking host variables.
 *
 * PROOT_LOADER points at `libproot-loader.so` extracted into nativeLibraryDir.
 * That loader is what lets guest ELF files live in normal app storage on
 * Android 10+ (W^X blocks execve() on app data files, not on native libs).
 */
class ProotLauncher(private val paths: RootfsPaths) {

    fun binariesReady(): Boolean =
        paths.prootFile.isFile && paths.prootFile.length() > 0 && paths.loaderFile.isFile && paths.loaderFile.length() > 0

    fun hostEnv(): Map<String, String> {
        val env = linkedMapOf(
            "PROOT_TMP_DIR" to paths.tmpDir.absolutePath,
            "PROOT_LOADER" to paths.loaderFile.absolutePath,
        )
        // 64-bit ABIs also ship a 32-bit companion loader (for 32-bit guest ELFs).
        val loader32 = File(paths.nativeLibDir, "libproot-loader32.so")
        if (loader32.isFile) env["PROOT_LOADER_32"] = loader32.absolutePath
        return env
    }

    fun baseGuestEnv(term: String): LinkedHashMap<String, String> = linkedMapOf(
        "HOME" to "/root",
        "USER" to "root",
        "LOGNAME" to "root",
        "LANG" to "C.UTF-8",
        "LC_ALL" to "C.UTF-8",
        "TERM" to term,
        "COLORTERM" to "truecolor",
        "PATH" to GUEST_PATH,
        "NPM_CONFIG_PREFIX" to "/usr/local",
    )

    /**
     * One-shot command. [loginShell] = true runs `/bin/bash -lc` (after base
     * packages exist); pre-bootstrap steps (apk) must use `/bin/sh -c` because
     * a fresh Alpine rootfs has no bash yet.
     */
    fun oneShotCommand(
        distro: Distro,
        script: String,
        workingDirGuest: String = "/root",
        extraGuestEnv: Map<String, String> = emptyMap(),
        loginShell: Boolean = true,
        term: String = "dumb",
    ): ProotCommand {
        val env = baseGuestEnv(term)
        env.putAll(extraGuestEnv)

        val argv = mutableListOf<String>()
        argv += paths.prootFile.absolutePath
        argv += distro.prootArgs
        argv += "--kill-on-exit"
        argv += "--rootfs=${paths.rootfsDir.absolutePath}"
        argv += listOf("--bind=/dev", "--bind=/proc", "--bind=/sys")
        argv += "--bind=${paths.tmpDir.absolutePath}:/tmp"
        // The ONLY user-data mount: project folders. /root stays on the rootfs.
        argv += "--bind=${paths.projectsDir.absolutePath}:/root/projects"
        argv += "-0"
        argv += listOf("-w", workingDirGuest, "/usr/bin/env", "-i")
        env.forEach { (key, value) -> argv += "$key=$value" }
        if (loginShell) {
            argv += listOf("/bin/bash", "-lc", script)
        } else {
            argv += listOf("/bin/sh", "-c", script)
        }
        return ProotCommand(argv = argv, env = hostEnv())
    }

    /**
     * Command line for an interactive PTY session (Termux TerminalSession).
     * An agent session runs the agent by its RESOLVED ABSOLUTE PATH and drops
     * into a login shell when the agent exits, so the tab stays usable.
     */
    fun interactiveCommand(distro: Distro, project: String, launch: TerminalLaunch): ProotCommand {
        val script = when (launch) {
            TerminalLaunch.Shell -> "exec /bin/bash -l"
            is TerminalLaunch.Agent -> "${shQuote(launch.binaryPath)}; exec /bin/bash -l"
        }
        return oneShotCommand(
            distro = distro,
            script = script,
            workingDirGuest = "/root/projects/$project",
            extraGuestEnv = mapOf("TERM" to "xterm-256color", "COLORTERM" to "truecolor"),
            loginShell = true,
            term = "xterm-256color",
        )
    }

    /** Runs a one-shot guest command to completion, draining stdout/stderr concurrently. */
    suspend fun execute(
        distro: Distro,
        script: String,
        timeoutSeconds: Long = 180,
        workingDirGuest: String = "/root",
        extraGuestEnv: Map<String, String> = emptyMap(),
        loginShell: Boolean = true,
        term: String = "dumb",
    ): ProotResult = withContext(Dispatchers.IO) {
        if (!binariesReady()) {
            return@withContext ProotResult(
                error = "Faltan libproot.so / libproot-loader.so en nativeLibraryDir. Reinstala la app.",
            )
        }
        val command = oneShotCommand(distro, script, workingDirGuest, extraGuestEnv, loginShell, term)
        var process: Process? = null
        try {
            val started = ProcessBuilder(command.argv)
                .directory(paths.baseDir)
                .apply {
                    environment().clear()
                    environment().putAll(command.env)
                }
                .start()
            process = started
            runCatching { started.outputStream.close() }

            val stdout = StringBuilder()
            val stderr = StringBuilder()
            coroutineScope {
                val stdoutJob = launch(Dispatchers.IO) { readCapped(started.inputStream, stdout, MAX_STDOUT) }
                val stderrJob = launch(Dispatchers.IO) { readCapped(started.errorStream, stderr, MAX_STDERR) }
                val exitCode: Int? = withTimeoutOrNull(timeoutSeconds * 1000L) {
                    while (true) {
                        if (started.waitFor(150, TimeUnit.MILLISECONDS)) break
                        currentCoroutineContext().ensureActive()
                    }
                    started.exitValue()
                }
                if (exitCode == null) {
                    started.destroyForcibly()
                    stdoutJob.cancel()
                    stderrJob.cancel()
                    ProotResult(
                        exitCode = -1,
                        stdout = stdout.toString(),
                        stderr = stderr.toString(),
                        timedOut = true,
                        error = "Tiempo de espera agotado tras ${timeoutSeconds}s",
                    )
                } else {
                    stdoutJob.join()
                    stderrJob.join()
                    ProotResult(exitCode = exitCode, stdout = stdout.toString(), stderr = stderr.toString())
                }
            }
        } catch (c: CancellationException) {
            // The caller cancelled setup: never leave a proot process behind.
            runCatching { process?.destroyForcibly() }
            throw c
        } catch (t: Throwable) {
            runCatching { process?.destroyForcibly() }
            ProotResult(error = t.message ?: t.javaClass.simpleName)
        }
    }

    /**
     * Starts a long-lived guest command (the OpenCode service holder) and
     * returns its proot [Process]. Output is drained on daemon threads so the
     * child can never block on a full pipe; callers only emit marker lines.
     */
    fun startLongRunning(
        distro: Distro,
        script: String,
        workingDirGuest: String = "/root",
        extraGuestEnv: Map<String, String> = emptyMap(),
        onLine: (String) -> Unit = {},
    ): Process {
        if (!binariesReady()) {
            throw java.io.IOException("Faltan libproot.so / libproot-loader.so en nativeLibraryDir. Reinstala la app.")
        }
        val command = oneShotCommand(
            distro = distro,
            script = script,
            workingDirGuest = workingDirGuest,
            extraGuestEnv = extraGuestEnv,
            loginShell = true,
            term = "dumb",
        )
        val process = ProcessBuilder(command.argv)
            .directory(paths.baseDir)
            .apply {
                environment().clear()
                environment().putAll(command.env)
            }
            .start()
        runCatching { process.outputStream.close() }
        drainLines(process.inputStream, "fw-holder-out", onLine)
        drainLines(process.errorStream, "fw-holder-err", onLine)
        return process
    }

    private fun drainLines(stream: InputStream, threadName: String, onLine: (String) -> Unit) {
        Thread(
            {
                runCatching {
                    stream.bufferedReader(Charsets.UTF_8).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            onLine(line)
                        }
                    }
                }
            },
            threadName,
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun readCapped(stream: InputStream, target: StringBuilder, cap: Int) {
        try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(8192)
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    if (target.length < cap) {
                        target.append(buffer, 0, minOf(read, cap - target.length))
                    }
                }
            }
        } catch (_: Exception) {
            // Stream closed under us after a timeout or cancel.
        }
    }

    companion object {
        /** Guest PATH injected into every proot run. */
        const val GUEST_PATH =
            "/root/.opencode/bin:/root/.grok/bin:/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

        private const val MAX_STDOUT = 400_000
        private const val MAX_STDERR = 120_000
    }
}
