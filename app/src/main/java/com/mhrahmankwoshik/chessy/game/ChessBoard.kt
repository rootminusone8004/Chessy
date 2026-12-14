package com.mhrahmankwoshik.chessy.game

import com.mhrahmankwoshik.chessy.data.model.Move
import com.mhrahmankwoshik.chessy.data.model.Piece
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.data.model.PieceType
import com.mhrahmankwoshik.chessy.data.model.Square

class ChessBoard {
    val grid: Array<Array<Piece?>> = Array(8) { Array(8) { null } }
    var activeColor: PieceColor = PieceColor.WHITE
    var whiteKingSideCastle: Boolean = true
    var whiteQueenSideCastle: Boolean = true
    var blackKingSideCastle: Boolean = true
    var blackQueenSideCastle: Boolean = true

    /** Files of the rooks each castling right belongs to (h- and a-file in standard chess). */
    var whiteKingSideRookFile: Int = 7
    var whiteQueenSideRookFile: Int = 0
    var blackKingSideRookFile: Int = 7
    var blackQueenSideRookFile: Int = 0

    /**
     * True when castling follows Chess960 rules: the king or a castling rook started off its
     * standard square. Castling moves are then encoded as the king moving onto its own rook
     * (as in UCI_Chess960), since the king's destination can be its own square.
     */
    var isChess960: Boolean = false

    var enPassantTarget: Square? = null
    var halfMoveClock: Int = 0
    var fullMoveNumber: Int = 1

    init {
        loadFen(FenUtil.STARTING_FEN)
    }

    fun getPiece(square: Square): Piece? = grid[square.file][square.rank]
    fun getPiece(file: Int, rank: Int): Piece? = if (file in 0..7 && rank in 0..7) grid[file][rank] else null

    fun setPiece(square: Square, piece: Piece?) {
        grid[square.file][square.rank] = piece
    }

    fun loadFen(fen: String) {
        val state = FenUtil.parse(fen)
        for (f in 0..7) {
            for (r in 0..7) {
                grid[f][r] = state.board[f][r]
            }
        }
        activeColor = state.activeColor
        whiteKingSideCastle = state.whiteKingSideCastle
        whiteQueenSideCastle = state.whiteQueenSideCastle
        blackKingSideCastle = state.blackKingSideCastle
        blackQueenSideCastle = state.blackQueenSideCastle
        whiteKingSideRookFile = state.whiteKingSideRookFile
        whiteQueenSideRookFile = state.whiteQueenSideRookFile
        blackKingSideRookFile = state.blackKingSideRookFile
        blackQueenSideRookFile = state.blackQueenSideRookFile
        isChess960 = state.isChess960
        enPassantTarget = state.enPassantTarget
        halfMoveClock = state.halfMoveClock
        fullMoveNumber = state.fullMoveNumber
    }

    fun toFen(): String {
        return FenUtil.toFen(
            board = grid,
            activeColor = activeColor,
            wK = whiteKingSideCastle,
            wQ = whiteQueenSideCastle,
            bK = blackKingSideCastle,
            bQ = blackQueenSideCastle,
            rookFiles = intArrayOf(
                whiteKingSideRookFile, whiteQueenSideRookFile,
                blackKingSideRookFile, blackQueenSideRookFile
            ),
            enPassant = enPassantTarget,
            halfMoveClock = halfMoveClock,
            fullMoveNumber = fullMoveNumber
        )
    }

    fun copy(): ChessBoard {
        val copy = ChessBoard()
        for (f in 0..7) {
            for (r in 0..7) {
                copy.grid[f][r] = this.grid[f][r]
            }
        }
        copy.activeColor = this.activeColor
        copy.whiteKingSideCastle = this.whiteKingSideCastle
        copy.whiteQueenSideCastle = this.whiteQueenSideCastle
        copy.blackKingSideCastle = this.blackKingSideCastle
        copy.blackQueenSideCastle = this.blackQueenSideCastle
        copy.whiteKingSideRookFile = this.whiteKingSideRookFile
        copy.whiteQueenSideRookFile = this.whiteQueenSideRookFile
        copy.blackKingSideRookFile = this.blackKingSideRookFile
        copy.blackQueenSideRookFile = this.blackQueenSideRookFile
        copy.isChess960 = this.isChess960
        copy.enPassantTarget = this.enPassantTarget
        copy.halfMoveClock = this.halfMoveClock
        copy.fullMoveNumber = this.fullMoveNumber
        return copy
    }

    fun canCastle(color: PieceColor, kingSide: Boolean): Boolean = when (color) {
        PieceColor.WHITE -> if (kingSide) whiteKingSideCastle else whiteQueenSideCastle
        PieceColor.BLACK -> if (kingSide) blackKingSideCastle else blackQueenSideCastle
    }

    /** File of the rook that castling [color] on the given side uses. */
    fun castlingRookFile(color: PieceColor, kingSide: Boolean): Int = when (color) {
        PieceColor.WHITE -> if (kingSide) whiteKingSideRookFile else whiteQueenSideRookFile
        PieceColor.BLACK -> if (kingSide) blackKingSideRookFile else blackQueenSideRookFile
    }

    /**
     * If [move] is a castling move of [king] on this board, whether it is kingside; else null.
     * Castling is either the king moving onto its own rook (Chess960 encoding) or, on a
     * standard board, the king moving two files from the e-file.
     */
    fun castlingSide(move: Move, king: Piece): Boolean? {
        if (king.type != PieceType.KING) return null
        val target = getPiece(move.to)
        if (target != null && target.color == king.color && target.type == PieceType.ROOK) {
            return move.to.file > move.from.file
        }
        if (!isChess960 && move.from.file == 4 && move.from.rank == move.to.rank &&
            (move.to.file == 6 || move.to.file == 2)
        ) {
            return move.to.file == 6
        }
        return null
    }

    fun findKing(color: PieceColor): Square? {
        for (f in 0..7) {
            for (r in 0..7) {
                val piece = grid[f][r]
                if (piece != null && piece.type == PieceType.KING && piece.color == color) {
                    return Square(f, r)
                }
            }
        }
        return null
    }

    fun applyMove(move: Move) {
        val piece = getPiece(move.from) ?: return
        val castleKingSide = castlingSide(move, piece)
        var isCapture = castleKingSide == null && getPiece(move.to) != null
        val isPawn = piece.type == PieceType.PAWN

        // En passant capture
        if (isPawn && move.to == enPassantTarget) {
            val captureRank = if (piece.color == PieceColor.WHITE) 4 else 3
            grid[move.to.file][captureRank] = null
            isCapture = true
        }

        if (castleKingSide != null) {
            // King and rook land on the g/f files (kingside) or c/d files (queenside),
            // wherever they started
            val rank = move.from.rank
            val rookFrom = if (getPiece(move.to)?.type == PieceType.ROOK) move.to
            else Square(castlingRookFile(piece.color, castleKingSide), rank)
            val rook = getPiece(rookFrom)
            setPiece(move.from, null)
            setPiece(rookFrom, null)
            setPiece(Square(if (castleKingSide) 6 else 2, rank), piece)
            setPiece(Square(if (castleKingSide) 5 else 3, rank), rook)
        } else {
            val destinationPiece = if (move.promotion != null) {
                Piece(move.promotion, piece.color)
            } else {
                piece
            }
            setPiece(move.to, destinationPiece)
            setPiece(move.from, null)
        }

        // Update castling rights
        if (piece.type == PieceType.KING) {
            if (piece.color == PieceColor.WHITE) {
                whiteKingSideCastle = false
                whiteQueenSideCastle = false
            } else {
                blackKingSideCastle = false
                blackQueenSideCastle = false
            }
        }
        if (piece.type == PieceType.ROOK) {
            // A rook leaving its castling square
            if (move.from == Square(whiteQueenSideRookFile, 0)) whiteQueenSideCastle = false
            if (move.from == Square(whiteKingSideRookFile, 0)) whiteKingSideCastle = false
            if (move.from == Square(blackQueenSideRookFile, 7)) blackQueenSideCastle = false
            if (move.from == Square(blackKingSideRookFile, 7)) blackKingSideCastle = false
        }
        // If a rook was captured on its castling square
        if (castleKingSide == null) {
            if (move.to == Square(whiteQueenSideRookFile, 0)) whiteQueenSideCastle = false
            if (move.to == Square(whiteKingSideRookFile, 0)) whiteKingSideCastle = false
            if (move.to == Square(blackQueenSideRookFile, 7)) blackQueenSideCastle = false
            if (move.to == Square(blackKingSideRookFile, 7)) blackKingSideCastle = false
        }

        // Update en passant target square
        if (isPawn && kotlin.math.abs(move.to.rank - move.from.rank) == 2) {
            val epRank = (move.from.rank + move.to.rank) / 2
            enPassantTarget = Square(move.from.file, epRank)
        } else {
            enPassantTarget = null
        }

        // Halfmove clock (reset on pawn move or capture)
        if (isPawn || isCapture) {
            halfMoveClock = 0
        } else {
            halfMoveClock++
        }

        // Fullmove number
        if (activeColor == PieceColor.BLACK) {
            fullMoveNumber++
        }

        // Switch active player
        activeColor = activeColor.opposite()
    }
}
