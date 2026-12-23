package io.github.ankur17nith.fling

import android.app.Notification
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random

/** Runs the phone's code against the real Linux program, given in FLING_BIN. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TransferTest {
    @get:Rule val home = TemporaryFolder()
    private var server: Process? = null
    private lateinit var laptop: Laptop
    private val inbox get() = File(home.root, "Downloads/Fling")

    private fun fling(vararg args: String): Process =
        ProcessBuilder(System.getenv("FLING_BIN"), *args).redirectErrorStream(true).apply {
            environment()["HOME"] = home.root.path
            environment()["XDG_CONFIG_HOME"] = File(home.root, ".config").path
        }.start()

    @Before fun start() {
        assumeTrue("FLING_BIN is not set", System.getenv("FLING_BIN") != null)
        val link = fling("pair").inputStream.bufferedReader().readLines().first { it.startsWith("fling://") }
        laptop = checkNotNull(Laptop.fromLink(link)).copy(hosts = listOf("127.0.0.1"))
        server = fling("run").also { it.inputStream.bufferedReader().readLine() }
    }

    @After fun stop() {
        server?.destroy()
        server?.waitFor(5, TimeUnit.SECONDS)
    }

    @Test fun sendsAFileUnchanged() {
        val data = Random(1).nextBytes(20_000_000)
        val client = LaptopClient(laptop)
        val host = checkNotNull(client.findHost())
        var last = 0L
        client.send(host, "छुट्टी & beach #1.jpg", data.inputStream()) { last = it }
        assertEquals(data.size.toLong(), last)
        assertArrayEquals(data, File(inbox, "छुट्टी & beach #1.jpg").readBytes())
    }

    @Test fun findsTheLaptopAfterItsAddressChanged() {
        assertNotNull(LaptopClient(laptop.copy(hosts = listOf("127.0.0.9"), port = laptop.port)).findHost())
        assertNotNull(LaptopClient(laptop.copy(hosts = emptyList())).findHost())
    }

    @Test fun refusesAnotherCertificate() {
        assertNull(LaptopClient(laptop.copy(fingerprint = "0".repeat(64))).findHost())
    }

    @Test fun reportsWhenThePairingWasReset() {
        assertThrows(RejectedException::class.java) { LaptopClient(laptop.copy(token = "0".repeat(64))).findHost() }
    }

    @Test fun aFileThatFailsHalfwayIsNotKept() {
        val bad = object : InputStream() {
            var left = 300_000
            override fun read() = if (left-- > 0) 1 else throw IOException("gone")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) throw IOException("gone")
                left -= len
                return len
            }
        }
        assertThrows(UnreadableException::class.java) { LaptopClient(laptop).send("127.0.0.1", "bad.jpg", bad) {} }
        Thread.sleep(500)
        assertEquals(emptyList<String>(), inbox.list().orEmpty().toList())
    }

    @Test fun todosGoBothWays() {
        val phone = Todos(File(home.root, "phone.json"))
        val tablet = Todos(File(home.root, "tablet.json"))
        val client = LaptopClient(laptop)
        phone.add("from phone")
        assertTrue(phone.sync(client))
        tablet.add("from tablet")
        assertTrue(tablet.sync(client))
        assertEquals(setOf("from phone", "from tablet"), tablet.today().map { it.text }.toSet())
        tablet.setDone(tablet.today().first { it.text == "from phone" }.id, true)
        tablet.sync(client)
        phone.sync(client)
        assertEquals(listOf("from tablet" to false, "from phone" to true), phone.today().map { it.text to it.done })
        tablet.delete(tablet.today()[0].id)
        tablet.sync(client)
        phone.setDone(phone.today()[0].id, true) // It had not heard of it yet.
        phone.sync(client)
        tablet.sync(client)
        assertEquals(listOf("from phone"), phone.today().map { it.text })
        assertEquals(listOf("from phone"), tablet.today().map { it.text })
        assertFalse(phone.sync(LaptopClient(laptop.copy(fingerprint = "0".repeat(64)))))
    }

    @Test fun theLaptopTakesNotifications() {
        val notes = listOf(PhoneNote("0|com.chat|1|null|10000", "Chat", "रिया", "Are you \"there\"?", 1))
        LaptopClient(laptop).sendNotifications("127.0.0.1", PhoneNotifications.toJson("0123456789abcdef", notes))
        assertTrue(File(home.root, ".config/fling/notifications.json").readText().contains("\"on\": true"))
        assertThrows(NotSavedException::class.java) { LaptopClient(laptop).sendNotifications("127.0.0.1", "{}") }
    }

    @Test fun theServiceSendsOnlyWhileSwitchedOn() {
        val app = RuntimeEnvironment.getApplication()
        val state = File(home.root, ".config/fling/notifications.json")
        Laptop.save(app, laptop)
        val service = Robolectric.buildService(PhoneNotifications::class.java).create().get()
        val message = Notification.Builder(app, "c").setContentTitle("Riya").setContentText("hi").build()
        shadowOf(service).addActiveNotification("com.chat", 1, message)
        fun wait() = shadowOf(service.thread.looper).idleFor(1, TimeUnit.SECONDS)

        service.onListenerConnected()
        wait()
        assertFalse(state.exists())

        PhoneNotifications.setOn(app, true)
        wait()
        assertTrue(state.exists())
    }

    @Test fun theLaptopTakesText() {
        // Without a notch, texts become files.
        LaptopClient(laptop).sendText("127.0.0.1", "नमस्ते\n\"two\"")
        assertEquals("नमस्ते\n\"two\"", File(inbox, "Text from phone.txt").readText())
        val long = "x".repeat(Texts.LONGEST + 1)
        LaptopClient(laptop).sendText("127.0.0.1", long)
        assertEquals(long, File(inbox, "Shared text.txt").readText())
    }

    @Test fun waitingForFilesCanBeStopped() {
        val client = LaptopClient(laptop)
        val began = System.nanoTime()
        thread { Thread.sleep(700); client.stopWaiting() }
        assertThrows(IOException::class.java) { client.waitForFiles("127.0.0.1", "0123456789abcdef") }
        assertTrue(System.nanoTime() - began < 10_000_000_000)
    }

    @Test fun ignoresOtherLinks() {
        assertNull(Laptop.fromLink("https://example.com"))
        assertNull(Laptop.fromLink("fling://pair?n=x"))
        assertNull(Laptop.fromLink(null))
        assertEquals(laptop, Laptop.fromLink(laptop.toLink()))
    }
}
