package com.mhrahmankwoshik.chessy.scan

import kotlin.math.floor

/** An image as packed ARGB pixels, row by row: plain Kotlin so recognition runs in unit tests. */
class ScanImage(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height)) {
    init {
        require(width > 0 && height > 0 && pixels.size == width * height) { "Bad image size" }
    }

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x]

    operator fun set(x: Int, y: Int, argb: Int) {
        pixels[y * width + x] = argb
    }

    /** Bilinear sample at (x, y) in pixel coordinates (pixel centers at +0.5), clamped to the edges. */
    fun sample(x: Double, y: Double): Int {
        val fx = (x - 0.5).coerceIn(0.0, width - 1.0)
        val fy = (y - 0.5).coerceIn(0.0, height - 1.0)
        val x0 = floor(fx).toInt()
        val y0 = floor(fy).toInt()
        val x1 = minOf(x0 + 1, width - 1)
        val y1 = minOf(y0 + 1, height - 1)
        val tx = fx - x0
        val ty = fy - y0
        fun channel(shift: Int): Int {
            fun c(px: Int) = (px shr shift) and 0xFF
            val top = c(this[x0, y0]) * (1 - tx) + c(this[x1, y0]) * tx
            val bottom = c(this[x0, y1]) * (1 - tx) + c(this[x1, y1]) * tx
            return (top * (1 - ty) + bottom * ty + 0.5).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    companion object {
        fun red(argb: Int) = (argb shr 16) and 0xFF
        fun green(argb: Int) = (argb shr 8) and 0xFF
        fun blue(argb: Int) = argb and 0xFF
        fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

        /** Relative luminance, 0..1. */
        fun luma(argb: Int) = (0.299 * red(argb) + 0.587 * green(argb) + 0.114 * blue(argb)) / 255.0

        /** Squared RGB distance between two colors. */
        fun distance2(a: Int, b: Int): Int {
            val dr = red(a) - red(b)
            val dg = green(a) - green(b)
            val db = blue(a) - blue(b)
            return dr * dr + dg * dg + db * db
        }
    }
}

/** A point in image pixel coordinates. */
data class Pt(val x: Double, val y: Double)

/**
 * The projective transform taking the unit square to a quadrilateral, so a board photographed
 * at an angle can be straightened. Corners go top-left, top-right, bottom-right, bottom-left
 * (Heckbert's square-to-quad mapping).
 */
class Perspective(corners: List<Pt>) {
    private val a: Double
    private val b: Double
    private val c: Double
    private val d: Double
    private val e: Double
    private val f: Double
    private val g: Double
    private val h: Double

    init {
        require(corners.size == 4) { "Need four corners" }
        val (p0, p1, p2, p3) = corners
        val dx1 = p1.x - p2.x
        val dx2 = p3.x - p2.x
        val dx3 = p0.x - p1.x + p2.x - p3.x
        val dy1 = p1.y - p2.y
        val dy2 = p3.y - p2.y
        val dy3 = p0.y - p1.y + p2.y - p3.y
        val det = dx1 * dy2 - dx2 * dy1
        if (det == 0.0) {
            g = 0.0
            h = 0.0
        } else {
            g = (dx3 * dy2 - dx2 * dy3) / det
            h = (dx1 * dy3 - dx3 * dy1) / det
        }
        a = p1.x - p0.x + g * p1.x
        b = p3.x - p0.x + h * p3.x
        c = p0.x
        d = p1.y - p0.y + g * p1.y
        e = p3.y - p0.y + h * p3.y
        f = p0.y
    }

    /** Maps (u, v) in the unit square to image coordinates. */
    fun map(u: Double, v: Double): Pt {
        val w = g * u + h * v + 1
        return Pt((a * u + b * v + c) / w, (d * u + e * v + f) / w)
    }

    companion object {
        /**
         * Straightens the quadrilateral [corners] of [image] into a [size] x [size] image. Each
         * output pixel averages a grid of samples over the area it covers, so shrinking a large
         * photo smooths sensor noise and screen moiré instead of aliasing them into blotches.
         */
        fun warp(image: ScanImage, corners: List<Pt>, size: Int): ScanImage {
            val p = Perspective(corners)
            // Samples per output pixel side: about one per source pixel covered
            val longestEdge = (0..3).maxOf { i ->
                val a = corners[i]
                val b = corners[(i + 1) % 4]
                kotlin.math.hypot(a.x - b.x, a.y - b.y)
            }
            val n = kotlin.math.ceil(longestEdge / size).toInt().coerceIn(1, 6)
            val out = ScanImage(size, size)
            for (j in 0 until size) {
                for (i in 0 until size) {
                    var r = 0
                    var g = 0
                    var b = 0
                    for (sy in 0 until n) {
                        for (sx in 0 until n) {
                            val pt = p.map((i + (sx + 0.5) / n) / size, (j + (sy + 0.5) / n) / size)
                            val c = image.sample(pt.x, pt.y)
                            r += ScanImage.red(c); g += ScanImage.green(c); b += ScanImage.blue(c)
                        }
                    }
                    val count = n * n
                    out[i, j] = ScanImage.rgb(r / count, g / count, b / count)
                }
            }
            return out
        }
    }
}
