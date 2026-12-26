package io.github.ankur17nith.fling

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore.MediaColumns.DISPLAY_NAME
import android.provider.MediaStore.MediaColumns.IS_PENDING
import android.provider.MediaStore.MediaColumns.RELATIVE_PATH
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** The part of Android that keeps photos, videos and downloads. */
private class FakeStore(private val folder: File) : ContentProvider() {
    val rows = LinkedHashMap<Long, ContentValues>()
    var full = false
    /** Files wait here until it is open. */
    @Volatile var gate = CountDownLatch(0)

    fun file(uri: Uri) = File(folder, "${ContentUris.parseId(uri)}")
    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        gate.await(20, TimeUnit.SECONDS)
        if (full) throw IllegalStateException("no space")
        val id = rows.size + 1L
        rows[id] = ContentValues(values).apply { put("collection", uri.path) }
        return ContentUris.withAppendedId(uri, id)
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE)

    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<String>?): Int {
        rows.getValue(ContentUris.parseId(uri)).putAll(values)
        return 1
    }

    override fun delete(uri: Uri, s: String?, a: Array<String>?): Int {
        file(uri).delete()
        return if (rows.remove(ContentUris.parseId(uri)) != null) 1 else 0
    }

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, c: Array<String>?, w: String?, a: Array<String>?, s: String?) = null
}

/** Sends from the real Linux program, given in FLING_BIN, to the phone's code. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LaptopToPhoneTest {
    @get:Rule val home = TemporaryFolder()
    private val app: Context = RuntimeEnvironment.getApplication()
    private val running = ArrayList<Process>()
    private lateinit var busAddress: String
    private lateinit var laptop: Laptop
    private lateinit var store: FakeStore
    private lateinit var link: LaptopLink

    private data class Arrival(val files: List<Uri>, val names: List<String>, val failed: Int)
    private val arrivals = LinkedBlockingQueue<Arrival>()
    private var textsShown = true
    private val texts = LinkedBlockingQueue<String>()
    private val rejected = LinkedBlockingQueue<Unit>()

    private fun start(vararg command: String): Process =
        ProcessBuilder(*command).redirectErrorStream(true).apply {
            environment()["HOME"] = home.root.path
            environment()["XDG_CONFIG_HOME"] = File(home.root, ".config").path
            if (::busAddress.isInitialized) environment()["DBUS_SESSION_BUS_ADDRESS"] = busAddress
        }.start().also { it.outputStream.close() }

    private fun fling(vararg args: String): String =
        start(System.getenv("FLING_BIN"), *args).inputStream.bufferedReader().readText()

    private fun runLaptop() {
        val process = start(System.getenv("FLING_BIN"), "run")
        running += process
        val log = process.inputStream.bufferedReader()
        while ("ready on port" !in log.readLine()) Unit
    }

    @Before fun start() {
        // Other tests leave pages open.
        Receiving.Reason.entries.forEach { Receiving.release(app, it) }
        assumeTrue("FLING_BIN is not set", System.getenv("FLING_BIN") != null)
        val bus = try {
            ProcessBuilder("dbus-daemon", "--session", "--nofork", "--print-address").start()
        } catch (_: IOException) {
            null
        }
        assumeTrue("dbus-daemon is not installed", bus != null)
        running += bus!!
        busAddress = bus.inputStream.bufferedReader().readLine()
        laptop = checkNotNull(Laptop.fromLink(fling("pair").lines().first { it.startsWith("fling://") }))
            .copy(hosts = listOf("127.0.0.1"))
        runLaptop()
        Laptop.save(app, laptop)
        store = FakeStore(home.newFolder("store"))
        store.attachInfo(app, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", store)
        link = LaptopLink(
            app, {}, { _, files, names, failed -> arrivals += Arrival(files, names, failed) },
            { _, text -> texts += text; textsShown }, { rejected += Unit },
        )
    }

    @After fun stop() {
        if (::link.isInitialized) link.stop()
        running.reversed().forEach { it.destroy(); it.waitFor(5, TimeUnit.SECONDS) }
    }

    private fun file(name: String, data: ByteArray) = File(home.root, name).apply { writeBytes(data) }.path

    private fun <T> LinkedBlockingQueue<T>.next(): T = checkNotNull(poll(15, TimeUnit.SECONDS)) { "nothing came" }

    @Test fun filesLandWhereTheyBelong() {
        link.start()
        val photo = Random(1).nextBytes(12_000_000)
        val answer = fling(
            "send", file("छुट्टी & beach #1.jpg", photo), file("clip.mp4", ByteArray(0)), file("notes.pdf", byteArrayOf(1, 2)),
        )
        val arrived = arrivals.next()
        assertTrue(answer, "phone" in answer)
        assertEquals(listOf("छुट्टी & beach #1.jpg", "clip.mp4", "notes.pdf"), arrived.names)
        assertEquals(0, arrived.failed)
        assertArrayEquals(photo, store.file(arrived.files[0]).readBytes())
        assertEquals(
            listOf("Pictures/Fling", "Movies/Fling", "Download/Fling"),
            store.rows.values.map { it.getAsString(RELATIVE_PATH) },
        )
        assertEquals("छुट्टी & beach #1.jpg", store.rows.getValue(1).getAsString(DISPLAY_NAME))
        assertTrue(store.rows.values.all { it.getAsInteger(IS_PENDING) == 0 })

        // The connection stays, so the next one arrives at once, and only once.
        val began = System.nanoTime()
        fling("send", file("two.png", byteArrayOf(3)))
        assertEquals(listOf("two.png"), arrivals.next().names)
        assertTrue(System.nanoTime() - began < 3_000_000_000)
    }

    @Test fun textArrivesUnchanged() {
        fling("text", "नमस्ते \"one\"\n<b>two</b> https://example.com")
        link.start()
        assertEquals("नमस्ते \"one\"\n<b>two</b> https://example.com", texts.next())
    }

    @Test fun saysWhenATextCannotBeShown() {
        textsShown = false
        link.start()
        fling("text", "one")
        texts.next()
        // The laptop gives up on it instead of sending it again and again.
        textsShown = true
        fling("text", "two")
        assertEquals("two", texts.next())
        assertTrue(texts.isEmpty())
    }

    @Test fun aFullPhoneIsReportedAndTheRestStillWorks() {
        link.start()
        store.full = true
        fling("send", file("a.jpg", byteArrayOf(1)))
        assertEquals(Arrival(emptyList(), emptyList(), 1), arrivals.next())
        store.full = false
        fling("send", file("b.jpg", byteArrayOf(1)))
        assertEquals(listOf("b.jpg"), arrivals.next().names)
        assertEquals(1, store.rows.size)
    }

    @Test fun connectsAgainWhenTheLaptopComesBack() {
        link.start()
        fling("send", file("a.jpg", byteArrayOf(1)))
        arrivals.next()
        running.removeAt(running.lastIndex).run { destroy(); waitFor() }
        runLaptop()
        link.retry()
        fling("send", file("b.jpg", byteArrayOf(1)))
        assertEquals(listOf("b.jpg"), arrivals.next().names)
    }

    @Test fun stopsWhenThePairingWasReset() {
        Laptop.save(app, laptop.copy(token = "0".repeat(64)))
        link.start()
        rejected.next()
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(150) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("did not happen: $what")
    }

    @Test fun receivesOnlyWhileThereIsAReason() {
        assertTrue(fling("send", file("a.pdf", byteArrayOf(1))).contains("not connected"))
        assertEquals(0, store.rows.size)
        Receiving.hold(app, Receiving.Reason.OPEN)
        waitUntil("the first file arrives") { store.rows.size == 1 && Receiving.file == null }
        assertTrue(Receiving.isConnected)
        // Another reason does not disturb the connection.
        Receiving.hold(app, Receiving.Reason.SYNCING)
        Receiving.release(app, Receiving.Reason.OPEN)
        fling("send", file("b.pdf", byteArrayOf(1)))
        waitUntil("the second file arrives") { store.rows.size == 2 && Receiving.file == null }
        assertTrue(Receiving.isConnected)
        Receiving.release(app, Receiving.Reason.SYNCING)
        assertTrue(!Receiving.isConnected)
        Thread.sleep(500)
        fling("send", file("c.pdf", byteArrayOf(1)))
        Thread.sleep(1500)
        assertEquals(2, store.rows.size)
    }

    @Test fun aFileOnItsWayArrivesAfterTheAppIsClosed() {
        Receiving.hold(app, Receiving.Reason.OPEN)
        waitUntil("connected") { Receiving.isConnected }
        val big = Random(2).nextBytes(20_000_000)
        store.gate = CountDownLatch(1)
        val sending = start(System.getenv("FLING_BIN"), "send", file("big.bin", big), file("last.pdf", byteArrayOf(7)))
        waitUntil("it is on its way") { Receiving.file != null }
        Receiving.leaveApp(app)
        assertTrue(Receiving.isHeldFor(Receiving.Reason.FINISHING))
        store.gate.countDown()
        waitUntil("both arrived") { store.rows.size == 2 && !Receiving.isHeldFor(Receiving.Reason.FINISHING) }
        assertArrayEquals(big, store.file(android.net.Uri.parse("content://media/x/1")).readBytes())
        assertTrue(!Receiving.isConnected)
        sending.waitFor(5, TimeUnit.SECONDS)
    }
}
