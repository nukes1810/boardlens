package com.coppertrace.viewer.core

import androidx.compose.ui.graphics.toArgb
import com.coppertrace.viewer.render.BoardPalette
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rasterizes the two ways a highlighted net can be shown - its copper, and the
 * lines between its pads - so the ratsnest can be looked at without a phone.
 *
 * The numbers matter as much as the pictures: on the sample card the pads of one
 * net are listed in whatever order the file walks them, with the vias at the end,
 * so the old chain-through-the-list drew lines across the whole card. The test
 * prints both totals and fails if the tree is not the shorter of the two.
 */
class NetWebProbeTest {

    private val sample = File("../samples/MS-V388 REV 5.0.cad")
    private val tmp = System.getProperty("java.io.tmpdir") + "/obv/"

    /** Board -> pixel, y flipped. Mirrors Viewport.boardToScreenX/Y for the flat case. */
    private class View(
        val w: Int,
        val h: Int,
        val scale: Float,
        val originX: Float,
        val originY: Float,
    ) {
        fun sx(x: Float) = (x - originX) * scale
        fun sy(y: Float) = h - (y - originY) * scale
    }

    @Test
    fun renderNetViews() {
        File(tmp).mkdirs()
        val b = GenCadParser.parse(sample.readText()).board

        for (name in listOf("PEX_SMCLK", "PEX_REFCLK")) {
            val net = (0 until b.netCount).indexOfFirst { b.netName(it) == name }
            assertTrue("$name is on the sample card", net >= 0)
            // The sheet shows netPinCount; the web and the copper use the CSR. If
            // the two ever disagree the list lies about what is on the board.
            val sameName = (0 until b.netCount).filter { b.netName(it) == name }
            println(
                String.format(
                    Locale.US,
                    "%s: net=%d csr=%d netPinCount=%d sameName=%s",
                    name, net, b.netPinRange(net).count(), b.netPinCount[net], sameName,
                )
            )
            val range = b.netPinRange(net)
            // netPinRange is a range of positions in the CSR index, not of pin ids:
            // the pads themselves have to come out of netPinIndex.
            val pins = range.map { b.netPinIndex[it] }
            assertTrue("$name has pads", pins.size >= 2)

            val edges = b.netWebEdges(net)
            val tree = webLength(b, edges)
            val chain = chainLength(b, pins)
            println(
                String.format(
                    Locale.US,
                    "%-12s pads=%-4d tree=%8.0f  chain=%9.0f  edges=%d",
                    name, pins.size, tree, chain, edges.size / 2,
                )
            )
            assertTrue(
                "$name: the tree ($tree) must be shorter than the file-order chain ($chain)",
                tree <= chain,
            )

            // Frame the net with room around it, the way a tap on the card does.
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            for (p in pins) {
                minX = min(minX, b.pinX[p]); maxX = max(maxX, b.pinX[p])
                minY = min(minY, b.pinY[p]); maxY = max(maxY, b.pinY[p])
            }
            val spanX = max(maxX - minX, 200f)
            val spanY = max(maxY - minY, 200f)
            val marginX = spanX * 0.3f
            val marginY = spanY * 0.3f
            val w = 900
            val h = 700
            val scale = min(
                w / (spanX + 2 * marginX),
                h / (spanY + 2 * marginY),
            )
            val vp = View(w, h, scale, minX - marginX, minY - marginY)

            for (light in listOf(false, true)) {
                val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
                val g = img.createGraphics()
                g.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON,
                )
                val pal = if (light) BoardPalette.Light else BoardPalette.Dark
                g.color = Color(pal.background.toArgb(), true)
                g.fillRect(0, 0, w, h)

                drawCopper(g, vp, b, pal)
                drawNetTraces(g, vp, b, net, pal)
                drawPads(g, vp, b, pal)
                drawParts(g, vp, b, pal)
                drawWeb(g, vp, b, edges, pal)
                g.dispose()
                val out = File("$tmp/net_${name}_${if (light) "light" else "dark"}.png")
                ImageIO.write(img, "png", out)
                println("wrote ${out.name}")
            }
        }
    }

    private fun drawCopper(
        g: java.awt.Graphics2D,
        vp: View,
        b: BoardModel,
        pal: BoardPalette,
    ) {
        val c = b.copper ?: return
        g.color = Color(pal.copperBottom.toArgb(), true)
        g.stroke = BasicStroke(max(0.6f, 1.2f * vp.scale))
        val path = Path2D.Float()
        for (i in 0 until c.trackCount) {
            if (c.trackIsPour(i)) continue
            path.moveTo(vp.sx(c.trackX1[i].toFloat()), vp.sy(c.trackY1[i].toFloat()))
            path.lineTo(vp.sx(c.trackX2[i].toFloat()), vp.sy(c.trackY2[i].toFloat()))
        }
        g.draw(path)
    }

    private fun drawNetTraces(
        g: java.awt.Graphics2D,
        vp: View,
        b: BoardModel,
        net: Int,
        pal: BoardPalette,
    ) {
        val c = b.copper ?: return
        g.color = Color(pal.netHighlight.toArgb(), true)
        g.stroke = BasicStroke(max(1.6f, 6f * vp.scale))
        val path = Path2D.Float()
        for (k in c.netTrackRange(net)) {
            val t = c.netTrackIndex[k]
            path.moveTo(vp.sx(c.trackX1[t].toFloat()), vp.sy(c.trackY1[t].toFloat()))
            path.lineTo(vp.sx(c.trackX2[t].toFloat()), vp.sy(c.trackY2[t].toFloat()))
        }
        g.draw(path)
    }

    private fun drawWeb(
        g: java.awt.Graphics2D,
        vp: View,
        b: BoardModel,
        edges: IntArray,
        pal: BoardPalette,
    ) {
        if (edges.isEmpty()) return
        val path = Path2D.Float()
        var i = 0
        while (i + 1 < edges.size) {
            val a = edges[i]
            val c = edges[i + 1]
            path.moveTo(vp.sx(b.pinX[a]), vp.sy(b.pinY[a]))
            path.lineTo(vp.sx(b.pinX[c]), vp.sy(b.pinY[c]))
            i += 2
        }
        // Background band under the line, then the line: what BoardRenderer does,
        // and the only way a hairline stays visible over pads and copper.
        g.color = Color(pal.background.toArgb(), true)
        g.stroke = BasicStroke(1.6f + 2.4f)
        g.draw(path)
        g.color = Color(pal.netWeb.toArgb(), true)
        g.stroke = BasicStroke(1.6f)
        g.draw(path)
    }

    private fun drawPads(g: java.awt.Graphics2D, vp: View, b: BoardModel, pal: BoardPalette) {
        g.color = Color(pal.pin.toArgb(), true)
        for (p in 0 until b.pinCount) {
            val r = b.pinDiameter[p] * vp.scale
            if (r < 1.2f) continue
            val x = vp.sx(b.pinX[p])
            val y = vp.sy(b.pinY[p])
            if (x < -20 || x > vp.w + 20 || y < -20 || y > vp.h + 20) continue
            g.fillOval((x - r).toInt(), (y - r).toInt(), (2 * r).toInt(), (2 * r).toInt())
        }
    }

    private fun drawParts(g: java.awt.Graphics2D, vp: View, b: BoardModel, pal: BoardPalette) {
        for (c in 0 until b.componentCount) {
            if (b.compDummy(c) || !b.compHasOutline(c)) continue
            val v = b.polygonVertices(c)
            if (v < 3) continue
            if (b.compScattered(c)) continue
            val base = b.polygonStart(c)
            val xs = IntArray(v); val ys = IntArray(v)
            for (k in 0 until v) {
                xs[k] = vp.sx(b.compPoly[base + k * 2]).toInt()
                ys[k] = vp.sy(b.compPoly[base + k * 2 + 1]).toInt()
            }
            g.color = Color(pal.partFill.toArgb(), true)
            g.fillPolygon(xs, ys, v)
            g.color = Color(pal.partOutline.toArgb(), true)
            g.stroke = BasicStroke(1.1f)
            g.drawPolygon(xs, ys, v)
        }
        // Labels last, with the same band of background behind the glyphs the app
        // draws, which is the only way to see whether a designator reads.
        g.font = Font("SansSerif", Font.PLAIN, 13)
        for (c in 0 until b.componentCount) {
            if (b.compDummy(c)) continue
            val label = b.compName(c)
            if (label.isEmpty()) continue
            val tw = g.fontMetrics.stringWidth(label)
            val lx = vp.sx(b.compLabelX(c)) - tw / 2f
            val ly = vp.sy(b.compLabelY(c)) + 4f
            if (lx < -tw || lx > vp.w + tw || ly < -20 || ly > vp.h + 20) continue
            g.color = Color(pal.background.toArgb(), true)
            for (dx in -2..2) for (dy in -2..2) g.drawString(label, lx + dx, ly + dy)
            g.color = Color(pal.partText.toArgb(), true)
            g.drawString(label, lx, ly)
        }
    }

    /** Total board-space length of a ratsnest edge list. */
    private fun webLength(b: BoardModel, edges: IntArray): Float {
        var total = 0f
        for (i in edges.indices step 2) {
            total += hypot(
                (b.pinX[edges[i + 1]] - b.pinX[edges[i]]).toDouble(),
                (b.pinY[edges[i + 1]] - b.pinY[edges[i]]).toDouble(),
            ).toFloat()
        }
        return total
    }

    /** What the old ratsnest cost: one line per pad, in the order the file lists them. */
    private fun chainLength(b: BoardModel, pins: List<Int>): Float {
        var total = 0f
        for (i in 1 until pins.size) {
            val a = pins[i - 1]
            val c = pins[i]
            total += hypot(
                (b.pinX[c] - b.pinX[a]).toDouble(),
                (b.pinY[c] - b.pinY[a]).toDouble(),
            ).toFloat()
        }
        return total
    }
}
