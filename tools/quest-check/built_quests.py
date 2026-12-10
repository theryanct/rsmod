"""Every QuestDef declared in content/quests main is in BuiltQuests.all (framework/QuestList.kt).

A quest left out of the list can't complete through the framework or give quest points (The Eyes of
Glouphrie shipped that way in b198). Exits 1 naming each missing QuestDef.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
MAIN = ROOT / "content/quests/src/main/kotlin/org/rsmod/content/quests"
LIST = MAIN / "framework/QuestList.kt"
# Typed (`val X: QuestDef = ...`) and untyped (`val X =` then `QuestDef(` on the next line) declarations.
DECL = re.compile(r"\bval\s+([A-Z][A-Z0-9_]*)\s*(?::\s*QuestDef\s*=|=\s*(?:\w+\.)?QuestDef\s*\()")
# Deliberately unlisted QuestDefs (constant names). Spirit of Adventure (unlisted by design) has no
# QuestDef, so nothing is needed here today; PlaythroughRunner keeps the matching name list (T-PT1).
EXEMPT: set = set()


def main() -> int:
    text = LIST.read_text(encoding="utf-8")
    start = text.index("public object BuiltQuests")
    listed = set(re.findall(r"\b([A-Z][A-Z0-9_]+)\b", text[text.index("listOf(", start):]))
    missing = []
    for path in sorted(MAIN.rglob("*.kt")):
        for name in DECL.findall(path.read_text(encoding="utf-8")):
            if name not in listed and name not in EXEMPT:
                missing.append(f"{name} ({path.relative_to(ROOT).as_posix()})")
    for m in missing:
        print(f"built_quests: {m} is not in BuiltQuests.all")
    print(f"built_quests: {len(missing)} missing")
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
