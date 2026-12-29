package org.rsmod.content.other.teleportjewellery

import jakarta.inject.Inject
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.MapClock
import org.rsmod.game.entity.NpcList
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wiki "Cowbell amulet" (Ryan's find 2026-12-07: Charge/Teleport/Ring did nothing):
 * - Cache ops: empty Wear/Ring/Charge (2/3/4); charged Teleport/Wear/Ring/Check/Uncharge (1-5).
 * - "charged with air runes, to a maximum of 1,000 charges"; "Each air rune consumed adds one
 *   teleport charge"; "choose how many charges to add at once"; full: "The amulet is already
 *   fully charged." Uncharge: "the air runes for the remaining charges will return".
 * - "Each amulet holds charges independently": the count lives on the item (its obj vars).
 * - Teleport: the Lumbridge cow field (3259,3277, r 2), not past level 20 Wilderness; a nearby
 *   cow says "Moo?" (a calf "M-Moo?").
 * - Ring while Brutus hasn't respawned: he respawns 13 ticks later (36 naturally); ringing late
 *   never delays him (the Wiki's "longer respawn" quirk isn't reproduced).
 *
 * - Worn ops (cache params 451-453 = worn ops 2-4): empty Ring; charged Ring/Teleport/Check, on the
 *   worn amulet's own charges. Milking while worn: DairyCow ("6 ticks (3.6s) instead of 7").
 *
 * Authored (not Wiki): the chat lines other than "already fully charged", and the ring sound-free.
 */
class CowbellAmuletScript
@Inject
constructor(private val npcList: NpcList, private val worldClock: MapClock) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpHeld3(CowbellObjs.empty) { ring() }
        onOpHeld4(CowbellObjs.empty) { charge(it.slot) }
        onOpHeldU(objs.air_rune, CowbellObjs.empty) { charge(slotOf(CowbellObjs.empty.id)) }
        onOpHeld1(CowbellObjs.charged) { teleport(inv, it.slot) }
        onOpHeld3(CowbellObjs.charged) { ring() }
        onOpHeld4(CowbellObjs.charged) { check(inv, it.slot) }
        onOpWorn2(CowbellObjs.empty) { ring() }
        onOpWorn2(CowbellObjs.charged) { ring() }
        onOpWorn3(CowbellObjs.charged) { teleport(worn, it.slot) }
        onOpWorn4(CowbellObjs.charged) { check(worn, it.slot) }
        onOpHeld5(CowbellObjs.charged) { uncharge(it.slot) }
        onOpHeldU(objs.air_rune, CowbellObjs.charged) { charge(slotOf(CowbellObjs.charged.id)) }
    }

    private fun ProtectedAccess.slotOf(id: Int): Int = inv.indices.first { inv[it]?.id == id }

    private fun ProtectedAccess.charges(slot: Int): Int = charges(inv, slot)

    private fun charges(from: Inventory, slot: Int): Int =
        from[slot]?.takeIf { it.id == CowbellObjs.charged.id }?.vars ?: 0

    private suspend fun ProtectedAccess.charge(slot: Int) {
        val current = charges(slot)
        val room = MAX_CHARGES - current
        if (room <= 0) {
            mes("The amulet is already fully charged.")
            return
        }
        val runes = invTotal(inv, objs.air_rune)
        if (runes <= 0) {
            mes("You need air runes to charge the amulet.") // Authored.
            return
        }
        val asked = countDialog("How many charges would you like to add? (0 - ${minOf(room, runes)})")
        val add = minOf(asked, room, runes)
        if (add <= 0) return
        if (inv[slot]?.id !in setOf(CowbellObjs.empty.id, CowbellObjs.charged.id)) return
        invDel(inv, objs.air_rune, add)
        val total = current + add
        inv[slot] = InvObj(CowbellObjs.charged, vars = total)
        mes("You add $add charges to the amulet. It now has $total charges.") // Authored.
    }

    private fun ProtectedAccess.check(from: Inventory, slot: Int) {
        mes("Your cowbell amulet has ${charges(from, slot)} charges.") // Authored.
    }

    private fun ProtectedAccess.uncharge(slot: Int) {
        val charges = charges(slot)
        if (charges > 0 && inv.freeSpace() == 0 && objs.air_rune !in inv) {
            mes("You don't have enough inventory space.") // Authored.
            return
        }
        inv[slot] = InvObj(CowbellObjs.empty)
        if (charges > 0) invAdd(inv, objs.air_rune, charges)
        mes("You remove $charges air runes from the amulet.") // Authored.
    }

    private suspend fun ProtectedAccess.teleport(from: Inventory, slot: Int) {
        if (org.rsmod.api.player.area.AreaBlocks.teleportBlocked(player)) return
        val charges = charges(from, slot)
        if (charges <= 0) return
        if (TeleportJewelleryScript.wildernessLevel(player.coords) > MAX_WILDERNESS) {
            mes("You can't use this teleport after level $MAX_WILDERNESS Wilderness.")
            return
        }
        // Spend the charge up front, on the amulet in that slot (it can't move during the delay).
        val left = charges - 1
        from[slot] = if (left > 0) InvObj(CowbellObjs.charged, vars = left) else InvObj(CowbellObjs.empty)
        if (from === worn && left == 0) rebuildAppearance()
        anim(JewellerySeqs.teleport)
        spotanim(JewellerySpots.teleport, height = SPOT_HEIGHT)
        soundSynth(JewellerySynths.teleport)
        delay(TELEPORT_DELAY)
        val dest = COW_FIELD.translate(random.of(-RADIUS, RADIUS), random.of(-RADIUS, RADIUS))
        telejumpNear(dest)
        resetAnim()
        spotanim(null)
        moo(dest)
    }

    /** "one of the nearby cows or cow calves at the destination will say Moo? or M-Moo?". */
    @OptIn(InternalApi::class)
    private fun moo(at: CoordGrid) {
        val cow =
            npcList
                .filter { !it.hidden && it.coords.level == at.level && it.coords.chebyshevDistance(at) <= MOO_RANGE }
                .filter { it.type.name == "Cow" || it.type.name == "Cow calf" }
                .minByOrNull { it.coords.chebyshevDistance(at) } ?: return
        cow.say(if (cow.type.name == "Cow calf") "M-Moo?" else "Moo?")
    }

    /** Brutus (`cowboss`) waiting to respawn comes back 13 ticks after the ring. */
    @OptIn(InternalApi::class)
    private fun ProtectedAccess.ring() {
        mes("You ring the cowbell.") // Authored.
        val due = worldClock.cycle + RING_RESPAWN_TICKS
        for (npc in npcList) {
            if (npc.type.internalName != BRUTUS || !npc.hidden) continue
            if (npc.lifecycleRespawnCycle > due) npc.lifecycleRespawnCycle = due
        }
    }

    internal companion object {
        const val MAX_CHARGES = 1000
        const val MAX_WILDERNESS = 20
        const val RING_RESPAWN_TICKS = 13
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92
        const val RADIUS = 2
        const val MOO_RANGE = 10
        const val BRUTUS = "cowboss"
        val COW_FIELD = CoordGrid(3259, 3277, 0)
    }
}

internal object CowbellObjs : ObjReferences() {
    val empty = find("cowbell_amulet_empty")
    val charged = find("cowbell_amulet")
}
