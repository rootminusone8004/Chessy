package com.mhrahmankwoshik.chessy.scan

import com.mhrahmankwoshik.chessy.data.model.Piece
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.data.model.PieceType
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.sqrt

/**
 * Reads the pieces off a straightened board image. Each square's background is estimated
 * from its edge, the piece silhouette is what the background can't flood into from the edge,
 * and the silhouette plus its shading is matched against a [PieceStyle] learned from a
 * picture of the starting position in the same theme.
 */
object BoardScanner {

    /** Side of one square in the straightened board image. */
    const val CELL = 32

    /** Side of the straightened board image. */
    const val BOARD = CELL * 8

    /** Analysed area of a square: inset from its edge, past most coordinate labels and borders. */
    private const val INSET = 3
    private const val REGION = CELL - 2 * INSET // 26
    const val GRID = REGION / 2 // 13 feature cells a side

    /** Share of the square's center a piece must cover; coordinate labels sit in the corners. */
    private const val MIN_CENTER_COVERAGE = 0.10

    /** Share of the square's center that edges must cover to count as a piece. */
    private const val MIN_CENTER_EDGES = 0.06

    /** Edges are brightness changes this many times the background's typical change, and at least [MIN_EDGE]. */
    private const val EDGE_OVER_NOISE = 3f
    private const val MIN_EDGE = 14f

    /** Squares whose look may disagree with the starting position when learning from it. */
    private const val MAX_LEARN_MISMATCHES = 6

    /** Feature length: silhouette grid, shading grid, then edge grid. */
    const val FEATURE_SIZE = GRID * GRID * 3

    /**
     * How grainy the board is: the median pixel-to-pixel ripple (second difference of
     * brightness, 0..255) along the squares' edge bands, where there is plain background.
     * Clean screenshots measure about 0; photos of a screen with moiré measure high.
     */
    fun noiseLevel(board: ScanImage): Double {
        val values = mutableListOf<Double>()
        for (row in 0..7) {
            for (file in 0..7) {
                val x0 = file * CELL
                val y0 = row * CELL
                for (y in listOf(y0 + 1, y0 + CELL - 2)) {
                    for (x in x0 + 3 until x0 + CELL - 3) {
                        val l = ScanImage.luma(board[x, y]) * 255
                        val left = ScanImage.luma(board[x - 1, y]) * 255
                        val right = ScanImage.luma(board[x + 1, y]) * 255
                        values.add(kotlin.math.abs(2 * l - left - right))
                    }
                }
            }
        }
        values.sort()
        return values[values.size / 2]
    }

    /**
     * [noiseLevel] above which a board is [smooth]ed. Screenshots measure 0 and ordinary photos
     * about 3; screen moiré starts to confuse the reader at about 15.
     */
    private const val SMOOTH_ABOVE_NOISE = 10.0

    /**
     * Light smoothing (a 1-2-1 kernel each way) that removes what's left of screen moiré and
     * sensor noise after straightening. Only for grainy pictures: piece outlines are about a
     * pixel wide here, and blurring them on clean pictures lets the background leak into pieces.
     */
    fun smooth(board: ScanImage): ScanImage {
        fun pass(src: ScanImage, dx: Int, dy: Int): ScanImage {
            val out = ScanImage(src.width, src.height)
            for (y in 0 until src.height) {
                for (x in 0 until src.width) {
                    val a = src[(x - dx).coerceIn(0, src.width - 1), (y - dy).coerceIn(0, src.height - 1)]
                    val b = src[x, y]
                    val c = src[(x + dx).coerceIn(0, src.width - 1), (y + dy).coerceIn(0, src.height - 1)]
                    fun ch(f: (Int) -> Int) = (f(a) + 2 * f(b) + f(c) + 2) / 4
                    out[x, y] = ScanImage.rgb(ch(ScanImage::red), ch(ScanImage::green), ch(ScanImage::blue))
                }
            }
            return out
        }
        return pass(pass(board, 1, 0), 0, 1)
    }

    /** Brightness the light and dark squares are mapped to by [normalize]. */
    private const val LIGHT_TARGET = 215.0
    private const val DARK_TARGET = 125.0

    /**
     * Evens out brightness and contrast square by square, the way a document scanner flattens
     * uneven lighting: each square's own background is mapped to a fixed brightness for its
     * color, and its neighbors' (the other color) to the other one. A board that fades across
     * the screen, a bright corner, or a last-move highlight then all look alike, and faint
     * outlines in washed-out areas get their contrast back. The same line is used for all
     * three channels, so colors keep their hue.
     */
    fun normalize(board: ScanImage): ScanImage {
        // Each square's background brightness, from its edge band, where pieces rarely reach
        val bg = Array(8) { row -> DoubleArray(8) { file -> edgeBandLuma(board, file, row) } }
        val out = ScanImage(board.width, board.height)
        for (row in 0..7) {
            for (file in 0..7) {
                val own = bg[row][file]
                val others = listOfNotNull(
                    bg.getOrNull(row - 1)?.get(file), bg.getOrNull(row + 1)?.get(file),
                    bg[row].getOrNull(file - 1), bg[row].getOrNull(file + 1)
                ).sorted()
                val other = others[others.size / 2]
                val lightSquare = (file + row) % 2 == 0
                val ownTarget = if (lightSquare) LIGHT_TARGET else DARK_TARGET
                val otherTarget = if (lightSquare) DARK_TARGET else LIGHT_TARGET
                var gain = if (kotlin.math.abs(own - other) >= 8) {
                    (ownTarget - otherTarget) / (own - other)
                } else {
                    ownTarget / own.coerceAtLeast(1.0) // squares barely differ: even out exposure only
                }
                // A neighbor brighter than a light square (or darker than a dark one) is a misfit
                if (gain <= 0) gain = ownTarget / own.coerceAtLeast(1.0)
                gain = gain.coerceIn(0.3, 6.0)
                val offset = ownTarget - gain * own
                fun map(v: Int) = (v * gain + offset).toInt().coerceIn(0, 255)
                for (y in row * CELL until (row + 1) * CELL) {
                    for (x in file * CELL until (file + 1) * CELL) {
                        val px = board[x, y]
                        out[x, y] = ScanImage.rgb(map(ScanImage.red(px)), map(ScanImage.green(px)), map(ScanImage.blue(px)))
                    }
                }
            }
        }
        return out
    }

    /** Median brightness (0..255) of the band just inside a square's edge. */
    private fun edgeBandLuma(board: ScanImage, file: Int, row: Int): Double {
        val x0 = file * CELL
        val y0 = row * CELL
        val values = ArrayList<Double>(4 * CELL)
        for (k in 2 until CELL - 2) {
            values.add(ScanImage.luma(board[x0 + k, y0 + 1]) * 255)
            values.add(ScanImage.luma(board[x0 + k, y0 + CELL - 2]) * 255)
            values.add(ScanImage.luma(board[x0 + 1, y0 + k]) * 255)
            values.add(ScanImage.luma(board[x0 + CELL - 2, y0 + k]) * 255)
        }
        values.sort()
        return values[values.size / 2]
    }

    /**
     * What one square of a [prepare]d board looks like: null when it seems empty, unless
     * [force] (the caller knows a piece is there).
     */
    fun squareFeature(board: ScanImage, file: Int, row: Int, force: Boolean = false): FloatArray? {
        val x0 = file * CELL + INSET
        val y0 = row * CELL + INSET
        val n = REGION
        val px = IntArray(n * n) { board[x0 + it % n, y0 + it / n] }

        // Background: per-channel median of the region's border pixels
        val border = buildList {
            for (i in 0 until n) {
                add(px[i]); add(px[(n - 1) * n + i]); add(px[i * n]); add(px[i * n + n - 1])
            }
        }
        fun median(shift: Int) = border.map { (it shr shift) and 0xFF }.sorted()[border.size / 2]
        val bg = ScanImage.rgb(median(16), median(8), median(0))
        // Tolerance grows with the border's own noise (photos), within limits
        val spread = border.map { sqrt(ScanImage.distance2(it, bg).toDouble()) }.sorted()[border.size * 3 / 4]
        val tol = (spread * 2.5).coerceIn(28.0, 70.0)
        val tol2 = tol * tol

        // Edges: brightness changes stronger than the background's own noise. On a washed-out
        // photo a white piece on a light square is little more than a faint outline, close to
        // the square's color, so edges (thickened a pixel to close gaps) also stop the flood
        val luma = FloatArray(n * n) { (ScanImage.luma(px[it]) * 255).toFloat() }
        val grad = FloatArray(n * n)
        for (y in 1 until n - 1) for (x in 1 until n - 1) {
            val i = y * n + x
            grad[i] = kotlin.math.abs(luma[i + 1] - luma[i - 1]) + kotlin.math.abs(luma[i + n] - luma[i - n])
        }
        val bandGrad = buildList {
            for (k in 1 until n - 1) { add(grad[n + k]); add(grad[(n - 2) * n + k]); add(grad[k * n + 1]); add(grad[k * n + n - 2]) }
        }.sorted()
        val edgeThreshold = maxOf(MIN_EDGE, EDGE_OVER_NOISE * bandGrad[bandGrad.size * 3 / 4])
        val edge = BooleanArray(n * n)
        for (y in 1 until n - 1) for (x in 1 until n - 1) {
            if (grad[y * n + x] > edgeThreshold) {
                for (dy in -1..1) for (dx in -1..1) edge[(y + dy) * n + x + dx] = true
            }
        }

        /** Floods the background in from the border; what it can't reach is the piece. */
        fun flood(stopAtEdges: Boolean): BooleanArray {
            val isBackground = BooleanArray(n * n)
            val queue = ArrayDeque<Int>()
            fun visit(i: Int) {
                if (!isBackground[i] && !(stopAtEdges && edge[i]) && ScanImage.distance2(px[i], bg) <= tol2) {
                    isBackground[i] = true
                    queue.add(i)
                }
            }
            for (i in 0 until n) {
                visit(i); visit((n - 1) * n + i); visit(i * n); visit(i * n + n - 1)
            }
            while (queue.isNotEmpty()) {
                val i = queue.removeFirst()
                val x = i % n
                val y = i / n
                if (x > 0) visit(i - 1)
                if (x < n - 1) visit(i + 1)
                if (y > 0) visit(i - n)
                if (y < n - 1) visit(i + n)
            }
            if (stopAtEdges) {
                // The edges were thickened to close gaps; peel the background-colored halo that
                // adds on the outside back off, so the silhouette keeps its true shape
                val halo = (0 until n * n).filter { i ->
                    if (isBackground[i] || !edge[i] || ScanImage.distance2(px[i], bg) > tol2) return@filter false
                    val x = i % n
                    val y = i / n
                    (x > 0 && isBackground[i - 1]) || (x < n - 1 && isBackground[i + 1]) ||
                        (y > 0 && isBackground[i - n]) || (y < n - 1 && isBackground[i + n])
                }
                halo.forEach { isBackground[it] = true }
            }
            return isBackground
        }

        val c0 = n / 4
        val c1 = n - n / 4
        val centerArea = (c1 - c0) * (c1 - c0)
        fun centerCoverage(isBackground: BooleanArray): Int {
            var count = 0
            for (y in c0 until c1) for (x in c0 until c1) if (!isBackground[y * n + x]) count++
            return count
        }
        var centerEdges = 0
        for (y in c0 until c1) for (x in c0 until c1) if (grad[y * n + x] > edgeThreshold) centerEdges++

        // The plain flood reads clearly drawn pieces. When it leaks into a piece through a faint
        // outline, flood again stopping at edges. Empty unless one of them finds a silhouette
        // in the center, or the center has edges.
        var isBackground = flood(stopAtEdges = false)
        if (centerCoverage(isBackground) < MIN_CENTER_COVERAGE * centerArea) {
            val walled = flood(stopAtEdges = true)
            val occupied = centerCoverage(walled) >= MIN_CENTER_COVERAGE * centerArea ||
                centerEdges >= MIN_CENTER_EDGES * centerArea
            if (!occupied && !force) return null
            if (occupied) isBackground = walled
        }

        val feature = FloatArray(FEATURE_SIZE)
        for (gy in 0 until GRID) {
            for (gx in 0 until GRID) {
                var count = 0
                var lumaSum = 0.0
                for (dy in 0..1) for (dx in 0..1) {
                    val i = (gy * 2 + dy) * n + gx * 2 + dx
                    if (!isBackground[i]) count++
                    lumaSum += ScanImage.luma(px[i])
                }
                val cell = gy * GRID + gx
                feature[cell] = count / 4f
                // Shading of the whole cell, whatever the silhouette: a washed-out white piece
                // whose outline wasn't found still reads as light, not as missing (dark)
                feature[GRID * GRID + cell] = (lumaSum / 4).toFloat()
                // Edges: a faint outline that neither flood made a silhouette of still shows here
                var edgeSum = 0f
                for (dy in 0..1) for (dx in 0..1) edgeSum += grad[(gy * 2 + dy) * n + gx * 2 + dx]
                feature[2 * GRID * GRID + cell] = (edgeSum / 4 / EDGE_SCALE).coerceAtMost(1f)
            }
        }
        return feature
    }

    /** Edge strength (sum of brightness steps across and down, 0..510) that counts as a full 1 in features. */
    private const val EDGE_SCALE = 120f

    /** Evens out a straightened board for reading: smoothed if grainy, then [normalize]d. */
    fun prepare(board: ScanImage): ScanImage =
        normalize(if (noiseLevel(board) > SMOOTH_ABOVE_NOISE) smooth(board) else board)

    /**
     * Reads every square by its nearest learned example, empty squares included, so faint
     * pieces are told from empty squares by how this theme's empty squares actually look
     * rather than by fixed thresholds.
     */
    fun read(board: ScanImage, style: PieceStyle): Array<Array<Piece?>> {
        val normalized = prepare(board)
        return Array(8) { row -> Array(8) { file -> style.classify(squareFeature(normalized, file, row, force = true)!!, light = (row + file) % 2 == 0) } }
    }

    /**
     * Whether the image shows the board from Black's side: White's pieces sit mostly in the
     * top half, judged by where the kings are, else by where each color's pieces are.
     */
    fun looksFlipped(pieces: Array<Array<Piece?>>): Boolean {
        fun rowOf(piece: Piece) = pieces.indices.firstOrNull { r -> pieces[r].any { it == piece } }
        val whiteKing = rowOf(Piece(PieceType.KING, PieceColor.WHITE))
        val blackKing = rowOf(Piece(PieceType.KING, PieceColor.BLACK))
        if (whiteKing != null && blackKing != null && whiteKing != blackKing) return whiteKing < blackKing
        fun meanRow(color: PieceColor): Double? {
            val rows = pieces.indices.flatMap { r -> pieces[r].filter { it?.color == color }.map { r } }
            return if (rows.isEmpty()) null else rows.average()
        }
        val white = meanRow(PieceColor.WHITE) ?: return false
        val black = meanRow(PieceColor.BLACK) ?: return false
        return white < black
    }

    /**
     * FEN of [pieces] (row 0 at the top), turned around when [blackAtBottom]. Castling rights
     * are all claimed; the editor keeps only those the kings and rooks allow.
     */
    fun toFen(pieces: Array<Array<Piece?>>, blackAtBottom: Boolean, whiteToMove: Boolean = true): String {
        val sb = StringBuilder()
        for (rank in 7 downTo 0) {
            var empty = 0
            for (file in 0..7) {
                // Row 0 of a White-at-bottom image is rank 8; Black at the bottom turns it around
                val piece = if (blackAtBottom) pieces[rank][7 - file] else pieces[7 - rank][file]
                if (piece == null) {
                    empty++
                } else {
                    if (empty > 0) sb.append(empty)
                    empty = 0
                    sb.append(piece.fenChar)
                }
            }
            if (empty > 0) sb.append(empty)
            if (rank > 0) sb.append('/')
        }
        sb.append(if (whiteToMove) " w" else " b").append(" KQkq - 0 1")
        return sb.toString()
    }

    /** The standard starting position, indexed [row][file] with White at the bottom. */
    private val STARTING: Array<Array<Piece?>> = run {
        val back = listOf(
            PieceType.ROOK, PieceType.KNIGHT, PieceType.BISHOP, PieceType.QUEEN,
            PieceType.KING, PieceType.BISHOP, PieceType.KNIGHT, PieceType.ROOK
        )
        Array(8) { row ->
            Array(8) { file ->
                when (row) {
                    0 -> Piece(back[file], PieceColor.BLACK)
                    1 -> Piece(PieceType.PAWN, PieceColor.BLACK)
                    6 -> Piece(PieceType.PAWN, PieceColor.WHITE)
                    7 -> Piece(back[file], PieceColor.WHITE)
                    else -> null
                }
            }
        }
    }

    /**
     * Learns a piece style from [board] showing the starting position, from either side.
     * Fails when the middle of the board isn't empty or the back ranks aren't full, which
     * usually means the corners are off or it isn't the starting position.
     */
    fun learnStyle(board: ScanImage): PieceStyle {
        val normalized = prepare(board)
        // Which squares look occupied should match the starting position, give or take a few
        // faint pieces; a grid a square off, or another position, misses by far more
        var mismatches = 0
        for (row in 0..7) for (file in 0..7) {
            val occupied = squareFeature(normalized, file, row) != null
            if (occupied != (row <= 1 || row >= 6)) mismatches++
        }
        if (mismatches > MAX_LEARN_MISMATCHES) {
            throw IllegalArgumentException(
                "This doesn't look like the starting position ($mismatches squares don't match): " +
                    "check that the grid sits on the squares"
            )
        }
        // Every square's content is known, so learn from all 64: the pieces even where they
        // looked empty, and the 32 empty squares (light and dark, with coordinate labels)
        val features = Array(8) { row -> Array(8) { file -> squareFeature(normalized, file, row, force = true)!! } }
        // Black's pieces are the ones darker than their squares; if they're at the bottom, the
        // board is turned around. Measured against each piece's own square, washed-out white
        // pieces and dark squares can't tip it
        fun darkness(rows: IntRange) = rows.flatMap { r -> features[r].map(PieceStyle::darkness) }.average()
        val flipped = darkness(6..7) > darkness(0..1)
        val samples = mutableListOf<PieceStyle.Sample>()
        for (row in 0..7) {
            for (file in 0..7) {
                val piece = if (flipped) STARTING[7 - row][7 - file] else STARTING[row][file]
                samples.add(PieceStyle.Sample(piece, features[row][file], light = (row + file) % 2 == 0))
            }
        }
        return PieceStyle(samples)
    }
}

/** Example squares of each piece in one theme; a square is read as its nearest example. */
class PieceStyle(val samples: List<Sample>) {

    /** An example square: a piece, or null for an empty square, on a [light] or dark square. */
    class Sample(val piece: Piece?, val feature: FloatArray, val light: Boolean)

    /**
     * Empty or not is decided by the nearest example over the whole feature, edges included,
     * which tells a faint piece from an empty square. Which piece is decided by the nearest
     * piece example over silhouette and shading only, where edges would add noise.
     */
    fun classify(feature: FloatArray, light: Boolean): Piece? {
        if (nearest(feature, samples, feature.size, ALL_GRIDS)?.piece == null) return null
        // Type from the shape among all pieces of both colors (the sets draw both alike), so
        // every type has examples on both square colors though the starting position shows
        // most white ones on only one
        val type = nearest(outline(feature), outlines, feature.size, SHAPE_GRIDS)?.piece?.type ?: return null
        // Color from the light and dark pattern next to the white and black examples of that
        // type on the same square color. The starting position doesn't show every type in both
        // colors on both square colors (queens, kings): then from how the piece's brightness
        // spreads relative to its square, next to every piece seen on that square color
        val sameTypeAndSquare = relative.filter { it.piece!!.type == type && it.light == light }
        val color = if (sameTypeAndSquare.map { it.piece!!.color }.toSet().size == 2) {
            nearest(relativeShading(feature), sameTypeAndSquare, feature.size, SHADING_GRID)?.piece?.color
        } else {
            colorBySpread(feature, light)
        } ?: return null
        return Piece(type, color)
    }

    private val pieces = samples.filter { it.piece != null }

    /** Each piece's [spread], for telling colors whatever the shape. */
    private val spreads = pieces.map { it to spread(it.feature) }

    /** The color most of the [VOTES] pieces on the same square color with the nearest [spread] have. */
    private fun colorBySpread(feature: FloatArray, light: Boolean): PieceColor? {
        val mine = spread(feature)
        val candidates = spreads.filter { it.first.light == light }.ifEmpty { spreads }
        val nearest = candidates.sortedBy { (_, other) -> mine.indices.sumOf { kotlin.math.abs(mine[it] - other[it]).toDouble() } }
            .take(VOTES)
        return nearest.groupingBy { it.first.piece!!.color }.eachCount().maxByOrNull { it.value }?.key
    }

    /**
     * How a piece's brightness spreads, relative to its square: a histogram of its silhouette
     * cells' [relativeShading], adding up to 1. Black pieces pile up far below the square;
     * white ones at or above it, with a tail for their outlines and lines. Shapes don't matter.
     */
    private fun spread(feature: FloatArray): FloatArray {
        val g = BoardScanner.GRID
        val relativeFeature = relativeShading(feature)
        val bins = FloatArray(SPREAD_BINS)
        var total = 0f
        for (i in 0 until g * g) {
            val weight = feature[i]
            if (weight <= 0f) continue
            val r = relativeFeature[g * g + i]
            val bin = ((r - SPREAD_LOW) / (SPREAD_HIGH - SPREAD_LOW) * SPREAD_BINS).toInt().coerceIn(0, SPREAD_BINS - 1)
            bins[bin] += weight
            total += weight
        }
        if (total > 0f) for (b in bins.indices) bins[b] /= total
        return bins
    }

    /** The pieces with their shading made [relativeShading], for telling their colors. */
    private val relative = pieces.map { Sample(it.piece, relativeShading(it.feature), it.light) }

    /**
     * A copy of [feature] with its shading grid taken relative to the square's background
     * (median shading of the cells outside the silhouette), so pieces compare alike on light
     * and dark squares.
     */
    private fun relativeShading(feature: FloatArray): FloatArray {
        val g = BoardScanner.GRID
        val copy = feature.copyOf()
        val outside = (0 until g * g).filter { feature[it] < 0.5f }.ifEmpty {
            (0 until g * g).filter { it % g == 0 || it % g == g - 1 || it / g == 0 || it / g == g - 1 }
        }.map { feature[g * g + it] }.sorted()
        val background = outside[outside.size / 2]
        for (i in 0 until g * g) copy[g * g + i] = feature[g * g + i] - background
        return copy
    }

    /** The pieces with their edges [outline]d, for comparing shapes. */
    private val outlines = pieces.map { Sample(it.piece, outline(it.feature), it.light) }

    /**
     * A copy of [feature] with its edge grid scaled so its strongest edges are 1: a faint
     * outline of a washed-out piece then matches the clear outline of the same shape.
     */
    private fun outline(feature: FloatArray): FloatArray {
        val g = BoardScanner.GRID
        val copy = feature.copyOf()
        val edges = (0 until g * g).map { feature[2 * g * g + it] }.sorted()
        val strong = edges[edges.size * 9 / 10]
        if (strong > 0f) for (i in 0 until g * g) copy[2 * g * g + i] = (feature[2 * g * g + i] / strong).coerceAtMost(1f)
        return copy
    }

    private fun nearest(feature: FloatArray, among: List<Sample>, length: Int, grids: List<Int>): Sample? {
        var best: Sample? = null
        var bestDistance = Double.MAX_VALUE
        for (sample in among) {
            val d = distance(feature, sample.feature, grids)
            if (d < bestDistance) {
                bestDistance = d
                best = sample
            }
        }
        return best
    }

    /**
     * Squared distance over the first [length] values (whole grids), allowing the picture to
     * sit up to [SHIFT] grid cells off the example in any direction, since the board's corners
     * never land in exactly the same place twice. Cells shifted out are left out, and the rest
     * scaled up to a full grid. Only [grids] (by index) are compared.
     */
    private fun distance(a: FloatArray, b: FloatArray, grids: List<Int>): Double {
        val g = BoardScanner.GRID
        var best = Double.MAX_VALUE
        for (dy in -SHIFT..SHIFT) for (dx in -SHIFT..SHIFT) {
            var d = 0.0
            val y0 = maxOf(0, -dy)
            val y1 = minOf(g, g - dy)
            val x0 = maxOf(0, -dx)
            val x1 = minOf(g, g - dx)
            for (k in grids) {
                val base = k * g * g
                for (y in y0 until y1) {
                    val rowA = base + y * g
                    val rowB = base + (y + dy) * g + dx
                    for (x in x0 until x1) {
                        val diff = a[rowA + x] - b[rowB + x]
                        d += diff * diff
                    }
                }
            }
            d *= (g * g).toDouble() / ((y1 - y0) * (x1 - x0))
            if (d < best) best = d
        }
        return best
    }

    fun write(out: OutputStream) {
        val data = DataOutputStream(out)
        data.writeInt(FORMAT)
        data.writeInt(samples.size)
        for (sample in samples) {
            data.writeChar((sample.piece?.fenChar ?: EMPTY).code)
            data.writeBoolean(sample.light)
            data.writeInt(sample.feature.size)
            sample.feature.forEach(data::writeFloat)
        }
        data.flush()
    }

    companion object {
        private const val FORMAT = 7

        /**
         * How much darker a piece is than its own square: the median shading of the square's
         * background cells minus that of its silhouette cells. Black pieces are clearly darker;
         * white ones are as light (washed out on a light square) or lighter,. Used to tell which
         * side of the board black's pieces stand on when learning.
         */
        fun darkness(feature: FloatArray): Double {
            val g = BoardScanner.GRID
            fun shading(cells: List<Int>, at: Double): Double? =
                if (cells.isEmpty()) null
                else cells.map { feature[g * g + it] }.sorted()[(cells.size * at).toInt().coerceAtMost(cells.size - 1)].toDouble()
            val body = shading((0 until g * g).filter { feature[it] >= 0.5f }, 0.5) ?: return 0.0
            val border = (0 until g * g).filter { it % g == 0 || it % g == g - 1 || it / g == 0 || it / g == g - 1 }
            val background = shading((0 until g * g).filter { feature[it] < 0.5f }, 0.5) ?: shading(border, 0.5)!!
            return background - body
        }

        /** Grid cells the picture may sit off an example. */
        private const val SHIFT = 1

        /** Feature grids: 0 silhouette, 1 shading, 2 edges. */
        private val ALL_GRIDS = listOf(0, 1, 2)

        /** Histogram of [spread]: bins over brightness relative to the square. */
        private const val SPREAD_BINS = 12
        private const val SPREAD_LOW = -0.9f
        private const val SPREAD_HIGH = 0.5f

        /** Nearest pieces that vote on a color in [colorBySpread]. */
        private const val VOTES = 3

        /** The shading grid, which tells a piece's color. */
        private val SHADING_GRID = listOf(1)

        /** Grids that show a piece's shape whatever its color. */
        private val SHAPE_GRIDS = listOf(2)
        private const val EMPTY = '.'

        fun read(input: InputStream): PieceStyle {
            val data = DataInputStream(input)
            require(data.readInt() == FORMAT) { "Unknown piece style format" }
            val count = data.readInt()
            val samples = List(count) {
                val c = data.readChar()
                val piece = if (c == EMPTY) null else {
                    val type = PieceType.fromChar(c) ?: error("Bad piece '$c'")
                    Piece(type, if (c.isUpperCase()) PieceColor.WHITE else PieceColor.BLACK)
                }
                val light = data.readBoolean()
                val size = data.readInt()
                require(size == BoardScanner.FEATURE_SIZE) { "Piece style from another version" }
                Sample(piece, FloatArray(size) { data.readFloat() }, light)
            }
            return PieceStyle(samples)
        }
    }
}
