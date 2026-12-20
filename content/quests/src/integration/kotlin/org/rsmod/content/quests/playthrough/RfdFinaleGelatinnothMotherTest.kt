package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.beat
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.recipefordisaster.finale.GelatinnothMother
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * The Gelatinnoth Mother. The four bosses before her are set as beaten at the start of every test in the
 * arena.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleGelatinnothMotherTest {
    class Deps @Inject constructor(val modifier: NpcHitModifier)

    /** One way to hurt her: the kind of hit and, for a spell, which. */
    private class Attack(val name: String, val type: HitType, val spell: String? = null)

    /** With a whip only: she can fall in her orange form alone, so this is also a kill in a changed form. */
    @Test
    fun GameTestState.`a whip beats her while she is orange, and the culinaromancer is next`() =
        finale(GelatinnothMother::class) {
            combat = true
            readyForFinale(beaten = 4)
            enterArena()
            beat("hundred_minion5_air", maxTicks = 4000)
            expectVarbit("hundred_minionskilled_tally", 5)
            idle(3)
            expectNpc("hundred_culinaromancer_final", near = RfdFinale.BOSS_POST, radius = 10)
            expectNotOnFloor("bones", near = RfdFinale.BOSS_POST, radius = 14)
        }

    @Test
    fun GameTestState.`each of her attacks is one ranged and one magic hit of up to 20`() =
        FinaleHits.recorded { hits ->
            finale(GelatinnothMother::class) {
                combat = true
                readyForFinale(beaten = 4)
                enterArena()
                // 100 attacks: about 1 in 4 of her ranged hits lands on this player.
                endure(400)
                server("as many of each, and nothing else") {
                    val ranged = hits.of(HitType.Ranged)
                    val magic = hits.of(HitType.Magic)
                    assertTrue(ranged.size >= 90 && ranged.size == magic.size, "${ranged.size} ranged, ${magic.size} magic")
                    assertEquals(ranged.size + magic.size, hits.all.size, "${hits.all}")
                    // Her magic level is 1, so her magic hardly ever lands on this player: no lower bound.
                    assertTrue(ranged.max() in 10..20 && magic.max() <= 20, "ranged $ranged, magic $magic")
                }
            }
        }

    @Test
    fun GameTestState.`each colour is hurt by its own attack only`() =
        mother { deps ->
            for (colour in ORDER) {
                val npc = spawn("hundred_minion5_$colour")
                for ((hurts, attack) in ATTACKS) {
                    val before = npc.hitpoints
                    val spell = attack.spell?.let { name -> objTypes.values.first { it.internalName == name } }
                    npc.queueHit(player, 1, attack.type, HIT, deps.modifier, sourceSecondary = spell)
                    advance(ticks = 2)
                    val expected = if (hurts == colour) HIT else 0
                    assertEquals(expected, before - npc.hitpoints, "${attack.name} on the $colour form")
                }
            }
        }

    @Test
    fun GameTestState.`she changes colour every 30 ticks in the wiki's order`() =
        mother {
            val npc = spawn("hundred_minion5_air")
            val seen = mutableListOf(npc.visType.internalName to 0)
            for (tick in 1..6 * 30) {
                advance(ticks = 1)
                val now = npc.visType.internalName
                if (now != seen.last().first) seen += now to tick
            }
            assertEquals((ORDER + ORDER.first()).map { "hundred_minion5_$it" }, seen.map { it.first })
            assertEquals(List(6) { 30 }, seen.zipWithNext { a, b -> b.second - a.second }, "ticks between colours")
        }

    /** Wiki: she "will switch colours after a certain amount of damage/hits is dealt". Authored: after 60. */
    @Test
    fun GameTestState.`enough damage changes her colour early, and the next one gets its full time`() =
        mother { deps ->
            val npc = spawn("hundred_minion5_air")
            val strike = objTypes.values.first { it.internalName == "01_wind_strike" }
            fun hit(damage: Int) {
                npc.queueHit(player, 1, HitType.Magic, damage, deps.modifier, sourceSecondary = strike)
                advance(ticks = 2)
            }
            advance(ticks = 10)
            hit(59)
            assertEquals("hundred_minion5_air", npc.visType.internalName, "after 59 damage")
            hit(1)
            assertEquals("hundred_minion5_water", npc.visType.internalName, "after 60 damage")
            advance(ticks = 26)
            assertEquals("hundred_minion5_water", npc.visType.internalName, "the blue form's time isn't up")
            advance(ticks = 6)
            assertEquals("hundred_minion5_melee", npc.visType.internalName, "the blue form's time is up")
        }

    private fun GameTestState.mother(block: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(
            Deps::class,
            StrictScripts.childModule(all = false, extra = CombatScripts.MODULES),
            NpcHitScript::class,
            GelatinnothMother::class,
        ) { deps ->
            block(deps)
        }

    private fun GameTestScope.spawn(name: String): Npc {
        allocZoneCollision(SPOT)
        player.placeAt(SPOT.translate(4, 0))
        val npc = spawnNpc(SPOT, npcTypes.values.first { it.internalName == name })
        // A fresh npc's regenClock is 0 (NpcExactKillTest): stop regen healing between hits.
        npc.regenClock = Int.MAX_VALUE
        return npc
    }

    private companion object {
        val SPOT = CoordGrid(0, 50, 50, 10, 10)
        const val HIT = 5
        /** Wiki "Gelatinnoth Mother": white, blue, orange, brown, red, green. */
        val ORDER = listOf("air", "water", "melee", "earth", "fire", "ranged")
        /** The form each attack hurts; null for one that hurts none. */
        val ATTACKS =
            listOf(
                "air" to Attack("Wind Strike", HitType.Magic, "01_wind_strike"),
                "air" to Attack("Wind Surge", HitType.Magic, "81_wind_surge"),
                "water" to Attack("Water Wave", HitType.Magic, "65_water_wave"),
                "earth" to Attack("Earth Bolt", HitType.Magic, "29_earth_bolt"),
                "fire" to Attack("Fire Blast", HitType.Magic, "59_fire_blast"),
                "melee" to Attack("melee", HitType.Melee),
                "ranged" to Attack("ranged", HitType.Ranged),
                null to Attack("Magic Dart", HitType.Magic, "50_magic_dart"),
                null to Attack("recoil or poison", HitType.Typeless),
            )
    }
}
