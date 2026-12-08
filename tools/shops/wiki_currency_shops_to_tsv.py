"""OSRS Wiki stores paid in an obj currency (not coins) -> content/generic/generic-shops currency_shops.tsv.

Args: wiki_dir sym_dir dump_dir out.tsv [store page title ...]

  wiki_dir  cached wikitext (<Page_title>.wiki); a missing page is fetched from the Wiki API and saved
  sym_dir   .data/symbols (obj/npc/inv/currency.sym)
  dump_dir  the rev cache dump (dump.obj names/costs, dump.npc ops)
  titles    the stores to generate (default: STORES below)

Same row format as shops.tsv (tools/shops/wiki_shops_to_tsv.py) plus a 9th shop column, the
currency: a currency.sym name that is also the currency obj's internal name (the shop engine pays
in that obj, api/shops ObjCurrencyShops).

  shop   <inv> <size> <general 0/1> <sell x10> <buy x10> <delta x10> <title> <currency>
  npc    <npc internal name> <op 1-5>
  stock  <obj internal name> <count> <restock ticks>

- Currency: {{StoreTableHead|currency=...}}, the obj whose cache name it is.
- Prices: sellmultiplier / buymultiplier / delta of the StoreTableHead (x10 as in shops.tsv).
- Stock: every {{StoreLine}}; the obj is the one with that cache name (several share a name, e.g.
  "Bag full of gems": the one whose internal name shares a word with the currency obj's).
- Npc: the Infobox Shop owner's npc ids (Infobox NPC id=) with a "Trade" op in the cache.
- Inv: a cache shop inv no other shop uses, sharing a word with the currency obj's internal name
  (else any free one), highest id first.
"""
import json, os, re, sys, urllib.parse, urllib.request

wiki_dir, sym_dir, dump_dir, out_path = sys.argv[1:5]
titles = sys.argv[5:] or [
    "Dusuri's Star Shop", "Prospector Percy's Nugget Shop",
    "Gabooty's Tai Bwo Wannai Cooperative", "Gabooty's Tai Bwo Wannai Drinky Store",
    "TzHaar-Hur-Tel's Equipment Store", "TzHaar-Hur-Lek's Ore and Gem Store",
    "TzHaar-Hur-Rin's Ore and Gem Store", "TzHaar-Hur-Zal's Equipment Store", "TzHaar-Mej-Roh",
    "Alry the Angler", "Belona", "Ticket Merchant",
]
API = "https://oldschool.runescape.wiki/api.php"
UA = {"User-Agent": "local-dev-tool/1.0 (personal offline project)"}
MAX_RESTOCK_CYCLES = 65535
# Owners with two stores name each store's op (Gabooty: "Trade-Co-op" / "Trade-Drinks"); default "Trade".
# Stores whose cache inv name has no "shop" in it.
STORE_INVS = {
    "Gabooty's Tai Bwo Wannai Cooperative": "tai_bwo_wannai_cooperative",
    "Gabooty's Tai Bwo Wannai Drinky Store": "tai_bwo_wannai_drinksies",
    # TzHaar (Tokkul). shops.tsv already borrowed tzhaar_shop_rune and tzhaar_shop_cityequipment as
    # containers for coin stores, so Mej-Roh and Hur-Zal take free TzHaar variant invs.
    "TzHaar-Hur-Tel's Equipment Store": "tzhaar_shop_equipment",
    "TzHaar-Hur-Lek's Ore and Gem Store": "tzhaar_shop_oreandgem",
    "TzHaar-Hur-Rin's Ore and Gem Store": "tzhaar_shop_cityoreandgem",
    "TzHaar-Hur-Zal's Equipment Store": "tzhaar_shop_cityoreandgem_gim",
    "TzHaar-Mej-Roh": "tzhaar_shop_oreandgem_gim",
    # Belona's own mguild_rewardshop was borrowed by a coin store in shops.tsv; she takes a free one.
    "Ticket Merchant": "rangingguild_trade_tickets",
}
TRADE_OPS = {
    "Gabooty's Tai Bwo Wannai Cooperative": "trade-co-op",
    "Gabooty's Tai Bwo Wannai Drinky Store": "trade-drinks",
}


def page(title):
    path = os.path.join(wiki_dir, title.replace(" ", "_").replace("/", "_") + ".wiki")
    if os.path.exists(path):
        return open(path, encoding="utf-8").read()
    url = API + "?action=query&prop=revisions&rvslots=main&rvprop=content&format=json&redirects=1&titles="
    data = json.load(urllib.request.urlopen(urllib.request.Request(url + urllib.parse.quote(title), headers=UA)))
    text = next(iter(data["query"]["pages"].values()))["revisions"][0]["slots"]["main"]["*"]
    open(path, "w", encoding="utf-8").write(text)
    return text


def read_sym(name):
    out = {}
    for line in open(os.path.join(sym_dir, name), encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) == 2 and p[0].lstrip("-").isdigit():
            out[int(p[0])] = p[1]
    return out


def read_dump(name):
    """[name] blocks -> {internal name: {key: [values]}}."""
    out, cur = {}, None
    for line in open(os.path.join(dump_dir, name), encoding="utf-8"):
        line = line.rstrip("\n")
        m = re.match(r"^\[(.+)\]$", line)
        if m:
            cur = out.setdefault(m.group(1), {})
        elif cur is not None and "=" in line:
            k, v = line.split("=", 1)
            cur.setdefault(k, []).append(v)
    return out


def fields(body):
    out = {}
    for part in body.split("|")[1:]:
        if "=" in part:
            k, v = part.split("=", 1)
            out[k.strip()] = v.strip()
    return out


def templates(text, name):
    """The bodies of every {{name ...}} (nested templates kept)."""
    out, start = [], 0
    while (i := text.find("{{" + name, start)) >= 0:
        depth, j = 0, i
        while j < len(text):
            if text.startswith("{{", j):
                depth += 1
                j += 2
            elif text.startswith("}}", j):
                depth -= 1
                j += 2
                if depth == 0:
                    break
            else:
                j += 1
        out.append(text[i + 2 + len(name):j - 2])
        start = j
    return out


def flat(s):
    """Nested {{...}} values out of a template body (only the outer fields matter here)."""
    while True:
        t = re.sub(r"\{\{[^{}]*\}\}", "", s)
        if t == s:
            return s
        s = t


def words(s):
    """Name words, a plural's final s dropped ("nuggets" matches "nugget")."""
    found = {w for w in re.findall(r"[a-z]+", s.lower()) if len(w) >= 3} - {"shop", "store", "the", "and"}
    return {w[:-1] if w.endswith("s") and not w.endswith("ss") else w for w in found}


objs = read_dump("dump.obj")
npcs = read_dump("dump.npc")
obj_sym, npc_sym, inv_sym = read_sym("obj.sym"), read_sym("npc.sym"), read_sym("inv.sym")
currencies = set(read_sym("currency.sym").values())
by_display = {}
for internal, conf in objs.items():
    if "certtemplate" in conf or "placeholdertemplate" in conf or internal not in obj_sym.values():
        continue
    for name in conf.get("name", []):
        by_display.setdefault(name.lower(), []).append(internal)
obj_id = {v: k for k, v in obj_sym.items()}


# Wiki colour variants whose cache internal names use another word (villager clothing: the Wiki's
# brown is tbw_villager_*_cream, pink is *_purple).
COLOUR_ALIASES = {"brown": "cream", "pink": "purple"}


def obj_named(name, prefer):
    cands = by_display.get(name.lower(), [])
    variant = re.match(r"^(.*) \((\w+)\)$", name)
    if not cands and variant:
        # "Tribal top (brown)": the cache names it "Tribal top"; the variant word picks the obj.
        colour = variant.group(2).lower()
        want = COLOUR_ALIASES.get(colour, colour)
        cands = [o for o in by_display.get(variant.group(1).lower(), []) if want in o.split("_")]
    if not cands:
        return None
    # A reused "cert_" obj (cert_arravshield1 is named "Coal bag" in the cache) loses to the real one.
    return max(cands, key=lambda o: (len(words(o.replace("_", " ")) & prefer), not o.startswith("cert_"), -obj_id[o]))


here = os.path.dirname(os.path.abspath(__file__))
coin_shops = os.path.join(here, "..", "..", "content", "generic", "generic-shops", "src", "main", "resources",
                          "org", "rsmod", "content", "generic", "shops", "shops.tsv")
used = {l.split("\t")[1] for l in open(coin_shops, encoding="utf-8") if l.startswith("shop\t")}

out = ["# Generated from OSRS Wiki store pages by tools/shops/wiki_currency_shops_to_tsv.py - do not edit.\n"]
for title in titles:
    text = page(title)
    head = fields(flat(templates(text, "StoreTableHead")[0]))
    currency = obj_named(head["currency"], set())
    if currency is None or currency not in currencies:
        sys.exit("%s: currency %r is not an obj with a currency.sym row (%s)" % (title, head["currency"], currency))
    prefer = words(currency.replace("_", " "))
    sell, buy, delta = (int(head.get(k, d)) for k, d in (("sellmultiplier", 1000), ("buymultiplier", 1000), ("delta", 0)))

    # An npc page with its own stock table (TzHaar-Mej-Roh) is its own owner.
    m = re.search(r"\|owner\s*=\s*\[\[([^\]|]+)", text)
    owner = m.group(1) if m else title
    # Versioned infoboxes list |id1 = ... |id2 = ... (Gabooty) instead of one |id =.
    ids = [int(i) for m in re.findall(r"\|id\d*\s*=\s*([\d, ]+)", page(owner)) for i in re.findall(r"\d+", m)]
    traders = []
    for i in ids:
        conf = npcs.get(npc_sym.get(i, ""), {})
        for op in range(1, 6):
            if any(v.lower() == TRADE_OPS.get(title, "trade") for v in conf.get("op%d" % op, [])):
                traders.append((npc_sym[i], op))
    if not traders:
        sys.exit("%s: no owner npc with a Trade op (%s)" % (title, ids))

    stock = []
    # A <tabber> of price tables (Gabooty: Default | Karamja gloves): the first table only.
    heads = [m.start() for m in re.finditer(r"\{\{StoreTableHead", text)]
    first = text[heads[0]:heads[1]] if len(heads) > 1 else text
    # TzHaar pages list stock with {{Tzhaar shop row}} (same name/stock/restock fields).
    lines = templates(first, "StoreLine") + templates(first, "Tzhaar shop row")
    # Every line "buy=N/A": the store buys nothing back (Ticket Merchant), not at full value.
    if lines and all(fields(flat(b)).get("buy", "").upper() == "N/A" for b in lines):
        buy = 0
    for body in lines:
        f = fields(flat(body))
        # Sold in bundles ("Barb bolttips (x30)"): 6th stock column (api/shops ShopBundles); the
        # Wiki sell= price is the bundle's.
        bundled = re.search(r"\(x(\d+)\)", f.get("displayname", ""))
        bundle = int(bundled.group(1)) if bundled else 1
        # "Prospector helmet#Motherlode Mine": the page anchor names the variant, not the obj.
        obj = obj_named(f["name"].split("#")[0].strip(), prefer)
        if obj is None:
            sys.exit("%s: no obj named %r" % (title, f["name"]))
        # Reward shops list "inf" stock (and "N/A" restock): 100, restocked like the coin converter.
        count = re.match(r"\d+", f.get("stock", ""))
        restock = re.match(r"\d+", f.get("restock") or "")
        # A Wiki sell= price that isn't the cache value x the multiplier: a fixed base price
        # (5th stock column, api/shops ShopPrices), so the shop charges the Wiki price.
        price = re.match(r"\d+", f.get("sell") or "")
        cost = int((objs.get(obj, {}).get("cost") or ["1"])[0])
        base = round(int(price.group(0)) * 1000 / sell) if price else None
        stock.append((obj, int(count.group(0)) if count else 100,
                      min(int(restock.group(0)) if restock else 100, MAX_RESTOCK_CYCLES),
                      base if base is not None and (base != cost or bundle > 1) else None,
                      bundle))

    free = [(i, n) for i, n in inv_sym.items() if re.search(r"shop", n) and n not in used]
    inv = STORE_INVS.get(title) or max(free, key=lambda p: (len(words(p[1].replace("_", " ")) & prefer), p[0]))[1]
    used.add(inv)

    out.append("\n" + "\t".join(map(str, ["shop", inv, len(stock), 0, sell, buy, delta, title, currency])) + "\n")
    # The tabber's "Karamja gloves=" table: its multipliers while Karamja gloves are worn.
    gloves = re.search(r"Karamja gloves\s*=\s*\{\{StoreTableHead([^\n]*)", text)
    if gloves:
        g = fields(flat("x" + gloves.group(1)))
        out.append("\t".join(map(str, ["discount", "karamja_gloves"] + [
            int(re.match(r"\d+", g.get(k) or str(d)).group(0))
            for k, d in (("sellmultiplier", sell), ("buymultiplier", buy), ("delta", delta))])) + "\n")
    out += ["\t".join(map(str, ["npc", n, op])) + "\n" for n, op in traders]
    # Columns 5 (fixed price, "-" for none) and 6 (bundle size) only when needed.
    out += ["\t".join(map(str, ["stock", o, c, r]
                           + (["-" if p is None else p] if p is not None or b > 1 else [])
                           + ([b] if b > 1 else []))) + "\n"
            for o, c, r, p, b in stock]
open(out_path, "w", encoding="utf-8", newline="\n").writelines(out)
print("".join(out))
