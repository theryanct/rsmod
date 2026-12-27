package org.rsmod.content.quests.perilousmoon

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.ChatType
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.blocks.QuestTicks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Perilous Moons' Kotlin parts (spec: content/quests/specs/perilous_moons.toml). Each is here because the schema can't
 * say it:
 * - `hook:pm_meets`: the quest's requirements (the spec's `[requirements]`), for the gates talk's two branches;
 * - `hook:moons_subdued`: all three Moons subdued, each by its dead varbit (set by the Moons' script at her kill,
 *   cleared at the Lunar Chest) or by a kill count of hers, so kills from before the quest count too;
 * - the quest's Sulphur Nagua: each player at stage 2 near the outflow spring has their own ([watchNagua]); the spec's
 *   owner_only spawn makes it theirs alone, its boss spec (content/bosses pm_quest_nagua) fights.
 */
@Singleton
class PerilousMoonsHooks
@Inject
constructor(private val npcTypes: NpcTypeList, private val players: PlayerList, private val ticks: QuestTicks) {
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
            // After the quest: their post-quest forms play the spec's "complete" talks.
            forwardBase(npcTypes, PmNpcs.attala_cam_torum, PmNpcs.attala_vis)
            forwardBase(npcTypes, PmNpcs.zuma_teomat, PmNpcs.zuma_vis)
            forwardBase(npcTypes, PmNpcs.eyatlalli_postquest, PmNpcs.eyatlalli_vis)
            // Nahta and the blacksmith had no Talk-to before the quest: outside its stages theirs stays the engine's
            // own answer to an op nothing handles.
            for (shopkeeper in listOf(PmNpcs.nahta, PmNpcs.blacksmith)) {
                default(npcTypes, shopkeeper) { mes(constants.dm_default, ChatType.Engine) }
            }
        }
        watchNagua()
    }

    // transient: the spec's hooks once bound, for the Nagua's round (rebuilt with the script at each start).
    private var specHooks: QuestSpecHooks? = null

    /**
     * The quest's Sulphur Nagua (the spec's round `nagua`, its owner_only spawn pm_nagua): each tick, every player at
     * stage 2 within [NAGUA_NEAR] tiles of the outflow spring has theirs there. The round's spawn is one per player and
     * comes back where it stood if it despawns unkilled, so a login (after a logout or a restart), a death's walk back
     * or a walk away and back all find it again, never two. Its kill moves them to 4, and the round isn't started again.
     */
    private fun watchNagua() {
        ticks.add {
            val hooks = specHooks ?: return@add true
            for (player in players) {
                if (player.questState(PerilousMoons.PERILOUS_MOONS) != PerilousMoons.STARTED) continue
                if (player.coords.level != NAGUA_AT.level || player.coords.chebyshevDistance(NAGUA_AT) > NAGUA_NEAR) continue
                hooks.startRound(player, NAGUA_ROUND)
            }
            true
        }
    }

    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            predicate("pm_meets") { meetsRequirements(it) }
            predicate("moons_subdued") { moonsSubdued(it) }
            action("pm_ritual_placed") { ritualPlaced() }
        }.also { specHooks = it }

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
        /** The spec's round for the quest's Sulphur Nagua, and its spawn's tile (Quest Helper 1453,3129, the outflow spring). */
        const val NAGUA_ROUND = "nagua"
        val NAGUA_AT = CoordGrid(1453, 3129, 0)

        /** How near the spring a player at stage 2 gets their Nagua (authored: within sight of it). */
        const val NAGUA_NEAR = 15

        /** Wiki Quest details, none boostable; Twilight's Promise and Children of the Sun under it (the spec's `[requirements]`). */
        private val REQUIRED_SKILLS: List<Pair<StatType, Int>> by lazy {
            listOf(stats.slayer to 48, stats.hunter to 20, stats.fishing to 20, stats.runecrafting to 20, stats.construction to 10)
        }

        fun meetsRequirements(player: Player): Boolean =
            REQUIRED_SKILLS.all { (stat, level) -> player.statBase(stat) >= level } &&
                player.isQuestComplete(TWILIGHTS_PROMISE) && player.isQuestComplete(CHILDREN_OF_THE_SUN)

        /** Each Moon's dead varbit with her kill count's name (her boss spec's `kc_key`). */
        private val MOONS: List<Pair<() -> VarBitType, String>> =
            listOf({ PmVarBits.blue_dead } to "blue moon", { PmVarBits.blood_dead } to "blood moon", { PmVarBits.eclipse_dead } to "eclipse moon")

        fun moonsSubdued(player: Player): Boolean =
            MOONS.all { (dead, kc) -> player.vars[dead()] == 1 || (player.collectionLog.kills[kc] ?: 0) > 0 }
    }
}
