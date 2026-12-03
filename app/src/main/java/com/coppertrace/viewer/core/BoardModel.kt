package com.coppertrace.viewer.core

/**
 * A parsed board, flattened into primitive arrays so drawing a 50k-pin board
 * stays allocation-free. All coordinates are in board units (mil for .brd);
 * [unitsPerMm] converts them to millimetres.
 */
class BoardModel(
    val formatName: String,
    val unitsPerMm: Float,

    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int,

    val componentCount: Int,
    val compName: IntArray,
    val compMfg: IntArray,
    val compPinCount: IntArray,
    val compType: IntArray,
    val compFlags: IntArray,
    val compCenterX: FloatArray,
    val compCenterY: FloatArray,
    val compExpanse: FloatArray,
    /** Packed x/y pairs: the 4-corner outline (if any) followed by the hull. */
    val compPoly: FloatArray,
    /** Index into [compPoly] where this component's polygons start. */
    val compPolyOffset: IntArray,
    val compHullCount: IntArray,
    val compMinX: FloatArray,
    val compMinY: FloatArray,
    val compMaxX: FloatArray,
    val compMaxY: FloatArray,

    val pinCount: Int,
    val pinComp: IntArray,
    val pinNet: IntArray,
    val pinNumber: IntArray,
    val pinName: IntArray,
    val pinFlags: IntArray,
    val pinX: FloatArray,
    val pinY: FloatArray,
    val pinDiameter: FloatArray,

    /**
     * Real pad outlines, in board units: full width, full height and rotation in
     * degrees. Empty when the format does not describe pad geometry — a .brd
     * boardview only stores a diameter — in which case the renderer draws the
     * round `pinDiameter` dot it has always drawn.
     *
     * This matters more than it sounds: a bracket tab or an antenna contact can
     * be 1900 x 55 mil, and drawing that as a circle puts a 48 mm disc on the
     * board. GenCAD carries the true outline in `$PADS`, so the pads it feeds
     * these arrays are drawn as the shapes they are.
     */
    val pinPadW: FloatArray = FloatArray(0),
    val pinPadH: FloatArray = FloatArray(0),
    val pinPadRot: FloatArray = FloatArray(0),

    val netCount: Int,
    val netName: IntArray,
    val netNumber: IntArray,
    val netPinCount: IntArray,
    val netFlags: IntArray,

    val outlinePoints: IntArray,

    /**
     * Packed x1,y1,x2,y2 board-space segments from the file's board section.
     * GenCAD puts more than the board edge in here: most of it is copper-pour and
     * keepout artwork that happens to live in the same section, so the outer
     * boundary is kept at the head of the array and [outlineEdgeCount] says where
     * it stops. Formats that cannot tell the two apart leave the count at the
     * segment total, which draws everything as edge, as before.
     */
    val outlineSegments: IntArray,
    val outlineEdgeCount: Int = outlineSegments.size / 4,

    val strings: Array<String>,

    /**
     * Routed copper, when the format carries it. Null for formats that do not
     * (a .brd boardview has no copper at all), which is why the renderer treats
     * it as an optional pass rather than a table that is always there.
     */
    val copper: CopperModel? = null,
) {
    fun compName(i: Int) = strings[safeIndex(compName, i)]
    fun compMfg(i: Int) = strings[safeIndex(compMfg, i)]
    fun pinNumber(i: Int) = strings[safeIndex(pinNumber, i)]
    fun pinName(i: Int) = strings[safeIndex(pinName, i)]
    fun netName(i: Int) = strings[safeIndex(netName, i)]

    /** Corrupt files can hold a string offset that is not in the pool. */
    private fun safeIndex(table: IntArray, i: Int): Int {
        if (i < 0 || i >= table.size) return 0
        val s = table[i]
        return if (s in strings.indices) s else 0
    }

    fun compSmd(i: Int) = compFlags[i] and FLAG_COMP_SMD != 0
    fun compDummy(i: Int) = compFlags[i] and FLAG_COMP_DUMMY != 0
    fun compHasOutline(i: Int) = compFlags[i] and FLAG_COMP_HAS_OUTLINE != 0
    fun compHasHull(i: Int) = compFlags[i] and FLAG_COMP_HAS_HULL != 0

    /** True for a mechanical group whose pads are scattered, not a footprint. */
    fun compScattered(i: Int) = compFlags[i] and FLAG_COMP_SCATTERED != 0
    fun compSide(i: Int) = (compFlags[i] ushr COMP_SIDE_SHIFT) and 0x3

    /** Pin::type needs three bits (values 0..4), so the mask must not be 0x3. */
    fun pinType(i: Int) = pinFlags[i] and 0x7
    fun pinFromDummyComponent(i: Int) = pinFlags[i] and FLAG_PIN_DUMMY_COMP != 0
    fun pinSide(i: Int) = (pinFlags[i] ushr PIN_SIDE_SHIFT) and 0x3

    /**
     * A via, drawn as a ring instead of a filled pad: the hole is the point of
     * it, and a filled dot at board-level zoom turns a routed board into soup.
     */
    fun pinVia(i: Int) = pinFlags[i] and FLAG_PIN_VIA != 0

    /**
     * True when pin [i] has a real rectangular outline in [pinPadW]/[pinPadH]
     * rather than just a diameter. Round pads report false so the renderer keeps
     * drawing them as circles.
     */
    fun pinPadRect(i: Int): Boolean =
        i < pinPadW.size && i < pinPadH.size &&
            pinPadW[i] > 0f && pinPadH[i] > 0f &&
            kotlin.math.abs(pinPadW[i] - pinPadH[i]) > 0.01f * maxOf(pinPadW[i], pinPadH[i])

    /**
     * Half the diagonal of the largest rectangular pad, in board units: how far
     * a pad can reach from its own centre. The culling window is widened by this
     * so a long pad whose centre sits just off screen is still drawn.
     */
    val maxPadReach: Float by lazy {
        var best = 0f
        for (i in pinPadW.indices) {
            if (i >= pinPadH.size) break
            val w = pinPadW[i]; val h = pinPadH[i]
            if (w <= 0f || h <= 0f) continue
            val d = kotlin.math.hypot(w.toDouble(), h.toDouble()) * 0.5
            if (d > best) best = d.toFloat()
        }
        best
    }

    /**
     * Box of the board's own boundary: `minX,minY,maxX,maxY` in board units, taken
     * from the edge segments only. It is not the same as the model box, because the
     * model box also covers pins and copper that a bad footprint throws off the card
     * - MS-V388 REV 5.0 has a 10 x 92 mm bracket tab on GND whose far end sits 36 mm
     * outside the edge the file itself draws. Framing and clipping use this box;
     * degenerate files (no edge segments) fall back to the model box.
     */
    val edgeBox: FloatArray by lazy {
        var x0 = Float.MAX_VALUE
        var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE
        var y1 = -Float.MAX_VALUE
        for (i in 0 until outlineEdgeCount) {
            val o = i * 4
            if (o + 3 >= outlineSegments.size) break
            x0 = minOf(x0, minOf(outlineSegments[o].toFloat(), outlineSegments[o + 2].toFloat()))
            x1 = maxOf(x1, maxOf(outlineSegments[o].toFloat(), outlineSegments[o + 2].toFloat()))
            y0 = minOf(y0, minOf(outlineSegments[o + 1].toFloat(), outlineSegments[o + 3].toFloat()))
            y1 = maxOf(y1, maxOf(outlineSegments[o + 1].toFloat(), outlineSegments[o + 3].toFloat()))
        }
        if (x1 < x0 || y1 < y0) {
            floatArrayOf(minX.toFloat(), minY.toFloat(), maxX.toFloat(), maxY.toFloat())
        } else {
            floatArrayOf(x0, y0, x1, y1)
        }
    }

    fun netGround(i: Int) = netFlags[i] and FLAG_NET_GROUND != 0
    fun netSide(i: Int) = (netFlags[i] ushr COMP_SIDE_SHIFT) and 0x3

    /** Start index and vertex count of the polygon to draw for component [i]. */
    fun polygonStart(i: Int): Int = compPolyOffset[i] + if (compHasHull(i)) 8 else 0

    /**
     * Upstream draws the convex hull when the parser produced one, otherwise the
     * four-point `outline` box that sits at the head of the block. Most parts
     * have no hull, so the box fallback is what draws the bulk of the geometry.
     *
     * Clamped against the polygon array: `comp_hull_count` comes straight out of
     * the file, and a value larger than the vertices the decoder actually stored
     * would make the renderer read past the end of [compPoly] and kill the app.
     */
    fun polygonVertices(i: Int): Int {
        val start = polygonStart(i)
        val want = if (compHasHull(i)) compHullCount[i] else 4
        val room = (compPoly.size - start) / 2
        return if (want < room) want else room.coerceAtLeast(0)
    }

    /**
     * Pins grouped by owning component, as a CSR index: the pins of component
     * [c] are `compPinIndex[compPinStart[c] until compPinStart[c+1]]`. Parsers
     * do not keep pins in component order (GenCAD appends every via at the
     * end), so the order is rebuilt once here instead of scanned per tap.
     */
    val compPinStart: IntArray by lazy { groupStarts(pinComp, componentCount) }
    val compPinIndex: IntArray by lazy { groupOrder(pinComp, componentCount, compPinStart) }

    /** Pins grouped by net, same CSR shape as [compPinIndex]. */
    val netPinStart: IntArray by lazy { groupStarts(pinNet, netCount) }
    val netPinIndex: IntArray by lazy { groupOrder(pinNet, netCount, netPinStart) }

    /**
     * Spatial index over pin positions. The renderer and the tap handler use it so
     * a frame costs what is on screen instead of what is in the file: without it a
     * 50k-pin board pays a full pin sweep per frame to draw a few hundred pads.
     */
    val pinGrid: SpatialGrid by lazy { SpatialGrid.ofPoints(pinX, pinY) }

    /** Spatial index over component boxes. */
    val componentGrid: SpatialGrid by lazy {
        SpatialGrid.ofBoxes(compMinX, compMinY, compMaxX, compMaxY)
    }

    /** Spatial index over the board edge segments, which dominate GenCAD files. */
    val outlineGrid: SpatialGrid by lazy { SpatialGrid.ofSegments(outlineSegments) }

    /** Half-open range of pin indices owned by component [c]. */
    fun compPinRange(c: Int): IntRange {
        if (c < 0 || c >= componentCount) return IntRange.EMPTY
        return compPinStart[c] until compPinStart[c + 1]
    }

    /** Half-open range of pin indices belonging to net [n]. */
    fun netPinRange(n: Int): IntRange {
        if (n < 0 || n >= netCount) return IntRange.EMPTY
        return netPinStart[n] until netPinStart[n + 1]
    }

    private val webCache = HashMap<Int, IntArray>()

    /**
     * Ratsnest for net [n]: the edges of a minimum spanning tree over the net's
     * pads, as pin-index pairs `[a0, b0, a1, b1, ...]`.
     *
     * This is what the reference viewers draw when they show where a net is
     * connected: straight lines joining every pad with the least total copper, so
     * the shape of the connection stays visible where the real routing is buried
     * under a pour or hidden behind a part. A tree, not a chain: the pads of a net
     * come out of GenCAD in file order, which puts every via of the net at the
     * end, so joining them in that order draws lines across the whole card.
     *
     * Nets wider than [MAX_WEB_PINS] answer empty. Power and ground on a GPU
     * board run to sixteen thousand pads; a tree over that is 280M distance
     * evaluations, a visible freeze on a phone, and a solid haze of lines that
     * says nothing. Those nets are read from their copper, not from a ratsnest.
     *
     * Cached per net because the renderer asks once per frame. Only the draw
     * thread calls this, so the cache needs no locking.
     */
    fun netWebEdges(net: Int): IntArray {
        if (net < 0 || net >= netCount) return EMPTY_PINS
        webCache[net]?.let { return it }
        val edges = buildWeb(net)
        webCache[net] = edges
        return edges
    }

    private fun buildWeb(net: Int): IntArray {
        val from = netPinStart[net]
        val to = netPinStart[net + 1]
        val n = to - from
        if (n < 2 || n > MAX_WEB_PINS) return EMPTY_PINS

        // Prim over the pads directly. n is capped at 512, so the O(n²) scan for
        // the next vertex is a quarter of a million cheap float compares - no
        // priority queue and no heap allocation worth worrying about.
        val pins = IntArray(n) { netPinIndex[from + it] }
        val x = FloatArray(n) { pinX[pins[it]] }
        val y = FloatArray(n) { pinY[pins[it]] }
        val used = BooleanArray(n)
        val parent = IntArray(n) { -1 }
        val best = FloatArray(n) { Float.MAX_VALUE }
        best[0] = 0f
        val edges = IntArray((n - 1) * 2)
        var written = 0
        for (step in 0 until n) {
            var v = -1
            var shortest = Float.MAX_VALUE
            for (i in 0 until n) {
                if (!used[i] && best[i] < shortest) {
                    shortest = best[i]
                    v = i
                }
            }
            if (v < 0) break
            used[v] = true
            if (parent[v] >= 0) {
                edges[written++] = pins[parent[v]]
                edges[written++] = pins[v]
            }
            val vx = x[v]
            val vy = y[v]
            for (i in 0 until n) {
                if (used[i]) continue
                val dx = x[i] - vx
                val dy = y[i] - vy
                val d2 = dx * dx + dy * dy
                if (d2 < best[i]) {
                    best[i] = d2
                    parent[i] = v
                }
            }
        }
        return if (written == edges.size) edges else edges.copyOf(written)
    }

    /**
     * Pad whose position stands in for a scattered part's placement point, or -1
     * when the part is not scattered and its placement point can be used as is.
     */
    private val scatteredLabelPad: IntArray by lazy {
        IntArray(componentCount) { c ->
            if (!compScattered(c)) {
                -1
            } else {
                var best = -1
                for (p in compPinRange(c)) {
                    if (best < 0 || pinDiameter[p] > pinDiameter[best]) best = p
                }
                best
            }
        }
    }

    /**
     * Where the part's designator is drawn.
     *
     * GenCAD places a footprint with an origin and offsets its pins from it, and
     * for a real footprint that origin is inside the outline, so it is the natural
     * label anchor. Three things break the assumption, and the corpus survey in
     * [GenCadCorpusTest] checks all of them:
     *
     *  - A card-edge connector is placed on the card edge rather than on its
     *    pads, so CN5001's origin sits 6.7 mm outside the connector and its name
     *    was drawn off the end of the fingers. Those go to the middle of the part.
     *  - A scattered mechanical group is a bag of pads with an origin chosen by
     *    whatever exported the file: MEC3 on MS-V388 REV 5.0 is placed at 0,0 and
     *    has its 23 pads spread over the whole card, so its placement point is in
     *    the middle of nowhere. Its middle is nowhere useful either, so those go
     *    to the biggest pad, which is the part's main physical feature.
     *  - A silkscreen object such as LOGO6 has no pads at all, so it falls back to
     *    the middle of its own box.
     */
    fun compLabelX(c: Int): Float {
        if (c < 0 || c >= componentCount) return 0f
        if (compCenterX[c] in compMinX[c]..compMaxX[c] &&
            compCenterY[c] in compMinY[c]..compMaxY[c]
        ) return compCenterX[c]
        val p = scatteredLabelPad[c]
        return if (p >= 0) pinX[p] else (compMinX[c] + compMaxX[c]) / 2f
    }

    fun compLabelY(c: Int): Float {
        if (c < 0 || c >= componentCount) return 0f
        if (compCenterX[c] in compMinX[c]..compMaxX[c] &&
            compCenterY[c] in compMinY[c]..compMaxY[c]
        ) return compCenterY[c]
        val p = scatteredLabelPad[c]
        return if (p >= 0) pinY[p] else (compMinY[c] + compMaxY[c]) / 2f
    }

    private fun groupStarts(keys: IntArray, groups: Int): IntArray {
        val starts = IntArray(groups + 1)
        for (k in keys) if (k in 0 until groups) starts[k + 1]++
        for (g in 1..groups) starts[g] += starts[g - 1]
        return starts
    }

    private fun groupOrder(keys: IntArray, groups: Int, starts: IntArray): IntArray {
        val order = IntArray(keys.size)
        val cursor = starts.copyOf(groups)
        for (p in keys.indices) {
            val k = keys[p]
            if (k in 0 until groups) order[cursor[k]++] = p
        }
        return order
    }

    companion object {
        const val SIDE_BOTH = 2
        const val SIDE_TOP = 0
        const val SIDE_BOTTOM = 1

        const val FLAG_COMP_SMD = 1
        const val FLAG_COMP_DUMMY = 2
        const val FLAG_COMP_HAS_OUTLINE = 4
        const val FLAG_COMP_HAS_HULL = 8
        const val FLAG_COMP_HAS_BOX = 16

        /**
         * A "component" whose pads are scattered over the board rather than packed
         * into one footprint: mounting brackets and similar mechanical groups. Its
         * convex hull is a wedge across the whole board, so the renderer draws the
         * pads and skips the hull. Bit 5: bits 6-7 hold the side.
         */
        const val FLAG_COMP_SCATTERED = 32

        const val FLAG_PIN_DUMMY_COMP = 8
        const val FLAG_PIN_VIA = 64
        const val FLAG_NET_GROUND = 1

        /** Largest net [netWebEdges] builds a ratsnest for; see its doc. */
        private const val MAX_WEB_PINS = 512

        private val EMPTY_PINS = IntArray(0)

        // Component/net side lives at bits 6-7; pin side at bits 4-5. They differ
        // because the component flags reach bit 4, and pin type needs bits 0-2.
        // Pin flags therefore have bit 6 free for FLAG_PIN_VIA.
        const val COMP_SIDE_SHIFT = 6
        const val PIN_SIDE_SHIFT = 4

        // Pin types, mirroring Pin::EPinType upstream.
        const val PIN_TYPE_UNKNOWN = 0
        const val PIN_TYPE_NOT_CONNECTED = 1
        const val PIN_TYPE_COMPONENT = 2
        const val PIN_TYPE_VIA = 3
        const val PIN_TYPE_TEST_PAD = 4
    }
}
