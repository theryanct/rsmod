package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.doricsquest.DoricsQuest.Companion.DORICS_QUEST
import org.rsmod.content.quests.knightssword.KnightsSword.Companion.KNIGHTS_SWORD
import org.rsmod.content.skills.smithing.scripts.Cannonballs
import org.rsmod.content.skills.smithing.scripts.Smithing
import org.rsmod.map.CoordGrid

/**
 * Quest unlock gates in Smithing (Ryan 12-08: every quest unlock is locked until the quest is done;
 * unlock_probes.py listed these as never refused in a test). Before the quest: refused with the
 * authored line (the Wiki gives none) and nothing is made. With the quest done: the product is made.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SmithingQuestGateTest {
    @Test
    fun GameTestState.`cannonballs need dwarf cannon`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Cannonballs::class) {
                questGates(true)
                setLevel("smithing", 35)
                give("ammo_mould")
                give("steel_bar")
                setVarp("mcannon", DWARF_CANNON_COMPLETE - 1)
                useOnLoc("steel_bar", "fai_falador_furnace", near = PHASMATYS_FURNACE, radius = 1)
                expectMessage("You need to complete Dwarf Cannon to make cannonballs.")
                idle(6)
                expectNotCarrying("mcannonball")
                expectCarrying("steel_bar")

                setVarp("mcannon", DWARF_CANNON_COMPLETE)
                useOnLoc("steel_bar", "fai_falador_furnace", near = PHASMATYS_FURNACE, radius = 1)
                idle(12)
                expectCarrying("mcannonball")
            }
        )

    @Test
    fun GameTestState.`blurite needs the knight's sword`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Smithing::class) {
                questGates(true)
                setLevel("smithing", 13)
                give("hammer")
                give("blurite_bar")
                completeOtherQuest(DORICS_QUEST) // his anvils (gated separately below)
                standAt(DORIC_STAND, teleport = true)
                useOnLoc("blurite_bar", "dorics_anvil", near = DORIC_STAND, radius = 6, expectDialogue = true)
                expectHeard("You need to complete The Knight's Sword to work blurite.")
                expectCarrying("blurite_bar")

                completeOtherQuest(KNIGHTS_SWORD)
                useOnLoc("blurite_bar", "dorics_anvil", near = DORIC_STAND, radius = 6)
                idle(6)
                expectCarrying("xbows_crossbow_limbs_blurite")
            }
        )

    /** Wiki "Doric's Quest" rewards: "The ability to use Doric's anvils" (refusal line authored). */
    @Test
    fun GameTestState.`doric's anvils need doric's quest`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Smithing::class) {
                questGates(true)
                setLevel("smithing", 13)
                give("hammer")
                give("blurite_bar")
                completeOtherQuest(KNIGHTS_SWORD)
                standAt(DORIC_STAND, teleport = true)
                useOnLoc("blurite_bar", "dorics_anvil", near = DORIC_STAND, radius = 6)
                expectMessage("You need to complete Doric's Quest to use Doric's anvils.")
                idle(4)
                expectCarrying("blurite_bar")

                completeOtherQuest(DORICS_QUEST)
                useOnLoc("blurite_bar", "dorics_anvil", near = DORIC_STAND, radius = 6)
                idle(6)
                expectCarrying("xbows_crossbow_limbs_blurite")
            }
        )

    private companion object {
        /** Cannonballs.DWARF_CANNON_COMPLETE (mcannon). */
        const val DWARF_CANNON_COMPLETE = 11
        val PHASMATYS_FURNACE = CoordGrid(3688, 3478, 0)
        val DORIC_STAND = CoordGrid(2951, 3451, 0)
    }
}
