package org.rsmod.content.skills.magic.utility

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.combat.manager.SpellCastHooks
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * More Lunar spells (unbound-ifbuttons backlog):
 * - Hunter Kit: a Hunter kit (`dream_hunter_box`); opening it gives the nine tools in the Wiki's
 *   Contents table.
 * - Dream: sleep and heal 1 Hitpoint every 20 seconds (Wiki: 3x the base rate, on its own timer)
 *   until full; any other action wakes the player (it runs as a normal, cancellable script).
 * - Spellbook Swap: pick Standard / Ancient / Arceuus; the book stays for one spell or two minutes
 *   (Wiki), then back to Lunar. Varbit `spellbook_swap_book` marks a swap (saved), so a logout
 *   mid-swap returns to Lunar on login. No spellbook-access gating (no altars/quests checked).
 */
class LunarExtraSpellsScript
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
    private val protectedAccess: ProtectedAccessLauncher,
) : PluginScript() {
    override fun ScriptContext.startup() {
        bind(LunarExtraComponents.hunter_kit) { hunterKit() }
        bind(LunarExtraComponents.dream) { dream() }
        bind(LunarExtraComponents.spellbook_swap) { spellbookSwap() }
        onPlayerTimer(LunarExtraTimers.swap) { endSwap(player) }
        onPlayerLogin { endSwap(player) }
        SpellCastHooks.register { player, _, book ->
            if (book != Spellbook.Lunars) endSwap(player)
        }
        if (!onOpHeldLabel(objTypes, LunarExtraObjs.hunter_box, "Open") { openKit() }) {
            logger.warn { "Hunter kit has no free Open op; the kit can't be opened." }
        }
    }

    private fun ScriptContext.bind(button: ComponentType, cast: suspend ProtectedAccess.() -> Unit) {
        onIfOverlayButton(button) { protectedAccess.launch(player) { cast() } }
    }

    private fun ProtectedAccess.cast(spellObj: ObjType): Boolean {
        val spell = spells.getObjSpell(spellObj) ?: return false
        if (runes.attemptCast(player, spell) is CastResult.Failure) return false
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        return true
    }

    private fun ProtectedAccess.hunterKit() {
        if (inv.isFull()) {
            mes("You don't have enough inventory space to cast this spell.") // Authored.
            return
        }
        if (!cast(LunarExtraObjs.spell_hunter_kit)) return
        anim(LunarExtraSeqs.hunter_kit)
        invAdd(inv, LunarExtraObjs.hunter_box)
    }

    private fun ProtectedAccess.openKit() {
        // The kit's own slot frees up, so it needs one fewer free slot than it holds.
        if (inv.freeSpace() < LunarExtraObjs.kit_contents.size - 1) {
            mes("You need more inventory space to open the kit.") // Authored (not Wiki).
            return
        }
        invDel(inv, LunarExtraObjs.hunter_box)
        for (tool in LunarExtraObjs.kit_contents) invAdd(inv, tool)
    }

    private suspend fun ProtectedAccess.dream() {
        if (stat(stats.hitpoints) >= statBase(stats.hitpoints)) {
            mes("You have no need to cast this spell since your hitpoints are already full.")
            return
        }
        if (!cast(LunarExtraObjs.spell_dream)) return
        anim(LunarExtraSeqs.dream)
        while (stat(stats.hitpoints) < statBase(stats.hitpoints)) {
            delay(DREAM_HEAL_TICKS)
            statHeal(stats.hitpoints, 1, 0)
        }
        mes("You wake up feeling refreshed.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.spellbookSwap() {
        val chosen: Spellbook =
            choice4<Spellbook?>(
                "Standard",
                Spellbook.Standard,
                "Ancient",
                Spellbook.Ancients,
                "Arceuus",
                Spellbook.Arceuus,
                "Cancel",
                null,
                title = "Select a spellbook to swap to", // Authored title (not Wiki).
            ) ?: return
        if (!cast(LunarExtraObjs.spell_spellbook_swap)) return
        anim(LunarExtraSeqs.spellbook_swap)
        VarPlayerIntMapSetter.set(player, LunarExtraVarBits.swap_book, chosen.varValue + 1)
        VarPlayerIntMapSetter.set(player, varbits.spellbook, chosen.varValue)
        timer(LunarExtraTimers.swap, SWAP_TICKS)
    }

    /** Back to the Lunar book if a swap is active (one spell cast, the timer, or a login). */
    private fun endSwap(player: Player) {
        if (player.vars[LunarExtraVarBits.swap_book] == 0) return
        VarPlayerIntMapSetter.set(player, LunarExtraVarBits.swap_book, 0)
        VarPlayerIntMapSetter.set(player, varbits.spellbook, Spellbook.Lunars.varValue)
        player.clearTimer(LunarExtraTimers.swap)
    }

    private companion object {
        val logger = InlineLogger()
        /** Wiki: two minutes (200 ticks). */
        const val SWAP_TICKS = 200
        /** Wiki: 1 Hitpoint every 20 seconds (33 ticks of 0.6s). */
        const val DREAM_HEAL_TICKS = 33
    }
}

internal object LunarExtraComponents : ComponentReferences() {
    val hunter_kit = find("magic_spellbook:hunter_kit")
    val dream = find("magic_spellbook:dream")
    val spellbook_swap = find("magic_spellbook:spellbook_swap")
}

internal object LunarExtraTimers : TimerReferences() {
    /** Custom timer (65306, ui range): the Spellbook Swap time limit. */
    val swap = find("spellbook_swap_tick")
}

internal object LunarExtraVarBits : VarBitReferences() {
    /** Cache varbit (4823); here 0 = no swap, else swapped book + 1. */
    val swap_book = find("spellbook_swap_book")
}

internal object LunarExtraSeqs : SeqReferences() {
    val hunter_kit = find("dream_player_hunter_box_spell")
    val dream = find("dream_player_dream_spell_ready")
    val spellbook_swap = find("dream_player_spellbook_swap")
}

internal object LunarExtraObjs : ObjReferences() {
    val spell_hunter_kit = find("71_hunter_kit")
    val spell_dream = find("79_dream")
    val spell_spellbook_swap = find("96_spellbook_swap")
    val hunter_box = find("dream_hunter_box")
    /** Wiki Hunter kit Contents: noose wand, insect net, bird snare, rabbit snare, teasing
     * stick, unlit torch, impling jar, box trap, net trap. */
    val kit_contents =
        listOf(
            find("noose_wand"),
            find("hunting_butterfly_net"),
            find("hunting_ojibway_bird_snare"),
            find("hunting_snare"),
            find("hunting_teasing_stick"),
            find("torch_unlit"),
            find("ii_impling_jar"),
            find("hunting_box_trap"),
            find("net_trap"),
        )
}
