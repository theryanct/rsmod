package org.rsmod.content.bosses.thermy

import jakarta.inject.Inject
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Thermonuclear smoke devil's hook `thermy_smoke` (specs/thermonuclear_smoke_devil.toml). His lair is smoky (Wiki
 * "Smoke Devil Dungeon", "Thermonuclear smoke devil/Strategies"): every [SMOKE_TICKS] a player inside without a
 * facemask, gas mask or Slayer helmet takes [SMOKE_DAMAGE] typeless damage, never below 1 Hitpoint, and coughs
 * ("Wheeze!" when it leaves him at 1). The numbers are the Smoke Dungeon's (the spec's [estimates]).
 *
 * Driven by his own AI timer, started each time he appears (BossArenas.onSpawn: the arena spawns him when a player
 * enters, and again after every respawn), so it only ticks while he is out.
 */
public class ThermyScript @Inject constructor(private val players: PlayerList) : PluginScript() {
    private lateinit var spec: BossSpec

    override fun ScriptContext.startup() {
        spec = BossSpecLoader.loadAll().first { it.key == KEY }
        BossArenas.onSpawn(KEY) { npc -> npc.aiTimer(SMOKE_TICKS) }
        onAiTimer(ThermyNpcs.boss) { smoke(npc) }
    }

    private fun smoke(npc: Npc) {
        if (npc.hitpoints <= 0) return
        for (player in players) {
            if (!inLair(player) || masked(player)) continue
            val damage = minOf(SMOKE_DAMAGE, player.hitpoints - 1)
            if (damage <= 0) continue
            player.queueHit(delay = 0, type = HitType.Typeless, damage = damage)
            player.say(if (player.hitpoints - damage <= 1) "Wheeze!" else "Cough!")
        }
    }

    private fun inLair(player: Player): Boolean {
        val sw = spec.arena.southWest ?: return false
        val ne = spec.arena.northEast ?: return false
        val c = player.coords
        return c.level == sw.level && c.x in sw.x..ne.x && c.z in sw.z..ne.z
    }

    private fun masked(player: Player): Boolean = player.worn.objs.any { obj -> obj != null && obj.id in MASKS }

    public companion object {
        public const val KEY: String = "thermonuclear_smoke_devil"
        private val ESTIMATES: Map<String, Any> by lazy { BossSpecLoader.loadAll().first { it.key == KEY }.estimates }
        /** The spec's [estimates] smoke_ticks and smoke_damage. */
        public val SMOKE_TICKS: Int by lazy { (ESTIMATES.getValue("smoke_ticks") as Number).toInt() }
        public val SMOKE_DAMAGE: Int by lazy { (ESTIMATES.getValue("smoke_damage") as Number).toInt() }

        private val MASKS: Set<Int> by lazy {
            ThermyObjs.masks.map { it.id }.toSet()
        }
    }
}

internal object ThermyNpcs : NpcReferences() {
    val boss = find("smoke_devil_boss")
}

/** Wiki: a facemask, a gas mask or any Slayer helmet keeps the smoke out. */
internal object ThermyObjs : ObjReferences() {
    val masks =
        listOf(
            "slayer_facemask", "gasmask", "slayer_helm", "slayer_helm_i", "slayer_helm_black", "slayer_helm_i_black",
            "slayer_helm_green", "slayer_helm_i_green", "slayer_helm_red", "slayer_helm_i_red", "slayer_helm_purple",
            "slayer_helm_i_purple", "slayer_helm_turquoise", "slayer_helm_i_turquoise", "slayer_helm_hydra",
            "slayer_helm_i_hydra", "slayer_helm_twisted", "slayer_helm_i_twisted", "slayer_helm_jad", "slayer_helm_i_jad",
            "slayer_helm_verzik", "slayer_helm_i_verzik", "slayer_helm_zuk", "slayer_helm_i_zuk", "slayer_helm_araxyte",
            "slayer_helm_i_araxyte", "slayer_helm_hooded", "slayer_helm_i_hooded",
        ).map { find(it) }
}
