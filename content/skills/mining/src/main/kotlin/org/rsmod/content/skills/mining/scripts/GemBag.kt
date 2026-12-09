package org.rsmod.content.skills.mining.scripts

import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The gem bag (OSRS Wiki "Gem bag"): 60 of each uncut sapphire, emerald, ruby, diamond and
 * dragonstone. Fill (or a gem used on it) stores the inventory's uncut gems ("You add the gem[s]
 * to your bag."), Empty takes them back as space allows, Check lists them, and Open / Close swap
 * its form. An open bag catches mined gems ("You put it straight into your open gem bag.",
 * [Mining]). Counts live in server varp `gem_bag_contents` (65047), 6 bits per gem.
 * Check / Empty / full-bag lines are authored.
 */
class GemBag : PluginScript() {
    override fun ScriptContext.startup() {
        for (bag in GemBagObjs.bags) {
            onOpHeld1(bag) { fill() }
            onOpHeld3(bag) { check() }
            onOpHeld4(bag) { empty() }
            for (gem in GemBagObjs.gems) onOpHeldU(gem, bag) { fill() }
        }
        onOpHeld2(GemBagObjs.closed) { invReplace(inv, GemBagObjs.closed, 1, GemBagObjs.open) }
        onOpHeld2(GemBagObjs.open) { invReplace(inv, GemBagObjs.open, 1, GemBagObjs.closed) }
    }

    private fun ProtectedAccess.fill() {
        var added = 0
        for ((index, gem) in GemBagObjs.gems.withIndex()) {
            val room = GemBags.CAPACITY - GemBags.count(player, index)
            val count = minOf(room, invTotal(inv, gem))
            if (count <= 0) continue
            invDel(inv, gem, count)
            GemBags.set(player, index, GemBags.count(player, index) + count)
            added += count
        }
        when {
            added > 0 -> mes(if (added == 1) "You add the gem to your bag." else "You add the gems to your bag.")
            GemBagObjs.gems.none { invTotal(inv, it) > 0 } -> mes("You have no uncut gems to put in the bag.") // Authored.
            else -> mes("Your gem bag can't hold any more of those gems.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.empty() {
        var taken = 0
        for ((index, gem) in GemBagObjs.gems.withIndex()) {
            val count = minOf(GemBags.count(player, index), inv.freeSpace())
            if (count <= 0) continue
            invAdd(inv, gem, count)
            GemBags.set(player, index, GemBags.count(player, index) - count)
            taken += count
        }
        mes(if (taken == 0) "Your gem bag is empty." else "You empty the gem bag.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.check() {
        val names = listOf("Sapphires", "Emeralds", "Rubies", "Diamonds", "Dragonstones")
        val parts = names.mapIndexed { i, name -> "$name: ${GemBags.count(player, i)}" }
        mes(parts.joinToString(" / ")) // Authored (not Wiki).
    }
}

/** The gem bag's per-gem counts (shared with [Mining]'s open-bag catch). */
internal object GemBags {
    const val CAPACITY = 60
    private const val BITS = 6
    private const val MASK = (1 shl BITS) - 1

    fun count(player: Player, index: Int): Int = (player.vars[GemBagVarps.contents] shr (index * BITS)) and MASK

    fun set(player: Player, index: Int, value: Int) {
        val shift = index * BITS
        val old = player.vars[GemBagVarps.contents]
        val new = (old and (MASK shl shift).inv()) or ((value and MASK) shl shift)
        VarPlayerIntMapSetter.set(player, GemBagVarps.contents, new)
    }

    /** True when [gem] went into a carried open bag. */
    fun catch(player: Player, gem: ObjType): Boolean {
        if (GemBagObjs.open !in player.inv) return false
        val index = GemBagObjs.gems.indexOfFirst { it.id == gem.id }
        if (index == -1 || count(player, index) >= CAPACITY) return false
        set(player, index, count(player, index) + 1)
        return true
    }
}

internal object GemBagObjs : ObjReferences() {
    val closed = find("gem_bag")
    val open = find("gem_bag_open")
    val bags = listOf(closed, open)
    /** Bit-field order: sapphire, emerald, ruby, diamond, dragonstone. */
    val gems =
        listOf(
            find("uncut_sapphire"),
            find("uncut_emerald"),
            find("uncut_ruby"),
            find("uncut_diamond"),
            find("uncut_dragonstone"),
        )
}

internal object GemBagVarps : VarpReferences() {
    /** Server varp (65047): 6 bits per gem, sapphire first. */
    val contents = find("gem_bag_contents")
}

internal object GemBagVarpBuilds : VarpBuilder() {
    init {
        build("gem_bag_contents")
    }
}
