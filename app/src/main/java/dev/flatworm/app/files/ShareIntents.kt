package dev.flatworm.app.files

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Android glue for handing guest files to other apps. Files are exposed as
 * short-lived, read-only `content://` URIs through [FileProvider]; nothing is
 * copied for plain files. The authority is derived from the package name so
 * the stable and nightly installs never collide.
 */
object ShareIntents {

    fun authority(context: Context): String = context.packageName + ".files"

    fun uriFor(context: Context, hostPath: String): Uri =
        FileProvider.getUriForFile(context, authority(context), File(hostPath))

    fun buildSendIntent(context: Context, request: FileIntentRequest): Intent {
        require(request.files.isNotEmpty()) { "No hay archivos que compartir." }
        val uris = request.files.map { uriFor(context, it.hostPath) }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = request.mimeType
                putExtra(Intent.EXTRA_STREAM, uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = request.mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
        }
        intent.clipData = ClipData.newUri(context.contentResolver, "archivos", uris.first()).apply {
            for (uri in uris.drop(1)) addItem(ClipData.Item(uri))
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return intent
    }

    fun buildViewIntent(context: Context, request: FileIntentRequest): Intent {
        val file = request.files.first()
        val uri = uriFor(context, file.hostPath)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, request.mimeType)
            clipData = ClipData.newUri(context.contentResolver, file.displayName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Shows the system chooser (or "Abrir con") for [request]. Throws if there is no target. */
    fun launch(context: Context, request: FileIntentRequest) {
        val target = when (request.action) {
            FileIntentAction.SEND -> buildSendIntent(context, request)
            FileIntentAction.VIEW -> buildViewIntent(context, request)
        }
        val chooser = Intent.createChooser(target, request.chooserTitle).apply {
            clipData = target.clipData
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    /**
     * Intent for the SAF picker. [ExportRequest.SaveFile] and [ExportRequest.SaveZip]
     * use ACTION_CREATE_DOCUMENT; [ExportRequest.SaveFolder] uses ACTION_OPEN_DOCUMENT_TREE
     * so the folder is copied as a real directory the user chooses.
     */
    fun buildExportIntent(request: ExportRequest): Intent = when (request) {
        is ExportRequest.SaveFile -> Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = request.mimeType
            putExtra(Intent.EXTRA_TITLE, request.suggestedName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }

        is ExportRequest.SaveZip -> Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, request.suggestedName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }

        is ExportRequest.SaveFolder -> Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
    }
}
