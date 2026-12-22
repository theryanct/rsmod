package org.rsmod.content.quests.familypest

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Family Pest (OSRS Wiki miniquest). The spec content/quests/specs/family_pest.toml holds the talk
 * and rewards; this script holds the QuestDef, the literal var/scroll refs, the bind and the one
 * predicate the spec can't say: whether the son being talked to is the last of the three.
 * `family_quest_progress` varbit: complete at 3.
 */
class FamilyPest
@Inject
constructor(private val spec: QuestSpecRunner, private val objRepo: ObjRepository) : PluginScript() {
    override fun ScriptContext.startup() {
        with(spec) { bind(FAMILY_PEST, SPEC, FamilyPest::class.java, hooks()) }
    }

    private fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            // Asked while talking to a son not yet marked (his flag is set after the talk): two of
            // the three marked means he is the last one (Wiki transcript "is the last brother").
            predicate(LAST_BROTHER) { player -> sonsVisited(player) == 2 }
            // "Other" on Dimintheis' menu: his everyday talk after Family Crest, which replaces lost
            // gauntlets (Family Crest's own after-quest talk, now that this quest has him).
            action(LOST_GAUNTLETS) { lostGauntlets() }
        }

    private fun sonsVisited(player: Player): Int = FamilyPestVarBits.sons.count { player.vars[it] != 0 }

    private fun ProtectedAccess.lostGauntlets() {
        val owned = FamilyPestObjs.gauntlets.any { carries(it) || invTotal(worn, it) > 0 || invTotal(bank, it) > 0 }
        if (owned) return
        invAddOrDrop(objRepo, FamilyPestObjs.steel_gauntlets)
        mes("Dimintheis hands you a pair of steel gauntlets.") // Authored (not Wiki), as Family Crest's.
    }

    companion object {
        const val SPEC = "family_pest"
        const val LAST_BROTHER = "last_brother"
        const val LOST_GAUNTLETS = "lost_gauntlets"

        /** The spec's set_state:1 (Dimintheis' "I want to help!"): visit the three sons. */
        const val STARTED = 1
        /** The spec's set_state:2 (all three visited, or "Refuse"): the 500,000 coins asked for, not yet paid. */
        const val COINS_ASKED = 2

        val FAMILY_PEST: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varbit = { FamilyPestVarBits.progress },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { FamilyPestObjs.steel_gauntlets },
                    listRow = "miniquest_familypest",
                )
            }
    }
}

// The cache refs the QuestDef needs before the type lists exist (the spec's var and scroll obj).

internal object FamilyPestObjs : ObjReferences() {
    val steel_gauntlets = find("steel_gauntlets")
    val gauntlets =
        listOf(
            steel_gauntlets,
            find("gauntlets_of_cooking"),
            find("gauntlets_of_goldsmithing"),
            find("gauntlets_of_chaos"),
        )
}

internal object FamilyPestVarBits : VarBitReferences() {
    val progress = find("family_quest_progress")
    val sons = listOf(find("family_quest_avan"), find("family_quest_caleb"), find("family_quest_johnathon"))
}
