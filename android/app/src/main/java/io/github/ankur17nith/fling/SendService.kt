package io.github.ankur17nith.fling

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.IOException
import java.util.concurrent.Executors

/** Sends files one after another, and keeps going when the app is closed. */
class SendService : Service() {

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val laptop = Laptop.load(this)
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, ONGOING, progress(laptop?.name.orEmpty(), 0, 0, 0), type)
        val clip = intent?.clipData
        val uris = (0 until (clip?.itemCount ?: 0)).mapNotNull { clip?.getItemAt(it)?.uri }
        val text = intent?.getStringExtra(TEXT)
        worker.execute {
            if (laptop != null) sendAll(laptop, uris, text, startId)
            // Only the newest request stops the service, so queued ones finish.
            main.post { stopSelf(startId) }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun sendAll(laptop: Laptop, uris: List<Uri>, text: String?, startId: Int) {
        val total = uris.size + if (text != null) 1 else 0
        var sent = 0
        var problem: String? = null
        try {
            val client = LaptopClient(laptop)
            val host = client.findHost()
            if (host == null) {
                problem = getString(R.string.cannot_reach, laptop.name)
            } else {
                if (text != null) {
                    client.sendText(host, text)
                    sent++
                }
                for ((index, uri) in uris.withIndex()) {
                    try {
                        sendFile(client, host, laptop, uri, index + 1, total)
                        sent++
                    } catch (_: UnreadableException) {
                        // One bad file should not stop the others.
                        problem = getString(R.string.unreadable)
                    }
                }
            }
        } catch (_: RejectedException) {
            problem = getString(R.string.rejected)
        } catch (_: NotSavedException) {
            problem = getString(R.string.not_saved)
        } catch (_: IOException) {
            problem = getString(R.string.interrupted)
        }
        report(laptop, sent, total, problem, startId, onlyText = uris.isEmpty())
    }

    private fun sendFile(client: LaptopClient, host: String, laptop: Laptop, uri: Uri, number: Int, total: Int) {
        val (name, size) = describe(uri)
        val input = try {
            contentResolver.openInputStream(uri) ?: throw IOException("no data")
        } catch (e: Exception) {
            throw UnreadableException(e)
        }
        input.use {
            var shownAt = 0L
            client.send(host, name, it) { bytes ->
                val now = SystemClock.uptimeMillis()
                if (now - shownAt > 500) {
                    shownAt = now
                    val percent = if (size > 0) (bytes * 100 / size).toInt().coerceAtMost(100) else 0
                    notifications.notify(ONGOING, progress(laptop.name, number, total, percent))
                }
            }
        }
    }

    private fun describe(uri: Uri): Pair<String, Long> {
        var name: String? = null
        var size = 0L
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getString(0)
                    size = it.getLong(1)
                }
            }
        } catch (_: Exception) {
            // Some apps share files without describing them.
        }
        val base = name?.takeIf(String::isNotBlank) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        if ('.' in base) return base to size
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(contentResolver.getType(uri))
        return (if (ext != null) "$base.$ext" else base) to size
    }

    private fun report(laptop: Laptop, sent: Int, total: Int, problem: String?, startId: Int, onlyText: Boolean) {
        val failed = total - sent
        val summary = if (failed == 0 && onlyText) {
            getString(R.string.text_sent, laptop.name)
        } else if (failed == 0) {
            resources.getQuantityString(R.plurals.sent, sent, sent, laptop.name)
        } else {
            (if (onlyText) getString(R.string.text_failed) else resources.getQuantityString(R.plurals.some_failed, failed, failed)) + ". " + problem.orEmpty()
        }
        main.post { Toast.makeText(applicationContext, summary, Toast.LENGTH_LONG).show() }
        if (failed > 0) {
            notifications.notify(
                RESULT + startId,
                builder().setContentTitle(getString(R.string.failed)).setContentText(summary)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(summary)).setAutoCancel(true).build(),
            )
        }
    }

    private fun progress(laptop: String, number: Int, total: Int, percent: Int): Notification = builder()
        .setContentTitle(getString(R.string.sending, laptop))
        .setContentText(if (total > 0) getString(R.string.progress, number, total) else null)
        .setProgress(100, percent, percent == 0)
        .setOngoing(true).setOnlyAlertOnce(true).build()

    private fun builder() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_send)
        .setContentIntent(
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
        )

    companion object {
        private const val CHANNEL = "transfers"
        private const val TEXT = "text"
        private const val ONGOING = 1
        private const val RESULT = 1000

        fun start(context: Context, uris: List<Uri>, text: String? = null) {
            // Android limits how much one intent can carry.
            val batches = uris.chunked(500).ifEmpty { listOf(emptyList()) }
            for ((i, batch) in batches.withIndex()) {
                val intent = Intent(context, SendService::class.java)
                if (i == 0 && text != null) intent.putExtra(TEXT, text)
                if (batch.isNotEmpty()) {
                    // Passing them as clip data lends the service our access.
                    intent.clipData = ClipData.newRawUri("files", batch[0]).apply {
                        batch.drop(1).forEach { addItem(ClipData.Item(it)) }
                    }
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }
}
