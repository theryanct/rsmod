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
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Tar Swamp's paths and features (OSRS Wiki "Tar Swamp", "Vines (Tar Swamp)", "Thick vines
 * (Tar Swamp)", "Tendrils (Tar Swamp)", "Decaying trunk", "Mushy Bed", "Bellshroom", "Charles
 * Charlington", "Breadcrumbs"):
 * - Thick vine(s) and tendrils: chopped with any axe, 2 Woodcutting xp; vines: cleared with a rake,
 *   2 Farming xp. Each page's skill table gives a respawn time of 29.4 seconds (49 ticks;
 *   Module:Skill info labels `time` "Respawn time"). The thick vine(s) infobox lists the chopped
 *   versions 30647 / 30649 (which keep Chop); vines and tendrils list no chopped version. See
 *   below for what the op does and doesn't do (no crossing; the stumps block).
 * - Mud pit: 9 mushrooms (bittercaps) fill it into the single-use Mushy Bed (varbit
 *   `fossil_mushroom_bed`, in the Perm varp `fossil_perm_transmit`).
 * - Bellshroom: Investigate gives "Maybe it's hungry..."; breadcrumbs are its payment to enter the
 *   small western area; the inner bellshroom's Exit takes the player back to the entry point.
 * - Charles Charlington: Search gives the Archaeologist's diary if the player doesn't own one, else
 *   "Doesn't look like he knows I'm here."
 *
 * Chop/Clear take the vines and tendrils away for the respawn time (their tiles open). Thick vine(s)
 * turn into their chopped stumps for the respawn time, and the chop carries the player across to
 * the other side ([CROSSINGS]). The Wiki: they "have to be chopped with an axe in order to proceed"
 * through the swamp, and the Deranged archaeologist's page: "An axe is required to chop a swamp vine
 * in order to reach him". The cache's stumps block like the vines (30647 2x1; 30649 3x3, bigger than
 * its 2x2 vine), so a chop can only let the player through by carrying him. Estimate, tagged: the
 * landing tiles (no source gives them: Shortest Path has no Tar Swamp rows), read off the cache map
 * as the nearest open tile on the far side that the bigger stump doesn't cover. Nobody can be shut
 * in: the player never stands on a vine's tiles, a stump keeps Chop (it crosses the same way), the
 * way back is the same chop from the other side, and anyone else standing where a bigger stump goes
 * up is put on his own side's landing (also an estimate). A thick vine with open tiles on one side only
 * (3668,3745) has no crossing: its chop gives the xp and the stump, and the player stays put.
 *
 * Gap, tagged: the spine mushrooms on the paths (Wiki "Tar Swamp": they "can sting the player as they
 * pass through them, dealing up to 10 damage and inflicting poison"; one stands just north of the
 * Deranged archaeologist's trunk, at 3679,3736) don't sting yet.
 *
 * Decaying trunk 31842 Climb is the Deranged archaeologist's way in and out of his lair (content/bosses
 * specs/deranged_archaeologist.toml [arena]); its landings are checked on the real map there.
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
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(TarSwampLocs.thick_vine) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.thick_vines) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.tendrils) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.thick_vine_stump) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.thick_vines_stump) { chop(it.loc) }
        onOpLoc1(TarSwampLocs.vines) { clear(it.loc) }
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
        cut(loc, player)
        // Thick vine(s) and their stumps: across to the other side (see the class KDoc).
        val landing = CROSSINGS[loc.coords]?.landingFrom(player.coords) ?: return
        telejump(landing)
    }

    private fun stumpOf(id: Int) =
        when (id) {
            TarSwampLocs.thick_vine.id -> TarSwampLocs.thick_vine_stump
            TarSwampLocs.thick_vines.id -> TarSwampLocs.thick_vines_stump
            else -> null
        }

    /**
     * Thick vine(s) turn into their chopped stumps, tendrils and vines are taken away, each for the
     * Wiki's respawn time. [by]: who cut it (a crossing carries him on).
     */
    private fun cut(loc: BoundLocInfo, by: Player) {
        if (loc.id == TarSwampLocs.thick_vine_stump.id || loc.id == TarSwampLocs.thick_vines_stump.id) return
        if (locRepo.findExact(loc.coords, locTypes[loc]) == null) return
        val stump = stumpOf(loc.id)
        if (stump == null) {
            locRepo.del(loc, RESPAWN_TICKS)
        } else {
            locRepo.change(loc, stump, RESPAWN_TICKS)
            CROSSINGS[loc.coords]?.let { freeUnderStump(loc, locTypes[stump], it, by) }
        }
    }

    /**
     * The thick vines' stump is 3x3, a tile bigger than the 2x2 vine on two sides: anyone else standing there would be
     * shut in until it goes. Each is put on his own side's landing (Authored, an estimate: no source says).
     */
    private fun freeUnderStump(loc: BoundLocInfo, stump: UnpackedLocType, crossing: Crossing, by: Player) {
        val (w, l) = if (loc.angleId and 1 == 1) stump.length to stump.width else stump.width to stump.length
        for (other in players) {
            if (other === by || other.coords.level != loc.level) continue
            val dx = other.coords.x - loc.x
            val dz = other.coords.z - loc.z
            if (dx !in 0 until w || dz !in 0 until l) continue
            val side = crossing.sideOf(other.coords) ?: continue
            PathingEntityCommon.telejump(other, collision, side.land)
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
        cut(loc, player)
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

        /** Authored (cache map): an open tile beside the inner (Exit) bellshroom at 3655,3751. */
        val INSIDE = CoordGrid(3656, 3749, 0)
        /** Authored (cache map): the open tile east of the entry bellshroom at 3666,3735. */
        val OUTSIDE = CoordGrid(3670, 3736, 0)

        private fun c(x: Int, z: Int) = CoordGrid(x, z, 0)

        private fun side(land: CoordGrid, from: Set<CoordGrid>) = Crossing.Side(from, land)

        /**
         * Every thick vine(s) placement with open tiles on two sides (TarSwampTest has them all), by its
         * map coords. Estimate (see the class KDoc): each side's open tiles touching the vine, read off the
         * cache map, and where a chop from the other side lands on it.
         */
        val CROSSINGS: Map<CoordGrid, Crossing> =
            listOf(
                // Thick vine 30646 (2x1).
                Crossing(c(3678, 3743), side(c(3677, 3743), setOf(c(3677, 3742), c(3677, 3743), c(3677, 3744), c(3678, 3742))),
                    side(c(3680, 3743), setOf(c(3680, 3743), c(3680, 3744)))),
                Crossing(c(3672, 3801), side(c(3672, 3800), setOf(c(3672, 3800))), side(c(3672, 3803), setOf(c(3671, 3803), c(3672, 3803)))),
                // Thick vines 30648 (2x2; their stump 30649 is 3x3, so some landings stand back a tile).
                Crossing(c(3669, 3746), side(c(3668, 3748), setOf(c(3668, 3748), c(3669, 3748), c(3670, 3748))),
                    side(c(3669, 3745), setOf(c(3669, 3745), c(3670, 3745), c(3671, 3745), c(3671, 3746), c(3671, 3747)))),
                Crossing(c(3671, 3760), side(c(3670, 3759), setOf(c(3670, 3759), c(3670, 3760), c(3671, 3759))),
                    side(c(3672, 3763), setOf(c(3671, 3762), c(3672, 3762)))),
                Crossing(c(3672, 3764), side(c(3672, 3763), setOf(c(3672, 3763))),
                    side(c(3674, 3767), setOf(c(3673, 3766), c(3674, 3764), c(3674, 3765), c(3674, 3766)))),
                Crossing(c(3672, 3780), side(c(3671, 3781), setOf(c(3671, 3781), c(3671, 3782), c(3672, 3782))),
                    side(c(3673, 3779), setOf(c(3673, 3779), c(3674, 3779)))),
                Crossing(c(3666, 3788), side(c(3665, 3788), setOf(c(3665, 3788))), side(c(3666, 3791), setOf(c(3668, 3789), c(3668, 3790)))),
                Crossing(c(3670, 3792), side(c(3669, 3791), setOf(c(3669, 3791), c(3669, 3792), c(3669, 3793), c(3670, 3791))),
                    side(c(3672, 3795), setOf(c(3671, 3794), c(3672, 3794)))),
            ).associateBy { it.vine }
    }
}

/**
 * One thick vine(s) at [vine] with two sides: a chop from one of [a]'s tiles lands the player on
 * [b]'s landing, and the other way round.
 */
class Crossing(val vine: CoordGrid, val a: Side, val b: Side) {
    /** [from]: the open tiles touching the vine on this side; [land]: where a chop from the other side lands. */
    class Side(val from: Set<CoordGrid>, val land: CoordGrid)

    /**
     * The side [at] is on: the one whose tiles hold it, else (beside a 3x3 stump, which reaches further than its vine)
     * the one whose tiles are nearer; null when both are as near.
     */
    fun sideOf(at: CoordGrid): Side? {
        if (at in a.from) return a
        if (at in b.from) return b
        val toA = a.from.minOf { it.chebyshevDistance(at) }
        val toB = b.from.minOf { it.chebyshevDistance(at) }
        return when {
            toA < toB -> a
            toB < toA -> b
            else -> null
        }
    }

    /** Where a chop from [at] lands: the other side's landing. */
    fun landingFrom(at: CoordGrid): CoordGrid? =
        when (sideOf(at)) {
            a -> b.land
            b -> a.land
            else -> null
        }
}
