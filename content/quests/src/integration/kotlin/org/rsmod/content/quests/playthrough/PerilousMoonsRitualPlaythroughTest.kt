package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.perilousmoon.PerilousMoons
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons' ritual items (23 -> 28), strict (every live script), on the real map: the camps' supply crates, a
 * grubby sapling and the pestle, the stream's fishing spot and the knife, the lizard trap and bush and the knife, each
 * through its real op; then Eyatlalli takes the three in the Transcript's order. A chat closed part-way keeps what was
 * placed and the next talk goes on from there, also after a relog; at the camps' task (10-11), before a cavern's camp
 * is built, its gathering refuses. The stage before 23 is set by hand (its chapters come later); the camps' varbits
 * too (their building is the camps' chapter). Moving between the caverns is a teleport (the entrances are the
 * caverns' chapter).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PerilousMoonsRitualPlaythroughTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    @Test
    fun GameTestState.`perilous moons the ritual items gathered and handed to eyatlalli`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                atTheRitual()
                gatherRitualItems()
                standAt(EYATLALLI.translate(0, -2), teleport = true)
                talk(EYATLALLI_VIS, at = EYATLALLI, options = RITUAL_MENU)
                expectState(PerilousMoons.TO_MOONS)
                for (obj in RITUAL) expectNotCarrying(obj)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons a ritual chat closed after the scales goes on from the tail, also after a relog`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                atTheRitual()
                gatherRitualItems()
                standAt(EYATLALLI.translate(0, -2), teleport = true)
                // "I have the items.", "Good. Arrange them...", the sun line, its box, then the tail line (scales placed).
                talkAndClose(EYATLALLI_VIS, closeAfter = 5, at = EYATLALLI)
                expectState(PerilousMoons.SCALES_PLACED)
                // Placed at the mark; the scales leave the inventory when a talk with her ends (the next one here).
                expectCarrying("pmoon_fish_scales")
                expectCarrying("pmoon_lizard_tail")
                expectCarrying("moonlight_grub_paste")
                relogHere()
                expectState(PerilousMoons.SCALES_PLACED)
                talk(EYATLALLI_VIS, at = EYATLALLI, options = RITUAL_MENU)
                expectState(PerilousMoons.TO_MOONS)
                for (obj in RITUAL) expectNotCarrying(obj)
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons eyatlalli asks again for an item that was lost`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                atTheRitual()
                gatherRitualItems()
                standAt(EYATLALLI.translate(0, -2), teleport = true)
                talkAndClose(EYATLALLI_VIS, closeAfter = 5, at = EYATLALLI)
                expectState(PerilousMoons.SCALES_PLACED)
                server("the lizard tail is lost") { player ->
                    for (i in player.inv.indices) if (player.inv[i]?.id == PlaythroughNames.obj("pmoon_lizard_tail")) player.inv[i] = null
                }
                // "after placing the scales", its lost branch: a line and the end.
                talk(EYATLALLI_VIS, at = EYATLALLI)
                expectState(PerilousMoons.SCALES_PLACED)
                expectCarrying("moonlight_grub_paste")
                // The scales placed before the close are gone once this talk ends.
                expectNotCarrying("pmoon_fish_scales")
            }
        )
    }

    @Test
    fun GameTestState.`perilous moons gathering refuses at the camps' task before the cavern's camp is built`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(PERILOUS_MOONS, PerilousMoons::class, TempSpawnsScript::class) {
                // Only at 10-11 (the camps' task): every later stage has its camps.
                forceState(PerilousMoons.CAMPS)
                standAt(STREAM_SAPLING.translate(-1, 0), teleport = true)
                locOp("pmoon_grub_sapling", "Collect-from", near = STREAM_SAPLING, expectDialogue = true)
                expectNotCarrying("moonlight_grub")
                standAt(EARTH_ROCK.translate(-1, 0), teleport = true)
                give("rope")
                locOp("pmoon_lizard_rock", "Trap", near = EARTH_ROCK, expectDialogue = true)
                expectVarbit("pmoon_lizard_trap_set_1", 0)
                expectState(PerilousMoons.CAMPS)
            }
        )
    }

    private fun PlaythroughBuilder.atTheRitual() {
        forceState(PerilousMoons.RITUAL_ITEMS)
        setVarbit("pmoon_camp_2", 1)
        setVarbit("pmoon_camp_3", 1)
        setLevel("hunter", 20)
        setLevel("fishing", 20)
    }

    /** The three items through their real ops: the Streambound camp (paste, scales), then the Earthbound (tail). */
    private fun PlaythroughBuilder.gatherRitualItems() {
        // The Streambound camp's landing (where a Moon's kill puts a player); the crate's op walks from there.
        standAt(STREAM_CAMP, teleport = true)
        locOp("pmoon_supply_crate", "Take-from", near = STREAM_CRATE, options = listOf("Take herblore supplies."), expectDialogue = true)
        expectCarrying("pestle_and_mortar")
        locOp("pmoon_supply_crate", "Take-from", near = STREAM_CRATE, options = listOf("Take fishing supplies."), expectDialogue = true)
        expectCarrying("knife")
        expectCarrying("big_net")
        locOp("pmoon_supply_crate", "Take-from", near = STREAM_CRATE, options = listOf("Take hunting supplies."), expectDialogue = true)
        expectCarrying("rope")
        locOp("pmoon_grub_sapling", "Collect-from", near = STREAM_SAPLING)
        expectCarrying("moonlight_grub")
        useOnHeld("pestle_and_mortar", "moonlight_grub")
        expectCarrying("moonlight_grub_paste")
        locOp("river_fishing_spot", "Fish", near = STREAM_FISHING)
        expectCarrying("bream_fish_raw")
        useOnHeld("knife", "bream_fish_raw")
        expectCarrying("pmoon_fish_scales")
        standAt(EARTH_ROCK.translate(-1, 0), teleport = true)
        locOp("pmoon_lizard_rock", "Trap", near = EARTH_ROCK)
        expectVarbit("pmoon_lizard_trap_set_1", 1)
        locOp("pmoon_lizard_bush", "Rustle", near = EARTH_BUSH)
        pickUp("raw_lizard", near = EARTH_TRAP, radius = 1, placeIfMissing = false)
        expectVarbit("pmoon_lizard_trap_set_1", 0)
        useOnHeld("knife", "raw_lizard")
        expectCarrying("pmoon_lizard_tail")
    }

    private companion object {
        const val EYATLALLI_VIS = "pmoon_eyatlalli_vis"
        /**
         * Her menu at the ritual's end, every option read: six options, so the client shows four and "More...", and it
         * comes back at its first page after each answer; then Goodbye.
         */
        val RITUAL_MENU =
            listOf(
                "Could you remind me what your glyphs look like?",
                "What should I expect from the Blood Moon?",
                "What should I expect from the Blue Moon?",
                "What should I expect from the Eclipse Moon?",
                "More...",
                "Anything else I should know?",
                "More...",
                "Goodbye.",
            )
        val RITUAL = listOf("pmoon_fish_scales", "pmoon_lizard_tail", "moonlight_grub_paste")

        /** Quest Helper: Eyatlalli by the monolith; the quests' npcs.toml spawn. */
        val EYATLALLI = CoordGrid(1445, 9639, 1)

        /** The map's locs (Quest Helper's steps for the crate, sapling and spot; the rock, bush and trap are the cache map's). */
        val STREAM_CRATE = CoordGrid(1511, 9695, 0)
        val STREAM_CAMP = CoordGrid(1512, 9692, 0)
        val STREAM_SAPLING = CoordGrid(1517, 9690, 0)
        val STREAM_FISHING = CoordGrid(1521, 9689, 0)
        val EARTH_ROCK = CoordGrid(1377, 9682, 0)
        val EARTH_BUSH = CoordGrid(1380, 9684, 0)
        val EARTH_TRAP = CoordGrid(1378, 9681, 0)
    }
}
