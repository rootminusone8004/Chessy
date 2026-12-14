package com.mhrahmankwoshik.chessy.scan

/**
 * Finds a lichess or chess.com board (default themes) in a screenshot by its square colors.
 * Photos of a screen shift colors too much for this to be reliable, so it is only a first
 * guess there and the user drags the corners onto the board.
 */
object BoardFinder {

    /** Light and dark square colors of a board theme. */
    data class Palette(val name: String, val light: Int, val dark: Int)

    val PALETTES = listOf(
        Palette("lichess", ScanImage.rgb(0xF0, 0xD9, 0xB5), ScanImage.rgb(0xB5, 0x88, 0x63)),
        Palette("chess.com", ScanImage.rgb(0xEB, 0xEC, 0xD0), ScanImage.rgb(0x73, 0x95, 0x52))
    )

    private const val TOLERANCE2 = 32 * 32

    /**
     * Corners (top-left, top-right, bottom-right, bottom-left) of the board, or null if no
     * board-sized checkered area in a known palette is found.
     */
    fun find(image: ScanImage): List<Pt>? {
        // Work on a grid of at most ~600 samples a side
        val step = maxOf(1, maxOf(image.width, image.height) / 600)
        val cols = image.width / step
        val rows = image.height / step
        var best: List<Pt>? = null
        var bestArea = 0.0
        for (palette in PALETTES) {
            val rowCounts = IntArray(rows)
            val colCounts = IntArray(cols)
            for (j in 0 until rows) {
                for (i in 0 until cols) {
                    val px = image[i * step, j * step]
                    if (ScanImage.distance2(px, palette.light) <= TOLERANCE2 ||
                        ScanImage.distance2(px, palette.dark) <= TOLERANCE2
                    ) {
                        rowCounts[j]++
                        colCounts[i]++
                    }
                }
            }
            val rowSpan = span(rowCounts) ?: continue
            val colSpan = span(colCounts) ?: continue
            val w = (colSpan.last - colSpan.first + 1).toDouble()
            val h = (rowSpan.last - rowSpan.first + 1).toDouble()
            if (w < 64.0 / step || h < 64.0 / step) continue
            if (w / h !in 0.85..1.18) continue
            val area = w * h
            if (area > bestArea) {
                bestArea = area
                val left = colSpan.first * step.toDouble()
                val top = rowSpan.first * step.toDouble()
                val right = (colSpan.last + 1) * step.toDouble()
                val bottom = (rowSpan.last + 1) * step.toDouble()
                best = listOf(Pt(left, top), Pt(right, top), Pt(right, bottom), Pt(left, bottom))
            }
        }
        return best
    }

    /**
     * The longest run of rows (or columns) that are mostly board: each crosses the board, so
     * it holds a large share of board-colored samples. Short gaps (a row of piece bodies) are
     * bridged.
     */
    private fun span(counts: IntArray): IntRange? {
        val max = counts.maxOrNull() ?: return null
        if (max < 16) return null
        val threshold = max * 0.35
        var bestStart = -1
        var bestEnd = -1
        var start = -1
        var lastHit = -1
        val maxGap = counts.size / 40 + 1
        for (i in counts.indices) {
            if (counts[i] >= threshold) {
                if (start < 0 || i - lastHit > maxGap) start = i
                lastHit = i
                if (lastHit - start > bestEnd - bestStart) {
                    bestStart = start
                    bestEnd = lastHit
                }
            }
        }
        return if (bestStart < 0) null else bestStart..bestEnd
    }
}
