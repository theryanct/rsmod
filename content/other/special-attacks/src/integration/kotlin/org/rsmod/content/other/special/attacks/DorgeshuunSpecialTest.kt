package org.rsmod.content.other.special.attacks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState

/** Backstab (bone dagger) and Snipe (Dorgeshuun crossbow), Wiki + Mod Ash's drain rule. */
class DorgeshuunSpecialTest {
    @Test
    fun GameTestState.`backstab and snipe cost 75 percent`() = runBasicGameTest {
        val energy = cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        for (name in listOf("dttd_bone_dagger", "dttd_bone_dagger_p", "dttd_bone_dagger_p+", "dttd_bone_dagger_p++", "dttd_bone_crossbow")) {
            val obj = cacheTypes.objs.values.first { it.internalName == name }
            assertEquals(750, energy.primitiveMap[obj.id], "sa_energy_requirements[$name]")
        }
    }

    @Test
    fun GameTestState.`a target is unsuspecting unless you were its last attacker`() = runGameTest {
        val type = cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(1, 0), type)
        assertTrue(DorgeshuunSpecialAttacks.unsuspecting(player, npc), "never attacked: guaranteed")
        npc.queueCombatRetaliate(player)
        assertFalse(DorgeshuunSpecialAttacks.unsuspecting(player, npc), "you were last: normal roll")
    }

    @Test
    fun GameTestState.`defence drops by the damage only while at or above base`() = runGameTest {
        val type = cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(1, 0), type)
        npc.baseDefenceLvl = 20
        npc.defenceLvl = 20
        DorgeshuunSpecialAttacks.drainDefence(npc, 7)
        assertEquals(13, npc.defenceLvl, "first spec drains by its damage")
        DorgeshuunSpecialAttacks.drainDefence(npc, 7)
        assertEquals(13, npc.defenceLvl, "already drained: no further drain")
        DorgeshuunSpecialAttacks.drainDefence(npc, 0)
        assertEquals(13, npc.defenceLvl)
        npc.defenceLvl = 25
        DorgeshuunSpecialAttacks.drainDefence(npc, 30)
        assertEquals(0, npc.defenceLvl, "boosted counts as at/above base; floors at 0")
        // Players too.
        player.setBaseLevel(stats.defence, 40)
        player.setCurrentLevel(stats.defence, 40)
        DorgeshuunSpecialAttacks.drainDefence(player, 5)
        assertEquals(35, player.stat(stats.defence))
        DorgeshuunSpecialAttacks.drainDefence(player, 5)
        assertEquals(35, player.stat(stats.defence))
    }

    @Test
    fun GameTestState.`the special needs death to the dorgeshuun, the weapon does not`() = runGameTest {
        val dttd = cacheTypes.varbits.types.values.first { it.internalName == "dttd_main" }
        player.setFeature(Feature.QuestGates, true)
        VarPlayerIntMapSetter.set(player, dttd, DorgeshuunSpecialAttacks.DTTD_COMPLETE - 1)
        assertFalse(DorgeshuunSpecialAttacks.specUnlocked(player), "spec open before the quest")
        VarPlayerIntMapSetter.set(player, dttd, DorgeshuunSpecialAttacks.DTTD_COMPLETE)
        assertTrue(DorgeshuunSpecialAttacks.specUnlocked(player), "spec locked after the quest")
        VarPlayerIntMapSetter.set(player, dttd, 0)
        player.setFeature(Feature.QuestGates, false)
        assertTrue(DorgeshuunSpecialAttacks.specUnlocked(player), "QuestGates off: no gate")
    }
}
