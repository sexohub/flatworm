package dev.flatworm.app.linux

import java.io.File

/**
 * Writes the host-side guest configuration every rootfs needs, idempotently:
 *
 *  - `/etc/profile.d/10-flatworm-path.sh` keeps agent bin dirs on PATH for
 *    login shells. Vendor installers put binaries in `~/.local/bin` (Claude,
 *    Antigravity), `~/.opencode/bin` (OpenCode) or `~/.grok/bin` (Grok);
 *    `bash -l` rebuilds PATH from /etc/profile and would otherwise drop them.
 *  - `/root/.bash_profile`, `.profile` and `.bashrc` source that snippet, so
 *    PATH is right even when /etc/profile does not loop over profile.d.
 *  - `/usr/local/lib/flatworm/probe.sh` is the live-probe helper.
 *
 * All of it lives inside the rootfs, so it is written straight from the host.
 */
object GuestBootstrap {
    private const val PROFILE_ASSET = "guest/etc/profile.d/10-flatworm-path.sh"
    private const val PROBE_ASSET = "guest/usr/local/lib/flatworm/probe.sh"

    private const val MARK_BEGIN = "# >>> flatworm >>>"
    private const val MARK_END = "# <<< flatworm <<<"

    private const val SOURCE_PROFILE_D =
        "[ -r /etc/profile.d/10-flatworm-path.sh ] && . /etc/profile.d/10-flatworm-path.sh"

    fun ensure(paths: RootfsPaths) {
        val rootfs = paths.rootfsDir
        if (!rootfs.isDirectory) return

        listOf(
            "root/.local/bin",
            "root/projects",
            "usr/local/bin",
            "usr/local/lib/flatworm",
            "etc/profile.d",
            "tmp",
        ).forEach { File(rootfs, it).mkdirs() }

        copyAsset(paths, PROFILE_ASSET, File(rootfs, "etc/profile.d/10-flatworm-path.sh"), executable = false)
        copyAsset(paths, PROBE_ASSET, File(rootfs, "usr/local/lib/flatworm/probe.sh"), executable = true)

        val block = "$MARK_BEGIN\n$SOURCE_PROFILE_D\n$MARK_END\n"

        appendBlockIfMissing(File(rootfs, "root/.bashrc"), block)
        appendBlockIfMissing(File(rootfs, "root/.profile"), block)

        val bashProfile = File(rootfs, "root/.bash_profile")
        if (!bashProfile.exists()) {
            // Preserve the usual login behaviour: our PATH first, then the
            // distro's .profile and the interactive .bashrc.
            bashProfile.writeText(
                buildString {
                    appendLine("# Managed by Flatworm. Creado para conservar el PATH de agentes en shells de login.")
                    appendLine(SOURCE_PROFILE_D)
                    appendLine("[ -r \"\$HOME/.profile\" ] && . \"\$HOME/.profile\"")
                    appendLine("[ -r \"\$HOME/.bashrc\" ] && . \"\$HOME/.bashrc\"")
                },
            )
        } else {
            appendBlockIfMissing(bashProfile, block)
        }
    }

    private fun copyAsset(paths: RootfsPaths, assetPath: String, target: File, executable: Boolean) {
        val bytes = runCatching { paths.appContext.assets.open(assetPath).use { it.readBytes() } }.getOrNull() ?: return
        val current = if (target.isFile) runCatching { target.readBytes() }.getOrNull() else null
        if (current == null || !current.contentEquals(bytes)) {
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
        }
        target.setReadable(true, false)
        target.setWritable(true, true)
        target.setExecutable(executable, false)
    }

    private fun appendBlockIfMissing(file: File, block: String) {
        file.parentFile?.mkdirs()
        val current = if (file.isFile) file.readText() else ""
        if (current.contains(MARK_BEGIN)) return
        val separator = if (current.isEmpty() || current.endsWith("\n")) "" else "\n"
        file.writeText(current + separator + block)
    }
}
