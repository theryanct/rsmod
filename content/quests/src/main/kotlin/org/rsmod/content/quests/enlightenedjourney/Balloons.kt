package org.rsmod.content.quests.enlightenedjourney

import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The balloon transport system (OSRS Wiki "Balloon transport system"): six stations; Entrana and
 * Taverley open with the quest, the other four by flying there from Entrana with 10 of their logs
 * (3 magic) and the Firemaking level, for 2,000 Firemaking xp. An opened route costs 1 log of the
 * destination's type from any opened station. 40 kg weight limit; trips to Entrana search you for
 * weapons and armour.
 *
 * The flight itself (the Wiki's three-screen obstacle course) is simplified to one choice per
 * screen: the Wiki's route solution for that screen among two other screens' solutions, plus Bail.
 * A wrong plan crashes as the Wiki describes for that screen (1: land back on Entrana, 2: the
 * ocean, swim back to Entrana, 3: walk away from the crash outside Falador).
 */
internal class Balloons(
    private val objTypes: ObjTypeList,
    private val collision: CollisionFlagMap,
    private val random: GameRandom,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
    private val dialogue: () -> QuestDialogue,
) {
    enum class Station(
        val label: String,
        val pin: CoordGrid,
        val fmLevel: Int,
        val unlockLogs: Int,
        val logName: String,
        /** Wiki route solution per screen: S sandbag, L log, R relax, N rope, X red rope. */
        val screens: List<String>,
    ) {
        ENTRANA("Entrana", CoordGrid(2810, 3356, 0), 20, 0, "normal", emptyList()),
        TAVERLEY(
            "Taverley",
            CoordGrid(2937, 3422, 0),
            20,
            10,
            "normal",
            listOf("S1 L1 R9 X1 R2 N1 R5", "L1 R1 L1 R10 L1 R5", "R7 X1 N1 R3 L1 R4 N1"),
        ),
        CRAFTING_GUILD(
            "Crafting Guild",
            CoordGrid(2922, 3301, 0),
            30,
            10,
            "oak",
            listOf(
                "R3 L2 R2 X1 R4 L1 X1 R2 N1 R1 L1 R1",
                "R1 N1 R1 L1 R4 N1 R3 L1 R6",
                "R2 S1 R6 X1 R3 N1 R3 N1",
            ),
        ),
        VARROCK(
            "Varrock",
            CoordGrid(3299, 3480, 0),
            40,
            10,
            "willow",
            listOf(
                "L4 R2 N3 R2 N1 L1 R2 N1 L2 R2",
                "R6 L2 R1 X2 R3 S1 R4",
                "R3 S1 R1 N2 S1 R1 N2 S1 R1 X1 R2 X1 N1",
            ),
        ),
        CASTLE_WARS(
            "Castle Wars",
            CoordGrid(2459, 3108, 0),
            50,
            10,
            "yew",
            listOf(
                "S2 L1 R5 X1 L1 R2 X1 R2 L2 R3",
                "L1 R2 X1 N1 R7 S1 R2 X1 L1 N1 R1",
                "L1 R2 N1 R3 L1 X1 R4 S1 X1 R2 N1",
            ),
        ),
        GRAND_TREE(
            "Grand Tree",
            CoordGrid(2479, 3459, 0),
            60,
            3,
            "magic",
            listOf(
                "R7 N1 R12",
                "L1 N1 L1 N1 L1 R2 L1 N1 R2 S1 R2 X1 R1 N1 R2",
                "L3 R2 N1 L1 R5 X1 R1 X1 N1 R2",
            ),
        ),
    }

    private fun Station.log(): ObjType =
        when (this) {
            Station.ENTRANA,
            Station.TAVERLEY -> EjObjs.logs
            Station.CRAFTING_GUILD -> EjObjs.oak_logs
            Station.VARROCK -> EjObjs.willow_logs
            Station.CASTLE_WARS -> EjObjs.yew_logs
            Station.GRAND_TREE -> EjObjs.magic_logs
        }

    private fun Station.unlockVarbit(): VarBitType? =
        when (this) {
            Station.ENTRANA,
            Station.TAVERLEY -> null
            Station.CRAFTING_GUILD -> EjVarBits.crafting_guild
            Station.VARROCK -> EjVarBits.varrock
            Station.CASTLE_WARS -> EjVarBits.castle_wars
            Station.GRAND_TREE -> EjVarBits.grand_tree
        }

    private fun ProtectedAccess.isOpen(station: Station): Boolean {
        if (!player.isQuestComplete(EnlightenedJourney.ENLIGHTENED_JOURNEY)) return false
        val varbit = station.unlockVarbit() ?: return true
        return player.vars[varbit] == 1
    }

    /** The station the player is standing at (within [STATION_RADIUS]), if any. */
    fun ProtectedAccess.nearestStation(): Station? =
        Station.entries
            .filter { it.pin.level == player.coords.level }
            .minByOrNull { it.pin.chebyshevDistance(player.coords) }
            ?.takeIf { it.pin.chebyshevDistance(player.coords) <= STATION_RADIUS }

    /**
     * After the quest: the destination menu ("Fly", "Use" on a basket, or "Yes." to an assistant).
     * Opened routes from anywhere; unopened ones only from Entrana (they need the flight).
     */
    suspend fun ProtectedAccess.travelMenu(npc: Npc?, speaker: Pair<String, NpcType>? = null) {
        if (!player.isQuestComplete(EnlightenedJourney.ENLIGHTENED_JOURNEY)) return
        val here = nearestStation() ?: return
        val dests =
            Station.entries.filter { it != here && (isOpen(it) || here == Station.ENTRANA) }
        if (dests.isEmpty()) return
        val labels = dests.map { it.label }.let { if (it.size < 5) it + "Cancel" else it }
        var picked = -1
        startDialogue { picked = menu(labels, "Where would you like to fly?") }
        val dest = dests.getOrNull(picked) ?: return
        fly(here, dest, npc, speaker)
    }

    private suspend fun Dialogue.menu(labels: List<String>, title: String): Int =
        when (labels.size) {
            2 -> choice2(labels[0], 0, labels[1], 1, title = title)
            3 -> choice3(labels[0], 0, labels[1], 1, labels[2], 2, title = title)
            4 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, title = title)
            else ->
                choice5(
                    labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, labels[4], 4,
                    title = title,
                )
        }

    private suspend fun ProtectedAccess.fly(here: Station, dest: Station, npc: Npc?, speaker: Pair<String, NpcType>?) {
        if (stat(stats.firemaking) < dest.fmLevel) {
            mes("You need a Firemaking level of ${dest.fmLevel} to fly to ${dest.label}.") // Authored.
            return
        }
        if (!weightOk()) return
        if (dest == Station.ENTRANA && !searched(npc, speaker)) return
        if (isOpen(dest)) {
            if (!carries(dest.log())) {
                // Wiki (assistant transcripts): "You need 1 [type] logs to make this trip."
                mes("You need 1 ${dest.logName} logs to make this trip.")
                return
            }
            invDel(inv, dest.log(), 1)
            leaving(here)
            arrive(dest)
            // Varrock Medium: "Use the balloon to travel from Varrock."
            if (here == Station.VARROCK) diaries.complete(player, DiaryTask.VarrockBalloon)
            // Ardougne Medium: "Travel to Castlewars by Hot Air Balloon."
            if (dest == Station.CASTLE_WARS) diaries.complete(player, DiaryTask.ArdyBalloonCastleWars)
            return
        }
        // Opening a new route (from Entrana only; see travelMenu).
        if (!carries(dest.log(), dest.unlockLogs)) {
            mes("You need ${dest.unlockLogs} ${dest.logName} logs to make this trip.") // Authored.
            return
        }
        invDel(inv, dest.log(), dest.unlockLogs)
        if (!flight(dest, quest = false)) return
        dest.unlockVarbit()?.let { VarPlayerIntMapSetter.set(player, it, 1) }
        if (dest == Station.GRAND_TREE) VarPlayerIntMapSetter.set(player, EjVarBits.gnome_pilot, 1)
        statAdvance(stats.firemaking, UNLOCK_XP * xpMods.get(player, stats.firemaking))
        arrive(dest)
    }

    /** Auguste waits at Taverley after the quest until you next fly from there. */
    private fun ProtectedAccess.leaving(here: Station) {
        if (here == Station.TAVERLEY && player.vars[EjVarBits.piccard] == 1) {
            VarPlayerIntMapSetter.set(player, EjVarBits.piccard, 2)
        }
    }

    fun ProtectedAccess.weightOk(): Boolean {
        if (player.runWeight <= MAX_GRAMS) return true
        // Wiki (Auguste, "Getting ready for first flight").
        mes("You have too much weight in your bag. You may only bring 40kg of weight.")
        return false
    }

    /** Wiki (assistant transcripts): the Entrana weapons search. */
    suspend fun ProtectedAccess.searched(npc: Npc?, speaker: Pair<String, NpcType>?): Boolean {
        val arms = carriesArms()
        if (npc != null && speaker != null) {
            val (name, type) = speaker
            startDialogue(npc) {
                chatNpcSpecific(name, type, neutral, "Weapons are not allowed on Entrana. I must search you first.")
                mesbox("You are quickly searched.")
                if (arms) {
                    chatNpcSpecific(
                        name,
                        type,
                        neutral,
                        "I'm sorry, no weapons or armour may be worn to Entrana. Come back when you " +
                            "have laid them down.",
                    )
                }
            }
        } else {
            startDialogue { mesbox("You are quickly searched.") }
            if (arms) mes("No weapons or armour may be taken to Entrana.") // Authored.
        }
        return !arms
    }

    private fun ProtectedAccess.carriesArms(): Boolean {
        val all = worn.objs.filterNotNull() + inv.objs.filterNotNull()
        return all.any { objTypes[it].wearpos1 in ARMS_SLOTS }
    }

    /** Fade to black, land beside [dest]'s balloon, fade back in. */
    suspend fun ProtectedAccess.arrive(dest: Station) {
        fadeOverlay(startColour = 0, startTransparency = 255, endColour = 0, endTransparency = 0, clientDuration = 50)
        delay(FLIGHT_TICKS)
        telejump(collision.nearestWalkable(dest.pin.translate(0, -2)))
        delay(1)
        fadeOverlay(startColour = 0, startTransparency = 0, endColour = 0, endTransparency = 255, clientDuration = 50)
        closeFadeOverlay()
        // Wiki ("Landing in Taverley"): "You arrive safely in Taverley."
        mes("You arrive safely in ${dest.label}.")
    }

    /**
     * The simplified flight to [dest]: one plan per screen. Returns `true` when the balloon lands;
     * on a wrong plan or Bail the balloon crashes (or lands back on Entrana) and the logs are gone.
     */
    suspend fun ProtectedAccess.flight(dest: Station, quest: Boolean): Boolean {
        val pool = Station.entries.flatMap { it.screens }
        for ((screen, plan) in dest.screens.withIndex()) {
            val right = label(plan)
            val decoys = pool.map { label(it) }.filter { it != right }.distinct().toMutableList()
            val options = mutableListOf(right)
            repeat(2) { options += decoys.removeAt(random.of(0, decoys.size - 1)) }
            val shuffled = mutableListOf<String>()
            while (options.isNotEmpty()) shuffled += options.removeAt(random.of(0, options.size - 1))
            var picked = -1
            startDialogue {
                picked =
                    choice4(
                        shuffled[0], 0, shuffled[1], 1, shuffled[2], 2, "Bail.", 3,
                        // Authored: S sandbag, L log, R relax, N rope, X red rope (Wiki controls).
                        title = "Screen ${screen + 1}/3 - S bag, L log, R relax, N rope, X red",
                    )
            }
            if (shuffled.getOrNull(picked) != right) {
                crash(screen, quest)
                return false
            }
            if (screen < dest.screens.lastIndex) mes("The balloon drifts safely onwards.") // Authored.
        }
        return true
    }

    private suspend fun ProtectedAccess.crash(screen: Int, quest: Boolean) {
        val speakers = mapOf<String, NpcType>("Auguste" to EjNpcs.auguste)
        when (screen) {
            0 -> runQuestSection(null, dialogue(), "Failing on the first stage")
            1 -> {
                if (quest) {
                    runQuestSection(null, dialogue(), "Failing on the second stage", speakers = speakers)
                } else {
                    startDialogue { mesbox("The balloon crashes.") }
                }
                runQuestSection(null, dialogue(), "Using the plank to return to land")
                telejump(collision.nearestWalkable(Station.ENTRANA.pin.translate(0, -2)))
            }
            else -> {
                if (quest) {
                    runQuestSection(null, dialogue(), "Failing on the final stage", speakers = speakers)
                } else {
                    startDialogue { mesbox("The balloon crashes.") }
                }
                telejump(collision.nearestWalkable(FALADOR_EAST))
                runQuestSection(null, dialogue(), "Leaving the crash site")
            }
        }
    }

    /**
     * The whole plan in the Wiki's step order, compact so even the longest (13 steps) fits one
     * line: "S1 L1 R9 X1 R2 N1 R5" = sandbag x1, log x1, relax x9, red rope x1, ... (key in the
     * menu title).
     */
    private fun label(plan: String): String = plan

    private companion object {
        const val STATION_RADIUS = 20
        const val MAX_GRAMS = 40_000
        const val FLIGHT_TICKS = 4
        const val UNLOCK_XP = 2000.0
        val ARMS_SLOTS = setOf(0, 3, 4, 5, 7, 9, 10)
        /** Outside Falador's eastern wall (Wiki "Leaving the crash site"). */
        val FALADOR_EAST = CoordGrid(3067, 3368, 0)
    }
}
