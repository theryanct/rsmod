#!/usr/bin/env bash
# ci-wait.sh <sha|branch> [workflow file, default batch-boot.yml]
# Wait for one CI run with a single watcher instead of polling. Run it in the foreground with a timeout
# (background watchers can be killed under memory pressure).
# Default: Batch boot's push run; the verdict is its `rail-gate` job (the one required check;
# core-ci `build` stays advisory). integ/** pushes do not create a nightly-ci run.
# Finds the newest push run of <workflow> for the commit, watches it (one API call per 120 s), then
# prints a single line:  CI <workflow> <run id> <sha9> <verdict> <url>
# Exit 0 on success, 1 on failure/cancelled, 2 if no run appeared within 10 minutes.
set -u
REPO=${GH_REPO:-theryanct/rsmod}
ref=${1:?sha or branch}; wf=${2:-batch-boot.yml}
sha=$(git rev-parse --verify -q "$ref^{commit}" 2>/dev/null || git rev-parse --verify -q "origin/$ref^{commit}" 2>/dev/null || echo "$ref")
ev=(); [ "$wf" = batch-boot.yml ] && ev=(--event push)   # a dispatched run does not attach to the PR
run=""
for _ in $(seq 1 20); do # a pushed run can take a moment to be listed
  run=$(gh run list -R $REPO --workflow "$wf" --commit "$sha" ${ev[@]+"${ev[@]}"} -L 1 --json databaseId -q '.[0].databaseId' 2>/dev/null)
  [ -n "$run" ] && break
  sleep 30
done
[ -n "$run" ] || { echo "CI $wf none ${sha:0:9} no-run-found"; exit 2; }
gh run watch "$run" -R $REPO --interval 120 >/dev/null 2>&1
url=$(gh run view "$run" -R $REPO --json url -q .url)
if [ "$wf" = batch-boot.yml ]; then
  verdict=$(gh run view "$run" -R $REPO --json jobs -q '[.jobs[]|select(.name=="rail-gate")|.conclusion][0] // "no-rail-gate"')
  verdict="rail-gate=$verdict"; ok=$([ "$verdict" = rail-gate=success ] && echo 1 || echo 0)
else
  verdict=$(gh run view "$run" -R $REPO --json conclusion -q .conclusion); ok=$([ "$verdict" = success ] && echo 1 || echo 0)
fi
echo "CI $wf $run ${sha:0:9} $verdict $url"
[ "$ok" = 1 ]
