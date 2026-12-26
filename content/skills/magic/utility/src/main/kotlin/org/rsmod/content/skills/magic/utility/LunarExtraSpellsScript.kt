package org.rsmod.content.skills.magic.utility

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.combat.manager.SpellCastHooks
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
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
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.skills.magic.utility.DreamMentorSpellGate.dreamMentorLocked
import org.rsmod.game.MapClock
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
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
 * - Vengeance: the next npc hit of 1+ damage rebounds 75% of it (rounded down) to that npc and the
 *   player says "Taste vengeance!" (Wiki); recast every 30 seconds. PvP isn't handled. The active
 *   flag is cache varbit `vengeance_rebound`; the cooldown is kept in memory.
 */
class LunarExtraSpellsScript
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
    private val protectedAccess: ProtectedAccessLauncher,
    private val npcList: NpcList,
    private val npcHitModifier: NpcHitModifier,
    private val clock: MapClock,
) : PluginScript() {
    /** Player uid -> the map cycle Vengeance can be cast again. */
    private val vengeanceReady = HashMap<Int, Int>()

    override fun ScriptContext.startup() {
        bind(LunarExtraComponents.hunter_kit) { hunterKit() }
        bind(LunarExtraComponents.dream) { dream() }
        bind(LunarExtraComponents.spellbook_swap) { spellbookSwap() }
        onPlayerTimer(LunarExtraTimers.swap) { endSwap(player) }
        onPlayerLogin { endSwap(player) }
        bind(LunarExtraComponents.vengeance) { vengeance() }
        PlayerHitModifiers.register { target -> rebound(this, target) }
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
        if (dreamMentorLocked()) return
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
        if (dreamMentorLocked()) return
        if (stat(stats.hitpoints) >= statBase(stats.hitpoints)) {
            mes("You have no need to cast this spell since your hitpoints are already full.")
            return
        }
        if (!cast(LunarExtraObjs.spell_dream)) return
        anim(LunarExtraSeqs.dream)
        while (stat(stats.hitpoints) < statBase(stats.hitpoints)) {
            weakDelay(DREAM_HEAL_TICKS)
            statHeal(stats.hitpoints, 1, 0)
        }
        mes("You wake up feeling refreshed.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.spellbookSwap() {
        if (dreamMentorLocked()) return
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

    private fun ProtectedAccess.vengeance() {
        if (player.vars[LunarExtraVarBits.vengeance] == 1) {
            mes("You already have vengeance cast.")
            return
        }
        val ready = vengeanceReady[player.uid.packed] ?: 0
        if (clock.cycle < ready) {
            mes("You can only cast vengeance spells every 30 seconds.")
            return
        }
        if (!cast(LunarExtraObjs.spell_vengeance)) return
        anim(LunarExtraSeqs.vengeance)
        spotanim(LunarExtraSpots.vengeance, height = VENGEANCE_SPOT_HEIGHT)
        VarPlayerIntMapSetter.set(player, LunarExtraVarBits.vengeance, 1)
        vengeanceReady[player.uid.packed] = clock.cycle + VENGEANCE_COOLDOWN
    }

    private fun rebound(hit: HitBuilder, target: Player) {
        if (!hit.isFromNpc || hit.damage < 1) return
        if (target.vars[LunarExtraVarBits.vengeance] != 1) return
        val slot = hit.sourceSlot ?: return
        val npc = npcList[slot] ?: return
        if (npc.uid.packed != hit.sourceUid) return
        VarPlayerIntMapSetter.set(target, LunarExtraVarBits.vengeance, 0)
        target.say("Taste vengeance!")
        val damage = hit.damage * VENGEANCE_PERCENT / 100
        // The spell rides as the hit's secondary obj (as a thrall's spell does): a boss immune to reflected damage
        // knows it by that.
        if (damage > 0) npc.queueHit(target, 1, HitType.Typeless, damage, npcHitModifier, sourceSecondary = LunarExtraObjs.spell_vengeance)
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
        /** Wiki: 30 seconds; 75% of the damage taken. */
        const val VENGEANCE_COOLDOWN = 50
        const val VENGEANCE_PERCENT = 75
        const val VENGEANCE_SPOT_HEIGHT = 96
        /** Wiki: 1 Hitpoint every 20 seconds (33 ticks of 0.6s). */
        const val DREAM_HEAL_TICKS = 33
    }
}

internal object LunarExtraComponents : ComponentReferences() {
    val hunter_kit = find("magic_spellbook:hunter_kit")
    val dream = find("magic_spellbook:dream")
    val spellbook_swap = find("magic_spellbook:spellbook_swap")
    val vengeance = find("magic_spellbook:vengeance")
}

internal object LunarExtraSpots : SpotanimReferences() {
    val vengeance = find("quest_lunar_spellbook_vengeance_spot_anim")
}

internal object LunarExtraTimers : TimerReferences() {
    /** Custom timer (65306, ui range): the Spellbook Swap time limit. */
    val swap = find("spellbook_swap_tick")
}

internal object LunarExtraVarBits : VarBitReferences() {
    /** Cache varbit (4823); here 0 = no swap, else swapped book + 1. */
    val swap_book = find("spellbook_swap_book")
    /** Cache varbit (2450): 1 while Vengeance is waiting for a hit. */
    val vengeance = find("vengeance_rebound")
}

internal object LunarExtraSeqs : SeqReferences() {
    val hunter_kit = find("dream_player_hunter_box_spell")
    val dream = find("dream_player_dream_spell_ready")
    val spellbook_swap = find("dream_player_spellbook_swap")
    val vengeance = find("vengeance_spell_anim_nostalling")
}

internal object LunarExtraObjs : ObjReferences() {
    val spell_hunter_kit = find("71_hunter_kit")
    val spell_dream = find("79_dream")
    val spell_spellbook_swap = find("96_spellbook_swap")
    val spell_vengeance = find("94_vengeance")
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
