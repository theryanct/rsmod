#!/usr/bin/env bash
# CI headless boot test: start the server from the installDist output and wait for
# "Bound to ports" (success) or a startup exception / early exit (failure). Run from the repo root
# after `./gradlew install` (cache + rsa) and `./gradlew :server:app:installDist`.
set -u
log=${1:-boot.log}
timeout=${BOOT_TIMEOUT:-600}
mkdir -p .data/logs .data/saves  # the -Xlog:gc file target must exist
./server/app/build/install/app/bin/app >"$log" 2>&1 &
pid=$!
for ((t = 0; t < timeout; t += 3)); do
  if grep -q 'Bound to ports' "$log"; then
    echo "BOOT OK after ${t}s: $(grep -oE 'Loaded [0-9]+ scripts' "$log" | head -1)"
    kill "$pid" 2>/dev/null; wait "$pid" 2>/dev/null
    exit 0
  fi
  if grep -qE 'Exception in thread|already registered|verifyTypeResolver|could not be resolved' "$log" \
    || ! kill -0 "$pid" 2>/dev/null; then
    echo "BOOT FAILED after ${t}s"
    grep -nE 'Exception|Caused by|already registered|at org\.rsmod\.content' "$log" | head -40
    echo "--- tail ---"; tail -25 "$log"
    kill "$pid" 2>/dev/null
    exit 1
  fi
  sleep 3
done
echo "BOOT TIMEOUT after ${timeout}s"; tail -30 "$log"; kill "$pid" 2>/dev/null; exit 1
