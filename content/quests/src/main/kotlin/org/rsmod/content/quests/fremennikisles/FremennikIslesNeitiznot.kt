package org.rsmod.content.quests.fremennikisles

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.BRIDGES_DONE
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.COMPLETE
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.FREMENNIK_ISLES
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.SPY_MISSION
import org.rsmod.content.quests.fremennikisles.FremennikIslesTax.Companion.DECREE
import org.rsmod.content.quests.fremennikisles.FremennikIslesTax.Companion.DECREE_GIVEN
import org.rsmod.content.quests.fremennikisles.FremennikIslesTax.Companion.GEAR
import org.rsmod.content.quests.fremennikisles.FremennikIslesTax.Companion.PERFORMED_AGAIN
import org.rsmod.content.quests.fremennikisles.FremennikIslesTax.Companion.PERFORM_AGAIN
import org.rsmod.content.quests.fremennikisles.FremennikIslesTax.Companion.REPORTED_AGAIN
import org.rsmod.content.quests.fremennikisles.FremennikIslesTax.Companion.SHIELD
import org.rsmod.content.quests.fremennikisles.FremennikIslesTax.Companion.SPY_AGAIN
import org.rsmod.content.quests.fremennikisles.FremennikIslesTax.Companion.TROLLS
import org.rsmod.content.quests.fremennikisles.FremennikIslesTrolls.Companion.HANDED
import org.rsmod.content.quests.fremennikisles.FremennikIslesTrolls.Companion.HEAD
import org.rsmod.content.quests.fremennikisles.FremennikIslesTrolls.Companion.KING_DEAD
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Fremennik Isles on Neitiznot, the spymaster's first task (states 50-90; transcript sections
 * "First meetings in Neitiznot" to "After relaying the information"):
 * - 50 Slug Hemligssen's password ("Free stuff please.") and briefing; "I am ready." in the full
 *   silly jester costume with empty hands -> 55.
 * - 55 the performance for Mawnis Burowgar (from 60 an encore is still allowed): the
 *   `frisd_jestertask` panel replaces the emote tab while Mawnis calls the moves ("Talk, fool",
 *   ...); meanwhile Fridleif and Thakkrad discuss their plans (two days, seventeen militia, two
 *   bridges). Every move done in time -> 60; a wrong move or none -> "Useless fool!".
 * - 60 Slug's questions (two days / seventeen / two bridges; wrong answers are heard out, then
 *   refused) -> 2,500 coins, 90.
 *
 * The performance's pace isn't on the Wiki: [ROUNDS] moves, [RESPONSE_TICKS] to answer each
 * (authored), the calls in the transcript's order ("Mawnis' instructions"), repeating. A move
 * clicked before a call is only a move; a wrong one, or none in time, fails. OSRS plays it as a
 * cutscene with copies of the court (frisd_iznotking etc.); here the real Mawnis, Fridleif and
 * Thakkrad speak overhead (the plans also go to the chatbox), and the minimap is hidden
 * (`minimap_state` 2, Quest Helper's "jestering" check) for its length.
 */
class FremennikIslesNeitiznot
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val events: EventBus,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(FremennikIsles::class.java, "the_fremennik_isles")
    }

    /** A performance in progress, per player (the soft timer drives it). */
    private class Show(val mawnis: Npc, val plans: List<Pair<Boolean, String>>) {
        var round = 0
        var expected: Move? = null
        var ticksLeft = 0
        /** Ticks until the next call (the last move's animation plays out first). */
        var pause = FIRST_CALL_DELAY
        var clicked: Move? = null
    }

    // transient: a show is a minute-long act; logout ends it (minimap restored), and a lost act
    // is simply performed again (state only moves on success).
    private val shows = HashMap<Int, Show>()

    /** Other speakers in the Burgher's hall (the transcript's "Guard"/"Honourguard" lines). */
    private val hall: Map<String, NpcType> by lazy {
        mapOf(
            "Guard" to FrisNeitNpcs.honour_guards[0],
            "Honourguard" to FrisNeitNpcs.honour_guards[0],
            "Honour guard" to FrisNeitNpcs.honour_guards[0],
            "Mawnis Burowgar" to FrisNeitNpcs.mawnis[0],
            "Fridleif" to FrisNeitNpcs.fridleif,
            "Fridleif Shieldson" to FrisNeitNpcs.fridleif,
            "Thakkrad Sigmundson" to FrisNeitNpcs.thakkrad,
        )
    }

    internal enum class Move(
        val call: String,
        val button: () -> ComponentType,
        val seq: () -> SeqType,
    ) {
        Talk("Talk, fool", { FrisJesterComponents.talk }, { FrisSeqs.talk }),
        Dance("Dance, fool", { FrisJesterComponents.dance }, { seqs.emote_dance }),
        Juggle("Juggle, fool", { FrisJesterComponents.juggle }, { FrisSeqs.juggle }),
        Skip("Skip, fool", { FrisJesterComponents.skip }, { FrisSeqs.skip }),
        Pie("Pie in your face", { FrisJesterComponents.pie }, { FrisSeqs.pie }),
        Jig("Jig, you fool", { FrisJesterComponents.jig }, { FrisSeqs.jig }),
        /** Never called for: a bow mid-routine is a wrong move. */
        Bow("", { FrisJesterComponents.bow }, { seqs.emote_bow }),
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(
                npcTypes,
                FrisNeitNpcs.slug,
                FREMENNIK_ISLES,
                wants = { state in SPY_MISSION until COMPLETE },
            ) {
                talkSlug(it)
            }
            for (mawnis in FrisNeitNpcs.mawnis) {
                default(
                    npcTypes,
                    mawnis,
                    FREMENNIK_ISLES,
                    wants = { state in SPY_MISSION until COMPLETE },
                ) {
                    talkMawnis(it)
                }
            }
            default(npcTypes, FrisNeitNpcs.thakkrad) { talkAdviser(it, thakkrad = true) }
            default(npcTypes, FrisNeitNpcs.fridleif) { talkAdviser(it, thakkrad = false) }
            for (bouncer in FrisNeitNpcs.bouncers) default(npcTypes, bouncer) { talkBouncer(it) }
            for (guard in FrisNeitNpcs.honour_guards) {
                default(npcTypes, guard) {
                    runQuestSection(it, dialogue, "Talking to an honour guard")
                }
            }
        }
        for (move in Move.entries) {
            onIfOverlayButton(move.button()) { shows[player.uid.packed]?.clicked = move }
        }
        onPlayerSoftTimer(FrisTimers.jester) { showTick(player) }
        onPlayerLogout {
            val show = shows.remove(player.uid.packed) ?: return@onPlayerLogout
            player.clearSoftTimer(FrisTimers.jester)
            VarPlayerIntMapSetter.set(player, FrisNeitVarBits.minimap_state, 0)
            show.expected = null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(FREMENNIK_ISLES)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(FREMENNIK_ISLES, value)
    }

    private fun ProtectedAccess.rewrite(text: String): String {
        val male = player.appearance.bodyType == constants.bodytype_a
        return text
            .replace("[Fremennik name]", player.fremennikName)
            .replace("[Fremmenik name]", player.fremennikName)
            .replace("[boy/girl]", if (male) "boy" else "girl")
    }

    private fun ProtectedAccess.wearsJester(): Boolean =
        FrisObjs.jester.all { (obj, _) -> invTotal(worn, obj) > 0 }

    private fun ProtectedAccess.handsFree(): Boolean =
        player.worn[Wearpos.RightHand.slot] == null && player.worn[Wearpos.LeftHand.slot] == null

    /* Slug */

    private suspend fun ProtectedAccess.talkSlug(npc: Npc) {
        when (state) {
            SPY_MISSION -> {
                val ready = { wearsJester() && handsFree() }
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If not wearing the full jester outfit or holding something:" to
                                    {
                                        !ready()
                                    },
                                "If wearing the full jester outfit and not holding anything:" to
                                    ready,
                            ),
                        options =
                            mapOf("I am ready." to suspend { if (ready()) setState(PERFORM) }),
                        rewrites = { rewrite(it) },
                    )
                runQuestSection(npc, dialogue, "Meeting Slug", hooks, hall)
            }
            PERFORM ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Slug again",
                    SimpleQuestHooks(rewrites = { rewrite(it) }),
                    hall,
                )
            in PERFORMED until MAWNIS_OFFER -> report(npc)
            SPY_AGAIN,
            PERFORM_AGAIN -> briefAgain(npc)
            in PERFORMED_AGAIN until REPORTED_AGAIN -> reportAgain(npc)
            in REPORTED_AGAIN until COMPLETE ->
                runQuestSection(npc, dialogue, "Talking to Slug again (3)", plainHooks())
            MAWNIS_OFFER ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Slug again (2)",
                    SimpleQuestHooks(rewrites = { rewrite(it) }),
                )
            else ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Slug",
                    SimpleQuestHooks(rewrites = { rewrite(it) }),
                )
        }
    }

    /**
     * "Reporting to Slug": every question is asked whatever the answer (the transcript nests the
     * later questions under the right answers only); any wrong answer is refused at the end.
     */
    private suspend fun ProtectedAccess.report(npc: Npc) {
        var paid = false
        startDialogue(npc) {
            chatNpc(neutral, "Have you obtained the information we require?")
            val start = choice2("Yes I have.", 1, "I need to make a fool of myself again.", 2)
            if (start == 2) {
                chatPlayer(neutral, "I need to make a fool of myself again.")
                chatNpc(neutral, "You'd better go back to the Burgher and get entertaining.")
                chatPlayer(neutral, "I shall, Mr Nighthawk.")
                return@startDialogue
            }
            chatPlayer(neutral, "Yes I have.")
            chatNpc(
                neutral,
                "Now I will ask you some questions, but be warned I have other sources of information that will corroborate your answers.",
            )
            chatPlayer(neutral, "I am ready to answer your questions, Operative Nighthawk.")
            var right = 0
            for ((question, answers, correct) in REPORT) {
                chatNpc(neutral, question)
                val picked = choice3(answers[0], 0, answers[1], 1, answers[2], 2)
                chatPlayer(neutral, answers[picked])
                if (picked == correct) right++
            }
            if (right < REPORT.size) {
                chatNpc(
                    neutral,
                    "Do not think you can lie to me. Come back when you are more inclined to give me the information I require.",
                )
                return@startDialogue
            }
            chatNpc(neutral, "Hmmm. I believe you're telling me the truth.")
            chatPlayer(neutral, "I would not lie to you.")
            chatNpc(
                neutral,
                "Well done! I shall inform the King of your good work. I have been authorised to give you this...",
            )
            paid = true
            mesbox("Slug Hemligssen hands you 2500 coins.")
        }
        if (!paid || state >= MAWNIS_OFFER) return
        invAddOrDrop(objRepo, FrisObjs.coins, REPORT_REWARD)
        setState(MAWNIS_OFFER)
        // The rest of the scene (Big Daddy's orders): the right answers' branch after the coins.
        val answered = dialogue.branch("Reporting to Slug", "There are two bridges to repair.")
        val right =
            answered.firstOrNull { it is QuestDialogue.Node.Cond && it.text.startsWith("If all") }
        val rest = right?.children.orEmpty().dropWhile { it !is QuestDialogue.Node.Box }.drop(1)
        if (rest.isNotEmpty()) {
            startDialogue(npc) {
                QuestDialogueRunner(SimpleQuestHooks(rewrites = { rewrite(it) }), hall)
                    .run(this, rest)
            }
        }
    }

    /**
     * 230: "Meeting with Slug again": dressed (and empty-handed) -> 235; otherwise a box for each
     * missing piece. At 235 the same briefing repeats.
     */
    private suspend fun ProtectedAccess.briefAgain(npc: Npc) {
        val ready = wearsJester() && handsFree()
        val missing = FrisObjs.jester.map { (obj, _) -> invTotal(worn, obj) == 0 }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If not wearing the outfit and with something in hands:" to { !ready },
                        "With the jester outfit equipped and nothing in hands:" to { ready },
                    ),
                // true hides a box: only the missing pieces (and full hands) are named.
                boxes =
                    mapOf(
                        "You are not wearing the jester's hat." to suspend { !missing[0] },
                        "You are not wearing the jester's shirt." to suspend { !missing[1] },
                        "You are not wearing the jester's leggings." to suspend { !missing[2] },
                        "You are not wearing the jester's boots." to suspend { !missing[3] },
                        "You still have items in your hands." to suspend { handsFree() },
                    ),
                rewrites = { rewrite(it) },
            )
        runQuestSection(npc, dialogue, "Meeting with Slug again", hooks, hall)
        if (ready && state == SPY_AGAIN) setState(PERFORM_AGAIN)
    }

    /**
     * 240: "Talking to Slug" (the second report): Etceteria / potions / you; wrong answers are
     * heard out, then refused -> 2,500 coins, 260.
     */
    private suspend fun ProtectedAccess.reportAgain(npc: Npc) {
        var paid = false
        val name = player.fremennikName
        startDialogue(npc) {
            chatNpc(neutral, "Are you ready to make your report, $name?")
            val start = choice2("Yes, I am.", 1, "No, I need to make a fool of myself again.", 2)
            if (start == 2) {
                chatPlayer(neutral, "No, I need to make a fool of myself again.")
                chatNpc(
                    neutral,
                    "Please pay more attention to what the Burgher's advisors say this time. Are you ready?",
                )
                chatPlayer(neutral, "I am ready.")
                if (!(wearsJester() && handsFree())) {
                    chatNpc(
                        neutral,
                        "Not dressed like that you're not! You'd better get the rest of your kit, or empty your hands if you have anything in them.",
                    )
                    return@startDialogue
                }
                chatNpc(neutral, "Indeed, you look very dapper in your costume.")
                chatNpc(
                    neutral,
                    "When you are done, come back and talk to me to give your report. I will make sure the King is informed.",
                )
                return@startDialogue
            }
            chatPlayer(neutral, "Yes, I am.")
            chatNpc(
                neutral,
                "Now I will ask you some questions, but be warned I have other sources of information that can corroborate your answers.",
            )
            chatPlayer(neutral, "I am ready to answer your questions.")
            var right = 0
            for ((question, answers, correct) in REPORT_AGAIN) {
                chatNpc(neutral, question)
                val picked = choice3(answers[0], 0, answers[1], 1, answers[2], 2)
                chatPlayer(neutral, answers[picked])
                if (picked == correct) right++
            }
            if (right < REPORT_AGAIN.size) {
                chatNpc(
                    neutral,
                    "Do not think you can lie to me. Come back when you are more inclined to give me the information I require.",
                )
                return@startDialogue
            }
            chatNpc(
                neutral,
                "Hmmm, that is very interesting. I believe you're telling me the truth.",
            )
            chatPlayer(neutral, "I would not lie to you.")
            chatNpc(neutral, "Clearly not. Well, here is your fee.")
            if (!hasSpace()) {
                chatNpc(neutral, "You don't have space for the King's reward.")
                return@startDialogue
            }
            paid = true
            mesbox("The Spymaster hands you 2500 coins.")
            chatNpc(
                neutral,
                "Right, $name, you had better go and talk to the King. I expect he'll want to discuss your intelligence.",
            )
        }
        if (!paid || state >= REPORTED_AGAIN) return
        invAddOrDrop(objRepo, FrisObjs.coins, REPORT_REWARD)
        setState(REPORTED_AGAIN)
    }

    /* Mawnis */

    private suspend fun ProtectedAccess.talkMawnis(npc: Npc) {
        if (state in PERFORM_AGAIN until REPORTED_AGAIN && wearsJester()) {
            performAgain(npc)
            return
        }
        if (state >= MAWNIS_OFFER) {
            talkMawnisTasks(npc)
            return
        }
        if (!wearsJester()) {
            runQuestSection(
                npc,
                dialogue,
                "Talking to Mawnis",
                SimpleQuestHooks(rewrites = { rewrite(it) }),
                hall,
            )
            return
        }
        if (state < PERFORM) {
            runQuestSection(
                npc,
                dialogue,
                "Talking to Mawnis",
                SimpleQuestHooks(rewrites = { rewrite(it) }),
                hall,
            )
            return
        }
        val free = handsFree()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is holding something:" to { !free },
                        "If the player's hands are free:" to { free },
                        "First performance:" to { state == PERFORM },
                        "Subsequent performances:" to { state > PERFORM },
                    ),
                rewrites = { rewrite(it) },
            )
        runQuestSection(npc, dialogue, "Talking to Mawnis (2)", hooks, hall)
        if (free) startShow(npc, PLANS)
    }

    /**
     * 235: "Performing for the Burgher again" (from 240 an encore is allowed): the same act, while
     * Fridleif and Thakkrad discuss the militia near Etceteria and Thakkrad's potions -> 240.
     */
    private suspend fun ProtectedAccess.performAgain(npc: Npc) {
        if (!handsFree()) {
            // The first act's search ("If the player is holding something:").
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If the player is holding something:" to { true },
                            "If the player's hands are free:" to { false },
                        ),
                    rewrites = { rewrite(it) },
                )
            runQuestSection(npc, dialogue, "Talking to Mawnis (2)", hooks, hall)
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "First performance:" to { state == PERFORM_AGAIN },
                        "Subsequent performances:" to { state > PERFORM_AGAIN },
                    ),
                rewrites = { rewrite(it) },
            )
        runQuestSection(npc, dialogue, "Talking to Mawnis Burowgar (4)", hooks, hall)
        startShow(npc, PLANS_AGAIN)
    }

    private fun ProtectedAccess.startShow(mawnis: Npc, plans: List<Pair<Boolean, String>>) {
        if (shows.containsKey(player.uid.packed)) return
        shows[player.uid.packed] = Show(mawnis, plans)
        VarPlayerIntMapSetter.set(player, FrisNeitVarBits.minimap_state, MINIMAP_HIDDEN)
        ifOpenOverlay(FrisJesterInterfaces.task, components.toplevel_target_side12)
        // The moves are op1 clicks on the panel (the server drops clicks without events).
        for (move in Move.entries) ifSetEvents(move.button(), -1..-1, IfEvent.Op1)
        softTimer(FrisTimers.jester, 1)
    }

    private fun showTick(player: Player) {
        val show = shows[player.uid.packed]
        if (show == null) {
            player.clearSoftTimer(FrisTimers.jester)
            return
        }
        if (
            player.coords.level != show.mawnis.coords.level ||
                player.coords.chebyshevDistance(show.mawnis.coords) > SHOW_RANGE
        ) {
            endShow(player, show, success = false)
            return
        }
        val clicked = show.clicked
        show.clicked = null
        if (clicked != null) {
            player.anim(clicked.seq())
            val expected = show.expected
            if (expected == null) return
            if (clicked != expected) {
                endShow(player, show, success = false)
                return
            }
            show.expected = null
            show.pause = MOVE_TICKS
            if (show.round >= ROUNDS) {
                endShow(player, show, success = true)
            }
            return
        }
        if (show.expected != null) {
            if (--show.ticksLeft <= 0) endShow(player, show, success = false)
            return
        }
        if (--show.pause > 0) return
        // Next call, and the next line of the council's talk (in order, as the Wiki quotes it).
        val move = CALLABLE[show.round % CALLABLE.size]
        show.expected = move
        show.ticksLeft = RESPONSE_TICKS
        show.mawnis.say(move.call)
        show.plans.getOrNull(show.round)?.let { (thakkrad, line) ->
            val speaker =
                nearby(show.mawnis, if (thakkrad) FrisNeitNpcs.thakkrad else FrisNeitNpcs.fridleif)
            speaker?.say(line)
            val name = if (thakkrad) "Thakkrad Sigmundson" else "Fridleif Shieldson"
            player.mes("$name: $line")
        }
        show.round++
    }

    private fun nearby(mawnis: Npc, type: NpcType): Npc? =
        npcRepo.findAll(ZoneKey.from(mawnis.coords), 1).firstOrNull { it.type.id == type.id }

    private fun endShow(player: Player, show: Show, success: Boolean) {
        shows.remove(player.uid.packed)
        player.clearSoftTimer(FrisTimers.jester)
        VarPlayerIntMapSetter.set(player, FrisNeitVarBits.minimap_state, 0)
        player.ifOpenOverlay(interfaces.emote, components.toplevel_target_side12, events)
        if (!success) {
            show.mawnis.say("Useless fool! Return when you routine is more polished!")
            return
        }
        show.mawnis.say("Well, thank you, that was much better than the last jester.")
        when (player.questState(FREMENNIK_ISLES)) {
            PERFORM -> player.setQuestState(FREMENNIK_ISLES, PERFORMED)
            PERFORM_AGAIN -> player.setQuestState(FREMENNIK_ISLES, PERFORMED_AGAIN)
        }
    }

    /* Mawnis's tasks (90-160): the rope, the split logs, the bridges. */

    private fun ProtectedAccess.hasSpace(): Boolean =
        inv.freeSpace() > 0 || invTotal(inv, FrisObjs.coins) > 0

    /** Thakkrad pays [amount] if there is room for it, and then [reached] sets the stage it brings. */
    private fun ProtectedAccess.pay(amount: Int, reached: () -> Unit): suspend () -> Boolean = {
        if (hasSpace()) {
            invAddOrDrop(objRepo, FrisObjs.coins, amount)
            reached()
        }
        true
    }

    private fun ProtectedAccess.ropes(): Int = invTotal(inv, FrisNeitObjs.rope)

    private suspend fun ProtectedAccess.talkMawnisTasks(npc: Npc) {
        if (state >= COMPLETE) {
            postQuest(npc)
            return
        }
        // Mawnis cures only while the armour is being made; Thakkrad cures for good.
        if (state == GEAR && hasYakHide()) {
            cure(npc)
            return
        }
        when (state) {
            MAWNIS_OFFER -> introduce(npc)
            in ROPE_ASKED until LOGS_ASKED -> deliverRope(npc)
            in LOGS_ASKED until REPAIRING -> deliverLogs(npc, fromThakkrad = false)
            in REPAIRING until BRIDGES_REPAIRED ->
                runQuestSection(npc, dialogue, "Talking to Mawnis (3)", plainHooks(), hall)
            in BRIDGES_REPAIRED until BRIDGES_DONE -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions = spaceConditions(),
                        boxes = mapOf(THAKKRAD_PAYS_BRIDGES to pay(BRIDGES_REWARD) { player.setQuestState(FREMENNIK_ISLES, BRIDGES_DONE) }),
                        rewrites = { rewrite(it) },
                    )
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Mawnis after repairing both bridges",
                    hooks,
                    hall,
                )
            }
            in BRIDGES_DONE until DECREE ->
                runQuestSection(npc, dialogue, "Talking to Mawnis Burowgar (3)", plainHooks(), hall)
            DECREE -> deliverDecree(npc)
            GEAR -> armourTalk(npc)
            SHIELD -> shieldTalk(npc)
            // Authored (not Wiki): no Mawnis lines during the battle; Fridleif, at his side,
            // repeats where the militia went.
            in TROLLS until KING_DEAD ->
                runQuestSection(npc, dialogue, "Talking to Fridleif (4)", plainHooks(), hall)
            in KING_DEAD until HANDED -> victorious(npc)
            in HANDED until COMPLETE -> chooseRewards(npc)
            in DECREE_GIVEN until COMPLETE ->
                runQuestSection(npc, dialogue, "Talking to Mawnis again (2)", plainHooks(), hall)
            else -> runQuestSection(npc, dialogue, "Talking to Mawnis again", plainHooks(), hall)
        }
    }

    private fun ProtectedAccess.plainHooks() = SimpleQuestHooks(rewrites = { rewrite(it) })

    /* The champion's gear (280-300) */

    private fun ProtectedAccess.hasYakHide(): Boolean = invTotal(inv, FrisNeitObjs.yak_hide) > 0

    private fun ProtectedAccess.carries(obj: ObjType): Boolean =
        invTotal(inv, obj) + invTotal(worn, obj) > 0

    /**
     * "Talking with Thakkrad or Maris with yak-hide": 5 coins a hide (Wiki "Cured yak-hide"), all
     * or one. From 280 on, and after the quest.
     */
    private suspend fun ProtectedAccess.cure(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have enough money for all hides:" to
                            {
                                invTotal(inv, objs.coins) <
                                    CURE_PRICE * invTotal(inv, FrisNeitObjs.yak_hide)
                            }
                    ),
                options =
                    mapOf(
                        "Cure all my hides." to
                            suspend { cureHides(invTotal(inv, FrisNeitObjs.yak_hide)) },
                        "Cure one hide." to suspend { cureHides(1) },
                    ),
                rewrites = { rewrite(it) },
            )
        runQuestSection(npc, dialogue, "Talking with Thakkrad or Maris with yak-hide", hooks, hall)
    }

    private fun ProtectedAccess.cureHides(count: Int) {
        val n =
            minOf(
                count,
                invTotal(inv, FrisNeitObjs.yak_hide),
                invTotal(inv, objs.coins) / CURE_PRICE,
            )
        if (n <= 0) return
        if (invDel(inv, objs.coins, n * CURE_PRICE).failure) return
        if (invDel(inv, FrisNeitObjs.yak_hide, n).failure) {
            invAdd(inv, objs.coins, n * CURE_PRICE)
            return
        }
        invAdd(inv, FrisNeitObjs.yak_hide_cured, n)
    }

    /**
     * 280: one piece of yak-hide armour -> a reminder; both (carried or worn) -> the shield (290).
     */
    private suspend fun ProtectedAccess.armourTalk(npc: Npc) {
        val body = carries(FrisNeitObjs.yak_body)
        val legs = carries(FrisNeitObjs.yak_legs)
        when {
            body && legs -> {
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Mawnis after making a full set of yak-hide",
                    plainHooks(),
                    hall,
                )
                if (state == GEAR) setState(SHIELD)
            }
            body || legs ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Mawnis after having made one piece of yak-hide armour",
                    plainHooks(),
                    hall,
                )
            else ->
                runQuestSection(npc, dialogue, "Talking to Mawnis again (2)", plainHooks(), hall)
        }
    }

    /* The Troll King's head and the rewards (320-340) */

    /**
     * 320/325 "Returning to Mawnis victorious": the head (carried) is handed over -> 330. The helm
     * comes with the quest rewards at the end (QuestRewards), not at "hands you his crown".
     */
    private suspend fun ProtectedAccess.victorious(npc: Npc) {
        val has = invTotal(inv, FrisTrollObjs.head) > 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Without the ice troll king head:" to { !has },
                        "With the ice troll king head:" to { has },
                    ),
                boxes =
                    mapOf(
                        HEAD_HANDED to
                            suspend {
                                if (
                                    state in KING_DEAD..HEAD &&
                                        invDel(inv, FrisTrollObjs.head, 1).success
                                ) {
                                    setState(HANDED)
                                }
                                false
                            }
                    ),
                rewrites = { rewrite(it) },
            )
        runQuestSection(npc, dialogue, "Returning to Mawnis victorious", hooks, hall)
        if (state in HANDED until COMPLETE) chooseRewards(npc)
    }

    /**
     * Wiki: "Two lots of 10,000 Combat experience (choose between Strength, Attack, Defence or
     * Hitpoints)", the same skill allowed twice. 330 -> 331 -> 332, then the quest completes.
     * Authored: the menu's wording.
     */
    private suspend fun ProtectedAccess.chooseRewards(npc: Npc) {
        while (state in HANDED until COMPLETE && state < BOTH_CHOSEN) {
            var skill: org.rsmod.game.type.stat.StatType? = null
            startDialogue(npc) {
                // The Wiki gives the choice, not the menu's text.
                skill = // Authored (not Wiki)
                    choice4(
                        "Attack",
                        stats.attack,
                        "Strength",
                        stats.strength,
                        "Defence",
                        stats.defence,
                        "Hitpoints",
                        stats.hitpoints,
                        title = "Choose a skill for 10,000 experience",
                    )
            }
            val chosen = skill ?: return
            if (state !in HANDED until BOTH_CHOSEN) return
            statAdvance(chosen, COMBAT_REWARD_XP * xpMods.get(player, chosen))
            setState(if (state == HANDED) ONE_CHOSEN else BOTH_CHOSEN)
        }
        if (state == BOTH_CHOSEN) completeQuest(FREMENNIK_ISLES)
    }

    /**
     * Post-quest "Talking to Mawnis Burowgar": another helm for 50,000 coins. Written out here
     * because the transcript's coin check shares a cond group with the helm checks (the runner
     * takes only the first true cond). Authored: one helm per purchase (no Reclaim interface).
     */
    private suspend fun ProtectedAccess.postQuest(npc: Npc) {
        val helm = FrisObjs.helm
        val owns = invTotal(inv, helm) + invTotal(bank, helm) + invTotal(worn, helm) > 0
        startDialogue(npc) {
            chatNpc(
                neutral,
                rewrite(POST_QUEST_THANKS),
            )
            val more =
                choice2(
                    "I thank you again for presenting me with such a helm.",
                    1,
                    "Have you got any more of those helms?",
                    2,
                    title = "Select an Option",
                )
            if (more == 1) {
                chatPlayer(neutral, "I thank you again for presenting me with such a helm.")
                return@startDialogue
            }
            chatPlayer(quiz, "Have you got any more of those helms?")
            if (!owns) {
                chatNpc(
                    neutral,
                    "What, the priceless heirloom that I gave to you as a sign of my trust and " +
                        "gratitude?",
                )
                chatPlayer(neutral, "Err yes, that one. I may have mislaid it.")
                chatNpc(
                    neutral,
                    "It's a good job I have alert and loyal men who notice when such a precious " +
                        "item is left laying around, and who pick it up.",
                )
                chatNpc(neutral, "I'm afraid I'm going to have to charge you a 50,000 coin handling cost.")
            } else {
                chatNpc(
                    neutral,
                    "Well, yes, I do. But I'm going to have to charge you 50,000 coins - these are " +
                        "precious, you know!",
                )
            }
            if (invTotal(inv, objs.coins) < HELM_PRICE) {
                chatPlayer(neutral, "I don't have that much money on me.")
                chatNpc(neutral, "Well, come back when you do.")
                return@startDialogue
            }
            val accept =
                choice2(
                    "Very well, I accept.",
                    1,
                    "I don't think I can afford that, sorry.",
                    2,
                    title = "Select an Option",
                )
            if (accept != 1) {
                chatPlayer(neutral, "I don't think I can afford that, sorry.")
                chatNpc(neutral, "Well, come back when you can.")
                return@startDialogue
            }
            chatPlayer(neutral, "Very well, I accept.")
            if (invDel(inv, objs.coins, HELM_PRICE).success) {
                invAddOrDrop(objRepo, helm)
                objbox(helm, "The Burgher hands you his helm.")
            }
        }
    }

    /** 290: with the Neitiznot shield (carried or worn), the oaths -> 300. */
    private suspend fun ProtectedAccess.shieldTalk(npc: Npc) {
        if (!carries(FrisNeitObjs.shield)) {
            runQuestSection(
                npc,
                dialogue,
                "Talking to Mawnis before making the shield",
                plainHooks(),
                hall,
            )
            return
        }
        runQuestSection(npc, dialogue, "Talking to Mawnis (4)", plainHooks(), hall)
        if (state == SHIELD) setState(TROLLS)
    }

    /**
     * 270: "Talking to Mawnis Burowgar" with the King's decree (carried): handed over (275), then
     * the rites of a Fremennik champion -> 280. Lost: back to the King for another copy.
     */
    private suspend fun ProtectedAccess.deliverDecree(npc: Npc) {
        val has = invTotal(inv, FrisTaxObjs.decree) > 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the royal decree was lost:" to { !has },
                        "If the player has the royal decree:" to { has },
                    ),
                boxes =
                    mapOf(
                        DECREE_HANDED to
                            suspend {
                                if (invDel(inv, FrisTaxObjs.decree, 1).success && state == DECREE) {
                                    setState(DECREE_GIVEN)
                                }
                                false
                            }
                    ),
                rewrites = { rewrite(it) },
            )
        runQuestSection(npc, dialogue, "Talking to Mawnis Burowgar (5)", hooks, hall)
        if (state == DECREE_GIVEN) setState(GEAR)
    }

    private fun ProtectedAccess.spaceConditions(): Map<String, () -> Boolean> =
        mapOf(
            "Without free inventory space:" to { !hasSpace() },
            "With free inventory space:" to { hasSpace() },
        )

    /**
     * 90: "Talking to Mawnis Burowgar" (a jester is sent off; otherwise the Burgher's test and
     * Thakkrad's rope task -> 100). Eight ropes already carried are shown at once (they're kept) ->
     * 1,000 coins, 110, and the rest of "Rope delivery".
     */
    private suspend fun ProtectedAccess.introduce(npc: Npc) {
        val jester = wearsJester()
        val carried = ropes() >= ROPES
        val noted = !carried && invTotal(inv, FrisNeitObjs.cert_rope) >= ROPES
        val banked = !carried && !noted && invTotal(bank, FrisNeitObjs.rope) >= ROPES
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "With the full jester outfit equipped:" to { jester },
                        "After giving Slug the info but before being tasked with gaining the trust of Mawnis:" to
                            {
                                false
                            },
                        "After giving Slug the info and tasked with gaining the trust of Mawnis:" to
                            {
                                true
                            },
                        "If the player doesn't have 8 ropes in the inventory or bank:" to
                            {
                                !carried && !noted && !banked
                            },
                        "If the player has at least 8 ropes in their bank:" to { banked },
                        "If the player has at least 8 noted ropes in their inventory:" to { noted },
                        "If the player has at least 8 ropes in their inventory:" to { carried },
                    ) + spaceConditions(),
                boxes = mapOf(THAKKRAD_PAYS_ROPE to pay(ROPE_REWARD) { player.setQuestState(FREMENNIK_ISLES, LOGS_ASKED) }),
                rewrites = { rewrite(it) },
            )
        runQuestSection(npc, dialogue, "Talking to Mawnis Burowgar", hooks, hall)
        if (jester) return
        if (state == MAWNIS_OFFER) setState(ROPE_ASKED)
        if (state == LOGS_ASKED) playAfter(npc, "Rope delivery", THAKKRAD_PAYS_ROPE)
    }

    /** 100: "Rope delivery" with eight ropes (kept) -> 1,000 coins, 110; else "Rope gathering". */
    private suspend fun ProtectedAccess.deliverRope(npc: Npc) {
        if (ropes() < ROPES) {
            runQuestSection(npc, dialogue, "Talking to Mawnis Burowgar (2)", plainHooks(), hall)
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions = spaceConditions(),
                boxes = mapOf(THAKKRAD_PAYS_ROPE to pay(ROPE_REWARD) { player.setQuestState(FREMENNIK_ISLES, LOGS_ASKED) }),
                rewrites = { rewrite(it) },
            )
        runQuestSection(npc, dialogue, "Rope delivery", hooks, hall)
    }

    /**
     * 110: "Split log delivery" (to Mawnis or Thakkrad) with eight split logs (kept) -> 1,500, 140.
     */
    private suspend fun ProtectedAccess.deliverLogs(npc: Npc, fromThakkrad: Boolean) {
        val logs = invTotal(inv, FrisNeitObjs.split_log) >= SPLIT_LOGS
        // The section's four top-level conditions form one group (first true wins), so the
        // speaker's greeting is said here and the group goes on to the items check.
        startDialogue(npc) {
            if (fromThakkrad) {
                chatNpc(
                    quiz,
                    "Hello again, do you have the eight split logs that I asked you to make?",
                )
            } else {
                chatNpc(
                    quiz,
                    "Hello again; do you have the eight split logs that Thakkrad asked you to make?",
                )
            }
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If speaking to Mawnis:" to { false },
                        "If speaking to Thakkrad:" to { false },
                        "Without the items in your inventory:" to { !logs },
                        "With the items in your inventory:" to { logs },
                    ) + spaceConditions(),
                boxes = mapOf(THAKKRAD_PAYS_LOGS to pay(LOGS_REWARD) { player.setQuestState(FREMENNIK_ISLES, FremennikIslesBridges.REPAIRING) }),
                rewrites = { rewrite(it) },
            )
        runQuestSection(npc, dialogue, "Split log delivery", hooks, hall)
    }

    /** Plays [section] from just after its [box] (a scene the transcript continues into). */
    private suspend fun ProtectedAccess.playAfter(npc: Npc, section: String, box: String) {
        fun after(nodes: List<QuestDialogue.Node>): List<QuestDialogue.Node>? {
            for ((i, node) in nodes.withIndex()) {
                if (node is QuestDialogue.Node.Box && node.text == box) return nodes.drop(i + 1)
                after(node.children)?.let {
                    return it
                }
            }
            return null
        }
        val rest = after(dialogue.section(section)).orEmpty()
        if (rest.isEmpty()) return
        startDialogue(npc) { QuestDialogueRunner(plainHooks(), hall).run(this, rest) }
    }

    /* The court */

    private suspend fun ProtectedAccess.talkAdviser(npc: Npc, thakkrad: Boolean) {
        val jester = wearsJester()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "With the full jester outfit equipped:" to { jester },
                        "Without the full jester outfit equipped:" to { !jester },
                    ),
                rewrites = { rewrite(it) },
            )
        if (thakkrad && state in LOGS_ASKED until REPAIRING) {
            deliverLogs(npc, fromThakkrad = true)
            return
        }
        if (thakkrad && state >= GEAR && hasYakHide()) {
            cure(npc)
            return
        }
        val section =
            when {
                state >= COMPLETE ->
                    if (thakkrad) "Talking to Thakkrad (6)" else "Talking to Fridleif (5)"
                state >= KING_DEAD -> "Talking to Thakkrad or Fridleif"
                state >= TROLLS ->
                    if (thakkrad) "Talking to Thakkrad (5)" else "Talking to Fridleif (4)"
                state >= DECREE_GIVEN ->
                    if (thakkrad) "Talking to Thakkrad (4)" else "Talking to Fridleif (3)"
                state >= SPY_AGAIN ->
                    if (thakkrad) "Talking to Thakkrad Sigmundson"
                    else "Talking to Fridleif Shieldson (2)"
                state >= BRIDGES_DONE ->
                    if (thakkrad) "Talking to Thakkrad (3)" else "Talking to Fridleif (2)"
                state >= LOGS_ASKED ->
                    if (thakkrad) "Talking to Thakkrad (2)" else "Talking to Fridleif Shieldson"
                state >= ROPE_ASKED -> "Talking to Fridleif or Thakkrad"
                state >= MAWNIS_OFFER -> "Fridleif Shieldson"
                thakkrad -> "Talking to Thakkrad"
                else -> "Talking to Fridleif"
            }
        runQuestSection(npc, dialogue, section, hooks, hall)
    }

    private suspend fun ProtectedAccess.talkBouncer(npc: Npc) {
        val jester = wearsJester()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "With the full jester outfit equipped:" to { jester },
                        "Without the full jester outfit equipped:" to { !jester },
                    ),
                rewrites = { rewrite(it) },
            )
        val section =
            when {
                state >= COMPLETE -> "Talking to Trogen or Kjedelig (3)"
                state >= DECREE_GIVEN -> "Talking to Trogen or Kjedelig (2)"
                state >= SPY_AGAIN -> "Talking to Trogen or Kjedelig"
                state >= ROPE_ASKED -> "Talking to Kjedelig or Trogen (4)"
                state >= MAWNIS_OFFER -> "Talking to Kjedelig or Trogen (3)"
                state >= PERFORMED -> "Talking to Kjedelig or Trogen after the performance"
                state == PERFORM && jester -> "Talking to Kjedelig or Trogen (2)"
                else -> "Talking to Kjedelig or Trogen"
            }
        runQuestSection(npc, dialogue, section, hooks, hall)
    }

    companion object {
        /* Quest Helper stage values. */
        const val PERFORM = 55
        const val PERFORMED = 60
        const val MAWNIS_OFFER = 90
        const val ROPE_ASKED = 100
        const val LOGS_ASKED = 110
        const val REPAIRING = FremennikIslesBridges.REPAIRING
        const val BRIDGES_REPAIRED = FremennikIslesBridges.BRIDGES_REPAIRED

        /** Thakkrad wants eight ropes, then eight split logs (both kept for the bridges). */
        const val ROPES = 8
        const val SPLIT_LOGS = 8
        /** Wiki: 1,000 coins for the rope, 1,500 for the logs, 1,500 for the bridges. */
        const val ROPE_REWARD = 1000
        const val LOGS_REWARD = 1500
        const val BRIDGES_REWARD = 1500
        private const val THAKKRAD_PAYS_ROPE = "Thakkrad Sigmundson hands you 1000 coins."
        private const val THAKKRAD_PAYS_LOGS = "Thakkrad Sigmundson hands you 1500 coins."
        private const val THAKKRAD_PAYS_BRIDGES = THAKKRAD_PAYS_LOGS

        /** Wiki: "Slug rewards you with 2,500 coins." */
        const val REPORT_REWARD = 2500

        /** 330 head handed, 331 one combat skill chosen, 332 both. */
        const val ONE_CHOSEN = 331
        const val BOTH_CHOSEN = 332
        /** Transcript: "I'm going to have to charge you 50,000 coins". */
        const val HELM_PRICE = 50000
        private const val POST_QUEST_THANKS =
            "I am proud that the helm of my ancestors will be worn in battle. I thank you on behalf of all my kinsmen, [Fremennik name]."
        const val COMBAT_REWARD_XP = 10000.0
        private const val HEAD_HANDED = "You hand the Troll King's head to Mawnis Burowgar."

        /** Wiki "Cured yak-hide": Thakkrad cures a hide for 5 coins. */
        const val CURE_PRICE = 5

        /* The performance's pace (authored: the Wiki gives none). */
        const val ROUNDS = 10
        const val RESPONSE_TICKS = 6
        const val MOVE_TICKS = 3
        const val FIRST_CALL_DELAY = 2
        const val MINIMAP_HIDDEN = 2
        /** Walking away from the Burgher ends the act. */
        const val SHOW_RANGE = 8

        private val CALLABLE = Move.entries.filter { it != Move.Bow }

        /** "Friedleif and Thakkrad's plans" in order: (Thakkrad speaking, line). */
        private val PLANS =
            listOf(
                false to "When do we assault the caves?",
                true to "I can be ready in two days.",
                false to "Good, my recruits are nearly ready",
                true to "How many militia have you trained?",
                false to "Seventeen, so far",
                true to "More shields will be completed by noon.",
                false to "And the armour?",
                true to "I will finish their armour tomorrow",
                false to "And the two bridges we need repaired?",
                true to "I will fix them as soon as I can.",
            )

        /** "Friedleif and Thakkrad's plans" in the second act (Quest Helper 235). */
        private val PLANS_AGAIN =
            listOf(
                false to "So what do you think of the Burgher's Champion?",
                true to "They seem honourable and courageous to me.",
                false to "What about their collaboration with King Sorvott?",
                true to "Well I trust Mord Gunnars, and he works for the King.",
                false to "And the Champion did help repair your bridges.",
                true to "Yes, well. So are your militia ready?",
                false to "I have them anchored near Etceteria.",
                true to "Then I shall sail the potions to them tonight.",
                false to "Then we are ready to launch our raid at dawn?",
                true to "Absolutely. Long live Burgher Burowgar",
            )

        /** Slug's second questions ("Talking to Slug" after the second act), in Wiki order. */
        private val REPORT_AGAIN =
            listOf(
                Triple(
                    "Where are Neitiznot's militia?",
                    listOf(
                        "They are in a secluded bay, near Miscellania.",
                        "They are in a secluded bay, near Etceteria.",
                        "They are in a secluded bay, near Rellekka.",
                    ),
                    1,
                ),
                Triple(
                    "What will Thakkrad deliver to Neitiznot's militia tonight?",
                    listOf(
                        "They will be given some potions.",
                        "They will be given some fine ale and meat.",
                        "They will be given some party hats and balloons.",
                    ),
                    0,
                ),
                Triple(
                    "Who has been helping Burgher Mawnis Burowgar?",
                    listOf(
                        "Chieftain Brundt of Rellekka has been helping Neitiznot.",
                        "Advisor Ghrim of Miscellania has been helping Neitiznot.",
                        "I have been helping Neitiznot.",
                    ),
                    2,
                ),
            )

        private const val DECREE_HANDED = "You hand King Sorvott's document to Mawnis Burowgar."

        /** Slug's questions, their answers and the right one ("Reporting to Slug"). */
        private val REPORT =
            listOf(
                Triple(
                    "How soon does Thakkrad think Neitiznot's troops can be ready?",
                    listOf(
                        "They are ready now.",
                        "They will be ready tomorrow.",
                        "They will be ready in two days.",
                    ),
                    2,
                ),
                Triple(
                    "How many militia have been trained?",
                    listOf(
                        "Sixteen militia have been trained.",
                        "Seventeen militia have been trained.",
                        "Eighteen militia have been trained.",
                    ),
                    1,
                ),
                Triple(
                    "How many bridges does Thakkrad need repairing?",
                    listOf(
                        "There are two bridges to repair.",
                        "There are three bridges to repair.",
                        "There are four bridges to repair.",
                    ),
                    0,
                ),
            )
    }
}

internal object FrisNeitNpcs : NpcReferences() {
    val slug = find("fris_spymaster")
    /** Children of the `fris_r_burgher` multinpc (varbit fris_king: 0 crown, 1 no crown). */
    val mawnis = listOf(find("fris_r_burgher_crown"), find("fris_r_burgher_nocrown"))
    val thakkrad = find("fris_r_engineer")
    val fridleif = find("fris_r_gaurdcaptain")
    val bouncers = listOf(find("frisb_bouncer_1"), find("frisb_bouncer_2"))
    val honour_guards = listOf(find("frisb_n_brg_grd_inside"), find("frisb_n_brg_grd_outside"))
}

internal object FrisNeitObjs : ObjReferences() {
    val rope = find("rope")
    val cert_rope = find("cert_rope")
    val split_log = find("arctic_pine_split")
    val yak_hide = find("yak_hide")
    val yak_hide_cured = find("yak_hide_cured")
    val yak_body = find("yak_hide_armour_body")
    val yak_legs = find("yak_hide_armour_greaves")
    val shield = find("fremmenik_round_shield")
}

internal object FrisJesterInterfaces : InterfaceReferences() {
    val task = find("frisd_jestertask")
}

internal object FrisJesterComponents : ComponentReferences() {
    val talk = find("frisd_jestertask:frisd_talkbutton")
    val dance = find("frisd_jestertask:frisd_dancebutton")
    val juggle = find("frisd_jestertask:frisd_jugglebutton")
    val skip = find("frisd_jestertask:frisd_skipbutton")
    val pie = find("frisd_jestertask:frisd_piebutton")
    val jig = find("frisd_jestertask:frisd_jigbutton")
    val bow = find("frisd_jestertask:frisd_bowbutton")
}

internal object FrisSeqs : SeqReferences() {
    val talk = find("human_fris_talk")
    val juggle = find("fris_juggling")
    val skip = find("human_fris_skip")
    val pie = find("fris_human_pie")
    val jig = find("fris_human_jig")
}

internal object FrisNeitVarBits : VarBitReferences() {
    val minimap_state = find("minimap_state")
}

internal object FrisTimers : TimerReferences() {
    /** Custom timer (65594): one tick of the jester performance. */
    val jester = find("fris_jester")
}
