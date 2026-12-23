package io.github.ankur17nith.fling

import android.os.Looper
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TodosTest {
    @get:Rule val dir = TemporaryFolder()
    private var clock = 1_767_600_000_000
    private val file by lazy { File(dir.root, "todos.json") }
    private fun open() = Todos(file) { clock }
    private fun Todos.shown() = today().map { it.text to it.done }

    @Test fun survivesARestart() {
        open().apply { add("  DBMS   assignment "); add("read"); add("  ") }
        assertEquals(listOf("DBMS assignment" to false, "read" to false), open().shown())
    }

    @Test fun tickedItemsMoveDownAndLeaveTomorrow() {
        val todos = open()
        todos.add("first")
        todos.add("second")
        todos.setDone(todos.today()[0].id, true)
        assertEquals(listOf("second" to false, "first" to true), todos.shown())
        clock += 24 * 60 * 60 * 1000
        assertEquals(listOf("second" to false), todos.shown())
    }

    @Test fun anUndoWinsEvenWhenTheClockGoesBack() {
        val todos = open()
        todos.add("first")
        val before = todos.today()[0]
        clock -= 60_000
        todos.setDone(before.id, true)
        assertTrue(todos.today()[0].newerThan(before))
    }

    @Test fun deletedStaysAwayAndCanBeUndone() {
        val todos = open()
        todos.add("first")
        todos.add("second")
        val first = todos.today()[0]
        todos.delete(first.id)
        todos.setDone(first.id, false)
        assertEquals(listOf("second" to false), open().shown())
        assertFalse("first" in file.readText())
        todos.restore(first)
        assertEquals(listOf("first" to false, "second" to false), open().shown())
    }

    @Test fun theDeleteButtonDeletesItsOwnRow() {
        val app = RuntimeEnvironment.getApplication()
        val todos = Todos.get(app)
        todos.today().forEach { todos.delete(it.id) }
        todos.add("one")
        todos.add("two")
        val activity = Robolectric.buildActivity(TodoActivity::class.java).setup().visible().get()
        fun rows() = activity.findViewById<RecyclerView>(R.id.list).let { list -> List(list.childCount) { list.getChildAt(it) } }
        fun settle() = repeat(5) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle() }
        settle()
        val button = rows()[1].findViewById<View>(R.id.delete)
        assertEquals("Delete two", button.contentDescription)
        button.performClick()
        settle()
        assertEquals(listOf("one" to false), todos.shown())
        activity.findViewById<View>(com.google.android.material.R.id.snackbar_action).performClick()
        settle()
        assertEquals(listOf("one" to false, "two" to false), todos.shown())
    }
}
