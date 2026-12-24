#!/usr/bin/env bash
# Desktop regression for screen-independent Reader display formatting, in both app languages.
# Needs build/classes from ./build.sh for the resource ids.
set -euo pipefail
cd "$(dirname "$0")/../../.."
tmp=$(mktemp -d "${TMPDIR:-/tmp}/readit-reader-format-XXXXXX")
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/src/vn/readit" "$tmp/src/org/json" "$tmp/classes"
cp app/src/main/java/vn/readit/ReaderFormat.java \
   app/src/main/java/vn/readit/Reading.java \
   app/src/main/java/vn/readit/Passages.java \
   app/src/main/java/vn/readit/Language.java \
   build/classes/vn/readit/R.java \
   tools/tests/strings/Strings.java "$tmp/src/vn/readit/"
cp tools/tests/reader-format/stubs/vn/readit/Library.java \
   tools/tests/reader-format/test/vn/readit/ReaderFormatTest.java "$tmp/src/vn/readit/"
cp tools/tests/data-layer/stubs/org/json/*.java "$tmp/src/org/json/"
javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none \
    -d "$tmp/classes" $(find "$tmp/src" -name '*.java' | sort)
java -cp "$tmp/classes" vn.readit.ReaderFormatTest
