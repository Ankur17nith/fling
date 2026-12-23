package io.github.ankur17nith.fling

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.io.IOException
import kotlin.concurrent.thread

/** Syncs now and then, so both sides match before you look at them. */
class TodoSyncJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        val laptop = Laptop.load(this) ?: return false
        PhoneNotifications.resend()
        // In case the phone stopped it.
        ReceiveService.update(this)
        thread {
            try {
                // On mobile data alone the laptop cannot be near, so do not try.
                if (LaptopClient.onLocalNetwork()) Todos.get(this).sync(LaptopClient(laptop))
            } catch (_: IOException) {
                // The next run tries again.
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1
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
