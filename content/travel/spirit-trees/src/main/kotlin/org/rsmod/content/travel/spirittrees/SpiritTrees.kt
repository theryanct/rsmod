package org.rsmod.content.travel.spirittrees

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The spirit tree network (Wiki "Spirit tree"): the trees' Travel op (shown by their multilocs once
 * Tree Gnome Village is complete) takes the player to any other tree: Tree Gnome Village, Gnome
 * Stronghold, Battlefield of Khazard, Grand Exchange. Landings are the nearest walkable tile by
 * each tree (Wiki map pins).
 *
 * Varrock Medium: "Use the spirit tree north of Varrock." (travelling from the Grand Exchange tree).
 *
 * Not built: the Talk-to dialogue, Last-destination, the Gnome Stronghold tree's Grand Tree
 * requirement to travel from it, farmed / POH / Prifddinas / Poison Waste trees, the
 * destination interface (a dialogue menu stands in). Messages are Authored.
 */
class SpiritTrees @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        for (tree in SpiritTreeLocs.travel) onOpLoc2(tree) { travel(it.loc) }
    }

    private suspend fun ProtectedAccess.travel(tree: BoundLocInfo) {
        val here = Dest.entries.minBy { it.pin.chebyshevDistance(tree.coords) }
        val others = Dest.entries.filter { it != here }
        var dest: Dest? = null
        startDialogue {
            dest =
                choice4(
                    others[0].label, others[0],
                    others[1].label, others[1],
                    others[2].label, others[2],
                    "Cancel", null,
                    title = "Where would you like to travel to?",
                )
        }
        val chosen = dest ?: return
        mes("You place your hands on the dry tough bark of the spirit tree, and feel a surge of energy run through your veins.")
        delay(2)
        telejumpNear(chosen.landing, radius = 2)
        if (here == Dest.GrandExchange) diaries.complete(player, DiaryTask.VarrockSpiritTree)
    }

    private enum class Dest(val label: String, val pin: CoordGrid, val landing: CoordGrid) {
        TreeGnomeVillage("Tree Gnome Village", CoordGrid(2543, 3168, 0), CoordGrid(2542, 3171, 0)),
        GnomeStronghold("Gnome Stronghold", CoordGrid(2460, 3445, 0), CoordGrid(2461, 3443, 0)),
        Battlefield("Battlefield of Khazard", CoordGrid(2555, 3260, 0), CoordGrid(2556, 3258, 0)),
        GrandExchange("Grand Exchange", CoordGrid(3184, 3509, 0), CoordGrid(3184, 3507, 0)),
    }
}

internal object SpiritTreeLocs : LocReferences() {
    /** The ent / stronghold_ent / spirittree_small multilocs' Travel children. */
    val travel =
        listOf(find("spirittree_big_2ops"), find("spirittree_big_2ops_orbs"), find("spirittree_small_2ops"))
}
