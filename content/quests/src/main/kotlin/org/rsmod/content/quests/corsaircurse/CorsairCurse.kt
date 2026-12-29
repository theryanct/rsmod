package org.rsmod.content.quests.corsaircurse

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDigSpots
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.cutscene.CutsceneRunner
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.content.travel.ships.sailTo
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Corsair Curse (OSRS Wiki). Varbit `corscurs_progress` on the real OSRS values (RuneLite
 * Quest Helper; cache db end state 60; the cache multis: Tock leaves the crossroads after 5, his
 * Rimmington ferry Talks from 10 and Travels from 15, the driftwood burns at 49, the sick Ithoi
 * goes after 51, the crew's post-quest forms and the cove bank from 60): 10 agreed to help, 15
 * sailed (the whole investigation: Ithoi, then the crew), 20 every theory ruled out, 25 Tock's
 * "traitor" talk, 30 Gnocchi's dinner, 35 Arsen's Francois, 45 Ithoi confessed, 49 the driftwood
 * cutscene (Ithoi seen running), 50 back to Tock, 52 his order (Ithoi waits in his hut), 55
 * Ithoi dead, 60 complete (1,200 Firemaking xp, 2 QP).
 *
 * Each crew member's "curse" has its own cache varbit: Colin (`corscurs_cabinboy`: Ithoi's
 * telescope) and Gnocci (`corscurs_cook`: dig up the doll; the cache shows it at 2) 1 story, 2
 * investigated, 3 debunked; Arsen (`corscurs_thief`: Tock's relic back to Chief Tess) 2 story, 4
 * returned, 6 debunked. `corscurs_navigator` = 1: Ithoi told you his theory (QH).
 *
 * Boats here until content/travel exists: Tock's Travel op between Rimmington and the cove.
 * Ithoi running out to the burning driftwood is a live-map cutscene. Not done: the other
 * cutscenes, Ithoi's instance (he's spawned beside you), Big Chompy Bird Hunting
 * lines (treated as not done), "nothing interesting" lines for item-on-npc.
 */
class CorsairCurse
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val fight: QuestBossFight,
    private val spawns: TempSpawns,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val cutscenes: CutsceneRunner,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(CorsairCurse::class.java, "corsair_curse") }

    override fun ScriptContext.startup() {
        JournalStages.register(CORSAIR_CURSE) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(CORSAIR_CURSE) {
            statAdvance(stats.firemaking, FIREMAKING_XP * xpMods.get(player, stats.firemaking))
        }
        for (tock in CorsairNpcs.tocks) {
            onNpcOpLabel(npcTypes, tock, "Talk-to") { talkTock(it) }
        }
        onNpcOpLabel(npcTypes, CorsairNpcs.tock_ferry, "Travel") { sail() }
        onNpcOpLabel(npcTypes, CorsairNpcs.ithoi, "Talk-to") { talkIthoi(it) }
        for (arsen in CorsairNpcs.arsens) {
            onNpcOpLabel(npcTypes, arsen, "Talk-to") { talkArsen(it) }
        }
        for (colin in CorsairNpcs.colins) {
            onNpcOpLabel(npcTypes, colin, "Talk-to") { talkColin(it) }
        }
        onNpcOpLabel(npcTypes, CorsairNpcs.gnocci, "Talk-to") { talkGnocci(it) }
        onNpcOpLabel(npcTypes, CorsairNpcs.tess, "Talk-to") { talkTess(it) }
        // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
        onOpNpcU(CorsairNpcs.tess, CorsairObjs.relic) { talkTess(it.npc) }
        onLocOpLabel(locTypes, CorsairLocs.telescope, "Observe") { telescope() }
        onOpLocU(CorsairLocs.driftwood, CorsairObjs.tinderbox) { lightDriftwood() }
        // The burning driftwood shows only at 49, the cutscene's state: a player left there (the scene cut off
        // without its cancel running) checks it and Ithoi has been seen running out, as the scene ends (50).
        onLocOpLabel(locTypes, CorsairLocs.driftwood_burning, "Check") {
            if (state == DRIFTWOOD_LIT) setState(PROVEN)
            mes("The driftwood is burning.") // Authored (not Wiki): the Transcript has no Check text.
        }
        QuestDigSpots.register { digDoll() }
        fight.start(this, "ithoi")
        // A logout takes him away: who logs in with Tock's order has him in his hut again, for ITHOI_TICKS. After that they
        // ask Tock again.
        onPlayerLogin { if (player.questState(CORSAIR_CURSE) == KILL_ORDER) spawnFighter(player) }
    }

    /**
     * Quick guide steps that share a state, walked as the guide's chain on the crew varbits: at
     * [SAILED] Ithoi (step 3, `corscurs_navigator`), Arsen, Colin, Gnocci (steps 4-6), Tock's
     * relic (7), Tess (8), the doll (9), the telescope (10) and the three debunks (11-13). Colin at
     * [FIRING] (step 17) sets nothing, nor do the repeat Ithoi talks (19, 21). `null`: the pinned
     * step.
     */
    private fun journalStep(player: Player): Int? {
        val thief = player.vars[CorsairVarBits.thief]
        val boy = player.vars[CorsairVarBits.cabinboy]
        val cook = player.vars[CorsairVarBits.cook]
        return when (player.questState(CORSAIR_CURSE)) {
            SAILED -> {
                val relic = CorsairObjs.relic in player.inv || thief >= THIEF_RETURNED
                val done =
                    listOf(
                        player.vars[CorsairVarBits.navigator] == 1,
                        thief >= THIEF_STORY,
                        boy >= STORY,
                        cook >= STORY,
                        relic,
                        thief >= THIEF_RETURNED,
                        cook >= INVESTIGATED,
                        boy >= INVESTIGATED,
                        cook >= DEBUNKED,
                        thief >= THIEF_DEBUNKED,
                    )
                3 + done.takeWhile { it }.size
            }
            FIRING -> 17
            CONFESSED -> 19
            DRIFTWOOD_LIT,
            PROVEN -> 21
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(CORSAIR_CURSE)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(CORSAIR_CURSE, value)
    }

    private fun ProtectedAccess.crew(varbit: VarBitType): Int = player.vars[varbit]

    private fun ProtectedAccess.setCrew(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    /** OSRS `corscurs_navigator` = 1: Ithoi told you his theory (the crew talk only after it). */
    private fun ProtectedAccess.talkedToIthoi(): Boolean =
        state > SAILED || crew(CorsairVarBits.navigator) == 1

    private fun ProtectedAccess.allDebunked(): Boolean =
        crew(CorsairVarBits.thief) >= THIEF_DEBUNKED &&
            crew(CorsairVarBits.cabinboy) >= DEBUNKED &&
            crew(CorsairVarBits.cook) >= DEBUNKED

    /** The last of the three debunks sends you back to Tock (QH 15 -> 20). */
    private fun ProtectedAccess.debunked(varbit: VarBitType, value: Int) {
        setCrew(varbit, value)
        if (state == SAILED && allDebunked()) setState(RULED_OUT)
    }

    private fun ProtectedAccess.wantsRelic(): Boolean =
        crew(CorsairVarBits.thief) == THIEF_STORY && !carries(CorsairObjs.relic)

    private fun ProtectedAccess.atCove(): Boolean = player.coords.z < COVE_MAX_Z

    /** The crew's sections after Ithoi's confession / the proof / his death. */
    private fun ProtectedAccess.lateSection(name: String, gnocchi: Boolean = false): String? =
        when {
            state >= ITHOI_DEAD -> "Talking to $name after killing Ithoi"
            state >= DRIFTWOOD_LIT -> "Talking to $name after proving Ithoi poisoned the crew"
            state >= CONFESSED -> {
                val who = if (gnocchi) "Gnocchi" else name
                "Talking to $who after Ithoi admits he poisoned the crew"
            }
            else -> null
        }

    /* Captain Tock and the ferry */

    /** Tock's ferry (content/travel/ships; free, quest-gated). */
    private suspend fun ProtectedAccess.sail() {
        // The ferry lands on the ship (COVE_LANDING is on the cove ship's deck, level 1).
        val dest = collision.nearestWalkable(if (atCove()) RIMMINGTON_LANDING else COVE_LANDING)
        sailTo(dest, fare = 0, message = "The ship sails...", collision = collision, fade = false) {
            state >= SAILED
        }
    }

    private suspend fun ProtectedAccess.talkTock(npc: Npc) {
        var sailNow = false
        var gaveRelic = false
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Sure, I'll try to help with your curse." to {
                            if (state == 0) setState(AGREED)
                        },
                        "Okay, I'm ready go to Corsair Cove." to { sailNow = true },
                        "Please take me back to Rimmington." to { sailNow = true },
                        "I've ruled out all the Corsairs' theories..." to {
                            if (state == RULED_OUT) setState(TRAITOR)
                        },
                    ),
                boxes =
                    mapOf(
                        RELIC_BOX to {
                            gaveRelic = true
                            false
                        },
                    ),
            )
        val section =
            when {
                state == 0 -> "Talking to Captain Tock"
                !atCove() -> "Talking to Captain Tock again"
                state >= ITHOI_DEAD -> TOCK_DONE
                state >= DRIFTWOOD_LIT -> TOCK_PROVEN
                state >= CONFESSED -> TOCK_CONFESSED
                state == FIRING -> TOCK_EVERYONE
                state >= TRAITOR -> TOCK_TRAITOR_AGAIN
                state == RULED_OUT -> "Talking to Captain Tock (3)"
                state == SAILED && wantsRelic() -> "Talking to Captain Tock (2)"
                state == SAILED && talkedToIthoi() -> TOCK_INVESTIGATION
                else -> "Talking to Captain Tock after Ithoi"
            }
        runQuestSection(npc, dialogue, section, hooks)
        if (gaveRelic) invAddOrDrop(objRepo, CorsairObjs.relic)
        when {
            // The proof (49 if the cutscene was cut short, else 50): kill Ithoi in his hut (52).
            section == TOCK_PROVEN && state in DRIFTWOOD_LIT..PROVEN -> {
                setState(KILL_ORDER)
                spawnFighter(player)
            }
            // A fighter lost (timed out): Tock's order again brings him back.
            section == TOCK_PROVEN && state == KILL_ORDER -> spawnFighter(player)
            section == TOCK_DONE && state == ITHOI_DEAD -> {
                completeQuest(CORSAIR_CURSE) // Rewards come from the reward hook.
                return
            }
        }
        if (sailNow) {
            if (state == AGREED) setState(SAILED)
            sail()
        }
    }

    /* Ithoi */

    private suspend fun ProtectedAccess.talkIthoi(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Maybe because the Captain's thinking of firing you." to {
                            if (state == FIRING) setState(CONFESSED)
                        },
                    ),
            )
        when {
            // authored: fallback line, the Wiki transcript has none
            state < SAILED -> startDialogue(npc) { chatNpc(sad, "Leave me be... I'm cursed.") }
            state == SAILED && !talkedToIthoi() -> {
                // Only hearing his theory counts ("I think I'll leave you to get on with it." doesn't).
                var heard = false
                val first = SimpleQuestHooks(options = mapOf("I hear you've been cursed." to { heard = true }))
                runQuestSection(npc, dialogue, "Talking to Ithoi", first)
                if (heard) setCrew(CorsairVarBits.navigator, 1)
            }
            state <= RULED_OUT -> runQuestSection(npc, dialogue, ITHOI_INVESTIGATION, hooks)
            // Gnocchi's dinner and Arsen's Francois first (QH 25, 30): the confession is at 35.
            state == FIRING -> runQuestSection(npc, dialogue, ITHOI_ALL, hooks)
            state < CONFESSED -> runQuestSection(npc, dialogue, ITHOI_NOT_ALL, hooks)
            state == CONFESSED -> runQuestSection(npc, dialogue, "Talking to Ithoi again", hooks)
            state == DRIFTWOOD_LIT || state == PROVEN ->
                runQuestSection(npc, dialogue, "Talking to Ithoi again (2)", hooks)
            // The cache hides the sick navigator from 52 (his combat form waits in the hut).
            state == KILL_ORDER -> spawnFighter(player).opPlayer2(player, aiInteractions)
            // Authored (not Wiki): his body was the fighter; the standing navigator said nothing.
            state == ITHOI_DEAD -> mes("Ithoi is dead. You should tell Captain Tock.")
        }
    }

    /** The combat Ithoi in his hut (spec `ithoi`; one per player), or the one already there. */
    private fun spawnFighter(player: Player): Npc =
        spawns.spawn(player, FIGHTER, CorsairNpcs.ithoi_combat, ITHOI_HUT, ITHOI_TICKS, onKilled = ::ithoiKilled)

    private fun ithoiKilled(player: Player) {
        if (player.questState(CORSAIR_CURSE) != KILL_ORDER) return
        player.setQuestState(CORSAIR_CURSE, ITHOI_DEAD)
        player.mes("Ithoi is dead. You should tell Captain Tock.")
    }

    /* Arsen */

    private suspend fun ProtectedAccess.talkArsen(npc: Npc) {
        val thief = CorsairVarBits.thief
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has not talked to Captain Tock yet:" to {
                            !carries(CorsairObjs.relic)
                        },
                        "If the player has not talked to Chief Tess:" to {
                            carries(CorsairObjs.relic)
                        },
                    ),
            )
        lateSection("Arsen")?.let {
            runQuestSection(npc, dialogue, it, hooks)
            return
        }
        when {
            !talkedToIthoi() ->
                runQuestSection(npc, dialogue, "Talking to Arsen before talking to Ithoi")
            state >= TRAITOR -> {
                runQuestSection(npc, dialogue, "Talking to Arsen (2)", hooks)
                // After Gnocchi's dinner: Francois's mission, the firing (QH 30 -> 35).
                if (state == DINNER) setState(FIRING)
            }
            crew(thief) == 0 -> {
                runQuestSection(npc, dialogue, "Talking to Arsen", hooks)
                setCrew(thief, THIEF_STORY)
            }
            crew(thief) == THIEF_RETURNED -> {
                runQuestSection(npc, dialogue, "Returning to Arsen", hooks)
                debunked(thief, THIEF_DEBUNKED)
            }
            else -> runQuestSection(npc, dialogue, "Talking to Arsen again", hooks)
        }
    }

    private suspend fun ProtectedAccess.talkTess(npc: Npc) {
        var returned = false
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "You present Tess with Arsen's loot." to {
                            returned = carries(CorsairObjs.relic)
                            false
                        },
                    ),
            )
        val section =
            if (carries(CorsairObjs.relic)) {
                "Talking to Chief Tess after talking to Captain Tock"
            } else {
                "Talking to Chief Tess before talking to Captain Tock"
            }
        runQuestSection(npc, dialogue, section, hooks)
        if (returned) {
            invDel(inv, CorsairObjs.relic)
            setCrew(CorsairVarBits.thief, THIEF_RETURNED)
        }
    }

    /* Colin */

    private suspend fun ProtectedAccess.talkColin(npc: Npc) {
        val boy = CorsairVarBits.cabinboy
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has not completed Big Chompy Bird Hunting:" to { true },
                        "If the player has completed Big Chompy Bird Hunting:" to { false },
                    ),
            )
        lateSection("Colin")?.let {
            runQuestSection(npc, dialogue, it, hooks)
            return
        }
        when {
            !talkedToIthoi() ->
                runQuestSection(npc, dialogue, "Talking to Colin before talking to Ithoi")
            // Once Arsen has told you about the firing, Colin's menu asks about it (Wiki).
            state == FIRING -> runQuestSection(npc, dialogue, "Talking to Colin again (2)", hooks)
            state >= TRAITOR -> runQuestSection(npc, dialogue, "Talking to Colin (2)", hooks)
            crew(boy) == 0 -> {
                runQuestSection(npc, dialogue, "Talking to Colin", hooks)
                setCrew(boy, STORY)
            }
            crew(boy) == INVESTIGATED -> {
                runQuestSection(npc, dialogue, "Returning to Colin", hooks)
                debunked(boy, DEBUNKED)
            }
            else -> runQuestSection(npc, dialogue, "Talking to Colin again", hooks)
        }
    }

    private suspend fun ProtectedAccess.telescope() {
        val boy = CorsairVarBits.cabinboy
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has not completed Big Chompy Bird Hunting:" to { true },
                        "If the player has completed Big Chompy Bird Hunting:" to { false },
                    ),
            )
        when {
            state == SAILED && crew(boy) == STORY -> {
                runQuestSection(null, dialogue, "Using Ithoi's telescope", hooks)
                setCrew(boy, INVESTIGATED)
            }
            state >= TRAITOR -> runQuestSection(null, dialogue, "Observing the telescope again")
            else -> runQuestSection(null, dialogue, "Using Ithoi's telescope again", hooks)
        }
    }

    /* Gnocci */

    private suspend fun ProtectedAccess.talkGnocci(npc: Npc) {
        val cook = CorsairVarBits.cook
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has spoken to Arsen beforehand:" to { state == FIRING },
                    ),
            )
        lateSection("Gnocci", gnocchi = true)?.let {
            runQuestSection(npc, dialogue, it, hooks)
            return
        }
        when {
            !talkedToIthoi() ->
                runQuestSection(npc, dialogue, "Talking to Gnocci before talking to Ithoi")
            // Tock's "traitor" talk: Gnocchi says Ithoi cooked that dinner (QH 25 -> 30).
            state == TRAITOR -> {
                runQuestSection(npc, dialogue, "Talking to Gnocchi", hooks)
                setState(DINNER)
            }
            state > TRAITOR -> runQuestSection(npc, dialogue, "Talking to Gnocchi again", hooks)
            crew(cook) == 0 -> {
                runQuestSection(npc, dialogue, "Talking to Gnocci", hooks)
                setCrew(cook, STORY)
            }
            crew(cook) == INVESTIGATED -> {
                runQuestSection(npc, dialogue, "Returning to Gnocci", hooks)
                debunked(cook, DEBUNKED)
            }
            else -> runQuestSection(npc, dialogue, "Talking to Gnocci again", hooks)
        }
    }

    /** The doll's lump of sand west of Ithoi's hut (via [QuestDigSpots]). */
    private suspend fun ProtectedAccess.digDoll(): Boolean {
        val here = player.coords
        if (here.level != DOLL_SPOT.level || here.chebyshevDistance(DOLL_SPOT) > 1) return false
        if (state != SAILED || crew(CorsairVarBits.cook) != STORY) return false
        var dig = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have 18 Crafting:" to {
                            statBase(stats.crafting) < DOLL_CRAFTING
                        },
                        "If the player has 18 Crafting:" to {
                            statBase(stats.crafting) >= DOLL_CRAFTING
                        },
                    ),
                options =
                    mapOf(
                        "Search for the possessed doll and face the consequences." to {
                            dig = true
                        },
                    ),
            )
        runQuestSection(null, dialogue, "Digging for Her", hooks)
        if (dig) setCrew(CorsairVarBits.cook, INVESTIGATED)
        return true
    }

    /* The driftwood under Ithoi's hut */

    private suspend fun ProtectedAccess.lightDriftwood() {
        if (state != CONFESSED) {
            runQuestSection(null, dialogue, DRIFTWOOD_EARLY)
            return
        }
        // 49 for the cutscene (the cache burns the driftwood at 49), 50 after it (QH).
        setState(DRIFTWOOD_LIT)
        // Ithoi runs down from his hut to put the fire out: proof he isn't sick.
        // Closing the chat mid-scene ends it, but Ithoi has run down already: still proven (50),
        // not stuck at 49 (ESC-3).
        val seen =
            try {
                playDriftwoodScene()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                if (state == DRIFTWOOD_LIT) setState(PROVEN)
                throw e
            }
        // Not seen (refused before it began): light it again.
        if (seen) setState(PROVEN) else setState(CONFESSED)
    }

    private suspend fun ProtectedAccess.playDriftwoodScene(): Boolean =
        cutscenes.play(this, template = null, returnTo = player.coords) {
            val ithoi = spawn(CorsairNpcs.ithoi_running, ITHOI_DOOR)
            camMoveTo(DRIFTWOOD.translate(-4, -4), height = 600)
            camLookAt(DRIFTWOOD, height = 150)
            fadeIn()
            conversation { runQuestSection(null, dialogue, DRIFTWOOD_LATE, speakers = mapOf("Ithoi the Navigator" to CorsairNpcs.ithoi)) }
            ithoi.walkTo(DRIFTWOOD.translate(0, -1))
            delay(4)
            ithoi.walkTo(ITHOI_DOOR)
            delay(3)
            fadeOut()
            delay(1)
        }

    companion object {
        /* Real OSRS values (RuneLite Quest Helper; the cache multis agree: the crossroads Tock to
         * 5, the ferry's Travel from 15, the driftwood burning at 49, the sick Ithoi to 51). 5
         * (mid-talk at the crossroads) and 40 (QH's second Ithoi key) are never written. */
        const val AGREED = 10
        /** The investigation: Ithoi first, then the three crew "curses". */
        const val SAILED = 15
        /** Every theory ruled out: back to Tock. */
        const val RULED_OUT = 20
        /** Tock's "traitor": the dinner, Gnocchi. */
        const val TRAITOR = 25
        /** Gnocchi says Ithoi cooked: Arsen. */
        const val DINNER = 30
        /** Arsen's Francois (the firing): Ithoi. */
        const val FIRING = 35
        /** Ithoi confessed: the driftwood under his hut. */
        const val CONFESSED = 45
        /** The driftwood cutscene. */
        const val DRIFTWOOD_LIT = 49
        /** Ithoi seen running: Tock. */
        const val PROVEN = 50
        /** Tock's order: kill Ithoi in his hut. */
        const val KILL_ORDER = 52
        const val ITHOI_DEAD = 55
        const val COMPLETE = 60

        /* Crew varbits (Colin, Gnocci): 1 story, 2 investigated, 3 debunked (QH). */
        private const val STORY = 1
        private const val INVESTIGATED = 2
        private const val DEBUNKED = 3

        /* corscurs_thief (QH): >= 2 talked to, 4 the relic back to Tess, >= 6 debunked. */
        private const val THIEF_STORY = 2
        private const val THIEF_RETURNED = 4
        private const val THIEF_DEBUNKED = 6

        private const val FIGHTER = "ithoi"
        private const val ITHOI_TICKS = 1000
        private const val DOLL_CRAFTING = 18
        private const val FIREMAKING_XP = 1200.0
        private const val COVE_MAX_Z = 3000

        private val RIMMINGTON_LANDING = CoordGrid(2909, 3226, 0)
        private val COVE_LANDING = CoordGrid(2576, 2836, 1)
        private val DOLL_SPOT = CoordGrid(2504, 2839, 0)
        private val DRIFTWOOD = CoordGrid(2530, 2837, 0)
        private val ITHOI_DOOR = CoordGrid(2531, 2833, 0)
        /** Ithoi's hut (his navigator spawn; QH's killIthoi 2529,2840,1). */
        private val ITHOI_HUT = CoordGrid(2529, 2839, 1)

        private const val TOCK_PROVEN =
            "Talking to Captain Tock after proving Ithoi poisoned the crew"
        private const val TOCK_DONE = "Talking to Captain Tock after killing Ithoi"
        private const val RELIC_BOX =
            "Captain Tock gives you the loot that Arsen stole from the ogre chief."
        private const val ITHOI_ALL = "Talking to Ithoi after talking to everyone else"
        private const val ITHOI_NOT_ALL = "Talking to Ithoi before talking to everyone else"
        private const val TOCK_CONFESSED =
            "Talking to Captain Tock after Ithoi admits he poisoned the crew"
        private const val TOCK_EVERYONE = "Talking to Captain Tock after talking to everyone else"
        private const val TOCK_TRAITOR_AGAIN = "Talking to Captain Tock again (2)"
        private const val TOCK_INVESTIGATION =
            "Talking to Captain Tock during the investigation of the \"curses\""
        private const val ITHOI_INVESTIGATION =
            "Talking to Ithoi during the investigation of the \"curses\""
        private const val DRIFTWOOD_EARLY =
            "Attempting to light the the driftwood before discovering Ithoi's lie"
        private const val DRIFTWOOD_LATE =
            "Attempting to light the the driftwood after discovering Ithoi's lie"

        val CORSAIR_CURSE =
            QuestDef(
                name = "The Corsair Curse",
                listRow = "quest_corsaircurse",
                varbit = { CorsairVarBits.progress },
                complete = COMPLETE,
                questPoints = 2,
                rewards = listOf("1,200 Firemaking XP", "Access to Corsair Cove's bank"),
                scrollObj = { CorsairObjs.relic },
            )
    }
}

// Every cache ref The Corsair Curse uses (re-check after the rev 243 cutover).

internal object CorsairNpcs : NpcReferences() {
    /* Children of the corsair_captain_* / corsair_ferry_* multinpcs. */
    val tock_ferry = find("corsair_captain_2ops")
    val tocks = listOf(find("corsair_captain_1op"), tock_ferry)

    /* Children of the corscurs_*_sick / _postquest multinpcs. */
    val ithoi = find("corscurs_navigator")
    val ithoi_combat = find("corscurs_navigator_combat")
    val ithoi_running = find("corscurs_navigator_running")
    val arsens = listOf(find("corscurs_thief"))
    val colins = listOf(find("corscurs_cabinboy"), find("corscurs_cabinboy_2ops"))
    val gnocci = find("corscurs_cook")
    val tess = find("ogress_tess")
}

internal object CorsairLocs : LocReferences() {
    val telescope = find("corscurs_telescope")
    val driftwood = find("corscurs_driftwood_dry")
    /** corscurs_driftwood_multi's child at progress 49 only (cache op1 Check). */
    val driftwood_burning = find("corscurs_driftwood_burning")
}

internal object CorsairObjs : ObjReferences() {
    val relic = find("corscurs_relic")
    val tinderbox = find("tinderbox")
}

internal object CorsairVarBits : VarBitReferences() {
    val progress = find("corscurs_progress")
    val cabinboy = find("corscurs_cabinboy")
    val cook = find("corscurs_cook")
    val thief = find("corscurs_thief")
    val navigator = find("corscurs_navigator")
}
