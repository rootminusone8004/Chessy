package com.mhrahmankwoshik.chessy.data

import android.content.Context
import com.mhrahmankwoshik.chessy.data.model.Opening
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.game.ChessBoard
import kotlin.random.Random
import com.mhrahmankwoshik.chessy.game.MoveGenerator
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object OpeningDatabase {

    private var customOpeningsCache: MutableList<Opening>? = null

    val allOpenings: List<Opening>
        get() = customOpeningsCache ?: emptyList()

    val defaultSelectedIds: Set<String>
        get() = customOpeningsCache?.map { it.id }?.toSet() ?: emptySet()

    fun getOpenings(context: Context? = null): List<Opening> {
        if (customOpeningsCache != null) {
            return customOpeningsCache!!
        }
        if (context != null) {
            val loaded = loadCustomOpeningsFromDisk(context)
            customOpeningsCache = loaded.toMutableList()
            return customOpeningsCache!!
        }
        return emptyList()
    }

    fun getOpeningById(id: String, context: Context? = null): Opening? {
        return getOpenings(context).find { it.id == id }
    }

    fun saveOpening(
        context: Context,
        opening: Opening,
        fileContent: String? = null
    ): Opening {
        val openings = getOpenings(context).toMutableList()
        val index = openings.indexOfFirst { it.id == opening.id }
        if (index >= 0) {
            openings[index] = opening
        } else {
            openings.add(opening)
        }
        customOpeningsCache = openings
        saveCustomOpeningsToDisk(context, openings)

        if (fileContent != null) {
            OpeningFileManager.saveOpeningContent(context, opening, fileContent)
        } else {
            OpeningFileManager.getOrInitializeOpeningContent(context, opening)
        }

        return opening
    }

    fun deleteOpening(context: Context, openingId: String): Boolean {
        val openings = getOpenings(context).toMutableList()
        val removed = openings.removeAll { it.id == openingId }
        if (removed) {
            customOpeningsCache = openings
            saveCustomOpeningsToDisk(context, openings)
            OpeningFileManager.deleteOpeningFile(context, openingId)
        }
        return removed
    }

    fun setOpeningsForTesting(openings: List<Opening>) {
        customOpeningsCache = openings.toMutableList()
    }

    fun clearOpeningsForTesting() {
        customOpeningsCache = mutableListOf()
    }

    fun createSampleScotchGambit(context: Context): Opening {
        val sampleContent = """
1. e4 e5 2. Nf3 Nc6 3. d4 exd4 4. Bc4
   Be7 5. c3 dxc3 6. Qd5 Nh6 7. Bxh6
      gxh6 8.Qf7#
      0-0 8. Bxg7 Kxg7 9. Nxc3
   Bb4 5. c3 dxc3 6. bxc3
      Bc5 7. Bxf7 Kxf7 8. Qd5+ Ke8 9. Qxc5
      Ba5 7. Qb3 Qe7 8. 0-0
        """.trimIndent()

        val parsed = OpeningVariationParser.parseFileContent(sampleContent)
        val baseUci = parsed.paths.firstOrNull { it.isBaseLine }?.movesUci
            ?: listOf("e2e4", "e7e5", "g1f3", "b8c6", "d2d4", "e5d4", "f1c4")
        val baseSan = "1. e4 e5 2. Nf3 Nc6 3. d4 exd4 4. Bc4"

        val opening = Opening(
            id = "scotch_gambit",
            name = "Scotch Gambit",
            eco = "C44",
            targetColor = PieceColor.WHITE,
            movesUci = baseUci,
            movesSan = baseSan,
            description = "High-tempo gambit sacrificing d4 pawn for rapid development and king attack."
        )

        return saveOpening(context, opening, sampleContent)
    }

    private fun getCustomOpeningsFile(context: Context): File {
        return File(context.filesDir, "custom_gambits.json")
    }

    private fun loadCustomOpeningsFromDisk(context: Context): List<Opening> {
        val file = getCustomOpeningsFile(context)
        if (!file.exists() || file.length() == 0L) {
            return emptyList()
        }
        return try {
            val jsonStr = file.readText()
            val jsonArray = JSONArray(jsonStr)
            val list = mutableListOf<Opening>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val uciArray = obj.getJSONArray("movesUci")
                val movesUci = mutableListOf<String>()
                for (j in 0 until uciArray.length()) {
                    movesUci.add(uciArray.getString(j))
                }
                list.add(
                    Opening(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        eco = obj.optString("eco", ""),
                        targetColor = PieceColor.valueOf(obj.getString("targetColor")),
                        movesUci = movesUci,
                        movesSan = obj.getString("movesSan"),
                        description = obj.optString("description", ""),
                        isUserFavorite = obj.optBoolean("isUserFavorite", true)
                    )
                )
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveCustomOpeningsToDisk(context: Context, openings: List<Opening>) {
        try {
            val jsonArray = JSONArray()
            for (op in openings) {
                val obj = JSONObject()
                obj.put("id", op.id)
                obj.put("name", op.name)
                obj.put("eco", op.eco)
                obj.put("targetColor", op.targetColor.name)
                val uciArray = JSONArray()
                op.movesUci.forEach { uciArray.put(it) }
                obj.put("movesUci", uciArray)
                obj.put("movesSan", op.movesSan)
                obj.put("description", op.description)
                obj.put("isUserFavorite", op.isUserFavorite)
                jsonArray.put(obj)
            }
            val file = getCustomOpeningsFile(context)
            file.writeText(jsonArray.toString(2))
        } catch (e: Exception) {
            // Write failure ignored
        }
    }

    fun findBookMove(
        currentHistoryUci: List<String>,
        engineColor: PieceColor,
        selectedIds: Set<String>,
        lockedOpening: Opening? = null,
        context: Context? = null
    ): Pair<String, Opening>? {
        val moveIndex = currentHistoryUci.size
        val isEngineTurnByMoveCount = if (engineColor == PieceColor.WHITE) {
            moveIndex % 2 == 0
        } else {
            moveIndex % 2 == 1
        }
        if (!isEngineTurnByMoveCount) return null

        // If user locked a specific opening for the engine to play
        if (lockedOpening != null) {
            if (lockedOpening.targetColor == engineColor) {
                val paths = if (context != null) {
                    OpeningFileManager.loadVariationPaths(context, lockedOpening)
                } else {
                    listOf(lockedOpening.movesUci)
                }

                val matchingPaths = paths.filter { path ->
                    path.size > moveIndex && path.take(moveIndex) == currentHistoryUci
                }

                if (matchingPaths.isNotEmpty()) {
                    return pickBookMove(mapOf(lockedOpening to matchingPaths.map { it[moveIndex] }))
                }
            }
            return null
        }

        val allAvailable = getOpenings(context)
        val colorFiltered = allAvailable.filter { it.targetColor == engineColor }
        val effectiveOpenings = if (selectedIds.isEmpty()) {
            colorFiltered
        } else {
            val selected = colorFiltered.filter { it.id in selectedIds }
            if (selected.isNotEmpty()) selected else colorFiltered
        }

        val candidateMoves = linkedMapOf<Opening, MutableList<String>>()
        for (opening in effectiveOpenings) {
            val paths = if (context != null) {
                OpeningFileManager.loadVariationPaths(context, opening)
            } else {
                listOf(opening.movesUci)
            }

            val matchingPaths = paths.filter { path ->
                path.size > moveIndex && path.take(moveIndex) == currentHistoryUci
            }

            for (path in matchingPaths) {
                candidateMoves.getOrPut(opening) { mutableListOf() } += path[moveIndex]
            }
        }

        return pickBookMove(candidateMoves)
    }

    /**
     * Picks the book move from [candidates], each opening's next move on every line of it
     * that fits the game. Every opening is equally likely, however many lines its file has,
     * and so is each different move within it. Counting every line instead let an opening
     * with many recorded lines (say a King's Gambit with dozens) crowd out one with few.
     */
    fun pickBookMove(
        candidates: Map<Opening, List<String>>,
        random: Random = Random.Default
    ): Pair<String, Opening>? {
        val openings = candidates.filterValues { it.isNotEmpty() }.keys.toList()
        if (openings.isEmpty()) return null
        val opening = openings.random(random)
        val move = candidates.getValue(opening).distinct().random(random)
        return move to opening
    }

    /**
     * Number of leading moves of [historyUci] that follow some recorded opening line, of any
     * opening and either colour. Those moves count as "book" in move classification.
     */
    fun bookDepth(historyUci: List<String>, context: Context? = null): Int {
        if (historyUci.isEmpty()) return 0
        var deepest = 0
        for (opening in getOpenings(context)) {
            val lines = if (context != null) {
                OpeningFileManager.loadVariationPaths(context, opening) + listOf(opening.movesUci)
            } else {
                listOf(opening.movesUci)
            }
            for (line in lines) {
                var n = 0
                while (n < line.size && n < historyUci.size && line[n] == historyUci[n]) n++
                if (n > deepest) deepest = n
            }
        }
        return deepest
    }

    /**
     * Detects the opening being played by matching the move history against every recorded
     * line of each opening file (not just its base line), so alternative move orders written
     * by GambitStudio (e.g. transpositions) are recognised too. An opening whose file has a
     * `# Shows from:` line is only named once the game has reached that position.
     */
    fun detectOpening(currentHistoryUci: List<String>, context: Context? = null): Opening? =
        detectOpening(
            currentHistoryUci, getOpenings(context),
            pathsFor = { opening ->
                if (context != null) {
                    OpeningFileManager.loadVariationPaths(context, opening)
                } else {
                    listOf(opening.movesUci)
                }
            },
            showsFromFor = { opening -> context?.let { OpeningFileManager.loadShowsFrom(it, opening) } }
        )

    /**
     * Picks the opening with the longest line agreeing with [currentHistoryUci]. An opening
     * with a [showsFromFor] point counts only once the game has reached the position after
     * it, by any move order; from then on it counts as agreeing at least that far.
     */
    fun detectOpening(
        currentHistoryUci: List<String>,
        openings: List<Opening>,
        showsFromFor: (Opening) -> List<String>? = { null },
        pathsFor: (Opening) -> List<List<String>>
    ): Opening? {
        if (currentHistoryUci.isEmpty()) return null

        fun matchLength(path: List<String>): Int {
            val len = minOf(path.size, currentHistoryUci.size)
            return if (len > 0 && path.take(len) == currentHistoryUci.take(len)) len else 0
        }

        // The positions the game passed through, by key, with the ply each was first reached at
        val reached: Map<String, Int> by lazy { positionsReached(currentHistoryUci) }

        return openings
            .mapNotNull { opening ->
                val lines = (pathsFor(opening) + listOf(opening.movesUci)).distinct()
                val agreeing = lines.maxOfOrNull { matchLength(it) } ?: 0
                val showsFrom = showsFromFor(opening)
                if (showsFrom == null) return@mapNotNull opening to agreeing
                val key = positionAfter(showsFrom) ?: return@mapNotNull opening to agreeing
                val at = reached[key] ?: return@mapNotNull null
                opening to maxOf(agreeing, at)
            }
            .filter { (_, score) -> score > 0 }
            .maxByOrNull { (_, score) -> score }
            ?.first
    }

    /**
     * Whether [opening]'s name may be shown after [historyUci]: always, unless its file has a
     * `# Shows from:` point the game hasn't reached yet.
     */
    fun isNamedYet(opening: Opening, historyUci: List<String>, context: Context): Boolean {
        val showsFrom = OpeningFileManager.loadShowsFrom(context, opening) ?: return true
        val key = positionAfter(showsFrom) ?: return true
        return key in positionsReached(historyUci)
    }

    /** Key of the position after [movesUci] from the start, or null if they aren't legal. */
    fun positionAfter(movesUci: List<String>): String? {
        val board = ChessBoard()
        for (uci in movesUci) {
            val move = MoveGenerator.generateLegalMoves(board).find { it.uci == uci } ?: return null
            board.applyMove(move)
        }
        return PositionIndex.positionKey(board)
    }

    /** Each position [historyUci] passes through, by key, with the ply it was first reached at. */
    private fun positionsReached(historyUci: List<String>): Map<String, Int> {
        val reached = HashMap<String, Int>()
        val board = ChessBoard()
        for ((index, uci) in historyUci.withIndex()) {
            val move = MoveGenerator.generateLegalMoves(board).find { it.uci == uci } ?: break
            board.applyMove(move)
            reached.putIfAbsent(PositionIndex.positionKey(board), index + 1)
        }
        return reached
    }
}
