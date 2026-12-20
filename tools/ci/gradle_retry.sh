#!/usr/bin/env bash
# gradle_retry.sh <gradle args...>: runs ./gradlew, and retries (up to 3 tries, 45 s then 90 s apart)
# when the failure was a network one (Maven Central 429, OpenRS2 download timeout), which parallel shards x
# branch runs trigger. Any other failure returns at once. The dependency cache covers most jars;
# this covers the rest. With NO_RETRY_AFTER=<file> (gradle_tests.sh) nothing is retried once that file exists.
set -u
log=$(mktemp)
for try in 1 2 3; do
  ./gradlew "$@" 2>&1 | tee "$log"; rc=${PIPESTATUS[0]}
  [ "$rc" -eq 0 ] && exit 0
  # Code that doesn't compile stays red, whatever else the log says.
  grep -qE '(^|[[:space:]])e: (file://)?[^ ]+\.kts?:|Compilation error' "$log" && exit "$rc"
  # Maven Central 429s, and OpenRS2 cache/xtea download timeouts under parallel shard load.
  grep -qE 'status code 429|Too Many Requests|SocketTimeoutException|StreamTimeout|Connection reset|timeout' "$log" || exit "$rc"
  if [ -n "${NO_RETRY_AFTER:-}" ] && [ -e "$NO_RETRY_AFTER" ]; then echo "tests had started: not tried again"; exit "$rc"; fi
  [ "$try" -lt 3 ] && { echo "::warning::network failure in install (try $try); retrying in $((45 * try)) s"; sleep $((45 * try)); }
done
exit "$rc"
