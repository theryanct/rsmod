#!/usr/bin/env bash
# Pre-push heuristics (seconds): import scan, hashed keys, internal API scan, ktfmt parse check, mapClock.cycle grep,
# conflict markers. The boot static steps run in the focused run's boot-static job.
# Usage: prepush.sh [base]   (run inside the worktree; default base origin/main)
export MSYS_NO_PATHCONV=1
base=${1:-origin/main}
rc=0
# Windows (Git Bash) paths for java/python; plain paths elsewhere. Java classpath separator to match.
topath() { if command -v cygpath >/dev/null 2>&1; then cygpath -w "$1"; else echo "$1"; fi; }
if command -v cygpath >/dev/null 2>&1; then SEP=';'; else SEP=':'; fi
RAIL=$(dirname "$0")
python -I tools/lint/import_scan.py --base "$base" || rc=1
# Hashed cache types as map/set keys built at init (repo tools/ci/hashed_keys.py, when present).
if [ -f tools/ci/hashed_keys.py ]; then
  hk=$(git diff --name-only "$(git merge-base "$base" HEAD)" HEAD -- '*.kt' | while read -r f; do [ -f "$f" ] && echo "$f"; done)
  [ -n "$hk" ] && { python -I tools/ci/hashed_keys.py $hk || rc=1; }
fi
# @InternalApi calls without @OptIn(InternalApi::class) (CI: "This feature is internal...").
ia=$(git diff --name-only "$(git merge-base "$base" HEAD)" HEAD -- '*.kt' | while read -r f; do [ -f "$f" ] && echo "$f"; done)
[ -n "$ia" ] && { python -I "$(topath "$RAIL/internal_api_scan.py")" $ia || rc=1; }
C=${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1
cp=""
for pat in "com.facebook/ktfmt/0.53/*/ktfmt-0.53.jar" "org.jetbrains.kotlin/kotlin-stdlib/2.2.0/*/kotlin-stdlib-2.2.0.jar" \
  "org.jetbrains.kotlin/kotlin-compiler-embeddable/2.2.0/*/kotlin-compiler-embeddable-2.2.0.jar" \
  "com.google.googlejavaformat/google-java-format/1.23.0/*/google-java-format-1.23.0.jar" \
  "com.google.guava/guava/31.0.1-jre/*/guava-31.0.1-jre.jar" "org.jetbrains.kotlin/kotlin-daemon-embeddable/2.2.0/*/*.jar" \
  "org.jetbrains.intellij.deps/trove4j/*/*/*.jar" "org.jetbrains.kotlin/kotlin-script-runtime/2.2.0/*/*.jar" \
  "org.jetbrains.kotlin/kotlin-reflect/*/*/kotlin-reflect-*.jar" "org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/*/*/kotlinx-coroutines-core-jvm-*.jar"; do
  f=$(ls $C/$pat 2>/dev/null | head -1); [ -n "$f" ] && cp="$cp$SEP$(topath "$f")"
done
ktfmt=1
case "$cp" in *ktfmt-0.53.jar*) ;; *) ktfmt=0 ;; esac
command -v java >/dev/null 2>&1 || ktfmt=0
[ $ktfmt = 1 ] || echo "prepush: ktfmt check skipped (no java, or ktfmt 0.53 not in the gradle cache)"
tmp=$(mktemp -d)
# ktfmt on copies (it rewrites what it formats), all in ONE java start (one per file took ~3 s each): copy i is file i.
n=0
kfiles=()
for f in $(git diff --name-only "$(git merge-base "$base" HEAD)" HEAD -- '*.kt'); do
  [ -f "$f" ] || continue
  n=$((n+1))
  cp "$f" "$tmp/k$n.kt"
  kfiles+=("$f")
  # mapClock.cycle in a ProtectedAccess extension (qualified this@X.mapClock is fine)
  hits=$(awk '/fun ProtectedAccess\./{pa=1} /^    (private |internal )?fun [A-Z]?[a-z]/{if ($0 !~ /ProtectedAccess\./) pa=0} pa && /[^.@a-zA-Z]mapClock\.cycle/{print FILENAME":"NR": "$0}' "$f")
  if [ -n "$hits" ]; then echo "MAPCLOCK $hits"; rc=1; fi
done
if [ $ktfmt = 1 ] && [ $n -gt 0 ]; then
  args=()
  for i in $(seq 1 $n); do args+=("$(topath "$tmp/k$i.kt")"); done
  out=$(java -cp "${cp:1}" com.facebook.ktfmt.cli.Main --kotlinlang-style "${args[@]}" 2>&1 | grep -i "error" | grep -v "generated + instead")
  for i in $(seq 1 $n); do
    mine=$(echo "$out" | grep -E "k$i\.kt([^0-9]|$)")
    if [ -n "$mine" ]; then echo "KTFMT ${kfiles[$((i-1))]}:"; echo "$mine" | head -5; rc=1; fi
  done
  # An error line that names no copy (ktfmt itself failed) is an issue too.
  rest=$(echo "$out" | grep -vE "k[0-9]+\.kt")
  if [ -n "$rest" ]; then echo "KTFMT:"; echo "$rest" | head -5; rc=1; fi
fi
rm -rf "$tmp"
# Conflict markers (catches a merge pushed with markers left in): unmerged index entries, or ^<<<<<<< /
# ^>>>>>>> lines in any file changed vs base, staged, or modified in the work tree.
if [ -n "$(git ls-files -u)" ]; then echo "CONFLICT unmerged paths: $(git ls-files -u | awk '{print $4}' | sort -u | tr '\n' ' ')"; rc=1; fi
for f in $( { git diff --name-only "$(git merge-base "$base" HEAD)" HEAD; git diff --name-only --cached; git diff --name-only; } | sort -u); do
  [ -f "$f" ] || continue
  m=$(grep -nE '^(<<<<<<< |>>>>>>> )' "$f" | head -3)
  if [ -n "$m" ]; then echo "CONFLICT-MARKERS $f:"; echo "$m"; rc=1; fi
done
# Batch boot's build-free boot steps (S1) no longer run here (12-23: ~9 min holding the laptop's one heavy slot): the
# focused run's boot-static job runs every one of them, and a red one makes that run red. By hand: bash tools/rail/check.sh.
[ $rc -eq 0 ] && echo "prepush: clean" || echo "prepush: ISSUES"
exit $rc
