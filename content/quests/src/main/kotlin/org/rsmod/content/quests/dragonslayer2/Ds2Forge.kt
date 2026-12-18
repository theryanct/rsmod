package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLocU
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
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEY_FORGED
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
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
 * The cavern's stairs (the brutal green dragons' floor and the mithril dragons' ledge) had no
 * bindings: bound here, only where nothing else already binds them. The arrival tiles and the orb
 * room's head positions aren't on the Wiki: authored, flagged for the checker.
 *
 * TODO(final): the forge's dragonfire without protection (Wiki: "dragonfire protection" needed).
 */
class Ds2Forge
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private val heads by lazy {
        listOf(
            Ds2ForgeNpcs.head_west to Ds2ForgeVarBits.head_west,
            Ds2ForgeNpcs.head_north to Ds2ForgeVarBits.head_north,
            Ds2ForgeNpcs.head_east to Ds2ForgeVarBits.head_east,
        )
    }

    private val pieces by lazy {
        listOf(Ds2ForgeObjs.piece_frem, Ds2ForgeObjs.piece_zeah, Ds2ForgeObjs.piece_mory, Ds2ForgeObjs.piece_karam)
    }

    override fun ScriptContext.startup() {
        transport(Ds2ForgeLocs.stairs_large_top, "Climb-down", GREEN_FLOOR)
        transport(Ds2ForgeLocs.stairs_ledge_low, "Climb-up", LEDGE)
        transport(Ds2ForgeLocs.stairs_ledge_top, "Climb-down", LEDGE_FOOT)
        check(onLocOpLabel(locTypes, Ds2ForgeLocs.mithril_door, "Open") { openMithrilDoor() }) { "DS2: mithril door has no 'Open' op" }
        check(onLocOpLabel(locTypes, Ds2ForgeLocs.orb_room_door, "Open") { telejump(OUTSIDE_DOOR) }) {
            "DS2: orb room door has no 'Open' op"
        }
        check(onLocOpLabel(locTypes, Ds2ForgeLocs.forge_stairs_bottom, "Climb-up") { telejump(FORGE_TOP) }) {
            "DS2: forge steps have no 'Climb-up' op"
        }
        check(onLocOpLabel(locTypes, Ds2ForgeLocs.forge_stairs_top, "Climb-down") { telejump(FORGE_FOOT) }) {
            "DS2: forge steps have no 'Climb-down' op"
        }
        for ((npc, varbit) in heads) {
            for (spell in listOf(Ds2ForgeComponents.fire_wave to Ds2ForgeObjs.spell_fire_wave, Ds2ForgeComponents.fire_surge to Ds2ForgeObjs.spell_fire_surge)) {
                onOpNpcT(npc, spell.first) { lightHead(varbit, spell.second) }
            }
        }
        check(onLocOpLabel(locTypes, Ds2ForgeLocs.anvil, "Smith") { remakeKey() }) { "DS2: forge anvil has no 'Smith' op" }
        for (piece in pieces) onOpLocU(Ds2ForgeLocs.anvil, piece) { remakeKey() }
    }

    /** A plain stair: skipped when another script already binds it. */
    private fun ScriptContext.transport(loc: LocType, label: String, to: CoordGrid) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        onLocOpLabel(locTypes, loc, label) { telejump(to) }
    }

    private fun ProtectedAccess.openMithrilDoor() {
        val opened = player.vars[Ds2ForgeVarBits.frem] >= DOOR_OPENED
        if (!opened) {
            if (ds2 != FORGE || !carries(Ds2ForgeObjs.ancient_key)) {
                mes("The door is locked.") // Authored (not Wiki).
                return
            }
            // Quest Helper: the key is only needed the first time (goEnterMithDoorSecondTime).
            invDel(inv, Ds2ForgeObjs.ancient_key, count = 1)
            VarPlayerIntMapSetter.set(player, Ds2ForgeVarBits.frem, DOOR_OPENED)
            mes("You unlock the door with the ancient key.") // Authored (not Wiki).
        }
        telejump(ORB_ROOM)
    }

    private suspend fun ProtectedAccess.lightHead(varbit: VarBitType, spellObj: ObjType) {
        if (ds2 != FORGE || player.vars[varbit] == 1) return mes("Nothing interesting happens.")
        val spell = spells.getObjSpell(spellObj) ?: return
        if (runes.attemptCast(player, spell) is CastResult.Failure) return
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        delay(2)
        VarPlayerIntMapSetter.set(player, varbit, 1)
        mes("The dragon head roars into life.") // Authored (not Wiki).
        if (forgeLit()) mes("You hear a rumble from somewhere in the cavern.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.forgeLit(): Boolean = heads.all { player.vars[it.second] == 1 }

    private suspend fun ProtectedAccess.remakeKey() {
        if (ds2 != FORGE) return mes("Nothing interesting happens.")
        if (!forgeLit()) return mes("The forge is cold.") // Authored (not Wiki).
        if (pieces.any { !carries(it) }) return mes("You need all four key pieces to remake the key.") // Authored (not Wiki).
        if (!carries(Ds2ForgeObjs.hammer) && !carries(Ds2ForgeObjs.imcando_hammer)) {
            return mes("You need a hammer to work the metal with.") // Authored (not Wiki).
        }
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes" to
                            {
                                if (pieces.all { carries(it) }) {
                                    for (piece in pieces) invDel(inv, piece, count = 1)
                                    invAddOrDrop(objRepo, Ds2ForgeObjs.dragon_key)
                                    player.setQuestState(DRAGON_SLAYER_II, KEY_FORGED)
                                }
                            }
                    )
            )
        runQuestSection(null, dialogue, "Using all four dragon key pieces on the anvil", hooks)
    }

    companion object {
        /** `ds2_frem` once the mithril door is unlocked (Quest Helper openedMithrilDoor). */
        const val DOOR_OPENED: Int = 40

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

internal object Ds2ForgeLocs : LocReferences() {
    val stairs_large_top = find("brut_stair_lrg_top")
    val stairs_ledge_low = find("brut_cave_stairs_low")
    val stairs_ledge_top = find("brut_cave_stairs_top")
    val mithril_door = find("brut_mithril_door")
    val orb_room_door = find("ds2_mithril_door")
    val forge_stairs_bottom = find("ds2_forge_stairs_bottom")
    val forge_stairs_top = find("ds2_forge_stairs_top")
    val anvil = find("ds2_ac_forge_anvil")
}

internal object Ds2ForgeNpcs : NpcReferences() {
    val head_west = find("ds2_dragon_head_west")
    val head_north = find("ds2_dragon_head_north")
    val head_east = find("ds2_dragon_head_east")
}

internal object Ds2ForgeVarBits : VarBitReferences() {
    val frem = find("ds2_frem")
    val head_west = find("ds2_dragon_head_west")
    val head_north = find("ds2_dragon_head_north")
    val head_east = find("ds2_dragon_head_east")
}

internal object Ds2ForgeObjs : ObjReferences() {
    val ancient_key = find("ancient_cavern_key")
    val piece_frem = find("dragonkin_key_frem")
    val piece_zeah = find("dragonkin_key_zeah")
    val piece_mory = find("dragonkin_key_mory")
    val piece_karam = find("dragonkin_key_karam")
    val dragon_key = find("dragonkin_key")
    val hammer = find("hammer")
    val imcando_hammer = find("imcando_hammer")
    val spell_fire_wave = find("75_fire_wave")
    val spell_fire_surge = find("95_fire_surge")
}

internal object Ds2ForgeComponents : ComponentReferences() {
    val fire_wave = find("magic_spellbook:fire_wave")
    val fire_surge = find("magic_spellbook:fire_surge")
}
