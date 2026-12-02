package com.coppertrace.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.coppertrace.viewer.R
import com.coppertrace.viewer.core.BoardModel
import com.coppertrace.viewer.core.MeasurePoint
import com.coppertrace.viewer.core.Measurement
import com.coppertrace.viewer.core.ViewSettings
import com.coppertrace.viewer.render.BoardCanvas
import com.coppertrace.viewer.render.BoardPalette
import com.coppertrace.viewer.render.BoardRenderer
import com.coppertrace.viewer.render.Viewport
import com.coppertrace.viewer.viewmodel.BoardViewModel
import com.coppertrace.viewer.viewmodel.LoadState
import java.util.Locale
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardScreen(viewModel: BoardViewModel, onOpenFile: () -> Unit) {
    val board = viewModel.board

    // Canvas scheme and layer switches are the user's, remembered between runs:
    // nobody wants to re-tune the view every time a board opens.
    val context = LocalContext.current
    val settings = remember(context) { ViewSettings(context) }
    var lightCanvas by remember { mutableStateOf(settings.lightCanvas) }
    val palette = if (lightCanvas) BoardPalette.Light else BoardPalette.Dark

    val viewport = remember { Viewport() }
    val revision = remember { mutableIntStateOf(0) }

    // Selection is keyed to the board instance on purpose. Resetting it from a
    // LaunchedEffect instead leaves one frame composed against the new board with
    // the previous board's indices, and that is how this crashed on a real phone:
    // ArrayIndexOutOfBoundsException length=4 index=269 in BoardModel.compSide,
    // reached from InspectorCard.
    val selection = remember(board) { BoardSelection() }
    var showPartsSheet by remember { mutableStateOf(false) }
    var showLicences by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var showPins by remember { mutableStateOf(settings.showPins) }
    var showLabels by remember { mutableStateOf(settings.showLabels) }
    var showCopper by remember { mutableStateOf(settings.showCopper) }
    var showPours by remember { mutableStateOf(settings.showPours) }

    // Measure mode: taps place the ends of a dimension instead of selecting a
    // part. The points are keyed to the board instance like the selection, because
    // a MeasurePoint holds a pin index into this board's tables.
    var measureMode by remember { mutableStateOf(false) }
    var measureFrom by remember(board) { mutableStateOf<MeasurePoint?>(null) }
    var measureTo by remember(board) { mutableStateOf<MeasurePoint?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    // The distance printed on the board next to the dimension line. It is
    // board-space, so it does not change while panning or zooming, and it is
    // remembered so the draw loop does not allocate a string per frame. The units
    // come from the same string resource as the card, so the two can never disagree.
    val distanceText = stringResource(R.string.measure_distance)
    val measureReadout = remember(measureFrom, measureTo, board, distanceText) {
        val a = measureFrom
        val b = measureTo
        if (a == null || b == null || board == null) null
        else String.format(Locale.US, distanceText, fixed(Measurement(a, b, board).centreMm, 3))
    }

    // Fit once the canvas has measured itself.
    LaunchedEffect(viewModel.boardGeneration, board) {
        val b = board ?: return@LaunchedEffect
        var attempts = 0
        while (viewport.canvasWidth == 0f && attempts < 40) {
            delay(25)
            attempts++
        }
        fit(viewport, b, revision)
    }

    (viewModel.state as? LoadState.Error)?.let { err ->
        LaunchedEffect(err.message) {
            snackbarHostState.showSnackbar(err.message)
            viewModel.clear()
        }
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = viewModel.fileName ?: stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                    actions = {
                        TextButton(onClick = onOpenFile) {
                            Text(stringResource(R.string.open_file))
                        }
                        TextButton(onClick = { showPartsSheet = true }, enabled = board != null) {
                            Text(stringResource(R.string.parts_list))
                        }
                        // Low-frequency things go behind an overflow button: the
                        // bar is over the board, and every extra button is board
                        // the user cannot see.
                        IconButton(onClick = { showMenu = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_more_vert),
                                contentDescription = stringResource(R.string.more_options),
                            )
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                        ) {
                            // View options that are set once and left alone. They
                            // live here rather than in the control column because
                            // every control-column button covers part of the board.
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.canvas_theme)) },
                                trailingIcon = { Checkbox(checked = lightCanvas, onCheckedChange = null) },
                                onClick = {
                                    lightCanvas = !lightCanvas
                                    settings.lightCanvas = lightCanvas
                                    revision.intValue++
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.show_labels)) },
                                trailingIcon = { Checkbox(checked = showLabels, onCheckedChange = null) },
                                onClick = {
                                    showLabels = !showLabels
                                    settings.showLabels = showLabels
                                    revision.intValue++
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.licences)) },
                                onClick = {
                                    showMenu = false
                                    showLicences = true
                                },
                            )
                        }
                    },
                )
            },
        ) { padding ->
            Column(modifier = Modifier.padding(padding).fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    BoardCanvas(
                        board = board,
                        viewport = viewport,
                        revision = revision,
                        palette = palette,
                        selectedComponent = selection.component,
                        selectedPin = selection.pin,
                        highlightNet = selection.net,
                        showPins = showPins,
                        showLabels = showLabels,
                        showCopper = showCopper,
                        showPours = showPours,
                        measureFrom = measureFrom,
                        measureTo = measureTo,
                        measureReadout = measureReadout,
                        onTap = { x, y ->
                            val b = board
                            if (b != null) {
                                if (measureMode) {
                                    val point = BoardRenderer.snapForMeasure(b, viewport, x, y)
                                    when {
                                        measureFrom == null -> measureFrom = point
                                        measureTo == null -> measureTo = point
                                        // A third tap starts a new measurement rather than
                                        // adding a third point: a distance has two ends.
                                        else -> {
                                            measureFrom = point
                                            measureTo = null
                                        }
                                    }
                                } else {
                                    val hit = BoardRenderer.hitTest(b, viewport, x, y)
                                    if (hit != null) {
                                        selection.component = hit.component
                                        selection.pin = hit.pin
                                    } else {
                                        selection.component = -1
                                        selection.pin = -1
                                    }
                                }
                            }
                        },
                        onDoubleTap = {
                            board?.let { fit(viewport, it, revision) }
                        },
                    )

                    if (board == null) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            EmptyBoardPrompt(onOpen = onOpenFile)
                        }
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ControlButton(
                            onClick = { board?.let { fit(viewport, it, revision) } },
                            label = stringResource(R.string.fit),
                            contentDescription = stringResource(R.string.fit),
                        )
                        ControlButton(
                            onClick = { measureMode = !measureMode },
                            label = "↔",
                            contentDescription = stringResource(R.string.measure),
                            active = measureMode,
                        )
                        ControlButton(
                            onClick = {
                                if (viewport.zoomAround(1.6f, viewport.canvasWidth / 2f, viewport.canvasHeight / 2f))
                                    revision.intValue++
                            },
                            label = "+",
                            contentDescription = stringResource(R.string.zoom_in),
                        )
                        ControlButton(
                            onClick = {
                                if (viewport.zoomAround(1f / 1.6f, viewport.canvasWidth / 2f, viewport.canvasHeight / 2f))
                                    revision.intValue++
                            },
                            label = "\u2212",
                            contentDescription = stringResource(R.string.zoom_out),
                        )
                        ControlButton(
                            onClick = {
                                viewport.rotationDeg = (viewport.rotationDeg + 90f) % 360f
                                board?.let { fit(viewport, it, revision) }
                            },
                            label = "90°",
                            contentDescription = stringResource(R.string.rotate),
                        )
                        ControlButton(
                            onClick = {
                                viewport.mirrored = !viewport.mirrored
                                revision.intValue++
                            },
                            label = "⇄",
                            contentDescription = stringResource(R.string.mirror),
                        )
                        ControlButton(
                            onClick = {
                                viewport.side = when (viewport.side) {
                                    Viewport.SIDE_BOTH -> Viewport.SIDE_TOP
                                    Viewport.SIDE_TOP -> Viewport.SIDE_BOTTOM
                                    else -> Viewport.SIDE_BOTH
                                }
                                revision.intValue++
                            },
                            label = when (viewport.side) {
                                Viewport.SIDE_TOP -> "T"
                                Viewport.SIDE_BOTTOM -> "B"
                                else -> "⇕"
                            },
                            contentDescription = stringResource(R.string.side_both),
                        )
                        ControlButton(
                            onClick = {
                                showPins = !showPins; settings.showPins = showPins; revision.intValue++
                            },
                            label = "P",
                            contentDescription = stringResource(R.string.show_pins),
                            active = showPins,
                        )
                        ControlButton(
                            onClick = {
                                showCopper = !showCopper; settings.showCopper = showCopper; revision.intValue++
                            },
                            label = "C",
                            contentDescription = stringResource(R.string.show_copper),
                            active = showCopper,
                        )
                        ControlButton(
                            onClick = {
                                showPours = !showPours; settings.showPours = showPours; revision.intValue++
                            },
                            label = "O",
                            contentDescription = stringResource(R.string.show_pours),
                            active = showPours,
                        )
                    }

                    // Bounds-checked as well as keyed: the index can only ever come
                    // from hitTest or the parts list, but a corrupt board can put a
                    // bad owner on a pin, and one bad index kills the process here.
                    // Both readouts share one column so a measurement and a selected
                    // part can be on screen at the same time.
                    if (board != null && (measureFrom != null ||
                            selection.component in 0 until board.componentCount)
                    ) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            measureFrom?.let { from ->
                                MeasureCard(
                                    board = board,
                                    from = from,
                                    to = measureTo,
                                    onClear = {
                                        measureFrom = null
                                        measureTo = null
                                    },
                                    onClose = {
                                        measureFrom = null
                                        measureTo = null
                                        measureMode = false
                                    },
                                )
                            }

                            if (selection.component in 0 until board.componentCount) {
                                InspectorCard(
                                    board = board,
                                    component = selection.component,
                                    selectedPin = selection.pin,
                                    highlightNet = selection.net,
                                    onClose = {
                                        selection.component = -1
                                        selection.pin = -1
                                    },
                                    onSelectPin = { selection.pin = it },
                                    onHighlightNet = { selection.net = it },
                                )
                            }
                        }
                    }

                    if (viewModel.state is LoadState.Loading) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }

                StatusBar(board = board, viewport = viewport, revision = revision)
            }
        }

        if (showPartsSheet && board != null) {
            PartsListSheet(
                board = board,
                query = query,
                onQueryChange = { query = it },
                selectedComponent = selection.component,
                highlightNet = selection.net,
                onDismiss = { showPartsSheet = false },
                onPickComponent = { index ->
                    selection.component = index
                    selection.pin = BoardRenderer.firstPinOfComponent(board, index)
                    viewport.centerOn(board.compCenterX[index], board.compCenterY[index])
                    revision.intValue++
                    showPartsSheet = false
                },
                onPickNet = { index ->
                    selection.net = index
                    val first = BoardRenderer.firstPinOfNet(board, index)
                    if (first >= 0) {
                        viewport.centerOn(board.pinX[first], board.pinY[first])
                    }
                    revision.intValue++
                    showPartsSheet = false
                },
            )
        }

        if (showLicences) {
            LicencesSheet(onDismiss = { showLicences = false })
        }
    }
}

/**
 * Component / pin / net the user has picked. Held in an object that is
 * `remember`ed against the [com.coppertrace.viewer.core.BoardModel] instance,
 * so swapping boards throws the old indices away in the same frame the new board
 * is composed.
 */
private class BoardSelection {
    var component by mutableIntStateOf(-1)
    var pin by mutableIntStateOf(-1)
    var net by mutableIntStateOf(-1)
}

private fun fit(viewport: Viewport, board: BoardModel, revision: MutableIntState) {
    // Frame the board's own edge, not the model box: the model box also covers
    // pins and copper that a bad footprint throws off the card, and on
    // MS-V388 REV 5.0 that is a 92 mm bracket tab 36 mm past the edge, which
    // pushes the card off centre. A file with no usable outline falls back to the
    // model box inside BoardModel.edgeBox; a file whose outline is clearly only a
    // fragment of the design is ignored here so fit cannot zoom into a corner.
    val edge = board.edgeBox
    val modelW = (board.maxX - board.minX).toFloat()
    val modelH = (board.maxY - board.minY).toFloat()
    val useEdge = edge[2] > edge[0] && edge[3] > edge[1] &&
        edge[2] - edge[0] >= modelW * 0.6f && edge[3] - edge[1] >= modelH * 0.6f
    val x0 = if (useEdge) edge[0] else board.minX.toFloat()
    val y0 = if (useEdge) edge[1] else board.minY.toFloat()
    val x1 = if (useEdge) edge[2] else board.maxX.toFloat()
    val y1 = if (useEdge) edge[3] else board.maxY.toFloat()

    // The bounding box is pins + outline + copper, but pads hang off their pins
    // and part names hang off their boxes, so fitting the raw box puts the edge
    // parts flush against the canvas with their labels cut off. The largest pad
    // reach would shrink a board like a GPU by a third, so take it only up to a
    // few percent of the board size: enough for labels and normal pads, and the
    // rare bracket tab is allowed to hang over.
    val span = maxOf(x1 - x0, y1 - y0)
    val margin = minOf(board.maxPadReach, span * 0.04f)
    viewport.fit(x0, y0, x1, y1, margin = margin)
    viewport.rememberFitScale()
    revision.intValue++
}

@Composable
private fun StatusBar(
    board: BoardModel?,
    viewport: Viewport,
    revision: MutableIntState,
) {
    // revision is read so the bar refreshes when the viewport changes.
    @Suppress("UNUSED_EXPRESSION")
    revision.intValue
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            // The track count is the visible proof that routed copper made it in:
            // a GenCAD board that shows 0 tracks is a parser bug, and this is the
            // only place it is obvious without opening logcat.
            //
            // One line, ellipsised: this bar sits on top of the board, and a text
            // that wraps to three lines hides a third of the view.
            text = when {
                board == null -> stringResource(R.string.no_board_loaded)
                board.copper != null && board.copper!!.trackCount > 0 -> stringResource(
                    R.string.status_counts_copper,
                    board.componentCount, board.pinCount, board.netCount, board.copper!!.trackCount,
                )
                else -> stringResource(
                    R.string.status_counts, board.componentCount, board.pinCount, board.netCount,
                )
            },
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(end = 12.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.zoom_percent, viewport.zoomPercent()),
            maxLines = 1,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
