package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.farming.Farming
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.skills.herblore.HerbloreQuestHooks
import org.rsmod.map.CoordGrid

/**
 * Herblore follow-ups (rsmod-backlog#902 a + b): a compost potion on a compost bin (Wiki "Compost
 * potion", "Compost Bin", Transcript:Compost potion) and the crystal shard / lava scale grinds
 * (Wiki "Crystal dust", "Lava scale shard", Module:Lava shard chart).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HerbloreGrindsCompostTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, Herblore::class, Farming::class) { block() })

    @Test
    fun GameTestState.`crystal shards are refused without Song of the Elves`() = run {
        give("pestle_and_mortar")
        give("prif_crystal_shard", 3)
        useOnHeld("pestle_and_mortar", "prif_crystal_shard")
        expectMessage(HerbloreQuestHooks.SOTE_MESSAGE)
        expectCarrying("prif_crystal_shard", 3)
        expectNotCarrying("prif_crystal_shard_crushed")
    }

    /** Song of the Elves isn't built: the hook a built quest would set stands in for it. */
    @Test
    fun GameTestState.`crystal shards grind at once into 10 crystal dust each`() =
        try {
            run {
                server("Song of the Elves done (stand-in hook)") { HerbloreQuestHooks.songOfTheElvesComplete = { true } }
                give("pestle_and_mortar")
                give("prif_crystal_shard", 3)
                // Wiki: the number of shards entered is ground at once.
                useOnHeld("pestle_and_mortar", "prif_crystal_shard", options = listOf("#2"), expectDialogue = true)
                expectCarrying("prif_crystal_shard_crushed", 20)
                expectCarrying("prif_crystal_shard", 1)
            }
        } finally {
            HerbloreQuestHooks.songOfTheElvesComplete = { false }
        }

    /** Wiki auto-crushing (0, then 2, then 3 ticks): one use grinds every scale carried. */
    @Test
    fun GameTestState.`lava scales auto-crush until none are left`() = run {
        give("pestle_and_mortar")
        give("lava_scale", 3)
        setLevel("herblore", 99)
        // Level 99: every roll's rate is above 0, so a 0 hits: 6 shards a scale.
        fillRandom(0)
        useOnHeld("pestle_and_mortar", "lava_scale")
        idle(10)
        clearPins()
        expectCarrying("lava_shard", 18)
        expectNotCarrying("lava_scale")
    }

    /**
     * Three Herblore rolls (101/301, 58/251, -14/254 of 256) each add a shard to 3. A pin of n reads
     * n / 100 against `randomDouble()`'s [0, 1): 0 hits every positive rate, 99 misses every rate
     * below 0.99.
     */
    @Test
    fun GameTestState.`a lava scale grinds into 3 to 6 shards by Herblore level`() = run {
        give("pestle_and_mortar")
        // One scale at a time (auto-crush would take them all): each grind's own three rolls.
        give("lava_scale")
        // Level 99: rates 302, 252 and 255 of 256, all hit: the top of the range.
        setLevel("herblore", 99)
        pinRandom(0, 0, 0)
        useOnHeld("pestle_and_mortar", "lava_scale")
        expectCarrying("lava_shard", 6)
        // Level 1: rates 102, 59 and -13 of 256, all miss a 0.99 roll: the bottom of the range.
        give("lava_scale")
        setLevel("herblore", 1)
        pinRandom(99, 99, 99)
        useOnHeld("pestle_and_mortar", "lava_scale")
        expectCarrying("lava_shard", 9)
        // Level 50 against 0.5: 202 and 156 of 256 hit, 121 misses: 5 shards.
        give("lava_scale")
        setLevel("herblore", 50)
        pinRandom(50, 50, 50)
        useOnHeld("pestle_and_mortar", "lava_scale")
        expectCarrying("lava_shard", 14)
        expectNotCarrying("lava_scale")
    }

    @Test
    fun GameTestState.`a compost potion dose turns an opened bin of compost into supercompost`() = run {
        standAt(STAND, teleport = true)
        setVarp(BIN_STATE, OPEN_COMPOST)
        give("supercompost_potion_2")
        useOnLoc("supercompost_potion_2", BIN, near = FALADOR)
        expectMessage("You apply the potion to the compost in the compost bin.")
        expectMessage("The compost transforms into supercompost.")
        expectCarrying("supercompost_potion_1")
        expectNotCarrying("supercompost_potion_2")
        give("bucket_empty")
        useOnLoc("bucket_empty", BIN, near = FALADOR)
        expectCarrying("bucket_supercompost")
        expectNotCarrying("bucket_compost")
    }

    @Test
    fun GameTestState.`a compost potion is refused on an empty, supercompost or closed bin`() = run {
        standAt(STAND, teleport = true)
        give("supercompost_potion_4")
        setVarp(BIN_STATE, 0)
        useOnLoc("supercompost_potion_4", BIN, near = FALADOR, expectDialogue = true)
        expectHeard("The compost bin is empty.")
        setVarp(BIN_STATE, OPEN_SUPERCOMPOST)
        useOnLoc("supercompost_potion_4", BIN, near = FALADOR, expectDialogue = true)
        expectHeard("You can only apply supercompost potion to a bin containing normal compost.")
        setVarp(BIN_STATE, CLOSED)
        useOnLoc("supercompost_potion_4", BIN, near = FALADOR)
        expectMessage("You need to open the compost bin first.")
        expectCarrying("supercompost_potion_4")
        expectNotCarrying("supercompost_potion_3")
    }

    private companion object {
        const val BIN = "farming_compost_bin_1"

        /** Falador allotments' bin (Farming.kt state: bits 0-3 count, 4-5 phase, 6 super). */
        const val BIN_STATE = "farming_falador_bin_state"
        const val OPEN_COMPOST = 15 or (2 shl 4)
        const val OPEN_SUPERCOMPOST = OPEN_COMPOST or 64
        const val CLOSED = 15 or (1 shl 4)

        /** Wiki "Compost Bin" locations: south of Falador, map 3056, 3312. */
        val FALADOR = CoordGrid(3056, 3312, 0)

        /** Elstan's spot by the Falador allotments (GardenOfTranquillityPlaythroughTest's ELSTAN). */
        val STAND = CoordGrid(3053, 3305, 0)
    }
}
