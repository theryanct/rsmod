"""OSRS Wiki "Transcript:<Quest>" page -> quest dialogue tree resource (*.dialogue).

Args: "<Wiki transcript page title>" out.dialogue

The wiki transcript is a nested bullet list; each bullet becomes one tab-separated line:
  <depth> <kind> <a> [<b>]
kinds:
  section <title>          a "==Heading==" (depth 0)
  line    <speaker> <text> '''Speaker:''' text  (speaker "Player" for the player)
  select  <title>          {{tselect|...}}  title for the option group that follows
  option  <label>          {{topt|...}}      a dialogue option; its children follow, deeper
                                            ("Dialogue N" options are random variants, no menu)
  cond    <text>           {{tcond|...}}     a branch taken when the quest's condition holds
  box     <text>           {{tbox|...}}      an item/message box
                           a plain bullet     (no speaker or template) or {{RSFont|...}}: a game message
                           {{mes|...}}       a game message (also emitted as a box)
  action  <tag>            {{tact|...}}      e.g. "end"
Wiki links, bold/italics and inline templates are stripped; "[player name]" becomes {player}.
The quest framework's QuestDialogueRunner walks this tree at runtime.
"""
import json, re, sys, urllib.parse, urllib.request

API = "https://oldschool.runescape.wiki/api.php"
UA = {"User-Agent": "local-dev-tool/1.0 (personal offline project)"}


def _floor(m):
    """{{FloorNumber|uk=N}} as the Wiki shows it (UK numbering): "ground floor", "1st floor"..."""
    n = int(m.group(1))
    if n == 0:
        return "ground floor"
    suffix = "th" if 10 <= n % 100 <= 20 else {1: "st", 2: "nd", 3: "rd"}.get(n % 10, "th")
    return f"{n}{suffix} floor"


def _template_text(m):
    name, _, rest = m.group(1).partition("|")
    if name.strip().lower() in ("sic", "!", "^") or not rest:
        return ""
    args = [a for a in rest.split("|") if not re.match(r"^\w+=", a)]
    # {{Colour|#fg|text|#bg}}: the shown text is the second argument, not the background colour
    # (Hazelmere's translated speech in The Eyes of Glouphrie came out as "#c8b593").
    if name.strip().lower() in ("colour", "color") and len(args) >= 2:
        return args[1]
    return args[-1] if args else ""


def clean(s):
    s = re.sub(r"\[\[(?:[^|\]]*\|)?([^\]]*)\]\]", r"\1", s)
    # Before the generic template rule, which would leave "uk=1" (Fenkenstrain, Ghosts Ahoy).
    s = re.sub(r"\{\{FloorNumber\|[^{}]*?uk=(\d+)[^{}]*\}\}", _floor, s)
    # Innermost templates first: {{sic|note}} / {{!}} vanish, {{colour|#hex|text}} and the like
    # keep their last plain argument (the shown text), argument-less ones vanish.
    while re.search(r"\{\{[^{}]*\}\}", s):
        s = re.sub(r"\{\{([^{}]*)\}\}", _template_text, s)
    s = re.sub(r"'''?", "", s)
    s = re.sub(r"<br\s*/?>", " ", s)
    s = re.sub(r"<[^>]+>", "", s)
    s = s.replace("[player name]", "{player}").replace("[Player name]", "{player}")
    return re.sub(r"\s+", " ", s).replace("\t", " ").strip()


def split_top(s):
    """Splits template args on "|" outside nested {{...}} and [[...]] ({{sic|...}}, [[a|b]])."""
    parts, depth, cur, i = [], 0, "", 0
    while i < len(s):
        two = s[i:i + 2]
        if two in ("{{", "[["):
            depth, cur, i = depth + 1, cur + two, i + 2
        elif two in ("}}", "]]") and depth > 0:
            depth, cur, i = depth - 1, cur + two, i + 2
        elif s[i] == "|" and depth == 0:
            parts, cur, i = parts + [cur], "", i + 1
        else:
            cur, i = cur + s[i], i + 1
    return parts + [cur]


def first_template(body, name):
    """The inside of the {{name|...}} that starts [body] (balanced), or None. Anything after it
    (a {{^|footnote}}, a second template) is not part of it. Like MediaWiki, the first letter of
    the template name is case-insensitive: {{Topt|..}} / {{Tact|..}} are {{topt|..}} / {{tact|..}}."""
    first = "[" + name[0].lower() + name[0].upper() + "]"
    if not re.match(r"\{\{" + first + re.escape(name[1:]) + r"\|", body):
        return None
    depth, i = 0, 0
    while i < len(body):
        two = body[i:i + 2]
        if two == "{{":
            depth, i = depth + 1, i + 2
            continue
        if two == "}}":
            depth, i = depth - 1, i + 2
            if depth == 0:
                return body[len(name) + 3:i - 2]
            continue
        i += 1
    return None


def template_arg(body, name):
    inner = first_template(body, name)
    if inner is None:
        return None
    args = [a for a in split_top(inner) if not re.match(r"^\w+=", a)]
    return clean(args[-1] if args else "")


def to_rows(text):
    """Wikitext of a Transcript page -> dialogue rows (no network; tested by test_transcript_clean.py)."""
    rows = []
    for raw in text.splitlines():
        # Headings can carry an editor comment after them ("==Title== <!--note-->").
        line = re.sub(r"<!--.*?-->", "", raw).rstrip()
        sec = re.match(r"^==+\s*(.*?)\s*==+$", line)
        if sec:
            rows.append(("0", "section", clean(sec.group(1))))
            continue
        m = re.match(r"^(\*+)\s*(.*)$", line)
        if not m:
            continue
        depth, body = str(len(m.group(1))), re.sub(r"<!--.*?-->", "", m.group(2)).strip()
        for kind, name in (("option", "topt"), ("select", "tselect"), ("cond", "tcond"),
                           ("box", "tbox"), ("box", "mes"), ("action", "tact")):
            arg = template_arg(body, name)
            if arg is not None:
                if kind == "option":
                    # Wiki random-variant headings ("Dialogue 1", "Dialogue4"): one canonical spelling,
                    # which the runner (QuestDialogue VARIANT_LABEL) plays at random instead of a menu.
                    arg = arg.replace("}}", "").strip()
                    arg = re.sub(r"^Dialogue\s*(\d+)$", lambda m: "Dialogue " + m.group(1), arg, flags=re.I)
                rows.append((depth, kind, arg))
                break
        else:
            body = re.sub(r"</?nowiki>", "", body)
            sp = re.match(r"^'''(.+?):'''\s*(.*)$", body)
            if sp:
                rows.append((depth, "line", clean(sp.group(1)), clean(sp.group(2))))
            elif not body.startswith("{{") or re.match(r"\{\{\s*rsfont\s*\|", body, re.I):
                # A plain bullet (no speaker, no template) is a message the game shows, e.g. Tarn's
                # Slayer-40 aura: a box. Dropping it left that section empty and firstLine threw in game.
                # So is a bullet in the game's font ({{RSFont|...}}: Lunar Diplomacy's "Nope, nothing
                # here."); {{qact}} stage directions, {{trandom}} and the like stay out.
                plain = clean(body)
                if plain:
                    rows.append((depth, "box", plain))
    return rows


def fetch(title):
    url = API + "?" + urllib.parse.urlencode(
        {"action": "parse", "page": title, "prop": "wikitext", "format": "json", "redirects": 1})
    data = json.load(urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60))
    return data["parse"]["wikitext"]["*"]


def main():
    title, out_path = sys.argv[1], sys.argv[2]
    rows = to_rows(fetch(title))
    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        f.write(f"# Generated from the OSRS Wiki page \"{title}\" by tools/quests/transcript_to_dialogue.py\n")
        for row in rows:
            f.write("\t".join(row) + "\n")
    print(title, len(rows))


if __name__ == "__main__":
    main()
