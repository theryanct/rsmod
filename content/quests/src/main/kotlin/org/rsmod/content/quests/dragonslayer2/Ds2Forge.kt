package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onApNpcT
import org.rsmod.api.script.onOpNpcT
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.FORGE
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEYS
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEY_FORGED
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: reforging the key (Wiki "Reforging the key"; Quest Helper goForgeKey, ds2 130):
 * - the Ancient Cavern's mithril door (1759,5343,1) opens with the ancient key from Ungael's lab
 *   (once: `ds2_frem` 40, Quest Helper openedMithrilDoor) into the orb room;
 * - Fire Wave or Fire Surge on its three dragon heads lights the forge (`ds2_dragon_head_*` 1);
 * - the rough hewn steps (south-west) lead up to the forge's anvils: all four pieces and a hammer
 *   on one remakes the dragon key (ds2 135, Quest Helper goOpenDoorWithKey).
 *
 * The doors, the forge's steps and the anvil are the spec's (dragon_slayer_ii.toml: its tele tiles are the ones
 * below, which the playthrough checks); the remade key is DragonSlayerIIHooks' remake_key. This script keeps the
 * spells on the dragon heads.
 *
 * The cavern's stairs (the brutal green dragons' floor and the mithril dragons' ledge) had no
 * bindings: bound here, only where nothing else already binds them. The arrival tiles and the orb
 * room's head positions aren't on the Wiki: authored, flagged for the checker.
 *
 * The Wiki's "dragonfire protection" is for the cavern's mithril dragons on the way: they are world spawns
 * (brut_mithril_dragon), aggressive, and breathe metallic dragonfire (combat's dragonfire.tsv). The forge itself
 * breathes nothing.
 */
class Ds2Forge
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private val heads by lazy {
        listOf(
            Ds2ForgeNpcs.head_west to Ds2ForgeVarBits.head_west,
            Ds2ForgeNpcs.head_north to Ds2ForgeVarBits.head_north,
            Ds2ForgeNpcs.head_east to Ds2ForgeVarBits.head_east,
        )
    }

    override fun ScriptContext.startup() {
        transport(Ds2ForgeLocs.stairs_large_top, "Climb-down", GREEN_FLOOR)
        transport(Ds2ForgeLocs.stairs_ledge_low, "Climb-up", LEDGE)
        transport(Ds2ForgeLocs.stairs_ledge_top, "Climb-down", LEDGE_FOOT)
        // Fire Wave or Fire Surge on a dragon head (a spell on an npc: the spec has no such interact), from range as any
        // spell is. Each head is a multinpc base whose visible form is the shared unlit or lit child, and a spell's
        // trigger is looked up on that child first, the default one included (NpcTInteractions.apTrigger): with only
        // the bases bound, a cast from range found combat's default spell handler on the child, which refuses it ("You
        // can't attack this npc.", whole quest 52160384446 and 52162814500, the north head cast at from two tiles); a
        // cast from beside it found no default Op and fell back to the base's. So the children carry it, Ap and Op,
        // and the head is the npc's own base type. The bases keep their Op binding.
        for (spell in headSpells) {
            for (child in listOf(Ds2ForgeNpcs.head_unlit, Ds2ForgeNpcs.head_lit)) {
                onApNpcT(child, spell.first) { lightHead(headOf(it.npc) ?: return@onApNpcT, spell.second) }
                onOpNpcT(child, spell.first) { lightHead(headOf(it.npc) ?: return@onOpNpcT, spell.second) }
            }
            for ((npc, varbit) in heads) onOpNpcT(npc, spell.first) { lightHead(varbit, spell.second) }
        }
    }

    /** The head [npc] is (its base type's varbit), or null for a lit or unlit form spawned on its own. */
    private fun headOf(npc: Npc): VarBitType? = heads.firstOrNull { (type, _) -> type.id == npc.type.id }?.second

    private val headSpells by lazy {
        listOf(Ds2ForgeComponents.fire_wave to Ds2ForgeObjs.spell_fire_wave, Ds2ForgeComponents.fire_surge to Ds2ForgeObjs.spell_fire_surge)
    }

    /** A plain stair: skipped when another script already binds it. */
    private fun ScriptContext.transport(loc: LocType, label: String, to: CoordGrid) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        onLocOpLabel(locTypes, loc, label) { telejump(to) }
    }

    private suspend fun ProtectedAccess.lightHead(varbit: VarBitType, spellObj: ObjType) {
        if (ds2 != FORGE || player.vars[varbit] == 1) return mes("Nothing interesting happens.")
        val spell = spells.getObjSpell(spellObj) ?: return
        if (runes.attemptCast(player, spell) is CastResult.Failure) return
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        delay(2)
        VarPlayerIntMapSetter.set(player, varbit, 1)
        mes("The dragon head roars into life.") // Authored (not Wiki).
        if (forgeLit(player)) mes("You hear a rumble from somewhere in the cavern.") // Authored (not Wiki).
    }

    companion object {
        /** `ds2_frem` once the mithril door is unlocked (Quest Helper openedMithrilDoor). */
        const val DOOR_OPENED: Int = 40

        /** All three dragon heads lit (`ds2_dragon_head_*` 1): the forge burns. */
        fun forgeLit(player: Player): Boolean =
            listOf(Ds2ForgeVarBits.head_west, Ds2ForgeVarBits.head_north, Ds2ForgeVarBits.head_east).all { player.vars[it] == 1 }

        /** Inside the orb room, by its door (ds2_mithril_door 1555,4875). Authored. */
        val ORB_ROOM: CoordGrid = CoordGrid(1555, 4876, 0) // Beside Quest Helper DragonSlayerII.java:933 (1555,4875,0); the exact tile is authored, off by 1 tiles (Manhattan).
        /** South of the cavern's mithril door (its southern face, Wiki). Authored. */
        val OUTSIDE_DOOR: CoordGrid = CoordGrid(1759, 5342, 1) // Beside Quest Helper DragonSlayerII.java:929 (1759,5343,1); the exact tile is authored, off by 1 tiles (Manhattan).
        /** The brutal green dragons' floor, below the large stairs (1769,5365,1). Authored. */
        val GREEN_FLOOR: CoordGrid = CoordGrid(1772, 5366, 0) // Authored, unsourced: no Quest Helper or Wiki tile for it (flagged for the checker).
        /** The mithril dragons' ledge, above the cave stairs (1778,5344). Authored. */
        val LEDGE: CoordGrid = CoordGrid(1778, 5343, 1) // Beside Quest Helper DragonSlayerII.java:934 (1778,5345,1); the exact tile is authored, off by 2 tiles (Manhattan).
        val LEDGE_FOOT: CoordGrid = CoordGrid(1778, 5346, 0) // Beside Quest Helper DragonSlayerII.java:928 (1778,5345,0); the exact tile is authored, off by 1 tiles (Manhattan).
        /** The forge's rough hewn steps (1744,5323): top and foot. Authored. */
        val FORGE_TOP: CoordGrid = CoordGrid(1744, 5321, 1) // Authored, unsourced: no Quest Helper or Wiki tile for it (flagged for the checker).
        val FORGE_FOOT: CoordGrid = CoordGrid(1744, 5325, 0) // Beside Quest Helper DragonSlayerII.java:935 (1745,5324,0); the exact tile is authored, off by 2 tiles (Manhattan).
        /** By the anvils (Quest Helper forgeDragonKey 1748,5288,1). */
        val BY_ANVIL: CoordGrid = CoordGrid(1749, 5288, 1) // Beside Quest Helper DragonSlayerII.java:936 (1748,5288,1); the exact tile is authored, off by 1 tiles (Manhattan).
    }
}

/** The player holds, wears or banks [obj] (as the spec's `owns:`): the key pieces and the key are untradeable. */
internal fun Player.ds2Owns(obj: ObjType): Boolean =
    obj in inv || obj in worn || invMap[invs.bank]?.contains(obj) == true

/**
 * The four key pieces can be found again, each at its own place: from the keys (125) until the forge remakes the key (135),
 * and at 135 once more while the player owns no dragon key. A destroyed key's own text (cache-enricher objs.toml:27659):
 * "You'll have to recover the individual key pieces and remake it." Never after 135: the Ancient Doors took the key.
 */
internal fun Player.ds2PiecesOpen(): Boolean {
    val state = questState(DRAGON_SLAYER_II)
    return state in KEYS until KEY_FORGED || (state == KEY_FORGED && !ds2Owns(Ds2ForgeObjs.dragon_key))
}

/** The anvil remakes the key: at the forge (130), and at 135 again while no dragon key is owned (see [ds2PiecesOpen]). */
internal fun Player.ds2ForgeOpen(): Boolean {
    val state = questState(DRAGON_SLAYER_II)
    return state == FORGE || (state == KEY_FORGED && !ds2Owns(Ds2ForgeObjs.dragon_key))
}

internal object Ds2ForgeLocs : LocReferences() {
    val stairs_large_top = find("brut_stair_lrg_top")
    val stairs_ledge_low = find("brut_cave_stairs_low")
    val stairs_ledge_top = find("brut_cave_stairs_top")
}

internal object Ds2ForgeNpcs : NpcReferences() {
    val head_west = find("ds2_dragon_head_west")
    val head_north = find("ds2_dragon_head_north")
    val head_east = find("ds2_dragon_head_east")
    /** The heads' visible forms (each head's multinpc child, by its varbit). */
    val head_unlit = find("ds2_dragon_head_unlit")
    val head_lit = find("ds2_dragon_head_lit")
}

internal object Ds2ForgeVarBits : VarBitReferences() {
    val frem = find("ds2_frem")
    val head_west = find("ds2_dragon_head_west")
    val head_north = find("ds2_dragon_head_north")
    val head_east = find("ds2_dragon_head_east")
}

internal object Ds2ForgeObjs : ObjReferences() {
    val piece_frem = find("dragonkin_key_frem")
    val piece_zeah = find("dragonkin_key_zeah")
    val piece_mory = find("dragonkin_key_mory")
    val piece_karam = find("dragonkin_key_karam")
    val dragon_key = find("dragonkin_key")
    val spell_fire_wave = find("75_fire_wave")
    val spell_fire_surge = find("95_fire_surge")
}

internal object Ds2ForgeComponents : ComponentReferences() {
    val fire_wave = find("magic_spellbook:fire_wave")
    val fire_surge = find("magic_spellbook:fire_surge")
}
