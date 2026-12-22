package io.github.ankur17nith.fling

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class PhoneNotificationsTest {
    private var id = 0

    private fun posted(from: String = "com.chat", edit: NotificationCompat.Builder.() -> Unit): StatusBarNotification {
        val n: Notification = NotificationCompat.Builder(RuntimeEnvironment.getApplication(), "c")
            .setSmallIcon(R.drawable.ic_mark).apply(edit).build()
        id++
        @Suppress("DEPRECATION")
        return StatusBarNotification(from, from, id, null, 10_000, 0, 0, n, Process.myUserHandle(), id.toLong())
    }

    private fun shown(vararg active: StatusBarNotification, silent: Int = -1) = PhoneNotifications.worthShowing(
        active.toList(), "io.github.ankur17nith.fling",
        alerts = { key -> active.indexOfFirst { it.key == key } != silent },
        appName = { it.removePrefix("com.") },
    )

    @Test fun showsMessagesNewestFirst() {
        val notes = shown(
            posted { setContentTitle("Riya").setContentText(" hi ") },
            posted("com.mail") { setContentTitle("Prof") },
        )
        assertEquals(listOf(Triple("mail", "Prof", ""), Triple("chat", "Riya", "hi")), notes.map { Triple(it.app, it.title, it.text) })
    }

    @Test fun leavesOutWhatNobodyReads() {
        val notes = shown(
            posted { setContentTitle("silent") },
            posted("io.github.ankur17nith.fling") { setContentTitle("own") },
            posted { setContentTitle("download").setOngoing(true) },
            posted { setContentTitle("local").setLocalOnly(true) },
            posted { setContentTitle("song").setCategory(Notification.CATEGORY_TRANSPORT) },
            posted { setContentTitle("secret").setVisibility(NotificationCompat.VISIBILITY_SECRET) },
            posted { },
            silent = 0,
        )
        assertEquals(emptyList<PhoneNote>(), notes)
    }

    @Test fun aSummaryShowsOnlyWithoutItsMessages() {
        val summary = posted { setContentTitle("2 new messages").setGroup("g").setGroupSummary(true) }
        val message = posted { setContentTitle("Riya").setGroup("g") }
        assertEquals(listOf("Riya"), shown(summary, message).map { it.title })
        assertEquals(listOf("2 new messages"), shown(summary).map { it.title })
    }
}
