#!/usr/bin/env bash
# gradle_retry.sh <gradle args...>: runs ./gradlew, and retries (up to 3 tries, 45 s then 90 s apart)
# when the failure was a network one (Maven Central 429, OpenRS2 download timeout), which parallel shards x
# branch runs trigger. Any other failure returns at once. The dependency cache covers most jars;
# this covers the rest.
set -u
log=$(mktemp)
for try in 1 2 3; do
  ./gradlew "$@" 2>&1 | tee "$log"; rc=${PIPESTATUS[0]}
  [ "$rc" -eq 0 ] && exit 0
  # Maven Central 429s, and OpenRS2 cache/xtea download timeouts under parallel shard load.
  grep -qE 'status code 429|Too Many Requests|SocketTimeoutException|StreamTimeout|Connection reset|timeout' "$log" || exit "$rc"
  [ "$try" -lt 3 ] && { echo "::warning::network failure in install (try $try); retrying in $((45 * try)) s"; sleep $((45 * try)); }
done
exit "$rc"
