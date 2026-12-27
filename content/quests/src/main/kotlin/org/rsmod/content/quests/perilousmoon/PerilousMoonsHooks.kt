package org.rsmod.content.quests.perilousmoon

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.statBase
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Perilous Moons' Kotlin parts (spec: content/quests/specs/perilous_moons.toml). Each is here because the schema can't
 * say it:
 * - `hook:pm_meets`: the quest's requirements (the spec's `[requirements]`), for the gates talk's two branches;
 * - `hook:moons_subdued`: all three Moons subdued, each by its dead varbit (set by the Moons' script at her kill,
 *   cleared at the Lunar Chest) or by a kill count of hers, so kills from before the quest count too.
 */
@Singleton
class PerilousMoonsHooks @Inject constructor(private val npcTypes: NpcTypeList) {
    /**
     * The spawned bases forward their Talk-to to the child the cache shows (multinpc on pmoon_quest): the gate forms of
     * Attala and Zuma and the builders' plank form have no ops of their own; Eyatlalli's base has its own Talk-to.
     */
    fun ScriptContext.bindNpcs() {
        with(QuestTalk) {
            forwardBase(npcTypes, PmNpcs.eyatlalli, PmNpcs.eyatlalli_vis)
            forwardBase(npcTypes, PmNpcs.attala_gates, PmNpcs.attala_vis)
            forwardBase(npcTypes, PmNpcs.zuma_gates, PmNpcs.zuma_vis)
            forwardBase(npcTypes, PmNpcs.builders_plank, PmNpcs.builders_plank_vis)
        }
    }

    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            predicate("pm_meets") { meetsRequirements(it) }
            predicate("moons_subdued") { moonsSubdued(it) }
        }

    companion object {
        /** Wiki Quest details, none boostable (the spec's `[requirements]` says the same). */
        private val REQUIRED_SKILLS: List<Pair<StatType, Int>> by lazy {
            listOf(stats.slayer to 48, stats.hunter to 20, stats.fishing to 20, stats.runecrafting to 20, stats.construction to 10)
        }

        fun meetsRequirements(player: Player): Boolean =
            REQUIRED_SKILLS.all { (stat, level) -> player.statBase(stat) >= level } && player.isQuestComplete(TWILIGHTS_PROMISE)

        /** Each Moon's dead varbit with her kill count's name (her boss spec's `kc_key`). */
        private val MOONS: List<Pair<() -> VarBitType, String>> =
            listOf({ PmVarBits.blue_dead } to "blue moon", { PmVarBits.blood_dead } to "blood moon", { PmVarBits.eclipse_dead } to "eclipse moon")

        fun moonsSubdued(player: Player): Boolean =
            MOONS.all { (dead, kc) -> player.vars[dead()] == 1 || (player.collectionLog.kills[kc] ?: 0) > 0 }
    }
}
