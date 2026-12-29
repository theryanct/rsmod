"""Convert OSRS Wiki drop tables -> api/death drop_tables.tsv (read by NpcDropTables at runtime).

Args: drops_pages.json item_ids.json obj.sym npc.sym out.tsv log.tsv spawns.toml [spawns.toml ...]

  drops_pages.json  fetch_wiki_spawns.py drops_pages.json DropsLine
  item_ids.json     fetch_item_ids.py item_ids.json

Only npcs that appear in the given spawn files get a table. Per wiki page, drops are grouped by
the DropsTableHead `dropversion` (e.g. "Drop table 1"); each infobox version's `dropversion` picks
its table (default: the page's first table). Section headings decide how a line rolls:
  "100%"/rarity Always -> always; "Tertiary", "Pre-roll", "Secondary" or "Minor drops" -> independent roll; anything else -> main table
(one roll, the remainder is nothing). {{GemDropTable|r}}, {{RareDropTable|r}} and DropsLines named
after the shared tables become main-table slots that roll the shared table.

Output (tab separated, '#' starts a comment):
  table     <npc ids comma separated>   # page / dropversion
  shared    <gem|rdt|megarare>
  rolls     <n>                         # every main line has the Wiki's rolls=n: main table rolled n times
  always    <obj> <min> <max> <noted>
  main      <obj> <min> <max> <noted> <num> <den> [rolls]
  tertiary  <obj> <min> <max> <noted> <num> <den> [rolls]
  sharedref <gem|rdt|megarare> <num> <den> [rolls]
The optional trailing [rolls] is the line's own Wiki rolls=N when main lines disagree (or on a
tertiary line): that line gets N independent rolls per kill, the others keep theirs.
  with      <obj> <min> <max> <noted>       # given with the main line right above it, on the same roll
A with line comes only from the page's own words: a ref note saying the lines are "dropped together", or an
italic line saying so directly under the section's own heading (the whole section is one slot). Never from
equal rates alone. Each pair is logged.

A main table whose lines add up to more than 1 is scaled down, every line alike; each one is printed as
"OVER 1: <table> sums to X". Read the page for the cause before changing anything.

This output is not what is live: many boss blocks in drop_tables.tsv are hand-built. Before calling a live
table wrong, read its block in drop_tables.tsv, not only this tool's output.
"""
import json, re, sys
import os
from collections import Counter, defaultdict
from fractions import Fraction

# Optional `--templates templates.json`: wikitext of transcluded drop-table templates such as
# "Template:Human drop table" (used by Man, Woman, ...), expanded into the pages that use them.
drop_templates = {}
if "--templates" in sys.argv:
    i = sys.argv.index("--templates")
    drop_templates = json.load(open(sys.argv[i + 1], encoding="utf-8"))
    del sys.argv[i:i + 2]
pages = json.load(open(sys.argv[1], encoding="utf-8"))
item_ids = json.load(open(sys.argv[2], encoding="utf-8"))


def expand_drop_templates(text):
    """Inline {{Human drop table}}-style templates (their <includeonly> part, {{{dropversion}}} set)."""
    for title, body in drop_templates.items():
        name = title.split(":", 1)[1]
        inner = re.search(r"<includeonly>(.*?)</includeonly>", body, re.S)
        inner = inner.group(1) if inner else body

        def sub(m):
            dv = re.search(r"dropversion\s*=\s*([^|}]*)", m.group(1) or "")
            return inner.replace("{{{dropversion|}}}", dv.group(1).strip() if dv else "")

        text = re.sub(r"\{\{\s*" + re.escape(name) + r"\s*(\|[^{}]*)?\}\}", sub, text)
    return text


pages = {t: expand_drop_templates(x) for t, x in pages.items()}


def read_sym(path):
    out = {}
    for line in open(path, encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) == 2 and p[0].isdigit(): out[int(p[0])] = p[1]
    return out


obj_sym, npc_sym = read_sym(sys.argv[3]), read_sym(sys.argv[4])
npc_ids = {v: k for k, v in npc_sym.items()}
# Pets are rolled by content/other/pets (pets.tsv, with its own odds and dupe handling): a drop-table
# pet would double the chance.
PETS_TSV = "content/other/pets/src/main/resources/org/rsmod/content/other/pets/pets.tsv"
PET_OBJS = set()
if os.path.exists(PETS_TSV):
    for line in open(PETS_TSV, encoding="utf-8"):
        cols = line.rstrip("\n").split("\t")
        if len(cols) > 2 and not line.startswith("#"): PET_OBJS.add(cols[2])
out_path, log_path = sys.argv[5], sys.argv[6]
spawned = set()
for path in sys.argv[7:]:
    spawned |= {npc_ids[n] for n in re.findall(r"npc = '([^']+)'", open(path, encoding="utf-8").read()) if n in npc_ids}

# "Nothing" is the implicit remainder; trading sticks replace coins only on Karamja (listed alongside).
SKIP_ITEMS = {"nothing", "trading sticks"}
SHARED = {"gem drop table": "gem", "rare drop table": "rdt", "mega-rare drop table": "megarare"}
# Sub-table templates on monster pages -> shared table key (contents from the wiki page "Drop table").
SUBTABLE_TEMPLATES = {
    "GemDropTable": "gem", "RareDropTable": "rdt",
    "HerbDropTableInfo": "herb", "UsefulHerbDropTableInfo": "usefulherb", "CombatHerbDropTableInfo": "combatherb",
    "GeneralSeedDropTableInfo": "generalseed", "RareSeedDropTableInfo": "rareseed",
    "UncommonSeedDropTableInfo": "uncommonseed", "AllotmentSeedDropTableInfo": "allotmentseed",
    "TreeHerbSeedDropTableInfo": "treeherbseed",
}
# Shared table key -> section heading on the "Drop table" page. Only the first DropsTableHead block
# of each section is used: the general seed table has combat-level bands and this takes the first.
DROP_TABLE_PAGE_SECTIONS = {
    "herb": "Herb drop table", "usefulherb": "Useful herb drop table", "combatherb": "Combat herb drop table",
    "generalseed": "General seed drop table", "rareseed": "Rare seed drop table",
    "uncommonseed": "Uncommon seed drop table", "allotmentseed": "Allotment seed drop table",
    "treeherbseed": "Tree-herb seed drop table",
}
# Sections that are an extra roll without saying so in the heading (the page text does).
EXTRA_ROLL_SECTIONS = {("Artio", "supplies"), ("Spindel", "supplies")}
# Sections this format can't express, rolled by the boss's own hook instead: Skotizo's ancient
# shards are their own guaranteed roll of 1-5 (content/bosses skotizo/Skotizo.kt).
HOOK_ROLLED_SECTIONS = {("Skotizo", "ancient shards")}
# Pages whose tables are hand-built in the output file: the generator writes no table for them and
# copies their blocks (each `table` line whose comment starts "<page> / ", with the comment lines just
# above it) from the existing output file as they are. Cyclops: the Warriors' Guild cyclopes
# (rsmod-backlog#1455; the page's ==== sections, rsmod-backlog#1628).
HAND_BUILT = {"Cyclops"}
log, stats = [], Counter()


def hand_built_blocks(path):
    """-> [(page, npc ids, block lines)] of the HAND_BUILT pages' tables in the existing output file, each
    block with the comment lines right above its `table` line (none when the file does not exist yet)."""
    if not os.path.exists(path): return []
    blocks, comments, cur = [], [], None
    for line in open(path, encoding="utf-8").read().split("\n"):
        if line.startswith(("table\t", "shared\t")) or not line.strip():
            if cur: blocks.append(cur)
            cur = None
            if line.startswith("table\t"):
                title = line.partition("#")[2].strip()
                page = next((p for p in HAND_BUILT if title.startswith(p + " / ")), None)
                if page is not None:
                    ids = [int(i) for i in line.split("\t")[1].split(",")]
                    cur = (page, ids, comments + [line])
            comments = []
            continue
        if cur: cur[2].append(line)
        elif line.startswith("#"): comments.append(line)
        else: comments = []
    if cur: blocks.append(cur)
    return blocks


def templates(text, name):
    start = 0
    while (i := text.find("{{" + name, start)) >= 0:
        depth, j = 0, i
        while j < len(text):
            if text.startswith("{{", j): depth += 1; j += 2
            elif text.startswith("}}", j):
                depth -= 1; j += 2
                if depth == 0: break
            else: j += 1
        yield i, text[i + 2 + len(name):j - 2]
        start = j


def strip_nested(s):
    prev = None
    while prev != s:
        prev, s = s, re.sub(r"\{\{[^{}]*\}\}", "", s)
    s = re.sub(r"<!--.*?-->", "", s, flags=re.S)
    return re.sub(r"<ref[^>]*/>|<ref[^>]*>.*?</ref>", "", s, flags=re.S)


def fields(body):
    return {k.strip().lower(): v.strip() for k, v in re.findall(r"\|\s*([A-Za-z_]+\d*)\s*=\s*([^|]*)", body)}


def rarity(s):
    s = (s or "").replace(",", "").replace("~", "").strip()
    if s.lower() == "always": return "always"
    m = re.fullmatch(r"(\d+(?:\.\d+)?)\s*/\s*(\d+(?:\.\d+)?)", s)
    if not m: return None
    f = Fraction(m.group(1)) / Fraction(m.group(2))
    return f if 0 < f <= 1 else None


def quantity(s):
    s = (s or "1").replace("–", "-").replace("—", "-")
    noted = "noted" in s.lower()
    nums = [int(x) for x in re.findall(r"\d+", re.sub(r"\(.*?\)", "", s))] or [1]
    return min(nums), max(nums), noted


BAD_OBJ_NAME = re.compile(r"fake|dummy|placeholder|_cert|noted|trail_|league|deadman|_dt_|tut")


def norm(s): return re.sub(r"[^a-z0-9]", "", s.lower())


def obj_id(name):
    """Prefer the obj whose symbol matches the item name ('Coins' -> coins, not fake_coins)."""
    ids = [i for i in item_ids.get(name, []) if i in obj_sym]
    if not ids: return None
    exact = [i for i in ids if norm(obj_sym[i]) == norm(name)]
    clean = [i for i in ids if not BAD_OBJ_NAME.search(obj_sym[i])]
    return min(exact or clean or ids)


class Section(str):
    """A section title; together: the page says, in an italic line directly under this heading, that the
    section's lines are dropped together (Vardorvis: ===Supplies=== then ''These supplies are all dropped
    together.''), so they are one slot."""
    together = False


SECTION_TOGETHER = re.compile(r"\n[ \t]*''[^'\n]*dropped together[^'\n]*''[ \t]*(?:\n|$)", re.I)


def parse_lines(text):
    """-> list of (dropversion, section, kind, payload) in page order."""
    events = []
    for m in re.finditer(r"^(={2,4})\s*([^=\n]+?)\s*\1\s*$", text, re.M):
        title = Section(m.group(2).strip())
        title.together = SECTION_TOGETHER.match(text, m.end()) is not None
        events.append((m.start(), "heading", (len(m.group(1)), title)))
    for name in ("DropsTableHead", "DropsTableBottom", "DropsLineReward", "DropsLine", *SUBTABLE_TEMPLATES):
        for pos, body in templates(text, name):
            if name == "DropsLine" and re.match(r"\w", body): continue  # DropsLineClue/Skill/... handled elsewhere
            events.append((pos, name, body))
    events.sort(key=lambda e: e[0])
    out, section, dv = [], "", ""
    for _, kind, body in events:
        if kind == "heading":
            level, title = body
            if level <= 3: section = title
            elif title.together: log.append(("", title, "dropped-together line under a sub-heading: not read", ""))
            continue
        if kind == "DropsTableHead":
            dv = fields(strip_nested(body)).get("dropversion", ""); continue
        if kind == "DropsTableBottom":
            dv = ""; continue
        line_dv = dv
        if not line_dv and kind in SUBTABLE_TEMPLATES:
            # Outside a DropsTableHead (Obor: {{HerbDropTableInfo|7/135}} above the Members table,
            # {{GemDropTable|3/135|dropversion=Members}}): its own dropversion, else the next
            # table head's in the same section.
            line_dv = fields(strip_nested(body)).get("dropversion", "") or next_head_dv(events, body, section)
        out.append((line_dv, section, kind, body))
    return out


def next_head_dv(events, body, section):
    """The dropversion of the first DropsTableHead after [body] before the next heading."""
    seen = False
    for _, kind, b in events:
        if b is body: seen = True; continue
        if not seen: continue
        if kind == "heading": return ""
        if kind == "DropsTableHead": return fields(strip_nested(b)).get("dropversion", "")
    return ""


LAST_ROLLS = 1  # the main-table roll count of the table build_table built last (Wiki `rolls=N`)


def line_rolls(body):
    """The Wiki's per-line `rolls=N` (the same main-table line rolled N times per kill), default 1."""
    m = re.search(r"\|\s*rolls\s*=\s*(\d+)", body)
    return int(m.group(1)) if m else 1


def explicit_rolls(body):
    """A shared-table line counts toward the table's rolls only when it states `rolls=` itself."""
    m = re.search(r"\|\s*rolls\s*=\s*(\d+)", body)
    return [int(m.group(1))] if m else []


# A ref with text (<ref group="d" name="x">...</ref>, or {{Refn|...|name=x}}) and any ref's name (<ref name="x"/>,
# {{NamedRef|x}} too): (name, text) pairs, and names.
REF_TAG = re.compile(r'<ref[^>]*?\bname\s*=\s*"?([^"/>]+?)"?\s*>(.*?)</ref>', re.S)
REFN = re.compile(r'\{\{Refn\|([^{}]*)\}\}')


def ref_defs(body):
    out = REF_TAG.findall(body)
    for inner in REFN.findall(body):
        parts = inner.split("|")
        name = next((p.split("=", 1)[1] for p in parts if p.strip().startswith("name=")), None)
        text = "|".join(p for p in parts if "=" not in p)
        if name: out.append((name, text))
    return out


REF_NAME_TAG = re.compile(r'<ref[^>]*?\bname\s*=\s*"?([^"/>]+?)"?\s*/?>')
NAMED_REF = re.compile(r'\{\{NamedRef\|([^|}]+)')


def ref_names(body):
    return REF_NAME_TAG.findall(body) + NAMED_REF.findall(body) + [n for n, _ in ref_defs(body)]
TOGETHER = re.compile(r"dropped together", re.I)


def build_table(lines, page):
    """-> always, main, tertiary. main items are (kind, payload, rate, rolls), tertiary (entry, rate, rolls):
    rolls is the line's own Wiki `rolls=` (Template:DropsLine: "How many rolls per kill does this drop
    get"). When every main line agrees, the table gets one `rolls N` line instead (LAST_ROLLS)."""
    global LAST_ROLLS, LAST_WITH
    always, main, tertiary = [], [], []
    main_rolls = []
    # The page's own notes that lines are "dropped together" (K'ril: "Super attack and Super strength potions are always
    # dropped together"): their ref names. Lines citing one are one slot: the first a main line, the others `with`
    # lines under it (LAST_WITH: main index -> entries). Never paired on equal rates alone.
    together = {n.strip() for _, _, _, b in lines for n, text in ref_defs(b) if TOGETHER.search(text)}
    # ... or the line under the section's own heading says the whole section is (Section.together).
    LAST_WITH, first_of = {}, {}
    for dv, section, kind, body in lines:
        if kind in SUBTABLE_TEMPLATES:
            clean = strip_nested(body)
            first = clean.split("|")[1].strip() if "|" in clean else ""
            r = rarity(first)
            if not isinstance(r, Fraction):  # e.g. |override=There is a 1/128 chance of rolling ...
                m = re.search(r"(\d+(?:\.\d+)?)\s*/\s*(\d+(?:\.\d+)?)", body)
                r = rarity(m.group(0)) if m else None
            if isinstance(r, Fraction):
                main.append(("sharedref", SUBTABLE_TEMPLATES[kind], r, line_rolls(body))); main_rolls += explicit_rolls(body)
                if line_rolls(body) > 1:
                    # Inferred: rolled as N independent chances at the line's rate (the same expected
                    # count). Some pages say one hit then N rolls of the shared table (Corporeal Beast).
                    log.append((page, kind, f"shared table rolls={line_rolls(body)}: N independent rolls", ""))
            else: log.append((page, kind, "unparsed rarity", first))
            continue
        if "{{(f)}}" in body:  # free-to-play-only line; this server is a members world
            continue
        # Wilderness-only lines (looting bag, wilderness coin variants...): RSMod has no wilderness
        # area check yet, so they are dropped - except on pages for npcs that only live there.
        wildy_only = re.search(r"leagueRegion\s*=\s*Wilderness", body) or \
            re.search(r"only (?:be )?dropped[^<]*Wilderness|found in the \[\[Wilderness", body)
        if wildy_only and "wilderness" not in page.lower():
            stats["wilderness_only"] += 1
            continue
        f = fields(strip_nested(body))
        name = f.get("name", "")
        if not name or name.lower() in SKIP_ITEMS: continue
        if (page, section.lower()) in HOOK_ROLLED_SECTIONS:
            log.append((page, name, "rolled by the boss hook", section)); continue
        r = rarity(f.get("rarity"))
        if r is None:
            stats["bad_rarity"] += 1
            if re.search(r"rarity\s*=\s*\{\{\s*brimstone rarity", body, re.I):
                # Wiki: only dropped on a Slayer task from Konar; the drop system has no task condition.
                log.append((page, name, "conditional (Konar task only): not modelled", f.get("rarity", "")))
            else:
                log.append((page, name, "unparsed rarity", f.get("rarity", "")))
            continue
        if name.lower() in SHARED:
            if isinstance(r, Fraction): main.append(("sharedref", SHARED[name.lower()], r, line_rolls(body))); main_rolls += explicit_rolls(body)
            continue
        # "Pre-roll" items (Brutus, Vorkath, ...) roll on their own before the main table: kept as
        # independent rolls (a pre-roll hit does not skip the main roll here).
        # A "Secondary Supply roll" (Callisto; Artio's "Supplies": "a 1/3 chance to receive a supply
        # drop in addition to the regular drops") is its own roll, not part of the main table:
        # kept as independent rolls too (six lines at 1/18 each, so about one in three kills).
        # "Minor drops" (Chaos Elemental): one rolls alongside every major drop; with one main table
        # per npc here, each is its own independent roll instead (about one per kill at 1/5 each).
        tert = (any(w in section.lower() for w in ("tertiary", "pre-roll", "secondary", "minor drops"))
                or (page, section.lower()) in EXTRA_ROLL_SECTIONS)
        if tert and r == "always":
            stats["conditional"] += 1; log.append((page, name, "skipped conditional tertiary (Always)", section)); continue
        oid = obj_id(name)
        if oid is None:
            stats["no_obj"] += 1; log.append((page, name, "no obj id in this cache", "")); continue
        if obj_sym.get(oid) in PET_OBJS:
            stats["pet"] += 1; log.append((page, name, "pet: rolled by the pets module (pets.tsv)", "")); continue
        lo, hi, noted = quantity(f.get("quantity"))
        entry = (oid, lo, hi, noted)
        if r == "always":
            if line_rolls(body) > 1: log.append((page, name, f"always line rolls={line_rolls(body)}: given once", ""))
            always.append(entry)
        elif tert: tertiary.append((entry, r, line_rolls(body)))
        else:
            ref = next((n.strip() for n in ref_names(body) if n.strip() in together), None)
            if ref is None and getattr(section, "together", False): ref = "section " + section
            if ref is not None and ref in first_of:
                i = first_of[ref]
                LAST_WITH.setdefault(i, []).append(entry)
                stats["pairs"] += 1
                same = "" if r == main[i][2] else f"; its own rate {r} differs from the slot's {main[i][2]}"
                log.append((page, name, f"dropped together with {obj_sym[main[i][1][0]]} (the page's note): a with line{same}", ref))
                continue
            if ref is not None: first_of[ref] = len(main)
            main.append(("main", entry, r, line_rolls(body))); main_rolls.append(line_rolls(body))
    LAST_ROLLS = main_rolls[0] if main_rolls and len(set(main_rolls)) == 1 else 1
    if len(set(main_rolls)) > 1:
        # Only some lines roll more than once: each main line keeps its own roll count.
        log.append((page, "", f"main lines disagree on rolls {sorted(set(main_rolls))}; per-line rolls", ""))
    else:
        # One table-level `rolls N` covers every main line (sharedrefs without rolls= included).
        main = [(k, p, r, 1) for k, p, r, _ in main]
    return always, main, tertiary


def infobox_versions(text):
    out = []
    for name in ("Infobox Monster", "Infobox NPC"):
        for _, body in templates(text, name):
            f = fields(strip_nested(body))
            idxs = sorted({int(m) for k in f for m in re.findall(r"^(?:id|version)(\d+)$", k)}) or [0]
            for n in idxs:
                s = str(n) if n else ""
                ids = [int(x) for x in re.findall(r"\d+", f.get("id" + s) or f.get("id") or "")]
                out.append((ids, f.get("dropversion" + s) or f.get("dropversion") or ""))
    return out


def fmt_entry(e): return f"{e[0]}\t{e[1]}\t{e[2]}\t{int(e[3])}"


# Ryan (12-06): chest uniques moved to the boss's own drop (no chests, no keys). Wiki page ->
# extra tertiary rows (obj id, min, max, noted, rate): the chest's 1/118 rolled independently of
# the boss table, so it doesn't reshape the main table.
EXTRA_TERTIARY = {
    "Obor": [((20756, 1, 1, False), Fraction(1, 118), 1)],  # hillgiant_boss_club, Chest (Obor's lair)
    "Bryophyta": [((22372, 1, 1, False), Fraction(1, 118), 1)],  # gb_moss_essence, Chest (Bryophyta's lair)
}


def fmt_rolls(n): return f"\t{n}" if n > 1 else ""


OVER = []  # (title, sum): every table whose main lines add up to more than 1, so every line is scaled down


def write_table(w, always, main, tertiary, title, rolls=1, withs=None):
    if rolls > 1: w.write(f"rolls\t{rolls}\n")
    total = sum(r for k, _, r, _ in main)
    if total > 1:
        log.append((title, "", f"main table sums to {float(total):.3f}; scaled to 1", ""))
        OVER.append((title, total))
        main = [(k, p, r / total, n) for k, p, r, n in main]
    for e in always: w.write(f"always\t{fmt_entry(e)}\t# {obj_sym[e[0]]}\n")
    for i, (kind, payload, r, n) in enumerate(main):
        if kind == "sharedref": w.write(f"sharedref\t{payload}\t{r.numerator}\t{r.denominator}{fmt_rolls(n)}\n")
        else:
            w.write(f"main\t{fmt_entry(payload)}\t{r.numerator}\t{r.denominator}{fmt_rolls(n)}\t# {obj_sym[payload[0]]}\n")
            for e in (withs or {}).get(i, []): w.write(f"with\t{fmt_entry(e)}\t# {obj_sym[e[0]]}\n")
    for e, r, n in tertiary: w.write(f"tertiary\t{fmt_entry(e)}\t{r.numerator}\t{r.denominator}{fmt_rolls(n)}\t# {obj_sym[e[0]]}\n")


kept = hand_built_blocks(out_path)
for page in sorted(HAND_BUILT - {b[0] for b in kept}):
    log.append((page, "", "hand-built page with no block in the existing output: it gets no table", ""))
with open(out_path, "w", encoding="utf-8", newline="\n") as w:
    w.write("# Generated from OSRS Wiki drop tables by tools/drop-tables/wiki_drops_to_tsv.py - do not edit.\n")
    # Shared tables: gem (incl. mega-rare slot), rare drop table, mega-rare.
    for key, page, heading in (("gem", "Gem drop table", "Gem Drop Table"), ("megarare", "Gem drop table", "Mega-rare drop table"),
                               ("rdt", "Rare drop table", "Rare drop table")):
        lines = [l for l in parse_lines(pages[page]) if l[1].lower() == heading.lower()
                 or (key == "rdt" and l[1].lower() in ("runes and ammunition", "weapons and armour", "other", "sub-tables"))]
        a, m, t = build_table(lines, page)
        w.write(f"\nshared\t{key}\n"); write_table(w, a, m, t, page, withs=LAST_WITH)
    drop_table_page = pages["Drop table"]
    for key, heading in DROP_TABLE_PAGE_SECTIONS.items():
        m = re.search(r"^={2,4}\s*" + re.escape(heading) + r"\s*={2,4}\s*$", drop_table_page, re.M | re.I)
        if not m:
            log.append(("Drop table", heading, "section not found", "")); continue
        end = drop_table_page.find("{{DropsTableBottom}}", m.end())
        a, mm, t = build_table(parse_lines(drop_table_page[m.end():end]), "Drop table / " + heading)
        w.write(f"\nshared\t{key}\n"); write_table(w, a, mm, t, "Drop table / " + heading, withs=LAST_WITH)
    tables = 0
    assigned = set()  # an npc id listed on two pages keeps the first (alphabetical) page's table
    for _, ids, block in kept:
        w.write("\n" + "\n".join(block) + "\n"); assigned |= set(ids); tables += 1
    for title, text in sorted(pages.items()):
        if title in ("Gem drop table", "Rare drop table", "Drop table"): continue
        if title in HAND_BUILT:
            log.append((title, "", "hand-built: its block is copied from the existing output", "")); continue
        versions = infobox_versions(text)
        ids_here = {i for ids, _ in versions for i in ids} & spawned
        if not ids_here: continue
        by_dv = defaultdict(list)
        for line in parse_lines(text): by_dv[line[0]].append(line)
        if not by_dv: continue
        # A drop-table template we could not expand (not in --templates) hides the main table.
        unexpanded = re.search(r"\{\{\s*[^|{}]*drop table(?! sources)[^|{}]*\s*(\||\}\})", text, re.I)
        order = list(by_dv)
        assign = defaultdict(set)
        for ids, dv in versions:
            # An infobox may list several (Obor/Bryophyta: "Members,Free-to-play"): this is a
            # members world, so Members first, then the listed order.
            parts = [p.strip() for p in dv.split(",") if p.strip()]
            parts.sort(key=lambda p: p.lower() != "members")
            listed = next((p for p in parts if p in by_dv), None)
            key = dv if dv in by_dv else (listed if listed is not None else ("" if "" in by_dv else order[0]))
            assign[key] |= set(ids) & spawned
        for dv, npcs in assign.items():
            for dup in sorted(npcs & assigned):
                log.append((title, npc_sym.get(dup, str(dup)), "npc already has a table from another page", ""))
            npcs = npcs - assigned
            if not npcs: continue
            wildy_before = stats["wilderness_only"]
            a, m, t = build_table(by_dv[dv], title)
            t = t + EXTRA_TERTIARY.get(title, [])
            only_wildy = stats["wilderness_only"] > wildy_before and not (a or m or t)
            if not only_wildy and not (a or m) and (unexpanded or not t):
                # The main table lives in a template we could not expand: emit no table so the npc
                # keeps the default bones drop instead of dropping nothing. (Monsters that really
                # only have tertiary drops, e.g. spiders, keep their tertiary-only table.)
                if t: log.append((title, dv, "main table in unexpanded template; npc keeps bones", unexpanded.group(0)))
                continue
            assigned |= npcs
            w.write(f"\ntable\t{','.join(map(str, sorted(npcs)))}\t# {title}" + (f" / {dv}" if dv else "") + "\n")
            write_table(w, a, m, t, title + (f" / {dv}" if dv else ""), LAST_ROLLS, LAST_WITH); tables += 1; stats["npcs"] += len(npcs)
with open(log_path, "w", encoding="utf-8", newline="\n") as f:
    f.write("page\titem\treason\tdetail\n")
    for row in sorted(set(log)): f.write("\t".join(str(x).replace("\t", " ") for x in row) + "\n")
print("tables", tables, dict(stats))
for title, total in OVER:
    print(f"OVER 1: {title} sums to {float(total):.3f}; every main line scaled down by {float(total):.3f}")
