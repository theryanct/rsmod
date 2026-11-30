#!/usr/bin/env bash
# Runs one shard of the integration tests (CI matrix; see .github/workflows/nightly-ci.yml).
# Two kinds of cost: test time (content:quests 445 s, agility 124 s in b108) and a per-module
# fixed cost (each module's integration task starts its own JVM and boots a game state, ~20 s; ~37
# small modules => ~12 min when one shard ran them all, b109 cycle-time run). So the heavy quest
# classes and agility are pinned to shards, and every small module is dealt round-robin.
# Usage: tools/ci/integ_shard.sh <1-4>. Every command runs; the first failure's code is returned.
set -u
shard=${1:?shard number}
SHARDS=4
G="./gradlew --continue --console=plain"
heavy="*DialogueTreeWalkTest*,*InterruptionTest*,*SharedNpcTalkTest*,*RequirementsTest*,*QuestJournalCoverageTest*"
rc=0
run() { "$@" || rc=$?; }

# Small modules: every project with src/integration except quests and agility, as gradle paths,
# sorted so every shard computes the same split.
small=$(find api content engine server -type d -path '*/src/integration' 2>/dev/null \
  | sed 's#/src/integration$##' | grep -vxE 'content/quests|content/skills/agility' | sort \
  | awk -v n="$SHARDS" -v k="$shard" '(NR - 1) % n == k - 1 { gsub("/", ":"); printf ":%s:integration ", $0 }')
echo "shard $shard small modules: ${small:-none}"

case "$shard" in
  1) run $G :content:quests:integration --tests '*DialogueTreeWalkTest*' ;;
  2) run $G :content:quests:integration --tests '*InterruptionTest*' --tests '*SharedNpcTalkTest*' ;;
  3) run $G :content:skills:agility:integration
     run $G :content:quests:integration --tests '*RequirementsTest*' --tests '*QuestJournalCoverageTest*' ;;
  4) # every other content:quests class (playthroughs, sweeps)
     ( export INTEG_EXCLUDE="$heavy"; $G :content:quests:integration ) || rc=$? ;;
  *) echo "unknown shard $shard"; exit 2 ;;
esac
# shellcheck disable=SC2086
if [ -n "$small" ]; then run $G $small; fi
exit $rc
