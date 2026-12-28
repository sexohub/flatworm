package dev.flatworm.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.flatworm.app.opencode.OpenCodeServerState
import dev.flatworm.app.opencode.OpenCodeServerStatus
import dev.flatworm.app.opencode.QrCodeEncoder
import dev.flatworm.app.ui.components.FwChip
import dev.flatworm.app.ui.components.FwPanel
import dev.flatworm.app.ui.components.FwPrimaryButton
import dev.flatworm.app.ui.components.FwSecondaryButton
import dev.flatworm.app.ui.components.MonoText
import dev.flatworm.app.ui.components.StatusDot
import dev.flatworm.app.ui.theme.Amber
import dev.flatworm.app.ui.theme.Border
import dev.flatworm.app.ui.theme.BorderBright
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Danger
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Info
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.Secondary
import dev.flatworm.app.ui.theme.Surface2

/**
 * Nightly panel inside the service sheet: OpenCode V2 LAN server status, URL,
 * boot opt-in, pairing (QR + copyable one-time link) and a clean stop control.
 * LAN-only by construction: no remote/OpenTunnel controls exist here.
 */
@Composable
fun OpenCodeServerPanel(state: FlatwormUiState, vm: FlatwormViewModel) {
    val context = LocalContext.current
    val server = state.openCodeServer
    val pair = state.openCodePair
    val active = server.state == OpenCodeServerState.ACTIVO

    FwPanel(contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(openCodeStateColor(server.state), 8.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Servidor OpenCode",
                    color = Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = openCodeStateLabel(server.state),
                    color = Secondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = server.message,
            color = Secondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        server.activeUrl?.let { url ->
            Spacer(Modifier.height(12.dp))
            Surface(
                color = ConsoleBg,
                shape = RoundedCornerShape(10.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Border),
            ) {
                SelectionContainer {
                    MonoText(
                        text = url,
                        color = Ink,
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Solo en tu red Wi-Fi local · acceso remoto desactivado",
                color = Muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Servidor OpenCode al encender",
                    color = Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "Arranca OpenCode V2 con el móvil y lo deja disponible solo en la Wi-Fi local",
                    color = Secondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = state.openCodeAutostart,
                onCheckedChange = vm::setOpenCodeAutostart,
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
            FwPrimaryButton(
                text = if (pair.loading) "Generando enlace…" else "Emparejar dispositivo",
                onClick = vm::generateOpenCodePair,
                enabled = active && !pair.loading,
            )
            FwSecondaryButton(
                text = "Detener servidor",
                onClick = vm::stopOpenCodeServer,
                enabled = state.openCodeAutostart,
            )
        }

        if (pair.loading) {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), color = Phosphor, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Generando un enlace de un solo uso…", color = Secondary, fontSize = 13.sp)
            }
        } else {
            pair.error?.let { error ->
                Spacer(Modifier.height(12.dp))
                Text(error, color = Danger, fontSize = 13.sp, lineHeight = 19.sp)
            }
            if (pair.expired && pair.link == null && pair.error == null) {
                Spacer(Modifier.height(12.dp))
                Text("El enlace caducó; genera uno nuevo para emparejar otro dispositivo", color = Secondary, fontSize = 13.sp, lineHeight = 19.sp)
            }
            pair.link?.let { link ->
                Spacer(Modifier.height(16.dp))
                PairLinkBlock(
                    link = link,
                    onCopy = { copyPairLink(context, link, vm) },
                    onRegenerate = vm::generateOpenCodePair,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = "Mientras está activo mantiene la Wi-Fi y la CPU despiertas (WakeLock parcial + WifiLock): consume batería. " +
                "La contraseña del servicio es aleatoria y se guarda en las preferencias privadas de la app",
            color = Muted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun PairLinkBlock(
    link: String,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
) {
    Column {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            PairQr(link)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Escanea el QR o abre el enlace en otro dispositivo conectado a la misma Wi-Fi",
            color = Secondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.height(8.dp))
        Surface(
            color = ConsoleBg,
            shape = RoundedCornerShape(10.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Border),
        ) {
            SelectionContainer {
                MonoText(
                    text = link,
                    color = Ink,
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Un solo uso · caduca en 5 minutos",
            color = Muted,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FwChip(text = "Copiar enlace", onClick = onCopy)
            FwChip(text = "Generar otro", onClick = onRegenerate)
        }
    }
}

@Composable
private fun PairQr(link: String) {
    val bitmap = remember(link) { buildQrBitmap(link, 520) }
    if (bitmap != null) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color.White,
            border = androidx.compose.foundation.BorderStroke(1.dp, Border),
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Código QR del enlace de emparejamiento",
                filterQuality = FilterQuality.None,
                modifier = Modifier.padding(12.dp).size(216.dp),
            )
        }
    }
}

private fun buildQrBitmap(link: String, sizePx: Int): Bitmap? {
    val matrix = QrCodeEncoder.encode(link, sizePx) ?: return null
    val height = matrix.size
    val width = matrix.firstOrNull()?.size ?: return null
    if (width <= 0 || height <= 0) return null
    val dark = 0xFF0B0D14.toInt()
    val light = 0xFFFFFFFF.toInt()
    val pixels = IntArray(width * height) { index ->
        val x = index % width
        val y = index / width
        if (matrix[y][x]) dark else light
    }
    return runCatching { Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888) }.getOrNull()
}

private fun copyPairLink(context: Context, link: String, vm: FlatwormViewModel) {
    val copied = runCatching {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return@runCatching false
        clipboard.setPrimaryClip(ClipData.newPlainText("Emparejamiento OpenCode", link))
        true
    }.getOrDefault(false)
    vm.postNotice(if (copied) "Enlace copiado" else "No se pudo copiar el enlace")
}

private fun openCodeStateColor(state: OpenCodeServerState): Color = when (state) {
    OpenCodeServerState.ACTIVO -> Phosphor
    OpenCodeServerState.INICIANDO -> Info
    OpenCodeServerState.ESPERANDO_WIFI -> Amber
    OpenCodeServerState.ERROR -> Danger
    OpenCodeServerState.DETENIDO -> Muted
}

private fun openCodeStateLabel(state: OpenCodeServerState): String = when (state) {
    OpenCodeServerState.ACTIVO -> "Activo"
    OpenCodeServerState.INICIANDO -> "Iniciando"
    OpenCodeServerState.ESPERANDO_WIFI -> "En espera de Wi-Fi"
    OpenCodeServerState.ERROR -> "Error"
    OpenCodeServerState.DETENIDO -> "Detenido"
}
