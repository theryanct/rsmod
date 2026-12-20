package org.rsmod.content.quests.recipefordisaster.finale

import org.rsmod.game.type.obj.ObjType

/*
 * What the finale's bosses drop. The rest of their fights is in content/bosses/specs, one file each. Each boss has
 * its own unit test (KaramelRulesTest, ..) that checks both against the Wiki.
 */

internal object FinaleLoot {
    val agrith: ObjType = FinaleDrops.banana
    val flambeed: ObjType = FinaleDrops.cake
    const val FLAMBEED_COUNT = 5
    val karamel: ObjType = FinaleDrops.choc_ice
    val dessourt: ObjType = FinaleDrops.chocolate_dust

    /** Wiki: the quest's Gelatinnoth Mother "does not drop anything when killed". */
    val mother: ObjType? = null
    val culinaromancer: ObjType = FinaleDrops.cake
}
