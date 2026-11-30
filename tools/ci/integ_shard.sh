#!/usr/bin/env bash
# Runs one shard of the integration tests (CI matrix; see .github/workflows/nightly-ci.yml).
# Balanced from batch 108 timings (633 s of tests): content:quests 445 s (DialogueTreeWalk 117,
# Interruption 84, SharedNpcTalk 47, Requirements 17, JournalCoverage 14, ~165 s of playthroughs),
# agility 124 s, every other module together ~65 s. Re-balance when a shard runs much longer.
# Usage: tools/ci/integ_shard.sh <1-4>. Exit code = gradle's (every command runs; first failure kept).
set -u
shard=${1:?shard number}
G="./gradlew --continue --console=plain"
heavy="*DialogueTreeWalkTest*,*InterruptionTest*,*SharedNpcTalkTest*,*RequirementsTest*,*QuestJournalCoverageTest*"
rc=0
run() { "$@" || rc=$?; }
case "$shard" in
  1) # the tree walk + every module except quests and agility
    run $G :content:quests:integration --tests '*DialogueTreeWalkTest*'
    run $G integration -x :content:quests:integration -x :content:skills:agility:integration ;;
  2) run $G :content:quests:integration --tests '*InterruptionTest*' --tests '*SharedNpcTalkTest*' ;;
  3) run $G :content:skills:agility:integration
     run $G :content:quests:integration --tests '*RequirementsTest*' --tests '*QuestJournalCoverageTest*' ;;
  4) # every other content:quests class (playthroughs, sweeps)
     export INTEG_EXCLUDE="$heavy"
     run $G :content:quests:integration ;;
  *) echo "unknown shard $shard"; exit 2 ;;
esac
exit $rc
