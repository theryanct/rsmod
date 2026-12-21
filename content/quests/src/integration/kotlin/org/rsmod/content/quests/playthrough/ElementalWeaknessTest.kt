package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.combat.formulas.maxhit.magic.PvNMagicMaxHit
import org.rsmod.api.config.refs.objs
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid

/**
 * The quest bosses' elemental weaknesses (Wiki infoboxes: elementalweaknesstype, elementalweaknesspercent) come from the
 * cache enricher's npcs.toml, which the magic max hit already reads (rsmod-backlog#1385). A spell of the weak element hits
 * that much harder; another element, or a boss with no row (Treus Dayth here), is as before.
 */
class ElementalWeaknessTest {
    class Deps @Inject constructor(val maxHit: PvNMagicMaxHit)

    /** Wiki "Ice Troll King": Fire, 35. */
    @Test
    fun GameTestState.`a fire spell hits the Ice Troll King 35 percent harder, a water spell doesn't`() =
        runInjectedGameTest(Deps::class) { deps ->
            val king = field("fris_troll_king_true")
            val plain = spawnNpc(FIELD.translate(-4, 0), npcTypes.values.first { it.internalName == NO_WEAKNESS })
            // Without a weakness: the base (no gear, no bonus).
            assertEquals(FIRE_BOLT, max(deps, plain, objs.spell_fire_bolt, FIRE_BOLT), "fire bolt on a boss with no weakness")
            assertEquals(WATER_BOLT, max(deps, plain, objs.spell_water_bolt, WATER_BOLT), "water bolt on a boss with no weakness")
            assertEquals(FIRE_BOLT * 135 / 100, max(deps, king, objs.spell_fire_bolt, FIRE_BOLT), "fire bolt on the King: +35%")
            assertEquals(WATER_BOLT, max(deps, king, objs.spell_water_bolt, WATER_BOLT), "water bolt on the King: unchanged")
        }

    /** Wiki "Giant Scarab": Fire, 50. */
    @Test
    fun GameTestState.`a fire spell hits the Giant Scarab 50 percent harder, a water spell doesn't`() =
        runInjectedGameTest(Deps::class) { deps ->
            val scarab = field("contact_scarab_boss")
            assertEquals(FIRE_BOLT * 150 / 100, max(deps, scarab, objs.spell_fire_bolt, FIRE_BOLT), "fire bolt on the scarab: +50%")
            assertEquals(WATER_BOLT, max(deps, scarab, objs.spell_water_bolt, WATER_BOLT), "water bolt on the scarab: unchanged")
        }

    /** Wiki "Giant Roc": Air, 35. */
    @Test
    fun GameTestState.`a wind spell hits the Giant Roc 35 percent harder, a fire spell doesn't`() =
        runInjectedGameTest(Deps::class) { deps ->
            val roc = field("myarm_giant_roc")
            assertEquals(WIND_BOLT * 135 / 100, max(deps, roc, objs.spell_wind_bolt, WIND_BOLT), "wind bolt on the roc: +35%")
            assertEquals(FIRE_BOLT, max(deps, roc, objs.spell_fire_bolt, FIRE_BOLT), "fire bolt on the roc: unchanged")
        }

    /** The player on an open field, and [npc] a few tiles off. */
    private fun GameTestScope.field(npc: String): Npc {
        for (dx in -8..8 step 8) allocZoneCollision(FIELD.translate(dx, 0))
        player.placeAt(FIELD)
        return spawnNpc(FIELD.translate(2, 2), npcTypes.values.first { it.internalName == npc })
    }

    private fun GameTestScope.max(deps: Deps, npc: Npc, spell: ObjType, base: Int): Int =
        deps.maxHit.getSpellMaxHit(player, npc, spell, Spellbook.Standard, base, ATTACK_RATE, usedSunfireRune = false).last

    private companion object {
        val FIELD = CoordGrid(6400, 6400)
        /** Treus Dayth: a quest boss with no npcs.toml weakness row. */
        const val NO_WEAKNESS = "hauntedmine_boss_ghost"
        /** Wiki "Fire Bolt" 12, "Water Bolt" 10, "Wind Bolt" 9. */
        const val FIRE_BOLT = 12
        const val WATER_BOLT = 10
        const val WIND_BOLT = 9
        const val ATTACK_RATE = 5
    }
}
