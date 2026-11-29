package com.gamut.core.network

private val SizedSuffix = Regex("=w\\d+-h\\d+[^/?#]*$")
private val SquareSuffix = Regex("=s\\d+[^/?#]*$")

/**
 * YouTube Music hands out artist pictures as a Google image URL ending in a size request such as `=w226-h226-l90-rj`.
 * Asking for a larger size gives a sharp picture for the artist page. A URL without a size request, or one that is not
 * a Google image URL, comes back unchanged.
 */
fun upscaledYoutubeArtistImage(
    url: String,
    size: Int = 800,
): String {
    if (!url.contains("googleusercontent.com") && !url.contains("ggpht.com")) return url
    return when {
        SizedSuffix.containsMatchIn(url) -> SizedSuffix.replace(url, "=w$size-h$size-l90-rj")
        SquareSuffix.containsMatchIn(url) -> SquareSuffix.replace(url, "=s$size-c-k-c0x00ffffff-no-rj")
        else -> url
    }
}
