package com.boardlens.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.boardlens.viewer.R
import com.boardlens.viewer.core.BoardModel
import com.boardlens.viewer.core.MeasurePoint
import com.boardlens.viewer.core.Measurement
import java.util.Locale

/**
 * The readout for a measurement: distance in millimetres and mils, the X and Y
 * separation, and the edge-to-edge gap between the two pads.
 *
 * The gap is the part Trace and OpenBoardView do not give you. Two pads whose
 * centres are 1 mm apart with 0.4 mm of copper either side are 0.2 mm apart, and
 * that is the clearance a solder bridge has to cross.
 */
@Composable
fun MeasureCard(
    board: BoardModel,
    from: MeasurePoint,
    to: MeasurePoint?,
    onClear: () -> Unit,
    onClose: () -> Unit,
    /** Mils first, millimetres second. The other unit is always shown as well. */
    milsPrimary: Boolean = false,
    modifier: Modifier = Modifier,
) {
    // Read once; describeEnd runs per end.
    val freePoint = stringResource(R.string.measure_free_point)
    Card(
        modifier = modifier.width(320.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.measure),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClear) {
                Text(stringResource(R.string.measure_clear))
            }
            CloseButton(onClick = onClose, contentDescription = stringResource(R.string.close))
        }

        Column(modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp)) {
            if (to == null) {
                Text(
                    text = describeEnd(board, from, freePoint),
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = stringResource(R.string.measure_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                return@Column
            }

            val m = Measurement(from, to, board)
            // One unit leads, the other follows: repair techs read one, datasheets
            // are written in the other, and making the user convert is rude.
            val primary = if (milsPrimary)
                stringResource(R.string.measure_distance_mils, fixed(m.centreMils, 1))
            else
                stringResource(R.string.measure_distance, fixed(m.centreMm, 3))
            val secondary = if (milsPrimary)
                stringResource(R.string.measure_distance, fixed(m.centreMm, 3))
            else
                stringResource(R.string.measure_distance_mils, fixed(m.centreMils, 1))
            Text(
                text = primary,
                style = MaterialTheme.typography.titleLarge,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = secondary,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(
                    R.string.measure_delta,
                    fixed(if (milsPrimary) m.dxMm / Measurement.MIL else m.dxMm, 3),
                    fixed(if (milsPrimary) m.dyMm / Measurement.MIL else m.dyMm, 3),
                    fixed(m.angleDeg, 1),
                ),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (m.hasGap) {
                val gap = if (milsPrimary) m.gapMils else m.gapMm
                Text(
                    text = if (m.gapMm < 0f)
                        stringResource(
                            if (milsPrimary) R.string.measure_overlap_mils else R.string.measure_overlap,
                            fixed(-gap, 3),
                        )
                    else
                        stringResource(
                            if (milsPrimary) R.string.measure_gap_mils else R.string.measure_gap,
                            fixed(gap, 3),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (m.gapMm < 0f) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            EndRow("A", describeEnd(board, from, freePoint))
            EndRow("B", describeEnd(board, to, freePoint))
        }
    }
}

@Composable
private fun EndRow(name: String, description: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * What one end of the measurement is sitting on: part, pad and net. A free point
 * says so, because a distance measured to bare board is a different claim than one
 * measured pad to pad.
 */
private fun describeEnd(board: BoardModel, point: MeasurePoint, freePoint: String): String {
    if (!point.snapped) return freePoint
    val p = point.pin
    if (p !in 0 until board.pinCount) return freePoint

    val owner = board.pinComp[p]
    val part = if (owner in 0 until board.componentCount && !board.compDummy(owner))
        board.compName(owner) else null
    val pad = board.pinName(p).ifEmpty { board.pinNumber(p) }
    val net = board.pinNet[p].let {
        if (it in 0 until board.netCount) board.netName(it) else ""
    }

    val bits = mutableListOf<String>()
    part?.let { bits.add(it) }
    if (pad.isNotEmpty()) bits.add("pad $pad")
    if (board.pinVia(p)) bits.add("via")
    if (net.isNotEmpty()) bits.add(net)
    return if (bits.isEmpty()) "pad" else bits.joinToString(" · ")
}

/** Fixed decimals, always with a dot: the readout is monospace and comparable. */
internal fun fixed(value: Float, decimals: Int): String =
    String.format(Locale.US, "%.${decimals}f", value)
