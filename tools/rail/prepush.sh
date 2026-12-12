#!/usr/bin/env bash
# Pre-push heuristics: import scan, ktfmt parse check, mapClock.cycle grep, conflict markers, then S1
# (tools/rail/s1_runner.py: the local static check of the committed HEAD).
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
for f in $(git diff --name-only "$(git merge-base "$base" HEAD)" HEAD -- '*.kt'); do
  [ -f "$f" ] || continue
  cp "$f" "$tmp/check.kt"
  if [ $ktfmt = 1 ]; then
    out=$(java -cp "${cp:1}" com.facebook.ktfmt.cli.Main --kotlinlang-style "$(topath "$tmp/check.kt")" 2>&1 | grep -i "error" | grep -v "generated + instead")
    if [ -n "$out" ]; then echo "KTFMT $f:"; echo "$out" | head -5; rc=1; fi
  fi
  # mapClock.cycle in a ProtectedAccess extension (qualified this@X.mapClock is fine)
  hits=$(awk '/fun ProtectedAccess\./{pa=1} /^    (private |internal )?fun [A-Z]?[a-z]/{if ($0 !~ /ProtectedAccess\./) pa=0} pa && /[^.@a-zA-Z]mapClock\.cycle/{print FILENAME":"NR": "$0}' "$f")
  if [ -n "$hits" ]; then echo "MAPCLOCK $hits"; rc=1; fi
done
rm -rf "$tmp"
# Conflict markers (catches a merge pushed with markers left in): unmerged index entries, or ^<<<<<<< /
# ^>>>>>>> lines in any file changed vs base, staged, or modified in the work tree.
if [ -n "$(git ls-files -u)" ]; then echo "CONFLICT unmerged paths: $(git ls-files -u | awk '{print $4}' | sort -u | tr '\n' ' ')"; rc=1; fi
for f in $( { git diff --name-only "$(git merge-base "$base" HEAD)" HEAD; git diff --name-only --cached; git diff --name-only; } | sort -u); do
  [ -f "$f" ] || continue
  m=$(grep -nE '^(<<<<<<< |>>>>>>> )' "$f" | head -3)
  if [ -n "$m" ]; then echo "CONFLICT-MARKERS $f:"; echo "$m"; rc=1; fi
done
# R3: the local static check (S1) for the committed HEAD, in the one shared runner checkout (one cache
# copy, one run at a time across workers). Fails closed: an unresolvable base, uncommitted tracked
# changes, a branch without S1 ("merge origin/main first"), a lock timeout or a red step are ISSUES.
S1_BASH="$(topath "$BASH")" python -I "$(topath "$RAIL/s1_runner.py")" --base "$base" || rc=1
[ $rc -eq 0 ] && echo "prepush: clean" || echo "prepush: ISSUES"
exit $rc
