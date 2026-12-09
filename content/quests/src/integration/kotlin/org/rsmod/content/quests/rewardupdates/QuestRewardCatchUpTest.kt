package org.rsmod.content.quests.rewardupdates

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.princeali.PrinceAliRescue.Companion.PRINCE_ALI_RESCUE
import org.rsmod.content.quests.romeojuliet.RomeoAndJuliet.Companion.ROMEO_AND_JULIET
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType

/**
 * One-time login catch-up for the 3 Nov 2026 quest reward updates (Ryan 2026-12-08): a quest that
 * was complete before the update grants its new reward once at login, never again after a relog
 * (saved through the production pipelines), nothing for a quest that isn't complete, and items go
 * to the bank when the inventory is full.
 */
class QuestRewardCatchUpTest {
    @Test
    fun GameTestState.`a completed quest grants its update once and not again after a relog`() =
        runGameTest(QuestRewardCatchUpScript::class) {
            player.clearInv()
            player.setQuestState(PRINCE_ALI_RESCUE, PRINCE_ALI_RESCUE.complete)
            player.setQuestState(ROMEO_AND_JULIET, ROMEO_AND_JULIET.complete)
            player.setQuestState(DEMON_SLAYER, DEMON_SLAYER.complete)
            val smithing = player.statMap.getXP(stats.smithing)
            val crafting = player.statMap.getXP(stats.crafting)

            login()
            assertEquals(smithing + 500, player.statMap.getXP(stats.smithing))
            assertEquals(crafting + 500, player.statMap.getXP(stats.crafting))
            assertEquals(1, player.inv.count(obj("randj_lamp")))
            assertEquals(2, player.inv.count(obj("demon_slayer_lamp")))

            relog()
            login()
            assertEquals(smithing + 500, player.statMap.getXP(stats.smithing))
            assertEquals(1, player.inv.count(obj("randj_lamp")))
            assertEquals(2, player.inv.count(obj("demon_slayer_lamp")))
            assertEquals(0, bankCount(obj("randj_lamp")))
        }

    @Test
    fun GameTestState.`a quest that isn't complete grants nothing`() =
        runGameTest(QuestRewardCatchUpScript::class) {
            player.clearInv()
            player.setQuestState(ROMEO_AND_JULIET, ROMEO_AND_JULIET.complete - 1)
            val smithing = player.statMap.getXP(stats.smithing)

            login()
            assertEquals(0, player.inv.count(obj("randj_lamp")))
            assertEquals(0, bankCount(obj("randj_lamp")))
            assertEquals(smithing, player.statMap.getXP(stats.smithing))
        }

    @Test
    fun GameTestState.`a full inventory sends the lamps to the bank`() =
        runGameTest(QuestRewardCatchUpScript::class) {
            player.clearInv()
            val filler = obj("bronze_dagger")
            for (slot in 0 until player.inv.size) player.inv[slot] = InvObj(filler)
            player.setQuestState(DEMON_SLAYER, DEMON_SLAYER.complete)

            login()
            assertEquals(0, player.inv.count(obj("demon_slayer_lamp")))
            assertEquals(2, bankCount(obj("demon_slayer_lamp")))
            assertEquals(player.inv.size, player.inv.count(filler))
        }

    private fun GameTestScope.login() {
        eventBus.publish(SessionStateEvent.Login(player))
        advance(ticks = 1)
    }

    /** The bank inventory (absent until something is put in it). */
    private fun GameTestScope.bankCount(obj: UnpackedObjType): Int =
        player.invMap.values.firstOrNull { it.type.id == invs.bank.id }?.count(obj) ?: 0

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType {
        it.internalName == name
    }
}
