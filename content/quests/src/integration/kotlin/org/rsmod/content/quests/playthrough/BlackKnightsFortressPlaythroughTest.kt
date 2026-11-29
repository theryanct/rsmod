package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.blackknights.BlackKnightsFortress
import org.rsmod.content.quests.blackknights.BlackKnightsFortress.Companion.BLACK_KNIGHTS_FORTRESS

/**
 * Black Knights' Fortress, one step per Quick guide step (the runner teleports beside each target,
 * so the disguise doors and fake walls are not exercised here).
 */
@Execution(ExecutionMode.SAME_THREAD)
class BlackKnightsFortressPlaythroughTest {
    @Test
    fun GameTestState.`black knights fortress playthrough`() =
        runPlaythrough(
            playthrough(BLACK_KNIGHTS_FORTRESS, BlackKnightsFortress::class) {
                val amik = coords("2_46_52_16_9")
                // Quick guide 1: Sir Amik Varze, Falador castle.
                talk(
                    "sir_amik_varze",
                    at = amik,
                    options = listOf("I seek a quest!", "I laugh in the face of danger!", "Yes."),
                )
                expectState(1)
                // 2: listen at the grill.
                locOp("witchgrill", "Listen-at", near = coords("0_47_54_18_51")) // 3026,3507
                expectState(2)
                // A Draynor (magic) cabbage doesn't spoil the potion.
                give("magic_cabbage")
                useOnLoc("magic_cabbage", "blackknighthole", near = coords("1_47_54_23_51"))
                expectState(2)
                expectCarrying("magic_cabbage")
                // 3: a normal cabbage through the hole.
                give("cabbage")
                useOnLoc("cabbage", "blackknighthole", near = coords("1_47_54_23_51")) // 3031,3507,1
                expectState(3)
                expectNotCarrying("cabbage")
                // 4: report back.
                talk("sir_amik_varze", at = amik)
                expectComplete()
                expectCarrying("coins", 2500)
            }
        )
}
