package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.areas.misc.worldspawns.WikiAggression
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.fremenniktrials.FremennikTrials
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.hauntedmine.HauntedMine
import org.rsmod.content.quests.hauntedmine.HauntedMine.Companion.HAUNTED_MINE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeTomb
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeTrek
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.content.quests.shadesofmortton.MorttonPyres
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.SHADES_OF_MORTTON
import org.rsmod.content.quests.spiritsoftheelid.SpiritsOfTheElid
import org.rsmod.content.quests.spiritsoftheelid.SpiritsOfTheElid.Companion.SPIRITS_OF_THE_ELID
import org.rsmod.content.quests.toweroflife.TowerOfLife
import org.rsmod.content.quests.toweroflife.TowerOfLife.Companion.TOWER_OF_LIFE
import org.rsmod.content.quests.watchtower.Watchtower
import org.rsmod.content.quests.watchtower.Watchtower.Companion.WATCHTOWER
import org.rsmod.content.quests.zogre.ZogreFleshEaters
import org.rsmod.content.quests.zogre.ZogreFleshEaters.Companion.ZOGRE
import org.rsmod.content.skills.smithing.scripts.BlastFurnace
import org.rsmod.content.travel.charter.Charter
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Landings on a solid tile with solid tiles all around (rsmod-backlog#1287): the player would be shut in. Each test uses
 * the real object, then looks for a way on foot, on the real map, to any tile [AWAY] tiles off.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ShutInLandingsTest {
    @Test
    fun GameTestState.`elid's cave lets the player walk in`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SPIRITS_OF_THE_ELID, SpiritsOfTheElid::class) {
                give("rope")
                useOnLoc("rope", "desert_water_cave_root", near = CoordGrid(3369, 3132, 0), radius = 1)
                walksOut(real, level = 0, z = 9000..9999)
            }
        )
    }

    @Test
    fun GameTestState.`elid's cave lets the player walk away outside`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SPIRITS_OF_THE_ELID, SpiritsOfTheElid::class) {
                locOp("elid_underground_exit", "Leave", near = CoordGrid(3347, 9533, 0), radius = 1)
                walksOut(real, level = 0, z = 3000..3999)
            }
        )
    }

    @Test
    fun GameTestState.`toban's ladder lets the player walk away`() {
        val real = realMap()
        runPlaythrough(
            playthrough(WATCHTOWER, Watchtower::class) {
                locOp("tobanladderdown", "Climb-down", near = CoordGrid(2575, 3029, 0), radius = 1)
                walksOut(real, level = 0, z = 2900..3010)
            }
        )
    }

    @Test
    fun GameTestState.`the ogre enclave's exit lets the player walk away`() {
        val real = realMap()
        runPlaythrough(
            playthrough(WATCHTOWER, Watchtower::class) {
                locOp("enclavecave", "Enter", near = CoordGrid(2598, 9468, 0), radius = 1)
                walksOut(real, level = 0, z = 2900..3999)
            }
        )
    }

    @Test fun GameTestState.`skavid cave 1's exit lets the player walk away`() = skavidExit(1, CoordGrid(2497, 9418, 0))

    @Test fun GameTestState.`skavid cave 2's exit lets the player walk away`() = skavidExit(2, CoordGrid(2532, 9470, 0))

    @Test fun GameTestState.`skavid cave 3's exit lets the player walk away`() = skavidExit(3, CoordGrid(2518, 9456, 0))

    @Test fun GameTestState.`skavid cave 4's exit lets the player walk away`() = skavidExit(4, CoordGrid(2497, 9451, 0))

    @Test fun GameTestState.`skavid cave 5's exit lets the player walk away`() = skavidExit(5, CoordGrid(2504, 9442, 0))

    @Test fun GameTestState.`skavid cave 6's exit lets the player walk away`() = skavidExit(6, CoordGrid(2521, 9411, 0))

    private fun GameTestState.skavidExit(cave: Int, at: CoordGrid) {
        val real = realMap()
        runPlaythrough(
            playthrough(WATCHTOWER, Watchtower::class) {
                locOp("cave${cave}exit", "Leave", near = at, radius = 0)
                walksOut(real, level = 0, z = 2900..3999)
            }
        )
    }

    @Test
    fun GameTestState.`the haunted mine's main entrance lets the player walk in`() {
        val real = realMap()
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                locOp("hauntedmine_main_entrance", "Walk-down", near = CoordGrid(3452, 3243, 0), radius = 1)
                walksOut(real, level = 0, z = 4400..4700)
            }
        )
    }

    @Test
    fun GameTestState.`the haunted mine's crystal stairs let the player walk away`() {
        val real = realMap()
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                give("glowing_fungus")
                locOp("hauntedmine_dark_stairs_top", "Walk-down", near = CoordGrid(2692, 4436, 0), radius = 1)
                walksOut(real, level = 0, z = 4400..4700)
            }
        )
    }

    @Test
    fun GameTestState.`the haunted mine's other stairs let the player walk away`() {
        val real = realMap()
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                locOp("hauntedmine_dark_stairs_top", "Walk-down", near = CoordGrid(2746, 4436, 0), radius = 1)
                walksOut(real, level = 0, z = 4400..4700)
            }
        )
    }

    @Test
    fun GameTestState.`ivandis' tomb lets the player walk away outside`() {
        val real = realMap()
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class, InAidOfTheMyrequeTomb::class) {
                locOp("burgh_ivandis_tomb_exit", "Enter", near = CoordGrid(3491, 9877, 0), radius = 1)
                walksOut(real, level = 0, z = 9820..9850)
            }
        )
    }

    @Test
    fun GameTestState.`ivan's ambush lets the player walk away`() {
        val real = realMap()
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class, InAidOfTheMyrequeTrek::class) {
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setVarbit("myreque_2_quest", InAidOfTheMyreque.MEMBERS_TOLD)
                talk("route_ivan_strom", at = CoordGrid(3507, 9840, 0))
                expectState(InAidOfTheMyreque.TREKKING)
                walksOut(real, level = 0, z = 3400..3500)
            }
        )
    }

    @Test
    fun GameTestState.`jiggig's stairs let the player walk away outside`() {
        val real = realMap()
        runPlaythrough(
            playthrough(ZOGRE, ZogreFleshEaters::class) {
                locOp("ogre_stairs", "Climb-up", near = CoordGrid(2478, 9437, 2), radius = 0)
                walksOut(real, level = 0, z = 3000..3100)
            }
        )
    }

    @Test
    fun GameTestState.`the shade catacombs' door lets the player walk away outside`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SHADES_OF_MORTTON, MorttonPyres::class) {
                locOp("shadelair_bronzedoor", "Open", near = CoordGrid(3493, 9726, 0), radius = 0)
                walksOut(real, level = 0, z = 3300..3340)
            }
        )
    }

    /** The factory room is small: its own door (2930,10195) is the way out. */
    @Test
    fun GameTestState.`the blast furnace's stairs lead to the factory's door`() {
        val real = realMap()
        runPlaythrough(
            playthrough(HAUNTED_MINE, BlastFurnace::class) {
                locOp("blast_furnace_stairs_up", "Climb-up", near = CoordGrid(1939, 4956, 0), radius = 0)
                walksTo(real, CoordGrid(2930, 10195, 0))
            }
        )
    }

    /** The Wiki's way: from the river's east bank ("above the waterfall"); the root's own ledge can't be reached on foot. */
    @Test
    fun GameTestState.`elid's rope works from the bank and the cave leads to the water spirits`() {
        val real = realMap()
        runPlaythrough(
            playthrough(SPIRITS_OF_THE_ELID, SpiritsOfTheElid::class) {
                for (obj in listOf("rope", "elid_key", "elid_robetop", "elid_robebottoms")) give(obj)
                wear("elid_robetop")
                wear("elid_robebottoms")
                for (channel in listOf("thieving", "mining", "ranging")) setVarbit("elid_${channel}channel", 1)
                standAt(CoordGrid(3377, 3122, 0), teleport = true)
                walksTo(real, ELID_BANK)
                useOnLoc("rope", "desert_water_cave_root", near = CoordGrid(3369, 3132, 0), radius = 1, from = ELID_BANK, movesAway = true)
                walksTo(real, ELID_ROBE_DOOR)
                useOnLoc("elid_key", "elid_underground_robe_door", near = ELID_ROBE_DOOR, radius = 1, from = ELID_ROBE_DOOR, expectDialogue = true)
                walksTo(real, ELID_LAKE_DOOR)
                locOp("elid_underground_lake_door", "Open", near = ELID_LAKE_DOOR, radius = 1, from = ELID_LAKE_DOOR)
                walksBeside(real, ELID_SPIRITS)
            }
        )
    }

    @Test
    fun GameTestState.`the haunted mine's stairs lead to the crystals`() {
        val real = realMap()
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class) {
                setLevel("crafting", 35)
                for (obj in listOf("glowing_fungus", "hauntedmine_reward_key", "chisel")) give(obj)
                locOp("hauntedmine_dark_stairs_top", "Walk-down", near = CoordGrid(2692, 4436, 0), radius = 1)
                walksTo(real, MINE_DOORS_NORTH)
                locOp("hauntedmine_rewarddoor_l", "Open", near = CoordGrid(2773, 4450, 0), radius = 0, from = MINE_DOORS_NORTH)
                walksBeside(real, MINE_CRYSTALS)
                locOp("largecrystals", "Cut", near = MINE_CRYSTALS, radius = 0, expectDialogue = true)
                expectCarrying("crystalshard_necklace_unstrung")
            }
        )
    }

    /** A real fight with a sword: each vampire can walk to the player and back, they bite, and both die by the player's own hits. */
    @Test
    fun GameTestState.`ivan's ambush can be fought and won on foot`() {
        val real = realMap()
        ambush(real) { log ->
            arm()
            winAmbush(real, log)
        }
    }

    /** The vampires kill the player for real; Ivan then starts the fight again, with two new vampires only, and it can be won. */
    @Test
    fun GameTestState.`a player who dies in ivan's ambush can come back and win`() {
        val real = realMap()
        ambush(real) { log ->
            setLevel("hitpoints", 10)
            talk("route_ivan_strom", at = IVAN)
            expectState(InAidOfTheMyreque.TREKKING)
            server("free the ground after the runner's logout") { player -> log.clearGround(player) }
            repeat(20) { server("look") { player -> log.look(player) } }
            repeat(60) {
                idle(4)
                server("look") { player -> log.look(player) }
            }
            server("killed by the vampires, and back in Lumbridge") { player ->
                check(player.coords.chebyshevDistance(RESPAWN) <= 2 && player.coords.level == 0) { "at ${player.coords}, not at $RESPAWN\n$log" }
            }
            expectState(InAidOfTheMyreque.TREKKING)
            arm()
            winAmbush(real, log)
        }
    }

    /** The ambush with real fighting and dying, and the vampires as aggressive as on the live server (aggressive_npcs.tsv). */
    private fun GameTestState.ambush(real: CollisionFlagMap, block: PlaythroughBuilder.(AmbushLog) -> Unit) {
        val log = AmbushLog()
        val ids = ArrayList<Int>()
        try {
            runPlaythrough(
                playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class, InAidOfTheMyrequeTrek::class, PlayerDeathScript::class) {
                    combat = true
                    completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                    setVarbit("myreque_2_quest", InAidOfTheMyreque.MEMBERS_TOLD)
                    // Live, all ground is loaded at boot (GameServer, GameMapDecoder), whoever arrives: [real] is that map.
                    server("the ground at the ambush") { player ->
                        for (tile in InAidOfTheMyrequeTrek.AMBUSHERS + InAidOfTheMyrequeTrek.AMBUSH) {
                            check(real.isZoneAllocated(tile.x, tile.z, tile.level)) { "the server's own map has no ground at $tile" }
                        }
                        log.look(player)
                        // Test worlds in one JVM share the map's tiles (GameTestScope.TestModule copies only the list of
                        // zones), so an earlier test's npcs still block tiles here: run 50471833078 found three before
                        // anyone came, and the vampires then stood still (rsmod-backlog#1292). Nobody is here yet.
                        log.clearGround(player)
                        log.look(player)
                    }
                    block(log)
                }
            ) {
                log.scope = this
                val aggressive = WikiAggression.load().map { it.first }
                for (type in npcTypes.values.filter { it.internalName in VAMPIRES }) {
                    check(type.internalName in aggressive) { "${type.internalName} isn't in aggressive_npcs.tsv" }
                    // Shared by all tests in this JVM: a rule that is there already stays.
                    if (NpcHuntRules.huntMode(type.id, null) == null) {
                        NpcHuntRules.setHunt(type.id, huntmodes.constant_melee.id, type.huntRange)
                        ids += type.id
                    }
                }
            }
        } finally {
            ids.forEach(NpcHuntRules::clearHunt)
        }
    }

    /** Where the player and the vampires stood, their health, and what each vampire was doing. */
    private class AmbushLog {
        lateinit var scope: GameTestScope
        private val lines = ArrayList<String>()

        fun look(player: Player) {
            val npcs = scope.npcRepo.findAll(ZoneKey.from(InAidOfTheMyrequeTrek.AMBUSH), 2).filter { it.type.internalName in VAMPIRES }
            lines +=
                "clock ${scope.mapClock.cycle} player ${player.coords} hp ${player.hitpoints} last fight ${player.vars[varps.lastcombat]}: " +
                    npcs.joinToString { "${it.type.internalName} ${it.coords} hp ${it.hitpoints} ${it.mode}" } + " ground ${ground()}"
        }

        /** The test world's own flags on the tiles between the player and the vampires, south row first. */
        private fun ground(): String =
            (3484..3485).joinToString(" | ") { z -> (3424..3428).joinToString(" ") { x -> flags[x, z, 0].toString(16) } }

        private val flags: CollisionFlagMap
            get() = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(scope) as CollisionFlagMap

        /** Frees the tiles nobody stands on: those an earlier test left blocked, or the runner's logout (live, it frees them). */
        @OptIn(InternalApi::class)
        fun clearGround(player: Player) {
            for (x in 3420..3432) for (z in 3480..3490) {
                if (flags.isZoneAllocated(x, z, 0)) flags.remove(x, z, 0, CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS)
            }
            player.addBlockWalkCollision(flags, player.coords)
            for (npc in scope.npcRepo.findAll(ZoneKey.from(InAidOfTheMyrequeTrek.AMBUSH), 2)) {
                if (!npc.hidden) npc.addBlockWalkCollision(flags, npc.coords)
            }
        }

        override fun toString(): String = lines.joinToString("\n")
    }

    /**
     * The fight's stats and sword, and auto-retaliate off: nothing dies in the talk step, so both juvinates stand as the
     * fight starts and the player fights them by clicking ([AmbushWatch]). Which one comes first is not fixed.
     */
    private fun PlaythroughBuilder.arm() {
        setVarp("option_nodef", 1)
        setCombatStats(AMBUSHED) // The vampires strike before the fight step.
        give("rune_scimitar")
        wear("rune_scimitar")
    }

    /**
     * The ambush from Ivan's last words to his thanks. Single combat: one juvinate holds the player and the other waits,
     * and which one bites first follows the spawn tick's order (#1606 changed it; the Wiki doesn't say). So no order is
     * named: [AmbushWatch] fights whichever holds the player, 310 while one stands, 315 after both. [bothStand]: two
     * stand as the fight starts (auto-retaliate off: nothing dies in the talk step).
     */
    private fun PlaythroughBuilder.winAmbush(real: CollisionFlagMap, log: AmbushLog, bothStand: Boolean = true) {
        talk("route_ivan_strom", at = IVAN)
        server("free the ground after the runner's logout") { player -> log.clearGround(player) }
        expectState(InAidOfTheMyreque.TREKKING)
        server("both vampires and the player can walk to each other") { player ->
            for (vampire in InAidOfTheMyrequeTrek.AMBUSHERS) {
                check(reaches(real, player.coords, vampire)) { "no way on foot from the player at ${player.coords} to the vampire at $vampire" }
                check(reaches(real, vampire, player.coords)) { "no way on foot from the vampire at $vampire to the player at ${player.coords}" }
            }
        }
        val watch = AmbushWatch(log, bothStand)
        server("the vampires as the fight starts") { player -> watch.start(player) }
        repeat(WATCH_TICKS) {
            idle(1)
            // keepModal: Ivan's thanks open once both fell; a server step would close them.
            server("fight whichever holds the player", keepModal = true) { player -> watch.tick(player) }
        }
        server("both fell, whichever first", keepModal = true) { player -> watch.done(player) }
        expectState(InAidOfTheMyreque.AT_TEMPLE)
        server("Ivan's thanks are open", keepModal = true) { player ->
            check(player.ui.modals.values.isNotEmpty()) { "no dialogue open after the fight: ${player.ui.modals.values}\n$log" }
        }
        for (vampire in VAMPIRES) {
            expectNpc(vampire, near = InAidOfTheMyrequeTrek.AMBUSH, present = false) // None left over from an earlier try.
        }
    }

    /**
     * A normal player: auto-retaliate on (the default). The player fights back at whichever bites, also in the talk
     * step's last ticks, so one may already be down as the fight starts: this case doesn't ask for two standing (the
     * cases with retaliation off do).
     */
    @Test
    fun GameTestState.`ivan's ambush is won with auto-retaliate on, whichever vampire falls first`() {
        val real = realMap()
        ambush(real) { log ->
            setCombatStats(AMBUSHED)
            give("rune_scimitar")
            wear("rune_scimitar")
            winAmbush(real, log, bothStand = false)
        }
    }

    /** The two juvinates of one ambush, by identity: the order they fall in, and the quest's state on the way. */
    private class AmbushWatch(private val log: AmbushLog, private val bothStand: Boolean) {
        private val ambushers = ArrayList<Npc>()
        private val fell = ArrayList<String>()
        private var hurt = false

        private fun dead(npc: Npc): Boolean = npc.hitpoints <= 0 || !npc.isSlotAssigned

        private fun name(npc: Npc): String = checkNotNull(npc.type.internalName) { "an npc with no name" }

        fun start(player: Player) {
            log.look(player)
            val here = log.scope.npcRepo.findAll(ZoneKey.from(InAidOfTheMyrequeTrek.AMBUSH), 2).filter { it.type.internalName in VAMPIRES }.toList()
            ambushers += here.filter { !dead(it) }
            val names = ambushers.map { name(it) }
            if (bothStand) check(names.sorted() == VAMPIRES.sorted()) { "not both vampires stand as the fight starts: $names\n$log" }
            // Retaliation on: the one that bit first may already be down (the player fights back as the dialogue ends).
            check(names.size in 1..2 && names.distinct() == names) { "${names.size} vampires stand as the fight starts: $names\n$log" }
            if (ambushers.size == 1) fell += VAMPIRES.single { it != names.single() }
            state(player)
        }

        fun tick(player: Player) {
            check(player.hitpoints > 0) { "the player died; fell so far: $fell\n$log" }
            if (player.hitpoints < AMBUSHED.hitpoints) hurt = true
            // Food, as a player eats: both fights without the fight step's refill (the probes: down to 56 in one fight).
            if (player.hitpoints < LOW_HITPOINTS) with(log.scope) { player.setCurrentLevel(stats.hitpoints, AMBUSHED.hitpoints) }
            for (npc in ambushers) if (dead(npc) && name(npc) !in fell) fell += name(npc)
            state(player)
            val standing = ambushers.filter { !dead(it) }
            if (standing.isEmpty() || player.interaction != null || player.isDelayed) return
            // Single combat: the one that holds the player is the one a click can reach; else the one that waits.
            val target = standing.firstOrNull { (it.interaction as? InteractionPlayer)?.target === player } ?: standing.first()
            val slot = target.visType.op.indexOfFirst { it == "Attack" } + 1
            check(slot == 2) { "${name(target)}'s Attack is op $slot" }
            with(log.scope) { player.opNpc2(target) }
        }

        /** While one still stands the ambush isn't over: 310, whichever fell. */
        private fun state(player: Player) {
            val now = player.questState(IN_AID_OF_THE_MYREQUE)
            if (ambushers.any { !dead(it) }) check(now == InAidOfTheMyreque.TREKKING) { "state $now with a vampire standing; fell: $fell\n$log" }
        }

        fun done(player: Player) {
            log.look(player)
            check(fell.size == 2 && ambushers.all { dead(it) }) { "not both fell in $WATCH_TICKS ticks: $fell\n$log" }
            check(hurt || !bothStand) { "not hurt in the whole fight\n$log" }
            println("IVAN-AMBUSH fell in order: $fell, state ${player.questState(IN_AID_OF_THE_MYREQUE)}")
        }
    }

    /** A player saved on the old tile, inside the rock under the Haunted Mine's stairs, still gets out by the home teleport. */
    @Test
    fun GameTestState.`the home teleport works from inside the rock`() {
        val real = realMap()
        runPlaythrough(
            playthrough(HAUNTED_MINE, HauntedMine::class, homeTeleport()) {
                standAt(MINE_OLD_LANDING, teleport = true)
                server("shut in, as players were") { player -> check(wayOut(real, player.coords) == null) { "${player.coords} isn't shut in" } }
                idle(20) // A new world's clock starts near 0, which reads as "in combat a moment ago".
                ifButton("magic_spellbook:teleport_home_standard")
                idle(30)
                expectNear(CoordGrid(3221, 3218, 0), radius = 1)
            }
        )
    }

    /** Meant to be solid all around (arrival_floors_allow.tsv): the player stands on a rock, and the next rock is the way on. */
    @Test
    fun GameTestState.`the rock by the meiyerditch boat leads on to the next rock`() {
        runPlaythrough(
            playthrough(IN_SEARCH_OF_THE_MYREQUE, script("org.rsmod.content.generic.locs.transports.TransportFallback")) {
                locOp("sang_boat_wall_climb_up_rock", "Climb-up", near = BOAT_ROCK, radius = 1, from = BOAT_ROCK)
                expectNear(CoordGrid(3601, 3163, 1), radius = 0)
            }
        )
    }

    @Test
    fun GameTestState.`a charter to the pandemonium lets the player walk off the pier`() {
        val real = realMap()
        runPlaythrough(
            playthrough(HAUNTED_MINE, Charter::class) {
                give("coins", 200)
                npcOp(
                    "sailing_transport_trader_stan_crew_woman2_base",
                    "Charter",
                    at = SHIPYARD_CREW,
                    options = listOf("The Pandemonium (200 coins)"),
                )
                idle(10)
                expectNear(CoordGrid(3064, 3000, 0), radius = 0)
                walksTo(real, PANDEMONIUM_JIM)
            }
        )
    }

    /** Every charter port: from the tile Charter.kt picks (the free one nearest the port's pin) the ship's crew is in reach. */
    @Test
    fun GameTestState.`no charter port shuts the player in`() {
        val real = realMap()
        val table = checkNotNull(Charter::class.java.getResourceAsStream("charter.tsv")) { "no charter.tsv" }
        val ports = table.bufferedReader().useLines { lines -> lines.map { it.split('\t') }.filter { it[0] == "dest" }.toList() }
        check(ports.size >= 21) { "only ${ports.size} ports read" }
        val shut =
            ports.mapNotNull { port ->
                noWayToCrew(real, CoordGrid(port[3].toInt(), port[4].toInt(), 0))?.let { "${port[2]}: $it" }
            }
        check(shut.isEmpty()) { "no way on foot to the charter's crew:\n${shut.joinToString("\n")}" }
    }

    /** The Wiki's pins, used until #1287: a gap in the ship's side, and open sea beside the dock. The test above must see both. */
    @Test
    fun GameTestState.`the old charter pins of the pandemonium and port roberts have no way to the crew`() {
        val real = realMap()
        for (pin in listOf(CoordGrid(3060, 3000, 0), CoordGrid(1871, 3314, 0))) {
            check(noWayToCrew(real, pin) != null) { "$pin is fine, so the ports test can't see the old fault" }
        }
    }

    /** Where a charter to [pin] lands and where the crew is, if none of them can be walked to from there; null if one can. */
    private fun noWayToCrew(real: CollisionFlagMap, pin: CoordGrid): String? {
        val at = real.nearestWalkable(pin)
        val crew = WorldNpcSpawns.all.filter { it.npc.startsWith(CHARTER_CREW) && it.coords.level == 0 && it.coords.chebyshevDistance(at) <= 32 }
        val met = crew.any { spawn -> (-1..1).any { dx -> (-1..1).any { dz -> reaches(real, at, spawn.coords.translate(dx, dz)) } } }
        return if (met) null else "lands on $at, crew at ${crew.map { it.coords }}"
    }

    /** Up from Koschei's battleground: back in Thorvald's hut, where he can be told about it (rsmod-backlog#1310). */
    @Test
    fun GameTestState.`the battleground's ladder leads back to thorvald`() {
        val real = realMap()
        runPlaythrough(
            playthrough(FREMENNIK_TRIALS, FremennikTrials::class) {
                locOp("viking_warrior_ladder_up", "Climb-up", near = BATTLEGROUND_LADDER, radius = 0)
                server("in the hut") { player -> check(player.coords.level == 0 && player.coords.z in 3600..3800) { "SETUP: at ${player.coords}" } }
                walksBeside(real, THORVALD)
                walksOut(real, level = 0, z = 3600..3800)
            }
        )
    }

    /** Saves from before the two landings above moved. */
    @Test
    fun GameTestState.`a player who logs in in the nook by thorvald's ladder can go on`() {
        val real = realMap()
        runPlaythrough(
            playthrough(FREMENNIK_TRIALS, FremennikTrials::class) {
                for (old in listOf(CoordGrid(2668, 3694, 0), CoordGrid(2668, 3695, 0), CoordGrid(2667, 3695, 0))) {
                    loginMoves(real, old, to = CoordGrid(2666, 3694, 0))
                }
            }
        )
    }

    @Test
    fun GameTestState.`a player who logs in in the wall of the tower of life's top floor can go on`() {
        val real = realMap()
        runPlaythrough(
            playthrough(TOWER_OF_LIFE, TowerOfLife::class) { loginMoves(real, CoordGrid(2646, 3221, 3), to = CoordGrid(2648, 3221, 3)) }
        )
    }

    private fun PlaythroughBuilder.loginMoves(real: CollisionFlagMap, old: CoordGrid, to: CoordGrid) {
        expectLoginRelocation(old.x..old.x, old.z..old.z, to, "a save from before the landing moved", level = old.level)
        standAt(old, teleport = true)
        relog()
        server("moved to $to") { player -> check(player.coords == to) { "at ${player.coords}, not $to" } }
        walksOut(real, level = to.level, z = to.z..to.z)
    }

    /** The tower's top ladder: up from the side a player can stand on, then on foot to the broken cage, and back down. */
    @Test
    fun GameTestState.`the tower of life's top ladder lets the player walk to the cage and back down`() {
        val real = realMap()
        runPlaythrough(
            playthrough(TOWER_OF_LIFE, TowerOfLife::class) {
                locOp("area_sanguine_ghetto_ladder_up", "Climb-up", near = TOWER_LADDER, radius = 0, from = TOWER_LADDER_WEST)
                walksOut(real, level = 3, z = 3200..3240)
                locOp("area_sanguine_ghetto_ladder_down", "Climb-down", near = TOWER_LADDER.translateLevel(1), radius = 0)
                walksOut(real, level = 2, z = 3200..3240)
            }
        )
    }

    private fun homeTeleport() = script("org.rsmod.content.skills.magic.teleports.HomeTeleportScript")

    @Suppress("UNCHECKED_CAST")
    private fun script(name: String): KClass<out PluginScript> = (Class.forName(name) as Class<out PluginScript>).kotlin

    private fun GameTestState.realMap(): CollisionFlagMap = checkNotNull(realCollision()) { "no real map loaded" }

    /** The object moved the player to [level] and a z in [z] (so the click did work), and some tile [AWAY] off is in reach. */
    private fun PlaythroughBuilder.walksOut(real: CollisionFlagMap, level: Int, z: IntRange) {
        server("can walk away") { player ->
            val at = player.coords
            check(at.level == level && at.z in z) { "SETUP: at $at, not moved to z $z" }
            val out = wayOut(real, at)
            check(out != null) { "shut in at $at: no way on foot to any tile $AWAY away" }
        }
    }

    /** The first tile [AWAY] off that can be walked to from [at], or null if the player is shut in. */
    private fun wayOut(real: CollisionFlagMap, at: CoordGrid): CoordGrid? =
        (-AWAY..AWAY)
            .flatMap { dx -> (-AWAY..AWAY).map { dz -> at.translate(dx, dz) } }
            .firstOrNull { it.chebyshevDistance(at) == AWAY && reaches(real, at, it) }

    private fun reaches(real: CollisionFlagMap, from: CoordGrid, to: CoordGrid): Boolean {
        if (from.level != to.level) return false
        if (from == to) return true
        val route = RouteFinding(real).findRoute(level = from.level, srcX = from.x, srcZ = from.z, destX = to.x, destZ = to.z, moveNear = false)
        return route.success && !route.alternative
    }

    private fun PlaythroughBuilder.walksTo(real: CollisionFlagMap, to: CoordGrid) {
        server("can walk to $to") { player -> check(reaches(real, player.coords, to)) { "no way on foot from ${player.coords} to $to" } }
    }

    private fun PlaythroughBuilder.walksBeside(real: CollisionFlagMap, target: CoordGrid) {
        val sides = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1).map { (dx, dz) -> target.translate(dx, dz) }
        server("can walk up to $target") { player ->
            check(sides.any { reaches(real, player.coords, it) }) { "no way on foot from ${player.coords} to the side of $target" }
        }
    }

    private companion object {
        const val AWAY = 4
        /** Both juvinates fall well within this (the probes: about 60 ticks for one, 110 for both). */
        const val WATCH_TICKS = 300
        /** Below this the player eats back to full ([AmbushWatch]). */
        const val LOW_HITPOINTS = 40
        /** Strong enough for two level 75 vampires, lightly armoured enough to be bitten. */
        val AMBUSHED = CombatStats(attack = 85, strength = 85, defence = 40, hitpoints = 85, ranged = 40, magic = 40, prayer = 43)
        const val CHARTER_CREW = "sailing_transport_trader_stan_crew"
        val SHIPYARD_CREW = CoordGrid(3001, 3033, 0)
        val PANDEMONIUM_JIM = CoordGrid(3058, 2981, 0)
        val ELID_BANK = CoordGrid(3372, 3130, 0)
        val ELID_ROBE_DOOR = CoordGrid(3353, 9544, 0)
        val ELID_LAKE_DOOR = CoordGrid(3354, 9558, 0)
        val ELID_SPIRITS = CoordGrid(3367, 9586, 0)
        val MINE_DOORS_NORTH = CoordGrid(2773, 4451, 0)
        val MINE_CRYSTALS = CoordGrid(2788, 4428, 0)
        val MINE_OLD_LANDING = CoordGrid(2757, 4452, 0)
        val IVAN = CoordGrid(3507, 9840, 0)
        val VAMPIRES = listOf("burgh_ivan_temple_vampire_juve_1", "burgh_ivan_temple_vampire_juve_2")
        val RESPAWN = CoordGrid(3221, 3218, 0)
        val BOAT_ROCK = CoordGrid(3605, 3163, 1)
        val BATTLEGROUND_LADDER = CoordGrid(2672, 10099, 2)
        val THORVALD = CoordGrid(2666, 3693, 0)
        val TOWER_LADDER = CoordGrid(2647, 3221, 2)
        val TOWER_LADDER_WEST = CoordGrid(2646, 3221, 2)
    }
}
