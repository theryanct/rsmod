package org.rsmod.api.registry.player

import jakarta.inject.Inject
import org.rsmod.api.registry.zone.ZonePlayerActivityBitSet
import org.rsmod.events.EventBus
import org.rsmod.game.MapClock
import org.rsmod.game.entity.PathingEntity.Companion.INVALID_SLOT
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap

public class PlayerRegistry
@Inject
constructor(
    private val playerList: PlayerList,
    private val collision: CollisionFlagMap,
    private val zoneActivity: ZonePlayerActivityBitSet,
    private val eventBus: EventBus,
    private val mapClock: MapClock,
) {
    public val zones: ZonePlayerMap = ZonePlayerMap()

    public fun count(): Int = zones.playerCount()

    public fun add(player: Player): PlayerRegistryResult.Add {
        val slot = player.slotId
        if (slot == INVALID_SLOT) {
            return PlayerRegistryResult.Add.NoAvailableSlot
        } else if (playerList[slot] != null) {
            return PlayerRegistryResult.Add.ListSlotMismatch(playerList[slot])
        }
        playerList[slot] = player
        player.slotId = slot
        player.assignUid()
        // Before the login scripts: they start timers from the player's clock, and a new player's is -1. Every such timer
        // was then long over and fired on the first tick, so each login gave a hitpoint, special energy and an impling roll.
        player.currentMapClock = mapClock.cycle
        lastInitializeTimings.clear()
        eventBus.publishTimed(SessionStateEvent.Initialize(player)) { name, nanos ->
            lastInitializeTimings += name to nanos
        }
        return PlayerRegistryResult.Add.Success
    }

    /**
     * Wall time per `SessionStateEvent.Initialize` subscriber (class name, nanos) of the last [add];
     * the slow-login WARN prints the top ones (login `register=` phase). Game thread only.
     */
    public val lastInitializeTimings: ArrayList<Pair<String, Long>> = ArrayList()

    public fun del(player: Player): PlayerRegistryResult.Delete {
        val slot = player.slotId
        if (slot == INVALID_SLOT) {
            return PlayerRegistryResult.Delete.UnexpectedSlot
        } else if (playerList[slot] != player) {
            return PlayerRegistryResult.Delete.ListSlotMismatch(playerList[slot])
        }
        playerList.remove(slot)
        eventBus.publish(SessionStateEvent.Delete(player))
        player.removeBlockWalkCollision(collision, player.coords)
        zoneDel(player, ZoneKey.from(player.coords))
        player.slotId = INVALID_SLOT
        player.clearUid()
        player.destroy()
        return PlayerRegistryResult.Delete.Success
    }

    public fun hide(player: Player) {
        player.removeBlockWalkCollision(collision, player.coords)
        player.hidden = true
    }

    public fun reveal(player: Player) {
        player.addBlockWalkCollision(collision, player.coords)
        player.hidden = false
    }

    /**
     * Puts [player] on [to] at once, outside their movement (a logout or death handler moving them out of an arena):
     * their npc block goes off the tile they stood on and onto [to] (none for a hidden player, as [hide]), and their zone
     * entry from the zone they were last processed in to [to]'s, with [Player.lastProcessedZone] following, so the next
     * tick's zone update finds them already there and moves nothing. Setting coords alone left both behind: the next
     * removal ([del], a telejump) takes the block off the new tile, and a [del] before the next tick's zone update
     * looked for the entry in [to]'s zone (a ghost entry in the old one).
     *
     * Not at a login: a login has no block and no zone entry yet; its first tick puts both down.
     */
    public fun relocate(player: Player, to: CoordGrid) {
        if (player.isVisible) {
            player.removeBlockWalkCollision(collision, player.coords)
            player.addBlockWalkCollision(collision, to)
        }
        player.coords = to
        val last = player.lastProcessedZone
        val next = ZoneKey.from(to)
        // NULL: never processed, so in no zone yet; the zone update adds them to [to]'s as for any new player.
        if (last != ZoneKey.NULL && last != next) {
            change(player, from = last, to = next)
            player.lastProcessedZone = next
        }
    }

    public fun change(player: Player, from: ZoneKey, to: ZoneKey) {
        zoneDel(player, from)
        zoneAdd(player, to)
    }

    /**
     * Returns a sequence of all [Player]s in the given [zone].
     *
     * _Note: This function does **not** filter out "hidden" players, or those in the process of
     * dying or logging out. If you want to exclude these, filter the result using
     * `Player.isValidTarget`._
     */
    public fun findAll(zone: ZoneKey): Sequence<Player> {
        val entries = zones[zone] ?: return emptySequence()
        return entries.entries.asSequence()
    }

    private fun zoneDel(player: Player, zone: ZoneKey) {
        if (zone == ZoneKey.NULL) {
            return
        }
        val oldZone = zones[zone] ?: return
        oldZone.remove(player)

        if (oldZone.isEmpty()) {
            zoneActivity.unflag(zone)
        }
    }

    private fun zoneAdd(player: Player, zone: ZoneKey) {
        if (zone == ZoneKey.NULL) {
            return
        }
        val newZone = zones.getOrPut(zone)
        check(player !in newZone) { "Player already registered to zone($zone): $player" }
        newZone.add(player)

        if (newZone.size == 1) {
            zoneActivity.flag(zone)
        }
    }

    public fun nextFreeSlot(): Int? = playerList.nextFreeSlot()

    public fun isOnline(userId: Long): Boolean = playerList.any { it.userId == userId }
}
