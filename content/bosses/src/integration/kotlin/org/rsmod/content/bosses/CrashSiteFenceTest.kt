package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.demonicgorilla.CrashSiteFenceScript
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape

/**
 * The Monkey Madness II stand-in on the way to the demonic gorillas (CrashSiteFenceScript): on both of the fence's
 * tiles a login swaps the map's fence for its Pass-through form (as the game's startup does), and the swap stays. The
 * trips themselves are generic-locs' CrashSiteCavernTest (the hand rows on the real map).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CrashSiteFenceTest {
    @Test
    fun GameTestState.`the fence's Pass-through form is placed on both tiles on login and stays`() =
        runGameTest(CrashSiteFenceScript::class) {
            val fence = findLocTypes { it.internalName == CrashSiteFenceScript.FENCE }.first()
            val opening = findLocTypes { it.internalName == CrashSiteFenceScript.OPENING }.first()
            check("Pass-through" in opening.op.toList()) { "${opening.internalName} ops ${opening.op.toList()}" }
            for (at in CrashSiteFenceScript.TILES) {
                allocZoneCollision(at)
                placeMapLoc(at, fence, LocShape.WallStraight, LocAngle.South)
            }
            player.placeAt(CrashSiteFenceScript.TILES.first().translate(0, -1))
            repeat(2) { n ->
                relog()
                advance(ticks = 2)
                for (at in CrashSiteFenceScript.TILES) {
                    check(findLocs(at).any { it.id == opening.id }) {
                        "login ${n + 1}: no Pass-through fence at $at: ${findLocs(at).map { it.id }.toList()}"
                    }
                }
            }
        }
}
