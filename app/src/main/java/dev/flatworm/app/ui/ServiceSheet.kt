package dev.flatworm.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.flatworm.app.service.BatteryHelper
import dev.flatworm.app.service.ServicePhase
import dev.flatworm.app.ui.components.FwPanel
import dev.flatworm.app.ui.components.MonoText
import dev.flatworm.app.ui.components.StatusDot
import dev.flatworm.app.ui.components.servicePhaseColor
import dev.flatworm.app.ui.components.servicePhaseLabel
import dev.flatworm.app.ui.theme.Border
import dev.flatworm.app.ui.theme.BorderBright
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.Secondary
import dev.flatworm.app.ui.theme.Surface1
import dev.flatworm.app.ui.theme.Surface2
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bottom sheet with the boot-service state, its controls and the battery
 * restriction guide. Reachable from the status line on every screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServiceSheet(state: FlatwormUiState, vm: FlatwormViewModel) {
    if (!state.showServiceSheet) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = vm::dismissServiceSheet,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = Ink,
        dragHandle = { BottomSheetDefaults.DragHandle(color = BorderBright) },
    ) {
        ServiceSheetContent(state, vm)
    }
}

@Composable
private fun ServiceSheetContent(state: FlatwormUiState, vm: FlatwormViewModel) {
    val context = LocalContext.current
    val phaseColor = servicePhaseColor(state.service.phase)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Servicio de arranque", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("Se inicia al encender el dispositivo", color = Secondary, fontSize = 13.sp)
            }
            TextButton(onClick = vm::dismissServiceSheet) {
                Text("Cerrar", color = Secondary, fontWeight = FontWeight.Medium)
            }
        }

        // --- Current state -------------------------------------------------
        FwPanel(contentPadding = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(phaseColor, 8.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = servicePhaseLabel(state.service.phase),
                        color = Ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = state.service.message,
                        color = Secondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            MonoText("Actualizado ${formatTimestamp(state.service.updatedAt)}", color = Muted, fontSize = 12.sp)
            MonoText("Última comprobación ${formatTimestamp(state.service.lastHealthCheckAt)}", color = Muted, fontSize = 12.sp)
            MonoText("Último arranque ${formatTimestamp(state.service.lastBootAt)}", color = Muted, fontSize = 12.sp)
            if (state.service.phase == ServicePhase.ERROR) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "El servicio sigue activo, pero el entorno no pasó la comprobación. Revisa Sistema o reinstala el entorno",
                    color = Secondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }
        }

        // --- Autostart + actions -------------------------------------------
        FwPanel(contentPadding = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Iniciar al encender", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = "Lanza el servicio al recibir BOOT_COMPLETED y tras actualizar la app",
                        color = Secondary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = state.bootAutostart,
                    onCheckedChange = vm::setBootAutostart,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = ConsoleBg,
                        checkedTrackColor = Phosphor,
                        checkedBorderColor = Phosphor,
                        uncheckedThumbColor = Secondary,
                        uncheckedTrackColor = Surface2,
                        uncheckedBorderColor = BorderBright,
                    ),
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton(text = "Comprobar ahora", onClick = vm::checkEnvironmentNow)
                SecondaryButton(
                    text = if (state.service.running) "Detener" else "Iniciar servicio",
                    onClick = if (state.service.running) vm::stopServiceNow else vm::startServiceNow,
                )
            }
        }

        // --- Battery guide --------------------------------------------------
        FwPanel(contentPadding = PaddingValues(16.dp)) {
            Text("Batería y segundo plano", color = Secondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(10.dp))
            val ignoring = state.batteryIgnoring
            Row(verticalAlignment = Alignment.Top) {
                StatusDot(if (ignoring) Phosphor else dev.flatworm.app.ui.theme.Amber, 7.dp, Modifier.padding(top = 5.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    text = when {
                        !state.batteryChecked -> "Comprobando restricciones de batería…"
                        ignoring -> "Sin restricciones de batería: el sistema puede mantener el proceso"
                        else -> "Optimización activa: Android puede cerrar Flatworm y tus agentes en segundo plano"
                    },
                    color = Secondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton(
                    text = "Permitir segundo plano",
                    onClick = { BatteryHelper.requestIgnoreBatteryOptimizations(context) },
                    enabled = state.batteryChecked && !ignoring,
                )
                SecondaryButton(
                    text = "Ajustes de la app",
                    onClick = { BatteryHelper.openAppDetails(context) },
                )
            }
            Spacer(Modifier.height(16.dp))
            GuideStep("1", "Pulsa «Permitir segundo plano» y elige «Sin restricciones»")
            GuideStep("2", "En Recientes, bloquea la tarjeta de Flatworm con el candado")
            GuideStep("3", "Si tu fabricante tiene «Inicio automático», actívalo para Flatworm")
            GuideStep("4", "Tras reiniciar el móvil, abre Flatworm: el servicio debe figurar como activo")
            BatteryHelper.manufacturerHint()?.let { hint ->
                Spacer(Modifier.height(14.dp))
                Text("Ajuste de tu fabricante", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(2.dp))
                Text(hint, color = Secondary, fontSize = 13.sp, lineHeight = 19.sp)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Ninguna app puede evitar que Android cierre el proceso por falta de memoria. El servicio en primer plano y la exención de batería lo hacen mucho menos probable; si ocurre, las sesiones de terminal se cierran y tus proyectos y el rootfs permanecen",
                color = Muted,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Ink,
            contentColor = ConsoleBg,
            disabledContainerColor = Surface2,
            disabledContentColor = Muted,
        ),
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        border = BorderStroke(1.dp, BorderBright),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Ink),
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun GuideStep(number: String, text: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        MonoText(number, color = Muted, fontSize = 12.sp, modifier = Modifier.width(18.dp))
        Text(text = text, color = Secondary, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
    }
}

private fun formatTimestamp(timestamp: Long?): String {
    if (timestamp == null || timestamp <= 0L) return "—"
    return SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(timestamp))
}
