package org.rsmod.content.areas.misc.tarswamp

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.axeWoodcuttingAnim
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Tar Swamp's paths and features (OSRS Wiki "Tar Swamp", "Vines (Tar Swamp)", "Thick vines
 * (Tar Swamp)", "Tendrils (Tar Swamp)", "Decaying trunk", "Mushy Bed", "Bellshroom", "Charles
 * Charlington", "Breadcrumbs"):
 * - Thick vine(s) and tendrils: chopped with any axe, 2 Woodcutting xp; vines: cleared with a rake,
 *   2 Farming xp. Either way the player goes through to the other side.
 * - Decaying trunk: climbed over, no requirements.
 * - Mud pit: 9 mushrooms (bittercaps) fill it into the single-use Mushy Bed (varbit
 *   `fossil_mushroom_bed`, in the Perm varp `fossil_perm_transmit`).
 * - Bellshroom: Investigate gives "Maybe it's hungry..."; breadcrumbs are its payment to enter the
 *   small western area; the inner bellshroom's Exit takes the player back to the entry point.
 * - Charles Charlington: Search gives the Archaeologist's diary if the player doesn't own one, else
 *   "Doesn't look like he knows I'm here."
 *
 * Unsourced, tagged: the landing tiles (Authored: the tile just past the obstacle's far edge, in
 * line with the player, or the nearest open tile; the bellshroom area's [INSIDE] and the entry
 * point [OUTSIDE] are read off the cache map); the 3-tick chop/rake (Authored); obstacles don't
 * change to their chopped models (Authored simplification, so no regrow time is needed); one
 * breadcrumb per entry (Authored: the Wiki says "payment" with no amount); the missing-tool and
 * mud pit lines (Authored (not Wiki)).
 */
class TarSwamp
@Inject
constructor(private val objTypes: ObjTypeList, private val xpMods: XpModifiers) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(TarSwampLocs.thick_vine) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.thick_vines) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.tendrils) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.vines) { clear(it.loc) }
        onOpLoc1(TarSwampLocs.trunk) { climb(it.loc) }
        onOpLoc1(TarSwampLocs.mud_pit) { fill() }
        onOpLoc1(TarSwampLocs.bellshroom) { mes("Maybe it's hungry...") }
        onOpLocU(TarSwampLocs.bellshroom, TarSwampObjs.breadcrumbs) { feed() }
        onOpLoc1(TarSwampLocs.bellshroom_exit) { exit() }
        onOpNpc1(TarSwampNpcs.charles) { search() }
    }

    private suspend fun ProtectedAccess.chop(loc: BoundLocInfo) {
        val axe = Woodcutting.findAxe(player, objTypes)
        if (axe == null) {
            mes("You need an axe to chop through these vines.") // Authored (not Wiki).
            return
        }
        anim(objTypes[axe].axeWoodcuttingAnim)
        delay(WORK_TICKS)
        resetAnim()
        statAdvance(stats.woodcutting, OBSTACLE_XP * xpMods.get(player, stats.woodcutting))
        telejumpNear(farSide(player.coords, loc), radius = 1)
    }

    private suspend fun ProtectedAccess.clear(loc: BoundLocInfo) {
        if (invTotal(inv, TarSwampObjs.rake) < 1) {
            mes("You need a rake to clear these vines.") // Authored (not Wiki).
            return
        }
        anim(TarSwampSeqs.rake)
        delay(WORK_TICKS)
        resetAnim()
        statAdvance(stats.farming, OBSTACLE_XP * xpMods.get(player, stats.farming))
        telejumpNear(farSide(player.coords, loc), radius = 1)
    }

    private suspend fun ProtectedAccess.climb(loc: BoundLocInfo) {
        delay(1)
        telejumpNear(farSide(player.coords, loc), radius = 1)
    }

    private fun ProtectedAccess.fill() {
        if (invTotal(inv, TarSwampObjs.mushroom) < BED_MUSHROOMS) {
            mes("You need $BED_MUSHROOMS mushrooms to fill the mud pit.") // Authored (not Wiki).
            return
        }
        invDel(inv, TarSwampObjs.mushroom, BED_MUSHROOMS)
        vars[TarSwampVarBits.mushroom_bed] = 1
    }

    private suspend fun ProtectedAccess.feed() {
        invDel(inv, TarSwampObjs.breadcrumbs, 1)
        delay(1)
        telejumpNear(INSIDE, radius = 2)
    }

    private suspend fun ProtectedAccess.exit() {
        delay(1)
        telejumpNear(OUTSIDE, radius = 2)
    }

    private fun ProtectedAccess.search() {
        if (invTotal(inv, TarSwampObjs.diary) > 0 || invTotal(bank, TarSwampObjs.diary) > 0) {
            mes("Doesn't look like he knows I'm here.")
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, TarSwampObjs.diary)
    }

    companion object {
        const val OBSTACLE_XP = 2.0
        const val WORK_TICKS = 3
        const val BED_MUSHROOMS = 9

        /** Authored (cache map): an open tile beside the inner (Exit) bellshroom at 3655,3751. */
        val INSIDE = CoordGrid(3656, 3749, 0)
        /** Authored (cache map): the open tile east of the entry bellshroom at 3666,3735. */
        val OUTSIDE = CoordGrid(3670, 3736, 0)

        /**
         * The tile just past [loc]'s far edge from [from], in line with [from]: across z when
         * [from] is beside the loc's x span, else across x (Authored landing rule).
         */
        fun farSide(from: CoordGrid, loc: BoundLocInfo): CoordGrid {
            val minX = loc.coords.x
            val maxX = minX + loc.adjustedWidth - 1
            val minZ = loc.coords.z
            val maxZ = minZ + loc.adjustedLength - 1
            return if (from.x in minX..maxX) {
                CoordGrid(from.x, if (from.z < minZ) maxZ + 1 else minZ - 1, loc.coords.level)
            } else {
                val z = from.z.coerceIn(minZ, maxZ)
                CoordGrid(if (from.x < minX) maxX + 1 else minX - 1, z, loc.coords.level)
            }
        }
    }
}
