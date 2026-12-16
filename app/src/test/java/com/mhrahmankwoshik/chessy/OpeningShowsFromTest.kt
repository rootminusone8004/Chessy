package com.mhrahmankwoshik.chessy

import com.mhrahmankwoshik.chessy.data.OpeningDatabase
import com.mhrahmankwoshik.chessy.data.OpeningVariationParser
import com.mhrahmankwoshik.chessy.data.model.Opening
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningShowsFromTest {

    private val italianFile = """
        # Side: White
        # Shows from: 1. e4 e5 2. Nf3 Nc6 3. Bc4
        1. e4 e5 2. Nf3 Nc6 3. Bc4
           Bc5 4. c3 Nf6 5. d4
           Be7 4. d4 exd4 5. c3
    """.trimIndent()

    private val italianUci = listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1c4")

    @Test
    fun readsTheMovesTheNameShowsFrom() {
        val result = OpeningVariationParser.parseFileContent(italianFile)
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertEquals(italianUci, result.showsFrom)
        assertEquals(listOf("e4", "e5", "Nf3", "Nc6", "Bc4"), result.showsFromSan)
        // The header lines are comments: the moves read as before
        assertEquals(2, result.paths.count { !it.isBaseLine })
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun aSingleNumberedMoveOfTheFileIsEnough() {
        val short = italianFile.replace("# Shows from: 1. e4 e5 2. Nf3 Nc6 3. Bc4", "# Shows from: 3. Bc4")
        assertEquals(italianUci, OpeningVariationParser.parseFileContent(short).showsFrom)
        // Black's moves too, and from a branch rather than the base line
        val black = italianFile.replace("# Shows from: 1. e4 e5 2. Nf3 Nc6 3. Bc4", "# shows from: 3... Be7")
        assertEquals(italianUci + "f8e7", OpeningVariationParser.parseFileContent(black).showsFrom)
    }

    @Test
    fun movesThatDontFitAreReported() {
        val wrong = italianFile.replace("# Shows from: 1. e4 e5 2. Nf3 Nc6 3. Bc4", "# Shows from: 3. Bb5")
        val result = OpeningVariationParser.parseFileContent(wrong)
        assertNull(result.showsFrom)
        assertTrue(result.errors.single().contains("Shows from"))
        // A file without the line has no point, and no error
        val none = OpeningVariationParser.parseFileContent(italianFile.lines().drop(2).joinToString("\n"))
        assertNull(none.showsFrom)
        assertTrue(none.errors.isEmpty())
    }

    private val italian = Opening(
        id = "italian", name = "Italian Game", targetColor = PieceColor.WHITE,
        movesUci = italianUci + listOf("f8c5"), movesSan = ""
    )

    private fun detect(history: List<String>, showsFrom: List<String>?) =
        OpeningDatabase.detectOpening(history, listOf(italian), showsFromFor = { showsFrom }) { listOf(it.movesUci) }

    @Test
    fun theNameShowsOnlyFromThatPoint() {
        for (plies in 1..4) assertNull("after $plies plies", detect(italianUci.take(plies), italianUci))
        assertEquals("italian", detect(italianUci, italianUci)?.id)
        assertEquals("italian", detect(italianUci + listOf("g8f6", "d2d3"), italianUci)?.id)
        // Without the line, as before: from the first move that agrees
        assertEquals("italian", detect(listOf("e2e4"), null)?.id)
    }

    @Test
    fun anyMoveOrderReachingThePointCounts() {
        // 1. Nf3 Nc6 2. e4 e5 3. Bc4 reaches the same position
        val transposed = listOf("g1f3", "b8c6", "e2e4", "e7e5", "f1c4")
        assertNull(detect(transposed.take(4), italianUci))
        assertEquals("italian", detect(transposed, italianUci)?.id)
    }

    @Test
    fun theLongerOpeningWinsOnceBothAreNamed() {
        val evansUci = italianUci + listOf("f8c5", "b2b4")
        val evans = Opening(id = "evans", name = "Evans Gambit", targetColor = PieceColor.WHITE, movesUci = evansUci, movesSan = "")
        val points = mapOf("italian" to italianUci, "evans" to evansUci)
        fun detectBoth(history: List<String>) = OpeningDatabase.detectOpening(
            history, listOf(italian, evans), showsFromFor = { points[it.id] }
        ) { listOf(it.movesUci) }?.id
        assertNull(detectBoth(italianUci.take(4)))
        assertEquals("italian", detectBoth(italianUci + "f8c5"))
        assertEquals("evans", detectBoth(evansUci))
    }

    @Test
    fun recordingInTheStudioKeepsTheHeader() {
        val merged = OpeningVariationParser.mergeNewVariations(
            italianFile, listOf(listOf("e4", "e5", "Nf3", "Nc6", "Bc4", "Nf6", "Ng5"))
        )
        assertTrue(merged, merged.lines()[0] == "# Side: White")
        assertTrue(merged, merged.lines()[1] == "# Shows from: 1. e4 e5 2. Nf3 Nc6 3. Bc4")
        val result = OpeningVariationParser.parseFileContent(merged)
        assertEquals(italianUci, result.showsFrom)
        assertTrue(result.paths.any { it.movesSan.takeLast(2) == listOf("Nf6", "Ng5") })
    }

    @Test
    fun readsTheNameFromTheFile() {
        val named = "# Name: Italian Game\n$italianFile"
        assertEquals("Italian Game", OpeningVariationParser.parseFileContent(named).name)
        assertEquals("Italian Game", OpeningVariationParser.header(named, OpeningVariationParser.NAME))
        assertEquals("White", OpeningVariationParser.header(named, OpeningVariationParser.SIDE))
        assertNull(OpeningVariationParser.parseFileContent(italianFile).name)
    }

    @Test
    fun headersAreSetInOneOrderAtTheTop() {
        val content = "1. e4 e5 2. Nf3 Nc6 3. Bc4\n# Shows from: 3. Bc4\n# a note\n   Bc5 4. c3"
        val updated = OpeningVariationParser.withHeaders(
            content, mapOf(OpeningVariationParser.SIDE to "White", OpeningVariationParser.NAME to "Italian Game")
        )
        assertEquals(
            listOf(
                "# Name: Italian Game", "# Side: White", "# Shows from: 3. Bc4",
                "1. e4 e5 2. Nf3 Nc6 3. Bc4", "# a note", "   Bc5 4. c3"
            ),
            updated.lines()
        )
        // Setting a header again replaces it; null removes it; moves read as before
        val renamed = OpeningVariationParser.withHeaders(
            updated, mapOf(OpeningVariationParser.NAME to "Giuoco Piano", OpeningVariationParser.SHOWS_FROM_KEY to null)
        )
        assertEquals(listOf("# Name: Giuoco Piano", "# Side: White"), renamed.lines().take(2))
        assertTrue(renamed.lines().none { it.startsWith("# Shows from") })
        assertEquals(
            OpeningVariationParser.parseFileContent(content).paths.map { it.movesUci },
            OpeningVariationParser.parseFileContent(renamed).paths.map { it.movesUci }
        )
    }

    @Test
    fun recordingKeepsTheNameToo() {
        val named = "# Name: Italian Game\n$italianFile"
        val merged = OpeningVariationParser.mergeNewVariations(
            named, listOf(listOf("e4", "e5", "Nf3", "Nc6", "Bc4", "Nf6", "Ng5"))
        )
        assertEquals("Italian Game", OpeningVariationParser.header(merged, OpeningVariationParser.NAME))
    }
}
