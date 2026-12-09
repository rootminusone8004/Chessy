package com.mhrahmankwoshik.chessy.review

/**
 * Move quality labels, in the spirit of chess.com's game review.
 * [symbol] is the badge text; [annotation] is the PGN-style suffix shown after the move in
 * the move list (empty for labels that have no conventional annotation).
 */
enum class MoveClassification(
    val label: String,
    val symbol: String,
    val annotation: String,
    val color: Int
) {
    BRILLIANT("Brilliant", "!!", "!!", 0xFF1BACA6.toInt()),
    GREAT("Great", "!", "!", 0xFF5C8BB0.toInt()),
    BEST("Best", "★", "", 0xFF81B64C.toInt()),
    EXCELLENT("Excellent", "✓", "", 0xFF96BC4B.toInt()),
    GOOD("Good", "✓", "", 0xFF95B776.toInt()),
    BOOK("Book", "B", "", 0xFFA88865.toInt()),
    INACCURACY("Inaccuracy", "?!", "?!", 0xFFF7C631.toInt()),
    MISTAKE("Mistake", "?", "?", 0xFFFFA459.toInt()),
    MISS("Miss", "✗", "", 0xFFFF7769.toInt()),
    BLUNDER("Blunder", "??", "??", 0xFFFA412D.toInt());

    /** Whether this label marks an error. */
    val isError: Boolean get() = this == INACCURACY || this == MISTAKE || this == MISS || this == BLUNDER
}
