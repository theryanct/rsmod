package org.rsmod.content.quests.entertheabyss

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.shops.Shops
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.grantQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.showQuestComplete
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.templeoftheeye.TempleOfTheEye.Companion.TEMPLE_OF_THE_EYE
import org.rsmod.content.skills.runecraft.ScryingOrbFilledEvent
import org.rsmod.content.skills.runecraft.enterAbyss
import org.rsmod.content.skills.runecraft.essenceSpotsCharged
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Enter the Abyss (OSRS Wiki miniquest). Progress is the cache varp `abyssal_miniquest` (dbrow
 * `miniquest_entertheabyss`, end state 4; the Mage of Zamorak multinpcs read it). Stages follow
 * Quest Helper's (EnterTheAbyss.java): 1 met the mage in the Wilderness (the Varrock mage,
 * `rcu_zammy_mage1_edge`, shows from here), 2 has the scrying orb, 3 the orb is charged
 * (runecraft's [ScryingOrbFilledEvent]), 4 complete. "I need to think about it" is remembered in
 * server varp `eta_thinking` (65045), not a stage. Requires Rune Mysteries.
 *
 * The orb is charged by teleporting to the rune essence mine from three different teleporters
 * (runecraft `EssenceMine`, cache varbits `rcu_essencespot_*`); a lost orb is replaced (empty) and
 * keeps the charges. Rewards (handed over with the orb, in one step): 1,000 Runecraft xp, the
 * abyssal book, a small pouch, and Abyss access: the Wilderness mage's Teleport op / "Could you
 * teleport me to the Abyss?" (runecraft `Abyss`).
 *
 * Also owns the Mage of Zamorak's standard dialogue (both mages) and Battle Runes after the
 * miniquest (the generic shop binds only the pre-miniquest variant). The Varrock mage's Talk-to is
 * forwarded to the Wilderness variant's conversations, so Wanted! and Temple of the Eye work at both.
 *
 * Simplified: god items are recognised by name (any worn item named Saradomin/Guthix); "If this is
 * the first time using this option" (Temple of the Eye's incantation) is remembered per session.
 */
class EnterTheAbyss
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val shops: Shops,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(EnterTheAbyss::class.java, "enter_the_abyss") }
    private val standard by lazy { QuestDialogue.load(EnterTheAbyss::class.java, "mage_of_zamorak") }

    /** Players who heard the mage on the incantation this session (Wiki "first time" branch). */
    private val heardIncantation = HashSet<String>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for (mage in EtaNpcs.wild_mages) {
                register(npcTypes, mage, ENTER_THE_ABYSS, wants = { state < COMPLETE }) { talkMage(it) }
                default(npcTypes, mage) { standardMage(it) }
            }
            // The Varrock mage (`rcu_zammy_mage1_edge` -> `rcu_zammy_mage1_edgeb`) has no
            // conversations of its own: it runs the Wilderness variant's (this quest, Wanted!,
            // Temple of the Eye).
            forwardBase(npcTypes, EtaNpcs.varrock_mage_vis, EtaNpcs.wild_mages.first())
        }
        if (!eventBus.isClaimed(NpcEvents.Op3::class.java, EtaNpcs.wild_mage_after.id)) {
            onNpcOpLabel(npcTypes, EtaNpcs.wild_mage_after, "Trade") { openBattleRunes() }
        }
        if (!eventBus.isClaimed(NpcEvents.Op4::class.java, EtaNpcs.wild_mage_after.id)) {
            onNpcOpLabel(npcTypes, EtaNpcs.wild_mage_after, "Teleport") { teleportToAbyss(it) }
        }
        QuestRewards.register(ENTER_THE_ABYSS) {
            invAddOrDrop(objRepo, EtaObjs.book)
            invAddOrDrop(objRepo, EtaObjs.small_pouch)
            statAdvance(stats.runecrafting, RUNECRAFT_XP * xpMods.get(player, stats.runecrafting))
        }
        JournalStages.register(ENTER_THE_ABYSS) { player -> journalStep(player) }
        // QH 3: the orb filled at the third teleporter (or later, refilled after a loss).
        onEvent<ScryingOrbFilledEvent> {
            if (player.questState(ENTER_THE_ABYSS) == ORB) player.setQuestState(ENTER_THE_ABYSS, CHARGED)
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(ENTER_THE_ABYSS)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(ENTER_THE_ABYSS, value)
    }

    private fun Npc.inWilderness(): Boolean = coords.z in WILDERNESS_Z

    /* The miniquest */

    private suspend fun ProtectedAccess.talkMage(npc: Npc) {
        if (refusesGodItems(npc)) return
        if (npc.inWilderness()) talkWilderness(npc) else talkVarrock(npc)
    }

    private suspend fun ProtectedAccess.talkWilderness(npc: Npc) {
        var shop = false
        val hooks = SimpleQuestHooks(actions = mapOf(SHOP_ACTION to { shop = true }))
        when {
            state == 0 && !player.isQuestComplete(RUNE_MYSTERIES) -> {
                // Not eligible yet: his ordinary Wilderness greeting (no Abyss teleport offered).
                val standardHooks =
                    SimpleQuestHooks(
                        options = mapOf(SHOP_OPTION to { shop = true }),
                        visibility = mapOf(TELEPORT_OPTION to { false }),
                    )
                runQuestSection(npc, standard, "Wilderness", standardHooks)
            }
            state == 0 -> {
                runQuestSection(npc, dialogue, "Speaking to the Mage of Zamorak in the Wilderness", hooks)
                setState(MET)
            }
            else -> runQuestSection(npc, dialogue, "Speaking to the Mage of Zamorak again", hooks)
        }
        if (shop) openBattleRunes()
    }

    private suspend fun ProtectedAccess.talkVarrock(npc: Npc) {
        when (state) {
            0,
            MET ->
                if (player.vars[EtaVarps.thinking] == 0) {
                    // "Because I can still help you." goes on as "Yes, but I can still help you as well."
                    // (#1643): his offer and the Deal / No deal / think menu, past its two opening lines.
                    val deal =
                        mapOf(
                            "Because I can still help you." to
                                {
                                    dialogue
                                        .branch("Speaking to the mage in the Chaos Temple", "Yes, but I can still help you as well.")
                                        .drop(2)
                                }
                        )
                    runQuestSection(npc, dialogue, "Speaking to the mage in the Chaos Temple", LoopJumpHooks(dealHooks(), deal))
                } else {
                    runQuestSection(
                        npc,
                        dialogue,
                        "Speaking to mage after choosing \"I need to think about it\" when asked to help him",
                        dealHooks(),
                    )
                }
            else -> talkWithOrb(npc)
        }
    }

    /** The deal: "I need to think about it." parks the offer; the orb hand-out starts the search. */
    private fun ProtectedAccess.dealHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has enough inventory space:" to { !inv.isFull() },
                    "If the player does not have enough inventory space:" to { inv.isFull() },
                ),
            options =
                mapOf(
                    "I need to think about it." to {
                        if (state == MET) VarPlayerIntMapSetter.set(player, EtaVarps.thinking, 1)
                    }
                ),
            actions = mapOf(ORB_ACTION to { handOrb() }),
        )

    /** Gives an (empty) orb and moves to the search, in one step (safe to close after). */
    private fun ProtectedAccess.handOrb() {
        if (!carries(EtaObjs.orb_empty) && !carries(EtaObjs.orb_full)) invAddOrDrop(objRepo, EtaObjs.orb_empty)
        if (state < ORB) setState(ORB)
    }

    private suspend fun ProtectedAccess.talkWithOrb(npc: Npc) {
        val banked = invTotal(bank, EtaObjs.orb_full) + invTotal(bank, EtaObjs.orb_empty) > 0
        when {
            carries(EtaObjs.orb_full) -> handIn(npc)
            !carries(EtaObjs.orb_empty) && invTotal(bank, EtaObjs.orb_full) > 0 ->
                runQuestSection(npc, dialogue, "Talking to the mage with the orb charged but in bank")
            else -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player lost the orb:" to { !carries(EtaObjs.orb_empty) && !banked },
                                "If the player has the orb in their inventory:" to {
                                    carries(EtaObjs.orb_empty) || banked
                                },
                            ),
                        actions = mapOf(ORB_ACTION to { handOrb() }),
                    )
                runQuestSection(npc, dialogue, "Speaking to the mage again", hooks)
            }
        }
    }

    /**
     * The hand-in. The orb, the rewards and the end state all change at the "book and a pouch"
     * box, so closing the dialogue anywhere leaves either the orb (talk again) or the finished
     * miniquest; the scroll follows the conversation.
     */
    private suspend fun ProtectedAccess.handIn(npc: Npc) {
        var finished = false
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "The Mage of Zamorak hands you a book and a pouch." to {
                            if (state < COMPLETE && carries(EtaObjs.orb_full)) {
                                invDel(inv, EtaObjs.orb_full)
                                if (player.grantQuest(ENTER_THE_ABYSS)) {
                                    with(QuestRewards) { grant(ENTER_THE_ABYSS) }
                                    finished = true
                                }
                            }
                            false
                        }
                    )
            )
        runQuestSection(npc, dialogue, "Talking to the mage with the scrying orb in backpack", hooks)
        if (finished) showQuestComplete(ENTER_THE_ABYSS)
    }

    /* The Mage of Zamorak after the miniquest (his standard dialogue) */

    private suspend fun ProtectedAccess.standardMage(npc: Npc) {
        if (refusesGodItems(npc)) return
        if (npc.inWilderness()) {
            var shop = false
            var teleport = false
            val hooks =
                SimpleQuestHooks(
                    options = mapOf(SHOP_OPTION to { shop = true }, TELEPORT_OPTION to { teleport = true }),
                    visibility = mapOf(TELEPORT_OPTION to { player.isQuestComplete(ENTER_THE_ABYSS) }),
                )
            runQuestSection(npc, standard, "Wilderness", hooks)
            when {
                teleport -> teleportToAbyss(npc)
                shop -> openBattleRunes()
            }
            return
        }
        val key = player.displayName
        val first = key !in heardIncantation
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If this is the first time using this option:" to { first },
                        "If this is not the first time using this option:" to { !first },
                    ),
                options = mapOf(INCANTATION_OPTION to { heardIncantation += key }),
                visibility = mapOf(INCANTATION_OPTION to { player.isQuestComplete(TEMPLE_OF_THE_EYE) }),
            )
        runQuestSection(npc, standard, "After completing Enter the Abyss", hooks)
    }

    /** Wiki: he won't talk to anyone wearing a Saradominist or Guthixian item. */
    private suspend fun ProtectedAccess.refusesGodItems(npc: Npc): Boolean {
        val names = worn.asSequence().filterNotNull().map { objTypes[it].name.lowercase() }.toList()
        val saradomin = names.any { "saradomin" in it }
        val guthix = names.any { "guthix" in it }
        val section =
            when {
                !saradomin && !guthix -> return false
                !npc.inWilderness() -> "In Varrock while wearing a Saradominist or Guthixian item"
                saradomin -> "In the Wilderness while wearing a Saradominist item"
                else -> "In the Wilderness while wearing a Guthxian item"
            }
        runQuestSection(npc, standard, section)
        return true
    }

    /* Battle Runes and the Abyss teleport */

    /** Battle Runes (Wiki store: post-miniquest stock; sell 100%, buy 55%, delta 0.2%). */
    private fun ProtectedAccess.openBattleRunes() {
        shops.open(
            player = player,
            title = "Battle Runes",
            shopInv = EtaInvs.battle_runes,
            buyPercentage = 55.0,
            sellPercentage = 100.0,
            changePercentage = 0.2,
        )
    }

    /** Wiki: "Veniens! Sallakar! Rinnesset!" (overhead) and into the Abyss; works under Tele Block. */
    private suspend fun ProtectedAccess.teleportToAbyss(npc: Npc) {
        if (!player.isQuestComplete(ENTER_THE_ABYSS)) return
        npc.say("Veniens! Sallakar! Rinnesset!")
        delay(2)
        enterAbyss()
        // Wilderness Easy: "Have the Mage of Zamorak teleport you to the Abyss." (the Wilderness
        // mage; Temple of the Eye's Varrock teleport doesn't count, Wiki).
        diaries.complete(player, DiaryTask.WildernessAbyss)
    }

    companion object {
        const val MET = 1
        const val ORB = 2
        const val CHARGED = 3
        const val COMPLETE = 4

        private const val RUNECRAFT_XP = 1000.0
        private const val SHOP_OPTION = "Let's see what you're selling."
        private const val TELEPORT_OPTION = "Could you teleport me to the Abyss?"
        private const val INCANTATION_OPTION = "About that incantation your initiate gave me..."
        private const val ORB_ACTION = "The Mage of Zamorak hands you an orb."
        private const val SHOP_ACTION = "Battle Runes shop opens."

        /** Wilderness (surface): the Wilderness mage stands at 3107,3555, the Varrock one at 3259,3386. */
        private val WILDERNESS_Z = 3520..3999

        val ENTER_THE_ABYSS =
            QuestDef(
                name = "Enter the Abyss",
                varp = { EtaVarps.miniquest },
                complete = COMPLETE,
                questPoints = 0,
                rewards = listOf("1,000 Runecraft XP", "An abyssal book", "A small pouch", "Access to the Abyss"),
                scrollObj = { EtaObjs.small_pouch },
                listRow = "miniquest_entertheabyss",
            )

        /**
         * Enter the Abyss finished (cache varp `abyssal_miniquest` at its end state): the check for
         * quests that require it (Wanted!, Temple of the Eye, Devious Minds).
         */
        fun isComplete(player: Player): Boolean = player.isQuestComplete(ENTER_THE_ABYSS)

        /** Journal snapshot: the Wiki Quick guide's step for each stage and orb charge. */
        private fun journalStep(player: Player): Int? {
            val state = player.questState(ENTER_THE_ABYSS)
            return when {
                state == MET -> 2
                state == ORB -> 3 + player.essenceSpotsCharged().coerceAtMost(3)
                state == CHARGED -> 6
                else -> null
            }
        }
    }
}

// Every cache ref Enter the Abyss uses (re-check after cache updates).
internal object EtaNpcs : NpcReferences() {
    /** The Wilderness mage's variants (`rcu_zammy_mage1` base): before / after the miniquest. */
    val wild_mages = listOf(find("rcu_zammy_mage1a"), find("rcu_zammy_mage1b"))
    val wild_mage_after = find("rcu_zammy_mage1b")
    /** The Varrock mage's visible variant (`rcu_zammy_mage1_edge` base, shown from stage 1). */
    val varrock_mage_vis = find("rcu_zammy_mage1_edgeb")
}

internal object EtaObjs : ObjReferences() {
    val orb_empty = find("scrying_orb_empty")
    val orb_full = find("scrying_orb_full")
    val book = find("rcu_instruction_book")
    val small_pouch = find("rcu_pouch_small")
}

internal object EtaInvs : InvReferences() {
    val battle_runes = find("darkruneshop_crap")
}

internal object EtaVarps : VarpReferences() {
    val miniquest = find("abyssal_miniquest")
    /** Server varp (65045): 1 after "I need to think about it." at stage 1 (Wiki branch). */
    val thinking = find("eta_thinking")
}

internal object EtaVarpBuilds : VarpBuilder() {
    init {
        build("eta_thinking")
    }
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
