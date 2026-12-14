package com.mhrahmankwoshik.chessy

import com.mhrahmankwoshik.chessy.game.ChessBoard
import com.mhrahmankwoshik.chessy.game.FenUtil
import com.mhrahmankwoshik.chessy.game.MoveGenerator
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Compares the move generator's per-move perft counts with Stockfish's on Chess960 positions
 * where castling is possible soon (UCI_Chess960 on), plus standard positions as a control. Skipped when no `stockfish` is on PATH.
 */
class Chess960PerftTest {

    private fun stockfishOnPath(): Boolean =
        System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, "stockfish").canExecute() }

    private fun perft(board: ChessBoard, depth: Int): Long {
        if (depth == 0) return 1
        var nodes = 0L
        for (move in MoveGenerator.generateLegalMoves(board)) {
            val next = board.copy().apply { applyMove(move) }
            nodes += perft(next, depth - 1)
        }
        return nodes
    }

    /** Stockfish's "go perft" split: first move (UCI) to node count. */
    private fun stockfishPerft(fen: String, depth: Int): Map<String, Long> {
        val engine = ProcessBuilder("stockfish").redirectErrorStream(true).start()
        engine.outputStream.bufferedWriter().use {
            it.write("setoption name UCI_Chess960 value ${FenUtil.isChess960(fen)}\nposition fen $fen\ngo perft $depth\nquit\n")
        }
        val split = Regex("^([a-h][1-8][a-h][1-8][qrbn]?): (\\d+)$")
        return engine.inputStream.bufferedReader().readLines()
            .mapNotNull { split.find(it.trim()) }
            .associate { it.groupValues[1] to it.groupValues[2].toLong() }
    }

    private fun ourPerft(fen: String, depth: Int): Map<String, Long> {
        val board = ChessBoard().apply { loadFen(fen) }
        return MoveGenerator.generateLegalMoves(board).associate { move ->
            move.uci to perft(board.copy().apply { applyMove(move) }, depth - 1)
        }
    }

    @Test
    fun matchesStockfishOnChess960Positions() {
        assumeTrue("stockfish not on PATH", stockfishOnPath())
        val fens = listOf(
            // Open back ranks so both sides can castle either way within a few plies
            "4k3/8/8/8/8/8/8/RK3R2 w KQ - 0 1",
            "rk3r2/8/8/8/8/8/8/RK3R2 w KQkq - 0 1",
            "r5kr/8/8/8/8/8/8/R5KR w KQkq - 0 1",
            "1r1k2r1/8/8/8/8/8/8/1R1K2R1 b KQkq - 0 1",
            "2r1kr2/8/8/8/8/8/8/2R1KR2 w KQkq - 0 1",
            // King and castling rook side by side, with an inner rook needing a file letter
            "4k3/8/8/8/8/8/8/1K1R3R w D - 0 1",
            // Rook on b1 shielding the king's destination from the a1 rook
            "4k3/8/8/8/8/8/8/rRK4R w KQ - 0 1",
            // A full Chess960 setup with a few pieces cleared
            "bqr1kr1n/pppppppp/8/8/8/8/PPPPPPPP/BQR1KR1N w KQkq - 0 1",
            "rkrnnqbb/pppppppp/8/8/8/8/PPPPPPPP/RKRNNQBB w KQkq - 0 1",
            "bbqnnrkr/pppppppp/8/8/8/8/PPPPPPPP/BBQNNRKR w KQkq - 0 1",
            FenUtil.STARTING_FEN,
            "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1"
        )
        for (fen in fens) {
            val depth = 3
            val expected = stockfishPerft(FenUtil.sanitize(fen), depth)
            assertEquals(fen, expected, ourPerft(FenUtil.sanitize(fen), depth))
        }
    }
}
