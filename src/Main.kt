@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package local.castify

import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class Main : ComponentActivity() {
    private val preferences by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    private var pending = Bundle()
    private var resumed by mutableStateOf(false)
    private var audio by mutableStateOf(false)
    private val capture = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            startForegroundService(Intent(this,Mirror::class.java).putExtras(pending).putExtra("consent",result.data))
        }
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) consent() else {
            audio = false
            Toast.makeText(this,"Audio unavailable. Select a device again for screen only.",Toast.LENGTH_LONG).show()
        }
    }
    private fun consent() = capture.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
    private fun start(web:Boolean,host:String?=null) {
        pending = Bundle().apply {
            putBoolean("web",web)
            putBoolean("audio",audio)
            putString("selected",host)
        }
        if (audio && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != 0)
            permission.launch(android.Manifest.permission.RECORD_AUDIO) else consent()
    }
    override fun onSaveInstanceState(outState:Bundle) {
        outState.putBundle("pending",pending)
        super.onSaveInstanceState(outState)
    }
    override fun onResume() { super.onResume(); resumed = true }
    override fun onPause() { resumed = false; super.onPause() }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        pending = savedInstanceState?.getBundle("pending") ?: Bundle()
        enableEdgeToEdge()
        setContent {
            var theme by remember { mutableStateOf(preferences.getInt("theme",0)) }
            var palette by remember { mutableStateOf(preferences.getInt("palette",0)) }
            var settings by rememberSaveable { mutableStateOf(false) }
            val dark = if (theme == 0) isSystemInDarkTheme() else theme == 2
            val colors = remember(dark,palette) { scheme(dark,palette) }
            SideEffect {
                WindowCompat.getInsetsController(window,window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MaterialExpressiveTheme(colorScheme = colors, motionScheme = MotionScheme.expressive()) {
                BackHandler(settings) { settings = false }
                Surface(Modifier.fillMaxSize()) {
                    AnimatedContent(settings, transitionSpec = {
                        val direction = if (targetState) 1 else -1
                        (slideInHorizontally { direction * it / 5 } + fadeIn()) togetherWith
                            (slideOutHorizontally { -direction * it / 5 } + fadeOut())
                    },label="Settings") { editing ->
                        Column(Modifier.safeDrawingPadding().widthIn(max=600.dp).fillMaxWidth()
                            .verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                if (editing) IconButton(onClick={ settings=false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack,"Back") }
                                else Icon(painterResource(R.drawable.relay),null,Modifier.size(42.dp),tint=colors.primary)
                                Text(if (editing) "Settings" else "Castify",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                                if (!editing) FilledTonalIconButton(onClick={settings=true}) { Icon(Icons.Default.Settings,"Settings") }
                            }
                            if (editing) {
                                Heading("Appearance")
                                Choices("Theme",listOf("System","Light","Dark"),theme) {
                                    theme=it
                                    preferences.edit().putInt("theme",it).apply()
                                }
                                Choices("Colour palette",listOf("Wallpaper","Lagoon","Iris"),palette) {
                                    palette=it
                                    preferences.edit().putInt("palette",it).apply()
                                }
                                CardBlock {
                                    Text("Colour preview",style=MaterialTheme.typography.titleLarge)
                                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                        listOf(colors.primary,colors.secondary,colors.tertiary).forEach { tone ->
                                            Box(Modifier.weight(1f).height(52.dp).background(tone,RoundedCornerShape(24.dp)))
                                        }
                                    }
                                    Text("Wallpaper follows your Pixel’s colour settings. Changes are saved automatically.")
                                }
                            } else Home()
                        }
                    }
                }
            }
        }
    }

    private fun scheme(dark:Boolean,palette:Int):ColorScheme {
        if (palette == 0) return if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
        if (palette == 2) return if (dark) darkColorScheme() else lightColorScheme()
        return if (dark) darkColorScheme(primary=Color(0xff80d5c4),onPrimary=Color(0xff00382f),
            primaryContainer=Color(0xff005044),onPrimaryContainer=Color(0xffa0f2e0),secondary=Color(0xffb1ccc5),
            secondaryContainer=Color(0xff324b46),onSecondaryContainer=Color(0xffcce8e0),tertiary=Color(0xffa6cce4),
            surface=Color(0xff0e1514),onSurface=Color(0xffdce5e1),surfaceContainer=Color(0xff192321),surfaceContainerHigh=Color(0xff24302e))
        else lightColorScheme(primary=Color(0xff006b5c),onPrimary=Color.White,primaryContainer=Color(0xffa0f2e0),
            onPrimaryContainer=Color(0xff00201b),secondary=Color(0xff4b635e),secondaryContainer=Color(0xffcce8e0),
            onSecondaryContainer=Color(0xff08201b),tertiary=Color(0xff386478),surface=Color(0xfff3fbf8),
            onSurface=Color(0xff161e1c),surfaceContainer=Color(0xffe7efec),surfaceContainerHigh=Color(0xffdfeae6))
    }

    @Composable private fun Home() {
        var session by remember { mutableStateOf(Mirror.active) }
        var status by remember { mutableStateOf("") }
        var wifi by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(resumed) {
            while (resumed) {
                wifi = Mirror.wifi(this@Main)?.hostAddress
                session = Mirror.active
                status = session?.let { current -> when {
                    current.streaming() -> "Sending picture"
                    current.paired -> "Waiting for video"
                    current.opened -> "Enter the code"
                    current.web -> "Open the web page"
                    else -> "Pair your TV"
                }} ?: ""
                delay(650)
            }
        }
        val current = session
        if (current != null) {
            Heading(status)
            CardBlock {
                when {
                    current.paired -> Text(if (current.audio) "Screen and app audio" else "Screen only")
                    else -> {
                        Text(if (current.web) "Enter this address in the browser" else "Select your Pixel in Castify TV")
                        Text(if (current.web) current.address else current.address.removePrefix("http://").substringBefore(":"),style=MaterialTheme.typography.titleLarge)
                        Text(current.pin,style=MaterialTheme.typography.displayMedium,color=MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (current.web && current.paired) {
                var controls by remember(current) { mutableStateOf(current.controls) }
                Toggle("Browser media controls",controls) { controls=it; current.controls=it }
                Text("Allow this browser to play, pause and change phone media volume for this session.")
            }
            Button(onClick={stopService(Intent(this,Mirror::class.java))},modifier=Modifier.fillMaxWidth().heightIn(min=60.dp)) { Text("Stop sharing") }
            return
        }
        if (wifi == null) {
            Heading("Connect to Wi-Fi")
            Mirroring(remember { TvController(this) })
            Button(onClick={startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))}) { Text("Wi-Fi settings") }
            return
        }
        val controller = remember { TvController(this) }
        val devices by controller.devices.collectAsState()
        val scanning by controller.scanning.collectAsState()
        val error by controller.discoveryError.collectAsState()
        var chosen by rememberSaveable { mutableStateOf<String?>(null) }
        val selected = devices.find { it.host == chosen }
        DisposableEffect(controller) { onDispose { controller.close() } }
        DisposableEffect(wifi,resumed) {
            if (resumed) controller.startDiscovery()
            onDispose { controller.stopDiscovery() }
        }
        if (selected != null) {
            BackHandler { chosen = null }
            TextButton(onClick={chosen=null}) { Text("All devices") }
            Heading(selected.friendlyName)
            Text(listOf(selected.manufacturer,selected.model,selected.host).filter { it.isNotBlank() }.joinToString("  ·  "))
            key(selected.host) { Remote(controller,selected) }
            if (selected.castify) {
                Toggle("Share app audio",audio) { audio=it }
                Button(onClick={start(false,selected.host)}) { Text("Share screen with Castify TV") }
            }
            Mirroring(controller)
            return
        }
        Heading("Choose a TV")
        CardBlock {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Nearby devices",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                if (scanning) LoadingIndicator(Modifier.size(36.dp))
                IconButton(onClick={controller.startDiscovery()}) { Icon(Icons.Default.Refresh,"Refresh devices") }
            }
            if (devices.isEmpty()) Text(if (scanning) "Looking on Wi-Fi…" else error?.message ?: "Enable Content Sharing on your TV and refresh.")
            devices.forEach { device ->
                Surface(onClick={ chosen=device.host },modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(22.dp),
                    color=MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.padding(18.dp)) {
                        Text(device.friendlyName,style=MaterialTheme.typography.titleLarge)
                        Text(listOfNotNull(if (device.transport!=null) "DLNA" else null,
                            if (device.applicationUrl!=null) "DIAL" else null,
                            if (device.castify) "Castify TV" else null,
                            if (device.airplay) "AirPlay detected" else null,device.host).joinToString("  ·  "))
                    }
                }
            }
        }
        Mirroring(controller)
        Toggle("Share app audio",audio) { audio=it }
        if (audio) Text("Supported apps only. Android asks for mic permission to capture playback.")
        Text("Other connections",style=MaterialTheme.typography.titleMedium)
        FilledTonalButton(onClick={start(false)},modifier=Modifier.fillMaxWidth().heightIn(min=54.dp)) { Text("Pair with Castify TV app") }
        OutlinedButton(onClick={start(true)},modifier=Modifier.fillMaxWidth().heightIn(min=54.dp)) { Text("Web Cast") }
        Text("Use trusted Wi-Fi. Local streams and browser controls are unencrypted.",style=MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun Heading(title:String) {
    Text(title,style=MaterialTheme.typography.displaySmall,fontWeight=FontWeight.Bold)
}

@Composable private fun CardBlock(content:@Composable ColumnScope.()->Unit) {
    Surface(shape=RoundedCornerShape(30.dp),color=MaterialTheme.colorScheme.surfaceContainer,modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
    }
}

@Composable private fun Toggle(title:String,checked:Boolean,change:(Boolean)->Unit) {
    CardBlock {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            Switch(checked,onCheckedChange=change)
        }
    }
}

@Composable private fun Choices(title:String,options:List<String>,selected:Int,choose:(Int)->Unit) {
    CardBlock {
        Text(title,style=MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { index,label ->
                FilterChip(selected==index,onClick={choose(index)},label={Text(label)},
                    leadingIcon=if (index==selected) {{ Icon(Icons.Default.Check,null) }} else null)
            }
        }
    }
}

@Composable private fun Mirroring(controller:TvController) {
    var message by remember { mutableStateOf("") }
    Button(onClick={
        message=when (controller.openScreenMirroring()) {
            TvController.Picker.UNAVAILABLE -> "Wireless display settings unavailable."
            TvController.Picker.GENERAL_SETTINGS -> "Look for Cast in system settings."
            else -> ""
        }
    },modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)) { Text("Open system screen mirroring") }
    Text(message.ifEmpty { "Miracast requires support from both your phone and TV." },style=MaterialTheme.typography.bodySmall)
}

@Composable private fun Remote(controller:TvController,tv:TvDevice) {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var tracking by remember { mutableStateOf(false) }
    var position by remember { mutableStateOf<PlaybackPosition?>(null) }
    var media by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("YouTube") }
    var payload by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(tv) { controller.connect(tv) }
    fun run(action:suspend ()->String) {
        if (busy) return
        busy=true
        scope.launch {
            try { message=action() }
            catch (error:TvError) { message=error.message.orEmpty() }
            finally { busy=false }
        }
    }
    LaunchedEffect(tracking) {
        while (tracking) {
            try { position=controller.getPositionInfo() }
            catch (error:TvError) { tracking=false; message="Position unavailable. "+error.message }
            delay(2000)
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotEmpty()) Text(message,color=MaterialTheme.colorScheme.primary)
    if (tv.transport!=null) CardBlock {
        Text("Play media on TV",style=MaterialTheme.typography.titleLarge)
        OutlinedTextField(media,{media=it},label={Text("Direct media URL")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Text("MP4, HLS, MP3 or JPEG. The TV must be able to open the URL.",style=MaterialTheme.typography.bodySmall)
        Button(enabled=!busy && media.isNotBlank(),onClick={run {
            controller.castMedia(media.trim()); tracking=true; "Playback requested"
        }}) { Text("Cast media") }
        position?.let { Text(formatTime(it.seconds)+" / "+formatTime(it.duration)) }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            FilledTonalButton(onClick={ run { controller.play(); tracking=true; "Playing" } }) { Text("Play") }
            FilledTonalButton(onClick={ run { controller.pause(); "Paused" } }) { Text("Pause") }
            FilledTonalButton(onClick={ run { controller.stop(); tracking=false; position=null; "Stopped" } }) { Text("Stop") }
        }
        Row {
            for (step in listOf(-10L,10L)) TextButton(onClick={run {
                val info=controller.getPositionInfo()
                val time=info.seconds ?: throw TvError(TvError.Kind.UNSUPPORTED,"Seeking unavailable")
                controller.seek((time+step).coerceIn(0L,info.duration?.takeIf { it>0 } ?: 359999L))
                tracking=true
                "Seek requested"
            }}) { Text(if (step<0) "−10 seconds" else "+10 seconds") }
        }
    }
    if (tv.applicationUrl!=null) CardBlock {
        Text("TV apps",style=MaterialTheme.typography.titleLarge)
        OutlinedTextField(name,{name=it},label={Text("DIAL app name")},singleLine=true)
        OutlinedTextField(payload,{payload=it},label={Text("Launch data (optional)")})
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            FilledTonalButton(onClick={run { controller.getAppState(name.trim()) }}) { Text("Status") }
            Button(onClick={run { controller.launchApp(name.trim(),payload); "Launch requested" }}) { Text("Launch") }
            TextButton(onClick={run { controller.stopApp(name.trim()); "Stop requested" }}) { Text("Stop app") }
        }
    }
    if (tv.applicationUrl==null && tv.transport==null && !tv.castify)
        Text("This device hasn’t advertised DLNA playback or DIAL app control. Try enabling Content Sharing on your TV.")
}

private fun formatTime(value:Long?) = value?.let { "%d:%02d:%02d".format(it/3600,it/60%60,it%60) } ?: "—"
