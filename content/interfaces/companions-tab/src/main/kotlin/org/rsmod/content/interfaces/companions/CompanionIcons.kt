package org.rsmod.content.interfaces.companions

import org.rsmod.api.type.builders.obj.ObjBuilder
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.script.dsl.ObjPluginBuilder

/**
 * Icons for the Companions tab grid (Ryan: the placeholder objs showed "Hammer" etc.). Each
 * companion is a custom obj named after them with the npc's chathead model (cache npc op 62, the
 * first head model; the npc's recolours applied), plus a darkened "locked" twin shown until the
 * companion is unlocked (the cache can't generate real placeholders here). Minigames reuses the
 * Games necklace's model and view.
 *
 * View angles are first guesses: Ryan-test and tune zoom2d / xan2d / yan2d.
 */
internal object CompanionIconBuilds : ObjBuilder() {
    init {
        build("companion_icon_doric") { doric("Doric", "Doric, your companion.") }
        build("companion_icon_doric_locked") {
            doric("Doric (locked)", "Complete Doric's Quest to unlock Doric.")
            locked()
        }
        build("companion_icon_myarm") { myArm("My Arm", "My Arm, your companion.") }
        build("companion_icon_myarm_locked") {
            myArm("My Arm (locked)", "Complete My Arm's Big Adventure to unlock My Arm.")
            locked()
        }
        build("companion_icon_minigames") {
            name = "Minigames"
            desc = "Open the minigame grouping list."
            model = NECKLACE_MODEL
            zoom2d = 465
            xan2d = 1281
            yan2d = 166
            xof2d = 7
            yof2d = 66
        }
    }

    private fun ObjPluginBuilder.doric(name: String, desc: String) {
        this.name = name
        this.desc = desc
        model = DORIC_HEAD
        headView()
        // npc doric (3893) recolours.
        recol1s = 8485
        recol1d = 801
        recol2s = 7473
        recol2d = 920
        recol3s = 5784
        recol3d = 4521
        recol4s = 10330
        recol4d = 10322
    }

    private fun ObjPluginBuilder.myArm(name: String, desc: String) {
        this.name = name
        this.desc = desc
        model = MY_ARM_HEAD
        headView()
        // npc myarm_fixed (742) recolour.
        recol1s = 61
        recol1d = 10421
    }

    private fun ObjPluginBuilder.headView() {
        zoom2d = 700
        xan2d = 0
        yan2d = 0
    }

    /** Much darker lighting reads as greyed out in the grid. */
    private fun ObjPluginBuilder.locked() {
        ambient = -60
        contrast = 0
    }

    private const val DORIC_HEAD = 1
    private const val MY_ARM_HEAD = 3790
    private const val NECKLACE_MODEL = 2506
}

internal object CompanionIconObjs : ObjReferences() {
    val doric = find("companion_icon_doric")
    val doric_locked = find("companion_icon_doric_locked")
    val myarm = find("companion_icon_myarm")
    val myarm_locked = find("companion_icon_myarm_locked")
    val minigames = find("companion_icon_minigames")
}
