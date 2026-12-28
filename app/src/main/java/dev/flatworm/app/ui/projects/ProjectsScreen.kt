package dev.flatworm.app.ui.projects

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import dev.flatworm.app.BuildConfig
import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.agents.AgentSpec
import dev.flatworm.app.agents.AgentStatus
import dev.flatworm.app.linux.DeviceArch
import dev.flatworm.app.linux.Distro
import dev.flatworm.app.projects.ProjectRules
import dev.flatworm.app.service.BatteryHelper
import dev.flatworm.app.ui.FlatwormUiState
import dev.flatworm.app.ui.FlatwormViewModel
import dev.flatworm.app.ui.components.FwChip
import dev.flatworm.app.ui.components.FwConfirmDialog
import dev.flatworm.app.ui.components.FwPanel
import dev.flatworm.app.ui.components.FwTextInputDialog
import dev.flatworm.app.ui.components.HorizontalRule
import dev.flatworm.app.ui.components.LogoGlyph
import dev.flatworm.app.ui.components.MonoText
import dev.flatworm.app.ui.components.SectionLabel
import dev.flatworm.app.ui.components.ServicePill
import dev.flatworm.app.ui.components.StatusDot
import dev.flatworm.app.ui.components.Tag
import dev.flatworm.app.ui.theme.Amber
import dev.flatworm.app.ui.theme.Border
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Danger
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.Surface1
import dev.flatworm.app.ui.theme.Surface2
import dev.flatworm.app.util.formatBytes

/**
 * State 2: project picker. The list is a live view of the folders under
 * /root/projects, plus the Linux system card and the service/battery status.
 */
@Composable
fun ProjectsScreen(state: FlatwormUiState, vm: FlatwormViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Coming back from MTP, another app or battery settings: re-list and re-check.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshBatteryStatus()
                vm.onProjectsShown()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ConsoleBg)
            .systemBarsPadding(),
    ) {
        ProjectsTopBar(state, vm)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "banners") { Banners(state, vm) }
            item(key = "openwith") { OpenWithCard(state, vm) }
            item(key = "projects") { ProjectsSection(state, vm) }
            item(key = "system") { SystemCard(state, vm, onRequestBattery = { BatteryHelper.requestIgnoreBatteryOptimizations(context) }) }
            item(key = "footer") {
                MonoText(
                    text = "flatworm ${BuildConfig.VERSION_NAME} · proot sin root · ${DeviceArch.current()?.label ?: "ABI ?"}",
                    color = Muted.copy(alpha = 0.7f),
                    fontSize = 10.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
            }
        }
    }

    ProjectsDialogs(state, vm)
}

@Composable
private fun ProjectsTopBar(state: FlatwormUiState, vm: FlatwormViewModel) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LogoGlyph(38.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            MonoText("flatworm", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            MonoText("PROYECTOS", color = Muted, fontSize = 9.5.sp, letterSpacing = 1.8.sp)
        }
        ServicePill(status = state.service, onClick = vm::openServiceSheet)
    }
}

@Composable
private fun Banners(state: FlatwormUiState, vm: FlatwormViewModel) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.install.failedAgents.isNotEmpty() && state.agentInstall.installing.isEmpty()) {
            val names = state.install.failedAgents.keys.mapNotNull { AgentCatalog.byId(it)?.title }
            FwPanel(
                borderColor = Amber.copy(alpha = 0.4f),
                background = Amber.copy(alpha = 0.055f),
                contentPadding = PaddingValues(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = Amber, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "No se pudieron verificar: ${names.joinToString()}",
                            color = Amber,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = state.install.failedAgents.values.firstOrNull()?.lineSequence()?.firstOrNull().orEmpty(),
                            color = Muted,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    FwChip(text = "Reintentar", onClick = vm::retryFailedAgents)
                }
            }
        }

        if (state.batteryChecked && !state.batteryIgnoring) {
            FwPanel(
                borderColor = Amber.copy(alpha = 0.32f),
                background = Surface1,
                contentPadding = PaddingValues(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(Amber, 8.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Optimización de batería activa",
                            color = Ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Android puede matar el entorno y los agentes en segundo plano.",
                            color = Muted,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    FwChip(text = "Permitir", onClick = { BatteryHelper.requestIgnoreBatteryOptimizations(context) })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpenWithCard(state: FlatwormUiState, vm: FlatwormViewModel) {
    val installed = AgentCatalog.all.filter { state.agents[it.id]?.installed == true }
    FwPanel(contentPadding = PaddingValues(14.dp)) {
        SectionLabel(
            text = "Abrir con",
            trailing = { MonoText("terminales nuevas", color = Muted, fontSize = 10.5.sp) },
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FwChip(
                text = "Shell",
                selected = state.effectiveOpenWith == null,
                onClick = { vm.selectOpenWith(null) },
            )
            installed.forEach { spec ->
                FwChip(
                    text = spec.title,
                    selected = state.effectiveOpenWith == spec.id,
                    onClick = { vm.selectOpenWith(spec.id) },
                )
            }
        }
        if (installed.isEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Aún no hay agentes verificados. Instálalos desde el bloque Sistema, aquí abajo.",
                color = Muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        } else if (state.openWith != null && state.effectiveOpenWith == null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "El agente recordado ya no está instalado: se abrirá un Shell.",
                color = Amber,
                fontSize = 11.5.sp,
            )
        }
    }
}

@Composable
private fun ProjectsSection(state: FlatwormUiState, vm: FlatwormViewModel) {
    Column {
        SectionLabel(
            text = "Proyectos (${state.projects.size})",
            trailing = {
                FwChip(
                    text = "Nuevo",
                    icon = Icons.Default.Add,
                    onClick = vm::openCreateDialog,
                )
            },
        )
        Spacer(Modifier.height(8.dp))
        when {
            !state.projectsLoaded -> {
                FwPanel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = Phosphor, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Leyendo /root/projects…", color = Muted, fontSize = 13.sp)
                    }
                }
            }

            state.projects.isEmpty() -> {
                FwPanel(borderColor = Border, contentPadding = PaddingValues(20.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        MonoText(">_", color = Phosphor, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "Todavía no hay proyectos",
                            color = Ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Cada proyecto es una carpeta en /root/projects. Créala aquí o desde la terminal y aparecerá en esta lista.",
                            color = Muted,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(14.dp))
                        FwChip(
                            text = "Crear el primer proyecto",
                            icon = Icons.Default.Add,
                            selected = true,
                            onClick = vm::openCreateDialog,
                        )
                    }
                }
            }

            else -> {
                FwPanel(contentPadding = PaddingValues(0.dp)) {
                    state.projects.forEachIndexed { index, project ->
                        ProjectRow(
                            project = project,
                            onOpen = { vm.openProject(project.name) },
                            onRename = { vm.requestRename(project.name) },
                            onDelete = { vm.requestDelete(project.name) },
                        )
                        if (index != state.projects.lastIndex) {
                            HorizontalDivider(color = Border, thickness = 1.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectRow(
    project: dev.flatworm.app.ui.ProjectUi,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, end = 6.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(ConsoleBg)
                .border(1.dp, Border, RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) {
            MonoText(">_", color = Phosphor, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = project.name,
                color = Ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                MonoText(
                    text = "/root/projects/${project.name}",
                    color = Muted,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (project.sessionCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    StatusDot(Phosphor, 6.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${project.sessionCount} ${if (project.sessionCount == 1) "sesión" else "sesiones"}",
                        color = Phosphor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Default.MoreVert, contentDescription = "Opciones de ${project.name}", tint = Muted)
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = Surface2,
            ) {
                DropdownMenuItem(
                    text = { Text("Renombrar", color = Ink, fontSize = 14.sp) },
                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, tint = Ink, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        menuOpen = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Eliminar", color = Danger, fontSize = 14.sp) },
                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = Danger, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        menuOpen = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun SystemCard(
    state: FlatwormUiState,
    vm: FlatwormViewModel,
    onRequestBattery: () -> Unit,
) {
    val distro = state.environment.installedDistro ?: Distro.DEBIAN
    val info = state.environmentInfo
    FwPanel {
        SectionLabel(
            text = "Sistema",
            trailing = {
                FwChip(
                    text = if (state.probingAgents) "Comprobando…" else "Comprobar",
                    icon = Icons.Default.Refresh,
                    enabled = !state.probingAgents && state.agentInstall.installing.isEmpty(),
                    onClick = vm::checkEnvironmentNow,
                )
            },
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = info?.prettyName ?: distro.displayName,
                    color = Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                MonoText(
                    text = "${info?.arch ?: DeviceArch.current()?.label.orEmpty()} · ${info?.packageCount ?: 0} paquetes · rootfs",
                    color = Muted,
                    fontSize = 11.sp,
                )
            }
            Tag(distro.shortName, Phosphor)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("Sistema", info?.let { formatBytes(it.systemBytes) } ?: "…", Modifier.weight(1f))
            StatTile("Proyectos", info?.let { formatBytes(it.projectsBytes) } ?: "…", Modifier.weight(1f))
            StatTile("Libre", info?.let { formatBytes(it.freeBytes) } ?: "…", Modifier.weight(1f))
        }

        Spacer(Modifier.height(14.dp))
        HorizontalRule()
        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "AGENTES",
                color = Muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp,
                modifier = Modifier.weight(1f),
            )
            if (state.agentInstall.installing.isNotEmpty()) {
                CircularProgressIndicator(Modifier.size(12.dp), color = Phosphor, strokeWidth = 1.8.dp)
                Spacer(Modifier.width(6.dp))
                MonoText(
                    text = state.agentInstall.step ?: "Instalando…",
                    color = Phosphor,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        AgentCatalog.all.forEachIndexed { index, spec ->
            val status = state.agents[spec.id] ?: AgentStatus(spec.id, AgentStatus.State.UNKNOWN)
            AgentStatusRow(
                spec = spec,
                status = status,
                distro = distro,
                installing = spec.id in state.agentInstall.installing,
                anyInstalling = state.agentInstall.installing.isNotEmpty(),
                onInstall = { vm.installAgents(setOf(spec.id)) },
            )
            if (index != AgentCatalog.all.lastIndex) {
                HorizontalDivider(color = Border.copy(alpha = 0.6f), thickness = 1.dp)
            }
        }

        Spacer(Modifier.height(14.dp))
        HorizontalRule()
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Desinstalar entorno", color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("Borra rootfs, paquetes y agentes. Conserva tus proyectos.", color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
            }
            Spacer(Modifier.width(8.dp))
            FwChip(text = "Desinstalar", danger = true, enabled = state.agentInstall.installing.isEmpty(), onClick = vm::requestUninstall)
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(ConsoleBg)
            .border(1.dp, Border, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        MonoText(label.uppercase(), color = Muted, fontSize = 9.sp, letterSpacing = 0.8.sp)
        Spacer(Modifier.height(2.dp))
        MonoText(value, color = Ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun AgentStatusRow(
    spec: AgentSpec,
    status: AgentStatus,
    distro: Distro,
    installing: Boolean,
    anyInstalling: Boolean,
    onInstall: () -> Unit,
) {
    val supported = spec.supports(distro)
    val dotColor = when {
        installing || status.state == AgentStatus.State.PROBING -> dev.flatworm.app.ui.theme.Info
        status.state == AgentStatus.State.INSTALLED -> Phosphor
        status.state == AgentStatus.State.UNUSABLE -> Amber
        else -> Muted.copy(alpha = 0.55f)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(dotColor, 8.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(spec.title, color = Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            val detail = when {
                installing -> "Instalando y verificando…"
                !supported -> "Solo Debian (requiere glibc)"
                status.state == AgentStatus.State.INSTALLED ->
                    listOfNotNull(status.version?.takeIf { it.isNotBlank() }, status.path).joinToString(" · ")
                status.state == AgentStatus.State.UNUSABLE -> "No ejecutable: ${status.detail ?: "fallo en --version"}"
                status.state == AgentStatus.State.MISSING -> "No instalado (se verificó en el entorno real)"
                status.state == AgentStatus.State.PROBING -> "Comprobando binario…"
                else -> status.detail ?: "Sin comprobar"
            }
            MonoText(
                text = detail,
                color = when {
                    !supported -> Amber
                    status.state == AgentStatus.State.UNUSABLE -> Amber
                    status.installed -> Phosphor.copy(alpha = 0.85f)
                    else -> Muted
                },
                fontSize = 10.5.sp,
                maxLines = 2,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (installing) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Phosphor, strokeWidth = 2.dp)
        } else {
            FwChip(
                text = if (status.installed) "Reinstalar" else "Instalar",
                enabled = supported && !anyInstalling,
                onClick = onInstall,
            )
        }
    }
}

@Composable
private fun ProjectsDialogs(state: FlatwormUiState, vm: FlatwormViewModel) {
    val existingNames = remember(state.projects) { state.projects.map { it.name } }

    if (state.createDialog) {
        FwTextInputDialog(
            title = "Nuevo proyecto",
            label = "Nombre de la carpeta",
            initialValue = "",
            confirmLabel = "Crear y abrir",
            validate = { ProjectRules.validate(it, existingNames) },
            onConfirm = vm::createProject,
            onDismiss = vm::dismissCreateDialog,
        )
    }

    state.renameTarget?.let { target ->
        FwTextInputDialog(
            title = "Renombrar proyecto",
            label = "Nuevo nombre",
            initialValue = target,
            confirmLabel = "Renombrar",
            validate = { ProjectRules.validate(it, existingNames, ignore = target) },
            onConfirm = { vm.renameProject(target, it) },
            onDismiss = vm::dismissRename,
        )
    }

    state.deleteTarget?.let { target ->
        val sessions = state.tabs[target]?.size ?: 0
        val sessionNote = if (sessions > 0) {
            " Se cerrarán $sessions ${if (sessions == 1) "sesión abierta" else "sesiones abiertas"} de este proyecto."
        } else {
            ""
        }
        FwConfirmDialog(
            title = "Eliminar «$target»",
            message = "Se borrarán todos los archivos de /root/projects/$target y no se puede deshacer.$sessionNote",
            confirmLabel = "Eliminar",
            destructive = true,
            onConfirm = { vm.deleteProject(target) },
            onDismiss = vm::dismissDelete,
        )
    }

    if (state.uninstallConfirm) {
        FwConfirmDialog(
            title = "Desinstalar entorno Linux",
            message = "Se borrará el rootfs con sus paquetes y agentes, y se cerrarán las sesiones abiertas. " +
                "Tus proyectos en /root/projects se conservan intactos.",
            confirmLabel = "Desinstalar",
            destructive = true,
            onConfirm = vm::uninstallEnvironment,
            onDismiss = vm::dismissUninstall,
        )
    }
}
