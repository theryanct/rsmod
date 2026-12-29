package org.rsmod.content.bosses.fightcaves

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Collections
import java.util.IdentityHashMap
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.PlayerDeath
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcHit
import org.rsmod.api.script.onNpcQueueWithArgs
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueue
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.collision.CollisionStrategy
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The TzHaar Fight Cave (OSRS Wiki "TzHaar Fight Cave", "TzTok-Jad", "Yt-HurKot"): 63 waves, the
 * last TzTok-Jad, for a fire cape and Tokkul.
 *
 * - Entered from the cave entrance in Mor Ul Rek / TzHaar city ("Enter"). Ryan's rule is no
 *   instances: the cave is the normal map square, held by one player at a time (another player
 *   is told it is in use).
 * - Waves (Wiki wave table): Tz-Kih 1, Tz-Kek 3, Tok-Xil 7, Yt-MejKot 15, Ket-Zek 31; wave n is
 *   the highest monster whose number fits plus wave n minus that number, and 2, 6, 14, 30, 62 are
 *   two of a monster; 63 is TzTok-Jad. A Tz-Kek splits into two small Tz-Kek when it dies.
 * - Spawns (Wiki): five points used in the cycle SE, SW, C, NW, SW, SE, S, NW, C, SE, SW, S, NW,
 *   C, S; a run starts at a place in the cycle (15 rotations) set by the UTC minute of entry
 *   (Wiki "TzHaar Fight Cave/Rotations", [rotationAt]). The highest-level monster
 *   takes the next point, the rest the following ones in level order.
 * - Attacks (Wiki): Tz-Kih drains a prayer point per attack; Tok-Xil and Ket-Zek melee next to
 *   the player and shoot (ranged / magic) from further off. Jad's are his spec's
 *   (specs/tztok_jad.toml, run by [QuestBossFight]): he stomps (ranged), breathes fire (magic),
 *   or bites when next to the player, the ranged and magic shown by his animation and judged
 *   as they land.
 * - Yt-MejKot heal themselves and monsters beside them when below half health. Four Yt-HurKot
 *   come when Jad drops below 150 hitpoints, at the cave's four fixed points, walk to him and heal
 *   him from within 5 tiles, also once the player has hit them; after a heal to full, the dead
 *   ones come back when he drops below 150 again (see [callHealers]).
 * - Rewards: Tokkul for each wave cleared, c(c+1) for c cleared waves (63 x 64 = 4,032 for the
 *   full run) and 4,000 more for Jad (8,032, Wiki), doubled with the Karamja Elite diary; the
 *   fire cape for Jad; the TzRek-Jad pet at 1/200 (the pets module awards it).
 * - Dying is safe (no items lost): the player wakes outside with the Tokkul earned so far.
 *   Leaving through the cave exit does the same. Logging out stops the wave; logging back in
 *   puts the player in the middle of the cave and starts that wave again (Wiki).
 *
 * Simplified / authored: the chat lines (the Wiki's TzHaar-Mej-Jal cave lines were not read);
 * the heal amounts and spawn points' exact tiles (anchors resolved to the nearest walkable tile);
 * TzRek-Jad's 1/100 rate on a Jad slayer task (no such task here).
 */
class FightCavesScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val aiInteractions: AiPlayerInteractions,
    private val collision: CollisionFlagMap,
    private val playerDeath: PlayerDeath,
    private val diaries: AchievementDiaries,
    private val jadFight: QuestBossFight,
) : PluginScript() {
    private val logger = InlineLogger()

    /** A player's run: the monsters of the current wave, and Jad's healers. */
    private class Run(val player: Player) {
        val alive: MutableSet<Npc> = Collections.newSetFromMap(IdentityHashMap())
        /** Jad's live healers, each with the point it came from. */
        val healers: MutableMap<Npc, Spawn> = IdentityHashMap()
        val distracted: MutableSet<Npc> = Collections.newSetFromMap(IdentityHashMap())
        /** Where each healer stood at its last heal tick: one still there, out of reach, is stuck and routes again. */
        val lastAt: MutableMap<Npc, CoordGrid> = IdentityHashMap()
        var jad: Npc? = null
        var healersCalled = false
        /** The healers healed Jad to full since they last came: the dead ones come back at his next drop. */
        var healedFull = false
    }

    /** Runs by player uid; the cave holds one at a time. */
    private val runs = HashMap<Int, Run>()

    private val routes = RouteFinding(collision)

    private val typesByName: Map<String, UnpackedNpcType> by lazy {
        npcTypes.values.filter { it.internalName?.startsWith(NPC_PREFIX) == true }.associateBy { it.internalName!! }
    }

    override fun ScriptContext.startup() {
        bindLocOp(FightCaveLocs.entrance, "Enter") { enter() }
        for (label in listOf("Leave", "Escape")) bindLocOp(FightCaveLocs.exit, label) { leave() }
        onPlayerQueue(FightCaveQueues.wave) { startWave() }
        onPlayerQueueWithArgs<Int>(FightCaveQueues.reward) { reward(it.args) }
        onNpcQueueWithArgs<Npc>(FightCaveQueues.heal) { healTick(npc, it.args) }
        onEvent<NpcKilledEvent> { killed(npc) }
        onNpcHit(FightCaveNpcs.jad) { callHealers(npc) }
        onNpcHit(FightCaveNpcs.healer) { if (hit.isFromPlayer) distract(npc) }
        playerDeath.registerRespawn { player -> died(player) }
        playerDeath.registerReprieve { player -> resurrect(player) }
        onPlayerLogout { logout(player) }
        onPlayerLogin { login(player) }
        registerAttacks()
        // The cave keeps his spawn and his lifetime (LIFE_TICKS): his attacks don't stretch it (leaves).
        jadFight.start(this, "tztok_jad", leaves = true)
        // Wiki "Tz-Kih": each attack drains a prayer point. Drained on the attack itself
        // (NpcAttackHitEvent): the chooser runs every tick, and draining there took a point every
        // tick in reach, about 4 per attack (rsmod-backlog#17 audit).
        onEvent<NpcAttackHitEvent> {
            if (npc.type.internalName in KIH && target.prayerLvl > 0) {
                target.statSub(stats.prayer, constant = 1, percent = 0)
            }
        }
    }

    private fun ScriptContext.bindLocOp(loc: LocType, label: String, action: suspend ProtectedAccess.() -> Unit) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        when (op) {
            1 -> onOpLoc1(loc) { action() }
            2 -> onOpLoc2(loc) { action() }
            3 -> onOpLoc3(loc) { action() }
            4 -> onOpLoc4(loc) { action() }
            5 -> onOpLoc5(loc) { action() }
            else -> if (label != "Escape") logger.warn { "Fight Cave: loc ${locTypes[loc].internalName} has no '$label' op" }
        }
    }

    /* Entering and leaving */

    private fun ProtectedAccess.enter() {
        if (runs.keys.any { it != player.uid.packed }) {
            mes("Someone is already fighting in the cave. Try again shortly.") // Authored (not Wiki).
            return
        }
        setState(player, wave = 1, rotation = rotationAt(System.currentTimeMillis()))
        runs[player.uid.packed] = Run(player)
        telejump(walkable(START))
        // Karamja Easy: "Attempt the TzHaar Fight Pits or Fight Cave."
        diaries.complete(player, DiaryTask.KaramjaTzhaar)
        mes("You enter the cave. Survival is the only rule in there.") // Authored (Mej-Jal's line, Wiki).
        player.queue(FightCaveQueues.wave, FIRST_WAVE_DELAY)
    }

    private fun ProtectedAccess.leave() {
        val wave = wave(player)
        reward(if (wave > 0) wave - 1 else 0)
    }

    /** Ends the run: the Tokkul for [cleared] waves (plus Jad's reward at 63), outside the cave. */
    private fun ProtectedAccess.reward(cleared: Int) {
        val won = cleared >= JAD_WAVE
        endRun(player)
        if (inCave(player.coords)) telejump(walkable(OUTSIDE))
        var tokkul = cleared * (cleared + 1) + if (won) JAD_TOKKUL else 0
        if (tokkul > 0 && diaries.claimed(player, DiaryRegion.Karamja, DiaryTier.Elite)) tokkul *= 2
        if (won) {
            invAddOrDropLogged(objRepo, FightCaveObjs.fire_cape)
            mes("You defeated TzTok-Jad! You are given a fire cape.") // Authored (not Wiki).
            if (random.of(PET_ODDS) == 0) player.queue(FightCaveQueues.pet_award, 1, PET_KEY)
        }
        if (tokkul > 0) {
            invAddOrDrop(objRepo, FightCaveObjs.tokkul, tokkul)
            mes("You are given $tokkul TokKul for the waves you survived.") // Authored (not Wiki).
        }
    }

    private fun endRun(player: Player) {
        runs.remove(player.uid.packed)?.let(::despawn)
        setState(player, wave = 0, rotation = 0)
    }

    /**
     * Karamja Elite (Wiki "Karamja Diary" rewards): "Resurrect with full health and restored stats
     * once per day when you reach 0 hitpoints in the TzHaar Fight Cave, allowing you to continue on
     * with the fight." The use is the cache varbit karamja_fightcave_ressurection (the diary's task
     * list shows it); its day (UTC, as the diary dailies) is kept in fightcave_state bits 11-23.
     */
    private fun resurrect(player: Player): Boolean {
        if (runs[player.uid.packed] == null || !inCave(player.coords)) return false
        if (player.vars[FightCaveVarBits.eliteClaimed] == 0) return false
        val today = (LocalDate.now(ZoneOffset.UTC).toEpochDay() % DAY_WRAP).toInt()
        val state = player.vars[FightCaveVarps.state]
        val usedToday = (state ushr DAY_SHIFT and DAY_MASK) == today && player.vars[FightCaveVarBits.resurrection] != 0
        if (usedToday) return false
        val stamped = (state and (DAY_MASK shl DAY_SHIFT).inv()) or (today shl DAY_SHIFT)
        VarPlayerIntMapSetter.set(player, FightCaveVarps.state, stamped)
        VarPlayerIntMapSetter.set(player, FightCaveVarBits.resurrection, 1)
        player.mes("You have been resurrected! You can only do this once a day.") // Authored (not Wiki).
        return true
    }

    /** Safe death: out of the cave with the Tokkul earned so far. */
    private fun died(player: Player): CoordGrid? {
        val wave = wave(player)
        if (wave == 0 && runs[player.uid.packed] == null) return null
        endRun(player)
        player.queue(FightCaveQueues.reward, DEATH_REWARD_DELAY, (wave - 1).coerceAtLeast(0))
        return walkable(OUTSIDE)
    }

    private fun logout(player: Player) {
        val run = runs.remove(player.uid.packed) ?: return
        despawn(run)
        // Wiki: logging back in puts the player in the middle of the cave; the wave starts again.
        if (wave(player) > 0 && inCave(player.coords)) player.coords = walkable(CENTRE)
    }

    private fun login(player: Player) {
        val inside = inCave(player.coords)
        if (wave(player) == 0) {
            if (inside) player.coords = walkable(OUTSIDE)
            return
        }
        if (!inside || runs.keys.any { it != player.uid.packed }) {
            // Out of the cave (or someone else holds it): the run is over, nothing earned.
            setState(player, wave = 0, rotation = 0)
            if (inside) player.coords = walkable(OUTSIDE)
            return
        }
        runs[player.uid.packed] = Run(player)
        player.queue(FightCaveQueues.wave, RELOG_WAVE_DELAY)
    }

    /* Waves */

    private fun ProtectedAccess.startWave() {
        val run = runs[player.uid.packed] ?: return
        val wave = wave(player)
        if (wave !in 1..JAD_WAVE || !inCave(player.coords)) return
        despawn(run)
        mes("<col=ef1020>Wave: $wave</col>") // OSRS shows the wave number in chat.
        val start = (rotation(player) + wave - 1) % CYCLE.size
        for ((i, name) in composition(wave).withIndex()) {
            val npc = spawn(run, name, CYCLE[(start + i) % CYCLE.size].anchor)
            if (name == JAD) run.jad = npc
        }
    }

    private fun spawn(run: Run, name: String, near: CoordGrid): Npc {
        val npc = Npc(typesByName.getValue(name), walkable(near))
        npcRepo.add(npc, LIFE_TICKS)
        run.alive += npc
        npc.opPlayer2(run.player, aiInteractions)
        if (name.startsWith(MEJKOT)) npc.queue(FightCaveQueues.heal, HEAL_TICKS, npc)
        return npc
    }

    private fun killed(npc: Npc) {
        val run = runs.values.firstOrNull { npc in it.alive || npc in it.healers } ?: return
        run.alive.remove(npc)
        run.healers.remove(npc)
        run.lastAt.remove(npc)
        val name = npc.type.internalName.orEmpty()
        if (name.startsWith(KEK) && name != KEK_SPLIT) {
            // Wiki "Tz-Kek": it splits into two smaller Tz-Kek on death.
            spawn(run, KEK_SPLIT, npc.coords)
            spawn(run, KEK_SPLIT, npc.coords.translate(1, 0))
            return
        }
        if (npc === run.jad) {
            run.jad = null
            run.player.queue(FightCaveQueues.reward, WIN_DELAY, JAD_WAVE)
            return
        }
        if (run.alive.isNotEmpty() || run.jad != null) return
        val next = wave(run.player) + 1
        setState(run.player, wave = next, rotation = rotation(run.player))
        run.player.queue(FightCaveQueues.wave, NEXT_WAVE_DELAY)
    }

    private fun despawn(run: Run) {
        for (npc in run.alive + run.healers.keys) if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
        run.alive.clear()
        run.healers.clear()
        run.distracted.clear()
        run.lastAt.clear()
        run.jad = null
        run.healersCalled = false
        run.healedFull = false
    }

    /* Healing */

    /**
     * Jad below 150 hitpoints calls four Yt-HurKot (Wiki "TzTok-Jad": "Once TzTok-Jad is reduced to below 150 health,
     * he will summon four Yt-HurKots"; "Yt-HurKot": "always spawn in the same four spawn points": SE, S, NW and SW, the
     * page's FightCaveWave). Once they have healed him to full, the dead ones come back, each at its own point, when he
     * drops below 150 again ("the healers that have died will respawn once he is reduced to below 150 health again");
     * without a full heal none do ("If they are distracted before healing him to full health, they will not respawn
     * when killed"). Each full heal counts again. Living ones stay as they are.
     */
    private fun callHealers(jad: Npc) {
        val run = runs.values.firstOrNull { it.jad === jad } ?: return
        if (jad.hitpoints <= 0 || jad.hitpoints >= HEALERS_BELOW) return
        if (run.healersCalled && !run.healedFull) return
        run.healersCalled = true
        run.healedFull = false
        val type = typesByName.getValue(HEALER)
        // Only a living healer holds its point. A killed one stays in [Run.healers] until its death sequence ends
        // (NpcKilledEvent comes after it, [killed]), and one that dies without a hero never leaves it: counted, Jad
        // dropping below 150 again during their deaths would spend the full heal's return and bring none back.
        val held = run.healers.filterKeys { alive(it) }.values.toSet()
        for (point in HEALER_POINTS) {
            if (point in held) continue
            val healer = Npc(type, walkable(point.anchor))
            // Its first step is on this tick: NpcRegistry.add gave it this tick's map clock (rsmod-backlog#1606).
            npcRepo.add(healer, LIFE_TICKS)
            run.healers[healer] = point
            approach(healer, jad)
            healer.queue(FightCaveQueues.heal, HEAL_TICKS, jad)
        }
    }

    /**
     * "will move to heal them": to the free tile beside Jad nearest the healer, along a route round the cave's rock. The
     * route is our own choice (no source says how they get there): a straight walk stopped for good on the west wall's
     * rock between the north-west and south-west points (Jad on one, the healer from the other). Only here, at their
     * spawn and when they go back to him; a healer that fights the player follows them as any npc does.
     */
    private fun approach(healer: Npc, jad: Npc) {
        val dest = spotsAround(jad).minByOrNull { it.chebyshevDistance(healer.coords) } ?: return
        val from = healer.coords
        // Round other npcs too (Jad, the other healers, a wave's monster): an npc's step refuses their tiles
        // (BLOCK_NPCS), and the route finder's default (a player's) doesn't count them.
        val route = routes.findRoute(from.level, from.x, from.z, dest.x, dest.z, collision = AroundNpcs)
        val steps = if (route.success) route.waypoints.map { CoordGrid(it.x, it.z, from.level) } else emptyList()
        if (steps.isEmpty()) {
            healer.walk(dest)
            return
        }
        healer.walk(steps.first())
        for (step in steps.drop(1)) healer.routeDestination.add(step)
    }

    /** A healer the player hits stops healing Jad and fights the player (Wiki). */
    private fun distract(healer: Npc) {
        val run = runs.values.firstOrNull { healer in it.healers } ?: return
        if (run.distracted.add(healer)) healer.opPlayer2(run.player, aiInteractions)
    }

    /** One heal tick: a Yt-MejKot (target = itself) or a Yt-HurKot (target = Jad). */
    private fun healTick(healer: Npc, target: Npc) {
        if (!alive(healer)) return
        val run = runs.values.firstOrNull { healer in it.alive || healer in it.healers } ?: return
        if (healer === target) {
            if (healer.hitpoints * 2 < healer.baseHitpointsLvl) {
                for (npc in run.alive) if (alive(npc) && chebyshev(npc, healer) <= 1) heal(npc, MEJKOT_HEAL)
            }
        } else {
            if (!alive(target)) return
            // Wiki "Yt-HurKot": "If the player is too far from the Yt-HurKot after attacking them, they will quickly
            // lose aggression and re-target Jad". Its fight over (the game drops the player and sets its default mode,
            // None), it goes back to him. How far is too far the page doesn't say: the game's own drop decides.
            if (healer in run.distracted && healer.mode != NpcMode.OpPlayer2) {
                run.distracted.remove(healer)
                approach(healer, target)
            }
            // Wiki "Yt-HurKot": "unable to restore Jad's health if they are more than 5 tiles away"; "They can still
            // heal if within the trigger range and in combat with the player". The 5 is to his nearest edge (he is
            // 5x5), not to his south-west tile.
            if (chebyshev(healer, target) <= HEAL_RANGE) {
                heal(target, HURKOT_HEAL)
                if (target.hitpoints >= target.baseHitpointsLvl) run.healedFull = true
            } else if (healer !in run.distracted) {
                // No longer on its way: its route ended short (Jad moved, or the tile beside him was taken), or it
                // hasn't moved since its last heal tick (an npc or player in its way). A new route, at most once a
                // heal tick: one blocked again tries again at the next.
                if (healer.routeDestination.isEmpty() || run.lastAt[healer] == healer.coords) approach(healer, target)
            }
            run.lastAt[healer] = healer.coords
        }
        healer.queue(FightCaveQueues.heal, HEAL_TICKS, target)
    }

    private fun heal(npc: Npc, amount: Int) {
        npc.hitpoints = (npc.hitpoints + amount).coerceAtMost(npc.baseHitpointsLvl)
    }

    /* Attacks */

    private fun registerAttacks() {
        for (xil in listOf("${NPC_PREFIX}3a", "${NPC_PREFIX}3b")) {
            NpcAttackChoosers.register(xil) { npc, target ->
                if (NpcAttackChoosers.meleeReach(npc, target)) NpcAttackChoice.Melee()
                else NpcAttackChoice.Ranged(XIL_RANGED_MAX, XIL_SPEED, travel = FightCaveSpots.spine)
            }
        }
        for (zek in listOf("${NPC_PREFIX}5a", "${NPC_PREFIX}5b")) {
            NpcAttackChoosers.register(zek) { npc, target ->
                if (NpcAttackChoosers.meleeReach(npc, target)) NpcAttackChoice.Melee()
                else
                    NpcAttackChoice.Magic(
                        ZEK_MAGIC_MAX,
                        ZEK_SPEED,
                        impact = FightCaveSpots.fire_impact,
                        travel = FightCaveSpots.fire_travel,
                    )
            }
        }
    }

    /* State */

    private fun wave(player: Player): Int = player.vars[FightCaveVarps.state] and WAVE_MASK

    private fun rotation(player: Player): Int = (player.vars[FightCaveVarps.state] shr ROTATION_SHIFT) and ROTATION_MASK

    private fun setState(player: Player, wave: Int, rotation: Int) {
        // Bits 11+ (the resurrection day) are kept.
        val kept = player.vars[FightCaveVarps.state] and (DAY_MASK shl DAY_SHIFT)
        VarPlayerIntMapSetter.set(player, FightCaveVarps.state, kept or (wave and WAVE_MASK) or ((rotation and ROTATION_MASK) shl ROTATION_SHIFT))
    }

    /* Map */

    private fun walkable(pin: CoordGrid): CoordGrid {
        for (r in 0..WALKABLE_RADIUS) {
            for (dx in -r..r) for (dz in -r..r) {
                if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != r) continue
                val tile = pin.translate(dx, dz)
                if (collision[tile.x, tile.z, tile.level] and BLOCKING == 0) return tile
            }
        }
        return pin
    }

    private fun spotsAround(boss: Npc): List<CoordGrid> {
        val size = boss.visType.size
        val out = ArrayList<CoordGrid>()
        for (x in -1..size) for (z in -1..size) {
            if (x in 0 until size && z in 0 until size) continue
            val c = boss.coords.translate(x, z)
            if (collision[c.x, c.z, c.level] and BLOCKING == 0) out += c
        }
        return out
    }

    private fun alive(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints > 0

    private fun chebyshev(a: Npc, b: Npc): Int {
        val size = b.visType.size
        val dx = maxOf(b.coords.x - a.coords.x, a.coords.x - (b.coords.x + size - 1), 0)
        val dz = maxOf(b.coords.z - a.coords.z, a.coords.z - (b.coords.z + size - 1), 0)
        return if (a.coords.level != b.coords.level) Int.MAX_VALUE else maxOf(dx, dz)
    }

    private enum class Spawn(val anchor: CoordGrid) {
        SE(CoordGrid(2419, 5071, 0)),
        SW(CoordGrid(2379, 5071, 0)),
        C(CoordGrid(2400, 5088, 0)),
        NW(CoordGrid(2379, 5106, 0)),
        S(CoordGrid(2400, 5067, 0)),
    }

    companion object {
        const val NPC_PREFIX = "tzhaar_fightcave_swarm_"
        /** Tz-Kih (both wave types). */
        private val KIH = setOf("${NPC_PREFIX}1a", "${NPC_PREFIX}1b")
        const val KEK = "${NPC_PREFIX}2"
        const val KEK_SPLIT = "${NPC_PREFIX}2spawn"
        const val MEJKOT = "${NPC_PREFIX}4"
        const val JAD = "${NPC_PREFIX}boss"
        const val HEALER = "${NPC_PREFIX}boss_cleric"
        const val JAD_WAVE = 63
        const val JAD_TOKKUL = 4_000
        const val PET_ODDS = 200
        const val PET_KEY = "tzrek_jad"
        /** Wiki "TzTok-Jad" and "Yt-HurKot": they come below 150 hitpoints, 150 itself not. */
        const val HEALERS_BELOW = 150

        /**
         * Max hits / speeds: Tok-Xil 14 and Ket-Zek 49 from the Wiki infoboxes, not re-read this
         * build (verify on the next Wiki pass). Jad's are his spec's.
         */
        const val XIL_RANGED_MAX = 14
        const val XIL_SPEED = 4
        const val ZEK_MAGIC_MAX = 49
        const val ZEK_SPEED = 4

        /** Authored (not on the Wiki pages read). */
        const val MEJKOT_HEAL = 10

        /** Yt-HurKot: "a flat +5 (per NPC), running every 4 ticks" (Mod Ash, cited on Wiki "Yt-HurKot"). */
        const val HURKOT_HEAL = 5
        const val HEAL_TICKS = 4

        /** Yt-HurKot: no heal "if they are more than 5 tiles away" (Wiki), from his nearest edge. */
        const val HEAL_RANGE = 5

        const val FIRST_WAVE_DELAY = 8
        const val NEXT_WAVE_DELAY = 6
        const val RELOG_WAVE_DELAY = 3
        const val DEATH_REWARD_DELAY = 8
        const val WIN_DELAY = 3
        const val LIFE_TICKS = 60_000
        const val WALKABLE_RADIUS = 8

        const val WAVE_MASK = 0x7f
        const val ROTATION_SHIFT = 7
        const val ROTATION_MASK = 0xf
        /** The resurrection day (UTC epoch day mod 8192, as daily_reset_lastcheckday) in bits 11-23. */
        const val DAY_SHIFT = 11
        const val DAY_MASK = 0x1fff
        const val DAY_WRAP = 8192L

        /** Where a run starts (by the exit), the middle (relog), and outside the entrance. */
        val START = CoordGrid(2413, 5116, 0)
        val CENTRE = CoordGrid(2400, 5088, 0)
        val OUTSIDE = CoordGrid(2438, 5168, 0)

        /** Wiki spawn cycle. */
        private val CYCLE =
            listOf(
                Spawn.SE, Spawn.SW, Spawn.C, Spawn.NW, Spawn.SW, Spawn.SE, Spawn.S, Spawn.NW,
                Spawn.C, Spawn.SE, Spawn.SW, Spawn.S, Spawn.NW, Spawn.C, Spawn.S,
            )

        private val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK

        /** The healers' four fixed points (Wiki "Yt-HurKot", FightCaveWave se, s, nw, sw). */
        private val HEALER_POINTS = listOf(Spawn.SE, Spawn.S, Spawn.NW, Spawn.SW)

        fun inCave(c: CoordGrid): Boolean = c.level == 0 && c.x in 2368..2431 && c.z in 5056..5119

        /**
         * Wiki "TzHaar Fight Cave/Rotations": "The rotation is determined by the exact time when the player
         * enters the caves. The rotation that the player will do changes exactly at every minute, except for
         * Rotation 4, which lasts for two minutes"; its time gadget takes the UTC minutes since midnight mod 16,
         * slots 0 and 15 both Rotation 4. [ROTATION_BY_SLOT] holds each slot's Wiki rotation as our start in
         * [CYCLE], found from the page's first waves (Rotation 1: C, then NW SW, so 2).
         */
        fun rotationAt(epochMillis: Long): Int {
            val minuteOfDay = Math.floorMod(epochMillis / 60_000L, 24L * 60L).toInt()
            return ROTATION_BY_SLOT[minuteOfDay % ROTATION_SLOTS]
        }

        private const val ROTATION_SLOTS = 16

        /** Slot (UTC minute of day mod 16) to its start in [CYCLE]: slot 0 Rotation 4 (12), 1 R2, 2 R9, 3 R11 ... 15 R4. */
        private val ROTATION_BY_SLOT = intArrayOf(12, 13, 14, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)

        /**
         * Wave [wave]'s monsters, highest first (Wiki wave table): Tz-Kih from 1, Tz-Kek 3,
         * Tok-Xil 7, Yt-MejKot 15, Ket-Zek 31; at 2, 6, 14, 30 and 62 two of that monster; Jad 63.
         * A second monster of a kind uses the cache's "b" variant.
         */
        fun composition(wave: Int): List<String> {
            if (wave >= JAD_WAVE) return listOf(JAD)
            val tiers = ArrayList<Int>()
            var n = wave
            while (n > 0) {
                val tier = (5 downTo 1).first { (1 shl it) - 1 <= n }
                if (n == (1 shl (tier + 1)) - 2) {
                    tiers += tier
                    tiers += tier
                    n = 0
                } else {
                    tiers += tier
                    n -= (1 shl tier) - 1
                }
            }
            return tiers.mapIndexed { i, t -> "$NPC_PREFIX$t" + if (i > 0 && tiers[i - 1] == t) "b" else "a" }
        }
    }
}

internal object FightCaveLocs : LocReferences() {
    val entrance = find("tzhaar_fightcave_wall_entrance")
    val exit = find("tzhaar_fightcave_wall_exit")
}

/** A healer's route to Jad: the map's blocks and every npc's tile (an npc can't step onto another's). */
private object AroundNpcs : CollisionStrategy {
    override fun canMove(tileFlag: Int, blockFlag: Int): Boolean = (tileFlag and (blockFlag or CollisionFlag.BLOCK_NPCS)) == 0
}

internal object FightCaveNpcs : NpcReferences() {
    val jad = find("tzhaar_fightcave_swarm_boss")
    val healer = find("tzhaar_fightcave_swarm_boss_cleric")
}

/**
 * Yt-HurKot. An npc gives up on a target more than maxRange (7) + its reach from its spawn tile, and the healers spawn
 * about 20 tiles from Jad: one the player hits beside him dropped them at once and walked home. [CAVE_RANGE] covers the
 * whole cave (64 x 64 tiles), so the game's drop no longer comes from where it spawned (Araxxor's araxytes, the same).
 * Its own mode is None, not Wander (Corp's dark core sets the same): a wandering healer turned back towards its point
 * every few ticks; with None it stands still between its routes to Jad, and after a fight it waits for its heal tick.
 */
internal object FightCaveNpcEditor : NpcEditor() {
    const val CAVE_RANGE: Int = 64

    init {
        edit(FightCaveNpcs.healer) {
            maxRange = CAVE_RANGE
            defaultMode = NpcMode.None
        }
    }
}

internal object FightCaveObjs : ObjReferences() {
    val tokkul = find("tzhaar_token")
    val fire_cape = find("tzhaar_cape_fire")
}

internal object FightCaveSpots : SpotanimReferences() {
    val spine = find("tzhaar_spine_attack")
    val fire_travel = find("tzhaar_fire_launch_travel")
    val fire_impact = find("tzhaar_fire_launch_impact")
}

internal object FightCaveQueues : QueueReferences() {
    /** Custom queues (skilling range 65530-65531): the next wave; the end-of-run reward. */
    val wave = find("fightcave_wave")
    val reward = find("fightcave_reward")
    /** Custom npc queue (65532): a Yt-MejKot / Yt-HurKot heal tick. */
    val heal = find("fightcave_heal")
    /** The pets module's award queue (pets_award, arg = pet key in pets.tsv). */
    val pet_award = find("pets_award")
}

/** Custom varp 65499 (skilling overflow): wave (bits 0-6, 0 = not in the cave), rotation (7-10). */
internal object FightCaveVarpBuilds : VarpBuilder() {
    init {
        build("fightcave_state")
    }
}

object FightCaveVarps : VarpReferences() {
    val state = find("fightcave_state")
}

/** Karamja Elite's daily Fight Cave resurrection, used today (cache varbit). */
object FightCaveVarBits : VarBitReferences() {
    val resurrection = find("karamja_fightcave_ressurection")
    /**
     * Karamja Elite claimed from Pirate Jackie (the cache keys Jackie's ops on it); read directly
     * so the perk doesn't wait on the diary module's Elite tier vars.
     */
    val eliteClaimed = find("karamja_elite_reward")
}
