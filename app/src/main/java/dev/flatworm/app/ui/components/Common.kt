package dev.flatworm.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.flatworm.app.service.ServicePhase
import dev.flatworm.app.service.ServiceStatus
import dev.flatworm.app.ui.theme.Amber
import dev.flatworm.app.ui.theme.Border
import dev.flatworm.app.ui.theme.ConsoleBg
import dev.flatworm.app.ui.theme.Danger
import dev.flatworm.app.ui.theme.Ink
import dev.flatworm.app.ui.theme.Info
import dev.flatworm.app.ui.theme.Muted
import dev.flatworm.app.ui.theme.Phosphor
import dev.flatworm.app.ui.theme.Surface1
import dev.flatworm.app.ui.theme.Surface2

/** The ">_" mark used as Flatworm's console logo. */
@Composable
fun LogoGlyph(size: Dp = 44.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.26f))
            .background(ConsoleBg)
            .border(1.dp, Phosphor.copy(alpha = 0.55f), RoundedCornerShape(size * 0.26f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = ">_",
            color = Phosphor,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.40f).sp,
        )
    }
}

@Composable
fun MonoText(
    text: String,
    color: Color = Ink,
    fontSize: TextUnit = 12.sp,
    fontWeight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    letterSpacing: TextUnit = TextUnit.Unspecified,
) {
    Text(
        text = text,
        color = color,
        fontFamily = FontFamily.Monospace,
        fontSize = fontSize,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
fun FwPanel(
    modifier: Modifier = Modifier,
    borderColor: Color = Border,
    background: Color = Surface1,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = background,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text.uppercase(),
            color = Muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.6.sp,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
fun Tag(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        )
    }
}

@Composable
fun StatusDot(color: Color, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(size).clip(CircleShape).background(color))
}

@Composable
fun FwChip(
    text: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    danger: Boolean = false,
    icon: ImageVector? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = if (danger) Danger else Phosphor
    val background = when {
        selected -> accent.copy(alpha = 0.16f)
        else -> Surface2
    }
    val borderColor = when {
        selected -> accent
        danger -> Danger.copy(alpha = 0.45f)
        else -> Border
    }
    val contentColor = when {
        !enabled -> Muted.copy(alpha = 0.5f)
        selected -> accent
        danger -> Danger
        else -> Ink
    }
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .clip(shape)
            .background(background)
            .border(1.dp, borderColor, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(15.dp))
        }
        Text(
            text = text,
            color = contentColor,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

fun servicePhaseColor(phase: ServicePhase): Color = when (phase) {
    ServicePhase.ACTIVE -> Phosphor
    ServicePhase.STARTING -> Info
    ServicePhase.WAITING -> Amber
    ServicePhase.ERROR -> Danger
    ServicePhase.STOPPED -> Muted
}

fun servicePhaseLabel(phase: ServicePhase): String = when (phase) {
    ServicePhase.ACTIVE -> "Activo"
    ServicePhase.STARTING -> "Iniciando"
    ServicePhase.WAITING -> "En espera"
    ServicePhase.ERROR -> "Error"
    ServicePhase.STOPPED -> "Detenido"
}

@Composable
fun ServicePill(status: ServiceStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = servicePhaseColor(status.phase)
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .clip(shape)
            .background(Surface2)
            .border(1.dp, color.copy(alpha = 0.45f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatusDot(color, 7.dp)
        Text(
            text = "Servicio: ${servicePhaseLabel(status.phase)}",
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Material3 confirm dialog styled as a console panel. */
@Composable
fun FwConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    dismissLabel: String? = "Cancelar",
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface1,
        titleContentColor = Ink,
        textContentColor = Muted,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                text = title,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = Ink,
            )
        },
        text = {
            Text(
                text = message,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = Muted,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = confirmLabel,
                    color = if (destructive) Danger else Phosphor,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = if (dismissLabel != null) {
            {
                TextButton(onClick = onDismiss) {
                    Text(dismissLabel, color = Muted)
                }
            }
        } else {
            null
        },
    )
}

/**
 * Dialog with one text field and live validation. Used for creating and
 * renaming projects; invalid names never reach the file system.
 */
@Composable
fun FwTextInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmLabel: String,
    validate: (String) -> String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by rememberSaveable(initialValue) { mutableStateOf(initialValue) }
    var touched by rememberSaveable(initialValue) { mutableStateOf(false) }
    val error = validate(value)
    // For a fresh name, stay quiet until the user types something (or a rename
    // starts from a non-empty value and gets cleared).
    val shownError: String? = if (error != null && (touched || value.isNotEmpty() || initialValue.isNotEmpty())) error else null
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface1,
        titleContentColor = Ink,
        textContentColor = Muted,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                text = title,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = Ink,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = {
                        value = it
                        touched = true
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    label = { Text(label, fontSize = 12.sp) },
                    singleLine = true,
                    isError = shownError != null,
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = Ink),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (error == null) onConfirm(value.trim()) }),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Phosphor,
                        unfocusedBorderColor = Border,
                        cursorColor = Phosphor,
                        focusedLabelColor = Phosphor,
                        unfocusedLabelColor = Muted,
                        focusedContainerColor = ConsoleBg,
                        unfocusedContainerColor = ConsoleBg,
                        errorBorderColor = Danger,
                        errorLabelColor = Danger,
                        errorContainerColor = ConsoleBg,
                    ),
                )
                if (shownError != null) {
                    Text(text = shownError, color = Danger, fontSize = 12.sp)
                } else if (initialValue.isNotEmpty()) {
                    Text(
                        text = "Se cerrarán las sesiones abiertas de este proyecto.",
                        color = Muted,
                        fontSize = 11.5.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value.trim()) },
                enabled = error == null,
            ) {
                Text(
                    text = confirmLabel,
                    color = if (error == null) Phosphor else Muted.copy(alpha = 0.5f),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = Muted)
            }
        },
    )
}

@Composable
fun HorizontalRule(color: Color = Border) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color),
    )
}

/** Small inline row used on cards: icon/label on the left, value on the right. */
@Composable
fun InfoLine(label: String, value: String, valueColor: Color = Ink) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = Muted, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            color = valueColor,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
