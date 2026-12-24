#!/usr/bin/env bash
# Desktop regressions for the data layer: chapter numbering/labels, settings merge and
# backup serialization. Uses pure-Java sources plus small test-only Android/org.json shims;
# no Android device, SDK, network or API key is used. Needs build/classes from ./build.sh for
# the resource ids.
set -euo pipefail
cd "$(dirname "$0")/../../.."
tmp=$(mktemp -d "${TMPDIR:-/tmp}/readit-data-layer-XXXXXX")
trap 'rm -rf "$tmp"' EXIT

mkdir -p "$tmp/chapters/src/vn/readit"
cp app/src/main/java/vn/readit/Chapters.java "$tmp/chapters/src/vn/readit/"
cp tools/tests/data-layer/stubs/vn/readit/Library.java \
   tools/tests/data-layer/stubs/vn/readit/Reader.java "$tmp/chapters/src/vn/readit/"
cp tools/tests/data-layer/test/vn/readit/ChaptersTest.java "$tmp/chapters/src/vn/readit/"
mkdir -p "$tmp/chapters/classes"
javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none \
    -d "$tmp/chapters/classes" $(find "$tmp/chapters/src" -name '*.java' | sort)
java -cp "$tmp/chapters/classes" vn.readit.ChaptersTest

if [[ -f tools/tests/data-layer/test/vn/readit/SettingsMergeTest.java ]]; then
    mkdir -p "$tmp/settings/src/vn/readit" "$tmp/settings/src/org/json" "$tmp/settings/classes"
    cp app/src/main/java/vn/readit/SettingsMerge.java "$tmp/settings/src/vn/readit/"
    cp tools/tests/data-layer/stubs/org/json/*.java "$tmp/settings/src/org/json/"
    cp tools/tests/data-layer/test/vn/readit/SettingsMergeTest.java "$tmp/settings/src/vn/readit/"
    javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none \
        -d "$tmp/settings/classes" $(find "$tmp/settings/src" -name '*.java' | sort)
    java -cp "$tmp/settings/classes" vn.readit.SettingsMergeTest
fi

if [[ -f tools/tests/data-layer/test/vn/readit/BackupFormatTest.java ]]; then
    mkdir -p "$tmp/backup/src/vn/readit" "$tmp/backup/src/org/json" \
             "$tmp/backup/src/android/util" "$tmp/backup/classes"
    cp app/src/main/java/vn/readit/BackupFormat.java \
       app/src/main/java/vn/readit/BackupMerge.java \
       app/src/main/java/vn/readit/Passages.java \
       build/classes/vn/readit/R.java \
       tools/tests/strings/Strings.java "$tmp/backup/src/vn/readit/"
    cp tools/tests/data-layer/stubs/org/json/*.java "$tmp/backup/src/org/json/"
    cp tools/tests/data-layer/stubs/android/util/*.java "$tmp/backup/src/android/util/"
    cp tools/tests/data-layer/test/vn/readit/BackupFormatTest.java "$tmp/backup/src/vn/readit/"
    javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none \
        -d "$tmp/backup/classes" $(find "$tmp/backup/src" -name '*.java' | sort)
    java -cp "$tmp/backup/classes" vn.readit.BackupFormatTest
fi

if [[ -f tools/tests/data-layer/test/vn/readit/VoiceCacheTest.java ]]; then
    mkdir -p "$tmp/voice/src/vn/readit" "$tmp/voice/classes"
    cp app/src/main/java/vn/readit/VoiceCache.java \
       tools/tests/data-layer/test/vn/readit/VoiceCacheTest.java "$tmp/voice/src/vn/readit/"
    javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none \
        -d "$tmp/voice/classes" $(find "$tmp/voice/src" -name '*.java' | sort)
    java -cp "$tmp/voice/classes" vn.readit.VoiceCacheTest
fi

if [[ -f tools/tests/data-layer/test/vn/readit/BackupMergeTest.java ]]; then
    mkdir -p "$tmp/merge/src/vn/readit" "$tmp/merge/classes"
    cp app/src/main/java/vn/readit/BackupMerge.java \
       app/src/main/java/vn/readit/Passages.java \
       tools/tests/data-layer/test/vn/readit/BackupMergeTest.java "$tmp/merge/src/vn/readit/"
    javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none \
        -d "$tmp/merge/classes" $(find "$tmp/merge/src" -name '*.java' | sort)
    java -cp "$tmp/merge/classes" vn.readit.BackupMergeTest
fi
