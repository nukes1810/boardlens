package com.coppertrace.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Square button used for the floating board controls (fit, rotate, side, ...).
 *
 * These sit on top of the board, so they are drawn as a solid tile with a visible
 * edge. A translucent tile over a light canvas is the one place where a control
 * stops reading as a control: on the near-white board a semi-transparent light
 * button is the same colour as the board behind it and looks like a blank patch
 * rather than something to press.
 */
@Composable
fun ControlButton(
    onClick: () -> Unit,
    label: String,
    contentDescription: String,
    active: Boolean = false,
) {
    ControlBox(onClick = onClick, contentDescription = contentDescription, active = active) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** [ControlButton] with a vector icon instead of a glyph, for the icons that a text character cannot express. */
@Composable
fun ControlIconButton(
    onClick: () -> Unit,
    iconRes: Int,
    contentDescription: String,
    active: Boolean = false,
) {
    ControlBox(onClick = onClick, contentDescription = contentDescription, active = active) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = if (active) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun ControlBox(
    onClick: () -> Unit,
    contentDescription: String,
    active: Boolean,
    content: @Composable () -> Unit,
) {
    val background: Color = if (active) MaterialTheme.colorScheme.primaryContainer
    else MaterialTheme.colorScheme.surface
    val edge: Color = if (active) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier = Modifier
            .size(46.dp)
            .background(background, MaterialTheme.shapes.small)
            .border(1.dp, edge, MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
        content = { content() },
    )
}

/** Compact "✕" used to dismiss the inspector card. */
@Composable
fun CloseButton(onClick: () -> Unit, contentDescription: String) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "✕",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * A layer switch in the bottom bar.
 *
 * These used to be square buttons in the control column, where each one cost 46 dp
 * of board. A chip costs a line of the bar, which is already there, and the bar is
 * opaque so an off chip is still readable against it.
 */
@Composable
fun LayerChip(
    onClick: () -> Unit,
    label: String,
    active: Boolean,
) {
    val background = if (active) MaterialTheme.colorScheme.primaryContainer
    else MaterialTheme.colorScheme.surfaceVariant
    val foreground = if (active) MaterialTheme.colorScheme.onPrimaryContainer
    else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = Modifier
            .background(background, MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp)
            .semantics { this.contentDescription = label },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = foreground,
            maxLines = 1,
        )
    }
}
