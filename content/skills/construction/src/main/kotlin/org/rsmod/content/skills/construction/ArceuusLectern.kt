package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.magic.MagicSpell
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Arceuus lectern in the Ouditor's house (OSRS Wiki "Lectern (Arceuus)"): on the Arceuus
 * spellbook, "Study" makes the Arceuus teleport tablets from a dark essence block and the spell's
 * runes (staves count, as for casting), needing the spell's Magic level and giving its Magic xp, as
 * many as asked for and affordable; "Create-last" repeats the last tablet. Wiki "Ape atoll teleport
 * (tablet)": making one is a Kourend & Kebos Elite task. Spells are matched by their spellbook
 * button (the Arceuus Ape Atoll Teleport shares its name with the standard one).
 */
class ArceuusLectern
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /** Spell by its spellbook button. */
    private val byButton: Map<Int, MagicSpell> by lazy {
        objTypes.values.mapNotNull { spells.getObjSpell(it) }.associateBy { it.component.packed }
    }

    /** The last tablet each player made, by player uid. */
    private val last = HashMap<Int, ArceuusTablet>()

    override fun ScriptContext.startup() {
        onOpLoc1(ArceuusLecternLocs.lectern) { study() }
        onOpLoc2(ArceuusLecternLocs.lectern) { last[player.uid.packed]?.let { make(it, 1) } ?: study() }
    }

    private suspend fun ProtectedAccess.study() {
        if (player.vars[varbits.spellbook] != Spellbook.Arceuus.varValue) {
            mes("You need to be on the Arceuus spellbook to use this lectern.") // Authored (not Wiki).
            return
        }
        val tablets = ArceuusTablets.ALL
        val picked = menu("Which tablet?", hotkeys = true, choices = tablets.map { it.label } + "Cancel")
        val tablet = tablets.getOrNull(picked) ?: return
        val count = countDialog("How many tablets?")
        if (count <= 0) return
        last[player.uid.packed] = tablet
        make(tablet, count)
    }

    private suspend fun ProtectedAccess.make(tablet: ArceuusTablet, count: Int) {
        if (player.vars[varbits.spellbook] != Spellbook.Arceuus.varValue) {
            mes("You need to be on the Arceuus spellbook to use this lectern.") // Authored (not Wiki).
            return
        }
        val spell = byButton[tablet.button.packed]
        if (spell == null) {
            mes("You can't make that tablet yet.") // Authored (not Wiki).
            return
        }
        // Ryan 12-08 (quest unlocks gated): West Ardougne Teleport is Biohazard's reward (end state 16).
        if (tablet === ArceuusTablets.WEST_ARDOUGNE && vars[ArceuusLecternVarps.biohazard] < BIOHAZARD_COMPLETE) {
            mes("You need to complete Biohazard to make that tablet.") // Authored (not Wiki).
            return
        }
        if (player.magicLvl < spell.levelReq) {
            mes("You need a Magic level of ${spell.levelReq} to make that tablet.")
            return
        }
        repeat(count) {
            if (invTotal(inv, ArceuusLecternObjs.dark_block) <= 0) {
                mes("You need a dark essence block to make a tablet.") // Authored (not Wiki).
                return
            }
            if (!runes.canCastSpell(player, spell)) return
            anim(PohLecternSeqs.make)
            // weakDelay: a walk click stops the batch (rsmod-backlog#887). Wiki "Magic tablet": 4
            // ticks a tablet. Authored (Wiki silent on when materials go): the block and runes are
            // taken after the wait, so walking away mid-tablet loses nothing.
            weakDelay(MAKE_TICKS)
            if (invTotal(inv, ArceuusLecternObjs.dark_block) <= 0) return
            if (runes.attemptCast(player, spell) is MagicRuneManager.CastResult.Failure) return
            invDel(inv, ArceuusLecternObjs.dark_block, count = 1)
            invAdd(inv, tablet.obj)
            statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
            if (tablet === ArceuusTablets.APE_ATOLL) diaries.complete(player, DiaryTask.KourendApeTablet)
        }
    }

    private companion object {
        /** Wiki "Ape atoll teleport (tablet)": 4 ticks a tablet after the first. */
        const val MAKE_TICKS = 4
        /** Biohazard.COMPLETE (`biohazard` varp). */
        const val BIOHAZARD_COMPLETE = 16
    }
}

class ArceuusTablet(val label: String, val obj: ObjType, val button: ComponentType)

/** Wiki "Lectern (Arceuus)": the tablets it makes, in its order. */
object ArceuusTablets {
    private val o = ArceuusLecternObjs
    private val c = ArceuusLecternComps
    val LIBRARY = ArceuusTablet("Arceuus library teleport", o.library, c.library)
    val DRAYNOR = ArceuusTablet("Draynor manor teleport", o.draynor, c.draynor)
    val BATTLEFRONT = ArceuusTablet("Battlefront teleport", o.battlefront, c.battlefront)
    val MIND_ALTAR = ArceuusTablet("Mind altar teleport", o.mind_altar, c.mind_altar)
    val SALVE = ArceuusTablet("Salve graveyard teleport", o.salve, c.salve)
    val FENK = ArceuusTablet("Fenkenstrain's castle teleport", o.fenk, c.fenk)
    val WEST_ARDOUGNE = ArceuusTablet("West ardougne teleport", o.west_ardougne, c.west_ardougne)
    val HARMONY = ArceuusTablet("Harmony island teleport", o.harmony, c.harmony)
    val CEMETERY = ArceuusTablet("Cemetery teleport", o.cemetery, c.cemetery)
    val BARROWS = ArceuusTablet("Barrows teleport", o.barrows, c.barrows)
    val APE_ATOLL = ArceuusTablet("Ape atoll teleport", o.ape_atoll, c.ape_atoll)
    val ALL =
        listOf(LIBRARY, DRAYNOR, BATTLEFRONT, MIND_ALTAR, SALVE, FENK, WEST_ARDOUGNE, HARMONY, CEMETERY, BARROWS, APE_ATOLL)
}

internal object ArceuusLecternVarps : VarpReferences() {
    val biohazard = find("biohazard")
}

internal object ArceuusLecternObjs : ObjReferences() {
    val dark_block = find("arceuus_essence_block_dark")
    /** 19613: the old Lumbridge graveyard tablet, now the Arceuus library teleport. */
    val library = find("teletab_lumbridge")
    val draynor = find("teletab_draynor")
    val battlefront = find("teletab_battlefront")
    val mind_altar = find("teletab_mind_altar")
    val salve = find("teletab_salve")
    val fenk = find("teletab_fenk")
    val west_ardougne = find("teletab_westardy")
    val harmony = find("teletab_harmony")
    val cemetery = find("teletab_cemetery")
    val barrows = find("teletab_barrows")
    val ape_atoll = find("teletab_ape")
}

internal object ArceuusLecternComps : ComponentReferences() {
    val library = find("magic_spellbook:teleport_arceuus_library")
    val draynor = find("magic_spellbook:teleport_draynor_manor")
    val battlefront = find("magic_spellbook:teleport_battlefront")
    val mind_altar = find("magic_spellbook:teleport_mind_altar")
    val salve = find("magic_spellbook:teleport_salve_graveyard")
    val fenk = find("magic_spellbook:teleport_fenkenstrain_castle")
    val west_ardougne = find("magic_spellbook:teleport_west_ardougne")
    val harmony = find("magic_spellbook:teleport_harmony_island")
    val cemetery = find("magic_spellbook:teleport_cemetery")
    val barrows = find("magic_spellbook:teleport_barrows")
    val ape_atoll = find("magic_spellbook:teleport_ape_atoll_dungeon")
}

internal object ArceuusLecternLocs : LocReferences() {
    val lectern = find("arceuus_lectern")
}
