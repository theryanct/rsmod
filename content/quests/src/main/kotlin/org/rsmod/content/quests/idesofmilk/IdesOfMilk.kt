package org.rsmod.content.quests.idesofmilk

import jakarta.inject.Inject
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.events.BossEntryOverrides
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Ides of Milk (OSRS Wiki). Quest varbit `cowquest` (bits 0-6 of `cowquest_main`), end state
 * 22; the stages are the real OSRS values (RuneLite Quest Helper):
 * - 3 Cassius (by the Lumbridge pond) wants the Groats' secrets: Gillie (`cowquest_gillie_
 *   information`) and Seth (`cowquest_seth_information`); 4 both told, Seth's book sits on his
 *   shelf. 6 the book to Cassius: a milk sample; 8 drunk (1 damage); 10 a second sample for the
 *   Duke. 12 the Duke sends you to Gillie; 14 drink the second sample beside her; 16 talk to her:
 *   18 an aggressive bull is penned in the field.
 * - 20 Brutus the bull beaten; 21 Gillie hears he was Cassius' partner; 22 Cassius confronted:
 *   1 QP. Afterwards Gillie gives a cowbell amulet and a lamp (1,000 XP; `cowquest_reward`).
 *
 * The bull is released at the pen gate (Release, the Brutus boss arena's entry, which hands it to
 * the quest through BossEntryOverrides at 16/18) or from Gillie's offer, with the transcript's
 * "Facing the bull". His fight is content/bosses/specs/bull.toml. He is the player's own, one at a time (released again,
 * the same one attacks), and leaves nothing. Simplified: no instance, so he fights in the field itself, with the cows
 * still in it; the lamp's skill picker isn't limited to combat skills.
 */
class IdesOfMilk
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val spawns: TempSpawns,
    private val bullFight: QuestBossFight,
    private val death: NpcDeath,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(IdesOfMilk::class.java, "ides_of_milk") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Gillie Groats" to IomNpcs.gillie, "Cassius" to IomNpcs.cassius)
    }

    override fun ScriptContext.startup() {
        JournalStages.register(IDES_OF_MILK) { journalStep(it) }
        with(QuestTalk) {
            register(npcTypes, IomNpcs.cassius, IDES_OF_MILK, wants = { true }) { talkCassius(it) }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            onOpNpcU(IomNpcs.cassius, IomObjs.book) { questTalk(it.npc, IomNpcs.cassius) }
            register(npcTypes, IomNpcs.gillie, IDES_OF_MILK, wants = { state >= STARTED }) { talkGillie(it) }
            register(npcTypes, IomNpcs.seth, IDES_OF_MILK, wants = { state in STARTED until BOOK_GIVEN }) {
                talkSeth(it)
            }
            default(npcTypes, IomNpcs.seth) {
                startDialogue(it) {
                    // wiki: Transcript:Seth Groats, "Standard dialogue" (what he says outside his quest talk)
                    chatNpc(neutral, "M'arnin'....going to milk me cowsies!")
                }
            }
            register(npcTypes, IomNpcs.duke, IDES_OF_MILK, wants = { state in SAMPLED until GILLIE_ASKED }) {
                talkDuke(it)
            }
        }
        onLocOpLabel(locTypes, IomLocs.shelf, "Search") { searchShelf() }
        // The pen gate (fencegate_l/r_cowboss_start, Release) is the Brutus boss arena's entry; while
        // the quest needs the bull it releases the quest's own (Ryan b143: the gate did nothing).
        BossEntryOverrides["brutus"] = {
            if (state == BULL_TALK || state == BULL_TASK) {
                releaseBull(null)
                true
            } else {
                false
            }
        }
        onHeldOpLabel(objTypes, IomObjs.sample_1, "Drink") { drinkFirst() }
        onHeldOpLabel(objTypes, IomObjs.sample_2, "Drink") { drinkSecond() }
        bullFight.start(this, "bull")
        // Wiki "Brutus": during the quest he "does not drop anything". Without a table he would leave bones.
        onNpcQueue(IomNpcs.bull, queues.death) { death.deathNoDrops(this) }
        PlayerHitModifiers.register { target -> bullSparesLife(target) }
    }

    /** Wiki "The Ides of Milk": his melee "cannot kill the player", and does 0 at 1 hitpoint. His specials can kill. */
    private fun HitBuilder.bullSparesLife(target: Player) {
        if (!isFromNpc || type != HitType.Melee || sourceUid != spawns.active(target, BULL)?.uid?.packed) return
        damage = minOf(damage, maxOf(0, target.hitpoints - 1))
    }

    /**
     * Journal: STARTED and SETH_TOLD cover Gillie (step 3), Seth (4) and the book (5), told apart by the two
     * information varbits and the book; a Seth-first order stays on step 2. `null`: the pinned stage.
     */
    private fun journalStep(player: Player): Int? {
        if (player.questState(IDES_OF_MILK) !in STARTED..SETH_TOLD) return null
        val gillie = player.vars[IomVarBits.gillie_info] != 0
        val seth = player.vars[IomVarBits.seth_info] != 0
        return when {
            gillie && seth && IomObjs.book in player.inv -> 5
            gillie && seth -> 4
            gillie -> 3
            else -> 2
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(IDES_OF_MILK)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(IDES_OF_MILK, value)
    }

    private fun ProtectedAccess.flag(varbit: VarBitType): Boolean = player.vars[varbit] != 0

    private fun ProtectedAccess.setFlag(varbit: VarBitType) {
        VarPlayerIntMapSetter.set(player, varbit, 1)
    }

    private fun ProtectedAccess.give(obj: org.rsmod.game.type.obj.ObjType) {
        invAddOrDrop(objRepo, obj)
    }

    /* Cassius */

    private suspend fun ProtectedAccess.talkCassius(npc: Npc) {
        when (state) {
            0 -> {
                var start = false
                val hooks =
                    SimpleQuestHooks(
                        conditions = mapOf("If the player is on a quest speedrunning world:" to { false }),
                        options = mapOf("Yes." to { start = true }),
                        boxes =
                            mapOf(
                                "Before starting this quest, be aware that your combat level is lower than the recommended level of 15." to
                                    { player.appearance.combatLevel >= RECOMMENDED_COMBAT }
                            ),
                    )
                runQuestSection(npc, dialogue, "Starting off", hooks)
                if (start) setState(STARTED)
            }
            STARTED,
            SETH_TOLD ->
                if (flag(IomVarBits.gillie_info) && flag(IomVarBits.seth_info)) {
                    val has = carries(IomObjs.book)
                    val nodes = returning(has)
                    startDialogue(npc) { QuestDialogueRunner(bookHooks(), speakers).run(this, nodes) }
                    if (has) {
                        invDel(inv, IomObjs.book)
                        give(IomObjs.sample_1)
                        setState(BOOK_GIVEN)
                    }
                } else {
                    runQuestSection(npc, dialogue, "Talking to Cassius again before talking to both Gillie and Seth")
                }
            BOOK_GIVEN -> {
                if (!carries(IomObjs.sample_1)) {
                    give(IomObjs.sample_1)
                    mes("Cassius glares as he hands you another sample of milk.")
                }
                runQuestSection(npc, dialogue, "Talking to Cassius before sampling the milk")
            }
            // Wiki quick guide 6: after the first sample, talk to him again for the second.
            DRUNK -> {
                runQuestSection(npc, dialogue, "Talking to Cassius again", sampleHooks())
                if (!inv.isFull()) {
                    give(IomObjs.sample_2)
                    setState(SAMPLED)
                }
            }
            SAMPLED,
            DUKE_ASKED ->
                if (carries(IomObjs.sample_2)) {
                    // Authored (not Wiki): the Wiki's reply when the player still has a sample.
                    startDialogue(npc) {
                        chatNpc(neutral, "Has the Duke given us our permit yet?")
                        chatPlayer(neutral, "Not yet, no, but I am working on it!")
                    }
                } else {
                    runQuestSection(npc, dialogue, "Talking to Cassius again", sampleHooks())
                    if (!inv.isFull()) give(IomObjs.sample_2)
                }
            in GILLIE_ASKED until GILLIE_TOLD -> runQuestSection(npc, dialogue, "Talking to Cassius")
            GILLIE_TOLD -> {
                runQuestSection(npc, dialogue, "Returning to Cassius (2)")
                completeQuest(IDES_OF_MILK)
            }
            else -> runQuestSection(npc, dialogue, "Talking to Cassius (2)")
        }
    }

    /** "Returning to Cassius": the Wiki nests the no-book branch under a line; keep the right one. */
    private fun returning(hasBook: Boolean): List<Node> {
        val section = dialogue.section("Returning to Cassius")
        val nested = section[2] as Node.Line
        val bare = Node.Line(nested.speaker, nested.text)
        return if (hasBook) section.take(2) + bare + section.drop(3) else section.take(2) + bare + nested.children
    }

    private fun bookHooks(): SimpleQuestHooks = SimpleQuestHooks(boxes = mapOf("Cassius snatches the book from your hands." to { false }))

    private fun ProtectedAccess.sampleHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "Without free inventory space:" to { inv.isFull() },
                    "With free inventory space:" to { !inv.isFull() },
                )
        )

    /* The Groats */

    private suspend fun ProtectedAccess.talkGillie(npc: Npc) {
        when {
            state == STARTED && !flag(IomVarBits.gillie_info) -> {
                val seth = flag(IomVarBits.seth_info)
                // Only her answer about the cows counts ("I'm fine, thanks." set it too).
                var asked = false
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has not yet talked to Seth Groats:" to { !seth },
                                "If the player has already talked to Seth Groats:" to { seth },
                            ),
                        options =
                            mapOf("Can you share what makes your cows so productive?" to { asked = true }),
                    )
                runQuestSection(npc, dialogue, "Talking to Gillie", hooks)
                if (asked) {
                    setFlag(IomVarBits.gillie_info)
                    if (seth) setState(SETH_TOLD)
                }
            }
            state == DUKE_ASKED -> {
                val nodes = dialogue.section("Talking to Gillie (2)")
                val has = carries(IomObjs.sample_2)
                // The Wiki gives both replies as nested lines: without / with the sample.
                val reply = nodes.last { it is Node.Line && it.children.isNotEmpty() }
                val branch = reply.children
                val split = branch.indexOfFirst { it is Node.Action }
                val chosen = if (has) branch.drop(split + 1) else branch.take(split + 1)
                val head = nodes.takeWhile { it !== reply } + listOf(Node.Line((reply as Node.Line).speaker, reply.text))
                startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, head + chosen) }
                if (has) setState(GILLIE_ASKED)
            }
            state == GILLIE_ASKED -> runQuestSection(npc, dialogue, "Talking to Gillie again")
            state == BULL_TALK || state == BULL_TASK -> releaseBull(npc)
            state == BULL_KILLED -> {
                runQuestSection(npc, dialogue, "Talking to Gillie (3)")
                setState(GILLIE_TOLD)
            }
            state == GILLIE_TOLD -> runQuestSection(npc, dialogue, "Talking to Gillie again (3)")
            player.isQuestComplete(IDES_OF_MILK) -> rewards(npc)
            else -> runQuestSection(npc, dialogue, "Talking to Gillie", gillieHooks())
        }
    }

    private fun ProtectedAccess.gillieHooks(): SimpleQuestHooks {
        val seth = flag(IomVarBits.seth_info)
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has not yet talked to Seth Groats:" to { !seth },
                    "If the player has already talked to Seth Groats:" to { seth },
                )
        )
    }

    /** Gillie's offer ([npc] = Gillie) or the pen gate's Release (null): the transcript's "Facing the bull". */
    private suspend fun ProtectedAccess.releaseBull(npc: Npc?) {
        if (state == BULL_TALK) {
            if (npc != null) runQuestSection(npc, dialogue, "Talking to Gillie again (2)")
            setState(BULL_TASK)
        }
        var release = false
        val hooks =
            SimpleQuestHooks(options = mapOf("Yes." to { release = true }, "Yes, and don't ask again." to { release = true }))
        runQuestSection(null, dialogue, "Facing the bull", hooks)
        if (!release) return
        val bull = spawns.spawn(player, BULL, IomNpcs.bull, BULL_SPAWN, BULL_TICKS, onKilled = ::bullKilled)
        if (bull.hitpoints > 0) bull.opPlayer2(player, aiInteractions)
    }

    /** Only a kill by the player who released him counts ([TempSpawns]). */
    private fun bullKilled(player: Player) {
        if (player.questState(IDES_OF_MILK) != BULL_TASK) return
        player.setQuestState(IDES_OF_MILK, BULL_KILLED)
        player.mes("You notice a strange tag float to the ground as the bull falls. It reads 'Brutus'.")
    }

    private suspend fun ProtectedAccess.rewards(npc: Npc) {
        if (flag(IomVarBits.reward)) {
            when {
                !carries(IomObjs.cowbell) && !carries(IomObjs.cowbell_charged) &&
                    invTotal(worn, IomObjs.cowbell) == 0 && invTotal(worn, IomObjs.cowbell_charged) == 0 -> {
                    runQuestSection(npc, dialogue, "Talking to Gillie without a cowbell amulet")
                    give(IomObjs.cowbell)
                }
                else -> runQuestSection(npc, dialogue, "Talking to Gillie (4)", fullHooks())
            }
            return
        }
        if (inv.freeSpace() < 2) {
            runQuestSection(npc, dialogue, "Talking to Gillie (4)", fullHooks())
            return
        }
        runQuestSection(npc, dialogue, "Talking to Gillie (4)", fullHooks())
        give(IomObjs.cowbell)
        give(IomObjs.lamp)
        setFlag(IomVarBits.reward)
    }

    private fun ProtectedAccess.fullHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "With a full inventory:" to { inv.freeSpace() < 2 },
                    "With free inventory space:" to { inv.freeSpace() >= 2 },
                ),
            boxes = mapOf("Gillie hands you an amulet with a bell on it." to { false }, "Gillie hands you a magical lamp." to { false }),
        )

    private suspend fun ProtectedAccess.talkSeth(npc: Npc) {
        if (!flag(IomVarBits.seth_info)) {
            val hooks =
                SimpleQuestHooks(
                    conditions = mapOf("If the player is an ironman:" to { false }, "If the player is not an ironman:" to { true })
                )
            runQuestSection(npc, dialogue, "Talking to Seth", hooks)
            setFlag(IomVarBits.seth_info)
            if (flag(IomVarBits.gillie_info)) setState(SETH_TOLD)
            return
        }
        val has = carries(IomObjs.book)
        val section = dialogue.section("Talking to Seth again")
        val last = section.last { it is Node.Line }
        val branch = last.children
        val split = branch.indexOfFirst { it is Node.Action }
        val chosen = if (has) branch.drop(split + 1) else branch.take(split + 1)
        val head = section.takeWhile { it !== last } + listOf(Node.Line((last as Node.Line).speaker, last.text))
        startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks()).run(this, head + chosen) }
    }

    private suspend fun ProtectedAccess.searchShelf() {
        val wants = state in STARTED..SETH_TOLD && flag(IomVarBits.seth_info) && !carries(IomObjs.book)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Before learning about the book or while having the book already:" to { !wants },
                        "Without free inventory space:" to { wants && inv.isFull() },
                        "With free inventory space:" to { wants && !inv.isFull() },
                    ),
                options = emptyMap(),
            )
        if (!wants) {
            mes("You search the shelf but find nothing of interest.") // Authored: the Wiki's two variants.
            return
        }
        runQuestSection(null, dialogue, "Searching the shelf", hooks)
        if (!inv.isFull()) give(IomObjs.book)
    }

    /* The samples and the Duke */

    private suspend fun ProtectedAccess.drinkFirst() {
        if (state != BOOK_GIVEN) return
        invDel(inv, IomObjs.sample_1)
        // Drunk (8); Cassius' lines in this chat are the talk that hands over the second sample (10).
        setState(DRUNK)
        runQuestSection(null, dialogue, "After sampling the milk", SimpleQuestHooks(), speakers)
        player.queueHit(delay = 0, type = HitType.Typeless, damage = 1)
        give(IomObjs.sample_2)
        setState(SAMPLED)
    }

    private suspend fun ProtectedAccess.drinkSecond() {
        if (state != GILLIE_ASKED) {
            runQuestSection(null, dialogue, "Attempting to drink the second sample")
            return
        }
        val gillie =
            npcRepo.findAll(ZoneKey.from(player.coords), 1).any {
                it.type.id == IomNpcs.gillie.id && it.coords.chebyshevDistance(player.coords) <= GILLIE_RANGE
            }
        if (!gillie) {
            runQuestSection(null, dialogue, "Attempting to drink the sample while not next to Gillie")
            return
        }
        invDel(inv, IomObjs.sample_2)
        // The sample is drunk: a closed chat still sets the bull task.
        commitOnClose({ setState(BULL_TALK) }) {
            runQuestSection(null, dialogue, "Drinking the second sample", SimpleQuestHooks(), speakers)
        }
    }

    private suspend fun ProtectedAccess.talkDuke(npc: Npc) {
        if (state == SAMPLED) {
            runQuestSection(npc, dialogue, "Talking to the Duke")
            setState(DUKE_ASKED)
        } else {
            runQuestSection(npc, dialogue, "Talking to the Duke again")
        }
    }

    companion object {
        /* Real OSRS `cowquest` values (RuneLite Quest Helper); 5 is never written. */
        const val STARTED = 3
        /** Both Gillie and Seth told: the book on Seth's shelf. */
        const val SETH_TOLD = 4
        const val BOOK_GIVEN = 6
        /** The first sample drunk: Cassius hands over the second. */
        const val DRUNK = 8
        /** The second sample carried: the Duke. */
        const val SAMPLED = 10
        const val DUKE_ASKED = 12
        const val GILLIE_ASKED = 14
        /** The second sample drunk beside Gillie: talk to her. */
        const val BULL_TALK = 16
        /** Gillie told: the pen and Brutus. */
        const val BULL_TASK = 18
        const val BULL_KILLED = 20
        const val GILLIE_TOLD = 21
        const val COMPLETE = 22

        private const val RECOMMENDED_COMBAT = 15
        private const val BULL = "ides_of_milk_bull"
        private const val BULL_TICKS = 300
        private const val GILLIE_RANGE = 3
        /** In the field, just outside the pen: its gate stays shut, and inside he and the player can't reach each other. */
        private val BULL_SPAWN = CoordGrid(3262, 3290, 0)

        val IDES_OF_MILK =
            QuestDef(
                name = "The Ides of Milk",
                varbit = { IomVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("Cowbell amulet (from Gillie)", "A lamp of 1,000 XP (from Gillie)"),
                scrollObj = { IomObjs.cowbell },
                listRow = "quest_idesofmilk",
            )
    }
}

// Every cache ref The Ides of Milk uses (re-check after cache updates).

internal object IomNpcs : NpcReferences() {
    val cassius = find("cowboss_farmer")
    val gillie = find("gillie_the_milkmaid")
    val seth = find("favour_seth_groats")
    val duke = find("duke_of_lumbridge")
    val bull = find("cowboss_unnamed")
}

/**
 * What the bull needs to fight like Brutus (`cowboss`), and the cache doesn't give him: the Attack option and his
 * animations. He also follows the player anywhere in the field.
 */
internal object BullNpcEditor : NpcEditor() {
    init {
        edit(IomNpcs.bull) {
            op2 = "Attack"
            maxRange = 45
            param[params.attack_anim] = IomSeqs.attack
            param[params.defend_anim] = IomSeqs.defend
            param[params.death_anim] = IomSeqs.death
        }
    }
}

internal object IomSeqs : SeqReferences() {
    val attack = find("cow_boss_attack")
    val defend = find("cow_boss_defend")
    val death = find("cow_boss_death")
}

internal object IomLocs : LocReferences() {
    val shelf = find("cowquest_seth_shelf")
}

internal object IomObjs : ObjReferences() {
    val book = find("cowquest_husbandry_book")
    val sample_1 = find("cowquest_milk_sample_1")
    val sample_2 = find("cowquest_milk_sample_2")
    /** Gillie hands out the empty one (Wiki: charged with air runes afterwards). */
    val cowbell = find("cowbell_amulet_empty")
    val cowbell_charged = find("cowbell_amulet")
    val lamp = find("cowboss_reward_lamp")
}

internal object IomVarBits : VarBitReferences() {
    val quest = find("cowquest")
    val gillie_info = find("cowquest_gillie_information")
    val seth_info = find("cowquest_seth_information")
    val reward = find("cowquest_reward")
}
