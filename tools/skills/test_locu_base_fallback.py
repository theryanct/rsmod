"""Regression check: item-on-loc falls back to the base multiloc (Ryan, 2026-11-28).

Talisman on the air altar ruins did nothing: callers pass the visible multiloc variant, and
Runecraft binds the base (map) loc. Both LocU op and ap triggers must try the base type.
Run: python tools/skills/test_locu_base_fallback.py (repo root).
"""
import os
import sys

p = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "api", "player", "src", "main",
                 "kotlin", "org", "rsmod", "api", "player", "interact", "LocUInteractions.kt")
s = open(p, encoding="utf-8").read()
ok = all(f"LocUEvents.{ev}(base, target, locTypes[base], objType, invSlot)" in s for ev in ("Op", "Ap"))
print("locu base fallback: " + ("ok" if ok else "MISSING"))
sys.exit(0 if ok else 1)
