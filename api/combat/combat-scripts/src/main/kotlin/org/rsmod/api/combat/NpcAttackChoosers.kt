package org.rsmod.api.combat

import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType

/** One npc attack, picked per attack by a [NpcAttackChoosers] chooser. */
public sealed interface NpcAttackChoice {
    /** The npc's normal melee attack. */
    public data object Melee : NpcAttackChoice

    /**
     * A ranged attack: a ranged accuracy roll, the npc's attack anim and an arrow projectile unless
     * overridden ([anim], [impact] on the target, [travel] for the projectile gfx, [projectile] =
     * false for none).
     */
    public data class Ranged(
        val maxHit: Int,
        val speed: Int,
        val anim: SeqType? = null,
        val impact: SpotanimType? = null,
        val projectile: Boolean = true,
        val travel: SpotanimType? = null,
    ) : NpcAttackChoice

    /** A magic attack: a spell projectile and a magic accuracy roll. */
    /** A magic attack; [anim], [impact] and [travel] override the defaults like [Ranged]'s. */
    public data class Magic(
        val maxHit: Int,
        val speed: Int,
        val anim: SeqType? = null,
        val impact: SpotanimType? = null,
        val travel: SpotanimType? = null,
    ) : NpcAttackChoice

    /**
     * A scripted attack instead of a normal one (e.g. Sarachnis's web): [action] runs now and the
     * npc's next attack waits [speed] ticks. It counts as an attack for retaliation/aggression.
     */
    public class Special(public val speed: Int, public val action: (Npc, Player) -> Unit) : NpcAttackChoice
}

/**
 * Hybrid npc attackers (melee + ranged/magic) that pick their style per attack, e.g. Obor (Wiki:
 * by distance and the player's protection prayer). Content registers a chooser by npc internal
 * name (re-registering replaces: scripts start once per boot, tests reboot); `NvPCombatScript` asks it before the ranged/magic table and melee. A chooser returning
 * `null` falls through to the npc's normal attack.
 *
 * The npc must also be listed in `npc_hybrid.tsv` (its attack range), so it fights through ap and
 * can attack from a distance; a chooser may shrink the live interaction's `apRange` to make the
 * npc walk in (e.g. to melee).
 */
public object NpcAttackChoosers {
    private val choosers = HashMap<String, (Npc, Player) -> NpcAttackChoice?>()

    /** Choosers asked only when the npc can attack (see [register]). */
    private val onlyWhenReady = HashSet<String>()

    /**
     * Registers [npc]'s chooser. It is asked every tick of the combat op (stateless choosers set
     * their reach there, Obor). [onlyWhenReady]: asked only when the npc's attack delay is up, for
     * a chooser whose every call spends state (Zulrah's rotation).
     */
    public fun register(
        npc: String,
        onlyWhenReady: Boolean = false,
        chooser: (npc: Npc, target: Player) -> NpcAttackChoice?,
    ) {
        choosers[npc] = chooser
        if (onlyWhenReady) this.onlyWhenReady += npc else this.onlyWhenReady -= npc
    }

    /**
     * Whether [target] stands in [npc]'s melee reach: a tile next to its footprint, not diagonal
     * (npc melee). Choosers use it to decide melee; melee out of reach is not swung.
     */
    public fun meleeReach(npc: Npc, target: Player): Boolean {
        val size = npc.visType.size
        val dx = maxOf(npc.coords.x - target.coords.x, target.coords.x - (npc.coords.x + size - 1), 0)
        val dz = maxOf(npc.coords.z - target.coords.z, target.coords.z - (npc.coords.z + size - 1), 0)
        return npc.coords.level == target.coords.level && dx + dz == 1
    }

    /** Whether [npc]'s chooser is asked only when it can attack. */
    internal fun onlyWhenReady(npc: Npc): Boolean = npc.type.internalName?.let { it in onlyWhenReady } == true

    internal fun choose(npc: Npc, target: Player): NpcAttackChoice? {
        val name = npc.type.internalName ?: return null
        return choosers[name]?.invoke(npc, target)
    }
}

/** `npc_hybrid.tsv`: `hybrid <npc> <attack range>` (person keys; e.g. Obor's ranged reach). */
internal object NpcHybridData {
    class Row(val npc: String, val range: Int)

    val rows: List<Row> by lazy {
        val input =
            checkNotNull(NpcHybridData::class.java.getResourceAsStream("npc_hybrid.tsv")) {
                "npc_hybrid.tsv not found"
            }
        input.bufferedReader().use { it.readLines() }
            .filter { it.startsWith("hybrid\t") }
            .map { line ->
                val p = line.split('\t')
                Row(p[1], p[2].toInt())
            }
    }
}

internal object NpcHybridNpcs : NpcReferences() {
    val byName: Map<String, NpcType> = NpcHybridData.rows.associate { it.npc to find(it.npc) }
}

/** Gives hybrid attackers their ranged reach (see [NpcAttackChoosers]). */
internal object NpcHybridEditor : NpcEditor() {
    init {
        for (row in NpcHybridData.rows) {
            edit(NpcHybridNpcs.byName.getValue(row.npc)) { attackRange = row.range }
        }
    }
}
