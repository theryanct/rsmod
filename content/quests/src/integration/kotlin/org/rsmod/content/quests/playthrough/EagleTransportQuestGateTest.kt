package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.eaglespeak.EaglesPeak

/**
 * Quest unlock gate on the giant eagle transport (Eagles' Peak; Ryan 12-08: every quest unlock locked
 * until the quest is done; checklist-unlocks-batch3 6). The eyrie eagles are multinpcs on the quest
 * varbit: one step short of the end state (EaglesPeak.COMPLETE 40) the form a player sees offers no
 * Quick-travel (CI 48397188521: ops all null), so there is nothing to click; complete, it does. The
 * ride itself is FremennikDiaryMediumTest 12 / WesternDiaryMediumTest 20.
 */
class EagleTransportQuestGateTest {
    class Deps @Inject constructor(val npcs: NpcInteractions)

    @Test
    fun GameTestState.`the giant eagles offer quick-travel only once eagles' peak is complete`() =
        runInjectedGameTest(Deps::class, null, EaglesPeak::class) { deps ->
            val quest = cacheTypes.varbits.types.values.first { it.internalName == "eaglepeak_quest" }
            val failures = mutableListOf<String>()
            for (name in EAGLES) {
                val base = cacheTypes.npcs.values.first { it.internalName == name }
                VarPlayerIntMapSetter.set(player, quest, EaglesPeak.COMPLETE - 1)
                val before = (deps.npcs.multiNpc(base, player.vars) ?: base).op.toList()
                VarPlayerIntMapSetter.set(player, quest, EaglesPeak.COMPLETE)
                val after = (deps.npcs.multiNpc(base, player.vars) ?: base).op.toList()
                if (QUICK in before) failures += "$name offers Quick-travel before the quest is complete: $before"
                if (QUICK !in after) failures += "$name offers no Quick-travel once it is complete: $after"
            }
            assertTrue(failures.isEmpty()) { failures.joinToString("\n") }
            assertFalse(EAGLES.isEmpty())
        }

    private companion object {
        const val QUICK = "Quick-travel"
        /** The peak's three eagles (FremennikDiaryMediumTest / WesternDiaryMediumTest / Desert). */
        val EAGLES = listOf("eaglepeak_eagle_polar", "eaglepeak_eagle_desert", "eaglepeak_eagle_jungle")
    }
}
