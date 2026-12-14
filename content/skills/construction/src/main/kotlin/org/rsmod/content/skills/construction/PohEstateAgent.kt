package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.other.skillcapes.skillcapeOption
import org.rsmod.content.other.skillcapes.skillcapeTalk
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The estate agents (OSRS Wiki "Estate agent", its transcript, and Template:Table/POH locations):
 * "Can you move my house please?" moves the house portal to another town (Construction level and
 * coins), "Can you redecorate my house please?" rebuilds every room in another style (the cache's
 * room templates: four styles per template region, one per plane). Both are saved in one varp
 * ([PohHouse.location] / [PohHouse.style]); the house portals in other towns say the house isn't
 * there.
 *
 * Simplified (Authored, not Wiki): the relocation / style interfaces are plain menus; Aldarin and
 * the Varlamore towns aren't offered; Hosidius needs no Kourend visit; Prifddinas always gets
 * "Where? Never heard of it." until Song of the Elves exists here. The event and blueprint styles
 * (Deathly mansion, Twisted theme, Hosidius house, Cosy cabin, Wilderness theme) are unlocked by
 * default, Ryan 12-13: no Halloween / Christmas event, and no blueprints are needed or taken.
 */
class PohEstateAgent
@Inject
constructor(private val npcTypes: NpcTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for (agent in EstateAgentNpcs.agents) default(npcTypes, agent) { talk(it) }
        }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        var pick = 0
        startDialogue(npc) {
            chatNpc(neutral, "Hello. Welcome to the Gielinor Housing Agency! What can I do for you?")
            // Wiki "Cape of Accomplishment": every estate agent sells the Construction cape (the
            // option and talk are Alwyn's, Transcript:Alwyn).
            pick =
                choice5(
                    "Can you move my house please?", 1,
                    "Can you redecorate my house please?", 2,
                    "Tell me about houses!", 3,
                    skillcapeOption(player, stats.construction) ?: "Tell me about skillcapes.", 4,
                    "Nothing, thanks.", 0, // Authored (not Wiki): a way out of the menu.
                )
        }
        when (pick) {
            1 -> move(npc)
            2 -> redecorate(npc)
            3 -> aboutHouses(npc)
            4 -> skillcapeTalk(npc, stats.construction)
        }
    }

    private suspend fun ProtectedAccess.move(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Can you move my house please?")
            chatNpc(neutral, "Where would you like it moved to?")
        }
        val towns = PohHouse.LOCATIONS
        val picked = menu("Where would you like it moved to?", hotkeys = true, choices = towns.map { it.label } + "Cancel")
        val town = towns.getOrNull(picked) ?: return
        startDialogue(npc) {
            chatPlayer(neutral, "To ${town.label} please!")
            when {
                town.key == "prifddinas" -> chatNpc(neutral, "Where? Never heard of it.")
                stat(stats.construction) < town.level ->
                    chatNpc(neutral, "I'm afraid you don't have a high enough Construction level to move there. You need to have level ${town.level}.")
                PohHouse.location(player) == town -> chatNpc(neutral, "Your house is already there!")
                invTotal(inv, EstateAgentObjs.coins) < town.cost ->
                    chatNpc(neutral, "Hmph. Come back when you have ${"%,d".format(town.cost)} coins.")
                else -> {
                    invDel(inv, EstateAgentObjs.coins, town.cost)
                    PohHouse.setLocation(player, town)
                    chatNpc(neutral, "Your house has been moved to ${town.label}.")
                }
            }
        }
    }

    private suspend fun ProtectedAccess.redecorate(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Can you redecorate my house please?")
            chatNpc(neutral, "Certainly. My magic can rebuild the house in a completely new style! What style would you like?")
        }
        val styles = PohHouse.STYLES
        val picked = menu("What style would you like?", hotkeys = true, choices = styles.map { it.label } + "Cancel")
        val style = styles.getOrNull(picked) ?: return
        startDialogue(npc) {
            when {
                // Authored (not Wiki): the transcript's level lines are only for moving; OSRS's style
                // interface greys the styles out below their level.
                stat(stats.construction) < style.level ->
                    chatNpc(neutral, "You need a Construction level of ${style.level} for that style.")
                PohHouse.style(player) == style -> chatNpc(neutral, "Your house is already in that style!")
                invTotal(inv, EstateAgentObjs.coins) < style.cost ->
                    chatNpc(neutral, "Hmph. Come back when you have ${"%,d".format(style.cost)} coins.")
                else -> {
                    // Twisted and Wilderness theme cost nothing (Wiki "Table/POH redecoration").
                    if (style.cost > 0) invDel(inv, EstateAgentObjs.coins, style.cost)
                    PohHouse.setStyle(player, style)
                    // Varrock Hard: "Have the Varrock estate agent decorate your house with Fancy
                    // Stone." (the Varrock agent stands at 3240,3476).
                    if (style.label == "Fancy stone" && npc.coords.chebyshevDistance(VARROCK_AGENT) <= AGENT_RANGE) {
                        diaries.complete(player, DiaryTask.VarrockFancyStone)
                    }
                    chatNpc(neutral, "Your house has been redecorated.") // Wiki Transcript:Alwyn (house style purchase).
                    // Kandarin Hard: "Have the Seers' estate agent decorate your house with Fancy
                    // Stone." (the Seers' agent at 2735,3500, Quest Helper KandarinHard).
                    val c = npc.coords
                    if (style.label == "Fancy stone" && c.level == 0 && c.x in 2725..2745 && c.z in 3490..3510) {
                        diaries.complete(player, DiaryTask.KandarinFancyStone)
                    }
                }
            }
        }
    }

    private suspend fun ProtectedAccess.aboutHouses(npc: Npc) {
        startDialogue(npc) {
            chatNpc(neutral, "It all came out of the wizards' experiments. They found a way to fold space, so that they could pack many acres of land into an area only a foot across.")
            chatNpc(neutral, "They created several folded-space regions across Gielinor. Each one contains hundreds of small plots where people can build houses.")
            chatPlayer(neutral, "Ah, so that's how everyone can have a house without them cluttering up the world!")
            chatNpc(neutral, "Quite. The wizards didn't want to get bogged down in the business side of things so they hired me to sell the houses.")
            chatNpc(neutral, "There are various other people across Gielinor who can help you furnish your house.")
            chatNpc(neutral, "You should start by buying planks from a sawmill operator. Sawmills are located in north-east Varrock, the Woodcutting Guild located in south-west Hosidius and north-east Prifddinas.")
        }
    }
}

/** Where the house is and how it looks: [PohHouse.varp] bits 0-3 town, 4-7 style. */
object PohHouse {
    /** A house portal's town: Wiki level and cost, the portal loc and the tile outside it. */
    class Location(val key: String, val label: String, val level: Int, val cost: Int, val portal: () -> LocType, val outside: CoordGrid)

    /**
     * A house style: Wiki level and cost, and where its room templates are: [dx] zones east of the
     * basic-wood templates, on [plane]. [door] is the style's name in its per-style hotspot locs
     * (poh_hotspot_door<l|r>_<door>, poh_chapelwindow_hotspot_<door>, poh_<door>_window_*);
     * [doorHotspots] names the door hotspot locs its templates place, when they aren't its own.
     *
     * [window]: the loc that replaces the template's poh_dynamic_window (a placeholder the client
     * draws as a ghost window). Each is the style's own wall loc with a window, picked from the
     * cache (no Wiki page lists the window locs; inferred, not sourced): basic wood, Fremennik and
     * fancy stone sit next to their template wall (village_wall 13098 -> village_wall_window
     * 13099, viking_longhall_wall_inner 13111 -> 13112, yanille_poh_wall 13116 -> 13117); basic
     * stone's brickwall_window 13091 follows the template's brickwall_nosharelight 13090.
     * Whitewashed stone's desert_wall_window 13005 sits in the desert door set (13005-13010) and
     * shares desertwall's lighting (ambient 20 / contrast 25). Tropical has no window in the
     * poh_timberwall set: timberwall_with_window_2 shares poh_timberwall's recolours (5006, 6032 ->
     * 5665) and lighting (20 / 50). PohWindowWallsTest checks every style's windows against the
     * template placements (backlog #25).
     */
    class Style(
        val label: String,
        val level: Int,
        val cost: Int,
        val dx: Int,
        val plane: Int,
        val door: String,
        val window: String,
        val doorHotspots: String = door,
    )

    val LOCATIONS =
        listOf(
            Location("rimmington", "Rimmington", 1, 5_000, { EstateAgentLocs.rimmington }, CoordGrid(2954, 3224, 0)),
            Location("taverley", "Taverley", 10, 5_000, { EstateAgentLocs.taverley }, CoordGrid(2893, 3465, 0)),
            Location("pollnivneach", "Pollnivneach", 20, 7_500, { EstateAgentLocs.pollnivneach }, CoordGrid(3340, 3003, 0)),
            Location("hosidius", "Hosidius", 25, 8_750, { EstateAgentLocs.kourend }, CoordGrid(1742, 3517, 0)),
            Location("rellekka", "Rellekka", 30, 10_000, { EstateAgentLocs.rellekka }, CoordGrid(2670, 3631, 0)),
            Location("brimhaven", "Brimhaven", 40, 15_000, { EstateAgentLocs.brimhaven }, CoordGrid(2757, 3178, 0)),
            Location("yanille", "Yanille", 50, 25_000, { EstateAgentLocs.yanille }, CoordGrid(2544, 3095, 0)),
            Location("prifddinas", "Prifddinas", 70, 50_000, { EstateAgentLocs.prifddinas }, CoordGrid(3239, 6075, 0)),
        )

    /**
     * The cache's room-template copies (parlour walls per plane: region 29 planes 0-3, 30 0-3, 31
     * 0-3, 32 plane 0). The index is saved (bits 4-7 of the house varp, up to 16 styles): styles
     * are only ever appended.
     *
     * The last seven are unlocked by default, Ryan 12-13 (OSRS: a Halloween / Christmas event or
     * blueprints). Level and cost: Wiki "Template:Table/POH redecoration" (shown on every style's
     * page) and each style's page: Deathly mansion 1 / 35,000 (Wiki "Template:Table/POH styles"
     * says level 25; the style's page and the redecoration table say 1), Twisted theme 1 / free
     * (Wiki "Twisted (theme)": "for free, with the twisted blueprints"; "Table/POH styles" says
     * 5,000), Hosidius house 1 / 5,000, Cosy cabin 1 / 35,000 (Wiki "Cosy Cabin": the 2020
     * Christmas event's style, the cache's xmas2020 set), Canifis 60 / 10,000, Civitas 70 /
     * 35,000, Wilderness theme 1 / no cost (Wiki "Wilderness (theme)"; the cache's deadman set).
     * Their templates (dx, plane) are where the cache places each style's chapel window and door
     * hotspots. The Wilderness theme's templates (dx 24, plane 0) place the Basic stone door
     * hotspots (poh_hotspot_door*_lumbridge; no deadman ones exist). Their throne rooms place
     * another style's Floor space loc (cache templates; only deathly has its own): twisted's is
     * deathly's, canifis's rellekka's, the others rimmington's, so Floor decoration builds that
     * style's poh_floordecor_* there. Wiki "Floor decoration" lists only the six basic styles and
     * Deathly mansion (id 27072); the cache's poh_floordecor_deadman is an inactive floor detail the
     * Wilderness templates place in every room, not the furniture. Unsourced: which floor
     * decoration OSRS shows in the other added styles.
     *
     * Windows (unsourced picks, by name: the style set's wall-with-window loc): deathly, hosidius
     * and xmas2020 follow the wall + 1 rule; twisted and canifis take their *_wall_window_inner (as
     * Fremennik-style wood); civitas_poh_wall_window and deadman_poh_window are their sets' only
     * window walls.
     */
    val STYLES =
        listOf(
            Style("Basic wood", 1, 5_000, dx = 0, plane = 0, door = "rimmington", window = "village_wall_window"),
            Style("Basic stone", 10, 5_000, dx = 0, plane = 1, door = "lumbridge", window = "brickwall_window"),
            Style("Whitewashed stone", 20, 7_500, dx = 0, plane = 2, door = "pollnivneach", window = "desert_wall_window"),
            Style("Fremennik-style wood", 30, 10_000, dx = 0, plane = 3, door = "rellekka", window = "viking_longhall_wall_window_inner"),
            Style("Tropical wood", 40, 15_000, dx = 8, plane = 0, door = "brimhaven", window = "timberwall_with_window_2"),
            Style("Fancy stone", 50, 25_000, dx = 8, plane = 1, door = "yanille", window = "yanille_poh_wall_window"),
            Style("Deathly mansion", 1, 35_000, dx = 8, plane = 2, door = "deathly", window = "deathly_poh_wall_window"),
            Style("Twisted theme", 1, 0, dx = 8, plane = 3, door = "twisted", window = "twisted_poh_wall_window_inner"),
            Style("Hosidius house", 1, 5_000, dx = 16, plane = 0, door = "hosidius", window = "hosidius_poh_wall_window"),
            Style("Cosy cabin", 1, 35_000, dx = 16, plane = 1, door = "xmas2020", window = "xmas2020_poh_wall_window"),
            Style("Civitas", 70, 35_000, dx = 16, plane = 2, door = "civitas", window = "civitas_poh_wall_window"),
            Style("Canifis", 60, 10_000, dx = 16, plane = 3, door = "canifis", window = "canifis_poh_wall_window_inner"),
            Style(
                "Wilderness theme", 1, 0, dx = 24, plane = 0, door = "deadman", window = "deadman_poh_window",
                doorHotspots = "lumbridge",
            ),
        )

    private const val LOCATION_BITS = 4

    fun location(player: Player): Location =
        LOCATIONS.getOrElse(player.vars[EstateAgentVarps.house] and LOCATION_MASK) { LOCATIONS[0] }

    fun style(player: Player): Style =
        STYLES.getOrElse((player.vars[EstateAgentVarps.house] ushr LOCATION_BITS) and LOCATION_MASK) { STYLES[0] }

    fun setLocation(player: Player, location: Location) {
        val value = (player.vars[EstateAgentVarps.house] and LOCATION_MASK.inv()) or LOCATIONS.indexOf(location)
        VarPlayerIntMapSetter.set(player, EstateAgentVarps.house, value)
    }

    fun setStyle(player: Player, style: Style) {
        val keep = player.vars[EstateAgentVarps.house] and (LOCATION_MASK shl LOCATION_BITS).inv()
        VarPlayerIntMapSetter.set(player, EstateAgentVarps.house, keep or (STYLES.indexOf(style) shl LOCATION_BITS))
    }

    private const val LOCATION_MASK = (1 shl LOCATION_BITS) - 1
}

internal object EstateAgentNpcs : NpcReferences() {
    val agents = listOf(find("poh_estate_agent"), find("prif_estate_agent"))
}

internal object EstateAgentObjs : org.rsmod.api.type.refs.obj.ObjReferences() {
    val coins = find("coins")
}

internal object EstateAgentLocs : LocReferences() {
    val rimmington = find("poh_rimmington_portal")
    val dynamic_window = find("poh_dynamic_window")
    val windows = PohHouse.STYLES.associate { it.window to find(it.window) }
    val taverley = find("poh_taverly_portal")
    val pollnivneach = find("poh_pollnivneach_portal")
    val kourend = find("poh_kourend_portal")
    val rellekka = find("poh_rellekka_portal")
    val brimhaven = find("poh_brimhaven_portal")
    val yanille = find("poh_yanille_portal")
    val prifddinas = find("poh_prifddinas_portal")

    /** Every style's left and right door hotspots. */
    val doors =
        PohHouse.STYLES.map { it.doorHotspots }.distinct().flatMap {
            listOf(find("poh_hotspot_doorl_$it"), find("poh_hotspot_doorr_$it"))
        }
}

internal object EstateAgentVarps : VarpReferences() {
    val house = find("poh_house_location")
}

/** The estate agents' Wiki map pins: Varrock, Falador, Seers' Village, Ardougne, Hosidius. */
object EstateAgentNpcSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<PohEstateAgent>("estate_agent_npcs.toml")
    }
}

/** The Varrock estate agent's spawn (estate_agent_npcs.toml) and how far he may wander. */
private val VARROCK_AGENT = CoordGrid(3240, 3476, 0)
private const val AGENT_RANGE = 10
