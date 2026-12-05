#!/usr/bin/env sh
# One command: compile -> tests -> sample portfolio -> 50k-bond benchmark -> summary.
# Needs only a JDK 17+ (javac + java). No Maven/Gradle, no downloads, no network.
set -eu
cd "$(dirname "$0")"
if ! command -v javac >/dev/null 2>&1; then
  echo "ERROR: 'javac' not found. Install a JDK 17 or newer (e.g. Temurin) and re-run." >&2
  exit 127
fi
rm -rf out && mkdir -p out
find src tests -name '*.java' > out/sources.txt
javac --release 17 -encoding UTF-8 -Xlint:all -d out @out/sources.txt
exec java -cp out com.yubi.bond.Main "$@"
