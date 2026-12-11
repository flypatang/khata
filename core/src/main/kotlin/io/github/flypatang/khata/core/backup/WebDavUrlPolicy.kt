package io.github.flypatang.khata.core.backup

import java.net.URI
import java.net.URISyntaxException

object WebDavUrlPolicy {
    private val IPV4 = Regex("([0-9]{1,3})\\.([0-9]{1,3})\\.([0-9]{1,3})\\.([0-9]{1,3})")

    /**
     * null when the URL is acceptable, otherwise a message for the user. https is always fine.
     * http is accepted only when [allowInsecureLan] and the host is "localhost" or an IPv4
     * literal in 10/8, 172.16/12, 192.168/16 or 127/8. Anything else (other schemes, no host,
     * embedded user:password@) is refused.
     */
    fun validate(url: String, allowInsecureLan: Boolean): String? {
        val uri = try {
            URI(url.trim())
        } catch (e: URISyntaxException) {
            return "That is not a valid URL"
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            return "The WebDAV address must start with https://"
        }
        if (uri.rawAuthority == null || uri.host.isNullOrEmpty()) {
            return "The WebDAV address needs a host name"
        }
        if (uri.rawUserInfo != null) {
            return "Remove the user name and password from the address; enter them in the fields below"
        }
        if (scheme == "https") return null

        if (!allowInsecureLan) {
            return "Plain http is refused. Use https, or allow http for your own network in the settings"
        }
        val host = uri.host.lowercase()
        return if (isPrivateLanHost(host)) {
            null
        } else {
            "Plain http is only allowed for localhost and private network addresses (10.x, 172.16-31.x, 192.168.x, 127.x)"
        }
    }

    private fun isPrivateLanHost(host: String): Boolean {
        if (host == "localhost") return true
        val match = IPV4.matchEntire(host) ?: return false
        val o = match.groupValues.drop(1).map { it.toIntOrNull() ?: return false }
        if (o.any { it > 255 }) return false
        // A leading zero makes libc read the octet as octal (010 is 8), so 010.1.2.3 is not 10.1.2.3.
        if (match.groupValues.drop(1).any { it.length > 1 && it.startsWith("0") }) return false
        return o[0] == 10 ||
            o[0] == 127 ||
            (o[0] == 172 && o[1] in 16..31) ||
            (o[0] == 192 && o[1] == 168)
    }
}
