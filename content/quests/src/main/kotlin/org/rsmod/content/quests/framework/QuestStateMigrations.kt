package org.rsmod.content.quests.framework

import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varp.VarpType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Real OSRS quest values (Ryan 2026-11-29): every quest's progress uses the values the cache and
 * Quest Helper use, not our own numbers. A quest moved onto them registers its old -> new table
 * here, and each player's save is translated ONCE at login (a bit per migration in the server
 * varp `quest_state_migrations`), so nobody's in-progress quest breaks.
 *
 * ```
 * QuestStateMigrations.register(BIOHAZARD, bit = 0, mapOf(7 to 6, 8 to 7, 9 to 10, ...))
 * ```
 * - Each [bit] is used by one migration forever (never reuse or renumber; next free: see [BITS]).
 * - The table maps every OLD in-progress value whose meaning moved; values not in it are kept.
 * - It applies only when the bit is unset, then sets the bit, even when nothing changed (new and
 *   fresh players are marked at their first login, so later progress is never translated twice).
 *   [setQuestState] also sets it: a value written by current code is already a real one.
 *
 * The latest registration wins (a quest's `startup()` runs again on every test scope).
 */
public object QuestStateMigrations {
    private class Migration(
        val quest: QuestDef,
        val bit: Int,
        val oldToNew: Map<Int, Int>,
        val after: ((Player, Int) -> Unit)?,
    )

    // transient: the migration tables registered at startup (config, not per-player state).
    private val migrations = LinkedHashMap<Int, Migration>()

    /**
     * Bits 0..63: 0-31 in varp `quest_state_migrations`, 32-63 in `quest_state_migrations_2`.
     * Ranges: 0-9 world, 10-19 ui, 20-29 skilling, 30-31 and 32-63 ask world (the manager).
     */
    public const val BITS: String = "0 Biohazard, 1 Biohazard (Omart), 2 Tourist Trap, 3 Fight Arena, 4 Between a Rock"

    /** The varp holding [bit], and its mask there. */
    private fun slot(bit: Int): Pair<VarpType, Int> =
        (if (bit < 32) QuestMigrationVarps.migrations else QuestMigrationVarps.migrations2) to (1 shl (bit and 31))

    private fun isDone(player: Player, bit: Int): Boolean {
        val (varp, mask) = slot(bit)
        return player.vars[varp] and mask != 0
    }

    private fun markDone(player: Player, bit: Int) {
        val (varp, mask) = slot(bit)
        val done = player.vars[varp]
        if (done and mask == 0) VarPlayerIntMapSetter.set(player, varp, done or mask)
    }

    /**
     * [after] runs once a save is translated, with its old value: for meaning the old value held
     * outside the quest varp (e.g. a progress bit the new code keeps separately).
     */
    public fun register(
        quest: QuestDef,
        bit: Int,
        oldToNew: Map<Int, Int>,
        after: ((Player, Int) -> Unit)? = null,
    ) {
        require(bit in 0..63) { "migration bit $bit out of range" }
        val other = migrations[bit]
        require(other == null || other.quest.listRow == quest.listRow) {
            "migration bit $bit already used by ${other?.quest}"
        }
        migrations[bit] = Migration(quest, bit, oldToNew, after)
    }

    /** Applies every migration [player] hasn't had yet. Returns the quests whose state changed. */
    public fun migrate(player: Player): List<QuestDef> {
        val changed = mutableListOf<QuestDef>()
        for (m in migrations.values) {
            if (isDone(player, m.bit)) continue
            val old = player.questState(m.quest)
            val new = m.oldToNew[old]
            if (new != null && new != old) {
                player.setQuestState(m.quest, new)
                m.after?.invoke(player, old)
                changed += m.quest
            }
            markDone(player, m.bit)
        }
        return changed
    }

    /** [setQuestState] calls this: progress written by current code is never translated. */
    internal fun markQuest(player: Player, quest: QuestDef) {
        for (m in migrations.values) if (m.quest.listRow == quest.listRow) markDone(player, m.bit)
    }

    /** Marks [player] as already on the real values for every registered migration (tests). */
    public fun markCurrent(player: Player) {
        for (m in migrations.values) markDone(player, m.bit)
    }
}

/** Translates old saves at login (see [QuestStateMigrations]). */
public class QuestStateMigrationScript : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogin { QuestStateMigrations.migrate(player) }
    }
}

internal object QuestMigrationVarps : VarpReferences() {
    /** Server varp (65706): bit per applied [QuestStateMigrations] migration. */
    val migrations = find("quest_state_migrations")
    /** Server varp (65707): bits 32-63. */
    val migrations2 = find("quest_state_migrations_2")
}

internal object QuestMigrationVarpBuilds : VarpBuilder() {
    init {
        build("quest_state_migrations")
        build("quest_state_migrations_2")
    }
}
