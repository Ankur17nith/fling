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
import java.text.DateFormat
import java.util.Date

data class Media(val uri: Uri, val isVideo: Boolean, val addedAt: Long)

fun loadMedia(context: Context): List<Media> {
    fun query(collection: Uri, isVideo: Boolean): List<Media> {
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED)
        val out = ArrayList<Media>()
        try {
            context.contentResolver.query(collection, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    out += Media(ContentUris.withAppendedId(collection, c.getLong(0)), isVideo, c.getLong(1))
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

class GalleryAdapter(
    context: Context,
    private val onSelectionChanged: (Int) -> Unit,
    private val onSend: (List<Uri>) -> Unit,
) : RecyclerView.Adapter<GalleryAdapter.Holder>() {

    class Holder(val tile: HoldTile) : RecyclerView.ViewHolder(tile)

    private val images = ImageLoader.Builder(context)
        .components { add(VideoFrameDecoder.Factory()) }
        .crossfade(true)
        .build()
    private var items = emptyList<Media>()
    private val selected = LinkedHashSet<Uri>()

    fun submit(media: List<Media>) {
        if (media == items) return
        items = media
        selected.retainAll(media.mapTo(HashSet()) { it.uri })
        notifyDataSetChanged()
        onSelectionChanged(selected.size)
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
        HoldTile(parent.context).apply {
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
        tile.onHeld = { onSend((selected + item.uri).toList()) }
    }

    override fun onViewRecycled(holder: Holder) = holder.tile.dispose()
}
