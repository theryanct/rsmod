#!/usr/bin/env python3
"""C2 interface lint, widened (v7 §4 C2, v8 item 12). Three checks, keyed so a line edit never drifts:

  1 handler  A component in a server-opened interface needs a button handler (onIfOverlayButton /
             onIfModalButton) when it has an op label, is an if1 button (buttontype != 0), or has an
             op enabled by an ifSetEvents(...) call. One row per op: (handler, iface:comp, opN, label).
             An unbound "Close" op is covered only on the modal path (If3ButtonHandler closes the
             modal); an overlay Close is not. A sub-op handler alone is not a button handler.
  2 events   A component of an interface the server opens as a modal, with a handler, must have an op
             enabled: cache static events, or an ifSetEvents(...) on it. If1 buttons need no events.
             Row: (events, iface:comp, -, -).
  3 cs2      Every runClientScript call matches the script's declared arg counts
             (tools/lint/cs2_args_check.py, run unedited). MISMATCH and UNVERIFIED are gaps; the
             key hashes the call text: (cs2, file, sha1[:12]#n, MISMATCH|UNVERIFIED, script).

Handler truth is runtime: the boot dump .data/logs/interface-components.tsv (C2InterfaceDump.kt,
-Drsmod.c2dump=true via C2DUMP=1 tools/ci/boot-test.sh), because sweeps bind buttons in loops. Opens
and ifSetEvents are static (Kotlin). Fails closed: an ifSetEvents whose events cannot be parsed
counts as transmitting every labelled op (check 1) and as enabling nothing (check 2); a target it
cannot resolve is counted and printed. "Server-opened" = named in an ifOpen* call, or any component
of it has a bound handler.

Lists: interface_lint_allow.tsv (check, comp glob, op|*, label|*, reason; capped at 20% of gaps) mirrors
If3ButtonHandler's CLIENT_HANDLED / STONE names, which are NOT coverage by themselves.
interface_lint_baseline.tsv is shrink-only (tools/ci/baseline_ratchet.py). Any row in neither fails;
so does a historic escape that a list or the server-opened filter would mask. UNVERIFIED cs2 calls
have their own count; a new UNVERIFIED key fails like a mismatch.

Out of scope: a handler that exists but ignores a sub or an op; drag / target (T) events; ops a cs2
onOp handles client-side are still flagged (the baseline absorbs them). Needs a boot: not part of S1.

usage: interface_lint.py [--runtime DIR] [--cache DIR] [--root DIR] [--cs2-output FILE]
                         [--allow F] [--baseline F] [--tsv OUT] [--write-baseline F] [--report] [--quiet]
exit: 0 clean, 1 NEW rows / masked historic / allow cap, 2 missing or empty input.
"""
import fnmatch
import hashlib
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools", "lint"))
import cs2_args_check as cs2  # noqa: E402  (strip_comments, matching, split_args; run unedited)

SKIP_DIRS = {"build", ".git", ".gradle", ".claude", ".scratch", "node_modules", ".data"}
REF_OBJ_RE = re.compile(r"\b(?:object|class)\s+(\w+)\s*:\s*(Component|Interface)References\(\)\s*\{")
FIND_RE = re.compile(r"\bval\s+(\w+)\s*(?::\s*\w+\s*)?=\s*find\(\s*\"([^\"]+)\"")
ALIAS_RE = re.compile(r"\btypealias\s+(\w+)\s*=\s*(\w+)")
LIST_VAL_RE = re.compile(r"\bval\s+(\w+)\s*(?::\s*[\w<>, ]+)?=\s*(?:listOf|setOf|arrayOf|mutableListOf)\(")
OPEN_RE = re.compile(r"\b(ifOpen(?:MainModal|MainSidePair|Main|Overlay|Sub|Chat|Side|Top|FullOverlay))\s*\(")
# PlayerInterfaceExtensions: these call openModal (MainSidePair opens both of its interfaces as modals).
MODAL_OPENS = {"ifOpenMainModal", "ifOpenMainSidePair", "ifOpenMain", "ifOpenSide", "ifOpenChat"}

# Expected outcome per historic escape (v8 yield). Keys are matched on their first three fields.
HISTORIC = [
    ("ESC-61", "Autocast picker spells (dynamic children, events set, no handler)",
     ("handler", "autocast:spells", "op1")),
    ("ESC-70", "POH House Options build mode on", ("handler", "poh_options:build_mode_on", "op1")),
    ("ESC-191", "examine_item cs2 arg count (client error 6003)", ("cs2-script", "examine_item", None)),
    ("ESC-217", "every runClientScript arg list vs the cs2 footers", ("cs2-all", None, None)),
    ("ESC-173", "Tanning (if1 buttons had no packet listener: routing, not events)", None),
]
# C2InterfaceDump's boot fixture (bound + unbound component of an interface nothing else uses).
BOOT_FIXTURE_IFACE = "rangingguild_ticketexchange"
# Not a catch: its fix was "client-handled" (the bank search filters client-side). Its allow row
# must stay; the fixtures show it would be NEW without it.
CLIENT_HANDLED_ROW = ("handler", "bankmain:search")


def kt_texts(root):
    out = {}
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for f in filenames:
            if f.endswith(".kt"):
                p = os.path.join(dirpath, f)
                try:
                    out[os.path.relpath(p, root).replace(os.sep, "/")] = cs2.strip_comments(
                        open(p, encoding="utf-8", errors="replace").read())
                except OSError:
                    pass
    return out


def block_end(s, start):
    depth = 0
    for i in range(start, len(s)):
        if s[i] == "{":
            depth += 1
        elif s[i] == "}":
            depth -= 1
            if depth == 0:
                return i + 1
    return len(s)


class Refs:
    """Component / interface references: `Obj.field` (or a typealias of Obj) and find("...")."""

    def __init__(self, texts):
        self.refs, self.aliases, self.lists = {}, {}, {}
        for s in texts.values():
            for m in ALIAS_RE.finditer(s):
                self.aliases[m.group(1)] = m.group(2)
            for m in REF_OBJ_RE.finditer(s):
                body = s[m.end() - 1:block_end(s, m.end() - 1)]
                for v in FIND_RE.finditer(body):
                    self.refs[(m.group(1), v.group(1))] = v.group(2)
            for m in re.finditer(r"\b(?:object|class)\s+(\w+)[^{;=]*?\{", s):
                body = s[m.end() - 1:block_end(s, m.end() - 1)]
                for v in LIST_VAL_RE.finditer(body):
                    close = cs2.matching(body, v.end() - 1)
                    if close > 0:
                        self.lists.setdefault((m.group(1), v.group(1)), body[v.end():close])

    def one(self, expr):
        expr = re.sub(r"^\s*\w+\s*=\s*(?!=)", "", expr).strip()
        m = re.fullmatch(r'find\(\s*"([^"]+)"\s*\)', expr)
        if m:
            return m.group(1)
        m = re.fullmatch(r"(\w+)\.(\w+)", expr)
        if not m:
            return None
        return self.refs.get((self.aliases.get(m.group(1), m.group(1)), m.group(2)))

    def many(self, expr):
        """A list field `Obj.field = listOf(refs...)` -> names, or None."""
        m = re.fullmatch(r"\s*(\w+)\.(\w+)\s*", expr)
        if not m:
            return None
        body = self.lists.get((self.aliases.get(m.group(1), m.group(1)), m.group(2)))
        if body is None:
            return None
        names = [self.one(a) for a in cs2.split_args(body)]
        return None if not names or None in names else names


def loop_source(s, at, var):
    """The iterable of the innermost `for (var in X)` before `at`, if any."""
    best = None
    for m in re.finditer(r"\bfor\s*\(\s*" + re.escape(var) + r"\s+in\s+([\w.]+)\s*\)", s[:at]):
        best = m.group(1)
    return best


def scan_static(texts, refs):
    """-> setevents {comp: set(op)}, unparsable {comp}, unresolved [where], opened {iface}, modal {iface}."""
    setevents, unparsable, unresolved, opened, modal = {}, set(), [], set(), set()
    for rel, s in texts.items():
        for m in re.finditer(r"\bifSetEvents\s*\(", s):
            if re.search(r"\bfun\s+(?:[\w.]+\.)?$", s[max(0, m.start() - 40):m.start()]):
                continue
            close = cs2.matching(s, m.end() - 1)
            if close < 0:
                continue
            args = cs2.split_args(s[m.end():close])
            if len(args) < 2:
                continue
            target = args[0].strip()
            names = [refs.one(target)] if refs.one(target) else None
            if names is None and re.fullmatch(r"\w+", target):
                src = loop_source(s, m.start(), target)
                names = refs.many(src) if src else None
            if not names:
                unresolved.append(f"{rel}:{s.count(chr(10), 0, m.start()) + 1} {target}")
                continue
            ops, ok = set(), True
            for a in args[2:]:
                e = re.fullmatch(r"\s*(?:\w+\s*=\s*)?IfEvent\.(\w+)\s*", a)
                if not e:
                    ok = False
                    continue
                n = re.fullmatch(r"Op(\d+)", e.group(1))
                if n:
                    ops.add(int(n.group(1)))
            for n in names:
                setevents.setdefault(n, set()).update(ops)
                if not ok or len(args) < 3:
                    unparsable.add(n)
        for m in OPEN_RE.finditer(s):
            if re.search(r"\bfun\s+(?:[\w.]+\.)?$", s[max(0, m.start() - 40):m.start()]):
                continue
            close = cs2.matching(s, m.end() - 1)
            if close < 0:
                continue
            args = cs2.split_args(s[m.end():close])
            if not args:
                continue
            targets = args[:2] if m.group(1) == "ifOpenMainSidePair" else args[:1]
            is_modal = m.group(1) in MODAL_OPENS or (
                m.group(1) == "ifOpenSub" and any("IfSubType.Modal" in a for a in args[1:]))
            for a in targets:
                name = refs.one(a)
                if not name:
                    continue
                opened.add(name)
                if is_modal:
                    modal.add(name)
    return setevents, unparsable, unresolved, opened, modal


def read_dump(path):
    rows = []
    for line in open(path, encoding="utf-8"):
        c = line.rstrip("\n").split("\t")
        if len(c) < 11 or not c[0].isdigit():
            continue
        rows.append({"iface": int(c[0]), "comp": int(c[1]), "name": c[2] or f"{c[0]}:{c[1]}",
                     "v3": c[3] == "1", "buttontype": int(c[4] or 0),
                     "ops": c[5].split("|") if c[5] else [],
                     "static": {int(x) for x in c[6].split(",") if x},
                     "overlay": c[7] == "1", "modal": c[8] == "1", "subop": c[9] == "1"})
    return rows


def read_sym(path):
    out = {}
    if os.path.exists(path):
        for line in open(path, encoding="utf-8"):
            c = line.rstrip("\n").split("\t")
            if len(c) == 2 and c[0].isdigit():
                out[int(c[0])] = c[1]
    return out


def cs2_rows(texts, output):
    """MISMATCH / UNVERIFIED lines of cs2_args_check -> {key: info}; key hashes the call text."""
    rows, seen, calls = {}, {}, 0
    for line in output.splitlines():
        m = re.match(r"(ok|MISMATCH|UNVERIFIED)\s+(\S+):(\d+)\s+(.*)", line)
        if not m:
            continue
        calls += 1
        if m.group(1) == "ok":
            continue
        rel, ln, rest = m.group(2), int(m.group(3)), m.group(4)
        s = texts.get(rel, "")
        lines = s.split("\n")
        at = sum(len(x) + 1 for x in lines[:ln - 1])
        call = s.find("runClientScript", at)
        text = rest
        if call >= 0:
            close = cs2.matching(s, s.find("(", call))
            if close > 0:
                text = s[call:close + 1]
        h = hashlib.sha1(re.sub(r"\s+", "", text).encode()).hexdigest()[:12]
        n = seen.get((rel, h), 0)
        seen[(rel, h)] = n + 1
        sm = re.search(r"\b\d+\s+([a-z_][\w]*|\?)\s*:", rest)
        script = sm.group(1) if sm else "?"
        rows[("cs2", rel, f"{h}#{n}", m.group(1), script)] = f"{rel}:{ln} {rest[:160]}"
    return rows, calls


def read_keyed(path, ncols):
    out = {}
    if not path or not os.path.exists(path):
        return out
    for line in open(path, encoding="utf-8"):
        if not line.strip() or line.startswith("#"):
            continue
        c = line.rstrip("\n").split("\t")
        if len(c) >= ncols and c[0] in ("handler", "events", "cs2"):
            out[tuple(c[:ncols])] = c[ncols] if len(c) > ncols else ""
    return out


def parse(argv):
    args = {k: None for k in ("--runtime", "--cache", "--root", "--cs2-output", "--allow", "--baseline",
                               "--tsv", "--write-baseline")}
    flags, i = set(), 0
    while i < len(argv):
        a = argv[i]
        if a in args and i + 1 < len(argv):
            args[a] = argv[i + 1]
            i += 2
        else:
            flags.add(a)
            i += 1
    return args, flags


def main(argv):
    args, flags = parse(argv)
    root = args["--root"] or ROOT
    dump_p = os.path.join(args["--runtime"] or os.path.join(ROOT, ".data", "logs"), "interface-components.tsv")
    if not os.path.exists(dump_p):
        print(f"interface_lint: FAIL no runtime dump {dump_p} (boot with C2DUMP=1 tools/ci/boot-test.sh)")
        return 2
    dump = [r for r in read_dump(dump_p) if not r["name"].startswith(BOOT_FIXTURE_IFACE + ":")]
    if not dump or not any(r["overlay"] or r["modal"] for r in dump):
        print(f"interface_lint: FAIL empty runtime dump {dump_p} ({len(dump)} rows, none bound)")
        return 2
    if args["--cs2-output"]:
        cs2_out = open(args["--cs2-output"], encoding="utf-8").read()
    else:
        cache = args["--cache"] or os.path.join(ROOT, ".data", "cache", "vanilla")
        if not os.path.isdir(cache):
            print(f"interface_lint: FAIL no cache dir {cache} (check 3 needs the cs2 footers)")
            return 2
        r = subprocess.run([sys.executable, "-I", os.path.join(ROOT, "tools", "lint", "cs2_args_check.py"),
                            "--cache", cache, "--all"], capture_output=True, text=True)
        cs2_out = r.stdout
    texts = kt_texts(root)
    refs = Refs(texts)
    setevents, unparsable, unresolved, opened, modal = scan_static(texts, refs)
    ifnames = read_sym(os.path.join(root, ".data", "symbols", "interface.sym"))

    by_iface = {}
    for r in dump:
        by_iface.setdefault(r["iface"], []).append(r)
    built = set()
    for iface, comps in by_iface.items():
        if ifnames.get(iface) in opened or any(c["overlay"] or c["modal"] for c in comps):
            built.add(iface)

    gaps = {}
    for r in dump:
        if r["iface"] not in built:
            continue
        name, iname = r["name"], ifnames.get(r["iface"], str(r["iface"]))
        is_modal = iname in modal
        bound = r["overlay"] or r["modal"]
        if1 = not r["v3"] and r["buttontype"] != 0
        ev = setevents.get(name, set())
        # check 1
        if not bound:
            want = {}
            for i, label in enumerate(r["ops"], 1):
                if label.strip():
                    want[i] = label
            for i in ev:
                want.setdefault(i, "")
            if name in unparsable and not want:
                want["?"] = ""  # events we could not parse: treat as transmitting (fail closed)
            if if1:
                want.setdefault(1, r["ops"][0] if r["ops"] else "")
            for i, label in sorted(want.items(), key=lambda kv: str(kv[0])):
                if is_modal and label.strip().lower() == "close":
                    continue
                gaps[("handler", name, f"op{i}", label)] = iname
        # check 2
        if bound and is_modal and not if1 and not (r["static"] or (ev and name not in unparsable)):
            gaps[("events", name, "-", "-")] = iname
    cs2g, cs2_calls = cs2_rows(texts, cs2_out)
    if cs2_calls == 0:
        print("interface_lint: FAIL cs2_args_check reported no calls (did it run?)")
        return 2

    allow = read_keyed(args["--allow"] or os.path.join(HERE, "interface_lint_allow.tsv"), 4)
    baseline = read_keyed(args["--baseline"] or os.path.join(HERE, "interface_lint_baseline.tsv"), 4)
    base5 = read_keyed(args["--baseline"] or os.path.join(HERE, "interface_lint_baseline.tsv"), 5)

    def allowed(key):
        return any(key[0] == a[0] and fnmatch.fnmatchcase(key[1], a[1]) and a[2] in ("*", key[2])
                   and a[3] in ("*", key[3]) for a in allow)

    def state(key):
        if key[0] != "cs2" and allowed(key):
            return "allow"
        return "baseline" if key[:4] in baseline else "NEW"

    new, lines = [], []
    rows = [(k, v) for k, v in sorted(gaps.items())] + [(k, v) for k, v in sorted(cs2g.items())]
    for key, info in rows:
        st = state(key)
        lines.append("\t".join(list(key[:4]) + [st, key[4] if len(key) > 4 else "", info]))
        if st == "NEW":
            new.append(lines[-1])
    if args["--tsv"]:
        with open(args["--tsv"], "w", encoding="utf-8", newline="\n") as fh:
            fh.write("check\tkey\top\tlabel\tstate\tscript\tinfo\n" + "".join(l + "\n" for l in lines))
    if args["--write-baseline"]:
        with open(args["--write-baseline"], "w", encoding="utf-8", newline="\n") as fh:
            fh.write("# C2 interface lint baseline (v8 item 12): shrink-only (tools/ci/baseline_ratchet.py).\n"
                     "# check\tkey\top\tlabel\tscript. Generated by interface_lint.py --write-baseline.\n")
            for key, _ in rows:
                if state(key) != "allow":
                    fh.write("\t".join(list(key[:4]) + [key[4] if len(key) > 4 else ""]) + "\n")
    if "--quiet" not in flags:
        for l in lines:
            print(l)
    n_allow = sum(1 for k, _ in rows if state(k) == "allow")
    unver = [k for k in cs2g if k[3] == "UNVERIFIED"]
    unver_base = sum(1 for k in unver if k[:4] in baseline)
    stale = [k for k in baseline if k not in {r[0][:4] for r in rows}]
    print("--")
    print(f"server-opened interfaces {len(built)} of {len(by_iface)} with dump rows (modal {len(modal)} by"
          f" static opens); ifSetEvents targets {len(setevents)}, unparsable {len(unparsable)}, unresolved"
          f" {len(unresolved)}")
    for u in unresolved[:20]:
        print(f"  unresolved ifSetEvents target: {u}")
    print(f"interface_lint: {len(gaps)} interface gaps (handler"
          f" {sum(1 for k in gaps if k[0] == 'handler')}, events {sum(1 for k in gaps if k[0] == 'events')});"
          f" cs2 {cs2_calls} calls, mismatched {len(cs2g) - len(unver)}, unverified {len(unver)}"
          f" (baseline {unver_base}); allow {n_allow}, NEW {len(new)}; stale baseline rows {len(stale)}")
    if n_allow > 0.2 * max(1, len(rows)):
        print(f"interface_lint: FAIL allow-listed rows {n_allow} are over 20% of {len(rows)} gaps")
        new.append("allow cap")
    keys = [k for k, _ in rows]
    for esc, what, h in HISTORIC:
        if h is None:
            print(f"historic {esc} {what}: out of scope, C2 cannot catch it")
            continue
        if h[0] == "cs2-all":
            verdict = "would FAIL (caught)" if cs2_calls else "MASKED: no cs2 calls checked"
        elif h[0] == "cs2-script":
            masked = [k for k in base5 if k[0] == "cs2" and k[3] == "MISMATCH" and k[4] == h[1]]
            verdict = "MASKED by baseline" if masked else "would FAIL (caught)"
        else:
            # As if its handler were removed again: a row for this key must come out NEW.
            comp = next((r for r in dump if r["name"] == h[1]), None)
            probe = h + (next((k[3] for k in keys if k[:3] == h), ""),)
            if comp is None:
                verdict = "MASKED: component not in the dump"
            elif comp["iface"] not in built:
                verdict = "MASKED: interface not server-opened"
            elif allowed(probe) or any(k[:3] == h for k in baseline):
                verdict = "MASKED by " + ("allow" if allowed(probe) else "baseline")
            else:
                verdict = "would FAIL (caught)"
        print(f"historic {esc} {what}: {verdict}")
        if verdict != "would FAIL (caught)":
            new.append(f"historic {esc} masked")
    cr = [k for k in keys if k[:2] == CLIENT_HANDLED_ROW]
    print(f"client-handled {CLIENT_HANDLED_ROW[1]} (ESC-41, not a catch): "
          f"{', '.join(sorted({state(k) for k in cr})) or 'no row (bound)'}")
    if "--report" in flags:
        return 0
    for l in new[:60]:
        print("NEW\t" + l)
    return 1 if new else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
