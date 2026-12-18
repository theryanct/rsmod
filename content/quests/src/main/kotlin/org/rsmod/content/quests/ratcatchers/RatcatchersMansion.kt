package org.rsmod.content.quests.ratcatchers

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueue
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.pets.PetHooks
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.RATCATCHERS
import org.rsmod.content.quests.thefeud.TheFeud.Companion.THE_FEUD
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Ratcatchers part 2: Jimmy Dazzler's mansion (OSRS Wiki "Ratcatchers" walkthrough, "Guard
 * (Ratcatchers)", "Ratcatchers Mansion"; Quest Helper RatCatchers stages 25-35).
 *
 * - The directions (read in Ardougne, with a kitten or cat) take you to the mansion's front garden.
 * - Guards patrol the grounds and the upper floor; one that sees you ("vision 6 tiles in any
 *   direction", in line of sight; the cat is ignored) or a party guest sends you to the last
 *   checkpoint: the entrance, north of the trellis once you have climbed it, or the balcony at the
 *   top of the trellis while upstairs. Caught rats stay caught. With The Feud complete, Ali
 *   Morrisane only winks.
 * - The patrols stop at the Wiki walkthrough maps' numbered tiles (read off the three images,
 *   about a tile out) and retrace their steps; the north-west garden guard jumps from his 7th stop
 *   back to his 5th, as the Wiki notes. East guards mirror the west ones. No guards below the
 *   ladder.
 * - Six party rats (per-player multinpcs, vc_raton_off1-6): one in the north-west room upstairs,
 *   two in the south-east room upstairs, three below the ladder. The cat's Chase catches them at the
 *   quest's raised rates (kitten 40%, cat 75%); the sixth ends the task (stage 35).
 * - The garden gate asks to leave; reading the directions here says so.
 *
 * Not built: the tree-chop warning.
 */
class RatcatchersMansion
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val npcRepo: NpcRepository,
    private val collision: CollisionFlagMap,
    private val rayCast: RayCastValidator,
    private val random: GameRandom,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Ratcatchers::class.java, "ratcatchers") }

    /** A guard walking its Wiki stops; [jump] = from stop index to stop index (teleports). */
    private class Patrol(
        val npc: Npc,
        val stops: List<CoordGrid>,
        var index: Int,
        val jump: Pair<Int, Int>? = null,
    ) {
        var forward = true
        var wait = 0
        var walking = 0
    }

    private class Visit {
        val patrols = ArrayList<Patrol>()
        val statics = ArrayList<Npc>()
        val rats = ArrayList<Npc>()
        /** The trellis climbed (its x), once climbed: sets the outside and balcony checkpoints. */
        var trellisX = -1
        var spottedBy: NpcType? = null
        var winked = false
    }

    // transient: the mansion visit; logout ends it and login inside the grounds resumes it.
    private val visits = WeakHashMap<Player, Visit>()

    override fun ScriptContext.startup() {
        onOpHeld1(RcmObjs.directions) { readDirections() }
        onLocOpLabel(locTypes, RcmLocs.trellis_base, "Climb-up") { climbTrellis(it.coords.x) }
        onLocOpLabel(locTypes, RcmLocs.trellis_top, "Climb-down") { climbDownTrellis(it.coords.x) }
        onLocOpLabel(locTypes, RcmLocs.gate, "Open") { leaveGate() }
        onPlayerSoftTimer(RcmTimers.tick) { player.mansionTick() }
        onPlayerQueue(RcmQueues.spotted) { spotted() }
        onPlayerLogout { player.endVisit() }
        onPlayerLogin {
            if (!inGrounds(player.coords) || player.questState(RATCATCHERS) !in DIRECTED until DONE) return@onPlayerLogin
            player.startVisit()
            // Upstairs means the trellis was climbed: its balcony stays the checkpoint (a relog
            // mid-run must not send a spotted player back to the entrance).
            if (player.coords.level > 0) visits[player]?.trellisX = player.coords.x
        }
        PetHooks.verminFinders["ratcatchers_mansion"] = { access, cat -> access.partyRat(cat) }
    }

    /* The directions */

    private suspend fun ProtectedAccess.readDirections() {
        if (inGrounds(player.coords)) {
            runQuestSection(null, dialogue, "Reading the directions while at the mansion")
            return
        }
        val state = player.questState(RATCATCHERS)
        var go = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is within Ardougne:" to { inArdougne(player.coords) },
                        "If the player is not within Ardougne:" to { !inArdougne(player.coords) },
                        "If the player doesn't have a grown cat with them:" to { !Ratcatchers.hasQuestCat(player) },
                        "If the player has not yet cleared the manor of rats:" to {
                            Ratcatchers.hasQuestCat(player) && state < DONE
                        },
                        "If the player has cleared the manor of rats and informed Jimmy Dazzler:" to {
                            Ratcatchers.hasQuestCat(player) && state > DONE
                        },
                    ),
                actions = mapOf("The player gets transported to the manor." to { go = true }),
            )
        runQuestSection(null, dialogue, "Reading the scroll", hooks)
        if (!go) return
        telejump(ENTRY)
        player.startVisit()
    }

    /* Climbing */

    private fun ProtectedAccess.climbTrellis(x: Int) {
        val state = player.questState(RATCATCHERS)
        if (state < DIRECTED) {
            mes("Nothing interesting happens.") // wrong state: the default reply
            return
        }
        if (state == DIRECTED) player.setQuestState(RATCATCHERS, CATCHING)
        visits[player]?.trellisX = x
        anim(RcmSeqs.climb)
        telejump(CoordGrid(x, TRELLIS_TOP_Z, 1))
    }

    private fun ProtectedAccess.climbDownTrellis(x: Int) {
        anim(RcmSeqs.climb)
        telejump(CoordGrid(x, TRELLIS_OUTSIDE_Z, 0))
    }

    private suspend fun ProtectedAccess.leaveGate() {
        var leave = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes, let's get out of here!" to { leave = true }))
        runQuestSection(null, dialogue, "Leaving through the gates", hooks)
        if (!leave) return
        player.endVisit()
        telejump(OUTSIDE_JIMMY)
    }

    /* The visit: guards, statics, rats */

    private fun Player.startVisit() {
        endVisit()
        val visit = Visit()
        for (guard in GUARDS) {
            val stops = guard.stops
            val npc = spawn(guard.type(), stops[guard.start])
            visit.patrols += Patrol(npc, stops, guard.start, guard.jump)
        }
        visit.statics += spawn(RcmNpcs.chiefguard, CHIEF_GUARD)
        for ((i, at) in RAT_SPOTS.withIndex()) visit.rats += spawn(RcmNpcs.party_rats[i], at)
        visits[this] = visit
        softTimer(RcmTimers.tick, 1)
    }

    private fun spawn(type: NpcType, at: CoordGrid): Npc {
        val npc = Npc(npcTypes[type], at).apply { mode = NpcMode.None }
        npcRepo.add(npc, VISIT_TICKS)
        return npc
    }

    private fun Player.endVisit() {
        val visit = visits.remove(this) ?: return
        clearSoftTimer(RcmTimers.tick)
        for (npc in visit.patrols.map { it.npc } + visit.statics + visit.rats) {
            if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
        }
    }

    private fun Player.mansionTick() {
        val visit = visits[this] ?: return clearSoftTimer(RcmTimers.tick)
        if (!inGrounds(coords)) {
            endVisit()
            return
        }
        for (patrol in visit.patrols) patrol.step()
        if (visit.spottedBy != null) return
        val watcher = watcher(visit)
        if (watcher == null) {
            visit.winked = false
            return
        }
        if (watcher.type.id == npcTypes[RcmNpcs.ali].id && isQuestComplete(THE_FEUD)) {
            if (!visit.winked) {
                visit.winked = true
                visit.spottedBy = watcher.type
                strongQueue(RcmQueues.spotted, 1)
            }
            return
        }
        visit.spottedBy = watcher.type
        strongQueue(RcmQueues.spotted, 1)
    }

    private fun Patrol.step() {
        if (!npc.isSlotAssigned) return
        if (random.of(AMBIENT_ODDS) == 0) npc.say(AMBIENT[random.of(AMBIENT.size)])
        val target = stops[index]
        if (npc.coords != target) {
            // Stuck on a door or another npc: put him on his stop (the patrol keeps its rhythm).
            if (++walking > STUCK_TICKS) npc.telejump(collision, target) else npc.walk(target)
            return
        }
        walking = 0
        if (wait++ < STOP_TICKS) return
        wait = 0
        val jump = jump
        if (forward && jump != null && index == jump.first) {
            index = jump.second
            forward = false
            npc.telejump(collision, stops[index])
            return
        }
        if (forward && index == stops.lastIndex) forward = false
        if (!forward && index == 0) forward = true
        index += if (forward) 1 else -1
        npc.walk(stops[index])
    }

    /** The first guard, static guard or party guest who can see [this] player, if any. */
    private fun Player.watcher(visit: Visit): Npc? {
        val here = coords
        val near = sequence {
            yieldAll(visit.patrols.map { it.npc })
            yieldAll(visit.statics)
            for (dx in -1..1) for (dz in -1..1) {
                val zone = ZoneKey.from(CoordGrid(here.x + dx * 8, here.z + dz * 8, here.level))
                yieldAll(npcRepo.findAll(zone).filter { it.type.id in worldWatchers })
            }
        }
        return near.firstOrNull { npc ->
            npc.isSlotAssigned &&
                npc.coords.level == here.level &&
                npc.coords.chebyshevDistance(here) <= SIGHT &&
                (npc.coords == here || rayCast.hasLineOfSight(npc.coords, here, extraFlag = CollisionFlag.BLOCK_PLAYERS))
        }
    }

    private val worldWatchers: Set<Int> by lazy {
        (RcmNpcs.guests + RcmNpcs.staticguard).map { npcTypes[it].id }.toSet()
    }

    private suspend fun ProtectedAccess.spotted() {
        val visit = visits[player] ?: return
        val by = visit.spottedBy ?: return
        try {
            if (by.id == npcTypes[RcmNpcs.ali].id && player.isQuestComplete(THE_FEUD)) {
                runQuestSection(null, dialogue, "Spotted by Ali Morrisane if The Feud has been completed")
                return
            }
            telejump(checkpoint(visit))
            val guard = by.id in guardTypeIds
            val section = if (guard) "Spotted by a guard" else "Spotted by a party attendees"
            runQuestSection(null, dialogue, section, speakers = mapOf("Guard" to by, "Guest" to by))
        } finally {
            visit.spottedBy = null
        }
    }

    private val guardTypeIds: Set<Int> by lazy {
        (RcmNpcs.guards + RcmNpcs.chiefguard + RcmNpcs.staticguard).map { npcTypes[it].id }.toSet()
    }

    private fun ProtectedAccess.checkpoint(visit: Visit): CoordGrid {
        val x = visit.trellisX
        return when {
            x < 0 -> ENTRY
            player.coords.level > 0 -> CoordGrid(x, TRELLIS_TOP_Z, 1)
            else -> CoordGrid(x, TRELLIS_OUTSIDE_Z, 0)
        }
    }

    /* The party rats */

    private fun ProtectedAccess.partyRat(cat: Npc): PetHooks.Vermin? {
        if (player.questState(RATCATCHERS) != CATCHING) return null
        val visit = visits[player] ?: return null
        val index =
            visit.rats.indices
                .filter { vars[RcmVarBits.rats_off[it]] == 0 }
                .filter { visit.rats[it].isSlotAssigned && visit.rats[it].coords.level == cat.coords.level }
                .filter { visit.rats[it].coords.chebyshevDistance(cat.coords) <= RAT_RANGE }
                .minByOrNull { visit.rats[it].coords.chebyshevDistance(cat.coords) } ?: return null
        val rat = visit.rats[index]
        return PetHooks.Vermin(rat, { kitten -> if (kitten) KITTEN_PERCENT else CAT_PERCENT }) { access ->
            with(access) { caught(index, rat) }
        }
    }

    private suspend fun ProtectedAccess.caught(index: Int, rat: Npc) {
        vars[RcmVarBits.rats_off[index]] = 1
        for (listener in PetHooks.ratCaught.values) listener(this, rat)
        if (RcmVarBits.rats_off.any { vars[it] == 0 }) return
        player.setQuestState(RATCATCHERS, DONE)
        val speakers = buildMap<String, NpcType> { PetHooks.follower(player)?.let { put("Cat", it.type) } }
        runQuestSection(null, dialogue, "After catching the final rat", speakers = speakers)
    }

    private class Guard(val type: () -> NpcType, val stops: List<CoordGrid>, val start: Int, val jump: Pair<Int, Int>? = null)

    companion object {
        const val DIRECTED = 25
        const val CATCHING = 30
        const val DONE = 35

        const val SIGHT = 6
        const val STOP_TICKS = 3
        const val STUCK_TICKS = 25
        const val AMBIENT_ODDS = 60
        const val RAT_RANGE = 8
        const val KITTEN_PERCENT = 40
        const val CAT_PERCENT = 75
        const val VISIT_TICKS = 100_000
        const val TRELLIS_TOP_Z = 5104
        const val TRELLIS_OUTSIDE_Z = 5106

        /** Wiki walkthrough Part 1 tile A (Quest Helper's path start). */
        val ENTRY = CoordGrid(2847, 5066, 0)
        /** Authored: beside Jimmy Dazzler's house (the gate's destination isn't documented). */
        val OUTSIDE_JIMMY = CoordGrid(2562, 3318, 0)
        /** Wiki "Guard (Ratcatchers)" map pin (the other front-door guard is a world spawn). */
        val CHIEF_GUARD = CoordGrid(2846, 5087, 0)

        /** QH: rat 1 upstairs north-west, 2-3 upstairs south-east, 4-6 below the ladder. */
        val RAT_SPOTS =
            listOf(
                CoordGrid(2835, 5098, 1),
                CoordGrid(2858, 5092, 1),
                CoordGrid(2860, 5090, 1),
                CoordGrid(2859, 5090, 0),
                CoordGrid(2860, 5089, 0),
                CoordGrid(2861, 5096, 0),
            )

        private fun stops(level: Int, vararg xz: Int): List<CoordGrid> =
            xz.toList().chunked(2).map { (x, z) -> CoordGrid(x, z, level) }

        /** East guards mirror the west ones about the mansion's middle (Wiki spawn pins). */
        private fun mirror(stops: List<CoordGrid>): List<CoordGrid> = stops.map { CoordGrid(MIRROR_X - it.x, it.z, it.level) }

        private const val MIRROR_X = 5695

        private val WEST_FRONT = stops(0, 2840, 5074, 2840, 5067, 2828, 5067)
        private val WEST_MID = stops(0, 2840, 5076, 2839, 5081)
        private val WEST_BACK = stops(0, 2828, 5093, 2826, 5101, 2823, 5099)
        private val WEST_FULLBACK =
            stops(0, 2843, 5108, 2836, 5108, 2836, 5106, 2829, 5106, 2829, 5103, 2823, 5097, 2824, 5097)
        private val INSIDE_WEST = stops(1, 2847, 5101, 2847, 5098, 2841, 5098, 2841, 5095, 2844, 5095, 2844, 5090, 2847, 5090)
        private val INSIDE_EAST = stops(1, 2848, 5101, 2848, 5098, 2854, 5098, 2854, 5095, 2851, 5095, 2851, 5090, 2848, 5090)

        private val GUARDS by lazy {
            val n = RcmNpcs
            listOf(
                Guard({ n.left_front }, WEST_FRONT, 1),
                Guard({ n.left_mid }, WEST_MID, 0),
                Guard({ n.left_back }, WEST_BACK, 1),
                Guard({ n.left_fullback }, WEST_FULLBACK, 2, jump = 6 to 4),
                Guard({ n.right_front }, mirror(WEST_FRONT), 1),
                Guard({ n.right_mid }, mirror(WEST_MID), 0),
                Guard({ n.right_back }, mirror(WEST_BACK), 1),
                Guard({ n.right_fullback }, mirror(WEST_FULLBACK), 2, jump = 6 to 4),
                Guard({ n.left_inside }, INSIDE_WEST, 0),
                Guard({ n.right_inside }, INSIDE_EAST, 0),
            )
        }

        /** Quest Helper's mansionGrounds zone (every level). */
        fun inGrounds(c: CoordGrid): Boolean = c.x in 2821..2874 && c.z in 5061..5120

        /** East and West Ardougne (Jimmy: "These directions are from Ardougne"). */
        fun inArdougne(c: CoordGrid): Boolean = c.level == 0 && c.x in 2400..2700 && c.z in 3250..3350

        private val AMBIENT =
            listOf(
                "*Whistles*",
                "At least I'm not guarding the market.",
                "10 green bottles... or was it 9 green bottles?",
                "99 green bottles...",
                "508 green bottles...",
                "Why me?",
                "Fun party...",
                "I need a new job.",
                "I'd kill for a kebab.",
                "Can't wait for the weekend.",
                "I'm hungry.",
                "Where's that relief guard?",
                "I wonder if Ali Morissane is hiring?",
                "These night shifts just go on and on.",
                "I'm so bored...",
            )
    }
}

internal object RcmNpcs : NpcReferences() {
    val staticguard = find("ratcatcher_staticguard")
    val chiefguard = find("ratcatcher_chiefguard")
    val left_front = find("ratcatcher_guard_left_front")
    val left_mid = find("ratcatcher_guard_left_mid")
    val left_back = find("ratcatcher_guard_left_back")
    val left_fullback = find("ratcatcher_guard_left_fullback")
    val right_front = find("ratcatcher_guard_right_front")
    val right_mid = find("ratcatcher_guard_right_mid")
    val right_back = find("ratcatcher_guard_right_back")
    val right_fullback = find("ratcatcher_guard_right_fullback")
    val left_inside = find("ratcatcher_guard_left_inside")
    val right_inside = find("ratcatcher_guard_right_inside")
    val guards =
        listOf(
            left_front, left_mid, left_back, left_fullback, right_front, right_mid, right_back, right_fullback,
            left_inside, right_inside,
        )
    val ali = find("vc_partyguests_ali_m")
    val guests =
        listOf(
            find("vc_partyguests_councillor_halgrive"),
            find("vc_partyguests_spice_merchant"),
            find("vc_partyguests_fur_merchant"),
            find("vc_partyguests_gem_merchant"),
            find("vc_partyguests_silver_merchant"),
            find("vc_partyguests_silk_merchant"),
            find("vc_partyguests_zenesha"),
            ali,
            find("vc_partyguests_sir_ceril_carnillean"),
        )
    /** Per-player: vc_party_rat while vc_raton_offN is 0. */
    val party_rats = (1..6).map { find("vc_partyrat_multi$it") }
}

internal object RcmLocs : LocReferences() {
    /** Both trellises (2844,5105 and 2851,5105) behind the mansion. */
    val trellis_base = find("vc_trellis_base")
    val trellis_top = find("vc_blank_trellis_top_trigger")
    /** The front garden gate (ornate railing, Open). */
    val gate = find("vc_ornaterailing")
}

internal object RcmObjs : ObjReferences() {
    val directions = find("ratcatchers_party_directions")
}

internal object RcmVarBits : VarBitReferences() {
    val rats_off = (1..6).map { find("vc_raton_off$it") }
}

internal object RcmTimers : TimerReferences() {
    /** Custom (skilling range 65640): the mansion's guard patrols and sight checks. */
    val tick = find("ratcatch_mansion_tick")
}

internal object RcmQueues : QueueReferences() {
    /** Custom (skilling range 65540): seen by a guard or guest. */
    val spotted = find("ratcatch_mansion_spotted")
}

internal object RcmSeqs : SeqReferences() {
    val climb = find("human_climb_trellis")
}
