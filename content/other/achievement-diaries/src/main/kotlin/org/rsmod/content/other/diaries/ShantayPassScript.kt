package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Shantay Pass gate (OSRS Wiki "Shantay Pass"): going south into the desert uses up a Shantay
 * pass; coming back north is free. Shantay's Buy-pass sells one for 5 coins (Transcript:Shantay,
 * "I want to buy a Shantay pass for 5 gold coins.").
 *
 * Desert Easy: "Enter the Desert with a set of desert robes equipped." (desert shirt, robe and
 * boots, Wiki Desert Diary; the desert outfit doesn't count).
 *
 * Not built: Shantay's Talk-to (jail and Tourist Trap branches), the gate guards' Pass op, the
 * Elite diary's free passage.
 */
class ShantayPassScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onOpLoc1(ShantayLocs.gate) { goThrough() }
        onOpNpc4(ShantayNpcs.shantay) { buyPass(it.npc) }
    }

    private suspend fun ProtectedAccess.buyPass(npc: Npc) {
        when {
            invTotal(inv, objs.coins) < PASS_PRICE ->
                startDialogue(npc) {
                    chatNpc(sad, "Sorry friend, the Shantay Pass is 5 gold coins. You don't seem to have enough money!")
                }
            inv.freeSpace() == 0 && invTotal(inv, objs.coins) > PASS_PRICE ->
                startDialogue(npc) { chatNpc(neutral, "Sorry friend, you'll need more inventory space to buy a pass.") }
            else -> {
                invDel(inv, objs.coins, PASS_PRICE)
                invAdd(inv, ShantayObjs.pass, 1)
                startDialogue { objbox(ShantayObjs.pass, "You purchase a Shantay Pass.") }
            }
        }
    }

    private suspend fun ProtectedAccess.goThrough() {
        logger.info { "SHANTAY gate: from ${player.coords}, pass=${invTotal(inv, ShantayObjs.pass)}" }
        val x = player.coords.x.coerceIn(3303, 3304)
        // A tick first: a teleport in the op's own tick is undone by the finishing route step.
        delay(1)
        // Strictly south: approached from the north, the route can end on the doorway's own row.
        if (player.coords.z < GATE_Z) {
            telejump(CoordGrid(x, NORTH_Z, 0))
            return
        }
        if (invTotal(inv, ShantayObjs.pass) == 0) {
            // Authored (not Wiki): the gate guard's "You'll need a Shantay pass to go through the gate".
            mes("You'll need a Shantay pass to go through the gate into the desert.")
            return
        }
        invDel(inv, ShantayObjs.pass, 1)
        mes("You hand your Shantay pass to the guard and go through the gate.") // Authored (not Wiki).
        telejump(CoordGrid(x, SOUTH_Z, 0))
        val worn = player.worn
        if (ShantayObjs.robes.all { it in worn }) {
            diaries.complete(player, DiaryTask.DesertDesertRobes)
        }
    }

    private companion object {
        const val PASS_PRICE = 5
        /** shantay_pass_henge_doorway (3302,3116, 4 wide); its transport rows land at z 3117 / start at 3115. */
        const val GATE_Z = 3116
        const val NORTH_Z = 3117
        const val SOUTH_Z = 3115
    }
}

internal object ShantayLocs : LocReferences() {
    val gate = find("shantay_pass_henge_doorway")
}

internal object ShantayNpcs : NpcReferences() {
    val shantay = find("shantay")
}

internal object ShantayObjs : ObjReferences() {
    val pass = find("shantay_pass")
    val robes = listOf(find("desert_shirt"), find("desert_robe"), find("desert_boots"))
}
