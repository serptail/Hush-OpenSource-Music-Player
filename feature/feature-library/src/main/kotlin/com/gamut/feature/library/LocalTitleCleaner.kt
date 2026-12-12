package com.gamut.feature.library

/** File-name clean-up for local music. Kept free of Android types so it can be unit-tested on the JVM. */
internal object LocalTitleCleaner {
    // Compiled once: clean() runs for every scanned local file, so building these per call was pure overhead.
    private val leadingTrackNumber = Regex("^\\s*\\d{1,3}\\s*[-.)]?\\s+")
    private val releaseNoiseBracket =
        Regex("\\s*[(\\[](official|lyrics?|video|audio|hd|hq|4k|remaster|visualizer)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val whitespaceRun = Regex("\\s+")

    /** Lower-cases and keeps only letters and digits, for loose "is this the same title" comparisons. */
    fun normalize(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

    /** Turns a file-derived title like "01 - Song_Name (Official Video)" into a searchable "Song Name". */
    fun clean(raw: String): String =
        raw
            .replace('_', ' ')
            .replace(leadingTrackNumber, "")
            .replace(releaseNoiseBracket, "")
            .replace(whitespaceRun, " ")
            .trim()
}
