package org.rsmod.content.quests.fremennikisles

import jakarta.inject.Inject
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.COMPLETE
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.FREMENNIK_ISLES
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.SPY_MISSION
import org.rsmod.content.quests.fremennikisles.FremennikIsles.Companion.STARTED
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.content.quests.fremenniktrials.ftComplete
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.content.travel.ships.sailTo
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Mord and Maria Gunnars' ferries (OSRS Wiki "Mord Gunnars", "Maria Gunnars", the quest
 * transcript's ferry sections). Mord sails Rellekka <-> Jatizso once The Fremennik Isles is started
 * (he starts it); Maria sails Rellekka <-> Neitiznot once King Gjuki has sent you there (state 50).
 * Both stay after the quest. Talk-to plays the stage's transcript section; the "Jatizso" /
 * "Neitiznot" / "Rellekka" ops sail straight there. Free (no fare on the Wiki).
 *
 * Stage sections (the transcript repeats titles; the loader numbers repeats "(2)", "(3)"):
 * - Mord at Rellekka: "Talking to Mord Gunnars in Rellekka" (before / after the start).
 * - Mord on Jatizso: "... in Jatizso"; in the jester costume "Talking to Mord Gunnars"; collecting
 *   taxes (200-229) "... on Jatizso"; after the quest "Talking to Mord Gunnars (2)".
 * - Maria at Rellekka: before the mission "Talking to Maria Gunnars"; at 50 "... at Relleka", mid
 *   mission (55-89) "... at Relleka (2)"; Mawnis's offer (90-159) "... in Relleka"; the King's
 *   summons (160-229) "... in Relleka (2)"; otherwise "... at Relleka".
 * - Maria on Neitiznot: "... on Neitiznot"; Mawnis's offer (90-149) "... in Neitiznot"; the
 *   Burgher's champion (270-339) "... in Neitiznot (2)". Sections that end on a bare "above" go on
 *   to that ferry's menu.
 */
class FremennikIslesFerries
@Inject
constructor(private val npcTypes: NpcTypeList, private val collision: CollisionFlagMap) :
    PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(FremennikIsles::class.java, "the_fremennik_isles")
    }

    private enum class Dock(val label: String, val pin: CoordGrid) {
        /** Beside Mord and Maria on Rellekka's north dock (Quest Helper 2644,3709 / 2644,3710). */
        Rellekka("Rellekka", CoordGrid(2644, 3708, 0)),
        /** Mord's Jatizso jetty (Quest Helper 2420,3781). */
        Jatizso("Jatizso", CoordGrid(2420, 3782, 0)),
        /** Maria's Neitiznot jetty (Quest Helper 2311,3781). */
        Neitiznot("Neitiznot", CoordGrid(2311, 3782, 0)),
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(
                npcTypes,
                FrisNpcs.mord_rellekka,
                FREMENNIK_ISLES,
                wants = { state < STARTED },
            ) {
                talkMordRellekka(it)
            }
            default(npcTypes, FrisNpcs.mord_jatizso) { talkMordJatizso(it) }
            default(npcTypes, FrisNpcs.maria_rellekka) { talkMariaRellekka(it) }
            default(npcTypes, FrisNpcs.maria_neitiznot) { talkMariaNeitiznot(it) }
        }
        onNpcOpLabel(npcTypes, FrisNpcs.mord_rellekka, "Jatizso") {
            if (state >= STARTED) sail(Dock.Jatizso) else talkMordRellekka(it)
        }
        onNpcOpLabel(npcTypes, FrisNpcs.mord_jatizso, "Rellekka") { sail(Dock.Rellekka) }
        onNpcOpLabel(npcTypes, FrisNpcs.maria_rellekka, "Neitiznot") {
            if (state >= SPY_MISSION) sail(Dock.Neitiznot) else talkMariaRellekka(it)
        }
        onNpcOpLabel(npcTypes, FrisNpcs.maria_neitiznot, "Rellekka") { sail(Dock.Rellekka) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(FREMENNIK_ISLES)

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Maria" to FrisNpcs.maria_rellekka,
            "Maria Gunnars" to FrisNpcs.maria_rellekka,
            "Maira Gunnars" to FrisNpcs.maria_rellekka,
            "Mord" to FrisNpcs.mord_rellekka,
            "Mord Gunnars" to FrisNpcs.mord_rellekka,
        )
    }

    /**
     * The ferry hooks: a "Leaving X for Y." box books the trip (sailed once the chat closes), a
     * bare "above" ends the section so [menuAfter] can show the ferry's menu, and Maria's history
     * answer ("Same as Mord Gunnars' ... option") plays Mord's.
     */
    private inner class FerryHooks(
        private val access: ProtectedAccess,
        conditions: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
    ) : QuestDialogueHooks {
        var dest: Dock? = null
        var above = false
        private val base =
            SimpleQuestHooks(
                conditions = conditions,
                options = options,
                rewrites = { it.replace("[Fremennik name]", access.player.fremennikName) },
            )

        override fun visible(label: String): Boolean = with(base) { visible(label) }

        override fun condition(text: String): Boolean = base.condition(text)

        override suspend fun Dialogue.onOption(label: String) = with(base) { onOption(label) }

        override suspend fun Dialogue.onBox(text: String): Boolean {
            LEAVING.matchEntire(text)?.let { m ->
                dest = Dock.entries.first { it.label == m.groupValues[1] }
            }
            return false
        }

        override suspend fun Dialogue.onAction(tag: String) {
            when {
                tag.equals("above", ignoreCase = true) -> above = true
                tag.startsWith("(Same as Mord Gunnars'") -> {
                    val history =
                        dialogue.branch(MORD_RELLEKKA, "Tell me more about Jatizso's history.")
                    QuestDialogueRunner(this@FerryHooks, speakers)
                        .run(this, history.filter { it !is Node.Action })
                }
            }
        }

        override fun takesOver(tag: String): Boolean = tag.equals("above", ignoreCase = true)

        override fun rewrite(text: String): String = base.rewrite(text)
    }

    /** Plays [title]; a bare "above" then shows [menuOf]'s menu (its first select onwards). */
    private suspend fun ProtectedAccess.ferryTalk(
        npc: Npc,
        title: String,
        menuOf: String,
        hooks: FerryHooks,
    ) {
        startDialogue(npc) {
            QuestDialogueRunner(hooks, speakers).run(this, dialogue.section(title))
        }
        if (hooks.above && hooks.dest == null) {
            hooks.above = false
            val nodes = dialogue.section(menuOf)
            val menu = nodes.drop(nodes.indexOfFirst { it is Node.Select }.coerceAtLeast(0))
            startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, menu) }
        }
        hooks.dest?.let { sail(it) }
    }

    private suspend fun ProtectedAccess.talkMordRellekka(npc: Npc) {
        if (state == 0 && !player.ftComplete) {
            // Authored (not Wiki): the quest needs The Fremennik Trials (Wiki requirements).
            mes("You need to have completed The Fremennik Trials to start this quest.")
            return
        }
        val hooks =
            FerryHooks(
                this,
                conditions =
                    mapOf(
                        "Before starting the quest:" to { state == 0 },
                        "After starting the quest:" to { state > 0 },
                    ),
                options =
                    mapOf(
                        "Yes." to
                            suspend {
                                if (state == 0) player.setQuestState(FREMENNIK_ISLES, STARTED)
                            }
                    ),
            )
        ferryTalk(npc, MORD_RELLEKKA, MORD_RELLEKKA, hooks)
    }

    private suspend fun ProtectedAccess.talkMordJatizso(npc: Npc) {
        val hooks = FerryHooks(this, conditions = mapOf(JESTER to { wearsJester() }))
        val title =
            when {
                state >= COMPLETE -> "Talking to Mord Gunnars (2)"
                wearsJester() -> "Talking to Mord Gunnars"
                state in TAXES until TAXES_DONE -> "Talking to Mord Gunnars on Jatizso"
                else -> MORD_JATIZSO
            }
        ferryTalk(npc, title, MORD_JATIZSO, hooks)
    }

    private suspend fun ProtectedAccess.talkMariaRellekka(npc: Npc) {
        val hooks =
            FerryHooks(
                this,
                conditions =
                    mapOf(
                        "Before starting the quest:" to { state == 0 },
                        "After starting the quest:" to { state > 0 },
                    ),
            )
        val title =
            when (state) {
                in 0 until SPY_MISSION -> "Talking to Maria Gunnars"
                SPY_MISSION -> MARIA_RELLEKKA
                in SPY_MISSION + 1 until MAWNIS_OFFER -> "$MARIA_RELLEKKA (2)"
                in MAWNIS_OFFER until KING_SUMMONS -> "Talking to Maria Gunnars in Relleka"
                in KING_SUMMONS until TAXES_DONE -> "Talking to Maria Gunnars in Relleka (2)"
                else -> MARIA_RELLEKKA
            }
        ferryTalk(npc, title, MARIA_RELLEKKA, hooks)
    }

    private suspend fun ProtectedAccess.talkMariaNeitiznot(npc: Npc) {
        val hooks = FerryHooks(this)
        val title =
            when (state) {
                in MAWNIS_OFFER until BRIDGES_REPORTED -> "Talking to Maria Gunnars in Neitiznot"
                in CHAMPION until COMPLETE -> "Talking to Maria Gunnars in Neitiznot (2)"
                else -> MARIA_NEITIZNOT
            }
        ferryTalk(npc, title, MARIA_NEITIZNOT, hooks)
    }

    private fun ProtectedAccess.wearsJester(): Boolean =
        FrisObjs.jester.all { (obj, _) -> invTotal(worn, obj) > 0 }

    private suspend fun ProtectedAccess.sail(dock: Dock) {
        val dest = collision.nearestWalkable(dock.pin, ARRIVAL_RADIUS)
        sailTo(dest, fare = 0, message = "You set sail for ${dock.label}.", collision = collision)
    }

    private companion object {
        val LEAVING = Regex("Leaving [A-Za-z]+ for ([A-Za-z]+)\\.")
        const val JESTER = "With the full jester outfit equipped:"
        const val MORD_RELLEKKA = "Talking to Mord Gunnars in Rellekka"
        const val MORD_JATIZSO = "Talking to Mord Gunnars in Jatizso"
        const val MARIA_RELLEKKA = "Talking to Maria Gunnars at Relleka"
        const val MARIA_NEITIZNOT = "Talking to Maria Gunnars on Neitiznot"
        const val ARRIVAL_RADIUS = 3

        /* Quest Helper stage values (see FremennikIsles). */
        const val MAWNIS_OFFER = 90
        const val BRIDGES_REPORTED = 150
        const val KING_SUMMONS = 160
        const val TAXES = 200
        const val TAXES_DONE = 230
        const val CHAMPION = 270
    }
}
