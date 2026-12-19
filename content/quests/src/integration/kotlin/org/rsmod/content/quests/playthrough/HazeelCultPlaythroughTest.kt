package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.hazeelcult.HazeelCult
import org.rsmod.content.quests.hazeelcult.HazeelCult.Companion.HAZEEL_CULT
import org.rsmod.map.CoordGrid

/**
 * Hazeel Cult, one step per Quick guide step, once for each side.
 *
 * Not covered: the cult's questions to Clivet, the household's chatter (Butler Jones, Henryeta,
 * Philipe, Claus, the guard), the wrong valve settings and the raft back, the mansion's ladders and
 * stairs (the runner teleports next to each target), the fight with Alomone (one hit kills him) and
 * the full-inventory branches.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HazeelCultPlaythroughTest {
    @Test
    fun GameTestState.`hazeel cult carnillean side`() =
        runPlaythrough(
            playthrough(
                HAZEEL_CULT,
                HazeelCult::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            ) {
                hazeelStart()
                // Quick guide (Carnillean side) 3: refuse Clivet; he flees down the sewer.
                talk(
                    "clivet_hazeel_cultist",
                    at = CLIVET,
                    options = listOf("Alright, I've made my decision.", "I won't help you."),
                )
                expectState(4)
                expectVarbit("hazeelcult_given_poison", 0)
                expectVarbit("hazeelcult_clivet_location", 1)
                // 4: set the valves (only the first turns left) and ride the raft to the hideout.
                valvesAndRaft()
                // 5: Alomone attacks; kill him and take the armour from his chest.
                talk("alomone_hazeel_cultist", at = ALOMONE)
                expectVarbit("hazeelcult_alomone_vis", 1)
                kill("alomone_hazeel_cultist", at = ALOMONE)
                expectVarbit("hazeelcult_alomone_met", 1)
                locOp("hazeel_chest_closed", "Search", near = HIDEOUT, radius = 20)
                expectState(4)
                expectVarbit("hazeelcult_found_armour", 1)
                expectCarrying("carnillean_armour")
                // 6: the armour back to Ceril (5 coins; nobody believes Jones is a cultist).
                talk("sir_ceril_carnillean", at = CERIL)
                expectState(7)
                expectNotCarrying("carnillean_armour")
                expectCarrying("coins", 5)
                // 7: the poison and amulet in the cupboard upstairs unmask Jones.
                val cupboard = CoordGrid(2570, 3270, 1)
                locOp("hazeelcbshut", "Open", near = cupboard, radius = 10)
                // Closed-chat sweep: the accusation replays on each re-search, and the open cupboard
                // shuts again after 200 ticks; a player re-opens it (resumeOp) and searches again.
                locOp("hazeelcbopen|hazeelcbshut", "Search", near = cupboard, radius = 10, resumeOp = "Open")
                expectComplete()
                expectVarbit("hazeelcult_jones_location", 1)
                expectCarrying("coins", 2005)
            }
        )

    /** The armour lost on the way back: Alomone's chest has another, one at a time, and Ceril takes it. */
    @Test
    fun GameTestState.`hazeel cult lost armour is in the chest again`() =
        runPlaythrough(
            playthrough(HAZEEL_CULT, HazeelCult::class) {
                hazeelStart()
                talk(
                    "clivet_hazeel_cultist",
                    at = CLIVET,
                    options = listOf("Alright, I've made my decision.", "I won't help you."),
                )
                expectState(4)
                setVarbit("hazeelcult_alomone_met", 1)
                setVarbit("hazeelcult_found_armour", 1)
                locOp("hazeel_chest_closed", "Search", near = HIDEOUT, radius = 20)
                expectCarrying("carnillean_armour", 1)
                locOp("hazeel_chest_closed", "Search", near = HIDEOUT, radius = 20)
                expectCarrying("carnillean_armour", 1)
                talk("sir_ceril_carnillean", at = CERIL)
                expectState(7)
                expectNotCarrying("carnillean_armour")
                // Handed in: the chest stays empty.
                locOp("hazeel_chest_closed", "Search", near = HIDEOUT, radius = 20)
                expectNotCarrying("carnillean_armour")
            }
        )

    @Test
    fun GameTestState.`hazeel cult hazeel side`() =
        runPlaythrough(
            playthrough(HAZEEL_CULT, HazeelCult::class) {
                hazeelStart()
                // Quick guide (Hazeel side) 3: join Clivet; he gives you the poison.
                talk(
                    "clivet_hazeel_cultist",
                    at = CLIVET,
                    options =
                        listOf(
                            "Alright, I've made my decision.",
                            "I'll help you.",
                            "Alright, how do I do it?",
                        ),
                )
                expectState(4)
                expectVarbit("hazeelcult_given_poison", 1)
                expectCarrying("poison")
                // 4: the poison into the soup on the Carnilleans' kitchen range.
                useOnLoc("poison", "carnilleanrange", near = KITCHEN, options = listOf("Yes."))
                expectState(5)
                expectNotCarrying("poison")
                // 5: back to Clivet for his amulet (the valve pattern).
                talk("clivet_hazeel_cultist", at = CLIVET)
                expectState(5)
                expectCarrying("mark_of_hazeel")
                // 6: set the valves and ride the raft to the hideout; Alomone wants the scroll.
                valvesAndRaft()
                talk("alomone_hazeel_cultist", at = ALOMONE)
                expectState(6)
                // 7: the chest key at the bottom of the kitchen crate.
                locOp("carnilleancrate", "Search", near = KITCHEN)
                expectCarrying("carnilleanchestkey")
                // 8: upstairs, knock at the wall and push through; the scroll in the chest.
                val hiddenRoom = CoordGrid(2570, 3268, 1)
                locOp(
                    "carnilleanbookcase_knock",
                    "Knock-at",
                    near = hiddenRoom,
                    options = listOf("Yes."),
                    radius = 10,
                )
                // The chest is on the top floor (real map 2571,3269 L2).
                locOp("carnilleanshutchest_normal", "Search", near = CoordGrid(2571, 3269, 2), radius = 3)
                expectState(7)
                expectCarrying("hazeel_scroll")
                expectNotCarrying("carnilleanchestkey")
                // 9: the scroll to Alomone: Hazeel rises.
                talk("alomone_hazeel_cultist", at = ALOMONE)
                expectComplete()
                expectNotCarrying("hazeel_scroll")
                expectCarrying("coins", 2000)
            }
        )

    /** Quick guide 1-2: Ceril's plea, then the cave down to the sewer. */
    private fun PlaythroughBuilder.hazeelStart() {
        talk("sir_ceril_carnillean", at = CERIL, options = listOf("What's wrong?", "Yes."))
        expectState(2)
        locOp("hazeelcultcave", "Enter", near = CAVE_OUTSIDE)
    }

    /** Valve 1 to the left (the rest stay right), then the raft to the hideout. */
    private fun PlaythroughBuilder.valvesAndRaft() {
        locOp(
            "sewervalve1",
            "Turn",
            near = CAVE_OUTSIDE,
            options = listOf("Turn it to the left."),
            radius = 24,
        )
        locOp("hazeelsewerraft", "Board", near = SEWER_ENTRANCE, radius = 12)
    }

    private companion object {
        val CERIL = coords("0_40_51_6_6") // 2566,3270
        val CLIVET = coords("0_40_151_6_19") // 2566,9683
        val ALOMONE = coords("0_40_151_48_7") // 2608,9671
        val KITCHEN = coords("0_39_151_46_33") // 2542,9697: Claus' spawn
        val CAVE_OUTSIDE = CoordGrid(2585, 3235, 0)
        val SEWER_ENTRANCE = CoordGrid(2569, 9681, 0)
        val HIDEOUT = CoordGrid(2606, 9691, 0)
    }
}
