package io.github.ankur17nith.fling

import android.Manifest.permission.READ_MEDIA_IMAGES
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.app.Activity
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File

/** Two photos and a video, in two albums. */
private class FakeGallery(private val extra: List<Array<Any>> = emptyList()) : ContentProvider() {
    override fun query(uri: Uri, columns: Array<String>?, w: String?, a: Array<String>?, s: String?) =
        MatrixCursor(columns).apply {
            if ("video" in uri.pathSegments) {
                addRow(arrayOf<Any>(3, 300, "cam", "Camera", "/sdcard/DCIM/Camera/3.mp4"))
            } else {
                addRow(arrayOf<Any>(1, 100, "cam", "Camera", "/sdcard/DCIM/Camera/1.jpg"))
                addRow(arrayOf<Any>(2, 200, "shots", "Screenshots", "/sdcard/Pictures/Screenshots/2.png"))
                extra.forEach { addRow(it) }
            }
        }

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<String>?) = 0
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PickingTest {

    @get:Rule val folder = TemporaryFolder()
    private val app = RuntimeEnvironment.getApplication()
    private val photo = Uri.parse("content://media/external/images/media/1")
    private val screenshot = Uri.parse("content://media/external/images/media/2")
    private val video = Uri.parse("content://media/external/video/media/3")

    @Before fun setUp() {
        ShadowContentResolver.registerProviderInternal("media", FakeGallery())
        shadowOf(app).grantPermissions(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
        Laptop.save(app, Laptop("fedora", listOf("192.168.1.5"), 47823, "ab12", "a".repeat(64), "b".repeat(64)))
    }

    private fun open(): PhotosActivity {
        val activity = Robolectric.buildActivity(PhotosActivity::class.java).setup().visible().get()
        // The gallery is read on another thread.
        val grid = activity.findViewById<RecyclerView>(R.id.grid)
        repeat(100) {
            settle()
            if (grid.childCount > 0 || activity.findViewById<View>(R.id.empty).isVisible) return activity
            Thread.sleep(20)
        }
        return activity
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    private fun PhotosActivity.tiles() = findViewById<RecyclerView>(R.id.grid).let { grid ->
        List(grid.childCount) { grid.getChildAt(it) as MediaTile }
    }

    private fun sentUris(): List<Uri>? {
        var sent: Intent? = null
        while (true) {
            val next = shadowOf(app).nextStartedService ?: break
            if (next.component?.className == SendService::class.java.name) sent = next
        }
        val clip = sent?.clipData ?: return null
        return List(clip.itemCount) { clip.getItemAt(it).uri }
    }

    @Test fun nothingIsSentBeforeSendIsPressed() {
        val activity = open()
        assertEquals(3, activity.tiles().size)
        assertFalse(activity.findViewById<View>(R.id.send).isVisible)
        // The newest comes first, which is the video.
        assertTrue(activity.tiles()[0].isVideo)
        activity.tiles()[0].performClick()
        activity.tiles()[2].performClick()
        activity.tiles()[2].performLongClick()
        settle()
        assertNull(sentUris())

        activity.findViewById<View>(R.id.send).performClick()
        settle()
        assertEquals(listOf(video, photo), sentUris())
        assertTrue(activity.tiles().none { it.isSelected })
    }

    @Test fun choicesStayWhenTheAlbumChanges() {
        var count = 0
        var sent = emptyList<Uri>()
        val adapter = GalleryAdapter(app, { count = it }, { sent = it })
        val media = loadMedia(app)
        assertEquals(listOf("Camera", "Screenshots"), albumsOf(media).map { it.name })
        adapter.submit(media)
        val grid = open().findViewById<RecyclerView>(R.id.grid)
        fun tap(position: Int) {
            val holder = adapter.onCreateViewHolder(grid, 0)
            adapter.onBindViewHolder(holder, position)
            holder.tile.performClick()
        }
        adapter.show { it in Shelf.Videos }
        assertEquals(1, adapter.itemCount)
        tap(0)
        adapter.show { it in albumsOf(media)[1] }
        assertEquals(1, adapter.itemCount)
        tap(0)
        assertEquals(2, count)
        adapter.sendSelected()
        assertEquals(listOf(video, screenshot), sent)
    }

    @Test fun googlePhotosGivesPhotosAndVideos() {
        val hidden = open()
        assertFalse(hidden.findViewById<View>(R.id.google_photos).isVisible)

        val photos = PackageInfo().apply {
            packageName = "com.google.android.apps.photos"
            applicationInfo = ApplicationInfo().apply { packageName = "com.google.android.apps.photos"; enabled = true }
        }
        shadowOf(app.packageManager).installPackage(photos)
        val activity = open()
        val button = activity.findViewById<View>(R.id.google_photos)
        assertTrue(button.isVisible)
        button.performClick()
        val asked = shadowOf(activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_GET_CONTENT, asked.intent.action)
        assertEquals("com.google.android.apps.photos", asked.intent.`package`)
        assertTrue(asked.intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertEquals(listOf("image/*", "video/*"), asked.intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList())

        val chosen = listOf(Uri.parse("content://photos/1"), Uri.parse("content://photos/2"))
        val clip = ClipData.newRawUri("", chosen[0]).apply { addItem(ClipData.Item(chosen[1])) }
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().apply { clipData = clip })
        settle()
        assertEquals(chosen, sentUris())
    }

    @Test fun saysWhenOnlySomePhotosAreAllowed() {
        assertFalse(open().findViewById<View>(R.id.limited).isVisible)
        shadowOf(app).denyPermissions(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
        shadowOf(app).grantPermissions(READ_MEDIA_VISUAL_USER_SELECTED)
        assertTrue(open().findViewById<View>(R.id.limited).isVisible)
        shadowOf(app).denyPermissions(READ_MEDIA_VISUAL_USER_SELECTED)
        val none = open()
        assertFalse(none.findViewById<View>(R.id.limited).isVisible)
        assertEquals(app.getString(R.string.need_photos), none.findViewById<TextView>(R.id.empty_text).text)
    }

    @Test fun hiddenPhotosNeverShow() {
        val marked = folder.newFolder("marked").apply { File(this, ".nomedia").createNewFile() }
        val rows = listOf(
            arrayOf<Any>(4, 400, "a", ".trash", "/sdcard/DCIM/.trash/4.jpg"),
            arrayOf<Any>(5, 500, "b", "inside", "/sdcard/.vault/inside/5.jpg"),
            arrayOf<Any>(6, 600, "c", "marked", "$marked/6.jpg"),
            arrayOf<Any>(7, 700, "d", "Hide folder", "/sdcard/Pictures/Hide folder/7.jpg"),
        )
        ShadowContentResolver.registerProviderInternal("media", FakeGallery(rows))
        assertEquals(3, open().tiles().size)

        // The names only give a first guess, which people can change.
        val albums = albumsOf(loadMedia(app))
        assertEquals(listOf("Hide folder", "Camera", "Screenshots"), albums.map { it.name })
        assertEquals(listOf(true, false, false), albums.map(HiddenAlbums.load(app)))
        HiddenAlbums.set(app, albums[0], false)
        HiddenAlbums.set(app, albums[1], true)
        assertEquals(2, open().tiles().size)
    }
}
