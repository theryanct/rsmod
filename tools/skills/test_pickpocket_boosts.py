"""Regression check: pickpocket success applies the Wiki boosts (manager, 2026-11-28).

Gloves of silence x1.05, Thieving/Max cape x1.10, Ardougne diary x1.10 (hook, off until diaries).
Run: python tools/skills/test_pickpocket_boosts.py (repo root).
"""
import os
import sys

p = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "content", "skills", "thieving", "src",
                 "main", "kotlin", "org", "rsmod", "content", "skills", "thieving", "Thieving.kt")
s = open(p, encoding="utf-8").read()
need = ["pickpocketSucceeds(pickpocket.low, pickpocket.high)", "gloves_of_silence) }) rate *= 1.05",
        "rate *= 1.10\n        if (ardougneDiaryBoost()) rate *= 1.10", 'find("hunting_silent_gloves")',
        'find("skillcape_thieving")', 'find("skillcape_max")']
missing = [n for n in need if n not in s]
print("pickpocket boosts: " + ("ok" if not missing else "MISSING " + str(missing)))
sys.exit(1 if missing else 0)
