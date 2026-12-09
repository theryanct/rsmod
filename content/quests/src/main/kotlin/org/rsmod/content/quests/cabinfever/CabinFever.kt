package org.rsmod.content.quests.cabinfever

import jakarta.inject.Inject
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Cabin Fever (OSRS Wiki). Generated anchor (quest_spec_gen.py): the spec
 * content/quests/specs/cabin_fever.toml holds the talk, journal and rewards; this script holds the
 * QuestDef, the literal var/scroll refs and the bind. `fever_quest` varp: complete at 140. The ship
 * scenes (sail, sabotage, holes, plunder, cannon, sinking) are [CabinFeverHooks].
 */
class CabinFever
@Inject
constructor(private val spec: QuestSpecRunner, private val fever: CabinFeverHooks) :
    PluginScript() {
    override fun ScriptContext.startup() {
        with(fever) { bindScenes(CABIN_FEVER) }
        with(spec) { bind(CABIN_FEVER, SPEC, CabinFever::class.java, fever.hooks(CABIN_FEVER)) }
    }

    companion object {
        const val SPEC = "cabin_fever"

        val CABIN_FEVER: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varp = { CabinFeverVarps.fever_quest },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { CabinFeverObjs.coins },
                )
            }
    }
}

// The cache refs the QuestDef needs before the type lists exist (the spec's var and scroll obj).

internal object CabinFeverObjs : ObjReferences() {
    val coins = find("coins")
}

internal object CabinFeverVarps : VarpReferences() {
    val fever_quest = find("fever_quest")
}
