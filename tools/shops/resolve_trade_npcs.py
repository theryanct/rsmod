"""Resolve unbound-Trade npcs (trade_sweep.py output) to their OSRS Wiki store pages.

Args: unbound.tsv out.json

For each npc: Special:Lookup (cache id -> Wiki page), then the page's store: inline StoreLine rows
(e.g. Dreven) or the "Infobox Shop" page that lists the npc as owner (search by owner name).
Writes {npc: {page, location, stores: {title: wikitext}}}. Polite: 0.5 s between requests.
"""
import json, re, sys, time, urllib.parse, urllib.request

API = "https://oldschool.runescape.wiki/api.php"
UA = {"User-Agent": "local-dev-tool/1.0 (personal offline project)"}
NPC_SYM = ".data/symbols/npc.sym"


def get(params):
    time.sleep(0.5)
    url = API + "?" + urllib.parse.urlencode({**params, "format": "json", "formatversion": 2})
    return json.load(urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=90))


def wikitext(title):
    pages = get({"action": "query", "prop": "revisions", "rvprop": "content", "rvslots": "main",
                 "titles": title, "redirects": 1})["query"]["pages"]
    p = pages[0]
    if "revisions" not in p:
        return None, None
    return p["title"], p["revisions"][0]["slots"]["main"]["content"]


def lookup(npc_id):
    time.sleep(0.5)
    url = "https://oldschool.runescape.wiki/w/Special:Lookup?type=npc&id=%d" % npc_id
    try:
        final = urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=90).geturl()
    except Exception:
        return None
    path = urllib.parse.urlparse(final).path
    if not path.startswith("/w/") or "Special:" in path:
        return None
    return urllib.parse.unquote(path[3:]).split("#")[0].replace("_", " ")


ids = {}
for line in open(NPC_SYM, encoding="utf-8"):
    f = line.rstrip("\r\n").split("\t")
    if len(f) >= 2:
        ids[f[1]] = int(f[0])

import os

# Resumable: out.json is rewritten after every npc, and npcs already in it are skipped.
out = json.load(open(sys.argv[2], encoding="utf-8")) if os.path.exists(sys.argv[2]) else {}
rows = [l.rstrip("\r\n").split("\t") for l in open(sys.argv[1], encoding="utf-8") if l.strip()]
for i, (npc, op, name) in enumerate(rows):
    if npc in out: continue
    entry = {"name": name, "op": int(op[2:]), "page": None, "location": "", "stores": {}}
    page = lookup(ids[npc]) if npc in ids else None
    entry["page"] = page
    if page:
        title, text = wikitext(page)
        if text:
            m = re.search(r"\|\s*location\s*=\s*([^\n]+)", text)
            entry["location"] = re.sub(r"\[\[(?:[^]|]+\|)?([^]]+)\]\]", r"\1", m.group(1)).strip() if m else ""
            if "{{StoreLine" in text:
                entry["stores"][title] = text
            else:
                # Store pages naming this npc as owner.
                found = get({"action": "query", "list": "search", "srlimit": 5, "srnamespace": 0,
                             "srsearch": 'hastemplate:"Infobox Shop" insource:"%s"' % title})
                for hit in found["query"]["search"]:
                    st, stext = wikitext(hit["title"])
                    if stext and re.search(r"\|\s*owner\d*\s*=\s*[^\n]*" + re.escape(title), stext):
                        entry["stores"][st] = stext
    out[npc] = entry
    print(i, npc, page, list(entry["stores"]), file=sys.stderr, flush=True)
    tmp = sys.argv[2] + ".tmp"
    json.dump(out, open(tmp, "w", encoding="utf-8"), indent=1)
    os.replace(tmp, sys.argv[2])
