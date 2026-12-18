package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.magic.MagicSpell
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Study lecterns (Construction P2a, OSRS Wiki "Lectern space" / "Magic tablet"): "Study" lists the
 * magic tablets that lectern makes (oak .. marble, the Wiki's lists); making one takes a soft clay
 * and the spell's runes (staves count, as for casting), needs the spell's Magic level and gives the
 * spell's Magic xp, 4 ticks a tablet, as many as asked for and affordable. "Create-last" repeats the
 * last tablet. Spells are found by their cache name (spell_name), the tablets by their obj.
 */
class PohLectern
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
) : PluginScript() {
    /** Spell obj by its cache name, lower case. */
    private val spellObjs: Map<String, ObjType> by lazy {
        objTypes.values
            .mapNotNull { type -> type.paramOrNull(params.spell_name)?.let { it.lowercase() to type } }
            .filter { (_, type) -> spells.getObjSpell(type) != null }
            .toMap()
    }

    /** The last tablet each player made, by player uid. */
    private val last = HashMap<Int, LecternTablet>()

    override fun ScriptContext.startup() {
        for ((index, lectern) in PohLecternLocs.lecterns.withIndex()) {
            val tablets = PohLecternData.TIERS[index]
            if (!isLocOpBound(lectern, 1)) onOpLoc1(lectern) { study(tablets) }
            if (!isLocOpBound(lectern, 2)) onOpLoc2(lectern) { last[player.uid.packed]?.takeIf { it in tablets }?.let { make(it, 1) } ?: study(tablets) }
        }
    }

    private suspend fun ProtectedAccess.study(tablets: List<LecternTablet>) {
        val picked = menu("Which tablet?", hotkeys = true, choices = tablets.map { it.label } + "Cancel")
        val tablet = tablets.getOrNull(picked) ?: return
        val count = countDialog("How many tablets?")
        if (count <= 0) return
        last[player.uid.packed] = tablet
        make(tablet, count)
    }

    private suspend fun ProtectedAccess.make(tablet: LecternTablet, count: Int) {
        val spellObj = spellObjs[tablet.spell.lowercase()]
        val spell: MagicSpell? = spellObj?.let { spells.getObjSpell(it) }
        if (spell == null) {
            mes("You can't make that tablet yet.") // Authored.
            return
        }
        if (player.magicLvl < spell.levelReq) {
            mes("You need a Magic level of ${spell.levelReq} to make that tablet.")
            return
        }
        val obj = PohLecternObjs.byName.getValue(tablet.obj)
        repeat(count) {
            if (invTotal(inv, PohLecternObjs.softclay) <= 0) {
                mes("You need soft clay to make a tablet.") // Authored.
                return
            }
            if (!runes.canCastSpell(player, spell)) return
            anim(PohLecternSeqs.make)
            // weakDelay: a walk click stops the batch (rsmod-backlog#887). Wiki "Magic tablet": 4
            // ticks a tablet. Authored (Wiki silent on when materials go): clay and runes are taken
            // after the wait, so walking away mid-tablet loses nothing.
            weakDelay(MAKE_TICKS)
            if (invTotal(inv, PohLecternObjs.softclay) <= 0) return
            if (runes.attemptCast(player, spell) is MagicRuneManager.CastResult.Failure) return
            invDel(inv, PohLecternObjs.softclay, count = 1)
            invAdd(inv, obj)
            statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        }
    }

    private companion object {
        const val MAKE_TICKS = 4
    }
}

/** A lectern tablet: its menu label, tablet obj and the spell (cache name) it holds. */
class LecternTablet(val label: String, val obj: String, val spell: String)

internal object PohLecternData {
    val SAPPHIRE = LecternTablet("Enchant sapphire or opal", "poh_tablet_enchantsapphire", "Lvl-1 Enchant")
    val EMERALD = LecternTablet("Enchant emerald or jade", "poh_tablet_enchantemerald", "Lvl-2 Enchant")
    val RUBY = LecternTablet("Enchant ruby or topaz", "poh_tablet_enchantruby", "Lvl-3 Enchant")
    val DIAMOND = LecternTablet("Enchant diamond", "poh_tablet_enchantdiamond", "Lvl-4 Enchant")
    val DRAGONSTONE = LecternTablet("Enchant dragonstone", "poh_tablet_enchantdragonstone", "Lvl-5 Enchant")
    val ONYX = LecternTablet("Enchant onyx", "poh_tablet_enchantonyx", "Lvl-6 Enchant")
    val VARROCK = LecternTablet("Varrock teleport", "poh_tablet_varrockteleport", "Varrock Teleport")
    val LUMBRIDGE = LecternTablet("Lumbridge teleport", "poh_tablet_lumbridgeteleport", "Lumbridge Teleport")
    val FALADOR = LecternTablet("Falador teleport", "poh_tablet_faladorteleport", "Falador Teleport")
    val CAMELOT = LecternTablet("Camelot teleport", "poh_tablet_camelotteleport", "Camelot Teleport")
    val ARDOUGNE = LecternTablet("Ardougne teleport", "poh_tablet_ardougneteleport", "Ardougne Teleport")
    val WATCHTOWER = LecternTablet("Watchtower teleport", "poh_tablet_watchtowerteleport", "Watchtower Teleport")
    val HOUSE = LecternTablet("Teleport to house", "poh_tablet_teleporttohouse", "Teleport to House")
    val KOUREND = LecternTablet("Kourend Castle teleport", "poh_tablet_kourendteleport", "Kourend Castle Teleport")
    val FORTIS = LecternTablet("Civitas illa Fortis teleport", "poh_tablet_fortisteleport", "Civitas illa Fortis Teleport")
    val BANANAS = LecternTablet("Bones to bananas", "poh_tablet_bonestobananas", "Bones to Bananas")
    val PEACHES = LecternTablet("Bones to peaches", "poh_tablet_bonestopeaches", "Bones to Peaches")

    /** Wiki "Lectern space": oak, eagle, demon, teak eagle, teak demon, mahogany eagle, mahogany demon, marble. */
    val TIERS =
        listOf(
            listOf(SAPPHIRE, VARROCK),
            listOf(SAPPHIRE, VARROCK, FALADOR, LUMBRIDGE),
            listOf(SAPPHIRE, EMERALD, VARROCK, BANANAS),
            listOf(SAPPHIRE, VARROCK, FALADOR, LUMBRIDGE, CAMELOT, ARDOUGNE, KOUREND),
            listOf(SAPPHIRE, EMERALD, RUBY, DIAMOND, VARROCK, BANANAS),
            listOf(SAPPHIRE, VARROCK, FALADOR, LUMBRIDGE, CAMELOT, ARDOUGNE, WATCHTOWER, HOUSE, KOUREND, FORTIS),
            listOf(SAPPHIRE, EMERALD, RUBY, DIAMOND, DRAGONSTONE, ONYX, VARROCK, BANANAS, PEACHES),
            listOf(
                SAPPHIRE, EMERALD, RUBY, DIAMOND, DRAGONSTONE, ONYX, VARROCK, LUMBRIDGE, FALADOR, CAMELOT, ARDOUGNE,
                WATCHTOWER, HOUSE, KOUREND, FORTIS, BANANAS, PEACHES,
            ),
        )

    val ALL = TIERS.flatten().distinct()
}

internal object PohLecternObjs : ObjReferences() {
    val softclay = find("softclay")
    val byName: Map<String, ObjType> = PohLecternData.ALL.map { it.obj }.distinct().associateWith { find(it) }
}

object PohLecternLocs : LocReferences() {
    /** Oak .. marble (tiers 1-8). */
    val lecterns = (1..8).map { find("poh_lectern_$it") }
}

internal object PohLecternSeqs : SeqReferences() {
    val make = find("poh_create_magic_tablet")
}
