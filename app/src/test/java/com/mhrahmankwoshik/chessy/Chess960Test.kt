package com.mhrahmankwoshik.chessy

import com.mhrahmankwoshik.chessy.data.model.Move
import com.mhrahmankwoshik.chessy.data.model.Piece
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.data.model.PieceType
import com.mhrahmankwoshik.chessy.data.model.Square
import com.mhrahmankwoshik.chessy.game.ChessBoard
import com.mhrahmankwoshik.chessy.game.FenUtil
import com.mhrahmankwoshik.chessy.game.MoveGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Chess960Test {

    @Test
    fun index518IsTheStandardSetup() {
        assertEquals("RNBQKBNR", FenUtil.chess960BackRank(518))
        assertEquals(FenUtil.STARTING_FEN, FenUtil.chess960Fen(518))
    }

    @Test
    fun knownScharnaglPositions() {
        assertEquals("BBQNNRKR", FenUtil.chess960BackRank(0))
        assertEquals("RKRNNQBB", FenUtil.chess960BackRank(959))
    }

    @Test
    fun allPositionsAreDistinctAndFollowTheRules() {
        val ranks = (0 until FenUtil.CHESS960_POSITIONS).map { FenUtil.chess960BackRank(it) }
        assertEquals(960, ranks.toSet().size)
        for (rank in ranks) {
            assertEquals(rank, "BBKNNQRR", rank.toList().sorted().joinToString(""))
            val bishops = rank.indices.filter { rank[it] == 'B' }
            assertTrue(rank, bishops[0] % 2 != bishops[1] % 2)
            val rooks = rank.indices.filter { rank[it] == 'R' }
            val king = rank.indexOf('K')
            assertTrue(rank, king in rooks[0]..rooks[1])
        }
    }

    @Test
    fun everyFenIsValidAndMirrored() {
        for (i in 0 until FenUtil.CHESS960_POSITIONS) {
            val fen = FenUtil.chess960Fen(i)
            assertNull(fen, FenUtil.validate(fen))
            val rows = fen.substringBefore(' ').split('/')
            assertEquals(rows[7].lowercase(), rows[0])
            assertEquals("pppppppp", rows[1])
            assertEquals("PPPPPPPP", rows[6])
        }
    }

    @Test
    fun chess960SetupsKeepAllCastlingRights() {
        val fen = FenUtil.chess960Fen(959) // RKRNNQBB
        assertEquals("KQkq", fen.split(' ')[2])
        assertTrue(FenUtil.isChess960(fen))
        assertFalse(FenUtil.isChess960(FenUtil.chess960Fen(518)))
    }

    private fun board(fen: String) = ChessBoard().apply { loadFen(fen) }

    private fun legal(board: ChessBoard) = MoveGenerator.generateLegalMoves(board)

    private fun play(board: ChessBoard, uci: String): Move {
        val move = legal(board).single { it.uci == uci }
        board.applyMove(move)
        return move
    }

    @Test
    fun kingsideCastlingFromB1() {
        val b = board("4k3/8/8/8/8/8/8/RK3R2 w KQ - 0 1")
        val move = play(b, "b1f1")
        assertTrue(move.isCastling)
        assertEquals("O-O", move.san)
        assertEquals(Piece(PieceType.KING, PieceColor.WHITE), b.getPiece(Square(6, 0)))
        assertEquals(Piece(PieceType.ROOK, PieceColor.WHITE), b.getPiece(Square(5, 0)))
        assertNull(b.getPiece(Square(1, 0)))
        assertEquals("4k3/8/8/8/8/8/8/R4RK1 b - - 1 1", b.toFen())
    }

    @Test
    fun queensideCastlingFromB1() {
        val b = board("4k3/8/8/8/8/8/8/RK3R2 w KQ - 0 1")
        val move = play(b, "b1a1")
        assertEquals("O-O-O", move.san)
        assertEquals(Piece(PieceType.KING, PieceColor.WHITE), b.getPiece(Square(2, 0)))
        assertEquals(Piece(PieceType.ROOK, PieceColor.WHITE), b.getPiece(Square(3, 0)))
        assertNull(b.getPiece(Square(0, 0)))
        assertNull(b.getPiece(Square(1, 0)))
    }

    @Test
    fun castlingWhereTheKingStaysPut() {
        // King already on g1: kingside castling only moves the h1 rook to f1
        val b = board("4k3/8/8/8/8/8/8/R5KR w KQ - 0 1")
        play(b, "g1h1")
        assertEquals("4k3/8/8/8/8/8/8/R4RK1 b - - 1 1", b.toFen())
    }

    @Test
    fun castlingIsBlockedByPiecesOnTheRookOrKingPath() {
        // Queenside from f1 with the rook on b1: the knight on c1 is in the king's path
        val b = board("4k3/8/8/8/8/8/8/1RN2K1R w KQ - 0 1")
        assertTrue(legal(b).none { it.isCastling && it.to.file < it.from.file })
        assertTrue(legal(b).any { it.uci == "f1h1" && it.isCastling })
    }

    @Test
    fun castlingRookCannotShieldTheKingsDestination() {
        // King c1 castles queenside with the b1 rook; the a1 rook would then attack c1
        val b = board("4k3/8/8/8/8/8/8/rRK4R w KQ - 0 1")
        assertTrue(legal(b).none { it.isCastling && it.to.file < it.from.file })
    }

    @Test
    fun movingACastlingRookDropsOnlyItsRight() {
        val b = board("rkrnnqbb/pppppppp/8/8/8/P7/1PPPPPPP/RKRNNQBB b KQkq - 0 1")
        play(b, "a7a6")
        play(b, "a1a2")
        assertEquals("rkrnnqbb/1ppppppp/p7/8/8/P7/RPPPPPPP/1KRNNQBB b Kkq - 1 2", b.toFen())
    }

    @Test
    fun shredderFenRightsAreReadAndWrittenAsXFen() {
        // Inner rook on d1 with another on h1 needs its file letter
        val b = board("4k3/8/8/8/8/8/8/1K1R3R w D - 0 1")
        assertTrue(b.isChess960)
        assertEquals(3, b.whiteKingSideRookFile)
        assertEquals("4k3/8/8/8/8/8/8/1K1R3R w D - 0 1", b.toFen())
        assertEquals("4k3/8/8/8/8/8/8/R3K2R w KQ - 0 1", board("4k3/8/8/8/8/8/8/R3K2R w HA - 0 1").toFen())
    }

    @Test
    fun standardCastlingKeepsTheKingTwoSquaresEncoding() {
        val b = board("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        assertFalse(b.isChess960)
        assertTrue(legal(b).any { it.uci == "e1g1" && it.isCastling })
        assertTrue(legal(b).any { it.uci == "e1c1" && it.isCastling })
    }
}
