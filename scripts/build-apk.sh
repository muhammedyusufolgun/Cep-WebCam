#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
: "${SDK:?Set ANDROID_SDK_ROOT to the Android SDK path}"
BT="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/35.0.0}"
ANDROID_JAR="${ANDROID_PLATFORM_JAR:-$SDK/platforms/android-35/android.jar}"
BUILD=out
rm -rf "$BUILD"
mkdir -p "$BUILD/generated" "$BUILD/classes" "$BUILD/dex" "$BUILD/test"
"$BT/aapt2" compile --dir res -o "$BUILD/resources.zip"
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest AndroidManifest.xml --java "$BUILD/generated" -o "$BUILD/base.apk" "$BUILD/resources.zip"
mapfile -t SRC < <(find src "$BUILD/generated" -name '*.java' -print)
if [[ -n "${ECJ_JAR:-}" ]]; then
  java -jar "$ECJ_JAR" -1.8 -encoding UTF-8 -bootclasspath "$ANDROID_JAR:$BT/core-lambda-stubs.jar" -nowarn -d "$BUILD/classes" "${SRC[@]}"
else
  javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR:$BT/core-lambda-stubs.jar" -d "$BUILD/classes" "${SRC[@]}"
fi
mapfile -t CLS < <(find "$BUILD/classes" -name '*.class' -print)
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --min-api 23 --lib "$ANDROID_JAR" --output "$BUILD/dex" "${CLS[@]}"
cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
(cd "$BUILD/dex" && zip -q -j ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
if [[ -n "${SIGNING_KEYSTORE_BASE64:-}" ]]; then
  : "${SIGNING_STORE_PASSWORD:?Signing password is required}"
  : "${SIGNING_KEY_ALIAS:?Signing alias is required}"
  umask 077
  printf '%s' "$SIGNING_KEYSTORE_BASE64" | base64 --decode > "$BUILD/signing.p12"
else
  umask 077
  SIGNING_STORE_PASSWORD="$(openssl rand -hex 20)"
  SIGNING_KEY_ALIAS=cepwebcam
  export SIGNING_STORE_PASSWORD
  keytool -genkeypair -alias "$SIGNING_KEY_ALIAS" -keyalg RSA -keysize 3072 -validity 10000 -keystore "$BUILD/signing.p12" -storetype PKCS12 -storepass:env SIGNING_STORE_PASSWORD -dname "CN=Cep WebCam, O=Olgun, C=TR" >/dev/null
  echo "A temporary test signing key was generated; updates require a persistent signing key."
fi
KEY_PASS="${SIGNING_KEY_PASSWORD:-$SIGNING_STORE_PASSWORD}"
export KEY_PASS SIGNING_STORE_PASSWORD
java -jar "$BT/lib/apksigner.jar" sign --ks "$BUILD/signing.p12" --ks-pass env:SIGNING_STORE_PASSWORD --ks-key-alias "$SIGNING_KEY_ALIAS" --key-pass env:KEY_PASS --out "$BUILD/Cep-WebCam.apk" "$BUILD/aligned.apk"
java -jar "$BT/lib/apksigner.jar" verify --verbose --print-certs "$BUILD/Cep-WebCam.apk"
"$BT/zipalign" -c 4 "$BUILD/Cep-WebCam.apk"
if [[ -n "${ECJ_JAR:-}" ]]; then
  java -jar "$ECJ_JAR" -21 -encoding UTF-8 -d "$BUILD/test" src/tr/olgun/cepwebcam/{Nv21,LocalNetwork,PairRequest,DigestAuth,RtpJpeg,OnvifSoap,NativeCameraServer}.java tests/CoreTest.java tests/NativeCameraTest.java
else
  javac -encoding UTF-8 -d "$BUILD/test" src/tr/olgun/cepwebcam/{Nv21,LocalNetwork,PairRequest,DigestAuth,RtpJpeg,OnvifSoap,NativeCameraServer}.java tests/CoreTest.java tests/NativeCameraTest.java
fi
java -cp "$BUILD/test" tr.olgun.cepwebcam.CoreTest
java -Djava.awt.headless=true -cp "$BUILD/test" tr.olgun.cepwebcam.NativeCameraTest
sha256sum "$BUILD/Cep-WebCam.apk" > "$BUILD/Cep-WebCam.apk.sha256"
rm -f "$BUILD/signing.p12"
