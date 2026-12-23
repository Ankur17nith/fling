package io.github.ankur17nith.fling

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat

/** Receives files from the share menu of other apps. */
class ShareActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle()
        finish()
    }

    private fun handle() {
        if (Laptop.load(this) == null) {
            Toast.makeText(this, R.string.not_paired, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java))
            return
        }
        val uris = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }.filter {
            // Never let another app make us send our own private files.
            it.scheme == ContentResolver.SCHEME_CONTENT && it.authority?.startsWith(packageName) != true
        }
        val text = if (uris.isEmpty()) intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() else null
        if (uris.isEmpty() && text.isNullOrEmpty()) {
            Toast.makeText(this, R.string.unreadable, Toast.LENGTH_LONG).show()
            return
        }
        val message = if (text != null) getString(R.string.sending_text)
        else resources.getQuantityString(R.plurals.queued, uris.size, uris.size)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        SendService.start(this, uris, text)
    }
}
