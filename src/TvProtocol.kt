package local.castify

import java.io.IOException
import java.io.StringReader
import java.net.*
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException

class TvError(val kind: Kind, message: String, val status: Int? = null, cause: Throwable? = null) :
    IOException(message, cause) {
    enum class Kind { NETWORK, TIMEOUT, PERMISSION, INVALID, UNSUPPORTED, DISCONNECTED, HTTP, SOAP, XML }
}

@ConsistentCopyVisibility
data class TvDevice internal constructor(
    val host: String, val friendlyName: String, val manufacturer: String = "", val model: String = "",
    val applicationUrl: URI? = null, val transport: URI? = null,
    val serviceType: String = "urn:schemas-upnp-org:service:AVTransport:1",
    val castify: Boolean = false, val airplay: Boolean = false
) {
    internal fun merge(other: TvDevice) = copy(
        friendlyName = if (other.friendlyName != host && (manufacturer.isBlank() || other.manufacturer.isNotBlank())) other.friendlyName else friendlyName,
        manufacturer = other.manufacturer.ifBlank { manufacturer }, model = other.model.ifBlank { model },
        applicationUrl = other.applicationUrl ?: applicationUrl, transport = other.transport ?: transport,
        serviceType = if (other.transport != null) other.serviceType else serviceType,
        castify = castify || other.castify, airplay = airplay || other.airplay
    )
}

data class PlaybackPosition(val seconds: Long?, val duration: Long?)

internal object TvProtocol {
    const val DIAL = "urn:dial-multiscreen-org:service:dial:1"
    const val RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
    private const val LIMIT = 512 * 1024
    private val formats = mapOf("mp4" to "video/mp4", "m3u8" to "application/vnd.apple.mpegurl",
        "mp3" to "audio/mpeg", "jpg" to "image/jpeg", "jpeg" to "image/jpeg")

    fun search(target: String) = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
        "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $target\r\n\r\n").toByteArray(Charsets.US_ASCII)

    fun location(host: String, response: String): URI? {
        val lines = response.lines()
        if (!lines.first().startsWith("HTTP/1.1 200",true)) return null
        val headers = lines.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val target = headers["st"] ?: return null
        if (!target.equals(DIAL,true) && !target.equals(RENDERER,true)) return null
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

    private data class Response(val code: Int, val body: String, val apps: String?)
    private fun request(uri: URI, method: String, data: String? = null, action: String? = null): Response {
        val connection = uri.toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 3000
            connection.readTimeout = 4500
            connection.useCaches = false
            connection.requestMethod = method
            if (data != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type",if (action == null) "text/plain; charset=utf-8" else "text/xml; charset=utf-8")
                if (action != null) connection.setRequestProperty("SOAPACTION","\"$action\"")
                val bytes = data.toByteArray()
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { it.readNBytes(LIMIT+1) } ?: byteArrayOf()
            if (bytes.size > LIMIT) throw TvError(TvError.Kind.INVALID,"TV response too large")
            val body = bytes.toString(Charsets.UTF_8)
            if (code !in 200..299) {
                if (action != null && body.contains("Fault")) {
                    val detail = xml(body).value("errorDescription").ifBlank { "Playback rejected" }
                    throw TvError(TvError.Kind.SOAP,detail,code)
                }
                throw TvError(TvError.Kind.HTTP,"TV returned HTTP $code",code)
            }
            return Response(code,body,connection.getHeaderField("Application-URL"))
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

    fun describe(host: String, location: URI): TvDevice {
        val reply = request(endpoint(host,location,location.toString()),"GET")
        val root = xml(reply.body)
        val base = root.value("URLBase").takeIf { it.isNotEmpty() }?.let { endpoint(host,location,it) } ?: location
        val services = root.getElementsByTagNameNS("*","service")
        val transport = (0 until services.length).map { services.item(it) as Element }.firstOrNull {
            it.value("serviceType").matches(Regex("urn:schemas-upnp-org:service:AVTransport:[0-9]+"))
        }
        val apps = reply.apps ?: root.value("Application-URL").ifBlank { root.value("ApplicationURL") }
        return TvDevice(host,root.value("friendlyName").ifBlank { host },root.value("manufacturer"),root.value("modelName"),
            apps.takeIf { it.isNotBlank() }?.let { endpoint(host,base,it) },
            transport?.value("controlURL")?.takeIf { it.isNotBlank() }?.let { endpoint(host,base,it) },
            transport?.value("serviceType").orEmpty())
    }

    fun app(tv: TvDevice, name: String, method: String, payload: String = ""): String {
        val base = tv.applicationUrl ?: throw TvError(TvError.Kind.UNSUPPORTED,"DIAL unavailable")
        if (!name.matches(Regex("[A-Za-z0-9_-][A-Za-z0-9._-]{0,127}"))) throw TvError(TvError.Kind.INVALID,"Invalid DIAL app name")
        val url = base.toString().trimEnd('/') + "/" + name + if (method == "DELETE") "/run" else ""
        val response = request(endpoint(tv.host,base,url),method,if (method == "POST") payload else null)
        return if (method == "GET") xml(response.body).value("state").ifEmpty { "unknown" } else response.code.toString()
    }

    private fun escape(text: String) = text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
        .replace("\"","&quot;").replace("'","&apos;")

    private fun soap(tv: TvDevice, action: String, args: String = ""): String {
        val uri = tv.transport ?: throw TvError(TvError.Kind.UNSUPPORTED,"AVTransport unavailable")
        val service = tv.serviceType
        val envelope = """<?xml version="1.0" encoding="UTF-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body><u:$action xmlns:u="$service"><InstanceID>0</InstanceID>$args</u:$action></s:Body>
            </s:Envelope>""".trimIndent()
        val body = request(endpoint(tv.host,uri,uri.toString()),"POST",envelope,"$service#$action").body
        if (body.contains("Fault")) throw TvError(TvError.Kind.SOAP,xml(body).value("errorDescription").ifBlank { "Playback rejected" })
        return body
    }

    fun cast(tv: TvDevice, url: String, title: String, mime: String?) {
        val uri = try { URI(url) } catch (bad: URISyntaxException) { throw TvError(TvError.Kind.INVALID,"Invalid media URL",cause=bad) }
        if (uri.scheme !in listOf("http","https") || uri.host == null || uri.userInfo != null)
            throw TvError(TvError.Kind.INVALID,"Use a direct HTTP or HTTPS media URL")
        val type = mime ?: formats[uri.path.substringAfterLast('.').lowercase()]
        if (type == null || type !in formats.values) throw TvError(TvError.Kind.UNSUPPORTED,"Choose MP4, HLS, MP3 or JPEG")
        val category = when (type) { "image/jpeg" -> "imageItem.photo"; "audio/mpeg" -> "audioItem.musicTrack"; else -> "videoItem" }
        val encoded = escape(url)
        val metadata = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
            <item id="1" parentID="0" restricted="1"><dc:title>${escape(title)}</dc:title><upnp:class>object.item.$category</upnp:class>
            <res protocolInfo="http-get:*:$type:*">$encoded</res></item></DIDL-Lite>"""
        soap(tv,"SetAVTransportURI","<CurrentURI>$encoded</CurrentURI><CurrentURIMetaData>${escape(metadata)}</CurrentURIMetaData>")
        play(tv)
    }
    fun play(tv: TvDevice) { soap(tv,"Play","<Speed>1</Speed>") }
    fun pause(tv: TvDevice) { soap(tv,"Pause") }
    fun stop(tv: TvDevice) { soap(tv,"Stop") }
    fun seek(tv: TvDevice, seconds: Long) {
        if (seconds !in 0..359999L) throw TvError(TvError.Kind.INVALID,"Invalid playback position")
        val time = String.format(Locale.ROOT,"%02d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)
        soap(tv,"Seek","<Unit>REL_TIME</Unit><Target>$time</Target>")
    }
    fun position(tv: TvDevice): PlaybackPosition {
        val root = xml(soap(tv,"GetPositionInfo"))
        fun time(tag: String): Long? {
            val parts = root.value(tag).substringBefore('.').split(':')
            if (parts.size != 3) return null
            return parts.fold(0L) { sum,part -> sum*60 + (part.toLongOrNull() ?: return null) }
        }
        return PlaybackPosition(time("RelTime"),time("TrackDuration"))
    }
}
