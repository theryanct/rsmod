package org.rsmod.content.skills.hunter

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.herbloreLvl
import org.rsmod.api.player.stat.hunterLvl
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Herbiboar hunting on Fossil Island (OSRS Wiki "Herbiboar" and its Module:Herbiboar calculator, the
 * pages of its trail objects, and Transcript:Rock (herbiboar)). The trail data is in
 * `herbiboar.tsv`, all of it taken from the cache (see that file).
 * - Inspect a start object (Hunter 80, boostable, checked only at the start: Wiki) to reveal the
 *   first footprints. Inspect the clue they lead to for the next footprints, and so on. Every
 *   inspection except the first and the last gives 50 Hunter xp (Wiki: the first and last
 *   inspections give no trail roll; Module:Herbiboar counts 50 xp per roll).
 * - The last inspection ends the trail at a tunnel (varbit hunting_trail_ends_fossil = the tunnel's
 *   enum_4595 index). Attacking the tunnel gives Hunter xp by base level (Wiki, Mod Ash): 1,950 at
 *   80, +30 per level to 94, 2,385 at 95, then +19 per level to 99. The stunned herbiboar then
 *   appears (varbit fossil_herbiboar_visible = the index; the multinpc fossil_herbiboar_N shows it,
 *   per enum_1762).
 * - Harvest it (Herblore 31) for 1-3 herbs of one kind, one more with magic secateurs worn or
 *   carried, and 25 Herblore xp per herb after the first. The kind comes from Module:Herbiboar's
 *   cascade by Herblore level: ranarr, torstol, snapdragon, dwarf weed, lantadyme, cadantine,
 *   kwuarm, avantoe, irit, tarromin, harralander, marrentill, then guam if every roll fails. Each
 *   roll uses the module's low/high chance ([successRate]).
 * - Starting a new trail removes an unharvested herbiboar (Wiki). With the warning on (the default,
 *   per the Wiki's 2 September 2021 update) the player is asked first. Check count and Toggle
 *   warning follow the Transcript.
 * - Each trail inspection roll (the 50 xp inspections) may drop a fossil or numulites
 *   ([rollFossil], Wiki FossilDropLines). Each harvest rolls Herbi at 1/6500 (Wiki), awarded through
 *   the pets module's `pets_award` queue.
 * Footprints are shown with value 3 ("hunting_trail_visible_fossil"). The value 4 ("visible180")
 * facing is not used because its direction is unverified in game, as in [Tracking].
 *
 * Unsourced choices (there is no Wiki or cache source for trail generation):
 * - Trail length: the trail ends at its 3rd clue (44%) or 4th (56%), which averages the Wiki's 2.56
 *   rolls. If that clue had no tunnel within 4 tiles the trail would go on to the next one, but
 *   every 3rd and 4th clue spawn_fossil1's trail can reach has a tunnel.
 * - The way on from a clue is picked at random from its other segments (never back the way it
 *   came; herbiboar.tsv leaves out the segments that would need that).
 * - The herbiboar's tunnel is the one within 4 tiles of the trail's last clue (map placement).
 * - The herb kind uses the base Herblore level. The Herblore 31 check uses the boostable level.
 * - Authored (not Wiki): every message not quoted from the Wiki, the new-trail warning's text and
 *   options, and the Check count icon (the cache's huntguide_herbiboar obj).
 * - A relog loses a trail in progress (it is kept in memory, as in [Tracking]); its footprints stay
 *   until a new trail starts. A found herbiboar's tunnel (hunting_trail_ends_fossil) and a
 *   kicked-out herbiboar (fossil_herbiboar_visible) are in perm varps, so they are saved.
 * Not built:
 * - only hunting_trail_spawn_fossil1 has a trail (see herbiboar.tsv for why the other four starts
 *   don't);
 * - the trail failure ("The creature has successfully confused you...": no sourced rate);
 * - the horn of plenty (not in the repo).
 */
class Herbiboar
@Inject
constructor(
    private val random: GameRandom,
    private val xpMods: XpModifiers,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private class Trail(val length: Int, var at: HerbiboarData.Clue, var arrivedBy: String) {
        var inspected = 0
    }

    private val trails = HashMap<Int, Trail>()

    override fun ScriptContext.startup() {
        for (loc in HerbiboarData.spawns) {
            val type = HerbiboarLocRefs.byName.getValue(loc)
            if (!isLocOpBound(type, 2)) onOpLoc2(type) { checkCount() }
            if (!isLocOpBound(type, 3)) onOpLoc3(type) { toggleWarning() }
        }
        for ((loc, legs) in HerbiboarData.starts) {
            val type = HerbiboarLocRefs.byName.getValue(loc)
            if (!isLocOpBound(type, 1)) onOpLoc1(type) { start(legs) }
        }
        for (clue in HerbiboarData.reachable) {
            val type = HerbiboarLocRefs.byName.getValue(clue.loc)
            if (!isLocOpBound(type, 1)) onOpLoc1(type) { inspect(clue) }
        }
        val tunnel = HerbiboarLocs.tunnel
        if (!isLocOpBound(tunnel, 1)) onOpLoc1(tunnel) { attack(it.loc) }
        if (!isLocOpBound(tunnel, 2)) onOpLoc2(tunnel) { search(it.loc) }
        val boar = HerbiboarNpcs.visible
        if (!isNpcOpBound(boar, 1)) onOpNpc1(boar) { harvest() }
    }

    /* Start objects */

    private suspend fun ProtectedAccess.start(legs: List<HerbiboarData.Leg>) {
        if (player.hunterLvl < LEVEL) {
            mes("You need a Hunter level of $LEVEL to track the herbiboar.") // Authored (not Wiki).
            return
        }
        val caught = player.vars[HerbiboarVarBits.visible] != 0
        if (caught && player.vars[HerbiboarVarBits.ignoreWarning] == 0) {
            // Wiki (2 September 2021): a toggleable confirmation. Its text: Authored (not Wiki).
            val go =
                choice2(
                    "Yes, start a new trail.",
                    true,
                    "No, I'll harvest the herbiboar first.",
                    false,
                    title = "Your caught herbiboar will flee if you start a new trail.",
                )
            if (!go) return
        }
        reset(player)
        val length = if (random.of(100) < LONG_TRAIL_PERCENT) 4 else 3
        val leg = pick(legs)
        trails[player.uid.packed] = Trail(length, HerbiboarData.clues.getValue(leg.clue), leg.varbit)
        show(leg.varbit)
        mes("You find some footprints leading away from here.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.checkCount() {
        val count = player.vars[HerbiboarVarps.count]
        // Transcript:Rock (herbiboar). The icon obj: Authored (not Wiki).
        objbox(HerbiboarObjs.icon, "You have harvested $count Herbiboars.")
    }

    private fun ProtectedAccess.toggleWarning() {
        val ignore = player.vars[HerbiboarVarBits.ignoreWarning] == 0
        VarPlayerIntMapSetter.set(player, HerbiboarVarBits.ignoreWarning, if (ignore) 1 else 0)
        // Transcript:Rock (herbiboar).
        if (ignore) {
            mes(
                "You will no longer be warned if you try to track a second herbiboar before " +
                    "harvesting a caught one."
            )
        } else {
            mes(
                "You will now be warned if you try to track a second herbiboar before harvesting a " +
                    "caught one."
            )
        }
    }

    /* Clues */

    private fun ProtectedAccess.inspect(clue: HerbiboarData.Clue) {
        val trail = trails[player.uid.packed]
        if (trail == null || trail.at !== clue) {
            mes("You find nothing of interest.") // Authored (not Wiki).
            return
        }
        mes(clue.kind.message)
        trail.inspected++
        val tunnel = clue.tunnel
        if (trail.inspected >= trail.length && tunnel != null) {
            trails.remove(player.uid.packed)
            VarPlayerIntMapSetter.set(player, HerbiboarVarBits.ends, tunnel)
            mes("The tracks lead to a nearby tunnel.") // Authored (not Wiki).
            return
        }
        val ways =
            HerbiboarData.segments.filter {
                (clue === it.a || clue === it.b) && it.varbit != trail.arrivedBy
            }
        check(ways.isNotEmpty()) { "herbiboar.tsv: ${clue.loc} is a dead end (no tunnel, no way on)" }
        val next = pick(ways)
        trail.at = if (next.a === clue) next.b else next.a
        trail.arrivedBy = next.varbit
        show(next.varbit)
        statAdvance(stats.hunter, INSPECT_XP * xpMods.get(player, stats.hunter))
        rollFossil()
    }

    /**
     * One trail inspection roll's fossil drop (Wiki Herbiboar drops, `{{FossilDropLines|fossil=7|
     * numulite=20}}`): numulite 63/175 (5-24), unidentified small 7/350, medium 7/700, large
     * 7/875, rare 7/3500. Unsourced: one table roll for all five (they sum to 2/5) rather than
     * independent rolls, and an even spread over the 5-24 numulites.
     */
    private fun ProtectedAccess.rollFossil() {
        var roll = random.of(FOSSIL_TABLE)
        for ((obj, weight) in FOSSILS) {
            if (roll < weight) {
                val count = if (obj == NUMULITE) random.of(NUMULITE_MIN, NUMULITE_MAX) else 1
                invAddOrDrop(objRepo, HerbiboarObjs.fossils.getValue(obj), count)
                return
            }
            roll -= weight
        }
    }

    /* The tunnel */

    private fun ProtectedAccess.attack(loc: BoundLocInfo) {
        val index = HerbiboarData.tunnelAt(loc.coords)
        if (index == null || player.vars[HerbiboarVarBits.ends] != index) {
            mes("There's nothing in this tunnel.") // Authored (not Wiki).
            return
        }
        reset(player)
        VarPlayerIntMapSetter.set(player, HerbiboarVarBits.visible, index)
        val xp = tunnelXp(player.statBase(stats.hunter))
        statAdvance(stats.hunter, xp * xpMods.get(player, stats.hunter))
        mes("You kick the tunnel and a stunned herbiboar appears.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.search(loc: BoundLocInfo) {
        val index = HerbiboarData.tunnelAt(loc.coords)
        if (index != null && player.vars[HerbiboarVarBits.ends] == index) {
            mes("Something is hiding in this tunnel.") // Authored (not Wiki).
        } else {
            mes("You search the tunnel but find nothing.") // Authored (not Wiki).
        }
    }

    /* The herbiboar */

    private fun ProtectedAccess.harvest() {
        if (player.vars[HerbiboarVarBits.visible] == 0) return
        if (player.herbloreLvl < HERBLORE_LEVEL) {
            // Authored (not Wiki).
            mes("You need a Herblore level of $HERBLORE_LEVEL to harvest the herbiboar.")
            return
        }
        val secateurs =
            HerbiboarObjs.secateurs in inv || player.righthand?.id == HerbiboarObjs.secateurs.id
        val count = 1 + random.of(3) + if (secateurs) 1 else 0
        val herb = rollHerb(player.statBase(stats.herblore))
        // Herbi: 1/6500 per harvest (Wiki drop table; Module:Herbiboar baseChance). The pets module
        // awards it (follower or backpack, owned flag, collection log, its messages).
        val pet = random.of(PET_CHANCE) == 0
        VarPlayerIntMapSetter.set(player, HerbiboarVarBits.visible, 0)
        VarPlayerIntMapSetter.set(player, HerbiboarVarps.count, player.vars[HerbiboarVarps.count] + 1)
        invAddOrDrop(objRepo, herb, count)
        if (count > 1) {
            statAdvance(stats.herblore, HERB_XP * (count - 1) * xpMods.get(player, stats.herblore))
        }
        mes("You harvest some herbs from the herbiboar and it flees.") // Authored (not Wiki).
        if (pet) queue(HerbiboarPetQueues.award, 1, PET_KEY)
    }

    /** Module:Herbiboar's cascade: the first herb whose roll passes, else guam. */
    private fun rollHerb(level: Int): ObjType {
        for (herb in HERBS) {
            val rate = successRate(herb.low, herb.high, level)
            if (rate > random.randomDouble()) return HerbiboarObjs.herbs.getValue(herb.obj)
        }
        return HerbiboarObjs.herbs.getValue(GUAM)
    }

    /** A random pick; no roll when there is only one choice. */
    private fun <T> pick(options: List<T>): T =
        if (options.size == 1) options[0] else options[random.of(options.size)]

    private fun ProtectedAccess.show(varbit: String) {
        VarPlayerIntMapSetter.set(player, HerbiboarTrailVarBits.byName.getValue(varbit), VISIBLE)
    }

    /** Clears the trail: its footprints, its tunnel and an unharvested herbiboar. */
    private fun reset(player: Player) {
        trails.remove(player.uid.packed)
        val varbits =
            HerbiboarTrailVarBits.byName.values + HerbiboarVarBits.ends + HerbiboarVarBits.visible
        for (varbit in varbits) {
            if (player.vars[varbit] != 0) VarPlayerIntMapSetter.set(player, varbit, 0)
        }
    }

    private class Herb(val obj: String, val low: Int, val high: Int)

    internal companion object {
        const val LEVEL = 80
        const val HERBLORE_LEVEL = 31
        const val INSPECT_XP = 50.0
        const val HERB_XP = 25.0
        const val MAX_LEVEL = 99
        /** Unsourced: a 56% chance of four clues, else three (the Wiki's 2.56 average rolls). */
        const val LONG_TRAIL_PERCENT = 56
        /** Trail multiloc value 3: "hunting_trail_visible_fossil". */
        const val VISIBLE = 3
        const val GUAM = "unidentified_guam"
        /** Wiki: Herbi 1/6500 per harvest. Its key in the pets module's pets.tsv. */
        const val PET_CHANCE = 6500
        const val PET_KEY = "herbi"
        const val NUMULITE = "fossil_numulite"
        const val NUMULITE_MIN = 5
        const val NUMULITE_MAX = 24
        /** FossilDropLines (fossil=7) over a common denominator of 3,500. */
        const val FOSSIL_TABLE = 3500
        val FOSSILS: List<Pair<String, Int>> =
            listOf(
                NUMULITE to 1260, // 63/175
                "fossil_small_unid" to 70, // 7/350
                "fossil_medium_unid" to 35, // 7/700
                "fossil_large_unid" to 28, // 7/875
                "fossil_rare_unid" to 7, // 7/3500
            )

        /**
         * Module:Herbiboar's `interp`: `(1 + modf(low*(99-L)/98 + high*(L-1)/98 + 0.5)) / 256`,
         * clamped to 0..1. `modf` truncates toward zero (not floor), which gives the Wiki's level
         * table (ranarr from 31, lantadyme from 41); the shared SkillingSuccessRate floors.
         */
        fun successRate(low: Int, high: Int, level: Int): Double {
            val x = low * (MAX_LEVEL - level) / 98.0 + high * (level - 1) / 98.0 + 0.5
            val value = 1 + x.toInt()
            return (value / 256.0).coerceIn(0.0, 1.0)
        }

        /** Wiki: 1,950 at 80, +30 per level to 94; 2,385 at 95, then +19 per level. */
        fun tunnelXp(level: Int): Double =
            if (level <= 94) {
                (1950 + 30 * (level - 80)).toDouble()
            } else {
                (2385 + 19 * (level - 95)).toDouble()
            }

        /** Module:Herbiboar's success chances, in its cascade order (guam is the fallback). */
        private val HERBS =
            listOf(
                Herb("unidentified_ranarr", -10, 20),
                Herb("unidentified_torstol", -70, 20),
                Herb("unidentified_snapdragon", -60, 20),
                Herb("unidentified_dwarf_weed", -50, 30),
                Herb("unidentified_lantadyme", -30, 40),
                Herb("unidentified_cadantine", -10, 50),
                Herb("unidentified_kwuarm", 10, 60),
                Herb("unidentified_avantoe", 20, 60),
                Herb("unidentified_irit", 30, 70),
                Herb("unidentified_tarromin", 70, -20),
                Herb("unidentified_harralander", 100, -30),
                Herb("unidentified_marentill", 170, -40),
            )

        val herbNames: List<String> = HERBS.map { it.obj } + GUAM
    }
}

/** `herbiboar.tsv`. */
internal object HerbiboarData {
    /** The clue's cache name; its Wiki page gives the inspect message. */
    enum class Kind(val message: String) {
        // Wiki "Muddy patch".
        MUD("You find a partial footprint in the disturbed earth. Something has passed this way."),
        // Wiki "Smelly mushroom".
        SMELLY(
            "This mushroom is oozing where it has recently been bitten. Something has passed this way."
        ),
        // Wiki "Seaweed (herbiboar)".
        SEAWEED("Something has disturbed this seaweed recently, it smells."),
        // Wiki "Mushroom (herbiboar, red)".
        MUSHROOM("The mushroom cap looks freshly eaten. Something has passed this way."),
    }

    class Clue(val loc: String, val coords: CoordGrid, val tunnel: Int?, val kind: Kind)

    class Leg(val varbit: String, val clue: String)

    class Segment(val varbit: String, val a: Clue, val b: Clue)

    class Tunnel(val index: Int, val coords: CoordGrid, val npc: String)

    val spawns = ArrayList<String>()
    val starts = LinkedHashMap<String, MutableList<Leg>>()
    val clues = LinkedHashMap<String, Clue>()
    val tunnels = ArrayList<Tunnel>()
    val segments = ArrayList<Segment>()

    init {
        val stream = Herbiboar::class.java.getResourceAsStream("herbiboar.tsv")!!
        for (line in stream.bufferedReader().readText().lineSequence()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val p = line.split('\t')
            when (p[0]) {
                "spawn" -> spawns += p[1]
                "start" -> starts.getOrPut(p[1]) { ArrayList() } += Leg(p[4], p[5])
                "clue" -> {
                    val coords = CoordGrid(p[2].toInt(), p[3].toInt())
                    clues[p[1]] = Clue(p[1], coords, p[4].toIntOrNull(), Kind.valueOf(p[5].uppercase()))
                }
                "tunnel" -> {
                    val coords = CoordGrid(p[2].toInt(), p[3].toInt())
                    tunnels += Tunnel(p[1].toInt(), coords, p[4])
                }
                "seg" -> segments += Segment(p[1], clues.getValue(p[2]), clues.getValue(p[3]))
                else -> error("herbiboar.tsv: unknown row ${p[0]}")
            }
        }
    }

    /** The clues a used start's trail can reach: the only clues whose Inspect is bound. */
    val reachable: List<Clue> by lazy {
        val seen = LinkedHashSet<Clue>()
        val queue = ArrayDeque(starts.values.flatten().map { clues.getValue(it.clue) })
        while (queue.isNotEmpty()) {
            val clue = queue.removeFirst()
            if (!seen.add(clue)) continue
            for (s in segments) {
                if (s.a === clue) queue += s.b
                if (s.b === clue) queue += s.a
            }
        }
        seen.toList()
    }

    fun tunnelAt(coords: CoordGrid): Int? = tunnels.firstOrNull { it.coords == coords }?.index

    val varbitNames: List<String>
        get() = (starts.values.flatten().map { it.varbit } + segments.map { it.varbit }).distinct()
}

internal object HerbiboarLocRefs : LocReferences() {
    val byName: Map<String, LocType> =
        (HerbiboarData.spawns + HerbiboarData.clues.keys).distinct().associateWith { find(it) }
}

internal object HerbiboarLocs : LocReferences() {
    val tunnel = find("hunting_trail_end_fossil")
}

internal object HerbiboarTrailVarBits : VarBitReferences() {
    val byName: Map<String, VarBitType> = HerbiboarData.varbitNames.associateWith { find(it) }
}

internal object HerbiboarVarBits : VarBitReferences() {
    /** The found herbiboar's tunnel (enum_4595 index; 0 = none), saved in hunting_trail_basevar12. */
    val ends = find("hunting_trail_ends_fossil")
    /** The herbiboar shown (enum_1762 index), in fossil_temp_transmit3 (perm on this server). */
    val visible = find("fossil_herbiboar_visible")
    /** 1 = don't warn before a new trail; fossil_storage1 bit 30 (its siblings are server-owned). */
    val ignoreWarning = find("fossil_herbiboar_already_caught_ignore_warning")
}

internal object HerbiboarNpcs : NpcReferences() {
    val visible = find("fossil_herbiboar_visible")
}

internal object HerbiboarObjs : ObjReferences() {
    val secateurs = find("fairy_enchanted_secateurs")
    val icon = find("huntguide_herbiboar")
    val herbs: Map<String, ObjType> = Herbiboar.herbNames.associateWith { find(it) }
    val fossils: Map<String, ObjType> = Herbiboar.FOSSILS.associate { it.first to find(it.first) }
}

/** The pets module's award queue (pets_award, arg = pet key in pets.tsv), as Tempoross uses it. */
internal object HerbiboarPetQueues : QueueReferences() {
    val award = find("pets_award")
}

/** Saved per character (skilling range 65947): herbiboars harvested, for Check count. */
internal object HerbiboarVarpBuilds : VarpBuilder() {
    init {
        build("herbiboar_harvest_count")
    }
}

internal object HerbiboarVarps : VarpReferences() {
    val count = find("herbiboar_harvest_count")
}
