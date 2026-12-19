package org.rsmod.content.skills.slayer

import jakarta.inject.Inject
import org.rsmod.api.invtx.invDel
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasAnyTool
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcHit
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Gargoyles (OSRS Wiki "Gargoyle"): damage can't kill them; "a rock hammer, a rock thrownhammer, or
 * a granite hammer must be used when they reach 8 or lower Hitpoints" ([USE_HP]). With the
 * Gargoyle Smasher unlock (slayer_unlock bit 0) and a hammer carried they are smashed automatically
 * "when it falls to 9 or lower Hitpoints" ([AUTO_HP]), and "the granite hammer will automatically
 * smash gargoyles even without the perk if it is equipped" (also at [AUTO_HP]: Authored, the Wiki
 * gives no number for it). The item pages ("Rock hammer", "Rock thrownhammer") say "10 hitpoints or
 * less"; the monster page's numbers are used.
 *
 * Rock thrownhammers "are consumed upon usage": one is used up per smash, by hand or by the perk.
 * When the perk could use either, a rock hammer or granite hammer is used before a thrownhammer
 * (Authored). Thrown from a distance (Wiki "Rock thrownhammer") is not built: the Wiki gives no
 * range, so it is used from melee distance like the rock hammer. A hammer used above [USE_HP] is
 * not used up (Authored: the Wiki gives no rule).
 *
 * Covers the Slayer Tower / cave gargoyles and the marble gargoyle superior; the Grotesque Guardians
 * boss is not included. The two messages are Authored (no Wiki or cache source found).
 */
class Gargoyles
@Inject
constructor(private val playerList: PlayerList, private val mapClock: MapClock) :
    PluginScript() {
    override fun ScriptContext.startup() {
        for (gargoyle in GargoyleNpcs.all) {
            // Hits never take a gargoyle below 1 Hitpoint.
            onModifyNpcHit(gargoyle) {
                if (hit.damage >= npc.hitpoints) {
                    hit.damage = (npc.hitpoints - 1).coerceAtLeast(0)
                }
            }
            onNpcHit(gargoyle) {
                refreshSuperiorLife(npc, mapClock)
                if (!hit.isFromPlayer || npc.hitpoints > AUTO_HP || npc.hitpoints <= 0) {
                    return@onNpcHit
                }
                val player = hit.resolvePlayerSource(playerList) ?: return@onNpcHit
                autoSmash(npc, player)
            }
            for (hammer in GargoyleObjs.hammers) {
                onOpNpcU(gargoyle, hammer) { useHammer(it.npc, hammer) }
            }
        }
    }

    private fun autoSmash(npc: Npc, player: Player) {
        if (player.wieldsGraniteHammer()) {
            smash(npc, player)
            return
        }
        if (!player.hasSlayerUnlock(GARGOYLE_SMASHER_BIT)) {
            return
        }
        if (player.hasAnyTool(GargoyleObjs.keptHammers)) {
            smash(npc, player)
            return
        }
        val thrown = GargoyleObjs.slayer_rock_thrownhammer
        if (player.inv.any { it?.id == thrown.id } && player.invDel(player.inv, thrown, 1).success) {
            smash(npc, player)
        }
    }

    private fun ProtectedAccess.useHammer(npc: Npc, hammer: ObjType) {
        if (npc.hitpoints <= 0) {
            return
        }
        if (npc.hitpoints > USE_HP) {
            mes("The gargoyle isn't weak enough to be harmed by the hammer.")
            return
        }
        if (hammer.id == GargoyleObjs.slayer_rock_thrownhammer.id && !invDel(inv, hammer, 1).success) {
            return
        }
        smash(npc, player)
    }

    private fun smash(npc: Npc, player: Player) {
        npc.hitpoints = 0
        npc.queueDeath()
        player.mes("The gargoyle cracks apart.")
    }

    private fun Player.wieldsGraniteHammer(): Boolean =
        worn[Wearpos.RightHand.slot]?.id == GargoyleObjs.granite_hammer.id

    private companion object {
        /** Wiki "Gargoyle": used on them "when they reach 8 or lower Hitpoints". */
        const val USE_HP = 8
        /** Wiki "Gargoyle": the perk smashes "when it falls to 9 or lower Hitpoints". */
        const val AUTO_HP = 9
        /** slayer_unlock "Gargoyle Smasher". */
        const val GARGOYLE_SMASHER_BIT = 0
    }
}

internal object GargoyleNpcs : NpcReferences() {
    val all =
        listOf(find("slayer_gargoyle_1"), find("slayer_cave_gargoyle"), find("superior_gargoyle"))
}

internal object GargoyleObjs : ObjReferences() {
    val slayer_rock_hammer = find("slayer_rock_hammer") // 4162
    val granite_hammer = find("granite_hammer") // 21742
    val slayer_rock_thrownhammer = find("slayer_rock_thrownhammer") // 21754

    /** Hammers that are not used up. */
    val keptHammers = listOf(slayer_rock_hammer, granite_hammer)
    val hammers = keptHammers + slayer_rock_thrownhammer
}
