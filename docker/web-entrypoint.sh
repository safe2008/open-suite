#!/usr/bin/env bash
# Start the Web App in its container (see Dockerfile). Arguments are passed on to run-web.sh.
set -euo pipefail
PORT="${OPEN_SUITE_PORT:-8095}"
PROXY_PORT="${OPEN_SUITE_PROXY_PORT:-8080}"
# Both listen on the container's own loopback address only, which a published port does not reach. So pass on what
# arrives at its outside address. The ports are the same on both sides, as the Web App refuses a request that names
# another one: publish each as itself, and to 127.0.0.1.
OUTSIDE="$(hostname -i | cut -d' ' -f1)"
for p in "$PORT" "$PROXY_PORT"; do
    socat "TCP-LISTEN:$p,bind=$OUTSIDE,fork,reuseaddr" "TCP:127.0.0.1:$p" &
done
[ $# -gt 0 ] || set -- /data/work.osuite
exec /app/run-web.sh "$@" --port "$PORT" --proxy-port "$PROXY_PORT" --no-open
