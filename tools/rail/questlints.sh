#!/usr/bin/env bash
# Runs the static quest-check lints the Batch boot runs (no ci-xml ones). From a worktree root.
# Prints each lint's last line; exit 1 if any lint exits non-zero.
# Where a folder rsmod-build-scripts with heavy.py sits beside the checkout, it runs through that (see check.sh).
rc=0
PY=$(command -v python || command -v python3)  # GitHub's runner may only have python3
heavy=../rsmod-build-scripts/heavy.py
if [ -z "${HEAVY_HELD:-}" ] && [ -f "$heavy" ]; then exec "$PY" "$heavy" --wait 900 bash "$0" "$@"; fi
run() { out=$("$PY" -I "$@" 2>&1); c=$?; echo "[$c] $(basename $1): $(echo "$out" | tail -1)"; [ $c -ne 0 ] && { echo "$out" | grep -vE "^\s*$" | tail -40 | sed 's/^/    /'; rc=1; }; }
Q=tools/quest-check
CACHE_LINTS="completion_vars varbit_width npc_placeholder_models npc_anim_skeletons"
for t in quest_check bound_npc_spawns give_shortcuts handin_use_on inline_rewards real_state_values runtime_npc_spawns silent_progress_npcs transient_state transport_ap_shadow qh_allow_evidence progress_tests $([ -f .data/cache/vanilla/main_file_cache.dat2 ] && echo $CACHE_LINTS); do
  [ -f $Q/$t.py ] && run $Q/$t.py
done
# Exception lists only shrink, unless a commit says why (#357 grew one, and only the ticket said so).
[ -f tools/ci/baseline_ratchet.py ] && git rev-parse -q --verify origin/main >/dev/null && run tools/ci/baseline_ratchet.py
# Added main-source calls to an @InternalApi member with no opt-in: Kotlin refuses them (Dad's red compile, #1382).
[ -f tools/ci/internal_api_scan_test.py ] && run tools/ci/internal_api_scan_test.py
[ -f tools/ci/internal_api_scan.py ] && git rev-parse -q --verify origin/main >/dev/null && run tools/ci/internal_api_scan.py
[ -f $Q/transcript_diff.py ] && run $Q/transcript_diff.py --baseline $Q/transcript_baseline.tsv
[ -f $Q/loc_clickable_check.py ] && [ -d .data/cache/vanilla ] && run $Q/loc_clickable_check.py .data/cache/vanilla
# Landings on open air: the fixtures need no game cache, the check itself does.
[ -f tools/ci/arrival_floors_test.py ] && run tools/ci/arrival_floors_test.py
[ -f tools/ci/arrival_floors.py ] && [ -f .data/cache/vanilla/main_file_cache.dat2 ] && run tools/ci/arrival_floors.py
# Quest specs: every content/quests/specs/*.toml through speclint.
SL=$Q/quest_speclint.py
if [ -f $SL ] && ls content/quests/specs/*.toml >/dev/null 2>&1; then run $SL --all --repo .; fi
[ -f $Q/quest_spec_tools_test.py ] && run $Q/quest_spec_tools_test.py
# Grade each spec changed against origin/main with the local OSRS Wiki cache (rsmod-backlog#1440, manager 12-28).
# Ship gate: >= 90, no missing_step/wrong_reward; a changed spec below it is red. The cache: $WIKI_CACHE when set (set but
# empty = off, as ticket_checks.py sets it), else ~/code/wiki-cache. None there (CI): a warning naming the changed specs,
# no red. The six specs failing on main today: #1694.
GR=$Q/quest_grade.py
WC=${WIKI_CACHE-$HOME/code/wiki-cache}
specs=$(git diff --name-only --diff-filter=AMR origin/main -- 'content/quests/specs/*.toml' 2>/dev/null)
if [ ! -f $GR ]; then :
elif [ -n "$WC" ] && [ -d "$WC" ]; then
  n=0; for spec in $specs; do [ -f "$spec" ] && { run $GR "$spec" --repo . --wiki "$WC"; n=$((n+1)); }; done
  echo "[0] quest_grade: $n changed spec(s) graded with $WC"
elif [ -n "$specs" ]; then echo "::warning::quest_grade: changed spec(s) not graded (no Wiki cache): $(echo $specs)"
else echo "[skip] quest_grade: no Wiki cache, and no spec changed against origin/main"; fi
# Not a CI lint: kotlin.test is not on the integration classpath (a kotlin.test import fails the integration compile).
kt=$(git grep -n "^import kotlin.test" -- 'content/**/integration/**/*.kt' 'api/**/integration/**/*.kt' 2>/dev/null)
if [ -n "$kt" ]; then echo "[1] kotlin.test import (use org.junit.jupiter.api.Assertions):"; echo "$kt"; rc=1; else echo "[0] kotlin_test_imports"; fi
exit $rc
