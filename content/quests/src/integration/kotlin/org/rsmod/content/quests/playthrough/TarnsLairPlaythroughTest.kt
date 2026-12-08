package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.hauntedmine.HauntedMine.Companion.HAUNTED_MINE
import org.rsmod.content.quests.tarnslair.TarnsLair
import org.rsmod.content.quests.tarnslair.TarnsLair.Companion.TARNS_LAIR
import org.rsmod.map.CoordGrid

/**
 * The Lair of Tarn Razorlor (miniquest), as the Wiki's walkthrough: in through the Haunted Mine's
 * lair door, a passageway pair, Tarn's door (Slayer 40), the mutant then the ghost, his north door
 * and the diary. Not driven: the full route through the lair (the player is put at Tarn's door,
 * as the slayer ring's teleport does); one passageway pair stands for the rest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TarnsLairPlaythroughTest {
    @Test
    fun GameTestState.`lair of tarn razorlor playthrough`() =
        runPlaythrough(
            playthrough(TARNS_LAIR, TarnsLair::class) {
                expectLoginRelocation(
                    3176..3196,
                    4611..4626,
                    TarnsLair.OUTSIDE_TARN,
                    "a logout ends Tarn's fight: back in at his door",
                    level = 0,
                )
                completeOtherQuest(HAUNTED_MINE)

                // Into the lair through the Haunted Mine's door.
                standAt(TarnsLair.MINE_EXIT, teleport = true)
                locOp("lotr_entrance_door", "Enter", near = ENTRANCE, radius = 1)
                expectNear(TarnsLair.LAIR_ARRIVAL, radius = 2)

                // A numbered passageway pair: 19a (L0) up to 19b's side (L1).
                standAt(DOOR_19A.translate(0, -1), teleport = true)
                locOp("lotr_ruins_door_19a", "Enter", near = DOOR_19A, radius = 1)
                expectNear(CoordGrid(3195, 4575, 1), radius = 2)

                // Tarn's door: the Wiki's aura below Slayer 40.
                setLevel("slayer", 39)
                standAt(TarnsLair.OUTSIDE_TARN, teleport = true)
                locOp("lotr_ruins_door_30", "Enter", near = DOOR_30, radius = 1, expectDialogue = true)
                expectNear(TarnsLair.OUTSIDE_TARN, radius = 1)
                expectState(0)

                setLevel("slayer", 40)
                locOp("lotr_ruins_door_30", "Enter", near = DOOR_30, radius = 1, expectDialogue = true)
                expectState(TarnsLair.ENTERED)
                killSpawned("lotr_tran_razorlor_mutant", near = TarnsLair.TARN_AT)
                killSpawned(
                    "lotr_tran_razorlor_ghost",
                    near = TarnsLair.TARN_AT,
                    mes = "Killing Tarn Razorlor has greatly improved your Slayer knowledge.",
                )
                expectState(TarnsLair.KILLED)

                // North to the diary.
                standAt(TRAN_DOOR.translate(0, -1), teleport = true)
                locOp("lotr_ruins_tran_door_closed", "Enter", near = TRAN_DOOR, radius = 1)
                pickUp("lotr_diary", near = TarnsLair.DIARY_AT)
                expectComplete()
                expectCarrying("lotr_diary")

                // The diary on a salve amulet: salve amulet(e).
                give("crystalshard_necklace")
                useOnHeld("lotr_diary", "crystalshard_necklace")
                expectCarrying("lotr_crystalshard_necklace_upgrade")
                expectCarrying("lotr_diary")
            }
        )

    @Test
    fun GameTestState.`odovacar banks for 100 coins`() =
        runPlaythrough(
            playthrough(TARNS_LAIR, TarnsLair::class) {
                give("coins", 150)
                standAt(TarnsLair.ODOVACAR_AT.translate(0, -1), teleport = true)
                npcOp("lotr_banker", "Bank", at = TarnsLair.ODOVACAR_AT, expectDialogue = false)
                expectCarrying("coins", 50)
                server("the bank is open") { player ->
                    assertTrue(player.ui.containsModal(interfaces.bank_main)) { "bank not open" }
                }
            }
        )

    @Test
    fun GameTestState.`a floor spike hits until searched`() =
        runPlaythrough(
            playthrough(TARNS_LAIR, TarnsLair::class) {
                var before = 0
                standAt(SPIKE.translate(-1, 0), teleport = true)
                locOp("lotr_trap_floor_spike", "Search", near = SPIKE, radius = 0)
                standAt(SPIKE, teleport = true)
                idle(3)
                server("a searched spike doesn't fire") { player -> before = player.hitpoints }
                standAt(UNSEARCHED.translate(-1, 0), teleport = true)
                idle(2)
                standAt(UNSEARCHED, teleport = true)
                idle(3)
                server("an armed spike hits 7-8") { player ->
                    assertTrue(player.hitpoints in before - 8..before - 7) { "hp ${player.hitpoints}, was $before" }
                }
            }
        )

    private companion object {
        val ENTRANCE = CoordGrid(3424, 9661, 0)
        val DOOR_19A = CoordGrid(3195, 4571, 0)
        val DOOR_30 = CoordGrid(3185, 4602, 0)
        val TRAN_DOOR = CoordGrid(3186, 4627, 0)
        val SPIKE = SPIKES[0]
        val UNSEARCHED = SPIKES[1]
    }
}

/** Two lair floor spikes (L0) from the generated map rows. */
private val SPIKES: List<CoordGrid> by lazy {
    org.rsmod.content.quests.tarnslair.LAIR_LOCS.filter { it.name == "lotr_trap_floor_spike" && it.level == 0 }
        .take(2)
        .map { CoordGrid(it.x, it.z, it.level) }
}
