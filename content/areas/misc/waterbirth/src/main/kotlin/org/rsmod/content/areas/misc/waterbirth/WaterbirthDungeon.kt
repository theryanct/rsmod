package org.rsmod.content.areas.misc.waterbirth

import jakarta.inject.Inject
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onApNpc2
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Waterbirth Island Dungeon's two gates on the way to the Dagannoth Kings (OSRS Wiki "Waterbirth
 * Island Dungeon", "Door-support"). The ladders and caves themselves are data (generic-locs
 * `loc_transports_hand.tsv`).
 *
 * The three pressure doors (room 1 to the three paths): a door opens for a player standing on one
 * of its two pads while the other pad holds another player or their pet rock (used on that pad).
 * The rock stays with its owner; it only marks the pad.
 *
 * The door-supports (npcs propping the central room's three doors, each on a
 * `dagcave_invisibleblocking` loc): "Destroy" with a Ranged or Magic attack knocks one down
 * (falling, then fallen) and lifts its blocker for [SUPPORT_DOWN_TICKS], then it is propped up
 * again. Feature "Waterbirth door-supports fall to any hit" (default on, Ryan): any side. Off =
 * OSRS: the support of the path you stand on can't be hit from the front.
 */
class WaterbirthDungeon
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val players: PlayerList,
    private val locRepo: LocRepository,
    private val attackStyles: AttackStyles,
) : PluginScript() {
    /** Per player (slot): the pad tile their pet rock sits on. */
    private val rocks = HashMap<Int, CoordGrid>()

    override fun ScriptContext.startup() {
        for (door in WaterbirthLocs.doors) onOpLoc1(door) { openDoor(it.loc) }
        for (pad in WaterbirthLocs.pads) onOpLocU(pad, WaterbirthObjs.pet_rock) { placeRock(it.loc) }
        for ((support, fallen) in WaterbirthNpcs.supports) {
            onOpNpc2(support) { destroy(it.npc, fallen) }
            onApNpc2(support) { destroy(it.npc, fallen) }
        }
    }

    /* Pressure doors */

    private fun ProtectedAccess.placeRock(pad: BoundLocInfo) {
        rocks[player.slotId] = pad.coords
        // Authored line (not Wiki).
        mes("You place your pet rock on the pressure pad.")
    }

    private fun ProtectedAccess.openDoor(door: BoundLocInfo) {
        val d = door.coords
        // The pads sit west of each door: on its south tile and its north tile (2 apart).
        val pads = listOf(CoordGrid(d.x - 1, d.z, d.level), CoordGrid(d.x - 1, d.z + 2, d.level))
        if (coords.x > d.x) {
            // Back out to room 1: the doors open from the paths' side.
            telejump(CoordGrid(d.x - 2, d.z + 1, d.level))
            return
        }
        val mine = pads.firstOrNull { it == coords }
        if (mine == null) {
            // Authored line (not Wiki).
            mes("The door won't budge. Perhaps the pressure pads beside it open it.")
            return
        }
        val other = pads.first { it != mine }
        val held =
            rocks[player.slotId] == other && WaterbirthObjs.pet_rock in inv ||
                players.any { it !== player && it.coords == other }
        if (!held) {
            // Authored line (not Wiki).
            mes("Something needs to hold down the other pressure pad.")
            return
        }
        if (rocks[player.slotId] == other) {
            rocks.remove(player.slotId)
            // Authored line (not Wiki).
            mes("You pick your pet rock back up as the door opens.")
        }
        telejump(CoordGrid(d.x + 1, d.z + 1, d.level))
    }

    /* Door-supports */

    private fun ProtectedAccess.destroy(npc: Npc, fallen: NpcType) {
        if (npc.transmog != null) return
        val style = attackStyles.get(player)
        val ranged = style?.isRanged == true || style?.isMagic == true || player.vars[varbits.autocast_set] == 1
        if (!ranged) {
            // Authored line (not Wiki): the supports fall to Ranged or Magic.
            mes("You'll need a Ranged or Magic attack to knock that down.")
            return
        }
        if (!player.isFeatureOn(Feature.WaterbirthDoorSupports) && isFront(npc)) {
            // OSRS Wiki "Door-support".
            mes("This door does not seem to be openable from this side...")
            return
        }
        player.facePathingEntitySquare(npc)
        npc.transmog(npcTypes[fallen], SUPPORT_DOWN_TICKS)
        locRepo.findExact(npc.coords, WaterbirthLocs.blocking)?.let { locRepo.del(it, SUPPORT_DOWN_TICKS) }
    }

    /** The support nearest the player is the one on their own path (its door faces them). */
    private fun ProtectedAccess.isFront(npc: Npc): Boolean {
        val nearest =
            WaterbirthNpcs.supports.keys.mapNotNull { type -> SUPPORT_TILES[type.id]?.let { type to it } }
                .minByOrNull { (_, at) -> at.chebyshevDistance(coords) }
        return nearest?.first?.id == npc.type.id
    }

    private fun CoordGrid.chebyshevDistance(o: CoordGrid): Int = maxOf(kotlin.math.abs(x - o.x), kotlin.math.abs(z - o.z))

    private companion object {
        /** Authored estimate: the Wiki only says the props are "eventually put back up again". */
        const val SUPPORT_DOWN_TICKS = 100
        val SUPPORT_TILES: Map<Int, CoordGrid> by lazy {
            mapOf(
                WaterbirthNpcs.north.id to CoordGrid(2545, 10145, 0),
                WaterbirthNpcs.south.id to CoordGrid(2545, 10141, 0),
                WaterbirthNpcs.west.id to CoordGrid(2543, 10143, 0),
            )
        }
    }
}

object WaterbirthSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<WaterbirthSpawns>("spawns.toml")
    }
}

internal object WaterbirthLocs : LocReferences() {
    val doors: List<LocType> =
        listOf(find("dagannoth_pressure_door"), find("dagannoth_pressure_door2"), find("dagannoth_pressure_door3"))
    val pads: List<LocType> = listOf(find("dagannoth_pressure_pad_1"), find("dagannoth_pressure_pad_2"))
    val blocking: LocType = find("dagcave_invisibleblocking")
}

internal object WaterbirthNpcs : NpcReferences() {
    val north: NpcType = find("dagannoth_weak_door_north")
    val south: NpcType = find("dagannoth_weak_door_south")
    val west: NpcType = find("dagannoth_weak_door_west")
    /** Each support and its fallen form. */
    val supports: Map<NpcType, NpcType> =
        mapOf(
            north to find("dagannoth_weak_door_fallen_north"),
            south to find("dagannoth_weak_door_fallen_south"),
            west to find("dagannoth_weak_door_fallen_west"),
        )
}

internal object WaterbirthObjs : ObjReferences() {
    /** Askeladden's pet rock. */
    val pet_rock = find("vt_useless_rock")
}
