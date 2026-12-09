package org.rsmod.content.quests.tearsofguthix

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDate
import java.time.ZoneOffset
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.ui.ifCloseOverlay
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.pandemonium.Pandemonium.Companion.PANDEMONIUM
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Tears of Guthix minigame (OSRS Wiki "Tears of Guthix (minigame)"), bound by [TearsOfGuthix].
 * - Juna lets you in once every 7 days (from the UTC day of the last visit, saved in the server
 *   varp `tog_last_play`), with empty hands.
 * - The cave's 9 weeping walls (found on the map at first use) each show blue, green or no tears;
 *   3 blue and 3 green streams move every 16 ticks. "Collect-from" a wall and stay put: each tick
 *   at a blue stream adds a tear, at a green one takes one away.
 * - You get one tick per quest point; then you drink: the tears give xp in your lowest skill
 *   (ties by the game's skill order; Runecraft / Herblore / Sailing only once unlocked), each worth
 *   min(60, 10 + floor(xp / 27) / 10).
 *
 * Simplified: all six streams move together (the Wiki's staggered per-world sequence is not
 * modelled); there is no "100,000 xp or 1 quest point since last time" rule; Juna gives no bowl
 * to hold (the collect animation still plays); Construction counts as unlocked; a logout in the
 * cave drinks the tears then and sends you back out at the next login.
 */
@Singleton
class TearsMinigame
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val launcher: ProtectedAccessLauncher,
    private val eventBus: EventBus,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) {
    private class Wall(val coords: CoordGrid, val stand: CoordGrid, val tears: LocInfo?, val left: Boolean)

    private class Run(
        val exit: CoordGrid,
        var remaining: Int,
        /** A quest's own collection (Death to the Dorgeshuun): no xp, no weekly lockout. */
        val goal: Int = 0,
        val onGoal: (suspend ProtectedAccess.() -> Unit)? = null,
    ) {
        var tears = 0
        var wall = -1
        var stand: CoordGrid? = null
    }

    /** Players in the cave, by uid. */
    private val runs = HashMap<Int, Run>()

    /** Players logged out in the cave, to be sent back out once logged in again. */
    private val ejects = HashSet<Int>()

    private var walls: List<Wall>? = null
    private var diagTicks = 0
    /** Per wall: 0 no tears, [BLUE] or [GREEN]. */
    private var streams = IntArray(0)
    private var nextMove = 0

    fun ScriptContext.bindMinigame() {
        val wall = TogLocs.weeping_wall
        val op = locTypes[wall].op.indexOfFirst { it.equals("Collect-from", ignoreCase = true) } + 1
        if (op != 0 && !isLocOpBound(wall, op)) {
            onLocOpLabel(locTypes, wall, "Collect-from") { togCollect(it) }
        }
        onPlayerSoftTimer(TogTimers.collect) { player.togTick() }
        onPlayerLogout { player.togLogout() }
        onPlayerLogin {
            if (player.vars[TogVarps.in_cave] != 0) {
                ejects += player.uid.packed
                player.softTimer(TogTimers.collect, 1)
            }
        }
    }

    fun isCollecting(player: Player): Boolean = player.uid.packed in runs

    /** Collecting for a quest ([startQuestRun]) rather than the weekly game. */
    fun isQuestRun(player: Player): Boolean = (runs[player.uid.packed]?.goal ?: 0) > 0

    /**
     * Into the cave for a quest's [goal] blue tears (Wiki, Death to the Dorgeshuun: "This provides
     * no experience and does NOT count for your weekly Tears of Guthix game."). [onGoal] runs once
     * the goal is reached, back by Juna.
     */
    fun startQuestRun(access: ProtectedAccess, goal: Int, onGoal: suspend ProtectedAccess.() -> Unit) {
        val player = access.player
        val walls = walls()
        if (walls.isEmpty()) {
            player.mes("The tears are not flowing right now.") // Authored: no walls found on the map.
            return
        }
        val key = player.uid.packed
        if (key in runs) return
        // Authored: the Wiki gives the quest run no time limit; the countdown just shows the cap.
        runs[key] = Run(player.coords, COUNTDOWN_MAX, goal, onGoal)
        VarPlayerIntMapSetter.set(player, TogVarps.in_cave, 1)
        VarPlayerIntMapSetter.set(player, TogVarBits.collecting, 1)
        VarPlayerIntMapSetter.set(player, TogVarBits.tears, 0)
        VarPlayerIntMapSetter.set(player, TogVarBits.countdown, COUNTDOWN_MAX)
        access.ifOpenOverlay(TogInterfaces.sidepanel, components.toplevel_target_overlay_hud)
        player.softTimer(TogTimers.collect, 1)
        val entry = walls.minBy { it.stand.chebyshevDistance(player.coords) }
        access.telejump(entry.stand)
    }

    fun handsBusy(player: Player): Boolean =
        player.worn[Wearpos.RightHand.slot] != null || player.worn[Wearpos.LeftHand.slot] != null

    /** Days until Juna lets [player] in again (0: now). */
    fun daysLeft(player: Player): Int {
        val last = player.vars[TogVarps.last_play]
        if (last == 0) return 0
        return (last + LOCKOUT_DAYS - today()).coerceAtLeast(0)
    }

    fun start(access: ProtectedAccess) {
        val player = access.player
        val walls = walls()
        if (walls.isEmpty()) {
            player.mes("The tears are not flowing right now.") // Authored: no walls found on the map.
            return
        }
        val key = player.uid.packed
        if (key in runs) return
        val ticks = player.questPoints.coerceAtLeast(1)
        runs[key] = Run(player.coords, ticks)
        VarPlayerIntMapSetter.set(player, TogVarps.last_play, today())
        VarPlayerIntMapSetter.set(player, TogVarps.in_cave, 1)
        VarPlayerIntMapSetter.set(player, TogVarBits.collecting, 1)
        VarPlayerIntMapSetter.set(player, TogVarBits.tears, 0)
        VarPlayerIntMapSetter.set(player, TogVarBits.countdown, ticks.coerceAtMost(COUNTDOWN_MAX))
        access.ifOpenOverlay(TogInterfaces.sidepanel, components.toplevel_target_overlay_hud)
        player.softTimer(TogTimers.collect, 1)
        // In by the wall nearest Juna.
        val entry = walls.minBy { it.stand.chebyshevDistance(player.coords) }
        access.telejump(entry.stand)
    }

    /** Juna's "I want to get out now.": drink what you have and leave. */
    suspend fun leaveEarly(access: ProtectedAccess) {
        val player = access.player
        val run = runs[player.uid.packed] ?: return
        player.togEndRun()
        VarPlayerIntMapSetter.set(player, TogVarps.in_cave, 0)
        access.anim(TogSeqs.drink)
        access.delay(2)
        access.telejump(run.exit)
        if (run.goal == 0) player.togDrink(run.tears) else VarPlayerIntMapSetter.set(player, TogVarBits.tears, 0)
    }

    private fun ProtectedAccess.togCollect(loc: BoundLocInfo) {
        val run = runs[player.uid.packed]
        val all = walls()
        val index = all.indexOfFirst { it.coords == loc.coords }
        player.mes("DIAG collect run=${run != null} goal=${run?.goal} loc=${loc.coords.x},${loc.coords.z} idx=$index walls=${all.size} at=${player.coords.x},${player.coords.z} list=${all.joinToString("|") { "${it.coords.x},${it.coords.z}" }}")
        if (run == null) return
        if (index < 0) return
        run.wall = index
        run.stand = player.coords
        anim(TogSeqs.lean_forward)
    }

    private fun Player.togTick() {
        val key = uid.packed
        val run = runs[key]
        if (run == null) {
            clearSoftTimer(TogTimers.collect)
            if (ejects.remove(key)) togEject()
            return
        }
        moveStreams(currentMapClock)
        val stand = run.stand
        if (diagTicks < 30) {
            diagTicks++
            mes("DIAG tick wall=${run.wall} stand=${stand?.x},${stand?.z} at=${coords.x},${coords.z} colour=${streams.getOrElse(run.wall) { -9 }} allBlue=${TearsMinigameTesting.allBlue} tears=${run.tears}/${run.goal} rem=${run.remaining} inCave=${vars[TogVarps.in_cave]}")
        }
        if (run.wall >= 0 && stand != null && coords == stand) {
            when (streams.getOrElse(run.wall) { 0 }) {
                BLUE -> run.tears++
                GREEN -> run.tears = (run.tears - 1).coerceAtLeast(0)
            }
            VarPlayerIntMapSetter.set(this, TogVarBits.tears, run.tears.coerceAtMost(TEARS_MAX))
            if (run.goal > 0 && run.tears >= run.goal) {
                togReachGoal(run)
                return
            }
        } else {
            run.wall = -1
            run.stand = null
        }
        run.remaining--
        VarPlayerIntMapSetter.set(this, TogVarBits.countdown, run.remaining.coerceIn(0, COUNTDOWN_MAX))
        if (run.remaining <= 0) togFinish(run)
    }

    @OptIn(InternalApi::class)
    private fun Player.togFinish(run: Run) {
        togEndRun()
        VarPlayerIntMapSetter.set(this, TogVarps.in_cave, 0)
        val tears = if (run.goal == 0) run.tears else 0
        launcher.launchLenient(this) {
            anim(TogSeqs.drink)
            delay(2)
            telejump(run.exit)
            player.togDrink(tears)
        }
    }

    @OptIn(InternalApi::class)
    private fun Player.togReachGoal(run: Run) {
        mes("DIAG reachGoal tears=${run.tears} onGoal=${run.onGoal != null}")
        togEndRun()
        VarPlayerIntMapSetter.set(this, TogVarps.in_cave, 0)
        VarPlayerIntMapSetter.set(this, TogVarBits.tears, 0)
        val onGoal = run.onGoal
        launcher.launchLenient(this) {
            telejump(run.exit)
            onGoal?.invoke(this)
        }
    }

    private fun Player.togLogout() {
        val run = runs[uid.packed] ?: return
        togEndRun()
        if (run.goal == 0) togDrink(run.tears)
    }

    private fun Player.togEndRun() {
        runs.remove(uid.packed)
        clearSoftTimer(TogTimers.collect)
        ifCloseOverlay(TogInterfaces.sidepanel, eventBus)
        VarPlayerIntMapSetter.set(this, TogVarBits.collecting, 0)
        VarPlayerIntMapSetter.set(this, TogVarBits.countdown, 0)
    }

    @OptIn(InternalApi::class)
    private fun Player.togEject() {
        VarPlayerIntMapSetter.set(this, TogVarps.in_cave, 0)
        VarPlayerIntMapSetter.set(this, TogVarBits.collecting, 0)
        launcher.launchLenient(this) { telejump(JUNA_SIDE) }
    }

    /** The xp for [tears] in the lowest eligible skill (Wiki formula and messages). */
    private fun Player.togDrink(tears: Int) {
        VarPlayerIntMapSetter.set(this, TogVarBits.tears, 0)
        if (tears <= 0) return
        // Lumbridge & Draynor Hard: "Collect at least 100 Tears of Guthix in one visit."
        if (tears >= LUMBRIDGE_HARD_TEARS) diaries.complete(this, DiaryTask.LumbTearsOfGuthix)
        val eligible =
            SKILL_ORDER.filter { (stat, _) ->
                when (stat) {
                    stats.runecrafting -> isQuestComplete(RUNE_MYSTERIES)
                    stats.herblore -> isQuestComplete(DRUIDIC_RITUAL)
                    stats.sailing -> isQuestComplete(PANDEMONIUM)
                    else -> true
                }
            }
        val (stat, message) = eligible.minBy { statMap.getFineXP(it.first) }
        val xp = statMap.getXP(stat)
        val perTear = minOf(MAX_XP_PER_TEAR, 10.0 + (xp / 27) / 10.0)
        statAdvance(stat, tears * perTear * xpMods.get(this, stat))
        mes(message)
    }

    /** Every [STREAM_TICKS], 3 blue and 3 green streams move to random walls. */
    private fun moveStreams(clock: Int) {
        val walls = walls()
        if (walls.isEmpty() || clock < nextMove) return
        nextMove = clock + STREAM_TICKS
        val order = walls.indices.shuffled()
        streams = IntArray(walls.size)
        if (TearsMinigameTesting.allBlue) {
            streams.fill(BLUE)
            return
        }
        for ((n, index) in order.withIndex()) {
            streams[index] =
                when {
                    n < STREAMS -> BLUE
                    n < STREAMS * 2 -> GREEN
                    else -> 0
                }
        }
        for ((index, wall) in walls.withIndex()) {
            val tears = wall.tears ?: continue
            val into =
                when (streams[index]) {
                    BLUE -> if (wall.left) TogLocs.tears_good_l else TogLocs.tears_good_r
                    GREEN -> if (wall.left) TogLocs.tears_bad_l else TogLocs.tears_bad_r
                    else -> continue
                }
            // Reverts to the dry wall just before the next move.
            locRepo.change(tears, into, STREAM_TICKS - 1)
        }
    }

    /** The cave's weeping walls and their tears locs, from the map (first use). */
    private fun walls(): List<Wall> {
        walls?.let { return it }
        val found = ArrayList<LocInfo>()
        for (x in CAVE_MIN_X..CAVE_MAX_X step ZONE) {
            for (z in CAVE_MIN_Z..CAVE_MAX_Z step ZONE) {
                found += locRepo.findAll(ZoneKey.from(CoordGrid(x, z, CAVE_LEVEL)))
            }
        }
        val wallId = TogLocs.weeping_wall.id
        val rightId = TogLocs.tears_off_r.id
        val leftId = TogLocs.tears_off_l.id
        val dry = found.filter { it.id == rightId || it.id == leftId }
        val result =
            found
                .filter { it.id == wallId }
                .distinctBy { it.coords }
                .map { loc ->
                    val tears = dry.filter { it.coords.chebyshevDistance(loc.coords) <= 1 }.minByOrNull {
                        it.coords.chebyshevDistance(loc.coords)
                    }
                    Wall(loc.coords, standTile(loc), tears, tears?.id == leftId)
                }
        // Cached only once found (an empty scan is retried next time).
        if (result.isNotEmpty()) {
            walls = result
            streams = IntArray(result.size)
        }
        return result
    }

    /** `forceapproach=west`, turned with the loc. */
    private fun standTile(loc: LocInfo): CoordGrid =
        when (loc.angleId and 3) {
            0 -> loc.coords.translate(-1, 0)
            1 -> loc.coords.translate(0, 1)
            2 -> loc.coords.translate(1, 0)
            else -> loc.coords.translate(0, -1)
        }

    private fun today(): Int = LocalDate.now(ZoneOffset.UTC).toEpochDay().toInt()

    private companion object {
        const val LOCKOUT_DAYS = 7
        const val STREAM_TICKS = 16
        const val STREAMS = 3
        const val BLUE = 1
        const val GREEN = 2
        const val MAX_XP_PER_TEAR = 60.0
        /** `tog_tears_collected` is 9 bits, `tog_countdown` 10. */
        const val TEARS_MAX = 511
        const val LUMBRIDGE_HARD_TEARS = 100
        const val COUNTDOWN_MAX = 1023

        /* The minigame's map area (Wiki map 3257,9517 level 2). */
        const val CAVE_MIN_X = 3240
        const val CAVE_MAX_X = 3279
        const val CAVE_MIN_Z = 9496
        const val CAVE_MAX_Z = 9543
        const val CAVE_LEVEL = 2
        const val ZONE = 8

        /** Juna's side of the chasm rocks (Shortest Path transport 6673), for a logout in the cave. */
        val JUNA_SIDE = CoordGrid(3241, 9524, 2)

        /** Wiki skill order for ties, with the xp messages. */
        val SKILL_ORDER: List<Pair<StatType, String>> by lazy {
            listOf(
                stats.attack to "You feel a brief surge of aggression!",
                stats.strength to "Your muscles bulge!",
                stats.ranged to "Your aim improves.",
                stats.magic to "You feel magical power coursing through your body.",
                stats.defence to "You feel very defensive!",
                stats.hitpoints to "You feel more healthy.",
                stats.prayer to "You suddenly feel very close to the gods.",
                stats.agility to "You feel very nimble.",
                stats.herblore to "You gain a deep understanding of all kinds of strange plants.",
                stats.thieving to "You feel your respect for others' property slipping away.",
                stats.crafting to "Your fingers feel nimble and suited to delicate work.",
                stats.runecrafting to "You gain a deep understanding of runes.",
                stats.mining to "You gain a deep understanding of the stones of the earth.",
                stats.smithing to "You gain a deep understanding of metal.",
                stats.fishing to "You gain a deep understanding of the creatures of the sea.",
                stats.cooking to "You have a brief urge to cook some food.",
                stats.firemaking to "You have a brief urge to set light to something!",
                stats.woodcutting to "You gain a deep understanding of the trees in the forest.",
                stats.fletching to "You gain a deep understanding of wooden sticks.",
                stats.slayer to "You gain a deep understanding of many strange creatures.",
                stats.farming to "You gain a deep understanding of the cycles of nature.",
                stats.construction to "You feel homesick.",
                stats.hunter to "You briefly experience the joy of the hunt.",
                stats.sailing to "You gain a deep understanding of navigating the sea.",
            )
        }
    }
}

/**
 * Test-only: every wall runs blue (the streams' shuffle isn't the game random, so a playthrough
 * can't pin it). False outside tests.
 */
public object TearsMinigameTesting {
    @Volatile public var allBlue: Boolean = false
}
