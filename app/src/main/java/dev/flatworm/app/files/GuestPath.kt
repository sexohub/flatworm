package dev.flatworm.app.files

/**
 * Pure guest-path rules shared by the browser, the share/export pipeline and
 * the tests. Paths here are *guest* paths: `/` is the Linux rootfs, not the
 * Android filesystem. Nothing in this object touches disk.
 */
object GuestPath {
    const val ROOT = "/"
    const val HOME = "/root"
    const val PROJECTS = "/root/projects"
    const val TMP = "/tmp"
    const val MAX_NAME_LENGTH = 255

    private val VIRTUAL = listOf("/proc", "/sys", "/dev")
    private val PROTECTED = setOf(ROOT, HOME, PROJECTS, TMP, "/proc", "/sys", "/dev")

    /**
     * Lexically normalizes an absolute guest path: collapses slashes, drops
     * `.` and resolves `..` clamped at `/`. Returns null for relative paths,
     * empty input or NUL bytes.
     */
    fun normalize(raw: String): String? {
        if (raw.isEmpty() || raw[0] != '/' || raw.indexOf('\u0000') >= 0) return null
        val parts = ArrayList<String>()
        for (part in raw.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(part)
            }
        }
        return if (parts.isEmpty()) ROOT else parts.joinToString("/", prefix = "/")
    }

    /** Last path component; empty for `/`. Expects a normalized path. */
    fun nameOf(normalized: String): String =
        if (normalized == ROOT) "" else normalized.substringAfterLast('/')

    /** Parent of a normalized guest path, or null for `/`. */
    fun parent(normalized: String): String? {
        if (normalized == ROOT) return null
        val index = normalized.lastIndexOf('/')
        return if (index <= 0) ROOT else normalized.substring(0, index)
    }

    /** Joins a normalized parent with a single, already validated component. */
    fun join(parentNormalized: String, name: String): String =
        if (parentNormalized == ROOT) "/$name" else "$parentNormalized/$name"

    data class Crumb(val label: String, val path: String)

    /** Root first, then one crumb per segment (`/` › `root` › `projects`...). */
    fun crumbs(path: String): List<Crumb> {
        val normalized = normalize(path) ?: return emptyList()
        val result = ArrayList<Crumb>()
        result.add(Crumb(ROOT, ROOT))
        if (normalized == ROOT) return result
        var current = ""
        for (part in normalized.trimStart('/').split('/')) {
            current += "/$part"
            result.add(Crumb(part, current))
        }
        return result
    }

    /**
     * Validates a new file/folder/rename target. Returns a user-facing error
     * or null. Hidden names (`.env`, `.config`) are allowed; `.` and `..` are
     * not, and no component may contain a slash or control characters.
     */
    fun validateName(raw: String): String? {
        val name = raw.trim()
        if (name.isEmpty()) return "Escribe un nombre."
        if (name.length > MAX_NAME_LENGTH) return "Máximo $MAX_NAME_LENGTH caracteres."
        if (name == "." || name == "..") return "Nombre no válido."
        if (name.any { it == '/' || it == '\\' }) return "El nombre no puede contener / ni \\."
        if (name.any { it.code < 0x20 || it.code == 0x7F }) return "El nombre contiene caracteres no válidos."
        return null
    }

    /** `/proc`, `/sys` and `/dev` are proot's own virtual mounts, never real rootfs folders. */
    fun isVirtual(normalized: String): Boolean =
        VIRTUAL.any { normalized == it || normalized.startsWith("$it/") }

    fun isVirtualName(name: String): Boolean = name == "proc" || name == "sys" || name == "dev"

    /**
     * Mount points, the home folder, the top-level rootfs system entries
     * (`/etc`, `/usr`, `/bin`, …) and the project folders themselves are not
     * renamed/deleted from the file browser: projects are managed from the
     * Projects surface (which also closes their live terminal sessions) and
     * the rootfs roots are only touched from a shell.
     */
    fun isProtectedFromModify(normalized: String): Boolean {
        if (normalized in PROTECTED) return true
        val parent = parent(normalized) ?: return true
        if (parent == PROJECTS) return true
        return parent == ROOT
    }
}
