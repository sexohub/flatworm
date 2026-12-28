package dev.flatworm.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Icon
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
import dev.flatworm.app.ui.components.LogoGlyph
import dev.flatworm.app.ui.components.MonoText
import dev.flatworm.app.ui.components.SectionLabel
import dev.flatworm.app.ui.components.StatusDot
import dev.flatworm.app.ui.components.servicePhaseColor
import dev.flatworm.app.ui.components.servicePhaseLabel
import dev.flatworm.app.ui.theme.Amber
import dev.flatworm.app.ui.theme.Border
import dev.flatworm.app.ui.theme.BorderBright
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.Surface1
import dev.flatworm.app.ui.theme.Surface2
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bottom sheet with the boot-service state, its controls and the battery
 * restriction guide. Reachable from the status pill on every screen.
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
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoGlyph(32.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                MonoText("Servicio de arranque", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                MonoText("BOOT_COMPLETED → foreground service", color = Muted, fontSize = 10.sp)
            }
            TextButton(onClick = vm::dismissServiceSheet) {
                Text("Cerrar", color = Muted, fontWeight = FontWeight.SemiBold)
            }
        }

        // --- Current state -------------------------------------------------
        FwPanel(borderColor = phaseColor.copy(alpha = 0.45f), contentPadding = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(phaseColor, 10.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = servicePhaseLabel(state.service.phase),
                        color = phaseColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = state.service.message,
                        color = Ink.copy(alpha = 0.85f),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            MonoText("Último cambio: ${formatTimestamp(state.service.updatedAt)}", color = Muted, fontSize = 10.5.sp)
            MonoText(
                text = "Última comprobación real: ${formatTimestamp(state.service.lastHealthCheckAt)}",
                color = Muted,
                fontSize = 10.5.sp,
            )
            MonoText(
                text = "Último arranque detectado: ${formatTimestamp(state.service.lastBootAt)}",
                color = Muted,
                fontSize = 10.5.sp,
            )
            if (state.service.phase == ServicePhase.ERROR) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "El servicio sigue vivo, pero el entorno no pasó la comprobación. Abre Flatworm y revisa Sistema o reinstala el entorno.",
                    color = Amber,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }
        }

        // --- Autostart + actions -------------------------------------------
        FwPanel(contentPadding = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Iniciar al encender", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Lanza el servicio al recibir BOOT_COMPLETED y tras actualizar la app.",
                        color = Muted,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = state.bootAutostart,
                    onCheckedChange = vm::setBootAutostart,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = ConsoleBg,
                        checkedTrackColor = Phosphor,
                        checkedBorderColor = Phosphor,
                        uncheckedThumbColor = Muted,
                        uncheckedTrackColor = Surface2,
                        uncheckedBorderColor = Border,
                    ),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = vm::checkEnvironmentNow,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Phosphor, contentColor = ConsoleBg),
                ) {
                    Text("Comprobar ahora", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
                if (state.service.running) {
                    OutlinedButton(
                        onClick = vm::stopServiceNow,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        border = BorderStroke(1.dp, Border),
                    ) {
                        Text("Detener", color = Ink, fontSize = 12.5.sp)
                    }
                } else {
                    OutlinedButton(
                        onClick = vm::startServiceNow,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        border = BorderStroke(1.dp, Phosphor.copy(alpha = 0.5f)),
                    ) {
                        Text("Iniciar servicio", color = Phosphor, fontSize = 12.5.sp)
                    }
                }
            }
        }

        // --- Battery guide --------------------------------------------------
        FwPanel(contentPadding = PaddingValues(14.dp)) {
            SectionLabel("Batería y segundo plano")
            Spacer(Modifier.height(8.dp))
            val ignoring = state.batteryIgnoring
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(if (ignoring) Phosphor else Amber, 8.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        !state.batteryChecked -> "Comprobando restricciones de batería…"
                        ignoring -> "Sin restricciones de batería: el sistema puede mantener el proceso."
                        else -> "Optimización activa: Android puede matar Flatworm y tus agentes en segundo plano."
                    },
                    color = if (ignoring) Phosphor else Amber,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { BatteryHelper.requestIgnoreBatteryOptimizations(context) },
                    enabled = state.batteryChecked && !ignoring,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Phosphor,
                        contentColor = ConsoleBg,
                        disabledContainerColor = Surface2,
                        disabledContentColor = Muted,
                    ),
                ) {
                    Text("Permitir segundo plano", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { BatteryHelper.openAppDetails(context) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, Border),
                ) {
                    Text("Ajustes de la app", color = Ink, fontSize = 12.5.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
            GuideStep("1", "Pulsa «Permitir segundo plano» y elige «Sin restricciones» (o «Permitir siempre»).")
            GuideStep("2", "En Recientes, bloquea la tarjeta de Flatworm con el candado para que el sistema no la barra.")
            GuideStep("3", "Si tu fabricante tiene «Inicio automático» o «Autoarranque», actívalo para Flatworm.")
            GuideStep("4", "Tras reiniciar el móvil, abre Flatworm: el servicio debe mostrar «Activo».")
            BatteryHelper.manufacturerHint()?.let { hint ->
                Spacer(Modifier.height(10.dp))
                Text(
                    text = hint,
                    color = Ink.copy(alpha = 0.85f),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Surface2)
                        .border(1.dp, Border, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Ninguna app puede blindarse contra el killer de memoria de Android. El servicio en primer plano y la exención de batería reducen mucho las muertes, pero si el sistema mata el proceso las sesiones de terminal se cierran; tus proyectos y el rootfs permanecen.",
                color = Muted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

@Composable
private fun GuideStep(number: String, text: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        MonoText(number, color = Phosphor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Text(text = text, color = Muted, fontSize = 11.5.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
    }
}

private fun formatTimestamp(timestamp: Long?): String {
    if (timestamp == null || timestamp <= 0L) return "—"
    return SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(timestamp))
}
