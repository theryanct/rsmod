package org.rsmod.content.quests.npcs.ardougne

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.shops.ShopDirectory
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.ShopGates
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.skills.thieving.StallOwnerMemory
import org.rsmod.content.skills.thieving.StallOwnerMemory.Owner
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Stall owners who won't deal with a recent thief, East Ardougne's market (rsmod-backlog#1209) and
 * the Kourend Castle baker (rsmod-backlog#1214, kept here with the others): for
 * the time [StallOwnerMemory] gives after a theft from his stall, Talk-to and Trade only get his two
 * overheads, with no conversation and no shop. Guards aren't called (stall guard aggro isn't
 * modelled, see Thieving).
 * - Spice seller: Wiki "Spice seller" ("cannot be talked to or traded with for six minutes");
 *   Transcript:Spice seller, "Talking or trading after stealing spice". His Talk-to otherwise runs
 *   the Transcript's standard dialogue (it had none before).
 * - Erin, the silver merchant: Transcript:Making History, "If the player talks to the silver
 *   merchant after stealing from his stall" (a successful theft). The refusal comes before
 *   whichever conversation (Making History, The Enchanted Key) would run. Wiki "Silver merchant"
 *   says "Failure will result in Erin calling for a guard, disallowing you to buy anything from him
 *   for a certain amount of time"; a failed steal (being seen) isn't modelled, so here the theft
 *   itself starts it. Authored (not Wiki): his Trade gets the same overheads (the Transcript only
 *   shows them on talking).
 * - The Kourend Castle baker: Wiki "Baker" ("within the previous 15 minutes ... refuse to trade or
 *   talk"); Transcript:Baker, "Interacting with him after stealing from a bakery stall recently".
 *   His Talk-to otherwise runs the Transcript's standard dialogue, Great Kourend branch (it had
 *   none before).
 */
class StallOwnerRefusals @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    private val spiceDialogue by lazy { QuestDialogue.load(StallOwnerRefusals::class.java, "spice_seller") }
    private val bakerDialogue by lazy { QuestDialogue.load(StallOwnerRefusals::class.java, "baker") }

    override fun ScriptContext.startup() {
        refusing(StallOwnerNpcs.spice_seller, Owner.SpiceSeller)
        refusing(StallOwnerNpcs.erin, Owner.SilverMerchant)
        refusing(StallOwnerNpcs.kourend_baker, Owner.Baker)
        with(QuestTalk) { default(npcTypes, StallOwnerNpcs.spice_seller) { spiceSeller(it) } }
        with(QuestTalk) { default(npcTypes, StallOwnerNpcs.kourend_baker) { kourendBaker(it) } }
    }

    private fun ScriptContext.refusing(npc: NpcType, owner: Owner) {
        with(QuestTalk) { gate(npc) { target -> refused(target, owner) } }
        ShopGates.register(npc) { target -> !refused(target, owner) }
    }

    /** Says the refusal overheads and returns true while [owner] remembers the player's theft. */
    private suspend fun ProtectedAccess.refused(npc: Npc, owner: Owner): Boolean {
        if (!StallOwnerMemory.refuses(player, owner)) return false
        // Transcript:Spice seller / Transcript:Making History (overheads). The 2-tick gap between
        // the two lines is Authored (not Wiki).
        npc.say("You're the one who stole something from me!")
        delay(2)
        npc.say("Guards guards!")
        return true
    }

    /** Transcript:Spice seller, "Standard dialogue" ("Yes please." opens Ardougne Spice Stall.). */
    private suspend fun ProtectedAccess.spiceSeller(npc: Npc) {
        var shop = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes please." to { shop = true }))
        runQuestSection(npc, spiceDialogue, "Standard dialogue", hooks)
        if (shop) ShopDirectory.open(this, SPICE_SHOP)
    }

    /**
     * Transcript:Baker, "Standard dialogue": "Let's see what you have." opens his stall (the Great
     * Kourend branch; the Ardougne bakers aren't built).
     */
    private suspend fun ProtectedAccess.kourendBaker(npc: Npc) {
        var shop = false
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf(KOUREND_BRANCH to { true }),
                options = mapOf("Let's see what you have." to { shop = true }),
            )
        runQuestSection(npc, bakerDialogue, "Standard dialogue", hooks)
        if (shop) ShopDirectory.open(this, BAKER_SHOP)
    }

    private companion object {
        const val SPICE_SHOP = "Ardougne Spice Stall."

        const val KOUREND_BRANCH = "If the player is talking to the baker in Great Kourend:"

        /**
         * The store his Trade opens (shops.tsv lists baker_merchant under this title), so Talk-to
         * and Trade open the same one. The Wiki calls his "Kourend Castle Baker's Stall."; the
         * generated store carries the Ardougne title.
         */
        const val BAKER_SHOP = "Ardougne Baker's Stall."
    }
}

internal object StallOwnerNpcs : NpcReferences() {
    /** The market's spawned spice seller (generic-shops npcs.toml; Wiki id 3209). */
    val spice_seller = find("spice_merchant")

    /** Erin, the silver merchant (Wiki id 8722). */
    val erin = find("silver_merchant_ardougne")

    /** The Kourend Castle baker (Wiki "Baker" id3 3208, spawned at 1640,3684). */
    val kourend_baker = find("baker_merchant")
}
