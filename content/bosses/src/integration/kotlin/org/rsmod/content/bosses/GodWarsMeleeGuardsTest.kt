package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.combat.formulas.MaxHitFormulae
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.map.CoordGrid

/**
 * The four generals' melee bodyguards as the game has them (the cache's hitpoints, the NvP melee max hit against a
 * player with no prayer or gear) against their Wiki infoboxes: Sergeant Strongstack (128), Starlight (160), Tstanon
 * Karlak (142) and Flight Kilisa (133) hitpoints, each "max hit = 15". Every difference is named at once.
 */
class GodWarsMeleeGuardsTest {
    class Deps @Inject constructor(val maxHits: MaxHitFormulae)

    @Test
    fun GameTestState.`the four melee bodyguards have the wiki's hitpoints and max hit`() =
        runInjectedGameTest(Deps::class, FightModule) { deps ->
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(AT.translate(dx, dz))
            player.placeAt(AT.translate(0, -2))
            val wrong = ArrayList<String>()
            for ((name, want) in GUARDS) {
                val (hitpoints, maxHit) = want
                val npc = spawnNpc(AT, npcTypes.values.first { it.internalName == name })
                if (npc.baseHitpointsLvl != hitpoints) wrong += "$name: hitpoints ${npc.baseHitpointsLvl}, the Wiki's $hitpoints"
                val got = deps.maxHits.getMeleeMaxHit(npc, player, null)
                if (got != maxHit) wrong += "$name: melee max hit $got, the Wiki's $maxHit"
            }
            check(wrong.isEmpty()) { "${wrong.size} differences from the Wiki:\n" + wrong.joinToString("\n") }
        }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        /** Graardor's chamber, level 2: any open tile does. */
        val AT = CoordGrid(2870, 5360, 2)

        /** Internal name -> the Wiki infobox's hitpoints and max hit. */
        val GUARDS =
            mapOf(
                "godwars_sergeant_goblin1" to (128 to 15), // Sergeant Strongstack (2216)
                "godwars_saradomin_unicorn" to (160 to 15), // Starlight (2206)
                "godwars_ancient_greater_demon" to (142 to 15), // Tstanon Karlak (3130)
                "godwars_armadyl_bodyguard_kilisa" to (133 to 15), // Flight Kilisa (3165)
            )
    }
}
