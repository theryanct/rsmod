package org.rsmod.api.combat

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * rsmod-backlog#1453: a ruby bolt's Blood Forfeit, rolled by [BoltEffects] with the chance roll pinned (Wiki "Ruby
 * bolts (e)"): the hit is 20% of the npc's hitpoints up to 100, the player pays 10% of theirs, a player who can't spare
 * a hitpoint fires a normal bolt, and the Kandarin Hard diary's claim takes the chance from 6% to 6.6%.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BoltEffectsTest {
    class Deps @Inject constructor(val bolts: BoltEffects, val diaries: AchievementDiaries)

    @Test
    fun GameTestState.`a ruby proc hits a fifth of the npc's hitpoints up to 100 and costs a tenth of the player's`() =
        runInjectedGameTest(Deps::class) { deps ->
            val npc = setUp(playerHp = 95)
            npc.hitpoints = 600
            random.next = 0 // under 60 in 1000: the effect
            assertEquals(100, shoot(deps, npc), "capped at 100")
            advance(ticks = 2)
            assertEquals(86, player.hitpoints, "95 - 9")
            npc.hitpoints = 200
            random.next = 0
            assertEquals(40, shoot(deps, npc))
            advance(ticks = 2)
            assertEquals(78, player.hitpoints, "86 - 8")
        }

    @Test
    fun GameTestState.`a player who can't spare a hitpoint fires a normal ruby bolt`() =
        runInjectedGameTest(Deps::class) { deps ->
            val npc = setUp(playerHp = 9)
            npc.hitpoints = 600
            random.next = 0
            shoot(deps, npc)
            advance(ticks = 2)
            assertEquals(9, player.hitpoints, "no cost taken")
        }

    @Test
    fun GameTestState.`the Kandarin Hard diary's claim takes the ruby's chance from 60 to 66 in 1000`() =
        runInjectedGameTest(Deps::class) { deps ->
            val npc = setUp(playerHp = 90)
            npc.hitpoints = 600
            random.next = 65 // not under 60
            shoot(deps, npc)
            advance(ticks = 2)
            assertEquals(90, player.hitpoints, "no effect without the diary")
            deps.diaries.setClaimed(player, DiaryRegion.Kandarin, DiaryTier.Hard)
            random.next = 65 // under 66
            assertEquals(100, shoot(deps, npc))
            advance(ticks = 2)
            assertEquals(81, player.hitpoints, "90 - 9")
        }

    private fun GameTestScope.setUp(playerHp: Int): Npc {
        allocZoneCollision(SPOT)
        player.placeAt(SPOT.translate(-4, 0))
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, playerHp)
        player.setBaseLevel(stats.ranged, 99)
        player.setCurrentLevel(stats.ranged, 99)
        advance(ticks = 1)
        return spawnNpc(SPOT, npcTypes.values.first { it.internalName == "cow" })
    }

    private fun GameTestScope.shoot(deps: Deps, npc: Npc): Int {
        val crossbow = obj("xbows_crossbow_runite")
        val attack = CombatAttack.Ranged(InvObj(crossbow), type = null, style = null)
        return deps.bolts.rollDamage(player, npc, attack, obj(RUBY), clientDelay = 0)
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = objTypes.values.first { it.internalName == name }

    private companion object {
        val SPOT = CoordGrid(0, 50, 50, 20, 20)
        const val RUBY = "xbows_crossbow_bolts_adamantite_tipped_ruby_enchanted"
    }
}
