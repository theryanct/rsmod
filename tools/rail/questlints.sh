#!/usr/bin/env bash
# Runs the static quest-check lints the Batch boot runs (no ci-xml ones). From a worktree root.
# Prints each lint's last line, names each check it had to skip and counts them; exit 1 if any lint exits non-zero.
rc=0
skipped=0
PY=$(command -v python || command -v python3)  # GitHub's runner may only have python3
run() { out=$("$PY" -I "$@" 2>&1); c=$?; echo "[$c] $(basename "$1"): $(echo "$out" | tail -1)"; [ $c -ne 0 ] && { echo "$out" | grep -vE "^\s*$" | tail -8 | sed 's/^/    /'; rc=1; }; }
skip() { echo "[skip] $1: $2"; skipped=$((skipped + 1)); }
# For the checks that read the game cache: run them, or say that there is none here.
cached() { if [ -f .data/cache/vanilla/main_file_cache.dat2 ]; then run "$@"; else skip "$(basename "$1")" "no game cache in this checkout (.data/cache/vanilla)"; fi; }
Q=tools/quest-check
CACHE_LINTS="completion_vars varbit_width npc_placeholder_models npc_anim_skeletons"
for t in bound_npc_spawns give_shortcuts handin_use_on inline_rewards real_state_values runtime_npc_spawns silent_progress_npcs transient_state transport_ap_shadow qh_allow_evidence progress_tests; do
  [ -f $Q/$t.py ] && run $Q/$t.py
done
for t in $CACHE_LINTS; do [ -f $Q/$t.py ] && cached $Q/$t.py; done
[ -f $Q/transcript_diff.py ] && run $Q/transcript_diff.py --baseline $Q/transcript_baseline.tsv
[ -f $Q/loc_clickable_check.py ] && cached $Q/loc_clickable_check.py .data/cache/vanilla
# Our tiles, steps and end values against Quest Helper's. Without a test run; the full run repeats it on what the tests walked.
# base_checks.py from beside this script: a branch older than its `qh` command is checked too.
[ -f $Q/qh_semantic.py ] && run "$(dirname "$0")/../ci/base_checks.py" qh
# Landings on open air: the fixtures need no game cache, the check itself does.
[ -f tools/ci/arrival_floors_test.py ] && run tools/ci/arrival_floors_test.py
[ -f tools/ci/arrival_floors.py ] && cached tools/ci/arrival_floors.py
# Quest specs: every content/quests/specs/*.toml through speclint.
SL=$Q/quest_speclint.py
if [ -f $SL ] && ls content/quests/specs/*.toml >/dev/null 2>&1; then run $SL --all --repo .; fi
[ -f $Q/quest_spec_tools_test.py ] && run $Q/quest_spec_tools_test.py
# Grade every spec against the local OSRS Wiki cache in $WIKI_CACHE (local only: CI has no Wiki cache).
# Ship gate: >= 90, no missing_step/wrong_reward. Skipped when WIKI_CACHE is unset or not a directory.
GR=$Q/quest_grade.py
if [ -f $GR ] && [ -n "${WIKI_CACHE:-}" ] && [ -d "$WIKI_CACHE" ]; then for spec in content/quests/specs/*.toml; do [ -f "$spec" ] && run $GR "$spec" --repo .; done
else skip quest_grade "set WIKI_CACHE to a Wiki cache directory to grade specs"; fi
# Not a CI lint: kotlin.test is not on the integration classpath (a kotlin.test import fails the integration compile).
kt=$(git grep -n "^import kotlin.test" -- 'content/**/integration/**/*.kt' 'api/**/integration/**/*.kt' 2>/dev/null)
if [ -n "$kt" ]; then echo "[1] kotlin.test import (use org.junit.jupiter.api.Assertions):"; echo "$kt"; rc=1; else echo "[0] kotlin_test_imports"; fi
echo "$skipped checks skipped"
exit $rc
