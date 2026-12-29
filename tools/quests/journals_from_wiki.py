"""OSRS Wiki quest journal transcripts -> quest journal resources (one file per quest).

Usage: python -I tools/quests/journals_from_wiki.py [--offline] [--only=<dbrow>,...] [--variants=<dbrow>,...]

--only: regenerate just those rows. --variants: for those rows, each "===If the player ...==="
variant of a snapshot becomes its own step ("<snapshot> / <variant>"), for quests whose snapshots
are only variants (Shield of Arrav's two gangs); the quest then picks the step with
JournalStages. Without it the variants are dropped, which leaves such snapshots empty.

For every quest in content/quests/.../framework/quest_ids.txt that has a Wiki journal transcript
("Transcript:<Quest>/Journal"), fetch it (cached in ~/code/wiki-cache/journals/<Quest>.wiki;
--offline uses only the cache), and write
content/quests/src/main/resources/org/rsmod/content/quests/framework/journals/<dbrow>.journal.

The Wiki writes a journal as snapshots: one section per milestone ("After starting the quest",
"After handing the talisman to Sedridor", ...), each listing every line shown at that point, with
the finished ones struck through (<s>). Those become `step` blocks in order; the server shows the
last step whose stage the player has reached (QuestJournal). A step's stage is written as `-`
(spread evenly over the quest's states at runtime); set a number to pin it.

File format (tab separated):
  before  <text>          a line of the not-started page (start text, difficulty, ...)
  req     <text>          a requirement line (the server strikes it through when met)
  step    <n> <stage|->   <section title>   starts snapshot n
  line    <text>          a line of the current snapshot
  done    <text>          the quest-complete page

Text keeps the journal's colours as <col=rrggbb> and struck-through text as <str>.
Also writes journals/_missing.txt: quests in quest_ids.txt without a Wiki journal.
"""
import json
import os
import re
import sys
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
RES = os.path.join(ROOT, "content/quests/src/main/resources/org/rsmod/content/quests/framework")
OUT = os.path.join(RES, "journals")
CACHE = os.path.join(os.path.expanduser("~"), "code", "wiki-cache", "journals")
API = "https://oldschool.runescape.wiki/api.php"
UA = {"User-Agent": "local-dev-tool/1.0 (personal offline project)"}
OFFLINE = "--offline" in sys.argv


def fetch(page):
    safe = re.sub(r'[\\/:*?"<>|]', "_", page)
    path = os.path.join(CACHE, safe + ".wiki")
    if os.path.exists(path):
        return open(path, encoding="utf-8").read() or None
    if OFFLINE:
        return None
    url = API + "?" + urllib.parse.urlencode(
        {"action": "parse", "page": page, "prop": "wikitext", "format": "json", "redirects": 1})
    try:
        data = json.load(urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60))
        text = data["parse"]["wikitext"]["*"]
    except Exception:
        text = ""
    os.makedirs(CACHE, exist_ok=True)
    open(path, "w", encoding="utf-8").write(text)
    return text or None


def _floor(m):
    """{{FloorNumber|uk=N}} as the Wiki shows it (UK numbering): "ground floor", "1st floor"... The same as
    transcript_to_dialogue.py's, so a journal and a chat name a floor alike (Module:FloorNumber; rsmod-backlog#82)."""
    n = int(m.group(1))
    if n == 0:
        return "ground floor"
    suffix = "th" if 10 <= n % 100 <= 20 else {1: "st", 2: "nd", 3: "rd"}.get(n % 10, "th")
    return f"{n}{suffix} floor"


def colour(s):
    # {{Colour|#000080|text}} -> <col=000080>text</col>, innermost first.
    pat = re.compile(r"\{\{(?:Colour|Color)\|#?([0-9A-Fa-f]{6})\|([^{}]*)\}\}")
    while True:
        s2 = pat.sub(lambda m: f"<col={m.group(1).lower()}>{m.group(2)}</col>", s)
        if s2 == s:
            return s
        s = s2


def clean(s):
    # Editor notes ({{sic|...}}) inside a {{Colour}} stopped it converting, so the whole coloured
    # line was then dropped as an unknown template (Shield of Arrav's crossbow snapshot).
    s = re.sub(r"\{\{sic(\|[^{}]*)?\}\}", "", s, flags=re.IGNORECASE)
    # Before the generic template rule, which kept "uk=1" (886 journal lines, rsmod-backlog#82).
    s = re.sub(r"\{\{FloorNumber\|[^{}]*?uk=(\d+)[^{}]*\}\}", _floor, s, flags=re.IGNORECASE)
    s = colour(s)
    s = re.sub(r"\[\[(?:[^|\]]*\|)?([^\]]*)\]\]", r"\1", s)
    s = re.sub(r"\{\{[^{}|]*\|([^{}]*)\}\}", r"\1", s)
    s = re.sub(r"\{\{[^{}]*\}\}", "", s)
    s = re.sub(r"<s>", "<str>", s)
    s = re.sub(r"</s>", "</str>", s)
    s = re.sub(r"<br\s*/?>", " ", s)
    s = re.sub(r"'''?", "", s)
    s = s.replace("[player name]", "{player}").replace("[Player name]", "{player}")
    s = re.sub(r"<(?!/?col|/?str)[^>]+>", "", s)
    return re.sub(r"\s+", " ", s).replace("\t", " ").strip()


def plain(s):
    return re.sub(r"<[^>]+>", "", s).strip()


def opt(name):
    for a in sys.argv[1:]:
        if a.startswith(f"--{name}="):
            return set(x for x in a.split("=", 1)[1].split(",") if x)
    return None


ONLY = opt("only")
VARIANTS = opt("variants") or set()


def parse(text, variants=False):
    """-> (before lines [(kind, text)], steps [(title, [lines])], done lines)."""
    sections = []
    title, body, skip = None, [], False
    main_title = None
    in_poem = False
    for raw in text.splitlines():
        line = raw.rstrip()
        h = re.match(r"^(=+)\s*(.*?)\s*=+$", line)
        if h:
            if len(h.group(1)) <= 2:
                if title is not None:
                    sections.append((title, body))
                title, body, skip = h.group(2), [], False
                main_title = title
            elif variants and main_title is not None:
                # A heading with nothing under it (a "==" snapshot or "===" group holding only
                # deeper variants) is not a step.
                if title is not None and any(x.strip() for x in body):
                    sections.append((title, body))
                title, body, skip = f"{main_title} / {h.group(2)}", [], False
            else:
                # "===If the player ...===" variants of a snapshot: keep the main one only.
                skip = True
            continue
        if title is None or skip:
            continue
        # <poem> transcripts (Regicide): one plain line per journal line instead of "*" bullets;
        # ":If ..." notes and <!-- --> comments are not journal text.
        if line.strip() in ("<poem>", "</poem>"):
            in_poem = line.strip() == "<poem>"
            continue
        if in_poem:
            s = line.strip()
            if s.startswith(":") or s.startswith("<!--"):
                continue
            line = "* " + s if s else ""
        body.append(line)
    if title is not None:
        sections.append((title, body))

    before, steps, done = [], [], []
    for title, body in sections:
        low = title.split(" / ")[0].lower()
        if "missing" in low:
            continue
        kind = "before" if (("before" in low and "start" in low) or low == "pre-quest") else (
            "done" if "complet" in low and "after" in low else "step")
        lines, in_reqs = [], False
        for raw in body:
            if raw.strip() == "----" or raw.strip() == "":
                if lines and lines[-1] != "":
                    lines.append("")
                continue
            m = re.match(r"^(\*+)\s*(.*)$", raw)
            if not m:
                continue
            depth, content = len(m.group(1)), m.group(2).strip()
            if content.startswith("''") and depth > 1:
                continue  # "(After collecting the milk)" variants and "If the player has ..." notes
            text_ = clean(content)
            if not text_ or plain(text_) in ("Show on Map",):
                continue
            if kind == "before":
                p = plain(text_)
                if depth == 1:
                    in_reqs = p.rstrip(":") in ("Requirements", "Recommendations")
                    lines.append(("before", text_))
                elif in_reqs and p.lower() != "none":
                    lines.append(("req", p))
                else:
                    lines.append(("before", text_))
            else:
                lines.append(text_)
        if variants and kind != "before":
            # "(Only appears if the player spoke to X as well):" and "(Alternative to above ...)"
            # notes start the other gang's lines: a single-gang variant stops there.
            cut = next((i for i, t in enumerate(lines)
                        if re.match(r"^\((Only appears|Alternative)", plain(t))), None)
            if cut is not None:
                lines = lines[:cut]
        while lines and lines[-1] == "":
            lines.pop()
        if kind == "before":
            before = [x if x != "" else ("before", "") for x in lines]
        elif kind == "done":
            done = lines
            if " / " in title:
                # A completion variant (--variants): also a step, for JournalStages.registerDone.
                steps.append((title, lines))
        else:
            steps.append((title, lines))
    return before, steps, done


def journal_pages():
    """Every "Transcript:*/Journal" page (one allpages listing), cached as _pages.txt."""
    path = os.path.join(CACHE, "_pages.txt")
    if os.path.exists(path) and (OFFLINE or "--refresh" not in sys.argv):
        return set(open(path, encoding="utf-8").read().splitlines())
    pages, cont = [], None
    while True:
        q = {"action": "query", "list": "allpages", "apnamespace": "120", "aplimit": 500, "format": "json"}
        if cont:
            q["apcontinue"] = cont
        r = json.load(urllib.request.urlopen(urllib.request.Request(API + "?" + urllib.parse.urlencode(q), headers=UA)))
        pages += [p["title"] for p in r["query"]["allpages"] if p["title"].endswith("/Journal")]
        cont = r.get("continue", {}).get("apcontinue")
        if not cont:
            break
    os.makedirs(CACHE, exist_ok=True)
    open(path, "w", encoding="utf-8", newline="\n").write("\n".join(pages))
    return set(pages)


def wiki_links_red(s):
    """Quick-guide text -> journal text: links become dark red names, the rest dark blue."""
    s = re.sub(r"\{\{(?:Chat option|Chat options|Dialogue)\|[^{}]*\}\}", "", s)
    s = re.sub(r"\{\{(?:Fairycode|fairycode)\|([^{}|]*)\}\}", lambda m: m.group(1).upper(), s)
    s = re.sub(r"\{\{SCP\|([^{}|]*)\|([^{}|]*)[^{}]*\}\}", r"\2 \1", s)
    s = re.sub(r"\{\{(?:Coins|GEP|Boostable|Questreqstart|sic|!)[^{}]*\}\}", "", s)
    s = re.sub(r"\[\[(?:[^|\]]*\|)?([^\]]*)\]\]", r"<col=800000>\1</col>", s)
    s = re.sub(r"\{\{[^{}|]*\|([^{}]*)\}\}", r"\1", s)
    s = re.sub(r"\{\{[^{}]*\}\}", "", s)
    s = re.sub(r"'''?", "", s)
    s = re.sub(r"<br\s*/?>", " ", s)
    s = re.sub(r"<(?!/?col)[^>]+>", "", s)
    s = re.sub(r"\s+", " ", s).replace("\t", " ").strip()
    return f"<col=000080>{s}</col>" if s else ""


def details(main_text):
    """The quest page's {{Quest details}}: start, difficulty, length, requirement lines."""
    m = re.search(r"\{\{Quest details(.*?)\n\}\}", main_text or "", re.S)
    if not m:
        return None
    fields, key = {}, None
    for line in m.group(1).splitlines():
        f = re.match(r"^\|\s*(\w+)\s*=\s*(.*)$", line)
        if f:
            key = f.group(1)
            fields[key] = f.group(2)
        elif key:
            fields[key] += "\n" + line
    reqs = []
    for line in fields.get("requirements", "").splitlines():
        line = line.strip().lstrip("*").strip()
        scp = re.search(r"\{\{SCP\|([^{}|]+)\|(\d+)", line)
        quest = re.match(r"^(?:Partial )?[Cc]ompletion of \[\[(?:[^|\]]*\|)?([^\]]*)\]\]", line)
        if scp:
            skill, level = scp.group(1).strip(), scp.group(2)
            reqs.append(f"{level} Quest Points" if skill.lower() == "quest" else f"Level {level} {skill}")
        elif quest:
            reqs.append(quest.group(1))
    return fields.get("start", ""), fields.get("difficulty", ""), fields.get("length", ""), reqs


def checklist_steps(text):
    """Top-level bullets of every {{Checklist|...}} (in order), minus the closing congratulations."""
    steps = []
    blocks, text = [], text or ""
    start = text.find("{{Checklist|")
    while start >= 0:
        depth, i = 0, start
        while i < len(text):
            if text.startswith("{{", i):
                depth += 1
                i += 2
            elif text.startswith("}}", i):
                depth -= 1
                i += 2
                if depth == 0:
                    break
            else:
                i += 1
        blocks.append(text[start + len("{{Checklist|"):i - 2])
        start = text.find("{{Checklist|", i)
    for block in blocks:
        for line in block.splitlines():
            m = re.match(r"^\*(?!\*)\s*(.*)$", line.strip())
            if not m:
                continue
            body = m.group(1).strip()
            if "ongratulations" in body:
                continue
            t = wiki_links_red(body)
            if t:
                steps.append(t)
    return steps


def from_quick_guide(name):
    """(before, steps, done) from "<Quest>/Quick guide" (or the quest page's walkthrough)."""
    main_text = fetch(name)
    guide = fetch(f"{name}/Quick guide") or main_text
    steps = checklist_steps(guide)
    if not steps:
        return None
    info = details(main_text)
    before = []
    if info:
        start, difficulty, length, reqs = info
        if start:
            before.append(("before", wiki_links_red(start.strip())))
            before.append(("before", ""))
        if difficulty:
            before += [("before", "<col=000080>Difficulty:</col>"), ("before", f"<col=800000>{clean(difficulty)}</col>")]
        if length:
            before += [("before", "<col=000080>Length:</col>"), ("before", f"<col=800000>{clean(length)}</col>")]
        before += [("before", ""), ("before", "<col=000080>Requirements:</col>")]
        before += [("req", r) for r in reqs] or [("before", "<col=800000>None</col>")]
    snapshots = []
    for k in range(len(steps)):
        lines = []
        for i in range(k + 1):
            lines.append(steps[i] if i == k else "<str>" + plain(steps[i]) + "</str>")
            lines.append("")
        snapshots.append((f"Quick guide step {k + 1}", lines[:-1]))
    done = []
    for s in steps:
        done += ["<str>" + plain(s) + "</str>", ""]
    done.append("<col=ff0000>QUEST COMPLETE!</col>")
    return before, snapshots, done


def main():
    known = journal_pages()
    ids =[l.rstrip("\n").split("\t") for l in open(os.path.join(RES, "quest_ids.txt"), encoding="utf-8")
           if l.strip() and not l.startswith("#")]
    os.makedirs(OUT, exist_ok=True)
    missing, written, guides = [], 0, 0
    for qid, row, name in (x[:3] for x in ids if len(x) >= 3):
        if ONLY is not None and row not in ONLY:
            continue
        existing = os.path.join(OUT, row + ".journal")
        if os.path.exists(existing) and not open(existing, encoding="utf-8").readline().startswith("# Generated"):
            continue  # hand-written: keep it, it isn't missing
        page = f"Transcript:{name}/Journal"
        text = fetch(page) if page in known else None
        parsed = parse(text, row in VARIANTS) if text else None
        source = page
        if not parsed or (not parsed[1] and not parsed[2]):
            parsed = from_quick_guide(name)
            source = f"{name}/Quick guide"
            if parsed:
                guides += 1
        if not parsed:
            missing.append(f"{row}\t{name}")
            continue
        before, steps, done = parsed
        out_path = os.path.join(OUT, row + ".journal")
        pins = {}
        if os.path.exists(out_path):
            # Keep hand-set stages across regenerations.
            for old in open(out_path, encoding="utf-8"):
                q = old.rstrip("\n").split("\t")
                if q[0] == "step" and len(q) > 2 and q[2] != "-":
                    pins[q[1]] = q[2]
        with open(out_path, "w", encoding="utf-8", newline="\n") as f:
            f.write(f"# Generated from the OSRS Wiki page \"{source}\" by "
                    "tools/quests/journals_from_wiki.py; set a step's stage to pin it.\n")
            for k, t in before:
                f.write(f"{k}\t{t}\n")
            for n, (title, lines) in enumerate(steps, 1):
                f.write(f"step\t{n}\t{pins.get(str(n), '-')}\t{plain(clean(title))}\n")
                for t in lines:
                    f.write(f"line\t{t}\n")
            for t in done:
                f.write(f"done\t{t}\n")
        written += 1
    if ONLY is not None:
        print(f"journals: {written} written (--only)")
        return
    with open(os.path.join(OUT, "_missing.txt"), "w", encoding="utf-8", newline="\n") as f:
        f.write("# Quests with neither a Wiki journal transcript nor a quick guide (the server shows a summary).\n")
        f.write("\n".join(missing) + "\n")
    print(f"journals: {written} written ({guides} from quick guides), {len(missing)} missing")


if __name__ == "__main__":
    main()
