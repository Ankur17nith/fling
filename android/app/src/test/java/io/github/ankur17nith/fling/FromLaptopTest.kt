package io.github.ankur17nith.fling

import android.app.NotificationManager
import android.content.ClipboardManager
import android.net.Uri
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FromLaptopTest {
    private val app = RuntimeEnvironment.getApplication()
    private val laptop = Laptop("fedora", listOf("127.0.0.1"), 47823, "ab12", "a".repeat(64), "b".repeat(64))

    // Other tests leave pages open.
    @Before fun disconnect() = Receiving.Reason.entries.forEach { Receiving.release(app, it) }

    @Test fun cleansFileNames() {
        assertEquals("छुट्टी & beach #1.jpg", Received.safeName("छुट्टी & beach #1.jpg"))
        assertEquals("_etc_passwd", Received.safeName("/etc/passwd"))
        assertEquals("_.._x_.txt", Received.safeName("../../x?.txt"))
        assertEquals("file", Received.safeName("..."))
        val long = Received.safeName("न".repeat(300) + ".jpeg")
        assertTrue(long.endsWith(".jpeg") && long.encodeToByteArray().size <= 255)
    }

    @Test fun findsLinks() {
        assertEquals(Uri.parse("https://example.com/a?b=1"), Texts.link(" https://example.com/a?b=1\n"))
        assertNull(Texts.link("see https://example.com"))
        assertNull(Texts.link("javascript:alert(1)"))
        assertNull(Texts.link("https://"))
    }

    @Test fun waitsWithoutALastingNotification() {
        Laptop.save(app, laptop)
        val page = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertTrue(Receiving.isHeldFor(Receiving.Reason.OPEN))
        assertNull(shadowOf(app).nextStartedService)
        assertTrue(app.getSystemService(NotificationManager::class.java).activeNotifications.isEmpty())
        page.pause().stop()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertFalse(Receiving.isHeldFor(Receiving.Reason.OPEN))
    }

    @Test fun turningThePhoneKeepsTheConnection() {
        Laptop.save(app, laptop)
        val page = Robolectric.buildActivity(MainActivity::class.java).setup()
        page.recreate()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertTrue(Receiving.isHeldFor(Receiving.Reason.OPEN))
        page.pause().stop()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
    }

    // The app would crash if this ended before it showed its notification.
    @Test fun serviceShowsItsNotificationEvenWhenAllHasArrived() {
        val service = Robolectric.buildService(ReceiveService::class.java).create().startCommand(0, 1).get()
        assertNotNull(shadowOf(service).lastForegroundNotification)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun waitsAtAnyTimeWithNotificationAccess() {
        val listener = Robolectric.buildService(PhoneNotifications::class.java).create().get()
        listener.onListenerConnected()
        assertTrue(Receiving.isHeldFor(Receiving.Reason.LISTENING))
        listener.onListenerDisconnected()
        assertFalse(Receiving.isHeldFor(Receiving.Reason.LISTENING))
    }

    @Test fun copyButtonCopiesItsOwnText() {
        val first = CopyReceiver.intent(app, "one", 100)
        val second = CopyReceiver.intent(app, "two", 101)
        for ((button, text) in listOf(second to "two", first to "one")) {
            CopyReceiver().onReceive(app, shadowOf(button).savedIntent)
            val clip = app.getSystemService(ClipboardManager::class.java).primaryClip
            assertEquals(text, clip?.getItemAt(0)?.text.toString())
        }
    }
}
