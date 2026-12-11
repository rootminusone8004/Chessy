package com.mhrahmankwoshik.chessy

import com.mhrahmankwoshik.chessy.engine.EvalEngine
import com.mhrahmankwoshik.chessy.game.ChessGame
import com.mhrahmankwoshik.chessy.review.MoveClassification
import com.mhrahmankwoshik.chessy.review.MoveReviewer
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.BeforeClass
import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Runs the move reviewer against a real Stockfish, bridged on a local port the way socat does
 * in Termux (one engine process per connection). Skipped when no `stockfish` is on PATH,
 * e.g. on CI.
 */
class StockfishReviewIntegrationTest {

    companion object {
        private var server: ServerSocket? = null
        val port: Int get() = server!!.localPort

        private fun stockfishOnPath(): Boolean =
            System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, "stockfish").canExecute() }

        @BeforeClass
        @JvmStatic
        fun startBridge() {
            if (!stockfishOnPath()) return
            val socket = ServerSocket(0)
            server = socket
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val client = try { socket.accept() } catch (_: Exception) { break }
                    thread(isDaemon = true) {
                        val engine = ProcessBuilder("stockfish").redirectErrorStream(true).start()
                        thread(isDaemon = true) {
                            try { engine.inputStream.copyTo(client.getOutputStream()) } catch (_: Exception) {}
                            try { client.close() } catch (_: Exception) {}
                        }
                        try {
                            // Forward each read at once: the engine must see commands unbuffered.
                            val input = client.getInputStream()
                            val output = engine.outputStream
                            val buffer = ByteArray(4096)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                                output.flush()
                            }
                        } catch (_: Exception) {
                        } finally {
                            engine.destroy()
                        }
                    }
                }
            }
        }

        @AfterClass
        @JvmStatic
        fun stopBridge() {
            server?.close()
            server = null
        }
    }

    private fun requireStockfish() = assumeTrue("stockfish not on PATH", server != null)

    /** Plays [movesUci] from the start and classifies every move with real Stockfish analysis. */
    private fun review(movesUci: List<String>, depth: Int = 14): List<Pair<String, MoveClassification?>> = runBlocking {
        val game = ChessGame()
        for (uci in movesUci) requireNotNull(game.makeEngineMove(uci)) { "illegal move $uci" }
        val positions = game.movePositions()
        val plies = game.moveHistory.mapIndexed { i, move ->
            MoveReviewer.Ply(positions[i].first, positions[i].second, move, isBook = false)
        }
        var labels: List<MoveClassification?> = emptyList()
        MoveReviewer(EvalEngine()).review(plies, port, depth) { labels = it }
        game.moveHistory.mapIndexed { i, move -> move.san to labels.getOrNull(i) }
    }

    private fun printReview(name: String, result: List<Pair<String, MoveClassification?>>) {
        println("== $name")
        result.forEachIndexed { i, (san, label) -> println("  ${i / 2 + 1}${if (i % 2 == 0) "." else "..."} $san  ->  $label") }
    }

    private val atLeastBest = setOf(MoveClassification.BEST, MoveClassification.GREAT, MoveClassification.BRILLIANT)

    @Test
    fun checkmatingMovesAreNeverErrors() {
        requireStockfish()
        val games = mapOf(
            // 4.Qxf7#: White mates.
            "Scholar's mate" to "e2e4 e7e5 f1c4 b8c6 d1h5 g8f6 h5f7",
            // 2...Qh4#: Black mates.
            "Fool's mate" to "f2f3 e7e5 g2g4 d8h4",
            // 5.Nxe5 (queen sacrifice), 6.Bxf7+, 7.Nd5#: White mates.
            "Legal's mate" to "e2e4 e7e5 g1f3 d7d6 f1c4 c8g4 b1c3 g7g6 f3e5 g4d1 c4f7 e8e7 c3d5"
        )
        for ((name, moves) in games) {
            val result = review(moves.split(" "))
            printReview(name, result)
            val (san, label) = result.last()
            assertTrue("$name: $san was $label", label in atLeastBest)
        }
    }

    @Test
    fun obviousBlundersAreCaught() {
        requireStockfish()
        // 3...Nf6?? allows Qxf7#; 2.g4?? allows Qh4#.
        val scholar = review("e2e4 e7e5 f1c4 b8c6 d1h5 g8f6 h5f7".split(" "))
        assertEquals(MoveClassification.BLUNDER, scholar[5].second)
        val fool = review("f2f3 e7e5 g2g4 d8h4".split(" "))
        assertEquals(MoveClassification.BLUNDER, fool[2].second)
    }
}
