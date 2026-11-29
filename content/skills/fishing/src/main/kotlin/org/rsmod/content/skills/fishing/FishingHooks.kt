package org.rsmod.content.skills.fishing

import jakarta.inject.Inject
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.synths
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.features.invFullForGathering
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.fishingLvl
import org.rsmod.api.player.tools.hasAnyTool
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.fishing.configs.fishing_objs
import org.rsmod.content.skills.fishing.configs.fishing_seqs
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList

/**
 * Lets another module (a quest) gate an npc fishing spot type without a second binding on it.
 * E.g. Swan Song: the Piscatoris Fishing Colony's monkfish spots (`swan_fishingspot`) only open
 * once the quest is complete. A gate returns the message that blocks the cast, or null to allow.
 *
 * Register from a plugin's `startup()`; checked at click time, so boot order doesn't matter.
 */
public object FishingHooks {
    public fun interface Gate {
        public fun blocked(player: Player): String?
    }

    private val gates = ConcurrentHashMap<Int, Gate>()

    /** One gate per spot type; a re-registration (the same script booted again) replaces it. */
    public fun gate(spot: NpcType, gate: Gate) {
        gates[spot.id] = gate
    }

    internal fun blocked(player: Player, spotType: Int): String? = gates[spotType]?.blocked(player)
}

/**
 * Fishing at a quest-owned fishing spot loc (OSRS has a few that are scenery, not npcs: Swan
 * Song's fresh monkfish spot in the colony). The quest binds the loc's op (quest tier) and calls
 * [net] every time it fires; this runs the same small-net cast/roll loop as the npc spots (a roll
 * every 5 ticks on the OSRS skilling-success curve, xp modifiers, noted gathering, full
 * inventory), so the skill logic stays here.
 */
public class QuestFishing
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val invisibleLvls: InvisibleLevels,
    private val xpMods: XpModifiers,
) {
    /** One catch: [fish] at [level] for [xp], rolled on the [low]/[high] success curve. */
    public class Catch(
        public val fish: ObjType,
        public val level: Int,
        public val xp: Double,
        public val low: Int,
        public val high: Int,
        public val message: String,
    )

    /**
     * Small-net fishing at [loc] (its op 1): [stop] is checked before each cast and after each
     * catch (true ends the loop without a message: the quest shows its own), [onCatch] runs after
     * every catch.
     */
    public fun ProtectedAccess.net(
        loc: BoundLocInfo,
        spec: Catch,
        stop: ProtectedAccess.() -> Boolean,
        onCatch: ProtectedAccess.() -> Unit,
    ) {
        if (stop() || !canNet(spec)) {
            resetAnim()
            return
        }
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 5
            anim(fishing_seqs.human_smallnet)
        }
        if (actionDelay < mapClock) {
            if (actionDelay < mapClock - 1) {
                spam("You cast out your net...")
            }
            actionDelay = mapClock + 4
        } else if (actionDelay == mapClock) {
            if (statRandom(stats.fishing, spec.low, spec.high, invisibleLvls)) {
                spam(spec.message)
                statAdvance(stats.fishing, spec.xp * xpMods.get(player, stats.fishing))
                invAddGathered(objTypes[spec.fish], 1)
                onCatch()
            }
            if (stop() || !canNet(spec)) {
                resetAnim()
                return
            }
        }
        opLoc1(loc)
    }

    private fun ProtectedAccess.canNet(spec: Catch): Boolean {
        if (player.fishingLvl < spec.level) {
            mes("You need a Fishing level of at least ${spec.level} to net these fish.")
            return false
        }
        if (!player.hasAnyTool(listOf(fishing_objs.net))) {
            mes("You need a small fishing net to catch these fish.")
            return false
        }
        if (invFullForGathering(objTypes, listOf(spec.fish))) {
            mes("You can't carry any more fish.")
            soundSynth(synths.pillory_wrong)
            return false
        }
        return true
    }
}
