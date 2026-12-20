package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.familycrest.FamilyCrest
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/** Family Crest's Chronozon dies only once Wind, Water, Earth and Fire Blast have each hurt him; until then he is back at 60. */
@Execution(ExecutionMode.SAME_THREAD)
class ChronozonLastBlowTest {
    @Test
    fun GameTestState.`three of the four blasts are not enough`() = fight { boss, blast ->
        for (spell in BLASTS.take(3)) blast(spell, 5)
        assertEquals(FULL - 15, boss.hitpoints)
        blast(null, 99)
        assertEquals(FULL, boss.hitpoints)
        advance(ticks = 10)
        assertTrue(boss.isSlotAssigned && boss.hitpoints == FULL, "he died")
    }

    /** A blast that does nothing doesn't weaken him. */
    @Test
    fun GameTestState.`a blast of 0 doesn't count`() = fight { boss, blast ->
        for (spell in BLASTS.take(3)) blast(spell, 5)
        blast(BLASTS.last(), 0)
        blast(null, 99)
        assertEquals(FULL, boss.hitpoints)
    }

    @Test
    fun GameTestState.`after all four he dies like any other, also by the fourth itself`() {
        fight { boss, blast ->
            for (spell in BLASTS) blast(spell, 5)
            blast(null, 99)
            dies(boss)
        }
        fight { boss, blast ->
            for (spell in BLASTS.take(3)) blast(spell, 5)
            blast(BLASTS.last(), 99)
            dies(boss)
        }
    }

    private fun GameTestScope.dies(boss: Npc) {
        advance(ticks = 10)
        assertTrue(!boss.isSlotAssigned || boss.hitpoints == 0, "he lives: ${boss.hitpoints} hitpoints")
    }

    /** The second argument: a hit with that spell, or a punch without one, and the tick it lands in. */
    private fun GameTestState.fight(block: GameTestScope.(Npc, (String?, Int) -> Unit) -> Unit) {
        val scripts = CombatScripts.scripts + listOf(FightWorld::class, FamilyCrest::class)
        val modules = StrictScripts.childModule(all = false, extra = CombatScripts.MODULES)
        runInjectedGameTest(Deps::class, modules, *scripts.toTypedArray()) { deps ->
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
            player.placeAt(SPOT)
            val boss = spawnNpc(SPOT.translate(2, 0), npcTypes.values.first { it.internalName == "chronozon" })
            boss.infoProtocol = ShownNpcInfo
            boss.heroPoints(player, boss.baseHitpointsLvl)
            block(boss) { spell, damage ->
                val type = if (spell == null) HitType.Melee else HitType.Magic
                val rune = spell?.let { objTypes.types.getValue(PlaythroughNames.obj(it)) }
                boss.queueHit(player, 1, type, damage, deps.modifier, sourceSecondary = rune)
                advance(ticks = 2)
            }
        }
    }

    class Deps @Inject constructor(val modifier: NpcHitModifier)

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        const val FULL = 60
        val BLASTS = listOf("41_wind_blast", "47_water_blast", "53_earth_blast", "59_fire_blast")
        val SPOT = CoordGrid(6400, 6400)
    }
}
