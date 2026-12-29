package dev.flatworm.app.files

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * "Guardar en el teléfono" through SAF: copies either one file to a document
 * URI returned by ACTION_CREATE_DOCUMENT or a folder tree into a directory
 * chosen with ACTION_OPEN_DOCUMENT_TREE. No storage permissions are needed and
 * symlinks/special files are skipped (never followed), matching the resolver.
 */
object SafExporter {

    fun copyFile(resolver: ContentResolver, source: File, target: Uri) {
        if (!source.isFile) throw IOException("El archivo ya no existe.")
        val output = resolver.openOutputStream(target, "w")
            ?: throw IOException("No se pudo abrir el destino.")
        output.use { out ->
            FileInputStream(source).use { input -> input.copyTo(out) }
        }
    }

    fun copyFolder(resolver: ContentResolver, sourceDir: File, treeUri: Uri, folderName: String) {
        if (!sourceDir.isDirectory) throw IOException("La carpeta ya no existe.")
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val treeDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val created = DocumentsContract.createDocument(
            resolver,
            treeDocUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            sanitizeDocumentName(folderName),
        ) ?: throw IOException("No se pudo crear la carpeta en el destino.")
        copyInto(resolver, treeUri, sourceDir, DocumentsContract.getDocumentId(created))
    }

    private fun copyInto(resolver: ContentResolver, treeUri: Uri, dir: File, destDocId: String) {
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, destDocId)
        val children = dir.listFiles()?.sortedBy { it.name }
            ?: throw IOException("No se pudo leer «${dir.name}».")
        for (child in children) {
            val attrs = runCatching {
                Files.readAttributes(child.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            }.getOrNull() ?: continue
            when {
                attrs.isDirectory -> {
                    val created = DocumentsContract.createDocument(
                        resolver,
                        parentDocUri,
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        sanitizeDocumentName(child.name),
                    ) ?: throw IOException("No se pudo crear «${child.name}» en el destino.")
                    copyInto(resolver, treeUri, child, DocumentsContract.getDocumentId(created))
                }

                attrs.isRegularFile -> {
                    val mime = FileMimeTypes.forName(child.name) { ext ->
                        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                    }
                    val created = DocumentsContract.createDocument(
                        resolver,
                        parentDocUri,
                        mime,
                        sanitizeDocumentName(child.name),
                    ) ?: throw IOException("No se pudo crear «${child.name}» en el destino.")
                    val output = resolver.openOutputStream(created, "w")
                        ?: throw IOException("No se pudo escribir «${child.name}».")
                    output.use { out ->
                        FileInputStream(child).use { input -> input.copyTo(out) }
                    }
                }

                // Symlinks and special files are skipped.
                else -> Unit
            }
        }
    }

    private fun sanitizeDocumentName(raw: String): String = buildString {
        for (ch in raw) {
            append(if (ch == '/' || ch == '\\' || ch.code < 0x20 || ch.code == 0x7F) '_' else ch)
        }
    }.trim().ifEmpty { "archivo" }
}
