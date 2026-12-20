#!/usr/bin/env python3
"""The one failure report (Ryan 2026-12-19): every failed test with what it expected and what it got, grouped by item, the
parts first and the whole fights and playthroughs after them. Nothing here decides red or green; the jobs do.

  failures.py tests <results root> <out.tsv> [gradle log]   read the JUnit XML, and compile errors from the log
  failures.py lines <label> <out.tsv> <file> [regex]        the matching lines of a log as one item (static checks, server start)
  failures.py show <folder>                                 print every .tsv in it as one report (also to the run's summary page)
Row: order (0 doesn't compile, 1 checks, 2 part, 3 whole)<TAB>item<TAB>test<TAB>expected<TAB>got
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

COMPILE, CHECK, PART, WHOLE = "0", "1", "2", "3"
TITLES = {COMPILE: "Doesn't compile", CHECK: "Checks and server start", PART: "Parts", WHOLE: "Whole fights and quests"}
QUEST_PKG = re.compile(r"^import\s+org\.rsmod\.content\.quests\.(?!framework\b|playthrough\b)([a-z0-9_]+)\.", re.M)
EXPECTED = [re.compile(x, re.S) for x in (
    r"expected:?\s*<(.*?)>\s*but was:?\s*<(.*?)>", r"Expected\s+(.*?),\s*(?:actual|but got|but was|got)\s*:?\s+(.*)",
    r"expected\s+(.*?),?\s+(?:but )?(?:got|was|found)\s*:?\s+(.*)")]


def clean(text, size=400):
    return re.sub(r"\s+", " ", text or "").strip()[:size]


def expected_got(message):
    """What a failure message says it wanted and found. Most of ours are one sentence: then all of it is `got`."""
    body = re.sub(r"^[\w.$]+(?:Error|Exception|Failure)\w*:\s*", "", message or "")
    for rx in EXPECTED:
        m = rx.search(body)
        if m:
            before = clean(body[:m.start()].rstrip(" :=>"), 160)
            return (f"{before}: " if before else "") + clean(m.group(1)), clean(m.group(2))
    return "-", clean(body) or "no message"


def source(root, module, cls):
    """The test's own source, to name its item. "" when it isn't found."""
    name = cls.split("$")[0].replace(".", "/") + ".kt"
    for p in glob.glob(os.path.join(root, module, "src", "*", "kotlin", name)):
        with open(p, encoding="utf-8", errors="replace") as f:
            return f.read()
    return ""


def item_of(module, cls, text):
    if module == "content/quests":
        pkgs = [m for m in QUEST_PKG.findall(text)]
        if pkgs:
            return "quest " + max(dict.fromkeys(pkgs), key=pkgs.count)
    name = re.sub(r"(Playthrough|Fight|Spec)*Test$", "", cls.split(".")[-1].split("$")[0])
    return f"{module}: {name}"


def whole(cls):
    """A playthrough or a whole fight; anything else is a part."""
    name = cls.split(".")[-1].split("$")[0]
    return name.endswith(("PlaythroughTest", "FullTest", "FightTest"))


def test_rows(results, repo="."):
    """-> failure rows of every TEST-*.xml below `results` (module paths kept)."""
    rows = []
    for dp, _, fns in os.walk(results):
        for fn in sorted(fns):
            if not (fn.startswith("TEST-") and fn.endswith(".xml")):
                continue
            module = os.path.relpath(dp, results).replace(os.sep, "/").split("/build/")[0]
            try:
                suite = ET.parse(os.path.join(dp, fn)).getroot()
            except ET.ParseError as e:
                rows.append((CHECK, module, fn, "a complete result file", f"cut off: {clean(str(e))} (the test process was stopped?)"))
                continue
            for case in suite.iter("testcase"):
                bad = case.find("failure") if case.find("failure") is not None else case.find("error")
                if bad is None:
                    continue
                cls = case.get("classname") or suite.get("name") or fn
                want, got = expected_got(bad.get("message") or (bad.text or "").strip().split("\n")[0])
                rows.append((WHOLE if whole(cls) else PART, item_of(module, cls, source(repo, module, cls)),
                             f"{cls.split('.')[-1]}: {clean(re.sub(r'[(][)]$', '', case.get('name') or ''), 200)}", want, got))
    return rows


def compile_rows(log):
    """Every compile error in a Gradle log: `e: file:///.../content/x/Foo.kt:12:3 message`."""
    out = {}
    for m in re.finditer(r"^.*?\be: (?:file://)?(\S+?\.kts?):(\d+)(?::\d+)?:? (.*)$", log, re.M):
        path = re.sub(r"^.*?/(?=(?:api|content|engine|server|build-logic)/)", "", m.group(1))
        out.setdefault((path, m.group(2), clean(m.group(3))), None)
    return [(COMPILE, path, f"line {line}", "-", text) for path, line, text in out]


def write(rows, path):
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.writelines("\t".join(clean(x, 600) for x in r) + "\n" for r in rows)


def report(rows):
    """The text: one section per order, one block per item."""
    rows = sorted(set(rows))
    if not rows:
        return "FAILURES 0: no failed test, check or compile error was reported by any job"
    out = [f"FAILURES {len(rows)} in {len({r[:2] for r in rows})} item(s)"]
    for order, title in TITLES.items():
        mine = [r for r in rows if r[0] == order]
        if mine:
            out.append(f"== {title} ({len(mine)}) ==")
        for item in sorted({r[1] for r in mine}):
            out.append(item)
            for _, _, test, want, got in (r for r in mine if r[1] == item):
                out.append(f"  {test}")
                out += [f"      expected: {want}"] if want != "-" else []
                out.append(f"      got:      {got}")
    return "\n".join(out)


def main(argv):
    if argv[:1] == ["tests"] and len(argv) in (3, 4):
        log = open(argv[3], encoding="utf-8", errors="replace").read() if len(argv) == 4 and os.path.exists(argv[3]) else ""
        rows = compile_rows(log) + test_rows(argv[1])
        write(rows, argv[2])
        print(report(rows))
        return 0
    if argv[:1] == ["lines"] and len(argv) in (4, 5):
        text = open(argv[3], encoding="utf-8", errors="replace").read() if os.path.exists(argv[3]) else ""
        rows = [(CHECK, argv[1], clean(x, 600), "-", "red") for x in text.splitlines() if x.strip() and re.search(argv[4] if len(argv) == 5 else ".", x)]
        write(rows, argv[2])
        print(report(rows))
        return 0
    if argv[:1] == ["show"] and len(argv) == 2:
        rows = []
        for p in sorted(glob.glob(os.path.join(argv[1], "**", "*.tsv"), recursive=True)):
            with open(p, encoding="utf-8") as f:
                rows += [r for r in (tuple(x.rstrip("\n").split("\t")) for x in f) if len(r) == 5 and r[0] in TITLES]
        text = report(rows)
        print(text)
        if os.environ.get("GITHUB_STEP_SUMMARY"):
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as f:
                f.write("```\n" + text + "\n```\n")
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
