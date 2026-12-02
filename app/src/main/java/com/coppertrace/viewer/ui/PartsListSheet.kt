package com.coppertrace.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.coppertrace.viewer.R
import com.coppertrace.viewer.core.BoardModel

private const val MAX_ROWS = 1500

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PartsListSheet(
    board: BoardModel,
    query: String,
    onQueryChange: (String) -> Unit,
    selectedComponent: Int,
    highlightNet: Int,
    onPickComponent: (Int) -> Unit,
    onPickNet: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    text = { Text(stringResource(R.string.tab_parts)) },
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = { Text(stringResource(R.string.tab_nets)) },
                )
            }

            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(8.dp))

            if (tab == 0) {
                val matches = remember(board, query) { matchComponents(board, query) }
                ListSummary(shown = matches.size, total = board.componentCount)
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                    items(matches) { index ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPickComponent(index) }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = board.compName(index),
                                style = MaterialTheme.typography.bodyLarge,
                                fontFamily = FontFamily.Monospace,
                                color = if (index == selectedComponent) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = pluralStringResource(R.plurals.pin_count, board.compPinCount[index], board.compPinCount[index]),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                val matches = remember(board, query) { matchNets(board, query) }
                ListSummary(shown = matches.size, total = board.netCount)
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                    items(matches) { index ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPickNet(index) }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = board.netName(index),
                                style = MaterialTheme.typography.bodyLarge,
                                fontFamily = FontFamily.Monospace,
                                color = if (index == highlightNet) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = pluralStringResource(R.plurals.pin_count, board.netPinCount[index], board.netPinCount[index]),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ListSummary(shown: Int, total: Int) {
    Text(
        text = if (shown >= total) "$total" else "$shown of $total",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun matchComponents(board: BoardModel, query: String): List<Int> {
    val q = query.trim().lowercase()
    val out = ArrayList<Int>()
    for (i in 0 until board.componentCount) {
        if (board.compDummy(i)) continue
        if (q.isEmpty() || board.compName(i).lowercase().contains(q)) {
            out.add(i)
            if (out.size >= MAX_ROWS) break
        }
    }
    return out
}

private fun matchNets(board: BoardModel, query: String): List<Int> {
    val q = query.trim().lowercase()
    val out = ArrayList<Int>()
    for (i in 0 until board.netCount) {
        if (q.isEmpty() || board.netName(i).lowercase().contains(q)) {
            out.add(i)
            if (out.size >= MAX_ROWS) break
        }
    }
    return out
}
