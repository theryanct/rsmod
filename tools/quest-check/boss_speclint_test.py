#!/usr/bin/env python3
"""boss_speclint.py on made-up specs, and in step with BossAttackRules.kt."""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import boss_speclint as bl  # noqa: E402

REPO = os.path.abspath(os.path.join(HERE, "../.."))

HEAD = """key = "demo"
display = "Demo"
wiki_page = "Demo"
quest_boss = true
[npc]
main = "demo_npc"
"""

# Run 50686804857: the Ice Troll King's giant swing, a melee hit marked for an accuracy roll.
MELEE_ACCURACY = HEAD + """
[[attacks]]
name = "swing"
style = "melee_crush"
max_hit = 16
speed = 4
special = "swing"

[[specials]]
name = "swing"
trigger = { passive = true }
immediate = true
effect = "hits"
params = { hits = [{ delay = 1, accuracy = true }], as_attack = true }
"""
MELEE_PLAIN = MELEE_ACCURACY.replace("delay = 1, accuracy = true", "delay = 1")
RANGED_ACCURACY = MELEE_ACCURACY.replace('style = "melee_crush"', 'style = "ranged"\nrange = 7')

# A quest boss's special that only the boss engine would run: silently nothing.
ENGINE_ONLY = HEAD + """
[[attacks]]
name = "bite"
style = "melee_stab"
max_hit = 5
speed = 4

[[specials]]
name = "roar"
trigger = { hp_below = 50 }
effect = "stat_drain"
params = { stat = "attack", amount = 2 }
"""

# A typo in a param: `amout`.
PARAM_TYPO = ENGINE_ONLY.replace("trigger = { hp_below = 50 }", "trigger = { on_attack_percent = 10 }").replace("amount = 2", "amout = 2")

# Every attack needs Protect from Melee: nothing left against the prayer.
PRAYER_GAP = HEAD + """
[[attacks]]
name = "bite"
style = "melee_stab"
max_hit = 5
speed = 4
unless_prayer = "melee"
"""


def lint(text):
    return bl.lint_text("demo", text)


def kotlin_messages(src):
    """The problem texts BossAttackRules.problems and its helpers can give: their top-level string templates, each
    `${..}` / `$name` as {}."""
    start, end = src.index("public fun problems(spec: BossSpec)"), src.index("internal const val SCENE_TICKS")
    return {m for m in literals(src[start:end], kotlin=True) if " " in m.strip()}


def python_messages(src):
    return set(literals(src, kotlin=False))


def literals(src, kotlin):
    """Top-level string literals of [src], normalised: a template's holes become {}. Kotlin "..${..}..", Python f".."
    with {..}; nested strings inside a hole are skipped. Triple-quoted strings and comments are left out."""
    out, i, n = [], 0, len(src)
    while i < n:
        c = src[i]
        if src.startswith('"""', i) or src.startswith("'''", i):
            j = src.find(src[i:i + 3], i + 3)
            i = n if j < 0 else j + 3
            continue
        if c == "#" and not kotlin or src.startswith("//", i) and kotlin:
            j = src.find("\n", i)
            i = n if j < 0 else j
            continue
        if src.startswith("/*", i) and kotlin:
            j = src.find("*/", i)
            i = n if j < 0 else j + 2
            continue
        if c in "\"'" and (kotlin is False or c == '"'):
            fstr = not kotlin and i > 0 and src[i - 1] in "fF"
            q, i, buf = c, i + 1, []
            while i < n and src[i] != q:
                if src[i] == "\\":
                    buf.append(src[i:i + 2]); i += 2; continue
                hole = kotlin and src.startswith("${", i) or fstr and src[i] == "{"
                if hole:
                    depth, i = 1, i + (2 if kotlin else 1)
                    while i < n and depth:
                        if src[i] in "\"'":  # a string inside the hole
                            q2 = src[i]; i += 1
                            while i < n and src[i] != q2: i += 2 if src[i] == "\\" else 1
                        elif src[i] == "{": depth += 1
                        elif src[i] == "}": depth -= 1
                        i += 1
                    buf.append("{}")
                    continue
                if kotlin and src[i] == "$" and i + 1 < n and (src[i + 1].isalpha() or src[i + 1] == "_"):
                    i += 1
                    while i < n and (src[i].isalnum() or src[i] == "_" or src[i] == "." and i + 1 < n and src[i + 1].isalpha()): i += 1
                    buf.append("{}")
                    continue
                buf.append(src[i]); i += 1
            out.append("".join(buf))
            i += 1
            continue
        i += 1
    return out


CASES = [
    ("a melee hit with accuracy is red, with the boot's words (run 50686804857)",
     "boss spec demo: special swing: accuracy is for a ranged or a magic hit" in lint(MELEE_ACCURACY)),
    ("the same melee hit without accuracy is green", lint(MELEE_PLAIN) == []),
    ("a ranged hit with accuracy is green", lint(RANGED_ACCURACY) == []),
    ("a quest boss's special only the boss engine runs is red",
     lint(ENGINE_ONLY) == ["boss spec demo: special roar: needs the boss engine, which doesn't run a quest_boss: "
                           "use immediate, on_attack_percent or after_attacks"]),
    ("a param typo is red, named as Kotlin prints a set",
     "boss spec demo: special roar: effect stat_drain has no param [amout]" in lint(PARAM_TYPO)),
    ("nothing left against a prayer is red", "boss spec demo: no attack next to the player against Protect from melee" in lint(PRAYER_GAP)),
    ("not TOML is red, not a crash", lint("key = ")[0].startswith("boss spec demo: not TOML")),
    # Dad's rules (the boss release, 9f4a94f9a): melee_reach, gives_up_at, knockback, dragonfire, sight.
    ("a melee_reach without from_afar every_attack is red",
     "boss spec demo: attack bite: melee_reach needs from_afar = every_attack: otherwise he only stops next to the player"
     in lint(PRAYER_GAP.replace('unless_prayer = "melee"', "melee_reach = 2"))),
    ("gives_up_at at or above his hitpoints is red",
     "boss spec demo: gives_up_at is a number from 1 to below his hitpoints"
     in lint(MELEE_PLAIN.replace('main = "demo_npc"', 'main = "demo_npc"\ngives_up_at = 50') + "\n[stats.normal]\nhitpoints = 50\n")),
    ("a knockback without tiles or stun_ticks is red",
     "boss spec demo: special swing: effect knockback does nothing without tiles or stun_ticks"
     in lint(MELEE_PLAIN.replace('effect = "hits"\nparams = { hits = [{ delay = 1 }], as_attack = true }',
                                 'effect = "knockback"\nparams = { message = "Whoosh" }'))),
    ("sight without aggressive is red",
     "boss spec demo: sight needs aggressive = true" in lint(MELEE_PLAIN.replace('main = "demo_npc"', 'main = "demo_npc"\nsight = 8'))),
    ("every spec in the repo is green", bl.main([]) == 0),
]

kt_src = open(os.path.join(REPO, bl.RULES_KT), encoding="utf-8").read()
py_src = open(os.path.join(HERE, "boss_speclint.py"), encoding="utf-8").read()
kt = kotlin_messages(kt_src)
missing = sorted(kt - python_messages(py_src))
CASES += [
    ("the parity check reads BossAttackRules.kt's texts", "accuracy is for a ranged or a magic hit" in kt and len(kt) > 60),
    ("every problem text of BossAttackRules.kt is one boss_speclint.py gives (port a new rule here too)", not missing),
]

failed = [name for name, ok in CASES if not ok]
for name in failed: print("FAIL", name)
if missing: print("not in boss_speclint.py:\n  " + "\n  ".join(missing))
print(f"BOSS-SPECLINT-FIXTURES cases={len(CASES)} failed={len(failed)}")
sys.exit(1 if failed else 0)
