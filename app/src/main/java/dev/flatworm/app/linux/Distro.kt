package dev.flatworm.app.linux

/**
 * Rootfs flavours Flatworm can bootstrap.
 *
 * Alpine is tiny (~4 MB download) and fast, but its libc is musl: some vendor
 * agent installers ship glibc-only binaries. Debian (glibc + apt) is the
 * recommended base when coding agents are going to be installed.
 */
enum class Distro(
    val id: String,
    val displayName: String,
    val shortName: String,
    val sizeHint: String,
    val summary: String,
) {
    DEBIAN(
        id = "debian",
        displayName = "Debian 12 (bookworm)",
        shortName = "Debian",
        sizeHint = "~150 MB",
        summary = "glibc + apt. Compatible con los instaladores oficiales de agentes. Recomendado.",
    ),
    ALPINE(
        id = "alpine",
        displayName = "Alpine Linux 3.22",
        shortName = "Alpine",
        sizeHint = "~5 MB",
        summary = "musl + apk. Ultrarrápido y mínimo; ideal para shell, Git y scripts.",
    );

    /**
     * Extra proot flags this distribution needs.
     * - `--link2symlink`: Android refuses `link()` inside app storage, so any
     *   hardlink in a package must be emulated with a symlink by proot. Both
     *   distros need it: Alpine's `unzip` package hardlinks `zipinfo` to
     *   `unzip` (without the flag `apk add` fails with "1 error"), and dpkg/npm
     *   unpack plenty of hardlinks on Debian.
     * - `-L`: companion lstat size fix for the emulation (needed by apt/dpkg).
     */
    val prootArgs: List<String>
        get() = when (this) {
            DEBIAN -> listOf("--link2symlink", "-L")
            ALPINE -> listOf("--link2symlink")
        }

    /** Packages installed as part of setup, before any agent. */
    val basePackages: List<String>
        get() = when (this) {
            ALPINE -> listOf(
                "bash", "ca-certificates", "curl", "wget", "git", "python3", "py3-pip",
                "tar", "xz", "unzip", "zip", "coreutils", "findutils", "procps-ng", "jq",
                "ripgrep", "less", "nano", "ncurses-terminfo-base", "openssh-client-default",
                "nodejs", "npm", "gcompat",
            )

            DEBIAN -> listOf(
                "bash", "ca-certificates", "curl", "wget", "git", "python3", "python3-pip",
                "python3-venv", "tar", "xz-utils", "unzip", "zip", "less", "nano",
                "coreutils", "findutils", "procps", "jq", "ripgrep", "openssh-client",
            )
        }

    companion object {
        fun fromId(id: String?): Distro? = entries.firstOrNull { it.id == id }
    }
}
