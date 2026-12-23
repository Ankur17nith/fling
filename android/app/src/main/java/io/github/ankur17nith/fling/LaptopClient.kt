package io.github.ankur17nith.fling

import android.net.Uri
import org.json.JSONException
import org.json.JSONObject
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class RejectedException : IOException("not paired")
class NotSavedException(cause: Throwable? = null) : IOException("could not save", cause)
class UnknownRequestException : IOException("the laptop does not know this")
class UnreadableException(cause: Throwable) : IOException(cause)

/** A file, or a text, that the laptop wants to give to this phone. */
data class LaptopFile(val id: String, val name: String, val text: String?)

/** Talks to the laptop over TLS, trusting only the certificate from the QR code. */
class LaptopClient(val laptop: Laptop) {

    @Volatile private var waiting: HttpsURLConnection? = null

    private val sockets = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(PinnedTrust(laptop.fingerprint)), null)
    }.socketFactory

    /** Returns an address that answers as our laptop, or null. */
    fun findHost(): String? {
        laptop.hosts.firstOrNull(::isOurLaptop)?.let { return it }
        return discover().firstOrNull(::isOurLaptop)
    }

    private fun isOurLaptop(host: String): Boolean = try {
        val c = open(host, "/v1/ping")
        c.readTimeout = 3000
        try {
            when (c.responseCode) {
                200 -> true
                401 -> throw RejectedException()
                else -> false
            }
        } finally {
            c.disconnect()
        }
    } catch (e: RejectedException) {
        throw e
    } catch (_: IOException) {
        false
    }

    fun send(host: String, name: String, input: InputStream, onBytes: (Long) -> Unit) {
        val c = open(host, "/v1/files")
        var finished = false
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.readTimeout = 60_000
            c.setChunkedStreamingMode(BUFFER)
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.setRequestProperty("X-File-Name", Uri.encode(name))
            // On failure the stream must stay unclosed: closing it would mark
            // the upload complete, and the laptop would keep half a file.
            val out = c.outputStream
            val buffer = ByteArray(BUFFER)
            var total = 0L
            while (true) {
                val n = try {
                    input.read(buffer)
                } catch (e: Exception) {
                    throw UnreadableException(e)
                }
                if (n < 0) break
                out.write(buffer, 0, n)
                total += n
                onBytes(total)
            }
            out.close()
            when (c.responseCode) {
                201 -> c.inputStream.use { it.readBytes() }
                401 -> throw RejectedException()
                else -> throw NotSavedException()
            }
            finished = true
        } finally {
            if (!finished) c.disconnect()
        }
    }

    /** Shows a text on the laptop. An older Fling there gets it as a file. */
    fun sendText(host: String, text: String) {
        val known = Texts.fits(text) && try {
            post(host, "/v1/text", JSONObject().put("text", text).toString())
            true
        } catch (_: UnknownRequestException) {
            false
        }
        if (!known) send(host, "Shared text.txt", text.byteInputStream()) {}
    }

    /** Sends our to-do list and returns the laptop's merged one, both as JSON. */
    fun swapTodos(host: String, json: String): String = post(host, "/v1/todos", json)

    /** Sends every notification that is on this phone now, as JSON. */
    fun sendNotifications(host: String, json: String) {
        post(host, "/v1/notifications", json)
    }

    /** Returns what the laptop has for this phone. It answers after a minute when there is nothing. */
    fun waitForFiles(host: String, phone: String): List<LaptopFile> {
        val c = open(host, "/v1/outbox?wait=1&phone=" + Uri.encode(phone))
        // A little longer than the laptop takes to answer.
        c.readTimeout = 75_000
        waiting = c
        try {
            val body = when (c.responseCode) {
                200 -> c.inputStream.use { it.readBytes().decodeToString() }
                401 -> throw RejectedException()
                // An older Fling on the laptop cannot send files.
                else -> throw IOException("cannot send files")
            }
            val files = JSONObject(body).getJSONArray("files")
            return List(files.length()) { files.getJSONObject(it).run { LaptopFile(getString("id"), getString("name"), optString("text").ifEmpty { null }) } }
        } catch (e: JSONException) {
            throw IOException(e)
        } finally {
            waiting = null
            c.disconnect()
        }
    }

    /** Makes [waitForFiles] fail at once. */
    fun stopWaiting() {
        waiting?.disconnect()
    }

    /** Fetches a file, or returns null when the laptop no longer offers it. */
    fun <T> fetch(host: String, phone: String, id: String, save: (InputStream) -> T): T? {
        val c = open(host, "/v1/outbox/" + Uri.encode(id) + "?phone=" + Uri.encode(phone))
        c.readTimeout = 60_000
        // Compression would hide how long the file is, and so a broken transfer.
        c.setRequestProperty("Accept-Encoding", "identity")
        try {
            return when (c.responseCode) {
                200 -> c.inputStream.use { save(WholeStream(it, c.getHeaderField("Content-Length")?.toLongOrNull())) }
                401 -> throw RejectedException()
                404 -> null
                else -> throw IOException("no file")
            }
        } finally {
            c.disconnect()
        }
    }

    /** Tells the laptop whether the file is safe on this phone. */
    fun confirm(host: String, id: String, saved: Boolean) {
        post(host, "/v1/outbox/" + Uri.encode(id), JSONObject().put("saved", saved).toString())
    }

    private fun post(host: String, path: String, json: String): String {
        val c = open(host, path)
        try {
            val body = json.encodeToByteArray()
            c.requestMethod = "POST"
            c.doOutput = true
            c.readTimeout = 10_000
            c.setFixedLengthStreamingMode(body.size)
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body) }
            return when (c.responseCode) {
                200 -> c.inputStream.use { it.readBytes().decodeToString() }
                401 -> throw RejectedException()
                404 -> throw UnknownRequestException()
                else -> throw NotSavedException()
            }
        } finally {
            c.disconnect()
        }
    }

    private fun open(host: String, path: String): HttpsURLConnection {
        val c = URL("https", host, laptop.port, path).openConnection(Proxy.NO_PROXY) as HttpsURLConnection
        c.sslSocketFactory = sockets
        // The pinned certificate already proves who this is; its address changes.
        c.setHostnameVerifier { _, _ -> true }
        c.connectTimeout = 2500
        c.instanceFollowRedirects = false
        c.useCaches = false
        c.setRequestProperty("Authorization", "Bearer ${laptop.token}")
        return c
    }

    /** Asks the local network where the laptop is now. */
    private fun discover(): List<String> {
        val found = LinkedHashSet<String>()
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 500
                val question = "FLING? ${laptop.id}".toByteArray()
                val answer = "FLING! ${laptop.id} "
                repeat(3) {
                    for (address in broadcastAddresses()) {
                        try {
                            socket.send(DatagramPacket(question, question.size, address, laptop.port))
                        } catch (_: IOException) {
                            // This network does not allow it; try the others.
                        }
                    }
                    try {
                        while (true) {
                            val p = DatagramPacket(ByteArray(256), 256)
                            socket.receive(p)
                            if (String(p.data, 0, p.length).startsWith(answer)) {
                                p.address.hostAddress?.let(found::add)
                            }
                            if (found.size >= 8) return found.toList()
                        }
                    } catch (_: SocketTimeoutException) {
                    }
                    if (found.isNotEmpty()) return found.toList()
                }
            }
        } catch (_: IOException) {
        }
        return found.toList()
    }

    companion object {
        private const val BUFFER = 64 * 1024

        /** Whether the phone is on a Wi-Fi or hotspot, and not only on mobile data. */
        fun onLocalNetwork() = broadcastAddresses().isNotEmpty()

        // Mobile data links have no broadcast address.
        private fun broadcastAddresses(): List<InetAddress> =
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses }
                .mapNotNull { it.broadcast }
    }
}

/** Fails when the connection ends before the whole file is here. */
private class WholeStream(input: InputStream, private val length: Long?) : FilterInputStream(input) {
    private var total = 0L

    override fun read(): Int = super.read().also { if (it >= 0) total++ else check() }

    override fun read(b: ByteArray, off: Int, len: Int): Int =
        super.read(b, off, len).also { if (it >= 0) total += it else check() }

    private fun check() {
        if (length != null && total != length) throw EOFException()
    }
}

private class PinnedTrust(private val fingerprint: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val actual = MessageDigest.getInstance("SHA-256").digest(chain[0].encoded)
            .joinToString("") { "%02x".format(it) }
        if (actual != fingerprint) throw CertificateException("not the paired laptop")
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
        throw CertificateException("not supported")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
