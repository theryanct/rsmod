package org.rsmod.content.bosses.moons

import java.util.IdentityHashMap
import org.rsmod.api.config.refs.queues
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.vars.setActiveMoveSpeed
import org.rsmod.api.player.vars.varMoveSpeed
import org.rsmod.api.player.worn.WornUnequipOp
import org.rsmod.api.player.worn.WornUnequipResult
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.moons.BlueMoon.COLD_MESSAGE
import org.rsmod.content.bosses.moons.BlueMoon.CURSE_FIRST
import org.rsmod.content.bosses.moons.BlueMoon.CURSE_LOCK
import org.rsmod.content.bosses.moons.BlueMoon.CURSE_SECOND
import org.rsmod.content.bosses.moons.BlueMoon.FAILED_MAX
import org.rsmod.content.bosses.moons.BlueMoon.FORCED_WALK_TICKS
import org.rsmod.content.bosses.moons.BlueMoon.FREED_MESSAGE
import org.rsmod.content.bosses.moons.BlueMoon.FULL_PACK_MESSAGE
import org.rsmod.content.bosses.moons.BlueMoon.HEALS
import org.rsmod.content.bosses.moons.BlueMoon.HEAL_PER_BRAZIER
import org.rsmod.content.bosses.moons.BlueMoon.JOINTS_MESSAGE
import org.rsmod.content.bosses.moons.BlueMoon.KEY
import org.rsmod.content.bosses.moons.BlueMoon.LOCK_MESSAGE
import org.rsmod.content.bosses.moons.BlueMoon.NO_WEAPON_MAX
import org.rsmod.content.bosses.moons.BlueMoon.NO_WEAPON_MESSAGE
import org.rsmod.content.bosses.moons.BlueMoon.NO_WEAPON_MIN
import org.rsmod.content.bosses.moons.BlueMoon.RELIT_MESSAGE
import org.rsmod.content.bosses.moons.BlueMoon.SHARD_RADIUS
import org.rsmod.content.bosses.moons.BlueMoon.STORM_EXTRA_TICKS
import org.rsmod.content.bosses.moons.BlueMoon.TOO_COLD_MESSAGE
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossSolo
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitType
import org.rsmod.game.map.collision.isWalkBlocked
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Blue Moon's own parts ([MoonsOfPerilScript] runs the glyph and the curse's count). Wiki "Blue Moon",
 * "Moons of Peril/Strategies" (Blue Moon):
 * - Her curse: "At 3 stacks ... The cold is starting to get in...", "At 9 stacks ... Your joints are starting to lock
 *   up...", "At 18 stacks, the Curse takes effect ... Your joints lock up as you go to attack. The cold is too much to
 *   bear! After this, 18 stacks are removed": here the player's attack is stopped as the 18th stack comes (they click
 *   again); the original stops the next one.
 * - Full Moon, Weapon Freeze: "The Blue Moon will freeze the player's weapon out of their hands, placing them into one of
 *   three blocks of ice"; "you must punch the ice with Eyatlalli's glyph under it" (the block on the imbued sigil); "The
 *   player is not able to equip other weapons until the block of ice is broken"; "the blocks will periodically plant
 *   shards of ice that will shatter shortly afterwards, dealing light damage"; "Failing to break the block of ice will
 *   deal up to 28 damage". No weapon: "3-15 damage ... With no weapon in hand, your hands begin to freeze over!". Here the
 *   weapon goes to the pack (never lost: a logout or a crash keeps it), and one worn again before the block breaks goes
 *   back to the pack.
 * - New Moon, Frost Storm: "Two braziers at opposing ends of the chamber are extinguished as freezing storms are
 *   conjured. The boss will heal herself five times during the storm, restoring 10 health for each unlit brazier up to a
 *   maximum of 100 hitpoints", the storms "deal damage and force you to walk for two ticks"; "Restoring both braziers
 *   will also remove a portion of stacks from Curse of the Moon".
 * Estimates (the spec's [estimates]: the Wiki gives no number): the specials' lengths, the punches a block takes, the
 * shards' timing, tiles and damage, the storms' number, path and damage, the share of the curse the braziers take.
 * Not built: she stays in sight during the Weapon Freeze (the original hides her).
 */
internal class BlueMoonSpecials(
    private val moons: MoonsOfPerilScript,
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val collision: CollisionFlagMap,
    private val mapClock: MapClock,
    private val players: PlayerList,
    private val unequipOp: WornUnequipOp,
    private val worldRepo: WorldRepository,
) {
    /** Her template: specs/blue_moon.toml (its [estimates] are her specials' numbers). */
    private val spec: BossSpec = BossSpecLoader.load(KEY)

    /**
     * A player in her Weapon Freeze: [punches] on their block so far; [broken] once it breaks. [kept]: their pack had no
     * room for the weapon, so they keep it and their hits on the block count as punches (the Wiki says nothing of a full
     * pack; the weapon is never dropped or lost).
     */
    class Frozen(var punches: Int = 0, var broken: Boolean = false, var told: Boolean = false, var kept: Boolean = false)

    /** One running special of hers. */
    class Special(val full: Boolean, val startedAt: Int) {
        val blocks = ArrayList<Npc>()
        /** The block on the imbued sigil: every player's to break. */
        var theirs: Npc? = null
        val frozen: MutableMap<Player, Frozen> = IdentityHashMap()
        /** Shard tiles and the tick they shatter. */
        val shards = ArrayList<Pair<CoordGrid, Int>>()
        val storms = ArrayList<Storm>()
        var heals: Int = 0
    }

    class Storm(val npc: Npc, val dz: Int, val hit: MutableSet<Player> = mutableSetOf())

    private val specials = IdentityHashMap<MoonsOfPerilScript.Fight, Special>()
    /** A player a storm made walk: the tick they may run again, and their run setting from before the first hit. */
    class Walking(var until: Int, val before: MoveSpeed)

    /** Players walking off a storm's hit. */
    private val walking = IdentityHashMap<Player, Walking>()

    /** [player]'s run setting back as it was before the storm, if a storm made them walk. */
    private fun restoreSpeed(player: Player) {
        val walk = walking.remove(player) ?: return
        if (player.isSlotAssigned) player.setActiveMoveSpeed(walk.before)
    }

    fun ScriptContext.bind() {
        onOpLoc1(MoonLocs.brazier_unlit) { light(player, it.loc.coords) }
        for (type in MoonNpcs.ice_blocks) {
            // A block never fights back: it has no attack.
            onNpcQueue(type, queues.com_retaliate_player) {}
            onModifyNpcHit(type) {
                val from = if (hit.isFromPlayer) hit.sourceUid?.let { PlayerUid(it).resolve(players) } else null
                if (from != null) punch(npc, from, hit.type)
                // The blocks' own health never counts: only the punches do.
                hit.damage = 0
            }
        }
    }

    private fun estimate(name: String): Int = (spec.estimates.getValue(name) as Number).toInt()

    fun specialOf(fight: MoonsOfPerilScript.Fight): Special? = specials[fight]

    fun start(fight: MoonsOfPerilScript.Fight, full: Boolean) {
        val special = Special(full, mapClock.cycle)
        specials[fight] = special
        if (full) freeze(fight, special) else storm(fight, special)
    }

    fun tick(fight: MoonsOfPerilScript.Fight, now: Int) {
        for (player in walking.filterValues { it.until <= now }.keys) restoreSpeed(player)
        val special = specials[fight] ?: return
        val age = now - special.startedAt
        if (special.full) freezeTick(fight, special, age, now) else stormTick(fight, special, age)
    }

    fun end(fight: MoonsOfPerilScript.Fight) {
        val special = specials.remove(fight) ?: return
        clear(special)
        for (player in fight.fighters.keys) braziers(player, lit = true)
    }

    private fun clear(special: Special) {
        for (npc in special.blocks + special.storms.map { it.npc }) if (npc.isSlotAssigned) runCatching { npcRepo.del(npc, Int.MAX_VALUE) }
        special.blocks.clear()
        special.storms.clear()
        special.shards.clear()
        special.frozen.clear()
    }

    private fun done(fight: MoonsOfPerilScript.Fight, special: Special) {
        clear(special)
        specials.remove(fight)
        for (player in moons.inside(fight)) braziers(player, lit = true)
        moons.specialDone(fight)
    }

    /** [player] left [fight]: nothing of her specials holds them (their braziers show lit again). */
    fun left(fight: MoonsOfPerilScript.Fight, player: Player) {
        specials[fight]?.frozen?.remove(player)
        if (player.isSlotAssigned) braziers(player, lit = true)
        restoreSpeed(player)
    }

    /* The curse */

    fun cursed(fight: MoonsOfPerilScript.Fight, player: Player, fighter: MoonsOfPerilScript.Fighter, before: Int) {
        val now = fighter.curse
        if (before < CURSE_FIRST && now >= CURSE_FIRST && fighter.cursesTold < 1) {
            fighter.cursesTold = 1
            player.mes(COLD_MESSAGE)
        }
        if (before < CURSE_SECOND && now >= CURSE_SECOND && fighter.cursesTold < 2) {
            fighter.cursesTold = 2
            player.mes(JOINTS_MESSAGE)
        }
        if (now >= CURSE_LOCK) {
            fighter.curse = now - CURSE_LOCK
            fighter.cursesTold = 0
            player.clearInteraction()
            player.mes(LOCK_MESSAGE)
        }
    }

    /* Weapon Freeze (full moon) */

    private fun freeze(fight: MoonsOfPerilScript.Fight, special: Special) {
        // Three blocks on the glyph's sigil (the full moon's, as her six attacks bring it) and the two beside it; the one
        // under the glyph is everyone's.
        val sigils = MoonsOfPerilScript.SIGILS
        for ((i, step) in listOf(-1, 0, 1).withIndex()) {
            val focus = (fight.focus + step + sigils) % sigils
            val block = Npc(npcTypes[MoonNpcs.ice_blocks[i]], MoonsOfPerilScript.glyphTile(fight.moon, focus))
            npcRepo.add(block, estimate("freeze_ticks") + 2)
            block.noneMode()
            special.blocks += block
            if (step == 0) special.theirs = block
        }
        for (player in moons.inside(fight)) {
            special.frozen[player] = Frozen()
            val slot = Wearpos.RightHand.slot
            if (player.worn[slot] == null) {
                player.mes(NO_WEAPON_MESSAGE)
                player.queueHit(fight.npc, 1, HitType.Typeless, random.of(NO_WEAPON_MIN, NO_WEAPON_MAX))
            } else if (unequipOp.unequip(player, slot, player.worn, player.inv) != WornUnequipResult.Success) {
                special.frozen.getValue(player).kept = true
                player.mes(FULL_PACK_MESSAGE)
            }
        }
    }

    private fun punch(block: Npc, player: Player, type: HitType) {
        val special = specials.values.firstOrNull { block in it.blocks } ?: return
        val frozen = special.frozen[player] ?: return
        if (frozen.broken || block !== special.theirs) return
        // A punch: a melee hit with no weapon worn; one who kept their weapon (a full pack) hits the block with it.
        if (!frozen.kept && (type != HitType.Melee || player.worn[Wearpos.RightHand.slot] != null)) return
        frozen.punches++
        if (frozen.punches >= estimate("block_punches")) {
            frozen.broken = true
            player.mes(FREED_MESSAGE)
        }
    }

    private fun freezeTick(fight: MoonsOfPerilScript.Fight, special: Special, age: Int, now: Int) {
        for ((player, frozen) in special.frozen) {
            if (frozen.broken || frozen.kept || !player.isSlotAssigned) continue
            // No weapon until the block breaks: one worn again goes back to the pack (with no room, it stays worn).
            val slot = Wearpos.RightHand.slot
            if (player.worn[slot] != null) {
                if (unequipOp.unequip(player, slot, player.worn, player.inv) != WornUnequipResult.Success) {
                    frozen.kept = true
                    player.mes(FULL_PACK_MESSAGE)
                    continue
                }
                if (!frozen.told) player.mes(TOO_COLD_MESSAGE)
                frozen.told = true
            }
        }
        val every = estimate("shard_every_ticks")
        if (age > 0 && age % every == 0 && age < estimate("freeze_ticks")) plant(fight, special, now)
        for ((tile, at) in special.shards.filter { it.second <= now }) {
            for (player in moons.inside(fight)) if (player.coords == tile) player.queueHit(fight.npc, 1, HitType.Typeless, random.of(1, estimate("shard_max")))
        }
        special.shards.removeAll { it.second <= now }
        if (age < estimate("freeze_ticks")) return
        for ((player, frozen) in special.frozen) {
            if (!frozen.broken && player.isSlotAssigned && player.hitpoints > 0 && spec.contains(player.coords)) {
                player.queueHit(fight.npc, 1, HitType.Typeless, random.of(1, FAILED_MAX))
            }
        }
        done(fight, special)
    }

    /** Shards under each player and around them, shattering [shard_land_ticks] later. */
    private fun plant(fight: MoonsOfPerilScript.Fight, special: Special, now: Int) {
        val at = now + estimate("shard_land_ticks")
        for (player in moons.inside(fight)) {
            val tiles = mutableSetOf(player.coords)
            repeat(estimate("shards_around")) {
                val t = player.coords.translate(random.of(-SHARD_RADIUS, SHARD_RADIUS), random.of(-SHARD_RADIUS, SHARD_RADIUS))
                if (spec.contains(t) && !collision.isWalkBlocked(t)) tiles += t
            }
            for (t in tiles) {
                worldRepo.spotanimMap(MoonSpots.shard, t)
                special.shards += t to at
            }
        }
    }

    /* Frost Storm (new moon) */

    private fun storm(fight: MoonsOfPerilScript.Fight, special: Special) {
        for (player in moons.inside(fight)) braziers(player, lit = false)
    }

    private fun stormTick(fight: MoonsOfPerilScript.Fight, special: Special, age: Int) {
        val inside = moons.inside(fight)
        for (storm in special.storms.toList()) step(fight, special, storm, inside)
        if (age % estimate("storm_spawn_ticks") == 0 && age < estimate("storm_ticks")) spawnStorm(special)
        val healEvery = estimate("storm_ticks") / HEALS
        if (age > 0 && age % healEvery == 0 && special.heals < HEALS) {
            special.heals++
            val unlit = inside.maxOfOrNull { unlit(it) } ?: 0
            val npc = fight.npc
            if (unlit > 0 && npc.hitpoints > 0) {
                val amount = BossSolo.heal(npc, unlit * HEAL_PER_BRAZIER)
                npc.hitpoints = (npc.hitpoints + amount).coerceAtMost(npc.baseHitpointsLvl)
            }
        }
        if (age >= estimate("storm_ticks")) done(fight, special)
    }

    /** A storm from the chamber's south or north edge, at a random column, crossing it a tile a tick. */
    private fun spawnStorm(special: Special) {
        val sw = checkNotNull(spec.arena.southWest)
        val ne = checkNotNull(spec.arena.northEast)
        val x = random.of(sw.x + 1, ne.x - 1)
        val north = random.of(2) == 0
        val start = CoordGrid(x, if (north) ne.z - 1 else sw.z + 1, sw.level)
        if (collision.isWalkBlocked(start)) return
        val npc = Npc(npcTypes[MoonNpcs.storm], start)
        npcRepo.add(npc, estimate("storm_ticks") + STORM_EXTRA_TICKS)
        npc.noneMode()
        special.storms += Storm(npc, if (north) -1 else 1)
    }

    private fun step(fight: MoonsOfPerilScript.Fight, special: Special, storm: Storm, inside: List<Player>) {
        val npc = storm.npc
        for (player in inside) {
            if (player.coords != npc.coords || !storm.hit.add(player)) continue
            player.queueHit(fight.npc, 1, HitType.Typeless, random.of(1, estimate("storm_max")))
            val until = mapClock.cycle + FORCED_WALK_TICKS
            val walk = walking[player]
            // A second storm keeps the setting from before the first.
            if (walk != null) walk.until = until else walking[player] = Walking(until, player.varMoveSpeed)
            player.setActiveMoveSpeed(MoveSpeed.Walk)
        }
        val next = npc.coords.translate(0, storm.dz)
        if (!spec.contains(next) || collision.isWalkBlocked(next)) {
            special.storms -= storm
            if (npc.isSlotAssigned) runCatching { npcRepo.del(npc, Int.MAX_VALUE) }
            return
        }
        PathingEntityCommon.telejump(npc, collision, next)
    }

    private fun unlit(player: Player): Int = player.vars[MoonVarBits.brazier_left] + player.vars[MoonVarBits.brazier_right]

    private fun braziers(player: Player, lit: Boolean) {
        val value = if (lit) 0 else 1
        VarPlayerIntMapSetter.set(player, MoonVarBits.brazier_left, value)
        VarPlayerIntMapSetter.set(player, MoonVarBits.brazier_right, value)
    }

    /** The unlit brazier's Light: the one on the west (left) or the east (right) of her chamber. */
    private fun light(player: Player, at: CoordGrid) {
        val fight = moons.fightOf(player) ?: return
        val left = at.x < fight.moon.southWest.x
        VarPlayerIntMapSetter.set(player, if (left) MoonVarBits.brazier_left else MoonVarBits.brazier_right, 0)
        player.mes(RELIT_MESSAGE)
        if (unlit(player) == 0) {
            val fighter = moons.fighter(fight, player)
            fighter.curse = fighter.curse * (100 - estimate("braziers_curse_percent")) / 100
        }
    }
}

/** The Blue Moon's numbers and lines ([BlueMoonSpecials]). */
public object BlueMoon {
    /** Her spec's key (specs/blue_moon.toml). */
    public const val KEY: String = "blue_moon"
    public const val CURSE_FIRST: Int = 3
    public const val CURSE_SECOND: Int = 9
    public const val CURSE_LOCK: Int = 18
    public const val NO_WEAPON_MIN: Int = 3
    public const val NO_WEAPON_MAX: Int = 15
    public const val FAILED_MAX: Int = 28
    public const val HEALS: Int = 5
    public const val HEAL_PER_BRAZIER: Int = 10
    public const val FORCED_WALK_TICKS: Int = 2
    /** Estimate (the Wiki gives no number): how far around a player the shards fall. */
    public const val SHARD_RADIUS: Int = 2
    /** Estimate: how long past the storm a storm npc may stay before it is removed (it is removed once off the room). */
    public const val STORM_EXTRA_TICKS: Int = 40

    private const val COLOUR = "<col=00e6e6>"
    public const val COLD_MESSAGE: String = "${COLOUR}The Blue Moon pierces your defence. The cold is starting to get in...</col>"
    public const val JOINTS_MESSAGE: String = "${COLOUR}The Blue Moon pierces your defence. Your joints are starting to lock up...</col>"
    public const val LOCK_MESSAGE: String = "${COLOUR}Your joints lock up as you go to attack. The cold is too much to bear!</col>"
    public const val NO_WEAPON_MESSAGE: String = "${COLOUR}With no weapon in hand, your hands begin to freeze over!</col>"
    /** Authored (not Wiki). */
    public const val FREED_MESSAGE: String = "You break the ice: your hands can hold a weapon again."
    public const val TOO_COLD_MESSAGE: String = "Your hands are too cold to hold a weapon until the ice breaks."
    public const val RELIT_MESSAGE: String = "The brazier burns again."
    public const val FULL_PACK_MESSAGE: String = "Your pack is full: you keep your weapon, so break the ice with it."
}

internal object MoonSpots : SpotanimReferences() {
    /** The Weapon Freeze's ice shards, where they will shatter. */
    val shard = find("vfx_djinn_ice_floor_spawn_01")
}
