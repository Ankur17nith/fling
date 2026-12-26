package io.github.ankur17nith.fling

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** The first page: what to send, and whether the laptop is there. */
class MainActivity : AppCompatActivity() {

    private val status by lazy { findViewById<TextView>(R.id.status) }
    private val dots = ArrayList<View>()
    private val pairing = Pairing(this) { showStatus() }
    private val watcher = ::showStatus

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showPage(R.layout.activity_main)
        tile(R.id.photos, R.drawable.doodle_photos, R.string.photos, R.string.photos_about) { send(PhotosActivity::class.java) }
        tile(R.id.files, R.drawable.doodle_files, R.string.files, R.string.files_about) { send(FilesActivity::class.java) }
        tile(R.id.text, R.drawable.doodle_text, R.string.text, R.string.text_about) { send(WriteActivity::class.java) }
        tile(R.id.todo, R.drawable.doodle_todo, R.string.todo, R.string.todo_none) { open(TodoActivity::class.java) }
        findViewById<View>(R.id.settings).setOnClickListener { open(SettingsActivity::class.java) }
        status.setOnClickListener { if (Laptop.load(this) == null) pairing.start() else open(SettingsActivity::class.java) }
        TodoSyncJob.schedule(this)
        if (savedInstanceState == null) openLink(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    override fun onStart() {
        super.onStart()
        Receiving.watch(watcher)
    }

    override fun onResume() {
        super.onResume()
        PhoneNotifications.wake(this)
        showStatus()
        val left = Todos.get(this).today().count { !it.done }
        findViewById<View>(R.id.todo).findViewById<TextView>(R.id.about).text =
            if (left == 0) getString(R.string.todo_none) else resources.getQuantityString(R.plurals.todo_left, left, left)
        for (dot in dots) dot.apply {
            animate().cancel()
            translationX = 0f
            translationY = 0f
        }
        for (id in TILES) findViewById<View>(id).let { tile -> listOf(tile, tile.parent as View).forEach { it.translationZ = 0f } }
    }

    override fun onStop() {
        Receiving.unwatch(watcher)
        super.onStop()
    }

    private fun openLink(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) pairing.offer(intent.dataString)
    }

    private fun showStatus() {
        val laptop = Laptop.load(this)?.name
        val file = Receiving.file
        status.text = when {
            laptop == null -> getString(R.string.status_none)
            file != null -> getString(R.string.status_file, file)
            Receiving.isConnected -> getString(R.string.status_here, laptop)
            Receiving.isOn(this) -> getString(R.string.status_looking, laptop)
            else -> getString(R.string.status_off, laptop)
        }
        // The dot is pale until the laptop is there.
        status.compoundDrawablesRelative[0]?.mutate()?.alpha = if (Receiving.isConnected) 255 else 80
    }

    private fun tile(id: Int, doodle: Int, name: Int, about: Int, action: () -> Unit) {
        val tile = findViewById<View>(id)
        tile.findViewById<ImageView>(R.id.doodle).setImageResource(doodle)
        tile.findViewById<TextView>(R.id.name).setText(name)
        tile.findViewById<TextView>(R.id.about).setText(about)
        // Lifted for a moment, so the dot passes over the others, but without a shadow.
        tile.outlineProvider = null
        val dot = tile.findViewById<View>(R.id.dot)
        dots += dot
        tile.setOnClickListener {
            // The dot flies off, and the page follows it.
            for (view in listOf(tile, tile.parent as View)) view.translationZ = 1f
            dot.animate().translationX(tile.width * 1.5f).translationY(-tile.height * 1.5f)
                .setDuration(FLIGHT_MS).setInterpolator(AccelerateInterpolator(1.5f))
                .withEndAction(action)
        }
    }

    private fun send(page: Class<*>) = if (Laptop.load(this) == null) land() else open(page)

    /** Without a laptop there is nowhere to go. */
    private fun land() {
        for (dot in dots) dot.animate().translationX(0f).translationY(0f).setDuration(FLIGHT_MS).withEndAction(null)
        pairing.start()
    }

    private fun open(page: Class<*>) = startActivity(Intent(this, page))

    private companion object {
        const val FLIGHT_MS = 200L
        val TILES = intArrayOf(R.id.photos, R.id.files, R.id.text, R.id.todo)
    }
}
