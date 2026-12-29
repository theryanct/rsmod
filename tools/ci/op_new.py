"""Menu options without a handler that a release adds (Ryan 12-22: "Yes you can"), for full_run_gate.py's check op_new.

Release run 51169767654 went red on its op coverage step: Thermy's crevice option "Peek" did nothing. That step reads the
running server. This is the cheap version before a ticket: the repo's own static scan (op_coverage.py --static) of
origin/main's merge base and of the release, and only what the release ADDS counts.

The scan can't see every way a handler is attached. Taught here: the boss specs' [arena] options, agility.tsv, TYPE_SWEEPS,
LABEL_LOOPS (bank chests' Use, banks' Collect, shops.tsv, thieving.tsv), and SWEEPS. A sweep
counts only while its code is still in the sources it judges. Anything else it can't see is RED: teach it here, with a test.
The built area is judged per square as the running server's C1 does (type_level_area, 12-25: Lieve McCracken's Talk-to).

  op_new.py scan <sources> <cache> <out.json>    one scan, in a process of its own (the scan keeps global state)
"""
import hashlib
import json
import os
import re
import subprocess
import sys

TIMEOUT = 900
BASELINE, ALLOW = "op_coverage_baseline.tsv", "op_coverage_allow.tsv"
SPECS = os.path.join("content", "bosses", "specs")
ARENA = "content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossArena.kt"
SPEC_KT = "content/bosses/src/main/kotlin/org/rsmod/content/bosses/spec/BossSpec.kt"
AGILITY = "content/skills/agility/src/main/kotlin/org/rsmod/content/skills/agility/"
AGILITY_TSV = "content/skills/agility/src/main/resources/org/rsmod/content/skills/agility/agility.tsv"
# The code that turns agility.tsv into menu options, by fingerprint (first 16 of a sha256, comments and spacing left out).
# ANY edit to it is RED until somebody has read the edit, checked agility_locs and first_slot against it, and added the new one.
# [(file, first line of the part, first line after it (None = to the end), fingerprints read so far)]
AGILITY_CODE = [
    ("Agility.kt", "override fun ScriptContext.startup() {", "private suspend fun ProtectedAccess.obstacle(", {"9f464a653c156d0b"}),
    ("AgilityData.kt", "private val parsed: Parsed", None, {"e1be659be9b5af73"}),
    ("AgilityConfigs.kt", "object AgilityLocs :", "object AgilityQuestVarps :", {"b92b64ce1547d6c0"}),
]
AGILITY_ROWS = {"course": (None, 6), "obstacle": (3, 11), "shortcut": (1, 8)}  # {row kind: (column of its objects, columns it needs)}

# (source file, code that must be in it, kind, option labels, whose names: None = any type, else the pattern of a name in the file)
SWEEPS = [
    ("content/skills/prayer/src/main/kotlin/org/rsmod/content/skills/prayer/scripts/AltarPraying.kt",
     ("for (type in locTypes.values)", 'label.equals("Pray-at", ignoreCase = true)', "bind(type, index + 1)"),
     "loc", ("pray-at", "pray"), None),
    ("content/quests/src/main/kotlin/org/rsmod/content/quests/magearena/WildernessAccess.kt",
     ('for ((web, slashed) in WaLocs.webs) onLocOpLabel(locTypes, web, "Slash")',),
     "loc", ("slash",), r'find\("(\w+)"\) to find\("\w+"\)'),
    ("content/skills/crafting/src/main/kotlin/org/rsmod/content/skills/crafting/Tanning.kt",
     ("for ((npc, tier) in TanningNpcs.tiers)", "onOpNpc3(npc) { open(tier, npc) }"),
     "npc", ("trade", "tan-hides"), r'val \w+ = find\("(\w+)"\)'),
    # Fishing binds every "Fishing spot" npc type's ops by FishingMethod.resolve. Taught narrow: only the "memberfish"
    # spots' Big Net and Harpoon (generic(): big net -> BigNet; harpoon -> SharkHarpoon for memberfish), and only while
    # the loop, the skips and both rules are in the code. The names are cache types, so a pattern ("like", regex) on the
    # internal name, without the Fishing Contest's and the unsupported spots.
    ("content/skills/fishing/src/main/kotlin/org/rsmod/content/skills/fishing/scripts/Fishing.kt",
     ("for (type in npcTypes.values)", 'name.equals("Fishing spot", ignoreCase = true)',
      "UNSUPPORTED_SPOTS.any { type.internalName.orEmpty().contains(it) }",
      "type.internalName.orEmpty().startsWith(CONTEST_SPOT_PREFIX)",
      "FishingMethod.resolve(op, ops, type.internalName.orEmpty()) ?: continue", "registerOp(type, index + 1, method)",
      '"big net" -> BigNet', 'if ("big net" in spotOps || internalName.contains("memberfish")) SharkHarpoon'),
     "npc", ("big net", "harpoon"),
     ("like", r"^(?!0_41_53_)(?!.*(?:minnow|camdozaal|tempoross|lanternfish|fairy2_fakefish|aldarin_special)).*memberfish")),
    # The same loop gives Zul-Andra's sacred eel spot its Bait: SPECIAL_SPOTS maps the internal name to SacredEel before
    # the generic mapping. Taught for that one spot, only while the loop, the skips, the special lookup and its row are in
    # the code.
    ("content/skills/fishing/src/main/kotlin/org/rsmod/content/skills/fishing/scripts/Fishing.kt",
     ("for (type in npcTypes.values)", 'name.equals("Fishing spot", ignoreCase = true)',
      "UNSUPPORTED_SPOTS.any { type.internalName.orEmpty().contains(it) }",
      "type.internalName.orEmpty().startsWith(CONTEST_SPOT_PREFIX)",
      "FishingMethod.resolve(op, ops, type.internalName.orEmpty()) ?: continue", "registerOp(type, index + 1, method)",
      "val special = SPECIAL_SPOTS.entries.firstOrNull { internalName.contains(it.key) }", "return special.value[op]",
      '"snakeboss_fishingspot" to mapOf("bait" to SacredEel)'),
     "npc", ("bait",), ("like", r"^snakeboss_fishingspot$")),
    # StashScript binds op1 (Build) and op2 (Search) on every emote clue step's STASH unit, read from the cache's
    # cluehelper_clue_emote rows (hidey_hole_loc), at most 32 a tier. Taught for the one unit a release added: hh_master002
    # (rev243 row cluehelper_emote_master_12, Zul-Andra, the master tier's 25 units), only while the loop, both binds, the
    # emote filter and the unit row are in the code.
    ("content/other/treasure-trails/src/main/kotlin/org/rsmod/content/other/trails/StashScript.kt",
     ("for (stash in stashes) {", "val type = locTypes[stash.loc] ?: continue", "onOpLoc1(type) { build(stash) }",
      "onOpLoc2(type) { search(stash) }",
      ".filter { it.tier == tier && it.kind == ClueKind.Emote && it.stashLoc != null }",
      "out += Stash(loc, tier, bit, byLoc.getValue(loc).outfit, varbit)"),
     "loc", ("build", "search"), ("like", r"^hh_master002$")),
]


# Loops over every loc type that bind an option by its label, bound here as the game binds them: the first option whose
# trimmed text equals the label, case ignored (game_slot), on each type the loop takes, and only while every listed block
# is in the code. (source file, blocks that must all be in it, label, display names the loop takes: None = any)
# A block is whole lines, indentation included, in one piece: a line added inside it (a new `continue`, a new condition)
# or taken out breaks it. Blank lines and comments are left out on both sides (comments: code_only).
# Cooking.kt: startup() calls bindHeatSources() (the call line itself, not the definition), which binds the first "Cook"
# option of every loc type (one that isn't a known heat source is taken as a range), unless a script already bound that
# slot, which then has its own handler.
# DepositBoxScript.kt: a loc type whose display name, lowercased, is one of three, has its "deposit" option bound unless
# that slot is already claimed. The display name is the cache's (types[...]["name"]), not the internal name.
def _block(*lines):
    return "\n".join(lines)


TYPE_SWEEPS = [
    ("content/skills/cooking/src/main/kotlin/org/rsmod/content/skills/cooking/scripts/Cooking.kt",
     (_block("    override fun ScriptContext.startup() {",
             "        bindHeatSources()"),
      _block("    private fun ScriptContext.bindHeatSources() {",
             "        val lumbridgeRange = locTypes[cooking_locs.lumbridge_range].id",
             "        val hosidiusRanges = setOf(locTypes[cooking_locs.hosidius_oven].id)",
             "        var ranges = 0",
             "        var fires = 0",
             "        var cookOps = 0",
             "        for (type in locTypes.values) {",
             '            val cookOp = type.op.indexOfFirst { it?.trim().equals("Cook", ignoreCase = true) }',
             "            val heat = type.heatSource() ?: if (cookOp >= 0) HeatSource.Range else continue",
             "            val bonus =",
             "                when (type.id) {",
             "                    lumbridgeRange -> RangeBonus.Lumbridge",
             "                    in hosidiusRanges -> RangeBonus.Hosidius",
             "                    else -> RangeBonus.None",
             "                }",
             "            for (recipe in CookingData.heat) {",
             "                val raw = obj(recipe.raw)",
             "                if (!recipe.fire && heat == HeatSource.Fire) {",
             '                    onOpLocU(type, raw) { mes("This can only be cooked on a range.") }',
             "                    continue",
             "                }",
             "                onOpLocU(type, raw) { cookAll(it.loc, it.type, heat, recipe, bonus) }",
             "            }",
             "            if (cookOp >= 0) {",
             "                bindCookOp(type, cookOp + 1, heat, bonus)"),
      _block("    private fun ScriptContext.bindCookOp(",
             "        type: UnpackedLocType,",
             "        op: Int,",
             "        heat: HeatSource,",
             "        bonus: RangeBonus,",
             "    ) {",
             "        when (op) {",
             *(f"            {n} -> if (!isLocOpBound(type, {n})) onOpLoc{n}(type) "
               f"{{ cookFromInventory(it.loc, it.type, heat, bonus) }}" for n in range(1, 6)),
             "        }")),
     "Cook", None),
    ("content/interfaces/bank/src/main/kotlin/org/rsmod/content/interfaces/bank/scripts/DepositBoxScript.kt",
     (_block("    override fun ScriptContext.startup() {",
             "        var bound = 0",
             "        for (type in locTypes.values) {",
             "            if (!type.name.isDepositBoxName()) {",
             "                continue",
             "            }",
             '            val op = type.op.indexOfFirst { it?.trim().equals("deposit", ignoreCase = true) } + 1',
             "            if (op > 0 && bindLocOp(type, op)) {",
             "                bound++",
             "            }",
             "        }"),
      _block("    private fun String.isDepositBoxName(): Boolean {",
             "        val name = lowercase()",
             '        return name == "bank deposit box" || name == "deposit box" || name == "bank deposit chest"',
             "    }"),
      _block("    private fun ScriptContext.bindLocOp(type: UnpackedLocType, op: Int): Boolean {",
             "        val event =",
             "            when (op) {",
             *(f"                {n} -> LocEvents.Op{n}::class.java" for n in range(1, 6)),
             "                else -> return false",
             "            }",
             "        if (eventBus.isClaimed(event, type.id)) {",
             "            return false",
             "        }",
             "        when (op) {",
             *(f"            {n} -> onOpLoc{n}(type) {{ open() }}" for n in range(1, 6)))),
     "deposit", {"bank deposit box", "deposit box", "bank deposit chest"}),
]


def _lines(text):
    """Non-blank lines, trailing spaces cut, framed by newlines: a block found in it is whole lines."""
    return "\n" + "\n".join(x.rstrip() for x in text.split("\n") if x.strip()) + "\n"


def type_sweeps(root):
    """[(label, display names or None)] of the TYPE_SWEEPS whose every block is in the code (comments stripped)."""
    out = []
    for path, marks, label, names in TYPE_SWEEPS:
        code = read_code(root, path)
        if code is not None and all(_lines(m) in _lines(code) for m in marks):
            out.append((label, names))
    return out


def bind_type_sweeps(root, b, types):
    """The loops of TYPE_SWEEPS, bound on every loc type of the cache they take."""
    for label, names in type_sweeps(root):
        for tid, t in types["loc"].items():
            if names is not None and (t.get("name") or "").lower() not in names:
                continue
            slot = game_slot(t.get("ops"), label)
            if slot:
                b.add("loc", ("loc", tid), slot, "type sweep: " + label)


# Four more loops the scan can't see, each bound here only on the exact option the game binds (one slot of one type),
# and only while every listed block is in the code (whole lines, as TYPE_SWEEPS). (source files and their blocks, kind,
# label for the report, how the game picks the slot of one type: types -> {type id: slot}, from the cache or a tsv)
# BankBooth.kt: bindBanksByOp() binds the "Use" of every loc whose display name holds "bank chest" (no "Bank" option).
# GrandExchangeScript.kt: bindBankCollect() binds the "Collect" of every loc named as a bank (a word "bank" once its
# <...> tags are out) or with a "Bank" option.
# shops.tsv: GenericShopsScript.kt binds each shop's `npc <name> <slot>` row on that slot (only a `shop` row's).
# thieving.tsv: Thieving.kt binds the first "Pickpocket" / "Steal-from" option of each npc a `pickpocket` row lists.
# Its `alias` rows (manual_shops.tsv) are bound too: each on its op, when its store title is a `shop` row's (#1699).
# What the loops also take is not taught (narrow, fails closed): other names in those loops, the `npc` rows of
# currency_shops.tsv and manual_shops.tsv, thieving_extra.tsv, and the npcs Thieving.kt takes by display name only.
BANK_KT = "content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/banks/BankBooth.kt"
GE_KT = "content/interfaces/grand-exchange/src/main/kotlin/org/rsmod/content/interfaces/ge/scripts/GrandExchangeScript.kt"
SHOPS_KT = "content/generic/generic-shops/src/main/kotlin/org/rsmod/content/generic/shops/GenericShopsScript.kt"
SHOPS_DATA = "content/generic/generic-shops/src/main/kotlin/org/rsmod/content/generic/shops/GenericShopData.kt"
SHOPS_TSV = "content/generic/generic-shops/src/main/resources/org/rsmod/content/generic/shops/shops.tsv"
# GenericShopData.FILES, in its order: shops.tsv, currency_shops.tsv, manual_shops.tsv.
SHOP_FILES = (SHOPS_TSV, SHOPS_TSV.replace("/shops.tsv", "/currency_shops.tsv"),
              SHOPS_TSV.replace("/shops.tsv", "/manual_shops.tsv"))
THIEVING_KT = "content/skills/thieving/src/main/kotlin/org/rsmod/content/skills/thieving/Thieving.kt"
THIEVING_DATA = "content/skills/thieving/src/main/kotlin/org/rsmod/content/skills/thieving/ThievingData.kt"
THIEVING_TSV = "content/skills/thieving/src/main/resources/org/rsmod/content/skills/thieving/thieving.tsv"


def _kotlin_lower_trim(op):
    return None if op is None else kotlin_trim(op).lower()


BANK_CONFIGS = "content/generic/generic-locs/src/main/kotlin/org/rsmod/content/generic/locs/banks/BankConfigs.kt"
BANK_BOOTH_GROUP = ("aide_bankbooth", "aide_bankbooth_multi")  # BankConfigs.kt: the two types given content.bank_booth


def _bank_chest_use(types, root, syms=None):
    """BankBooth.bindBanksByOp: the content.bank_booth types (BankConfigs.kt) are skipped; ops trimmed and lower cased; a
    "bank" option is bound instead (continue); else the first "use" of a type whose name holds "bank chest", case
    ignored."""
    out = {}
    group = {syms["loc"].get(n) for n in BANK_BOOTH_GROUP} if syms else set()
    for tid, t in types["loc"].items():
        if tid in group:
            continue
        ops = [_kotlin_lower_trim(x) for x in (t.get("ops") or [])]
        if "bank" in ops or "use" not in ops:
            continue
        if "bank chest" in (t.get("name") or "").lower():
            out[tid] = ops.index("use") + 1
    return out


def _bank_collect(types, root):
    """GrandExchangeScript.bindBankCollect: a bank name (isBankLoc) or a "Bank" option (case ignored, not trimmed); then
    the first "Collect" option (case ignored, not trimmed), slots 1-5."""
    out = {}
    for tid, t in types["loc"].items():
        ops = t.get("ops") or []
        words = re.sub(r"<[^>]*>", "", t.get("name") or "").split(" ")
        if not (any(kotlin_equals_ignore_case(w, "bank") for w in words)
                or any(x is not None and kotlin_equals_ignore_case(x, "Bank") for x in ops)):
            continue
        slot = next((i + 1 for i, x in enumerate(ops) if x is not None and kotlin_equals_ignore_case(x, "Collect")), 0)
        if 1 <= slot <= 5:
            out[tid] = slot
    return out


def _tsv_lines(root, path):
    """GenericShopData / ThievingData: each line's end trimmed, blank and # lines left out, split on tabs. None: no file."""
    try:
        with open(os.path.join(root, path), encoding="utf-8") as f:
            text = f.read()
    except FileNotFoundError:
        return None
    return [x.rstrip().split("\t") for x in text.split("\n") if x.strip() and not x.rstrip().startswith("#")]


def _shop_npcs(types, root, syms):
    """shops.tsv's `npc <name> <slot>` rows under a `shop` row (a `vendor` row's are dropped by the flush)."""
    out, header = {}, None
    for c in _tsv_lines(root, SHOPS_TSV) or []:
        if c[0] in ("shop", "vendor"):
            header = c[0]
        elif c[0] == "npc" and header == "shop" and len(c) >= 3 and c[2].isdigit() and 1 <= int(c[2]) <= 5:
            tid = syms["npc"].get(c[1])
            if tid is not None and tid in types["npc"]:
                out[tid] = int(c[2])
    # manual_shops.tsv's `alias <npc> <op> <store title>` rows (rsmod-backlog#1699): GenericShopData adds each to the
    # store of that title, so the script binds it on that op like an npc row. GenericShopData reads its FILES as one
    # list, so an alias row in any of them counts; a title no `shop` row has fails the boot there, so it binds nothing.
    rows = [c for path in SHOP_FILES for c in (_tsv_lines(root, path) or [])]
    titles = {c[7] for c in rows if c[0] == "shop" and len(c) >= 8}
    for c in rows:
        if c[0] == "alias" and len(c) >= 4 and c[2].isdigit() and 1 <= int(c[2]) <= 5 and c[3] in titles:
            tid = syms["npc"].get(c[1])
            if tid is not None and tid in types["npc"]:
                out.setdefault(tid, int(c[2]))
    return out


def _thieving_npcs(types, root, syms):
    """thieving.tsv's `pickpocket` rows: each listed npc's first option that is "pickpocket" or "steal from" once lower
    cased, '-' made ' ' and trimmed (Thieving.kt's normalizedOp)."""
    out = {}
    for c in _tsv_lines(root, THIEVING_TSV) or []:
        if c[0] != "pickpocket" or len(c) < 3:
            continue
        for name in c[2].split(","):
            tid = syms["npc"].get(name)
            if tid is None or tid not in types["npc"]:
                continue
            norm = [None if x is None else kotlin_trim(x.lower().replace("-", " ")) for x in types["npc"][tid].get("ops") or []]
            slot = next((i + 1 for i, x in enumerate(norm) if x in ("pickpocket", "steal from")), 0)
            if 1 <= slot <= 5:
                out.setdefault(tid, slot)
    return out


LABEL_LOOPS = [
    ("bank chest Use", "loc", lambda types, root, syms: _bank_chest_use(types, root, syms),
     [(BANK_KT, (_block("    override fun ScriptContext.startup() {",
                        "        onOpLoc2(content.bank_booth) { openBank() }",
                        "        bindBanksByOp()"),
                 _block("        for (type in locTypes.values) {",
                        "            if (type.isContentType(content.bank_booth)) {",
                        "                continue",
                        "            }",
                        "            val ops = type.op.map { it?.trim()?.lowercase() }",
                        '            val bank = ops.indexOf("bank") + 1',
                        "            if (bank > 0) {",
                        "                if (bindLocOp(type, bank)) booths++",
                        "                continue",
                        "            }",
                        '            val use = ops.indexOf("use") + 1',
                        '            if (use > 0 && type.name.contains("bank chest", ignoreCase = true)) {',
                        "                if (bindLocOp(type, use)) chests++",
                        "            }",
                        "        }"),
                 _block("        if (eventBus.isClaimed(bound, type.id)) {",
                        "            return false",
                        "        }",
                        "        when (op) {",
                        *(f"            {n} -> onOpLoc{n}(type) {{ openBank() }}" for n in range(1, 6)),
                        "        }"))),
      # Framed by their opening and closing lines: a third find() or booth() added inside turns the loop off.
      (BANK_CONFIGS, (_block("internal object BankLocs : LocReferences() {",
                             '    val bankbooth = find("aide_bankbooth")',
                             '    val bankbooth_multi = find("aide_bankbooth_multi")',
                             "}"),
                      _block("    init {",
                             "        booth(bank_locs.bankbooth)",
                             "        booth(bank_locs.bankbooth_multi)",
                             "    }"),
                      _block("    private fun booth(type: LocType) {",
                             "        edit(type) { contentGroup = content.bank_booth }",
                             "    }")))]),
    ("bank Collect", "loc", lambda types, root, syms: _bank_collect(types, root),
     [(GE_KT, (_block("        val banks = bindBankCollect()"),
               _block("    private fun ScriptContext.bindBankCollect(): Int {",
                      "        var bound = 0",
                      "        for (type in locTypes.values) {",
                      '            val bankOp = type.op.any { it.equals("Bank", ignoreCase = true) }',
                      "            if (!isBankLoc(type.name) && !bankOp) {",
                      "                continue",
                      "            }",
                      '            val slot = type.op.indexOfFirst { it.equals("Collect", ignoreCase = true) } + 1',
                      "            if (slot !in 1..5 || isLocOpClaimed(slot, type.id)) {",
                      "                continue",
                      "            }",
                      "            onOpLocSlot(type, slot) { openCollectionBox() }",
                      "            bound++",
                      "        }",
                      "        return bound",
                      "    }"),
               _block("internal fun isBankLoc(name: String): Boolean =",
                      """    name.replace(Regex("<[^>]*>"), "").split(' ').any { it.equals("bank", ignoreCase = true) }""")))]),
    ("shops.tsv", "npc", _shop_npcs,
     [(SHOPS_KT, (_block("            for ((npcName, op) in shop.npcs) {",
                         "                val npc = GenericShopNpcs.byName.getValue(npcName)",
                         "                onNpcOp(npc, op, shop.title) { target ->",
                         "                    if (with(ShopGates) { shopAllowed(target) }) openShop(shop)",
                         "                }",
                         "            }"),
                  _block("        when (op) {",
                         *(f"            {n} -> onOpNpc{n}(npc) {{ this.action(it.npc) }}" for n in range(1, 6)),
                         '            else -> error("Invalid op $op for $npc in $title")',
                         "        }"))),
      (SHOPS_DATA, (_block('    private val FILES = listOf("shops.tsv", "currency_shops.tsv", "manual_shops.tsv")'),
                    _block('                "npc" -> npcs.add(parts[1] to parts[2].toInt())'),
                    _block('                "alias" -> aliases.add(Triple(parts[1], parts[2].toInt(), parts[3]))'),
                    _block("        for ((npc, op, title) in aliases) {",
                           "            val index = shops.indexOfFirst { it.title == title }"),
                    _block("                    shop.npcs + (npc to op),")))]),
    ("thieving.tsv", "npc", _thieving_npcs,
     [(THIEVING_KT, (_block("        for (pickpocket in ThievingData.pickpockets) {",
                            "            for (name in pickpocket.npcs) {",
                            "                val npc = npcTypes[ThievingNpcs.byName.getValue(name)]",
                            "                if (bindPickpocket(npc, pickpocket, registeredNpcs)) listedNpcs++",
                            "            }",
                            "        }"),
                     _block('        val op = type.op.indexOfFirst { it?.normalizedOp() == "pickpocket" || it?.normalizedOp() == "steal from" } + 1',
                            "        if (op == 0 || !registered.add(type.id)) return false"),
                     _block("        if (eventBus.isClaimed(bound, type.id)) return false",
                            "        when (op) {",
                            *(f"            {n} -> if (!isNpcOpBound(type, {n})) onOpNpc{n}(type) "
                              f"{{ pickpocket(it.npc, pickpocket, op, type.name) }}" for n in range(1, 6)),
                            "        }"),
                     _block("    private fun String.normalizedOp(): String = lowercase().replace('-', ' ').trim()"))),
      (THIEVING_DATA, (_block('            listOf("thieving.tsv", "thieving_extra.tsv").flatMap { name ->'),
                       _block("                            npcs = h[2].split(','),")))]),
]


def label_loops(root):
    """The labels of the LABEL_LOOPS whose every block is in the code (comments stripped)."""
    out = []
    for label, kind, pick, files in LABEL_LOOPS:
        ok = True
        for path, marks in files:
            code = read_code(root, path)
            ok = ok and code is not None and all(_lines(m) in _lines(code) for m in marks)
        if ok:
            out.append(label)
    return out


def bind_label_loops(root, b, types, syms):
    """The LABEL_LOOPS still in the code, bound on the one slot of each type the game binds."""
    on = set(label_loops(root))
    for label, kind, pick, files in LABEL_LOOPS:
        if label in on:
            for tid, slot in pick(types, root, syms).items():
                b.add(kind, (kind, tid), slot, "label loop: " + label)


def code_only(text):
    """Kotlin without its comments: a commented-out sweep binds nothing."""
    return re.sub(r"(?m)(?:^|(?<=\s))//.*$", "", re.sub(r"/\*.*?\*/", "", text, flags=re.S))


def read_code(root, path):
    """A source without its comments, or None: missing, or holding what comment stripping can't be trusted with
    (comment_tricks, 12-24 review 5: what these readers decide must not be hidden by a comment trick)."""
    try:
        with open(os.path.join(root, path), encoding="utf-8", newline="") as f:
            raw = f.read()
    except FileNotFoundError:
        return None
    if comment_tricks(raw, PINNED_RAW.get(path, ())):
        return None
    return code_only(raw.replace("\r\n", "\n"))  # no lone CR is left: the text as a reader in text mode sees it


def sweeps(root):
    """[(kind, labels, names or None)] of the sweeps whose code is in these sources."""
    out = []
    for path, marks, kind, labels, names in SWEEPS:
        code = read_code(root, path)
        if code is None:
            continue  # missing, or comments that can't be stripped safely: no sweep counts (fails closed)
        if all(m in code for m in marks):
            if isinstance(names, tuple):  # ("like", regex): the types whose internal name it matches
                out.append((kind, labels, re.compile(names[1])))
            else:
                out.append((kind, labels, None if names is None else set(re.findall(names, code))))
    return out


def as_list(v):
    return [] if v is None else v if isinstance(v, list) else [v]


def arena_parts(root):
    """Which parts of an [arena] these sources attach: BossArena.kt must have the function AND call it for each spec."""
    code = read_code(root, ARENA)
    if code is None:
        return set()
    return {p for p in ("Entry", "Peek", "Exit", "Heal", "Notices")
            if re.search(rf"(?m)^\s*bind{p}\(spec\)\s*$", code) and f"fun ScriptContext.bind{p}(spec: BossSpec)" in code}


def arena_steps(arena, parts):
    """[(kind, name, label, how)] BossArena.kt tries to bind from one spec's [arena], in its order: bindEntry, bindPeek,
    bindNotices, bindHeal, bindExit (startup(): one spec after another). how: "entry", "peek", "heal", "exit", or
    ("notice", say or None) for a notice of the boot's shape (any other shape fails the boot: nothing here)."""
    steps = []
    entry, ex, heal = arena.get("entry"), arena.get("exit"), arena.get("heal")
    if isinstance(entry, dict) and entry.get("kind") == "loc_op":
        if "Entry" in parts:
            steps += [("loc", n, o, "entry") for n in as_list(entry.get("target")) for o in as_list(entry.get("op"))]
    if isinstance(entry, dict) and "Peek" in parts:
        # bindPeek binds `peek` on every target and peek_npc whatever the entry's kind (12-24 review: a peek on an
        # entry that is no loc_op binds first, and a notice on that option after it is skipped by the game)
        steps += [("loc", n, o, "peek") for n in as_list(entry.get("target")) for o in as_list(entry.get("peek"))]
        steps += [("npc", n, o, "peek") for n in as_list(entry.get("peek_npc")) for o in as_list(entry.get("peek_npc_op"))]
    if "Notices" in parts and isinstance(arena.get("notices"), list):
        for t in arena["notices"]:  # one label, one loc: no lists
            got = notice_shape(t)
            # a notice of any other shape fails the boot (bindNotices' error()): it is reported, never dropped
            steps.append(("loc", got[0], got[1], ("notice", got[2])) if got else ("loc", None, None, ("bad notice", t)))
    if isinstance(heal, dict) and "Heal" in parts:
        steps += [("loc", n, o, "heal") for n in as_list(heal.get("target")) for o in as_list(heal.get("op"))]
    if isinstance(ex, dict) and ex.get("kind") == "loc_op" and isinstance(ex.get("land"), list) and "Exit" in parts:
        steps += [("loc", n, o, "exit") for n in as_list(ex.get("target")) for o in as_list(ex.get("op"))]
    return steps


def arena_options(arena, parts):
    """(kind, name, label) of every option one spec's [arena] binds on its own (a notice only with words in its say);
    without an area it binds none. Which binder of an option wins across specs is game_binds'."""
    if not arena.get("area"):
        return []
    return [(k, n, o) for k, n, o, how in arena_steps(arena, parts)
            if not (isinstance(how, tuple) and (how[0] != "notice" or how[1] is not None and not has_words(how[1])))]


def notice_shape(t):
    """(loc, op, say or None) of a notice the boot accepts (a loc, an op, exactly one of say and scoreboard); else None."""
    if not (isinstance(t, dict) and isinstance(t.get("loc"), str) and isinstance(t.get("op"), str)):
        return None
    say, board = t.get("say"), t.get("scoreboard")
    if isinstance(say, str) == isinstance(board, str):
        return None
    return t["loc"], t["op"], say


def has_words(say):
    """A `say` the player can read: a visible character outside <...> tags (12-24 review: strip() took a tab or an NBSP
    for blank but a zero-width space, a lone colour tag or <br> for words). Visible: not a space, separator, control or
    format character (Unicode C* and Z*), so "..." or "?" counts (12-24 review: a false red). The game prints any text."""
    import unicodedata
    return any(unicodedata.category(c)[0] not in "CZ" for c in re.sub(r"<[^<>]*>", "", say))


# Kotlin's String.trim() (Char.isWhitespace): Java's whitespace (tab to CR, U+001C-U+001F) and the Unicode space,
# line and paragraph separators, NBSP included. Python's strip() differs: it also takes U+0085, and the same otherwise.
KOTLIN_WS = "\t\n\x0b\x0c\r\x1c\x1d\x1e\x1f"


def kotlin_trim(s):
    import unicodedata

    def ws(c):
        return c in KOTLIN_WS or unicodedata.category(c) in ("Zs", "Zl", "Zp")
    a, b = 0, len(s)
    while a < b and ws(s[a]):
        a += 1
    while b > a and ws(s[b - 1]):
        b -= 1
    return s[a:b]


def kotlin_equals_ignore_case(a, b):
    """Kotlin's String.equals(other, ignoreCase = true): the same length, and each pair of chars equal, or equal upper
    cased, or equal lower cased, one char at a time as Java's Character.toUpperCase/toLowerCase map them: no 'ß' to
    'SS'; 'İ' lower cased is 'i' (Python gives 'i' and a combining dot)."""
    def one(c, f):
        x = f(c)
        if len(x) == 1:
            return x
        return "i" if c == "\u0130" and f is str.lower else c
    return len(a) == len(b) and all(x == y or one(x, str.upper) == one(y, str.upper) or one(x, str.lower) == one(y, str.lower)
                                    for x, y in zip(a, b))


def game_slot(ops, label):
    """BossArena.kt's slot for a label: the first option whose trimmed text equals it, case ignored (12-24 review:
    ["Read ", "Read"] is slot 1 in the game, slot 2 by lower() equality)."""
    for i, op in enumerate(ops or []):
        if op is not None and kotlin_equals_ignore_case(kotlin_trim(op), label):
            return i + 1
    return None


def game_coord(xz, level=None):
    """BossSpec.kt's coord(): (x, z, level); level = the given number, else the corner's third, else 0. None: the boot fails."""
    def num(v):
        return isinstance(v, (int, float)) and not isinstance(v, bool)
    if not (isinstance(xz, list) and len(xz) >= 2 and num(xz[0]) and num(xz[1])):
        return None
    lvl = int(level) if num(level) else int(xz[2]) if len(xz) > 2 and num(xz[2]) else 0
    return int(xz[0]), int(xz[1]), lvl


def game_area(area):
    """((x1, z1), (x2, z2), level) as the game reads `area` (southWest = coord(it[0], it[2]), northEast = coord(it[1],
    it[2])); None when the game would not boot on it or the two corners are on different levels (fail closed)."""
    if not (isinstance(area, list) and len(area) >= 3):
        return None
    sw, ne = game_coord(area[0], area[2]), game_coord(area[1], area[2])
    if sw is None or ne is None or sw[2] != ne[2]:
        return None
    return (min(sw[0], ne[0]), min(sw[1], ne[1])), (max(sw[0], ne[0]), max(sw[1], ne[1])), sw[2]


# Tiles around the area a notice's loc may stand on (a sign at the door, the loc's own size). Every placement of the
# loc type must be this boss's: here, or a tile its own stand_ins use (own_tile). Run 12-24 on the real cache: see
# the rehearsal's OPNEW-NOTICE lines for each current notice.
NEAR = 3


def stand_in_places(arena):
    """{loc name: [((x, z, level), from or None)]} of the spec's stand_ins (BossArenas.standInsOf): at startup `into`
    goes on `at`, in place of the placed `from` there, or on its own without a `from`."""
    out = {}
    rows = arena.get("stand_ins")
    for s in rows if isinstance(rows, list) else []:
        if isinstance(s, dict) and isinstance(s.get("into"), str):
            at = game_coord(s.get("at"))
            if at is not None:
                out.setdefault(s["into"], []).append((at, s.get("from") if isinstance(s.get("from"), str) else None))
    return out


def where_placed(tid, name, placed, children_of, stand_ins, loc_id):
    """Every tile loc type [tid] stands on: the cache map (itself, or a child of a placed multiloc) and every spec's
    stand_ins that put it there (one with a `from` only where the map has that `from`: placeStandIn warns and places
    nothing otherwise). [loc_id](name) -> id or None. -> [(x, z, level)]"""
    out = [(p[2], p[3], p[4]) for p in placed if p[0] == "loc" and (p[1] == tid or tid in children_of(p[1]))]
    for spec in stand_ins:
        for at, frm in spec.get(name, []):
            fid = loc_id(frm) if frm is not None else None
            if frm is None or any(p[0] == "loc" and p[1] == fid and (p[2], p[3], p[4]) == at for p in placed):
                out.append(at)
    return out


def own_tile(at, arena):
    """Is [at] this boss's: in its area or NEAR tiles round it on its level, or a tile its own stand_ins use (the
    tablet by Amoxliatl's ruins door is thousands of tiles from her chamber, Vardorvis's 4 from his ring: 12-24 review)."""
    box = game_area(arena.get("area"))
    if box is not None:
        (x1, z1), (x2, z2), level = box
        if at[2] == level and x1 - NEAR <= at[0] <= x2 + NEAR and z1 - NEAR <= at[1] <= z2 + NEAR:
            return True
    return any(at == t for rows in stand_in_places(arena).values() for t, _f in rows)


# tools/ci: a far tile named as one boss's own, for one notice loc. A guarded list (its name matches baseline_ratchet's
# `*_allow*.tsv`: a new row needs ratchet-guard's named reason in the SHIP) with a mapped fixture (features.toml).
PLACES = "notice_places_allow.tsv"


def notice_places(root):
    """({(spec file, loc): {(x, z, level)}}, problems) of tools/ci/notice_places_allow.tsv: rows `<spec key> <loc>
    <x,z,level> <why>`, tab separated. A notice loc placed farther than NEAR from its arena, and not on one of the spec's
    own stand-in tiles, counts only on a tile named here (Vardorvis's lore chest stands 11 tiles from his ring: run
    51523053733). A row that can't be read is a problem; so is one with no why, and one that names no real far
    placement of a notice game_binds judged (game_binds: no dead rows)."""
    out, bad = {}, []
    try:
        with open(os.path.join(root, "tools", "ci", PLACES), encoding="utf-8") as f:
            lines = f.read().split("\n")
    except FileNotFoundError:
        return out, bad
    for n, x in enumerate(lines, 1):
        x = x.rstrip("\r")
        if not x.strip() or x.startswith("#"):
            continue
        c = x.split("\t")
        m = re.fullmatch(r"(-?\d+),(-?\d+),(\d+)", c[2]) if len(c) == 4 else None
        if not m or not re.fullmatch(r"[a-z0-9_]+", c[0]) or not re.fullmatch(r"[a-z0-9_]+", c[1]) or not c[3].strip():
            bad.append(f"{PLACES}:{n}: can't read '{x[:80]}' (spec, loc, x,z,level, why: four tab-separated cells)")
            continue
        out.setdefault((c[0] + ".toml", c[1]), set()).add(tuple(int(v) for v in m.groups()))
    return out, bad


# What may follow BossSpecFiles.all's list (spec_keys), no Kotlin grammar parsed (12-24 manager): nothing more on the
# line of its `)`, then (blank lines and comments aside) a NEW line that is exactly `}`, or that starts with an optional
# visibility, one of these keywords and a name. No annotation, no other modifier: a wider shape is a human's change.
NEXT_LINE = re.compile(r"(?:\}|(?:(?:public|private|internal) )?(?:val|var|fun|object|class) [A-Za-z_]\w*\b.*)")


def spec_keys(root):
    """(the spec keys the game loads, in its order: BossSpecFiles.all in BossSpec.kt, or None, why). The game reads only
    these (BossSpecLoader.loadAll); a draft or a quest boss's file in the folder binds nothing (12-24 review N2)."""
    try:
        with open(os.path.join(root, SPEC_KT), encoding="utf-8", newline="") as f:  # raw: a lone CR stays one
            raw = f.read()
    except FileNotFoundError:
        if not os.path.isdir(os.path.join(root, SPECS)):
            return [], None  # no boss specs at all: nothing to read
        return None, f"{SPEC_KT} is missing: no boss spec counts"
    # ONE exact shape, fail closed (12-24 reviews: a call, a `+`, `?.let`, an accessor or a comment trick after the list
    # is another list than the one read here): raw_list, on the raw text alone; no comment stripping decides what is code.
    names, why = raw_list(raw)
    if why:
        return None, f"{SPEC_KT}: {why}; teach op_new.py"
    return names, None


# The region from `val all` to the next declaration, on the RAW text (12-24 review 4: comment stripping is a parser too:
# `/*` inside a `//` comment, or a lone CR that ends a Kotlin line comment but not this reader's, hid real code). Each
# line is one of these whole shapes; nothing is parsed.
# The object's own line, at a line's start (12-24 review 5: a decoy copy in a raw string or a block comment), then the
# declaration's line, nothing between them (no annotation, no comment).
RAW_OBJECT = re.compile(r"(?m)^(?:public |internal )?object BossSpecFiles \{\r?$")
RAW_ALL = re.compile(r"\n[ \t]*(?:(?:public|internal|private) )?val all: List<String> = listOf\(")
RAW_ITEM = re.compile(r'"([a-z0-9_]+)",?')
RAW_COMMENT = re.compile(r"//[^\r\n]*")
RAW_KDOC = re.compile(r"/\*\*[^*/\r\n]*\*/")  # one line of KDoc, nothing starred or slashed inside: BossSpec.kt's own
# Block comments a file may hold where comment tricks are refused (comment_tricks): whole lines only, never nested.
BLOCK_ONE = re.compile(r"[ \t]*/\*\*?(?:(?!\*/|/\*).)*\*/[ \t]*")      # /** one line */
BLOCK_OPEN = re.compile(r"[ \t]*/\*\*?[ \t]*")                         # /** alone on its line
BLOCK_MID = re.compile(r"[ \t]*\*(?!/)(?:(?!\*/|/\*).)*")              #  * a line of it
BLOCK_CLOSE = re.compile(r"[ \t]*\*/[ \t]*")                           #  */ alone on its line


# The raw strings the real sources hold today, pinned line for line (12-24 review 5: a raw string can hold a decoy; one
# of these can't, and a new one is a human's change to this list).
PINNED_RAW = {ARENA: ('        val REQ = Regex("""(\\w+)\\s*>=\\s*(\\d+)""")',)}


def comment_tricks(raw, pinned=()):
    """Why comment stripping can't be trusted on this text (None = it can), 12-24 reviews 4 and 5: a raw string (but a
    pinned line), a lone CR (it ends a Kotlin line comment, not this reader's), or a `/*` / `*/` that is not part of a
    whole-line block comment of the shapes above (a `/*` inside a `//` comment, a nested or trailing one, one in a string)."""
    if re.search(r"\r(?!\n)", raw):
        return "a lone CR"
    inside = False
    for n, x in enumerate(raw.split("\n"), 1):
        x = x[:-1] if x.endswith("\r") else x
        if '"""' in x and x not in pinned:
            return f'line {n}: a raw string (`"""`) not pinned in op_new.py: {x.strip()[:60]!r}'
        if inside:
            if BLOCK_CLOSE.fullmatch(x):
                inside = False
            elif not BLOCK_MID.fullmatch(x):
                return f"line {n}: {x.strip()[:60]!r} inside a block comment"
        elif "/*" in x or "*/" in x:
            if BLOCK_OPEN.fullmatch(x):
                inside = True
            elif not BLOCK_ONE.fullmatch(x):
                return f"line {n}: {x.strip()[:60]!r} (a block comment that is not whole lines)"
    return "a block comment that never closes" if inside else None


def raw_list(raw):
    """(names, None) or (None, why): BossSpecFiles.all's list read line by line from the file's own bytes."""
    trick = comment_tricks(raw)
    if trick:
        return None, f"BossSpecFiles.all is not read: BossSpec.kt holds {trick}"
    # The name once, member references (`BossSpecFiles.all`) aside: any second object, however spelled or opened
    # (`: Any() {`, a comment before its `{`, a nested one at column 0), is a second use (12-24 review 6).
    if len(re.findall(r"\bBossSpecFiles\b(?!\.)", raw)) != 1:
        return None, "BossSpecFiles is named more than once (member references aside), or in another spelling"
    o = RAW_OBJECT.search(raw)
    m = RAW_ALL.match(raw, o.end()) if o else None
    if not m:
        return None, "the raw text has no `object BossSpecFiles {` line followed by `val all: List<String> = listOf(`"
    lines = raw[m.end():].split("\n")
    lines = [x[:-1] if x.endswith("\r") else x for x in lines]
    names, k = [], 0
    for k, x in enumerate(lines):  # comment_tricks refused a lone CR in the whole file already
        s = x.strip()
        if k == 0:
            if s:
                return None, f"`listOf(` is followed on its line by {s[:60]!r}"
            continue
        if s == ")":
            break
        if "/*" in s or "*/" in s:
            return None, f"a block comment in BossSpecFiles.all's list: {s[:60]!r}"
        it = RAW_ITEM.fullmatch(s)
        if it:
            names.append(it.group(1))
        elif s and not RAW_COMMENT.fullmatch(s):
            return None, f"BossSpecFiles.all's list holds {s[:60]!r}, not one name or one whole-line comment per line"
    else:
        return None, "BossSpecFiles.all's list has no line that is exactly `)`"
    if not names:
        return None, "BossSpecFiles.all's list is empty"
    for x in lines[k + 1:]:
        s = x.strip()
        if not s or RAW_KDOC.fullmatch(s) or (RAW_COMMENT.fullmatch(s) and "/*" not in s and "*/" not in s):
            continue
        if "/*" in s or "*/" in s or not NEXT_LINE.fullmatch(s):
            return None, f"BossSpecFiles.all's list is followed by {s[:60]!r}, not `}}` or a plain declaration line"
        return names, None
    return None, "nothing follows BossSpecFiles.all's list"


def game_binds(specs, parts, slot_of, placed, children_of, has_map, loc_id=lambda name: None, places=None):
    """What BossArena.kt binds, in its order: each spec of BossSpecFiles.all in turn, its entry, peek, notices, heal
    and exit; a loc option bound already is skipped (isLocOpBound), so the FIRST binder of a loc option wins
    (BossArena.kt:286; 12-24 review N1: a blank notice before a worded one leaves the option saying nothing).
    [specs]: [(file, arena)], every spec the game loads (stand-ins come from all of them, arena or not).
    [slot_of](kind, name, label) -> (id, slot) or None. [loc_id](name) -> id or None. [places]: notice_places().
    -> ([(kind, id, slot, file)] the bindings that do something visible, [problems])."""
    taken, out, unread, used = {}, [], [], set()
    stands = [stand_in_places(a) for _f, a in specs]
    for f, arena in specs:
        if arena.get("area") is None:
            continue  # not an arena: only its stand-ins count (above)
        if not game_area(arena["area"]):
            unread.append(f"{f}: [arena] area {arena['area']!r} is not one the game reads, or its corners are on two levels")
            continue
        for kind, name, label, how in arena_steps(arena, parts):
            if isinstance(how, tuple) and how[0] == "bad notice":
                unread.append(f"{f}: notice {str(how[1])[:80]} is not one the boot reads (a loc, an op, and exactly one of"
                              " say and scoreboard, as strings): the game fails at startup")
                continue
            got = slot_of(kind, name, label) if isinstance(name, str) and isinstance(label, str) else None
            if got is None:
                unread.append(f"{f}: {kind} {name} has no option '{label}'")
                continue
            tid, slot = got
            if (kind, tid, slot) in taken:
                continue  # the game skips it: the first binder of this option stays
            taken[(kind, tid, slot)] = (f, how)
            if isinstance(how, tuple):  # a notice
                say = how[1]
                if say is not None and not has_words(say):
                    unread.append(f"{f}: notice loc {name} '{label}' says nothing (the first notice of that option binds it)")
                    continue
                tiles = where_placed(tid, name, placed, children_of, stands, loc_id) if has_map else []
                if not tiles:
                    unread.append(f"{f}: notice loc {name} '{label}' is not placed in its arena (or {NEAR} tiles round it)")
                    continue
                named = (places or {}).get((f, name), set())
                used |= {(f, name, t) for t in tiles if t in named and not own_tile(t, arena)}
                far = [t for t in tiles if not own_tile(t, arena) and t not in named]
                if far:
                    unread.append(f"{f}: notice loc {name} '{label}' is also placed at {','.join(map(str, far[0]))}, away from"
                                  f" its arena: that copy's option would be bound too ({len(far)} place(s))")
                    continue
            out.append((kind, tid, slot, f))
    for (f, name), tiles in sorted((places or {}).items()):
        for t in sorted(tiles):
            if (f, name, t) not in used:
                unread.append(f"{PLACES}: {f[:-5]} {name} {','.join(map(str, t))} names no far placement of a notice"
                              " of that spec: a dead row; take it out")
    return out, unread


def fingerprint(text, start, end):
    """Of the code from [start] up to [end]; None when either isn't there exactly once."""
    code = " ".join(code_only(text).split())
    if code.count(start) != 1 or (end is not None and code.count(end) != 1):
        return None
    part = code[code.index(start):None if end is None else code.index(end)]
    return hashlib.sha256(part.encode("utf-8")).hexdigest()[:16] if part else None


def agility_locs(root):
    """(objects of agility.tsv that Agility.kt binds, what this check can't read). Unread code or rows: nothing counts as bound."""
    try:
        with open(os.path.join(root, AGILITY_TSV), encoding="utf-8") as f:
            lines = f.read().split("\n")
    except FileNotFoundError:
        return [], []
    unread, out = [], set()
    for name, start, end, known in AGILITY_CODE:
        code = read_code(root, AGILITY + name)
        got = None if code is None else fingerprint(code, start, end)
        if got not in known:
            unread.append(f"{name}: the code that binds agility.tsv changed ({got}); read it, then teach op_new.py")
    for x in lines:
        x = x.rstrip()
        if not x or x.startswith("#"):
            continue
        c = x.split("\t")
        col, least = AGILITY_ROWS.get(c[0], (None, None))
        if least is None or len(c) < least:
            unread.append(f"agility.tsv: can't read the row '{x[:60]}'")
        elif col is not None:
            out.update(c[col].split(","))
    return ([], unread) if unread else (sorted(out), [])


def first_slot(ops):
    """The one option Agility.kt binds: the first that isn't Examine."""
    return next((i + 1 for i, op in enumerate(ops[:5]) if op is not None and op.lower() != "examine"), None)


def bind_agility(root, b, types, syms, unread):
    names, cant = agility_locs(root)
    unread += cant
    for name in names:
        tid = syms["loc"].get(name)
        slot = first_slot(types["loc"][tid]["ops"]) if tid in types["loc"] else None
        if slot:
            b.add("loc", ("loc", tid), slot, "agility.tsv")
        else:
            unread.append(f"agility.tsv: loc {name} has no option to bind")


def bare(name):
    return re.sub(r" \(\d+\)$", "", name)


def swept(kind, name, label, found, child_names=()):
    names = {bare(name), *child_names}

    def named(only):
        if only is None:
            return True
        if isinstance(only, re.Pattern):
            return any(only.search(n) for n in names)
        return bool(names & only)

    return any(kind == k and label.strip().lower() in labels and named(only) for k, labels, only in found)


def square(at):
    x, z = (int(v) for v in at.split(",")[:2])
    return str(((x >> 6) << 8) | (z >> 6))


def new_gaps(base, head, known_base, known_head):
    """The rows [head] has and [base] has not, and known real gaps that now stand in more places. The repo's own gap list
    ({key: map squares}) says which old rows the running server really misses; what it lists passes the release run."""
    out = []
    for key, row in sorted(head.items()):
        old, k = base.get(key), (row["kind"], row["id"], row["op"].rstrip("?"), row["label"])
        if old is None:
            if square(row["at"]) not in known_head.get(k, ()):
                out.append(row)
        elif row["n"] > old["n"] and k in known_head and len(known_head[k]) <= len(known_base.get(k, ())):
            out.append({**row, "more": row["n"] - old["n"]})
    return out


def type_level_area(b):
    """The built area as the running server's C1 judges it (area A: a square with a placed loc or npc whose type, or a
    multi child, has a type-level handler), for every square, whatever the scanned tree's op_coverage.py.

    Long run 51763787443 (12-25): the Kraken's cave entrance bind made map square 9016 built, and the running server
    listed Lieve McCracken's Talk-to there; this scan said nothing. op_coverage.py's static loop took each square once
    (`if sq in sq_b: continue`): a square whose first scripted placement is only content-group scripted went into B and
    was never looked at again (on that release: 358 A squares where 633 qualify). op_coverage.built_areas no longer
    does that, but a base tree from before that fix still would: both scans must judge alike, so this stays.

    Called after every bind is in (scan_specs runs before that loop): from then on the scan's Binds answers any_type()
    for type-level binds only, so the loop's B check is the A check. any_type() has no other caller; handled() asks
    has(), untouched. Fails closed: a Binds without the `by` map or `any_type` this relies on stops the scan, and a
    scan that stops is RED."""
    by = getattr(b, "by", None)
    if not isinstance(by, dict) or not callable(getattr(b, "any_type", None)):
        raise SystemExit("op_coverage's Binds has no `by` map or no any_type(): the built area can't be read; teach op_new.py")
    b.any_type = lambda kind, tid, level="type": level == "type" and bool(by.get((kind, level, tid)))


def scan(root, cache, out):
    """In a process of its own: run the repo's scan with the arena options added; write rows and options it couldn't place."""
    tool = os.path.join(root, "tools", "quest-check")
    sys.dont_write_bytecode = True
    sys.path.insert(0, tool)
    import tomllib
    import op_coverage as oc
    unread, inner, seen, maps = [], oc.scan_specs, [], []
    inner_map = getattr(oc, "load_map", None)
    if inner_map is not None:
        def keep_map(cache):  # the scan reads the map before the specs: keep its placements for the notices
            got = inner_map(cache)
            maps.append(got[0])
            return got
        oc.load_map = keep_map

    def with_arenas(b, resolver, types, syms):
        n = inner(b, resolver, types, syms)
        seen.append(syms)
        keys, why = spec_keys(root)
        places, bad_places = notice_places(root)
        specs = []
        if keys is None:
            unread.append(why)
        for key in keys or []:  # the game's files, in the game's order (BossSpecLoader.loadAll)
            path = os.path.join(root, SPECS, key + ".toml")
            if not os.path.isfile(path):
                unread.append(f"{key}.toml: in BossSpecFiles.all but not in {SPECS} (the boot fails)")
                continue
            with open(path, "rb") as fh:
                arena = tomllib.load(fh).get("arena", {})
            specs.append((key + ".toml", arena if isinstance(arena, dict) else {}))

        def slot_of(kind, name, label):
            tid = syms[kind].get(name)
            slot = game_slot(types[kind][tid]["ops"], label) if tid is not None and tid in types[kind] else None
            return (tid, slot) if slot else None

        binds, cant = game_binds(specs, arena_parts(root), slot_of, maps[0] if len(maps) == 1 else [],
                                 lambda i: oc.children(types["loc"], types["loc"][i]) if i in types["loc"] else [],
                                 len(maps) == 1, syms["loc"].get, places)
        unread.extend(bad_places + cant)
        for kind, tid, slot, f in binds:
            b.add(kind, (kind, tid), slot, f)
        bind_agility(root, b, types, syms, unread)
        bind_type_sweeps(root, b, types)
        bind_label_loops(root, b, types, syms)
        type_level_area(b)
        return n

    oc.scan_specs = with_arenas
    tsv = out + ".tsv"
    if oc.main(["--static", "--report", "--quiet", "--cache", cache, "--tsv", tsv]) != 0 or len(seen) != 1:
        raise SystemExit("the repo's scan did not finish")
    names = {k: {i: n for n, i in seen[0][k].items()} for k in ("loc", "npc")}
    found, rows = sweeps(root), {}
    with open(tsv, encoding="utf-8") as f:
        for line in f.read().splitlines()[1:]:
            kind, name, op, label, n, at, via = (line.split("\t") + [""])[:7]
            if kind not in ("loc", "npc"):
                continue  # the release run judges placed objects and npcs only
            kids = re.search(r"child\(ren\) ([\d,]+)(\.\.\.)?", via)
            kid_names = [names[kind].get(int(i), i) for i in kids.group(1).split(",") if i] if kids else []
            if swept(kind, name, label, found, kid_names):
                continue
            tid = re.search(r"\((\d+)\)$", name).group(1)
            rows["\t".join((kind, tid, op, label))] = {"name": bare(name), "id": tid, "kind": kind, "op": op,
                                                       "label": label, "n": int(n), "at": at}
    with open(out, "w", encoding="utf-8", newline="\n") as f:
        json.dump({"rows": rows, "unread": unread}, f)


def listed(root, name):
    """{(kind, id, op, label): the fifth columns} of one of the repo's two lists."""
    out = {}
    with open(os.path.join(root, "tools", "quest-check", name), encoding="utf-8") as f:
        for x in f:
            c = x.rstrip("\n").split("\t")
            if len(c) >= 5 and not x.startswith("#"):
                out.setdefault(tuple(c[:4]), set()).add(c[4])
    return out


def judge(base, head, known_base, known_head, allow):
    """(ok, message) from two scans."""
    if not base["rows"] or not head["rows"]:
        return False, "did not run: a scan found no rows at all"
    bad = [r for r in new_gaps(base["rows"], head["rows"], known_base, known_head)
           if (r["kind"], r["id"], r["op"].rstrip("?"), r["label"]) not in allow]
    unread = sorted(set(head["unread"]) - set(base["unread"]))
    if not bad and not unread:
        return True, (f"no new menu option without a handler ({len(head['rows'])} old ones; "
                      f"base scan {len(base['rows'])})")
    text = unread + [f"{r['kind']} {r['name']} ({r['id']}) {r['op']} '{r['label']}' at {r['at']}"
            + (f", in {r['more']} more places" if "more" in r else "") for r in bad]
    return False, f"{len(text)} new menu option(s) without a handler: " + "; ".join(text[:12]) + \
        (f"; and {len(text) - 12} more" if len(text) > 12 else "")


def run(base_src, head_src, cache, work, call):
    """Both scans, then the verdict. [call] is the hook's own _run (it kills the whole tree on a timeout)."""
    got = []
    for name, src in (("base", base_src), ("head", head_src)):
        out = os.path.join(work, f"op-new-{name}.json")
        r = call([sys.executable, "-I", os.path.abspath(__file__), "scan", src, cache, out], cwd=work, timeout=TIMEOUT)
        if r.returncode or not os.path.isfile(out):
            return False, f"did not run on the {name}: " + (r.stderr or r.stdout).strip()[-250:]
        with open(out, encoding="utf-8") as f:
            got.append(json.load(f))
    return judge(*got, listed(base_src, BASELINE), listed(head_src, BASELINE), listed(head_src, ALLOW))


if __name__ == "__main__":
    if len(sys.argv) != 5 or sys.argv[1] != "scan":
        print(__doc__)
        sys.exit(2)
    scan(*sys.argv[2:])
