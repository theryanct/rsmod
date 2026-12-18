package org.rsmod.content.areas.misc.tarswamp

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.synths
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.features.invFullForGathering
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.woodcutting.scripts.BirdNestTables
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.axeWoodcuttingAnim
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.axeWoodcuttingReq
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Sulliusceps (OSRS Wiki "Sulliuscep", "Tar Swamp", Template:FossilDropLines):
 * - Six spots (`fossil_cep_multi1..6`); only the one the player's `fossil_cep` varbit picks is
 *   grown, so the location is per player and kept over a world switch (the varbit is in the Perm
 *   varp `fossil_perm_transmit`).
 * - Cut: Woodcutting 65 and an axe; 127 xp per yield; the Wiki's per-axe chart (bronze 11/55 to
 *   crystal 48/240). A yield first rolls the fossil pre-roll table in order (FossilDropLines
 *   fossil=5 numulite=12: numulite 5-16 at 45/175, small 5/350, medium 5/700, large 5/875, rare
 *   5/3500), then the Wiki's main table: 90% mushroom, 9% mort myre fungus, 1% sulliuscep cap. Each
 *   yield has a 1/16 chance to deplete it, and the next spot grows.
 * - Inject: a proboscis and a fungicide spray kill the grown sulliuscep, and the next spot grows.
 *
 * Unsourced, tagged: the order the six spots grow in (Authored: multi1 to multi6, then round;
 * the Wiki's rotation image isn't machine-readable); a fungicide spray use costing one charge
 * (Authored: the Wiki "Tar Swamp" page says "1 proboscis and 1 fungicide spray" but not how many
 * charges); the cut cycle reuses the plain tree's
 * 4-tick swing (Authored); axes the Wiki chart doesn't list use the tier of their Woodcutting
 * requirement (Authored); the Woodcutting-65 and "nothing to inject with" lines are Authored (not
 * Wiki).
 *
 * Nests: the Sulliuscep page says "Players can occasionally obtain bird nests and clue nests" with
 * no rate, so a yield uses the Woodcutting page's standard 1/256 nest roll and table
 * ([BirdNestTables]), the tree's nest line and ground time (Authored reuse). Clue nests are not
 * built anywhere yet (as for trees).
 */
class Sulliuscep
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val invisibleLvls: InvisibleLevels,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(TarSwampLocs.cep_grown) { cut(it.loc) }
        onOpLoc2(TarSwampLocs.cep_grown) { inject(it.loc) }
    }

    private fun ProtectedAccess.cut(loc: BoundLocInfo) {
        if (!isGrown(loc)) return
        if (player.woodcuttingLvl < LEVEL) {
            mes("You need a Woodcutting level of $LEVEL to chop this sulliuscep.") // Authored (not Wiki).
            return
        }
        val axe = Woodcutting.findAxe(player, objTypes)
        if (axe == null) {
            mes("You need an axe to chop down this tree.")
            mes("You do not have an axe which you have the woodcutting level to use.")
            return
        }
        if (invFullForGathering(objTypes, PRODUCTS)) {
            mes("Your inventory is too full to hold any more mushrooms.") // Authored (not Wiki).
            soundSynth(synths.pillory_wrong)
            return
        }
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + SWING_TICKS
            anim(objTypes[axe].axeWoodcuttingAnim)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + SWING_TICKS - 1
            spam("You swing your axe at the sulliuscep.") // Authored (not Wiki).
        } else if (actionDelay == mapClock) {
            val (low, high) = rates(axe)
            if (statRandom(stats.woodcutting, low, high, invisibleLvls)) {
                statAdvance(stats.woodcutting, XP * xpMods.get(player, stats.woodcutting))
                val (product, count) = rollYield()
                invAddGathered(product, count)
                if (random.of(BirdNestTables.NEST_CHANCE) == 0) {
                    objRepo.add(BirdNestTables.rollNest(random), player.coords, NEST_DURATION, player)
                    mes(NEST_MESSAGE)
                }
                if (random.of(DEPLETE_ONE_IN) == 0 && !player.isFeatureOn(Feature.ResourcesNeverDeplete)) {
                    growNext()
                    resetAnim()
                    return
                }
            }
        }
        opLoc1(loc)
    }

    private fun ProtectedAccess.inject(loc: BoundLocInfo) {
        if (!isGrown(loc)) return
        val spray = TarSwampObjs.sprays.withIndex().drop(1).firstOrNull { invTotal(inv, it.value) > 0 }
        if (invTotal(inv, TarSwampObjs.proboscis) < 1 || spray == null) {
            mes("You need a proboscis and a charged fungicide spray to inject the sulliuscep.") // Authored (not Wiki).
            return
        }
        invDel(inv, TarSwampObjs.proboscis, 1)
        invReplace(inv, spray.value, 1, TarSwampObjs.sprays[spray.index - 1])
        growNext()
    }

    /** The clicked spot is the grown one (its own `fossil_cep` value). */
    private fun ProtectedAccess.isGrown(loc: BoundLocInfo): Boolean =
        TarSwampLocs.cep_spots.indexOfFirst { it.id == loc.id } == vars[TarSwampVarBits.cep]

    private fun ProtectedAccess.growNext() {
        vars[TarSwampVarBits.cep] = (vars[TarSwampVarBits.cep] + 1) % TarSwampLocs.cep_spots.size
    }

    /** The fossil pre-roll table in order, then the main table. */
    private fun ProtectedAccess.rollYield(): Pair<ObjType, Int> {
        if (random.of(NUMULITE_IN) < NUMULITE_CHANCE) {
            return TarSwampObjs.numulite to random.of(NUMULITE_MIN, NUMULITE_MAX)
        }
        for ((fossil, outOf) in FOSSILS) {
            if (random.of(outOf) < FOSSIL_CHANCE) return fossil to 1
        }
        val main = random.of(MAIN_IN)
        return when {
            main < MUSHROOM_CHANCE -> TarSwampObjs.mushroom to 1
            main < MUSHROOM_CHANCE + FUNGUS_CHANCE -> TarSwampObjs.mort_myre_fungus to 1
            else -> TarSwampObjs.sulliuscep_cap to 1
        }
    }

    /** Wiki "Sulliuscep" cut-chance chart, by axe. */
    private fun rates(axe: InvObj): Pair<Int, Int> {
        if (axe.isType(TarSwampObjs.bronze_axe) || axe.isType(TarSwampObjs.bronze_axe_2h)) return AXE_RATES[0]
        val req = objTypes[axe].axeWoodcuttingReq
        return when {
            req >= 71 -> AXE_RATES[8]
            req >= 61 -> AXE_RATES[7]
            req >= 41 -> AXE_RATES[6]
            req >= 31 -> AXE_RATES[5]
            req >= 21 -> AXE_RATES[4]
            req >= 11 -> AXE_RATES[3]
            req >= 6 -> AXE_RATES[2]
            else -> AXE_RATES[1]
        }
    }

    companion object {
        const val LEVEL = 65
        const val XP = 127.0
        const val SWING_TICKS = 4
        const val DEPLETE_ONE_IN = 16
        /** As Woodcutting's tree nests (Authored reuse): ground time and line. */
        const val NEST_DURATION = 200
        const val NEST_MESSAGE = "A bird's nest falls out of the tree."
        const val NUMULITE_CHANCE = 45
        const val NUMULITE_IN = 175
        const val NUMULITE_MIN = 5
        const val NUMULITE_MAX = 16
        const val FOSSIL_CHANCE = 5
        const val MAIN_IN = 100
        const val MUSHROOM_CHANCE = 90
        const val FUNGUS_CHANCE = 9

        /** Bronze, iron, steel, black, mithril, adamant, rune, dragon, crystal. */
        val AXE_RATES =
            listOf(11 to 55, 17 to 85, 23 to 115, 26 to 131, 29 to 147, 35 to 177, 41 to 208, 45 to 228, 48 to 240)

        private val FOSSILS: List<Pair<ObjType, Int>> by lazy {
            listOf(
                TarSwampObjs.small_fossil to 350,
                TarSwampObjs.medium_fossil to 700,
                TarSwampObjs.large_fossil to 875,
                TarSwampObjs.rare_fossil to 3500,
            )
        }

        private val PRODUCTS: List<ObjType> by lazy { listOf(TarSwampObjs.mushroom) }
    }
}
