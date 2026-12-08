package org.rsmod.content.skills.smithing.scripts

import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.map.CoordGrid

/**
 * Wilderness Elite "Smith a rune scimitar from scratch in the Resource Area.": mine runite (part
 * 0, Mining), smelt the bar (part 1) and smith the scimitar (part 2), in that order, all in the
 * Resource Area; each step needs the one before it (the KandarinYewLongbow pattern).
 */
internal fun ProtectedAccess.runeScimitarStep(diaries: AchievementDiaries, part: Int) {
    val task = DiaryTask.WildernessRuneScimitar
    val progress = diaries.progressOf(player, task)
    if (diaries.isDone(player, task) || progress and (1 shl (part - 1)) == 0 || progress and (1 shl part) != 0) return
    diaries.progressPart(player, task, part = part, parts = 3)
    if (!diaries.isDone(player, task)) mes("Achievement Diary Stage Task - Current stage: ${part + 1}.")
}

/** Wiki "Resource Area": the walled yard north of the Lava Maze (3174-3196 x 3923-3945). */
internal fun inResourceArea(c: CoordGrid): Boolean = c.level == 0 && c.x in 3174..3196 && c.z in 3923..3945
