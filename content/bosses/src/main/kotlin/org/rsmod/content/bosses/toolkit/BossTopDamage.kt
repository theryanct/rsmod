package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.Collections
import java.util.IdentityHashMap
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.TopDamageReward
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A spec's `[top_damage_reward]` (SCHEMA.md). The damage each player deals the boss is counted. When the boss leaves
 * (his own code calls [leave]), his `remains` npc stands where he was for `ticks`, and only the `count` players who
 * dealt him the most may take its reward ([take]); ties go to whoever hit him first. A player who logs out loses his
 * count and his share. Counted here, not from the npc's hero list: that keeps only 16 players.
 */
@Singleton
public class BossTopDamage @Inject constructor(
    private val players: PlayerList,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val toolkitHooks: BossToolkitHitHooks,
) {
    private class Reward(val spec: TopDamageReward, val remains: UnpackedNpcType)

    /** Boss npc name -> its reward. */
    private val rewards = HashMap<String, Reward>()

    /** Boss -> each player's damage, in the order they first hit him. */
    private val tallies = IdentityHashMap<Npc, LinkedHashMap<Player, Int>>()

    /** Remains -> the players who may still take their reward. */
    private val shares = IdentityHashMap<Npc, MutableSet<Player>>()

    /** What [leave] did: the remains, and the players ranked by damage (the first `count` may take the reward). */
    public class Left(public val remains: Npc, public val ranked: List<Player>, public val rewarded: List<Player>)

    /** The toolkit's startup (BossSpecEngineScript): counts the damage on every boss whose spec has the section. */
    internal fun start(script: ScriptContext, specs: List<BossSpec>) {
        rewards.clear()
        tallies.clear()
        shares.clear()
        val byName = npcTypes.values.associateBy { it.internalName }
        for (spec in specs) {
            val reward = spec.topDamageReward ?: continue
            val remains = byName[reward.remains] ?: throw BossSpecException("boss spec ${spec.key}: top_damage_reward.remains '${reward.remains}' is no npc")
            for (name in spec.npc.fought) {
                rewards[name] = Reward(reward, remains)
                toolkitHooks.register(name, "top_damage:${spec.key}") {
                    if (!hit.isFromPlayer || hit.damage <= 0) return@register
                    hit.resolvePlayerSource(players)?.let { add(npc, it, hit.damage) }
                }
            }
        }
        if (rewards.isNotEmpty()) script.onPlayerLogout { forget(player) }
    }

    /** Counts [damage] by [player] on [boss]. */
    public fun add(boss: Npc, player: Player, damage: Int) {
        tallies.getOrPut(boss) { LinkedHashMap() }.merge(player, damage, Int::plus)
    }

    /** [player]'s damage on [boss] so far. */
    public fun damage(boss: Npc, player: Player): Int = tallies[boss]?.get(player) ?: 0

    /** Who dealt [boss] damage, the most first (ties: who hit him first). */
    public fun ranked(boss: Npc): List<Player> =
        tallies[boss]?.entries.orEmpty().sortedByDescending { it.value }.map { it.key }

    /**
     * [boss] leaves: his remains stand at [at] for the spec's ticks, the top players may take their reward, and his
     * count starts again. Null when his spec has no `[top_damage_reward]`.
     */
    public fun leave(boss: Npc, at: CoordGrid = boss.coords): Left? {
        val reward = rewards[boss.type.internalName ?: return null] ?: return null
        val ranked = ranked(boss)
        tallies.remove(boss)
        shares.keys.removeIf { !it.isSlotAssigned }
        val remains = Npc(reward.remains, at)
        npcRepo.add(remains, reward.spec.ticks)
        val rewarded = ranked.take(reward.spec.count)
        shares[remains] = Collections.newSetFromMap(IdentityHashMap<Player, Boolean>()).apply { addAll(rewarded) }
        return Left(remains, ranked, rewarded)
    }

    /** `true` if [player] may still take [remains]' reward. */
    public fun mayTake(remains: Npc, player: Player): Boolean = shares[remains]?.contains(player) == true

    /** Takes [player]'s share of [remains]' reward: `true` once, if he had one. */
    public fun take(remains: Npc, player: Player): Boolean = shares[remains]?.remove(player) == true

    private fun forget(player: Player) {
        for (tally in tallies.values) tally.remove(player)
        for (share in shares.values) share.remove(player)
    }
}
