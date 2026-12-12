#!/usr/bin/env bash
# Local static check (S1): every build-free gate the Batch boot job runs, read from
# .github/workflows/batch-boot.yml, plus two local-only checks. No gradle. Run from any checkout.
#   RSMOD_CACHE  a complete game cache, copied (never linked) into .data/cache/vanilla when that is
#                absent (needed once per checkout)
#   WIKI_CACHE   optional: also grade every quest spec against the local Wiki copy
# Exit 0 only if no step is red and no boot step is unclassified. Options: --list (classify only),
# --changed [BASE] (laptop: skip steps whose listed inputs did not change; CI always runs it full).
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
export LOCAL_CHECK_BASH="$BASH"
py=python3
python3 -c "" >/dev/null 2>&1 || py=python
exec "$py" -I tools/ci/local_check.py "$@"
