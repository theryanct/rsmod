package org.rsmod.content.bosses.kraken

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.modifier.NoopPlayerHitModifier
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.content.bosses.toolkit.BossRoom
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Kraken (Wiki "Kraken", "/Strategies", "Enormous Tentacle", "Kraken Cove"): a world boss in
 * its room off Kraken Cove.
 *
 * - The cove: the cave entrance south-west of the Piscatoris Fishing Colony and its exit; the boss
 *   room's crevice (Enter; "Private" is free and uses the same room: no instances, no 25,000 coin
 *   fee, manager 12-08; Peek counts the players inside) and the room's exit crevice.
 * - No Slayer task needed (Ryan's per-visit rule; the 87 Slayer level stays, from the npcs'
 *   slayer_req); kills still count for a cave kraken task.
 * - Disturbing (attacking) one of the four small whirlpools raises an Enormous Tentacle. The big
 *   whirlpool ignores a disturbance ("will not produce a response": the hit does nothing) until all
 *   four tentacles are up; then the Kraken emerges. A fishing explosive used on the big whirlpool
 *   raises all five at once.
 * - Both attack with typeless magic: a magic accuracy roll, damage through Protect from Magic,
 *   landing at once (Wiki: "damage will be inflicted before the projectile reaches the player").
 *   Kraken max 28, tentacles 2, every 4 ticks.
 * - Ranged hits on the Kraken land at 1/7 damage, at least 1 (Mod Ash). Melee can't reach: every
 *   tile around the pools is water.
 * - The tentacles keep fighting after the Kraken dies; each one, and the Kraken, goes back under
 *   when it dies. Leaving the room (reset `on_leave`) sends everything back under at full health.
 */
public class KrakenScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcTypes: NpcTypeList,
    private val npcList: NpcList,
    private val players: PlayerList,
    private val death: NpcDeath,
    private val accuracy: AccuracyFormulae,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(KrakenLocs.cove_entrance) { telejump(COVE_INSIDE) }
        onOpLoc1(KrakenLocs.cove_exit) { telejump(COVE_OUTSIDE) }
        onOpLoc1(KrakenLocs.crevice) { telejump(ROOM_INSIDE) }
        onOpLoc2(KrakenLocs.crevice) { telejump(ROOM_INSIDE) }
        onOpLoc3(KrakenLocs.crevice) { peek() }
        onOpLoc1(KrakenLocs.crevice_exit) { telejump(ROOM_OUTSIDE) }

        // Hit events key on the visible form, so these fire only while dormant: the disturbing hit
        // never lands on the whirlpool itself (it would kill a low-hp whirlpool before it rises).
        onModifyNpcHit(KrakenNpcs.tentacle_whirlpool) { hit.damage = 0 }
        onNpcHit(KrakenNpcs.tentacle_whirlpool) {
            if (hit.isFromPlayer) emerge(npc, KrakenNpcs.tentacle, hit.resolvePlayerSource(players))
        }
        onModifyNpcHit(KrakenNpcs.whirlpool) { hit.damage = 0 }
        // The toolkit owns the big whirlpool's hit event (BossDef npc): add to it.
        BossHitHooks.register(WHIRLPOOL, KEY) {
            if (hit.isFromPlayer && allTentaclesUp()) emerge(npc, KrakenNpcs.kraken, hit.resolvePlayerSource(players))
        }
        onModifyNpcHit(KrakenNpcs.kraken) {
            // Mod Ash: "If you rolled 0 damage, it stays as 0. If you rolled >=1 damage, it's
            // divided by 7, with a floor of 1."
            if (hit.type == HitType.Ranged && hit.damage >= 1) hit.damage = maxOf(1, hit.damage / RANGED_DIVISOR)
        }
        onOpNpcU(KrakenNpcs.whirlpool, KrakenObjs.fishing_explosive) { explode(it.npc) }

        for (name in listOf(WHIRLPOOL, TENTACLE_WHIRLPOOL)) {
            NpcAttackChoosers.register(name) { npc, target -> choose(npc, target) }
        }
        onNpcQueue(KrakenNpcs.kraken, queues.death) {
            death.deathWithDrops(this)
            submerge(npc)
        }
        onNpcQueue(KrakenNpcs.tentacle, queues.death) {
            death.deathWithDrops(this)
            submerge(npc)
        }
        BossArenas.onReset(KEY) { roomNpcs().forEach { submerge(it) } }
    }

    private fun ProtectedAccess.peek() {
        val count = BossRoom.players(KEY, players).size
        // Authored (not Wiki): the Wiki gives no line for the peek.
        mes(if (count == 1) "There is 1 adventurer in the cave." else "There are $count adventurers in the cave.")
    }

    /** The five whirlpools of the room (whatever form they are in). */
    private fun roomNpcs(): List<Npc> =
        npcList.filter {
            val base = it.type.internalName
            (base == WHIRLPOOL || base == TENTACLE_WHIRLPOOL) &&
                it.coords.level == ROOM_CENTRE.level && it.coords.chebyshevDistance(ROOM_CENTRE) <= ROOM_RADIUS
        }

    private fun tentacles(): List<Npc> = roomNpcs().filter { it.type.internalName == TENTACLE_WHIRLPOOL }

    private fun allTentaclesUp(): Boolean {
        val all = tentacles()
        return all.size >= TENTACLES && all.all { it.transmog != null }
    }

    /** Raises [npc] as [form] (full health of that form) and turns it on [attacker]. */
    private fun emerge(npc: Npc, form: NpcType, attacker: Player?) {
        if (npc.transmog != null || npc.hitpoints <= 0) return
        val type = npcTypes[form]
        npc.transmog(type, Int.MAX_VALUE)
        npc.copyStats(type)
        npc.hitpoints = npc.baseHitpointsLvl
        npc.anim(KrakenSeqs.arise)
        KrakenFight.emerged++
        attacker?.let { npc.opPlayer2(it, aiInteractions) }
    }

    /** Back under as its whirlpool, at full health. */
    private fun submerge(npc: Npc) {
        if (npc.transmog != null) {
            npc.resetTransmog()
            npc.copyStats(npc.type)
        }
        npc.hitpoints = npc.baseHitpointsLvl
    }

    private fun ProtectedAccess.explode(whirlpool: Npc) {
        if (whirlpool.transmog != null) return
        if (invDel(inv, KrakenObjs.fishing_explosive, 1).failure) return
        // Wiki (Fishing explosive): it "will cause the Kraken and all four tentacles to emerge".
        for (tentacle in tentacles()) emerge(tentacle, KrakenNpcs.tentacle, player)
        emerge(whirlpool, KrakenNpcs.kraken, player)
    }

    private fun choose(npc: Npc, target: Player): NpcAttackChoice {
        // A dormant whirlpool never attacks (it rises when disturbed): drop the fight.
        if (npc.transmog == null) return NpcAttackChoice.Special(ATTACK_SPEED) { pool, _ -> pool.resetMode() }
        val max = if (npc.type.internalName == WHIRLPOOL) KRAKEN_MAX else TENTACLE_MAX
        return NpcAttackChoice.Special(ATTACK_SPEED) { boss, player -> typelessMagic(boss, player, max) }
    }

    private fun typelessMagic(boss: Npc, player: Player, max: Int) {
        boss.anim(boss.visType.param(params.attack_anim))
        val damage = if (accuracy.rollMagicAccuracy(boss, player, random)) random.of(0, max) else 0
        player.queueHit(boss, 0, HitType.Magic, damage, modifier = NoopPlayerHitModifier)
        KrakenFight.attacks++
    }

    public companion object {
        public const val KEY: String = "kraken"
        public const val WHIRLPOOL: String = "slayer_kraken_boss_whirlpool"
        public const val TENTACLE_WHIRLPOOL: String = "slayer_kraken_boss_tentacle_whirlpool"
        public const val TENTACLES: Int = 4
        public const val KRAKEN_MAX: Int = 28
        public const val TENTACLE_MAX: Int = 2
        public const val ATTACK_SPEED: Int = 4
        public const val RANGED_DIVISOR: Int = 7

        /** Surface, by the cave entrance (2277,3611). */
        public val COVE_OUTSIDE: CoordGrid = CoordGrid(2277, 3612, 0)
        /** In the cove, by its exit (2276,9987). */
        public val COVE_INSIDE: CoordGrid = CoordGrid(2276, 9988, 0)
        /** South of the boss crevice (2280,10017). */
        public val ROOM_OUTSIDE: CoordGrid = CoordGrid(2280, 10016, 0)
        /** The room's bridge, north of its exit crevice (2280,10021). */
        public val ROOM_INSIDE: CoordGrid = CoordGrid(2280, 10022, 0)
        /** The Kraken's whirlpool (Wiki pin 2278,10034; size 5). */
        public val ROOM_CENTRE: CoordGrid = CoordGrid(2280, 10036, 0)
        public const val ROOM_RADIUS: Int = 12
    }
}

/** Test seams and counters. */
public object KrakenFight {
    @Volatile public var emerged: Int = 0
    @Volatile public var attacks: Int = 0

    public fun reset() {
        emerged = 0
        attacks = 0
    }
}

public object KrakenSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<KrakenSpawns>("spawns.toml")
    }
}

internal object KrakenNpcs : NpcReferences() {
    val whirlpool = find("slayer_kraken_boss_whirlpool")
    val kraken = find("slayer_kraken_boss")
    val tentacle_whirlpool = find("slayer_kraken_boss_tentacle_whirlpool")
    val tentacle = find("slayer_kraken_boss_tentacle")
}

internal object KrakenLocs : LocReferences() {
    val cove_entrance = find("slayer_cave_kraken_maincave_entrance")
    val cove_exit = find("slayer_cave_kraken_maincave_exit")
    val crevice = find("slayer_cave_kraken_boss_entrance")
    val crevice_exit = find("slayer_cave_kraken_boss_exit")
}

internal object KrakenObjs : ObjReferences() {
    val fishing_explosive = find("fishing_explosive")
}

internal object KrakenSeqs : SeqReferences() {
    val arise = find("slayer_kraken_arise")
}
