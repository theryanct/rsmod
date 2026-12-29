package org.rsmod.content.quests.regicide

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.hands
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Regicide (OSRS Wiki; Transcript:Regicide). Cache quest varp `regicide_quest`, end state 15 (the
 * Elven overpass shortcuts' gate). Stages follow Quest Helper's step map:
 * 0-1 not started (King Lathas, after Underground Pass); 2 sent west through the pass; 3 Idris,
 * Morvran and Essyllt met in Isafdar; 4 Lord Iorwerth met; 5 the Elf Tracker sends you back for
 * proof; 6 the tracker has seen the crystal pendant; 7 the tracks followed; 8 the tracker points to
 * the dense forest (the Tyras guard waits past it, at its world spawn); 9 the guard is dead; 10 General Hining met in
 * Tyras' camp; 11 Iorwerth's Big Book of Bangs (the bomb is made: quicklime, ground sulphur, coal
 * tar distilled to naphtha by the Rimmington chemist's still, a cloth fuse); 12 the bomb fired from
 * Tyras' catapult; 13 Iorwerth's sealed message; 14 Arianwyn unseals it; 15 King Lathas, done.
 *
 * The still is [RegicideStill]; the King's Messenger and Arianwyn walk up in [RegicideScenes];
 * Isafdar's traps are [IsafdarObstacles] (cross-only for now, as Underground Pass's).
 */
class Regicide
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Regicide::class.java, "regicide") }

    private val speakers by lazy {
        mapOf(
            "Arianwyn" to RegicideNpcs.arianwyn,
            "Morvran" to RegicideNpcs.morvran,
            "Essyllt" to RegicideNpcs.essyllt,
            "Tyras guard" to RegicideNpcs.lazy_guard_vis,
            "Tyras Guard" to RegicideNpcs.old_camp_guard,
        )
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(REGICIDE)

    override fun ScriptContext.startup() {
        QuestRewards.register(REGICIDE) {
            statAdvance(stats.agility, REWARD_AGILITY_XP * xpMods.get(player, stats.agility))
            invAddOrDrop(objRepo, RegicideObjs.coins, REWARD_COINS)
        }
        with(QuestTalk) {
            register(npcTypes, RegicideNpcs.lathas_vis, REGICIDE, wants = { lathasWants() }) { talkLathas(it) }
            default(npcTypes, RegicideNpcs.iorwerth_vis) { talkIorwerth(it) }
            forwardBase(npcTypes, RegicideNpcs.iorwerth, RegicideNpcs.iorwerth_vis)
            default(npcTypes, RegicideNpcs.tracker_vis) { talkTracker(it) }
            forwardBase(npcTypes, RegicideNpcs.tracker, RegicideNpcs.tracker_vis)
            default(npcTypes, RegicideNpcs.idris) { talkIdris(it) }
            default(npcTypes, RegicideNpcs.hining) { talkHining(it) }
            default(npcTypes, RegicideNpcs.camp_guard) { runQuestSection(it, dialogue, "Talking to a Tyras Guard in the camp", speakers = speakers) }
            default(npcTypes, RegicideNpcs.lazy_guard_vis) { talkLazyGuard(it) }
            forwardBase(npcTypes, RegicideNpcs.lazy_guard, RegicideNpcs.lazy_guard_vis)
            register(npcTypes, RegicideNpcs.chemist, REGICIDE, wants = { state == BOOK && carries(RegicideObjs.book) }) {
                talkChemist(it)
            }
        }
        onOpNpcU(RegicideNpcs.lazy_guard_vis) {
            if (it.objType.id == RegicideObjs.cooked_rabbit.id) talkLazyGuard(it.npc) else mes("Nothing interesting happens.")
        }
        onOpLoc1(RegicideLocs.footprints_op) { followTracks() }
        onOpLoc1(RegicideLocs.tar) {
            if (carries(RegicideObjs.barrel_empty)) fillTar() else mes("You need a barrel to collect the tar in.") // Authored (not Wiki).
        }
        onOpLocU(RegicideLocs.tar, RegicideObjs.barrel_empty) { fillTar() }
        for (sulphur in RegicideLocs.sulphur) {
            onOpLoc1(sulphur) { takeSulphur() }
            // The rocks sit in a clump (2219-2222 x 3124-3126): inner ones are taken from beside.
            onApLoc1(sulphur) { if (isWithinApRange(it.loc, 1)) takeSulphur() }
        }
        onOpLocU(RegicideLocs.catapult, RegicideObjs.bomb) { fireCatapult() }
        onOpLocU(RegicideLocs.catapult_winch, RegicideObjs.bomb) { fireCatapult() }
        // The small furnace in the old camp (2193,3146); other furnaces keep their Smelting menus.
        onOpLocU(RegicideLocs.furnace, RegicideObjs.limestone) { burnLimestone() }
        onOpNpcU(RegicideNpcs.lathas_vis, RegicideObjs.message) {
            if (state == UNSEALED) talkLathas(it.npc) else mes("Nothing interesting happens.")
        }
        onEvent<NpcKilledEvent> { if (npc.type.id == RegicideNpcs.old_camp_guard.id) guardKilled(hero) }
        // The bomb (Wiki quick guide, "Preparing the bomb" / "Deadly chemistry").
        onOpHeldU(RegicideObjs.pestle, RegicideObjs.quicklime) { grind(RegicideObjs.quicklime, RegicideObjs.ground_quicklime, needsPot = true) }
        onOpHeldU(RegicideObjs.pestle, RegicideObjs.sulphur) { grind(RegicideObjs.sulphur, RegicideObjs.ground_sulphur, needsPot = false) }
        onOpHeldU(RegicideObjs.ground_quicklime, RegicideObjs.barrel_naphtha) {
            mix(RegicideObjs.ground_quicklime, RegicideObjs.barrel_naphtha, RegicideObjs.naphtha_quicklime, RegicideObjs.pot)
        }
        onOpHeldU(RegicideObjs.ground_sulphur, RegicideObjs.naphtha_quicklime) {
            mix(RegicideObjs.ground_sulphur, RegicideObjs.naphtha_quicklime, RegicideObjs.bomb_unfused, null)
        }
        onOpHeldU(RegicideObjs.cloth, RegicideObjs.bomb_unfused) {
            mix(RegicideObjs.cloth, RegicideObjs.bomb_unfused, RegicideObjs.bomb, null)
        }
    }

    /* King Lathas */

    private fun ProtectedAccess.lathasWants(): Boolean =
        // Not at MESSAGE: he is too busy until Arianwyn unseals it (his other quests' talk answers).
        player.isQuestComplete(UNDERGROUND_PASS) && state < COMPLETE && state != MESSAGE

    private suspend fun ProtectedAccess.talkLathas(npc: Npc) {
        when {
            state < STARTED && stat(stats.agility) < AGILITY_LEVEL ->
                startDialogue(npc) {
                    chatNpc(neutral, "My brother's lands lie beyond the Arandar mountains. You'll need to be more agile to make that journey.") // Authored (not Wiki).
                }
            state < STARTED -> {
                val hooks =
                    SimpleQuestHooks(
                        options = mapOf("Yes." to { player.setQuestState(REGICIDE, STARTED) }),
                    )
                // "Excellent. Do you have a plan in place?" goes on as "I assume you have a plan?" (#1643),
                // past the two lines both say.
                val plan =
                    mapOf(
                        "Excellent. Do you have a plan in place?" to
                            { dialogue.branch("Talking to King Lathas", "I assume you have a plan?").drop(2) }
                    )
                runQuestSection(npc, dialogue, "Talking to King Lathas", LoopJumpHooks(hooks, plan), speakers = speakers)
            }
            state == UNSEALED -> finish(npc)
            else -> runQuestSection(npc, dialogue, "Talking to Lathas again", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.finish(npc: Npc) {
        val has = carries(RegicideObjs.message)
        val hooks = SimpleQuestHooks(conditions = mapOf(
            "If the player doesn't have the scroll with them:" to { !has },
            "If the player has the scroll with them:" to { has },
        ))
        runQuestSection(npc, dialogue, "Speaking with King Lathas", hooks, speakers = speakers)
        if (!has) return
        invDel(inv, RegicideObjs.message)
        completeQuest(REGICIDE)
    }

    /* Isafdar */

    private suspend fun ProtectedAccess.talkIdris(npc: Npc) {
        if (state == STARTED) {
            runQuestSection(npc, dialogue, "Encountering Idris, Morvran, and Essyllt", speakers = speakers)
            player.setQuestState(REGICIDE, ELVES_MET)
        } else {
            startDialogue(npc) { chatNpc(neutral, "Lord Iorwerth's camp is in the north west of the forest.") } // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.talkIorwerth(npc: Npc) {
        when (state) {
            in 0 until ELVES_MET -> startDialogue(npc) { chatNpc(neutral, "Leave us, human.") } // Authored (not Wiki).
            ELVES_MET -> {
                runQuestSection(npc, dialogue, "Speaking with Lord Iorwerth", speakers = speakers)
                player.setQuestState(REGICIDE, IORWERTH_MET)
            }
            IORWERTH_MET -> runQuestSection(npc, dialogue, "Talking to Iorwerth again", speakers = speakers)
            TRACKER_DOUBTS -> {
                val room = !inv.isFull()
                val hooks = SimpleQuestHooks(conditions = mapOf(
                    "If the player doesn't have enough inventory space:" to { !room },
                    "If the player has enough inventory space:" to { room },
                ))
                runQuestSection(npc, dialogue, "Speaking with Lord Iorwerth again", hooks, speakers = speakers)
                if (room && !carries(RegicideObjs.pendant)) invAdd(inv, RegicideObjs.pendant)
            }
            in PENDANT_SHOWN until CAMP_FOUND -> runQuestSection(npc, dialogue, "Speaking with Lord Iorwerth again (2)", speakers = speakers)
            CAMP_FOUND -> {
                giveOrLose(npc, "Speaking with Lord Iorwerth (2)", RegicideObjs.book)
                if (carries(RegicideObjs.book)) player.setQuestState(REGICIDE, BOOK)
            }
            BOOK ->
                when {
                    carries(RegicideObjs.bomb) -> runQuestSection(npc, dialogue, "Returning to Lord Iorwerth before using the bomb", speakers = speakers)
                    !carries(RegicideObjs.book) -> giveOrLose(npc, "Losing the book", RegicideObjs.book)
                    else -> runQuestSection(npc, dialogue, "Speaking with Lord Iorwerth about ingredients", speakers = speakers)
                }
            FIRED -> {
                giveOrLose(npc, "Reporting to Lord Iorwerth", RegicideObjs.message)
                if (carries(RegicideObjs.message)) player.setQuestState(REGICIDE, MESSAGE)
            }
            MESSAGE, UNSEALED ->
                if (!carries(RegicideObjs.message)) giveOrLose(npc, "Losing the scroll", RegicideObjs.message)
                else runQuestSection(npc, dialogue, "Talking to Lord Iorwerth again", speakers = speakers)
            else -> runQuestSection(npc, dialogue, "Talking to Lord Iorwerth again", speakers = speakers)
        }
    }

    /** A section that hands over [obj] when there's room (its "tries to give" / "gives" boxes). */
    private suspend fun ProtectedAccess.giveOrLose(npc: Npc, section: String, obj: ObjType) {
        val room = !inv.isFull()
        val hooks =
            SimpleQuestHooks(
                defaultCondition = { text ->
                    when {
                        text.contains("doesn't have") -> !room
                        text.contains("has inventory space") || text.contains("has enough") -> room
                        else -> false
                    }
                },
            )
        runQuestSection(npc, dialogue, section, hooks, speakers = speakers)
        if (room && !carries(obj)) invAdd(inv, obj)
    }

    private suspend fun ProtectedAccess.talkTracker(npc: Npc) {
        when (state) {
            in 0 until IORWERTH_MET -> runQuestSection(npc, dialogue, "Talking to the Elf Tracker before Iorwerth", speakers = speakers)
            IORWERTH_MET -> {
                runQuestSection(npc, dialogue, "Speaking with the Elf Tracker", speakers = speakers)
                player.setQuestState(REGICIDE, TRACKER_DOUBTS)
            }
            TRACKER_DOUBTS ->
                if (carries(RegicideObjs.pendant)) {
                    runQuestSection(npc, dialogue, "Returning to the Elf Tracker", speakers = speakers)
                    player.setQuestState(REGICIDE, PENDANT_SHOWN)
                } else {
                    runQuestSection(npc, dialogue, "Talking to the Elf Tracker again", speakers = speakers)
                }
            PENDANT_SHOWN -> runQuestSection(npc, dialogue, "Speaking with the Elf Tracker again before finding the tracks", speakers = speakers)
            TRACKS_FOUND -> {
                runQuestSection(npc, dialogue, "Speaking with the Elf Tracker again after finding the tracks", speakers = speakers)
                player.setQuestState(REGICIDE, FOREST)
            }
            in FOREST until COMPLETE -> runQuestSection(npc, dialogue, "Returning to the Elf Tracker after finding the camp", speakers = speakers)
            else -> runQuestSection(npc, dialogue, "Talking to the Elf Tracker", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.followTracks() {
        runQuestSection(null, dialogue, "Finding the tracks", speakers = speakers)
        if (state == PENDANT_SHOWN) player.setQuestState(REGICIDE, TRACKS_FOUND)
    }

    private fun guardKilled(hero: Player) {
        if (hero.questState(REGICIDE) == FOREST) hero.setQuestState(REGICIDE, GUARD_DEAD)
    }

    private suspend fun ProtectedAccess.talkHining(npc: Npc) {
        if (state >= COMPLETE) {
            runQuestSection(npc, dialogue, "Talking to General Hining (2)", speakers = speakers)
            return
        }
        runQuestSection(npc, dialogue, "Talking to General Hining", speakers = speakers)
        if (state == GUARD_DEAD) player.setQuestState(REGICIDE, CAMP_FOUND)
    }

    private fun ProtectedAccess.fillTar() {
        invDel(inv, RegicideObjs.barrel_empty)
        invAdd(inv, RegicideObjs.barrel_tar)
        mes("You fill the barrel with coal tar.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.takeSulphur() {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, RegicideObjs.sulphur)
        mes("You take some sulphur.") // Authored (not Wiki).
    }

    /* The bomb */

    /** Pestle and mortar on [raw]: the quicklime dust needs a pot to go into (Wiki quick guide). */
    private fun ProtectedAccess.grind(raw: ObjType, ground: ObjType, needsPot: Boolean) {
        if (needsPot && !carries(RegicideObjs.pot)) {
            mes("You need a pot to put the ground quicklime in.") // Authored (not Wiki).
            return
        }
        if (needsPot) invDel(inv, RegicideObjs.pot)
        invDel(inv, raw)
        invAdd(inv, ground)
        mes("You grind the ${if (needsPot) "quicklime" else "sulphur"} into a fine powder.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.mix(add: ObjType, into: ObjType, product: ObjType, leftover: ObjType?) {
        invDel(inv, add)
        invDel(inv, into)
        invAdd(inv, product)
        if (leftover != null) invAdd(inv, leftover)
        mes("You add it to the barrel.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.burnLimestone() {
        if (state < BOOK) {
            mes("Nothing interesting happens.")
            return
        }
        val hands = player.hands?.let { objTypes[it] }?.name.orEmpty().lowercase()
        if (!hands.contains("gloves") && !hands.contains("gauntlets")) {
            mes("You need to wear gloves to handle the hot limestone.") // Authored (not Wiki).
            return
        }
        invDel(inv, RegicideObjs.limestone)
        invAdd(inv, RegicideObjs.quicklime)
        mes("You heat the limestone into quicklime.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.talkChemist(npc: Npc) {
        val hooks = SimpleQuestHooks(visibility = mapOf("Lamps." to { false }, "Impling jars." to { false }))
        // Set first: closing the chat's last page ends this coroutine (CI 48040546676).
        VarPlayerIntMapSetter.set(player, RegicideVarBits.chemist_chat, 1)
        runQuestSection(npc, dialogue, "Speaking with the Chemist", hooks, speakers = speakers)
    }


    private suspend fun ProtectedAccess.talkLazyGuard(npc: Npc) {
        if (state >= FIRED) {
            runQuestSection(npc, dialogue, "Talking to the catapult guard", speakers = speakers)
            return
        }
        val rabbit = carries(RegicideObjs.cooked_rabbit)
        val hooks = SimpleQuestHooks(conditions = mapOf(
            "Without a cooked rabbit:" to { !rabbit },
            "With a cooked rabbit:" to { rabbit },
        ))
        runQuestSection(npc, dialogue, "Bribing the Guard", hooks, speakers = speakers)
        if (rabbit) feedGuard()
    }

    private fun ProtectedAccess.feedGuard() {
        invDel(inv, RegicideObjs.cooked_rabbit)
        VarPlayerIntMapSetter.set(player, RegicideVarBits.given_rabbit, 1)
    }

    private suspend fun ProtectedAccess.fireCatapult() {
        if (state != BOOK) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.vars[RegicideVarBits.given_rabbit] == 0) {
            runQuestSection(null, dialogue, "Trying to use the catapult before distracting the guard", speakers = speakers)
            return
        }
        if (!carries(RegicideObjs.tinderbox)) {
            mes("You need a tinderbox to light the fuse.") // Authored (not Wiki).
            return
        }
        invDel(inv, RegicideObjs.bomb)
        anim(RegicideSeqs.catapult_wind)
        delay(2)
        mes("You light the fuse and launch the barrel bomb into Tyras' camp.") // Authored (not Wiki).
        player.setQuestState(REGICIDE, FIRED)
        // He's back from his rabbit (the varbit hides him while he eats: npc multinpc config).
        VarPlayerIntMapSetter.set(player, RegicideVarBits.given_rabbit, 0)
    }

    companion object {
        const val STARTED = 2
        const val ELVES_MET = 3
        const val IORWERTH_MET = 4
        const val TRACKER_DOUBTS = 5
        const val PENDANT_SHOWN = 6
        const val TRACKS_FOUND = 7
        const val FOREST = 8
        const val GUARD_DEAD = 9
        const val CAMP_FOUND = 10
        const val BOOK = 11
        const val FIRED = 12
        const val MESSAGE = 13
        const val UNSEALED = 14
        const val COMPLETE = 15

        /** Wiki "Regicide" requirements: 56 Agility (boostable). */
        private const val AGILITY_LEVEL = 56
        /** Wiki "Regicide": 13,750 Agility XP. */
        private const val REWARD_AGILITY_XP = 13_750.0
        private const val REWARD_COINS = 15_000

        val REGICIDE =
            QuestDef(
                name = "Regicide",
                varp = { RegicideVarps.quest },
                complete = COMPLETE,
                questPoints = 3,
                rewards = listOf("13,750 Agility XP", "15,000 Coins", "Access to Tirannwn"),
                scrollObj = { RegicideObjs.message },
                listRow = "quest_regicide",
            )
    }
}

internal object RegicideVarps : VarpReferences() {
    val quest = find("regicide_quest")
}

internal object RegicideVarBits : VarBitReferences() {
    val given_rabbit = find("regicide_given_rabbit")
    val chemist_chat = find("regicide_chemist_chat")
}

internal object RegicideNpcs : NpcReferences() {
    val lathas_vis = find("kinglathas_vis")
    val iorwerth = find("lord_iorwerth")
    val iorwerth_vis = find("lord_iorwerth_vis")
    val tracker = find("regicide_old_camp_tracker")
    val tracker_vis = find("regicide_old_camp_tracker_vis")
    val idris = find("regicide_good_elf1")
    val hining = find("regicide_general_hining")
    val camp_guard = find("regicide_tyras_camp_guard")
    val old_camp_guard = find("regicide_old_camp_guard")
    val lazy_guard = find("regicide_tyras_lazy_guard")
    val lazy_guard_vis = find("regicide_tyras_lazy_guard_vis")
    val chemist = find("chemist")
    val arianwyn = find("regicide_good_elf3")
    val morvran = find("regicide_evil_elf2")
    val essyllt = find("regicide_evil_elf1")
    val messenger = find("regicide_kings_messenger")
}

internal object RegicideObjs : ObjReferences() {
    val coins = find("coins")
    val pendant = find("regicide_crystal_pendant")
    val summons = find("regicide_quest_kings_summons")
    val book = find("regicide_alchemy")
    val message = find("regicide_iorwerth_message")
    val barrel_empty = find("regicide_barrel_empty")
    val barrel_tar = find("regicide_barrel_tar")
    val barrel_naphtha = find("regicide_barrel_naphtha")
    val naphtha_quicklime = find("regicide_barrel_naphtha_quicklime_mix")
    val naphtha_sulphur = find("regicide_barrel_naphtha_sulphar_mix")
    val bomb_unfused = find("regicide_barrel_lid")
    val bomb = find("regicide_barrel_lid_fused")
    val sulphur = find("regicide_sulphar")
    val ground_sulphur = find("regicide_sulphar_dust")
    val quicklime = find("regicide_quicklime")
    val ground_quicklime = find("regicide_quicklime_dust")
    val cloth = find("regicide_cloth")
    val limestone = find("limestone")
    val pestle = find("pestle_and_mortar")
    val pot = find("pot_empty")
    val coal = find("coal")
    val cooked_rabbit = find("cooked_rabbit")
    val tinderbox = find("tinderbox")
}

internal object RegicideLocs : LocReferences() {
    val footprints_op = find("regicide_old_camp_footprints_vis_op")
    val tar = find("regicide_tar_collection")
    val sulphur = listOf(find("regicide_sulphar1"), find("regicide_sulphar2"), find("regicide_sulphar3"))
    val still = find("regicide_fractionalizing_still")
    val furnace = find("regicide_furnace")
    val catapult = find("regicide_catapult_right")
    val catapult_winch = find("regicide_catapult_left")
}

internal object RegicideSeqs : SeqReferences() {
    val catapult_wind = find("regicide_catapultwind")
}

/**
 * rsmod-backlog#1643: an option whose own lines end in `above`/`below` means "go on as the branch in
 * [jumps]"; the runner would only show the menu again. This runs that branch instead (on these
 * hooks), then ends the chat, so the option lands where the working path lands.
 */
private class LoopJumpHooks(
    private val base: QuestDialogueHooks,
    private val jumps: Map<String, () -> List<Node>>,
) : QuestDialogueHooks by base {
    private var picked: String? = null
    private var jumped = false

    override suspend fun Dialogue.onOption(label: String) {
        picked = label
        with(base) { onOption(label) }
    }

    override suspend fun Dialogue.onAction(tag: String) {
        val flow = tag.equals("above", ignoreCase = true) || tag.equals("below", ignoreCase = true)
        val jump = if (flow) picked?.let { jumps[it] } else null
        if (jump == null) {
            with(base) { onAction(tag) }
            return
        }
        picked = null
        QuestDialogueRunner(this@LoopJumpHooks).run(this, jump())
        jumped = true
    }

    override fun takesOver(tag: String): Boolean {
        if (jumped) {
            jumped = false
            return true
        }
        return base.takesOver(tag)
    }
}
