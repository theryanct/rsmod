package org.rsmod.content.skills.magic.utility

import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.refs.modlevels
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onCommand
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * `::book next` / `::book prev` (or `::book <standard|ancient|lunar|arceuus>`): switch spellbook
 * without an altar, behind [Feature.SpellbookBrowse] (default on). Ryan's idea 2026-12-06; the
 * manager chose this command as the interim until real Prev/Next buttons are added to the magic tab
 * (that needs a cache edit, backlogged). Every book counts as unlocked: Desert Treasure and Lunar
 * Diplomacy aren't in the game, and the house altars aren't quest-gated either. Lunars are locked
 * until Lunar Diplomacy (Ryan 12-08).
 */
class SpellbookBrowseScript : PluginScript() {
    override fun ScriptContext.startup() {
        onCommand("book") {
            modLevel = modlevels.admin
            desc = "Switch spellbook: ::book next | prev | standard | ancient | lunar | arceuus"
            cheat { browse(player, args.getOrNull(0)) }
        }
    }

    fun browse(player: Player, arg: String?) {
        if (!player.isFeatureOn(Feature.SpellbookBrowse)) {
            player.mes("Spellbook browsing is off (::toggle ${Feature.SpellbookBrowse.key}).")
            return
        }
        val current = Spellbook[player.vars[varbits.spellbook]] ?: Spellbook.Standard
        val lunarsOpen = player.vars[BrowseQuestVarBits.lunar] >= LUNAR_DIPLOMACY_COMPLETE
        val target = target(current, arg?.lowercase(), lunarsOpen)
        if (target == Spellbook.Lunars && !lunarsOpen) {
            // Ryan 12-08: Lunars are locked until Lunar Diplomacy.
            player.mes("You need to complete Lunar Diplomacy to use the Lunar spellbook.")
            return
        }
        if (target == null) {
            player.mes("Use as ::book next, prev, standard, ancient, lunar or arceuus.")
            return
        }
        if (target == current) return
        VarPlayerIntMapSetter.set(player, varbits.spellbook, target.varValue)
        player.mes("Spellbook: ${NAMES.getValue(target)}.")
    }

    private fun target(current: Spellbook, arg: String?, lunarsOpen: Boolean): Spellbook? {
        // next / prev skip Lunars until Lunar Diplomacy is complete.
        val order =
            Spellbook.entries.filter { lunarsOpen || it != Spellbook.Lunars || it == current }
        return when (arg) {
            null,
            "next" -> order[(order.indexOf(current) + 1) % order.size]
            "prev",
            "previous" -> order[(order.indexOf(current) + order.size - 1) % order.size]
            else -> NAMES.entries.firstOrNull { it.value.lowercase().startsWith(arg) }?.key
        }
    }

    private companion object {
        val NAMES =
            mapOf(
                Spellbook.Standard to "Standard",
                Spellbook.Ancients to "Ancient",
                Spellbook.Lunars to "Lunar",
                Spellbook.Arceuus to "Arceuus",
            )
    }
}

/** Lunar Diplomacy's progress varbit (cache end state 190): Lunars open once it is complete. */
public object BrowseQuestVarBits : VarBitReferences() {
    val lunar = find("lunar_quest_main")
}

private const val LUNAR_DIPLOMACY_COMPLETE = 190
