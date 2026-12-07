package org.rsmod.content.interfaces.combat.tab

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.righthand
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.TypeListMap

/**
 * Ryan's find (2026-12-06): "Choose spell" with a Kodai wand on the standard book listed only
 * the six Arceuus spells. The picker layout varp (cs2 autocast_spellpos switches on it as an obj)
 * must follow the spellbook: null (-1) standard, staff_of_zaros ancient, sos_skull_sceptre Arceuus.
 */
class AutocastPickerLayoutTest {
    @Test
    fun GameTestState.`the kodai wand's picker layout follows the spellbook`() =
        runGameTest(AutocastPickerScript::class) {
            assertLayout(cacheTypes, book = 0, expected = -1)
            assertLayout(cacheTypes, book = 1, expected = STAFF_OF_ZAROS)
            assertLayout(cacheTypes, book = 3, expected = SOS_SKULL_SCEPTRE)
        }

    private fun GameTestScope.assertLayout(types: TypeListMap, book: Int, expected: Int) {
        player.righthand = InvObj(firstObjType { it.internalName == "kodai_wand" })
        VarPlayerIntMapSetter.set(player, varbits.spellbook, book)
        player.ifOpenOverlay(interfaces.combat_interface, components.toplevel_target_side0, eventBus)
        advance(ticks = 1)
        val button = types.components.values.first { it.internalName == "combat_interface:autocast_normal" }
        player.ifButton(button)
        advance(ticks = 1)
        val varp = types.varps.values.first { it.internalName == "spitfire_coord" }
        val layout = player.vars[varp]
        check(layout == expected) { "spellbook $book: picker layout $layout, expected $expected" }
    }

    private companion object {
        const val STAFF_OF_ZAROS = 4675
        const val SOS_SKULL_SCEPTRE = 9013
    }
}
