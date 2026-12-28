package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.interfaces.IfSetText
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.player.input.ResumePauseButtonInput
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.npcs.mythsguild.MythsGuildNpcTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.stat.PlayerStatMap
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid

/**
 * Ellen's combat training (rsmod-backlog#1578, MythsGuildNpcTalk): Dragon Slayer II's four claims of 25,000 xp on the
 * cache's varbit ds2_combat_training. A direct game test, not a playthrough: her skill picker stays open between
 * claims, so the playthrough steps never see the player idle. Each wait (chat, menu, picker) is answered as the client
 * would, with the button and sub the script waits for. MythsGuildTest covers her talk before the quest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EllenTrainingTest {
    /**
     * The mask holds on the server: Fishing sent anyway gives nothing and uses no claim. A claim adds one and the xp
     * together. A logout with the picker reopened, or at the Yes/No, neither loses nor doubles one.
     */
    @Test
    fun GameTestState.`a claim counts once with its xp, a non-combat skill is refused, a logout keeps it`() =
        runGameTest(MythsGuildNpcTalk::class) {
            val claims = claims()
            val picker = picker()
            val ellen = setUp()
            assertEquals(0, player.vars[claims])
            val attack = player.statMap.getXP(stats.attack)
            val fishing = player.statMap.getXP(stats.fishing)

            askForTraining(ellen)
            press(picker, FISHING_SUB, "the picker")
            assertHeard("I'll be here if you change your mind.")
            assertEquals(0, player.vars[claims])
            assertEquals(fishing, player.statMap.getXP(stats.fishing))
            press(components.chat_left_pbutton, -1, "Ellen's 'I'll be here'")

            askForTraining(ellen)
            press(picker, ATTACK_SUB, "the picker")
            press(components.chatmenu_pbutton, YES, "the Yes/No")
            assertEquals(1, player.vars[claims])
            assertOneClaim(player, stats.attack, attack)
            awaitPause("the picker, open again for the next claim")

            // A logout with the picker open again: the one claim stays.
            relog()
            assertEquals(1, player.vars[claims])
            assertOneClaim(player, stats.attack, attack)

            // A logout at the Yes/No: no claim, no xp.
            askForTraining(ellen)
            press(picker, ATTACK_SUB, "the picker")
            awaitPause("the Yes/No")
            relog()
            assertEquals(1, player.vars[claims])
            assertOneClaim(player, stats.attack, attack)
        }

    @Test
    fun GameTestState.`the fourth claim ends the training with her wiki lines`() =
        runGameTest(MythsGuildNpcTalk::class) {
            val claims = claims()
            val picker = picker()
            val ellen = setUp()
            assertEquals(0, player.vars[claims])
            player.setVarBit(claims, 3)
            val attack = player.statMap.getXP(stats.attack)

            askForTraining(ellen)
            press(picker, ATTACK_SUB, "the picker")
            client.clear()
            press(components.chatmenu_pbutton, YES, "the Yes/No")
            assertEquals(4, player.vars[claims])
            assertOneClaim(player, stats.attack, attack)
            assertHeard("That's all the training I can give you. I hope you find it useful.")
            press(components.chat_left_pbutton, -1, "Ellen's last line")
            advance(ticks = 2)

            client.clear()
            player.opNpc1(ellen)
            awaitPause("Ellen's greeting")
            assertHeard("Hello again. I'm afraid I've given you all the training I can.")
            press(components.chat_left_pbutton, -1, "Ellen's greeting")
            assertEquals(4, player.vars[claims])
            assertOneClaim(player, stats.attack, attack)
        }

    /** A skill at 200M xp would gain nothing: it is refused and the picker opens again, the claim kept. */
    @Test
    fun GameTestState.`a skill at 200m xp is refused without using a claim`() =
        runGameTest(MythsGuildNpcTalk::class) {
            val claims = claims()
            val picker = picker()
            val ellen = setUp()
            assertEquals(0, player.vars[claims])
            player.statMap.setXP(stats.attack, PlayerStatMap.MAX_XP)
            val strength = player.statMap.getXP(stats.strength)

            askForTraining(ellen)
            client.clear()
            press(picker, ATTACK_SUB, "the picker")
            assertEquals(0, player.vars[claims])
            val said = client.mapOf<MessageGame, String> { it.message }
            assertTrue(said.any { "most experience possible in Attack" in it }) { "no refusal; messages: $said" }
            awaitPause("the picker, open again")
            press(picker, STRENGTH_SUB, "the picker")
            press(components.chatmenu_pbutton, YES, "the Yes/No")
            assertEquals(1, player.vars[claims])
            assertOneClaim(player, stats.strength, strength)
        }

    /** The second check, at the claim itself: a skill that reaches 200M between the pick and the Yes keeps the claim. */
    @Test
    fun GameTestState.`a skill that reaches 200m before the yes is refused at the claim`() =
        runGameTest(MythsGuildNpcTalk::class) {
            val claims = claims()
            val picker = picker()
            val ellen = setUp()
            assertEquals(0, player.vars[claims])

            askForTraining(ellen)
            press(picker, ATTACK_SUB, "the picker")
            awaitPause("the Yes/No")
            player.statMap.setXP(stats.attack, PlayerStatMap.MAX_XP)
            client.clear()
            press(components.chatmenu_pbutton, YES, "the Yes/No")
            assertEquals(0, player.vars[claims])
            assertEquals(PlayerStatMap.MAX_XP, player.statMap.getXP(stats.attack))
            val said = client.mapOf<MessageGame, String> { it.message }
            assertTrue(said.any { "most experience possible in Attack" in it }) { "no refusal; messages: $said" }
            awaitPause("the picker, open again")
        }

    /** Ellen on a blank zone, the player beside her, Dragon Slayer II complete, no claims yet. */
    private fun GameTestScope.setUp(): Npc {
        val type = npcTypes.values.first { it.internalName == ELLEN_NPC }
        allocZoneCollision(ELLEN)
        val ellen = spawnNpc(ELLEN, type) { mode = NpcMode.None }
        player.teleport(ELLEN.translateX(-1))
        player.setQuestState(DRAGON_SLAYER_II, DRAGON_SLAYER_II.complete)
        return ellen
    }

    /** Talk-to, her greeting, "Yes please.", the player's line: the picker opens next. */
    private fun GameTestScope.askForTraining(ellen: Npc) {
        player.opNpc1(ellen)
        press(components.chat_left_pbutton, -1, "Ellen's greeting")
        press(components.chatmenu_pbutton, YES, "the Yes please / No thanks menu")
        press(components.chat_right_pbutton, -1, "the player's 'Yes please.'")
    }

    private fun GameTestScope.awaitPause(what: String) =
        advanceUntil({ player.activeCoroutine?.isAwaiting(ResumePauseButtonInput::class) == true }, timeoutTicks = 20) {
            "never waited at $what"
        }

    /** Answers the script's wait at [what] as the client would: [button] with [sub]. */
    private fun GameTestScope.press(button: ComponentType, sub: Int, what: String) {
        awaitPause(what)
        player.resumeActiveCoroutine(ResumePauseButtonInput(button, sub))
    }

    private fun GameTestScope.assertHeard(line: String) {
        val shown = client.mapOf<IfSetText, String> { it.text.replace("<br>", " ") }
        assertTrue(shown.any { it == line }) { "never shown '$line'; shown: $shown" }
    }

    /** [stat]'s xp since [before] is one claim: 25,000 xp, rated as the lamps' xp is (XpLampPlaythroughTest). */
    private fun GameTestScope.assertOneClaim(p: Player, stat: StatType, before: Int) {
        val gained = p.statMap.getXP(stat) - before
        val claim = (25_000 * p.skillXpRate(stat) * p.globalXpRate).toInt()
        assertTrue(gained == claim) { "xp gained $gained, one claim is $claim" }
    }

    private fun GameTestState.claims(): VarBitType = cacheTypes.varbits.values.first { it.internalName == CLAIMS }

    private fun GameTestState.picker(): ComponentType =
        checkNotNull(cacheTypes.components.values.firstOrNull { it.internalName == PICKER }) { "no component $PICKER" }

    private companion object {
        const val ELLEN_NPC = "myths_guild_trainer"
        /** Ellen's spawn (world-spawns npcs_members_infobox.toml, 0_38_44_33_35). */
        val ELLEN = CoordGrid(38 * 64 + 33, 44 * 64 + 35, 0)
        const val CLAIMS = "ds2_combat_training"
        const val PICKER = "xpreward:universe"
        /** Sub = the skill's enum 681 key - 1: Attack 0, Strength 1, Fishing 14. */
        const val ATTACK_SUB = 0
        const val STRENGTH_SUB = 1
        const val FISHING_SUB = 14
        /** A chat menu's first option ("Yes please.", "Yes."). */
        const val YES = 1
    }
}
