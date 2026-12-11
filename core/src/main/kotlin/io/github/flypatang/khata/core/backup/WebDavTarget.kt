package io.github.flypatang.khata.core.backup

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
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
 * Sends HTTP Basic credentials preemptively. Redirects are never followed, so credentials are
 * never sent to a second host or after an https -> http downgrade. A 3xx is an error.
 */
class WebDavTarget(
    client: OkHttpClient,
    baseUrl: String,
    username: String,
    password: String,
) : BackupTarget {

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
            response.body.string()
        }
        return parseListing(xml)
    }

    override fun upload(name: String, bytes: ByteArray) {
        val finalUrl = fileUrl(name)
        val partUrl = fileUrl("$name.part")
        val body = bytes.toRequestBody(OCTET_STREAM)

        put(partUrl, body)
        val moved = exchange(
            "MOVE", partUrl, null,
            mapOf("Destination" to finalUrl.toString(), "Overwrite" to "T"),
        ) { it.code }
        when {
            moved.isOk() -> Unit
            moved == 405 || moved == 501 -> {
                // The server has no MOVE: write the final name directly, then drop the partial copy.
                put(finalUrl, body)
                try {
                    deleteUrl(partUrl)
                } catch (e: BackupTargetException) {
                    // The backup itself is in place; a leftover .part file is harmless.
                }
            }
            else -> throw failure("MOVE", moved)
        }
    }

    override fun download(name: String): ByteArray {
        return exchange("GET", fileUrl(name), null, emptyMap()) { response ->
            if (!response.isSuccessful) throw failure("GET", response.code)
            response.body.bytes()
        }
    }

    override fun delete(name: String) = deleteUrl(fileUrl(name))

    private fun deleteUrl(url: HttpUrl) {
        val code = exchange("DELETE", url, null, emptyMap()) { it.code }
        if (!code.isOk() && code != 404) throw failure("DELETE", code)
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
        block: (Response) -> T,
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

    private fun Int.isOk(): Boolean = this in 200..299

    private fun failure(method: String, code: Int): BackupTargetException = when (code) {
        401, 403 -> BackupTargetException(
            "Sign-in was refused (HTTP $code) by the WebDAV server. Check the user name and password.",
        )
        else -> BackupTargetException("$method failed (HTTP $code)")
    }

    /**
     * The names of the plain files in a PROPFIND multistatus. Collections, the folder itself and
     * anything outside the folder are skipped. Refuses any document that declares a DTD.
     */
    private fun parseListing(xml: String): List<String> {
        if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains("<!ENTITY", ignoreCase = true)) {
            throw BackupTargetException("The WebDAV server's file listing contains a DTD, which is refused")
        }
        val document = try {
            secureDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (e: ParserConfigurationException) {
            throw BackupTargetException("Could not read the WebDAV server's file listing", e)
        } catch (e: SAXException) {
            throw BackupTargetException("Could not read the WebDAV server's file listing", e)
        } catch (e: IOException) {
            throw BackupTargetException("Could not read the WebDAV server's file listing", e)
        }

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
            val name = resolved.pathSegments.last()
            if (name.isEmpty() || name == "." || name == ".." || name.contains('/') || name.contains('\\')) continue
            names += name
        }
        return names
    }

    private fun secureDocumentBuilder(): DocumentBuilder {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false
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
            }
        }
        for (attribute in listOf(XMLConstants.ACCESS_EXTERNAL_DTD, XMLConstants.ACCESS_EXTERNAL_SCHEMA)) {
            try {
                factory.setAttribute(attribute, "")
            } catch (e: IllegalArgumentException) {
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

    private companion object {
        const val DAV_NS = "DAV:"
        val OCTET_STREAM = "application/octet-stream".toMediaType()
        val PROPFIND_BODY: RequestBody = (
            """<?xml version="1.0" encoding="utf-8"?>""" +
                """<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
            ).toRequestBody("application/xml; charset=utf-8".toMediaType())
    }
}
