#!/bin/bash
# Builds the tester with the Android SDK tools directly, so it needs no Gradle and no downloads.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/36.0.0"
JAR="$SDK/platforms/android-36/android.jar"
rm -rf build && mkdir -p build/classes build/check build/dex

javac -encoding UTF-8 --release 11 -d build/check src/dev/bakizero/alerttester/AlertParser.java test/dev/bakizero/alerttester/*.java
java -Dfile.encoding=UTF-8 -cp build/check dev.bakizero.alerttester.AlertParserCheck

javac -encoding UTF-8 --release 11 -classpath "$JAR" -d build/classes src/dev/bakizero/alerttester/*.java
"$BT/d8" --min-api 30 --lib "$JAR" --output build/dex $(find build/classes -name '*.class')
"$BT/aapt2" link -o build/raw.apk -I "$JAR" --manifest AndroidManifest.xml \
  --min-sdk-version 30 --target-sdk-version 34 --version-code 1 --version-name 0.1
(cd build/dex && zip -q ../raw.apk classes.dex)
"$BT/zipalign" -f -p 4 build/raw.apk build/aligned.apk
# Throwaway debug key, kept out of git. Keep the file so reinstalls keep the same signature.
KEY="debug.keystore"
[ -f "$KEY" ] || keytool -genkeypair -keystore "$KEY" -storepass android -keypass android -alias debug \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug" >/dev/null 2>&1
"$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --out build/alert-tester.apk build/aligned.apk
"$BT/apksigner" verify build/alert-tester.apk
echo "built build/alert-tester.apk"
