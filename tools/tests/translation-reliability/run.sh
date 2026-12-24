#!/usr/bin/env bash
# Focused desktop regression for Translator passage retry/persistence rules.
# Compiles the real Translator/TranslationCheck/ErrorCodes/Passages sources against small in-memory stubs in a
# unique temp directory. No Android device, Android SDK, network, key or Gemini request is used.
# Needs build/classes from ./build.sh for the resource ids.
set -euo pipefail
cd "$(dirname "$0")/../../.."
tmp=$(mktemp -d "${TMPDIR:-/tmp}/readit-translation-reliability-XXXXXX")
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/src" "$tmp/classes"
cp app/src/main/java/vn/readit/Translator.java \
   app/src/main/java/vn/readit/BudgetInput.java \
   app/src/main/java/vn/readit/ErrorCodes.java \
   app/src/main/java/vn/readit/TranslationCheck.java \
   app/src/main/java/vn/readit/Passages.java \
   build/classes/vn/readit/R.java \
   tools/tests/strings/Strings.java "$tmp/src/"
cp -R tools/tests/translation-reliability/stubs/. "$tmp/src/"
cp -R tools/tests/translation-reliability/test/. "$tmp/src/"
javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none -d "$tmp/classes" \
    $(find "$tmp/src" -name '*.java' | sort)
java -cp "$tmp/classes" vn.readit.TranslationReliabilityTest
