package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.TrollRocks // Not used here: makes affected_tests.py run this test when the rule changes.
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.fremennikisles.FremennikIslesTrolls
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos

/**
 * rsmod-backlog#1384, Wiki "Neitiznot shield": with it, a troll's thrown rock rolls 0-2: an ice troll female's instead of
 * 0-6, the Ice Troll King's instead of 0-7 (Mod Ash: "Changes the damage roll from 0-6 to 0-2 for trolls' rock-throwing
 * attacks"). Each troll throws from 6 tiles away. The female's rock is a plain npc ranged attack (NvPCombat), the King's
 * a spec special's hit (BossSpecAttacks): both roll through TrollRocks. Without the shield some rock of [THROWS] hits
 * above 2; with it none does.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TrollRocksShieldTest {
    @Test
    fun GameTestState.`the Ice Troll King's rocks hit 7 at most, 2 with the shield`() {
        rocks(KING, shield = false, max = 7)
        rocks(KING, shield = true, max = SHIELDED_MAX)
    }

    @Test
    fun GameTestState.`an ice troll female's rocks hit 6 at most, 2 with the shield`() {
        rocks(FEMALE, shield = false, max = 6)
        rocks(FEMALE, shield = true, max = SHIELDED_MAX)
    }

    /** [troll] throws [THROWS] rocks from afar: none above [max]; without the shield, some above the shield's 2. */
    private fun GameTestState.rocks(troll: String, shield: Boolean, max: Int) {
        onBossField(troll, FremennikIslesTrolls::class, distance = AFAR) { npc ->
            if (shield) wearShield()
            val rocks = Rocks()
            val previous = CombatHooks.listener
            CombatHooks.listener = rocks
            try {
                fightsPlayer(npc, ticks = 400) { rocks.damage.size >= THROWS }
            } finally {
                CombatHooks.listener = previous
            }
            val seen = "$troll (shield $shield) rocks: ${rocks.damage}; all hits: ${rocks.all}"
            assertTrue(rocks.damage.size >= THROWS, "threw too few: $seen")
            assertTrue(rocks.damage.all { it <= max }, "above $max: $seen")
            if (!shield) assertTrue(rocks.damage.any { it > SHIELDED_MAX }, "none above 2 without the shield: $seen")
        }
    }

    private fun GameTestScope.wearShield() {
        player.worn[Wearpos.LeftHand.slot] = InvObj(objTypes.values.first { it.internalName == "fremmenik_round_shield" })
    }

    /** The ranged hits queued on the player (the troll is the only attacker on the field). */
    private class Rocks : CombatListener {
        val damage = ArrayList<Int>()
        val all = ArrayList<String>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target !is Player) return
            all += "${hit.type} ${hit.damage}"
            if (hit.type == HitType.Ranged) damage += hit.damage
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    private companion object {
        const val KING = "fris_troll_king_true"
        const val FEMALE = "fris_trollf"
        const val AFAR = 6
        /** Enough that without the shield one of them all but surely hits above 2. */
        const val THROWS = 30
        /** Wiki "Neitiznot shield": a troll's rock rolls 0-2 with it. */
        const val SHIELDED_MAX = 2
    }
}
