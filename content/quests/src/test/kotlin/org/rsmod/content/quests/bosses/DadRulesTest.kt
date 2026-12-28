package org.rsmod.content.quests.bosses

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.spec.BossSpecFiles
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackRules

/**
 * Dad (Troll Stronghold), read from his spec by the boss template's own code. The numbers are the OSRS Wiki's, but for
 * the throw, the stun and when he gives up, which are ours (dad.toml says why).
 */
class DadRulesTest {
    private val dad = BossSpecLoader.load("dad")

    @Test
    fun `one crush attack, up to 27 every 8 ticks, and 120 hitpoints`() {
        val attack = dad.attacks.single()
        assertEquals(listOf("melee_crush", 27, 8), listOf(attack.style, attack.maxHit, attack.speed))
        assertEquals(120, (dad.normal["hitpoints"] as Number).toInt())
        assertEquals(emptyList<String>(), BossAttackRules.problems(dad))
    }

    @Test
    fun `one attack in three throws the player 3 tiles and stuns them for 3 ticks`() {
        val swing = dad.specials.single()
        assertEquals(33, (swing.trigger["on_attack_percent"] as Number).toInt())
        val effect = swing.effects.single()
        assertEquals("knockback", effect.effect)
        assertEquals(3, (effect.params["tiles"] as Number).toInt())
        assertEquals(3, (effect.params["stun_ticks"] as Number).toInt())
    }

    @Test
    fun `he gives up at 10 hitpoints`() = assertEquals(10, dad.npc.givesUpAt)

    /**
     * The two parts are opt-in. Only Dad gives up; the throw (knockback) is also used, on purpose, by Kree'arra (at
     * everyone in his chamber), the Ice Troll King and the Giant Roc (their specs). Spec list order.
     */
    @Test
    fun `only dad gives up, and only dad, kree'arra, the troll king and the roc throw`() {
        val specs = (BossSpecFiles.all + BossSpecFiles.quest).map { BossSpecLoader.load(it) }
        assertEquals(listOf("dad"), specs.filter { it.npc.givesUpAt != null }.map { it.key })
        val throwers = specs.filter { spec -> spec.specials.any { s -> s.effects.any { it.effect == "knockback" } } }
        assertEquals(listOf("kreearra", "ice_troll_king", "giant_roc", "dad"), throwers.map { it.key })
    }
}
