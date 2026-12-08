package org.rsmod.content.quests.npcs.exchanges

import jakarta.inject.Inject
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Three npcs whose Trade is an exchange, not a shop (the trade sweep's last "no Wiki store" rows),
 * with their Wiki transcripts (wizard_jalarast / amrod / fossil_collector.dialogue) for Talk-to:
 * - Wizard Jalarast (Wizards' Tower): makes splitbark armour from bark and fine cloth plus coins
 *   (gloves / boots 1 each + 1,000, helm 2 + 6,000, legs 3 + 32,000, body 4 + 37,000).
 * - Amrod (Prifddinas): crystal shards for unnoted crystal seeds (weapon 10, tool 100, enhanced
 *   teleport 150, armour 250, enhanced weapon 1,500).
 * - Mary the Fossil Collector (Museum Camp): numulites for Fossil Island fossils, identified or not
 *   (small 100, medium / plant 200, large 300, rare 500); unidentified ones are traded first.
 *
 * The transcripts mark the exchange screens as interfaces ("Chatbox trade interface opens", "The
 * player chooses how many"); here they are a menu and the count prompt. Hand-written flows (the
 * converted transcripts tangle the menus): every line is the Wiki's.
 */
class NpcExchanges
@Inject
constructor(private val npcTypes: NpcTypeList, private val objRepo: ObjRepository) :
    PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, ExchangeNpcs.jalarast) { talkJalarast(it) }
            default(npcTypes, ExchangeNpcs.amrod) { talkAmrod(it) }
            default(npcTypes, ExchangeNpcs.mary) { talkMary(it) }
        }
        onOpNpc3(ExchangeNpcs.jalarast) { jalarastShop(it.npc) }
        onOpNpc3(ExchangeNpcs.amrod) { amrodExchange(it.npc) }
        onOpNpc3(ExchangeNpcs.mary) { maryTrade(it.npc, rightClick = true) }
    }

    /* Wizard Jalarast */

    private class Piece(
        val label: String,
        val obj: () -> ObjType,
        val pieces: Int,
        val coins: Int,
        val missing: String,
    )

    private val armour =
        listOf(
            Piece(
                "Buy Helm",
                { ExchangeObjs.splitbark_helm },
                2,
                6000,
                "You need 2 pieces of bark, 2 pieces of fine cloth and 6,000 coins for a splitbark helm.",
            ),
            Piece(
                "Buy Body",
                { ExchangeObjs.splitbark_body },
                4,
                37000,
                "You need 4 pieces of bark, 4 pieces of fine cloth and 37,000 coins for a splitbark body.",
            ),
            Piece(
                "Buy Legs",
                { ExchangeObjs.splitbark_legs },
                3,
                32000,
                "You need 3 pieces of bark, 3 pieces of fine cloth and 32,000 coins for splitbark legs.",
            ),
            Piece(
                "Buy Gauntlets",
                { ExchangeObjs.splitbark_gauntlets },
                1,
                1000,
                "You need 1 piece of bark, 1 piece of fine cloth and 1,000 coins for splitbark gauntlets.",
            ),
            Piece(
                "Buy Boots",
                { ExchangeObjs.splitbark_boots },
                1,
                1000,
                "You need 1 piece of bark, 1 piece of fine cloth and 1,000 coins for splitbark boots.",
            ),
        )

    private suspend fun ProtectedAccess.talkJalarast(npc: Npc) {
        var shop = false
        startDialogue(npc) {
            chatNpc(happy, "Hello there, can I help you?")
            when (
                choice4(
                    "What do you do here?",
                    1,
                    "What's that you're wearing?",
                    2,
                    "Can you make me some armour please?",
                    3,
                    "No thanks.",
                    4,
                )
            ) {
                1 -> {
                    chatPlayer(quiz, "What do you do here?")
                    chatNpc(neutral, "I've been studying the practice of making split-bark armour.")
                    val next =
                        choice2("Split-bark armour, what's that?", 1, "Can you make me some?", 2)
                    if (next == 2) return@startDialogue canYouMake()
                    chatPlayer(quiz, "Split-bark armour, what's that?")
                    explain()
                }
                2 -> {
                    chatPlayer(quiz, "What's that you're wearing?")
                    chatNpc(
                        neutral,
                        "This is split-bark armour, it's special armour for mages. It's much more resistant to physical attacks than normal robes.",
                    )
                    chatNpc(
                        neutral,
                        "It's actually very easy for me to make, but I've been having trouble getting hold of the pieces.",
                    )
                    goodLuckOrMake()
                }
                3 -> {
                    chatPlayer(quiz, "Can you make me some armour please?")
                    chatNpc(happy, "Certainly, what would you like me to make?")
                    shop = true
                }
                else -> chatPlayer(neutral, "No thanks.")
            }
        }
        if (shop) jalarastShop(npc)
    }

    private suspend fun Dialogue.explain() {
        chatNpc(
            neutral,
            "Split-bark armour is special armour for mages. It's much more resistant to physical attacks than normal robes.",
        )
        chatNpc(
            neutral,
            "It's actually very easy for me to make, but I've been having trouble getting hold of the pieces.",
        )
        goodLuckOrMake()
    }

    private suspend fun Dialogue.goodLuckOrMake() {
        if (choice2("Well good luck with that.", 1, "Can you make me some?", 2) == 1) {
            chatPlayer(neutral, "Well good luck with that.")
            return
        }
        canYouMake()
    }

    private suspend fun Dialogue.canYouMake() {
        chatPlayer(quiz, "Can you make me some?")
        chatNpc(
            neutral,
            "I need bark from a hollow tree, and some fine cloth. Unfortunately both these items can only be found in Morytania, especially the cloth which is found in the tombs of shades.",
        )
        chatNpc(
            happy,
            "Of course I'd happily sell you some at a discounted price if you bring me those items.",
        )
        val pick = choice2("Okay, guess I'll go looking then!", 1, "Okay, how much do I need?", 2)
        if (pick == 2) {
            chatPlayer(quiz, "Okay, how much do I need?")
            chatNpc(
                neutral,
                "I need 1 piece of each for either gloves or boots, 2 pieces of each for a hat, 3 pieces of each for leggings, and 4 pieces of each for a top.",
            )
            chatNpc(
                neutral,
                "I'll charge you 1,000 coins for either gloves or boots, 6,000 coins for a hat, 32,000 coins for leggings, and 37,000 for a top.",
            )
        }
        chatPlayer(neutral, "Okay, guess I'll go looking then!")
    }

    /** The transcript's "Shop dialogue": one piece per pick, made at once from the supplies. */
    private suspend fun ProtectedAccess.jalarastShop(npc: Npc) {
        startDialogue(npc) {
            val picked =
                armour[
                    choice5(
                        armour[0].label,
                        0,
                        armour[1].label,
                        1,
                        armour[2].label,
                        2,
                        armour[3].label,
                        3,
                        armour[4].label,
                        4,
                    )]
            val supplied =
                access.invTotal(access.inv, ExchangeObjs.bark) >= picked.pieces &&
                    access.invTotal(access.inv, ExchangeObjs.fine_cloth) >= picked.pieces &&
                    access.invTotal(access.inv, ExchangeObjs.coins) >= picked.coins
            if (supplied && access.makeSplitbark(picked)) {
                chatNpc(happy, "There you go, enjoy your new armour!")
            } else {
                chatNpc(neutral, picked.missing)
            }
        }
    }

    private fun ProtectedAccess.makeSplitbark(piece: Piece): Boolean {
        if (!invDel(inv, ExchangeObjs.bark, piece.pieces).success) return false
        if (!invDel(inv, ExchangeObjs.fine_cloth, piece.pieces).success) {
            invAddOrDrop(objRepo, ExchangeObjs.bark, piece.pieces)
            return false
        }
        if (!invDel(inv, ExchangeObjs.coins, piece.coins).success) {
            invAddOrDrop(objRepo, ExchangeObjs.bark, piece.pieces)
            invAddOrDrop(objRepo, ExchangeObjs.fine_cloth, piece.pieces)
            return false
        }
        // The bark and cloth just taken freed at least one slot.
        invAddOrDrop(objRepo, piece.obj())
        return true
    }

    /* Amrod */

    private class Seed(val name: String, val obj: () -> ObjType, val shards: Int)

    private val seeds =
        listOf(
            Seed("Crystal weapon seed", { ExchangeObjs.weapon_seed }, 10),
            Seed("Crystal tool seed", { ExchangeObjs.tool_seed }, 100),
            Seed("Enhanced crystal teleport seed", { ExchangeObjs.teleport_seed }, 150),
            Seed("Crystal armour seed", { ExchangeObjs.armour_seed }, 250),
            Seed("Enhanced crystal weapon seed", { ExchangeObjs.enhanced_weapon_seed }, 1500),
        )

    private suspend fun ProtectedAccess.talkAmrod(npc: Npc) {
        var trade = false
        startDialogue(npc) {
            chatPlayer(neutral, "Hello there.")
            chatNpc(neutral, "Adventurer.")
            chatPlayer(quiz, "What do you do?")
            chatNpc(
                neutral,
                "I'm a trader of sorts, but only to those who don't ask too many questions.",
            )
            chatPlayer(quiz, "Interesting, what do you offer?")
            chatNpc(neutral, "I can give you crystal shards in return for crystal seeds.")
            if (choice2("Yes.", 1, "No.", 2) == 2) {
                chatPlayer(neutral, "I'll pass, maybe another time.")
                return@startDialogue
            }
            trade = true
        }
        if (trade) amrodExchange(npc)
    }

    /** The seed exchange (the transcript's chatbox trade interface): a seed, then how many. */
    private suspend fun ProtectedAccess.amrodExchange(npc: Npc) {
        val carried = seeds.filter { invTotal(inv, it.obj()) > 0 }
        if (carried.isEmpty()) {
            mes("You don't have any crystal seeds to trade.") // Authored (not Wiki).
            return
        }
        var seed = carried.first()
        if (carried.size > 1) {
            startDialogue(npc) { seed = carried[pick(carried.map { it.name })] }
        }
        val have = invTotal(inv, seed.obj())
        val count = if (have == 1) 1 else countDialog().coerceIn(0, have)
        if (count <= 0) return
        if (!invDel(inv, seed.obj(), count).success) return
        invAddOrDrop(objRepo, ExchangeObjs.crystal_shard, seed.shards * count)
        val name = seed.name
        val shards = seed.shards * count
        val what = if (count == 1) name else "$count x $name"
        startDialogue(npc) { mesbox("You trade in your $what for $shards crystal shards.") }
    }

    /* Mary the Fossil Collector */

    private enum class Tier(val label: String, val numulites: Int, val names: List<String>) {
        Small("Small fossils.", 100, tier("small", 5)),
        Medium("Medium fossils.", 200, tier("medium", 5) + (1..5).map { "fossil_plant_$it" }),
        Large("Large fossils.", 300, tier("large", 5)),
        Rare("Rare fossils.", 500, tier("rare", 6)),
    }

    private fun ProtectedAccess.fossils(tier: Tier): List<Pair<ObjType, Int>> =
        tier.names
            .map { ExchangeObjs.fossil(it) }
            .map { it to invTotal(inv, it) }
            .filter { it.second > 0 }

    private fun ProtectedAccess.carriedTiers(): List<Tier> =
        Tier.entries.filter { fossils(it).isNotEmpty() }

    private suspend fun ProtectedAccess.talkMary(npc: Npc) {
        var action = 0
        startDialogue(npc) {
            chatPlayer(happy, "Hello!")
            chatNpc(happy, "Hello there. Do you have any fossils for me?")
            while (true) {
                when (
                    choice5(
                        "Who are you?",
                        1,
                        "Why are you here?",
                        2,
                        "I'd like to trade some fossils.",
                        3,
                        "I've lost my notebook.",
                        4,
                        "Goodbye.",
                        5,
                        title = "Select an Option",
                    )
                ) {
                    1 ->
                        chatNpc(
                            happy,
                            "I'm Mary. In the tent you'll find Tray, my dog. He's quite friendly and doesn't bite. I'm here for the fossils. I'll go anywhere for fossils!",
                        )
                    2 ->
                        chatNpc(
                            happy,
                            "Well, I have some rather nice things I've found. I collect fossils, infact you might say I'm obsessed with them. Large or small, but especially the small numulites.",
                        )
                    3 -> {
                        action = 3
                        return@startDialogue
                    }
                    4 -> {
                        action = 4
                        return@startDialogue
                    }
                    else -> {
                        chatPlayer(neutral, "Goodbye.")
                        return@startDialogue
                    }
                }
            }
        }
        when (action) {
            3 -> maryTrade(npc, rightClick = false)
            4 -> notebook(npc)
        }
    }

    private suspend fun ProtectedAccess.notebook(npc: Npc) {
        val space = inv.freeSpace() > 0
        startDialogue(npc) {
            if (!space) {
                chatNpc(neutral, "You don't have space for that.")
                return@startDialogue
            }
            chatNpc(happy, "Of course, you left it here and I kept it for you.")
        }
        val owned =
            invTotal(inv, ExchangeObjs.notebook) > 0 || invTotal(bank, ExchangeObjs.notebook) > 0
        if (space && !owned) invAddOrDrop(objRepo, ExchangeObjs.notebook)
    }

    /**
     * "I'd like to trade some fossils." / the Trade op: a tier (when several are carried), how
     * many, numulites for them; then "any more?" while fossils remain.
     */
    private suspend fun ProtectedAccess.maryTrade(npc: Npc, rightClick: Boolean) {
        while (true) {
            val tiers = carriedTiers()
            if (tiers.isEmpty()) {
                startDialogue(npc) {
                    chatNpc(neutral, "It looks like you don't have any fossils to trade.")
                }
                return
            }
            var tier = tiers.first()
            if (tiers.size > 1) {
                startDialogue(npc) {
                    chatNpc(quiz, "What fossils would you like to trade?")
                    tier = tiers[pick(tiers.map { it.label })]
                }
            }
            val held = fossils(tier)
            val total = held.sumOf { it.second }
            val count = if (total == 1) 1 else countDialog().coerceIn(0, total)
            if (count <= 0) return
            var left = count
            for ((obj, have) in held) {
                if (left == 0) break
                val take = minOf(have, left)
                if (invDel(inv, obj, take).success) left -= take
            }
            val traded = count - left
            if (traded > 0) invAddOrDrop(objRepo, ExchangeObjs.numulite, traded * tier.numulites)
            var more = false
            startDialogue(npc) {
                chatNpc(happy, "All done. Would you like to trade in any more fossils?")
                if (choice2("Yes please.", 1, "Goodbye.", 2) == 1) {
                    more = true
                } else if (rightClick) {
                    chatPlayer(neutral, "Goodbye.")
                }
            }
            if (!more) return
        }
    }

    /** A menu of up to five [labels] ("Select an Option"); returns the index picked. */
    private suspend fun Dialogue.pick(labels: List<String>): Int =
        when (labels.size) {
            1 -> 0
            2 -> choice2(labels[0], 0, labels[1], 1)
            3 -> choice3(labels[0], 0, labels[1], 1, labels[2], 2)
            4 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3)
            else -> choice5(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, labels[4], 4)
        }
}

private fun tier(size: String, count: Int): List<String> =
    listOf("fossil_${size}_unid") + (1..count).map { "fossil_${size}_$it" }

internal object ExchangeNpcs : NpcReferences() {
    val jalarast = find("armourmaking_wizard")
    val amrod = find("prif_citizen_amrod")
    val mary = find("fossil_shopkeeper")
}

internal object ExchangeObjs : ObjReferences() {
    val coins = find("coins")
    val bark = find("hollow_bark")
    val fine_cloth = find("fine_cloth")
    val splitbark_helm = find("splitbark_helm")
    val splitbark_body = find("splitbark_body")
    val splitbark_legs = find("splitbark_legs")
    val splitbark_gauntlets = find("splitbark_gauntlets")
    val splitbark_boots = find("splitbark_greaves")
    val crystal_shard = find("prif_crystal_shard")
    val weapon_seed = find("crystal_seed_old")
    val tool_seed = find("prif_tool_seed")
    val teleport_seed = find("prif_teleport_seed")
    val armour_seed = find("prif_armour_seed")
    val enhanced_weapon_seed = find("prif_weapon_seed_enhanced")
    val numulite = find("fossil_numulite")
    val notebook = find("fossil_note_book")

    private val fossils: Map<String, ObjType> =
        (listOf("small", "medium", "large").flatMap { tier(it, 5) } +
                tier("rare", 6) +
                (1..5).map { "fossil_plant_$it" })
            .associateWith { find(it) }

    fun fossil(name: String): ObjType = fossils.getValue(name)
}
