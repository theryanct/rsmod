package org.rsmod.content.skills.fishing.scripts

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.npc.events.AiTimerEvents
import org.rsmod.api.random.GameRandom
import org.rsmod.api.registry.npc.NpcRegistry
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcStateEvents
import org.rsmod.game.interact.InteractionNpc
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * OSRS fishing spots hop to a nearby water tile when a hidden timer expires (OSRS Wiki "Fishing
 * spots", citing Mod Ash 19 Dec 2022: most spots 250-530 ticks; sacred/infernal eel spots 100-300;
 * anglerfish 8-830).
 *
 * No per-spot data: every spawned spot npc gets a random ai timer; on expiry it teleports to a
 * random water tile within [RADIUS] of its ORIGINAL spawn tile that touches walkable land and holds
 * no other npc. Its `spawnCoords` then follows it, so the stationary wander rule
 * ([org.rsmod.game.entity.npc.NpcWanderRules]) keeps it on the new tile. Players fishing the spot
 * stop, as they do in OSRS.
 */
class FishingSpotRelocation
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcList: NpcList,
    private val playerList: PlayerList,
    private val registry: NpcRegistry,
    private val collision: CollisionFlagMap,
    private val random: GameRandom,
) : PluginScript() {
    private val logger = InlineLogger()

    /** Relocatable spot type id -> timer range (ticks). */
    private val timers = HashMap<Int, IntRange>()

    /** Each spot npc's original spawn tile, so relocation never drifts away from it. */
    private val origins = HashMap<Npc, CoordGrid>()

    override fun ScriptContext.startup() {
        for (type in npcTypes.values) {
            val name = type.name
            if (!name.equals("Fishing spot", ignoreCase = true) && !name.equals("Rod Fishing spot", ignoreCase = true)) {
                continue
            }
            val internal = type.internalName.orEmpty()
            if (STATIC_SPOTS.any { internal.contains(it) } || STATIC_TYPES.any { internal == it }) {
                continue
            }
            // Keyed ai-timer handlers crash boot on duplicates: leave a type another script owns.
            if (eventBus.keyed[AiTimerEvents.Type::class.java, type.id] != null) {
                continue
            }
            timers[type.id] = TIMER_OVERRIDES.entries.firstOrNull { internal.contains(it.key) }?.value ?: DEFAULT_TIMER
            onAiTimer(type) { npc.relocate() }
        }
        onEvent<NpcStateEvents.Create> { npc.arm() }
        onEvent<NpcStateEvents.Delete> { origins.remove(npc) }
        // Spots spawned before this script started (boot order) are armed here.
        for (npc in npcList) {
            npc.arm()
        }
        logger.info { "Fishing spot relocation armed for ${timers.size} spot types." }
    }

    private fun Npc.arm() {
        val range = timers[type.id] ?: return
        if (spawnCoords in STATIC_SPAWNS) {
            return
        }
        origins.putIfAbsent(this, spawnCoords)
        aiTimer(random.of(range))
    }

    private fun Npc.relocate() {
        val range = timers[type.id] ?: return
        aiTimer(random.of(range))
        if (!isVisible) {
            return
        }
        val origin = origins.getOrPut(this) { spawnCoords }
        val dest = pickTile(origin, coords) ?: return
        stopFishers()
        teleport(collision, dest)
        spawnCoords = dest
    }

    private fun pickTile(origin: CoordGrid, current: CoordGrid): CoordGrid? {
        val candidates = ArrayList<CoordGrid>()
        for (dx in -RADIUS..RADIUS) {
            for (dz in -RADIUS..RADIUS) {
                val tile = origin.translate(dx, dz)
                if (tile == current) {
                    continue
                }
                if (isWater(tile) && touchesLand(tile) && !isOccupied(tile)) {
                    candidates += tile
                }
            }
        }
        if (candidates.isEmpty()) {
            return null
        }
        return candidates[random.of(maxExclusive = candidates.size)]
    }

    /** Water: walk-blocked, but not by a loc. */
    private fun isWater(tile: CoordGrid): Boolean {
        if (!collision.isZoneValid(tile)) {
            return false
        }
        val flags = collision[tile.x, tile.z, tile.level]
        return flags and CollisionFlag.BLOCK_WALK != 0 && flags and CollisionFlag.LOC == 0
    }

    /** At least one of the 4 neighbours is walkable land, so players can reach the spot. */
    private fun touchesLand(tile: CoordGrid): Boolean =
        NEIGHBOURS.any { (dx, dz) ->
            val n = tile.translate(dx, dz)
            collision.isZoneValid(n) &&
                collision[n.x, n.z, n.level] and (CollisionFlag.BLOCK_WALK or CollisionFlag.LOC) == 0
        }

    private fun isOccupied(tile: CoordGrid): Boolean {
        // Npcs can sit in the zone index of their previous tile for a cycle, so check the
        // surrounding zones as well (covers any npc up to 8 tiles wide).
        for (dx in -ZONE_SIZE..ZONE_SIZE step ZONE_SIZE) {
            for (dz in -ZONE_SIZE..ZONE_SIZE step ZONE_SIZE) {
                val probe = tile.translate(dx, dz)
                for (other in registry.findAll(ZoneKey.from(probe))) {
                    if (!other.isVisible || other.coords.level != tile.level) {
                        continue
                    }
                    val size = other.type.size
                    val c = other.coords
                    if (tile.x in c.x until c.x + size && tile.z in c.z until c.z + size) {
                        return true
                    }
                }
            }
        }
        return false
    }

    /** Players fishing this spot stop (OSRS: they are not dragged to the new tile). */
    private fun Npc.stopFishers() {
        for (player in playerList) {
            val interaction = player.interaction
            if (interaction is InteractionNpc && interaction.target === this) {
                player.clearInteraction()
                player.resetAnim()
            }
        }
    }

    private companion object {
        /** OSRS Wiki Fishing spots (Mod Ash): most spots move after 250-530 ticks. */
        val DEFAULT_TIMER = 250..530

        /** Internal-name fragment -> Wiki timer exception. */
        val TIMER_OVERRIDES =
            mapOf(
                "snakeboss_fishingspot" to 100..300, // sacred eel
                "morulrek_eels" to 100..300, // infernal eel
                "piscariliusfish" to 8..830, // anglerfish
            )

        /** Candidate tiles lie within this many tiles of the original spawn. */
        const val RADIUS = 5

        const val ZONE_SIZE = 8

        val NEIGHBOURS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)

        /**
         * Spots that never move: minigame/quest-owned (Tempoross, Fishing Contest, Tai Bwo Wannai
         * Trio karambwan, Swan Song, tutorials, Camdozaal, minnows, aerial fishing, decoys) and
         * the Wiki's static list (Civitas illa Fortis, The Stranglewood, Sailing boat spots).
         */
        val STATIC_SPOTS =
            listOf(
                "tempoross",
                "0_41_53_",
                "minnow",
                "camdozaal",
                "lanternfish",
                "aldarin_special",
                "fishing_spot_aerial",
                "fake",
                "swan_",
                "newbiefishing",
                "tut2_fishing",
                "civitas_park_fishingspot",
                "stranglewood_fishingspot",
                "fishing_boat_",
                "sailing_",
                "inactive",
            )

        /**
         * Exact static types: karambwan spots (Musa Point, Tai Bwo Wannai Trio) and the Wilderness
         * Resource Area dark crab spots (49_61, by Mandrith).
         */
        val STATIC_TYPES =
            setOf("0_45_48_karambwan", "general_karambwan", "lubufu_karambwan", "49_61_crabs")

        /** Wiki: the north-eastern Dorgesh-Kaan South Dungeon eel spot never moves (0_42_81_58_46). */
        val STATIC_SPAWNS = setOf(CoordGrid(42 * 64 + 58, 81 * 64 + 46, 0))
    }
}
