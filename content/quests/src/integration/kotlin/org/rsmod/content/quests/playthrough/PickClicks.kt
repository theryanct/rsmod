package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.rsmod.api.config.refs.components
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The clicks of one random pick (a value the game picks at run time: Tristan's dig spot, the crypt's riddle, the fossil
 * map), played inside one server step: a playthrough's steps are fixed before the run, the pick isn't. The runner
 * checks no movement here, so this does:
 * - every tick the player's tile against the last one: a jump of more than [STEP] tiles, or another level, fails the
 *   step, unless it comes right after a loc click made here and named a transport ([locOp] `transport`);
 * - only real packets and clicks: a move click, a loc op, an inventory op, an interface button;
 * - each click has an effect within its ticks (`until`), else it fails with what was clicked and where.
 * [done] prints one line: the value, the clicks, the ticks, the transports.
 *
 * [mapLocs]: the booted server's map ([realMapLocs]); a loc the test world lacks is copied from it, as the runner does.
 * [deps]: the playthrough's handlers ([PlaythroughTypes.deps]): a loc's op is read off the form the player sees
 * (a multiloc), a button found by its name. Null outside a playthrough: loc ops on the base form, no buttons.
 */
internal class PickClicks(
    private val scope: GameTestScope,
    private val what: String,
    private val mapLocs: LocRegistry?,
    private val deps: PlaythroughDeps?,
) {
    private val player: Player
        get() = scope.player

    private var last: CoordGrid = player.coords
    private var transportAllowed = false
    private var clicks = 0
    private var ticks = 0
    private var transports = 0
    private val heard = ArrayList<String>()

    /** One tick, with the movement check. */
    fun tick() {
        // What the click itself sent (a held op's script runs at once): advance() clears the client before its cycle.
        collect()
        scope.advance()
        ticks++
        collect()
        val now = player.coords
        val jumped = now.level != last.level || now.chebyshevDistance(last) > STEP
        if (jumped) {
            check(transportAllowed) { "$what: the player went from $last to $now in one tick, with no transport clicked" }
            transportAllowed = false
            transports++
        }
        last = now
    }

    private fun collect() {
        for (message in scope.client.filterIsInstance<MessageGame>()) heard += message.message
        scope.client.clearOutgoing()
    }

    /** Ticks until [until] holds, at most [max]; false if it never did. */
    private fun waitFor(max: Int, until: () -> Boolean): Boolean {
        collect()
        repeat(max) {
            if (until()) return true
            tick()
        }
        return until()
    }

    /** Whether a game message containing [text] came since the last click. */
    fun heard(text: String): Boolean = heard.any { text in it }

    /** A move click on [to]; its effect: the player stands on [to] (or within [near] of it) and stopped. */
    fun walk(to: CoordGrid, near: Int = 0, max: Int = WALK_TICKS) {
        click()
        with(scope) { player.moveGameClick(to) }
        val ok = waitFor(max) { player.coords.chebyshevDistance(to) <= near && player.coords.level == to.level && player.routeDestination.isEmpty() }
        check(ok) { "$what: a move click on $to left the player at ${player.coords} after $max ticks" }
    }

    /**
     * Walks to [to] by move clicks of at most [hop] tiles each, as a player clicks across a big area; each click must
     * bring the player nearer.
     */
    fun walkFar(to: CoordGrid, near: Int = 0, hop: Int = HOP) {
        var n = 0
        while (player.coords.chebyshevDistance(to) > near) {
            check(n++ < MAX_HOPS) { "$what: $MAX_HOPS move clicks and still ${player.coords.chebyshevDistance(to)} tiles from $to" }
            val from = player.coords
            val dx = (to.x - from.x).coerceIn(-hop, hop)
            val dz = (to.z - from.z).coerceIn(-hop, hop)
            val step = CoordGrid(from.x + dx, from.z + dz, to.level)
            click()
            with(scope) { player.moveGameClick(step) }
            waitFor(WALK_TICKS) { player.routeDestination.isEmpty() && player.coords != from }
            check(player.coords.chebyshevDistance(to) < from.chebyshevDistance(to)) {
                "$what: a move click towards $to (on $step) brought the player no nearer: ${player.coords}"
            }
        }
    }

    /**
     * The loc [name] nearest [near] (within [radius]), its op labelled [label] clicked (on the form the player sees);
     * its effect is [until], within [max] ticks. [transport]: the click may move the player off by more than a step
     * (a ladder, stairs).
     */
    fun locOp(name: String, near: CoordGrid, label: String, radius: Int = LOC_RADIUS, transport: Boolean = false, max: Int = WALK_TICKS, until: () -> Boolean) {
        val loc = locFor(name, near, radius)
        val base = scope.locTypes[loc]
        val shown = deps?.locInteractions?.multiLoc(loc, base, player.vars)?.let { scope.locTypes[it] } ?: base
        val op = shown.op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        check(op in 1..5) { "$what: $name at ${loc.coords} has no $label (${shown.op.toList()})" }
        click()
        transportAllowed = transport
        with(scope) {
            when (op) {
                1 -> player.opLoc1(loc)
                2 -> player.opLoc2(loc)
                3 -> player.opLoc3(loc)
                4 -> player.opLoc4(loc)
                5 -> player.opLoc5(loc)
                else -> error("$what: no loc op $op")
            }
        }
        check(waitFor(max, until)) { "$what: $label on $name at ${loc.coords} had no effect in $max ticks (player at ${player.coords})" }
    }

    /** [obj] used on the loc [name] nearest [near] (the client's item-on-loc click); its effect is [until]. */
    fun useOnLoc(obj: String, name: String, near: CoordGrid, radius: Int = LOC_RADIUS, max: Int = WALK_TICKS, until: () -> Boolean) {
        val loc = locFor(name, near, radius)
        val id = PlaythroughNames.obj(obj)
        val slot = player.inv.indices.firstOrNull { player.inv[it]?.id == id } ?: error("$what: no $obj carried")
        click()
        with(scope) { player.useOnLoc(loc, slot) }
        check(waitFor(max, until)) { "$what: $obj on $name at ${loc.coords} had no effect in $max ticks (player at ${player.coords})" }
    }

    /** The inventory click on [obj]'s [op], as the client sends it; its effect is [until]. */
    fun heldOp(obj: String, op: String, max: Int = HELD_TICKS, until: () -> Boolean) {
        val type = scope.objTypes.types.getValue(PlaythroughNames.obj(obj))
        val slot = player.inv.indices.firstOrNull { player.inv[it]?.id == type.id } ?: error("$what: no $obj carried")
        val index = type.iop.indexOfFirst { it.equals(op, ignoreCase = true) }
        check(index in 0..4) { "$what: $obj has no $op (${type.iop.toList()})" }
        click()
        check(scope.eventBus.publish(IfOverlayButton(player, components.inv_items, slot, type, HELD_OPS[index]))) { "$what: nothing handles $op on $obj" }
        check(waitFor(max, until)) { "$what: $op on $obj had no effect in $max ticks" }
    }

    /** A button of an open interface ([component] as the runner names it), [sub] its slot; its effect is [until]. */
    fun button(component: String, sub: Int = -1, op: Int = 1, max: Int = HELD_TICKS, until: () -> Boolean) {
        val all = checkNotNull(deps) { "$what: no buttons outside a playthrough" }.componentTypes
        val type = all[org.rsmod.game.ui.Component(PlaythroughNames.component(component))]
        click()
        with(scope) { player.ifButton(type, comsub = sub, op = IfButtonOp.entries.first { it.slot == op }) }
        check(waitFor(max, until)) { "$what: button $component ($sub, op $op) had no effect in $max ticks" }
    }

    /** A drag on an open interface's [component], slot [from] onto slot [to] (one packet); its effect is [until]. */
    fun drag(component: String, from: Int, to: Int, max: Int = HELD_TICKS, until: () -> Boolean) {
        val all = checkNotNull(deps) { "$what: no buttons outside a playthrough" }.componentTypes
        val type = all[org.rsmod.game.ui.Component(PlaythroughNames.component(component))]
        click()
        with(scope) { player.ifButtonD(type, fromComsub = from, intoComsub = to) }
        check(waitFor(max, until)) { "$what: a drag on $component ($from to $to) had no effect in $max ticks" }
    }

    /** A varbit or varp of the player by its name, as the game holds it now (the pick's value). */
    fun varbit(name: String): Int = player.vars[checkNotNull(deps) { "$what: no types" }.varBitTypes.types.getValue(PlaythroughNames.varbit(name))]

    fun varp(name: String): Int = player.vars[checkNotNull(deps) { "$what: no types" }.varpTypes.types.getValue(PlaythroughNames.varp(name))]

    /** The pick's one line, for a red to be repeated. */
    fun done(value: Any) {
        println("RANDOM-PICK $what: value $value, clicks $clicks, ticks $ticks, transports $transports")
    }

    private fun click() {
        clicks++
        heard.clear()
        scope.client.clearOutgoing()
    }

    private fun locFor(name: String, near: CoordGrid, radius: Int): BoundLocInfo {
        val id = PlaythroughNames.loc(name)
        val zones = LinkedHashMap<ZoneKey, CoordGrid>()
        for (dx in -radius..radius) for (dz in -radius..radius) near.translate(dx, dz).let { zones.putIfAbsent(ZoneKey.from(it), it) }
        fun closest(found: Sequence<LocInfo>) =
            found.filter { matches(it.id, id) && it.coords.level == near.level && it.coords.chebyshevDistance(near) <= radius }.minByOrNull { it.coords.chebyshevDistance(near) }
        val local = closest(zones.values.asSequence().flatMap { scope.findLocs(it) })
        if (local != null) return BoundLocInfo(local, scope.locTypes[local])
        val real = mapLocs?.let { reg -> closest(zones.keys.asSequence().flatMap { reg.findAll(it) }) } ?: error("$what: no $name within $radius of $near")
        return scope.placeMapLoc(real.coords, scope.locTypes.types.getValue(real.id), real.shape, real.angle)
    }

    /** As the runner: the loc itself, or a multiloc with [wanted] among its forms. */
    private fun matches(locId: Int, wanted: Int): Boolean {
        if (locId == wanted) return true
        val type = scope.locTypes.types[locId] ?: return false
        return type.multiLocDefault == wanted || type.multiLoc.any { (it.toInt() and 0xFFFF) == wanted }
    }

    companion object {
        /** A run's step is 2 tiles a tick. */
        const val STEP = 2
        const val HOP = 20
        const val MAX_HOPS = 40
        const val WALK_TICKS = 40
        const val HELD_TICKS = 5
        const val LOC_RADIUS = 8

        /** The client's inventory buttons for an item's ops 1 to 5. */
        val HELD_OPS = listOf(IfButtonOp.Op2, IfButtonOp.Op3, IfButtonOp.Op4, IfButtonOp.Op6, IfButtonOp.Op7)
    }
}
