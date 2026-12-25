package org.rsmod.content.bosses.kraken

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.commons.npc.combatDefaultRetaliateOp
import org.rsmod.api.config.refs.queues
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onApNpcU
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Kraken's hook `kraken_whirlpools` (specs/kraken.toml). Wiki "Kraken", "Kraken/Strategies", "Enormous Tentacle":
 * - He sleeps as the large whirlpool; four Enormous Tentacles sleep as small whirlpools around him. Each time he
 *   appears (BossArenas.onSpawn: on entry, and after each respawn) he and four fresh tentacles go back to sleep.
 * - A player's attack on a small whirlpool ("Disturb") raises its tentacle, which fights back. One on the large
 *   whirlpool raises him only once all four tentacles are up ("disturbing the larger whirlpool without disturbing all
 *   four smaller ones will not produce a response"). The disturbing hit does no damage.
 * - A fishing explosive used on the large whirlpool raises all five at once.
 * - Asleep, none of them fights back. Tentacles stay after he dies (they "continue to attack the player after it has
 *   been killed"); the arena's reset removes them.
 * - Tentacles: typeless magic, max 2, every 4 ticks (protection prayers don't help).
 * Estimates: where the four small whirlpools are ([TENTACLE_SPOTS], another server's); a tentacle's hit always lands,
 * 0-2 (no source).
 */
public class KrakenScript
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val players: PlayerList,
    private val ai: AiPlayerInteractions,
    private val random: GameRandom,
) : PluginScript() {
    private val tentacles = java.util.IdentityHashMap<Npc, List<Npc>>()

    override fun ScriptContext.startup() {
        BossArenas.onSpawn(KEY) { kraken -> sleep(kraken) }
        BossArenas.onReset(KEY) { for (kraken in tentacles.keys.toList()) removeTentacles(kraken) }
        onModifyNpcHit(KrakenNpcs.tentacle) { disturbTentacle(npc, hit) }
        // NpcHitEvents.Modify is keyed on the shown npc: asleep, each is its whirlpool.
        onModifyNpcHit(KrakenNpcs.whirlpool) { if (npc.type.internalName == MAIN) disturbKraken(npc, hit) }
        onModifyNpcHit(KrakenNpcs.tentacle_whirlpool) { if (npc.type.internalName == TENTACLE) disturbTentacle(npc, hit) }
        onNpcQueue(KrakenNpcs.boss, queues.com_retaliate_player) { if (!asleep(npc)) npc.combatDefaultRetaliateOp(ai) }
        onNpcQueue(KrakenNpcs.tentacle, queues.com_retaliate_player) { if (!asleep(npc)) npc.combatDefaultRetaliateOp(ai) }
        NpcAttackChoosers.register(TENTACLE) { npc, _ -> if (asleep(npc)) IDLE else tentacleAttack }
        // The cove's own cave, south-west of the Piscatoris Fishing Colony (Wiki "Kraken Cove": members, no other
        // requirement). By loc, not tile: each lands where the other one stands.
        onOpLoc1(KrakenLocs.cove_entrance) { telejump(COVE_IN) }
        onOpLoc1(KrakenLocs.cove_exit) { telejump(COVE_OUT) }
        // From the bridge: the whirlpool is out in the water (an ap trigger, thrown from range).
        onApNpcU(KrakenNpcs.whirlpool, KrakenObjs.fishing_explosive) {
            val kraken = it.npc
            if (!asleep(kraken) || !BossArenas.isBoss(kraken)) return@onApNpcU
            invDel(player.inv, KrakenObjs.fishing_explosive, 1)
            mes("You throw the explosive into the whirlpool.")
            for (tentacle in tentacles[kraken].orEmpty()) if (asleep(tentacle)) rise(tentacle, player)
            rise(kraken, player)
        }
    }

    private val tentacleAttack =
        NpcAttackChoice.Special(TENTACLE_SPEED) { npc, target ->
            npc.anim(KrakenSeqs.tentacle_attack)
            target.queueHit(npc, delay = 1, type = HitType.Typeless, damage = random.of(0..TENTACLE_MAX_HIT))
        }

    private fun sleep(kraken: Npc) {
        // Wiki "Kraken" (trivia, Mod Reach): an engine bug, adopted as a feature, set his intended Defence 150 and
        // Magic 390 (still in the cache) to 1. The live game fights with 1: hit him as easily as the Wiki's numbers
        // say, and his own magic has "very poor accuracy".
        kraken.baseDefenceLvl = LIVE_LEVEL
        kraken.defenceLvl = LIVE_LEVEL
        kraken.baseMagicLvl = LIVE_LEVEL
        kraken.magicLvl = LIVE_LEVEL
        kraken.transmog(npcTypes[KrakenNpcs.whirlpool], Int.MAX_VALUE)
        removeTentacles(kraken)
        val tentacleType = npcTypes[KrakenNpcs.tentacle]
        val sleeping = npcTypes[KrakenNpcs.tentacle_whirlpool]
        tentacles[kraken] =
            TENTACLE_SPOTS.map { (dx, dz) ->
                Npc(tentacleType, kraken.coords.translate(dx, dz)).also { tentacle ->
                    npcRepo.add(tentacle, TENTACLE_TICKS)
                    tentacle.transmog(sleeping, Int.MAX_VALUE)
                }
            }
    }

    private fun removeTentacles(kraken: Npc) {
        for (tentacle in tentacles.remove(kraken).orEmpty()) {
            if (tentacle.isSlotAssigned && tentacle.hitpoints > 0) npcRepo.del(tentacle, Int.MAX_VALUE)
        }
    }

    private fun disturbKraken(kraken: Npc, hit: HitBuilder) {
        if (!asleep(kraken)) return
        hit.damage = 0
        val player = attacker(hit) ?: return
        // A tentacle that is gone (its TENTACLE_TICKS ran out while it slept) no longer holds him down.
        if (tentacles[kraken].orEmpty().any { it.isSlotAssigned && asleep(it) }) return
        rise(kraken, player)
    }

    private fun disturbTentacle(tentacle: Npc, hit: HitBuilder) {
        if (!asleep(tentacle)) return
        hit.damage = 0
        rise(tentacle, attacker(hit) ?: return)
    }

    private fun rise(npc: Npc, player: Player) {
        npc.resetTransmog()
        npc.anim(if (npc.type.internalName == MAIN) KrakenSeqs.arise else KrakenSeqs.tentacle_spawn)
        npc.opPlayer2(player, ai)
    }

    private fun attacker(hit: HitBuilder): Player? {
        if (!hit.isFromPlayer) return null
        return PlayerUid(hit.sourceUid ?: return null).resolve(players)
    }

    private fun asleep(npc: Npc): Boolean = npc.transmog != null

    public companion object {
        public const val KEY: String = "kraken"
        public const val MAIN: String = "slayer_kraken_boss"
        public const val TENTACLE: String = "slayer_kraken_boss_tentacle"
        /** Wiki "Enormous Tentacle": max hit 2, attack speed 4. */
        public const val TENTACLE_MAX_HIT: Int = 2
        public const val TENTACLE_SPEED: Int = 4
        /** His Defence and Magic in the live game (Wiki infobox; see [sleep]). */
        public const val LIVE_LEVEL: Int = 1

        /**
         * The four small whirlpools, from his south-west tile (he is 4 wide): one each side of him level with it and one
         * each side 4 tiles behind ("a range of 7 or more tiles is needed to reach the back two from the bridge"). From
         * another server's code (its instance spawns them at region locals 35,50 35,54 44,50 44,54 round his 38,50); no
         * Wiki tile.
         */
        public val TENTACLE_SPOTS: List<Pair<Int, Int>> = listOf(-3 to 0, -3 to 4, 6 to 0, 6 to 4)

        /**
         * Where the cove's cave entrance (loc 30177, "Enter") and exit (30178, "Leave") land: beside the other one, inside
         * and on the surface. Estimates from another server's code, proved on the real map by KrakenRouteTest.
         */
        public val COVE_IN: CoordGrid = CoordGrid(2276, 9988, 0)
        public val COVE_OUT: CoordGrid = CoordGrid(2278, 3610, 0)

        /** Tentacles live until killed, the next sleep or the arena's reset (an hour as a cap). */
        private const val TENTACLE_TICKS = 6000
        private val IDLE = NpcAttackChoice.Special(TENTACLE_SPEED) { _, _ -> }

        /** Where a tentacle sits for a kraken at [kraken]. */
        public fun tentacleSpots(kraken: CoordGrid): List<CoordGrid> = TENTACLE_SPOTS.map { (dx, dz) -> kraken.translate(dx, dz) }
    }
}

internal object KrakenNpcs : NpcReferences() {
    val boss = find("slayer_kraken_boss")
    val whirlpool = find("slayer_kraken_boss_whirlpool")
    val tentacle = find("slayer_kraken_boss_tentacle")
    val tentacle_whirlpool = find("slayer_kraken_boss_tentacle_whirlpool")
}

internal object KrakenLocs : LocReferences() {
    val cove_entrance = find("slayer_cave_kraken_maincave_entrance")
    val cove_exit = find("slayer_cave_kraken_maincave_exit")
}

internal object KrakenObjs : ObjReferences() {
    val fishing_explosive = find("fishing_explosive")
}

internal object KrakenSeqs : SeqReferences() {
    val arise = find("slayer_kraken_arise")
    val tentacle_spawn = find("tentacle_monster_spawn")
    val tentacle_attack = find("tentacle_monster_attack")
}
