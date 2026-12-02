package com.coppertrace.viewer.core

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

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
            "%-52s %7s %7s %6s %9s %8s %7s %11s",
            "board", "comps", "pins", "nets", "tracks", "edge", "ms", "size mm"))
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
                "%-52s %7d %7d %6d %9d %8d %7d %5.1fx%-5.1f",
                f.name, board.componentCount, board.pinCount, board.netCount,
                copper?.trackCount ?: 0, board.outlineSegments.size / 4, ms, w, h))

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
}
