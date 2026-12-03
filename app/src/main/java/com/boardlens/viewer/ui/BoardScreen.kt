package com.boardlens.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.boardlens.viewer.R
import com.boardlens.viewer.core.BoardModel
import com.boardlens.viewer.core.CameraEdge
import com.boardlens.viewer.core.CameraFeed
import com.boardlens.viewer.core.LabelSize
import com.boardlens.viewer.core.MeasurePoint
import com.boardlens.viewer.core.Measurement
import com.boardlens.viewer.core.NetDisplay
import com.boardlens.viewer.core.ViewSettings
import com.boardlens.viewer.render.BoardCanvas
import com.boardlens.viewer.render.BoardPalette
import com.boardlens.viewer.render.BoardRenderer
import com.boardlens.viewer.render.Viewport
import com.boardlens.viewer.viewmodel.BoardViewModel
import com.boardlens.viewer.viewmodel.LoadState
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Width of the floating control column, including its end padding. */
private val ControlColumnWidth = 56.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardScreen(viewModel: BoardViewModel, onOpenFile: () -> Unit) {
    val board = viewModel.board

    // Canvas scheme and layer switches are the user's, remembered between runs:
    // nobody wants to re-tune the view every time a board opens.
    val context = LocalContext.current
    val settings = remember(context) { ViewSettings(context) }
    val uriHandler = LocalUriHandler.current
    val donateUrl = stringResource(R.string.donate_url)
    var lightCanvas by remember { mutableStateOf(settings.lightCanvas) }
    val palette = if (lightCanvas) BoardPalette.Light else BoardPalette.Dark

    // The window and the system bars are not drawn by Compose, so they are painted
    // by hand whenever the canvas scheme moves. MainActivity does the first pass
    // before the window is shown; this catches every change after that.
    LaunchedEffect(lightCanvas) { applyWindowColours(context, lightCanvas) }

    val viewport = remember { Viewport() }
    val revision = remember { mutableIntStateOf(0) }

    // Screen space the control column occupies. Fit holds it back so the card is
    // framed in the canvas the user can actually see, not under the buttons.
    val rightInsetPx = controlColumnPx()

    // Selection is keyed to the board instance on purpose. Resetting it from a
    // LaunchedEffect instead leaves one frame composed against the new board with
    // the previous board's indices, and that is how this crashed on a real phone:
    // ArrayIndexOutOfBoundsException length=4 index=269 in BoardModel.compSide,
    // reached from InspectorCard.
    val selection = remember(board) { BoardSelection() }
    var showPartsSheet by remember { mutableStateOf(false) }
    var showLicences by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showTutorial by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var showPins by remember { mutableStateOf(settings.showPins) }
    var showLabels by remember { mutableStateOf(settings.showLabels) }
    var showCopper by remember { mutableStateOf(settings.showCopper) }
    var showPours by remember { mutableStateOf(settings.showPours) }
    // How a picked net is drawn: its copper, the lines between its pads, or both.
    var netDisplay by remember { mutableStateOf(settings.netDisplay) }
    // Settings-sheet options, persisted through [settings] the moment they move.
    var labelSize by remember { mutableStateOf(settings.labelSize) }
    var measureMils by remember { mutableStateOf(settings.measureMils) }
    var keepScreenOn by remember { mutableStateOf(settings.keepScreenOn) }

    // Keep-screen-on is a window flag, not a Compose property, so it is applied
    // to the activity's window directly whenever the setting moves.
    LaunchedEffect(keepScreenOn) {
        val window = (context as? android.app.Activity)?.window
        if (keepScreenOn)
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // Measure mode: taps place the ends of a dimension instead of selecting a
    // part. The points are keyed to the board instance like the selection, because
    // a MeasurePoint holds a pin index into this board's tables.
    var measureMode by remember { mutableStateOf(false) }
    var measureFrom by remember(board) { mutableStateOf<MeasurePoint?>(null) }
    var measureTo by remember(board) { mutableStateOf<MeasurePoint?>(null) }

    // The pads one tap could mean, when a fingertip covers more than one of them.
    // Holds pin indices, so it is keyed to the board instance like the selection.
    var padPick by remember(board) { mutableStateOf<PadPick?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    // Microscope camera panel. Position, rotation and mirror are persisted -
    // a bench setup comes back as it was left. Sync (follow the board's
    // rotation) and the feed itself are session state.
    val uiScope = rememberCoroutineScope()
    val cameraFeed = remember { CameraFeed(context) }
    var cameraOn by remember { mutableStateOf(settings.cameraEnabled) }
    var cameraEdge by remember { mutableStateOf(settings.cameraEdge) }
    var cameraRotation by remember { mutableStateOf(settings.cameraRotation) }
    var cameraMirrored by remember { mutableStateOf(settings.cameraMirrored) }
    var cameraCrosshair by remember { mutableStateOf(settings.cameraCrosshair) }
    var cameraSync by remember { mutableStateOf(false) }

    // The panel needs the runtime CAMERA permission; the menu item asks for
    // it once and only opens the panel if it is granted.
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            cameraOn = true
            settings.cameraEnabled = true
        } else {
            uiScope.launch {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.camera_permission_needed),
                )
            }
        }
    }

    // The distance printed on the board next to the dimension line. It is
    // board-space, so it does not change while panning or zooming, and it is
    // remembered so the draw loop does not allocate a string per frame. The units
    // come from the same string resource as the card, so the two can never disagree.
    val distanceText = stringResource(
        if (measureMils) R.string.measure_distance_mils else R.string.measure_distance
    )
    val measureReadout = remember(measureFrom, measureTo, board, distanceText, measureMils) {
        val a = measureFrom
        val b = measureTo
        if (a == null || b == null || board == null) null
        else {
            val m = Measurement(a, b, board)
            if (measureMils)
                String.format(Locale.US, distanceText, fixed(m.centreMils, 1))
            else
                String.format(Locale.US, distanceText, fixed(m.centreMm, 3))
        }
    }

    // Fit once the canvas has measured itself.
    LaunchedEffect(viewModel.boardGeneration, board) {
        val b = board ?: return@LaunchedEffect
        var attempts = 0
        while (viewport.canvasWidth == 0f && attempts < 40) {
            delay(25)
            attempts++
        }
        fit(viewport, b, revision, rightInsetPx)
    }

    (viewModel.state as? LoadState.Error)?.let { err ->
        LaunchedEffect(err.message) {
            snackbarHostState.showSnackbar(err.message)
            viewModel.clear()
        }
    }

    BoardLensTheme(lightCanvas) {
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
                        // Search is the way you find one part in 3,800, so it gets
                        // its own button rather than hiding behind the word "Parts".
                        IconButton(
                            onClick = { showPartsSheet = true },
                            enabled = board != null,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = stringResource(R.string.search_parts_nets),
                            )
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
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.settings)) },
                                onClick = {
                                    showMenu = false
                                    showSettings = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.camera)) },
                                onClick = {
                                    showMenu = false
                                    if (cameraOn) {
                                        cameraOn = false
                                        settings.cameraEnabled = false
                                    } else if (context.checkSelfPermission(
                                            android.Manifest.permission.CAMERA,
                                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                    ) {
                                        cameraOn = true
                                        settings.cameraEnabled = true
                                    } else {
                                        cameraPermission.launch(
                                            android.Manifest.permission.CAMERA,
                                        )
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.how_to_use)) },
                                onClick = {
                                    showMenu = false
                                    showTutorial = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.about)) },
                                onClick = {
                                    showMenu = false
                                    showAbout = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.donate)) },
                                onClick = {
                                    showMenu = false
                                    uriHandler.openUri(donateUrl)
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
                // The board and everything floating over it, so the camera
                // panel can be placed beside it without duplicating the tree.
                val boardArea: @Composable (Modifier) -> Unit = { mod ->
                Box(modifier = mod) {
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
                        netDisplay = netDisplay,
                        labelScale = LabelSize.scale(labelSize),
                        measureFrom = measureFrom,
                        measureTo = measureTo,
                        measureReadout = measureReadout,
                        pickPins = padPick?.pins ?: NoPads,
                        onInteractStart = { padPick = null },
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
                                    val pick = padPick
                                    // A tap that lands on one of the numbered rings is
                                    // answering the picker, not asking a new question.
                                    val onRing = if (pick == null) -1
                                    else BoardRenderer.pickAt(b, viewport, pick.pins, x, y)
                                    if (onRing >= 0) {
                                        selectPin(selection, b, onRing)
                                        padPick = null
                                    } else {
                                        val candidates =
                                            BoardRenderer.pickCandidates(b, viewport, x, y)
                                        if (candidates.isEmpty()) {
                                            // No pad under the finger: fall back to the
                                            // part box, which is what a tap on empty
                                            // silicon or a part body has always done.
                                            padPick = null
                                            val hit = BoardRenderer.hitTest(b, viewport, x, y)
                                            if (hit != null) {
                                                selection.component = hit.component
                                                selection.pin = hit.pin
                                            } else {
                                                selection.component = -1
                                                selection.pin = -1
                                            }
                                        } else {
                                            // The nearest pad is selected either way, so
                                            // an unambiguous tap behaves exactly as it did
                                            // before; the card only adds the choice.
                                            selectPin(selection, b, candidates[0])
                                            padPick = if (candidates.size > 1)
                                                PadPick(candidates, x, y) else null
                                        }
                                    }
                                }
                            }
                        },
                        onDoubleTap = {
                            board?.let { fit(viewport, it, revision, rightInsetPx) }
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
                        // The column prints viewport state (which side is showing,
                        // whether the view is mirrored), so it has to subscribe to
                        // the same counter the canvas does. Without this read the
                        // side button's own icon never changed when you tapped it.
                        @Suppress("UNUSED_EXPRESSION")
                        revision.intValue

                        ControlIconButton(
                            onClick = { board?.let { fit(viewport, it, revision, rightInsetPx) } },
                            iconRes = R.drawable.ic_fit,
                            contentDescription = stringResource(R.string.fit),
                        )
                        ControlIconButton(
                            onClick = { measureMode = !measureMode },
                            iconRes = R.drawable.ic_measure,
                            contentDescription = stringResource(R.string.measure),
                            active = measureMode,
                        )
                        ControlIconButton(
                            onClick = {
                                if (viewport.zoomAround(1.6f, viewport.canvasWidth / 2f, viewport.canvasHeight / 2f))
                                    revision.intValue++
                            },
                            iconRes = R.drawable.ic_zoom_in,
                            contentDescription = stringResource(R.string.zoom_in),
                        )
                        ControlIconButton(
                            onClick = {
                                if (viewport.zoomAround(1f / 1.6f, viewport.canvasWidth / 2f, viewport.canvasHeight / 2f))
                                    revision.intValue++
                            },
                            iconRes = R.drawable.ic_zoom_out,
                            contentDescription = stringResource(R.string.zoom_out),
                        )
                        ControlIconButton(
                            onClick = {
                                viewport.rotationDeg = (viewport.rotationDeg + 90f) % 360f
                                board?.let { fit(viewport, it, revision, rightInsetPx) }
                            },
                            iconRes = R.drawable.ic_rotate,
                            contentDescription = stringResource(R.string.rotate),
                        )
                        ControlIconButton(
                            onClick = {
                                viewport.mirrored = !viewport.mirrored
                                revision.intValue++
                            },
                            iconRes = R.drawable.ic_mirror,
                            contentDescription = stringResource(R.string.mirror),
                            active = viewport.mirrored,
                        )
                        ControlIconButton(
                            onClick = {
                                viewport.side = when (viewport.side) {
                                    Viewport.SIDE_BOTH -> Viewport.SIDE_TOP
                                    Viewport.SIDE_TOP -> Viewport.SIDE_BOTTOM
                                    else -> Viewport.SIDE_BOTH
                                }
                                revision.intValue++
                            },
                            iconRes = sideIcon(viewport.side),
                            contentDescription = stringResource(
                                R.string.view_side,
                                sideName(viewport.side),
                            ),
                            active = viewport.side != Viewport.SIDE_BOTH,
                        )
                        ControlIconButton(
                            onClick = {
                                lightCanvas = !lightCanvas
                                settings.lightCanvas = lightCanvas
                                revision.intValue++
                            },
                            iconRes = R.drawable.ic_theme,
                            contentDescription = stringResource(
                                if (lightCanvas) R.string.canvas_theme_dark else R.string.canvas_theme_light,
                            ),
                            active = lightCanvas,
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
                                    milsPrimary = measureMils,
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

                    // The pad picker sits next to the finger that asked for it, not in
                    // a fixed corner: the whole point is which pad is under the thumb.
                    if (board != null) {
                        padPick?.let { pick ->
                            PadPickerCard(
                                board = board,
                                pick = pick,
                                viewport = viewport,
                                rightInsetPx = rightInsetPx,
                                modifier = Modifier.align(Alignment.TopStart),
                                onSelect = { pin ->
                                    selectPin(selection, board, pin)
                                    padPick = null
                                },
                                onDismiss = { padPick = null },
                            )
                        }
                    }

                    if (viewModel.state is LoadState.Loading) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }
                }

                if (cameraOn) {
                    // The panel takes a little under half the canvas: enough
                    // to see a board under a scope, not enough to bury the
                    // boardview it is being compared against.
                    val cameraPanel: @Composable (Modifier) -> Unit = { mod ->
                        CameraPanel(
                            feed = cameraFeed,
                            rotationDeg = if (cameraSync) viewport.rotationDeg.toInt()
                            else cameraRotation,
                            mirrored = if (cameraSync) viewport.mirrored else cameraMirrored,
                            crosshair = cameraCrosshair,
                            sync = cameraSync,
                            onRotate = {
                                cameraRotation = (cameraRotation + 90) % 360
                                settings.cameraRotation = cameraRotation
                            },
                            onMirror = {
                                cameraMirrored = !cameraMirrored
                                settings.cameraMirrored = cameraMirrored
                            },
                            onToggleCrosshair = {
                                cameraCrosshair = !cameraCrosshair
                                settings.cameraCrosshair = cameraCrosshair
                            },
                            onToggleSync = { cameraSync = !cameraSync },
                            onClose = {
                                cameraOn = false
                                settings.cameraEnabled = false
                            },
                            onMessage = { msg ->
                                uiScope.launch { snackbarHostState.showSnackbar(msg) }
                            },
                            modifier = mod,
                        )
                    }
                    when (cameraEdge) {
                        CameraEdge.TOP -> Column(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) {
                            cameraPanel(Modifier.weight(0.42f).fillMaxWidth())
                            boardArea(Modifier.weight(1f).fillMaxWidth())
                        }
                        CameraEdge.LEFT -> Row(
                            modifier = Modifier.weight(1f).fillMaxSize(),
                        ) {
                            cameraPanel(Modifier.weight(0.42f).fillMaxHeight())
                            boardArea(Modifier.weight(1f).fillMaxSize())
                        }
                        CameraEdge.RIGHT -> Row(
                            modifier = Modifier.weight(1f).fillMaxSize(),
                        ) {
                            boardArea(Modifier.weight(1f).fillMaxSize())
                            cameraPanel(Modifier.weight(0.42f).fillMaxHeight())
                        }
                        else -> Column(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) {
                            boardArea(Modifier.weight(1f).fillMaxWidth())
                            cameraPanel(Modifier.weight(0.42f).fillMaxWidth())
                        }
                    }
                } else {
                    boardArea(Modifier.weight(1f).fillMaxWidth())
                }

                InfoBar(
                    board = board,
                    viewport = viewport,
                    revision = revision,
                    selection = selection,
                    showPins = showPins,
                    showLabels = showLabels,
                    showCopper = showCopper,
                    showPours = showPours,
                    netDisplay = netDisplay,
                    onTogglePins = {
                        showPins = !showPins; settings.showPins = showPins; revision.intValue++
                    },
                    onToggleLabels = {
                        showLabels = !showLabels; settings.showLabels = showLabels; revision.intValue++
                    },
                    onToggleCopper = {
                        showCopper = !showCopper; settings.showCopper = showCopper; revision.intValue++
                    },
                    onTogglePours = {
                        showPours = !showPours; settings.showPours = showPours; revision.intValue++
                    },
                    onCycleNetDisplay = {
                        netDisplay = NetDisplay.next(netDisplay)
                        settings.netDisplay = netDisplay
                        revision.intValue++
                    },
                )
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

        if (showSettings) {
            SettingsSheet(
                lightCanvas = lightCanvas,
                onLightCanvas = {
                    lightCanvas = it
                    settings.lightCanvas = it
                },
                labelSize = labelSize,
                onLabelSize = {
                    labelSize = it
                    settings.labelSize = it
                    revision.intValue++
                },
                measureMils = measureMils,
                onMeasureMils = {
                    measureMils = it
                    settings.measureMils = it
                },
                keepScreenOn = keepScreenOn,
                onKeepScreenOn = {
                    keepScreenOn = it
                    settings.keepScreenOn = it
                },
                cameraEdge = cameraEdge,
                onCameraEdge = {
                    cameraEdge = it
                    settings.cameraEdge = it
                },
                onDismiss = { showSettings = false },
            )
        }

        if (showAbout) {
            AboutSheet(onDismiss = { showAbout = false })
        }

        if (showTutorial) {
            TutorialSheet(onDismiss = { showTutorial = false })
        }
    }
}

/**
 * Component / pin / net the user has picked. Held in an object that is
 * `remember`ed against the [com.boardlens.viewer.core.BoardModel] instance,
 * so swapping boards throws the old indices away in the same frame the new board
 * is composed.
 */
private class BoardSelection {
    var component by mutableIntStateOf(-1)
    var pin by mutableIntStateOf(-1)
    var net by mutableIntStateOf(-1)
}

/**
 * The pads one tap could mean, and the screen point it was tapped at.
 *
 * A fingertip is around 8 mm across. The pads of a SOT-23 are 0.65 mm apart, and
 * once the view is zoomed so they are further apart than the pad pitch of the
 * package, "the nearest centre wins" stops being an answer and becomes a guess -
 * the pad the user meant is regularly the second nearest. So the app keeps the
 * whole short list, draws a number by each one, and asks.
 */
private class PadPick(val pins: IntArray, val x: Float, val y: Float)

/** Shared empty list, so the draw path allocates nothing when nothing is picked. */
private val NoPads = IntArray(0)

/**
 * Selects [pin] and the part that owns it. Bounds-checked because a malformed file
 * can leave a pin owned by a component that is not in the tables, and one bad index
 * here takes the process with it.
 */
private fun selectPin(selection: BoardSelection, board: BoardModel, pin: Int) {
    selection.pin = pin
    val owner = if (pin in 0 until board.pinCount) board.pinComp[pin] else -1
    selection.component = if (owner in 0 until board.componentCount) owner else -1
}

/**
 * The list beside the pad picker: every pad the last tap could have meant,
 * numbered to match the rings drawn on the board.
 *
 * It is placed next to the finger, not in a corner, because the question it
 * answers is "which of these pads under my thumb". It is held inside the canvas
 * and clear of the control column, and it is deliberately small: the rings on the
 * board are the primary affordance, the card is the readable version of them.
 */
@Composable
private fun PadPickerCard(
    board: BoardModel,
    pick: PadPick,
    viewport: Viewport,
    rightInsetPx: Float,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current.density
    val cardWidthPx = 250 * density
    // Rough height of the card, used only to decide whether it fits below the tap
    // or has to go above it. Being a few pixels out costs nothing.
    val rows = pick.pins.size
    val cardHeightPx = (34 + 26 * rows) * density

    val maxX = (viewport.canvasWidth - cardWidthPx - rightInsetPx - 8 * density)
        .coerceAtLeast(8 * density)
    val x = (pick.x + 16 * density).coerceIn(8 * density, maxX)
    val below = pick.y + 20 * density + cardHeightPx < viewport.canvasHeight - 8 * density
    val y = if (below) pick.y + 20 * density
    else (pick.y - 20 * density - cardHeightPx).coerceAtLeast(8 * density)

    Surface(
        modifier = modifier
            .offset { IntOffset(x.toInt(), y.toInt()) }
            .width(250.dp),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 3.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.pad_picker_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.close))
                }
            }
            // No `continue` inside this loop: a composable that starts a group
            // and then skips its end is exactly the "Start/end imbalance" the
            // runtime asserts on, and the skip-on-`continue` form is the one
            // pattern that triggers it. The guard is an if/else instead, and the
            // row numbers stay aligned with the rings on the board either way.
            for (i in pick.pins.indices) {
                val p = pick.pins[i]
                if (p in 0 until board.pinCount) {
                    val owner = board.pinComp[p]
                    val part = if (owner in 0 until board.componentCount)
                        board.compName(owner) else "-"
                    val net = board.pinNet[p]
                    val netName = if (net in 0 until board.netCount) board.netName(net) else "-"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onSelect(p) }
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // The number is the ring on the board, so it is the boldest thing
                        // in the row: matching a row to a ring by reading part names is
                        // slow, matching it by a number is instant.
                        Text(
                            text = (i + 1).toString(),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = part,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = stringResource(
                                R.string.pad_picker_row,
                                board.pinNumber(p),
                                netName,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

private fun fit(viewport: Viewport, board: BoardModel, revision: MutableIntState, rightInset: Float) {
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
    // Hold back the width of the control column. Fitting into the whole canvas
    // centres the card under those buttons, and on a phone that is the right-hand
    // third of the board - which is where the connectors are.
    viewport.fit(x0, y0, x1, y1, margin = margin, rightInset = rightInset)
    viewport.rememberFitScale()
    revision.intValue++
}

/**
 * The bar along the bottom: what is selected, which layers are on, and which way
 * the board is looking.
 *
 * It is opaque on purpose. The floating cards over the canvas are translucent, and
 * on the light canvas a translucent panel of nearly the same colour as the board
 * reads as a smudge on the drawing rather than as information. This bar is part of
 * the chrome, not an overlay, so it gets a solid surface and a rule along the top.
 */
@Composable
private fun InfoBar(
    board: BoardModel?,
    viewport: Viewport,
    revision: MutableIntState,
    selection: BoardSelection,
    showPins: Boolean,
    showLabels: Boolean,
    showCopper: Boolean,
    showPours: Boolean,
    netDisplay: Int,
    onTogglePins: () -> Unit,
    onToggleLabels: () -> Unit,
    onToggleCopper: () -> Unit,
    onTogglePours: () -> Unit,
    onCycleNetDisplay: () -> Unit,
) {
    // revision is read so the bar refreshes when the viewport changes.
    @Suppress("UNUSED_EXPRESSION")
    revision.intValue

    val selected = board != null &&
        (selection.component in 0 until board.componentCount ||
            selection.net in 0 until board.netCount)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected && board != null) {
                    // The picked part, pad and net, kept on screen whether or not
                    // the detail card is open: the card covers the board, and the
                    // thing you most want to see while panning is what you picked.
                    Text(
                        text = selectionSummary(board, selection),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    // The track count is the visible proof that routed copper made it in:
                    // a GenCAD board that shows 0 tracks is a parser bug, and this is the
                    // only place it is obvious without opening logcat.
                    Text(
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
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LayerChip(
                    onClick = onTogglePins,
                    label = stringResource(R.string.chip_pins),
                    active = showPins,
                )
                LayerChip(
                    onClick = onToggleCopper,
                    label = stringResource(R.string.chip_copper),
                    active = showCopper,
                )
                LayerChip(
                    onClick = onTogglePours,
                    label = stringResource(R.string.chip_pours),
                    active = showPours,
                )
                LayerChip(
                    onClick = onToggleLabels,
                    label = stringResource(R.string.chip_labels),
                    active = showLabels,
                )
                // How a picked net is drawn. A three-way switch rather than a
                // toggle, because the two views answer different questions: the
                // traces are where the copper physically runs, the ratsnest is
                // which pads belong together, and on a board under pours only one
                // of them may be visible.
                LayerChip(
                    onClick = onCycleNetDisplay,
                    label = stringResource(netDisplayLabel(netDisplay)),
                    active = true,
                )
                // The view state shares the chip row instead of sitting next to the
                // counts: the counts line is the longest text in the bar ("3817
                // parts · 27836 pins · 3002 nets · 325530 tracks" on a GPU board)
                // and on a phone it ellipsises the moment anything else joins it.
                Spacer(Modifier.weight(1f))
                Text(
                    text = viewSummary(viewport),
                    maxLines = 1,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = if (viewport.side == Viewport.SIDE_BOTH)
                        MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/**
 * Which side of the board is showing, and how far in. Printed at the right end of
 * the chip row.
 *
 * The zoom comes first because it is the number you actually glance at, and it
 * keeps the word "both" away from the start of the string: the net chip two
 * buttons to the left also says "both", and two of them side by side read as one
 * label that has gone wrong. Everything here is short on purpose - the chip row
 * leaves this text about 195 px, which in the monospace face is eleven characters,
 * so "BOTH · MIRRORED · 100%" used to be cut off mid-word. The mirror state is
 * shown by its own button lighting up instead.
 */
private fun viewSummary(viewport: Viewport): String {
    val side = when (viewport.side) {
        Viewport.SIDE_TOP -> "top"
        Viewport.SIDE_BOTTOM -> "bot"
        else -> "both"
    }
    return "${viewport.zoomPercent()}% · $side"
}

/** Label for the net display chip: it shows the mode you are in, and taps cycle it. */
private fun netDisplayLabel(mode: Int): Int = when (mode) {
    NetDisplay.TRACES -> R.string.net_display_traces
    NetDisplay.WEB -> R.string.net_display_web
    else -> R.string.net_display_both
}

private fun sideIcon(side: Int): Int = when (side) {    Viewport.SIDE_TOP -> R.drawable.ic_side_top
    Viewport.SIDE_BOTTOM -> R.drawable.ic_side_bottom
    else -> R.drawable.ic_side_both
}

@Composable
private fun sideName(side: Int): String = stringResource(
    when (side) {
        Viewport.SIDE_TOP -> R.string.side_state_top
        Viewport.SIDE_BOTTOM -> R.string.side_state_bottom
        else -> R.string.side_state_both
    },
)

/** `C1206 · pad 2 · +1V0_S0`, or the part alone when no pad was picked. */
@Composable
private fun selectionSummary(board: BoardModel, selection: BoardSelection): String {
    val c = selection.component
    val p = selection.pin
    val net = selection.net
    val bits = mutableListOf<String>()
    if (c in 0 until board.componentCount) {
        bits.add(board.compName(c))
        if (p in 0 until board.pinCount && board.pinComp[p] == c) {
            val pad = board.pinName(p).ifEmpty { board.pinNumber(p) }
            if (pad.isNotEmpty()) bits.add("pad $pad")
        }
    }
    if (net in 0 until board.netCount) {
        bits.add(board.netName(net))
    } else if (p in 0 until board.pinCount) {
        val pn = board.pinNet[p]
        if (pn in 0 until board.netCount) bits.add(board.netName(pn))
    }
    // The count belongs to whatever the line is about: a picked part's pins, or a
    // net picked on its own, which has no part to count.
    val count = when {
        // CSR range, so the count matches the pad list the inspector shows for
        // the same part.
        c in 0 until board.componentCount -> {
            val r = board.compPinRange(c)
            r.last - r.first + 1
        }
        net in 0 until board.netCount -> board.netPinCount[net]
        else -> 0
    }
    if (count > 0) bits.add(pluralStringResource(R.plurals.pin_count, count, count))
    return bits.joinToString(" · ")
}

/** The control column, in canvas pixels, so Fit can hold it back from the board. */
@Composable
private fun controlColumnPx(): Float {
    val density = LocalDensity.current
    val width = with(density) { ControlColumnWidth.toPx() }
    // A landscape or folded canvas that is barely wider than the column would
    // leave nothing to fit into, so cap the inset at half the canvas.
    val screen = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    return minOf(width, screen * 0.5f)
}