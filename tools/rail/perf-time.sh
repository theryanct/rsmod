#!/usr/bin/env bash
# perf-time.sh <label> <gradle args...> : time one gradle invocation in the current repo root
# (BelowNormal priority on Windows, build lock held). Output goes to ${OUT_DIR:-.data/rail}.
set -u; label=$1; shift
: "${JAVA_HOME:?set JAVA_HOME to a JDK 21}"; export PATH="$JAVA_HOME/bin:$PATH"
if command -v powershell >/dev/null 2>&1 && [ -r /proc/$$/winpid ]; then
  powershell -NoProfile -Command "(Get-Process -Id $(cat /proc/$$/winpid)).PriorityClass = 'BelowNormal'" >/dev/null
fi
cd "$(git rev-parse --show-toplevel)" || exit 1
OUT=${OUT_DIR:-.data/rail}; mkdir -p "$OUT"
# Shared across checkouts (same default as tools/bot/bot.sh), so heavy jobs in different worktrees exclude each other.
LOCK=${RSMOD_BUILD_LOCK:-$HOME/code/rsmod-build.lock}; mkdir -p "$(dirname "$LOCK")"
mkdir "$LOCK" 2>/dev/null || { echo "LOCK HELD"; exit 9; }
trap 'rmdir "$LOCK"' EXIT
s=$(date +%s)
./gradlew --no-daemon --max-workers=${PW:-1} --no-parallel ${KSTRAT:--Pkotlin.compiler.execution.strategy=out-of-process} "$@" --console=plain > "$OUT/perf-$label.log" 2>&1; rc=$?
e=$(date +%s); echo "$label rc=$rc $((e-s))s executed=$(grep -cE '^> Task \S+$' "$OUT/perf-$label.log") compiled=$(grep -cE 'compileKotlin$' "$OUT/perf-$label.log")" | tee -a "$OUT/perf-results.txt"
