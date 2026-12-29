package org.rsmod.content.minigames.wintertodt

import jakarta.inject.Inject
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.output.runClientScript
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.queueDeath
import org.rsmod.api.player.stat.baseFiremakingLvl
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.constructionLvl
import org.rsmod.api.player.stat.farmingLvl
import org.rsmod.api.player.stat.fishingLvl
import org.rsmod.api.player.stat.fletchingLvl
import org.rsmod.api.player.stat.herbloreLvl
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.player.ui.ifCloseOverlay
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueue
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.invtx.invDel
import org.rsmod.content.generic.food.EatingHooks
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Wintertodt, solo (OSRS Wiki: Wintertodt, Wintertodt/Strategies, Brazier, Bruma root, Bruma
 * kindling, Pyromancer, Warmth, Reward Cart, Doors of Dinh; HUD = the cache's `wint_status` with
 * its update script, cs2 1421). The player alone keeps the braziers burning; no teammates are
 * simulated.
 *
 * - Doors of Dinh (50 Firemaking): Enter / leave the prison; Peek shows the energy. Fewer than 4
 *   warm items: "You feel the cold wind strike you as you enter; perhaps you should find some
 *   warmer clothes."
 * - Rounds: 60 seconds between rounds; a round starts at 100% energy with all braziers unlit and
 *   all four pyromancers well. Each pyromancer with a lit brazier drains 1% every 14 ticks; with
 *   every brazier out the energy regains 1% every 35 ticks. At 0% the round is won.
 * - Braziers: Light (tinderbox or bruma torch; 6 x Firemaking xp, 25 points; not while its
 *   pyromancer is down), Feed (roots 3 x Firemaking xp, 10 points; kindling 3.8 x Firemaking xp,
 *   25 points), Fix (hammer; 4 x Construction xp, 25 points).
 * - Bruma roots: Chop (axe; 0.3 x Woodcutting xp per root); knife on a root makes kindling (0.6 x
 *   Fletching xp, 4 ticks, 3 with a fletching knife from the second). Roots and kindling can't
 *   leave the prison.
 * - Warmth (`wint_warmth`, 0-1000) is the player's health inside: 0 is death. The Wiki's is an
 *   unsafe death; here it is SAFE, keeping every item (Ryan 2026-12-08). Regains 8% a minute +
 *   1% per warm item (max 4); food healing 4+ restores 35% a
 *   bite (not triangle sandwiches or wine); a rejuvenation potion dose 30%.
 * - The Wintertodt's attacks (Mod Ed's formulas, rounded down; FM = base Firemaking, W = warm
 *   items max 4, B = lit braziers max 3): the standard cold every 10 ticks outside the safe area,
 *   (16 - W - min(2B, 6)) x 100 / FM, rolled under the energy (common at high energy; it
 *   interrupts fletching and feeding, not chopping); the snowfall on a 3x3 around the player with
 *   a warning, 3 x (10 - W) x 100 / FM; brazier attacks rolled over the energy (common at low
 *   energy): a heavy snow shatters it (2 x (10 - W) x 100 / FM to adjacent players), a light
 *   snow puts it out, or a pyromancer is hit. Two hits put her down (14 health).
 * - Pyromancers: Help with a rejuvenation potion dose heals her (75 points). Healed or relit,
 *   she resumes after 1-5 seconds.
 * - Rejuvenation: crates by the entrance give a bronze axe, hammer, knife, tinderbox and
 *   unfinished potions; sprouting roots give bruma herbs; herb on unfinished potion (Druidic
 *   Ritual; 0.1 x Herblore xp) or Brew'ma makes a 4-dose potion.
 * - End of round: with 500+ points, 100 x Firemaking xp, the kill count, the Kourend Medium
 *   task and reward rolls into the Reward Cart (2 at 500, +1 per 500 more, and a 1% chance of an
 *   extra per 5 points between). The cart (8,000 max) rolls when searched: phoenix 1/5,000,
 *   dragon axe 1/10,000, Tome of Fire 1/1,000, warm gloves / bruma torch / pyromancer piece
 *   1/150 (3+ gloves give a magic seed, 3+ torches torstol seeds; the outfit piece is the one
 *   carried least), burnt pages 1/45, else the standard table (logs / gems / ores / herbs /
 *   seeds / fish 3/25 each, coins 5/25, saltpetre and dynamite 1/25 each). Search: 1 reward per
 *   3 ticks; Big-search: 5. Under 500: "You did not earn enough points to be worthy of a gift
 *   from the citizens of Kourend this time."
 * - Leaving the prison or logging out during a round loses its points.
 *
 * Authored: the attack odds per check (brazier 1 in [BRAZIER_ODDS], snowfall 1 in
 * [SNOWFALL_ODDS] of standard hits) and the 3-tick warnings; the pyromancer takes 7 a hit; the
 * pyromancer spots; root chop success; material quality is uniform over the tiers the player's
 * level allows (the Wiki gives no formula); the warmth damage is in warmth percent; cold
 * and brazier messages; the HUD brazier icons (0 unlit, 1 lit, 2 broken).
 */
class WintertodtScript
@Inject
constructor(
    private val eventBus: EventBus,
    private val objTypes: ObjTypeList,
    private val npcTypes: NpcTypeList,
    private val random: GameRandom,
    private val locRepo: LocRepository,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val worldRepo: WorldRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
    private val invisibleLvls: InvisibleLevels,
) : PluginScript() {

    private class Brazier(val coords: CoordGrid, val pyroAt: CoordGrid, val hud: Int) {
        /** 0 unlit, 1 lit, 2 broken (the HUD icon order). */
        var state = 0
        var pyro: Npc? = null // transient: the round's pyromancer npc; a restart starts a fresh round and respawns it
        var pyroHp = PYRO_HP
        var nextBolt = 0
        var warning: Warning? = null
    }

    private enum class Warning { Shatter, Extinguish, Pyromancer }

    private class Snowfall(val centre: CoordGrid, val at: Int)

    private class Round {
        /** 0..3500, the HUD's scale (35 per 1%). */
        var energy = ENERGY_MAX
        var active = false
        var startsAt = 0
        var regenAt = 0
        var tick = -1
        val points = HashMap<Int, Int>() // transient: round points are forfeit on leaving or logout (Wiki); a restart ends the round
        val snowfalls = mutableListOf<Snowfall>()
        val brazierWarnAt = HashMap<Int, Int>()
    }

    private val braziers =
        listOf(
            Brazier(CoordGrid(1620, 3997, 0), CoordGrid(1619, 3996, 0), 1),
            Brazier(CoordGrid(1620, 4015, 0), CoordGrid(1619, 4018, 0), 2),
            Brazier(CoordGrid(1638, 4015, 0), CoordGrid(1641, 4018, 0), 3),
            Brazier(CoordGrid(1638, 3997, 0), CoordGrid(1641, 3996, 0), 4),
        )

    private val round = Round()
    private val inside = LinkedHashSet<Player>() // transient: who is in the prison; logout calls leave(), relog re-enters through the door
    private val nextCold = HashMap<Int, Int>() // transient: cold-damage clock while inside; re-armed on entry
    private val nextRegen = HashMap<Int, Int>() // transient: warmth regen clock while inside; re-armed on entry

    private val warmItems by lazy {
        WintertodtScript::class.java.getResourceAsStream("warm_items.txt")!!.bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { name -> objTypes.values.firstOrNull { it.internalName == name }?.id }
            .toSet()
    }

    private val table by lazy { RewardTable.load(objTypes) }

    override fun ScriptContext.startup() {
        onOpLoc1(WintLocs.door) { door() }
        onOpLoc2(WintLocs.door) { peek() }
        onOpLoc1(WintLocs.brazier) { light(it.loc) }
        onOpLoc1(WintLocs.brazier_broken) { fix(it.loc) }
        onOpLoc1(WintLocs.brazier_lit) { feed(it.loc) }
        onOpLoc1(WintLocs.roots) { chop() }
        onOpLoc1(WintLocs.herb_roots) { pickHerb() }
        onOpLoc1(WintLocs.chest_axe) { take(WintObjs.bronze_axe, "axe") }
        onOpLoc1(WintLocs.chest_hammer) { take(WintObjs.hammer, "hammer") }
        onOpLoc1(WintLocs.chest_knife) { take(WintObjs.knife, "knife") }
        onOpLoc1(WintLocs.chest_tinderbox) { take(WintObjs.tinderbox, "tinderbox") }
        onOpLoc1(WintLocs.chest_vial) { take(WintObjs.unf, "concoction") }
        onOpLoc1(WintLocs.reward_cart) { search(1) }
        onOpLoc2(WintLocs.reward_cart) { checkCart() }
        onOpLoc3(WintLocs.reward_cart) { search(BIG_SEARCH) }
        onOpLocU(WintLocs.brazier_lit, WintObjs.root) { feed(it.loc) }
        onOpLocU(WintLocs.brazier_lit, WintObjs.kindling) { feed(it.loc) }
        onOpLocU(WintLocs.brazier, WintObjs.tinderbox) { light(it.loc) }
        onOpLocU(WintLocs.brazier_broken, WintObjs.hammer) { fix(it.loc) }
        onOpHeldU(WintObjs.knife, WintObjs.root) { fletch() }
        onOpHeldU(WintObjs.fletching_knife, WintObjs.root) { fletch() }
        onOpHeldU(WintObjs.herb, WintObjs.unf) { mix() }
        for (potion in WintObjs.potions) {
            onOpHeld1(potion) { drink(it.slot) }
            onOpNpcU(WintNpcs.pyromancer_down, potion) { heal(it.npc) }
            onOpNpcU(WintNpcs.pyromancer, potion) { heal(it.npc) }
        }
        onOpNpc1(WintNpcs.pyromancer_down) { heal(it.npc) }
        onOpNpc1(WintNpcs.pyromancer) { heal(it.npc) }
        onOpNpc1(WintNpcs.brewma) { talkBrewma(it.npc) }
        onOpNpcU(WintNpcs.brewma) { brewmaUse(it.npc, it.objType) }
        onPlayerQueue(WintQueues.chop) { chop() }
        onPlayerQueue(WintQueues.fletch) { fletch() }
        onPlayerQueue(WintQueues.feed) { feedNearest() }
        onPlayerSoftTimer(WintTimers.tick) { player.tick() }
        onPlayerLogout { player.leave(silent = true) }
        EatingHooks.register("wintertodt") { obj -> ateFood(obj) }
    }

    /* Entering and leaving */

    private val Player.isInside: Boolean
        get() = coords.x in PRISON_X && coords.z in PRISON_Z && coords.level == 0

    private fun ProtectedAccess.door() {
        if (player.isInside) {
            telejump(OUTSIDE)
            player.leave(silent = false)
            return
        }
        if (player.baseFiremakingLvl < FM_REQ) {
            mes("You need a Firemaking level of 50 to enter the Wintertodt's prison.") // Authored.
            return
        }
        telejump(INSIDE)
        enter()
    }

    private fun ProtectedAccess.enter() {
        inside += player
        if (vars[WintVarBits.warmth] == 0) vars[WintVarBits.warmth] = WARMTH_MAX
        if (warmCount(player) < MAX_WARM) {
            mes("You feel the cold wind strike you as you enter; perhaps you should find some warmer clothes.")
        }
        player.ifOpenOverlay(WintInterfaces.status, components.toplevel_target_overlay_hud, eventBus)
        player.runClientScript(INSIDE_EVENT)
        player.softTimer(WintTimers.tick, 1)
        if (!round.active && round.startsAt <= mapClock) scheduleRound(mapClock)
        hud(player)
    }

    private fun Player.leave(silent: Boolean) {
        if (!inside.remove(this)) return
        clearSoftTimer(WintTimers.tick)
        ifCloseOverlay(WintInterfaces.status, eventBus)
        val lost = round.points.remove(uid.packed) ?: 0
        nextCold.remove(uid.packed)
        for (obj in listOf(WintObjs.root, WintObjs.kindling)) {
            val count = inv.count(objTypes[obj])
            if (count > 0) invDel(inv, objTypes[obj].id, count, strict = false)
        }
        if (!silent && round.active && lost > 0) mes("You leave the prison; your points for this round are lost.") // Authored.
        if (inside.isEmpty()) idle()
    }

    private fun ProtectedAccess.peek() {
        val energy = if (round.active) round.energy * 100 / ENERGY_MAX else 0
        val players = inside.size
        mes("The Wintertodt's energy is at $energy%. There ${if (players == 1) "is 1 player" else "are $players players"} in the prison.") // Authored.
    }

    /* The round clock */

    private fun scheduleRound(now: Int) {
        round.startsAt = now + RESPAWN_TICKS
        for (p in inside) VarPlayerIntMapSetter.set(p, WintVarBits.respawn_delay, RESPAWN_TICKS)
    }

    private fun Player.tick() {
        if (!isInside) return leave(silent = true)
        softTimer(WintTimers.tick, 1)
        val now = currentMapClock
        if (round.tick != now) {
            round.tick = now
            worldTick(now)
        }
        if (round.active) playerTick(this, now)
        regen(this, now)
        hud(this)
    }

    private fun worldTick(now: Int) {
        if (!round.active) {
            if (round.startsAt in 1..now) startRound(now)
            return
        }
        for (b in braziers) {
            val pyro = b.pyro ?: continue
            if (b.state == 1 && b.pyroHp > 0 && now >= b.nextBolt) {
                b.nextBolt = now + BOLT_TICKS
                round.energy = (round.energy - ENERGY_STEP).coerceAtLeast(0)
            }
            if (b.warning == null && b.state == 1 && now % ATTACK_TICKS == b.hud && rollOverEnergy()) {
                if (random.of(BRAZIER_ODDS) == 0) {
                    b.warning =
                        when (random.of(3)) {
                            0 -> Warning.Shatter
                            1 -> Warning.Extinguish
                            else -> Warning.Pyromancer
                        }
                    round.brazierWarnAt[b.hud] = now + WARNING_TICKS
                    worldRepo.spotanimMap(WintSpotanims.area_warning, if (b.warning == Warning.Pyromancer) pyro.coords else b.centre())
                }
            }
            val warnAt = round.brazierWarnAt[b.hud]
            if (warnAt != null && now >= warnAt) {
                round.brazierWarnAt.remove(b.hud)
                resolveBrazierAttack(b)
            }
        }
        if (braziers.none { it.state == 1 }) {
            if (round.regenAt == 0) round.regenAt = now + random.of(1, REGEN_TICKS)
            if (now >= round.regenAt) {
                round.energy = (round.energy + ENERGY_STEP).coerceAtMost(ENERGY_MAX)
                round.regenAt = now + REGEN_TICKS
            }
        } else {
            round.regenAt = 0
        }
        val due = round.snowfalls.filter { now >= it.at }
        for (fall in due) {
            round.snowfalls.remove(fall)
            worldRepo.spotanimMap(WintSpotanims.area_impact, fall.centre)
            for (p in inside.toList()) {
                if (p.coords.chebyshevDistance(fall.centre) <= 1) {
                    hurt(p, 3 * baseDamage(p), "The freezing cold attack of the Wintertodt's magic hits you.") // Authored.
                }
            }
        }
        if (round.energy <= 0) endRound(now)
    }

    private fun Brazier.centre(): CoordGrid = coords.translate(1, 1)

    private fun rollOverEnergy(): Boolean = random.of(ENERGY_MAX) >= round.energy

    private fun resolveBrazierAttack(b: Brazier) {
        val warning = b.warning ?: return
        b.warning = null
        if (b.state != 1) return
        when (warning) {
            Warning.Shatter -> {
                setBrazier(b, 2)
                for (p in inside.toList()) {
                    if (nextToBrazier(p.coords, b)) {
                        hurt(p, 2 * baseDamage(p), "The brazier is broken and shrapnel damages you.") // Authored.
                    }
                }
            }
            Warning.Extinguish -> setBrazier(b, 0)
            Warning.Pyromancer -> {
                b.pyroHp = (b.pyroHp - PYRO_HIT).coerceAtLeast(0)
                if (b.pyroHp == 0) spawnPyro(b, down = true)
            }
        }
    }

    /** The pyromancer at [b]'s spot, standing or down (each is its own cache npc). */
    private fun spawnPyro(b: Brazier, down: Boolean) {
        b.pyro?.let { if (it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
        val npc =
            if (down) Npc(npcTypes[WintNpcs.pyromancer_down], b.pyroAt) else Npc(npcTypes[WintNpcs.pyromancer], b.pyroAt)
        npc.mode = NpcMode.None
        npcRepo.add(npc, Int.MAX_VALUE)
        b.pyro = npc
    }

    private fun nextToBrazier(at: CoordGrid, b: Brazier): Boolean =
        at.x in b.coords.x - 1..b.coords.x + BRAZIER_SIZE && at.z in b.coords.z - 1..b.coords.z + BRAZIER_SIZE

    private fun playerTick(player: Player, now: Int) {
        val key = player.uid.packed
        if (inSafeArea(player.coords)) return
        val due = nextCold.getOrPut(key) { now + COLD_TICKS }
        if (now < due) return
        nextCold[key] = now + COLD_TICKS
        if (random.of(ENERGY_MAX) >= round.energy) return
        if (random.of(SNOWFALL_ODDS) == 0) {
            round.snowfalls += Snowfall(player.coords, now + WARNING_TICKS)
            worldRepo.spotanimMap(WintSpotanims.area_warning, player.coords)
            return
        }
        val lit = braziers.count { it.state == 1 }.coerceAtMost(MAX_LIT)
        val damage = (16 - warmCount(player) - minOf(2 * lit, 6)) * 100 / player.baseFiremakingLvl.coerceAtLeast(1)
        player.weakQueueList.clear() // Interrupts fletching and feeding, not chopping.
        hurt(player, damage, "The cold of the Wintertodt seeps into your bones.") // Authored (unverified).
        chopResume(player)
    }

    /** The standard formula's (10 - W) x 100 / FM base, used by the snowfall and the shatter. */
    private fun baseDamage(player: Player): Int =
        (10 - warmCount(player)) * 100 / player.baseFiremakingLvl.coerceAtLeast(1)

    private fun hurt(player: Player, percent: Int, message: String) {
        if (percent <= 0) return
        val warmth = (player.vars[WintVarBits.warmth] - percent * 10).coerceAtLeast(0)
        VarPlayerIntMapSetter.set(player, WintVarBits.warmth, warmth)
        player.mes(message)
        if (warmth == 0) {
            player.leave(silent = true)
            VarPlayerIntMapSetter.set(player, WintVarBits.warmth, WARMTH_MAX)
            // A safe death (Ryan 2026-12-08): PlayerDeath drops nothing; WintertodtTest checks it.
            player.queueDeath()
        }
    }

    private val chopping = HashSet<Int>() // transient: an in-progress chop repeat; logout/teleport cancels it

    private fun chopResume(player: Player) {
        // Chopping isn't interrupted by the cold (Wiki): re-queue it if it was running.
        if (player.uid.packed in chopping) player.weakQueue(WintQueues.chop, CHOP_TICKS)
    }

    private fun regen(player: Player, now: Int) {
        val key = player.uid.packed
        val due = nextRegen.getOrPut(key) { now + REGEN_PERIOD }
        if (now < due) return
        nextRegen[key] = now + REGEN_PERIOD
        // 8% a minute + 1% per warm item (max 4): applied every 10 ticks as a sixth of that.
        val perMinute = (BASE_REGEN + warmCount(player)) * 10
        val warmth = (player.vars[WintVarBits.warmth] + perMinute / 6).coerceAtMost(WARMTH_MAX)
        VarPlayerIntMapSetter.set(player, WintVarBits.warmth, warmth)
    }

    private fun startRound(now: Int) {
        round.active = true
        round.energy = ENERGY_MAX
        round.points.clear()
        round.snowfalls.clear()
        round.brazierWarnAt.clear()
        round.regenAt = 0
        for (b in braziers) {
            setBrazier(b, 0)
            b.pyroHp = PYRO_HP
            b.warning = null
            b.nextBolt = now + BOLT_TICKS
            spawnPyro(b, down = false)
        }
        for (p in inside) {
            VarPlayerIntMapSetter.set(p, WintVarBits.respawn_delay, 0)
            p.mes("The Wintertodt has returned!") // Authored.
        }
    }

    private fun endRound(now: Int) {
        round.active = false
        for (b in braziers) {
            setBrazier(b, 0)
            b.pyro?.let { if (it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
            b.pyro = null
        }
        for (p in inside.toList()) {
            val points = round.points[p.uid.packed] ?: 0
            if (points < REWARD_POINTS) {
                p.mes("You did not earn enough points to be worthy of a gift from the citizens of Kourend this time.")
                continue
            }
            p.statAdvance(stats.firemaking, REWARD_XP * p.baseFiremakingLvl * xpMods.get(p, stats.firemaking))
            val kills = p.vars[WintVarps.kills] + 1
            VarPlayerIntMapSetter.set(p, WintVarps.kills, kills)
            p.mes("Your subdued Wintertodt count is: $kills.") // Authored.
            diaries.complete(p, DiaryTask.KourendWintertodt)
            val rolls = rewardRolls(points)
            val pool = (p.vars[WintVarBits.reward_pool] + rolls).coerceAtMost(CART_MAX)
            VarPlayerIntMapSetter.set(p, WintVarBits.reward_pool, pool)
            p.mes("You have gained $rolls rewards. They are waiting for you in the Reward Cart.") // Authored.
        }
        round.points.clear()
        scheduleRound(now)
    }

    /** 2 at 500, +1 per 500 more; between milestones, 1% of an extra per 5 points. */
    private fun rewardRolls(points: Int): Int {
        val whole = points / REWARD_POINTS + 1
        val chance = (points % REWARD_POINTS) / 5
        return whole + if (random.of(100) < chance) 1 else 0
    }

    private fun idle() {
        round.active = false
        round.startsAt = 0
        for (b in braziers) {
            setBrazier(b, 0)
            b.pyro?.let { if (it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
            b.pyro = null
        }
    }

    private fun setBrazier(b: Brazier, state: Int) {
        val into =
            when (state) {
                1 -> WintLocs.brazier_lit
                2 -> WintLocs.brazier_broken
                else -> WintLocs.brazier
            }
        b.state = state
        for (type in listOf(WintLocs.brazier, WintLocs.brazier_lit, WintLocs.brazier_broken)) {
            if (type == into) continue
            val loc = locRepo.findExact(b.coords, type) ?: continue
            locRepo.change(loc, into, Int.MAX_VALUE)
            return
        }
    }

    private fun brazierAt(loc: BoundLocInfo): Brazier? = braziers.firstOrNull { it.coords == loc.coords }

    private fun hud(player: Player) {
        val pyros = braziers.map { if (it.pyro == null || it.pyroHp > 0) 1 else 0 }
        val states = braziers.map { it.state }
        player.runClientScript(
            HUD_SCRIPT,
            round.points[player.uid.packed] ?: 0,
            if (round.active) round.energy else 0,
            pyros[0], pyros[1], pyros[2], pyros[3],
            states[0], states[1], states[2], states[3],
        )
    }

    private fun addPoints(player: Player, points: Int) {
        if (!round.active) return
        round.points.merge(player.uid.packed, points, Int::plus)
    }

    private fun inSafeArea(at: CoordGrid): Boolean = at.x in SAFE_X && at.z in SAFE_Z

    private fun warmCount(player: Player): Int =
        player.worn.count { it != null && it.id in warmItems }.coerceAtMost(MAX_WARM)

    /* Braziers */

    private fun ProtectedAccess.light(loc: BoundLocInfo) {
        val b = brazierAt(loc) ?: return
        if (!round.active) {
            mes("There's no need to do that right now.") // Authored.
            return
        }
        if (player.baseFiremakingLvl < FM_REQ) return mes("You need a Firemaking level of 50 to light this brazier.") // Authored.
        if (b.pyroHp == 0) {
            mes("The brazier can't be lit until the Pyromancer is healed.") // Authored (Wiki rule).
            return
        }
        val torch = player.worn.any { it != null && (it.id == WintObjs.torch.id || it.id == WintObjs.torch_offhand.id) }
        if (WintObjs.tinderbox !in inv && !torch) {
            mes("You need a tinderbox or a bruma torch to light the brazier.") // Authored.
            return
        }
        if (b.state != 0) return
        setBrazier(b, 1)
        b.nextBolt = mapClock + random.of(2, 8)
        statAdvance(stats.firemaking, LIGHT_XP * player.baseFiremakingLvl * xpMods.get(player, stats.firemaking))
        addPoints(player, POINTS_LIGHT)
        mes("You light the brazier.") // Authored.
    }

    private fun ProtectedAccess.fix(loc: BoundLocInfo) {
        val b = brazierAt(loc) ?: return
        if (!round.active || b.state != 2) return
        if (WintObjs.hammer !in inv) {
            mes("You need a hammer to fix the brazier.") // Authored.
            return
        }
        setBrazier(b, 0)
        statAdvance(stats.construction, FIX_XP * player.constructionLvl * xpMods.get(player, stats.construction))
        addPoints(player, POINTS_FIX)
        mes("You fix the brazier.") // Authored.
    }

    private fun ProtectedAccess.feed(loc: BoundLocInfo) {
        val b = brazierAt(loc) ?: return
        feedBrazier(b)
    }

    private fun ProtectedAccess.feedNearest() {
        val b = braziers.filter { it.state == 1 }.minByOrNull { it.centre().chebyshevDistance(player.coords) } ?: return
        if (b.centre().chebyshevDistance(player.coords) > FEED_REACH) return
        feedBrazier(b)
    }

    private fun ProtectedAccess.feedBrazier(b: Brazier) {
        if (!round.active || b.state != 1) return
        if (player.baseFiremakingLvl < FM_REQ) return
        val kindling = WintObjs.kindling in inv
        val item = if (kindling) WintObjs.kindling else if (WintObjs.root in inv) WintObjs.root else null
        if (item == null) {
            mes("You have run out of bruma roots.") // Authored.
            return
        }
        invDel(inv, item, 1)
        val xp = if (kindling) KINDLING_XP else ROOT_XP
        statAdvance(stats.firemaking, xp * player.baseFiremakingLvl * xpMods.get(player, stats.firemaking))
        addPoints(player, if (kindling) POINTS_KINDLING else POINTS_ROOT)
        if (WintObjs.kindling in inv || WintObjs.root in inv) weakQueue(WintQueues.feed, FEED_TICKS)
    }

    /* Roots, kindling, herbs */

    private fun ProtectedAccess.chop() {
        if (!player.isInside) return
        val axe = Woodcutting.findAxe(player, objTypes)
        if (axe == null) {
            mes("You need an axe to chop down the roots.") // Authored.
            chopping -= player.uid.packed
            return
        }
        if (inv.isFull()) {
            mes("Your inventory is too full to hold any more roots.") // Authored.
            chopping -= player.uid.packed
            return
        }
        chopping += player.uid.packed
        if (statRandom(stats.woodcutting, CHOP_LOW, CHOP_HIGH, invisibleLvls)) {
            invAdd(inv, WintObjs.root, 1)
            statAdvance(stats.woodcutting, ROOT_CHOP_XP * player.woodcuttingLvl * xpMods.get(player, stats.woodcutting))
            spam("You get a bruma root.") // Authored.
        }
        if (inv.isFull()) {
            chopping -= player.uid.packed
            return
        }
        weakQueue(WintQueues.chop, CHOP_TICKS)
    }

    private val fletchCount = HashMap<Int, Int>() // transient: an in-progress fletch run's count; ends with the run

    private fun ProtectedAccess.fletch() {
        chopping -= player.uid.packed
        if (WintObjs.root !in inv) return
        if (inSafeArea(player.coords)) {
            mes("It's too cold to fletch here; move further into the prison.") // Authored (Wiki rule).
            return
        }
        invDel(inv, WintObjs.root, 1)
        invAdd(inv, WintObjs.kindling, 1)
        statAdvance(stats.fletching, KINDLING_FLETCH_XP * player.fletchingLvl * xpMods.get(player, stats.fletching))
        val key = player.uid.packed
        val count = fletchCount.merge(key, 1, Int::plus) ?: 1
        if (WintObjs.root !in inv) {
            fletchCount.remove(key)
            return
        }
        // Fletching knife: a tick faster from the second kindling (Wiki).
        val fast = WintObjs.fletching_knife in inv && count >= 1
        weakQueue(WintQueues.fletch, if (fast) FLETCH_TICKS - 1 else FLETCH_TICKS)
    }

    private fun ProtectedAccess.pickHerb() {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored.
            return
        }
        invAdd(inv, WintObjs.herb, 1)
        spam("You pick a bruma herb.") // Authored.
    }

    private fun ProtectedAccess.take(obj: ObjType, name: String) {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored.
            return
        }
        invAdd(inv, obj, 1)
        spam("You take a $name.") // Authored.
    }

    /* Rejuvenation */

    private fun ProtectedAccess.mix() {
        if (!player.isQuestComplete(DRUIDIC_RITUAL)) {
            mes("You need to complete Druidic Ritual to make this; Brew'ma can do it for you.") // Authored.
            return
        }
        invDel(inv, WintObjs.herb, 1)
        invDel(inv, WintObjs.unf, 1)
        invAdd(inv, WintObjs.potion4, 1)
        statAdvance(stats.herblore, MIX_XP * player.herbloreLvl * xpMods.get(player, stats.herblore))
        spam("You mix the bruma herb into the potion.") // Authored.
    }

    private fun ProtectedAccess.useDose(slot: Int? = null): Boolean {
        val index = slot ?: inv.indexOfFirst { obj -> obj != null && WintObjs.potions.any { it.id == obj.id } }.takeIf { it >= 0 }
        index ?: return false
        val obj = inv[index] ?: return false
        val dose = WintObjs.potions.indexOfFirst { it.id == obj.id }
        if (dose < 0) return false
        invDel(inv, WintObjs.potions[dose], 1, slot = index)
        if (dose < WintObjs.potions.lastIndex) invAdd(inv, WintObjs.potions[dose + 1], 1, slot = index)
        return true
    }

    private fun ProtectedAccess.drink(slot: Int) {
        if (!useDose(slot)) return
        warm(DOSE_WARMTH)
        spam("You drink some of the rejuvenation potion.") // Authored.
    }

    private fun ProtectedAccess.warm(percent: Int) {
        if (!player.isInside) return
        vars[WintVarBits.warmth] = (vars[WintVarBits.warmth] + percent * 10).coerceAtMost(WARMTH_MAX)
    }

    private fun ProtectedAccess.ateFood(obj: ObjType) {
        val name = objTypes[obj].internalName.orEmpty()
        if (name in FOOD_EXCLUDED) return
        if (EatingHooks.heal(name, player.baseHitpointsLvl) >= FOOD_MIN_HEAL) warm(FOOD_WARMTH)
    }

    private fun ProtectedAccess.heal(npc: Npc) {
        val b = braziers.firstOrNull { it.pyro === npc } ?: return
        if (b.pyroHp >= PYRO_HP) {
            mes("The Pyromancer doesn't need your help right now.") // Authored.
            return
        }
        if (!useDose()) {
            mes("You need a rejuvenation potion to help the Pyromancer.") // Authored.
            return
        }
        val wasDown = b.pyroHp == 0
        b.pyroHp = PYRO_HP
        if (wasDown) spawnPyro(b, down = false)
        b.nextBolt = mapClock + random.of(2, 8)
        addPoints(player, POINTS_HEAL)
        spam("You help the Pyromancer.") // Authored.
    }

    /* Brew'ma (Transcript:Brew'ma) */

    private suspend fun ProtectedAccess.talkBrewma(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(quiz, "Who are you?")
            chatNpc(neutral, "My name is Brew'ma. I'm here to assist adventurers like you with potion making.")
            chatNpc(neutral, "If you hand me a herb from the Bruma tree and one of the unfinished potions from the crate, I can combine the two if you lack the... talent to do so yourself.")
            chatPlayer(happy, "Thanks!")
        }
    }

    private suspend fun ProtectedAccess.brewmaUse(npc: Npc, obj: ObjType) {
        if (obj.id != WintObjs.herb.id && obj.id != WintObjs.unf.id) {
            startDialogue(npc) { chatNpc(neutral, "Sorry, I can't do anything with that.") }
            return
        }
        val herbs = invTotal(inv, WintObjs.herb)
        val unfs = invTotal(inv, WintObjs.unf)
        if (obj.id == WintObjs.herb.id && unfs == 0) {
            startDialogue(npc) {
                chatNpc(neutral, "You don't have any unfinished potions on you. I can't use the herbs without them.")
                objbox(WintObjs.potion4, "Brew'ma quickly mixes zero Rejuvenation potions.")
            }
            return
        }
        if (obj.id == WintObjs.unf.id && herbs == 0) {
            startDialogue(npc) { chatNpc(neutral, "You don't have any Bruma herbs on you. I need them to finish the potions.") }
            return
        }
        val count = minOf(herbs, unfs)
        invDel(inv, WintObjs.herb, count)
        invDel(inv, WintObjs.unf, count)
        invAdd(inv, WintObjs.potion4, count)
        val text = if (count == 1) "Brew'ma quickly mixes a Rejuvenation potion." else "Brew'ma quickly mixes $count Rejuvenation potions."
        startDialogue(npc) { objbox(WintObjs.potion4, text) }
    }

    /* The Reward Cart */

    private fun ProtectedAccess.checkCart() {
        val pool = vars[WintVarBits.reward_pool]
        mes(if (pool == 0) "The cart has no rewards waiting for you." else "The cart has $pool rewards waiting for you.") // Authored.
    }

    private fun ProtectedAccess.search(count: Int) {
        var pool = vars[WintVarBits.reward_pool]
        if (pool == 0) {
            mes("There's nothing waiting for you in the cart.") // Authored.
            return
        }
        repeat(minOf(count, pool)) {
            if (inv.freeSpace() == 0) {
                mes("You don't have enough inventory space.") // Authored.
                vars[WintVarBits.reward_pool] = pool
                return
            }
            val (obj, amount) = rollReward()
            invAddOrDrop(objRepo, obj, amount)
            pool--
        }
        vars[WintVarBits.reward_pool] = pool
    }

    private fun ProtectedAccess.rollReward(): Pair<ObjType, Int> {
        if (random.of(PHOENIX) == 0) {
            mes("You feel something weird sneaking into your backpack.")
            return WintObjs.phoenix to 1
        }
        if (random.of(DRAGON_AXE) == 0) return WintObjs.dragon_axe to 1
        if (random.of(TOME) == 0) return WintObjs.tome to 1
        if (random.of(OUTFIT_ODDS) == 0) {
            return if (owned(WintObjs.warm_gloves) >= MAX_SPARE) WintObjs.magic_seed to 1 else WintObjs.warm_gloves to 1
        }
        if (random.of(OUTFIT_ODDS) == 0) {
            return if (owned(WintObjs.torch) + owned(WintObjs.torch_offhand) >= MAX_SPARE) WintObjs.torstol_seed to random.of(2, 3)
            else WintObjs.torch to 1
        }
        if (random.of(OUTFIT_ODDS) == 0) {
            val pieces = listOf(WintObjs.pyro_garb, WintObjs.pyro_hood, WintObjs.pyro_robe, WintObjs.pyro_boots)
            return pieces.minBy { owned(it) } to 1
        }
        if (random.of(BURNT_PAGE) == 0) return WintObjs.burnt_page to random.of(7, 29)
        return table.roll(random, player, objTypes)
    }

    private fun ProtectedAccess.owned(obj: ObjType): Int =
        invTotal(inv, obj) + player.worn.count { it?.id == obj.id } + bank.count(objTypes[obj])

    private companion object {
        val PRISON_X = 1600..1660
        val PRISON_Z = 3968..4032
        val SAFE_X = 1625..1635
        val SAFE_Z = 3968..3987
        val INSIDE = CoordGrid(1630, 3968, 0)
        val OUTSIDE = CoordGrid(1630, 3962, 0)
        val FOOD_EXCLUDED = setOf("triangle_sandwich", "wine")

        const val HUD_SCRIPT = 1421
        const val INSIDE_EVENT = 1433
        const val FM_REQ = 50
        const val ENERGY_MAX = 3500
        const val ENERGY_STEP = 35
        const val BOLT_TICKS = 14
        const val REGEN_TICKS = 35
        const val RESPAWN_TICKS = 100
        const val ATTACK_TICKS = 10
        const val COLD_TICKS = 10
        const val WARNING_TICKS = 3
        const val BRAZIER_ODDS = 4
        const val SNOWFALL_ODDS = 5
        const val BRAZIER_SIZE = 3
        const val MAX_LIT = 3
        const val MAX_WARM = 4
        const val PYRO_HP = 14
        const val PYRO_HIT = 7
        const val WARMTH_MAX = 1000
        const val REGEN_PERIOD = 10
        const val BASE_REGEN = 8
        const val DOSE_WARMTH = 30
        const val FOOD_WARMTH = 35
        const val FOOD_MIN_HEAL = 4
        const val LIGHT_XP = 6.0
        const val ROOT_XP = 3.0
        const val KINDLING_XP = 3.8
        const val FIX_XP = 4.0
        const val ROOT_CHOP_XP = 0.3
        const val KINDLING_FLETCH_XP = 0.6
        const val MIX_XP = 0.1
        const val REWARD_XP = 100.0
        const val POINTS_LIGHT = 25
        const val POINTS_ROOT = 10
        const val POINTS_KINDLING = 25
        const val POINTS_FIX = 25
        const val POINTS_HEAL = 75
        const val REWARD_POINTS = 500
        const val CART_MAX = 8000
        const val BIG_SEARCH = 5
        /** Wiki "Bruma roots": "The skilling timer for bruma roots is 3 game ticks." (was 4, rsmod-backlog#1228). */
        const val CHOP_TICKS = 3
        const val CHOP_LOW = 64
        const val CHOP_HIGH = 200
        const val FLETCH_TICKS = 4
        const val FEED_TICKS = 2
        const val FEED_REACH = 3
        const val PHOENIX = 5000
        const val DRAGON_AXE = 10_000
        const val TOME = 1000
        const val OUTFIT_ODDS = 150
        const val BURNT_PAGE = 45
        const val MAX_SPARE = 3
    }
}

/** The Reward Cart's standard table (`reward_cart.tsv`, from the Wiki's Reward Cart page). */
internal class RewardTable(private val rows: Map<String, List<Row>>) {
    class Row(val obj: ObjType, val min: Int, val max: Int, val skill: String, val level: Int)

    fun roll(random: GameRandom, player: Player, objTypes: ObjTypeList): Pair<ObjType, Int> {
        val pick = random.of(25)
        val category =
            when {
                pick < 3 -> "logs"
                pick < 6 -> "gems"
                pick < 9 -> "ores"
                pick < 12 -> "herbs"
                pick < 15 -> "seeds"
                pick < 18 -> "fish"
                pick < 23 -> "coins"
                pick < 24 -> "saltpetre"
                else -> "dynamite"
            }
        val options =
            when (category) {
                "coins" -> rows.getValue("other").filter { it.obj.internalNameOf(objTypes) == "coins" }
                "saltpetre" -> rows.getValue("other").filter { it.obj.internalNameOf(objTypes).endsWith("saltpetre") }
                "dynamite" -> rows.getValue("other").filter { it.obj.internalNameOf(objTypes).contains("dynamite") }
                else -> rows.getValue(category).filter { it.level <= levelOf(player, it.skill) }
            }
        val row = options[random.of(options.size)]
        val amount = random.of(row.min, row.max)
        val noted = category in setOf("logs", "gems", "ores", "herbs", "fish", "saltpetre", "dynamite")
        val obj = if (noted) objTypes.cert(objTypes[row.obj]).let { cert -> cert } else objTypes[row.obj]
        return obj to amount
    }

    private fun ObjType.internalNameOf(objTypes: ObjTypeList): String = objTypes[this].internalName.orEmpty()

    private fun levelOf(player: Player, skill: String): Int =
        when (skill) {
            "woodcutting" -> player.woodcuttingLvl
            "mining" -> player.miningLvl
            "herblore" -> player.herbloreLvl
            "fishing" -> player.fishingLvl
            "farming" -> player.farmingLvl
            else -> Int.MAX_VALUE
        }

    companion object {
        fun load(objTypes: ObjTypeList): RewardTable {
            val byName = objTypes.values.associateBy { it.internalName }
            val rows =
                RewardTable::class.java.getResourceAsStream("reward_cart.tsv")!!.bufferedReader().readLines()
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                    .map { it.split('\t') }
                    .groupBy({ it[0].let { c -> if (c == "special_seeds") "special" else c } }) {
                        Row(byName.getValue(it[1]), it[2].toInt(), it[3].toInt(), it[4], it[5].toInt())
                    }
            return RewardTable(rows)
        }
    }
}

