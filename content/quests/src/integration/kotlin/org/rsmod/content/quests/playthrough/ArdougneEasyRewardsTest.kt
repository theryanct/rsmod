package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.toweroflife.CreatureCreation
import org.rsmod.content.quests.toweroflife.TowerOfLife.Companion.TOWER_OF_LIFE
import org.rsmod.map.CoordGrid

/**
 * Ardougne Easy reward (theryanct/rsmod-backlog#884), Wiki "Ardougne Diary" Easy rewards: "Drops
 * from Jubsters and Frogeels will be noted in the Creature Creation activity"; Unicows, Newtroosts
 * and Spidines are the Medium reward. The perk was built in CreatureCreation (#218); these pin it.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ArdougneEasyRewardsTest {
    private fun GameTestState.creatures(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class, CreatureCreation::class, block = block)
        )

    private fun PlaythroughBuilder.easyDone() {
        // All ten Easy task bits (real OSRS bits 0,1,2,4,5,6,7,9,11,12; ArdougneDiaryEasyTest).
        setVarp("ardounge_achievement_diary", 0x1AF7)
    }

    private fun PlaythroughBuilder.spawnAndKill(first: String, second: String, creature: String, altar: CoordGrid, toCentre: Int) {
        setOtherQuestState(TOWER_OF_LIFE, TOWER_OF_LIFE.complete)
        setLevel("attack", 99)
        setLevel("strength", 99)
        setLevel("defence", 99)
        setLevel("hitpoints", 99)
        give(first)
        give(second)
        standAt(altar.translate(toCentre, 1), teleport = true)
        locOp("tol_lifesymbol_alter", "Activate", near = altar, radius = 1, expectDialogue = true)
        expectNpc(creature, near = altar, radius = 4)
        killSpawned(creature, near = altar, radius = 4)
        idle(3)
    }

    @Test
    fun GameTestState.`with the easy diary a jubster drops noted raw jubbly`() = creatures {
        easyDone()
        spawnAndKill("100_jubbly_meat_raw", "raw_lobster", "tol_jubster", JUBSTER_ALTAR, toCentre = -1)
        pickUp("cert_100_jubbly_meat_raw", near = JUBSTER_ALTAR, radius = 6, placeIfMissing = false)
        expectCarrying("cert_100_jubbly_meat_raw")
        expectNotCarrying("100_jubbly_meat_raw")
    }

    @Test
    fun GameTestState.`without the easy diary a jubster drops unnoted raw jubbly`() = creatures {
        spawnAndKill("100_jubbly_meat_raw", "raw_lobster", "tol_jubster", JUBSTER_ALTAR, toCentre = -1)
        pickUp("100_jubbly_meat_raw", near = JUBSTER_ALTAR, radius = 6, placeIfMissing = false)
        expectCarrying("100_jubbly_meat_raw")
        expectNotCarrying("cert_100_jubbly_meat_raw")
    }

    @Test
    fun GameTestState.`with the easy diary a frogeel drops noted raw cave eels`() = creatures {
        easyDone()
        spawnAndKill("giant_frog_legs", "raw_cave_eel", "tol_frogeel", FROGEEL_ALTAR, toCentre = 1)
        pickUp("cert_raw_cave_eel", near = FROGEEL_ALTAR, radius = 6, placeIfMissing = false)
        expectCarrying("cert_raw_cave_eel")
        expectNotCarrying("raw_cave_eel")
    }

    @Test
    fun GameTestState.`without the easy diary a frogeel drops unnoted raw cave eels`() = creatures {
        spawnAndKill("giant_frog_legs", "raw_cave_eel", "tol_frogeel", FROGEEL_ALTAR, toCentre = 1)
        pickUp("raw_cave_eel", near = FROGEEL_ALTAR, radius = 6, placeIfMissing = false)
        expectCarrying("raw_cave_eel")
        expectNotCarrying("cert_raw_cave_eel")
    }

    private companion object {
        /** CreatureCreation altar coords (Wiki map pins). */
        val JUBSTER_ALTAR = CoordGrid(3066, 4380, 0)
        val FROGEEL_ALTAR = CoordGrid(3012, 4380, 0)
    }
}
