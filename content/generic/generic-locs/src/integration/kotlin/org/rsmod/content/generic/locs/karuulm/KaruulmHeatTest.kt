package org.rsmod.content.generic.locs.karuulm

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid

/**
 * The Karuulm Slayer Dungeon's heat (Wiki "Karuulm Slayer Dungeon"): 4 damage every tick beyond the entrance
 * chamber, the Hydra's chamber too, unless the player wears boots of stone, boots of brimstone or granite boots, or
 * claimed the Elite Kourend & Kebos Diary's reward. The entrance chamber, the Forsaken Tower's basement (a different
 * place, beside the dungeon) and the world outside never burn.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KaruulmHeatTest {
    @Test
    fun GameTestState.`barefoot beyond the entrance chamber burns 4 a tick`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            val lost = hpLost(BEYOND_CHAMBER)
            check(lost in (TICKS - 2) * KaruulmHeat.DAMAGE..TICKS * KaruulmHeat.DAMAGE) { "lost $lost hp in $TICKS ticks" }
        }

    @Test
    fun GameTestState.`the Hydra's chamber burns too`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            val lost = hpLost(HYDRA_CHAMBER)
            check(lost in (TICKS - 2) * KaruulmHeat.DAMAGE..TICKS * KaruulmHeat.DAMAGE) { "lost $lost hp in $TICKS ticks" }
        }

    @Test
    fun GameTestState.`each of the three boots stops it`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            for (boots in listOf("boots_of_stone", "boots_of_brimstone", "granite_boots")) {
                player.worn[Wearpos.Feet.slot] = InvObj(objTypes.values.first { it.internalName == boots }, 1)
                val lost = hpLost(BEYOND_CHAMBER)
                check(lost == 0) { "$boots: lost $lost hp" }
            }
        }

    @Test
    fun GameTestState.`other boots do not`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            player.worn[Wearpos.Feet.slot] = InvObj(objTypes.values.first { it.internalName == "dragon_boots" }, 1)
            check(hpLost(BEYOND_CHAMBER) > 0) { "dragon boots kept the heat off" }
        }

    @Test
    fun GameTestState.`the elite Kourend reward claimed stops it`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            AchievementDiaries().setClaimed(player, DiaryRegion.Kourend, DiaryTier.Elite)
            val lost = hpLost(BEYOND_CHAMBER)
            check(lost == 0) { "elite claimed: lost $lost hp" }
        }

    @Test
    fun GameTestState.`the entrance chamber, the Forsaken Tower basement and the world outside never burn`() =
        runGameTest(KaruulmHeat::class, PlayerHitScript::class) {
            for (at in listOf(ELEVATOR_LANDING, FORSAKEN_TOWER_BASEMENT, LUMBRIDGE)) {
                val lost = hpLost(at)
                check(lost == 0) { "$at: lost $lost hp" }
            }
        }

    /** Logs in at [at] with full hp and counts the hp lost over [TICKS] ticks. */
    private fun GameTestScope.hpLost(at: CoordGrid): Int {
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, 99)
        player.placeAt(at)
        eventBus.publish(SessionStateEvent.Login(player))
        advance(ticks = TICKS)
        return 99 - player.hitpoints
    }

    private companion object {
        const val TICKS = 10

        /** The elevator's landing in the cool entrance chamber (KaruulmElevator.DUNGEON). */
        val ELEVATOR_LANDING = CoordGrid(1311, 10188, 0)

        /** North of the chamber's north stepover (HydraRouteTest ROCKS_NORTH). */
        val BEYOND_CHAMBER = CoordGrid(1311, 10216, 0)

        /** The Hydra's spawn (the fork's fight script). */
        val HYDRA_CHAMBER = CoordGrid(1364, 10265, 0)

        /** The Forsaken Tower's basement, inside the dungeon's level 0 box: between its prison doors (1378,10223/10227). */
        val FORSAKEN_TOWER_BASEMENT = CoordGrid(1377, 10225, 0)

        val LUMBRIDGE = CoordGrid(3222, 3218, 0)
    }
}
