package com.gamut.feature.search

import com.gamut.core.common.TrackIdentity

/** How much of the typeahead panel to show for what has been typed. */
internal data class SuggestionBudget(
    val maxRows: Int,
    val maxArtists: Int,
    val maxSongs: Int,
    val maxAlbums: Int,
    val maxRecents: Int,
) {
    val hidden: Boolean get() = maxRows <= 0

    companion object {
        val HIDDEN = SuggestionBudget(0, 0, 0, 0, 0)
    }
}

/**
 * Suggestions help while the person is still working out what to type, and get in the way after that. The rules,
 * in the order they apply:
 *
 *  1. Nothing before two characters, and nothing once the search has been submitted: the results are the answer now.
 *  2. The more specific the text, the fewer rows: a short fragment is ambiguous and deserves a broad panel; a long
 *     phrase is a person who knows what they want. Past [HIDE_AFTER_CHARS] characters or [HIDE_AFTER_WORDS] words
 *     the panel goes away.
 *  3. When one row is clearly the one (see [isDecisive]) the rest are noise, so the panel collapses to a few rows.
 */
internal object SuggestionPolicy {
    const val HIDE_AFTER_CHARS = 28
    const val HIDE_AFTER_WORDS = 6
    const val DECISIVE_MARGIN = 25.0
    private const val DECISIVE_ROWS = 3

    fun budget(
        typed: String,
        submitted: Boolean,
    ): SuggestionBudget {
        if (submitted) return SuggestionBudget.HIDDEN
        val folded = TrackIdentity.fold(typed)
        if (folded.length < 2) return SuggestionBudget.HIDDEN
        val words = folded.split(' ').count { it.isNotEmpty() }
        if (typed.trim().length > HIDE_AFTER_CHARS || words >= HIDE_AFTER_WORDS) return SuggestionBudget.HIDDEN

        val rows =
            when {
                folded.length <= 3 -> 6
                folded.length <= 6 -> 5
                folded.length <= 12 -> 4
                else -> 3
            }
        return SuggestionBudget(
            maxRows = rows,
            maxArtists = 2,
            maxSongs = if (rows >= 5) 3 else 2,
            maxAlbums = if (rows >= 5) 2 else 1,
            maxRecents = if (folded.length <= 3) 2 else 1,
        )
    }

    /**
     * True when the best row is far ahead of the runner-up and enough has been typed that it is probably what
     * the person means.
     */
    fun isDecisive(
        typedLength: Int,
        scoresDescending: List<Double>,
    ): Boolean {
        if (typedLength < 4 || scoresDescending.isEmpty()) return false
        val first = scoresDescending[0]
        val second = scoresDescending.getOrNull(1) ?: return true
        return first - second >= DECISIVE_MARGIN
    }

    /** How many rows to keep once the ranked scores are known. */
    fun rowsToShow(
        budget: SuggestionBudget,
        typedLength: Int,
        scoresDescending: List<Double>,
    ): Int {
        val cap = if (isDecisive(typedLength, scoresDescending)) minOf(budget.maxRows, DECISIVE_ROWS) else budget.maxRows
        return minOf(cap, scoresDescending.size)
    }
}
