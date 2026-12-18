package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.diaries.ArdougneEasyScript
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid

/**
 * rsmod-backlog#886. Wiki "Silk merchant": "Silk cannot be sold to him by players who recently
 * stole from his stall"; "The silk merchant will remember thieves for 10 minutes since last
 * stealing from the silk stall. Logging out will not reset the duration". Transcript:Silk
 * merchant, "Overhead dialogue when the player has recently stolen silk": "You're the one who
 * stole something from me!" / "Guards guards!". 10 minutes = 1000 ticks of `playtime`.
 *
 * Direct GameTestState tests (not the playthrough DSL): his refusal is overhead text, which the
 * runner can't see, so the merchant's npc info is swapped for a [SayRecorder].
 */
@Execution(ExecutionMode.SAME_THREAD)
class SilkMerchantRefusalTest {
    @Test
    fun GameTestState.`after a silk stall theft the merchant refuses with the Wiki overheads, even after a relog`() {
        resetQuestTalk()
        runGameTest(Thieving::class, ArdougneEasyScript::class) {
            val merchant = setUp()
            steal("silkthiefstall")
            assertEquals(1, player.inv.count(objType("silk")), "the theft gave one silk")
            // The Wiki: logging out doesn't reset it (a saved varp).
            relog()
            val recorder = merchant.infoProtocol as SayRecorder
            talk(merchant)
            advanceUntil({ recorder.said.size >= 2 }, timeoutTicks = TALK_TICKS) {
                "no refusal overheads; said=${recorder.said}"
            }
            assertEquals(REFUSAL, recorder.said)
            assertTrue(player.ui.modals.isEmpty()) { "a conversation opened: ${player.ui.modals}" }
            assertEquals(1, player.inv.count(objType("silk")), "the silk wasn't sold")
            assertEquals(0, player.inv.count(objType("coins")), "no coins")
        }
    }

    @Test
    fun GameTestState.`ten minutes of playtime after the theft he trades again`() {
        resetQuestTalk()
        runGameTest(Thieving::class, ArdougneEasyScript::class) {
            val merchant = setUp()
            val recorder = merchant.infoProtocol as SayRecorder
            steal("silkthiefstall")
            val playtime = player.vars[varps.playtime]
            assertEquals(playtime + MEMORY_TICKS, player.vars[varp("silk_stall_thief_until")], "10 minutes = 1000 ticks")
            talk(merchant)
            advanceUntil({ recorder.said.size >= 2 }, timeoutTicks = TALK_TICKS) {
                "no refusal right after the theft; said=${recorder.said}"
            }
            assertTrue(player.ui.modals.isEmpty()) { "a conversation opened while refused" }
            // One tick short of 1000: still refused (setVarp: no MapClockScript ticks it here).
            player.setVarp(varps.playtime, playtime + MEMORY_TICKS - 1)
            recorder.said.clear()
            talk(merchant)
            advanceUntil({ recorder.said.size >= 2 }, timeoutTicks = TALK_TICKS) {
                "no refusal at 999 ticks; said=${recorder.said}"
            }
            // 1000 ticks (10 minutes) after the theft: his silk conversation opens.
            player.setVarp(varps.playtime, playtime + MEMORY_TICKS)
            recorder.said.clear()
            talk(merchant)
            advanceUntil({ player.ui.modals.isNotEmpty() }, timeoutTicks = TALK_TICKS) {
                "no conversation 10 minutes after the theft; said=${recorder.said}"
            }
            assertTrue(recorder.said.isEmpty()) { "still refused: ${recorder.said}" }
        }
    }

    @Test
    fun GameTestState.`with no Ardougne silk theft he is normal, even after robbing the cake and Kourend silk stalls`() {
        resetQuestTalk()
        runGameTest(Thieving::class, ArdougneEasyScript::class) {
            val merchant = setUp()
            val recorder = merchant.infoProtocol as SayRecorder
            // The cake stall isn't his: no timer.
            steal("cakethiefstall")
            assertEquals(0, player.vars[varp("silk_stall_thief_until")], "timer set by another stall")
            // Kourend Castle's silk stall shares the loc id but isn't his stall: no timer either.
            steal("silkthiefstall", at = KOUREND_STALL)
            assertEquals(1, player.inv.count(objType("silk")), "the Kourend theft gave one silk")
            assertEquals(0, player.vars[varp("silk_stall_thief_until")], "timer set by the Kourend stall")
            player.teleport(PLAYER)
            talk(merchant)
            advanceUntil({ player.ui.modals.isNotEmpty() }, timeoutTicks = TALK_TICKS) {
                "no conversation without a silk theft; said=${recorder.said}"
            }
            assertTrue(recorder.said.isEmpty()) { "refused without a silk theft: ${recorder.said}" }
        }
    }

    /** Records the npc's overhead text (live: the client shows it; tests: no-op otherwise). */
    private class SayRecorder : NpcInfoProtocol by NoopNpcInfo {
        val said = ArrayList<String>()

        override fun setSay(text: String) {
            said += text
        }

        override fun isActive(): Boolean = true
    }

    private fun GameTestScope.setUp(): Npc {
        for (tile in listOf(STALL, PLAYER, MERCHANT)) allocZoneCollision(tile)
        player.setFeature(Feature.AutoRepeatThieving, false)
        player.setFeature(Feature.NotedGathering, false)
        player.stats[stats.thieving] = 99
        player.teleport(PLAYER)
        player.clearInv()
        val type = npcTypes.values.first { it.internalName == "silk_merchant" }
        val merchant = spawnNpc(MERCHANT, type)
        merchant.infoProtocol = SayRecorder()
        return merchant
    }

    /** One theft from a [loc] stall placed at [at], from the tile west of it. */
    private fun GameTestScope.steal(loc: String, at: CoordGrid = STALL) {
        val type = findLocTypes { it.internalName == loc }.first()
        val op = type.op.indexOfFirst { it?.lowercase()?.replace('-', ' ')?.trim() == "steal from" } + 1
        assertTrue(op in 1..5) { "$loc: steal op slot $op" }
        allocZoneCollision(at)
        allocZoneCollision(at.translateX(-1))
        val stall = placeMapLoc(at, type)
        player.teleport(at.translateX(-1))
        val before = player.inv.objs.count { it != null }
        when (op) {
            1 -> player.opLoc1(stall)
            2 -> player.opLoc2(stall)
            3 -> player.opLoc3(stall)
            4 -> player.opLoc4(stall)
            else -> player.opLoc5(stall)
        }
        advanceUntil({ player.inv.objs.count { it != null } > before }, timeoutTicks = STEAL_TICKS) {
            "$loc: nothing stolen"
        }
    }

    private fun GameTestScope.talk(npc: Npc) {
        if (player.ui.modals.isNotEmpty()) player.ifClose()
        when (npc.type.op.indexOfFirst { it.equals("Talk-to", ignoreCase = true) } + 1) {
            1 -> player.opNpc1(npc)
            2 -> player.opNpc2(npc)
            3 -> player.opNpc3(npc)
            4 -> player.opNpc4(npc)
            5 -> player.opNpc5(npc)
            else -> error("silk_merchant has no Talk-to")
        }
    }

    private fun GameTestScope.objType(name: String) = firstObjType { it.internalName == name }

    private fun GameTestState.varp(name: String) = cacheTypes.varps.values.first { it.internalName == name }

    private companion object {
        val REFUSAL = listOf("You're the one who stole something from me!", "Guards guards!")

        /** Wiki: 10 minutes = 600 s / 0.6 s per tick. */
        const val MEMORY_TICKS = 1000
        const val TALK_TICKS = 12
        const val STEAL_TICKS = 6

        /** East Ardougne market (the south-west silk stall's area); the test map is empty. */
        val STALL = CoordGrid(2656, 3302, 0)
        val PLAYER = CoordGrid(2655, 3302, 0)
        val MERCHANT = CoordGrid(2655, 3299, 0)

        /** Wiki "Silk stall": the Kourend Castle courtyard stall (x 1626, y 3681). */
        val KOUREND_STALL = CoordGrid(1626, 3681, 0)
    }
}
