package org.rsmod.content.quests.eyesofglouphrie

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasAnyTool
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.skills.runecraft.brimstailEssenceTeleport
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Eyes of Glouphrie (OSRS Wiki quick guide + transcript; Quest Helper's eyeglo_quest values).
 *
 * States (varbit eyeglo_quest, cache end 60): 0; 1 look around (eyeglo_bowl_seen +
 * eyeglo_machine_seen -> 2); 2 tell Brimstail; 5 see Hazelmere (10 his mind-speech story started);
 * 15 back to Brimstail (the violet pentagon); 20 the sabotage (machine multilocs on
 * eyeglo_machine_broken 1); 21 Brimstail told; 22 the damage inspected; 25 repaired
 * (eyeglo_machine_broken 0, locked); 27 (DISCS_GIVEN) Brimstail's discs (the four eyeglo_coin_value
 * targets are rolled); 30 front panel unlocked (eyeglo_machine_broken 2); 35 Brimstail on the
 * control panel; 36 the machine is running and the spies show (eyeglo_killed_eye_N 1); 40 Brimstail
 * sends you to the King; 45 the King knows; 50 all six spies dead (eyeglo_killed_eye_N 2); 60 King
 * Narnode's crystal saw seed.
 *
 * The machine and the exchanger use dialogue menus instead of their interfaces (manager-approved
 * "option B"; BACKLOG P3 has the real interfaces). The Wiki's rules are exact: a disc is worth its
 * colour (red 1 .. violet 7) times its sides (circle 1, triangle 3, square 4, pentagon 5); the
 * yellow circle never exists; Brimstail never hands out circles or red discs (bar his first two,
 * per the transcript); the exchanger takes at most 35 points at a time and gives the same total
 * back; the front panel takes one disc equal to the first number; the control panel takes 1, 2 and
 * 3 discs equal to the other three. Each use runs as one conversation: the discs leave the
 * inventory only when it succeeds, so nothing sits in the machine across a logout.
 */
class EyesOfGlouphrie
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(EyesOfGlouphrie::class.java, "eyes_of_glouphrie")
    }
    private val brimstailDialogue by lazy {
        QuestDialogue.load(EyesOfGlouphrie::class.java, "brimstail")
    }

    private val speakers by lazy {
        mapOf(
            "Brimstail" to EogNpcs.brimstail,
            "Glouphrie" to EogNpcs.glouphrie,
            "Glouphrie the Untrusted" to EogNpcs.glouphrie,
            "Oaknock the Engineer" to EogNpcs.oaknock,
            "King Healthorg" to EogNpcs.healthorg,
            "Goblin 1 (unnamed)" to EogNpcs.goblin,
            "Goblin 2 (unnamed)" to EogNpcs.goblin,
            "Goblin 3 (unnamed)" to EogNpcs.goblin,
            "Goblin 4 (unnamed)" to EogNpcs.goblin,
        )
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(EYES_OF_GLOUPHRIE)

    override fun ScriptContext.startup() {
        QuestRewards.register(EYES_OF_GLOUPHRIE) {
            statAdvance(stats.magic, 12000.0 * xpMods.get(player, stats.magic))
            statAdvance(stats.woodcutting, 2500.0 * xpMods.get(player, stats.woodcutting))
            statAdvance(stats.runecrafting, 6000.0 * xpMods.get(player, stats.runecrafting))
            statAdvance(stats.construction, 250.0 * xpMods.get(player, stats.construction))
            invAddOrDrop(objRepo, EogObjs.saw_seed)
        }
        with(QuestTalk) {
            for (brimstail in EogNpcs.brimstails) {
                default(
                    npcTypes,
                    brimstail,
                    EYES_OF_GLOUPHRIE,
                    wants = { !player.isQuestComplete(EYES_OF_GLOUPHRIE) },
                ) {
                    talkBrimstail(it)
                }
            }
            register(
                npcTypes,
                EogNpcs.hazelmere,
                EYES_OF_GLOUPHRIE,
                wants = { state in HAZELMERE..TOLD },
            ) {
                talkHazelmere(it)
            }
            for (king in EogNpcs.kings) {
                register(
                    npcTypes,
                    king,
                    EYES_OF_GLOUPHRIE,
                    wants = { state in BRIMSTAIL_WARNED..ALL_KILLED },
                ) {
                    talkNarnode(it)
                }
            }
        }

        onLocOpLabel(locTypes, EogLocs.bowl, "Inspect") { inspectBowl() }
        // The bowl stands on an island in a rift, and the bridge to it only appears when the quest is done (OSRS Wiki,
        // "Crystal bridge"), so it's inspected from across the rift. The reach is inferred from the map, not sourced.
        onApLoc1(EogLocs.bowl) { if (isWithinApRange(it.loc, RIFT_REACH)) inspectBowl() }
        onLocOpLabel(locTypes, EogLocs.bowl, "Sing-crystal") { singCrystal() }
        onOpLocU(EogLocs.bowl, EogObjs.saw_seed) { singCrystal() }
        onOpLocU(EogLocs.bowl, EogObjs.crystal_saw) { singCrystal() }
        onLocOpLabel(locTypes, EogLocs.panel, "Inspect") {
            runQuestSection(null, dialogue, "Inspecting the machine panel")
        }
        onLocOpLabel(locTypes, EogLocs.machine_locked, "Unlock") { unlockMachine(null) }
        onLocOpLabel(locTypes, EogLocs.machine_fixed, "Operate") { operateMachine(null) }
        for (broken in EogLocs.broken) onLocOpLabel(locTypes, broken, "Repair") { repairMachine() }
        onLocOpLabel(locTypes, EogLocs.exchanger, "Use") { useExchanger(null) }
        for (disc in DISCS) {
            onOpLocU(EogLocs.machine_locked, disc.obj) { unlockMachine(disc) }
            onOpLocU(EogLocs.machine_fixed, disc.obj) { operateMachine(disc) }
            onOpLocU(EogLocs.exchanger, disc.obj) { useExchanger(disc) }
        }

        // Magic glue (Wiki: crush the mud rune, then use it on the bucket of sap).
        onOpHeldU(EogObjs.pestle_and_mortar, EogObjs.mud_rune) { grindMudRune() }
        onOpHeldU(EogObjs.ground_mud_runes, EogObjs.sap) { mixGlue() }

        onEvent<NpcKilledEvent> { spyKilled(this) }
    }

    /* Brimstail */

    private suspend fun ProtectedAccess.talkBrimstail(npc: Npc) {
        var teleport = false
        val hooks = brimstailHooks { teleport = true }
        when (state) {
            0 -> runQuestSection(npc, dialogue, "Getting started", hooks, speakers)
            STARTED ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Brimstail again before looking at the room",
                    hooks,
                    speakers,
                )
            LOOKED -> runQuestSection(npc, dialogue, "After looking at the room", hooks, speakers)
            in HAZELMERE until TOLD ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Brimstail again before going to Hazelmere",
                    hooks,
                    speakers,
                )
            TOLD -> runQuestSection(npc, dialogue, "Returning to Brimstail", hooks, speakers)
            SABOTAGED ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Speaking to Brimstail after the sabotage",
                    hooks,
                    speakers,
                )
            SABOTAGE_TOLD ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Brimstail again without inspecting the machine",
                    hooks,
                    speakers,
                )
            in INSPECTED until REPAIRED ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Brimstail again after inspecting the machine",
                    hooks,
                    speakers,
                )
            REPAIRED ->
                runQuestSection(npc, dialogue, "After repairing the machine", hooks, speakers)
            DISCS_GIVEN,
            PANEL_TOLD ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Brimstail again before unlocking the machine",
                    hooks,
                    speakers,
                )
            UNLOCKED ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Brimstail after unlocking the machine's front panel",
                    hooks,
                    speakers,
                )
            OPERATIONAL ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Brimstail after activating the machine",
                    hooks,
                    speakers,
                )
            BRIMSTAIL_WARNED,
            KING_TOLD ->
                if (vars[EogVarbits.killed_eye[0]] == SPY_DEAD) {
                    runQuestSection(
                        npc,
                        dialogue,
                        "Talking to Brimstail after killing his evil creature",
                        hooks,
                        speakers,
                    )
                } else {
                    runQuestSection(npc, dialogue, "Talking to Brimstail again", hooks, speakers)
                }
            ALL_KILLED ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Brimstail after killing all evil creatures",
                    hooks,
                    speakers,
                )
            else -> runQuestSection(npc, brimstailDialogue, "Standard dialogue", hooks, speakers)
        }
        if (teleport && brimstailEssenceTeleport(npc)) {
            // Western Provinces Easy: "Have Brimstail teleport you to the Essence Mine."
            diaries.complete(player, DiaryTask.WesternBrimstail)
        }
    }

    private fun ProtectedAccess.brimstailHooks(onTeleport: () -> Unit): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has progressed far enough into Monkey Madness I:" to
                        {
                            karamSeen()
                        },
                    "If the player hasn't progressed far enough into Monkey Madness I:" to
                        {
                            !karamSeen()
                        },
                    "If the player doesn't have a bucket of sap:" to { !carries(EogObjs.sap) },
                    "If the player has a bucket of sap:" to { carries(EogObjs.sap) },
                    // Wiki: "Talk to Brimstail twice more to receive more discs ... If you can no
                    // longer get
                    // discs from Brimstail, drop the discs and talk to him again". Authored (not
                    // Wiki): he
                    // tops you up while you carry fewer than 8 discs (2 + 3 + 3).
                    "If the player has not received the three extra discs from Brimstail:" to
                        {
                            carriedDiscs() < DISC_TOP_UP
                        },
                    "If the player does not have a crystal saw or crystal seed:" to
                        {
                            !ownsSawOrSeed()
                        },
                    "If the player has a crystal saw or crystal seed:" to { ownsSawOrSeed() },
                    "If the player has a crystal seed or uses it on Brimstail:" to
                        {
                            carries(EogObjs.saw_seed)
                        },
                    "If the player has a crystal saw or uses it on Brimstail:" to
                        {
                            carries(EogObjs.crystal_saw)
                        },
                ),
            options =
                mapOf(
                    TELEPORT to { onTeleport() },
                    "Yes." to { startQuest() },
                    "Of course!" to { startQuest() },
                    "Of course, I'd love to!" to { if (state == LOOKED) setState(HAZELMERE) },
                    "I've visited Hazelmere, he told me all sorts of interesting things." to
                        {
                            sabotage()
                        },
                    "The machine is broken, I suspect sabotage...!" to
                        {
                            if (state == SABOTAGED) setState(SABOTAGE_TOLD)
                        },
                    "I think Oaknock's machine is now unlocked, what do I do now?" to
                        {
                            if (state == UNLOCKED) setState(PANEL_TOLD)
                        },
                    "Phew! I've got that machine working now. What do I need to do now?" to
                        {
                            if (state == OPERATIONAL) setState(BRIMSTAIL_WARNED)
                        },
                ),
            boxes =
                mapOf(
                    // Brimstail transcript: the post-quest seed when you own neither seed nor saw.
                    "Brimstail shows you a small crystal seed." to
                        {
                            invAddOrDrop(objRepo, EogObjs.saw_seed)
                            false
                        }
                ),
            actions =
                mapOf(
                    // "After repairing the machine": {{tact|receives=Red square and Yellow
                    // triangle}};
                    // "before unlocking": {{tact|receives=three random discs}}. Both are blank
                    // tags.
                    "" to { brimstailDiscs() }
                ),
            visibility =
                mapOf(
                    // Brimstail transcript: "Before The Eyes of Glouphrie" / "After" options.
                    "What's that cute creature wandering around?" to
                        {
                            !player.isQuestComplete(EYES_OF_GLOUPHRIE)
                        },
                    "Hello, just wanted a chat." to { player.isQuestComplete(EYES_OF_GLOUPHRIE) },
                ),
        )

    private fun ProtectedAccess.karamSeen(): Boolean =
        // Karam (10th squad) is met on Ape Atoll: Monkey Madness I from Lumdo's crossing on.
        player.questState(MONKEY_MADNESS_I) >= MM_ATOLL

    private fun ProtectedAccess.startQuest() {
        if (state != 0) return
        if (!player.isQuestComplete(GRAND_TREE)) {
            mes("You need to complete The Grand Tree to start this quest.") // Authored (not Wiki).
            return
        }
        if (
            player.isFeatureOn(Feature.QuestGates) &&
                statBase(stats.construction) < REQUIRED_CONSTRUCTION
        ) {
            mes("You need a Construction level of 5 to start this quest.") // Authored (not Wiki).
            return
        }
        setState(STARTED)
    }

    private fun ProtectedAccess.sabotage() {
        if (state != TOLD) return
        VarPlayerIntMapSetter.set(player, EogVarbits.machine_broken, MACHINE_BROKEN)
        setState(SABOTAGED)
    }

    /** Brimstail's disc hand-outs: the transcript's two, then three random (no circles, no red). */
    private fun ProtectedAccess.brimstailDiscs() {
        // His post-quest seed hand-out (brimstail.dialogue) is a blank action too: no discs there.
        if (state !in REPAIRED..PANEL_TOLD) return
        if (state == REPAIRED) {
            invAddOrDrop(objRepo, EogObjs.red_square)
            invAddOrDrop(objRepo, EogObjs.yellow_triangle)
            rollTargets()
            setState(DISCS_GIVEN)
            return
        }
        repeat(3) { invAddOrDrop(objRepo, random.ambient().pick(BRIMSTAIL_DISCS).obj) }
    }

    /**
     * The machine's four numbers (eyeglo_coin_value_1..4): the front panel's is one disc's value;
     * the control panel's are the sums of 1, 2 and 3 random discs (any disc, so every number is
     * reachable through the exchanger). The varbits are 6 bits: the 2- and 3-disc sums are rerolled
     * above 63 (the 2-disc sum could reach 65 and overflow eyeglo_coin_value_3, a flaky red 12-08).
     */
    private fun ProtectedAccess.rollTargets() {
        val targets = rollTargetValues(random.ambient())
        for ((i, value) in targets.withIndex()) {
            VarPlayerIntMapSetter.set(player, EogVarbits.coin_value[i], value)
        }
    }

    /* Hazelmere */

    private suspend fun ProtectedAccess.talkHazelmere(npc: Npc) {
        if (state >= TOLD) {
            runQuestSection(
                npc,
                dialogue,
                "Talking to Hazelmere again before going back to Brimstail",
                speakers = speakers,
            )
            return
        }
        val mindSpeech =
            statBase(stats.magic) >= REQUIRED_MAGIC || !player.isFeatureOn(Feature.QuestGates)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have level 46 Magic:" to { !mindSpeech },
                        "If the player has level 46 Magic:" to { mindSpeech },
                    ),
                actions =
                    mapOf(
                        "A map appears showing armies (flags) advancing towards each other" to
                            {
                                if (state < HAZELMERE_STORY) setState(HAZELMERE_STORY)
                            },
                        // {{tact|receives=Violet pentagon}} (a blank tag in the transcript).
                        "" to
                            {
                                if (state < TOLD) {
                                    invAddOrDrop(objRepo, EogObjs.violet_pentagon)
                                    setState(TOLD)
                                }
                            },
                    ),
            )
        runQuestSection(npc, dialogue, "Speaking with Hazelmere", hooks, speakers)
    }

    /* King Narnode */

    private suspend fun ProtectedAccess.talkNarnode(npc: Npc) {
        when (state) {
            BRIMSTAIL_WARNED -> {
                runQuestSection(npc, dialogue, "Talking to Narnode", speakers = speakers)
                setState(KING_TOLD)
            }
            KING_TOLD ->
                runQuestSection(npc, dialogue, "Talking to Narnode again", speakers = speakers)
            else -> {
                val hooks =
                    SimpleQuestHooks(
                        boxes =
                            mapOf(
                                // The seed is a quest reward (QuestRewards above); this box only
                                // shows it.
                                "Congratulations, you've completed a quest: The Eyes of Glouphrie" to
                                    {
                                        completeQuest(EYES_OF_GLOUPHRIE)
                                        true
                                    }
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to Narnode again (2)", hooks, speakers)
            }
        }
    }

    /* Brimstail's workshop */

    private suspend fun ProtectedAccess.inspectBowl() {
        mes("A crystal bowl of elven design.") // Authored (not Wiki): the bowl's Wiki examine.
        if (state != STARTED) return
        VarPlayerIntMapSetter.set(player, EogVarbits.bowl_seen, 1)
        lookedAround()
    }

    private fun ProtectedAccess.lookedAround() {
        if (vars[EogVarbits.bowl_seen] == 1 && vars[EogVarbits.machine_seen] == 1) setState(LOOKED)
    }

    /**
     * The crystal saw seed on the singing bowl (Wiki "Crystal saw": 28 charges, recharged free).
     */
    private suspend fun ProtectedAccess.singCrystal() {
        when {
            carries(EogObjs.saw_seed) -> {
                invDel(inv, EogObjs.saw_seed)
                invAdd(inv, EogObjs.crystal_saw)
                VarPlayerIntMapSetter.set(player, EogVarbits.saw_charges, SAW_CHARGES)
                mes("The bowl sings and the seed grows into a crystal saw.") // Authored (not Wiki).
                // Western Provinces Medium: "Create a crystal saw at the singing bowl."
                diaries.complete(player, DiaryTask.WesternCrystalSaw)
            }
            carries(EogObjs.crystal_saw) -> {
                VarPlayerIntMapSetter.set(player, EogVarbits.saw_charges, SAW_CHARGES)
                mes("The bowl sings and your crystal saw is fully charged.") // Authored (not Wiki).
            }
            else -> mes("Nothing interesting happens.")
        }
    }

    /* The anti-illusion machine */

    private suspend fun ProtectedAccess.repairMachine() {
        when {
            state < SABOTAGED || state >= REPAIRED -> mes("Nothing interesting happens.")
            state < INSPECTED -> {
                runQuestSection(null, dialogue, "Inspecting the broken machine")
                setState(INSPECTED)
            }
            !canRepair() -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player doesn't have glue:" to
                                    {
                                        !carries(EogObjs.magic_glue)
                                    },
                                "If the player doesn't have oak logs:" to
                                    {
                                        !carries(EogObjs.oak_logs)
                                    },
                                "If the player doesn't have maple logs:" to
                                    {
                                        !carries(EogObjs.maple_logs)
                                    },
                                "If the player doesn't have a saw:" to { !hasSaw() },
                                "If the player doesn't have a hammer:" to
                                    {
                                        !player.hasTool(EogObjs.hammer)
                                    },
                            )
                    )
                runQuestSection(null, dialogue, "Inspecting the broken machine again", hooks)
            }
            else -> {
                invDel(inv, EogObjs.magic_glue)
                invDel(inv, EogObjs.oak_logs)
                invDel(inv, EogObjs.maple_logs)
                VarPlayerIntMapSetter.set(player, EogVarbits.machine_broken, MACHINE_LOCKED)
                setState(REPAIRED)
                runQuestSection(null, dialogue, "Repairing the machine")
            }
        }
    }

    private fun ProtectedAccess.hasSaw(): Boolean =
        player.hasAnyTool(listOf(EogObjs.saw, EogObjs.crystal_saw))

    private fun ProtectedAccess.canRepair(): Boolean =
        carries(EogObjs.magic_glue) &&
            carries(EogObjs.oak_logs) &&
            carries(EogObjs.maple_logs) &&
            hasSaw() &&
            player.hasTool(EogObjs.hammer)

    private suspend fun ProtectedAccess.grindMudRune() {
        invDel(inv, EogObjs.mud_rune)
        invAdd(inv, EogObjs.ground_mud_runes)
        mes("You grind the mud rune into a fine powder.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.mixGlue() {
        invDel(inv, EogObjs.ground_mud_runes)
        invDel(inv, EogObjs.sap)
        invAdd(inv, EogObjs.magic_glue)
        runQuestSection(null, dialogue, "Making magic glue")
    }

    /** "Unlock": one disc equal to the front panel's number (eyeglo_coin_value_1). */
    private suspend fun ProtectedAccess.unlockMachine(used: Disc?) {
        if (state < DISCS_GIVEN) {
            if (state == STARTED) {
                VarPlayerIntMapSetter.set(player, EogVarbits.machine_seen, 1)
                lookedAround()
            }
            // Authored (not Wiki): the Wiki only says the first look finds it locked.
            mes(
                "The machine is locked. There is a slot in the front that looks like it takes a disc."
            )
            return
        }
        val target = vars[EogVarbits.coin_value[0]]
        val disc =
            used ?: pickDisc("Front panel: insert one disc worth $target", emptyList()) ?: return
        if (!carries(disc.obj))
            return runQuestSection(
                null,
                dialogue,
                "Attempting to insert a disc in the machine without one in hand",
            )
        VarPlayerIntMapSetter.set(player, EogVarbits.unlock_val, disc.value)
        if (disc.value != target) {
            mes(lamp("The front panel", disc.value, target))
            runQuestSection(
                null,
                dialogue,
                "Attempting to unlock the machine without the correct disc",
            )
            return
        }
        VarPlayerIntMapSetter.set(player, EogVarbits.machine_broken, MACHINE_FIXED)
        if (state < UNLOCKED) setState(UNLOCKED)
        runQuestSection(null, dialogue, "Unlocking the machine's front panel")
    }

    /** "Operate": 1, 2 and 3 discs equal to eyeglo_coin_value_2..4; all six go in together. */
    private suspend fun ProtectedAccess.operateMachine(used: Disc?) {
        if (state >= OPERATIONAL) {
            runQuestSection(null, dialogue, "Attempting to operate the machine after it activates")
            return
        }
        if (state < UNLOCKED) return mes("Nothing interesting happens.")
        val picked = mutableListOf<Disc>()
        if (used != null) picked += used
        val sums = IntArray(3)
        for (slot in 1..3) {
            val target = vars[EogVarbits.coin_value[slot]]
            var sum = 0
            for (n in 1..slot) {
                val disc =
                    if (slot == 1 && n == 1 && used != null) {
                        used
                    } else {
                        pickDisc("Slot $slot, disc $n of $slot: total $sum of $target", picked)
                    }
                if (disc == null) {
                    if (picked.isNotEmpty())
                        runQuestSection(null, dialogue, "Cancelling machine activation")
                    return
                }
                val fromUse = slot == 1 && n == 1 && used != null
                if (!fromUse) picked += disc
                sum += disc.value
            }
            sums[slot - 1] = sum
            mes(lamp("Slot $slot", sum, target))
        }
        for (slot in 1..3) VarPlayerIntMapSetter.set(
            player,
            EogVarbits.operate_val[slot - 1],
            sums[slot - 1],
        )
        val solved = (1..3).all { sums[it - 1] == vars[EogVarbits.coin_value[it]] }
        if (!solved || !takeDiscs(picked)) {
            runQuestSection(
                null,
                dialogue,
                "Attempting to activate the machine without the correct discs",
            )
            return
        }
        setState(OPERATIONAL)
        for (eye in EogVarbits.killed_eye) VarPlayerIntMapSetter.set(player, eye, SPY_SHOWN)
        runQuestSection(null, dialogue, "Unlocking the machine", speakers = speakers)
    }

    /** Oaknock's exchanger: up to 35 points in, the same total out as discs you choose. */
    private suspend fun ProtectedAccess.useExchanger(used: Disc?) {
        val inserted = mutableListOf<Disc>()
        if (used != null) inserted += used
        while (true) {
            val total = inserted.sumOf { it.value }
            val choices = available(inserted).filter { total + it.value <= EXCHANGE_MAX }
            val names = choices.map { name(it) } + listOf("Exchange", "Cancel")
            val title =
                if (inserted.isEmpty()) "Insert discs (up to $EXCHANGE_MAX points)"
                else "Inserted: $total points"
            val pick = menu(title, hotkeys = true, choices = names)
            when {
                pick in choices.indices -> inserted += choices[pick]
                pick == choices.size -> {
                    if (inserted.isEmpty()) {
                        runQuestSection(
                            null,
                            dialogue,
                            "Attempting to exchange without enough discs in the exchanger",
                        )
                        return
                    }
                    break
                }
                else -> {
                    if (inserted.isEmpty()) {
                        runQuestSection(
                            null,
                            dialogue,
                            "Attempting to cancel an exchange without a disc in the exchanger",
                        )
                    } else {
                        runQuestSection(null, dialogue, "Cancelling an exchange")
                    }
                    return
                }
            }
        }
        runQuestSection(null, dialogue, "Previewing an exchange")
        var left = inserted.sumOf { it.value }
        val out = mutableListOf<Disc>()
        while (left > 0) {
            val choices = OBTAINABLE.filter { it.value <= left }
            val names = choices.map { name(it) } + listOf("Fill the rest", "Cancel")
            val pick = menu("Choose discs worth $left more", hotkeys = true, choices = names)
            when {
                pick in choices.indices -> {
                    out += choices[pick]
                    left -= choices[pick].value
                }
                pick == choices.size -> {
                    out += change(left)
                    left = 0
                }
                else -> return runQuestSection(null, dialogue, "Cancelling an exchange")
            }
        }
        if (!takeDiscs(inserted)) return
        for (disc in out) invAddOrDrop(objRepo, disc.obj)
        runQuestSection(null, dialogue, "Accepting an exchange")
    }

    /** One carried disc picked from a menu ([reserved] are already put in); null = Cancel. */
    private suspend fun ProtectedAccess.pickDisc(title: String, reserved: List<Disc>): Disc? {
        val choices = available(reserved)
        if (choices.isEmpty()) {
            runQuestSection(
                null,
                dialogue,
                "Attempting to insert a disc in the machine without one in hand",
            )
            return null
        }
        val pick = menu(title, hotkeys = true, choices = choices.map { name(it) } + "Cancel")
        return choices.getOrNull(pick)
    }

    /** Disc kinds carried beyond those in [reserved], in colour then shape order. */
    private fun ProtectedAccess.available(reserved: List<Disc>): List<Disc> =
        DISCS.filter { disc -> invTotal(inv, disc.obj) > reserved.count { it === disc } }

    private fun ProtectedAccess.carriedDiscs(): Int = DISCS.sumOf { invTotal(inv, it.obj) }

    private fun ProtectedAccess.takeDiscs(discs: List<Disc>): Boolean {
        if (discs.groupBy { it }.any { (disc, list) -> invTotal(inv, disc.obj) < list.size })
            return false
        for (disc in discs) invDel(inv, disc.obj)
        return true
    }

    private fun ProtectedAccess.ownsSawOrSeed(): Boolean =
        player.invMap.values.any { saved ->
            saved.any {
                it != null && (it.id == EogObjs.saw_seed.id || it.id == EogObjs.crystal_saw.id)
            }
        }

    private fun name(disc: Disc): String = objTypes[disc.obj].name

    /** The panel lamps (eyeglo_*_2hi / _2lo / _equal) as a message. Authored (not Wiki) wording. */
    private fun lamp(what: String, value: Int, target: Int): String =
        when {
            value > target -> "$what: $value of $target - too high."
            value < target -> "$what: $value of $target - too low."
            else -> "$what: $value of $target - correct."
        }

    /* The spies */

    private fun spyKilled(event: NpcKilledEvent) {
        val index = EogNpcs.spies.indexOfFirst { it.any { type -> type.id == event.npc.type.id } }
        if (index < 0) return
        val player = event.hero
        val state = player.questState(EYES_OF_GLOUPHRIE)
        if (state !in BRIMSTAIL_WARNED..KING_TOLD) return
        val eye = EogVarbits.killed_eye[index]
        if (player.vars[eye] != SPY_SHOWN) return
        VarPlayerIntMapSetter.set(player, eye, SPY_DEAD)
        val killed = EogVarbits.killed_eye.count { player.vars[it] == SPY_DEAD }
        if (killed == EogVarbits.killed_eye.size) {
            player.setQuestState(EYES_OF_GLOUPHRIE, ALL_KILLED)
            player.mes("You've killed all the creatures now, you'd better tell the King...")
        } else {
            player.mes(
                "I've killed $killed spying creatures so far, maybe there are more to find..."
            )
        }
    }

    private fun ProtectedAccess.setState(value: Int) =
        player.setQuestState(EYES_OF_GLOUPHRIE, value)

    public companion object {
        public const val STARTED: Int = 1
        public const val LOOKED: Int = 2
        public const val HAZELMERE: Int = 5
        public const val HAZELMERE_STORY: Int = 10
        public const val TOLD: Int = 15
        public const val SABOTAGED: Int = 20
        public const val SABOTAGE_TOLD: Int = 21
        public const val INSPECTED: Int = 22
        public const val REPAIRED: Int = 25
        public const val DISCS_GIVEN: Int = 27
        public const val UNLOCKED: Int = 30
        public const val PANEL_TOLD: Int = 35
        public const val OPERATIONAL: Int = 36
        public const val BRIMSTAIL_WARNED: Int = 40
        public const val KING_TOLD: Int = 45
        public const val ALL_KILLED: Int = 50
        public const val COMPLETE: Int = 60

        /** From the cave's floor west and east of the rift to the bowl. */
        private const val RIFT_REACH = 3

        public const val MACHINE_LOCKED: Int = 0
        public const val MACHINE_BROKEN: Int = 1
        public const val MACHINE_FIXED: Int = 2
        public const val SPY_SHOWN: Int = 1
        public const val SPY_DEAD: Int = 2

        private const val REQUIRED_MAGIC = 46
        private const val REQUIRED_CONSTRUCTION = 5
        private const val MM_ATOLL = 3
        private const val DISC_TOP_UP = 8
        public const val EXCHANGE_MAX: Int = 35
        private const val MAX_TARGET = 63

        /** The four targets (1, 1, 2 and 3 random discs), each rerolled until it fits 6 bits. */
        public fun rollTargetValues(rng: GameRandom): IntArray {
            fun sum(n: Int): Int {
                var total: Int
                do total = (1..n).sumOf { rng.pick(OBTAINABLE).value } while (total > MAX_TARGET)
                return total
            }
            return intArrayOf(sum(1), sum(1), sum(2), sum(3))
        }

        private const val SAW_CHARGES = 28
        private const val TELEPORT = "Can you teleport me to the Rune Essence Mine?"

        /**
         * Every disc (Wiki colour x sides), the yellow circle included (it is never handed out).
         */
        public val DISCS: List<Disc> by lazy {
            COLOURS.flatMapIndexed { c, colour ->
                SHAPES.map { (shape, sides) -> Disc(EogObjs.disc(colour, shape), (c + 1) * sides) }
            }
        }

        /**
         * Discs the exchanger can give: all but the yellow circle (Wiki: "can never be obtained").
         */
        public val OBTAINABLE: List<Disc> by lazy {
            DISCS.filter { it.obj.id != EogObjs.disc("yellow", "circle").id }
        }

        /** Brimstail's random discs: no circles and no red ones (Wiki). */
        private val BRIMSTAIL_DISCS: List<Disc> by lazy {
            DISCS.filter { it.obj.id !in EogObjs.circles && it.obj.id !in EogObjs.reds }
        }

        /**
         * [left] points in the largest obtainable discs (a red circle is worth 1, so it always
         * fits).
         */
        public fun change(left: Int): List<Disc> {
            val out = mutableListOf<Disc>()
            var rest = left
            val byValue = OBTAINABLE.sortedByDescending { it.value }
            while (rest > 0) {
                val disc = byValue.first { it.value <= rest }
                out += disc
                rest -= disc.value
            }
            return out
        }

        private val COLOURS = listOf("red", "orange", "yellow", "green", "blue", "indigo", "violet")
        private val SHAPES = listOf("circle" to 1, "triangle" to 3, "square" to 4, "pentagon" to 5)

        public val EYES_OF_GLOUPHRIE: QuestDef =
            QuestDef(
                name = "The Eyes of Glouphrie",
                varbit = { EogVarbits.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "12,000 Magic XP",
                        "2,500 Woodcutting XP",
                        "6,000 Runecraft XP",
                        "250 Construction XP",
                        "A crystal saw seed",
                    ),
                scrollObj = { EogObjs.violet_pentagon },
                listRow = "quest_eyesofglouphrie",
                completionVars =
                    (0 until 6).map { i -> CompletionVar({ EogVarbits.killed_eye[i] }, SPY_DEAD) } +
                        CompletionVar({ EogVarbits.machine_broken }, MACHINE_FIXED),
            )
    }
}

/** A crystal disc: its obj and its Wiki value (colour x sides). */
public class Disc(public val obj: ObjType, public val value: Int)

public object EogNpcs : NpcReferences() {
    public val brimstail: NpcType = find("gnome_brimstail_1op")
    public val brimstails: List<NpcType> =
        listOf(find("gnome_brimstail_1op"), find("gnome_brimstail_2op"))
    public val hazelmere: NpcType = find("grandtree_hazelmere")
    public val kings: List<NpcType> =
        listOf(find("grandtree_narnode_1op"), find("grandtree_narnode_2ops"))
    public val glouphrie: NpcType = find("gnome_glouphrie")
    public val oaknock: NpcType = find("gnome_oaknock")
    public val healthorg: NpcType = find("eyeglo_king_healthorg")
    public val goblin: NpcType = find("eyeglo_goblin_soldier_1")

    /** Each spy: its multinpc base (eyeglo_killed_eye_N) and its revealed form. */
    public val spies: List<List<NpcType>> =
        (1..6).map { listOf(find("eyeglo_fluffie_$it"), find("eyeglo_fluffie_evil_$it")) }
}

public object EogLocs : LocReferences() {
    public val bowl = find("eyeglo_singing_bowl")
    public val panel = find("eyeglo_machine_clue_panel")
    public val machine_locked = find("eyeglo_gnome_machine_02_locked")
    public val machine_fixed = find("eyeglo_gnome_machine_02_fixed")
    public val exchanger = find("eyeglo_gnome_machine_03_fixed")
    public val broken =
        listOf(
            find("eyeglo_gnome_machine_02_broken"),
            find("eyeglo_gnome_machine_01_broken"),
            find("eyeglo_gnome_machine_03_broken"),
        )
}

public object EogObjs : ObjReferences() {
    public val violet_pentagon = find("eyeglo_violet_pentagon")
    public val red_square = find("eyeglo_red_square")
    public val yellow_triangle = find("eyeglo_yellow_triangle")
    public val mud_rune = find("mudrune")
    public val pestle_and_mortar = find("pestle_and_mortar")
    public val ground_mud_runes = find("eyeglo_ground_mud_runes")
    public val sap = find("ics_little_sap_bucket")
    public val magic_glue = find("eyeglo_magic_glue")
    public val oak_logs = find("oak_logs")
    public val maple_logs = find("maple_logs")
    public val hammer = find("hammer")
    public val saw = find("poh_saw")
    public val saw_seed = find("crystal_seed_old_small")
    public val crystal_saw = find("eyeglo_crystal_saw")

    private val discs: Map<String, ObjType> =
        listOf("red", "orange", "yellow", "green", "blue", "indigo", "violet")
            .flatMap { c ->
                listOf("circle", "triangle", "square", "pentagon").map { s -> "${c}_$s" }
            }
            .associateWith { find("eyeglo_$it") }

    public fun disc(colour: String, shape: String): ObjType = discs.getValue("${colour}_$shape")

    public val circles: Set<Int> by lazy {
        discs.filterKeys { it.endsWith("_circle") }.values.map { it.id }.toSet()
    }
    public val reds: Set<Int> by lazy {
        discs.filterKeys { it.startsWith("red_") }.values.map { it.id }.toSet()
    }
}

public object EogVarbits : VarBitReferences() {
    public val quest = find("eyeglo_quest")
    public val machine_broken = find("eyeglo_machine_broken")
    public val bowl_seen = find("eyeglo_bowl_seen")
    public val machine_seen = find("eyeglo_machine_seen")
    public val unlock_val = find("eyeglo_unlock_val")
    public val saw_charges = find("eyeglo_crystal_saw_charges")
    public val coin_value: List<VarBitType> = (1..4).map { find("eyeglo_coin_value_$it") }
    public val operate_val: List<VarBitType> = (1..3).map { find("eyeglo_operate${it}_val") }
    public val killed_eye: List<VarBitType> = (1..6).map { find("eyeglo_killed_eye_$it") }
}
