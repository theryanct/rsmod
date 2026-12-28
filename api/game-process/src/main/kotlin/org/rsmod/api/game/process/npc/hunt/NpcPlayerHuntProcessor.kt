package org.rsmod.api.game.process.npc.hunt

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.hunt.Hunt
import org.rsmod.api.npc.isValidTarget
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.random.CoreRandom
import org.rsmod.api.random.GameRandom
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.type.hunt.HuntCheckNotTooStrong
import org.rsmod.game.type.hunt.HuntModeTypeList
import org.rsmod.game.type.hunt.HuntType
import org.rsmod.game.type.hunt.UnpackedHuntModeType
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varn.VarnTypeList
import org.rsmod.game.type.varp.VarpTypeList

public class NpcPlayerHuntProcessor
@Inject
constructor(
    @CoreRandom private val random: GameRandom,
    private val mapClock: MapClock,
    private val hunt: Hunt,
    private val huntModes: HuntModeTypeList,
    private val varpTypes: VarpTypeList,
    private val varnTypes: VarnTypeList,
    private val objTypes: ObjTypeList,
    private val npcInteractions: NpcInteractions,
) {
    public fun process(npc: Npc) {
        if (!npc.isValidTarget() || npc.isDelayed) {
            return
        }

        val skipHunt = !npc.isAnyoneNear()
        if (skipHunt) {
            return
        }

        // A multinpc base (a quest npc on a varp, e.g. Elvarg) is a different npc to each player:
        // hunt with the base's own mode if it has one, else with an aggressive child's, and let
        // each player's resolved child decide whether that player is a target (huntPlayer).
        val multi = npc.visType.isMultiNpc
        val (huntMode, huntRange) = effectiveHunt(npc) ?: return

        val huntType = huntModes.getValue(huntMode)
        val huntDelayed = npc.huntClock < huntType.rate - 1
        if (huntDelayed) {
            return
        }

        if (huntType.type == HuntType.Player && !npc.hasInteraction()) {
            npc.huntPlayer(huntType, huntRange, multi)
        }
    }

    /**
     * The hunt mode and range [npc] hunts with: its own, or for a multinpc base without one, an
     * aggressive child's; `null` when it doesn't hunt. [NpcHuntProcessor] reads the same pair, so
     * a target this processor picks for a multinpc base is also acted on (rsmod-backlog#1378:
     * the base's own mode was null there, and the attack never started).
     */
    public fun effectiveHunt(npc: Npc): Pair<Int, Int>? {
        var huntMode = npc.huntMode
        var huntRange = npc.huntRange
        if (npc.visType.isMultiNpc && (huntMode == null || huntRange == 0)) {
            val child = aggressiveChild(npc.visType) ?: return null
            huntMode = NpcHuntRules.huntMode(child.id, child.huntMode)
            huntRange = NpcHuntRules.huntRange(child.id, child.huntRange)
        }
        if (huntRange == 0 || huntMode == null) return null
        return huntMode to huntRange
    }

    /**
     * For a multinpc [npc]: the child [player] sees if it is a hunt target for them, i.e. shown
     * (not none), attackable (op2) and aggressive (its own hunt mode, or the base's); else `null`.
     */
    public fun huntTargetType(npc: Npc, player: Player): UnpackedNpcType? {
        val child = npcInteractions.multiNpc(npc.visType, player.vars) ?: return null
        if (!child.hasOp(InteractionOp.Op2)) return null
        val baseAggressive = npc.huntMode != null && npc.huntRange > 0
        return if (baseAggressive || child.isAggressive()) child else null
    }

    private fun aggressiveChild(base: UnpackedNpcType): UnpackedNpcType? {
        for (i in base.multiNpc.indices) {
            val child = npcInteractions.npcType(base.multiNpc[i].toInt() and 0xFFFF) ?: continue
            if (child.hasOp(InteractionOp.Op2) && child.isAggressive()) return child
        }
        val default = npcInteractions.npcType(base.multiNpcDefault) ?: return null
        return default.takeIf { it.hasOp(InteractionOp.Op2) && it.isAggressive() }
    }

    private fun UnpackedNpcType.isAggressive(): Boolean =
        NpcHuntRules.huntMode(id, huntMode) != null && NpcHuntRules.huntRange(id, huntRange) > 0

    private fun Npc.huntPlayer(mode: UnpackedHuntModeType, huntRange: Int, multi: Boolean) {
        var target = PlayerUid.NULL
        var count = 0

        val players = hunt.findPlayers(coords, huntRange, mode.checkVis)
        for (player in players) {
            if (player.isInvisible) {
                continue
            }

            // The npc as THIS player sees it (multinpc child); none/op-less/passive = no target.
            val seenType = if (multi) (huntTargetType(this, player) ?: continue) else type

            // ::features "Monster aggression" (default on = OSRS); off = monsters never pick you.
            if (!player.isFeatureOn(Feature.MonsterAggression)) {
                continue
            }

            // Content vetoes (NpcHuntRules.addVeto), e.g. GWD god-item tolerance.
            if (NpcHuntRules.vetoed(seenType.id, player)) {
                continue
            }

            // A player-made foe (NpcOwners, e.g. the Warriors' Guild armour) hunts only its maker.
            if (!NpcOwners.mayAttack(this, player)) {
                continue
            }

            if (mode.checkNotBusy && player.isBusy) {
                continue
            }

            if (mode.checkAfk && player.isAfk()) {
                continue
            }

            if (mode.checkNotTooStrong == HuntCheckNotTooStrong.OutsideWilderness) {
                if (player.combatLevel > seenType.vislevel * 2 && !player.isInWilderness()) {
                    continue
                }
            }

            if (!player.isInMulti()) {
                if (mode.checkNotCombat != -1) {
                    val varp = varpTypes.getValue(mode.checkNotCombat)
                    val delay = player.vars[varp] + constants.combat_activecombat_delay
                    if (delay > mapClock.cycle) {
                        continue
                    }
                }

                if (mode.checkNotCombatSelf != -1) {
                    val varn = varnTypes.getValue(mode.checkNotCombatSelf)
                    val delay = vars[varn] + constants.combat_activecombat_delay
                    if (delay > mapClock.cycle) {
                        continue
                    }
                }
            }

            val checkVar1 = mode.checkVar1
            if (checkVar1 != null) {
                val varp = varpTypes.getValue(checkVar1.varp)
                val actual = player.vars[varp]
                if (!checkVar1.evaluate(actual)) {
                    continue
                }
            }

            val checkVar2 = mode.checkVar2
            if (checkVar2 != null) {
                val varp = varpTypes.getValue(checkVar2.varp)
                val actual = player.vars[varp]
                if (!checkVar2.evaluate(actual)) {
                    continue
                }
            }

            val checkVar3 = mode.checkVar3
            if (checkVar3 != null) {
                val varp = varpTypes.getValue(checkVar3.varp)
                val actual = player.vars[varp]
                if (!checkVar3.evaluate(actual)) {
                    continue
                }
            }

            val checkInvObj = mode.checkInvObj
            if (checkInvObj != null) {
                val inventory = player.invMap.backing[checkInvObj.inv]

                val obj = checkInvObj.type
                val count = inventory?.sumOf { if (it?.id == obj) it.count else 0 } ?: 0

                if (!checkInvObj.evaluate(count)) {
                    continue
                }
            }

            val checkInvParam = mode.checkInvParam
            if (checkInvParam != null) {
                val inventory = player.invMap.backing[checkInvParam.inv]
                val param = checkInvParam.type

                var count = 0
                if (inventory != null) {
                    for (invObj in inventory) {
                        val objType = objTypes.getOrNull(invObj) ?: continue
                        val value = objType.paramMap?.primitiveMap?.get(param) ?: continue
                        if (value !is Int) {
                            val message = "Expected param value to be Int: $value (param=$param)"
                            throw IllegalStateException(message)
                        }
                        count += value
                    }
                }

                if (!checkInvParam.evaluate(count)) {
                    continue
                }
            }

            count++
            if (random.of(minInclusive = 0, maxInclusive = count) == 0) {
                target = player.uid
            }
        }

        if (target != PlayerUid.NULL) {
            huntPlayer = target
        }
    }

    // TODO: Investigate what `checkAfk` actually checks.
    private fun Player.isAfk(): Boolean {
        return false
    }

    // TODO(combat): Wilderness indicator.
    private fun Player.isInWilderness(): Boolean {
        return false
    }

    // Hunt can be quite expensive if not careful. We are assuming that using a possibly delayed
    // multiway indicator will not have any inaccuracies in emulation. If it does, we can change
    // this to a dynamic lookup on `AreaIndex` instead.
    private fun Player.isInMulti(): Boolean {
        return vars[varbits.multiway_indicator] == 1
    }
}
