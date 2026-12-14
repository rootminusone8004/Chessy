package com.mhrahmankwoshik.chessy.engine

import android.util.Log
import com.mhrahmankwoshik.chessy.game.FenUtil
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
        get() = when {
            // "Mate 0" (the game is over) has no sign; the winner is in the centipawns.
            mateIn == null || mateIn == 0 -> centipawns >= 0
            else -> mateIn > 0
        }

    companion object {
        fun whiteMates() = Evaluation(mateIn = 0, centipawns = 100_000)
        fun blackMates() = Evaluation(mateIn = 0, centipawns = -100_000)
    }
}

/**
 * Result of a complete search of one position: the evaluation of the best line, the best
 * move, and the evaluation of the second-best line (null when there is only one legal move,
 * or the engine has no MultiPV option).
 */
data class PositionAnalysis(
    val evaluation: Evaluation,
    val bestMove: String?,
    val secondBest: Evaluation?
)

/**
 * Analyses positions on a second UCI engine behind its own socat bridge, e.g.
 * `socat TCP-LISTEN:2223,reuseaddr,fork EXEC:stockfish`, so evaluation never competes
 * with the engine that plays the moves. Any UCI engine works (Stockfish, Lc0, Berserk, …):
 * only standard UCI is used, and optional features such as MultiPV are used only when the
 * engine offers them.
 *
 * Each analysis uses a fresh connection; closing it ends that engine process, which is
 * how a search is abandoned when the position changes.
 */
class EvalEngine {

    /**
     * Analyses [fen] up to [depth] (or [maxTimeMs], whichever comes first), calling [onUpdate]
     * with each new evaluation as the search deepens. Returns false if the bridge could not be
     * reached. Cancel the calling coroutine to abandon the search.
     */
    suspend fun analyse(
        fen: String,
        port: Int,
        depth: Int,
        maxTimeMs: Int = 15_000,
        onUpdate: suspend (Evaluation) -> Unit
    ): Boolean = withSession(port, readTimeoutMs = 20_000) { session ->
        val whiteToMove = fen.split(" ").getOrNull(1) != "b"
        session.start(fen, depth, maxTimeMs, multiPv = 1)
        while (true) {
            currentCoroutineContext().ensureActive()
            val line = session.readLine() ?: break
            if (line.startsWith("bestmove")) break
            val eval = parseInfo(line, whiteToMove) ?: continue
            onUpdate(eval)
        }
        session.quit()
        true
    } ?: false

    /**
     * Searches [fen] to [depth] (or [maxTimeMs]) with two principal variations when the engine
     * supports it, and returns the final result, or null if the bridge could not be reached or
     * closed early. Used for move classification.
     */
    suspend fun analysePosition(
        fen: String,
        port: Int,
        depth: Int,
        maxTimeMs: Int = 5_000
    ): PositionAnalysis? = withSession(port, readTimeoutMs = 30_000) { session ->
        val whiteToMove = fen.split(" ").getOrNull(1) != "b"
        session.start(fen, depth, maxTimeMs, multiPv = 2)

        var best: Evaluation? = null
        var second: Evaluation? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            val line = session.readLine() ?: return@withSession null
            if (line.startsWith("bestmove")) {
                val move = line.split(" ").getOrNull(1)?.takeIf { it != "(none)" && it != "0000" }
                session.quit()
                val evaluation = best ?: return@withSession null
                // A second line from a shallower depth than the best line is stale.
                val secondBest = second?.takeIf { it.depth >= evaluation.depth }
                return@withSession PositionAnalysis(evaluation, move, secondBest)
            }
            val (pv, eval) = parseInfoLine(line, whiteToMove) ?: continue
            if (pv == 1) best = eval else if (pv == 2) second = eval
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    /**
     * Asks the engine on [port] for its best move in [fen], searching to [depth] or for
     * [maxTimeMs], whichever comes first. Returns the move in UCI notation, or null if the
     * bridge could not be reached or the engine gave no move. Used when the reviewer engine
     * plays a move on behalf of the playing engine.
     */
    suspend fun bestMove(
        fen: String,
        port: Int,
        depth: Int,
        maxTimeMs: Int
    ): String? = withSession(port, readTimeoutMs = maxTimeMs + 20_000) { session ->
        session.start(fen, depth, maxTimeMs, multiPv = 1)
        while (true) {
            currentCoroutineContext().ensureActive()
            val line = session.readLine() ?: return@withSession null
            if (line.startsWith("bestmove")) {
                session.quit()
                return@withSession line.split(" ").getOrNull(1)?.takeIf { it != "(none)" && it != "0000" }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    /** One UCI conversation over a socket. */
    private class UciSession(socket: Socket) {
        private val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
        private val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

        fun readLine(): String? = reader.readLine()

        private fun send(command: String) {
            writer.write(command)
            writer.write("\n")
            writer.flush()
        }

        /** Reads lines until one starts with [token]; returns the lines read before it. */
        private fun readUntil(token: String): List<String> {
            val lines = mutableListOf<String>()
            while (true) {
                val line = reader.readLine() ?: throw java.io.EOFException("Engine closed before '$token'")
                if (line.trim().startsWith(token)) return lines
                lines.add(line)
            }
        }

        /**
         * Runs the UCI handshake, waiting for each reply as the protocol requires (some engines
         * drop commands sent early, and engines like Lc0 need time to load their network), then
         * starts the search. MultiPV is only set when the engine lists that option.
         */
        fun start(fen: String, depth: Int, maxTimeMs: Int, multiPv: Int) {
            send("uci")
            val options = readUntil("uciok")
                .filter { it.startsWith("option name ") }
                .map { it.removePrefix("option name ").substringBefore(" type ").trim().lowercase() }
                .toSet()
            if (multiPv > 1 && "multipv" in options) {
                send("setoption name MultiPV value $multiPv")
            }
            // Chess960 castling is sent and received as the king moving onto its rook
            if ("uci_chess960" in options && FenUtil.isChess960(fen)) {
                send("setoption name UCI_Chess960 value true")
            }
            send("isready")
            readUntil("readyok")
            send("ucinewgame")
            send("position fen $fen")
            // Depth alone can take very long on engines that count depth differently (e.g. Lc0),
            // so the search is also capped by time; the engine stops at whichever comes first.
            send("go depth $depth movetime $maxTimeMs")
        }

        fun quit() {
            try { send("quit") } catch (_: Exception) {}
        }
    }

    /**
     * Connects to the bridge on [port] and runs [block] with a session, closing the socket
     * afterwards or when the coroutine is cancelled. Returns null if the bridge can't be used.
     */
    private suspend fun <T> withSession(
        port: Int,
        readTimeoutMs: Int,
        block: suspend (UciSession) -> T?
    ): T? = withContext(Dispatchers.IO) {
        val socket = Socket()
        // Closing the socket is the only way to unblock readLine() when the coroutine is cancelled.
        val closer = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion {
            try { socket.close() } catch (_: Exception) {}
        }
        try {
            socket.connect(InetSocketAddress("127.0.0.1", port), 1500)
            socket.soTimeout = readTimeoutMs
            block(UciSession(socket))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Eval bridge on port $port unavailable: ${e.message}")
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
