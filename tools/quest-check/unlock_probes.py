#!/usr/bin/env python3
"""Quest unlock-gate coverage (SpecPlayer M5 item 2, REPORT-ONLY, manager 2026-12-09). Stdlib, no gradle.

Finds every quest gate site in content/ and api/ src/main Kotlin, then says which ones some test
references (probed). A gate site is one of:
  complete_check  `isQuestComplete(QUEST)` outside the quest's own package (an unlock or a prereq)
  need_message    an authored "You need to complete <Quest> to ..." line (ad hoc var checks)
  equip_registry  a QuestEquipRequirements `Gate(QUEST, ...)` row; QuestEquipRequirementsTest
                  equips every one through HeldEquipOp before/after its quest, so these count
                  as probed when that test exists
Two sides per site, from test sources (src/integration, src/test):
  locked  a test contains one of the refusal lines authored next to the site (string literals of
          length >= 12 within 2 lines before / 10 after it, up to 40 chars matched): the test
          drives the gate while locked and hears it refuse
  open    a test names an object/class declared in the site's file (or its base name) AND the
          gating quest (const or display name): the test passes the gate with the quest done
probed = both sides. Static heuristics, report-only: they say a test reaches each side, not that
it asserts it.

Writes .data/integ/unlock-probes.tsv (quest, kind, file:line, probed, probe tests), prints
UNLOCK-PROBES sites=<n> probed=<n> unprobed=<n> and one UNPROBED line per unprobed site. Always
exits 0: not part of FINAL or the ship gate.
Usage: python3 -I tools/quest-check/unlock_probes.py [--repo .] [--out FILE]
"""
import argparse
import os
import re
import sys

COMPLETE_RX = re.compile(r"isQuestComplete\(\s*([A-Z][A-Z0-9_]+)\s*\)")
NEED_RX = re.compile(r'"You need to complete ([^"$]+?) to ')
GATE_RX = re.compile(r"\bGate\(\s*([A-Z][A-Z0-9_]+)\s*,")
DECL_RX = re.compile(r"^(?:public |internal |private )?(?:data |enum )?(?:object|class)\s+([A-Z]\w+)", re.M)
LIT_RX = re.compile(r'"((?:[^"\\]|\\.)*)"')
SKIP_DIRS = {".git", ".gradle", "build", ".data", "node_modules"}


def kt_files(root, kinds):
    for top in ("content", "api"):
        for dp, dns, fns in os.walk(os.path.join(root, top)):
            dns[:] = [d for d in dns if d not in SKIP_DIRS]
            norm = dp.replace("\\", "/")
            if not any(f"/src/{k}/" in norm + "/" for k in kinds):
                continue
            for fn in fns:
                if fn.endswith(".kt"):
                    yield os.path.join(dp, fn)


def quest_package_consts(root):
    """QUEST_CONST -> the quest's own package dir (a quest checking its own completion is not a gate)."""
    own = {}
    rx = re.compile(r"\bval\s+([A-Z][A-Z0-9_]+)\s*(?::\s*QuestDef)?\s*=\s*\n?\s*QuestDef\(")
    for p in kt_files(root, ("main",)):
        if "/content/quests/" not in p.replace("\\", "/"):
            continue
        text = open(p, encoding="utf-8", errors="replace").read()
        for m in rx.finditer(text):
            own[m.group(1)] = os.path.dirname(p)
    return own


def quest_display_names(root):
    """QUEST_CONST -> its QuestDef name (\"Plague City\"), for tests that use the display name."""
    out = {}
    rx = re.compile(r"\bval\s+([A-Z][A-Z0-9_]+)\s*(?::\s*QuestDef)?\s*=\s*\n?\s*QuestDef\(\s*\n?\s*(?:name\s*=\s*)?\"([^\"]+)\"")
    for p in kt_files(root, ("main",)):
        if "/content/quests/" in p.replace("\\", "/"):
            for m in rx.finditer(open(p, encoding="utf-8", errors="replace").read()):
                out[m.group(1)] = m.group(2)
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--repo", default=".")
    ap.add_argument("--out", default=os.path.join(".data", "integ", "unlock-probes.tsv"))
    a = ap.parse_args()
    root = a.repo
    own = quest_package_consts(root)
    display = quest_display_names(root)
    sites = []  # (quest, kind, path, line, decls)
    for p in kt_files(root, ("main",)):
        text = open(p, encoding="utf-8", errors="replace").read()
        decls = set(DECL_RX.findall(text))
        base = os.path.splitext(os.path.basename(p))[0]
        is_equip = base == "QuestEquipRequirements"
        for i, line in enumerate(text.splitlines(), 1):
            s = line.strip()
            if s.startswith(("//", "*", "/*", "import ")):
                continue
            if is_equip:
                for m in GATE_RX.finditer(line):
                    sites.append((m.group(1), "equip_registry", p, i, decls, base))
                continue
            for m in COMPLETE_RX.finditer(line):
                q = m.group(1)
                if own.get(q) and os.path.dirname(p).startswith(own[q]):
                    continue
                sites.append((q, "complete_check", p, i, decls, base))
            for m in NEED_RX.finditer(line):
                sites.append((m.group(1), "need_message", p, i, decls, base))
    tests = {}
    for p in kt_files(root, ("integration", "test")):
        tests[p] = open(p, encoding="utf-8", errors="replace").read()
    rows = [("quest", "kind", "site", "locked", "open", "probed", "tests")]
    probed_n = 0
    unprobed = []
    lines_of = {}
    equip_test = any(os.path.basename(t) == "QuestEquipRequirementsTest.kt" for t in tests)
    for q, kind, p, i, decls, base in sites:
        rel = os.path.relpath(p, root).replace("\\", "/")
        site = f"{rel}:{i}"
        if kind == "equip_registry":
            locked = opened = equip_test
            hit = ["QuestEquipRequirementsTest"] if equip_test else []
        else:
            if p not in lines_of:
                lines_of[p] = open(p, encoding="utf-8", errors="replace").read().splitlines()
            near = "\n".join(lines_of[p][max(0, i - 3): i + 10])
            lits = [m[:40] for m in LIT_RX.findall(near) if len(m) >= 12 and "$" not in m[:40]]
            locked_tests = sorted({os.path.splitext(os.path.basename(t))[0] for t, body in tests.items() if any(l in body for l in lits)})
            names = (set(decls) | {base}) - {"Companion"}
            qnames = {q} | ({display.get(q)} if display.get(q) else set())
            open_tests = sorted(
                os.path.splitext(os.path.basename(t))[0]
                for t, body in tests.items()
                if any(re.search(r"\b" + re.escape(n) + r"\b", body) for n in names) and any(x in body for x in qnames)
            )
            locked, opened = bool(locked_tests), bool(open_tests)
            hit = sorted(set(locked_tests) | set(open_tests))
        probed = locked and opened
        if probed:
            probed_n += 1
        else:
            unprobed.append((q, kind, site, locked, opened))
        yn = lambda b: "yes" if b else "no"
        rows.append((q, kind, site, yn(locked), yn(opened), yn(probed), (",".join(hit[:5]) + (" ..." if len(hit) > 5 else "")) or "-"))
    os.makedirs(os.path.dirname(a.out) or ".", exist_ok=True)
    with open(a.out, "w", encoding="utf-8", newline="\n") as fh:
        fh.write("\n".join("\t".join(r) for r in rows) + "\n")
    print(f"UNLOCK-PROBES sites={len(sites)} probed={probed_n} unprobed={len(unprobed)}")
    locked_only = sum(1 for u in unprobed if u[3])
    open_only = sum(1 for u in unprobed if u[4])
    print(f"UNLOCK-PROBES unprobed: locked-only={locked_only} open-only={open_only} neither={len(unprobed) - locked_only - open_only}")
    for q, kind, site, l, o in unprobed:
        print(f"UNPROBED\t{q}\t{kind}\t{site}\tlocked={'yes' if l else 'no'}\topen={'yes' if o else 'no'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
