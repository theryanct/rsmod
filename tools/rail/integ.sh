#!/usr/bin/env bash
# Usage: integ.sh <batch name> <branch> [branch ...]
# Builds integ/<batch> from origin/main by --no-ff merging each origin/<branch>; stops on any
# unresolved conflict (leaves the merge in progress for manual resolution), then checks conflict
# markers and .sym duplicate ids/names.
# Always merges the pushed origin/<branch>, never a local branch of that name: verify.py's
# bundle row needs each merge's second parent to be the exact sha that passed the gate. Fixups go on
# the constituent branch (re-gated), never as commits on the bundle.
# W: the worktree to build the bundle in (default: the current directory).
set -u
W="${W:-$PWD}"
cd "$W" || exit 1
batch=$1; shift
git fetch -q origin || exit 1
git switch -q -C "integ/$batch" origin/main || exit 1
for b in "$@"; do
  echo "== merge $b"
  ref="origin/$b"
  git rev-parse -q --verify "$ref" >/dev/null || { echo "no $ref (push the gated branch first)"; exit 1; }
  if ! git merge -q --no-ff --no-edit "$ref"; then
    echo "CONFLICT in $b:"; git diff --name-only --diff-filter=U
    exit 2
  fi
done
if git grep -n '^<<<<<<< ' -- . ':!*.md' >/dev/null; then echo "CONFLICT MARKERS LEFT"; exit 3; fi
fail=0
for f in .data/symbols/*.sym; do
  d1=$(cut -f1 "$f" | sort | uniq -d | head -3); d2=$(cut -f2 "$f" | sort | uniq -d | head -3)
  if [ -n "$d1$d2" ]; then echo "SYM DUP $f: ids[$d1] names[$d2]"; fail=1; fi
done
[ $fail = 0 ] && echo "merged OK: $(git rev-parse --short HEAD)"
[ $fail = 0 ] || echo "SYM DUP: fix on the constituent branch, re-gate it, then rebuild this bundle (no fixup commits on integ/*)"
exit $fail
