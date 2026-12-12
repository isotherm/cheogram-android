#!/bin/bash
set -eu
cd "$(dirname "$0")"
sdk=/opt/android-sdk
bt="$sdk/build-tools/35.0.0"
ndk=/opt/android-ndk-r23b/toolchains/llvm/prebuilt/linux-x86_64
mkdir -p build/classes build/dex build/lib/arm64-v8a build/abi_include
python3 - <<'PY'
import zipfile,pathlib,hashlib
p=next((pathlib.Path.home()/'.gradle/caches/modules-2/files-2.1/im.conversations.webrtc/webrtc-android/129.0.0').glob('*/*.aar'))
assert hashlib.sha1(p.read_bytes()).hexdigest()=='65f5fa0dc7059dce71f3570f8035126d07ffaf53'
z=zipfile.ZipFile(p)
pathlib.Path('build/webrtc.jar').write_bytes(z.read('libs/libwebrtc.jar'))
pathlib.Path('build/lib/arm64-v8a/libjingle_peerconnection_so.so').write_bytes(z.read('jni/arm64-v8a/libjingle_peerconnection_so.so'))
PY
python3 ../build_native.py build/lib/arm64-v8a
javac -source 8 -target 8 -cp "$sdk/platforms/android-29/android.jar:build/webrtc.jar" -d build/classes ProbeActivity.java ../../src/main/java/eu/siacs/conversations/sip/NativeG711Hooks.java
jar cf build/classes.jar -C build/classes .
"$bt/d8" --lib "$sdk/platforms/android-29/android.jar" --min-api 24 --output build/dex build/classes.jar build/webrtc.jar
"$bt/aapt" package -f -M AndroidManifest.xml -I "$sdk/platforms/android-29/android.jar" -F build/unsigned.apk
cp build/unsigned.apk build/with-dex.apk
(cd build/dex && zip -q -u ../with-dex.apk classes.dex)
(cd build && zip -q -u with-dex.apk lib/arm64-v8a/*.so)
"$bt/zipalign" -f 4 build/with-dex.apk build/aligned.apk
"$bt/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android --out build/g711probe.apk build/aligned.apk
