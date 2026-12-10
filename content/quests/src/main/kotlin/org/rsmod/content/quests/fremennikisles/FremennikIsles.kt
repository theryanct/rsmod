package org.rsmod.content.quests.fremennikisles

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.shops.ShopDirectory
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.interfaces.bank.openBank
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Fremennik Isles (OSRS Wiki "The Fremennik Isles", "Transcript:The Fremennik Isles",
 * `the_fremennik_isles.dialogue`). `fris_quest` varbit on the real OSRS values (RuneLite Quest
 * Helper TheFremennikIsles; db end state 340):
 * - 0 Mord Gunnars at Rellekka's north dock offers to take you to King Gjuki Sorvott IV ("Yes." ->
 *   5); 5 first audience (Hrafn the cat wants raw tuna -> 10); 10 the tuna (given to the King's
 *   cat, by using it on him or through the King -> 20), then the Red Axe traders want ore (-> 30,
 *   [OreTask] fixed by the Mining level at that moment); 30 the ore to the King or Thorkel (-> 40,
 *   5,000 coins), 40 the King's briefing (spy on Neitiznot's Burgher -> 50).
 * - 50..90 the spymaster's first task, 90..150 the bridges, 160..210 the tax collector, 230..260
 *   the second spy task, 270..290 the royal decree and the troll-fighting kit, 300..320 the troll
 *   cave and the Ice Troll King, 325..332 Mawnis's rewards, 340 complete.
 *
 * This file: the start, Jatizso's court (the King, Hrafn, Thorkel, the throne room guard), the ore,
 * the jester costume chest and the Jatizso townsfolk's first meetings. The ferries are
 * [FremennikIslesFerries].
 */
class FremennikIsles
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val eventBus: EventBus,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(FremennikIsles::class.java, "the_fremennik_isles")
    }
    private val chestDialogue by lazy {
        QuestDialogue.load(FremennikIsles::class.java, "jester_chest")
    }

    /** The townsfolk's own transcripts (Transcript:<name>): post-quest greetings, item use. */
    private val npcDialogues: Map<String, QuestDialogue> by lazy {
        listOf("gjuki", "thorkel", "keepa", "vanligga", "flosi", "hring", "skuli", "raum", "eric")
            .associateWith { QuestDialogue.load(FremennikIsles::class.java, it) }
    }

    private val tax: FremennikIslesTax by lazy {
        FremennikIslesTax(dialogue, npcDialogues.getValue("eric"), objRepo, court) { rewrite(it) }
    }

    private val court: Map<String, NpcType> by lazy {
        mapOf(
            "Hrafn" to FrisNpcs.hrafn,
            "Guard" to FrisNpcs.throne_guard,
            "Thorkel Silkbeard" to FrisNpcs.thorkel,
            "King Sorvott IV" to FrisNpcs.gjuki,
        )
    }

    override fun ScriptContext.startup() {
        // The real ending (Mawnis, phase 3) and ::questcomplete both grant through this. The two
        // 10,000 combat xp choices are Mawnis's dialogue, not granted here.
        QuestRewards.register(FREMENNIK_ISLES) {
            statAdvance(stats.construction, 5000.0 * xpMods.get(player, stats.construction))
            statAdvance(stats.crafting, 5000.0 * xpMods.get(player, stats.crafting))
            statAdvance(stats.woodcutting, 10000.0 * xpMods.get(player, stats.woodcutting))
            invAddOrDrop(objRepo, FrisObjs.helm)
        }
        with(QuestTalk) {
            default(
                npcTypes,
                FrisNpcs.gjuki,
                FREMENNIK_ISLES,
                wants = { state in STARTED until COMPLETE },
            ) {
                talkKing(it)
            }
            default(
                npcTypes,
                FrisNpcs.thorkel,
                FREMENNIK_ISLES,
                wants = { state in STARTED until COMPLETE },
            ) {
                talkThorkel(it)
            }
            default(npcTypes, FrisNpcs.throne_guard) { talkThroneGuard(it) }
            default(npcTypes, FrisNpcs.keepa) {
                talkTownsfolk(it, "Talking to Keepa Kettilon", "keepa")
            }
            default(npcTypes, FrisNpcs.vanligga) {
                talkTownsfolk(it, "Talking to Vanligga Gastfrihet", null)
            }
            default(npcTypes, FrisNpcs.flosi) {
                talkTownsfolk(it, "Talking to Flosi Dalksson", "flosi")
            }
            default(npcTypes, FrisNpcs.brendt) { talkRedAxe(it, brendt = true) }
            default(npcTypes, FrisNpcs.grundt) { talkRedAxe(it, brendt = false) }
            for (merchant in FrisNpcs.ore_weapon_armour) {
                default(
                    npcTypes,
                    merchant,
                    FREMENNIK_ISLES,
                    wants = { state in SPY_MISSION until FremennikIslesTax.SPY_AGAIN },
                ) {
                    talkMerchant(it)
                }
            }
        }
        // Hand-ins also work by using the item on the King or Thorkel (else their item lines).
        for (obj in FrisObjs.court_items) {
            onOpNpcU(FrisNpcs.gjuki, obj) { useOnCourt(it.npc, king = true) }
            onOpNpcU(FrisNpcs.thorkel, obj) { useOnCourt(it.npc, king = false) }
        }
        onOpNpcU(FrisNpcs.hrafn, FrisObjs.raw_tuna) { feedHrafn(it.npc, FrisObjs.raw_tuna) }
        onOpNpcU(FrisNpcs.hrafn, FrisObjs.tuna) { feedHrafn(it.npc, FrisObjs.tuna) }
        onOpNpcU(FrisNpcs.hrafn, FrisObjs.cert_raw_tuna) {
            feedHrafn(it.npc, FrisObjs.cert_raw_tuna)
        }
        onOpNpcU(FrisNpcs.hrafn, FrisObjs.cert_tuna) { feedHrafn(it.npc, FrisObjs.cert_tuna) }
        with(QuestTalk) {
            default(
                npcTypes,
                FrisNpcs.eric,
                FREMENNIK_ISLES,
                wants = { state in FremennikIslesTax.WINDOWS until FremennikIslesTax.SPY_AGAIN },
            ) {
                with(tax) { eric(it) }
            }
        }
        for (bag in FrisTaxObjs.bags) {
            onOpHeld1(bag) { with(tax) { checkBag() } }
            onOpNpcU(FrisNpcs.gjuki, bag) { with(tax) { bagOnKing(it.npc) } }
            onOpNpcU(FrisNpcs.thorkel, bag) { with(tax) { bagOnThorkel(it.npc) } }
        }
        OpInterceptors.register(TaxBanker())
        onOpLoc1(FrisLocs.chest_closed) { searchChest() }
        onOpLoc1(FrisLocs.chest_open) { searchChest() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(FREMENNIK_ISLES)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(FREMENNIK_ISLES, value)
    }

    /** `[Fremennik name]`, `[man/woman]`, `[his/her]` and the ore task's words. */
    private fun ProtectedAccess.rewrite(text: String): String {
        val male = player.appearance.bodyType == constants.bodytype_a
        val task = OreTask.of(player)
        return text
            .replace("[Fremennik name]", player.fremennikName)
            .replace("[man/woman]", if (male) "man" else "woman")
            .replace("[his/her]", if (male) "his" else "her")
            .replace("[six/seven/eight]", task.word)
            .replace("[tin/coal/mithril]", task.label)
            .replace("[amount]", "%,d".format(ORE_REWARD))
    }

    /**
     * Plays [title] from node [from] (a conversation picked up mid-way, e.g. after an
     * interruption).
     */
    private suspend fun ProtectedAccess.play(
        npc: Npc,
        title: String,
        hooks: QuestDialogueHooks,
        from: (List<Node>) -> Int = { 0 },
    ) {
        val nodes = dialogue.section(title)
        val rest = nodes.drop(from(nodes).coerceIn(0, nodes.size))
        startDialogue(npc) { QuestDialogueRunner(hooks, court).run(this, rest) }
    }

    /* The King */

    private suspend fun ProtectedAccess.talkKing(npc: Npc) {
        val base = SimpleQuestHooks(rewrites = { rewrite(it) })
        when (state) {
            STARTED -> {
                play(npc, KING_FIRST, base)
                if (state == STARTED) setState(TUNA_ASKED)
            }
            TUNA_ASKED -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions = mapOf(NO_TUNA to { !carries(FrisObjs.raw_tuna) }),
                        boxes =
                            mapOf(
                                FEED_BOX to
                                    suspend {
                                        feedTuna()
                                        false
                                    }
                            ),
                        rewrites = { rewrite(it) },
                    )
                play(npc, KING_TUNA, hooks)
                if (state == TUNA_FED) askForOre()
            }
            // Fed through Hrafn (or the talk was cut short): the King picks up after the feeding.
            TUNA_FED -> {
                play(npc, KING_TUNA, base, from = { nodes -> afterBox(nodes, FEED_BOX) })
                if (state == TUNA_FED) askForOre()
            }
            ORE_ASKED -> deliverOre(npc)
            ORE_GIVEN -> {
                play(npc, KING_ORE, base, from = { nodes -> afterBox(nodes, COINS_BOX) })
                if (state == ORE_GIVEN) setState(SPY_MISSION)
            }
            in SPY_MISSION until BRIDGES_DONE -> play(npc, KING_WAITING, base)
            in BRIDGES_DONE until COMPLETE -> with(tax) { king(npc) }
            // Authored (not Wiki): no audience before Mord brings you (no transcript).
            else -> mes("The King is too busy to speak with you.")
        }
    }

    private suspend fun ProtectedAccess.useOnCourt(npc: Npc, king: Boolean) {
        val wanted =
            state == TUNA_ASKED || state == TUNA_FED || state == ORE_ASKED || state == ORE_GIVEN
        when {
            wanted && king -> talkKing(npc)
            wanted -> talkThorkel(npc)
            king ->
                runQuestSection(
                    npc,
                    npcDialogues.getValue("gjuki"),
                    "Using any item on King Sorvott",
                )
            else ->
                runQuestSection(
                    npc,
                    npcDialogues.getValue("thorkel"),
                    "Using any non-quest item on Thorkel",
                )
        }
    }

    private fun afterBox(nodes: List<Node>, text: String): Int =
        nodes.indexOfFirst { it is Node.Box && it.text == text } + 1

    private fun ProtectedAccess.feedTuna() {
        if (state != TUNA_ASKED || invDel(inv, FrisObjs.raw_tuna).failure) return
        setState(TUNA_FED)
    }

    private fun ProtectedAccess.askForOre() {
        VarPlayerIntMapSetter.set(
            player,
            FrisVarps.ore_task,
            OreTask.forMining(statBase(stats.mining)).ordinal + 1,
        )
        setState(ORE_ASKED)
    }

    /** The King's ore hand-in (also Thorkel's, which runs on into it). */
    private suspend fun ProtectedAccess.deliverOre(npc: Npc, fromThorkel: Boolean = false) {
        val task = OreTask.of(player)
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf(NO_ORE to { oreCarried(task) < task.count }),
                boxes =
                    mapOf(
                        TAKES_BOX to
                            suspend {
                                takeOre(task)
                                false
                            },
                        COINS_BOX to suspend { false },
                    ),
                rewrites = { rewrite(it) },
            )
        // Thorkel has already had his say: straight to the hand-in.
        val from: (List<Node>) -> Int =
            if (fromThorkel) { n -> n.indexOfFirst { it is Node.Box } } else { _ -> 0 }
        play(npc, KING_ORE, hooks, from)
        if (state == ORE_GIVEN) setState(SPY_MISSION)
    }

    private fun ProtectedAccess.oreCarried(task: OreTask): Int =
        invTotal(inv, task.ore()) + invTotal(inv, task.cert())

    private fun ProtectedAccess.takeOre(task: OreTask) {
        if (state != ORE_ASKED || oreCarried(task) < task.count) return
        val unnoted = minOf(invTotal(inv, task.ore()), task.count)
        if (unnoted > 0) invDel(inv, task.ore(), unnoted)
        if (task.count > unnoted) invDel(inv, task.cert(), task.count - unnoted)
        invAddOrDrop(objRepo, FrisObjs.coins, ORE_REWARD)
        setState(ORE_GIVEN)
    }

    /* Hrafn */

    private suspend fun ProtectedAccess.feedHrafn(npc: Npc, obj: ObjType) {
        val section =
            when (obj) {
                FrisObjs.raw_tuna -> "When given raw tuna"
                FrisObjs.tuna -> "When given cooked tuna"
                else -> "When given noted raw or cooked tuna"
            }
        // Only the tuna he asked for is eaten (before or after, he just sniffs at it).
        val eats = obj == FrisObjs.raw_tuna && state == TUNA_ASKED
        runQuestSection(npc, dialogue, section, SimpleQuestHooks(rewrites = { rewrite(it) }))
        if (eats && invDel(inv, FrisObjs.raw_tuna).success) setState(TUNA_FED)
    }

    /* Thorkel and the guard */

    private suspend fun ProtectedAccess.talkThorkel(npc: Npc) {
        val base = SimpleQuestHooks(rewrites = { rewrite(it) })
        when (state) {
            STARTED -> play(npc, "Talking to Thorkel", base)
            TUNA_ASKED,
            TUNA_FED -> play(npc, "Talking to Thorkel (2)", base)
            ORE_ASKED -> {
                val task = OreTask.of(player)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                NO_ORE to { oreCarried(task) < task.count },
                                "If the player has the ore noted:" to
                                    {
                                        invTotal(inv, task.ore()) < task.count
                                    },
                                "If the player has the ore unnoted:" to
                                    {
                                        invTotal(inv, task.ore()) >= task.count
                                    },
                            ),
                        rewrites = { rewrite(it) },
                    )
                play(npc, "Talking to Thorkel (3)", hooks)
                if (oreCarried(task) >= task.count) deliverOre(npc, fromThorkel = true)
            }
            in SPY_MISSION until BRIDGES_DONE -> play(npc, "Talking to Thorkel (4)", base)
            in BRIDGES_DONE until COMPLETE -> with(tax) { thorkel(npc) }
            else -> runQuestSection(npc, npcDialogues.getValue("thorkel"), AFTER_QUEST)
        }
    }

    private suspend fun ProtectedAccess.talkThroneGuard(npc: Npc) {
        val title =
            if (state >= TUNA_ASKED) "Talking to the throne room guard (2)"
            else "Talking to the throne room guard"
        play(npc, title, SimpleQuestHooks(rewrites = { rewrite(it) }))
    }

    /* The townsfolk */

    private val townSpeakers: Map<String, NpcType> by lazy {
        mapOf(
            "Vanligga Gastfrihet" to FrisNpcs.vanligga,
            "Brendt" to FrisNpcs.brendt,
            "Grundt" to FrisNpcs.grundt,
        )
    }

    /** [section] of the quest transcript; after the quest, [own]'s "After completing" greeting. */
    private suspend fun ProtectedAccess.talkTownsfolk(npc: Npc, section: String, own: String?) {
        if (taxRound(npc)) return
        val hooks = shopHooks(npc)
        if (own != null && state >= COMPLETE) {
            runQuestSection(npc, npcDialogues.getValue(own), AFTER_QUEST, hooks)
        } else {
            runQuestSection(npc, dialogue, section, hooks, townSpeakers)
        }
    }

    /** The transcripts' empty action / "Trade interface opens" open the npc's generic store. */
    private fun ProtectedAccess.shopHooks(
        npc: Npc,
        conditions: Map<String, () -> Boolean> = emptyMap(),
    ): SimpleQuestHooks {
        val access = this
        val open = suspend {
            SHOPS[npc.type.id]?.let { ShopDirectory.open(access, it) }
            Unit
        }
        return SimpleQuestHooks(
            conditions = conditions,
            actions = mapOf("" to open, "Trade interface opens" to open),
            rewrites = { rewrite(it) },
        )
    }

    private suspend fun ProtectedAccess.talkRedAxe(npc: Npc, brendt: Boolean) {
        val section =
            when {
                state < ORE_GIVEN -> "Talking to Brendt or Grundt"
                brendt -> "Talking to Brendt after delivering the ore"
                else -> "Talking to Grundt after delivering the ore"
            }
        runQuestSection(
            npc,
            dialogue,
            section,
            SimpleQuestHooks(rewrites = { rewrite(it) }),
            townSpeakers,
        )
    }

    /**
     * Hring, Skuli and Raum: the costume remarks while the King's spy mission is on; otherwise
     * their own transcript's greeting (the Wiki has it only for after the quest; used throughout).
     */
    private suspend fun ProtectedAccess.talkMerchant(npc: Npc) {
        if (taxRound(npc)) return
        if (state in SPY_MISSION until BRIDGES_DONE) {
            val hooks =
                shopHooks(
                    npc,
                    mapOf(
                        "Without the full jester outfit equipped:" to { !wearsJesterOutfit() },
                        "With the full jester outfit equipped:" to { wearsJesterOutfit() },
                    ),
                )
            runQuestSection(npc, dialogue, "Talking to Skuli, Raum, or Hring", hooks)
            return
        }
        val own =
            when (npc.type.id) {
                FrisNpcs.hring.id -> "hring"
                FrisNpcs.skuli.id -> "skuli"
                else -> "raum"
            }
        runQuestSection(npc, npcDialogues.getValue(own), AFTER_QUEST, shopHooks(npc))
    }

    /** The King's taxes (and Vanligga's favour after them) take the talk while they're on. */
    private suspend fun ProtectedAccess.taxRound(npc: Npc): Boolean {
        val payer =
            when (npc.type.id) {
                FrisNpcs.flosi.id -> FremennikIslesTax.Payer.Flosi
                FrisNpcs.keepa.id -> FremennikIslesTax.Payer.Keepa
                FrisNpcs.vanligga.id -> FremennikIslesTax.Payer.Vanligga
                FrisNpcs.skuli.id -> FremennikIslesTax.Payer.Skuli
                FrisNpcs.raum.id -> FremennikIslesTax.Payer.Raum
                FrisNpcs.hring.id -> FremennikIslesTax.Payer.Hring
                else -> return false
            }
        if (state !in BRIDGES_DONE until COMPLETE) return false
        return with(tax) { taxpayer(npc, payer) }
    }

    /* The jester costume chest */

    /**
     * Magnus Gram while you collect the King's taxes (Wiki "Magnus Gram"): his banker menu gains
     * "I need to talk to you about tax." Claimed as an interceptor so the generic banker keeps his
     * Talk-to otherwise; the bank option opens the bank, the others end the chat.
     */
    private inner class TaxBanker : OpInterceptors.NpcOp {
        override fun claims(player: Player, npc: Npc, op: InteractionOp): Boolean =
            op == InteractionOp.Op1 &&
                (npc.type.id in FrisBankers.ids || npc.visType.id in FrisBankers.ids) &&
                player.questState(FREMENNIK_ISLES) in FremennikIslesTax.WINDOWS until FremennikIslesTax.SPY_AGAIN

        override suspend fun ProtectedAccess.run(npc: Npc, op: InteractionOp) {
            var bank = false
            val hooks = SimpleQuestHooks(options = mapOf("I'd like to access my bank account, please." to { bank = true }))
            runQuestSection(npc, dialogue, "Magnus Gram", hooks)
            if (bank) player.openBank(eventBus)
        }
    }

    private suspend fun ProtectedAccess.searchChest() {
        // The King's chest is his spymaster's: it is offered once he has given you the mission.
        if (state < SPY_MISSION) {
            mes("The chest is locked.") // Authored (not Wiki).
            return
        }
        while (true) {
            val missing = FrisObjs.jester.filter { (obj, _) -> !owns(obj) }
            if (missing.isEmpty()) {
                runQuestSection(
                    null,
                    chestDialogue,
                    "Searching the chest while owning the full costume",
                )
                return
            }
            if (inv.freeSpace() == 0) {
                runQuestSection(null, chestDialogue, "Searching the chest with a full inventory")
                return
            }
            var took = false
            val hooks =
                SimpleQuestHooks(
                    options =
                        FrisObjs.jester.associate { (obj, label) ->
                            label to suspend { took = invAdd(inv, obj).success }
                        },
                    visibility =
                        FrisObjs.jester.associate { (obj, label) -> label to { !owns(obj) } },
                    // One piece per pick; the chest is searched again for the next.
                    actions = mapOf("other" to suspend {}),
                )
            runQuestSection(null, chestDialogue, "Upon opening or searching the chest", hooks)
            if (!took) return
        }
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        invTotal(inv, obj) > 0 || invTotal(worn, obj) > 0

    private fun ProtectedAccess.wearsJesterOutfit(): Boolean =
        FrisObjs.jester.all { (obj, _) -> invTotal(worn, obj) > 0 }

    /** The Red Axe ore (Wiki: 8 tin at Mining 1, 7 coal at 2-54, 6 mithril at 55+; notes count). */
    internal enum class OreTask(
        val count: Int,
        val word: String,
        val label: String,
        val ore: () -> ObjType,
        val cert: () -> ObjType,
    ) {
        Tin(8, "eight", "tin", { FrisObjs.tin_ore }, { FrisObjs.cert_tin_ore }),
        Coal(7, "seven", "coal", { FrisObjs.coal }, { FrisObjs.cert_coal }),
        Mithril(6, "six", "mithril", { FrisObjs.mithril_ore }, { FrisObjs.cert_mithril_ore });

        companion object {
            fun forMining(level: Int): OreTask =
                when {
                    level >= 55 -> Mithril
                    level >= 2 -> Coal
                    else -> Tin
                }

            /** The task the King set (server varp `fris_ore_task`, 1..3); coal before it is set. */
            fun of(player: Player): OreTask =
                entries.getOrElse(player.vars[FrisVarps.ore_task] - 1) { Coal }
        }
    }

    companion object {
        /* The real OSRS values (RuneLite Quest Helper TheFremennikIsles). */
        const val STARTED = 5
        const val TUNA_ASKED = 10
        const val TUNA_FED = 20
        const val ORE_ASKED = 30
        const val ORE_GIVEN = 40
        const val SPY_MISSION = 50
        /** The bridges are repaired and reported: the King's tax collecting begins. */
        const val BRIDGES_DONE = 160
        const val COMPLETE = 340

        /** Wiki "The Fremennik Isles": "The king's reward for the ores is 5,000 coins." */
        const val ORE_REWARD = 5000

        private const val AFTER_QUEST = "After completing The Fremennik Isles"
        private const val KING_FIRST = "Talking to King Sorvott IV"
        private const val KING_TUNA = "Talking to King Sorvott IV (2)"
        private const val KING_ORE = "Talking to King Sorvott IV (3)"
        private const val KING_WAITING = "Talking to King Sorvott"
        private const val NO_TUNA = "If the player doesn't have the raw tuna:"
        private const val NO_ORE = "If the player doesn't have the ore:"
        private const val FEED_BOX = "You feed Hrafn the tuna."
        private const val TAKES_BOX =
            "Thorkel Silkbeard takes [six/seven/eight] lumps of [tin/coal/mithril]."
        private const val COINS_BOX = "Thorkel Silkbeard hands you [amount] coins."

        /** The generic-shops store each townsperson's "stock" answer opens (shops.tsv titles). */
        private val SHOPS: Map<Int, String> by lazy {
            mapOf(
                FrisNpcs.keepa.id to "Keepa Kettilon's store",
                FrisNpcs.flosi.id to "Flosi's Fishmongers",
                FrisNpcs.hring.id to "Ore store",
                FrisNpcs.skuli.id to "Weapons galore",
                FrisNpcs.raum.id to "Armour Shop",
            )
        }

        val FREMENNIK_ISLES =
            QuestDef(
                name = "The Fremennik Isles",
                varbit = { FrisVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "5,000 Construction XP",
                        "5,000 Crafting XP",
                        "10,000 Woodcutting XP",
                        "2 x 10,000 combat XP of your choice",
                        "Helm of Neitiznot",
                    ),
                scrollObj = { FrisObjs.helm },
                listRow = "quest_fremennikisles",
            )
    }
}

// Every cache ref The Fremennik Isles uses (re-check after cache updates).

internal object FrisBankers : NpcReferences() {
    /** Magnus Gram, Jatizso's banker: the `frisd_banker` multinpc and its children (deadman_mode). */
    val magnus = listOf(find("frisd_banker"), find("frisd_banker_normal"), find("frisd_banker_deadman"))
    val ids: Set<Int> by lazy { magnus.map { it.id }.toSet() }
}

internal object FrisNpcs : NpcReferences() {
    val gjuki = find("fris_r_king")
    val hrafn = find("fris_r_kingscat")
    val thorkel = find("fris_r_chancellor")
    val throne_guard = find("fris_r_guardizso")
    val keepa = find("frisd_cook")
    val vanligga = find("frisd_izso_landlady")
    val flosi = find("frisd_fishmerchant")
    val brendt = find("fris_red_axe_secretary")
    val grundt = find("fris_red_axe_trader")
    val hring = find("frisd_oremerchant")
    val skuli = find("frisd_weaponmerchant")
    val raum = find("frisd_armourmerchant")
    val ore_weapon_armour = listOf(hring, skuli, raum)
    val eric = find("frisd_beggertax")

    /* The ferries (FremennikIslesFerries). */
    val mord_rellekka = find("fris_r_ferryman_rellekka")
    val mord_jatizso = find("fris_r_ferryman_izso")
    val maria_rellekka = find("fris_r_ferry_rellikka")
    val maria_neitiznot = find("fris_r_ferry_iznot")
}

internal object FrisObjs : ObjReferences() {
    val raw_tuna = find("raw_tuna")
    val cert_raw_tuna = find("cert_raw_tuna")
    val tuna = find("tuna")
    val cert_tuna = find("cert_tuna")
    val tin_ore = find("tin_ore")
    val cert_tin_ore = find("cert_tin_ore")
    val coal = find("coal")
    val cert_coal = find("cert_coal")
    val mithril_ore = find("mithril_ore")
    val cert_mithril_ore = find("cert_mithril_ore")
    val coins = find("coins")
    val helm = find("fris_kingly_helm")

    /** Items the court takes (used on the King or Thorkel): the tuna and the three ores. */
    val court_items: List<ObjType> =
        listOf(raw_tuna, tin_ore, cert_tin_ore, coal, cert_coal, mithril_ore, cert_mithril_ore)

    /** The silly jester costume and the chest's option for each piece. */
    val jester: List<Pair<ObjType, String>> =
        listOf(
            find("frisd_jester_hat") to "Take the jester's hat.",
            find("frisd_jester_top") to "Take the jester's top.",
            find("frisd_jester_legs") to "Take the jester's tights.",
            find("frisd_jester_boots") to "Take the jester's boots.",
        )
}

internal object FrisLocs : LocReferences() {
    val chest_closed = find("fris_chest_closed")
    val chest_open = find("fris_chest_open")
}

internal object FrisVarBits : VarBitReferences() {
    val quest = find("fris_quest")
}

internal object FrisVarps : VarpReferences() {
    /** Server varp (65593): the King's ore task, [FremennikIsles.OreTask] ordinal + 1 (0 unset). */
    val ore_task = find("fris_ore_task")
}

internal object FrisVarpBuilds : VarpBuilder() {
    init {
        build("fris_ore_task")
        build("fris_tax_bag")
    }
}
