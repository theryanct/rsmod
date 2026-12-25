package org.rsmod.api.player.bonus

import org.rsmod.api.config.refs.varobjs
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjType
import org.rsmod.utils.bits.getBits
import org.rsmod.utils.bits.withBits

/**
 * What a toxic or blazing blowpipe holds (OSRS Wiki "Toxic blowpipe"), in its obj vars, in the cache's own varobj bits:
 * `snakeboss_blowpipe_darttype` (bits 0-3, the kind of dart: an index into [DARTS] from 1, 0 none),
 * `snakeboss_blowpipe_dartcount` (bits 4-17) and `snakeboss_blowpipe_flakes` (bits 18-31, Zulrah's scales). "It can hold
 * up to 16,383 scales and 16,383 darts" ([MAX]: 14 bits each). Here, in the api, so [WornBonuses] can add the loaded
 * dart's ranged strength ("These bonuses stack with the Ranged Strength of its ammunition").
 */
public object Blowpipes {
    public const val MAX: Int = 16383

    /** The unpoisoned darts it takes ("It uses unpoisoned darts"), in the order of their saved index (from 1). */
    public val DARTS: List<ObjType>
        get() =
            listOf(
                BlowpipeObjs.bronze_dart,
                BlowpipeObjs.iron_dart,
                BlowpipeObjs.steel_dart,
                BlowpipeObjs.black_dart,
                BlowpipeObjs.mithril_dart,
                BlowpipeObjs.adamant_dart,
                BlowpipeObjs.rune_dart,
                BlowpipeObjs.amethyst_dart,
                BlowpipeObjs.dragon_dart,
            )

    /** The two blowpipes that hold scales and darts: toxic and blazing (its ornament kit's form). */
    public val LOADED: List<ObjType>
        get() = listOf(BlowpipeObjs.toxic_loaded, BlowpipeObjs.blazing_loaded)

    public fun isLoaded(obj: InvObj?): Boolean = obj != null && LOADED.any { it.id == obj.id }

    public fun scales(obj: InvObj?): Int = obj?.vars?.getBits(varobjs.snakeboss_blowpipe_flakes.bits) ?: 0

    public fun darts(obj: InvObj?): Int = obj?.vars?.getBits(varobjs.snakeboss_blowpipe_dartcount.bits) ?: 0

    /** The kind of dart [obj] holds, or null with none. */
    public fun dartType(obj: InvObj?): ObjType? {
        if (darts(obj) <= 0) return null
        val index = obj?.vars?.getBits(varobjs.snakeboss_blowpipe_darrtype.bits) ?: 0
        return DARTS.getOrNull(index - 1)
    }

    /** [vars] holding [scales] scales and [count] of [dart] (none when [count] is 0). */
    public fun vars(vars: Int, scales: Int, dart: ObjType?, count: Int): Int {
        require(scales in 0..MAX && count in 0..MAX) { "scales $scales, darts $count: 0 to $MAX each" }
        val index = if (dart == null || count == 0) 0 else DARTS.indexOfFirst { it.id == dart.id } + 1
        require(dart == null || count == 0 || index > 0) { "not a blowpipe dart: $dart" }
        return vars
            .withBits(varobjs.snakeboss_blowpipe_flakes.bits, scales)
            .withBits(varobjs.snakeboss_blowpipe_dartcount.bits, if (index == 0) 0 else count)
            .withBits(varobjs.snakeboss_blowpipe_darrtype.bits, index)
    }
}

internal object BlowpipeObjs : ObjReferences() {
    val toxic_loaded = find("toxic_blowpipe_loaded")
    val blazing_loaded = find("toxic_blowpipe_loaded_ornament")
    val bronze_dart = find("bronze_dart")
    val iron_dart = find("iron_dart")
    val steel_dart = find("steel_dart")
    val black_dart = find("black_dart")
    val mithril_dart = find("mithril_dart")
    val adamant_dart = find("adamant_dart")
    val rune_dart = find("rune_dart")
    val amethyst_dart = find("amethyst_dart")
    val dragon_dart = find("dragon_dart")
}
