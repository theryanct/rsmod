#!/usr/bin/env python3
"""Fixtures for internal_api_scan.py (rsmod-backlog#1382). The first case is Dad's red compile (77a902432,
focused 50676989398): BossGivesUp.kt added `npc.clearHeroPoints()` without an opt-in, which Kotlin refuses.
Also runs the real CLI on a throwaway git repo (added lines only, main sources only, exit code, summary).
Prints INTERNAL-API-FIXTURES cases=N ok=M; exit 1 on any miss.
"""
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import internal_api_scan as ia  # noqa: E402

DECLS = """
public class PathingEntity {
    @InternalApi
    public fun clearHeroPoints() {
        heroPoints.clear()
    }

    @InternalApi(
        "This flag is for internal use only and does not visually hide entities. " +
            "Use `NpcRepository.hide` for npcs."
    )
    public var hidden: Boolean = false

    @InternalApi public fun extractInterval(packed: Long): Int = packed.toInt()

    @InternalApi
    public operator fun get(timerType: Int): Long? = null
}

@InternalApi("Usage of this function should only be used internally, or sparingly.")
public fun Player.ifCloseInputDialog() {}

public class VarpPluginBuilder(@InternalApi public var internal: String? = null)

public fun clearInteraction() {}
"""

# (name, added line, file text around it, names it must flag)
CASES = [
    ("Dad's red compile", "            npc.clearHeroPoints()", "", ["clearHeroPoints"]),
    ("extension fun", "        player.ifCloseInputDialog()", "", ["ifCloseInputDialog"]),
    ("one-line decl", "    val i = timers.extractInterval(p)", "", ["extractInterval"]),
    ("property after a multi-line annotation", "    if (npc.hidden) return", "", ["hidden"]),
    ("public sibling", "        npc.clearInteraction()", "", []),
    ("same name without the dot", "fun clearHeroPoints() = Unit", "", []),
    ("comment", "    // npc.clearHeroPoints() is internal", "", []),
    ("skipped common name (get)", "    val t = timers.get(1)", "", []),
    ("skipped common name (internal)", "    builder.internal = name", "", []),
    ("file opts in", "        npc.clearHeroPoints()", "@file:OptIn(InternalApi::class)\n", []),
    ("function opts in", "        npc.clearHeroPoints()", "    @OptIn(InternalApi::class)\n    fun x() {", []),
]


def run_cli(tmp):
    def git(*a):
        subprocess.run(["git", "-C", tmp, *a], check=True, capture_output=True, text=True)

    def write(rel, text):
        p = os.path.join(tmp, rel)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w", encoding="utf-8") as f:
            f.write(text)

    git("init", "-q", "-b", "main")
    git("config", "user.email", "t@t")
    git("config", "user.name", "t")
    write("engine/game/src/main/kotlin/E.kt", DECLS)
    write("content/b/src/main/kotlin/Old.kt", "fun a(npc: Npc) { npc.clearHeroPoints() }\n")
    write("content/b/build.gradle.kts", "dependencies {\n    implementation(projects.api.pluginCommons)\n}\n")
    # api/game-process compiles such calls: the marker class is not on its classpath.
    write("api/p/build.gradle.kts", "dependencies {\n    implementation(projects.engine.game)\n}\n")
    git("add", "-A")
    git("commit", "-qm", "base")
    git("checkout", "-qb", "work")
    write("content/b/src/main/kotlin/B.kt", "fun b(npc: Npc) {\n    npc.clearHeroPoints()\n}\n")
    write("content/b/src/integration/kotlin/T.kt", "fun t(npc: Npc) { npc.clearHeroPoints() }\n")
    write("api/p/src/main/kotlin/P.kt", "fun p(npc: Npc) { npc.clearHeroPoints() }\n")
    git("add", "-A")
    git("commit", "-qm", "work")
    p = subprocess.run([sys.executable, "-I", os.path.join(HERE, "internal_api_scan.py"), "--root", tmp, "--base", "main"],
                       capture_output=True, text=True)
    return p.returncode, p.stdout + p.stderr


def main():
    names = ia.declared_names(DECLS)
    want_names = {"clearHeroPoints", "hidden", "extractInterval", "get", "ifCloseInputDialog", "internal"}
    total, ok = 0, 0

    def check(label, cond, detail=""):
        nonlocal total, ok
        total += 1
        if cond:
            ok += 1
        else:
            print(f"MISS {label} {detail}")

    check("declared names", names == want_names, f"got {sorted(names)}")
    for label, line, context, want in CASES:
        got = ia.flag_line(line, names, context + "\n" + line)
        check(label, got == want, f"want {want} got {got}")
    tmp = tempfile.mkdtemp(prefix="iascan")
    try:
        code, out = run_cli(tmp)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    check("cli exit 1 on the new call", code == 1, out)
    check("cli flags only the added main line", "content/b/src/main/kotlin/B.kt:2: clearHeroPoints" in out
          and "Old.kt" not in out and "T.kt" not in out and "P.kt" not in out, out)
    check("cli summary", "INTERNAL-API flagged=1" in out, out)
    print(f"INTERNAL-API-FIXTURES cases={total} ok={ok}")
    return 0 if ok == total else 1


if __name__ == "__main__":
    sys.exit(main())
