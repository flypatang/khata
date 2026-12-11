package io.github.flypatang.khata.core.backup

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okio.Buffer
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import javax.xml.XMLConstants

/**
 * [baseUrl] is the folder that holds the backups; a trailing slash is added if missing.
 * The address must pass [WebDavUrlPolicy]; otherwise the constructor throws [BackupTargetException].
 * Sends HTTP Basic credentials preemptively. Redirects are never followed, so credentials are
 * never sent to a second host or after an https -> http downgrade. A 3xx is an error.
 */
class WebDavTarget(
    client: OkHttpClient,
    baseUrl: String,
    username: String,
    password: String,
    allowInsecureLan: Boolean = false,
) : BackupTarget {

    init {
        WebDavUrlPolicy.validate(baseUrl, allowInsecureLan)?.let { throw BackupTargetException(it) }
    }

    private val http: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val folder: HttpUrl =
        (if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/").toHttpUrl()

    private val authorization: String = Credentials.basic(username, password, Charsets.UTF_8)

    override fun prepare() {
        val code = exchange("PROPFIND", folder, PROPFIND_BODY, mapOf("Depth" to "0")) { it.code }
        if (code.isOk()) return
        if (code != 404) throw failure("PROPFIND", code)

        for (collection in collectionPrefixes()) {
            val mkcol = exchange("MKCOL", collection, null, emptyMap()) { it.code }
            if (!mkcol.isOk() && mkcol != 405) throw failure("MKCOL", mkcol)
        }
    }

    override fun list(): List<String> {
        val xml = exchange("PROPFIND", folder, PROPFIND_BODY, mapOf("Depth" to "1")) { response ->
            if (!response.isSuccessful) throw failure("PROPFIND", response.code)
            readCapped(response.body, MAX_LISTING_BYTES, "file listing").toString(Charsets.UTF_8)
        }
        return parseListing(xml)
    }

    override fun upload(name: String, bytes: ByteArray) {
        val finalUrl = fileUrl(name)
        val partUrl = fileUrl("$name.part")
        val body = bytes.toRequestBody(OCTET_STREAM)

        put(partUrl, body)
        val moved = try {
            exchange(
                "MOVE", partUrl, null,
                mapOf("Destination" to finalUrl.toString(), "Overwrite" to "T"),
            ) { it.code }
        } catch (e: BackupTargetException) {
            deleteQuietly(partUrl)
            throw e
        }
        when (moved) {
            201, 204 -> Unit
            405, 501 -> {
                // The server has no MOVE: write the final name directly, then drop the partial copy.
                put(finalUrl, body)
                deleteQuietly(partUrl)
            }
            else -> {
                deleteQuietly(partUrl)
                throw failure("MOVE", moved)
            }
        }
    }

    override fun download(name: String): ByteArray {
        return exchange("GET", fileUrl(name), null, emptyMap()) { response ->
            if (!response.isSuccessful) throw failure("GET", response.code)
            readCapped(response.body, BackupCodec.MAX_BACKUP_BYTES, "backup")
        }
    }

    override fun delete(name: String) = deleteUrl(fileUrl(name))

    /**
     * PROPFIND Depth 0 on the file for getcontentlength. Null when the server does not say
     * (non-207 status, no or unreadable length). IO failures throw [BackupTargetException].
     */
    override fun sizeOf(name: String): Long? {
        val xml = exchange("PROPFIND", fileUrl(name), PROPFIND_SIZE_BODY, mapOf("Depth" to "0")) { response ->
            if (response.code != 207) null
            else readCapped(response.body, MAX_LISTING_BYTES, "file listing").toString(Charsets.UTF_8)
        } ?: return null
        val document = try {
            parseXml(xml)
        } catch (e: BackupTargetException) {
            return null
        }
        val lengths = document.getElementsByTagNameNS(DAV_NS, "getcontentlength")
        for (i in 0 until lengths.length) {
            val value = lengths.item(i).textContent?.trim()?.toLongOrNull()
            if (value != null && value >= 0) return value
        }
        return null
    }

    private fun deleteUrl(url: HttpUrl) {
        val code = exchange("DELETE", url, null, emptyMap()) { it.code }
        if (!code.isOk() && code != 404) throw failure("DELETE", code)
    }

    /** Best-effort cleanup: errors are ignored. */
    private fun deleteQuietly(url: HttpUrl) {
        try {
            deleteUrl(url)
        } catch (e: BackupTargetException) {
            // A leftover .part file is harmless.
        }
    }

    private fun put(url: HttpUrl, body: RequestBody) {
        val code = exchange("PUT", url, body, emptyMap()) { it.code }
        if (!code.isOk()) throw failure("PUT", code)
    }

    private fun fileUrl(name: String): HttpUrl {
        if (name.isEmpty() || name == "." || name == ".." || name.contains('/') || name.contains('\\')) {
            throw BackupTargetException("Refusing a file name that is not a single plain name")
        }
        return folder.newBuilder().addPathSegment(name).build()
    }

    /** Every collection from the server root down to the folder itself, for MKCOL. */
    private fun collectionPrefixes(): List<HttpUrl> {
        val segments = folder.encodedPathSegments.filter { it.isNotEmpty() }
        return segments.indices.map { i ->
            val path = "/" + segments.take(i + 1).joinToString("/") + "/"
            folder.newBuilder().encodedPath(path).query(null).build()
        }
    }

    /** Runs one request with the Basic credentials and always closes the response. */
    private inline fun <T> exchange(
        method: String,
        url: HttpUrl,
        body: RequestBody?,
        headers: Map<String, String>,
        block: (okhttp3.Response) -> T,
    ): T {
        val request = Request.Builder()
            .url(url)
            .method(method, body)
            .header("Authorization", authorization)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        try {
            return http.newCall(request).execute().use(block)
        } catch (e: IOException) {
            throw BackupTargetException("$method failed: could not reach the WebDAV server", e)
        }
    }

    /** Reads the whole body, failing as soon as it is larger than [cap] bytes. */
    private fun readCapped(body: ResponseBody, cap: Long, what: String): ByteArray {
        val message = "The server sent a $what that is too large"
        if (body.contentLength() > cap) throw BackupTargetException(message)
        val source = body.source()
        val buffer = Buffer()
        while (true) {
            val read = source.read(buffer, READ_CHUNK_BYTES)
            if (read == -1L) break
            if (buffer.size > cap) throw BackupTargetException(message)
        }
        return buffer.readByteArray()
    }

    private fun Int.isOk(): Boolean = this in 200..299

    private fun failure(method: String, code: Int): BackupTargetException = when (code) {
        401, 403 -> BackupTargetException(
            "Sign-in was refused (HTTP $code) by the WebDAV server. Check the user name and password.",
        )
        else -> BackupTargetException("$method failed (HTTP $code)")
    }

    /**
     * The names of the plain files directly inside the folder in a PROPFIND multistatus.
     * Collections, the folder itself, entries in subfolders and anything outside the folder are
     * skipped.
     */
    private fun parseListing(xml: String): List<String> {
        val document = parseXml(xml)
        val folderDepth = segmentsOf(folder).size
        val names = mutableListOf<String>()
        val responses = document.getElementsByTagNameNS(DAV_NS, "response")
        for (i in 0 until responses.length) {
            val response = responses.item(i) as Element
            val href = response.getElementsByTagNameNS(DAV_NS, "href").item(0)?.textContent?.trim()
                ?: continue
            if (response.getElementsByTagNameNS(DAV_NS, "collection").length > 0) continue
            val resolved = folder.resolve(href) ?: continue
            if (resolved.scheme != folder.scheme || resolved.host != folder.host || resolved.port != folder.port) continue
            if (!resolved.encodedPath.startsWith(folder.encodedPath)) continue
            if (resolved.encodedPath.endsWith("/")) continue
            val segments = segmentsOf(resolved)
            if (segments.size != folderDepth + 1) continue // only direct children of the folder
            val name = segments.last()
            if (name.isEmpty() || name == "." || name == ".." || name.contains('/') || name.contains('\\')) continue
            names += name
        }
        return names
    }

    /** Parses a WebDAV reply with the hardened parser. Refuses any document that declares a DTD. */
    private fun parseXml(xml: String): Document {
        if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains("<!ENTITY", ignoreCase = true)) {
            throw BackupTargetException("The WebDAV server's reply contains a DTD, which is refused")
        }
        return try {
            secureDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (e: ParserConfigurationException) {
            throw BackupTargetException("Could not read the WebDAV server's reply", e)
        } catch (e: SAXException) {
            throw BackupTargetException("Could not read the WebDAV server's reply", e)
        } catch (e: IOException) {
            throw BackupTargetException("Could not read the WebDAV server's reply", e)
        }
    }

    private fun secureDocumentBuilder(): DocumentBuilder {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        // Android's DocumentBuilderFactory throws UnsupportedOperationException from the XInclude
        // setter. The DOCTYPE pre-check in parseXml is the guard that never depends on the parser.
        try {
            factory.isXIncludeAware = false
        } catch (e: UnsupportedOperationException) {
            // XInclude is not implemented by this parser, so it is already off.
        }
        try {
            factory.isExpandEntityReferences = false
        } catch (e: UnsupportedOperationException) {
            // Not configurable on this parser.
        }
        // Android's parser does not know every feature, so each one is best effort.
        val features = listOf(
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
            "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
        )
        for ((feature, value) in features) {
            try {
                factory.setFeature(feature, value)
            } catch (e: ParserConfigurationException) {
                // Feature not supported by this parser.
            } catch (e: IllegalArgumentException) {
                // Feature not supported by this parser.
            } catch (e: UnsupportedOperationException) {
                // Feature not supported by this parser.
            }
        }
        for (attribute in listOf(XMLConstants.ACCESS_EXTERNAL_DTD, XMLConstants.ACCESS_EXTERNAL_SCHEMA)) {
            try {
                factory.setAttribute(attribute, "")
            } catch (e: IllegalArgumentException) {
                // Attribute not supported by this parser.
            } catch (e: UnsupportedOperationException) {
                // Attribute not supported by this parser.
            }
        }
        val builder = factory.newDocumentBuilder()
        builder.setErrorHandler(object : ErrorHandler {
            override fun warning(exception: SAXParseException) = Unit
            override fun error(exception: SAXParseException) = throw exception
            override fun fatalError(exception: SAXParseException) = throw exception
        })
        return builder
    }

    /** Path segments without the empty segment a trailing slash leaves behind. */
    private fun segmentsOf(url: HttpUrl): List<String> = url.pathSegments.dropLastWhile { it.isEmpty() }

    private companion object {
        const val DAV_NS = "DAV:"
        const val MAX_LISTING_BYTES = 4L * 1024 * 1024
        const val READ_CHUNK_BYTES = 8192L
        val OCTET_STREAM = "application/octet-stream".toMediaType()
        val PROPFIND_BODY: RequestBody = propfindBody("<d:resourcetype/>")
        val PROPFIND_SIZE_BODY: RequestBody = propfindBody("<d:getcontentlength/>")

        fun propfindBody(prop: String): RequestBody = (
            """<?xml version="1.0" encoding="utf-8"?>""" +
                """<d:propfind xmlns:d="DAV:"><d:prop>$prop</d:prop></d:propfind>"""
            ).toRequestBody("application/xml; charset=utf-8".toMediaType())
    }
}
