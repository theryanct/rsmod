package org.rsmod.content.areas.misc.worldspawns

import jakarta.inject.Inject
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.spotanims
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.freeze.stun
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.hit.takeStandardHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.random.GameRandom
import org.rsmod.api.registry.npc.NpcRegistry
import org.rsmod.api.script.onEvent
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Wall beasts (Wiki, Lumbridge Swamp Caves): the world spawns the hole in the wall
 * (`swamp_wallbeast`); a player who stops on a tile in front of it is grabbed. Without a spiny
 * helmet or Slayer helmet he is "grabbed and hurt without a chance to retaliate" (Wiki max hit 18);
 * with one, "Your helmet repels the wall beast!" and the hole becomes the wall beast
 * (`swamp_wallbeast_combat`, max hit 4), which fights from its wall tile. The run trick (passing the
 * tile mid-run) dodges it, since only where you stand at the end of a tick counts.
 * Authored (not Wiki): the grab and stun messages, the 3-tick stun, the 8-tick regrab cooldown and
 * the beast's 200-tick stay before it sinks back into the hole.
 */
class WallBeasts
@Inject
constructor(
    private val players: PlayerList,
    private val npcRegistry: NpcRegistry,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val collision: CollisionFlagMap,
    private val launcher: ProtectedAccessLauncher,
    private val aiInteractions: AiPlayerInteractions,
    private val random: GameRandom,
    private val clock: MapClock,
) : PluginScript() {
    /** Hole tile -> the walkable tiles beside it (computed on first use, once the map is loaded). */
    private val fronts = HashMap<CoordGrid, List<CoordGrid>>()
    private val cooldown = HashMap<Int, Int>()

    override fun ScriptContext.startup() {
        onEvent<GameLifecycle.LateCycle> { tick() }
    }

    private fun tick() {
        for (player in players) {
            val here = player.coords
            if (here.level != 0 || here.x !in CAVES_X || here.z !in CAVES_Z) continue
            if ((cooldown[player.uid.packed] ?: 0) > clock.cycle) continue
            val hole = HOLES.firstOrNull { here in frontsOf(it) } ?: continue
            val npc = npcRegistry.findAll(hole).firstOrNull { it.id == WallBeastNpcs.hole.id && it.visType.id == WallBeastNpcs.hole.id } ?: continue
            cooldown[player.uid.packed] = clock.cycle + REGRAB_TICKS
            if (hasHelmet(player)) emerge(npc, player) else grab(npc, player)
        }
    }

    /** Cached once non-empty: an unloaded zone reads fully blocked (-1) and must not stick. */
    private fun frontsOf(hole: CoordGrid): List<CoordGrid> {
        fronts[hole]?.let { return it }
        val open =
            listOf(hole.translate(0, 1), hole.translate(0, -1), hole.translate(1, 0), hole.translate(-1, 0))
                .filter { collision[it.x, it.z, it.level] and CollisionFlag.BLOCK_WALK == 0 }
        if (open.isNotEmpty()) fronts[hole] = open
        return open
    }

    private fun hasHelmet(player: Player): Boolean {
        val hat = player.worn[Wearpos.Hat.slot]?.let { objTypes[it] } ?: return false
        return hat.internalName == SPINY_HELMET ||
            hat.param(params.slayer_helm) != 0 ||
            hat.param(params.slayer_helm_imbued) != 0
    }

    private fun grab(npc: Npc, player: Player) {
        npc.facePlayer(player)
        player.mes("A giant hand appears and grabs your head.")
        val damage = random.of(1, GRAB_MAX_HIT)
        val stunned =
            launcher.launch(player) {
                // Applied now: a queued hit would wait out the stun's delay below and land after it.
                takeStandardHit(HitType.Typeless, damage, source = npc)
                spotanim(spotanims.stunned, height = 100)
                mes("You have been stunned!")
                // Wiki: "without a chance to retaliate": a stun (Auto Retaliate reads it; rsmod-backlog#1399).
                player.stun(STUN_TICKS)
                delay(STUN_TICKS)
            }
        // A busy player (mid-script) can't be stunned: the hit still lands, queued, as before.
        if (!stunned) player.queueHit(npc, 1, HitType.Typeless, damage)
    }

    private fun emerge(npc: Npc, player: Player) {
        player.mes("Your helmet repels the wall beast!")
        npc.transmog(npcTypes[WallBeastNpcs.beast], BEAST_TICKS)
        npc.opPlayer2(player, aiInteractions)
    }

    private companion object {
        const val SPINY_HELMET = "wallbeast_spike_helmet"
        const val GRAB_MAX_HIT = 18
        const val STUN_TICKS = 3
        const val REGRAB_TICKS = 8
        const val BEAST_TICKS = 200

        /** Lumbridge Swamp Caves (map squares 49_149 and 50_149). */
        val CAVES_X = 3136..3263
        val CAVES_Z = 9536..9599

        /** The holes' wall tiles: the Wiki spawn pins (npcs_members.toml). */
        val HOLES =
            listOf(
                CoordGrid(0, 49, 149, 25, 11),
                CoordGrid(0, 49, 149, 26, 38),
                CoordGrid(0, 49, 149, 28, 20),
                CoordGrid(0, 49, 149, 62, 18),
                CoordGrid(0, 49, 149, 62, 36),
                CoordGrid(0, 50, 149, 15, 24),
                CoordGrid(0, 50, 149, 16, 52),
            )
    }
}

internal object WallBeastNpcs : org.rsmod.api.type.refs.npc.NpcReferences() {
    val hole = find("swamp_wallbeast")
    val beast = find("swamp_wallbeast_combat")
}
