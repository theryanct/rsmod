package org.rsmod.content.areas.misc.tarswamp

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.axeWoodcuttingAnim
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Tar Swamp's paths and features (OSRS Wiki "Tar Swamp", "Vines (Tar Swamp)", "Thick vines
 * (Tar Swamp)", "Tendrils (Tar Swamp)", "Decaying trunk", "Mushy Bed", "Bellshroom", "Charles
 * Charlington", "Breadcrumbs"):
 * - Thick vine(s) and tendrils: chopped with any axe, 2 Woodcutting xp; vines: cleared with a rake,
 *   2 Farming xp. Either way the player goes through to the other side. Each page's skill table
 *   gives a respawn time of 29.4 seconds (49 ticks; Module:Skill info labels `time` "Respawn
 *   time"). The thick vine(s) infobox lists the chopped versions 30647 / 30649 (with Chop, so a
 *   stump is chopped through the same way); vines and tendrils list no chopped version.
 * - Decaying trunk: climbed over, no requirements.
 * - Mud pit: 9 mushrooms (bittercaps) fill it into the single-use Mushy Bed (varbit
 *   `fossil_mushroom_bed`, in the Perm varp `fossil_perm_transmit`).
 * - Bellshroom: Investigate gives "Maybe it's hungry..."; breadcrumbs are its payment to enter the
 *   small western area; the inner bellshroom's Exit takes the player back to the entry point.
 * - Charles Charlington: Search gives the Archaeologist's diary if the player doesn't own one, else
 *   "Doesn't look like he knows I'm here."
 *
 * Chop/Clear only take the loc away (vines, tendrils) or swap it for its stump (thick vine(s)) for
 * the respawn time; there is no forced crossing: no source gives a landing (Shortest Path's
 * transports.tsv has no Tar Swamp obstacle rows, and the cache's straight-across tiles are not
 * walkable at most placements), so the player walks through on their own. Known gap, tagged: both
 * stumps are `blockwalk=yes` in the cache (30647 2x1, 30649 3x3), so a chopped thick vine(s)
 * still blocks its tiles and the chop opens no sourced path; the op is kept for its xp and stump.
 *
 * Decaying trunk Climb (UNSOURCED, awaiting a decision): the cache gives a plain blockwalk loc
 * (31842, 1x2, shape 10, one placement at 3682,3716 rotation 3; no multiloc, no dest) and there is
 * no Wiki page or Shortest Path row, so its landing (the tile past the far edge, refused when
 * blocked) is Authored.
 *
 * Unsourced, tagged: the bellshroom area's [INSIDE] and the entry point [OUTSIDE] (Authored,
 * read off the cache map); the 3-tick chop/rake (Authored); cleared vines and
 * chopped tendrils are taken away for the respawn time (Authored reading: no cleared model is
 * listed, and the cache's inactive variants share the uncut models); a stump's Chop gives the same
 * xp as the vine (Authored: the Wiki gives no stump xp); one
 * breadcrumb per entry (Authored: the Wiki says "payment" with no amount); the missing-tool and
 * mud pit lines (Authored (not Wiki)).
 */
class TarSwamp
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val xpMods: XpModifiers,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(TarSwampLocs.thick_vine) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.thick_vines) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.tendrils) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.thick_vine_stump) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.thick_vines_stump) { chop(it.loc) }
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
        cut(loc)
    }

    private fun stumpOf(id: Int) =
        when (id) {
            TarSwampLocs.thick_vine.id -> TarSwampLocs.thick_vine_stump
            TarSwampLocs.thick_vines.id -> TarSwampLocs.thick_vines_stump
            else -> null
        }

    /**
     * [farSide] of [crossed] from [from], or `null` (no crossing at all) when that tile is not
     * walkable on the collision map: never a "nearest open tile" stand-in (Authored guard).
     */
    private fun landing(from: CoordGrid, crossed: BoundLocInfo): CoordGrid? {
        val dest = farSide(from, crossed)
        val open =
            collision.isZoneAllocated(dest.x, dest.z, dest.level) &&
                collision[dest.x, dest.z, dest.level] and BLOCKING == 0
        return if (open) dest else null
    }

    /**
     * Thick vine(s) turn into their chopped stumps, tendrils and vines are taken away, each for the
     * Wiki's respawn time.
     */
    private fun cut(loc: BoundLocInfo) {
        if (loc.id == TarSwampLocs.thick_vine_stump.id || loc.id == TarSwampLocs.thick_vines_stump.id) return
        if (locRepo.findExact(loc.coords, locTypes[loc]) == null) return
        val stump = stumpOf(loc.id)
        if (stump == null) {
            locRepo.del(loc, RESPAWN_TICKS)
        } else {
            locRepo.change(loc, stump, RESPAWN_TICKS)
        }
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
        cut(loc)
    }

    private suspend fun ProtectedAccess.climb(loc: BoundLocInfo) {
        val landing = landing(player.coords, loc) ?: return
        delay(1)
        telejump(landing)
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
        /** Wiki skill tables: 29.4 seconds respawn for the vines, thick vines and tendrils. */
        const val RESPAWN_TICKS = 49
        const val BED_MUSHROOMS = 9
        private const val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK

        /** Authored (cache map): an open tile beside the inner (Exit) bellshroom at 3655,3751. */
        val INSIDE = CoordGrid(3656, 3749, 0)
        /** Authored (cache map): the open tile east of the entry bellshroom at 3666,3735. */
        val OUTSIDE = CoordGrid(3670, 3736, 0)

        /**
         * The tile just past [loc]'s far edge from [from], in line with [from]: across z when
         * [from] is beside the loc's x span, else across x. Used only by the trunk's Climb
         * (Authored landing; see the class KDoc).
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
