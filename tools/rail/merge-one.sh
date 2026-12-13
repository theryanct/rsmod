#!/usr/bin/env bash
# merge-one.sh <ref> [phantom-base ...]: merge ref into current branch; union .sym conflicts;
# for other conflicts take "theirs" only if the CURRENT BRANCH's copy (HEAD, not origin/main, so an earlier merge in the stack is not lost) equals one of the given phantom bases
# (i.e. a squash-stack phantom), else stop (exit 2). Commits on success.
set -u; ref=$1; shift
git merge -q --no-ff --no-edit "$ref" >/dev/null 2>&1 && { echo "merged clean $ref"; exit 0; }
U=$(git diff --name-only --diff-filter=U)
[ -z "$U" ] && { echo "merge failed without conflicts: $ref"; exit 3; }
for f in $U; do
  case "$f" in
    content/quests/src/main/resources/*.toml|content/*/src/main/resources/*spawns*/*.toml) python -I "$(dirname "$0")/appendunion.py" "$f" >/dev/null; git add "$f"; echo "append union $f";;
    */quests/framework/QuestList.kt) python -I "$(dirname "$0")/symunion.py" "$f" >/dev/null; git add "$f"; echo "line union $f";;
    *.sym) python -I "$(dirname "$0")/symunion.py" "$f" >/dev/null; git add "$f"; echo "sym union $f";;
    *) ok=0; for b in "$@"; do git merge-base --is-ancestor "$b" "$ref" 2>/dev/null || continue
         # ref did not change the file since its phantom base: the conflict is only squash history -> ours
         git diff --quiet "$b" "$ref" -- "$f" && { ok=2; break; }
         # our side still equals the phantom base: only ref changed it -> theirs
         git diff --quiet "$b" HEAD -- "$f" && { ok=1; break; }; done
       if [ $ok = 1 ]; then git checkout --theirs -- "$f"; git add "$f"; echo "phantom->theirs $f";
       elif [ $ok = 2 ]; then git checkout --ours -- "$f"; git add "$f"; echo "phantom->ours $f";
       else echo "REAL CONFLICT $f"; fi;;
  esac
done
git diff --name-only --diff-filter=U | grep -q . && { echo "STOP: unresolved in $ref"; exit 2; }
git grep -q '^<<<<<<< ' -- . ':!*.md' && { echo "MARKERS LEFT"; exit 4; }
git commit -q --no-edit && echo "merged $ref"
