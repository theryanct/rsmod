package org.rsmod.content.quests.eyesofglouphrie

// HOOK-owned locs: eyeglo_gnome_machine_02_locked, eyeglo_gnome_machine_02_fixed, eyeglo_gnome_machine_03_fixed,
//   eyeglo_brimstails_bridge_fixed
// The machine's Unlock and Operate and the exchanger's Use, each also with a disc used on it (dialogue menus); the
// crystal bridge's Walk-across. Also the singing bowl's approach (Inspect from across the rift; the spec binds its
// op) and NpcKilledEvent (the six spies).

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.Constants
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
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.ALL_KILLED
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.BRIMSTAIL_DISCS
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.BRIMSTAIL_WARNED
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.DISCS
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.DISCS_GIVEN
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.EXCHANGE_MAX
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.EYES_OF_GLOUPHRIE
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.HAZELMERE_STORY
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.INSPECTED
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.KING_TOLD
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.LOOKED
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.MACHINE_FIXED
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.MACHINE_LOCKED
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.OBTAINABLE
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.OPERATIONAL
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.PANEL_TOLD
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.REPAIRED
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.SABOTAGED
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.SPY_DEAD
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.SPY_SHOWN
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.STARTED
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.TOLD
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.UNLOCKED
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.change
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.rollTargetValues
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.skills.runecraft.brimstailEssenceTeleport
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Eyes of Glouphrie's Kotlin parts (spec: content/quests/specs/the_eyes_of_glouphrie.toml). The anchor wires them
 * in:
 * ```
 * with(eog) { bindScenes() }
 * with(spec) { bind(EYES_OF_GLOUPHRIE, SPEC, EyesOfGlouphrie::class.java, eog.hooks()) }
 * ```
 * - `hook:start`: Brimstail's "Yes." / "Of course!" start the quest (The Grand Tree, Construction 5).
 * - `hook:teleport`: his teleport to the Rune Essence Mine, in every one of his chats (Western Provinces Easy).
 * - `hook:brimstail_repaired`, `hook:brimstail_discs`: his disc hand-outs (blank transcript actions); 25 -> 27.
 * - `hook:brimstail_standard`: his talk after the quest (the post-quest seed box).
 * - `hook:hazelmere`: Hazelmere's mind-speech story (46 Magic), 10 and the violet pentagon at 15.
 * - `hook:narnode_reward`: King Narnode's completion box (60).
 * - `hook:inspect_bowl`, `hook:sing_crystal`, `hook:repair`: the bowl and the broken machine.
 * - [bindScenes]: the bowl's approach; the machine's Unlock and Operate and Oaknock's exchanger, clicked or with a
 *   disc used on them (dialogue menus); the six spies; the crystal bridge.
 *
 * The code is the quest's own from before its move to the spec (rsmod-backlog#1305), unchanged in what it does.
 */
@Singleton
class EyesOfGlouphrieHooks
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val diaries: AchievementDiaries,
) {
    private val dialogue by lazy { QuestDialogue.load(EyesOfGlouphrieHooks::class.java, "eyes_of_glouphrie") }
    private val brimstailDialogue by lazy { QuestDialogue.load(EyesOfGlouphrieHooks::class.java, "brimstail") }

    private val speakers: Map<String, NpcType> by lazy {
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

    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action("start") { startQuest() }
            // Karam (10th squad) is met on Ape Atoll: Monkey Madness I from Lumdo's crossing on.
            predicate("karam_seen") { it.questState(MONKEY_MADNESS_I) >= MM_ATOLL }
            action("teleport") { npc -> npc?.let { teleport(it) } }
            action("brimstail_repaired") { npc -> npc?.let { brimstailSection(it, "After repairing the machine") } }
            action("brimstail_discs") { npc ->
                npc?.let { brimstailSection(it, "Talking to Brimstail again before unlocking the machine") }
            }
            action("brimstail_standard") { npc -> npc?.let { brimstailStandard(it) } }
            action("hazelmere") { npc -> npc?.let { talkHazelmere(it) } }
            action("narnode_reward") { npc -> npc?.let { narnodeReward(it) } }
            action("inspect_bowl") { inspectBowl() }
            action("sing_crystal") { singCrystal() }
            action("repair") { repairMachine() }
        }

    fun ScriptContext.bindScenes() {
        // The bowl stands on an island in a rift, and the bridge to it only appears when the quest is done (OSRS Wiki,
        // "Crystal bridge"), so it's inspected from across the rift. The reach is inferred from the map, not sourced.
        onApLoc1(EogLocs.bowl) { if (isWithinApRange(it.loc, RIFT_REACH)) inspectBowl() }
        // The machine and the exchanger: dialogue menus (the manager's "option B"), clicked or with a disc used on them.
        onLocOpLabel(locTypes, EogLocs.machine_locked, "Unlock") { unlockMachine(null) }
        onLocOpLabel(locTypes, EogLocs.machine_fixed, "Operate") { operateMachine(null) }
        onLocOpLabel(locTypes, EogLocs.exchanger, "Use") { useExchanger(null) }
        for (disc in DISCS) {
            onOpLocU(EogLocs.machine_locked, disc.obj) { unlockMachine(disc) }
            onOpLocU(EogLocs.machine_fixed, disc.obj) { operateMachine(disc) }
            onOpLocU(EogLocs.exchanger, disc.obj) { useExchanger(disc) }
        }
        onEvent<NpcKilledEvent> { spyKilled(this) }
        onLocOpLabel(locTypes, EogLocs.bridge, "Walk-across") { crossBridge() }
        // Its two pieces lie over the rift, whose tiles can't be stood on (CI run 50686171180: "I can't reach that!"
        // from the bank end), so the bridge is used from either end, the far piece included.
        onApLoc1(EogLocs.bridge) { if (isWithinApRange(it.loc, BRIDGE_REACH)) crossBridge() }
    }

    /* The crystal bridge */

    /**
     * Brimstail's crystal bridge, over the rift to the singing bowl's island (OSRS Wiki "Crystal bridge": it appears
     * when the quest is done). Its two pieces (eyeglo_brimstails_bridge_multiloc_south / _north, 2388,9815 and
     * 2388,9816) show it while eyeglo_crystal_bridge is 1; the chasm under them stays blocked, so the crossing is a
     * scripted walk from the bank's end to the island's. Authored (not Wiki): the ends and the time.
     */
    private suspend fun ProtectedAccess.crossBridge() {
        if (vars[EogVarbits.crystal_bridge] != EyesOfGlouphrie.BRIDGE_BUILT) return
        walkTo(if (player.coords.z > BRIDGE_NORTH_Z) ISLAND_END else BANK_END)
    }

    private suspend fun ProtectedAccess.walkTo(to: CoordGrid) {
        val from = player.coords
        val ticks = from.chebyshevDistance(to)
        val face = if (to.z > from.z) Constants.em_face_north else Constants.em_face_south
        anim(EogSeqs.walk)
        exactMove(from, to, 0, ticks * CLIENT_CYCLES_PER_TICK, face)
        delay(ticks)
        if (player.coords != to) telejump(to)
        resetAnim()
    }

    /* Brimstail */

    private suspend fun ProtectedAccess.teleport(npc: Npc) {
        // Western Provinces Easy: "Have Brimstail teleport you to the Essence Mine."
        if (brimstailEssenceTeleport(npc)) diaries.complete(player, DiaryTask.WesternBrimstail)
    }

    /** A Brimstail section with a blank action (his discs) or a box (the post-quest seed): run here, not in the spec. */
    private suspend fun ProtectedAccess.brimstailSection(npc: Npc, title: String) {
        var teleport = false
        runQuestSection(npc, dialogue, title, brimstailHooks { teleport = true }, speakers)
        if (teleport) teleport(npc)
    }

    private suspend fun ProtectedAccess.brimstailStandard(npc: Npc) {
        var teleport = false
        runQuestSection(npc, brimstailDialogue, "Standard dialogue", brimstailHooks { teleport = true }, speakers)
        if (teleport) teleport(npc)
    }

    private fun ProtectedAccess.brimstailHooks(onTeleport: () -> Unit): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    // Wiki: "Talk to Brimstail twice more to receive more discs ... If you can no longer get discs from
                    // Brimstail, drop the discs and talk to him again". Authored (not Wiki): he tops you up while you
                    // carry fewer than 8 discs (2 + 3 + 3).
                    "If the player has not received the three extra discs from Brimstail:" to { carriedDiscs() < DISC_TOP_UP },
                    "If the player does not have a crystal saw or crystal seed:" to { !ownsSawOrSeed() },
                    "If the player has a crystal saw or crystal seed:" to { ownsSawOrSeed() },
                    "If the player has a crystal seed or uses it on Brimstail:" to { carries(EogObjs.saw_seed) },
                    "If the player has a crystal saw or uses it on Brimstail:" to { carries(EogObjs.crystal_saw) },
                ),
            options = mapOf(TELEPORT to { onTeleport() }),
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
                    // "After repairing the machine": {{tact|receives=Red square and Yellow triangle}}; "before
                    // unlocking": {{tact|receives=three random discs}}. Both are blank tags.
                    "" to { brimstailDiscs() }
                ),
            visibility =
                mapOf(
                    // Brimstail transcript: "Before The Eyes of Glouphrie" / "After" options.
                    "What's that cute creature wandering around?" to { !player.isQuestComplete(EYES_OF_GLOUPHRIE) },
                    "Hello, just wanted a chat." to { player.isQuestComplete(EYES_OF_GLOUPHRIE) },
                ),
        )

    private fun ProtectedAccess.startQuest() {
        if (state != 0) return
        if (!player.isQuestComplete(GRAND_TREE)) {
            mes("You need to complete The Grand Tree to start this quest.") // Authored (not Wiki).
            return
        }
        if (player.isFeatureOn(Feature.QuestGates) && statBase(stats.construction) < REQUIRED_CONSTRUCTION) {
            mes("You need a Construction level of 5 to start this quest.") // Authored (not Wiki).
            return
        }
        setState(STARTED)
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
     * The machine's four numbers (eyeglo_coin_value_1..4): the front panel's is one disc's value; the control panel's
     * are the sums of 1, 2 and 3 random discs (any disc, so every number is reachable through the exchanger). The
     * varbits are 6 bits: the 2- and 3-disc sums are rerolled above 63 (the 2-disc sum could reach 65 and overflow
     * eyeglo_coin_value_3, a flaky red 12-08).
     */
    private fun ProtectedAccess.rollTargets() {
        val targets = rollTargetValues(random.ambient())
        for ((i, value) in targets.withIndex()) {
            VarPlayerIntMapSetter.set(player, EogVarbits.coin_value[i], value)
        }
    }

    /* Hazelmere */

    private suspend fun ProtectedAccess.talkHazelmere(npc: Npc) {
        val mindSpeech = statBase(stats.magic) >= REQUIRED_MAGIC || !player.isFeatureOn(Feature.QuestGates)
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

    private suspend fun ProtectedAccess.narnodeReward(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        // The seed is a quest reward (the spec's [rewards]); this box only shows it.
                        "Congratulations, you've completed a quest: The Eyes of Glouphrie" to
                            {
                                completeQuest(EYES_OF_GLOUPHRIE)
                                true
                            }
                    )
            )
        runQuestSection(npc, dialogue, "Talking to Narnode again (2)", hooks, speakers)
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

    /** The crystal saw seed on the singing bowl (Wiki "Crystal saw": 28 charges, recharged free). */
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
                                "If the player doesn't have glue:" to { !carries(EogObjs.magic_glue) },
                                "If the player doesn't have oak logs:" to { !carries(EogObjs.oak_logs) },
                                "If the player doesn't have maple logs:" to { !carries(EogObjs.maple_logs) },
                                "If the player doesn't have a saw:" to { !hasSaw() },
                                "If the player doesn't have a hammer:" to { !player.hasTool(EogObjs.hammer) },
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

    private fun ProtectedAccess.hasSaw(): Boolean = player.hasAnyTool(listOf(EogObjs.saw, EogObjs.crystal_saw))

    private fun ProtectedAccess.canRepair(): Boolean =
        carries(EogObjs.magic_glue) &&
            carries(EogObjs.oak_logs) &&
            carries(EogObjs.maple_logs) &&
            hasSaw() &&
            player.hasTool(EogObjs.hammer)

    /** "Unlock": one disc equal to the front panel's number (eyeglo_coin_value_1). */
    private suspend fun ProtectedAccess.unlockMachine(used: Disc?) {
        if (state < DISCS_GIVEN) {
            if (state == STARTED) {
                VarPlayerIntMapSetter.set(player, EogVarbits.machine_seen, 1)
                lookedAround()
            }
            // Authored (not Wiki): the Wiki only says the first look finds it locked.
            mes("The machine is locked. There is a slot in the front that looks like it takes a disc.")
            return
        }
        val target = vars[EogVarbits.coin_value[0]]
        val disc = used ?: pickDisc("Front panel: insert one disc worth $target", emptyList()) ?: return
        if (!carries(disc.obj))
            return runQuestSection(null, dialogue, "Attempting to insert a disc in the machine without one in hand")
        VarPlayerIntMapSetter.set(player, EogVarbits.unlock_val, disc.value)
        if (disc.value != target) {
            mes(lamp("The front panel", disc.value, target))
            runQuestSection(null, dialogue, "Attempting to unlock the machine without the correct disc")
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
                    if (picked.isNotEmpty()) runQuestSection(null, dialogue, "Cancelling machine activation")
                    return
                }
                val fromUse = slot == 1 && n == 1 && used != null
                if (!fromUse) picked += disc
                sum += disc.value
            }
            sums[slot - 1] = sum
            mes(lamp("Slot $slot", sum, target))
        }
        for (slot in 1..3) VarPlayerIntMapSetter.set(player, EogVarbits.operate_val[slot - 1], sums[slot - 1])
        val solved = (1..3).all { sums[it - 1] == vars[EogVarbits.coin_value[it]] }
        if (!solved || !takeDiscs(picked)) {
            runQuestSection(null, dialogue, "Attempting to activate the machine without the correct discs")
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
            val title = if (inserted.isEmpty()) "Insert discs (up to $EXCHANGE_MAX points)" else "Inserted: $total points"
            val pick = menu(title, hotkeys = true, choices = names)
            when {
                pick in choices.indices -> inserted += choices[pick]
                pick == choices.size -> {
                    if (inserted.isEmpty()) {
                        runQuestSection(null, dialogue, "Attempting to exchange without enough discs in the exchanger")
                        return
                    }
                    break
                }
                else -> {
                    if (inserted.isEmpty()) {
                        runQuestSection(null, dialogue, "Attempting to cancel an exchange without a disc in the exchanger")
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
            runQuestSection(null, dialogue, "Attempting to insert a disc in the machine without one in hand")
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
        if (discs.groupBy { it }.any { (disc, list) -> invTotal(inv, disc.obj) < list.size }) return false
        for (disc in discs) invDel(inv, disc.obj)
        return true
    }

    private fun ProtectedAccess.ownsSawOrSeed(): Boolean =
        player.invMap.values.any { saved ->
            saved.any { it != null && (it.id == EogObjs.saw_seed.id || it.id == EogObjs.crystal_saw.id) }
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
            player.mes("I've killed $killed spying creatures so far, maybe there are more to find...")
        }
    }

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(EYES_OF_GLOUPHRIE, value)

    private companion object {
        /** From the cave's floor west and east of the rift to the bowl. */
        const val RIFT_REACH = 3

        /** From either end of the bridge (2388,9817 and 2388,9814) to its far piece. */
        const val BRIDGE_REACH = 2

        const val REQUIRED_MAGIC = 46
        const val REQUIRED_CONSTRUCTION = 5
        const val MM_ATOLL = 3
        const val DISC_TOP_UP = 8
        const val SAW_CHARGES = 28
        const val TELEPORT = "Can you teleport me to the Rune Essence Mine?"

        /** The bridge's north piece; the bank lies north of it, the island south. */
        const val BRIDGE_NORTH_Z = 9816
        /** The island's tile at the bridge's south end, and the bank's at its north end (the map's cave floor). */
        val ISLAND_END = CoordGrid(2388, 9814, 0)
        val BANK_END = CoordGrid(2388, 9817, 0)
        const val CLIENT_CYCLES_PER_TICK = 30
    }
}

internal object EogSeqs : SeqReferences() {
    val walk = find("human_walk_f")
}
