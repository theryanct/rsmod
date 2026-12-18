package org.rsmod.content.quests.makinghistory

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDigSpots
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.ghostsahoy.wearingGhostspeak
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Making History (OSRS Wiki). The quest list reads varbit `makinghistory_prog` (cs2 4024; end
 * state 4): 0 not started, 1 started, 2 Jorral's letter, 3 King Lathas's letter, 4 complete. The
 * three leads use the cache's sub-varbits on the same varp (`makinghistory`, 604):
 * - `makinghistory_trader_prog` (Erin): 1 key lent, 2 chest dug up, 3 journal, 4 journal delivered.
 * - `makinghistory_ghost_prog` (Droalak): 1 asked for the amulet, 2 Melina forgave him, 3 scroll,
 *   4 scroll delivered.
 * - `makinghistory_warr_prog` (Dron): 1 Blanin's tips, 2 Dron told the story, 3 story delivered.
 * - `makinghistory_melina_pres` / `makinghistory_droalak_pres` = 1 hide the ghosts (they pass on);
 *   `makinghistory_objloc` = 1 turns the outpost's crates into the museum displays at the end.
 *
 * Jorral (the outpost, 2436,3346) sends you to Erin the silver merchant (East Ardougne market),
 * Droalak (Port Phasmatys; ghostspeak needed) and Dron (Rellekka; his brother Blanin tells you how
 * to answer him). Erin's enchanted key "Feel"s hot/cold towards the chest buried north of Castle
 * Wars (2442,3139); dig there, then use the key on the chest for the journal. Melina takes a strung
 * sapphire amulet; Droalak then gives his scroll. With all three reported, Jorral writes to King
 * Lathas (Ardougne castle, 1st floor), who writes back. 3 QP, 1,000 Crafting and Prayer xp, 750
 * coins; the enchanted key is kept.
 *
 * Simplified (Authored, not Wiki):
 * - Dron wanders Rellekka on a schedule; here he stays at his existing spawn (2659,3701).
 * - No intro cutscene; the master clue line on Jorral is never true (the clue module handles Jorral
 *   for clues); Erin's "Yes please." points at Trade. The stolen-from-stall branch on Erin is never
 *   taken here: his refusal overheads run before any conversation (QuestTalk gate,
 *   StallOwnerRefusals).
 * - The key's "steaming" spot and the dig spot are the chest tile +-1; distances are Chebyshev, and
 *   other levels or underground count as more than 200 tiles.
 * - Lost items are re-issued from inventory checks only (Erin's key, the chest by digging again,
 *   Droalak's scroll, both letters); a lost journal is replaced by digging up the chest again.
 * - Droalak's post-quest goodbye is available once the scroll is delivered; Morytania legs don't
 *   count as ghostspeak; the journal/scroll "Read", the museum bookcase and Historian Minas's kudos
 *   and lamp are not built.
 */
class MakingHistory
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val rng: GameRandom,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(MakingHistory::class.java, "making_history") }

    /** Dron's four wrong-answer lines (the transcript's "If the player chooses the wrong option"). */
    private val wrongLines: List<String> by lazy {
        dialogue
            .section("If the player chooses the wrong option")
            .flatMap { it.children }
            .filterIsInstance<QuestDialogue.Node.Line>()
            .map { it.text }
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, MhNpcs.jorral, MAKING_HISTORY, wants = { true }) { talkJorral(it) }
            register(npcTypes, MhNpcs.erin, MAKING_HISTORY, wants = { stage in STARTED until COMPLETE && trader < DELIVERED }) {
                talkErin(it)
            }
            register(npcTypes, MhNpcs.droalak, MAKING_HISTORY, wants = { stage >= STARTED }) { talkDroalak(it) }
            register(npcTypes, MhNpcs.melina, MAKING_HISTORY, wants = { stage >= STARTED && ghost <= GHOST_ASKED }) {
                talkMelina(it)
            }
            register(npcTypes, MhNpcs.blanin, MAKING_HISTORY, wants = { stage in STARTED until COMPLETE }) {
                section(it, "Talking to Blanin")
                if (warr < WARR_TIPS) setBit(MhVarBits.warr, WARR_TIPS)
            }
            register(npcTypes, MhNpcs.dron, MAKING_HISTORY, wants = { stage in STARTED until COMPLETE }) { talkDron(it) }
            register(npcTypes, MhNpcs.lathas, MAKING_HISTORY, wants = { stage == LETTER || stage == KING_LETTER }) {
                talkLathas(it)
            }
        }
        onHeldOpLabel(objTypes, MhObjs.key, "Feel") { feelKey() }
        onOpHeldU(MhObjs.key, MhObjs.chest) { openChest() }
        QuestDigSpots.register { digChest() }
        // QUEST BLOCK 4: every Talk-to hand-in also works as Use-item-on-npc.
        with(HandIns) {
            useOnTalk(MhNpcs.lathas, MhObjs.letter1)
            useOnTalk(MhNpcs.jorral, MhObjs.journal, MhObjs.letter2, MhObjs.scroll)
            useOnTalk(MhNpcs.melina, MhObjs.strung_sapphire)
        }
    }

    private val ProtectedAccess.stage: Int
        get() = player.questState(MAKING_HISTORY)

    private val ProtectedAccess.trader: Int
        get() = player.vars[MhVarBits.trader]

    private val ProtectedAccess.ghost: Int
        get() = player.vars[MhVarBits.ghost]

    private val ProtectedAccess.warr: Int
        get() = player.vars[MhVarBits.warr]

    private fun ProtectedAccess.setBit(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    private fun ProtectedAccess.give(obj: ObjType) {
        invAddOrDrop(objRepo, obj)
    }

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) {
        runQuestSection(npc, dialogue, title, hooks)
    }

    /* Jorral */

    private suspend fun ProtectedAccess.talkJorral(npc: Npc) {
        when (stage) {
            0 -> startJorral(npc)
            STARTED -> reportToJorral(npc)
            LETTER ->
                if (carries(MhObjs.letter1)) {
                    section(npc, "Talking to Jorral again")
                } else {
                    var handed = false
                    section(npc, "Asking Jorral for another letter", SimpleQuestHooks(actions = mapOf("give letter" to { handed = true })))
                    if (handed && !carries(MhObjs.letter1)) give(MhObjs.letter1)
                }
            KING_LETTER -> finishWithJorral(npc)
            else -> section(npc, "After completing Making History")
        }
    }

    private suspend fun ProtectedAccess.startJorral(npc: Npc) {
        val meets = player.isQuestComplete(PRIEST_IN_PERIL) && player.isQuestComplete(RESTLESS_GHOST)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has a master clue with instructions to talk to Jorral:" to { false },
                        "If the player does not meet the requirements for Making History:" to { !meets },
                        "If the player meets the requirements for Making History:" to { meets },
                    ),
                // Started in the hook, so walking off during the help menu keeps it.
                options = mapOf("Yes." to { if (stage == 0) player.setQuestState(MAKING_HISTORY, STARTED) }),
            )
        section(npc, "Talking to Jorral", hooks)
    }

    private suspend fun ProtectedAccess.reportToJorral(npc: Npc) {
        var reported = false
        if (trader == JOURNAL && carries(MhObjs.journal)) {
            section(npc, "Delivering the journal to Jorral")
            invDel(inv, MhObjs.journal)
            setBit(MhVarBits.trader, DELIVERED)
            reported = true
        }
        if (ghost == SCROLL && carries(MhObjs.scroll)) {
            section(npc, "Delivering the scroll to Jorral")
            invDel(inv, MhObjs.scroll)
            setBit(MhVarBits.ghost, DELIVERED)
            reported = true
        }
        if (warr == WARR_TOLD) {
            section(npc, "Talking to Jorral after receiving information from Dron")
            setBit(MhVarBits.warr, WARR_DELIVERED)
            reported = true
        }
        when {
            trader == DELIVERED && ghost == DELIVERED && warr == WARR_DELIVERED -> lastPerson(npc)
            reported -> return
            trader == CHEST && carries(MhObjs.chest) -> section(npc, "Talking to Jorral after finding the chest")
            else -> section(npc, "Talking to Jorral again after getting the information")
        }
    }

    private suspend fun ProtectedAccess.lastPerson(npc: Npc) {
        val room = inv.freeSpace() > 0
        var handed = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have enough inventory space for the letter:" to { !room },
                        "If the player has one free inventory space:" to { room },
                    ),
                actions = mapOf("give letter" to { handed = true }),
            )
        section(npc, "After talking to the last person", hooks)
        if (handed && stage == STARTED) {
            give(MhObjs.letter1)
            player.setQuestState(MAKING_HISTORY, LETTER)
        }
    }

    private suspend fun ProtectedAccess.finishWithJorral(npc: Npc) {
        val has = carries(MhObjs.letter2)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player forgot to get the letter from King Lathas:" to { !has },
                        "If the player has the letter from King Lathas:" to { has },
                    )
            )
        section(npc, "Delivering the letter to Jorral", hooks)
        if (!has || !carries(MhObjs.letter2) || player.isQuestComplete(MAKING_HISTORY)) return
        invDel(inv, MhObjs.letter2)
        statAdvance(stats.crafting, REWARD_XP * xpMods.get(player, stats.crafting))
        statAdvance(stats.prayer, REWARD_XP * xpMods.get(player, stats.prayer))
        invAddOrDrop(objRepo, MhObjs.coins, REWARD_COINS)
        if (!carries(MhObjs.key)) give(MhObjs.key)
        setBit(MhVarBits.objloc, 1)
        completeQuest(MAKING_HISTORY)
    }

    /* Erin and the enchanted key */

    private suspend fun ProtectedAccess.talkErin(npc: Npc) {
        var ask = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player talks to the silver merchant after stealing from his stall:" to { false },
                        "If the player talks to the silver merchant without stealing from his stall:" to { true },
                    ),
                options =
                    mapOf(
                        "Ask about the outpost." to { ask = true },
                        // Authored (not Wiki): the stall's wares are on Erin's Trade option.
                        "Yes please." to { mes("Erin's silver is on his Trade option.") },
                    ),
            )
        when {
            trader == 0 -> {
                section(npc, "Talking to Erin", hooks)
                if (ask && trader == 0) {
                    give(MhObjs.key)
                    setBit(MhVarBits.trader, KEY)
                }
            }
            trader == JOURNAL && carries(MhObjs.journal) -> section(npc, "Showing Erin the journal", hooks)
            else -> {
                section(npc, "Talking to Erin again", hooks)
                if (ask && !carries(MhObjs.key)) {
                    give(MhObjs.key)
                    mes("Erin gives you his spare enchanted key.") // Authored (not Wiki).
                }
            }
        }
    }

    private suspend fun ProtectedAccess.feelKey() {
        // After the quest, the key's readings belong to The Enchanted Key miniquest.
        if (player.isQuestComplete(MAKING_HISTORY) && MakingHistoryKeyHooks.afterQuestFeel?.invoke(this) == true) return
        val after = trader >= DELIVERED || player.isQuestComplete(MAKING_HISTORY)
        val chest = carries(MhObjs.chest)
        val journal = carries(MhObjs.journal)
        if (after || chest || journal) {
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If the player feels the key while the chest is in their inventory:" to { !after && chest },
                            "If the player feels the key after delivering the journal:" to { after },
                            "If the player feels the key while the journal is in their inventory:" to { !after && journal },
                        )
                )
            section(null, "Feeling the key after finding the chest", hooks)
            return
        }
        if (stage < STARTED || trader < KEY) return
        val band = band(player.coords)
        val previous = lastBand[player]
        lastBand[player] = band
        if (previous == null || band == STEAMING || band == previous) {
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If the journal is below the player's feet:" to { band == STEAMING },
                            "If the player is within 50 tiles from the journal:" to { band == 1 },
                            "If the player is within 100 tiles from the journal:" to { band == 2 },
                            "If the player is within 150 tiles from the journal:" to { band == 3 },
                            "If the player is within 200 tiles from the journal:" to { band == 4 },
                            "If the player is more than 200 tiles from the journal:" to { band == FREEZING },
                        )
                )
            section(null, "Interacting with the key for the first time", hooks)
            return
        }
        val closer = band < previous
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is within 50 tiles and moves further away:" to { band == 1 && !closer },
                        "If the player is within 50 tiles and moves closer:" to { band == 1 && closer },
                        "If the player is within 100 tiles and moves further away:" to { band == 2 && !closer },
                        "If the player is within 100 tiles and moves closer:" to { band == 2 && closer },
                        "If the player is within 150 tiles and moves further away:" to { band == 3 && !closer },
                        "If the player is within 150 tiles and moves closer:" to { band == 3 && closer },
                        "If the player is within 200 tiles and moves further away:" to { band == 4 && !closer },
                        "If the player is within 200 tiles and moves closer:" to { band == 4 && closer },
                        "If the player is more than 200 tiles and moves further away:" to { band == FREEZING && !closer },
                        "If the player is more than 200 tiles and moves closer:" to { band == FREEZING && closer },
                    )
            )
        section(null, "After interacting with the key", hooks)
    }

    /** 0 steaming, 1 burning hot (<= 50 tiles), 2 hot, 3 warm, 4 cold, 5 freezing (> 200). */
    private fun band(at: CoordGrid): Int {
        if (at.level != CHEST_SPOT.level || at.z >= UNDERGROUND_Z) return FREEZING
        val distance = at.chebyshevDistance(CHEST_SPOT)
        return when {
            distance <= SPOT_RADIUS -> STEAMING
            distance <= 50 -> 1
            distance <= 100 -> 2
            distance <= 150 -> 3
            distance <= 200 -> 4
            else -> FREEZING
        }
    }

    /** The chest north of Castle Wars (via [QuestDigSpots]); needs the key in the inventory. */
    private suspend fun ProtectedAccess.digChest(): Boolean {
        val here = player.coords
        if (here.level != CHEST_SPOT.level || here.chebyshevDistance(CHEST_SPOT) > SPOT_RADIUS) return false
        if (stage != STARTED || trader !in KEY..JOURNAL || !carries(MhObjs.key)) return false
        if (carries(MhObjs.chest) || carries(MhObjs.journal)) return false
        section(null, "Digging up the chest")
        give(MhObjs.chest)
        if (trader < CHEST) setBit(MhVarBits.trader, CHEST)
        return true
    }

    private suspend fun ProtectedAccess.openChest() {
        if (!carries(MhObjs.chest) || !carries(MhObjs.key)) return
        section(null, "Opening the chest")
        invDel(inv, MhObjs.chest)
        give(MhObjs.journal)
        if (trader < JOURNAL) setBit(MhVarBits.trader, JOURNAL)
    }

    /* Droalak and Melina */

    private suspend fun ProtectedAccess.talkDroalak(npc: Npc) {
        val wearing = wearingGhostspeak()
        val unstrung = carries(MhObjs.unstrung_sapphire)
        val strung = carries(MhObjs.strung_sapphire)
        val hasScroll = carries(MhObjs.scroll)
        var handed = false
        var gone = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have the ghostspeak amulet equipped:" to { !wearing },
                        "If the player does not have a ghostspeak amulet equipped:" to { !wearing },
                        "If the player talks to Droalak with the amulet equipped:" to { ghost == 0 },
                        "If the player speaks to them again with the amulet equipped:" to { true },
                        "If the player has an unstrung sapphire amulet:" to { unstrung },
                        "If the player has a strung sapphire amulet:" to { strung },
                        "If the player has another amulet or no amulet:" to { true },
                        "If the player has a ghostspeak amulet equipped:" to { true },
                        "If the player talks to Droalak with the scroll in their inventory:" to { hasScroll },
                        "If the player has lost the scroll:" to { true },
                    ),
                actions = mapOf("give scroll" to { handed = true }, "Drolak disappears." to { gone = true }),
            )
        when {
            !wearing || ghost <= GHOST_ASKED -> {
                section(npc, "Talking to Droalak", hooks)
                if (wearing && ghost == 0) setBit(MhVarBits.ghost, GHOST_ASKED)
            }
            ghost == GHOST_FORGIVEN -> section(npc, "Talking to Droalak again", hooks)
            ghost == SCROLL -> section(npc, "Talking to Droalak after receiving the scroll", hooks)
            else -> section(npc, "Talking to Drolak", hooks)
        }
        if (handed && ghost in GHOST_FORGIVEN..SCROLL && !carries(MhObjs.scroll)) {
            give(MhObjs.scroll)
            setBit(MhVarBits.ghost, SCROLL)
        }
        if (gone) setBit(MhVarBits.droalak_pres, 1)
    }

    private suspend fun ProtectedAccess.talkMelina(npc: Npc) {
        val wearing = wearingGhostspeak()
        val ready = ghost == GHOST_ASKED && carries(MhObjs.strung_sapphire)
        var forgiven = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player talks to Melina without a ghostspeak amulet equipped:" to { !wearing },
                        "If the player talks to Melina with a ghostspeak amulet equipped:" to { wearing },
                        "If the player has an unstrung sapphire amulet or another amulet:" to { !ready },
                        "If the player has an strung sapphire amulet in their inventory:" to { ready },
                    ),
                actions = mapOf("Melina disappears, taking the player's sapphire amulet." to { forgiven = true }),
            )
        section(npc, "Talking to Melina", hooks)
        if (forgiven && ghost == GHOST_ASKED && carries(MhObjs.strung_sapphire)) {
            invDel(inv, MhObjs.strung_sapphire)
            setBit(MhVarBits.ghost, GHOST_FORGIVEN)
            setBit(MhVarBits.melina_pres, 1)
        }
    }

    /* Dron */

    private suspend fun ProtectedAccess.talkDron(npc: Npc) {
        if (warr < WARR_TIPS) {
            section(npc, "Talking to Dron")
            return
        }
        val hooks =
            object : QuestDialogueHooks {
                override suspend fun Dialogue.onOption(label: String) {
                    // Recorded on the last answer, before Dron's long story.
                    if (label == PASS_OPTION && warr < WARR_TOLD) setBit(MhVarBits.warr, WARR_TOLD)
                }

                override suspend fun Dialogue.onAction(tag: String) {
                    if (tag == WRONG_ACTION) chatNpc(angry, rng.pick(wrongLines))
                }
            }
        section(npc, "Talking to Dron again", hooks)
    }

    /* King Lathas */

    private suspend fun ProtectedAccess.talkLathas(npc: Npc) {
        if (stage == KING_LETTER && carries(MhObjs.letter2)) {
            section(npc, "Talking to King Lathas again")
            return
        }
        val letter1 = carries(MhObjs.letter1)
        var handed = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player forgot to get the letter from Jorral:" to { stage == LETTER && !letter1 },
                        "If the player has the letter from Jorral:" to { stage == LETTER && letter1 },
                        "If the player loses the letter:" to { stage == KING_LETTER },
                    ),
                actions = mapOf("give letter" to { handed = true }),
            )
        section(npc, "Talking to King Lathas", hooks)
        if (!handed) return
        if (stage == LETTER && carries(MhObjs.letter1)) {
            invDel(inv, MhObjs.letter1)
            give(MhObjs.letter2)
            player.setQuestState(MAKING_HISTORY, KING_LETTER)
        } else if (stage == KING_LETTER && !carries(MhObjs.letter2)) {
            give(MhObjs.letter2)
        }
    }

    companion object {
        const val STARTED = 1
        const val LETTER = 2
        const val KING_LETTER = 3
        const val COMPLETE = 4

        /* makinghistory_trader_prog / makinghistory_ghost_prog */
        private const val KEY = 1
        private const val CHEST = 2
        private const val JOURNAL = 3
        private const val GHOST_ASKED = 1
        private const val GHOST_FORGIVEN = 2
        private const val SCROLL = 3
        private const val DELIVERED = 4

        /* makinghistory_warr_prog */
        private const val WARR_TIPS = 1
        private const val WARR_TOLD = 2
        private const val WARR_DELIVERED = 3

        private const val REWARD_XP = 1000.0
        private const val REWARD_COINS = 750
        private const val STEAMING = 0
        private const val FREEZING = 5
        private const val SPOT_RADIUS = 1
        private const val UNDERGROUND_Z = 6400

        private const val PASS_OPTION = "12, but what does that have to do with anything?"
        private const val WRONG_ACTION = "A random incorrect dialogue from below is shown."

        /** The buried chest (Wiki quick guide map, north of Castle Wars). */
        private val CHEST_SPOT = CoordGrid(2442, 3139, 0)

        /** Each player's last key reading, for "warmer/colder than last time". */
        private val lastBand = WeakHashMap<Player, Int>()

        val MAKING_HISTORY =
            QuestDef(
                name = "Making History",
                varbit = { MhVarBits.quest },
                complete = COMPLETE,
                questPoints = 3,
                rewards = listOf("1,000 Crafting XP", "1,000 Prayer XP", "750 Coins", "Enchanted key"),
                scrollObj = { MhObjs.key },
            )
    }
}

/**
 * Uses of the enchanted key that other content owns after Making History (the key's "Feel" stays
 * bound here): The Enchanted Key miniquest sets [afterQuestFeel] at startup (one slot, so a later
 * boot replaces it). `true` = it handled the Feel.
 */
public object MakingHistoryKeyHooks {
    @Volatile public var afterQuestFeel: (suspend ProtectedAccess.() -> Boolean)? = null
}

// Every cache ref Making History uses (re-check after cache updates).

internal object MhNpcs : NpcReferences() {
    val jorral = find("makinghistory_jorral")
    val erin = find("silver_merchant_ardougne")
    /** Child of makinghistory_droalak_multi (visible while makinghistory_droalak_pres is 0). */
    val droalak = find("makinghistory_droalak")
    /** Child of makinghistory_melina_multi (visible while makinghistory_melina_pres is 0). */
    val melina = find("makinghistory_melina")
    val dron = find("makinghistory_dron")
    val blanin = find("makinghistory_blanin")
    /** Child of kinglathas (sote 0-48); Biohazard registers the same npc through QuestTalk. */
    val lathas = find("kinglathas_vis")
}

internal object MhObjs : ObjReferences() {
    val key = find("makinghistory_key")
    val journal = find("makinghistory_journal")
    val letter1 = find("makinghistory_letter1")
    val letter2 = find("makinghistory_letter2")
    val scroll = find("makinghistory_scroll1")
    val chest = find("makinghistory_chest")
    val strung_sapphire = find("strung_sapphire_amulet")
    val unstrung_sapphire = find("unstrung_sapphire_amulet")
    val coins = find("coins")
}

internal object MhVarBits : VarBitReferences() {
    val quest = find("makinghistory_prog")
    val trader = find("makinghistory_trader_prog")
    val warr = find("makinghistory_warr_prog")
    val ghost = find("makinghistory_ghost_prog")
    val melina_pres = find("makinghistory_melina_pres")
    val droalak_pres = find("makinghistory_droalak_pres")
    val objloc = find("makinghistory_objloc")
}
