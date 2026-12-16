package com.mhrahmankwoshik.chessy.data

import com.mhrahmankwoshik.chessy.data.model.Opening
import com.mhrahmankwoshik.chessy.data.model.PieceColor

/**
 * Plans importing a whole folder of gambit files at once: one opening per file, named by
 * its `# Name:` line, or else after the file. Which side an opening is for comes from the file (a `# Side: Black` line), from
 * its name or folder (a word "white" or "black"), from the gambit it updates, or else from the
 * side asked for once for all the rest. A file named like an existing gambit updates it, so
 * importing the same folder again brings it up to date instead of adding copies.
 */
object OpeningFolderImport {

    /** One file found: its [path] inside the folder (e.g. "black/budapest.txt") and text. */
    data class Source(val path: String, val content: String)

    /** An opening to save, with its file [content]; [updates] if it replaces an existing one. */
    data class Planned(val opening: Opening, val content: String, val updates: Boolean)

    data class Plan(
        val planned: List<Planned>,
        /** Files left out, with why. */
        val skipped: List<Pair<String, String>>
    )

    /** File names imported; others in the folder are ignored. */
    val EXTENSIONS = setOf("txt")

    private val SIDE_LINE = Regex("""^\s*(?:#|//)\s*side\s*:\s*(white|black)\b""", RegexOption.IGNORE_CASE)
    private val SIDE_WORD = Regex("""(?:^|[^a-z])(white|black)(?:[^a-z]|$)""")

    /** The opening's name: the file name without its extension, underscores and dashes as spaces. */
    fun nameOf(path: String): String {
        val words = path.substringAfterLast('/').substringBeforeLast('.')
            .replace(Regex("[_\\-]+"), " ").trim().replace(Regex("\\s+"), " ")
        // all-lowercase names ("scotch gambit") get capitals; others are kept as written
        return if (words == words.lowercase()) {
            words.split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
        } else {
            words
        }
    }

    /** The opening's name: the file's `# Name:` line, or else its file name ([nameOf]). */
    fun nameOf(source: Source): String =
        OpeningVariationParser.header(source.content, OpeningVariationParser.NAME) ?: nameOf(source.path)

    /** The side the file's own `# Side:` line, its name or its folders' names tell, if any. */
    fun sideOf(source: Source): PieceColor? {
        source.content.lineSequence().forEach { line ->
            SIDE_LINE.find(line)?.let { return color(it.groupValues[1]) }
        }
        // The file name first, then its folders from the nearest out
        for (part in source.path.split('/').reversed()) {
            val sides = SIDE_WORD.findAll(part.lowercase()).map { it.groupValues[1] }.toSet()
            if (sides.size == 1) return color(sides.first())
        }
        return null
    }

    private fun color(word: String) = if (word.equals("white", ignoreCase = true)) PieceColor.WHITE else PieceColor.BLACK

    /** Valid files whose side nothing tells, and that don't update a gambit already there. */
    fun undecided(sources: List<Source>, existing: List<Opening>): List<Source> =
        sources.filter { source ->
            sideOf(source) == null && existing.none { it.name.equals(nameOf(source), ignoreCase = true) } &&
                OpeningVariationParser.parseFileContent(source.content).paths.isNotEmpty()
        }

    /**
     * What importing [sources] does, next to the [existing] gambits; [defaultSide] is for
     * new openings whose side nothing tells. [newId] makes ids for new openings.
     */
    fun plan(
        sources: List<Source>,
        existing: List<Opening>,
        defaultSide: PieceColor,
        newId: (name: String) -> String
    ): Plan {
        val planned = mutableListOf<Planned>()
        val skipped = mutableListOf<Pair<String, String>>()
        val seenNames = mutableSetOf<String>()
        for (source in sources.sortedBy { it.path.lowercase() }) {
            val name = nameOf(source)
            if (name.isEmpty()) {
                skipped += source.path to "no name"
                continue
            }
            if (!seenNames.add(name.lowercase())) {
                skipped += source.path to "another file has the same name"
                continue
            }
            val content = source.content.trim()
            val parsed = OpeningVariationParser.parseFileContent(content)
            if (parsed.paths.isEmpty()) {
                skipped += source.path to (parsed.errors.firstOrNull() ?: "no moves found")
                continue
            }
            val base = parsed.paths.firstOrNull { it.isBaseLine } ?: parsed.paths.first()
            val old = existing.firstOrNull { it.name.equals(name, ignoreCase = true) }
            val side = sideOf(source) ?: old?.targetColor ?: defaultSide
            val opening = Opening(
                id = old?.id ?: newId(name),
                name = old?.name ?: name,
                eco = old?.eco ?: "",
                targetColor = side,
                movesUci = base.movesUci,
                movesSan = OpeningVariationParser.formatSanMoves(base.movesSan),
                description = old?.description ?: "",
                isUserFavorite = true
            )
            planned += Planned(opening, content, updates = old != null)
        }
        return Plan(planned, skipped)
    }
}
