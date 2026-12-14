# Castify

Castify is a Pixel screen-casting app that sends the phone display directly over the local network. It does not require Chromecast, Google Cast, a cloud account, or a website on the TV for the native receiver path.

## Downloads

Install the APK that matches your setup from [`releases/`](releases/).

- [`Castify.apk`](releases/Castify.apk) is the Pixel sender.
- [`Castify-TV.apk`](releases/Castify-TV.apk) is the native Android TV / Google TV receiver.

The Web Cast option remains available for TVs that cannot install Castify TV. It runs a small local receiver on the Pixel and uses the TV browser as an optional fallback.

## Native TV casting

1. Install `Castify-TV.apk` on an Android TV or Google TV.
2. Put the Pixel and TV on the same Wi-Fi network.
3. Open Castify on the Pixel and choose `Cast to TV`.
4. Open Castify TV and select the discovered Pixel, or enter its local IP address.
5. Enter the six-digit code shown by Castify.

Castify TV discovers the sender with mDNS and receives frames over a local HTTP connection. The native receiver does not open a browser. The TV app keeps the display awake during a session.

## Web Cast fallback

Tap `Web Cast` in Castify when the TV cannot install an Android app. Open the displayed local address in the TV browser and enter the six-digit code. Tap the picture on the TV to request full screen.

## Audio

Castify can capture supported media and game playback audio through Android's playback-capture API. Enable `Share app audio` before starting a session. Android may block capture for apps that disable playback capture or use protected media. Castify does not upload or save microphone recordings.

## Compatibility

- Pixel sender requires Android 14 or newer in this build.
- Castify TV targets Android TV and Google TV devices running Android 8 or newer.
- Native Android TV casting is a Castify protocol and does not make Castify compatible with Miracast, Samsung Smart View, or Xiaomi Cast receivers.
- Miracast and vendor receiver support requires receiver-specific protocols and permissions that are not exposed as a general-purpose app API on current Pixel builds.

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
