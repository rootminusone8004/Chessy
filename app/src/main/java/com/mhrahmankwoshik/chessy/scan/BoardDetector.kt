package com.mhrahmankwoshik.chessy.scan

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Finds a chessboard in a photo or screenshot, whatever its colors, the way a document
 * scanner finds a page: by fitting the board's 8x8 grid to the picture's edges. Along each
 * line of a chessboard's grid the edge flips at every square (light above dark, then dark
 * above light, ...), and flips again from one line to the next; pieces, text and other UI
 * have edges but not that pattern. A candidate outline scores by how strongly its 9 lines
 * each way show the pattern, less how much the lines a square beyond its border do (or it
 * could be a square off). A coarse search over upright
 * outlines is followed by moving each corner until the score stops improving, which also
 * fits a board seen at an angle.
 */
object BoardDetector {

    /** Corners (top-left, top-right, bottom-right, bottom-left) in the input's pixels. */
    class Result(val corners: List<Pt>, val confidence: Double)

    /**
     * [Result.confidence] at or above which the fit is a board rather than some other grid of
     * edges; it compares the grid lines' edge strength with the picture's average.
     */
    const val CONFIDENT = 2.5

    /** A grayscale picture, brightness 0..255. */
    class Luma(val width: Int, val height: Int, val values: FloatArray) {
        operator fun get(x: Int, y: Int) = values[y * width + x]

        /** Bilinear sample; 0 outside the picture. */
        fun sample(x: Double, y: Double): Float {
            val fx = x - 0.5
            val fy = y - 0.5
            if (fx < 0 || fy < 0 || fx > width - 1 || fy > height - 1) return 0f
            val x0 = fx.toInt()
            val y0 = fy.toInt()
            val x1 = min(x0 + 1, width - 1)
            val y1 = min(y0 + 1, height - 1)
            val tx = (fx - x0).toFloat()
            val ty = (fy - y0).toFloat()
            val top = this[x0, y0] * (1 - tx) + this[x1, y0] * tx
            val bottom = this[x0, y1] * (1 - tx) + this[x1, y1] * tx
            return top * (1 - ty) + bottom * ty
        }

        companion object {
            fun of(image: ScanImage) = Luma(
                image.width, image.height,
                FloatArray(image.pixels.size) { (ScanImage.luma(image.pixels[it]) * 255).toFloat() }
            )

            /**
             * A camera frame's brightness plane ([data], [rowStride] bytes a row), cropped to
             * ([left], [top], [width], [height]), shrunk by whole steps to at most about
             * [maxSide] pixels a side, and turned [rotation] degrees clockwise (0, 90, 180 or
             * 270) so it's upright.
             */
            fun fromPlane(
                data: ByteArray, rowStride: Int, left: Int, top: Int, width: Int, height: Int,
                rotation: Int, maxSide: Int
            ): Luma {
                val step = max(1, (max(width, height) + maxSide - 1) / maxSide)
                val w = width / step
                val h = height / step
                fun at(x: Int, y: Int) = (data[(top + y * step) * rowStride + left + x * step].toInt() and 0xFF).toFloat()
                return when (rotation) {
                    90 -> Luma(h, w, FloatArray(w * h) { i -> at(i / h, h - 1 - i % h) })
                    180 -> Luma(w, h, FloatArray(w * h) { i -> at(w - 1 - i % w, h - 1 - i / w) })
                    270 -> Luma(h, w, FloatArray(w * h) { i -> at(w - 1 - i / h, i % h) })
                    else -> Luma(w, h, FloatArray(w * h) { i -> at(i % w, i / w) })
                }
            }
        }
    }

    /** Side, in pixels, of the working copy the grid is fitted on for a taken picture. */
    const val WORK = 480

    /** Smaller working copy for following the board live in the camera preview. */
    const val WORK_LIVE = 240

    /**
     * Detects the board in [image]. [seeds] are outlines to try besides the search's own, such
     * as the camera guide square, in [image]'s pixels. Returns the best fit even when it's
     * not [CONFIDENT]; null only for pictures too small to hold a board.
     */
    fun detect(image: ScanImage, seeds: List<List<Pt>> = emptyList(), work: Int = WORK): Result? =
        detect(Luma.of(image), seeds, work)

    fun detect(luma: Luma, seeds: List<List<Pt>> = emptyList(), work: Int = WORK): Result? {
        val scale = min(1.0, work.toDouble() / max(luma.width, luma.height))
        val small = shrink(luma, scale)
        if (min(small.width, small.height) < 48) return null
        val smooth = blur(small, 1)
        val fine = Edges(blur(gradientX(smooth), 1), blur(gradientY(smooth), 1))
        val coarse = Edges(blur(fine.x, 3), blur(fine.y, 3))
        val minSide = min(small.width, small.height) * MIN_SIDE_FRACTION

        // Upright outlines fit a tilted board poorly, so the best few of every size are first
        // straightened out on a half-size copy, and only the best of those are fitted in full
        val half = Edges(shrink(blur(fine.x, 2), 0.5), shrink(blur(fine.y, 2), 0.5))
        val candidates = coarseSearch(half, minSide * 0.5)
            .map { refine(half, it, minSide * 0.5, maxRounds = 30, samples = 16) }
            .sortedByDescending { score(half, it, 24) }
            .take(FINALISTS)
            .map { q -> q.map { Pt(it.x * 2, it.y * 2) } } +
            seeds.map { q -> q.map { Pt(it.x * scale, it.y * scale) } }

        var best: List<Pt>? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (candidate in candidates) {
            val roughly = refine(coarse, candidate, minSide)
            val fitted = hopSquares(fine, refine(fine, roughly, minSide), minSide)
            val s = score(fine, fitted, 48)
            if (s > bestScore) {
                bestScore = s
                best = fitted
            }
        }
        val corners = best ?: return null
        val mean = ((fine.x.values.sumOf { kotlin.math.abs(it).toDouble() } + fine.y.values.sumOf { kotlin.math.abs(it).toDouble() }) /
            (2.0 * fine.x.values.size)).coerceAtLeast(1e-3)
        val inner = innerStrength(fine, corners)
        return Result(corners.map { Pt(it.x / scale, it.y / scale) }, inner / mean)
    }

    /** Outlines fitted in full after the half-size round. */
    private const val FINALISTS = 3

    /** Smallest board side the search considers, as a share of the picture's shorter side. */
    private const val MIN_SIDE_FRACTION = 0.2

    // region Scoring

    /**
     * Signed brightness changes: [x] from left to right (edges of vertical lines), [y] from top
     * to bottom (edges of horizontal lines).
     */
    private class Edges(val x: Luma, val y: Luma) {
        val width get() = x.width
        val height get() = x.height
    }

    /**
     * The checkered pattern along grid line [k]: the edge across the line, its sign flipped on
     * every other square. Large (either sign) on a board's grid line, near 0 elsewhere.
     */
    private fun lineAlternation(e: Edges, p: Perspective, k: Int, horizontal: Boolean, samples: Int): Double {
        val g = if (horizontal) e.y else e.x
        val c = k / 8.0
        var sum = 0.0
        for (i in 0 until samples) {
            val t = (i + 0.5) / samples
            val pt = if (horizontal) p.map(t, c) else p.map(c, t)
            val v = g.sample(pt.x, pt.y)
            sum += if ((t * 8).toInt() % 2 == 0) v else -v
        }
        return sum / samples
    }

    /**
     * Per direction, how strongly the 9 grid lines together show the board's pattern (each
     * line's sign flipped from the last, as the squares' colors are), less the lines a square
     * beyond the border.
     */
    private fun score(g: Edges, quad: List<Pt>, samples: Int): Double {
        val p = Perspective(quad)
        var s = 0.0
        for (horizontal in booleanArrayOf(true, false)) {
            var pattern = 0.0
            for (k in 0..8) {
                val a = lineAlternation(g, p, k, horizontal, samples)
                pattern += if (k % 2 == 0) a else -a
            }
            s += kotlin.math.abs(pattern)
            s -= OUTSIDE_WEIGHT * (
                kotlin.math.abs(lineAlternation(g, p, -1, horizontal, samples)) +
                    kotlin.math.abs(lineAlternation(g, p, 9, horizontal, samples))
                )
        }
        return s
    }

    private const val OUTSIDE_WEIGHT = 1.5

    /** Mean strength of the pattern per inner line, for [Result.confidence]. */
    private fun innerStrength(g: Edges, quad: List<Pt>): Double {
        val p = Perspective(quad)
        var s = 0.0
        for (horizontal in booleanArrayOf(true, false)) {
            var pattern = 0.0
            for (k in 1..7) {
                val a = lineAlternation(g, p, k, horizontal, 48)
                pattern += if (k % 2 == 0) a else -a
            }
            s += kotlin.math.abs(pattern)
        }
        return s / 14
    }

    // endregion

    // region Search

    /**
     * Running sums of the edges along each row (of [Edges.y], for horizontal lines) and down
     * each column (of [Edges.x], for vertical lines), so an upright line's pattern costs a
     * handful of lookups instead of sampling it point by point.
     */
    private class LineSums(g: Edges) {
        private val w = g.width
        private val h = g.height
        private val rows = DoubleArray((w + 1) * h)
        private val cols = DoubleArray((h + 1) * w)

        init {
            for (y in 0 until h) for (x in 0 until w) rows[y * (w + 1) + x + 1] = rows[y * (w + 1) + x] + g.y[x, y]
            for (x in 0 until w) for (y in 0 until h) cols[x * (h + 1) + y + 1] = cols[x * (h + 1) + y] + g.x[x, y]
        }

        /** [lineAlternation] of the horizontal line at [y] from [x0] to [x1]. */
        fun row(y: Double, x0: Double, x1: Double): Double {
            val r = y.toInt()
            if (r < 0 || r >= h) return 0.0
            return alternate(x0, x1, w) { rows[r * (w + 1) + it] }
        }

        /** [lineAlternation] of the vertical line at [x] from [y0] to [y1]. */
        fun col(x: Double, y0: Double, y1: Double): Double {
            val c = x.toInt()
            if (c < 0 || c >= w) return 0.0
            return alternate(y0, y1, h) { cols[c * (h + 1) + it] }
        }

        private inline fun alternate(a: Double, b: Double, n: Int, prefix: (Int) -> Double): Double {
            var sum = 0.0
            var prev = prefix(a.toInt().coerceIn(0, n))
            for (j in 1..8) {
                val next = prefix((a + (b - a) * j / 8).toInt().coerceIn(0, n))
                sum += if (j % 2 == 1) next - prev else prev - next
                prev = next
            }
            return sum / (b - a)
        }
    }

    /** [score] for an upright outline, from [LineSums]. */
    private fun uprightScore(sums: LineSums, left: Double, top: Double, w: Double, h: Double): Double {
        var horizontal = 0.0
        var vertical = 0.0
        for (k in 0..8) {
            val sign = if (k % 2 == 0) 1 else -1
            horizontal += sign * sums.row(top + h * k / 8, left, left + w)
            vertical += sign * sums.col(left + w * k / 8, top, top + h)
        }
        val outside = sums.row(top - h / 8, left, left + w).let { kotlin.math.abs(it) } +
            sums.row(top + h * 9 / 8, left, left + w).let { kotlin.math.abs(it) } +
            sums.col(left - w / 8, top, top + h).let { kotlin.math.abs(it) } +
            sums.col(left + w * 9 / 8, top, top + h).let { kotlin.math.abs(it) }
        return kotlin.math.abs(horizontal) + kotlin.math.abs(vertical) - OUTSIDE_WEIGHT * outside
    }

    /** The best few upright outlines, of every size and a range of aspect ratios. */
    private fun coarseSearch(g: Edges, minSide: Double): List<List<Pt>> {
        val sums = LineSums(g)

        /** An upright outline: left, top, width, height, and its score. */
        class Box(val left: Double, val top: Double, val w: Double, val h: Double, val score: Double) {
            val cx get() = left + w / 2
            val cy get() = top + h / 2
            val side get() = w
        }

        // Only the best few of each size range are needed: keep a short list per range as we go
        val perBand = mutableMapOf<Int, java.util.PriorityQueue<Box>>()
        val maxSide = min(g.width, g.height).toDouble()
        var side = minSide
        while (side <= maxSide) {
            val band = (kotlin.math.ln(side / minSide) / kotlin.math.ln(1.25)).toInt()
            val best = perBand.getOrPut(band) { java.util.PriorityQueue(BAND_POOL + 1, compareBy<Box> { it.score }) }
            for (aspect in doubleArrayOf(0.8, 0.9, 1.0, 1.1)) {
                val w = side
                val h = side * aspect
                if (h > g.height) continue
                val step = max(1.0, side / 12)
                var top = 0.0
                while (top + h <= g.height) {
                    var left = 0.0
                    while (left + w <= g.width) {
                        val score = uprightScore(sums, left, top, w, h)
                        if (best.size < BAND_POOL || score > best.peek().score) {
                            best.add(Box(left, top, w, h, score))
                            if (best.size > BAND_POOL) best.poll()
                        }
                        left += step
                    }
                    top += step
                }
            }
            side *= 1.06
        }
        // From each size range, the best two that aren't near-duplicates of a better one, so
        // small patches of busy edges can't crowd out a large board that fits less well upright
        val kept = mutableListOf<Box>()
        for (pool in perBand.values) {
            val chosen = mutableListOf<Box>()
            for (box in pool.sortedByDescending { it.score }) {
                val duplicate = (kept + chosen).any {
                    hypot(it.cx - box.cx, it.cy - box.cy) < it.side / 4 && it.side / box.side in 0.8..1.25
                }
                if (!duplicate) chosen.add(box)
                if (chosen.size == 2) break
            }
            kept.addAll(chosen)
        }
        return kept.map { listOf(Pt(it.left, it.top), Pt(it.left + it.w, it.top), Pt(it.left + it.w, it.top + it.h), Pt(it.left, it.top + it.h)) }
    }

    /** Best upright outlines remembered per size range during the search. */
    private const val BAND_POOL = 40

    /** Moves corners, the whole outline and its size, a step at a time, while the score improves. */
    private fun refine(g: Edges, start: List<Pt>, minSide: Double, maxRounds: Int = 400, samples: Int = 32): List<Pt> {
        var quad = start
        var best = score(g, quad, samples)
        var step = sides(quad).max() / 16
        var rounds = 0
        while (step >= 0.4 && rounds < maxRounds) {
            rounds++
            var improved = false
            for (move in moves(quad, step)) {
                if (!valid(move, g, minSide)) continue
                val s = score(g, move, samples)
                if (s > best) {
                    best = s
                    quad = move
                    improved = true
                }
            }
            if (!improved) step /= 2
        }
        return quad
    }

    /**
     * The pattern repeats from square to square, so a fit can lock on one square off the
     * board, too far for [refine]'s small steps to leave. Tries the grid moved a whole square
     * each way (following the perspective) and keeps any that scores better.
     */
    private fun hopSquares(g: Edges, start: List<Pt>, minSide: Double): List<Pt> {
        var quad = start
        var best = score(g, quad, 48)
        repeat(8) {
            val p = Perspective(quad)
            val hops = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1).map { (di, dj) ->
                val du = di / 8.0
                val dv = dj / 8.0
                listOf(p.map(du, dv), p.map(1 + du, dv), p.map(1 + du, 1 + dv), p.map(du, 1 + dv))
            }
            // A hop is already on the grid, so its score as it stands says whether it's worth fitting
            val hop = hops.filter { valid(it, g, minSide) }.maxByOrNull { score(g, it, 32) } ?: return quad
            if (score(g, hop, 32) <= best * 0.9) return quad
            val fitted = refine(g, hop, minSide, maxRounds = 60)
            val s = score(g, fitted, 48)
            if (s <= best) return quad
            best = s
            quad = fitted
        }
        return quad
    }

    private fun moves(quad: List<Pt>, step: Double): List<List<Pt>> = buildList {
        for (c in 0..3) {
            for ((dx, dy) in listOf(step to 0.0, -step to 0.0, 0.0 to step, 0.0 to -step)) {
                add(quad.mapIndexed { i, p -> if (i == c) Pt(p.x + dx, p.y + dy) else p })
            }
        }
        for ((dx, dy) in listOf(step to 0.0, -step to 0.0, 0.0 to step, 0.0 to -step)) {
            add(quad.map { Pt(it.x + dx, it.y + dy) })
        }
        val cx = quad.sumOf { it.x } / 4
        val cy = quad.sumOf { it.y } / 4
        val size = sides(quad).average()
        for (f in doubleArrayOf(1 + step / size, 1 - step / size)) {
            add(quad.map { Pt(cx + (it.x - cx) * f, cy + (it.y - cy) * f) })
        }
    }

    private fun sides(quad: List<Pt>) = (0..3).map { i ->
        val a = quad[i]
        val b = quad[(i + 1) % 4]
        hypot(a.x - b.x, a.y - b.y)
    }

    /** Convex, not too small, and not far outside the picture. */
    private fun valid(quad: List<Pt>, g: Edges, minSide: Double): Boolean {
        if (sides(quad).any { it < minSide }) return false
        val margin = 0.05 * max(g.width, g.height)
        if (quad.any { it.x < -margin || it.y < -margin || it.x > g.width + margin || it.y > g.height + margin }) return false
        var sign = 0
        for (i in 0..3) {
            val a = quad[i]
            val b = quad[(i + 1) % 4]
            val c = quad[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    // endregion

    // region Image helpers

    /** Area-averaged resize by [scale] (at most 1). */
    private fun shrink(src: Luma, scale: Double): Luma {
        if (scale >= 1.0) return src
        val w = max(1, (src.width * scale).toInt())
        val h = max(1, (src.height * scale).toInt())
        val out = FloatArray(w * h)
        val counts = IntArray(w * h)
        for (y in 0 until src.height) {
            val ty = min(h - 1, (y * scale).toInt())
            for (x in 0 until src.width) {
                val i = ty * w + min(w - 1, (x * scale).toInt())
                out[i] += src[x, y]
                counts[i]++
            }
        }
        for (i in out.indices) if (counts[i] > 0) out[i] /= counts[i]
        return Luma(w, h, out)
    }

    /** Box blur of the given radius, horizontally then vertically. */
    private fun blur(src: Luma, radius: Int): Luma {
        fun pass(input: FloatArray, horizontal: Boolean): FloatArray {
            val out = FloatArray(input.size)
            val w = src.width
            val h = src.height
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var sum = 0f
                    var n = 0
                    for (d in -radius..radius) {
                        val xx = if (horizontal) x + d else x
                        val yy = if (horizontal) y else y + d
                        if (xx in 0 until w && yy in 0 until h) {
                            sum += input[yy * w + xx]
                            n++
                        }
                    }
                    out[y * w + x] = sum / n
                }
            }
            return out
        }
        return Luma(src.width, src.height, pass(pass(src.values, true), false))
    }

    /** Left-to-right brightness change (central differences), signed. */
    private fun gradientX(src: Luma): Luma {
        val out = FloatArray(src.width * src.height)
        for (y in 0 until src.height) for (x in 1 until src.width - 1) {
            out[y * src.width + x] = src[x + 1, y] - src[x - 1, y]
        }
        return Luma(src.width, src.height, out)
    }

    /** Top-to-bottom brightness change (central differences), signed. */
    private fun gradientY(src: Luma): Luma {
        val out = FloatArray(src.width * src.height)
        for (y in 1 until src.height - 1) for (x in 0 until src.width) {
            out[y * src.width + x] = src[x, y + 1] - src[x, y - 1]
        }
        return Luma(src.width, src.height, out)
    }

    // endregion
}
