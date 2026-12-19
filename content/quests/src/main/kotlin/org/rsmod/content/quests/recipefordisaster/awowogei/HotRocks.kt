package org.rsmod.content.quests.recipefordisaster.awowogei

import jakarta.inject.Inject
import org.rsmod.api.config.Constants
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.monkeymadness1.MmObjs
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The cave under the Temple of Marimbo where the stuffed snake is cooked (OSRS Wiki, Recipe for
 * Disaster/Freeing King Awowogei; Transcript "Entering/exiting the cave to cook the snake"). Between
 * the crack and the long hot rock lie hot coals: "you need to equip your zombie greegree, as the hot
 * coals will prevent you from going to the other side and cause you to take repeated damage
 * otherwise."
 *
 * On the map the server's invisible walls close columns [WEST_EDGE] + 1 and [EAST_EDGE] to walking,
 * so a per-tick timer carries the player over: a zombie monkey both ways, on stepping onto the edge.
 *
 * Authored: the size and pace of the burns, and that anyone may cross back east (burnt), so nobody who
 * takes the greegree off by the rock is shut in.
 */
class HotRocks
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val launcher: ProtectedAccessLauncher,
    private val random: GameRandom,
) : PluginScript() {
    /** Where each player in the cave last stood and in which form, and the ticks since the last burn. */
    private class Walker(var tile: CoordGrid?, var zombie: Boolean = false, var sinceBurn: Int = BURN_EVERY)

    // transient: only compares consecutive ticks in the cave; logging in there starts a fresh one.
    private val walkers = HashMap<Int, Walker>()

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, CaveLocs.temple_crack, "Enter") { squeeze(CAVE_SIDE) }
        onLocOpLabel(locTypes, CaveLocs.cave_crack, "Enter") { squeeze(TEMPLE_SIDE) }
        onPlayerSoftTimer(CaveTimers.coals) { player.tick() }
        onPlayerLogin { if (inCave(player.coords)) player.begin() }
        onPlayerLogout { walkers.remove(player.uid.packed) }
    }

    private suspend fun ProtectedAccess.squeeze(to: CoordGrid) {
        telejump(to)
        if (inCave(to)) player.begin()
        mesbox("You squeeze through the gap.")
    }

    private fun Player.begin() {
        walkers[uid.packed] = Walker(tile = null)
        softTimer(CaveTimers.coals, 1)
    }

    private fun Player.tick() {
        val here = coords
        if (!inCave(here)) {
            clearSoftTimer(CaveTimers.coals)
            walkers.remove(uid.packed)
            return
        }
        val walker = walkers.getOrPut(uid.packed) { Walker(tile = null) }
        val zombie = worn.any { it != null && it.id in ZOMBIE_GREEGREES }
        walker.sinceBurn++
        if (!zombie && onCoals(here) && walker.sinceBurn >= BURN_EVERY) {
            walker.sinceBurn = 0
            mes("The hot rocks burn your feet.")
            queueHit(delay = 1, type = HitType.Typeless, damage = random.of(1, MAX_BURN))
        }
        val to = crossing(walker.tile, here, zombie, turned = zombie && !walker.zombie)
        // Busy (in a chat, say): the last tile and form stay, so the next tick tries again.
        if (to != null && !launcher.launch(this) { carry(here, to) }) return
        walker.tile = to ?: here
        walker.zombie = zombie
    }

    private suspend fun ProtectedAccess.carry(from: CoordGrid, to: CoordGrid) {
        val ticks = maxOf(1, kotlin.math.abs(to.x - from.x))
        val face = if (to.x > from.x) Constants.em_face_east else Constants.em_face_west
        exactMove(from, to, 0, ticks * CYCLES_PER_TICK, face)
        delay(ticks)
    }

    companion object {
        /** Beside the two cracks, on open floor (cache map; authored tiles). */
        val TEMPLE_SIDE = CoordGrid(2806, 9199, 0)
        val CAVE_SIDE = CoordGrid(3068, 5485, 0)

        /** The coals `inviswall_serverside` closes on either side of 3063 (cache map). */
        const val WEST_EDGE = 3062
        const val EAST_EDGE = 3064

        private val CAVE_X = 3050..3069
        private val CAVE_Z = 5477..5492

        /** The `100_ilm_hotcoal_*` tiles (cache map). */
        private val COALS_X = WEST_EDGE..EAST_EDGE
        private val COALS_Z = 5483..5487

        private const val BURN_EVERY = 3
        private const val MAX_BURN = 3
        private const val CYCLES_PER_TICK = 30

        private val ZOMBIE_GREEGREES: Set<Int> by lazy {
            setOf(MmObjs.small_zombie_greegree.id, MmObjs.large_zombie_greegree.id)
        }

        fun inCave(at: CoordGrid): Boolean = at.level == 0 && at.x in CAVE_X && at.z in CAVE_Z

        private fun onCoals(at: CoordGrid): Boolean = at.x in COALS_X && at.z in COALS_Z

        /**
         * Where a player who was at [last] (null: just arrived or logged in) and stands [here] is
         * carried, or null. Only a step onto an edge from its own side crosses, so being set down on
         * the far edge doesn't send the player back; nor need a player stopped on the east edge step off
         * it again after they [turned] into a zombie monkey there.
         */
        fun crossing(last: CoordGrid?, here: CoordGrid, zombie: Boolean, turned: Boolean = false): CoordGrid? {
            if (here.z !in COALS_Z) return null
            return when {
                here.x == WEST_EDGE + 1 -> here.copy(x = EAST_EDGE)
                last == null -> null
                here.x == WEST_EDGE && last.x < WEST_EDGE -> here.copy(x = EAST_EDGE)
                here.x == EAST_EDGE && zombie && (last.x > EAST_EDGE || turned) -> here.copy(x = WEST_EDGE)
                else -> null
            }
        }
    }
}

internal object CaveLocs : LocReferences() {
    val temple_crack = find("100_ilm_zombie_cave_crack")
    val cave_crack = find("100_ilm_cavewall_crack")
}

internal object CaveTimers : TimerReferences() {
    /** Custom timer (65633, never saved): the hot coals, every tick while in the cave. */
    val coals = find("ilm_hot_coals")
}
