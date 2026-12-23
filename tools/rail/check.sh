#!/usr/bin/env bash
# Local static check (S1): every build-free gate the Batch boot job runs, read from
# .github/workflows/batch-boot.yml, plus two local-only checks, and then base's static part (tools/ci/base_checks.py static:
# questlints.sh and Quest Helper's static comparison, against origin/main), which a ticket for a full run wants green too.
# Last, for a release line (merges of several branches on main): would the merge check take it (tools/ci/bundle_shape.py)?
# No gradle. Run from any checkout.
#   RSMOD_CACHE  a complete game cache, copied (never linked) into .data/cache/vanilla when that is
#                absent (needed once per checkout)
#   WIKI_CACHE   optional: also grade every quest spec against the local Wiki copy
# Exit 0 only if no step is red and no boot step is unclassified. Options: --list (classify only),
# --changed [BASE] (laptop: skip steps whose listed inputs did not change; CI always runs it full).
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
# A path Windows Python can start: Git Bash's $BASH is /usr/bin/bash, which reaches Python unconverted
# when MSYS_NO_PATHCONV=1. cygpath exists only under MSYS/Cygwin; elsewhere $BASH is already native.
if command -v cygpath >/dev/null 2>&1; then LOCAL_CHECK_BASH="$(cygpath -m "$BASH")"; else LOCAL_CHECK_BASH="$BASH"; fi
export LOCAL_CHECK_BASH
py=python3
python3 -c "" >/dev/null 2>&1 || py=python
# Where a folder rsmod-build-scripts with heavy.py sits beside the checkout, this runs through it: one heavy check at a time.
# heavy.py sets HEAVY_HELD for what it starts. Exit 75 = not this check's turn within 15 minutes (a ticket alone takes 8), and
# it says who has it; 3 = stopped for memory. Whoever starts this with a shorter limit of their own (a Claude session's
# foreground command ends after 10 minutes) may be cut off while waiting; that is no result, just run it again.
# prepush.sh no longer starts this (12-23): the focused run's boot-static job runs the same steps on GitHub.
heavy=../rsmod-build-scripts/heavy.py
case " $* " in *" --list "*) heavy= ;; esac
if [ -z "${HEAVY_HELD:-}" ] && [ -f "$heavy" ]; then exec "$py" "$heavy" --wait 900 bash tools/rail/check.sh "$@"; fi
rc=0
"$py" -I tools/ci/local_check.py "$@" || rc=$?
case " $* " in *" --list "*) exit "$rc" ;; esac
"$py" -I tools/ci/base_checks.py static || rc=1
"$py" -I tools/ci/bundle_shape.py || rc=1
exit "$rc"
