package io.github.ankur17nith.fling

import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FromLaptopTest {
    private val app = RuntimeEnvironment.getApplication()
    private val laptop = Laptop("fedora", listOf("127.0.0.1"), 47823, "ab12", "a".repeat(64), "b".repeat(64))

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

    @Test fun startsOnlyWhenPairedAndSwitchedOn() {
        fun started() = generateSequence { shadowOf(app).nextStartedService }
            .any { it.component?.className == ReceiveService::class.java.name }
        ReceiveService.update(app)
        assertFalse(started())
        Laptop.save(app, laptop)
        ReceiveService.setOn(app, false)
        assertFalse(started())
        ReceiveService.setOn(app, true)
        assertTrue(started())
        StartReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(started())
    }

    // Android 14 and newer stop the app without these.
    @Test fun mayStayConnectedInTheBackground() {
        val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!
        assertTrue("android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE" in asked)
        assertTrue("android.permission.CHANGE_NETWORK_STATE" in asked)
        assertTrue("android.permission.RECEIVE_BOOT_COMPLETED" in asked)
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
