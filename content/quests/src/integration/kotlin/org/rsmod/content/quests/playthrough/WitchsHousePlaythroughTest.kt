package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.witchshouse.WitchsHouse
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE

/**
 * Witch's House, one step per Quick guide step. The ball is a ground item in the shed (no pickup
 * step in the DSL): it is given once the experiment is beaten.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WitchsHousePlaythroughTest {
    @Test
    fun GameTestState.`witchs house playthrough`() =
        runPlaythrough(
            playthrough(WITCHS_HOUSE, WitchsHouse::class, NpcHitScript::class, NpcDeathScript::class) {
                val boy = coords("0_45_54_48_0")
                val house = coords("0_45_54_40_19") // 2920,3475: front of the witch's house
                // Quick guide 1: the boy in Taverley whose ball went over the fence.
                talk("ballboy", at = boy, options = listOf("What's the matter?", "Yes."))
                expectState(1)
                // 2: the door key under the potted plant.
                locOp("witchpot", "Look-under", near = house, radius = 20)
                expectCarrying("witches_doorkey")
                // 3: basement: gloves on, the cupboard's magnet.
                give("leather_gloves")
                wear("leather_gloves")
                val basement = coords("0_45_154_26_20") // 2906,9876
                locOp("magnetcbshut", "Open", near = basement, radius = 12)
                locOp("magnetcbopen", "Search", near = basement, radius = 12)
                expectCarrying("magnet")
                // 4: cheese at the mouse hole, magnet on the mouse: the garden door unlocks.
                give("cheese")
                useOnLoc("cheese", "witchmousehole", near = coords("0_45_54_23_11"), radius = 6)
                expectNotCarrying("cheese")
                useOnNpc("magnet", "witchrat", at = coords("0_45_54_23_11"))
                expectState(2)
                expectNotCarrying("magnet")
                // 5: the shed key in the garden fountain.
                locOp("witchfountain", "Check", near = coords("0_45_54_50_8"), radius = 25)
                expectCarrying("witches_shedkey")
                // 6: the experiment's four forms.
                val shed = coords("0_45_54_56_8") // 2936,3464
                kill("shapeshifterglob", at = shed)
                kill("shapeshifterspider", at = shed)
                kill("shapeshifterbear", at = shed)
                kill("shapeshifterwolf", at = shed)
                expectState(3)
                // 7: the ball back to the boy.
                give("ball")
                talk("ballboy", at = boy)
                expectComplete()
                expectNotCarrying("ball")
            }
        )
}
