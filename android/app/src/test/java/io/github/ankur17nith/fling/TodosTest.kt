package io.github.ankur17nith.fling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
}
