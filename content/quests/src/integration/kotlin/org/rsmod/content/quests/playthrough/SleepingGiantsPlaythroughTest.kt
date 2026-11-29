package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.sleepinggiants.SleepingGiants
import org.rsmod.content.quests.sleepinggiants.SleepingGiants.Companion.SLEEPING_GIANTS

/**
 * Sleeping Giants, one step per OSRS Wiki Quick guide step, from Kovac's "Strike" to the preform
 * in hand (the refinement explained). Kovac's spawns are the multinpcs `npcs.toml` places outside
 * and inside the foundry; the foundry's locs are searched around Kovac's inside spawn.
 *
 * Not driven: the refinement itself. The lava pool and the waterfall heat or cool until the player
 * stops them (each Heat/Cool op loops to 0 or 1000), and the grindstone wants 343-656, so it needs
 * an op cut short after N ticks, which the runner can't do yet.
 */
@Execution(ExecutionMode.SAME_THREAD)
class SleepingGiantsPlaythroughTest {
    @Test
    fun GameTestState.`sleeping giants playthrough`() =
        runPlaythrough(
            playthrough(SLEEPING_GIANTS, SleepingGiants::class) {
                // Requirement: 15 Smithing.
                setLevel("smithing", 15)
                // Strike the hill giant on the Giants' Plateau: it's Kovac. He leads you inside.
                npcOp(
                    "giants_foundry_kovac_multi_outside",
                    "Strike",
                    at = KOVAC_OUTSIDE,
                    options = listOf("Yes."),
                )
                expectState(10)
                // Repair the three tools: 3 oak logs, wool, 10 nails, a hammer and a chisel.
                give("oak_logs", 3)
                give("wool")
                give("nails", 10)
                give("hammer")
                give("chisel")
                locOp(
                    "giants_foundry_trip_hammer",
                    "Use",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                    options = listOf("Yes."),
                    expectDialogue = true,
                )
                expectCarrying("oak_logs", 2)
                expectCarrying("nails", 5)
                locOp(
                    "giants_foundry_grindstone",
                    "Use",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                    options = listOf("Yes."),
                    expectDialogue = true,
                )
                locOp(
                    "giants_foundry_polishing_wheel",
                    "Use",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                    options = listOf("Yes."),
                    expectDialogue = true,
                )
                expectNotCarrying("oak_logs")
                expectNotCarrying("wool")
                expectNotCarrying("nails")
                expectCarrying("hammer")
                expectCarrying("chisel")
                expectVarbit("sleeping_giants_repair_hammer", 1)
                expectVarbit("sleeping_giants_repair_grind", 1)
                expectVarbit("sleeping_giants_repair_polish", 1)
                // Speak to Kovac twice.
                talk("giants_foundry_kovac_multi", at = KOVAC_INSIDE)
                expectState(20)
                // Interruption: close Kovac's sword briefing early. Nothing is lost; the re-talk
                // gives the briefing in full (the crate below only opens after it).
                talkAndClose("giants_foundry_kovac_multi", closeAfter = 2)
                expectState(20)
                expectVarbit("sleeping_giants_tutorial", 0)
                talk("giants_foundry_kovac_multi")
                expectState(20)
                expectVarbit("sleeping_giants_tutorial", 1)
                // Search the crate for the metal.
                locOp(
                    "giants_foundry_supply_box",
                    "Search",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                    options = listOf("Yes."),
                    expectDialogue = true,
                )
                expectCarrying("bronze_bar", 8)
                expectCarrying("bronze_platebody", 2)
                expectCarrying("bronze_battleaxe", 2)
                expectCarrying("iron_bar", 4)
                expectCarrying("iron_battleaxe", 2)
                expectVarbit("sleeping_giants_tutorial", 15)
                // Deposit it all in the crucible.
                locOp(
                    "giants_foundry_crucible_empty",
                    "Fill",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                )
                expectNotCarrying("bronze_bar")
                expectNotCarrying("bronze_platebody")
                expectNotCarrying("bronze_battleaxe")
                expectNotCarrying("iron_bar")
                expectNotCarrying("iron_battleaxe")
                expectVarbit("giants_foundry_crucible_state", 2)
                // Make-A-Sword: Kovac explains the moulds; set them at the jig; he checks them.
                talk("giants_foundry_kovac_multi")
                expectVarbit("sleeping_giants_tutorial", 16)
                locOp(
                    "giants_foundry_jig_empty",
                    "Setup",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                    options =
                        listOf(
                            "Medusa Ricasso (Broad 8, Flat 8)",
                            "Medusa Blade (Broad 8, Flat 6)",
                            "Medusa's Head (Broad 4, Flat 0)",
                        ),
                    expectDialogue = true,
                )
                expectVarbit("sleeping_giants_tutorial", 17)
                talk("giants_foundry_kovac_multi")
                expectVarbit("sleeping_giants_tutorial", 18)
                // Pour the metal, then a bucket from the pile, filled at the waterfall, cools it.
                locOp(
                    "giants_foundry_crucible_full",
                    "Pour",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                )
                locOp(
                    "my2arm_throne_room_buckets",
                    "Take-from",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                )
                expectVarbit("sleeping_giants_tutorial", 19)
                expectCarrying("bucket_empty")
                useOnLoc(
                    "bucket_empty",
                    "giants_foundry_waterfall",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                )
                expectCarrying("bucket_water")
                useOnLoc(
                    "bucket_water",
                    "giants_foundry_jig_mould_filled",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                )
                expectNotCarrying("bucket_water")
                expectCarrying("bucket_empty")
                expectVarbit("sleeping_giants_tutorial", 20)
                // Hands free (nothing is worn here): pick up the preform; Kovac explains the rest.
                locOp(
                    "giants_foundry_jig_mould_cooled",
                    "Pick-up",
                    near = KOVAC_INSIDE,
                    radius = FOUNDRY,
                )
                expectVarbit("sleeping_giants_tutorial", 21)
                talk("giants_foundry_kovac_multi")
                expectVarbit("sleeping_giants_tutorial", 22)
                expectState(20)
            }
        )

    /** Declining Kovac's start prompt leaves the quest unstarted (and the player outside). */
    @Test
    fun GameTestState.`sleeping giants declined start`() =
        runPlaythrough(
            playthrough(SLEEPING_GIANTS, SleepingGiants::class) {
                setLevel("smithing", 15)
                npcOp(
                    "giants_foundry_kovac_multi_outside",
                    "Strike",
                    at = KOVAC_OUTSIDE,
                    options = listOf("No."),
                )
                expectState(0)
            }
        )

    private companion object {
        val KOVAC_OUTSIDE = coords("0_52_49_35_12")
        val KOVAC_INSIDE = coords("0_52_179_43_30")
        /** The foundry's locs all lie within this many tiles of Kovac. */
        const val FOUNDRY = 30
    }
}
