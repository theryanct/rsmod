#!/usr/bin/env python3
"""How the whole suite is dealt over its six parts (tools/ci/integ_shard.sh), by the times measured in the last full run
that test_times.tsv was written from, so that all six end at about the same time (2026-12-20; before, one part took 20 min
and others 9). Every part works the split out from the same files, so all get the same one.

  parts.py <part> <parts>          that part's work, three lines: quest classes to run (`-` = none, `*` = all but the third
                                   line's), the other modules' Gradle tasks (`-` = none), quest classes other parts run
  parts.py show <parts>            the whole split with the time expected for each part
  parts.py memory <folder> <part>  the most heap any test process of this part still used after a collection, from the
                                   garbage collector's logs (integ_shard.sh asks for them), then whether it was really
                                   short: full collections, evacuation failures, what a remark left, per process with
                                   its times (PART-MEMORY-PRESSURE, PART-MEMORY-PROCESS), and a ::warning for each process
                                   that kept more than 90% of its heap after a collection. A report: it decides nothing

Nothing can drop out: one part runs every quest class that no other part names, so also one this file doesn't know, and every
module with in-game tests goes to a part. A class without a measured time counts as a typical one. ran_once.py checks the
result by name.
"""
import glob
import os
import re
import statistics
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ran_once  # noqa: E402

TIMES = "tools/ci/test_times.tsv"
QUESTS = "content/quests"
ROOTS = ("api", "content", "engine", "server")
# Seconds, measured in full run 50612799535: what the quest module costs before its first test (its own Gradle call, the test
# process, the server), and each other module, of which four run side by side.
QUEST_START, MODULE_START, WORKERS = 37, 82, 4


def read_times(path):
    """{(module, class): seconds}; a missing or empty file gives {}."""
    out = {}
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                p = line.rstrip("\n").split("\t")
                if len(p) >= 3 and not line.startswith("#"):
                    out[p[0], p[1]] = float(p[2])
    return out


def modules_of(repo="."):
    """Every module with in-game tests, the quests' own left out."""
    out = set()
    for root in ROOTS:
        for p in glob.glob(os.path.join(repo, root, "**", "src", "integration"), recursive=True):
            p = os.path.relpath(p, repo).replace(os.sep, "/")
            if os.path.isdir(os.path.join(repo, p)) and "/build/" not in p:
                out.add(p[:-len("/src/integration")])
    return sorted(out - {QUESTS})


def seconds(quests, modules):
    """What a part takes: quests and modules are the seconds of its items."""
    beside = [MODULE_START + s for s in modules]
    return (QUEST_START + sum(quests) if quests else 0) + (max(max(beside), sum(beside) / WORKERS) if beside else 0)


def deal(classes, modules, n, with_quests):
    """The longest item first, each to the part that is then done soonest; only the first with_quests parts take quest classes.
    classes, modules: {name: seconds}. -> [(quest classes, modules)] per part."""
    parts = [([], []) for _ in range(n)]
    items = sorted([(s, 0, c) for c, s in classes.items()] + [(s + MODULE_START, 1, m) for m, s in modules.items()], key=lambda x: (-x[0], x[1], x[2]))

    def after(i, kind, name):
        q, m = ([classes[c] for c in parts[i][0]], [modules[x] for x in parts[i][1]])
        (m if kind else q).append((modules if kind else classes)[name])
        return seconds(q, m)
    for _, kind, name in items:
        best = min(range(n if kind else with_quests), key=lambda i: (after(i, kind, name), i))
        parts[best][kind].append(name)
    return parts


def split(every, modules, times, n):
    """every: {(module, class)} of the source. -> [(quest classes or "*", other parts' quest classes, modules, seconds)]."""
    known = [s for (m, _), s in times.items() if m == QUESTS]
    typical = statistics.median(known) if known else 1.0
    classes = {c: times.get((m, c), typical) for m, c in every if m == QUESTS}
    if not classes:
        raise ValueError(f"no test class found in {QUESTS}")
    # Added up in a fixed order: each part works this out in its own process, and decimals depend on the order.
    rest = {m: sum(times.get((x, c), typical) for x, c in sorted(every) if x == m) for m in modules}
    tries = []
    for k in range(1, n + 1):
        parts = deal(classes, rest, n, k)
        cost = [seconds([classes[c] for c in q], [rest[m] for m in ms]) for q, ms in parts]
        tries.append((max(cost), k, parts, cost))
    _, k, parts, cost = min(tries, key=lambda t: t[:2])
    # The part with the most quest classes takes "all but the others'": its list would be the longest, and a class that
    # nobody named lands there.
    most = max(range(n), key=lambda i: (len(parts[i][0]), -i))
    named = sorted(c for i, (q, _) in enumerate(parts) for c in q if i != most)
    return [("*" if i == most else sorted(q), named if i == most else [], sorted(ms), cost[i]) for i, (q, ms) in enumerate(parts)]


def lines(part):
    quests, named, modules, _ = part
    return [quests if quests == "*" else ",".join(quests) or "-",
            " ".join(":" + m.replace("/", ":") + ":integration" for m in modules) or "-",
            ",".join(named) or "-"]


PAUSE = re.compile(r"Pause .*?(\d+)([KMG])->(\d+)([KMG])\((\d+)([KMG])\)")


def memory(texts):
    """texts: {name of a test process's collector log: its text}. -> [(MB still in use after a collection at most, MB of the
    heap then, name)], the largest first. A process that never had to collect is left out."""
    mb, out = {"K": 1 / 1024, "M": 1, "G": 1024}, []
    for name, t in texts.items():
        used = [(round(float(m[3]) * mb[m[4]]), round(float(m[5]) * mb[m[6]])) for m in PAUSE.finditer(t)]
        out += [(*max(used), name)] if used else []
    return sorted(out, reverse=True)


# (12-27) memory() reads every pause, young ones too: under G1 that is how full the heap was, not what the tests need
# (G1 fills the heap before it collects the old generation). These say whether the heap was really short:
#   a full collection (G1 had no room left to do it concurrently), an evacuation failure ("To-space exhausted", from
#   JDK 21 "Evacuation Failure"), and what was left after a full collection (the live set, exactly) or after the
#   remark that ends a marking cycle (the live set plus garbage the next mixed pauses take: an upper bound).
# With the log's time decorator (integ_shard.sh) each process also says when it ran, so it lines up with the JUnit XML.
FULL = re.compile(r"Pause Full .*?(\d+)([KMG])->(\d+)([KMG])\((\d+)([KMG])\)")
REMARK = re.compile(r"Pause Remark .*?(\d+)([KMG])->(\d+)([KMG])\((\d+)([KMG])\)")
EVAC = re.compile(r"To-space exhausted|Evacuation Failure")
STAMP = re.compile(r"^\[(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)", re.M)


def pressure(texts):
    """texts as memory(). -> [{name, full, evac, after_full, after_remark, heap, first, last}] for every process that
    collected, the most pressed first (full collections, then evacuation failures, then what remark left).
    after_full / after_remark: MB at most, None when there was none; first / last: the log's first and last time stamp
    (None without the time decorator)."""
    mb, out = {"K": 1 / 1024, "M": 1, "G": 1024}, []
    for name, t in texts.items():
        pauses = list(PAUSE.finditer(t))
        if not pauses:
            continue
        full = [round(float(m[3]) * mb[m[4]]) for m in FULL.finditer(t)]
        remark = [round(float(m[3]) * mb[m[4]]) for m in REMARK.finditer(t)]
        stamps = STAMP.findall(t)
        out.append({"name": name, "full": len(full), "evac": len(EVAC.findall(t)), "after_full": max(full, default=None),
                    "after_remark": max(remark, default=None), "heap": max(round(float(m[5]) * mb[m[6]]) for m in pauses),
                    "first": stamps[0] if stamps else None, "last": stamps[-1] if stamps else None})
    return sorted(out, key=lambda r: (-r["full"], -r["evac"], -(r["after_remark"] or 0), r["name"]))


# (12-27) The early sign r54 lacked: in r53 part 1 kept 3846 of 4096 MB (94%) after a collection and nobody was told; the
# next release's affected run then ran out of heap. Above this share a process gets a warning (never red).
ALARM = 0.9


def alarm(part, top, processes):
    """top: memory()'s rows; processes: how many logs were read. -> (the ::warning lines, one per process whose most
    still in use after a collection is above ALARM of its heap, and "N of M processes above 90%")."""
    hot = [(used, heap, name) for used, heap, name in top if used > ALARM * heap]
    warn = [f"::warning title=test process memory::part {part}, process {name}: {used} MB of {heap} MB still in use after "
            f"a collection ({100 * used / heap:.0f}%, above {ALARM:.0%})" for used, heap, name in hot]
    return warn, f"{len(hot)} of {processes} processes above {ALARM:.0%}"


def pressure_lines(part, rows):
    """The report lines for pressure()'s rows: one summary line, then one line per process."""
    mb = lambda v: "-" if v is None else f"{v} MB"  # noqa: E731
    out = [f"PART-MEMORY-PRESSURE part={part} processes={len(rows)} full_collections={sum(r['full'] for r in rows)}"
           f" evacuation_failures={sum(r['evac'] for r in rows)}, left after a remark at most: "
           + (", ".join(f"{mb(r['after_remark'])} of {r['heap']} MB ({r['name']})" for r in
                        sorted(rows, key=lambda r: -(r["after_remark"] or 0))[:3]) or "nothing logged")]
    out += [f"PART-MEMORY-PROCESS part={part} {r['name']} {r['first'] or '-'}..{r['last'] or '-'} full={r['full']}"
            f" evac={r['evac']} after_full={mb(r['after_full'])} after_remark={mb(r['after_remark'])} heap={r['heap']} MB"
            for r in rows]
    return out


def main(argv):
    if argv[:1] == ["memory"] and len(argv) == 3:
        texts = {}
        for p in sorted(glob.glob(os.path.join(argv[1], "gc*.log"))):
            with open(p, encoding="utf-8", errors="replace") as f:
                texts[os.path.basename(p)[2:-4]] = f.read()
        top = memory(texts)
        warn, hot = alarm(argv[2], top, len(texts))
        print(f"PART-MEMORY part={argv[2]} test processes={len(texts)}, most still in use after a collection: "
              + (", ".join(f"{used} MB of {heap} MB ({name})" for used, heap, name in top[:3]) or "nothing logged")
              + f"; {hot}")
        for w in warn:
            print(w)
        print("\n".join(pressure_lines(argv[2], pressure(texts))))
        return 0
    if len(argv) == 2 and argv[1].isdigit() and (argv[0] == "show" or argv[0].isdigit()):
        n = int(argv[1])
        parts = split(ran_once.expected(), modules_of(), read_times(TIMES), n)
        if argv[0] == "show":
            for i, (q, named, ms, cost) in enumerate(parts, 1):
                print(f"PARTS {i}: {cost:.0f} s, quest classes {'all but ' + str(len(named)) if q == '*' else len(q)}, {len(ms)} other modules")
            return 0
        if 1 <= int(argv[0]) <= n:
            print("\n".join(lines(parts[int(argv[0]) - 1])))
            return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
