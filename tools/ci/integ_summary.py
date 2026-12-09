#!/usr/bin/env python3
"""Summarise `./gradlew integration` results for CI (text only; no cache data).

Writes to .data/integ/:
  integ-results.tsv   module, class, test, status (pass/fail/error/skip), seconds, first message line
  quest-coverage.tsv  quest constant (from QuestList.kt), has_test (yes/no), status of its tests
  summary.txt         "N/M pass" line + failing tests + quests with no playthrough
Also appends a markdown summary to $GITHUB_STEP_SUMMARY when set.
Exit code is always 0; the workflow decides from summary.txt whether to fail.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
OUT = os.path.join(ROOT, ".data", "integ")
QUEST_LIST = os.path.join(
    ROOT, "content/quests/src/main/kotlin/org/rsmod/content/quests/framework/QuestList.kt"
)


def first_line(s):
    s = (s or "").strip().splitlines()
    return s[0][:300].replace("\t", " ") if s else ""


def results():
    rows = []
    pattern = os.path.join(ROOT, "**", "build", "test-results", "integration", "TEST-*.xml")
    for path in sorted(glob.glob(pattern, recursive=True)):
        module = os.path.relpath(path, ROOT).split(os.sep + "build" + os.sep)[0].replace(os.sep, ":")
        try:
            tree = ET.parse(path)
        except ET.ParseError as e:
            rows.append((module, os.path.basename(path), "<parse>", "error", "0", str(e)))
            continue
        for tc in tree.getroot().iter("testcase"):
            status, msg = "pass", ""
            for tag in ("failure", "error"):
                el = tc.find(tag)
                if el is not None:
                    status = "fail" if tag == "failure" else "error"
                    msg = first_line(el.get("message") or el.text)
                    break
            else:
                sk = tc.find("skipped")
                if sk is not None:
                    status, msg = "skip", first_line(sk.get("message"))
            cls = (tc.get("classname") or "").rsplit(".", 1)[-1]
            rows.append((module, cls, tc.get("name") or "", status, tc.get("time") or "0", msg))
    return rows


def quest_constants():
    if not os.path.exists(QUEST_LIST):
        return []
    text = open(QUEST_LIST, encoding="utf-8").read()
    return sorted(set(re.findall(r"\.Companion\.([A-Z0-9_]+)\s*$", text, re.M)))


def integration_sources():
    files = {}
    for path in glob.glob(os.path.join(ROOT, "content", "**", "src", "integration", "**", "*.kt"), recursive=True):
        files[os.path.basename(path)[:-3]] = open(path, encoding="utf-8", errors="replace").read()
    return files


def rerun_command(bad):
    """The focused-integ command (and its rsmod-build-scripts wrapper) for the failing classes."""
    branch = os.environ.get("GITHUB_HEAD_REF") or os.environ.get("GITHUB_REF_NAME") or "<branch>"
    modules = sorted({":" + r[0] + ":integration" for r in bad})
    classes = sorted({r[1] for r in bad if r[1] and not r[1].endswith(".xml")})
    pats = ",".join(f"*{c}*" for c in classes)
    return (f"focused.sh {branch} {','.join(classes)}\n"
            f"  gh workflow run focused-integ.yml --ref {branch} -f module='{' '.join(modules)}' -f tests='{pats}'")


def main():
    os.makedirs(OUT, exist_ok=True)
    rows = results()
    with open(os.path.join(OUT, "integ-results.tsv"), "w", encoding="utf-8") as f:
        f.write("module\tclass\ttest\tstatus\tseconds\tmessage\n")
        for r in rows:
            f.write("\t".join(r) + "\n")

    # Quest coverage: a quest is covered when its constant appears in an integration source file;
    # its status is the worst status of the tests in those classes.
    rank = {"pass": 0, "skip": 1, "fail": 2, "error": 3}
    by_class = {}
    for _, cls, _, status, _, _ in rows:
        prev = by_class.get(cls)
        if prev is None or rank[status] > rank[prev]:
            by_class[cls] = status
    sources = integration_sources()
    cov = []
    for q in quest_constants():
        word = re.compile(r"\b" + re.escape(q) + r"\b")
        classes = [c for c, src in sources.items() if word.search(src)]
        statuses = [by_class[c] for c in classes if c in by_class]
        if not classes:
            cov.append((q, "no", "-", ""))
        else:
            worst = max(statuses, key=lambda s: rank[s]) if statuses else "not-run"
            cov.append((q, "yes", worst, ",".join(sorted(classes))))
    with open(os.path.join(OUT, "quest-coverage.tsv"), "w", encoding="utf-8") as f:
        f.write("quest\thas_test\tstatus\ttest_classes\n")
        for r in cov:
            f.write("\t".join(r) + "\n")

    total = len(rows)
    passed = sum(1 for r in rows if r[3] == "pass")
    skipped = sum(1 for r in rows if r[3] == "skip")
    bad = [r for r in rows if r[3] in ("fail", "error")]
    covered = [c for c in cov if c[1] == "yes"]
    q_pass = sum(1 for c in covered if c[2] == "pass")
    lines = [
        f"INTEG {passed}/{total - skipped} pass ({skipped} skipped, {len(bad)} failing)",
        f"QUESTS {len(covered)}/{len(cov)} have a test; {q_pass}/{len(covered)} of those all-pass",
        "",
        "FAILING:",
    ]
    lines += [f"  {r[0]} {r[1]} > {r[2]} [{r[3]}] {r[5]}" for r in bad] or ["  (none)"]
    if bad:
        lines += ["", "RERUN JUST THE FAILURES (focused-integ; full suite once more on the final sha):"]
        lines += ["  " + rerun_command(bad)]
    lines += ["", "QUESTS WITHOUT A TEST:"]
    lines += ["  " + ", ".join(c[0] for c in cov if c[1] == "no") or "  (none)"]
    summary = "\n".join(lines) + "\n"
    open(os.path.join(OUT, "summary.txt"), "w", encoding="utf-8").write(summary)
    sys.stdout.write(summary)

    step = os.environ.get("GITHUB_STEP_SUMMARY")
    if step:
        with open(step, "a", encoding="utf-8") as f:
            f.write("### Integration / quest tests\n\n```\n" + summary + "```\n")


if __name__ == "__main__":
    main()
