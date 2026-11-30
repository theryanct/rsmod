package org.rsmod.content.quests.druidicritual

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.other.skillcapes.skillcapeOption
import org.rsmod.content.other.skillcapes.skillcapeTalk
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Druidic Ritual (OSRS Wiki). `druidquest` varp (cache db end state 4): 0, 1 Kaqemeex sent you to
 * Sanfew, 2 Sanfew wants the four enchanted meats (raw beef, rat, bear and chicken dipped in the
 * Cauldron of Thunder, Taverley Dungeon), 3 meats handed over, 4 complete (Kaqemeex: 250 Herblore
 * xp, 4 QP). When the QuestGates toggle is on, Herblore checks this quest (Herblore.kt).
 *
 * Not done: the suits of armour guarding the cauldron's door.
 */
class DruidicRitual
@Inject
constructor(private val npcTypes: NpcTypeList, private val xpMods: XpModifiers) :
    PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DruidicRitual::class.java, "druidic_ritual") }

    override fun ScriptContext.startup() {
        JournalStages.register(DRUIDIC_RITUAL) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(DRUIDIC_RITUAL) {
            statAdvance(stats.herblore, HERBLORE_XP * xpMods.get(player, stats.herblore))
        }
        onNpcOpLabel(npcTypes, DruidNpcs.kaqemeex, "Talk-to") { talkKaqemeex(it) }
        // QuestTalk: Eadgar's Ruse registers its own Sanfew conversation.
        // Tagged: while Eadgar's Ruse wants Sanfew, his ingredient steps (states 1-2) stay offered.
        with(QuestTalk) {
            default(npcTypes, DruidNpcs.sanfew, DRUIDIC_RITUAL, wants = { state in 1..2 }) { talkSanfew(it) }
        }
        for ((raw, enchanted) in DruidObjs.meats) {
            onOpLocU(DruidLocs.cauldron, raw) { dip(raw, enchanted) }
            // Using an enchanted meat on Sanfew hands it in too (OSRS takes it either way).
            onOpNpcU(DruidNpcs.sanfew, enchanted) { questTalk(it.npc, DruidNpcs.sanfew) }
        }
    }

    /**
     * The journal snapshot (journals/quest_druidicritual.journal step) within stage 2: the cauldron
     * step is done once all four enchanted meats are carried. `null`: the pinned stage.
     */
    private fun journalStep(player: Player): Int? =
        when (player.questState(DRUIDIC_RITUAL)) {
            2 -> if (DruidObjs.meats.all { (_, enchanted) -> enchanted in player.inv }) 4 else 3
            else -> null
        }

    private val ProtectedAccess.state: Int
        get() = player.questState(DRUIDIC_RITUAL)

    private fun ProtectedAccess.hasAllMeats(): Boolean =
        DruidObjs.meats.all { (_, enchanted) -> carries(enchanted) }

    private suspend fun ProtectedAccess.talkKaqemeex(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf("Yes." to { if (state == 0) player.setQuestState(DRUIDIC_RITUAL, 1) }),
                // The Wiki's combat warning: only shown below the recommended level.
                boxes =
                    mapOf(
                        COMBAT_WARNING to { player.appearance.combatLevel >= RECOMMENDED_COMBAT },
                    ),
            )
        when (state) {
            0 -> runQuestSection(npc, dialogue, "Starting the quest", hooks)
            1,
            2 -> runQuestSection(npc, dialogue, "Talking to Kaqemeex again")
            MEATS_GIVEN -> {
                runQuestSection(npc, dialogue, "Finishing up")
                completeQuest(DRUIDIC_RITUAL) // Rewards come from the reward hook.
            }
            else -> startDialogue(npc) { kaqemeexAfter() }
        }
    }

    /** Transcript:Kaqemeex "After Druidic Ritual"; the skillcape option is content/other/skillcapes. */
    private suspend fun Dialogue.kaqemeexAfter() {
        chatPlayer(neutral, "Hello there.")
        chatNpc(happy, "Hello again. How is the Herblore going?")
        val cape = skillcapeOption(player, stats.herblore) ?: return
        val picked =
            if (player.statBase(stats.herblore) >= stats.herblore.maxLevel) {
                choice3("Very well, thank you.", 1, "Can you explain the fundamentals again?", 2, cape, 4)
            } else {
                choice4(
                    "Very well, thank you.",
                    1,
                    "Can you explain the fundamentals again?",
                    2,
                    "I need more practice at it...",
                    3,
                    cape,
                    4,
                )
            }
        when (picked) {
            1 -> {
                chatPlayer(happy, "Very well, thank you.")
                chatNpc(happy, "That is good to hear.")
            }
            2 -> {
                chatPlayer(quiz, "Can you explain the fundamentals again?")
                for (line in FUNDAMENTALS) chatNpc(neutral, line)
                chatPlayer(happy, "Thanks for your help.")
            }
            3 -> {
                chatPlayer(sad, "I need more practice at it...")
                chatNpc(neutral, "Persistence is key to success.")
            }
            else -> skillcapeTalk(stats.herblore)
        }
    }

    private suspend fun ProtectedAccess.talkSanfew(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have all four meats:" to { !hasAllMeats() },
                        "If the player does have all four meats:" to { hasAllMeats() },
                    ),
                options =
                    mapOf(
                        "I've been sent to help purify the Varrock stone circle." to {
                            if (state == 1) player.setQuestState(DRUIDIC_RITUAL, 2)
                        },
                    ),
            )
        when (state) {
            1 -> runQuestSection(npc, dialogue, "Talking to Sanfew", hooks)
            2 -> {
                val had = hasAllMeats()
                runQuestSection(npc, dialogue, "Gathering the ingredients", hooks)
                if (had) {
                    for ((_, enchanted) in DruidObjs.meats) invDel(inv, enchanted)
                    player.setQuestState(DRUIDIC_RITUAL, MEATS_GIVEN)
                }
            }
            else -> startDialogue(npc) { chatNpc(neutral, "What can I do for you young 'un?") }
        }
    }

    private fun ProtectedAccess.dip(raw: ObjType, enchanted: ObjType) {
        invDel(inv, raw)
        invAdd(inv, enchanted)
        mes("You dip the meat in the cauldron.")
    }

    companion object {
        private const val MEATS_GIVEN = 3
        private const val RECOMMENDED_COMBAT = 10
        private const val HERBLORE_XP = 250.0
        private val FUNDAMENTALS =
            listOf(
                "Indeed I will...",
                "Herblore is the skill of working with herbs and other ingredients, to make useful potions and poison.",
                "First you will need a vial, which can be found or made with the crafting skill.",
                "Then you must gather the herbs needed to make the potion you want.",
                "You must fill your vial with water and add the ingredients you need. There are normally 2 ingredients to each type of potion.",
                "Bear in mind, you must first clean each herb before you can use it.",
                "You may also have to grind some ingredients before you can use them. You will need a pestle and mortar in order to do this.",
                "Herbs can be found on the ground, and are also dropped by some monsters when you kill them.",
                "Let's try an example Attack potion: The first ingredient is Guam leaf; the next is Eye of Newt.",
                "Mix these in your water-filled vial, and you will produce an Attack potion. Drink this potion to increase your Attack level.",
                "Different potions also require different Herblore levels before you can make them.",
                "Good luck with your Herblore practices, and a good day to you.",
            )
        private const val COMBAT_WARNING =
            "Before starting this quest, be aware that your combat level is lower than the " +
                "recommended level of 10."

        val DRUIDIC_RITUAL =
            QuestDef(
                name = "Druidic Ritual",
                varp = { DruidVarps.druidquest },
                complete = 4,
                questPoints = 4,
                rewards = listOf("250 Herblore XP", "Access to Herblore"),
                scrollObj = { DruidObjs.enchanted_beef },
            )
    }
}

// Every cache ref Druidic Ritual uses (re-check after the rev 243 cutover).

internal object DruidNpcs : NpcReferences() {
    val kaqemeex = find("kaqemeex")
    val sanfew = find("sanfew")
}

internal object DruidLocs : LocReferences() {
    val cauldron = find("cauldron_of_thunder")
}

internal object DruidObjs : ObjReferences() {
    val enchanted_beef = find("enchanted_beef")
    val meats =
        listOf(
            find("raw_beef") to enchanted_beef,
            find("raw_rat_meat") to find("enchanted_rat_meat"),
            find("raw_bear_meat") to find("enchanted_bear_meat"),
            find("raw_chicken") to find("enchanted_chicken"),
        )
}

internal object DruidVarps : VarpReferences() {
    val druidquest = find("druidquest")
}
