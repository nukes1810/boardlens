package com.coppertrace.viewer.core

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Scratch probe: rasterize a parsed board with Java2D so the drawing can be
 * looked at without a phone.
 *
 * `p_fit.png` and `p_zoom.png` use the app's own palette, stroke widths and draw
 * order, so what is visible here is what the device shows. The other images
 * isolate one layer at a time, which is how the part-outline defect was pinned
 * down: pads looked right, hulls covered the board.
 */
class RenderProbeTest {

    private val sample = File("../samples/MS-V388 REV 5.0.cad")

    /** Board -> pixel, y flipped. Mirrors Viewport.boardToScreenX/Y for the flat case. */
    private class View(val w: Int, val h: Int, val scale: Float, val b: BoardModel,
                       val originX: Float = b.minX.toFloat(), val originY: Float = b.minY.toFloat()) {
        fun sx(x: Float) = (x - originX) * scale
        fun sy(y: Float) = h - (y - originY) * scale
    }

    // The app's Dark palette, as BoardPalette.Dark. These are vars because the
    // probe renders the same board twice: once in each canvas scheme.
    private var bg = Color(0x07090A)
    private var edgeC = Color(0x31404A)
    private var artworkC = Color(0x31404A, true).let { Color(it.red, it.green, it.blue, 0x4D) }
    private var partStroke = Color(0x8F, 0xA3, 0xAE, 0xB3)
    private var partFill = Color(0x1A2430)
    private var partText = Color(0xFFBFD4E0.toInt())
    private var pinC = Color(0xE9, 0xB3, 0x8C, 0xE6)
    private var pinEdgeC = Color(0x07090A)
    private var copperTop = Color(0xD2, 0x60, 0x3C, 0xD9)
    private var copperBottom = Color(0x3C, 0x7F, 0xD2, 0xD9)
    private var viaTop = Color(0xD2, 0x60, 0x3C, 0xB3)
    private var viaBottom = Color(0x3C, 0x7F, 0xD2, 0xB3)
    private var mechC = Color(0x6E8290)
    /** Set while the probe wants every draw call that lands off the board named. */
    private var reportOffBoard = false
    private var offBoardReports = 0
    private var pourTop = Color(0xD2, 0x60, 0x3C, 0x40)
    private var pourBottom = Color(0x3C, 0x7F, 0xD2, 0x40)

    /** Switches the probe over to BoardPalette.Light. */
    private fun useLightPalette() {
        bg = Color(0xF2F3F5)
        edgeC = Color(0x2B3138)
        artworkC = Color(0x2B3138, true).let { Color(it.red, it.green, it.blue, 0x2E) }
        partStroke = Color(0x6B7480)
        partFill = Color(0xE7E9EC)
        partText = Color(0xFF12171C.toInt())
        pinC = Color(0xFF23282E.toInt())
        pinEdgeC = Color(0xF2F3F5)
        copperTop = Color(0xC2, 0x60, 0x3C, 0x66)
        copperBottom = Color(0x3C, 0x6F, 0xC2, 0x66)
        pourTop = Color(0xC2, 0x60, 0x3C, 0x2E)
        pourBottom = Color(0x3C, 0x7F, 0xD2, 0x2E)
        viaTop = Color(0xC2, 0x60, 0x3C, 0x73)
        viaBottom = Color(0x3C, 0x6F, 0xD2, 0x73)
        mechC = Color(0x8992A0)
    }

    @Test
    fun renderLayers() {
        // The 10 MB board is not in the repository, so the probe skips with the
        // rest of the corpus-dependent tests rather than failing a clean checkout.
        assumeTrue("sample board not present", sample.isFile)
        val result = GenCadParser.parse(sample.readText(Charsets.ISO_8859_1))
        val b = result.board
        val tmp = System.getenv("TEMP") + "\\opencode\\"

        // The parser's board-edge split, and how many parts are mechanical groups.
        run {
            val total = b.outlineSegments.size / 4
            var perim = 0.0
            for (i in 0 until b.outlineEdgeCount) {
                val o = i * 4
                perim += hypot(
                    (b.outlineSegments[o + 2] - b.outlineSegments[o]).toFloat(),
                    (b.outlineSegments[o + 3] - b.outlineSegments[o + 1]).toFloat(),
                )
            }
            val scattered = (0 until b.componentCount).count { b.compScattered(it) }
            println(
                "board edge: %d of %d segments, %.0f mm of outline; %d parts flagged as mechanical groups".format(
                    Locale.US, b.outlineEdgeCount, total, perim * b.unitsPerMm, scattered
                )
            )
        }

        val bw = b.maxX - b.minX
        val bh = b.maxY - b.minY
        println(
            "bbox %d %d %d %d  unitsPerMm %.5f  parts %d  pins %d  segs %d  tracks %d".format(
                Locale.US, b.minX, b.minY, b.maxX, b.maxY, b.unitsPerMm, b.componentCount,
                b.pinCount, b.outlineSegments.size / 4, b.copper?.trackCount ?: 0
            )
        )

        fun canvas(w: Int, h: Int): Pair<BufferedImage, java.awt.Graphics2D> {
            val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val g = img.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = bg
            g.fillRect(0, 0, w, h)
            return img to g
        }

        fun save(img: BufferedImage, name: String) {
            ImageIO.write(img, "png", File(tmp + "p_$name.png"))
            println("wrote p_$name.png  ${img.width}x${img.height}")
        }

        /**
         * Names anything a draw call puts outside the box of the edge the file
         * itself draws. Only used for the fit view, and only when the pixel scan
         * has already proved something is out there.
         */
        fun noteOffBoard(vp: View, x1: Float, y1: Float, x2: Float, y2: Float, what: String) {
            if (!reportOffBoard) return
            val e = b.edgeBox
            if (x1 >= e[0] && x2 <= e[2] && y1 >= e[1] && y2 <= e[3]) return
            if (offBoardReports++ >= 40) return
            println(String.format(
                Locale.US, "  off board: %-22s board x %.0f..%.0f y %.0f..%.0f  screen %d,%d..%d,%d",
                what, x1, x2, y1, y2,
                min(vp.sx(x1), vp.sx(x2)).toInt(), min(vp.sy(y1), vp.sy(y2)).toInt(),
                max(vp.sx(x1), vp.sx(x2)).toInt(), max(vp.sy(y1), vp.sy(y2)).toInt(),
            ))
        }

        fun drawOutline(g: java.awt.Graphics2D, vp: View, color: Int = edgeC.rgb, width: Float = 1.5f) {
            g.color = Color(color, true)
            g.stroke = BasicStroke(width)
            val s = b.outlineSegments
            var i = 0
            while (i + 3 < s.size) {
                g.drawLine(
                    vp.sx(s[i].toFloat()).toInt(), vp.sy(s[i + 1].toFloat()).toInt(),
                    vp.sx(s[i + 2].toFloat()).toInt(), vp.sy(s[i + 3].toFloat()).toInt()
                )
                i += 4
            }
        }

        /** The parser's split: board edge first, then the interior artwork. */
        fun drawBoard(g: java.awt.Graphics2D, vp: View) {
            val s = b.outlineSegments
            fun stroke(from: Int, until: Int, c: Color, w: Float) {
                g.color = c
                g.stroke = BasicStroke(w)
                var i = from * 4
                val stop = min(until * 4, s.size - 4)
                while (i + 3 <= stop) {
                    noteOffBoard(
                        vp,
                        min(s[i], s[i + 2]).toFloat(), min(s[i + 1], s[i + 3]).toFloat(),
                        max(s[i], s[i + 2]).toFloat(), max(s[i + 1], s[i + 3]).toFloat(),
                        if (from == 0) "edge segment" else "artwork segment",
                    )
                    g.drawLine(
                        vp.sx(s[i].toFloat()).toInt(), vp.sy(s[i + 1].toFloat()).toInt(),
                        vp.sx(s[i + 2].toFloat()).toInt(), vp.sy(s[i + 3].toFloat()).toInt()
                    )
                    i += 4
                }
            }
            stroke(0, b.outlineEdgeCount, edgeC, 1.5f)
            stroke(b.outlineEdgeCount, s.size / 4, artworkC, 1f)
        }

        fun drawCopper(g: java.awt.Graphics2D, vp: View, pours: Boolean) {
            val c = b.copper ?: return
            for (t in 0 until c.trackCount) {
                val isPour = c.trackIsPour(t)
                if (isPour != pours) continue
                val bottom = c.trackSide(t) == BoardModel.SIDE_BOTTOM
                if (isPour) {
                    g.color = if (bottom) pourBottom else pourTop
                    g.stroke = BasicStroke(max(0.6f, c.trackWidth[t] * vp.scale))
                } else {
                    g.color = if (bottom) copperBottom else copperTop
                    g.stroke = BasicStroke(max(0.7f, c.trackWidth[t] * vp.scale))
                }
                g.drawLine(
                    vp.sx(c.trackX1[t].toFloat()).toInt(), vp.sy(c.trackY1[t].toFloat()).toInt(),
                    vp.sx(c.trackX2[t].toFloat()).toInt(), vp.sy(c.trackY2[t].toFloat()).toInt()
                )
            }
        }

        fun drawPads(g: java.awt.Graphics2D, vp: View) {
            // BoardRenderer strokes every pad in the background colour once the
            // largest pad it actually drew this frame is big enough to carry the
            // line. The board-wide maximum would be wrong: one 92 mm mounting tab
            // switches the line on at fit zoom, where it eats the pads it is meant
            // to separate. The probe gates on the same number.
            var maxPadPx = 0f
            for (p in 0 until b.pinCount) {
                val px = vp.sx(b.pinX[p])
                val py = vp.sy(b.pinY[p])
                if (px < -20 || py < -20 || px > vp.w + 20 || py > vp.h + 20) continue
                // Only pads that land in the filled pad path count: vias are rings
                // and mechanical group pads are stroked, and neither is stroked by
                // the background-coloured edge.
                if (b.pinVia(p)) continue
                val owner = b.pinComp[p]
                if (owner >= 0 && b.compScattered(owner)) continue
                val r = b.pinDiameter[p] * vp.scale
                if (r < 1.2f) continue
                if (r > maxPadPx) maxPadPx = r
            }
            val padEdge = maxPadPx >= 4f
            // Vias are rings in the layer colour, not filled pads, and a ring under
            // a pixel and a half of radius is not drawn: both exactly as
            // BoardRenderer does it. Drawing them as dark dots at full size is why
            // this probe used to look cleaner than the phone.
            for (p in 0 until b.pinCount) {
                val px = vp.sx(b.pinX[p])
                val py = vp.sy(b.pinY[p])
                if (px < -20 || py < -20 || px > vp.w + 20 || py > vp.h + 20) continue
                // Upstream treats the stored diameter as a radius, and the app
                // matches that, so the probe has to as well.
                val r = max(1.2f, b.pinDiameter[p] * vp.scale)
                run {
                    val rx = if (b.pinPadRect(p)) b.pinPadW[p] * 0.5f else b.pinDiameter[p]
                    val ry = if (b.pinPadRect(p)) b.pinPadH[p] * 0.5f else b.pinDiameter[p]
                    val owner = b.pinComp[p]
                    noteOffBoard(
                        vp, b.pinX[p] - rx, b.pinY[p] - ry, b.pinX[p] + rx, b.pinY[p] + ry,
                        "pad $p '${b.pinNumber(p)}' owner=${if (owner >= 0) b.compName(owner) else "-"}",
                    )
                }
                if (b.pinVia(p)) {
                    if (r < 1.6f) continue
                    g.stroke = BasicStroke(1.4f)
                    g.color = if (b.pinSide(p) == BoardModel.SIDE_BOTTOM) viaBottom else viaTop
                    g.drawOval((px - r).toInt(), (py - r).toInt(), (2 * r).toInt(), (2 * r).toInt())
                    continue
                }
                val owner = b.pinComp[p]
                if (owner >= 0 && b.compScattered(owner)) continue
                g.color = pinC
                if (b.pinPadRect(p)) {
                    val rw = max(1f, b.pinPadW[p] * vp.scale)
                    val rh = max(1f, b.pinPadH[p] * vp.scale)
                    g.fillRect((px - rw / 2).toInt(), (py - rh / 2).toInt(), rw.toInt(), rh.toInt())
                    if (padEdge) {
                        g.color = pinEdgeC
                        g.stroke = BasicStroke(1.2f)
                        g.drawRect(
                            (px - rw / 2).toInt(), (py - rh / 2).toInt(), rw.toInt(), rh.toInt(),
                        )
                        g.color = pinC
                    }
                } else {
                    g.fillOval((px - r).toInt(), (py - r).toInt(), (2 * r).toInt(), (2 * r).toInt())
                    if (padEdge) {
                        g.color = pinEdgeC
                        g.stroke = BasicStroke(1.2f)
                        g.drawOval(
                            (px - r).toInt(), (py - r).toInt(), (2 * r).toInt(), (2 * r).toInt(),
                        )
                        g.color = pinC
                    }
                }
            }

            // Mechanical group pads: stroked, and clipped to the board's own drawn
            // edge, as BoardRenderer does.
            g.color = mechC
            g.stroke = BasicStroke(1.1f)
            val clip = g.clip
            val eb = b.edgeBox
            g.clip = Rectangle2D.Float(
                min(vp.sx(eb[0]), vp.sx(eb[2])),
                min(vp.sy(eb[1]), vp.sy(eb[3])),
                abs(vp.sx(eb[2]) - vp.sx(eb[0])),
                abs(vp.sy(eb[3]) - vp.sy(eb[1])),
            )
            for (p in 0 until b.pinCount) {
                val owner = b.pinComp[p]
                if (owner < 0 || !b.compScattered(owner)) continue
                if (b.pinVia(p)) continue
                val px = vp.sx(b.pinX[p])
                val py = vp.sy(b.pinY[p])
                if (px < -20 || py < -20 || px > vp.w + 20 || py > vp.h + 20) continue
                val r = max(1.2f, b.pinDiameter[p] * vp.scale)
                if (b.pinPadRect(p)) {
                    val rw = max(1f, b.pinPadW[p] * vp.scale)
                    val rh = max(1f, b.pinPadH[p] * vp.scale)
                    g.drawRect((px - rw / 2).toInt(), (py - rh / 2).toInt(), rw.toInt(), rh.toInt())
                } else {
                    g.drawOval((px - r).toInt(), (py - r).toInt(), (2 * r).toInt(), (2 * r).toInt())
                }
            }
            g.clip = clip
        }

        /** Part polygons exactly as BoardRenderer picks them: hull if there is one. */
        fun drawParts(g: java.awt.Graphics2D, vp: View, fill: Boolean, stroke: Color, labels: Boolean) {
            g.font = Font("SansSerif", Font.PLAIN, 11)
            for (c in 0 until b.componentCount) {
                if (b.compDummy(c) || !b.compHasOutline(c)) continue
                val v = b.polygonVertices(c)
                if (v < 3) continue
                val scattered = b.compScattered(c)
                val base = b.polygonStart(c)
                val xs = IntArray(v); val ys = IntArray(v)
                for (k in 0 until v) {
                    xs[k] = vp.sx(b.compPoly[base + k * 2]).toInt()
                    ys[k] = vp.sy(b.compPoly[base + k * 2 + 1]).toInt()
                }
                if (!scattered) {
                    if (fill) {
                        g.color = partFill
                        g.fillPolygon(xs, ys, v)
                    }
                    g.color = stroke
                    g.stroke = BasicStroke(1.1f)
                    g.drawPolygon(xs, ys, v)
                }
                if (labels) {
                    val wpx = (b.compMaxX[c] - b.compMinX[c]) * vp.scale
                    val hpx = (b.compMaxY[c] - b.compMinY[c]) * vp.scale
                    val label = b.compName(c)
                    val size = min(28f, max(6f, min(hpx * 0.5f, wpx / max(1f, label.length * 0.58f))))
                    if (size >= 7f && wpx > 4f) {
                        g.font = Font("SansSerif", Font.PLAIN, size.toInt())
                        val tw = g.fontMetrics.stringWidth(label)
                        val lx = vp.sx(b.compLabelX(c)) - tw / 2f
                        val ly = vp.sy(b.compLabelY(c)) + size / 3f
                        noteOffBoard(
                            vp,
                            vp.originX + lx / vp.scale,
                            vp.originY + (vp.h - ly - size) / vp.scale,
                            vp.originX + (lx + tw) / vp.scale,
                            vp.originY + (vp.h - ly + size) / vp.scale,
                            "label ${b.compName(c)} size=${size.toInt()}",
                        )
                        // Same band of background behind the glyphs the app draws
                        // (BoardRenderer.drawLabelWithHalo): a designator sits on
                        // its own pads, and pads are the same colour as the text.
                        g.color = bg
                        val halo = max(1, (size * 0.18f).toInt())
                        for (dx in -halo..halo) for (dy in -halo..halo) g.drawString(label, lx + dx, ly + dy)
                        g.color = partText
                        g.drawString(label, lx, ly)
                    }
                }
            }
        }

        fun drawAll(vp: View, g: java.awt.Graphics2D, labels: Boolean) {
            drawBoard(g, vp)
            drawCopper(g, vp, pours = true)
            drawCopper(g, vp, pours = false)
            drawParts(g, vp, fill = true, stroke = partStroke, labels = labels)
            drawPads(g, vp)
        }

        // --- the app at Fit, on a phone-shaped canvas ------------------------
        val pw = 1080
        val ph = 1904
        val fit = min(pw / bw.toFloat(), ph / bh.toFloat()) * 0.92f
        val fitVp = View(
            pw, ph, fit, b,
            originX = b.minX - (pw / fit - bw) / 2f,
            originY = b.minY - (ph / fit - bh) / 2f,
        )
        canvas(pw, ph).let { (img, g) -> drawAll(fitVp, g, labels = false); g.dispose(); save(img, "fit") }

        // --- the app at a working zoom: the GPU area, labels on --------------
        val zx = 3000f; val zy = 2000f
        val zoom = View(pw, ph, fit * 6f, b, zx - pw / (fit * 12f), zy - ph / (fit * 12f))
        canvas(pw, ph).let { (img, g) -> drawAll(zoom, g, labels = true); g.dispose(); save(img, "zoom") }

        // --- the same two views in the light canvas scheme, labels on at fit --
        // This is the TraceBoard comparison: dark pads and readable designators
        // on near-white, at the zoom where the dark scheme becomes an orange mass.
        useLightPalette()
        canvas(pw, ph).let { (img, g) -> drawAll(fitVp, g, labels = true); g.dispose(); save(img, "light") }
        canvas(pw, ph).let { (img, g) -> drawAll(zoom, g, labels = true); g.dispose(); save(img, "lightzoom") }

        // --- the app's Fit as it now works: framed on the board's own edge, so a
        // footprint that hangs off the card cannot push the board off centre.
        val eb = b.edgeBox
        val ew = eb[2] - eb[0]
        val eh = eb[3] - eb[1]
        if (ew > 0f && eh > 0f && ew >= bw * 0.6f && eh >= bh * 0.6f) {
            val espan = max(ew, eh)
            val emargin = min(b.maxPadReach, espan * 0.04f)
            val efit = min(
                (pw - 48f) / (ew + 2f * emargin),
                (ph - 48f) / (eh + 2f * emargin),
            )
            val cx = (eb[0] + eb[2]) / 2f
            val cy = (eb[1] + eb[3]) / 2f
            val edgeVp = View(
                pw, ph, efit, b,
                originX = cx - pw / (2f * efit),
                originY = cy - ph / (2f * efit),
            )
            var img: BufferedImage? = null
            reportOffBoard = true
            offBoardReports = 0
            canvas(pw, ph).let { (i, g) -> drawAll(edgeVp, g, labels = true); g.dispose(); img = i; save(i, "lightfit") }
            reportOffBoard = false

            // The clip is the part that could go silently wrong, so it is checked on
            // the pixels: no mechanical-pad stroke may land outside the board's own
            // edge. The bracket tab is 36 mm past that edge, so an unclipped render
            // puts thousands of its pixels out there. The box is widened by two
            // pixels because a 1.1 px stroke centred on the edge bleeds a hair past
            // it, which is the drawing, not the clip.
            img?.let { image ->
                val want = mechC.rgb
                val wr = (want shr 16) and 0xFF
                val wg = (want shr 8) and 0xFF
                val wb = want and 0xFF
                val left = min(edgeVp.sx(eb[0]), edgeVp.sx(eb[2])).toInt() - 2
                val right = max(edgeVp.sx(eb[0]), edgeVp.sx(eb[2])).toInt() + 2
                val top = min(edgeVp.sy(eb[1]), edgeVp.sy(eb[3])).toInt() - 2
                val bottom = max(edgeVp.sy(eb[1]), edgeVp.sy(eb[3])).toInt() + 2
                var inside = 0
                var outside = 0
                for (y in 0 until image.height) {
                    for (x in 0 until image.width) {
                        val argb = image.getRGB(x, y)
                        if (abs(((argb shr 16) and 0xFF) - wr) > 12 ||
                            abs(((argb shr 8) and 0xFF) - wg) > 12 ||
                            abs((argb and 0xFF) - wb) > 12
                        ) continue
                        if (x in left..right && y in top..bottom) inside++ else outside++
                    }
                }
                println("mechanical pad pixels: $inside inside the edge, $outside outside")
                assertEquals(
                    "mechanical geometry is drawn outside the board edge",
                    0,
                    outside,
                )
            }

            // Then the wider question: is anything at all drawn outside the edge?
            // A phone screenshot showed a comb of bars that read as sitting off the
            // card, so the margin band around the board is scanned and whatever is
            // out there is named by its colour.
            img?.let { image ->
                val band = 90
                val left = min(edgeVp.sx(eb[0]), edgeVp.sx(eb[2])).toInt()
                val right = max(edgeVp.sx(eb[0]), edgeVp.sx(eb[2])).toInt()
                val top = min(edgeVp.sy(eb[1]), edgeVp.sy(eb[3])).toInt()
                val bottom = max(edgeVp.sy(eb[1]), edgeVp.sy(eb[3])).toInt()
                val bgRgb = bg.rgb
                // colour -> pixels, and that colour's own screen bbox, so each thing
                // found out there can be named and located.
                val counts = HashMap<Int, IntArray>()
                var ink = 0
                for (y in max(0, top - band)..min(image.height - 1, bottom + band)) {
                    for (x in max(0, left - band)..min(image.width - 1, right + band)) {
                        if (x in left..right && y in top..bottom) continue
                        val argb = image.getRGB(x, y) and 0xFFFFFF
                        if (abs(((argb shr 16) and 0xFF) - ((bgRgb shr 16) and 0xFF)) <= 6 &&
                            abs(((argb shr 8) and 0xFF) - ((bgRgb shr 8) and 0xFF)) <= 6 &&
                            abs((argb and 0xFF) - (bgRgb and 0xFF)) <= 6
                        ) continue
                        ink++
                        val box = counts.getOrPut(argb) {
                            intArrayOf(Int.MAX_VALUE, -1, Int.MAX_VALUE, -1, 0)
                        }
                        box[4]++
                        if (x < box[0]) box[0] = x
                        if (x > box[1]) box[1] = x
                        if (y < box[2]) box[2] = y
                        if (y > box[3]) box[3] = y
                    }
                }
                println("ink outside the edge box: $ink pixels in a ${band}px band")
                println(String.format(
                    Locale.US, "  edge box screen %d,%d .. %d,%d", left, top, right, bottom
                ))
                for ((rgb, box) in counts.entries.sortedByDescending { it.value[4] }.take(8)) {
                    println(String.format(
                        Locale.US, "  #%06X  %5d px  screen %d,%d..%d,%d  board x %.0f..%.0f y %.0f..%.0f",
                        rgb, box[4], box[0], box[2], box[1], box[3],
                        edgeVp.originX + box[0] / edgeVp.scale, edgeVp.originX + box[1] / edgeVp.scale,
                        edgeVp.originY + (image.height - box[3]) / edgeVp.scale,
                        edgeVp.originY + (image.height - box[2]) / edgeVp.scale,
                    ))
                }
            }
        }

        // --- one layer at a time, exaggerated, for diagnosis -----------------
        val w = 1400
        val h = (w * bh.toFloat() / bw).toInt()
        val vp = View(w, h, min(w / bw.toFloat(), h / bh.toFloat()), b)
        canvas(w, h).let { (img, g) -> drawPads(g, vp); g.dispose(); save(img, "pads") }
        canvas(w, h).let { (img, g) -> drawOutline(g, vp, 0xFFF0C34A.toInt(), 1.4f); g.dispose(); save(img, "edge") }
        canvas(w, h).let { (img, g) -> drawParts(g, vp, false, Color(0xFF6A6A), false); g.dispose(); save(img, "hull") }

        // --- part outline sizes: only a handful of parts should be big -------
        val boardArea = bw.toDouble() * bh
        val rows = ArrayList<Triple<Double, Int, Int>>()
        var huge = 0
        for (c in 0 until b.componentCount) {
            if (b.compDummy(c)) continue
            val v = b.polygonVertices(c)
            if (v < 3) continue
            val base = b.polygonStart(c)
            val area = polygonArea(b.compPoly, base, v)
            if (area > 0.01 * boardArea) huge++
            rows.add(Triple(area, c, b.compPinCount[c]))
        }
        rows.sortBy { -it.first }
        println("part outlines over 1%% of board area: $huge of ${b.componentCount}")
        println("largest part outlines (%% of board, pins, name, mm box):")
        for (r in rows.take(8)) {
            val c = r.second
            println("   %7.2f%%  %4d  %-14s %7.1f x %7.1f mm".format(
                Locale.US, 100.0 * r.first / boardArea, r.third, b.compName(c),
                (b.compMaxX[c] - b.compMinX[c]) * b.unitsPerMm,
                (b.compMaxY[c] - b.compMinY[c]) * b.unitsPerMm,
            ))
        }

        // --- how tightly does a hull hug its own pads? A real footprint's hull is
        // a small multiple of the copper it owns; a mechanical group of scattered
        // pins is many thousands of times it.
        println("hull area / that part's own pad area:")
        val ratios = ArrayList<Pair<Double, Int>>()
        for (c in 0 until b.componentCount) {
            if (b.compDummy(c)) continue
            val v = b.polygonVertices(c)
            if (v < 3) continue
            val hullArea = polygonArea(b.compPoly, b.polygonStart(c), v)
            var padArea = 0.0
            for (k in b.compPinStart[c] until b.compPinStart[c + 1]) {
                val p = b.compPinIndex[k]
                padArea += max(0f, b.pinPadW[p]).toDouble() * max(0f, b.pinPadH[p]).toDouble()
            }
            if (padArea <= 0.0) continue
            ratios.add(hullArea / padArea to c)
        }
        ratios.sortByDescending { it.first }
        for ((ratio, c) in ratios.take(10)) {
            println("   %12.1f x  %-12s pins=%-5d hull %6.1f x %6.1f mm".format(
                Locale.US, ratio, b.compName(c), b.compPinCount[c],
                (b.compMaxX[c] - b.compMinX[c]) * b.unitsPerMm,
                (b.compMaxY[c] - b.compMinY[c]) * b.unitsPerMm,
            ))
        }
        println("   ...")
        for ((ratio, c) in ratios.takeLast(4)) {
            println("   %12.2f x  %-12s pins=%d".format(Locale.US, ratio, b.compName(c), b.compPinCount[c]))
        }
        val buckets = intArrayOf(2, 3, 4, 6, 10, 30, 100, 1000)
        val hist = IntArray(buckets.size + 1)
        for ((r, _) in ratios) {
            var i = 0
            while (i < buckets.size && r > buckets[i]) i++
            hist[i]++
        }
        println("   ratio histogram: " + buckets.indices.joinToString(", ") { "<=${buckets[it]}:${hist[it]}" } +
            " >${buckets.last()}:${hist[buckets.size]}"
        )

        // --- corpus-wide: the edge split and the mechanical-group flag ---------
        val dir = File(System.getProperty("obv.corpus", ""))
        if (dir.isDirectory) {
            println("per-board edge split, mechanical groups, largest part outline:")
            var flagged = 0
            for (f in dir.listFiles { _, n -> n.endsWith(".cad") }!!.sortedBy { it.name }) {
                val bb = GenCadParser.parse(f.readText(Charsets.ISO_8859_1)).board
                val ba = (bb.maxX - bb.minX).toDouble() * (bb.maxY - bb.minY)
                var worst = 0.0; var worstName = ""
                var over = 0
                for (c in 0 until bb.componentCount) {
                    if (bb.compDummy(c) || !bb.compScattered(c)) continue
                    val a = polygonArea(bb.compPoly, bb.polygonStart(c), bb.polygonVertices(c))
                    if (a > 0.25 * ba) { over++; flagged++ }
                }
                for (c in 0 until bb.componentCount) {
                    if (bb.compDummy(c)) continue
                    val v = bb.polygonVertices(c)
                    if (v < 3) continue
                    val a = polygonArea(bb.compPoly, bb.polygonStart(c), v)
                    if (a > worst) { worst = a; worstName = bb.compName(c) }
                }
                println("   %-34s edge %3d/%6d  flagged %2d  worst %6.1f%% (%s)".format(
                    Locale.US, f.name.take(34), bb.outlineEdgeCount, bb.outlineSegments.size / 4,
                    over, 100.0 * worst / ba, worstName
                ))
            }
            println("   total parts flagged as mechanical groups: $flagged")
        }

        // --- nets -------------------------------------------------------------
        val netPins = HashMap<Int, Int>()
        var noNet = 0
        for (i in 0 until b.pinCount) {
            val n = b.pinNet[i]
            if (n < 0) noNet++ else netPins[n] = (netPins[n] ?: 0) + 1
        }
        println(
            "nets: %d total, %d pins with no net, %d nets with 1 pin, %d with >1".format(
                Locale.US, b.netCount, noNet, netPins.values.count { it == 1 }, netPins.size - netPins.values.count { it == 1 }
            )
        )
        println("largest nets: " + netPins.entries.sortedByDescending { it.value }.take(6)
            .joinToString(", ") { "${b.netName(it.key)}=${it.value}" })
    }

    /** Shoelace area of `poly[start until start + n*2]`, in square board units. */
    private fun polygonArea(poly: FloatArray, start: Int, n: Int): Double {
        if (n < 3) return 0.0
        var a = 0.0
        for (i in 0 until n) {
            val j = (i + 1) % n
            a += poly[start + i * 2] * poly[start + j * 2 + 1] - poly[start + j * 2] * poly[start + i * 2 + 1]
        }
        return abs(a) * 0.5
    }
}
