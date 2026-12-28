package org.rsmod.content.quests.queenofthieves

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.framework.QuestAudit
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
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
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.sameSideOfWall
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.skills.thieving.ThievingHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Queen of Thieves (OSRS Wiki quest page, Quick guide and Transcript). Cache quest varbit
 * `piscquest` (varp `piscquest_main` bits 0-5; cache db end state 13; Client of Kourend and 20
 * Thieving, not boostable, to start). The cache fixes two stages: Conrad King (`piscquest_target`)
 * is shown only at 6 and Tomas Lawry (`piscquest_official`) only below 13. The others are ours:
 * - 1 Tomas sent you to ask around; 2 a poor looking man/woman named Robert O'Reilly (optional:
 *   the Quick guide goes straight to Robert); 3 Robert wants a stew; 4 he has it (the Warrens);
 * - 6 Devan Rutter wants Conrad King dead (either answer); 7 Conrad murdered; 8 Devan let you in
 *   (optional: the tent door opens from 7);
 * - 9 the Queen revealed herself as Lady Shauna (`piscquest_queen_vis` 1, kept in step with the
 *   state, also on login); closing her speech after that point resumes it ("Interrupting...");
 * - 10 she sent you to Councillor Hughes' house; 11 the letter picked from her chest (Thieving's
 *   success roll via ThievingHooks; picking again re-issues a lost letter, as the Wiki says);
 * - 12 Tomas took the letter; 13 complete (Lady Shauna): 1 QP, 2,000 Thieving XP, 2,000 coins and
 *   the Kharedst's memoirs page "The Fisher's Flute" (Wiki rewards). A page lost before it went into
 *   the memoirs comes back from her (Wiki item page; Transcript:Lady Shauna Piscarilius).
 *
 * Not built: Tomas in Kourend Castle
 * and Sophia Hughes in jail after the quest, and the npcs' post-quest chat. The Port Piscarilius
 * graceful recolour is Osten's (other/achievement-diaries osten/OstenScript).
 */
class QueenOfThieves
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(QueenOfThieves::class.java, "queen_of_thieves") }
    private val shaunaTalk by lazy { QuestDialogue.load(QueenOfThieves::class.java, "lady_shauna_piscarilius") }
    private val pageTalk by lazy { QuestDialogue.load(QueenOfThieves::class.java, "the_fishers_flute") }

    private val speakers by lazy {
        mapOf(
            "The Queen of Thieves" to QotNpcs.queen_pre,
            "Lady Shauna Piscarilius" to QotNpcs.queen_post,
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            forwardBase(npcTypes, QotNpcs.tomas, QotNpcs.tomas_visible)
            register(npcTypes, QotNpcs.tomas_visible, QUEEN_OF_THIEVES, wants = { state < COMPLETE }) {
                talkTomas(it)
            }
            for (citizen in QotNpcs.citizens) {
                register(npcTypes, citizen, QUEEN_OF_THIEVES, wants = { state in STARTED..ROBERT_ASKED }) {
                    talkCitizen(it)
                }
            }
            register(npcTypes, QotNpcs.robert, QUEEN_OF_THIEVES, wants = { state in STARTED until COMPLETE }) {
                talkRobert(it)
            }
            register(npcTypes, QotNpcs.devan, QUEEN_OF_THIEVES, wants = { state in STEW_GIVEN until COMPLETE }) {
                talkDevan(it)
            }
            forwardBase(npcTypes, QotNpcs.queen, QotNpcs.queen_pre)
            register(npcTypes, QotNpcs.queen_pre, QUEEN_OF_THIEVES, wants = { state in KILLED until COMPLETE }) {
                talkQueen(it)
            }
            register(npcTypes, QotNpcs.queen_pre, QUEEN_OF_THIEVES, wants = { state >= COMPLETE && pageLost() }) {
                invAddOrDrop(objRepo, QotObjs.page)
                runQuestSection(it, shaunaTalk, "If the player lost the memoir page before using it on the memoir", speakers = speakers)
            }
        }
        // Conrad's base multinpc has no ops; its child (shown at state 6) has Murder on op 1.
        onOpNpc1(QotNpcs.conrad) { murder(it.npc) }
        QuestAudit.record(QuestAudit.Kind.Npc, QotNpcs.conrad, "op1 Murder", QUEEN_OF_THIEVES)

        onLocOpLabel(locTypes, QotLocs.tent_door, "Go-through") { tentDoor(it) }
        onLocOpLabel(locTypes, QotLocs.chest, "Picklock") { picklock() }
        onHeldOpLabel(objTypes, QotObjs.letter, "Read") { startDialogue { mesbox(LETTER_TEXT) } }
        // Transcript:The Fisher's Flute, as Depths of Despair's page.
        onHeldOpLabel(objTypes, QotObjs.page, "Inspect") { runQuestSection(null, pageTalk, "Inspecting") }
        onPlayerLogin { syncQueen(player) }
    }

    /* Vars */

    private val ProtectedAccess.state: Int
        get() = player.questState(QUEEN_OF_THIEVES)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(QUEEN_OF_THIEVES, value)
        syncQueen(player)
    }

    /** The tent's multinpc shows Lady Shauna once she has revealed herself (state 9 on). */
    private fun syncQueen(player: Player) {
        val shown = if (player.questState(QUEEN_OF_THIEVES) >= REVEALED) 1 else 0
        if (player.vars[QotVarBits.queen_vis] != shown) VarPlayerIntMapSetter.set(player, QotVarBits.queen_vis, shown)
    }

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        statBase(stats.thieving) >= THIEVING_LEVEL && player.isQuestComplete(CLIENT_OF_KOUREND)

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) {
        val nodes = dialogue.section(title)
        if (npc != null) {
            startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        } else {
            startDialogue { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        }
    }

    /** The rest of [section] from its first line starting with [text] (a cross-section "above"). */
    private fun tail(section: String, text: String): List<Node> {
        fun from(nodes: List<Node>): List<Node>? {
            val index = nodes.indexOfFirst { it is Node.Line && it.text.startsWith(text) }
            if (index >= 0) return nodes.subList(index, nodes.size)
            for (node in nodes) from(node.children)?.let { return it }
            return null
        }
        return checkNotNull(from(dialogue.section(section))) { "\"$section\" has no line \"$text\"" }
    }

    /** [base] whose [tag] action continues with [then] (the Wiki's "continue as before"). */
    private fun continuing(base: SimpleQuestHooks, tag: String, then: List<Node>): QuestDialogueHooks {
        val continued = tag
        return object : QuestDialogueHooks by base {
            override fun takesOver(tag: String): Boolean = tag == continued || base.takesOver(tag)

            override suspend fun Dialogue.onAction(tag: String) {
                if (tag == continued) {
                    QuestDialogueRunner(base, speakers).run(this, then)
                } else {
                    with(base) { onAction(tag) }
                }
            }
        }
    }

    /* Tomas Lawry */

    private suspend fun ProtectedAccess.talkTomas(npc: Npc) {
        when {
            state == 0 -> startTomas(npc)
            state == LETTER_GIVEN -> section(npc, "Talking to Tomas again (2)")
            state >= TASKED && carries(QotObjs.letter) -> handInLetter(npc)
            else -> section(npc, "Talking to Tomas again")
        }
    }

    private suspend fun ProtectedAccess.startTomas(npc: Npc) {
        val meets = meetsRequirements()
        val base =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have the requirements to start the quest:" to { !meets },
                        "If the player has the requirements to start the quest:" to { meets },
                    ),
                options = mapOf("Yes." to { if (meets && state == 0) setState(STARTED) }),
            )
        // "Anything I can help with?" goes on "below" into the "I'm looking for a quest." story.
        val story = tail("Talking to Tomas", "Port Piscarilius is home to various gangs.")
        section(npc, "Talking to Tomas", continuing(base, "below", story))
    }

    private suspend fun ProtectedAccess.handInLetter(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "Tomas takes the letter." to {
                            if (carries(QotObjs.letter) && state in TASKED..LETTER_FOUND) {
                                invDel(inv, QotObjs.letter, 1)
                                setState(LETTER_GIVEN)
                            }
                            false
                        }
                    )
            )
        section(npc, "Returning to Tomas", hooks)
    }

    /* The poor looking men and women */

    private suspend fun ProtectedAccess.talkCitizen(npc: Npc) {
        if (state != STARTED) {
            section(npc, "Talking to the poor looking man/woman again")
            return
        }
        val hooks =
            SimpleQuestHooks(
                rewrites = { text ->
                    if (text.startsWith(ROBERT_NAMED) && state == STARTED) setState(CITIZEN)
                    text
                }
            )
        section(npc, "Talking to the poor looking man/woman", hooks)
    }

    /* Robert O'Reilly */

    private suspend fun ProtectedAccess.talkRobert(npc: Npc) {
        when {
            state >= STEW_GIVEN -> section(npc, "Talking to Robert again after giving him stew")
            state == ROBERT_ASKED -> section(npc, "Talking to Robert again before giving him stew", stewHooks())
            else -> section(npc, "Talking to Robert", stewHooks())
        }
    }

    private fun ProtectedAccess.stewHooks(): SimpleQuestHooks {
        val hasStew = { carries(QotObjs.stew) }
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player doesn't already have stew in their inventory:" to { !hasStew() },
                    "If the player already has stew in their inventory:" to hasStew,
                    "If the player doesn't have stew in their inventory:" to { !hasStew() },
                    "If the player has stew in their inventory:" to hasStew,
                ),
            boxes =
                mapOf(
                    "You give Robert O'Reilly some stew." to {
                        if (carries(QotObjs.stew) && state < STEW_GIVEN) {
                            invDel(inv, QotObjs.stew, 1)
                            setState(STEW_GIVEN)
                        }
                        false
                    }
                ),
            rewrites = { text ->
                if (text.startsWith(STEW_PRICE) && state < ROBERT_ASKED) setState(ROBERT_ASKED)
                text
            },
        )
    }

    /* Devan Rutter */

    private suspend fun ProtectedAccess.talkDevan(npc: Npc) {
        when {
            state < KILL_ORDER -> {
                val order: suspend () -> Unit = { if (state < KILL_ORDER) setState(KILL_ORDER) }
                val hooks =
                    SimpleQuestHooks(
                        options = mapOf("Nope, sounds good to me." to order, "I don't think I can do it." to order)
                    )
                section(npc, "Talking to Devan", hooks)
            }
            state == KILL_ORDER -> section(npc, "Talking to Devan again")
            state == KILLED -> {
                val hooks =
                    SimpleQuestHooks(
                        rewrites = { text ->
                            if (text.startsWith(CONRAD_DEAD) && state == KILLED) setState(ADMITTED)
                            text
                        }
                    )
                section(npc, "Returning to Devan", hooks)
            }
            else -> section(npc, "Talking to Devan again (2)")
        }
    }

    /* Conrad King */

    private suspend fun ProtectedAccess.murder(target: Npc) {
        if (state != KILL_ORDER) return
        val kill = dialogue.section("Killing Conrad King")
        val title = (kill.first { it is Node.Select } as Node.Select).title
        val brutally = kill.filterIsInstance<Node.Option>().first { it.label == "Brutally" }
        val softly = kill.filterIsInstance<Node.Option>().first { it.label == "Softly" }
        startDialogue(target) {
            val picked = choice2(brutally.label, brutally, softly.label, softly, title = title)
            if (state == KILL_ORDER) setState(KILLED)
            target.say(random.ambient().pick(CONRAD_LAST_WORDS))
            mesbox((picked.children.first { it is Node.Box } as Node.Box).text)
        }
    }

    /* The Queen of Thieves / Lady Shauna Piscarilius */

    private suspend fun ProtectedAccess.talkQueen(npc: Npc) {
        when {
            state <= ADMITTED -> section(npc, "Talking to The Queen of Thieves", queenHooks())
            state == REVEALED -> {
                val rest = tail("Talking to The Queen of Thieves", "That does sound odd.")
                val hooks = continuing(queenHooks(), "above", rest)
                section(npc, "Interrupting The Queen of Thieves after she reveals who she is", hooks)
            }
            state < LETTER_GIVEN -> section(npc, "Talking to The Queen of Thieves again")
            else -> finish(npc)
        }
    }

    private fun ProtectedAccess.queenHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            rewrites = { text ->
                when {
                    text.startsWith(REVEAL) && state < REVEALED -> setState(REVEALED)
                    text.startsWith(GET_LOST) && state < TASKED -> setState(TASKED)
                }
                text
            }
        )

    private suspend fun ProtectedAccess.finish(npc: Npc) {
        var rewarded = false
        val hooks =
            SimpleQuestHooks(
                rewrites = { text ->
                    if (text.startsWith(REWARD_LINE)) rewarded = true
                    text
                }
            )
        commitOnClose({ if (rewarded) reward() }) { section(npc, "Returning to Lady Piscarilius", hooks) }
    }

    private fun ProtectedAccess.reward() {
        if (state != LETTER_GIVEN) return
        statAdvance(stats.thieving, REWARD_XP * xpMods.get(player, stats.thieving))
        invAddOrDrop(objRepo, objs.coins, REWARD_COINS)
        invAddOrDrop(objRepo, QotObjs.page)
        completeQuest(QUEEN_OF_THIEVES)
    }

    /** Not carried, not banked, and not in the memoirs yet (their `piscarilius_page` bit). */
    private fun ProtectedAccess.pageLost(): Boolean =
        !carries(QotObjs.page) && invTotal(bank, QotObjs.page) == 0 && player.vars[QotVarBits.memoir_page] == 0

    /* The Warrens tent and Councillor Hughes' chest */

    private suspend fun ProtectedAccess.tentDoor(door: BoundLocInfo) {
        val inside = sameSideOfWall(door, player.coords, QUEEN_TILE)
        if (!inside && state < KILLED && !player.isQuestComplete(QUEEN_OF_THIEVES)) {
            mes("You can't go in there yet.") // Authored (not Wiki).
            return
        }
        passThroughWall(door)
    }

    private suspend fun ProtectedAccess.picklock() {
        when {
            state < TASKED -> {
                mes("You have no reason to break into this chest.") // Authored (not Wiki).
                return
            }
            state >= LETTER_GIVEN || carries(QotObjs.letter) -> {
                mes("There's nothing else of interest in the chest.") // Authored (not Wiki).
                return
            }
            inv.isFull() -> {
                mes("You don't have enough inventory space.") // Authored (not Wiki).
                return
            }
        }
        // Authored lines (the Wiki only says the lock may take several tries).
        mes("You attempt to pick the lock on the chest.") // Authored (not Wiki).
        anim(seqs.human_pickuptable)
        delay(2)
        if (!with(ThievingHooks) { thievingRoll(LOCK_LOW, LOCK_HIGH) }) {
            mes("You fail to pick the lock.") // Authored (not Wiki).
            return
        }
        mes("You manage to pick the lock.") // Authored (not Wiki).
        invAdd(inv, QotObjs.letter, 1)
        if (state == TASKED) setState(LETTER_FOUND)
        mes("You find a letter inside the chest.") // Authored (not Wiki).
    }

    companion object {
        const val STARTED = 1
        const val CITIZEN = 2
        const val ROBERT_ASKED = 3
        const val STEW_GIVEN = 4
        /** Cache: `piscquest_target` shows Conrad King only at 6. */
        const val KILL_ORDER = 6
        const val KILLED = 7
        const val ADMITTED = 8
        const val REVEALED = 9
        const val TASKED = 10
        const val LETTER_FOUND = 11
        const val LETTER_GIVEN = 12
        /** Cache db end state; `piscquest_official` hides Tomas from 13. */
        const val COMPLETE = 13

        private const val THIEVING_LEVEL = 20
        private const val REWARD_XP = 2000.0
        private const val REWARD_COINS = 2000

        /** Authored: the chest's lock odds (Wiki: "You may have to click the lock multiple times"). */
        private const val LOCK_LOW = 120
        private const val LOCK_HIGH = 256

        /** Transcript lines that move the state as they are shown. */
        private const val ROBERT_NAMED = "However, word on the streets is that Robert O'Reilly"
        private const val STEW_PRICE = "It's been too long since I've eaten some proper food."
        private const val CONRAD_DEAD = "Word on the streets is that Conrad King has met his maker."
        private const val REVEAL = "You are clearly fairly new to Kourend, so you might"
        private const val GET_LOST = "Now get lost."
        private const val REWARD_LINE = "This is only the beginning though."

        /** OSRS Wiki map pin: Lady Shauna Piscarilius inside the tent (Warrens). */
        private val QUEEN_TILE = CoordGrid(1764, 10156, 0)

        // wiki: Conrad King (trivia: his last words, "I'm coming Elizabeth!" and the others)
        private val CONRAD_LAST_WORDS = listOf("I'm coming Elizabeth!", "Here I go!", "Not like this!", "Oh, wow!")

        // wiki: Transcript:Letter (The Queen of Thieves)
        private const val LETTER_TEXT =
            "Child of Yama,<br><br>I have left the items you requested at the usual drop-off, courtesy of the " +
                "Kourend Treasury. It goes without saying, but I trust you will make our master aware of who " +
                "is funding his return.<br><br>Regards,<br>Sophia Hughes"

        val QUEEN_OF_THIEVES =
            QuestDef(
                name = "The Queen of Thieves",
                varbit = { QotVarBits.progress },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("2,000 Thieving XP", "2,000 coins"),
                scrollObj = { QotObjs.letter },
                listRow = "quest_queenofthieves",
            )
    }
}

// Every cache ref The Queen of Thieves uses.

internal object QotNpcs : NpcReferences() {
    /* Tomas Lawry: base multinpc (no ops, on `piscquest` 0-12) and its child. */
    val tomas = find("piscquest_official")
    val tomas_visible = find("piscquest_official_visible")

    val robert = find("piscquest_citizen")
    val devan = find("piscquest_thug")

    /* Conrad King: base multinpc (no ops, shown at `piscquest` 6) and its child (Murder). */
    val conrad = find("piscquest_target")

    /* The tent: base multinpc on `piscquest_queen_vis` (0 the Queen of Thieves, 1 Lady Shauna). */
    val queen = find("piscquest_queen")
    val queen_pre = find("piscquest_queen_prequest")
    val queen_post = find("piscquest_queen_postquest")

    /* The poor looking men and women of Port Piscarilius. */
    val citizens: List<NpcType> =
        listOf(
            find("piscarilius_poor_citizen"),
            find("piscarilius_poor_citizen_2"),
            find("piscarilius_poor_citizen_female"),
            find("piscarilius_poor_citizen_female_2"),
            find("piscarilius_poor_citizen_female_3"),
        )
}

internal object QotObjs : ObjReferences() {
    val letter = find("piscquest_documents")
    val stew = find("stew")
    /** "The Fisher's Flute", the reward's page for Kharedst's memoirs. */
    val page = find("veos_memoirs_pisc_page")
}

internal object QotLocs : LocReferences() {
    val tent_door = find("piscquest_tentdoor")
    /** Councillor Hughes' chest as `piscquest_chest_closed` shows it before A Kingdom Divided. */
    val chest = find("piscquest_chest_closed_picklock")
}

internal object QotVarBits : VarBitReferences() {
    val progress = find("piscquest")
    val queen_vis = find("piscquest_queen_vis")
    /** Set once the page is in Kharedst's memoirs (clientofkourend KharedstsMemoirs). */
    val memoir_page = find("piscarilius_page")
}
