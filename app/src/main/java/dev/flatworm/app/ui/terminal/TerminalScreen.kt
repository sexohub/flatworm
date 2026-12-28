package dev.flatworm.app.ui.terminal

import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.view.TerminalView
import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.terminal.SpecialKey
import dev.flatworm.app.terminal.TerminalModifiers
import dev.flatworm.app.terminal.TerminalPane
import dev.flatworm.app.terminal.TerminalTabInfo
import dev.flatworm.app.terminal.TerminalTabKind
import dev.flatworm.app.ui.FlatwormUiState
import dev.flatworm.app.ui.FlatwormViewModel
import dev.flatworm.app.ui.Screen
import dev.flatworm.app.ui.components.FwConfirmDialog
import dev.flatworm.app.ui.components.MonoText
import dev.flatworm.app.ui.components.StatusDot
import dev.flatworm.app.ui.theme.Amber
import dev.flatworm.app.ui.theme.Border
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.PhosphorDim
import dev.flatworm.app.ui.theme.Surface1
import dev.flatworm.app.ui.theme.Surface2
import kotlinx.coroutines.delay

/**
 * State 3: full-screen terminal for one project. Clean console look:
 * compact header, session tabs, the real PTY grid, an extra-key row and an
 * optional line-input mode for long prompts.
 *
 * Navigation back returns to Projects and leaves every tab running. Closing a
 * tab with a live process asks first and terminates it deliberately.
 */
@Composable
fun TerminalScreen(state: FlatwormUiState, vm: FlatwormViewModel) {
    val project = (state.screen as? Screen.Terminal)?.project ?: return
    val tabs = state.activeProjectTabs
    val activeTab = state.activeTab
    val context = LocalContext.current
    val imm = remember(context) { context.getSystemService(InputMethodManager::class.java) }
    val keyboard = LocalSoftwareKeyboardController.current

    val modifiers = remember { TerminalModifiers() }
    var lineMode by rememberSaveable { mutableStateOf(false) }
    var lineText by remember(activeTab?.id) { mutableStateOf("") }
    var termView by remember { mutableStateOf<TerminalView?>(null) }
    val focusRequester = remember { FocusRequester() }

    // System back gesture/button: back to Projects, sessions keep running.
    BackHandler { vm.leaveTerminal() }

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
        TerminalHeader(
            project = project,
            state = state,
            onBack = vm::leaveTerminal,
            onNewShell = { vm.newTab(null) },
            onNewAgent = { agentId -> vm.newTab(agentId) },
        )

        if (tabs.isNotEmpty()) {
            TabStrip(
                tabs = tabs,
                activeTabId = activeTab?.id,
                onSelect = vm::selectTab,
                onClose = vm::requestCloseTab,
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(ConsoleBg),
        ) {
            if (activeTab != null) {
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
private fun TerminalHeader(
    project: String,
    state: FlatwormUiState,
    onBack: () -> Unit,
    onNewShell: () -> Unit,
    onNewAgent: (String) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val installedAgents = AgentCatalog.all.filter { state.agents[it.id]?.installed == true }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver a proyectos", tint = Ink)
        }
        Column(modifier = Modifier.weight(1f)) {
            MonoText(
                text = project,
                color = Ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            MonoText(
                text = "/root/projects/$project",
                color = Muted,
                fontSize = 10.sp,
                maxLines = 1,
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Default.Add, contentDescription = "Nueva pestaña", tint = Phosphor)
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = Surface2,
            ) {
                DropdownMenuItem(
                    text = { Text("Nueva terminal (shell)", color = Ink, fontSize = 13.sp) },
                    leadingIcon = { MonoText(">_", color = Phosphor, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                    onClick = {
                        menuOpen = false
                        onNewShell()
                    },
                )
                if (installedAgents.isNotEmpty()) {
                    HorizontalDivider(color = Border)
                    Text(
                        text = "ABRIR AGENTE",
                        color = Muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.5.sp,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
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
private fun TabStrip(
    tabs: List<TerminalTabInfo>,
    activeTabId: String?,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val activeIndex = tabs.indexOfFirst { it.id == activeTabId }
    LaunchedEffect(activeIndex, tabs.size) {
        if (activeIndex >= 0) {
            runCatching { listState.animateScrollToItem(activeIndex) }
        }
    }
    Surface(color = Color.Transparent) {
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(tabs, key = { it.id }) { tab ->
                val sameKind = tabs.count { it.kind == tab.kind }
                val label = if (sameKind > 1) "${tab.title} ${tab.number}" else tab.title
                TabChip(
                    tab = tab,
                    label = label,
                    selected = tab.id == activeTabId,
                    onSelect = { onSelect(tab.id) },
                    onClose = { onClose(tab.id) },
                )
            }
        }
    }
}

@Composable
private fun TabChip(
    tab: TerminalTabInfo,
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
) {
    val shape = RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
    Column(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) Surface2 else Surface1)
            .border(1.dp, if (selected) Phosphor.copy(alpha = 0.45f) else Border, shape),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.clickable(onClick = onSelect).padding(start = 10.dp, top = 7.dp, bottom = 7.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(
                    color = when {
                        tab.exited -> Muted.copy(alpha = 0.55f)
                        tab.kind is TerminalTabKind.Shell -> Phosphor
                        else -> PhosphorDim
                    },
                    size = 6.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = label,
                    color = if (selected) Ink else Muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Cerrar ${tab.title}",
                    tint = if (selected) Ink.copy(alpha = 0.8f) else Muted,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(if (selected) Phosphor else Color.Transparent),
        )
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
            MonoText(
                text = "Sesión finalizada · usa + para abrir otra terminal",
                color = Muted,
                fontSize = 11.5.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Cerrar",
                color = Phosphor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClose).padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun TerminalKeyRow(
    enabled: Boolean,
    modifiers: TerminalModifiers,
    lineMode: Boolean,
    onToggleLineMode: () -> Unit,
    onKey: (SpecialKey) -> Unit,
) {
    Surface(color = Surface1, border = androidx.compose.foundation.BorderStroke(1.dp, Border)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyCap(label = "Ctrl", active = modifiers.ctrl, enabled = enabled, onClick = modifiers::toggleCtrl)
                KeyCap(label = "Alt", active = modifiers.alt, enabled = enabled, onClick = modifiers::toggleAlt)
                KeyCap(label = "Esc", enabled = enabled, onClick = { onKey(SpecialKey.ESC) })
                KeyCap(label = "Tab", enabled = enabled, onClick = { onKey(SpecialKey.TAB) })
                KeyCap(icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Izquierda", enabled = enabled, onClick = { onKey(SpecialKey.LEFT) })
                KeyCap(icon = Icons.Default.KeyboardArrowDown, contentDescription = "Abajo", enabled = enabled, onClick = { onKey(SpecialKey.DOWN) })
                KeyCap(icon = Icons.Default.KeyboardArrowUp, contentDescription = "Arriba", enabled = enabled, onClick = { onKey(SpecialKey.UP) })
                KeyCap(icon = Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Derecha", enabled = enabled, onClick = { onKey(SpecialKey.RIGHT) })
            }
            Spacer(Modifier.width(6.dp))
            KeyCap(
                label = "↵",
                enabled = enabled,
                primary = true,
                minWidth = 46.dp,
                onClick = { onKey(SpecialKey.ENTER) },
            )
            Spacer(Modifier.width(5.dp))
            KeyCap(
                label = "Aa",
                active = lineMode,
                enabled = true,
                onClick = onToggleLineMode,
            )
        }
    }
}

@Composable
private fun KeyCap(
    label: String? = null,
    icon: ImageVector? = null,
    contentDescription: String? = null,
    active: Boolean = false,
    enabled: Boolean = true,
    primary: Boolean = false,
    minWidth: Dp = 38.dp,
    onClick: () -> Unit,
) {
    val background = when {
        primary && enabled -> Phosphor
        primary -> Phosphor.copy(alpha = 0.30f)
        active -> Phosphor.copy(alpha = 0.20f)
        else -> Surface2
    }
    val foreground = when {
        primary && enabled -> ConsoleBg
        primary -> Muted
        active -> Phosphor
        enabled -> Ink
        else -> Muted.copy(alpha = 0.45f)
    }
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .height(36.dp)
            .widthIn(min = minWidth)
            .clip(shape)
            .background(background)
            .border(1.dp, if (active) Phosphor else Border, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = contentDescription, tint = foreground, modifier = Modifier.size(19.dp))
        } else {
            Text(
                text = label.orEmpty(),
                color = foreground,
                fontFamily = FontFamily.Monospace,
                fontSize = if (primary) 18.sp else 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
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
                placeholder = { Text("Escribe una línea y envíala (modo línea)…", fontSize = 12.5.sp, color = Muted) },
                singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Phosphor,
                    unfocusedBorderColor = Border,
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
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (enabled) Phosphor else Border)
                    .clickable(enabled = enabled, onClick = onSubmit),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Enviar línea",
                    tint = if (enabled) ConsoleBg else Muted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
