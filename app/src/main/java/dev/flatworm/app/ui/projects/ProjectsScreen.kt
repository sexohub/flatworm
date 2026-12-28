package dev.flatworm.app.ui.projects

import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import dev.flatworm.app.ui.theme.Amber
import dev.flatworm.app.ui.theme.Border
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Danger
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.Secondary
import dev.flatworm.app.ui.theme.Surface2
import dev.flatworm.app.util.formatBytes

/**
 * State 2: project picker. The list is a live view of the folders under
 * /root/projects, plus the Linux system card and the service/battery state.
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
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            if (state.install.failedAgents.isNotEmpty() || (state.batteryChecked && !state.batteryIgnoring)) {
                item(key = "banners") { Banners(state, vm) }
            }
            item(key = "openwith") { OpenWithSection(state, vm) }
            item(key = "projects") { ProjectsSection(state, vm) }
            item(key = "system") { SystemCard(state, vm, onRequestBattery = { BatteryHelper.requestIgnoreBatteryOptimizations(context) }) }
            item(key = "footer") {
                Text(
                    text = "Flatworm ${BuildConfig.VERSION_NAME} · proot sin root · ${DeviceArch.current()?.label ?: "ABI ?"}",
                    color = Muted,
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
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
            .padding(start = 24.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LogoGlyph(28.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text = "Flatworm",
            color = Ink,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        ServicePill(status = state.service, onClick = vm::openServiceSheet)
    }
}

@Composable
private fun Banners(state: FlatwormUiState, vm: FlatwormViewModel) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.install.failedAgents.isNotEmpty() && state.agentInstall.installing.isEmpty()) {
            val names = state.install.failedAgents.keys.mapNotNull { AgentCatalog.byId(it)?.title }
            FwPanel(contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "No se pudieron verificar: ${names.joinToString()}",
                            color = Ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = state.install.failedAgents.values.firstOrNull()?.lineSequence()?.firstOrNull().orEmpty(),
                            color = Secondary,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextAction(text = "Reintentar", onClick = vm::retryFailedAgents, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }

        if (state.batteryChecked && !state.batteryIgnoring) {
            FwPanel(contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Optimización de batería activa",
                            color = Ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Android puede cerrar el entorno y los agentes en segundo plano",
                            color = Secondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    TextAction(
                        text = "Permitir",
                        onClick = { BatteryHelper.requestIgnoreBatteryOptimizations(context) },
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpenWithSection(state: FlatwormUiState, vm: FlatwormViewModel) {
    val installed = AgentCatalog.all.filter { state.agents[it.id]?.installed == true }
    Column {
        SectionLabel(
            text = "Abrir con",
            trailing = { Text("para terminales nuevas", color = Muted, fontSize = 12.sp) },
        )
        Spacer(Modifier.height(8.dp))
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
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Aún no hay agentes verificados; instálalos desde Sistema",
                color = Muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        } else if (state.openWith != null && state.effectiveOpenWith == null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "El agente recordado ya no está instalado; se abrirá un Shell",
                color = Secondary,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun ProjectsSection(state: FlatwormUiState, vm: FlatwormViewModel) {
    Column {
        SectionLabel(
            text = "Proyectos",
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
                FwPanel(contentPadding = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = Phosphor, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Leyendo /root/projects…", color = Secondary, fontSize = 13.sp)
                    }
                }
            }

            state.projects.isEmpty() -> {
                FwPanel(contentPadding = PaddingValues(24.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Todavía no hay proyectos",
                            color = Ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Cada proyecto es una carpeta en /root/projects. Créala aquí o desde la terminal y aparecerá en esta lista",
                            color = Secondary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(16.dp))
                        FwChip(
                            text = "Crear proyecto",
                            selected = true,
                            icon = Icons.Default.Add,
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
                            HorizontalRule()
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
            .padding(start = 16.dp, end = 4.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = project.name,
                color = Ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                MonoText(
                    text = "/root/projects/${project.name}",
                    color = Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (project.sessionCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    StatusDot(Phosphor, 6.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${project.sessionCount} ${if (project.sessionCount == 1) "sesión" else "sesiones"}",
                        color = Secondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.MoreVert, contentDescription = "Opciones de ${project.name}", tint = Muted)
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = Surface2,
            ) {
                DropdownMenuItem(
                    text = { Text("Renombrar", color = Ink, fontSize = 14.sp) },
                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, tint = Secondary, modifier = Modifier.size(18.dp)) },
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

/** Quiet text action used for secondary/tertiary actions inside cards. */
@Composable
private fun TextAction(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    color: androidx.compose.ui.graphics.Color = Ink,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = if (enabled) color else Muted.copy(alpha = 0.5f),
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Sistema",
                color = Secondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            FwChip(
                text = if (state.probingAgents) "Comprobando…" else "Comprobar",
                icon = Icons.Default.Refresh,
                enabled = !state.probingAgents && state.agentInstall.installing.isEmpty(),
                onClick = vm::checkEnvironmentNow,
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = info?.prettyName ?: distro.displayName,
            color = Ink,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(2.dp))
        MonoText(
            text = "${info?.arch ?: DeviceArch.current()?.label.orEmpty()} · ${info?.packageCount ?: 0} paquetes",
            color = Muted,
            fontSize = 12.sp,
        )

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            StatColumn("Sistema", info?.let { formatBytes(it.systemBytes) } ?: "…", Modifier.weight(1f))
            StatColumn("Proyectos", info?.let { formatBytes(it.projectsBytes) } ?: "…", Modifier.weight(1f))
            StatColumn("Libre", info?.let { formatBytes(it.freeBytes) } ?: "…", Modifier.weight(1f))
        }

        Spacer(Modifier.height(16.dp))
        HorizontalRule()
        Spacer(Modifier.height(14.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Agentes",
                color = Secondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (state.agentInstall.installing.isNotEmpty()) {
                CircularProgressIndicator(Modifier.size(12.dp), color = Phosphor, strokeWidth = 1.8.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = state.agentInstall.step ?: "Instalando…",
                    color = Secondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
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
                HorizontalRule()
            }
        }

        Spacer(Modifier.height(12.dp))
        HorizontalRule()
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Desinstalar entorno", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = "Borra el rootfs, paquetes y agentes; conserva tus proyectos",
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
            TextAction(
                text = "Desinstalar",
                enabled = state.agentInstall.installing.isEmpty(),
                color = Danger,
                onClick = vm::requestUninstall,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun StatColumn(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(label, color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(2.dp))
        MonoText(value, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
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
        installing || status.state == AgentStatus.State.PROBING -> Phosphor
        status.state == AgentStatus.State.INSTALLED -> Phosphor
        status.state == AgentStatus.State.UNUSABLE -> Amber
        else -> Muted.copy(alpha = 0.45f)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(dotColor, 7.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(spec.title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            val installed = status.state == AgentStatus.State.INSTALLED && !installing
            when {
                installing -> Text("Instalando y verificando…", color = Secondary, fontSize = 12.sp)
                !supported -> Text("Solo disponible en Debian (requiere glibc)", color = Muted, fontSize = 12.sp)
                installed -> MonoText(
                    text = listOfNotNull(status.version?.takeIf { it.isNotBlank() }, status.path).joinToString(" · "),
                    color = Muted,
                    fontSize = 11.5.sp,
                    maxLines = 2,
                )
                status.state == AgentStatus.State.UNUSABLE -> Text(
                    text = "No ejecutable: ${status.detail ?: "fallo en --version"}",
                    color = Amber,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                status.state == AgentStatus.State.MISSING -> Text("No instalado", color = Muted, fontSize = 12.sp)
                status.state == AgentStatus.State.PROBING -> Text("Comprobando…", color = Secondary, fontSize = 12.sp)
                else -> Text(status.detail ?: "Sin comprobar", color = Muted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        if (installing) {
            CircularProgressIndicator(Modifier.size(16.dp), color = Phosphor, strokeWidth = 2.dp)
        } else {
            TextAction(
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
