package io.github.ankur17nith.fling

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.util.Size
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Stays connected to the laptop and saves the files it sends. Android only lets
 * an app wait in the background while it shows a notification.
 */
class ReceiveService : Service() {

    private lateinit var link: LaptopLink
    private var textCount = 0
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = link.retry()
        override fun onLost(network: Network) = link.retry()
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannels(
                listOf(
                    NotificationChannel(READY, getString(R.string.channel_ready), NotificationManager.IMPORTANCE_MIN)
                        .apply { setShowBadge(false) },
                    NotificationChannel(ARRIVED, getString(R.string.channel_arrived), NotificationManager.IMPORTANCE_DEFAULT),
                ),
            )
        }
        link = LaptopLink(this, ::show, ::announce, ::showText, ::stopSelf)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        show(null)
        val laptop = Laptop.load(this)
        if (laptop == null || !isOn(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        link.start()
        return START_STICKY
    }

    override fun onDestroy() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        link.stop()
        super.onDestroy()
    }

    /** The lasting notification; it names the file that is on its way. */
    private fun show(name: String?) {
        val laptop = Laptop.load(this)?.name.orEmpty()
        val notification = NotificationCompat.Builder(this, READY)
            .setSmallIcon(R.drawable.ic_send)
            .setContentTitle(getString(if (name == null) R.string.ready else R.string.receiving, laptop))
            .setContentText(name)
            .setContentIntent(openApp())
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, ONGOING, notification, type)
    }

    private fun announce(laptop: Laptop, files: List<Uri>, names: List<String>, failed: Int) {
        if (files.isNotEmpty()) notifications.notify(RESULT, arrived(laptop, files, names))
        if (failed > 0) {
            val text = resources.getQuantityString(R.plurals.not_received, failed, failed)
            notifications.notify(
                PROBLEM,
                NotificationCompat.Builder(this, ARRIVED).setSmallIcon(R.drawable.ic_send)
                    .setContentTitle(getString(R.string.not_received)).setContentText(text)
                    .setContentIntent(openApp()).setAutoCancel(true).build(),
            )
        }
    }

    /** Returns false when the user would not see it, so the laptop can say so. */
    private fun showText(laptop: Laptop, text: String): Boolean {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return false
        // Each text keeps its own notification, so none replaces another.
        val number = FIRST_TEXT + (textCount++ % MOST_TEXTS)
        val short = text.trim().take(1000)
        notifications.notify(
            number,
            NotificationCompat.Builder(this, ARRIVED)
                .setSmallIcon(R.drawable.ic_send)
                .setContentTitle(getString(R.string.from_laptop, laptop.name))
                .setContentText(short)
                .setStyle(NotificationCompat.BigTextStyle().bigText(short))
                .setContentIntent(TextActivity.intent(this, text, number))
                .addAction(0, getString(R.string.copy), CopyReceiver.intent(this, text, number))
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    private fun arrived(laptop: Laptop, files: List<Uri>, names: List<String>): Notification {
        val single = files.singleOrNull()
        val picture = files.firstNotNullOfOrNull(::thumbnail)
        return NotificationCompat.Builder(this, ARRIVED)
            .setSmallIcon(R.drawable.ic_send)
            .setContentTitle(getString(R.string.from_laptop, laptop.name))
            .setContentText(names.singleOrNull() ?: resources.getQuantityString(R.plurals.files, files.size, files.size))
            .setLargeIcon(picture)
            .apply {
                if (picture != null) {
                    setStyle(NotificationCompat.BigPictureStyle().bigPicture(picture).bigLargeIcon(null as Bitmap?))
                }
            }
            .setContentIntent(if (single != null) open(single, names[0]) else openApp())
            .setAutoCancel(true)
            .build()
    }

    private fun thumbnail(uri: Uri): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 29) contentResolver.loadThumbnail(uri, Size(1024, 512), null) else null
    } catch (_: IOException) {
        null // Not a picture or video.
    }

    private fun open(file: Uri, name: String): PendingIntent {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(file, Received.typeOf(name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            this, 1, Intent.createChooser(view, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun openApp() =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    companion object {
        private const val READY = "ready"
        private const val ARRIVED = "arrived"
        private const val ONGOING = 2
        private const val RESULT = 3
        private const val PROBLEM = 4
        private const val FIRST_TEXT = 100
        private const val MOST_TEXTS = 20

        private fun prefs(context: Context) = context.getSharedPreferences("receiving", Context.MODE_PRIVATE)

        fun isOn(context: Context) = prefs(context).getBoolean("on", true)

        fun setOn(context: Context, on: Boolean) {
            prefs(context).edit { putBoolean("on", on) }
            update(context)
        }

        /** Starts or stops it, to match the switch and the pairing. */
        fun update(context: Context) {
            val intent = Intent(context, ReceiveService::class.java)
            if (Laptop.load(context) == null || !isOn(context)) {
                context.stopService(intent)
                return
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: IllegalStateException) {
                // Android refuses this at times. Opening the app starts it.
                Log.w("Fling", "cannot wait for files now", e)
            }
        }
    }
}

/** The connection of [ReceiveService], on its own thread. */
class LaptopLink(
    private val context: Context,
    private val onFile: (name: String?) -> Unit,
    private val onArrived: (Laptop, files: List<Uri>, names: List<String>, failed: Int) -> Unit,
    private val onText: (Laptop, text: String) -> Boolean,
    private val onRejected: () -> Unit,
) {
    private val lock = Object()
    private var worker: Thread? = null
    private var again = false
    @Volatile private var client: LaptopClient? = null
    @Volatile private var stopped = false

    // Files that are saved, in case the laptop did not hear about it.
    private val saved = LinkedHashSet<String>()
    private val awake = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fling:receive").apply { setReferenceCounted(false) }

    fun start() {
        if (worker == null) worker = thread(name = "laptop-link") { run() } else retry()
    }

    fun stop() {
        stopped = true
        retry()
    }

    /** Connects afresh, for example because the network changed. */
    fun retry() {
        synchronized(lock) {
            again = true
            lock.notifyAll()
        }
        // Closing a connection may use the network, which Android forbids here.
        client?.let { thread { it.stopWaiting() } }
    }

    private fun run() {
        var host: String? = null
        var pause = FIRST_PAUSE_MS
        while (!stopped) {
            synchronized(lock) { again = false }
            val laptop = Laptop.load(context) ?: return
            try {
                if (!LaptopClient.onLocalNetwork()) throw IOException("no local network")
                val c = client?.takeIf { it.laptop == laptop } ?: LaptopClient(laptop).also { client = it; host = null }
                val address = host ?: c.findHost() ?: throw IOException("laptop not found")
                host = address
                val files = c.waitForFiles(address, PhoneNotifications.phoneId(context))
                pause = FIRST_PAUSE_MS
                if (files.isNotEmpty()) receive(c, address, laptop, files)
            } catch (_: RejectedException) {
                // The pairing was reset. Pairing again starts this again.
                onRejected()
                return
            } catch (_: IOException) {
                host = null
                rest(pause)
                pause = (pause * 2).coerceAtMost(LONGEST_PAUSE_MS)
            }
        }
    }

    private fun rest(ms: Long) = synchronized(lock) { if (!again && !stopped) lock.wait(ms) }

    private fun receive(client: LaptopClient, host: String, laptop: Laptop, files: List<LaptopFile>) {
        val phone = PhoneNotifications.phoneId(context)
        val uris = ArrayList<Uri>()
        val names = ArrayList<String>()
        var failed = 0
        try {
            for (file in files) {
                if (stopped) break
                awake.acquire(AWAKE_MS)
                if (file.id !in saved && file.text != null) {
                    if (onText(laptop, file.text)) saved += file.id
                } else if (file.id !in saved) {
                    onFile(file.name)
                    try {
                        val uri = client.fetch(host, phone, file.id) { Received.save(context, file.name, it) } ?: continue
                        uris += uri
                        names += file.name
                        saved += file.id
                    } catch (e: NotSavedException) {
                        Log.w("Fling", "could not save a file", e)
                        failed++
                    }
                }
                client.confirm(host, file.id, file.id in saved)
            }
        } finally {
            if (!stopped) onFile(null)
            if (uris.isNotEmpty() || failed > 0) onArrived(laptop, uris, names, failed)
            if (awake.isHeld) awake.release()
        }
    }

    private companion object {
        const val FIRST_PAUSE_MS = 5_000L
        const val LONGEST_PAUSE_MS = 60_000L
        const val AWAKE_MS = 30L * 60 * 1000
    }
}

/** Starts waiting for files again after a restart or an update of the app. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            ReceiveService.update(context)
        }
    }
}
