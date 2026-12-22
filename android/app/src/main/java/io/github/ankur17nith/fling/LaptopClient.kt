package io.github.ankur17nith.fling

import android.net.Uri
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
class NotSavedException : IOException("laptop could not save")
class UnreadableException(cause: Throwable) : IOException(cause)

/** Talks to the laptop over TLS, trusting only the certificate from the QR code. */
class LaptopClient(private val laptop: Laptop) {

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

    /** Sends our to-do list and returns the laptop's merged one, both as JSON. */
    fun swapTodos(host: String, json: String): String = post(host, "/v1/todos", json)

    /** Sends every notification that is on this phone now, as JSON. */
    fun sendNotifications(host: String, json: String) {
        post(host, "/v1/notifications", json)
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
