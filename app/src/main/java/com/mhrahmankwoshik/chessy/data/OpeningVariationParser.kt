package com.mhrahmankwoshik.chessy.data

import com.mhrahmankwoshik.chessy.data.model.Move
import com.mhrahmankwoshik.chessy.data.model.Opening
import com.mhrahmankwoshik.chessy.game.ChessBoard
import com.mhrahmankwoshik.chessy.game.MoveGenerator

data class VariationPath(
    val movesUci: List<String>,
    val movesSan: List<String>,
    val lineIndex: Int,
    val isBaseLine: Boolean = false
)

data class ParseResult(
    val paths: List<VariationPath>,
    val errors: List<String>,
    val totalMovesCount: Int,
    /**
     * Moves (UCI, from the start) after which the opening's name is shown, from a
     * `# Shows from:` line; null when the file has none (the name shows from the first move
     * that agrees with the file).
     */
    val showsFrom: List<String>? = null,
    /** The `# Shows from:` moves in SAN, as resolved. */
    val showsFromSan: List<String>? = null,
    /** The opening's name, from a `# Name:` line. */
    val name: String? = null
)

object OpeningVariationParser {

    private data class TreeNode(
        val indent: Int,
        val lineNumber: Int,
        val boardAfter: ChessBoard,
        val movesUciSoFar: List<String>,
        val movesSanSoFar: List<String>,
        var hasChildren: Boolean = false
    )

    fun countIndent(line: String): Int {
        var count = 0
        for (ch in line) {
            when (ch) {
                ' ' -> count += 1
                '\t' -> count += 4
                else -> break
            }
        }
        return count
    }

    /**
     * Parses the multi-line text file of opening variations.
     *
     * Supports:
     * - Flat lines: Line 1 base, subsequent lines continuations.
     * - Indented trees: Indentation defines nested branches without repeating moves.
     *   e.g.:
     *   1. e4 e5 2. Nf3 Nc6 3. d4 exd4 4. Bc4
     *      Be7 5. c3 dxc3 6. Qd5 Nh6 7. Bxh6
     *         gxh6 8.Qf7#
     *         0-0 8. Bxg7 Kxg7 9. Nxc3
     *      Bb4 5. c3 dxc3 6. bxc3
     *         Bc5 7. Bxf7 Kxf7 8. Qd5+ Ke8 9. Qxc5
     *         Ba5 7. Qb3 Qe7 8. 0-0
     */
    fun parseFileContent(
        content: String,
        fallbackOpening: Opening? = null
    ): ParseResult {
        val lines = content.lines()
        val paths = mutableListOf<VariationPath>()
        val errors = mutableListOf<String>()
        val stack = mutableListOf<TreeNode>()

        var showsFromLine: Pair<Int, String>? = null

        for ((index, rawLine) in lines.withIndex()) {
            val lineNumber = index + 1
            val trimmed = rawLine.trim()

            SHOWS_FROM.find(trimmed)?.let { showsFromLine = lineNumber to it.groupValues[1].trim() }

            // Skip empty or comment lines
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) {
                continue
            }

            val indent = countIndent(rawLine)
            val tokens = tokenizeMoveLine(trimmed)
            if (tokens.isEmpty()) continue

            if (stack.isEmpty()) {
                // First valid line is the root (base opening moves)
                val initialBoard = ChessBoard()
                val (uciMoves, sanMoves, finalBoard, lineErrors) = parseMoveTokens(
                    board = initialBoard,
                    tokens = tokens,
                    lineNumber = lineNumber
                )

                if (lineErrors.isNotEmpty()) {
                    errors.addAll(lineErrors)
                }

                if (uciMoves.isNotEmpty()) {
                    val root = TreeNode(
                        indent = indent,
                        lineNumber = lineNumber,
                        boardAfter = finalBoard,
                        movesUciSoFar = uciMoves,
                        movesSanSoFar = sanMoves,
                        hasChildren = false
                    )
                    stack.add(root)
                    // Root is always recorded as the base line path
                    paths.add(
                        VariationPath(
                            movesUci = uciMoves,
                            movesSan = sanMoves,
                            lineIndex = lineNumber,
                            isBaseLine = true
                        )
                    )
                }
            } else {
                // Pop completed siblings or deeper subtrees
                while (stack.size > 1 && stack.last().indent >= indent) {
                    val popped = stack.removeAt(stack.size - 1)
                    if (!popped.hasChildren && popped.movesUciSoFar.isNotEmpty()) {
                        paths.add(
                            VariationPath(
                                movesUci = popped.movesUciSoFar,
                                movesSan = popped.movesSanSoFar,
                                lineIndex = popped.lineNumber,
                                isBaseLine = false
                            )
                        )
                    }
                }

                // Determine parent node and starting position
                val isExplicitFromStart = isMoveFromStart(trimmed)
                val (startBoard, baseUci, baseSan) = if (isExplicitFromStart) {
                    Triple(ChessBoard(), emptyList<String>(), emptyList<String>())
                } else if (indent > stack.last().indent) {
                    val parent = stack.last()
                    parent.hasChildren = true
                    Triple(parent.boardAfter.copy(), parent.movesUciSoFar, parent.movesSanSoFar)
                } else {
                    // Sibling continuation of root (e.g. flat files with indent 0)
                    val root = stack.first()
                    root.hasChildren = true
                    Triple(root.boardAfter.copy(), root.movesUciSoFar, root.movesSanSoFar)
                }

                val (uciMoves, sanMoves, finalBoard, lineErrors) = parseMoveTokens(
                    board = startBoard,
                    tokens = tokens,
                    lineNumber = lineNumber
                )

                if (lineErrors.isNotEmpty()) {
                    errors.addAll(lineErrors)
                }

                if (uciMoves.isNotEmpty()) {
                    val node = TreeNode(
                        indent = indent,
                        lineNumber = lineNumber,
                        boardAfter = finalBoard,
                        movesUciSoFar = baseUci + uciMoves,
                        movesSanSoFar = baseSan + sanMoves,
                        hasChildren = false
                    )
                    stack.add(node)
                }
            }
        }

        // Pop remaining leaf nodes from stack (leaves become variation paths)
        while (stack.size > 1) {
            val popped = stack.removeAt(stack.size - 1)
            if (!popped.hasChildren && popped.movesUciSoFar.isNotEmpty()) {
                paths.add(
                    VariationPath(
                        movesUci = popped.movesUciSoFar,
                        movesSan = popped.movesSanSoFar,
                        lineIndex = popped.lineNumber,
                        isBaseLine = false
                    )
                )
            }
        }

        // If no path was defined from the text, use fallback opening if available
        if (paths.isEmpty() && fallbackOpening != null) {
            paths.add(
                VariationPath(
                    movesUci = fallbackOpening.movesUci,
                    movesSan = listOf(fallbackOpening.movesSan),
                    lineIndex = 1,
                    isBaseLine = true
                )
            )
        }

        var showsFrom: Pair<List<String>, List<String>>? = null
        showsFromLine?.let { (lineNumber, text) ->
            showsFrom = resolveShowsFrom(text, paths)
            if (showsFrom == null) {
                errors.add(
                    "Line $lineNumber: 'Shows from' needs the moves from the start (e.g. 1. e4 e5 2. Nf3 Nc6 " +
                        "3. Bc4), or one numbered move of a line in this file (e.g. 3. Bc4)"
                )
            }
        }

        val totalMoves = paths.sumOf { it.movesUci.size }
        return ParseResult(
            paths = paths, errors = errors, totalMovesCount = totalMoves,
            showsFrom = showsFrom?.first, showsFromSan = showsFrom?.second,
            name = header(content, NAME)
        )
    }

    /**
     * `# Shows from: 1. e4 e5 2. Nf3 Nc6 3. Bc4`: the opening's name is shown once a game
     * reaches the position after these moves (in any move order).
     */
    private val SHOWS_FROM = Regex("""^(?:#|//)\s*shows\s+from\s*:\s*(.*)$""", RegexOption.IGNORE_CASE)

    /** Header lines that say something about the whole file, kept when the file is rewritten. */
    private val HEADER = Regex("""^(?:#|//)\s*(name|side|shows\s+from)\s*:\s*(.*)$""", RegexOption.IGNORE_CASE)

    /** Header keys, in the order they're written at the top of a file. */
    const val NAME = "Name"
    const val SIDE = "Side"
    const val SHOWS_FROM_KEY = "Shows from"
    private val HEADER_ORDER = listOf(NAME, SIDE, SHOWS_FROM_KEY)

    private fun headerKey(raw: String) = HEADER_ORDER.first { it.equals(raw.replace(Regex("\\s+"), " "), ignoreCase = true) }

    /** The value of the file's `# [key]:` header line, if it has one. */
    fun header(content: String, key: String): String? =
        content.lineSequence().mapNotNull { HEADER.find(it.trim()) }
            .firstOrNull { headerKey(it.groupValues[1]) == key }
            ?.groupValues?.get(2)?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * [content] with its header lines set: each of [headers] replaces that key's line (a null
     * value removes it), other headers are kept, and all of them go at the top in the order
     * Name, Side, Shows from. The moves and other comments are left as they are.
     */
    fun withHeaders(content: String, headers: Map<String, String?>): String {
        val values = linkedMapOf<String, String>()
        val body = mutableListOf<String>()
        for (line in content.lines()) {
            val match = HEADER.find(line.trim())
            if (match == null) {
                body += line
            } else {
                values.putIfAbsent(headerKey(match.groupValues[1]), match.groupValues[2].trim())
            }
        }
        for ((key, value) in headers) {
            if (value.isNullOrBlank()) values.remove(key) else values[key] = value.trim()
        }
        val top = HEADER_ORDER.mapNotNull { key -> values[key]?.let { "# $key: $it" } }
        val rest = body.dropWhile { it.isBlank() }.joinToString("\n").trimEnd()
        return (top + listOfNotNull(rest.ifEmpty { null })).joinToString("\n")
    }

    /**
     * The moves (UCI and SAN) a `# Shows from:` line names: legal moves from the start, or
     * a single numbered move ("3. Bc4", "3... Bc5") found at that point of one of [paths].
     */
    private fun resolveShowsFrom(text: String, paths: List<VariationPath>): Pair<List<String>, List<String>>? {
        val tokens = tokenizeMoveLine(text)
        if (tokens.isEmpty()) return null
        val fromStart = parseMoveTokens(ChessBoard(), tokens, 0)
        if (fromStart.errors.isEmpty()) return fromStart.uciMoves to fromStart.sanMoves

        val single = Regex("""^(\d+)\s*(\.\.\.|\.)\s*(\S+)$""").find(text.trim()) ?: return null
        val number = single.groupValues[1].toInt()
        if (number < 1) return null
        val ply = (number - 1) * 2 + if (single.groupValues[2] == "...") 1 else 0
        val move = tokenizeMoveLine(single.groupValues[3]).singleOrNull() ?: return null
        fun bare(san: String) = san.replace("+", "").replace("#", "").replace("0-0", "O-O")
        // The base line first, then the others
        for (path in paths.sortedByDescending { it.isBaseLine }) {
            if (path.movesSan.size > ply && bare(path.movesSan[ply]).equals(bare(move), ignoreCase = true)) {
                return path.movesUci.take(ply + 1) to path.movesSan.take(ply + 1)
            }
        }
        return null
    }

    /** The file's header lines ([HEADER]), to keep when its moves are rewritten. */
    fun headerLines(content: String): List<String> =
        content.lines().map { it.trim() }.filter { HEADER.containsMatchIn(it) }

    /**
     * Splits a line of moves into clean move tokens, removing move numbers and comments.
     */
    fun tokenizeMoveLine(line: String): List<String> {
        // Remove trailing inline comments
        val commentStripped = line.split('#')[0].split("//")[0].trim()

        // Normalize castling before anything else
        val castlingNormalized = commentStripped
            .replace(Regex("(?i)0-0-0"), "O-O-O")
            .replace(Regex("(?i)0-0"), "O-O")

        // Separate attached move numbers like "5.e5" or "4...Nf6" -> "5. e5", "4... Nf6"
        val spaced = castlingNormalized
            .replace(Regex("(\\d+\\.+)([A-Za-z0-9])"), "$1 $2")

        val rawTokens = spaced.split(Regex("\\s+")).filter { it.isNotBlank() }
        val moveTokens = mutableListOf<String>()

        for (token in rawTokens) {
            val clean = token.trim()
            // Ignore pure move numbers like "1.", "2.", "4...", "12."
            if (clean.matches(Regex("^\\d+\\.+$"))) continue
            // Ignore game result symbols
            if (clean in listOf("1-0", "0-1", "1/2-1/2", "*")) continue
            moveTokens.add(clean)
        }

        return moveTokens
    }

    /**
     * A line beginning with White's first move number ("1. e4", "1.e4") restarts from the
     * initial position instead of continuing the line above. Checked on the raw line because
     * the tokenizer strips move numbers. "1..." (Black's first move) still continues a line.
     */
    private fun isMoveFromStart(line: String): Boolean =
        Regex("^1\\.(?!\\.)").containsMatchIn(line.trim())

    private data class LineParseOutcome(
        val uciMoves: List<String>,
        val sanMoves: List<String>,
        val finalBoard: ChessBoard,
        val errors: List<String>
    )

    private fun parseMoveTokens(
        board: ChessBoard,
        tokens: List<String>,
        lineNumber: Int
    ): LineParseOutcome {
        val uciMoves = mutableListOf<String>()
        val sanMoves = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val currentBoard = board.copy()

        for (token in tokens) {
            val matchedMove = findLegalMove(currentBoard, token)
            if (matchedMove != null) {
                currentBoard.applyMove(matchedMove)
                uciMoves.add(matchedMove.uci)
                sanMoves.add(matchedMove.san)
            } else {
                val legalMoves = MoveGenerator.generateLegalMoves(currentBoard)
                val sampleLegal = legalMoves.take(5).joinToString(", ") { it.san }
                val errorMsg = "Line $lineNumber: Move '$token' is not a legal move. (Suggestions: $sampleLegal…)"
                errors.add(errorMsg)
                // Stop parsing this line on the first illegal move
                break
            }
        }

        return LineParseOutcome(uciMoves, sanMoves, currentBoard, errors)
    }

    /**
     * Resolves a SAN, UCI, or loose notation token into a legal Move on the current board.
     */
    fun findLegalMove(board: ChessBoard, token: String): Move? {
        val legalMoves = MoveGenerator.generateLegalMoves(board)
        if (legalMoves.isEmpty()) return null

        val clean = token
            .replace("+", "")
            .replace("#", "")
            .replace("!", "")
            .replace("?", "")
            .trim()

        // 1. Exact SAN match (stripped of +, #)
        val sanMatch = legalMoves.find { it.san.replace("+", "").replace("#", "") == clean }
        if (sanMatch != null) return sanMatch

        // 2. Case-insensitive SAN match
        val sanIgnoreCase = legalMoves.find {
            it.san.replace("+", "").replace("#", "").equals(clean, ignoreCase = true)
        }
        if (sanIgnoreCase != null) return sanIgnoreCase

        // 3. Castling notation (O-O, 0-0, O-O-O, 0-0-0)
        val isKingSideCastle = clean.equals("O-O", ignoreCase = true) || clean == "0-0"
        if (isKingSideCastle) {
            val castle = legalMoves.find { it.isCastling && it.to.file > it.from.file }
            if (castle != null) return castle
        }

        val isQueenSideCastle = clean.equals("O-O-O", ignoreCase = true) || clean == "0-0-0"
        if (isQueenSideCastle) {
            val castle = legalMoves.find { it.isCastling && it.to.file < it.from.file }
            if (castle != null) return castle
        }

        // 4. Exact UCI match (e.g. "e2e4", "g1f3", "e1g1")
        val uciMatch = legalMoves.find { it.uci == clean.lowercase() }
        if (uciMatch != null) return uciMatch

        // 5. Piece move where capture 'x' was omitted (e.g. "Qf7" instead of "Qxf7", "Bf7" instead of "Bxf7")
        if (clean.length in 3..4 && clean[0].isUpperCase()) {
            val pieceChar = clean[0]
            val destSquare = clean.takeLast(2)
            val candidateMoves = legalMoves.filter {
                val p = board.getPiece(it.from)
                p != null && p.type.symbol.equals(pieceChar, ignoreCase = true) && it.to.notation == destSquare
            }
            if (candidateMoves.size == 1) {
                return candidateMoves.first()
            } else if (candidateMoves.size > 1 && clean.length == 4) {
                val disambig = clean[1]
                val match = candidateMoves.find {
                    ('a' + it.from.file == disambig) || (it.from.rank + 1 == disambig.digitToIntOrNull())
                }
                if (match != null) return match
            }
        }

        // 6. Pawn capture notation variants like "exd" or "ed" or "ed4"
        if (clean.length in 2..4 && clean[0] in 'a'..'h') {
            val fromFile = clean[0] - 'a'
            val pawnCaptures = legalMoves.filter {
                it.capturedPiece != null && it.from.file == fromFile && board.getPiece(it.from)?.type?.symbol?.lowercaseChar() == 'p'
            }

            if (clean.contains('x')) {
                // "exd4" or "exd"
                val targetStr = clean.substringAfter('x')
                if (targetStr.length == 2) {
                    val match = pawnCaptures.find { it.to.notation == targetStr }
                    if (match != null) return match
                } else if (targetStr.length == 1) {
                    val toFile = targetStr[0] - 'a'
                    val match = pawnCaptures.find { it.to.file == toFile }
                    if (match != null) return match
                }
            } else if (clean.length == 3 && clean[1] in 'a'..'h') {
                // "ed4" -> fromFile=e, toFile=d, rank=4
                val match = pawnCaptures.find { it.to.notation == clean.substring(1) }
                if (match != null) return match
            }
        }

        return null
    }

    /**
     * Formats a list of SAN tokens into standard move notation e.g. "1. e4 e5 2. Nf3 Nc6"
     */
    fun formatSanMoves(moves: List<String>): String {
        val sb = StringBuilder()
        for (i in moves.indices) {
            if (i % 2 == 0) {
                val moveNum = (i / 2) + 1
                sb.append("$moveNum. ")
            }
            sb.append(moves[i]).append(" ")
        }
        return sb.toString().trim()
    }

    class MoveTreeNode(
        val san: String,
        val halfMoveIndex: Int,
        val children: MutableList<MoveTreeNode> = mutableListOf(),
        var isTerminal: Boolean = false
    )

    fun buildMoveTree(paths: List<List<String>>): MoveTreeNode {
        val root = MoveTreeNode("", -1)
        for (path in paths) {
            if (path.isEmpty()) continue
            var curr = root
            for ((idx, san) in path.withIndex()) {
                val cleanSan = san.trim()
                var found = curr.children.find { it.san == cleanSan }
                if (found == null) {
                    found = MoveTreeNode(cleanSan, idx)
                    curr.children.add(found)
                }
                curr = found
            }
            curr.isTerminal = true
        }
        return root
    }

    private fun formatMovesSegment(segment: List<Pair<String, Int>>): String {
        val sb = StringBuilder()
        for ((san, idx) in segment) {
            if (idx % 2 == 0) {
                val moveNum = (idx / 2) + 1
                sb.append("$moveNum. ")
            }
            sb.append(san).append(" ")
        }
        return sb.toString().trim()
    }

    private fun serializeBranch(startNode: MoveTreeNode, indentSpaces: Int): List<String> {
        var curr = startNode
        val segment = mutableListOf(Pair(curr.san, curr.halfMoveIndex))
        while (curr.children.size == 1 && !(curr.isTerminal && curr.children.isNotEmpty())) {
            curr = curr.children[0]
            segment.add(Pair(curr.san, curr.halfMoveIndex))
        }

        val indentStr = " ".repeat(indentSpaces)
        val line = indentStr + formatMovesSegment(segment)
        val lines = mutableListOf(line)
        if (curr.children.isNotEmpty()) {
            for (child in curr.children) {
                lines.addAll(serializeBranch(child, indentSpaces + 3))
            }
        }
        return lines
    }

    /**
     * Serializes multiple move paths (lists of SAN moves) into an indented variation tree string.
     */
    fun serializeMoveTree(paths: List<List<String>>): String {
        val root = buildMoveTree(paths)
        val lines = mutableListOf<String>()
        for (child in root.children) {
            lines.addAll(serializeBranch(child, 0))
        }
        return lines.joinToString("\n")
    }

    /**
     * Extracts full leaf paths from a ParseResult (ignoring intermediate base roots when branches exist).
     */
    fun getLeafVariationPaths(parseResult: ParseResult): List<VariationPath> {
        val nonBase = parseResult.paths.filter { !it.isBaseLine }
        if (nonBase.isEmpty()) return parseResult.paths
        // Keep the base line when no other line extends it (e.g. a second line starting with
        // a different first move), so it is not dropped when the file is re-serialized.
        val unextendedBase = parseResult.paths.filter { base ->
            base.isBaseLine && nonBase.none { path ->
                path.movesUci.size >= base.movesUci.size &&
                        path.movesUci.take(base.movesUci.size) == base.movesUci
            }
        }
        return unextendedBase + nonBase
    }

    /**
     * Merges a newly played move line (list of SAN strings) into existing file content,
     * maintaining clean indentation and branching without repeating prefix moves.
     */
    fun mergeNewVariation(existingContent: String, newLineSan: List<String>): String =
        mergeNewVariations(existingContent, listOf(newLineSan))

    /**
     * Merges several new move lines (SAN, from the start position) into existing file content
     * in one pass, parsing and serializing the file only once.
     */
    fun mergeNewVariations(existingContent: String, newLinesSan: List<List<String>>): String {
        val cleanLines = newLinesSan
            .map { line -> line.map { it.trim() }.filter { it.isNotBlank() } }
            .filter { it.isNotEmpty() }
        if (cleanLines.isEmpty()) return existingContent

        val existingResult = parseFileContent(existingContent)
        var paths = getLeafVariationPaths(existingResult).map { it.movesSan }

        for (cleanLine in cleanLines) {
            val alreadyPresent = paths.any { path ->
                path.size >= cleanLine.size && path.take(cleanLine.size) == cleanLine
            }
            if (alreadyPresent) continue
            paths = paths.filterNot { existingPath ->
                cleanLine.size > existingPath.size && cleanLine.take(existingPath.size) == existingPath
            } + listOf(cleanLine)
        }

        // Keep "# Side:" and "# Shows from:" lines at the top
        val header = headerLines(existingContent)
        val body = serializeMoveTree(paths)
        return if (header.isEmpty()) body else (header + body).joinToString("\n")
    }
}

