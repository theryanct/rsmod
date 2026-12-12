#!/usr/bin/env bash
# Grade a quest spec with the grader from origin/main (never the branch's own copy).
# A branch's own grader copy can be stale and report a false PASS, so always grade with origin/main's.
# Usage: grade_main.sh <spec.toml> <branch-checkout-dir> [extra quest_grade.py args]
# GRADER_REF overrides the ref (default origin/main). GRADER_GIT is the clone the grader is read
# from (default: the current repo root; any clone with an origin remote works).
# Appends a metrics row (tool=grade-main, grader sha) to $METRICS.
set -euo pipefail
SPEC=${1:?spec}; REPO_DIR=${2:?branch checkout dir}; shift 2
REF=${GRADER_REF:-origin/main}
LIVE=${GRADER_GIT:-$(git rev-parse --show-toplevel)}
OUT=${OUT_DIR:-$LIVE/.data/rail}
METRICS="${METRICS:-$OUT/quest-metrics.csv}"
mkdir -p "$(dirname "$METRICS")"
git -C "$LIVE" fetch -q origin
GSHA=$(git -C "$LIVE" rev-parse --short=9 "$REF")
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
git -C "$LIVE" archive "$REF" tools/quest-check | tar -x -C "$TMP"
OUT=$(python "$TMP/tools/quest-check/quest_grade.py" "$SPEC" --repo "$REPO_DIR" --no-metrics "$@") || true
echo "$OUT"
PY=$(cat <<'EOF'
import sys, json, csv, datetime, hashlib, os
metrics, spec, gsha, ref = sys.argv[1:5]
raw = sys.stdin.read().strip()
try:
    r = json.loads(raw)
except Exception:
    print("grade_main: grader output was not JSON; no metrics row", file=sys.stderr); sys.exit(1)
f = r.get("findings", [])
errs = sum(1 for x in f if x.get("level") == "error" or x.get("severity") == "error")
warns = sum(1 for x in f if x.get("level") == "warn" or x.get("severity") == "warn")
ssha = hashlib.sha1(open(spec, "rb").read()).hexdigest()[:10]
with open(metrics, "a", newline="", encoding="utf-8") as fh:
    csv.writer(fh).writerow([datetime.datetime.now().isoformat(timespec="seconds"), r.get("quest", os.path.basename(os.path.dirname(spec))),
                             f"grade-main@{gsha}", r.get("score"), 1 if r.get("pass") else 0, errs, warns, ssha])
print(f"VERDICT {'PASS' if r.get('pass') else 'FAIL'} score={r.get('score')} errors={errs} grader={ref}@{gsha}")
EOF
)
printf '%s' "$OUT" | python -c "$PY" "$METRICS" "$SPEC" "$GSHA" "$REF"
