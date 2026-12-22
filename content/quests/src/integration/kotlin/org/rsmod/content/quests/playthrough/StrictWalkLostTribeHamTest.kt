package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.losttribe.LostTribe
import org.rsmod.content.quests.losttribe.LostTribe.Companion.LOST_TRIBE
import org.rsmod.content.quests.onesmallfavour.OsfWorld
import org.rsmod.map.CoordGrid

/**
 * Strict play of The Lost Tribe stops at step 36 (strict run 51123905566 on item/lt-cellar-hole): "Search lost_tribe_crate",
 * no route from Lumbridge's cellar (0_50_150_10_16) to the crate in the H.A.M. Hideout (0_49_150_16_45). The hideout's only
 * way in is the trapdoor west of Lumbridge (Wiki quick guide: "Pick the lock on the trapdoor and enter the lair"), and that
 * trapdoor is quest code (OsfWorld binds Open / Pick-Lock / Climb-down to a telejump) with no transport row, so the walker
 * can't plan through it (#1306). Is a player stuck there? No: from the strict stop this walks, in strict mode, up out of the
 * cellar to the trapdoor, picks it, and searches the crate south of the ladder for the silverware.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkLostTribeHamTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from lumbridge's cellar by the ham trapdoor to the silverware crate`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(LOST_TRIBE, LostTribe::class, OsfWorld::class) {
                forceState(LostTribe.SILVERWARE)
                standAt(STRICT_STOP, teleport = true)
                locOp("osf_trapdoor_closed", "Pick-Lock", near = HAM_TRAPDOOR, radius = 2)
                expectNear(HAM_INSIDE, radius = 3)
                locOp("lost_tribe_crate", "Search", near = HAM_CRATE, radius = 10)
                expectCarrying("lost_tribe_silverware")
            }
        )
    }

    private companion object {
        /** Strict run 51123905566, LostTribe step 36: "no route from 0_50_150_10_16" (Lumbridge's cellar). */
        val STRICT_STOP = coords("0_50_150_10_16")
        /** DeathToTheDorgeshuunPlaythroughTest HAM_TRAPDOOR; OsfWorld HAM_INSIDE (the ladder's foot). */
        val HAM_TRAPDOOR = CoordGrid(3166, 3252, 0)
        val HAM_INSIDE = CoordGrid(3149, 9652, 0)
        /** LostTribePlaythroughTest HAM_CRATE. */
        val HAM_CRATE = CoordGrid(3152, 9645, 0)
    }
}
