package io.github.ankur17nith.fling

import android.app.Activity
import android.content.ClipboardManager
import android.net.Uri
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/** Shows a layout that keeps clear of the system bars and the keyboard. */
fun AppCompatActivity.showPage(layout: Int) {
    enableEdgeToEdge()
    setContentView(layout)
    ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
        val space = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
        )
        v.updatePadding(space.left, space.top, space.right, space.bottom)
        insets
    }
    // The first page has no title of its own.
    findViewById<TextView>(R.id.page_title)?.text = title
    findViewById<View>(R.id.back)?.setOnClickListener { finish() }
}

/** Sends these, and says so. Returns false when there is no laptop to send to. */
fun Activity.fling(uris: List<Uri>, text: String? = null): Boolean {
    if (Laptop.load(this) == null) {
        Toast.makeText(this, R.string.not_paired, Toast.LENGTH_LONG).show()
        return false
    }
    val message = if (text != null) getString(R.string.sending_text)
    else resources.getQuantityString(R.plurals.queued, uris.size, uris.size)
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    SendService.start(this, uris, text)
    return true
}

fun Activity.copiedText(): String? = getSystemService(ClipboardManager::class.java).primaryClip
    ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
