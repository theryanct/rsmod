package org.rsmod.content.quests.deserttreasure

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseFiremakingLvl
import org.rsmod.api.player.stat.baseMagicLvl
import org.rsmod.api.player.stat.baseSlayerLvl
import org.rsmod.api.player.stat.baseThievingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.templeofikov.TempleOfIkov.Companion.TEMPLE_OF_IKOV
import org.rsmod.content.quests.touristtrap.TouristTrap.Companion.TOURIST_TRAP
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Desert Treasure I (OSRS Wiki "Desert Treasure I", "Transcript:Desert Treasure I",
 * `desert_treasure.dialogue`). Cache varbit `deserttreasure`; the stages follow Quest Helper's
 * DesertTreasure helper (0-15). Phase 1 (this file): the start to Eblis's mirrors.
 * - 0 Asgarnia Smith (Bedabin road; Dig Site, Temple of Ikov, Tourist Trap, Troll Stronghold,
 *   Priest in Peril, Waterfall done) hands over his etchings -> 1.
 * - 1 Terry Balando at the Dig Site exam centre takes them -> 2; talking again he hands over his
 *   translation -> 4. 4 Asgarnia takes it -> 5; 5 "Help him" -> 6.
 * - 6 the Bandit Camp bartender: a 650-coin beer -> 7; "I heard about four diamonds..." -> 8.
 * - 8 Eblis: "Tell me of The four diamonds of Azzanadra", "Yes", "Yes, I will go get those for
 *   you." -> 9. 9 the ingredients (12 magic logs, 6 steel bars, 6 molten glass, bones, ashes,
 *   charcoal, a blood rune; counted in `fd_*` varbits) -> 10, the mirrors set up
 *   (`fd_mirror_present`). 10 Eblis at the mirrors -> 11 (find the four diamonds).
 *
 * Simplified: Terry translates at once (the Wiki's "Wow! You write really quickly"); a mirror shows
 * its direction as a message, not a camera view. Lines marked "Authored (not Wiki)" fill gaps.
 */
class DesertTreasure
@Inject
constructor(private val npcTypes: NpcTypeList, private val objRepo: ObjRepository) : PluginScript() {
    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(DesertTreasure::class.java, "desert_treasure") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Asgarnia Smith" to DtNpcs.asgarnia_vis,
            "Terry Balando" to DtNpcs.terry,
            "Bartender" to DtNpcs.bartender,
            "Bandit" to DtNpcs.bandit,
            "Eblis" to DtNpcs.eblis,
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            // B2-17: the Bandit Camp's bandits (Wiki "Talking to a bandit").
            default(npcTypes, DtNpcs.bandit) { play(it, "Talking to a bandit") }
            register(npcTypes, DtNpcs.asgarnia_vis, DESERT_TREASURE, wants = { state < MIRRORS_DONE }) {
                talkAsgarnia(it)
            }
            forwardBase(npcTypes, DtNpcs.asgarnia, DtNpcs.asgarnia_vis)
            register(npcTypes, DtNpcs.terry, DESERT_TREASURE, wants = { state in ETCHINGS..TRANSLATED }) {
                talkTerry(it)
            }
            register(npcTypes, DtNpcs.bartender, DESERT_TREASURE, wants = { state in PARTNERS until INGREDIENTS }) {
                talkBartender(it)
            }
            register(npcTypes, DtNpcs.eblis, DESERT_TREASURE, wants = { state in PARTNERS until MIRRORS_DONE }) {
                talkEblis(it)
            }
            register(npcTypes, DtNpcs.eblis_mirrors, DESERT_TREASURE, wants = { state == MIRRORS }) {
                talkEblisMirrors(it)
            }
            forwardBase(npcTypes, DtNpcs.eblis_base, DtNpcs.eblis)
            forwardBase(npcTypes, DtNpcs.eblis_mirrors_base, DtNpcs.eblis_mirrors)
        }
        // Handing the etchings and the translation over by use, as by Talk-to.
        onOpNpcU(DtNpcs.terry, DtObjs.etchings) { if (state == ETCHINGS) talkTerry(it.npc) else mes("Nothing interesting happens.") }
        onOpNpcU(DtNpcs.asgarnia_vis, DtObjs.translation) {
            if (state == TRANSLATED) deliverTranslation(it.npc) else mes("Nothing interesting happens.")
        }
        for ((index, mirror) in DtLocs.mirrors_vis.withIndex()) {
            onOpLoc1(mirror) { lookInto(index) }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DESERT_TREASURE)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(DESERT_TREASURE, value)
    }

    private suspend fun ProtectedAccess.play(npc: Npc?, section: String, hooks: QuestDialogueHooks = SimpleQuestHooks()) {
        play(npc, dialogue.section(section), hooks)
    }

    private suspend fun ProtectedAccess.play(npc: Npc?, nodes: List<QuestDialogue.Node>, hooks: QuestDialogueHooks) {
        val run: suspend org.rsmod.api.player.dialogue.Dialogue.() -> Unit = {
            QuestDialogueRunner(hooks, speakers).run(this, nodes)
        }
        if (npc != null) startDialogue(npc, conversation = run) else startDialogue(run)
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        invTotal(inv, obj) + invTotal(bank, obj) > 0

    /* Asgarnia Smith */

    private suspend fun ProtectedAccess.talkAsgarnia(npc: Npc) {
        when (state) {
            NOT_STARTED -> startQuest(npc)
            ETCHINGS -> {
                val lost = !owns(DtObjs.etchings)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has the etchings." to { !lost },
                                "If the player lost the etchings." to { lost },
                            ),
                        actions = mapOf("" to { if (!owns(DtObjs.etchings)) invAddOrDrop(objRepo, DtObjs.etchings) }),
                    )
                play(npc, "Talking to Asgarnia after starting the quest", hooks)
            }
            ETCHINGS_GIVEN ->
                startDialogue(npc) {
                    chatNpc(neutral, "Has Terry Balando finished that translation yet?") // Authored (not Wiki).
                }
            TRANSLATED -> deliverTranslation(npc)
            TRANSLATION_READ -> askPartners(npc)
            in PARTNERS until MIRRORS_DONE -> play(npc, "Talking to Asgarnia after agreeing to hunt for treasure")
            else -> play(npc, "Talking to Asgarnia after learning about the Diamonds of Azzanadra")
        }
    }

    private fun ProtectedAccess.hasRequirements(): Boolean =
        listOf(DIG_SITE, TEMPLE_OF_IKOV, TOURIST_TRAP, TROLL_STRONGHOLD, PRIEST_IN_PERIL, WATERFALL_QUEST).all {
            player.isQuestComplete(it)
        }

    private fun ProtectedAccess.hasSkills(): Boolean =
        player.baseMagicLvl >= 50 &&
            player.baseThievingLvl >= 50 &&
            player.baseFiremakingLvl >= 53 &&
            player.baseSlayerLvl >= 10

    private suspend fun ProtectedAccess.startQuest(npc: Npc) {
        if (!hasRequirements()) {
            play(npc, "Talking to Asgarnia without the required quests")
            return
        }
        val skills = hasSkills()
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("Without the required skill levels" to { !skills }),
                actions =
                    mapOf(
                        "" to {
                            if (state == NOT_STARTED) {
                                setState(ETCHINGS)
                                invAddOrDrop(objRepo, DtObjs.etchings)
                            }
                        }
                    ),
            )
        play(npc, "Talking to Asgarnia with the required quests", hooks)
    }

    private suspend fun ProtectedAccess.deliverTranslation(npc: Npc) {
        val has = carries(DtObjs.translation)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have the translation." to { !has },
                        "If the player has the translation." to { has },
                    ),
                actions =
                    mapOf(
                        "" to {
                            if (state == TRANSLATED && invDel(inv, DtObjs.translation, 1).success) {
                                setState(TRANSLATION_READ)
                            }
                        }
                    ),
            )
        play(npc, "Talking to Asgarnia after receiving the translation", hooks)
    }

    private suspend fun ProtectedAccess.askPartners(npc: Npc) {
        val hooks = SimpleQuestHooks(options = mapOf("Help him" to { if (state == TRANSLATION_READ) setState(PARTNERS) }))
        play(npc, "Talking to Asgarnia after delivering the translation", hooks)
    }

    /* Terry Balando */

    private suspend fun ProtectedAccess.talkTerry(npc: Npc) {
        when (state) {
            ETCHINGS -> {
                val has = carries(DtObjs.etchings)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player doesn't have the etchings." to { !has },
                                "If the player has the etchings." to { has },
                            )
                    )
                play(npc, "Talking to Terry", hooks)
                if (has && state == ETCHINGS && invDel(inv, DtObjs.etchings, 1).success) setState(ETCHINGS_GIVEN)
            }
            ETCHINGS_GIVEN -> {
                val hooks = SimpleQuestHooks(actions = mapOf("" to { giveTranslation() }))
                play(npc, "Talking to Terry after delivering the etchings", hooks)
            }
            TRANSLATED ->
                if (owns(DtObjs.translation)) {
                    play(npc, "Talking to Terry after receiving the translation")
                } else {
                    val hooks = SimpleQuestHooks(actions = mapOf("" to { giveTranslation() }))
                    play(npc, "Talking to Terry after losing the translation", hooks)
                }
        }
    }

    private fun ProtectedAccess.giveTranslation() {
        if (!owns(DtObjs.translation)) invAddOrDrop(objRepo, DtObjs.translation)
        if (state == ETCHINGS_GIVEN) setState(TRANSLATED)
    }

    /* The Bandit Camp bartender */

    private suspend fun ProtectedAccess.talkBartender(npc: Npc) {
        when (state) {
            PARTNERS -> {
                val coins = invTotal(inv, DtObjs.coins) >= BEER_PRICE
                var bought = false
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player doesn't have 650 coins." to { !coins },
                                "If the player has 650 coins." to { coins },
                            ),
                        actions =
                            mapOf(
                                "" to {
                                    if (!bought && invDel(inv, DtObjs.coins, BEER_PRICE).success) {
                                        bought = true
                                        invAddOrDrop(objRepo, DtObjs.beer)
                                        setState(DRINK_BOUGHT)
                                    }
                                }
                            ),
                    )
                play(npc, "Talking to the bartender", hooks)
            }
            DRINK_BOUGHT -> {
                val hooks =
                    SimpleQuestHooks(
                        options =
                            mapOf("I heard about four diamonds..." to { if (state == DRINK_BOUGHT) setState(DIAMONDS_HEARD) })
                    )
                play(npc, "Talking to the bartender after buying a drink", hooks)
            }
            DIAMONDS_HEARD ->
                play(npc, "Talking to the bartender after asking about the diamonds and before talking to Eblis")
        }
    }

    /* Eblis */

    private suspend fun ProtectedAccess.talkEblis(npc: Npc) {
        when (state) {
            PARTNERS,
            DRINK_BOUGHT -> play(npc, "Talking to Eblis before asking the bartender about the diamonds")
            DIAMONDS_HEARD -> {
                val agree = suspend { if (state == DIAMONDS_HEARD) setState(INGREDIENTS) }
                val hooks =
                    SimpleQuestHooks(
                        options = mapOf("Yes, I will go get those for you." to agree),
                        actions = mapOf(REPEAT_INGREDIENTS to { agree() }),
                    )
                play(npc, "Talking to Eblis after asking the bartender about the diamonds", hooks)
                if (state == INGREDIENTS) remindIngredients(npc)
            }
            INGREDIENTS -> giveIngredients(npc)
            MIRRORS -> play(npc, "Talking to Eblis again after giving all ingredients")
        }
    }

    private class Ingredient(val obj: () -> ObjType, val varbit: () -> VarBitType, val need: Int, val section: String)

    private val ingredients =
        listOf(
            Ingredient({ DtObjs.magic_logs }, { DtVarBits.magic_logs }, 12, "Magic logs"),
            Ingredient({ DtObjs.steel_bar }, { DtVarBits.steel_bars }, 6, "Steel bar"),
            Ingredient({ DtObjs.molten_glass }, { DtVarBits.glass }, 6, "Molten glass"),
            Ingredient({ DtObjs.ashes }, { DtVarBits.ash }, 1, "Ashes"),
            Ingredient({ DtObjs.bones }, { DtVarBits.bones }, 1, "Bones"),
            Ingredient({ DtObjs.charcoal }, { DtVarBits.charcoal }, 1, "Charcoal"),
            Ingredient({ DtObjs.blood_rune }, { DtVarBits.blood_rune }, 1, "Blood rune"),
        )

    private fun ProtectedAccess.given(item: Ingredient): Int = player.vars[item.varbit()]

    private fun ProtectedAccess.carriesSome(): Boolean =
        ingredients.any { given(it) < it.need && invTotal(inv, it.obj()) > 0 }

    private suspend fun ProtectedAccess.giveIngredients(npc: Npc) {
        if (carriesSome()) {
            val hooks =
                SimpleQuestHooks(conditions = mapOf("If the player has some ingredients" to { true }))
            // The handing-over lines only; the still-needed list is [remindIngredients] (counts).
            val intro = dialogue.section(AGREED_INGREDIENTS).filterIsInstance<QuestDialogue.Node.Cond>()
            play(npc, intro, hooks)
            for (item in ingredients) {
                val missing = item.need - given(item)
                val held = invTotal(inv, item.obj())
                val count = minOf(missing, held)
                if (count <= 0) continue
                if (!invDel(inv, item.obj(), count).success) continue
                VarPlayerIntMapSetter.set(player, item.varbit(), given(item) + count)
                play(npc, item.section)
            }
        }
        if (ingredients.all { given(it) >= it.need }) {
            setState(MIRRORS)
            VarPlayerIntMapSetter.set(player, DtVarBits.mirror_present, 1)
            play(npc, "Talking to Eblis after giving all ingredients")
            return
        }
        remindIngredients(npc)
    }

    private suspend fun ProtectedAccess.remindIngredients(npc: Npc) {
        val left = ingredients.associateWith { (it.need - given(it)).coerceAtLeast(0) }
        val counts = left.values.toList()
        startDialogue(npc) {
            chatNpc(neutral, "Before I can complete the spell I will still need the following items;")
            chatNpc(
                neutral,
                "${counts[0]} magic logs ${counts[1]} steel bars ${counts[2]} molten glass",
            )
            chatNpc(
                neutral,
                "${counts[4]} bones, ${counts[3]} ashes, ${counts[5]} charcoal and ${counts[6]} blood rune${if (counts[6] == 1) "" else "s"}.",
            )
        }
    }

    private suspend fun ProtectedAccess.talkEblisMirrors(npc: Npc) {
        play(npc, "Talking to Eblis at the mirrors")
        if (state == MIRRORS) setState(FIND_DIAMONDS)
    }

    /* The mirrors */

    private suspend fun ProtectedAccess.lookInto(index: Int) {
        startDialogue {
            mesbox("You gaze into the mirror...")
            mesbox(MIRROR_VIEWS[index]) // Authored (not Wiki): the mirror's view, told.
        }
    }

    companion object {
        const val NOT_STARTED = 0
        const val ETCHINGS = 1
        const val ETCHINGS_GIVEN = 2
        const val TRANSLATED = 4
        const val TRANSLATION_READ = 5
        const val PARTNERS = 6
        const val DRINK_BOUGHT = 7
        const val DIAMONDS_HEARD = 8
        const val INGREDIENTS = 9
        const val MIRRORS = 10
        const val FIND_DIAMONDS = 11
        /** Every stage past the mirrors (phase 2 onwards). */
        const val MIRRORS_DONE = 11
        const val COMPLETE = 15

        private const val BEER_PRICE = 650
        private const val AGREED_INGREDIENTS = "Talking to Eblis after agreeing to get ingredients"
        private const val REPEAT_INGREDIENTS = "Same as \"Talking to Eblis after agreeing to get ingredients\" below."

        /** The six scrying glasses, clockwise from the south (Wiki "Desert Treasure I": mirror views). */
        private val MIRROR_VIEWS =
            listOf(
                "The mirror shows the Bandit Camp, where Eblis makes his home.", // Authored (not Wiki).
                "The mirror shows a smoky well in the desert east of Pollnivneach.", // Authored (not Wiki).
                "The mirror shows a ruined temple to the west, deep in shadow.", // Authored (not Wiki).
                "The mirror shows a frozen mountain far to the north.", // Authored (not Wiki).
                "The mirror shows a misty swamp town to the north-east.", // Authored (not Wiki).
                "The mirror shows the pyramid to the south.", // Authored (not Wiki).
            )

        val DESERT_TREASURE =
            QuestDef(
                name = "Desert Treasure I",
                varbit = { DtVarBits.quest },
                complete = COMPLETE,
                questPoints = 3,
                rewards = listOf("20,000 Magic XP", "Access to the Ancient Magicks spellbook"),
                scrollObj = { DtObjs.etchings },
                listRow = "quest_deserttreasure",
                completionVars = listOf(CompletionVar({ DtVarBits.mirror_present }, 1)),
            )
    }
}
