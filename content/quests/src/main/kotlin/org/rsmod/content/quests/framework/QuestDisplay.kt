package org.rsmod.content.quests.framework

import org.rsmod.game.entity.Player

/**
 * The status string for the cache's `questdisplay` interface (clientscript `questdisplay`, 5997,
 * proc `questdisplay_setup`): one character per quest id from 1 (cache dbtable `quest` column 0),
 * as the cs2 reads it: '1' not started (red), '0' started (yellow), '2' complete (green). Quests we
 * haven't built read as not started.
 */
public fun Player.questDisplayStatus(): String {
    val byRow = BuiltQuests.all.associateBy { it.listRow }
    val last = QuestIds.byId.keys.maxOrNull() ?: return ""
    return buildString(last) {
        for (id in 1..last) {
            val quest = QuestIds.byId[id]?.row?.let { byRow[it] }
            append(
                when {
                    quest == null -> '1'
                    isQuestComplete(quest) -> '2'
                    questState(quest) > 0 -> '0'
                    else -> '1'
                }
            )
        }
    }
}

/** The quest tab's "Quest points: qp / qp_max" pair (see [QuestPoints]). */
public val Player.questPointsMax: Int
    get() = vars[QuestPointVarBits.qp_max]
