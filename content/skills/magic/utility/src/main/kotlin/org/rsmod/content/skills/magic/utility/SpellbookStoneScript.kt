package org.rsmod.content.skills.magic.utility

import jakarta.inject.Inject
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.type.editors.comp.ComponentEditor
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ryan's find (2026-12-07): Prev/Next spellbook buttons. The cache packer can't add buttons, so the
 * magic side-tab stone gets right-click "Next book" / "Previous book" (manager's pick); they run
 * the same switch as `::book next|prev` (and honour its feature toggle).
 */
class SpellbookStoneScript @Inject constructor(private val browse: SpellbookBrowseScript) :
    PluginScript() {
    override fun ScriptContext.startup() {
        // No if_setevents needed: SpellbookStoneEdits sets the ops' transmit flags in the cache.
        for (stone in SpellbookStoneComponents.magic_stones) {
            onIfOverlayButton(stone) {
                when (op) {
                    IfButtonOp.Op2 -> browse.browse(player, "next")
                    IfButtonOp.Op3 -> browse.browse(player, "prev")
                    else -> Unit
                }
            }
        }
    }
}

/** The magic side-panel tab button ("stone6") in every gameframe: fixed, resizable x2, mobile. */
internal object SpellbookStoneComponents : ComponentReferences() {
    val magic_stones =
        listOf(
            find("toplevel:stone6"),
            find("toplevel_osrs_stretch:stone6"),
            find("toplevel_pre_eoc:stone6"),
            find("toplevel_osm:stone6"),
        )
}

/** All magic-stone ops live in this one edit: a second editor on the same component overwrites. */
internal object SpellbookStoneEdits : ComponentEditor() {
    init {
        for (stone in SpellbookStoneComponents.magic_stones) {
            editOps(stone, 2 to "Next book", 3 to "Previous book")
        }
    }
}
