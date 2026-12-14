package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.makinghistory.MakingHistory
import org.rsmod.content.quests.npcs.ardougne.StallOwnerRefusals
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * rsmod-backlog#1209. East Ardougne market owners who won't deal with a recent thief; both say
 * "You're the one who stole something from me!" / "Guards guards!" as overheads instead of talking
 * or trading:
 * - Spice seller. Wiki "Spice seller": "He cannot be talked to or traded with for six minutes after
 *   a player has stolen from the spice stall"; Transcript:Spice seller, "Talking or trading after
 *   stealing spice". 6 minutes = 600 ticks of `playtime`.
 * - Erin, the silver merchant. Transcript:Making History, "If the player talks to the silver
 *   merchant after stealing from his stall"; no duration of his own, so the Wiki "Stall" page's 20
 *   minutes (2000 ticks of `playtime`).
 *
 * `playtime` only counts while logged in, so a relog doesn't clear the memory (Wiki "Silk
 * merchant": "Logging out will not reset the duration"). Direct GameTestState tests: the refusal is
 * overhead text, which the playthrough runner can't see, so each owner's npc info is swapped for a
 * [SayRecorder].
 */
// Isolated: QuestTalk and ShopGates are JVM-global registries.
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StallOwnerRefusalTest {
    @Test
    fun GameTestState.`after a spice stall theft the spice seller refuses talk and trade, even after a relog`() {
        resetQuestTalk()
        runGameTest(*SCRIPTS) {
            val seller = setUp(SPICE_SELLER)
            steal("spicethiefstall", SPICE_STALL)
            relog()
            assertRefuses(seller, TALK)
            assertRefuses(seller, TRADE)
        }
    }

    @Test
    fun GameTestState.`six minutes of playtime after a spice stall theft the spice seller talks and trades again`() {
        resetQuestTalk()
        runGameTest(*SCRIPTS) {
            val seller = setUp(SPICE_SELLER)
            steal("spicethiefstall", SPICE_STALL)
            val playtime = player.vars[varps.playtime]
            assertEquals(playtime + SPICE_TICKS, player.vars[varp("spice_stall_thief_until")], "6 minutes = 600 ticks")
            // One tick short of 600: still refused (setVarp: no MapClockScript ticks it here).
            player.setVarp(varps.playtime, playtime + SPICE_TICKS - 1)
            assertRefuses(seller, TALK)
            player.setVarp(varps.playtime, playtime + SPICE_TICKS)
            // Transcript:Spice seller, standard dialogue: "Are you interested in buying or selling spice?"
            assertOpens(seller, TALK)
            assertOpens(seller, TRADE)
        }
    }

    @Test
    fun GameTestState.`after a silver stall theft the silver merchant refuses talk and trade, even after a relog`() {
        resetQuestTalk()
        runGameTest(*SCRIPTS) {
            val erin = setUp(ERIN)
            // Making History started: his quest conversation would otherwise run.
            player.setQuestState(MakingHistory.MAKING_HISTORY, MakingHistory.STARTED)
            steal("silverthiefstall", SILVER_STALL)
            relog()
            assertRefuses(erin, TALK)
            assertRefuses(erin, TRADE)
        }
    }

    @Test
    fun GameTestState.`twenty minutes of playtime after a silver stall theft the silver merchant talks and trades again`() {
        resetQuestTalk()
        runGameTest(*SCRIPTS) {
            val erin = setUp(ERIN)
            player.setQuestState(MakingHistory.MAKING_HISTORY, MakingHistory.STARTED)
            steal("silverthiefstall", SILVER_STALL)
            val playtime = player.vars[varps.playtime]
            assertEquals(playtime + SILVER_TICKS, player.vars[varp("silver_stall_thief_until")], "20 minutes = 2000 ticks")
            player.setVarp(varps.playtime, playtime + SILVER_TICKS - 1)
            assertRefuses(erin, TALK)
            player.setVarp(varps.playtime, playtime + SILVER_TICKS)
            // Making History's "Talking to Erin" conversation.
            assertOpens(erin, TALK)
            assertOpens(erin, TRADE)
        }
    }

    @Test
    fun GameTestState.`other stalls do not trigger an owner, nor does the kourend castle silver stall`() {
        resetQuestTalk()
        runGameTest(*SCRIPTS) {
            val erin = setUp(ERIN)
            val seller = spawnOwner(SPICE_SELLER)
            player.setQuestState(MakingHistory.MAKING_HISTORY, MakingHistory.STARTED)
            // Each owner remembers only his own stall.
            steal("spicethiefstall", SPICE_STALL)
            val spiceUntil = player.vars[varp("spice_stall_thief_until")]
            assertEquals(0, player.vars[varp("silver_stall_thief_until")], "Erin's timer set by the spice stall")
            // Kourend Castle's silver stall shares the loc id but isn't Erin's.
            steal("silverthiefstall", KOUREND_SILVER_STALL)
            assertEquals(0, player.vars[varp("silver_stall_thief_until")], "Erin's timer set by the Kourend stall")
            steal("cakethiefstall", SILVER_STALL)
            assertEquals(0, player.vars[varp("silver_stall_thief_until")], "Erin's timer set by the cake stall")
            assertEquals(spiceUntil, player.vars[varp("spice_stall_thief_until")], "spice timer moved by another stall")
            assertOpens(erin, TALK)
            assertOpens(erin, TRADE)
            // The spice seller still remembers his own stall's theft.
            assertRefuses(seller, TRADE)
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

    private class Owner(val name: String, val at: CoordGrid)

    private fun GameTestScope.setUp(owner: Owner): Npc {
        for (tile in listOf(SPICE_STALL, SILVER_STALL, PLAYER, owner.at)) allocZoneCollision(tile)
        player.setFeature(Feature.AutoRepeatThieving, false)
        player.setFeature(Feature.NotedGathering, false)
        player.stats[stats.thieving] = 99
        player.teleport(PLAYER)
        player.clearInv()
        return spawnOwner(owner)
    }

    private fun GameTestScope.spawnOwner(owner: Owner): Npc {
        allocZoneCollision(owner.at)
        val type = npcTypes.values.first { it.internalName == owner.name }
        val npc = spawnNpc(owner.at, type)
        npc.infoProtocol = SayRecorder()
        return npc
    }

    /** One theft from a [loc] stall placed at [at], from the tile west of it. */
    private fun GameTestScope.steal(loc: String, at: CoordGrid) {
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
        player.clearInv()
        player.teleport(PLAYER)
    }

    /** [label] ("Talk-to" / "Trade") on [npc] gives the two refusal overheads and nothing else. */
    private fun GameTestScope.assertRefuses(npc: Npc, label: String) {
        val recorder = npc.infoProtocol as SayRecorder
        recorder.said.clear()
        op(npc, label)
        advanceUntil({ recorder.said.size >= 2 }, timeoutTicks = TALK_TICKS) {
            "${npc.type.internalName} $label: no refusal overheads; said=${recorder.said}"
        }
        assertEquals(REFUSAL, recorder.said)
        assertTrue(player.ui.modals.isEmpty()) { "${npc.type.internalName} $label opened ${player.ui.modals}" }
    }

    /** [label] on [npc] opens his conversation / shop, with no refusal. */
    private fun GameTestScope.assertOpens(npc: Npc, label: String) {
        val recorder = npc.infoProtocol as SayRecorder
        recorder.said.clear()
        op(npc, label)
        advanceUntil({ player.ui.modals.isNotEmpty() }, timeoutTicks = TALK_TICKS) {
            "${npc.type.internalName} $label: nothing opened; said=${recorder.said}"
        }
        assertTrue(recorder.said.isEmpty()) { "${npc.type.internalName} $label still refused: ${recorder.said}" }
    }

    private fun GameTestScope.op(npc: Npc, label: String) {
        if (player.ui.modals.isNotEmpty()) player.ifClose()
        when (npc.type.op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1) {
            1 -> player.opNpc1(npc)
            2 -> player.opNpc2(npc)
            3 -> player.opNpc3(npc)
            4 -> player.opNpc4(npc)
            5 -> player.opNpc5(npc)
            else -> error("${npc.type.internalName} has no $label")
        }
    }

    private fun GameTestState.varp(name: String) = cacheTypes.varps.values.first { it.internalName == name }

    private companion object {
        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(Thieving::class, GenericShopsScript::class, MakingHistory::class, StallOwnerRefusals::class)

        val REFUSAL = listOf("You're the one who stole something from me!", "Guards guards!")
        const val TALK = "Talk-to"
        const val TRADE = "Trade"

        /** Wiki "Spice seller": six minutes = 360 s / 0.6 s per tick. */
        const val SPICE_TICKS = 600

        /** Wiki "Stall": 20 minutes = 1200 s / 0.6 s per tick. */
        const val SILVER_TICKS = 2000
        const val TALK_TICKS = 12
        const val STEAL_TICKS = 6

        /** Wiki "Spice stall" / "Silver stall" (East Ardougne market); the test map is empty. */
        val SPICE_STALL = CoordGrid(2658, 3297, 0)
        val SILVER_STALL = CoordGrid(2657, 3314, 0)
        val PLAYER = CoordGrid(2655, 3305, 0)

        /** Wiki "Silver stall": the Kourend Castle courtyard stall (x 1626, y 3664). */
        val KOUREND_SILVER_STALL = CoordGrid(1626, 3664, 0)

        val SPICE_SELLER = Owner("spice_merchant", CoordGrid(2655, 3303, 0))
        val ERIN = Owner("silver_merchant_ardougne", CoordGrid(2655, 3307, 0))
    }
}
