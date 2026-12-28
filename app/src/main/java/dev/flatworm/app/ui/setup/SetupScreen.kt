package dev.flatworm.app.ui.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.flatworm.app.agents.AgentCatalog
import dev.flatworm.app.agents.AgentSpec
import dev.flatworm.app.linux.AgentPhase
import dev.flatworm.app.linux.DeviceArch
import dev.flatworm.app.linux.Distro
import dev.flatworm.app.linux.InstallStep
import dev.flatworm.app.service.ServicePhase
import dev.flatworm.app.ui.EnvPhase
import dev.flatworm.app.ui.FlatwormUiState
import dev.flatworm.app.ui.FlatwormViewModel
import dev.flatworm.app.ui.components.FwPanel
import dev.flatworm.app.ui.components.HorizontalRule
import dev.flatworm.app.ui.components.LogoGlyph
import dev.flatworm.app.ui.components.MonoText
import dev.flatworm.app.ui.components.SectionLabel
import dev.flatworm.app.ui.components.ServicePill
import dev.flatworm.app.ui.theme.Border
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Danger
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.Secondary
import dev.flatworm.app.ui.theme.Surface1
import dev.flatworm.app.ui.theme.Surface2
import kotlin.math.roundToInt

/**
 * State 1 of the single-screen flow: first-run setup.
 * Beta note, distro choice, checkbox per agent and one install button.
 * While installing, the button area becomes a progress + log panel.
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
            .padding(horizontal = 24.dp)
            .padding(top = 20.dp, bottom = 32.dp),
    ) {
        SetupHeader()
        Spacer(Modifier.height(20.dp))

        BetaNote()

        if (state.environment.phase == EnvPhase.BROKEN) {
            Spacer(Modifier.height(16.dp))
            BrokenEnvironmentPanel(state.environment.healthError, state.environment.installedDistro)
        }

        Spacer(Modifier.height(28.dp))

        if (state.install.running) {
            InstallingPanel(state, vm)
        } else {
            state.install.error?.let { error ->
                ErrorPanel(message = error, log = state.install.log, onDismiss = vm::dismissInstallError)
                Spacer(Modifier.height(24.dp))
            }
            DistroSection(state, vm)
            Spacer(Modifier.height(28.dp))
            AgentsSection(state, vm)
            Spacer(Modifier.height(28.dp))
            IncludedToolsSection(state.selectedDistro)
            Spacer(Modifier.height(28.dp))
            DeviceWarning()
            val abi = remember { DeviceArch.current() }
            Button(
                onClick = vm::install,
                enabled = abi != null,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Ink,
                    contentColor = Color(0xFF0B0D14),
                    disabledContainerColor = Surface2,
                    disabledContentColor = Muted,
                ),
            ) {
                Text(
                    text = if (state.environment.phase == EnvPhase.BROKEN) {
                        "Reinstalar ${state.selectedDistro.shortName}"
                    } else {
                        "Instalar ${state.selectedDistro.shortName}"
                    },
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = buildString {
                    append("Descarga ${state.selectedDistro.sizeHint}")
                    val count = state.selectedAgents.count { AgentCatalog.byId(it)?.supports(state.selectedDistro) == true }
                    if (count > 0) append(" + $count agente${if (count == 1) "" else "s"}")
                    append(". Necesita conexión a internet")
                },
                color = Muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(28.dp))
        SetupFooter(state, vm)
    }
}

@Composable
private fun SetupHeader() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LogoGlyph(44.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Flatworm",
                color = Ink,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Linux y agentes de código en tu Android",
                color = Secondary,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun BetaNote() {
    Column {
        Text("Versión beta", color = Secondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Flatworm ejecuta Linux sin root con proot y un PTY real. Algunos agentes o binarios glibc pueden necesitar Debian. " +
                "Desinstalar el entorno borra el rootfs y los agentes, nunca tus proyectos.",
            color = Secondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
    }
}

@Composable
private fun BrokenEnvironmentPanel(error: String?, distro: Distro?) {
    FwPanel(contentPadding = PaddingValues(16.dp)) {
        Text(
            text = "El entorno${distro?.let { " ${it.shortName}" } ?: ""} instalado no responde",
            color = Danger,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = error ?: "La comprobación en vivo con proot ha fallado",
            color = Secondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Puedes reinstalarlo desde cero abajo; tus proyectos se conservan",
            color = Muted,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun DistroSection(state: FlatwormUiState, vm: FlatwormViewModel) {
    SectionLabel("Distribución base")
    Spacer(Modifier.height(8.dp))
    FwPanel(contentPadding = PaddingValues(0.dp)) {
        Distro.entries.forEachIndexed { index, distro ->
            DistroRow(
                distro = distro,
                selected = state.selectedDistro == distro,
                enabled = !state.install.running,
                onSelect = { vm.selectDistro(distro) },
            )
            if (index != Distro.entries.lastIndex) {
                HorizontalRule()
            }
        }
    }
}

@Composable
private fun DistroRow(distro: Distro, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) Surface2 else Color.Transparent)
            .clickable(enabled = enabled, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
                .clip(CircleShape)
                .border(1.5.dp, if (selected) Phosphor else Muted.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Phosphor))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(distro.displayName, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                if (distro == Distro.DEBIAN) {
                    Spacer(Modifier.width(8.dp))
                    Text("Recomendado", color = Secondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (distro == Distro.DEBIAN) "~150 MB · glibc y apt" else "~5 MB · musl y apk",
                color = Muted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (distro == Distro.DEBIAN) {
                    "Compatible con los instaladores oficiales de agentes"
                } else {
                    "Ideal para shell, Git y scripts; Antigravity CLI no está disponible"
                },
                color = Secondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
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
                fontSize = 12.sp,
            )
        },
    )
    Spacer(Modifier.height(8.dp))
    FwPanel(contentPadding = PaddingValues(0.dp)) {
        AgentCatalog.all.forEachIndexed { index, spec ->
            AgentCheckRow(
                spec = spec,
                distro = state.selectedDistro,
                checked = spec.id in state.selectedAgents && spec.supports(state.selectedDistro),
                enabled = !state.install.running,
                onToggle = { vm.toggleAgent(spec.id) },
            )
            if (index != AgentCatalog.all.lastIndex) {
                HorizontalRule()
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = "Cada agente cuenta como instalado solo si su binario existe, es ejecutable y responde a --version dentro del entorno",
        color = Muted,
        fontSize = 12.sp,
        lineHeight = 17.sp,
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = rowEnabled, onClick = onToggle)
            .padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = rowEnabled,
            colors = CheckboxDefaults.colors(
                checkedColor = Phosphor,
                checkmarkColor = Color(0xFF07130B),
                uncheckedColor = Muted,
                disabledCheckedColor = Muted.copy(alpha = 0.5f),
                disabledUncheckedColor = Muted.copy(alpha = 0.35f),
            ),
        )
        Spacer(Modifier.width(4.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = spec.title,
                color = if (rowEnabled) Ink else Muted.copy(alpha = 0.7f),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (!supported) {
                    "Requiere glibc; elige Debian para instalarlo"
                } else {
                    spec.tagline.trimEnd('.')
                },
                color = if (supported) Secondary else Muted,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun IncludedToolsSection(distro: Distro) {
    SectionLabel("Incluido en el entorno")
    Spacer(Modifier.height(8.dp))
    Text(
        text = if (distro == Distro.ALPINE) {
            "bash, git, curl, wget, python3, nodejs, npm, tar, jq, ripgrep, ssh y coreutils"
        } else {
            "bash, git, curl, wget, python3, tar, jq, ripgrep, ssh y coreutils. Node.js y npm se añaden solo si algún agente los necesita"
        },
        color = Secondary,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    )
    Spacer(Modifier.height(4.dp))
    Text(
        text = "El rootfs vive en el almacenamiento privado de la app; solo /root/projects se enlaza a tus carpetas",
        color = Muted,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    )
}

@Composable
private fun DeviceWarning() {
    val abi = remember { DeviceArch.current() }
    if (abi == null) {
        Text(
            text = "Esta arquitectura no está soportada por los binarios de proot incluidos (arm64, armhf, x86_64 y x86)",
            color = Danger,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ErrorPanel(message: String, log: List<String>, onDismiss: () -> Unit) {
    FwPanel(contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text("La instalación falló", color = Danger, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                Text(message, color = Secondary, fontSize = 13.sp, lineHeight = 19.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Se eliminó el rootfs parcial; puedes reintentar sin limpiar nada a mano",
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                if (log.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Últimas líneas del log (envíalas si el fallo continúa)",
                        color = Muted,
                        fontSize = 12.sp,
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
    FwPanel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Phosphor, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = installStepTitle(step),
                color = Ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            val fraction = (step as? InstallStep.Download)?.fraction
            if (fraction != null) {
                MonoText("${(fraction * 100).roundToInt()}%", color = Muted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        val fraction = (step as? InstallStep.Download)?.fraction
        val progressModifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp))
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = progressModifier,
                color = Phosphor,
                trackColor = Surface2,
            )
        } else {
            LinearProgressIndicator(
                modifier = progressModifier,
                color = Phosphor,
                trackColor = Surface2,
            )
        }
        Spacer(Modifier.height(16.dp))
        InstallLogBox(lines = state.install.log)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "El rootfs se descarga y extrae en el almacenamiento privado de la app",
                color = Muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = vm::cancelInstall) {
                Text("Cancelar", color = Secondary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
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
        modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp, max = 180.dp),
        color = ConsoleBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Border),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (visible.isEmpty()) {
                MonoText("Esperando salida…", color = Muted, fontSize = 11.sp)
            }
            visible.forEach { line ->
                val isError = line.startsWith("✗") || line.contains("falló", ignoreCase = true)
                MonoText(
                    text = line,
                    color = if (isError) Danger.copy(alpha = 0.9f) else Secondary,
                    fontSize = 11.sp,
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
        AgentPhase.INSTALLED -> "instalado"
        AgentPhase.FAILED -> "no quedó operativo"
    }
}

@Composable
private fun SetupFooter(state: FlatwormUiState, vm: FlatwormViewModel) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (state.bootAutostart || state.service.phase != ServicePhase.STOPPED) {
            ServicePill(status = state.service, onClick = vm::openServiceSheet)
        }
        Text("Sin root · proot y PTY real", color = Muted, fontSize = 12.sp)
    }
}
