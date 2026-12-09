package org.rsmod.content.skills.magic.utility

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState

/**
 * `::book next/prev` cycles standard -> ancient -> lunar -> arceuus and back (Lunars only after
 * Lunar Diplomacy); off = no change.
 */
class SpellbookBrowseTest {
    @Test
    fun GameTestState.`book next and prev cycle the four spellbooks`() =
        runGameTest(SpellbookBrowseScript::class) {
            val script = SpellbookBrowseScript()
            // Before Lunar Diplomacy (Ryan 12-08): next skips Lunars, and asking for it is refused.
            val locked = mutableListOf<Int>()
            repeat(3) {
                script.browse(player, "next")
                locked += player.vars[varbits.spellbook]
            }
            check(locked == listOf(1, 3, 0)) { "next order before Lunar Diplomacy: $locked" }
            script.browse(player, "lunar")
            check(player.vars[varbits.spellbook] == 0) { "Lunars opened before Lunar Diplomacy" }
            VarPlayerIntMapSetter.set(player, BrowseQuestVarBits.lunar, 190)
            val seen = mutableListOf<Int>()
            repeat(4) {
                script.browse(player, "next")
                seen += player.vars[varbits.spellbook]
            }
            check(seen == listOf(1, 2, 3, 0)) { "next order: $seen" }
            script.browse(player, "prev")
            check(player.vars[varbits.spellbook] == 3) {
                "prev from standard: ${player.vars[varbits.spellbook]}"
            }
            script.browse(player, "lunar")
            check(player.vars[varbits.spellbook] == 2) { "by name" }
            player.setFeature(Feature.SpellbookBrowse, false)
            script.browse(player, "next")
            check(player.vars[varbits.spellbook] == 2) { "switched with the feature off" }
        }
}
