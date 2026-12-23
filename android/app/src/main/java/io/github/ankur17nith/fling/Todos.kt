package io.github.ankur17nith.fling

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.UUID

/** One item on the shared list. Times are Unix milliseconds. */
data class Todo(
    val id: String,
    val text: String,
    val done: Boolean,
    val created: Long,
    val updated: Long,
    /** A deleted item stays without its text, so the laptop learns about it. */
    val deleted: Boolean = false,
) {
    /**
     * Tells which change wins. Deleting always does, so an item cannot come
     * back from a device that had not heard of it yet.
     */
    fun newerThan(other: Todo) = if (deleted != other.deleted) deleted
    else updated > other.updated || (updated == other.updated && done && !other.done)
}

/**
 * The phone's copy of the to-do list. The phone and the laptop both keep the
 * whole list, and the newest change to an item wins, so either can be offline.
 */
class Todos(file: File, private val now: () -> Long = System::currentTimeMillis) {

    private val file = AtomicFile(file)
    private val items = LinkedHashMap<String, Todo>()

    init {
        try {
            merge(parse(this.file.readFully().decodeToString()))
        } catch (_: IOException) {
            // Nothing saved yet.
        }
    }

    /** Open items first, then those ticked off today. */
    @Synchronized
    fun today(): List<Todo> {
        val midnight = Calendar.getInstance().apply {
            timeInMillis = now()
            for (field in listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND)) set(field, 0)
        }.timeInMillis
        val (done, open) = sorted().filter { !it.deleted }.partition { it.done }
        return open + done.filter { it.updated >= midnight }
    }

    @Synchronized
    fun add(text: String) {
        val clean = text.trim().replace(Regex("\\s+"), " ").take(MAX_LENGTH)
        if (clean.isEmpty()) return
        // Two items added in the same instant still keep their order.
        val created = maxOf(now(), (sorted().lastOrNull()?.created ?: 0) + 1)
        apply(listOf(Todo(UUID.randomUUID().toString(), clean, false, created, created)))
    }

    @Synchronized
    fun setDone(id: String, done: Boolean) {
        val old = items[id] ?: return
        if (old.deleted || old.done == done) return
        // Later than the change it replaces, even if the laptop's clock runs ahead.
        apply(listOf(old.copy(done = done, updated = maxOf(now(), old.updated + 1))))
    }

    @Synchronized
    fun delete(id: String) {
        val old = items[id] ?: return
        if (old.deleted) return
        // An older Fling on the laptop does not know deleted. It shows this as
        // done, and hides it the next day.
        apply(listOf(old.copy(text = "Deleted", done = true, updated = maxOf(now(), old.updated + 1), deleted = true)))
    }

    /** Brings back a to-do that was just deleted, as a new one in the same place. */
    fun restore(todo: Todo) = apply(listOf(todo.copy(id = UUID.randomUUID().toString(), updated = now())))

    /** Swaps lists with the laptop. Changes made meanwhile are kept. */
    fun sync(client: LaptopClient): Boolean {
        val host = client.findHost() ?: return false
        apply(parse(client.swapTodos(host, toJson())))
        return true
    }

    @Synchronized
    private fun apply(changes: List<Todo>) {
        if (!merge(changes)) return
        val limit = now() - KEEP_DONE_MS
        items.values.removeAll { it.done && it.updated < limit }
        val out = file.startWrite()
        try {
            out.write(toJson().encodeToByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    private fun merge(changes: List<Todo>): Boolean {
        var changed = false
        for (todo in changes) {
            val old = items[todo.id]
            if (old == null || todo.newerThan(old)) {
                items[todo.id] = todo
                changed = true
            }
        }
        return changed
    }

    private fun sorted() = items.values.sortedWith(compareBy({ it.created }, { it.id }))

    @Synchronized
    private fun toJson(): String = JSONObject().put(
        "todos",
        JSONArray(sorted().map {
            JSONObject().put("id", it.id).put("text", it.text).put("done", it.done)
                .put("created", it.created).put("updated", it.updated)
                .apply { if (it.deleted) put("deleted", true) }
        }),
    ).toString()

    private fun parse(json: String): List<Todo> = try {
        val list = JSONObject(json).getJSONArray("todos")
        List(list.length()) { i ->
            list.getJSONObject(i).run {
                Todo(
                    getString("id"), getString("text"), getBoolean("done"),
                    getLong("created"), getLong("updated"), optBoolean("deleted"),
                )
            }
        }
    } catch (e: JSONException) {
        throw IOException("not a to-do list", e)
    }

    companion object {
        const val MAX_LENGTH = 500
        private const val KEEP_DONE_MS = 90L * 24 * 60 * 60 * 1000
        private var shared: Todos? = null

        /** The app's one list, shared by the screen and the background sync. */
        @Synchronized
        fun get(context: Context): Todos =
            shared ?: Todos(File(context.applicationContext.filesDir, "todos.json")).also { shared = it }
    }
}
