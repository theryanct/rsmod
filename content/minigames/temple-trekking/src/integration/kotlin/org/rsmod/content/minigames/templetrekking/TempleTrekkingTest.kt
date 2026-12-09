package org.rsmod.content.minigames.templetrekking

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.minigames.templetrekking.TempleTrekkingScript.Token
import org.rsmod.game.inv.InvObj

/**
 * Temple Trekking, minimal: a trek is a token (+ the hard diary), the token a free reward, tomes
 * xp.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TempleTrekkingTest {
    class Deps
    @Inject
    constructor(val script: TempleTrekkingScript, val diaries: AchievementDiaries)

    @Test
    fun GameTestState.`a hard companion's trek gives the route's token and the diary`() =
        runInjectedGameTest(Deps::class, null, TempleTrekkingScript::class) { deps ->
            player.clearInv()
            val rolayne = TempleTrekkingScript.COMPANIONS.first { it.name == "Rolayne Twickit" }
            player.withProtectedAccess { deps.script.run { reward(rolayne, Token.RED) } }
            assertEquals(1, player.inv.count(obj("templetrek_red_token")))
            assertTrue(deps.diaries.isDone(player, DiaryTask.MorytaniaTempleTrek)) {
                "diary not credited"
            }
        }

    @Test
    fun GameTestState.`an easy companion's trek doesn't credit the hard diary`() =
        runInjectedGameTest(Deps::class, null, TempleTrekkingScript::class) { deps ->
            player.clearInv()
            val fyiona = TempleTrekkingScript.COMPANIONS.first { it.name == "Fyiona Fray" }
            player.withProtectedAccess { deps.script.run { reward(fyiona, Token.BLUE) } }
            assertEquals(1, player.inv.count(obj("templetrek_blue_token")))
            assertFalse(deps.diaries.isDone(player, DiaryTask.MorytaniaTempleTrek)) {
                "easy trek credited"
            }
        }

    @Test
    fun GameTestState.`a red token buys the top silver reward`() =
        runInjectedGameTest(Deps::class, null, TempleTrekkingScript::class) { deps ->
            player.clearInv()
            player.inv[0] = InvObj(obj("templetrek_red_token"))
            player.withProtectedAccess { deps.script.run { claim(Token.RED, SILVER) } }
            assertEquals(0, player.inv.count(obj("templetrek_red_token")))
            assertEquals(150, player.inv.count(obj("cert_silver_bar")))
        }

    @Test
    fun GameTestState.`a token buys the lumberjack outfit`() =
        runInjectedGameTest(Deps::class, null, TempleTrekkingScript::class) { deps ->
            player.clearInv()
            player.inv[0] = InvObj(obj("templetrek_blue_token"))
            player.withProtectedAccess { deps.script.run { claim(Token.BLUE, OUTFIT) } }
            for (piece in listOf("hat", "top", "legs", "boots")) {
                assertEquals(1, player.inv.count(obj("ramble_lumberjack_$piece"))) {
                    "no lumberjack $piece"
                }
            }
            assertEquals(0, player.inv.count(obj("templetrek_blue_token")))
        }

    @Test
    fun GameTestState.`a red tome reads for level 3 xp`() =
        runInjectedGameTest(Deps::class, null, TempleTrekkingScript::class) { deps ->
            player.clearInv()
            val tome =
                TempleTrekkingScript.TOMES.first { it.level == 3 && it.stat() == stats.agility }
            player.inv[0] = InvObj(obj("templetrek_tome_agility_level_3"))
            val before = player.statMap.getXP(stats.agility)
            player.withProtectedAccess { deps.script.run { read(tome) } }
            val gained = player.statMap.getXP(stats.agility) - before
            assertTrue(gained >= 4015) { "tome gave $gained xp" }
            assertEquals(0, player.inv.count(obj("templetrek_tome_agility_level_3")))
        }

    /** Unlock gate: no trek until In Aid of the Myreque is complete (stage 430). */
    @Test
    fun GameTestState.`treks need in aid of the myreque`() =
        runInjectedGameTest(Deps::class, null, TempleTrekkingScript::class) { deps ->
            assertFalse(deps.script.trekUnlocked(player)) { "refused before the quest" }
            val quest = cacheTypes.varbits.types.values.first { it.internalName == "myreque_2_quest" }
            VarPlayerIntMapSetter.set(player, quest, 430)
            assertTrue(deps.script.trekUnlocked(player)) { "allowed after the quest" }
        }

    private fun GameTestScope.obj(name: String) = firstObjType { it.internalName == name }

    private companion object {
        /** claim() picks: 1 the lumberjack outfit, 4 silver bars (the menu's values). */
        const val OUTFIT = 1
        const val SILVER = 4
    }
}
