package org.rsmod.content.skills.woodcutting.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.Constants
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.synths
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.features.invFullForGathering
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.player.tools.bestTool
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.skills.woodcutting.configs.WoodcuttingEnums
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.axeWoodcuttingAnim
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.enums.EnumTypeList
import org.rsmod.game.type.enums.find
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Jungle that the tree configs don't cover (OSRS Wiki):
 * - Kharazi Jungle tree 2887 ("Chop-down") and the Trouble Brewing jungle trees 15948/15951/15954
 *   ("Cut-Down"): plain jungle trees - level 1, 25 xp, one log then the stump. Kharazi regrows like
 *   a normal tree (60-100 ticks), Trouble Brewing in 24 ticks. Both roll on the regular-tree axe
 *   chart (the Wiki's Trouble Brewing chart is lower; Authored simplification).
 * - The dense Kharazi border (Legends' Quest): jungle trees 2889/2890 and bushes 2892/2893 need an
 *   axe AND a machete, take a fixed 7 ticks, give 0-2 logs at 100 xp each (none if the inventory is
 *   full) and then the player is moved through to the other side. Bushes turn into slashed bushes,
 *   trees are gone, both for a few seconds. Legends' Quest is not implemented, so the border is not
 *   quest-gated, and the "scrabble out" option is not done.
 * - Tai Bwo Wannai "Hack" (Light/Medium/Dense jungle, levels 10/20/35): a machete, a cycle of 16
 *   ticks at level 10 shortened by one per 10 levels (8 at 90+), a roll on the jungle's machete
 *   chart 3 ticks before the end (failures give 1 xp), four sections then the jungle is cleared:
 *   32/55/80 xp and a thatching spar. There is no Tai Bwo Wannai favour system, so no favour is
 *   given, and the cleanup events (spiders, snakes, gem rocks, tubers) are not done.
 */
class JungleCutting
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val enumTypes: EnumTypeList,
    private val locRepo: LocRepository,
    private val xpMods: XpModifiers,
    private val invisibleLvls: InvisibleLevels,
) : PluginScript() {
    override fun ScriptContext.startup() {
        for (tree in JungleData.trees) {
            val type = JungleLocs.byName.getValue(tree.loc)
            if (!isLocOpBound(type, 1)) onOpLoc1(type) { chop(it.loc, tree) }
        }
        for ((name, bush) in JungleData.dense) {
            val type = JungleLocs.byName.getValue(name)
            if (!isLocOpBound(type, 1)) onOpLoc1(type) { clearDense(it.loc, bush) }
        }
        for (jungle in JungleData.Hack.entries) {
            for ((index, stage) in jungle.stages.withIndex()) {
                val type = JungleLocs.byName.getValue(stage)
                if (!isLocOpBound(type, 4)) onOpLoc4(type) { hack(it.loc, jungle, index) }
            }
        }
    }

    // --- plain jungle trees ---

    private fun ProtectedAccess.chop(loc: BoundLocInfo, tree: JungleData.Tree) {
        val axe = Woodcutting.findAxe(player, objTypes)
        if (axe == null) {
            mes("You need an axe to chop down this tree.")
            mes("You do not have an axe which you have the woodcutting level to use.")
            return
        }
        if (invFullForGathering(objTypes, listOf(objs.logs))) {
            mes("Your inventory is too full to hold any more logs.")
            soundSynth(synths.pillory_wrong)
            return
        }
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(objTypes[axe].axeWoodcuttingAnim)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + 3
            spam("You swing your axe at the tree.")
        } else if (actionDelay == mapClock) {
            val rates = enumTypes[WoodcuttingEnums.regular_tree_axes].find(axe)
            val low = rates shr 16
            val high = rates and 0xFFFF
            if (statRandom(stats.woodcutting, low, high, invisibleLvls)) {
                spam("You get some logs.")
                statAdvance(stats.woodcutting, TREE_XP * xpMods.get(player, stats.woodcutting))
                invAddGathered(objs.logs)
                if (!player.isFeatureOn(Feature.ResourcesNeverDeplete)) {
                    val respawn =
                        if (tree.respawnHigh > tree.respawnLow) {
                            random.of(tree.respawnLow, tree.respawnHigh)
                        } else {
                            tree.respawnLow
                        }
                    locRepo.change(loc, JungleLocs.byName.getValue(tree.stump), respawn)
                    resetAnim()
                    soundSynth(synths.tree_fall_sound)
                    return
                }
            }
        }
        opLoc1(loc)
    }

    // --- dense Kharazi border ---

    private suspend fun ProtectedAccess.clearDense(loc: BoundLocInfo, dense: JungleData.Border) {
        val axe = Woodcutting.findAxe(player, objTypes)
        if (axe == null) {
            mes(NO_AXE_DENSE)
            return
        }
        if (bestMachete() == null) {
            mes("You need a machete to cut your way through this dense jungle bush.")
            return
        }
        anim(objTypes[axe].axeWoodcuttingAnim)
        delay(DENSE_TICKS)
        val logs = random.of(0, DENSE_MAX_LOGS)
        repeat(logs) {
            if (invFullForGathering(objTypes, listOf(objs.logs))) return@repeat
            invAddGathered(objs.logs)
            statAdvance(stats.woodcutting, DENSE_XP * xpMods.get(player, stats.woodcutting))
        }
        resetAnim()
        val slashed = dense.slashed
        if (slashed != null) {
            locRepo.change(loc, JungleLocs.byName.getValue(slashed), DENSE_REGROW_TICKS)
        } else {
            locRepo.del(loc, DENSE_REGROW_TICKS)
        }
        val dest = farSide(player.coords, loc)
        exactMove(player.coords, dest, 0, THROUGH_CYCLES, direction(player.coords, dest))
        delay(THROUGH_TICKS)
    }

    /** Through the border along z: from either side to the tile just past the loc's far edge. */
    private fun farSide(player: CoordGrid, loc: BoundLocInfo): CoordGrid {
        val minZ = loc.coords.z
        val maxZ = minZ + loc.adjustedLength - 1
        val x = player.x.coerceIn(loc.coords.x, loc.coords.x + loc.adjustedWidth - 1)
        val south = player.z < (minZ + maxZ + 1) / 2.0
        return CoordGrid(x, if (south) maxZ + 1 else minZ - 1, loc.coords.level)
    }

    private fun direction(from: CoordGrid, to: CoordGrid): Int =
        if (to.z > from.z) Constants.em_face_north else Constants.em_face_south

    // --- Tai Bwo Wannai jungle ---

    private fun ProtectedAccess.hack(loc: BoundLocInfo, jungle: JungleData.Hack, section: Int) {
        if (player.woodcuttingLvl < jungle.level) {
            // Authored (not Wiki).
            mes("You need a Woodcutting level of ${jungle.level} to hack this jungle.")
            return
        }
        val machete = bestMachete()
        if (machete == null) {
            // Authored (not Wiki).
            mes("You need a machete to hack your way through the jungle.")
            return
        }
        val spar = JungleObjs.byName.getValue(jungle.spar)
        if (section == jungle.stages.lastIndex && invFullForGathering(objTypes, listOf(spar))) {
            mes("Your inventory is too full to hold any more ${objTypes[spar].name.lowercase()}.")
            soundSynth(synths.pillory_wrong)
            return
        }
        val tier = JungleObjs.machetes.indexOfFirst { machete.isType(it) }
        val cycle = (CYCLE_BASE - player.woodcuttingLvl / 10).coerceAtLeast(CYCLE_MIN)
        if (actionDelay < mapClock) {
            actionDelay = mapClock + cycle - SWING_TAIL
            skillAnimDelay = mapClock
        }
        if (skillAnimDelay <= mapClock) {
            anim(JungleSeqs.hack[tier])
            skillAnimDelay = actionDelay
        }
        if (actionDelay == mapClock) {
            val (low, high) = jungle.rates[tier]
            val success = statRandom(stats.woodcutting, low, high, invisibleLvls)
            skillAnimDelay = mapClock + SWING_TAIL
            actionDelay = mapClock + cycle
            if (!success) {
                anim(JungleSeqs.hack_fail)
                statAdvance(stats.woodcutting, HACK_FAIL_XP * xpMods.get(player, stats.woodcutting))
            } else {
                anim(JungleSeqs.hack_success)
                val nextName =
                    jungle.cleared.takeIf { section == jungle.stages.lastIndex }
                        ?: jungle.stages[section + 1]
                val next = JungleLocs.byName.getValue(nextName)
                locRepo.change(loc, next, HACK_REGROW_TICKS)
                if (section == jungle.stages.lastIndex) {
                    // Authored line (not Wiki).
                    spam("You clear the jungle.")
                    statAdvance(
                        stats.woodcutting,
                        jungle.xp * xpMods.get(player, stats.woodcutting),
                    )
                    invAddGathered(spar)
                    return
                }
                val changed = locRepo.findExact(loc.coords, next) ?: return
                opLoc4(BoundLocInfo(changed, locTypes[next]))
                return
            }
        }
        opLoc4(loc)
    }

    /** Best carried machete (plain < opal < jade < red topaz). */
    private fun ProtectedAccess.bestMachete(): InvObj? =
        player.bestTool(
            objTypes,
            usable = { type -> JungleObjs.machetes.any { it.id == type.id } },
            rank = { type -> JungleObjs.machetes.indexOfFirst { it.id == type.id } },
        )

    private companion object {
        val NO_AXE_DENSE =
            listOf(
                    "You'll need an axe to get through this rough jungle.",
                    "You don't think it would be a good idea to continue without one",
                    "you've got the level to use.",
                )
                .joinToString(" ")
        const val TREE_XP = 25.0
        const val DENSE_XP = 100.0
        const val DENSE_TICKS = 7
        const val DENSE_MAX_LOGS = 2
        const val DENSE_REGROW_TICKS = 8
        const val THROUGH_CYCLES = 60
        const val THROUGH_TICKS = 2
        const val CYCLE_BASE = 17
        const val CYCLE_MIN = 8
        /** The roll comes 3 ticks before the cycle ends; the success/fail anim fills them. */
        const val SWING_TAIL = 3
        const val HACK_FAIL_XP = 1.0
        /** Authored: the Wiki gives no regrow time for hacked jungle. */
        const val HACK_REGROW_TICKS = 100
    }
}

internal object JungleData {
    class Tree(val loc: String, val stump: String, val respawnLow: Int, val respawnHigh: Int)

    class Border(val slashed: String?)

    val trees: List<Tree> =
        listOf(
            Tree("kharazi_jungle_tree_logs", "junglestump_kharazi", 60, 100),
            Tree("brew_jungle_tree_1", "brew_jungle_tree_1_stump", 24, 24),
            Tree("brew_jungle_tree_2", "brew_jungle_tree_2_stump", 24, 24),
            Tree("brew_jungle_tree_3", "brew_jungle_tree_3_stump", 24, 24),
        )

    val dense: Map<String, Border> =
        mapOf(
            "kharazi_jungle_tree1" to Border(null),
            "kharazi_jungle_tree2" to Border(null),
            "kharazi_jungle_plant1" to Border("kharazi_jungle_plant1_slashed"),
            "kharazi_jungle_plant2" to Border("kharazi_jungle_plant2_slashed"),
        )

    /** Machete charts: plain, opal, jade, red topaz (OSRS Wiki skilling success charts). */
    enum class Hack(
        val level: Int,
        val xp: Double,
        val spar: String,
        val stages: List<String>,
        val cleared: String,
        val rates: List<Pair<Int, Int>>,
    ) {
        Light(
            10,
            32.0,
            "thatching_spar_light",
            (1..4).map { "tai_bwo_jungle_vegetation_easy_$it" },
            "tai_bwo_jungle_vegetation_easy_5",
            listOf(49 to 169, 54 to 174, 70 to 190, 85 to 205),
        ),
        Medium(
            20,
            55.0,
            "thatching_spar_med",
            (1..4).map { "tai_bwo_jungle_vegetation_med_$it" },
            "tai_bwo_jungle_vegetation_med_5",
            listOf(34 to 85, 39 to 90, 54 to 105, 70 to 121),
        ),
        Dense(
            35,
            80.0,
            "thatching_spar_dense",
            (1..4).map { "tai_bwo_jungle_vegetation_hard_$it" },
            "tai_bwo_jungle_vegetation_hard_5",
            listOf(16 to 44, 21 to 49, 36 to 64, 52 to 80),
        ),
    }

    val locNames: List<String> =
        trees.flatMap { listOf(it.loc, it.stump) } +
            dense.keys +
            dense.values.mapNotNull { it.slashed } +
            Hack.entries.flatMap { it.stages + it.cleared }
}

internal object JungleLocs : LocReferences() {
    val byName: Map<String, LocType> = JungleData.locNames.distinct().associateWith { find(it) }
}

internal object JungleObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        JungleData.Hack.entries.associate { it.spar to find(it.spar) }
    val machetes: List<ObjType> =
        listOf(
            find("machette"),
            find("machette_opal"),
            find("machette_jade"),
            find("machette_redtopaz"),
        )
}

internal object JungleSeqs : SeqReferences() {
    /** Hack loops by machete tier (plain, opal, jade, red topaz). */
    val hack: List<SeqType> =
        listOf(
            find("tbw_cleanup_player_hack"),
            find("tbw_cleanup_player_hack_opal"),
            find("tbw_cleanup_player_hack_jade"),
            find("tbw_cleanup_player_hack_redtopaz"),
        )
    val hack_success = find("tbw_cleanup_player_hack_success")
    val hack_fail = find("tbw_cleanup_player_hack_fail")
}
