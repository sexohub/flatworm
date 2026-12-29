package dev.flatworm.app.files

import java.io.File

/** A host file exposed to another Android app through a temporary content URI. */
data class ShareFile(val hostPath: String, val displayName: String)

enum class FileIntentAction { SEND, VIEW }

/** State-driven request so the UI layer can launch the system chooser/SAF picker. */
data class FileIntentRequest(
    val action: FileIntentAction,
    val files: List<ShareFile>,
    val mimeType: String,
    val chooserTitle: String,
)

/** "Guardar en el teléfono" via the Storage Access Framework. */
sealed interface ExportRequest {
    val suggestedName: String

    data class SaveFile(
        val hostPath: String,
        override val suggestedName: String,
        val mimeType: String,
    ) : ExportRequest

    data class SaveZip(
        val zipPath: String,
        override val suggestedName: String,
    ) : ExportRequest

    data class SaveFolder(
        val hostPath: String,
        val folderName: String,
    ) : ExportRequest {
        override val suggestedName: String get() = folderName
    }
}

/** Pure MIME table: Android's MimeTypeMap is passed in as [lookup] when available. */
object FileMimeTypes {
    private val known: Map<String, String> = mapOf(
        "txt" to "text/plain",
        "md" to "text/markdown",
        "log" to "text/plain",
        "json" to "application/json",
        "xml" to "application/xml",
        "html" to "text/html",
        "htm" to "text/html",
        "css" to "text/css",
        "js" to "text/javascript",
        "mjs" to "text/javascript",
        "ts" to "text/plain",
        "sh" to "text/x-shellscript",
        "py" to "text/x-python",
        "kt" to "text/plain",
        "kts" to "text/plain",
        "java" to "text/plain",
        "c" to "text/plain",
        "h" to "text/plain",
        "cpp" to "text/plain",
        "csv" to "text/csv",
        "yaml" to "text/plain",
        "yml" to "text/plain",
        "toml" to "text/plain",
        "ini" to "text/plain",
        "conf" to "text/plain",
        "env" to "text/plain",
        "pdf" to "application/pdf",
        "zip" to "application/zip",
        "gz" to "application/gzip",
        "tgz" to "application/gzip",
        "tar" to "application/x-tar",
        "xz" to "application/x-xz",
        "7z" to "application/x-7z-compressed",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "bmp" to "image/bmp",
        "svg" to "image/svg+xml",
        "mp3" to "audio/mpeg",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "flac" to "audio/flac",
        "m4a" to "audio/mp4",
        "mp4" to "video/mp4",
        "webm" to "video/webm",
        "mkv" to "video/x-matroska",
        "mov" to "video/quicktime",
        "apk" to "application/vnd.android.package-archive",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    )

    fun forName(name: String, lookup: ((String) -> String?)? = null): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension.isNotEmpty()) {
            known[extension]?.let { return it }
            lookup?.invoke(extension)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return "application/octet-stream"
    }

    /** One common MIME for a multi-file share, or the wildcard type when they differ. */
    fun commonForNames(names: List<String>, lookup: ((String) -> String?)? = null): String {
        if (names.isEmpty()) return "*/*"
        val types = names.map { forName(it, lookup) }.toSet()
        return if (types.size == 1) types.first() else "*/*"
    }
}

data class ShareCandidate(val name: String, val isDirectory: Boolean)

sealed interface SharePlan {
    /** Send each file as-is through ACTION_SEND / ACTION_SEND_MULTIPLE. */
    data class SendFiles(val names: List<String>) : SharePlan

    /** Folders cannot go through the share sheet: zip the whole selection. */
    data class Zip(val names: List<String>, val zipName: String) : SharePlan
}

object SharePlanner {
    fun plan(candidates: List<ShareCandidate>): SharePlan? {
        if (candidates.isEmpty()) return null
        val names = candidates.map { it.name }
        return if (candidates.any { it.isDirectory }) {
            SharePlan.Zip(names, ShareCache.suggestZipName(names))
        } else {
            SharePlan.SendFiles(names)
        }
    }
}

/**
 * Temporary ZIPs shared with other apps live in `cacheDir/share`. They are
 * pruned by age and total size; the receiver reads the URI asynchronously, so
 * a ZIP is never deleted right after opening the chooser.
 */
class ShareCache(
    private val directory: File,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    fun prepare(): File {
        directory.mkdirs()
        prune()
        return directory
    }

    /** Unique `.zip` target inside the cache; the caller writes and cleans it up on error. */
    fun newZipFile(suggestedName: String): File {
        prepare()
        val base = sanitizeZipBase(suggestedName.removeSuffix(".zip"))
        var candidate = File(directory, "$base.zip")
        var suffix = 2
        while (candidate.exists()) {
            candidate = File(directory, "$base-$suffix.zip")
            suffix++
        }
        return candidate
    }

    fun prune(maxAgeMs: Long = DEFAULT_MAX_AGE_MS, maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES) {
        val files = directory.listFiles()?.filter { it.isFile } ?: return
        val current = now()
        val alive = ArrayList<File>()
        for (file in files.sortedBy { it.lastModified() }) {
            if (current - file.lastModified() > maxAgeMs) {
                runCatching { file.delete() }
            } else {
                alive.add(file)
            }
        }
        var total = alive.sumOf { it.length() }
        for (file in alive.sortedBy { it.lastModified() }) {
            if (total <= maxTotalBytes) break
            val size = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) total -= size
        }
    }

    companion object {
        const val DEFAULT_MAX_AGE_MS = 24L * 60L * 60L * 1000L
        const val DEFAULT_MAX_TOTAL_BYTES = 200L * 1024L * 1024L
        private val INVALID = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F\\u007F]")

        /** Safe display name for SAF documents, keeping leading dots and extension. */
        fun sanitizeFileName(raw: String): String {
            val cleaned = raw.replace(INVALID, "_").trim().take(120).trim()
            return if (cleaned.isEmpty() || cleaned.all { it == '.' }) "archivo" else cleaned
        }

        fun sanitizeZipBase(raw: String): String =
            sanitizeFileName(raw.removeSuffix(".zip")).trim('.').take(80).trim('.').ifEmpty { "archivos" }

        fun suggestZipName(names: List<String>): String {
            val base = if (names.size == 1) {
                sanitizeZipBase(names[0])
            } else {
                "flatworm-${names.size}-archivos"
            }
            return "$base.zip"
        }
    }
}
