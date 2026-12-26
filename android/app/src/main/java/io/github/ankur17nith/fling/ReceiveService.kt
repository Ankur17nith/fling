package io.github.ankur17nith.fling

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Lets files that are already on their way arrive after the app is closed.
 * Its notification goes away with the last of them.
 */
class ReceiveService : Service() {

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel_receiving), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_send)
            .setContentTitle(getString(R.string.receiving, Laptop.load(this)?.name.orEmpty()))
            .setProgress(0, 0, true)
            .setContentIntent(Arrivals.openApp(this))
            .setOngoing(true).setShowWhen(false)
            .build()
        // Android stops the app when this is missing, also when all has arrived.
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, ONGOING, notification, type)
        running = this
        if (Receiving.file == null) stopSelf()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        running = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "receiving"
        private const val ONGOING = 2
        @Volatile private var running: ReceiveService? = null

        fun start(context: Context) = try {
            ContextCompat.startForegroundService(context, Intent(context, ReceiveService::class.java))
        } catch (e: IllegalStateException) {
            // Android refuses this at times. The laptop then offers the file again.
            Log.w("Fling", "cannot go on in the background", e)
        }

        fun stop() {
            running?.stopSelf()
        }
    }
}
