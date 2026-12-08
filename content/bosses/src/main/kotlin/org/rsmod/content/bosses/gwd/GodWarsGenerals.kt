package org.rsmod.content.bosses.gwd

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.hit.modifier.NoopPlayerHitModifier
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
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
 *   are the general's second attack, rolled for accuracy per player; the matching protection
 *   prayer blocks it. Graardor's ranged slam (15-35) and Zilyana's magic (10-20) hit every player
 *   in the chamber; K'ril's magic (10-30) hits only his target. The rest are the general's melee.
 * - K'ril's prayer smash ([Smash]): 1 in 9 of his melee attacks on a target praying Protect from
 *   Melee; "YARRRRRRR!", 35-49 through the prayer, and half the target's prayer points drained.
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
        if (room) return NpcAttackChoice.Special(general.speed) { boss, player -> roomAttack(general, boss, player) }
        val smash = general.smash ?: return NpcAttackChoice.Melee
        if (target.vars[varbits.protect_from_melee] != 1) return NpcAttackChoice.Melee
        if (!(GodWarsFight.forceSmash ?: (random.of(smash.oneIn) == 0))) return NpcAttackChoice.Melee
        return NpcAttackChoice.Special(general.speed) { boss, player -> smash(smash, boss, player) }
    }

    /** K'ril's prayer smash: always 35-49 through Protect from Melee, half the prayer drained. */
    private fun smash(smash: Smash, boss: Npc, target: Player) {
        boss.say(smash.shout)
        boss.anim(smash.anim)
        target.queueHit(boss, ROOM_HIT_DELAY, HitType.Melee, random.of(smash.min, smash.max), modifier = NoopPlayerHitModifier)
        val drain = target.prayerLvl / 2
        if (drain > 0) target.statSub(stats.prayer, drain, percent = 0)
        GodWarsFight.smashes++
    }

    /** Every player in the general's chamber (or only [target]), rolled one by one. */
    private fun roomAttack(general: General, boss: Npc, target: Player) {
        val attack = general.room
        boss.anim(attack.anim)
        val spot = attack.spotanim
        val victims = if (attack.wholeRoom) BossRoom.players(general.key, players) else listOf(target)
        for (player in victims) {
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
    internal class RoomAttack(
        val type: HitType,
        val min: Int,
        val max: Int,
        val anim: SeqType,
        val spotanim: SpotanimType? = null,
        /** False: only the general's target (K'ril). */
        val wholeRoom: Boolean = true,
    )

    /** A prayer-piercing melee special on a target praying Protect from Melee (K'ril). */
    internal class Smash(val oneIn: Int, val min: Int, val max: Int, val anim: SeqType, val shout: String)

    /** One built general: spec [key], npc [npc], its room attack and bodyguards (Wiki spawns). */
    internal class General(
        val key: String,
        val npc: String,
        val speed: Int,
        val roomOneIn: Int,
        val room: RoomAttack,
        val bodyguards: Map<String, CoordGrid>,
        val smash: Smash? = null,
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
                // Wiki: speed 6; melee 2/3, magic 1/3 (10-30 on a hit, Mod Ash; "a magical shock
                // wave at his target": single target). Prayer smash 1/9 of melee vs Protect from
                // Melee, 35-49, half the prayer drained, "YARRRRRRR!". Bodyguards at the Wiki pins
                // (GWD map; the Zamorak chamber is level 2).
                General(
                    key = "kril_tsutsaroth",
                    npc = "godwars_zamorak_avatar",
                    speed = 6,
                    roomOneIn = 3,
                    room =
                        RoomAttack(
                            HitType.Magic,
                            10,
                            30,
                            anim = GodWarsSeqs.zamorak_magic,
                            spotanim = GodWarsSpots.zamorak_magic,
                            wholeRoom = false,
                        ),
                    bodyguards =
                        mapOf(
                            "godwars_ancient_greater_demon" to CoordGrid(2932, 5328, 2),
                            "godwars_ancient_lesser_demon" to CoordGrid(2919, 5327, 2),
                            "godwars_ancient_black_demon" to CoordGrid(2921, 5319, 2),
                        ),
                    smash = Smash(oneIn = 9, min = 35, max = 49, anim = GodWarsSeqs.zamorak_attack, shout = "YARRRRRRR!"),
                ),
            )
    }
}

/** Test seam: players the generals' room attacks have rolled against. */
public object GodWarsFight {
    @Volatile public var roomHits: Int = 0
    /** Tests: true = always the room attack in reach, false = never; null = the Wiki odds. */
    @Volatile public var forceRoom: Boolean? = null
    /** K'ril's prayer smashes so far. */
    @Volatile public var smashes: Int = 0
    /** Tests: true = always smash a Protect from Melee target, false = never; null = 1 in 9. */
    @Volatile public var forceSmash: Boolean? = null

    public fun reset() {
        roomHits = 0
        forceRoom = null
        smashes = 0
        forceSmash = null
    }
}

internal object GodWarsSeqs : SeqReferences() {
    val bandos_ranged = find("godwars_bandos_ranged")
    val saradomin_magic = find("godwars_saradomin_magic_attack")
    val zamorak_magic = find("godwars_zamorak_magic_attack")
    val zamorak_attack = find("godwars_zamorak_attack")
}

internal object GodWarsSpots : SpotanimReferences() {
    val saradomin_magic = find("godwars_saradomin_magic_attack_spotanim")
    val zamorak_magic = find("godwars_zamorak_magic_attack_spotanim")
}

/** The generals and their bodyguards in their chambers (gwd/spawns.toml). */
object GodWarsGeneralSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<GodWarsGeneralSpawns>("spawns.toml")
    }
}
