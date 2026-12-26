package org.rsmod.content.quests.childrenofthesun

import jakarta.inject.Inject
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Children of the Sun (OSRS Wiki). Quest varbit `vmq1` (bits 0-6 of `vmq1_primary`), end state 24;
 * the cache multis fix the stages: Noah and Alina show at 0-6, Sergeant Tobyn's square variant from
 * 6, the bag-carrying "guard" (and the bandits' hideout) at 8, the roof cell (Tobyn, Itzla, the
 * captured bandit) from 16. Each of the ten square guards reads `vmq1_guard_N`: 1 Mark, 2 Unmark.
 * - 2 Noah or Alina (Varrock Square) talk about the delegation from Varlamore; a guard hurries off
 *   with a big bag. 8 tailing him to south-east Varrock without being seen or losing him; 10 his
 *   meeting with the bandits overheard. 12 Sergeant Tobyn: point out the four bandits disguised as
 *   guards (hands on hips; no helmet; leaning, arms crossed; a mace). 16 correct: Tobyn takes you to
 *   the cell on the palace roof; Prince Itzla interrogates the bandit (22, Itzla leaves); 24 Tobyn.
 *   Reward: 1 QP, access to Varlamore (Regulus Cento outside Varrock's east gate).
 *
 * Simplified: the cutscenes are their dialogue; the tail checks distance only (the guard spots you
 * within 4 tiles whenever he stops to look round, and loses you past 16); which four guards are the
 * bandits comes from their cache models (no weapon/helmet, the odd idle stances).
 *
 * The hideout door (`vmq1_bandit_door`, 3259,3400) at state 8 plays the overheard meeting and sets
 * 10 whether or not a tail is running (Ryan: his tail was lost, a logout or restart drops it, and
 * the door just opened like any other). Outside state 8 it is left to the generic door fallback.
 */
class ChildrenOfTheSun
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val protectedAccess: ProtectedAccessLauncher,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(ChildrenOfTheSun::class.java, "children_of_the_sun") }

    /** Players tailing the bag guard: their guard and route progress. */
    private val tails = HashMap<Int, Tail>()

    private class Tail(val guard: Npc) {
        var waypoint = 0
        var lookTicks = 0
        var lastCoords = guard.coords
        var stillTicks = 0
    }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Noah" to CotsNpcs.noah_vis,
            "Alina" to CotsNpcs.alina_vis,
            "Sergeant Tobyn" to CotsNpcs.sergeant_vis,
            "Guard" to CotsNpcs.bag_guard,
            "Prince Itzla" to CotsNpcs.itzla_vis,
            "Itzla" to CotsNpcs.itzla_vis,
        )
    }

    override fun ScriptContext.startup() {
        JournalStages.register(CHILDREN_OF_THE_SUN) { journalStep(it) }
        // The quest npcs are multinpcs whose base types have no ops of their own.
        onOpNpc1(CotsNpcs.noah) { talkNoah(it.npc) }
        onOpNpc1(CotsNpcs.alina) { talkNoah(it.npc) }
        onOpNpc1(CotsNpcs.sergeant) { talkSergeant(it.npc) }
        onOpNpc1(CotsNpcs.sergeant_roof) { talkRoof(it.npc) }
        onOpNpc1(CotsNpcs.itzla) { talkRoof(it.npc) }
        for ((index, guard) in CotsNpcs.guards.withIndex()) onOpNpc1(guard) { markGuard(index) }
        onPlayerSoftTimer(CotsTimers.tail) { tailTick(player) }
        onPlayerLogout { endTail(player) }
        OpInterceptors.register(HideoutDoorClaim())
    }

    /** Quick guide step 5 (back to the sergeant) once the four bandits are marked. `null`: the pin. */
    private fun journalStep(player: Player): Int? {
        if (player.questState(CHILDREN_OF_THE_SUN) !in MARKING..REPORT) return null
        val marked = CotsVarBits.guards.indices.filter { player.vars[CotsVarBits.guards[it]] == MARKED }
        return if (marked.toSet() == BANDITS) 5 else 4
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(CHILDREN_OF_THE_SUN)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(CHILDREN_OF_THE_SUN, value)
    }

    /* Noah and Alina: the delegation and the bag */

    private suspend fun ProtectedAccess.talkNoah(npc: Npc) {
        when (state) {
            0 -> {
                var start = false
                var tail = false
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player is on a free-to-play world:" to { false },
                                "If the player is on a member's world:" to { true },
                            ),
                        options = mapOf("Yes." to { start = true }),
                        actions = mapOf("(Player begins tailing the guard.)" to { tail = true }),
                    )
                runQuestSection(npc, dialogue, "Talking to Noah or Alina", hooks, speakers)
                if (start) setState(STARTED)
                if (tail) beginTail()
            }
            in STARTED until TAILING -> {
                var tail = false
                val hooks = SimpleQuestHooks(actions = mapOf("(Player begins tailing the guard.)" to { tail = true }))
                runQuestSection(npc, dialogue, "Talking to Noah or Alina after starting to tail the guard", hooks, speakers)
                if (tail) beginTail()
            }
            TAILING ->
                if (player.uid.packed in tails) {
                    mes("You should keep after that guard.") // Authored (not Wiki).
                } else {
                    // The tail was lost (logout, restart): send the guard off again.
                    var tail = false
                    val hooks = SimpleQuestHooks(actions = mapOf("(Player begins tailing the guard.)" to { tail = true }))
                    runQuestSection(npc, dialogue, "Talking to Noah or Alina after starting to tail the guard", hooks, speakers)
                    if (tail) beginTail()
                }
            else -> {
                val hooks = SimpleQuestHooks(conditions = mapOf("If the player is on a member's world:" to { true }))
                runQuestSection(npc, dialogue, "After starting the quest", hooks, speakers)
            }
        }
    }

    /* Tailing the "guard" (a soft timer: the player keeps moving freely) */

    private fun ProtectedAccess.beginTail() {
        endTail(player)
        val guard = Npc(npcTypes[CotsNpcs.bag_guard], ROUTE.first())
        npcRepo.add(guard, TAIL_TICKS)
        val tail = Tail(guard)
        tails[player.uid.packed] = tail
        advance(tail)
        setState(TAILING)
        mes("The guard heads off with his bag. Follow him without being seen.") // Authored (not Wiki).
        player.softTimer(CotsTimers.tail, 1)
    }

    private fun endTail(player: Player) {
        val tail = tails.remove(player.uid.packed) ?: return
        player.clearSoftTimer(CotsTimers.tail)
        // The guard despawns on his own after TAIL_TICKS: deleting him again threw on logout
        // ("Failed to delete npc", Ryan's client froze during a deploy countdown, b81).
        if (tail.guard.isSlotAssigned) runCatching { npcRepo.del(tail.guard, 1) }
    }

    private fun tailTick(player: Player) {
        val tail = tails[player.uid.packed] ?: return
        if (player.questState(CHILDREN_OF_THE_SUN) != TAILING) return endTail(player)
        val guard = tail.guard
        val distance = guard.coords.chebyshevDistance(player.coords)
        if (guard.coords.level != player.coords.level || distance > LOSE_RANGE) {
            failTail(player, spotted = false)
            return
        }
        if (tail.lookTicks > 0) {
            tail.lookTicks--
            if (distance <= SPOT_RANGE) {
                failTail(player, spotted = true)
                return
            }
            if (tail.lookTicks == 0) advance(tail)
        } else if (guard.coords.chebyshevDistance(ROUTE[tail.waypoint]) <= arriveRange(tail)) {
            if (tail.waypoint == ROUTE.lastIndex) {
                finishTail(player)
                return
            }
            tail.lookTicks = LOOK_TICKS
            guard.say("...") // He stops and looks round.
        } else {
            unstick(tail)
        }
        player.softTimer(CotsTimers.tail, 1)
    }

    /** The hideout's door may be shut: reaching its doorstep counts as getting inside. */
    private fun arriveRange(tail: Tail): Int = if (tail.waypoint == ROUTE.lastIndex) HIDEOUT_RANGE else 1

    /**
     * A guard that stopped short of his waypoint (a closed door, another npc, a long detour) is
     * re-sent, then put on the waypoint: the tail must never stall with no message (Ryan, b81).
     */
    private fun unstick(tail: Tail) {
        val guard = tail.guard
        if (guard.coords != tail.lastCoords) {
            tail.lastCoords = guard.coords
            tail.stillTicks = 0
            return
        }
        tail.stillTicks++
        when (tail.stillTicks) {
            RESEND_TICKS -> guard.walk(ROUTE[tail.waypoint])
            STUCK_TICKS -> {
                guard.teleport(collision, ROUTE[tail.waypoint])
                tail.lastCoords = guard.coords
                tail.stillTicks = 0
            }
        }
    }

    private fun advance(tail: Tail) {
        tail.waypoint++
        tail.guard.walk(ROUTE[tail.waypoint])
    }

    private fun failTail(player: Player, spotted: Boolean) {
        endTail(player)
        player.setQuestState(CHILDREN_OF_THE_SUN, STARTED)
        protectedAccess.launch(player) {
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "If the player is spotted by the guard:" to { spotted },
                            "If the player is too far from the guard:" to { !spotted },
                        )
                )
            runQuestSection(null, dialogue, "Tailing the \"guard\"", hooks, speakers)
            mes("Talk to Noah or Alina to try again.") // Authored (not Wiki).
        }
    }

    private fun finishTail(player: Player) {
        endTail(player)
        // QH 6 -> 8: at the hideout (the cutscene), then 10 once it has played.
        player.setQuestState(CHILDREN_OF_THE_SUN, ENTER_HOUSE)
        protectedAccess.launch(player) {
            overhearMeeting()
            setState(OVERHEARD)
        }
    }

    /** The bandits' meeting, overheard from the hideout's doorstep (the cutscene's dialogue). */
    private suspend fun ProtectedAccess.overhearMeeting() {
        runQuestSection(
            null,
            dialogue,
            "Successfully following the \"guard\"",
            speakers =
                mapOf(
                    // The cache's out-of-disguise bandits: bandit_N_vis shares guard N's recolours.
                    // Woman: female models; red hood: saturated red recolour; tanned: darkest skin.
                    "Bandit (red hood)" to CotsNpcs.bandit_vis[0],
                    "Bandit (woman)" to CotsNpcs.bandit_vis[1],
                    "Bandit (bearded)" to CotsNpcs.bandit_vis[2],
                    "Bandit (tanned)" to CotsNpcs.bandit_vis[3],
                    "Guard" to CotsNpcs.bag_guard_vis,
                ),
        )
    }

    /**
     * Open on the hideout door at state 8: the meeting is overheard and the quest moves on, with or
     * without a running tail (a lost tail, a stale `cots_tail` timer and the tail guard are cleared
     * first). Any other state is not claimed, so the door opens as before.
     */
    private inner class HideoutDoorClaim : OpInterceptors.LocOp {
        override fun claims(player: Player, loc: BoundLocInfo, op: InteractionOp): Boolean =
            loc.id == CotsLocs.hideout_door.id && player.questState(CHILDREN_OF_THE_SUN) in TAILING..ENTER_HOUSE

        override suspend fun ProtectedAccess.run(loc: BoundLocInfo, op: InteractionOp) {
            if (state !in TAILING..ENTER_HOUSE) return
            endTail(player)
            player.clearSoftTimer(CotsTimers.tail)
            setState(ENTER_HOUSE)
            overhearMeeting()
            setState(OVERHEARD)
        }
    }

    /* Sergeant Tobyn and the disguised bandits */

    private suspend fun ProtectedAccess.talkSergeant(npc: Npc) {
        when (state) {
            TAILING -> runQuestSection(npc, dialogue, "Talking to Sergeant Tobyn after starting to tail the guard")
            OVERHEARD -> {
                runQuestSection(npc, dialogue, "Talking to Sergeant Tobyn")
                for (guard in CotsVarBits.guards) VarPlayerIntMapSetter.set(player, guard, UNMARKED)
                setState(MARKING)
            }
            MARKING,
            REPORT ->
                if (marked().size < BANDITS.size) {
                    runQuestSection(npc, dialogue, "Talking to Sergeant Tobyn again")
                } else {
                    reportBandits(npc)
                }
            in ROOF..COMPLETE -> runQuestSection(npc, dialogue, "Talking to Sergeant Tobyn after turning in the guards")
            else -> runQuestSection(npc, dialogue, "Talking to Sergeant Tobyn after starting to tail the guard")
        }
    }

    private fun ProtectedAccess.marked(): List<Int> =
        CotsVarBits.guards.indices.filter { player.vars[CotsVarBits.guards[it]] == MARKED }

    private suspend fun ProtectedAccess.reportBandits(npc: Npc) {
        val correct = marked().toSet() == BANDITS
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player incorrectly marked any guards:" to { !correct },
                        "If the player correctly marked all four bandits:" to { correct },
                    )
            )
        runQuestSection(npc, dialogue, "Talking to Sergeant Tobyn after marking the imposters", hooks, speakers)
        if (!correct) return
        for (guard in CotsVarBits.guards) VarPlayerIntMapSetter.set(player, guard, DONE)
        setState(ROOF)
        telejump(ROOF_CELL)
    }

    /**
     * Mark/Unmark only exist at 12: the cache hides the ten guards (multinpc "none") while their
     * `vmq1_guard_N` is 0, and Tobyn's briefing (10 -> 12) sets them all to 1 (Mark). A click that
     * still arrives outside 12 (a stale client view) answers instead of doing nothing.
     */
    private suspend fun ProtectedAccess.markGuard(index: Int) {
        if (state < MARKING) {
            mes("You should speak to Sergeant Tobyn first.") // Authored (not Wiki).
            return
        }
        if (state !in MARKING..REPORT) return
        val varbit = CotsVarBits.guards[index]
        if (player.vars[varbit] == MARKED) {
            VarPlayerIntMapSetter.set(player, varbit, UNMARKED)
            if (state == REPORT) setState(MARKING)
            runQuestSection(null, dialogue, "Unmarking a guard")
            return
        }
        val full = marked().size >= BANDITS.size
        val hooks = SimpleQuestHooks(conditions = mapOf("If four guards are already marked:" to { full }))
        runQuestSection(null, dialogue, "Marking a guard", hooks)
        if (!full) VarPlayerIntMapSetter.set(player, varbit, MARKED)
        // QH 12 -> 14: four guards marked, report back to Tobyn.
        if (marked().size >= BANDITS.size) setState(REPORT)
    }

    /* The palace roof */

    private suspend fun ProtectedAccess.talkRoof(npc: Npc) {
        when (state) {
            ROOF -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "Before the release of Varlamore:" to { false },
                                "After the release of Varlamore:" to { true },
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to the Prince or Sergeant", hooks, speakers)
                setState(ITZLA_LEFT)
            }
            ITZLA_LEFT -> {
                runQuestSection(npc, dialogue, "Talking again after Itzla departs", speakers = speakers)
                completeQuest(CHILDREN_OF_THE_SUN)
            }
            else -> runQuestSection(npc, dialogue, "Talking again after Itzla departs", speakers = speakers)
        }
    }

    companion object {
        const val STARTED = 2
        // Real OSRS values (Quest Helper ChildrenOfTheSun: 6 tail, 8 the hideout cutscene, 14 report).
        // Ryan has it complete (24, unchanged): no migration.
        const val TAILING = 6
        const val ENTER_HOUSE = 8
        const val OVERHEARD = 10
        const val MARKING = 12
        const val REPORT = 14
        const val ROOF = 16
        const val ITZLA_LEFT = 22
        const val COMPLETE = 24

        private const val UNMARKED = 1
        private const val MARKED = 2
        private const val DONE = 3

        /**
         * The disguised bandits, as list indices: vmq1_guard_1 (hands on hips, no weapon), _2 (the
         * woman with no helmet), _3 (mace) and _4 (leaning, arms crossed, no weapon); their cache
         * children carry those models/stances (ChildrenOfTheSunGuardTellsTest). Fixed, not random:
         * the tells are baked into the npc types. (Was 0,2,3,7: guard 8 is a plain female guard.)
         */
        val BANDITS = setOf(0, 1, 2, 3)

        private const val SPOT_RANGE = 4
        private const val LOSE_RANGE = 16
        private const val LOOK_TICKS = 4
        private const val TAIL_TICKS = 400
        private const val HIDEOUT_RANGE = 2
        private const val RESEND_TICKS = 3
        private const val STUCK_TICKS = 8

        /** The bag guard's route: Varrock Square to the hideout door south of Aubury's. */
        /** Public for ChildrenOfTheSunTailRouteTest (integration source set). */
        val ROUTE =
            listOf(
                CoordGrid(3211, 3434, 0),
                // From the real route finder (ChildrenOfTheSunTailRouteTest, run 46235617622):
                // the old 3236,3428 -> 3240,3416 -> 3246,3405 legs cut through buildings.
                CoordGrid(3222, 3428, 0),
                CoordGrid(3229, 3419, 0),
                CoordGrid(3242, 3418, 0),
                CoordGrid(3250, 3413, 0),
                CoordGrid(3254, 3406, 0),
                CoordGrid(3258, 3400, 0),
            )
        private val ROOF_CELL = CoordGrid(3208, 3471, 2)

        val CHILDREN_OF_THE_SUN =
            QuestDef(
                name = "Children of the Sun",
                varbit = { CotsVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("Access to Varlamore"),
                scrollObj = { CotsObjs.scroll },
                listRow = "quest_childrenofthesun",
                // Wiki Rewards: access to Varlamore. Prince Itzla sends the player to Regulus Cento outside Varrock's
                // east gate, so every ending shows him (Twilight's Promise raises it further, never lowers it).
                completionVars = listOf(CompletionVar({ CotsVarBits.first_travel }, 1)),
            )
    }
}

// Every cache ref Children of the Sun uses (re-check after cache updates).

internal object CotsNpcs : NpcReferences() {
    val noah = find("vmq1_noah")
    val alina = find("vmq1_alina")
    val noah_vis = find("vmq1_noah_vis")
    val alina_vis = find("vmq1_alina_vis")
    val sergeant = find("vmq1_guard_sergeant")
    val sergeant_roof = find("vmq1_guard_sergeant_roof")
    val sergeant_vis = find("vmq1_guard_sergeant_vis")
    val itzla = find("vmq1_itzla")
    val itzla_vis = find("vmq1_itzla_vis")
    val bag_guard = find("vmq1_bag_guard")
    val bag_guard_vis = find("vmq1_bag_guard_vis")
    val bandit_vis =
        listOf(
            find("vmq1_bandit_1_vis"),
            find("vmq1_bandit_2_vis"),
            find("vmq1_bandit_3_vis"),
            find("vmq1_bandit_4_vis"),
        )
    val guards =
        listOf(
            find("vmq1_guard_1"),
            find("vmq1_guard_2"),
            find("vmq1_guard_3"),
            find("vmq1_guard_4"),
            find("vmq1_guard_5"),
            find("vmq1_guard_6"),
            find("vmq1_guard_7"),
            find("vmq1_guard_8"),
            find("vmq1_guard_9"),
            find("vmq1_guard_10"),
        )
}

internal object CotsLocs : LocReferences() {
    /** The bandits' hideout door south of Aubury's (3259,3400). */
    val hideout_door = find("vmq1_bandit_door")
}

internal object CotsObjs : ObjReferences() {
    val scroll = find("coins")
}

internal object CotsVarBits : VarBitReferences() {
    val quest = find("vmq1")
    val guards: List<VarBitType> =
        listOf(
            find("vmq1_guard_1"),
            find("vmq1_guard_2"),
            find("vmq1_guard_3"),
            find("vmq1_guard_4"),
            find("vmq1_guard_5"),
            find("vmq1_guard_6"),
            find("vmq1_guard_7"),
            find("vmq1_guard_8"),
            find("vmq1_guard_9"),
            find("vmq1_guard_10"),
        )

    /** The Varrock Regulus Cento's multinpc var: 0 hides him; the quest's completion shows him (1). */
    val first_travel = find("vmq2_first_travel")
}

internal object CotsTimers : TimerReferences() {
    /** Custom timer (65705): one tick of tailing the bag guard. */
    val tail = find("cots_tail")
}
