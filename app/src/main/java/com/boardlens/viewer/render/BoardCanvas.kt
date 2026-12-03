package com.boardlens.viewer.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.boardlens.viewer.core.BoardModel
import com.boardlens.viewer.core.MeasurePoint
import com.boardlens.viewer.core.NetDisplay

/**
 * The board surface: drag to pan, pinch to zoom, tap to select a part or pin,
 * double-tap to fit the board to the screen.
 *
 * When a measurement is in progress [measureFrom]/[measureTo] carry its ends and
 * the overlay is drawn on top of the board. The ends are board-space points, so
 * they stay glued to the pads through a pan, a pinch and a rotate.
 *
 * [revision] must be bumped after any viewport change so the Canvas redraws —
 * the viewport itself is a plain object, not observable state.
 */
@Composable
fun BoardCanvas(
    board: BoardModel?,
    viewport: Viewport,
    revision: MutableIntState,
    palette: BoardPalette,
    selectedComponent: Int,
    selectedPin: Int,
    highlightNet: Int,
    showPins: Boolean,
    showLabels: Boolean,
    showCopper: Boolean = true,
    showPours: Boolean = true,
    netDisplay: Int = NetDisplay.BOTH,
    measureFrom: MeasurePoint? = null,
    measureTo: MeasurePoint? = null,
    measureReadout: String? = null,
    /**
     * Pads the current tap could mean, drawn as numbered rings. Passed straight to
     * the renderer; the app decides when there is more than one.
     */
    pickPins: IntArray = IntArray(0),
    /** Multiplier on part-label size; see [BoardRenderer.draw]. */
    labelScale: Float = 1f,
    /**
     * Called as soon as the gesture stops being a tap - the pan or pinch that moved
     * the board. The pad picker is anchored to a point on the screen, so it has to
     * go away when that point stops describing the same place on the card.
     */
    onInteractStart: () -> Unit = {},
    onTap: (screenX: Float, screenY: Float) -> Unit,
    onDoubleTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    // 1 px == 4 mil down to 0.02 mil: beyond that the view is either useless or endless.
    viewport.minScale = 1f / 4000f
    viewport.maxScale = 1f / 0.02f
    // While a gesture is in progress the renderer draws a cheap frame (no part
    // fills, no labels); the full frame returns the moment the finger lifts. This
    // is what keeps the input thread responsive on a real phone.
    val interacting = remember { mutableStateOf(false) }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(board) {
                val slop = 10f * density
                val doubleTapWindowMs = 320L
                var lastTapUptime = -doubleTapWindowMs

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val lastSeen = HashMap<PointerId, Offset>()
                    var panDistance = 0f
                    // The two pointers the current pinch was measured between. When
                    // that set changes (a finger lifts or a third arrives) the previous
                    // distance/centroid describes different fingers, so re-baseline
                    // instead of comparing against it - that stale delta is what made
                    // the view lurch and swing around during a pinch.
                    var pinchA = PointerId(0L)
                    var pinchB = PointerId(0L)
                    var pinchDistance = 0f
                    var pinchCentroid: Offset? = null
                    var multiTouch = false
                    // The pan callback is edge-triggered, not per move: the picker only
                    // has to be dismissed once.
                    var panAnnounced = false
                    // The floating controls sit on top of the canvas, so a tap on one
                    // of them also reaches this gesture loop; the control consumes the
                    // up event, which is how we know the tap was not meant for the board.
                    var claimedByChild = down.isConsumed

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (event.changes.any { it.isConsumed }) claimedByChild = true

                        if (pressed.size >= 2) {
                            if (!multiTouch) onInteractStart()
                            multiTouch = true
                            lastSeen.clear()
                            val a = pressed[0]
                            val b = pressed[1]
                            val samePair = a.id == pinchA && b.id == pinchB
                            val centroid = Offset((a.position.x + b.position.x) * 0.5f,
                                (a.position.y + b.position.y) * 0.5f)
                            val dist = (a.position - b.position).getDistance()
                            if (samePair && pinchDistance > 0f && dist > 0f) {
                                if (viewport.zoomAround(dist / pinchDistance, centroid.x, centroid.y)) {
                                    interacting.value = true
                                    revision.intValue++
                                }
                            }
                            if (samePair) {
                                pinchCentroid?.let { prev ->
                                    val delta = centroid - prev
                                    if (delta.getDistance() > 0f) {
                                        viewport.offsetX += delta.x
                                        viewport.offsetY += delta.y
                                        interacting.value = true
                                        revision.intValue++
                                    }
                                }
                            }
                            pinchA = a.id
                            pinchB = b.id
                            pinchDistance = dist
                            pinchCentroid = centroid
                            pressed.forEach { it.consume() }
                        } else if (pressed.size == 1 && !multiTouch) {
                            val change = pressed.first()
                            lastSeen[change.id]?.let { prev ->
                                val delta = change.position - prev
                                panDistance += delta.getDistance()
                                if (panDistance > slop) {
                                    if (!panAnnounced) {
                                        panAnnounced = true
                                        onInteractStart()
                                    }
                                    viewport.offsetX += delta.x
                                    viewport.offsetY += delta.y
                                    interacting.value = true
                                    revision.intValue++
                                    change.consume()
                                }
                            }
                            lastSeen[change.id] = change.position
                        }

                        if (pressed.isEmpty()) break
                    }

                    interacting.value = false

                    if (!multiTouch && !claimedByChild && panDistance <= slop) {
                        if (down.uptimeMillis - lastTapUptime in 0..doubleTapWindowMs) {
                            lastTapUptime = -doubleTapWindowMs
                            onDoubleTap()
                        } else {
                            lastTapUptime = down.uptimeMillis
                            onTap(down.position.x, down.position.y)
                        }
                    }
                }
            }
    ) {
        // Reading the revision here is what makes pan/zoom redraw the canvas.
        @Suppress("UNUSED_EXPRESSION")
        revision.intValue

        val b = board ?: return@Canvas
        viewport.canvasWidth = size.width
        viewport.canvasHeight = size.height
        BoardRenderer.draw(
            scope = this,
            board = b,
            vp = viewport,
            palette = palette,
            selectedComponent = selectedComponent,
            selectedPin = selectedPin,
            highlightNet = highlightNet,
            showPins = showPins,
            showLabels = showLabels,
            showCopper = showCopper,
            // Pour outlines are three quarters of the segments on a real board and
            // they are background detail, so they are the first thing dropped while
            // a gesture is in progress. The signal traces stay.
            showPours = showPours && !interacting.value,
            netDisplay = netDisplay,
            pickPins = pickPins,
            labelScale = labelScale,
            compact = interacting.value,
        )

        // The measurement sits on top of the board: it is drawn in screen space
        // from the same viewport, so it stays glued to the pads through a pan,
        // a pinch and a rotate without the renderer having to know about it.
        if (measureFrom != null) {
            MeasureOverlay.draw(
                scope = this,
                vp = viewport,
                palette = palette,
                from = measureFrom,
                to = measureTo,
                readout = measureReadout,
            )
        }
    }
}

