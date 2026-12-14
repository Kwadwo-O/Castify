#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
tools=${BUILD_TOOLS:-$HOME/Documents/watch/tools/android-buildtools/android-15}
platform=${ANDROID_JAR:-$HOME/Documents/watch/tools/android-platform/android-35/android.jar}
mkdir -p build/classes
"$tools/aapt2" compile --dir res -o build/resources.zip
"$tools/aapt2" link -I "$platform" --manifest AndroidManifest.xml -A assets --java build -o build/base.apk build/resources.zip
javac --release 11 -classpath "$platform" -d build/classes src/*.java build/local/castify/R.java
"$tools/d8" --min-api 34 --lib "$platform" --output build build/classes/local/castify/*.class
zip -qj build/base.apk build/classes.dex
"$tools/zipalign" -f 4 build/base.apk build/aligned.apk
umask 077
if [ ! -f build/debug.p12 ]; then
  keytool -genkeypair -keystore build/debug.p12 -storepass android -alias castify -keyalg RSA -validity 10000 -dname CN=Castify
fi
"$tools/apksigner" sign --ks build/debug.p12 --ks-pass pass:android --out Castify.apk build/aligned.apk
"$tools/apksigner" verify Castify.apk
