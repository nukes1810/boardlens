package com.boardlens.viewer.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * GenCAD (.cad) reader: a text netlist plus board geometry, as exported by
 * CAMCAD, Cadence, Altium and the RSI-TRANSLATOR bridge.
 *
 * The vendored OpenBoardView reader hands the whole file to mpc and walks the
 * parse tree. On a real 10 MB CAMCAD board that costs 18 s and 580 MB resident
 * on a Pixel 11, and it still throws away every routed copper segment in
 * `$ROUTES` - it keeps only the vias. The app drew pads and board edge with no
 * traces at all, on files where traces are most of the content.
 *
 * This reader scans the text straight into the flat [BoardModel] arrays and
 * keeps the copper: `$ROUTES` LINE/ARC with their `$TRACKS` widths and `$LAYERS`
 * assignment, plus the layer table, so inner-layer copper can be shown or
 * hidden rather than merged into the top side.
 *
 * Format reference: the BNF in `openboardview/FileFormats/GenCADFileBnf.h`.
 * These behaviours are copied from the upstream reader on purpose, so a board
 * that already loaded keeps looking the same apart from the new copper:
 *
 *  - `UNITS USER 1000` and friends scale to mil exactly as
 *    `GenCADFile::board_unit_to_brd_coordinate` does.
 *  - Components sharing a shape *and* a position are duplicates from a
 *    multi-layer export and are only kept once.
 *  - A component is SMD unless one of its pads is drilled, in which case it is
 *    through-hole and belongs to both sides.
 *  - A pin with no entry in `$SIGNALS` gets a synthetic `NC@n` net.
 *  - Two dummy `...` components own the probe points, bottom first then top.
 *  - The board edge sits inside `ARTWORK`/`CUTOUT`/`MASK` blocks in CAMCAD
 *    output, so those are descended into, not skipped.
 *
 * One deliberate improvement over upstream: `BRDFileBase::arc_to_segments` only
 * ever sweeps counter-clockwise and emits a straight chord whenever the arc
 * goes the other way. GenCAD arcs are counter-clockwise (verified on the
 * MS-V388 corpus by tools/gencad_arc_check.py: 11953 arcs are tangent to their
 * neighbours going CCW, 2667 going CW), so CCW is kept, but the tessellation is
 * computed from the sweep instead of a fixed loop bound, which cannot go wrong.
 */
class GenCadParser private constructor(private val text: String) {

    // --- units, from $HEADER UNITS ------------------------------------------

    private enum class Dim { INVALID, INCH, THOU, MM, MM100, USER, USERCM, USERMM }

    private var dim = Dim.INVALID
    private var dimUnit = 0

    /** Same table as GenCADFile::board_unit_to_brd_coordinate; result is mil. */
    private fun units(v: Double): Int = when (dim) {
        Dim.INCH -> v * 1000.0
        Dim.MM -> v * (100.0 / 2.54)
        Dim.MM100 -> v * (1.0 / 2.54)
        Dim.USER -> dimUnit * v / 1000.0
        Dim.USERCM -> dimUnit * v * (10.0 / 2.54)
        Dim.USERMM -> dimUnit * v * (1.0 / 2.54)
        Dim.INVALID, Dim.THOU -> v
    }.toInt()

    /** Widths keep sub-mil precision for the renderer; positions do not. */
    private fun unitsF(v: Double): Float = when (dim) {
        Dim.INCH -> v * 1000.0
        Dim.MM -> v * (100.0 / 2.54)
        Dim.MM100 -> v * (1.0 / 2.54)
        Dim.USER -> dimUnit * v / 1000.0
        Dim.USERCM -> dimUnit * v * (10.0 / 2.54)
        Dim.USERMM -> dimUnit * v * (1.0 / 2.54)
        Dim.INVALID, Dim.THOU -> v
    }.toFloat()

    // --- section data --------------------------------------------------------

    private class ShapePin(
        val name: String,
        val pad: String,
        val x: Double,
        val y: Double,
        val layer: String,
        val rot: Double,
        val mirror: String,
    )

    private class Shape(val name: String) {
        val pins = ArrayList<ShapePin>()
    }

    private class Padstack(val name: String) {
        var drilled = false
        var side = BoardModel.SIDE_BOTH
        /**
         * Pad names on the copper layers of this padstack. Soldermask and
         * solderpaste pads are slightly larger than the copper they cover, so
         * drawing from those would fatten every pad on the board.
         */
        val copperPads = ArrayList<String>()
    }

    /** A padstack's copper outline in board units; the largest copper pad wins. */
    private class PadOutline(val w: Float, val h: Float)

    /** A $PADS entry: the outline of one pad, in file units, centred on 0,0. */
    private class PadGeom(val name: String) {
        var radius = 0.0
        var minX = Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        val ops = ArrayList<String>()
    }

    private class Comp(val name: String) {
        var x = 0.0
        var y = 0.0
        var rot = 0.0
        var layer: String? = null
        var shape: String? = null
        var device: String? = null
        var mirror: String = ""
        var flip = false
    }

    private val shapes = HashMap<String, Shape>()
    private val shapeOrder = ArrayList<Shape>()
    private val padstacks = HashMap<String, Padstack>()
    private val pads = HashMap<String, PadGeom>()
    /** padstack -> outline, resolved once. Null results are cached too. */
    private val outlineCache = HashMap<String, PadOutline?>()
    private val components = ArrayList<Comp>()

    /** "component\pin" -> net name, from $SIGNALS NODE lines. */
    private val signals = HashMap<String, String>()

    /** track name -> width in file units, from $TRACKS. */
    private val trackWidths = HashMap<String, Float>()

    /** Packed x1,y1,x2,y2 board-edge quads. */
    private val outline = IntList()

    /** Copper, one entry per segment: SoA so the renderer can batch drawLines. */
    private val tX1 = IntList()
    private val tY1 = IntList()
    private val tX2 = IntList()
    private val tY2 = IntList()
    private val tWidth = FloatList()
    private val tLayer = IntList()
    private val tNet = IntList()

    private val layerIndex = HashMap<String, Int>()
    private val layerNames = ArrayList<String>()
    private val layerSide = IntList()

    /** A probe point (`$TESTPINS`) or a via (`$ROUTES`), already in board units. */
    private class Nail(var x: Int, var y: Int, var net: Int, var side: Int, var via: Boolean)
    private val nails = ArrayList<Nail>()

    /** Net index for a ROUTE block, resolved lazily so copper can be tagged. */
    private var routeNet = -1

    private fun layerFor(name: String): Int {
        layerIndex[name]?.let { return it }
        val idx = layerNames.size
        layerIndex[name] = idx
        layerNames.add(name)
        layerSide.add(
            when (name) {
                "TOP" -> BoardModel.SIDE_TOP
                "BOTTOM" -> BoardModel.SIDE_BOTTOM
                else -> BoardModel.SIDE_BOTH
            }
        )
        return idx
    }

    // --- line scanner --------------------------------------------------------

    /**
     * Reusable token buffer. A 10 MB GenCAD file is ~260k lines and ~1.6M tokens,
     * and almost all of them are numbers: keeping the tokens in one array and
     * parsing numbers in place avoids a million short-lived Strings.
     */
    private var toks = arrayOfNulls<String>(32)
    private var tokCount = 0

    private fun tokenize(line: String, from: Int, to: Int) {
        tokCount = 0
        var i = from
        while (i < to) {
            val c = line[i]
            if (c == ' ' || c == '\t' || c == '\r') {
                i++
                continue
            }
            if (c == '"') {
                i++
                val sb = StringBuilder()
                while (i < to && line[i] != '"') sb.append(line[i++])
                if (i < to) i++
                putTok(sb.toString())
                continue
            }
            val start = i
            while (i < to && line[i] != ' ' && line[i] != '\t' && line[i] != '\r') i++
            putTok(line.substring(start, i))
        }
    }

    private fun putTok(s: String) {
        if (tokCount == toks.size) toks = toks.copyOf(toks.size * 2)
        toks[tokCount++] = s
    }

    private fun tok(i: Int): String? = if (i < tokCount) toks[i] else null

    /** Token as a double; GenCAD numbers are plain decimal, so no parsing needed beyond this. */
    private fun num(i: Int): Double {
        val s = toks[i] ?: return 0.0
        return parseDouble(s) ?: run { numFailures++; 0.0 }
    }

    private fun numOr(i: Int, fallback: Double): Double {
        val s = toks[i] ?: return fallback
        return parseDouble(s) ?: run { numFailures++; fallback }
    }

    /**
     * Decimal scanner for one token, or null when the token is not a number.
     *
     * This replaces `String.toDoubleOrNull`, and the difference on a phone is not
     * small: parsing MS-V388 (1.6M numeric tokens) measured 5.3-5.7 s of scan on
     * ART with `toDoubleOrNull` and 0.74-0.84 s with this scanner, with the same
     * output. The counter-intuitive part is that no token ever failed to parse,
     * so this is not about exception stack traces - ART's `Double.parseDouble` is
     * simply slow on success, and it is not JIT-intrinsified the way the desktop
     * JVM's is. GenCAD numbers are plain decimal with an optional Fortran-style
     * `D` exponent, which is a short scan.
     */
    private fun parseDouble(s: String): Double? {
        val n = s.length
        if (n == 0) return null
        var i = 0
        var sign = 1.0
        when (s[0]) {
            '-' -> { sign = -1.0; i++ }
            '+' -> i++
        }
        if (i >= n) return null
        var value = 0.0
        var scale = 1.0
        var digits = 0
        while (i < n && s[i] in '0'..'9') { value = value * 10.0 + (s[i] - '0'); i++; digits++ }
        if (i < n && s[i] == '.') {
            i++
            while (i < n && s[i] in '0'..'9') {
                value = value * 10.0 + (s[i] - '0'); scale *= 10.0; i++; digits++
            }
        }
        if (digits == 0) return null
        var result = value / scale
        if (i < n && (s[i] == 'E' || s[i] == 'e' || s[i] == 'D' || s[i] == 'd')) {
            i++
            var expSign = 1
            if (i < n) {
                when (s[i]) {
                    '-' -> { expSign = -1; i++ }
                    '+' -> i++
                }
            }
            var exp = 0
            var expDigits = 0
            while (i < n && s[i] in '0'..'9') { exp = exp * 10 + (s[i] - '0'); i++; expDigits++ }
            if (expDigits == 0) return null
            var factor = 1.0
            var e = exp
            while (e > 0) { factor *= 10.0; e-- }
            result = if (expSign < 0) result / factor else result * factor
        }
        // Anything left over is not a number: "123ABC" is a padstack name, not a
        // coordinate with trailing junk.
        if (i != n) return null
        return sign * result
    }

    /** Diagnostics for the last parse, logged by the load path in debug builds. */
    var numFailures = 0L
        private set
    /** `TRACK <name>` in $ROUTES with no matching $TRACKS definition. */
    var unresolvedTrackWidths = 0L
        private set
    var scanMillis = 0L
        private set

    // --- the scan ------------------------------------------------------------

    private fun scan() {
        var section = ""
        var pos = 0
        val n = text.length
        while (pos < n) {
            var eol = text.indexOf('\n', pos)
            if (eol < 0) eol = n
            // Sections and keywords are upper case in every exporter tested, and
            // trailing \r is handled by the tokenizer.
            val line = pos
            if (eol > line) {
                val first = text[line]
                if (first == '$') {
                    section = text.substring(line + 1, eol).trim()
                } else if (first != '#') {
                    readLine(section, line, eol)
                }
            }
            pos = eol + 1
        }
    }

    private fun readLine(section: String, from: Int, to: Int) {
        tokenize(text, from, to)
        if (tokCount == 0) return
        when (section) {
            "HEADER" -> if (toks[0] == "UNITS") readUnits()
            "TRACKS" -> if (toks[0] == "TRACK" && tokCount >= 3) trackWidths[toks[1]!!] = num(2).toFloat()
            "LAYERS" -> if (toks[0] == "DEFINE" || toks[0] == "LAYER") { if (tokCount >= 2) layerFor(toks[1]!!) }
            "BOARD" -> readBoard()
            "PADS" -> readPad()
            "PADSTACKS" -> readPadstack()
            "SHAPES" -> readShape()
            "COMPONENTS" -> readComponent()
            "SIGNALS" -> readSignal()
            "ROUTES" -> readRoute()
            "TESTPINS", "POWERPINS" -> if (tokCount >= 4) readTestpin()
        }
    }

    /** UNITS INCH | THOU | MM | MM100 | USER <n> | USERCM <n> | USERMM <n> */
    private fun readUnits() {
        val a = tok(1) ?: return
        dim = when (a) {
            "INCH" -> Dim.INCH
            "THOU" -> Dim.THOU
            "MM" -> Dim.MM
            "MM100" -> Dim.MM100
            "USER" -> Dim.USER
            "USERCM" -> Dim.USERCM
            "USERMM" -> Dim.USERMM
            else -> Dim.INVALID
        }
        if (tokCount >= 3) dimUnit = toks[2]!!.toIntOrNull() ?: 0
    }

    /**
     * Arcs are start/end/centre and sweep counter-clockwise. [maxStep] is the
     * largest angle per chord: the board edge uses the upstream 0.1 rad, copper
     * uses a coarser step because a 90-degree routing fillet is a few mil across
     * and 0.35 rad already keeps the chord error under a third of a mil.
     */
    private fun addArc(
        x1: Double, y1: Double, x2: Double, y2: Double,
        cx: Double, cy: Double,
        maxStep: Double,
        emit: (Int, Int, Int, Int) -> Unit,
    ) {
        val r = hypot(x1 - cx, y1 - cy)
        if (r <= 0.0) return
        val a1 = atan2(y1 - cy, x1 - cx)
        var sweep = atan2(y2 - cy, x2 - cx) - a1
        while (sweep < 0.0) sweep += 2.0 * PI
        if (sweep == 0.0) return

        val steps = ceil(sweep / maxStep).toInt().coerceIn(1, 64)
        var px = x1.toInt()
        var py = y1.toInt()
        for (i in 1..steps) {
            val a = a1 + sweep * i / steps
            val nx = (cx + r * cos(a)).toInt()
            val ny = (cy + r * sin(a)).toInt()
            if (nx != px || ny != py) {
                emit(px, py, nx, ny)
                px = nx
                py = ny
            }
        }
    }

    /** $BOARD: the board edge, plus CAMCAD's habit of hiding it inside ARTWORK. */
    private fun readBoard() {
        when (toks[0]) {
            "LINE" -> if (tokCount >= 5) {
                outline.addAll(units(num(1)), units(num(2)), units(num(3)), units(num(4)))
            }
            "ARC" -> if (tokCount >= 7) {
                addArc(num(1), num(2), num(3), num(4), num(5), num(6), 0.1) { a, b, c, d ->
                    outline.addAll(a, b, c, d)
                }
            }
            "RECTANGLE" -> if (tokCount >= 5) {
                val x = units(num(1))
                val y = units(num(2))
                val w = units(num(3))
                val h = units(num(4))
                outline.addAll(x, y, x, y + h)
                outline.addAll(x, y + h, x + w, y + h)
                outline.addAll(x + w, y + h, x + w, y)
                outline.addAll(x + w, y, x, y)
            }
        }
    }

    /**
     * $PADS: PAD <name> <type> <drill>, then CIRCLE/RECTANGLE/LINE/ARC geometry
     * centred on the origin. Upstream only ever used a radius; the outline itself
     * is what lets the renderer draw a real pad instead of a guessed circle.
     */
    private var curPad: PadGeom? = null

    private fun readPad() {
        when (toks[0]) {
            "PAD" -> if (tokCount >= 4) {
                curPad = PadGeom(toks[1]!!).also { pads[it.name] = it }
            }
            "CIRCLE" -> {
                val p = curPad ?: return
                val cx = numOr(1, 0.0)
                val cy = numOr(2, 0.0)
                val r = numOr(3, 0.0)
                p.radius = maxOf(p.radius, r * 2.0)
                p.expand(cx - r, cy - r, cx + r, cy + r)
                p.ops.add("CIRCLE")
            }
            "RECTANGLE" -> {
                val p = curPad ?: return
                if (tokCount >= 5) {
                    // rectangle_ref is x, y, width, height - not two corners.
                    val x = num(1)
                    val y = num(2)
                    val w = num(3)
                    val h = num(4)
                    p.expand(x, y, x + w, y + h)
                    p.radius = maxOf(p.radius, maxOf(abs(w), abs(h)))
                    p.ops.add("RECTANGLE")
                }
            }
            "LINE" -> {
                val p = curPad ?: return
                if (tokCount >= 5) p.expand(num(1), num(2), num(3), num(4))
                p.ops.add("LINE")
            }
            "ARC" -> {
                val p = curPad ?: return
                if (tokCount >= 7) p.expand(num(1), num(2), num(3), num(4))
                p.ops.add("ARC")
            }
        }
    }

    private fun PadGeom.expand(x1: Double, y1: Double, x2: Double, y2: Double) {
        minX = minOf(minX, minOf(x1, x2))
        minY = minOf(minY, minOf(y1, y2))
        maxX = maxOf(maxX, maxOf(x1, x2))
        maxY = maxOf(maxY, maxOf(y1, y2))
    }

    /** $SHAPES: SHAPE <name>, then PIN <name> <pad> <x> <y> <layer> <rot> <mirror>. */
    private var curShape: Shape? = null

    private fun readShape() {
        when (toks[0]) {
            "SHAPE" -> if (tokCount >= 2) {
                curShape = Shape(toks[1]!!).also {
                    shapes[it.name] = it
                    shapeOrder.add(it)
                }
            }
            "PIN" -> {
                val s = curShape ?: return
                if (tokCount >= 8) {
                    s.pins.add(
                        ShapePin(
                            name = toks[1]!!,
                            pad = toks[2]!!,
                            x = num(3), y = num(4),
                            layer = toks[5]!!,
                            rot = num(6),
                            mirror = toks[7]!!,
                        )
                    )
                }
            }
        }
    }

    /**
     * $COMPONENTS: COMPONENT <name>, then DEVICE / PLACE / LAYER / ROTATION /
     * SHAPE. The shape reference may carry MIRRORX, MIRRORY or FLIP.
     */
    private var curComp: Comp? = null

    private fun readComponent() {
        when (toks[0]) {
            "COMPONENT" -> if (tokCount >= 2) {
                curComp = Comp(toks[1]!!).also { components.add(it) }
            }
            "PLACE" -> if (tokCount >= 3) {
                curComp?.x = num(1)
                curComp?.y = num(2)
            }
            "ROTATION" -> if (tokCount >= 2) curComp?.rot = num(1)
            "LAYER" -> if (tokCount >= 2) curComp?.layer = toks[1]!!
            "SHAPE" -> if (tokCount >= 2) {
                // SHAPE <name> <mirror> <flip>: the mirror and the flip ride on the
                // same line as the reference, they are not separate keywords.
                curComp?.shape = toks[1]!!
                if (tokCount >= 3) curComp?.mirror = toks[2]!!
                if (tokCount >= 4) curComp?.flip = toks[3]!! == "FLIP"
            }
            "DEVICE" -> if (tokCount >= 2) {
                // RSI-TRANSLATOR emits COMPONENT -> DEVICE references containing
                // spaces, which upstream normalises to keep them usable.
                curComp?.device = (1 until tokCount).joinToString(" ") { toks[it]!! }
                    .replace(' ', '_')
            }
        }
    }

    /** $SIGNALS: SIGNAL <name>, then NODE <component> <pin> <tip> ... */
    private var curSignal: String? = null

    private fun readSignal() {
        when (toks[0]) {
            "SIGNAL" -> if (tokCount >= 2) {
                curSignal = (1 until tokCount).joinToString(" ") { toks[it]!! }
            }
            "NODE" -> {
                val net = curSignal ?: return
                if (tokCount >= 3) signals[signalKey(toks[1]!!, toks[2]!!)] = net
            }
        }
    }

    private fun signalKey(component: String, pin: String) = component + "\u0000" + pin

    /**
     * $TESTPINS / $POWERPINS: TESTPIN <name> <x> <y> <signal> <tan> <tin>
     * <probe> <layer>. These are the probe points a service manual marks up;
     * they become nails owned by the dummy components, as upstream does.
     */
    private fun readTestpin() {
        // TESTPIN <name> <x> <y> <signal> <tan> <tin> <probe> <layer>
        nails.add(
            Nail(
                x = units(num(2)),
                y = units(num(3)),
                net = netIndex(tok(4) ?: ""),
                side = if ((tok(8) ?: "TOP") == "BOTTOM") BoardModel.SIDE_BOTTOM else BoardModel.SIDE_TOP,
                via = false,
            )
        )
    }

    /**
     * $ROUTES: ROUTE <net>, then TRACK <name> / LAYER <name> and the copper
     * itself. This is the section the vendored reader skipped, and where 168k
     * segments of a real board live.
     */
    private var curTrackWidth = 1.0f
    private var curLayer = -1

    private fun readRoute() {
        when (toks[0]) {
            "ROUTE" -> {
                val net = if (tokCount >= 2) (1 until tokCount).joinToString(" ") { toks[it]!! } else ""
                routeNet = netIndex(net)
                curTrackWidth = 1.0f
                curLayer = -1
            }
            "TRACK" -> if (tokCount >= 2) {
                // $TRACKS names are not contiguous (MS-V388 defines 0..374 with 29
                // gaps) and $ROUTES refers to them by name, so this is a name
                // lookup, not an index. If a name is ever missing, fall back to a
                // visible signal width rather than 1.0: at 1.0 the segment is
                // classified as a pour boundary and disappears at normal zoom, so
                // a lookup gap would fail invisibly instead of on screen.
                curTrackWidth = trackWidths[toks[1]!!] ?: run {
                    unresolvedTrackWidths++
                    DEFAULT_TRACK_WIDTH
                }
            }
            "LAYER" -> if (tokCount >= 2) curLayer = layerFor(toks[1]!!)
            "LINE" -> if (tokCount >= 5) {
                addTrack(units(num(1)), units(num(2)), units(num(3)), units(num(4)))
            }
            "ARC" -> if (tokCount >= 7) {
                addArc(num(1), num(2), num(3), num(4), num(5), num(6), COPPER_ARC_STEP) { a, b, c, d ->
                    addTrack(a, b, c, d)
                }
            }
            "VIA" -> if (tokCount >= 5) {
                // VIA <padstack> <x> <y> <layer> <drill> <name>
                nails.add(Nail(units(num(2)), units(num(3)), routeNet, BoardModel.SIDE_BOTH, true))
            }
        }
    }

    private fun addTrack(x1: Int, y1: Int, x2: Int, y2: Int) {
        if (x1 == x2 && y1 == y2) return
        tX1.add(x1); tY1.add(y1); tX2.add(x2); tY2.add(y2)
        tWidth.add(curTrackWidth)
        tLayer.add(if (curLayer < 0) 0 else curLayer)
        tNet.add(routeNet)
    }

    // --- net table -----------------------------------------------------------

    private val netNames = HashMap<String, Int>()
    private val netOrder = ArrayList<String>()

    private fun netIndex(name: String): Int {
        if (name.isEmpty()) return -1
        netNames[name]?.let { return it }
        val i = netOrder.size
        netNames[name] = i
        netOrder.add(name)
        return i
    }

    private fun netName(i: Int): String = if (i in netOrder.indices) netOrder[i] else ""

    // --- $PADSTACKS: PADSTACK <name> <drill>, then PAD <pad> <layer> ... -----
    private var curPadstack: Padstack? = null
    private var psTop = false
    private var psBottom = false

    private fun readPadstack() {
        when (toks[0]) {
            "PADSTACK" -> if (tokCount >= 2) {
                curPadstack = Padstack(toks[1]!!).also {
                    it.drilled = tokCount >= 3 && (toks[2]!!.toDoubleOrNull() ?: 0.0) != 0.0
                    padstacks[it.name] = it
                }
                psTop = false
                psBottom = false
            }
            "PAD" -> {
                val ps = curPadstack ?: return
                if (tokCount >= 3) {
                    when (toks[2]) {
                        "TOP" -> {
                            psTop = true
                            ps.copperPads.add(toks[1]!!)
                        }
                        "BOTTOM" -> {
                            psBottom = true
                            ps.copperPads.add(toks[1]!!)
                        }
                        "INNER", "ALL" -> ps.copperPads.add(toks[1]!!)
                        // SOLDERMASK_*, SOLDERPASTE_*: larger than the copper, and
                        // only useful for the side resolution below.
                    }
                    // A padstack on both outer layers is both; one outer layer is
                    // that side; inner-only falls back to both.
                    ps.side = when {
                        psTop && psBottom -> BoardModel.SIDE_BOTH
                        psTop -> BoardModel.SIDE_TOP
                        psBottom -> BoardModel.SIDE_BOTTOM
                        else -> BoardModel.SIDE_BOTH
                    }
                }
            }
        }
    }

    // --- build: collected sections -> BoardModel + CopperModel ---------------

    /** A parsed GenCAD board: the parts/nets model, plus the copper it carries. */
    class Result(
        val board: BoardModel,
        val copper: CopperModel,
        /** Wall time of the text scan, for the debug load log. */
        val scanMillis: Long = 0,
        /** Wall time of the table build, for the debug load log. */
        val buildMillis: Long = 0,
        /** Tokens that looked like numbers but were not, for the debug load log. */
        val numFailures: Long = 0,
        /** $ROUTES `TRACK` references with no $TRACKS definition, for the load log. */
        val unresolvedTrackWidths: Long = 0,
    )

    /** Interned string table, same shape as the one the native exporter writes. */
    private class Pool {
        private val list = ArrayList<String>()
        private val map = HashMap<String, Int>()

        init {
            list.add("")
        }

        fun intern(s: String): Int {
            if (s.isEmpty()) return 0
            map[s]?.let { return it }
            val i = list.size
            list.add(s)
            map[s] = i
            return i
        }

        fun toArray(): Array<String> = list.toTypedArray()
    }

    private val pool = Pool()

    /**
     * Pad radius in board units for a padstack, from its real `$PADS` geometry.
     * Upstream throws this away and draws every pad as a fixed 0.5 dot, which is
     * why its GenCAD view looks like a dot grid; the real pad size is what makes
     * a 0402 read as a 0402 and a BGA ball read as a ball.
     *
     * It is the half-extent of the same outline [padstackOutline] returns, so the
     * round fallback and the drawn rectangle can never disagree.
     */
    private fun padstackRadius(padstack: String): Float =
        padstackOutline(padstack)?.let { maxOf(it.w, it.h) * 0.5f } ?: DEFAULT_PAD_RADIUS

    /** A padstack's copper outline in board units, or null when the file has none. */
    private fun padstackOutline(padstack: String): PadOutline? {
        if (outlineCache.containsKey(padstack)) return outlineCache[padstack]
        val ps = padstacks[padstack]
        var best: PadOutline? = null
        if (ps != null) {
            for (name in ps.copperPads) {
                val g = pads[name] ?: continue
                if (g.minX > g.maxX) continue
                val w = g.maxX - g.minX
                val h = g.maxY - g.minY
                if (w <= 0.0 || h <= 0.0) continue
                if (best == null || w * h > best.w * best.h)
                    best = PadOutline(unitsF(w), unitsF(h))
            }
        }
        outlineCache[padstack] = best
        return best
    }

    private fun sideOf(c: Comp): Int = when (c.layer) {
        "BOTTOM" -> BoardModel.SIDE_BOTTOM
        "TOP" -> BoardModel.SIDE_TOP
        // Anything else (INNER, ALL, a layer the file never declares) is Both,
        // which is the value upstream's BRDPart default-initialises to. It also
        // keeps a part on an unlisted layer visible instead of vanishing.
        else -> BoardModel.SIDE_BOTH
    }

    private fun flipSide(side: Int): Int = when (side) {
        BoardModel.SIDE_TOP -> BoardModel.SIDE_BOTTOM
        BoardModel.SIDE_BOTTOM -> BoardModel.SIDE_TOP
        else -> side
    }

    private fun build(): Result {
        // 1. Drop the duplicate components a multi-layer export leaves behind:
        // same shape, same place, same side is the same part. Upstream uses the
        // same key (see PositionedNamedShape in GenCADFile).
        val kept = ArrayList<Comp>(components.size)
        val seen = HashSet<String>(components.size * 2)
        for (c in components) {
            val shape = c.shape
            if (shape != null) {
                val key = shape + '|' + units(c.x) + ',' + units(c.y) + '|' + sideOf(c)
                if (!seen.add(key)) continue
            }
            kept.add(c)
        }

        // 2. Components and their pins.
        val compName = IntList(kept.size); val compMfg = IntList(kept.size)
        val compPinCount = IntList(kept.size); val compType = IntList(kept.size)
        val compFlags = IntList(kept.size); val compPolyOffset = IntList(kept.size)
        val compHullCount = IntList(kept.size)
        val compCenterX = FloatList(kept.size); val compCenterY = FloatList(kept.size)
        val compExpanse = FloatList(kept.size)
        val compMinX = FloatList(kept.size); val compMinY = FloatList(kept.size)
        val compMaxX = FloatList(kept.size); val compMaxY = FloatList(kept.size)

        val pinComp = IntList(); val pinNet = IntList()
        val pinNumber = IntList(); val pinName = IntList(); val pinFlags = IntList()
        val pinX = FloatList(); val pinY = FloatList(); val pinDiameter = FloatList()
        val pinPadW = FloatList(); val pinPadH = FloatList(); val pinPadRot = FloatList()

        val poly = FloatList()
        var loX = Int.MAX_VALUE; var loY = Int.MAX_VALUE
        var hiX = Int.MIN_VALUE; var hiY = Int.MIN_VALUE

        for (c in kept) {
            val shape = c.shape?.let { shapes[it] }
            // Same transform as GenCADFile::parse_shape_pins_to_component, down to
            // the way a single-axis mirror is folded into the rotation.
            var rot = c.rot
            val mirrorX = c.mirror == "MIRRORX" || c.mirror == "BOTH"
            val mirrorY = c.mirror == "MIRRORY" || c.mirror == "BOTH"
            if (mirrorX != mirrorY) rot = 180.0 - rot
            val cosR = cos(Math.toRadians(rot))
            val sinR = sin(Math.toRadians(rot))
            val mx = if (mirrorX) -1.0 else 1.0
            val my = if (mirrorY) -1.0 else 1.0

            val px = IntList(8); val py = IntList(8)
            val pr = FloatList(8); val pside = IntList(8)
            val pnet = IntList(8); val pnum = IntList(8)
            // Board-space pad outline per pin: width, height and the angle of the
            // width axis, plus the four corners used for the part bbox and hull.
            val pw = FloatList(8); val ph = FloatList(8); val pang = FloatList(8)
            val corners = IntList(16)
            var drilled = false
            if (shape != null) {
                for (sp in shape.pins) {
                    val gx = units(c.x + mx * (sp.x * cosR - sp.y * sinR))
                    val gy = units(c.y + my * (sp.x * sinR + sp.y * cosR))
                    px.add(gx); py.add(gy)
                    val ps = padstacks[sp.pad]
                    if (ps != null && ps.drilled) drilled = true
                    pr.add(padstackRadius(sp.pad))
                    pside.add(if (c.flip) flipSide(ps?.side ?: sideOf(c)) else ps?.side ?: sideOf(c))
                    pnum.add(pool.intern(sp.name))
                    pnet.add(netIndex(signals[signalKey(c.name, sp.name)] ?: ""))

                    val outline = padstackOutline(sp.pad)
                    if (outline == null) {
                        // No $PADS geometry: fall back to the radius square the
                        // renderer has always implied for an unknown pad.
                        pw.add(0f); ph.add(0f); pang.add(0f)
                        val r = pr[pr.size - 1].toInt().coerceAtLeast(1)
                        corners.add(gx - r); corners.add(gy - r)
                        corners.add(gx + r); corners.add(gy - r)
                        corners.add(gx + r); corners.add(gy + r)
                        corners.add(gx - r); corners.add(gy + r)
                        continue
                    }
                    // The pad is drawn rotated by its own $SHAPES rotation plus the
                    // component's, and the export's mirror flips the axis the same
                    // way it flips the pin position.
                    val a = Math.toRadians(sp.rot + rot)
                    val cosA = cos(a); val sinA = sin(a)
                    val hw = outline.w * 0.5; val hh = outline.h * 0.5
                    val ux = mx * cosA; val uy = my * sinA
                    val vx = -mx * sinA; val vy = my * cosA
                    pw.add(outline.w); ph.add(outline.h)
                    pang.add(Math.toDegrees(atan2(uy, ux)).toFloat())
                    corners.add((gx + hw * ux + hh * vx).roundToInt())
                    corners.add((gy + hw * uy + hh * vy).roundToInt())
                    corners.add((gx + hw * ux - hh * vx).roundToInt())
                    corners.add((gy + hw * uy - hh * vy).roundToInt())
                    corners.add((gx - hw * ux - hh * vx).roundToInt())
                    corners.add((gy - hw * uy - hh * vy).roundToInt())
                    corners.add((gx - hw * ux + hh * vx).roundToInt())
                    corners.add((gy - hw * uy + hh * vy).roundToInt())
                }
            }

            val side = if (drilled) BoardModel.SIDE_BOTH else sideOf(c)
            compName.add(pool.intern(c.name))
            compMfg.add(pool.intern((c.device ?: "") + (if (c.device != null) " SHAPE " else "") + (c.shape ?: "")))
            compPinCount.add(px.size)
            compType.add(if (drilled) COMP_TYPE_THROUGH_HOLE else COMP_TYPE_SMD)
            compFlags.add(
                (if (!drilled) FLAG_COMP_SMD else 0) or FLAG_COMP_HAS_OUTLINE or
                    (if (px.size > 0) FLAG_COMP_HAS_HULL else 0) or (side shl COMP_SIDE_SHIFT)
            )
            compCenterX.add(unitsF(c.x)); compCenterY.add(unitsF(c.y))

            var cMinX = Int.MAX_VALUE; var cMinY = Int.MAX_VALUE
            var cMaxX = Int.MIN_VALUE; var cMaxY = Int.MIN_VALUE
            for (k in 0 until corners.size step 2) {
                if (corners[k] < cMinX) cMinX = corners[k]
                if (corners[k] > cMaxX) cMaxX = corners[k]
                if (corners[k + 1] < cMinY) cMinY = corners[k + 1]
                if (corners[k + 1] > cMaxY) cMaxY = corners[k + 1]
            }
            if (px.size == 0) {
                cMinX = units(c.x); cMinY = units(c.y); cMaxX = cMinX; cMaxY = cMinY
            }
            compMinX.add(cMinX.toFloat()); compMinY.add(cMinY.toFloat())
            compMaxX.add(cMaxX.toFloat()); compMaxY.add(cMaxY.toFloat())
            compExpanse.add(((cMaxX - cMinX) + (cMaxY - cMinY)) / 2f)

            // Outline block: the axis-aligned box, then the convex hull of the
            // real pad outlines. The renderer strokes the hull when there is one,
            // which is what makes a BGA or an irregular footprint read correctly.
            //
            // The offset is a FLOAT index into [poly], not a vertex index: that is
            // what BoardDecoder writes for a .brd and what BoardModel.polygonStart
            // assumes when it skips the 8-float box. A vertex index here reads the
            // hull four vertices late, which draws every part as a polygon made of
            // its own hull's tail plus the next part's head.
            compPolyOffset.add(poly.size)
            poly.add(cMinX.toFloat()); poly.add(cMinY.toFloat())
            poly.add(cMinX.toFloat()); poly.add(cMaxY.toFloat())
            poly.add(cMaxX.toFloat()); poly.add(cMaxY.toFloat())
            poly.add(cMaxX.toFloat()); poly.add(cMinY.toFloat())
            val hull = hullOfPoints(corners)
            compHullCount.add(hull.size / 2)
            for (v in hull) poly.add(v.toFloat())

            val owner = compName.size - 1
            for (k in 0 until px.size) {
                pinComp.add(owner)
                pinNet.add(pnet[k])
                pinNumber.add(pnum[k]); pinName.add(pnum[k])
                pinFlags.add(BoardModel.PIN_TYPE_COMPONENT or (pside[k] shl PIN_SIDE_SHIFT))
                pinX.add(px[k].toFloat()); pinY.add(py[k].toFloat())
                pinDiameter.add(pr[k])
                pinPadW.add(pw[k]); pinPadH.add(ph[k]); pinPadRot.add(pang[k])
                if (px[k] < loX) loX = px[k]
                if (py[k] < loY) loY = py[k]
                if (px[k] > hiX) hiX = px[k]
                if (py[k] > hiY) hiY = py[k]
            }
        }

        // 3. Two dummy components own the probe points and vias, bottom first and
        // then top, as upstream's two-part loop does. Keeping them as components
        // is what lets the inspector list test points at all.
        val bottomDummy = compName.size
        for (side in intArrayOf(BoardModel.SIDE_BOTTOM, BoardModel.SIDE_TOP)) {
            compName.add(pool.intern(DUMMY_NAME)); compMfg.add(0)
            compPinCount.add(0); compType.add(0)
            compFlags.add(FLAG_COMP_DUMMY or (side shl COMP_SIDE_SHIFT))
            compPolyOffset.add(poly.size); compHullCount.add(0)
            compCenterX.add(0f); compCenterY.add(0f); compExpanse.add(0f)
            compMinX.add(0f); compMinY.add(0f); compMaxX.add(0f); compMaxY.add(0f)
        }
        var bottomNails = 0
        for (n in nails) {
            val owner = if (n.side == BoardModel.SIDE_BOTTOM) bottomDummy else bottomDummy + 1
            if (owner == bottomDummy) bottomNails++
            pinComp.add(owner)
            pinNet.add(n.net)
            pinNumber.add(0); pinName.add(0)
            val type = if (n.via) BoardModel.PIN_TYPE_VIA else BoardModel.PIN_TYPE_TEST_PAD
            val viaFlag = if (n.via) FLAG_PIN_VIA else 0
            pinFlags.add(type or ((n.side and 0x3) shl PIN_SIDE_SHIFT) or FLAG_PIN_DUMMY_COMP or viaFlag)
            pinX.add(n.x.toFloat()); pinY.add(n.y.toFloat())
            pinDiameter.add(if (n.via) VIA_RADIUS else DEFAULT_PAD_RADIUS)
            // Vias and test points carry no padstack here, so they stay round.
            pinPadW.add(0f); pinPadH.add(0f); pinPadRot.add(0f)
            if (n.x < loX) loX = n.x
            if (n.y < loY) loY = n.y
            if (n.x > hiX) hiX = n.x
            if (n.y > hiY) hiY = n.y
        }
        // The dummy rows above were added before the nails were walked, so their
        // counts could not be known then. The inspector's subtitle reads this
        // table, and a "0 pins" line above a list of six GND pads is what a stale
        // zero looks like to the user.
        compPinCount[bottomDummy] = bottomNails
        compPinCount[bottomDummy + 1] = nails.size - bottomNails

        // 4. Nets. Upstream invents an NC@n net for every pin that $SIGNALS does
        // not mention, which keeps unconnected pins individually identifiable in
        // the inspector instead of lumping them together.
        var nc = 0
        val pinNetArr = pinNet.toArray()
        for (j in pinNetArr.indices) if (pinNetArr[j] < 0) pinNetArr[j] = netIndex("NC@" + nc++)
        val netCount = netOrder.size
        val netNameIdx = IntArray(netCount) { pool.intern(netOrder[it]) }
        val netNumber = IntArray(netCount) { it }
        val netPinCount = IntArray(netCount)
        // Count the pins that carry each net. Iterating the array yields net ids,
        // not positions, so index by position: getting this wrong makes the search
        // list report a pad count that has nothing to do with what is drawn.
        for (j in pinNetArr.indices) {
            val n = pinNetArr[j]
            if (n in 0 until netCount) netPinCount[n]++
        }
        val netFlags = IntArray(netCount) { j ->
            (if (isGround(netOrder[j])) FLAG_NET_GROUND else 0) or
                (BoardModel.SIDE_BOTH shl COMP_SIDE_SHIFT)
        }

        // 5. Board edge. GenCAD writes it as segments, never as a point list.
        val edge = outline.toArray()
        var e = 0
        while (e + 3 < edge.size) {
            if (edge[e] < loX) loX = edge[e]
            if (edge[e + 1] < loY) loY = edge[e + 1]
            if (edge[e + 2] > hiX) hiX = edge[e + 2]
            if (edge[e + 3] > hiY) hiY = edge[e + 3]
            e += 4
        }
        if (loX > hiX) {
            loX = 0; loY = 0; hiX = 0; hiY = 0
        }

        // 5b. Board edge vs. interior artwork. `$BOARD` carries far more than the
        // edge: on the MS-V388 it is 13,247 segments and only 33 of them are the
        // card's outline. The rest is copper-pour and keepout artwork that CAMCAD
        // writes into the same section, and 40% of it lands exactly on top of a
        // `$ROUTES` track. Stroking all of it at one weight is what made the
        // outline look scattered over the board.
        //
        // The boundary is picked out geometrically: the segments whose endpoints
        // sit on the convex hull of the section's own points. Across the 45-board
        // corpus that finds 17-45 segments covering 98-134% of the hull perimeter,
        // and every board there is 95-100% convex, so the hull is a fair stand-in
        // for a card edge.
        val edgeCount = partitionBoardEdge(edge, loX, loY, hiX, hiY)


        // 6. Copper.
        val trackCount = tX1.size
        val trackFlags = IntArray(trackCount) { k ->
            if (tWidth[k] <= POUR_MAX_WIDTH) CopperModel.FLAG_TRACK_POUR else 0
        }
        val layerNameIdx = IntArray(layerNames.size) { pool.intern(layerNames[it]) }
        val strings = pool.toArray()

        // Copper is part of the extent too: a pour or a fanout that runs past the
        // board edge would otherwise be scrolled out of the fitted view.
        val cx1 = tX1.toArray(); val cy1 = tY1.toArray()
        val cx2 = tX2.toArray(); val cy2 = tY2.toArray()
        for (k in cx1.indices) {
            if (cx1[k] < loX) loX = cx1[k]
            if (cy1[k] < loY) loY = cy1[k]
            if (cx2[k] > hiX) hiX = cx2[k]
            if (cy2[k] > hiY) hiY = cy2[k]
        }

        // 5c. Mechanical groups. A "component" whose pads are spread over the
        // board - a mounting bracket, a heatsink fastener ring - has a convex hull
        // that is a wedge across the whole design, not a footprint. On MS-V388 REV
        // 5.0 MEC3's hull covers 101.6% of the board and buries it, while the
        // largest genuine footprint in the 45-board corpus (the same bracket on
        // other revisions) covers 17.3% and no board has more than one part over
        // 25%, so that is the line between a body outline and a group of pads.
        val compFlagsArr = compFlags.toArray()
        val boardArea = (hiX - loX).toDouble() * (hiY - loY)
        if (boardArea > 0.0) {
            for (c in compFlagsArr.indices) {
                val flags = compFlagsArr[c]
                if (flags and FLAG_COMP_DUMMY != 0) continue
                if (flags and FLAG_COMP_HAS_HULL == 0) continue
                if (polygonArea(poly, compPolyOffset[c] + 8, compHullCount[c]) <= 0.25 * boardArea)
                    continue
                compFlagsArr[c] = flags or FLAG_COMP_SCATTERED
            }
        }

        val copper = CopperModel(
            layerCount = layerNames.size,
            layerName = layerNameIdx,
            layerSide = layerSide.toArray(),
            trackCount = trackCount,
            trackX1 = cx1, trackY1 = cy1,
            trackX2 = cx2, trackY2 = cy2,
            trackWidth = tWidth.toArray(),
            trackLayer = tLayer.toArray(),
            trackNet = tNet.toArray(),
            trackFlags = trackFlags,
            strings = strings,
        )

        val board = BoardModel(
            formatName = "GenCAD",
            // Millimetres per board unit: everything above is in mil, whatever
            // the file used, and one mil is 0.0254 mm.
            unitsPerMm = 0.0254f,
            minX = loX, minY = loY, maxX = hiX, maxY = hiY,
            componentCount = compName.size,
            compName = compName.toArray(), compMfg = compMfg.toArray(),
            compPinCount = compPinCount.toArray(), compType = compType.toArray(),
            compFlags = compFlagsArr,
            compCenterX = compCenterX.toArray(), compCenterY = compCenterY.toArray(),
            compExpanse = compExpanse.toArray(),
            compPoly = poly.toArray(),
            compPolyOffset = compPolyOffset.toArray(), compHullCount = compHullCount.toArray(),
            compMinX = compMinX.toArray(), compMinY = compMinY.toArray(),
            compMaxX = compMaxX.toArray(), compMaxY = compMaxY.toArray(),
            pinCount = pinX.size,
            pinComp = pinComp.toArray(), pinNet = pinNetArr,
            pinNumber = pinNumber.toArray(), pinName = pinName.toArray(),
            pinFlags = pinFlags.toArray(),
            pinX = pinX.toArray(), pinY = pinY.toArray(), pinDiameter = pinDiameter.toArray(),
            pinPadW = pinPadW.toArray(), pinPadH = pinPadH.toArray(), pinPadRot = pinPadRot.toArray(),
            netCount = netCount,
            netName = netNameIdx, netNumber = netNumber,
            netPinCount = netPinCount, netFlags = netFlags,
            outlinePoints = IntArray(0),
            outlineSegments = edge,
            outlineEdgeCount = edgeCount,
            strings = strings,
            copper = copper,
        )
        return Result(board, copper)
    }

    private fun isGround(name: String): Boolean =
        name == "GND" || name == "GROUND" || name.startsWith("GND")

    /**
     * Convex hull of the pad squares of one footprint, as packed x,y pairs.
     *
     * Upstream hands the pin positions to a hull routine and then expands the
     * result by a guessed pin radius, which is why its outlines are wrong for
     * anything that is not a two-pin part. The hull of the real pad corners is
     * exact and always has at least three vertices, so a 0402 gets a real body
     * outline instead of being skipped as degenerate.
     *
     * [corners] is the interleaved x,y corner list the caller built while placing
     * the pads, so the bbox, the hull and the drawn pads all agree.
     */
    private fun hullOfPoints(corners: IntList): IntArray {
        val m0 = corners.size / 2
        if (m0 == 0) return IntArray(0)
        val pts = LongArray(m0)
        for (i in 0 until m0)
            pts[i] = packPoint(corners[i * 2], corners[i * 2 + 1])
        val m = m0
        val sorted = pts.copyOf(m)
        sorted.sort()

        // Andrew's monotone chain.
        val hull = LongArray(2 * m)
        var h = 0
        for (i in 0 until m) {
            while (h >= 2 && cross(hull[h - 2], hull[h - 1], sorted[i]) <= 0L) h--
            hull[h++] = sorted[i]
        }
        val lower = h
        for (i in m - 2 downTo 0) {
            while (h > lower && cross(hull[h - 2], hull[h - 1], sorted[i]) <= 0L) h--
            hull[h++] = sorted[i]
        }
        if (h > 1) h--

        val out = IntArray(h * 2)
        for (i in 0 until h) {
            out[i * 2] = unpackX(hull[i])
            out[i * 2 + 1] = unpackY(hull[i])
        }
        return out
    }

    // Packing biases the coordinates into the positive range so that a plain long
    // sort is also a lexicographic (x, then y) sort of the signed coordinates.
    private fun packPoint(x: Int, y: Int): Long {
        val bx = (x.coerceIn(-COORD_LIMIT, COORD_LIMIT) + COORD_LIMIT).toLong()
        val by = (y.coerceIn(-COORD_LIMIT, COORD_LIMIT) + COORD_LIMIT).toLong()
        return (bx shl 32) or by
    }

    private fun unpackX(p: Long): Int = (p ushr 32).toInt() - COORD_LIMIT

    private fun unpackY(p: Long): Int = (p and 0xffffffffL).toInt() - COORD_LIMIT

    private fun cross(o: Long, a: Long, b: Long): Long {
        val ax = (unpackX(a) - unpackX(o)).toLong()
        val ay = (unpackY(a) - unpackY(o)).toLong()
        val bx = (unpackX(b) - unpackX(o)).toLong()
        val by = (unpackY(b) - unpackY(o)).toLong()
        return ax * by - ay * bx
    }

    /**
     * Reorders [edge] so the segments that make up the board's outer boundary come
     * first, and returns how many there are. Everything after that is the interior
     * artwork that GenCAD writes into the same section, which the renderer draws
     * at a much lighter weight than the edge.
     *
     * A segment belongs to the boundary when both its endpoints sit on the convex
     * hull of the section's own points. That is a heuristic, so it is checked: if
     * the segments it accepts do not add up to most of the hull's perimeter, the
     * file does not have the shape this expects and the full count comes back,
     * which draws everything as edge exactly as before.
     */
    private fun partitionBoardEdge(edge: IntArray, loX: Int, loY: Int, hiX: Int, hiY: Int): Int {
        val total = edge.size / 4
        if (total < 8) return total

        val pts = LongArray(total * 2)
        for (i in 0 until total) {
            pts[i * 2] = packPoint(edge[i * 4], edge[i * 4 + 1])
            pts[i * 2 + 1] = packPoint(edge[i * 4 + 2], edge[i * 4 + 3])
        }
        pts.sort()
        var m = 0
        for (p in pts) if (m == 0 || p != pts[m - 1]) pts[m++] = p
        if (m < 3) return total

        // Andrew's monotone chain, same as [hullOfPoints].
        val hull = LongArray(2 * m)
        var h = 0
        for (i in 0 until m) {
            while (h >= 2 && cross(hull[h - 2], hull[h - 1], pts[i]) <= 0L) h--
            hull[h++] = pts[i]
        }
        val lower = h
        for (i in m - 2 downTo 0) {
            while (h > lower && cross(hull[h - 2], hull[h - 1], pts[i]) <= 0L) h--
            hull[h++] = pts[i]
        }
        if (h > 1) h--
        if (h < 3) return total

        // Tolerance as a fraction of the board, not a fixed number of units: the
        // corpus is all mil, but a file in another unit would need another value.
        val tol = max(4.0, hypot((hiX - loX).toDouble(), (hiY - loY).toDouble()) * 0.0015)
        var perimeter = 0.0
        for (i in 0 until h) {
            val a = hull[i]
            val b = hull[(i + 1) % h]
            perimeter += length(unpackX(a), unpackY(a), unpackX(b), unpackY(b))
        }

        val boundary = BooleanArray(total)
        var boundaryLength = 0.0
        for (i in 0 until total) {
            val o = i * 4
            if (!onHull(edge[o], edge[o + 1], hull, h, tol) ||
                !onHull(edge[o + 2], edge[o + 3], hull, h, tol)
            ) continue
            boundary[i] = true
            boundaryLength += length(edge[o], edge[o + 1], edge[o + 2], edge[o + 3])
        }
        if (boundaryLength < perimeter * 0.6) return total

        var i = 0
        var j = total - 1
        while (i < j) {
            while (i < j && boundary[i]) i++
            while (j > i && !boundary[j]) j--
            if (i < j) {
                for (k in 0 until 4) {
                    val t = edge[i * 4 + k]
                    edge[i * 4 + k] = edge[j * 4 + k]
                    edge[j * 4 + k] = t
                }
                i++
                j--
            }
        }
        return if (boundary[i]) i + 1 else i
    }

    /** True when (x, y) is within [tol] of one of the first [h] hull vertices' edges. */
    private fun onHull(x: Int, y: Int, hull: LongArray, h: Int, tol: Double): Boolean {
        for (i in 0 until h) {
            val a = hull[i]
            val b = hull[(i + 1) % h]
            val ax = unpackX(a).toDouble()
            val ay = unpackY(a).toDouble()
            val dx = unpackX(b).toDouble() - ax
            val dy = unpackY(b).toDouble() - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 <= 0.0) 0.0
            else (((x - ax) * dx + (y - ay) * dy) / len2).coerceIn(0.0, 1.0)
            if (hypot(x - (ax + t * dx), y - (ay + t * dy)) < tol) return true
        }
        return false
    }

    private fun length(x1: Int, y1: Int, x2: Int, y2: Int): Double =
        hypot((x2 - x1).toDouble(), (y2 - y1).toDouble())

    /**
     * Shoelace area of the polygon stored at [start] in [poly], or 0.0 when it has
     * too few vertices to enclose anything.
     */
    private fun polygonArea(poly: FloatList, start: Int, vertices: Int): Double {
        if (vertices < 3) return 0.0
        var a = 0.0
        for (i in 0 until vertices) {
            val j = (i + 1) % vertices
            a += poly[start + i * 2] * poly[start + j * 2 + 1] -
                poly[start + j * 2] * poly[start + i * 2 + 1]
        }
        return abs(a) * 0.5
    }

    companion object {
        /**
         * Chord step for tessellating a copper arc, in radians. The board edge
         * keeps upstream's 0.1 rad; copper arcs are routing fillets a few mil
         * across, and at this step the chord error stays well under a mil.
         */
        private const val COPPER_ARC_STEP = 0.35

        /** Pads with no `$PADS` geometry fall back to this radius, in mil. */
        private const val DEFAULT_PAD_RADIUS = 8f

        /** Via annulus radius, in mil; vias carry no pad geometry of their own. */
        private const val VIA_RADIUS = 14f

        /**
         * At or below this width a segment is a pour / keepout boundary rather
         * than a signal trace. Measured on MS-V388: 130k of 168k segments are
         * exactly one unit wide and form the copper-pour outlines.
         */
        private const val POUR_MAX_WIDTH = 1.0f

        /**
         * Width used when a `TRACK <name>` reference in $ROUTES has no matching
         * definition in $TRACKS. Deliberately above [POUR_MAX_WIDTH]: an
         * unresolvable width is a defect in the file or in this reader, and a
         * segment drawn too thick is visible and reportable while a segment
         * classified as a pour boundary is simply not drawn.
         */
        private const val DEFAULT_TRACK_WIDTH = 6.0f

        /** Coordinate clamp used by the hull packing above. */
        private const val COORD_LIMIT = 1 shl 30

        /** Dummy component that owns probe points, as upstream names it. */
        private const val DUMMY_NAME = "..."

        /** Mounting technology, matching BRDPartType in the native core. */
        private const val COMP_TYPE_SMD = 0
        private const val COMP_TYPE_THROUGH_HOLE = 1

        // Flag bits come from BoardModel so the parser and the renderer cannot
        // drift apart.
        private const val FLAG_COMP_SMD = BoardModel.FLAG_COMP_SMD
        private const val FLAG_COMP_DUMMY = BoardModel.FLAG_COMP_DUMMY
        private const val FLAG_COMP_HAS_OUTLINE = BoardModel.FLAG_COMP_HAS_OUTLINE
        private const val FLAG_COMP_HAS_HULL = BoardModel.FLAG_COMP_HAS_HULL
        private const val FLAG_COMP_SCATTERED = BoardModel.FLAG_COMP_SCATTERED
        private const val FLAG_PIN_DUMMY_COMP = BoardModel.FLAG_PIN_DUMMY_COMP
        private const val FLAG_PIN_VIA = BoardModel.FLAG_PIN_VIA
        private const val FLAG_NET_GROUND = BoardModel.FLAG_NET_GROUND
        private const val COMP_SIDE_SHIFT = BoardModel.COMP_SIDE_SHIFT
        private const val PIN_SIDE_SHIFT = BoardModel.PIN_SIDE_SHIFT

        /** Reads a GenCAD file. [text] is the whole file, decoded as latin-1. */
        fun parse(text: String): Result {
            val p = GenCadParser(text)
            val t0 = System.nanoTime()
            p.scan()
            p.scanMillis = (System.nanoTime() - t0) / 1_000_000L
            val t1 = System.nanoTime()
            val r = p.build()
            return Result(
                r.board, r.copper,
                p.scanMillis, (System.nanoTime() - t1) / 1_000_000L,
                p.numFailures, p.unresolvedTrackWidths,
            )
        }
    }
}
