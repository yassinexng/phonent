package local.phonent

import android.net.Uri
import java.io.IOException

class Offer(val address: String, val key: String, val model: String, val cert: String)

object Computer {
    const val warning = "Your messages are encrypted as they travel to that computer over your home network. Only connect to a computer you trust, because its owner can read them."
    const val unavailable = "The computer can't be reached. Check that both are on the same network, sharing is on, and the computer's firewall lets Phonent in."
    const val changed = "This computer's certificate is not the one you connected to. Scan its code again if you trust it."
    const val replaced = "The code on your computer was replaced. Scan the new one to connect again."
    const val outdated = "This connection is from an older version without encryption. Scan the code on your computer again."
    class ScanAgain(message: String) : IOException(message)

    /** Set only by the debug build, whose test link arrives on this phone's own address. */
    internal var tunnel = false
    private val endpoint = Regex("""https://([0-9]{1,3}(?:\.[0-9]{1,3}){3}):([0-9]{1,5})/v1""")
    internal val fingerprint = Regex("[A-Za-z0-9_-]{43}")

    fun accepts(address: String): Boolean {
        if (tunnel && address == "https://localhost:8765/v1") return true
        val (host, port) = endpoint.matchEntire(address)?.destructured ?: return false
        val ip = host.split('.').map { it.toInt() }
        if (port.toInt() !in 1..65535 || ip.any { it > 255 } || ip.joinToString(".") != host) return false
        return ip[0] == 10 || ip[0] == 172 && ip[1] in 16..31 || ip[0] == 192 && ip[1] == 168
    }

    /** An address from before the link was encrypted. Only the program's own port: other http servers at home may be ones the person added. */
    fun legacy(address: String) = address.startsWith("http://") && address.endsWith(":8765/v1") &&
        (address == "http://localhost:8765/v1" || accepts("https://" + address.removePrefix("http://")))

    private fun link(uri: Uri) = uri.scheme == "phonent" && uri.encodedAuthority == "connect" &&
        uri.encodedPath == "" && uri.fragment == null

    fun legacyLink(uri: Uri) = link(uri) && legacy(uri.getQueryParameter("address").orEmpty())

    fun read(uri: Uri): Offer? {
        if (!link(uri)) return null
        val fields = uri.encodedQuery?.split('&', limit = 5) ?: return null
        if (fields.size != 4 || fields.map { it.substringBefore('=') }.toSet() != setOf("address", "key", "model", "cert")) return null
        val address = uri.getQueryParameter("address") ?: return null
        val key = uri.getQueryParameter("key") ?: return null
        val model = uri.getQueryParameter("model") ?: return null
        val cert = uri.getQueryParameter("cert") ?: return null
        if (!fingerprint.matches(cert)) return null
        if (!accepts(address) || !key.matches(Regex("[a-zA-Z0-9_-]{16,128}"))) return null
        if (model.isBlank() || !model.matches(Regex("[\\p{L}\\p{M}\\p{N}\\p{P}\\p{S}\\p{Zs}]{1,200}")) || '\uFFFD' in model) return null
        return Offer(address, key, model, cert)
    }
}
