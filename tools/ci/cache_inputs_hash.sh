#!/usr/bin/env bash
# Prints the fingerprint of everything the cache packer reads: the SAME function the laptop deploy
# (rsmod-build-scripts/deploy-from-ci.sh cache_inputs_hash) and the live loop use, so a packed cache
# saved under this key is exactly what `install` would produce for this tree.
set -euo pipefail
{ git ls-tree -r HEAD -- api content | grep -vE '\.kt$'
  git grep -l -E '(Editor|Builder|References)\(\)' HEAD -- api content | sed 's/^HEAD://' | xargs -r git ls-tree HEAD --
  git ls-tree -r HEAD -- .data gradle build-logic api/cache api/cache-enricher api/type settings.gradle.kts
} | sort -u | sha1sum | cut -d' ' -f1
