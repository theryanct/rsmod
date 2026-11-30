package org.rsmod.content.other.teleportjewellery

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * POH jewellery box (Construction P2a utilities, OSRS Wiki "Jewellery box"): unlimited teleports to
 * the destinations of the jewellery it was built from. Basic: ring of dueling + games necklace;
 * fancy adds the combat bracelet + skills necklace; ornate adds the amulet of glory + ring of wealth.
 * The built loc is a multiloc (poh_jewellerybox_multi: the last destination's quick op); every
 * variant's "Teleport Menu" opens the menu (pick the jewellery, then where), and a variant's other
 * op that names a destination goes straight there. Destinations, anim and the move are the teleport
 * jewellery ones (jewellery.tsv); the house is never in the Wilderness, so there's no level check.
 */
class JewelleryBoxScript @Inject constructor(private val locTypes: LocTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        for ((tier, box) in JewelleryBoxLocs.boxes.withIndex()) {
            val families = TIERS.take(tier + 1).flatten().mapNotNull { JewelleryData.families[it] }
            val variants = listOf(box.id) + locTypes[box.id]!!.multiLoc.map { it.toInt() and 0xFFFF }.filter { it != 0xFFFF }
            for (id in variants.distinct()) {
                val type = locTypes[id] ?: continue
                for ((index, label) in type.op.withIndex()) {
                    label ?: continue
                    if (label.equals(MENU, ignoreCase = true)) {
                        bind(type, index + 1) { menu(families) }
                        continue
                    }
                    val dest = families.flatMap { it.dests }.firstOrNull { it.matches(label) } ?: continue
                    bind(type, index + 1) { go(dest) }
                }
            }
        }
    }

    private fun ScriptContext.bind(type: LocType, op: Int, action: suspend ProtectedAccess.() -> Unit) {
        if (isLocOpBound(type, op)) return
        when (op) {
            1 -> onOpLoc1(type) { action() }
            2 -> onOpLoc2(type) { action() }
            3 -> onOpLoc3(type) { action() }
            4 -> onOpLoc4(type) { action() }
            5 -> onOpLoc5(type) { action() }
        }
    }

    private suspend fun ProtectedAccess.menu(families: List<JewelleryFamily>) {
        val family =
            pick(families.map { FAMILY_NAMES.getValue(it.name) to it }, "Which jewellery?") as? JewelleryFamily
                ?: return
        val dest = pick(family.dests.map { it.label to it }, "Where would you like to teleport to?") as? JewelleryDest ?: return
        go(dest)
    }

    private suspend fun ProtectedAccess.pick(options: List<Pair<String, Any?>>, title: String): Any? {
        var start = 0
        while (true) {
            val rest = options.size - start
            val page = if (rest <= PAGE) options.subList(start, options.size) else options.subList(start, start + PAGE - 1) + (MORE to MORE)
            val o = page
            val chosen =
                when (o.size) {
                    1 -> o[0].second
                    2 -> choice2(o[0].first, o[0].second, o[1].first, o[1].second, title = title)
                    3 -> choice3(o[0].first, o[0].second, o[1].first, o[1].second, o[2].first, o[2].second, title = title)
                    4 ->
                        choice4(
                            o[0].first, o[0].second, o[1].first, o[1].second,
                            o[2].first, o[2].second, o[3].first, o[3].second,
                            title = title,
                        )
                    else ->
                        choice5(
                            o[0].first, o[0].second, o[1].first, o[1].second,
                            o[2].first, o[2].second, o[3].first, o[3].second,
                            o[4].first, o[4].second,
                            title = title,
                        )
                }
            if (chosen != MORE) return chosen
            start += PAGE - 1
        }
    }

    private suspend fun ProtectedAccess.go(dest: JewelleryDest) {
        anim(JewellerySeqs.teleport)
        spotanim(JewellerySpots.teleport, height = SPOT_HEIGHT)
        soundSynth(JewellerySynths.teleport)
        delay(TELEPORT_DELAY)
        telejumpNear(dest.coords)
        resetAnim()
        spotanim(null)
        mes("You teleport to ${dest.label}.") // Authored (not Wiki).
    }

    private companion object {
        const val MENU = "Teleport Menu"
        const val MORE = "More..."
        const val PAGE = 5
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92

        /** The jewellery each box tier adds (Wiki "Jewellery box"). */
        val TIERS =
            listOf(
                listOf("ring_of_dueling", "games_necklace"),
                listOf("combat_bracelet", "skills_necklace"),
                listOf("amulet_of_glory", "ring_of_wealth"),
            )

        val FAMILY_NAMES =
            mapOf(
                "ring_of_dueling" to "Ring of dueling",
                "games_necklace" to "Games necklace",
                "combat_bracelet" to "Combat bracelet",
                "skills_necklace" to "Skills necklace",
                "amulet_of_glory" to "Amulet of glory",
                "ring_of_wealth" to "Ring of wealth",
            )
    }
}

internal object JewelleryBoxLocs : LocReferences() {
    /** Basic, fancy, ornate (the built multiloc parents). */
    val boxes = listOf(find("poh_jewellery_box_1"), find("poh_jewellery_box_2"), find("poh_jewellery_box_3"))
}
