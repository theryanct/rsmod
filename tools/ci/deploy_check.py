#!/usr/bin/env python3
"""Deploy check (v8 §4 R2; manager-reviewed 2026-12-12). Decides what the live server may move to:
every first-parent commit from the live HEAD to the target must map to a PR head that passes the merge
gate (gate_eval.eval_head) with a head tree equal to the merged tree (gate_eval.eval_range).

  deploy_check.py <live_head> <target> [--pinned] [--waive <sha,sha> --reason "<why>"]
                  [--repo-dir D] [--out DIR] [--cache DIR]

Exit code is the contract (the deploy script branches on it and treats ANY other code as refuse):
  0  deploy the target                 DEPLOY-CHECK action=deploy sha=<target> head=<pr head> ...
  3  deploy the longest passing prefix DEPLOY-CHECK action=deploy sha=<last_good> head=<its pr head> partial=1
  4  nothing to deploy past live       DEPLOY-CHECK action=none sha=<live>
  1  refused                           DEPLOY-CHECK action=refuse reason=...
`head` is the PR head of the deployed commit: its tree equals the commit's (checked), so the deploy
script may reuse that head's CI install when the main commit's artifact has expired.

Waivers (an override) name the exact commits they cover and need a reason: a named failing step is
passed and logged; any other failing step stops the range as usual; a named commit outside the range
refuses. A refused range (diverged, rolled back, git/gh failure) is never waived.

--pinned: the copy the deploy task runs (installed from origin/main, never a branch). Its folder must
hold pinned.provenance.json {"commit", "files": {name: sha256}} matching deploy_check.py, gate_eval.py
and merge-gate.json byte for byte; missing or mismatched -> refuse. merge-gate.json is then read from
that folder, so the hook's require list is pinned with it.

The decision is the pure decide(); tools/ci/deploy_check_test.py pins it in Batch boot.
"""
import hashlib
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = "theryanct/rsmod"
PINNED_FILES = ("deploy_check.py", "gate_eval.py", "merge-gate.json")
RC = {"deploy": 0, "partial": 3, "none": 4, "refuse": 1}


def apply_waivers(result, waive):
    """Steps whose commit starts with a waived prefix pass (marked waived); the range is recomputed
    like gate_eval.eval_range. -> (result, error)."""
    if not waive:
        return result, None
    steps = result.get("steps", [])
    for w in waive:
        if len(w) < 7:
            return None, f"waiver {w!r} is shorter than 7 characters"
        if not any(s["commit"].startswith(w) for s in steps):
            return None, f"waived commit {w} is not in the range"
    out, stop, last_good = [], None, result.get("live")
    for s in steps:
        s = dict(s)
        if not s["ok"] and any(s["commit"].startswith(w) for w in waive):
            s.update(ok=True, waived=s["reasons"], reasons=[])
        if not s["ok"] and stop is None:
            stop = {"commit": s["commit"], "pr": s.get("pr"), "reasons": s["reasons"]}
        if stop is None:
            last_good = s["commit"]
        out.append(s)
    return {"ok": stop is None, "last_good": last_good, "stop": stop, "steps": out, "live": result.get("live")}, None


def decide(live, target, result, error, waive=None, reason=None):
    """result: gate_eval.eval_range output (None with error). waive: commit prefixes or None.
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
    head = next((s.get("head") for s in result["steps"] if s["commit"] == good), None)
    out.update(action="deploy", sha=good, head=head, partial=good != target)
    return out


def rc(d):
    if d["action"] == "deploy":
        return RC["partial"] if d["partial"] else RC["deploy"]
    return RC[d["action"]]


def line(d):
    if d["action"] == "refuse":
        return f"DEPLOY-CHECK action=refuse reason={d['reason']}"
    if d["action"] == "none":
        return f"DEPLOY-CHECK action=none sha={d['sha']}"
    w = ",".join(c[:9] for c in d["waived"]) or "-"
    return f"DEPLOY-CHECK action=deploy sha={d['sha']} head={d['head']} partial={int(d['partial'])} waived={w}"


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


def cacheable(result):
    """Only a fully passing range is cached: a failing step may pass later (a review recorded, CI
    rerun), and a cached failure would hide that from every re-check of the same (live, target)."""
    return bool(result and result.get("ok"))


def evaluate(live, target, cwd, require, cache):
    """gate_eval.collect + eval_range, cached per (live, target) when the whole range passes (the
    watch loop would otherwise spend ~3 gh calls per commit every minute)."""
    cp = cache and os.path.join(cache, f"{live}_{target}.json")
    if cp and os.path.isfile(cp):
        try:
            return json.load(open(cp, encoding="utf-8")), None
        except ValueError:
            pass
    import gate_eval
    steps, error = gate_eval.collect(REPO, live, target, cwd, require=require, load_record=_load_record)
    if error:
        return None, error
    result = gate_eval.eval_range(live, steps)
    if cp and cacheable(result):
        os.makedirs(cache, exist_ok=True)
        with open(cp, "w", encoding="utf-8") as f:
            json.dump(result, f)
    return result, None


def main(argv):
    opts, pos, i = {}, [], 0
    valued = ("--waive", "--reason", "--repo-dir", "--out", "--cache")
    while i < len(argv):
        if argv[i] in valued:
            if i + 1 >= len(argv):
                print(f"DEPLOY-CHECK action=refuse reason={argv[i]} needs a value")
                return RC["refuse"]
            opts[argv[i]] = argv[i + 1]
            i += 2
        elif argv[i] == "--pinned":
            opts["--pinned"] = True
            i += 1
        else:
            pos.append(argv[i])
            i += 1
    if len(pos) != 2 or not all(len(p) == 40 for p in pos):
        print("DEPLOY-CHECK action=refuse reason=usage: deploy_check.py <live_head> <target> (full 40-char shas)")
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
            result, error = evaluate(live, target, opts.get("--repo-dir", os.getcwd()), require, opts.get("--cache"))
    d = decide(live, target, result, error, waive, opts.get("--reason"))
    print(line(d))
    for s in (result or {}).get("steps", []):
        print(f"  {s['commit'][:9]} #{s.get('pr')} {'ok' if s['ok'] else 'FAIL: ' + '; '.join(s['reasons'])}")
    if opts.get("--out"):
        os.makedirs(opts["--out"], exist_ok=True)
        with open(os.path.join(opts["--out"], f"{target}.json"), "w", encoding="utf-8") as f:
            json.dump({"live": live, "target": target, "decision": d, "result": result, "error": error}, f, indent=1)
    return rc(d)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
