package io.github.ankur17nith.fling

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap

/** The name of a file that another app shares, with its ending, and its size or 0. */
fun describe(context: Context, uri: Uri): Pair<String, Long> {
    var name: String? = null
    var size = 0L
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0)
                size = it.getLong(1)
            }
        }
    } catch (_: Exception) {
        // Some apps share files without describing them.
    }
    val base = name?.takeIf(String::isNotBlank) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    if ('.' in base) return base to size
    val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(context.contentResolver.getType(uri))
    return (if (ext != null) "$base.$ext" else base) to size
}
