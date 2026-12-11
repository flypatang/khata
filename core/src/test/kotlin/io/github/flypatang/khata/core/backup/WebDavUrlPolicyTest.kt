package io.github.flypatang.khata.core.backup

import org.junit.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WebDavUrlPolicyTest {
    private fun ok(url: String, allowInsecureLan: Boolean = false) =
        assertNull(WebDavUrlPolicy.validate(url, allowInsecureLan), "expected $url to be accepted")

    private fun refused(url: String, allowInsecureLan: Boolean = false) =
        assertNotNull(WebDavUrlPolicy.validate(url, allowInsecureLan), "expected $url to be refused")

    @Test
    fun httpsIsAlwaysAccepted() {
        ok("https://dav.mailbox.org/servlet/webdav.infostore/")
        ok("https://dav.mailbox.org/servlet/webdav.infostore/", allowInsecureLan = true)
        ok("https://192.168.1.5:8443/dav/")
        ok("HTTPS://example.com/")
    }

    @Test
    fun httpIsRefusedByDefault() {
        refused("http://192.168.1.5/dav/")
        refused("http://localhost/dav/")
        refused("http://example.com/dav/")
    }

    @Test
    fun httpIsAcceptedOnPrivateLanWhenAllowed() {
        for (host in listOf("192.168.1.5", "10.0.0.1", "172.16.0.1", "172.31.255.255", "127.0.0.1", "localhost")) {
            ok("http://$host/dav/", allowInsecureLan = true)
        }
        ok("http://192.168.1.5:8080/dav/", allowInsecureLan = true)
    }

    @Test
    fun httpIsRefusedForPublicOrLookalikeHostsEvenWhenAllowed() {
        for (url in listOf(
            "http://172.32.0.1/dav/",
            "http://8.8.8.8/dav/",
            "http://example.com/dav/",
            "http://192.168.1.5.evil.com/dav/",
            "http://172.15.0.1/dav/",
            "http://192.169.0.1/dav/",
            "http://256.1.1.1/dav/",
        )) {
            refused(url, allowInsecureLan = true)
        }
    }

    @Test
    fun octetsWithLeadingZerosAreNotPrivateLan() {
        for (host in listOf("010.1.2.3", "172.016.0.1", "192.168.01.5", "127.00.0.1", "10.0.0.01")) {
            refused("http://$host/dav/", allowInsecureLan = true)
        }
        ok("http://10.0.0.0/dav/", allowInsecureLan = true)
        ok("http://192.168.0.5/dav/", allowInsecureLan = true)
    }

    @Test
    fun otherSchemesAreRefused() {
        refused("ftp://192.168.1.5/dav/", allowInsecureLan = true)
        refused("ftp://example.com/dav/")
        refused("file:///etc/passwd")
        refused("javascript:alert(1)")
    }

    @Test
    fun embeddedCredentialsAreRefused() {
        refused("https://user:pw@host/")
        refused("https://user@dav.example.com/")
        refused("http://user:pw@192.168.1.5/", allowInsecureLan = true)
    }

    @Test
    fun missingHostIsRefused() {
        refused("https:///dav/")
        refused("https://")
    }

    @Test
    fun garbageIsRefused() {
        refused("garbage")
        refused("")
        refused("not a url at all")
        refused("https://exa mple.com/")
        refused("   ")
    }
}
