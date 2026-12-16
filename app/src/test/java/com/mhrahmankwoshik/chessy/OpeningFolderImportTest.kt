package com.mhrahmankwoshik.chessy

import com.mhrahmankwoshik.chessy.data.OpeningFolderImport
import com.mhrahmankwoshik.chessy.data.OpeningFolderImport.Source
import com.mhrahmankwoshik.chessy.data.model.Opening
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningFolderImportTest {

    private val scotch = "1. e4 e5 2. Nf3 Nc6 3. d4 exd4 4. Bc4\n   Bb4+ 5. c3"
    private val budapest = "1. d4 Nf6 2. c4 e5 3. dxe5 Ng4"

    private fun ids(): (String) -> String {
        var n = 0
        return { name -> "${name.lowercase().replace(' ', '_')}_${n++}" }
    }

    @Test
    fun namesComeFromFileNames() {
        assertEquals("Scotch Gambit", OpeningFolderImport.nameOf("scotch_gambit.txt"))
        assertEquals("Budapest Gambit", OpeningFolderImport.nameOf("black/budapest-gambit.txt"))
        // Names already capitalised are kept as written
        assertEquals("King's Gambit QGA", OpeningFolderImport.nameOf("King's_Gambit_QGA.txt"))
    }

    @Test
    fun sidesComeFromTheFileItsNameOrItsFolder() {
        assertEquals(PieceColor.BLACK, OpeningFolderImport.sideOf(Source("x.txt", "# Side: Black\n$budapest")))
        assertEquals(PieceColor.WHITE, OpeningFolderImport.sideOf(Source("x.txt", "// side: white\n$scotch")))
        assertEquals(PieceColor.BLACK, OpeningFolderImport.sideOf(Source("black/budapest.txt", budapest)))
        assertEquals(PieceColor.WHITE, OpeningFolderImport.sideOf(Source("scotch_white.txt", scotch)))
        // The file name wins over its folder
        assertEquals(PieceColor.WHITE, OpeningFolderImport.sideOf(Source("black/white_trap.txt", scotch)))
        // Words merely containing the letters don't count, and neither does a name saying both
        assertNull(OpeningFolderImport.sideOf(Source("blackburne_shilling.txt", scotch)))
        assertNull(OpeningFolderImport.sideOf(Source("white_vs_black.txt", scotch)))
        assertNull(OpeningFolderImport.sideOf(Source("scotch.txt", scotch)))
    }

    @Test
    fun importsEveryValidFileAndSkipsTheRest() {
        val plan = OpeningFolderImport.plan(
            listOf(
                Source("scotch_gambit.txt", scotch),
                Source("black/budapest.txt", budapest),
                Source("notes.txt", "remember to buy milk"),
                Source("sub/scotch_gambit.txt", scotch)
            ),
            existing = emptyList(),
            defaultSide = PieceColor.WHITE,
            newId = ids()
        )
        assertEquals(listOf("Budapest", "Scotch Gambit"), plan.planned.map { it.opening.name })
        val budapestOpening = plan.planned.first { it.opening.name == "Budapest" }.opening
        assertEquals(PieceColor.BLACK, budapestOpening.targetColor)
        assertEquals(listOf("d2d4", "g8f6", "c2c4", "e7e5", "d4e5", "f6g4"), budapestOpening.movesUci)
        assertEquals(PieceColor.WHITE, plan.planned.first { it.opening.name == "Scotch Gambit" }.opening.targetColor)
        assertTrue(plan.planned.none { it.updates })
        assertEquals(listOf("notes.txt", "sub/scotch_gambit.txt"), plan.skipped.map { it.first })
    }

    @Test
    fun theSideAskedForGoesOnlyToOpeningsNothingElseDecides() {
        val sources = listOf(Source("scotch.txt", scotch), Source("budapest_black.txt", budapest))
        assertEquals(listOf("scotch.txt"), OpeningFolderImport.undecided(sources, emptyList()).map { it.path })
        val plan = OpeningFolderImport.plan(sources, emptyList(), PieceColor.BLACK, ids())
        assertEquals(PieceColor.BLACK, plan.planned.first { it.opening.name == "Scotch" }.opening.targetColor)
        assertEquals(PieceColor.BLACK, plan.planned.first { it.opening.name == "Budapest Black" }.opening.targetColor)
    }

    @Test
    fun importingAgainUpdatesInsteadOfAddingCopies() {
        val old = Opening(
            id = "scotch_gambit_1", name = "Scotch Gambit", targetColor = PieceColor.WHITE,
            movesUci = listOf("e2e4"), movesSan = "1. e4", description = "my notes"
        )
        val sources = listOf(Source("scotch_gambit.txt", scotch))
        // Its side is known from the gambit it updates, so nothing needs asking
        assertTrue(OpeningFolderImport.undecided(sources, listOf(old)).isEmpty())
        val plan = OpeningFolderImport.plan(sources, listOf(old), PieceColor.BLACK, ids())
        val updated = plan.planned.single()
        assertTrue(updated.updates)
        assertEquals("scotch_gambit_1", updated.opening.id)
        assertEquals(PieceColor.WHITE, updated.opening.targetColor)
        assertEquals("my notes", updated.opening.description)
        assertEquals(7, updated.opening.movesUci.size)
        assertFalse(updated.content.isBlank())
    }

    @Test
    fun aNameInTheFileWinsOverTheFileName() {
        val source = Source("gambits/file_17.txt", "# Name: Budapest Gambit\n# Side: Black\n$budapest")
        assertEquals("Budapest Gambit", OpeningFolderImport.nameOf(source))
        val plan = OpeningFolderImport.plan(listOf(source), emptyList(), PieceColor.WHITE, ids())
        assertEquals("Budapest Gambit", plan.planned.single().opening.name)
        assertEquals(PieceColor.BLACK, plan.planned.single().opening.targetColor)
        // Two files naming the same opening: the second is skipped
        val twice = OpeningFolderImport.plan(
            listOf(source, Source("other.txt", "# Name: budapest gambit\n$budapest")), emptyList(), PieceColor.WHITE, ids()
        )
        assertEquals(1, twice.planned.size)
        assertEquals(1, twice.skipped.size)
    }
}
