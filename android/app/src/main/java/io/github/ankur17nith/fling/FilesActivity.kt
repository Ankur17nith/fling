package io.github.ankur17nith.fling

import android.net.Uri
import android.os.Bundle
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.BundleCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Collects files of any kind, and sends them together. */
class FilesActivity : AppCompatActivity() {

    private val files = ArrayList<Uri>()
    private val adapter = FileAdapter(files) { files -= it; show() }
    private val send by lazy { findViewById<Button>(R.id.send) }
    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        files += picked - files.toSet()
        show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showPage(R.layout.activity_files)
        savedInstanceState?.let { BundleCompat.getParcelableArrayList(it, FILES, Uri::class.java) }?.let(files::addAll)
        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@FilesActivity)
            adapter = this@FilesActivity.adapter
        }
        findViewById<View>(R.id.add).setOnClickListener { pick() }
        send.setOnClickListener { if (fling(files.toList())) finish() }
        show()
        if (savedInstanceState == null) pick()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putParcelableArrayList(FILES, files)
    }

    private fun pick() = pick.launch(arrayOf("*/*"))

    private fun show() {
        adapter.notifyDataSetChanged()
        findViewById<View>(R.id.empty).isVisible = files.isEmpty()
        send.isVisible = files.isNotEmpty()
        send.text = getString(R.string.send_count, files.size)
    }

    private companion object {
        const val FILES = "files"
    }
}

private class FileAdapter(private val files: List<Uri>, private val onRemove: (Uri) -> Unit) :
    RecyclerView.Adapter<FileAdapter.Holder>() {

    class Holder(row: View) : RecyclerView.ViewHolder(row) {
        val name: TextView = row.findViewById(R.id.name)
        val size: TextView = row.findViewById(R.id.size)
        val delete: View = row.findViewById(R.id.delete)
    }

    override fun getItemCount() = files.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_file, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val file = files[position]
        val context = holder.name.context
        val (name, size) = describe(context, file)
        holder.name.text = name
        holder.size.text = Formatter.formatShortFileSize(context, size)
        holder.size.isVisible = size > 0
        holder.delete.contentDescription = context.getString(R.string.remove_file, name)
        holder.delete.setOnClickListener { onRemove(file) }
    }
}
