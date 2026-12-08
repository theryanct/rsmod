package org.rsmod.content.bosses.grotesqueguardians

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.death.NpcDropRolls
import org.rsmod.api.death.NpcDropTables
import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.modifier.NoopPlayerHitModifier
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.slayerLvl
import org.rsmod.api.player.tools.hasAnyTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Grotesque Guardians, Dusk and Dawn, on the Slayer Tower roof (OSRS Wiki "Grotesque
 * Guardians", "/Strategies", "Dusk", "Dawn", "Roof Entrance", "Brittle key"; specs/
 * grotesque_guardians.toml: stats, arena, drops).
 *
 * - The roof entrance (top floor of the tower): a brittle key used on it once ("Unlock", or the key
 *   on it) is absorbed and unlocks it for good (varbit gargboss_unlocked_roof; the multiloc then
 *   shows the open entrance). Going through needs 75 Slayer; no Slayer task (Ryan's per-visit rule,
 *   the key is the one-time unlock). The roof exit (Escape / Quick-escape) leads back.
 * - Ringing the Cloister Bell wakes them (Quick-start from 5 kills). One fight at a time on the
 *   static roof; leaving, dying or logging out resets it (the arena's reset).
 * - Phases 1-3: Dusk slashes (max 15; Protect from Melee takes 80% off). Dawn throws two ranged
 *   hits (max 9 each) or kicks in melee reach (max 15).
 * - Phase 1: Dusk can't be hurt; Dawn is airborne (Ranged, Magic or a halberd only). Her stone ball:
 *   a 3x3 that freezes for 10 ticks and hits up to 15. Below 55% health she ascends.
 * - Phase 2: Dusk, melee only. After a swing he charges his blinding attack: anyone next to or under
 *   him is knocked back for high 20s. Standing under him tramples (up to 40). Dawn drops rockfalls:
 *   9-10 3x3 rocks at four speeds, up to 22 at the edge, a direct hit also stuns 10 ticks. Below 55%
 *   Dusk flies west.
 * - Phase 3: lightning vortices (one on the player) hit 5-10 a tick on or next to them; then Dawn is
 *   back (Dusk can't be hurt again) and sends three energy spheres that heal her 90 each unless the
 *   player walks into them first. Below 10 health: rock hammer (or the Gargoyle Smasher unlock).
 * - Phase 4: Dusk absorbs her (Attack 300, Strength/Magic/Ranged 250, Defence 150, size 6): his
 *   prison drags the player into a 3x3 of flames with one gap; still inside after 5 ticks takes up
 *   to 65, which heals him (he can't be hurt during the first one). Melee (max 26) or two orbs (max
 *   15; the first, when accurate, is 60% of the max, halved by the right prayer). Trample again.
 *   Below 10 health: rock hammer. Two rolls on the main drop table (drop_tables.tsv 7888 + 7889).
 *
 * Authored (not Wiki), see BACKLOG: no cutscene (Ring starts at once), where they stand and land,
 * the stone ball / rockfall / prison cadences and tile picks, the lightning count and length, the
 * sphere charge timings, the statues staying on their plinths, no attack animations, the blinding's warning line and knockback distance, Dawn's ranged prayer
 * reduction (Dusk's 55%), and the visuals (map spotanims, no models for flames or spheres).
 */
public class GrotesqueGuardiansScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val worldRepo: WorldRepository,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
    private val death: NpcDeath,
    private val dropTables: NpcDropTables,
    private val eventBus: EventBus,
    private val accuracy: AccuracyFormulae,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    /** A stone ball ([ball]: its whole 3x3 is encased) or a rockfall rock (only a direct hit stuns). */
    private class Rock(val tile: CoordGrid, val at: Int, val ball: Boolean, val max: Int)

    private class Sphere(val tile: CoordGrid, val readyAt: Int)

    private class Prison(val center: CoordGrid, val gap: CoordGrid, val at: Int)

    private class Fight(val player: Player, var dusk: Npc, val dawn: Npc) {
        var phase = 1
        var tick = 0
        var duskSwings = 0
        var blindAt = -1
        var dawnAttacks = 0
        val rocks = ArrayList<Rock>()
        var nextRockfall = 0
        var lightningEnd = -1
        val vortices = ArrayList<Pair<CoordGrid, Int>>()
        val spheres = ArrayList<Sphere>()
        var prison: Prison? = null
        var nextPrison = -1
        var prisonGuard = false
        var lastTrample = -TRAMPLE_EVERY
        var finalFirstAttack = true
    }

    // transient: the roof's one live fight; a restart or the arena's reset (leave, death, logout)
    // ends it, and the guardians wake again from the bell.
    private var fight: Fight? = null

    private val halberds: List<ObjType> by lazy {
        objTypes.values.filter { it.internalName?.contains("halberd") == true }
    }

    override fun ScriptContext.startup() {
        onOpLoc2(GgLocs.entrance_locked) { unlock() }
        onOpLocU(GgLocs.entrance_locked, GgObjs.brittle_key) { unlock() }
        onOpLoc1(GgLocs.entrance_unlocked) { goUp() }
        onOpLoc1(GgLocs.exit) { leave() }
        onOpLoc2(GgLocs.exit) { leave() }
        onOpLoc1(GgLocs.bell) { ring(quick = false) }
        onOpLoc1(GgLocs.bell_quick) { ring(quick = false) }
        onOpLoc2(GgLocs.bell_quick) { ring(quick = true) }

        NpcAttackChoosers.register(DUSK) { npc, target -> duskAttack(npc, target) }
        NpcAttackChoosers.register(DAWN) { npc, target -> dawnAttack(npc, target) }
        NpcAttackChoosers.register(DUSK_FINAL) { npc, target -> finalAttack(npc, target) }

        // Immunities and the gargoyle floor (never below 1 Hitpoint; the hammer finishes them).
        onModifyNpcHit(GgNpcs.dusk) { hit.damage = 0 }
        onModifyNpcHit(GgNpcs.dusk_p3) { hit.damage = 0 }
        onModifyNpcHit(GgNpcs.dawn) {
            val f = fight
            if (f == null || f.phase != 1 || (hit.type == HitType.Melee && !halberd(hit))) hit.damage = 0
            floor(npc, hit)
        }
        onModifyNpcHit(GgNpcs.dusk_p2) {
            if (hit.type != HitType.Melee) hit.damage = 0
            floor(npc, hit)
        }
        onModifyNpcHit(GgNpcs.dawn_p3) { floor(npc, hit) }
        onModifyNpcHit(GgNpcs.dusk_final) {
            if (hit.type != HitType.Melee || fight?.prisonGuard == true) hit.damage = 0
            floor(npc, hit)
        }
        // The toolkit owns these npcs' hit events (BossDef npcs): phase changes and the smasher.
        BossHitHooks.register(DAWN, KEY) { if (npc.hitpoints * 100 < npc.baseHitpointsLvl * PHASE_PERCENT) ascend() }
        BossHitHooks.register(DUSK_P2, KEY) { if (npc.hitpoints * 100 < npc.baseHitpointsLvl * PHASE_PERCENT) lightning() }
        BossHitHooks.register(DAWN_P3, KEY) { smasher(npc, hit.resolvePlayerSource(players)) }
        BossHitHooks.register(DUSK_FINAL, KEY) { smasher(npc, hit.resolvePlayerSource(players)) }
        for (form in listOf(GgNpcs.dusk, GgNpcs.dusk_p2, GgNpcs.dusk_p3, GgNpcs.dusk_final, GgNpcs.dawn, GgNpcs.dawn_p3)) {
            for (tool in GgObjs.hammers) onOpNpcU(form, tool) { useHammer(it.npc) }
        }
        onNpcQueue(GgNpcs.dawn_p3, queues.death) {
            death.deathNoDrops(this)
            absorbed()
        }
        onNpcQueue(GgNpcs.dusk_final, queues.death) {
            val hero = fight?.player
            death.deathWithDrops(this)
            if (hero != null) {
                secondRoll(npc, hero)
                // The bell's multiloc shows Quick-start from 5 kills (cache: loc 31669 on this varp).
                VarPlayerIntMapSetter.set(hero, GgVarps.total_kills, hero.vars[GgVarps.total_kills] + 1)
            }
            end(despawn = false)
        }
        onPlayerSoftTimer(GgTimers.tick) { tick(player) }
        BossArenas.onReset(KEY) { end(despawn = true) }
    }

    /* The roof entrance, the exit and the bell */

    private suspend fun ProtectedAccess.unlock() {
        if (player.vars[GgVarbits.unlocked_roof] != 0) return goUp()
        if (GgObjs.brittle_key !in inv) {
            mes("You don't have anything to unlock the gateway with.")
            return
        }
        invDel(inv, GgObjs.brittle_key, 1)
        VarPlayerIntMapSetter.set(player, GgVarbits.unlocked_roof, 1)
        objbox(GgObjs.brittle_key, "You use the key and it is absorbed by the gateway as it activates...")
    }

    private fun ProtectedAccess.goUp() {
        if (player.slayerLvl < SLAYER_LEVEL) {
            mes("You need a Slayer level of $SLAYER_LEVEL to go up there.") // Authored (not Wiki).
            return
        }
        mes("You enter the passageway, and it takes you to the roof of the tower.")
        telejump(ROOF_LANDING)
        BossArenas.enter(player, KEY)
    }

    private fun ProtectedAccess.leave() {
        telejump(ROOF_OUTSIDE)
    }

    private fun ProtectedAccess.ring(quick: Boolean) {
        if (fight != null) {
            mes("The guardians are already awake.") // Authored (not Wiki).
            return
        }
        if (quick && player.vars[GgVarps.total_kills] < QUICK_START_KC) return
        start(player)
    }

    private fun start(player: Player) {
        val dusk = place(GgNpcs.dusk, DUSK_SPAWN)
        val dawn = place(GgNpcs.dawn, DAWN_SPAWN)
        val f = Fight(player, dusk, dawn)
        fight = f
        player.mes("The Grotesque Guardians awaken!") // Authored (not Wiki): the cutscene.
        player.softTimer(GgTimers.tick, 1)
        dusk.opPlayer2(player, aiInteractions)
        dawn.opPlayer2(player, aiInteractions)
        GgFight.started++
    }

    private fun place(type: NpcType, at: CoordGrid): Npc {
        val npc = Npc(npcTypes[type], at)
        npcRepo.add(npc, Int.MAX_VALUE)
        return npc
    }

    private fun remove(npc: Npc) {
        if (npc.isSlotAssigned) runCatching { npcRepo.del(npc, Int.MAX_VALUE) }
    }

    /** The fight is over: a kill ([despawn] false: Dusk died) or the arena's reset. */
    private fun end(despawn: Boolean) {
        val f = fight ?: return
        fight = null
        f.player.clearSoftTimer(GgTimers.tick)
        remove(f.dawn)
        if (despawn || f.dusk.hitpoints > 0) remove(f.dusk)
    }

    /* Phase changes */

    /** Phase 1 -> 2: Dawn flies up out of reach; Dusk wakes up. */
    private fun ascend() {
        val f = fight ?: return
        if (f.phase != 1) return
        f.phase = 2
        f.dawn.resetMode()
        f.dawn.hideAllOps()
        f.dawn.telejump(collision, DAWN_PERCH)
        transform(f.dusk, GgNpcs.dusk_p2)
        f.duskSwings = 0
        f.nextRockfall = f.tick + ROCKFALL_FIRST
        f.dusk.opPlayer2(f.player, aiInteractions)
        GgFight.phases += 2
    }

    /** Phase 2 -> 3: Dusk flies west; the lightning, then Dawn comes down. */
    private fun lightning() {
        val f = fight ?: return
        if (f.phase != 2) return
        f.phase = 3
        f.rocks.clear()
        f.blindAt = -1
        transform(f.dusk, GgNpcs.dusk_p3)
        f.dusk.resetMode()
        f.dusk.telejump(collision, DUSK_WEST)
        f.lightningEnd = f.tick + LIGHTNING_TICKS
        val tiles = LinkedHashSet<CoordGrid>()
        tiles += f.player.coords
        var tries = 0
        while (tiles.size < VORTICES && tries++ < VORTICES * 20) {
            val c = randomRoofTile(margin = 1)
            if (tiles.none { it.chebyshevDistance(c) == 0 }) tiles += c
        }
        for (tile in tiles) {
            f.vortices += tile to f.tick + VORTEX_WARNING
            worldRepo.spotanimMap(GgSpots.vortex, tile)
        }
        GgFight.vortices += tiles.size
        GgFight.phases += 3
    }

    /** End of the lightning: Dawn is back, and her three spheres start charging. */
    private fun descend(f: Fight) {
        f.vortices.clear()
        f.lightningEnd = -1
        transform(f.dawn, GgNpcs.dawn_p3)
        f.dawn.telejump(collision, DAWN_SPAWN)
        f.dawn.showAllOps()
        f.dawn.opPlayer2(f.player, aiInteractions)
        f.dusk.opPlayer2(f.player, aiInteractions)
        repeat(SPHERES) {
            val tile = randomRoofTile(margin = 2)
            f.spheres += Sphere(tile, f.tick + SPHERE_CHARGE_TICKS)
            worldRepo.spotanimMap(GgSpots.sphere_small, tile)
        }
        GgFight.spheres += SPHERES
    }

    /** Dawn shattered (phase 3 -> 4): Dusk absorbs her and drags the player into his prison. */
    private fun absorbed() {
        val f = fight ?: return
        if (f.phase != 3) return
        f.phase = 4
        f.spheres.clear()
        val old = f.dusk
        val hp = old.hitpoints
        val at = DUSK_FINAL_SPAWN
        remove(old)
        val final = place(GgNpcs.dusk_final, at)
        final.hitpoints = hp.coerceIn(1, final.baseHitpointsLvl)
        f.dusk = final
        f.prisonGuard = true
        f.finalFirstAttack = true
        prison(f)
        GgFight.phases += 4
    }

    private fun transform(npc: Npc, form: NpcType) {
        val hp = npc.hitpoints
        val type = npcTypes[form]
        npc.transmog(type, Int.MAX_VALUE)
        npc.copyStats(type)
        npc.hitpoints = hp
    }

    /* Attacks */

    private fun duskAttack(npc: Npc, target: Player): NpcAttackChoice? {
        val f = fight ?: return null
        if (npc !== f.dusk) return null
        if (!inReach(npc, target)) return null
        if (f.phase == 2 && f.blindAt < 0 && f.duskSwings >= BLIND_AFTER_SWINGS) {
            f.duskSwings = 0
            return NpcAttackChoice.Special(ATTACK_SPEED) { _, player ->
                f.blindAt = f.tick + BLIND_DELAY
                // Authored (not Wiki): the Wiki's cue is his missing wing glowing.
                player.mes("Dusk's missing wing begins to glow...")
                GgFight.blindCharges++
            }
        }
        return NpcAttackChoice.Special(ATTACK_SPEED) { boss, player ->
            f.duskSwings++
            melee(boss, player, DUSK_MAX, MELEE_PRAYER_PERCENT)
        }
    }

    private fun dawnAttack(npc: Npc, target: Player): NpcAttackChoice? {
        val f = fight ?: return null
        if (npc !== f.dawn) return null
        // Airborne in phase 2 (and gone in 4): she only drops rocks, from the tick.
        if (f.phase == 2 || f.phase == 4) return NpcAttackChoice.Special(ATTACK_SPEED) { _, _ -> }
        if (f.phase == 3 && f.lightningEnd >= 0) return NpcAttackChoice.Special(ATTACK_SPEED) { _, _ -> }
        f.dawnAttacks++
        if (f.dawnAttacks % STONE_BALL_EVERY == 0) {
            return NpcAttackChoice.Special(ATTACK_SPEED) { _, player ->
                f.rocks += Rock(player.coords, f.tick + STONE_BALL_FLIGHT, ball = true, max = STONE_BALL_MAX)
                worldRepo.spotanimMap(GgSpots.stone_ball, player.coords)
                GgFight.stoneBalls++
            }
        }
        if (inReach(npc, target) && random.of(KICK_CHANCE) == 0) {
            return NpcAttackChoice.Special(ATTACK_SPEED) { boss, player -> melee(boss, player, DAWN_KICK_MAX, MELEE_PRAYER_PERCENT) }
        }
        return NpcAttackChoice.Special(ATTACK_SPEED) { boss, player ->
            orbs(boss, player, DAWN_RANGED_MAX, firstFixed = false)
        }
    }

    private fun finalAttack(npc: Npc, target: Player): NpcAttackChoice? {
        val f = fight ?: return null
        if (npc !== f.dusk || f.prison != null) return NpcAttackChoice.Special(ATTACK_SPEED) { _, _ -> }
        val reach = inReach(npc, target)
        val melee =
            if (!reach) {
                false
            } else if (f.finalFirstAttack) {
                // Mod Ash: the first attack doubles the chance of the style the prayer doesn't block.
                val prayingMelee = target.vars[varbits.protect_from_melee] != 0
                val prayingRanged = target.vars[varbits.protect_from_missiles] != 0
                when {
                    prayingMelee && !prayingRanged -> random.of(3) == 0
                    prayingRanged && !prayingMelee -> random.of(3) != 0
                    else -> random.of(2) == 0
                }
            } else {
                random.of(2) == 0
            }
        f.finalFirstAttack = false
        return if (melee) {
            NpcAttackChoice.Special(ATTACK_SPEED) { boss, player -> melee(boss, player, FINAL_MELEE_MAX, MELEE_PRAYER_PERCENT) }
        } else {
            NpcAttackChoice.Special(ATTACK_SPEED) { boss, player -> orbs(boss, player, FINAL_RANGED_MAX, firstFixed = true) }
        }
    }

    private fun melee(boss: Npc, player: Player, max: Int, prayerPercent: Int) {
        val accurate = accuracy.rollMeleeAccuracy(boss, player, MeleeAttackType.Slash, random)
        var damage = if (accurate) random.of(0, max) else 0
        if (player.vars[varbits.protect_from_melee] != 0) damage = damage * (100 - prayerPercent) / 100
        player.queueHit(boss, 1, HitType.Melee, damage, modifier = NoopPlayerHitModifier)
        GgFight.melees++
    }

    /** Two ranged hits; [firstFixed]: the final Dusk's first orb is 60% of the max when accurate. */
    private fun orbs(boss: Npc, player: Player, max: Int, firstFixed: Boolean) {
        val praying = player.vars[varbits.protect_from_missiles] != 0
        for (orb in 0 until 2) {
            val accurate = accuracy.rollRangedAccuracy(boss, player, random)
            var damage =
                when {
                    !accurate -> 0
                    firstFixed && orb == 0 -> max * FIRST_ORB_PERCENT / 100
                    else -> random.of(0, max)
                }
            if (praying) {
                damage = if (firstFixed && orb == 0) damage / 2 else damage * (100 - RANGED_PRAYER_PERCENT) / 100
            }
            player.queueHit(boss, 2 + orb, HitType.Ranged, damage, modifier = NoopPlayerHitModifier)
        }
        GgFight.orbs++
    }

    /* The per-tick work */

    private fun tick(player: Player) {
        val f = fight
        if (f == null || f.player !== player) {
            player.clearSoftTimer(GgTimers.tick)
            return
        }
        f.tick++
        val now = f.tick
        if (f.phase == 2 && now >= f.nextRockfall) rockfall(f)
        f.rocks.removeAll { rock -> if (rock.at <= now) land(f, rock) else false }
        if (f.blindAt in 1..now) blind(f)
        if (f.phase == 2 || f.phase == 4) trample(f)
        if (f.phase == 3 && f.lightningEnd >= 0) {
            vortexDamage(f)
            if (now >= f.lightningEnd) descend(f)
        }
        if (f.phase == 3 && f.spheres.isNotEmpty()) spheres(f)
        if (f.phase == 4) {
            f.prison?.let { if (now >= it.at) releasePrison(f, it) }
            if (f.prison == null && f.nextPrison in 1..now) prison(f)
        }
    }

    private fun rockfall(f: Fight) {
        f.nextRockfall = f.tick + ROCKFALL_EVERY
        val count = random.of(ROCKS_MIN, ROCKS_MAX)
        val tiles = LinkedHashSet<CoordGrid>()
        tiles += f.player.coords
        var tries = 0
        while (tiles.size < count && tries++ < count * 20) tiles += randomRoofTile(margin = 1)
        for (tile in tiles) {
            // The Wiki's "four different speeds".
            val speed = ROCK_SPEEDS[random.of(ROCK_SPEEDS.size)]
            f.rocks += Rock(tile, f.tick + speed, ball = false, max = ROCK_MAX)
            worldRepo.spotanimMap(GgSpots.shadow, tile)
        }
        GgFight.rockfalls++
    }

    private fun land(f: Fight, rock: Rock): Boolean {
        val player = f.player
        if (player.coords.level != rock.tile.level) return true
        val distance = player.coords.chebyshevDistance(rock.tile)
        if (distance > 1) return true
        player.queueHit(f.dawn, 0, HitType.Typeless, random.of(0, rock.max), modifier = NoopPlayerHitModifier)
        // A stone ball encases anyone in its 3x3; a rock only stuns on a direct hit.
        if (rock.ball || distance == 0) player.freeze(STUN_TICKS)
        GgFight.rockHits++
        return true
    }

    private fun blind(f: Fight) {
        f.blindAt = -1
        val dusk = f.dusk
        val player = f.player
        if (distanceToFootprint(dusk, player.coords) > 1) return
        player.queueHit(dusk, 0, HitType.Typeless, random.of(BLIND_MIN, BLIND_MAX), modifier = NoopPlayerHitModifier)
        knockback(dusk, player)
        GgFight.blinds++
    }

    private fun knockback(from: Npc, player: Player) {
        val center = from.coords.translate(from.visType.size / 2, from.visType.size / 2)
        val dx = Integer.signum(player.coords.x - center.x)
        val dz = Integer.signum(player.coords.z - center.z)
        for (step in KNOCKBACK downTo 1) {
            val dest = player.coords.translate(dx * step, dz * step)
            if (walkable(dest) && inArena(dest)) {
                PathingEntityCommon.telejump(player, collision, dest)
                return
            }
        }
    }

    private fun trample(f: Fight) {
        val player = f.player
        if (distanceToFootprint(f.dusk, player.coords) != 0) return
        if (f.tick - f.lastTrample < TRAMPLE_EVERY) return
        f.lastTrample = f.tick
        player.queueHit(f.dusk, 0, HitType.Typeless, random.of(0, TRAMPLE_MAX), modifier = NoopPlayerHitModifier)
        GgFight.tramples++
    }

    private fun vortexDamage(f: Fight) {
        val player = f.player
        val now = f.tick
        val hit = f.vortices.any { (tile, from) -> now >= from && player.coords.chebyshevDistance(tile) <= 1 }
        if (!hit) return
        player.queueHit(f.dusk, 0, HitType.Typeless, random.of(VORTEX_MIN, VORTEX_MAX), modifier = NoopPlayerHitModifier)
        GgFight.vortexHits++
    }

    private fun spheres(f: Fight) {
        val player = f.player
        val now = f.tick
        val iterator = f.spheres.iterator()
        while (iterator.hasNext()) {
            val sphere = iterator.next()
            if (player.coords == sphere.tile) {
                iterator.remove()
                player.mes("You absorb the energy sphere.") // Authored (not Wiki).
                GgFight.absorbed++
                continue
            }
            if (now >= sphere.readyAt) {
                iterator.remove()
                val dawn = f.dawn
                dawn.hitpoints = minOf(dawn.baseHitpointsLvl, dawn.hitpoints + SPHERE_HEAL)
                GgFight.healed++
                continue
            }
            // Three charge stages, shown again each stage (map spotanims do not persist).
            val left = sphere.readyAt - now
            if (left % SPHERE_STAGE_TICKS == 0) {
                val stage = (SPHERE_CHARGE_TICKS - left) / SPHERE_STAGE_TICKS
                val spot = if (stage <= 0) GgSpots.sphere_small else if (stage == 1) GgSpots.sphere_med else GgSpots.sphere_large
                worldRepo.spotanimMap(spot, sphere.tile)
            }
        }
    }

    private fun prison(f: Fight) {
        val player = f.player
        val center = randomRoofTile(margin = 2)
        val ring = ArrayList<CoordGrid>()
        for (dx in -1..1) for (dz in -1..1) if (dx != 0 || dz != 0) ring += center.translate(dx, dz)
        val gap = ring[random.of(ring.size)]
        PathingEntityCommon.telejump(player, collision, center)
        for (tile in ring) if (tile != gap) worldRepo.spotanimMap(GgSpots.flame, tile)
        player.mes("Dusk drags you into a prison of flames!") // Authored (not Wiki).
        f.prison = Prison(center, gap, f.tick + PRISON_TICKS)
        GgFight.prisons++
        GgFight.lastPrison = center
    }

    private fun releasePrison(f: Fight, prison: Prison) {
        f.prison = null
        f.prisonGuard = false
        f.nextPrison = f.tick + PRISON_EVERY
        val player = f.player
        val trapped = player.coords.chebyshevDistance(prison.center) <= 1 && player.coords != prison.gap
        if (trapped) {
            val damage = minOf(player.hitpoints, random.of(0, PRISON_MAX))
            player.queueHit(f.dusk, 0, HitType.Typeless, damage, modifier = NoopPlayerHitModifier)
            // The prison's damage heals him.
            f.dusk.hitpoints = minOf(f.dusk.baseHitpointsLvl, f.dusk.hitpoints + damage)
            GgFight.prisonHits++
        }
        if (f.dusk.hitpoints > 0) f.dusk.opPlayer2(player, aiInteractions)
    }

    /* The rock hammer */

    private fun ProtectedAccess.useHammer(npc: Npc) {
        if (npc.hitpoints <= 0) return
        val f = fight
        val finishable = f != null && ((npc === f.dawn && f.phase == 3) || (npc === f.dusk && f.phase == 4))
        if (!finishable || npc.hitpoints > SMASH_HP) {
            mes("The gargoyle isn't weak enough to be harmed by the hammer.")
            return
        }
        smash(npc, player)
    }

    private fun smasher(npc: Npc, player: Player?) {
        if (player == null || npc.hitpoints <= 0 || npc.hitpoints > SMASH_HP) return
        val unlocks = player.vars[GgVarps.slayer_unlocks]
        if ((unlocks and SMASHER_BIT) == 0 || !player.hasAnyTool(GgObjs.hammers)) return
        smash(npc, player)
    }

    private fun smash(npc: Npc, player: Player) {
        npc.hitpoints = 0
        npc.queueDeath()
        player.mes("The gargoyle cracks apart.")
        GgFight.smashed++
    }

    /** The Wiki's second roll on the main table: table 7889 (the main table alone). */
    private fun secondRoll(npc: Npc, hero: Player) {
        val rolls = NpcDropRolls.rollsFor(npc, hero)
        val drops = ArrayList<Pair<UnpackedObjType, Int>>()
        repeat(rolls) { dropTables.roll(SECOND_ROLL_TABLE)?.let(drops::addAll) }
        if (drops.isEmpty()) return
        val at = if (hero.coords.level == npc.coords.level) npc.coords else hero.coords
        for ((type, count) in drops) objRepo.add(type, at, constants.lootdrop_duration, hero, count)
        // The collection log records them; the toolkit's KC line keys on boss npcs (not 7889).
        eventBus.publish(NpcDropsEvent(Npc(npcTypes[GgNpcs.dusk_death], at), hero, drops))
        GgFight.secondRolls++
    }

    /* Helpers */

    private fun halberd(hit: HitBuilder): Boolean = halberds.any { hit.isRighthandObj(it) }

    private fun floor(npc: Npc, hit: HitBuilder) {
        if (hit.damage >= npc.hitpoints) hit.damage = (npc.hitpoints - 1).coerceAtLeast(0)
    }

    private fun inReach(npc: Npc, target: Player): Boolean =
        NpcAttackChoosers.meleeReach(npc, target) || distanceToFootprint(npc, target.coords) == 0

    /** 0 inside [npc]'s footprint, else the Chebyshev distance to its nearest tile. */
    private fun distanceToFootprint(npc: Npc, c: CoordGrid): Int {
        if (npc.coords.level != c.level) return Int.MAX_VALUE
        val size = npc.visType.size
        val dx = maxOf(npc.coords.x - c.x, c.x - (npc.coords.x + size - 1), 0)
        val dz = maxOf(npc.coords.z - c.z, c.z - (npc.coords.z + size - 1), 0)
        return maxOf(dx, dz)
    }

    private fun randomRoofTile(margin: Int): CoordGrid {
        repeat(40) {
            val c = CoordGrid(random.of(ROOF_SW.x + margin, ROOF_NE.x - margin), random.of(ROOF_SW.z + margin, ROOF_NE.z - margin), 0)
            if (walkable(c)) return c
        }
        return ROOF_LANDING
    }

    private fun walkable(c: CoordGrid): Boolean =
        !collision.isZoneAllocated(c.x, c.z, c.level) || collision[c.x, c.z, c.level] and BLOCKING == 0

    private fun inArena(c: CoordGrid): Boolean =
        c.level == 0 && c.x in ROOF_SW.x..ROOF_NE.x && c.z in ROOF_SW.z..ROOF_NE.z

    public companion object {
        public const val KEY: String = "grotesque_guardians"
        public const val KC_NAME: String = "dusk"
        public const val DUSK: String = "gargboss_dusk_phase1_defensive"
        public const val DUSK_P2: String = "gargboss_dusk_phase2_attacking"
        public const val DUSK_FINAL: String = "gargboss_dusk_phase4"
        public const val DAWN: String = "gargboss_dawn_phase1"
        public const val DAWN_P3: String = "gargboss_dawn_phase3"

        public const val SLAYER_LEVEL: Int = 75
        public const val QUICK_START_KC: Int = 5
        public const val PHASE_PERCENT: Int = 55
        public const val SMASH_HP: Int = 9
        /** slayer_rewards_unlocks bit 0: Gargoyle Smasher. */
        public const val SMASHER_BIT: Int = 1
        public const val SECOND_ROLL_TABLE: Int = 7889

        public const val ATTACK_SPEED: Int = 6
        public const val DUSK_MAX: Int = 15
        public const val DAWN_RANGED_MAX: Int = 9
        public const val DAWN_KICK_MAX: Int = 15
        public const val FINAL_MELEE_MAX: Int = 26
        public const val FINAL_RANGED_MAX: Int = 15
        public const val FIRST_ORB_PERCENT: Int = 60
        public const val MELEE_PRAYER_PERCENT: Int = 80
        public const val RANGED_PRAYER_PERCENT: Int = 55
        public const val STONE_BALL_MAX: Int = 15
        public const val ROCK_MAX: Int = 22
        public const val STUN_TICKS: Int = 10
        public const val TRAMPLE_MAX: Int = 40
        public const val PRISON_MAX: Int = 65
        public const val PRISON_TICKS: Int = 5
        public const val SPHERE_HEAL: Int = 90
        public const val SPHERES: Int = 3
        public const val VORTEX_MIN: Int = 5
        public const val VORTEX_MAX: Int = 10

        // Authored (not Wiki): cadences, counts and distances the Wiki doesn't give.
        public const val KICK_CHANCE: Int = 3
        public const val STONE_BALL_EVERY: Int = 5
        public const val STONE_BALL_FLIGHT: Int = 3
        public const val ROCKFALL_FIRST: Int = 10
        public const val ROCKFALL_EVERY: Int = 20
        public const val ROCKS_MIN: Int = 9
        public const val ROCKS_MAX: Int = 10
        public val ROCK_SPEEDS: IntArray = intArrayOf(3, 4, 5, 6)
        public const val BLIND_AFTER_SWINGS: Int = 1
        public const val BLIND_DELAY: Int = 4
        public const val BLIND_MIN: Int = 25
        public const val BLIND_MAX: Int = 29
        public const val KNOCKBACK: Int = 3
        public const val TRAMPLE_EVERY: Int = 4
        public const val LIGHTNING_TICKS: Int = 12
        public const val VORTICES: Int = 12
        public const val VORTEX_WARNING: Int = 2
        public const val SPHERE_STAGE_TICKS: Int = 5
        public const val SPHERE_CHARGE_TICKS: Int = 15
        public const val PRISON_EVERY: Int = 30

        /** The roof (cache map 26_71): walls x 1680-1710, z 4562-4587. */
        public val ROOF_SW: CoordGrid = CoordGrid(1682, 4564, 0)
        public val ROOF_NE: CoordGrid = CoordGrid(1708, 4585, 0)
        /** North of the exit (1695,4563, 4x4). */
        public val ROOF_LANDING: CoordGrid = CoordGrid(1696, 4568, 0)
        /** Top floor of the tower, south of the roof entrance (3426,3542, 4x4). */
        public val ROOF_OUTSIDE: CoordGrid = CoordGrid(3428, 3541, 2)
        public val DUSK_SPAWN: CoordGrid = CoordGrid(1687, 4569, 0)
        public val DAWN_SPAWN: CoordGrid = CoordGrid(1701, 4569, 0)
        public val DAWN_PERCH: CoordGrid = CoordGrid(1704, 4580, 0)
        public val DUSK_WEST: CoordGrid = CoordGrid(1683, 4572, 0)
        public val DUSK_FINAL_SPAWN: CoordGrid = CoordGrid(1692, 4571, 0)

        private val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

/** Test seams and counters. */
public object GgFight {
    @Volatile public var started: Int = 0
    @Volatile public var melees: Int = 0
    @Volatile public var orbs: Int = 0
    @Volatile public var stoneBalls: Int = 0
    @Volatile public var rockfalls: Int = 0
    @Volatile public var rockHits: Int = 0
    @Volatile public var blindCharges: Int = 0
    @Volatile public var blinds: Int = 0
    @Volatile public var tramples: Int = 0
    @Volatile public var vortices: Int = 0
    @Volatile public var vortexHits: Int = 0
    @Volatile public var spheres: Int = 0
    @Volatile public var absorbed: Int = 0
    @Volatile public var healed: Int = 0
    @Volatile public var prisons: Int = 0
    @Volatile public var prisonHits: Int = 0
    @Volatile public var smashed: Int = 0
    @Volatile public var secondRolls: Int = 0
    @Volatile public var lastPrison: CoordGrid? = null
    public val phases: MutableList<Int> = java.util.concurrent.CopyOnWriteArrayList()

    public fun reset() {
        started = 0
        melees = 0
        orbs = 0
        stoneBalls = 0
        rockfalls = 0
        rockHits = 0
        blindCharges = 0
        blinds = 0
        tramples = 0
        vortices = 0
        vortexHits = 0
        spheres = 0
        absorbed = 0
        healed = 0
        prisons = 0
        prisonHits = 0
        smashed = 0
        secondRolls = 0
        lastPrison = null
        phases.clear()
    }
}

internal object GgNpcs : NpcReferences() {
    val dusk = find("gargboss_dusk_phase1_defensive")
    val dusk_p2 = find("gargboss_dusk_phase2_attacking")
    val dusk_p3 = find("gargboss_dusk_phase3_defensive")
    val dusk_final = find("gargboss_dusk_phase4")
    val dusk_death = find("gargboss_dusk_death")
    val dawn = find("gargboss_dawn_phase1")
    val dawn_p3 = find("gargboss_dawn_phase3")
}

internal object GgLocs : LocReferences() {
    val entrance_locked = find("slayer_roof_entrance_locked")
    val entrance_unlocked = find("slayer_roof_entrance_unlocked")
    val exit = find("slayer_roof_exit")
    val bell = find("slayer_roof_bell_noquickstart")
    val bell_quick = find("slayer_roof_bell_quickstart")
}

internal object GgObjs : ObjReferences() {
    val brittle_key = find("slayer_roof_key")
    val hammers = listOf(find("slayer_rock_hammer"), find("granite_hammer"))
}

public object GgVarbits : VarBitReferences() {
    public val unlocked_roof = find("gargboss_unlocked_roof")
}

public object GgVarps : VarpReferences() {
    public val slayer_unlocks = find("slayer_rewards_unlocks")
    public val total_kills = find("total_gargboss_kills")
}

internal object GgSpots : SpotanimReferences() {
    val vortex = find("gg_dusk_lightning_1")
    val flame = find("gg_dusk_lightning_enraged")
    val shadow = find("gargboss_debris_shadow_90")
    val stone_ball = find("gargboss_stun_ranged_projectile")
    val sphere_small = find("gargboss_healing_sphere_small")
    val sphere_med = find("gargboss_healing_sphere_med")
    val sphere_large = find("gargboss_healing_sphere_large")
}

internal object GgTimers : TimerReferences() {
    /** Custom timer (65796, world range): the fight's per-tick work, on the player who rang. */
    val tick = find("gargboss_tick")
}
