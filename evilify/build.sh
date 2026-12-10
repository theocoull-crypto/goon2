#!/usr/bin/env bash
# Builds dist/evilify.apk without Gradle.
# Needs (Ubuntu): apt-get install aapt apksigner zipalign dalvik-exchange android-sdk-platform-23 espeak-ng ffmpeg
set -euo pipefail
cd "$(dirname "$0")"

ANDROID_JAR=/usr/lib/android-sdk/platforms/android-23/android.jar
B=build
rm -rf "$B" && mkdir -p "$B"/{gen,classes,assets} dist

[ -f www/audio/oh_my_god.mp3 ] || python3 tools/gen_songs.py
[ -f www/art/logo.png ] || python3 tools/gen_art.py
cp -r www "$B/assets/www"

aapt package -f -m -J "$B/gen" -M android/AndroidManifest.xml -S android/res -A "$B/assets" \
  -I "$ANDROID_JAR" -F "$B/unsigned.apk"
javac -nowarn --release 8 -classpath "$ANDROID_JAR" -d "$B/classes" \
  $(find android/src "$B/gen" -name '*.java') 2>&1 | grep -v "^warning: \[options\]" || true
dalvik-exchange --dex --output="$B/classes.dex" "$B/classes"
(cd "$B" && aapt add unsigned.apk classes.dex >/dev/null)
zipalign -f 4 "$B/unsigned.apk" "$B/aligned.apk"

KS=android/evilify.keystore
[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass evilify -keypass evilify -alias evilify \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Evilify" >/dev/null 2>&1
apksigner sign --ks "$KS" --ks-pass pass:evilify --key-pass pass:evilify --out dist/evilify.apk "$B/aligned.apk"
apksigner verify dist/evilify.apk
echo "built dist/evilify.apk ($(du -h dist/evilify.apk | cut -f1))"
