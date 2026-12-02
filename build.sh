#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_SDK:?Set ANDROID_SDK}"
: "${JAVA_HOME:?Set JAVA_HOME}"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_SDK/build-tools/30.0.3"
AJ="$ANDROID_SDK/platforms/android-28/android.jar"
rm -rf build
mkdir -p build/gen build/classes build/dex
"$BT/aapt" package -f -m -J build/gen -M AndroidManifest.xml -S res -I "$AJ"
find src build/gen -name '*.java' > build/sources.txt
"$JAVA_HOME/bin/javac" -encoding UTF-8 --release 8 -cp "$AJ" -d build/classes @build/sources.txt
find build/classes -name '*.class' > build/classes.txt
"$JAVA_HOME/bin/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 10 --lib "$AJ" --output build/dex @build/classes.txt
"$BT/aapt" package -f -M AndroidManifest.xml -S res -I "$AJ" -F build/unsigned-unaligned.apk
(cd build/dex && "$BT/aapt" add ../unsigned-unaligned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned-unaligned.apk build/unsigned.apk
if [ ! -f "${ALPHASHARE_KEYSTORE:-signing-key.jks}" ]; then
 "$JAVA_HOME/bin/keytool" -genkeypair -keystore "${ALPHASHARE_KEYSTORE:-signing-key.jks}" -alias alphashare -keyalg RSA -keysize 2048 -validity 10000 -storepass android -keypass android -dname 'CN=Alpha Share Development'
fi
"$BT/apksigner" sign --ks "${ALPHASHARE_KEYSTORE:-signing-key.jks}" --ks-key-alias alphashare --ks-pass pass:android --key-pass pass:android --min-sdk-version 10 --v1-signing-enabled true --v2-signing-enabled false --v3-signing-enabled false --out AlphaShare.apk build/unsigned.apk
"$BT/apksigner" verify --verbose --min-sdk-version 10 AlphaShare.apk
"$BT/aapt" dump badging AlphaShare.apk
