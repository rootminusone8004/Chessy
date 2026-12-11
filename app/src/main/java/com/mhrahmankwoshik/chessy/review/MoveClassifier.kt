package com.mhrahmankwoshik.chessy.review

import com.mhrahmankwoshik.chessy.data.model.Move
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.data.model.PieceType
import com.mhrahmankwoshik.chessy.engine.Evaluation
import com.mhrahmankwoshik.chessy.engine.PositionAnalysis
import com.mhrahmankwoshik.chessy.game.ChessBoard
import com.mhrahmankwoshik.chessy.game.MoveGenerator

/**
 * Classifies a single move from engine analyses, following chess.com's help article
 * "How are moves classified?" (Classification V2):
 *
 * - Best to Blunder come from expected points lost: the mover's winning chances with the
 *   engine's best move minus their chances after the move played. Limits from the article's
 *   table: Best 0, Excellent up to 0.02, Good 0.05, Inaccuracy 0.10, Mistake 0.20, Blunder
 *   above (here in percent: 2, 5, 10, 20).
 * - Great: best or nearly best, and critical to the outcome: turns a losing position into an
 *   equal one, an equal one into a winning one, or is the only good move.
 * - Brilliant: best or nearly best, a good piece sacrifice, not in a bad position afterwards,
 *   and not completely winning even without it.
 * - Miss: failing to capitalise on the opponent's mistake, missing the chance to improve
 *   (e.g. to a winning position), often ending equal or worse. "Often", not always: a move
 *   that still gains from the opponent's slip, but lets most of it go, is a Miss rather than
 *   a Blunder. Only a move that leaves the mover worse off than before the slip is judged by
 *   the table alone.
 * - A move that delivers checkmate is always at least Best.
 *
 * Chess.com also adjusts winning chances and these rules for the player's rating; its formula
 * is not published, so a fixed curve is used here (see [Evaluation.whiteWinPercent]).
 */
object MoveClassifier {

    data class Input(
        val boardBefore: ChessBoard,
        val boardAfter: ChessBoard,
        val move: Move,
        val before: PositionAnalysis,
        val after: PositionAnalysis,
        /** The move is part of a known opening line (or was played from the opening book). */
        val isBook: Boolean,
        /**
         * Analysis of the position before the opponent's preceding move (i.e. right after the
         * mover's own previous move), or null if there is none. Shows whether the opponent's
         * last move handed the mover a chance, for Great and Miss.
         */
        val beforeOpponentMove: PositionAnalysis? = null
    )

    private const val EXCELLENT_MAX = 2.0
    private const val GOOD_MAX = 5.0
    private const val INACCURACY_MAX = 10.0
    private const val MISTAKE_MAX = 20.0

    /**
     * Winning chances at or above this count as a winning position, at or below [LOSING_MAX]
     * as a losing one, in between as equal. 67% is about +2 pawns on the win-chance curve.
     */
    private const val WINNING_MIN = 67.0
    private const val LOSING_MAX = 33.0

    /** Net material, in centipawns, a move must give up to count as a sacrifice. */
    private const val SACRIFICE_MIN = 100

    private enum class Outlook { LOSING, EQUAL, WINNING }

    private fun outlook(win: Double) = when {
        win >= WINNING_MIN -> Outlook.WINNING
        win <= LOSING_MAX -> Outlook.LOSING
        else -> Outlook.EQUAL
    }

    fun classify(input: Input): MoveClassification {
        if (input.isBook) return MoveClassification.BOOK

        val mover = input.boardBefore.activeColor
        fun win(e: Evaluation) = if (mover == PieceColor.WHITE) e.whiteWinPercent else 100.0 - e.whiteWinPercent

        val bestWin = win(input.before.evaluation)
        val playedWin = win(input.after.evaluation)
        val loss = (bestWin - playedWin).coerceAtLeast(0.0)
        // Checkmate can't be bettered, even when the engine preferred a different mate.
        val deliversMate = input.after.evaluation.mateIn == 0 && playedWin == 100.0
        val isBest = deliversMate || input.before.bestMove?.let { sameMove(it, input.move.uci) } == true
        val nearlyBest = isBest || loss <= EXCELLENT_MAX
        val secondWin = input.before.secondBest?.let { win(it) }
        // Where the mover stood before the opponent's last move.
        val priorWin = input.beforeOpponentMove?.let { win(it.evaluation) }

        // Brilliant: a good piece sacrifice, best or nearly best, not leaving a bad position,
        // and not already completely winning without it (the next-best move isn't winning).
        if (nearlyBest &&
            outlook(playedWin) != Outlook.LOSING &&
            // Without a second line (engine has no MultiPV), judge by the best line instead.
            outlook(secondWin ?: bestWin) != Outlook.WINNING &&
            isSacrifice(input.boardBefore, input.boardAfter, input.move)
        ) {
            return MoveClassification.BRILLIANT
        }

        if (nearlyBest) {
            // Turns losing into equal, or equal into winning (after the opponent's slip).
            val turnsTheGame = priorWin != null && outlook(playedWin) > outlook(priorWin)
            // The only good move: every other move would be at least a Mistake.
            val onlyGoodMove = secondWin != null && bestWin - secondWin > INACCURACY_MAX
            if (turnsTheGame || onlyGoodMove) return MoveClassification.GREAT
        }

        if (isBest) return MoveClassification.BEST

        // Miss: the opponent's last move offered a better outcome than the mover had before it,
        // and this move let (most of) it slip. It may still leave the mover better off than
        // before the opponent's mistake (e.g. winning a knight when the queen was hanging);
        // that is a missed chance, not a Blunder. Ending worse off than before the slip is
        // judged by the table below.
        if (priorWin != null &&
            outlook(bestWin) > outlook(priorWin) &&
            outlook(playedWin) >= outlook(priorWin) &&
            loss > GOOD_MAX
        ) {
            return MoveClassification.MISS
        }

        return when {
            loss <= EXCELLENT_MAX -> MoveClassification.EXCELLENT
            loss <= GOOD_MAX -> MoveClassification.GOOD
            loss <= INACCURACY_MAX -> MoveClassification.INACCURACY
            loss <= MISTAKE_MAX -> MoveClassification.MISTAKE
            else -> MoveClassification.BLUNDER
        }
    }

    /** UCI moves are compared ignoring case; Stockfish always gives promotions in lower case. */
    private fun sameMove(a: String, b: String) = a.equals(b, ignoreCase = true)

    /**
     * True when the move puts a piece (not a pawn or king) where the opponent can win material
     * by taking it: it is attacked and either undefended or attacked by a cheaper piece, and
     * what the mover gets back is worth clearly less than what they give up.
     */
    fun isSacrifice(boardBefore: ChessBoard, boardAfter: ChessBoard, move: Move): Boolean {
        val moved = boardBefore.getPiece(move.from) ?: return false
        if (moved.type == PieceType.PAWN && move.promotion == null) return false
        if (moved.type == PieceType.KING) return false

        val landed = boardAfter.getPiece(move.to) ?: return false
        val capturedValue = (move.capturedPiece ?: boardBefore.getPiece(move.to))?.type?.value ?: 0

        val captures = MoveGenerator.generateLegalMoves(boardAfter).filter { it.to == move.to }
        if (captures.isEmpty()) return false
        val cheapestAttacker = captures.mapNotNull { boardAfter.getPiece(it.from)?.type?.value }.minOrNull() ?: return false

        val defended = MoveGenerator.isSquareAttacked(boardAfter, move.to, moved.color)
        val regained = capturedValue + if (defended) cheapestAttacker else 0
        return landed.type.value - regained > SACRIFICE_MIN
    }
}
