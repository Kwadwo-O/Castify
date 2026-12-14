# Castify

Castify is a Pixel screen-casting app that sends the phone display directly over the local network. It does not require Chromecast, Google Cast, a cloud account, or a website on the TV for the native receiver path.

## Downloads

For browser-free casting, install both apps from the [v1.1 release](https://github.com/Kwadwo-O/Castify/releases/tag/v1.1). Web Cast only needs the phone app.

- [Download Castify for Pixel](https://github.com/Kwadwo-O/Castify/releases/download/v1.1/Castify.apk) · Android 14 or later
- [Download Castify TV](https://github.com/Kwadwo-O/Castify/releases/download/v1.1/Castify-TV.apk) · Android TV or Google TV 8 or later

The Web Cast option remains available for TVs that cannot install Castify TV. It runs a small local receiver on the Pixel and uses the TV browser as an optional fallback.

## Native TV casting

1. Install `Castify-TV.apk` on an Android TV or Google TV.
2. Put the Pixel and TV on the same Wi-Fi network.
3. Open Castify on the Pixel. Enable `Share app audio` if wanted, choose `Cast to TV`, and approve Android’s screen-sharing prompt.
4. Open Castify TV and select the discovered Pixel, or enter its local IP address.
5. Check that the IP address matches the one on your phone. Enter the six-digit code within five minutes.
6. Tap `Stop sharing` on the Pixel when finished.

Castify TV discovers the sender with mDNS and receives frames over a local HTTP connection. The native receiver does not open a browser. The TV app keeps the display awake during a session.

## Web Cast fallback

Tap `Web Cast` in Castify when the TV cannot install an Android app. Open the displayed local address in the TV browser and enter the six-digit code. Tap the picture on the TV to request full screen.

## Audio

Android asks for microphone permission to capture playback. Castify captures supported app and game audio only. It leaves the microphone off. Playback audio may include media from other apps even when you share a single app window.

## Compatibility

- Pixel sender requires Android 14 or newer in this build.
- Castify TV targets Android TV and Google TV devices running Android 8 or newer.
- Native Android TV casting is a Castify protocol and does not make Castify compatible with Miracast, Samsung Smart View, or Xiaomi Cast receivers.

## Troubleshooting

| Symptom | What to try |
| --- | --- |
| Phone missing on TV | Enter the phone’s displayed IPv4 address manually. Guest Wi-Fi can block connections between devices. |
| Code rejected or session expired | Stop sharing and start again for a fresh code. Only one receiver can pair per session. |
| Black picture or missing audio | Try an unprotected local video. Some apps block screen or audio capture. For Web Cast, the TV browser also needs Web Audio support. |
| Picture lags | Move closer to the router. This build sends JPEG frames at up to about 10 fps, so fast motion can look choppy. |

## Privacy and network security

The sender, receiver, pairing code, screen frames, and optional playback audio stay on the local network. The current transport uses unencrypted local HTTP. Use a trusted Wi-Fi network and stop sharing when finished. Pairing is limited to five attempts and sessions expire when the receiver is idle.

## Build

The project uses the Android SDK command-line tools and does not require Gradle for this minimal build.

```bash
BUILD_TOOLS="$ANDROID_HOME/build-tools/35.0.0" \
ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar" \
bash build.sh
```

Build outputs are written to `releases/`.
