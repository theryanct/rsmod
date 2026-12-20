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

public class ProtectedAccess {
    @InternalApi
    public fun processQueuedHit(hit: Hit) {}
}

public object ProtectedAccessLauncher {
    @InternalApi(message = "Usage of this function should only be used internally, or sparingly.")
    public fun launchLenient(player: Player, block: suspend ProtectedAccess.() -> Unit) {}
}

public class AreaIndex {
    @InternalApi
    public fun registerAll(zone: ZoneKey) {}
}

// Same name, public: a bare registerAll( could be this one.
public fun registerAll(things: List<Int>) {}

// Worker 1's review of 6b48d4848: none of these makes a name shared (PlayerStatExtensions.kt:109,
// PlayerExtensions.kt:521): a local, an internal or a private declaration can't be meant from another module.
public fun Player.statsThing() {
    val clearHeroPoints = 3
    fun processQueuedHit(x: Int) {}
}

internal fun ProtectedAccess.processQueuedHit(builder: HitBuilder) {}

private fun launchLenient(x: Int) {}

public class Holder {
    private val clearHeroPoints: Int = 0
}
"""

# (name, file text: the added line starts with ">>", names it must flag on that line)
CASES = [
    ("Dad's red compile", ">>            npc.clearHeroPoints()", ["clearHeroPoints"]),
    ("extension fun", ">>        player.ifCloseInputDialog()", ["ifCloseInputDialog"]),
    ("one-line decl", ">>    val i = timers.extractInterval(p)", ["extractInterval"]),
    ("property after a multi-line annotation", ">>    if (npc.hidden) return", ["hidden"]),
    ("public sibling", ">>        npc.clearInteraction()", []),
    ("declares the same name", ">>fun clearHeroPoints() = Unit", []),
    ("comment", ">>    // npc.clearHeroPoints() is internal", []),
    ("skipped common name (get)", ">>    val t = timers.get(1)", []),
    ("skipped common name (internal)", ">>    builder.internal = name", []),
    ("file opts in", "@file:OptIn(InternalApi::class)\n>>        npc.clearHeroPoints()", []),
    ("function opts in", "    @OptIn(InternalApi::class)\n    fun x() {\n>>        npc.clearHeroPoints()\n    }", []),
    ("class opts in", "@OptIn(InternalApi::class)\nclass A {\n    fun x() {\n>>        npc.clearHeroPoints()\n    }\n}", []),
    ("expression body opts in", "@OptIn(InternalApi::class)\nfun x(npc: Npc) =\n>>    npc.clearHeroPoints()", []),
    ("own @InternalApi propagates", "    @InternalApi\n    fun x() {\n>>        npc.clearHeroPoints()\n    }", []),
    # Worker 1's review of 665bcc7c5, gap 1: bare calls, as content makes them (OsfWorld.kt:124, WinScene.kt:22).
    ("bare call in a receiver lambda", "onNpcQueue(q) {\n>>    processQueuedHit(landingOnRock(it.args))\n}",
     ["processQueuedHit"]),
    ("bare call, top-level fun", ">>    launchLenient(player, scene)", ["launchLenient"]),
    ("bare call of a name a public fun shares", ">>    registerAll(things)", []),
    ("dotted call of a shared name", ">>    index.registerAll(zone)", ["registerAll"]),
    ("override declares it", ">>    override fun processQueuedHit(hit: Hit) {", []),
    # Gap 2: callable references.
    ("bound reference", ">>    val f = npc::clearHeroPoints", ["clearHeroPoints"]),
    ("unbound reference", ">>    npcs.forEach(Npc::clearHeroPoints)", ["clearHeroPoints"]),
    # Gap 3: the opt-in covers its own declaration only; a comment covers nothing.
    ("comment mentions InternalApi", "// see InternalApi\nfun y() {\n>>    npc.clearHeroPoints()\n}", ["clearHeroPoints"]),
    ("another function opts in",
     "@OptIn(InternalApi::class)\nfun x() {\n    npc.clearHeroPoints()\n}\n\nfun y() {\n>>    npc.clearHeroPoints()\n}",
     ["clearHeroPoints"]),
    ("after an opted-in expression body",
     "@OptIn(InternalApi::class)\nfun x(npc: Npc) = npc.clearHeroPoints()\n\nfun y(npc: Npc) {\n>>    npc.clearHeroPoints()\n}",
     ["clearHeroPoints"]),
    # From the 400-commit replay: shapes on main that compile.
    ("opt-in over a multi-line class header (CabinFeverHooks)",
     "@OptIn(InternalApi::class)\n@Singleton\nclass H\n@Inject\nconstructor(\n    private val l: ProtectedAccessLauncher,\n) {\n"
     "    fun f() {\n>>        l.launchLenient(player) { x() }\n    }\n}", []),
    ("opt-in over params with a lambda type (WinScene)",
     "@OptIn(InternalApi::class)\npublic fun ProtectedAccessLauncher.launchWinScene(\n    player: Player,\n"
     "    scene: suspend ProtectedAccess.() -> Unit,\n): Boolean {\n>>    launchLenient(player, scene)\n    return true\n}", []),
    ("import line", ">>import org.rsmod.api.player.ui.ifCloseInputDialog", []),
    ("reference to a shared name (Music::hidden)", ">>    repo.getAll().filterNot(Music::registerAll)", []),
    # Worker 1's review of 6b48d4848: the ticket's own names, through a local val / an internal fun of the same name.
    ("bare processQueuedHit (OsfWorld's shape)", "onNpcQueue(q) {\n>>    processQueuedHit(landingOnRock(it.args))\n}",
     ["processQueuedHit"]),
    ("npc::clearHeroPoints", ">>    val f = npc::clearHeroPoints", ["clearHeroPoints"]),
    # Aliased imports: the alias is the name.
    ("alias import then a call", "import org.rsmod.game.entity.clearHeroPoints as chp\nfun y() {\n>>    npc.chp()\n}",
     ["clearHeroPoints"]),
    ("alias import then a bare call", "import org.rsmod.api.player.protect.launchLenient as ll\n>>    ll(player) {}",
     ["launchLenient"]),
    ("alias of another name", "import org.foo.clearHeroPointsX as chp\n>>    npc.chp()", []),
    # A string template's code is code.
    ("call in a string template", '>>    val s = "${npc.clearHeroPoints()} done"', ["clearHeroPoints"]),
    ("name as plain string text", '>>    val s = "npc.clearHeroPoints() is internal"', []),
    ("commented-out opt-in", "// @OptIn(InternalApi::class)\nfun y() {\n>>    npc.clearHeroPoints()\n}", ["clearHeroPoints"]),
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
    # api/player's own `internal fun ProtectedAccess.processQueuedHit` (PlayerExtensions.kt:324): within its module a
    # bare call may be that one.
    write("content/b/src/main/kotlin/Own.kt", "internal fun Foo.launchLenient(x: Int) {}\n")
    git("add", "-A")
    git("commit", "-qm", "base")
    git("checkout", "-qb", "work")
    write("content/b/src/main/kotlin/B.kt", "fun b(npc: Npc) {\n    npc.clearHeroPoints()\n}\n")
    write("content/b/src/integration/kotlin/T.kt", "fun t(npc: Npc) { npc.clearHeroPoints() }\n")
    write("api/p/src/main/kotlin/P.kt", "fun p(npc: Npc) { npc.clearHeroPoints() }\n")
    write("content/b/src/main/kotlin/C.kt", "fun Foo.c() {\n    launchLenient(1)\n}\n")
    write("content/d/build.gradle.kts", "dependencies {\n    implementation(projects.api.pluginCommons)\n}\n")
    write("content/d/src/main/kotlin/D.kt", "fun d() {\n    launchLenient(player) {}\n}\n")
    git("add", "-A")
    git("commit", "-qm", "work")
    p = subprocess.run([sys.executable, "-I", os.path.join(HERE, "internal_api_scan.py"), "--root", tmp, "--base", "main"],
                       capture_output=True, text=True)
    return p.returncode, p.stdout + p.stderr


def main():
    names = ia.declared_names(DECLS)
    want_names = {"clearHeroPoints", "hidden", "extractInterval", "get", "ifCloseInputDialog", "internal", "processQueuedHit",
                  "launchLenient", "registerAll"}
    shared = ia.shared_names([DECLS], names)
    total, ok = 0, 0

    def check(label, cond, detail=""):
        nonlocal total, ok
        total += 1
        if cond:
            ok += 1
        else:
            print(f"MISS {label} {detail}")

    check("declared names", names == want_names, f"got {sorted(names)}")
    check("shared names", shared == {"registerAll"}, f"got {sorted(shared)}")
    for label, marked, want in CASES:
        lines = marked.split("\n")
        n = next(i for i, line in enumerate(lines, 1) if line.startswith(">>"))
        lines[n - 1] = lines[n - 1][2:]
        got = [name for at, name in ia.flag_file("\n".join(lines), [(n, lines[n - 1])], names, shared) if at == n]
        check(label, got == want, f"want {want} got {got}")
    tmp = tempfile.mkdtemp(prefix="iascan")
    try:
        code, out = run_cli(tmp)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    check("cli exit 1 on the new call", code == 1, out)
    check("cli flags only the added main line", "content/b/src/main/kotlin/B.kt:2: clearHeroPoints" in out
          and "Old.kt" not in out and "T.kt" not in out and "P.kt" not in out, out)
    check("cli: a module's own internal fun of the name", "C.kt" not in out, out)
    check("cli: another module's internal fun doesn't count", "content/d/src/main/kotlin/D.kt:2: launchLenient" in out, out)
    check("cli summary", "INTERNAL-API flagged=2" in out, out)
    print(f"INTERNAL-API-FIXTURES cases={total} ok={ok}")
    return 0 if ok == total else 1


if __name__ == "__main__":
    sys.exit(main())
