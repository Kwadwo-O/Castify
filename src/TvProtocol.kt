package local.castify

import java.io.IOException
import java.io.StringReader
import java.net.*
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException

class TvError(val kind: Kind, message: String, val status: Int? = null, cause: Throwable? = null, val fault: String? = null) :
    IOException(message, cause) {
    enum class Kind { NETWORK, TIMEOUT, PERMISSION, INVALID, UNSUPPORTED, DISCONNECTED, HTTP, SOAP, XML }
}

@ConsistentCopyVisibility
data class TvDevice internal constructor(
    val host: String, val friendlyName: String, val transport: URI, val serviceType: String
)

internal object TvProtocol {
    const val RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
    private const val LIMIT = 512 * 1024
    const val TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"

    fun search(target: String) = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
        "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $target\r\n\r\n").toByteArray(Charsets.US_ASCII)

    fun location(host: String, response: String): URI? {
        val lines = response.lines()
        if (!lines.first().startsWith("HTTP/1.1 200",true)) return null
        val headers = lines.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val target = headers["st"] ?: return null
        if (!target.equals(TRANSPORT,true) && !target.equals(RENDERER,true)) return null
        return headers["location"]?.let { endpoint(host,URI.create("http://$host/"),it) }
    }

    private fun endpoint(host: String, base: URI, path: String): URI {
        val uri = try { base.resolve(path.trim()) } catch (bad: IllegalArgumentException) {
            throw TvError(TvError.Kind.INVALID,"Invalid TV address",cause=bad)
        }
        if (uri.host != host || uri.userInfo != null || uri.fragment != null ||
            uri.scheme !in listOf("http","https") || uri.port !in -1..65535)
            throw TvError(TvError.Kind.INVALID,"TV returned an unexpected address")
        return uri
    }

    private fun request(uri: URI, method: String, data: String? = null, action: String? = null): String {
        val connection = uri.toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 3000
            connection.readTimeout = 4500
            connection.useCaches = false
            connection.requestMethod = method
            if (data != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type","text/xml; charset=utf-8")
                if (action != null) connection.setRequestProperty("SOAPACTION","\"$action\"")
                val bytes = data.toByteArray()
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            if (action != null) CastLog.add("${action.substringAfterLast('#')} ← HTTP $code")
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { it.readNBytes(LIMIT+1) } ?: byteArrayOf()
            if (bytes.size > LIMIT) throw TvError(TvError.Kind.INVALID,"TV response too large")
            val body = bytes.toString(Charsets.UTF_8)
            if (action != null && body.contains("Fault")) {
                val response = xml(body)
                val fault = response.value("errorCode").filter { it.isDigit() }.take(6)
                val detail = response.value("errorDescription").ifBlank { response.value("faultstring") }
                    .replace(Regex("https?://\\S+|/view/\\S+"),"[address]").take(120).ifBlank { "TV rejected request" }
                CastLog.add("UPnP $fault · $detail")
                throw TvError(TvError.Kind.SOAP,detail,code,fault=fault)
            }
            if (code !in 200..299) throw TvError(TvError.Kind.HTTP,"TV returned HTTP $code",code)
            return body
        } finally { connection.disconnect() }
    }

    private fun xml(body: String): Element {
        if (body.contains("<!DOCTYPE",true) || body.contains("<!ENTITY",true))
            throw TvError(TvError.Kind.XML,"Unsupported XML declaration")
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware=true; isExpandEntityReferences=false }
        return try {
            factory.newDocumentBuilder().parse(InputSource(StringReader(body.removePrefix("\uFEFF")))).documentElement
        } catch (error: SAXException) { throw TvError(TvError.Kind.XML,"Invalid TV response",cause=error) }
    }

    private fun Element.value(tag: String) = getElementsByTagNameNS("*",tag).item(0)?.textContent?.trim().orEmpty()

    fun describe(host: String, location: URI): TvDevice? {
        val reply = request(endpoint(host,location,location.toString()),"GET")
        val root = xml(reply)
        val base = root.value("URLBase").takeIf { it.isNotEmpty() }?.let { endpoint(host,location,it) } ?: location
        val services = root.getElementsByTagNameNS("*","service")
        val transport = (0 until services.length).map { services.item(it) as Element }.firstOrNull {
            it.value("serviceType").matches(Regex("urn:schemas-upnp-org:service:AVTransport:[0-9]+"))
        }
        val control = transport?.value("controlURL")?.takeIf { it.isNotBlank() } ?: return null
        return TvDevice(host,root.value("friendlyName").ifBlank { host },endpoint(host,base,control),transport.value("serviceType"))
    }

    private fun escape(text: String) = text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
        .replace("\"","&quot;").replace("'","&apos;")

    private fun soap(tv: TvDevice, action: String, args: String = ""): String {
        val uri = tv.transport
        val service = tv.serviceType
        val envelope = """<?xml version="1.0" encoding="UTF-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body><u:$action xmlns:u="$service"><InstanceID>0</InstanceID>$args</u:$action></s:Body>
            </s:Envelope>""".trimIndent()
        CastLog.add("→ $action")
        return request(endpoint(tv.host,uri,uri.toString()),"POST",envelope,"$service#$action")
    }

    @JvmStatic fun mirror(host:String, control:String, service:String, receiver:Receiver) {
        val tv = TvDevice(host,host,URI.create(control),service)
        setStream(tv,receiver.streamUrl(),"video/mpeg")
        startIfNeeded(tv,receiver)
        if (receiver.awaitRequest(3000) || Thread.currentThread().isInterrupted) return
        try {
            val current = xml(soap(tv,"GetMediaInfo")).value("CurrentURI")
            CastLog.add(when (current) {
                receiver.streamUrl() -> "TV reports Castify stream selected"
                "", "NOT_IMPLEMENTED" -> "TV did not report a media URL"
                else -> "TV reports a different media URL"
            })
        } catch (_: IOException) { CastLog.add("Media URL check unavailable") }
        if (receiver.awaitRequest(0) || Thread.currentThread().isInterrupted) return
        if (!receiver.playlist.ready()) {
            CastLog.add("HLS unavailable · waiting for video keyframes")
            return
        }
        if (receiver.awaitRequest(0) || Thread.currentThread().isInterrupted) return
        CastLog.add("No video request · trying live HLS")
        receiver.lastRequest = System.nanoTime()
        setStream(tv,receiver.playlistUrl(),"application/vnd.apple.mpegurl")
        startIfNeeded(tv,receiver)
    }

    private fun setStream(tv:TvDevice, url:String, mime:String) {
        val encoded = escape(url)
        val metadata = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
            <item id="1" parentID="0" restricted="1"><dc:title>Castify screen</dc:title><upnp:class>object.item.videoItem</upnp:class>
            <res protocolInfo="http-get:*:$mime:*">$encoded</res></item></DIDL-Lite>"""
        soap(tv,"SetAVTransportURI","<CurrentURI>$encoded</CurrentURI><CurrentURIMetaData>${escape(metadata)}</CurrentURIMetaData>")
    }

    private fun startIfNeeded(tv:TvDevice, receiver:Receiver) {
        for (attempt in 0..3) {
            if (Thread.currentThread().isInterrupted) return
            val state = try {
                xml(soap(tv,"GetTransportInfo")).value("CurrentTransportState")
            } catch (_: IOException) {
                CastLog.add("Playback state unavailable")
                break
            }
            if (state.isEmpty()) break
            CastLog.add("TV state · " + state.take(40))
            if (state == "PLAYING") {
                if (receiver.awaitRequest(1500) || receiver.streaming()) return
                CastLog.add("PLAYING without video request · sending Play")
                break
            }
            if (state != "TRANSITIONING" && state != "NO_MEDIA_PRESENT") break
            if (attempt < 3) Thread.sleep(500)
        }
        startPlayback(tv,receiver)
    }

    private fun startPlayback(tv:TvDevice, receiver:Receiver) {
        if (Thread.currentThread().isInterrupted) return
        try {
            soap(tv,"Play","<Speed>1</Speed>")
        } catch (error: TvError) {
            if (error.fault != "701") throw error
            CastLog.add("TV transitioning · retrying Play once")
            if (receiver.awaitRequest(1200)) return
            soap(tv,"Play","<Speed>1</Speed>")
        }
    }
}
