package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.deserttreasure.DesertTreasure
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasureBlood
import org.rsmod.content.quests.deserttreasure.DesertTreasureIce
import org.rsmod.content.quests.deserttreasure.DesertTreasurePyramid
import org.rsmod.content.quests.deserttreasure.DesertTreasureShadow
import org.rsmod.content.quests.deserttreasure.DesertTreasureSmoke
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Desert Treasure I's ending (OSRS Wiki Quick guide "Ancient Pyramid"): the four diamonds on the
 * obelisks (-> 13), the pyramid's top ladder, Azzanadra (quest complete, the Ancient Magicks), and
 * the temple altar swapping back to the standard book. Plus the Diamond of Ice's iced cave
 * entrance: a multiloc child's op (the base's data transport must not run while it is iced).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DesertTreasurePlaythroughTest {
    @Test
    fun GameTestState.`diamonds on the obelisks, Azzanadra and the altar`() =
        runPlaythrough(
            playthrough(DESERT_TREASURE, *SCRIPTS) {
                forceState(DesertTreasure.FIND_DIAMONDS)
                setLevel("magic", 50)
                for ((loc, at) in OBELISKS) placeLoc(loc, at)
                placeLoc("desert_laddertop", TOP_LADDER)
                placeLoc("dt_zaros_altar", ALTAR)
                for ((diamond, obelisk) in DIAMONDS) {
                    give(diamond)
                    useOnLoc(diamond, obelisk.first, near = obelisk.second, expectDialogue = true)
                    expectNotCarrying(diamond)
                }
                expectState(DesertTreasurePyramid.INSIDE)
                for (column in listOf("fd_column_blood", "fd_column_fire", "fd_column_ice", "fd_column_shadow")) {
                    expectVarbit(column, 1)
                }
                // Quick guide: down the ladder on top of the pyramid.
                locOp("desert_laddertop", "Climb-down", near = TOP_LADDER)
                expectNear(FLOOR_ONE, radius = 3)
                // Quick guide: Azzanadra in the middle of the bottom floor (the floors skipped).
                talk("azzanadra", at = AZZANADRA)
                expectComplete()
                server("the Ancient Magicks") { player ->
                    check(player.vars[varbits.spellbook] == Spellbook.Ancients.varValue) {
                        "not on the ancient book after Azzanadra (${player.vars[varbits.spellbook]})"
                    }
                }
                locOp("dt_zaros_altar", "Pray-at", near = ALTAR, expectDialogue = true)
                server("the altar's swap back") { player ->
                    check(player.vars[varbits.spellbook] == Spellbook.Standard.varValue) {
                        "the altar did not swap back to standard (${player.vars[varbits.spellbook]})"
                    }
                }
            }
        )

    /** Before the diamonds are placed the pyramid's top is a dead end. */
    @Test
    fun GameTestState.`the pyramid stays shut until the diamonds are placed`() =
        runPlaythrough(
            playthrough(DESERT_TREASURE, *SCRIPTS) {
                forceState(DesertTreasure.FIND_DIAMONDS)
                placeLoc("desert_laddertop", TOP_LADDER)
                locOp("desert_laddertop", "Climb-down", near = TOP_LADDER, expectDialogue = true)
                expectNear(TOP_LADDER, radius = 3)
            }
        )

    /** The iced cave entrance (multiloc child) refuses entry; the base's transport must not run. */
    @Test
    fun GameTestState.`the iced cave entrance stays shut`() =
        runPlaythrough(
            playthrough(DESERT_TREASURE, *SCRIPTS) {
                forceState(DesertTreasure.FIND_DIAMONDS)
                setVarbit("fd_icewarrior_subquest", DesertTreasureIce.DEAL)
                placeLoc("trollrescue_troll_cave_entrance", CAVE)
                locOp("trollrescue_troll_cave_entrance", "Enter", near = CAVE, expectDialogue = true)
                expectNear(CAVE, radius = 4)
            }
        )

    private companion object {
        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                DesertTreasure::class,
                DesertTreasureSmoke::class,
                DesertTreasureShadow::class,
                DesertTreasureBlood::class,
                DesertTreasureIce::class,
                DesertTreasurePyramid::class,
            )

        /** Map: the obelisks around the Jaldraocht Pyramid (QH: blood NW, smoke NE, ice SE, shadow SW). */
        val OBELISKS =
            listOf(
                "desert_treasure_oblix1" to CoordGrid(3220, 2909, 0),
                "desert_treasure_oblix2" to CoordGrid(3244, 2909, 0),
                "desert_treasure_oblix3" to CoordGrid(3244, 2885, 0),
                "desert_treasure_oblix4" to CoordGrid(3220, 2885, 0),
            )
        val DIAMONDS =
            listOf("fd_blood_diamond", "fd_diamond_fire", "fd_icediamond", "fd_dark_diamond").zip(OBELISKS)

        /** Map: the top ladder (3233,2897) and its data row's landing (2913,4954,3). */
        val TOP_LADDER = CoordGrid(3233, 2897, 0)
        val FLOOR_ONE = CoordGrid(2913, 4954, 3)
        /** Spawn 0_50_145_32_37; the altar (map 3232,9311). */
        val AZZANADRA = CoordGrid(3232, 9317, 0)
        val ALTAR = CoordGrid(3232, 9311, 0)
        /** The ice cave entrance (loc_transports 6440 rows at 2867,3718-3720). */
        val CAVE = CoordGrid(2866, 3719, 0)
    }
}
