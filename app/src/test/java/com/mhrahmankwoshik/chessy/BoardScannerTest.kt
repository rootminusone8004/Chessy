package com.mhrahmankwoshik.chessy

import java.io.File
import org.junit.Assume
import com.mhrahmankwoshik.chessy.data.model.Piece
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.data.model.PieceType
import com.mhrahmankwoshik.chessy.game.ChessBoard
import com.mhrahmankwoshik.chessy.game.FenUtil
import com.mhrahmankwoshik.chessy.scan.BoardDetector
import com.mhrahmankwoshik.chessy.scan.BoardFinder
import com.mhrahmankwoshik.chessy.scan.BoardScanner
import com.mhrahmankwoshik.chessy.scan.Perspective
import com.mhrahmankwoshik.chessy.scan.PieceStyle
import com.mhrahmankwoshik.chessy.scan.Pt
import com.mhrahmankwoshik.chessy.scan.ScanImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.floor
import kotlin.random.Random

/**
 * Drives the scanner with synthetic boards: made-up piece shapes on the lichess and chess.com
 * square colors, as clean screenshots and as tilted, noisy, recolored "photos of a screen".
 */
class BoardScannerTest {

    private val kiwipete = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1"
    private val endgame = "8/2k5/3p4/p2P1p2/P2P1P2/8/4K3/7q w - - 0 1"

    /** Piece placement from a FEN, indexed [row][file] with rank 8 in row 0. */
    private fun placement(fen: String): Array<Array<Piece?>> {
        val board = ChessBoard().apply { loadFen(fen) }
        return Array(8) { row -> Array(8) { file -> board.getPiece(file, 7 - row) } }
    }

    private fun turned(pieces: Array<Array<Piece?>>) = Array(8) { r -> Array(8) { f -> pieces[7 - r][7 - f] } }

    /** Made-up, distinct piece silhouettes; (x, y) in -1..1 across a square, y down. */
    private fun inside(type: PieceType, x: Double, y: Double): Boolean {
        val ax = abs(x)
        return when (type) {
            PieceType.PAWN -> x * x + (y + 0.15) * (y + 0.15) < 0.09 || (ax < 0.4 && y in 0.3..0.65)
            PieceType.ROOK -> ax < 0.42 && y in -0.5..0.65 && !(y < -0.3 && ax in 0.1..0.22)
            PieceType.KNIGHT -> (x in -0.1..0.45 && y in -0.6..0.65) || (x in -0.5..0.45 && y in -0.6..-0.2)
            PieceType.BISHOP -> x * x / 0.09 + y * y / 0.36 < 1 || (ax < 0.45 && y in 0.5..0.7)
            PieceType.QUEEN -> (ax < 0.55 && y in -0.55..-0.25) || (ax < 0.3 && y in -0.25..0.65)
            PieceType.KING -> (ax < 0.08 && y in -0.75..-0.3) || (ax < 0.25 && y in -0.62..-0.5) ||
                (ax < 0.4 && y in -0.3..0.65)
        }
    }

    /** Color of the board at (u, v) in 0..1, with last-move highlights and corner labels. */
    private fun boardColor(
        pieces: Array<Array<Piece?>>, palette: BoardFinder.Palette, u: Double, v: Double,
        highlights: Set<Pair<Int, Int>>, faintWhite: Boolean = false, washedWhite: Boolean = false,
        lined: Boolean = false
    ): Int {
        val file = floor(u * 8).toInt().coerceIn(0, 7)
        val row = floor(v * 8).toInt().coerceIn(0, 7)
        val x = (u * 8 - file) * 2 - 1
        val y = (v * 8 - row) * 2 - 1
        val light = (file + row) % 2 == 0
        var square = if (light) palette.light else palette.dark
        if (file to row in highlights) square = ScanImage.rgb(0xCD, 0xD2, 0x6A)
        // Coordinate label in the corner of edge squares
        if ((file == 0 && x < -0.8 && y < -0.65) || (row == 7 && x > 0.8 && y > 0.65)) {
            return if (light) palette.dark else palette.light
        }
        val piece = pieces[row][file] ?: return square
        if (!inside(piece.type, x, y)) return square
        val white = piece.color == PieceColor.WHITE
        val edge = !inside(piece.type, x * (if (lined) 1.25 else 1.12), y * (if (lined) 1.25 else 1.12))
        // Lichess-like pieces: thick outlines, and detail lines across them, dark on white
        // pieces and light on black ones
        val detail = lined && !edge && (kotlin.math.abs(y - 0.25) < 0.07 || kotlin.math.abs(y + 0.15) < 0.05)
        if (detail) return if (white) ScanImage.rgb(0x20, 0x20, 0x20) else ScanImage.rgb(0xE8, 0xE8, 0xE8)
        return when {
            // Chess.com's white pieces have a faint gray edge rather than a dark outline
            edge -> if (white && faintWhite) ScanImage.rgb(0xA8, 0xA8, 0xA8) else ScanImage.rgb(0x20, 0x20, 0x20)
            // Washed out on camera, white pieces take the light squares' own color
            white -> if (washedWhite) palette.light else ScanImage.rgb(0xFA, 0xFA, 0xF5)
            else -> ScanImage.rgb(0x48, 0x46, 0x44)
        }
    }

    private val boardLeft = 70
    private val boardTop = 130
    private val boardSize = 480

    /** A screenshot: the board on a dark page with other UI around it. */
    private fun screenshot(
        pieces: Array<Array<Piece?>>, palette: BoardFinder.Palette,
        highlights: Set<Pair<Int, Int>> = emptySet()
    ): ScanImage {
        val img = ScanImage(620, 860)
        for (y in 0 until img.height) {
            for (x in 0 until img.width) {
                val u = (x + 0.5 - boardLeft) / boardSize
                val v = (y + 0.5 - boardTop) / boardSize
                img[x, y] = when {
                    u in 0.0..1.0 && v in 0.0..1.0 -> boardColor(pieces, palette, u, v, highlights)
                    y in 40..90 && x in 60..400 -> ScanImage.rgb(0x81, 0xB6, 0x4C) // a button
                    else -> ScanImage.rgb(0x30, 0x2E, 0x2B)
                }
            }
        }
        return img
    }

    private val photoCorners = listOf(Pt(95.0, 160.0), Pt(560.0, 120.0), Pt(590.0, 640.0), Pt(60.0, 600.0))

    /**
     * A tilted photo of the board: perspective, dimmer and bluer light, sensor noise. [exposure]
     * scales the brightness; [moire] adds the fine ripple a camera picks up from screen pixels.
     */
    private fun photo(
        pieces: Array<Array<Piece?>>, palette: BoardFinder.Palette, seed: Int,
        exposure: Double = 1.0, moire: Int = 0,
        corners: List<Pt> = photoCorners, width: Int = 660, height: Int = 760,
        fade: Double = 0.0, faintWhite: Boolean = false, clutter: Boolean = false, washedWhite: Boolean = false,
        crushed: Boolean = false, lined: Boolean = false
    ): ScanImage {
        val img = ScanImage(width, height, IntArray(width * height) { ScanImage.rgb(0x22, 0x22, 0x26) })
        val p = Perspective(corners)
        if (clutter) {
            // The rest of the screen: page background, a player bar, buttons and lines of text
            val left = corners.minOf { it.x } - 60
            val right = corners.maxOf { it.x } + 120
            val top = corners.minOf { it.y } - 70
            val bottom = corners.maxOf { it.y } + 70
            val random = Random(seed + 1000)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    if (x < left || x > right || y < top || y > bottom) continue
                    img[x, y] = ScanImage.rgb(0x30, 0x2E, 0x2B)
                    if (x > right - 100 && x < right - 15 && ((y - top.toInt()) / 40) % 2 == 0) {
                        img[x, y] = ScanImage.rgb(0x45, 0x43, 0x40) // buttons
                    }
                }
            }
            repeat(40) {
                // "Text": short light strokes above and below the board
                val x0 = random.nextInt(left.toInt().coerceAtLeast(0), (right - 30).toInt().coerceAtMost(width - 30))
                val y0 = if (random.nextBoolean()) (top + 10 + random.nextInt(30)).toInt() else (bottom - 40 + random.nextInt(30)).toInt()
                for (y in y0 until y0 + 6) for (x in x0 until x0 + random.nextInt(4, 25)) {
                    if (x in 0 until width && y in 0 until height) img[x, y] = ScanImage.rgb(0xC0, 0xC0, 0xC0)
                }
            }
        }
        val n = 1400
        for (j in 0 until n) {
            for (i in 0 until n) {
                val u = (i + 0.5) / n
                val v = (j + 0.5) / n
                val pt = p.map(u, v)
                val x = pt.x.toInt()
                val y = pt.y.toInt()
                if (x in 0 until img.width && y in 0 until img.height) {
                    img[x, y] = boardColor(pieces, palette, u, v, setOf(3 to 4, 3 to 6), faintWhite, washedWhite, lined)
                }
            }
        }
        val random = Random(seed)
        for (k in img.pixels.indices) {
            val c = img.pixels[k]
            val x = k % img.width
            val y = k / img.width
            // Ripple with a period of about 2.6 px, slanted, as screen pixels beat against the sensor's
            val ripple = (moire * kotlin.math.sin((x * 0.9 + y * 2.1))).toInt()
            // The screen washes out further down, as seen from the camera's angle
            val wash = fade * y / height
            // A phone camera's tone curve: dark squares go darker and black pieces lift toward
            // them, so black on a dark square has little contrast, as in real photos
            fun tone(v: Int) = if (crushed) 40 + 215 * Math.pow(v / 255.0, 1.8) else v.toDouble()
            fun ch(v: Int, scale: Double) =
                ((tone(v) * (1 - wash) + 235 * wash) * scale * exposure + ripple + random.nextInt(-14, 15)).toInt().coerceIn(0, 255)
            img.pixels[k] = ScanImage.rgb(
                ch(ScanImage.red(c), 0.82), ch(ScanImage.green(c), 0.86), ch(ScanImage.blue(c), 0.95)
            )
        }
        return img
    }

    private fun straighten(image: ScanImage, corners: List<Pt>) = Perspective.warp(image, corners, BoardScanner.BOARD)

    private fun screenshotCorners(): List<Pt> {
        val l = boardLeft.toDouble()
        val t = boardTop.toDouble()
        val s = boardSize.toDouble()
        return listOf(Pt(l, t), Pt(l + s, t), Pt(l + s, t + s), Pt(l, t + s))
    }

    @Test
    fun perspectiveMapsTheUnitSquareOntoTheCorners() {
        val p = Perspective(photoCorners)
        listOf(0.0 to 0.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0).forEachIndexed { i, (u, v) ->
            val pt = p.map(u, v)
            assertEquals(photoCorners[i].x, pt.x, 1e-6)
            assertEquals(photoCorners[i].y, pt.y, 1e-6)
        }
    }

    @Test
    fun findsTheBoardInScreenshotsOfBothThemes() {
        for (palette in BoardFinder.PALETTES) {
            // Highlights on a1 and h8, two of the corner squares
            val corners = BoardFinder.find(screenshot(placement(kiwipete), palette, setOf(0 to 7, 7 to 0)))
            assertNotNull(palette.name, corners)
            corners!!.zip(screenshotCorners()).forEach { (found, real) ->
                assertTrue("${palette.name}: $found vs $real", abs(found.x - real.x) <= 3 && abs(found.y - real.y) <= 3)
            }
        }
    }

    @Test
    fun readsScreenshotsAfterLearningFromTheStartingPosition() {
        for (palette in BoardFinder.PALETTES) {
            val start = screenshot(placement(FenUtil.STARTING_FEN), palette)
            val style = BoardScanner.learnStyle(straighten(start, BoardFinder.find(start)!!))
            for (fen in listOf(kiwipete, endgame)) {
                val shot = screenshot(placement(fen), palette, setOf(4 to 4, 4 to 6))
                val pieces = BoardScanner.read(straighten(shot, BoardFinder.find(shot)!!), style)
                assertFalse(BoardScanner.looksFlipped(pieces))
                assertEquals(
                    "${palette.name} $fen",
                    fen.substringBefore(' '),
                    BoardScanner.toFen(pieces, blackAtBottom = false).substringBefore(' ')
                )
            }
        }
    }

    @Test
    fun readsABoardShownFromBlacksSide() {
        val palette = BoardFinder.PALETTES[1]
        val start = screenshot(placement(FenUtil.STARTING_FEN), palette)
        val style = BoardScanner.learnStyle(straighten(start, screenshotCorners()))
        val shot = screenshot(turned(placement(kiwipete)), palette)
        val pieces = BoardScanner.read(straighten(shot, screenshotCorners()), style)
        assertTrue(BoardScanner.looksFlipped(pieces))
        assertEquals(kiwipete.substringBefore(' '), BoardScanner.toFen(pieces, blackAtBottom = true).substringBefore(' '))
    }

    @Test
    fun learnsFromAStartingPositionShownFromBlacksSide() {
        val palette = BoardFinder.PALETTES[0]
        val start = screenshot(turned(placement(FenUtil.STARTING_FEN)), palette)
        val style = BoardScanner.learnStyle(straighten(start, screenshotCorners()))
        val shot = screenshot(placement(endgame), palette)
        val pieces = BoardScanner.read(straighten(shot, screenshotCorners()), style)
        assertEquals(endgame.substringBefore(' '), BoardScanner.toFen(pieces, false).substringBefore(' '))
    }

    @Test
    fun readsTiltedNoisyPhotosOfTheScreen() {
        for (palette in BoardFinder.PALETTES) {
            val style = BoardScanner.learnStyle(straighten(photo(placement(FenUtil.STARTING_FEN), palette, 1), photoCorners))
            // Corners placed by hand are a few pixels off
            val handCorners = photoCorners.mapIndexed { i, p -> Pt(p.x + (i % 2) * 3 - 2, p.y + (i / 2) * 3 - 1) }
            for ((k, fen) in listOf(kiwipete, endgame).withIndex()) {
                val pieces = BoardScanner.read(straighten(photo(placement(fen), palette, 10 + k), handCorners), style)
                assertEquals(
                    "${palette.name} $fen",
                    fen.substringBefore(' '),
                    BoardScanner.toFen(pieces, false).substringBefore(' ')
                )
            }
        }
    }

    @Test
    fun readsPhotosTakenInDifferentLightThanTheLearningPhoto() {
        for (palette in BoardFinder.PALETTES) {
            val style = BoardScanner.learnStyle(straighten(photo(placement(FenUtil.STARTING_FEN), palette, 1), photoCorners))
            for ((k, exposure) in listOf(0.6, 1.15).withIndex()) {
                val pieces = BoardScanner.read(
                    straighten(photo(placement(kiwipete), palette, 20 + k, exposure = exposure), photoCorners), style
                )
                assertEquals(
                    "${palette.name} exposure $exposure",
                    kiwipete.substringBefore(' '),
                    BoardScanner.toFen(pieces, false).substringBefore(' ')
                )
            }
        }
    }

    @Test
    fun readsPhotosWithScreenMoire() {
        for (palette in BoardFinder.PALETTES) {
            val style = BoardScanner.learnStyle(
                straighten(photo(placement(FenUtil.STARTING_FEN), palette, 1, moire = 80), photoCorners)
            )
            val pieces = BoardScanner.read(
                straighten(photo(placement(kiwipete), palette, 30, moire = 80), photoCorners), style
            )
            assertEquals(
                palette.name,
                kiwipete.substringBefore(' '),
                BoardScanner.toFen(pieces, false).substringBefore(' ')
            )
        }
    }

    @Test
    fun readsAcrossDifferentAmountsOfMoire() {
        // One picture grainy enough to be smoothed and the other not, both ways round
        for (palette in BoardFinder.PALETTES) {
            for ((learnMoire, readMoire) in listOf(0 to 100, 100 to 0)) {
                val style = BoardScanner.learnStyle(
                    straighten(photo(placement(FenUtil.STARTING_FEN), palette, 1, moire = learnMoire), photoCorners)
                )
                val pieces = BoardScanner.read(
                    straighten(photo(placement(kiwipete), palette, 30, moire = readMoire), photoCorners), style
                )
                assertEquals(
                    "${palette.name} learned at $learnMoire, read at $readMoire",
                    kiwipete.substringBefore(' '),
                    BoardScanner.toFen(pieces, false).substringBefore(' ')
                )
            }
        }
    }

    @Test
    fun onlyGrainyPicturesCountAsNoisy() {
        val palette = BoardFinder.PALETTES[0]
        val clean = straighten(screenshot(placement(kiwipete), palette), screenshotCorners())
        val photo = straighten(photo(placement(kiwipete), palette, 7), photoCorners)
        val moire = straighten(photo(placement(kiwipete), palette, 7, moire = 40), photoCorners)
        assertEquals(0.0, BoardScanner.noiseLevel(clean), 0.5)
        assertTrue(BoardScanner.noiseLevel(photo) < 10)
        assertTrue(BoardScanner.noiseLevel(moire) > 10)
    }

    @Test
    fun readsFadedScreensWithFaintWhitePieces() {
        // As in real chess.com photos: faint gray edges on white pieces, bottom of the screen washed out
        for (palette in BoardFinder.PALETTES) {
            fun shot(fen: String, seed: Int) =
                straighten(photo(placement(fen), palette, seed, fade = 0.45, faintWhite = true), photoCorners)
            val style = BoardScanner.learnStyle(shot(FenUtil.STARTING_FEN, 1))
            for ((k, fen) in listOf(kiwipete, endgame).withIndex()) {
                assertEquals(
                    "${palette.name} $fen",
                    fen.substringBefore(' '),
                    BoardScanner.toFen(BoardScanner.read(shot(fen, 40 + k), style), false).substringBefore(' ')
                )
            }
        }
    }

    /** Squares where [fen]'s position and [pieces] differ. */
    private fun misreads(pieces: Array<Array<Piece?>>, fen: String): Int {
        val expected = placement(fen)
        return (0..7).sumOf { r -> (0..7).count { f -> pieces[r][f] != expected[r][f] } }
    }

    @Test
    fun readsWhitePiecesThatOnlyShowAFaintOutline() {
        // As in real chess.com photos: on light squares a white piece is only its faint gray
        // edge, and the bottom of the screen washes out. Learning must always work; reading is
        // at most one square off in any of these lights
        for (palette in BoardFinder.PALETTES) for (moire in listOf(0, 15)) for (fade in listOf(0.0, 0.2, 0.35)) {
            fun shot(fen: String, seed: Int) = straighten(
                photo(placement(fen), palette, seed, moire = moire, fade = fade, faintWhite = true, washedWhite = true),
                photoCorners
            )
            val style = BoardScanner.learnStyle(shot(FenUtil.STARTING_FEN, 1))
            val wrong = misreads(BoardScanner.read(shot(kiwipete, 50), style), kiwipete)
            val allowed = 1
            assertTrue("${palette.name} moire $moire fade $fade: $wrong squares misread", wrong <= allowed)
        }
    }

    private fun assertCornersNear(message: String, expected: List<Pt>, found: List<Pt>, tolerance: Double) {
        expected.zip(found).forEach { (e, f) ->
            assertTrue("$message: expected $e, found $f", kotlin.math.hypot(e.x - f.x, e.y - f.y) <= tolerance)
        }
    }

    @Test
    fun detectsTheBoardInScreenshots() {
        for (palette in BoardFinder.PALETTES) {
            val result = BoardDetector.detect(screenshot(placement(kiwipete), palette))!!
            assertCornersNear(palette.name, screenshotCorners(), result.corners, 4.0)
            assertTrue("${palette.name} confidence ${result.confidence}", result.confidence >= BoardDetector.CONFIDENT)
        }
    }

    @Test
    fun detectsATiltedBoardInAClutteredPhoto() {
        for (palette in BoardFinder.PALETTES) {
            for (fen in listOf(FenUtil.STARTING_FEN, kiwipete)) {
                val img = photo(placement(fen), palette, 3, moire = 30, fade = 0.3, faintWhite = true, clutter = true)
                val result = BoardDetector.detect(img)!!
                // 1.5% of the board's side
                assertCornersNear("${palette.name} $fen", photoCorners, result.corners, 8.0)
                assertTrue("confidence ${result.confidence}", result.confidence >= BoardDetector.CONFIDENT)
            }
        }
    }

    @Test
    fun detectsASmallOffCenterBoard() {
        // Board about 45% of the picture's width, toward the top left, as when shot from further away
        val corners = listOf(Pt(130.0, 260.0), Pt(560.0, 250.0), Pt(575.0, 640.0), Pt(118.0, 655.0))
        val img = photo(
            placement(kiwipete), BoardFinder.PALETTES[1], 5,
            corners = corners, width = 1000, height = 1300, clutter = true, faintWhite = true
        )
        val result = BoardDetector.detect(img)!!
        assertCornersNear("small board", corners, result.corners, 9.0)
    }

    @Test
    fun aPictureWithoutABoardIsNotConfident() {
        val img = ScanImage(600, 800, IntArray(600 * 800) { ScanImage.rgb(0x30, 0x2E, 0x2B) })
        val random = Random(9)
        repeat(60) {
            val x0 = random.nextInt(0, 560)
            val y0 = random.nextInt(0, 780)
            val c = ScanImage.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
            for (y in y0 until minOf(800, y0 + random.nextInt(5, 60))) for (x in x0 until minOf(600, x0 + random.nextInt(5, 120))) img[x, y] = c
        }
        val result = BoardDetector.detect(img)!!
        assertTrue("confidence ${result.confidence}", result.confidence < BoardDetector.CONFIDENT)
    }

    @Test
    fun scansEndToEndWithoutPlacingCorners() {
        for (palette in BoardFinder.PALETTES) {
            fun scan(fen: String, seed: Int): ScanImage {
                val img = photo(placement(fen), palette, seed, moire = 20, fade = 0.35, faintWhite = true, clutter = true)
                return straighten(img, BoardDetector.detect(img)!!.corners)
            }
            val style = BoardScanner.learnStyle(scan(FenUtil.STARTING_FEN, 1))
            assertEquals(
                palette.name,
                kiwipete.substringBefore(' '),
                BoardScanner.toFen(BoardScanner.read(scan(kiwipete, 2), style), false).substringBefore(' ')
            )
        }
    }

    @Test
    fun refusesToLearnFromAnythingButTheStartingPosition() {
        val shot = screenshot(placement(kiwipete), BoardFinder.PALETTES[0])
        assertThrows(IllegalArgumentException::class.java) {
            BoardScanner.learnStyle(straighten(shot, screenshotCorners()))
        }
    }

    @Test
    fun pieceStylesSurviveSaving() {
        val start = screenshot(placement(FenUtil.STARTING_FEN), BoardFinder.PALETTES[1])
        val style = BoardScanner.learnStyle(straighten(start, screenshotCorners()))
        val bytes = ByteArrayOutputStream().also { style.write(it) }.toByteArray()
        val loaded = PieceStyle.read(ByteArrayInputStream(bytes))
        val shot = straighten(screenshot(placement(kiwipete), BoardFinder.PALETTES[1]), screenshotCorners())
        assertEquals(
            BoardScanner.toFen(BoardScanner.read(shot, style), false),
            BoardScanner.toFen(BoardScanner.read(shot, loaded), false)
        )
    }

    @Test
    fun fenClaimsCastlingForTheEditorToTrim() {
        val pieces = placement(FenUtil.STARTING_FEN)
        assertEquals(FenUtil.STARTING_FEN, BoardScanner.toFen(pieces, false))
        assertEquals(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR b KQkq - 0 1",
            BoardScanner.toFen(pieces, false, whiteToMove = false)
        )
    }

    @Test
    fun cameraFramesAreCroppedShrunkAndTurnedUpright() {
        // A 6x4 frame (row stride 8) whose value is 10 * x + y, cropped to x 1..4, y 0..3
        val data = ByteArray(8 * 4) { i -> (10 * (i % 8) + i / 8).toByte() }
        val upright = BoardDetector.Luma.fromPlane(data, 8, 1, 0, 4, 4, 0, 100)
        assertEquals(10f, upright[0, 0])
        assertEquals(43f, upright[3, 3])
        // Turned 90 degrees clockwise: the frame's bottom-left lands top-left
        val turned = BoardDetector.Luma.fromPlane(data, 8, 1, 0, 4, 3, 90, 100)
        assertEquals(3, turned.width)
        assertEquals(4, turned.height)
        assertEquals(12f, turned[0, 0])
        assertEquals(10f, turned[2, 0])
        assertEquals(40f, turned[2, 3])
        assertEquals(42f, turned[0, 3])
        val half = BoardDetector.Luma.fromPlane(data, 8, 0, 0, 6, 4, 180, 3)
        assertEquals(3, half.width)
        assertEquals(2, half.height)
        assertEquals(42f, half[0, 0])
        assertEquals(0f, half[2, 1])
    }

    @Test
    fun detectsLiveOnSmallFrames() {
        val img = photo(placement(kiwipete), BoardFinder.PALETTES[1], 3, moire = 20, fade = 0.3, faintWhite = true, clutter = true)
        val result = BoardDetector.detect(img, work = BoardDetector.WORK_LIVE)!!
        // Coarser, but close enough to draw the outline and seed the full-size fit
        assertCornersNear("live", photoCorners, result.corners, 14.0)
        assertTrue("confidence ${result.confidence}", result.confidence >= BoardDetector.CONFIDENT)
    }

    @Test
    fun readsPhotosTakenApartFromTheLearningOne() {
        // Learned once from a washed-out photo, then read from other photos in other light,
        // with and without moire, the grid placed a little differently each time, as happens
        // when learning and reading are separate shots
        for (palette in BoardFinder.PALETTES) {
            val style = BoardScanner.learnStyle(
                straighten(
                    photo(placement(FenUtil.STARTING_FEN), palette, 1, moire = 15, fade = 0.35, faintWhite = true, washedWhite = true),
                    photoCorners
                )
            )
            var total = 0
            var reads = 0
            for ((exposure, moire, shift) in listOf(
                Triple(0.8, 0, 3.0), Triple(1.0, 0, -3.0), Triple(1.1, 0, 0.0),
                Triple(0.8, 25, -3.0), Triple(1.0, 25, 0.0), Triple(1.1, 25, 3.0)
            )) {
                val grid = photoCorners.mapIndexed { i, p -> Pt(p.x + shift * (if (i % 2 == 0) 1 else -1), p.y + shift) }
                for (fen in listOf(FenUtil.STARTING_FEN, kiwipete)) {
                    val shot = straighten(
                        photo(placement(fen), palette, 77, exposure = exposure, moire = moire, fade = 0.2, faintWhite = true, washedWhite = true),
                        grid
                    )
                    val wrong = misreads(BoardScanner.read(shot, style), fen)
                    assertTrue("${palette.name} exposure $exposure moire $moire shift $shift: $wrong squares misread", wrong <= 2)
                    total += wrong
                    reads++
                }
            }
            assertTrue("${palette.name}: $total squares misread in $reads boards", total <= reads / 6)
        }
    }

    @Test
    fun readsPhotosWithACameraToneCurve() {
        // Dark squares darker and black pieces lifted toward them, as phone photos of screens
        // come out: black on dark squares has little contrast, white on light washes out
        val position = "r1bqkbnr/p2p1ppp/1pn1p3/2pN4/4PP2/8/PPPP2PP/R1BQKBNR w KQkq - 0 1"
        for (palette in BoardFinder.PALETTES) {
            fun shot(fen: String, seed: Int, shift: Double) = straighten(
                photo(placement(fen), palette, seed, moire = 15, fade = 0.25, faintWhite = true, washedWhite = true, crushed = true),
                photoCorners.mapIndexed { i, p -> Pt(p.x + shift * (if (i % 2 == 0) 1 else -1), p.y + shift) }
            )
            val style = BoardScanner.learnStyle(shot(FenUtil.STARTING_FEN, 1, 0.0))
            for (fen in listOf(position, kiwipete)) {
                val wrong = misreads(BoardScanner.read(shot(fen, 60, 3.0), style), fen)
                assertTrue("${palette.name} $fen: $wrong squares misread", wrong <= 1)
            }
        }
    }

    /**
     * Runs the whole scan on real pictures, when there are some: a folder (system property
     * scanSamples) of binary PPM pictures: start.ppm (the starting position) and any others
     * to read.
     * Prints what was found and read, for tuning against real photos.
     */
    @Test
    fun scansRealPictures() {
        val dir = System.getProperty("scanSamples")?.let { File(it) }
        Assume.assumeTrue(dir != null && dir.isDirectory)
        /** Binary PPM (P6, 8 bits), which pictures are converted to for this test. */
        fun load(file: File): ScanImage {
            val bytes = file.readBytes()
            var at = 0
            fun token(): String {
                while (bytes[at].toInt().toChar().isWhitespace() || bytes[at].toInt().toChar() == '#') {
                    if (bytes[at].toInt().toChar() == '#') while (bytes[at].toInt() != 10) at++ else at++
                }
                val from = at
                while (!bytes[at].toInt().toChar().isWhitespace()) at++
                return String(bytes, from, at - from)
            }
            require(token() == "P6") { "${file.name} isn't a binary PPM" }
            val width = token().toInt()
            val height = token().toInt()
            require(token().toInt() == 255)
            at++
            return ScanImage(width, height, IntArray(width * height) { i ->
                val k = at + i * 3
                ScanImage.rgb(bytes[k].toInt() and 0xFF, bytes[k + 1].toInt() and 0xFF, bytes[k + 2].toInt() and 0xFF)
            })
        }
        fun board(file: File): ScanImage {
            val image = load(file)
            val found = BoardFinder.find(image) ?: BoardDetector.detect(image)?.also {
                println("SAMPLE ${file.name}: board confidence ${"%.2f".format(it.confidence)}")
            }?.corners
            requireNotNull(found) { "No board in ${file.name}" }
            println("SAMPLE ${file.name}: corners ${found.joinToString { "(%.0f, %.0f)".format(it.x, it.y) }}")
            return straighten(image, found)
        }
        val files = dir!!.listFiles()!!.filter { it.extension.lowercase() == "ppm" }.sortedBy { it.name }
        val start = files.first { it.nameWithoutExtension == "start" }
        val style = BoardScanner.learnStyle(board(start))
        for (file in files) {
            val pieces = BoardScanner.read(board(file), style)
            println("SAMPLE ${file.name}: ${BoardScanner.toFen(pieces, BoardScanner.looksFlipped(pieces))}")
        }
    }

    @Test
    fun tellsColorsOfLichessStylePieces() {
        // Lichess's pieces: thick outlines, dark lines across white pieces and light lines
        // across black ones, which fooled telling colors by brightness alone
        val position = "r1bqkbnr/p2p1ppp/1pn1p3/2pN4/4PP2/8/PPPP2PP/R1BQKBNR w KQkq - 0 1"
        val palette = BoardFinder.PALETTES[0]
        for (crushed in listOf(false, true)) for (washed in listOf(false, true)) for (moire in listOf(0, 15)) {
            fun shot(fen: String, seed: Int, shift: Double) = straighten(
                photo(placement(fen), palette, seed, moire = moire, fade = 0.2, washedWhite = washed, crushed = crushed, lined = true),
                photoCorners.mapIndexed { i, p -> Pt(p.x + shift * (if (i % 2 == 0) 1 else -1), p.y + shift) }
            )
            val style = BoardScanner.learnStyle(shot(FenUtil.STARTING_FEN, 1, 0.0))
            for (fen in listOf(position, kiwipete)) {
                val read = BoardScanner.read(shot(fen, 60, 3.0), style)
                val expected = placement(fen)
                val wrongColor = (0..7).sumOf { r ->
                    (0..7).count { f ->
                        val got = read[r][f]
                        val want = expected[r][f]
                        // Color mistakes on pieces whose type was read right
                        got != null && want != null && got.type == want.type && got.color != want.color
                    }
                }
                assertEquals("crushed $crushed washed $washed moire $moire $fen: colors", 0, wrongColor)
                assertTrue("crushed $crushed washed $washed moire $moire $fen", misreads(read, fen) <= 1)
            }
        }
    }

    @Test
    fun tellsColorsOfPiecesOnSquaresTheStartDoesntShowThemOn() {
        // A Chess960 game: the queens stand on the other square colors than at the start, so
        // there's no learned queen of the same color on the same square color to compare with
        val game = "nbqrknbr/ppp2ppp/3p4/4p3/3PP3/5P2/PPP3PP/NBQRKNBR w - - 0 1"
        for (palette in BoardFinder.PALETTES) for (crushed in listOf(false, true)) for (washed in listOf(false, true)) {
            val lined = palette == BoardFinder.PALETTES[0]
            fun shot(fen: String, seed: Int, shift: Double) = straighten(
                photo(
                    placement(fen), palette, seed, moire = 15, fade = 0.2, washedWhite = washed, crushed = crushed,
                    lined = lined, faintWhite = !lined
                ),
                photoCorners.mapIndexed { i, p -> Pt(p.x + shift * (if (i % 2 == 0) 1 else -1), p.y + shift) }
            )
            val style = BoardScanner.learnStyle(shot(FenUtil.STARTING_FEN, 1, 0.0))
            val read = BoardScanner.read(shot(game, 60, 3.0), style)
            val expected = placement(game)
            for (r in 0..7) for (f in 0..7) {
                val got = read[r][f] ?: continue
                val want = expected[r][f] ?: continue
                assertEquals("${palette.name} crushed $crushed washed $washed row $r file $f", want.color, got.color)
            }
        }
    }
}
