#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
export PATH=${JAVA_HOME:+"$JAVA_HOME/bin:"}$sdk/build-tools/36.0.0:$PATH
platform=$sdk/platforms/android-36/android.jar
src=app/src/main
mkdir -p build/{dep,private,apk/lib}
fetch() {
    if [[ ! -s $2 ]]; then
        curl -fsSL --retry 2 "$1" -o "$2.tmp"
        mv "$2.tmp" "$2"
    fi
}
repo=https://repo.maven.apache.org/maven2
fetch "$repo/com/microsoft/onnxruntime/onnxruntime-android/1.23.2/onnxruntime-android-1.23.2.aar" build/dep/ort.aar
fetch "$repo/org/jsoup/jsoup/1.21.2/jsoup-1.21.2.jar" build/dep/jsoup.jar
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
zig cc -target aarch64-linux-gnu -O3 -fno-stack-protector -fPIC -I"$jdk/include" -I"$jdk/include/linux" \
    -c "$src/native/projection.c" -o build/projection.o
zig cc -target aarch64-linux-gnu -shared -nostdlib -Wl,-z,max-page-size=16384 -Wl,-soname,libprojection.so \
    build/projection.o -o build/apk/lib/arm64-v8a/libprojection.so
rm -rf build/classes
mkdir -p build/classes
aapt2 compile --dir "$src/res" -o build/res.zip
aapt2 link -I "$platform" --manifest "$src/AndroidManifest.xml" -A "$src/assets" --java build/classes -o build/base.apk build/res.zip
javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none -classpath "$platform:build/dep/*" -d build/classes build/classes/vn/readit/R.java "$src"/java/vn/readit/*.java
d8 --min-api 29 --lib "$platform" --output build/apk build/classes/vn/readit/*.class build/dep/{jsoup,ort}.jar
(cd build/apk && zip -q -0 -r ../base.apk lib classes*.dex)
zipalign -f -P 16 4 build/base.apk build/aligned.apk
key=build/private/debug.keystore
if [[ ! -s $key ]]; then
    keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias readit -keyalg RSA -validity 10000 -dname CN=ReadIt
fi
apksigner sign --ks "$key" --ks-pass pass:android --out build/ReadIt.apk build/aligned.apk
apksigner verify build/ReadIt.apk
echo 'build/ReadIt.apk'
