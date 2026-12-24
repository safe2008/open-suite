#!/usr/bin/env bash
# Start the Web App: Open Suite in your own browser. ./run-web.sh --help lists the options.
set -euo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
# The pinned portable JDK when present, as run.sh does.
if [ -x "$DIR/jdk/bin/java" ]; then export PATH="$DIR/jdk/bin:$PATH"; fi
if [ ! -f "$DIR/dist/opensuite.jar" ]; then
    echo "dist/opensuite.jar not found. Build it first:  ./build.sh" >&2
    exit 1
fi
exec java -XX:MaxRAMPercentage=50 -cp "$DIR/dist/opensuite.jar" opensuite.web.WebMain "$@"
