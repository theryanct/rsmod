package org.rsmod.content.generic.food

/**
 * Hunter meats' second heal (OSRS Wiki "Hunter meat"): "Hunter meat will heal an initial amount before doing so again
 * after 7 ticks (4.2 seconds)"; "If a second hunter meat is eaten before the second heal occurs, the pending second
 * heal will be cancelled and replaced with the newest second heal. The second heal will not be cancelled when eating any
 * other type of food or potion." Wiki "Cooked dashing kebbit": "The secondary heal also restores 10 points of run
 * energy." The first heal is food.tsv's; [Eating] keeps the pending one and lands it.
 *
 * A pending heal ends at logout: a player who logs out before it lands doesn't get it later. Not built: "Eating a hunter
 * meat while the bank interface is open will delay the second heal until the bank is closed" (it lands on time), and
 * the cooked moonlight antelope's poison cure.
 */
public object HunterMeats {
    /** Wiki "Hunter meat": 7 ticks. */
    public const val DELAY: Int = 7

    public class Second(public val heal: Int, public val energyPercent: Int = 0)

    /**
     * The second heal of each (Wiki "Food/All food" notes, rsmod-backlog#1546: "12+9" is food.tsv's 12, then 9), and the
     * dashing kebbit's 10 run energy (of 100).
     */
    public val second: Map<String, Second> =
        mapOf(
            "antelopesun_cooked" to Second(9),
            "antelopemoon_cooked" to Second(12),
            "dashingkebbit_cooked" to Second(10, energyPercent = 10),
            "fennecfox_cooked" to Second(8),
            "kyatt_cooked" to Second(8),
            "graahk_cooked" to Second(6),
            "barbkebbit_cooked" to Second(5),
            "larupia_cooked" to Second(5),
            "wildkebbit_cooked" to Second(4),
        )
}
