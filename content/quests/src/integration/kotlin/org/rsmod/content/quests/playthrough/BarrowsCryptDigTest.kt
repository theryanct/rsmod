package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.barrows.BarrowsScript
import org.rsmod.content.bosses.barrows.Brother
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.framework.SpadeDig

/**
 * Digging on each Barrows mound lands on that crypt's fixed in-crypt tile, walkable on the real map
 * (Ryan, 12-06: Verac's dig put him behind the crypt wall). Routes from there: BarrowsCryptRouteTest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BarrowsCryptDigTest {
    private fun GameTestState.dig(brother: Brother) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, BarrowsScript::class, SpadeDig::class) {
                give("spade")
                standAt(brother.mound(), teleport = true)
                heldOp("spade", "Dig")
                expectNear(brother.cryptLanding(), radius = 0, walkable = true)
            }
        )

    @Test fun GameTestState.`dig into ahrim's crypt`() = dig(Brother.Ahrim)

    @Test fun GameTestState.`dig into dharok's crypt`() = dig(Brother.Dharok)

    @Test fun GameTestState.`dig into guthan's crypt`() = dig(Brother.Guthan)

    @Test fun GameTestState.`dig into karil's crypt`() = dig(Brother.Karil)

    @Test fun GameTestState.`dig into torag's crypt`() = dig(Brother.Torag)

    @Test fun GameTestState.`dig into verac's crypt`() = dig(Brother.Verac)
}
