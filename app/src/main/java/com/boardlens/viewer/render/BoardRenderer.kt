package com.boardlens.viewer.render

import android.graphics.Paint
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.boardlens.viewer.core.BoardModel
import com.boardlens.viewer.core.CopperModel
import com.boardlens.viewer.core.MeasurePoint
import com.boardlens.viewer.core.NetDisplay
import com.boardlens.viewer.core.PadSnap
import com.boardlens.viewer.core.SpatialGrid
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class BoardPalette(
    val background: Color,
    val boardOutline: Color,
    /**
     * The interior artwork that shares GenCAD's board section: copper-pour and
     * keepout outlines. Real geometry, but it is 99% of the section and it is not
     * the board edge, so it sits well behind it.
     */
    val boardArtwork: Color,
    val partOutline: Color,
    val partFill: Color,
    val partText: Color,
    val pin: Color,
    val pinTestPad: Color,
    val pinText: Color,
    /**
     * Hairline stroked around every pad once pads are large enough to carry an
     * edge. Pads on a BGA or a ball grid sit within microns of their neighbours,
     * and a filled field of them merges into one mass - the grid stops reading as
     * pads. A line of the background colour between them is the same trick the
     * part labels use, and it is what keeps the dark canvas legible at 400%.
     */
    val pinEdge: Color,
    val selectedPart: Color,
    val selectedPin: Color,
    /**
     * Numbered rings around the pads one tap could mean, shown when a fingertip
     * covers more than one of them. Green because it is about the only hue left:
     * copper is orange and blue, pads are tan, a selected part is light blue, a
     * selected pin is yellow, a highlighted net is amber and a measurement is pink.
     */
    val pickMarker: Color,
    val netHighlight: Color,
    val netWeb: Color,
    /**
     * Routed copper, one colour per outer layer. Two colours is the whole point:
     * on a phone board most of the routing is on the opposite layer to the parts
     * you are looking at, and one colour would flatten the two into a blob.
     */
    val copperTop: Color,
    val copperBottom: Color,
    /**
     * Via rings, which are drawn with the pads rather than with the tracks: a via
     * is a hole in the board, and at board level tens of thousands of them drawn
     * at full opacity turn the picture into noise. They still follow the layer
     * colour so top and bottom vias stay distinguishable, and they follow the
     * copper switch because a via is copper.
     */
    val viaTop: Color,
    val viaBottom: Color,
    /**
     * Pads that belong to a scattered mechanical group: mounting holes, bracket
     * tabs, shield contacts. They are real geometry, but they are not solderable
     * pads and they are often enormous - one board in the corpus has a 10 x 92 mm
     * bracket tab on GND that reads as a black slab. They get their own colour and
     * are drawn as outlines rather than filled, so they read as the mechanical
     * feature they are.
     */
    val mechanicalPad: Color,
    /** Copper-pour and keepout outlines: real geometry, but background detail. */
    val pourTop: Color,
    val pourBottom: Color,
    /**
     * Measurement overlay. Pink because it has to stay legible on top of copper
     * (orange/blue), pads (tan), the selected part (light blue) and a highlighted
     * net (amber) - every colour already in use is a colour on the board.
     */
    val measureLine: Color,
    val measureDelta: Color,
    val measurePoint: Color,
    val measureText: Color,
) {
    companion object {
        /** Close to OpenBoardView's default "green" scheme, tuned for OLED phones. */
        val Dark = BoardPalette(
            background = Color(0xFF07090A),
            boardOutline = Color(0xFF31404A),
            boardArtwork = Color(0x4D31404A),
            partOutline = Color(0xB38FA3AE),
            partFill = Color(0x14A8BFCC),
            partText = Color(0xFFBFD4E0),
            pin = Color(0xE6E9B38C),
            pinTestPad = Color(0xFF7FD4A0),
            pinText = Color(0xFFD9E6EE),
            pinEdge = Color(0xFF07090A),
            selectedPart = Color(0xFF35C2FF),
            selectedPin = Color(0xFFFFD54F),
            pickMarker = Color(0xFF4ADE80),
            netHighlight = Color(0xFFFFC107),
            /**
             * Ratsnest lines between the pads of the highlighted net. Kept a
             * different hue from the traces so both can be on at once and you can
             * still tell the copper from the logical connection, and at full
             * opacity because a band of the background is laid under it - see the
             * draw site, which uses the same trick as the part labels.
             */
            netWeb = Color(0xF2FFFFFF),
            /**
             * Copper at 85% rather than full strength. On a GPU card most of what
             * is on screen at 400% is copper, and at full opacity it is the
             * brightest thing on the canvas: the pads you can actually tap and the
             * designators you are trying to read both lose to it. Half a step back
             * keeps the routing legible as routing and puts the pads back on top.
             */
            copperTop = Color(0xD9D2603C),
            copperBottom = Color(0xD93C7FD2),
            /**
             * Via rings at three-quarter strength. On a dense BGA region there are
             * more via rings than pads, and at full opacity they are the same
             * orange as the tracks, so the picture becomes a field of circles and
             * the pads you can actually click stop standing out. The rings still
             * follow the layer colour, they just sit behind the copper.
             */
            viaTop = Color(0xB3D2603C),
            viaBottom = Color(0xB33C7FD2),
            mechanicalPad = Color(0xFF6E8290),
            pourTop = Color(0x40D2603C),
            pourBottom = Color(0x403C7FD2),
            measureLine = Color(0xFFFF4FA8),
            measureDelta = Color(0x80FF4FA8),
            measurePoint = Color(0xFFFF4FA8),
            measureText = Color(0xFFFFF1F7),
        )

        /**
         * Light canvas: dark pads and dark designators on near-white, the way
         * TraceBoard draws. The dark scheme above is a copper picture - every
         * layer glows on black, which is why a dense board turns into an orange
         * mass at fit zoom. This one is a parts picture: pads are the darkest
         * thing on screen, labels are near-black, and copper is muted so it reads
         * as background rather than subject. That is what makes C1206 legible at
         * 100% on a 213 mm card.
         *
         * The app chrome follows this scheme - see
         * [com.boardlens.viewer.ui.BoardLensTheme] - so a light board never
         * sits under dark buttons and a dark board never sits under white ones.
         */
        val Light = BoardPalette(
            background = Color(0xFFF2F3F5),
            boardOutline = Color(0xFF2B3138),
            boardArtwork = Color(0x2E2B3138),
            partOutline = Color(0xFF6B7480),
            /**
             * Near-opaque, and drawn after the copper: a part body masks the traces
             * under it. That masking is most of TraceBoard's clarity - the GPU core
             * reads as one light square with a ball grid, not as a hundred thousand
             * overlapping tracks - and it is why this fill cannot be the translucent
             * wash the dark scheme uses.
             */
            partFill = Color(0xFFE7E9EC),
            partText = Color(0xFF12171C),
            pin = Color(0xFF23282E),
            pinTestPad = Color(0xFF2F7D57),
            pinText = Color(0xFF12171C),
            pinEdge = Color(0xFFF2F3F5),
            selectedPart = Color(0xFF0A84C4),
            selectedPin = Color(0xFFB26B00),
            pickMarker = Color(0xFF15803D),
            netHighlight = Color(0xFFD1221F),
            netWeb = Color(0xFF144E8E),
            /**
             * Copper at roughly half strength. At fit zoom a dense board has more
             * than three hundred thousand segments in view, and at full opacity
             * they overlap into a solid mass that hides the parts - which is the
             * failure mode the light canvas exists to avoid. Half strength still
             * shows where the routing goes, and the part bodies on top of it read
             * as clear areas.
             */
            copperTop = Color(0x66C2603C),
            copperBottom = Color(0x663C6FC2),
            viaTop = Color(0x59C2603C),
            viaBottom = Color(0x593C6FC2),
            mechanicalPad = Color(0xFF8992A0),
            pourTop = Color(0x2EC2603C),
            pourBottom = Color(0x2E3C6FC2),
            measureLine = Color(0xFFB3126B),
            measureDelta = Color(0x80B3126B),
            measurePoint = Color(0xFFB3126B),
            measureText = Color(0xFF2A0D1B),
        )
    }
}

class HitResult(val component: Int, val pin: Int)

/**
 * Canvas renderer. Everything is viewport-culled: a phone board has tens of
 * thousands of pins and only a few hundred are on screen at a time.
 */
object BoardRenderer {

    private const val TAG = "BoardLens"
    private const val MIN_PIN_PX = 1.2f

    /**
     * Smallest via ring, in screen pixels of radius, that is still drawn. A via is
     * a drilled hole: at board level a real board has tens of thousands of them
     * and a ring each is what turns the picture into speckle, so they only appear
     * once they are big enough to be the thing the user is looking at.
     */
    private const val MIN_VIA_PX = 1.6f

    /**
     * Width of the background-coloured line drawn around pads, and the smallest
     * screen radius the largest pad in view can have before that line is drawn at
     * all. Below the threshold the line is a third of the pad's own size and it
     * deletes the pad instead of separating it from its neighbour, which is the
     * opposite of what it is for.
     */
    private const val PAD_EDGE_PX = 1.2f
    private const val PAD_EDGE_MIN_PAD_PX = 4f

    /**
     * Ratsnest line width, in screen pixels. It stays a hairline at every zoom:
     * the lines show which pads belong together, and they must never become the
     * loudest thing on the board. The background-coloured band under the line is
     * this plus 2.4f, which is what keeps the hairline visible over copper.
     */
    private const val WEB_STROKE_PX = 1.6f

    // Styling for drawPinMark.
    private const val MARK_SELECTED = 0
    private const val MARK_NET = 1
    private const val MARK_COMPONENT = 2

    // Component label sizing. Upstream draws part names at a fixed 10 px, which is
    // unreadable on a phone; here the text grows with the part box up to a cap.
    private const val MIN_LABEL_PX = 9f
    private const val MAX_LABEL_PX = 34f
    private const val SELECTED_LABEL_PX = 18f
    private const val PIN_LABEL_PX = 15f

    /**
     * Size of the numbers beside the pad-picker rings. Larger than a pin label on
     * purpose: it is the thing being read under a fingertip, and the whole point of
     * the picker is that the finger was already in the way.
     */
    private const val PICK_LABEL_PX = 18f

    /**
     * Smallest screen distance between two pads that are offered as separate
     * choices, and the screen radius a tap is searched within for them.
     *
     * The radius is a fingertip. The separation is twice that, and that number is
     * measured, not guessed: PadPickProbeTest runs the query over a real card at
     * every zoom. At a 16 px separation the picker opened on 97% of taps at fit zoom,
     * because a fingertip there covers a five millimetre circle of a BGA and every
     * pad in it is separately visible without being separately aimable - a card on
     * every tap is worse than no card. At twice the fingertip it opens on about 5%
     * of taps, always between two different parts, never more than two deep: exactly
     * the taps where the old nearest-centre answer was a coin toss.
     */
    private const val PICK_RADIUS_PX = 26f
    private const val PICK_SEP_PX = 64f

    /**
     * How far from a ring a follow-up tap may land and still count as answering it.
     * The ring itself is two pixels of line; this is the fingertip.
     */
    private const val PICK_TAP_SLOP_PX = 26f

    /** The common "nothing is being picked" list, so the draw path never allocates. */
    private val NO_PICKS = IntArray(0)

    // A part whose box is too small for its designator still gets a fixed-size
    // label once it is large enough on screen that the labels cannot overlap.
    private const val SPILL_LABEL_PX = 15f
    private const val SPILL_LABEL_MIN_W_PX = 42f
    private const val SPILL_LABEL_MIN_H_PX = 16f

    private var lastSlowFrameLog = 0L

    private val fillPaint = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val strokePaint = Paint().apply {
        style = Paint.Style.STROKE
        isAntiAlias = true
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint().apply { isAntiAlias = true }

    /**
     * Copper is drawn in batches of one [android.graphics.Path] per
     * (layer side, pour class, stroke width). A path carries a single stroke
     * width, and a real board uses 26 different trace widths, so batching by
     * quantised width is what keeps a frame at ~50 draw calls instead of one
     * per segment.
     */
    private val copperPaint = Paint().apply {
        style = Paint.Style.STROKE
        isAntiAlias = true
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.ROUND
    }

    /**
     * Stroke widths a copper batch can have, in screen pixels. A segment whose
     * real width projects below the first entry is not drawn at all: at board
     * level that removes almost every pour outline, which is both correct and
     * the single biggest saving in the copper pass.
     */
    private val copperWidths = floatArrayOf(
        0.5f, 0.7f, 1.0f, 1.4f, 2.0f, 2.8f, 4.0f, 5.6f, 8.0f, 11.0f, 16.0f, 22.0f, 30.0f, 40.0f,
    )
    private val copperPaths = Array(4) { Array(copperWidths.size) { android.graphics.Path() } }
    private val viaTopPath = android.graphics.Path()
    private val viaBottomPath = android.graphics.Path()
    private val highlightPath = android.graphics.Path()
    private val corner = FloatArray(2)
    private val path = android.graphics.Path()
    private val partFillPath = android.graphics.Path()
    private val partStrokePath = android.graphics.Path()
    private val pinPath = android.graphics.Path()
    private val testPadPath = android.graphics.Path()

    /** Pads of scattered mechanical groups: drawn as outlines, never filled. */
    private val mechPadPath = android.graphics.Path()

    /** Scratch path for the one-off pad draws (selected pin, highlighted net). */
    private val singlePadPath = android.graphics.Path()

    // Deferred part labels, see queueLabel.
    private var labelCount = 0
    private var labelTexts = arrayOfNulls<String>(1024)
    private var labelXs = FloatArray(1024)
    private var labelYs = FloatArray(1024)
    private var labelSizes = FloatArray(1024)
    private var labelColours = IntArray(1024)

    // Set from draw()'s labelScale for the duration of a frame; labelSizeFor
    // and the spill size read it so every label in the frame scales the same.
    private var currentLabelScale = 1f

    /**
     * Draws one frame. [compact] drops the expensive extras (part fills and text
     * labels) and is used while a gesture is in progress: recording thousands of
     * polygons and measuring thousands of strings each frame is what pushed the
     * main thread past the 5 s input deadline on a real phone.
     */
    fun draw(
        scope: DrawScope,
        board: BoardModel,
        vp: Viewport,
        palette: BoardPalette,
        selectedComponent: Int = -1,
        selectedPin: Int = -1,
        highlightNet: Int = -1,
        showPins: Boolean = true,
        showLabels: Boolean = true,
        /**
         * Draw routed copper. This is the layer that makes a boardview read as a
         * board rather than as a parts diagram.
         */
        showCopper: Boolean = true,
        /**
         * Draw copper-pour and keepout outlines. On this corpus they are 77% of
         * all segments and mostly ground-plane borders, so they get a switch of
         * their own: turning them off leaves the signal traces, which is what
         * anyone tracing one net actually wants to see.
         */
        showPours: Boolean = true,
        /**
         * How a highlighted net is drawn; see [NetDisplay]. Independent of
         * [showCopper] on purpose: hiding the copper layer and then picking a net
         * is how you read one net on a dense board, and the net you asked for has
         * to survive that.
         */
        netDisplay: Int = NetDisplay.BOTH,
        /**
         * Pads the current tap could mean, in the order the picker card lists them,
         * so ring 3 on the board is row 3 in the card. Empty unless a fingertip
         * covers more than one pad.
         */
        pickPins: IntArray = NO_PICKS,
        /**
         * Multiplier on the part-label sizing, from [com.boardlens.viewer.core.LabelSize].
         * The part-fitted sizing stays part-fitted; this just moves the whole
         * range up or down.
         */
        labelScale: Float = 1f,
        compact: Boolean = false,
    ) {
        currentLabelScale = labelScale
        val canvas = scope.drawContext.canvas
        val native = canvas.nativeCanvas
        val w = scope.size.width
        val h = scope.size.height
        val startedAt = System.nanoTime()

        native.drawColor(palette.background.toArgb())

        // Visible board-space window, used for culling.
        val visMinX: Float
        val visMinY: Float
        val visMaxX: Float
        val visMaxY: Float
        run {
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (sx in floatArrayOf(0f, w)) {
                for (sy in floatArrayOf(0f, h)) {
                    vp.screenToBoard(sx, sy, corner)
                    minX = min(minX, corner[0]); maxX = max(maxX, corner[0])
                    minY = min(minY, corner[1]); maxY = max(maxY, corner[1])
                }
            }
            val padX = (maxX - minX) * 0.05f
            val padY = (maxY - minY) * 0.05f
            visMinX = minX - padX; visMaxX = maxX + padX
            visMinY = minY - padY; visMaxY = maxY + padY
        }

        // --- board outline ------------------------------------------------
        // A GenCAD board edge is tens of thousands of segments, and at board level
        // almost all of them are on screen, so they go into a single path: one
        // drawPath costs a fraction of thousands of drawLine calls. When zoomed in
        // the grid keeps that scan proportional to the visible edge.
        //
        // The edge and the interior artwork are stroked apart, in two weights: the
        // parser keeps the boundary at the head of the array, so the split is a
        // range, not a filter. The artwork follows the pour toggle because it is
        // the same detail - CAMCAD writes pour and keepout outlines into the board
        // section, and 40% of them sit exactly on top of a routed track.
        val edgeCount = board.outlineEdgeCount
        val segmentCount = board.outlineSegments.size / 4
        path.reset()
        val segsDrawn = appendSegmentPairs(
            path, board.outlineSegments, board.outlineGrid, vp,
            visMinX, visMinY, visMaxX, visMaxY, 0, edgeCount
        ) + appendPoints(path, board.outlinePoints, vp, visMinX, visMinY, visMaxX, visMaxY)
        strokePaint.color = palette.boardOutline.toArgb()
        strokePaint.strokeWidth = 1.5f
        native.drawPath(path, strokePaint)

        if (edgeCount < segmentCount && showPours) {
            path.reset()
            appendSegmentPairs(
                path, board.outlineSegments, board.outlineGrid, vp,
                visMinX, visMinY, visMaxX, visMaxY, edgeCount, segmentCount
            )
            strokePaint.color = palette.boardArtwork.toArgb()
            strokePaint.strokeWidth = 1f
            native.drawPath(path, strokePaint)
        }

        // --- routed copper -------------------------------------------------
        // Under the parts: on a real board the copper is what sits between the
        // pads, and drawing it on top would hide the designators it connects.
        var tracksDrawn = 0
        var tracksSeen = 0
        if (showCopper) {
            val copper = board.copper
            if (copper != null) {
                tracksDrawn = drawCopper(native, copper, vp, palette, showPours,
                    visMinX, visMinY, visMaxX, visMaxY)
                tracksSeen = copper.trackGrid.queryCount
            }
        }

        // The highlighted net's own traces, drawn over the rest of the copper but
        // still under the part bodies, so the picture keeps the look it has: the
        // net lifted out of the routing, and a GPU still reading as one square.
        // This sits outside the showCopper branch on purpose - hiding the copper
        // layer and then picking a net is a normal way to read a dense board, and
        // the net that was asked for should still be there.
        if (netDisplay and NetDisplay.TRACES != 0) {
            drawNetTraces(native, board, vp, palette, highlightNet, showPours,
                visMinX, visMinY, visMaxX, visMaxY)
        }

        // --- component outlines ------------------------------------------
        // Grid query, not a sweep of every part: the visible window usually holds a
        // few percent of the components on a large board.
        val compGrid = board.componentGrid
        val compHits = compGrid.query(visMinX, visMinY, visMaxX, visMaxY)
        val compHitCount = compGrid.queryCount
        partFillPath.reset()
        partStrokePath.reset()
        var selectedBase = -1
        var selectedVertices = 0
        var partsDrawn = 0
        for (hit in 0 until compHitCount) {
            val c = compHits[hit]
            if (board.compDummy(c)) continue
            if (!sideMatches(board.compSide(c), vp.side)) continue
            if (board.compMaxX[c] < visMinX || board.compMinX[c] > visMaxX ||
                board.compMaxY[c] < visMinY || board.compMinY[c] > visMaxY
            ) continue
            if (!board.compHasOutline(c)) continue

            val vertexCount = board.polygonVertices(c)
            if (vertexCount < 3) continue
            val base = board.polygonStart(c)

            if (c == selectedComponent) {
                selectedBase = base
                selectedVertices = if (board.compScattered(c)) 0 else vertexCount
            } else if (!board.compScattered(c)) {
                // The fill is the expensive half: thousands of closed polygons have
                // to be scanned, so it is the first thing dropped while dragging.
                if (!compact)
                    addPolygon(partFillPath, board.compPoly, base, vertexCount, vp)
                addPolygon(partStrokePath, board.compPoly, base, vertexCount, vp)
            }
            partsDrawn++

            val wpx = (board.compMaxX[c] - board.compMinX[c]) * vp.scale
            val hpx = (board.compMaxY[c] - board.compMinY[c]) * vp.scale
            if (showLabels && !compact) {
                val label = board.compName(c)
                if (label.isNotEmpty()) {
                    // Size the designator to the part rather than using one fixed
                    // value: upstream caps component labels at 10 px, which is
                    // unreadable once you zoom in on a small part such as C12.
                    var labelSize = labelSizeFor(label, wpx, hpx)
                    textPaint.textSize = labelSize
                    var tw = textPaint.measureText(label)
                    var fits = tw + 2f < wpx && labelSize + 2f < hpx
                    if (!fits && wpx >= SPILL_LABEL_MIN_W_PX && hpx >= SPILL_LABEL_MIN_H_PX) {
                        // Part too small to hold its own text but big enough on screen
                        // that a fixed-size label will not collide with its neighbours:
                        // let it spill out of the outline instead of hiding it.
                        labelSize = SPILL_LABEL_PX * currentLabelScale
                        textPaint.textSize = labelSize
                        tw = textPaint.measureText(label)
                        fits = true
                    }
                    if (fits) {
                        val cx = vp.boardToScreenX(board.compLabelX(c), board.compLabelY(c))
                        val cy = vp.boardToScreenY(board.compLabelX(c), board.compLabelY(c))
                        queueLabel(
                            label, cx - tw / 2f, cy + labelSize / 3f, labelSize,
                            (if (c == selectedComponent) palette.selectedPart else palette.partText).toArgb(),
                        )
                    }
                }
            }
        }
        fillPaint.color = palette.partFill.toArgb()
        native.drawPath(partFillPath, fillPaint)
        strokePaint.color = palette.partOutline.toArgb()
        strokePaint.strokeWidth = 1.1f
        native.drawPath(partStrokePath, strokePaint)

        if (selectedVertices >= 3) {
            partStrokePath.reset()
            addPolygon(partStrokePath, board.compPoly, selectedBase, selectedVertices, vp)
            fillPaint.color = palette.selectedPart.copy(alpha = 0.16f).toArgb()
            native.drawPath(partStrokePath, fillPaint)
            strokePaint.color = palette.selectedPart.toArgb()
            strokePaint.strokeWidth = 2.2f
            native.drawPath(partStrokePath, strokePaint)
            // The selected part's designator is always drawn, and never tiny: this
            // is the label the user is actually reading, so it gets a floor well
            // above the fit-inside-the-outline rule used for the rest.
            if (selectedComponent in 0 until board.componentCount) {
                val label = board.compName(selectedComponent)
                if (label.isNotEmpty()) {
                    val wpx = (board.compMaxX[selectedComponent] - board.compMinX[selectedComponent]) * vp.scale
                    val hpx = (board.compMaxY[selectedComponent] - board.compMinY[selectedComponent]) * vp.scale
                    val labelSize = min(MAX_LABEL_PX, max(SELECTED_LABEL_PX, labelSizeFor(label, wpx, hpx)))
                    textPaint.textSize = labelSize
                    val tw = textPaint.measureText(label)
                    val cx = vp.boardToScreenX(
                        board.compLabelX(selectedComponent),
                        board.compLabelY(selectedComponent),
                    )
                    val cy = vp.boardToScreenY(
                        board.compLabelX(selectedComponent),
                        board.compLabelY(selectedComponent),
                    )
                    val tx = cx - tw / 2f
                    val ty = cy + labelSize / 3f
                    queueLabel(label, tx, ty, labelSize, palette.selectedPart.toArgb())
                }
            }
        }

        // --- pins ----------------------------------------------------------
        var pinsDrawn = 0
        var pinHitCount = 0
        if (showPins) {
            // Pads are batched into two paths: regular pads and the test pads that
            // belong to the dummy component. Only the handful of selected /
            // highlighted ones are drawn on their own.
            //
            // The query window is widened by the largest pad that can still be
            // drawn, so a pad whose centre sits just off screen but whose body
            // overlaps the edge is not missed. Clamped, because at board-level zoom
            // an unclamped pad radius would ask for the whole board again.
            val padPad = min(
                max(48f, board.maxPadReach * vp.scale) / vp.scale,
                (visMaxX - visMinX) * 0.25f,
            )
            val pinGrid = board.pinGrid
            val pinHits = pinGrid.query(visMinX - padPad, visMinY - padPad, visMaxX + padPad, visMaxY + padPad)
            val pinHitCount = pinGrid.queryCount
            pinPath.reset()
            testPadPath.reset()
            viaTopPath.reset()
            viaBottomPath.reset()
            mechPadPath.reset()
            // Largest pad that actually lands in the filled pad path this frame. The
            // background-coloured edge is only worth drawing once pads are big
            // enough to carry it, and the board-wide maximum is useless here: one
            // 92 mm bracket tab would switch the line on at fit zoom, where it eats
            // the pads it is supposed to separate.
            var maxPadPx = 0f
            for (hit in 0 until pinHitCount) {
                val p = pinHits[hit]
                if (!sideMatches(board.pinSide(p), vp.side)) continue
                val bx = board.pinX[p]
                val by = board.pinY[p]
                if (bx < visMinX || bx > visMaxX || by < visMinY || by > visMaxY) continue

                // Upstream draws the pad as `diameter * scale` (the value behaves
                // as a radius), so match that rather than halving it.
                val r = board.pinDiameter[p] * vp.scale
                if (r < MIN_PIN_PX) continue
                val target = when {
                    // A via is a hole with a ring of copper around it, not a pad you
                    // can solder to. Drawing it as a filled dot turns a routed board
                    // into a field of noise; a ring reads as what it is. And below
                    // about a pixel and a half the ring is only noise, so at board
                    // level most of them are not drawn at all - they appear as the
                    // user zooms in, which is when they matter.
                    board.pinVia(p) -> {
                        if (r < MIN_VIA_PX) continue
                        if (board.pinSide(p) == BoardModel.SIDE_BOTTOM)
                            viaBottomPath else viaTopPath
                    }
                    board.pinFromDummyComponent(p) -> testPadPath
                    isMechanicalPin(board, p) -> mechPadPath
                    else -> pinPath
                }
                addPadToPath(target, board, p, vp, bx, by, r)
                if (target === pinPath && r > maxPadPx) maxPadPx = r
                pinsDrawn++
            }
            fillPaint.color = palette.pin.toArgb()
            native.drawPath(pinPath, fillPaint)
            // A ball grid's pads sit within microns of each other, so filled they
            // merge into one mass and the grid stops reading as pads. Once they are
            // big enough to carry an edge, a hairline of the background colour
            // around each one puts the gaps back. Same trick as the label halos.
            if (maxPadPx >= PAD_EDGE_MIN_PAD_PX) {
                strokePaint.color = palette.pinEdge.toArgb()
                strokePaint.strokeWidth = PAD_EDGE_PX
                native.drawPath(pinPath, strokePaint)
            }
            fillPaint.color = palette.pinTestPad.toArgb()
            native.drawPath(testPadPath, fillPaint)
            // Ring colour follows the via's layer, so a top via and the bottom via
            // it connects to are visibly two different things. Vias follow the
            // copper switch: they are copper, and on a dense board they are the
            // single largest source of speckle over the part bodies.
            if (showCopper) {
                copperPaint.strokeWidth = 1.4f
                if (!viaTopPath.isEmpty) {
                    copperPaint.color = palette.viaTop.toArgb()
                    native.drawPath(viaTopPath, copperPaint)
                }
                if (!viaBottomPath.isEmpty) {
                    copperPaint.color = palette.viaBottom.toArgb()
                    native.drawPath(viaBottomPath, copperPaint)
                }
            }

            // Mechanical pads are stroked, not filled, and clipped to the board's
            // own drawn edge. Both halves matter: the 10 x 92 mm bracket tab on
            // MS-V388 REV 5.0 is real geometry on GND, but filled it is a black
            // slab over a third of the card, and unclipped it runs 36 mm past the
            // edge the file itself draws. Outlined and clipped, it reads as the
            // mechanical feature it is without dominating the picture.
            //
            // Only mechanical pads are clipped. The corpus says they are the only
            // geometry that reaches far outside the drawn edge: elsewhere the
            // off-edge items are pads that overhang the edge by a fraction of a
            // millimetre, and on MS-V389 REV 6.2 the 164 PCIe card-edge fingers of
            // CN5001 sit 0.25 mm below it because that file's outline stops short.
            // Clipping those would delete real design geometry.
            if (!mechPadPath.isEmpty) {
                val edge = board.edgeBox
                val left = min(
                    vp.boardToScreenX(edge[0], edge[1]),
                    vp.boardToScreenX(edge[2], edge[3]),
                )
                val right = max(
                    vp.boardToScreenX(edge[0], edge[1]),
                    vp.boardToScreenX(edge[2], edge[3]),
                )
                val top = min(
                    vp.boardToScreenY(edge[0], edge[1]),
                    vp.boardToScreenY(edge[2], edge[3]),
                )
                val bottom = max(
                    vp.boardToScreenY(edge[0], edge[1]),
                    vp.boardToScreenY(edge[2], edge[3]),
                )
                native.save()
                native.clipRect(left, top, right, bottom)
                strokePaint.color = palette.mechanicalPad.toArgb()
                strokePaint.strokeWidth = 1.1f
                native.drawPath(mechPadPath, strokePaint)
                native.restore()
            }

            // Selected / highlighted pins. These used to be found by scanning every
            // pin on the board, which is the same O(pinCount) cost the batch pass
            // just paid. The CSR groups give the two sets directly.
            if (selectedComponent >= 0) {
                val range = board.compPinRange(selectedComponent)
                for (k in range) {
                    val p = board.compPinIndex[k]
                    if (p == selectedPin) continue
                    if (highlightNet >= 0 && board.pinNet[p] == highlightNet) continue
                    drawPinMark(native, board, p, vp, palette, MARK_COMPONENT,
                        visMinX, visMinY, visMaxX, visMaxY, showLabels)
                }
            }
            if (highlightNet >= 0) {
                val range = board.netPinRange(highlightNet)
                for (k in range) {
                    val p = board.netPinIndex[k]
                    if (p == selectedPin) continue
                    drawPinMark(native, board, p, vp, palette, MARK_NET,
                        visMinX, visMinY, visMaxX, visMaxY, showLabels)
                }
            }
            if (selectedPin >= 0) {
                drawPinMark(native, board, selectedPin, vp, palette, MARK_SELECTED,
                    visMinX, visMinY, visMaxX, visMaxY, showLabels)
            }
        }

        // --- ratsnest for the highlighted net ------------------------------
        // Straight lines joining the net's pads, so the connection can be followed
        // where the routing itself is hidden - under a pour, under a part, or on a
        // layer that is switched off. Drawn before the labels, which is what keeps
        // the designators readable on top of it.
        if (highlightNet >= 0 && netDisplay and NetDisplay.WEB != 0) {
            val edges = board.netWebEdges(highlightNet)
            if (edges.isNotEmpty()) {
                path.reset()
                var e = 0
                while (e + 1 < edges.size) {
                    val a = edges[e]
                    val b = edges[e + 1]
                    val ax = board.pinX[a]
                    val ay = board.pinY[a]
                    val bx = board.pinX[b]
                    val by = board.pinY[b]
                    path.moveTo(vp.boardToScreenX(ax, ay), vp.boardToScreenY(ax, ay))
                    path.lineTo(vp.boardToScreenX(bx, by), vp.boardToScreenY(bx, by))
                    e += 2
                }
                // Same trick that made the designators readable: a band of the
                // background colour under the line. The ratsnest has to read over
                // pads, copper and part bodies, and a single hairline of any hue
                // disappears into one of them.
                strokePaint.color = palette.background.toArgb()
                strokePaint.strokeWidth = WEB_STROKE_PX + 2.4f
                native.drawPath(path, strokePaint)
                strokePaint.color = palette.netWeb.toArgb()
                strokePaint.strokeWidth = WEB_STROKE_PX
                native.drawPath(path, strokePaint)
            }
        }

        // Part labels come last so pads, copper and the ratsnest cannot sit on top
        // of the text.
        flushLabels(native, palette)

        // The pad picker's rings come after the labels: they are answering a
        // question the user just asked with their finger, and a designator sitting
        // over ring 2 makes the answer ambiguous, which is the one thing this must
        // not be.
        if (pickPins.isNotEmpty())
            drawPickMarkers(native, board, vp, palette, pickPins)

        val ms = (System.nanoTime() - startedAt) / 1_000_000L
        if (ms > 60) {
            val now = System.currentTimeMillis()
            if (now - lastSlowFrameLog > 2000) {
                lastSlowFrameLog = now
                Log.d(
                    TAG, "draw ${ms} ms ${if (compact) "compact" else "full"}: drew $segsDrawn/${board.outlineSegments.size / 4} segs, " +
                        "$partsDrawn/$compHitCount parts in view (${board.componentCount} total), " +
                        "$pinsDrawn/$pinHitCount pins in view (${board.pinCount} total), " +
                        "$tracksDrawn/$tracksSeen tracks in view " +
                        "(${board.copper?.trackCount ?: 0} total), " +
                        "grid ${board.pinGrid.cellCount} cells " +
                        "at scale ${vp.scale}, window ${visMinX.toInt()},${visMinY.toInt()} .. " +
                        "${visMaxX.toInt()},${visMaxY.toInt()}"
                )
            }
        }
    }

    /**
     * Font size for a part label. Upstream draws part names at a fixed 10 px, which
     * is unreadable on a phone, so the text scales with the part instead: the width
     * term is the largest size whose glyphs still fit the box (`0.62` is the average
     * glyph width as a fraction of the font size), the height term keeps the text
     * inside the outline, and [MAX_LABEL_PX] stops it becoming a banner.
     */
    /**
     * Draws the routed copper overlapping the visible window and returns the
     * number of segments drawn.
     *
     * Two decisions carry this pass. Segments are batched by quantised screen
     * width, because one [android.graphics.Path] carries one stroke width and a
     * real board uses 26 different ones - without batching, a 300k-segment board
     * is 300k draw calls. And any segment narrower than half a pixel on screen
     * is skipped: at board level that removes most of the copper-pour outlines,
     * which is both the honest picture and the cheapest one.
     */
    private fun drawCopper(
        canvas: android.graphics.Canvas,
        copper: CopperModel,
        vp: Viewport,
        palette: BoardPalette,
        showPours: Boolean,
        visMinX: Float,
        visMinY: Float,
        visMaxX: Float,
        visMaxY: Float,
    ): Int {
        for (cls in copperPaths.indices)
            for (b in copperPaths[cls].indices)
                copperPaths[cls][b].reset()

        val hits = copper.trackGrid.query(visMinX, visMinY, visMaxX, visMaxY)
        val hitCount = copper.trackGrid.queryCount
        val x1 = copper.trackX1
        val y1 = copper.trackY1
        val x2 = copper.trackX2
        val y2 = copper.trackY2
        val width = copper.trackWidth
        val trackLayer = copper.trackLayer
        val flags = copper.trackFlags
        val layerSide = copper.layerSide
        val scale = vp.scale
        val minW = copperWidths[0]
        var drawn = 0
        for (hit in 0 until hitCount) {
            val t = hits[hit]
            val isPour = (flags[t] and CopperModel.FLAG_TRACK_POUR) != 0
            if (isPour && !showPours) continue
            val bx1 = x1[t].toFloat()
            val by1 = y1[t].toFloat()
            val bx2 = x2[t].toFloat()
            val by2 = y2[t].toFloat()
            if ((bx1 < visMinX && bx2 < visMinX) || (bx1 > visMaxX && bx2 > visMaxX) ||
                (by1 < visMinY && by2 < visMinY) || (by1 > visMaxY && by2 > visMaxY)
            ) continue
            val wpx = width[t] * scale
            if (wpx < minW) continue
            // 0 = top signal, 1 = top pour, 2 = bottom signal, 3 = bottom pour.
            val cls = (if (layerSide[trackLayer[t]] == BoardModel.SIDE_BOTTOM) 2 else 0) +
                (if (isPour) 1 else 0)
            val p = copperPaths[cls][bucketFor(wpx)]
            p.moveTo(vp.boardToScreenX(bx1, by1), vp.boardToScreenY(bx1, by1))
            p.lineTo(vp.boardToScreenX(bx2, by2), vp.boardToScreenY(bx2, by2))
            drawn++
        }

        copperPaint.color = palette.copperTop.toArgb()
        for (cls in 0 until 4) {
            copperPaint.color = when (cls) {
                0 -> palette.copperTop.toArgb()
                1 -> palette.pourTop.toArgb()
                2 -> palette.copperBottom.toArgb()
                else -> palette.pourBottom.toArgb()
            }
            for (b in copperWidths.indices) {
                val p = copperPaths[cls][b]
                if (p.isEmpty) continue
                copperPaint.strokeWidth = copperWidths[b]
                canvas.drawPath(p, copperPaint)
            }
        }

        return drawn
    }

    /**
     * The highlighted net's own traces, redrawn in one colour over the rest of the
     * copper.
     *
     * The net's segments come out of a CSR index built once per board, so this
     * costs the routing of one net rather than another sweep of the whole copper
     * layer, which on a GPU board is three hundred thousand segments.
     *
     * [showPours] gates the net's pour outlines the same way the copper pass gates
     * every other pour. Power nets carry their plane's outline in the same index,
     * and switching pours off should quieten them down too.
     */
    private fun drawNetTraces(
        canvas: android.graphics.Canvas,
        board: BoardModel,
        vp: Viewport,
        palette: BoardPalette,
        highlightNet: Int,
        showPours: Boolean,
        visMinX: Float,
        visMinY: Float,
        visMaxX: Float,
        visMaxY: Float,
    ) {
        val copper = board.copper ?: return
        if (highlightNet < 0 || highlightNet >= board.netCount) return

        highlightPath.reset()
        val range = copper.netTrackRange(highlightNet)
        for (k in range) {
            val t = copper.netTrackIndex[k]
            if (!showPours && copper.trackIsPour(t)) continue
            val bx1 = copper.trackX1[t].toFloat()
            val by1 = copper.trackY1[t].toFloat()
            val bx2 = copper.trackX2[t].toFloat()
            val by2 = copper.trackY2[t].toFloat()
            if ((bx1 < visMinX && bx2 < visMinX) || (bx1 > visMaxX && bx2 > visMaxX) ||
                (by1 < visMinY && by2 < visMinY) || (by1 > visMaxY && by2 > visMaxY)
            ) continue
            highlightPath.moveTo(vp.boardToScreenX(bx1, by1), vp.boardToScreenY(bx1, by1))
            highlightPath.lineTo(vp.boardToScreenX(bx2, by2), vp.boardToScreenY(bx2, by2))
        }
        if (highlightPath.isEmpty) return
        copperPaint.color = palette.netHighlight.toArgb()
        // Thicker than any real trace on the board: the highlighted net has to win
        // against the routing around it, including where the two overlap.
        copperPaint.strokeWidth = max(1.6f, 6f * vp.scale)
        canvas.drawPath(highlightPath, copperPaint)
    }

    /** Index of the smallest batched stroke width that is at least [wpx]. */
    private fun bucketFor(wpx: Float): Int {
        var lo = 0
        var hi = copperWidths.size - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (copperWidths[mid] >= wpx) hi = mid else lo = mid + 1
        }
        return lo
    }

    private fun labelSizeFor(label: String, wpx: Float, hpx: Float): Float {
        val byWidth = (wpx - 4f) / (0.62f * label.length)
        return currentLabelScale * min(MAX_LABEL_PX, max(MIN_LABEL_PX, min(hpx * 0.5f, byWidth)))
    }

    /**
     * Queues a part label for drawing at the end of the frame. Labels are deferred
     * because pads, vias and copper are painted after the part outlines and would
     * otherwise cover the designator.
     */
    private fun queueLabel(text: String, x: Float, y: Float, size: Float, colour: Int) {
        if (labelCount == labelTexts.size) {
            val grown = labelCount * 2
            labelTexts = labelTexts.copyOf(grown)
            labelXs = labelXs.copyOf(grown)
            labelYs = labelYs.copyOf(grown)
            labelSizes = labelSizes.copyOf(grown)
            labelColours = labelColours.copyOf(grown)
        }
        labelTexts[labelCount] = text
        labelXs[labelCount] = x
        labelYs[labelCount] = y
        labelSizes[labelCount] = size
        labelColours[labelCount] = colour
        labelCount++
    }

    private fun flushLabels(canvas: android.graphics.Canvas, palette: BoardPalette) {
        val right = canvas.width.toFloat()
        for (i in 0 until labelCount) {
            val text = labelTexts[i] ?: continue
            textPaint.textSize = labelSizes[i]
            // A part on the board edge centres its name on a point near the edge
            // of the canvas, and half of it falls off screen. Sliding the text
            // back inside is cheaper than losing the designator the user is
            // looking for - at fit zoom that cut off J30, J20 and MEC3.
            var x = labelXs[i]
            val tw = textPaint.measureText(text)
            if (x + tw > right) x = right - tw
            if (x < 0f) x = 0f
            drawLabelWithHalo(canvas, text, x, labelYs[i], labelSizes[i],
                labelColours[i], palette.background)
        }
        labelCount = 0
    }

    /**
     * Draws [label] with a band of the background colour behind the glyphs.
     *
     * Every label gets one, not only the ones that spill outside their part. A
     * designator that fits its outline still sits on top of that part's own pads,
     * and on the light canvas a near-black name over near-black pads is the
     * unreadable case: U812 and its neighbours are legible in the reference
     * viewers because the text carries its own background, and no amount of
     * palette tuning fixes a glyph the same colour as the thing behind it.
     *
     * Assumes `textPaint.textSize` is already set.
     */
    private fun drawLabelWithHalo(
        canvas: android.graphics.Canvas,
        label: String,
        x: Float,
        y: Float,
        size: Float,
        colour: Int,
        halo: Color,
    ) {
        textPaint.style = Paint.Style.FILL_AND_STROKE
        textPaint.strokeWidth = size * 0.35f
        textPaint.color = halo.copy(alpha = 0.85f).toArgb()
        canvas.drawText(label, x, y, textPaint)
        textPaint.style = Paint.Style.FILL
        textPaint.color = colour
        canvas.drawText(label, x, y, textPaint)
    }

    /**
     * Radius, in screen pixels, of the ring drawn around pad [p]. Both the marker
     * and the follow-up tap use this, so the line the user aims at and the area that
     * answers are the same line.
     */
    private fun pickRingPx(board: BoardModel, vp: Viewport, p: Int): Float =
        PadSnap.ringPx(board.pinDiameter[p], vp.scale)

    /**
     * Numbered rings around the pads under the finger. The number is what the card
     * beside the tap lists, so ring 3 on the board has to be row 3 in the card.
     *
     * The ring is drawn outside the pad rather than on its edge, so it never hides
     * the pad's own shape - a square pad inside a ring still reads as a square pad.
     */
    private fun drawPickMarkers(
        canvas: android.graphics.Canvas,
        board: BoardModel,
        vp: Viewport,
        palette: BoardPalette,
        pickPins: IntArray,
    ) {
        val colour = palette.pickMarker.toArgb()
        val right = canvas.width.toFloat()
        val bottom = canvas.height.toFloat()
        for (i in pickPins.indices) {
            val p = pickPins[i]
            if (p < 0 || p >= board.pinCount) continue
            val bx = board.pinX[p]
            val by = board.pinY[p]
            val sx = vp.boardToScreenX(bx, by)
            val sy = vp.boardToScreenY(bx, by)
            if (sx < -60f || sy < -60f || sx > right + 60f || sy > bottom + 60f) continue

            val r = pickRingPx(board, vp, p)
            strokePaint.color = colour
            strokePaint.strokeWidth = 2f
            canvas.drawCircle(sx, sy, r, strokePaint)

            // The number sits outside the ring, and on the other side when the ring
            // is near the edge of the canvas - the same reason part labels slide
            // back inside rather than losing their text.
            textPaint.textSize = PICK_LABEL_PX
            val label = (i + 1).toString()
            val tw = textPaint.measureText(label)
            var lx = sx + r + 3f
            if (lx + tw > right) lx = sx - r - 3f - tw
            var ly = sy - r - 3f
            if (ly < PICK_LABEL_PX) ly = min(sy + r + 3f + PICK_LABEL_PX, bottom - 3f)
            drawLabelWithHalo(canvas, label, lx, ly, PICK_LABEL_PX, colour, palette.background)
        }
    }

    /**
     * Draws one selected / highlighted pin, on its own rather than in the batched
     * pad path. [mark] decides the styling; see MARK_*.
     */
    private fun drawPinMark(
        canvas: android.graphics.Canvas,
        board: BoardModel,
        p: Int,
        vp: Viewport,
        palette: BoardPalette,
        mark: Int,
        visMinX: Float,
        visMinY: Float,
        visMaxX: Float,
        visMaxY: Float,
        showLabels: Boolean,
    ) {
        if (p < 0 || p >= board.pinCount) return
        if (!sideMatches(board.pinSide(p), vp.side)) return

        val bx = board.pinX[p]
        val by = board.pinY[p]
        if (bx < visMinX || bx > visMaxX || by < visMinY || by > visMaxY) return

        val sx = vp.boardToScreenX(bx, by)
        val sy = vp.boardToScreenY(bx, by)
        var r = board.pinDiameter[p] * vp.scale

        when (mark) {
            MARK_SELECTED -> {
                r = max(r, 3f)
                fillPaint.color = palette.selectedPin.toArgb()
                singlePadPath.reset()
                addPadToPath(singlePadPath, board, p, vp, bx, by, r)
                canvas.drawPath(singlePadPath, fillPaint)
                strokePaint.color = palette.selectedPin.toArgb()
                strokePaint.strokeWidth = 1.5f
                canvas.drawCircle(sx, sy, r + 4f, strokePaint)
            }
            MARK_NET -> {
                r = max(r, 3f)
                fillPaint.color = palette.netHighlight.toArgb()
                singlePadPath.reset()
                addPadToPath(singlePadPath, board, p, vp, bx, by, r)
                canvas.drawPath(singlePadPath, fillPaint)
            }
            else -> {
                strokePaint.color = palette.selectedPart.toArgb()
                strokePaint.strokeWidth = 1.4f
                singlePadPath.reset()
                addPadToPath(singlePadPath, board, p, vp, bx, by, max(r, 2f))
                canvas.drawPath(singlePadPath, strokePaint)
            }
        }

        if (showLabels) {
            textPaint.textSize = PIN_LABEL_PX
            val label = board.pinName(p)
            val tw = textPaint.measureText(label)
            drawLabelWithHalo(canvas, label, sx - tw / 2f, sy - r - 6f,
                PIN_LABEL_PX, palette.pinText.toArgb(), palette.background)
        }
    }

    /**
     * True when pin [p] belongs to a part flagged as a scattered mechanical group.
     * The owner is -1 for a pin no component claims, and [BoardModel.compScattered]
     * indexes its flag array directly, so the guard is load-bearing.
     */
    private fun isMechanicalPin(board: BoardModel, p: Int): Boolean {
        val owner = board.pinComp[p]
        return owner >= 0 && board.compScattered(owner)
    }

    /**
     * Adds pin [p]'s pad to [path] in screen space. Round pads, and every pad
     * from a format that stores only a diameter, go in as a circle. A pad whose
     * real outline is elongated goes in as its four corners, pushed through the
     * viewport like any other board geometry — so rotation and mirroring come out
     * right without a canvas transform and without breaking the batch.
     *
     * That is the difference between a 1900 x 55 mil bracket tab and the 48 mm
     * disc a circle would put in its place.
     */
    private fun addPadToPath(
        path: android.graphics.Path,
        board: BoardModel,
        p: Int,
        vp: Viewport,
        bx: Float,
        by: Float,
        r: Float,
    ) {
        if (!board.pinPadRect(p)) {
            path.addCircle(vp.boardToScreenX(bx, by), vp.boardToScreenY(bx, by), r,
                android.graphics.Path.Direction.CW)
            return
        }
        val hw = board.pinPadW[p] * 0.5f
        val hh = board.pinPadH[p] * 0.5f
        val rad = Math.toRadians(board.pinPadRot[p].toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        // Half-axes of the pad in board space: the width axis, then the height
        // axis at right angles to it.
        val ux = c * hw
        val uy = s * hw
        val vx = -s * hh
        val vy = c * hh
        path.moveTo(vp.boardToScreenX(bx + ux + vx, by + uy + vy),
            vp.boardToScreenY(bx + ux + vx, by + uy + vy))
        path.lineTo(vp.boardToScreenX(bx + ux - vx, by + uy - vy),
            vp.boardToScreenY(bx + ux - vx, by + uy - vy))
        path.lineTo(vp.boardToScreenX(bx - ux - vx, by - uy - vy),
            vp.boardToScreenY(bx - ux - vx, by - uy - vy))
        path.lineTo(vp.boardToScreenX(bx - ux + vx, by - uy + vy),
            vp.boardToScreenY(bx - ux + vx, by - uy + vy))
        path.close()
    }

    /**
     * Adds a part polygon to [path] in screen space; board coordinates must never
     * reach the canvas. The path is not reset, so many polygons share one draw call.
     */
    private fun addPolygon(
        path: android.graphics.Path,
        poly: FloatArray,
        base: Int,
        count: Int,
        vp: Viewport,
    ) {
        var bx = poly[base]
        var by = poly[base + 1]
        path.moveTo(vp.boardToScreenX(bx, by), vp.boardToScreenY(bx, by))
        for (k in 1 until count) {
            bx = poly[base + k * 2]
            by = poly[base + k * 2 + 1]
            path.lineTo(vp.boardToScreenX(bx, by), vp.boardToScreenY(bx, by))
        }
        path.close()
    }

    /**
     * Adds packed x1,y1,x2,y2 board-space segments to [path], skipping off-screen
     * ones. The grid narrows the candidates; the per-segment test is still needed
     * because a cell that overlaps the window does not mean every segment in it
     * does, and a long segment is stored in every cell it crosses.
     *
     * [from] and [until] restrict the range of segment indices that are drawn, so
     * one array can hold the board edge and the interior artwork and be stroked in
     * two weights.
     */
    private fun appendSegmentPairs(
        path: android.graphics.Path,
        seg: IntArray,
        grid: SpatialGrid,
        vp: Viewport,
        visMinX: Float,
        visMinY: Float,
        visMaxX: Float,
        visMaxY: Float,
        from: Int = 0,
        until: Int = Int.MAX_VALUE,
    ): Int {
        val hits = grid.query(visMinX, visMinY, visMaxX, visMaxY)
        val hitCount = grid.queryCount
        var drawn = 0
        for (hit in 0 until hitCount) {
            val s = hits[hit]
            if (s < from || s >= until) continue
            val i = s * 4
            if (i + 3 >= seg.size) continue
            val bx1 = seg[i].toFloat()
            val by1 = seg[i + 1].toFloat()
            val bx2 = seg[i + 2].toFloat()
            val by2 = seg[i + 3].toFloat()
            if ((bx1 < visMinX && bx2 < visMinX) || (bx1 > visMaxX && bx2 > visMaxX) ||
                (by1 < visMinY && by2 < visMinY) || (by1 > visMaxY && by2 > visMaxY)
            ) continue
            path.moveTo(vp.boardToScreenX(bx1, by1), vp.boardToScreenY(bx1, by1))
            path.lineTo(vp.boardToScreenX(bx2, by2), vp.boardToScreenY(bx2, by2))
            drawn++
        }
        return drawn
    }

    /** Adds packed x,y board-space points as dots, skipping off-screen ones. */
    private fun appendPoints(
        path: android.graphics.Path,
        pts: IntArray,
        vp: Viewport,
        visMinX: Float,
        visMinY: Float,
        visMaxX: Float,
        visMaxY: Float,
    ): Int {
        var i = 0
        var drawn = 0
        while (i + 1 < pts.size) {
            val bx = pts[i].toFloat()
            val by = pts[i + 1].toFloat()
            if (bx in visMinX..visMaxX && by in visMinY..visMaxY) {
                path.addCircle(vp.boardToScreenX(bx, by), vp.boardToScreenY(bx, by), 1f,
                    android.graphics.Path.Direction.CW)
                drawn++
            }
            i += 2
        }
        return drawn
    }

    fun sideMatches(elementSide: Int, viewSide: Int): Boolean =
        elementSide == BoardModel.SIDE_BOTH || elementSide == viewSide || viewSide == BoardModel.SIDE_BOTH

    /**
     * Nearest pin within [radiusPx] of the tap, else the component whose box
     * contains the tap. Returns null when nothing is there.
     */
    fun hitTest(
        board: BoardModel,
        vp: Viewport,
        sx: Float,
        sy: Float,
        radiusPx: Float = 18f,
    ): HitResult? {
        val b = FloatArray(2)
        vp.screenToBoard(sx, sy, b)
        val bx = b[0]
        val by = b[1]
        val radiusBoard = radiusPx / vp.scale

        // Grid query around the tap. This runs on the UI thread for every tap, and
        // the old linear sweep over every pin was the same cost as a full frame.
        val pinGrid = board.pinGrid
        val hits = pinGrid.query(bx - radiusBoard, by - radiusBoard, bx + radiusBoard, by + radiusBoard)
        val radiusSq = radiusBoard * radiusBoard
        var bestPin = -1
        var bestDist = Float.MAX_VALUE
        for (hit in 0 until pinGrid.queryCount) {
            val p = hits[hit]
            if (!sideMatches(board.pinSide(p), vp.side)) continue
            val dx = board.pinX[p] - bx
            val dy = board.pinY[p] - by
            val dist = dx * dx + dy * dy
            if (dist <= radiusSq && dist < bestDist) {
                bestDist = dist
                bestPin = p
            }
        }
        if (bestPin >= 0) {
            // A malformed file can leave a pin owned by a component that does not
            // exist. Report the pin, but no component, rather than handing the UI
            // an index that is out of range for the component tables.
            val owner = board.pinComp[bestPin]
            return HitResult(if (owner in 0 until board.componentCount) owner else -1, bestPin)
        }

        val compGrid = board.componentGrid
        val compHits = compGrid.query(bx, by, bx, by)
        for (hit in 0 until compGrid.queryCount) {
            val c = compHits[hit]
            if (board.compDummy(c)) continue
            if (!sideMatches(board.compSide(c), vp.side)) continue
            if (bx >= board.compMinX[c] && bx <= board.compMaxX[c] &&
                by >= board.compMinY[c] && by <= board.compMaxY[c]
            ) {
                val pin = firstPinOf(board, c)
                return HitResult(c, pin)
            }
        }
        return null
    }

    /**
     * Nearest pad centre to a screen position, for measuring. Unlike [hitTest]
     * this does not fall back to the component box: a measurement wants a pad, and
     * a pad's centre is the datasheet number. When nothing is within [radiusPx] of
     * a centre, and no pad outline contains the point, the raw board point is
     * returned instead, so a bare trace or a blank spot can still be measured to.
     */
    fun snapForMeasure(
        board: BoardModel,
        vp: Viewport,
        sx: Float,
        sy: Float,
        radiusPx: Float = 26f,
    ): MeasurePoint {
        val b = FloatArray(2)
        vp.screenToBoard(sx, sy, b)
        // PadSnap widens the query by the largest pad on the board, so a tap in the
        // middle of a long bracket pad still finds that pad's centre. That widening
        // costs the same at every zoom: it is a board-space box, and the grid
        // already bounds how many pins fall in it.
        return PadSnap.nearest(
            board = board,
            x = b[0],
            y = b[1],
            radiusBoard = radiusPx / vp.scale,
            accept = { p -> sideMatches(board.pinSide(p), vp.side) },
        )
    }

    /**
     * The pads one tap could mean, nearest first, filtered to the side that is
     * showing.
     *
     * The UI asks this instead of taking [hitTest]'s single answer whenever a tap
     * is ambiguous: at 400% a fingertip is wider than the gap between the pads of a
     * SOT-23, and picking the nearest centre then is a coin toss. Returning the
     * whole short list lets the app show the choices instead of guessing wrong.
     */
    fun pickCandidates(
        board: BoardModel,
        vp: Viewport,
        sx: Float,
        sy: Float,
        radiusPx: Float = PICK_RADIUS_PX,
        limit: Int = 6,
    ): IntArray {
        val b = FloatArray(2)
        vp.screenToBoard(sx, sy, b)
        return PadSnap.candidates(
            board = board,
            x = b[0],
            y = b[1],
            radiusBoard = radiusPx / vp.scale,
            limit = limit,
            minSeparationBoard = PICK_SEP_PX / vp.scale,
            accept = { p -> sideMatches(board.pinSide(p), vp.side) },
        )
    }

    /**
     * Which of [pickPins] a follow-up tap landed on, or -1 if it landed on none of
     * them.
     *
     * Measured from the ring the user is aiming at, not from the pad's centre: the
     * ring is drawn outside the pad, so on a large pad the centre is a hundred
     * pixels from the line they were pointing at. A tap that misses every ring is
     * not an answer to the picker, it is a new question, and it falls through to a
     * fresh query rather than to a wrong selection.
     */
    fun pickAt(
        board: BoardModel,
        vp: Viewport,
        pickPins: IntArray,
        sx: Float,
        sy: Float,
        slopPx: Float = PICK_TAP_SLOP_PX,
    ): Int {
        if (pickPins.isEmpty()) return -1
        val cx = FloatArray(pickPins.size)
        val cy = FloatArray(pickPins.size)
        val ring = FloatArray(pickPins.size)
        for (i in pickPins.indices) {
            val p = pickPins[i]
            if (p < 0 || p >= board.pinCount) continue
            cx[i] = vp.boardToScreenX(board.pinX[p], board.pinY[p])
            cy[i] = vp.boardToScreenY(board.pinX[p], board.pinY[p])
            ring[i] = PadSnap.ringPx(board.pinDiameter[p], vp.scale)
        }
        return PadSnap.pickAt(pickPins, cx, cy, ring, sx, sy, slopPx)
    }

    private fun firstPinOf(board: BoardModel, component: Int): Int {
        val range = board.compPinRange(component)
        return if (range.isEmpty()) -1 else board.compPinIndex[range.first]
    }

    /**
     * First pin of [component], or -1. Prefer this over [pinsOf] when only one
     * pin is needed: pinsOf copies the whole group, which for a large component
     * is a large allocation on the UI thread.
     */
    fun firstPinOfComponent(board: BoardModel, component: Int): Int = firstPinOf(board, component)

    /** First pin of [net], or -1. See [firstPinOfComponent]. */
    fun firstPinOfNet(board: BoardModel, net: Int): Int {
        val range = board.netPinRange(net)
        return if (range.isEmpty()) -1 else board.netPinIndex[range.first]
    }

    /** Pins belonging to [component]. */
    fun pinsOf(board: BoardModel, component: Int): IntArray {
        val range = board.compPinRange(component)
        return board.compPinIndex.copyOfRange(range.first, range.last + 1)
    }

    /** Pins belonging to [net]. */
    fun pinsOfNet(board: BoardModel, net: Int): IntArray {
        val range = board.netPinRange(net)
        return board.netPinIndex.copyOfRange(range.first, range.last + 1)
    }
}
