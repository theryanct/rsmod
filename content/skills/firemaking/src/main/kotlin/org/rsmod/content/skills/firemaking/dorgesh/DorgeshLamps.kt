package org.rsmod.content.skills.firemaking.dorgesh

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.craftingLvl
import org.rsmod.api.player.stat.firemakingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.advanced.onZone
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dorgesh-Kaan lamps: Fix a broken lamp with a light orb (Crafting + Firemaking).
 *
 * Sourced:
 * - Wiki "Light orb" / "Lamp (Dorgesh-Kaan)": 52 Crafting and 52 Firemaking; 500 xp in each per
 *   lamp; every 50 lamps another 2,500 in each; there are always ten broken lamps and fixing one
 *   breaks another; broken lamps are unique to each player.
 * - Wiki "Lamp (Dorgesh-Kaan)" messages: Fix without a light orb gives "Nothing interesting
 *   happens."; an empty light orb used on one gives "You need to add a filament to that orb before
 *   you put it in."; the batch message {{Mes|...|colour=#239929}} ([BATCH_MESSAGE]). "Light orb"
 *   words it "You have replaced 50 orbs and have gained extra experience." in prose; the {{Mes}}
 *   form (the post-2024 batch of 50) is used.
 * - Cache: the light orb is obj 10973 `dorgesh_light_bulb`, the empty one
 *   `dorgesh_lightbulb_nofilament`. Lamps 22978-23041 `dorgesh_lamp_N` are multilocs on varbit
 *   `dorgesh_light_bulb_NN`: 0 = `dorgesh_lamp_stand_light_on` (Lamp, no ops), 1 =
 *   `dorgesh_lamp_stand_light_off` (Broken lamp, op1 Fix). The count is the cache varp
 *   `dorgesh_total_lights_fixed` (4211; its use here is read from its name).
 * - Cache map (squares 10834/10835): [LAMP_COORDS]; they match the Wiki page's map pins.
 *
 * The 64 lamp varbits share bits 0-19 of `loc4` (`dorgesh_light_bulb_all`): within one map square
 * and level each bit belongs to one lamp at most. So the real broken set lives in two custom varps
 * (a 64-bit mask) and is drawn into `loc4` for the player's square and level on login, on entering
 * any Dorgesh-Kaan zone and after each fix. Unsourced: that projection rule (inferred from the
 * cache layout).
 *
 * Unsourced choices:
 * - The lamp that breaks after a fix is a random working lamp other than the one just fixed.
 * - A new player has no broken lamps (every lamp shows the Lamp child, which has no Fix op), so
 *   the first ten break at random the first time the lamps are drawn for them (login in, or entry
 *   to, Dorgesh-Kaan). An empty set can only mean that: each fix breaks another lamp.
 * - Too low a Crafting or Firemaking level refuses with no message (none is sourced).
 *
 * Not built (no sourced text): the filtered chat message with the running total, the hint arrow to
 * a nearby broken lamp, and a player animation for fixing.
 */
class DorgeshLamps
@Inject
constructor(private val xpMods: XpModifiers, private val rng: GameRandom) : PluginScript() {
    override fun ScriptContext.startup() {
        for ((index, loc) in DorgeshLampLocs.lamps.withIndex()) {
            onOpLoc1(loc) { fixLamp(index) }
            onOpLocU(loc, DorgeshLampObjs.light_orb) { fixLamp(index) }
            onOpLocU(loc, DorgeshLampObjs.empty_light_orb) { emptyOrbOnLamp(index) }
        }
        for (zone in lampZones()) {
            onZone(zone) { drawLamps(player, rng) }
        }
        onPlayerLogin { drawLamps(player, rng) }
    }

    private fun ProtectedAccess.fixLamp(index: Int) {
        val broken = brokenMask(player)
        if (broken and (1L shl index) == 0L) {
            mes("Nothing interesting happens.")
            return
        }
        if (DorgeshLampObjs.light_orb !in inv) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.craftingLvl < LEVEL || player.firemakingLvl < LEVEL) {
            return // Unsourced: no level message is known, so none is shown.
        }
        if (!invDel(inv, DorgeshLampObjs.light_orb, 1).success) return
        statAdvance(stats.crafting, XP * xpMods.get(player, stats.crafting))
        statAdvance(stats.firemaking, XP * xpMods.get(player, stats.firemaking))

        var next = broken and (1L shl index).inv()
        // Unsourced: which lamp breaks next. Any working lamp but the one just fixed.
        val working = (0 until LAMP_COUNT).filter { it != index && next and (1L shl it) == 0L }
        next = next or (1L shl rng.pick(working))
        setBrokenMask(player, next)

        val total = player.vars[DorgeshLampVarps.total_fixed] + 1
        VarPlayerIntMapSetter.set(player, DorgeshLampVarps.total_fixed, total)
        if (total % BATCH == 0) {
            statAdvance(stats.crafting, BATCH_XP * xpMods.get(player, stats.crafting))
            statAdvance(stats.firemaking, BATCH_XP * xpMods.get(player, stats.firemaking))
            mes(BATCH_MESSAGE)
        }
        drawLamps(player, rng)
    }

    private fun ProtectedAccess.emptyOrbOnLamp(index: Int) {
        if (brokenMask(player) and (1L shl index) == 0L) {
            mes("Nothing interesting happens.")
            return
        }
        mes("You need to add a filament to that orb before you put it in.")
    }

    public companion object {
        public const val LEVEL: Int = 52
        public const val XP: Double = 500.0
        public const val BATCH: Int = 50
        public const val BATCH_XP: Double = 2500.0
        public const val BREAKS: Int = 10
        public const val LAMP_COUNT: Int = 64
        public const val BATCH_MESSAGE: String =
            "<col=239929>You have fixed a batch of 50 lights and have gained some extra " +
                "experience.</col>"

        /** Square x and the two square z of the lamps (cache map squares 10834 and 10835). */
        private const val SQUARE_X = 42
        private val SQUARES_Z = 82..83

        /** Lamp N (`dorgesh_lamp_N`) is placed at index N (cache map). */
        public val LAMP_COORDS: List<CoordGrid> =
            listOf(
            CoordGrid(2699, 5256, 0), // 22978 dorgesh_lamp_0
            CoordGrid(2695, 5260, 0), // 22979 dorgesh_lamp_1
            CoordGrid(2740, 5264, 2), // 22980 dorgesh_lamp_2
            CoordGrid(2698, 5269, 0), // 22981 dorgesh_lamp_3
            CoordGrid(2735, 5278, 0), // 22982 dorgesh_lamp_4
            CoordGrid(2739, 5253, 0), // 22983 dorgesh_lamp_5
            CoordGrid(2741, 5283, 2), // 22984 dorgesh_lamp_6
            CoordGrid(2749, 5261, 0), // 22985 dorgesh_lamp_7
            CoordGrid(2736, 5272, 1), // 22986 dorgesh_lamp_8
            CoordGrid(2737, 5298, 2), // 22987 dorgesh_lamp_9
            CoordGrid(2738, 5283, 0), // 22988 dorgesh_lamp_10
            CoordGrid(2749, 5292, 0), // 22989 dorgesh_lamp_11
            CoordGrid(2699, 5305, 1), // 22990 dorgesh_lamp_12
            CoordGrid(2739, 5286, 1), // 22991 dorgesh_lamp_13
            CoordGrid(2744, 5299, 0), // 22992 dorgesh_lamp_14
            CoordGrid(2690, 5302, 0), // 22993 dorgesh_lamp_15
            CoordGrid(2737, 5294, 1), // 22994 dorgesh_lamp_16
            CoordGrid(2741, 5294, 2), // 22995 dorgesh_lamp_17
            CoordGrid(2698, 5302, 0), // 22996 dorgesh_lamp_18
            CoordGrid(2707, 5274, 0), // 22997 dorgesh_lamp_19
            CoordGrid(2741, 5287, 2), // 22998 dorgesh_lamp_20
            CoordGrid(2741, 5283, 1), // 22999 dorgesh_lamp_21
            CoordGrid(2731, 5272, 1), // 23000 dorgesh_lamp_22
            CoordGrid(2736, 5278, 1), // 23001 dorgesh_lamp_23
            CoordGrid(2709, 5270, 1), // 23002 dorgesh_lamp_24
            CoordGrid(2707, 5278, 1), // 23003 dorgesh_lamp_25
            CoordGrid(2744, 5282, 2), // 23004 dorgesh_lamp_26
            CoordGrid(2695, 5294, 1), // 23005 dorgesh_lamp_27
            CoordGrid(2695, 5294, 2), // 23006 dorgesh_lamp_28
            CoordGrid(2699, 5289, 2), // 23007 dorgesh_lamp_29
            CoordGrid(2699, 5305, 2), // 23008 dorgesh_lamp_30
            CoordGrid(2695, 5301, 2), // 23009 dorgesh_lamp_31
            CoordGrid(2693, 5331, 1), // 23010 dorgesh_lamp_32
            CoordGrid(2697, 5344, 1), // 23011 dorgesh_lamp_33
            CoordGrid(2705, 5354, 1), // 23012 dorgesh_lamp_34
            CoordGrid(2716, 5364, 1), // 23013 dorgesh_lamp_35
            CoordGrid(2736, 5363, 1), // 23014 dorgesh_lamp_36
            CoordGrid(2739, 5362, 1), // 23015 dorgesh_lamp_37
            CoordGrid(2733, 5350, 1), // 23016 dorgesh_lamp_38
            CoordGrid(2742, 5335, 1), // 23017 dorgesh_lamp_39
            CoordGrid(2738, 5324, 1), // 23018 dorgesh_lamp_40
            CoordGrid(2746, 5355, 2), // 23019 dorgesh_lamp_41
            CoordGrid(2739, 5362, 2), // 23020 dorgesh_lamp_42
            CoordGrid(2736, 5363, 2), // 23021 dorgesh_lamp_43
            CoordGrid(2729, 5368, 2), // 23022 dorgesh_lamp_44
            CoordGrid(2705, 5348, 1), // 23023 dorgesh_lamp_45
            CoordGrid(2693, 5333, 1), // 23024 dorgesh_lamp_46
            CoordGrid(2691, 5328, 0), // 23025 dorgesh_lamp_47
            CoordGrid(2701, 5345, 0), // 23026 dorgesh_lamp_48
            CoordGrid(2706, 5354, 0), // 23027 dorgesh_lamp_49
            CoordGrid(2701, 5362, 0), // 23028 dorgesh_lamp_50
            CoordGrid(2706, 5369, 0), // 23029 dorgesh_lamp_51
            CoordGrid(2745, 5360, 0), // 23030 dorgesh_lamp_52
            CoordGrid(2739, 5360, 0), // 23031 dorgesh_lamp_53
            CoordGrid(2736, 5350, 0), // 23032 dorgesh_lamp_54
            CoordGrid(2747, 5348, 0), // 23033 dorgesh_lamp_55
            CoordGrid(2741, 5344, 0), // 23034 dorgesh_lamp_56
            CoordGrid(2746, 5323, 0), // 23035 dorgesh_lamp_57
            CoordGrid(2749, 5329, 0), // 23036 dorgesh_lamp_58
            CoordGrid(2742, 5327, 0), // 23037 dorgesh_lamp_59
            CoordGrid(2737, 5324, 0), // 23038 dorgesh_lamp_60
            CoordGrid(2744, 5348, 0), // 23039 dorgesh_lamp_61
            CoordGrid(2742, 5341, 1), // 23040 dorgesh_lamp_62
            CoordGrid(2701, 5366, 1), // 23041 dorgesh_lamp_63
            )

        /** Every zone of the lamps' map squares on the lamps' levels (0-2). */
        private fun lampZones(): List<ZoneKey> {
            val zones = ArrayList<ZoneKey>()
            for (level in LAMP_COORDS.map { it.level }.toSortedSet()) {
                for (mz in SQUARES_Z) {
                    for (x in 0 until 64 step 8) {
                        for (z in 0 until 64 step 8) {
                            val coords = CoordGrid((SQUARE_X shl 6) + x, (mz shl 6) + z, level)
                            zones += ZoneKey.from(coords)
                        }
                    }
                }
            }
            return zones
        }

        /** The player's broken lamps: bit N = lamp N (custom varps, lamps 0-31 and 32-63). */
        public fun brokenMask(player: Player): Long {
            val low = player.vars[DorgeshLampVarps.broken_low].toLong() and 0xFFFFFFFFL
            val high = player.vars[DorgeshLampVarps.broken_high].toLong() and 0xFFFFFFFFL
            return low or (high shl 32)
        }

        public fun setBrokenMask(player: Player, mask: Long) {
            VarPlayerIntMapSetter.set(player, DorgeshLampVarps.broken_low, mask.toInt())
            VarPlayerIntMapSetter.set(player, DorgeshLampVarps.broken_high, (mask ushr 32).toInt())
        }

        /**
         * Breaks the first [BREAKS] lamps of a new player (unsourced, see the class KDoc), then
         * draws the broken lamps of the player's map square and level into `loc4`.
         */
        public fun drawLamps(player: Player, rng: GameRandom) {
            var mask = brokenMask(player)
            if (mask == 0L) {
                val pool = (0 until LAMP_COUNT).toMutableList()
                repeat(BREAKS) {
                    val lamp = rng.pick(pool)
                    pool.remove(lamp)
                    mask = mask or (1L shl lamp)
                }
                setBrokenMask(player, mask)
            }
            val here = player.coords
            if (here.x shr 6 != SQUARE_X || here.z shr 6 !in SQUARES_Z) return
            var drawn = 0
            for ((index, coords) in LAMP_COORDS.withIndex()) {
                if (coords.level != here.level || coords.z shr 6 != here.z shr 6) continue
                if (mask and (1L shl index) == 0L) continue
                drawn = drawn or (1 shl DorgeshLampVarBits.bulbs[index].lsb)
            }
            val all = DorgeshLampVarBits.all
            if (player.vars[all] != drawn) VarPlayerIntMapSetter.set(player, all, drawn)
        }
    }
}

public object DorgeshLampObjs : ObjReferences() {
    public val light_orb: ObjType = find("dorgesh_light_bulb")
    public val empty_light_orb: ObjType = find("dorgesh_lightbulb_nofilament")
}

public object DorgeshLampLocs : LocReferences() {
    /** `dorgesh_lamp_N` at index N (locs 22978-23041). */
    public val lamps: List<LocType> =
        listOf(
            find("dorgesh_lamp_0"),
            find("dorgesh_lamp_1"),
            find("dorgesh_lamp_2"),
            find("dorgesh_lamp_3"),
            find("dorgesh_lamp_4"),
            find("dorgesh_lamp_5"),
            find("dorgesh_lamp_6"),
            find("dorgesh_lamp_7"),
            find("dorgesh_lamp_8"),
            find("dorgesh_lamp_9"),
            find("dorgesh_lamp_10"),
            find("dorgesh_lamp_11"),
            find("dorgesh_lamp_12"),
            find("dorgesh_lamp_13"),
            find("dorgesh_lamp_14"),
            find("dorgesh_lamp_15"),
            find("dorgesh_lamp_16"),
            find("dorgesh_lamp_17"),
            find("dorgesh_lamp_18"),
            find("dorgesh_lamp_19"),
            find("dorgesh_lamp_20"),
            find("dorgesh_lamp_21"),
            find("dorgesh_lamp_22"),
            find("dorgesh_lamp_23"),
            find("dorgesh_lamp_24"),
            find("dorgesh_lamp_25"),
            find("dorgesh_lamp_26"),
            find("dorgesh_lamp_27"),
            find("dorgesh_lamp_28"),
            find("dorgesh_lamp_29"),
            find("dorgesh_lamp_30"),
            find("dorgesh_lamp_31"),
            find("dorgesh_lamp_32"),
            find("dorgesh_lamp_33"),
            find("dorgesh_lamp_34"),
            find("dorgesh_lamp_35"),
            find("dorgesh_lamp_36"),
            find("dorgesh_lamp_37"),
            find("dorgesh_lamp_38"),
            find("dorgesh_lamp_39"),
            find("dorgesh_lamp_40"),
            find("dorgesh_lamp_41"),
            find("dorgesh_lamp_42"),
            find("dorgesh_lamp_43"),
            find("dorgesh_lamp_44"),
            find("dorgesh_lamp_45"),
            find("dorgesh_lamp_46"),
            find("dorgesh_lamp_47"),
            find("dorgesh_lamp_48"),
            find("dorgesh_lamp_49"),
            find("dorgesh_lamp_50"),
            find("dorgesh_lamp_51"),
            find("dorgesh_lamp_52"),
            find("dorgesh_lamp_53"),
            find("dorgesh_lamp_54"),
            find("dorgesh_lamp_55"),
            find("dorgesh_lamp_56"),
            find("dorgesh_lamp_57"),
            find("dorgesh_lamp_58"),
            find("dorgesh_lamp_59"),
            find("dorgesh_lamp_60"),
            find("dorgesh_lamp_61"),
            find("dorgesh_lamp_62"),
            find("dorgesh_lamp_63"),
        )
}

public object DorgeshLampVarBits : VarBitReferences() {
    /** Bits 0-19 of `loc4`: every lamp varbit below lies inside it. */
    public val all: VarBitType = find("dorgesh_light_bulb_all")

    /** `dorgesh_light_bulb_NN` at index N: lamp N's multivar (0 Lamp, 1 Broken lamp). */
    public val bulbs: List<VarBitType> =
        listOf(
            find("dorgesh_light_bulb_00"),
            find("dorgesh_light_bulb_01"),
            find("dorgesh_light_bulb_02"),
            find("dorgesh_light_bulb_03"),
            find("dorgesh_light_bulb_04"),
            find("dorgesh_light_bulb_05"),
            find("dorgesh_light_bulb_06"),
            find("dorgesh_light_bulb_07"),
            find("dorgesh_light_bulb_08"),
            find("dorgesh_light_bulb_09"),
            find("dorgesh_light_bulb_10"),
            find("dorgesh_light_bulb_11"),
            find("dorgesh_light_bulb_12"),
            find("dorgesh_light_bulb_13"),
            find("dorgesh_light_bulb_14"),
            find("dorgesh_light_bulb_15"),
            find("dorgesh_light_bulb_16"),
            find("dorgesh_light_bulb_17"),
            find("dorgesh_light_bulb_18"),
            find("dorgesh_light_bulb_19"),
            find("dorgesh_light_bulb_20"),
            find("dorgesh_light_bulb_21"),
            find("dorgesh_light_bulb_22"),
            find("dorgesh_light_bulb_23"),
            find("dorgesh_light_bulb_24"),
            find("dorgesh_light_bulb_25"),
            find("dorgesh_light_bulb_26"),
            find("dorgesh_light_bulb_27"),
            find("dorgesh_light_bulb_28"),
            find("dorgesh_light_bulb_29"),
            find("dorgesh_light_bulb_30"),
            find("dorgesh_light_bulb_31"),
            find("dorgesh_light_bulb_32"),
            find("dorgesh_light_bulb_33"),
            find("dorgesh_light_bulb_34"),
            find("dorgesh_light_bulb_35"),
            find("dorgesh_light_bulb_36"),
            find("dorgesh_light_bulb_37"),
            find("dorgesh_light_bulb_38"),
            find("dorgesh_light_bulb_39"),
            find("dorgesh_light_bulb_40"),
            find("dorgesh_light_bulb_41"),
            find("dorgesh_light_bulb_42"),
            find("dorgesh_light_bulb_43"),
            find("dorgesh_light_bulb_44"),
            find("dorgesh_light_bulb_45"),
            find("dorgesh_light_bulb_46"),
            find("dorgesh_light_bulb_47"),
            find("dorgesh_light_bulb_48"),
            find("dorgesh_light_bulb_49"),
            find("dorgesh_light_bulb_50"),
            find("dorgesh_light_bulb_51"),
            find("dorgesh_light_bulb_52"),
            find("dorgesh_light_bulb_53"),
            find("dorgesh_light_bulb_54"),
            find("dorgesh_light_bulb_55"),
            find("dorgesh_light_bulb_56"),
            find("dorgesh_light_bulb_57"),
            find("dorgesh_light_bulb_58"),
            find("dorgesh_light_bulb_59"),
            find("dorgesh_light_bulb_60"),
            find("dorgesh_light_bulb_61"),
            find("dorgesh_light_bulb_62"),
            find("dorgesh_light_bulb_63"),
        )
}

public object DorgeshLampVarps : VarpReferences() {
    public val total_fixed: VarpType = find("dorgesh_total_lights_fixed")
    public val broken_low: VarpType = find("dorgesh_lamps_broken_low")
    public val broken_high: VarpType = find("dorgesh_lamps_broken_high")
}

internal object DorgeshLampVarpBuilds : VarpBuilder() {
    init {
        build("dorgesh_lamps_broken_low") { temporary = false }
        build("dorgesh_lamps_broken_high") { temporary = false }
    }
}
