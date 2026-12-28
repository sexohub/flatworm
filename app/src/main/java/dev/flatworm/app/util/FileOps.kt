package dev.flatworm.app.util

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Deletes [target] without ever following symlinks. A project (or a rootfs)
 * can contain links pointing at the rest of the tree, and a naive recursive
 * delete that followed them would wipe far more than intended.
 */
fun deleteTreeNoFollow(target: Path) {
    if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return
    Files.walkFileTree(
        target,
        object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                runCatching { Files.deleteIfExists(file) }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                runCatching { Files.deleteIfExists(file) }
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                runCatching {
                    // Directories unpacked from a rootfs can be read-only.
                    dir.toFile().setWritable(true, true)
                    Files.deleteIfExists(dir)
                }
                return FileVisitResult.CONTINUE
            }
        },
    )
}

fun deleteTreeNoFollow(target: File) = deleteTreeNoFollow(target.toPath())

/** Sum of regular-file sizes under [root], without following symlinks. */
fun treeSizeBytes(root: Path): Long {
    if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return 0L
    var total = 0L
    runCatching {
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile) total += attrs.size()
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                    FileVisitResult.CONTINUE
            },
        )
    }
    return total
}

/**
 * Replaces whatever sits at [file] (including a dangling or absolute symlink)
 * with a plain regular file. Rootfs images often ship `/etc/resolv.conf` as a
 * symlink into a systemd path that does not exist under proot.
 */
fun writeRegularFileReplacing(file: File, content: String) {
    file.parentFile?.mkdirs()
    val path = file.toPath()
    if (Files.isSymbolicLink(path) || Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
            deleteTreeNoFollow(path)
        } else {
            runCatching { Files.deleteIfExists(path) }
        }
    }
    file.writeText(content)
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = -1
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (value >= 100) "%.0f %s".format(value, units[unit]) else "%.1f %s".format(value, units[unit])
}
