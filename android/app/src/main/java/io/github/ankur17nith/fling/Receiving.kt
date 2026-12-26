package io.github.ankur17nith.fling

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.edit
import java.util.EnumSet
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Receives from the laptop while there is a reason to stay connected. Android
 * would only let an app wait all the time behind a lasting notification, so
 * Fling waits while it is open, and with every sync. With notification access
 * Android keeps the app running anyway, so then it can wait at any time.
 */
object Receiving {

    enum class Reason { OPEN, LISTENING, SYNCING, FINISHING }

    private val reasons = EnumSet.noneOf(Reason::class.java)
    private val watchers = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var link: LaptopLink? = null
    private var network: ConnectivityManager.NetworkCallback? = null

    /** Whether the laptop is there now. */
    @Volatile var isConnected = false
        private set

    /** The name of the file that is on its way, if any. */
    @Volatile var file: String? = null
        private set

    private fun prefs(context: Context) = context.getSharedPreferences("receiving", Context.MODE_PRIVATE)

    fun isOn(context: Context) = prefs(context).getBoolean("on", true)

    fun setOn(context: Context, on: Boolean) {
        prefs(context).edit { putBoolean("on", on) }
        update(context)
    }

    /** Connects to a laptop that was just paired. */
    @Synchronized fun startOver(context: Context) {
        disconnect(context.applicationContext)
        update(context)
    }

    @Synchronized fun isHeldFor(reason: Reason) = reason in reasons

    @Synchronized fun hold(context: Context, reason: Reason) {
        reasons += reason
        update(context)
    }

    @Synchronized fun release(context: Context, reason: Reason) {
        reasons -= reason
        update(context)
    }

    /** Lets a file that is on its way arrive, although the app is no longer open. */
    @Synchronized fun leaveApp(context: Context) {
        if (file != null && Reason.LISTENING !in reasons) {
            reasons += Reason.FINISHING
            ReceiveService.start(context)
        }
        release(context, Reason.OPEN)
    }

    /** Connects or disconnects, to match the reasons, the switch and the pairing. */
    @Synchronized private fun update(context: Context) {
        val app = context.applicationContext
        if (reasons.isEmpty() || !isOn(app) || Laptop.load(app) == null) return disconnect(app)
        link?.let {
            // It may be resting after it did not find the laptop.
            if (!isConnected) it.retry()
            return
        }
        val arrivals = Arrivals(app)
        lateinit var mine: LaptopLink
        mine = LaptopLink(
            app, { if (link === mine) onFile(app, it) }, arrivals::announce, arrivals::showText,
            onRejected = { ended(app, mine) },
            onConnected = { if (link === mine && it != isConnected) changed { isConnected = it } },
        )
        link = mine
        val watch = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = mine.retry()
            override fun onLost(network: Network) = mine.retry()
        }
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(watch)
        network = watch
        mine.start()
    }

    private fun disconnect(app: Context) {
        val old = link ?: return
        link = null
        old.stop()
        network?.let { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        network = null
        ReceiveService.stop()
        changed {
            isConnected = false
            file = null
        }
    }

    /** The pairing was reset. The next reason, or a new pairing, tries again. */
    @Synchronized private fun ended(app: Context, which: LaptopLink) {
        if (link === which) disconnect(app)
    }

    private fun onFile(app: Context, name: String?) {
        changed { file = name }
        if (name != null) return
        release(app, Reason.FINISHING)
        ReceiveService.stop()
    }

    private fun changed(change: () -> Unit) {
        change()
        main.post { watchers.forEach { it() } }
    }

    /** Calls this on the main thread after every change. */
    fun watch(watcher: () -> Unit) {
        watchers += watcher
    }

    fun unwatch(watcher: () -> Unit) {
        watchers -= watcher
    }
}

/** Stays connected to the laptop while any page of the app is open. */
class FlingApp : Application(), Application.ActivityLifecycleCallbacks {

    private val main = Handler(Looper.getMainLooper())
    private val leave = Runnable { Receiving.leaveApp(this) }
    private var open = 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        main.removeCallbacks(leave)
        if (open++ == 0) Receiving.hold(this, Receiving.Reason.OPEN)
    }

    override fun onActivityStopped(activity: Activity) {
        // Turning the phone closes a page and opens it again at once.
        if (--open == 0) main.postDelayed(leave, 1000)
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
