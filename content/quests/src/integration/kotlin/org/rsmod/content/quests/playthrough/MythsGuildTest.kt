package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.shops.ShopScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.npcs.mythsguild.MythsGuildNpcTalk

/**
 * Myths' Guild and Corsair Cove npcs whose Talk-to said nothing (rsmod-backlog#1578), MythsGuildNpcTalk: each plays its
 * Wiki transcript's standard dialogue, and a shopkeeper's trade option opens the shop of its Trade op (the shop checks
 * keep the window open: a `server` step closes an idle one first, and ShopScript's close clears `openedShop`). Ellen
 * before Dragon Slayer II is here; her training after it is EllenTrainingTest.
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
            server("the armoury is open", keepModal = true) { p ->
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
            server("the cape store is open", keepModal = true) { p ->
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

    private fun GameTestState.objId(name: String): Int = cacheTypes.objs.values.first { it.internalName == name }.id

    private companion object {
        const val ELLEN_NPC = "myths_guild_trainer"
        val ELLEN = coords("0_38_44_33_35")
        const val CLAIMS = "ds2_combat_training"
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
