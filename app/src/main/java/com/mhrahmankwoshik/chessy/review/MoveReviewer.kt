package com.mhrahmankwoshik.chessy.review

import com.mhrahmankwoshik.chessy.data.model.GameStatus
import com.mhrahmankwoshik.chessy.data.model.Move
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.engine.EvalEngine
import com.mhrahmankwoshik.chessy.engine.Evaluation
import com.mhrahmankwoshik.chessy.engine.PositionAnalysis
import com.mhrahmankwoshik.chessy.game.ChessBoard
import com.mhrahmankwoshik.chessy.game.MoveGenerator

/**
 * Classifies the moves of a game, analysing positions one at a time on the eval bridge.
 * Analyses are cached by FEN, so undoing, replaying or a new move only costs the positions
 * not yet seen (the position after one move is the position before the next).
 */
class MoveReviewer(private val engine: EvalEngine) {

    data class Ply(
        val before: ChessBoard,
        val after: ChessBoard,
        val move: Move,
        val isBook: Boolean
    )

    private val cache = LinkedHashMap<String, PositionAnalysis>()

    fun clearCache() = cache.clear()

    /** Classifies every ply whose positions are already analysed; null for the rest. */
    fun classifyCached(plies: List<Ply>): List<MoveClassification?> {
        return plies.mapIndexed { i, ply ->
            if (ply.isBook) return@mapIndexed MoveClassification.BOOK
            val before = analysisFor(ply.before) ?: return@mapIndexed null
            val after = analysisFor(ply.after) ?: return@mapIndexed null
            // The position before the opponent's last move. Wait for it, so a label doesn't
            // change once shown.
            val previous = plies.getOrNull(i - 1)
            val beforeOpponent = previous?.let { analysisFor(it.before) }
            if (previous != null && beforeOpponent == null) return@mapIndexed null
            MoveClassifier.classify(
                MoveClassifier.Input(ply.before, ply.after, ply.move, before, after, false, beforeOpponent)
            )
        }
    }

    /**
     * Analyses every position the plies need, newest first so the latest move is labelled
     * soonest, reporting the classifications after each new analysis.
     * Returns false if the eval bridge could not be reached.
     */
    suspend fun review(
        plies: List<Ply>,
        port: Int,
        depth: Int,
        onProgress: suspend (List<MoveClassification?>) -> Unit
    ): Boolean {
        onProgress(classifyCached(plies))
        for ((i, ply) in plies.withIndex().reversed()) {
            if (ply.isBook) continue
            val needed = listOfNotNull(ply.after, ply.before, plies.getOrNull(i - 1)?.before)
            for (board in needed) {
                if (analysisFor(board) != null) continue
                val fen = board.toFen()
                val analysis = engine.analysePosition(fen, port, depth) ?: return false
                store(fen, analysis)
                onProgress(classifyCached(plies))
            }
        }
        return true
    }

    private fun analysisFor(board: ChessBoard): PositionAnalysis? {
        val fen = board.toFen()
        return cache[fen] ?: terminalAnalysis(board)
    }

    private fun store(fen: String, analysis: PositionAnalysis) {
        cache[fen] = analysis
        if (cache.size > MAX_CACHE) {
            cache.remove(cache.keys.first())
        }
    }

    companion object {
        private const val MAX_CACHE = 1000

        /** Finished positions need no engine: the result is already known. */
        fun terminalAnalysis(board: ChessBoard): PositionAnalysis? {
            val evaluation = when (MoveGenerator.getGameStatus(board)) {
                GameStatus.CHECKMATE ->
                    if (board.activeColor == PieceColor.WHITE) Evaluation.blackMates() else Evaluation.whiteMates()
                GameStatus.STALEMATE,
                GameStatus.DRAW_INSUFFICIENT_MATERIAL,
                GameStatus.DRAW_FIFTY_MOVES,
                GameStatus.DRAW_REPETITION -> Evaluation()
                else -> return null
            }
            return PositionAnalysis(evaluation, bestMove = null, secondBest = null)
        }
    }
}
