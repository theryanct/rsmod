"""POH rooms + furniture -> content/skills/construction poh_rooms.tsv.

Args: dump_dir scan.json loc.sym obj.sym out.tsv
  dump_dir   Joshua-F/osrs-dumps rev 243 dumps (dump.dbrow, dump.loc): the cache's poh_room,
             poh_hotspot and furniture dbrows (names, room cost/level, door edges, hotspot
             options, furniture levels and materials).
  scan.json  poh_scan.py output: every loc in each Rimmington-style room template zone, and in
             each other offered style's copy ("styles"): hotspots whose loc differs per style
             (chapel windows, the throne room's floor space) get a spot row for every style.

The OSRS Wiki gives each furniture's xp and its built loc ids (Infobox Construction id1..N);
loc names follow the cache's tier families, checked against the Wiki ids where both exist.

Output (tab separated):
  room   <key> <name> <level> <coins> <zoneX> <zoneZ> <door edges 0=N 1=E 2=S 3=W>
  spot   <room> <hotspot loc> <group index> <suffix>
  reserve <room> <group> <option count>   (P2a rooms: furniture bits kept for every group)
  late   <room> <group>   (a group added to a room with saved bits: its bits go after the others)
  option <room> <group> <tier> <name> <level> <xp> <materials obj:n,..> <nails> <icon obj> <suffix=loc;..>
         <flatpack obj> <farming xp>
"""
import json, os, re, sys, urllib.parse, urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dbrows import load

dump_dir, scan_path, loc_sym_path, obj_sym_path, out_path = sys.argv[1:6]
rows = load(os.path.join(dump_dir, "dump.dbrow"))
scan = json.load(open(scan_path))
loc_syms = {int(l.split("\t")[0]): l.rstrip("\n").split("\t")[1] for l in open(loc_sym_path, encoding="utf-8") if "\t" in l}
loc_names = set(loc_syms.values())
obj_names = {l.rstrip("\n").split("\t")[1] for l in open(obj_sym_path, encoding="utf-8") if "\t" in l}

BASE_ZONE = (232, 880)  # poh_room source_offset (0,0): the Rimmington template block (rev 243 map; it was z 712)

# room key -> (cache room dbrow, scan key, hotspot loc prefix)
ROOMS = {
    "garden": ("poh_dummy_garden", "garden", None),
    "parlour": ("poh_dummy_parlour", "parlour", "poh_parlour_"),
    "kitchen": ("poh_dummy_kitchen", "kitchen", "poh_kitchen_"),
    "dining": ("poh_dummy_dining_room", "dining", "poh_dining_room_"),
    "workshop": ("poh_dummy_workshop", "workshop", "poh_workshop_"),
    "chapel": ("poh_dummy_chapel", "chapel", "poh_chapel_"),
    "portal": ("poh_dummy_portalroom", "portal", "poh_teleroom_"),
    "hall": ("poh_dummy_hall1", "hall", "poh_hall1_"),
    # P2a utilities (appended: room ids 9+ are saved in poh_layout_N). Hotspots named by role,
    # mapped to their poh_room hotspot index in SPOT_NAMES.
    "superior": ("poh_dummy_superior_garden", "superior", None),
    "gallery": ("poh_dummy_achievement_gallery", "gallery", None),
    "nexus": ("poh_dummy_portalnexus", "nexus", None),
    "questhall": ("poh_dummy_hall2", "questhall", "poh_hall2_"),
    "costume": ("poh_dummy_costume_room", "costume", None),
    "bedroom": ("poh_dummy_bedroom", "bedroom", "poh_bedroom_"),
    "study": ("poh_dummy_study", "study", "poh_study_"),
    "games": ("poh_dummy_games_room", "games_room", "poh_games_room_"),
    "throne": ("poh_dummy_throneroom", "throneroom", "poh_throne_room_"),
    # Basement (dungeon) rooms: hotspots under several numbered prefixes, each number its group + 1.
    "oubliette": ("poh_dummy_oubliette", "oubliette", ("poh_oubliette_", "poh_dungeon_")),
    "corridor": ("poh_dummy_dungeon_corridor", "dungeon_corridor", ("poh_dungeon_",)),
    "junction": ("poh_dummy_dungeon_cross", "dungeon_cross", ("poh_dungeon_",)),
    "dstairs": ("poh_dummy_dungeon_stairs", "dungeon_stairs", ("poh_dungeon_stairs_", "poh_dungeon_", "poh_hall1_")),
    "treasure": ("poh_dummy_dungeon_treasure", "dungeon_treasure", ("poh_dungeon_treasure_", "poh_dungeon_")),
    "menagerie": ("poh_dummy_menagerie_indoors", "menagerie_indoors", None),
    "menagerie_out": ("poh_dummy_menagerie_outdoors", "menagerie_outdoors", None),
    "combat": ("poh_dummy_combat_room", "combat_room", None),
    "formal": ("poh_dummy_formal_garden", "formal_garden", None),
}

# Rooms whose furniture bits are reserved per cache hotspot group (see "reserve" rows).
RESERVED = {"garden", "superior","gallery", "nexus", "questhall", "costume", "bedroom", "study", "games", "throne",
            "oubliette", "corridor", "junction", "dstairs", "treasure", "menagerie", "menagerie_out", "combat", "formal"}

# Rooms whose template hotspots are named by role, not "<prefix><n>": name prefix -> poh_room
# hotspot index (the rest of the name is the suffix). Every hotspot is listed so unbuilt ones are
# removed outside build mode; only FAMILIES groups get build options.
SPOT_NAMES = {
    # Garden (loc names: Big Tree / Tree / Big Plant 1-2 / Small Plant 1-2 / Tip jar space; cache
    # poh_dummy_garden hotspots 1-7). Its centrepiece space (poh_crude_garden_1, hotspot 0) isn't
    # a spot: the entrance garden's centrepiece is always the exit portal (Construction.kt
    # setUpGardenLoc), and building over it is an open design question.
    "garden": {
        "poh_crude_garden_2": 1,
        "poh_crude_garden_3": 2,
        "poh_crude_garden_4": 3,
        "poh_crude_garden_5": 4,
        "poh_crude_garden_6": 5,
        "poh_crude_garden_7": 6,
        "poh_garden_8": 7,
    },
    "superior": {
        "poh_superior_garden_hotspot_treering": 0,
        "poh_superior_garden_hotspot_topiary": 1,
        "poh_superior_garden_hotspot_pool": 2,
        "poh_superior_garden_hotspot_theme": 3,
        "poh_superior_garden_hotspot_fence": 4,
        "poh_superior_garden_hotspot_seating_a": 5,
        "poh_superior_garden_hotspot_seating_b": 6,
    },
    "gallery": {
        "poh_achievement_hotspot_altar": 0,
        "poh_achievement_hotspot_log": 1,
        "poh_achievement_hotspot_jewellerybox": 2,
        "poh_achievement_hotspot_lair": 3,
        "poh_achievement_hotspot_display": 4,
        "poh_achievement_hotspot_questlist": 5,
    },
    "costume": {
        "poh_cos_room_cape_rack_hotspot": 0,
        "poh_cos_room_magic_wardrobe_hotspot": 1,
        "poh_cos_room_toy_box_hotspot": 3,
        "poh_cos_room_tresure_chest_hotspot": 4,
        "poh_cos_room_fancy_dress_box_hotspot": 5,
        "poh_cos_room_armour_case_hotspot": 6,
    },
    "menagerie": {
        "poh_menagerie_pethouse_hotspot": 0,
        "poh_menagerie_scratchingpost_hotspot": 3,
        "poh_menagerie_combatring_": 4,
        "poh_menagerie_petlist_hotspot": 5,
        "poh_menagerie_petfeeder_hotspot": 6,
    },
    # Combat room: the ring's floor / wall tiles are one group (suffix = the tile's role).
    "combat": {
        "poh_gr_1_": 0,
        "poh_combat_room_4": 3,
        "poh_combat_room_5": 4,
        "poh_combat_room_6": 5,
    },
    # Formal garden (loc names: Centrepiece / Fencing / Hedging / Big plant / Big plant 2 / Small
    # plant / Small plant 2 / Tip jar space).
    "formal": {
        "poh_posh_garden_1": 0,
        "poh_posh_garden_4": 1,
        "poh_posh_garden_5": 2,
        "poh_posh_garden_2": 3,
        "poh_posh_garden_3": 4,
        "poh_posh_garden_6": 5,
        "poh_posh_garden_7": 6,
        "poh_garden_8": 7,
    },
    "menagerie_out": {
        "poh_menagerie_pethouse_hotspot": 0,
        "poh_menagerie_scratchingpost_hotspot": 3,
        "poh_menagerie_combatring_": 4,
        "poh_menagerie_petlist_hotspot": 5,
        "poh_menagerie_petfeeder_hotspot": 6,
        "poh_menagerie_habitat_": 2,
    },
    "nexus": {
        "poh_telenexus_1": 0,
        "poh_telenexus_2": 1,
        "poh_telenexus_3": 2,
        "poh_nexus_4_amulet": 3,
        "poh_nexus_5_amulet": 4,
    },
}


# Prefix-named rooms' hotspots that aren't "<prefix><n>": name prefix -> poh_room hotspot index (the
# rest of the name is the suffix). The chapel's window space is a loc per house style
# (poh_chapelwindow_hotspot_<style door name>, cache poh_dummy_chapel hotspot 3).
EXTRA_SPOT_NAMES = {"chapel": {"poh_chapelwindow_hotspot": 3}}

# Hotspot locs whose "<prefix><n>" number names the wrong poh_room hotspot: loc name -> group. The
# throne room's poh_throne_room_3_<style> locs are "Floor space" (dump.loc name; Wiki "Floor space":
# ids 15427-15432, throne room options Floor decoration / Steel cage / Trapdoor / Lesser and Greater
# magic cage = the cache's throneroom_cage_hotspot, poh_dummy_throneroom hotspot 1), not the wall
# crest group 2 (poh_throne_room_3_q, "Decoration space"): grouped with the crests, a built crest
# also covered the centre floor tiles.
NAME_GROUPS = {"throne": {f"poh_throne_room_3_{door}": 1 for door in ["rimmington", *scan["styles"]]}}

# Groups added to a room that already had saved furniture bits (not RESERVED): their bits go after
# the room's other groups, so existing saves keep reading their furniture.
LATE = {("chapel", 3)}

# Template hotspot number -> poh_room hotspot index where they differ (the portal room lists three
# null hotspots before its three portal spaces).
SPOT_GROUPS = {"portal": {0: 3, 1: 4, 2: 5}}


def n(fmt):
    return lambda tier, suffix: fmt.format(n=tier, s=suffix)


# hotspot dbrow -> rule(tier, suffix) -> built loc name (None = leave the hotspot)
# Furniture whose built loc is named after its option dbrow (skill hall trophies): the dbrow name,
# or with its default material / tier suffix.
DBROW = "dbrow"


DBROW_LOCS = {
    "poh_trophy_armour_mithril": "poh_armour_mithril_5",
    "poh_trophy_armour_adamant": "poh_armour_adamant_5",
    "poh_trophy_armour_rune": "poh_armour_rune_5",
    "poh_trophy_castlewars_1": "poh_armour_castlewars_red_6",
    "poh_trophy_castlewars_2": "poh_armour_castlewars_white_6",
    "poh_trophy_castlewars_3": "poh_armour_castlewars_gold_6",
}

# Wiki infobox xp that is a two-skill total: "Spirit tree & fairy ring" gives 1,770 = 885 Farming +
# 885 Construction (Construction.kt adds the Farming half itself).
CONSTRUCTION_XP = {"Spirit tree & fairy ring": 885}

# Wiki xp the infoboxes don't give (the "Head trophy space" / "Fishing trophy space" / "Armour
# space" tables); the gilded-only heads after KBD use its 223 (the table is cut off there).
# Names shared by two rooms' furniture (Treasure space's chest vs the games room prize chest).
# Materials with an accepted alternative ("a|b", either one): Wiki "Kalphite Queen head
# (mounted)": made from a stuffed kq head or a stuffed tattered kq head.
MATERIAL_ALTERNATIVES = {"poh_trophydrop_kalphitequeen_stuffed": "poh_trophydrop_kalphitequeen_stuffed|poh_pitydrop_kalphitequeen_stuffed"}

# Furniture that gives the same xp in Farming as in Construction: the garden's trees and plants
# (Wiki "Big Tree space", "Tree space", "Big Plant space 1/2", "Small Plant space 1/2" tables:
# Experience Construction / Farming, e.g. Tree 31 / 31, Magic tree 223 / 223).
FARMING_SAME = {"tree_hotspot", "plant_big_1_hotspot", "plant_big_2_hotspot", "plant_small_1_hotspot", "plant_small_2_hotspot"}

XP_ROOM_OVERRIDES = {("treasure", "Mahogany chest"): 1000, ("games", "Mahogany chest"): 860}

# DBROW furniture whose guessed loc name differs from the cache's (Guard space table).
LOC_RENAMES = {"poh_guard_dog": "poh_guarddog", "poh_dragon": "poh_babyreddragon"}

XP_OVERRIDES = {
    # Monster space / Treasure space tables (the guards' and chests' pages have no infobox xp).
    "Demon": 707, "Kalphite Soldier": 866, "Tok-xil": 2236, "Dagannoth": 2738, "Steel dragon": 3162,
    "Rune dragon": 5000, "Guard dog": 273, "Baby red dragon": 387, "Hellhound": 2236, "Wooden crate": 143, "Oak chest": 340, "Teak chest": 530,
    "Crawling hand": 31, "Cockatrice head": 44, "Basilisk head": 63, "Kurask head": 77, "Abyssal head": 109,
    "KBD heads": 223, "KQ head": 223, "Vorkath's Head": 223, "Alchemical Hydra head": 223,
    "Teak display": 180, "Mahogany display": 280, "Gilded display": 600, "Oak display": 120,
    "Mounted Bass": 31, "Mounted Swordfish": 50, "Mounted Harpoonfish": 59, "Mounted Giant Blue Krill": 70,
    "Mounted Golden Haddock": 70, "Mounted Orangefin": 70, "Mounted Shark": 70, "Mounted Huge Halibut": 74,
    "Mounted Purplefin": 77, "Mounted Swift Marlin": 80,
    "Mithril armour": 135, "Adamantite armour": 150, "Runite armour": 165,
    "CW armour 1": 135, "CW armour 2": 150, "CW armour 3": 165,
    # Formal garden (Wiki "Formal garden" tables; the infoboxes have none for these).
    "Thorny hedge ": 70, "Thorny hedge": 70, "Rosemary": 70, "Marigolds": 100,
}


def resolve_dbrow(option):
    if option in DBROW_LOCS:
        return DBROW_LOCS[option]
    for name in (option, option + "_teak", option + "_oak", option + "_mahogany",
                 option.removesuffix("_head") + "_gilded", option + "_gilded"):
        if name in loc_names:
            return name
    return option


_BOX_WALL = {1: "poh_boxing_ringwall_white", 2: "poh_fencing_ringwall", 3: "poh_combat_ringwall",
             4: "poh_invisible_type8", 5: "poh_invisible_type8"}
_NONE = "poh_invisible_type8"
COMBAT_RING = {
    "wall_combat": _BOX_WALL,
    "wall_cobat_corner": {**_BOX_WALL, 1: "poh_boxing_ringwall_corner"},
    "wall_combat_agility_corner": {**_BOX_WALL, 1: "poh_boxing_ringwall_corner"},
    "wall_redcorner": {**_BOX_WALL, 1: "poh_boxing_ringwall_red"},
    "wall_bluecorner": {**_BOX_WALL, 1: "poh_boxing_ringwall_blue"},
    "wall_combat_agility": _BOX_WALL,
    "wall_everything": {**_BOX_WALL, 4: "poh_magic_circle_wall"},
    "wall_ranging_combat": {**_BOX_WALL, 4: "poh_magic_circle_wall"},
    "wall_ranging": {1: _NONE, 2: _NONE, 3: _NONE, 4: "poh_magic_circle_wall", 5: _NONE},
    "wall_ranging_agility": {1: _NONE, 2: _NONE, 3: _NONE, 4: "poh_magic_circle_wall", 5: _NONE},
    "wall_agility": {1: _NONE, 2: _NONE, 3: _NONE, 4: "poh_magic_circle_wall", 5: _NONE},
}
for _role, _mat, _beam, _ped in (("floor_n", "side", "poh_balancebeam_middle", _NONE),
                                 ("floor_ne", "corner", "poh_balancebeam_endr", _NONE),
                                 ("floor_nw", "corner", "poh_balancebeam_endl", "poh_magic_circle_mat"),
                                 ("floor_side", "side", _NONE, _NONE),
                                 ("floor_middle", "middle", _NONE, _NONE),
                                 ("floor_s", "side", _NONE, _NONE),
                                 ("floor_sw", "corner", _NONE, _NONE),
                                 ("floor_se", "corner", _NONE, "poh_magic_circle_mat")):
    COMBAT_RING[_role] = {1: f"poh_boxing_ring_mat_{_mat}", 2: f"poh_fencing_ring_mat_{_mat}",
                          3: f"poh_combat_mat_{_mat}", 4: _ped, 5: _beam}


RUG = lambda tier, suffix: f"poh_rug{suffix.strip('_')}{tier}" if tier <= 3 and suffix else None

# (room, group) -> rule, for groups sharing a hotspot dbrow whose built locs differ by group: the
# garden's Big Tree space (poh_crude_garden_2) and Tree space (poh_crude_garden_3) are both
# tree_hotspot (Wiki "Big Tree space" / "Tree space": the same seven trees; loc families
# poh_big_tree<n>_4 / poh_small_tree<n>_5, n = the cache option order).
GROUP_RULES = {
    ("garden", 1): lambda t, s: f"poh_big_tree{t}_4" if not s and t <= 7 else None,
    ("garden", 2): lambda t, s: f"poh_small_tree{t}_5" if not s and t <= 7 else None,
}

FAMILIES = {
    # Garden plants (Wiki "Big Plant space 1/2", "Small Plant space 1/2"): the cache's a/b/c
    # options, locs poh_plantbig<n><a-c> / poh_plantbsmall<n><a-c> (the cache's spelling). The
    # event / unlock options (pumpkin, beehives, greenman statue) have no rule yet.
    "plant_big_1_hotspot": lambda t, s: f"poh_plantbig1{'abc'[t - 1]}" if not s and t <= 3 else None,
    "plant_big_2_hotspot": lambda t, s: f"poh_plantbig2{'abc'[t - 1]}" if not s and t <= 3 else None,
    "plant_small_1_hotspot": lambda t, s: f"poh_plantbsmall1{'abc'[t - 1]}" if not s and t <= 3 else None,
    "plant_small_2_hotspot": lambda t, s: f"poh_plantbsmall2{'abc'[t - 1]}" if not s and t <= 3 else None,
    # Chapel window (suffix = the house style's door name). Wiki "Shuttered window" (ids 13217,
    # 13226, ..: poh_<style>_window_shutters), "Decorative window" (version 1 Saradomin:
    # poh_<style>_window_saradomin) and "Stained glass" (version 1 Saradomin:
    # poh_<style>_window_saradomin2). The Wiki has the window follow the chapel's icon: the server
    # swaps in the icon's god version (Construction ChapelWindows).
    "chapel_window_hotspot": lambda t, s: (f"poh_{s.strip('_')}_window_{['shutters', 'saradomin', 'saradomin2'][t - 1]}"
                                           if s and t <= 3 else None),
    # Round 3 (Ryan's P1 2026-12-07): the last groups with no options.
    "dungeon_door_hotspot": lambda t, s: f"poh_dungeon_{s}door_{['oak', 'steel', 'marble'][t - 1]}" if s in ("l", "r") and t <= 3 else None,
    "dungeon_cage_hotspot": lambda t, s: (lambda m: m and (f"poh_cage_dungeon_{m}_door" if s == "_door" else f"poh_cage_dungeon_{m}"))(
        {1: "oak", 2: "oak+steel", 3: "steel", 4: "steel+spikes", 5: "bones"}.get(t)),
    "cat_basket_hotspot": lambda t, s: f"poh_pet_{t}" if t <= 3 else None,
    "prize_chest_hotspot": lambda t, s: {1: "poh_prize_chest_oak_closed", 2: "poh_prize_chest_teak_closed",
                                         3: "poh_prize_chest_mag_closed"}.get(t),
    "questlist_hotspot": lambda t, s: "poh_quest_list" if t == 1 else None,
    # Formal garden centrepiece: tiers in cache order (the dungeon entrance dummy and the
    # Annihilation portal unlock aren't offered).
    "formal_garden_centerpiece_hotspot": lambda t, s: {1: "poh_exit_portal", 2: "poh_posh_garden_centrepiece2",
        3: "poh_crude_garden_centrepiece5", 4: "poh_posh_garden_centrepiece3", 5: "poh_posh_garden_centrepiece4",
        6: "poh_posh_garden_centrepiece5", 8: "poh_greenman_statue_rot0"}.get(t),
    # Round 2 (Ryan's P1 2026-12-07): throne, treasure and menagerie groups with no options.
    # Crests show the Saradomin heraldry, as the decorations do (no crest choice yet).
    "all_wall_crest_hotspot": lambda t, s: {
        1: "poh_decor_oak_saradomin", 2: "poh_decor_teak_saradomin", 3: "poh_decor_mahogany_saradomin",
        4: "poh_round_shield_saradomin", 5: "poh_square_shield_saradomin", 6: "poh_kite_shield_saradomin",
        8: "poh_greenman_wall_decoration"}.get(t),
    "fancy_wall_crest_hotspot": lambda t, s: {
        1: "poh_round_shield_saradomin", 2: "poh_square_shield_saradomin", 3: "poh_kite_shield_saradomin"}.get(t),
    # Throne room floor space (suffix = the house style's door name): Wiki "Floor decoration" ids
    # 13684-13689 = poh_floordecor_<style>, a 1x1 loc on each of the space's four tiles (as every
    # multi-tile group here). Steel cage, Trapdoor and the 2x2 magic cages have no rule yet (which
    # tile a 2x2 goes on, and the trapdoor's loc, aren't sourced).
    "throneroom_cage_hotspot": lambda t, s: f"poh_floordecor_{s.strip('_')}" if t == 1 and s else None,
    "throneroom_chairs_hotspot": lambda t, s: f"poh_throneroom_bench_{t}" if t <= 3 else None,
    "trapdoor_hotspot": lambda t, s: {1: "poh_trapdoor_oak_7", 2: "poh_trapdoor_teak_7", 3: "poh_trapdoor_mag_7"}.get(t),
    "treasure_hotspot": lambda t, s: {1: "poh_treasure_woodencrate", 2: "poh_treasure_oak_chest",
                                      3: "poh_treasure_teak_chest", 4: "poh_treasure_mag_chest",
                                      5: "poh_treasure_magic_chest"}.get(t),
    "habitat_hotspot": lambda t, s: f"poh_menagerie_habitat_{s}_{t}" if s and t <= 5 else None,
    "pet_combatring_hotspot": lambda t, s: {"hotspot": f"poh_menagerie_combatring_{t}",
                                            "mat_hotspot": "poh_menagerie_combatring_mat"}.get(s) if t <= 3 else None,
    # Superior garden (Ryan's P0 2026-12-07: these groups had no options, Build did nothing).
    # Themes: the template's role suffix -> the theme's loc part (Volcanic has numbered paths, its
    # fourth is the path corner).
    "theme_hotspot": lambda t, s: {
        1: {"_edge": "poh_theme_zen_edge", "_feature": "poh_theme_zen_hero",
            "_innercorner": "poh_theme_zen_inner_corner", "_outercorner": "poh_theme_zen_outer_corner",
            "_path_1": "poh_theme_zen_path", "_path_2": "poh_theme_zen_path", "_path_3": "poh_theme_zen_path",
            "_pathcorner": "poh_theme_zen_path_corner"},
        2: {"_edge": "poh_theme_zanaris_edge", "_feature": "poh_theme_zanaris_hero",
            "_innercorner": "poh_theme_zanaris_inner_corner", "_outercorner": "poh_theme_zanaris_outer_corner",
            "_path_1": "poh_theme_zanaris_path", "_path_2": "poh_theme_zanaris_path",
            "_path_3": "poh_theme_zanaris_path", "_pathcorner": "poh_theme_zanaris_path_corner"},
        3: {"_edge": "poh_theme_tzhaar_edge", "_feature": "poh_theme_tzhaar_hero",
            "_innercorner": "poh_theme_tzhaar_inner_corner", "_outercorner": "poh_theme_tzhaar_outer_corner",
            "_path_1": "poh_theme_tzhaar_path_1", "_path_2": "poh_theme_tzhaar_path_2",
            "_path_3": "poh_theme_tzhaar_path_3", "_pathcorner": "poh_theme_tzhaar_path_4"},
    }.get(t, {}).get(s),
    "fencing_2_hotspot": lambda t, s: {1: f"poh_redwood_fence{s}", 2: "poh_fencing7", 3: f"poh_obsidian_fence{s}"}.get(t),
    "garden_bench_hotspot": lambda t, s: {1: "teak", 2: "gnome", 3: "marble", 4: "obsidian"}.get(t) and
        f"poh_garden_bench_{ {1: 'teak', 2: 'gnome', 3: 'marble', 4: 'obsidian'}[t] }{s}",
    # The unclipped bush (its Clip op picks a boss shape; not built yet).
    "topiary_hotspot": lambda t, s: "poh_topiary_null" if t == 1 else None,
    "armchair_hotspot": n("poh_chair{n}"),
    "bookcase_hotspot": n("poh_bookcase{n}"),
    "rug_hotspot": RUG,
    "fireplace_hotspot": n("poh_fireplace_{n}"),
    "curtains_hotspot": lambda t, s: f"poh_curtains_{t}" if t <= 3 else None,
    "stove_hotspot": n("poh_stove_{n}"),
    "kitchen_shelf_hotspot": lambda t, s: f"poh_kitchen_crockery_{t}" if s == "_crockery" else f"poh_kitchen_shelves_{t}",
    "barrel_hotspot": n("poh_barrel_{n}"),
    "larder_hotspot": n("poh_larder_{n}"),
    "sink_hotspot": n("poh_sink_{n}"),
    "kitchen_table_hotspot": n("poh_kitchentable_{n}"),
    "spice_rack_hotspot": n("poh_kitchen_rack_{n}"),
    "dining_table_hotspot": n("poh_diningtable_{n}"),
    "dining_chairs_hotspot": n("poh_diningchairs_{n}"),
    "simple_wall_crest_hotspot": lambda t, s: f"poh_wall_deco_{t}" if t <= 3 else None,
    "bellpull_hotspot": n("poh_bellpull_{n}"),
    "workbench_hotspot": lambda t, s: None if s else f"poh_workbench_{t}",
    "crafting_table_hotspot": lambda t, s: None if s else f"poh_clockmaking_{t}",
    # Tool store N fills the first N tool spaces (3a..3e) with poh_tools1..N.
    "tool_store_hotspot": lambda t, s: f"poh_tools{'abcde'.index(s) + 1}" if s and "abcde".index(s) < t else None,
    "repair_bench_hotspot": n("poh_repair_{n}"),
    "heraldry_bench_hotspot": lambda t, s: f"poh_repair_{t + 3}",
    "icon_hotspot": lambda t, s: f"poh_icon_{t}" if t <= 8 else None,
    # Altars follow the Saradomin set (the Wiki's version 1); other gods' icons not mapped yet.
    "altar_hotspot": n("poh_altar_saradomin_{n}"),
    "incense_burner_hotspot": lambda t, s: f"poh_torch_{t}" if t <= 7 else None,
    "statue_hotspot": lambda t, s: ["poh_statue_monk", "poh_statue_angel", "poh_statue_saradomin"][t - 1],
    "chapel_instrument_hotspot": n("poh_musical_thing_{n}"),
    "portal_hotspot": lambda t, s: ["poh_portal_teak_empty", "poh_portal_mag_empty", "poh_portal_marble_empty"][t - 1] if t <= 3 else None,
    # P2a utilities (built locs by tier, cache builddata order).
    "garden_teleport_hotspot": lambda t, s: ["poh_spirit_tree", "poh_fairy_ring", "poh_spirit_ring", "poh_wilderness_obelisk"][t - 1] if not s and t <= 4 else None,
    "restoration_pool_hotspot": lambda t, s: ["poh_pool_restoration", "poh_pool_revitalisation", "poh_pool_rejuvenation",
                                              "poh_pool_recovery", "poh_pool_regeneration"][t - 1] if not s and t <= 5 else None,
    "jewllerybox_hotspot": lambda t, s: f"poh_jewellery_box_{t}" if not s and t <= 3 else None,
    "spell_altar_hotspot": lambda t, s: ["poh_altar_ancient", "poh_altar_lunar", "poh_altar_dark", "poh_altar_occult"][t - 1] if not s and t <= 4 else None,
    # Quest hall (P2a). Stair space: rugs (tiers 1-2) on the rug tiles, stairs (3-7) on the stairs
    # tile; the Wiki's built ids pick the single-tile trophies, portraits, landscapes and maps.
    "stair_hotspot": lambda t, s: (f"poh_rug{s.strip('_')}{t + 1}" if t <= 2 and s in ("_corner", "_middle", "_side") else
                                   ["poh_stairs_3", "poh_stairs_4", "poh_spiralstairs", "poh_stairs_5", "poh_spiralstairs_2"][t - 3]
                                   if 3 <= t <= 7 and s == "_stairs_up" else None),
    "portrait_hotspot": lambda t, s: ['poh_portrait_kingarthur_1', 'poh_portrait_elena_1', 'poh_portrait_giantdwarf_1', 'poh_portrait_prince+princess_1'][t - 1] if not s and t <= 4 else None,
    "landscape_hotspot": lambda t, s: ['poh_landscape_lumbridge_1', 'poh_landscape_desert_1', 'poh_landscape_morytania_1', 'poh_landscape_karamja_1', 'poh_landscape_istafar_1'][t - 1] if not s and t <= 5 else None,
    "quest_trophy_hotspot": lambda t, s: ['poh_trophy_antidragonbreath_4', 'poh_trophy_amuletofglory_4', 'poh_trophy_legendscape_4', 'poh_trophy_mythical_cape'][t - 1] if not s and t <= 4 else None,
    "sword_trophy_hotspot": lambda t, s: ['poh_trophy_silverlight_5', 'poh_trophy_excalibur_5', 'poh_trophy_darklight_5'][t - 1] if not s and t <= 3 else None,
    "map_trophy_hotspot": lambda t, s: ['poh_wall_map_freearea', 'poh_wall_map_world', 'poh_wall_map_world+underground'][t - 1] if not s and t <= 3 else None,
    # Costume room (P2a): storage furniture, built closed (op 1 Open / Search opens the store).
    "cape_rack_hotspot": lambda t, s: ['poh_cos_room_cape_rack_oak', 'poh_cos_room_cape_rack_teak', 'poh_cos_room_cape_rack_mahogany', 'poh_cos_room_cape_rack_mahogany_gilded', 'poh_cos_room_cape_rack_marble', 'poh_cos_room_cape_rack_magic_stone'][t - 1] if not s and t <= 6 else None,
    "magic_wardrobe_hotspot": lambda t, s: ['poh_cos_room_magic_wardrobe_oak', 'poh_cos_room_magic_wardrobe_carved_oak', 'poh_cos_room_magic_wardrobe_teak', 'poh_cos_room_magic_wardrobe_carved_teak', 'poh_cos_room_magic_wardrobe_mahogany', 'poh_cos_room_magic_wardrobe_mahogany_gilded', 'poh_cos_room_magic_wardrobe_marble'][t - 1] if not s and t <= 7 else None,
    "toy_box_hotspot": lambda t, s: ['poh_cos_room_toy_box_oak', 'poh_cos_room_toy_box_teak', 'poh_cos_room_toy_box_mahogany'][t - 1] if not s and t <= 3 else None,
    "treasure_chest_hotspot": lambda t, s: ['poh_cos_room_tresure_chest_oak', 'poh_cos_room_tresure_chest_teak', 'poh_cos_room_tresure_chest_mahogany'][t - 1] if not s and t <= 3 else None,
    "fancy_dress_box_hotspot": lambda t, s: ['poh_cos_room_fancy_dress_box_oak', 'poh_cos_room_fancy_dress_box_teak', 'poh_cos_room_fancy_dress_box_mahogany'][t - 1] if not s and t <= 3 else None,
    "armour_case_box_hotspot": lambda t, s: ['poh_cos_room_armour_case_oak', 'poh_cos_room_armour_case_teak', 'poh_cos_room_armour_case_mahogany'][t - 1] if not s and t <= 3 else None,
    # Bedroom (P2a): beds (servants need two), wardrobes, dressers, clocks and the servant's money bag.
    "bed_hotspot": lambda t, s: f"poh_bed_{t}" if t <= 7 else None,
    "wardrobe_hotspot": lambda t, s: f"poh_wardrobe_{t}" if not s and t <= 7 else None,
    "mirror_hotspot": lambda t, s: f"poh_mirror_{t}" if not s and t <= 7 else None,
    "clock_hotspot": lambda t, s: (f"poh_clock_{t}" if t <= 3 else "poh_servant_moneybag" if t == 4 else None) if not s else None,
    # Skill hall trophies (P2a): built locs named after their options.
    "monster_trophy_hotspot": DBROW,
    "fish_trophy_hotspot": DBROW,
    "armour_trophy_hotspot": DBROW,
    "castlewars_trophy_hotspot": DBROW,
    "runecrafting_trophy_hotspot": DBROW,
    # Combat room ring (tile role -> built loc per option; tiers: boxing, fencing, combat ring,
    # ranging pedestals, balance beam). A shared reference server's table, matched by materials
    # (its pedestal / beam columns are swapped against the cache's option order).
    "combat_ring_hotspot": lambda t, s: COMBAT_RING.get(s, {}).get(t),
    "weapon_rack_hotspot": lambda t, s: ["poh_weapons_rack_gloves", "poh_weapons_rack_gloves+woodenstuff",
                                         "poh_weapons_rack_gloves+woodenstuff+pugels"][t - 1] if not s and t <= 3 else None,
    "combat_dummy_hotspot": lambda t, s: ["poh_combat_dummy", "poh_combat_dummy_undeadslayer",
                                          "poh_combat_dummy_upgraded_1_undead"][t - 1] if not s and t <= 3 else None,
    # Formal garden (centrepieces: round 3 above); hedges by tile role.
    "fencing_1_hotspot": lambda t, s: f"poh_fencing{t}" if not s and t <= 7 else None,
    "hedge_hotspot": lambda t, s: f"poh_hedge{ {'cor': 'corner', 'end': 'end', 'mid': 'middle'}[s]}{t}" if s in ("cor", "end", "mid") and t <= 7 else None,
    "flower_1_hotspot": lambda t, s: f"poh_flowera{t}_big" if not s and t <= 3 else None,
    "flower_2_hotspot": lambda t, s: f"poh_flowerb{t}_big" if not s and t <= 3 else None,
    "flower_1_noextras_hotspot": lambda t, s: f"poh_flowera{t}_small" if not s and t <= 3 else None,
    "flower_2_noextras_hotspot": lambda t, s: f"poh_flowerb{t}_small" if not s and t <= 3 else None,
    "tipjar_hotspot": lambda t, s: "poh_tipjar" if not s and t == 1 else None,
    "portal_nexus_hotspot": lambda t, s: f"poh_nexus_portal_{t}" if not s and t <= 3 else None,
    "amulet_hotspot": lambda t, s: ["poh_amulet_xeric", "poh_amulet_digsite"][t - 1] if not s and t <= 2 else None,
    "portal_focus_hotspot": lambda t, s: ["poh_teleport_centrepiece", "poh_teleport_centrepiece_grand", "poh_scrying_pool"][t - 1] if t <= 3 else None,
}

# Flatpacks (Wiki "Flatpack": made at a workbench, built without materials or xp): hotspot -> tier
# -> the cache flatpack obj (the last column of an option row; empty = no flatpack).
_NUM = lambda base: (lambda t: f"poh_flatpack_{base}{t}")
_SUFFIX = lambda base: (lambda t: f"poh_flatpack_{base}" if t == 1 else f"poh_flatpack_{base}{t}")
FLATPACKS = {
    "armchair_hotspot": _NUM("armchair"), "bookcase_hotspot": _NUM("bookcase"), "barrel_hotspot": _NUM("beerbarrel"),
    "kitchen_table_hotspot": _NUM("kitchentable"), "dining_table_hotspot": _NUM("diningtable"),
    "dining_chairs_hotspot": _NUM("diningchair"), "bed_hotspot": _NUM("bed"), "clock_hotspot": _NUM("clock"),
    "mirror_hotspot": _NUM("dresser"), "wardrobe_hotspot": _NUM("wardrobe"), "lectern_hotspot": _NUM("lecturn"),
    "globe_hotspot": _NUM("globe"), "crystalball_hotspot": _NUM("crystalball"), "telescope_hotspot": _NUM("telescope"),
    "cape_rack_hotspot": _SUFFIX("cape_rack"), "magic_wardrobe_hotspot": _SUFFIX("magic_wardrobe"),
    "toy_box_hotspot": _SUFFIX("toy_box"), "treasure_chest_hotspot": _SUFFIX("treasure_chest"),
    "fancy_dress_box_hotspot": _SUFFIX("fancy_dress_box"), "armour_case_box_hotspot": _SUFFIX("armour_case"),
}


def flatpack(hotspot, tier):
    rule = FLATPACKS.get(hotspot)
    name = rule(tier) if rule else None
    return name if name in obj_names else ""


# Wiki infobox: xp + built loc ids per furniture name.
API = "https://oldschool.runescape.wiki/api.php"
UA = {"User-Agent": "local-dev-tool/1.0 (personal offline project)"}


def wiki_infoboxes(titles):
    out = {}
    titles = sorted(set(titles))
    for i in range(0, len(titles), 40):
        params = {"action": "query", "prop": "revisions", "rvprop": "content", "rvslots": "main",
                  "titles": "|".join(titles[i:i + 40]), "redirects": 1, "format": "json", "formatversion": 2}
        j = json.load(urllib.request.urlopen(urllib.request.Request(API + "?" + urllib.parse.urlencode(params), headers=UA), timeout=90))
        redirects = {r["to"]: r["from"] for r in j["query"].get("redirects", [])}
        for page in j["query"]["pages"]:
            if "revisions" not in page:
                continue
            text = page["revisions"][0]["slots"]["main"]["content"]
            m = re.search(r"\{\{Infobox Construction(.*?)\n\}\}", text, re.S)
            if not m:
                continue
            box = m.group(1)
            xp = re.search(r"\|\s*experience\d*\s*=\s*([\d,.]+)", box)
            ids = [int(x) for v in re.findall(r"\|\s*id\d*\s*=\s*([\d,\s]+)", box) for x in re.findall(r"\d+", v)]
            key = redirects.get(page["title"], page["title"])
            out[key.lower()] = (float(xp.group(1).replace(",", "")) if xp else None, ids)
    return out


def furniture_name(dbrow):
    return rows[dbrow]["data"]["name"][0]


# Wiki page names that differ from the cache's furniture names.
WIKI_TITLES = {
    "Round shield": "Round shield (Construction)",
    "Square shield": "Square shield (Construction)",
    "Kite shield": "Kite shield (Construction)",
    "Greenman carving": "Greenman carving (Construction)",
    "Greenman statue": "Greenman statue (Construction)",
    "Quest list": "Quest list (Construction)",
    "Asgarnian Ale": "Asgarnian ale barrel",
    "Greenman's Ale": "Greenman's ale barrel",
    "Dragon bitter": "Dragon bitter barrel",
    "Chef's Delight": "Chef's delight barrel",
    "Gnome Child icon": "Gnome child icon (Construction)",
    "Medium statues": "Medium statue",
    "Spirit tree": "Spirit tree (Construction)",
    "Fairy ring": "Fairy ring (Construction)",
    "Obelisk": "Obelisk (Construction)",
    "Dark altar": "Dark altar (Construction)",
    "Mounted Xeric's talisman": "Mounted xeric's talisman",
    "Mounted Digsite pendant": "Mounted digsite pendant",
    "King Arthur": "King Arthur (portrait)",
    "Elena": "Elena (portrait)",
    "Giant Dwarf": "Giant Dwarf (portrait)",
    "Miscellanians": "Miscellanians (portrait)",
    "Lumbridge": "Lumbridge (painting)",
    "The Desert": "The Desert (painting)",
    "Morytania": "Morytania (painting)",
    "Karamja": "Karamja (painting)",
    "Isafdar": "Isafdar (painting)",
    "Anti-Dragon Shield": "Anti-dragon shield (mounted)",
    "Amulet of Glory": "Amulet of Glory (mounted)",
    "Cape of Legends": "Cape of Legends (mounted)",
    "Mythical cape": "Mythical cape (mounted)",
    "Silverlight": "Silverlight (mounted)",
    "Excalibur": "Excalibur (mounted)",
    "Darklight": "Darklight (mounted)",
    "Oak Telescope": "Oak telescope",
    # Garden (Wiki "Big Tree space", "Tree space", "Big Plant space 1/2", "Small Plant space 1/2"
    # link these pages).
    "Tree": "Tree (Construction)",
    "Oak tree": "Oak tree (Construction)",
    "Willow tree": "Willow tree (Construction)",
    "Maple tree": "Maple tree (Construction)",
    "Yew tree": "Yew tree (Construction)",
    "Magic tree": "Magic tree (Construction)",
    "Bush": "Bush (Construction)",
    "Large-leaf plant": "Large leaf bush",
    "Small Fern": "Small fern",
    "Thistle": "Thistle (Construction)",
    "Teak Telescope": "Teak telescope",
}

# Per-room page names: the costume room's magic wardrobes share names with the bedroom wardrobes.
ROOM_TITLES = {
    ("costume", n): f"{n.rsplit(' ', 1)[0]} magic wardrobe"
    for n in ("Oak wardrobe", "Carved oak wardrobe", "Teak wardrobe", "Carved teak wardrobe",
              "Mahogany wardrobe", "Gilded wardrobe", "Marble wardrobe")
}


# Per-hotspot page names: two garden plants are both named "Fern" in the cache.
HOTSPOT_TITLES = {("plant_big_1_hotspot", "Fern"): "Fern (big plant)", ("plant_small_1_hotspot", "Fern"): "Fern (small plant)"}


def wiki_title(name, room=None, hotspot=None):
    return HOTSPOT_TITLES.get((hotspot, name)) or ROOM_TITLES.get((room, name)) or WIKI_TITLES.get(name, name)


all_options = []
for room, (dbrow, _, _) in ROOMS.items():
    for hotspot in rows[dbrow]["data"]["hotspot"]:
        all_options += [(room, hotspot, o) for o in rows[hotspot]["data"].get("builddata", [])]
wiki = wiki_infoboxes([wiki_title(furniture_name(o), r, h) for r, h, o in all_options if o in rows])

lines, warnings = [], []
for room, (dbrow, scan_key, prefix) in ROOMS.items():
    d = rows[dbrow]["data"]
    ox, oz = (int(v) for v in d["source_offset"][0].split(","))
    zone = (BASE_ZONE[0] + ox // 8, BASE_ZONE[1] + oz // 8)
    placed = scan[scan_key]
    # Door edges from the template's door hotspots (local x/z 0 or 7).
    edges = set()
    for name, x, z, shape, rot in placed:
        if name.startswith("poh_hotspot_door"):
            edges.add(0 if z == 7 else 1 if x == 7 else 2 if z == 0 else 3)
    cache_edges = {int(e) for e in d.get("door_locations", [])} or {2}
    if edges != cache_edges:
        warnings.append(f"{room}: scanned doors {sorted(edges)} != cache {sorted(cache_edges)}")
    name = d["name_uppercase"][0]
    level = int(d["level_requirement"][0].split(",")[1])
    lines.append(["room", room, name, level, int(d["cost"][0]), zone[0], zone[1], ",".join(map(str, sorted(edges)))])
    # P2a rooms reserve furniture bits for every cache hotspot group (its build option count), so
    # options added later never shift the saved bits of groups after them. Older rooms don't (it
    # would move their saved bits).
    if room in RESERVED:
        for group, hotspot in enumerate(d["hotspot"]):
            count = len([o for o in rows[hotspot]["data"].get("builddata", []) if "league" not in o])
            if count:
                lines.append(["reserve", room, group, count])
    for group in sorted({g for r, g in LATE if r == room}):
        lines.append(["late", room, group])
    if prefix is None and room not in SPOT_NAMES:
        continue
    remap = SPOT_GROUPS.get(room, {})
    # Spots from every offered style's copy of the template (a hotspot loc that differs per style
    # gets one row per style, all in the same group).
    placed_all = placed + [loc for style in scan["styles"].values() for loc in style[scan_key]]
    if room in SPOT_NAMES:
        spots = sorted({(nm, group, nm[len(start):]) for nm, *_ in placed_all
                        for start, group in SPOT_NAMES[room].items() if nm.startswith(start)})
    else:
        prefixes = prefix if isinstance(prefix, tuple) else (prefix,)
        spots = sorted({(nm, remap.get(int(m.group(1)) - 1, int(m.group(1)) - 1), m.group(2)) for nm, *_ in placed_all
                        for m in [next((x for x in (re.match(re.escape(p) + r"(\d+)(.*)$", nm) for p in prefixes) if x), None)]
                        if m})
        spots = sorted(set(spots) | {(nm, group, nm[len(start):]) for nm, *_ in placed_all
                                     for start, group in EXTRA_SPOT_NAMES.get(room, {}).items() if nm.startswith(start)})
        moved = NAME_GROUPS.get(room, {})
        spots = sorted({(nm, moved.get(nm, group), suffix) for nm, group, suffix in spots})
    for nm, group, suffix in spots:
        lines.append(["spot", room, nm, group, suffix])
    suffixes = {}
    for nm, group, suffix in spots:
        suffixes.setdefault(group, set()).add(suffix)
    for group, hotspot in enumerate(d["hotspot"]):
        # P2a rooms (reserved bits): furniture without a family rule is named after its option.
        rule = GROUP_RULES.get((room, group)) or FAMILIES.get(hotspot) or (DBROW if room in RESERVED else None)
        if rule is None or group not in suffixes:
            continue
        for tier, option in enumerate(rows[hotspot]["data"].get("builddata", []), 1):
            if "league" in option:
                continue
            od = rows[option]["data"]
            fname = od["name"][0]
            xp, ids = wiki.get(wiki_title(fname, room, hotspot).lower(), (None, []))
            if xp is None:
                xp = XP_OVERRIDES.get(fname)
            xp = XP_ROOM_OVERRIDES.get((room, fname), CONSTRUCTION_XP.get(fname, xp))
            wiki_locs = sorted({loc_syms[i] for i in ids if i in loc_syms and not loc_syms[i].endswith("_lit")})
            locs = []
            for suffix in sorted(suffixes[group]):
                built = (resolve_dbrow(option) if not suffix else None) if rule == DBROW else rule(tier, suffix)
                built = LOC_RENAMES.get(built, built)
                # Single-tile furniture: the Wiki's built loc wins over the family guess
                # (crests pick the Saradomin variant to match the altars).
                if built is not None and not suffix and wiki_locs and built not in wiki_locs:
                    pick = [l for l in wiki_locs if l.endswith("_saradomin")] or wiki_locs
                    if len(pick) == 1:
                        built = pick[0]
                if built is None:
                    continue
                if built not in loc_names:
                    warnings.append(f"{room}/{hotspot} {fname}: no loc {built}")
                    continue
                locs.append(f"{suffix}={built}")
            if not locs or xp is None:
                if xp is None:
                    warnings.append(f"{room}/{hotspot} {fname}: no wiki xp")
                continue
            if wiki_locs and not any(l.split("=", 1)[1] in wiki_locs for l in locs):
                warnings.append(f"{room}/{hotspot} {fname}: wiki ids {wiki_locs} vs {locs}")
            level = int(od["level_requirement"][0].split(",")[1])
            materials, nails = [], 0
            for cost in od.get("material_cost", []):
                obj, count = cost.rsplit(",", 1)
                if obj == "any_nails":
                    nails = int(count)
                elif obj in obj_names:
                    materials.append(f"{MATERIAL_ALTERNATIVES.get(obj, obj)}:{count}")
                else:
                    warnings.append(f"{fname}: unknown material {obj}")
            icon = od["model_obj"][0].strip(chr(34))
            farming = xp if hotspot in FARMING_SAME else 0
            lines.append(["option", room, group, tier, fname, level, f"{xp:g}", ",".join(materials), nails, icon, ";".join(locs),
                          flatpack(hotspot, tier)] + ([f"{farming:g}"] if farming else []))

with open(out_path, "w", encoding="utf-8", newline="\n") as w:
    w.write("# Generated by tools/construction/poh_data.py (cache poh_room/poh_hotspot/furniture dbrows,\n")
    w.write("# room template scans per house style, OSRS Wiki furniture xp) - do not edit.\n")
    for line in lines:
        w.write("\t".join(map(str, line)) + "\n")
print("rooms", sum(l[0] == "room" for l in lines), "spots", sum(l[0] == "spot" for l in lines), "options", sum(l[0] == "option" for l in lines))
for warning in warnings:
    print("  warn", warning, file=sys.stderr)
