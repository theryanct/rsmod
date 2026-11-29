package org.rsmod.content.quests.framework

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.game.entity.npc.NpcBarrierRules
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Npcs interacted with across a barrier (behind a counter or hut rail, through cell bars): every op
 * of theirs runs its normal op handler from [NpcBarrierRules] range with line of sight, so Talk-to,
 * Trade, Buy-* and the rest all work over the counter (Ryan, live: the Varrock Sawmill operator's
 * Trade said "I can't reach that!" while Buy-plank had an ap).
 *
 * The table is `npc_barriers.tsv` (`npc<TAB>range<TAB>reason`), built from NpcReachSweepTest's
 * SEE-NOT-REACH rows (the sweep prints the line for any npc that lacks one). Scripts may also call
 * [across] (QuestTalk.overBarrier does). An unknown name warns instead of failing boot;
 * NpcReachSweepTest fails on it.
 */
class NpcBarriers @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        val byName = npcTypes.values.associateBy { it.internalName }
        var applied = 0
        for (row in rows()) {
            val type = byName[row.npc]
            if (type == null) {
                logger.warn { "NpcBarriers: unknown npc '${row.npc}' in $RESOURCE" }
                continue
            }
            NpcBarrierRules.interactAcross(type.id, row.range)
            applied++
        }
        logger.info { "NpcBarriers: $applied npc types interact across a barrier." }
    }

    public class Row(public val npc: String, public val range: Int, public val reason: String)

    public companion object {
        public const val RESOURCE: String = "npc_barriers.tsv"

        /** Every op on [npc] runs from up to [range] tiles with line of sight. */
        public fun across(npc: NpcType, range: Int = DEFAULT_RANGE) {
            NpcBarrierRules.interactAcross(npc.id, range)
        }

        /** The table rows (also read by NpcReachSweepTest). */
        public fun rows(): List<Row> {
            val input = NpcBarriers::class.java.getResourceAsStream(RESOURCE) ?: return emptyList()
            return input.bufferedReader().use { it.readLines() }
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .mapNotNull { line ->
                    val parts = line.split('\t')
                    val range = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: return@mapNotNull null
                    if (range <= 0) return@mapNotNull null
                    Row(parts[0].trim(), range, parts.getOrNull(2).orEmpty())
                }
        }

        public const val DEFAULT_RANGE: Int = 2
    }
}
