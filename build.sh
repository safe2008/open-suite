#!/usr/bin/env bash
set -euo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$DIR"
# Prefer the pinned portable JDK (fetch-jdk.sh) when present, so the dev build
# matches the toolchain the release and AppImage use. Falls back to the system
# JDK if jdk/ is absent.
if [ -x "$DIR/jdk/bin/javac" ]; then
    export JAVA_HOME="$DIR/jdk"
    export PATH="$DIR/jdk/bin:$PATH"
fi
# Start from an empty build/ so nothing left by an earlier build or by the
# AppImage packaging (its runtime and staging directories live under build/)
# is packed into the jar.
rm -rf build && mkdir -p build dist
# The engine's gate add-on is built from engine-addon/ whenever an engine is here to build it against.
if ls engine/zap-*.jar >/dev/null 2>&1; then tools/build-gate.sh engine; fi
# Java's class path is joined with ";" on Windows (Git Bash there) and ":" elsewhere.
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) S=';' ;; *) S=':' ;; esac
echo "Compiling..."
SRCS=(); while IFS= read -r f; do SRCS+=("$f"); done < <(find src -name '*.java')
javac -d build -cp "lib/*${S}build" "${SRCS[@]}"
echo "Copying resources..."
mkdir -p build/opensuite/ui/icons
cp src/opensuite/ui/icons/*.png build/opensuite/ui/icons/ 2>/dev/null || true
mkdir -p build/opensuite/intruder/sqli
cp src/opensuite/intruder/sqli/*.txt build/opensuite/intruder/sqli/
mkdir -p build/opensuite/intruder/lists
cp src/opensuite/intruder/lists/*.txt build/opensuite/intruder/lists/
mkdir -p build/opensuite/proxy/addons
cp -r src/opensuite/proxy/addons/. build/opensuite/proxy/addons/
# The Web App's pages. Only building them needs Node; without it, or when that fails, the desktop is built as always.
if command -v npm >/dev/null 2>&1; then
    echo "Building the Web App's pages..."
    if (cd web && { [ -d node_modules ] || npm ci --no-audit --no-fund; } && npm run --silent build); then
        mkdir -p build/opensuite/web/static
        cp -r web/dist/. build/opensuite/web/static/
    else
        echo "The Web App's pages could not be built, so the Web App is left out of this build. It needs Node 22.12 or newer." >&2
    fi
else
    echo "Node was not found, so the Web App is left out of this build." >&2
fi
echo "Unpacking BouncyCastle into the jar..."
cd build
for j in ../lib/*.jar; do jar xf "$j"; done
rm -rf META-INF/*.SF META-INF/*.DSA META-INF/*.RSA 2>/dev/null || true
cd ..
MANIFEST="$(mktemp)"
trap 'rm -f "$MANIFEST"' EXIT
echo "Main-Class: opensuite.ui.Main" > "$MANIFEST"
jar cfm dist/opensuite.jar "$MANIFEST" -C build .
echo "Built dist/opensuite.jar ($(du -h dist/opensuite.jar | cut -f1))"
