package org.rsmod.content.quests.wanted

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.entertheabyss.EnterTheAbyss
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.takeAll
import org.rsmod.content.quests.losttribe.LostTribe.Companion.LOST_TRIBE
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive.Companion.RECRUITMENT_DRIVE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wanted! (OSRS Wiki). The quest var is the cache's `wanted_main` varbit (varp `quest_wanted` bits
 * 0-10, the one cs2 4024's quest list reads; dbrow `quest_wanted` end state 11). 1 QP, 5,000
 * Slayer xp. Requires Recruitment Drive, The Lost Tribe, Priest in Peril, Enter the Abyss and 32
 * quest points (dbrow column 26).
 *
 * Stages (ours): 0, 1 told Sir Tiffy yes, 2 heard Tiffy's plan, 3 saw Sir Amik (declined or became
 * his squire: `wanted_joke_option` 1), 4 Tiffy arranged the crisis, 5 deputised, 6 Tiffy explained
 * the Commorb, 7 has the Commorb, 8 Savant briefed (records + dossiers), 9 the hunt (both hints in),
 * 10 Solus defeated (take his hat to Amik), 11 complete.
 *
 * Stage 8 sub-steps (cache varbits): `wanted_lord_d_exposition` 1 once Daquarius refused,
 * `wanted_black_knight_dead` 1 after a Black Knight kill near him, `wanted_daquarius_hint` 1 once he
 * told of the fur, `wanted_zammy_mage_hint` 1 the mage named his price, 2 paid (20 essence). Both
 * hints -> stage 9.
 *
 * The hunt (stage 9) uses the cache `wanted_mission<N>` (Solus is at location N) and
 * `wanted_mission<N>complete` (visited) varbits. Location numbers are ours (see [SPOTS]): 1 Canifis,
 * 2 Champions' Guild, 3 Dorgesh-Kaan mine, 4 rune essence mine, 5-19 the fifteen random clue spots.
 * The order is Wiki: Canifis, random, Champions' Guild, random, Dorgesh-Kaan mine, random, essence
 * mine. Scan (Commorb op 1) within a few tiles of the active location to find Solus; anywhere else
 * gives one of Savant's ten failed-scan answers. Each find hands over the clue item for the next
 * location.
 *
 * Simplifications (Authored, not Wiki):
 * - The chase is a sequence of Commorb readings: Contact (op 2) gives Savant's clue line for the
 *   active location and then offers "Teleport me there." (Authored), which jumps to that location
 *   (many of them - Dorgesh-Kaan mine, Lumbridge Swamp caves - aren't reachable otherwise yet). The
 *   "Approaching Canifis" briefing plays on the first Scan or Contact in Canifis, not on arrival.
 * - Solus is never spawned for the scan reveals (chatheads only). Second spot: you are thrown to
 *   Camelot after the talk. Fourth spot: the Flames of Zamorak hit 80% of current hitpoints
 *   (never lethal) and you land in Falador castle's courtyard. Dorgesh-Kaan: the woman is a chathead
 *   and the stun is skipped. Sixth spot: the summoned Black Knight (cache npc) attacks. The essence
 *   mine is active as soon as it appears (Wiki: "It is not necessary to kill the Black Knight; you can simply
 *   run away."), and Savant hands over the essence clue on the next Contact; that clue is owed in the
 *   saved [WantedVarps.essence_due] until it is handed over, so a relog or restart keeps it.
 * - Final fight: Scan or Contact anywhere in the rune essence mine (no instance, no rangers
 *   cutscene) spawns `wanted_solus_attackable` (cache combat stats, 40 hp) to fight normally. Its
 *   death gives Solus's hat; "After defeating Solus" plays on the next Contact.
 * - Daquarius' Black Knight kill: any "Black Knight" killed within 40 tiles of him after he refused
 *   counts; his "Stop!" line is shown as a game message, the rest on the next Talk-to.
 * - The Mage of Zamorak: the Wilderness first meeting is Enter the Abyss (a requirement);
 *   either cache mage variant works anywhere; he wants Daquarius' hint first (Authored line). 20
 *   rune or 20 pure essence are taken up front once you have them.
 * - Commorb dossiers have no Wiki text (the Wiki shows images): an Authored box says so.
 * - Sir Tiffy's "Ask about buying armour" / "Can I switch respawns" options do nothing, Amik's
 *   Asgarnian ale errand only plays the Wiki lines. The kill score and Sir Vyvin's armoury are
 *   [WhiteKnightArmoury].
 * - A lost Commorb is replaced free by Tiffy; a lost hat by Savant.
 */
class Wanted
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val spawns: TempSpawns,
    private val rng: GameRandom,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Wanted::class.java, "wanted") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Sir Tiffy Cashien" to npcTypes[WantedNpcs.tiffy],
            "Sir Amik Varze" to npcTypes[WantedNpcs.amik],
            "Savant" to npcTypes[WantedNpcs.savant],
            "Solus Dellagar" to npcTypes[WantedNpcs.solus],
            "Solus" to npcTypes[WantedNpcs.solus],
            "Lord Daquarius" to npcTypes[WantedNpcs.daquarius],
            "Mage of Zamorak" to npcTypes[WantedNpcs.mage_wild],
            "Woman" to npcTypes[WantedNpcs.woman],
            "Black Knight" to npcTypes[WantedNpcs.summoned_knight],
        )
    }

    // Fight npcs are QUEST BLOCK 2 TempSpawns (per uid + key, owner-credited, despawned on logout,
    // re-spawned by redoing the step): a relog mid-fight never leaves an uncreditable npc (skilling
    // sweep, same class as Slug Menace's Prince). transient: Savant's after-Solus call, by uid (a
    // server restart drops it; the clue is re-asked through Savant). The essence clue is saved instead.
    private val justDefeated = HashSet<Int>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, WantedNpcs.tiffy, WANTED, wants = { wantsTiffy() }) { talkTiffy(it) }
            register(npcTypes, WantedNpcs.amik, WANTED, wants = { wantsAmik() }) { talkAmik(it) }
            register(npcTypes, WantedNpcs.daquarius, WANTED, wants = { briefed() || stage in HUNT..DEFEATED }) {
                talkDaquarius(it)
            }
            for (mage in listOf(WantedNpcs.mage_wild, WantedNpcs.mage_varrock)) {
                register(npcTypes, mage, WANTED, wants = { briefed() }) { talkMage(it) }
            }
            // The Varrock chapel mage (edgeb) runs the Wilderness mage's conversations, as Enter the
            // Abyss forwards it (shared, idempotent): a register here would double-bind its Talk-to.
            forwardBase(npcTypes, WantedNpcs.mage_chapel, WantedNpcs.mage_wild)
        }
        // QUEST BLOCK 4: using the ale or Solus' hat on Sir Amik runs his Talk-to (hand-in).
        with(HandIns) { useOnTalk(WantedNpcs.amik, WantedObjs.ale, WantedObjs.hat) }
        onHeldOpLabel(objTypes, WantedObjs.orb, "Scan") { scan() }
        onHeldOpLabel(objTypes, WantedObjs.orb, "Contact") { contact() }
        onHeldOpLabel(objTypes, WantedObjs.orb, "Playback") { playback() }
        onEvent<NpcKilledEvent> { npcKilled(this) }
    }

    private val ProtectedAccess.stage: Int
        get() = player.questState(WANTED)

    private fun ProtectedAccess.setStage(value: Int) {
        player.setQuestState(WANTED, value)
    }

    private suspend fun ProtectedAccess.section(npc: Npc?, title: String, hooks: QuestDialogueHooks = WantedHooks()) {
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /** Runs [nodes] inside an open dialogue (a transcript "below" or a nested Wiki branch). */
    private suspend fun Dialogue.runNodes(nodes: List<Node>, hooks: QuestDialogueHooks) {
        QuestDialogueRunner(hooks, speakers).run(this, nodes)
    }

    /** The nodes reached by following option labels / condition texts down from [section]. */
    private fun path(section: String, vararg labels: String): List<Node> {
        var nodes = dialogue.section(section)
        for (label in labels) {
            val next =
                nodes.first { (it is Node.Option && it.label == label) || (it is Node.Cond && it.text == label) }
            nodes = next.children
        }
        return nodes
    }

    private fun ProtectedAccess.hasAnywhere(obj: ObjType): Boolean =
        carries(obj) || invTotal(bank, obj) > 0

    /* Sir Tiffy Cashien (Falador Park) */

    private fun ProtectedAccess.eligible(): Boolean =
        player.isQuestComplete(RECRUITMENT_DRIVE) &&
            player.isQuestComplete(LOST_TRIBE) &&
            player.isQuestComplete(PRIEST_IN_PERIL) &&
            EnterTheAbyss.isComplete(player) &&
            player.questPoints >= REQUIRED_QP

    private fun ProtectedAccess.wantsTiffy(): Boolean =
        player.isQuestComplete(RECRUITMENT_DRIVE) &&
            !player.isQuestComplete(WANTED) &&
            (stage > 0 || eligible())

    private suspend fun ProtectedAccess.talkTiffy(npc: Npc) {
        // A lost Commorb is replaced at any point after it was handed out (Savant replaces a lost hat
        // through it, so stage 10 needs it too).
        if (stage in HAS_ORB..DEFEATED && !hasAnywhere(WantedObjs.orb)) {
            val hooks = WantedHooks(options = mapOf(ASK to act { invAddOrDrop(objRepo, WantedObjs.orb) }))
            runQuestSection(npc, dialogue, "Claiming another Communication Orb from Tiffy", hooks, speakers)
            return
        }
        when (stage) {
            0 -> startQuest(npc)
            STARTED,
            ASKED_PLAN -> runQuestSection(npc, dialogue, CONTINUING, planHooks(), speakers)
            AMIK_VISITED ->
                if (vars[WantedVarbits.joke] == 1) {
                    setStage(CRISIS)
                    runQuestSection(npc, dialogue, "Talking to Sir Tiffy after agreeing to be Amik's Squire", speakers = speakers)
                } else {
                    val hooks = WantedHooks(options = mapOf(ASK to { if (stage == AMIK_VISITED) setStage(CRISIS) }))
                    runQuestSection(npc, dialogue, "Talking to Sir Tiffy after declining to be Amik's Squire", hooks, speakers)
                }
            CRISIS -> runQuestSection(npc, dialogue, "Talking to Sir Tiffy before revisiting Sir Amik", speakers = speakers)
            DEPUTISED,
            ORB_EXPLAINED -> missionDetails(npc)
            in HAS_ORB..HUNT ->
                runQuestSection(npc, dialogue, "Talking to Tiffy before using the Communication Orb", speakers = speakers)
            else -> runQuestSection(npc, dialogue, "Talking to Tiffy", speakers = speakers)
        }
    }

    /** Sets stage 2 the first time the player asks about the plan. */
    private fun ProtectedAccess.planHooks(): WantedHooks =
        WantedHooks(
            options =
                mapOf(
                    "Yes." to { if (stage == 0) setStage(STARTED) },
                    ASK to { if (stage == STARTED) setStage(ASKED_PLAN) },
                ),
            dialogueActions =
                mapOf(
                    // "Starting off" -> "Ask about the Wanted! Quest" continues in the next Wiki section.
                    "below" to dlg { hooks -> runNodes(dialogue.branch(CONTINUING, ASK), hooks) },
                ),
        )

    private suspend fun ProtectedAccess.startQuest(npc: Npc) {
        runQuestSection(npc, dialogue, "Starting off", planHooks(), speakers)
    }

    private suspend fun ProtectedAccess.missionDetails(npc: Npc) {
        var yes = 0
        var buying = false
        fun materials(): Int =
            listOf(WantedObjs.law, WantedObjs.gem, WantedObjs.glass).count { carries(it) }
        val hooks =
            WantedHooks(
                conditions =
                    mapOf(
                        "If the player does not have enough inventory space:" to { !inv.hasFreeSpace() },
                        MONEY to { inv.hasFreeSpace() && invTotal(inv, WantedObjs.coins) >= ORB_PRICE },
                        "If the player doesn't have the materials:" to { materials() == 0 },
                        "If the player has one of the items needed:" to { materials() in 1..2 },
                        "If the player has all the materials:" to { materials() == 3 },
                    ),
                options =
                    mapOf(
                        ASK to { if (stage == DEPUTISED) setStage(ORB_EXPLAINED) },
                        "Buy One" to { buying = true },
                        "YES" to {
                            // The second YES ("Then you wish to purchase...?") buys the orb.
                            yes++
                            if (yes == 2 && invTotal(inv, WantedObjs.coins) >= ORB_PRICE) {
                                invDel(inv, WantedObjs.coins, ORB_PRICE)
                                invAddOrDrop(objRepo, WantedObjs.orb)
                                if (stage < HAS_ORB) setStage(HAS_ORB)
                            }
                        },
                    ),
                dialogueOptions =
                    mapOf(
                        "Yes" to dlg { hooks ->
                            // "Have One Made" -> Yes (the Wiki says only "above"): Tiffy makes it and
                            // explains it with the bought orb's lines.
                            if (access.materials3()) {
                                access.takeAll(WantedObjs.law to 1, WantedObjs.gem to 1, WantedObjs.glass to 1)
                                access.invAddOrDrop(objRepo, WantedObjs.orb)
                                if (stage < HAS_ORB) setStage(HAS_ORB)
                                runNodes(path(MISSION, ASK, "Buy One", MONEY, "YES", "YES"), hooks)
                            }
                        },
                    ),
            )
        runQuestSection(npc, dialogue, MISSION, hooks, speakers)
        // Enough room but not 10,000 coins: the Wiki's "NO" answer (bring the components instead).
        if (buying && inv.hasFreeSpace() && invTotal(inv, WantedObjs.coins) < ORB_PRICE && !carries(WantedObjs.orb)) {
            startDialogue(npc) { runNodes(path(MISSION, ASK, "Buy One", MONEY, "NO"), hooks) }
        }
    }

    private fun ProtectedAccess.materials3(): Boolean =
        carries(WantedObjs.law) && carries(WantedObjs.gem) && carries(WantedObjs.glass)

    /* Sir Amik Varze (White Knights' Castle) */

    // Tiffy starts the quest; before that Amik has nothing for it (SharedNpcTalk "over" at 0).
    private fun ProtectedAccess.wantsAmik(): Boolean =
        stage >= STARTED &&
            player.isQuestComplete(RECRUITMENT_DRIVE) &&
            !player.isQuestComplete(WANTED)

    private suspend fun ProtectedAccess.talkAmik(npc: Npc) {
        when (stage) {
            0,
            STARTED -> {
                val hooks = WantedHooks(conditions = mapOf(NOT_ASKED to { true }))
                section(npc, FIRST_AMIK, hooks)
            }
            ASKED_PLAN -> {
                val initiate = WantedObjs.initiate.any { invTotal(worn, it) > 0 }
                val hooks =
                    WantedHooks(
                        conditions =
                            mapOf(
                                NOT_ASKED to { false },
                                "If the player is wearing Initiate Armour:" to { initiate },
                            ),
                        options =
                            mapOf(
                                "Yes please!" to {
                                    vars[WantedVarbits.joke] = 1
                                    setStage(AMIK_VISITED)
                                },
                                "No, not right now..." to {
                                    vars[WantedVarbits.joke] = 0
                                    setStage(AMIK_VISITED)
                                },
                            ),
                    )
                section(npc, FIRST_AMIK, hooks)
            }
            AMIK_VISITED ->
                when {
                    vars[WantedVarbits.joke] == 0 -> section(npc, "Talking to Sir Amik after refusing to become his squire")
                    carries(WantedObjs.ale) -> {
                        invDel(inv, WantedObjs.ale, 1)
                        section(npc, "Returning with Asgarnian Ale")
                    }
                    else -> section(npc, "Talking to Sir Amik after becoming his squire")
                }
            CRISIS -> {
                val hooks =
                    WantedHooks(options = mapOf("Sure, I'll help you!" to { if (stage == CRISIS) setStage(DEPUTISED) }))
                section(npc, "Falador Castle: Second visit to Sir Amik", hooks)
            }
            in DEPUTISED..HUNT -> section(npc, "Talking to Sir Amik after agreeing to go after Solus")
            else -> finishWithAmik(npc)
        }
    }

    private suspend fun ProtectedAccess.finishWithAmik(npc: Npc) {
        val has = carries(WantedObjs.hat)
        val banked = invTotal(bank, WantedObjs.hat) > 0
        val hooks =
            WantedHooks(
                conditions =
                    mapOf(
                        "If the player lost the hat:" to { !has && !banked },
                        "If the player has the hat in the bank:" to { !has && banked },
                        "If the player has the hat:" to { has },
                    ),
            )
        section(npc, "Talking to Sir Amik", hooks)
        if (!has || !carries(WantedObjs.hat) || player.isQuestComplete(WANTED)) return
        invDel(inv, WantedObjs.hat, 1)
        statAdvance(stats.slayer, REWARD_SLAYER_XP * xpMods.get(player, stats.slayer))
        // Mod Ash: the White Knight kill score gets +100 at the end of the quest.
        WhiteKnightArmoury.add(player, WhiteKnightArmoury.QUEST_BONUS)
        completeQuest(WANTED)
    }

    /* Lord Daquarius (Black Knights' base, Taverley Dungeon) */

    private suspend fun ProtectedAccess.talkDaquarius(npc: Npc) {
        when {
            stage > HAS_ORB || vars[WantedVarbits.daq_hint] > 0 ->
                section(npc, "Talking to Lord Daquarius after learning about Solus")
            vars[WantedVarbits.exposition] == 0 -> {
                vars[WantedVarbits.exposition] = 1
                section(npc, "Lord Daquarius")
            }
            vars[WantedVarbits.knight_dead] == 1 -> {
                vars[WantedVarbits.daq_hint] = 1
                checkHints()
                section(npc, "Talking to Lord Daquarius after killing a Black Knight")
            }
            else -> section(npc, "Talking to Lord Daquarius again before killing any knights")
        }
    }

    private fun daquariusKnightKilled(player: Player, knight: Npc) {
        if (player.questState(WANTED) != HAS_ORB || player.vars[WantedVarbits.intel] != 1) return
        if (player.vars[WantedVarbits.exposition] != 1 || player.vars[WantedVarbits.daq_hint] != 0) return
        if (player.vars[WantedVarbits.knight_dead] == 1) return
        val at = knight.coords
        if (at.level != DAQUARIUS.level || at.chebyshevDistance(DAQUARIUS) > DAQUARIUS_RANGE) return
        VarPlayerIntMapSetter.set(player, WantedVarbits.knight_dead, 1)
        // Wiki line ("After killing a Black Knight"), shown as a message (no dialogue from a death event).
        player.mes("Lord Daquarius: Stop! I will tell you what you want! Please... leave my men be...")
    }

    /* The Mage of Zamorak (Varrock chapel) */

    private suspend fun ProtectedAccess.talkMage(npc: Npc) {
        // Before Lord Daquarius' lead the mage repeats his Wiki conversation (was an authored
        // Savant line after the first talk: SharedNpcTalk found no dialogue at stage 8).
        when {
            vars[WantedVarbits.mage_hint] == 0 || vars[WantedVarbits.daq_hint] == 0 -> {
                val hooks =
                    WantedHooks(options = mapOf("Solus Dellagar." to { vars[WantedVarbits.mage_hint] = 1 }))
                section(npc, "Zamorakian Mage", hooks)
            }
            else -> essenceDeal(npc)
        }
    }

    private suspend fun ProtectedAccess.essenceDeal(npc: Npc) {
        if (vars[WantedVarbits.daq_hint] == 0) {
            startDialogue(npc) {
                // Authored (not Wiki).
                chatNpcSpecific("Savant", speakers.getValue("Savant"), neutral, "{player}, we should find out what Lord Daquarius knows before we deal with this mage.".replace("{player}", player.displayName))
            }
            return
        }
        val rune = invTotal(inv, WantedObjs.essence)
        val pure = invTotal(inv, WantedObjs.pure_essence)
        val paid =
            when {
                rune >= ESSENCE_PRICE -> WantedObjs.essence
                pure >= ESSENCE_PRICE -> WantedObjs.pure_essence
                else -> null
            }
        if (paid != null) {
            invDel(inv, paid, ESSENCE_PRICE)
            vars[WantedVarbits.mage_hint] = 2
            checkHints()
        }
        val hooks =
            WantedHooks(
                conditions =
                    mapOf(
                        "If the player does not have essence:" to { paid == null && rune + pure == 0 },
                        "If the player has less than 20 essence:" to { paid == null && rune + pure > 0 },
                        "If the player has 20 essence:" to { paid != null },
                    ),
            )
        section(npc, "The essence deal", hooks)
    }

    /** QH 8 after Savant's briefing (`wanted_commorb_intel` = 1, Quest Helper's gotAssignmentDetailsFromSavant). */
    private fun ProtectedAccess.briefed(): Boolean = stage == HAS_ORB && vars[WantedVarbits.intel] == 1

    private fun ProtectedAccess.checkHints() {
        if (briefed() && vars[WantedVarbits.daq_hint] > 0 && vars[WantedVarbits.mage_hint] >= 2) {
            setStage(HUNT)
        }
    }

    /* The Commorb */

    private suspend fun ProtectedAccess.contact() {
        when (stage) {
            HAS_ORB ->
                if (vars[WantedVarbits.intel] == 0) {
                    vars[WantedVarbits.contacted] = 1
                    vars[WantedVarbits.intel] = 1
                    section(null, CONTACT_FIRST)
                } else {
                    section(null, "Contacting Savant again", againHooks())
                }
            HUNT -> contactHunt()
            DEFEATED ->
                if (justDefeated.remove(player.uid.packed)) {
                    section(null, "After defeating Solus")
                } else {
                    val lost = !hasAnywhere(WantedObjs.hat)
                    val hooks = WantedHooks(conditions = mapOf("If the player lost the hat:" to { lost }))
                    section(null, "Communicating with Savant after defeating Solus", hooks)
                    if (lost && !hasAnywhere(WantedObjs.hat)) invAddOrDrop(objRepo, WantedObjs.hat)
                }
            else -> mes("There is no answer.") // Authored (not Wiki).
        }
    }

    /** "Contacting Savant again"-style menus: Savant / Temple Knights / Nothing replay the first answers. */
    private fun againHooks(onAssignment: () -> Unit = {}): WantedHooks =
        WantedHooks(
            options = mapOf("Current Assignment" to { onAssignment() }),
            dialogueOptions =
                mapOf(
                    "Savant" to dlg { hooks -> runNodes(dialogue.branch(CONTACT_FIRST, "Savant"), hooks) },
                    "The Temple Knights" to dlg { hooks ->
                        runNodes(dialogue.branch(CONTACT_FIRST, "The Temple Knights"), hooks)
                    },
                    "Nothing" to dlg { hooks -> runNodes(dialogue.branch(CONTACT_FIRST, "Nothing"), hooks) },
                ),
        )

    private suspend fun ProtectedAccess.contactHunt() {
        val spot = activeSpot()
        if (spot == null || spot.mission == CANIFIS) {
            if (spot == null && inCanifis()) {
                approachCanifis()
            } else {
                section(null, "Talking to Savant again afterwards", againHooks())
            }
            return
        }
        if (spot.mission == ESSENCE_MINE) {
            if (player.vars[WantedVarps.essence_due] == 1) {
                // Owed until "Savant transfers the item to you." gives it (a chat closed earlier keeps it owed).
                if (!inv.hasFreeSpace() && invTotal(inv, WantedObjs.pure_essence_noted) == 0) {
                    mes("You need a free inventory space for Savant's scan results.") // Authored (not Wiki).
                    return
                }
                val hooks = clueHooks(SpotClue({ WantedObjs.pure_essence_noted }, ESSENCE_COUNT), onGive = { setEssenceDue(player, false) })
                section(null, "After the Black Knight is defeated", hooks)
                return
            }
            if (inMine()) {
                finalFight()
                return
            }
        }
        var asked = false
        val hooks = againHooks { asked = true }
        val withHint =
            WantedHooks(
                conditions = { text -> text == spot.hintCond },
                options = mapOf("Current Assignment" to { asked = true }),
                dialogueOptions = hooks.dialogueOptions,
            )
        section(null, "Talking to Savant again", withHint)
        if (!asked) return
        if (spot.hintCond == BEAR_FUR) {
            startDialogue {
                // Authored (not Wiki): the Wiki transcript has no line for the bear fur clue.
                chatNpcSpecific("Savant", speakers.getValue("Savant"), neutral, "The clue was that Solus is somewhere where you might find fur for sale...")
            }
        }
        // Authored (not Wiki): the hunt's teleport-to-hint simplification.
        var go = false
        // Authored (not Wiki): teleport offer.
        startDialogue { go = choice2("Teleport me there.", true, "No, thanks.", false) }
        if (go) {
            telejump(spot.tele)
            delay(1)
        }
    }

    private suspend fun ProtectedAccess.playback() {
        if (vars[WantedVarbits.intel] == 0) {
            startDialogue { mesbox("You have no previous information recorded for playback.") }
            return
        }
        var picked = ""
        val inCastle = inCastle()
        val hooks =
            WantedHooks(
                conditions =
                    mapOf(
                        "Outside of the White Knights' Castle:" to { !inCastle },
                        "Inside of the White Knights' Castle:" to { inCastle },
                    ),
                anyOption = { picked = it },
                dialogueActions =
                    mapOf(
                        "below" to dlg { hooks ->
                            when (picked) {
                                "Solus Observation Record 1",
                                "Solus Observation Record 2" -> runNodes(dialogue.section(picked), hooks)
                                // Authored (not Wiki): the Wiki shows the dossiers as images only.
                                else -> mesbox("The $picked file shows a portrait and a few lines of classified notes.")
                            }
                        },
                    ),
            )
        section(null, "Playback", hooks)
    }

    /* The hunt */

    private suspend fun ProtectedAccess.scan() {
        if (stage < HAS_ORB || stage > DEFEATED) {
            mes("The orb is silent.") // Authored (not Wiki).
            return
        }
        if (stage != HUNT) {
            failScan()
            return
        }
        val spot = activeSpot()
        if (spot == null) {
            if (inCanifis()) approachCanifis() else failScan()
            return
        }
        val here = if (spot.mission == ESSENCE_MINE) inMine() else spot.near(player.coords)
        if (!here) {
            failScan()
            return
        }
        when (step()) {
            1 -> scanCanifis(spot)
            2 -> scanSecond(spot)
            3 -> scanChampions(spot)
            4 -> scanFourth(spot)
            5 -> scanDorgesh(spot)
            6 -> scanSixth(spot)
            else -> finalFight()
        }
    }

    private suspend fun ProtectedAccess.failScan() {
        runQuestBranch(null, dialogue, "Failing Scans", "Dialogue ${rng.of(FAIL_LINES) + 1}", speakers = speakers)
    }

    private suspend fun ProtectedAccess.approachCanifis() {
        vars[WantedVarbits.missions[CANIFIS - 1]] = 1
        section(null, "Approaching Canifis")
    }

    /** The active location (Solus is there), or null before the Canifis briefing. */
    private fun ProtectedAccess.activeSpot(): Spot? =
        SPOTS.firstOrNull {
            vars[WantedVarbits.missions[it.mission - 1]] == 1 && vars[WantedVarbits.missions_done[it.mission - 1]] == 0
        }

    /** 1-7: which find this is (1 + locations already visited). */
    private fun ProtectedAccess.step(): Int =
        1 + SPOTS.count { vars[WantedVarbits.missions_done[it.mission - 1]] == 1 }

    private fun ProtectedAccess.advance(from: Spot, to: Spot) {
        vars[WantedVarbits.missions[from.mission - 1]] = 0
        vars[WantedVarbits.missions_done[from.mission - 1]] = 1
        vars[WantedVarbits.missions[to.mission - 1]] = 1
    }

    private fun ProtectedAccess.pickRandom(): Spot =
        rng.pick(SPOTS.filter { it.mission >= FIRST_RANDOM && vars[WantedVarbits.missions_done[it.mission - 1]] == 0 })

    private fun spotFor(mission: Int): Spot = SPOTS.first { it.mission == mission }

    private fun ProtectedAccess.inCanifis(): Boolean = spotFor(CANIFIS).near(player.coords)

    private fun ProtectedAccess.inMine(): Boolean {
        val c = player.coords
        return c.x in MINE_X && c.z in MINE_Z
    }

    private fun ProtectedAccess.inCastle(): Boolean {
        val c = player.coords
        return c.x in CASTLE_X && c.z in CASTLE_Z
    }

    /** Hooks that hand over [clue] at "Savant transfers the item to you." and pick its condition. */
    private fun ProtectedAccess.clueHooks(
        clue: SpotClue,
        itemCond: String? = null,
        grant: ClueGrant? = null,
        onGive: () -> Unit = {},
        rewrites: (String) -> Unit = {},
    ): WantedHooks =
        WantedHooks(
            conditions = { text -> text == itemCond },
            dialogueBoxes =
                mapOf(
                    TRANSFER to boxAction {
                        val obj = clue.obj()
                        if (grant?.given != true) {
                            access.invAddOrDrop(objRepo, obj, clue.count)
                            onGive()
                        }
                        grant?.given = true
                        objbox(obj, TRANSFER)
                        true
                    },
                ),
            dialogueActions =
                mapOf(
                    // "(see the Scanning in Canifis section for full list)": the item reveal goes here.
                    CANIFIS_LIST to dlg { hooks ->
                        runNodes(dialogue.section(SCAN_CANIFIS).filterIsInstance<Node.Cond>(), hooks)
                    },
                ),
            rewrites = rewrites,
        )

    private suspend fun ProtectedAccess.scanCanifis(spot: Spot) {
        val next = pickRandom()
        advance(spot, next)
        val grant = ClueGrant()
        commitOnClose({ grantClue(next, grant) }) { section(null, SCAN_CANIFIS, clueHooks(next.clue, next.scanCond, grant)) }
    }

    private suspend fun ProtectedAccess.scanSecond(spot: Spot) {
        val next = spotFor(CHAMPIONS)
        advance(spot, next)
        val grant = ClueGrant()
        // Wiki: Solus throws the player to Camelot (a closed chat still ends there).
        commitOnClose({
            grantClue(next, grant)
            telejump(CAMELOT)
        }) {
            section(null, "Scanning the second location", clueHooks(next.clue, grant = grant))
        }
        delay(1)
    }

    private suspend fun ProtectedAccess.scanChampions(spot: Spot) {
        val next = pickRandom()
        advance(spot, next)
        val grant = ClueGrant()
        commitOnClose({ grantClue(next, grant) }) { section(null, "Scanning at Champion's Guild", clueHooks(next.clue, next.scanCond, grant)) }
    }

    private suspend fun ProtectedAccess.scanFourth(spot: Spot) {
        val next = spotFor(DORGESH)
        advance(spot, next)
        var pulled = false
        val grant = ClueGrant()
        val hooks =
            clueHooks(next.clue, grant = grant) { text ->
                // Wiki: Savant pulls the player back to Falador castle right before "Ow! What happened?".
                if (!pulled && text == "Ow! What happened?") {
                    pulled = true
                    telejump(FALADOR_CASTLE)
                }
            }
        // The Flames of Zamorak (Wiki: a share of current hitpoints, never lethal) land once the scene
        // is over: a queued hit mid-dialogue ended it after "Ow!", before Savant's spear (CI).
        val hp = stat(stats.hitpoints)
        commitOnClose({
            grantClue(next, grant)
            if (!pulled) {
                pulled = true
                telejump(FALADOR_CASTLE)
            }
        }) {
            section(null, "Scanning the fourth location", hooks)
        }
        if (hp > 1) {
            val damage = (hp * FLAMES_PERCENT / 100).coerceIn(1, hp - 1)
            player.queueHit(delay = 0, type = HitType.Typeless, damage = damage)
        }
    }

    private suspend fun ProtectedAccess.scanDorgesh(spot: Spot) {
        val next = pickRandom()
        advance(spot, next)
        val grant = ClueGrant()
        commitOnClose({ grantClue(next, grant) }) { section(null, "Scanning in Dorgeshuun Mines", clueHooks(next.clue, next.scanCond, grant)) }
    }

    private suspend fun ProtectedAccess.scanSixth(spot: Spot) {
        section(null, "Scanning the sixth location")
        // Wiki: "It is not necessary to kill the Black Knight; you can simply run away." The hunt moves
        // on to the essence mine as the knight appears; killing it only brings Savant's call.
        armEssenceMine(player, spot)
        spawns.spawn(player, KNIGHT_KEY, WantedNpcs.summoned_knight, player.coords.translate(1, 0), FIGHT_TICKS, attack = true, onKilled = {
            it.mes("Savant is calling you on your Commorb.") // Authored (not Wiki).
        })
    }

    private suspend fun ProtectedAccess.finalFight() {
        if (spawns.active(player, SOLUS_KEY) != null) return
        section(null, "Rune Essence Mine: Ending the hunt")
        spawns.spawn(player, SOLUS_KEY, WantedNpcs.solus_attackable, player.coords.translate(2, 0), FIGHT_TICKS, attack = true, onKilled = ::solusKilled)
    }

    private fun npcKilled(event: NpcKilledEvent) {
        val player = event.hero
        val npc = event.npc
        when (npc.type.id) {
            // The summoned knight and Solus credit through their TempSpawns onKilled.
            WantedNpcs.solus_attackable.id, WantedNpcs.summoned_knight.id -> Unit
            else -> if (npc.type.name.equals("Black Knight", ignoreCase = true)) daquariusKnightKilled(player, npc)
        }
    }

    private fun armEssenceMine(player: Player, sixth: Spot) {
        VarPlayerIntMapSetter.set(player, WantedVarbits.missions[sixth.mission - 1], 0)
        VarPlayerIntMapSetter.set(player, WantedVarbits.missions_done[sixth.mission - 1], 1)
        VarPlayerIntMapSetter.set(player, WantedVarbits.missions[ESSENCE_MINE - 1], 1)
        setEssenceDue(player, true)
    }

    private fun setEssenceDue(player: Player, due: Boolean) {
        VarPlayerIntMapSetter.set(player, WantedVarps.essence_due, if (due) 1 else 0)
    }

    private fun solusKilled(player: Player) {
        if (player.questState(WANTED) != HUNT) return
        VarPlayerIntMapSetter.set(player, WantedVarbits.missions[ESSENCE_MINE - 1], 0)
        VarPlayerIntMapSetter.set(player, WantedVarbits.missions_done[ESSENCE_MINE - 1], 1)
        setEssenceDue(player, false)
        player.setQuestState(WANTED, DEFEATED)
        player.invAddOrDrop(objRepo, WantedObjs.hat)
        justDefeated += player.uid.packed
        player.mes("Solus Dellagar is defeated. Savant is calling you on your Commorb.") // Authored (not Wiki).
    }

    /** Whether Savant's clue item was handed over in the scan's chat yet (a closed chat hands it over on close). */
    private class ClueGrant {
        var given = false
    }

    /** The spot is already marked done when the scan starts, so the clue item must not depend on the chat being read. */
    private fun ProtectedAccess.grantClue(next: Spot, grant: ClueGrant) {
        if (grant.given) return
        grant.given = true
        invAddOrDrop(objRepo, next.clue.obj(), next.clue.count)
    }

    /** A clue obj (and how many) handed over by Savant. */
    private class SpotClue(val obj: () -> ObjType, val count: Int = 1)

    /**
     * A hunt location: cache mission varbit [mission], a scan anchor (any tile within [radius] on
     * the same level), the teleport-to-hint tile, the clue item that points here and its
     * transcript conditions ("Scanning in Canifis" / "Talking to Savant again").
     */
    private class Spot(
        val mission: Int,
        val anchor: CoordGrid,
        val radius: Int,
        val tele: CoordGrid,
        val clue: SpotClue,
        val scanCond: String?,
        val hintCond: String?,
    ) {
        fun near(c: CoordGrid): Boolean = c.level == anchor.level && c.chebyshevDistance(anchor) <= radius
    }

    companion object {
        private const val KNIGHT_KEY = "wanted_knight"
        private const val SOLUS_KEY = "wanted_solus"
        const val STARTED = 1
        // Real OSRS values (Quest Helper Wanted: 0-2 Tiffy, 3 Amik, 4 Tiffy, 5 Amik, 6 Tiffy, 7 commorb,
        // 8 investigation (briefed = wanted_commorb_intel), 9 hunt, 10 Amik). Ryan unstarted: no migration.
        const val ASKED_PLAN = 3
        const val AMIK_VISITED = 4
        const val CRISIS = 5
        const val DEPUTISED = 6
        const val ORB_EXPLAINED = 7
        const val HAS_ORB = 8
        const val HUNT = 9
        const val DEFEATED = 10
        const val COMPLETE = 11

        private const val REQUIRED_QP = 32
        private const val ORB_PRICE = 10_000
        private const val ESSENCE_PRICE = 20
        private const val ESSENCE_COUNT = 20
        private const val FAIL_LINES = 10
        private const val FLAMES_PERCENT = 80
        private const val FIGHT_TICKS = 500
        private const val REWARD_SLAYER_XP = 5000.0

        private const val ASK = "Ask about the Wanted! Quest"
        private const val CONTINUING = "Continuing the dialogue"
        private const val MISSION = "Falador Park: Mission details"
        private const val MONEY = "If the player has enough inventory space and enough money:"
        private const val FIRST_AMIK = "Falador Castle: First visit to Sir Amik"
        private const val NOT_ASKED = "If the player has not asked Tiffy about his plan:"
        private const val CONTACT_FIRST = "Contacting Savant"
        private const val SCAN_CANIFIS = "Scanning in Canifis"
        private const val TRANSFER = "Savant transfers the item to you."
        private const val CANIFIS_LIST = "Scanning in Canifis]] section for full list)"
        private const val BEAR_FUR = "If the item is Bear fur:"

        /** Lord Daquarius' spawn (world-spawns 0_45_151_12_16). */
        private val DAQUARIUS = CoordGrid(2892, 9680, 0)
        /** Covers every Black Knight spawn in his base (the farthest is 31 tiles away). */
        private const val DAQUARIUS_RANGE = 40

        /** Camelot teleport landing (seers_diary_wedge spawn 2759,3476). */
        private val CAMELOT = CoordGrid(2759, 3476, 0)

        /** White Knights' Castle courtyard (a chicken spawn, 2966,3346). */
        private val FALADOR_CASTLE = CoordGrid(2966, 3346, 0)
        private val CASTLE_X = 2950..3000
        private val CASTLE_Z = 3325..3360

        /** The rune essence mine (RunecraftData.essenceMine 2911,4832). */
        private val MINE_X = 2870..2950
        private val MINE_Z = 4790..4870

        private const val CANIFIS = 1
        private const val CHAMPIONS = 2
        private const val DORGESH = 3
        private const val ESSENCE_MINE = 4
        private const val FIRST_RANDOM = 5

        private fun at(x: Int, z: Int, level: Int = 0) = CoordGrid(x, z, level)

        private fun clue(obj: () -> ObjType) = SpotClue(obj)

        /**
         * Anchors and teleport tiles are npc spawn tiles from the spawn tomls (named per entry);
         * Castle Wars has none and is a guess (Ryan-test).
         */
        private val SPOTS =
            listOf(
                // Canifis (canafis_man1 3489,3490 area; tele canafis_man5). No clue points here.
                Spot(CANIFIS, at(3494, 3486), 25, at(3495, 3476), clue { WantedObjs.coins }, null, null),
                // Champions' Guild, inside (guildmaster 3191,3360).
                Spot(CHAMPIONS, at(3191, 3360), 6, at(3191, 3360), clue { WantedObjs.blue_cape }, null,
                    "If the item is a blue cape:"),
                // Dorgesh-Kaan mine (cave goblin guards / dttd_bone_dealer 3322,9608).
                Spot(DORGESH, at(3318, 9620), 20, at(3322, 9617), clue { WantedObjs.bone_spear }, null,
                    "If the item is a bone spear:"),
                // Rune essence mine (any tile, see MINE_X / MINE_Z).
                Spot(ESSENCE_MINE, at(2911, 4832), 40, at(2911, 4832), SpotClue({ WantedObjs.pure_essence_noted }, ESSENCE_COUNT),
                    null, "If the item is rune essence:"),
                // Dragon Inn, Yanille (dragon_bartender 2555,3079).
                Spot(5, at(2555, 3079), 10, at(2555, 3079), clue { WantedObjs.greenmans_ale },
                    "If the item is Greenman's ale:", "If the item is Greenman's ale:"),
                // Wizards' Tower ground floor (wizard spawns 3107-3111,3158-3168).
                Spot(6, at(3109, 3162), 10, at(3107, 3158), clue { WantedObjs.wizard_hat },
                    "If the item is Wizard hat:", "If the item is Wizard hat:"),
                // Slayer Tower ground floor (banshee spawns 3429-3444,3537-3564).
                Spot(7, at(3437, 3550), 15, at(3439, 3539), clue { WantedObjs.earmuffs },
                    "If the item is Ear muffs:", "If the item is Ear muffs:"),
                // Goblin Village (general_bentnoze_red 2959,3513).
                Spot(8, at(2959, 3513), 15, at(2959, 3513), clue { WantedObjs.goblin_mail },
                    "If the item is Goblin armour:", "If the item is Goblin armour:"),
                // Ali Morrisane's stall, Al Kharid (feud_ali_m 3304,3211).
                Spot(9, at(3304, 3211), 10, at(3304, 3211), clue { WantedObjs.fake_beard },
                    "If the item is Fake beard:", "If the item is Fake beard:"),
                // Ardougne Market (fur_merchant 2664,3296).
                Spot(10, at(2664, 3296), 12, at(2664, 3296), clue { WantedObjs.bear_fur }, BEAR_FUR, BEAR_FUR),
                // Brimhaven pub (deadmans_bartender 2794,3156; tele a pirate spawn 2797,3160).
                Spot(11, at(2795, 3158), 10, at(2797, 3160), clue { WantedObjs.eye_patch },
                    "If the item is Eye patch:", "If the item is Eye patch:"),
                // The Grand Tree by King Narnode (grandtree_narnode_2ops 2466,3496).
                Spot(12, at(2466, 3496), 10, at(2466, 3496), clue { WantedObjs.cream_hat },
                    "If the item is Wizard's hat (Cream):", "If the item is Wizard's hat (Cream):"),
                // Castle Wars lobby (no spawns; Ryan-test).
                Spot(13, at(2442, 3088), 15, at(2442, 3088), clue { WantedObjs.cw_ticket },
                    "If the item is Castle wars ticket:", "If the item is Castle wars ticket:"),
                // Rellekka market (viking_fur_monger 2638,3676).
                Spot(14, at(2638, 3676), 20, at(2638, 3676), clue { WantedObjs.fremennik_cloak },
                    "If the item is Fremennik cloak:", "If the item is Fremennik cloak:"),
                // Draynor market by Diango (seed_merchant 3079,3250).
                Spot(15, at(3080, 3250), 10, at(3079, 3250), clue { WantedObjs.toy_horsey },
                    "If the item is Toy horsey:", "If the item is Toy horsey:"),
                // Lumbridge Swamp Caves, the big frogs (giant_frog 3221-3231,9544-9549).
                Spot(16, at(3224, 9547), 15, at(3224, 9544), clue { WantedObjs.frog_legs },
                    "If the item is Giant frog legs:", "If the item is Giant frog legs:"),
                // Shrine of Scorpius (spirit_of_scorpius 2464,3227).
                Spot(17, at(2464, 3227), 12, at(2464, 3227), clue { WantedObjs.unholy_symbol },
                    "If the item is Unholy symbol:", "If the item is Unholy symbol:"),
                // McGrubor's Wood (guarddog spawns 2628-2665,3471-3488).
                Spot(18, at(2645, 3480), 18, at(2645, 3488), clue { WantedObjs.red_vine_worm },
                    "If the item is Red Vine Worm:", "If the item is Red Vine Worm:"),
                // Musa Point banana plantation (luthas 2939,3154).
                Spot(19, at(2930, 3156), 20, at(2939, 3154), clue { WantedObjs.banana },
                    "If the item is Banana:", "If the item is Banana:"),
            )

        val WANTED =
            QuestDef(
                name = "Wanted!",
                varbit = { WantedVarbits.main },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("5,000 Slayer XP", "Access to the White Knight armoury"),
                scrollObj = { WantedObjs.hat },
            )
    }
}

/**
 * Transcript hooks with access to the open [Dialogue] (for running nested Wiki branches):
 * [conditions] (exact Wiki texts), plain [options] side effects, [dialogueOptions] /
 * [dialogueActions] / [dialogueBoxes] that run inside the dialogue, [anyOption] (every pick) and
 * [rewrites] (called with each line before it is shown).
 */
internal class WantedHooks(
    private val conditions: (String) -> Boolean = { false },
    private val options: Map<String, () -> Unit> = emptyMap(),
    val dialogueOptions: Map<String, suspend Dialogue.(QuestDialogueHooks) -> Unit> = emptyMap(),
    private val dialogueActions: Map<String, suspend Dialogue.(QuestDialogueHooks) -> Unit> = emptyMap(),
    private val dialogueBoxes: Map<String, suspend Dialogue.() -> Boolean> = emptyMap(),
    private val anyOption: (String) -> Unit = {},
    private val rewrites: (String) -> Unit = {},
) : QuestDialogueHooks {
    constructor(
        conditions: Map<String, () -> Boolean>,
        options: Map<String, () -> Unit> = emptyMap(),
        dialogueOptions: Map<String, suspend Dialogue.(QuestDialogueHooks) -> Unit> = emptyMap(),
        anyOption: (String) -> Unit = {},
        dialogueActions: Map<String, suspend Dialogue.(QuestDialogueHooks) -> Unit> = emptyMap(),
    ) : this(
        conditions = { text: String -> conditions[text]?.invoke() ?: false },
        options = options,
        dialogueOptions = dialogueOptions,
        dialogueActions = dialogueActions,
        anyOption = anyOption,
    )

    override fun condition(text: String): Boolean = conditions(text)

    override suspend fun Dialogue.onOption(label: String) {
        anyOption(label)
        options[label]?.invoke()
        dialogueOptions[label]?.invoke(this, this@WantedHooks)
    }

    override suspend fun Dialogue.onBox(text: String): Boolean = dialogueBoxes[text]?.invoke(this) ?: false

    override suspend fun Dialogue.onAction(tag: String) {
        dialogueActions[tag]?.invoke(this, this@WantedHooks)
    }

    override fun takesOver(tag: String): Boolean = tag in dialogueActions

    override fun rewrite(text: String): String {
        rewrites(text)
        return text
    }
}

/* Typed lambda helpers (pin the receiver/suspend type before it goes into a map). */
private fun dlg(action: suspend Dialogue.(QuestDialogueHooks) -> Unit): suspend Dialogue.(QuestDialogueHooks) -> Unit =
    action

private fun boxAction(action: suspend Dialogue.() -> Boolean): suspend Dialogue.() -> Boolean = action

private fun act(action: () -> Unit): () -> Unit = action

// Every cache ref Wanted! uses (re-check after cache updates).

internal object WantedNpcs : NpcReferences() {
    val tiffy = find("rd_teleporter_guy")
    val amik = find("sir_amik_varze")
    val daquarius = find("lord_daquarius")
    /** The Mage of Zamorak: the Wilderness mage (`rcu_zammy_mage1` base) before / after Enter the Abyss. */
    val mage_wild = find("rcu_zammy_mage1a")
    val mage_varrock = find("rcu_zammy_mage1b")
    /**
     * The Varrock chapel mage: its `rcu_zammy_mage1_edge` base shows `rcu_zammy_mage1_edgeb` (as
     * EnterTheAbyss / TempleOfTheEye bind it), not 1a/1b, so the Wiki's Varrock talk never reached
     * Wanted! without it (playthrough test).
     */
    val mage_chapel = find("rcu_zammy_mage1_edgeb")
    val savant = find("wanted_savant")
    val solus = find("wanted_solus")
    val solus_attackable = find("wanted_solus_attackable")
    val woman = find("wanted_solus_fake_woman_base_config")
    val summoned_knight = find("wanted_summoned_black_knight")
}

internal object WantedObjs : ObjReferences() {
    /** Commorb. */
    val orb = find("wanted_crystal_ball")
    /** Solus's hat. */
    val hat = find("wanted_solus_trophy")
    val coins = find("coins")
    val law = find("lawrune")
    /** Enchanted gem. */
    val gem = find("slayer_gem")
    val glass = find("molten_glass")
    val essence = find("blankrune")
    val pure_essence = find("blankrune_high")
    val pure_essence_noted = find("cert_blankrune_high")
    val ale = find("asgarnian_ale")
    val initiate = listOf(find("basic_tk_helm"), find("basic_tk_body"), find("basic_tk_legs"))

    /* Hunt clues. */
    val blue_cape = find("blue_cape")
    val bone_spear = find("cave_goblin_bone_spear")
    val greenmans_ale = find("greenmans_ale")
    val wizard_hat = find("bluewizhat")
    val earmuffs = find("slayer_earmuffs")
    val goblin_mail = find("goblin_armour")
    val fake_beard = find("feud_karidian_fakebeard")
    val bear_fur = find("fur")
    val eye_patch = find("eye_patch")
    val cream_hat = find("gnome_hat_cream")
    val cw_ticket = find("castlewars_ticket")
    val fremennik_cloak = find("viking_cloak_purple")
    val toy_horsey = find("horsey_black")
    val frog_legs = find("giant_frog_legs")
    /** Unholy symbol. */
    val unholy_symbol = find("blessedsnake")
    val red_vine_worm = find("red_vine_worm")
    val banana = find("banana")
}

internal object WantedVarps : VarpReferences() {
    /**
     * Server varp (65848, saved): 1 = Savant owes the sixth spot's essence clue (set as the Black Knight
     * appears, cleared when "Savant transfers the item to you." gives it, or when Solus dies). An old
     * save without it reads 0: nothing owed.
     */
    val essence_due = find("wanted_essence_due")
}

internal object WantedVarpBuilds : VarpBuilder() {
    init {
        build("wanted_essence_due")
    }
}

internal object WantedVarbits : VarBitReferences() {
    /** The quest varbit (varp quest_wanted bits 0-10; cs2 4024's quest list). */
    val main = find("wanted_main")
    val joke = find("wanted_joke_option")
    val intel = find("wanted_commorb_intel")
    val contacted = find("wanted_contacted_savant")
    val daq_hint = find("wanted_daquarius_hint")
    val mage_hint = find("wanted_zammy_mage_hint")
    val knight_dead = find("wanted_black_knight_dead")
    val exposition = find("wanted_lord_d_exposition")
    val missions = (1..19).map { find("wanted_mission$it") }
    val missions_done = (1..19).map { find("wanted_mission${it}complete") }
}
