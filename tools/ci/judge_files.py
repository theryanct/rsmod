#!/usr/bin/env python3
"""Which copy judged a release (release 3, F4 addition 1, 12-23).

verify.py writes an early-route record from whatever checkout it runs in, normally the release commit's own. An R that edits
verify.py to say yes would vouch for itself. So the record carries `judge_blobs`: the sha256 of every file that decides the
early route, read from the checkout verify ran from. The owner's gate_eval compares them with origin/main's at merge time and
refuses any difference. This file only says which files and how they are hashed; it decides nothing.

  judge_files.py blobs [root]          print {path: sha256} as JSON (root: the checkout, default .)
  judge_files.py same <root> <ref>     exit 0 when root's blobs equal those of git ref <ref> in root, else 1 and the paths
"""
import hashlib
import json
import os
import subprocess
import sys

# The judges (ENTRY) and every tools/ci module they import, at any depth: judge_files_test.py derives this closure from
# the imports again and is red when a module is added or left out, so an edit to a helper can't judge unseen.
ENTRY = ("verify", "early_boot", "short_release", "bundle_check", "rail_rows", "judge_files")
JUDGE_FILES = (
    "tools/ci/affected_tests.py", "tools/ci/baseline_ratchet.py", "tools/ci/bundle_check.py", "tools/ci/early_boot.py",
    "tools/ci/integ_evidence.py", "tools/ci/judge_files.py", "tools/ci/list_keys.py", "tools/ci/rail_rows.py",
    "tools/ci/release_evidence.py", "tools/ci/reuse_lines.py", "tools/ci/short_release.py", "tools/ci/stage_invisible.py",
    "tools/ci/uses.py", "tools/ci/verify.py", "tools/ci/verify_logic.py", "tools/ci/verify_modes.py",
)


def closure(ci_dir, entry=ENTRY):
    """Sorted tools/ci paths of [entry] and every module of [ci_dir] they import (import x / from x import, any depth)."""
    import ast
    seen, todo = set(), list(entry)
    while todo:
        m = todo.pop()
        p = os.path.join(ci_dir, m + ".py")
        if m in seen or not os.path.isfile(p):
            continue
        seen.add(m)
        with open(p, encoding="utf-8") as f:
            tree = ast.parse(f.read())
        for n in ast.walk(tree):
            if isinstance(n, ast.Import):
                todo += [a.name.split(".")[0] for a in n.names]
            elif isinstance(n, ast.ImportFrom) and n.module and not n.level:
                todo.append(n.module.split(".")[0])
    return tuple(sorted(f"tools/ci/{m}.py" for m in seen))
MISSING = "missing"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def blobs(root):
    """{path: sha256 of its bytes, or "missing"} for every judge file in [root]'s working tree."""
    out = {}
    for p in JUDGE_FILES:
        try:
            with open(os.path.join(root, p), "rb") as f:
                out[p] = digest(f.read())
        except FileNotFoundError:
            out[p] = MISSING
    return out


def blobs_at(root, ref, run=subprocess.run):
    """The same for git ref [ref] in [root]; a file the ref lacks is "missing". RuntimeError when git can't answer."""
    out = {}
    for p in JUDGE_FILES:
        r = run(["git", "-C", root, "cat-file", "-e", f"{ref}:{p}"], capture_output=True)
        if r.returncode:
            # Missing at the ref, or the ref itself unreadable: tell them apart.
            if run(["git", "-C", root, "rev-parse", "--verify", "--quiet", f"{ref}^{{commit}}"], capture_output=True).returncode:
                raise RuntimeError(f"{ref} is not a commit in {root}")
            out[p] = MISSING
            continue
        r = run(["git", "-C", root, "cat-file", "blob", f"{ref}:{p}"], capture_output=True)
        if r.returncode:
            raise RuntimeError(f"git cannot read {ref}:{p}")
        out[p] = digest(r.stdout)
    return out


def differ(got, want):
    """[paths] where two blob maps disagree; a map that names other files than JUDGE_FILES differs everywhere."""
    if set(got) != set(JUDGE_FILES) or set(want) != set(JUDGE_FILES):
        return sorted(set(got) | set(want) | set(JUDGE_FILES))
    return [p for p in JUDGE_FILES if got[p] != want[p] or got[p] == MISSING]


def main(argv, out=sys.stdout):
    if argv[:1] == ["blobs"] and len(argv) <= 2:
        json.dump(blobs(argv[1] if len(argv) == 2 else "."), out, sort_keys=True)
        out.write("\n")
        return 0
    if argv[:1] == ["same"] and len(argv) == 3:
        try:
            bad = differ(blobs(argv[1]), blobs_at(argv[1], argv[2]))
        except RuntimeError as e:
            print(f"JUDGE-FILES unreadable: {e}", file=out)
            return 1
        print("JUDGE-FILES " + (f"differ from {argv[2]}: " + ", ".join(bad) if bad else f"same as {argv[2]}"), file=out)
        return 1 if bad else 0
    print(__doc__, file=out)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
