package org.rsmod.content.quests.npcs.lumbridge

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The candle seller by the Lumbridge Swamp Caves' dark hole (Wiki "Candle seller", id 1896): his
 * Talk-to runs Transcript:Candle seller, "Standard dialogue", and sells a lit candle for 1,000
 * coins ("Here you go then."). It's a [QuestTalk.default], so a quest can still claim the
 * conversation (rsmod-backlog#986; it had none).
 *
 * Not built: the "After learning about lanterns" variant (it reads cache varbit 284, a saved value
 * this script doesn't write), and Death to the Dorgeshuun's tour section with Zanik (dttd.dialogue
 * "Candle seller"; the quest's tour isn't wired to him). Authored (not Wiki): a candle that won't
 * fit is dropped at the player's feet.
 */
class CandleSeller
@Inject
constructor(private val npcTypes: NpcTypeList, private val objRepo: ObjRepository) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(CandleSeller::class.java, "candle_seller") }

    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, CandleSellerNpcs.candle_seller) { talk(it) } }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        val base =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have 1000 coins:" to { invTotal(inv, objs.coins) < PRICE },
                        "If the player has at least 1000 coins:" to { invTotal(inv, objs.coins) >= PRICE },
                    ),
                lines = mapOf("Here you go then." to { sell() }),
            )
        runQuestSection(npc, dialogue, "Standard dialogue", BuyHooks(base))
    }

    /**
     * "All right, you win, I'll buy a candle." (both menus) is a player line plus `above`: the Wiki's
     * "same as Yes please.". The runner would show the menu again (rsmod-backlog#986 review), so the
     * hook runs the "Yes please." branch here, without its own "Yes please." line, and ends the chat
     * after it. The only `above` in "Standard dialogue" is that one.
     */
    private inner class BuyHooks(private val base: SimpleQuestHooks) : QuestDialogueHooks by base {
        override suspend fun Dialogue.onAction(tag: String) {
            if (!tag.equals(ABOVE, ignoreCase = true)) return
            val yes = dialogue.branch("Standard dialogue", YES).drop(1) // "Player: Yes please."
            // On this hooks, not the base: an `above` met again inside it (lanterns, then the buy) is taken over too.
            QuestDialogueRunner(this@BuyHooks).run(this, yes)
        }

        override fun takesOver(tag: String): Boolean = tag.equals(ABOVE, ignoreCase = true)
    }

    private fun ProtectedAccess.sell() {
        if (invDel(inv, objs.coins, PRICE).failure) return
        invAddOrDrop(objRepo, CandleSellerObjs.lit_candle)
    }

    private companion object {
        const val PRICE = 1000
        const val ABOVE = "above"
        const val YES = "Yes please."
    }
}

internal object CandleSellerNpcs : NpcReferences() {
    val candle_seller = find("swamp_candle_guy")
}

internal object CandleSellerObjs : ObjReferences() {
    val lit_candle = find("lit_candle")
}
