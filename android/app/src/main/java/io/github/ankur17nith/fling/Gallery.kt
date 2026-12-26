package io.github.ankur17nith.fling

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import coil.dispose
import coil.load
import java.io.File
import java.text.DateFormat
import java.util.Date

data class Media(val uri: Uri, val isVideo: Boolean, val addedAt: Long, val albumId: String?, val album: String?)

/** All photos and videos, except those in folders that are hidden from every app. */
fun loadMedia(context: Context): List<Media> {
    val secret = HashMap<File, Boolean>()
    fun query(collection: Uri, isVideo: Boolean): List<Media> {
        // Videos use the same column names for albums as photos.
        val columns = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            // Only read, to find hidden folders.
            @Suppress("DEPRECATION") MediaStore.MediaColumns.DATA,
        )
        val out = ArrayList<Media>()
        try {
            context.contentResolver.query(collection, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val folder = c.getString(4)?.let { File(it).parentFile }
                    if (folder != null && secret.getOrPut(folder) { HiddenAlbums.isSecret(folder) }) continue
                    val uri = ContentUris.withAppendedId(collection, c.getLong(0))
                    out += Media(uri, isVideo, c.getLong(1), c.getString(2), c.getString(3))
                }
            }
        } catch (_: SecurityException) {
            // The user allowed only photos or only videos.
        }
        return out
    }
    return (query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false) +
        query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)).sortedByDescending { it.addedAt }
}

/** What the grid shows: everything, all videos, or one album. */
sealed interface Shelf {
    data object All : Shelf
    data object Videos : Shelf
    data class Album(val id: String, val name: String) : Shelf

    operator fun contains(media: Media) = when (this) {
        All -> true
        Videos -> media.isVideo
        is Album -> media.albumId == id
    }
}

val Media.shelf get() = albumId?.let { id -> album?.let { Shelf.Album(id, it) } }

/** The albums on the phone, the one with the newest photo or video first. */
fun albumsOf(media: List<Media>) = media
    .mapNotNull { it.shelf }
    .distinctBy { it.id }

class GalleryAdapter(
    context: Context,
    private val onSelectionChanged: (Int) -> Unit,
    private val onSend: (List<Uri>) -> Unit,
) : RecyclerView.Adapter<GalleryAdapter.Holder>() {

    class Holder(val tile: MediaTile) : RecyclerView.ViewHolder(tile)

    private val images = ImageLoader.Builder(context)
        .components { add(VideoFrameDecoder.Factory()) }
        .crossfade(true)
        .build()
    private var all = emptyList<Media>()
    private var items = emptyList<Media>()
    private var filter: (Media) -> Boolean = { true }
    private val selected = LinkedHashSet<Uri>()

    fun submit(media: List<Media>) {
        if (media == all) return
        all = media
        selected.retainAll(media.mapTo(HashSet()) { it.uri })
        show(filter)
        onSelectionChanged(selected.size)
    }

    /** Shows only some. What was chosen elsewhere stays chosen. */
    fun show(filter: (Media) -> Boolean) {
        this.filter = filter
        items = all.filter(filter)
        notifyDataSetChanged()
    }

    fun clearSelection() {
        selected.clear()
        notifyDataSetChanged()
        onSelectionChanged(0)
    }

    fun sendSelected() {
        if (selected.isNotEmpty()) onSend(selected.toList())
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        MediaTile(parent.context).apply {
            val gap = resources.displayMetrics.density.toInt()
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(gap, gap, gap, gap) }
        },
    )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val tile = holder.tile
        tile.isVideo = item.isVideo
        tile.isSelected = item.uri in selected
        tile.contentDescription = tile.context.getString(if (item.isVideo) R.string.video else R.string.photo) +
            ", " + DateFormat.getDateTimeInstance().format(Date(item.addedAt * 1000))
        tile.load(item.uri, images)
        tile.setOnClickListener {
            if (!selected.remove(item.uri)) selected += item.uri
            tile.isSelected = item.uri in selected
            tile.invalidate()
            onSelectionChanged(selected.size)
        }
    }

    override fun onViewRecycled(holder: Holder) = holder.tile.dispose()
}
