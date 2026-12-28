package dev.flatworm.app.linux

import dev.flatworm.app.util.deleteTreeNoFollow
import dev.flatworm.app.util.sanitizeLogText
import dev.flatworm.app.util.tailLines
import dev.flatworm.app.util.writeRegularFileReplacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Owns the base rootfs lifecycle: download -> extract -> configure ->
 * base packages -> marker. It never touches agents (EnvironmentManager does).
 *
 * The marker (`filesDir/linux/install.properties`) is written only after every
 * base package landed. Setup UI treats "no marker" as "not installed", so an
 * interrupted bootstrap can never present itself as ready. On any failure or
 * cancellation the partial rootfs is removed and the next attempt starts clean.
 */
class RootfsInstaller(
    private val paths: RootfsPaths,
    private val launcher: ProotLauncher,
    private val downloader: RootfsDownloader,
) {

    fun readMarker(): InstallMarker? {
        if (!paths.markerFile.isFile || !paths.rootfsDir.isDirectory) return null
        val values = runCatching {
            paths.markerFile.readLines()
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
                }
                .toMap()
        }.getOrNull() ?: return null
        val distro = Distro.fromId(values["distro"]) ?: return null
        return InstallMarker(
            distro = distro,
            abi = values["abi"].orEmpty(),
            arch = values["arch"].orEmpty(),
            createdAt = values["createdAt"]?.toLongOrNull() ?: 0L,
        )
    }

    private fun writeMarker(marker: InstallMarker) {
        paths.markerFile.writeText(
            buildString {
                appendLine("distro=${marker.distro.id}")
                appendLine("abi=${marker.abi}")
                appendLine("arch=${marker.arch}")
                appendLine("createdAt=${marker.createdAt}")
            },
        )
    }

    /** Deletes the rootfs, marker, tmp contents and cached downloads. Projects are untouched. */
    suspend fun wipe() = withContext(Dispatchers.IO) { wipeSync() }

    private fun wipeSync() {
        runCatching { paths.markerFile.delete() }
        deleteTreeNoFollow(paths.rootfsDir)
        paths.tmpDir.listFiles()?.forEach { deleteTreeNoFollow(it) }
        paths.downloadsDir.listFiles()?.forEach { deleteTreeNoFollow(it) }
    }

    /**
     * Bootstraps [distro] for [abi]. Callers must serialize this with the
     * installer's own mutex (EnvironmentManager does it for the whole flow).
     */
    suspend fun installBase(
        distro: Distro,
        abi: DeviceAbi,
        onStep: (InstallStep) -> Unit,
        onLog: (String) -> Unit,
    ): InstallMarker {
        paths.ensureLayout()
        paths.assertProotBinaries()
        val arch = abi.archFor(distro)
            ?: throw IOException("${distro.displayName} no tiene imagen para ${abi.label}. Elige Alpine Linux.")

        try {
            // A previous broken install must never leak into this one.
            withContext(NonCancellable + Dispatchers.IO) {
                wipeSync()
                paths.ensureLayout()
            }

            val archiveName = if (distro == Distro.ALPINE) "rootfs-alpine.tar.gz" else "rootfs-debian.tar.xz"
            val archive = File(paths.downloadsDir, archiveName)

            onStep(InstallStep.Download(0f))
            val urls = when (distro) {
                Distro.ALPINE -> alpineUrls(arch)
                Distro.DEBIAN -> debianUrls(arch)
            }
            val usedUrl = downloader.download(urls, archive) { fraction ->
                onStep(InstallStep.Download(fraction))
            }
            onLog("Rootfs descargado: $usedUrl")

            onStep(InstallStep.Extract)
            // Decompressing a ~95 MB Debian rootfs takes seconds: never on Main.
            withContext(Dispatchers.IO) {
                paths.rootfsDir.mkdirs()
                TarExtractor.extract(archive, paths.rootfsDir)
                runCatching { archive.delete() }
            }

            onStep(InstallStep.Configure)
            withContext(Dispatchers.IO) { configure(distro) }
            onLog("Rootfs extraído y configurado (DNS, PATH de agentes, montajes).")

            installBasePackages(distro, onStep, onLog)

            val marker = InstallMarker(distro, abi.abi, arch, System.currentTimeMillis())
            withContext(Dispatchers.IO) {
                GuestBootstrap.ensure(paths)
                writeMarker(marker)
            }
            onLog("Paquetes base instalados. Entorno listo.")
            return marker
        } catch (c: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { runCatching { wipeSync() } }
            throw c
        } catch (t: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { runCatching { wipeSync() } }
            throw t
        }
    }

    private fun alpineUrls(arch: String): List<String> = ALPINE_MIRRORS.map { mirror ->
        "$mirror/$ALPINE_BRANCH/releases/$arch/alpine-minirootfs-$ALPINE_VERSION-$arch.tar.gz"
    }

    /**
     * Debian comes from the Linux Containers image index (same source Kai
     * Build uses). The index lists the newest build for each distro/release/
     * architecture; we pick the newest `debian;bookworm;<arch>;default` line.
     */
    private suspend fun debianUrls(arch: String): List<String> {
        val index = downloader.fetchText(LXC_INDEX_URL)
        val line = index.lineSequence()
            .filter { it.startsWith("debian;$DEBIAN_RELEASE;$arch;default;") }
            .maxByOrNull { it.split(';').getOrNull(4).orEmpty() }
            ?: throw IOException("No hay imagen Debian $DEBIAN_RELEASE para $arch en el índice de Linux Containers.")
        val path = line.split(';').getOrNull(5)?.trim()?.takeIf { it.startsWith("/images/") }
            ?: throw IOException("Línea del índice LXC con formato inesperado.")
        return listOf(LXC_BASE_URL + path.trimEnd('/') + "/rootfs.tar.xz")
    }

    /** Host-side fixes applied right after extraction, before the first proot run. */
    private fun configure(distro: Distro) {
        val rootfs = paths.rootfsDir

        // LXC/Alpine images may ship resolv.conf as a symlink into a systemd path
        // that does not exist under proot. Replace it with a regular DNS file.
        writeRegularFileReplacing(
            File(rootfs, "etc/resolv.conf"),
            "nameserver 8.8.8.8\nnameserver 1.1.1.1\nnameserver 8.8.4.4\n",
        )
        writeRegularFileReplacing(
            File(rootfs, "etc/hosts"),
            "127.0.0.1\tlocalhost\n::1\tlocalhost ip6-localhost ip6-loopback\n",
        )

        when (distro) {
            Distro.ALPINE -> {
                writeRepositories(ALPINE_MIRRORS.first())
            }

            Distro.DEBIAN -> {
                listOf(
                    "var/lib/apt/lists/partial",
                    "var/cache/apt/archives/partial",
                    "var/lib/dpkg/updates",
                    "var/lib/dpkg/info",
                    "var/lib/dpkg/alternatives",
                    "var/log",
                    "run/lock",
                    "tmp",
                ).forEach { File(rootfs, it).mkdirs() }

                // fsync on every unpacked file turns an apt install on a phone
                // into a multi-minute affair.
                File(rootfs, "etc/dpkg/dpkg.cfg.d").mkdirs()
                File(rootfs, "etc/dpkg/dpkg.cfg.d/force-unsafe-io").writeText("force-unsafe-io\n")

                // apt drops to the `_apt` user via setresuid for downloads, which
                // work profiles / cloned apps block (termux/proot#369). proot's
                // root is fake anyway, so keep apt running as root.
                File(rootfs, "etc/apt/apt.conf.d").mkdirs()
                File(rootfs, "etc/apt/apt.conf.d/99flatworm-nosandbox").writeText("APT::Sandbox::User \"root\";\n")
            }
        }

        GuestBootstrap.ensure(paths)
    }

    private fun writeRepositories(mirrorBase: String) {
        val dir = File(paths.rootfsDir, "etc/apk")
        dir.mkdirs()
        File(dir, "repositories").writeText(
            "$mirrorBase/$ALPINE_BRANCH/main\n$mirrorBase/$ALPINE_BRANCH/community\n",
        )
    }

    private suspend fun installBasePackages(
        distro: Distro,
        onStep: (InstallStep) -> Unit,
        onLog: (String) -> Unit,
    ) {
        when (distro) {
            Distro.DEBIAN -> {
                onStep(InstallStep.BasePackages("Actualizando índice apt"))
                val update = launcher.execute(
                    distro = distro,
                    script = "apt-get update -qq",
                    timeoutSeconds = 300,
                    workingDirGuest = "/",
                    extraGuestEnv = mapOf("DEBIAN_FRONTEND" to "noninteractive"),
                    loginShell = false,
                )
                if (!update.success) {
                    throw IOException("apt-get update falló: ${sanitizeLogText(update.failureDetail())}")
                }
                tailLines(update.stderr, maxLines = 4).forEach(onLog)

                onStep(InstallStep.BasePackages("Instalando paquetes base (${distro.basePackages.size})"))
                val packages = distro.basePackages.joinToString(" ")
                val install = launcher.execute(
                    distro = distro,
                    script = "export DEBIAN_FRONTEND=noninteractive; " +
                        "apt-get install -y -qq --no-install-recommends $packages",
                    timeoutSeconds = 1500,
                    workingDirGuest = "/",
                    extraGuestEnv = mapOf("DEBIAN_FRONTEND" to "noninteractive"),
                    loginShell = false,
                )
                tailLines(install.stdout, maxLines = 10).forEach(onLog)
                if (!install.success) {
                    throw IOException("apt-get install falló: ${sanitizeLogText(install.failureDetail())}")
                }
            }

            Distro.ALPINE -> {
                val packages = distro.basePackages.joinToString(" ")
                var lastFailure: ProotResult? = null
                for (mirror in ALPINE_MIRRORS) {
                    val host = mirror.substringAfter("://").substringBefore("/")
                    writeRepositories(mirror)
                    onStep(InstallStep.BasePackages("Instalando paquetes base vía $host"))
                    // --no-scripts: on real devices some apk post-install scripts
                    // fail under proot on Android (the 91 packages get installed but
                    // apk exits with "1 error" and marks the package broken, so
                    // every mirror retry fails the same way). The few steps these
                    // scripts actually do for the base system are done by hand in
                    // postConfigureAlpine() below.
                    val result = launcher.execute(
                        distro = distro,
                        script = "apk add --no-cache --no-progress --no-scripts $packages",
                        timeoutSeconds = 1200,
                        workingDirGuest = "/",
                        loginShell = false,
                    )
                    if (result.success) {
                        tailLines(result.stdout, maxLines = 4).forEach(onLog)
                        tailLines(result.stderr, maxLines = 6).forEach(onLog)
                        postConfigureAlpine(onLog)
                        return
                    }
                    lastFailure = result
                    onLog("✗ Mirror $host falló:")
                    tailLines(result.stderr, maxLines = 8).forEach(onLog)
                    tailLines(result.stdout, maxLines = 10).forEach(onLog)
                }
                throw IOException("apk add falló en todos los mirrors: ${sanitizeLogText(combinedFailure(lastFailure))}")
            }
        }
    }

    /**
     * Replacement for the apk scripts skipped with --no-scripts on Alpine:
     * refresh the CA bundle (curl/npm/git HTTPS), register /bin/bash in
     * /etc/shells (login shells) and verify bash really runs.
     */
    private suspend fun postConfigureAlpine(onLog: (String) -> Unit) {
        val script = """
            set -e
            if [ -x /usr/sbin/update-ca-certificates ]; then
              /usr/sbin/update-ca-certificates --fresh >/dev/null 2>&1 || /usr/sbin/update-ca-certificates >/dev/null 2>&1 || true
            fi
            if [ ! -s /etc/ssl/certs/ca-certificates.crt ] && [ -s /etc/ssl/cert.pem ]; then
              mkdir -p /etc/ssl/certs
              cp /etc/ssl/cert.pem /etc/ssl/certs/ca-certificates.crt
            fi
            touch /etc/shells
            grep -qx '/bin/bash' /etc/shells || printf '%s\n' '/bin/bash' >> /etc/shells
            [ -x /bin/bash ] || { echo 'bash no quedó instalado' >&2; exit 1; }
            echo FLATWORM_ALPINE_OK
        """.trimIndent()
        val result = launcher.execute(
            distro = Distro.ALPINE,
            script = script,
            timeoutSeconds = 120,
            workingDirGuest = "/",
            loginShell = false,
        )
        if (!result.success || !result.stdout.contains("FLATWORM_ALPINE_OK")) {
            tailLines(result.stderr, maxLines = 6).forEach(onLog)
            tailLines(result.stdout, maxLines = 6).forEach(onLog)
            throw IOException("La configuración posterior de Alpine falló: ${sanitizeLogText(combinedFailure(result))}")
        }
        onLog("Alpine: bash registrado en /etc/shells y certificados CA actualizados.")
    }

    /** Tail of stderr plus stdout, so a failed step never hides its real error. */
    private fun combinedFailure(result: ProotResult?, maxLines: Int = 8): String {
        if (result == null) return "error desconocido"
        val err = tailLines(result.stderr, maxLines = maxLines, maxLineLength = 220)
        val out = tailLines(result.stdout, maxLines = maxLines, maxLineLength = 220)
        val lines = (err + out).distinct()
        return lines.joinToString("\n").ifBlank { result.error ?: "código de salida ${result.exitCode}" }
    }

    companion object {
        // Alpine 3.22 is intentional: 3.23+ ships apk-tools 3, whose execveat()
        // usage proot does not support, so package installs would fail.
        const val ALPINE_VERSION = "3.22.5"
        const val ALPINE_BRANCH = "v3.22"

        val ALPINE_MIRRORS: List<String> = listOf(
            "https://dl-cdn.alpinelinux.org/alpine",
            "https://mirrors.edge.kernel.org/alpine",
            "https://ftp.halifax.rwth-aachen.de/alpine",
        )

        const val DEBIAN_RELEASE = "bookworm"
        const val LXC_INDEX_URL = "https://images.linuxcontainers.org/meta/1.0/index-user"
        const val LXC_BASE_URL = "https://images.linuxcontainers.org"
    }
}
