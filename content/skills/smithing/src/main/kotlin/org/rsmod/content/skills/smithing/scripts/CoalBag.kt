package org.rsmod.content.skills.smithing.scripts

import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The coal bag (OSRS Wiki "Coal bag"): holds 27 coal, 36 with a Smithing cape worn. Fill takes
 * the inventory's coal, Empty puts it back as space allows, Check counts it, and Open / Close swap
 * the bag's form. An open bag catches mined coal (Mining). When smelting, coal in the bag is used
 * after the inventory's coal ([Smelting]). The count is the cache varbit `coal_bag_storage_count`,
 * also the bank's extra-op count. The messages are authored (the Wiki quotes none).
 *
 * Not built: the Blast Furnace's coal-bag deposit, superheat drawing from the bag.
 */
class CoalBag : PluginScript() {
    override fun ScriptContext.startup() {
        for (bag in listOf(objs.coal_bag, objs.coal_bag_open)) {
            onOpHeld1(bag) { fill() }
            onOpHeld3(bag) { check() }
            onOpHeld4(bag) { empty() }
        }
        onOpHeld2(objs.coal_bag) { swap(objs.coal_bag, objs.coal_bag_open) }
        onOpHeld2(objs.coal_bag_open) { swap(objs.coal_bag_open, objs.coal_bag) }
    }

    private fun ProtectedAccess.fill() {
        val space = CoalBags.capacity(player) - CoalBags.stored(player)
        if (space <= 0) {
            mes("Your coal bag is already full.") // Authored (not Wiki).
            return
        }
        val count = minOf(space, invTotal(inv, CoalBagObjs.coal))
        if (count <= 0) {
            mes("You don't have any coal to put in the bag.") // Authored (not Wiki).
            return
        }
        invDel(inv, CoalBagObjs.coal, count)
        CoalBags.set(player, CoalBags.stored(player) + count)
        mes("You fill the coal bag. It now holds ${CoalBags.stored(player)} coal.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.empty() {
        val stored = CoalBags.stored(player)
        if (stored <= 0) {
            mes("Your coal bag is empty.") // Authored (not Wiki).
            return
        }
        val count = minOf(stored, inv.freeSpace())
        if (count <= 0) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        invAdd(inv, CoalBagObjs.coal, count)
        CoalBags.set(player, stored - count)
        mes("You take $count coal out of the bag.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.check() {
        val stored = CoalBags.stored(player)
        mes(if (stored == 1) "Your coal bag has 1 coal in it." else "Your coal bag has $stored coal in it.") // Authored.
    }

    private fun ProtectedAccess.swap(from: ObjType, to: ObjType) {
        invReplace(inv, from, 1, to)
    }
}

/** The coal bag's count and capacity, shared with [Smelting]. */
internal object CoalBags {
    private const val CAPACITY = 27
    private const val CAPE_CAPACITY = 36

    fun stored(player: Player): Int = player.vars[varbits.coal_bag_storage_count]

    fun set(player: Player, value: Int) = VarPlayerIntMapSetter.set(player, varbits.coal_bag_storage_count, value)

    /** Carried (closed or open): the bag's coal counts for smelting only while it's in the inventory. */
    fun carried(player: Player): Boolean =
        objs.coal_bag in player.inv || objs.coal_bag_open in player.inv

    fun capacity(player: Player): Int {
        val capes = listOf(objs.smithing_skillcape, objs.smithing_skillcape_t)
        return if (capes.any { it in player.worn }) CAPE_CAPACITY else CAPACITY
    }
}

internal object CoalBagObjs : ObjReferences() {
    val coal = find("coal")
}
