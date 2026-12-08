package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.quests.regicide.Regicide
import org.rsmod.content.quests.regicide.Regicide.Companion.REGICIDE
import org.rsmod.content.quests.zulandra.ZulAndra
import org.rsmod.map.CoordGrid

/**
 * The way to Zulrah (Wiki "Zulrah"): Regicide to Port Tyras, High Priestess Zul-Harcinqa takes the
 * player as the sacrifice ("I won't let you sacrifice him - take me instead!"), then the sacrificial
 * boat's Board and Priestess Zul-Gwenwynig's "Yes, let's go." land the player on Zulrah's shrine.
 * Before the offer the boat refuses them; a return trip asks "Return to Zulrah's shrine?".
 */
@Execution(ExecutionMode.SAME_THREAD)
class ZulAndraPlaythroughTest {
    @Test
    fun GameTestState.`offer yourself then board the boat to the shrine`() =
        runPlaythrough(
            playthrough(REGICIDE, Regicide::class, ZulAndra::class, BossArenaScript::class) {
                forceState(Regicide.CAMP_FOUND)
                // Before the offer: "The sacrificial boat is not for you!"
                locOp("snakeboss_boat", "Board", near = BOAT, radius = 2, options = listOf("I'm off."), expectDialogue = true)
                expectVarbit("snakeboss_info", 0)
                expectNear(BOAT, radius = 6)

                talk(
                    "snakeboss_highpriest",
                    at = HARCINQA,
                    options =
                        listOf(
                            "How do people get chosen as a sacrifice to Zulrah?",
                            "I won't let you sacrifice him - take me instead!",
                            "I'm off.",
                        ),
                )
                expectVarbit("snakeboss_info", ZulAndra.OFFERED)

                locOp("snakeboss_boat", "Board", near = BOAT, radius = 2, options = listOf("Yes, let's go."), expectDialogue = true)
                expectVarbit("snakeboss_info", ZulAndra.VISITED)
                expectNear(SHRINE, radius = 2)
            }
        )

    @Test
    fun GameTestState.`the boat needs regicide to port tyras`() =
        runPlaythrough(
            playthrough(REGICIDE, Regicide::class, ZulAndra::class, BossArenaScript::class) {
                forceState(Regicide.CAMP_FOUND - 1)
                setVarbit("snakeboss_info", ZulAndra.VISITED)
                locOp("snakeboss_boat", "Board", near = BOAT, radius = 2)
                expectNear(BOAT, radius = 6)
            }
        )

    private companion object {
        /** The sacrificial boat (map loc snakeboss_boat). */
        val BOAT = CoordGrid(2214, 3056, 0)
        /** World spawn 0_34_47_17_48. */
        val HARCINQA = CoordGrid(2193, 3056, 0)
        /** Wiki Tile markers/Zulrah: the shrine's start tile. */
        val SHRINE = CoordGrid(2268, 3069, 0)
    }
}
