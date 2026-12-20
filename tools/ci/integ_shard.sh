#!/usr/bin/env bash
# Runs one shard of the integration tests (CI matrix; see .github/workflows/nightly-ci.yml).
# Two kinds of cost: test time (content:quests 445 s, agility 124 s in b108) and a per-module
# fixed cost (each module's integration task starts its own JVM and boots a game state, ~20 s; ~37
# small modules => ~12 min when one shard ran them all, b109 cycle-time run). So the heavy quest
# classes and agility are pinned to shards, and every small module is dealt round-robin.
# b111 timings (warm): content:quests pieces 58-111 s each, agility 85 s, and the small modules ~20 s
# each (9 per shard = 2-3.5 min, the biggest cost). 6 shards: 1-5 each own one heavy piece plus ~5
# small modules; 6 owns no heavy piece and takes two slots of small modules (7 slots in all).
# Usage: tools/ci/integ_shard.sh <1-6>. Every command runs; the first failure's code is returned.
set -u
shard=${1:?shard number}
SHARDS=6
SLOTS=7 # shard 6 takes slots 6 and 7
G="./gradlew --continue --console=plain"

# Hang watchdog (2026-11-30: shard 6 hung twice; a cancelled job keeps no log). After 12 min, and
# every 5 min after, print every test JVM's thread dump so the hang is readable in this step's log;
# the step's timeout-minutes then fails the step (log kept) instead of the job being cancelled.
# Its sleeps outlive the kill below, so they must not hold this script's output: a pipe behind it would stay open.
(
  sleep 720 >/dev/null 2>&1
  while true; do
    for pid in $(jps -l 2>/dev/null | awk '/Gradle Test Executor|GradleWorkerMain|worker.org.gradle.process/ {print $1}'); do
      echo "===== WATCHDOG thread dump pid $pid $(date -u +%T) ====="
      jstack "$pid" 2>&1 | head -400
    done
    sleep 300 >/dev/null 2>&1
  done
) &
WATCHDOG=$!
trap 'kill $WATCHDOG 2>/dev/null' EXIT
heavy="*DialogueTreeWalkTest*,*InterruptionTest*,*SharedNpcTalkTest*,*RequirementsTest*,*QuestJournalCoverageTest*"
rc=0
run() { "$@" || rc=$?; }

# Small modules: every project with src/integration except quests and agility, as gradle paths,
# sorted so every shard computes the same split.
small=$(find api content engine server -type d -path '*/src/integration' 2>/dev/null \
  | sed 's#/src/integration$##' | grep -vxE 'content/quests|content/skills/agility' | sort \
  | awk -v n="$SLOTS" -v k="$shard" '{ slot = (NR - 1) % n + 1; if (slot > 6) slot = 6 } slot == k { gsub("/", ":"); printf ":%s:integration ", $0 }')
echo "shard $shard small modules: ${small:-none}"

case "$shard" in
  1) run $G :content:quests:integration --tests '*DialogueTreeWalkTest*' ;;
  2) run $G :content:quests:integration --tests '*InterruptionTest*' --tests '*SharedNpcTalkTest*' ;;
  3) run $G :content:skills:agility:integration ;;
  4) run $G :content:quests:integration --tests '*RequirementsTest*' --tests '*QuestJournalCoverageTest*' ;;
  5) # every other content:quests class (playthroughs, sweeps)
     ( export INTEG_EXCLUDE="$heavy"; $G :content:quests:integration ) || rc=$? ;;
  6) ;; # small modules only
  *) echo "unknown shard $shard"; exit 2 ;;
esac
# shellcheck disable=SC2086
if [ -n "$small" ]; then run $G $small; fi
exit $rc
