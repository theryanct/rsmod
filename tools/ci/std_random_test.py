#!/usr/bin/env python3
"""Fixtures for std_random.py: every rule must fail a bare line, the seeded forms must pass, and the
allowlist must reject stale, reasonless and duplicate rows. Also runs the real CLI on a throwaway git
repo (main-source filter, exit code, summary line).
Prints STD-RANDOM-FIXTURES cases=N ok=M; exit 1 on any miss.
"""
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import std_random as sr  # noqa: E402

P = "content/x/src/main/kotlin/X.kt"

# (name, line, rule it must trip)
MUST_FAIL = [
    ("import kotlin Random", "import kotlin.random.Random", "stdlib-import"),
    ("import kotlin Random alias", "import kotlin.random.Random as R", "stdlib-import"),
    ("import java Random", "import java.util.Random", "stdlib-import"),
    ("import ThreadLocalRandom", "import java.util.concurrent.ThreadLocalRandom", "stdlib-import"),
    ("import SecureRandom", "import java.security.SecureRandom", "stdlib-import"),
    ("fq kotlin Random call", "val x = kotlin.random.Random.nextInt(3)", "stdlib-random"),
    ("fq java Random ctor", "val o = list.shuffled(java.util.Random(seed))", "stdlib-random"),
    ("Random.Default", "val t = roll(Random.Default)", "random-default"),
    ("Random.nextInt", "if (Random.nextInt(100) < 5) hit()", "random-default"),
    ("Random object arg", "val c = chatter.random(Random)", "random-object-arg"),
    ("ThreadLocalRandom", "val k = ThreadLocalRandom.current().nextInt()", "thread-local"),
    ("SecureRandom", "val k = SecureRandom().nextInt()", "secure-random"),
    ("Math.random", "val d = Math.random()", "math-random"),
    ("Collections.shuffle", "Collections.shuffle(list)", "collections-shuffle"),
    ("UUID.randomUUID", "val id = UUID.randomUUID()", "random-uuid"),
    ("wildcard java.util", "import java.util.*", "wildcard-import"),
    ("SplittableRandom", "val r = SplittableRandom(1)", "splittable-random"),
    ("new Date()", "val d = Date()", "date-now"),
    ("fq new Date()", "val d = java.util.Date()", "date-now"),
    ("no-arg shuffled", "val order = WORDS.indices.shuffled()", "noarg-shuffle"),
    ("no-arg shuffle", "slots.shuffle()", "noarg-shuffle"),
    ("no-arg shuffled spaced", "val o = xs.shuffled( )", "noarg-shuffle"),
    ("no-arg random", "say(LINES.random())", "noarg-pick"),
    ("no-arg randomOrNull", "val s = spots.randomOrNull() ?: return", "noarg-pick"),
    ("currentTimeMillis", "val now = System.currentTimeMillis()", "clock"),
    ("nanoTime", "val t = System.nanoTime()", "clock"),
    ("LocalDate.now", "val d = LocalDate.now(ZoneOffset.UTC)", "clock"),
    ("Instant.now", "val i = Instant.now()", "clock"),
    ("Clock.system", "val c = Clock.systemUTC()", "clock"),
    ("code before a trailing comment", "val x = LINES.random() // flavour", "noarg-pick"),
]

MUST_PASS = [
    ("ambient shuffled", "val order = random.ambient().shuffled(WORDS.indices)"),
    ("ambient pick", "say(random.ambient().pick(LINES))"),
    ("game random of", "if (random.of(100) < 5) hit()"),
    ("seeded helper", "val o = list.shuffledBySeed(random.of(Int.MAX_VALUE).toLong())"),
    ("Bounds.shuffled with picker", "bounds.shuffled { random.ambient().of(it) }"),
    ("line comment", "// kotlin.random.Random.nextInt(3) was here"),
    ("kdoc line", " * uses `.shuffled()` from the stdlib"),
    ("block comment start", "/* Math.random() */"),
    ("a name containing random", "val randomSpot = pickSpot()"),
    ("MusicPlayMode.Random enum entry", "    Random(2),"),
    ("GameRandom type", "private val random: GameRandom,"),
    ("statRandom", "if (statRandom(stats.thieving, 1, 2, 0)) ok()"),
    ("Date.from a given instant", "return authenticator.isValid(code, Date.from(now))"),
    ("import java.util.Date", "import java.util.Date"),
]


def fail_case(line, rule):
    hits = sr.scan_text(line + "\n")
    return len(hits) == 1 and rule in hits[0][2]


def pass_case(line):
    return sr.scan_text(line + "\n") == []


def allow_cases():
    flagged = "val now = System.currentTimeMillis()"
    files = {P: flagged + "\n"}
    out = []
    s, bad, stale, probs = sr.check(files, f"{P}\t{flagged}\treal-time cooldown by design\n")
    out.append(("allowlisted line passes", s["bad"] == 0 and s["stale"] == 0 and s["allowed"] == 1))
    s, bad, stale, probs = sr.check(files, "")
    out.append(("unlisted line is bad", s["bad"] == 1 and bad and bad[0].startswith(P + ":1:")))
    s, bad, stale, probs = sr.check(files, f"{P}\t{flagged}\tshort\n")
    out.append(("reason under 10 chars is bad", s["bad"] == 2 and len(probs) == 1))
    s, bad, stale, probs = sr.check(files, f"{P}\t{flagged}\n")
    out.append(("row without a reason column is bad", len(probs) == 1 and s["bad"] == 2))
    two = f"{P}\t{flagged}\treal-time cooldown by design\n"
    s, bad, stale, probs = sr.check(files, two + two)
    out.append(("duplicate row is bad", len(probs) == 1 and s["bad"] == 1))
    s, bad, stale, probs = sr.check({P: "val x = 1\n"}, f"{P}\t{flagged}\treal-time cooldown by design\n")
    out.append(("stale row (line gone) fails", s["stale"] == 1 and s["bad"] == 0))
    other = "content/y/src/main/kotlin/Y.kt"
    s, bad, stale, probs = sr.check({P: flagged + "\n", other: flagged + "\n"}, f"{P}\t{flagged}\treal-time cooldown by design\n")
    out.append(("a row covers only its own path", s["bad"] == 1 and other in bad[0] and s["stale"] == 0))
    s, bad, stale, probs = sr.check(files, f"{P}\tval now = System.currentTimeMillis() + 1\treal-time cooldown by design\n")
    out.append(("an edited line no longer matches its row", s["bad"] == 1 and s["stale"] == 1))
    s, bad, stale, probs = sr.check(files, f"# comment row\n\n{P}\t  {flagged}  \treal-time cooldown by design\n")
    out.append(("comment/blank rows skipped, text compared stripped", s["bad"] == 0 and s["stale"] == 0))
    return out


def cli_cases():
    out = []
    tmp = tempfile.mkdtemp(prefix="std-random-")
    try:
        def g(*a):
            subprocess.run(["git", "-C", tmp, *a], check=True, capture_output=True)

        g("init", "-q")
        os.makedirs(os.path.join(tmp, "content/x/src/main/kotlin"))
        os.makedirs(os.path.join(tmp, "content/x/src/test/kotlin"))
        os.makedirs(os.path.join(tmp, "tools/ci"))
        open(os.path.join(tmp, "content/x/src/test/kotlin/T.kt"), "w").write("val r = kotlin.random.Random(1)\n")
        open(os.path.join(tmp, P), "w").write("val o = xs.shuffled()\n")
        g("add", "-A")
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "std_random.py"), "--root", tmp], capture_output=True, text=True)
        out.append(("CLI: bad main line exits 1, test dir ignored",
                    r.returncode == 1 and "STD-RANDOM files=1 flagged=1" in r.stdout and "src/test" not in r.stdout))
        open(os.path.join(tmp, "tools/ci/std_random_allow.tsv"), "w").write(
            f"{P}\tval o = xs.shuffled()\tfixture: allowlisted on purpose\n")
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "std_random.py"), "--root", tmp], capture_output=True, text=True)
        out.append(("CLI: allowlisted exits 0", r.returncode == 0 and "bad=0 stale=0" in r.stdout))
        open(os.path.join(tmp, P), "w").write("val o = random.ambient().shuffled(xs)\n")
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "std_random.py"), "--root", tmp], capture_output=True, text=True)
        out.append(("CLI: stale row exits 1", r.returncode == 1 and "STALE-ALLOW" in r.stdout and "stale=1" in r.stdout))
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    return out


def main():
    results = []
    results += [(f"fail: {n}", fail_case(line, rule)) for n, line, rule in MUST_FAIL]
    results += [(f"pass: {n}", pass_case(line)) for n, line in MUST_PASS]
    results += allow_cases()
    results += cli_cases()
    # Every rule has at least one must-fail case.
    covered = {rule for _, _, rule in MUST_FAIL}
    results.append(("every rule has a must-fail case", covered == {r for r, _ in sr.RULES}))
    ok = 0
    for name, good in results:
        ok += bool(good)
        if not good:
            print(f"MISS {name}")
    print(f"STD-RANDOM-FIXTURES cases={len(results)} ok={ok}")
    return 0 if ok == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
