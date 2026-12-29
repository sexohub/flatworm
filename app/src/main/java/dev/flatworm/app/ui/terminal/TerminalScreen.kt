package dev.flatworm.app.ui.terminal

import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.view.TerminalView
import dev.flatworm.app.BuildConfig
import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.terminal.SpecialKey
import dev.flatworm.app.terminal.TerminalModifiers
import dev.flatworm.app.terminal.TerminalPane
import dev.flatworm.app.terminal.TerminalTabInfo
import dev.flatworm.app.terminal.TerminalTabKind
import dev.flatworm.app.terminal.TerminalViewClientImpl
import dev.flatworm.app.ui.FlatwormUiState
import dev.flatworm.app.ui.FlatwormViewModel
import dev.flatworm.app.ui.Screen
import dev.flatworm.app.ui.components.FwConfirmDialog
import dev.flatworm.app.ui.components.MonoText
import dev.flatworm.app.ui.components.StatusDot
import dev.flatworm.app.ui.files.FilesPane
import dev.flatworm.app.ui.theme.Amber
import dev.flatworm.app.ui.theme.Border
import dev.flatworm.app.ui.theme.BorderBright
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.PhosphorDim
import dev.flatworm.app.ui.theme.Secondary
import dev.flatworm.app.ui.theme.Surface1
import dev.flatworm.app.ui.theme.Surface2
import kotlinx.coroutines.delay

/**
 * State 3: full-screen terminal for one project. Clean console look:
 * single compact session bar (back, session chips, new-tab menu) like Kai
 * Build, the real PTY grid with a readable sp-based font, an extra-key row
 * and an optional line-input mode for long prompts.
 *
 * Navigation back returns to Projects and leaves every tab running. Closing a
 * tab with a live process asks first and terminates it deliberately.
 */
@Composable
fun TerminalScreen(state: FlatwormUiState, vm: FlatwormViewModel) {
    if (state.screen !is Screen.Terminal) return
    val tabs = state.activeProjectTabs
    val activeTab = state.activeTab
    val context = LocalContext.current
    val imm = remember(context) { context.getSystemService(InputMethodManager::class.java) }
    val keyboard = LocalSoftwareKeyboardController.current

    val modifiers = remember { TerminalModifiers() }
    var lineMode by rememberSaveable { mutableStateOf(false) }
    // Terminal font size in sp (converted to px inside TerminalViewClientImpl).
    var terminalFontSp by rememberSaveable { mutableIntStateOf(TerminalViewClientImpl.DEFAULT_FONT_SIZE_SP) }
    var lineText by remember(activeTab?.id) { mutableStateOf("") }
    var termView by remember { mutableStateOf<TerminalView?>(null) }
    val focusRequester = remember { FocusRequester() }

    // System back: inside Archivos it selects/goes up first; otherwise back
    // to Projects. Sessions keep running in both cases.
    BackHandler {
        if (state.files.open) vm.filesHandleBack() else vm.leaveTerminal()
    }

    // Switching tabs clears half-armed modifiers.
    LaunchedEffect(activeTab?.id) {
        modifiers.clear()
        if (lineMode) {
            delay(80)
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
    }

    // Entering/leaving line mode hands focus and the IME between the terminal
    // grid and the text field.
    LaunchedEffect(lineMode) {
        if (lineMode) {
            imm.hideSoftInputFromWindow(termView?.windowToken, 0)
            delay(80)
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        } else {
            termView?.let { view ->
                view.requestFocus()
                imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ConsoleBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        TerminalSessionBar(
            state = state,
            tabs = tabs,
            activeTabId = activeTab?.id,
            filesOpen = state.files.open,
            onBack = vm::leaveTerminal,
            onToggleFiles = vm::toggleFilesPane,
            onSelect = vm::selectTab,
            onClose = vm::requestCloseTab,
            onNewShell = { vm.newTab(null) },
            onNewAgent = { agentId -> vm.newTab(agentId) },
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(ConsoleBg),
        ) {
            if (state.files.open) {
                // Nightly-only Archivos pane. The terminal tab stays alive in
                // the application-scoped session manager while detached.
                FilesPane(
                    state = state,
                    vm = vm,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 2.dp),
                )
            } else if (activeTab != null) {
                val session = vm.sessionFor(activeTab.id)
                if (session != null) {
                    TerminalPane(
                        tabId = activeTab.id,
                        session = session,
                        modifiers = modifiers,
                        onTap = { view ->
                            if (lineMode) {
                                runCatching { focusRequester.requestFocus() }
                                keyboard?.show()
                            } else {
                                view.requestFocus()
                                imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
                            }
                        },
                        onAttach = { view ->
                            termView = view
                            vm.attachTerminalView(activeTab.id, view)
                        },
                        onDetach = { view ->
                            if (termView === view) termView = null
                            vm.detachTerminalView(activeTab.id, view)
                        },
                        modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 2.dp),
                        initialFontSizeSp = terminalFontSp,
                        onFontSizeChange = { terminalFontSp = it },
                    )
                }
                if (activeTab.exited) {
                    ExitedSessionBanner(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        onClose = { vm.requestCloseTab(activeTab.id) },
                    )
                }
            } else {
                Text(
                    text = "No hay ninguna sesión abierta. Pulsa + para crear una terminal.",
                    color = Muted,
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
            }
        }

        if (!state.files.open) {
            TerminalKeyRow(
                enabled = activeTab != null && !activeTab.exited,
                modifiers = modifiers,
                lineMode = lineMode,
                onToggleLineMode = { lineMode = !lineMode },
                onKey = { key ->
                    if (activeTab != null) vm.sendSpecialKey(activeTab.id, key, modifiers)
                },
            )

            if (lineMode) {
                LineInputBar(
                    value = lineText,
                    onValueChange = { lineText = it },
                    enabled = activeTab != null && !activeTab.exited,
                    focusRequester = focusRequester,
                    onSubmit = {
                        if (activeTab != null) {
                            vm.sendLine(activeTab.id, lineText)
                            lineText = ""
                        }
                    },
                )
            }
        }
    }

    state.closeTabTarget?.let { tabId ->
        val info = tabs.firstOrNull { it.id == tabId }
        FwConfirmDialog(
            title = "Cerrar ${info?.title ?: "pestaña"}",
            message = "Se terminará el proceso en ejecución de esta pestaña dentro de proot. " +
                "Las demás pestañas y proyectos no se tocan.",
            confirmLabel = "Cerrar pestaña",
            destructive = true,
            onConfirm = vm::confirmCloseTab,
            onDismiss = vm::dismissCloseTab,
        )
    }
}

@Composable
private fun TerminalSessionBar(
    state: FlatwormUiState,
    tabs: List<TerminalTabInfo>,
    activeTabId: String?,
    filesOpen: Boolean,
    onBack: () -> Unit,
    onToggleFiles: () -> Unit,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onNewShell: () -> Unit,
    onNewAgent: (String) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val installedAgents = AgentCatalog.all.filter { state.agents[it.id]?.installed == true }
    val listState = rememberLazyListState()
    val activeIndex = tabs.indexOfFirst { it.id == activeTabId }
    LaunchedEffect(activeIndex, tabs.size) {
        if (activeIndex >= 0) runCatching { listState.animateScrollToItem(activeIndex) }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Volver a proyectos",
                tint = Ink,
                modifier = Modifier.size(22.dp),
            )
        }
        // Nightly-only Archivos tab, fixed next to the session chips like Kai Build.
        if (BuildConfig.NIGHTLY) {
            FilesTabChip(selected = filesOpen, onClick = onToggleFiles)
            Spacer(Modifier.width(6.dp))
        }
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(tabs, key = { it.id }) { tab ->
                val sameKind = tabs.count { it.kind == tab.kind }
                val label = if (sameKind > 1) "${tab.title} ${tab.number}" else tab.title
                SessionChip(
                    tab = tab,
                    label = label,
                    selected = tab.id == activeTabId,
                    onSelect = { onSelect(tab.id) },
                    onClose = { onClose(tab.id) },
                )
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Nueva pestaña",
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
                    text = { Text("Nueva terminal (shell)", color = Ink, fontSize = 14.sp) },
                    onClick = {
                        menuOpen = false
                        onNewShell()
                    },
                )
                if (installedAgents.isNotEmpty()) {
                    HorizontalDivider(color = Border)
                    Text(
                        text = "Agentes",
                        color = Secondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    installedAgents.forEach { spec ->
                        val status = state.agents[spec.id]
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(spec.title, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    status?.version?.takeIf { it.isNotBlank() }?.let { version ->
                                        MonoText(version, color = Muted, fontSize = 10.sp, maxLines = 1)
                                    }
                                }
                            },
                            leadingIcon = { StatusDot(Phosphor, 7.dp) },
                            onClick = {
                                menuOpen = false
                                onNewAgent(spec.id)
                            },
                        )
                    }
                }
                if (installedAgents.isEmpty()) {
                    HorizontalDivider(color = Border)
                    Text(
                        text = "Instala agentes desde Proyectos → Sistema",
                        color = Muted,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FilesTabChip(selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .height(32.dp)
            .clip(shape)
            .background(if (selected) Surface2 else Color.Transparent)
            .border(1.dp, if (selected) BorderBright else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(14.dp)) {
            val w = size.width
            val h = size.height
            drawRoundRect(
                color = Amber,
                topLeft = Offset(w * 0.04f, h * 0.16f),
                size = Size(w * 0.40f, h * 0.24f),
                cornerRadius = CornerRadius(w * 0.08f),
            )
            drawRoundRect(
                color = Amber,
                topLeft = Offset(w * 0.04f, h * 0.30f),
                size = Size(w * 0.92f, h * 0.56f),
                cornerRadius = CornerRadius(w * 0.12f),
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = "Archivos",
            color = if (selected) Ink else Secondary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/** Rounded session chip: dot + label + close, in the style of Kai Build's bar. */
@Composable
private fun SessionChip(
    tab: TerminalTabInfo,
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .height(32.dp)
            .clip(shape)
            .background(if (selected) Surface2 else Color.Transparent)
            .border(1.dp, if (selected) BorderBright else Color.Transparent, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .clickable(onClick = onSelect)
                .padding(start = 10.dp, end = 2.dp)
                .height(32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(
                color = when {
                    tab.exited -> Muted.copy(alpha = 0.5f)
                    tab.kind is TerminalTabKind.Shell -> Phosphor
                    else -> PhosphorDim
                },
                size = 6.dp,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                color = if (selected) Ink else Secondary,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
            )
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = "Cerrar ${tab.title}",
                tint = if (selected) Secondary else Muted,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun ExitedSessionBanner(modifier: Modifier = Modifier, onClose: () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(10.dp),
        color = Surface2,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(Amber, 7.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Sesión finalizada; usa + para abrir otra terminal",
                color = Secondary,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Cerrar",
                color = Ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClose).padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

// Kai-Build-like key row: neutral gray keys on a near-black bar, a single
// deep-green Enter, flat fills (no outlines) and ~38dp caps.
private val KeyRowBackground = Color(0xFF151515)
private val KeyRowTopLine = Color(0xFF242424)
private val KeyBackground = Color(0xFF262626)
private val KeyBackgroundDisabled = Color(0xFF1E1E1E)
private val KeyBackgroundActive = Color(0xFF333333)
private val KeyForeground = Color(0xFFD2D2D2)
private val KeyForegroundDisabled = Color(0xFF6E6E6E)
private val KeyDividerColor = Color(0xFF2E2E2E)
private val EnterBackground = Color(0xFF184A1C)
private val EnterBackgroundDisabled = Color(0xFF1C2A1E)
private val EnterForeground = Color(0xFFF2F6F2)

private enum class ArrowDirection { LEFT, UP, DOWN, RIGHT }

@Composable
private fun TerminalKeyRow(
    enabled: Boolean,
    modifiers: TerminalModifiers,
    lineMode: Boolean,
    onToggleLineMode: () -> Unit,
    onKey: (SpecialKey) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().background(KeyRowBackground)) {
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(KeyRowTopLine))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Ranked like Kai Build: Ctrl, Esc, Tab and the four arrows first;
            // Alt trails after the second divider.
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyCap(label = "ctrl", active = modifiers.ctrl, enabled = enabled, onClick = modifiers::toggleCtrl)
                KeyCap(label = "esc", enabled = enabled, onClick = { onKey(SpecialKey.ESC) })
                KeyCap(label = "tab", enabled = enabled, onClick = { onKey(SpecialKey.TAB) })
                KeyDivider()
                ArrowKey(ArrowDirection.LEFT, "Izquierda", enabled) { onKey(SpecialKey.LEFT) }
                ArrowKey(ArrowDirection.UP, "Arriba", enabled) { onKey(SpecialKey.UP) }
                ArrowKey(ArrowDirection.DOWN, "Abajo", enabled) { onKey(SpecialKey.DOWN) }
                ArrowKey(ArrowDirection.RIGHT, "Derecha", enabled) { onKey(SpecialKey.RIGHT) }
                KeyDivider()
                KeyCap(label = "alt", active = modifiers.alt, enabled = enabled, onClick = modifiers::toggleAlt)
            }
            Spacer(Modifier.width(7.dp))
            ModeKey(active = lineMode, onClick = onToggleLineMode)
            Spacer(Modifier.width(7.dp))
            EnterKey(enabled = enabled, onClick = { onKey(SpecialKey.ENTER) })
        }
    }
}

@Composable
private fun KeyCap(
    label: String,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(9.dp)
    val background = when {
        !enabled -> KeyBackgroundDisabled
        active -> KeyBackgroundActive
        else -> KeyBackground
    }
    val foreground = when {
        !enabled -> KeyForegroundDisabled
        active -> Phosphor
        else -> KeyForeground
    }
    Box(
        modifier = Modifier
            .height(38.dp)
            .widthIn(min = 41.dp)
            .clip(shape)
            .background(background)
            .then(if (active) Modifier.border(1.dp, Phosphor.copy(alpha = 0.55f), shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = foreground,
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun KeyDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(20.dp)
            .background(KeyDividerColor),
    )
}

@Composable
private fun ArrowKey(direction: ArrowDirection, description: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .size(width = 41.dp, height = 38.dp)
            .clip(shape)
            .background(if (enabled) KeyBackground else KeyBackgroundDisabled)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        ArrowGlyph(
            direction = direction,
            color = if (enabled) KeyForeground else KeyForegroundDisabled,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Thick line arrow with a tail (Kai's arrows are ← ↑ ↓ →, not chevrons). */
@Composable
private fun ArrowGlyph(direction: ArrowDirection, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.2.dp.toPx()
        when (direction) {
            ArrowDirection.LEFT -> {
                drawLine(color, Offset(w * 0.88f, h * 0.5f), Offset(w * 0.14f, h * 0.5f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.40f, h * 0.24f), Offset(w * 0.14f, h * 0.5f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.40f, h * 0.76f), Offset(w * 0.14f, h * 0.5f), stroke, StrokeCap.Round)
            }
            ArrowDirection.RIGHT -> {
                drawLine(color, Offset(w * 0.12f, h * 0.5f), Offset(w * 0.86f, h * 0.5f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.60f, h * 0.24f), Offset(w * 0.86f, h * 0.5f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.60f, h * 0.76f), Offset(w * 0.86f, h * 0.5f), stroke, StrokeCap.Round)
            }
            ArrowDirection.UP -> {
                drawLine(color, Offset(w * 0.5f, h * 0.88f), Offset(w * 0.5f, h * 0.14f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.24f, h * 0.40f), Offset(w * 0.5f, h * 0.14f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.76f, h * 0.40f), Offset(w * 0.5f, h * 0.14f), stroke, StrokeCap.Round)
            }
            ArrowDirection.DOWN -> {
                drawLine(color, Offset(w * 0.5f, h * 0.12f), Offset(w * 0.5f, h * 0.86f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.24f, h * 0.60f), Offset(w * 0.5f, h * 0.86f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.76f, h * 0.60f), Offset(w * 0.5f, h * 0.86f), stroke, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun ModeKey(active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .size(width = 41.dp, height = 38.dp)
            .clip(shape)
            .background(if (active) KeyBackgroundActive else KeyBackground)
            .then(if (active) Modifier.border(1.dp, Phosphor.copy(alpha = 0.55f), shape) else Modifier)
            .clickable(onClick = onClick)
            .semantics { contentDescription = if (active) "Volver al teclado del terminal" else "Modo línea" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Edit,
            contentDescription = null,
            tint = if (active) Phosphor else KeyForeground,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun EnterKey(enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .size(width = 56.dp, height = 38.dp)
            .clip(shape)
            .background(if (enabled) EnterBackground else EnterBackgroundDisabled)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = "Enter" },
        contentAlignment = Alignment.Center,
    ) {
        ReturnGlyph(
            color = if (enabled) EnterForeground else KeyForegroundDisabled,
            modifier = Modifier.size(width = 22.dp, height = 20.dp),
        )
    }
}

/** Return arrow (↵): stem down on the right and a left-pointing arrowhead. */
@Composable
private fun ReturnGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.4.dp.toPx()
        val path = Path().apply {
            moveTo(w * 0.76f, h * 0.16f)
            lineTo(w * 0.76f, h * 0.58f)
            lineTo(w * 0.20f, h * 0.58f)
        }
        drawPath(path, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.40f, h * 0.36f), Offset(w * 0.19f, h * 0.58f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w * 0.40f, h * 0.80f), Offset(w * 0.19f, h * 0.58f), stroke, StrokeCap.Round)
    }
}

@Composable
private fun LineInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onSubmit: () -> Unit,
) {
    Surface(color = Surface1, border = androidx.compose.foundation.BorderStroke(1.dp, Border)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                placeholder = { Text("Escribe una línea y pulsa enviar", fontSize = 13.sp, color = Muted) },
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = Ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Phosphor,
                    unfocusedBorderColor = BorderBright,
                    disabledBorderColor = Border,
                    cursorColor = Phosphor,
                    focusedContainerColor = ConsoleBg,
                    unfocusedContainerColor = ConsoleBg,
                    disabledContainerColor = ConsoleBg,
                    focusedTextColor = Ink,
                    unfocusedTextColor = Ink,
                    disabledTextColor = Muted,
                ),
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (enabled) Phosphor else Surface2)
                    .clickable(enabled = enabled, onClick = onSubmit),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Enviar línea",
                    tint = if (enabled) Color(0xFF07130B) else Muted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
