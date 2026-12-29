package org.rsmod.content.bosses.whisperer

import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.freeze.isFrozen
import org.rsmod.api.npc.headbar.headbarFill
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.freeze.unfreeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.toolkit.BossRealm
import org.rsmod.content.bosses.toolkit.BossSanity
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.headbar.Headbar
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Whisperer's three specials and the bind after each (rsmod-backlog#402 step c). Wiki "The Whisperer/Strategies",
 * Special attacks:
 * - At 720, 495 and 270 hitpoints (80%, 55%, 30%) one special each, in one of two orders: Corrupted Seeds, Screech,
 *   Soul Siphon; or Screech, Soul Siphon, Corrupted Seeds ([ROTATIONS]).
 * - During one she "will take 70% less damage outside of the Shadow Realm and 60% within" ([reduce]).
 * - Corrupted Seeds: in the centre, seeds around her. All the light green ones stepped on stops it; the timer out:
 *   "75 damage and lose 75% sanity"; stopped without a dark green one: "restore sanity by 15%"; a dark green one: "15-25
 *   damage". The light green ones are told apart only in the Shadow Realm, and can be stepped on in either realm.
 * - Screech: "teleport to the southern end of the cathedral", "three screeches", pillars of 20, 40 or 60 health (seen
 *   only in the Shadow Realm); safe "within the 2x2 square directly behind a pillar"; "each screech will deal 20 damage
 *   to every pillar and destroy the pillar the player is hiding behind"; a screech: "45 damage and drains sanity by
 *   45%"; "the blackstone fragment deactivates within a few seconds and prevents a swap back for the remaining special
 *   duration".
 * - Soul Siphon: in the centre, "twelve lost souls", a chant of "20 ticks"; "kill at least one set of souls chanting the
 *   same phrase", else "50 damage to the player and heals her for 100 health"; souls "can only be damaged in the Shadow
 *   Realm". Vita (2): ~20% hitpoints; Oratio (3): ~20% prayer; Sanitas (3): 15% sanity; Mors (4): 50 damage to her, 75
 *   if all twelve are killed.
 * - The bind: "a binding projectile at the player that lasts for ~8 seconds. She will then move towards the player in an
 *   attempt to melee them"; an ice or binding spell on her ends the player's bind; "at least 10 tiles away from where
 *   she launches the projectile, they will unbind"; "after the first special, the Whisperer can sometimes forgo the
 *   binding projectile"; damaged past the next threshold she begins that special instead; "after the third special
 *   attack, the Whisperer will simply cancel the melee attempt if she falls below 100 health".
 * Every tile here is the original server's, in the real realm, and still to be checked against the map probe
 * (WhispererMapProbeTest): "from the probe". Ticks the Wiki doesn't give are Estimate (WHISPERER-CHOICES.md).
 */
public class WhispererSpecials internal constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val locRepo: LocRepository,
    private val collision: CollisionFlagMap,
    private val offset: () -> Pair<Int, Int>,
    private val inside: (Player) -> Boolean,
) {
    enum class Kind {
        Seeds,
        Screech,
        Souls,
    }

    /** One special as it runs. */
    abstract class Run(val kind: Kind, val target: Player, val startedAt: Int)

    class SeedRun(target: Player, startedAt: Int, val endsAt: Int) : Run(Kind.Seeds, target, startedAt) {
        val safe = HashMap<CoordGrid, List<LocInfo>>()
        val danger = HashMap<CoordGrid, List<LocInfo>>()
        var dangerStepped: Boolean = false
    }

    class Pillar(val tile: CoordGrid, val real: Npc, val shadow: Npc, var hp: Int)

    class ScreechRun(target: Player, startedAt: Int) : Run(Kind.Screech, target, startedAt) {
        val pillars = ArrayList<Pillar>()
        var screechesLeft: Int = SCREECH_COUNT
        var nextScreechAt: Int = startedAt + SCREECH_FIRST_TICKS
        var lockedAt: Int = startedAt + SCREECH_FRAGMENT_TICKS
    }

    enum class Phrase(val count: Int, val chant: String) {
        Vita(2, "Vita!"),
        Oratio(3, "Oratio!"),
        Sanitas(3, "Sanitas!"),
        Mors(4, "Mors!"),
    }

    class Soul(val phrase: Phrase, val real: Npc, val shadow: Npc) {
        var dead: Boolean = false
    }

    class SoulRun(target: Player, startedAt: Int, val endsAt: Int) : Run(Kind.Souls, target, startedAt) {
        val souls = ArrayList<Soul>()
    }

    /** The bind and her walk after it: [landsAt] the bind lands, until [endsAt] she walks to melee. */
    class Bind(val target: Player, val from: CoordGrid, val landsAt: Int, val endsAt: Int) {
        var landed: Boolean = false
    }

    /* Starting one */

    /** The order of her three specials for one fight (one of the Wiki's two). */
    fun rotation(): List<Kind> = ROTATIONS[random.of(ROTATIONS.size)]

    /** Whether she is due her next special at [hitpoints] ([started] so far). */
    fun due(started: Int, hitpoints: Int): Boolean = started < THRESHOLDS.size && hitpoints <= THRESHOLDS[started]

    fun start(npc: Npc, kind: Kind, target: Player, now: Int): Run {
        // Each tile is used in both realms (the real one and its twin), whichever she stands in.
        return when (kind) {
            Kind.Seeds -> seeds(npc, target, now)
            Kind.Screech -> screech(npc, target, now)
            Kind.Souls -> souls(npc, target, now)
        }
    }

    private fun seeds(npc: Npc, target: Player, now: Int): Run {
        npc.telejump(collision, npc.spawnCoords)
        npc.anim(WhispererSpecialSeqs.seeds)
        target.mes(SEED_LINE)
        val run = SeedRun(target, now, now + SEED_TICKS)
        val layout = SEED_LAYOUTS[random.of(SEED_LAYOUTS.size)]
        val (dx, dz) = offset()
        for (tile in layout.safe) run.safe[tile] = seedLocs(tile, dx, dz, WhispererSpecialLocs.seed_shadow_weak)
        for (tile in layout.danger) run.danger[tile] = seedLocs(tile, dx, dz, WhispererSpecialLocs.seed_shadow_danger)
        return run
    }

    /** The plain seed in the real realm; the one that tells it apart on the same tile in the Shadow Realm. */
    private fun seedLocs(tile: CoordGrid, dx: Int, dz: Int, shadowType: org.rsmod.game.type.loc.LocType): List<LocInfo> {
        val out = ArrayList<LocInfo>(2)
        runCatching { locRepo.add(tile, WhispererSpecialLocs.seed_real, SEED_TICKS + 1, LocAngle.West, LocShape.CentrepieceStraight) }
            .getOrNull()
            ?.let { out += it }
        runCatching { locRepo.add(tile.translate(dx, dz), shadowType, SEED_TICKS + 1, LocAngle.West, LocShape.CentrepieceStraight) }
            .getOrNull()
            ?.let { out += it }
        return out
    }

    private fun screech(npc: Npc, target: Player, now: Int): Run {
        npc.telejump(collision, npc.spawnCoords.translate(0, SCREECH_SOUTH_DZ))
        npc.anim(WhispererSpecialSeqs.screech_start)
        target.mes(SCREECH_LINE)
        val run = ScreechRun(target, now)
        val (dx, dz) = offset()
        val hps = pillarHitpoints(PILLAR_PAIRS[random.of(PILLAR_PAIRS.size)])
        for ((i, tile) in PILLAR_TILES.withIndex()) {
            val real = Npc(npcTypes[WhispererSpecialNpcs.pillar], tile)
            val shadow = Npc(npcTypes[WhispererSpecialNpcs.pillar_shadow], tile.translate(dx, dz))
            npcRepo.add(real, SCREECH_TICKS)
            npcRepo.add(shadow, SCREECH_TICKS)
            val pillar = Pillar(tile, real, shadow, hps[i])
            showPillar(pillar)
            run.pillars += pillar
        }
        return run
    }

    /** Its health, on the Shadow Realm's pillar only (the Wiki: "only be seen when in the Shadow Realm"). */
    private fun showPillar(pillar: Pillar) {
        val npc = pillar.shadow
        if (!npc.isSlotAssigned) return
        val bar = npc.visHeadbar(params.headbar)
        val fill = headbarFill(bar.segments, pillar.hp, PILLAR_MAX_HP)
        npc.showHeadbar(Headbar.fromNoSource(bar.id, bar.id, fill, fill, 0, 0))
    }

    private fun souls(npc: Npc, target: Player, now: Int): Run {
        npc.telejump(collision, npc.spawnCoords)
        npc.anim(WhispererSpecialSeqs.souls_start)
        target.mes(SOULS_LINE)
        val run = SoulRun(target, now, now + SOUL_CHANT_TICKS)
        val (dx, dz) = offset()
        // Ours: which spot chants which phrase is drawn each time (the Wiki shows sets in rows and an "L", not where).
        val phrases = random.shuffled(Phrase.entries.flatMap { p -> List(p.count) { p } })
        for ((i, tile) in SOUL_TILES.withIndex()) {
            val real = Npc(npcTypes[WhispererSpecialNpcs.soul], tile)
            val shadow = Npc(npcTypes[WhispererSpecialNpcs.soul_vulnerable], tile.translate(dx, dz))
            npcRepo.add(real, SOUL_CHANT_TICKS + SOUL_LINGER_TICKS)
            npcRepo.add(shadow, SOUL_CHANT_TICKS + SOUL_LINGER_TICKS)
            real.say(phrases[i].chant)
            shadow.say(phrases[i].chant)
            run.souls += Soul(phrases[i], real, shadow)
        }
        return run
    }

    /* Each tick */

    /** One tick of [run]; true once it is over. */
    fun step(npc: Npc, run: Run, now: Int): Boolean =
        when (run) {
            is SeedRun -> seedStep(npc, run, now)
            is ScreechRun -> screechStep(npc, run, now)
            is SoulRun -> soulStep(npc, run, now)
            else -> true
        }

    private fun realTile(p: Player): CoordGrid {
        val realm = checkNotNull(BossRealm.of(WhispererScript.KEY))
        return if (BossRealm.inTwin(realm, p.coords)) p.coords.translate(-realm.dx, -realm.dz) else p.coords
    }

    private fun seedStep(npc: Npc, run: SeedRun, now: Int): Boolean {
        val target = run.target
        if (inside(target)) {
            val at = realTile(target)
            run.safe.remove(at)?.let { remove(it) }
            run.danger.remove(at)?.let {
                remove(it)
                run.dangerStepped = true
                target.queueHit(npc, 1, HitType.Typeless, random.of(SEED_DANGER_MIN, SEED_DANGER_MAX))
            }
        }
        if (run.safe.isEmpty()) {
            if (!run.dangerStepped) BossSanity.change(target, SEED_SANITY_RESTORE)
            target.mes(SEED_DONE_LINE)
            clear(run)
            return true
        }
        if (now < run.endsAt) return false
        if (inside(target)) {
            target.mes(SEED_FAIL_LINE)
            target.queueHit(npc, 1, HitType.Typeless, SEED_FAIL_DAMAGE)
            BossSanity.change(target, -SEED_FAIL_SANITY)
        }
        clear(run)
        return true
    }

    private fun remove(locs: List<LocInfo>) {
        for (loc in locs) runCatching { locRepo.del(loc, Int.MAX_VALUE) }
    }

    private fun screechStep(npc: Npc, run: ScreechRun, now: Int): Boolean {
        val target = run.target
        if (now == run.lockedAt && inside(target)) BossRealm.lock(target, run.nextScreechAt + (run.screechesLeft - 1) * SCREECH_INTERVAL - now + 1)
        if (now < run.nextScreechAt) return false
        npc.anim(WhispererSpecialSeqs.screech_end)
        run.screechesLeft--
        run.nextScreechAt = now + SCREECH_INTERVAL
        val at = realTile(target)
        val shelter = run.pillars.firstOrNull { it.hp > 0 && covers(it, at) }
        for (pillar in run.pillars) {
            if (pillar.hp <= 0) continue
            pillar.hp = if (pillar === shelter) 0 else maxOf(0, pillar.hp - SCREECH_PILLAR_DAMAGE)
            if (pillar.hp <= 0) delPillar(pillar) else showPillar(pillar)
        }
        if (shelter == null && inside(target)) {
            target.queueHit(npc, 1, HitType.Typeless, SCREECH_DAMAGE)
            BossSanity.change(target, -SCREECH_SANITY)
        }
        if (run.screechesLeft > 0) return false
        clear(run)
        return true
    }

    /** "The 2x2 square directly behind a pillar": the two rows north of it (she screeches from the south). */
    private fun covers(pillar: Pillar, tile: CoordGrid): Boolean {
        val size = pillar.real.size
        val dx = tile.x - pillar.tile.x
        val dz = tile.z - (pillar.tile.z + size)
        return tile.level == pillar.tile.level && dx in 0 until 2 && dz in 0 until 2
    }

    private fun delPillar(pillar: Pillar) {
        for (n in listOf(pillar.real, pillar.shadow)) if (n.isSlotAssigned) runCatching { npcRepo.del(n, Int.MAX_VALUE) }
    }

    /** A soul of hers died (only the Shadow Realm's can be hit): its twin goes with it. */
    fun soulKilled(run: Run?, npc: Npc): Boolean {
        if (run !is SoulRun) return false
        val soul = run.souls.firstOrNull { it.shadow === npc } ?: return false
        soul.dead = true
        if (soul.real.isSlotAssigned) runCatching { npcRepo.del(soul.real, Int.MAX_VALUE) }
        return true
    }

    private fun soulStep(npc: Npc, run: SoulRun, now: Int): Boolean {
        if (now < run.endsAt) {
            if ((now - run.startedAt) % SOUL_CHANT_EVERY == 0) {
                for (s in run.souls) if (!s.dead) for (n in listOf(s.real, s.shadow)) if (n.isSlotAssigned) n.say(s.phrase.chant)
            }
            return false
        }
        val target = run.target
        npc.anim(WhispererSpecialSeqs.souls_end)
        val done = Phrase.entries.filter { p -> run.souls.filter { it.phrase == p }.all { it.dead } }
        if (inside(target)) {
            if (done.isEmpty()) {
                target.mes(SOULS_FAIL_LINE)
                target.queueHit(npc, 1, HitType.Typeless, SOULS_FAIL_DAMAGE)
                npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + SOULS_FAIL_HEAL)
            }
            for (p in done) {
                target.mes("${p.chant} $SOUL_SET_LINE")
                when (p) {
                    Phrase.Vita -> target.statHeal(stats.hitpoints, 0, SOUL_RESTORE_PERCENT)
                    Phrase.Oratio -> target.statHeal(stats.prayer, 0, SOUL_RESTORE_PERCENT)
                    Phrase.Sanitas -> BossSanity.change(target, SOUL_SANITY_RESTORE)
                    Phrase.Mors -> {
                        val all = run.souls.all { it.dead }
                        // Typeless, from no one (the souls'): it can't take her to 0 here, her enrage stays a player's.
                        val damage = minOf(if (all) MORS_ALL_DAMAGE else MORS_DAMAGE, npc.hitpoints - 1)
                        if (damage > 0) npc.hitpoints -= damage
                    }
                }
            }
        }
        clear(run)
        return true
    }

    /** Everything a special left on the map goes. */
    fun clear(run: Run?) {
        when (run) {
            is SeedRun -> {
                for (locs in run.safe.values + run.danger.values) remove(locs)
                run.safe.clear()
                run.danger.clear()
            }
            is ScreechRun -> for (p in run.pillars) delPillar(p)
            is SoulRun -> for (s in run.souls) for (n in listOf(s.real, s.shadow)) if (n.isSlotAssigned) runCatching { npcRepo.del(n, Int.MAX_VALUE) }
            else -> {}
        }
    }

    /* The bind */

    /** After a special (the first's sometimes skipped: [BIND_SKIP_IN] Estimate): her bind, or null for none. */
    fun bind(npc: Npc, target: Player, specialsDone: Int, now: Int): Bind? {
        if (!inside(target)) return null
        if (specialsDone > 1 && random.of(BIND_SKIP_IN) == 0) return null
        npc.anim(WhispererSpecialSeqs.bind)
        npc.facePlayer(target)
        return Bind(target, npc.coords, now + BIND_LAND_TICKS, now + BIND_LAND_TICKS + BIND_TICKS)
    }

    /**
     * One tick of [bind] (her walk to melee). True once it is over: the bind's time is up, or she gave up (below 100
     * after her third special).
     */
    fun bindStep(npc: Npc, bind: Bind, specialsDone: Int, now: Int): Boolean {
        val target = bind.target
        // Its target dead or out of her arena: the bind is over, she doesn't walk after them (review 2cc53051a, 3).
        if (!inside(target)) return endBind(target)
        if (!bind.landed && now >= bind.landsAt) {
            bind.landed = true
            if (inside(target) && target.freeze(BIND_TICKS, immunityTicks = 0)) target.mes(BIND_LINE)
        }
        if (bind.landed && target.isFrozen()) {
            // "If the player stands at least 10 tiles away from where she launches the projectile, they will unbind";
            // her frozen by a spell ends it too.
            if (target.coords.chebyshevDistance(bind.from) >= UNBIND_TILES || npc.isFrozen()) target.unfreeze()
        }
        if (specialsDone >= THRESHOLDS.size && npc.hitpoints < GIVE_UP_HITPOINTS) return endBind(target)
        if (now >= bind.endsAt) return endBind(target)
        if (bind.landed && !npc.isFrozen()) npc.walk(target.coords)
        return false
    }

    /** The bind ends now (her melee, a special, her reset): the player is free. */
    fun release(bind: Bind) {
        endBind(bind.target)
    }

    private fun endBind(target: Player): Boolean {
        if (target.isFrozen()) target.unfreeze()
        return true
    }

    /** "70% less damage outside of the Shadow Realm and 60% within" (the attacker's realm). */
    fun reduce(damage: Int, attackerInTwin: Boolean): Int = damage * (100 - if (attackerInTwin) TWIN_REDUCTION else REAL_REDUCTION) / 100

    private class Layout(val safe: List<CoordGrid>, val danger: List<CoordGrid>)

    companion object {
        /** Wiki: 720 (80%), 495 (55%), 270 (30%). */
        val THRESHOLDS: List<Int> = listOf(720, 495, 270)
        val ROTATIONS: List<List<Kind>> = listOf(listOf(Kind.Seeds, Kind.Screech, Kind.Souls), listOf(Kind.Screech, Kind.Souls, Kind.Seeds))
        const val REAL_REDUCTION: Int = 70
        const val TWIN_REDUCTION: Int = 60

        const val SEED_FAIL_DAMAGE: Int = 75
        const val SEED_FAIL_SANITY: Int = 75
        const val SEED_SANITY_RESTORE: Int = 15
        const val SEED_DANGER_MIN: Int = 15
        const val SEED_DANGER_MAX: Int = 25
        /** Estimate: the original server's 40 (the Wiki: "if the timer runs out", no number). */
        const val SEED_TICKS: Int = 40

        const val SCREECH_COUNT: Int = 3
        const val SCREECH_DAMAGE: Int = 45
        const val SCREECH_SANITY: Int = 45
        const val SCREECH_PILLAR_DAMAGE: Int = 20
        const val PILLAR_MAX_HP: Int = 60
        /**
         * Wiki: 20, 40 or 60, "look for the 60-health pillar, and then look for a 40-health pillar nearby the 60-health
         * pillar". Ours: six of 20, one 40 and one 60, the 40 and the 60 drawn as one of these pairs ([PILLAR_TILES]
         * indices, the 40's first): pillars whose squares behind are at most 5 tiles apart, so a player who hides right
         * runs from the 40's to the 60's, and from a 20's beside the 40 to the 40's, within [SCREECH_INTERVAL] with 2 ticks
         * to spare (WhispererRouteTest walks every pair on the real map). Our own layout: none may deal a screech that
         * a right hide can't avoid (52489789956: a 40 and a 60 13 tiles apart, 6 ticks).
         */
        val PILLAR_PAIRS: List<Pair<Int, Int>> =
            listOf(0 to 1, 0 to 2, 1 to 2, 1 to 3, 2 to 3, 2 to 4, 3 to 4, 3 to 5, 4 to 5, 4 to 6, 5 to 6, 5 to 7, 6 to 7)
                .flatMap { (a, b) -> listOf(a to b, b to a) }

        /** Each pillar's health for a drawn [pair] (the 40's index, the 60's): the rest 20. */
        fun pillarHitpoints(pair: Pair<Int, Int>): List<Int> =
            PILLAR_TILES.indices.map {
                when (it) {
                    pair.first -> 40
                    pair.second -> 60
                    else -> 20
                }
            }
        /** Estimate (the original server's): the first screech 14 ticks in, then every 6; the fragment off after 9. */
        const val SCREECH_FIRST_TICKS: Int = 14
        const val SCREECH_INTERVAL: Int = 6
        const val SCREECH_FRAGMENT_TICKS: Int = 9
        const val SCREECH_TICKS: Int = SCREECH_FIRST_TICKS + (SCREECH_COUNT - 1) * SCREECH_INTERVAL + 2
        /** From the probe: "the southern end of the cathedral", 10 tiles south of her own tile (the original server's). */
        const val SCREECH_SOUTH_DZ: Int = -10

        const val SOUL_CHANT_TICKS: Int = 20
        const val SOULS_FAIL_DAMAGE: Int = 50
        const val SOULS_FAIL_HEAL: Int = 100
        const val SOUL_RESTORE_PERCENT: Int = 20
        const val SOUL_SANITY_RESTORE: Int = 15
        const val MORS_DAMAGE: Int = 50
        const val MORS_ALL_DAMAGE: Int = 75
        /** Ours: a soul says its phrase every 4 ticks; souls stay 3 ticks after the chant. */
        const val SOUL_CHANT_EVERY: Int = 4
        const val SOUL_LINGER_TICKS: Int = 3

        /** Wiki "~8 seconds": 13 ticks. Estimate: it lands 6 ticks after she casts (the original server's). */
        const val BIND_TICKS: Int = 13
        const val BIND_LAND_TICKS: Int = 6
        const val UNBIND_TILES: Int = 10
        const val GIVE_UP_HITPOINTS: Int = 100
        /** Ours: after her second and third specials, 1 in 4 binds are skipped ("can sometimes forgo"). */
        const val BIND_SKIP_IN: Int = 4

        /** Ours (no Wiki text for these lines). */
        const val SEED_LINE: String = "The Whisperer scatters corrupted seeds around her!"
        const val SEED_DONE_LINE: String = "You crush the last of the corrupted seeds."
        const val SEED_FAIL_LINE: String = "Leeches from the shadows hatch, draining your health and mind!"
        const val SCREECH_LINE: String = "The Whisperer lets out a piercing screech as pillars rise from the water..."
        const val SOULS_LINE: String = "The Whisperer summons twelve lost souls and begins to chant..."
        const val SOULS_FAIL_LINE: String = "The Whisperer completes her chant, siphoning your soul!"
        const val SOUL_SET_LINE: String = "The lost souls answer."
        const val BIND_LINE: String = "The Whisperer binds you in place!"

        /** From the probe (the original server's, real realm): two seed layouts. */
        private val SEED_LAYOUTS: List<Layout> =
            listOf(
                Layout(
                    safe =
                        tiles(
                            2654 to 6369, 2652 to 6369, 2652 to 6371, 2654 to 6373, 2656 to 6371, 2658 to 6369, 2660 to 6369,
                            2660 to 6371, 2656 to 6373, 2658 to 6373, 2652 to 6367, 2654 to 6365, 2656 to 6367, 2660 to 6367,
                            2656 to 6365, 2658 to 6365,
                        ),
                    danger = tiles(2653 to 6368, 2658 to 6371, 2659 to 6370, 2659 to 6372, 2657 to 6372, 2654 to 6367, 2653 to 6366, 2655 to 6366),
                ),
                Layout(
                    safe =
                        tiles(
                            2651 to 6369, 2651 to 6371, 2655 to 6373, 2653 to 6371, 2661 to 6369, 2661 to 6371, 2657 to 6373,
                            2659 to 6371, 2651 to 6367, 2653 to 6367, 2655 to 6365, 2661 to 6367, 2657 to 6365, 2659 to 6367,
                        ),
                    danger =
                        tiles(
                            2653 to 6369, 2652 to 6369, 2650 to 6369, 2655 to 6375, 2656 to 6375, 2656 to 6373, 2659 to 6369,
                            2660 to 6369, 2662 to 6369, 2657 to 6375, 2655 to 6363, 2656 to 6363, 2656 to 6365, 2657 to 6363,
                        ),
                ),
            )

        /** From the probe (the original server's): the screech pillars' south-west tiles. */
        val PILLAR_TILES: List<CoordGrid> =
            tiles(2646 to 6365, 2648 to 6361, 2651 to 6363, 2654 to 6364, 2657 to 6364, 2660 to 6363, 2663 to 6361, 2665 to 6365)

        /** From the probe (the original server's): the twelve souls. */
        val SOUL_TILES: List<CoordGrid> =
            tiles(
                2650 to 6375, 2650 to 6373, 2648 to 6373, 2648 to 6366, 2650 to 6364, 2652 to 6362, 2662 to 6362, 2662 to 6364,
                2664 to 6364, 2660 to 6375, 2662 to 6373, 2664 to 6371,
            )

        private fun tiles(vararg xz: Pair<Int, Int>): List<CoordGrid> = xz.map { (x, z) -> CoordGrid(x, z, 0) }
    }
}

internal object WhispererSpecialNpcs : NpcReferences() {
    val pillar = find("whisperer_screech_safespot")
    val pillar_shadow = find("whisperer_screech_safespot_shadow")
    val soul = find("whisperer_soul")
    val soul_vulnerable = find("whisperer_soul_vulnerable")
}

internal object WhispererSpecialLocs : LocReferences() {
    val seed_real = find("whisperer_seed_regular_realm_weak")
    val seed_shadow_weak = find("whisperer_seed_shadow_realm_weak")
    val seed_shadow_danger = find("whisperer_seed_shadow_realm_danger")
}

internal object WhispererSpecialSeqs : SeqReferences() {
    val seeds = find("npc_whisperer_01_teleport_summon_leeches_01")
    val screech_start = find("npc_whisperer_01_attack_screech_01_start")
    val screech_end = find("npc_whisperer_01_attack_screech_01_end")
    val souls_start = find("npc_whisperer_01_teleport_summon_souls_01_start")
    val souls_end = find("npc_whisperer_01_teleport_summon_souls_01_end")
    val bind = find("npc_whisperer_01_summon_leeches_01")
}
