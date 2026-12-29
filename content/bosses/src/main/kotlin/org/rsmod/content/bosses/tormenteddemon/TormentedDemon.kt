package org.rsmod.content.bosses.tormenteddemon

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.NpcRespawnedEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.righthand
import org.rsmod.api.player.vars.varMoveSpeed
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossPrayerSwitch
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcStateEvents
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Tormented Demon's own parts (specs/tormented_demon.toml runs his stats, attacks, drops and the 10th-attack
 * bomb). Wiki "Tormented Demon" and "Tormented Demon/Strategies":
 * - He prays against one style; every [SWITCH_DAMAGE] damage since his last swap he prays the style that last hurt him
 *   and stops attacking for [SWITCH_PAUSE_TICKS] ticks ([BossPrayerSwitch]).
 * - Fire shield: [SHIELD_PERCENT]% less damage unless the weapon is demonbane or abyssal. It drops after the player's
 *   first attack and after each fire bomb, and stays down until he is attacked once.
 * - Defenceless [DEFENCELESS_TICKS] ticks into the fight until his fire bomb, then the count starts again: every player
 *   attack hits (the accuracy hook [PlayerAccuracyOverrides]).
 * - His style: melee, magic or ranged, kept until his fire bomb, after which it always changes (melee -> magic or
 *   ranged; magic or ranged -> melee or the other one). In melee, when he can't get to the player (he stands still
 *   out of reach), he switches to magic or ranged.
 * - `td_bomb` (the spec's 10th attack): the player is bound for the spec's bomb_bind_ticks with run off, and two bombs
 *   land [BOMB_LAND_TICKS] ticks after the bind ends: on the player's tile and on one walkable tile next to it.
 *   They land from the world queue, so his death doesn't stop them; his fight (shield, defenceless count, style) ends
 *   with his death, and a respawned demon starts afresh.
 * Not built: rsmod-backlog#1464 (shield-down bonus, demonbane spells, cannon immunity, healing out of combat, several
 * demons at once). Authored (not Wiki): his first prayer is random, and his first style is the one of his first attack.
 */
public class TormentedDemonScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val world: WorldRepository,
    private val collision: CollisionFlagMap,
    private val worldQueues: WorldQueueList,
) : PluginScript() {

    private class Fight {
        var style: HitType? = null
        var attacked = 0
        var shieldUp = true
        var defencelessFrom = 0
        var target: Player? = null
        var lastCoords: CoordGrid? = null
        var stillOutOfReach = 0
        /** He was held to melee range (ap range 1) the tick before: only then can a tick standing still count. */
        var heldBefore = false
    }

    private val fights = IdentityHashMap<Npc, Fight>()

    /**
     * Bombs in the air, by the demon that threw them (tests). They land from the world queue, not his timer: "Fire bombs
     * will still cause damage even if the demon is killed while they are airborne" (W1 review 12-22).
     */
    private val airborne = IdentityHashMap<Npc, MutableList<CoordGrid>>()

    override fun ScriptContext.startup() {
        // His spec has no [arena], so BossArenas.onSpawn never fires for him: the same two events it listens to (W1 review).
        onEvent<NpcStateEvents.Create> { if (isTd(npc)) spawned(npc) }
        onEvent<NpcRespawnedEvent> { if (isTd(npc)) spawned(npc) }
        for (type in TdNpcs.all) {
            onModifyNpcHit(type) { playerHit(npc, hit) }
            onAiTimer(type) { tick(npc) }
        }
        onEvent<NpcAttackHitEvent> { if (isTd(npc)) attacked(npc, type) }
        onEvent<BossHookEvent> {
            if (name != BOMB_HOOK || !isTd(npc)) return@onEvent
            bomb(npc, target)
            answer()
        }
        onEvent<NpcKilledEvent> { if (isTd(npc)) end(npc) }
        PlayerAccuracyOverrides.registerSureHit(KEY) { _, npc -> defenceless(npc) }
        live = this@TormentedDemonScript
    }

    private fun isTd(npc: Npc): Boolean = npc.type.internalName in NAMES

    private fun spawned(npc: Npc) {
        end(npc)
        PRAYER.start(npc, PRAYER_STYLES[random.of(PRAYER_STYLES.size)])
    }

    private fun fight(npc: Npc): Fight =
        fights.getOrPut(npc) {
            npc.aiTimer(1)
            Fight().also { it.defencelessFrom = npc.currentMapClock + DEFENCELESS_TICKS }
        }

    /* Player hits */

    private fun playerHit(npc: Npc, hit: HitBuilder) {
        if (!hit.isFromPlayer || hit.type == HitType.Typeless || npc.hitpoints <= 0) return
        val fight = fight(npc)
        source(hit)?.let { fight.target = it }
        if (PRAYER.protecting(npc) == null) PRAYER.start(npc, PRAYER_STYLES[random.of(PRAYER_STYLES.size)])
        fight.attacked++
        if (fight.shieldUp && !throughShield(fight.target)) hit.damage = hit.damage * (100 - SHIELD_PERCENT) / 100
        // "They will drop this shield after first being attacked ... The shield remains down until they are attacked once."
        val wasUp = fight.shieldUp
        fight.shieldUp = fight.attacked != 1
        if (wasUp != fight.shieldUp) npc.spotanim(if (fight.shieldUp) TdSpots.shield_up else TdSpots.shield_down)
        if (PRAYER.blocks(npc, hit.type)) hit.damage = 0
        PRAYER.hurt(npc, hit.type, minOf(hit.damage, npc.hitpoints))
    }

    private fun throughShield(player: Player?): Boolean {
        val weapon = player?.righthand ?: return false
        return weapon.id in THROUGH_SHIELD
    }

    private fun source(hit: HitBuilder): Player? = hit.sourceUid?.let { PlayerUid(it).resolve(players) }

    private fun defenceless(npc: Npc): Boolean {
        val fight = fights[npc] ?: return false
        return npc.currentMapClock >= fight.defencelessFrom
    }

    /* His style */

    private fun attacked(npc: Npc, type: HitType) {
        if (type == HitType.Typeless) return
        TdFight.attacks++
        val fight = fight(npc)
        if (fight.style == null) setStyle(npc, fight, type)
    }

    private fun setStyle(npc: Npc, fight: Fight, style: HitType) {
        // In melee he is held to melee range at once (as DemonicGorilla), so he walks up the tick he needs to; out of
        // melee his own reach (npc_hybrid) again, or the hold would keep him from ever firing at a player he can't
        // stand beside (BossSpecAttacks clears it only from inside that reach).
        hold(npc, style == HitType.Melee)
        fight.style = style
        fight.stillOutOfReach = 0
        fight.heldBefore = false
        BossAttackLimits.limit(npc, setOf(ATTACK_OF.getValue(style), BOMB_ATTACK))
    }

    /** Wiki Strategies: "If it approaches the player, it will use melee. If it does not ... whichever wasn't used before." */
    private fun nextStyle(now: HitType?): HitType {
        val choices = STYLES.filter { it != now }
        return choices[random.of(choices.size)]
    }

    /* Fire bombs */

    private fun bomb(npc: Npc, target: Player) {
        val fight = fight(npc)
        fight.target = target
        TdFight.bombAfter = TdFight.attacks
        val now = npc.currentMapClock
        val bind = estimate("bomb_bind_ticks")
        target.freeze(bind, source = npc)
        // "the player's run will be re-enabled": from the world queue too, so his death doesn't leave it off.
        if (target.varMoveSpeed == MoveSpeed.Run) {
            target.varMoveSpeed = MoveSpeed.Walk
            worldQueues.add(bind) { if (target.varMoveSpeed == MoveSpeed.Walk) target.varMoveSpeed = MoveSpeed.Run }
        }
        val tiles = ArrayList<CoordGrid>()
        tiles += target.coords
        nextTo(target.coords).takeIf { it.isNotEmpty() }?.let { tiles += it[random.of(it.size)] }
        val inAir = airborne.getOrPut(npc) { ArrayList() }
        for (tile in tiles) {
            world.spotanimMap(TdSpots.bomb_marker, tile, height = 0, delay = 0)
            inAir += tile
            worldQueues.add(bind + BOMB_LAND_TICKS) { land(npc, tile) }
        }
        // "They will drop this shield ... after each fire bomb attack"; the 30 ticks start again; the style always changes.
        if (fight.shieldUp) npc.spotanim(TdSpots.shield_down)
        fight.shieldUp = false
        fight.defencelessFrom = now + DEFENCELESS_TICKS
        setStyle(npc, fight, nextStyle(fight.style))
    }

    /** The 8 tiles round [c] a bomb can land on (walkable). */
    private fun nextTo(c: CoordGrid): List<CoordGrid> {
        val out = ArrayList<CoordGrid>()
        for (dx in -1..1) for (dz in -1..1) {
            if (dx == 0 && dz == 0) continue
            val t = c.translate(dx, dz)
            if (collision.isZoneAllocated(t.x, t.z, t.level) && collision[t.x, t.z, t.level] and BLOCKING == 0) out += t
        }
        return out
    }

    /** One bomb lands on [tile], whether [npc] still lives or not. */
    private fun land(npc: Npc, tile: CoordGrid) {
        airborne[npc]?.let { inAir ->
            inAir.remove(tile)
            if (inAir.isEmpty()) airborne.remove(npc)
        }
        world.spotanimMap(TdSpots.explosion, tile, height = 0, delay = 0)
        for (player in players) {
            if (player.coords != tile) continue
            player.queueHit(delay = 0, type = HitType.Typeless, damage = random.of(estimate("bomb_damage_min"), estimate("bomb_damage_max")))
        }
    }

    /* Each tick */

    private fun tick(npc: Npc) {
        val fight = fights[npc] ?: return
        if (npc.hitpoints <= 0 || !npc.isSlotAssigned) return
        outOfReach(npc, fight)
    }

    /**
     * In melee and standing still out of reach of his target: he switches to magic or ranged (Wiki). His target: the
     * player he is after, else the one who last hit him (a tick without an interaction doesn't reset his count; a
     * player who hit him and left doesn't count against the one he fights now, rsmod-backlog#1644).
     */
    private fun outOfReach(npc: Npc, fight: Fight) {
        val target = (npc.interaction as? InteractionPlayer)?.target ?: fight.target
        val still = npc.coords == fight.lastCoords
        fight.lastCoords = npc.coords
        if (fight.style != HitType.Melee) {
            fight.stillOutOfReach = 0
            fight.heldBefore = false
            return
        }
        // The engine's spec chooser drops the hold once he reaches: back on, every tick he is in melee, so a player
        // who steps away is walked after that same tick, not one later (review of 5aac63ee2).
        hold(npc, true)
        if (target == null || NpcAttackChoosers.meleeReach(npc, target)) {
            fight.stillOutOfReach = 0
            fight.heldBefore = true
            return
        }
        // One tile off but on a corner (no side of his beside them): an ap range of 1 is met there, and a met ap range
        // stops all movement, so he would stand and wait. Ap range 0 on a corner: not met, and the engine's own route to
        // the player (the mode rebuilds his interaction from NpcApRanges after this timer, the same tick) takes him to
        // a side, never onto a blocked tile. The next tick, at a side, the hold of 1 is back and he swings. A corner
        // never counts as stuck.
        if (gapOf(npc, target) == 1) {
            NpcApRanges[npc] = 0
            npc.interaction?.apRange = 0
            fight.stillOutOfReach = 0
            fight.heldBefore = true
            return
        }
        // Only a tick he stood still while already held counts: the tick the hold goes on he hasn't had a step yet.
        fight.stillOutOfReach = if (still && fight.heldBefore) fight.stillOutOfReach + 1 else 0
        fight.heldBefore = true
        if (fight.stillOutOfReach >= STUCK_TICKS) setStyle(npc, fight, if (random.of(2) == 0) HitType.Magic else HitType.Ranged)
    }

    /** Melee: ap range 1 (NpcApRanges and his interaction now); else his own reach. */
    private fun hold(npc: Npc, melee: Boolean) {
        if (melee) {
            NpcApRanges[npc] = 1
            npc.interaction?.apRange = 1
        } else {
            NpcApRanges.clear(npc)
            npc.interaction?.apRange = npc.visType.attackRange
        }
    }

    /** Tiles between [target] and the nearest tile of [npc]'s footprint, diagonals as one (1: next to him). */
    private fun gapOf(npc: Npc, target: Player): Int {
        val far = npc.size - 1
        val dx = maxOf(npc.coords.x - target.coords.x, target.coords.x - (npc.coords.x + far), 0)
        val dz = maxOf(npc.coords.z - target.coords.z, target.coords.z - (npc.coords.z + far), 0)
        return maxOf(dx, dz)
    }

    /** His fight ends with his death or a respawn: the next starts afresh (bombs in the air land on their own). */
    private fun end(npc: Npc) {
        fights.remove(npc)
        NpcApRanges.clear(npc)
        PRAYER.stop(npc)
        BossAttackLimits.limit(npc, null)
    }

    /** Tests: his state. */
    public fun shieldUp(npc: Npc): Boolean = fights[npc]?.shieldUp ?: true

    public fun style(npc: Npc): HitType? = fights[npc]?.style

    public fun bombTiles(npc: Npc): List<CoordGrid> = airborne[npc]?.toList().orEmpty()

    public fun isDefenceless(npc: Npc): Boolean = defenceless(npc)

    /** Tests: starts [npc]'s fight with [style] as his style, as if his first attack had been one. */
    public fun startFight(npc: Npc, style: HitType) {
        setStyle(npc, fight(npc), style)
    }

    public companion object {
        /** Tests: the script the game booted. */
        @Volatile public var live: TormentedDemonScript? = null
        public const val KEY: String = "tormented_demon"
        public const val BOMB_HOOK: String = "td_bomb"
        private const val BOMB_ATTACK = "bomb"
        public val NAMES: Set<String> = setOf("tormented_demon_1", "tormented_demon_2")

        /** "Every 150 health lost since their last prayer swap ... will stop attacking for 6 ticks". */
        public const val SWITCH_DAMAGE: Int = 150
        public const val SWITCH_PAUSE_TICKS: Int = 6
        /** "a fire shield that reduces damage done by non-demonbane weapons ... and non-abyssal weapons by 20%". */
        public const val SHIELD_PERCENT: Int = 20
        /** "defenseless ... approximately 30 ticks (18s; 5 attacks) into the fight until after their fire bomb attack". */
        public const val DEFENCELESS_TICKS: Int = 30
        /** "players have 2 ticks to move off of the target tiles before they explode". */
        public const val BOMB_LAND_TICKS: Int = 2
        /** Estimate: two ticks standing still out of reach (not walking up) count as can't reach. */
        private const val STUCK_TICKS = 2

        private val STYLES = listOf(HitType.Melee, HitType.Magic, HitType.Ranged)
        private val PRAYER_STYLES = listOf(HitType.Melee, HitType.Ranged, HitType.Magic)
        public val PRAYER: BossPrayerSwitch = BossPrayerSwitch(PRAYER_STYLES, SWITCH_DAMAGE, SWITCH_PAUSE_TICKS)
        private val ATTACK_OF = mapOf(HitType.Melee to "melee", HitType.Magic to "fireball", HitType.Ranged to "ribs")
        private val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK

        private val ESTIMATES: Map<String, Any> by lazy { BossSpecLoader.loadAll().first { it.key == KEY }.estimates }

        private fun estimate(name: String): Int = (ESTIMATES.getValue(name) as Number).toInt()

        private val THROUGH_SHIELD: Set<Int> by lazy { TdObjs.throughShield.map { it.id }.toSet() }
    }
}

/** Test counters: his attacks that hit (any style), and how many came before his last fire bomb. */
public object TdFight {
    @Volatile public var attacks: Int = 0
    @Volatile public var bombAfter: Int = -1

    public fun reset() {
        attacks = 0
        bombAfter = -1
    }
}

internal object TdNpcs : NpcReferences() {
    val td_1 = find("tormented_demon_1")
    val td_2 = find("tormented_demon_2")
    val all = listOf(td_1, td_2)
}

internal object TdSpots : SpotanimReferences() {
    val shield_down = find("luc2_undead_demon_shield_deplete_spot")
    val shield_up = find("luc2_undead_demon_shield_restore_spot")
    val bomb_marker = find("luc2_undead_demon_fireball_large_impact")
    val explosion = find("luc2_undead_demon_explosion_fire_spot")
}

/** Wiki "Demonbane weapons" (the weapons) and "Abyssal weapon": through his fire shield. */
internal object TdObjs : ObjReferences() {
    val throughShield =
        listOf(
            "silverlight", "agrith_silverlight_dyed", "darklight", "arclight", "emberlight", "bone_claws", "br_bone_claws",
            "scorching_bow", "purging_staff", "br_purging_staff", "holy_water", "abyssal_whip", "br_abyssal_whip",
            "abyssal_whip_lava", "abyssal_whip_ice", "league_3_whip", "abyssal_tentacle", "league_3_whip_tentacle",
            "br_abyssal_tentacle", "abyssal_bludgeon", "abyssal_dagger", "abyssal_dagger_p", "abyssal_dagger_p+",
            "abyssal_dagger_p++", "bh_abyssal_dagger_imbue", "bh_abyssal_dagger_p_imbue", "bh_abyssal_dagger_p+_imbue",
            "bh_abyssal_dagger_p++_imbue",
        ).map { find(it) }
}
