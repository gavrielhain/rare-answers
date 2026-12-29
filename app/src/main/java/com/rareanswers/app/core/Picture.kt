package com.rareanswers.app.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Raw pixels (ARGB), without Android classes so that the same code runs in the tests. */
class Picture(val width: Int, val height: Int, val pixels: IntArray)

/** Dark text on a white page, ready for recognition. */
class Page(val width: Int, val height: Int, val gray: ByteArray, val singleLetter: Boolean = false)

/**
 * One way to prepare a picture. Pixel-art letters are made of hard squares, so they are softened and
 * reduced until they look like print.
 */
enum class Look(val lineHeight: Int, val blur: Float, val hard: Boolean, val thin: Float = 0f, val stretch: Float = 1f) {
    HARD(25, 0.055f, true),
    FADED(27, 0.11f, false),
    SOFT(27, 0.055f, false),
    CRISP(34, 0.03f, true),

    /** For heavy, narrow letters whose holes are almost closed. */
    THIN(25, 0.05f, true, 0.05f, 1.5f),
}

/** Finds lines of text in a colorful picture and turns them into clean pages. */
object PicturePrep {
    /** Groups of text lines, in no particular order. */
    fun blocks(p: Picture, area: Box = Box(0, 0, p.width, p.height)): List<TextBlock> {
        val found = mutableListOf<Box>()
        // Weak edges catch pale text, strong ones survive a patterned background.
        for (threshold in intArrayOf(45, 110)) {
            for (b in lines(p, area, threshold)) if (found.none { same(it, b) }) found += b
        }
        val (rows, single) = joinRows(found).partition { it.width >= it.height * 6 / 5 && it.width * 34 >= p.width }
        return group(rows).map { t ->
            // "שמתחיל באות" and the letter alone on the next line.
            val tail = single.firstOrNull { s ->
                s.top - t.box.bottom in -t.lineHeight / 3..t.lineHeight * 13 / 10 && s.height * 2 > t.lineHeight && s.height * 2 < t.lineHeight * 3 &&
                    s.left > t.box.left - t.lineHeight && s.right < t.box.right + t.lineHeight
            }
            if (tail == null) t else TextBlock(t.box.union(tail), t.lineHeight)
        }
    }

    private fun same(a: Box, b: Box): Boolean {
        val w = min(a.right, b.right) - max(a.left, b.left)
        val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        return w > 0 && h > 0 && w.toLong() * h * 10 > 7L * max(a.width.toLong() * a.height, b.width.toLong() * b.height)
    }

    private fun lines(p: Picture, area: Box, threshold: Int): List<Box> {
        val c = max(1, p.width / 270)
        val w = area.width / c
        val h = area.height / c
        if (w < 8 || h < 4) return emptyList()
        val edge = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var r0 = 255; var r1 = 0; var g0 = 255; var g1 = 0; var b0 = 255; var b1 = 0
            val top = area.top + y * c
            val left = area.left + x * c
            for (yy in top..min(top + c, area.bottom - 1)) for (xx in left..min(left + c, area.right - 1)) {
                val v = p.pixels[yy * p.width + xx]
                val r = v shr 16 and 255; val g = v shr 8 and 255; val b = v and 255
                if (r < r0) r0 = r; if (r > r1) r1 = r
                if (g < g0) g0 = g; if (g > g1) g1 = g
                if (b < b0) b0 = b; if (b > b1) b1 = b
            }
            edge[y * w + x] = max(r1 - r0, max(g1 - g0, b1 - b0)) > threshold
        }
        dropFrames(edge, w, h)

        // Joins letters and words of one line.
        val smear = edge.copyOf()
        for (y in 0 until h) {
            var last = -100
            for (x in 0 until w) if (edge[y * w + x]) {
                if (x - last in 2..GAP) for (k in last + 1 until x) smear[y * w + k] = true
                last = x
            }
        }
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val out = mutableListOf<Box>()
        for (s in smear.indices) {
            if (!smear[s] || seen[s]) continue
            var n = 0
            stack[n++] = s
            seen[s] = true
            var x0 = w; var x1 = 0; var y0 = h; var y1 = 0; var count = 0
            while (n > 0) {
                val i = stack[--n]
                val x = i % w
                val y = i / w
                count++
                if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
                for (dy in -1..1) for (dx in -1..1) {
                    val xx = x + dx
                    val yy = y + dy
                    if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue
                    val j = yy * w + xx
                    if (smear[j] && !seen[j]) { seen[j] = true; stack[n++] = j }
                }
            }
            val bw = x1 - x0 + 1
            val bh = y1 - y0 + 1
            if (bh !in 4..32 || bw < 3 || count < bw * bh * 0.35f) continue
            out += Box(area.left + x0 * c, area.top + y0 * c, min(area.right, area.left + (x1 + 2) * c), min(area.bottom, area.top + (y1 + 2) * c))
        }
        return out
    }

    /** Long straight edges are frames around the text, not letters. */
    private fun dropFrames(edge: BooleanArray, w: Int, h: Int) {
        val src = edge.copyOf()
        for (y in 0 until h) {
            var run = 0
            for (x in 0..w) {
                if (x < w && src[y * w + x]) { run++; continue }
                if (run > w * 6 / 10) for (k in x - run until x) edge[y * w + k] = false
                run = 0
            }
        }
        for (x in 0 until w) {
            var run = 0
            for (y in 0..h) {
                if (y < h && src[y * w + x]) { run++; continue }
                if (run > MAX_LETTER) for (k in y - run until y) edge[k * w + x] = false
                run = 0
            }
        }
    }

    /** Words that stand far apart are still one line. */
    private fun joinRows(parts: List<Box>): List<Box> {
        val out = parts.toMutableList()
        var i = 0
        while (i < out.size) {
            val a = out[i]
            val j = out.indices.firstOrNull { k ->
                val b = out[k]
                val high = max(a.height, b.height)
                k != i && min(a.bottom, b.bottom) - max(a.top, b.top) > min(a.height, b.height) * 6 / 10 && high < 2 * min(a.height, b.height) &&
                    max(a.left, b.left) - min(a.right, b.right) < high * 11 / 10
            }
            if (j == null) i++ else {
                out[minOf(i, j)] = a.union(out[j])
                out.removeAt(maxOf(i, j))
                i = 0
            }
        }
        return out
    }

    private fun group(lines: List<Box>): List<TextBlock> {
        val left = lines.sortedBy { it.top }.toMutableList()
        val out = mutableListOf<TextBlock>()
        while (left.isNotEmpty()) {
            val part = mutableListOf(left.removeAt(0))
            var grown = true
            while (grown) {
                grown = false
                val box = part.reduce(Box::union)
                val size = part.maxOf { it.height }
                val next = left.firstOrNull { l ->
                    val gap = l.top - box.bottom
                    val near = gap in -size..(size * 13 / 10) && l.height in size * 5 / 10..size * 2
                    near && min(l.right, box.right) - max(l.left, box.left) > min(l.width, box.width) / 2
                }
                if (next != null && part.size < 5) {
                    left.remove(next)
                    part += next
                    grown = true
                }
            }
            out += TextBlock(part.reduce(Box::union), part.map { it.height }.sorted()[part.size / 2])
        }
        return out
    }

    /** The text inside [box] as dark letters on white, about the size that recognition likes. */
    fun page(p: Picture, box: Box, look: Look): Page? {
        val b = Box(max(0, box.left), max(0, box.top), min(p.width, box.right), min(p.height, box.bottom))
        val w = b.width
        val h = b.height
        if (w < 8 || h < 8) return null
        val back = background(p, b)
        val br = back shr 16 and 255; val bg = back shr 8 and 255; val bb = back and 255
        var ink = FloatArray(w * h)
        val histogram = IntArray(256)
        for (y in 0 until h) for (x in 0 until w) {
            val v = p.pixels[(b.top + y) * p.width + b.left + x]
            val d = max(abs((v shr 16 and 255) - br), max(abs((v shr 8 and 255) - bg), abs((v and 255) - bb)))
            ink[y * w + x] = d.toFloat()
            histogram[d]++
        }
        // The strongest 1% of the picture is certainly ink.
        var strong = 255
        var sum = 0
        while (strong > 1 && sum < w * h / 100) sum += histogram[strong--]
        if (strong < 24) return null
        for (i in ink.indices) {
            val v = min(1f, ink[i] / strong)
            ink[i] = if (look.hard) ((v - 0.4f) / 0.25f).coerceIn(0f, 1f) else v
        }
        eraseFrames(ink, w, h)
        val line = lineHeight(ink, w, h)
        if (look.thin > 0f) ink = thin(ink, w, h, (line * look.thin).toInt().coerceIn(1, 4))
        ink = blur(ink, w, h, line * look.blur)
        val scale = (look.lineHeight.toFloat() / line).coerceIn(0.15f, 3f)
        return shrink(ink, w, h, scale, look.stretch)
    }

    /** The last word of the text in [box] when it is a single letter: recognition tends to drop those. */
    fun lastLetter(p: Picture, box: Box, look: Look): Page? {
        val g = page(p, box, look) ?: return null
        val w = g.width
        fun dark(x: Int, y: Int) = (g.gray[y * w + x].toInt() and 255) < 128
        val rows = BooleanArray(g.height) { y -> (0 until w).any { dark(it, y) } }
        var end = g.height - 1
        var top: Int
        while (true) {
            while (end > 0 && !rows[end]) end--
            if (end <= 0) return null
            top = end
            while (top > 0 && rows[top - 1]) top--
            if (end - top + 1 >= look.lineHeight / 2) break
            end = top - 1
        }
        val high = end - top + 1
        val cols = BooleanArray(w) { x -> (top..end).any { dark(x, it) } }
        val left = cols.indexOf(true)
        var right = left
        var gap = 0
        for (x in left until w) {
            if (cols[x]) { right = x; gap = 0 } else if (++gap > high / 4) break
        }
        if (right - left + 1 > high * 3 / 2) return null
        val nw = right - left + 1 + 2 * MARGIN
        val nh = high + 2 * MARGIN
        val out = ByteArray(nw * nh) { -1 }
        for (y in 0 until high) for (x in left..right) out[(y + MARGIN) * nw + x - left + MARGIN] = g.gray[(top + y) * w + x]
        return Page(nw, nh, out, singleLetter = true)
    }

    /** How many color changes a row of [box] has for every line height of width. Letters are busy, buttons and drawings are not. */
    fun density(p: Picture, box: Box, lineHeight: Int): Float {
        val left = max(0, box.left)
        val right = min(p.width, box.right)
        var changes = 0
        var rows = 0
        for (k in 1..7) {
            val y = (box.top + box.height * k / 8).coerceIn(0, p.height - 1)
            var old = p.pixels[y * p.width + left]
            var n = 0
            for (x in left until right) {
                val v = p.pixels[y * p.width + x]
                val d = max(abs((v shr 16 and 255) - (old shr 16 and 255)), max(abs((v shr 8 and 255) - (old shr 8 and 255)), abs((v and 255) - (old and 255))))
                if (d > 60) { n++; old = v }
            }
            if (n > 2) { changes += n; rows++ }
        }
        return if (rows == 0) 0f else changes.toFloat() / rows * lineHeight / max(1, right - left)
    }

    /** The most common color. */
    private fun background(p: Picture, b: Box): Int {
        val count = IntArray(4096)
        val red = LongArray(4096); val green = LongArray(4096); val blue = LongArray(4096)
        for (y in b.top until b.bottom step 2) for (x in b.left until b.right step 2) {
            val v = p.pixels[y * p.width + x]
            val k = (v shr 20 and 15 shl 8) or (v shr 12 and 15 shl 4) or (v shr 4 and 15)
            count[k]++
            red[k] += (v shr 16 and 255).toLong(); green[k] += (v shr 8 and 255).toLong(); blue[k] += (v and 255).toLong()
        }
        val k = count.indices.maxBy { count[it] }
        val n = max(1, count[k])
        return ((red[k] / n).toInt() shl 16) or ((green[k] / n).toInt() shl 8) or (blue[k] / n).toInt()
    }

    /** Straight lines from side to side are borders of the box around the text. */
    private fun eraseFrames(ink: FloatArray, w: Int, h: Int) {
        for (y in 0 until h) {
            var run = 0
            for (x in 0..w) {
                if (x < w && ink[y * w + x] > 0.35f) { run++; continue }
                if (run > w * 7 / 10) for (k in x - run until x) ink[y * w + k] = 0f
                run = 0
            }
        }
        for (x in 0 until w) {
            var n = 0
            for (y in 0 until h) if (ink[y * w + x] > 0.35f) n++
            if (n > h * 8 / 10) for (y in 0 until h) ink[y * w + x] = 0f
        }
    }

    /** Median height of the rows that hold text. */
    private fun lineHeight(ink: FloatArray, w: Int, h: Int): Int {
        val rows = FloatArray(h) { y -> var s = 0f; for (x in 0 until w) if (ink[y * w + x] > 0.5f) s++; s }
        val limit = max(2f, rows.max() * 0.12f)
        val runs = mutableListOf<Int>()
        var run = 0
        for (y in 0..h) if (y < h && rows[y] >= limit) run++ else { if (run >= 6) runs += run; run = 0 }
        if (runs.isEmpty()) return h.coerceIn(10, 120)
        // Thin runs are the tails of letters such as ק and ל, or noise.
        val top = runs.max()
        return runs.filter { it * 2 > top }.sorted().let { it[it.size / 2] }.coerceIn(8, 200)
    }

    /** Takes [r] pixels off every edge of the letters. */
    private fun thin(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val t = FloatArray(src.size)
        for (y in 0 until h) for (x in 0 until w) {
            var m = 1f
            for (xx in max(0, x - r)..min(w - 1, x + r)) m = min(m, src[y * w + xx])
            t[y * w + x] = m
        }
        val o = FloatArray(src.size)
        for (y in 0 until h) for (x in 0 until w) {
            var m = 1f
            for (yy in max(0, y - r)..min(h - 1, y + r)) m = min(m, t[yy * w + x])
            o[y * w + x] = m
        }
        return o
    }

    /** Three box blurs are close enough to a Gaussian one. */
    private fun blur(src: FloatArray, w: Int, h: Int, sigma: Float): FloatArray {
        val r = (sigma - 0.35f).roundToInt()
        if (r < 1) return src
        var a = src
        repeat(3) {
            val t = FloatArray(a.size)
            for (y in 0 until h) {
                var s = 0f
                for (x in -r..r) s += a[y * w + x.coerceIn(0, w - 1)]
                for (x in 0 until w) {
                    t[y * w + x] = s
                    s += a[y * w + min(w - 1, x + r + 1)] - a[y * w + max(0, x - r)]
                }
            }
            val o = FloatArray(a.size)
            val n = 1f / ((2 * r + 1) * (2 * r + 1))
            for (x in 0 until w) {
                var s = 0f
                for (y in -r..r) s += t[y.coerceIn(0, h - 1) * w + x]
                for (y in 0 until h) {
                    o[y * w + x] = s * n
                    s += t[min(h - 1, y + r + 1) * w + x] - t[max(0, y - r) * w + x]
                }
            }
            a = o
        }
        return a
    }

    private fun shrink(ink: FloatArray, w: Int, h: Int, scale: Float, stretch: Float): Page {
        val nw = max(1, (w * scale * stretch).roundToInt())
        val nh = max(1, (h * scale).roundToInt())
        val out = ByteArray((nw + 2 * MARGIN) * (nh + 2 * MARGIN)) { -1 }
        val sx = w.toFloat() / nw
        val sy = h.toFloat() / nh
        for (y in 0 until nh) {
            val y0 = (y * sy).toInt()
            val y1 = max(y0 + 1, min(h, ((y + 1) * sy).toInt()))
            for (x in 0 until nw) {
                val x0 = (x * sx).toInt()
                val x1 = max(x0 + 1, min(w, ((x + 1) * sx).toInt()))
                var s = 0f
                for (yy in y0 until y1) for (xx in x0 until x1) s += ink[yy * w + xx]
                val v = 255 - (s / ((y1 - y0) * (x1 - x0)) * 255).roundToInt()
                out[(y + MARGIN) * (nw + 2 * MARGIN) + x + MARGIN] = v.coerceIn(0, 255).toByte()
            }
        }
        return Page(nw + 2 * MARGIN, nh + 2 * MARGIN, out)
    }

    private const val GAP = 9
    private const val MAX_LETTER = 28
    private const val MARGIN = 14
}

data class TextBlock(val box: Box, val lineHeight: Int)
