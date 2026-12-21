package org.rsmod.content.quests.insearchofthemyreque

import jakarta.inject.Inject
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Search of the Myreque (OSRS Wiki). The quest varp is the cache's `routequest` (0-105); Sani
 * and Harold's multinpcs read it, and the hideout members show while `route_hideout_npcs` is 0.
 * - Vanstrom Klause (Canifis pub) asks you to take steel weapons to the Myreque.
 * - Cyreg Paddlehorn (Mort'ton) is talked round; with a druid pouch he takes three planks to mend
 *   his Swamp Boaty (10 coins a trip, free with a Ring of Charos (a)).
 * - The rope bridge in the Hollows: three pieces to mend (a plank and 75 steel nails each, with a hammer).
 * - Curpile Fyod (the Hollows) asks three of six questions; all right lets you in.
 * - The cave behind the tree leads to the hideout: Veliaf takes the weapons (a steel longsword,
 *   two steel swords, a steel mace, a steel warhammer and a steel dagger); a skeleton hellhound
 *   attacks; Veliaf shows the way out to Canifis, where the Stranger sits in Vanstrom's chair.
 *   2 QP, 600 Attack, Defence, Strength, Hitpoints and Crafting xp.
 *
 * Spec-driven: content/quests/specs/in_search_of_the_myreque.toml holds the talk, the boat, the doors and the way out,
 * and the rewards; [InSearchOfTheMyrequeHooks] the parts in Kotlin. This script is the anchor.
 *
 * Simplified (Authored, not Wiki): the hideout doors, tunnel and escape arrival tiles and the
 * hideout spawns are best guesses (Ryan-test).
 */
class InSearchOfTheMyreque
@Inject
constructor(private val spec: QuestSpecRunner, private val myreque: InSearchOfTheMyrequeHooks) : PluginScript() {
    override fun ScriptContext.startup() {
        with(myreque) { bindScenes() }
        with(spec) { bind(IN_SEARCH_OF_THE_MYREQUE, SPEC, InSearchOfTheMyreque::class.java, myreque.hooks()) }
    }

    companion object {
        const val SPEC = "in_search_of_the_myreque"

        // Real OSRS values (Quest Helper InSearchOfTheMyreque; endstate 105).
        const val STARTED = 5
        const val CYREG_TALKED = 10
        const val CYREG = 15
        const val BOAT_FIXED = 20
        const val IN_HOLLOWS = 25
        /** All three pieces of the rope bridge mended. */
        const val BRIDGE_REPAIRED = 52
        const val CURPILE = 55
        const val ENTERED = 60
        const val VELIAF = 65
        const val WEAPONS = 71
        const val HELLHOUND_DEAD = 85
        const val EXIT = 90
        const val ESCAPED = 97
        const val COMPLETE = 105

        val IN_SEARCH_OF_THE_MYREQUE: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varp = { MyqVarps.quest },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { MyqScrollObjs.longsword },
                    listRow = "quest_insearchofthemyreque",
                )
            }
    }
}

// The cache refs the QuestDef needs before the type lists exist (the spec's var and scroll obj).

internal object MyqScrollObjs : ObjReferences() {
    val longsword = find("steel_longsword")
}

internal object MyqVarps : VarpReferences() {
    val quest = find("routequest")
}
