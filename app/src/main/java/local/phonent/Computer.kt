package local.phonent

import android.net.Uri

class Offer(val address: String, val key: String, val model: String)

object Computer {
    const val warning = "Messages you send go to that computer over your home network, without encryption. Only connect to a computer you trust."
    const val unavailable = "The computer can't be reached. Check that both are on the same network, sharing is on, and the computer's firewall lets Phonent in."
    /** Set only by the debug build, whose test link arrives on this phone's own address. */
    internal var tunnel = false
    private val endpoint = Regex("""http://([0-9]{1,3}(?:\.[0-9]{1,3}){3}):([0-9]{1,5})/v1""")

    fun accepts(address: String): Boolean {
        if (tunnel && address == "http://localhost:8765/v1") return true
        val (host, port) = endpoint.matchEntire(address)?.destructured ?: return false
        val ip = host.split('.').map { it.toInt() }
        if (port.toInt() !in 1..65535 || ip.any { it > 255 } || ip.joinToString(".") != host) return false
        return ip[0] == 10 || ip[0] == 172 && ip[1] in 16..31 || ip[0] == 192 && ip[1] == 168
    }

    fun read(uri: Uri): Offer? {
        if (uri.scheme != "phonent" || uri.encodedAuthority != "connect" || uri.encodedPath != "" || uri.fragment != null) return null
        val fields = uri.encodedQuery?.split('&', limit = 4) ?: return null
        if (fields.size != 3 || fields.map { it.substringBefore('=') }.toSet() != setOf("address", "key", "model")) return null
        val address = uri.getQueryParameter("address") ?: return null
        val key = uri.getQueryParameter("key") ?: return null
        val model = uri.getQueryParameter("model") ?: return null
        if (!accepts(address) || !key.matches(Regex("[a-zA-Z0-9_-]{16,128}"))) return null
        if (model.isBlank() || !model.matches(Regex("[\\p{L}\\p{M}\\p{N}\\p{P}\\p{S}\\p{Zs}]{1,200}")) || '\uFFFD' in model) return null
        return Offer(address, key, model)
    }
}
