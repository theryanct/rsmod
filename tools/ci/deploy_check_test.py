#!/usr/bin/env python3
"""Fixtures for tools/ci/deploy_check.py (must-deploy, must-stop, must-refuse), run in Batch boot.
Ranges are real gate_eval.eval_range outputs over hand-built steps.
Prints DEPLOY-CHECK-FIXTURES cases=N ok=K; exit 1 when any case decides wrongly."""
import hashlib
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import deploy_check as dc  # noqa: E402
import gate_eval as ge  # noqa: E402

LIVE, A, B, C = "live000000", "aaaa111111", "bbbb222222", "cccc333333"


def step(c, ok=True, tree_ok=True, pr=1):
    return {"commit": c, "commit_tree": "t" + c, "pr": pr, "head": "h" + c if pr else None,
            "head_tree": ("t" if tree_ok else "x") + c, "head_eval": {"ok": ok, "problems": [] if ok else ["CI red"]}}


def rng(*steps):
    return ge.eval_range(LIVE, list(steps))


def d(target, result, error=None, waive=None, reason=None):
    r = dc.decide(LIVE, target, result, error, waive, reason)
    return (r["action"], r["sha"], r["partial"], dc.rc(r))


# Pinned folder contents and a provenance that matches them.
FILES = {"deploy_check.py": b"dc", "gate_eval.py": b"ge", "merge-gate.json": b"{}"}
PROV = json.dumps({"commit": "x", "files": {n: hashlib.sha256(b).hexdigest() for n, b in FILES.items()}}).encode()


def prov(files=FILES, p=PROV):
    allf = dict(files, **{"pinned.provenance.json": p}) if p is not None else dict(files)
    return dc.provenance_error("x", read=lambda n: allf[n])


CASES = [
    ("all pass -> deploy target, rc 0", d(C, rng(step(A), step(B), step(C))), ("deploy", C, False, 0)),
    ("empty range -> none, rc 4", d(LIVE, rng()), ("none", LIVE, False, 4)),
    ("stop at 3rd -> prefix B, rc 3", d(C, rng(step(A), step(B), step(C, ok=False))), ("deploy", B, True, 3)),
    ("stop at 2nd: later passes do not count", d(C, rng(step(A), step(B, ok=False), step(C))), ("deploy", A, True, 3)),
    ("first step fails -> none, rc 4", d(C, rng(step(A, ok=False), step(B))), ("none", LIVE, False, 4)),
    ("tree mismatch stops", d(B, rng(step(A), step(B, tree_ok=False))), ("deploy", A, True, 3)),
    ("commit with no PR stops", d(B, rng(step(A, pr=None), step(B))), ("none", LIVE, False, 4)),
    ("deploy names the PR head (artifact fallback)",
     dc.decide(LIVE, C, rng(step(A), step(B, ok=False)), None)["head"], "h" + A),
    # waivers name commits; anything else still stops
    ("waive the named failing commits -> target",
     d(C, rng(step(A, ok=False), step(B, ok=False), step(C)), waive=[A[:9], B[:9]], reason="Ryan OK: #272/#273"),
     ("deploy", C, False, 0)),
    ("waiver does not cover an unnamed failing step",
     d(C, rng(step(A, ok=False), step(B), step(C, ok=False)), waive=[A[:9]], reason="Ryan OK: #272"),
     ("deploy", B, True, 3)),
    ("waived commits are reported",
     dc.decide(LIVE, B, rng(step(A, ok=False), step(B)), None, [A[:9]], "Ryan OK")["waived"], [A]),
    ("waiver without a reason refused", d(C, rng(step(A, ok=False)), waive=[A[:9]], reason=" ")[3], 1),
    ("reason without a waiver refused", d(C, rng(step(A)), reason="because")[3], 1),
    ("waiver naming a commit outside the range refused", d(C, rng(step(A, ok=False)), waive=["deadbeef1"], reason="x")[3], 1),
    ("waiver shorter than 7 chars refused", d(C, rng(step(A, ok=False)), waive=["aaaa"], reason="x")[3], 1),
    ("diverged range refused", d(C, None, error="target does not descend from live")[3], 1),
    ("a waiver never covers a refused range", d(C, None, error="diverged", waive=[A[:9]], reason="please")[3], 1),
    ("missing evaluation refused", d(C, None)[3], 1),
    # output line
    ("line: prefix deploy",
     dc.line(dc.decide(LIVE, C, rng(step(A), step(B, ok=False)), None)),
     f"DEPLOY-CHECK action=deploy sha={A} head=h{A} partial=1 waived=-"),
    ("line: refuse", dc.line(dc.decide(LIVE, C, None, "gh failed")), "DEPLOY-CHECK action=refuse reason=gh failed"),
    # pinned copy provenance
    ("provenance: all files match", prov(), None),
    ("provenance: an edited file refuses", prov(files=dict(FILES, **{"gate_eval.py": b"edited"})) is not None, True),
    ("provenance: missing provenance file refuses", prov(p=None) is not None, True),
    ("provenance: a file missing from the folder refuses",
     prov(files={k: v for k, v in FILES.items() if k != "merge-gate.json"}) is not None, True),
    ("provenance: bad json refuses", prov(p=b"{") is not None, True),
    # cache: a failure must be re-evaluated next time
    ("cache: a passing range is cached", dc.cacheable(rng(step(A))), True),
    ("cache: a failing range is not cached", dc.cacheable(rng(step(A), step(B, ok=False))), False),
    ("cache: no result is not cached", dc.cacheable(None), False),
    # cli
    ("cli: no args refused", dc.main([]), 1),
    ("cli: short shas refused", dc.main(["abc1234", "def5678"]), 1),
    ("cli: flag with no value refused", dc.main(["a" * 40, "b" * 40, "--waive"]), 1),
]


def main():
    bad = 0
    for name, got, want in CASES:
        ok = got == want
        bad += not ok
        print(("ok   " if ok else "BAD  ") + name + ("" if ok else f": got {got!r}, want {want!r}"))
    print(f"DEPLOY-CHECK-FIXTURES cases={len(CASES)} ok={len(CASES) - bad}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
