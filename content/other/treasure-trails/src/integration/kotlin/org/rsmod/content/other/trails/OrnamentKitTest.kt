package org.rsmod.content.other.trails

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj

/**
 * Ryan's find (2026-12-06): the occult ornament kit used on the occult necklace did nothing. Every
 * Wiki kit row (ornament_kits.tsv) makes its ornamented item, used either way round.
 */
class OrnamentKitTest {
    class Deps @Inject constructor(val heldU: HeldUInteractions)

    @Test
    fun GameTestState.`every ornament kit makes its ornamented item`() =
        runInjectedGameTest(Deps::class, null, OrnamentKitScript::class) { deps ->
            val failures = mutableListOf<String>()
            for ((index, row) in OrnamentKits.rows.withIndex()) {
                val kit = objTypes[OrnamentKitObjs.byName.getValue(row.kit)]
                val base = objTypes[OrnamentKitObjs.byName.getValue(row.base)]
                val result = objTypes[OrnamentKitObjs.byName.getValue(row.result)]
                player.clearInv()
                player.inv[0] = InvObj(kit)
                player.inv[1] = InvObj(base)
                // Alternate kit-on-item and item-on-kit.
                if (index % 2 == 0) {
                    player.withProtectedAccess { deps.heldU.interact(this, player.inv, kit, 0, base, 1) }
                } else {
                    player.withProtectedAccess { deps.heldU.interact(this, player.inv, base, 1, kit, 0) }
                }
                advance(ticks = 1)
                if (player.inv.count(result) != 1 || player.inv.count(kit) != 0) {
                    failures += "${row.kit} + ${row.base} -> ${row.result}"
                }
            }
            check(failures.isEmpty()) { "kits that didn't attach: $failures" }
        }
}
