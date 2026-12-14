package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.deathplateau.DeathPlateau
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse.Companion.EADGARS_RUSE
import org.rsmod.map.CoordGrid

/**
 * QH wiring sweep (rsmod-backlog #1085), kind 3, group 2: a click that is wrong for the quest's
 * state used to return silently. Each case clicks before the quest has reached its state (the
 * quest not started) and expects the reply a player sees, not nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WrongStateClickGroup2Test {
    @Test
    fun GameTestState.`death plateau stone ball on the mechanism too early says nothing happens`() =
        runPlaythrough(
            playthrough(DEATH_PLATEAU, DeathPlateau::class) {
                give("death_cannonball_red")
                useOnLoc("death_cannonball_red", "death_stone_mechanism_side", near = CoordGrid(2894, 3563, 0), radius = 0)
                expectMessage(NOTHING)
                expectCarrying("death_cannonball_red")
            }
        )

    @Test
    fun GameTestState.`dream mentor inspecting cyrisus too early says nothing happens`() =
        runPlaythrough(
            playthrough(DREAM_MENTOR, DreamMentor::class) {
                npcOp("dream_cyrisus", "Inspect", at = CoordGrid(2346, 10360, 2), expectDialogue = false)
                expectMessage(NOTHING)
            }
        )

    @Test
    fun GameTestState.`dttd picking the storeroom lock too early says nothing happens`() =
        runPlaythrough(
            playthrough(DTTD, DeathToTheDorgeshuun::class) {
                locOp("dttd_ham_trapdoor_closed", "Pick-lock", near = CoordGrid(3166, 9622, 0))
                expectMessage(NOTHING)
            }
        )

    @Test
    fun GameTestState.`eadgars ruse picking a thistle too early says nothing happens`() =
        runPlaythrough(
            playthrough(EADGARS_RUSE, EadgarsRuse::class) {
                npcOp("eadgar_troll_thistle", "Pick", at = coords("0_45_57_11_28"), expectDialogue = false)
                expectMessage(NOTHING)
                expectNotCarrying("eadgar_troll_thistle")
            }
        )

    private companion object {
        const val NOTHING = "Nothing interesting happens."
    }
}
