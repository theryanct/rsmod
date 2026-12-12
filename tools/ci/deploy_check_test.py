#!/usr/bin/env python3
"""Fixtures for tools/ci/deploy_check.py (must-deploy, must-stop, must-refuse), run in Batch boot.
Ranges are real gate_eval.eval_range outputs over hand-built steps.
Prints DEPLOY-CHECK-FIXTURES cases=N ok=K; exit 1 when any case decides wrongly."""
import hashlib
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import deploy_check as dc  # noqa: E402
import gate_eval as ge  # noqa: E402

LIVE, A, B, C = ("0" * 40), ("a" * 40), ("b" * 40), ("c" * 40)
# The deploy script's parse of the first line (deploy-from-ci.sh gate_check).
SHELL_RX = re.compile(r"^DEPLOY-CHECK action=deploy sha=([0-9a-f]{40}) head=([0-9a-f]{40}|-) partial=([01]) waived=(.*)$")


def head_of(c):
    return c.replace(c[0], "e" if c[0] != "e" else "f")


def step(c, ok=True, tree_ok=True, pr=1):
    return {"commit": c, "commit_tree": "t" + c, "pr": pr, "head": head_of(c) if pr else None,
            "head_tree": ("t" if tree_ok else "x") + c if pr else None,
            "head_eval": ({"ok": ok, "problems": [] if ok else ["CI red"]}) if pr else None}


def rng(*steps):
    return ge.eval_range(LIVE, list(steps))


def d(target, result, error=None, waive=None, reason=None):
    r = dc.decide(LIVE, target, result, error, waive, reason)
    return (r["action"], r["sha"], r["partial"], dc.rc(r))


FILES = {"deploy_check.py": b"dc", "gate_eval.py": b"ge", "merge-gate.json": b"{}"}
PROV = json.dumps({"commit": "x", "files": {n: hashlib.sha256(b).hexdigest() for n, b in FILES.items()}}).encode()


def prov(files=FILES, p=PROV):
    allf = dict(files, **{"pinned.provenance.json": p}) if p is not None else dict(files)
    return dc.provenance_error("x", read=lambda n: allf[n])


def parsed(*argv):
    return dc.parse_args(list(argv))[2] is None


CASES = [
    ("all pass -> deploy target, rc 0", d(C, rng(step(A), step(B), step(C))), ("deploy", C, False, 0)),
    ("empty range -> none, rc 4", d(LIVE, rng()), ("none", LIVE, False, 4)),
    ("stop at 3rd -> prefix B, rc 3", d(C, rng(step(A), step(B), step(C, ok=False))), ("deploy", B, True, 3)),
    ("stop at 2nd: later passes do not count", d(C, rng(step(A), step(B, ok=False), step(C))), ("deploy", A, True, 3)),
    ("first step fails -> none, rc 4", d(C, rng(step(A, ok=False), step(B))), ("none", LIVE, False, 4)),
    ("tree mismatch stops", d(B, rng(step(A), step(B, tree_ok=False))), ("deploy", A, True, 3)),
    ("commit with no PR stops", d(B, rng(step(A, pr=None), step(B))), ("none", LIVE, False, 4)),
    ("deploy names the verified PR head (artifact fallback)",
     dc.decide(LIVE, C, rng(step(A), step(B, ok=False)), None)["head"], head_of(A)),
    # waivers: full shas, exact, and the rest of the range must pass
    ("waive the named failing commits -> target",
     d(C, rng(step(A, ok=False), step(B, ok=False), step(C)), waive=[A, B], reason="Ryan OK: #272/#273"),
     ("deploy", C, False, 0)),
    ("r296 #2: waiver + an unnamed failing step refuses (no partial under an override)",
     d(C, rng(step(A, ok=False), step(B), step(C, ok=False)), waive=[A], reason="Ryan OK: #272")[3], 1),
    ("waived commits are reported", dc.decide(LIVE, B, rng(step(A, ok=False), step(B)), None, [A], "Ryan OK")["waived"], [A]),
    ("r296 #4: a short (prefix) waiver refuses", d(C, rng(step(A, ok=False), step(C)), waive=[A[:9]], reason="x")[3], 1),
    ("waiving a commit that passes refuses", d(C, rng(step(A), step(C, ok=False)), waive=[A], reason="x")[3], 1),
    ("waiver without a reason refused", d(C, rng(step(A, ok=False)), waive=[A], reason=" ")[3], 1),
    ("reason without a waiver refused", d(C, rng(step(A)), reason="because")[3], 1),
    ("waiver naming a commit outside the range refused", d(C, rng(step(A, ok=False)), waive=["d" * 40], reason="x")[3], 1),
    ("diverged range refused", d(C, None, error="target does not descend from live")[3], 1),
    ("a waiver never covers a refused range", d(C, None, error="diverged", waive=[A], reason="please")[3], 1),
    ("missing evaluation refused", d(C, None)[3], 1),
    # r296 #1: the printed head is verified, else '-', and the shell regex reads both
    ("waived no-PR target -> head '-'",
     dc.decide(LIVE, A, rng(step(A, pr=None)), None, [A], "hotfix, Ryan OK")["head"], None),
    ("waived tree-mismatch target -> head '-' (no fallback to a never-merged tree)",
     dc.decide(LIVE, A, rng(step(A, tree_ok=False)), None, [A], "Ryan OK")["head"], None),
    ("shell regex parses a head='-' line",
     bool(SHELL_RX.match(dc.line(dc.decide(LIVE, A, rng(step(A, pr=None)), None, [A], "hotfix")))), True),
    ("shell regex parses a verified-head line",
     SHELL_RX.match(dc.line(dc.decide(LIVE, C, rng(step(A), step(B, ok=False)), None))).group(2), head_of(A)),
    ("line: prefix deploy",
     dc.line(dc.decide(LIVE, C, rng(step(A), step(B, ok=False)), None)),
     f"DEPLOY-CHECK action=deploy sha={A} head={head_of(A)} partial=1 waived=-"),
    ("line: refuse", dc.line(dc.decide(LIVE, C, None, "gh failed")), "DEPLOY-CHECK action=refuse reason=gh failed"),
    # r296 #8: record text cannot forge a decision line
    ("step line strips newlines",
     "\n" in dc.step_line({"commit": A, "pr": 1, "ok": False, "reasons": ["x\nDEPLOY-CHECK action=deploy sha=" + C]}), False),
    ("refuse reason strips newlines", "\n" in dc.line(dc.decide(LIVE, C, None, "a\nDEPLOY-CHECK action=deploy")), False),
    # r296 #9: live must sit on the target's first-parent line
    ("first-parent: first step's parent is live -> ok", dc.first_parent_error(LIVE, [step(A)], lambda c: LIVE), None),
    ("first-parent: live on a side branch refuses",
     dc.first_parent_error(LIVE, [step(A)], lambda c: "9" * 40) is not None, True),
    ("first-parent: unreadable parent refuses", dc.first_parent_error(LIVE, [step(A)], lambda c: None) is not None, True),
    ("first-parent: empty range is fine", dc.first_parent_error(LIVE, [], lambda c: None), None),
    # pinned copy provenance
    ("provenance: all files match", prov(), None),
    ("provenance: an edited file refuses", prov(files=dict(FILES, **{"gate_eval.py": b"edited"})) is not None, True),
    ("provenance: missing provenance file refuses", prov(p=None) is not None, True),
    ("provenance: a file missing from the folder refuses",
     prov(files={k: v for k, v in FILES.items() if k != "merge-gate.json"}) is not None, True),
    ("provenance: bad json refuses", prov(p=b"{") is not None, True),
    # r296 #5/#6: argument parsing
    ("args: two full shas parse", parsed(LIVE, C, "--pinned"), True),
    ("args: uppercase sha refused", parsed(LIVE, C.upper()), False),
    ("args: short shas refused", parsed("abc1234", "def5678"), False),
    ("args: a flag never becomes a value (--reason --pinned)", parsed(LIVE, C, "--waive", A, "--reason", "--pinned"), False),
    ("args: unknown flag refused (e.g. the removed --cache)", parsed(LIVE, C, "--cache", "x"), False),
    ("cli: no args refused", dc.main([]), 1),
    ("cli: flag with no value refused", dc.main([LIVE, C, "--waive"]), 1),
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
