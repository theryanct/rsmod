package org.rsmod.content.quests.perilousmoon

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.ChatType
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Perilous Moons' Kotlin parts (spec: content/quests/specs/perilous_moons.toml). Each is here because the schema can't
 * say it:
 * - `hook:pm_meets`: the quest's requirements (the spec's `[requirements]`), for the gates talk's two branches;
 * - `hook:moons_subdued`: all three Moons subdued, each by its dead varbit (set by the Moons' script at her kill,
 *   cleared at the Lunar Chest) or by a kill count of hers, so kills from before the quest count too;
 * - the quest's Sulphur Nagua is only for players at stage 2 ([naguaHit]).
 */
@Singleton
class PerilousMoonsHooks @Inject constructor(private val npcTypes: NpcTypeList, private val players: PlayerList) {
    /**
     * The spawned bases forward their Talk-to to the child the cache shows (multinpc on pmoon_quest): Attala's and
     * Zuma's gate, camtorum and dungeon forms and the builders' forms have no ops of their own; Eyatlalli's and
     * Jessamine's bases have their own Talk-to.
     */
    fun ScriptContext.bindNpcs() {
        with(QuestTalk) {
            forwardBase(npcTypes, PmNpcs.eyatlalli, PmNpcs.eyatlalli_vis)
            forwardBase(npcTypes, PmNpcs.attala_gates, PmNpcs.attala_vis)
            forwardBase(npcTypes, PmNpcs.zuma_gates, PmNpcs.zuma_vis)
            forwardBase(npcTypes, PmNpcs.builders_plank, PmNpcs.builders_plank_vis)
            forwardBase(npcTypes, PmNpcs.attala_camtorum, PmNpcs.attala_vis)
            forwardBase(npcTypes, PmNpcs.attala_dungeon, PmNpcs.attala_vis)
            forwardBase(npcTypes, PmNpcs.zuma_camtorum, PmNpcs.zuma_vis)
            forwardBase(npcTypes, PmNpcs.zuma_dungeon, PmNpcs.zuma_vis)
            forwardBase(npcTypes, PmNpcs.jessamine_camtorum, PmNpcs.jessamine_vis)
            forwardBase(npcTypes, PmNpcs.jessamine_dungeon, PmNpcs.jessamine_vis)
            forwardBase(npcTypes, PmNpcs.builders_noplank, PmNpcs.builders_noplank_vis)
            // Nahta and the blacksmith had no Talk-to before the quest: outside its stages theirs stays the engine's
            // own answer to an op nothing handles.
            for (shopkeeper in listOf(PmNpcs.nahta, PmNpcs.blacksmith)) {
                default(npcTypes, shopkeeper) { mes(constants.dm_default, ChatType.Engine) }
            }
        }
        onModifyNpcHit(PmNpcs.quest_nagua) { naguaHit(npc, hit) }
    }

    /**
     * The quest's Sulphur Nagua shows (multinpc on pmoon_quest) only at stage 2; the base the server falls back to for
     * everyone else has Attack. Its hit rule makes it theirs alone: a hit from a player not at stage 2 lands 0, whatever
     * dealt it (melee, ranged, a spell or autocast, a cannon, a multi-target attack), and the retaliation that swing
     * queued is dropped (it is not aggressive). Npcs' hits are left alone.
     */
    private fun naguaHit(npc: Npc, hit: HitBuilder) {
        if (!hit.isFromPlayer) return
        val striker = hit.sourceSlot?.let { players[it] } ?: return
        if (striker.questState(PerilousMoons.PERILOUS_MOONS) == PerilousMoons.STARTED) return
        hit.damage = 0
        npc.clearQueue(queues.com_retaliate_player)
    }

    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            predicate("pm_meets") { meetsRequirements(it) }
            predicate("moons_subdued") { moonsSubdued(it) }
            action("pm_ritual_placed") { ritualPlaced() }
        }

    /**
     * The ritual items Eyatlalli has placed (each stage past its own) leave the inventory and the bank: the spec's marks
     * move the stage at her lines, and this runs when any talk with her ends, so one closed, logged out of or died in
     * after a mark is made good by the next. Every copy goes: the three serve nothing else, before or after the quest.
     */
    private fun ProtectedAccess.ritualPlaced() {
        val state = player.questState(PerilousMoons.PERILOUS_MOONS)
        val placedAt =
            listOf(
                PerilousMoons.SCALES_PLACED to PmObjs.scales,
                PerilousMoons.TAIL_PLACED to PmObjs.tail,
                PerilousMoons.PASTE_PLACED to PmObjs.paste,
            )
        for ((placed, obj) in placedAt) {
            if (state < placed) continue
            invTotal(inv, obj).takeIf { it > 0 }?.let { invDel(inv, obj, it) }
            invTotal(bank, obj).takeIf { it > 0 }?.let { invDel(bank, obj, it) }
        }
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
