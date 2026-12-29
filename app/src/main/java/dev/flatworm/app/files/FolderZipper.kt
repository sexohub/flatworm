package dev.flatworm.app.files

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One top-level item to add to a ZIP (a file or a whole folder). */
data class ZipSource(val hostFile: File, val entryName: String)

data class ZipProgress(
    val doneFiles: Int,
    val totalFiles: Int,
    val doneBytes: Long,
    val totalBytes: Long,
)

class ZipCancelledException : RuntimeException("Preparación del ZIP cancelada.")

class ZipFailureException(message: String) : RuntimeException(message)

/**
 * Pure-Java ZIP creation for sharing folders. Symlinks and special files are
 * skipped on purpose (never followed), entry names are sanitized so `..` or
 * absolute paths cannot be written, and a failed/cancelled run deletes the
 * partial target.
 */
object FolderZipper {

    fun zip(
        sources: List<ZipSource>,
        target: File,
        onProgress: (ZipProgress) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ) {
        if (sources.isEmpty()) throw ZipFailureException("No hay nada que comprimir.")

        var totalFiles = 0
        var totalBytes = 0L
        for (source in sources) {
            checkCancelled(isCancelled)
            val attrs = readAttrs(source.hostFile.toPath())
                ?: throw ZipFailureException("«${source.entryName}» ya no existe.")
            if (attrs.isDirectory) {
                walkNoFollow(source.hostFile.toPath(), isCancelled) { _, fileAttrs ->
                    if (fileAttrs.isRegularFile) {
                        totalFiles++
                        totalBytes += fileAttrs.size()
                    }
                }
            } else if (attrs.isRegularFile) {
                totalFiles++
                totalBytes += attrs.size()
            }
        }

        var doneFiles = 0
        var doneBytes = 0L
        fun report() = onProgress(ZipProgress(doneFiles, totalFiles, doneBytes, totalBytes))
        report()

        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(target))).use { zip ->
                for (source in sources) {
                    checkCancelled(isCancelled)
                    val attrs = readAttrs(source.hostFile.toPath())
                        ?: throw ZipFailureException("«${source.entryName}» ya no existe.")
                    val entryName = safeComponent(source.entryName)
                    when {
                        attrs.isDirectory -> addDirectory(zip, source.hostFile, entryName, isCancelled) { bytes ->
                            doneFiles++
                            doneBytes += bytes
                            report()
                        }

                        attrs.isRegularFile -> addFile(zip, source.hostFile, entryName, isCancelled) { bytes ->
                            doneFiles++
                            doneBytes += bytes
                            report()
                        }

                        else -> Unit
                    }
                }
            }
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
    }

    private fun addDirectory(
        zip: ZipOutputStream,
        dir: File,
        entryPath: String,
        isCancelled: () -> Boolean,
        onFileDone: (bytes: Long) -> Unit,
    ) {
        checkCancelled(isCancelled)
        zip.putNextEntry(ZipEntry("$entryPath/"))
        zip.closeEntry()
        val children = dir.listFiles()?.sortedBy { it.name }
            ?: throw ZipFailureException("No se pudo leer «${dir.name}».")
        for (child in children) {
            checkCancelled(isCancelled)
            val attrs = readAttrs(child.toPath()) ?: continue
            val childPath = "$entryPath/${safeComponent(child.name)}"
            when {
                attrs.isDirectory -> addDirectory(zip, child, childPath, isCancelled, onFileDone)
                attrs.isRegularFile -> addFile(zip, child, childPath, isCancelled, onFileDone)
                // Symlinks and special files (FIFO, sockets, devices) are skipped.
                else -> Unit
            }
        }
    }

    private fun addFile(
        zip: ZipOutputStream,
        file: File,
        entryName: String,
        isCancelled: () -> Boolean,
        onFileDone: (bytes: Long) -> Unit,
    ) {
        checkCancelled(isCancelled)
        var copied = 0L
        try {
            zip.putNextEntry(ZipEntry(entryName))
            FileInputStream(file).use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    checkCancelled(isCancelled)
                    val read = input.read(buffer)
                    if (read < 0) break
                    zip.write(buffer, 0, read)
                    copied += read
                }
            }
            zip.closeEntry()
        } catch (e: IOException) {
            throw ZipFailureException("No se pudo leer «${file.name}».")
        }
        onFileDone(copied)
    }

    private fun walkNoFollow(
        root: Path,
        isCancelled: () -> Boolean,
        visitor: (Path, BasicFileAttributes) -> Unit,
    ) {
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    checkCancelled(isCancelled)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    checkCancelled(isCancelled)
                    visitor(file, attrs)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                    FileVisitResult.CONTINUE
            },
        )
    }

    private fun readAttrs(path: Path): BasicFileAttributes? = runCatching {
        Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    }.getOrNull()

    private fun safeComponent(raw: String): String {
        val cleaned = buildString {
            for (ch in raw) {
                append(if (ch == '/' || ch == '\\' || ch.code < 0x20 || ch.code == 0x7F) '_' else ch)
            }
        }.trim()
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "archivo" else cleaned
    }

    private fun checkCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw ZipCancelledException()
    }

    private const val BUFFER_SIZE = 64 * 1024
}
