package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.ladders.DungeonLadderScript
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.quests.monksfriend.MonksFriend
import org.rsmod.content.quests.monksfriend.MonksFriend.Companion.MONKS_FRIEND
import org.rsmod.map.CoordGrid

/**
 * Monk's Friend, one step per Quick guide step: down the stone circle's ladder (placed by the
 * quest script; the cache map has none there) to the blanket's ground spawn and back up.
 *
 * The ladders' scripts are loaded here as the live server has them: the climb down is a recorded
 * transport (TransportFallback) and the climb back up is ladder_from_cellar's dungeonladder_up
 * handler (DungeonLadderScript). Without them the climbs only worked when an earlier test in the
 * same JVM had left its own fallback registered.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MonksFriendPlaythroughTest {
    @Test
    fun GameTestState.`monks friend playthrough`() =
        runPlaythrough(
            playthrough(MONKS_FRIEND, MonksFriend::class, DungeonLadderScript::class, TransportFallback::class) {
                val omad = coords("0_40_50_44_9")
                val cedric = coords("0_40_50_54_59")
                // Quick guide 1: Brother Omad, Ardougne monastery.
                talk(
                    "brother_omad",
                    at = omad,
                    options = listOf("Why can't you sleep, what's wrong?", "Yes."),
                )
                expectState(10)
                // 2: the child's blanket from the thieves' hideout, down the stone circle's ladder.
                locOp("ladder_cellar", "Climb-down", near = MonksFriend.HIDEOUT_LADDER, radius = 0)
                expectNear(HIDEOUT_FOOT)
                pickUp("childs_blanket", near = coords("0_40_150_10_4"), radius = 0)
                expectCarrying("childs_blanket")
                locOp("ladder_from_cellar", "Climb-up", near = HIDEOUT_FOOT, radius = 0)
                expectNear(MonksFriend.HIDEOUT_LADDER)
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

    private companion object {
        /** The hideout's real ladder_from_cellar, under the stone circle. */
        val HIDEOUT_FOOT = CoordGrid(2561, 9622, 0)
    }
}
