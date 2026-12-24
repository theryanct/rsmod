#!/usr/bin/env python3
"""Must-pass and must-fail cases for tools/ci/signals.py on a made-up GitHub (run in Batch boot)."""
import io
import os
import sys
import tempfile
import tomllib
from contextlib import redirect_stdout

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import signals as sg  # noqa: E402
import verify_modes  # noqa: E402

cases = []


def want(name, cond):
    cases.append((name, bool(cond)))


FEAT = {"feature": {"a": {"signals": ["BOOT OK after ", "x-one|x-two"]}, "b": {}},
        "fixtures": {"tools/ci/t_test.py": "T-FIXTURES cases="}}
S = sg.strings(FEAT)
want("strings: every feature signal, both halves of a|b, every fixture line, mode= and op_coverage",
     S == {"BOOT OK after ", "x-one", "x-two", "T-FIXTURES cases=", "mode=", "op_coverage: "})
LOG = "\n".join([
    "2026-12-23T10:00:00.1234567Z ##[group]Run python3 x",
    "2026-12-23T10:00:01.0000000Z BOOT OK after 31 s",
    "2026-12-23T10:00:02.0000000Z noise",
    '2026-12-23T10:00:03.0000000Z \x1b[36;1mecho "T-FIXTURES cases=$N"\x1b[0m',
    "2026-12-23T10:00:04.0000000Z T-FIXTURES cases=9 ok=9",
    "2026-12-23T10:00:05.0000000Z mode=short (decided in scope)",
    "2026-12-23T10:00:06.0000000Z op_coverage: 0 new",
    "2026-12-23T10:00:07.0000000Z x-two seen",
    "no stamp BOOT OK after 1 s",
])
K = sg.keep(LOG, S)
want("keep: the signal lines, in log order, timestamp cut", K == ["BOOT OK after 31 s", '\x1b[36;1mecho "T-FIXTURES cases=$N"\x1b[0m',
                                                                   "T-FIXTURES cases=9 ok=9", "mode=short (decided in scope)",
                                                                   "op_coverage: 0 new", "x-two seen", "no stamp BOOT OK after 1 s"])
want("keep: echo lines are kept (verify drops them itself)", any("echo" in x for x in K))
want("keep: noise and group lines are dropped", not any("noise" in x or "##[group]" in x for x in K))
# The file holds every line verify would count: each signal verify's matcher finds in the whole log, it finds in the file too.
for sig in ["BOOT OK after ", "x-one|x-two", "T-FIXTURES cases="]:
    full = [x for x in LOG.splitlines() if verify_modes.signal_hit(sig, x)]
    kept = [x for x in K if verify_modes.signal_hit(sig, x)]
    want(f"verify's matcher finds {sig!r} in the file exactly as often as in the log", len(full) == len(kept))
with open(os.path.join(HERE, "features.toml"), "rb") as f:
    real = sg.strings(tomllib.load(f))
want("the real features.toml: every fixture line and every boot signal is kept", "BOOT OK after " in real
     and "TREE-REUSE-FIXTURES cases=" in real and "BASELINE-RATCHET " in real and "JUDGE-FILES-FIXTURES cases=" in real)


def hub(jobs, log=LOG):
    def api(path, raw=False):
        if "/actions/jobs/" in path:
            return log
        return {"jobs": jobs}
    return api


SHA = "a" * 40
with tempfile.TemporaryDirectory() as d:
    os.makedirs(os.path.join(d, "tools", "ci"))
    with open(os.path.join(d, "tools", "ci", "features.toml"), "w", encoding="utf-8") as f:
        f.write('[feature.a]\nsignals = ["BOOT OK after "]\n[fixtures]\n"x" = "T-FIXTURES cases="\n')
    out = os.path.join(d, "signals.txt")
    with redirect_stdout(io.StringIO()):
        rc = sg.main(["51", SHA, out], hub([{"name": "boot", "id": 510}, {"name": "base / unit", "id": 511}]), d)
    text = open(out, encoding="utf-8").read().splitlines()
    want("main: the header names sha, run and the boot job", rc == 0 and text[0] == f"SIGNALS sha={SHA} run=51 job=510")
    want("main: then the kept lines", "BOOT OK after 31 s" in text and "noise" not in text)
    with redirect_stdout(io.StringIO()):
        want("main must-fail: no boot job writes nothing and exits 1",
             sg.main(["51", SHA, os.path.join(d, "none.txt")], hub([{"name": "base / unit", "id": 511}]), d) == 1
             and not os.path.exists(os.path.join(d, "none.txt")))
        want("main must-fail: two boot jobs", sg.main(["51", SHA, out + "2"], hub([{"name": "boot", "id": 1}, {"name": "boot", "id": 2}]), d) == 1)
        want("main: a bad run id or sha is usage", [sg.main(a, hub([]), d) for a in (["x", SHA, out], ["51", "abc", out], [])] == [2, 2, 2])

bad = [n for n, ok in cases if not ok]
for n in bad:
    print("FAIL " + n)
print(f"SIGNALS-FIXTURES cases={len(cases)} ok={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
