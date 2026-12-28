package org.rsmod.api.npc.owner

import java.util.Collections
import java.util.WeakHashMap
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player

/**
 * Npcs that only one player may fight (opt-in, off for every npc unless content claims it): a
 * player-made foe such as the Warriors' Guild's animated armour. Player-vs-npc combat refuses
 * anyone else with the claim's own [Claim.refusal] message, and the npc's hunt passes them over.
 *
 * Keyed by the [Npc] object (weakly: a removed npc's claim goes with it), owned by the player's
 * account [Player.uuid] (kept across a relog). Content that already does this by hand, not moved
 * here: the Mage Training Arena's guardian and statues, hunter traps and falcons, pets.
 */
public object NpcOwners {
    public class Claim(public val owner: Long, public val refusal: String)

    private val claims: MutableMap<Npc, Claim> = Collections.synchronizedMap(WeakHashMap())

    /** [npc] may only be fought by [player]; anyone else gets [refusal]. Replaces an earlier claim. */
    public fun claim(npc: Npc, player: Player, refusal: String) {
        val uuid = checkNotNull(player.uuid) { "Player has no uuid: $player" }
        claims[npc] = Claim(uuid, refusal)
    }

    public fun release(npc: Npc) {
        claims.remove(npc)
    }

    public fun claimOf(npc: Npc): Claim? = claims[npc]

    public fun isOwnedBy(npc: Npc, player: Player): Boolean = claims[npc]?.owner == player.uuid

    /** The refusal for [player], or null when [npc] is unclaimed or [player] owns it. */
    public fun refusalFor(npc: Npc, player: Player): String? {
        val claim = claims[npc] ?: return null
        return if (claim.owner == player.uuid) null else claim.refusal
    }

    /**
     * False when [npc] is someone else's: for attacks that pick their own extra targets without
     * the attack's `canAttack` (cannon, sweeping specials, area spells, the granite maul's instant
     * spec). One map lookup; an unclaimed npc is always true.
     */
    public fun mayAttack(npc: Npc, player: Player): Boolean {
        val claim = claims[npc] ?: return true
        return claim.owner == player.uuid
    }

    /**
     * Drops every claim. For a test world's start (GameTestScope.Builder): claims are process-wide,
     * and a former world's still-assigned npc would count as owned by the next world's player, who
     * has the same uuid.
     */
    public fun clear(): Unit = claims.clear()

    /** The npcs [player] owns that are still in the world ([Npc.isSlotAssigned]). */
    public fun ownedBy(player: Player): List<Npc> =
        synchronized(claims) {
            claims.entries.filter { it.value.owner == player.uuid && it.key.isSlotAssigned }.map { it.key }
        }
}
