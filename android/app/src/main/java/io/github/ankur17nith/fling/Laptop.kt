package io.github.ankur17nith.fling

import android.content.Context
import android.net.Uri
import androidx.core.content.edit

/** The paired laptop, as described by its QR code. */
data class Laptop(
    val name: String,
    val hosts: List<String>,
    val port: Int,
    val id: String,
    val fingerprint: String,
    val token: String,
) {
    fun toLink(): String = Uri.Builder().scheme("fling").authority("pair")
        .appendQueryParameter("n", name)
        .appendQueryParameter("h", hosts.joinToString(","))
        .appendQueryParameter("p", port.toString())
        .appendQueryParameter("i", id)
        .appendQueryParameter("f", fingerprint)
        .appendQueryParameter("t", token)
        .build().toString()

    companion object {
        private val HEX = Regex("[0-9a-f]+")
        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

        fun fromLink(link: String?): Laptop? {
            val uri = Uri.parse(link?.trim().orEmpty())
            if (uri.scheme != "fling" || uri.host != "pair") return null
            fun q(key: String) = uri.getQueryParameter(key).orEmpty()
            val laptop = Laptop(
                name = q("n").take(64).ifBlank { "laptop" },
                hosts = q("h").split(",").filter(IPV4::matches),
                port = q("p").toIntOrNull() ?: return null,
                id = q("i"),
                fingerprint = q("f"),
                token = q("t"),
            )
            return laptop.takeIf {
                it.hosts.isNotEmpty() && it.port in 1..65535 && it.id.matches(HEX) &&
                    it.fingerprint.length == 64 && it.fingerprint.matches(HEX) &&
                    it.token.length == 64 && it.token.matches(HEX)
            }
        }

        private fun prefs(context: Context) = context.getSharedPreferences("laptop", Context.MODE_PRIVATE)

        fun load(context: Context): Laptop? = fromLink(prefs(context).getString("link", null))

        fun save(context: Context, laptop: Laptop) = prefs(context).edit { putString("link", laptop.toLink()) }
    }
}
