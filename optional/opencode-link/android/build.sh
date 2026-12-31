#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
: "${ANDROID_PLATFORM_JAR:?Path to API 37 android.jar}"
: "${ANDROID_BUILD_TOOLS:?Path to Android build tools}"
: "${APK_KEYSTORE:?Absolute path to your signing keystore}"
: "${APK_KEY_PASS:?Keystore password}"
: "${APK_OUTPUT:?Absolute path for the signed APK}"
: "${APK_KEY_ALIAS:=infra}"
umask 077
tool=$ANDROID_BUILD_TOOLS
build=$(mktemp -d)
trap 'find "$build" -depth -delete' EXIT
mkdir -p "$build"/{classes,generated,dex}
"$tool/aapt2" compile --dir src/main/res -o "$build/resources.zip"
"$tool/aapt2" link -I "$ANDROID_PLATFORM_JAR" --manifest src/main/AndroidManifest.xml \
    --java "$build/generated" -o "$build/resources.apk" "$build/resources.zip"
mapfile -t sources < <(find src/main/java "$build/generated" -name '*.java')
javac --release 17 -cp "$ANDROID_PLATFORM_JAR" -d "$build/classes" "${sources[@]}"
jar cf "$build/code.jar" -C "$build/classes" .
"$tool/d8" --release --min-api 33 --lib "$ANDROID_PLATFORM_JAR" --output "$build/dex" "$build/code.jar"
(cd "$build/dex" && jar uf "$build/resources.apk" classes*.dex)
"$tool/zipalign" -f 4 "$build/resources.apk" "$build/aligned.apk"
"$tool/apksigner" sign --v4-signing-enabled false --ks "$APK_KEYSTORE" --ks-key-alias "$APK_KEY_ALIAS" \
    --ks-pass env:APK_KEY_PASS --out "$APK_OUTPUT" "$build/aligned.apk"
"$tool/apksigner" verify "$APK_OUTPUT"
