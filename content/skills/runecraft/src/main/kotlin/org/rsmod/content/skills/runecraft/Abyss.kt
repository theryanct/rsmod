package org.rsmod.content.skills.runecraft

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.firemakingLvl
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.thievingLvl
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeAnim
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Abyss (OSRS Wiki "Abyss"), reached through the Mage of Zamorak's teleport once Enter the
 * Abyss is complete (cache varp `abyssal_miniquest` = 4; see [enterAbyss]).
 *
 * Outer ring: twelve obstacle spots (`rcu_outer_multi1..12`) whose look comes from the cache
 * varbit `rcu_abyssal_generator` (0-11, one of the twelve layouts, rolled on every entry). Layout k
 * puts the impassable blockage on spot k+1 (where the player lands) and the passage opposite it.
 * Each attempt at a rock (Mining, pickaxe), tendrils (Woodcutting, axe), boil (Firemaking,
 * tinderbox), eyes (Thieving) or gap (Agility) passes with a (level + 1)% chance and gives 25 xp in
 * that skill; the passage always lets you through. Passing puts you on the inner side.
 *
 * Inner ring: the rifts lead to the runic altars (the [RunecraftData] arrival tiles) without a
 * talisman. With the QuestGates toggle on: cosmic needs Lost City, law Troll Stronghold and death
 * Mourning's End Part II.
 *
 * Simplified (not built yet): the abyssal walkers/guardians/leeches of the outer ring, the skull on
 * entry, the true Blood Altar (Sins of the Father), the blood/soul rifts' dark-essence unlock (the
 * Kourend rifts always work), the Abyssal Nexus hole and the obstacles' pass animations.
 */
class Abyss
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val collision: CollisionFlagMap,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        bind(AbyssLocs.rock, "Mine") { mineRock(it) }
        bind(AbyssLocs.tendrils, "Chop") { chopTendrils(it) }
        bind(AbyssLocs.boil, "Burn-down") { burnBoil(it) }
        bind(AbyssLocs.eyes, "Distract") { distractEyes(it) }
        bind(AbyssLocs.gap, "Squeeze-through") { squeezeGap(it) }
        bind(AbyssLocs.passage, "Go-through") { passInner(it) }
        for ((key, rift) in AbyssLocs.rifts) bind(rift, "Exit-through") { exitRift(key) }
        for (rift in AbyssLocs.blood_rifts) {
            bind(rift, "Exit-through") { trueBloodRift() }
            bind(rift, "Exit-through (Kourend)") { telejumpNear(KOUREND_BLOOD_ALTAR) }
        }
        bind(AbyssLocs.soul_rift, "Exit-through") { telejumpNear(KOUREND_SOUL_ALTAR) }
    }

    /** Binds [loc]'s op labelled [label], unless a higher-tier script (a quest) claims it. */
    private fun ScriptContext.bind(
        loc: LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        val event =
            when (op) {
                1 -> LocEvents.Op1::class.java
                2 -> LocEvents.Op2::class.java
                3 -> LocEvents.Op3::class.java
                4 -> LocEvents.Op4::class.java
                5 -> LocEvents.Op5::class.java
                else -> error("Abyss: ${loc.internalName} has no '$label' op")
            }
        if (eventBus.isClaimed(event, loc.id)) return
        when (op) {
            1 -> onOpLoc1(loc) { action(it.loc) }
            2 -> onOpLoc2(loc) { action(it.loc) }
            3 -> onOpLoc3(loc) { action(it.loc) }
            4 -> onOpLoc4(loc) { action(it.loc) }
            5 -> onOpLoc5(loc) { action(it.loc) }
        }
    }

    /* Outer ring obstacles (messages authored: the Wiki has none). */

    private suspend fun ProtectedAccess.mineRock(loc: BoundLocInfo) {
        val pickaxe = Mining.findPickaxe(player, objTypes)
        if (pickaxe == null) {
            mes("You need a pickaxe to mine your way through this rock.") // Authored (not Wiki).
            return
        }
        anim(objTypes[pickaxe].pickaxeAnim)
        attempt(
            loc,
            stats.mining,
            player.miningLvl,
            "You attempt to mine your way through...", // Authored (not Wiki).
            "...and manage to break through the rock.", // Authored (not Wiki).
            "...but fail to break through the rock.", // Authored (not Wiki).
        )
    }

    private suspend fun ProtectedAccess.chopTendrils(loc: BoundLocInfo) {
        if (Woodcutting.findAxe(player, objTypes) == null) {
            mes("You need an axe to chop your way through these tendrils.") // Authored (not Wiki).
            return
        }
        attempt(
            loc,
            stats.woodcutting,
            player.woodcuttingLvl,
            "You attempt to chop your way through...", // Authored (not Wiki).
            "...and manage to cut your way through the tendrils.", // Authored (not Wiki).
            "...but fail to cut through the tendrils.", // Authored (not Wiki).
        )
    }

    private suspend fun ProtectedAccess.burnBoil(loc: BoundLocInfo) {
        if (invTotal(inv, AbyssObjs.tinderbox) == 0) {
            mes("You need a tinderbox to burn this boil away.") // Authored (not Wiki).
            return
        }
        attempt(
            loc,
            stats.firemaking,
            player.firemakingLvl,
            "You attempt to burn your way through...", // Authored (not Wiki).
            "...and manage to burn the boil away.", // Authored (not Wiki).
            "...but fail to set the boil alight.", // Authored (not Wiki).
        )
    }

    private suspend fun ProtectedAccess.distractEyes(loc: BoundLocInfo) {
        attempt(
            loc,
            stats.thieving,
            player.thievingLvl,
            "You use your thieving skills to misdirect the eyes...", // Authored (not Wiki).
            "...and sneak past while they're not looking.", // Authored (not Wiki).
            "...but fail to distract them enough to get past.", // Authored (not Wiki).
        )
    }

    private suspend fun ProtectedAccess.squeezeGap(loc: BoundLocInfo) {
        attempt(
            loc,
            stats.agility,
            player.agilityLvl,
            "You attempt to squeeze through the narrow gap...", // Authored (not Wiki).
            "...and manage to crawl through.", // Authored (not Wiki).
            "...but you are not agile enough to get through the gap.", // Authored (not Wiki).
        )
    }

    /** Wiki: a (level + 1)% chance per attempt, 25 xp in the skill when it passes. */
    private suspend fun ProtectedAccess.attempt(
        loc: BoundLocInfo,
        stat: StatType,
        level: Int,
        start: String,
        success: String,
        failure: String,
    ) {
        mes(start)
        delay(3)
        if (random.of(100) > level) {
            mes(failure)
            return
        }
        mes(success)
        statAdvance(stat, PASS_XP * xpMods.get(player, stat))
        passInner(loc)
    }

    private fun ProtectedAccess.passInner(loc: BoundLocInfo) {
        val spot = AbyssData.spotAt(loc.coords) ?: return
        telejumpNear(innerLanding(spot.inner))
    }

    /**
     * The first walkable tile from [inner] towards the Abyss centre: the ring's inner edge can be
     * a few tiles deep, and a plain nearest-tile search could land back on the outer side.
     */
    private fun innerLanding(inner: CoordGrid): CoordGrid {
        val dx = AbyssData.CENTRE.x - inner.x
        val dz = AbyssData.CENTRE.z - inner.z
        val steps = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz))
        for (step in 0..minOf(steps, INNER_SEARCH)) {
            val tile = inner.translate(dx * step / steps, dz * step / steps)
            if (collision.isZoneValid(tile) && collision[tile.x, tile.z, tile.level] and BLOCKED == 0) {
                return tile
            }
        }
        return inner
    }

    /* Inner ring rifts */

    private fun ProtectedAccess.exitRift(key: String) {
        if (!passesRiftGate(key)) return
        val altar = RunecraftData.altars.first { it.key == key }
        telejumpNear(altar.inside, radius = ARRIVAL_RADIUS)
        // Wilderness Easy: "Enter the Chaos Runecrafting temple." (the Abyss counts, Quest Helper).
        if (key == "chaos") diaries.complete(player, DiaryTask.WildernessChaosTemple)
    }

    private fun ProtectedAccess.passesRiftGate(key: String): Boolean {
        if (!player.isFeatureOn(Feature.QuestGates)) return true
        val (varp, end, quest) =
            when (key) {
                "cosmic" -> Triple(AbyssVarps.zanaris, LOST_CITY_END, "Lost City")
                "law" -> Triple(AbyssVarps.troll_stronghold, TROLL_STRONGHOLD_END, "Troll Stronghold")
                "death" -> Triple(AbyssVarps.mournings_end_2, MOURNINGS_END_II_END, "Mourning's End Part II")
                else -> return true
            }
        if (player.vars[varp] >= end) return true
        mes("You need to complete $quest to use this rift.") // Authored (not Wiki).
        return false
    }

    private fun ProtectedAccess.trueBloodRift() {
        // The true Blood Altar (Sins of the Father) isn't built yet.
        mes("The rift's pull is too weak to carry you through.") // Authored (not Wiki).
    }

    private companion object {
        const val PASS_XP = 25.0
        const val INNER_SEARCH = 8
        const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
        const val ARRIVAL_RADIUS = 6
        const val LOST_CITY_END = 6
        const val TROLL_STRONGHOLD_END = 50
        const val MOURNINGS_END_II_END = 60
        /** Wiki map pin of Kourend's Blood Altar. */
        val KOUREND_BLOOD_ALTAR = CoordGrid(1717, 3829, 0)
        /** Wiki map pin of Kourend's Soul Altar. */
        val KOUREND_SOUL_ALTAR = CoordGrid(1815, 3854, 0)
    }
}

/**
 * The Mage of Zamorak's teleport into the Abyss (OSRS Wiki "Abyss"): a fresh obstacle layout, all
 * prayer points drained, and the player put in front of the layout's blockage on the outer ring.
 */
public fun ProtectedAccess.enterAbyss() {
    val layout = random.of(AbyssData.LAYOUTS)
    VarPlayerIntMapSetter.set(player, AbyssVarBits.generator, layout)
    val prayer = player.prayerLvl
    if (prayer > 0) statSub(stats.prayer, prayer, 0)
    telejumpNear(AbyssData.spots[layout].outer)
}

/** Whether the player may use the Abyss (Enter the Abyss complete). */
public fun Player.hasAbyssAccess(): Boolean = vars[AbyssVarps.miniquest] >= AbyssData.MINIQUEST_END

internal object AbyssData {
    /** An outer-ring obstacle spot: the multiloc's origin, the tile outside it and the one inside. */
    class Spot(val origin: CoordGrid, val outer: CoordGrid, val inner: CoordGrid)

    const val LAYOUTS = 12
    val CENTRE = CoordGrid(3039, 4832, 0)
    const val MINIQUEST_END = 4

    /**
     * `rcu_outer_multi1..12` in map order (cache map, rev 243), clockwise from the south. `outer`
     * / `inner` are the tiles on either side of each 3x2 obstacle (`inner` one step past the ring's
     * `rcu_outer_entrance` wall).
     */
    val spots: List<Spot> =
        listOf(
            Spot(CoordGrid(3041, 4811, 0), CoordGrid(3042, 4810, 0), CoordGrid(3042, 4814, 0)),
            Spot(CoordGrid(3026, 4813, 0), CoordGrid(3027, 4812, 0), CoordGrid(3027, 4816, 0)),
            Spot(CoordGrid(3018, 4821, 0), CoordGrid(3017, 4822, 0), CoordGrid(3021, 4822, 0)),
            Spot(CoordGrid(3018, 4833, 0), CoordGrid(3017, 4834, 0), CoordGrid(3021, 4834, 0)),
            Spot(CoordGrid(3021, 4842, 0), CoordGrid(3020, 4843, 0), CoordGrid(3024, 4843, 0)),
            Spot(CoordGrid(3028, 4849, 0), CoordGrid(3029, 4851, 0), CoordGrid(3029, 4847, 0)),
            Spot(CoordGrid(3038, 4853, 0), CoordGrid(3039, 4855, 0), CoordGrid(3039, 4851, 0)),
            Spot(CoordGrid(3049, 4849, 0), CoordGrid(3050, 4851, 0), CoordGrid(3050, 4847, 0)),
            Spot(CoordGrid(3058, 4839, 0), CoordGrid(3060, 4840, 0), CoordGrid(3056, 4840, 0)),
            Spot(CoordGrid(3060, 4830, 0), CoordGrid(3062, 4831, 0), CoordGrid(3058, 4831, 0)),
            Spot(CoordGrid(3057, 4821, 0), CoordGrid(3059, 4822, 0), CoordGrid(3055, 4822, 0)),
            Spot(CoordGrid(3049, 4813, 0), CoordGrid(3050, 4812, 0), CoordGrid(3050, 4816, 0)),
        )

    fun spotAt(coords: CoordGrid): Spot? = spots.firstOrNull { it.origin == coords }
}

internal object AbyssLocs : LocReferences() {
    val rock = find("rcu_abyssal_barrier_teeth1")
    val tendrils = find("rcu_abyssal_barrier_tendrils1")
    val boil = find("rcu_abyssal_barrier_boil1")
    val eyes = find("rcu_abyssal_barrier_eyes1")
    val gap = find("rcu_abyssal_barrier_agility")
    val passage = find("rcu_blankmodel")

    /** Rift -> the [RunecraftData] altar key it leads to. */
    val rifts: List<Pair<String, LocType>> =
        listOf("air", "mind", "water", "earth", "fire", "body", "cosmic", "chaos", "nature", "law", "death")
            .map { it to find("abyss_exit_to_$it") }

    val soul_rift = find("abyss_exit_to_soul")

    val blood_rifts =
        listOf(find("abyss_exit_to_blood_child_true"), find("abyss_exit_to_blood_child_kourend"))
}

internal object AbyssObjs : ObjReferences() {
    val tinderbox = find("tinderbox")
}

internal object AbyssVarBits : VarBitReferences() {
    val generator = find("rcu_abyssal_generator")
}

internal object AbyssVarps : VarpReferences() {
    val miniquest = find("abyssal_miniquest")
    val zanaris = find("zanaris")
    val troll_stronghold = find("troll_quest")
    /** Mourning's End Part II (end state 60); the varp is matched by name, not verified in-game. */
    val mournings_end_2 = find("mourning_quest_part2")
}
