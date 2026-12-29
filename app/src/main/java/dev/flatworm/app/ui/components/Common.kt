package dev.flatworm.app.ui.components

import androidx.compose.foundation.Image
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.flatworm.app.R
import dev.flatworm.app.service.ServicePhase
import dev.flatworm.app.service.ServiceStatus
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
import dev.flatworm.app.ui.theme.Surface1
import dev.flatworm.app.ui.theme.Surface2

/** The real app mark: the user's clay worm tile. */
@Composable
fun LogoGlyph(size: Dp = 40.dp) {
    Image(
        painter = painterResource(R.drawable.ic_brand),
        contentDescription = null,
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.24f)),
    )
}

/** Monospace is reserved for technical meta: paths, versions, counts, keys. */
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

/** Flat card: surface step + hairline, no glow, no colored borders. */
@Composable
fun FwPanel(
    modifier: Modifier = Modifier,
    borderColor: Color = Border,
    background: Color = Surface1,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = background,
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/** Sentence-case section label; no uppercase, no wide tracking. */
@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            color = Secondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

/** Primary action on the ink ramp: off-white fill with dark text, 10dp radius. */
@Composable
fun FwPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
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

/** Secondary action: hairline outline over the passive surface. */
@Composable
fun FwSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        border = BorderStroke(1.dp, if (enabled) BorderBright else Border),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = Ink,
            disabledContentColor = Muted,
        ),
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** Quiet inline tag: plain text in the given color, no pill or border. */
@Composable
fun Tag(text: String, color: Color = Muted, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier,
    )
}

@Composable
fun StatusDot(color: Color, size: Dp = 6.dp, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(size).clip(CircleShape).background(color))
}

/** Compact secondary control: 8dp radius, raised neutral, accent only when selected. */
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
    val shape = RoundedCornerShape(8.dp)
    val contentColor = when {
        !enabled -> Muted.copy(alpha = 0.5f)
        danger -> Danger
        selected -> Ink
        else -> Ink.copy(alpha = 0.86f)
    }
    val borderColor = when {
        !enabled -> Border
        danger -> Border
        selected -> Phosphor.copy(alpha = 0.65f)
        else -> Border
    }
    Row(
        modifier = modifier
            .clip(shape)
            .background(Surface2)
            .border(1.dp, borderColor, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(16.dp))
        }
        Text(
            text = text,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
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

/** Quiet inline status: colored dot + short text. No pill. */
@Composable
fun ServicePill(status: ServiceStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = servicePhaseColor(status.phase)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatusDot(color, 6.dp)
        Text(
            text = when (status.phase) {
                ServicePhase.ACTIVE -> "Servicio activo"
                ServicePhase.STARTING -> "Servicio iniciando"
                ServicePhase.WAITING -> "Servicio en espera"
                ServicePhase.ERROR -> "Servicio con error"
                ServicePhase.STOPPED -> "Servicio detenido"
            },
            color = Secondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}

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
        textContentColor = Secondary,
        shape = RoundedCornerShape(14.dp),
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
                color = Ink,
            )
        },
        text = {
            Text(
                text = message,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = Secondary,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = confirmLabel,
                    color = if (destructive) Danger else Phosphor,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = if (dismissLabel != null) {
            {
                TextButton(onClick = onDismiss) {
                    Text(dismissLabel, color = Secondary)
                }
            }
        } else {
            null
        },
    )
}

@Composable
fun FwTextInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmLabel: String,
    validate: (String) -> String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    hint: String? = "Se cerrarán las sesiones abiertas de este proyecto",
) {
    var value by rememberSaveable(initialValue) { mutableStateOf(initialValue) }
    var touched by rememberSaveable(initialValue) { mutableStateOf(false) }
    val error = validate(value)
    val shownError: String? = if (error != null && (touched || value.isNotEmpty() || initialValue.isNotEmpty())) error else null
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface1,
        titleContentColor = Ink,
        textContentColor = Secondary,
        shape = RoundedCornerShape(14.dp),
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.SemiBold,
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
                    textStyle = TextStyle(fontSize = 14.sp, color = Ink),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (error == null) onConfirm(value.trim()) }),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Phosphor,
                        unfocusedBorderColor = BorderBright,
                        cursorColor = Phosphor,
                        focusedLabelColor = Secondary,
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
                } else if (initialValue.isNotEmpty() && hint != null) {
                    Text(
                        text = hint,
                        color = Muted,
                        fontSize = 12.sp,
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
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = Secondary)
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

@Composable
fun InfoLine(label: String, value: String, valueColor: Color = Ink) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = Secondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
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
