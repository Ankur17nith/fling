package io.github.ankur17nith.fling

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import java.io.IOException
import kotlin.concurrent.thread

/** Syncs now and then, so both sides match before you look at them, and takes what the laptop has. */
class TodoSyncJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        val laptop = Laptop.load(this) ?: return false
        PhoneNotifications.wake(this)
        PhoneNotifications.resend()
        thread {
            try {
                // On mobile data alone the laptop cannot be near, so do not try.
                if (LaptopClient.onLocalNetwork()) Todos.get(this).sync(LaptopClient(laptop))
            } catch (_: IOException) {
                // The next run tries again.
            }
            if (LaptopClient.onLocalNetwork() && !Receiving.isHeldFor(Receiving.Reason.LISTENING)) receive()
            jobFinished(params, false)
        }
        return true
    }

    private fun receive() {
        Receiving.hold(this, Receiving.Reason.SYNCING)
        val began = SystemClock.elapsedRealtime()
        // Android gives a job ten minutes.
        fun waited(ms: Long) = SystemClock.elapsedRealtime() - began > ms
        while (!waited(LOOK_MS) || (Receiving.file != null && !waited(LONGEST_MS))) Thread.sleep(500)
        Receiving.release(this, Receiving.Reason.SYNCING)
    }

    override fun onStopJob(params: JobParameters): Boolean {
        Receiving.release(this, Receiving.Reason.SYNCING)
        return false
    }

    companion object {
        private const val ID = 1
        private const val LOOK_MS = 15_000L
        private const val LONGEST_MS = 9L * 60 * 1000
        private const val EVERY_MS = 15L * 60 * 1000 // the shortest Android allows

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (Laptop.load(context) == null || scheduler.getPendingJob(ID) != null) return
            scheduler.schedule(
                JobInfo.Builder(ID, ComponentName(context, TodoSyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(EVERY_MS)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}
