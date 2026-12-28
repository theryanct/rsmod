#!/usr/bin/env bash
# Runs one of the six parts of the whole in-game suite (CI matrix; see .github/workflows/nightly-ci.yml).
# Which tests are this part's is worked out by tools/ci/parts.py from measured times; this only runs them: first its quest
# classes, then its other modules (each has its own test process and server, four at a time).
# Usage: tools/ci/integ_shard.sh <1-6>. Every command runs; the first failure's code is returned.
set -u
shard=${1:?shard number}
SHARDS=6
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
case "$shard" in [1-6]) ;; *) echo "unknown shard $shard"; exit 2 ;; esac

# Without its list a part would run nothing and look green: no list, no run.
plan=$(python3 -I tools/ci/parts.py "$shard" "$SHARDS") || { echo "::error::parts.py gave no list for part $shard"; exit 2; }
{ read -r quests; read -r modules; read -r others; } <<< "$plan"
if [ -z "$quests" ] || [ -z "$modules" ] || [ -z "$others" ]; then echo "::error::parts.py gave an incomplete list for part $shard"; exit 2; fi
python3 -I tools/ci/parts.py show "$SHARDS"
echo "part $shard quest classes: $quests"
echo "part $shard other modules: $modules"
[ "$quests" != - ] || [ "$modules" != - ] || { echo "::error::part $shard has nothing to run"; exit 2; }

# Every test process logs its garbage collections: how much memory the tests really need (PART-MEMORY). Set as its
# environment, which is no input of a test task, so it changes nothing else. Each line carries its time (12-27), so a
# process lines up with the JUnit XML's timestamps; the logs ride in each part's JUnit artifact (nightly-ci.yml,
# Collect JUnit XML: ci-xml/.data/gc/part-N).
gc="$PWD/.data/gc"; rm -rf "$gc"; mkdir -p "$gc"
cat > "$gc/init.gradle" <<EOF
allprojects { p -> p.tasks.withType(Test).configureEach { environment 'JAVA_TOOL_OPTIONS', "-Xlog:gc:file=$gc/gc" + p.path.replace(':', '_') + '-%p.log:time,uptime,level,tags' } }
EOF
G="$G -I $gc/init.gradle"
rc=0
case "$quests" in
  -) ;;
  '*') # every quest class that no other part names
    if [ "$others" = - ]; then others=; fi
    # Gradle counts excluded classes toward forkEvery too (~870 scanned), so 30 started a process every ~4 run classes.
    # 100 is about 12 run classes per process; 200 would be about 24, near the 30 per process that peaked at 3806 of 4096 MB.
    ( export INTEG_EXCLUDE="$others" INTEG_FORK_EVERY=100; $G :content:quests:integration ) || rc=$? ;;
  *)
    args=()
    IFS=',' read -ra names <<< "$quests"
    for c in "${names[@]}"; do args+=(--tests "$c"); done
    # 15 per process (12-27): at 20, part 1 left 3846 of 4096 MB after a collection, and the affected run at 30 ran out
    # of heap. Part 1's 86 quest classes take 6 processes instead of 5: about 22 s more, in a part that runs beside the others.
    INTEG_FORK_EVERY=15 $G :content:quests:integration "${args[@]}" || rc=$? ;;
esac
# shellcheck disable=SC2086
if [ "$modules" != - ]; then $G $modules || { r=$?; [ "$rc" -ne 0 ] || rc=$r; }; fi
python3 -I tools/ci/parts.py memory "$gc" "$shard" || true
exit $rc
