package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.sleepinggiants.SleepingGiants
import org.rsmod.content.quests.sleepinggiants.SleepingGiants.Companion.SLEEPING_GIANTS
import org.rsmod.content.quests.sleepinggiants.SgVarBits

/**
 * Sleeping Giants, one step per OSRS Wiki Quick guide step, from Kovac's "Strike" to the sword
 * handed in (DoD full runner: state 0 to complete). Kovac's spawns are the multinpcs `npcs.toml` places outside
 * and inside the foundry; the foundry's locs are searched around Kovac's inside spawn.
 *
 * Refinement: the lava pool, the waterfall and the tools each loop until a walk click stops them
 * (locOpFor). The tutorial sword (difficulty 16) wants the heat >= 676 at the trip hammer, 343-656
 * at the grindstone and 10-323 at the polishing wheel; a hit's heat is checked right after it, so
 * each hold stops one hit inside the band. Hammer 17 hits, grind 33, polish 34 (see ROUNDS).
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
                // Quick guide: refine the preform. Hammer hot (two dunks), grind in the middle
                // band (three rounds, cooled between), polish cold (three rounds, warmed between).
                for (round in 1..2) {
                    // Round 1 also pins the loops' timing: the lava heats every tick, the trip hammer
                    // hits every HAMMER_INTERVAL ticks (both re-queue their own weak queue).
                    val heats = mutableListOf<Int>()
                    hold("giants_foundry_lava_pool", "Dunk-preform", "heat 1000") {
                        if (round == 1) checkEveryTick(heats, temp(it), "the lava's heat")
                        temp(it) >= 1000
                    }
                    val hits = mutableListOf<Int>()
                    hold("giants_foundry_trip_hammer", "Use", "hammered or cooling past 720", ticks = 100) {
                        if (round == 1) checkHitGaps(hits, done(it))
                        done(it) >= HAMMERED || temp(it) < 720
                    }
                }
                expectVarbit("giants_foundry_preform_completion", 340)
                for (round in 1..3) {
                    hold("giants_foundry_waterfall", "Cool-preform", "heat <= 440") { temp(it) <= 440 }
                    hold("giants_foundry_grindstone", "Use", "ground or heat 628+", ticks = 60) {
                        done(it) >= GROUND || temp(it) >= 628
                    }
                }
                expectVarbit("giants_foundry_preform_completion", 670)
                hold("giants_foundry_waterfall", "Cool-preform", "heat <= 300") { temp(it) <= 300 }
                for (round in 1..3) {
                    if (round > 1) hold("giants_foundry_lava_pool", "Heat-preform", "heat >= 270") { temp(it) >= 270 }
                    hold("giants_foundry_polishing_wheel", "Use", "polished or heat < 60", ticks = 60) {
                        done(it) >= 1000 || temp(it) < 60
                    }
                }
                expectVarbit("giants_foundry_preform_completion", 1000)
                expectVarbit("sleeping_giants_tutorial", 23)
                // Quick guide: hand the sword to Kovac.
                talk("giants_foundry_kovac_multi")
                expectComplete()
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

    /** Holds a looping foundry op until [until] (then a walk click stops it). */
    private fun PlaythroughBuilder.hold(
        loc: String,
        op: String,
        desc: String,
        ticks: Int = 80,
        until: (org.rsmod.game.entity.Player) -> Boolean,
    ) = locOpFor(loc, op, near = KOVAC_INSIDE, ticks = ticks, radius = FOUNDRY, untilDesc = desc, until = until)

    private fun temp(player: org.rsmod.game.entity.Player): Int = player.vars[SgVarBits.temperature]

    /** Once [value] starts changing it must change on every tick (one reading per tick in [seen]). */
    private fun checkEveryTick(seen: MutableList<Int>, value: Int, what: String) {
        seen += value
        val moving = seen.zipWithNext().dropWhile { (a, b) -> a == b }
        check(moving.none { (a, b) -> a == b }) { "$what stalled a tick: $seen" }
    }

    /** Ticks between completion changes at the trip hammer must be HAMMER_INTERVAL (readings in [seen]). */
    private fun checkHitGaps(seen: MutableList<Int>, completion: Int) {
        seen += completion
        val changes = seen.indices.drop(1).filter { seen[it] != seen[it - 1] }
        val gaps = changes.zipWithNext { a, b -> b - a }
        check(gaps.all { it == HAMMER_INTERVAL }) { "trip hammer hits $gaps ticks apart (want $HAMMER_INTERVAL): $seen" }
    }

    private fun done(player: org.rsmod.game.entity.Player): Int = player.vars[SgVarBits.completion]

    private companion object {
        /** SleepingGiants Tool.Hammer.interval: ticks between trip hammer hits. */
        const val HAMMER_INTERVAL = 5

        /** Completion where the hammer's / grindstone's third ends (1000 / 3 sections). */
        const val HAMMERED = 334
        const val GROUND = 667
        val KOVAC_OUTSIDE = coords("0_52_49_35_12")
        val KOVAC_INSIDE = coords("0_52_179_43_30")
        /** The foundry's locs all lie within this many tiles of Kovac. */
        const val FOUNDRY = 30
    }
}
