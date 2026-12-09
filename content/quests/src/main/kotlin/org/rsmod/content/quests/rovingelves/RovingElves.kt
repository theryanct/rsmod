package org.rsmod.content.quests.rovingelves

import jakarta.inject.Inject
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Roving Elves (OSRS Wiki). The spec content/quests/specs/roving_elves.toml holds the talk, journal
 * and rewards; [RovingElvesHooks] the seed planting and Islwyn's bow-or-shield choice; this script
 * holds the QuestDef, the literal var/scroll refs and the bind. `roving_elves_quest` varp: complete at 6.
 */
class RovingElves
@Inject
constructor(private val spec: QuestSpecRunner, private val roving: RovingElvesHooks) : PluginScript() {
    override fun ScriptContext.startup() {
        with(roving) { bindScenes(ROVING_ELVES) }
        with(spec) { bind(ROVING_ELVES, SPEC, RovingElves::class.java, roving.hooks()) }
    }

    companion object {
        const val SPEC = "roving_elves"

        val ROVING_ELVES: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varp = { RovingElvesVarps.roving_elves_quest },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { RovingElvesObjs.crystal_shield },
                )
            }
    }
}

// The cache refs the QuestDef needs before the type lists exist (the spec's var and scroll obj).

internal object RovingElvesObjs : ObjReferences() {
    val crystal_shield = find("crystal_shield")
}

internal object RovingElvesVarps : VarpReferences() {
    val roving_elves_quest = find("roving_elves_quest")
}
