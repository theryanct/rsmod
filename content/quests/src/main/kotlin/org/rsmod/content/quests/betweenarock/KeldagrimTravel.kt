package org.rsmod.content.quests.betweenarock

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The way into Keldagrim from Rellekka (OSRS Wiki Keldagrim / Dwarven Ferryman / Dwarven Boatman),
 * missing until Between a Rock... needed it:
 * - the tunnel north-east of Rellekka (2731,3712) and its end in the statue cave (2771,10161);
 * - the crack between the two dwarf statues (2781,10161) and the cave mouth by the river docks in
 *   Keldagrim's south-west mine (2838,10123);
 * - the two Dwarven Ferrymen across the River Kelda (2839,10128 and 2855,10144; Dondakan's side is
 *   the second), 2 coins each way, free with a Ring of Charos(a) worn; the mines-side ferryman
 *   takes what you have if it's less than 2;
 * - the Dwarven Boatman at the docks (2842,10129) and his partner in the city (2888,10227), free.
 *
 * The boatman by the docks is spawned as his multi (`dwarf_city_boatman_mines`): the client shows
 * his pre-quest self (Talk-to only, The Giant Dwarf's start) until that quest is started, then
 * Travel. Npc op events key on the spawned (base) id, so Travel binds on the base at the
 * post-quest child's slot; his Talk-to is The Giant Dwarf's (QuestTalk.forwardBase).
 *
 * Simplified: arrival tiles are the nearest walkable tile to each landing (check in game). Talk-to
 * on the ferrymen and the city boatman stays unbound.
 */
class KeldagrimTravel
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    override fun ScriptContext.startup() {
        bindLoc(RockLocs.rellekka_tunnel, "Enter", STATUE_CAVE)
        bindLoc(RockLocs.cave_tunnel, "Enter", RELLEKKA)
        bindLoc(RockLocs.statue_crack, "Go-through", RIVER_DOCKS)
        bindLoc(RockLocs.mines_cave_entrance, "Go-through", STATUE_CRACK)

        bindNpc(RockNpcs.ferryman_entrance, "Travel") { ferry(toMines = true) }
        bindNpc(RockNpcs.ferryman_mines, "Travel") { ferry(toMines = false) }
        bindNpc(RockNpcs.boatman_mines, "Travel", labelsFrom = RockNpcs.boatman_entrance) {
            boat(CITY_DOCK, "The boatman takes you up the river to Keldagrim.")
        }
        bindNpc(RockNpcs.boatman_city, "Travel") { boat(MINES_DOCK, "The boatman takes you down the river to the mines.") }
    }

    private fun ScriptContext.bindLoc(loc: LocType, label: String, dest: CoordGrid) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        onLocOpLabel(locTypes, loc, label) {
            telejump(collision.nearestWalkable(dest))
            delay(1)
        }
    }

    /** Binds [npc]'s op at the slot [labelsFrom] shows [label] (a multi base has no ops itself). */
    private fun ScriptContext.bindNpc(
        npc: NpcType,
        label: String,
        labelsFrom: NpcType = npc,
        action: suspend ProtectedAccess.() -> Unit,
    ) {
        val op = npcTypes[labelsFrom].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isNpcOpBound(npc, op)) return
        when (op) {
            1 -> onOpNpc1(npc) { action() }
            2 -> onOpNpc2(npc) { action() }
            3 -> onOpNpc3(npc) { action() }
            4 -> onOpNpc4(npc) { action() }
            else -> onOpNpc5(npc) { action() }
        }
    }

    private suspend fun ProtectedAccess.ferry(toMines: Boolean) {
        if (RockObjs.ring_of_charos_a !in player.worn) {
            val coins = invTotal(inv, RockObjs.coins)
            val fare = if (toMines) FERRY_FARE else minOf(FERRY_FARE, coins)
            if (toMines && !carries(RockObjs.coins, FERRY_FARE)) {
                mes("You need $FERRY_FARE coins to pay the ferryman.") // Authored (not Wiki).
                return
            }
            if (fare > 0) invDel(inv, RockObjs.coins, fare)
        }
        mes("The ferryman takes you across the river.") // Authored (not Wiki).
        telejump(collision.nearestWalkable(if (toMines) DONDAKAN_BANK else ENTRANCE_BANK))
        delay(1)
    }

    private suspend fun ProtectedAccess.boat(dest: CoordGrid, message: String) {
        mes(message) // Authored (not Wiki).
        telejump(collision.nearestWalkable(dest))
        delay(1)
    }

    private companion object {
        const val FERRY_FARE = 2

        val STATUE_CAVE = CoordGrid(2773, 10161, 0)
        val RELLEKKA = CoordGrid(2731, 3711, 0)
        val RIVER_DOCKS = CoordGrid(2838, 10125, 0)
        val STATUE_CRACK = CoordGrid(2779, 10161, 0)
        val ENTRANCE_BANK = CoordGrid(2839, 10127, 0)
        val DONDAKAN_BANK = CoordGrid(2855, 10143, 0)
        val CITY_DOCK = CoordGrid(2888, 10226, 0)
        val MINES_DOCK = CoordGrid(2842, 10128, 0)
    }
}
