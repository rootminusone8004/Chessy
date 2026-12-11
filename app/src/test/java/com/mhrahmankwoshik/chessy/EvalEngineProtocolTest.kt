package com.mhrahmankwoshik.chessy

import com.mhrahmankwoshik.chessy.engine.EvalEngine
import com.mhrahmankwoshik.chessy.util.TermuxUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * The eval bridge must work with any UCI engine, not just Stockfish. These tests run the
 * eval engine against a minimal fake UCI engine that is strict about the handshake and has
 * no MultiPV option.
 */
class EvalEngineProtocolTest {

    /**
     * A one-connection fake engine. It rejects commands sent before the handshake replies (as
     * some engines do), and answers "go" with a single scored line and a best move.
     */
    private class FakeEngine(private val supportsMultiPv: Boolean) {
        val server = ServerSocket(0)
        val received: MutableList<String> = Collections.synchronizedList(mutableListOf())
        @Volatile var protocolError: String? = null

        init {
            thread(isDaemon = true) {
                server.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    val out = PrintWriter(socket.getOutputStream(), true)
                    var uciDone = false
                    var ready = false
                    while (true) {
                        val line = reader.readLine() ?: break
                        received.add(line)
                        when {
                            line == "uci" -> {
                                out.println("id name FakeEngine 1.0")
                                out.println("option name Hash type spin default 16 min 1 max 1024")
                                if (supportsMultiPv) out.println("option name MultiPV type spin default 1 min 1 max 500")
                                out.println("uciok")
                                uciDone = true
                            }
                            !uciDone -> protocolError = "'$line' sent before uciok"
                            line == "isready" -> { out.println("readyok"); ready = true }
                            line.startsWith("setoption") -> if (ready) protocolError = "setoption after isready"
                            line == "ucinewgame" || line.startsWith("position") -> if (!ready) protocolError = "'$line' before readyok"
                            line.startsWith("go") -> {
                                if (!ready) protocolError = "go before readyok"
                                out.println("info depth 3 score cp 10 pv e2e4")
                                if (supportsMultiPv) out.println("info depth 3 multipv 2 score cp -50 pv d2d4")
                                out.println("info depth 5 score cp 42 wdl 400 500 100 pv e2e4")
                                if (supportsMultiPv) out.println("info depth 5 multipv 2 score cp -60 pv d2d4")
                                out.println("bestmove e2e4 ponder e7e5")
                            }
                            line == "quit" -> break
                        }
                    }
                }
                server.close()
            }
        }

        val port: Int get() = server.localPort
    }

    private val startFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    @Test
    fun analysesWithAnEngineWithoutMultiPv() = runBlocking {
        val engine = FakeEngine(supportsMultiPv = false)
        val result = EvalEngine().analysePosition(startFen, engine.port, depth = 14)

        assertNull(engine.protocolError, engine.protocolError)
        assertNotNull(result)
        assertEquals(42, result!!.evaluation.centipawns)
        assertEquals("e2e4", result.bestMove)
        assertNull(result.secondBest)
        assertFalse("MultiPV must not be set on an engine without it",
            engine.received.any { it.startsWith("setoption name MultiPV") })
        assertTrue("search must be capped by time too",
            engine.received.any { it.startsWith("go depth 14 movetime ") })
    }

    @Test
    fun usesMultiPvWhenTheEngineOffersIt() = runBlocking {
        val engine = FakeEngine(supportsMultiPv = true)
        val result = EvalEngine().analysePosition(startFen, engine.port, depth = 14)

        assertNull(engine.protocolError, engine.protocolError)
        assertTrue(engine.received.contains("setoption name MultiPV value 2"))
        assertEquals(-60, result!!.secondBest!!.centipawns)
    }

    @Test
    fun streamsEvaluationsForTheBar() = runBlocking {
        val engine = FakeEngine(supportsMultiPv = false)
        val seen = mutableListOf<Int>()
        val reached = EvalEngine().analyse(startFen, engine.port, depth = 18) { seen.add(it.centipawns) }

        assertNull(engine.protocolError, engine.protocolError)
        assertTrue(reached)
        assertEquals(listOf(10, 42), seen)
    }

    @Test
    fun reviewerEngineGivesABestMove() = runBlocking {
        val engine = FakeEngine(supportsMultiPv = true)
        val move = EvalEngine().bestMove(startFen, engine.port, depth = 20, maxTimeMs = 6000)

        assertNull(engine.protocolError, engine.protocolError)
        assertEquals("e2e4", move)
        // Playing a move needs full strength: no second line.
        assertFalse(engine.received.any { it.startsWith("setoption name MultiPV") })
        assertTrue(engine.received.contains("go depth 20 movetime 6000"))
    }

    @Test
    fun bridgeCommandUsesTheChosenEngine() {
        assertEquals("socat TCP-LISTEN:2223,reuseaddr,fork EXEC:stockfish", TermuxUtils.socatCommand(2223, ""))
        assertEquals("socat TCP-LISTEN:2224,reuseaddr,fork EXEC:lc0", TermuxUtils.socatCommand(2224, " lc0 "))
        assertEquals("socat TCP-LISTEN:2223,reuseaddr,fork EXEC:\$HOME/engines/berserk",
            TermuxUtils.socatCommand(2223, "~/engines/berserk"))
        assertEquals("socat TCP-LISTEN:2223,reuseaddr,fork EXEC:\"lc0 --weights=\$HOME/net.pb.gz\"",
            TermuxUtils.socatCommand(2223, "lc0 --weights=\$HOME/net.pb.gz"))
    }
}
