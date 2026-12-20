package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.combat.formulas.maxhit.magic.PvNMagicMaxHit
import org.rsmod.api.config.refs.objs
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid

/**
 * rsmod-backlog#1385: the Ice Troll King's 35% fire weakness (Wiki "Ice Troll King": elementalweaknesstype Fire, 35) comes
 * from the cache enricher's npcs.toml, which the magic max hit already reads. A fire spell hits him 35% harder than a
 * boss with no weakness, a water spell doesn't; and a boss with none (Treus Dayth) is as before.
 */
class ElementalWeaknessTest {
    class Deps @Inject constructor(val maxHit: PvNMagicMaxHit)

    @Test
    fun GameTestState.`a fire spell hits the Ice Troll King 35 percent harder, a water spell doesn't`() =
        runInjectedGameTest(Deps::class) { deps ->
            for (dx in -8..8 step 8) allocZoneCollision(FIELD.translate(dx, 0))
            player.placeAt(FIELD)
            val king = spawnNpc(FIELD.translate(2, 0), npcTypes.values.first { it.internalName == "fris_troll_king_true" })
            val plain = spawnNpc(FIELD.translate(-4, 0), npcTypes.values.first { it.internalName == "hauntedmine_boss_ghost" })
            fun max(npc: Npc, spell: ObjType, base: Int): Int =
                deps.maxHit.getSpellMaxHit(player, npc, spell, Spellbook.Standard, base, ATTACK_RATE, usedSunfireRune = false).last
            // Without the weakness: the base (no gear, no bonus).
            assertEquals(FIRE_BOLT, max(plain, objs.spell_fire_bolt, FIRE_BOLT), "fire bolt on a boss weak to air only")
            assertEquals(WATER_BOLT, max(plain, objs.spell_water_bolt, WATER_BOLT), "water bolt on a boss weak to air only")
            assertEquals(FIRE_BOLT * 135 / 100, max(king, objs.spell_fire_bolt, FIRE_BOLT), "fire bolt on the King: +35%")
            assertEquals(WATER_BOLT, max(king, objs.spell_water_bolt, WATER_BOLT), "water bolt on the King: unchanged")
        }

    /** Wiki "Elvarg": elementalweaknesstype Water, elementalweaknesspercent 30 (both her npcs carry the row). */
    @Test
    fun GameTestState.`a water spell hits Elvarg 30 percent harder, a fire spell doesn't`() =
        runInjectedGameTest(Deps::class) { deps ->
            for (dx in -8..8 step 8) allocZoneCollision(FIELD.translate(dx, 0))
            player.placeAt(FIELD)
            fun max(npc: Npc, spell: ObjType, base: Int): Int =
                deps.maxHit.getSpellMaxHit(player, npc, spell, Spellbook.Standard, base, ATTACK_RATE, usedSunfireRune = false).last
            for (name in listOf("elvarg", "elvarg_alive")) {
                val elvarg = spawnNpc(FIELD.translate(-6, 2), npcTypes.values.first { it.internalName == name })
                assertEquals(WATER_BOLT * 130 / 100, max(elvarg, objs.spell_water_bolt, WATER_BOLT), "water bolt on $name: +30%")
                assertEquals(FIRE_BOLT, max(elvarg, objs.spell_fire_bolt, FIRE_BOLT), "fire bolt on $name: unchanged")
            }
        }

    /** Wiki "Giant Scarab": elementalweaknesstype Fire, elementalweaknesspercent 50. */
    @Test
    fun GameTestState.`a fire spell hits the Giant Scarab 50 percent harder, a water spell doesn't`() =
        runInjectedGameTest(Deps::class) { deps ->
            for (dx in -8..8 step 8) allocZoneCollision(FIELD.translate(dx, 0))
            player.placeAt(FIELD)
            fun max(npc: Npc, spell: ObjType, base: Int): Int =
                deps.maxHit.getSpellMaxHit(player, npc, spell, Spellbook.Standard, base, ATTACK_RATE, usedSunfireRune = false).last
            val scarab = spawnNpc(FIELD.translate(-6, 2), npcTypes.values.first { it.internalName == "contact_scarab_boss" })
            assertEquals(FIRE_BOLT * 150 / 100, max(scarab, objs.spell_fire_bolt, FIRE_BOLT), "fire bolt on the scarab: +50%")
            assertEquals(WATER_BOLT, max(scarab, objs.spell_water_bolt, WATER_BOLT), "water bolt on the scarab: unchanged")
        }

    /** Wiki "Treus Dayth": elementalweaknesstype Air, elementalweaknesspercent 25. */
    @Test
    fun GameTestState.`a wind spell hits Treus Dayth 25 percent harder, a fire spell doesn't`() =
        runInjectedGameTest(Deps::class) { deps ->
            for (dx in -8..8 step 8) allocZoneCollision(FIELD.translate(dx, 0))
            player.placeAt(FIELD)
            fun max(npc: Npc, spell: ObjType, base: Int): Int =
                deps.maxHit.getSpellMaxHit(player, npc, spell, Spellbook.Standard, base, ATTACK_RATE, usedSunfireRune = false).last
            val treus = spawnNpc(FIELD.translate(-6, 2), npcTypes.values.first { it.internalName == "hauntedmine_boss_ghost" })
            assertEquals(WIND_BOLT * 125 / 100, max(treus, objs.spell_wind_bolt, WIND_BOLT), "wind bolt on Treus: +25%")
            assertEquals(FIRE_BOLT, max(treus, objs.spell_fire_bolt, FIRE_BOLT), "fire bolt on Treus: unchanged")
        }

    private companion object {
        val FIELD = CoordGrid(6400, 6400)
        /** Wiki "Fire Bolt" 12, "Water Bolt" 10, "Wind Bolt" 9. */
        const val FIRE_BOLT = 12
        const val WATER_BOLT = 10
        const val WIND_BOLT = 9
        const val ATTACK_RATE = 5
    }
}
