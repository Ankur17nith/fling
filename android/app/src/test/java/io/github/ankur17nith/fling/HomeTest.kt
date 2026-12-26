package io.github.ankur17nith.fling

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class HomeTest {

    private val app = RuntimeEnvironment.getApplication()

    private fun pair() =
        Laptop.save(app, Laptop("fedora", listOf("192.168.1.5"), 47823, "ab12", "a".repeat(64), "b".repeat(64)))

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))

    private inline fun <reified T : AppCompatActivity> open(): T =
        Robolectric.buildActivity(T::class.java).setup().visible().get().also { settle() }

    private fun Activity.tap(id: Int) {
        findViewById<View>(id).performClick()
        settle()
    }

    private fun Activity.next() = shadowOf(this).nextStartedActivity?.component?.className?.substringAfterLast('.')

    private fun sent(): Intent? = generateSequence { shadowOf(app).nextStartedService }
        .firstOrNull { it.component?.className == SendService::class.java.name }

    @Test fun eachTileOpensItsPage() {
        pair()
        val home = open<MainActivity>()
        val pages = mapOf(
            R.id.photos to "PhotosActivity", R.id.files to "FilesActivity",
            R.id.text to "WriteActivity", R.id.todo to "TodoActivity", R.id.settings to "SettingsActivity",
        )
        for ((tile, page) in pages) {
            home.tap(tile)
            assertEquals(page, home.next())
        }
    }

    @Test fun withoutALaptopItAsksToPairFirst() {
        val home = open<MainActivity>()
        home.tap(R.id.photos)
        assertNull(home.next())
        assertTrue(ShadowDialog.getLatestDialog().isShowing)
        // To-dos work without one.
        home.tap(R.id.todo)
        assertEquals("TodoActivity", home.next())
    }

    @Test fun countsWhatIsLeftToDo() {
        val todos = Todos.get(app)
        todos.today().forEach { todos.delete(it.id) }
        fun about() = open<MainActivity>().findViewById<View>(R.id.todo).findViewById<TextView>(R.id.about).text.toString()
        assertEquals("all done", about())
        todos.add("one")
        todos.add("two")
        assertEquals("2 left", about())
    }

    @Test fun collectsFilesAndSendsThemTogether() {
        pair()
        val page = open<FilesActivity>()
        val asked = shadowOf(page).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked.intent.action)
        assertFalse(page.findViewById<View>(R.id.send).isVisible)
        fun answer(uri: String) {
            shadowOf(page).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(Uri.parse(uri)))
            settle()
        }
        answer("content://docs/a.pdf")
        page.tap(R.id.add)
        shadowOf(page).nextStartedActivityForResult.let {
            shadowOf(page).receiveResult(it.intent, Activity.RESULT_OK, Intent().setData(Uri.parse("content://docs/b.pdf")))
        }
        settle()
        val list = page.findViewById<RecyclerView>(R.id.list)
        assertEquals(2, list.adapter?.itemCount)
        assertEquals("Send 2", page.findViewById<TextView>(R.id.send).text.toString())
        list.getChildAt(0).findViewById<View>(R.id.delete).performClick()
        settle()
        page.tap(R.id.send)
        val clip = sent()?.clipData
        assertEquals(1, clip?.itemCount)
        assertEquals(Uri.parse("content://docs/b.pdf"), clip?.getItemAt(0)?.uri)
        assertTrue(page.isFinishing)
    }

    @Test fun sendsATypedText() {
        pair()
        val page = open<WriteActivity>()
        val send = page.findViewById<View>(R.id.send)
        assertFalse(send.isEnabled)
        page.findViewById<EditText>(R.id.text).setText("see you at 5\n")
        assertTrue(send.isEnabled)
        page.tap(R.id.send)
        assertEquals("see you at 5\n", sent()?.getStringExtra("text"))
        assertTrue(page.isFinishing)
    }

    @Test fun allowingBackgroundWorkSendsNoNotifications() {
        pair()
        val page = open<SettingsActivity>()
        page.tap(R.id.anytime_row)
        assertTrue(ShadowDialog.getLatestDialog().isShowing)
        assertFalse(PhoneNotifications.isOn(app))
        page.tap(R.id.receive_row)
        assertFalse(Receiving.isOn(app))
        assertFalse(page.findViewById<View>(R.id.anytime_row).isVisible)
        page.tap(R.id.receive_row)
        assertTrue(Receiving.isOn(app))
    }
}
