package org.rsmod.content.quests.trollromance

import jakarta.inject.Inject
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.worn.HeldEquipResult
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Troll Romance (OSRS Wiki). Cache quest varp `troll_love` (the quest list's cs2 4024 reads it),
 * end state 45, 2 QP. Troll Stronghold is needed to start; 28 Agility (boostable) only for the
 * slope (the cache row doesn't check skills on start). No cache multis key on the varp, so the
 * stages are ours:
 * - 10 Ug (Troll Stronghold, middle floor) loves Aga; 20 Aga (the room north of Ug) wants the rare
 *   Trollweiss flower from Arrg (Arrg himself doesn't know where it grows); 25 told Ug.
 * - 30 Tenzing: Trollweiss still grows on a snowed-over plateau of the ice trolls' mountain; a sled
 *   could get you down; ask Dunstan. 32 Dunstan wants maple or yew logs, an iron bar and rope.
 * - 35 Dunstan makes the sled. Swamp tar on a bucket of wax with a cake tin in the inventory makes
 *   wax; wax on the sled waxes it ("Ride" wields it).
 * - The cave north-west of Trollheim (by the troll child) leads through the ice trolls' cave to
 *   the crevasse; out on Trollweiss Mountain, slide down the slope (28 Agility, waxed sled
 *   wielded) to the flower plateau and pick the rare flowers. The second slope runs down to a
 *   tunnel that comes out on the Rellekka side.
 * - 40 the flower to Ug, who's too scared of Arrg; challenge Arrg (by Aga) and he takes the fight
 *   to the troll arena. 42 Arrg killed.
 * - 45 Ug: 2 QP, 8,000 Agility XP, 4,000 Strength XP, an uncut diamond, 2 uncut rubies and 4
 *   uncut emeralds; the sled is kept (a waxed one is handed over if you have none on you).
 *
 * Simplified (Authored, not Wiki): the sled rides are a sled animation and a teleport to the
 * bottom of the slope (no toboggan run; the first slope always "crashes" next to the flowers, as
 * on the Wiki); the snowfall stat drain isn't modelled; the wedding is a game message (no cutscene);
 * swamp tar and bucket of wax combine in either order; a lost sled is rebuilt by Dunstan from the
 * logs, bar and rope (re-wax it yourself); Tenzing talks about Trollweiss only until you ask him
 * about the sled (stage 25), and Dunstan offers a rebuilt sled after the flower only while you
 * carry the logs, bar and rope, so Troll Stronghold's default Tenzing / Dunstan stay reachable.
 *
 * Arrg's fight is content/bosses/specs/arrg.toml. He comes to the troll arena for the player who challenged him, for
 * 5 minutes (or until the fight stops after that) and attacks at once; challenging him again while he is there
 * brings the same one. Not as on the Wiki: after the player has died he attacks first again (Wiki: he waits).
 */
class TrollRomance
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val objTypes: ObjTypeList,
    private val spawns: TempSpawns,
    private val arrgFight: QuestBossFight,
    private val death: NpcDeath,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(TrollRomance::class.java, "troll_romance") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, TrNpcs.ug) { talkUg(it) }
            default(npcTypes, TrNpcs.aga) { talkAga(it) }
            default(npcTypes, TrNpcs.arrg) { talkArrg(it) }
            // Only while you still need his directions, so his boot sale (Troll Stronghold's
            // default) stays reachable.
            register(npcTypes, TrNpcs.tenzing, TROLL_ROMANCE, wants = { state == TALKED_AGA }) {
                talkTenzing(it)
            }
            register(npcTypes, TrNpcs.dunstan, TROLL_ROMANCE, wants = { wantsDunstan() }) { talkDunstan(it) }
        }
        // Wiki "Troll Romance": "he will disappear after a few minutes".
        arrgFight.start(this, "arrg", leaves = true)
        onNpcQueue(TrNpcs.arrg_attackable, queues.death) {
            npc.say("Arrg!") // Wiki: "he will dramatically shout his name and fall to the ground".
            death.deathWithDrops(this)
        }

        onOpNpcU(TrNpcs.aga, TrObjs.rare_flower) { runQuestSection(null, dialogue, "Using trollweiss on Aga") }
        onOpHeldU(TrObjs.swamp_tar, TrObjs.bucket_wax) { makeWax() }
        onOpHeldU(TrObjs.wax, TrObjs.sled) { waxSled() }
        // "Ride" wields the sled (Wiki: equipable, 2h). Bound so it equips whichever op slot the
        // cache gives it (CI: the default op2 equip never put it on).
        onOpHeldLabel(objTypes, TrObjs.sled_waxed, "Ride") { rideSled() }

        bindLoc(TrLocs.rare_flowers, "Pick") { pickFlower() }
        bindLoc(TrLocs.cave_entrance, "Enter") { telejump(CAVE_SOUTH) }
        bindLoc(TrLocs.cave_tunnel, "Enter") { telejump(CAVE_OUTSIDE) }
        bindLoc(TrLocs.crevasse, "Enter") { telejump(MOUNTAIN_TOP) }
        bindLoc(TrLocs.piste_top, "Enter") { telejump(CREVASSE_INSIDE) }
        bindLoc(TrLocs.exit_tunnel_exit, "Enter") { telejump(EXIT_TUNNEL_EAST) }
        bindLoc(TrLocs.exit_tunnel_top, "Enter") { telejump(SLOPE_BOTTOM) }
        bindLoc(TrLocs.exit_tunnel_bottom, "Enter") { telejump(RELLEKKA_SIDE) }
        bindLoc(TrLocs.stronghold_exit_tunnel, "Enter") { telejump(EXIT_TUNNEL_WEST) }
        bindLoc(TrLocs.slope_down, "Slide") { slide(it) }
        bindLoc(TrLocs.slope_up, "Slide") {
            mes("You can't sled up the slope.") // Authored (not Wiki).
        }
        // QUEST BLOCK 4: every Talk-to hand-in also works as Use-item-on-npc.
        with(HandIns) {
            useOnTalk(TrNpcs.dunstan, TrObjs.rope)
            useOnTalk(TrNpcs.ug, TrObjs.rare_flower)
        }
    }

    /** Binds [loc]'s [label] op unless another script already handles it (boot-crash guard). */
    private fun ScriptContext.bindLoc(
        loc: LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        onLocOpLabel(locTypes, loc, label, action)
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(TROLL_ROMANCE)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(TROLL_ROMANCE, value)
    }

    private fun ProtectedAccess.give(obj: ObjType, count: Int = 1) {
        invAddOrDrop(objRepo, obj, count)
    }

    private fun ProtectedAccess.hasSled(): Boolean =
        TrObjs.sleds.any { carries(it) || invTotal(worn, it) > 0 }

    /* Ug */

    private suspend fun ProtectedAccess.talkUg(npc: Npc) {
        when {
            state == 0 -> startQuest(npc)
            state == STARTED -> runQuestSection(npc, dialogue, "Talking to Ug again")
            // QH: Aga's talk (5 -> 10) sends you to Tenzing; this visit doesn't advance (QH has no value).
            state == TALKED_AGA -> runQuestSection(npc, dialogue, "Returning to Ug")
            state < FLOWER || (state == FLOWER && !carries(TrObjs.rare_flower)) ->
                runQuestSection(npc, dialogue, "Talking to Ug (2)")
            state == FLOWER -> {
                runQuestSection(npc, dialogue, "Talking to Ug (3)")
                invDel(inv, TrObjs.rare_flower)
                setState(FLOWER_GIVEN)
            }
            state == FLOWER_GIVEN -> runQuestSection(npc, dialogue, "Talking to Ug before defeating Argg")
            state == ARRG_DEAD -> finishQuest(npc)
            else -> startDialogue(npc) { chatNpc(happy, "Ug and Aga so happy! Thank you, man-thing.") } // Authored (not Wiki).
        }
    }

    /** Agility 28 isn't checked on start (cache `requirement_check_skills_on_start` 0); the slope checks it. */
    private suspend fun ProtectedAccess.startQuest(npc: Npc) {
        if (!player.isQuestComplete(TROLL_STRONGHOLD)) {
            // Authored (not Wiki).
            startDialogue(npc) { chatNpc(neutral, "Ahhh, Ug too sad! Go away, man-thing.") }
            return
        }
        var start = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes." to { start = true }))
        runQuestSection(npc, dialogue, "Talking to Ug", hooks)
        if (start) setState(STARTED)
    }

    private suspend fun ProtectedAccess.finishQuest(npc: Npc) {
        runQuestSection(npc, dialogue, "Talking to Ug after defeating Arrg")
        statAdvance(stats.agility, AGILITY_XP * xpMods.get(player, stats.agility))
        statAdvance(stats.strength, STRENGTH_XP * xpMods.get(player, stats.strength))
        give(TrObjs.uncut_diamond)
        give(TrObjs.uncut_ruby, 2)
        give(TrObjs.uncut_emerald, 4)
        if (!hasSled()) give(TrObjs.sled_waxed)
        completeQuest(TROLL_ROMANCE)
        mes("Ug gives Aga the Trollweiss. She eats it, and Ug weeps tears of joy.") // Authored (not Wiki).
    }

    /* Aga and Arrg */

    private suspend fun ProtectedAccess.talkAga(npc: Npc) {
        when {
            state >= COMPLETE -> startDialogue(npc) { chatNpc(happy, "Ug so romantic!") } // Authored (not Wiki).
            state < TALKED_AGA -> {
                var asked = false
                val hooks = SimpleQuestHooks(options = mapOf("So... how's your... um... love life?" to { asked = true }))
                runQuestSection(npc, dialogue, "Talking to Aga", hooks)
                if (asked && state == STARTED) setState(TALKED_AGA)
            }
            else -> {
                // The Wiki abbreviates the Ug option to "above": replay that answer.
                val ugAnswer = dialogue.branch("Talking to Aga", ASK_UG)
                val hooks =
                    object : QuestDialogueHooks {
                        override suspend fun Dialogue.onOption(label: String) {
                            if (label == ASK_UG) QuestDialogueRunner(SimpleQuestHooks()).run(this, ugAnswer)
                        }
                    }
                runQuestSection(npc, dialogue, "Talking to Aga again", hooks)
            }
        }
    }

    private suspend fun ProtectedAccess.talkArrg(npc: Npc) {
        when {
            state >= ARRG_DEAD -> runQuestSection(npc, dialogue, "Talking to Arrg after defeating him")
            state == FLOWER_GIVEN -> {
                var fight = false
                val hooks =
                    SimpleQuestHooks(
                        options =
                            mapOf(
                                "I am here to kill you!" to { fight = true },
                                "Aga deserves better than you." to { fight = true },
                            )
                    )
                runQuestSection(npc, dialogue, "Challenging Argg", hooks)
                if (fight) arenaFight()
            }
            else -> runQuestSection(npc, dialogue, "Talking to Arrg")
        }
    }

    private suspend fun ProtectedAccess.arenaFight() {
        telejump(ARENA_PLAYER)
        delay(1)
        val arrg = spawns.spawn(player, ARRG, TrNpcs.arrg_attackable, ARENA_ARRG, ARRG_TICKS, onKilled = ::arrgKilled)
        if (arrg.hitpoints > 0) arrg.opPlayer2(player, aiInteractions)
    }

    /** Only a kill by the player he came for counts ([TempSpawns]). */
    private fun arrgKilled(player: Player) {
        if (player.questState(TROLL_ROMANCE) != FLOWER_GIVEN) return
        player.setQuestState(TROLL_ROMANCE, ARRG_DEAD)
        player.mes("You have defeated Arrg. Ug will want to hear about this.") // Authored (not Wiki).
    }

    /* Tenzing and Dunstan */

    private suspend fun ProtectedAccess.talkTenzing(npc: Npc) {
        var sled = false
        val hooks = SimpleQuestHooks(options = mapOf("What would I need to make such a sled?" to { sled = true }))
        runQuestBranch(npc, dialogue, "Talking to Tenzing", "Do you know where I can find Trollweiss?", hooks)
        if (sled && state == TALKED_AGA) setState(TENZING)
    }

    /**
     * Until the sled is made; afterwards only to rebuild a lost one (materials in hand), so Troll
     * Stronghold's default Dunstan (the law talisman) isn't shadowed.
     */
    private fun ProtectedAccess.wantsDunstan(): Boolean =
        state in TENZING until SLED ||
            (state in SLED until FLOWER_GIVEN) ||
            (state >= SLED && !hasSled() && materials() != null)

    private suspend fun ProtectedAccess.talkDunstan(npc: Npc) {
        when {
            state == TENZING -> askForSled(npc)
            state == MATERIALS || !hasSled() ->
                if (materials() != null) {
                    makeSled(npc)
                } else {
                    val nodes =
                        dialogue.branch("Talking to Dunstan again without materials", QUEST).takeWhile { it !is Node.Select }
                    startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks()).run(this, nodes) }
                }
            else -> {
                // The Wiki abbreviates these answers to "above": replay them from the first visit.
                val answers = SLED_QUESTIONS.associateWith { dialogue.branch(WITH_MATERIALS, it) }
                val hooks =
                    object : QuestDialogueHooks {
                        override suspend fun Dialogue.onOption(label: String) {
                            val answer = answers[label] ?: return
                            QuestDialogueRunner(SimpleQuestHooks()).run(this, answer)
                        }
                    }
                runQuestBranch(npc, dialogue, "Talking to Dunstan again before waxing the Sled", QUEST, hooks)
            }
        }
    }

    private suspend fun ProtectedAccess.askForSled(npc: Npc) {
        // "Yes." ends in "below": the rest of the conversation is under "No." after its first lines.
        val rest = dialogue.branch("Talking to Dunstan", "No.").drop(NO_ONLY_LINES)
        val hooks =
            object : QuestDialogueHooks {
                override suspend fun Dialogue.onAction(tag: String) {
                    if (tag == "below") QuestDialogueRunner(SimpleQuestHooks()).run(this, rest)
                }

                override fun takesOver(tag: String): Boolean = tag == "below"
            }
        // Only the two opening lines (the Yes/No menu hangs off the second): the transcript also
        // nests the menu's other entries ("Is it OK if I use your anvil?", ...) under this option.
        val nodes = dialogue.branch("Talking to Dunstan", "I need a sled!!").take(2)
        startDialogue(npc) { QuestDialogueRunner(hooks).run(this, nodes) }
        if (state == TENZING) setState(MATERIALS)
    }

    /** The logs Dunstan would use (maple first), or `null` if the logs, bar or rope are missing. */
    private fun ProtectedAccess.materials(): ObjType? {
        if (!carries(TrObjs.iron_bar) || !carries(TrObjs.rope)) return null
        return TrObjs.logs.firstOrNull { carries(it) }
    }

    private suspend fun ProtectedAccess.makeSled(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "Dunstan takes the materials and some of his tools and starts making a sled. After a while Dunstan hands you a finished sled." to {
                            val logs = materials()
                            if (logs != null) {
                                invDel(inv, logs)
                                invDel(inv, TrObjs.iron_bar)
                                invDel(inv, TrObjs.rope)
                                give(TrObjs.sled)
                                if (state == MATERIALS) setState(SLED)
                            }
                            false
                        }
                    )
            )
        runQuestBranch(npc, dialogue, WITH_MATERIALS, QUEST, hooks)
    }

    /* Wax and the sled */

    private suspend fun ProtectedAccess.makeWax() {
        if (!carries(TrObjs.cake_tin)) {
            mes("You need a cake tin to put the wax in.") // Authored (not Wiki).
            return
        }
        invDel(inv, TrObjs.swamp_tar)
        invDel(inv, TrObjs.bucket_wax)
        invReplace(inv, TrObjs.cake_tin, 1, TrObjs.wax)
        runQuestSection(null, dialogue, "Making sled wax")
    }

    private suspend fun ProtectedAccess.waxSled() {
        anim(TrSeqs.waxing)
        invDel(inv, TrObjs.wax)
        invReplace(inv, TrObjs.sled, 1, TrObjs.sled_waxed)
        // Commit before the (closable) chat: the sled is already waxed.
        if (state == SLED) setState(WAXED)
        // The transcript's "slex" is a typo; the Wax item page quotes "You wax the sled.".
        val hooks = SimpleQuestHooks(rewrites = { it.replace("slex", "sled") })
        runQuestSection(null, dialogue, "Waxing the sled", hooks)
    }

    private fun ProtectedAccess.rideSled() {
        val slot = (0 until inv.size).firstOrNull { inv[it]?.id == TrObjs.sled_waxed.id } ?: return
        val result = invEquip(slot)
        if (result is HeldEquipResult.Fail) result.messages.forEach { mes(it) }
    }

    private suspend fun ProtectedAccess.slide(slope: BoundLocInfo) {
        if (invTotal(worn, TrObjs.sled_waxed) == 0) {
            mes("It's too dangerous to go down here by foot...") // The slope's examine text.
            return
        }
        if (stat(stats.agility) < AGILITY_LEVEL) {
            mes("You need an Agility level of 28 to sled down this slope.") // Authored (not Wiki).
            return
        }
        val upper = slope.coords.z >= UPPER_SLOPE_Z
        val nodes = dialogue.section(if (upper) "Crashing" else "Sledding")
        val before = if (upper) 2 else 1
        startDialogue { QuestDialogueRunner(SimpleQuestHooks()).run(this, nodes.take(before)) }
        anim(TrSeqs.moving)
        delay(2)
        telejump(if (upper) FLOWER_LANDING else SLOPE_LANDING)
        if (upper) {
            anim(TrSeqs.crashing)
            delay(2)
            anim(TrSeqs.getup)
        }
        startDialogue { QuestDialogueRunner(SimpleQuestHooks()).run(this, nodes.drop(before)) }
    }

    private suspend fun ProtectedAccess.pickFlower() {
        if (inv.isFull()) {
            // Authored (not Wiki).
            startDialogue { chatPlayer(neutral, "I know it's only a flower, but I haven't got enough space...") }
            return
        }
        give(TrObjs.rare_flower)
        mes("You pick some Trollweiss.") // Authored (not Wiki).
        if (state == WAXED) setState(FLOWER)
    }

    companion object {
        // Real OSRS values (Quest Helper TrollRomance steps 0-45; QH sync 2026-11-30, Ryan unstarted: no migration).
        const val STARTED = 5
        const val TALKED_AGA = 10
        const val TENZING = 15
        const val MATERIALS = 20
        const val SLED = 22
        const val WAXED = 25
        const val FLOWER = 30
        const val FLOWER_GIVEN = 35
        const val ARRG_DEAD = 40
        const val COMPLETE = 45

        private const val AGILITY_LEVEL = 28
        private const val AGILITY_XP = 8_000.0
        private const val STRENGTH_XP = 4_000.0
        private const val ARRG = "troll_romance_arrg"
        private const val ARRG_TICKS = 500
        private const val QUEST = "Talk about a quest."
        private const val WITH_MATERIALS = "Talking to Dunstan with materials"
        private const val ASK_UG = "So... what do you think about Ug?"
        private val SLED_QUESTIONS =
            listOf("Where can I get wax from?", "Where can I get swamp tar from?", "What else do I need?", "See you!")

        /** "No.", "Hahahaha.", the snow lines and "I need the sled..." (the "Yes." path says it). */
        private const val NO_ONLY_LINES = 5

        /** The upper slope's barrier is at z 3835, the lower one at z 3771. */
        private const val UPPER_SLOPE_Z = 3800

        private fun c(x: Int, z: Int, level: Int = 0) = CoordGrid(x, z, level)

        // Landing tiles checked against the cache's terrain and loc collision.
        /** Outside / inside the ice trolls' cave (entrance 2820,3743; its tunnel 2802,10185). */
        private val CAVE_OUTSIDE = c(2822, 3743)
        private val CAVE_SOUTH = c(2803, 10188)

        /** The crevasse (2772,10233) and the mountain-top tunnel back (2779,3868). */
        private val CREVASSE_INSIDE = c(2775, 10233)
        private val MOUNTAIN_TOP = c(2779, 3866)

        /** Below the upper slope, east of the flower patch; below the lower slope. */
        private val FLOWER_LANDING = c(2783, 3785)
        private val SLOPE_LANDING = c(2793, 3721)

        /** The exit tunnel: surface mouth 2795,3717, inside 2798,10135 / 2771,10161, Rellekka side 2731,3712. */
        private val SLOPE_BOTTOM = c(2795, 3719)
        private val EXIT_TUNNEL_EAST = c(2797, 10132)
        private val EXIT_TUNNEL_WEST = c(2774, 10161)
        private val RELLEKKA_SIDE = c(2730, 3712)

        /** The troll arena (Dad's, 2911,3612). */
        private val ARENA_PLAYER = c(2915, 3610)
        private val ARENA_ARRG = c(2915, 3614)

        val TROLL_ROMANCE =
            QuestDef(
                name = "Troll Romance",
                varp = { TrVarps.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "8,000 Agility XP",
                        "4,000 Strength XP",
                        "1 uncut diamond, 2 uncut rubies",
                        "4 uncut emeralds",
                        "A sled",
                    ),
                scrollObj = { TrObjs.rare_flower },
                listRow = "quest_trollromance",
            )
    }
}

// Every cache ref Troll Romance uses (re-check after cache updates).

internal object TrNpcs : NpcReferences() {
    val ug = find("trollromance_ug")
    val aga = find("trollromance_aga")
    val arrg = find("trollromance_arrg")
    val arrg_attackable = find("trollromance_arrg_attackable")
    val tenzing = find("death_sherpa")
    val dunstan = find("death_smithy")
}

/** Arrg follows the player anywhere in the arena: its gates are up to 18 tiles from where he starts. */
internal object ArrgNpcEditor : NpcEditor() {
    init {
        edit(TrNpcs.arrg_attackable) { maxRange = 20 }
    }
}

internal object TrLocs : LocReferences() {
    val rare_flowers = find("trollromance_rareflowers")
    val cave_entrance = find("trollromance_caveentrance")
    val cave_tunnel = find("trollromance_piste_tunnel_bottom")
    val crevasse = find("trollromance_snow_cavewall_crevis")
    val piste_top = find("trollromance_piste_top")
    val exit_tunnel_exit = find("trollromance_piste_exit_tunnel_exit")
    val exit_tunnel_top = find("trollromance_piste_exit_tunnel_top")
    val exit_tunnel_bottom = find("trollromance_piste_exit_tunnel_bottom")
    val stronghold_exit_tunnel = find("trollromance_stronghold_exit_tunnel")
    val slope_down = find("trollromance_piste_walk_barrier_down")
    val slope_up = find("trollromance_piste_walk_barrier_up")
}

internal object TrObjs : ObjReferences() {
    val sled = find("trollromance_toboggon")
    val sled_waxed = find("trollromance_toboggon_waxed")
    val sleds = listOf(sled, sled_waxed)
    val wax = find("trollromance_wax")
    val rare_flower = find("trollromance_rare_flower")
    val swamp_tar = find("swamp_tar")
    val bucket_wax = find("bucket_wax")
    val cake_tin = find("cake_tin")
    val iron_bar = find("iron_bar")
    val rope = find("rope")
    val logs = listOf(find("maple_logs"), find("yew_logs"))
    val uncut_diamond = find("uncut_diamond")
    val uncut_ruby = find("uncut_ruby")
    val uncut_emerald = find("uncut_emerald")
}

internal object TrSeqs : SeqReferences() {
    val waxing = find("trollromance_toboggan_waxing")
    val moving = find("trollromance_toboggan_moving")
    val crashing = find("trollromance_toboggan_crashing")
    val getup = find("trollromance_toboggan_getup")
}

internal object TrVarps : VarpReferences() {
    val quest = find("troll_love")
}
