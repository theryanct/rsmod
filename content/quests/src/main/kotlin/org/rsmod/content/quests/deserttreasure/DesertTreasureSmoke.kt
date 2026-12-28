package org.rsmod.content.quests.deserttreasure

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.worn.WornUnequipResult
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcHit
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.COMPLETE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.FIND_DIAMONDS
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Desert Treasure I, the Diamond of Smoke (OSRS Wiki "Desert Treasure I" and "Smoke Dungeon";
 * `desert_treasure.dialogue` "Smoke diamond"). The smokey well east of Pollnivneach (a data
 * transport) leads into the Smoke Dungeon:
 * - the four standing torches in its corners are lit with a tinderbox (`fd_torch_count1-4`, the
 *   multilocs' lit/unlit); they burn out after [BURN_TICKS] (authored: the Wiki gives no time).
 * - with all four lit, the burnt chest gives the warm key (`fd_firekey`); the key unlocks Fareed's
 *   gate (`fd_firewargate`, the gate opens freely after).
 * - Fareed (`firediamond_firewarrior`, spec `fareed`: only water spells, melee and ranged hurt him): hitting him
 *   from next to him with a weapon wielded and no ice gloves or smiths gloves (i) knocks
 *   the weapon off (to the inventory: nothing falls to the floor here). Killed by a player on the
 *   diamond hunt (stage 11) -> `fd_killed_firewarrior` and the Diamond of Smoke; re-entering his
 *   room without it gives it back.
 */
class DesertTreasureSmoke
@Inject
constructor(
    private val objRepo: ObjRepository,
    private val players: PlayerList,
    private val clock: MapClock,
    private val launcher: ProtectedAccessLauncher,
    private val fight: QuestBossFight,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private class Torch(val unlit: () -> org.rsmod.game.type.loc.LocType, val varbit: () -> VarBitType, val name: String)

    private val torches =
        listOf(
            Torch({ DtSmokeLocs.torch1_unlit }, { DtSmokeVarBits.torch1 }, "North-east"),
            Torch({ DtSmokeLocs.torch2_unlit }, { DtSmokeVarBits.torch2 }, "South-east"),
            Torch({ DtSmokeLocs.torch3_unlit }, { DtSmokeVarBits.torch3 }, "South-west"),
            Torch({ DtSmokeLocs.torch4_unlit }, { DtSmokeVarBits.torch4 }, "North-west"),
        )

    /** Per player (uid), the map clock each torch was lit at. */
    // transient: on login every torch is put out (see startup), so a relog only relights them.
    private val litAt = HashMap<Int, IntArray>()

    override fun ScriptContext.startup() {
        for ((index, torch) in torches.withIndex()) {
            onOpLocU(torch.unlit(), DtSmokeObjs.tinderbox) { light(index) }
        }
        onOpLoc1(DtSmokeLocs.chest) { openChest() }
        onOpLoc1(DtSmokeLocs.gate_left) { openGate() }
        onOpLoc1(DtSmokeLocs.gate_right) { openGate() }
        onPlayerSoftTimer(DtSmokeTimers.torches) { player.burnOut() }
        onPlayerLogin { for (torch in torches) VarPlayerIntMapSetter.set(player, torch.varbit(), 0) }
        fight.start(this, "fareed")
        onNpcHit(DtSmokeNpcs.fareed) {
            val player = if (hit.isFromPlayer) hit.resolvePlayerSource(players) else null
            // Wiki: only who is close to him loses the weapon.
            if (player != null && player.coords.chebyshevDistance(npc.coords) <= 1) heatCheck(player)
        }
        onEvent<NpcKilledEvent> { if (npc.type.id == DtSmokeNpcs.fareed.id) fareedKilled(hero, npc.coords) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DESERT_TREASURE)

    /* Torches */

    private suspend fun ProtectedAccess.light(index: Int) {
        val torch = torches[index]
        if (player.vars[torch.varbit()] == 1) return
        VarPlayerIntMapSetter.set(player, torch.varbit(), 1)
        litAt.getOrPut(player.uid.packed) { IntArray(torches.size) }[index] = clock.cycle
        player.softTimer(DtSmokeTimers.torches, BURN_CHECK_TICKS)
        startDialogue {
            mesbox("You light the torch.")
            if (torches.all { access.player.vars[it.varbit()] == 1 }) mesbox("The path is lit, now claim the key...")
        }
    }

    private fun Player.burnOut() {
        val times = litAt[uid.packed]
        var anyLit = false
        for ((index, torch) in torches.withIndex()) {
            if (vars[torch.varbit()] != 1) continue
            val at = times?.get(index) ?: 0
            if (clock.cycle - at >= BURN_TICKS) {
                VarPlayerIntMapSetter.set(this, torch.varbit(), 0)
                mes("The ${torch.name} torch burns out...")
            } else {
                anyLit = true
            }
        }
        if (!anyLit) {
            clearSoftTimer(DtSmokeTimers.torches)
            litAt.remove(uid.packed)
        }
    }

    private fun ProtectedAccess.allLit(): Boolean = torches.all { player.vars[it.varbit()] == 1 }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean = invTotal(inv, obj) + invTotal(bank, obj) > 0

    /* The burnt chest and Fareed's gate */

    private suspend fun ProtectedAccess.openChest() {
        startDialogue {
            val access = access
            when {
                !access.allLit() ->
                    mesbox(
                        "There seems to be no way to open this chest. Engraved where the keyhole should be is a message; " +
                            "'Light the path, and find the key...'"
                    )
                !access.owns(DtSmokeObjs.warm_key) -> {
                    access.invAddOrDrop(objRepo, DtSmokeObjs.warm_key)
                    mesbox("You open the chest and take a key.")
                }
                else -> mesbox("The chest is empty.")
            }
        }
    }

    private suspend fun ProtectedAccess.openGate() {
        if (player.coords.x > GATE_X) {
            telejump(CoordGrid(GATE_X - 1, player.coords.z, 0))
            return
        }
        if (player.vars[DtSmokeVarBits.gate_unlocked] == 0) {
            if (!carries(DtSmokeObjs.warm_key)) {
                startDialogue { mesbox("This gate is locked.") }
                return
            }
            VarPlayerIntMapSetter.set(player, DtSmokeVarBits.gate_unlocked, 1)
            startDialogue { mesbox("You unlock the gate and enter the room.") }
        }
        telejump(CoordGrid(GATE_X + 1, player.coords.z, 0))
        returnDiamond()
    }

    private fun ProtectedAccess.carries(obj: ObjType): Boolean = invTotal(inv, obj) > 0

    private suspend fun ProtectedAccess.returnDiamond() {
        if (player.vars[DtSmokeVarBits.killed_fareed] == 0 || state >= COMPLETE) return
        if (player.vars[DtSmokeVarBits.column_fire] == 1 || owns(DtSmokeObjs.diamond) || diamondOnFloor()) return
        // Wiki Desert Treasure I: "If lost, it will reappear in the chamber on the ground when the player walks
        // through the gate" (rsmod-backlog#1575), so a full inventory makes no difference.
        // Private for its whole stay (as DesertTreasureShadow's): no one else sees or takes it.
        objRepo.add(DtSmokeObjs.diamond, diamondFloor(), DIAMOND_TICKS, receiver = player, reveal = DIAMOND_TICKS + 1)
        startDialogue { mesbox("The Diamond of Smoke seems to have mystically found its way back here.") }
    }

    /** A diamond already lying where [returnDiamond] puts it, for this player: no second one. */
    private fun ProtectedAccess.diamondOnFloor(): Boolean =
        objRepo.findAll(diamondFloor()).any { it.type == DtSmokeObjs.diamond.id && it.isVisibleTo(player) }

    /** [DIAMOND_FLOOR], or the nearest walkable tile beside it. */
    private fun diamondFloor(): CoordGrid = collision.nearestWalkable(DIAMOND_FLOOR, 1)

    /* Fareed */

    private fun heatCheck(player: Player) {
        if (player.worn[Wearpos.RightHand.slot] == null) return
        if (player.worn[Wearpos.Hands.slot]?.id in setOf(DtSmokeObjs.ice_gloves.id, DtSmokeObjs.smiths_gloves_ice.id)) return
        launcher.launch(player) {
            if (wornUnequip(Wearpos.RightHand.slot) is WornUnequipResult.Success) {
                mesbox("The heat from the warrior causes you to drop your weapon.")
            }
        }
    }

    private fun fareedKilled(player: Player, at: CoordGrid) {
        if (player.questState(DESERT_TREASURE) < FIND_DIAMONDS) return
        if (player.vars[DtSmokeVarBits.killed_fareed] == 1) return
        VarPlayerIntMapSetter.set(player, DtSmokeVarBits.killed_fareed, 1)
        val given =
            launcher.launch(player) {
                invAddOrDrop(objRepo, DtSmokeObjs.diamond)
                mesbox("You take the Diamond of Smoke from the ashes of the warrior.")
            }
        // Busy (a queued action): the diamond waits in the ashes for this player instead.
        if (!given) objRepo.add(DtSmokeObjs.diamond, at, DIAMOND_TICKS, receiver = player, reveal = DIAMOND_TICKS + 1)
    }

    companion object {
        /** Authored (the Wiki gives no burn time): two minutes. */
        const val BURN_TICKS = 200
        private const val BURN_CHECK_TICKS = 5
        private const val DIAMOND_TICKS = 300
        /** Wiki "Smoke diamond": the page's hidden note `3316 9377` at "entering the gated area, where Fareed was
         *  fought, will spawn another": in Fareed's room past the gate. */
        private val DIAMOND_FLOOR = CoordGrid(3316, 9377, 0)
        /** Fareed's gate column (fd_fw_metalgateclosed_l/_r at 3305,9375-9376). */
        const val GATE_X = 3305
    }
}

internal object DtSmokeLocs : LocReferences() {
    val torch1_unlit = find("4d_standing_torch1_unlit")
    val torch2_unlit = find("4d_standing_torch2_unlit")
    val torch3_unlit = find("4d_standing_torch3_unlit")
    val torch4_unlit = find("4d_standing_torch4_unlit")
    val chest = find("fd_firedungeon_shutchest")
    val gate_left = find("fd_fw_metalgateclosed_l")
    val gate_right = find("fd_fw_metalgateclosed_r")
}

internal object DtSmokeNpcs : NpcReferences() {
    val fareed = find("firediamond_firewarrior")
}

internal object DtSmokeObjs : ObjReferences() {
    val tinderbox = find("tinderbox")
    val warm_key = find("fd_firekey")
    val ice_gloves = find("ice_gloves")
    val smiths_gloves_ice = find("smithing_uniform_gloves_ice")
    val diamond = find("fd_diamond_fire")
}

internal object DtSmokeVarBits : VarBitReferences() {
    val torch1 = find("fd_torch_count1")
    val torch2 = find("fd_torch_count2")
    val torch3 = find("fd_torch_count3")
    val torch4 = find("fd_torch_count4")
    val gate_unlocked = find("fd_firewargate")
    val killed_fareed = find("fd_killed_firewarrior")
    val column_fire = find("fd_column_fire")
}

internal object DtSmokeTimers : TimerReferences() {
    /** Custom timer (65632, skilling range): the Smoke Dungeon's torches burning out. */
    val torches = find("dt_smoke_torches")
}
