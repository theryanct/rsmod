package org.rsmod.content.skills.cooking.scripts

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.interact.LocTInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * The Cook-o-matic 100 (Lumbridge Castle kitchen range, `cooksquestrange`). Wiki "Cooking range
 * (Lumbridge Castle)": "only those who have completed the Cook's Assistant quest may use it. If one
 * tries before then, the cook will stop them." Its lower burn rates: bread stops burning at 34 there
 * (38 on an ordinary range).
 *
 * Bread at Cooking 34 with the burn roll pinned to 0.99: the Lumbridge curve (128/512) succeeds
 * 256/256, the ordinary curve (118/492) 245/256, so the ordinary curve burns on that roll.
 */
class CookomaticGateTest {
    class Deps @Inject constructor(val locT: LocTInteractions)

    @Test
    fun GameTestState.`without Cook's Assistant the cook stops the player using his range`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            val (range, type) = placeRange(lumbridgeRange())
            player.setVarp(varps.cookquest, NOT_STARTED)
            useDough(deps, range, type)
            assertRefused()
        }

    @Test
    fun GameTestState.`Cook's Assistant started is not enough, the cook still stops the player`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            val (range, type) = placeRange(lumbridgeRange())
            player.setVarp(varps.cookquest, STARTED)
            useDough(deps, range, type)
            assertRefused()
        }

    /** Deliberate burning (cooked meat on a range) is a use of the range too. */
    @Test
    fun GameTestState.`without Cook's Assistant the cook stops a deliberate burn on his range`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            val (range, type) = placeRange(lumbridgeRange())
            player.setVarp(varps.cookquest, NOT_STARTED)
            val meat = obj("cooked_meat")
            player.clearInv()
            player.inv[0] = InvObj(meat)
            deps.locT.interact(player, range, type, meat, components.inv_items, 0)
            advanceUntil({ player.ui.getModalOrNull(components.chatbox_chatmodal) != null }, timeoutTicks = 20)
            assertMessageSent("Cook|Hey, who said you could use that?")
            advance(ticks = 6)
            assertEquals(1, player.count(meat), "the cooked meat was burnt on the Cook's range")
            assertEquals(0, player.count(obj("burnt_meat")))
        }

    /** Passes on main too (the bonus was unconditional there): guards the completed path. */
    @Test
    fun GameTestState.`Cook's Assistant completed gets the lower burn rate`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            val (range, type) = placeRange(lumbridgeRange())
            player.setVarp(varps.cookquest, COMPLETE)
            random.next = WORST_ROLL
            useDough(deps, range, type)
            advanceUntil({ player.count(dough()) == 0 }, timeoutTicks = 20)
            assertEquals(1, player.count(obj("bread")), "the Lumbridge range burnt bread at Cooking 34")
            assertEquals(0, player.count(obj("burnt_bread")))
        }

    @Test
    fun GameTestState.`an ordinary range burns the same bread on the same roll`() =
        runInjectedGameTest(Deps::class, null, Cooking::class, LocUOpScript::class) { deps ->
            val ordinary =
                findLocTypes { it.name.equals("Range", ignoreCase = true) && it.internalName != "cooksquestrange" }
                    .first()
            val (range, type) = placeRange(ordinary)
            random.next = WORST_ROLL
            useDough(deps, range, type)
            advanceUntil({ player.count(dough()) == 0 }, timeoutTicks = 20)
            assertEquals(1, player.count(obj("burnt_bread")), "the ordinary curve should burn on this roll")
            assertEquals(0, player.count(obj("bread")))
        }

    private fun GameTestScope.lumbridgeRange(): UnpackedLocType =
        findLocTypes { it.internalName == "cooksquestrange" }.first()

    private fun GameTestScope.dough(): UnpackedObjType = obj("bread_dough")

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    /**
     * [type] on an empty square, the player west of it at Cooking 34. `cooksquestrange` has
     * force-approach flags (CI: REACH_REFUSED from the west at the default angle), so the angle is
     * the first that leaves the west side open (as AgilityCrossingTest does).
     */
    private fun GameTestScope.placeRange(type: UnpackedLocType): Pair<BoundLocInfo, UnpackedLocType> {
        val angle = LocAngle.entries.first { (rotate(it.id, type.forceApproachFlags) and WEST) == 0 }
        val range = placeMapLoc(SQUARE, type, angle = angle)
        player.teleport(range.coords.translateX(-1))
        player.setBaseLevel(stats.cooking, LEVEL)
        player.setCurrentLevel(stats.cooking, LEVEL)
        return range to type
    }

    /** Same as routefinder Rotations.rotate(angle, blockAccessFlags). */
    private fun rotate(angle: Int, blockAccessFlags: Int): Int {
        val flags = blockAccessFlags and 0xF
        return if (angle == 0) flags else ((flags shl angle) and 0xF) or (flags shr (4 - angle))
    }

    /** One bread dough (so no skillmulti) used on the range. */
    private fun GameTestScope.useDough(deps: Deps, range: BoundLocInfo, type: UnpackedLocType) {
        player.clearInv()
        player.inv[0] = InvObj(dough())
        deps.locT.interact(player, range, type, dough(), components.inv_items, 0)
    }

    private fun GameTestScope.assertRefused() {
        advanceUntil({ player.ui.getModalOrNull(components.chatbox_chatmodal) != null }, timeoutTicks = 20)
        // ifChatNpcSpecific echoes "title|text" as a Dialogue game message.
        assertMessageSent("Cook|Hey, who said you could use that?")
        advance(ticks = 6)
        assertEquals(1, player.count(dough()), "the dough was cooked on the Cook's range")
        assertEquals(0, player.count(obj("bread")))
        assertEquals(0, player.count(obj("burnt_bread")))
    }

    private companion object {
        const val NOT_STARTED = 0
        const val STARTED = 1
        const val COMPLETE = 2
        const val LEVEL = 34
        /** `SequenceRandom.randomDouble` is the queued value / 100.0. */
        const val WORST_ROLL = 99
        /** BlockAccessFlag west bit (north 0x1, east 0x2, south 0x4, west 0x8). */
        const val WEST = 0x8
        /** An empty map square, so no real collision is in the way. */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
    }
}
