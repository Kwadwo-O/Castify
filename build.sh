#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
tools=${BUILD_TOOLS:-${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools/35.0.0}
platform=${ANDROID_JAR:-${ANDROID_HOME:-$HOME/Android/Sdk}/platforms/android-36/android.jar}
mkdir -p build releases
"$tools/aapt2" compile --dir res -o build/resources.zip
if [ ! -f build/debug.p12 ]; then
  (umask 077; keytool -genkeypair -keystore build/debug.p12 -storepass android -alias castify -keyalg RSA -validity 10000 -dname CN=Castify)
fi
package_app() {
  local name=$1 manifest=$2 source=$3 package=$4 api=$5 dir=build/$1
  shift 5
  mkdir -p "$dir/classes"
  "$tools/aapt2" link -I "$platform" --manifest "$manifest" "$@" --java "$dir" -o "$dir/base.apk" build/resources.zip
  javac --release 11 -classpath "$platform" -d "$dir/classes" "$source"/*.java "$dir/$package/R.java"
  "$tools/d8" --min-api "$api" --lib "$platform" --output "$dir" "$dir/classes/$package"/*.class
  zip -qj "$dir/base.apk" "$dir/classes.dex"
  "$tools/zipalign" -f 4 "$dir/base.apk" "$dir/aligned.apk"
  "$tools/apksigner" sign --ks build/debug.p12 --ks-pass pass:android --v4-signing-enabled false --out "releases/$name.apk" "$dir/aligned.apk"
  "$tools/apksigner" verify "releases/$name.apk"
}
./gradlew --max-workers=4 assembleRelease
"$tools/apksigner" sign --ks build/debug.p12 --ks-pass pass:android --v4-signing-enabled false --out releases/Castify.apk build/phone/outputs/apk/release/Castify-release-unsigned.apk
"$tools/apksigner" verify releases/Castify.apk
package_app Castify-TV tv/AndroidManifest.xml tv local/castify/tv 26
