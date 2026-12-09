package org.rsmod.content.minigames.troublebrewing

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.minigames.troublebrewing.TroubleBrewingScript.Companion.PIECES
import org.rsmod.map.CoordGrid

/**
 * Trouble Brewing, Fishing Trawler style: Join-Team is a brewed game (pieces, xp, the diary), once
 * Cabin Fever is complete.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TroubleBrewingTest {
    class Deps @Inject constructor(val diaries: AchievementDiaries)

    @Test
    fun GameTestState.`joining a team plays a game`() =
        runInjectedGameTest(Deps::class, null, TroubleBrewingScript::class) { deps ->
            allocZoneCollision(LOBBY)
            player.clearInv()
            player.teleport(LOBBY)
            val jimmy =
                spawnNpc(
                    LOBBY.translate(1, 0),
                    npcTypes.values.first { it.internalName == "honest_jimmy" },
                )
            val op = jimmy.type.op.indexOfFirst { it.equals("Join-Team", ignoreCase = true) } + 1
            fun join() {
                when (op) {
                    1 -> player.opNpc1(jimmy)
                    2 -> player.opNpc2(jimmy)
                    3 -> player.opNpc3(jimmy)
                    4 -> player.opNpc4(jimmy)
                    else -> player.opNpc5(jimmy)
                }
                advance(ticks = 3)
            }
            val pieces = firstObjType { it.internalName == "brew_piece_of_eight" }
            // Before Cabin Fever (Ryan 12-08: no early access): refused, nothing granted.
            join()
            assertEquals(0, player.inv.count(pieces)) { "played before Cabin Fever" }
            VarPlayerIntMapSetter.set(player, TbVarps.fever, CABIN_FEVER_COMPLETE)
            join()
            assertEquals(PIECES, player.inv.count(pieces))
            assertTrue(player.statMap.getXP(stats.cooking) > 0) { "no cooking xp" }
            assertTrue(deps.diaries.isDone(player, DiaryTask.MorytaniaTroubleBrewing)) {
                "diary not credited"
            }
        }

    private companion object {
        val LOBBY = CoordGrid(0, 50, 50, 10, 10)
    }
}
