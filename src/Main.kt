@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package local.castify

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.text.font.FontFamily
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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

class Main : ComponentActivity() {
    private val preferences by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    private var pending = Bundle()
    private var resumed by mutableStateOf(false)
    private var audio by mutableStateOf(false)
    private val capture = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            CastLog.add("Screen sharing approved")
            startForegroundService(Intent(this,Mirror::class.java).putExtras(pending).putExtra("consent",result.data))
        } else CastLog.add("Screen sharing cancelled")
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) consent() else {
            audio = false
            Toast.makeText(this,"Audio unavailable. Select a device again for screen only.",Toast.LENGTH_LONG).show()
        }
    }
    private fun consent() = capture.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
    private fun start(web:Boolean,tv:TvDevice?=null) {
        if (tv != null) CastLog.add("DLNA selected · requesting screen access")
        pending = Bundle().apply {
            putBoolean("web",web)
            putBoolean("audio",audio)
            if (tv != null) {
                putBoolean("boost",preferences.getBoolean("boost",false))
                putBoolean("lowDelay",preferences.getBoolean("lowDelay",true))
                putString("selected",tv.host)
                putString("transport",tv.transport.toString())
                putString("service",tv.serviceType)
                putString("manager",tv.manager?.toString())
                putString("managerType",tv.managerType)
            }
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
        CastLog.enable(preferences.getBoolean("debug",false))
        enableEdgeToEdge()
        setContent {
            var theme by remember { mutableStateOf(preferences.getInt("theme",0)) }
            var palette by remember { mutableStateOf(preferences.getInt("palette",0)) }
            var boost by remember { mutableStateOf(preferences.getBoolean("boost",false)) }
            var lowDelay by remember { mutableStateOf(preferences.getBoolean("lowDelay",true)) }
            var debug by remember { mutableStateOf(preferences.getBoolean("debug",false)) }
            var showOutput by rememberSaveable { mutableStateOf(false) }
            var corners by remember { mutableIntStateOf(preferences.getInt("corners",1)) }
            var backEnabled by remember { mutableStateOf(preferences.getBoolean("backEnabled",true)) }
            var backStyle by remember { mutableIntStateOf(preferences.getInt("backStyle",0)) }
            var compact by remember { mutableStateOf(preferences.getBoolean("compact",false)) }
            val shape = RoundedCornerShape(listOf(8,22,32)[corners].dp)
            var settings by rememberSaveable { mutableStateOf(false) }
            val dark = if (theme == 0) isSystemInDarkTheme() else theme == 2 || theme == 3
            val palettes = remember(dark,theme) {
                listOf("Wallpaper","Lagoon","Iris","Rose","Ocean").mapIndexed { index,name ->
                    val base = scheme(dark,index)
                    name to if (theme == 3) base.copy(background=Color.Black,surface=Color.Black,
                        surfaceDim=Color.Black,surfaceContainerLowest=Color.Black,surfaceContainerLow=Color.Black,
                        surfaceContainer=Color.Black,surfaceTint=Color.Transparent) else base
                }
            }
            val colors = palettes[palette].second
            SideEffect {
                WindowCompat.getInsetsController(window,window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MaterialExpressiveTheme(colorScheme = colors, shapes = Shapes(large=shape,extraLarge=shape), motionScheme = MotionScheme.expressive()) {
                if (debug && showOutput) DebugPanel { showOutput=false }
                var drag by remember { mutableStateOf<Float?>(null) }
                var direction by remember { mutableFloatStateOf(1f) }
                BackHandler(enabled=settings && !showOutput && !backEnabled) { settings=false }
                PredictiveBackHandler(enabled=settings && !showOutput && backEnabled) { events ->
                    try {
                        events.collect { event ->
                            direction = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                            drag = event.progress
                        }
                        settings=false
                    } finally {
                        drag=null
                    }
                }
                val progress by animateFloatAsState(drag ?: if (settings) 0f else 1f,
                    animationSpec=MaterialTheme.motionScheme.fastSpatialSpec(),label="Back gesture")
                Box(Modifier.fillMaxSize().background(colors.surface)) {
                    for (editing in listOf(false,true)) {
                        if (editing && !settings && (!backEnabled || progress >= 1f)) continue
                        key(editing) {
                            val layer = if (!editing) {
                                if (settings) Modifier.clearAndSetSemantics {} else Modifier
                            } else if (!backEnabled) Modifier else Modifier.graphicsLayer {
                                val amount = progress.coerceIn(0f,1f)
                                cameraDistance = 16f * density
                                rotationY = if (backStyle == 0) -direction * amount * 14f else 0f
                                translationX = direction * amount * size.width * when (backStyle) {
                                    0 -> 0.42f
                                    1 -> 1f
                                    else -> 0f
                                }
                                scaleX = when (backStyle) {
                                    0 -> 1f - amount * 0.12f
                                    2 -> 1f - amount * 0.28f
                                    else -> 1f
                                }
                                scaleY = scaleX
                                alpha = when (backStyle) {
                                    0 -> ((1f - amount) * 2f).coerceIn(0f,1f)
                                    1 -> 1f
                                    else -> 1f - amount
                                }
                                this.shape = RoundedCornerShape((amount * 32).dp)
                                clip = backStyle == 0 || backStyle == 2
                            }
                            Surface(layer.fillMaxSize()) {
                                Column(Modifier.safeDrawingPadding().widthIn(max=600.dp).fillMaxWidth()
                                    .verticalScroll(rememberScrollState()).padding(if (compact) 12.dp else 20.dp),verticalArrangement=Arrangement.spacedBy(if (compact) 8.dp else 14.dp)) {
                                    Row(verticalAlignment=Alignment.CenterVertically) {
                                        if (editing) IconButton(onClick={ settings=false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack,"Back") }
                                        else Icon(painterResource(R.drawable.relay),null,Modifier.size(42.dp),tint=colors.primary)
                                        Text(if (editing) "Settings" else "Castify",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                                        if (!editing && debug) TextButton(onClick={ showOutput=true }) { Text("Debug") }
                                        if (!editing) FilledTonalIconButton(onClick={direction=1f; settings=true}) { Icon(Icons.Default.Settings,"Settings") }
                                    }
                                    if (editing) {
                                        Heading("Appearance")
                                        Choices("Theme",listOf("System","Light","Dark","Pure black"),theme) {
                                            theme=it
                                            preferences.edit().putInt("theme",it).apply()
                                        }
                                        PalettePicker(palettes,palette) {
                                            palette=it
                                            preferences.edit().putInt("palette",it).apply()
                                        }
                                        Choices("Card corners",listOf("Subtle","Soft","Round"),corners) {
                                            corners=it
                                            preferences.edit().putInt("corners",it).apply()
                                        }
                                        Toggle("Compact spacing",compact) {
                                            compact=it
                                            preferences.edit().putBoolean("compact",it).apply()
                                        }
                                        Toggle("Back gesture animation",backEnabled) {
                                            backEnabled=it
                                            preferences.edit().putBoolean("backEnabled",it).apply()
                                        }
                                        if (backEnabled) {
                                            Choices("Back style",listOf("Perspective","Slide","Zoom","Fade"),backStyle) {
                                                backStyle=it
                                                preferences.edit().putInt("backStyle",it).apply()
                                            }
                                        }
                                        Heading("Wi-Fi mirroring")
                                        Toggle("Low delay",lowDelay) {
                                            lowDelay=it
                                            preferences.edit().putBoolean("lowDelay",it).apply()
                                        }
                                        Text("Uses more Wi-Fi bandwidth to reduce buffering. Turn off if video stutters. Applies on your next connection.",style=MaterialTheme.typography.bodyMedium)
                                        if (lowDelay) {
                                            Toggle("High bandwidth",boost) {
                                                boost=it
                                                preferences.edit().putBoolean("boost",it).apply()
                                            }
                                            Text("Try 32 Mbps on fast Wi-Fi. This may reduce TV buffering. Reconnect to apply.",style=MaterialTheme.typography.bodyMedium)
                                        }
                                        Heading("Diagnostics")
                                        Toggle("Show debug button",debug) {
                                            debug=it
                                            CastLog.enable(it)
                                            preferences.edit().putBoolean("debug",it).apply()
                                        }
                                        Text("Open Debug on the home screen to see TV commands and replies. Turning this off clears the in-memory log.",style=MaterialTheme.typography.bodyMedium)
                                    } else Home(!settings)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable private fun DebugPanel(dismiss:()->Unit) {
        var output by remember { mutableStateOf(CastLog.output()) }
        val scroll = rememberScrollState()
        LaunchedEffect(Unit) {
            while (true) {
                output = CastLog.output()
                delay(400)
            }
        }
        LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
        AlertDialog(onDismissRequest=dismiss,title={ Text("Cast commands") },text={
            Text(output.ifBlank { "Tap your TV under Mirror over Wi-Fi, then reopen Debug." },
                Modifier.fillMaxWidth().heightIn(max=360.dp).verticalScroll(scroll),
                style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace)
        },confirmButton={ TextButton(onClick=dismiss) { Text("Done") } },dismissButton={
            Row {
                TextButton(onClick={ CastLog.clear(); output="" },enabled=output.isNotEmpty()) { Text("Clear") }
                TextButton(onClick={
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Castify",output))
                },enabled=output.isNotEmpty()) { Text("Copy") }
            }
        })
    }

    private fun scheme(dark:Boolean,palette:Int):ColorScheme {
        if (palette == 0) return if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
        if (palette >= 3) {
            val rose = palette == 3
            val deep = if (rose) Color(0xff873354) else Color(0xff00568a)
            val light = if (rose) Color(0xffffb0ce) else Color(0xff99cbff)
            val container = if (rose) Color(0xffffd9e5) else Color(0xffd0e6ff)
            val ink = if (rose) Color(0xff390720) else Color(0xff001d35)
            return if (dark) darkColorScheme(primary=light,onPrimary=ink,primaryContainer=deep,onPrimaryContainer=container,
                secondary=container,secondaryContainer=deep,onSecondaryContainer=container,
                surface=if (rose) Color(0xff1c1117) else Color(0xff10151c),surfaceContainer=if (rose) Color(0xff2c2026) else Color(0xff1c2734))
            else lightColorScheme(primary=deep,onPrimary=Color.White,primaryContainer=container,onPrimaryContainer=ink,
                secondary=deep,secondaryContainer=container,onSecondaryContainer=ink,
                surface=if (rose) Color(0xfffff8fa) else Color(0xfff7faff),surfaceContainer=if (rose) Color(0xffffeaf1) else Color(0xffe9f2fc))
        }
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

    @Composable private fun Home(visible:Boolean) {
        val controller = remember { TvController(this) { start(false,it) } }
        DisposableEffect(controller) { onDispose { controller.close() } }
        var session by remember { mutableStateOf(Mirror.active) }
        var status by remember { mutableStateOf("") }
        var wifi by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(resumed) {
            while (resumed) {
                wifi = Mirror.wifi(this@Main)?.hostAddress
                session = Mirror.active
                status = session?.let { current -> when {
                    current.streaming() -> "Sending picture"
                    current.liveTv -> "Waiting for your TV"
                    current.paired -> "Waiting for video"
                    current.opened -> "Enter the code"
                    current.web -> "Open the web page"
                    else -> "Pair your TV"
                }} ?: Mirror.failure.orEmpty()
                delay(650)
            }
        }
        val current = session
        if (current != null) {
            Heading(status)
            CardBlock {
                when {
                    current.liveTv -> Text((if (current.audio) "Screen and app audio" else "Screen only") + "  ·  "+current.selected + if (current.lowDelay) "  ·  Low delay" else "")
                    current.paired -> Text(if (current.audio) "Screen and app audio" else "Screen only")
                    else -> {
                        Text(if (current.web) "Enter this address in the browser" else "Select your Pixel in Castify TV")
                        Text(if (current.web) current.address else current.address.removePrefix("http://").substringBefore(":"),style=MaterialTheme.typography.titleLarge)
                        Text(current.pin,style=MaterialTheme.typography.displayMedium,color=MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (current.liveTv && current.streaming() && resumed && visible) key(current) { DelayTest() }
            Button(onClick={controller.stopScreenStream()},modifier=Modifier.fillMaxWidth().heightIn(min=60.dp)) { Text("Stop sharing") }
            return
        }
        Heading("Mirror your screen")
        if (status.isNotEmpty()) Text(status,color=MaterialTheme.colorScheme.error)
        SystemMirror(controller)
        if (wifi == null) {
            Heading("Connect to Wi-Fi")
            Button(onClick={startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))}) { Text("Wi-Fi settings") }
            return
        }
        Toggle("Share app audio",audio) { audio=it }
        if (audio) Text("Shares sound from supported apps and games. Android requires microphone permission, but Castify only captures playback.")
        val devices by controller.devices.collectAsState()
        val scanning by controller.scanning.collectAsState()
        val error by controller.discoveryError.collectAsState()
        DisposableEffect(wifi,resumed,visible) {
            if (visible && resumed) controller.discoverTvs()
            onDispose { controller.stopDiscovery() }
        }
        CardBlock {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Mirror over Wi-Fi",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                if (scanning) LoadingIndicator(Modifier.size(36.dp))
                IconButton(onClick={controller.discoverTvs()}) { Icon(Icons.Default.Refresh,"Refresh devices") }
            }
            Text("On VIDAA, exit Screen Sharing and enable Content Sharing. Select your TV here from its Home screen.")
            if (devices.isEmpty()) Text(if (scanning) "Looking on Wi-Fi…" else error?.message ?: "Enable Content Sharing on your TV and refresh.")
            devices.forEach { device ->
                Surface(onClick={ controller.startScreenStream(device) },modifier=Modifier.fillMaxWidth(),shape=MaterialTheme.shapes.large,
                    color=MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.padding(18.dp)) {
                        Text(device.friendlyName,style=MaterialTheme.typography.titleLarge)
                        Text("DLNA  ·  "+device.host)
                    }
                }
            }
        }
        var more by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick={ more = !more }) { Text(if (more) "Hide other options" else "More mirroring options") }
        if (!more) return
        FilledTonalButton(onClick={start(false)},modifier=Modifier.fillMaxWidth().heightIn(min=54.dp)) { Text("Pair with Castify TV app") }
        OutlinedButton(onClick={start(true)},modifier=Modifier.fillMaxWidth().heightIn(min=54.dp)) { Text("Web Cast") }
        Text("Use trusted Wi-Fi. Local streams are unencrypted.",style=MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun DelayTest() {
    var started by remember { mutableLongStateOf(0L) }
    var result by remember { mutableStateOf("") }
    val running = started != 0L
    CardBlock {
        Text("Screen delay",style=MaterialTheme.typography.titleMedium)
        Text("Watch the TV. Tap Seen on the phone when START appears on the TV.")
        if (running) {
            Surface(color=MaterialTheme.colorScheme.primary,shape=MaterialTheme.shapes.medium,
                modifier=Modifier.fillMaxWidth()) {
                Box(Modifier.padding(16.dp),contentAlignment=Alignment.Center) {
                    Text("START",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold)
                }
            }
            Button(onClick={
                val elapsed = android.os.SystemClock.elapsedRealtime() - started
                result = "About "+(elapsed / 100).toDouble()/10+" s including reaction time"
                CastLog.add("Screen delay · "+result)
                started = 0L
            }) { Text("Seen") }
        } else {
            if (result.isNotEmpty()) Text(result,style=MaterialTheme.typography.titleLarge)
            FilledTonalButton(onClick={ started = android.os.SystemClock.elapsedRealtime() }) {
                Text(if (result.isEmpty()) "Test delay" else "Test again")
            }
        }
    }
}

@Composable private fun Heading(title:String) {
    Text(title,style=MaterialTheme.typography.displaySmall,fontWeight=FontWeight.Bold)
}

@Composable private fun CardBlock(content:@Composable ColumnScope.()->Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape=MaterialTheme.shapes.extraLarge,color=colors.surfaceContainer,modifier=Modifier.fillMaxWidth(),
        border=if (colors.surfaceContainer==Color.Black) BorderStroke(1.dp,colors.outlineVariant) else null) {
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

@Composable private fun PalettePicker(palettes:List<Pair<String,ColorScheme>>,selected:Int,choose:(Int)->Unit) {
    CardBlock {
        Text("Colour palette",style=MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup()) {
            palettes.forEachIndexed { index,(label,preview) ->
                val checked = selected == index
                Row(Modifier.fillMaxWidth().heightIn(min=52.dp)
                    .selectable(checked,role=Role.RadioButton,onClick={choose(index)}),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    RadioButton(selected=checked,onClick=null)
                    Text(label,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement=Arrangement.spacedBy((-4).dp)) {
                        listOf(preview.primary,preview.primaryContainer,preview.tertiary).forEach { tone ->
                            Box(Modifier.size(30.dp).background(tone,RoundedCornerShape(50))
                                .border(1.dp,MaterialTheme.colorScheme.surfaceContainer,RoundedCornerShape(50)))
                        }
                    }
                }
            }
        }
        Text("Wallpaper uses your phone’s colours. Tap a palette to apply it.",style=MaterialTheme.typography.bodySmall)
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

@Composable private fun SystemMirror(controller:TvController) {
    var picker by remember { mutableStateOf(controller.availablePicker()) }
    if (picker != TvController.Picker.UNAVAILABLE) {
        Button(onClick={ picker=controller.openSystemMirroring() },modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)) {
            Text(if (picker==TvController.Picker.CAST_SETTINGS) "Open Android Cast" else "Open wireless display")
        }
    }
    Text(when (picker) {
        TvController.Picker.UNAVAILABLE -> "No system mirroring picker available. Try Wi-Fi mirroring below."
        TvController.Picker.CAST_SETTINGS -> "Android Cast may only show Google Cast devices. If your TV is missing, try Wi-Fi mirroring below."
        else -> "Enable Screen Share or Anyview Cast on your TV. Miracast requires support on both devices."
    },style=MaterialTheme.typography.bodyMedium)
}
