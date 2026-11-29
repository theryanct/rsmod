package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.daddyshome.DaddysHome
import org.rsmod.content.quests.daddyshome.DaddysHome.Companion.DADDYS_HOME

/**
 * Daddy's Home, one step per OSRS Wiki Quick guide step. Marlo is the `con_contractor_varrock`
 * multinpc base (the quest talks through its `_1op` / `_2op` children); the furniture is named by
 * its base multilocs, whose visible children carry Demolish / Remove / Build.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DaddysHomePlaythroughTest {
    @Test
    fun GameTestState.`daddys home playthrough`() =
        runPlaythrough(
            playthrough(DADDYS_HOME, DaddysHome::class) {
                toBuilding()
                furnitureBuilt()
                // Quick guide 7: Marlo's reward.
                talk("con_contractor_varrock", options = listOf("Yeah, what have you got for me?"))
                expectComplete()
                expectCarrying("daddyshome_reward")
                expectCarrying("coins", 1_000)
            }
        )

    /*
     * BUG (reward): Marlo's crate (OSRS Wiki "Marlo's crate") holds 25 planks, 5 steel bars, 10
     * oak planks and 8 bolts of cloth *noted*, plus 50 mithril nails and the tablets. openCrate
     * (DaddysHome.kt:254, DhObjs.crateContents :390) adds them unnoted with invAddOrDrop: the
     * 25 planks fill the inventory and the rest (nails, bars, oak planks, cloth, tablets) is
     * dropped on the floor. Fix: give the cert_ (noted) objs for the planks, bars, oak planks and
     * cloth.
     */
    @Disabled("BUG: Daddy's Home Marlo's crate gives unnoted materials and drops most of them")
    @Test
    fun GameTestState.`daddys home open marlos crate`() =
        runPlaythrough(
            playthrough(DADDYS_HOME, DaddysHome::class) {
                toBuilding()
                furnitureBuilt()
                talk("con_contractor_varrock", options = listOf("Yeah, what have you got for me?"))
                heldOp("daddyshome_reward", "Open")
                expectNotCarrying("daddyshome_reward")
                expectCarrying("cert_woodplank", 25)
                expectCarrying("nails_mithril", 50)
                expectCarrying("cert_steel_bar", 5)
                expectCarrying("cert_plank_oak", 10)
                expectCarrying("cert_cloth", 8)
            }
        )

    /** Interruption: closing at Marlo's reward box grants nothing; talking again pays once. */
    @Test
    fun GameTestState.`daddys home close the reward then talk again`() =
        runPlaythrough(
            playthrough(DADDYS_HOME, DaddysHome::class) {
                toBuilding()
                furnitureBuilt()
                talk(
                    "con_contractor_varrock",
                    options = listOf("Yeah, what have you got for me?"),
                    interrupt = Interrupt.AtBox,
                )
                talk("con_contractor_varrock", options = listOf("Yeah, what have you got for me?"))
                expectComplete()
                expectCarrying("daddyshome_reward")
                expectCarrying("coins", 1_000)
            }
        )

    /*
     * BUG (transcript runner, `action other`): in Yarlo's "Talking to Old Man Yarlo again" menu,
     * "I need some tools." -> "Yes please." ends in `action other`, which QuestDialogueRunner
     * resolves to the innermost menu (QuestDialogue.kt:276, Flow.Repeat re-shows [Yes please.,
     * No thanks.]), and "No thanks." does the same. The player never gets back to Yarlo's own menu
     * and can only close the chat; each "Yes please." also hands out the same tool again
     * (DaddysHome.yarloHelp computes `missing` once, DaddysHome.kt:186). OSRS: back to Yarlo's
     * options. Fix: `other` under a nested menu should return to the enclosing (outer) menu.
     */
    @Disabled("BUG: Daddy's Home Yarlo's tools menu loops on [Yes please., No thanks.]")
    @Test
    fun GameTestState.`daddys home ask yarlo for tools`() =
        runPlaythrough(
            playthrough(DADDYS_HOME, DaddysHome::class) {
                toBuilding(withTools = false)
                talk(
                    "daddyshome_daddy",
                    options = listOf("I need some tools.", "Yes please.", "I'll get on with it."),
                )
                expectCarrying("hammer")
            }
        )

    /** Quick guide 1-4: Marlo, Yarlo, the seven old pieces out, Yarlo's Construction talk. */
    private fun PlaythroughBuilder.toBuilding(withTools: Boolean = true) {
        talk(
            "con_contractor_varrock",
            at = MARLO,
            options =
                listOf(
                    "What kind of favour do you want me to do?",
                    "Tell me more about the job.",
                    "Tell me where he lives, and I'll do the job.",
                ),
        )
        expectState(DaddysHome.STARTED)
        talk("daddyshome_daddy", at = YARLO)
        expectState(DaddysHome.MET)
        for (piece in OLD_FURNITURE) {
            locOp(piece, "Demolish|Remove", near = YARLO, radius = HOUSE_RADIUS)
        }
        expectState(DaddysHome.MET)
        talk("daddyshome_daddy", options = listOf("Listen to Yarlo."))
        expectState(DaddysHome.BUILDING)
        if (withTools) {
            give("hammer")
            give("poh_saw")
        }
    }

    /** Quick guide 5-6: the waxwood bed's planks from the sawmill, then build all seven. */
    private fun PlaythroughBuilder.furnitureBuilt() {
        // Two stools (1 plank each), a chair (2), two tables (3 each): 10 planks, 14 nails.
        give("woodplank", 10)
        give("nails", 14)
        // The carpet (3) and the bed (2).
        give("cloth", 5)
        locOp("daddyshome_crates", "Search", near = YARLO, radius = HOUSE_RADIUS)
        expectCarrying("daddyshome_waxwood_logs", 3)
        talk("poh_sawmill_opp", at = SAWMILL)
        expectNotCarrying("daddyshome_waxwood_logs")
        expectCarrying("daddyshome_waxwood_plank", 3)
        for (piece in NEW_FURNITURE) locOp(piece, "Build", near = YARLO, radius = HOUSE_RADIUS)
        expectNotCarrying("woodplank")
        expectNotCarrying("nails")
        expectNotCarrying("cloth")
        expectNotCarrying("daddyshome_waxwood_plank")
        expectCarrying("hammer")
        expectCarrying("poh_saw")
        talk("daddyshome_daddy")
        expectState(DaddysHome.BUILT)
    }

    private companion object {
        val MARLO = coords("0_50_54_40_18")
        val YARLO = coords("0_50_53_39_3")
        /** The Lumber Yard's sawmill operator. */
        val SAWMILL = coords("0_51_54_38_36")
        const val HOUSE_RADIUS = 12

        val OLD_FURNITURE =
            listOf(
                "daddyshome_stool_1",
                "daddyshome_stool_2",
                "daddyshome_chair",
                "daddyshome_table_1",
                "daddyshome_table_2",
                "daddyshome_bed",
                "daddyshome_carpet_middle",
            )
        val NEW_FURNITURE = OLD_FURNITURE
    }
}
