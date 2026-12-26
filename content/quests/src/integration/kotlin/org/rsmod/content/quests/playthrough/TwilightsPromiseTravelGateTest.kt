package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.twilightspromise.TwilightsPromise

/**
 * The Varrock Regulus Cento and Primio are multinpcs on `vmq2_first_travel`: before the first trip (1 offered, 2
 * asked) the form a player sees is Talk-to only for Regulus and has no op for Primio, so the first trip can only be
 * his talk's "Let's do it!"; once it is done (3) both offer Travel. Each Travel's landing is
 * TwilightsPromisePartsTest's "each travel goes where it says".
 */
class TwilightsPromiseTravelGateTest {
    class Deps @Inject constructor(val npcs: NpcInteractions)

    @Test
    fun GameTestState.`the varrock quetzal travel shows only after the first trip`() =
        runInjectedGameTest(Deps::class, null, TwilightsPromise::class) { deps ->
            val trip = cacheTypes.varbits.types.values.first { it.internalName == "vmq2_first_travel" }
            val failures = mutableListOf<String>()
            for ((name, talks) in VARROCK) {
                val base = cacheTypes.npcs.values.first { it.internalName == name }
                for (before in listOf(TwilightsPromise.FIRST_TRIP_OFFERED, TwilightsPromise.FIRST_TRIP_ASKED)) {
                    VarPlayerIntMapSetter.set(player, trip, before)
                    val ops = (deps.npcs.multiNpc(base, player.vars) ?: base).op.toList()
                    if (TRAVEL in ops) failures += "$name offers Travel before the first trip ($before): $ops"
                    if (("Talk-to" in ops) != talks) failures += "$name's Talk-to before the first trip ($before): $ops"
                }
                VarPlayerIntMapSetter.set(player, trip, TwilightsPromise.FIRST_TRIP_DONE)
                val after = (deps.npcs.multiNpc(base, player.vars) ?: base).op.toList()
                if (TRAVEL !in after) failures += "$name offers no Travel after the first trip: $after"
            }
            assertTrue(failures.isEmpty()) { failures.joinToString("\n") }
        }

    private companion object {
        const val TRAVEL = "Travel"
        /** Each Varrock base type, and whether its form before the first trip has Talk-to. */
        val VARROCK = listOf("vmq2_quetzal_keeper_varrock" to true, "vmq2_quetzal_varrock" to false)
    }
}
