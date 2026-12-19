package org.rsmod.content.travel.mushtrees

import com.github.michaelbull.logging.InlineLogger
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Mycelium Transportation System (OSRS Wiki "Mycelium Transportation System", the page "Magic
 * Mushtree" redirects to): four Magic Mushtrees on Fossil Island, "Use" on any of them.
 *
 * - Wiki: "In order to access them, they must be discovered by walking to their locations. After
 *   attempting to use them, the location will be unlocked." Using a tree marks it found (one bit
 *   per tree in the saved server varp [MushtreeVarps.found], custom id 65488, skilling overflow
 *   range), then opens the system's interface (cache `fossil_mushtrees`, 608; its onload cs2 2159
 *   takes the four buttons and gives them the 1-4 keys).
 * - A found tree's button takes the player there. Destinations and the 6-tick duration are
 *   Shortest Path's `magic_mushtrees.tsv`; the trees' numbers and names are the Wiki's location
 *   table (1. House on the Hill, 2. Verdant Valley, 3. Sticky Swamp, 4. Mushroom Meadow).
 * - Each tree is told apart by its cache map placement ([Mushtree.loc]): `fossil_magic_mushtree_
 *   trunk1` (30920) at the House on the Hill, `fossil_magic_mushtree_trunk3` (30924) at the other
 *   three. `fossil_magic_mushtree_trunk2` (30922, a Wiki id with no map placement) is bound too.
 *
 * Authored (not Wiki): the button labels' format and the "Not yet found" text (the cache's text
 * components are empty, and the server writes them), the refusal message for a tree not yet
 * found, and the trip itself (no teleport animation or graphic: the cache names none for the
 * mushtrees; the player is moved when the 6 ticks are up).
 */
class MyceliumNetwork : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onOpLoc1(MushtreeLocs.trunk1) { use(it.loc) }
        onOpLoc1(MushtreeLocs.trunk2) { use(it.loc) }
        onOpLoc1(MushtreeLocs.trunk3) { use(it.loc) }
        logger.debug { "Mycelium Transportation System: ${Mushtree.entries.size} trees." }
    }

    /**
     * The four buttons are cache pause buttons (static events bit 0), so a click or a 1-4 key
     * comes back as resume_pausebutton on the button; the handler closes the modal.
     */
    private suspend fun ProtectedAccess.use(loc: BoundLocInfo) {
        val here = Mushtree.entries.firstOrNull { it.loc == loc.coords }
        if (here != null) vars[MushtreeVarps.found] = vars[MushtreeVarps.found] or here.bit
        ifOpenMainModal(MushtreeInterfaces.network)
        for (tree in Mushtree.entries) {
            ifSetText(tree.label(), if (isFound(player, tree)) tree.title else NOT_FOUND)
        }
        val input = pauseButton()
        val picked = Mushtree.entries.firstOrNull { input.isComponentType(it.button()) } ?: return
        travel(picked)
    }

    private suspend fun ProtectedAccess.travel(tree: Mushtree) {
        if (!isFound(player, tree)) {
            mes("You haven't found that Magic Mushtree yet.") // Authored (not Wiki).
            return
        }
        ifClose()
        delay(TRAVEL_TICKS)
        telejump(tree.dest)
    }

    companion object {
        /** Shortest Path `magic_mushtrees.tsv`: every trip's duration. */
        const val TRAVEL_TICKS = 6

        /** Authored (not Wiki): a tree not yet found. */
        const val NOT_FOUND = "Not yet found"

        fun isFound(player: Player, tree: Mushtree): Boolean =
            (player.vars[MushtreeVarps.found] and tree.bit) != 0
    }
}

/**
 * The four trees in the Wiki's order. [loc] is the tree's cache map placement (the Use loc);
 * [dest] is Shortest Path's arrival tile.
 */
enum class Mushtree(
    val title: String,
    val loc: CoordGrid,
    val dest: CoordGrid,
    val button: () -> ComponentType,
    val label: () -> ComponentType,
) {
    HouseOnTheHill(
        "1. House on the Hill",
        CoordGrid(3764, 3880, 1),
        CoordGrid(3764, 3879, 1),
        { MushtreeComponents.button1 },
        { MushtreeComponents.tree1 },
    ),
    VerdantValley(
        "2. Verdant Valley",
        CoordGrid(3758, 3756, 0),
        CoordGrid(3760, 3758, 0),
        { MushtreeComponents.button2 },
        { MushtreeComponents.tree2 },
    ),
    StickySwamp(
        "3. Sticky Swamp",
        CoordGrid(3677, 3755, 0),
        CoordGrid(3676, 3755, 0),
        { MushtreeComponents.button3 },
        { MushtreeComponents.tree3 },
    ),
    MushroomMeadow(
        "4. Mushroom Meadow",
        CoordGrid(3674, 3871, 0),
        CoordGrid(3676, 3871, 0),
        { MushtreeComponents.button4 },
        { MushtreeComponents.tree4 },
    );

    /** This tree's bit in [MushtreeVarps.found]. */
    val bit: Int
        get() = 1 shl ordinal
}

/**
 * Custom server varp 65488 (skilling overflow range 65450-65499, allocated from 65499 down): bits
 * 0-3 = the trees in [Mushtree] order found. Perm (saved), never sent to the client.
 */
object MushtreeVarpBuilds : VarpBuilder() {
    init {
        build("mycelium_found") { permanent = true }
    }
}

object MushtreeVarps : VarpReferences() {
    val found = find("mycelium_found")
}

object MushtreeLocs : LocReferences() {
    val trunk1 = find("fossil_magic_mushtree_trunk1")
    val trunk2 = find("fossil_magic_mushtree_trunk2")
    val trunk3 = find("fossil_magic_mushtree_trunk3")
}

object MushtreeInterfaces : InterfaceReferences() {
    val network = find("fossil_mushtrees")
}

object MushtreeComponents : ComponentReferences() {
    val button1 = find("fossil_mushtrees:button1")
    val button2 = find("fossil_mushtrees:button2")
    val button3 = find("fossil_mushtrees:button3")
    val button4 = find("fossil_mushtrees:button4")
    val tree1 = find("fossil_mushtrees:tree1")
    val tree2 = find("fossil_mushtrees:tree2")
    val tree3 = find("fossil_mushtrees:tree3")
    val tree4 = find("fossil_mushtrees:tree4")
}
