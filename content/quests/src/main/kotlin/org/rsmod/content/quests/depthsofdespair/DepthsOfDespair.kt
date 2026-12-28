package org.rsmod.content.quests.depthsofdespair

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseAgilityLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.framework.ArceuusShelves
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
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
 * The Depths of Despair (OSRS Wiki). Progress: cache varbit `hosidiusquest` (varp
 * `hosidiusquest_main` bits 0-5, cache db end state 11). Start: Client of Kourend and 18 Agility
 * (not boostable). No cache multis key on the stages, so they are ours, one per Quick guide step:
 * - 1 Lord Kandur asked you to find Artur; 2 Chef Olivia sent you to Galana;
 * - 3 Galana named the bay holding The Envoy to Varlamore (a fixed one of the 9 floor/bay pairs
 *   per player: no var); a Search of a bookcase in that bay gives the book;
 * - 4 read the book (the Crabclaw Caves entrance, south of the Woodcutting Guild, opens);
 * - 5 entered the caves; 6 climbed down the tunnel entrance; 7 Artur asked you to kill the snake;
 * - 8 the Sand Snake killed (any kill credit: recoil counts); 9 the chest gave the Royal Accord of
 *   Twill (again whenever it isn't carried); 10 Artur went home (`hosidiusquest_artur_vis` shows
 *   him in the house);
 * - 11 complete, the Accord handed to Lord Kandur: 1 QP, 1,500 Agility XP, 4,000 coins and the
 *   memoir page 'Lunch by the Lancalliums' (re-given while you have none and it isn't in the memoirs). Completion unlocks
 *   the Hosidius graceful recolour (Osten, other/achievement-diaries osten/OstenScript); the
 *   Nightmare Zone snake is not built yet.
 *
 * The caves' stepping stones and rocks are agility.tsv shortcut rows (Agility). Side content: the
 * Arceuus Library bookcases' Search (ArceuusLibraryShelves, shared with Bear Your Soul).
 *
 * Simplified: the caves are the static map template (the Wiki's instance is not copied); the
 * stepping stones and rocks never fail (no swim-back / Ouch); the book's bay doesn't move on
 * logout.
 */
class DepthsOfDespair
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val fight: QuestBossFight,
) : PluginScript() {
    private val dialogue by lazy { load("depths_of_despair") }
    private val lordTalk by lazy { load("lord_kandur_hosidius") }
    private val arturTalk by lazy { load("artur_hosidius") }
    private val oliviaTalk by lazy { load("chef_olivia") }
    private val jarvisTalk by lazy { load("butler_jarvis") }
    private val elenaTalk by lazy { load("elena_hosidius") }
    private val galanaTalk by lazy { load("galana") }
    private val pageTalk by lazy { load("lunch_by_the_lancalliums") }

    private fun load(name: String): QuestDialogue = QuestDialogue.load(DepthsOfDespair::class.java, name)

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            forwardBase(npcTypes, TdodNpcs.lord, TdodNpcs.lord_vis)
            forwardBase(npcTypes, TdodNpcs.lady, TdodNpcs.lady_vis)
            forwardBase(npcTypes, TdodNpcs.son_home, TdodNpcs.son)

            register(npcTypes, TdodNpcs.lord_vis, DEPTHS_OF_DESPAIR, wants = { state < COMPLETE }) { talkLord(it) }
            default(npcTypes, TdodNpcs.lord_vis) { lordAfter(it) }

            register(npcTypes, TdodNpcs.chef, DEPTHS_OF_DESPAIR, wants = { inQuest() }) { talkOlivia(it) }
            default(npcTypes, TdodNpcs.chef) { oliviaStandard(it) }

            register(npcTypes, TdodNpcs.butler, DEPTHS_OF_DESPAIR, wants = { inQuest() }) { talkJarvis(it) }
            default(npcTypes, TdodNpcs.butler) { jarvisStandard(it) }

            register(npcTypes, TdodNpcs.lady_vis, DEPTHS_OF_DESPAIR, wants = { inQuest() }) { talkElena(it) }
            default(npcTypes, TdodNpcs.lady_vis) { elenaStandard(it) }

            register(npcTypes, TdodNpcs.librarian, DEPTHS_OF_DESPAIR, wants = { state in OLIVIA until COMPLETE }) {
                talkGalana(it)
            }
            default(npcTypes, TdodNpcs.librarian) { galanaStandard(it) }

            register(npcTypes, TdodNpcs.son_caves, DEPTHS_OF_DESPAIR, wants = { state in DOWN until COMPLETE }) {
                talkArturCaves(it)
            }
            default(npcTypes, TdodNpcs.son_caves) { arturStandard(it) }

            register(npcTypes, TdodNpcs.son, DEPTHS_OF_DESPAIR, wants = { arturHome }) {
                runQuestSection(it, dialogue, "Talking to Artur")
            }
            default(npcTypes, TdodNpcs.son) { arturStandard(it) }
        }

        ArceuusShelves.register(ArceuusShelves.TARGETED) { searchShelf(it) }
        bindHeld(TdodObjs.book, "Read") { readBook() }
        bindHeld(TdodObjs.page, "Inspect") { runQuestSection(null, pageTalk, "Inspecting") }

        bindLoc(TdodLocs.cave_entrance, "Enter") { enterCaves() }
        bindLoc(TdodLocs.cave_exit, "Climb") { leaveCaves() }
        bindLoc(TdodLocs.crack_in, "Enter") { squeeze(it) }
        bindLoc(TdodLocs.crack_out, "Enter") { squeeze(it) }
        bindLoc(TdodLocs.rope_top, "Climb-down") { climbDown() }
        bindLoc(TdodLocs.rope_bottom, "Climb") { climbUp() }
        bindLoc(TdodLocs.chest, "Search") { searchChest() }

        fight.start(this, "sand_snake")
        onEvent<NpcKilledEvent> { snakeKilled(this) }

        QuestRewards.register(DEPTHS_OF_DESPAIR) {
            statAdvance(stats.agility, REWARD_XP * xpMods.get(player, stats.agility))
            invAddOrDrop(objRepo, TdodObjs.coins, REWARD_COINS)
            invAddOrDrop(objRepo, TdodObjs.page)
        }
    }

    private fun ScriptContext.bindLoc(
        loc: org.rsmod.game.type.loc.LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        if (!onLocOpLabel(locTypes, loc, label, action)) {
            logger.warn { "The Depths of Despair: ${loc.internalName} has no $label op." }
        }
    }

    private fun ScriptContext.bindHeld(obj: ObjType, label: String, action: suspend ProtectedAccess.() -> Unit) {
        if (!onHeldOpLabel(objTypes, obj, label, action)) {
            logger.warn { "The Depths of Despair: ${obj.internalName}'s $label op is missing or taken." }
        }
    }

    /* Vars */

    private val ProtectedAccess.state: Int
        get() = player.questState(DEPTHS_OF_DESPAIR)

    /** Artur went home: QH's 10 with `hosidiusquest_artur_vis` 1 (our old 10). */
    private val ProtectedAccess.arturHome: Boolean
        get() = state == ACCORD && player.vars[TdodVarBits.artur_vis] == 1

    /** Before Artur is home (and the quest not done). */
    private val ProtectedAccess.beforeHome: Boolean
        get() = state < ACCORD || (state == ACCORD && !arturHome)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(DEPTHS_OF_DESPAIR, value)
    }

    private fun ProtectedAccess.inQuest(): Boolean = state in STARTED until COMPLETE

    private fun ProtectedAccess.canStart(): Boolean =
        player.isQuestComplete(CLIENT_OF_KOUREND) && player.baseAgilityLvl >= AGILITY_REQ

    /* Lord Kandur Hosidius */

    private suspend fun ProtectedAccess.talkLord(npc: Npc) {
        when {
            state == 0 -> offerQuest(npc)
            beforeHome -> runQuestSection(npc, dialogue, "Talking to Lord Hosidius again")
            else -> handInAccord(npc)
        }
    }

    private suspend fun ProtectedAccess.offerQuest(npc: Npc) {
        val ready = canStart()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have the requirements to start the quest:" to { !ready },
                        "If the player has the requirements to start the quest:" to { ready },
                    ),
                options = mapOf("Yes." to { if (ready && state == 0) setState(STARTED) }),
            )
        runQuestSection(npc, dialogue, "Starting off", hooks)
    }

    /**
     * The Accord changes hands when the transcript's "has the accord" branch is taken (before its
     * pages); the completion is committed even if the chat is closed part-way.
     */
    private suspend fun ProtectedAccess.handInAccord(npc: Npc) {
        val has = carries(TdodObjs.accord)
        var handed = false
        val base =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have the accord in their inventory:" to { !has },
                        "If the player has the accord in their inventory:" to {
                            if (has && !handed && arturHome) {
                                invDel(inv, TdodObjs.accord, 1)
                                handed = true
                            }
                            has
                        },
                    )
            )
        commitOnClose({ if (handed) completeQuest(DEPTHS_OF_DESPAIR) }) {
            runQuestSection(npc, dialogue, "Returning to Lord Hosidius", LordMenuHooks(base))
        }
    }

    private suspend fun ProtectedAccess.lordAfter(npc: Npc) {
        if (state >= COMPLETE && !hasPage()) {
            invAddOrDrop(objRepo, TdodObjs.page)
            runQuestSection(npc, lordTalk, "If the player lost the memoir page before using it on the memoir")
            return
        }
        runQuestSection(npc, lordTalk, "Standard dialogue")
    }

    /** Carried, banked, or already in the memoirs (Wiki: a replacement only if lost before it went in). */
    private fun ProtectedAccess.hasPage(): Boolean =
        carries(TdodObjs.page) || invTotal(bank, TdodObjs.page) > 0 || player.vars[TdodVarBits.memoir_page] != 0

    /**
     * The quest transcript's closing menu lists Lord Kandur's standard options with no answers:
     * a pick runs that option's answer from his own transcript, then his standard menu.
     */
    private inner class LordMenuHooks(private val base: SimpleQuestHooks) : QuestDialogueHooks by base {
        override suspend fun Dialogue.onOption(label: String) {
            with(base) { onOption(label) }
            if (label !in LORD_OPTIONS) return
            val answer = lordTalk.branch("Standard dialogue", label).filterNot { it.isOther() }
            val menu = lordTalk.section("Standard dialogue").dropWhile { it !is Node.Option }
            QuestDialogueRunner(SimpleQuestHooks()).run(this, answer + menu)
        }

        private fun Node.isOther(): Boolean = this is Node.Action && tag.equals("other", ignoreCase = true)
    }

    /* The household */

    private suspend fun ProtectedAccess.talkOlivia(npc: Npc) {
        when {
            state == STARTED -> {
                runQuestSection(npc, dialogue, "Talking to Chef Olivia")
                if (state == STARTED) setState(OLIVIA)
            }
            beforeHome -> runQuestSection(npc, dialogue, "Talking to Chef Olivia again")
            else -> runQuestSection(npc, dialogue, "Talking to Chef Olivia after Artur returns")
        }
    }

    private suspend fun ProtectedAccess.oliviaStandard(npc: Npc) {
        val section = if (state >= COMPLETE) "After completing The Depths of Despair" else "Before starting The Depths of Despair"
        runQuestSection(npc, oliviaTalk, section)
    }

    private suspend fun ProtectedAccess.talkJarvis(npc: Npc) {
        val section =
            when {
                state == STARTED -> "Talking to Butler Jarvis"
                beforeHome -> "Talking to Butler Jarvis again"
                else -> "Talking to Butler Jarvis after Artur returns"
            }
        runQuestSection(npc, dialogue, section)
    }

    private suspend fun ProtectedAccess.jarvisStandard(npc: Npc) {
        val section = if (state >= COMPLETE) "After completing The Depths of Despair" else "Before completing The Depths of Despair"
        runQuestSection(npc, jarvisTalk, section)
    }

    private suspend fun ProtectedAccess.talkElena(npc: Npc) {
        val section = if (beforeHome) "Talking to Elena Hosidius" else "Talking to Elena Hosidius after Artur returns"
        runQuestSection(npc, dialogue, section)
    }

    private suspend fun ProtectedAccess.elenaStandard(npc: Npc) {
        val section = if (state >= COMPLETE) "After completing The Depths of Despair" else "Before completing The Depths of Despair"
        runQuestSection(npc, elenaTalk, section)
    }

    /* Galana and the library */

    private suspend fun ProtectedAccess.talkGalana(npc: Npc) {
        val hooks = SimpleQuestHooks(rewrites = { it.replace(BAY_PLACEHOLDER, bayHint(player)) })
        if (state == OLIVIA) {
            runQuestSection(npc, dialogue, "Talking to Galana", hooks)
            if (state == OLIVIA) setState(GALANA)
        } else {
            runQuestSection(npc, dialogue, "Talking to Galana again", hooks)
        }
    }

    private suspend fun ProtectedAccess.galanaStandard(npc: Npc) {
        if (state >= COMPLETE) {
            val hooks = SimpleQuestHooks(rewrites = { it.replace(BAY_PLACEHOLDER, bayHint(player)) })
            runQuestSection(npc, galanaTalk, "After The Depths of Despair", hooks)
        } else {
            runQuestSection(npc, galanaTalk, "Before The Depths of Despair")
        }
    }

    /** The bay (0-8: floor * 3 + bay) holding this player's copy of the book; fixed per account. */
    private fun bayIndex(player: Player): Int = Math.floorMod(player.username.lowercase().hashCode(), BAYS.size * 3)

    private fun bayHint(player: Player): String {
        val index = bayIndex(player)
        return "${FLOORS[index / BAYS.size]} floor, ${BAYS[index % BAYS.size].name} bay"
    }

    private suspend fun ProtectedAccess.searchShelf(shelf: BoundLocInfo): Boolean {
        if (state < GALANA) return false
        val index = bayIndex(player)
        val at = shelf.coords
        if (at.level != index / BAYS.size || !BAYS[index % BAYS.size].contains(at)) return false
        // Wanted only while the book is still needed (or lost): otherwise other shelf finds run.
        if (state >= COMPLETE) return false
        val has = carries(TdodObjs.book)
        val full = inv.isFull()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player already has the book:" to { has },
                        "If the player has no inventory space:" to { full },
                    ),
                boxes =
                    mapOf(
                        "You find: The Envoy to Varlamore, by Deryk Paulson. You take a copy." to {
                            invAdd(inv, TdodObjs.book)
                            false
                        }
                    ),
            )
        runQuestSection(null, dialogue, "Searching the appropriate bookshelf", hooks)
        return true
    }

    private suspend fun ProtectedAccess.readBook() {
        // wiki: Transcript:Varlamore Envoy (the book's text, one paragraph part per page).
        startDialogue { for (page in BOOK_PAGES) mesbox(page) }
        if (state == GALANA) setState(READ)
    }

    /* The Crabclaw Caves */

    private suspend fun ProtectedAccess.enterCaves() {
        if (state < READ) {
            mes("You have no reason to go in there.") // wiki: The Depths of Despair (walkthrough)
            return
        }
        arriveDelay()
        anim(TdodSeqs.pickup)
        delay(1)
        telejump(CAVES_ARRIVAL)
        mes("You climb down into the cave.")
        if (state == READ) setState(ENTERED)
    }

    private suspend fun ProtectedAccess.leaveCaves() {
        arriveDelay()
        anim(TdodSeqs.climb)
        delay(1)
        telejump(OUTSIDE)
        mes("You climb up the sand pile.")
    }

    private suspend fun ProtectedAccess.squeeze(crack: BoundLocInfo) {
        arriveDelay()
        anim(TdodSeqs.squeeze)
        delay(1)
        // The crevice is the wall pair at z 9821/9823; its ends are the tiles north and south.
        val dest = if (player.coords.z >= crack.coords.z) CREVICE_SOUTH else CREVICE_NORTH
        telejump(dest)
        mes("You squeeze through the crevice.")
    }

    private suspend fun ProtectedAccess.climbDown() {
        if (state >= COMPLETE) {
            // wiki: Crabclaw Caves (the player's line once the quest is done)
            startDialogue { chatPlayer(neutral, "I don't really want to go down there again.") }
            return
        }
        arriveDelay()
        anim(TdodSeqs.climb)
        delay(1)
        telejump(ROPE_BOTTOM)
        mes("You climb down the rope.")
        if (state == ENTERED) setState(DOWN)
    }

    private suspend fun ProtectedAccess.climbUp() {
        arriveDelay()
        anim(TdodSeqs.climb)
        delay(1)
        telejump(ROPE_TOP)
        mes("You climb up the rope.")
    }

    /* Artur */

    private suspend fun ProtectedAccess.talkArturCaves(npc: Npc) {
        when {
            state == DOWN -> {
                runQuestSection(npc, dialogue, "Talking to Artur Hosidius")
                if (state == DOWN) setState(ARTUR)
            }
            state == ARTUR -> runQuestSection(npc, dialogue, "Talking to Artur Hosidius again")
            state == SNAKE_DEAD -> runQuestSection(npc, dialogue, "Talking to Artur Hosidius after killing the snake")
            state == ACCORD && !arturHome && !carries(TdodObjs.accord) ->
                runQuestSection(npc, dialogue, "Talking to Artur Hosidius after killing the snake")
            state == ACCORD && !arturHome -> sendArturHome(npc)
            else -> runQuestSection(npc, dialogue, "Talking to Artur")
        }
    }

    private suspend fun ProtectedAccess.sendArturHome(npc: Npc) {
        val home: suspend () -> Unit = {
            if (state == ACCORD && !arturHome) {
                VarPlayerIntMapSetter.set(player, TdodVarBits.artur_vis, 1)
            }
        }
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Why do you want the Accord anyway?" to home, "I won't. Now let's get going." to home)
            )
        runQuestSection(npc, dialogue, "After emptying the Chest", hooks)
    }

    private suspend fun ProtectedAccess.arturStandard(npc: Npc) {
        if (state >= COMPLETE) {
            runQuestSection(npc, arturTalk, "After the completion of The Depths of Despair")
        } else {
            // Before he heads home he is only met down in the caves.
            runQuestSection(npc, dialogue, "Talking to Artur Hosidius again")
        }
    }

    /* The snake and the chest */

    private fun snakeKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != TdodNpcs.snake.id) return
        val hero = event.hero
        if (hero.questState(DEPTHS_OF_DESPAIR) == ARTUR) hero.setQuestState(DEPTHS_OF_DESPAIR, SNAKE_DEAD)
    }

    private suspend fun ProtectedAccess.searchChest() {
        when {
            state < SNAKE_DEAD -> {
                mes("The Sand Snake is guarding the chest.") // Authored (not Wiki).
                return
            }
            state >= COMPLETE -> {
                mes("The chest is empty.") // Authored (not Wiki).
                return
            }
        }
        val has = carries(TdodObjs.accord)
        val full = inv.isFull()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player already has the royal accord:" to { has },
                        "If the player has no inventory space:" to { full },
                    ),
                boxes =
                    mapOf(
                        "You search the chest and find the original Royal Accord of Twill." to {
                            invAdd(inv, TdodObjs.accord)
                            if (state == SNAKE_DEAD) setState(ACCORD)
                            false
                        }
                    ),
            )
        runQuestSection(null, dialogue, "Looting the chest", hooks)
    }

    /** A library wing: one of Galana's "[north/south] [eastern/western] bay"s. */
    private class Bay(val name: String, val x: IntRange, val z: IntRange) {
        fun contains(c: CoordGrid): Boolean = c.x in x && c.z in z
    }

    companion object {
        private val logger = InlineLogger()

        const val STARTED = 1
        const val OLIVIA = 2
        const val GALANA = 3
        const val READ = 4
        // Quest Helper's values (QH sync): 6 in the Crabclaw Caves (to the rope), 7 down it (talk
        // to Artur), 8 kill the Sand Snake, 9 search the chest, 10 back to Lord Kandur; Artur gone
        // home is 10 with `hosidiusquest_artur_vis` 1 ([arturHome]).
        const val ENTERED = 6
        const val DOWN = 7
        const val ARTUR = 8
        const val SNAKE_DEAD = 9
        const val ACCORD = 10
        const val COMPLETE = 11

        private const val AGILITY_REQ = 18
        private const val REWARD_XP = 1500.0
        private const val REWARD_COINS = 4000

        private val LORD_OPTIONS =
            setOf("Tell me about yourself.", "Tell me about Hosidius.", "Tell me about your plans.", "Goodbye.")

        private const val BAY_PLACEHOLDER = "[top/middle/bottom] floor, [north/south] [eastern/western] bay"
        /** By level: ground (0), first (1), second (2) floor. */
        private val FLOORS = listOf("bottom", "middle", "top")
        /** The library's three wings (bookcase extents decoded from the cache map). */
        private val BAYS =
            listOf(
                Bay("north eastern", 1636..1660, 3809..3833),
                Bay("north western", 1605..1630, 3809..3833),
                Bay("south western", 1605..1630, 3782..3806),
            )

        /** Inside, beside the sand pile (1646-1647, 9849). */
        private val CAVES_ARRIVAL = CoordGrid(1646, 9848, 0)
        /** Outside, east of the cave entrance (1644-1645, 3449-3450). */
        private val OUTSIDE = CoordGrid(1646, 3449, 0)
        private val CREVICE_NORTH = CoordGrid(1711, 9824, 0)
        private val CREVICE_SOUTH = CoordGrid(1711, 9820, 0)
        /** Beside the tunnel entrance (1671-1672, 9799-9800). */
        private val ROPE_TOP = CoordGrid(1673, 9799, 0)
        /** Beside the rope (1677, 9746) in Artur's cave. */
        private val ROPE_BOTTOM = CoordGrid(1678, 9746, 0)

        private val BOOK_PAGES =
            listOf(
                "Although it has been many years since the fighting ended, the war with Varlamore remains " +
                    "fresh in the minds of Kourend's people.",
                "The betrayal of Emperor Imafore is hard to forget and it is likely that this mistrust " +
                    "will continue for numerous lifetimes.",
                "In the hope of repairing the relationship with Varlamore, King Kharedst III ordered an " +
                    "envoy be sent to the Shining Kingdom. However, the envoy is not all that was sent.",
                "For over one hundred decades the original Royal Accord of Twill was kept safe within the " +
                    "Historical Archive of Kourend.",
                "The Accord survived the Long Winter, the Age of Strife and the War of the Five Houses " +
                    "but it did not survive the foolishness of our great King Kharedst.",
                "Despite the protests of many, the King insisted that the Accord be taken with the envoy " +
                    "to Varlamore to be displayed in the Grand Museum of Civitas illa Fortis. Alas, the " +
                    "Accord never made it to Varlamore.",
                "It was day 1,372 of the 135th decade when they departed. They left by ship from Port " +
                    "Piscarilius for the week long journey to the Civitas Port.",
                "Less than half way into the journey, disaster struck. The ship was travelling off the " +
                    "south coast of Kourend, when it was caught up in a great storm. The ship, the crew and " +
                    "the Accord itself were all lost beneath the waves.",
                "The only survivor was the envoy himself, saved by some passing fishermen.",
                "Following the loss of the Accord, the King ordered a great search be conducted in an " +
                    "attempt to recover it. For over fourty years, searches were conducted both above and " +
                    "below the waves in an attempt to find the Accord.",
                "Despite the efforts of many, it was never found.",
                "Many years later, rulership of Kourend was transferred to the Kourend Council. Not long " +
                    "after the Council took over, the search for the Accord was finally called off.",
                "Over time, the Accord was mostly forgotten, but there were still some who desired to see " +
                    "it return to Kourend. Many years after the search ended, a new lead was found.",
                "Not far from Land's End, a set of caves were discovered that led deep below the sea.",
                "Those searching for the Accord theorised that the ship may have sunk beneath the seabed " +
                    "and into the caves below. They assembled a search party and entered the caves.",
                "Alas, the search party consisted of historians, not adventurers. They were poorly " +
                    "equipped to face the perils of those caves. Of those who entered, only two returned, and " +
                    "the search for the Accord was once again over.",
                "Perhaps it is meant to be this way, perhaps the Accord was meant to stay lost. However, " +
                    "this may not be the end of the story.",
                "All it would need is for an adventurer to enter those caves and reach the bottom and the " +
                    "Accord may yet return to Kourend.",
            )

        val DEPTHS_OF_DESPAIR =
            QuestDef(
                name = "The Depths of Despair",
                varbit = { TdodVarBits.progress },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "1,500 Agility experience",
                        "4,000 coins",
                        "A page for Kharedst's memoirs, 'Lunch by the Lancalliums'",
                        "Ability to recolour the graceful outfit to the colours of Hosidius",
                        "Ability to fight the Sand Snake within the Nightmare Zone",
                    ),
                scrollObj = { TdodObjs.accord },
                listRow = "quest_depthsofdespair",
            )
    }
}
