package io.github.ankur17nith.fling

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** One notification, as the laptop shows it. */
data class PhoneNote(val key: String, val app: String, val title: String, val text: String, val time: Long)

/**
 * Keeps the laptop's notch in step with the notifications on this phone. Every
 * change sends the whole current list, so nothing stays behind on the laptop
 * after a lost connection, and what is read here disappears there.
 *
 * Android runs this once the user allows notification access. It sends nothing
 * while the switch in the app is off, but still lets [Receiving] wait.
 */
class PhoneNotifications : NotificationListenerService() {

    @VisibleForTesting internal val thread = HandlerThread("notifications")
    private lateinit var handler: Handler
    private lateinit var awake: PowerManager.WakeLock
    private val sendTask = Runnable(::send)

    // Only used on the thread above.
    private var sentTo: Laptop? = null
    private var sent: List<PhoneNote>? = null

    @Volatile private var retryAt = 0L
    private val waiting = AtomicBoolean()

    override fun onCreate() {
        super.onCreate()
        thread.start()
        handler = Handler(thread.looper)
        awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fling:notifications")
            .apply { setReferenceCounted(false) }
    }

    override fun onDestroy() {
        connected = null
        Receiving.release(this, Receiving.Reason.LISTENING)
        thread.quitSafely()
        super.onDestroy()
    }

    override fun onListenerConnected() {
        connected = this
        // Android keeps the app running now, so it can also wait for files.
        Receiving.hold(this, Receiving.Reason.LISTENING)
        schedule()
    }

    override fun onListenerDisconnected() {
        connected = null
        Receiving.release(this, Receiving.Reason.LISTENING)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = schedule()

    override fun onNotificationRemoved(sbn: StatusBarNotification) = schedule()

    /** Sends soon. Changes that come together are sent together. */
    private fun schedule() {
        if (!isOn(this) || !waiting.compareAndSet(false, true)) return
        val wait = maxOf(TOGETHER_MS, retryAt - SystemClock.uptimeMillis())
        // The phone may be asleep on the desk; stay awake just long enough.
        if (wait == TOGETHER_MS) awake.acquire(AWAKE_MS)
        handler.postDelayed(sendTask, wait)
    }

    private fun send() {
        waiting.set(false)
        try {
            val laptop = Laptop.load(this) ?: return
            // On mobile data alone the laptop cannot be near, so do not try.
            if (!LaptopClient.onLocalNetwork()) return
            val notes = if (isOn(this)) current() else emptyList()
            if (laptop == sentTo && notes == sent) return
            val client = LaptopClient(laptop)
            val host = client.findHost() ?: throw IOException("laptop not found")
            client.sendNotifications(host, toJson(phoneId(this), notes))
            sentTo = laptop
            sent = notes
        } catch (_: IOException) {
            // Do not search the network for every message while the laptop is away.
            sentTo = null
            retryAt = SystemClock.uptimeMillis() + RETRY_MS
        } finally {
            if (awake.isHeld) awake.release()
        }
    }

    private fun current(): List<PhoneNote> {
        val active = try {
            activeNotifications.orEmpty()
        } catch (_: SecurityException) {
            // Access was taken away a moment ago.
            emptyArray()
        }
        val rankings: RankingMap? = currentRanking
        val ranking = Ranking()
        return worthShowing(
            active.toList(), packageName,
            alerts = { key ->
                rankings?.getRanking(key, ranking) != true ||
                    ranking.importance >= NotificationManager.IMPORTANCE_DEFAULT
            },
            appName = ::appName,
        )
    }

    private fun appName(name: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(name, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        name
    }

    companion object {
        private const val TOGETHER_MS = 400L
        private const val AWAKE_MS = 20_000L
        private const val RETRY_MS = 60_000L
        private const val MAX_NOTES = 50
        private const val MAX_TEXT = 500
        private const val HIDDEN_FLAGS = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_LOCAL_ONLY

        @Volatile private var connected: PhoneNotifications? = null

        fun component(context: Context) = ComponentName(context, PhoneNotifications::class.java)

        fun hasAccess(context: Context) =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        private fun prefs(context: Context) = context.getSharedPreferences("notifications", Context.MODE_PRIVATE)

        fun isOn(context: Context) = prefs(context).getBoolean("on", false)

        fun setOn(context: Context, on: Boolean) {
            prefs(context).edit { putBoolean("on", on) }
            // Switching off sends an empty list, which clears the notch.
            connected?.run { handler.post(sendTask) }
        }

        /** Asks Android to run this again, in case the phone stopped it. */
        fun wake(context: Context) {
            if (connected == null && hasAccess(context)) requestRebind(component(context))
        }

        /** Sends the list again, for a laptop that was away or has restarted. */
        fun resend() {
            connected?.run {
                handler.post {
                    // When off, there may still be a list to clear on the laptop.
                    if (isOn(this) || !sent.isNullOrEmpty()) {
                        sentTo = null
                        send()
                    }
                }
            }
        }

        /** Tells the laptop which phone this is. */
        @Synchronized fun phoneId(context: Context): String {
            prefs(context).getString("phone", null)?.let { return it }
            return UUID.randomUUID().toString().also { prefs(context).edit { putString("phone", it) } }
        }

        /** Leaves out music players, silent notifications and other things nobody needs to read. */
        fun worthShowing(
            active: List<StatusBarNotification>, ownPackage: String,
            alerts: (key: String) -> Boolean, appName: (packageName: String) -> String,
        ): List<PhoneNote> {
            fun isSummary(it: StatusBarNotification) = it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
            val groups = active.filterNot(::isSummary).map { it.groupKey }.toSet()
            return active.mapNotNull { sbn ->
                val n = sbn.notification
                val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim().take(MAX_TEXT)
                val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim().take(MAX_TEXT)
                val skip = sbn.packageName == ownPackage ||
                    n.flags and HIDDEN_FLAGS != 0 ||
                    n.visibility == Notification.VISIBILITY_SECRET ||
                    n.category == Notification.CATEGORY_TRANSPORT ||
                    // A summary repeats the notifications it stands for.
                    isSummary(sbn) && sbn.groupKey in groups ||
                    title.isEmpty() && text.isEmpty() ||
                    !alerts(sbn.key)
                if (skip) null else PhoneNote(sbn.key, appName(sbn.packageName), title, text, sbn.postTime)
            }.sortedByDescending { it.time }.take(MAX_NOTES)
        }

        fun toJson(phone: String, notes: List<PhoneNote>): String = JSONObject()
            .put("phone", phone)
            .put("notifications", JSONArray(notes.map {
                JSONObject().put("key", it.key).put("app", it.app).put("title", it.title)
                    .put("text", it.text).put("time", it.time)
            }))
            .toString()
    }
}
