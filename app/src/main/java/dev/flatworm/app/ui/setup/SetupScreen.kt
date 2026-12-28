package dev.flatworm.app.ui.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.agents.AgentSpec
import dev.flatworm.app.linux.AgentPhase
import dev.flatworm.app.linux.Distro
import dev.flatworm.app.linux.DeviceArch
import dev.flatworm.app.linux.InstallStep
import dev.flatworm.app.ui.EnvPhase
import dev.flatworm.app.ui.FlatwormUiState
import dev.flatworm.app.ui.FlatwormViewModel
import dev.flatworm.app.ui.components.FwPanel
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
import kotlin.math.roundToInt

/**
 * State 1 of the single-screen flow: first-run setup.
 * Beta notice, distro choice, checkbox per agent and one install button.
 * While installing, the button area becomes a live progress + log panel.
 */
@Composable
fun SetupScreen(state: FlatwormUiState, vm: FlatwormViewModel) {
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ConsoleBg)
            .systemBarsPadding()
            .verticalScroll(scroll)
            .padding(horizontal = 20.dp)
            .padding(top = 14.dp, bottom = 28.dp),
    ) {
        SetupHeader()
        Spacer(Modifier.height(18.dp))

        if (state.environment.phase == EnvPhase.BROKEN) {
            BrokenEnvironmentPanel(state.environment.healthError, state.environment.installedDistro)
            Spacer(Modifier.height(12.dp))
        }

        BetaPanel()
        Spacer(Modifier.height(16.dp))

        if (state.install.running) {
            InstallingPanel(state, vm)
        } else {
            state.install.error?.let { error ->
                ErrorPanel(message = error, log = state.install.log, onDismiss = vm::dismissInstallError)
                Spacer(Modifier.height(12.dp))
            }
            DistroSection(state, vm)
            Spacer(Modifier.height(20.dp))
            AgentsSection(state, vm)
            Spacer(Modifier.height(20.dp))
            IncludedToolsPanel(state.selectedDistro)
            Spacer(Modifier.height(20.dp))
            DeviceWarning()
            val abi = remember { DeviceArch.current() }
            Button(
                onClick = vm::install,
                enabled = abi != null,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Phosphor,
                    contentColor = ConsoleBg,
                    disabledContainerColor = Border,
                    disabledContentColor = Muted,
                ),
            ) {
                Text(
                    text = if (state.environment.phase == EnvPhase.BROKEN) {
                        "Reinstalar ${state.selectedDistro.shortName}"
                    } else {
                        "Instalar ${state.selectedDistro.shortName}"
                    },
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = buildString {
                    append("Descarga ${state.selectedDistro.sizeHint}")
                    val count = state.selectedAgents.count { AgentCatalog.byId(it)?.supports(state.selectedDistro) == true }
                    if (count > 0) append(" + $count agente${if (count == 1) "" else "s"}")
                    append(". Sin root. Se necesita conexión a internet.")
                },
                color = Muted,
                fontSize = 11.5.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(18.dp))
        SetupFooter(state, vm)
    }
}

@Composable
private fun SetupHeader() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LogoGlyph(46.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MonoText("flatworm", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Tag("BETA", Amber)
            }
            Text(
                text = "Entorno Linux + agentes de código en tu Android.",
                color = Muted,
                fontSize = 12.5.sp,
            )
        }
    }
}

@Composable
private fun BetaPanel() {
    FwPanel(
        borderColor = Amber.copy(alpha = 0.35f),
        background = Amber.copy(alpha = 0.055f),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = Amber, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Esto es una beta", color = Amber, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Flatworm ejecuta Linux sin root con proot y un PTY real. " +
                        "Algunos agentes o binarios glibc pueden necesitar Debian. " +
                        "Desinstalar el entorno borra el rootfs y los agentes, nunca tus proyectos.",
                    color = Muted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun BrokenEnvironmentPanel(error: String?, distro: Distro?) {
    FwPanel(borderColor = Danger.copy(alpha = 0.45f), background = Danger.copy(alpha = 0.06f)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = Danger, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = "El entorno${distro?.let { " ${it.shortName}" } ?: ""} instalado no responde",
                    color = Danger,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = error ?: "La comprobación en vivo con proot ha fallado.",
                    color = Muted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Puedes reinstalarlo desde cero abajo; tus proyectos se conservan.",
                    color = Muted,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun DistroSection(state: FlatwormUiState, vm: FlatwormViewModel) {
    SectionLabel("Distribución base")
    Spacer(Modifier.height(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Distro.entries.forEach { distro ->
            DistroCard(
                distro = distro,
                selected = state.selectedDistro == distro,
                enabled = !state.install.running,
                onSelect = { vm.selectDistro(distro) },
            )
        }
    }
}

@Composable
private fun DistroCard(distro: Distro, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) Phosphor.copy(alpha = 0.07f) else Surface1)
            .border(1.dp, if (selected) Phosphor else Border, shape)
            .clickable(enabled = enabled, onClick = onSelect)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(18.dp).clip(CircleShape).border(1.5.dp, if (selected) Phosphor else Muted, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(Phosphor))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(distro.displayName, color = Ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                MonoText(distro.sizeHint, color = Muted, fontSize = 11.sp)
            }
            if (distro == Distro.DEBIAN) Tag("recomendado", Phosphor)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = distro.summary + if (distro == Distro.ALPINE) " Antigravity CLI no está disponible en musl." else "",
            color = Muted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(start = 28.dp),
        )
    }
}

@Composable
private fun AgentsSection(state: FlatwormUiState, vm: FlatwormViewModel) {
    SectionLabel(
        text = "Agentes a instalar",
        trailing = {
            MonoText(
                text = "${state.selectedAgents.size} seleccionado${if (state.selectedAgents.size == 1) "" else "s"}",
                color = Muted,
                fontSize = 11.sp,
            )
        },
    )
    Spacer(Modifier.height(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AgentCatalog.all.forEach { spec ->
            AgentCheckRow(
                spec = spec,
                distro = state.selectedDistro,
                checked = spec.id in state.selectedAgents && spec.supports(state.selectedDistro),
                enabled = !state.install.running,
                onToggle = { vm.toggleAgent(spec.id) },
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = "Cada agente se instala con su método oficial y solo cuenta como instalado si el binario existe, es ejecutable y responde a --version dentro del entorno.",
        color = Muted,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
    )
}

@Composable
private fun AgentCheckRow(
    spec: AgentSpec,
    distro: Distro,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val supported = spec.supports(distro)
    val rowEnabled = enabled && supported
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Surface1)
            .border(1.dp, if (checked) Phosphor.copy(alpha = 0.5f) else Border, shape)
            .clickable(enabled = rowEnabled, onClick = onToggle)
            .padding(start = 6.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = rowEnabled,
            colors = CheckboxDefaults.colors(
                checkedColor = Phosphor,
                checkmarkColor = ConsoleBg,
                uncheckedColor = Muted,
                disabledCheckedColor = Muted,
                disabledUncheckedColor = Muted.copy(alpha = 0.4f),
            ),
        )
        Spacer(Modifier.width(4.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = spec.title,
                    color = if (rowEnabled) Ink else Muted.copy(alpha = 0.75f),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(8.dp))
                when {
                    !supported -> Tag("solo Debian", Amber)
                    spec.usesNpm && distro == Distro.ALPINE -> Tag("npm", Muted)
                    spec.usesNpm -> Tag("script · npm", Muted)
                    else -> Tag("script", Muted)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (!supported) "Requiere glibc: elige Debian para poder instalarlo." else spec.tagline,
                color = if (supported) Muted else Amber.copy(alpha = 0.85f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun IncludedToolsPanel(distro: Distro) {
    FwPanel(contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
        SectionLabel("Incluido en el entorno")
        Spacer(Modifier.height(8.dp))
        MonoText(
            text = if (distro == Distro.ALPINE) {
                "bash · git · curl/wget · python3 · nodejs/npm · tar/xz · jq · ripgrep · ssh · coreutils"
            } else {
                "bash · git · curl/wget · python3 · tar/xz · jq · ripgrep · ssh · coreutils"
            },
            color = Ink,
            fontSize = 11.5.sp,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Node.js/npm se instala automáticamente si algún agente elegido lo necesita. " +
                "/root queda dentro del rootfs (ejecutable) y solo /root/projects se enlaza al almacenamiento de proyectos.",
            color = Muted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
        )
    }
}

@Composable
private fun DeviceWarning() {
    val abi = remember { DeviceArch.current() }
    if (abi == null) {
        FwPanel(borderColor = Danger.copy(alpha = 0.45f), background = Danger.copy(alpha = 0.06f)) {
            Text(
                text = "ABI no soportada por los binarios de proot incluidos (arm64-v8a, armeabi-v7a, x86_64, x86).",
                color = Danger,
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ErrorPanel(message: String, log: List<String>, onDismiss: () -> Unit) {
    FwPanel(borderColor = Danger.copy(alpha = 0.5f), background = Danger.copy(alpha = 0.07f)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = Danger, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("La instalación falló", color = Danger, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                Spacer(Modifier.height(3.dp))
                Text(message, color = Ink.copy(alpha = 0.85f), fontSize = 12.5.sp, lineHeight = 18.sp)
                Text(
                    text = "Se eliminó el rootfs parcial; puedes reintentar sin limpiar nada a mano.",
                    color = Muted,
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (log.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Últimas líneas del log (envíalas si el fallo continúa):",
                        color = Muted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    InstallLogBox(lines = log)
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Cerrar aviso", tint = Muted, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun InstallingPanel(state: FlatwormUiState, vm: FlatwormViewModel) {
    val step = state.install.step
    FwPanel(borderColor = Phosphor.copy(alpha = 0.4f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = Phosphor,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = installStepTitle(step),
                color = Phosphor,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            val fraction = (step as? InstallStep.Download)?.fraction
            if (fraction != null) {
                MonoText("${(fraction * 100).roundToInt()}%", color = Phosphor, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        val fraction = (step as? InstallStep.Download)?.fraction
        val progressModifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(50))
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = progressModifier,
                color = Phosphor,
                trackColor = Border,
            )
        } else {
            LinearProgressIndicator(
                modifier = progressModifier,
                color = Phosphor,
                trackColor = Border,
            )
        }
        Spacer(Modifier.height(14.dp))
        InstallLogBox(lines = state.install.log)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "El rootfs se descarga y extrae en el almacenamiento privado de la app.",
                color = Muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = vm::cancelInstall,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Danger.copy(alpha = 0.55f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger),
            ) {
                Text("Cancelar", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun InstallLogBox(lines: List<String>) {
    val scroll = rememberScrollState()
    val visible = remember(lines) { lines.takeLast(90) }
    LaunchedEffect(lines.size) {
        runCatching { scroll.scrollTo(scroll.maxValue) }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 190.dp),
        color = ConsoleBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Border),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (visible.isEmpty()) {
                MonoText("Esperando salida…", color = Muted, fontSize = 10.5.sp)
            }
            visible.forEach { line ->
                val isError = line.startsWith("✗") || line.contains("falló", ignoreCase = true)
                MonoText(
                    text = line,
                    color = if (isError) Danger.copy(alpha = 0.9f) else Ink.copy(alpha = 0.78f),
                    fontSize = 10.5.sp,
                )
            }
        }
    }
}

private fun installStepTitle(step: InstallStep?): String = when (step) {
    null -> "Preparando instalación…"
    is InstallStep.Download -> {
        val percent = step.fraction?.let { " ${(it * 100).roundToInt()}%" }.orEmpty()
        "Descargando rootfs…$percent"
    }
    InstallStep.Extract -> "Extrayendo rootfs…"
    InstallStep.Configure -> "Configurando DNS, PATH y montajes…"
    is InstallStep.BasePackages -> step.label
    is InstallStep.Agent -> "${step.title}: " + when (step.phase) {
        AgentPhase.INSTALLING -> "instalando…"
        AgentPhase.VERIFYING -> "verificando binario…"
        AgentPhase.INSTALLED -> "instalado ✓"
        AgentPhase.FAILED -> "no quedó operativo ✗"
    }
}

@Composable
private fun SetupFooter(state: FlatwormUiState, vm: FlatwormViewModel) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.bootAutostart || state.service.phase != dev.flatworm.app.service.ServicePhase.STOPPED) {
            ServicePill(status = state.service, onClick = vm::openServiceSheet)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(Phosphor.copy(alpha = 0.7f), 6.dp)
            Spacer(Modifier.width(6.dp))
            MonoText("Sin root · proot + PTY real · arm64 primero", color = Muted, fontSize = 10.5.sp)
        }
    }
}
