package org.rsmod.content.other.special.attacks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.stat
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.special.attacks.melee.DarklightSpecialAttack

/** Darklight's Weaken (OSRS Wiki "Darklight", Mod Ash 3 Jan 2018: 5%/10% of base + 1, additive). */
class DarklightSpecialTest {
    @Test
    fun GameTestState.`weaken costs 50 percent`() = runBasicGameTest {
        val energy = cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        val darklight = cacheTypes.objs.values.first { it.internalName == "darklight" }
        assertEquals(500, energy.primitiveMap[darklight.id], "sa_energy_requirements[darklight]")
    }

    @Test
    fun GameTestState.`the drain is 5 percent of base plus 1, 10 percent against demons`() = runBasicGameTest {
        assertEquals(6, DarklightSpecialAttack.drainAmount(100, demon = false))
        assertEquals(11, DarklightSpecialAttack.drainAmount(100, demon = true))
        // The +1 always drains something, even from a low stat (Mod Ash).
        assertEquals(1, DarklightSpecialAttack.drainAmount(10, demon = false))
        assertEquals(2, DarklightSpecialAttack.drainAmount(10, demon = true))
    }

    @Test
    fun GameTestState.`two successful specs stack additively`() = runGameTest {
        val man = spawnNpc(player.coords.translate(1, 0), cacheTypes.npcs.values.first { it.internalName == "man" })
        assertFalse(DarklightSpecialAttack.isDemon(man))
        man.baseAttackLvl = 40
        man.attackLvl = 40
        man.baseStrengthLvl = 40
        man.strengthLvl = 40
        man.baseDefenceLvl = 40
        man.defenceLvl = 40
        DarklightSpecialAttack.drain(man)
        assertEquals(37, man.attackLvl, "40 - (5% of 40 + 1)")
        assertEquals(37, man.strengthLvl)
        assertEquals(37, man.defenceLvl)
        DarklightSpecialAttack.drain(man)
        assertEquals(34, man.defenceLvl, "the same 3 again (of the base, not the drained level)")
    }

    @Test
    fun GameTestState.`demons lose 10 percent plus 1`() = runGameTest {
        val npc = spawnNpc(player.coords.translate(1, 0), cacheTypes.npcs.values.first { it.internalName == "man" })
        // Agrith-Naar's levels (Wiki): 83 / 90 / 82, each down 10% + 1.
        npc.baseAttackLvl = 83
        npc.attackLvl = 83
        npc.baseStrengthLvl = 90
        npc.strengthLvl = 90
        npc.baseDefenceLvl = 82
        npc.defenceLvl = 82
        DarklightSpecialAttack.drain(npc, demon = true)
        assertEquals(83 - 9, npc.attackLvl)
        assertEquals(90 - 10, npc.strengthLvl)
        assertEquals(82 - 9, npc.defenceLvl)
    }

    @Test
    fun GameTestState.`the wiki attribute table marks demons for weaken`() = runGameTest {
        fun at(name: String) =
            spawnNpc(player.coords.translate(1, 0), cacheTypes.npcs.values.first { it.internalName == name })
        assertTrue(DarklightSpecialAttack.isDemon(at("lesser_demon")), "Wiki: Lesser demon is demonic")
        assertFalse(DarklightSpecialAttack.isDemon(at("man")))
    }

    @Test
    fun GameTestState.`players lose 5 percent plus 1 of each base`() = runGameTest {
        for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        DarklightSpecialAttack.drain(player)
        for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
            assertEquals(94, player.stat(stat), "99 - (4 + 1)")
        }
    }
}
