package org.rsmod.content.minigames.mta

/** The four rooms, in the order the HUD and the shop's cost lines use. */
internal enum class MtaRoom(val label: String, val cap: Int) {
    Telekinetic("Telekinetic", 8000),
    Alchemist("Alchemist", 16000),
    Enchantment("Enchantment", 32000),
    Graveyard("Graveyard", 8000),
}

/**
 * One Rewards Guardian reward: its obj sym name and its price in each room's points. [upgradeFrom]
 * is the wand that is handed in with the points.
 */
internal class MtaReward(
    val obj: String,
    tele: Int,
    alch: Int,
    ench: Int,
    grave: Int,
    val upgradeFrom: String? = null,
) {
    /** Costs in [MtaRoom] order. */
    val costs: IntArray = intArrayOf(tele, alch, ench, grave)

    fun cost(room: MtaRoom): Int = costs[room.ordinal]
}

/**
 * The shop stock, in the cache's slot order (enum 2753, the shop's reward list). Prices are the
 * cache's own cost enums (2755 Telekinetic, 2756 Graveyard, 2757 Enchantment, 2758 Alchemist; the
 * same as the OSRS Wiki's Rewards Guardian table); upgrades from enum 2759.
 */
internal object MtaRewards {
    const val NO_SELECTION = 63

    val stock: List<MtaReward> =
        listOf(
            MtaReward("magictraining_wand_beg", 30, 30, 300, 30),
            MtaReward("magictraining_wand_appr", 60, 60, 600, 60, upgradeFrom = "magictraining_wand_beg"),
            MtaReward("magictraining_wand_teach", 150, 200, 1500, 150, upgradeFrom = "magictraining_wand_appr"),
            MtaReward("magictraining_wand_master", 240, 240, 2400, 240, upgradeFrom = "magictraining_wand_teach"),
            MtaReward("magictraining_infinitytop", 400, 450, 4000, 400),
            MtaReward("magictraining_infinityhat", 350, 400, 3000, 350),
            MtaReward("magictraining_infinityboots", 120, 120, 1200, 120),
            MtaReward("magictraining_infinitygloves", 175, 225, 1500, 175),
            MtaReward("magictraining_infinitybottom", 450, 500, 5000, 450),
            MtaReward("magictraining_bookofmagic", 500, 550, 6000, 500),
            MtaReward(PEACH_SPELL, 200, 300, 2000, 200),
            MtaReward(RUNE_POUCH, 150, 200, 1500, 150),
            MtaReward("mistrune", 1, 1, 15, 1),
            MtaReward("dustrune", 1, 1, 15, 1),
            MtaReward("mudrune", 1, 1, 15, 1),
            MtaReward("smokerune", 1, 1, 15, 1),
            MtaReward("steamrune", 1, 1, 15, 1),
            MtaReward("lavarune", 1, 1, 15, 1),
            MtaReward("cosmicrune", 0, 0, 5, 0),
            MtaReward("chaosrune", 0, 1, 5, 1),
            MtaReward("naturerune", 0, 1, 0, 1),
            MtaReward("deathrune", 2, 1, 20, 1),
            MtaReward("lawrune", 2, 0, 0, 0),
            MtaReward("soulrune", 2, 2, 25, 2),
            MtaReward("bloodrune", 2, 2, 25, 2),
        )

    /** The Bones to Peaches unlock: sets the varbit, gives no item. */
    const val PEACH_SPELL = "magictraining_peachspell"
    const val RUNE_POUCH = "bh_rune_pouch"

    /**
     * How many of [reward] (up to [wanted]) the [points] (in [MtaRoom] order) pay for. 0 means the
     * purchase is refused.
     */
    fun affordable(points: IntArray, reward: MtaReward, wanted: Int): Int {
        var count = wanted
        for (room in MtaRoom.entries) {
            val cost = reward.cost(room)
            if (cost > 0) {
                count = minOf(count, points[room.ordinal] / cost)
            }
        }
        return count.coerceAtLeast(0)
    }

    /** The progress hat's look: "energised" with 300 of every point type, "full" with 600. */
    fun hatTier(points: IntArray): Int {
        val lowest = points.min()
        return when {
            lowest >= HAT_FULL -> 2
            lowest >= HAT_ENERGISED -> 1
            else -> 0
        }
    }

    const val HAT_ENERGISED = 300
    const val HAT_FULL = 600
}
