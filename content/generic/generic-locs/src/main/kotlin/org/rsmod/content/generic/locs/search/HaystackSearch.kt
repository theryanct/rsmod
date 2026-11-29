package org.rsmod.content.generic.locs.search

import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.hit.HitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Searching haystacks and searchable hay bales (OSRS Wiki, Haystack / Hay bale; rates per Mod Ash):
 * 10% a needle ("Wow! A needle! Now what are the chances of finding that?"), 2% pricked by it for
 * 1 hitpoint without taking it, otherwise nothing. The Wiki gives no text for the last two, so
 * those messages are ours.
 */
class HaystackSearch : PluginScript() {
    override fun ScriptContext.startup() {
        for (stack in haystack_locs.searchable) onOpLoc1(stack) { search() }
    }

    private suspend fun ProtectedAccess.search() {
        mes("You search the hay...")
        delay(2)
        val roll = random.of(ROLL)
        when {
            roll < NEEDLE -> {
                if (inv.isFull()) {
                    mes("You don't have enough inventory space.")
                    return
                }
                invAdd(inv, haystack_objs.needle)
                mes("Wow! A needle! Now what are the chances of finding that?")
            }
            roll < NEEDLE + PRICK -> {
                mes("Ow! Something sharp pricks your hand.")
                player.queueHit(0, HitType.Typeless, 1)
            }
            else -> mes("You find nothing of interest.")
        }
    }

    private companion object {
        const val ROLL = 100
        const val NEEDLE = 10
        const val PRICK = 2
    }
}

internal typealias haystack_locs = HaystackLocs

internal object HaystackLocs : LocReferences() {
    /** The ones with a Search op (243): hay bales, haystacks. */
    val searchable =
        listOf(find("haystack"), find("haystack2"), find("haystack3"), find("haybail"))
}

internal typealias haystack_objs = HaystackObjs

internal object HaystackObjs : ObjReferences() {
    val needle = find("needle")
}
