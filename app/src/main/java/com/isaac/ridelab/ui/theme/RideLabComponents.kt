package com.isaac.ridelab.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

object RideSpacing {
    val page = 24.dp
    val section = 24.dp
    val gap = 12.dp
}

@Composable
fun RideLabCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    accentGlow: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)
    val borderColor = if (eInk) Color.Black else accentGlow?.copy(alpha = 0.28f) ?: MaterialTheme.colorScheme.onSurface.copy(alpha = .08f)
    val border = BorderStroke(if (eInk) 2.dp else 1.dp, borderColor)
    val innerModifier = if (accentGlow != null && !eInk) {
        Modifier.fillMaxWidth().background(
            Brush.verticalGradient(
                listOf(accentGlow.copy(alpha = 0.13f), accentGlow.copy(alpha = 0.02f), Color.Transparent)
            )
        ).padding(contentPadding)
    } else {
        Modifier.padding(contentPadding)
    }
    val shape = if (eInk) RoundedCornerShape(4.dp) else RoundedCornerShape(18.dp)
    if (onClick == null) Card(modifier, shape = shape, colors = colors,
        border = border, elevation = CardDefaults.cardElevation(0.dp)) {
        Column(innerModifier, content = content)
    } else Card(onClick, modifier, shape = shape, colors = colors,
        border = border, elevation = CardDefaults.cardElevation(0.dp)) {
        Column(innerModifier, content = content)
    }
}

@Composable
fun InkActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = true,
    shape: Shape = MaterialTheme.shapes.small,
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = androidx.compose.runtime.remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val black = Color.Black
    val white = Color.White
    val lightGray = Color(0xFFCCCCCC)
    val darkGray = Color(0xFF555555)
    val background = when {
        !enabled -> lightGray
        pressed -> if (filled) white else black
        filled -> black
        else -> white
    }
    val contentColor = when {
        !enabled -> darkGray
        pressed -> if (filled) black else white
        filled -> white
        else -> black
    }
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = shape,
        color = background,
        contentColor = contentColor,
        border = BorderStroke(2.dp, if (enabled) black else darkGray),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
        interactionSource = interactionSource,
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
fun RideAlertDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    val shape = if (eInk) RoundedCornerShape(4.dp) else MaterialTheme.shapes.extraLarge
    val dialogModifier = if (eInk) {
        modifier
            .background(Color.White, shape)
            .border(2.dp, Color.Black, shape)
            .padding(2.dp)
    } else {
        modifier
    }
    val styledConfirmButton: @Composable () -> Unit = {
        if (eInk) InkDialogAction(confirmButton) else confirmButton()
    }
    val styledDismissButton: (@Composable () -> Unit)? = dismissButton?.let { action ->
        {
            if (eInk) InkDialogAction(action) else action()
        }
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = dialogModifier,
        confirmButton = styledConfirmButton,
        dismissButton = styledDismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = shape,
        containerColor = if (eInk) Color.White else AlertDialogDefaults.containerColor,
        tonalElevation = 0.dp,
        properties = properties,
    )
}

@Composable
private fun InkDialogAction(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.defaultMinSize(minWidth = 64.dp, minHeight = 48.dp),
        shape = RoundedCornerShape(4.dp),
        color = Color.White,
        contentColor = Color.Black,
        border = BorderStroke(2.dp, Color.Black),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    pulse: Boolean = false,
    activeColor: Color = MaterialTheme.colorScheme.primary
) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    val color by animateColorAsState(
        if (active) (if (eInk) Color.Black else activeColor) else (if (eInk) Color(0xFF555555) else MaterialTheme.colorScheme.onSurfaceVariant),
        animationSpec = if (eInk) snap() else tween(200), label = "StatusColor")
    Surface(
        modifier,
        shape = if (eInk) RoundedCornerShape(4.dp) else CircleShape,
        color = if (eInk) {
            if (active) Color(0xFFCCCCCC) else Color.White
        } else color.copy(alpha = if (active) .14f else .08f),
        border = BorderStroke(
            if (eInk) 1.5.dp else 1.dp,
            if (eInk) color else color.copy(alpha = if (active) .24f else .08f),
        ),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (active && pulse && !eInk) {
                val transition = rememberInfiniteTransition(label = "StatusPulse")
                val haloScale by transition.animateFloat(
                    initialValue = 1f, targetValue = 2.1f,
                    animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Restart),
                    label = "PulseScale"
                )
                val haloAlpha by transition.animateFloat(
                    initialValue = 0.55f, targetValue = 0f,
                    animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Restart),
                    label = "PulseAlpha"
                )
                Box(Modifier.size(8.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(6.dp).scale(haloScale).background(color.copy(alpha = haloAlpha), CircleShape))
                    Box(Modifier.size(6.dp).background(color, CircleShape))
                }
            } else {
                Surface(Modifier.size(6.dp), CircleShape, color = color) {}
            }
            Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = color)
        }
    }
}

@Composable
fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    Surface(modifier, shape = RoundedCornerShape(16.dp),
        color = if (eInk) Color.White else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(if (eInk) 1.5.dp else 1.dp,
            if (eInk) Color.Black else MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MetricValueText(value)
        }
    }
}

@Composable
fun SettingRow(label: String, value: String, onClick: () -> Unit) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    val interactionSource = androidx.compose.runtime.remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = if (eInk) RoundedCornerShape(4.dp) else MaterialTheme.shapes.small,
        color = if (eInk && pressed) Color(0xFFCCCCCC) else Color.Transparent,
        border = if (eInk) BorderStroke(1.5.dp, Color.Black) else null,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
        }
    }
}
