package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.templeofikov.IkovDungeon
import org.rsmod.content.quests.templeofikov.TempleOfIkov
import org.rsmod.content.quests.templeofikov.TempleOfIkov.Companion.TEMPLE_OF_IKOV
import org.rsmod.map.CoordGrid

/**
 * Strict play of Temple of Ikov stops at step 11 (B4 strict run 50774040529): no route from the Flying Horse Inn to the
 * Chamber of Fear's door. The walker took a ladder near Ardougne ("This doesn't seem to lead anywhere") and its search hit
 * its 300,000 cap. The Wiki's way in is the ladder in the temple directly south of the Ranging Guild (a plain ladder_cellar
 * with no transport row: LadderFallback works out its foot only when it is climbed, so the walker can't plan through it,
 * #1306). Is a player stuck there? No: from Lucien's pub this walks to that ladder, in strict mode, climbs down, and
 * opens the door with the pendant on. (Focused 50790164498, aimed at the Hemenster trapdoor instead, showed that its foot
 * is on the lava side: the walker climbed back out and took this ladder to the door.)
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkTempleOfIkovTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from lucien's pub by the temple ladder to the chamber of fear`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(TEMPLE_OF_IKOV, TempleOfIkov::class, IkovDungeon::class) {
                forceState(10)
                give("ikov_pendantoflucien")
                wear("ikov_pendantoflucien")
                standAt(STRICT_STOP, teleport = true)
                locOp("ladder_cellar", "Climb-down", near = TEMPLE_LADDER, radius = 1)
                expectNear(LADDER_FOOT, radius = 1)
                locOp("ikov_dooroffearl", "Open", near = FEAR_GATE)
                expectNear(FEAR_GATE, radius = 2)
                server("through the door (its wall is the tile's south edge: IkovDungeon.openFearGate's outside is z < the door's)") { player ->
                    check(player.coords.z >= FEAR_GATE.z) { "still south of the Chamber of Fear's door: ${player.coords}" }
                }
            }
        )
    }

    private companion object {
        /** B4 strict run 50774040529, TempleOfIkov step 11: "no route from 0_40_51_13_57" (the Flying Horse Inn). */
        val STRICT_STOP = coords("0_40_51_13_57")
        /** The temple's ladder (real map, 0_41_53_53_13) and its foot (LadderFallback, focused 50790164498). */
        val TEMPLE_LADDER = CoordGrid(2677, 3405, 0)
        val LADDER_FOOT = CoordGrid(2677, 9804, 0)
        /** TempleOfIkovPlaythroughTest FEAR_GATE. */
        val FEAR_GATE = CoordGrid(2662, 9815, 0)
    }
}
