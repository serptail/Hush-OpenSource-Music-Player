package com.gamut.core.cast

import android.net.Uri
import java.util.Locale

/**
 * The audio MIME type for a file extension, or null when unknown. Android's own table gets some of these wrong (it has
 * answered `audio/mpeg` for `m4a`), and a receiver picks its decoder from this value.
 */
internal fun audioMimeFor(extension: String): String? =
    when (extension.trim().lowercase(Locale.US)) {
        "m4a", "m4b", "mp4" -> "audio/mp4"
        "aac" -> "audio/aac"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "ogg", "oga", "opus" -> "audio/ogg"
        "webm", "weba" -> "audio/webm"
        else -> null
    }

/**
 * The content type to announce for an http(s) stream: googlevideo urls say what they are in `mime`, others are told
 * by their extension.
 */
internal fun streamContentType(url: String): String {
    val uri = Uri.parse(url)
    uri.getQueryParameter("mime")?.takeIf { it.startsWith("audio/") }?.let { return it }
    val extension = uri.lastPathSegment?.substringAfterLast('.', "").orEmpty()
    return audioMimeFor(extension) ?: "audio/mp4"
}
