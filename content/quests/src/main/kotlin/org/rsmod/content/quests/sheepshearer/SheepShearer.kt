package org.rsmod.content.quests.sheepshearer

import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Sheep Shearer (OSRS Wiki): Fred the Farmer wants 20 balls of wool. Dialogue from the Wiki
 * transcript (`sheep_shearer.dialogue`); state is the cache `sheep` varp: 0 not started,
 * 1 + balls delivered while in progress (1-20), 21 complete. Balls can be handed in over several
 * visits. Reward: 1 quest point, 150 Crafting xp and 60 coins.
 */
class SheepShearer
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val xpMods: XpModifiers,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(SheepShearer::class.java, "sheep_shearer")
    }

    override fun ScriptContext.startup() {
        JournalStages.register(SHEEP_SHEARER) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(SHEEP_SHEARER) {
            statAdvance(stats.crafting, 150.0 * xpMods.get(player, stats.crafting))
            invAddOrDrop(objRepo, SheepShearerObjs.coins, 60)
        }
        // Fred's own conversation is the QuestTalk default (Cold War asks him about penguins).
        with(QuestTalk) {
            default(
                npcTypes,
                SheepShearerNpcs.fred,
                SHEEP_SHEARER,
                wants = { player.questState(SHEEP_SHEARER) < SHEEP_SHEARER.complete },
            ) {
                talk(it)
            }
        }
        // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
        onOpNpcU(SheepShearerNpcs.fred, SheepShearerObjs.ball_of_wool) {
            questTalk(it.npc, SheepShearerNpcs.fred)
        }
    }

    /**
     * The journal snapshot (journals/quest_sheepshearer.journal step) while wool is owed (state 1 +
     * balls delivered): enough balls carried to finish is the walk back to Fred, some balls the
     * spinning, enough wool the trip to the castle, else shearing. `null`: not in progress.
     */
    private fun journalStep(player: Player): Int? {
        val state = player.questState(SHEEP_SHEARER)
        if (state < 1 || state >= SHEEP_SHEARER.complete) return null
        fun count(obj: ObjType): Int =
            player.inv.indices.sumOf { slot -> player.inv[slot]?.takeIf { it.isType(obj) }?.count ?: 0 }
        val owed = BALLS - (state - 1)
        val balls = count(SheepShearerObjs.ball_of_wool)
        return when {
            balls >= owed -> 7
            balls > 0 -> 6
            balls + count(SheepShearerObjs.wool) >= owed -> 5
            else -> 4
        }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        val state = player.questState(SHEEP_SHEARER)
        if (state >= SHEEP_SHEARER.complete) {
            // authored: fallback line, the Wiki transcript has none
            startDialogue(npc) { chatNpc(happy, "Thanks again for shearing those sheep!") }
            return
        }
        if (state == 0) {
            val hooks = Hooks(this, given = 0, remaining = BALLS)
            // The quest began at "Yes.": the shears come with it even if the chat is closed before
            // Fred's box (a normal chat gives them at the box, so the commit finds them carried).
            commitOnClose({
                if (hooks.startedHere && invTotal(inv, SheepShearerObjs.shears) == 0) {
                    invAdd(inv, SheepShearerObjs.shears)
                }
            }) {
                startDialogue(npc) {
                    QuestDialogueRunner(hooks).run(this, dialogue.section("Starting off"))
                }
            }
            if (hooks.instantHandIn && invTotal(inv, SheepShearerObjs.ball_of_wool) >= BALLS) {
                invDel(inv, SheepShearerObjs.ball_of_wool, BALLS)
                finish()
            }
            return
        }
        val delivered = state - 1
        val carried = invTotal(inv, SheepShearerObjs.ball_of_wool)
        val given = min(carried, BALLS - delivered)
        val section =
            when {
                given > 0 && delivered + given >= BALLS -> "Finishing up"
                given > 0 -> "Handing in any balls of wool"
                invTotal(inv, SheepShearerObjs.wool) > 0 -> "With regular wool"
                else -> "Before delivering any balls of wool"
            }
        if (given > 0) {
            invDel(inv, SheepShearerObjs.ball_of_wool, given)
            // The last hand-in leaves the end state to completeQuest (it shows the scroll).
            player.setQuestState(SHEEP_SHEARER, minOf(1 + delivered + given, SHEEP_SHEARER.complete - 1))
        }
        val hooks = Hooks(this, given = given, remaining = BALLS - delivered - given)
        // The balls are gone: the quest completes even if the chat is closed (closed mid-chat).
        commitOnClose({ if (delivered + given >= BALLS) finish() }) {
            startDialogue(npc) { QuestDialogueRunner(hooks).run(this, dialogue.section(section)) }
        }
    }

    private fun ProtectedAccess.finish() {
        completeQuest(SHEEP_SHEARER) // Rewards come from the reward hook.
    }

    private class Hooks(
        private val access: ProtectedAccess,
        private val given: Int,
        private val remaining: Int,
    ) : QuestDialogueHooks {
        /** The player already carried 20 balls of wool when starting: hand them in at once. */
        var instantHandIn = false

        /** "Yes." started the quest in this chat (Fred's shears are owed if it is closed early). */
        var startedHere = false

        override fun condition(text: String): Boolean {
            val shears = access.invTotal(access.inv, SheepShearerObjs.shears) > 0
            return when (text) {
                "If the player doesn't have shears:" -> !shears
                "If the player has shears already:" -> shears
                "If the player has shears:" -> shears
                "If the player does not have shears:" -> !shears
                "If the player already has 20 balls of wool in their inventory:" -> {
                    val have = access.invTotal(access.inv, SheepShearerObjs.ball_of_wool)
                    (have >= BALLS).also { instantHandIn = it }
                }
                else -> false
            }
        }

        override suspend fun Dialogue.onOption(label: String) {
            if (label == "Yes." && access.player.questState(SHEEP_SHEARER) == 0) {
                access.player.setQuestState(SHEEP_SHEARER, 1)
                startedHere = true
            }
        }

        override suspend fun Dialogue.onBox(text: String): Boolean {
            if (text.startsWith("Fred gives you")) {
                access.invAdd(access.inv, SheepShearerObjs.shears)
            }
            return false
        }

        override fun rewrite(text: String): String =
            text
                .replace("[1-19] [ball/balls]", "$given ${if (given == 1) "ball" else "balls"}")
                .replace("[1-19]", "$remaining")
                .replace("[#]", "$remaining")
                .replace("collect 20 more", "collect $remaining more")
    }

    companion object {
        const val BALLS = 20

        val SHEEP_SHEARER =
            QuestDef(
                name = "Sheep Shearer",
                varp = { SheepShearerVarps.sheep },
                complete = 21,
                questPoints = 1,
                rewards = listOf("150 Crafting XP", "60 coins"),
                scrollObj = { SheepShearerObjs.ball_of_wool },
            )
    }
}

// Every cache ref Sheep Shearer uses lives below (re-check after the rev 243 cutover).

internal object SheepShearerNpcs : NpcReferences() {
    val fred = find("fred_the_farmer")
}

internal object SheepShearerObjs : ObjReferences() {
    val ball_of_wool = find("ball_of_wool")
    val wool = find("wool")
    val shears = find("shears")
    val coins = find("coins")
}

internal object SheepShearerVarps : VarpReferences() {
    val sheep = find("sheep")
}
