package com.mhrahmankwoshik.chessy.game

import com.mhrahmankwoshik.chessy.data.model.GameStatus
import com.mhrahmankwoshik.chessy.data.model.Piece
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.data.model.PieceType
import com.mhrahmankwoshik.chessy.data.model.Square

object FenUtil {
    const val STARTING_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    data class FenState(
        val board: Array<Array<Piece?>>,
        val activeColor: PieceColor,
        val whiteKingSideCastle: Boolean,
        val whiteQueenSideCastle: Boolean,
        val blackKingSideCastle: Boolean,
        val blackQueenSideCastle: Boolean,
        val enPassantTarget: Square?,
        val halfMoveClock: Int,
        val fullMoveNumber: Int,
        val whiteKingSideRookFile: Int = 7,
        val whiteQueenSideRookFile: Int = 0,
        val blackKingSideRookFile: Int = 7,
        val blackQueenSideRookFile: Int = 0,
        val isChess960: Boolean = false
    )

    fun parse(fen: String): FenState {
        val parts = fen.trim().split("\\s+".toRegex())
        require(parts.isNotEmpty()) { "Invalid FEN string" }

        val piecePlacement = parts[0]
        val activeColor = if (parts.size > 1 && parts[1].equals("b", ignoreCase = true)) PieceColor.BLACK else PieceColor.WHITE
        val castling = if (parts.size > 2) parts[2] else "-"
        val enPassantStr = if (parts.size > 3) parts[3] else "-"
        val halfMove = if (parts.size > 4) parts[4].toIntOrNull() ?: 0 else 0
        val fullMove = if (parts.size > 5) parts[5].toIntOrNull() ?: 1 else 1

        val grid = Array(8) { Array<Piece?>(8) { null } }
        val rows = piecePlacement.split("/")
        require(rows.size == 8) { "Invalid piece placement rows in FEN" }

        for (rankIndex in 0..7) {
            val fenRow = rows[rankIndex]
            val rank = 7 - rankIndex // row 0 in FEN is rank 8 (index 7)
            var file = 0
            for (char in fenRow) {
                if (char.isDigit()) {
                    file += char.digitToInt()
                } else {
                    val color = if (char.isUpperCase()) PieceColor.WHITE else PieceColor.BLACK
                    val type = PieceType.fromChar(char) ?: error("Unknown piece char: $char")
                    if (file in 0..7) {
                        grid[file][rank] = Piece(type, color)
                    }
                    file++
                }
            }
        }

        val enPassant = if (enPassantStr != "-") Square.fromNotation(enPassantStr) else null

        // Castling: K/Q/k/q (X-FEN: the outermost rook on that side of the king) or a rook's
        // file letter (Shredder-FEN, uppercase for White), as used for Chess960
        val rights = BooleanArray(4)
        val rookFiles = intArrayOf(7, 0, 7, 0)
        for (c in castling) {
            val color = if (c.isUpperCase()) PieceColor.WHITE else PieceColor.BLACK
            val rank = if (color == PieceColor.WHITE) 0 else 7
            val kingFile = (0..7).firstOrNull {
                grid[it][rank] == Piece(PieceType.KING, color)
            }
            val (kingSide, rookFile) = when (c.lowercaseChar()) {
                'k' -> true to (kingFile?.let { outermostRook(grid, color, it, true) } ?: 7)
                'q' -> false to (kingFile?.let { outermostRook(grid, color, it, false) } ?: 0)
                in 'a'..'h' -> {
                    val file = c.lowercaseChar() - 'a'
                    (file > (kingFile ?: 4)) to file
                }
                else -> continue
            }
            val index = rightIndex(color, kingSide)
            rights[index] = true
            rookFiles[index] = rookFile
        }
        val isChess960 = (0..3).any { i ->
            val rank = if (i < 2) 0 else 7
            val color = if (i < 2) PieceColor.WHITE else PieceColor.BLACK
            rights[i] && (rookFiles[i] != STANDARD_ROOK_FILES[i] ||
                grid[4][rank] != Piece(PieceType.KING, color))
        }

        return FenState(
            board = grid,
            activeColor = activeColor,
            whiteKingSideCastle = rights[0],
            whiteQueenSideCastle = rights[1],
            blackKingSideCastle = rights[2],
            blackQueenSideCastle = rights[3],
            enPassantTarget = enPassant,
            halfMoveClock = halfMove,
            fullMoveNumber = fullMove,
            whiteKingSideRookFile = rookFiles[0],
            whiteQueenSideRookFile = rookFiles[1],
            blackKingSideRookFile = rookFiles[2],
            blackQueenSideRookFile = rookFiles[3],
            isChess960 = isChess960
        )
    }

    /** Rook files of the four castling rights (white K, white Q, black K, black Q) in standard chess. */
    private val STANDARD_ROOK_FILES = intArrayOf(7, 0, 7, 0)

    private fun rightIndex(color: PieceColor, kingSide: Boolean) =
        (if (color == PieceColor.WHITE) 0 else 2) + (if (kingSide) 0 else 1)

    /** File of the outermost [color] rook on its back rank on the given side of [kingFile], or null. */
    private fun outermostRook(grid: Array<Array<Piece?>>, color: PieceColor, kingFile: Int, kingSide: Boolean): Int? {
        val rank = if (color == PieceColor.WHITE) 0 else 7
        val files = if (kingSide) (7 downTo kingFile + 1) else (0 until kingFile)
        return files.firstOrNull { grid[it][rank] == Piece(PieceType.ROOK, color) }
    }

    /** True if [fen] needs Chess960 castling rules (and UCI_Chess960 for engines). */
    fun isChess960(fen: String): Boolean = runCatching { parse(fen).isChess960 }.getOrDefault(false)

    /**
     * Validates a user-supplied FEN for use as a game starting position.
     * Returns a human-readable error, or null if the position is playable.
     */
    fun validate(fen: String): String? {
        val parts = fen.trim().split("\\s+".toRegex())
        if (parts.isEmpty() || parts[0].isBlank()) return "FEN is empty"

        val rows = parts[0].split("/")
        if (rows.size != 8) return "Piece placement must have 8 ranks separated by '/'"
        for ((index, row) in rows.withIndex()) {
            var count = 0
            for (char in row) {
                count += when {
                    char in '1'..'8' -> char.digitToInt()
                    PieceType.fromChar(char) != null -> 1
                    else -> return "Unknown character '$char' in rank ${8 - index}"
                }
            }
            if (count != 8) return "Rank ${8 - index} has $count squares instead of 8"
        }
        if (parts.size > 1 && parts[1].lowercase() !in setOf("w", "b")) {
            return "Side to move must be 'w' or 'b'"
        }

        val board = try {
            ChessBoard().apply { loadFen(fen) }
        } catch (e: Exception) {
            return e.message ?: "Invalid FEN"
        }

        var whiteKings = 0
        var blackKings = 0
        for (f in 0..7) {
            for (r in 0..7) {
                val piece = board.getPiece(f, r) ?: continue
                if (piece.type == PieceType.KING) {
                    if (piece.color == PieceColor.WHITE) whiteKings++ else blackKings++
                }
                if (piece.type == PieceType.PAWN && (r == 0 || r == 7)) {
                    return "Pawns cannot be on the first or last rank"
                }
            }
        }
        if (whiteKings != 1 || blackKings != 1) return "Each side must have exactly one king"

        val waitingSide = if (board.activeColor == PieceColor.WHITE) PieceColor.BLACK else PieceColor.WHITE
        if (MoveGenerator.isKingInCheck(board, waitingSide)) {
            return "The side not to move is in check"
        }
        return when (MoveGenerator.getGameStatus(board)) {
            GameStatus.CHECKMATE -> "Position is already checkmate"
            GameStatus.STALEMATE -> "Position is already stalemate"
            GameStatus.DRAW_INSUFFICIENT_MATERIAL -> "Position is a draw by insufficient material"
            GameStatus.DRAW_FIFTY_MOVES -> "Half-move clock is already at the fifty-move limit"
            else -> null
        }
    }

    /** Number of distinct Chess960 starting positions. */
    const val CHESS960_POSITIONS = 960

    /**
     * Back rank of Chess960 starting position [index] (0..959, Scharnagl numbering: 518 is
     * the standard RNBQKBNR), as uppercase piece letters from the a-file to the h-file.
     * Bishops stand on opposite colors and the king stands between the two rooks.
     */
    fun chess960BackRank(index: Int): String {
        require(index in 0 until CHESS960_POSITIONS) { "Chess960 index out of range: $index" }
        val rank = CharArray(8) { ' ' }
        var n = index
        rank[2 * (n % 4) + 1] = 'B' // light-squared bishop: b, d, f or h
        n /= 4
        rank[2 * (n % 4)] = 'B' // dark-squared bishop: a, c, e or g
        n /= 4
        fun placeOnEmpty(nth: Int, piece: Char) {
            val file = (0 until 8).filter { rank[it] == ' ' }[nth]
            rank[file] = piece
        }
        placeOnEmpty(n % 6, 'Q')
        n /= 6
        // Knights: n (0..9) picks one of the ten pairs among the five empty squares
        val (k1, k2) = KNIGHT_PAIRS[n]
        val empty = (0 until 8).filter { rank[it] == ' ' }
        rank[empty[k1]] = 'N'
        rank[empty[k2]] = 'N'
        // The three squares left take rook, king, rook in that order
        "RKR".forEach { placeOnEmpty(0, it) }
        return String(rank)
    }

    /**
     * Chess960 starting position [index]: the back rank from [chess960BackRank] mirrored for
     * Black, full pawn ranks, White to move, all four castling rights (X-FEN "KQkq").
     */
    fun chess960Fen(index: Int): String {
        val white = chess960BackRank(index)
        return sanitize("${white.lowercase()}/pppppppp/8/8/8/8/PPPPPPPP/$white w KQkq - 0 1")
    }

    private val KNIGHT_PAIRS = listOf(
        0 to 1, 0 to 2, 0 to 3, 0 to 4, 1 to 2,
        1 to 3, 1 to 4, 2 to 3, 2 to 4, 3 to 4
    )

    data class CastlingAvailability(
        val whiteKingSide: Boolean,
        val whiteQueenSide: Boolean,
        val blackKingSide: Boolean,
        val blackQueenSide: Boolean
    )

    /**
     * Which castling rights the piece placement allows: the king on its back rank with a rook
     * of its color on that side of it. In standard chess that means the e-file king and the
     * a/h-file rooks; in Chess960 the king and rooks may start on any back-rank files.
     */
    fun castlingPossible(board: ChessBoard): CastlingAvailability {
        fun possible(color: PieceColor, kingSide: Boolean) = castlingRook(board, color, kingSide) != null
        return CastlingAvailability(
            whiteKingSide = possible(PieceColor.WHITE, true),
            whiteQueenSide = possible(PieceColor.WHITE, false),
            blackKingSide = possible(PieceColor.BLACK, true),
            blackQueenSide = possible(PieceColor.BLACK, false)
        )
    }

    /**
     * File of the rook [color] would castle with on the given side: the board's castling rook
     * when that right is set and the rook is still there, otherwise the outermost rook on that
     * side of the king. Null when the king isn't on its back rank or there is no such rook.
     */
    private fun castlingRook(board: ChessBoard, color: PieceColor, kingSide: Boolean): Int? {
        val rank = if (color == PieceColor.WHITE) 0 else 7
        val kingFile = (0..7).firstOrNull { board.getPiece(it, rank) == Piece(PieceType.KING, color) }
            ?: return null
        val file = board.castlingRookFile(color, kingSide)
        val onCorrectSide = if (kingSide) file > kingFile else file < kingFile
        if (board.canCastle(color, kingSide) && onCorrectSide &&
            board.getPiece(file, rank) == Piece(PieceType.ROOK, color)
        ) return file
        return outermostRook(board.grid, color, kingFile, kingSide)
    }

    /**
     * Returns the FEN with castling rights and en-passant target dropped where the
     * position doesn't support them (e.g. king or rook not on its original square).
     * Assumes [fen] already passed [validate].
     */
    fun sanitize(fen: String): String {
        val board = ChessBoard().apply { loadFen(fen) }
        fun isPiece(file: Int, rank: Int, type: PieceType, color: PieceColor): Boolean {
            val p = board.getPiece(file, rank)
            return p != null && p.type == type && p.color == color
        }
        // Keep each castling right only if its king and rook are in place, pointing it at that rook
        val wK = castlingRook(board, PieceColor.WHITE, true)
        val wQ = castlingRook(board, PieceColor.WHITE, false)
        val bK = castlingRook(board, PieceColor.BLACK, true)
        val bQ = castlingRook(board, PieceColor.BLACK, false)
        board.whiteKingSideCastle = board.whiteKingSideCastle && wK != null
        board.whiteQueenSideCastle = board.whiteQueenSideCastle && wQ != null
        board.blackKingSideCastle = board.blackKingSideCastle && bK != null
        board.blackQueenSideCastle = board.blackQueenSideCastle && bQ != null
        wK?.let { board.whiteKingSideRookFile = it }
        wQ?.let { board.whiteQueenSideRookFile = it }
        bK?.let { board.blackKingSideRookFile = it }
        bQ?.let { board.blackQueenSideRookFile = it }

        board.enPassantTarget?.let { ep ->
            // The pawn that just double-pushed belongs to the side not to move
            val (expectedRank, pawnRank, pawnColor) = if (board.activeColor == PieceColor.WHITE) {
                Triple(5, 4, PieceColor.BLACK)
            } else {
                Triple(2, 3, PieceColor.WHITE)
            }
            if (ep.rank != expectedRank || !isPiece(ep.file, pawnRank, PieceType.PAWN, pawnColor)) {
                board.enPassantTarget = null
            }
        }
        if (board.fullMoveNumber < 1) board.fullMoveNumber = 1
        if (board.halfMoveClock < 0) board.halfMoveClock = 0
        return board.toFen()
    }

    fun toFen(
        board: Array<Array<Piece?>>,
        activeColor: PieceColor,
        wK: Boolean,
        wQ: Boolean,
        bK: Boolean,
        bQ: Boolean,
        rookFiles: IntArray = STANDARD_ROOK_FILES,
        enPassant: Square?,
        halfMoveClock: Int,
        fullMoveNumber: Int
    ): String {
        val sb = StringBuilder()

        // 1. Piece placement
        for (rank in 7 downTo 0) {
            var emptyCount = 0
            for (file in 0..7) {
                val piece = board[file][rank]
                if (piece == null) {
                    emptyCount++
                } else {
                    if (emptyCount > 0) {
                        sb.append(emptyCount)
                        emptyCount = 0
                    }
                    sb.append(piece.fenChar)
                }
            }
            if (emptyCount > 0) {
                sb.append(emptyCount)
            }
            if (rank > 0) sb.append('/')
        }

        // 2. Active color
        sb.append(if (activeColor == PieceColor.WHITE) " w " else " b ")

        // 3. Castling
        // X-FEN: K/Q/k/q for the outermost rook on that side of the king (always so in
        // standard chess), else the rook's file letter
        val castleSb = StringBuilder()
        listOf(wK, wQ, bK, bQ).forEachIndexed { i, enabled ->
            if (!enabled) return@forEachIndexed
            val color = if (i < 2) PieceColor.WHITE else PieceColor.BLACK
            val kingSide = i % 2 == 0
            val rank = if (color == PieceColor.WHITE) 0 else 7
            val kingFile = (0..7).firstOrNull { board[it][rank] == Piece(PieceType.KING, color) }
            val rookFile = rookFiles[i]
            val outermost = kingFile?.let { outermostRook(board, color, it, kingSide) }
            val c = if (outermost == null || outermost == rookFile) {
                if (kingSide) 'K' else 'Q'
            } else {
                'A' + rookFile
            }
            castleSb.append(if (color == PieceColor.WHITE) c else c.lowercaseChar())
        }
        if (castleSb.isEmpty()) castleSb.append('-')
        sb.append(castleSb.toString())

        // 4. En passant
        sb.append(' ')
        sb.append(enPassant?.notation ?: "-")

        // 5. Halfmove clock & Fullmove number
        sb.append(" $halfMoveClock $fullMoveNumber")

        return sb.toString()
    }
}
