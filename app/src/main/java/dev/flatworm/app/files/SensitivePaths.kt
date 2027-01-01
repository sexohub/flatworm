package dev.flatworm.app.files

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * Heuristics for files that commonly hold credentials or private keys. Used
 * only to ask for an explicit confirmation before sharing/exporting them from
 * Archivos; it never blocks the user and never inspects file contents.
 */
object SensitivePaths {
    private val SENSITIVE_DIRS = setOf(
        ".ssh",
        ".gnupg",
        ".aws",
        ".azure",
        ".kube",
        ".docker",
        ".password-store",
    )

    private val SENSITIVE_FILES = setOf(
        ".netrc",
        ".git-credentials",
        ".npmrc",
        ".pypirc",
        "auth.json",
        "credentials.json",
        "service.json",
        "client_secret.json",
        "token.json",
    )

    private val SENSITIVE_COMPOUND = listOf(
        listOf(".config", "opencode"),
        listOf(".local", "share", "opencode"),
        listOf(".config", "gcloud"),
        listOf(".local", "share", "keyrings"),
    )

    private val SENSITIVE_EXTENSIONS = setOf(
        "pem", "key", "p12", "pfx", "jks", "keystore", "ppk", "kdbx",
    )

    private val SAFE_ENV_SUFFIXES = listOf(".example", ".sample", ".template")

    /** True when [path] (guest or relative, `/`-separated) looks like a credential/key. */
    fun isSensitive(path: String): Boolean {
        val parts = path.split('/').filter { it.isNotEmpty() }.map { it.lowercase() }
        if (parts.isEmpty()) return false
        if (parts.any { it in SENSITIVE_DIRS }) return true
        if (SENSITIVE_COMPOUND.any { seq -> containsSequence(parts, seq) }) return true

        val name = parts.last()
        if (name in SENSITIVE_FILES) return true
        if (name == ".env") return true
        if (name.startsWith(".env.") && SAFE_ENV_SUFFIXES.none { name.endsWith(it) }) return true
        if (name.endsWith(".pub")) return false
        if (name.startsWith("id_rsa") || name.startsWith("id_ed25519") ||
            name.startsWith("id_ecdsa") || name.startsWith("id_dsa") ||
            name.startsWith("client_secret")
        ) {
            return true
        }
        val extension = name.substringAfterLast('.', "")
        return extension in SENSITIVE_EXTENSIONS
    }

    /**
     * Walks [root] without following symlinks (same policy as FolderZipper)
     * and returns up to [maxMatches] sensitive paths prefixed with
     * [guestPrefix]. Visits at most [maxVisited] entries so huge folders stay
     * fast; this is only for the confirmation dialog, not a security boundary.
     */
    fun scanFolder(
        root: File,
        guestPrefix: String,
        maxMatches: Int = 8,
        maxVisited: Int = 5000,
    ): List<String> {
        if (!root.isDirectory || maxMatches <= 0) return emptyList()
        val prefix = guestPrefix.trimEnd('/')
        val matches = ArrayList<String>()
        var visited = 0
        val pending = ArrayDeque<Pair<File, String>>()
        pending.addLast(root to "")
        while (pending.isNotEmpty() && matches.size < maxMatches && visited < maxVisited) {
            val (dir, relativeDir) = pending.removeFirst()
            val children = dir.listFiles()?.sortedBy { it.name } ?: continue
            for (child in children) {
                if (matches.size >= maxMatches || visited >= maxVisited) break
                visited++
                val attrs = runCatching {
                    Files.readAttributes(
                        child.toPath(),
                        BasicFileAttributes::class.java,
                        LinkOption.NOFOLLOW_LINKS,
                    )
                }.getOrNull() ?: continue
                val relative = if (relativeDir.isEmpty()) child.name else "$relativeDir/${child.name}"
                if (attrs.isDirectory) {
                    if (isSensitive(relative)) {
                        matches.add("$prefix/$relative")
                    } else {
                        pending.addLast(child to relative)
                    }
                } else if (attrs.isRegularFile) {
                    if (isSensitive(relative)) {
                        matches.add("$prefix/$relative")
                    }
                }
                // Symlinks and special files are skipped, matching the ZIP/SAF copy policy.
            }
        }
        return matches
    }

    private fun containsSequence(parts: List<String>, sequence: List<String>): Boolean {
        if (sequence.size > parts.size) return false
        for (start in 0..(parts.size - sequence.size)) {
            var ok = true
            for (offset in sequence.indices) {
                if (parts[start + offset] != sequence[offset]) {
                    ok = false
                    break
                }
            }
            if (ok) return true
        }
        return false
    }
}
