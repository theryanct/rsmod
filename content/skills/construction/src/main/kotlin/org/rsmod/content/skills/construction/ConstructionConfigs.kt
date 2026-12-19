package org.rsmod.content.skills.construction

import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.dbtable.DbTableReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/** The cache's `furniture` dbtable: the rev 243 build menu draws each entry from its row. */
internal object ConstructionDbTables : DbTableReferences() {
    val furniture = find("furniture")
}

internal object ConstructionLocs : LocReferences() {
    val rimmington_portal = find("poh_rimmington_portal")
    val exit_portal = find("poh_exit_portal")
    val quest_list = find("poh_quest_list")
    val garden_centrepiece = find("poh_crude_garden_1")
    val door_left = find("poh_hotspot_doorl_rimmington")
    val door_right = find("poh_hotspot_doorr_rimmington")
    val door_dungeon = find("poh_hotspot_door_dungeon")

    /** Hotspot and built furniture locs named by the room data. */
    val byName: Map<String, LocType> =
        (ConstructionData.spots.map { it.hotspot } +
                ConstructionData.options.flatMap { it.locs.values } +
                ChapelWindows.variants(ConstructionData.options.flatMap { it.locs.values }) +
                listOf("round", "square", "kite").flatMap { shape ->
                    CrestShields.CRESTS.map { "poh_${shape}_shield_$it" }
                })
            .distinct()
            .associateWith { find(it) }
}

internal object ConstructionObjs : ObjReferences() {
    val construction_capes =
        listOf(find("skillcape_construction"), find("skillcape_construction_trimmed"))
    val hammer = find("hammer")
    val saw = find("poh_saw")
    val coins = find("coins")
    val house_tab = find("poh_tablet_teleporttohouse")
    /**
     * Filled watering cans (1-8 doses). Deviation from the Wiki: Gricoller's can (zeah_wateringcan)
     * "acts like a watering can" (Wiki "Gricoller's can"), but it isn't counted here because its
     * charges aren't tracked.
     */
    val watering_cans = (1..8).map { find("watering_can_$it") }

    val byName: Map<String, ObjType> =
        (ConstructionData.options.flatMap { o -> o.materials.flatMap { it.first.split('|') } + o.icon } +
                ConstructionData.nails)
            .distinct()
            .associateWith { find(it) }
}

internal object ConstructionSeqs : SeqReferences() {
    val build = find("human_poh_build")
    val cast_teleport = find("human_castteleport")
    val break_tablet = find("poh_smash_magic_tablet")
    val sit_throne = find("sitting_throne")
}

internal object ConstructionSpots : SpotanimReferences() {
    val teleport = find("teleport_casting")
}

internal object ConstructionComponents : ComponentReferences() {
    val house_teleport = find("magic_spellbook:teleport_to_your_house")
    val options_tele_on = find("poh_options:tele_on")
    val options_tele_off = find("poh_options:tele_off")
    val options_build_mode_on = find("poh_options:build_mode_on")
    val options_build_mode_off = find("poh_options:build_mode_off")
    val options_default_build_on = find("poh_options:default_build_mode_on")
    val options_default_build_off = find("poh_options:default_build_mode_off")
    val options_leave_house = find("poh_options:leave_house")
    val options_expel_guests = find("poh_options:expel_guests")
    val options_call_servant = find("poh_options:call_servant")
    val options_viewer = find("poh_options:viewer")
    val options_doors =
        listOf(
            find("poh_options:doors_closed"),
            find("poh_options:doors_open"),
            find("poh_options:doors_none"),
        )
}

/** Saved per character. PR1's parlour varp is world's (65770); PR2's are skilling's 65609+. */
internal object ConstructionVarpBuilds : VarpBuilder() {
    init {
        build("poh_parlour_furniture")
        for (i in 1..LAYOUT_VARPS) build("poh_layout_$i")
        for (i in 1..ConstructionData.MAX_SLOTS) build("poh_room_furniture_$i")
        // P2a: the POH obelisk's chosen wilderness obelisk (index + 1; 0 = none). Skilling 65687.
        build("poh_obelisk_destination")
        // P2a floors: 2 bits per room slot (0 ground, 1 upstairs, 2 basement). Skilling
        // 65693-65695.
        for (i in 1..FLOOR_VARPS) build("poh_room_floor_$i")
        // P2a: the portal nexus's added teleports, one bit per cache teleport spell (31 per
        // varp). Skilling 65688-65689.
        build("poh_nexus_destinations")
        build("poh_nexus_destinations_2")
        // P2a: the estate agent's house town (bits 0-3) and style (4-7). Skilling 65696.
        build("poh_house_location")
        // House Options "Teleport Inside" (1 = off: Teleport to House lands outside). Skilling
        // 65502. Not the cache's poh_tele_toggle: its varp (cws_var_3) shares bits the client
        // may set itself (magic filters), which a server write would wipe.
        build("poh_teleport_outside")
        // House Options "Default Building Mode" (1 = on: teleports and the portal's Enter land in
        // building mode). Skilling 65503; own varp for the same reason as poh_teleport_outside.
        build("poh_default_build_mode")
        // The superior garden topiary's clipped shape (index into TopiaryShape; 0 = the bush).
        // Skilling 65595.
        build("poh_topiary_shape")
        // The treasure room chest's stored coins, and when the chest was built (minutes since the
        // epoch: treasure can be added five minutes later). Skilling 65596-65597.
        build("poh_treasure_coins")
        build("poh_treasure_built_at")
    }
}

/** Two room slots per layout varp ([ROOM_SLOT_BITS] bits each). */
internal const val LAYOUT_VARPS = (ConstructionData.MAX_SLOTS + 1) / 2

/** Slot bits: x (4), z (4), room type id (5), rotation (2). */
internal const val ROOM_SLOT_BITS = 15

/**
 * The client's POH state varbits (the House Options panel highlights from them). Their base varps
 * (poh_debug, poh_leaguehall_1) hold only server-set bits, so writing them is safe.
 */
internal object ConstructionVarBits : VarBitReferences() {
    val building_mode = find("poh_building_mode")
    val teleport_building_mode = find("poh_teleport_building_mode")
}

internal object ConstructionVarps : VarpReferences() {
    /** PR1 parlour furniture (3 bits per PR1 group); migrated into slot 1 on first entry. */
    val parlour = find("poh_parlour_furniture")
    val layout = (1..LAYOUT_VARPS).map { find("poh_layout_$it") }
    val furniture = (1..ConstructionData.MAX_SLOTS).map { find("poh_room_furniture_$it") }
    val floors = (1..FLOOR_VARPS).map { find("poh_room_floor_$it") }
    val teleport_outside = find("poh_teleport_outside")
    val topiary_shape = find("poh_topiary_shape")
    val treasure_coins = find("poh_treasure_coins")
    val treasure_built_at = find("poh_treasure_built_at")
    /**
     * World's diaries varp (FaladorEasyScript builds it): Sir Renitee's crest, 1-16; 0 = never set.
     */
    val family_crest = find("family_crest")
    val default_build_mode = find("poh_default_build_mode")
}

internal const val FLOOR_VARPS = 3

/** POH stairs: up (ground / basement), their tops (going down), spirals (both ways). */
internal object PohStairLocs : LocReferences() {
    val up = listOf(find("poh_stairs_3"), find("poh_stairs_4"), find("poh_stairs_5"))
    val top = listOf(find("poh_stairstop_3"), find("poh_stairstop_4"), find("poh_stairstop_5"))
    val spiral = listOf(find("poh_spiralstairs"), find("poh_spiralstairs_2"))
    val byName: Map<String, LocType> =
        (listOf(
                "poh_stairs_3",
                "poh_stairs_4",
                "poh_stairs_5",
                "poh_stairstop_3",
                "poh_stairstop_4",
                "poh_stairstop_5",
                "poh_spiralstairs",
                "poh_spiralstairs_2",
            ))
            .associateWith { find(it) }
}

/**
 * Region placement of a house: room slot (x, z) is region zone (x, z); a new house has its garden
 * at ([START_X], [START_Z]) with the parlour east of it, leaving room to grow on every side.
 */
internal object PohTemplates {
    /**
     * The template's void zone: every tile uses overlay 41, whose colour is the client's magenta
     * "draw nothing" colour, so copying it around the rooms gives OSRS's black surround instead of
     * the white of unmapped zones.
     */
    val void = ZoneKey(236, 881, 0)

    /** Zones per side of a small region (128 tiles). */
    const val REGION_ZONES = 16

    const val START_X = 4
    const val START_Z = 4

    /** Outside the Rimmington house portal. */
    val rimmington: CoordGrid = CoordGrid(2954, 3224, 0)
}

internal object ConstructionInterfaces : InterfaceReferences() {
    val questdisplay = find("questdisplay")
}

/**
 * Wiki "Topiary bush": the shapes Clip sculpts, each needing one kill of its boss (collection log
 * kill names). Index 0 is the unclipped bush.
 */
internal enum class TopiaryShape(val label: String, val loc: String, val kills: String?) {
    Bush("Bush", "poh_topiary_null", null),
    Kraken("Kraken", "poh_topiary_kraken", "kraken"),
    Zulrah("Zulrah", "poh_topiary_zulrah", "zulrah"),
    KalphiteQueen("Kalphite Queen", "poh_topiary_kq", "kalphite queen"),
    Cerberus("Cerberus", "poh_topiary_cerb", "cerberus"),
    AbyssalSire("Abyssal Sire", "poh_topiary_sire", "abyssal sire"),
    Skotizo("Skotizo", "poh_topiary_skotizo", "skotizo"),
    Vorkath("Vorkath", "poh_topiary_vorkath", "vorkath"),
    AlchemicalHydra("Alchemical Hydra", "poh_topiary_hydra", "alchemical hydra"),
    Nightmare("The Nightmare", "poh_topiary_nightmare", "the nightmare"),
}

internal object TopiaryLocs : LocReferences() {
    val byShape: Map<TopiaryShape, LocType> = TopiaryShape.entries.associateWith { find(it.loc) }
}

internal object TopiaryObjs : ObjReferences() {
    val secateurs = find("secateurs")
    val magic_secateurs = find("fairy_enchanted_secateurs")
}

/** Dungeon doors and oubliette cage doors: (closed, open) loc pairs for the owner's Open/Close. */
internal object PohDoorLocs : LocReferences() {
    val pairs: List<Pair<LocType, LocType>> =
        listOf("l", "r").flatMap { side ->
            listOf("oak", "steel", "marble").map { wood ->
                find("poh_dungeon_${side}door_$wood") to
                    find("poh_dungeon_${side}door_${wood}_open")
            }
        } +
            listOf("oak", "oak+steel", "steel", "steel+spikes", "bones").map { cage ->
                find("poh_cage_dungeon_${cage}_door") to find("poh_cage_dungeon_${cage}_door_open")
            }
}

/**
 * Throne room trapdoors (closed, open), the throne benches and the formal garden's dungeon
 * entrance.
 */
internal object PohPassageLocs : LocReferences() {
    val trapdoors: List<Pair<LocType, LocType>> =
        listOf("oak", "teak", "mag").map {
            find("poh_trapdoor_${it}_7") to find("poh_trapdoor_${it}_open_7")
        }
    val benches = (1..3).map { find("poh_throneroom_bench_$it") }
    val dungeon_entrance = find("poh_crude_garden_centrepiece5")
    val prize_chests = listOf("oak", "teak", "mag").map { find("poh_prize_chest_${it}_closed") }
}

/**
 * Wiki "Chapel": "The chapel aligns to either Guthix, Saradomin, Zamorak, or Bob depending on the
 * icon chosen. The default alignment is to Saradomin if no icon is built", and the windows show
 * that god (Wiki "Decorative window": "it will take the shape of the god the chapel is dedicated
 * to"; "Stained glass": "The window's glass changes according to the Icon you have"). Their
 * versions Saradomin, Guthix, Zamorak, Bob and Gnome child are the cache's
 * poh_<style>_window_<god> (decorative) and poh_<style>_window_<god>2 (stained glass), Wiki ids
 * e.g. 13222 / 13220 / 13224 / 13218 / 40879 (tropical wood). poh_rooms.tsv names the Saradomin
 * version; the chapel's icon picks the god.
 */
internal object ChapelWindows {
    /** The chapel's icon space and window space (cache poh_dummy_chapel hotspots 0 and 3). */
    const val ICON_GROUP = 0
    const val WINDOW_GROUP = 3

    /**
     * By icon tier (the cache icon_hotspot options: Saradomin, Zamorak and Guthix symbols, then
     * their icons, Bob icon, Gnome Child icon). Gnome Child: Wiki "Gnome child icon
     * (Construction)" ("aligning the player's chapel toward the gnome child", 6 January 2021), and
     * the windows' "Gnome child" version (same release; cache poh_<style>_window_gnomechild).
     */
    private val GODS =
        listOf("saradomin", "zamorak", "guthix", "saradomin", "zamorak", "guthix", "bob", "gnomechild")
    /** Style names may hold digits (poh_xmas2020_window_saradomin). */
    private val SARADOMIN = Regex("^(poh_[a-z0-9]+_window)_saradomin(2?)$")

    /** The god of a chapel with icon [iconTier] built (0: none, Saradomin). */
    fun god(iconTier: Int): String = GODS.getOrElse(iconTier - 1) { "saradomin" }

    /** [built] (a Saradomin window loc, or anything else unchanged) for the chapel's icon. */
    fun forIcon(built: String, iconTier: Int): String =
        SARADOMIN.matchEntire(built)?.let { "${it.groupValues[1]}_${god(iconTier)}${it.groupValues[2]}" }
            ?: built

    /** Every god's version of the Saradomin window locs in [names]. */
    fun variants(names: Collection<String>): List<String> =
        names.filter { SARADOMIN.matches(it) }.flatMap { name -> (1..GODS.size).map { forIcon(name, it) } }.distinct()
}

/** Wiki "Heraldic crest": the sixteen crests, in Sir Renitee's (and the varp's) order. */
internal object CrestShields {
    val CRESTS =
        listOf(
            "arrav",
            "asgarnia",
            "dorgeshuun",
            "dragon",
            "fairy",
            "guthix",
            "ham",
            "horse",
            "jogre",
            "kandarin",
            "misthalin",
            "money",
            "saradomin",
            "skull",
            "varrock",
            "zamorak",
        )
    private val SHIELD = Regex("^poh_(round|square|kite)_shield_saradomin$")

    /** The crest variant of a Saradomin crest shield loc name, or null if it isn't one. */
    fun withCrest(name: String, crest: Int): String? {
        val match = SHIELD.matchEntire(name) ?: return null
        val key = CRESTS.getOrNull(crest - 1) ?: return null
        return "poh_${match.groupValues[1]}_shield_$key"
    }
}
