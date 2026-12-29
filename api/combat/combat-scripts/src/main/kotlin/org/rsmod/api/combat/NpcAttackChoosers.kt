package org.rsmod.api.combat

import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hook.StartupHooks
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType

/** One npc attack, picked per attack by a [NpcAttackChoosers] chooser. */
public sealed interface NpcAttackChoice {
    /**
     * The npc's normal melee attack. [speed]: the ticks to his next attack; null (as before): his npc's attack rate
     * (the cache's `attackrate`).
     */
    public data class Melee(val speed: Int? = null) : NpcAttackChoice

    /** The same attack from further away than [NpcAttackChoosers.meleeReach]: the chooser has checked how far. */
    public data object LongMelee : NpcAttackChoice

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
     * npc's next attack waits [speed] ticks. It counts as an attack for retaliation/aggression; with
     * [retaliate] false the player isn't set to retaliate (an npc that only walks up, Vorkath's spawn).
     */
    public class Special(
        public val speed: Int,
        public val retaliate: Boolean = true,
        public val action: (Npc, Player) -> Unit,
    ) : NpcAttackChoice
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
    // StartupHooks, not a plain map: each test world starts empty and gets only its own scripts'
    // choosers, and the booted test server's come back (rsmod-backlog#1638). A later
    // registration for the same npc wins, as a map's replace did.
    private val choosers = StartupHooks<Pair<String, (Npc, Player) -> NpcAttackChoice?>>()
    private val diagonalMelee = StartupHooks<String>()

    public fun register(npc: String, chooser: (npc: Npc, target: Player) -> NpcAttackChoice?) {
        choosers += npc to chooser
    }

    private fun chooserOf(name: String?): ((Npc, Player) -> NpcAttackChoice?)? =
        if (name == null) null else choosers.lastOrNull { it.first == name }?.second

    /**
     * Opt-in per npc (by internal name): [npc]'s melee also reaches a player diagonally beside its footprint (Vorkath,
     * Wiki: "standing next to it, including diagonally across"). Every other npc keeps the default of [meleeReach].
     */
    public fun reachDiagonally(npc: String) {
        diagonalMelee += npc
    }

    /**
     * Whether [target] stands in [npc]'s melee reach: a tile next to its footprint, not diagonal
     * (npc melee), unless the npc is opted in by [reachDiagonally]. Choosers use it to decide melee; melee out of
     * reach is not swung.
     */
    public fun meleeReach(npc: Npc, target: Player): Boolean {
        if (npc.coords.level != target.coords.level) return false
        val (dx, dz) = apart(npc, target)
        return dx + dz == 1 || (dx == 1 && dz == 1 && npc.type.internalName in diagonalMelee)
    }

    /** How many tiles [target] is from the nearest tile of [npc], diagonals as one (1 = beside him); on the same level. */
    public fun tilesApart(npc: Npc, target: Player): Int = apart(npc, target).let { (dx, dz) -> maxOf(dx, dz) }

    private fun apart(npc: Npc, target: Player): Pair<Int, Int> {
        val size = npc.visType.size
        val dx = maxOf(npc.coords.x - target.coords.x, target.coords.x - (npc.coords.x + size - 1), 0)
        val dz = maxOf(npc.coords.z - target.coords.z, target.coords.z - (npc.coords.z + size - 1), 0)
        return dx to dz
    }

    /** Whether content picks [npc]'s attacks. */
    internal fun has(npc: Npc): Boolean = chooserOf(npc.type.internalName) != null

    internal fun choose(npc: Npc, target: Player): NpcAttackChoice? {
        return chooserOf(npc.type.internalName)?.invoke(npc, target)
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
