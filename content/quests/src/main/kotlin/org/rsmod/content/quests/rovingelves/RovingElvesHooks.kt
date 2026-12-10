package org.rsmod.content.quests.rovingelves

// HOOK-owned (one op handler per id; the spec binds none of these):
//   roving_new_consecration_seed  Plant (held op): the ritual by the Chalice of Eternity (stage 4)
// Shared with Waterfall Quest (WaterfallQuest.kt owns them; Roving Elves only walks through):
//   glarials_tombstone_waterfall_quest, lograft_waterfall_quest, the rock / dead tree ropes,
//   waterfall_ledge_door (no amulet needed after Waterfall Quest), baxtorian_crate / _door_2.

import jakarta.inject.Singleton
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Roving Elves' scenes. The anchor wires them in:
 * ```
 * with(roving) { bindScenes(ROVING_ELVES) }
 * with(spec) { bind(ROVING_ELVES, SPEC, RovingElves::class.java, roving.hooks()) }
 * ```
 *
 * Everything else is spec or data: Islwyn / Eluned talks (the seed enchant, a lost seed replaced,
 * the bow-or-shield reward), the Moss Guardian in Glarial's tomb (a world spawn, QH 2515,9844) and
 * its seed ([[drops]]), and Eluned beside each of Islwyn's two camps (quests npcs.toml).
 *
 * Stages (varp roving_elves_quest, Quest Helper): 3 the seed fetched, 4 enchanted (plant it), 5
 * planted (back to Islwyn), 6 complete.
 */
@Singleton
class RovingElvesHooks {
    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(RovingElvesHooks::class.java, DIALOGUE) }

    private lateinit var quest: QuestDef

    /** Islwyn's reward choice: the bow or the shield, only with room for it (Wiki transcript). */
    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action(REWARD_BOW) { reward(RovingObjs.crystal_bow) }
            action(REWARD_SHIELD) { reward(RovingObjs.crystal_shield) }
        }

    private fun ProtectedAccess.reward(obj: ObjType) {
        if (inv.freeSpace() == 0) return // the section's "you don't have enough room" box
        // inline-rewards: allow the bow or shield is the player's pick in Islwyn's dialogue ([rewards] choice)
        invAdd(inv, obj)
        completeQuest(quest)
    }

    fun ScriptContext.bindScenes(quest: QuestDef) {
        this@RovingElvesHooks.quest = quest
        onOpHeld1(RovingObjs.enchanted_seed) { plant() }
    }

    /** Wiki: "Bury the seed anywhere next to the chalice"; a spade is needed. */
    private suspend fun ProtectedAccess.plant() {
        if (!carries(RovingObjs.spade)) {
            runQuestSection(null, dialogue, "Trying to plant the seed without a spade")
            return
        }
        val here = player.coords
        val inCavern = here.level == 0 && here.x in CAVERN_X && here.z in CAVERN_Z
        if (!inCavern || player.questState(quest) != ENCHANTED) {
            runQuestSection(null, dialogue, "Trying to plant the seed at an incorrect location")
            return
        }
        invDel(inv, RovingObjs.enchanted_seed)
        runQuestSection(null, dialogue, "Planting the seed in the Chalice of Eternity cavern")
        player.setQuestState(quest, PLANTED)
    }

    companion object {
        const val DIALOGUE = "roving_elves"
        const val REWARD_BOW = "roving_reward_bow"
        const val REWARD_SHIELD = "roving_reward_shield"

        private const val ENCHANTED = 4
        private const val PLANTED = 5

        /** Authored: the Chalice of Eternity cavern around the chalice (Quest Helper 2604,9911). */
        private val CAVERN_X = 2595..2613
        private val CAVERN_Z = 9900..9920
    }
}

internal object RovingObjs : ObjReferences() {
    val enchanted_seed = find("roving_new_consecration_seed")
    val spade = find("spade")
    // Charges (500 on the Wiki) wait for crystal-equipment charges (not built).
    val crystal_bow = find("crystal_bow")
    val crystal_shield = find("crystal_shield")
}
