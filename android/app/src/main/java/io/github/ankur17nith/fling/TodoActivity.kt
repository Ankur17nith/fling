package io.github.ankur17nith.fling

import android.graphics.Paint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import java.io.IOException
import java.util.concurrent.Executors

class TodoActivity : AppCompatActivity() {

    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var todos: Todos
    private val adapter = TodoAdapter({ todo, done -> change { setDone(todo.id, done) } }, ::delete)
    private val status by lazy { findViewById<TextView>(R.id.status) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_todo)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val space = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime(),
            )
            v.updatePadding(space.left, space.top, space.right, space.bottom)
            insets
        }
        todos = Todos.get(this)
        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@TodoActivity)
            adapter = this@TodoActivity.adapter
        }
        val input = findViewById<EditText>(R.id.input)
        fun submit() {
            val text = input.text.toString()
            if (text.isBlank()) return
            input.text.clear()
            change { add(text) }
        }
        input.setOnEditorActionListener { _, action, event ->
            // An action from the phone's keyboard, or Enter on a real one.
            if (action == EditorInfo.IME_ACTION_DONE || event != null) submit()
            true
        }
        findViewById<View>(R.id.add).setOnClickListener { submit() }
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        input.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        show()
        sync()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun change(edit: Todos.() -> Unit) {
        todos.edit()
        show()
        sync()
    }

    private fun delete(todo: Todo) {
        change { delete(todo.id) }
        Snackbar.make(findViewById(R.id.list), R.string.todo_deleted, Snackbar.LENGTH_LONG)
            .setAnchorView(R.id.input)
            .setAction(R.string.undo) { change { restore(todo) } }
            .setBackgroundTint(ContextCompat.getColor(this, R.color.text))
            .setTextColor(ContextCompat.getColor(this, R.color.background))
            .setActionTextColor(ContextCompat.getColor(this, R.color.background))
            .show()
    }

    private fun show() {
        val list = todos.today()
        adapter.submitList(list)
        findViewById<View>(R.id.empty).isVisible = list.isEmpty()
    }

    private fun sync() {
        val laptop = Laptop.load(this)
        if (laptop == null) {
            status.setText(R.string.todo_not_paired)
            return
        }
        worker.execute {
            val message = try {
                if (todos.sync(LaptopClient(laptop))) R.string.todo_synced else R.string.todo_waiting
            } catch (_: RejectedException) {
                R.string.rejected
            } catch (_: IOException) {
                R.string.todo_waiting
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                status.text = getString(message, laptop.name)
                show()
            }
        }
    }
}

private class TodoAdapter(private val onDone: (Todo, Boolean) -> Unit, private val onDelete: (Todo) -> Unit) :
    ListAdapter<Todo, TodoAdapter.Holder>(Same) {

    class Holder(row: View) : RecyclerView.ViewHolder(row) {
        val box: CheckBox = row.findViewById(R.id.box)
        val delete: View = row.findViewById(R.id.delete)
    }

    object Same : DiffUtil.ItemCallback<Todo>() {
        override fun areItemsTheSame(a: Todo, b: Todo) = a.id == b.id
        override fun areContentsTheSame(a: Todo, b: Todo) = a == b
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_todo, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val todo = getItem(position)
        holder.box.apply {
            text = todo.text
            isChecked = todo.done
            setTextColor(ContextCompat.getColor(context, if (todo.done) R.color.muted else R.color.text))
            paintFlags = if (todo.done) paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            else paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            setOnClickListener { onDone(todo, isChecked) }
        }
        holder.delete.apply {
            contentDescription = context.getString(R.string.delete_todo, todo.text)
            setOnClickListener { onDelete(todo) }
        }
    }
}
