#!/usr/bin/env bash
# focused.sh <branch> <TestClass>[,<TestClass>...] [--no-wait]
#
# Fix iterations rerun only the failing test classes through
# focused-integ.yml; the full Integration suite runs once, on the final sha, for the merge gate.
#
# Finds each class's Gradle module on origin/<branch> (src/integration/**/<Class>.kt), dispatches
# focused-integ.yml with those modules + '*Class*' patterns, waits for the run, then prints
#   FOCUSED PASS|FAIL <branch> <sha> run <id>
# and, on failure, the failing tests with their first error lines.
# The full-run report (tools/ci/integ_summary.py) prints the exact focused.sh line for its failures.
#
# Note: focused-integ cancels an in-progress run on the same branch, so one focused run per branch
# at a time. A class name may also be a pattern fragment (e.g. JunglePotion).
set -euo pipefail
REPO=${GH_REPO:-theryanct/rsmod}
GIT=${FOCUSED_GIT:-$(git rev-parse --show-toplevel)}

if [ $# -lt 2 ]; then
  sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'
  exit 2
fi
BRANCH=$1
CLASSES=$2
WAIT=1
[ "${3:-}" = "--no-wait" ] && WAIT=0

git -C "$GIT" fetch -q origin "$BRANCH"
SHA=$(git -C "$GIT" rev-parse "origin/$BRANCH")
FILES=$(git -C "$GIT" ls-tree -r --name-only "origin/$BRANCH" | grep '/src/integration/.*\.kt$' || true)

modules=()
pats=()
IFS=',' read -ra cls <<< "$CLASSES"
for c in "${cls[@]}"; do
  c=$(echo "$c" | xargs)
  [ -z "$c" ] && continue
  c=${c//\*/}
  hits=$(echo "$FILES" | grep "/${c}[^/]*\.kt$" || true)
  if [ -z "$hits" ]; then
    echo "focused: no integration test file matching '$c' on origin/$BRANCH" >&2
    exit 2
  fi
  while read -r f; do
    m=":${f%%/src/integration/*}"
    modules+=("${m//\//:}:integration")
  done <<< "$hits"
  pats+=("*${c}*")
done
MODS=$(printf '%s\n' "${modules[@]}" | sort -u | paste -sd' ' -)
TESTS=$(IFS=','; echo "${pats[*]}")

echo "focused: $BRANCH ${SHA:0:9} module='$MODS' tests='$TESTS'"
OUT=$(gh workflow run focused-integ.yml -R "$REPO" --ref "$BRANCH" -f module="$MODS" -f tests="$TESTS" 2>&1)
RUN=$(echo "$OUT" | grep -o 'runs/[0-9]*' | head -1 | cut -d/ -f2 || true)
if [ -z "$RUN" ]; then
  sleep 5
  RUN=$(gh run list -R "$REPO" --workflow focused-integ.yml --branch "$BRANCH" --event workflow_dispatch \
        --limit 1 --json databaseId -q '.[0].databaseId')
fi
echo "focused: run $RUN  https://github.com/$REPO/actions/runs/$RUN"
[ "$WAIT" = 0 ] && exit 0

while :; do
  st=$(gh run view "$RUN" -R "$REPO" --json status,conclusion -q '"\(.status) \(.conclusion)"' 2>/dev/null || echo "unknown ")
  [ "${st%% *}" = completed ] && break
  sleep 30
done
CONC=${st#* }
if [ "$CONC" = success ]; then
  echo "FOCUSED PASS $BRANCH ${SHA:0:9} run $RUN ($TESTS)"
  exit 0
fi
if [ "$CONC" = cancelled ]; then
  echo "FOCUSED CANCELLED $BRANCH ${SHA:0:9} run $RUN ($TESTS): superseded by a newer focused run on this branch?"
  exit 3
fi
echo "FOCUSED FAIL ($CONC) $BRANCH ${SHA:0:9} run $RUN ($TESTS)"
LOG=$(gh run view "$RUN" -R "$REPO" --log-failed 2>/dev/null | sed -E 's/^[^\t]*\t[^\t]*\t[0-9TZ:.-]+ //' || true)
echo "$LOG" \
  | grep -E -A14 ' > .* FAILED$|^\s*(org\.opentest4j|java\.lang\.\w*(Error|Exception)|kotlin\.\w*(Error|Exception)|Caused by)' \
  | grep -vE '^\s*at (org\.junit|org\.gradle|java\.base|jdk\.internal|kotlin\.coroutines)' \
  | head -90 || true

# Two-strike hint: the same failing step on two shas of a branch suggests a diagnostic build
# (logging) rather than another fix guess. Signature = "<quest> step N <desc>" per failure.
HIST_DIR=${FOCUSED_HISTORY:-${OUT_DIR:-$GIT/.data/rail}/focused-history}
mkdir -p "$HIST_DIR"
HIST="$HIST_DIR/$(echo "$BRANCH" | tr '/' '_').txt"
SIGS=$(echo "$LOG" | grep -oE 'PLAYTHROUGH [^:]+ step [0-9]+ [^:]{0,80}' | sort -u || true)
[ -z "$SIGS" ] && SIGS=$(echo "$LOG" | grep -oE '^[A-Za-z0-9_]+Test > .* FAILED$' | sort -u || true)
if [ -f "$HIST" ]; then
  PREV_SHA=$(head -1 "$HIST")
  if [ "$PREV_SHA" != "$SHA" ]; then
    SAME=$(comm -12 <(tail -n +2 "$HIST" | sort -u) <(echo "$SIGS"))
    if [ -n "$SAME" ]; then
      echo
      echo "SAME FAILING STEP as ${PREV_SHA:0:9} (consider a diagnostic build with logging rather than another fix guess):"
      echo "$SAME" | sed 's/^/  /'
    fi
  fi
fi
{ echo "$SHA"; echo "$SIGS"; } > "$HIST"
exit 1
