package io.github.ankur17nith.fling

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.io.IOException

/** Tells about files and texts that came from the laptop. */
class Arrivals(private val context: Context) {

    private var textCount = 0
    private val notifications = context.getSystemService(NotificationManager::class.java)

    init {
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(
                NotificationChannel(ARRIVED, context.getString(R.string.channel_arrived), NotificationManager.IMPORTANCE_DEFAULT),
            )
            // Up to 0.3.0 a notification stayed all the time, in its own channel.
            notifications.deleteNotificationChannel("ready")
        }
    }

    fun announce(laptop: Laptop, files: List<Uri>, names: List<String>, failed: Int) {
        if (files.isNotEmpty()) notifications.notify(RESULT, arrived(laptop, files, names))
        if (failed > 0) {
            val text = context.resources.getQuantityString(R.plurals.not_received, failed, failed)
            notifications.notify(
                PROBLEM,
                NotificationCompat.Builder(context, ARRIVED).setSmallIcon(R.drawable.ic_send)
                    .setContentTitle(context.getString(R.string.not_received)).setContentText(text)
                    .setContentIntent(openApp(context)).setAutoCancel(true).build(),
            )
        }
    }

    /** Returns false when the user would not see it, so the laptop can say so. */
    fun showText(laptop: Laptop, text: String): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        // Each text keeps its own notification, so none replaces another.
        val number = FIRST_TEXT + (textCount++ % MOST_TEXTS)
        val short = text.trim().take(1000)
        notifications.notify(
            number,
            NotificationCompat.Builder(context, ARRIVED)
                .setSmallIcon(R.drawable.ic_send)
                .setContentTitle(context.getString(R.string.from_laptop, laptop.name))
                .setContentText(short)
                .setStyle(NotificationCompat.BigTextStyle().bigText(short))
                .setContentIntent(TextActivity.intent(context, text, number))
                .addAction(0, context.getString(R.string.copy), CopyReceiver.intent(context, text, number))
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    private fun arrived(laptop: Laptop, files: List<Uri>, names: List<String>): Notification {
        val single = files.singleOrNull()
        val picture = files.firstNotNullOfOrNull(::thumbnail)
        return NotificationCompat.Builder(context, ARRIVED)
            .setSmallIcon(R.drawable.ic_send)
            .setContentTitle(context.getString(R.string.from_laptop, laptop.name))
            .setContentText(names.singleOrNull() ?: context.resources.getQuantityString(R.plurals.files, files.size, files.size))
            .setLargeIcon(picture)
            .apply {
                if (picture != null) {
                    setStyle(NotificationCompat.BigPictureStyle().bigPicture(picture).bigLargeIcon(null as Bitmap?))
                }
            }
            .setContentIntent(if (single != null) open(single, names[0]) else openApp(context))
            .setAutoCancel(true)
            .build()
    }

    private fun thumbnail(uri: Uri): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 29) context.contentResolver.loadThumbnail(uri, Size(1024, 512), null) else null
    } catch (_: IOException) {
        null // Not a picture or video.
    }

    private fun open(file: Uri, name: String): PendingIntent {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(file, Received.typeOf(name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context, 1, Intent.createChooser(view, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        private const val ARRIVED = "arrived"
        private const val RESULT = 3
        private const val PROBLEM = 4
        private const val FIRST_TEXT = 100
        private const val MOST_TEXTS = 20

        fun openApp(context: Context): PendingIntent =
            PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    }
}
