#!/bin/sh
# Builds probe.apk without Gradle. Needs SDK build-tools and a platform android.jar:
#   BT=/path/to/build-tools/36.0.0 (34 crashes on classes from JDK 21)  PLATFORM=/path/to/platforms/android-30  ./build.sh
set -e
cd "$(dirname "$0")"
: "${BT:?set BT to the build-tools directory}" "${PLATFORM:?set PLATFORM to the platform directory}"
rm -rf build && mkdir -p build/gen build/classes build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$PLATFORM/android.jar" --manifest AndroidManifest.xml --java build/gen build/res.zip
javac -nowarn -source 8 -target 8 -cp "$PLATFORM/android.jar" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --lib "$PLATFORM/android.jar" --min-api 29 --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
[ -f build-key.jks ] || keytool -genkeypair -keystore build-key.jks -storepass android -keypass android \
  -alias key -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Subtitle Test"
"$BT/apksigner" sign --v2-signing-enabled true --v3-signing-enabled true --ks build-key.jks --ks-pass pass:android --out build/SubtitleTest.apk build/aligned.apk
"$BT/apksigner" verify build/SubtitleTest.apk && ls -la build/SubtitleTest.apk
