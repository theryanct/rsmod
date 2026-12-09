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
 * content/quests/specs/lunar_diplomacy.toml holds the talk, journal and rewards; this script holds
 * the QuestDef, the literal var/scroll refs and the bind. `lunar_quest_main` varbit: complete
 * at 190. The dream world is [LunarHooks] (+ one part per trial); the stage-155 crafting is
 * [LunarIsleHooks].
 */
class LunarDiplomacy
@Inject
constructor(
    private val spec: QuestSpecRunner,
    private val dream: LunarHooks,
    private val isle: LunarIsleHooks,
) : PluginScript() {
    override fun ScriptContext.startup() {
        with(dream) { bindScenes(LUNAR_DIPLOMACY) }
        with(isle) { bindScenes(LUNAR_DIPLOMACY) }
        with(spec) {
            bind(
                LUNAR_DIPLOMACY,
                SPEC,
                LunarDiplomacy::class.java,
                isle.hooks(LUNAR_DIPLOMACY).also { dream.registerHooks(it) },
            )
        }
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
