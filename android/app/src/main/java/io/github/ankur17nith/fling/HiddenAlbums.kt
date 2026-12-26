package io.github.ankur17nith.fling

import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.core.content.edit
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File

/**
 * The albums that Fling leaves out. Android does not tell an app what is hidden
 * in the phone's own gallery, so people choose here as well.
 */
object HiddenAlbums {

    // An album with such a name starts out hidden.
    private val private = Regex("""\b(hide|hidden|private|secret|vault|locked)\b""", RegexOption.IGNORE_CASE)

    private fun prefs(context: Context) = context.getSharedPreferences("hidden", Context.MODE_PRIVATE)

    /** Returns what tells whether an album is hidden. */
    fun load(context: Context): (Shelf.Album) -> Boolean {
        val choices = prefs(context).all
        return { choices[it.id] as? Boolean ?: private.containsMatchIn(it.name) }
    }

    fun set(context: Context, album: Shelf.Album, hidden: Boolean) = prefs(context).edit { putBoolean(album.id, hidden) }

    /** Lets people choose among the albums of [media], which has the hidden ones too. */
    fun choose(page: Activity, media: List<Media>, onDone: () -> Unit) {
        val albums = albumsOf(media)
        if (albums.isEmpty()) return Toast.makeText(page, R.string.no_albums, Toast.LENGTH_SHORT).show()
        val hidden = albums.map(load(page)).toBooleanArray()
        MaterialAlertDialogBuilder(page)
            .setTitle(R.string.hidden)
            .setMultiChoiceItems(albums.map { it.name }.toTypedArray(), hidden) { _, i, on -> hidden[i] = on }
            .setPositiveButton(R.string.done) { _, _ ->
                albums.forEachIndexed { i, album -> set(page, album, hidden[i]) }
                onDone()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Whether a folder, or one around it, is marked as hidden for every app. */
    fun isSecret(folder: File): Boolean = generateSequence(folder) { it.parentFile }
        .any { it.name.startsWith(".") || File(it, ".nomedia").exists() }
}
