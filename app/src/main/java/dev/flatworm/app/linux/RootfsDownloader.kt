package dev.flatworm.app.linux

import dev.flatworm.app.util.sanitizeLogText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Minimal HTTP(S) downloader on top of HttpURLConnection (no extra dependency).
 * The rootfs is fetched from a list of mirrors: the first one that answers
 * with a complete body wins.
 */
class RootfsDownloader {

    suspend fun download(
        urls: List<String>,
        destination: File,
        onProgress: (Float?) -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) throw IOException("No hay URLs de descarga disponibles.")
        destination.parentFile?.mkdirs()
        val part = File(destination.parentFile, destination.name + ".part")
        var lastError: Throwable? = null

        for (url in urls) {
            currentCoroutineContext().ensureActive()
            runCatching { part.delete() }
            try {
                val connection = open(url)
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        throw IOException("HTTP $code")
                    }
                    val total = connection.contentLengthLong.takeIf { it > 0 }
                    onProgress(if (total != null) 0f else null)
                    var readTotal = 0L
                    var lastReported = -1
                    FileOutputStream(part).use { out ->
                        connection.inputStream.use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                out.write(buffer, 0, read)
                                readTotal += read
                                if (total != null) {
                                    val percent = ((readTotal * 100) / total).toInt()
                                    if (percent != lastReported) {
                                        lastReported = percent
                                        onProgress((readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                                    }
                                }
                            }
                        }
                    }
                    if (total != null && readTotal != total) {
                        throw IOException("Descarga incompleta ($readTotal de $total bytes)")
                    }
                    Files.move(part.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    onProgress(1f)
                    return@withContext url
                } finally {
                    connection.disconnect()
                }
            } catch (c: CancellationException) {
                runCatching { part.delete() }
                throw c
            } catch (t: Throwable) {
                runCatching { part.delete() }
                lastError = t
            }
        }
        throw IOException(
            "No se pudo descargar el rootfs (${sanitizeLogText(lastError?.message ?: "error desconocido")}).",
            lastError,
        )
    }

    suspend fun fetchText(url: String, timeoutMs: Int = 30_000): String = withContext(Dispatchers.IO) {
        val connection = open(url)
        connection.connectTimeout = timeoutMs
        connection.readTimeout = timeoutMs
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code al consultar $url")
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 30_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("User-Agent", "Flatworm/1.0 (Android; proot rootfs bootstrap)")
        connection.setRequestProperty("Accept", "*/*")
        return connection
    }
}
