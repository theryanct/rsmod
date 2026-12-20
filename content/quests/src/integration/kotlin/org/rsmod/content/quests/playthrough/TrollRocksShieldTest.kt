package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.TrollRocks // Not used here: makes affected_tests.py run this test when the rule changes.
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.fremennikisles.FremennikIslesTrolls
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos

/**
 * rsmod-backlog#1384, Wiki "Neitiznot shield": with it, a troll's thrown rock rolls 0-2: an ice troll female's instead of
 * 0-6, the Ice Troll King's instead of 0-7 (Mod Ash: "Changes the damage roll from 0-6 to 0-2 for trolls' rock-throwing
 * attacks"). Each troll throws from 6 tiles away; the max hit he rolls with is what the combat code reports.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TrollRocksShieldTest {
    @Test
    fun GameTestState.`the Ice Troll King's rocks hit 7 at most, 2 with the shield`() {
        assertEquals(setOf(7), rocks(KING, shield = false))
        assertEquals(setOf(2), rocks(KING, shield = true))
    }

    @Test
    fun GameTestState.`an ice troll female's rocks hit 6 at most, 2 with the shield`() {
        assertEquals(setOf(6), rocks(FEMALE, shield = false))
        assertEquals(setOf(2), rocks(FEMALE, shield = true))
    }

    /** The max hits [troll]'s ranged attacks rolled with, from afar; each one's damage is checked against its max. */
    private fun GameTestState.rocks(troll: String, shield: Boolean): Set<Int> {
        var seen: Set<Int> = emptySet()
        onBossField(troll, FremennikIslesTrolls::class, distance = AFAR) { npc ->
            if (shield) wearShield()
            val rocks = Rocks(npc)
            val previous = CombatHooks.listener
            CombatHooks.listener = rocks
            try {
                fightsPlayer(npc, ticks = 200) { rocks.maxHits.size >= THROWS }
            } finally {
                CombatHooks.listener = previous
            }
            assertTrue(rocks.maxHits.size >= THROWS, "$troll threw ${rocks.maxHits.size} rocks")
            val top = rocks.maxHits.max()
            assertTrue(rocks.damage.all { it <= top }, "$troll's rocks: ${rocks.damage}, max $top")
            seen = rocks.maxHits.toSet()
        }
        return seen
    }

    private fun GameTestScope.wearShield() {
        player.worn[Wearpos.LeftHand.slot] = InvObj(objTypes.values.first { it.internalName == "fremmenik_round_shield" })
    }

    private class Rocks(private val troll: Npc) : CombatListener {
        val maxHits = ArrayList<Int>()
        val damage = ArrayList<Int>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target is Player) damage += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
            if (source === troll && style == "ranged") maxHits += max
        }

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    private companion object {
        const val KING = "fris_troll_king_true"
        const val FEMALE = "fris_trollf"
        const val AFAR = 6
        const val THROWS = 8
    }
}
