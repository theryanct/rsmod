package org.rsmod.content.other.reportbooth

import jakarta.inject.Inject
import java.nio.file.Path
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Custom feature (not OSRS): the report booth. "Use" on any poll booth opens a "Report to Claude:"
 * text box (up to three, see [report]); the report is appended to `inbox.tsv` with the player's
 * tile, active quest stages and skill levels, and any unread replies from `outbox.tsv` show as
 * game messages on login and as soon as a booth is used (before the text box, so a player can
 * just check for replies). Files are in `.data/reports/` (`-Drsmod.reports.dir` to move them;
 * local files only, no network); see [ReportStore] for their columns. The real poll interface is
 * not built.
 */
class ReportBooth
@Inject
constructor(private val locTypes: LocTypeList, private val statTypes: StatTypeList) :
    PluginScript() {
    private val store =
        ReportStore(Path.of(System.getProperty("rsmod.reports.dir", DEFAULT_DIR)))

    override fun ScriptContext.startup() {
        for ((type, slot) in booths()) {
            when (slot) {
                1 -> onOpLoc1(type) { report() }
                2 -> onOpLoc2(type) { report() }
                3 -> onOpLoc3(type) { report() }
                4 -> onOpLoc4(type) { report() }
                5 -> onOpLoc5(type) { report() }
            }
        }
        onPlayerLogin { deliver(player) }
    }

    /**
     * Every poll booth loc (the cache's `pollbooth*` locs) and its "Use" op slot (1-5). A multiloc
     * booth has the op on its forms, and the click comes in on the booth itself, so its slot is
     * the one its forms use.
     */
    fun booths(): List<Pair<UnpackedLocType, Int>> =
        locTypes.values.mapNotNull { type ->
            if (type.internalName?.startsWith(BOOTH_PREFIX) != true) return@mapNotNull null
            val forms = type.multiLoc.toList().mapNotNull { id -> locTypes[id.toInt() and 0xFFFF] }
            val slot = (listOf(type) + forms).map { useSlot(it) }.firstOrNull { it > 0 }
            slot?.let { type to it }
        }

    private fun useSlot(type: UnpackedLocType): Int =
        type.op.indexOfFirst { it.equals(USE, ignoreCase = true) } + 1

    /**
     * One report from up to [ReportStore.MAX_BOXES] text boxes: after each but the last, "Add
     * more?" Yes opens another. The boxes are joined into one row. Closing a box or the menu, or
     * walking away, ends the interaction and files nothing. Unread replies show first, and again
     * after filing in case one arrived meanwhile.
     */
    private suspend fun ProtectedAccess.report() {
        deliver(player)
        val parts = ArrayList<String>()
        while (true) {
            parts += stringDialog(PROMPT)
            if (parts.size >= ReportStore.MAX_BOXES) break
            if (!choice2("Yes", true, "No", false, title = MORE)) break
        }
        val text = parts.joinToString(" ")
        val id =
            store.file(
                player = player.username,
                tile = player.coords.let { "${it.x},${it.z},${it.level}" },
                quests = quests(player),
                skills = skills(player),
                text = text,
            )
        when {
            id != null -> mes("Report $id sent to Claude.")
            ReportStore.sanitize(text).isEmpty() -> mes("Nothing was reported.")
            else -> mes(NOT_SAVED)
        }
        deliver(player)
    }

    private fun deliver(player: Player) {
        for (reply in store.takeReplies(player.username)) player.mes(reply)
    }

    /** The quests in progress, as `Name=state/complete`. */
    private fun quests(player: Player): String =
        BuiltQuests.all
            .mapNotNull { quest ->
                val state = player.questState(quest)
                val active = state in 1 until quest.complete
                if (active) "${quest.name}=$state/${quest.complete}" else null
            }
            .joinToString(";")

    /** Base levels, by stat name. */
    private fun skills(player: Player): String =
        statTypes.values
            .sortedBy { it.id }
            .joinToString(";") { "${it.internalName}=${player.statBase(it)}" }

    private companion object {
        const val PROMPT = "Report to Claude:"
        const val MORE = "Add more?"
        const val NOT_SAVED = "Your report could not be saved. Please try again."
        const val USE = "Use"
        const val BOOTH_PREFIX = "pollbooth"
        const val DEFAULT_DIR = ".data/reports"
    }
}
