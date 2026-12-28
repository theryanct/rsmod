package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.shops.ShopScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.npcs.mythsguild.MythsGuildNpcTalk

/**
 * Myths' Guild and Corsair Cove npcs whose Talk-to said nothing (rsmod-backlog#1578), MythsGuildNpcTalk: each plays its
 * Wiki transcript's standard dialogue, and a shopkeeper's trade option opens the shop of its Trade op. Ellen's
 * combat training (Dragon Slayer II's reward): four claims of 25,000 xp on the cache's varbit ds2_combat_training.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MythsGuildTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT,
                CooksAssistant::class,
                MythsGuildNpcTalk::class,
                GenericShopsScript::class,
                ShopScript::class,
                block = block,
            )
        )

    @Test
    fun GameTestState.`each talk-only npc says the first line of its transcript`() = run {
        npcOp("myths_guild_frem", "Talk-to", options = listOf("Bye!"), at = FREJA)
        expectHeard("Well met, adventurer.")
        npcOp("myths_guild_librarian", "Talk-to", options = listOf("Bye!"), at = LUTWIDGE)
        expectHeard("Greetings.")
        npcOp("corscurs_lord_marshal", "Talk-to", at = BROGAN)
        expectHeard("Isn't it just!")
        npcOp("corscurs_resource_meditate", "Talk-to", at = ALTARKIZ)
        expectHeard("He seems to be in deep concentration.")
        npcOp("myths_guild_hero", "Talk-to", at = ADVENTURER)
        expectHeard("I'll leave you to it.")
    }

    @Test
    fun GameTestState.`erdan's equipment option opens the myths' guild armoury`() {
        val shard = objId("dragon_shard")
        run {
            npcOp("myths_guild_smith", "Talk-to", options = listOf("I would like to buy some equipment."), at = ERDAN)
            expectHeard("Good day. What can I help you with?")
            server("the armoury is open") { p ->
                val shop = checkNotNull(p.openedShop) { "no shop open after Erdan's equipment option" }
                check(shop.inv.any { it?.id == shard }) { "the open shop isn't the armoury" }
            }
        }
    }

    @Test
    fun GameTestState.`jack's yes opens the cape store, diana's no thanks opens nothing`() {
        val cape = objId("mythical_cape")
        run {
            npcOp("myths_guild_weapon_seller", "Talk-to", options = listOf("No thanks"), at = DIANA)
            expectHeard("I'll be here if you change your mind.")
            server("no shop after no thanks") { p -> check(p.openedShop == null) { "a shop opened after Diana's no thanks" } }
            npcOp("myths_guild_cape_seller", "Talk-to", options = listOf("Yes please."), at = JACK)
            expectHeard("Hi there. Would you like to buy a cape?")
            server("the cape store is open") { p ->
                val shop = checkNotNull(p.openedShop) { "no shop open after Jack's yes" }
                check(shop.inv.any { it?.id == cape }) { "the open shop isn't the cape store" }
            }
        }
    }

    @Test
    fun GameTestState.`ellen trains nobody before dragon slayer ii`() = run {
        var before = 0
        server("attack xp before") { p -> before = p.statMap.getXP(stats.attack) }
        npcOp(ELLEN_NPC, "Talk-to", options = listOf("Yes please."), at = ELLEN)
        expectHeard("Hello. Interested in honing your skills?")
        expectVarbit(CLAIMS, 0)
        server("no xp before the quest") { p -> check(p.statMap.getXP(stats.attack) == before) { "xp before DS2" } }
    }

    /**
     * The picker's mask holds on the server: Fishing (outside the combat mask) sent anyway gives nothing. A claim adds
     * one and the xp together; a logout with the picker reopened, or at the Yes/No, neither loses nor doubles one.
     */
    @Test
    fun GameTestState.`ellen's claim counts once with its xp, refuses a non-combat skill, and survives a logout`() = run {
        completeOtherQuest(DRAGON_SLAYER_II)
        var attack = 0
        var fishing = 0
        server("xp before") { p ->
            attack = p.statMap.getXP(stats.attack)
            fishing = p.statMap.getXP(stats.fishing)
        }
        npcOp(ELLEN_NPC, "Talk-to", options = listOf("Yes please."), at = ELLEN)
        pauseButton(PICKER, FISHING_SUB)
        expectVarbit(CLAIMS, 0)
        server("no fishing xp") { p -> check(p.statMap.getXP(stats.fishing) == fishing) { "fishing xp from Ellen" } }
        npcOp(ELLEN_NPC, "Talk-to", options = listOf("Yes please."), at = ELLEN)
        pauseButton(PICKER, ATTACK_SUB)
        pauseButton(MENU, YES)
        expectVarbit(CLAIMS, 1)
        expectOneClaim("one claim of attack xp") { attack }
        // The picker is open again for the next claim: a logout there keeps the one claim.
        relog()
        expectVarbit(CLAIMS, 1)
        npcOp(ELLEN_NPC, "Talk-to", options = listOf("Yes please."), at = ELLEN)
        pauseButton(PICKER, ATTACK_SUB)
        // A logout at the Yes/No: no claim, no xp.
        relog()
        expectVarbit(CLAIMS, 1)
        expectOneClaim("still one claim of attack xp") { attack }
    }

    @Test
    fun GameTestState.`ellen's fourth claim ends the training with her wiki lines`() = run {
        completeOtherQuest(DRAGON_SLAYER_II)
        setVarbit(CLAIMS, 3)
        var attack = 0
        server("attack xp before") { p -> attack = p.statMap.getXP(stats.attack) }
        npcOp(ELLEN_NPC, "Talk-to", options = listOf("Yes please."), at = ELLEN)
        pauseButton(PICKER, ATTACK_SUB)
        pauseButton(MENU, YES)
        expectVarbit(CLAIMS, 4)
        expectHeard("That's all the training I can give you. I hope you find it useful.")
        npcOp(ELLEN_NPC, "Talk-to", at = ELLEN)
        expectHeard("Hello again. I'm afraid I've given you all the training I can.")
        expectVarbit(CLAIMS, 4)
        expectOneClaim("one claim of xp only") { attack }
    }

    /** Attack xp since [before] is one claim: 25,000 xp, rated as the lamps' xp is (XpLampPlaythroughTest). */
    private fun PlaythroughBuilder.expectOneClaim(what: String, before: () -> Int) {
        server(what) { p ->
            val gained = p.statMap.getXP(stats.attack) - before()
            check(gained == claimXp(p)) { "attack xp $gained, one claim is ${claimXp(p)}" }
        }
    }

    /** 25,000 xp, rated as the lamps' xp is (XpLampPlaythroughTest). */
    private fun claimXp(p: org.rsmod.game.entity.Player): Int =
        (25_000 * p.skillXpRate(stats.attack) * p.globalXpRate).toInt()

    private fun GameTestState.objId(name: String): Int = cacheTypes.objs.values.first { it.internalName == name }.id

    private companion object {
        const val ELLEN_NPC = "myths_guild_trainer"
        val ELLEN = coords("0_38_44_33_35")
        const val CLAIMS = "ds2_combat_training"
        const val PICKER = "xpreward:universe"
        const val MENU = "chatmenu:options"
        /** Sub = the skill's enum 681 key - 1: Attack 0, Fishing 14. */
        const val ATTACK_SUB = 0
        const val FISHING_SUB = 14
        /** The menu's first option ("Yes."). */
        const val YES = 1
        /** Spawns: generic-shops npcs.toml (the shopkeepers), world-spawns npcs_infobox / npcs_members_infobox. */
        val ERDAN = coords("2_38_44_32_31")
        val DIANA = coords("2_38_44_31_30")
        val JACK = coords("2_38_44_19_31")
        val FREJA = coords("0_38_44_22_35")
        val LUTWIDGE = coords("1_38_44_16_43")
        val ADVENTURER = coords("0_38_44_12_44")
        val BROGAN = coords("0_38_44_58_34")
        val ALTARKIZ = coords("0_38_44_60_32")
    }
}
