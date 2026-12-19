package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.other.pets.Pets
import org.rsmod.content.other.pets.PetsObtained
import org.rsmod.content.skills.hunter.Herbiboar
import org.rsmod.map.CoordGrid

/**
 * Herbiboar (Wiki "Herbiboar"), the whole chain from the first start rock (hunting_trail_spawn_fossil1).
 * The rolls are pinned: 99 = a three-clue trail; at clue9_4, 0 = its first way on in herbiboar.tsv
 * order (state9_4 to clue9_0, beside tunnel 5); at the harvest, 2 = three herbs and 0 = the first
 * herb roll (ranarr) passes. Then a relog keeps the harvest count, and Check count shows it.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HerbiboarTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, Herbiboar::class, block = block))

    @Test
    fun GameTestState.`track, kick and harvest a herbiboar`() = run {
        setLevel("hunter", 80)
        setLevel("herblore", 99)
        var hunter = 0
        var herblore = 0
        server("xp before") {
            hunter = it.statMap.getFineXP(stats.hunter)
            herblore = it.statMap.getFineXP(stats.herblore)
        }
        pinRandom(99)
        locOp("hunting_trail_spawn_fossil1", "Inspect", near = SPAWN1, radius = 2)
        expectVarbit("hunting_trail_state9_0", 3)
        pinRandom(NO_FOSSIL)
        locOp("hunting_trail_clue10_4", "Inspect", near = CLUE10_4, radius = 1)
        expectVarbit("hunting_trail_state10_1", 3)
        pinRandom(0, NO_FOSSIL)
        locOp("hunting_trail_clue9_4", "Inspect", near = CLUE9_4, radius = 1)
        expectVarbit("hunting_trail_state9_4", 3)
        locOp("hunting_trail_clue9_0", "Inspect", near = CLUE9_0, radius = 1)
        expectVarbit("hunting_trail_ends_fossil", 5)
        expectNotCarrying("fossil_numulite")
        // Two trail rolls (50 each, not the first or last inspection) and 1,950 at Hunter 80.
        locOp("hunting_trail_end_fossil", "Attack", near = TUNNEL5, radius = 0)
        expectVarbit("fossil_herbiboar_visible", 5)
        expectVarbit("hunting_trail_state9_0", 0)
        expectVarbit("hunting_trail_ends_fossil", 0)
        server("2,050 Hunter xp") { p -> assertEquals(20500, p.statMap.getFineXP(stats.hunter) - hunter) }
        // 2 = three herbs, 0 = ranarr, 1 = no pet (1/6500 hits on 0).
        pinRandom(2, 0, 1)
        npcOp("fossil_herbiboar_visible", "Harvest", at = TUNNEL5, expectDialogue = false)
        expectCarrying("unidentified_ranarr", 3)
        expectVarbit("fossil_herbiboar_visible", 0)
        // 25 Herblore xp for each herb after the first.
        server("50 Herblore xp") { p ->
            assertEquals(500, p.statMap.getFineXP(stats.herblore) - herblore)
        }
        relog()
        locOp("hunting_trail_spawn_fossil1", "Check count", near = SPAWN1, radius = 2, expectDialogue = true)
        expectHeard("You have harvested 1 Herbiboars.")
    }

    @Test
    fun GameTestState.`trail inspection rolls drop numulites and fossils`() = run {
        setLevel("hunter", 80)
        pinRandom(99)
        locOp("hunting_trail_spawn_fossil1", "Inspect", near = SPAWN1, radius = 2)
        // 0 of 3,500: numulite (63/175), 17 of them (5-24).
        pinRandom(0, 17)
        locOp("hunting_trail_clue10_4", "Inspect", near = CLUE10_4, radius = 1)
        expectCarrying("fossil_numulite", 17)
        // 0: the way on to clue9_0; 1399 of 3,500: the last 7 (unidentified rare fossil, 7/3500).
        pinRandom(0, 1399)
        locOp("hunting_trail_clue9_4", "Inspect", near = CLUE9_4, radius = 1)
        expectCarrying("fossil_rare_unid")
        expectNotCarrying("fossil_small_unid")
    }

    @Test
    fun GameTestState.`a harvest can award Herbi`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Herbiboar::class, Pets::class) {
                setLevel("herblore", 99)
                setVarbit("fossil_herbiboar_visible", 5)
                // 0 = one herb, 0 = ranarr, 0 = Herbi (1/6500).
                pinRandom(0, 0, 0)
                npcOp("fossil_herbiboar_visible", "Harvest", at = TUNNEL5, expectDialogue = false)
                expectCarrying("unidentified_ranarr")
                idle(2)
                expectMessage("You have a funny feeling like you're being followed.")
                server("Herbi owned") { p ->
                    assertEquals(listOf("herbiboar_pet"), PetsObtained.npcs(p).map { it.internalName })
                }
            }
        )

    @Test
    fun GameTestState.`below Hunter 80 the trail does not start`() = run {
        setLevel("hunter", 79)
        locOp("hunting_trail_spawn_fossil1", "Inspect", near = SPAWN1, radius = 2)
        expectMessage("You need a Hunter level of 80 to track the herbiboar.")
        expectVarbit("hunting_trail_state9_0", 0)
    }

    @Test
    fun GameTestState.`check count and the warning toggle survive a relog`() = run {
        setVarp("herbiboar_harvest_count", 4)
        locOp("hunting_trail_spawn_fossil5", "Toggle warning", near = SPAWN5, radius = 2)
        expectMessage("You will no longer be warned if you try to track a second herbiboar")
        expectVarbit("fossil_herbiboar_already_caught_ignore_warning", 1)
        relog()
        expectVarbit("fossil_herbiboar_already_caught_ignore_warning", 1)
        locOp("hunting_trail_spawn_fossil2", "Check count", near = SPAWN2, radius = 2, expectDialogue = true)
        expectHeard("You have harvested 4 Herbiboars.")
        locOp("hunting_trail_spawn_fossil2", "Toggle warning", near = SPAWN2, radius = 2)
        expectMessage("You will now be warned if you try to track a second herbiboar")
        expectVarbit("fossil_herbiboar_already_caught_ignore_warning", 0)
    }

    private companion object {
        /** A fossil table roll past every drop (the drops fill 1,400 of 3,500). */
        const val NO_FOSSIL = 3499
        val SPAWN1 = CoordGrid(3686, 3870, 0)
        val SPAWN2 = CoordGrid(3695, 3800, 0)
        val SPAWN5 = CoordGrid(3751, 3850, 0)
        val CLUE10_4 = CoordGrid(3697, 3875, 0)
        val CLUE9_4 = CoordGrid(3728, 3893, 0)
        val CLUE9_0 = CoordGrid(3699, 3875, 0)
        val TUNNEL5 = CoordGrid(3700, 3877, 0)
    }
}
