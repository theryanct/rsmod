#!/usr/bin/env python3
"""Quest rewards granted inline next to completeQuest() (world, 2026-11-29).

Bug class (ui's Tower of Life fix): a quest ending grants its reward items / xp / coins inline
(`invAdd`, `invAddOrDrop`, `statAdvance`, ...) right before or after `completeQuest(Q)` instead of
declaring them with `QuestRewards.register(Q) { .. }` from `startup()`. The real ending then works,
but `::questcomplete` (and any other completion path) only sees QuestRewards, so it skips them.

Static analysis over content/quests sources (no gradle, no cache). For every `completeQuest(Q)`
call outside framework/, the region is the enclosing `fun` body clipped to WINDOW_BEFORE lines
before and WINDOW_AFTER lines after the call. The quest is an offender when that region:
  - calls a grant directly (GRANTS below), or
  - calls a function of the same package whose name looks like a reward helper (REWARD_FN) and
    whose body grants (one level deep), unless that helper is what `QuestRewards.register` runs.
Grants inside `QuestRewards.register(..) { .. }` blocks never count, nor a line marked
`// inline-rewards: allow <why>` (or the line after it: a fallback that has no protected access to run the hook).
A grant nested in a `for` / `repeat` / `if` / `else` body of that block counts; one in a lambda
(a dialogue hook) does not.

Baseline (shrink-only): tools/quest-check/inline_rewards_baseline.tsv, `quest<TAB>owner<TAB>note`.
A quest not in the baseline that offends fails the check; a baseline row whose quest no longer
offends also fails (delete the row). Owners come from tools/quest-check/quest_owners.tsv.

Usage: python3 -I tools/quest-check/inline_rewards.py [repo_root] [--all]
  prints `quest | owner | file:line | grant` per offending site (--all: baselined ones too) and
  `inline-rewards: Q quests offend (B baselined, N new, S stale baseline rows)`, plus a per-owner
  count line. Writes .data/quest-check/inline_rewards.tsv. Exit 1 on any new or stale row.
"""
import os
import re
import sys

ARGS = [a for a in sys.argv[1:] if not a.startswith("--")]
SHOW_ALL = "--all" in sys.argv
ROOT = os.path.abspath(ARGS[0] if ARGS else os.path.join(os.path.dirname(__file__), "..", ".."))
KT = os.path.join(ROOT, "content", "quests", "src", "main", "kotlin", "org", "rsmod", "content", "quests")
TOOLS = os.path.join(ROOT, "tools", "quest-check")
OUT = os.path.join(ROOT, ".data", "quest-check")

WINDOW_BEFORE = 15
WINDOW_AFTER = 8
GRANTS = re.compile(r"\b(invAdd|invAddOrDrop|statAdvance|statAdd|giveXp|addXp|invAddAll)\s*\(")
REWARD_FN = re.compile(r"reward|grant|give|prize|lamp|xp", re.I)
COMPLETE = re.compile(r"\bcompleteQuest\(\s*([A-Za-z_][A-Za-z0-9_.]*)\s*\)")
QUESTDEF = re.compile(r"val\s+([A-Z][A-Z0-9_]*)\s*(?::\s*QuestDef\s*)?=\s*QuestDef\(")
NAME_ARG = re.compile(r'\bname\s*=\s*"([^"]+)"')
SPECS = os.path.join(ROOT, "content", "quests", "specs")
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import questdefs  # noqa: E402  (the shared QuestDef discovery: plain, typed and QuestSpecs-loaded)


def quest_names(text):
    """{QuestDef const: display name} in source order, from questdefs (which also reads the
    QuestSpecs.load form the old regex missed). A file questdefs cannot read keeps the old regex
    reading (name= literal within 600 chars, else the const) so nothing it used to name changes."""
    try:
        defs, _ = questdefs.quest_defs(text, SPECS)
        return {d["const"]: d["name"] for d in defs}
    except (ValueError, OSError):
        out = {}
        for m in QUESTDEF.finditer(text):
            n = NAME_ARG.search(text, m.end(), m.end() + 600)
            out[m.group(1)] = n.group(1) if n else m.group(1)
        return out
FUN = re.compile(r"^\s*(?:(?:private|internal|public|protected|override|inline|suspend|operator)\s+)*fun\s+(?:<[^>]*>\s*)?(?:[A-Za-z_][A-Za-z0-9_.<>?, ]*\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\(")
REGISTER = re.compile(r"QuestRewards\.register\(\s*([A-Za-z_][A-Za-z0-9_.]*)\s*\)\s*\{")


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def load_tsv(path, cols):
    rows = []
    if not os.path.exists(path):
        return rows
    for line in read(path).splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) >= cols:
            rows.append(parts)
    return rows


def brace_end(text, open_pos):
    """Index just past the `}` matching the `{` at open_pos (strings/comments are not parsed)."""
    depth = 0
    for i in range(open_pos, len(text)):
        c = text[i]
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return i + 1
    return len(text)


def indent(line):
    return len(line) - len(line.lstrip(" "))


def strip_comments(line):
    i = line.find("//")
    return line if i < 0 else line[:i]


def main():
    owners = {r[0].strip().lower(): r[1].strip() for r in load_tsv(os.path.join(TOOLS, "quest_owners.tsv"), 2)}
    baseline = {r[0].strip(): r for r in load_tsv(os.path.join(TOOLS, "inline_rewards_baseline.tsv"), 2)}
    sites = []  # (quest, owner, loc, grant)

    for pkg in sorted(os.listdir(KT)):
        pdir = os.path.join(KT, pkg)
        if not os.path.isdir(pdir) or pkg == "framework":
            continue
        files = {f: read(os.path.join(pdir, f)) for f in sorted(os.listdir(pdir)) if f.endswith(".kt")}
        names = {}  # QuestDef const -> display name
        for text in files.values():
            names.update(quest_names(text))

        # Mask QuestRewards.register blocks (their grants are the right place) and remember which
        # helper functions they call: those helpers are reward declarations, not inline grants.
        masked, registered_helpers = {}, set()
        for fname, text in files.items():
            chars = list(text)
            for m in REGISTER.finditer(text):
                end = brace_end(text, m.end() - 1)
                registered_helpers.update(re.findall(r"\b([A-Za-z_][A-Za-z0-9_]*)\s*\(", text[m.end():end]))
                for i in range(m.start(), end):
                    if chars[i] != "\n":
                        chars[i] = " "
            masked[fname] = "".join(chars)

        # Package functions: name -> body text (for one-level reward helper resolution).
        bodies = {}
        for text in masked.values():
            lines = text.split("\n")
            offsets = [0]
            for ln in lines:
                offsets.append(offsets[-1] + len(ln) + 1)
            for idx, ln in enumerate(lines):
                fm = FUN.match(ln)
                if not fm:
                    continue
                start = offsets[idx]
                brace = text.find("{", start)
                eq = text.find("=", start)
                nl = text.find("\n", start)
                if brace < 0:
                    continue
                if 0 <= eq < brace and text[start:eq].count("(") == text[start:eq].count(")"):
                    # expression body: up to the next fun declaration
                    nxt = next((offsets[j] for j in range(idx + 1, len(lines)) if FUN.match(lines[j])), len(text))
                    body = text[start:nxt]
                else:
                    body = text[start:brace_end(text, brace)]
                bodies.setdefault(fm.group(1), "")
                bodies[fm.group(1)] += "\n" + body

        def helper_grants(fn):
            if fn in registered_helpers or not REWARD_FN.search(fn):
                return None
            body = bodies.get(fn)
            if not body:
                return None
            g = next((m.group(1) for ln in body.split("\n") for m in [GRANTS.search(strip_comments(ln))] if m), None)
            return g

        for fname, text in masked.items():
            lines = text.split("\n")
            for idx, ln in enumerate(lines):
                code = strip_comments(ln)
                cm = COMPLETE.search(code)
                if not cm:
                    continue
                const = cm.group(1).split(".")[-1]
                quest = names.get(const, const)
                fstart = next((j for j in range(idx, -1, -1) if FUN.match(lines[j])), 0)
                fend = next((j for j in range(idx + 1, len(lines)) if FUN.match(lines[j])), len(lines))
                depth = indent(ln)
                # The call's own block: up to the first line above / below indented less than it
                # (its opener / closing brace). Another `when` branch or `if` body is not the ending.
                blo = next((j + 1 for j in range(idx - 1, -1, -1) if lines[j].strip() and indent(lines[j]) < depth), 0)
                bhi = next((j for j in range(idx + 1, len(lines)) if lines[j].strip() and indent(lines[j]) < depth), len(lines))
                lo = max(fstart, blo, idx - WINDOW_BEFORE)
                hi = min(fend, bhi, idx + WINDOW_AFTER + 1)
                found = None
                header = ""  # the last statement at the call's depth
                for j in range(lo, hi):
                    if "inline-rewards: allow" in lines[j] or (j > 0 and "inline-rewards: allow" in lines[j - 1]):
                        continue
                    c = strip_comments(lines[j])
                    # Statements of that block, plus the bodies of `for` / `repeat` / `if` / `else`
                    # statements in it (Throne of Miscellania's xp loop, Monkey Madness's
                    # `if (!paid)`). Lambdas (dialogue hooks) and other nesting are mid-quest.
                    if c.strip() and indent(lines[j]) <= depth:
                        header = c.strip()
                    if c.strip() and indent(lines[j]) > depth:
                        if not re.match(r"(for\s*\(|repeat\s*\(|if\s*\(|\}?\s*else\b)", header) or not header.endswith("{"):
                            continue
                    g = GRANTS.search(c)
                    if g:
                        found = (j, g.group(1))
                        break
                    decl = FUN.match(lines[j])
                    for call in re.findall(r"\b([A-Za-z_][A-Za-z0-9_]*)\s*\(", c):
                        if decl and call == decl.group(1):
                            continue
                        hg = helper_grants(call)
                        if hg:
                            found = (j, f"{call}() -> {hg}")
                            break
                    if found:
                        break
                if found:
                    owner = owners.get(quest.lower(), "unassigned")
                    sites.append((quest, owner, f"{pkg}/{fname}:{found[0] + 1}", found[1]))

    offenders = {}
    for quest, owner, loc, grant in sites:
        locs = offenders.setdefault(quest, (owner, []))[1]
        if (loc, grant) not in locs:  # two completeQuest calls a line apart hit the same grant
            locs.append((loc, grant))
    new = sorted(q for q in offenders if q not in baseline)
    stale = sorted(q for q in baseline if q not in offenders)

    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, "inline_rewards.tsv"), "w", encoding="utf-8", newline="\n") as f:
        f.write("quest\towner\tstatus\tlocation\tgrant\n")
        for quest in sorted(offenders):
            owner, locs = offenders[quest]
            status = "baselined" if quest in baseline else "NEW"
            for loc, grant in locs:
                f.write(f"{quest}\t{owner}\t{status}\t{loc}\t{grant}\n")

    for quest in sorted(offenders):
        if quest in baseline and not SHOW_ALL:
            continue
        owner, locs = offenders[quest]
        tag = "" if quest in baseline else "NEW "
        for loc, grant in locs:
            print(f"{tag}{quest} | {owner} | {loc} | {grant}")
    for quest in stale:
        print(f"stale baseline row (no inline grant any more, delete it): {quest}")
    per_owner = {}
    for quest, (owner, _) in offenders.items():
        per_owner[owner] = per_owner.get(owner, 0) + 1
    print("inline-rewards by owner: " + (", ".join(f"{o} {n}" for o, n in sorted(per_owner.items())) or "none"))
    print(f"inline-rewards: {len(offenders)} quests offend ({len(offenders) - len(new)} baselined, {len(new)} new, {len(stale)} stale baseline rows)")
    return 1 if new or stale else 0


if __name__ == "__main__":
    sys.exit(main())
