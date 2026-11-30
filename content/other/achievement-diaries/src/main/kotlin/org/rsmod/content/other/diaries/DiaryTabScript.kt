package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.ui.ifSetEvents
import org.rsmod.api.script.onIfOpen
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.content.quests.framework.openTextJournal
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Achievement Diary side tab, for every built region: the login recount of the tab's count
 * varbits and "Open <area> Journal" (the region's task list, done tasks struck through). One
 * script owns the tab's taskbox button for all regions (one handler per component).
 */
class DiaryTabScript
@Inject
constructor(
    private val diaries: AchievementDiaries,
    private val protectedAccess: ProtectedAccessLauncher,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogin { diaries.recount(player) }
        // The cs2 builds the 12 area rows as dynamic children: enable their ops (as the quest list).
        onIfOpen(interfaces.area_task) {
            player.ifSetEvents(DiaryTabComponents.taskbox, 0..AREAS, IfEvent.Op1)
        }
        // area_task:taskbox, comsub = the cs2 diary_completion_info area index.
        onIfOverlayButton(DiaryTabComponents.taskbox) {
            if (op != IfButtonOp.Op1) return@onIfOverlayButton
            val region = DiaryRegion.entries.firstOrNull { it.areaIndex == comsub }
            if (region != null) protectedAccess.launch(player) { journal(region) }
        }
    }

    /** [region]'s task list: done tasks struck through (the tiers built so far). */
    private fun ProtectedAccess.journal(region: DiaryRegion) {
        val lines = ArrayList<String>()
        for (tier in DiaryTier.entries) {
            val tasks = DiaryTask.of(region, tier)
            if (tasks.isEmpty()) continue
            if (lines.isNotEmpty()) lines += ""
            lines += "<col=800000>${tier.name}</col>"
            for (task in tasks) {
                lines += if (diaries.isDone(player, task)) "<str>${task.text}</str>" else task.text
            }
        }
        openTextJournal("Achievement Diary - ${region.areaName}", lines)
    }

    private companion object {
        /** build_achievement_list's highest child index (12 areas, 2 children each, plus extras). */
        const val AREAS = 200
    }
}

internal object DiaryTabComponents : ComponentReferences() {
    val taskbox = find("area_task:taskbox")
}
