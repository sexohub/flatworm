package dev.flatworm.app.ui.files

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.flatworm.app.files.GuestEntry
import dev.flatworm.app.files.GuestPath
import dev.flatworm.app.files.TrashEntry
import dev.flatworm.app.ui.FileBusy
import dev.flatworm.app.ui.FileCreateKind
import dev.flatworm.app.ui.FileUndo
import dev.flatworm.app.ui.FilesUi
import dev.flatworm.app.ui.FlatwormUiState
import dev.flatworm.app.ui.FlatwormViewModel
import dev.flatworm.app.ui.SensitiveActionKind
import dev.flatworm.app.ui.SensitiveConfirm
import dev.flatworm.app.ui.components.FwConfirmDialog
import dev.flatworm.app.ui.components.FwTextInputDialog
import dev.flatworm.app.ui.components.MonoText
import dev.flatworm.app.ui.theme.Amber
import dev.flatworm.app.ui.theme.Border
import dev.flatworm.app.ui.theme.BorderBright
import dev.flatworm.app.ui.theme.Danger
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.Secondary
import dev.flatworm.app.ui.theme.Surface1
import dev.flatworm.app.ui.theme.Surface2
import dev.flatworm.app.util.formatBytes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nightly-only "Archivos" tab inside the terminal surface, styled like Kai
 * Build's browser: breadcrumb card, one rounded card per entry, folder/file
 * glyph, per-row menu and selection mode for sharing. Browse, share and
 * export logic lives in [FlatwormViewModel] and the pure `files` package.
 */
@Composable
fun FilesPane(state: FlatwormUiState, vm: FlatwormViewModel, modifier: Modifier = Modifier) {
    val files = state.files
    if (files.showTrash) {
        TrashPane(files = files, vm = vm, modifier = modifier)
        TrashDialogs(files, vm)
        return
    }
    val selectedEntries = remember(files.entries, files.selection) {
        files.entries.filter { it.guestPath in files.selection }
    }

    Column(modifier = modifier.fillMaxSize()) {
        FileBreadcrumbBar(
            path = files.path,
            loading = files.loading,
            onNavigate = vm::filesNavigate,
            onUp = vm::filesUp,
            onRefresh = vm::filesRefresh,
            onCreateFolder = { vm.filesRequestCreate(FileCreateKind.FOLDER) },
            onCreateFile = { vm.filesRequestCreate(FileCreateKind.FILE) },
            onOpenTrash = vm::openTrash,
        )
        files.undo?.let { undo ->
            Spacer(Modifier.height(8.dp))
            FileUndoBar(undo = undo, onUndo = vm::filesUndoDelete)
        }
        if (selectedEntries.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FileSelectionBar(
                count = selectedEntries.size,
                onClear = vm::filesClearSelection,
                onShare = { vm.filesShare(selectedEntries) },
                onSave = { vm.filesSaveToPhone(selectedEntries) },
                onDelete = { vm.filesRequestDelete(selectedEntries) },
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                files.loading && files.entries.isEmpty() -> FilesMessage(
                    text = "Leyendo ${files.path}…",
                    loading = true,
                )

                files.error != null -> FilesMessage(
                    text = files.error,
                    onRetry = vm::filesRefresh,
                )

                files.entries.isEmpty() -> FilesMessage(text = "Carpeta vacía")

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(files.entries, key = { it.guestPath }) { entry ->
                        FileCard(
                            entry = entry,
                            selected = entry.guestPath in files.selection,
                            selectionMode = files.selection.isNotEmpty(),
                            onTap = {
                                when {
                                    files.selection.isNotEmpty() -> vm.filesToggleSelection(entry)
                                    entry.isDirectory -> vm.filesNavigate(entry.guestPath)
                                    else -> vm.filesOpenWith(entry)
                                }
                            },
                            onLongPress = { vm.filesToggleSelection(entry) },
                            onShare = { vm.filesShare(listOf(entry)) },
                            onSave = { vm.filesSaveToPhone(listOf(entry)) },
                            onOpenWith = { vm.filesOpenWith(entry) },
                            onRename = { vm.filesRequestRename(entry) },
                            onDelete = { vm.filesRequestDelete(listOf(entry)) },
                        )
                    }
                }
            }
        }
    }

    FilesDialogs(state, vm)
    files.sensitiveConfirm?.let { confirm -> FileSensitiveDialog(confirm, vm) }
    files.busy?.let { busy -> FileBusyDialog(busy = busy, onCancel = vm::filesCancelBusy) }
}

@Composable
private fun FileBreadcrumbBar(
    path: String,
    loading: Boolean,
    onNavigate: (String) -> Unit,
    onUp: () -> Unit,
    onRefresh: () -> Unit,
    onCreateFolder: () -> Unit,
    onCreateFile: () -> Unit,
    onOpenTrash: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val crumbs = remember(path) { GuestPath.crumbs(path) }
    val canGoUp = path != GuestPath.ROOT
    val scroll = rememberScrollState()
    LaunchedEffect(path, scroll.maxValue) {
        if (scroll.maxValue > 0) scroll.animateScrollTo(scroll.maxValue)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Surface1,
        border = BorderStroke(1.dp, Border),
    ) {
        Row(
            modifier = Modifier.height(52.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onUp, enabled = canGoUp, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Default.KeyboardArrowUp,
                    contentDescription = "Subir un nivel",
                    tint = if (canGoUp) Ink else Muted.copy(alpha = 0.4f),
                    modifier = Modifier.size(22.dp),
                )
            }
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                crumbs.forEachIndexed { index, crumb ->
                    if (index > 0) {
                        Text("›", color = Muted, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 2.dp))
                    }
                    val isCurrent = index == crumbs.lastIndex
                    Text(
                        text = if (crumb.path == GuestPath.ROOT) "/" else crumb.label,
                        color = if (isCurrent) Ink else Secondary,
                        fontSize = 14.sp,
                        fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onNavigate(crumb.path) }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                }
            }
            IconButton(onClick = onRefresh, enabled = !loading, modifier = Modifier.size(40.dp)) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = Phosphor, strokeWidth = 2.dp)
                } else {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = "Actualizar",
                        tint = Ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = "Nuevo",
                        tint = Ink,
                        modifier = Modifier.size(22.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = Surface2,
                ) {
                    DropdownMenuItem(
                        text = { Text("Nueva carpeta", color = Ink, fontSize = 14.sp) },
                        onClick = {
                            menuOpen = false
                            onCreateFolder()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Nuevo archivo", color = Ink, fontSize = 14.sp) },
                        onClick = {
                            menuOpen = false
                            onCreateFile()
                        },
                    )
                    HorizontalDivider(color = Border)
                    DropdownMenuItem(
                        text = { Text("Papelera", color = Ink, fontSize = 14.sp) },
                        onClick = {
                            menuOpen = false
                            onOpenTrash()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FileSelectionBar(
    count: Int,
    onClear: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Surface2,
        border = BorderStroke(1.dp, BorderBright),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClear, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Quitar selección", tint = Secondary, modifier = Modifier.size(18.dp))
            }
            Text(
                text = if (count == 1) "1 seleccionado" else "$count seleccionados",
                color = Ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.padding(start = 2.dp, end = 6.dp),
            )
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SelectionAction(text = "Compartir", onClick = onShare)
                SelectionAction(text = "Guardar", onClick = onSave)
                SelectionAction(text = "Eliminar", onClick = onDelete, danger = true)
            }
        }
    }
}

@Composable
private fun SelectionAction(text: String, onClick: () -> Unit, danger: Boolean = false) {
    Text(
        text = text,
        color = if (danger) Danger else Ink,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileCard(
    entry: GuestEntry,
    selected: Boolean,
    selectionMode: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onOpenWith: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val modifiable = !GuestPath.isProtectedFromModify(entry.guestPath)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) Surface2 else Surface1)
            .border(1.dp, if (selected) Phosphor.copy(alpha = 0.55f) else Border, shape)
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            SelectionMark(selected)
            Spacer(Modifier.width(10.dp))
        }
        EntryGlyph(entry)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                color = if (entry.isBroken) Secondary else Ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            MonoText(
                text = entryMeta(entry),
                color = if (entry.isBroken) Amber else Muted,
                fontSize = 11.5.sp,
                maxLines = 1,
            )
        }
        if (!selectionMode) {
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "Opciones de ${entry.name}",
                        tint = Muted,
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = Surface2,
                ) {
                    if (entry.isFile && !entry.isBroken) {
                        DropdownMenuItem(
                            text = { Text("Abrir con", color = Ink, fontSize = 14.sp) },
                            onClick = {
                                menuOpen = false
                                onOpenWith()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Compartir", color = Ink, fontSize = 14.sp) },
                        onClick = {
                            menuOpen = false
                            onShare()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Guardar en el teléfono", color = Ink, fontSize = 14.sp) },
                        onClick = {
                            menuOpen = false
                            onSave()
                        },
                    )
                    if (modifiable) {
                        HorizontalDivider(color = Border)
                        DropdownMenuItem(
                            text = { Text("Renombrar", color = Ink, fontSize = 14.sp) },
                            onClick = {
                                menuOpen = false
                                onRename()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Eliminar", color = Danger, fontSize = 14.sp) },
                            onClick = {
                                menuOpen = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionMark(selected: Boolean) {
    val shape = RoundedCornerShape(5.dp)
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(shape)
            .background(if (selected) Phosphor else Color.Transparent)
            .border(1.dp, if (selected) Phosphor else BorderBright, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                Icons.Default.Check,
                contentDescription = null,
                tint = Color(0xFF07130B),
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
private fun EntryGlyph(entry: GuestEntry) {
    val color = when {
        entry.isBroken -> Danger
        entry.isDirectory -> Amber
        else -> Muted
    }
    FileGlyph(isDirectory = entry.isDirectory, color = color)
}

@Composable
private fun FileGlyph(isDirectory: Boolean, color: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        if (isDirectory) {
            // Folder: small tab + body, like Kai Build's yellow folders.
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.08f, h * 0.20f),
                size = Size(w * 0.38f, h * 0.22f),
                cornerRadius = CornerRadius(w * 0.07f),
            )
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.08f, h * 0.32f),
                size = Size(w * 0.84f, h * 0.50f),
                cornerRadius = CornerRadius(w * 0.11f),
            )
        } else {
            // Page with a folded corner; broken links are tinted red.
            val page = Path().apply {
                moveTo(w * 0.24f, h * 0.08f)
                lineTo(w * 0.60f, h * 0.08f)
                lineTo(w * 0.82f, h * 0.30f)
                lineTo(w * 0.82f, h * 0.92f)
                lineTo(w * 0.24f, h * 0.92f)
                close()
            }
            drawPath(page, color = color.copy(alpha = 0.30f))
            drawPath(page, color = color, style = Stroke(width = 1.6.dp.toPx(), join = StrokeJoin.Round))
            val fold = Path().apply {
                moveTo(w * 0.60f, h * 0.08f)
                lineTo(w * 0.60f, h * 0.30f)
                lineTo(w * 0.82f, h * 0.30f)
            }
            drawPath(fold, color = color, style = Stroke(width = 1.6.dp.toPx(), join = StrokeJoin.Round))
        }
    }
}

private fun entryMeta(entry: GuestEntry): String = when {
    entry.isBroken -> "Enlace roto"
    entry.isSymlink && entry.isDirectory -> "Carpeta · enlace"
    entry.isSymlink && entry.isFile -> "Enlace · ${formatBytes(entry.sizeBytes ?: 0L)}"
    entry.isDirectory -> "Carpeta"
    entry.isFile -> formatBytes(entry.sizeBytes ?: 0L)
    else -> "Archivo especial"
}

@Composable
private fun FileUndoBar(undo: FileUndo, onUndo: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Surface2,
        border = BorderStroke(1.dp, BorderBright),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (undo.count == 1) "1 elemento movido a la papelera" else "${undo.count} elementos movidos a la papelera",
                color = Secondary,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
                maxLines = 2,
            )
            Text(
                text = "Deshacer",
                color = Phosphor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onUndo)
                    .padding(horizontal = 8.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun FileSensitiveDialog(confirm: SensitiveConfirm, vm: FlatwormViewModel) {
    val shown = confirm.matches.take(4)
    val extra = confirm.matches.size - shown.size
    val list = buildString {
        shown.forEach { match ->
            append("· ")
            append(match)
            append('\n')
        }
        if (extra > 0) append("… y $extra más\n")
    }
    val isShare = confirm.kind == SensitiveActionKind.SHARE
    FwConfirmDialog(
        title = "Archivos sensibles",
        message = "La selección contiene posibles credenciales o claves:\n$list\n" +
            "Solo continúa si quieres ${if (isShare) "compartir" else "guardar"} estos datos.",
        confirmLabel = if (isShare) "Compartir igualmente" else "Guardar igualmente",
        onConfirm = vm::confirmSensitiveAction,
        onDismiss = vm::dismissSensitiveConfirm,
    )
}

@Composable
private fun TrashPane(files: FilesUi, vm: FlatwormViewModel, modifier: Modifier = Modifier) {
    val trash = files.trash
    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = Surface1,
            border = BorderStroke(1.dp, Border),
        ) {
            Row(
                modifier = Modifier.height(52.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = vm::closeTrash, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Volver a archivos",
                        tint = Ink,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Text(
                    text = "Papelera",
                    color = Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                if (trash.entries.isNotEmpty() && !trash.loading) {
                    Text(
                        text = "Vaciar",
                        color = Danger,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = vm::filesRequestEmptyTrash)
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                    )
                }
                IconButton(onClick = vm::filesRefresh, enabled = !trash.loading, modifier = Modifier.size(40.dp)) {
                    if (trash.loading) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = Phosphor, strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Actualizar papelera", tint = Ink, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                trash.loading && trash.entries.isEmpty() -> FilesMessage(text = "Leyendo la papelera…", loading = true)
                trash.error != null -> FilesMessage(text = trash.error, onRetry = vm::filesRefresh)
                trash.entries.isEmpty() -> FilesMessage(text = "La papelera está vacía")
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(trash.entries, key = { it.id }) { entry ->
                        TrashCard(entry = entry, onRestore = { vm.restoreTrashEntry(entry) })
                    }
                }
            }
        }
    }
}

@Composable
private fun TrashCard(entry: TrashEntry, onRestore: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Surface1)
            .border(1.dp, Border, shape)
            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileGlyph(isDirectory = entry.isDirectory, color = if (entry.isDirectory) Amber else Muted)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                color = Ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            MonoText(
                text = entry.originalGuestPath,
                color = Secondary,
                fontSize = 11.5.sp,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            MonoText(
                text = "${trashDate(entry.deletedAt)} · ${if (entry.isDirectory) "Carpeta" else "Archivo"}",
                color = Muted,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
        Text(
            text = "Restaurar",
            color = Phosphor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onRestore)
                .padding(horizontal = 8.dp, vertical = 7.dp),
        )
    }
}

private fun trashDate(epochMs: Long): String =
    SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault()).format(Date(epochMs))

@Composable
private fun TrashDialogs(files: FilesUi, vm: FlatwormViewModel) {
    if (files.trash.emptyConfirm) {
        val count = files.trash.entries.size
        FwConfirmDialog(
            title = "Vaciar papelera",
            message = if (count == 0) {
                "La papelera está vacía."
            } else {
                "Se borrarán definitivamente $count ${if (count == 1) "elemento" else "elementos"} de la papelera " +
                    "y no se puede deshacer."
            },
            confirmLabel = "Vaciar",
            destructive = true,
            onConfirm = vm::filesConfirmEmptyTrash,
            onDismiss = vm::filesDismissEmptyTrash,
        )
    }
}

@Composable
private fun FilesMessage(
    text: String,
    loading: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Phosphor, strokeWidth = 2.dp)
            Spacer(Modifier.height(10.dp))
        }
        Text(
            text = text,
            color = if (loading) Secondary else Muted,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
        )
        if (onRetry != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Reintentar",
                color = Phosphor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun FilesDialogs(state: FlatwormUiState, vm: FlatwormViewModel) {
    state.files.createDialog?.let { kind ->
        FwTextInputDialog(
            title = if (kind == FileCreateKind.FOLDER) "Nueva carpeta" else "Nuevo archivo",
            label = "Nombre",
            initialValue = "",
            confirmLabel = "Crear",
            validate = { GuestPath.validateName(it) },
            onConfirm = vm::filesCreate,
            onDismiss = vm::filesDismissCreate,
            hint = null,
        )
    }

    state.files.renameTarget?.let { target ->
        FwTextInputDialog(
            title = "Renombrar",
            label = "Nuevo nombre",
            initialValue = target.name,
            confirmLabel = "Renombrar",
            validate = { GuestPath.validateName(it) },
            onConfirm = vm::filesRename,
            onDismiss = vm::filesDismissRename,
            hint = null,
        )
    }

    if (state.files.deleteTargets.isNotEmpty()) {
        val targets = state.files.deleteTargets
        FwConfirmDialog(
            title = if (targets.size == 1) "Eliminar «${targets.first().name}»" else "Eliminar ${targets.size} elementos",
            message = if (targets.size == 1) {
                "Se eliminará «${targets.first().name}» de ${targets.first().guestPath} y no se puede deshacer."
            } else {
                "Se eliminarán ${targets.size} elementos de ${state.files.path} y no se puede deshacer."
            },
            confirmLabel = "Eliminar",
            destructive = true,
            onConfirm = vm::filesConfirmDelete,
            onDismiss = vm::filesDismissDelete,
        )
    }
}

@Composable
private fun FileBusyDialog(busy: FileBusy, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (busy.cancellable) onCancel() },
        containerColor = Surface1,
        shape = RoundedCornerShape(14.dp),
        title = {
            Text(
                text = busy.title,
                color = Ink,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                busy.detail?.let { detail ->
                    Text(detail, color = Secondary, fontSize = 13.sp, lineHeight = 18.sp)
                }
                val progress = busy.progress
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        color = Phosphor,
                        trackColor = Surface2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(
                        color = Phosphor,
                        trackColor = Surface2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            if (busy.cancellable) {
                TextButton(onClick = onCancel) {
                    Text("Cancelar", color = Secondary)
                }
            }
        },
    )
}
