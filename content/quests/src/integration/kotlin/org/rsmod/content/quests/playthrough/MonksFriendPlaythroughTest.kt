package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.monksfriend.MonksFriend
import org.rsmod.content.quests.monksfriend.MonksFriend.Companion.MONKS_FRIEND

/** Monk's Friend, one step per Quick guide step (the blanket's ground spawn is given). */
@Execution(ExecutionMode.SAME_THREAD)
class MonksFriendPlaythroughTest {
    @Test
    fun GameTestState.`monks friend playthrough`() =
        runPlaythrough(
            playthrough(MONKS_FRIEND, MonksFriend::class) {
                val omad = coords("0_40_50_44_9")
                val cedric = coords("0_40_50_54_59")
                // Quick guide 1: Brother Omad, Ardougne monastery.
                talk(
                    "brother_omad",
                    at = omad,
                    options = listOf("Why can't you sleep, what's wrong?", "Yes."),
                )
                expectState(10)
                // 2: the child's blanket from the thieves' hideout.
                give("childs_blanket")
                talk("brother_omad", at = omad)
                expectState(20)
                expectNotCarrying("childs_blanket")
                // 3: the party needs Brother Cedric.
                talk("brother_omad", options = listOf("Enjoy it! I'll see you soon!"))
                expectState(30)
                talk("brother_cedric", at = cedric)
                expectState(40)
                // 4: a jug of water, then agree to fix his cart.
                give("jug_water")
                talk("brother_cedric", options = listOf("Yes, I'd be happy to!"))
                expectState(60)
                expectCarrying("jug_empty")
                // 5: logs for the cart.
                give("logs")
                talk("brother_cedric")
                expectState(70)
                expectNotCarrying("logs")
                // 6: the party.
                talk("brother_omad", at = omad)
                expectComplete()
                expectCarrying("lawrune", 8)
            }
        )
}
