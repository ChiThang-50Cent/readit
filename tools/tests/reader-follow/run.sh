#!/usr/bin/env bash
# Focused desktop regression for Reading sentence mapping and reader follow geometry.
# Compiles the real Reading/Passages sources in a unique temp directory; no Android SDK,
# device, network or key is used.
set -euo pipefail
cd "$(dirname "$0")/../../.."
tmp=$(mktemp -d "${TMPDIR:-/tmp}/readit-reader-follow-XXXXXX")
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/src/vn/readit" "$tmp/classes"
cp app/src/main/java/vn/readit/Reading.java \
   app/src/main/java/vn/readit/Passages.java \
   tools/tests/reader-follow/ReadingFollowTest.java "$tmp/src/vn/readit/"
javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none -d "$tmp/classes" \
    $(find "$tmp/src" -name '*.java' | sort)
java -cp "$tmp/classes" vn.readit.ReadingFollowTest
