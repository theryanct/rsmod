package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestEquipRequirements
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/** Each of the nine [CombatGear] sets can be worn in full at its own levels, gets an attack off, and its food heals. */
@Execution(ExecutionMode.SAME_THREAD)
class CombatGearTest {
    @Test fun GameTestState.`low melee`() = wornAndUsed(CombatGear.LOW_MELEE, HitType.Melee)

    @Test fun GameTestState.`low ranged`() = wornAndUsed(CombatGear.LOW_RANGED, HitType.Ranged)

    @Test fun GameTestState.`low magic`() = wornAndUsed(CombatGear.LOW_MAGIC, HitType.Magic)

    @Test fun GameTestState.`medium melee`() = wornAndUsed(CombatGear.MEDIUM_MELEE, HitType.Melee)

    @Test fun GameTestState.`medium ranged`() = wornAndUsed(CombatGear.MEDIUM_RANGED, HitType.Ranged)

    @Test fun GameTestState.`medium magic`() = wornAndUsed(CombatGear.MEDIUM_MAGIC, HitType.Magic)

    @Test fun GameTestState.`end game melee`() = wornAndUsed(CombatGear.END_GAME_MELEE, HitType.Melee)

    @Test fun GameTestState.`end game ranged`() = wornAndUsed(CombatGear.END_GAME_RANGED, HitType.Ranged)

    @Test fun GameTestState.`end game magic`() = wornAndUsed(CombatGear.END_GAME_MAGIC, HitType.Magic)

    @Test
    fun `no set holds an item that a quest unlocks`() {
        val locked = CombatGear.ALL.flatMap { it.armour + it.weapon }.filter { it in QuestEquipRequirements.questFor }
        assertEquals(emptyList<String>(), locked)
    }

    /** The end game sword at the low levels: the game refuses it, and the test must say which item. */
    @Test
    fun GameTestState.`an item the game refuses fails the test by name`() {
        val tooGood = CombatGear("too good", CombatStats.LOW, weapon = "ghrazi_rapier", armour = emptyList(), food = "lobster")
        val failure =
            assertThrows(PlaythroughFailure::class.java) {
                runPlaythrough(
                    playthrough(IMP_CATCHER, ImpCatcher::class) {
                        combat = true
                        putOn(tooGood)
                    }
                )
            }
        val text = failure.message.orEmpty()
        assertTrue("ghrazi_rapier of 'too good' can't be worn" in text, text)
    }

    @Test fun GameTestState.`a fight step refuses the low magic set`() = fightRefuses(CombatGear.LOW_MAGIC)

    @Test fun GameTestState.`a fight step refuses the medium magic set`() = fightRefuses(CombatGear.MEDIUM_MAGIC)

    @Test fun GameTestState.`a fight step refuses the end game magic set`() = fightRefuses(CombatGear.END_GAME_MAGIC)

    /** The fight step clicks Attack, which would swing the staff; no hit may be sent. */
    private fun GameTestState.fightRefuses(gear: CombatGear) =
        FinaleHits.recorded { hits ->
            val failure =
                assertThrows(PlaythroughFailure::class.java) {
                    runPlaythrough(
                        playthrough(IMP_CATCHER, ImpCatcher::class) {
                            combat = true
                            putOn(gear)
                            fightToDeath("imp", gear.stats, at = IMP_SPAWN)
                        }
                    )
                }
            val text = failure.message.orEmpty()
            assertTrue("the fight step can't cast yet; use the cast step" in text && gear.name in text, text)
            assertTrue(hits.atNpcs.isEmpty(), "hits: ${hits.atNpcs}")
        }

    private fun GameTestState.wornAndUsed(gear: CombatGear, type: HitType) =
        FinaleHits.recorded { hits ->
            runPlaythrough(
                playthrough(IMP_CATCHER, ImpCatcher::class) {
                    combat = true
                    questGates(true)
                    putOn(gear)
                    server("all of it is worn at once") { player ->
                        val worn = player.worn.indices.mapNotNull { player.worn[it]?.id }.toSet()
                        val missing = (gear.armour + gear.weapon + listOfNotNull(gear.ammo)).filter { PlaythroughNames.obj(it) !in worn }
                        assertEquals(emptyList<String>(), missing, "not worn of $gear")
                        player.statMap.setCurrentLevel(stats.hitpoints, HURT)
                    }
                    heldOp(gear.food, "Eat")
                    idle(3)
                    server("the food heals") { assertTrue(it.hitpoints > HURT + 1, "${gear.food}: ${it.hitpoints} health") }
                    val spell = gear.spell
                    if (spell != null) {
                        castOnNpcFrom(spell, "imp", dx = -3, dz = 0)
                        idle(5)
                    } else {
                        fightUntil("imp", "an attack is off", gear.stats, at = IMP_SPAWN, maxTicks = 20) { _, _ -> hits.atNpcs.isNotEmpty() }
                    }
                    server("an attack of its own kind") {
                        assertTrue(hits.atNpcs.any { it.type == type }, "$type hits: ${hits.atNpcs}")
                    }
                }
            )
        }

    private companion object {
        const val HURT: Byte = 5
        /** As PlaythroughCombatTest's. */
        val IMP_SPAWN = CoordGrid(3073, 3250, 0)
    }
}
