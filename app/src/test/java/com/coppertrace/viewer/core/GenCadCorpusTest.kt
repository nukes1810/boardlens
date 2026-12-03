package com.coppertrace.viewer.core

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.max

/**
 * Runs the GenCAD reader over every board in a local corpus.
 *
 * One board proves the reader works; twenty prove the grammar assumptions hold
 * for every exporter that produced files in the field. This corpus is MSI and
 * ASUS GPU boardviews from CAMCAD, spanning several revisions of the same design
 * plus one board from a different vendor, which is where a reader written against
 * a single file usually breaks: different units, different optional sections,
 * different ways of spelling the same keyword.
 *
 * The boards are 10 MB vendor files and are not in the repository, so the
 * directory comes from the `obv.corpus` system property and the test is skipped
 * when it is not set:
 *
 * `gradlew testDebugUnitTest -Dobv.corpus="C:\path\to\boardviews"`
 */
class GenCadCorpusTest {

    @Test
    fun everyBoardInCorpusParses() {
        val dir = File(System.getProperty("obv.corpus", ""))
        assumeTrue("set -Dobv.corpus=<dir> to run the corpus", dir.isDirectory)
        val files = dir.listFiles { f -> f.isFile && f.extension.equals("cad", true) }
            ?.sortedBy { it.name }
            ?: emptyList()
        assumeTrue("no .cad files in $dir", files.isNotEmpty())

        println(String.format(
            "%-52s %7s %7s %6s %9s %12s %7s %11s",
            "board", "comps", "pins", "nets", "tracks", "edge/outline", "ms", "size mm"))
        var failures = 0
        var withCopper = 0
        for (f in files) {
            val text = f.readText(Charsets.ISO_8859_1)
            val startedAt = System.nanoTime()
            val parsed = GenCadParser.parse(text)
            val board = parsed.board
            val ms = (System.nanoTime() - startedAt) / 1_000_000L
            val copper = board.copper
            val w = (board.maxX - board.minX) * board.unitsPerMm
            val h = (board.maxY - board.minY) * board.unitsPerMm
            println(String.format(
                "%-52s %7d %7d %6d %9d %12s %7d %5.1fx%-5.1f",
                f.name, board.componentCount, board.pinCount, board.netCount,
                copper?.trackCount ?: 0,
                "${board.outlineEdgeCount}/${board.outlineSegments.size / 4}", ms, w, h))

            // Every check is collected rather than asserted one at a time: a corpus
            // run is a survey, and stopping at the first board hides the other
            // nineteen results.
            val problems = ArrayList<String>()
            if (board.componentCount <= 0) problems += "no components"
            if (board.pinCount <= 0) problems += "no pins"
            if (board.netCount <= 0) problems += "no nets"
            if (copper == null) problems += "no copper table"
            // A board that comes out 100x too big or too small means the units
            // table was read wrong, which is the failure mode that silently makes
            // every coordinate nonsense while still drawing something.
            if (w !in 10.0..600.0 || h !in 10.0..600.0) problems += "board ${w}x$h mm"
            // Both of these mean a field was read as something it is not: a token
            // that should be a number is not, or a TRACK name has no definition.
            // Either way the geometry is silently wrong rather than visibly broken.
            if (parsed.numFailures != 0L) problems += "${parsed.numFailures} non-numeric tokens"
            if (parsed.unresolvedTrackWidths != 0L) {
                problems += "${parsed.unresolvedTrackWidths} unresolved TRACK widths"
            }
            // The board edge has to be a small part of the section and still reach
            // every side of it. An edge that is the whole section is the old
            // behaviour, which stroked keepout artwork over the board; an edge that
            // misses a side is a misclassification, and the board would be drawn
            // with one side missing.
            checkBoardEdge(board)?.let { problems += it }
            // Every part's outline has to stay inside that part. This is the
            // contract the polygon offset broke once, and it is cheap enough to
            // check on every board rather than only on the sample file.
            checkOutlinesStayInsideTheirParts(board)?.let { problems += it }
            // Anything the renderer still draws a body for has to be small enough
            // to be a body. The mechanical groups are flagged instead, so a board
            // that reports one here means the flag stopped working.
            checkNoGiantPartOutlines(board)?.let { problems += it }
            // Pads of real components have to sit on the board. The renderer clips
            // mechanical groups to the board edge, and that is only safe while
            // nothing real hangs outside it.
            checkRealPadsStayOnTheBoard(board)?.let { problems += it }
            // A part's name is drawn at its label anchor, and that anchor has to be
            // on the part. Scattered mechanical groups are the case that breaks the
            // usual assumption, and they are anchored on their biggest pad.
            checkLabelsLandOnTheirParts(board)?.let { problems += it }
            // The pad count the search list shows has to be the number of pads the
            // renderer can actually find for that net.
            checkNetPadCounts(board)?.let { problems += it }
            if (problems.isNotEmpty()) {
                failures++
                println("  !! ${f.name}: ${problems.joinToString(", ")}")
            }
            if ((copper?.trackCount ?: 0) > 0) withCopper++
        }
        println("corpus: ${files.size} boards, $failures with problems, $withCopper carrying copper")
        org.junit.Assert.assertEquals("boards with problems", 0, failures)
        // Copper is reported rather than required per board: the ASUS export in
        // this corpus lists ROUTE and VIA lines and no LINE/ARC at all, so that
        // file has no track geometry to read. What must not regress is the
        // fraction of boards that do carry it.
        org.junit.Assert.assertTrue(
            "only $withCopper of ${files.size} boards kept copper",
            withCopper * 2 >= files.size,
        )
    }

    /**
     * Null when the parser found a real board boundary: a small subset of the
     * section that still reaches all four sides of it. Otherwise a short
     * description of what went wrong.
     */
    private fun checkBoardEdge(b: BoardModel): String? {
        val seg = b.outlineSegments
        val total = seg.size / 4
        if (total == 0) return null
        val n = b.outlineEdgeCount
        if (n <= 0) return "no board edge found in $total segments"
        if (total > 64 && n >= total) return "edge is all $total segments"

        var allMinX = Int.MAX_VALUE; var allMinY = Int.MAX_VALUE
        var allMaxX = Int.MIN_VALUE; var allMaxY = Int.MIN_VALUE
        var edgeMinX = Int.MAX_VALUE; var edgeMinY = Int.MAX_VALUE
        var edgeMaxX = Int.MIN_VALUE; var edgeMaxY = Int.MIN_VALUE
        for (i in 0 until total) {
            val o = i * 4
            for (q in 0..1) {
                val x = seg[o + q * 2]
                val y = seg[o + q * 2 + 1]
                if (x < allMinX) allMinX = x
                if (x > allMaxX) allMaxX = x
                if (y < allMinY) allMinY = y
                if (y > allMaxY) allMaxY = y
                if (i < n) {
                    if (x < edgeMinX) edgeMinX = x
                    if (x > edgeMaxX) edgeMaxX = x
                    if (y < edgeMinY) edgeMinY = y
                    if (y > edgeMaxY) edgeMaxY = y
                }
            }
        }
        // 1% of the board: the boundary is made of real segments, so it can stop a
        // little short of a chamfered corner without the classification being wrong.
        val tolX = max(2, (allMaxX - allMinX) / 100)
        val tolY = max(2, (allMaxY - allMinY) / 100)
        if (edgeMinX > allMinX + tolX || edgeMaxX < allMaxX - tolX ||
            edgeMinY > allMinY + tolY || edgeMaxY < allMaxY - tolY
        ) {
            return "edge ${edgeMinX},${edgeMinY}..${edgeMaxX},${edgeMaxY} does not cover " +
                "section ${allMinX},${allMinY}..${allMaxX},${allMaxY}"
        }
        return null
    }

    /** Null when every part's outline stays inside that part's own box. */
    private fun checkOutlinesStayInsideTheirParts(b: BoardModel): String? {
        for (c in 0 until b.componentCount) {
            if (b.compDummy(c)) continue
            val start = b.polygonStart(c)
            val vertices = b.polygonVertices(c)
            if (vertices < 3) continue
            if (start + vertices * 2 > b.compPoly.size) {
                return "${b.compName(c)} outline reads past compPoly"
            }
            for (v in 0 until vertices) {
                val x = b.compPoly[start + v * 2]
                val y = b.compPoly[start + v * 2 + 1]
                if (x < b.compMinX[c] - 1f || x > b.compMaxX[c] + 1f ||
                    y < b.compMinY[c] - 1f || y > b.compMaxY[c] + 1f
                ) {
                    return "${b.compName(c)} outline vertex ($x,$y) outside its own box"
                }
            }
        }
        return null
    }

    /**
     * Null when every part the renderer still draws a body outline for covers a
     * plausible fraction of the board. A "component" whose pads are spread over
     * the design - a mounting bracket - has a convex hull that is a wedge across
     * the whole card, and on this corpus that is always over 100% of the board
     * area while the largest genuine footprint is 17.3%, so anything drawn above
     * a quarter means the scattered-part flag stopped working.
     */
    private fun checkNoGiantPartOutlines(b: BoardModel): String? {
        val boardArea = (b.maxX - b.minX).toDouble() * (b.maxY - b.minY)
        if (boardArea <= 0.0) return null
        for (c in 0 until b.componentCount) {
            if (b.compDummy(c) || b.compScattered(c)) continue
            val vertices = b.polygonVertices(c)
            if (vertices < 3) continue
            val start = b.polygonStart(c)
            var area = 0.0
            for (v in 0 until vertices) {
                val w = (v + 1) % vertices
                area += b.compPoly[start + v * 2] * b.compPoly[start + w * 2 + 1] -
                    b.compPoly[start + w * 2] * b.compPoly[start + v * 2 + 1]
            }
            area = kotlin.math.abs(area) * 0.5
            if (area > 0.25 * boardArea) {
                return "${b.compName(c)} outline covers %.1f%% of the board".format(
                    java.util.Locale.US, 100.0 * area / boardArea
                )
            }
        }
        return null
    }

    /**
     * Null when every pad that belongs to a real component sits on the board. "On
     * the board" means inside the box of the edge the file itself draws, with 2 mm
     * of slack: card-edge fingers legitimately touch the edge, and on MS-V389 REV
     * 6.2 the 164 PCIe fingers of CN5001 sit 0.25 mm below the outline because that
     * file draws its edge short. Anything far outside belongs to a scattered
     * mechanical group - a bracket tab - which the renderer clips rather than
     * deletes, and this is the check that keeps that clipping honest.
     */
    private fun checkRealPadsStayOnTheBoard(b: BoardModel): String? {
        val e = b.edgeBox
        if (e[2] <= e[0] || e[3] <= e[1]) return null
        var worst = 0f
        var worstPin = -1
        for (p in 0 until b.pinCount) {
            val c = b.pinComp[p]
            if (c >= 0 && b.compScattered(c)) continue
            val over = maxOf(
                e[0] - b.pinX[p],
                b.pinX[p] - e[2],
                e[1] - b.pinY[p],
                b.pinY[p] - e[3],
            )
            if (over > worst) {
                worst = over
                worstPin = p
            }
        }
        if (worst > 2.0 / b.unitsPerMm) {
            val c = b.pinComp[worstPin]
            return "${if (c >= 0) b.compName(c) else "pin $worstPin"} is %.1f mm off the board edge".format(
                java.util.Locale.US, worst * b.unitsPerMm
            )
        }
        return null
    }

    /**
     * Null when every part's label anchor falls inside that part's own outline.
     *
     * GenCAD stores a footprint's origin and offsets its pins from it, and for a
     * real footprint the origin is inside the outline, so the designator lands on
     * the part it names. A mechanical group is the exception: it is a bag of pads
     * with an origin chosen by whatever exported the file, and MS-V388 REV 5.0's
     * MEC3 is placed at 0,0 while its pads run the length of the card. Anchoring
     * those on the biggest pad is what keeps the name on the bracket instead of
     * floating over the middle of the board.
     */
    private fun checkLabelsLandOnTheirParts(b: BoardModel): String? {
        var worst = 0f
        var worstComp = -1
        for (c in 0 until b.componentCount) {
            val lx = b.compLabelX(c)
            val ly = b.compLabelY(c)
            val over = maxOf(
                b.compMinX[c] - lx,
                lx - b.compMaxX[c],
                b.compMinY[c] - ly,
                ly - b.compMaxY[c],
            )
            if (over > worst) {
                worst = over
                worstComp = c
            }
        }
        if (worstComp >= 0 && worst > 0.5f / b.unitsPerMm) {
            return "'${b.compName(worstComp)}' label anchor is %.1f mm outside its own outline".format(
                java.util.Locale.US, worst * b.unitsPerMm
            )
        }
        return null
    }

    /**
     * Null when every net's reported pad count matches the pads the renderer can
     * reach through the CSR index. The search list prints [BoardModel.netPinCount]
     * and the web, the copper and the inspector all walk [BoardModel.netPinRange],
     * so when the two disagree the list lies about what is on the board. The
     * parser once counted by indexing the net array with the net id instead of the
     * position, which made every count wrong in both directions.
     */
    private fun checkNetPadCounts(b: BoardModel): String? {
        var wrong = 0
        var example = ""
        for (n in 0 until b.netCount) {
            val shown = b.netPinCount[n]
            val drawn = b.netPinRange(n).count()
            if (shown != drawn) {
                wrong++
                if (example.isEmpty()) {
                    example = "'${b.netName(n)}' list $shown, drawn $drawn"
                }
            }
        }
        return if (wrong == 0) null else "$wrong of ${b.netCount} nets report the wrong pad count ($example)"
    }
}
