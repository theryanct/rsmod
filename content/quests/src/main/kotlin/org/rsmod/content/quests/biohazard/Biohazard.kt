package org.rsmod.content.quests.biohazard

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onApLocU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestStateMigrations
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.sameSideOfWall
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.plaguecity.PlagueCity.Companion.PLAGUE_CITY
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Biohazard (OSRS Wiki). Cache quest varp `biohazard`, end state 16 (needs Plague City):
 * - 1 Elena asks for her distillator; 2 Jerico's cupboard has bird feed (his pigeon cage lies
 *   behind the house) and Omart wants a distraction (talking to him sets no state, only the
 *   `bio_progress` Omart bit); 3 bird feed thrown at the watchtower fence (2559,3301); 4 the
 *   pigeons released; 5 Omart's rope ladder over the wall (gas mask worn; Kilron's brings you
 *   back); 6 a rotten apple in the Mourner HQ stew; 7 Nurse Sarah's cupboard: a medical gown; worn,
 *   the HQ's front door opens; 8 the sickest mourner upstairs (killed) drops the gate key; the crate
 *   holds the distillator.
 * - 9 Elena tests it and hands over a plague sample, ethenea, liquid honey and sulphuric broline;
 *   10 the Chemist (Rimmington) gives touch paper; his errand boys smuggle the vials (Da Vinci the
 *   ethenea, Chancy the honey, Hops the broline: who got which is in `bio_progress`); the guard at
 *   south-east Varrock takes any vials still carried; 11 the boys hand them back at the Dancing
 *   Donkey; 12 Guidor (priest gown top and bottom worn) finds nothing; 14 Elena; 16 King Lathas:
 *   3 QP, 1,250 Thieving xp.
 * - Server varp `bio_progress` (65792): bits 0-1 Da Vinci's vial, 2-3 Chancy's, 4-5 Hops's
 *   (1 ethenea, 2 honey, 3 broline); 6 the Chemist met; 7 Omart met.
 *
 * Simplified: no cutscenes, the watchtower check is a radius, and the vials can't break.
 */
class Biohazard
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Biohazard::class.java, "biohazard") }
    private val chemistDialogue by lazy { QuestDialogue.load(Biohazard::class.java, "chemist") }

    override fun ScriptContext.startup() {
        JournalStages.register(BIOHAZARD) { journalStep(it) }
        // Old saves (our own numbers before the real OSRS values): translated once at login.
        QuestStateMigrations.register(BIOHAZARD, bit = 0, OLD_TO_REAL)
        // Then our 3 ('Omart met') -> the real 2; the real 3 is the feed thrown (2026-11-30).
        QuestStateMigrations.register(BIOHAZARD, bit = 1, OMART_TO_REAL) { player, _ ->
            // Our 3 meant "Omart met": keep that, so the journal doesn't send him back to Omart.
            val flags = player.vars[BioVarps.progress]
            VarPlayerIntMapSetter.set(player, BioVarps.progress, flags or (1 shl OMART_MET))
        }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(BIOHAZARD) {
            statAdvance(stats.thieving, 1250.0 * xpMods.get(player, stats.thieving))
        }
        with(QuestTalk) {
            register(npcTypes, BioNpcs.elena, BIOHAZARD, wants = { wantsElena() }) { talkElena(it) }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            onOpNpcU(BioNpcs.elena, BioObjs.distillator) { questTalk(it.npc, BioNpcs.elena) }
            register(npcTypes, BioNpcs.jerico, BIOHAZARD, wants = { state in STARTED until COMPLETE }) {
                talkJerico(it)
            }
            default(npcTypes, BioNpcs.jerico) { talkJericoStandard(it) }
            default(npcTypes, BioNpcs.kilron) { talkKilronStandard(it) }
            default(npcTypes, BioNpcs.omart) { talkOmartStandard(it) }
            // After the quest too: his Wiki "after returning the distillator" line (he said nothing).
            register(npcTypes, BioNpcs.omart, BIOHAZARD, wants = { state >= STARTED }) {
                talkOmart(it)
            }
            register(npcTypes, BioNpcs.kilron, BIOHAZARD, wants = { state >= OVER_WALL }) {
                runQuestSection(it, dialogue, "Talking to Kilron", ladderHooks())
                telejump(EAST_OF_WALL)
            }
            register(npcTypes, BioNpcs.nurse, BIOHAZARD, wants = { state in OVER_WALL until COMPLETE }) {
                runQuestSection(it, dialogue, "Talking to Nurse Sarah")
            }
            // Outside the quest's window these npcs said nothing (silent_progress_npcs.py): each now
            // falls back to its plain Wiki line (Nurse Sarah's chat has no quest content).
            default(npcTypes, BioNpcs.nurse) { runQuestSection(it, dialogue, "Talking to Nurse Sarah") }
            for (mourner in BioNpcs.outside_mourners) {
                register(npcTypes, mourner, BIOHAZARD, wants = { state in OVER_WALL until COMPLETE }) {
                    talkOutsideMourner(it)
                }
                default(npcTypes, mourner) {
                    runQuestSection(it, dialogue, "Talking to Mourner outside Mourner Headquarters")
                }
            }
            register(npcTypes, BioNpcs.inside_mourner, BIOHAZARD, wants = { state in GOWN until COMPLETE }) {
                talkInsideMourner(it)
            }
            default(npcTypes, BioNpcs.inside_mourner) { talkInsideMourner(it) }
            register(npcTypes, BioNpcs.sick_mourner, BIOHAZARD, wants = { state == GOWN }) {
                runQuestSection(it, dialogue, "Talking to sickest Mourner upstairs")
                it.opPlayer2(player, aiInteractions)
            }
            // Wiki: his line once the key has dropped (he no longer fights).
            default(npcTypes, BioNpcs.sick_mourner) {
                runQuestSection(it, dialogue, "Talking to sickest Mourner again while holding the key")
            }
            register(npcTypes, BioNpcs.chemist, BIOHAZARD, wants = { state in SAMPLES until COMPLETE }) { talkChemist(it) }
            // Wiki: Asyff hands over an old priest gown (top and bottom) for free during the quest.
            register(npcTypes, BioNpcs.asyff, BIOHAZARD, wants = { state in SAMPLES until COMPLETE && !hasPriestGown() }) {
                talkAsyff(it)
            }
            default(npcTypes, BioNpcs.chemist) { talkChemistStandard(it) }
            // Chancy and Da Vinci are one type in both towns (their rev 243 Varrock ids, gambler2 /
            // artist2, render invisible: an empty placeholder model), so where they stand decides.
            val boyTypes = BioNpcs.errand_boys.flatMap { (name, t) -> listOf(name to t.first, name to t.second) }
            for ((name, type) in boyTypes.distinctBy { it.second.id }) {
                register(npcTypes, type, BIOHAZARD, wants = { state in SAMPLES until GUIDOR }) {
                    talkErrandBoy(it, name, varrock = inVarrock(it))
                }
                // Their Wiki "before talking to the Chemist" line is their everyday chat.
                default(npcTypes, type) {
                    val town = if (inVarrock(it)) "Varrock" else "Rimmington"
                    runQuestSection(it, dialogue, "Talking to $name in $town before talking to the Chemist")
                }
            }
            register(npcTypes, BioNpcs.julie, BIOHAZARD, wants = { state >= SAMPLES }) {
                val section =
                    when {
                        state >= COMPLETE -> "Talking to Julie after finishing the quest"
                        state >= GUIDOR -> "Talking to Julie after talking to Guido"
                        else -> "Talking to Julie after talking to the Chemist"
                    }
                runQuestSection(it, dialogue, section)
            }
            default(npcTypes, BioNpcs.julie) {
                runQuestSection(it, dialogue, "Talking to Julie before talking to the Chemist")
            }
            // Elena isn't wanted once the quest is done (wantsElena): her Wiki post-quest chat.
            default(npcTypes, BioNpcs.elena) {
                if (state >= COMPLETE) runQuestSection(it, dialogue, "Talking to Elena after finishing the quest")
            }
            register(npcTypes, BioNpcs.guidor, BIOHAZARD, wants = { state >= SAMPLES }) { talkGuidor(it) }
            onOpNpcU(BioNpcs.guidor, BioObjs.ethenea) { questTalk(it.npc, BioNpcs.guidor) }
            onOpNpcU(BioNpcs.guidor, BioObjs.honey) { questTalk(it.npc, BioNpcs.guidor) }
            onOpNpcU(BioNpcs.guidor, BioObjs.sample) { questTalk(it.npc, BioNpcs.guidor) }
            onOpNpcU(BioNpcs.guidor, BioObjs.broline) { questTalk(it.npc, BioNpcs.guidor) }
            onOpNpcU(BioNpcs.guidor, BioObjs.touch_paper) { questTalk(it.npc, BioNpcs.guidor) }
            register(npcTypes, BioNpcs.lathas, BIOHAZARD, wants = { state == ELENA_TOLD }) { talkLathas(it) }
        }
        onLocOpLabel(locTypes, BioLocs.jerico_cupboard, "Open") { searchJericoCupboard() }
        onLocOpLabel(locTypes, BioLocs.jerico_cupboard_open, "Search") { searchJericoCupboard() }
        onHeldOpLabel(objTypes, BioObjs.birdfeed, "Throw") { throwFeed() }
        // The Quick guide's way: bird feed used on the watchtower fence.
        // The fence can't be walked up to (spiked); OSRS throws it from the corner tile in range.
        for (tower in BioLocs.watchtower) {
            onApLocU(tower, BioObjs.birdfeed) { if (isWithinApRange(it.loc, WATCHTOWER_RANGE)) throwFeed() }
        }
        onHeldOpLabel(objTypes, BioObjs.pigeons, "Open") { releasePigeons() }
        onOpLocU(BioLocs.cauldron, BioObjs.rotten_apple) { poisonStew() }
        onLocOpLabel(locTypes, BioLocs.nurse_cupboard, "Open") { searchNurseCupboard() }
        onLocOpLabel(locTypes, BioLocs.nurse_cupboard_open, "Search") { searchNurseCupboard() }
        for (door in BioLocs.hq_doors) onLocOpLabel(locTypes, door, "Open") { hqDoor(it) }
        for (gate in BioLocs.hq_gates) onLocOpLabel(locTypes, gate, "Open") { hqGate(it) }
        onLocOpLabel(locTypes, BioLocs.crate, "Search") { searchCrate() }
        for (gate in BioLocs.varrock_gates) onLocOpLabel(locTypes, gate, "Open") { varrockGate(it) }
        onLocOpLabel(locTypes, BioLocs.guidor_door, "Open") { guidorDoor(it) }
        onEvent<NpcKilledEvent> { mournerKilled(this) }
    }

    /**
     * Quick guide steps that share a state: Jerico's bird feed and the pigeons (steps 4-5), the
     * watchtower and the thrown feed (7, 9), the gas mask worn (11), the rotten apple (15), the
     * medical gown (19), the gate key (21) and, at [SAMPLES], the Chemist met then Chancy, Da Vinci
     * and Hops holding their vials (26, 28-30, the guide's order as a chain; Varrock's steps are
     * not told apart). Rooms, fences and travel set nothing (the step before stays). `null`: the
     * pinned step.
     */
    private fun journalStep(player: Player): Int? {
        val has = { obj: ObjType -> obj in player.inv }
        val flags = player.vars[BioVarps.progress]
        fun holds(name: String): Boolean = ((flags shr BOY_SHIFTS.getValue(name)) and VIAL_MASK) != 0
        return when (player.questState(BIOHAZARD)) {
            STARTED -> 2
            JERICO ->
                when {
                    player.coords.chebyshevDistance(WATCHTOWER) <= WATCHTOWER_RANGE &&
                        has(BioObjs.birdfeed) -> 7
                    (flags and (1 shl OMART_MET)) != 0 -> 6
                    has(BioObjs.birdfeed) && has(BioObjs.pigeons) -> 5
                    has(BioObjs.birdfeed) -> 4
                    else -> 3
                }
            FEED_THROWN -> 9
            DISTRACTED -> if (BioObjs.gasmask in player.worn) 11 else 10
            OVER_WALL -> if (has(BioObjs.rotten_apple)) 15 else 12
            STEW ->
                when {
                    has(BioObjs.key) -> 21
                    BioObjs.gown in player.worn -> 20
                    has(BioObjs.gown) -> 19
                    else -> 16
                }
            SAMPLES -> 24
            VIALS -> {
                if (BioObjs.vials.any { has(it) }) return 35
                val done =
                    listOf(
                        (flags and (1 shl CHEMIST_MET)) != 0,
                        holds("Chancy"),
                        holds("Da Vinci"),
                        holds("Hops"),
                    )
                when (done.takeWhile { it }.size) {
                    0 -> 24
                    1 -> 26
                    2 -> 28
                    3 -> 29
                    else -> 30
                }
            }
            GUIDOR -> 37
            ELENA_TOLD -> 38
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(BIOHAZARD)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(BIOHAZARD, value)
    }

    private fun ProtectedAccess.give(obj: ObjType) {
        if (!carries(obj)) invAddOrDrop(objRepo, obj)
    }

    private fun ProtectedAccess.wearing(obj: ObjType): Boolean = invTotal(worn, obj) > 0

    /** Rimmington is x ~2930; the Dancing Donkey in Varrock x ~3270. */
    private fun inVarrock(npc: Npc): Boolean = npc.coords.x > 3100

    private fun ProtectedAccess.hasPriestGown(): Boolean =
        listOf(BioObjs.priest_top, BioObjs.priest_bottom).all { carries(it) || wearing(it) }

    private suspend fun ProtectedAccess.talkAsyff(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "You are given a Priest Gown." to {
                            for (part in listOf(BioObjs.priest_top, BioObjs.priest_bottom)) {
                                if (!carries(part) && !wearing(part)) invAddOrDrop(objRepo, part)
                            }
                            false
                        }
                    )
            )
        runQuestSection(npc, dialogue, "Talking to Asyff", hooks)
    }

    private fun ProtectedAccess.spaceHooks(extra: Map<String, () -> Boolean> = emptyMap()) =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has no inventory space:" to { inv.freeSpace() == 0 },
                    "If the player is not wearing a gas mask:" to { !wearing(BioObjs.gasmask) },
                ) + extra
        )

    /* Elena, Jerico, Omart and the wall */

    private fun ProtectedAccess.wantsElena(): Boolean =
        (state == 0 && player.isQuestComplete(PLAGUE_CITY)) || state in STARTED until COMPLETE

    private suspend fun ProtectedAccess.talkElena(npc: Npc) {
        when {
            state == 0 -> {
                val hooks = SimpleQuestHooks(options = mapOf("Yes." to { if (state == 0) setState(STARTED) }))
                runQuestSection(npc, dialogue, "Talking to Elena", hooks)
            }
            state < DISTILLATOR || (state == DISTILLATOR && !carries(BioObjs.distillator)) ->
                runQuestSection(npc, dialogue, "Talking to Elena without the distillator")
            state == DISTILLATOR -> {
                val hooks =
                    SimpleQuestHooks(
                        boxes =
                            mapOf(
                                "Elena gives you a plague sample along with three vials." to {
                                    invDel(inv, BioObjs.distillator)
                                    for (obj in BioObjs.samples) give(obj)
                                    // With the swap, so a chat closed after it can't strand the player.
                                    setState(SAMPLES)
                                    false
                                }
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to Elena with the distillator", hooks)
            }
            state in SAMPLES until GUIDOR -> {
                val missing = BioObjs.samples.any { !carries(it) }
                val hooks =
                    spaceHooks(
                        mapOf(
                            "If the player has all the items:" to { !missing },
                            "If the player is missing items:" to { missing },
                        )
                    )
                runQuestSection(npc, dialogue, "Talking to Elena again before visiting the chemist", hooks)
                if (state == SAMPLES) for (obj in BioObjs.samples) give(obj)
            }
            state == GUIDOR -> {
                commitOnClose({ setState(ELENA_TOLD) }) {
                    runQuestSection(npc, dialogue, "Talking to Elena after talking to Guidor")
                }
            }
            state == ELENA_TOLD -> runQuestSection(npc, dialogue, "Talking to Elena again before talking to the King")
        }
    }

    private suspend fun ProtectedAccess.talkJericoStandard(npc: Npc) {
        // Authored lines (Wiki Transcript:Jerico, standard dialogue: not on this quest's page).
        startDialogue(npc) {
            chatPlayer(neutral, "Hello.")
            chatNpc(neutral, "How's it going?")
            chatPlayer(happy, "Good thanks. Just passing by.")
        }
    }

    /**
     * Kilron before the ladder step: the Wiki's "Standard dialogue, Before Plague City" (the transcript
     * has no tier for Plague City done, Song of the Elves not: it is the same npc, so the same words).
     */
    private suspend fun ProtectedAccess.talkKilronStandard(npc: Npc) {
        // Authored lines (Wiki Transcript:Kilron, standard dialogue: not on this quest's page).
        startDialogue(npc) {
            chatPlayer(neutral, "Hello there.")
            chatNpc(neutral, "Hello.")
            chatPlayer(neutral, "How are you?")
            chatNpc(neutral, "Busy.")
        }
    }

    /** Omart before the quest: the Wiki's "Standard dialogue" (same note as Kilron's). */
    private suspend fun ProtectedAccess.talkOmartStandard(npc: Npc) {
        // Authored lines (Wiki Transcript:Omart, standard dialogue: not on this quest's page).
        startDialogue(npc) {
            chatPlayer(neutral, "Hello there.")
            chatNpc(neutral, "Hello.")
            chatPlayer(neutral, "How are you?")
            chatNpc(neutral, "Fine thanks.")
        }
    }

    private suspend fun ProtectedAccess.talkJerico(npc: Npc) {
        when {
            state == STARTED -> {
                commitOnClose({ setState(JERICO) }) { runQuestSection(npc, dialogue, "Talking to Jerico") }
            }
            state == JERICO && !hasFlag(OMART_MET) -> runQuestSection(npc, dialogue, "Talking to Jerico again")
            state == JERICO || state == FEED_THROWN ->
                runQuestSection(npc, dialogue, "Talking to Jerico after talking to Omart")
            state == DISTRACTED -> runQuestSection(npc, dialogue, "Talking to Jerico after freeing the birds")
            else -> runQuestSection(npc, dialogue, "Talking to Jerico after entering West Ardougne")
        }
    }

    private suspend fun ProtectedAccess.searchJericoCupboard() {
        if (state < JERICO) {
            mes("You search the cupboard but find nothing of interest.")
            return
        }
        val hooks = spaceHooks(mapOf("If the player already has bird feed:" to { carries(BioObjs.birdfeed) }))
        commitOnClose({ if (inv.freeSpace() > 0) give(BioObjs.birdfeed) }) {
            runQuestSection(null, dialogue, "Searching the cupboard", hooks)
        }
    }

    private fun ladderHooks() =
        SimpleQuestHooks(conditions = mapOf("If the player is not wearing a gas mask:" to { false }))

    private suspend fun ProtectedAccess.talkOmart(npc: Npc) {
        when {
            state == JERICO && !hasFlag(OMART_MET) -> {
                commitOnClose({ setFlag(OMART_MET) }) { // OSRS keeps `biohazard` at 2 here.
                    runQuestSection(npc, dialogue, "Talking to Omart", spaceHooks())
                }
            }
            state == JERICO || state == FEED_THROWN -> runQuestSection(npc, dialogue, "Talking to Omart again")
            state == DISTRACTED -> {
                if (!wearing(BioObjs.gasmask)) {
                    runQuestSection(npc, dialogue, "Talking to Omart after freeing the birds", spaceHooks())
                    return
                }
                commitOnClose({
                    setState(OVER_WALL)
                    telejump(WEST_OF_WALL)
                }) {
                    runQuestSection(npc, dialogue, "Talking to Omart after freeing the birds", spaceHooks())
                }
            }
            state in OVER_WALL until SAMPLES -> {
                runQuestSection(npc, dialogue, "Talking to Omart after entering West Ardougne", spaceHooks())
                if (wearing(BioObjs.gasmask)) telejump(WEST_OF_WALL)
            }
            else -> runQuestSection(npc, dialogue, "Talking to Omart after returning the distillator")
        }
    }

    private suspend fun ProtectedAccess.throwFeed() {
        val near = player.coords.chebyshevDistance(WATCHTOWER) <= WATCHTOWER_RANGE
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is not near the watchtower fence:" to { !near },
                        "If the player is near the fence:" to { near },
                    )
            )
        runQuestSection(null, dialogue, "Throwing bird feed", hooks)
        if (near) {
            invDel(inv, BioObjs.birdfeed)
            if (state == JERICO) setState(FEED_THROWN)
        }
    }

    private suspend fun ProtectedAccess.releasePigeons() {
        val ready = state == FEED_THROWN && player.coords.chebyshevDistance(WATCHTOWER) <= WATCHTOWER_RANGE
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is in the wrong place or has not thrown the bird feed:" to { !ready },
                        "If the player has thrown the bird feed and is near the watchtower fence:" to { ready },
                    )
            )
        runQuestSection(null, dialogue, "Opening pigeon cage", hooks)
        if (!ready) return
        invDel(inv, BioObjs.pigeons)
        invAdd(inv, BioObjs.pigeon_cage_empty)
        setState(DISTRACTED)
    }

    /* The Mourner HQ */

    private suspend fun ProtectedAccess.poisonStew() {
        if (state != OVER_WALL) {
            mes("Nothing interesting happens.") // wrong state: the default use-on reply
            return
        }
        invDel(inv, BioObjs.rotten_apple)
        // The apple is already in the stew: a closed chat still poisons it.
        commitOnClose({ setState(STEW) }) { runQuestSection(null, dialogue, "Using rotten apple on cauldron") }
    }

    private suspend fun ProtectedAccess.searchNurseCupboard() {
        val hooks =
            spaceHooks(
                mapOf(
                    "If the player has not yet poisoned the stew or already has a medical gown:" to {
                        state < STEW || carries(BioObjs.gown) || wearing(BioObjs.gown)
                    }
                )
            )
        runQuestSection(null, dialogue, "Searching cupboard by Nurse Sarah", hooks)
        if (state >= STEW && !carries(BioObjs.gown) && !wearing(BioObjs.gown) && inv.freeSpace() > 0) {
            give(BioObjs.gown)
        }
    }

    private suspend fun ProtectedAccess.talkOutsideMourner(npc: Npc) {
        when {
            state < STEW -> runQuestSection(npc, dialogue, "Talking to Mourner outside Mourner Headquarters")
            !wearing(BioObjs.gown) ->
                runQuestSection(npc, dialogue, "Talking to Mourner outside Mourner Headquarters after poisoning the stew")
            else -> {
                runQuestSection(npc, dialogue, "Talking to Mourner outside Mourner Headquarters while wearing gown")
                if (state == STEW) setState(GOWN)
            }
        }
    }

    private suspend fun ProtectedAccess.hqDoor(door: BoundLocInfo) {
        val inside = player.coords.z in HQ_INSIDE_Z
        when {
            inside -> {
                runQuestSection(null, dialogue, "Opening back door of the Mourner Headquarters from the inside")
                passThroughWall(door)
            }
            state >= GOWN && wearing(BioObjs.gown) -> passThroughWall(door)
            else -> runQuestSection(null, dialogue, "Opening back door of the Mourner Headquarters")
        }
    }

    private suspend fun ProtectedAccess.hqGate(gate: BoundLocInfo) {
        val inside = player.coords.x > gate.coords.x
        if (inside || carries(BioObjs.key)) {
            if (!inside) {
                runQuestSection(
                    null,
                    dialogue,
                    "Opening the gate (when entering)",
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has the key:" to { true },
                                "If the player does not have the key:" to { false },
                            )
                    ),
                )
            }
            passThroughWall(gate)
            return
        }
        runQuestSection(
            null,
            dialogue,
            "Opening the gate (when entering)",
            SimpleQuestHooks(conditions = mapOf("If the player does not have the key:" to { true })),
        )
    }

    private fun mournerKilled(event: NpcKilledEvent) {
        // Kills arrive on the spawned multinpc base (mournerstew2), not its _vis child.
        val ids = setOf(event.npc.type.id, event.npc.visType.id)
        if (BioNpcs.sick_mourner.id !in ids && BioNpcs.sick_mourner_base.id !in ids) return
        val player = event.hero
        if (player.questState(BIOHAZARD) != GOWN) return
        player.invAddOrDrop(objRepo, BioObjs.key)
        player.mes("The mourner drops a key.")
    }

    private suspend fun ProtectedAccess.searchCrate() {
        val hooks =
            spaceHooks(mapOf("If the player already has the distillator:" to { carries(BioObjs.distillator) }))
        runQuestSection(null, dialogue, "Searching the distillator crate", hooks)
        if (state >= GOWN && state < SAMPLES && !carries(BioObjs.distillator) && inv.freeSpace() > 0) {
            give(BioObjs.distillator)
            if (state == GOWN) setState(DISTILLATOR)
        }
    }

    /** Inside the HQ: the Wiki's line changes once the distillator is found. */
    private suspend fun ProtectedAccess.talkInsideMourner(npc: Npc) {
        val section =
            if (state >= DISTILLATOR) "Talking to Mourner inside Mourner Headquarters after getting distillator"
            else "Talking to Mourner inside Mourner Headquarters"
        runQuestSection(npc, dialogue, section)
    }

    /* The Chemist, his errand boys and Varrock */

    /**
     * The Chemist outside Biohazard: his Wiki standard dialogue (Transcript:Chemist, in
     * chemist.dialogue). He said nothing before the samples stage. The impling-jar branch (a
     * sieve, Puro-Puro) isn't built, so it is hidden.
     */
    private suspend fun ProtectedAccess.talkChemistStandard(npc: Npc) {
        val hooks = SimpleQuestHooks(visibility = mapOf("No, I'm more interested in impling jars." to { false }))
        runQuestSection(npc, chemistDialogue, "Standard dialogue", hooks)
    }

    /** OSRS moves `biohazard` 10 -> 12 when the Chemist hands over the touch paper. */
    private fun ProtectedAccess.chemistMet() {
        setFlag(CHEMIST_MET)
        if (state == SAMPLES) setState(VIALS)
    }

    private suspend fun ProtectedAccess.talkChemist(npc: Npc) {
        if (!carries(BioObjs.touch_paper) && state == SAMPLES && !hasFlag(CHEMIST_MET)) {
            var gave = false
            val hooks =
                SimpleQuestHooks(
                    boxes = mapOf("The chemist gives you some touch paper." to { give(BioObjs.touch_paper); gave = true; false })
                )
            // Met with the touch paper (a closed chat kept the paper; the errand boys then refused).
            commitOnClose({ if (gave) chemistMet() }) { runQuestSection(npc, dialogue, "Talking to Chemist", hooks) }
            chemistMet()
            return
        }
        val hooks =
            spaceHooks(
                mapOf(
                    "If the player still has the touch paper:" to { carries(BioObjs.touch_paper) },
                    "If the player does not have the touch paper:" to { !carries(BioObjs.touch_paper) },
                )
            )
        runQuestSection(npc, dialogue, "Talking to the Chemist again", hooks)
        give(BioObjs.touch_paper)
    }

    private fun ProtectedAccess.flags(): Int = player.vars[BioVarps.progress]

    private fun ProtectedAccess.hasFlag(bit: Int): Boolean = (flags() and (1 shl bit)) != 0

    private fun ProtectedAccess.setFlag(bit: Int) {
        VarPlayerIntMapSetter.set(player, BioVarps.progress, flags() or (1 shl bit))
    }

    private fun ProtectedAccess.heldBy(name: String): Int {
        val shift = BOY_SHIFTS.getValue(name)
        return (flags() shr shift) and VIAL_MASK
    }

    private fun ProtectedAccess.setHeldBy(name: String, vial: Int) {
        val shift = BOY_SHIFTS.getValue(name)
        val cleared = flags() and (VIAL_MASK shl shift).inv()
        VarPlayerIntMapSetter.set(player, BioVarps.progress, cleared or (vial shl shift))
    }

    private suspend fun ProtectedAccess.talkErrandBoy(npc: Npc, name: String, varrock: Boolean) {
        val held = heldBy(name)
        if (!varrock) {
            if (!hasFlag(CHEMIST_MET)) {
                runQuestSection(npc, dialogue, "Talking to $name in Rimmington before talking to the Chemist")
                return
            }
            if (held != 0) {
                runQuestSection(npc, dialogue, "Talking to $name in Rimmington after giving him a vial")
                return
            }
            // The vial and who holds it change in one box, so a closed chat can't lose the vial.
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If the player does not have ethenea:" to { !carries(BioObjs.ethenea) },
                            "If the player does not have liquid honey:" to { !carries(BioObjs.honey) },
                            "If the player does not have sulphuric broline:" to { !carries(BioObjs.broline) },
                        ),
                    boxes =
                        mapOf(
                            "You give him the vial of ethenea." to {
                                invDel(inv, BioObjs.ethenea)
                                setHeldBy(name, ETHENEA)
                                false
                            },
                            "You give him the vial of liquid honey." to {
                                invDel(inv, BioObjs.honey)
                                setHeldBy(name, HONEY)
                                false
                            },
                            "You give him the vial of sulphuric broline." to {
                                invDel(inv, BioObjs.broline)
                                setHeldBy(name, BROLINE)
                                false
                            },
                        ),
                )
            runQuestSection(npc, dialogue, "Talking to $name in Rimmington after talking to the Chemist", hooks)
            return
        }
        when {
            !hasFlag(CHEMIST_MET) || held == 0 ->
                runQuestSection(npc, dialogue, "Talking to $name in Varrock before talking to the Chemist")
            held != BOY_VIALS.getValue(name) -> {
                commitOnClose({ setHeldBy(name, 0) }) {
                    runQuestSection(npc, dialogue, "Talking to $name in Varrock after giving him the wrong vial")
                }
            }
            else -> {
                val section =
                    when (name) {
                        "Chancy" -> "Talking to Chancy in Varrock after giving him honey"
                        "Da Vinci" -> "Talking to Da Vinci in Varrock after giving him ethenea"
                        else -> "Talking to Hops in Varrock after giving him broline"
                    }
                commitOnClose({
                    give(VIAL_OBJS.getValue(held)())
                    setHeldBy(name, 0)
                    if (BOY_SHIFTS.keys.all { heldBy(it) == 0 } && BioObjs.vials.all { carries(it) }) {
                        if (state == SAMPLES) setState(VIALS)
                    }
                }) {
                    runQuestSection(npc, dialogue, section)
                }
            }
        }
    }

    private suspend fun ProtectedAccess.varrockGate(gate: BoundLocInfo) {
        val entering = player.coords.x < gate.coords.x
        if (!entering) {
            if (BioObjs.vials.any { carries(it) }) {
                runQuestSection(null, dialogue, "Exiting south-east Varrock while holding the vials")
            }
            passThroughWall(gate)
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has ethenea:" to { carries(BioObjs.ethenea) },
                        "If the player has liquid honey:" to { carries(BioObjs.honey) },
                        "If the player has sulphuric broline:" to { carries(BioObjs.broline) },
                    ),
                boxes =
                    mapOf(
                        "He takes the vial of ethenea from you." to { invDel(inv, BioObjs.ethenea); false },
                        "He takes the vial of liquid honey from you." to { invDel(inv, BioObjs.honey); false },
                        "He takes the vial of sulphuric broline from you." to { invDel(inv, BioObjs.broline); false },
                    ),
            )
        if (state in SAMPLES until COMPLETE) runQuestSection(null, dialogue, "Entering south-east Varrock", hooks, speakers = mapOf("Guard" to BioNpcs.gate_guard))
        passThroughWall(gate)
    }

    private suspend fun ProtectedAccess.guidorDoor(door: BoundLocInfo) {
        val dressed = wearing(BioObjs.priest_top) && wearing(BioObjs.priest_bottom)
        val outside = !sameSideOfWall(door, player.coords, GUIDOR_BED)
        // Wiki "Entering Guidor's room before talking to the Chemist": the player won't go in
        // without a reason (it was open, and Guidor then had nothing to say).
        if (state < SAMPLES && outside) {
            runQuestSection(null, dialogue, "Entering Guidor's room before talking to the Chemist")
            return
        }
        if (state >= SAMPLES && !dressed && outside) {
            val section =
                if (hasFlag(CHEMIST_MET)) "Entering Guidor's room after talking to the Chemist"
                else "Entering Guidor's room before talking to the Chemist"
            runQuestSection(null, dialogue, section)
            return
        }
        passThroughWall(door)
    }

    private suspend fun ProtectedAccess.talkGuidor(npc: Npc) {
        if (state == VIALS && carries(BioObjs.touch_paper) && carries(BioObjs.sample) &&
            BioObjs.vials.all { carries(it) }
        ) {
            runQuestSection(npc, dialogue, "Talking to Guidor")
            invDel(inv, BioObjs.touch_paper)
            invDel(inv, BioObjs.sample)
            for (vial in BioObjs.vials) invDel(inv, vial)
            setState(GUIDOR)
            return
        }
        runQuestSection(npc, dialogue, if (state >= COMPLETE) "Talking to Guidor after finishing the quest" else "Talking to Guidor again")
    }

    private suspend fun ProtectedAccess.talkLathas(npc: Npc) {
        // Rewards come from the reward hook; the quest completes even if the chat is closed.
        commitOnClose({ completeQuest(BIOHAZARD) }) {
            runQuestSection(npc, dialogue, "Talking to King Lathas after talking to Elena about the plague")
        }
    }

    companion object {
        const val STARTED = 1
        const val JERICO = 2
        /** Bird feed thrown at the watchtower (real OSRS 3; Omart sets nothing). */
        const val FEED_THROWN = 3
        const val DISTRACTED = 4
        const val OVER_WALL = 5
        const val STEW = 6
        // Real OSRS `biohazard` values (Quest Helper's steps; Ryan's rule: no own numbers). The
        // gown has no state of its own in OSRS (6 covers stew -> gown -> HQ), and 12 starts when
        // the Chemist is met. Old saves are translated at login (QuestStateMigrations).
        const val GOWN = 6
        const val DISTILLATOR = 7
        const val SAMPLES = 10
        const val VIALS = 12
        const val GUIDOR = 14
        const val ELENA_TOLD = 15
        const val COMPLETE = 16

        private const val ETHENEA = 1
        private const val HONEY = 2
        private const val BROLINE = 3
        private const val VIAL_MASK = 3
        private const val CHEMIST_MET = 6
        private const val OMART_MET = 7
        private const val WATCHTOWER_RANGE = 3
        /** The HQ lies between its two doors (2551,3320 and 2551,3328). */
        private val HQ_INSIDE_Z = 3321..3327

        private val BOY_SHIFTS = mapOf("Da Vinci" to 0, "Chancy" to 2, "Hops" to 4)
        /** The vial each boy has no reason to steal (Wiki). */
        /** Our pre-2026-11-29 values -> the real ones (7 gown folds into 6; 11 vials into 12). */
        internal val OLD_TO_REAL = mapOf(7 to 6, 8 to 7, 9 to 10, 11 to 12, 12 to 14, 14 to 15)
        /** Our 3 was 'Omart met, feed not thrown yet': the real 2 (the feed is thrown again). */
        internal val OMART_TO_REAL = mapOf(3 to 2)

        private val BOY_VIALS = mapOf("Da Vinci" to ETHENEA, "Chancy" to HONEY, "Hops" to BROLINE)
        private val VIAL_OBJS: Map<Int, () -> ObjType> =
            mapOf(ETHENEA to { BioObjs.ethenea }, HONEY to { BioObjs.honey }, BROLINE to { BioObjs.broline })

        /** Guidor in bed (his spawn): the inside of his room. */
        private val GUIDOR_BED = CoordGrid(3284, 3383, 0)
        /**
         * The watchtower fence (loc 2559,3301; Quest Helper's watchtower tile 2562,3301), north of
         * Omart, then either side of the wall at Omart's ladder.
         */
        private val WATCHTOWER = CoordGrid(2562, 3301, 0)
        private val WEST_OF_WALL = CoordGrid(2556, 3266, 0)
        private val EAST_OF_WALL = CoordGrid(2560, 3265, 0)

        val BIOHAZARD =
            QuestDef(
                name = "Biohazard",
                varp = { BioVarps.quest },
                complete = COMPLETE,
                questPoints = 3,
                rewards = listOf("1,250 Thieving XP", "Free passage through the West Ardougne gate"),
                scrollObj = { BioObjs.distillator },
                listRow = "quest_biohazard",
            )
    }
}

// Every cache ref Biohazard uses (re-check after cache updates).

internal object BioNpcs : NpcReferences() {
    val asyff = find("tailorp")
    /** The Varrock gate guard's chathead for the gate dialogue. */
    val gate_guard = find("guard1")
    val elena = find("elena2_vis")
    val jerico = find("jerico")
    val omart = find("omart_vis")
    val kilron = find("kilron_vis")
    val nurse = find("bionurse")
    val outside_mourners = listOf(find("mourner_armed_guard_vis"), find("mourner_armed_vis"))
    val inside_mourner = find("mournerstew1_vis")
    val sick_mourner = find("mournerstew2_vis")
    val sick_mourner_base = find("mournerstew2")
    val chemist = find("chemist")
    val julie = find("guidors_wife")
    val guidor = find("guidor")
    val lathas = find("kinglathas_vis")

    /** Each errand boy: (Rimmington, Varrock). */
    val errand_boys =
        listOf(
            "Chancy" to (find("gambler1") to find("gambler1")),
            "Da Vinci" to (find("artist1") to find("artist1")),
            "Hops" to (find("drunk1") to find("drunk2")),
        )
}

internal object BioLocs : LocReferences() {
    val jerico_cupboard = find("jericoscupboardshut")
    val jerico_cupboard_open = find("jericoscupboardopen")
    val cauldron = find("mournercauldron")
    val nurse_cupboard = find("bionursescupboardshut")
    val nurse_cupboard_open = find("bionursescupboardopen")
    val hq_doors = listOf(find("mournerstewdoor"))
    val hq_gates = listOf(find("mournerquaters_gatel"), find("mournerquaters_gater"))
    val crate = find("mournercrateup")
    val varrock_gates = listOf(find("guidorgatelclosed"), find("guidorgaterclosed"))
    val guidor_door = find("guidordoor")
    /** The watchtower fence (2559,3301) and its multiloc children. */
    val watchtower = listOf(find("biowatchtower"), find("biowatchtower_op"), find("biowatchtower_noop"))
}

internal object BioObjs : ObjReferences() {
    val birdfeed = find("birdfeed")
    val pigeons = find("pigeons")
    val pigeon_cage_empty = find("pigeoncage")
    val gasmask = find("gasmask")
    val rotten_apple = find("rottenapples")
    val gown = find("doctor_gown")
    val key = find("mournerkeytw")
    val distillator = find("distillator")
    val sample = find("plaguesample")
    val ethenea = find("ethenea")
    val honey = find("liquid_honey")
    val broline = find("sulphuric_broline")
    val touch_paper = find("touch_paper")
    val priest_top = find("priest_gown")
    val priest_bottom = find("priest_robe")
    val vials = listOf(ethenea, honey, broline)
    val samples = listOf(sample, ethenea, honey, broline)
}

internal object BioVarps : VarpReferences() {
    val quest = find("biohazard")

    /** Server varp (65792): see [Biohazard]. */
    val progress = find("bio_progress")
}

internal object BioVarpBuilds : VarpBuilder() {
    init {
        build("bio_progress")
    }
}
