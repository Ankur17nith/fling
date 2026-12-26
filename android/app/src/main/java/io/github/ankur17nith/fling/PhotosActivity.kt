package io.github.ankur17nith.fling

import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_IMAGES
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.Manifest.permission.WRITE_EXTERNAL_STORAGE
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import kotlin.concurrent.thread

/** Photos and videos to choose from. */
class PhotosActivity : AppCompatActivity() {

    private lateinit var adapter: GalleryAdapter
    private val empty by lazy { findViewById<View>(R.id.empty) }
    private val emptyText by lazy { findViewById<TextView>(R.id.empty_text) }
    private val allow by lazy { findViewById<Button>(R.id.allow) }
    private val gallery by lazy { findViewById<Button>(R.id.gallery) }
    private val googlePhotos by lazy { findViewById<View>(R.id.google_photos) }
    private val limited by lazy { findViewById<View>(R.id.limited) }
    private var all = emptyList<Media>()
    private var media = emptyList<Media>()
    private var shelf: Shelf = Shelf.All

    private val pickFromPhotos = registerForActivityResult(PickFromPhotos()) { if (it.isNotEmpty()) send(it) }
    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        if (it.isNotEmpty()) send(it)
    }
    private val askPhotos = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // After repeated refusals Android stops asking; only settings can help.
        if (!canReadPhotos() && photoPermissions().none(::shouldShowRequestPermissionRationale)) openAppInfo()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showPage(R.layout.activity_photos)
        val sendButton = findViewById<ExtendedFloatingActionButton>(R.id.send)
        val back = onBackPressedDispatcher.addCallback(this, enabled = false) { adapter.clearSelection() }
        adapter = GalleryAdapter(this, { count ->
            back.isEnabled = count > 0
            sendButton.isVisible = count > 0
            sendButton.text = getString(R.string.send_count, count)
        }, ::send)
        val grid = findViewById<RecyclerView>(R.id.grid)
        val columns = (resources.configuration.screenWidthDp / 120).coerceAtLeast(3)
        grid.layoutManager = GridLayoutManager(this, columns)
        grid.adapter = adapter

        sendButton.setOnClickListener { adapter.sendSelected() }
        allow.setOnClickListener { askPhotos.launch(photoPermissions()) }
        gallery.setOnClickListener { if (canReadPhotos()) chooseShelf() else askPhotos.launch(photoPermissions()) }
        googlePhotos.setOnClickListener { openGooglePhotos() }
        limited.setOnClickListener { askPhotos.launch(photoPermissions()) }
    }

    override fun onResume() {
        super.onResume()
        googlePhotos.isVisible = PickFromPhotos.isInstalled(this)
        refresh()
    }

    private fun refresh() {
        limited.isVisible = canReadPhotos() && !hasFullAccess()
        if (!canReadPhotos()) {
            all = emptyList()
            showMedia()
            showEmpty(R.string.need_photos, R.string.allow)
            return
        }
        thread {
            val found = loadMedia(this)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                all = found
                showMedia()
                if (media.isEmpty()) showEmpty(R.string.no_photos, R.string.more_photos) else empty.isVisible = false
                allow.isVisible = !hasFullAccess()
            }
        }
    }

    private fun showMedia() {
        val isHidden = HiddenAlbums.load(this)
        media = all.filter { it.shelf?.let(isHidden) != true }
        adapter.submit(media)
        // The album may be gone or hidden, or its last photo deleted.
        if (media.none { it in shelf }) show(Shelf.All)
    }

    private fun chooseShelf() {
        val shelves = listOf(Shelf.All, Shelf.Videos) + albumsOf(media)
        PopupMenu(this, gallery).apply {
            shelves.forEachIndexed { i, shelf ->
                menu.add(0, i, i, getString(R.string.shelf_count, nameOf(shelf), media.count { it in shelf }))
            }
            menu.add(0, shelves.size, shelves.size, R.string.hide_albums)
            setOnMenuItemClickListener {
                val chosen = shelves.getOrNull(it.itemId)
                if (chosen != null) show(chosen) else HiddenAlbums.choose(this@PhotosActivity, all, ::refresh)
                true
            }
        }.show()
    }

    private fun show(shelf: Shelf) {
        this.shelf = shelf
        gallery.text = if (shelf == Shelf.All) getString(R.string.everything_short) else nameOf(shelf)
        adapter.show { it in shelf }
        findViewById<RecyclerView>(R.id.grid).scrollToPosition(0)
    }

    private fun nameOf(shelf: Shelf) = when (shelf) {
        Shelf.All -> getString(R.string.everything)
        Shelf.Videos -> getString(R.string.videos)
        is Shelf.Album -> shelf.name
    }

    private fun openGooglePhotos() = try {
        pickFromPhotos.launch("*/*")
    } catch (_: ActivityNotFoundException) {
        // This version cannot be asked for photos, but Android's own picker can.
        pickMedia.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo))
    }

    private fun showEmpty(text: Int, button: Int) {
        emptyText.setText(text)
        allow.setText(button)
        allow.isVisible = true
        empty.isVisible = true
    }

    private fun send(uris: List<Uri>) {
        if (fling(uris)) adapter.clearSelection()
    }

    private fun canReadPhotos() = canReadPhotos(this)

    /** On Android 14 and newer, people can allow only some of their photos. */
    private fun hasFullAccess() = photoPermissions().all { it == READ_MEDIA_VISUAL_USER_SELECTED || granted(this, it) }
}

private fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun photoPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
    // Older versions also need this to save files from the laptop.
    Build.VERSION.SDK_INT < 29 -> arrayOf(READ_EXTERNAL_STORAGE, WRITE_EXTERNAL_STORAGE)
    else -> arrayOf(READ_EXTERNAL_STORAGE)
}

fun canReadPhotos(context: Context) = photoPermissions().any { granted(context, it) }
