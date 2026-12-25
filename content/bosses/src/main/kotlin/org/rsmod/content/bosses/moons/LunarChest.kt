package org.rsmod.content.bosses.moons

import jakarta.inject.Inject
import org.rsmod.api.player.features.bossDropMultiplier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Lunar Chest (Claim) in the Moons of Peril's camp. Wiki "Lunar Chest":
 * - It pays for the Moons subdued since the last claim, and only for them; each Moon's mark clears first, so nothing
 *   pays twice.
 * - "Each Moon defeated grants a 1/56 chance at receiving a unique from the respective Moon's set". The piece: one the
 *   player hasn't had yet, if any ("duplicate protection": the collection log's counts say which), else any of the set.
 * - Without a unique: the standard table, rolled once for one Moon, three times for two, six for all three.
 * - Its rule that all three Moons must be subdued once before it pays waits for the last Moon (the other two aren't
 *   here yet).
 * The boss drop multiplier (default 1x) claims that many times, as the Gauntlet's chest does.
 */
public class LunarChestScript
@Inject
constructor(
    private val random: GameRandom,
    private val objRepo: ObjRepository,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
) : PluginScript() {
    override fun ScriptContext.startup() {
        bindClaim(MoonLocs.chest)
        bindClaim(MoonLocs.chest_open)
    }

    private fun ScriptContext.bindClaim(loc: LocType) {
        when (locTypes[loc].op.indexOfFirst { it.equals(CLAIM, ignoreCase = true) } + 1) {
            1 -> onOpLoc1(loc) { claim() }
            2 -> onOpLoc2(loc) { claim() }
            3 -> onOpLoc3(loc) { claim() }
            else -> error("${loc.internalName} has no $CLAIM")
        }
    }

    private fun ProtectedAccess.claim() {
        val moons = Moon.entries.filter { player.vars[it.subdued(MoonVarBits)] != 0 }
        if (moons.isEmpty()) {
            mes(EMPTY_MESSAGE)
            return
        }
        // The marks go first: nothing below can pay twice.
        for (moon in moons) VarPlayerIntMapSetter.set(player, moon.subdued(MoonVarBits), 0)
        val times = player.bossDropMultiplier.coerceAtLeast(1)
        for ((obj, count) in (1..times).flatMap { roll(player, moons) }) invAddOrDropLogged(objRepo, obj, count)
    }

    /** What one claim pays [player] for [moons]. */
    public fun roll(player: Player, moons: List<Moon>): List<Pair<ObjType, Int>> {
        val uniques = moons.mapNotNull { moon -> if (random.of(UNIQUE_ODDS) == 0) piece(player, moon) else null }
        if (uniques.isNotEmpty()) return uniques.map { it to 1 }
        val out = ArrayList<Pair<ObjType, Int>>()
        repeat(STANDARD_ROLLS.getValue(moons.size)) {
            val row = pickRow()
            val type = if (row.noted) objTypes.cert(objTypes[row.obj]) else row.obj
            out += type to random.of(row.min..row.max)
        }
        return out
    }

    /** One piece of [moon]'s set: one [player] hasn't had, else any. */
    private fun piece(player: Player, moon: Moon): ObjType {
        val set = LunarLoot.sets.getValue(moon)
        val missing = set.filter { (player.collectionLog.obtained[it.id] ?: 0) == 0 }
        val from = missing.ifEmpty { set }
        return from[random.of(from.size)]
    }

    private fun pickRow(): LunarLoot.Row {
        var roll = random.of(LunarLoot.TOTAL_WEIGHT)
        for (row in LunarLoot.standard) {
            if (roll < row.weight) return row
            roll -= row.weight
        }
        return LunarLoot.standard.last()
    }

    public companion object {
        public const val CLAIM: String = "Claim"
        public const val UNIQUE_ODDS: Int = 56
        /** Standard rolls by the number of Moons claimed. */
        public val STANDARD_ROLLS: Map<Int, Int> = mapOf(1 to 1, 2 to 3, 3 to 6)
        /** Authored (the Wiki gives no line). */
        public const val EMPTY_MESSAGE: String = "The chest is empty. Subdue a Moon first."
    }
}

/** The Lunar Chest's loot (Wiki "Lunar Chest"). */
internal object LunarLoot {
    class Row(val obj: ObjType, val min: Int, val max: Int, val weight: Int, val noted: Boolean = false)

    val sets: Map<Moon, List<ObjType>> by lazy {
        mapOf(
            Moon.Blood to listOf(LunarObjs.dual_macuahuitl, LunarObjs.blood_helm, LunarObjs.blood_chest, LunarObjs.blood_legs),
            Moon.Blue to listOf(LunarObjs.frost_spear, LunarObjs.blue_helm, LunarObjs.blue_chest, LunarObjs.blue_legs),
            Moon.Eclipse to listOf(LunarObjs.atlatl, LunarObjs.eclipse_helm, LunarObjs.eclipse_chest, LunarObjs.eclipse_legs),
        )
    }

    /** The standard table: weights out of 30. */
    val standard: List<Row> by lazy {
        listOf(
            Row(LunarObjs.atlatl_dart, 72, 120, 5),
            Row(LunarObjs.blessed_bone_shard, 160, 179, 2),
            Row(LunarObjs.babywyrm_bones, 42, 54, 1, noted = true),
            Row(LunarObjs.sun_kissed_bones, 6, 12, 3, noted = true),
            Row(LunarObjs.swamp_tar, 79, 119, 4),
            Row(LunarObjs.water_orb, 30, 45, 2, noted = true),
            Row(LunarObjs.supercompost, 6, 12, 3, noted = true),
            Row(LunarObjs.soft_clay, 15, 25, 3, noted = true),
            Row(LunarObjs.harralander, 12, 18, 3, noted = true),
            Row(LunarObjs.irit, 12, 18, 1, noted = true),
            Row(LunarObjs.maple_seed, 1, 2, 2),
            Row(LunarObjs.yew_seed, 1, 1, 1),
        )
    }

    const val TOTAL_WEIGHT = 30
}

internal object LunarObjs : ObjReferences() {
    val frost_spear = find("frostmoon_spear")
    val blue_helm = find("frost_moon_helm")
    val blue_chest = find("frost_moon_chestplate")
    val blue_legs = find("frost_moon_tassets")
    val atlatl = find("eclipse_atlatl")
    val eclipse_helm = find("eclipse_moon_helm")
    val eclipse_chest = find("eclipse_moon_chestplate")
    val eclipse_legs = find("eclipse_moon_tassets")
    val dual_macuahuitl = find("dual_macuahuitl")
    val blood_helm = find("blood_moon_helm")
    val blood_chest = find("blood_moon_chestplate")
    val blood_legs = find("blood_moon_tassets")

    val atlatl_dart = find("atlatl_dart")
    val blessed_bone_shard = find("blessed_bone_shard")
    val babywyrm_bones = find("babywyrm_bones")
    val sun_kissed_bones = find("sun_kissed_bone")
    val swamp_tar = find("swamp_tar")
    val water_orb = find("water_orb")
    val supercompost = find("bucket_supercompost")
    val soft_clay = find("softclay")
    val harralander = find("unidentified_harralander")
    val irit = find("unidentified_irit")
    val maple_seed = find("maple_seed")
    val yew_seed = find("yew_seed")
}
