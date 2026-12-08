package org.rsmod.content.skills.magic.utility

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.type.interf.IfButtonOp

/** Ryan's find (2026-12-07): the magic tab stone's "Next book" / "Previous book" switch books. */
class SpellbookStoneTest {
    @Test
    fun GameTestState.`magic stone next and previous book switch the spellbook`() =
        runGameTest(SpellbookBrowseScript::class, SpellbookStoneScript::class) {
            val stone =
                cacheTypes.components.values.first {
                    it.internalName == "toplevel_osrs_stretch:stone6"
                }
            eventBus.publish(IfOverlayButton(player, stone, -1, null, IfButtonOp.Op2))
            check(player.vars[varbits.spellbook] == 1) {
                "Next book: ${player.vars[varbits.spellbook]}"
            }
            eventBus.publish(IfOverlayButton(player, stone, -1, null, IfButtonOp.Op3))
            check(player.vars[varbits.spellbook] == 0) {
                "Previous book: ${player.vars[varbits.spellbook]}"
            }
        }
}
