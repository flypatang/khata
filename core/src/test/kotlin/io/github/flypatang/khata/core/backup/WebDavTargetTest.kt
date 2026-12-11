package io.github.flypatang.khata.core.backup

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Credentials
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebDavTargetTest {
    private lateinit var server: MockWebServer
    private val user = "alice"
    private val password = "s3cret-PW-xyzzy"
    private val client = OkHttpClient()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun target(path: String = "/backups/") =
        WebDavTarget(client, server.url(path).toString(), user, password, allowInsecureLan = true)

    private fun reply(code: Int, body: String = "") =
        MockResponse.Builder().code(code).body(body).build()

    private fun take(): RecordedRequest = server.takeRequest()

    private fun multistatus(absoluteBase: String) = """<?xml version="1.0" encoding="utf-8"?>
<D:multistatus xmlns:D="DAV:">
 <D:response>
  <D:href>/backups/</D:href>
  <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
   <D:status>HTTP/1.1 200 OK</D:status></D:propstat>
 </D:response>
 <D:response>
  <D:href>/backups/khata-20261201-000000.khata</D:href>
  <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>812</D:getcontentlength></D:prop>
   <D:status>HTTP/1.1 200 OK</D:status></D:propstat>
 </D:response>
 <D:response>
  <D:href>$absoluteBase/khata-20261202-000000.khata</D:href>
  <D:propstat><D:prop><D:resourcetype/></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>
 </D:response>
 <D:response>
  <D:href>/backups/khata%20with%20space.txt</D:href>
  <D:propstat><D:prop><D:resourcetype/></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>
 </D:response>
 <D:response>
  <D:href>/backups/caf%C3%A9%20menu.khata</D:href>
  <D:propstat><D:prop><D:resourcetype/></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>
 </D:response>
 <D:response>
  <D:href>/backups/sub%20folder/</D:href>
  <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
   <D:status>HTTP/1.1 200 OK</D:status></D:propstat>
 </D:response>
</D:multistatus>"""

    @Test
    fun listParsesARealisticMultistatus() {
        val base = server.url("/backups/").toString().trimEnd('/')
        server.enqueue(reply(207, multistatus(base)))

        val names = target().list()

        assertEquals(
            listOf(
                "khata-20261201-000000.khata",
                "khata-20261202-000000.khata",
                "khata with space.txt",
                "café menu.khata",
            ),
            names,
        )
        val request = take()
        assertEquals("PROPFIND", request.method)
        assertEquals("1", request.headers["Depth"])
        assertTrue(request.body!!.utf8().contains("resourcetype"))
    }

    @Test
    fun listRefusesDoctypeAndEntities() {
        val xxe = """<?xml version="1.0"?>
<!DOCTYPE d [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
<D:multistatus xmlns:D="DAV:"><D:response><D:href>&xxe;</D:href></D:response></D:multistatus>"""
        server.enqueue(reply(207, xxe))
        assertFailsWith<BackupTargetException> { target().list() }

        val blindXxe = """<?xml version="1.0"?>
<D:multistatus xmlns:D="DAV:"><D:response><D:href>/backups/a.khata</D:href></D:response></D:multistatus>
<!DOCTYPE x [<!ENTITY y "z">]>"""
        server.enqueue(reply(207, blindXxe))
        assertFailsWith<BackupTargetException> { target().list() }
    }

    @Test
    fun listRefusesMalformedXml() {
        server.enqueue(reply(207, "<D:multistatus xmlns:D=\"DAV:\"><D:response>"))
        assertFailsWith<BackupTargetException> { target().list() }
    }

    @Test
    fun uploadPutsPartFileThenMovesIt() {
        server.enqueue(reply(201))
        server.enqueue(reply(201))
        val bytes = byteArrayOf(1, 2, 3, 4, 5)

        target().upload("khata-20261201-000000.khata", bytes)

        val put = take()
        assertEquals("PUT", put.method)
        assertTrue(put.url.encodedPath.endsWith("/backups/khata-20261201-000000.khata.part"), put.url.toString())
        assertTrue(put.body!!.toByteArray().contentEquals(bytes))
        assertEquals(Credentials.basic(user, password, Charsets.UTF_8), put.headers["Authorization"])

        val move = take()
        assertEquals("MOVE", move.method)
        assertTrue(move.url.encodedPath.endsWith("/backups/khata-20261201-000000.khata.part"))
        assertEquals(
            server.url("/backups/khata-20261201-000000.khata").toString(),
            move.headers["Destination"],
        )
        assertEquals("T", move.headers["Overwrite"])
        assertEquals(Credentials.basic(user, password, Charsets.UTF_8), move.headers["Authorization"])
        assertEquals(2, server.requestCount)
    }

    @Test
    fun moveNotAllowedFallsBackToDirectPutAndDeletesPart() {
        for (code in listOf(405, 501)) {
            server.enqueue(reply(201))          // PUT .part
            server.enqueue(reply(code))         // MOVE refused
            server.enqueue(reply(201))          // PUT final name
            server.enqueue(reply(204))          // DELETE .part

            target().upload("khata-20261201-000000.khata", byteArrayOf(9))

            assertEquals("PUT", take().method)
            assertEquals("MOVE", take().method)
            val put = take()
            assertEquals("PUT", put.method)
            assertTrue(put.url.encodedPath.endsWith("/backups/khata-20261201-000000.khata"), put.url.toString())
            val delete = take()
            assertEquals("DELETE", delete.method)
            assertTrue(delete.url.encodedPath.endsWith("/backups/khata-20261201-000000.khata.part"))
        }
    }

    @Test
    fun prepareWhenFolderExistsSendsOnePropfind() {
        server.enqueue(reply(207, "<D:multistatus xmlns:D=\"DAV:\"/>"))
        target().prepare()
        val request = take()
        assertEquals("PROPFIND", request.method)
        assertEquals("0", request.headers["Depth"])
        assertEquals(1, server.requestCount)
    }

    @Test
    fun prepareCreatesMissingFoldersFromTheRoot() {
        val server2 = MockWebServer()
        server2.start()
        try {
            server2.enqueue(reply(404))  // PROPFIND
            server2.enqueue(reply(201))  // MKCOL /a/
            server2.enqueue(reply(405))  // MKCOL /a/b/ already exists
            WebDavTarget(client, server2.url("/a/b/").toString(), user, password, allowInsecureLan = true).prepare()

            assertEquals("PROPFIND", server2.takeRequest().method)
            val mkcolA = server2.takeRequest()
            assertEquals("MKCOL", mkcolA.method)
            assertEquals("/a/", mkcolA.url.encodedPath)
            val mkcolAB = server2.takeRequest()
            assertEquals("MKCOL", mkcolAB.method)
            assertEquals("/a/b/", mkcolAB.url.encodedPath)
        } finally {
            server2.close()
        }
    }

    @Test
    fun prepareWithUnauthorizedErrorDoesNotLeakPassword() {
        server.enqueue(reply(401))
        val e = assertFailsWith<BackupTargetException> { target().prepare() }
        assertTrue(e.message!!.contains("Sign-in was refused (HTTP 401)"), e.message)
        assertFalse(e.message!!.contains(password))
    }

    @Test
    fun forbiddenIsSignInRefusedToo() {
        server.enqueue(reply(403))
        val e = assertFailsWith<BackupTargetException> { target().list() }
        assertTrue(e.message!!.contains("Sign-in was refused (HTTP 403)"), e.message)
    }

    @Test
    fun deleteOfMissingFileIsNotAnError() {
        server.enqueue(reply(404))
        target().delete("khata-20261201-000000.khata")
        assertEquals("DELETE", take().method)
    }

    @Test
    fun deleteServerErrorIsAnError() {
        server.enqueue(reply(500))
        assertFailsWith<BackupTargetException> { target().delete("khata-20261201-000000.khata") }
    }

    @Test
    fun namesWithSeparatorsOrDotSegmentsAreRefusedWithoutARequest() {
        val t = target()
        for (name in listOf("a/b.khata", "../x.khata", "..", ".", "x\\y.khata", "")) {
            assertFailsWith<BackupTargetException>("upload $name") { t.upload(name, ByteArray(1)) }
            assertFailsWith<BackupTargetException>("download $name") { t.download(name) }
            assertFailsWith<BackupTargetException>("delete $name") { t.delete(name) }
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun downloadReturnsBodyBytes() {
        server.enqueue(reply(200, "payload"))
        assertEquals("payload", target().download("khata-20261201-000000.khata").decodeToString())
        val request = take()
        assertEquals("GET", request.method)
        assertEquals(Credentials.basic(user, password, Charsets.UTF_8), request.headers["Authorization"])
    }

    @Test
    fun authorizationHeaderIsSentOnEveryRequest() {
        server.enqueue(reply(207, "<D:multistatus xmlns:D=\"DAV:\"/>"))
        target().list()
        assertEquals(Credentials.basic(user, password, Charsets.UTF_8), take().headers["Authorization"])
    }

    @Test
    fun redirectIsAnErrorAndIsNotFollowed() {
        server.enqueue(
            MockResponse.Builder().code(302).addHeader("Location", server.url("/elsewhere/").toString()).build(),
        )
        server.enqueue(reply(207, "<D:multistatus xmlns:D=\"DAV:\"/>"))

        assertFailsWith<BackupTargetException> { target().list() }

        assertEquals(1, server.requestCount)
        assertEquals("/backups/", take().url.encodedPath)
    }

    @Test
    fun unreachableServerIsWrappedInBackupTargetException() {
        val closed = MockWebServer()
        closed.start()
        val url = closed.url("/backups/").toString()
        closed.close()
        val e = assertFailsWith<BackupTargetException> {
            WebDavTarget(client, url, user, password, allowInsecureLan = true).list()
        }
        assertFalse(e.message!!.contains(password))
    }

    @Test
    fun plainHttpToAPublicHostIsRefusedAtConstruction() {
        assertFailsWith<BackupTargetException> {
            WebDavTarget(client, "http://example.com/x/", user, password, allowInsecureLan = true)
        }
        assertFailsWith<BackupTargetException> {
            WebDavTarget(client, "http://example.com/x/", user, password)
        }
    }

    @Test
    fun listingLargerThanFourMiBIsRefused() {
        val oversized = "a".repeat(4 * 1024 * 1024 + 1)
        server.enqueue(reply(207, oversized))
        val e = assertFailsWith<BackupTargetException> { target().list() }
        assertTrue(e.message!!.contains("too large"), e.message)
    }

    @Test
    fun listingWithoutDeclaredLengthIsCappedWhileReading() {
        val oversized = "a".repeat(4 * 1024 * 1024 + 1)
        server.enqueue(
            MockResponse.Builder().code(207)
                .addHeader("Transfer-Encoding", "chunked")
                .chunkedBody(oversized, 64 * 1024)
                .build(),
        )
        assertFailsWith<BackupTargetException> { target().list() }
    }

    @Test
    fun listIgnoresEntriesInSubfolders() {
        val base = server.url("/backups/").toString().trimEnd('/')
        server.enqueue(
            reply(
                207,
                """<?xml version="1.0"?>
<D:multistatus xmlns:D="DAV:">
 <D:response><D:href>$base/khata-20261201-000000.khata</D:href>
  <D:propstat><D:prop><D:resourcetype/></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
 <D:response><D:href>/backups/sub/khata-20261202-000000.khata</D:href>
  <D:propstat><D:prop><D:resourcetype/></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
 <D:response><D:href>/backups/sub/deeper/khata-20261203-000000.khata</D:href>
  <D:propstat><D:prop><D:resourcetype/></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
 <D:response><D:href>/backups/khata-20261204-000000.khata/</D:href>
  <D:propstat><D:prop><D:resourcetype/></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>
</D:multistatus>""",
            ),
        )
        assertEquals(listOf("khata-20261201-000000.khata"), target().list())
    }

    @Test
    fun failedMoveDeletesThePartFileAndFails() {
        for (code in listOf(500, 200, 412)) {
            server.enqueue(reply(201))   // PUT .part
            server.enqueue(reply(code))  // MOVE
            server.enqueue(reply(204))   // DELETE .part

            val e = assertFailsWith<BackupTargetException> {
                target().upload("khata-20261201-000000.khata", byteArrayOf(7))
            }
            assertTrue(e.message!!.contains("MOVE failed"), e.message)

            assertEquals("PUT", take().method)
            assertEquals("MOVE", take().method)
            val delete = take()
            assertEquals("DELETE", delete.method)
            assertTrue(delete.url.encodedPath.endsWith("/backups/khata-20261201-000000.khata.part"))
        }
    }

    @Test
    fun sizeOfReadsGetContentLengthWithDepthZero() {
        server.enqueue(
            reply(
                207,
                """<?xml version="1.0"?>
<D:multistatus xmlns:D="DAV:"><D:response><D:href>/backups/khata-20261201-000000.khata</D:href>
<D:propstat><D:prop><D:getcontentlength>812</D:getcontentlength></D:prop>
<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>""",
            ),
        )
        assertEquals(812L, target().sizeOf("khata-20261201-000000.khata"))
        val request = take()
        assertEquals("PROPFIND", request.method)
        assertEquals("0", request.headers["Depth"])
        assertTrue(request.url.encodedPath.endsWith("/backups/khata-20261201-000000.khata"))
        assertTrue(request.body!!.utf8().contains("getcontentlength"))
    }

    @Test
    fun sizeOfIsNullWhenTheServerDoesNotSayOrRefuses() {
        server.enqueue(reply(404))
        assertNull(target().sizeOf("khata-20261201-000000.khata"))
        server.enqueue(reply(405))
        assertNull(target().sizeOf("khata-20261201-000000.khata"))
        server.enqueue(reply(207, "<D:multistatus xmlns:D=\"DAV:\"><D:response/></D:multistatus>"))
        assertNull(target().sizeOf("khata-20261201-000000.khata"))
        server.enqueue(reply(207, "<D:multistatus xmlns:D=\"DAV:\"><D:response"))
        assertNull(target().sizeOf("khata-20261201-000000.khata"))
    }

    @Test
    fun sizeOfNetworkFailureThrows() {
        val closed = MockWebServer()
        closed.start()
        val url = closed.url("/backups/").toString()
        closed.close()
        assertFailsWith<BackupTargetException> {
            WebDavTarget(client, url, user, password, allowInsecureLan = true).sizeOf("khata-20261201-000000.khata")
        }
    }
}
