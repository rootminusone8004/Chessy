package com.mhrahmankwoshik.chessy.engine

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.coroutines.cancellation.CancellationException

/**
 * A position evaluation, always from White's point of view.
 * [centipawns] is used when [mateIn] is null; [mateIn] > 0 means White mates, < 0 means Black mates.
 */
data class Evaluation(
    val centipawns: Int = 0,
    val mateIn: Int? = null,
    val depth: Int = 0
) {
    /** Short label for the bar, e.g. "+1.3", "-0.4", "M3". */
    val label: String
        get() = when {
            mateIn != null && mateIn == 0 -> "#"
            mateIn != null -> "M${kotlin.math.abs(mateIn)}"
            else -> {
                val pawns = centipawns / 100.0
                String.format(java.util.Locale.US, if (pawns >= 0) "+%.1f" else "%.1f", pawns)
            }
        }

    /**
     * White's winning chances in percent (0..100), using Lichess's win-chance curve. Move
     * classification compares these rather than raw centipawns, so a pawn lost at +8 counts
     * for far less than a pawn lost at 0.
     */
    val whiteWinPercent: Double
        get() {
            if (mateIn != null) return if (favoursWhite) 100.0 else 0.0
            val winChance = 2.0 / (1.0 + kotlin.math.exp(-0.00368208 * centipawns)) - 1.0
            return 50.0 + 50.0 * winChance
        }

    /** True when the evaluation favours White (or is level). */
    val favoursWhite: Boolean
        get() = if (mateIn != null) mateIn > 0 else centipawns >= 0

    companion object {
        fun whiteMates() = Evaluation(mateIn = 0, centipawns = 100_000)
        fun blackMates() = Evaluation(mateIn = 0, centipawns = -100_000)
    }
}

/**
 * Analyses positions on a second Stockfish instance behind its own socat bridge, e.g.
 * `socat TCP-LISTEN:2223,reuseaddr,fork EXEC:stockfish`, so evaluation never competes
 * with the engine that plays the moves.
 *
 * Each analysis uses a fresh connection; closing it ends that Stockfish process, which is
 * how a search is abandoned when the position changes.
 */
/**
 * Result of a complete search of one position: the evaluation of the best line, the best
 * move, and the evaluation of the second-best line (null when there is only one legal move).
 */
data class PositionAnalysis(
    val evaluation: Evaluation,
    val bestMove: String?,
    val secondBest: Evaluation?
)

class EvalEngine {

    /**
     * Analyses [fen] up to [depth], calling [onUpdate] with each new evaluation as the search
     * deepens. Returns false if the bridge could not be reached. Cancel the calling coroutine
     * to abandon the search.
     */
    suspend fun analyse(
        fen: String,
        port: Int,
        depth: Int,
        onUpdate: suspend (Evaluation) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val whiteToMove = fen.split(" ").getOrNull(1) != "b"
        val socket = Socket()
        // Closing the socket is the only way to unblock readLine() when the coroutine is cancelled.
        val closer = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion {
            try { socket.close() } catch (_: Exception) {}
        }
        try {
            socket.connect(InetSocketAddress("127.0.0.1", port), 1500)
            socket.soTimeout = 20_000

            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

            writer.write("uci\n")
            writer.write("position fen $fen\n")
            writer.write("go depth $depth\n")
            writer.flush()

            while (true) {
                currentCoroutineContext().ensureActive()
                val line = reader.readLine() ?: break
                if (line.startsWith("bestmove")) break
                val eval = parseInfo(line, whiteToMove) ?: continue
                onUpdate(eval)
            }
            try {
                writer.write("quit\n")
                writer.flush()
            } catch (_: Exception) {}
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Eval bridge on port $port unavailable: ${e.message}")
            false
        } finally {
            closer?.dispose()
            try { socket.close() } catch (_: Exception) {}
        }
    }

    /**
     * Searches [fen] to [depth] with two principal variations and returns the final result,
     * or null if the bridge could not be reached or closed early. Used for move classification.
     */
    suspend fun analysePosition(fen: String, port: Int, depth: Int): PositionAnalysis? = withContext(Dispatchers.IO) {
        val whiteToMove = fen.split(" ").getOrNull(1) != "b"
        val socket = Socket()
        val closer = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion {
            try { socket.close() } catch (_: Exception) {}
        }
        try {
            socket.connect(InetSocketAddress("127.0.0.1", port), 1500)
            socket.soTimeout = 30_000

            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

            writer.write("uci\n")
            writer.write("setoption name MultiPV value 2\n")
            writer.write("position fen $fen\n")
            writer.write("go depth $depth\n")
            writer.flush()

            var best: Evaluation? = null
            var second: Evaluation? = null
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = reader.readLine() ?: return@withContext null
                if (line.startsWith("bestmove")) {
                    val move = line.split(" ").getOrNull(1)?.takeIf { it != "(none)" }
                    try {
                        writer.write("quit\n")
                        writer.flush()
                    } catch (_: Exception) {}
                    val evaluation = best ?: return@withContext null
                    // A second line from a shallower depth than the best line is stale.
                    val secondBest = second?.takeIf { it.depth >= evaluation.depth }
                    return@withContext PositionAnalysis(evaluation, move, secondBest)
                }
                val (pv, eval) = parseInfoLine(line, whiteToMove) ?: continue
                if (pv == 1) best = eval else if (pv == 2) second = eval
            }
            @Suppress("UNREACHABLE_CODE")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Analysis bridge on port $port unavailable: ${e.message}")
            null
        } finally {
            closer?.dispose()
            try { socket.close() } catch (_: Exception) {}
        }
    }

    companion object {
        private const val TAG = "EvalEngine"
        private val SCORE = Regex("""\bscore (cp|mate) (-?\d+)""")
        private val DEPTH = Regex("""\bdepth (\d+)""")
        private val MULTIPV = Regex("""\bmultipv (\d+)""")

        /**
         * Parses a UCI `info` line into an evaluation from White's point of view, or null if
         * the line carries no usable score (no score, a bound, or a secondary PV).
         */
        internal fun parseInfo(line: String, whiteToMove: Boolean): Evaluation? {
            val (pv, eval) = parseInfoLine(line, whiteToMove) ?: return null
            return if (pv == 1) eval else null
        }

        /**
         * Parses a UCI `info` line into its PV number (1 when absent) and evaluation from
         * White's point of view, or null if the line carries no usable score.
         */
        internal fun parseInfoLine(line: String, whiteToMove: Boolean): Pair<Int, Evaluation>? {
            if (!line.startsWith("info ")) return null
            if (line.contains(" lowerbound") || line.contains(" upperbound")) return null
            val multipv = MULTIPV.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val score = SCORE.find(line) ?: return null
            val value = score.groupValues[2].toIntOrNull() ?: return null
            val depth = DEPTH.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val sign = if (whiteToMove) 1 else -1

            val eval = if (score.groupValues[1] == "mate") {
                // "mate 0" means the side to move is already mated.
                if (value == 0) {
                    if (whiteToMove) Evaluation.blackMates() else Evaluation.whiteMates()
                } else {
                    Evaluation(centipawns = sign * (if (value > 0) 100_000 else -100_000), mateIn = sign * value, depth = depth)
                }
            } else {
                Evaluation(centipawns = sign * value, depth = depth)
            }
            return multipv to eval
        }
    }
}
