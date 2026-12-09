package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy (OSRS Wiki). Generated anchor (quest_spec_gen.py): the spec
 * content/quests/specs/lunar_diplomacy.toml holds the talk, journal and rewards; this script holds the
 * QuestDef, the literal var/scroll refs and the bind. `lunar_quest_main` varbit: complete at 190.
 */
class LunarDiplomacy @Inject constructor(private val spec: QuestSpecRunner) : PluginScript() {
    override fun ScriptContext.startup() {
        with(spec) { bind(LUNAR_DIPLOMACY, SPEC, LunarDiplomacy::class.java) }
    }

    companion object {
        const val SPEC = "lunar_diplomacy"

        val LUNAR_DIPLOMACY: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varbit = { LunarDiplomacyVarBits.lunar_quest_main },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { LunarDiplomacyObjs.lunar_seal_of_passage },
                )
            }
    }
}

// The cache refs the QuestDef needs before the type lists exist (the spec's var and scroll obj).

internal object LunarDiplomacyObjs : ObjReferences() {
    val lunar_seal_of_passage = find("lunar_seal_of_passage")
}

internal object LunarDiplomacyVarBits : VarBitReferences() {
    val lunar_quest_main = find("lunar_quest_main")
}
