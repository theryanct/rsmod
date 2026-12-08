package org.rsmod.content.bosses.gwd

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.random.GameRandom
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.content.bosses.toolkit.BossRoom
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The God Wars generals' hooks (specs/<key>.toml: stats, melee, drops, KC, arena). Each built
 * general is one [General] in [GENERALS]; the shared mechanics (Wiki General Graardor, Commander
 * Zilyana and their /Strategies pages):
 * - Out of melee range the general walks in. In melee range [General.roomOneIn] of the attacks
 *   are the room attack, which hits every player in the chamber with its own accuracy roll per
 *   player (Graardor's ranged slam 15-35, Zilyana's magic 10-20); the matching protection prayer
 *   blocks it. The rest are the general's melee.
 * - The bodyguards (world spawns in gwd/spawns.toml) attack the last player to hit the general.
 * - The chamber reset (empty room: spec `reset`) heals them and puts them back on their spawns.
 */
public class GodWarsGeneralsScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val npcList: NpcList,
    private val collision: CollisionFlagMap,
    private val accuracy: AccuracyFormulae,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    override fun ScriptContext.startup() {
        for (general in GENERALS) {
            NpcAttackChoosers.register(general.npc) { npc, target -> choose(general, npc, target) }
            BossHitHooks.register(general.npc, "gwd:bodyguards") {
                if (hit.isFromPlayer) hit.resolvePlayerSource(players)?.let { rally(general, npc, it) }
            }
            BossArenas.onReset(general.key) { resetBodyguards(general) }
        }
    }

    private fun choose(general: General, npc: Npc, target: Player): NpcAttackChoice? {
        if (!BossArenas.isBoss(npc)) return null
        if (!NpcAttackChoosers.meleeReach(npc, target)) return NpcAttackChoice.Melee
        val room = GodWarsFight.forceRoom ?: (random.of(general.roomOneIn) == 0)
        if (!room) return NpcAttackChoice.Melee
        return NpcAttackChoice.Special(general.speed) { boss, _ -> roomAttack(general, boss) }
    }

    /** Every player in the general's chamber, rolled one by one. */
    private fun roomAttack(general: General, boss: Npc) {
        val attack = general.room
        boss.anim(attack.anim)
        val spot = attack.spotanim
        for (player in BossRoom.players(general.key, players)) {
            val hit =
                when (attack.type) {
                    HitType.Magic -> accuracy.rollMagicAccuracy(boss, player, random)
                    else -> accuracy.rollRangedAccuracy(boss, player, random)
                }
            val damage = if (hit) random.of(attack.min, attack.max) else 0
            spot?.let { player.spotanim(it, delay = 0) }
            player.queueHit(boss, ROOM_HIT_DELAY, attack.type, damage)
            GodWarsFight.roomHits++
        }
    }

    private fun rally(general: General, boss: Npc, attacker: Player) {
        for (guard in npcList) {
            if (guard.type.internalName !in general.bodyguards.keys || guard.hitpoints <= 0) continue
            if (guard.coords.level != boss.coords.level || guard.coords.chebyshevDistance(boss.coords) > ROOM_RADIUS) continue
            guard.opPlayer2(attacker, aiInteractions)
        }
    }

    private fun resetBodyguards(general: General) {
        for (guard in npcList) {
            val home = general.bodyguards[guard.type.internalName] ?: continue
            if (guard.hitpoints <= 0 || guard.coords.level != home.level) continue
            if (guard.coords.chebyshevDistance(home) > ROOM_RADIUS) continue
            guard.hitpoints = guard.baseHitpointsLvl
            guard.resetMode()
            guard.telejump(collision, home)
        }
    }

    /** A general's room attack: [type] damage [min]..[max] (equal chance) on an accurate roll. */
    internal class RoomAttack(val type: HitType, val min: Int, val max: Int, val anim: SeqType, val spotanim: SpotanimType? = null)

    /** One built general: spec [key], npc [npc], its room attack and bodyguards (Wiki spawns). */
    internal class General(
        val key: String,
        val npc: String,
        val speed: Int,
        val roomOneIn: Int,
        val room: RoomAttack,
        val bodyguards: Map<String, CoordGrid>,
    )

    internal companion object {
        /** Authored (not Wiki): the hits land the tick after the attack. */
        const val ROOM_HIT_DELAY = 1
        /** Covers a chamber from any spot in it. */
        const val ROOM_RADIUS = 24

        val GENERALS =
            listOf(
                // Wiki: speed 6; a third of his attacks in melee range are the slam, 15-35 to
                // everyone in the room (equal chance).
                General(
                    key = "general_graardor",
                    npc = "godwars_bandos_avatar",
                    speed = 6,
                    roomOneIn = 3,
                    room = RoomAttack(HitType.Ranged, 15, 35, anim = GodWarsSeqs.bandos_ranged),
                    bodyguards =
                        mapOf(
                            "godwars_sergeant_goblin1" to CoordGrid(2866, 5358, 2),
                            "godwars_sergeant_goblin2" to CoordGrid(2872, 5352, 2),
                            "godwars_sergeant_goblin3" to CoordGrid(2868, 5362, 2),
                        ),
                ),
                // Wiki: speed 2; magic only at melee distance, 10-20 on a hit (Mod Ash), and it
                // reaches players who never attacked her. Authored (not Wiki): half her attacks in
                // reach are magic (the Wiki gives no split). Bodyguards: Bree at the Wiki pin;
                // Starlight and Growler authored (their Wiki pins are Nex's prison copies).
                General(
                    key = "commander_zilyana",
                    npc = "godwars_saradomin_avatar",
                    speed = 2,
                    roomOneIn = 2,
                    room =
                        RoomAttack(
                            HitType.Magic,
                            10,
                            20,
                            anim = GodWarsSeqs.saradomin_magic,
                            spotanim = GodWarsSpots.saradomin_magic,
                        ),
                    bodyguards =
                        mapOf(
                            "godwars_saradomin_unicorn" to CoordGrid(2893, 5262, 0),
                            "godwars_saradomin_lion" to CoordGrid(2902, 5262, 0),
                            "godwars_saradomin_centaur" to CoordGrid(2902, 5274, 0),
                        ),
                ),
            )
    }
}

/** Test seam: players the generals' room attacks have rolled against. */
public object GodWarsFight {
    @Volatile public var roomHits: Int = 0
    /** Tests: true = always the room attack in reach, false = never; null = the Wiki odds. */
    @Volatile public var forceRoom: Boolean? = null

    public fun reset() {
        roomHits = 0
        forceRoom = null
    }
}

internal object GodWarsSeqs : SeqReferences() {
    val bandos_ranged = find("godwars_bandos_ranged")
    val saradomin_magic = find("godwars_saradomin_magic_attack")
}

internal object GodWarsSpots : SpotanimReferences() {
    val saradomin_magic = find("godwars_saradomin_magic_attack_spotanim")
}

/** The generals and their bodyguards in their chambers (gwd/spawns.toml). */
object GodWarsGeneralSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<GodWarsGeneralSpawns>("spawns.toml")
    }
}
