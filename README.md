# Castify

Mirror your Android phone on a compatible TV. Start with the phone app alone. The two main options work without a TV app or browser.

[Download Castify for Android 14 or later](https://github.com/Kwadwo-O/Castify/releases/latest/download/Castify.apk)

## System mirroring

Open **Wireless display** or **Android Cast** in Castify and select your TV in the system picker. For Miracast, enable Screen Share or Anyview Cast on the TV if available. Both devices must support the same protocol. Castify detects which settings screens Android exposes. An Android Cast picker alone does not confirm Miracast support.

## Mirror over Wi-Fi

1. Connect your phone and TV to the same trusted Wi-Fi network. On Hisense VIDAA, try enabling **Content Sharing** if available, then exit **Screen Sharing** and return to Home.
2. Open Castify and refresh **Mirror over Wi-Fi**. For sound, enable **Share app audio** before connecting and grant microphone permission when asked. Castify captures playback only. Tap your TV after checking its name and IP address.
3. Choose **Entire screen** in Android’s sharing prompt and approve the connection on the TV if asked.
4. Tap **Stop sharing** in Castify or the Android notification to end the stream.

The phone encodes the screen as 720p H.264 video and serves a live MPEG-TS stream to the selected TV over local HTTP. If the TV never requests the stream, Castify tries a rolling HLS playlist with short video segments kept in memory. Optional AAC audio works with apps and games that allow playback capture. If the TV rejects the stream, turn off audio and reconnect. The TV can buffer several seconds of video. Protected content may appear black.

**Picture delayed?** Settings → Wi-Fi mirroring → Low delay is on by default. It limits the direct stream queue to two frames and pads the stream toward 16 Mbps to fill byte-based TV buffers faster. On fast Wi-Fi, try **High bandwidth** and reconnect to compare a 32 Mbps target. This uses extra local bandwidth and may help TVs that buffer a fixed number of bytes. Repeated slow socket writes reduce or disable padding. If playback stutters, turn it off and reconnect. The TV may still buffer several seconds. Debug shows average throughput and peak phone queue and socket write times every five seconds during direct streaming. These exclude encoding, network delivery and TV playback.

**Measure screen delay** while mirroring Castify. Tap **Test delay**, watch the TV and tap **Seen** on your phone when **START** appears on the TV. This estimate includes your reaction time. Wait for the marker to disappear on the TV before repeating.

**TV missing?** Castify looks for DLNA renderers with an AVTransport endpoint. Some TVs only browse media libraries or advertise AirPlay. Guest network isolation can also block discovery.

**TV appears but shows no picture?** The TV must accept live MPEG-TS or HLS over HTTP. Some models only accept complete files. Sending picture means the TV is receiving data and does not confirm that its decoder displayed the screen.

## Settings and diagnostics

Choose a colour palette, theme, card shape and spacing in Settings. To troubleshoot a TV connection, enable **Show debug button** before selecting your TV. After attempting to mirror, open **Debug** on the home screen. The last 100 events include DLNA requests, HTTP status codes, UPnP errors and stream connections. Copy or clear them there. Turning debugging off clears the in-memory history.

## Optional mirroring methods

Open **More mirroring options** to use Web Cast or [Castify TV for Android TV and Google TV](https://github.com/Kwadwo-O/Castify/releases/latest/download/Castify-TV.apk). Both use a six-digit pairing code and support optional app audio. Android requests microphone permission for playback capture. Castify leaves the microphone off.

### Castify TV

1. Install `Castify-TV.apk` on an Android TV or Google TV.
2. Put the Pixel and TV on the same Wi-Fi network.
3. Open Castify on the Pixel. Enable `Share app audio` if wanted, choose `Pair with Castify TV app`, and approve Android’s screen-sharing prompt.
4. Open Castify TV and select the discovered Pixel, or enter its local IP address.
5. Check that the IP address matches the one on your phone. Enter the six-digit code within five minutes.
6. Tap `Stop sharing` on the Pixel when finished.

Castify TV discovers the sender with mDNS and receives frames over a local HTTP connection. The native receiver does not open a browser. The TV app keeps the display awake during a session.

### Web Cast

Choose Web Cast and enter the displayed local address in the TV browser. Enter the six-digit code and use the full screen button.

## Privacy

Screen streams use unencrypted local HTTP. Use trusted Wi-Fi. Live DLNA streams use a unique session URL and accept requests from the selected TV’s IP address. Stop sharing before opening sensitive content.

## Build

Use JDK 21, Android SDK platform 36 and Build Tools 35.0.0. Set ANDROID_HOME and JAVA_HOME, then run `bash build.sh` from the project root. The Gradle wrapper builds the Compose phone app and the SDK tools package the TV receiver. Both APKs go into releases/. Keep build/debug.p12 private and backed up to sign compatible updates.

## Controller

Create `TvController(activity, requestCapture)` on the main thread. The callback requests Android screen capture consent for the selected TV. See `src/Main.kt` for the foreground service handoff.

- `openSystemMirroring()` opens the available Android picker and returns the picker type or UNAVAILABLE.
- `discoverTvs()` updates the devices, scanning and discoveryError flows. Call `stopDiscovery()` when leaving the screen.
- `startScreenStream(tv)` requests sharing for a discovered TV. `stopScreenStream()` ends the local stream.
- Call `close()` when disposing the controller.
