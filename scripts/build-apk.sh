#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
: "${SDK:?Set ANDROID_SDK_ROOT to the Android SDK path}"
BT="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/35.0.0}"
ANDROID_JAR="${ANDROID_PLATFORM_JAR:-$SDK/platforms/android-35/android.jar}"
BUILD=out
rm -rf "$BUILD"
mkdir -p "$BUILD/generated" "$BUILD/classes" "$BUILD/dex" "$BUILD/test" "$BUILD/package/assets" "$BUILD/package/lib" deps
# Build-time only downloads; pinned digests. At runtime, the model and LiteRT are in the APK.
fetch_verified(){
    local file="$1" url="$2" digest="$3"
    if [[ ! -f "$file" ]]; then
        curl --fail --location --retry 3 --proto '=https' -o "$file.tmp" "$url"
        mv "$file.tmp" "$file"
    fi
    printf '%s  %s\n' "$digest" "$file" | sha256sum -c -
}
fetch_verified deps/selfie_segmenter.tflite https://storage.googleapis.com/mediapipe-models/image_segmenter/selfie_segmenter/float16/1/selfie_segmenter.tflite 191ac9529ae506ee0beefa6b2c945a172dab9d07d1e802a290a4e4038226658b
fetch_verified deps/litert-1.4.1.aar https://dl.google.com/dl/android/maven2/com/google/ai/edge/litert/litert/1.4.1/litert-1.4.1.aar 815ef39f7d40f579adda1c7bcb7ce090685fb286777ffd8283f33202f67da1b4
fetch_verified deps/litert-api-1.4.1.aar https://dl.google.com/dl/android/maven2/com/google/ai/edge/litert/litert-api/1.4.1/litert-api-1.4.1.aar ce5f6cc1924f0b9eb0fc339e0d3a3e6c9d041b9deb5e99f800fd6a42150f1875
for dep in litert litert-api; do
    unzip -p "deps/$dep-1.4.1.aar" classes.jar > "$BUILD/$dep.jar"
done
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    mkdir -p "$BUILD/package/lib/$abi"
    unzip -p deps/litert-1.4.1.aar "jni/$abi/libtensorflowlite_jni.so" > "$BUILD/package/lib/$abi/libtensorflowlite_jni.so"
done
unzip -p deps/litert-1.4.1.aar LICENSE > "$BUILD/package/assets/LiteRT-LICENSE.txt"
cp deps/selfie_segmenter.tflite "$BUILD/package/assets/"
cp MODEL-NOTICE.txt "$BUILD/package/assets/"
JARS="$BUILD/litert.jar:$BUILD/litert-api.jar"
"$BT/aapt2" compile --dir res -o "$BUILD/resources.zip"
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest AndroidManifest.xml --java "$BUILD/generated" -o "$BUILD/base.apk" "$BUILD/resources.zip"
mapfile -t SRC < <(find src "$BUILD/generated" -name '*.java' -print)
if [[ -n "${ECJ_JAR:-}" ]]; then
  java -jar "$ECJ_JAR" -1.8 -encoding UTF-8 -bootclasspath "$ANDROID_JAR:$BT/core-lambda-stubs.jar" -nowarn -classpath "$JARS" -d "$BUILD/classes" "${SRC[@]}"
else
  javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR:$BT/core-lambda-stubs.jar" -classpath "$JARS" -d "$BUILD/classes" "${SRC[@]}"
fi
mapfile -t CLS < <(find "$BUILD/classes" -name '*.class' -print)
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --min-api 23 --lib "$ANDROID_JAR" --output "$BUILD/dex" "${CLS[@]}" "$BUILD/litert.jar" "$BUILD/litert-api.jar"
cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
(cd "$BUILD/dex" && zip -q -j ../unsigned.apk classes.dex)
(cd "$BUILD/package" && zip -q -r ../unsigned.apk assets lib)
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
# A network-camera server requires INTERNET for local sockets; only these runtime permissions are expected.
permissions="$("$BT/aapt2" dump permissions "$BUILD/Cep-WebCam.apk")"
if grep 'uses-permission:' <<<"$permissions" | grep -Ev "name='android.permission.(CAMERA|INTERNET|ACCESS_NETWORK_STATE|ACCESS_WIFI_STATE|CHANGE_WIFI_MULTICAST_STATE)'$"; then
  echo "Unexpected runtime permission" >&2; exit 1
fi
if [[ -n "${ECJ_JAR:-}" ]]; then
  java -jar "$ECJ_JAR" -21 -encoding UTF-8 -d "$BUILD/test" src/tr/olgun/cepwebcam/{LiveVideo,Nv21,BackgroundMask,CredentialRules,UsbPolicy,LocalNetwork,PairRequest,DigestAuth,WsUsernameToken,RtpJpeg,RtpAvc,OnvifSoap,NativeCameraServer}.java tests/CoreTest.java tests/NativeCameraTest.java tests/AvcStreamTest.java
else
  javac -encoding UTF-8 -d "$BUILD/test" src/tr/olgun/cepwebcam/{LiveVideo,Nv21,BackgroundMask,CredentialRules,UsbPolicy,LocalNetwork,PairRequest,DigestAuth,WsUsernameToken,RtpJpeg,RtpAvc,OnvifSoap,NativeCameraServer}.java tests/CoreTest.java tests/NativeCameraTest.java tests/AvcStreamTest.java
fi
java -cp "$BUILD/test" tr.olgun.cepwebcam.CoreTest
java -Djava.awt.headless=true -cp "$BUILD/test" tr.olgun.cepwebcam.NativeCameraTest
if command -v ffmpeg >/dev/null 2>&1; then
  java -Djava.awt.headless=true -cp "$BUILD/test" tr.olgun.cepwebcam.AvcStreamTest "$BUILD/avctest"
else
  echo "FFmpeg unavailable — decoder integration test skipped."
fi
sha256sum "$BUILD/Cep-WebCam.apk" > "$BUILD/Cep-WebCam.apk.sha256"
rm -f "$BUILD/signing.p12"

