package org.rsmod.content.quests.valetotems

import jakarta.inject.Inject
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Vale Totems (OSRS Wiki miniquest). The spec content/quests/specs/vale_totems.toml holds Ranulph's and Isadora's
 * talk and the rewards; the totem steps (build, carve, decorate, claim) are site 1's loc ops in content/skills/fletching
 * ValeTotems.kt, which also gates the minigame on this miniquest. This script holds the QuestDef, the bind and the
 * hooks that read site 1's varbits for the talk.
 *
 * `ent_totems_intro` varbit (Quest Helper valetotems): 30 the totem broken (Ranulph's "Yes."), 40 decorated (ValeTotems.kt),
 * 50 the ents' offerings left, 60 claimed, 100 complete.
 */
class ValeTotemsMiniquest @Inject constructor(private val spec: QuestSpecRunner) : PluginScript() {
    override fun ScriptContext.startup() {
        with(spec) { bind(VALE_TOTEMS, SPEC, ValeTotemsMiniquest::class.java, hooks()) }
    }

    private fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            predicate(BUILT) { player -> player.vars[ValeTotemsVarBits.site_1_base] != 0 }
            predicate(CARVED) { player -> player.vars[ValeTotemsVarBits.site_1_base_carved] == 1 }
            // The ents' visit leaves offerings at the totem (transcript "Talking to Ranulph or Isadora (3)"):
            // a non-zero count shows the site's Claim op; ValeTotems.kt's claim at 50 gives the fixed 100.
            action(OFFERINGS) { vars[ValeTotemsVarBits.site_1_points] = 1 }
        }

    companion object {
        const val SPEC = "vale_totems"
        const val BUILT = "vale_built"
        const val CARVED = "vale_carved"
        const val OFFERINGS = "vale_offerings"

        /** Quest Helper's start cutscene values; Ranulph's talk runs the whole scene, so they are never written here. */
        const val CUTSCENE_ENT = 10
        const val CUTSCENE_TOTEM = 20
        /** The spec's set_state:30 (Ranulph's "Yes."): the totem broken, build it. */
        const val STARTED = 30
        /** ValeTotems.kt's INTRO_DECORATED: the last decoration added. */
        const val DECORATED = 40
        /** The spec's set_state:50: the ents' gift left at the totem. */
        const val GIFT_LEFT = 50
        /** ValeTotems.kt's INTRO_CLAIMED: the gift claimed. */
        const val CLAIMED = 60

        val VALE_TOTEMS: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varbit = { ValeTotemsVarBits.progress },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { ValeTotemsObjs.book },
                    listRow = "miniquest_valetotems",
                )
            }
    }
}

// The cache refs the QuestDef needs before the type lists exist (the spec's var and scroll obj), and site 1's.

internal object ValeTotemsObjs : ObjReferences() {
    val book = find("ent_totems_intro_book")
}

internal object ValeTotemsVarBits : VarBitReferences() {
    val progress = find("ent_totems_intro")
    val site_1_base = find("ent_totems_site_1_base")
    val site_1_base_carved = find("ent_totems_site_1_base_carved")
    val site_1_points = find("ent_totems_site_1_points")
}
