package io.github.ankur17nith.fling

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.util.Log
import java.io.IOException
import java.util.Collections
import kotlin.concurrent.thread

/** The connection of [Receiving], on its own thread. */
class LaptopLink(
    private val context: Context,
    private val onFile: (name: String?) -> Unit,
    private val onArrived: (Laptop, files: List<Uri>, names: List<String>, failed: Int) -> Unit,
    private val onText: (Laptop, text: String) -> Boolean,
    private val onRejected: () -> Unit,
    private val onConnected: (Boolean) -> Unit = {},
) {
    private val lock = Object()
    private var worker: Thread? = null
    private var again = false
    @Volatile private var client: LaptopClient? = null
    @Volatile private var stopped = false

    private val awake = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fling:receive").apply { setReferenceCounted(false) }

    fun start() {
        if (worker == null) worker = thread(name = "laptop-link", isDaemon = true) { run() } else retry()
    }

    fun stop() {
        stopped = true
        retry()
    }

    /** Connects afresh, for example because the network changed. */
    fun retry() {
        synchronized(lock) {
            again = true
            lock.notifyAll()
        }
        // Closing a connection may use the network, which Android forbids here.
        client?.let { thread { it.stopWaiting() } }
    }

    private fun run() {
        var host: String? = null
        var pause = FIRST_PAUSE_MS
        while (!stopped) {
            synchronized(lock) { again = false }
            val laptop = Laptop.load(context) ?: return
            try {
                if (!LaptopClient.onLocalNetwork()) throw IOException("no local network")
                val c = client?.takeIf { it.laptop == laptop } ?: LaptopClient(laptop).also { client = it; host = null }
                val address = host ?: c.findHost() ?: throw IOException("laptop not found")
                host = address
                onConnected(true)
                val files = c.waitForFiles(address, PhoneNotifications.phoneId(context))
                pause = FIRST_PAUSE_MS
                if (files.isNotEmpty()) receive(c, address, laptop, files)
            } catch (_: RejectedException) {
                // The pairing was reset. Pairing again starts this again.
                onRejected()
                return
            } catch (_: IOException) {
                host = null
                onConnected(false)
                rest(pause)
                pause = (pause * 2).coerceAtMost(LONGEST_PAUSE_MS)
            }
        }
    }

    private fun rest(ms: Long) = synchronized(lock) { if (!again && !stopped) lock.wait(ms) }

    private fun receive(client: LaptopClient, host: String, laptop: Laptop, files: List<LaptopFile>) {
        val phone = PhoneNotifications.phoneId(context)
        val uris = ArrayList<Uri>()
        val names = ArrayList<String>()
        var failed = 0
        try {
            for (file in files) {
                if (stopped) break
                awake.acquire(AWAKE_MS)
                if (file.id !in saved && file.text != null) {
                    if (onText(laptop, file.text)) saved += file.id
                } else if (file.id !in saved) {
                    onFile(file.name)
                    try {
                        val uri = client.fetch(host, phone, file.id) { Received.save(context, file.name, it) } ?: continue
                        uris += uri
                        names += file.name
                        saved += file.id
                    } catch (e: NotSavedException) {
                        Log.w("Fling", "could not save a file", e)
                        failed++
                    }
                }
                client.confirm(host, file.id, file.id in saved)
            }
        } finally {
            if (uris.isNotEmpty() || failed > 0) onArrived(laptop, uris, names, failed)
            onFile(null)
            if (awake.isHeld) awake.release()
        }
    }

    private companion object {
        // Files that are saved, in case the laptop did not hear about it. Kept
        // for the next connection too.
        val saved: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())
        const val FIRST_PAUSE_MS = 5_000L
        const val LONGEST_PAUSE_MS = 60_000L
        const val AWAKE_MS = 30L * 60 * 1000
    }
}
