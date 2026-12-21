#!/usr/bin/env bash
# Focused desktop regression for Turbo text chunking, NPZ validation and BPE merge checks.
# Needs build/dep/ort.jar from ./build.sh; no device, network or native library load is used.
set -euo pipefail
cd "$(dirname "$0")/../../.."
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
platform=$sdk/platforms/android-36/android.jar
ort=build/dep/ort.jar
if [[ ! -s $ort ]]; then
    echo "Run ./build.sh first (missing $ort)" >&2
    exit 1
fi
tmp=$(mktemp -d "${TMPDIR:-/tmp}/readit-turbo-XXXXXX")
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/src/vn/readit" "$tmp/classes"
cp app/src/main/java/vn/readit/Turbo.java \
   app/src/main/java/vn/readit/TurboBpe.java \
   app/src/main/java/vn/readit/TurboNpz.java \
   app/src/main/java/vn/readit/Engine.java \
   app/src/main/java/vn/readit/Voice.java \
   app/src/main/java/vn/readit/Phonemes.java \
   app/src/main/java/vn/readit/NameSound.java \
   app/src/main/java/vn/readit/Passages.java \
   tools/tests/TurboNpzTest.java \
   tools/tests/TurboTextTest.java \
   tools/tests/TurboBpeTest.java "$tmp/src/vn/readit/"
javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none \
    -classpath "$platform:$ort" -d "$tmp/classes" \
    $(find "$tmp/src" -name '*.java' | sort)
java -cp "$tmp/classes:$platform:$ort" vn.readit.TurboNpzTest
java -cp "$tmp/classes:$platform:$ort" vn.readit.TurboTextTest
java -cp "$tmp/classes:$platform:$ort" vn.readit.TurboBpeTest
