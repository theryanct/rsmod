package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.bigchompy.BigChompy
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid

/**
 * The combat bot never loses a fight by itself ([FightWatch]): its ammo, runes and charges don't run out, a setup it can't
 * fight with is named as one, and a fight it does lose says how it went.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FightWatchTest {
    @Test
    fun GameTestState.`one arrow is enough for a whole fight`() =
        withDemon(CombatStats.END_GAME, weapon = "yew_shortbow", ammo = "rune_arrow", arrows = 1) { demon ->
            val said = assertFights { RealFight(this).fight(demon) }
            assertNull(said, "the fight")
            assertTrue(demon.hitpoints <= 0, "he has ${demon.hitpoints} left")
        }

    @Test
    fun GameTestState.`runes and charges are filled up, and nothing is given that the player lacks`() =
        withDemon(CombatStats.END_GAME, weapon = "tots_charged") {
            player.worn[RIGHT_HAND] = player.worn[RIGHT_HAND]!!.copy(vars = 500)
            player.inv[10] = InvObj(obj("chaosrune"), 3)
            player.inv[11] = InvObj(obj("coins"), 3)
            val supplies = EndlessSupplies(this, runes = true)
            player.worn[RIGHT_HAND] = player.worn[RIGHT_HAND]!!.copy(vars = 499)
            supplies.refill()
            assertEquals(500, player.worn[RIGHT_HAND]?.vars, "charges")
            assertEquals(EndlessSupplies.PLENTY, player.inv[10]?.count, "chaos runes")
            assertEquals(3, player.inv[11]?.count, "coins")
            assertNull(player.worn[Wearpos.Quiver.slot], "an empty quiver")
            player.worn[RIGHT_HAND] = null
            supplies.refill()
            assertNull(player.worn[RIGHT_HAND], "a weapon that was knocked away")
        }

    @Test
    fun GameTestState.`no weapon is an error of the setup`() =
        withDemon(CombatStats.MEDIUM, weapon = null) { refused(it, "no weapon in hand") }

    @Test
    fun GameTestState.`a bow without arrows is an error of the setup`() =
        withDemon(CombatStats.MEDIUM, weapon = "yew_shortbow") { refused(it, "no ammo for yew_shortbow") }

    @Test
    fun GameTestState.`a bow with bolts is an error of the setup`() =
        withDemon(CombatStats.MEDIUM, weapon = "yew_shortbow", ammo = "xbows_crossbow_bolts_runite") {
            refused(it, "the wrong ammo, xbows_crossbow_bolts_runite, for yew_shortbow")
        }

    @Test
    fun GameTestState.`no food is an error of the setup`() =
        withDemon(CombatStats.MEDIUM, weapon = "rune_scimitar", sharks = 0) { refused(it, "no shark in the inventory") }

    @Test
    fun GameTestState.`a prayer above the player's level is an error of the setup`() =
        withDemon(CombatStats(attack = 70, strength = 70, defence = 70, hitpoints = 70, ranged = 70, magic = 70, prayer = 10), weapon = "rune_scimitar") {
            refused(it, "protect_from_melee needs level 43 Prayer", pray = "protect_from_melee")
        }

    /** The weapon goes during the fight, as a boss may knock it away. */
    @Test
    fun GameTestState.`a player who stops attacking is an error of the setup, at once`() =
        withDemon(CombatStats.END_GAME, weapon = "yew_shortbow", ammo = "rune_arrow") { demon ->
            demon.baseHitpointsLvl = 5000
            demon.hitpoints = 5000
            var ticks = 0
            val bot =
                RealFight(
                    this,
                    tick = {
                        if (ticks++ == 20) player.worn[Wearpos.Quiver.slot] = null
                        advance()
                    },
                )
            val said = assertFights { bot.fight(demon) }.orEmpty()
            assertTrue(TestSetupError.LABEL in said && "no ammo for yew_shortbow" in said, said)
            assertTrue(ticks in 40..60, "stopped after $ticks ticks: $said")
        }

    /** Nothing of the map is loaded where he stands, so there is no way to him. */
    @Test
    fun GameTestState.`a boss out of reach is an error of the setup`() =
        withDemon(CombatStats.END_GAME, weapon = "rune_scimitar", distance = 40) { refused(it, "can't reach him with rune_scimitar") }

    /** Only an ogre bow hurts a chompy. */
    @Test
    fun GameTestState.`a weapon that can't hurt him is an error of the setup`() =
        onBossField("chompybird", BigChompy::class) { bird ->
            ready(CombatStats.END_GAME, "rune_scimitar", null, 0, sharks = 0)
            val said = assertFights { RealFight(this).fight(bird, harmless = true) }.orEmpty()
            assertTrue("chompybird takes no damage from rune_scimitar: the wrong weapon or style" in said, said)
            assertTrue(TestSetupError.LABEL in said, said)
        }

    @Test
    fun GameTestState.`a lost fight tells both sides in numbers, and isn't called an error of the setup`() =
        withDemon(WEAK, weapon = "bronze_sword", sharks = 1) { demon ->
            val said = assertFights { RealFight(this).fight(demon) }.orEmpty()
            for (part in listOf("the player died", "the player attacked ", "times, hit ", " damage, highest ", "he attacked ", "ate ", "drank ", "prayed for ")) {
                assertTrue(part in said, "'$part' in: $said")
            }
            assertFalse(TestSetupError.LABEL in said, said)
        }

    /** The playthroughs' own fight step has the same watch. */
    @Test
    fun GameTestState.`the fight step shoots on with one arrow, and names a bow without any`() {
        fun fight(arrows: Int) =
            runPlaythrough(
                playthrough(IMP_CATCHER, ImpCatcher::class) {
                    combat = true
                    setCombatStats(CombatStats.LOW)
                    give("yew_shortbow")
                    wear("yew_shortbow")
                    if (arrows > 0) {
                        give("rune_arrow", arrows)
                        wear("rune_arrow")
                    }
                    fightToDeath("imp", CombatStats.LOW, at = IMP_SPAWN, maxTicks = 600)
                }
            )
        fight(arrows = 1)
        val said = assertThrows(PlaythroughFailure::class.java) { fight(arrows = 0) }.message.orEmpty()
        assertTrue(TestSetupError.LABEL in said && "no ammo for yew_shortbow" in said, said)
    }

    /** The fight can't start: the [reason] is named before anybody has hit. */
    private fun GameTestScope.refused(demon: Npc, reason: String, pray: String? = null) {
        val said = assertFights { RealFight(this).fight(demon, pray) }.orEmpty()
        assertTrue(TestSetupError.LABEL in said && reason in said, said)
        assertEquals(demon.baseHitpointsLvl, demon.hitpoints, "his hitpoints")
    }

    /** What [fight] failed with; null: it was won. */
    private fun assertFights(fight: () -> Unit): String? =
        try {
            fight()
            null
        } catch (e: TestSetupError) {
            e.message
        } catch (e: IllegalStateException) {
            e.message
        }

    private fun GameTestState.withDemon(
        levels: CombatStats,
        weapon: String?,
        ammo: String? = null,
        arrows: Int = 100,
        sharks: Int = 15,
        distance: Int = 1,
        block: GameTestScope.(Npc) -> Unit,
    ) =
        onBossField("greater_demon", emptyList(), distance) { demon ->
            ready(levels, weapon, ammo, arrows, sharks)
            block(demon)
        }

    private fun GameTestScope.ready(levels: CombatStats, weapon: String?, ammo: String?, arrows: Int, sharks: Int) {
        for ((stat, level) in levels.levels) {
            player.setBaseLevel(stat, level)
            player.setCurrentLevel(stat, level)
        }
        if (weapon != null) player.worn[RIGHT_HAND] = InvObj(obj(weapon), 1)
        if (ammo != null) player.worn[Wearpos.Quiver.slot] = InvObj(obj(ammo), arrows)
        for (slot in 0 until sharks) player.inv[slot + FOOD_FROM] = InvObj(obj("shark"), 1)
    }

    private fun GameTestScope.obj(name: String) = objTypes.types.getValue(PlaythroughNames.obj(name))

    private companion object {
        val RIGHT_HAND = Wearpos.RightHand.slot

        /** Behind the slots that the tests fill themselves. */
        const val FOOD_FROM = 12
        val WEAK = CombatStats(attack = 1, strength = 1, defence = 1, hitpoints = 10, ranged = 1, magic = 1, prayer = 1)

        /** As PlaythroughCombatTest's. */
        val IMP_SPAWN = CoordGrid(3073, 3250, 0)
    }
}
