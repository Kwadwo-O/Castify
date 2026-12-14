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

class TvController(private val activity: Activity, private val requestCapture: (TvDevice) -> Unit) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val found = MutableStateFlow<List<TvDevice>>(emptyList())
    val devices = found.asStateFlow()
    private val failure = MutableStateFlow<TvError?>(null)
    val discoveryError = failure.asStateFlow()
    private val running = MutableStateFlow(false)
    val scanning = running.asStateFlow()
    private var discovery: Job? = null
    @Volatile private var socket: DatagramSocket? = null

    private fun publish(device: TvDevice) {
        found.update { list ->
            (list.filterNot { it.host == device.host } + device).sortedBy { it.friendlyName }
        }
    }

    fun discoverTvs() {
        stopDiscovery()
        found.value = emptyList()
        failure.value = null
        running.value = true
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
                for (target in listOf(TvProtocol.RENDERER,TvProtocol.TRANSPORT)) {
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
                            val device = TvProtocol.describe(host,uri) ?: return@launch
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
        running.value = false
    }

    fun startScreenStream(tv: TvDevice) {
        if (tv !in devices.value) throw TvError(TvError.Kind.DISCONNECTED,"Refresh the device list")
        stopDiscovery()
        requestCapture(tv)
    }

    fun stopScreenStream() {
        stopDiscovery()
        activity.stopService(Intent(activity,Mirror::class.java))
    }

    private fun typed(error: Exception) = when (error) {
        is TvError -> error
        is SocketTimeoutException -> TvError(TvError.Kind.TIMEOUT,"TV timed out",cause=error)
        is SecurityException -> TvError(TvError.Kind.PERMISSION,"Local network access denied",cause=error)
        else -> TvError(TvError.Kind.NETWORK,"Could not reach the TV",cause=error)
    }

    enum class Picker { WIRELESS_DISPLAY, CAST_SETTINGS, UNAVAILABLE }
    private val pickers = listOf("android.settings.WIFI_DISPLAY_SETTINGS" to Picker.WIRELESS_DISPLAY,
        Settings.ACTION_CAST_SETTINGS to Picker.CAST_SETTINGS)

    internal fun availablePicker() = pickers.firstOrNull { (action,_) ->
        Intent(action).resolveActivity(activity.packageManager) != null
    }?.second ?: Picker.UNAVAILABLE

    fun openSystemMirroring(): Picker {
        for ((action,result) in pickers) {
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
