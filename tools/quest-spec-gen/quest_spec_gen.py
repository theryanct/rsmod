#!/usr/bin/env python3
"""quest_spec_gen.py: draft a quest spec (schema v1, content/quests/specs/QUEST_SCHEMA.md) from wiki-cache.

Stream B of the quest spec template (owner: skilling). Reads ~/code/wiki-cache (the quest page's
{{Quest details}} + {{Quest rewards}}, the Quick guide, Transcript:<Quest>, Transcript:<npc>) plus the
rev243 cache dumps and the repo's quest-check tables, and writes:
  specs/<key>.toml               the spec draft (every guess marked "# Generated guess")
  <Pascal>SpecHooks.kt           a Kotlin hook skeleton (one stub per hook: name the spec uses)
  <Pascal>SpecPlaythroughTest.kt a playthrough test calling the shared spec harness (stream C)
  <key>.flags.txt                everything a person must look at (also printed)

FLAGGED, never silent: an npc the Quick guide sends the player to that has no Wiki dialogue
(it neither speaks in Transcript:<Quest> nor has a Transcript:<npc> page), an npc with no toml
spawn or several, a Wiki item/npc with no cache symbol, a transcript condition with no predicate.

Usage: python -I quest_spec_gen.py "<Wiki quest name>" [--key snake] [--repo DIR] [--out DIR]
           [--fetch-missing] [--json FILE] [--stdout]
Default --repo: the cwd if it is an rsmod checkout, else ~/code/rsmod. Default --out: <repo>/build/quest-spec-gen/<key>.
Stdlib only.
Never writes cache types (.data/symbols, cache configs): a name with no symbol is a flag for world.
"""
import argparse
import importlib.util
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request
from collections import OrderedDict, defaultdict

HOME = os.path.expanduser("~")
WIKI = os.path.join(HOME, "code", "wiki-cache")
DUMPS = os.path.join(WIKI, "osrs-dumps", "rev243")
API = "https://oldschool.runescape.wiki/api.php"
UA = {"User-Agent": "wiki-cache-bot/1.0"}
GUESS = "# Generated guess: check."
# Mirrors framework/spec/QuestSpec.kt BUILT_* (fail-closed loader): emit nothing outside these.
BUILT_PREDICATES = {"state", "started", "complete", "not_started", "carries", "carries_all", "carries_any", "carries_none"}
BUILT_ACTIONS = {"set_state", "take", "take_all", "give", "section", "complete", "mes"}
BUILT_KEYS = {"requirements": set(), "rewards": {"lines", "xp", "items"}}
SCHEMA_VERSION = 1
SPEC_KT = os.path.join("content", "quests", "src", "main", "kotlin", "org", "rsmod", "content", "quests", "framework", "spec", "QuestSpec.kt")


def load_built(repo):
    """BUILT_PREDICATES / BUILT_ACTIONS / BUILT_KEYS from the repo's QuestSpec.kt, so a schema bump
    needs no generator edit."""
    global BUILT_PREDICATES, BUILT_ACTIONS, BUILT_KEYS, SCHEMA_VERSION
    path = os.path.join(repo, SPEC_KT)
    if not os.path.exists(path):
        return
    src = open(path, encoding="utf-8").read()
    m = re.search(r"const val SCHEMA_VERSION\s*:\s*Int\s*=\s*(\d+)", src)
    if m:
        SCHEMA_VERSION = int(m.group(1))
    for name in ("BUILT_PREDICATES", "BUILT_ACTIONS"):
        m = re.search(name + r"[^=]*=\s*setOf\((.*?)\)", src, re.S)
        if m:
            globals()[name] = set(re.findall(r'"([a-z_]+)"', m.group(1)))
    m = re.search(r"BUILT_KEYS\s*=\s*mapOf\((.*?)\n\s*\)", src, re.S)
    if m:
        BUILT_KEYS = {t: set(re.findall(r'"([a-z_]+)"', ks)) for t, ks in re.findall(r'"([a-z_]+)"\s+to\s+setOf\(([^)]*)\)', m.group(1))}
HARNESS_TODO = "TODO(stream C): bind to devops' shared spec test harness once its API is published."

STATS = ["attack", "defence", "strength", "hitpoints", "ranged", "prayer", "magic", "cooking",
         "woodcutting", "fletching", "fishing", "firemaking", "crafting", "smithing", "mining",
         "herblore", "agility", "thieving", "slayer", "farming", "runecrafting", "hunter", "construction", "sailing"]
# Wiki skill names -> stat.sym names.
STAT_ALIAS = {"runecraft": "runecrafting", "range": "ranged", "hp": "hitpoints"}


def norm(s):
    s = urllib.parse.unquote(s)
    return re.sub(r"[^a-z0-9]", "", s.lower().replace("&", "and"))


# ---------------------------------------------------------------- wiki-cache resolver


class Cache:
    """Every page file under the cache root, journals/ and transcripts/, keyed by norm(title).
    Spellings differ (spaces/underscores, %28 escapes, ' as _, .md/.wiki): the newest file wins."""

    def __init__(self, root=WIKI):
        self.root = root
        self.idx = {}
        for sub in ("", "journals", "transcripts"):
            d = os.path.join(root, sub)
            if not os.path.isdir(d):
                continue
            for f in os.listdir(d):
                m = re.match(r"(.*)\.(md|wiki|json)$", f)
                p = os.path.join(d, f)
                if not m or not os.path.isfile(p) or os.path.getsize(p) == 0:
                    continue
                k = norm(m.group(1))
                if k not in self.idx or os.path.getmtime(p) > os.path.getmtime(self.idx[k]):
                    self.idx[k] = p

    def path(self, title):
        t = title.replace("Transcript:", "Transcript_").replace("/", "_")
        return self.idx.get(norm(t)) or (self.idx.get(norm(t.replace("&", " "))) if "&" in t else None)

    def read(self, title):
        p = self.path(title)
        if not p:
            return None
        if p.endswith(".json"):
            try:
                w = json.load(open(p, encoding="utf-8"))["parse"]["wikitext"]
                return w["*"] if isinstance(w, dict) else w
            except (ValueError, KeyError, TypeError):
                return None
        return open(p, encoding="utf-8").read()

    def fetch(self, title):
        url = API + "?" + urllib.parse.urlencode(
            {"action": "parse", "page": title, "prop": "wikitext", "format": "json", "redirects": 1})
        data = json.load(urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60))
        time.sleep(1)
        if "parse" not in data:
            return None
        name = re.sub(r"[^\w%'.-]", "_", title.replace("Transcript:", "Transcript_").replace("/", "_").replace(" ", "_"))
        p = os.path.join(self.root, name + ".wiki")
        with open(p, "w", encoding="utf-8", newline="\n") as f:
            f.write(data["parse"]["wikitext"]["*"])
        self.idx[norm(os.path.splitext(name)[0])] = p
        return p


# ---------------------------------------------------------------- wikitext helpers


def template(text, name):
    """The first {{name ...}} as an ordered dict of its |key = value params (brace-matched)."""
    m = re.search(r"\{\{\s*" + re.escape(name) + r"\s*(?=[|}\n])", text, re.I)
    if not m:
        return None
    i, depth, start = m.start(), 0, m.start()
    while i < len(text):
        if text.startswith("{{", i) or text.startswith("[[", i):
            depth += 1
            i += 2
        elif text.startswith("}}", i) or text.startswith("]]", i):
            depth -= 1
            i += 2
            if depth == 0:
                break
        else:
            i += 1
    body = text[start + 2 : i - 2]
    parts, depth, cur = [], 0, ""
    j = 0
    while j < len(body):
        two = body[j : j + 2]
        if two in ("{{", "[["):
            depth += 1
            cur += two
            j += 2
            continue
        if two in ("}}", "]]"):
            depth -= 1
            cur += two
            j += 2
            continue
        if body[j] == "|" and depth == 0:
            parts.append(cur)
            cur = ""
        else:
            cur += body[j]
        j += 1
    parts.append(cur)
    out = OrderedDict()
    for n, p in enumerate(parts[1:], 1):
        if "=" in p and re.match(r"\s*[\w ]+\s*=", p):
            k, v = p.split("=", 1)
            out[k.strip()] = v.strip()
        else:
            out[str(n)] = p.strip()
    return out


def links(text):
    """[[Target|label]] targets (no File:/Category:), in order, deduped."""
    seen, out = set(), []
    for m in re.finditer(r"\[\[([^\]|#]+)(?:#[^\]|]*)?(?:\|[^\]]*)?\]\]", text or ""):
        t = m.group(1).strip()
        if re.match(r"(File|Category|Image):", t, re.I) or t in seen:
            continue
        seen.add(t)
        out.append(t)
    return out


def section_mes(trans):
    """{section title: [{{mes|...}} texts]}: game messages the .dialogue converter drops (G6, Imp
    Catcher's "The wizard hands you an amulet.")."""
    out, cur = {}, None
    for ln in (trans or "").splitlines():
        h = re.match(r"^=+\s*(.*?)\s*=+\s*(<!--.*)?$", ln)
        if h:
            cur = plain(h.group(1))
            continue
        for m in re.finditer(r"\{\{mes\|([^{}]+)\}\}", ln):
            if cur:
                out.setdefault(cur, []).append(plain(m.group(1)).strip())
    return out


def plain(s):
    s = re.sub(r"\{\{SCP\|([^|}]+)\|([^|}]+)[^}]*\}\}", r"\2 \1", s)
    s = re.sub(r"\{\{(?:plink|plinkp)\|([^|}]+)[^}]*\}\}", r"\1", s)
    s = re.sub(r"\[\[(?:[^\]|]*\|)?([^\]]*)\]\]", r"\1", s)
    s = re.sub(r"\{\{[^}]*\}\}", "", s)
    s = re.sub(r"<[^>]+>|'''|''", "", s)
    return re.sub(r"\s+", " ", s).strip(" *")


# ---------------------------------------------------------------- cache dumps + repo tables


def read_dump(path):
    """[sym] records -> {sym: {"name": str|None, "ops": [..], "multinpc": [children]}}."""
    recs, cur = {}, None
    for line in open(path, encoding="utf-8", errors="replace"):
        line = line.rstrip("\n")
        m = re.match(r"^\[([^\]]+)\]$", line)
        if m:
            cur = recs.setdefault(m.group(1), {"name": None, "ops": [], "multinpc": []})
            continue
        if cur is None or "=" not in line:
            continue
        k, v = line.split("=", 1)
        if k == "name":
            cur["name"] = v
        elif re.match(r"op\d$", k):
            cur["ops"].append(v)
        elif k == "multinpc":
            cur["multinpc"].append(v.split(",", 1)[1])
    return recs


class Symbols:
    def __init__(self, repo):
        self.npc = read_dump(os.path.join(DUMPS, "dump.npc"))
        self.obj = read_dump(os.path.join(DUMPS, "dump.obj"))
        self.loc = read_dump(os.path.join(DUMPS, "dump.loc")) if os.path.exists(os.path.join(DUMPS, "dump.loc")) else {}
        self.base = {}
        for s, r in self.npc.items():
            for c in r["multinpc"]:
                if c != "null":
                    self.base.setdefault(c, s)
        # Only names the repo's .data/symbols knows (the dump can carry records the syms lack).
        def symset(kind):
            pth = os.path.join(repo, ".data", "symbols", kind + ".sym")
            if not os.path.exists(pth):
                return None
            return {ln.rstrip("\n").split("\t")[1] for ln in open(pth, encoding="utf-8") if "\t" in ln}
        self.known = {"npc": symset("npc"), "obj": symset("obj"), "loc": symset("loc")}
        self.npc_by_name, self.obj_by_name = defaultdict(list), defaultdict(list)
        for s, r in self.npc.items():
            if r["name"] and r["name"] != "null" and (self.known["npc"] is None or s in self.known["npc"]):
                self.npc_by_name[norm(r["name"])].append(s)
        for s, r in self.obj.items():
            if r["name"] and r["name"] != "null" and not s.startswith("cert_") and "_placeholder" not in s:
                self.obj_by_name[norm(r["name"])].append(s)
        self.spawns = defaultdict(list)
        self.spawn_files = defaultdict(list)
        content = os.path.join(repo, "content")
        for dp, dns, fns in os.walk(content):
            dns[:] = [d for d in dns if d not in ("build", ".gradle", "test", "integration")]
            for f in fns:
                if not f.endswith(".toml"):
                    continue
                p = os.path.join(dp, f)
                txt = open(p, encoding="utf-8", errors="replace").read()
                for blk in re.split(r"\[\[spawn\]\]", txt)[1:]:
                    n = re.search(r"npc\s*=\s*'([^']+)'", blk)
                    c = re.search(r"coords\s*=\s*'(\d+)_(\d+)_(\d+)_(\d+)_(\d+)'", blk)
                    if n and c:
                        lv, mx, mz, lx, lz = map(int, c.groups())
                        self.spawns[n.group(1)].append([mx * 64 + lx, mz * 64 + lz, lv])
                        self.spawn_files[n.group(1)].append(os.path.relpath(p, repo))

    def obj_sym(self, name):
        # Wiki plural links ([[cabbages]], [[potatoes]]) name the singular obj.
        sing = [name] + ([name[:-3], name[:-2], name[:-1]] if name.lower().endswith("es") else
                         [name[:-1]] if name.lower().endswith("s") else [])
        for n in sing:
            c = [x for x in self.obj_by_name.get(norm(n), []) if self.known["obj"] is None or x in self.known["obj"]]
            if c:
                # Same name, several objs (40 "Antique lamp"s): the quest's own (randj_lamp, soa_lamp).
                own = [x for x in c if any(h and h in x for h in getattr(self, "quest_hints", ()))]
                return sorted(own or c, key=len)[0]
        return None

    def set_quest(self, key):
        w = [x for x in key.split("_") if x not in ("the", "a", "an")]
        ini = "".join(x[0] for x in w)
        self.quest_hints = tuple(h for h in {key, "_".join(w), "".join(w), ini, ini.replace("a", "and") if "and" in w else None,
                                             "".join("and" if x == "and" else x[0] for x in w),
                                             w[0] if w and len(w[0]) >= 5 else None} if h and len(h) >= 3)

    def family(self, sym):
        """A multinpc family: the base and every child."""
        b = self.base.get(sym, sym)
        return [b] + [c for c in self.npc[b]["multinpc"] if c != "null"] if b in self.npc else [sym]


def near_qh(syms, base, tiles):
    """Squared distance from the family's nearest toml spawn to the nearest Quest Helper tile (same level)."""
    pts = [p for c in syms.family(base or "") for p in (syms.spawns.get(c) or [])]
    return min(((p[0] - t[0]) ** 2 + (p[1] - t[1]) ** 2 for p in pts for t in tiles if p[2] == t[2]), default=float("inf"))


def tsv(path):
    out = []
    if os.path.exists(path):
        for line in open(path, encoding="utf-8"):
            if line.strip() and not line.startswith("#"):
                out.append(line.rstrip("\n").split("\t"))
    return out


class QuestTables:
    def __init__(self, repo):
        q = os.path.join(repo, "tools", "quest-check")
        self.end = {r[0]: r for r in tsv(os.path.join(q, "quest_end_states.tsv"))}
        self.qh_values = {r[0]: [int(x) for x in r[1].split(",") if x.strip().lstrip("-").isdigit()]
                          for r in tsv(os.path.join(q, "qh_state_values.tsv")) if len(r) > 1}
        self.qh_steps = defaultdict(list)
        for r in tsv(os.path.join(q, "qh_steps.tsv")):
            if len(r) >= 4:
                self.qh_steps[r[0]].append(r)

    def quest_row(self, name):
        k = norm(name)
        for cand in (k, re.sub(r"^the", "", k), re.sub(r"^a", "", k), re.sub(r"quest$", "", k),
                     re.sub(r"quest$", "", re.sub(r"^the", "", k))):
            if "quest_" + cand in self.end:
                return self.end["quest_" + cand]
        for row, r in self.end.items():
            if norm(row[6:]) == k:
                return r
        return None

    def qh_key(self, name):
        k = norm(name)
        for cand in (k, re.sub(r"^the", "", k), re.sub(r"^a", "", k)):
            if cand in self.qh_values:
                return cand
        return None


def load_converter(repo):
    spec = importlib.util.spec_from_file_location("transcript_diff", os.path.join(repo, "tools", "quest-check", "transcript_diff.py"))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod.load_converter(repo)[1]


# ---------------------------------------------------------------- analysis


def snake(name):
    return re.sub(r"_+", "_", re.sub(r"[^a-z0-9]+", "_", name.lower().replace("'", "").replace("&", "and"))).strip("_")


def pascal(key):
    return "".join(p.capitalize() for p in key.split("_"))


def sections(rows):
    """Transcript rows -> [{"title", "level", "rows", "speakers", "continues"}] (both == and === heads)."""
    out = []
    for r in rows:
        depth, kind = r[0], r[1]
        if kind == "section":
            out.append({"title": r[2], "rows": [], "speakers": [], "continues": []})
            continue
        if not out:
            out.append({"title": "", "rows": [], "speakers": [], "continues": []})
        s = out[-1]
        s["rows"].append(r)
        if kind == "line" and r[2] != "Player" and r[2] not in s["speakers"]:
            s["speakers"].append(r[2])
        if kind == "cond":
            s.setdefault("conds", []).append((depth, r[2]))
        if kind == "action":
            m = re.search(r"[Cc]ontinues (?:in|at|to) (?:the )?(.+?) section", r[2])
            if m:
                under = [c for dd, c in s.get("conds", []) if dd < depth]
                s["continues"].append(m.group(1).strip())
                s.setdefault("continues_under", []).append((m.group(1).strip(), under[-1] if under else None))
    return [s for s in out if s["rows"]]


def section_npc(sec):
    m = re.search(r"\b(?:to|with|for|gives?|giving[^\n]*? to)\s+(.+?)(?:\s+(?:with|after|before|again|while|about|when|if)\b.*)?$", sec["title"])
    named = m.group(1).strip() if m else None
    if named and named.startswith("the "):
        named = named[4:]
    return named, sec["speakers"]


def guess_condition(text, sets):
    t = text.lower()
    s = next(iter(sets), None)
    # "If the player doesn't have the requirements": start = true checks [requirements]; never an item
    # predicate (carries_none:required blocked every fresh player: ASH, Lunar).
    if re.search(r"requirement|level|quest points|skills?\b", t):
        return None
    if s:
        if re.search(r"(does not|doesn't|do not|don't) have (all|every)", t):
            return f"!carries_all:{s}"
        if re.search(r"\bha(s|ve) (all|every)\b", t) or "all four" in t and "not" not in t:
            return f"carries_all:{s}"
        if re.search(r"\bha(s|ve) (some|any|at least)", t):
            return f"carries_any:{s}"
        if re.search(r"(does not|doesn't) have (any|the)", t):
            return f"carries_none:{s}"
    if re.search(r"(completed|finished) the quest|after (completing|the quest)", t):
        return "complete"
    if re.search(r"(has not|hasn't|not) started", t):
        return "not_started"
    return None


def analyse(name, args, repo, flags):
    cache = Cache()
    titles = {"page": name, "quick": name + "/Quick guide", "transcript": "Transcript:" + name,
              "journal": "Transcript:" + name + "_Journal"}
    texts = {}
    for k, t in titles.items():
        txt = cache.read(t) or cache.read(t.replace("/", " ")) or cache.read(t.replace("/", "_"))
        if txt is None and args.fetch_missing and k != "journal":
            p = cache.fetch(t)
            txt = open(p, encoding="utf-8").read() if p else None
        texts[k] = txt
        if txt is None:
            flags.append(f"source: {t} not in wiki-cache{'' if args.fetch_missing else ' (rerun with --fetch-missing)'}")
    page, quick, trans = texts["page"] or "", texts["quick"] or "", texts["transcript"] or ""
    m = re.search(r"\{\{Quest details page\|([^}|]+)", quick)
    if m and not page and norm(m.group(1)) != norm(name):
        page = cache.read(m.group(1)) or ""
    details = template(page, "Quest details") or {}
    rewards_t = template(page, "Quest rewards") or {}
    infobox = template(page, "Infobox Quest") or {}

    load_built(repo)
    syms = Symbols(repo)
    tables = QuestTables(repo)
    convert = load_converter(repo)
    rows = convert(trans) if trans else []
    secs = sections(rows)

    d = OrderedDict()
    key = args.key or snake(name)
    d["key"], d["name"], d["wiki_page"] = key, name, name.replace(" ", "_")
    syms.set_quest(key)
    row = tables.quest_row(name)
    if row:
        kind, var = row[2].split(":", 1)
        d["var_kind"], d["var"], d["complete"], d["list_row"] = kind, var, int(row[3]), row[0]
    else:
        flags.append("quest: no quest_end_states.tsv row (progress var + complete unknown)")
    d["qh"] = tables.qh_key(name)
    if not d["qh"]:
        flags.append("qh: no Quest Helper key in qh_state_values.tsv")
    qh_vals = tables.qh_values.get(d["qh"], [])
    d["qh_values"] = qh_vals
    started = next((v for v in qh_vals if v > 0), 1)

    # Quest points: rewards template, else infobox.
    qp = rewards_t.get("qp") or infobox.get("qp")
    d["quest_points"] = int(re.sub(r"\D", "", qp)) if qp and re.sub(r"\D", "", qp) else None
    if d["quest_points"] is None:
        flags.append("rewards: quest points not found")

    # Requirements.
    req = details.get("requirements", "")
    qnames = {norm(q["page_name"]): q["page_name"]
              for q in json.load(open(os.path.join(WIKI, "quest_bucket.json"), encoding="utf-8"))["bucket"]}
    d["req_quests"] = [qnames[norm(l)] for l in links(req) if norm(l) in qnames and norm(l) != norm(name)]
    d["req_skills"] = []
    for line in req.splitlines():
        for m in re.finditer(r"\{\{SCP\|([A-Za-z]+)\|(\d+)([^}]*)\}\}", line):
            stat = STAT_ALIAS.get(m.group(1).lower(), m.group(1).lower())
            if stat in ("quest", "combat"):
                continue
            boost = not re.search(r"not boostable|boostable\s*=\s*no|\{\{Boostable\|no", line + m.group(3), re.I)
            d["req_skills"].append({"stat": stat, "level": int(m.group(2)), "boostable": boost})
        m = re.search(r"\{\{SCP\|Combat\|(\d+)", line)
        if m:
            d["req_combat"] = int(m.group(1))
        m = re.search(r"(\d+)\s*\[*quest points?", line, re.I) or re.search(r"\{\{SCP\|Quest\|(\d+)", line)
        if m:
            d["req_qp"] = int(m.group(1))

    # Items: Quest details "items" + Quest Helper item lists.
    item_syms, unresolved = [], []
    for l in links(re.sub(r"\([^()]*\)", "", details.get("items", ""))):  # "(not [[half a redberry pie]])"
        s = syms.obj_sym(l)
        if s:
            item_syms.append(s)
            continue
        # "Any [[pickaxe]]" (Knight's Sword): no obj is named "Pickaxe"; take the first tier ("Bronze pickaxe").
        tiers = [x for x in syms.obj if (syms.known["obj"] is None or x in syms.known["obj"])
                 and re.fullmatch(r"(bronze|iron|steel|black|mithril|adamant|rune|dragon) " + re.escape(l.lower().rstrip("s")),
                                  (syms.obj[x].get("name") or "").lower())]
        if tiers:
            pick_t = next((x for x in tiers if syms.obj[x]["name"].lower().startswith("bronze")), sorted(tiers, key=len)[0])
            item_syms.append(pick_t)
            flags.append(f"items: Wiki [[{l}]] (any tier) -> {pick_t}; a person decides whether the spec needs carries_any over all tiers")
        elif not re.search(r"coins?|GP|experience", l, re.I):
            unresolved.append(l)
    for r in tables.qh_steps.get(d["qh"], []):
        if len(r) > 7 and r[7]:
            for s in r[7].split(","):
                if s in syms.obj and s not in item_syms:
                    item_syms.append(s)
    # Wiki order: first mention in the transcript / Quick guide (full name, else its first word).
    hay = (trans + "\n" + quick).lower()

    def first_mention(s):
        n = syms.obj[s]["name"].lower()
        i = hay.find(n)
        m = re.search(r"\b" + re.escape(n.split()[0]) + r"\b", hay)
        return min(i if i >= 0 else len(hay), m.start() if m else len(hay))

    item_syms.sort(key=first_mention)
    d["items"] = item_syms
    for u in unresolved:
        flags.append(f"items: Wiki item [[{u}]] has no cache obj (never add/edit a cache type; world decides)")

    # NPCs: transcript speakers + section titles + Transcript list + Quick guide checklist links.
    tlist = template(trans, "Transcript list") or {}
    speakers = OrderedDict()
    for s in secs:
        named, sp = section_npc(s)
        # "'Eagle-eye' Shultz or 'Beefy' Burns" / "X and Y": each name on its own.
        parts = [p.strip() for p in re.split(r"\s+(?:or|and)\s+|,\s*", named or s["title"]) if p.strip()]
        for n in sp + ([named] if named else []) + [p for p in parts if norm(p) in syms.npc_by_name]:
            if n and norm(n) in syms.npc_by_name and s["title"] not in speakers.setdefault(n, []):
                speakers[n].append(s["title"])
    for v in tlist.values():
        if norm(v) in syms.npc_by_name:
            speakers.setdefault(v, [])
    guide_npcs = []
    for blk in re.findall(r"\{\{Checklist\|(.*?)\n\}\}", quick, re.S) or [quick]:
        for l in links(blk):
            if norm(l) in syms.npc_by_name and l not in guide_npcs and not syms.obj_sym(l):
                guide_npcs.append(l)
    qh_npcs = {}
    for r in tables.qh_steps.get(d["qh"], []):
        if r[3] == "NpcStep" and r[4]:
            for s in r[4].split(","):
                qh_npcs.setdefault(s, (r[1], r[5] if len(r) > 5 else ""))

    # One entry per name whatever its case ("fallen man" link vs "Fallen Man" speaker: Dream Mentor);
    # the capitalised spelling wins.
    canon = OrderedDict()
    for n in list(speakers) + guide_npcs:
        k = norm(n)
        if k not in canon or (canon[k] == canon[k].lower() and n != n.lower()):
            canon[k] = n
    merged = OrderedDict()
    for n, ts in speakers.items():
        for t in ts:
            if t not in merged.setdefault(canon[norm(n)], []):
                merged[canon[norm(n)]].append(t)
    speakers = merged
    guide_npcs = list(OrderedDict.fromkeys(canon[norm(g)] for g in guide_npcs))
    npcs = OrderedDict()
    for n in list(speakers) + [g for g in guide_npcs if g not in speakers]:
        cands = syms.npc_by_name[norm(n)]
        fams = OrderedDict()
        for c in cands:
            fams.setdefault(syms.base.get(c, c), []).append(c)
        # Family first (all candidates, Talk-to or not: Lunar's "Me" is a fight npc, and a DT2 "Me" has
        # Talk-to): Quest Helper's family, then the quest's own sym prefix (lunar_*), then a toml spawn.
        qh_fams = [b for b, cs in fams.items() if any(c in qh_npcs for c in syms.family(b))]
        # Several Quest Helper families (king_roald_cutscene + king_roald): the one with Talk-to.
        pick = next((b for b in qh_fams if any(any(o.lower() == "talk-to" for o in syms.npc[c]["ops"])
                                                   for c in syms.family(b) if c in syms.npc)), qh_fams[0] if qh_fams else None)
        if pick is None and len(fams) > 1:
            prefixes = {s_.split("_")[0] for s_ in qh_npcs} | {key.split("_")[0]}
            own = [b for b in fams if any(c.split("_")[0] in prefixes for c in syms.family(b))]
            if len(own) == 1:
                pick = own[0]
        if pick is None:
            talkable = [b for b, cs in fams.items() if any(any(o.lower() == "talk-to" for o in syms.npc[c]["ops"]) for c in cs)]
            if talkable and len(talkable) < len(fams):
                fams = OrderedDict((b, fams[b]) for b in talkable)
        if pick is None:
            spawned = [b for b in fams if any(syms.spawns.get(c) for c in syms.family(b))]
            pick = spawned[0] if spawned else next(iter(fams), None)
            # Several spawned variants (Dark wizard: Varrock vs Zeah dock): the one nearest the quest's
            # Quest Helper tiles, not the first in sym order.
            qtiles = [tuple(map(int, m.groups())) for _, t in qh_npcs.values()
                      for m in [re.match(r"(\d+),(\d+),(\d+)", t or "")] if m]
            if len(spawned) > 1 and qtiles:
                pick = min(spawned, key=lambda b: near_qh(syms, b, qtiles))
            if len(spawned) > 1:
                flags.append(f"npc {n}: several spawned families {spawned}; took {pick}")
        talk = [c for c in fams.get(pick, []) if any(o.lower() == "talk-to" for o in syms.npc[c]["ops"])] or fams.get(pick, [])
        spawn_sym, at = None, None
        for c in [s for s in talk if s in qh_npcs] + syms.family(pick or ""):
            if syms.spawns.get(c):
                spawn_sym, at = c, syms.spawns[c]
                break
        # A spawn nowhere near the quest (Zeah dock wizard for Demon Slayer) is the wrong npc: no npc_at.
        qt = [tuple(map(int, m.groups())) for _, t in qh_npcs.values() for m in [re.match(r"(\d+),(\d+),(\d+)", t or "")] if m]
        if at and qt and not any(c in qh_npcs for c in syms.family(pick or "")) and near_qh(syms, pick, qt) > 150 ** 2:
            flags.append(f"npc {n}: nearest spawn of {pick} is >150 tiles from every Quest Helper tile; no npc_at (world: spawn or TempSpawns)")
            spawn_sym, at = None, None
        own_page =cache.path("Transcript:" + n) is not None
        speaks = n in speakers and any(norm(n) in {norm(x) for x in s["speakers"]} for s in secs)
        entry = {"name": n, "syms": talk, "base": pick, "spawned_as": spawn_sym, "spawns": at or [],
                 "sections": speakers.get(n, []), "speaks_in_quest_transcript": speaks,
                 "own_transcript": own_page, "in_quick_guide": n in guide_npcs}
        # Test key: the child Quest Helper names, else the first Talk-to child.
        entry["test_sym"] = next((c for c in talk if c in qh_npcs), talk[0] if talk else None)
        if entry["test_sym"] in qh_npcs and qh_npcs[entry["test_sym"]][1]:
            c = re.match(r"(\d+),(\d+),(\d+)", qh_npcs[entry["test_sym"]][1])
            if c:
                entry["qh_at"] = [int(v) for v in c.groups()]
        npcs[n] = entry
        if not talk:
            flags.append(f"npc {n}: no cache npc with that name (never add/edit a cache type; world decides)")
        entry["talks"] = any(any(o.lower() == "talk-to" for o in syms.npc[c]["ops"]) for c in talk)
        if not entry["talks"]:
            entry["syms"] = []
            entry["other"] = talk
            flags.append(f"npc {n}: no Talk-to op ({', '.join(talk[:3])}); fight/loc-side npc, not a [[talk]] block")
        elif not speaks and not own_page:
            flags.append(f"FLAG npc {n}: no Wiki transcript (not in Transcript:{name}, no Transcript:{n}); never a silent talk")
        if not at:
            flags.append(f"npc {n}: no toml spawn for {pick} or its multinpc children (TempSpawns or a spawn needed)")
        elif len(at) > 1:
            flags.append(f"npc {n}: {len(at)} toml spawns for {spawn_sym}; test uses the first {at[0]}")
        if at and entry.get("qh_at") and (abs(at[0][0] - entry["qh_at"][0]) > 12 or abs(at[0][1] - entry["qh_at"][1]) > 12 or at[0][2] != entry["qh_at"][2]):
            flags.append(f"npc {n}: toml spawn {at[0]} vs Quest Helper {entry['qh_at']} (>12 tiles or other level)")
    d["npcs"] = list(npcs.values())

    # Rewards.
    rlines, rxp, ritems, runlocks = [], [], [], []
    in_unlocks = False
    for line in rewards_t.get("rewards", "").splitlines():
        if re.match(r"\s*'*unlocks?'*\s*:", line, re.I):
            in_unlocks = True  # Wiki "Unlocks:" list: documentation, not scroll lines
            continue
        if not line.strip().startswith("*"):
            continue
        if in_unlocks:
            runlocks.append(plain(line))
            continue
        # "Access to [[Lunar Isle]]" names a place, never a reward item.
        if re.match(r"\s*\*\s*(access|ability|the ability|use of|permission)\b", line, re.I):
            txt = plain(line)
            rlines.append(txt[:1].upper() + txt[1:])
            continue
        for m in re.finditer(r"\{\{SCP\|([A-Za-z]+)\|([\d,]+)", line):
            stat = STAT_ALIAS.get(m.group(1).lower(), m.group(1).lower())
            if stat in STATS:
                amt = int(m.group(2).replace(",", ""))
                rxp.append({"stat": stat, "amount": amt})
                rlines.append(f"{amt:,} {m.group(1).capitalize()} XP".replace(",", ","))
        if re.search(r"\{\{SCP\|[A-Za-z]+\|[\d,]+", line) and re.search(r"experience", line, re.I) and not re.sub(r"\{\{[^}]*\}\}|\[\[[^\]]*\]\]|\W", "", line.replace("experience", "")):
            continue
        if re.search(r"\{\{SCP\|", line):
            continue
        txt = plain(line)
        if re.search(r"quest points?", txt, re.I):
            continue
        line_item = None
        # Parenthetical notes are not rewards: "(... from Sir Prysin for a fee of 500 [[coins]].)" (Demon Slayer).
        item_part = re.sub(r"\([^()]*\)", "", line)
        for l in links(item_part):
            s = syms.obj_sym(l)
            if s and s not in [i["obj"] for i in ritems]:
                m = re.search(r"(\d+)\s*(?:x\s*)?\[\[" + re.escape(l), item_part)
                ritems.append({"obj": s, "count": int(m.group(1)) if m else 1})
                line_item = line_item or (f"{m.group(1)} x {l}" if m and int(m.group(1)) > 1 else l)
        if line_item and len(txt) > 60:
            # A long item line ("Dwarven helmet - equip this ...") shows as the item on the scroll; the rest is notes.
            runlocks.append(txt)
            txt = line_item
        if ritems and re.match(r"(the|an?) ", txt, re.I):
            txt = re.sub(r"^(the|an?) ", "", txt, flags=re.I)
        txt = txt[:1].upper() + txt[1:]
        if len(txt) > 60 or re.match(r"(after|players? can|this|note)", txt, re.I):
            runlocks.append(txt)
        else:
            rlines.append(txt)
    d["rewards"] = {"lines": rlines, "xp": rxp, "items": ritems, "unlocks": runlocks}
    d["scroll_obj"] = ritems[0]["obj"] if ritems else None
    if not d["scroll_obj"]:
        kroot = os.path.join(repo, "content", "quests", "src", "main", "kotlin")
        want = norm(name)
        for dp, _, fns in os.walk(kroot):
            for f in fns:
                if not f.endswith(".kt"):
                    continue
                txt = open(os.path.join(dp, f), encoding="utf-8", errors="replace").read()
                m = re.search(r'name\s*=\s*"([^"]+)"[\s\S]{0,600}?scrollObj\s*=\s*\{\s*\w+\.(\w+)\s*\}', txt)
                if m and norm(m.group(1)) == want:
                    # The ref property's find("sym") (same package), not the property name.
                    prop, sym = m.group(2), None
                    for g in [os.path.join(dp, x) for x in os.listdir(dp) if x.endswith(".kt")]:
                        fm = re.search(r"\bval\s+" + re.escape(prop) + r"\s*=\s*find\(\s*\"([^\"]+)\"", open(g, encoding="utf-8", errors="replace").read())
                        if fm:
                            sym = fm.group(1)
                            break
                    d["scroll_obj"] = sym or prop
                    flags.append(f"rewards: scroll_obj {d['scroll_obj']} taken from {f} (existing QuestDef)")
                    break
            if d["scroll_obj"]:
                break
    if not d["scroll_obj"]:
        flags.append("rewards: scroll_obj unknown (no reward item); pick the reward scroll's model obj")

    # Talk rules.
    referenced = {c for s in secs for c in s["continues"]}
    set_name = None
    if item_syms:
        lasts = {syms.obj[s]["name"].split()[-1].lower() for s in item_syms}
        set_name = (lasts.pop() + "s") if len(lasts) == 1 else "required"
        set_name = re.sub(r"[^a-z0-9_]", "_", set_name)
    d["sets"] = {set_name: item_syms} if set_name else {}
    groups = []
    start_npc, start_section = None, None
    for s_ in secs:
        if any(r[1] == "select" and re.search(r"start (the )?.*quest\?", r[2], re.I) for r in s_["rows"]):
            named, _ = section_npc(s_)
            cands = [n for n, e in npcs.items() if e["syms"] and s_["title"] in e["sections"]]
            pick = next((n for n in cands if named and norm(n) == norm(named)), cands[0] if cands else None)
            if pick:
                start_npc, start_section = pick, s_["title"]
                break
    if start_npc is None:
        # Quest Helper's state-0 npc before the Quest details link: "[[Cyrisus|fallen man]]" links the
        # npc's later name (Dream Mentor starts at the unconscious fallen man).
        zero = [s_ for s_, (st_, _) in qh_npcs.items() if st_ == "0"]
        start_npc = next((n for n, e in npcs.items() if set(e["syms"]) & set(zero)), None)
    if start_npc is None:
        start_txt = details.get("start", "")
        shown = [m.group(2) or m.group(1) for m in re.finditer(r"\[\[([^\]|]+)(?:\|([^\]]+))?\]\]", start_txt)]
        for l in shown + links(start_txt):
            hit = next((n for n in npcs if norm(n) == norm(l) and npcs[n]["syms"]), None)
            if hit:
                start_npc = hit
                break
    if start_npc is None:
        zero = [s_ for s_, (st_, _) in qh_npcs.items() if st_ in ("0", "-")]
        start_npc = next((n for n, e in npcs.items() if set(e["syms"]) & set(zero)), None)
    if start_npc is None:
        flags.append("talk: no start npc found (no 'Start the quest?' select, Quest details link or QH state-0 npc)")
    for n, e in npcs.items():
        if not e["syms"]:
            continue
        rules = []
        for t in e["sections"]:
            s = next(x for x in secs if x["title"] == t)
            if t in referenced and not any(r for r in s["rows"] if r[1] == "option"):
                continue
            rule = OrderedDict(section=t)
            low = t.lower()
            if n == start_npc and (t == start_section if start_section else (not rules and not re.search(r"after|complet", t, re.I))):
                rule["when"] = ["state=0"]
            elif re.search(r"after (the quest|completing|completion)|post-quest|post quest", low):
                rule["when"] = ["complete"]
            elif re.search(r"\b(giving|give|hand|return|finish)", low) and set_name:
                rule["when"] = [f"state={started}", f"carries_all:{set_name}"]
            elif re.search(r"\b(no|without) ", low) and set_name:
                rule["when"] = [f"state={started}"]
            elif re.search(r"\b(some|part|few)\b", low) and set_name:
                rule["when"] = [f"state={started}", f"carries_any:{set_name}"]
            else:
                rule["when"] = ["started"]
            rule["guess"] = True
            for c, cond in s.get("continues_under", []):
                done = ["complete"] if re.search(r"complete|finish|reward", c, re.I) else []
                if cond is None:
                    take = [f"take_all:{set_name}"] if set_name and done and any(f"carries_all:{set_name}" in w for w in rule["when"]) else []
                    rule.setdefault("then", []).extend(take + [f"section:{c}"] + done)
                else:
                    pred = guess_condition(cond, d["sets"]) or "TODO"
                    take = [f"take_all:{set_name}"] if set_name and done and pred == f"carries_all:{set_name}" else []
                    st_now = f"state={started}" if rule["when"] == ["state=0"] else None
                    rule.setdefault("after", []).append({"if": ([st_now] if st_now else []) + [pred], "do": take + [f"section:{c}"] + done})
            rules.append(rule)
        # Most specific first: carries_all, carries_any, bare state, started, complete last.
        order = lambda r: (0 if r["when"] == ["state=0"] else 1 if any("carries_all" in w for w in r["when"]) else
                           2 if any("carries_any" in w for w in r["when"]) else 3 if r["when"][0].startswith("state=") else
                           5 if r["when"] == ["complete"] else 4)
        rules.sort(key=order)
        # A lone rule may run unconditioned only on the quest's own npc: a world/shop npc (Mama
        # La'Fiette, Cabin Fever) with when = [] would own its Talk-to forever.
        if len(rules) == 1 and rules[0]["when"] == ["started"] and \
                any(h in s_ for s_ in e["syms"] for h in getattr(syms, "quest_hints", ())):
            rules[0]["when"] = []
        if n == start_npc and not any(r["when"] == ["complete"] for r in rules):
            flags.append(f"talk {n}: no post-quest section in the transcript; add an authored line (schema: authored, post-quest only)")
        conds, opts = OrderedDict(), OrderedDict()
        for t in e["sections"]:
            s = next(x for x in secs if x["title"] == t)
            last_select = None
            for r in s["rows"]:
                if r[1] == "select":
                    last_select = r[2]
                elif r[1] == "cond":
                    g = guess_condition(r[2], d["sets"])
                    conds[r[2]] = g
                    if g is None:
                        flags.append(f"talk {n}: condition with no predicate: \"{r[2]}\" (section {t})")
                elif r[1] == "option" and last_select and re.search(r"start (the )?.*quest\?", last_select, re.I) and r[2].lower().startswith("yes"):
                    opts[r[2]] = [f"set_state:{started}"]
        # No "Start the quest?" select (Cabin Fever: "will ye stand by yer word?"): the start section's
        # last "Yes..." option is the commitment that starts the quest.
        if n == start_npc and not opts:
            st_rule = next((r for r in rules if r["when"] == ["state=0"]), None)
            if st_rule:
                s = next(x for x in secs if x["title"] == st_rule["section"])
                yes = [r[2] for r in s["rows"] if r[1] == "option" and r[2].lower().startswith("yes")]
                if yes:
                    opts[yes[-1]] = [f"set_state:{started}"]
                    flags.append(f"talk {n}: no 'Start the quest?' select; start option guessed = \"{yes[-1]}\"")
        groups.append({"npc": n, "syms": e["syms"], "rules": rules, "conditions": conds, "options": opts,
                       "use_items": set_name if set_name and any(any("carries" in w for w in r["when"]) for r in rules) else None})
        if not rules:
            flags.append(f"talk {n}: no transcript section names or quotes this npc; needs sections by hand")
    # Two Wiki names on one cache family (e.g. two scribes) must be ONE talk block: two blocks would
    # register two Talk-to handlers for one npc (boot crash).
    merged = OrderedDict()
    for g in groups:
        k = tuple(sorted(g["syms"]))
        if k not in merged:
            merged[k] = g
            continue
        m = merged[k]
        flags.append(f"talk {g['npc']}: same npcs as {m['npc']} {list(k)}; merged into one block")
        have = {r["section"] for r in m["rules"]}
        m["rules"] += [r for r in g["rules"] if r["section"] not in have]
        m["conditions"].update(g["conditions"])
        m["options"].update(g["options"])
        m["use_items"] = m["use_items"] or g["use_items"]
    groups = list(merged.values())
    d["talk"] = groups
    # G6: a {{mes}} in a section the rule runs becomes a mes: action right after it.
    mes = section_mes(trans)

    def with_mes(acts):
        out = []
        for a in acts:
            out.append(a)
            if a.startswith("section:"):
                out += [f"mes:{m}" for m in mes.get(a[8:], []) if f"mes:{m}" not in acts]
        return out
    for g in groups:
        for r in g["rules"]:
            if r.get("then"):
                r["then"] = with_mes(r["then"])
            if r.get("section") in mes:
                r["then"] = [f"mes:{m}" for m in mes[r["section"]]] + [a for a in r.get("then", []) if not a.startswith("mes:")]
            for af in r.get("after", []):
                af["do"] = with_mes(af["do"])
    d["unused_sections"] = [s["title"] for s in secs if not any(s["title"] in g_n["sections"] for g_n in d["npcs"]) and s["title"] not in referenced]
    for t in d["unused_sections"]:
        flags.append(f"transcript: section \"{t}\" not tied to an npc (object/cutscene/hook?)")

    st = npcs.get(start_npc) if start_npc else next(iter(npcs.values()), None)
    d["test_start"] = (st.get("spawns") or [None])[0] if st else None
    if st and st.get("qh_at") and d["test_start"]:
        d["test_start"] = st["qh_at"] if st["qh_at"][2] == d["test_start"][2] else d["test_start"]
    m = re.search(r"\|startmap\s*=\s*(\d+),(\d+)(?:,(\d+))?", page)
    d["startmap"] = [int(m.group(1)), int(m.group(2)), int(m.group(3) or 0)] if m else None
    d["dialogue"] = key
    d["_rows"] = rows
    d["_section_titles"] = [x["title"] for x in secs]
    d["_start_text"], d["_start_npc"] = details.get("start", ""), start_npc
    d["_difficulty"], d["_length"] = details.get("difficulty", ""), details.get("length", "")
    d["_qh_steps"] = tables.qh_steps.get(d["qh"], [])
    # An existing quest package (a .dialogue from Transcript:<Quest>) names the package + dialogue.
    qroot = os.path.join(repo, "content", "quests", "src", "main", "resources", "org", "rsmod", "content", "quests")
    for dp, _, fns in os.walk(qroot):
        for f in fns:
            if f.endswith(".dialogue"):
                with open(os.path.join(dp, f), encoding="utf-8") as fh:
                    first = fh.readline()
                if f'"Transcript:{name}"' in first:
                    d["dialogue"], d["pkg"] = f[:-9], os.path.relpath(dp, qroot).replace(os.sep, ".")
                    flags.append(f"existing: {os.path.relpath(os.path.join(dp, f), repo)} already exists; the anchor replaces that package's quest script (world)")
    # A talk npc another script already binds would be a second op handler (boot crash): flag, drop the block.
    import subprocess
    for g in list(d["talk"]):
        hits = []
        for s_ in g["syms"]:
            try:
                out = subprocess.run(["git", "grep", "-l", "-F", f'find("{s_}"', "--", "*.kt"], cwd=repo,
                                     capture_output=True, text=True, timeout=60).stdout.split()
            except Exception:
                out = []
            hits += [h for h in out if d.get("pkg", key.replace("_", "")) not in h.replace("/", ".")]
        if hits:
            if SCHEMA_VERSION >= 3:
                flags.append(f"shared npc: talk {g['npc']} {g['syms']} also used by {sorted(set(hits))[:3]} (v3 QuestTalk menu; keep its when tight)")
            elif getattr(args, "golden", False):
                flags.append(f"bound: talk {g['npc']} {g['syms']} already referenced by {sorted(set(hits))[:3]} (golden: block kept)")
            else:
                flags.append(f"bound: talk {g['npc']} {g['syms']} already referenced by {sorted(set(hits))[:3]}; block dropped (check for a second Talk-to handler)")
                d["talk"].remove(g)
    targets_from_qh(d, syms, tables, repo, flags, golden=getattr(args, "golden", False))
    d["sources"] = {k: (os.path.relpath(Cache().path(t), WIKI) if Cache().path(t) else None) for k, t in titles.items()} if False else None
    return d


# ---------------------------------------------------------------- journal (landmine: a line per stage)

JSTOP = {"with", "from", "that", "this", "into", "then", "them", "they", "your", "have", "will", "there", "their",
         "make", "sure", "need", "back", "once", "when", "where", "which", "some", "more", "also", "about", "after",
         "before", "quest", "talk", "again", "other", "just", "here", "near", "north", "south", "east", "west",
         "inside", "outside", "using", "used", "should", "until", "over", "each", "very", "down", "room", "floor"}
JOURNALS = os.path.join("content", "quests", "src", "main", "resources", "org", "rsmod", "content", "quests", "framework", "journals")


def _jtokens(t):
    t = re.sub(r"<[^>]+>", " ", t)
    return {w.rstrip("s") for w in re.findall(r"[a-z]{4,}", t.lower()) if w not in JSTOP}


def pin_journal(d, repo, flags, minimum=0.25):
    """The quest's framework .journal with every step pinned to a Quest Helper value in 1..complete-1
    (journal_pins.py's non-decreasing best match) and the 'before' text filled from Quest details when
    the file has none. Returns (file name, text) or None. Never touches the repo copy."""
    row = d.get("list_row") or ("quest_" + re.sub(r"[^a-z]", "", d["name"].lower()))
    path = os.path.join(repo, JOURNALS, row + ".journal")
    if not os.path.exists(path):
        flags.append(f"journal: no {row}.journal in the repo (run tools/quests/journals_from_wiki.py; world)")
        return None
    lines = open(path, encoding="utf-8").read().split("\n")
    complete = d.get("complete")
    by = defaultdict(list)
    for r in d.get("_qh_steps", []):
        if r[1].isdigit() and len(r) > 6:
            by[int(r[1])].append(r[6])
    values = sorted(v for v in by if v > 0 and (complete is None or v < complete))
    steps = []
    for i, ln in enumerate(lines):
        if ln.startswith("step\t"):
            steps.append([i, []])
        elif ln.startswith("line\t") and steps:
            text = ln.split("\t", 1)[1]
            if text.strip() and "<str>" not in text:
                steps[-1][1].append(text)
    if steps and values:
        qtok = {v: _jtokens(" ".join(by[v])) for v in values}
        score = []
        for _, new in steps:
            jt = _jtokens(" ".join(new))
            # Coverage of the journal step + precision against the Quest Helper value (equal weight:
            # a later value's text often contains the earlier one's, Cabin Fever 30 ⊃ 10).
            score.append([(len(jt & qtok[v]) / len(jt) + len(jt & qtok[v]) / max(1, len(qtok[v]))) if jt else 0.0
                          for v in values])
        n, m = len(steps), len(values)
        best = [[0.0] * m for _ in range(n)]
        back = [[0] * m for _ in range(n)]
        best[0] = list(score[0])
        for i in range(1, n):
            run, arg = best[i - 1][0], 0
            for j in range(m):
                if best[i - 1][j] > run:
                    run, arg = best[i - 1][j], j
                best[i][j] = run + score[i][j]
                back[i][j] = arg
        j = max(range(m), key=lambda x: best[n - 1][x])
        chosen = [0] * n
        for i in range(n - 1, -1, -1):
            chosen[i] = j
            j = back[i][j]
        weak = []
        # Existing pins that leave the start stage uncovered (Cabin Fever: first 15 steps all 30, start = 10)
        # are re-pinned from the match too; a person reviews (world owns the repo journal).
        started = next((v for v in d.get("qh_values", []) if v > 0), values[0])
        pins = [lines[r].split("\t")[2] for r, _ in steps]
        nums = [int(p) for p in pins if p.isdigit()]
        repin = bool(nums) and started not in nums and started < min(nums)
        if repin:
            flags.append(f"journal: repo pins leave start stage {started} with no step (lowest pin {min(nums)}); "
                         f"re-pinned all steps from Quest Helper text (world reviews the repo journal)")
        for i, (rowi, _) in enumerate(steps):
            parts = lines[rowi].split("\t")
            if parts[2] in ("-", "") or repin:
                parts[2] = str(values[chosen[i]])
                lines[rowi] = "\t".join(parts)
                if score[i][chosen[i]] < minimum:
                    weak.append(i + 1)
        if weak:
            flags.append(f"journal: steps {weak} pinned on a weak Quest Helper match (<{minimum:.0%}); a person checks them")
    elif steps:
        flags.append("journal: no Quest Helper values to pin steps to (person)")
    if not any(ln.startswith("before\t") for ln in lines):
        start = plain(d.get("_start_text", "")) or f"I can start this quest by talking to {d.get('_start_npc') or '?'}."
        before = [f"before\t<col=000080>{start}</col>", "before\t"]
        for label, val in (("Difficulty:", d.get("_difficulty")), ("Length:", d.get("_length"))):
            if val:
                before += [f"before\t<col=000080>{label}</col>", f"before\t<col=800000>{plain(val)}</col>"]
        lines[1:1] = before
        flags.append("journal: 'before' text was missing; filled from Quest details (check wording)")
    return row + ".journal", "\n".join(lines)


# ---------------------------------------------------------------- emitters


def q(s):
    return json.dumps(s, ensure_ascii=False)


def arr(xs):
    return "[" + ", ".join(q(x) if isinstance(x, str) else str(x) for x in xs) + "]"


TRANSPORT = re.compile(r"stair|staircase|ladder(?!.*manhole)|trapdoor_?up", re.I)


def kotlin_refs(repo, sym, own_pkg):
    """Kotlin files outside the quest's package that find("sym") (a second op handler = boot crash)."""
    import subprocess
    try:
        out = subprocess.run(["git", "grep", "-l", "-F", f'find("{sym}"', "--", "*.kt"], cwd=repo,
                             capture_output=True, text=True, timeout=60).stdout.split()
    except Exception:
        out = []
    return [h for h in out if own_pkg not in h.replace("/", ".")]


def targets_from_qh(d, syms, tables, repo, flags, golden=False):
    """G4 (checker 12-08): a spec names the target of every loc / kill / use step (the grader's
    missing_step gate). From Quest Helper's ObjectStep / NpcStep rows: [[interact]] (op or use) per
    quest loc, [[spawns]] per kill target. Rules carry the Quest Helper state only: world adds the
    then/hook. A target another script already binds, or a generic transport, is flagged and
    commented out (two op handlers = boot crash) except in --golden, where specs are fixtures."""
    own = d.get("pkg") or d["key"].replace("_", "")
    inter, spawns, seen = [], [], set()
    for r in tables.qh_steps.get(d.get("qh"), []):
        if len(r) < 7:
            continue
        st, typ, tgt, at, text = r[1], r[3], r[4], r[5], r[6]
        objs = [x for x in (r[7].split(",") if len(r) > 7 and r[7] else []) if x in syms.obj]
        when = [f"state={st}"] if st.isdigit() else ["started"]
        m = re.match(r"(\d+),(\d+),(\d+)", at or "")
        tile = [int(m.group(1)), int(m.group(2)), int(m.group(3))] if m else None
        if typ == "ObjectStep":
            locs = [x for x in tgt.split(",") if x and (syms.known["loc"] is None or x in syms.known["loc"])]
            if not locs or (TRANSPORT.search(locs[0]) and not re.search(r"manhole", locs[0])):
                continue
            loc = locs[0]
            ops = [o for o in syms.loc.get(loc, {}).get("ops", []) if o and o != "null"]
            if re.match(r"\s*use\b", text, re.I) and objs:
                how = ("use", objs[0])
            else:
                verb = (re.findall(r"[a-z]+", text.lower()) or [""])[0]
                words = set(re.findall(r"[a-z]+", text.lower()))
                op = next((o for o in ops if o.lower().split("-")[0] == verb), None) or \
                    next((o for o in ops if set(re.findall(r"[a-z]+", o.lower())) & words), None) or (ops[0] if ops else None)
                if not op:
                    continue
                how = ("op", op)
            k = (loc, how)
            if k in seen:
                continue
            seen.add(k)
            refs = kotlin_refs(repo, loc, own)
            inter.append({"loc": loc, "how": how, "when": when, "qh": r[2], "text": text, "refs": refs,
                          "live": golden or not refs})
            if refs:
                flags.append(f"interact {loc} {how[1]}: already referenced by {refs[:3]} "
                             f"({'golden: kept' if golden else 'commented out; world decides (second handler = boot crash)'})")
        elif typ == "NpcStep" and re.match(r"\s*(kill|defeat|fight|slay)\b", text, re.I) and tgt:
            npc = next((x for x in tgt.split(",") if x in syms.npc and (syms.known["npc"] is None or x in syms.known["npc"])), None)
            if not npc or not tile or npc in [x["npc"] for x in spawns]:
                continue
            near = [p for c in syms.family(npc) for p in syms.spawns.get(c, [])
                    if p[2] == tile[2] and abs(p[0] - tile[0]) <= 20 and abs(p[1] - tile[1]) <= 20]
            spawns.append({"key": npc, "npc": npc, "at": tile, "when": when, "qh": r[2], "text": text,
                           "live": golden or not near})
            if near:
                flags.append(f"spawns {npc}: a toml spawn already stands within 20 tiles of {tile}; "
                             f"{'golden: kept' if golden else 'commented out (world: kill step uses the world spawn)'}")
    d["interacts"], d["kill_spawns"] = inter, spawns
    if inter or spawns:
        flags.append(f"targets: {len(inter)} [[interact]] + {len(spawns)} [[spawns]] from Quest Helper steps; rules carry the "
                     f"state only (world adds then/hook)")


def journal_overrides(d, journal):
    """G6: two journal steps pinned to one value (Imp Catcher: 'find the beads', then 'bring them
    back', both state 1) are told apart by what the player carries: the later step shows once a
    talk rule's carries_all set at that state holds. [[journal]] { when, step }."""
    pins = []
    for ln in journal.split("\n"):
        if ln.startswith("step\t"):
            c = ln.split("\t")
            if len(c) > 2 and c[1].isdigit() and c[2].isdigit():
                pins.append((int(c[1]), int(c[2])))
    out = []
    for v in sorted({p for _, p in pins}):
        steps = [n for n, p in pins if p == v]
        if len(steps) < 2:
            continue
        sets = OrderedDict()
        for g in d.get("talk", []):
            for r in g["rules"]:
                w = r.get("when", [])
                if f"state={v}" in w:
                    for x in w:
                        if x.startswith("carries_all:"):
                            sets[x] = True
        if len(sets) == 1:
            out.append({"when": [f"state={v}", next(iter(sets))], "step": steps[-1]})
    return out


def emit_toml(d, flags):
    """The spec draft. Fail-closed (QUEST_SCHEMA "Built so far"): anything outside the built vocabulary
    is written as a "# NOT BUILT" comment and flagged for world, never emitted live."""
    o = [f"# {d['name']}: DRAFT generated by rsmod-build-scripts/quest_spec_gen.py from the OSRS Wiki (wiki-cache).",
         f"# Lines marked \"{GUESS}\" are the generator's reading of the transcript; a person confirms them.",
         f"# Flags: see {d['key']}.flags.txt.", "", f"schema_version = {SCHEMA_VERSION}", "", "[quest]"]
    o += [f"key = {q(d['key'])}", f"name = {q(d['name'])}", f"wiki_page = {q(d['wiki_page'])}"]
    if d.get("var"):
        o.append(f"{d['var_kind']} = {q(d['var'])}")
        o.append(f"complete = {d['complete']}")
    else:
        o.append('varp = "TODO"  # no quest_end_states.tsv row')
    if d["quest_points"] is not None:
        o.append(f"quest_points = {d['quest_points']}")
    o.append(f"scroll_obj = {q(d['scroll_obj'] or 'TODO')}" + ("" if d["scroll_obj"] else "  # TODO: reward scroll obj"))
    o.append(f"dialogue = {q(d['dialogue'])}")
    if d["qh"]:
        o.append(f"qh = {q(d['qh'])}")
    if d.get("hooks"):
        o.append(f"hooks = {arr(d['hooks'])}  # QuestSpecHooks names registered by world (bodies are theirs)")
    if d.get("list_row") and d["list_row"] != "quest_" + re.sub(r"[^a-z]", "", d["name"].lower()):
        if d.get("golden") or "list_row" in BUILT_KEYS.get("quest", {"list_row"}):
            o.append(f"list_row = {q(d['list_row'])}")
        else:
            o.append(f"# NOT BUILT (world, schema gap): list_row = {q(d['list_row'])}")
            flags.append(f"schema gap: dbrow {d['list_row']} != quest_<name letters>; [quest].list_row not built (world)")
    o += ["", "[requirements]"]
    sk = ", ".join(f"{{ stat = {q(s['stat'])}, level = {s['level']}, boostable = {str(s['boostable']).lower()} }}" for s in d["req_skills"])
    rk = BUILT_KEYS.get("requirements", set())
    for k, live in (("quests", arr(d["req_quests"])), ("skills", f"[{sk}]")):
        if k in rk:
            o.append(f"{k} = {live}  # Wiki Quest details")
        else:
            o.append(f"{k} = []")
            if live != "[]":
                o.append(f"# NOT BUILT (world): {k} = {live}")
                flags.append(f"not built: [requirements] {k} (world)")
    for k in ("req_combat", "req_qp"):
        if d.get(k):
            if k[4:] in rk:
                o.append(f"{k[4:]} = {d[k]}  # Wiki Quest details")
            else:
                o.append(f"# NOT BUILT (world): {k[4:]} = {d[k]}")
                flags.append(f"not built: [requirements] {k[4:]} = {d[k]} (world)")
    if "refuse" in rk and (d["req_quests"] or d["req_skills"] or d.get("req_qp")):
        ref = next((t for t in d.get("_section_titles", []) if re.search(r"(without|not meeting|lacking|don't have).*(requirement|level)", t, re.I)), None)
        if ref:
            o.append(f"refuse = {q(ref)}  {GUESS}")
        elif not d.get("golden"):
            flags.append("requirements: no Wiki refusal section found; the start rule needs refuse = <section> (person)")
    if d["sets"]:
        o += ["", "[items]"]
        for k, v in d["sets"].items():
            o.append(f"{k} = {arr(v)}  {GUESS} (Quest details items + Quest Helper)")
    for jo in d.get("journal_overrides", []):
        o += ["", "# Journal step shown once the hand-in set is carried (the state is unchanged until the hand-in).",
              "[[journal]]", f"when = {arr(jo['when'])}  {GUESS}", f"step = {jo['step']}"]
    spans = []
    for g in d["talk"]:
        ent = next((n for n in d["npcs"] if n["name"] == g["npc"]), {})
        silent = ent and not ent.get("speaks_in_quest_transcript") and not ent.get("own_transcript")
        spans.append((len(o), silent, g["npc"]))
        o += ["", "[[talk]]", f"npcs = {arr(g['syms'])}"]
        if g["use_items"]:
            o.append(f"use_items = {q(g['use_items'])}  {GUESS}")
        for r in g["rules"]:
            bad = [p for p in r["when"] if not built_pred(p, d["sets"])] + \
                  [a for a in r.get("then", []) if not built_action(a)] + \
                  [x for a in r.get("after", []) for x in a["if"] if not built_pred(x, d["sets"])] + \
                  [x for a in r.get("after", []) for x in a["do"] if not built_action(x)]
            block = ["[[talk.rules]]"] + ([f"when = {arr(r['when'])}" + (f"  {GUESS}" if r.get("guess") and r["when"] else "")]) + \
                    [f"section = {q(r['section'])}"]
            if r["when"] == ["state=0"] and (d["req_quests"] or d["req_skills"] or d.get("req_qp")):
                block.insert(1, "start = true")
            if r.get("then"):
                block.append(f"then = {arr(r['then'])}")
            if r.get("after"):
                block.append("after = [" + ", ".join(f"{{ if = {arr(a['if'])}, do = {arr(a['do'])} }}" for a in r["after"]) + "]")
            if bad:
                flags.append(f"not built: talk {g['npc']} rule '{r['section']}' uses {bad} (commented out; world)")
                block = [f"# NOT BUILT (world, {', '.join(bad)}): " + line for line in block]
            o += [""] + block
        if g["conditions"]:
            o += ["", "[talk.conditions]"]
            for k, v in g["conditions"].items():
                if v is None:
                    o.append(f"# TODO no predicate: {q(k)} = ?")
                elif not built_pred(v, d["sets"]):
                    o.append(f"# NOT BUILT (world): {q(k)} = {q(v)}")
                    flags.append(f"not built: talk {g['npc']} condition {v} (world)")
                else:
                    o.append(f"{q(k)} = {q(v)}  {GUESS}")
        if g["options"]:
            o += ["", "[talk.options]"]
            for k, v in g["options"].items():
                o.append(f"{q(k)} = {arr(v)}")
    # No Wiki dialogue for the npc: the block is commented out (never a silent talk), already FLAGged.
    ends = [s_[0] for s_ in spans[1:]] + [len(o)]
    for (start, silent, npc), end in reversed(list(zip(spans, ends))):
        if silent:
            o[start:end] = [f"# FLAGGED (no Wiki transcript for {npc}; world): {ln}" if ln else ln for ln in o[start:end]]
    for it in d.get("interacts", []):
        blk = ["", "[[interact]]", f"loc = {q(it['loc'])}",
               (f"use = {arr([it['how'][1]])}" if it["how"][0] == "use" else f"op = {q(it['how'][1])}") +
               f"  {GUESS} (Quest Helper {it['qh']}: {it['text'][:70]})",
               "", "[[interact.rules]]", f"when = {arr(it['when'])}  {GUESS} (world adds then/hook)"]
        o += blk if it["live"] else [f"# NOT LIVE (bound by {it['refs'][:2]}): {ln}" if ln else ln for ln in blk]
    for sp in d.get("kill_spawns", []):
        blk = ["", "[[spawns]]", f"key = {q(sp['key'])}", f"npc = {q(sp['npc'])}", f"at = {arr(sp['at'])}",
               f"# when = {arr(sp['when'])} (spawns.when not built: a person/world gates the spawn) {GUESS} (Quest Helper {sp['qh']}: {sp['text'][:60]})"]
        o += blk if sp["live"] else [f"# NOT LIVE (world spawn nearby): {ln}" if ln else ln for ln in blk]
    rw = d["rewards"]
    o += ["", "[rewards]", f"lines = {arr(rw['lines'])}"]
    o.append("xp = [" + ", ".join(f"{{ stat = {q(x['stat'])}, amount = {x['amount']} }}" for x in rw["xp"]) + "]")
    o.append("items = [" + ", ".join(f"{{ obj = {q(x['obj'])}, count = {x['count']} }}" for x in rw["items"]) + "]")
    for u in rw["unlocks"]:
        o.append(f"# NOT BUILT (unlocks): {q(u)}  {GUESS} (long Wiki reward line; move into lines if the scroll shows it)")
    o += ["", "[test]"]
    if d["test_start"]:
        o.append(f"start = {arr(d['test_start'])}")
    seen_at = OrderedDict()
    for n in d["npcs"]:
        if n["test_sym"] and n["spawns"] and n["syms"]:
            seen_at.setdefault(n["test_sym"], n["spawns"][0])
    at = ", ".join(f"{k} = {arr(v)}" for k, v in seen_at.items())
    o.append(f"npc_at = {{ {at} }}")
    return "\n".join(o) + "\n"


def _pred_name(p):
    p = p.lstrip("!")
    m = re.match(r"(state)\s*(?:=|<|>|<=|>=|\s+in\s)", p)
    return "state" if m else p.split(":", 1)[0]


def built_pred(p, sets):
    n = _pred_name(p)
    if n not in BUILT_PREDICATES:
        return False
    if n in ("carries_all", "carries_any", "carries_none"):
        return p.lstrip("!").split(":", 1)[1] in sets
    return True


def built_action(a):
    return a.split(":", 1)[0] in BUILT_ACTIONS


def find_hooks_class(repo, pkg, skip=None):
    """The quest package's hooks class: `class X @Inject constructor(...)` declaring `fun hooks(): QuestSpecHooks`."""
    kdir = os.path.join(repo, "content", "quests", "src", "main", "kotlin", "org", "rsmod", "content", "quests", *pkg.split("."))
    if not os.path.isdir(kdir):
        return None
    for f in sorted(os.listdir(kdir)):
        if f.endswith(".kt"):
            txt = open(os.path.join(kdir, f), encoding="utf-8", errors="replace").read()
            txt = re.sub(r"/\*[\s\S]*?\*/|//[^\n]*", "", txt)  # KDoc examples name hooks()/bindScenes too
            # `class X\n@Inject\nconstructor(...)` (ktfmt splits it) declaring `fun hooks(...): QuestSpecHooks`.
            m = re.search(r"class\s+(\w+)\s*@Inject\s+constructor\b", txt)
            h = re.search(r"fun\s+hooks\(([^)]*)\)\s*:\s*QuestSpecHooks", txt)
            if m and h and m.group(1) != skip:
                return {"name": m.group(1), "takes_quest": bool(h.group(1).strip()),
                        "scenes": bool(re.search(r"fun\s+ScriptContext\.bindScenes\(", txt))}
    return None


def emit_anchor(d, pkg):
    """The Kotlin anchor every spec'd quest keeps (world's rule): QuestDef + literal var/scroll refs + bind."""
    p = pascal(d["key"])
    const = re.sub(r"[^A-Z0-9]+", "_", d["key"].upper())
    var = d.get("var") or "TODO"
    kind = d.get("var_kind", "varp")
    scroll = d.get("scroll_obj") or "TODO"
    hinfo = d.get("hooks_class") or ({"name": f"{p}Hooks", "takes_quest": False, "scenes": False} if d.get("hooks") else None)
    hcls = hinfo["name"] if hinfo else None
    hvar = (re.sub(r"Hooks$", "", hcls)[:1].lower() + re.sub(r"Hooks$", "", hcls)[1:]) if hcls else ""
    hvar = hvar if hvar and hvar not in ("spec",) else "hooks"
    hooks_param = f", private val {hvar}: {hcls}" if hcls else ""
    hooks_arg = (f", {hvar}.hooks({const})" if hinfo["takes_quest"] else f", {hvar}.hooks()") if hcls else ""
    # World's scene hooks (locs, timers, in-scene talk) bind before the spec (AshHooks.bindScenes).
    scenes = f"        with({hvar}) {{ bindScenes({const}) }}\n" if hinfo and hinfo["scenes"] else ""
    hooks_doc = ("\n *\n * Hooks (QuestSpecHooks, registered by world; this anchor does not define them): " + ", ".join(d["hooks"]) + ".") if d.get("hooks") else ""
    ref_cls, ref_imp, ref_obj, field = (("VarBitReferences", "org.rsmod.api.type.refs.varbit.VarBitReferences", f"{p}VarBits", "varbit")
                                        if kind == "varbit" else
                                        ("VarpReferences", "org.rsmod.api.type.refs.varp.VarpReferences", f"{p}Varps", "varp"))
    return f"""package org.rsmod.content.quests.{pkg}

import jakarta.inject.Inject
import org.rsmod.api.type.refs.obj.ObjReferences
import {ref_imp}
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * {d['name']} (OSRS Wiki). Generated anchor (quest_spec_gen.py): the spec
 * content/quests/specs/{d['key']}.toml holds the talk, journal and rewards; this script holds the
 * QuestDef, the literal var/scroll refs and the bind. `{var}` {kind}: complete at {d.get('complete', '?')}.{hooks_doc}
 */
class {p} @Inject constructor(private val spec: QuestSpecRunner{hooks_param}) : PluginScript() {{
    override fun ScriptContext.startup() {{
{scenes}        with(spec) {{ bind({const}, SPEC, {p}::class.java{hooks_arg}) }}
    }}

    companion object {{
        const val SPEC = "{d['key']}"

        val {const}: QuestDef =
            QuestSpecs.load(SPEC).let {{ spec ->
                QuestDef(
                    name = spec.name,
                    {field} = {{ {ref_obj}.{var} }},
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = {{ {p}Objs.{scroll} }},
                )
            }}
    }}
}}

// The cache refs the QuestDef needs before the type lists exist (the spec's var and scroll obj).

internal object {p}Objs : ObjReferences() {{
    val {scroll} = find("{scroll}")
}}

internal object {ref_obj} : {ref_cls}() {{
    val {var} = find("{var}")
}}
"""


def emit_dialogue(d):
    rows = d.get("_rows") or []
    head = f"# Generated from the OSRS Wiki page \"Transcript:{d['name']}\" by tools/quests/transcript_to_dialogue.py\n"
    return head + "".join("\t".join(r) + "\n" for r in rows)


def option_path(rows, section, target):
    """Option labels from a section's top down to `target` (the accept option), e.g.
    ["Give me a quest please.", "Yes."]; [] when the option is not in that section."""
    inside, stack = False, []
    for r in rows:
        if r[1] == "section":
            if inside and r[2] != section:
                break
            inside = r[2] == section
            stack = []
            continue
        if not inside or r[1] != "option":
            continue
        depth = int(r[0])
        stack = [(dd, lab) for dd, lab in stack if dd < depth] + [(depth, r[2])]
        if r[2] == target:
            return [lab for _, lab in stack]
    return []


def kt(s):
    return json.dumps(s, ensure_ascii=False).replace("$", "\\$")


def emit_test(d, pkg):
    """A playthrough on devops' shared harness (runSpecPlaythrough, feat/devops-quest-spec-ci):
    start talk with the Wiki option path, the quest's items, the hand-in, completion + reward."""
    p = pascal(d["key"])
    const = re.sub(r"[^A-Z0-9]+", "_", d["key"].upper())
    rows = d.get("_rows") or []
    started = next((v for v in d.get("qh_values", []) if v > 0), 1)
    by_sym = {n["test_sym"]: n for n in d["npcs"] if n.get("test_sym")}
    steps = []
    for g in d["talk"]:
        npc = next((n for n in d["npcs"] if n["syms"] == g["syms"]), None)
        base = npc["base"] if npc else g["syms"][0]
        at = npc["test_sym"] if npc and npc["test_sym"] in by_sym and npc["spawns"] else None
        for r in g["rules"]:
            if r["when"] == ["state=0"]:
                accept = next(iter(g["options"]), None)
                path = option_path(rows, r["section"], accept) if accept else []
                steps.append(("start", base, at, path))
    for g in d["talk"]:
        npc = next((n for n in d["npcs"] if n["syms"] == g["syms"]), None)
        base = npc["base"] if npc else g["syms"][0]
        for r in g["rules"]:
            if "complete" in r.get("then", []) and r["when"] != ["state=0"]:
                steps.append(("finish", base, r))
    o = []
    for s in steps:
        if s[0] == "start":
            _, base, at, path = s
            args = [kt(base)] + ([f'at = spec.npcAt({kt(at)})'] if at else []) + \
                   ([f"options = listOf({', '.join(kt(x) for x in path)})"] if path else [])
            o.append(f"            // Start: {base} (Quick guide step 1).")
            o.append(f"            talk({', '.join(args)})")
            o.append(f"            expectState({started})")
    if d.get("qh"):
        o.append("            // TODO(person): the middle of the quest, from Quest Helper (state: step):")
        seen = set()
        for r in d.get("_qh_steps", []):
            k = (r[1], r[6] if len(r) > 6 else "")
            if k in seen or not k[1] or (r[1].isdigit() and int(r[1]) < started):
                continue
            seen.add(k)
            o.append(f"            //   {r[1]}: {k[1][:110]}")
            c = re.match(r"(\d+),(\d+),(\d+)", r[5]) if len(r) > 5 and r[5] else None
            if r[3] == "ObjectStep" and r[4] and c:
                loc = r[4].split(",")[0]
                o.append(f"            //     locOp({kt(loc)}, from = spec.side(CoordGrid({c.group(1)}, {c.group(2)}, {c.group(3)}), 0, -1))"
                         "  // from= always (two-way locs); pick the approach side")
    for sset in d["sets"].values():
        o.append(f"            for (obj in listOf({', '.join(kt(x) for x in sset)})) give(obj)")
    finishes = [s for s in steps if s[0] == "finish"]
    for _, base, r in finishes[:1]:
        o.append(f"            // Finish: {r['section']}.")
        o.append(f"            talk({kt(base)})")
    if finishes:
        o.append("            expectComplete()")
        for it in d["rewards"]["items"]:
            o.append(f"            expectCarrying({kt(it['obj'])})")
    else:
        o.append('            fail<Unit>("no rule in the spec runs complete yet")')
    body = "\n".join(o)
    name = d["name"].lower().replace("`", "")
    name = re.sub(r"[.\[\]/\\<>:;]", "", name)
    return f"""package org.rsmod.content.quests.playthrough.spec

{"import org.junit.jupiter.api.Assertions.fail" + chr(10) if not finishes else ""}import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.{pkg}.{p}
import org.rsmod.content.quests.{pkg}.{p}.Companion.{const}

/**
 * {d['name']}: playthrough generated by quest_spec_gen.py from specs/{d['key']}.toml on the shared
 * spec harness. Default scripts (PlayerHit, NpcHit, NpcDeath, TempSpawns) are loaded; the player
 * starts at [test].start; spec.npcAt() gives the real toml tiles. Quest npcs: scripted talk/npcOp;
 * scripted kills use kill/killSpawned (hero credit on).
 */
@Execution(ExecutionMode.SAME_THREAD)
class {p}SpecPlaythroughTest {{
    @Test
    fun GameTestState.`{name} spec playthrough`() =
        runSpecPlaythrough("{d['key']}", {const}, {p}::class) {{ spec ->
{body}
        }}
}}
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("quest")
    ap.add_argument("--key")
    ap.add_argument("--repo")
    ap.add_argument("--out")
    ap.add_argument("--pkg", help="Kotlin package leaf (default: key without underscores)")
    ap.add_argument("--fetch-missing", action="store_true")
    ap.add_argument("--json")
    ap.add_argument("--stdout", action="store_true")
    ap.add_argument("--golden", action="store_true",
                    help="shipped quest (checker golden set): reuse existing .dialogue, keep bound talk blocks (flagged), "
                         "no refusal flag, emit list_row")
    ap.add_argument("--hooks", help="comma list of QuestSpecHooks names world registered (e.g. ham_bush,swamp_sneak,sigmund)")
    args = ap.parse_args()
    repo = args.repo or (os.getcwd() if os.path.isdir("tools/quest-check") else os.path.join(HOME, "code", "rsmod"))
    raw = []
    d = analyse(args.quest, args, repo, raw)
    d["hooks"] = [h.strip() for h in (args.hooks or "").split(",") if h.strip()]
    d["hooks_class"] = find_hooks_class(repo, args.pkg or d.get("pkg") or d["key"].replace("_", ""), pascal(d["key"]))
    if d["hooks"] and not d["hooks_class"]:
        raw.append(f"hooks: no class with `fun hooks(): QuestSpecHooks` in package {args.pkg or d.get('pkg') or d['key'].replace('_', '')}; "
                   f"anchor assumes {pascal(d['key'])}Hooks (world writes it)")
    d["golden"] = args.golden
    flags = list(OrderedDict.fromkeys(raw))
    pj = pin_journal(d, repo, flags)
    d["journal_overrides"] = journal_overrides(d, pj[1] if pj else "")
    toml = emit_toml(d, flags)
    flags = list(OrderedDict.fromkeys(flags))
    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump(d, f, indent=1)
    if args.stdout:
        sys.stdout.write(toml)
    else:
        out = args.out or os.path.join(repo, "build", "quest-spec-gen", d["key"])
        os.makedirs(out, exist_ok=True)
        pkg = args.pkg or d.get("pkg") or d["key"].replace("_", "")
        files = {f"{d['key']}.toml": toml, f"{pascal(d['key'])}.kt": emit_anchor(d, pkg),
                 **({} if args.golden and d.get("pkg") else {f"{d['dialogue']}.dialogue": emit_dialogue(d)}),
                 f"{pascal(d['key'])}SpecPlaythroughTest.kt": emit_test(d, pkg),
                 f"{d['key']}.flags.txt": "\n".join(flags) + "\n"}
        if pj:
            files[pj[0]] = pj[1]
            files[f"{d['key']}.flags.txt"] = "\n".join(OrderedDict.fromkeys(flags)) + "\n"
        for n, c in files.items():
            with open(os.path.join(out, n), "w", encoding="utf-8", newline="\n") as f:
                f.write(c)
        print(f"quest_spec_gen: {d['name']} -> {out} ({len(flags)} flags)")
    for f in flags:
        print("  " + f, file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
