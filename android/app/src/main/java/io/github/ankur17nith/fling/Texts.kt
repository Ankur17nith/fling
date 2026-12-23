package io.github.ankur17nith.fling

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** What Fling does with short texts: copy them, and open them when they are links. */
object Texts {
    /** The laptop takes no more than this. Longer texts go as a file. */
    const val LONGEST = 100_000

    fun fits(text: String) = text.codePointCount(0, text.length) <= LONGEST

    /** The text as a web address, when it is nothing else. */
    fun link(text: String): Uri? = text.trim()
        .takeIf { t -> t.none(Char::isWhitespace) && (t.startsWith("https://", true) || t.startsWith("http://", true)) }
        ?.let(Uri::parse)?.takeIf { !it.host.isNullOrEmpty() }

    fun copy(context: Context, text: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Fling", text))
        // Newer versions show by themselves that something was copied.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
    }
}

/** The Copy button of a notification. */
class CopyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Texts.copy(context, intent.getStringExtra(TEXT) ?: return)
        NotificationManagerCompat.from(context).cancel(intent.getIntExtra(NOTIFICATION, 0))
    }

    companion object {
        private const val TEXT = "text"
        private const val NOTIFICATION = "notification"

        /** @param notification its number, which also keeps the texts of several apart */
        fun intent(context: Context, text: String, notification: Int): PendingIntent = PendingIntent.getBroadcast(
            context, notification,
            Intent(context, CopyReceiver::class.java).putExtra(TEXT, text).putExtra(NOTIFICATION, notification),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/** Shows a whole text from the laptop. */
class TextActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getStringExtra(TEXT) ?: return finish()
        val link = Texts.link(text)
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.from_laptop, Laptop.load(this)?.name.orEmpty()))
            .setMessage(text)
            .setPositiveButton(R.string.copy) { _, _ -> Texts.copy(this, text) }
            .setNegativeButton(R.string.close, null)
            .apply { if (link != null) setNeutralButton(R.string.open) { _, _ -> open(link) } }
            .setOnDismissListener { finish() }
            .show()
            .findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    private fun open(link: Uri) = try {
        startActivity(Intent(Intent.ACTION_VIEW, link))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val TEXT = "text"

        fun intent(context: Context, text: String, notification: Int): PendingIntent = PendingIntent.getActivity(
            context, notification,
            Intent(context, TextActivity::class.java).putExtra(TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
