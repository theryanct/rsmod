#!/usr/bin/env python3
"""Deploy check (v8 §4 R2; manager-reviewed 2026-12-12). Decides what the live server may move to:
every first-parent commit from the live HEAD to the target must map to a PR head that passes the merge
gate (gate_eval.eval_head) with a head tree equal to the merged tree (gate_eval.eval_range).

  deploy_check.py <live_head> <target> [--pinned] [--waive <sha,sha> --reason "<why>"]
                  [--repo-dir D] [--out DIR]

Exit code is the contract (the deploy script branches on it and treats ANY other code as refuse):
  0  deploy the target                 DEPLOY-CHECK action=deploy sha=<target> head=<pr head|-> ...
  3  deploy the longest passing prefix DEPLOY-CHECK action=deploy sha=<last_good> head=<pr head|-> partial=1
  4  nothing to deploy past live       DEPLOY-CHECK action=none sha=<live>
  1  refused                           DEPLOY-CHECK action=refuse reason=...
Only the FIRST line is the decision; step lines follow, indented and sanitized.
`head` is the deployed commit's PR head only when its tree was checked equal to the commit's tree; the
deploy script may then reuse that head's CI install when the main commit's artifact expired. A waived
step (no PR, tree mismatch) prints head=- and gets no fallback.

Waivers (an override) name the exact commits they cover, as full 40-char shas, and need a reason. With
a waiver the whole range must then pass: any other failing step refuses (no partial deploy under an
override). A named commit outside the range, or one that does not fail, refuses. A refused range
(diverged, rolled back, live not on the target's first-parent line) is never waived. Per-step gh/git
failures (no PR found, tree unknown) fail that step; they can be waived only by naming the commit.

No cache: a pass is not durable (a review section can be overwritten, evidence deleted, CI rerun red),
so every run evaluates afresh. The deploy task runs once per (live, main) pair (auto-deploy-once marks
a blocked pair), so the gh cost is one evaluation per new main.

--pinned: the copy the deploy task runs (installed from origin/main, never a branch). Its folder must
hold pinned.provenance.json {"commit", "files": {name: sha256}} matching deploy_check.py, gate_eval.py
and merge-gate.json byte for byte; missing or mismatched -> refuse. merge-gate.json is then read from
that folder, so the hook's require list is pinned with it. Provenance catches corruption and stale
copies, not deliberate tampering by someone who can write the folder.

The decision is the pure decide(); tools/ci/deploy_check_test.py pins it in Batch boot.
"""
import hashlib
import json
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = "theryanct/rsmod"
PINNED_FILES = ("deploy_check.py", "gate_eval.py", "merge-gate.json")
RC = {"deploy": 0, "partial": 3, "none": 4, "refuse": 1}
SHA_RX = re.compile(r"^[0-9a-f]{40}$")


def apply_waivers(result, waive):
    """Steps whose commit is exactly a waived sha pass (marked waived). -> (result, error): with any
    waiver, a remaining failing step is an error (refuse), never a partial deploy."""
    if not waive:
        return result, None
    steps = result.get("steps", [])
    for w in waive:
        if not SHA_RX.match(w):
            return None, f"waiver {w!r} is not a full 40-char lowercase sha"
        s = next((s for s in steps if s["commit"] == w), None)
        if s is None:
            return None, f"waived commit {w[:9]} is not in the range"
        if s["ok"]:
            return None, f"waived commit {w[:9]} does not fail (waive only what fails)"
    out = []
    for s in steps:
        s = dict(s)
        if not s["ok"] and s["commit"] in waive:
            s.update(ok=True, waived=s["reasons"], reasons=[])
        out.append(s)
    bad = [s for s in out if not s["ok"]]
    if bad:
        return None, (f"waiver given but {bad[0]['commit'][:9]} (#{bad[0].get('pr')}) still fails: "
                      + "; ".join(bad[0]["reasons"])[:200])
    last = out[-1]["commit"] if out else result.get("live")
    return {"ok": True, "last_good": last, "stop": None, "steps": out, "live": result.get("live")}, None


def verified_head(step):
    """The step's PR head, only when it exists and its tree equals the merged commit's tree."""
    if step and step.get("head") and step.get("commit_tree") and step.get("commit_tree") == step.get("head_tree"):
        return step["head"]
    return None


def decide(live, target, result, error, waive=None, reason=None):
    """result: gate_eval.eval_range output (None with error). waive: full shas or None.
    -> {"action": deploy|none|refuse, "sha", "head", "partial", "waived", "reason", "stop"}"""
    out = {"action": "refuse", "sha": None, "head": None, "partial": False, "waived": [], "reason": None, "stop": None}
    if waive and not (reason or "").strip():
        out["reason"] = "--waive needs --reason"
        return out
    if reason and not waive:
        out["reason"] = "--reason without --waive"
        return out
    if error or result is None:
        out["reason"] = error or "no evaluation"
        return out
    result, werr = apply_waivers(dict(result, live=live), waive)
    if werr:
        out["reason"] = werr
        return out
    out["stop"] = result.get("stop")
    out["waived"] = [s["commit"] for s in result["steps"] if s.get("waived")]
    if out["waived"]:
        out["reason"] = reason.strip()
    good = target if result.get("ok") else (result.get("last_good") or live)
    if good == live:
        out.update(action="none", sha=live)
        return out
    step = next((s for s in result["steps"] if s["commit"] == good), None)
    out.update(action="deploy", sha=good, head=verified_head(step), partial=good != target)
    return out


def rc(d):
    if d["action"] == "deploy":
        return RC["partial"] if d["partial"] else RC["deploy"]
    return RC[d["action"]]


def _clean(text):
    """One line, no control characters: record text must never forge a DEPLOY-CHECK line."""
    return re.sub(r"[\x00-\x1f\x7f]+", " ", str(text))


def line(d):
    if d["action"] == "refuse":
        return f"DEPLOY-CHECK action=refuse reason={_clean(d['reason'])}"
    if d["action"] == "none":
        return f"DEPLOY-CHECK action=none sha={d['sha']}"
    w = ",".join(c[:9] for c in d["waived"]) or "-"
    return f"DEPLOY-CHECK action=deploy sha={d['sha']} head={d['head'] or '-'} partial={int(d['partial'])} waived={w}"


def step_line(s):
    return "  " + _clean(f"{s['commit'][:9]} #{s.get('pr')} "
                         + ("ok" + (" (WAIVED)" if s.get("waived") else "") if s["ok"] else "FAIL: " + "; ".join(s["reasons"])))


def provenance_error(folder, read=None):
    """None when every pinned file matches pinned.provenance.json; else why not (fails closed)."""
    read = read or (lambda n: open(os.path.join(folder, n), "rb").read())
    try:
        prov = json.loads(read("pinned.provenance.json"))
        files = prov["files"]
        for n in PINNED_FILES:
            if hashlib.sha256(read(n)).hexdigest() != files[n]:
                return f"{n} does not match pinned.provenance.json (reinstall from origin/main)"
    except Exception as e:  # noqa: BLE001  (missing file, bad json, missing key: all refuse)
        return f"pinned copy unverifiable ({type(e).__name__}: {e})"
    return None


def require_list(path):
    """merge-gate.json's require list for the repo (the hook's own); missing -> None (refuse)."""
    try:
        reg = json.load(open(path, encoding="utf-8"))
    except (OSError, ValueError):
        return None
    conf = {k.lower(): v for k, v in reg.items() if not k.startswith("_")}.get(REPO.lower()) or {}
    return conf.get("require")


def _load_record(sha):
    p = os.path.join(os.path.expanduser("~"), ".claude", "checks", REPO.replace("/", "_"), f"{sha}.json")
    try:
        return json.load(open(p, encoding="utf-8"))
    except (OSError, ValueError):
        return None


def first_parent_error(live, steps, parent_of):
    """live must sit ON the target's first-parent line: the first step's first parent is live.
    Otherwise (live on a side branch merged in later) a prefix of older main commits lacks live's
    changes and a partial deploy would silently roll back."""
    if steps and parent_of(steps[0]["commit"]) != live:
        return f"live {live[:9]} is not on the target's first-parent line (first step {steps[0]['commit'][:9]})"
    return None


def evaluate(live, target, cwd, require):
    import gate_eval
    steps, error = gate_eval.collect(REPO, live, target, cwd, require=require, load_record=_load_record)
    if error:
        return None, error

    def parent_of(c):
        r = subprocess.run(["git", "rev-parse", f"{c}^1"], cwd=cwd, capture_output=True, text=True)
        return r.stdout.strip() if r.returncode == 0 else None

    error = first_parent_error(live, steps, parent_of)
    if error:
        return None, error
    return gate_eval.eval_range(live, steps), None


def parse_args(argv):
    """-> (opts, positional, error). A valued flag never takes another flag as its value (an empty,
    unquoted shell variable would otherwise eat --pinned)."""
    opts, pos, i = {}, [], 0
    valued = ("--waive", "--reason", "--repo-dir", "--out")
    while i < len(argv):
        a = argv[i]
        if a in valued:
            if i + 1 >= len(argv) or argv[i + 1].startswith("--"):
                return None, None, f"{a} needs a value"
            opts[a] = argv[i + 1]
            i += 2
        elif a == "--pinned":
            opts[a] = True
            i += 1
        elif a.startswith("--"):
            return None, None, f"unknown flag {a}"
        else:
            pos.append(a)
            i += 1
    if len(pos) != 2 or not all(SHA_RX.match(p) for p in pos):
        return None, None, "usage: deploy_check.py <live_head> <target> (full 40-char lowercase shas)"
    return opts, pos, None


def main(argv):
    opts, pos, err = parse_args(argv)
    if err:
        print(f"DEPLOY-CHECK action=refuse reason={err}")
        return RC["refuse"]
    live, target = pos
    waive = [w.strip() for w in opts["--waive"].split(",") if w.strip()] if "--waive" in opts else None
    gate_json = os.path.join(os.path.expanduser("~"), ".claude", "merge-gate.json")
    result, error = None, None
    if opts.get("--pinned"):
        error = provenance_error(HERE)
        gate_json = os.path.join(HERE, "merge-gate.json")
    if not error:
        sys.path.insert(0, HERE)  # gate_eval next to this file: the pinned install, or the repo's tools/ci
        require = require_list(gate_json)
        if not require:
            error = f"no require list for {REPO} in {gate_json}"
        else:
            result, error = evaluate(live, target, opts.get("--repo-dir", os.getcwd()), require)
    d = decide(live, target, result, error, waive, opts.get("--reason"))
    print(line(d))
    for s in (result or {}).get("steps", []):
        print(step_line(s))
    if opts.get("--out"):
        os.makedirs(opts["--out"], exist_ok=True)
        with open(os.path.join(opts["--out"], f"{target}.json"), "w", encoding="utf-8") as f:
            json.dump({"live": live, "target": target, "decision": d, "result": result, "error": error}, f, indent=1)
    return rc(d)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
