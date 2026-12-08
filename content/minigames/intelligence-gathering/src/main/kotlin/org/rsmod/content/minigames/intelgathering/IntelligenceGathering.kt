package org.rsmod.content.minigames.intelgathering

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Intelligence Gathering (OSRS Wiki "Intelligence Gathering"; Transcript:Captain Ginea), kept simple
 * (manager 12-08):
 * - Captain Ginea (Shayzien) names one gang meeting from the Wiki's meeting table, per player.
 * - Arriving there spawns that player's meeting: one gang boss and 4-10 gangsters (Wiki).
 * - The boss always drops intelligence, a gangster 1 in 5; both roll their Wiki drop table
 *   (bones, the rune scimitar pre-roll, the main table; the gem table and clue are left out).
 * - Intelligence handed to Ginea becomes training manuals, one each; the first hand-in completes
 *   Kourend & Kebos Medium "Deliver some intelligence to Captain Ginea."
 * Retryable: asking Ginea again (after a death, say) clears the old gang and sends you back to the
 * same meeting; logging out clears it. Not built: the 30-minute board rotation, shared meetings
 * across players, the five-minute dispersal and the information board.
 */
class IntelligenceGathering
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val collision: CollisionFlagMap,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        if (!isNpcOpBound(GangNpcs.ginea, 1)) onOpNpc1(GangNpcs.ginea) { talk(it.npc) }
        onOpNpcU(GangNpcs.ginea, GangObjs.intelligence) { startDialogue(it.npc) { deliver() } }
        onPlayerTimer(GangTimers.meeting) { checkArrival() }
        onPlayerLogout { GangMeetings.clear(player)?.let(::despawn) }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
    }

    /* Captain Ginea */

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        startDialogue(npc) {
            if (access.invTotal(access.inv, GangObjs.intelligence) > 0) {
                deliver()
                return@startDialogue
            }
            if (vars[GangVarbits.met] == 0) firstTalk() else laterTalk()
        }
    }

    private suspend fun Dialogue.firstTalk() {
        chatNpc(neutral, "I'm busy here. Do you need something?")
        if (choice2("Please tell me about what you're doing.", 1, "You sound busy. I'll be off.", 2) != 1) {
            chatPlayer(neutral, "You sound busy. I'll be off.")
            return
        }
        chatPlayer(quiz, "Please tell me about what you're doing.")
        chatNpc(
            neutral,
            "Gangs. It's the gangs from the slums in the east. Those ruffians are always hatching schemes, " +
                "whether it's smuggling or extortion or even plain street violence.",
        )
        chatNpc(
            neutral,
            "I'm in charge of the investigations unit. Sometimes an informant will let us know when a gang is " +
                "meeting. Then we can send in the troops and get them.",
        )
        if (choice2("Can I help?", 1, "You sound busy. I'll be off.", 2) != 1) {
            chatPlayer(neutral, "You sound busy. I'll be off.")
            return
        }
        chatPlayer(quiz, "Can I help?")
        VarPlayerIntMapSetter.set(player, GangVarbits.met, 1)
        explain(welcome = true)
        if (choice2("Do you know of any meetings now?", 1, "I'll be off.", 2) == 1) meetings() else off()
    }

    private suspend fun Dialogue.laterTalk() {
        chatNpc(neutral, "Hello again. Thanks for offering to help deal with the criminal gangs.")
        when (choice3("Do you know of any meetings now?", 1, "Remind me, what do I do for this?", 2, "I'll be off.", 3)) {
            1 -> meetings()
            2 -> {
                chatPlayer(quiz, "Remind me, what do I do for this?")
                explain(welcome = false)
                if (choice2("Do you know of any meetings now?", 1, "I'll be off.", 2) == 1) meetings() else off()
            }
            else -> off()
        }
    }

    private suspend fun Dialogue.explain(welcome: Boolean) {
        if (welcome) {
            chatNpc(
                happy,
                "That would be very welcome. Information about gang meetings is written on the notice board when " +
                    "it's received. When you see a meeting announced there, go and deal with 'em.",
            )
        } else {
            chatNpc(
                neutral,
                "Gang meeting information is written on the notice board when it's received from the informants. " +
                    "When you see a meeting announced there, go and deal with 'em.",
            )
        }
        chatNpc(neutral, "If they drop any documents, bring them to me for an extra reward.")
    }

    private suspend fun Dialogue.off() {
        chatPlayer(neutral, "I'll be off.")
    }

    private suspend fun Dialogue.meetings() {
        chatPlayer(quiz, "Do you know of any meetings now?")
        // Retry: a meeting already handed out (the player died or left) is set up again, same place.
        val old = GangMeetings.clear(player)
        old?.let(::despawn)
        val index = old?.index ?: random.of(MEETINGS.size)
        GangMeetings.assign(player, index)
        chatNpc(neutral, MEETINGS[index].message)
        chatNpc(neutral, "We believe the meeting is in progress now.")
        access.timer(GangTimers.meeting, CHECK_TICKS)
    }

    private suspend fun Dialogue.deliver() {
        val count = access.invTotal(access.inv, GangObjs.intelligence)
        if (count == 0) {
            chatNpc(neutral, "No thanks, I don't need that.")
            return
        }
        access.invDel(access.inv, GangObjs.intelligence, count = count)
        access.invAddOrDrop(objRepo, GangObjs.manual, count)
        diaries.complete(player, DiaryTask.KourendIntelligence)
        objbox(GangObjs.manual, "Captain Ginea exchanges your $count intelligence documents for training manuals.")
        if (vars[GangVarbits.met] != 0) {
            chatNpc(happy, "Thank you. This will help us track down more gang meetings in future.")
        } else {
            chatNpc(neutral, "I don't remember asking you to help, but... okay, thank you, whoever you are.")
        }
    }

    /* The meeting */

    private fun ProtectedAccess.checkArrival() {
        val meeting = GangMeetings[player]
        if (meeting == null || meeting.npcs.isNotEmpty()) {
            clearTimer(GangTimers.meeting)
            return
        }
        val centre = MEETINGS[meeting.index].coords
        if (coords.level != centre.level || coords.chebyshevDistance(centre) > ARRIVAL_RADIUS) return
        clearTimer(GangTimers.meeting)
        meeting.npcs += spawn(random.pick(GangNpcs.bosses), centre)
        repeat(random.of(GANGSTERS)) { meeting.npcs += spawn(random.pick(GangNpcs.gangsters), centre) }
    }

    private fun spawn(type: NpcType, centre: CoordGrid): Npc {
        val free =
            (0 until SPREAD_TRIES)
                .map { random.of(centre, SPREAD) }
                .firstOrNull { collision[it.x, it.z, it.level] and CollisionFlag.BLOCK_WALK == 0 } ?: centre
        val npc = Npc(npcTypes[type], free)
        npcRepo.add(npc, Int.MAX_VALUE)
        return npc
    }

    private fun despawn(meeting: GangMeetings.Meeting) {
        for (npc in meeting.npcs) if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    private fun killed(npc: Npc, hero: Player) {
        val boss = GangNpcs.bosses.any { it.id == npc.id }
        if (!boss && GangNpcs.gangsters.none { it.id == npc.id }) return
        GangMeetings.forget(npc)
        val at = npc.coords
        drop(hero, at, GangObjs.bones, 1, noted = false)
        if (boss || random.randomBoolean(INTEL_ONE_IN)) drop(hero, at, GangObjs.intelligence, 1, noted = false)
        if (random.randomBoolean(RUNE_SCIMITAR_ONE_IN)) {
            drop(hero, at, GangObjs.rune_scimitar, 1, noted = false)
            return
        }
        val roll = random.of(MAIN_DENOMINATOR)
        var acc = 0
        for (line in MAIN) {
            acc += line.weight
            if (roll < acc) {
                drop(hero, at, GangObjs.byName(line.obj), random.of(line.count), line.noted)
                return
            }
        }
    }

    private fun drop(hero: Player, at: CoordGrid, obj: ObjType, count: Int, noted: Boolean) {
        val type = if (noted) objTypes[obj].certlink.takeIf { it > 0 }?.let { objTypes[it] } ?: obj else obj
        objRepo.add(type, at, constants.lootdrop_duration, hero, count)
    }

    private class Line(val obj: String, val count: IntRange, val weight: Int, val noted: Boolean = false)

    internal class Meeting(val message: String, val coords: CoordGrid)

    internal companion object {
        const val CHECK_TICKS = 2
        const val ARRIVAL_RADIUS = 10
        const val SPREAD = 3
        const val SPREAD_TRIES = 12
        /** Wiki: "Each meeting consists of a single gang boss and 4-10 gangsters." */
        val GANGSTERS = 4..10
        /** Wiki "Gangster" drops: intelligence 1/5 (tertiary), rune scimitar 1/80 (pre-roll). */
        const val INTEL_ONE_IN = 5
        const val RUNE_SCIMITAR_ONE_IN = 80

        /** Wiki "Gangster"/"Gang boss" main table, in 1/1024ths (x/256 lines x4); the rest is nothing. */
        const val MAIN_DENOMINATOR = 1024
        private val MAIN =
            listOf(
                Line("black_chainbody", 1..1, 32),
                Line("black_med_helm", 1..1, 32),
                Line("black_plateskirt", 1..1, 32),
                Line("black_scimitar", 1..1, 44),
                Line("cosmicrune", 30..60, 80),
                Line("unidentified_cadantine", 1..1, 25),
                Line("unidentified_dwarf_weed", 1..1, 25),
                Line("unidentified_kwuarm", 1..1, 31),
                Line("unidentified_lantadyme", 1..1, 19),
                Line("gold_bar", 8..16, 60, noted = true),
                Line("plank_mahogany", 4..8, 80, noted = true),
                Line("plank_oak", 10..20, 160, noted = true),
                Line("plank_teak", 5..10, 120, noted = true),
                Line("coins", 600..800, 120),
                Line("bucket_compost", 40..80, 100, noted = true),
            )

        /**
         * Wiki "Intelligence Gathering" meeting locations (the board's message, the map pin).
         * "Upstairs" meetings are on the first floor (level 1).
         */
        val MEETINGS: List<Meeting> =
            listOf(
                "in Arceuus, in a house south east of the bank." to CoordGrid(1650, 3726, 0),
                "in Arceuus, in the temple crypt." to CoordGrid(1699, 3793, 0),
                "in Arceuus, upstairs in a house south-west of the temple." to CoordGrid(1686, 3765, 1),
                "in Arceuus, upstairs in the pub." to CoordGrid(1688, 3721, 1),
                "in Arceuus, in a house south east of the temple." to CoordGrid(1720, 3765, 0),
                "in Arceuus, upstairs in the general store." to CoordGrid(1721, 3727, 1),
                "in Arceuus, upstairs in the bank." to CoordGrid(1629, 3745, 1),
                "in the Hosidius Marketplace." to CoordGrid(1762, 3593, 0),
                "south of Kourend Castle, in the vegetable field by the Mess." to CoordGrid(1641, 3609, 0),
                "in Hosidius, inside the pub." to CoordGrid(1743, 3616, 0),
                "west of the Tithe Farm." to CoordGrid(1776, 3504, 0),
                "north of the Woodcutting Guild, by the minecart entrance." to CoordGrid(1654, 3549, 0),
                "south of Port Piscarilius, by the minecart entrance." to CoordGrid(1755, 3706, 0),
                "south of Hosidius, in the cabbage patch." to CoordGrid(1752, 3549, 0),
                "in Hosidius, in the cow field." to CoordGrid(1756, 3639, 0),
                "inside the Forthos Ruin." to CoordGrid(1674, 3575, 0),
                "in Lovakengj, in the pub." to CoordGrid(1564, 3758, 0),
                "in Lovakengj, upstairs in a house south east of the church." to CoordGrid(1556, 3785, 1),
                "in Lovakengj, in a house south east of the Blast Mine." to CoordGrid(1517, 3834, 0),
                "in Lovakengj, upstairs in the building north east of the Lovakengj Assembly." to
                    CoordGrid(1510, 3770, 1),
                "in Port Piscarilius, inside the foodhall." to CoordGrid(1840, 3745, 0),
                "in Port Piscarilius, just behind the foodhall." to CoordGrid(1850, 3735, 0),
                "in Port Piscarilius, upstairs in a house west of the general store." to CoordGrid(1794, 3722, 1),
                "in Port Piscarilius, in a house on the western pier." to CoordGrid(1752, 3761, 0),
                "in Port Piscarilius, upstairs in a house north of the general store." to CoordGrid(1805, 3737, 1),
                "in Port Piscarilius, in a house on the south west pier." to CoordGrid(1749, 3732, 0),
                "in the forest south of the Chasm of Fire." to CoordGrid(1428, 3648, 0),
                "in a ruin south of the Giant Pit." to CoordGrid(1436, 3595, 0),
                "in the Shayzia Ruin, north east of our city." to CoordGrid(1586, 3595, 0),
                "at the statue of King Rada outside Kourend Castle." to CoordGrid(1649, 3680, 0),
                "in the Kourend Woodland barbarian camp." to CoordGrid(1581, 3435, 0),
                "inside Kourend Castle, in one of the lesser used north-eastern rooms." to CoordGrid(1617, 3687, 0),
                "in a house in Land's End." to CoordGrid(1503, 3432, 0),
            ).map { (where, at) -> Meeting("We've received reports of a gang meeting $where", at) } +
                Meeting(
                    "We've received reports of a gang infiltrating our own city! They're meeting in the south " +
                        "west corner of the graveyard.",
                    CoordGrid(1484, 3555, 0),
                )
    }
}

/** Each player's meeting (keyed by userId, which survives a relog's new session uid). */
internal object GangMeetings {
    class Meeting(val index: Int, val npcs: MutableList<Npc> = mutableListOf())

    // transient: losing a meeting only means asking Ginea again; the task is a diary bit (persisted).
    private val meetings = mutableMapOf<Long, Meeting>()

    operator fun get(player: Player): Meeting? = meetings[player.userId]

    fun assign(player: Player, index: Int): Meeting = Meeting(index).also { meetings[player.userId] = it }

    fun clear(player: Player): Meeting? = meetings.remove(player.userId)

    fun forget(npc: Npc) {
        for (meeting in meetings.values) meeting.npcs.remove(npc)
    }
}

internal object GangNpcs : NpcReferences() {
    val ginea = find("shayzien_crime_controller")
    val gangsters =
        listOf(find("shayzien_criminal_1"), find("shayzien_criminal_2"), find("shayzien_criminal_3"), find("shayzien_criminal_4"))
    val bosses = listOf(find("shayzien_criminal_boss_1_fighting"), find("shayzien_criminal_boss_2_fighting"))
}

internal object GangObjs : ObjReferences() {
    val intelligence = find("shayzien_gang_intelligence")
    val manual = find("shayzien_crime_reward")
    val bones = find("bones")
    val rune_scimitar = find("rune_scimitar")
    private val main =
        listOf(
            "black_chainbody", "black_med_helm", "black_plateskirt", "black_scimitar", "cosmicrune",
            "unidentified_cadantine", "unidentified_dwarf_weed", "unidentified_kwuarm", "unidentified_lantadyme",
            "gold_bar", "plank_mahogany", "plank_oak", "plank_teak", "coins", "bucket_compost",
        ).associateWith { find(it) }

    fun byName(name: String): ObjType = main.getValue(name)
}

internal object GangVarbits : VarBitReferences() {
    /** Set once the player has offered Ginea their help ("Can I help?"). */
    val met = find("zeah_shayzien_metcrimefighter")
}

internal object GangTimers : TimerReferences() {
    val meeting = find("intel_gathering_meeting")
}
