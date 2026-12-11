package com.mhrahmankwoshik.chessy

import com.mhrahmankwoshik.chessy.data.model.Move
import com.mhrahmankwoshik.chessy.engine.EvalEngine
import com.mhrahmankwoshik.chessy.engine.Evaluation
import com.mhrahmankwoshik.chessy.engine.PositionAnalysis
import com.mhrahmankwoshik.chessy.game.ChessBoard
import com.mhrahmankwoshik.chessy.game.MoveGenerator
import com.mhrahmankwoshik.chessy.review.MoveClassification
import com.mhrahmankwoshik.chessy.review.MoveClassifier
import com.mhrahmankwoshik.chessy.review.MoveReviewer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoveClassifierTest {

    private fun board(fen: String) = ChessBoard().apply { loadFen(fen) }

    /** Plays [uci] on [fen] and returns the boards before/after and the legal move. */
    private fun play(fen: String, uci: String): Triple<ChessBoard, ChessBoard, Move> {
        val before = board(fen)
        val move = MoveGenerator.generateLegalMoves(before).first { it.uci == uci }
        val after = before.copy().apply { applyMove(move) }
        return Triple(before, after, move)
    }

    private fun classify(
        fen: String,
        uci: String,
        beforeCp: Int,
        bestMove: String,
        afterCp: Int,
        secondCp: Int? = null,
        priorCp: Int? = null,
        isBook: Boolean = false
    ): MoveClassification {
        val (before, after, move) = play(fen, uci)
        return MoveClassifier.classify(
            MoveClassifier.Input(
                boardBefore = before,
                boardAfter = after,
                move = move,
                before = PositionAnalysis(Evaluation(beforeCp), bestMove, secondCp?.let { Evaluation(it) }),
                after = PositionAnalysis(Evaluation(afterCp), null, null),
                isBook = isBook,
                beforeOpponentMove = priorCp?.let { PositionAnalysis(Evaluation(it), null, null) }
            )
        )
    }

    private val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    @Test
    fun engineBestMoveIsBest() {
        assertEquals(MoveClassification.BEST, classify(start, "e2e4", 30, "e2e4", 30, secondCp = 25))
    }

    @Test
    fun onlyGoodMoveIsGreat() {
        // Best keeps equality, the second-best line loses heavily.
        assertEquals(MoveClassification.GREAT, classify(start, "e2e4", 0, "e2e4", 0, secondCp = -300))
    }

    @Test
    fun lossThresholdsFollowExpectedPoints() {
        assertEquals(MoveClassification.EXCELLENT, classify(start, "d2d4", 30, "e2e4", 25))
        assertEquals(MoveClassification.GOOD, classify(start, "d2d4", 30, "e2e4", 0))
        assertEquals(MoveClassification.INACCURACY, classify(start, "d2d4", 30, "e2e4", -50))
        assertEquals(MoveClassification.MISTAKE, classify(start, "d2d4", 30, "e2e4", -120))
        assertEquals(MoveClassification.BLUNDER, classify(start, "d2d4", 30, "e2e4", -400))
    }

    @Test
    fun losingAPawnWhenFarAheadIsNotABlunder() {
        // +9 to +8: barely changes the winning chances.
        assertEquals(MoveClassification.EXCELLENT, classify(start, "d2d4", 900, "e2e4", 800))
    }

    @Test
    fun blackMovesAreJudgedFromBlacksSide() {
        val fen = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1"
        // Black's move hands White +4 (White's point of view).
        assertEquals(MoveClassification.BLUNDER, classify(fen, "f7f6", 30, "e7e5", 400))
    }

    @Test
    fun failingToPunishAMistakeIsAMiss() {
        // Equal before the opponent's blunder, +4 available, but the move only keeps +1.5.
        assertEquals(MoveClassification.MISS, classify(start, "d2d4", 400, "e2e4", 150, priorCp = 0))
    }

    @Test
    fun partialGainAfterTheOpponentsBlunderIsAMissNotABlunder() {
        // Equal, then the opponent hangs their queen (+9 available). Winning a knight instead
        // (+3) is a big leap from equal, but lets most of the chance go: a Miss.
        assertEquals(MoveClassification.MISS, classify(start, "d2d4", 900, "e2e4", 300, priorCp = 0))
    }

    @Test
    fun endingWorseThanBeforeTheOpponentsSlipIsJudgedByTheTable() {
        // Equal before the slip; the move leaves the mover losing: a plain Blunder.
        assertEquals(MoveClassification.BLUNDER, classify(start, "d2d4", 900, "e2e4", -300, priorCp = 0))
    }

    @Test
    fun whiteCheckmateIsBestEvenWhenTheEnginePreferredAnotherMove() {
        // Scholar's mate position: 4.Qxf7# is mate, but pretend the engine named another move.
        val fen = "r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq - 4 4"
        val (before, after, move) = play(fen, "h5f7")
        val result = MoveClassifier.classify(
            MoveClassifier.Input(
                boardBefore = before,
                boardAfter = after,
                move = move,
                before = PositionAnalysis(Evaluation(mateIn = 1, centipawns = 100_000), "c4f7", Evaluation(500)),
                after = MoveReviewer.terminalAnalysis(after)!!,
                isBook = false
            )
        )
        assertTrue(result == MoveClassification.BEST || result == MoveClassification.GREAT)
    }

    @Test
    fun finishedGamesFavourTheWinner() {
        assertTrue(Evaluation.whiteMates().favoursWhite)
        assertEquals(100.0, Evaluation.whiteMates().whiteWinPercent, 0.0)
        assertFalse(Evaluation.blackMates().favoursWhite)
        assertEquals(0.0, Evaluation.blackMates().whiteWinPercent, 0.0)
    }

    @Test
    fun sameLossWithoutAnOpponentMistakeIsAMistake() {
        // Already +4 before the opponent's move: dropping to +1.5 is your own mistake.
        assertEquals(MoveClassification.MISTAKE, classify(start, "d2d4", 400, "e2e4", 150, priorCp = 400))
    }

    @Test
    fun turningLosingIntoEqualIsGreat() {
        // -3 before the opponent's slip; the move takes the chance and equalises.
        assertEquals(MoveClassification.GREAT, classify(start, "e2e4", 0, "e2e4", 0, secondCp = -20, priorCp = -300))
    }

    @Test
    fun turningEqualIntoWinningIsGreat() {
        assertEquals(MoveClassification.GREAT, classify(start, "d2d4", 300, "e2e4", 290, secondCp = 280, priorCp = 0))
    }

    @Test
    fun bookMoveIsBook() {
        assertEquals(MoveClassification.BOOK, classify(start, "e2e4", 0, "d2d4", -500, isBook = true))
    }

    @Test
    fun soundPieceSacrificeIsBrilliant() {
        // Bxf7+ gives the bishop to the king, but the engine says White is still better.
        val fen = "r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4"
        assertEquals(MoveClassification.BRILLIANT, classify(fen, "c4f7", 40, "c4f7", 60, secondCp = 30))
    }

    @Test
    fun sacrificeWhenAlreadyWinningAnywayIsNotBrilliant() {
        val fen = "r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4"
        assertEquals(MoveClassification.BEST, classify(fen, "c4f7", 450, "c4f7", 450, secondCp = 400))
    }

    @Test
    fun sacrificeLeavingABadPositionIsNotBrilliant() {
        val fen = "r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4"
        // Best move, but the mover is still losing afterwards.
        assertEquals(MoveClassification.BEST, classify(fen, "c4f7", -400, "c4f7", -400, secondCp = -420))
    }

    @Test
    fun unsoundSacrificeIsNotBrilliant() {
        val fen = "r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4"
        assertEquals(MoveClassification.BLUNDER, classify(fen, "c4f7", 40, "e1g1", -300))
    }

    @Test
    fun sacrificeDetection() {
        // Nxe5 wins a pawn but leaves the knight to Nc6 with no defender: a sacrifice.
        val fen = "r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3"
        val (before, after, move) = play(fen, "f3e5")
        assertTrue(MoveClassifier.isSacrifice(before, after, move))

        // Bxc6 in the Ruy Lopez trades bishop for knight: not a sacrifice.
        val ruy = "r1bqkbnr/1ppp1ppp/p1n5/1B2p3/4P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 0 4"
        val (b2, a2, m2) = play(ruy, "b5c6")
        assertFalse(MoveClassifier.isSacrifice(b2, a2, m2))

        // A quiet developing move is not either.
        val (b3, a3, m3) = play(start, "g1f3")
        assertFalse(MoveClassifier.isSacrifice(b3, a3, m3))
    }

    @Test
    fun parsesScoresFromWhitesPointOfView() {
        val white = EvalEngine.parseInfoLine("info depth 12 multipv 1 score cp 35 nodes 1 pv e2e4", true)!!
        assertEquals(1, white.first)
        assertEquals(35, white.second.centipawns)

        val black = EvalEngine.parseInfoLine("info depth 12 multipv 2 score cp 35 nodes 1 pv e7e5", false)!!
        assertEquals(2, black.first)
        assertEquals(-35, black.second.centipawns)

        val mate = EvalEngine.parseInfoLine("info depth 9 score mate -2 pv a1a2", false)!!.second
        assertEquals(2, mate.mateIn)
        assertTrue(mate.favoursWhite)

        assertNull(EvalEngine.parseInfoLine("info depth 9 score cp 20 lowerbound", true))
        assertNull(EvalEngine.parseInfo("info depth 9 multipv 2 score cp 20", true))
    }

    @Test
    fun checkmateNeedsNoEngine() {
        // Fool's mate: White is mated.
        val mated = board("rnb1kbnr/pppp1ppp/8/4p3/6Pq/5P2/PPPPP2P/RNBQKBNR w KQkq - 1 3")
        val analysis = MoveReviewer.terminalAnalysis(mated)!!
        assertFalse(analysis.evaluation.favoursWhite)
        assertEquals(0.0, analysis.evaluation.whiteWinPercent, 0.0)
    }
}
