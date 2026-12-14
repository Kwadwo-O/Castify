package local.castify

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.wifi.WifiManager
import android.provider.Settings
import java.io.*
import java.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TvController(private val activity: Activity) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val found = MutableStateFlow<List<TvDevice>>(emptyList())
    val devices = found.asStateFlow()
    private val failure = MutableStateFlow<TvError?>(null)
    val discoveryError = failure.asStateFlow()
    private val running = MutableStateFlow(false)
    val scanning = running.asStateFlow()
    private val commands = Mutex()
    private var discovery: Job? = null
    private var nearby: Nearby? = null
    @Volatile private var selected: String? = null
    @Volatile private var socket: DatagramSocket? = null

    private fun publish(device: TvDevice) {
        found.update { list ->
            val previous = list.find { it.host == device.host }
            (list.filterNot { it.host == device.host } + (previous?.merge(device) ?: device)).sortedBy { it.friendlyName }
        }
    }

    fun startDiscovery() {
        stopDiscovery()
        found.value = emptyList()
        failure.value = null
        running.value = true
        nearby = Nearby(activity) { host,name,route ->
            publish(TvDevice(host,name,castify=route=="app",airplay=route=="airplay"))
        }
        discovery = scope.launch {
            try {
                withContext(Dispatchers.IO) { discover() }
            } catch (error: IOException) {
                ensureActive()
                failure.value = typed(error)
            } catch (error: SecurityException) {
                failure.value = typed(error)
            } finally { if (isActive) running.value = false }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun discover() = coroutineScope {
        val wifi = Mirror.wifi(activity) ?: throw TvError(TvError.Kind.NETWORK,"Connect to Wi-Fi")
        val lock = activity.applicationContext.getSystemService(WifiManager::class.java)
            .createMulticastLock("Castify discovery")
        val seen = mutableSetOf<URI>()
        val workers = Dispatchers.IO.limitedParallelism(4)
        lock.acquire()
        try {
            DatagramSocket(0,wifi).use { udp ->
                ensureActive()
                socket = udp
                udp.soTimeout = 350
                val group = InetAddress.getByName("239.255.255.250")
                for (target in listOf(TvProtocol.DIAL,TvProtocol.RENDERER)) {
                    val bytes = TvProtocol.search(target)
                    udp.send(DatagramPacket(bytes,bytes.size,group,1900))
                }
                val end = System.nanoTime()+4_000_000_000L
                while (isActive && System.nanoTime()<end && seen.size<32) {
                    val packet = DatagramPacket(ByteArray(8192),8192)
                    try { udp.receive(packet) } catch (timeout: SocketTimeoutException) { continue }
                    if (!packet.address.isSiteLocalAddress) continue
                    val host = packet.address.hostAddress ?: continue
                    val response = String(packet.data,0,packet.length,Charsets.US_ASCII)
                    val uri = try { TvProtocol.location(host,response) } catch (invalid: TvError) { null } ?: continue
                    if (!seen.add(uri)) continue
                    launch(workers) {
                        try {
                            val device = TvProtocol.describe(host,uri)
                            ensureActive()
                            publish(device)
                        } catch (error: IOException) {
                            ensureActive()
                            failure.value = typed(error)
                        }
                    }
                }
            }
        } finally { if (lock.isHeld) lock.release() }
    }

    fun stopDiscovery() {
        discovery?.cancel()
        socket?.close()
        socket = null
        nearby?.close()
        nearby = null
        running.value = false
    }

    fun connect(tv: TvDevice) {
        if (found.value.none { it.host == tv.host }) throw TvError(TvError.Kind.DISCONNECTED,"Refresh the device list")
        selected = tv.host
    }

    private fun typed(error: Exception) = when (error) {
        is TvError -> error
        is SocketTimeoutException -> TvError(TvError.Kind.TIMEOUT,"TV timed out",cause=error)
        is SecurityException -> TvError(TvError.Kind.PERMISSION,"Local network access denied",cause=error)
        else -> TvError(TvError.Kind.NETWORK,"Could not reach the TV",cause=error)
    }

    private suspend fun <Result> command(block:(TvDevice)->Result): Result {
        val target = devices.value.find { it.host == selected } ?: throw TvError(TvError.Kind.DISCONNECTED,"Select a TV first")
        return commands.withLock {
            withContext(Dispatchers.IO) {
                try { block(target) }
                catch (error: IOException) { throw typed(error) }
                catch (error: SecurityException) { throw typed(error) }
            }
        }
    }
    suspend fun castMedia(url:String,title:String="Castify",mime:String?=null) = command { TvProtocol.cast(it,url,title,mime) }
    suspend fun play() = command(TvProtocol::play)
    suspend fun pause() = command(TvProtocol::pause)
    suspend fun stop() = command(TvProtocol::stop)
    suspend fun seek(seconds:Long) = command { TvProtocol.seek(it,seconds) }
    suspend fun getPositionInfo() = command(TvProtocol::position)
    suspend fun getAppState(name:String) = command { TvProtocol.app(it,name,"GET") }
    suspend fun launchApp(name:String,payload:String="") = command { TvProtocol.app(it,name,"POST",payload) }
    suspend fun stopApp(name:String) = command { TvProtocol.app(it,name,"DELETE") }

    enum class Picker { WIRELESS_DISPLAY, CAST_SETTINGS, GENERAL_SETTINGS, UNAVAILABLE }
    fun openScreenMirroring(): Picker {
        for ((action,result) in listOf("android.settings.WIFI_DISPLAY_SETTINGS" to Picker.WIRELESS_DISPLAY,
            Settings.ACTION_CAST_SETTINGS to Picker.CAST_SETTINGS,Settings.ACTION_SETTINGS to Picker.GENERAL_SETTINGS)) {
            try {
                activity.startActivity(Intent(action))
                return result
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {}
        }
        return Picker.UNAVAILABLE
    }
    override fun close() { stopDiscovery(); scope.cancel() }
}
