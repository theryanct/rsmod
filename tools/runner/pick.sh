#!/usr/bin/env bash
# The "pick" job (ubuntu-latest, ~10 s): where should the next job run? Prints runs-on JSON to
# $GITHUB_OUTPUT as `runs_on`. NOT wired into any workflow yet (step 0 trial first).
#
# rsmod-pc only when ALL hold, else ubuntu-latest (CI never waits on the PC):
#   - event is push or workflow_dispatch, by theryanct (never pull_request: public repo)
#   - repo variable RUNNER_PAUSE != 1 (passed in as $RUNNER_PAUSE)
#   - the rsmod-pc runner is online and not busy (needs $GH_TOKEN = secrets.RUNNER_QUERY_TOKEN)
# Any API error -> ubuntu-latest.
set -u
hosted='"ubuntu-latest"'
self='["self-hosted","rsmod-pc"]'
pick=$hosted
why=""
if [ "${GITHUB_EVENT_NAME:-}" != "push" ] && [ "${GITHUB_EVENT_NAME:-}" != "workflow_dispatch" ]; then
  why="event ${GITHUB_EVENT_NAME:-?}"
elif [ "${GITHUB_ACTOR:-}" != "theryanct" ]; then
  why="actor ${GITHUB_ACTOR:-?}"
elif [ "${RUNNER_PAUSE:-0}" = "1" ]; then
  why="RUNNER_PAUSE=1"
elif [ -z "${GH_TOKEN:-}" ]; then
  why="no RUNNER_QUERY_TOKEN"
else
  state=$(curl -fsS --max-time 10 -H "Authorization: Bearer $GH_TOKEN" -H "Accept: application/vnd.github+json" \
    "https://api.github.com/repos/${GITHUB_REPOSITORY}/actions/runners" 2>/dev/null \
    | jq -r '.runners[] | select(.name=="rsmod-pc") | "\(.status) \(.busy)"' 2>/dev/null)
  if [ "$state" = "online false" ]; then pick=$self; why="rsmod-pc online+idle"; else why="rsmod-pc: ${state:-not registered/API error}"; fi
fi
echo "pick: $pick ($why)"
echo "runs_on=$pick" >> "${GITHUB_OUTPUT:-/dev/null}"
