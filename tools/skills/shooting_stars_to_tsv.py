"""OSRS Wiki "Crashed star" + "Shooting Stars" -> content/skills/mining stars.tsv and star_sites.tsv.

Args: wiki_dir sym_dir out_dir

  wiki_dir  folder of cached wikitext (<Page_title>.wiki); a page missing there is fetched from the
            Wiki API and saved into it
  sym_dir   .data/symbols (loc.sym: the crashed star loc for each size, by Infobox Scenery id)
  out_dir   content/skills/mining/src/main/resources/org/rsmod/content/skills/mining

stars.tsv (tab separated):
  star    <size> <loc> <mining level> <landing weight %> <xp per stardust> <success low> <success high> <layer ticks>
  cadence <interval ticks> <interval variance ticks> <first landing min ticks> <first landing max ticks>

  Sizes, levels and landing chances: the size table ("N/A" = never lands at that size, weight 0).
  Xp: {{Mining info}} xp1 (members). Success: {{Skilling success chart}} low1/high1 (/256, the same
  for every size). Layer ticks: "deplete at a fixed rate of N minutes" (a layer only counts down
  while someone mines it). Cadence: "a star will crash roughly every N minutes ... with a variation
  of up to M minutes"; first landing after a restart: "N-M minutes after the game goes back online".

star_sites.tsv (tab separated):
  site <region> <location> <x> <z> <level>

  Every {{Map|mtype=pin|x,y|...|desc=...}} under ==Landing sites== (region = its === heading). A site
  with two pins (Trahaearn mine: the Prifddinas map and an overworld "Maplink") keeps the first.
"""
import json, os, re, sys, urllib.parse, urllib.request

wiki_dir, sym_dir, out_dir = sys.argv[1:4]
API = "https://oldschool.runescape.wiki/api.php"
UA = {"User-Agent": "local-dev-tool/1.0 (personal offline project)"}
TICKS_PER_MINUTE = 100
EXPECTED_SITES = 82  # "There are a total of 82 possible landing sites"


def page(title):
    path = os.path.join(wiki_dir, title.replace(" ", "_") + ".wiki")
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
        if len(p) == 2 and p[0].isdigit():
            out[int(p[0])] = p[1]
    return out


def need(pattern, text, what, flags=re.S):
    m = re.search(pattern, text, flags)
    if not m:
        sys.exit("not found on the Wiki: " + what)
    return m


star = page("Crashed star")
stars_page = page("Shooting Stars")
loc_sym = read_sym("loc.sym")

ids = {int(n): int(i) for n, i in re.findall(r"^\|id(\d)\s*=\s*(\d+)", star, re.M)}
sizes = []
for size, level, chance in re.findall(r"^\|\s*(\d)\s*\|\|\s*(\d+)\s*\|\|\s*([^\n]+)$", star, re.M):
    weight = re.match(r"\s*(\d+)%", chance)
    sizes.append((int(size), int(level), int(weight.group(1)) if weight else 0))
sizes.sort()
if [s[0] for s in sizes] != list(range(1, 10)):
    sys.exit("size table: expected sizes 1-9, got %s" % [s[0] for s in sizes])

xp = need(r"\{\{Mining info.*?\|xp1\s*=\s*([\d.]+)", star, "Mining info xp1").group(1)
chart = need(r"\{\{Skilling success chart[^}]*\}\}", star, "Skilling success chart").group(0)
low = need(r"\|low1=(-?\d+)", chart, "success low1").group(1)
high = need(r"\|high1=(-?\d+)", chart, "success high1").group(1)
layer = int(need(r"deplete at a fixed rate of (\d+) minutes", stars_page, "layer minutes").group(1))
every, vary = need(r"roughly every (\d+) minutes.*?variation of up to (\d+) minutes", stars_page, "cadence").groups()
first_lo, first_hi = need(r"landing again (\d+)\D{1,3}(\d+) minutes after", stars_page, "first landing").groups()

header = "# Generated from the OSRS Wiki (Crashed star, Shooting Stars) by tools/skills/shooting_stars_to_tsv.py - do not edit.\n"
lines = [
    header,
    "# star <size> <loc> <mining level> <landing weight %> <xp per stardust> <success low> <success high> <layer ticks>\n",
]
for size, level, weight in sizes:
    loc = loc_sym.get(ids.get(size, -1))
    if not loc:
        sys.exit("no loc.sym name for size %d (id %s)" % (size, ids.get(size)))
    lines.append("\t".join(map(str, ["star", size, loc, level, weight, xp, low, high, layer * TICKS_PER_MINUTE])) + "\n")
lines.append("# cadence <interval ticks> <interval variance ticks> <first landing min ticks> <first landing max ticks>\n")
lines.append("\t".join(map(str, ["cadence"] + [int(v) * TICKS_PER_MINUTE for v in (every, vary, first_lo, first_hi)])) + "\n")

# Telescopes ("Telescope space" table: name ... accuracy; the built loc is each page's Infobox id).
space = page("Telescope space")
lines.append("# telescope <loc> <window minutes>\n")
telescopes = re.findall(r"\{\{plinkt\|([^|}]+ telescope)\|[^\n]*\n(?:\|[^\n]*\n)*?\|(\d+) minutes", space)
if len(telescopes) != 3:
    sys.exit("Telescope space: expected 3 telescopes, got %s" % telescopes)
for name, minutes in telescopes:
    tid = int(need(r"^\|id\s*=\s*(\d+)", page(name), name + " id", re.M).group(1))
    if tid not in loc_sym:
        sys.exit("no loc.sym name for %s (%d)" % (name, tid))
    lines.append("\t".join(map(str, ["telescope", loc_sym[tid], int(minutes)])) + "\n")
open(os.path.join(out_dir, "stars.tsv"), "w", encoding="utf-8", newline="\n").writelines(lines)

section = need(r"==Landing sites==(.*?)\n==[^=]", stars_page, "Landing sites section").group(1)
sites, seen, region = [], set(), None
for line in section.splitlines():
    heading = re.match(r"^===\s*(.+?)\s*===\s*$", line)
    if heading:
        region = heading.group(1)
        continue
    for pin in re.findall(r"\{\{Map\|mtype=pin\|[^}]*\}\}", line):
        x, z = map(int, need(r"\|(\d+),(\d+)\|", pin, "pin coords " + pin).groups())
        desc = need(r"\|desc=([^|}]+)", pin, "pin desc " + pin).group(1).strip()
        plane = re.search(r"\|plane=(\d+)", pin)
        if desc in seen:
            continue
        seen.add(desc)
        sites.append((region, desc, x, z, int(plane.group(1)) if plane else 0))
if len(sites) != EXPECTED_SITES:
    sys.exit("expected %d landing sites, parsed %d" % (EXPECTED_SITES, len(sites)))
out = [header, "# site <region> <location> <x> <z> <level>\n"]
out += ["\t".join(map(str, ["site"] + list(s))) + "\n" for s in sites]
open(os.path.join(out_dir, "star_sites.tsv"), "w", encoding="utf-8", newline="\n").writelines(out)
print("stars.tsv: %d sizes; star_sites.tsv: %d sites" % (len(sizes), len(sites)))
