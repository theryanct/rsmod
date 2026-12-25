package org.rsmod.content.bosses.araxxor

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
import org.rsmod.api.config.refs.queues as queueTypes
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.bonus.WornBonuses
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.poison.applyVenom
import org.rsmod.api.player.righthand
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.spec.SpecEffect
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossMoveEvent
import org.rsmod.content.bosses.toolkit.BossStandardAttackEvent
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Araxxor's own hooks and his brood (specs/araxxor.toml; Wiki "Araxxor", "Araxxor/Strategies" and the three araxytes'
 * pages). Numbers marked "estimate" have no source; the others are the Wiki's.
 *
 * Hooks (answered as [BossHookEvent]s):
 * - `araxxor_enrage` (the phase below 25%): Defence +35, Magic +28, Ranged +31, on his current levels and his base.
 * - `araxxor_cleave` (his enraged melee): "Skree!", then [CLEAVE_LAND_TICKS] later (estimate) the 1x3 line across the
 *   blow through the player's tile hits whoever stands on it for 0-38, ~66% less with Protect from Melee, and leaves an
 *   acid pool on each of the three tiles.
 * - `araxxor_venom`: venoms the player (his venom rate is the spec's estimate).
 *
 * The eggs: nine, spawned with him round his chamber (tiles: estimate, another server's), three of each colour in the
 * order red, green, white going clockwise from the south-east egg ("The pattern is ... repeated": here always the
 * red-first one, whose special is the Acid Drip, the only one built). "After three standard attacks, the first egg will
 * hatch ... and then each subsequent egg will hatch every six standard attacks" (his plain attacks and the cleave; not
 * the drip). An egg the player destroyed is skipped; damage dealt to an egg carries over to its araxyte ([EGG_HP] to
 * [ARAXYTE_HP]), and an egg with [ARAXYTE_HP] damage or more hatches nothing.
 *
 * Each npc he summons, tick by tick (t = the tick it appears):
 * | npc | appears | visible | first attack | dies | he dies | the player leaves |
 * |---|---|---|---|---|---|---|
 * | egg (3 kinds) | his spawn | at once | never (no retaliation) | destroyed: its slot is skipped | removed once his death animation ends | removed (the arena resets) |
 * | acidic araxyte | the egg's hatch, on its tile | at once | its next ranged turn (aggressive, speed 6) | 13 pools (estimate) in the 7x7 round it, 1 tick later | removed once his death animation ends | removed |
 * | mirrorback araxyte | hatch | at once | its next melee turn (aggressive, speed 6) | no more redirect | removed once his death animation ends | removed |
 * | ruptura araxyte | hatch | at once | walks to the player; beside them it explodes and is gone | killed: no explosion | removed once his death animation ends | removed |
 * The araxytes hunt and fight back (Wiki: aggressive); eggs never do. All of them are in [Fight.eggs] / [Fight.minions]
 * and none is left once he has died or the arena has reset.
 *
 * Mirrorback: "20% of the damage dealt to Araxxor is redirected to the Mirrorback" and "50% of the redirected damage is
 * recoiled back" to the player; a melee hit on it from melee distance recoils 50% of it (rounded down).
 * Ruptura: to the player 70 when under it, 21 less per tile (49, 28, 7), nothing further off (the Wiki's "3 tiles
 * away avoids it" read as 3 tiles between), scaled by its hitpoints left (the Wiki: proportional); to Araxxor and his brood
 * 80 under, 64 next to it (48 and 33 further out: estimates, another server's).
 */
public class AraxxorScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val players: PlayerList,
    private val aiInteractions: AiPlayerInteractions,
    private val queues: WorldQueueList,
    private val eventBus: EventBus,
    private val death: NpcDeath,
    private val collision: CollisionFlagMap,
    private val bonuses: WornBonuses,
    private val objTypes: ObjTypeList,
) : PluginScript() {
    private val fights get() = AraxxorBrood.fights

    override fun ScriptContext.startup() {
        // A new world (each test starts the scripts again): the last one's fights are not this one's.
        fights.clear()
        onEvent<BossHookEvent> { if (npc.type.internalName == MAIN) answerHook(this) }
        onEvent<NpcAttackHitEvent> { attackHit(npc, target, damage) }
        onEvent<NpcKilledEvent> { killed(npc) }
        BossArenas.onSpawn(KEY) { boss -> start(boss) }
        BossArenas.onReset(KEY) { for (boss in fights.keys.toList()) end(boss) }
        for (egg in AraxxorNpcs.eggs) onNpcQueue(egg, queueTypes.com_retaliate_player) {}
        // Eggs and araxytes drop nothing (they have no drop table; the Wiki pages aren't in our copy: unsourced here).
        // Without this NpcDeath would leave its default bones; the kill still counts (NpcKilledEvent).
        for (type in AraxxorNpcs.eggs + AraxxorNpcs.araxytes) onNpcQueue(type, queueTypes.death) { death.deathNoDrops(this) }
        NpcAttackChoosers.register(RUPTURA) { _, _ -> NpcAttackChoice.Special(ARAXYTE_SPEED) { npc, target -> explode(npc, target) } }
        PlayerAccuracyOverrides.registerMaxHit(KEY) { player, npc, style, type -> alwaysMax(player, npc, style, type) }
        onModifyNpcHit(AraxxorNpcs.boss) { redirect(npc, hit) }
        onModifyNpcHit(AraxxorNpcs.mirrorback) { meleeRecoil(npc, hit) }
    }

    private fun answerHook(event: BossHookEvent) {
        when (event.name) {
            "araxxor_enrage" -> enrage(event.npc)
            "araxxor_cleave" -> cleave(event.npc, event.target)
            "araxxor_venom" -> event.target.applyVenom()
            else -> return
        }
        event.answer()
    }

    /* The fight */

    /** His fight; begun here if his spawn wasn't seen (a test's boss, spawned directly and adopted). */
    private fun fight(boss: Npc): Fight = fights[boss] ?: start(boss)

    private fun start(boss: Npc): Fight {
        end(boss)
        val fight = Fight(boss)
        fights[boss] = fight
        for ((i, offset) in EGG_OFFSETS.withIndex()) {
            val egg = Npc(npcTypes[EGG_ORDER[i % EGG_ORDER.size]], EGG_CENTRE.translate(offset.first, offset.second))
            npcRepo.add(egg, LIFE_TICKS)
            egg.baseHitpointsLvl = EGG_HP
            egg.hitpoints = EGG_HP
            egg.noneMode()
            egg.anim(AraxxorSeqs.egg_spawn)
            fight.eggs += egg
        }
        return fight
    }

    private fun end(boss: Npc) {
        val fight = fights.remove(boss) ?: return
        for (egg in fight.eggs) if (egg != null && egg.isSlotAssigned) npcRepo.del(egg, Int.MAX_VALUE)
        for (minion in fight.minions) if (minion.isSlotAssigned) npcRepo.del(minion, Int.MAX_VALUE)
        fight.eggs.clear()
        fight.minions.clear()
    }

    private fun killed(npc: Npc) {
        when (npc.type.internalName) {
            MAIN -> end(npc)
            ACIDIC -> fights.values.firstOrNull { npc in it.minions }?.let { acidPools(it, npc.coords) }
        }
    }

    private fun attackHit(npc: Npc, target: Player, damage: Int) {
        when (npc.type.internalName) {
            MAIN -> if (BossArenas.isBoss(npc)) standardAttack(npc, target)
            // The acidic araxyte's venom (its infobox: venomous; the rate: estimate, as his).
            ACIDIC -> if (damage > 0 && random.of(VENOM_ONE_IN) == 0) target.applyVenom()
        }
    }

    /** One of his standard attacks (a plain one or the cleave): the eggs' count. */
    private fun standardAttack(boss: Npc, target: Player) {
        val fight = fight(boss)
        fight.standard++
        if (fight.standard < fight.hatchAt) return
        fight.hatchAt += HATCH_EVERY
        hatchNext(fight, target)
    }

    private fun hatchNext(fight: Fight, target: Player) {
        while (fight.next < fight.eggs.size) {
            val egg = fight.eggs[fight.next]
            fight.eggs[fight.next] = null
            fight.next++
            // Destroyed (or gone): skipped, the next egg hatches in its place.
            if (egg == null || !egg.isSlotAssigned || egg.hitpoints <= 0) continue
            hatch(fight, egg, target)
            return
        }
    }

    private fun hatch(fight: Fight, egg: Npc, target: Player) {
        val damage = EGG_HP - egg.hitpoints
        val tile = egg.coords
        val kind = AraxxorNpcs.hatchesTo(egg.type.internalName)
        npcRepo.del(egg, Int.MAX_VALUE)
        if (kind == null || damage >= ARAXYTE_HP) return
        val araxyte = Npc(npcTypes[kind], tile)
        npcRepo.add(araxyte, LIFE_TICKS)
        araxyte.baseHitpointsLvl = ARAXYTE_HP
        araxyte.hitpoints = ARAXYTE_HP - damage
        araxyte.anim(AraxxorSeqs.hatch)
        fight.minions += araxyte
        if (target.isSlotAssigned) araxyte.opPlayer2(target, aiInteractions)
    }

    /* Enrage and cleave */

    private fun enrage(boss: Npc) {
        // on_enter runs each time he enters the phase: once per fight (he can't heal, but a test can).
        val fight = fight(boss)
        if (fight.enraged) return
        fight.enraged = true
        boss.defenceLvl += ENRAGE_DEFENCE
        boss.baseDefenceLvl += ENRAGE_DEFENCE
        boss.magicLvl += ENRAGE_MAGIC
        boss.baseMagicLvl += ENRAGE_MAGIC
        boss.rangedLvl += ENRAGE_RANGED
        boss.baseRangedLvl += ENRAGE_RANGED
    }

    /** The 1x3 line through [at], across the line from [boss]'s centre to it. */
    internal fun cleaveTiles(boss: Npc, at: CoordGrid): List<CoordGrid> {
        val half = boss.visType.size / 2
        val dx = at.x - (boss.coords.x + half)
        val dz = at.z - (boss.coords.z + half)
        return if (kotlin.math.abs(dx) > kotlin.math.abs(dz)) {
            listOf(at.translate(0, -1), at, at.translate(0, 1))
        } else {
            listOf(at.translate(-1, 0), at, at.translate(1, 0))
        }
    }

    private fun cleave(boss: Npc, target: Player) {
        boss.say("Skree!")
        val tiles = cleaveTiles(boss, target.coords)
        standardAttack(boss, target)
        // A standard attack for his special too ("every six standard attacks": no exception for the enrage). As a
        // special it publishes no NpcAttackHitEvent: the engine counts it from this event.
        eventBus.publish(BossStandardAttackEvent(boss))
        queues.add(CLEAVE_LAND_TICKS) {
            if (!boss.isSlotAssigned || boss.hitpoints <= 0) return@add
            for (player in players) {
                if (player.coords !in tiles) continue
                var damage = random.of(0, CLEAVE_MAX)
                if (player.vars[varbits.protect_from_melee] == 1) damage = damage * (100 - CLEAVE_PRAYER_BLOCKS) / 100
                player.queueHit(boss, 0, HitType.Typeless, damage)
                // "Araxxor's attacks can inflict venom" (Strategies): the cleave too, at his spec's rate (estimate).
                if (damage > 0 && random.of(VENOM_ONE_IN) == 0) player.applyVenom()
            }
            for (tile in tiles) pool(boss, target, tile)
        }
    }

    /** An acid pool on [tile]: the drip's pool (specs/araxxor.toml), through the boss engine's lasting_pool. */
    private fun pool(boss: Npc, target: Player, tile: CoordGrid) {
        if (!target.isSlotAssigned) return
        val params = POOL + mapOf("at_nearest" to listOf(listOf(tile.x, tile.z)))
        eventBus.publish(BossMoveEvent(boss, target, SpecEffect("lasting_pool", params)))
    }

    /* The araxytes */

    /**
     * Wiki "Araxxor/Strategies": "Players will always max hit when attacking the hatched araxytes with a noxious
     * halberd, crush weapons, or heavy Ranged weapon (such as a crossbow or ballista) if crush or ranged is their highest
     * accuracy style respectively. Attacking the hatched eggs with anything else - or attacking the unhatched eggs - does
     * not guarantee a max hit". Hatched araxytes only: never an egg, never Araxxor. Read here as:
     * - the noxious halberd: any melee attack with it (the sentence's condition names only crush and ranged);
     * - "crush weapons": a crush attack, while the worn crush attack bonus is the highest of the five attack bonuses;
     * - "heavy Ranged weapon": a ranged attack of the heavy type (crossbows, ballistae; chinchompas are heavy too), while
     *   the ranged attack bonus is the highest of the five.
     * "Highest accuracy style" as the highest worn attack bonus is our reading (estimate); the Wiki doesn't say which
     * number. Max hit = the player's own max hit for that attack, a miss included (PlayerAccuracyOverrides.registerMaxHit).
     */
    private fun alwaysMax(player: Player, npc: Npc, style: String, type: String?): Boolean {
        if (npc.type.internalName !in ARAXYTE_NAMES) return false
        if (style == "melee" && player.righthand?.let { objTypes[it].internalName } == NOXIOUS_HALBERD) return true
        val crush = bonuses.offensiveCrushBonus(player)
        val ranged = bonuses.offensiveRangedBonus(player)
        val highest = maxOf(bonuses.offensiveStabBonus(player), bonuses.offensiveSlashBonus(player), crush, ranged, bonuses.offensiveMagicBonus(player))
        return when {
            style == "melee" && type == "crush" -> crush == highest
            style == "ranged" && type == "heavy" -> ranged == highest
            else -> false
        }
    }

    private fun acidPools(fight: Fight, at: CoordGrid) {
        val target = players.firstOrNull { inChamber(it.coords) } ?: return
        val tiles = ArrayList<CoordGrid>()
        // Only floor tiles: the pool engine leaves out a wall or a loc's tile, so one picked there was a pool lost
        // (CI 51763508758: 8 of 13 by the chamber's south wall).
        for (dx in -ACID_SPREAD..ACID_SPREAD) for (dz in -ACID_SPREAD..ACID_SPREAD) {
            val tile = at.translate(dx, dz)
            if (collision[tile.x, tile.z, tile.level] and BLOCKED == 0) tiles += tile
        }
        repeat(minOf(ACID_POOLS, tiles.size)) { pool(fight.boss, target, tiles.removeAt(random.of(tiles.size))) }
    }

    private fun redirect(boss: Npc, hit: HitBuilder) {
        if (!hit.isFromPlayer) return
        val attacker = hit.sourceSlot?.let { players[it] } ?: return
        val mirrorback = fights[boss]?.minions?.firstOrNull { it.type.internalName == MIRRORBACK && it.isSlotAssigned && it.hitpoints > 0 } ?: return
        val redirected = hit.damage * REDIRECT_PERCENT / 100
        if (redirected <= 0) return
        hit.damage -= redirected
        mirrorback.queueHit(attacker, 1, HitType.Typeless, redirected, NO_MODIFIER)
        val recoil = redirected * RECOIL_PERCENT / 100
        if (recoil > 0) attacker.queueHit(0, HitType.Typeless, recoil)
    }

    private fun meleeRecoil(mirrorback: Npc, hit: HitBuilder) {
        if (!hit.isFromPlayer || hit.type != HitType.Melee) return
        val attacker = hit.sourceSlot?.let { players[it] } ?: return
        if (mirrorback.distanceTo(attacker) > 1) return
        // "50% of the damage they deal to it": a killing blow deals what hitpoints it had left, not the whole roll.
        val recoil = minOf(hit.damage, mirrorback.hitpoints) * RECOIL_PERCENT / 100
        if (recoil > 0) attacker.queueHit(0, HitType.Typeless, recoil)
    }

    private fun explode(ruptura: Npc, target: Player) {
        val fight = fights.values.firstOrNull { ruptura in it.minions }
        val hp = ruptura.hitpoints.coerceAtLeast(0)
        ruptura.anim(AraxxorSeqs.explode)
        for (player in players) {
            if (player.coords.level != ruptura.coords.level) continue
            val d = ruptura.distanceTo(player)
            if (d < RUPTURA_PLAYER.size) player.queueHit(ruptura, 0, HitType.Typeless, RUPTURA_PLAYER[d] * hp / ARAXYTE_HP)
        }
        if (fight != null) {
            val brood = listOf(fight.boss) + fight.eggs.filterNotNull() + fight.minions
            for (other in brood) {
                if (other === ruptura || !other.isSlotAssigned || other.hitpoints <= 0) continue
                val d = ruptura.distanceTo(other)
                if (d < RUPTURA_NPC.size) other.queueHit(ruptura, 1, HitType.Typeless, RUPTURA_NPC[d] * hp / ARAXYTE_HP, NO_MODIFIER)
            }
            fight.minions.remove(ruptura)
        }
        npcRepo.del(ruptura, Int.MAX_VALUE)
    }

    private fun inChamber(c: CoordGrid): Boolean = c.level == 0 && c.x in CHAMBER_X && c.z in CHAMBER_Z

    public companion object {
        public const val KEY: String = "araxxor"
        public const val MAIN: String = "araxxor"
        public const val ACIDIC: String = "araxxor_minion_venom"
        public const val MIRRORBACK: String = "araxxor_minion_mirrorback"
        public const val RUPTURA: String = "araxxor_minion_explode"
        /** The hatched araxytes (not the eggs, not him). */
        public val ARAXYTE_NAMES: Set<String> = setOf(ACIDIC, MIRRORBACK, RUPTURA)
        /** Obj noxious_halberd (rev 243 dump.obj). */
        public const val NOXIOUS_HALBERD: String = "noxious_halberd"

        /** "After three standard attacks, the first egg will hatch", then "every six standard attacks". */
        public const val FIRST_HATCH: Int = 3
        public const val HATCH_EVERY: Int = 6
        /** Infoboxes: an egg has 65 hitpoints, each araxyte 58. */
        public const val EGG_HP: Int = 65
        public const val ARAXYTE_HP: Int = 58
        /** Infoboxes: attack speed 6 (the ruptura's explosion waits as long). */
        public const val ARAXYTE_SPEED: Int = 6
        /** Eggs and araxytes are removed with him or the reset; this caps them (an hour). */
        public const val LIFE_TICKS: Int = 6000

        /** Strategies: "his Defence level increases by 35", and Magic +28, Ranged +31. */
        public const val ENRAGE_DEFENCE: Int = 35
        public const val ENRAGE_MAGIC: Int = 28
        public const val ENRAGE_RANGED: Int = 31

        /** "Up to 38", Protect from Melee "~66%". The ticks before it lands: estimate (another server's). */
        public const val CLEAVE_MAX: Int = 38
        public const val CLEAVE_PRAYER_BLOCKS: Int = 66
        public const val CLEAVE_LAND_TICKS: Int = 2

        /** "20% of the damage ... redirected", "50% of the redirected damage is recoiled". */
        public const val REDIRECT_PERCENT: Int = 20
        public const val RECOIL_PERCENT: Int = 50

        /** The ruptura's explosion by distance: to a player (0 = under it), and to Araxxor and his brood. */
        public val RUPTURA_PLAYER: IntArray = intArrayOf(70, 49, 28, 7)
        public val RUPTURA_NPC: IntArray = intArrayOf(80, 64, 48, 33)

        /** The acidic araxyte's death: pools in the 7x7 round it; how many: estimate (another server's 13). */
        public const val ACID_SPREAD: Int = 3
        /** His hunt range from his south-west tile (an estimate, noted at specs/araxxor.toml [npc] aggressive): the tunnel's landing is 17. */
        public const val HUNT_RANGE: Int = 18
        /** BossMoves' pools form only where neither flag is (its walkable()). */
        public val BLOCKED: Int = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        public const val ACID_POOLS: Int = 13
        /** Venom: 1 in 3 of the hits that deal damage (estimate, as his own in the spec). */
        public const val VENOM_ONE_IN: Int = 3

        /** The drip's pool (specs/araxxor.toml acid_drip), formed at once. */
        public val POOL: Map<String, Any?> = mapOf("loc" to "araxxor_acidpool", "delay_ticks" to 0, "ticks" to 100, "damage" to listOf(4, 6))

        /** His chamber (specs/araxxor.toml arena). */
        public val CHAMBER_X: IntRange = 3615..3647
        public val CHAMBER_Z: IntRange = 9795..9832

        /** An araxyte's maxRange: more than the chamber's widest span (38 tiles), from any egg to any tile in it. */
        public const val CHAMBER_RANGE: Int = 40

        /** The eggs' tiles round the middle of his chamber, clockwise from the south-east one (estimate, another server's). */
        public val EGG_CENTRE: CoordGrid = CoordGrid(3631, 9814, 0)
        public val EGG_OFFSETS: List<Pair<Int, Int>> = listOf(12 to -9, 6 to -12, -1 to -11, -6 to -8, -11 to -1, -10 to 8, -2 to 13, 6 to 13, 13 to 9)
        /** Red (ruptura), green (acidic), white (mirrorback), round and round. */
        public val EGG_ORDER: List<NpcType> by lazy { listOf(AraxxorNpcs.egg_ruptura, AraxxorNpcs.egg_acidic, AraxxorNpcs.egg_mirrorback) }

        public val NO_MODIFIER: NpcHitModifier = NpcHitModifier {}
    }
}

/** His fight: the eggs in hatching order (null once hatched or gone), the araxytes out, his standard attacks so far. */
internal class Fight(val boss: Npc) {
    val eggs: MutableList<Npc?> = ArrayList()
    val minions: MutableList<Npc> = ArrayList()
    var next: Int = 0
    var standard: Int = 0
    var hatchAt: Int = AraxxorScript.FIRST_HATCH
    var enraged: Boolean = false
}

/** Araxxor's fights, by boss npc: what tests read. */
public object AraxxorBrood {
    internal val fights: IdentityHashMap<Npc, Fight> = IdentityHashMap()

    /** The eggs of [boss]'s fight that haven't hatched and are still there. */
    public fun eggs(boss: Npc): List<Npc> = fights[boss]?.eggs.orEmpty().filterNotNull().filter { it.isSlotAssigned }

    /** The araxytes of [boss]'s fight that are still out. */
    public fun araxytes(boss: Npc): List<Npc> = fights[boss]?.minions.orEmpty().filter { it.isSlotAssigned }

    /** Everything he summoned that is still in the world, eggs included: none once he has died or the arena reset. */
    public fun summoned(boss: Npc): List<Npc> = eggs(boss) + araxytes(boss)

    /** His standard attacks so far this fight. */
    public fun standardAttacks(boss: Npc): Int = fights[boss]?.standard ?: 0
}

internal object AraxxorNpcs : NpcReferences() {
    val boss = find("araxxor")
    val egg_mirrorback = find("araxxor_minion_egg_mirrorback")
    val mirrorback = find("araxxor_minion_mirrorback")
    val egg_ruptura = find("araxxor_minion_egg_explode")
    val ruptura = find("araxxor_minion_explode")
    val egg_acidic = find("araxxor_minion_egg_venom")
    val acidic = find("araxxor_minion_venom")

    val eggs: List<NpcType> get() = listOf(egg_mirrorback, egg_ruptura, egg_acidic)
    val araxytes: List<NpcType> get() = listOf(mirrorback, ruptura, acidic)

    fun hatchesTo(egg: String?): NpcType? =
        when (egg) {
            "araxxor_minion_egg_mirrorback" -> mirrorback
            "araxxor_minion_egg_explode" -> ruptura
            "araxxor_minion_egg_venom" -> acidic
            else -> null
        }
}

/**
 * The araxytes follow a player anywhere in his chamber ([AraxxorScript.CHAMBER_RANGE]): without it an npc gives up on a
 * target more than maxRange (7) + attackRange from its spawn, and the first ruptura's egg is 14 tiles from him.
 */
internal object AraxxorNpcEditor : NpcEditor() {
    init {
        for (type in listOf(AraxxorNpcs.mirrorback, AraxxorNpcs.ruptura, AraxxorNpcs.acidic)) {
            edit(type) { maxRange = AraxxorScript.CHAMBER_RANGE }
        }
        // Wiki infobox "aggressive = Yes": his hunt reaches the tunnel's landing (17 tiles from his south-west tile; the
        // default hunt range of 5 didn't). How far: an estimate. Gap: he hunts only while a player sees him, within 15
        // tiles, so live he comes for a player a couple of steps in from the landing.
        // His chase too: past the default 7 + his reach from his spawn he would drop a player at the landing again.
        edit(AraxxorNpcs.boss) {
            huntRange = AraxxorScript.HUNT_RANGE
            maxRange = AraxxorScript.CHAMBER_RANGE
        }
    }
}

internal object AraxxorSeqs : SeqReferences() {
    val egg_spawn = find("egg_araxyte_spawn_01")
    val hatch = find("npc_araxyte02_hatch")
    val explode = find("npc_araxyte_explode")
}
