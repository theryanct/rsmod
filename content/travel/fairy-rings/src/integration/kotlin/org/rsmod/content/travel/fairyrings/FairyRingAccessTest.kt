package org.rsmod.content.travel.fairyrings

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState

/**
 * Fairy rings (Wiki): usable once the Fairy Godfather gives permission (Fairytale II stage 40,
 * `fairyring_permission`) or once Fairytale II is complete (90; it was 100, which nothing sets).
 */
@Execution(ExecutionMode.SAME_THREAD)
class FairyRingAccessTest {
    @Test
    fun GameTestState.`rings open with the godfather's permission or fairytale ii complete`() =
        runGameTest {
            val quest = cacheTypes.varbits.types.values.first { it.internalName == "fairy2_queencure_quest" }
            val permission = cacheTypes.varbits.types.values.first { it.internalName == "fairyring_permission" }
            assertFalse(FairyRingAccess.permitted(player)) { "open with nothing" }
            VarPlayerIntMapSetter.set(player, quest, FairyRingAccess.FT2_COMPLETE - 1)
            assertFalse(FairyRingAccess.permitted(player)) { "open a step before complete" }
            VarPlayerIntMapSetter.set(player, quest, FairyRingAccess.FT2_COMPLETE)
            assertTrue(FairyRingAccess.permitted(player)) { "locked with Fairytale II complete" }
            VarPlayerIntMapSetter.set(player, quest, 40)
            assertFalse(FairyRingAccess.permitted(player)) { "open at stage 40 without the permission bit" }
            VarPlayerIntMapSetter.set(player, permission, 1)
            assertTrue(FairyRingAccess.permitted(player)) { "locked with the Godfather's permission" }
        }
}
