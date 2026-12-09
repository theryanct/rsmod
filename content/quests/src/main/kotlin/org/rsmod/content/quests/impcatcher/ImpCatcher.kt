package org.rsmod.content.quests.impcatcher

import jakarta.inject.Inject
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Imp Catcher (OSRS Wiki): Wizard Mizgog wants his red, yellow, black and white beads back (imps
 * drop them). `imp` varp: 0 not started, 1 started, 2 complete. All four beads are handed in
 * together (the transcript has no partial hand-in). Reward: amulet of accuracy, 875 Magic xp, 1 QP.
 *
 * Spec-driven: content/quests/specs/imp_catcher.toml (QUEST_SCHEMA.md) holds the talk, journal and
 * rewards; this script is its anchor (QuestDef, refs, the bind).
 */
class ImpCatcher @Inject constructor(private val spec: QuestSpecRunner) : PluginScript() {
    override fun ScriptContext.startup() {
        with(spec) { bind(IMP_CATCHER, SPEC, ImpCatcher::class.java) }
    }

    companion object {
        const val SPEC = "imp_catcher"

        val IMP_CATCHER: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varp = { ImpCatcherVarps.imp },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { ImpCatcherObjs.amulet_of_accuracy },
                )
            }
    }
}

// The cache refs the QuestDef needs before the type lists exist (the spec's var and scroll obj).

internal object ImpCatcherObjs : ObjReferences() {
    val amulet_of_accuracy = find("amulet_of_accuracy")
}

internal object ImpCatcherVarps : VarpReferences() {
    val imp = find("imp")
}
