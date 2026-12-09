package org.rsmod.content.quests.dreammentor

import jakarta.inject.Inject
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dream Mentor (OSRS Wiki). The spec content/quests/specs/dream_mentor.toml holds the talk, journal
 * and rewards; [DreamMentorHooks] Cyrisus' recovery (feeding, spirit, his status screen) and the
 * cave; this script holds the QuestDef, the literal var/scroll refs and the bind. `dream_prog`
 * varbit: complete at 28.
 */
class DreamMentor
@Inject
constructor(private val spec: QuestSpecRunner, private val dream: DreamMentorHooks) : PluginScript() {
    override fun ScriptContext.startup() {
        with(dream) { bindScenes(DREAM_MENTOR) }
        with(spec) { bind(DREAM_MENTOR, SPEC, DreamMentor::class.java, dream.hooks()) }
    }

    companion object {
        const val SPEC = "dream_mentor"

        val DREAM_MENTOR: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varbit = { DreamMentorVarBits.dream_prog },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { DreamMentorObjs.dream_lantern },
                )
            }
    }
}

// The cache refs the QuestDef needs before the type lists exist (the spec's var and scroll obj).

internal object DreamMentorObjs : ObjReferences() {
    val dream_lantern = find("dream_lantern")
}

internal object DreamMentorVarBits : VarBitReferences() {
    val dream_prog = find("dream_prog")
}
