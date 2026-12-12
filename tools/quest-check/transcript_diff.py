#!/usr/bin/env python3
"""TRANSCRIPT DIFF: quest text vs the OSRS Wiki transcripts (stdlib only, no gradle).

Two checks:
  1 code      (always; offline; CI) every string literal a quest's Kotlin passes to chatNpc /
              chatPlayer (and their NoAnim/NoTurn forms), chatNpcSpecific, mesbox, objbox /
              doubleobjbox, or as a choice2..choice5 option label / explicit title, must occur in
              that quest's .dialogue files (the package's own resources plus any package whose
              class it anchors QuestDialogue.load on). ERROR otherwise.
              Normalisation: Kotlin escapes decoded, then the converter's own clean() (so <br>,
              <col>, wiki markup and "[player name]" behave as in the .dialogue), then typography
              (curly quotes, ellipsis, dashes, nbsp, whitespace). Templates (${..} / $name, and
              non-literal pieces of a "a" + x + "b" concatenation) match as ".+". Dialogue-side
              "[a/b]" placeholders match either alternative, any other "[token]" and "{player}"
              match anything (runtime rewrite hooks substitute them). A literal that is a
              word-bounded part of a single dialogue row also passes (one Wiki line split over
              two calls). Not checked: mes() game messages, non-literal arguments (counted as
              "dynamic"), the default/"Select an option" menu titles.
              Exempt: a `// authored...` comment (any case: "// Authored (not Wiki).") on a line
              the call spans, or on its own on the line above the call, or ending an unfinished
              line above (`x -> // Authored`); a trailing comment after a finished statement on
              the line above belongs to that statement, so it does not count. A standalone
              "// Authored lines ..." (plural: lines/dialogue/replies/messages/text) covers the
              block that follows, up to a blank line or a dedent. A `val NAME = "..."` constant
              used as an argument is exempt when its declaration is marked.
  2 wiki      (--wiki; local) each .dialogue file whose header names "Transcript:<Page>" is
              re-converted from the cached page in --cache (default ~/code/wiki-cache,
              Transcript_<Page>.wiki/.md, any spelling of spaces/punctuation) with the converter's
              own row loop, and diffed per section on (kind, shown text). Sections pair by title;
              repeated titles pair by content similarity. WARN: missing / extra / changed rows,
              wholly missing / extra sections, cache missing; "wiki-missing-mes" = a {{mes}} box
              the current converter emits that the (older) file lacks; "wiki-expanded-action" =
              a Wiki "above"/"previous"/... action the file replaced by copied rows (one finding
              per block). Ignored as noise (counted in the summary): depth-only changes, speaker
              label renames, sections whose rows are the same multiset in another order, a row
              moved within its section, typography, rows in a "# authored" comment block or
              marked "(authored)", and wholly missing sections of a "Trimmed" file.
              --fetch-missing downloads missing transcripts into --cache (raw wikitext, .wiki).

Owners come from tools/quest-check/quest_owners.tsv (display name of the package's QuestDef).

Output: a per-owner summary (stdout, "#"-prefixed) and a TSV
  level  owner  quest  location  kind  expected  got
to stdout, or to --out. --report FILE.md writes counts per owner/quest + first examples.
Exit 1 if any ERROR (check 1). Summary line:  transcript-diff: E errors, W warns

Usage: python -I tools/quest-check/transcript_diff.py [repo_root] [--wiki] [--quest PKG]
           [--out FILE.tsv] [--report FILE.md] [--cache DIR] [--fetch-missing]
"""
import argparse
import bisect
import difflib
import importlib.util
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request
from collections import Counter, defaultdict

HERE = os.path.dirname(os.path.abspath(__file__))
WILD = None  # a template / non-literal piece inside a string
SENT = ""  # WILD inside a normalised string


# ---------------------------------------------------------------- reuse the existing tools


def load_converter(root):
    """The converter's clean() and its row loop, without its top-level Wiki fetch (the same
    trick tools/quests/test_transcript_clean.py uses). convert(wikitext) -> rows."""
    path = os.path.join(root, "tools", "quests", "transcript_to_dialogue.py")
    src = open(path, encoding="utf-8").read()
    if "def to_rows(" in src:
        # Converter refactored into functions (R1, b204): its fetch/write only run under __main__.
        ns = {"__name__": "transcript_to_dialogue"}
        exec(compile(src, path, "exec"), ns)

        def convert(text):
            return ns["to_rows"](text)

        convert.ns = ns
        return ns["clean"], convert
    helpers = src[src.index("def _floor") : src.index("rows = []")]
    loop = src[src.index("rows = []") : src.index("with open(out_path")]
    ns = {"re": re}
    exec(helpers, ns)

    def convert(text):
        env = dict(ns)
        env["text"] = text
        exec(loop, env)
        return env["rows"]

    convert.ns = ns
    return ns["clean"], convert


def load_quest_check(root):
    path = os.path.join(root, "tools", "quest-check", "quest_check.py")
    spec = importlib.util.spec_from_file_location("quest_check", path)
    mod = importlib.util.module_from_spec(spec)
    saved = sys.argv
    sys.argv = [path, root]  # its module level reads argv[1] for ROOT
    try:
        spec.loader.exec_module(mod)
    finally:
        sys.argv = saved
    return mod


# ---------------------------------------------------------------- normalisation

TYPO = str.maketrans({"‘": "'", "’": "'", "“": '"', "”": '"', "–": "-",
                      "—": "-", " ": " ", "…": "..."})


def typo(s):
    return re.sub(r"\s+", " ", s.translate(TYPO)).strip()


# ---------------------------------------------------------------- Kotlin scanning

ESC = {"t": "\t", "b": "\b", "n": "\n", "r": "\r", "'": "'", '"': '"', "\\": "\\", "$": "$"}


def skip_template(text, i):
    """text[i:i+2] == '${': index after the matching '}' (nested strings/braces)."""
    depth, j = 0, i + 1
    while j < len(text):
        c = text[j]
        if c == '"':
            _, j = scan_string(text, j)
            continue
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return j + 1
        j += 1
    return j


def scan_string(text, i):
    """Kotlin string literal at text[i] == '"'. Returns (segments, end): segments are str
    pieces and WILD for templates."""
    segs, cur = [], []
    raw = text.startswith('"""', i)
    j = i + 3 if raw else i + 1
    while j < len(text):
        c = text[j]
        if raw and text.startswith('"""', j):
            while text.startswith('""""', j):  # extra quotes belong to the content
                cur.append('"')
                j += 1
            j += 3
            break
        if not raw and c == '"':
            j += 1
            break
        if not raw and c == "\n":  # unterminated: stop at the line end
            break
        if not raw and c == "\\" and j + 1 < len(text):
            n = text[j + 1]
            if n == "u" and re.match(r"[0-9a-fA-F]{4}", text[j + 2 : j + 6]):
                cur.append(chr(int(text[j + 2 : j + 6], 16)))
                j += 6
            else:
                cur.append(ESC.get(n, n))
                j += 2
            continue
        if c == "$":
            if text.startswith("${", j):
                segs.append("".join(cur))
                cur = []
                segs.append(WILD)
                j = skip_template(text, j)
                continue
            m = re.match(r"\$[A-Za-z_]\w*", text[j:])
            if m:
                segs.append("".join(cur))
                cur = []
                segs.append(WILD)
                j += m.end()
                continue
        cur.append(c)
        j += 1
    segs.append("".join(cur))
    return [s for s in segs if s != ""], j


def scan_file(text):
    """Spans of comments and top-level strings: (start, end, kind, payload)."""
    spans, i, n = [], 0, len(text)
    while i < n:
        c = text[i]
        if text.startswith("//", i):
            e = text.find("\n", i)
            e = n if e < 0 else e
            spans.append((i, e, "comment", text[i:e]))
            i = e
        elif text.startswith("/*", i):
            e = text.find("*/", i + 2)
            e = n if e < 0 else e + 2
            spans.append((i, e, "block", text[i:e]))
            i = e
        elif c == '"':
            segs, e = scan_string(text, i)
            spans.append((i, e, "string", segs))
            i = e
        elif c == "'":
            m = re.match(r"'(\\.|\\u[0-9a-fA-F]{4}|[^'\\])'", text[i:])
            i += m.end() if m else 1
        else:
            i += 1
    return spans


def parse_args(text, open_idx):
    """Arguments of the call whose '(' is at open_idx. Returns (args, close_idx); each arg is a
    list of tokens ('str', segs, depth) / ('code', char, depth), depth relative to the arg."""
    args, cur, depth, i = [], [], 0, open_idx + 1
    stack = []  # open brackets; a token's depth counts only ( and [ (strings inside { } of a
    # when / if block are still the shown value, strings passed to a nested call are not)
    while i < len(text):
        pdepth = sum(1 for b in stack if b != "{")
        c = text[i]
        if text.startswith("//", i):
            e = text.find("\n", i)
            i = len(text) if e < 0 else e
            continue
        if text.startswith("/*", i):
            e = text.find("*/", i + 2)
            i = len(text) if e < 0 else e + 2
            continue
        if c == '"':
            segs, i = scan_string(text, i)
            cur.append(("str", segs, pdepth))
            continue
        if c == "'":
            m = re.match(r"'(\\.|\\u[0-9a-fA-F]{4}|[^'\\])'", text[i:])
            if m:
                cur.append(("code", "'c'", depth))
                i += m.end()
                continue
        if c in "([{":
            depth += 1
            stack.append(c)
        elif c in ")]}":
            if depth == 0:
                if cur:
                    args.append(cur)
                return args, i
            depth -= 1
            if stack:
                stack.pop()
        elif c == "," and depth == 0:
            args.append(cur)
            cur, i = [], i + 1
            continue
        if not c.isspace():
            cur.append(("code", c, 0 if depth == 0 else pdepth + 1))
        i += 1
    if cur:
        args.append(cur)
    return args, i


def arg_name(arg):
    """Named argument 'name = ...' -> (name, rest) else (None, arg)."""
    k = 0
    name = ""
    while k < len(arg) and arg[k][0] == "code" and arg[k][2] == 0 and re.match(r"\w", arg[k][1]):
        name += arg[k][1]
        k += 1
    if name and k < len(arg) and arg[k] == ("code", "=", 0) and not (
            k + 1 < len(arg) and arg[k + 1] == ("code", "=", 0)):
        return name, arg[k + 1 :]
    return None, arg


TRIM = {"", ".trimIndent()", ".trimMargin()"}


def eval_arg(arg, consts):
    """Candidates for a text argument: list of (segs, const_name or None). [] = dynamic."""
    pieces, cur = [], []
    for t in arg:
        if t == ("code", "+", 0):
            pieces.append(cur)
            cur = []
        else:
            cur.append(t)
    pieces.append(cur)
    concat, literal, used_const = [], False, None
    complex_strings = []
    for p in pieces:
        strs = [t for t in p if t[0] == "str"]
        code = "".join(t[1] for t in p if t[0] == "code")
        if len(strs) == 1 and strs[0][2] == 0 and code in TRIM and p and p[0][0] == "str":
            concat += strs[0][1]
            literal = True
        elif not strs and re.fullmatch(r"[A-Za-z_][\w.]*", code or "-"):
            name = code.split(".")[-1]
            if name in consts:
                concat += consts[name][0]
                literal, used_const = True, name
            else:
                concat.append(WILD)
        else:
            concat.append(WILD)
            complex_strings += strs
    if literal and any(isinstance(s, str) and s.strip() for s in concat):
        return [(concat, used_const)]
    # One expression with strings inside (if/else, when, ?:): each string is a candidate.
    return [(t[1], None) for t in complex_strings
            if t[2] == 0 and any(isinstance(s, str) and s.strip() for s in t[1])]


CALL = re.compile(r"\b(chatNpc|chatNpcNoTurn|chatNpcNoAnim|chatPlayer|chatPlayerNoAnim|chatNpcSpecific"
                  r"|mesbox|objbox|doubleobjbox|choice[2-5])\s*\(")
DEFAULT_TITLES = re.compile(r"^(select an option|choose an option|what would you like to (do|say)\??)\.?$", re.I)
# "// wiki: <page>" marks verbatim text from another Wiki page (an NPC's own transcript):
# exempt like authored lines, but not mislabelled as authored.
AUTHORED = re.compile(r"authored\b|\bwiki:\s", re.I)
PLURAL = re.compile(r"authored\s+(lines|dialogue|replies|messages|text|exchange|options)", re.I)
CONST_STR = re.compile(r"\bval\s+([A-Za-z_]\w*)\s*(?::\s*String)?\s*=\s*(?=\")")


def text_args(fn, args):
    """(kind, arg) pairs of shown text for one call."""
    named, pos = {}, []
    for a in args:
        n, rest = arg_name(a)
        if n:
            named[n] = rest
        else:
            pos.append(rest)
    out = []
    if fn.startswith("choice"):
        n = int(fn[-1])
        labels = [pos[k] for k in range(0, min(2 * n, len(pos)), 2)]
        for k in range(1, n + 1):
            if f"choice{k}" in named:
                labels.append(named[f"choice{k}"])
        out += [("option", a) for a in labels]
        title = named.get("title") or (pos[2 * n] if len(pos) > 2 * n else None)
        if title:
            out.append(("title", title))
        return out
    if "text" in named:
        return [(fn, named["text"])]
    if fn in ("chatNpc", "chatPlayer", "chatNpcNoTurn"):
        idx = 1
    elif fn == "chatNpcSpecific":
        idx = 3
    elif fn in ("objbox", "doubleobjbox"):
        idx = len(pos) - 1
    else:  # mesbox, *NoAnim
        idx = 0
    if 0 <= idx < len(pos):
        out.append((fn, pos[idx]))
    return out


class KtFile:
    def __init__(self, path, rel):
        self.path, self.rel = path, rel
        self.text = open(path, encoding="utf-8").read().replace("\r\n", "\n")
        self.nl = [m.start() for m in re.finditer("\n", self.text)]
        self.spans = scan_file(self.text)
        self.starts = [s[0] for s in self.spans]
        lines = self.text.split("\n")
        self.lines = lines
        # Lines carrying an authored comment, and lines covered by a standalone one.
        self.marked, self.covered = set(), set()
        self.block_cover = 0
        for s, e, kind, payload in self.spans:
            if kind not in ("comment", "block") or payload.startswith("/**"):
                continue
            if not AUTHORED.search(payload):
                continue
            ln = self.line_of(s)
            self.marked.add(ln)
            if lines[ln - 1].strip().startswith(("//", "/*")):  # standalone comment
                indent = len(lines[ln - 1]) - len(lines[ln - 1].lstrip())
                k = ln + 1
                while k <= len(lines) and lines[k - 1].strip().startswith(("//", "/*", "*")):
                    k += 1
                self.covered.add(k)
                if PLURAL.search(payload):
                    while k <= len(lines):
                        t = lines[k - 1]
                        if not t.strip():
                            break
                        if len(t) - len(t.lstrip()) < indent:
                            break
                        self.covered.add(k)
                        self.block_cover += 1
                        k += 1
            elif re.search(r"(->|\{|=|\(|\belse)\s*$", self.text[self.text.rfind("\n", 0, s) + 1 : s]):
                # `state == 0 -> // Authored ...`: the comment ends an unfinished line, so it is
                # about the statement on the next line.
                self.covered.add(ln + 1)

    def line_of(self, idx):
        return bisect.bisect_right(self.nl, idx - 1) + 1

    def in_span(self, idx):
        k = bisect.bisect_right(self.starts, idx) - 1
        return k >= 0 and self.spans[k][0] <= idx < self.spans[k][1]

    def authored(self, start_line, end_line):
        if start_line in self.covered:
            return True
        return any(ln in self.marked for ln in range(start_line, end_line + 1))

    def consts(self):
        out = {}
        for m in CONST_STR.finditer(self.text):
            q = m.end()
            if self.in_span(m.start()):
                continue
            segs, e = scan_string(self.text, q)
            while True:  # "a" + "b" + ... over several lines (ktfmt splits long constants)
                nxt = re.match(r"\s*\+\s*(?=\")", self.text[e : e + 200])
                if not nxt:
                    break
                more, e = scan_string(self.text, e + nxt.end())
                segs = segs + more
            ln = self.line_of(m.start())
            rest = self.text[e : self.text.find("\n", e) if self.text.find("\n", e) >= 0 else len(self.text)]
            if rest.strip() and not rest.strip().startswith(("//", "/*", ".trim")):
                continue  # "a" + b ... : not a plain constant
            out[m.group(1)] = (segs, self.authored(ln, self.line_of(e)), f"{self.rel}:{ln}")
        return out

    def calls(self, consts):
        """(kind, segs, line, authored, const_name) for every checked text argument."""
        out, dynamic = [], 0
        for m in CALL.finditer(self.text):
            if self.in_span(m.start()):
                continue
            pre = self.text[self.text.rfind("\n", 0, m.start()) + 1 : m.start()]
            if re.search(r"\bfun\s+(?:[\w<>,.? ]*\.)?$", pre):
                continue
            args, close = parse_args(self.text, m.end() - 1)
            sl, el = self.line_of(m.start()), self.line_of(close)
            auth = self.authored(sl, el)
            for kind, arg in text_args(m.group(1), args):
                cands = eval_arg(arg, consts)
                if not cands:
                    dynamic += 1
                    continue
                for segs, cname in cands:
                    a = auth or (cname is not None and consts[cname][1])
                    if kind == "title" and DEFAULT_TITLES.match(display(segs).strip()):
                        continue
                    out.append((kind, segs, sl, a, cname))
        return out, dynamic


def display(segs):
    return "".join("${..}" if s is WILD else s for s in segs)


# ---------------------------------------------------------------- dialogue side


def read_dialogue(path):
    """rows: (lineno, depth, kind, speaker, text, authored_flag); titles: Transcript pages."""
    rows, titles, auth_block, trimmed = [], [], False, False
    for lineno, line in enumerate(open(path, encoding="utf-8").read().splitlines(), 1):
        if line.startswith("#"):
            titles += [t.split("#")[0].strip() for t in re.findall(r'"Transcript:([^"]+)"', line)]
            auth_block = bool(re.search(r"\bauthored\b", line, re.I)) and not re.search(
                r"marked \(?authored|marked \"# authored", line, re.I)
            trimmed = trimmed or bool(re.search(r"\btrimmed\b", line, re.I))
            continue
        parts = line.split("\t")
        if len(parts) < 3 or not parts[0].strip().isdigit():
            continue
        kind = parts[1]
        if kind == "section":
            auth_block = False
        speaker, text = (parts[2], parts[3] if len(parts) > 3 else "") if kind == "line" else ("", parts[2])
        auth = auth_block or "(authored)" in line.lower()
        rows.append((lineno, int(parts[0]), kind, speaker, text, auth))
    return rows, list(dict.fromkeys(titles)), trimmed


SHOWN = ("line", "box", "option", "select")
REF_ACTIONS = {"above", "previous", "continues", "continue", "below", "initial", "other", "same as above"}


def row_regex(text):
    """Dialogue text with placeholders -> regex ([a/b] alternation, other [..] / {player} any)."""
    out, i = [], 0
    for m in re.finditer(r"\[([^\[\]]+)\]|\{player\}", text):
        out.append(re.escape(text[i : m.start()]))
        if m.group(1) and "/" in m.group(1):
            alts = [re.escape(typo(a)) for a in m.group(1).split("/")]
            out.append("(?:" + "|".join(alts + [re.escape(m.group(0))]) + ")")
        else:
            out.append(".+")
        i = m.end()
    out.append(re.escape(text[i:]))
    return re.compile("".join(out), re.S)


class DialogueIndex:
    def __init__(self, texts):
        self.texts = list(dict.fromkeys(t for t in texts if t))
        self.set = set(self.texts)
        self.joined = "\n".join(self.texts)
        # Rows that are mostly placeholder ("[Directions].", "[Option]") would accept anything:
        # only rows with 8+ letters/digits outside their placeholders take part.
        self.placeholder = [row_regex(t) for t in self.texts if ("[" in t or "{player}" in t)
                            and len(re.sub(r"[^A-Za-z0-9]", "", re.sub(r"\[[^\[\]]*\]|\{player\}", "", t))) >= 8]
        self.low = [t.lower() for t in self.texts]

    def match(self, s):
        """s: normalised code string (SENT for templates)."""
        if SENT not in s:
            if s in self.set:
                return True
            # Part of a longer row (a Wiki line split over two calls): not for one-word labels
            # ("A", "Stop") that occur inside any sentence.
            if (len(s) >= 12 or " " in s) and bounded_find(self.joined, s):
                return True
        else:
            pat = "".join(".+" if c == SENT else re.escape(c) for c in re.split(f"({SENT})", s) if c)
            pat = re.sub(r"(?:\\ )?\.\+(?:\\ )?(\.\+)+", ".+", pat)
            rx = re.compile(r"(?:^|(?<=\W))" + pat + r"(?=\W|$)", re.M)
            if rx.search(self.joined):
                return True
        probe = s.replace(SENT, "⁣")
        return any(r.fullmatch(probe) for r in self.placeholder)

    def closest(self, s):
        probe = s.replace(SENT, "").lower()
        if not self.texts:
            return ""
        best = difflib.get_close_matches(probe, self.low, n=1, cutoff=0.55)
        if not best:
            return ""
        return self.texts[self.low.index(best[0])]


def bounded_find(hay, needle):
    start = 0
    while True:
        k = hay.find(needle, start)
        if k < 0:
            return False
        before = hay[k - 1] if k > 0 else "\n"
        after = hay[k + len(needle)] if k + len(needle) < len(hay) else "\n"
        ok_b = not (before.isalnum() and needle[:1].isalnum())
        ok_a = not (after.isalnum() and needle[-1:].isalnum())
        if ok_b and ok_a:
            return True
        start = k + 1


# ---------------------------------------------------------------- packages


def packages(kt_root):
    out = []
    for dirpath, _, files in os.walk(kt_root):
        rel = os.path.relpath(dirpath, kt_root).replace("\\", "/")
        if rel == "." or rel.split("/")[0] == "framework":
            continue
        kts = sorted(f for f in files if f.endswith(".kt"))
        if kts:
            out.append((rel, [os.path.join(dirpath, f) for f in kts]))
    return sorted(out)


def package_quest_names(files, qc):
    """{package rel: quest name} from the shared discovery (questdefs.py via quest_check: plain, typed
    and QuestSpecs-loaded QuestDefs; the old QUESTDEF regex missed the last two, so `--quest <name>`
    found none of them). The first file declaring one wins. A QuestDef questdefs cannot read
    (non-literal name) leaves the package unnamed here; quest_check fails on it."""
    out = {}
    for rel, kfs in files.items():
        for kf in kfs:
            try:
                defs, _ = qc.questdefs.quest_defs(kf.text, qc.SPECS)
            except (ValueError, OSError):
                defs = []
            if defs:
                out.setdefault(rel, defs[0]["name"])
    return out


def check_code(root, clean, qc, owners, only, findings, stats):
    kt_root = os.path.join(root, *"content/quests/src/main/kotlin/org/rsmod/content/quests".split("/"))
    res_root = os.path.join(root, *"content/quests/src/main/resources/org/rsmod/content/quests".split("/"))
    pkgs = packages(kt_root)
    files = {rel: [KtFile(p, f"{rel}/{os.path.basename(p)}") for p in paths] for rel, paths in pkgs}
    class_pkg = {}
    for rel, kfs in files.items():
        for kf in kfs:
            for m in re.finditer(r"^(?:[a-z]+\s+)*(?:class|object)\s+([A-Z]\w*)", kf.text, re.M):
                class_pkg.setdefault(m.group(1), rel)
    quest_name = package_quest_names(files, qc)
    for rel, kfs in files.items():
        if only and only not in (rel, rel.split("/")[-1]) and only.lower() != quest_name.get(rel, "").lower():
            continue
        anchors = {rel}
        for kf in kfs:
            for m in re.finditer(r"QuestDialogue\.load\(\s*([A-Z]\w*)::class", kf.text):
                if m.group(1) in class_pkg:
                    anchors.add(class_pkg[m.group(1)])
        name = quest_name.get(rel) or next((quest_name[a] for a in sorted(anchors) if a in quest_name), rel)
        owner = owners.get(name.lower(), "unassigned")
        texts = []
        for a in sorted(anchors):
            d = os.path.join(res_root, *a.split("/"))
            if not os.path.isdir(d):
                continue
            for f in sorted(os.listdir(d)):
                if f.endswith(".dialogue"):
                    rows, _, _ = read_dialogue(os.path.join(d, f))
                    texts += [typo(r[4]) for r in rows if r[2] in SHOWN]
        index = DialogueIndex(texts)
        consts = {}
        for kf in kfs:
            consts.update(kf.consts())
        st = stats[(owner, name)]
        for kf in kfs:
            calls, dyn = kf.calls(consts)
            st["dynamic"] += dyn
            st["block_cover"] += kf.block_cover
            for kind, segs, line, auth, cname in calls:
                st["checked"] += 1
                if auth:
                    st["authored"] += 1
                    continue
                norm = typo(clean("".join(SENT if s is WILD else s for s in segs)))
                if not norm.replace(SENT, "").strip(" .!?,"):
                    st["dynamic"] += 1
                    continue
                if index.match(norm):
                    st["ok"] += 1
                    continue
                loc = f"{kf.rel}:{line}" + (f" (val {cname} {consts[cname][2]})" if cname else "")
                findings.append(("ERROR", owner, name, loc, kind if index.texts else kind + " (no .dialogue)",
                                 index.closest(norm), display(segs)))
    return quest_name


# ---------------------------------------------------------------- wiki side


def cache_index(cache):
    idx = {}
    if not os.path.isdir(cache):
        return idx
    for f in os.listdir(cache):
        m = re.match(r"Transcript_(.*)\.(md|wiki)$", f)
        if not m:
            continue
        key = re.sub(r"[^a-z0-9]", "", m.group(1).lower())
        p = os.path.join(cache, f)
        if key not in idx or os.path.getmtime(p) > os.path.getmtime(idx[key]):
            idx[key] = p
    return idx


def tkey(title):
    return re.sub(r"[^a-z0-9]", "", title.lower())


def fetch(title, cache):
    url = "https://oldschool.runescape.wiki/api.php?" + urllib.parse.urlencode(
        {"action": "parse", "page": "Transcript:" + title, "prop": "wikitext", "format": "json", "redirects": 1})
    req = urllib.request.Request(url, headers={"User-Agent": "wiki-cache-bot/1.0"})
    data = json.load(urllib.request.urlopen(req, timeout=60))
    if "parse" not in data:
        return None
    path = os.path.join(cache, "Transcript_" + re.sub(r"[^\w%-]", "_", title.replace(" ", "_")) + ".wiki")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(data["parse"]["wikitext"]["*"])
    time.sleep(1)
    return path


def sections(rows):
    """[(title, [(kind, speaker, text, depth, lineno, authored)], lineno)] in file order."""
    out, cur = [], None
    for r in rows:
        lineno, depth, kind, speaker, text, auth = r
        if kind == "section":
            cur = (text, [], lineno)
            out.append(cur)
            continue
        if cur is None:
            cur = ("(top)", [], 0)
            out.append(cur)
        cur[1].append((kind, typo(speaker), typo(text), depth, lineno, auth))
    return out


def pair_sections(wiki, mine):
    """(key, wiki_rows | None, my_rows | None, my_lineno). Sections pair by title; repeated
    titles ("Talking to X" five times) pair by content similarity, not by position, so one
    added or dropped repeat doesn't shift every later one."""
    by_w, by_m = defaultdict(list), defaultdict(list)
    for s in wiki:
        by_w[s[0]].append(s)
    for s in mine:
        by_m[s[0]].append(s)
    out = []
    for title in list(dict.fromkeys([s[0] for s in wiki] + [s[0] for s in mine])):
        ws, ms = by_w.get(title, []), by_m.get(title, [])
        if len(ws) <= 1 and len(ms) <= 1:
            out.append((title, ws[0][1] if ws else None, ms[0][1] if ms else None, ms[0][2] if ms else 0))
            continue
        cand = []
        for i, w in enumerate(ws):
            for j, m in enumerate(ms):
                r = difflib.SequenceMatcher(None, [x[:3] for x in w[1]], [x[:3] for x in m[1]],
                                            autojunk=False).ratio()
                cand.append((r, i, j))
        used_w, used_m, pairs = set(), set(), {}
        for r, i, j in sorted(cand, key=lambda c: (-c[0], c[1], c[2])):
            if i in used_w or j in used_m or r < 0.2:
                continue
            used_w.add(i)
            used_m.add(j)
            pairs[i] = j
        for i, w in enumerate(ws):
            key = title if len(ws) == 1 else f"{title} ({i + 1})"
            j = pairs.get(i)
            out.append((key, w[1], ms[j][1] if j is not None else None, ms[j][2] if j is not None else 0))
        for j, m in enumerate(ms):
            if j not in used_m:
                out.append((f"{title} (extra {j + 1})", None, m[1], m[2]))
    return out


def mes_texts(ns, wikitext):
    """Texts the converter takes from {{mes|..}} (newer converter versions emit those as boxes;
    files converted before that lack them)."""
    out = set()
    for raw in wikitext.splitlines():
        m = re.match(r"^\*+\s*(.*)$", re.sub(r"<!--.*?-->", "", raw))
        if not m:
            continue
        body = m.group(1).strip()
        for name in ("mes", "Mes"):
            arg = ns["template_arg"](body, name)
            if arg is not None:
                out.add(typo(arg))
    return out


def check_wiki(root, convert, quest_name, owners, only, cache, fetch_missing, findings, stats, ignored):
    res_root = os.path.join(root, *"content/quests/src/main/resources/org/rsmod/content/quests".split("/"))
    idx = cache_index(cache)
    if not idx and not fetch_missing:
        findings.append(("WARN", "unassigned", "(all)", cache, "wiki-cache-missing", "",
                         "no Wiki cache; check 2 skipped"))
        return
    for dirpath, _, fs in os.walk(res_root):
        rel = os.path.relpath(dirpath, res_root).replace("\\", "/")
        for f in sorted(fs):
            if not f.endswith(".dialogue"):
                continue
            name = quest_name.get(rel, rel)
            if only and only not in (rel, rel.split("/")[-1]) and only.lower() != name.lower():
                continue
            owner = owners.get(name.lower(), "unassigned")
            path = os.path.join(dirpath, f)
            rows, titles, trimmed = read_dialogue(path)
            loc = f"{rel}/{f}"
            if not titles:
                findings.append(("WARN", owner, name, loc, "wiki-no-title", "",
                                 "header names no \"Transcript:<Page>\""))
                continue
            wiki_rows, mes = [], set()
            for t in titles:
                p = idx.get(tkey(t))
                if p is None and fetch_missing:
                    try:
                        p = fetch(t, cache)
                    except Exception as e:  # network trouble: report as missing
                        print(f"# fetch {t}: {e}", file=sys.stderr)
                    if p:
                        idx[tkey(t)] = p
                if p is None:
                    findings.append(("WARN", owner, name, loc, "wiki-cache-missing", f"Transcript:{t}", ""))
                    continue
                wt = open(p, encoding="utf-8").read().replace("\r\n", "\n")
                if re.match(r"\s*#REDIRECT", wt, re.I):
                    findings.append(("WARN", owner, name, loc, "wiki-cache-redirect", f"Transcript:{t}",
                                     os.path.basename(p)))
                    continue
                mes |= mes_texts(convert.ns, wt)
                for r in convert(wt):
                    wiki_rows.append((0, int(r[0]), r[1], r[2] if r[1] == "line" else "",
                                      (r[3] if len(r) > 3 else "") if r[1] == "line" else r[2], False))
            if not wiki_rows:
                continue
            stats[(owner, name)]["wiki_files"] += 1
            diff_rows(owner, name, loc, sections(wiki_rows), sections(rows), trimmed, mes, findings, ignored)


def diff_rows(owner, name, loc, wiki, mine, trimmed, mes, findings, ignored):
    for key, wrows, mrows, mline in pair_sections(wiki, mine):
        if mrows is None:
            if trimmed:
                ignored["sections missing from a 'Trimmed' file"] += 1
                continue
            findings.append(("WARN", owner, name, f"{loc} [{key}]", "wiki-section-missing",
                             f"{len(wrows)} rows: " + " / ".join(fmt(r[:3]) for r in wrows[:2])[:200], ""))
            continue
        if wrows is None:
            real = [r for r in mrows if not r[5]]
            if not real:
                ignored["authored rows"] += len(mrows)
                continue
            findings.append(("WARN", owner, name, f"{loc}:{mline} [{key}]", "wiki-section-extra", "",
                             f"{len(real)} rows: " + " / ".join(fmt(r[:3]) for r in real[:2])[:200]))
            continue
        # Rows compare on (kind, shown text). The speaker label is not shown (the chat head's name
        # comes from the npc), and files rename Wiki speakers for the runner's speakers map
        # ("'Transmute' The Alchemist" -> "Transmute").
        a = [(r[0], r[2]) for r in wrows]
        b = [(r[0], r[2]) for r in mrows]
        if [x[:3] for x in wrows] != [x[:3] for x in mrows] and a == b:
            ignored["sections differing only in speaker labels"] += 1
            continue
        if a == b:
            if [r[3] for r in wrows] != [r[3] for r in mrows]:
                ignored["sections differing only in depth"] += 1
            continue
        if Counter(a) == Counter(b):
            ignored["sections with the same rows in another order"] += 1
            continue
        sm = difflib.SequenceMatcher(None, a, b, autojunk=False)
        missing, extra, changed = [], [], []
        for op, i1, i2, j1, j2 in sm.get_opcodes():
            if op == "equal":
                continue
            ws, ms = list(range(i1, i2)), list(range(j1, j2))
            # A Wiki "{{tact|above}}" (or previous / continues / initial ...) the file replaced by
            # a copy of the rows it points at: one finding for the block, not one per copied row.
            if ws and ms and all(a[wi][0] == "action" and a[wi][1].lower() in REF_ACTIONS for wi in ws)                     and any(b[mi][0] != "action" for mi in ms):
                if all(mrows[mi][5] for mi in ms):
                    ignored["authored rows"] += len(ms)
                    continue
                findings.append(("WARN", owner, name, f"{loc}:{mrows[ms[0]][4]} [{key}]", "wiki-expanded-action",
                                 " / ".join(f"action {a[wi][1]}" for wi in ws),
                                 f"{len(ms)} rows: " + " / ".join(fmt(mrows[mi][:3]) for mi in ms[:2])[:200]))
                continue
            if op == "replace":
                for wi, mi in zip(ws, ms):
                    same_kind = a[wi][0] == b[mi][0]
                    close = difflib.SequenceMatcher(None, a[wi][1], b[mi][1]).ratio() >= 0.5
                    if same_kind and (close or a[wi][0] == "option"):
                        changed.append((wi, mi))
                    else:
                        missing.append(wi)
                        extra.append(mi)
                missing += ws[len(ms):]
                extra += ms[len(ws):]
            else:
                missing += ws
                extra += ms
        # A row deleted here and inserted there is a move: converter ordering noise.
        moved = Counter(b[mi] for mi in extra) & Counter(a[wi] for wi in missing)
        ignored["rows moved within a section"] += sum(moved.values())
        left = Counter(moved)
        for wi in missing:
            if left[a[wi]]:
                left[a[wi]] -= 1
                continue
            kind = "wiki-missing-" + a[wi][0]
            if a[wi][0] == "box" and a[wi][1] in mes:
                kind = "wiki-missing-mes"  # stale: converted before {{mes}} became a box
            findings.append(("WARN", owner, name, f"{loc} [{key}]", kind, fmt(wrows[wi][:3]), ""))
        left = Counter(moved)
        for mi in extra:
            if left[b[mi]]:
                left[b[mi]] -= 1
                continue
            if mrows[mi][5]:
                ignored["authored rows"] += 1
                continue
            findings.append(("WARN", owner, name, f"{loc}:{mrows[mi][4]} [{key}]", f"wiki-extra-{b[mi][0]}",
                             "", fmt(mrows[mi][:3])))
        for wi, mi in changed:
            if mrows[mi][5]:
                ignored["authored rows"] += 1
                continue
            findings.append(("WARN", owner, name, f"{loc}:{mrows[mi][4]} [{key}]", f"wiki-changed-{a[wi][0]}",
                             fmt(wrows[wi][:3]), fmt(mrows[mi][:3])))


def fmt(r):
    kind, speaker, text = r
    return f"{speaker}: {text}" if kind == "line" else text


# ---------------------------------------------------------------- output


def tsv_cell(s):
    return str(s).replace("\t", " ").replace("\n", " ")


def write_report(path, findings, stats, ignored, elapsed, args):
    by_owner = defaultdict(Counter)
    by_quest = defaultdict(list)
    for f in findings:
        by_owner[f[1]][f[0]] += 1
        by_quest[(f[1], f[2])].append(f)
    out = ["# Transcript diff report", "",
           f"Generated by `tools/quest-check/transcript_diff.py`{' --wiki' if args.wiki else ''} "
           f"in {elapsed:.1f}s. Check 1 (code vs .dialogue) findings are ERROR; check 2 (.dialogue vs "
           "cached Wiki transcript) findings are WARN.", "", "## Per owner", "",
           "| owner | ERROR | WARN |", "|---|---:|---:|"]
    for owner in sorted(by_owner):
        out.append(f"| {owner} | {by_owner[owner]['ERROR']} | {by_owner[owner]['WARN']} |")
    tot = Counter(f[0] for f in findings)
    out += [f"| **total** | **{tot['ERROR']}** | **{tot['WARN']}** |", ""]
    cs = Counter()
    for st in stats.values():
        cs.update(st)
    out += ["## Check 1 coverage", "",
            f"- text arguments checked: {cs['checked']} (matched {cs['ok']}, exempt `// authored` {cs['authored']}, "
            f"lines covered by plural \"Authored lines\" blocks: {cs['block_cover']})",
            f"- dynamic (non-literal) text arguments not checked: {cs['dynamic']}", ""]
    if ignored:
        out += ["## Check 2 noise ignored", ""] + [f"- {k}: {v}" for k, v in sorted(ignored.items())] + [""]
    out += ["## Per quest", "", "| owner | quest | ERROR | WARN | kinds |", "|---|---|---:|---:|---|"]
    for (owner, quest), fs in sorted(by_quest.items(), key=lambda kv: (kv[0][0], -len(kv[1]), kv[0][1])):
        c = Counter(f[0] for f in fs)
        kinds = ", ".join(f"{k} {v}" for k, v in Counter(f[4] for f in fs).most_common(4))
        out.append(f"| {owner} | {quest} | {c['ERROR']} | {c['WARN']} | {kinds} |")
    out += ["", "## Examples (first 10 per quest)", ""]
    for (owner, quest), fs in sorted(by_quest.items()):
        out += [f"### {quest} ({owner}): {len(fs)}", "", "| level | location | kind | expected | got |",
                "|---|---|---|---|---|"]
        for f in sorted(fs, key=lambda f: f[0] != "ERROR")[:10]:
            cells = [tsv_cell(x).replace("|", "\\|")[:160] for x in (f[0], f[3], f[4], f[5], f[6])]
            out.append("| " + " | ".join(cells) + " |")
        out.append("")
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write("\n".join(out))


def main():
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:
        pass
    ap = argparse.ArgumentParser(description="Quest text vs OSRS Wiki transcripts.")
    ap.add_argument("root", nargs="?", default=os.path.join(HERE, "..", ".."))
    ap.add_argument("--wiki", action="store_true", help="also diff .dialogue files against cached transcripts")
    ap.add_argument("--cache", default=os.path.expanduser("~/code/wiki-cache"))
    ap.add_argument("--fetch-missing", action="store_true", help="download missing transcripts into --cache")
    ap.add_argument("--quest", help="only this package (e.g. cooksassistant) or quest name")
    ap.add_argument("--out", help="write the TSV here instead of stdout")
    ap.add_argument("--report", help="write a Markdown report here")
    ap.add_argument("--baseline", help="known ERRORs (TSV): only new ones fail; fixed ones must be removed")
    ap.add_argument("--write-baseline", action="store_true", help="rewrite --baseline from the current ERRORs")
    args = ap.parse_args()
    root = os.path.abspath(args.root)
    t0 = time.time()
    clean, convert = load_converter(root)
    qc = load_quest_check(root)
    owners = {r[0].strip().lower(): r[1].strip()
              for r in qc.load_tsv(os.path.join(root, "tools", "quest-check", "quest_owners.tsv"), 2)}
    findings, stats, ignored = [], defaultdict(Counter), Counter()
    quest_name = check_code(root, clean, qc, owners, args.quest, findings, stats)
    if args.wiki:
        check_wiki(root, convert, quest_name, owners, args.quest, args.cache, args.fetch_missing, findings, stats, ignored)
    elapsed = time.time() - t0

    findings.sort(key=lambda f: (f[0] != "ERROR", f[1], f[2], f[3]))
    header = "level\towner\tquest\tlocation\tkind\texpected\tgot"
    body = "\n".join("\t".join(tsv_cell(x) for x in f) for f in findings)
    by_owner = defaultdict(Counter)
    for f in findings:
        by_owner[f[1]][f[0]] += 1
    summary = [f"# {o}: {c['ERROR']} errors, {c['WARN']} warns" for o, c in sorted(by_owner.items())]
    if ignored:
        summary.append("# check 2 ignored: " + ", ".join(f"{k} {v}" for k, v in sorted(ignored.items())))
    errors = sum(1 for f in findings if f[0] == "ERROR")
    warns = sum(1 for f in findings if f[0] == "WARN")
    if args.out:
        with open(args.out, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(header + "\n" + body + ("\n" if body else ""))
        print("\n".join(summary))
    else:
        print("\n".join(summary))
        print(header)
        if body:
            print(body)
    if args.report:
        write_report(args.report, findings, stats, ignored, elapsed, args)
    print(f"transcript-diff: {errors} errors, {warns} warns ({elapsed:.1f}s)")
    if args.baseline:
        return check_baseline(args.baseline, findings, args.write_baseline)
    return 1 if errors else 0


BASELINE_HEADER = (
    "# transcript_diff.py known ERRORs (owner, quest, file, kind, text). CI fails on any ERROR not\n"
    "# listed here and on any listed one that no longer occurs (remove it: the file only shrinks).\n"
    "# Regenerate after fixing: python -I tools/quest-check/transcript_diff.py --baseline <this> --write-baseline\n"
)


def baseline_key(f):
    """Stable across line moves: no line numbers, the code text itself."""
    loc = f[3].split(":")[0]
    return "\t".join(tsv_cell(x) for x in (f[1], f[2], loc, f[4], f[6]))


def check_baseline(path, findings, write):
    current = Counter(baseline_key(f) for f in findings if f[0] == "ERROR")
    if write:
        with open(path, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(BASELINE_HEADER)
            for key in sorted(current.elements()):
                fh.write(key + "\n")
        print(f"baseline: wrote {sum(current.values())} entries to {path}")
        return 0
    known = Counter()
    if os.path.exists(path):
        with open(path, encoding="utf-8") as fh:
            for line in fh:
                line = line.rstrip("\n")
                if line and not line.startswith("#"):
                    known[line] += 1
    new = current - known
    fixed = known - current
    for key in sorted(new.elements()):
        print("NEW ERROR\t" + key)
    for key in sorted(fixed.elements()):
        print("FIXED (remove from baseline)\t" + key)
    print(f"baseline: {sum(known.values())} known, {sum(new.values())} new, {sum(fixed.values())} fixed")
    return 1 if new or fixed else 0


if __name__ == "__main__":
    sys.exit(main())
