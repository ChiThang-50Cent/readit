#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
export PATH=${JAVA_HOME:+"$JAVA_HOME/bin:"}$sdk/build-tools/36.0.0:$PATH
platform=$sdk/platforms/android-36/android.jar
src=app/src/main
mkdir -p build/{dep,private,apk/lib}
sha256_file() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    else
        shasum -a 256 "$1" | awk '{print $1}'
    fi
}
fetch() {
    local url=$1 dest=$2 expected=$3
    if [[ -s $dest && $(sha256_file "$dest") == "$expected" ]]; then
        return
    fi
    rm -f "$dest" "$dest.tmp"
    curl -fsSL --retry 2 "$url" -o "$dest.tmp"
    local actual
    actual=$(sha256_file "$dest.tmp")
    if [[ $actual != "$expected" ]]; then
        rm -f "$dest.tmp"
        echo "SHA-256 mismatch for $url: expected $expected, got $actual" >&2
        exit 1
    fi
    mv "$dest.tmp" "$dest"
}
repo=https://repo.maven.apache.org/maven2
fetch "$repo/com/microsoft/onnxruntime/onnxruntime-android/1.23.2/onnxruntime-android-1.23.2.aar" \
    build/dep/ort.aar 82048d1f462218adae4ba76477089ab0ba76093d84f733540066db1a8ba6b827
fetch "$repo/org/jsoup/jsoup/1.21.2/jsoup-1.21.2.jar" \
    build/dep/jsoup.jar f05496e255734759f0d4b5632da7b24f81313147c78c69e90ad045d096191344
if [[ ! -s $src/assets/g2p.tsv.gz || ! -s $src/assets/g2p-en.bin.gz \
        || $src/assets/g2p.tsv.gz -ot tools/phonemes.py \
        || $src/assets/g2p-en.bin.gz -ot tools/phonemes.py ]]; then
    python3 tools/phonemes.py
fi
unzip -p build/dep/ort.aar classes.jar >build/dep/ort.jar
for abi in arm64-v8a; do
    mkdir -p "build/apk/lib/$abi"
    unzip -joq build/dep/ort.aar "jni/$abi/*.so" -d "build/apk/lib/$abi"
done
jdk=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}
# Zig has no bundled Android libc headers; the JDK jni.h only needs these two shims, while
# the native object itself calls no libc functions and links with --no-undefined.
compat=build/native-compat
mkdir -p "$compat"
printf '#ifndef NULL\n#define NULL ((void*)0)\n#endif\n' > "$compat/stdio.h"
printf 'typedef __builtin_va_list va_list;\n' > "$compat/stdarg.h"
native_target=${READIT_NATIVE_TARGET:-aarch64-linux-android}
native_cflags=(-O3 -fstack-protector-strong -fPIC
    -I"$compat" -I"$jdk/include" -I"$jdk/include/linux")
zig cc -target "$native_target" "${native_cflags[@]}" \
    -c "$src/native/projection.c" -o build/projection.o
zig cc -target "$native_target" -shared -nostdlib -Wl,-z,defs -Wl,--no-undefined \
    -Wl,-z,max-page-size=16384 -Wl,-soname,libprojection.so \
    build/projection.o -o build/apk/lib/arm64-v8a/libprojection.so
rm -rf build/classes
mkdir -p build/classes
aapt2 compile --dir "$src/res" -o build/res.zip
aapt2 link -I "$platform" --manifest "$src/AndroidManifest.xml" -A "$src/assets" --java build/classes -o build/base.apk build/res.zip
javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none -classpath "$platform:build/dep/*" -d build/classes build/classes/vn/readit/R.java "$src"/java/vn/readit/*.java
d8 --min-api 29 --lib "$platform" --output build/apk build/classes/vn/readit/*.class build/dep/{jsoup,ort}.jar
(cd build/apk && zip -q -0 -r ../base.apk lib classes*.dex)
zipalign -f -P 16 4 build/base.apk build/aligned.apk
if [[ ${RELEASE:-0} == 1 ]]; then
    : "${READIT_KEYSTORE:?READIT_KEYSTORE is required for RELEASE=1}"
    : "${READIT_STORE_PASSWORD:?READIT_STORE_PASSWORD is required for RELEASE=1}"
    : "${READIT_KEY_PASSWORD:?READIT_KEY_PASSWORD is required for RELEASE=1}"
    : "${READIT_KEY_ALIAS:?READIT_KEY_ALIAS is required for RELEASE=1}"
    if [[ ! -s $READIT_KEYSTORE ]]; then
        echo "READIT_KEYSTORE does not exist or is empty: $READIT_KEYSTORE" >&2
        exit 1
    fi
    apksigner sign --ks "$READIT_KEYSTORE" \
        --ks-pass env:READIT_STORE_PASSWORD \
        --key-pass env:READIT_KEY_PASSWORD \
        --ks-key-alias "$READIT_KEY_ALIAS" \
        --out build/ReadIt.apk build/aligned.apk
else
    key=build/private/debug.keystore
    if [[ ! -s $key ]]; then
        keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias readit -keyalg RSA -validity 10000 -dname CN=ReadIt
    fi
    apksigner sign --ks "$key" --ks-pass pass:android --out build/ReadIt.apk build/aligned.apk
fi
apksigner verify build/ReadIt.apk
echo 'build/ReadIt.apk'
