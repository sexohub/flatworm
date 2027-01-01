package dev.flatworm.app.files

import dev.flatworm.app.util.deleteTreeNoFollow
import dev.flatworm.app.util.treeSizeBytes
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Base64
import java.util.UUID

/** Where a trashed item lives; files are moved only inside the same filesystem. */
enum class TrashDomain { INTERNAL, EXTERNAL }

data class TrashEntry(
    val id: String,
    val originalGuestPath: String,
    val name: String,
    val deletedAt: Long,
    val isDirectory: Boolean,
    val batchId: String,
    val domain: TrashDomain,
)

data class TrashRestoreResult(val restored: Int, val failed: Int, val firstError: String?)

/**
 * Simple private trash used by Archivos deletes. Each item is stored under
 * `<trashDir>/<uuid>` with a sidecar `<uuid>.meta` (base64 values so arbitrary
 * Linux names survive). Moves are plain renames on the same filesystem; a
 * failure leaves the original untouched. Purged automatically by age/size.
 */
class TrashStore(
    private val internalDir: File,
    private val externalDir: File,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    fun moveToTrash(
        source: File,
        domain: TrashDomain,
        originalGuestPath: String,
        name: String,
        isDirectory: Boolean,
        batchId: String,
    ): TrashEntry {
        val dir = dirFor(domain)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("No se pudo crear la papelera.")
        val id = UUID.randomUUID().toString()
        val data = File(dir, id)
        Files.move(source.toPath(), data.toPath())
        val entry = TrashEntry(id, originalGuestPath, name, now(), isDirectory, batchId, domain)
        try {
            writeMeta(dir, entry)
        } catch (t: Throwable) {
            runCatching { Files.move(data.toPath(), source.toPath()) }
            throw t
        }
        return entry
    }

    fun entries(): List<TrashEntry> {
        val result = ArrayList<TrashEntry>()
        for (domain in TrashDomain.values()) {
            val dir = dirFor(domain)
            val files = dir.listFiles() ?: continue
            for (meta in files) {
                if (!meta.isFile || !meta.name.endsWith(META_SUFFIX)) continue
                val id = meta.name.removeSuffix(META_SUFFIX)
                val data = File(dir, id)
                if (!Files.exists(data.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    runCatching { meta.delete() }
                    continue
                }
                val entry = readMeta(meta, id, domain) ?: continue
                result.add(entry)
            }
        }
        return result.sortedWith(compareByDescending<TrashEntry> { it.deletedAt }.thenBy { it.id })
    }

    fun dataFile(entry: TrashEntry): File = File(dirFor(entry.domain), entry.id)

    /** Moves the item back to [destination]; fails if the destination exists or item is gone. */
    fun restore(entry: TrashEntry, destination: File) {
        val dir = dirFor(entry.domain)
        val data = File(dir, entry.id)
        if (!Files.exists(data.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("El elemento ya no está en la papelera.")
        }
        if (Files.exists(destination.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw FileAlreadyExistsException(destination.absolutePath)
        }
        Files.move(data.toPath(), destination.toPath())
        runCatching { metaFile(dir, entry.id).delete() }
    }

    fun delete(entry: TrashEntry) {
        val dir = dirFor(entry.domain)
        deleteTreeNoFollow(File(dir, entry.id).toPath())
        runCatching { metaFile(dir, entry.id).delete() }
    }

    fun empty() {
        for (entry in entries()) delete(entry)
        // Clean orphans left by an interrupted move/metadata write.
        for (domain in TrashDomain.values()) {
            val dir = dirFor(domain)
            dir.listFiles()?.forEach { child ->
                runCatching { deleteTreeNoFollow(child.toPath()) }
            }
        }
    }

    /** Deletes entries older than [maxAgeMs], then oldest until total <= [maxTotalBytes]. */
    fun prune(maxAgeMs: Long = DEFAULT_MAX_AGE_MS, maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES): Int {
        val all = entries()
        val current = now()
        var removed = 0
        val alive = ArrayList<TrashEntry>()
        for (entry in all.sortedBy { it.deletedAt }) {
            if (current - entry.deletedAt > maxAgeMs) {
                delete(entry)
                removed++
            } else {
                alive.add(entry)
            }
        }
        if (alive.isEmpty()) return removed
        val sizes = HashMap<String, Long>()
        var total = 0L
        for (entry in alive) {
            val size = entrySize(dataFile(entry))
            sizes[entry.id] = size
            total += size
        }
        for (entry in alive.sortedBy { it.deletedAt }) {
            if (total <= maxTotalBytes) break
            val size = sizes[entry.id] ?: 0L
            delete(entry)
            removed++
            total -= size
        }
        return removed
    }

    private fun entrySize(file: File): Long =
        if (Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            treeSizeBytes(file.toPath())
        } else {
            runCatching { file.length() }.getOrDefault(0L)
        }

    private fun dirFor(domain: TrashDomain): File = when (domain) {
        TrashDomain.INTERNAL -> internalDir
        TrashDomain.EXTERNAL -> externalDir
    }

    private fun metaFile(dir: File, id: String): File = File(dir, "$id$META_SUFFIX")

    private fun writeMeta(dir: File, entry: TrashEntry) {
        val lines = listOf(
            "id" to entry.id,
            "path" to entry.originalGuestPath,
            "name" to entry.name,
            "deletedAt" to entry.deletedAt.toString(),
            "isDirectory" to entry.isDirectory.toString(),
            "batchId" to entry.batchId,
        )
        val text = lines.joinToString("\n") { (key, value) -> "$key=${b64(value)}" }
        metaFile(dir, entry.id).writeText(text)
    }

    private fun readMeta(meta: File, id: String, domain: TrashDomain): TrashEntry? {
        val values = HashMap<String, String>()
        val text = runCatching { meta.readText() }.getOrNull() ?: return null
        for (line in text.lineSequence()) {
            val index = line.indexOf('=')
            if (index <= 0) continue
            val key = line.substring(0, index)
            val decoded = runCatching { unb64(line.substring(index + 1)) }.getOrNull() ?: return null
            values[key] = decoded
        }
        if (values["id"] != id) return null
        val originalPath = values["path"] ?: return null
        val name = values["name"] ?: return null
        val deletedAt = values["deletedAt"]?.toLongOrNull() ?: return null
        val isDirectory = values["isDirectory"]?.toBooleanStrictOrNull() ?: return null
        val batchId = values["batchId"] ?: return null
        return TrashEntry(id, originalPath, name, deletedAt, isDirectory, batchId, domain)
    }

    private fun b64(value: String): String =
        Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun unb64(value: String): String =
        String(Base64.getDecoder().decode(value), Charsets.UTF_8)

    companion object {
        const val META_SUFFIX = ".meta"
        const val DEFAULT_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
        const val DEFAULT_MAX_TOTAL_BYTES = 500L * 1024L * 1024L
    }
}
