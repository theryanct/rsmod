package org.rsmod.content.skills.magic.utility

import jakarta.inject.Inject
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.config.Constants
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.ClientScripts
import org.rsmod.api.player.poison.curePoison
import org.rsmod.api.player.poison.isPoisoned
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onIfOverlayButtonT
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.skills.magic.utility.DreamMentorSpellGate.dreamMentorLocked
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.stat.StatType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * More utility spells (unbound-ifbuttons audit): Lunar Plank Make (cast on logs) and Cure Group
 * (cures the caster; no group yet), Arceuus Degrime (cleans grimy herbs), Demonic Offering (3
 * demonic ashes) and Sinister Offering (3 bones), both at 300% of the scatter / bury xp. Levels,
 * runes and cast xp from the cache spell objs.
 *
 * Simplified: Plank Make's coin costs and Degrime's Herblore xp follow the Wiki; the offering xp
 * table covers the common bones/ashes only (others aren't accepted).
 */
class ExtraUtilitySpells
@Inject
constructor(
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
    private val protectedAccess: ProtectedAccessLauncher,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onIfOverlayButtonT(ExtraComponents.plank_make, components.inv_items) {
            val slot = targetSlot
            protectedAccess.launch(player) { plankMake(slot) }
        }
        onIfOverlayButton(ExtraComponents.cure_group) { protectedAccess.launch(player) { cureGroup() } }
        onIfOverlayButton(ExtraComponents.degrime) { protectedAccess.launch(player) { degrime() } }
        onIfOverlayButton(ExtraComponents.demonic_offering) {
            protectedAccess.launch(player) { offering(objs.spell_demonic_offering, ExtraObjs.ashes) }
        }
        onIfOverlayButton(ExtraComponents.sinister_offering) {
            protectedAccess.launch(player) { offering(objs.spell_sinister_offering, ExtraObjs.bones) }
        }
    }

    private fun ProtectedAccess.cast(spellObj: ObjType): Boolean {
        val spell = spells.getObjSpell(spellObj) ?: return false
        if (runes.attemptCast(player, spell) is CastResult.Failure) return false
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        return true
    }

    private fun ProtectedAccess.skillXp(stat: StatType, xp: Double) {
        statAdvance(stat, xp * xpMods.get(player, stat))
    }

    private suspend fun ProtectedAccess.plankMake(slot: Int) {
        if (dreamMentorLocked()) return
        val log = inv[slot] ?: return
        val plank = ExtraObjs.planks.firstOrNull { it.first.id == log.id }
        if (plank == null) {
            mes("You can only cast Plank Make on logs, oak, teak, mahogany, camphor, ironwood or rosewood logs.") // Authored (not Wiki).
            return
        }
        val (product, cost) = plank.second
        if (invTotal(inv, ExtraObjs.coins) < cost) {
            mes("You need $cost coins to make that plank.")
            return
        }
        if (!cast(objs.spell_plank_make)) return
        // OSRS: back to the spellbook once the item spell is cast (see MagicUtilityScript).
        ClientScripts.toplevelSidebuttonSwitch(player, Constants.toplevel_magic)
        invDel(inv, ExtraObjs.coins, cost)
        anim(LunarSeqs.cast)
        inv[slot] = InvObj(product)
        // Varrock Elite: "Use Lunar magic to make 20 mahogany planks at the Lumberyard." (Quest
        // Helper VarrockElite's lumb zone, 3300-3313 x 3493-3501: past the fence).
        val c = player.coords
        if (plank.first.internalName == "mahogany_logs" && c.level == 0 && c.x in 3300..3313 && c.z in 3493..3501) {
            diaries.progress(player, DiaryTask.VarrockPlankMake, need = VARROCK_ELITE_PLANKS)
        }
    }

    private suspend fun ProtectedAccess.cureGroup() {
        if (!player.isPoisoned) {
            mes("You are not poisoned.")
            return
        }
        if (!cast(objs.spell_cure_group)) return
        anim(LunarSeqs.cast)
        player.curePoison()
        mes("You are no longer poisoned.")
    }

    private suspend fun ProtectedAccess.degrime() {
        val slots = inv.indices.filter { slot -> ExtraObjs.herbs.any { it.first.id == inv[slot]?.id } }
        if (slots.isEmpty()) {
            mes("You have no grimy herbs to clean.")
            return
        }
        if (!cast(objs.spell_degrime)) return
        var xp = 0.0
        for (slot in slots) {
            val (clean, herbXp) = ExtraObjs.herbs.first { it.first.id == inv[slot]?.id }.second
            inv[slot] = InvObj(clean)
            xp += herbXp
        }
        skillXp(stats.herblore, xp)
    }

    private suspend fun ProtectedAccess.offering(spellObj: ObjType, table: List<Pair<ObjType, Double>>) {
        val slots =
            inv.indices.filter { slot -> table.any { it.first.id == inv[slot]?.id } }.take(OFFERING_COUNT)
        if (slots.size < OFFERING_COUNT) {
            mes("You need $OFFERING_COUNT suitable items in your inventory for this offering.")
            return
        }
        if (!cast(spellObj)) return
        var xp = 0.0
        for (slot in slots) {
            xp += table.first { it.first.id == inv[slot]?.id }.second * OFFERING_MULTIPLIER
            inv[slot] = null
        }
        skillXp(stats.prayer, xp)
    }

    private companion object {
        const val VARROCK_ELITE_PLANKS = 20
        const val OFFERING_COUNT = 3
        const val OFFERING_MULTIPLIER = 3.0
    }
}

internal object ExtraComponents : ComponentReferences() {
    val plank_make = find("magic_spellbook:plank_make")
    val cure_group = find("magic_spellbook:cure_group")
    val degrime = find("magic_spellbook:degrime")
    val demonic_offering = find("magic_spellbook:demonic_offering")
    val sinister_offering = find("magic_spellbook:sinister_offering")
}

internal object ExtraObjs : ObjReferences() {
    val coins = find("coins")

    /**
     * Log -> (plank, coin cost) per the Wiki. Lists, not maps: a type's equals/hashCode use its
     * id, which is unresolved while this object initialises, so map keys collapsed into one entry
     * (only plain logs worked, and made mahogany planks; Varrock Elite CI 48017415928).
     */
    val planks =
        listOf(
            find("logs") to (find("woodplank") to 70),
            find("oak_logs") to (find("plank_oak") to 175),
            find("teak_logs") to (find("plank_teak") to 350),
            find("mahogany_logs") to (find("plank_mahogany") to 1050),
            // The sailing woods (Wiki Plank Make table, rsmod-backlog#447).
            find("camphor_logs") to (find("plank_camphor") to 1750),
            find("ironwood_logs") to (find("plank_ironwood") to 3500),
            find("rosewood_logs") to (find("plank_rosewood") to 5250),
        )

    /** Grimy -> (clean, Herblore xp) (HerbloreData values). */
    val herbs =
        listOf(
            find("unidentified_guam") to (find("guam_leaf") to 2.5),
            find("unidentified_marentill") to (find("marentill") to 3.8),
            find("unidentified_tarromin") to (find("tarromin") to 5.0),
            find("unidentified_harralander") to (find("harralander") to 6.3),
            find("unidentified_ranarr") to (find("ranarr_weed") to 7.5),
            find("unidentified_toadflax") to (find("toadflax") to 8.0),
            find("unidentified_irit") to (find("irit_leaf") to 8.8),
            find("unidentified_avantoe") to (find("avantoe") to 10.0),
            find("unidentified_kwuarm") to (find("kwuarm") to 11.3),
            find("unidentified_snapdragon") to (find("snapdragon") to 11.8),
            find("unidentified_cadantine") to (find("cadantine") to 12.5),
            find("unidentified_lantadyme") to (find("lantadyme") to 13.1),
            find("unidentified_dwarf_weed") to (find("dwarf_weed") to 13.8),
            find("unidentified_torstol") to (find("torstol") to 15.0),
        )

    /** Demonic ashes -> scatter xp (Wiki). */
    val ashes =
        listOf(
            find("fiendish_ashes") to 10.0,
            find("vile_ashes") to 25.0,
            find("malicious_ashes") to 65.0,
            find("abyssal_ashes") to 85.0,
            find("infernal_ashes") to 110.0,
        )

    /** Bones -> bury xp (Wiki). */
    val bones =
        listOf(
            find("bones") to 4.5,
            find("big_bones") to 15.0,
            find("babydragon_bones") to 30.0,
            find("dragon_bones") to 72.0,
            find("lava_dragon_bones") to 85.0,
            find("dragon_bones_superior") to 150.0,
        )
}
