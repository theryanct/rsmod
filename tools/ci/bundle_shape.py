#!/usr/bin/env python3
"""Would the merge check take this commit as a release (integ/**)? Asked before its run, not after it (2026-12-20: a small fix
on top of the release line would have been refused only after the whole run). It is bundle_check.py itself, with the recorded
SHIPs and the real rail rows; only the run and its test results, which don't exist yet, are assumed to be green.

A release line is main plus merges. A commit counts as one when the merges since main bring in two or more branches that are not
in main, or with --integ. Anything else is an ordinary branch: nothing to say.
Usage: bundle_shape.py [--integ] [sha]      on a clean checkout of the sha. Exit 1 when it would be refused.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bundle_check  # noqa: E402

RUN = ({"databaseId": 0, "status": "completed", "conclusion": "success", "event": "push", "headBranch": "integ/assumed"},
       [(n, "success") for n in ("boot", "rail-gate", "base / static", "base / unit", "base / ingame", "base / verdict")],
       ["mode=affected (assumed)", "op_coverage: assumed"])


class AssumedRun:
    id = 0

    def signals(self, signals, job=None):
        return {s: "(assumed)" for s in signals}


class AllRan(dict):
    """Test results in which every class ran one green test; it remembers which were asked for."""
    def __init__(self):
        super().__init__()
        self.asked = set()

    def get(self, key, default=None):
        self.asked.add(key)
        return 1, 0

    __getitem__ = get

    def __contains__(self, key):
        return True


def brought_in(repo, sha, main_ref="origin/main"):
    """The branches that merges on the line from main to sha bring in, as far as they are not in main."""
    base = bundle_check.git(repo, "merge-base", main_ref, sha).stdout.strip()
    rows = bundle_check.git(repo, "log", "--first-parent", "--format=%P", f"{base}..{sha}").stdout.splitlines()
    return [p for r in rows for p in r.split()[1:]
            if bundle_check.git(repo, "merge-base", "--is-ancestor", p, main_ref, check=False).returncode]


def shape(repo, sha, load, rail, main_ref="origin/main"):
    """-> (accepted, lines to print). A last merge that had a conflict needs a SHIP of its own, which comes after this check."""
    ran = AllRan()
    ok, lines, detail = bundle_check.check(repo, sha, load, main_ref=main_ref, run=RUN, rail=rail, counts=ran)
    bad = [x for x in lines if x.startswith("FAIL")]
    waits = not ok and not load(sha) and len(bad) == 1 and bad[0].startswith(f"FAIL merge {sha[:9]} not clean")
    out = [x for x in bad if not waits]
    if waits:
        out.append(f"still needed: a SHIP on {sha[:9]} itself, because its merge had a conflict or an edit")
    out += [f"must be among the tests of its run: {c}" for c in sorted(ran.asked)]
    out.append(f"BUNDLE-SHAPE {sha[:9]} {'accepted' if ok or waits else 'REFUSED'}: {detail} (the run itself is still assumed green)")
    return ok or waits, out


def main(argv):
    forced = "--integ" in argv
    argv = [a for a in argv if a != "--integ"]
    sha = bundle_check.git(".", "rev-parse", (argv or ["HEAD"])[0] + "^{commit}").stdout.strip()
    n = len(brought_in(".", sha))
    if not forced and n < 2:
        print(f"BUNDLE-SHAPE {sha[:9]} is no release line ({n} branch(es) merged in): nothing to check")
        return 0
    import verify  # noqa: PLC0415 (needs check_record.py beside the merge gate, so only on the laptop)
    ok, out = shape(os.getcwd(), sha, lambda s: verify.check_record.load(verify.REPO, s),
                    lambda item, text, base, head: verify.constituent_rail(item, text, AssumedRun(), base, head))
    print("\n".join(out))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
