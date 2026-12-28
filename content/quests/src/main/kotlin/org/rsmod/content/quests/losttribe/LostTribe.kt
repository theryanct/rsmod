package org.rsmod.content.quests.losttribe

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onOpObj3
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.goblindiplomacy.GoblinDiplomacy.Companion.GOBLIN_DIPLOMACY
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Lost Tribe (OSRS Wiki). Cache quest varbit `lost_tribe_quest`, end state 11 (needs Goblin
 * Diplomacy and Rune Mysteries). The cache multis fix the stages: the cellar wall is shelves at 0,
 * rubble 1-3 and a hole from 4; Mistag gets his escort op at 9; castle Sigmund leaves at 10.
 * - 1 Sigmund (Lumbridge Castle) wants to know what happened in the cellar; one of the castle folk
 *   (the Cook, Hans, Bob, Father Aereck, Donie or Gee: random, server varp `lt_progress` bits 0-2)
 *   saw a goblin (2); 3 the Duke agrees to an investigation; 4 a pickaxe on the cellar rubble
 *   reopens the tunnel and turns up a brooch; 5 the Duke sends you to Reldo; 6 Reldo's bookcase
 *   has 'A History of the Goblin Race' (the Dorgeshuun symbol); 7 the goblin generals teach the
 *   old greetings; 8 the Goblin Bow greets Mistag in the mines (9). Still at 9: the Duke learns of
 *   them and says the silverware is missing (lt_progress bit 4); castle Sigmund's pickpocketed key
 *   opens his chest (H.A.M. robes); showing the Duke the robes -> 10 (Sigmund flees to the H.A.M.
 *   hideout, per the cache multis); the hideout crate holds the silverware, the Duke gives the
 *   treaty, Mistag takes it -> 11 (dbrow end state): 1 QP.
 *
 * Simplified: the greetings are chosen from a menu (OSRS checks the emote you perform), and the
 * leaders' meeting cutscene is its dialogue.
 */
class LostTribe
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(LostTribe::class.java, "lost_tribe") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Sigmund" to LtNpcs.sigmund,
            "Duke Horacio" to LtNpcs.duke,
            "Mistag" to LtNpcs.mistags.first(),
            "Ur-tag" to LtNpcs.urtag,
        )
    }

    override fun ScriptContext.startup() {
        JournalStages.register(LOST_TRIBE) { journalStep(it) }
        with(QuestTalk) {
            for (sigmund in LtNpcs.sigmunds) {
                register(npcTypes, sigmund, LOST_TRIBE, wants = { state < COMPLETE }) { talkSigmund(it) }
            }
            register(npcTypes, LtNpcs.duke, LOST_TRIBE, wants = { state in STARTED until COMPLETE }) { talkDuke(it) }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            onOpNpcU(LtNpcs.duke, LtObjs.silverware) { questTalk(it.npc, LtNpcs.duke) }
            for ((index, witness) in LtNpcs.witnesses.withIndex()) {
                register(npcTypes, witness.second, LOST_TRIBE, wants = { state in STARTED..SAW_GOBLIN }) {
                    askWitness(it, index)
                }
            }
            for (reldo in LtNpcs.reldos) {
                register(npcTypes, reldo, LOST_TRIBE, wants = { state == BROOCH_SHOWN }) {
                    runQuestSection(it, dialogue, "Talking to Reldo")
                }
            }
            for (general in LtNpcs.generals) {
                register(npcTypes, general, LOST_TRIBE, wants = { state == SYMBOL }) {
                    runQuestSection(it, dialogue, "The Goblin Generals")
                    setState(GENERALS)
                }
            }
            for (mistag in LtNpcs.mistags) {
                register(npcTypes, mistag, LOST_TRIBE, wants = { state in GENERALS until COMPLETE }) {
                    talkMistag(it)
                }
                onOpNpcU(mistag, LtObjs.treaty) { questTalk(it.npc, mistag) }
            }
            // The world spawns the op-less multinpc bases; clicks arrive on the base ids.
            forwardBase(npcTypes, LtNpcs.sigmund_base, LtNpcs.sigmund)
            forwardBase(npcTypes, LtNpcs.sigmund_ham_base, LtNpcs.sigmunds[1])
            forwardBase(npcTypes, LtNpcs.mistag_base, LtNpcs.mistags.first())
        }
        for (pickaxe in LtObjs.pickaxes) onOpLocU(LtLocs.rubble, pickaxe) { clearRubble() }
        onLocOpLabel(locTypes, LtLocs.cellar_hole, "Squeeze-through") { squeezeCellar() }
        onLocOpLabel(locTypes, LtLocs.bookcase, "Search") { searchBookcase() }
        onOpObj3(LtObjs.brooch) { takeBrooch(it.obj) }
        onNpcOpLabel(npcTypes, LtNpcs.sigmund, "Pickpocket") { pickpocketSigmund() }
        onOpNpc3(LtNpcs.sigmund_base) { pickpocketSigmund() }
        onLocOpLabel(locTypes, LtLocs.chest, "Open") { openChest() }
        onLocOpLabel(locTypes, LtLocs.crate, "Search") { searchCrate() }
        for (mistag in LtNpcs.mistags + LtNpcs.mistag_base) {
            onOpNpcU(mistag, LtObjs.brooch) {
                if (state < MET) runQuestSection(it.npc, dialogue, "Using Mistag's brooch on him before the peace treaty")
            }
        }
    }

    /**
     * Journal: each state shows the first step it reaches, moved on by the `lt_progress` witness /
     * informed bits and the brooch, robes, silverware and treaty carried. Reldo, reading the book
     * and the walks have no signal, so they stay on the step before. `null`: the pinned stage.
     */
    private fun journalStep(player: Player): Int? {
        val flags = player.vars[LtVarps.progress]
        val has = { obj: ObjType -> obj in player.inv }
        return when (player.questState(LOST_TRIBE)) {
            STARTED,
            SAW_GOBLIN -> if (flags and WITNESSED != 0) 3 else 2
            CONVINCED -> 4
            TUNNEL -> if (has(LtObjs.brooch)) 7 else 6
            BROOCH_SHOWN -> 8
            SYMBOL -> 12
            GENERALS -> 13
            MET,
            SIGMUND ->
                when {
                    flags and INFORMED == 0 -> 15
                    has(LtObjs.robes) -> 18
                    else -> 17
                }
            SILVERWARE ->
                when {
                    has(LtObjs.treaty) -> 22
                    has(LtObjs.silverware) -> 21
                    else -> 18
                }
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(LOST_TRIBE)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(LOST_TRIBE, value)
    }

    private fun ProtectedAccess.flags(): Int = player.vars[LtVarps.progress]

    private fun ProtectedAccess.setFlags(value: Int) {
        VarPlayerIntMapSetter.set(player, LtVarps.progress, value)
    }

    private fun ProtectedAccess.witness(): Int = (flags() and WITNESS_MASK) - 1

    private fun ProtectedAccess.give(obj: org.rsmod.game.type.obj.ObjType) {
        if (!carries(obj)) invAddOrDrop(objRepo, obj)
    }

    private fun ProtectedAccess.witnessName(): String = LtNpcs.witnesses.getOrNull(witness())?.first ?: "The cook"

    private fun ProtectedAccess.nameHooks(base: SimpleQuestHooks = SimpleQuestHooks()) =
        object : org.rsmod.content.quests.framework.QuestDialogueHooks by base {
            override fun rewrite(text: String): String = text.replace("[NPC]", witnessName())
        }

    /* Sigmund and the Duke */

    private suspend fun ProtectedAccess.talkSigmund(npc: Npc) {
        when (state) {
            0 -> {
                if (!player.isQuestComplete(GOBLIN_DIPLOMACY) || !player.isQuestComplete(RUNE_MYSTERIES)) {
                    startDialogue(npc) {
                        // Authored line (not Wiki): the quest's requirements aren't met.
                        chatNpc(neutral, "I'm far too busy for idle chat, I'm afraid.")
                    }
                    return
                }
                var start = false
                runQuestSection(npc, dialogue, "The Duke's Adviser", SimpleQuestHooks(options = mapOf("Yes." to { start = true })))
                if (start) {
                    setState(STARTED)
                    setFlags((flags() and WITNESS_MASK.inv()) or (random.of(0, LtNpcs.witnesses.size - 1) + 1))
                }
            }
            STARTED,
            SAW_GOBLIN ->
                if ((flags() and WITNESSED) != 0) {
                    runQuestSection(npc, dialogue, "Talking to Sigmund after talking to who saw the goblin", nameHooks())
                } else {
                    runQuestSection(npc, dialogue, "Talking to Sigmund again after starting the quest")
                }
            CONVINCED -> runQuestSection(npc, dialogue, "Talking to Sigmund again")
            TUNNEL -> runQuestSection(npc, dialogue, "Talking to Sigmund after opening the tunnel")
            BROOCH_SHOWN -> runQuestSection(npc, dialogue, "Talking to Sigmund")
            SYMBOL, GENERALS -> runQuestSection(npc, dialogue, "Speaking to Sigmund after the Goblin generals")
            MET,
            SIGMUND -> runQuestSection(npc, dialogue, "Talking to Sigmund (2)")
            else -> runQuestSection(npc, dialogue, "Talking to Sigmund before returning the silverware")
        }
    }

    private suspend fun ProtectedAccess.talkDuke(npc: Npc) {
        when (state) {
            STARTED,
            SAW_GOBLIN ->
                if ((flags() and WITNESSED) != 0) {
                    val hooks =
                        SimpleQuestHooks(
                            conditions =
                                mapOf(
                                    "If the player has completed Dragon Slayer I:" to {
                                        player.isQuestComplete(DRAGON_SLAYER)
                                    },
                                    "If the player has completed Rune Mysteries:" to {
                                        !player.isQuestComplete(DRAGON_SLAYER)
                                    },
                                )
                        )
                    runQuestSection(npc, dialogue, "Convincing Horacio", nameHooks(hooks), speakers)
                    setState(CONVINCED)
                } else {
                    runQuestSection(npc, dialogue, "Asking the Duke")
                }
            CONVINCED -> runQuestSection(npc, dialogue, "Talking to the Duke again")
            TUNNEL ->
                if (carries(LtObjs.brooch)) {
                    runQuestSection(npc, dialogue, "Showing the brooch to the Duke", speakers = speakers)
                    setState(BROOCH_SHOWN)
                } else {
                    runQuestSection(npc, dialogue, "Talking to the Duke after opening the tunnel")
                }
            SYMBOL, GENERALS -> runQuestSection(npc, dialogue, "Speaking to Duke Horacio after the Goblin generals")
            MET,
            SIGMUND ->
                when {
                    (flags() and INFORMED) == 0 -> {
                        runQuestSection(npc, dialogue, "Informing Duke Horacio/Sigmund", speakers = speakers)
                        setFlags(flags() or INFORMED)
                        setState(SIGMUND) // QH 8 -> 9: reveal Sigmund
                    }
                    // Castle Sigmund leaves for the H.A.M. hideout at 10 (cache multis).
                    carries(LtObjs.robes) -> {
                        runQuestSection(npc, dialogue, "Telling the Duke about Sigmund's H.A.M.-loving ways", speakers = speakers)
                        setState(SILVERWARE)
                    }
                    else -> runQuestSection(npc, dialogue, "Talking to the Duke again (2)")
                }
            SILVERWARE ->
                when {
                    carries(LtObjs.silverware) -> {
                        val hooks =
                            SimpleQuestHooks(
                                boxes =
                                    mapOf(
                                        "The Duke writes a document and signs it." to {
                                            give(LtObjs.treaty)
                                            false
                                        }
                                    )
                            )
                        runQuestSection(npc, dialogue, "Returning the silverware", hooks, speakers)
                        invDel(inv, LtObjs.silverware)
                        give(LtObjs.treaty)
                    }
                    else -> runQuestSection(npc, dialogue, "Talking to the Duke again (2)")
                }
            else -> runQuestSection(npc, dialogue, "Talking to Duke Horacio again")
        }
    }

    /* The witness */

    private suspend fun ProtectedAccess.askWitness(npc: Npc, index: Int) {
        val name = LtNpcs.witnesses[index].first
        if (index != witness()) {
            runQuestSection(npc, dialogue, ASK_SECTIONS.getValue(name))
            return
        }
        if ((flags() and WITNESSED) != 0) {
            runQuestSection(npc, dialogue, "Talking to them again")
            return
        }
        val nodes = witnessNodes(ASK_SECTIONS.getValue(name))
        startDialogue(npc) { QuestDialogueRunner(nameHooks()).run(this, nodes) }
        setFlags(flags() or WITNESSED)
        // QH 1 -> 2: the witness saw the goblin; go to the Duke.
        if (state == STARTED) setState(SAW_GOBLIN)
    }

    /**
     * The witness's own greeting and menu ([section], up to the Wiki's generic witness menu),
     * with its cellar option answered by the witness's account.
     */
    private fun witnessNodes(section: String): List<QuestDialogue.Node> {
        val account = witnessNodes()
        val own = dialogue.section(section)
        val firstSelect = own.indexOfFirst { it is QuestDialogue.Node.Select }
        val secondSelect = own.withIndex().indexOfFirst { (i, n) -> i > firstSelect && n is QuestDialogue.Node.Select }
        val menu = if (firstSelect >= 0 && secondSelect > firstSelect) own.subList(0, secondSelect) else own
        var replaced = false
        return menu.map { node ->
            if (!replaced && node is QuestDialogue.Node.Option && node.label.contains("what happened in the")) {
                replaced = true
                QuestDialogue.Node.Option(node.label).also { it.children += account }
            } else {
                node
            }
        }
    }

    /** The witness's account: the "Do you know..." option whose lines are spoken by [NPC]. */
    private fun witnessNodes(): List<QuestDialogue.Node> {
        val options = dialogue.section(WITNESS_SECTION).filterIsInstance<QuestDialogue.Node.Option>()
        val account =
            options.firstOrNull { option ->
                option.children.any { it is QuestDialogue.Node.Line && it.speaker == "NPC" }
            }
        return account?.children.orEmpty()
    }

    /* The cellar, the book and Mistag */

    private suspend fun ProtectedAccess.clearRubble() {
        if (state != CONVINCED) {
            mes("Nothing interesting happens.") // wrong state: the default reply
            return
        }
        if (stat(stats.mining) < MINING_LEVEL) {
            mes("You need a Mining level of $MINING_LEVEL to clear this rubble.") // Authored (not Wiki).
            return
        }
        runQuestSection(null, dialogue, "Opening the tunnel")
        // Authored line (not Wiki): the rubble cleared. The brooch lies on the tunnel floor (objs.toml).
        mes("You clear the rubble, revealing a tunnel.")
        setState(TUNNEL)
    }

    /**
     * The brooch on the tunnel floor (Wiki: "Grab the nearby brooch"; Quest Helper grabBrooch 3230,9610). Taken any
     * time from the tunnel's opening to the end of the quest while none is carried or banked, so a lost one is found
     * again where it lay (rsmod-backlog#1318). The ground spawn stays for the next player; a brooch dropped anywhere
     * else is taken as usual.
     */
    private suspend fun ProtectedAccess.takeBrooch(obj: Obj) {
        if (obj.coords != BROOCH_SPOT) {
            if (!inv.isFull() && objRepo.del(obj)) invAdd(inv, LtObjs.brooch)
            return
        }
        if (state !in TUNNEL until COMPLETE) {
            mes("Nothing interesting happens.") // not needed: the default reply
            return
        }
        if (invTotal(inv, LtObjs.brooch) + invTotal(bank, LtObjs.brooch) > 0) {
            mes("You already have the brooch.") // Authored (not Wiki).
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        invAdd(inv, LtObjs.brooch)
    }

    /**
     * The hole has a face on each side of its two walls: the cellar's (lost_tribe_cellar_wall, decor on 3219,9618, used
     * standing on that tile) and the tunnel's (lost_tribe_cellar_wall_back, 3221,9618, used from 3222). Which side the
     * player is on decides, not the clicked face: "west of the clicked face" sent a player at the cellar face (x = its x)
     * back into the cellar, so the tunnel was never reached (strict 50820822592).
     */
    private suspend fun ProtectedAccess.squeezeCellar() {
        telejump(if (player.coords.x < TUNNEL_SIDE.x) TUNNEL_SIDE else CELLAR_SIDE)
    }

    private suspend fun ProtectedAccess.searchBookcase() {
        if (state != BROOCH_SHOWN) {
            mes("You search the bookcase but find nothing of interest.")
            return
        }
        runQuestSection(null, dialogue, "A History of the Goblin Race")
        give(LtObjs.book)
        // QH 5 -> 6: the book read, straight to the Goblin generals (no Duke talk in OSRS).
        setState(SYMBOL)
    }

    private suspend fun ProtectedAccess.talkMistag(npc: Npc) {
        when (state) {
            GENERALS -> {
                runQuestSection(npc, dialogue, "Greetings", speakers = speakers)
                var bow = false
                startDialogue(npc) {
                    // Authored stand-in (not Wiki): OSRS checks which emote you perform.
                    bow = choice2("Perform the Goblin Bow.", true, "Perform the Goblin Salute.", false, title = "Greet Mistag")
                }
                val cond = if (bow) "If the player performs the Goblin Bow emote:" else "If the player performs the Goblin Salute emote:"
                val nodes =
                    dialogue.section("Greetings").filterIsInstance<QuestDialogue.Node.Cond>().firstOrNull { it.text == cond }?.children.orEmpty()
                startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, nodes) }
                if (bow) setState(MET)
            }
            MET,
            SIGMUND ->
                if ((flags() and INFORMED) != 0) {
                    runQuestSection(npc, dialogue, "Asking Mistag about the silverware")
                } else {
                    runQuestSection(npc, dialogue, "Talking to Mistag after first contact")
                }
            SILVERWARE ->
                if (carries(LtObjs.treaty)) {
                    runQuestSection(npc, dialogue, "Delivering the treaty", speakers = speakers)
                    runQuestSection(null, dialogue, "Cut scene: A meeting of leaders", speakers = speakers)
                    invDel(inv, LtObjs.treaty)
                    completeQuest(LOST_TRIBE)
                } else {
                    runQuestSection(npc, dialogue, "Talking to Mistag after first contact")
                }
        }
    }

    /* Sigmund's key, the chest and the H.A.M. hideout */

    private suspend fun ProtectedAccess.pickpocketSigmund() {
        if (stat(stats.thieving) < THIEVING_LEVEL) {
            mes("You need a Thieving level of $THIEVING_LEVEL to pickpocket Sigmund.") // Authored (not Wiki).
            return
        }
        if (state !in MET..SIGMUND || (flags() and INFORMED) == 0 || carries(LtObjs.key)) {
            mes("You find nothing of interest.")
            return
        }
        runQuestSection(null, dialogue, "Pickpocketing Sigmund's key")
        give(LtObjs.key)
    }

    private suspend fun ProtectedAccess.openChest() {
        val hasKey = carries(LtObjs.key)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has the key:" to { hasKey },
                        "If the player doesn't have the key:" to { !hasKey },
                    )
            )
        runQuestSection(null, dialogue, "Opening Sigmund's chest", hooks)
        if (hasKey && state in MET..SIGMUND && (flags() and INFORMED) != 0) give(LtObjs.robes)
    }

    private suspend fun ProtectedAccess.searchCrate() {
        if (state != SILVERWARE || carries(LtObjs.silverware)) {
            mes("The crate is empty.")
            return
        }
        runQuestSection(null, dialogue, "Searching the H.A.M. hideout")
        give(LtObjs.silverware)
    }

    companion object {
        /** Wiki: 17 Mining (boostable) to clear the cellar rubble; 13 Thieving to pickpocket Sigmund. */
        private const val MINING_LEVEL = 17
        private const val THIEVING_LEVEL = 13
        const val STARTED = 1
        // QH 2 (goTalkToDukeAfterHans). Ryan unstarted (2026-11-30): no migration.
        const val SAW_GOBLIN = 2
        const val CONVINCED = 3
        const val TUNNEL = 4
        const val BROOCH_SHOWN = 5
        // Real OSRS values (Quest Helper TheLostTribe 0..10): 6 generals, 7 Mistag, 8 Duke, 9 Sigmund,
        // 10 peace. Ryan unstarted: no migration.
        const val SYMBOL = 6
        const val GENERALS = 7
        const val MET = 8
        const val SIGMUND = 9
        const val SILVERWARE = 10
        const val COMPLETE = 11

        private const val WITNESS_MASK = 0x7

        /** The Wiki's generic witness menu (cook, Hans, Bob, Aereck, Donie or Gee: whoever saw it). */
        const val WITNESS_SECTION = "Talking to the NPC who saw the goblin"
        private const val WITNESSED = 1 shl 3
        /** The Duke has told you about the missing silverware (still stage 9). */
        private const val INFORMED = 1 shl 4

        /** Either side of the cellar's hole (3220,9618). */
        private val CELLAR_SIDE = CoordGrid(3218, 9618, 0)
        private val TUNNEL_SIDE = CoordGrid(3222, 9618, 0)

        /** The brooch's ground spawn (quests objs.toml; Quest Helper grabBrooch). */
        private val BROOCH_SPOT = CoordGrid(3230, 9610, 0)

        private val ASK_SECTIONS =
            mapOf(
                "The cook" to "Asking the Cook",
                "Hans" to "Asking Hans",
                "Bob" to "Asking Bob",
                "Father Aereck" to "Asking Father Aereck",
                "Donie" to "Asking Donie or Gee",
                "Gee" to "Asking Donie or Gee",
            )

        val LOST_TRIBE =
            QuestDef(
                name = "The Lost Tribe",
                varbit = { LtVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("Access to the Dorgesh-Kaan mine", "The Goblin Bow and Salute emotes"),
                scrollObj = { LtObjs.brooch },
                listRow = "quest_losttribe",
            )
    }
}

// Every cache ref The Lost Tribe uses (re-check after cache updates).

internal object LtNpcs : NpcReferences() {
    val sigmund = find("lost_tribe_sigmund_there")
    val sigmund_base = find("lost_tribe_sigmund")
    val sigmund_ham_base = find("lost_tribe_sigmund_ham")
    val mistag_base = find("lost_tribe_mistag")
    val sigmunds = listOf(sigmund, find("lost_tribe_sigmund_ham_there"))
    val duke = find("duke_of_lumbridge")
    val urtag = find("dorgesh_urtaq")
    val reldos = listOf(find("reldo_normal"), find("reldo_withbook"))
    val generals = listOf(find("general_wartface_green"), find("general_bentnoze_red"))
    val mistags =
        listOf(find("lost_tribe_mistag_1op"), find("lost_tribe_mistag_2ops"), find("lost_tribe_mistag_3ops"))

    /** Who may have seen the goblin (one, chosen per player): the Wiki's "Asking ..." sections. */
    val witnesses: List<Pair<String, NpcType>> =
        listOf(
            "The cook" to find("cook"),
            "Hans" to find("hans"),
            "Bob" to find("bob"),
            "Father Aereck" to find("father_aereck"),
            "Donie" to find("lumbridge_guide2_woman"),
            "Gee" to find("lumbridge_guide2_man"),
        )
}

internal object LtLocs : LocReferences() {
    val rubble = find("lost_tribe_cellar_hole_blocking")
    val cellar_hole = find("lost_tribe_cavewall_hole_walldecor")
    val bookcase = find("lost_tribe_bookcase")
    val chest = find("lost_tribe_chest")
    val crate = find("lost_tribe_crate")
}

internal object LtObjs : ObjReferences() {
    val brooch = find("lost_tribe_brooch")
    val book = find("lost_tribe_book")
    val key = find("lost_tribe_chest_key")
    val silverware = find("lost_tribe_silverware")
    val treaty = find("lost_tribe_treaty")
    val robes = find("ham_robe")
    val pickaxes =
        listOf(
            "bronze_pickaxe", "iron_pickaxe", "steel_pickaxe", "black_pickaxe", "mithril_pickaxe",
            "adamant_pickaxe", "rune_pickaxe", "dragon_pickaxe", "infernal_pickaxe", "crystal_pickaxe",
        ).map { find(it) }
}

internal object LtVarBits : VarBitReferences() {
    val quest = find("lost_tribe_quest")
}

internal object LtVarps : VarpReferences() {
    /** Server varp (65794): bits 0-2 the witness (1-6), bit 3 the witness heard, bit 4 informed. */
    val progress = find("lt_progress")
}

internal object LtVarpBuilds : VarpBuilder() {
    init {
        build("lt_progress")
    }
}
