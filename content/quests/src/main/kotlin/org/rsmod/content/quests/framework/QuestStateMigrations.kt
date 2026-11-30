package org.rsmod.content.quests.framework

import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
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

    /** Bits in use: 0 Biohazard. */
    public const val BITS: String = "0 Biohazard, 1 Biohazard (Omart)"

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
        require(bit in 0..31) { "migration bit $bit out of range" }
        val other = migrations[bit]
        require(other == null || other.quest.listRow == quest.listRow) {
            "migration bit $bit already used by ${other?.quest}"
        }
        migrations[bit] = Migration(quest, bit, oldToNew, after)
    }

    /** Applies every migration [player] hasn't had yet. Returns the quests whose state changed. */
    public fun migrate(player: Player): List<QuestDef> {
        var done = player.vars[QuestMigrationVarps.migrations]
        val changed = mutableListOf<QuestDef>()
        for (m in migrations.values) {
            val mask = 1 shl m.bit
            if (done and mask != 0) continue
            val old = player.questState(m.quest)
            val new = m.oldToNew[old]
            if (new != null && new != old) {
                player.setQuestState(m.quest, new)
                m.after?.invoke(player, old)
                changed += m.quest
            }
            done = done or mask
        }
        if (done != player.vars[QuestMigrationVarps.migrations]) {
            VarPlayerIntMapSetter.set(player, QuestMigrationVarps.migrations, done)
        }
        return changed
    }

    /** [setQuestState] calls this: progress written by current code is never translated. */
    internal fun markQuest(player: Player, quest: QuestDef) {
        if (migrations.isEmpty()) return
        var done = player.vars[QuestMigrationVarps.migrations]
        for (m in migrations.values) if (m.quest.listRow == quest.listRow) done = done or (1 shl m.bit)
        if (done != player.vars[QuestMigrationVarps.migrations]) {
            VarPlayerIntMapSetter.set(player, QuestMigrationVarps.migrations, done)
        }
    }

    /** Marks [player] as already on the real values for every registered migration (tests). */
    public fun markCurrent(player: Player) {
        var done = player.vars[QuestMigrationVarps.migrations]
        for (m in migrations.values) done = done or (1 shl m.bit)
        VarPlayerIntMapSetter.set(player, QuestMigrationVarps.migrations, done)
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
}

internal object QuestMigrationVarpBuilds : VarpBuilder() {
    init {
        build("quest_state_migrations")
    }
}
