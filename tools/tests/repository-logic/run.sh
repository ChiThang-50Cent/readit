#!/usr/bin/env bash
# Desktop regression for pure repository selection/signature helpers.
set -euo pipefail
cd "$(dirname "$0")/../../.."
tmp=$(mktemp -d "${TMPDIR:-/tmp}/readit-repository-logic-XXXXXX")
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/src/vn/readit" "$tmp/classes"
cp app/src/main/java/vn/readit/RepositoryLogic.java \
   tools/tests/repository-logic/stubs/vn/readit/Library.java \
   tools/tests/repository-logic/test/vn/readit/RepositoryLogicTest.java "$tmp/src/vn/readit/"
javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -proc:none \
    -d "$tmp/classes" $(find "$tmp/src" -name '*.java' | sort)
java -cp "$tmp/classes" vn.readit.RepositoryLogicTest
