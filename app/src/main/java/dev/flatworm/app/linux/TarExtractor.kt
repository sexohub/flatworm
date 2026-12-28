package dev.flatworm.app.linux

import dev.flatworm.app.util.deleteTreeNoFollow
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Extracts rootfs tarballs (Alpine: `.tar.gz`, Debian LXC: `.tar.xz`).
 *
 * Two details matter on Android:
 *  - Hardlinks are copied when the kernel refuses `link()` inside app storage.
 *  - Extraction never writes through a symlink. A crafted or unusual archive
 *    could otherwise place `bin -> /usr/bin` and then write `bin/x`, which on
 *    the host would escape the rootfs. Every parent component is resolved
 *    inside [targetDir] before a file is created.
 */
object TarExtractor {

    fun extract(archive: File, targetDir: File) {
        targetDir.mkdirs()
        val root = targetDir.toPath().toAbsolutePath().normalize()
        openStream(archive).use { decompressed ->
            TarArchiveInputStream(decompressed).use { tar ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val entry = tar.nextEntry ?: break
                    val relative = sanitizeEntryName(entry.name) ?: continue

                    when {
                        entry.isDirectory -> {
                            val dir = resolveInside(root, relative, followLast = true) ?: continue
                            ensureDirectory(dir)
                        }

                        entry.isSymbolicLink -> {
                            val target = resolveInside(root, relative, followLast = false) ?: continue
                            ensureParent(target)
                            removeExisting(target)
                            val linkTarget = entry.linkName
                            if (linkTarget.isNotEmpty()) {
                                runCatching { Files.createSymbolicLink(target, Paths.get(linkTarget)) }
                            }
                        }

                        entry.isLink -> {
                            val target = resolveInside(root, relative, followLast = false) ?: continue
                            val linkRelative = sanitizeEntryName(entry.linkName)
                            val source = linkRelative?.let { resolveInside(root, it, followLast = true) }
                            ensureParent(target)
                            removeExisting(target)
                            if (source != null && Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
                                val linked = runCatching { Files.createLink(target, source) }.isSuccess
                                if (!linked) {
                                    runCatching {
                                        Files.copy(source, target)
                                        applyMode(entry, target.toFile())
                                    }
                                }
                            }
                        }

                        entry.isFile -> {
                            val target = resolveInside(root, relative, followLast = false) ?: continue
                            ensureParent(target)
                            removeExisting(target)
                            FileOutputStream(target.toFile()).use { out ->
                                while (true) {
                                    val read = tar.read(buffer)
                                    if (read < 0) break
                                    out.write(buffer, 0, read)
                                }
                            }
                            applyMode(entry, target.toFile())
                        }

                        else -> Unit // devices, fifos and other special entries are irrelevant in proot
                    }
                }
            }
        }
    }

    /** Strips `./`, leading slashes and rejects traversal. Returns null for unsafe entries. */
    internal fun sanitizeEntryName(rawName: String): String? {
        if (rawName.isEmpty() || rawName.contains('\u0000')) return null
        val parts = rawName.replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun openStream(archive: File): InputStream {
        val buffered = BufferedInputStream(FileInputStream(archive), 64 * 1024)
        return when {
            archive.name.endsWith(".tar.xz", ignoreCase = true) -> XZCompressorInputStream(buffered)
            archive.name.endsWith(".tar.gz", ignoreCase = true) ||
                archive.name.endsWith(".tgz", ignoreCase = true) -> GzipCompressorInputStream(buffered)

            else -> throw IOException("Formato de archivo no soportado: ${archive.name}")
        }
    }

    /**
     * Resolves [relative] below [root]. Every intermediate symlink is resolved
     * inside [root] (max 40 hops). When [followLast] is false the final component
     * is NOT followed, so callers can safely replace an existing symlink.
     */
    private fun resolveInside(root: Path, relative: String, followLast: Boolean): Path? {
        val parts = relative.split('/')
        val parent = resolveComponents(root, parts.dropLast(1)) ?: return null
        var target = parent.resolve(parts.last()).normalize()
        if (!target.startsWith(root)) return null
        if (followLast) {
            target = resolveSymlinkChain(root, target) ?: return null
        }
        return target
    }

    private fun resolveComponents(root: Path, parts: List<String>): Path? {
        var current = root
        for (part in parts) {
            current = resolveSymlinkChain(root, current.resolve(part).normalize()) ?: return null
        }
        return current
    }

    private fun resolveSymlinkChain(root: Path, start: Path): Path? {
        var current = start
        var hops = 0
        while (Files.isSymbolicLink(current)) {
            if (++hops > 40) return null
            val link = Files.readSymbolicLink(current)
            current = if (link.isAbsolute) {
                root.resolve(link.toString().trimStart('/'))
            } else {
                current.parent.resolve(link)
            }.normalize()
            if (!current.startsWith(root)) return null
        }
        return current
    }

    private fun ensureDirectory(dir: Path) {
        if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            removeExisting(dir)
        }
        Files.createDirectories(dir)
        val file = dir.toFile()
        file.setReadable(true, false)
        file.setWritable(true, true)
        file.setExecutable(true, false)
    }

    private fun ensureParent(target: Path) {
        val parent = target.parent ?: return
        if (!Files.isDirectory(parent)) {
            ensureDirectory(parent)
        }
    }

    private fun removeExisting(path: Path) {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) return
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
            deleteTreeNoFollow(path)
        } else {
            runCatching { Files.deleteIfExists(path) }
        }
    }

    private fun applyMode(entry: TarArchiveEntry, file: File) {
        val mode = entry.mode
        file.setReadable(true, false)
        file.setWritable(true, true)
        val executable = (mode and 0b001_001_001) != 0
        file.setExecutable(executable, false)
    }
}
