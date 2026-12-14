package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.WeakHashMap
import org.rsmod.api.config.Constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.hit.modifier.StandardPlayerHitModifier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Lunar Diplomacy dream trial "The race is on!" (OSRS Wiki: Lunar Diplomacy walkthrough and quick
 * guide, "Ethereal Expert", "Hurdle (Lunar Diplomacy)"; transcript sections for the Expert):
 * - Talk to the Ethereal Expert and pick "Ok.": he counts down (the transcript's three race lines)
 *   and races you to the other end of the island. His straight route is on the left, yours is the
 *   curvy one on the right with four hurdles.
 * - Hurdles ("Jump-over"): no level, no xp; a failed jump deals 8 damage and you stay put. Failing
 *   three times loses the race (quick guide). Jumping before talking to him: the Wiki's box.
 * - Reach the end first: "Winning the race", `lunar_skill_prog` 1, back to the centre. He gets
 *   there first: "Losing the race", and you can try again. Talking to him mid-race offers a
 *   restart.
 *
 * The cache's course: the Expert's lane is the blocked column x 1782 (he walks it by script, a tile
 * at a time); the player's lane weaves between x 1785 and 1787 over the hurdles at z 5085, 5091,
 * 5096 and 5101; both end at the open strip from z 5106.
 *
 * Authored (not Wiki): the Expert's pace (two tiles every three ticks: a walking player loses, a
 * running one wins, matching the quick guide's "Turn on run"), the start tiles, the hurdle success
 * rate (Agility roll), the jump timing, the return to the start line after a loss, and
 * `lunar_skill_intro` set while a race is on (Quest Helper's start/do-race split).
 */
@Singleton
class LunarRaceTrial
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val collision: CollisionFlagMap,
    private val launcher: ProtectedAccessLauncher,
) : LunarTrialPart {
    override val trial: LunarHooks.Trial = LunarHooks.Trial.Race
    override val built: Boolean = true

    private lateinit var dream: LunarHooks

    private class Race(val player: Player, val npc: Npc) {
        var ticks = 0
        /** The Expert's tiles walked up his lane. */
        var steps = 0
        var fails = 0
        /** Decided: true won, false lost (the outcome dialogue may still wait on a busy player). */
        var won: Boolean? = null
        var delivered = false

        val expertAt: CoordGrid
            get() = EXPERT_START.translateZ(steps)

        val expertHome: Boolean
            get() = expertAt.z >= FINISH_Z
    }

    // transient: a race only lives while you are on the island (a relog wakes you, and the next
    // dream entry resets the trial).
    private val races = WeakHashMap<Player, Race>()

    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Ethereal Expert" to RaceNpcs.expert)
    }

    private val dialogue: QuestDialogue
        get() = dream.dialogue

    /** "On your marks!", "Get set!", "Go !!!" (the transcript's race lines, said overhead). */
    private val countdown: List<String> by lazy {
        dialogue
            .section("Ethereal Expert during the race")
            .filterIsInstance<QuestDialogue.Node.Line>()
            .map { it.text }
    }

    override fun ScriptContext.bind(dream: LunarHooks) {
        this@LunarRaceTrial.dream = dream
        onNpcOpLabel(npcTypes, RaceNpcs.expert, "Talk-to") { talkExpert(it) }
        onOpLoc1(RaceLocs.hurdle) { jumpHurdle(it.loc) }
        onAiTimer(RaceNpcs.expert) { tick(npc) }
    }

    override suspend fun ProtectedAccess.leaving(): Boolean {
        endRace()
        return true
    }

    override fun ProtectedAccess.reset() {
        endRace()
    }

    private fun ProtectedAccess.endRace() {
        races.remove(player)?.let { expertHome(it.npc) }
        vars[RaceVarBits.skill_intro] = 0
    }

    // --- The Ethereal Expert -------------------------------------------------------------------

    private suspend fun ProtectedAccess.talkExpert(npc: Npc) {
        val race = races[player]
        if (race != null && race.won == null) {
            var again = false
            runQuestSection(
                npc,
                dialogue,
                "Talking to the Ethereal Expert during the race",
                SimpleQuestHooks(options = mapOf("Ok." to { again = true })),
                speakers,
            )
            if (again) startRace(npc)
            return
        }
        if (race != null) return // the outcome is on its way
        var begin = false
        runQuestSection(
            npc,
            dialogue,
            "Talking to the Ethereal Expert",
            SimpleQuestHooks(actions = mapOf("(Race begins.)" to { begin = true })),
            speakers,
        )
        if (begin && !trial.done(this)) startRace(npc)
    }

    private suspend fun ProtectedAccess.startRace(npc: Npc) {
        races.remove(player)
        if (races.values.any { it.npc === npc }) {
            mes("The Ethereal Expert is busy racing someone else.") // Authored (not Wiki).
            return
        }
        vars[RaceVarBits.skill_intro] = 1 // Authored (not Wiki): Quest Helper's "race on" bit.
        npc.aiTimer(0)
        npc.noneMode()
        npc.telejump(collision, EXPERT_START) // Authored (not Wiki): the start tiles.
        telejump(PLAYER_START) // Authored (not Wiki).
        npc.faceSquare(EXPERT_START.translateZ(1))
        faceSquare(PLAYER_START.translateZ(1))
        delay(1)
        for ((i, line) in countdown.withIndex()) {
            npc.say(line)
            if (i < countdown.lastIndex) delay(COUNT_TICKS)
        }
        races[player] = Race(player, npc)
        npc.aiTimer(1)
    }

    /** The Expert's clock, each tick while a race is on: his walk and the finish line. */
    private fun tick(npc: Npc) {
        val race = races.values.firstOrNull { it.npc === npc }
        if (race == null) {
            npc.aiTimer(0)
            return
        }
        val player = race.player
        if (!player.isSlotAssigned || !onCourse(player.coords)) {
            races.remove(player)
            expertHome(npc)
            return
        }
        if (race.won == null) {
            race.ticks++
            // Authored (not Wiki): two tiles every three ticks.
            if (race.ticks % PACE_PAUSE != 0 && !race.expertHome) {
                race.steps++
                if (npc.isSlotAssigned) npc.teleport(collision, race.expertAt)
            }
            race.won =
                when {
                    finished(player.coords) -> true // Authored (not Wiki): a tie goes to you.
                    race.expertHome -> false
                    else -> null
                }
        }
        if (race.won != null) deliver(race)
    }

    /** The outcome dialogue, as soon as the player is free (mid-jump: next tick). */
    private fun deliver(race: Race) {
        if (race.delivered) return
        val won = race.won ?: return
        race.delivered = launcher.launch(race.player) { if (won) winRace(race) else loseRace(race) }
    }

    private suspend fun ProtectedAccess.winRace(race: Race) {
        races.remove(player)
        vars[RaceVarBits.skill_intro] = 0
        vars[DreamVarBits.skill_prog] = 1
        try {
            runQuestSection(race.npc, dialogue, "Winning the race", speakers = speakers)
        } finally {
            expertHome(race.npc)
            with(dream) { finishTrial(trial) }
        }
    }

    private suspend fun ProtectedAccess.loseRace(race: Race) {
        races.remove(player)
        vars[RaceVarBits.skill_intro] = 0
        expertHome(race.npc)
        telejump(PLAYER_START) // Authored (not Wiki): back to the start line to try again.
        runQuestSection(race.npc, dialogue, "Losing the race", speakers = speakers)
    }

    private fun expertHome(npc: Npc) {
        npc.aiTimer(0)
        if (!npc.isSlotAssigned) return
        if (npc.coords != npc.spawnCoords) npc.telejump(collision, npc.spawnCoords)
        npc.defaultMode()
    }

    // --- Hurdles ---------------------------------------------------------------------------------

    private suspend fun ProtectedAccess.jumpHurdle(loc: BoundLocInfo) {
        val race = races[player]
        if (race == null) {
            runQuestSection(
                null,
                dialogue,
                "Trying to jump the hurdle without talking to the Ethereal Expert",
            )
            return
        }
        if (race.won != null) return
        // 3x1 hurdles (rotation 2): the course crosses the middle tile.
        val lane = loc.coords.x + 1
        val hz = loc.coords.z
        val north = player.coords.z < hz
        val dz = if (north) 1 else -1
        val from = CoordGrid(lane, hz - dz, loc.coords.level)
        val dest = CoordGrid(lane, hz + dz, loc.coords.level)
        val dir = if (north) Constants.em_face_north else Constants.em_face_south
        if (player.coords != from) {
            exactMove(player.coords, from, 0, CLIENT_CYCLES_PER_TICK, dir)
            delay(1)
            if (player.coords != from) telejump(from)
        }
        faceSquare(dest)
        // Authored (not Wiki): the success roll (the Wiki only says an Agility boost helps).
        if (statRandom(stats.agility, SUCCESS_LOW, SUCCESS_HIGH, 0)) {
            anim(RaceSeqs.jump)
            exactMove(from, dest, 0, JUMP_TICKS * CLIENT_CYCLES_PER_TICK, dir)
            delay(JUMP_TICKS)
            if (player.coords != dest) telejump(dest)
            return
        }
        anim(RaceSeqs.shock)
        spotanim(RaceSpotanims.shock)
        // Instant: a queued hit waits out the delay below and lands after it.
        takeInstantHit(HitType.Typeless, FAIL_DAMAGE, modifier = StandardPlayerHitModifier)
        delay(JUMP_TICKS)
        race.fails++
        if (race.fails >= MAX_FAILS && race.won == null) {
            race.won = false
            race.delivered = true
            loseRace(race)
        }
    }

    private fun onCourse(c: CoordGrid): Boolean = c.level == 2 && c.x in COURSE_X && c.z in COURSE_Z

    private fun finished(c: CoordGrid): Boolean = c.level == 2 && c.x in COURSE_X && c.z >= FINISH_Z

    private companion object {
        /** The Expert's lane start (he walks north up x 1782). */
        val EXPERT_START = CoordGrid(1782, 5080, 2)
        val PLAYER_START = CoordGrid(1785, 5080, 2)

        /** The open strip at the far end of both routes. */
        const val FINISH_Z = 5106
        val COURSE_X = 1780..1789
        val COURSE_Z = 5077..5109

        const val PACE_PAUSE = 3 // Authored (not Wiki).
        const val COUNT_TICKS = 2 // Authored (not Wiki).
        const val JUMP_TICKS = 2 // Authored (not Wiki).
        const val CLIENT_CYCLES_PER_TICK = 30

        /** Hurdle (Lunar Diplomacy): "Failing to jump over them deals 8 damage." */
        const val FAIL_DAMAGE = 8

        /** Quick guide: "If you fail 3 times you will lose the race." */
        const val MAX_FAILS = 3

        const val SUCCESS_LOW = 128 // Authored (not Wiki).
        const val SUCCESS_HIGH = 300 // Authored (not Wiki).
    }
}

internal object RaceNpcs : NpcReferences() {
    val expert = find("lunar_moon_dream_power_game_man")
}

internal object RaceLocs : LocReferences() {
    val hurdle = find("lunar_dream_hurdles")
}

internal object RaceSeqs : SeqReferences() {
    val jump = find("quest_lunar_dreamland_jump_hurdle")
    val shock = find("quest_lunar_dreamland_jump_hurdle_shock")
}

internal object RaceSpotanims : SpotanimReferences() {
    val shock = find("quest_lunar_dreamland_hurdle_shock_spotanim")
}

internal object RaceVarBits : VarBitReferences() {
    val skill_intro = find("lunar_skill_intro")
}
