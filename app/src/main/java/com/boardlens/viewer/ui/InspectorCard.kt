package com.boardlens.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.boardlens.viewer.R
import com.boardlens.viewer.core.BoardModel

@Composable
fun InspectorCard(
    board: BoardModel,
    component: Int,
    selectedPin: Int,
    highlightNet: Int,
    onClose: () -> Unit,
    onSelectPin: (Int) -> Unit,
    onHighlightNet: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Guarded rather than trusted: compSide and the CSR ranges below index
    // straight into per-component tables, and one bad index ends the process.
    if (component < 0 || component >= board.componentCount) return
    // CSR range instead of BoardRenderer.pinsOf(): pinsOf copies a fresh IntArray
    // on every call, and this card recomposes on each pin/net selection.
    val pinRange = board.compPinRange(component)
    val pinCount = pinRange.last - pinRange.first + 1
    // Read once; stringResource inside the row builder would run per row.
    val highlightLabel = stringResource(R.string.highlight_net)
    val side = when (board.compSide(component)) {
        BoardModel.SIDE_TOP -> stringResource(R.string.side_top)
        BoardModel.SIDE_BOTTOM -> stringResource(R.string.side_bottom)
        else -> stringResource(R.string.side_both)
    }

    Card(
        modifier = modifier.width(320.dp),
        // Opaque, and edged. A translucent card over the light canvas is nearly the
        // same colour as the board behind it, so the readout melted into the drawing
        // and the part name you had just picked was the hardest thing on screen.
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = board.compName(component),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            CloseButton(onClick = onClose, contentDescription = stringResource(R.string.close))
        }

        Text(
            // CSR count, not compPinCount: the pad list below is built from the
            // same range, and the subtitle has to agree with it. (The parser now
            // fills the dummy components' counts too, but the range is the
            // source of truth for what the card can actually show.)
            text = pluralStringResource(R.plurals.pin_count, pinCount, pinCount) +
                "  ·  $side  ·  " + if (board.compSmd(component)) "SMD" else "DIP",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp),
        )

        val mfg = board.compMfg(component)
        if (mfg.isNotEmpty()) {
            Text(
                text = mfg,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp),
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        // LazyColumn, not Column + verticalScroll. A scrollable Column composes
        // every child, so a BGA or a large IC put hundreds to thousands of Rows
        // (three Texts each) into the slot table on every selection change. That
        // is what the ANR traces show: the main thread inside InspectorCard's
        // recomposition, blowing the 5 s MotionEvent deadline.
        LazyColumn(
            modifier = Modifier
                .heightIn(max = 220.dp)
                .padding(horizontal = 6.dp),
        ) {
            items(count = pinCount, key = { board.compPinIndex[pinRange.first + it] }) { row ->
                val p = board.compPinIndex[pinRange.first + row]
                val net = board.pinNet[p]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectPin(p) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = board.pinNumber(p),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = if (p == selectedPin) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.width(52.dp),
                    )
                    Text(
                        text = if (net >= 0) board.netName(net) else "-",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (net == highlightNet && net >= 0) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (net >= 0) {
                        Text(
                            text = highlightLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable { onHighlightNet(net) }
                                .padding(4.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun EmptyBoardPrompt(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.no_board_loaded),
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.open_a_board_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onOpen) { Text(stringResource(R.string.open_board_file)) }
    }
}
