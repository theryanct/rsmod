package org.rsmod.content.quests.shadowofthestorm

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseCraftingLvl
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.advanced.onWearposChange
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerQueue
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.RoomBeside
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.golem.GolemHooks
import org.rsmod.content.quests.golem.TheGolem.Companion.THE_GOLEM
import org.rsmod.content.skills.crafting.FurnaceHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.Hit
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Shadow of the Storm (OSRS Wiki). Progress is the cache varbit `agrith_quest` with Quest Helper's
 * values (ShadowOfTheStorm 0..124, complete 125):
 * - 0 Father Reen outside Al Kharid bank starts it (needs Demon Slayer + The Golem, 30 Crafting);
 * - 10 Father Badden in Uzer: "How can I do that?" -> 20;
 * - 20 dye Silverlight black (a black mushroom or black mushroom ink on it), take the strange
 *   implement from the ruin, and join Evil Dave's group wearing three black items -> 30;
 * - 30 Denath: "What do I have to do?" -> 40 (rolls the incantation, `agrith_incantation_1..5`, in
 *   the TOME's order; Denath recites it reversed);
 * - 40 Jennifer gives the sigil mould; Matthew about Josef -> 50; the clay golem about last night ->
 *   60 (rolls which kiln, `agrith_kiln` 0..3, holds the book; only at 60 can kilns be looked in);
 * - Matthew with the book (and a dyed Silverlight) -> 70; Matthew again -> 80 (Denath calls the
 *   ritual); chant Denath's incantation from the circle -> 90: Denath was Agrith-Naar, the ritual
 *   sent him home; Denath's sigil drops, Evil Dave flees to the passage (`agrith_convinced_dave` 1);
 * - leaving the throne room the first time -> 100: Tanya is killed by ghosts, her sigil drops;
 * - recruit four (each needs a sigil): Evil Dave (gives Eric's sigil; convinced_dave 2), Badden
 *   (`agrith_badden_uzer` 2), Reen (`agrith_reen_uzer` 2), and the clay golem (`agrith_convinced_golem`
 *   1 refuses, 2 reprogrammed with the strange implement, 3 joined); Matthew -> 110;
 * - chant the TOME's incantation from the second circle -> 120: Agrith-Naar is summoned (Matthew
 *   dies); the final blow must be Silverlight -> 124: the sword becomes Darklight;
 * - unequip Darklight -> the skill choice (10,000 xp in a combat skill but Prayer) -> 125.
 *
 * Simplified (authored): the throne-room cast are the player's own temp spawns, rebuilt from the
 * saved state whenever the player enters the room or logs in there (no instance, no walking
 * cutscenes); the sandstorm and the falling rubble are not played; the clay golem stays in Uzer's
 * square as well (The Golem's `golem_clay` is left alone).
 */
class ShadowOfTheStorm
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val spawns: TempSpawns,
    private val xpMods: XpModifiers,
    private val random: GameRandom,
    private val golemHooks: GolemHooks,
    private val fight: QuestBossFight,
    private val playerList: PlayerList,
    private val room: RoomBeside,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(ShadowOfTheStorm::class.java, "shadow_of_the_storm") }
    private val speakers by lazy {
        mapOf(
            "Father Reen" to npcTypes[SotsNpcs.reen],
            "Father Badden" to npcTypes[SotsNpcs.badden],
            "Evil Dave" to npcTypes[SotsNpcs.dave],
            "Denath" to npcTypes[SotsNpcs.denath],
            "Matthew" to npcTypes[SotsNpcs.matthew],
            "Jennifer" to npcTypes[SotsNpcs.jennifer],
            "Patrick" to npcTypes[SotsNpcs.patrick],
            "Eric" to npcTypes[SotsNpcs.eric],
            "Tanya" to npcTypes[SotsNpcs.tanya],
            "Clay golem" to npcTypes[SotsNpcs.golem],
            "Agrith Naar" to npcTypes[SotsNpcs.agrith_naar],
        )
    }

    /** Players finishing through the real ending (the skill choice already paid the xp). */
    private val finishing = HashSet<Int>() // transient: only set during one completeQuest call

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, SotsNpcs.reen, SHADOW_OF_THE_STORM, wants = { true }) { talkReen(it) }
            register(npcTypes, SotsNpcs.badden, SHADOW_OF_THE_STORM, wants = { true }) {
                talkBadden(it)
            }
            register(npcTypes, SotsNpcs.dave, SHADOW_OF_THE_STORM, wants = { true }) {
                talkDave(it)
            }
            register(npcTypes, SotsNpcs.denath, SHADOW_OF_THE_STORM, wants = { true }) {
                talkDenath(it)
            }
            register(npcTypes, SotsNpcs.matthew, SHADOW_OF_THE_STORM, wants = { true }) {
                talkMatthew(it)
            }
            register(npcTypes, SotsNpcs.jennifer, SHADOW_OF_THE_STORM, wants = { true }) {
                talkJennifer(it)
            }
            register(npcTypes, SotsNpcs.patrick, SHADOW_OF_THE_STORM, wants = { true }) {
                talkPatrick(it)
            }
            register(npcTypes, SotsNpcs.eric, SHADOW_OF_THE_STORM, wants = { true }) { talkEric(it) }
            register(npcTypes, SotsNpcs.tanya, SHADOW_OF_THE_STORM, wants = { true }) {
                talkTanya(it)
            }
            register(npcTypes, SotsNpcs.golem_throneroom, SHADOW_OF_THE_STORM, wants = { true }) {
                talkGolemInside(it)
            }
            // The Uzer golem is The Golem's too: only while this quest has something to say.
            for (golem in SotsNpcs.uzer_golems) {
                register(npcTypes, golem, SHADOW_OF_THE_STORM, wants = { state in STARTED until COMPLETE }) { talkGolem(it) }
            }
        }
        golemHooks.implementOnGolem = { npc -> reprogramGolem(npc) }
        golemHooks.enteredThroneRoom = { enteredThroneRoom() }
        golemHooks.leftThroneRoom = { leftThroneRoom() }
        FurnaceHooks.register { access, used -> access.smeltSigil(used) }
        // Handing a sigil over is the same as talking to them about the ritual.
        onOpNpcU(SotsNpcs.reen, SotsObjs.sigil) { talkReen(it.npc) }
        onOpNpcU(SotsNpcs.badden, SotsObjs.sigil) { talkBadden(it.npc) }
        for (golem in SotsNpcs.uzer_golems) onOpNpcU(golem, SotsObjs.sigil) { talkGolem(it.npc) }
        onOpHeldU(SotsObjs.mushroom, SotsObjs.silverlight) { dyeSilverlight(SotsObjs.mushroom) }
        onOpHeldU(SotsObjs.ink, SotsObjs.silverlight) { dyeSilverlight(SotsObjs.ink) }
        onOpHeldU(SotsObjs.ink, SotsObjs.desert_shirt) { dyeClothing(SotsObjs.desert_shirt, SotsObjs.desert_shirt_dyed) }
        onOpHeldU(SotsObjs.ink, SotsObjs.desert_robe) { dyeClothing(SotsObjs.desert_robe, SotsObjs.desert_robe_dyed) }
        onHeldOpLabel(objTypes, SotsObjs.sigil, "Chant") { chant() }
        onHeldOpLabel(objTypes, SotsObjs.book, "Read") { readBook() }
        for (kiln in SotsLocs.kilns) {
            onLocOpLabel(locTypes, kiln, "Look-in") { lookInKiln(it.coords) }
        }
        fight.start(this, "agrith_naar", hooks = mapOf("grab" to ::grab), lastBlow = ::bySilverlight)
        onPlayerLogin { rebuildCast(player) }
        onWearposChange {
            if (objType.id == SotsObjs.darklight.id && player.questState(SHADOW_OF_THE_STORM) == KILLED) {
                player.strongQueue(SotsQueues.reward, 1)
            }
        }
        onPlayerQueue(SotsQueues.reward) { chooseReward() }
        QuestRewards.register(SHADOW_OF_THE_STORM) { grantRewards() }
        QuestRewards.keepItems(SHADOW_OF_THE_STORM)
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(SHADOW_OF_THE_STORM)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(SHADOW_OF_THE_STORM, value)

    private fun ProtectedAccess.varbit(type: VarBitType): Int = vars[type]

    private fun ProtectedAccess.setVarbit(type: VarBitType, value: Int) =
        VarPlayerIntMapSetter.set(player, type, value)

    private fun ProtectedAccess.inThroneRoom(): Boolean = player.coords.inThroneRoom()

    private fun CoordGrid.inThroneRoom(): Boolean = level == 2 && x in 2709..2731 && z in 4879..4919

    private fun ProtectedAccess.ownsSilverlight(): Boolean =
        carries(SotsObjs.silverlight) || carries(SotsObjs.silverlight_dyed) ||
            invTotal(worn, SotsObjs.silverlight) > 0 || invTotal(worn, SotsObjs.silverlight_dyed) > 0

    private fun ProtectedAccess.hasDyedSilverlight(): Boolean =
        carries(SotsObjs.silverlight_dyed) || invTotal(worn, SotsObjs.silverlight_dyed) > 0

    private fun ProtectedAccess.hasSigil(): Boolean = carries(SotsObjs.sigil)

    /** Black items worn (Quest Helper's darkItems list). */
    private fun ProtectedAccess.blackItemsWorn(): Int = SotsObjs.black_items.sumOf { invTotal(worn, it) }

    private fun ProtectedAccess.personalised(text: String): String =
        text.replace("{player}", player.displayName).replace("Snotra", player.displayName)

    /** The tome's incantation (varbits 1..5 in order); Denath recites it reversed. */
    private fun ProtectedAccess.tomeWords(): List<String> =
        SotsVarBits.incantation.map { WORDS[varbit(it).coerceIn(WORDS.indices)] }

    private fun ProtectedAccess.denathWords(): List<String> = tomeWords().reversed()

    /** Denath's lines name the Wiki's own words: this player's are his reversed tome order. */
    private fun ProtectedAccess.rewrite(text: String): String {
        var out = personalised(text)
        for (wiki in WIKI_INCANTATIONS) {
            if (out.contains(wiki)) out = out.replace(wiki, denathWords().joinToString(" "))
        }
        return out
    }

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        conditions: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
        actions: Map<String, suspend () -> Unit> = emptyMap(),
    ) {
        val hooks =
            SimpleQuestHooks(
                conditions = conditions,
                options = options,
                boxes = boxes,
                actions = actions,
                rewrites = { rewrite(it) },
            )
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /** Plays [nodes] (part of a section) as one conversation with [npc]. */
    private suspend fun ProtectedAccess.play(
        npc: Npc,
        nodes: List<QuestDialogue.Node>,
        conditions: Map<String, () -> Boolean> = emptyMap(),
    ) {
        val runner = QuestDialogueRunner(SimpleQuestHooks(conditions = conditions, rewrites = { rewrite(it) }), speakers)
        startDialogue(npc) { runner.run(this, nodes) }
    }

    /** As [play], for a cast member who may be gone (then the lines play without a head). */
    private suspend fun ProtectedAccess.playCast(
        npc: Npc?,
        nodes: List<QuestDialogue.Node>,
        conditions: Map<String, () -> Boolean>,
    ) {
        if (npc != null) return play(npc, nodes, conditions)
        val runner = QuestDialogueRunner(SimpleQuestHooks(conditions = conditions, rewrites = { rewrite(it) }), speakers)
        startDialogue { runner.run(this, nodes) }
    }

    /* Father Reen */

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.isQuestComplete(DEMON_SLAYER) && player.isQuestComplete(THE_GOLEM) &&
            player.baseCraftingLvl >= CRAFTING_LEVEL

    private suspend fun ProtectedAccess.talkReen(npc: Npc) {
        val lost = { !ownsSilverlight() }
        val handOver: suspend () -> Boolean = {
            if (!ownsSilverlight()) invAdd(inv, SotsObjs.silverlight, 1)
            false
        }
        when {
            state == 0 ->
                section(
                    npc,
                    "Starting off",
                    conditions = mapOf(STILL_HAS to { !lost() }, LOST to lost),
                    options = mapOf("Yes." to { start() }),
                    boxes = mapOf("Reen hands you a shining silver sword." to handOver),
                )
            state < JOINED -> {
                section(npc, "Talking to Father Reen again", conditions = mapOf(STILL_HAS to { !lost() }, LOST to lost))
                if (lost()) invAdd(inv, SotsObjs.silverlight, 1)
            }
            inThroneRoom() || state >= COMPLETE -> reenInside(npc)
            state < AFTER_RITUAL -> section(npc, "Talking to Father Reen at Uzer")
            state < SECOND_RITUAL && varbit(SotsVarBits.reen_uzer) < MOVED ->
                section(
                    npc,
                    "Talking to Father Reen",
                    conditions = mapOf(NO_SIGIL to { !hasSigil() }, SIGIL_FOR_HIM to { hasSigil() }),
                    options = mapOf("Oh, don't be so simple-minded!" to { recruit(SotsVarBits.reen_uzer) }),
                )
            else -> reenInside(npc)
        }
    }

    private suspend fun ProtectedAccess.reenInside(npc: Npc) {
        when {
            state < SECOND_RITUAL -> section(npc, "Talking to Father Reen inside the throne room")
            state == SECOND_RITUAL -> section(npc, "Father Reen")
            state == FIGHT -> section(npc, "Father Reen (2)")
            else -> section(npc, "Father Reen (3)")
        }
    }

    private fun ProtectedAccess.start() {
        if (state != 0) return
        if (!meetsRequirements()) {
            // Authored: the Wiki records no refusal (requirements: Demon Slayer, The Golem, 30 Crafting).
            mes("You need to have completed Demon Slayer and The Golem, and have 30 Crafting, to start this quest.")
            return
        }
        setState(STARTED)
        // Badden waits by the ruin (the cache shows agrith_badden_uzer from 1).
        setVarbit(SotsVarBits.badden_uzer, AT_UZER)
    }

    /** One of the four agrees and takes a sigil: they go to the throne room. */
    private fun ProtectedAccess.recruit(varbit: VarBitType) {
        if (!hasSigil()) return
        invDel(inv, SotsObjs.sigil, 1)
        setVarbit(varbit, MOVED)
    }

    /* Father Badden */

    private suspend fun ProtectedAccess.talkBadden(npc: Npc) {
        when {
            inThroneRoom() ->
                when {
                    state < SECOND_RITUAL -> section(npc, "Talking to Father Badden inside the throne room")
                    state == SECOND_RITUAL -> section(npc, "Father Badden (2)")
                    state == FIGHT -> section(npc, "Father Badden (3)")
                    else -> section(npc, "Father Badden (4)")
                }
            state >= COMPLETE -> section(npc, "Father Badden (4)")
            state <= STARTED ->
                section(
                    npc,
                    "Talking to Father Badden",
                    conditions = mapOf(STILL_HAS to { ownsSilverlight() }, LOST to { !ownsSilverlight() }),
                    options = mapOf("How can I do that?" to { if (state == STARTED) setState(INFILTRATE) }),
                    // (Badden only stands in Uzer once Reen sends the player: agrith_badden_uzer.)
                )
            state == INFILTRATE -> section(npc, "Talking to Father Badden again")
            state < ASKED_MATTHEW -> section(npc, "Reporting back to Father Badden")
            state < BOOK_SHOWN -> section(npc, "Father Badden")
            state < AFTER_RITUAL -> section(npc, "Talking to Father Badden (2)")
            varbit(SotsVarBits.badden_uzer) < MOVED -> {
                val had = hasSigil()
                section(npc, "Talking to Father Badden (3)", conditions = mapOf(NO_SIGIL to { !had }, SIGIL_FOR_HIM to { had }))
                if (had) recruit(SotsVarBits.badden_uzer)
            }
            else -> section(npc, "Talking to Father Badden inside the throne room")
        }
    }

    /* Evil Dave */

    private suspend fun ProtectedAccess.talkDave(npc: Npc) {
        when {
            state >= COMPLETE -> section(npc, "Evil Dave (4)")
            state <= STARTED -> section(npc, "Talking to Evil Dave")
            state == INFILTRATE -> infiltrate(npc)
            state < RITUAL && !inThroneRoom() -> section(npc, "Evil Dave")
            state == RITUAL -> section(npc, "Talking to Evil Dave (2)")
            varbit(SotsVarBits.convinced_dave) < MOVED && !inThroneRoom() ->
                section(
                    npc,
                    "Talking to Evil Dave (3)",
                    options = mapOf("You've got to get back to the throne room!" to { daveReturns() }),
                    actions = END_ON_OTHER,
                )
            state < SECOND_RITUAL -> section(npc, "Talking to Evil Dave inside the throne room")
            state == SECOND_RITUAL -> section(npc, "Evil Dave (2)")
            state == FIGHT -> section(npc, "Evil Dave (3)")
            else -> section(npc, "Evil Dave (4)")
        }
    }

    private suspend fun ProtectedAccess.infiltrate(npc: Npc) {
        val black = blackItemsWorn() >= BLACK_ITEMS
        val dyed = hasDyedSilverlight()
        var joined = false
        section(
            npc,
            "Infiltrating the wizards",
            conditions =
                mapOf(
                    "While not wearing enough black items:" to { !black },
                    "While wearing 3 black items but Silverlight is undyed:" to { black && !dyed },
                    "While wearing 3 black items and having dyed Silverlight:" to { black && dyed },
                ),
            options = mapOf("What do I have to do?" to { learnIncantation() }),
            boxes =
                mapOf(
                    "Evil Dave escorts you into the demonic throne room." to {
                        joined = true
                        if (state == INFILTRATE) setState(JOINED)
                        // Reen follows to Uzer (agrith_reen_uzer 1).
                        setVarbit(SotsVarBits.reen_uzer, AT_UZER)
                        telejump(THRONE_ARRIVAL)
                        rebuildCast(player)
                        false
                    }
                ),
        )
        if (joined) rebuildCast(player)
    }

    private fun ProtectedAccess.daveReturns() {
        setVarbit(SotsVarBits.convinced_dave, MOVED)
        invAdd(inv, SotsObjs.sigil, 1) // "You'd better take this then. It was Eric's sigil."
    }

    /* The dark wizards */

    private suspend fun ProtectedAccess.talkDenath(npc: Npc) {
        when (state) {
            JOINED -> {
                play(npc, dialogue.branch("Infiltrating the wizards", "What do I have to do?"))
                learnIncantation()
            }
            RITUAL -> section(npc, "Performing the ritual")
            else -> section(npc, "Denath") // He only stands in the throne room at 30-80.
        }
    }

    /** Denath's "What do I have to do?": he gives the incantation (rolled once). */
    private fun ProtectedAccess.learnIncantation() {
        if (state != JOINED) return
        val order = random.ambient().shuffled(WORDS.indices)
        for ((slot, varbit) in SotsVarBits.incantation.withIndex()) setVarbit(varbit, order[slot])
        setState(TASKS)
    }

    private suspend fun ProtectedAccess.talkMatthew(npc: Npc) {
        when {
            state >= FIGHT -> section(npc, "Matthew (2)") // (Agrith-Naar kills him at 120.)
            state < ASKED_MATTHEW ->
                section(
                    npc,
                    "Matthew",
                    options = mapOf("Do you know what happened to Josef?" to { if (state == TASKS) setState(ASKED_MATTHEW) }),
                )
            state < BOOK_SHOWN -> {
                val book = carries(SotsObjs.book)
                val dyed = hasDyedSilverlight()
                section(
                    npc,
                    "Returning to Matthew",
                    conditions =
                        mapOf(
                            "Without the book in your inventory:" to { !book },
                            "With the book in your inventory:" to { book },
                            "Without a dyed Silverlight in your inventory:" to { !dyed },
                            "With a dyed Silverlight in your inventory:" to { dyed },
                        ),
                )
                if (book && dyed && state < BOOK_SHOWN) setState(BOOK_SHOWN)
            }
            state == BOOK_SHOWN -> {
                section(npc, "Talking to Matthew again after showing him the book")
                setState(RITUAL)
                rebuildCast(player)
                section(spawns.active(player, "denath"), "Performing the ritual")
            }
            state == RITUAL -> section(npc, "Talking to Matthew")
            // Just after the backwards ritual, before the walk out (Transcript, l.571).
            state == AFTER_RITUAL -> section(npc, "Talking to Matthew (2)", actions = END_ON_OTHER)
            state < SECOND_RITUAL -> {
                val golemLeft = if (varbit(SotsVarBits.convinced_golem) < GOLEM_JOINED) 1 else 0
                val left = MOVED_VARS.count { varbit(it) < MOVED } + golemLeft
                if (left > 0) {
                    section(
                        npc,
                        "Talking to Matthew again",
                        conditions =
                            mapOf(
                                "Four people left" to { left == 4 },
                                "Three people left" to { left == 3 },
                                "Two people left" to { left == 2 },
                                "One person left" to { left == 1 },
                            ),
                    )
                    return
                }
                val sigil = hasSigil()
                val sword = ownsSilverlight()
                section(
                    npc,
                    "Summoning Agrith-Naar",
                    conditions =
                        mapOf(
                            NO_SIGIL to { !sigil },
                            "With a demonic sigil but without Silverlight:" to { sigil && !sword },
                            "With a demonic sigil and Silverlight:" to { sigil && sword },
                        ),
                    options = mapOf("Yes." to { if (sigil && sword) {
                                setState(SECOND_RITUAL)
                                rebuildCast(player)
                            } }),
                )
            }
            else -> section(npc, "Matthew (2)")
        }
    }

    private suspend fun ProtectedAccess.talkJennifer(npc: Npc) {
        when {
            state < RITUAL -> {
                var asked = false
                val has = carries(SotsObjs.mould)
                val space = inv.freeSpace() > 0
                section(
                    npc,
                    "Jennifer",
                    conditions =
                        mapOf(
                            "Without already having it and while having free inventory space:" to { !has && space },
                            "Without already having it or free inventory space:" to { !has && !space },
                            "While already having the sigil mould:" to { has },
                        ),
                    options = mapOf("Do you have the demonic sigil mould?" to { asked = true }),
                )
                if (asked && !has && space) invAdd(inv, SotsObjs.mould, 1)
            }
            state == RITUAL -> section(npc, "Talking to Jennifer")
            state < SECOND_RITUAL -> section(npc, "Talking to Jennifer (2)")
            state == SECOND_RITUAL -> section(npc, "Jennifer (2)")
            state == FIGHT -> section(npc, "Jennifer (3)")
            else -> section(npc, "Jennifer (4)")
        }
    }

    private suspend fun ProtectedAccess.talkPatrick(npc: Npc) {
        val gems = varbit(SotsVarBits.throne_gems) != 0
        when {
            state < RITUAL ->
                section(npc, "Patrick", conditions = mapOf("If the gems haven't yet been taken from the throne:" to { !gems }))
            state == RITUAL -> section(npc, "Talking to Patrick")
            state < SECOND_RITUAL -> section(npc, "Talking to Patrick (2)")
            state == SECOND_RITUAL -> section(npc, "Patrick (2)")
            state == FIGHT -> section(npc, "Patrick (3)")
            else -> section(npc, "Patrick (4)")
        }
    }

    private suspend fun ProtectedAccess.talkEric(npc: Npc) {
        if (state == RITUAL) section(npc, "Talking to Eric") else section(npc, "Eric")
    }

    private suspend fun ProtectedAccess.talkTanya(npc: Npc) {
        if (state == RITUAL) section(npc, "Talking to Tanya") else section(npc, "Tanya")
    }

    /* The clay golem */

    private suspend fun ProtectedAccess.talkGolem(npc: Npc) {
        val recruiting = state in AFTER_RITUAL until SECOND_RITUAL && varbit(SotsVarBits.convinced_golem) < GOLEM_JOINED
        if (state !in ASKED_MATTHEW until BOOK_SHOWN && !recruiting) {
            section(npc, "Talking to the clay golem")
            return
        }
        if (state < BOOK_SHOWN) {
            section(
                npc,
                "Clay golem",
                options =
                    mapOf(
                        "Did you see anything happen last night?" to {
                            if (state == ASKED_MATTHEW) {
                                setVarbit(SotsVarBits.kiln, random.of(0, KILNS.size - 1))
                                setState(ASKED_GOLEM)
                            }
                        }
                    ),
            )
            return
        }
        when (varbit(SotsVarBits.convinced_golem)) {
            0 ->
                section(
                    npc,
                    "Talking to the clay golem (2)",
                    options = mapOf("I could just reprogram you again." to { setVarbit(SotsVarBits.convinced_golem, GOLEM_REFUSED) }),
                    actions = END_ON_OTHER,
                )
            GOLEM_REFUSED -> section(npc, "Talking to the clay golem (2)", actions = END_ON_OTHER)
            else -> {
                // The transcript records the conversation twice; the second copy carries the branches.
                val nodes = dialogue.section("Talking to the golem after reprogramming").drop(GOLEM_REPEAT)
                val had = hasSigil()
                play(npc, nodes, mapOf("While having a demonic sigil:" to { had }, "Without a demonic sigil:" to { !had }))
                if (had) {
                    invDel(inv, SotsObjs.sigil, 1)
                    setVarbit(SotsVarBits.convinced_golem, GOLEM_JOINED)
                }
            }
        }
    }

    /** The strange implement on the golem, once it has refused to enter the portal. */
    private suspend fun ProtectedAccess.reprogramGolem(npc: Npc): Boolean {
        if (state !in AFTER_RITUAL until SECOND_RITUAL) return false
        if (varbit(SotsVarBits.convinced_golem) != GOLEM_REFUSED) return false
        section(npc, "Reprogramming the golem")
        setVarbit(SotsVarBits.convinced_golem, GOLEM_REPROGRAMMED)
        return true
    }

    private suspend fun ProtectedAccess.talkGolemInside(npc: Npc) {
        when (state) {
            SECOND_RITUAL -> section(npc, "Clay golem (2)")
            FIGHT -> section(npc, "Clay golem (3)")
            in KILLED..COMPLETE -> section(npc, "Clay golem (4)")
            else -> section(npc, "Talking to the golem inside the throne room")
        }
    }

    /* Items */

    private suspend fun ProtectedAccess.dyeSilverlight(dye: ObjType) {
        if (state < INFILTRATE) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, dye, 1)
        invReplace(inv, SotsObjs.silverlight, 1, SotsObjs.silverlight_dyed)
        // Transcript "Dyeing Silverlight black": its first box is The Golem's pick (already shown).
        section(null, "Dyeing Silverlight black", boxes = mapOf("You pick a mushroom." to { true }))
    }

    private fun ProtectedAccess.dyeClothing(from: ObjType, to: ObjType) {
        invDel(inv, SotsObjs.ink, 1)
        invReplace(inv, from, 1, to)
        mes("You dye the clothing black.") // Authored (the Wiki records no message).
    }

    private fun ProtectedAccess.smeltSigil(used: ObjType): Boolean {
        if (used.id != SotsObjs.silver_bar.id || !carries(SotsObjs.mould)) return false
        if (state !in TASKS until FIGHT) return false
        // Wiki "Demonic sigil": 30 Crafting, 50 xp.
        if (player.baseCraftingLvl < CRAFTING_LEVEL) {
            mes("You need a Crafting level of 30 to make a demonic sigil.") // Authored.
            return true
        }
        invReplace(inv, SotsObjs.silver_bar, 1, SotsObjs.sigil)
        statAdvance(stats.crafting, SIGIL_XP * xpMods.get(player, stats.crafting))
        mes("You make a demonic sigil.") // Authored.
        return true
    }

    private suspend fun ProtectedAccess.readBook() {
        val words = tomeWords().joinToString(" ")
        startDialogue {
            for (page in TOME_PAGES) mesbox(page.replace(TOME_WORDS, "'$words'"))
        }
    }

    private suspend fun ProtectedAccess.lookInKiln(at: CoordGrid) {
        val index = KILNS.indices.minByOrNull { KILNS[it].chebyshev(at) } ?: return
        val correct = index == varbit(SotsVarBits.kiln)
        val has = carries(SotsObjs.book)
        val incorrect = "Searching the incorrect kiln:"
        val found = "Searching the correct kiln:"
        val already = "Searching the correct kiln while already having the book:"
        section(
            null,
            "Searching kilns",
            conditions = mapOf(incorrect to { !correct }, found to { correct && !has }, already to { correct && has }),
        )
        if (correct && !has) invAdd(inv, SotsObjs.book, 1)
    }

    private fun CoordGrid.chebyshev(other: CoordGrid): Int = maxOf(kotlin.math.abs(x - other.x), kotlin.math.abs(z - other.z))

    /* The rituals */

    private suspend fun ProtectedAccess.chant() {
        val first = state == RITUAL && player.coords == FIRST_CIRCLE
        val second = state == SECOND_RITUAL && player.coords == SECOND_CIRCLE
        if (!first && !second) {
            mes("Nothing interesting happens.") // Authored.
            return
        }
        if (first) {
            // Never return silently: a missing Denath is logged (the incantation still runs).
            val denath = spawns.active(player, "denath")
            if (denath != null) {
                startDialogue(denath) { chatNpcNoAnim(personalised("{player} will lead us in the incantation.")) }
            } else {
                castLogger.warn { "SotS chant: no Denath (state=$state coords=${player.coords} inThroneRoom=${player.coords.inThroneRoom()})" }
            }
        }
        val spoken = ArrayList<String>()
        repeat(WORDS.size) {
            var word = ""
            startDialogue {
                word =
                    choice5(WORDS[0], WORDS[0], WORDS[1], WORDS[1], WORDS[2], WORDS[2], WORDS[3], WORDS[3], WORDS[4], WORDS[4], title = "Select a word.")
            }
            spoken += word
        }
        startDialogue {
            for ((i, word) in spoken.withIndex()) {
                val end = if (i == spoken.lastIndex) "!" else "..."
                chatPlayerNoAnim("$word$end")
                mesbox("$word$end") // The Wiki's "[Everyone]" line: the whole circle repeats it.
            }
        }
        if (first) {
            val right = spoken == denathWords()
            val group = condGroup("Getting in place")
            playCast(
                spawns.active(player, "denath"),
                group,
                mapOf("If you got the incantation wrong:" to { !right }, "If you got the incantation correct:" to { right }),
            )
            if (right) firstRitualDone()
        } else {
            val right = spoken == tomeWords()
            val group = condGroup("In position")
            playCast(
                spawns.active(player, "matthew"),
                group,
                mapOf("If you did the incantation backwards:" to { !right }, "If you got the incantation correct:" to { right }),
            )
            if (right) summon()
        }
    }

    private fun condGroup(title: String): List<QuestDialogue.Node> =
        dialogue.section(title).filterIsInstance<QuestDialogue.Node.Cond>()

    private fun ProtectedAccess.firstRitualDone() {
        if (state != RITUAL) return
        setState(AFTER_RITUAL)
        // Evil Dave runs off and hides in the passage (agrith_dave_in_passage shows at 1).
        setVarbit(SotsVarBits.convinced_dave, AT_UZER)
        // "TAKE THE DEMONIC SIGIL DENATH DROPPED ON THE FLOOR" (Wiki quick guide).
        objRepo.add(SotsObjs.sigil, FIRST_CIRCLE, SIGIL_TICKS, player)
        rebuildCast(player)
    }

    private fun ProtectedAccess.summon() {
        if (state != SECOND_RITUAL) return
        setState(FIGHT)
        rebuildCast(player)
    }

    /** With Silverlight (dyed or not) in hand, next to him; whatever deals the blow. Poison counts for whoever he fights. */
    private fun bySilverlight(npc: Npc, hit: Hit): Boolean {
        val player = if (hit.isFromPlayer) hit.resolvePlayerSource(playerList) else (npc.interaction as? InteractionPlayer)?.target
        if (player == null || !NpcAttackChoosers.meleeReach(npc, player)) return false
        return SotsObjs.silverlight_dyed in player.worn || SotsObjs.silverlight in player.worn
    }

    /** Telekinetic Grab: the player lands next to him. */
    private fun grab(npc: Npc, target: Player) {
        room.nextTo(npc.coords, npc.visType.size, from = target.coords)?.let { PathingEntityCommon.telejump(target, collision, it) }
    }

    private fun naarKilled(player: Player) {
        if (player.questState(SHADOW_OF_THE_STORM) != FIGHT) return
        player.setQuestState(SHADOW_OF_THE_STORM, KILLED)
        objRepo.add(SotsObjs.vile_ashes, CAST_NAAR.at, DROP_TICKS, receiver = player)
        // "Agrith-Naar's blood has fused with the blade": the sword becomes Darklight.
        val worn = player.worn
        val slot = worn.objs.indexOfFirst { it.isType(SotsObjs.silverlight_dyed) || it.isType(SotsObjs.silverlight) }
        if (slot >= 0) {
            worn[slot] = InvObj(SotsObjs.darklight)
        } else {
            val inv = player.inv
            val held = inv.objs.indexOfFirst { it.isType(SotsObjs.silverlight_dyed) || it.isType(SotsObjs.silverlight) }
            if (held >= 0) inv[held] = InvObj(SotsObjs.darklight)
        }
        rebuildCast(player)
    }

    /** Unequipping Darklight: the power flows into a combat skill (Quest Helper step 124). */
    private suspend fun ProtectedAccess.chooseReward() {
        if (state != KILLED) return
        var skill = stats.attack
        val options: Map<String, suspend () -> Unit> =
            mapOf(
                "* Strength *" to { skill = stats.strength },
                "* Attack *" to { skill = stats.attack },
                "* Defence *" to { skill = stats.defence },
                "* Hitpoints *" to { skill = stats.hitpoints },
                "* Magic *" to { skill = stats.magic },
                "* Ranged *" to { skill = stats.ranged },
            )
        section(null, "Killing Agrith-Naar", options = options)
        statAdvance(skill, REWARD_XP * xpMods.get(player, skill))
        finishing += player.ownerKeyOrUid()
        try {
            completeQuest(SHADOW_OF_THE_STORM)
        } finally {
            finishing -= player.ownerKeyOrUid()
        }
    }

    private fun Player.ownerKeyOrUid(): Int = uid.packed

    /** Completion grant: Darklight in place of Silverlight; `::questcomplete` also gets the xp. */
    private fun ProtectedAccess.grantRewards() {
        if (player.ownerKeyOrUid() in finishing) return
        statAdvance(stats.attack, REWARD_XP * xpMods.get(player, stats.attack))
        val owns = invTotal(inv, SotsObjs.darklight) + invTotal(worn, SotsObjs.darklight) + invTotal(bank, SotsObjs.darklight)
        if (owns > 0) return
        when {
            carries(SotsObjs.silverlight_dyed) -> invReplace(inv, SotsObjs.silverlight_dyed, 1, SotsObjs.darklight)
            carries(SotsObjs.silverlight) -> invReplace(inv, SotsObjs.silverlight, 1, SotsObjs.darklight)
            else -> invAdd(inv, SotsObjs.darklight, 1)
        }
    }

    /* The throne room */

    private suspend fun ProtectedAccess.enteredThroneRoom() {
        if (state !in JOINED until COMPLETE) return
        rebuildCast(player)
        if (state == OUTSIDE) section(spawns.active(player, "patrick"), "Re-entering the portal")
    }

    private suspend fun ProtectedAccess.leftThroneRoom() {
        if (state !in JOINED until COMPLETE) return
        if (state == AFTER_RITUAL) {
            setState(OUTSIDE)
            section(null, "Walking out of the portal")
            // Tanya's sigil lies where she fell (Wiki quick guide: "take Tanya's sigil").
            objRepo.add(SotsObjs.sigil, player.coords, SIGIL_TICKS, player)
        }
        despawnCast(player)
    }

    /** The throne-room npcs this state shows (each a temp spawn at its tile). */
    private fun castFor(player: Player): List<Pair<String, CastSpot>> {
        val state = player.questState(SHADOW_OF_THE_STORM)
        val recruited = { v: VarBitType -> player.vars[v] >= MOVED }
        val golemIn = player.vars[SotsVarBits.convinced_golem] >= GOLEM_JOINED
        return buildList {
            when {
                state in JOINED..RITUAL -> {
                    add("denath" to CAST_DENATH)
                    add("eric" to CAST_ERIC)
                    add("tanya" to CAST_TANYA)
                    if (state == RITUAL) add("dave" to CAST_DAVE)
                }
                state == AFTER_RITUAL -> add("tanya" to CAST_TANYA)
            }
            if (state in JOINED until FIGHT) add("matthew" to CAST_MATTHEW)
            if (state in JOINED until COMPLETE) {
                add("jennifer" to CAST_JENNIFER)
                add("patrick" to CAST_PATRICK)
            }
            if (state in AFTER_RITUAL until COMPLETE) {
                if (recruited(SotsVarBits.convinced_dave)) add("dave" to CAST_DAVE)
                if (recruited(SotsVarBits.badden_uzer)) add("badden" to CAST_BADDEN)
                if (recruited(SotsVarBits.reen_uzer)) add("reen" to CAST_REEN)
                if (golemIn) add("golem" to CAST_GOLEM)
            }
            if (state == FIGHT) add("agrith_naar" to CAST_NAAR)
        }
    }

    private fun rebuildCast(player: Player) {
        if (!player.coords.inThroneRoom()) {
            castLogger.warn { "SotS cast not rebuilt: ${player.coords} is outside the throne room" }
            return
        }
        val wanted = castFor(player).toMap()
        for (key in CAST_KEYS) if (key !in wanted) spawns.despawn(player, key)
        for ((key, spot) in wanted) {
            val attack = key == "agrith_naar"
            spawns.spawn(
                player,
                key,
                spot.type(),
                spot.at,
                CAST_TICKS,
                attack = attack,
                onKilled = { if (attack) naarKilled(it) },
            )
        }
    }

    private fun despawnCast(player: Player) {
        for (key in CAST_KEYS) spawns.despawn(player, key)
    }

    private class CastSpot(val type: () -> NpcType, val at: CoordGrid)

    companion object {
        /** Their menus' answers all end in `other` (back to the same menu): end the talk instead. */
        private val END_ON_OTHER: Map<String, suspend () -> Unit> = mapOf("other" to {})

        private const val STARTED = 10
        private const val INFILTRATE = 20
        private const val JOINED = 30
        private const val TASKS = 40
        private const val ASKED_MATTHEW = 50
        private const val ASKED_GOLEM = 60
        private const val BOOK_SHOWN = 70
        private const val RITUAL = 80
        private const val AFTER_RITUAL = 90
        private const val OUTSIDE = 100
        private const val SECOND_RITUAL = 110
        internal const val FIGHT = 120
        internal const val KILLED = 124
        private const val COMPLETE = 125

        /** agrith_badden_uzer / agrith_reen_uzer / agrith_convinced_dave: 1 in Uzer, 2 joined. */
        private const val AT_UZER = 1
        private const val MOVED = 2
        private const val GOLEM_REFUSED = 1
        private const val GOLEM_REPROGRAMMED = 2
        private const val GOLEM_JOINED = 3
        /** Nodes of the golem's first (repeated) copy of "Talking to the golem after reprogramming". */
        private const val GOLEM_REPEAT = 8

        private const val BLACK_ITEMS = 3
        private const val CRAFTING_LEVEL = 30
        private const val SIGIL_XP = 50.0
        private const val REWARD_XP = 10_000.0
        private const val SIGIL_TICKS = 300
        private const val CAST_TICKS = 6_000
        private const val DROP_TICKS = 200

        private const val STILL_HAS = "If the player still has Silverlight:"
        private const val LOST = "If the player lost Silverlight:"
        private const val NO_SIGIL = "Without a demonic sigil:"
        private const val SIGIL_FOR_HIM = "While having a demonic sigil for him:"

        /** Quest Helper IncantationStep WORDS: the index is the varbit value. */
        private val WORDS = listOf("Caldar", "Nahudu", "Agrith-Naar", "Camerinthum", "Tarren")

        /** The incantation as the Wiki's transcript prints it (Denath's lines). */
        private val WIKI_INCANTATIONS =
            listOf("Nahudu Camerinthum Caldar Agrith-Naar Tarren", "Nahudu Camerinthum Caldar Agrith- Naar Tarren")

        private val MOVED_VARS by lazy {
            listOf(SotsVarBits.convinced_dave, SotsVarBits.badden_uzer, SotsVarBits.reen_uzer)
        }

        /** Quest Helper zones / map: the throne-room portal arrival (The Golem's) and circles. */
        private val THRONE_ARRIVAL = CoordGrid(2719, 4885, 2)
        private val FIRST_CIRCLE = CoordGrid(2718, 4902, 2)
        private val SECOND_CIRCLE = CoordGrid(2720, 4903, 2)

        /** The four kilns (map), in agrith_kiln order. */
        private val KILNS =
            listOf(CoordGrid(3467, 3123, 0), CoordGrid(3478, 3082, 0), CoordGrid(3472, 3092, 0), CoordGrid(3500, 3084, 0))

        // Quest Helper's npc tiles for Denath/Matthew/Jennifer; the rest stand around the circle (authored).
        private val CAST_DENATH = CastSpot({ SotsNpcs.denath }, CoordGrid(2720, 4912, 2))
        private val CAST_MATTHEW = CastSpot({ SotsNpcs.matthew }, CoordGrid(2727, 4897, 2))
        private val CAST_JENNIFER = CastSpot({ SotsNpcs.jennifer }, CoordGrid(2723, 4901, 2))
        private val CAST_PATRICK = CastSpot({ SotsNpcs.patrick }, CoordGrid(2716, 4900, 2))
        private val CAST_ERIC = CastSpot({ SotsNpcs.eric }, CoordGrid(2717, 4906, 2))
        private val CAST_TANYA = CastSpot({ SotsNpcs.tanya }, CoordGrid(2724, 4906, 2))
        private val CAST_DAVE = CastSpot({ SotsNpcs.dave }, CoordGrid(2721, 4908, 2))
        private val CAST_BADDEN = CastSpot({ SotsNpcs.badden }, CoordGrid(2715, 4904, 2))
        private val CAST_REEN = CastSpot({ SotsNpcs.reen }, CoordGrid(2726, 4904, 2))
        private val CAST_GOLEM = CastSpot({ SotsNpcs.golem_throneroom }, CoordGrid(2718, 4898, 2))
        private val CAST_NAAR = CastSpot({ SotsNpcs.agrith_naar }, CoordGrid(2720, 4908, 2))
        private val CAST_KEYS =
            listOf("denath", "matthew", "jennifer", "patrick", "eric", "tanya", "dave", "badden", "reen", "golem", "agrith_naar")

        /** Transcript:Demonic tome; its incantation line is this player's, in the tome's order. */
        private const val TOME_WORDS = "'[The reverse of the incantation given by Denath]'"
        private val TOME_PAGES =
            listOf(
                "I know that it is too late to prevent my execution, and I do not dispute the letter of the charges against me. I did read forbidden books, and I did perform unholy rituals forbidden by the Church of Saradomin.",
                "If Agrith-Naar were to be removed from his own dimension he would be unable to work his magic on the world, and so I came to believe that summoning him would not be an evil act, but a good one.",
                TOME_WORDS,
                "The ritual was a success, and the great demon Agrith-Naar appeared before us. We had prepared a magical cage, and with difficulty we imprisoned the demon.",
                "[The last pages of the book have been torn out]",
            )

        val SHADOW_OF_THE_STORM =
            QuestDef(
                name = "Shadow of the Storm",
                varbit = { SotsVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "10,000 experience in any combat skill other than Prayer",
                        "Darklight",
                        "Six cut gems (if not taken in The Golem)",
                    ),
                scrollObj = { SotsObjs.darklight },
                listRow = "quest_shadowofthestorm",
            )
    }
}

internal object SotsNpcs : NpcReferences() {
    val reen = find("agrith_reen")
    val badden = find("agrith_badden")
    val dave = find("agrith_dave")
    val denath = find("agrith_denath")
    val matthew = find("agrith_matthew")
    val jennifer = find("agrith_jennifer")
    val patrick = find("agrith_patrick")
    val eric = find("agrith_eric")
    val tanya = find("agrith_tanya")
    val golem = find("golem_fixed_golem")
    val golem_throneroom = find("agrith_golem_throneroom")
    val agrith_naar = find("agrith_naar")
    /** The Uzer golem after The Golem (the multinpc golem_golem shows it; The Golem binds the base). */
    /**
     * Every face of the Uzer golem multinpc (golem_clay picks it): SotS must not depend on The
     * Golem's clay count (a save from before CompletionVar existed may hold under 4).
     */
    val uzer_golems = listOf(find("golem_broken_golem"), find("golem_partially_broken_golem"), golem)
}

/** Wiki: he "remains in the same position throughout the fight". */
internal object NaarNpcEditor : NpcEditor() {
    init {
        edit(SotsNpcs.agrith_naar) {
            wanderRange = 0
            moveRestrict = nomove
        }
    }
}

internal object SotsObjs : ObjReferences() {
    val silverlight = find("silverlight")
    val silverlight_dyed = find("agrith_silverlight_dyed")
    val darklight = find("darklight")
    val mushroom = find("golem_mushroom")
    val ink = find("golem_ink")
    val desert_shirt = find("desert_shirt")
    val desert_robe = find("desert_robe")
    val desert_shirt_dyed = find("agrith_desert_shirt_dyed")
    val desert_robe_dyed = find("agrith_desert_robe_dyed")
    val mould = find("agrith_sigil_mould")
    val sigil = find("agrith_sigil")
    val book = find("agrith_book")
    val silver_bar = find("silver_bar")
    val vile_ashes = find("vile_ashes")

    /** Quest Helper ShadowOfTheStorm darkItems (Evil Dave's "evil" clothing). */
    val black_items =
        listOf(
            desert_shirt_dyed,
            desert_robe_dyed,
            find("black_chainbody"),
            find("black_platebody"),
            find("black_platelegs"),
            find("black_full_helm"),
            find("black_med_helm"),
            find("hundred_gauntlets_level_5"),
            find("mystic_hat_dark"),
            find("mystic_robe_top_dark"),
            find("mystic_robe_bottom_dark"),
            find("secret_ghost_hat"),
            find("secret_ghost_top"),
            find("secret_ghost_bottom"),
            find("secret_ghost_gloves"),
            find("secret_ghost_boots"),
            find("secret_ghost_cloak"),
            find("antisanta_mask"),
            find("antisanta_jacket"),
            find("antisanta_pants"),
            find("antisanta_gloves"),
            find("antisanta_boots"),
            find("blackwizhat"),
            find("black_cape"),
            find("black_partyhat"),
            find("halloweenmask_black"),
            find("dragonmask_black"),
            find("black_dragonhide_body"),
            find("black_dragonhide_chaps"),
            find("black_dragon_vambraces"),
            find("black_robe"),
            find("blackrobetop"),
            find("blackrobebottom"),
            find("priest_gown"),
            find("priest_robe"),
            find("black_demon_mask"),
            find("black_unicorn_mask"),
            find("graceful_hood_hallowed"),
            find("graceful_top_hallowed"),
            find("graceful_legs_hallowed"),
            find("graceful_gloves_hallowed"),
            find("graceful_boots_hallowed"),
            find("graceful_cape_hallowed"),
        )
}

internal object SotsLocs : LocReferences() {
    /** The kilns' "Look-in" children (agrith_kiln_1..4 at quest 60; 3 and 4 share one). */
    val kilns =
        listOf(find("golem_kiln_smashed1_lookin"), find("golem_kiln_smashed2_lookin"), find("golem_kiln_smashed3_lookin"))
}

internal object SotsVarBits : VarBitReferences() {
    val quest = find("agrith_quest")
    val incantation =
        listOf(
            find("agrith_incantation_1"),
            find("agrith_incantation_2"),
            find("agrith_incantation_3"),
            find("agrith_incantation_4"),
            find("agrith_incantation_5"),
        )
    val kiln = find("agrith_kiln")
    val convinced_golem = find("agrith_convinced_golem")
    val convinced_dave = find("agrith_convinced_dave")
    val badden_uzer = find("agrith_badden_uzer")
    val reen_uzer = find("agrith_reen_uzer")
    val throne_gems = find("golem_throne_gems")
}

internal object SotsQueues : QueueReferences() {
    /** Custom (skilling overflow range, 65499): the Darklight reward after unequipping it. */
    val reward = find("agrith_reward")
}

private val castLogger = InlineLogger()
