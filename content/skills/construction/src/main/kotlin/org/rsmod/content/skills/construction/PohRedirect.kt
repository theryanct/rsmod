package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.constructionLvl
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.other.teleportjewellery.WildernessLevel
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse.Companion.EADGARS_RUSE
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Redirected house tablets (Wiki "Scroll of Redirection" and each tablet's page): a Scroll of
 * Redirection (Nightmare Zone, 775 points) used on a Teleport to House tablet turns it into a
 * town's tablet, at that town's house Construction level (Trollheim: Eadgar's Ruse instead); the
 * scroll is used up. Breaking one teleports just outside that town's house portal (the Wiki
 * map tile). Desert Medium: "Teleport to Pollnivneach with a redirected teleport to house tablet."
 *
 * Not offered (Authored): Prifddinas (Song of the Elves isn't built) and Aldarin (no Varlamore
 * houses here). The destination menu is Authored (the Wiki gives no interface text).
 */
class PohRedirect
@Inject
constructor(private val objTypes: ObjTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpHeldU(RedirectObjs.scroll, ConstructionObjs.house_tab) { redirect() }
        for (tab in TABLETS) {
            onOpHeldLabel(objTypes, tab.obj(), "Break") { breakTab(tab) }
        }
    }

    private suspend fun ProtectedAccess.redirect() {
        val labels =
            TABLETS.map { tab ->
                val able = tab.allowed(this)
                (if (able) "" else "<col=ff0000>") + tab.label + (tab.quest?.let { "" } ?: " (Construction ${tab.level})")
            }
        val picked = menu("Redirect the tablet to where?", hotkeys = true, choices = labels + "Cancel") // Authored.
        val tab = TABLETS.getOrNull(picked) ?: return
        if (!tab.allowed(this)) {
            val quest = tab.quest?.invoke()
            if (quest != null) mes("You need to complete ${quest.name} to redirect a tablet there.") // Authored.
            else mes("You need a Construction level of ${tab.level} to redirect a tablet there.") // Authored.
            return
        }
        val scroll = inv.indices.firstOrNull { inv[it]?.id == RedirectObjs.scroll.id } ?: return
        val house = inv.indices.firstOrNull { inv[it]?.id == ConstructionObjs.house_tab.id } ?: return
        invDel(inv, RedirectObjs.scroll, count = 1, slot = scroll)
        invDel(inv, ConstructionObjs.house_tab, count = 1, slot = house)
        invAdd(inv, tab.obj(), 1)
        mes("You redirect the tablet to ${tab.label}.") // Authored.
    }

    private suspend fun ProtectedAccess.breakTab(tab: Tablet) {
        val slot = inv.indices.firstOrNull { inv[it]?.id == tab.obj().id } ?: return
        if (AreaBlocks.teleportBlocked(player)) return
        if (WildernessLevel.of(player.coords) > WildernessLevel.TELEPORT_MAX) {
            mes(WildernessLevel.refusal(WildernessLevel.TELEPORT_MAX))
            return
        }
        if (!invDel(inv, tab.obj(), count = 1, slot = slot).success) return
        anim(ConstructionSeqs.break_tablet)
        delay(TELEPORT_DELAY)
        resetAnim()
        telejump(tab.dest)
        if (tab === POLLNIVNEACH) diaries.complete(player, DiaryTask.DesertPollnivneachTablet)
    }

    class Tablet(
        val label: String,
        val obj: () -> ObjType,
        val level: Int,
        val dest: CoordGrid,
        val quest: (() -> QuestDef)? = null,
    ) {
        fun allowed(access: ProtectedAccess): Boolean {
            val q = quest?.invoke()
            return if (q != null) access.player.isQuestComplete(q) else access.player.constructionLvl >= level
        }
    }

    companion object {
        private const val TELEPORT_DELAY = 3

        val POLLNIVNEACH = Tablet("Pollnivneach", { RedirectObjs.pollnivneach }, 20, CoordGrid(3340, 3004, 0))

        /** Wiki levels and destination tiles (each tablet page's Recipe and map). */
        val TABLETS =
            listOf(
                Tablet("Rimmington", { RedirectObjs.rimmington }, 1, CoordGrid(2953, 3224, 0)),
                Tablet("Taverley", { RedirectObjs.taverley }, 10, CoordGrid(2893, 3465, 0)),
                POLLNIVNEACH,
                Tablet("Hosidius", { RedirectObjs.hosidius }, 25, CoordGrid(1743, 3517, 0)),
                Tablet("Rellekka", { RedirectObjs.rellekka }, 30, CoordGrid(2670, 3631, 0)),
                Tablet("Brimhaven", { RedirectObjs.brimhaven }, 40, CoordGrid(2757, 3179, 0)),
                Tablet("Yanille", { RedirectObjs.yanille }, 50, CoordGrid(2544, 3096, 0)),
                Tablet("Trollheim", { RedirectObjs.trollheim }, 1, CoordGrid(2890, 3679, 0), quest = { EADGARS_RUSE }),
            )
    }
}

internal object RedirectObjs : ObjReferences() {
    val scroll = find("nzone_redirection")
    val rimmington = find("nzone_teletab_rimmington")
    val taverley = find("nzone_teletab_taverley")
    val pollnivneach = find("nzone_teletab_pollnivneach")
    val hosidius = find("nzone_teletab_kourend")
    val rellekka = find("nzone_teletab_rellekka")
    val brimhaven = find("nzone_teletab_brimhaven")
    val yanille = find("nzone_teletab_yanille")
    val trollheim = find("nzone_teletab_trollheim")
}
