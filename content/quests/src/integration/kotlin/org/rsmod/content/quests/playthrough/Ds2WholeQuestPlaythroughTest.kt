package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2FossilMap
import org.rsmod.content.quests.dragonslayer2.Ds2Maze
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse.Companion.EADGARS_RUSE
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.plaguecity.PlagueCity
import org.rsmod.content.quests.plaguecity.PlagueCity.Companion.PLAGUE_CITY
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ALEC
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_LAIR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_MUSA
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.JARDRIC_CAMP
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MAZE_CAVE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BY_SINK
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ROBERT_KIT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.TRAPDOOR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.requirements
import org.rsmod.content.quests.playthrough.Ds2Chapters.BOAT_KIT
import org.rsmod.content.quests.playthrough.Ds2Chapters.ROBERT_FOOD
import org.rsmod.content.quests.playthrough.Ds2Chapters.SPAWN_WEAPON
import org.rsmod.content.quests.playthrough.Ds2Chapters.brundtToUngael
import org.rsmod.content.quests.playthrough.Ds2Chapters.questVorkath
import org.rsmod.content.quests.playthrough.Ds2Chapters.ungaelLab
import org.rsmod.content.quests.playthrough.Ds2Chapters.alecStarts
import org.rsmod.content.quests.playthrough.Ds2Chapters.avaInstructions
import org.rsmod.content.quests.playthrough.Ds2Chapters.avaOrb
import org.rsmod.content.quests.playthrough.Ds2Chapters.camorraPiece
import org.rsmod.content.quests.playthrough.Ds2Chapters.reldoAndCensus
import org.rsmod.content.quests.playthrough.Ds2Chapters.sarahCorvo
import org.rsmod.content.quests.playthrough.Ds2Chapters.tristanPiece
import org.rsmod.content.quests.playthrough.Ds2Chapters.boatsToLunarIsle
import org.rsmod.content.quests.playthrough.Ds2Chapters.bobAtCatherby
import org.rsmod.content.quests.playthrough.Ds2Chapters.bobsMemories
import org.rsmod.content.quests.playthrough.Ds2Chapters.brazierToDream
import org.rsmod.content.quests.playthrough.Ds2Chapters.carpetsToSophanem
import org.rsmod.content.quests.playthrough.Ds2Chapters.oneiromancer
import org.rsmod.content.quests.playthrough.Ds2Chapters.potion
import org.rsmod.content.quests.playthrough.Ds2Chapters.robert
import org.rsmod.content.quests.playthrough.Ds2Chapters.sphinx
import org.rsmod.content.quests.playthrough.Ds2Chapters.dallasAtMusa
import org.rsmod.content.quests.playthrough.Ds2Chapters.houseOnTheHill
import org.rsmod.content.quests.playthrough.Ds2Chapters.jardricAtCamp
import org.rsmod.content.quests.playthrough.Ds2Chapters.lairToLab
import org.rsmod.content.quests.playthrough.Ds2Chapters.lithkrenDoors
import org.rsmod.content.quests.playthrough.Ds2Chapters.rowboatToLithkren
import org.rsmod.content.quests.playthrough.Ds2Chapters.spawnAndMural
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.CAMELOT_AIR
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.CAMELOT_LANDING
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.SEERS_BANK
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.SEERS_BOOTH
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.SEERS_BOOTH_RADIUS
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.TELEPORT_TICKS
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.content.quests.rewardupdates.QuestRewardUpdates
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT
import org.rsmod.map.CoordGrid
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Vault
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_DOORS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ANCIENT_DOORS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_VAULT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.CAVERN_DOOR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.FORGE_STEPS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.FORGE_ANVIL
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_STAIRS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_TRAPDOOR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_STAIRS_DOWN
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_DUNGEON
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ROWBOAT
import org.rsmod.content.quests.dragonslayer2.Ds2Leaders
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ROALD
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.AMIK
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LATHAS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BRUNDT
import org.rsmod.content.quests.dragonslayer2.Ds2Voyage
import org.rsmod.content.quests.dragonslayer2.Ds2VoyageHooks
import org.rsmod.content.quests.dragonslayer2.Ds2Battle
import org.rsmod.content.quests.dragonslayer2.Ds2Finale
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase

/**
 * Dragon Slayer II played from its start, one chapter after another, in strict mode: every step walked to with the
 * engine's route finder, the travel between chapters a player's own (boats, a digsite pendant, a spell; no move by
 * the test), and only what a player brings: the supplies below, carried from the start or banked, and what the quest
 * itself hands over. The chapter tests in [DragonSlayerIIPlaythroughTest] play the same steps ([Ds2Chapters]) from a
 * stage set by hand, for quick fault finding; this one is the quest the strict report plays.
 *
 * The account: every quest Dragon Slayer II asks for and every quest those ask for (their own start checks), complete;
 * the other skills at the quest's requirement; the combat stats at the end-game set its fights were reviewed on.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2WholeQuestPlaythroughTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun resetMap() {
        Ds2FossilMap.testLayout = null
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`dragon slayer ii from the start`() {
        PlaythroughMode.strict = true
        // No teleport the player wasn't given: the walker grants none, every teleport is cast from carried runes.
        PlaythroughMode.walkTeleports = false
        val started = System.nanoTime()
        var world: GameTestScope? = null
        val mapLocs = realMapLocs()
        val bank = KitBank(BANK_STOCK, cacheTypes.invs[invs.bank]) { checkNotNull(world) }
        val floor = VorkathStrictRouteTest.walkableFloor(collision)
        val crumble = cacheTypes.components.values.first { it.internalName == VorkathStrictRouteTest.Dodge.CRUMBLE_UNDEAD }
        // The grand ship's deck for its waves and Galvek (Ds2GrandShipWavesPlaythroughTest's and Ds2GrandShipPlaythroughTest's).
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val deck = GalvekFightTest.fill(flags, GalvekFightTest.LANDING)
        val vortex = cacheTypes.spotanims.values.first { it.internalName == Ds2GrandShipPlaythroughTest.ELECTRIC_SPOTANIM }.id
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *DragonSlayerIIPlaythroughTest.CH4_SCRIPTS, Ds2Ungael::class, VorkathMultiwayScript::class) {
                combat = true
                strictStart = ALEC.translate(0, -1)
                account()
                brought()
                with(bank) { stockBank() }

                // Chapter 1: Alec, then Dallas at Musa Point (the boat from Port Sarim), then in Elvarg's lair (the
                // Karamja volcano and the hidden wall), the laboratory and the Spawn.
                alecStarts()
                ifButton("magic_spellbook:falador_teleport")
                idle(TELEPORT_TICKS)
                expectNear(FALADOR_LANDING, radius = 2)
                standAt(DALLAS_MUSA.translate(0, -1))
                dallasAtMusa()
                locOp(HIDDEN_WALL, "Open", near = WALL, radius = 1, from = WALL_SOUTH)
                expectNear(WALL, radius = 0)
                // Elvarg's lair: its stalagmite wall is crossed only by its own "Climb-over" (Dragon Slayer's handler; no
                // transport row), from the west, as DragonSlayerCrandorPlaythroughTest does.
                standAt(LAIR_WALL_AT.translateX(-1))
                locOp(LAIR_WALL, "Climb-over", near = LAIR_WALL_AT, radius = 1, from = LAIR_WALL_AT.translateX(-1))
                standAt(DALLAS_LAIR.translate(0, -1))
                lairToLab(staged = false)
                spawnAndMural(staged = false)

                // Chapter 2: the digsite pendant to Fossil Island (the House on the Hill's upper floor), down its trapdoor
                // to Dallas in the basement.
                toFossilIsland(DIGSITE_PENDANT)
                locOp("fossil_dkl_trapdoor_open", "Climb-down", near = TRAPDOOR)
                expectLevel(0)
                houseOnTheHill({ checkNotNull(world) }, mapLocs)

                // Chapter 3: the rowboat's materials come from the bank (the map's pieces leave no room for them on the
                // way): Camelot's teleport, Seers' booth, the pendant back to the island, a walk to Jardric's camp.
                camelotToSeers()
                with(bank) {
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "the rowboat's materials",
                        radius = SEERS_BOOTH_RADIUS,
                        // In pack order, then worn. The teleport's runes are still carried: no cast takes runes while
                        // infinite runes are on (MagicRuneManager.attemptCast, the default).
                        carried = CARRIED_AT_SEERS,
                        take = BOAT_KIT + CARRIED_AT_SEERS.filter { it.first !in LEFT_AT_SEERS },
                        leave = LEFT_AT_SEERS,
                    )
                }
                toFossilIsland(PENDANT_AFTER_ONE)
                standAt(JARDRIC_CAMP.translate(0, -1))
                jardricAtCamp()
                rowboatToLithkren(staged = false)
                lithkrenDoors()

                // Chapter 4: Camelot's teleport to the bank (the carpets' coins, a Shantay pass, a ring of dueling, the
                // catspeak amulet), a walk to Bob at Catherby, the ring to Emir's Arena and a walk to the Shantay Pass
                // carpet, the carpets to Sophanem and the Sphinx.
                camelotToSeers()
                with(bank) {
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "the way to Bob and Sophanem",
                        radius = SEERS_BOOTH_RADIUS,
                        carried = CARRIED_AFTER_LITHKREN,
                        take = TO_SOPHANEM + listOf(CATSPEAK to 1) + RUNES,
                        leave = LEFT_AFTER_LITHKREN,
                    )
                }
                wear(CATSPEAK)
                bobAtCatherby()
                heldOp(DUELING_RING, "Rub", options = listOf("Emir's Arena"))
                expectNear(EMIRS_ARENA, radius = DUELING_RADIUS)
                carpetsToSophanem()
                sphinx()

                // Camelot's teleport to the bank again: Robert's kit worn (one ordinary visit, the catspeak amulet off
                // with the rest), then with the kit kept on the potion's makings, the Seal of Passage and the teleport runes
                // for the way back. The boats to Lunar Isle, and the chapter's steps there.
                camelotToSeers()
                with(bank) {
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "Robert's kit and the potion's makings",
                        radius = SEERS_BOOTH_RADIUS,
                        carried = CARRIED_AFTER_SPHINX,
                        take = ROBERT_WORN.map { it to 1 },
                        toWear = ROBERT_WORN,
                        leave = CARRIED_AFTER_SPHINX.map { it.first },
                    )
                    // Its "Deposit inventory" would put back whatever the visit before had taken: the makings come here.
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "the potion's makings, the Seal of Passage and the teleport runes, the kit kept on",
                        radius = SEERS_BOOTH_RADIUS,
                        take = TO_LUNAR_ISLE + listOf(SEAL to 1) + CAMELOT_RUNES,
                        keepWorn = true,
                    )
                }
                boatsToLunarIsle()
                oneiromancer()
                standAt(BY_SINK)
                potion(staged = false)
                brazierToDream(staged = false)
                robert({ checkNotNull(world) }, collision, staged = false)
                bobsMemories()

                // The Fremennik key piece: Camelot's teleport off Lunar Isle to the bank, the quest's Vorkath kit worn and
                // packed, then a walk to Brundt in Rellekka and Torfinn's boat to Ungael; Vorkath, and the laboratory walked.
                camelotToSeers()
                with(bank) {
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "the quest's Vorkath kit",
                        radius = SEERS_BOOTH_RADIUS,
                        carried = CARRIED_AFTER_LUNAR,
                        take = VORKATH_WORN.map { it to (if (it == VorkathStrictRouteTest.GEAR.ammo) CombatGear.AMMO else 1) },
                        toWear = VORKATH_WORN,
                        leave = CARRIED_AFTER_LUNAR.map { it.first },
                    )
                    // The kit kept on: the runes first (slots 0 and 1, law then air, which no fight empties), then the
                    // pack. The lab's three finds then come after the runes whatever the fight ate, so the next visit
                    // knows their order.
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "the teleport runes and the Vorkath pack, the kit kept on",
                        radius = SEERS_BOOTH_RADIUS,
                        take = VORKATH_RUNES,
                        takeAfter = VORKATH_PACK,
                        keepWorn = true,
                    )
                }
                server("the pack for Ungael leaves room for the lab's finds") { player ->
                    val free = player.inv.indices.count { player.inv[it] == null }
                    println("pack count, Ungael: ${player.inv.size - free} slots used, $free free")
                    check(free >= LAB_FINDS) { "only $free free slots for the lab's $LAB_FINDS finds" }
                }
                brundtToUngael(staged = false)
                questVorkath({ checkNotNull(world) }, floor, crumble, staged = false)
                ungaelLab(staged = false)

                // Tristan's key piece: Camelot's teleport to the bank (the Vorkath kit and the lab's finds in; the amulet of
                // ghostspeak, the orb's makings, the spade, the barrier's ecto-tokens and Varrock's fire rune out). Varrock's
                // teleport to Reldo, a walk through Paterdomus to Sarah in Port Phasmatys, Varrock's teleport and a walk
                // to Ava in Draynor Manor, Varrock's teleport and a walk to Mort Myre's gate, and the dig.
                camelotToSeers()
                with(bank) {
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "Tristan's piece: the amulet, the orb's makings and the spade",
                        radius = SEERS_BOOTH_RADIUS,
                        carried = CARRIED_AFTER_UNGAEL,
                        take = TO_TRISTAN + VORKATH_RUNES,
                        leave = LEFT_AFTER_UNGAEL,
                    )
                }
                packCount("Tristan's piece")
                wear(GHOSTSPEAK)
                varrockTeleport()
                reldoAndCensus()
                sarahCorvo()
                varrockTeleport()
                avaInstructions()
                avaOrb()
                varrockTeleport()
                locOp(
                    SWAMP_GATE,
                    "Open",
                    near = SWAMP_GATE_AT,
                    radius = 1,
                    options = listOf("Enter the swamp."),
                    expectDialogue = true,
                    side = Side.North,
                )
                expectNear(Ds2Picks.SWAMP_INSIDE, radius = 0, walkable = true)
                tristanPiece({ checkNotNull(world) }, mapLocs, collision)

                // Camorra's key piece: Camelot's teleport to the bank (the orb and Tristan's piece in; a charter's fare,
                // a lit torch and the teleport runes out), a walk to Catherby's charter ship and the sea to Kourend, a
                // walk to Amelia in Shayzien and the crypt.
                camelotToSeers()
                with(bank) {
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "Camorra's piece: the charter's fare and a light",
                        radius = SEERS_BOOTH_RADIUS,
                        carried = CARRIED_AFTER_TRISTAN,
                        // The runes first (slots 0 and 1), the rest after: the piece then comes after the runes
                        // whatever the fare leaves of the coins, so the next visit knows the order.
                        take = VORKATH_RUNES,
                        leave = LEFT_AFTER_TRISTAN,
                        takeAfter = TO_CAMORRA,
                        keepWorn = true,
                    )
                }
                packCount("Camorra's piece")
                camorraPiece({ checkNotNull(world) }, mapLocs)

                // The Karamjan piece: Camelot's teleport to the bank (Camorra's piece in; the runes, a fare to Karamja,
                // an axe and a machete for the Kharazi Jungle's border, sharks for the temple's traps out), the strict
                // planner's way to the border, two cuts through it, and the Karamjan Temple at the quest's own Agility
                // and Thieving: each trap climbed again until it is crossed, at most PlaythroughDsl's attempts.
                camelotToSeers()
                with(bank) {
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "the Karamjan piece: the border's tools and the maze's food",
                        radius = SEERS_BOOTH_RADIUS,
                        carried = CARRIED_AFTER_CAMORRA,
                        take = VORKATH_RUNES,
                        leave = LEFT_AFTER_CAMORRA,
                        takeAfter = TO_KARAMJA,
                        keepWorn = true,
                    )
                }
                packCount("the Karamjan piece")
                standAt(BORDER_NORTH)
                for (cut in BORDER_CUTS) {
                    locOp(cut.loc, "Chop-down", near = cut.at, radius = 1, from = cut.from)
                    expectNear(cut.lands, radius = 0)
                }
                locOp("ds2_maze_entrance", "Enter", near = MAZE_CAVE)
                expectNear(Ds2Maze.INSIDE, radius = 2, walkable = true)
                pray("protect_from_melee")
                for ((stand, trap, land) in StrictWalkDs2MazeTest.ROUTE) {
                    standAt(stand)
                    eatIfBelow(MAZE_FOOD, StrictWalkDs2MazeTest.EAT_BELOW)
                    val kind = if (trap.x == stand.x) "ds2_agility_trap_ns" else "ds2_agility_trap_ew"
                    locOpUntilAt(kind, "Climb-over", near = trap, from = stand, land = land, radius = 1)
                    eatIfBelow(MAZE_FOOD, StrictWalkDs2MazeTest.EAT_BELOW)
                }
                standAt(Ds2Maze.BY_CENTRE)
                locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
                expectCarrying("dragonkin_key_karam")
                expectVarbit("ds2_karam", Ds2Maze.PIECE)
                // Out: the centre plinth back to the entrance (Wiki), up the stairs.
                locOp("ds2_maze_plinth_middle", "Activate", near = Ds2Maze.CENTRE_PLINTH)
                expectNear(Ds2Maze.INSIDE, radius = 2, walkable = true)
                locOp("ds2_karamja_maze_staircase", "Climb-up", near = MAZE_STAIRS)
                expectNear(Ds2Maze.OUTSIDE, radius = 2, walkable = true)
                expectState(DragonSlayerII.ALL_PIECES)

                // The forge and the vault: Camelot's teleport to the bank (the four pieces, the ancient key, the
                // pendant, the hammer, Fire Wave's runes, food and an antifire out), the pendant to Fossil Island, the
                // rowboat to Lithkren and Dallas at the Ancient Doors; Camelot again, a walk to Baxtorian Falls and the
                // whirlpool into the Ancient Cavern, the mithril door, the three dragon heads, the ledge's stairs down
                // and the forge's steps up, the anvil; the pendant back, the doors, the vault and Bob outside.
                camelotToSeers()
                with(bank) {
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "the forge and the vault: the pieces, the ancient key, the pendant, the spell's runes",
                        radius = SEERS_BOOTH_RADIUS,
                        carried = CARRIED_AFTER_KARAMJA,
                        take = TO_FORGE_QUEST,
                        takeAfter = TO_FORGE,
                        keepWorn = true,
                    )
                }
                packCount("the forge and the vault")
                toFossilIsland(PENDANT_AFTER_TWO)
                standAt(DragonSlayerII.FOSSIL_LANDING)
                lithkrenAgain()
                talk("dallas_jones_dungeon", at = DALLAS_DOORS)
                expectHeard("I've managed to recover the four key pieces, but I still need to reforge the key.")
                expectState(DragonSlayerII.FORGE)

                camelotToSeers()
                standAt(BARBARIAN_OUTPOST)
                standAt(WHIRLPOOL_SHORE)
                locOp("brut_whirlpool", "Dive in", near = WHIRLPOOL, radius = WHIRLPOOL_REACH, expectDialogue = true, options = listOf("Yes, I wish to enter the unknown."))
                expectNear(CAVERN_ARRIVAL, radius = 1)
                standAt(Ds2Forge.OUTSIDE_DOOR)
                locOp("brut_mithril_door", "Open", near = CAVERN_DOOR, radius = 1)
                expectNear(Ds2Forge.ORB_ROOM, radius = 1)
                expectNotCarrying("ancient_cavern_key")
                for ((head, dx, dz) in FORGE_HEADS) {
                    castOnNpcFrom("magic_spellbook:fire_wave", head, dx = dx, dz = dz)
                    // This head's own varbit: the message alone matched the head before's (52160384446, the north one).
                    expectVarbit(head, 1)
                }
                locOp("ds2_mithril_door", "Open", near = ORB_ROOM_DOOR, radius = 1)
                expectNear(Ds2Forge.OUTSIDE_DOOR, radius = 1)
                // The ledge's stairs down are the forge script's own (no transport row the walker plans with).
                standAt(Ds2Forge.LEDGE)
                locOp("brut_cave_stairs_top", "Climb-down", near = Ds2Forge.LEDGE, radius = 2)
                expectNear(Ds2Forge.LEDGE_FOOT, radius = 0)
                locOp("ds2_forge_stairs_bottom", "Climb-up", near = FORGE_STEPS, radius = 1)
                expectNear(Ds2Forge.FORGE_TOP, radius = 1)
                standAt(Ds2Forge.BY_ANVIL)
                useOnLoc("dragonkin_key_zeah", "ds2_ac_forge_anvil", near = FORGE_ANVIL, radius = 1, options = listOf("Yes"))
                expectHeard("You successfully remake the key.")
                expectCarrying("dragonkin_key")
                expectState(DragonSlayerII.KEY_FORGED)

                toFossilIsland(PENDANT_AFTER_THREE)
                standAt(DragonSlayerII.FOSSIL_LANDING)
                lithkrenAgain()
                talk("dallas_jones_dungeon", at = DALLAS_DOORS)
                expectHeard("Well no point waiting around. Let's get these doors open.")
                locOp("ds2_lithkren_dungeon_vault_door", "Unlock", near = ANCIENT_DOORS, radius = 3)
                expectState(DragonSlayerII.DOORS_OPEN)
                locOp("ds2_lithkren_dungeon_vault_door", "Enter", near = ANCIENT_DOORS, radius = 3)
                expectNear(Ds2Vault.VAULT_ENTRY, radius = 2)
                talk("dallas_jones_vault", at = DALLAS_VAULT)
                expectHeard("We'd better go!")
                expectState(DragonSlayerII.BOB_ESCAPED)
                expectNear(Ds2Vault.ESCAPED_TO, radius = 1)
                talk("death_growncat_black_child", at = Ds2Vault.BOB_OUTSIDE, scripted = true)
                expectHeard("Bob and Jardric depart.")
                expectState(DragonSlayerII.SEE_ROALD)
                relogValues("the vault")

                // A world united: Varrock's teleport (the fire runes are Fire Wave's, still carried) to King Roald, a walk
                // to Sir Amik in Falador, Camelot's teleport and a walk to King Lathas in Ardougne, again to Brundt in
                // Rellekka; Varrock again, Roald, Bob, the dining room's meeting and Bob after it.
                packCount("a world united")
                varrockTeleport()
                talk("king_roald", at = ROALD, options = listOf("Talk about the dragon threat."))
                expectHeard("I'm here to talk about dragons.")
                expectState(DragonSlayerII.RECRUIT)
                for (step in FALADOR_ROAD) standAt(step)
                // Black Knights' Fortress not done: Amik starts it too, so QuestTalk's "Speak about" menu comes first (as at
                // Lathas below; whole quest 52165412193), then Dragon Slayer II's own.
                talk("sir_amik_varze", at = AMIK, options = listOf("Speak about Dragon Slayer II", "Talk about the dragon threat."))
                expectHeard("Very well, I shall head to Varrock. Thank you for passing on this message.")
                expectVarbit("ds2_amik", 1)
                camelotToLanding()
                standAt(ARDOUGNE_ROAD)
                // Underground Pass done, Regicide not: Lathas starts Regicide too, so QuestTalk's "Speak about" menu
                // comes first (Regicide.lathasWants), then Dragon Slayer II's own (Wiki: "Talk about the dragon threat.").
                talk("kinglathas_vis", at = LATHAS, options = listOf("Speak about Dragon Slayer II", "Talk about the dragon threat."))
                expectHeard("An alliance with King Roald? Interesting. We have no quarrel with Misthalin. I accept.")
                expectVarbit("ds2_lathas", 1)
                camelotToLanding()
                standAt(RELLEKKA_ROAD)
                // Every later talk takes the quest chooser if it shows: Brundt's Lunar Diplomacy after-quest talk
                // (Transcript: Lunar Diplomacy, "Talking to Brundt the Chieftain after the quest") wants him too
                // (whole quest 52166640823 step 1570); the others as a player picks it when it is there.
                talk("viking_brundt_child", at = BRUNDT, options = listOf(ifOffered("Speak about Dragon Slayer II"), "Ask about the dragon threat."))
                expectHeard("Pah! Outerlanders and their meetings. I will attend, but this better not take long. We have dragons to kill!")
                expectState(DragonSlayerII.LEADERS_GATHERED)
                varrockTeleport()
                talk("king_roald", at = ROALD, options = listOf(ifOffered("Speak about Dragon Slayer II"), "Talk about the dragon threat."))
                expectHeard("Good work gathering the other leaders. The meeting will begin shortly. Head into the dining room when you are ready.")
                talk("death_growncat_black_child", at = Ds2Leaders.BOB_AT, options = listOf(ifOffered("Speak about Dragon Slayer II")), scripted = true)
                expectHeard("It's not the dragons I'm worried about")
                locOp("ds2_varrock_door", "Open", near = Ds2Leaders.DINING_DOOR, radius = 1, expectDialogue = true, options = listOf("It's a good plan."))
                expectHeard("Good luck to us all.")
                expectNear(Ds2Leaders.OUTSIDE_DINING, radius = 1)
                expectState(DragonSlayerII.MEETING_DONE)
                talk("death_growncat_black_child", at = Ds2Leaders.BOB_AT, options = listOf(ifOffered("Speak about Dragon Slayer II")), scripted = true)
                expectHeard("So Galvek must die?")
                expectHeard("Hello, Bob.")
                expectState(DragonSlayerII.TO_THE_FLEET)
                relogValues("a world united")

                // The voyage and the wreck: Camelot's teleport to the bank, the wreck chapter's kit put on (end-game melee
                // with a dragonfire shield: Ds2WreckPlaythroughTest.GEAR; the Wiki's "Put on your dragonfire protection"),
                // then the runes back and its food; a walk to Torfinn in Rellekka, Brundt's ship through its four rounds to
                // the wreck, then the wreck's route across the three ships to Varrock's grand ship, each ship's dragon
                // fought on the way. Nothing was worn before this visit: Tristan's visit took the Vorkath kit off (run
                // 52172744301 fought the red dragon unarmed).
                camelotToSeers()
                with(bank) {
                    visit(SEERS_BOOTH, SEERS_BANK, "the wreck's kit on", radius = SEERS_BOOTH_RADIUS, carried = CARRIED_AFTER_VAULT,
                        take = WRECK_KIT, toWear = WRECK_KIT.map { it.first }, leave = CARRIED_AFTER_VAULT.map { it.first })
                    visit(SEERS_BOOTH, SEERS_BANK, "the voyage and the wreck: the runes back, food for the wreck's dragons",
                        radius = SEERS_BOOTH_RADIUS, take = VORKATH_RUNES, takeAfter = TO_WRECK, keepWorn = true)
                }
                expectWornKit("the wreck's dragons", WRECK_KIT.map { it.first })
                packCount("the voyage and the wreck")
                // The voyage's and the battle's checkpoints: a login on Brundt's ship puts the player ashore by Torfinn, in
                // the battle's squares on the wreck at 180-184 and on the grand ship's deck from 185.
                expectLoginRelocation(Ds2VoyageHooks.SHIP_X, Ds2VoyageHooks.SHIP_Z, Ds2Ungael.RELLEKKA, "a logout on Brundt's ship", level = Ds2VoyageHooks.SHIP_LEVEL)
                expectLoginRelocation(Ds2Battle.SQUARES_X, Ds2Battle.SQUARES_Z, Ds2VoyageHooks.WRECK, "the wreck is the battle's checkpoint (Ds2Battle)")
                expectLoginRelocation(Ds2Battle.SQUARES_X, Ds2Battle.SQUARES_Z, Ds2Battle.GRAND_SHIP_DECK, "from 185 the grand ship's deck is (Ds2Battle)")
                standAt(RELLEKKA_ROAD)
                standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1))
                // The boarding talk is in the timed run, as Ds2VoyagePlaythroughTest's board() is: it starts the assault (the crew
                // and the dragon), and a logout at sea is a leave (ashore by Torfinn, the ship free: that test's "a logout on the
                // voyage starts it over"). The runner's mid-relog would undo the move ashore and redo the talk from the empty deck.
                timedRun("the voyage: a logout at sea puts the player ashore") {
                    // The voyage chapter's own steps (Ds2VoyagePlaythroughTest): Torfinn shows no quest chooser here (runs
                    // 52169412912 and 52171107084 logged "not offered" at him).
                    with(Ds2VoyagePlaythroughTest) {
                        board()
                        takeCrates()
                        fourRounds(closeCrash = false)
                    }
                    expectHeard("I'll cover the rear.")
                    expectState(Ds2Voyage.WRECKED)
                    expectNear(Ds2VoyageHooks.WRECK, radius = 0, walkable = true)
                }
                relogValues("the wreck")
                for (step in Ds2Battle.ROUTE) {
                    val gate = Ds2Battle.GATE_STEPS.indexOf(step.index)
                    if (gate in Ds2Battle.SHIPS.indices) {
                        val ship = Ds2Battle.SHIPS[gate]
                        worldNpc(Ds2WreckPlaythroughTest.DRAGONS[gate], ship.dragonAt)
                        with(Ds2WreckPlaythroughTest) { crossing(step) }
                        expectMessage(Ds2WreckPlaythroughTest.GATE_REFUSALS[gate])
                        fightToDeath(Ds2WreckPlaythroughTest.DRAGONS[gate], CombatStats.END_GAME, at = ship.dragonAt, spawned = true, food = Ds2WreckPlaythroughTest.FOOD)
                        expectState(ship.kill)
                        expectMessage(ship.killed)
                    }
                    // Past the third ship, at the grand ship's rope (Quest Helper getToMainShip): 184 before climbing it.
                    if (step.index == Ds2Battle.GATE_STEPS.last()) expectState(Ds2Battle.AT_GRAND_SHIP)
                    // The wreck chapter's own crossing: each op from where the last one landed (a jump to a stone
                    // three tiles over water is clicked from there, not walked to).
                    with(Ds2WreckPlaythroughTest) { cross(step) }
                }
                expectState(Ds2Voyage.GRAND_SHIP)
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0, walkable = true)
                relogValues("Varrock's grand ship")
                runReadings(started)

                // The grand ship: Camelot's teleport off the deck to the bank, the waves' kit on (the ranged set, the rune
                // crossbow, the dragonfire shield, insulated boots: Wiki Part IV), the runes back with the first wave's
                // potions and food; a walk to Torfinn and the deck; Part III's four and the first wave; Camelot out again
                // (the Wiki's restock after wave one), Ahrim's and Earth Wave on autocast for the second.
                camelotToLanding()
                standAt(SEERS_BANK)
                // The voyage's supplies the rounds left: the bank won't take them ("Some of your items cannot be stored in the
                // bank.", run 52177099670) and nothing after the voyage uses them. Dropped (the paste's Wiki option) and the
                // water container destroyed (its only option, Wiki "Water container": "You can get another on the ship.").
                heldOp("ds2_swamppaste", "Drop")
                expectNotCarrying("ds2_swamppaste")
                heldOp("ds2_potion", "Drop")
                expectNotCarrying("ds2_potion")
                heldOp("ds2_water_container", "Destroy", settle = false)
                pauseButton(DESTROY_CONFIRM, DESTROY_YES)
                expectNotCarrying("ds2_water_container")
                // What the wreck left of hitpoints and prayer (run 52175343637 printed hp 55, prayer 9 at its dragons), put
                // right as a player does at the bank: a prayer potion drunk and food eaten.
                topUpAtBank(bank, "the waves", carried = CARRIED_AFTER_WRECK)
                with(bank) {
                    visit(SEERS_BOOTH, SEERS_BANK, "the waves' kit on", radius = SEERS_BOOTH_RADIUS,
                        take = WAVE_ONE_KIT, toWear = WAVE_ONE_KIT.map { it.first })
                    visit(SEERS_BOOTH, SEERS_BANK, "the first wave's runes, potions and food", radius = SEERS_BOOTH_RADIUS,
                        take = VORKATH_RUNES, takeAfter = WAVE_ONE_PACK, keepWorn = true)
                }
                packCount("the grand ship's first wave")
                setVarp("option_nodef", 1)
                setVarp("com_mode", GalvekFightTest.RAPID)
                toTheDeck()
                expectState(Ds2Voyage.GRAND_SHIP)
                expectWornKit("Part III's four and the first wave", WAVE_ONE_KIT.map { it.first })
                timedRun("Part III's four: a relog mid-fight is a leave") {
                    server("Part III's four, the one on the player first each time") { _ -> Ds2GrandShipPlaythroughTest.fightFour(checkNotNull(world), flags) }
                }
                expectState(Ds2Battle.WAVE_ONE_FIGHTING)
                timedRun("the first wave: a relog mid-wave is a leave") {
                    server("the first wave, off each fireball's tile") { _ ->
                        Ds2GrandShipPlaythroughTest.fightWave(checkNotNull(world), flags, deck, vortex, Ds2GrandShipPlaythroughTest.REACH,
                            Ds2GrandShipPlaythroughTest.WAVE_ONE, Ds2Battle.WAVE_TWO, brews = null, boost = Ds2GrandShipPlaythroughTest.RANGING)
                    }
                }
                expectState(Ds2Battle.WAVE_TWO)
                camelotToLanding()
                expectState(Ds2Battle.WAVE_TWO)
                standAt(SEERS_BANK)
                topUpAtBank(bank, "the second wave", carried = WAVE_CARRIED)
                with(bank) {
                    visit(SEERS_BOOTH, SEERS_BANK, "the second wave's kit on", radius = SEERS_BOOTH_RADIUS,
                        take = WAVE_TWO_KIT, toWear = WAVE_TWO_KIT.map { it.first })
                    visit(SEERS_BOOTH, SEERS_BANK, "the second wave's law runes, potions, runes and food", radius = SEERS_BOOTH_RADIUS,
                        take = LAW_ONLY, takeAfter = WAVE_TWO_PACK_WITH_LAW, keepWorn = true)
                }
                packCount("the grand ship's second wave")
                with(Ds2GrandShipPlaythroughTest) { autocastEarthWave { checkNotNull(world) } }
                toTheDeck()
                expectState(Ds2Battle.WAVE_TWO)
                expectWornKit("the second wave", WAVE_TWO_KIT.map { it.first })
                timedRun("the second wave: a relog mid-wave is a leave") {
                    server("the second wave, off each fireball's tile and out of the electric bolts") { _ ->
                        Ds2GrandShipPlaythroughTest.fightWave(checkNotNull(world), flags, deck, vortex, Ds2GrandShipPlaythroughTest.MAGIC_REACH,
                            Ds2GrandShipPlaythroughTest.WAVE_TWO, Ds2Finale.READY, Ds2GrandShipPlaythroughTest.WAVE_TWO_BREWS, boost = null,
                            alsoPray = listOf(Ds2GrandShipPlaythroughTest.MYSTIC_MIGHT))
                    }
                }
                expectState(Ds2Finale.READY)
                // The arrival scene the second wave's last kill opens (Ds2ArrivalSceneTest): its pages, clicked through.
                for (page in Ds2ArrivalSceneTest.ARRIVAL_PAGES + Ds2ArrivalSceneTest.HEROES_PAGES) pauseButton(page, -1)
                relogValues("the grand ship's waves")

                // Galvek: Camelot out (the smoke battlestaff gives the air runes), Galvek's kit on at the bank (the Wiki's
                // Part V: ranged, the rune crossbow, the anti-dragon shield, extended antifire, a ranging potion, brews and
                // super restores) with the runes and the charter's fare; Torfinn to the deck, Sir Tiffy, the fight through
                // his four phases, "End of the Battle" by Bob's grave; Camelot, the charter and a walk to Alec.
                camelotToLanding()
                standAt(SEERS_BANK)
                topUpAtBank(bank, "Galvek", carried = LAW_ONLY)
                with(bank) {
                    visit(SEERS_BOOTH, SEERS_BANK, "Galvek's kit on", radius = SEERS_BOOTH_RADIUS,
                        take = GALVEK_KIT, toWear = GALVEK_KIT.map { it.first })
                    visit(SEERS_BOOTH, SEERS_BANK, "Galvek's potions, the runes and the fare", radius = SEERS_BOOTH_RADIUS,
                        take = VORKATH_RUNES, takeAfter = GALVEK_PACK, keepWorn = true)
                }
                packCount("Galvek")
                setVarp("com_mode", GalvekFightTest.RAPID)
                server("the boss as the Wiki has him, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                toTheDeck()
                expectState(Ds2Finale.READY)
                expectWornKit("Galvek", GALVEK_KIT.map { it.first })
                heldOp(GalvekFightTest.EXTENDED_ANTIFIRE, "Drink")
                heldOp(GalvekFightTest.RANGING_POTION, "Drink")
                timedRun("Galvek's fight: a relog in it loses it, by design") {
                    worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
                    talk(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, at = Ds2Battle.GRAND_SHIP_LEADER, options = listOf(ifOffered("Speak about Dragon Slayer II")))
                    expectState(Ds2Finale.FIGHTING)
                    server("Galvek fought through his four phases as a player fights him") { _ -> Ds2GrandShipPlaythroughTest.fightGalvek(checkNotNull(world), deck) }
                    expectState(Ds2Finale.FINISHING)
                    expectNear(Ds2Finale.GRAVESIDE, radius = 1, walkable = true)
                    // "End of the Battle": Zorgoth, the player, six heroes.
                    pauseButton("chat_left:continue", -1)
                    pauseButton("chat_right:continue", -1)
                    repeat(Ds2GrandShipPlaythroughTest.HEROES) { pauseButton("chat_left:continue", -1) }
                }
                expectState(Ds2Finale.FINISHING)
                relogValues("Galvek")
                // A login by the grave at 205 plays the ending again (Ds2Finale's battle_ending leave hook): the relog's
                // ending clicked through as well, or the spell click is lost under it (run 52178739962, step 4673).
                pauseButton("chat_left:continue", -1)
                pauseButton("chat_right:continue", -1)
                repeat(Ds2GrandShipPlaythroughTest.HEROES) { pauseButton("chat_left:continue", -1) }

                // The reward: Camelot's teleport, a walk to Catherby's charter ship and the sea to Corsair Cove, west to the
                // Myths' Guild, Alec told it all.
                camelotToLanding()
                talk("alec_kincade", at = ALEC, options = listOf(ifOffered("Speak about Dragon Slayer II"), "Let's talk about my quest."))
                expectHeard("You tell Alec about your quest and all that you discovered.")
                expectComplete()
                relogValues("the reward")

                // The guild, the quest's reward (Wiki "Myths' Guild"): through the barrier, up its stairs to Jack on the
                // top floor for a mythical cape, the cape's teleport back down, the Mythic Statue to the basement, its
                // barrier to Ponts' side and back, the ladder up.
                standAt(GUILD_OUTSIDE)
                locOp(GUILD_BARRIER, "Pass", near = GUILD_BARRIER_AT, radius = 0, side = Side.North)
                expectNear(GUILD_INSIDE, radius = 0)
                locOp(GUILD_STAIRS, "Climb-up", near = GUILD_STAIRS_AT, radius = 0)
                expectNear(GUILD_FLOOR_ONE, radius = STAIRS_LANDING, walkable = true)
                locOp(GUILD_MID_STAIRS, "Climb-up", near = GUILD_MID_STAIRS_AT, radius = 0)
                expectNear(GUILD_FLOOR_TWO, radius = STAIRS_LANDING, walkable = true)
                buyFrom("myths_guild_cape_seller", MYTHICAL_CAPE, at = JACK)
                heldOp(MYTHICAL_CAPE, "Teleport")
                expectNear(CAPE_LANDING, radius = 3)
                standAt(GUILD_LADDER_OUT)
                locOp(GUILD_STATUE, "Enter", near = GUILD_STATUE_AT, radius = 1)
                expectNear(GUILD_STATUE_DOWN, radius = 0)
                standAt(BASEMENT_WAY)
                standAt(BASEMENT_SIDE)
                locOp(BASEMENT_BARRIER, "Pass", near = BASEMENT_BARRIER_AT, radius = 0, side = Side.West)
                expectNear(PONTS_SIDE, radius = 0)
                locOp(BASEMENT_BARRIER, "Pass", near = BASEMENT_BARRIER_AT, radius = 0, side = Side.East)
                expectNear(BASEMENT_SIDE, radius = 0)
                standAt(BASEMENT_WAY)
                standAt(GUILD_STATUE_DOWN)
                locOp(BASEMENT_LADDER, "Climb-up", near = BASEMENT_LADDER_AT, radius = 0)
                expectNear(GUILD_LADDER_OUT, radius = 0)
                relogValues("the guild")
                runReadings(started)
            }
        ) {
            world = this
        }
    }

    internal companion object {
        /** The mythical cape's Teleport (MythicalCapeScript.MYTHS_GUILD, teleport-jewellery: a module quests can't see). */
        val CAPE_LANDING = CoordGrid(2457, 2850, 0)
        /** The quests Dragon Slayer II's own requirements ask for, by their start checks (and their specs' requirements). */
        val PREREQUISITES =
            listOf(
                // Legends' Quest
                FAMILY_CREST, HEROES_QUEST, SHILO_VILLAGE, UNDERGROUND_PASS, WATERFALL_QUEST,
                // Heroes' Quest
                SHIELD_OF_ARRAV, LOST_CITY, MERLINS_CRYSTAL, DRAGON_SLAYER,
                // Shilo Village, Jungle Potion; Underground Pass, Biohazard
                JUNGLE_POTION, DRUIDIC_RITUAL, BIOHAZARD, PLAGUE_CITY,
                // Lunar Diplomacy and Dream Mentor; Eadgar's Ruse, Troll Stronghold
                FREMENNIK_TRIALS, RUNE_MYSTERIES, EADGARS_RUSE, TROLL_STRONGHOLD, DEATH_PLATEAU,
                // Animal Magnetism, Ghosts Ahoy
                ERNEST, PRIEST_IN_PERIL, RESTLESS_GHOST,
                // Bone Voyage; Client of Kourend; Icthlarin's Little Helper
                DIG_SITE, X_MARKS_THE_SPOT, GERTRUDES_CAT,
            )

        /**
         * The prerequisites with a reward added later (QuestRewardUpdates.UPDATES), by name: Rune Mysteries' and Merlin's
         * Crystal's and Lost City's XP, Shield of Arrav's and Ernest the Chicken's lamps. Only these: a lamp missing
         * anywhere else still shows.
         */
        val CAUGHT_UP = listOf(RUNE_MYSTERIES, SHIELD_OF_ARRAV, ERNEST, MERLINS_CRYSTAL, LOST_CITY)
        /** QuestRewardUpdates' saved bits, one per update granted. */
        const val CATCH_UP_VARP = "qmko_catchup"

        /** The account at the start: the whole requirement tree complete, the requirement skills, end-game combat. */
        fun PlaythroughBuilder.account() {
            for (quest in PREREQUISITES) completeOtherQuest(quest)
            // Plague City's end state as a player who read its reward scroll holds it: Ardougne Teleport learned (30).
            // At 29 with no scroll held or banked, the login takes it as read (PlagueCity.migrateScrollRead).
            setOtherQuestState(PLAGUE_CITY, PlagueCity.SCROLL_READ)
            // X Marks the Spot's ending moves Veos out of Lumbridge (XMarksTheSpot.showVeos, at the end and at every login):
            // the value a player who finished it has, which completeOtherQuest's completion vars (raise-only) can't lower.
            setVarbit("veos_lumbridge_vis", 0)
            requirements()
            // The newer rewards of the prerequisites that have one (QuestRewardUpdates) came with their completion, as
            // for a player who did them since: the login's catch-up (lamps, XP) has nothing left to give. After
            // requirements(), which sets the bits of its own nested quests only.
            setVarp(CATCH_UP_VARP, CAUGHT_UP.fold(0) { bits, quest -> bits or (1 shl checkNotNull(QuestRewardUpdates.updateFor(quest)).bit) })
            setCombatStats(CombatStats.END_GAME)
            // The insulated boots' own requirement (Ds2GrandShipPlaythroughTest's): 37 Slayer, no combat level.
            setLevel("slayer", Ds2GrandShipPlaythroughTest.INSULATED_BOOTS_SLAYER)
        }

        /**
         * What the player brings to the start, bought or banked beforehand (each "granted" line is in the report): the
         * boat's fare to Karamja, a pickaxe for the lair's blockage, a digsite pendant for Fossil Island (Bone Voyage's
         * destination), the runes for Falador's teleport (towards Port Sarim) and Camelot's (to the bank), a weapon for the
         * Spawn (worn), and what earlier quests left the player with: Lunar Diplomacy's Seal of Passage and Icthlarin's
         * Little Helper's catspeak amulet (worn); both go into the bank at the first visit.
         */
        fun PlaythroughBuilder.brought() {
            give("bronze_pickaxe")
            give("coins", SARIM_FARE)
            give(DIGSITE_PENDANT)
            for ((rune, count) in RUNES) give(rune, count)
            give(SPAWN_WEAPON)
            wear(SPAWN_WEAPON)
            give(SEAL)
            give(CATSPEAK)
            wear(CATSPEAK)
        }

        /** Camelot's teleport from carried runes, and a walk into Seers' bank. */
        fun PlaythroughBuilder.camelotToSeers() {
            ifButton("magic_spellbook:camelot_teleport")
            idle(TELEPORT_TICKS)
            expectNear(CAMELOT_LANDING, radius = 1)
            standAt(SEERS_BANK)
        }

        /**
         * Fossil Island by the digsite pendant's Rub ([pendant]: its charges now): it lands on the House on the Hill's
         * upper floor (jewellery.tsv), Bone Voyage done.
         */
        fun PlaythroughBuilder.toFossilIsland(pendant: String) {
            heldOp(pendant, "Rub", options = listOf("Fossil Island"))
            expectNear(FOSSIL_PENDANT, radius = PENDANT_RADIUS)
        }

        /** Camelot's teleport, the player left where it lands (the walk on is the next step's). */
        fun PlaythroughBuilder.camelotToLanding() {
            ifButton("magic_spellbook:camelot_teleport")
            idle(TELEPORT_TICKS)
            expectNear(CAMELOT_LANDING, radius = 1)
        }

        /** Varrock's teleport from carried runes (1 law, 3 air, 1 fire), and its landing. */
        fun PlaythroughBuilder.varrockTeleport() {
            ifButton("magic_spellbook:varrock_teleport")
            idle(TELEPORT_TICKS)
            expectNear(VARROCK_LANDING, radius = 2)
        }

        /** The pack as it leaves a bank, slot by slot used and free, for the run's log. */
        fun PlaythroughBuilder.packCount(leg: String) {
            server("pack count, $leg") { player ->
                val free = player.inv.indices.count { player.inv[it] == null }
                println("pack count, $leg: ${player.inv.size - free} slots used, $free free")
            }
        }

        /**
         * A chapter's end: its values printed (the quest's stage and each varbit of [RELOG_VARBITS]), then a relog, which
         * the strict check fails on any saved value that changes.
         */
        fun PlaythroughBuilder.relogValues(chapter: String) {
            server("relog values, $chapter") { player ->
                val types = PlaythroughTypes.deps.varBitTypes.types
                val values = RELOG_VARBITS.joinToString { "$it ${player.vars[types.getValue(PlaythroughNames.varbit(it))]}" }
                println("relog values, $chapter: $values")
            }
            relog()
        }

        /** From Fossil Island's landing: the built rowboat to Lithkren, the courtyard's stairs, the trapdoor, the dungeon. */
        fun PlaythroughBuilder.lithkrenAgain() {
            locOp("fossil_rowboat_lithkren", "Travel", near = ROWBOAT)
            expectMessage("You board the boat and travel to Lithkren.")
            expectNear(DragonSlayerII.LITHKREN_LANDING, radius = 0)
            locOp("ds2_lithkren_surface_staircase_1", "Climb-up", near = LITHKREN_STAIRS)
            expectLevel(1)
            locOp("ds2_lithkren_surface_trapdoor_1", "Climb-down", near = LITHKREN_TRAPDOOR)
            expectLevel(0)
            locOp("ds2_lithkren_surface_staircase_down", "Climb-down", near = LITHKREN_STAIRS_DOWN)
            expectNear(LITHKREN_DUNGEON, radius = 3)
        }

        /**
         * Before [fight]: [kit] and nothing else really worn (a refused Wear, a visit that kept nothing on or a piece left
         * on from an earlier kit fails here, by name), and what is worn, the hitpoints and the prayer points printed for the run's log.
         */
        /**
         * At Seers' bank before [fight]'s trip: everything in ([carried] left there), then [TOP_UP] out, the prayer potion's
         * four doses drunk and the food eaten, as a player puts a fight's leftover hitpoints and prayer right. The empty
         * vial is stock: the next visit puts it back.
         */
        fun PlaythroughBuilder.topUpAtBank(bank: KitBank, fight: String, carried: List<Pair<String, Int>>) {
            with(bank) {
                visit(SEERS_BOOTH, SEERS_BANK, "$fight: hitpoints and prayer back", radius = SEERS_BOOTH_RADIUS, carried = carried,
                    take = TOP_UP, leave = carried.map { it.first })
            }
            // A dose or a bite at a time, each after the last one's delay (Herblore's DRINK_DELAY, food's the same).
            for (dose in 4 downTo 1) {
                heldOp("${dose}dose$TOP_UP_PRAYER", "Drink")
                idle(Ds2GrandShipPlaythroughTest.DRINK_GAP)
            }
            repeat(TOP_UP_FOOD) {
                heldOp(Ds2WreckPlaythroughTest.FOOD, "Eat")
                idle(Ds2GrandShipPlaythroughTest.DRINK_GAP)
            }
            expectNotCarrying(Ds2WreckPlaythroughTest.FOOD)
        }

        fun PlaythroughBuilder.expectWornKit(fight: String, kit: List<String>) {
            server("$fight: the kit really worn") { player ->
                val wornIds = player.worn.indices.mapNotNull { player.worn[it]?.id }
                val missing = kit.filter { PlaythroughNames.obj(it) !in wornIds }
                val extra = wornIds.filter { id -> kit.none { PlaythroughNames.obj(it) == id } }
                println("DS2-WHOLE kit at $fight: worn ids $wornIds; hp ${player.hitpoints}, prayer ${player.stat(stats.prayer)} of ${player.statBase(stats.prayer)}")
                check(missing.isEmpty() && extra.isEmpty()) { "$fight: not worn: $missing; worn but not the kit's: ids $extra (worn ids $wornIds)" }
            }
        }

        /** A walk to Torfinn at Rellekka's docks and his boat to the grand ship's deck (the battle's own way back). */
        fun PlaythroughBuilder.toTheDeck() {
            standAt(RELLEKKA_ROAD)
            with(Ds2GrandShipPlaythroughTest) { byTorfinn(teleport = false) }
        }

        /** The run's time and the heap so far, for the time limit and the 4096 MB heap. */
        fun PlaythroughBuilder.runReadings(started: Long) {
            server("the run's time and heap") { _ ->
                val rt = Runtime.getRuntime()
                val usedMb = (rt.totalMemory() - rt.freeMemory()) / MB
                println("DS2-WHOLE readings: ${(System.nanoTime() - started) / 1_000_000} ms, heap used $usedMb MB of ${rt.maxMemory() / MB} MB")
            }
        }

        /** The Port Sarim seamen's fare (PiratesTreasure's FARE). */
        const val SARIM_FARE = 30
        const val DIGSITE_PENDANT = "necklace_of_digsite_5"
        const val PENDANT_AFTER_ONE = "necklace_of_digsite_4"

        /**
         * Falador's teleport (1 law, 3 air, 1 water) and Camelot's (1 law, 5 air), StrictTransports' costs. No cast takes
         * runes while infinite runes are on (MagicRuneManager.attemptCast, the default), so these stay carried.
         */
        val RUNES = listOf("lawrune" to 2, "airrune" to 3 + CAMELOT_AIR, "waterrune" to 1)
        /** The runes taken for Lunar Isle: Falador's water rune stays in the bank (a slot the dream vial needs). */
        val CAMELOT_RUNES = RUNES.filter { it.first != "waterrune" }
        val FALADOR_LANDING = CoordGrid(2964, 3378, 0)
        /** Elvarg's lair wall (DragonSlayerCrandorPlaythroughTest.WALL) and its loc. */
        val LAIR_WALL_AT = CoordGrid(2846, 9636, 0)
        const val LAIR_WALL = "dragon_slayer_qip_stalagtite_jump"

        const val PENDANT_AFTER_TWO = "necklace_of_digsite_3"
        const val SEAL = "lunar_seal_of_passage"
        const val CATSPEAK = "twocats_amuletofcatspeak"

        /** Chapter 4's way to Sophanem: the two carpets' fares (200 coins a ride), the Shantay pass, a ring of dueling. */
        const val DUELING_RING = "ring_of_dueling_8"
        val TO_SOPHANEM = listOf("coins" to 400, "shantay_pass" to 1, DUELING_RING to 1)
        /** The ring's Emir's Arena landing and its spread (jewellery.tsv). */
        val EMIRS_ARENA = CoordGrid(3315, 3235, 0)
        const val DUELING_RADIUS = 2

        /** Robert's kit, worn from the bank ([DragonSlayerIIPlaythroughTest.ROBERT_KIT]). */
        val ROBERT_WORN = ROBERT_KIT.armour + ROBERT_KIT.weapon
        /**
         * Taken with the kit on: Robert's food, the potion's goutweed and astral rune and tools, the brazier's tinderbox.
         * With the seal and [CAMELOT_RUNES] that is 27: the Oneiromancer's dream vial needs the 28th slot
         * (Ds2Dream.talkLunarIsle gives none to a full pack), so one fish fewer than the chapter test's.
         */
        val TO_LUNAR_ISLE =
            listOf(
                ROBERT_KIT.food to ROBERT_FOOD - 1,
                "eadgar_goutweed_herb" to 1,
                "astralrune" to 1,
                "hammer" to 1,
                "pestle_and_mortar" to 1,
                "tinderbox" to 1,
            )

        /**
         * Into the bank after chapter 4, in pack order: the seal visit's quest items, taken back from the last bank slot
         * down (the stock before them was used up or is stock); Robert's kit worn is stock.
         */
        val CARRIED_AFTER_LUNAR =
            listOf(
                "airrune" to RUNES.first { it.first == "airrune" }.second,
                "lawrune" to RUNES.first { it.first == "lawrune" }.second,
                SEAL to 1,
            )

        /** The quest's Vorkath kit worn (VorkathStrictRouteTest.GEAR): the armour, the crossbow and its bolts. */
        val VORKATH_WORN: List<String> =
            VorkathStrictRouteTest.GEAR.let { g -> g.armour + g.weapon + checkNotNull(g.ammo) }

        /**
         * Camelot's teleport runes, taken back from the bank for Ungael: the air runes are Crumble Undead's too (no cast
         * takes runes while infinite runes are on), the law runes are for the teleport off the island.
         */
        val VORKATH_RUNES = listOf(RUNES.first { it.first == "airrune" }, RUNES.first { it.first == "lawrune" })

        /**
         * Packed with the kit on (VorkathStrictRouteTest.KIT): food, prayer potions, anti-venoms, the antifire, and
         * Crumble Undead's earth and chaos runes. With [VORKATH_RUNES] that is [VORKATH_FOOD] + 10 = 25 slots, so the
         * lab's notes, key piece and cavern key fit even if he eats nothing.
         */
        /**
         * Into the bank after Ungael, in pack order: the teleport runes in slots 0 and 1 (taken from the last bank slot
         * down: the law runes were deposited after the air runes), then the lab's finds in the order found (the notes,
         * then the chest's key piece and cavern key). The Vorkath kit, what is left of the pack and its potions' smaller
         * doses and vials are stock.
         */
        val CARRIED_AFTER_UNGAEL: List<Pair<String, Int>> =
            VORKATH_RUNES.reversed() + listOf("ds2_ungael_notes_1" to 1, "dragonkin_key_frem" to 1, "ancient_cavern_key" to 1)
        val LEFT_AFTER_UNGAEL = listOf("ds2_ungael_notes_1", "dragonkin_key_frem", "ancient_cavern_key")

        /** Morytania's ghosts are heard with it worn (Sarah Corvo); taken from the bank. */
        const val GHOSTSPEAK = "amulet_of_ghostspeak"

        /**
         * Tristan's piece: the amulet, Ava's orb makings (a glassblowing pipe, a dragonstone, 2 molten glass), the spade,
         * Port Phasmatys's toll (2 ecto-tokens; leaving is free) and Varrock's fire rune. With the runes taken back that
         * is 12 slots.
         */
        val TO_TRISTAN =
            listOf(
                GHOSTSPEAK to 1,
                "glassblowingpipe" to 1,
                "dragonstone" to 1,
                "molten_glass" to 2,
                "spade" to 1,
                "ectotoken" to 2,
                "firerune" to 1,
            )
        /**
         * Into the bank after Tristan's dig, in pack order. The amulet's slot 0 took the census book and, once that was
         * handed back, Ava's inert orb (the glass and dragonstone it was made from had emptied 2 to 4), then the finished
         * orb; the piece dug up took slot 2. The runes come after, as taken (the air runes from the last bank slot).
         */
        val CARRIED_AFTER_TRISTAN: List<Pair<String, Int>> =
            listOf("ds2_orb" to 1, "dragonkin_key_mory" to 1) + VORKATH_RUNES
        val LEFT_AFTER_TRISTAN = listOf("ds2_orb", "dragonkin_key_mory")

        /**
         * Camorra's piece: a charter's fare from Catherby to Kourend (Land's End's 2200, the dearest of its two ports;
         * charter.tsv) and a lit torch for the crypt. With the runes that is 4 slots, 5 with the piece, and the 4 busts
         * held at once at the tomb make 9.
         */
        val TO_CAMORRA = listOf("coins" to CHARTER_FARE, "torch_lit" to 1)
        const val CHARTER_FARE = 2200

        /**
         * Into the bank after the crypt, in pack order: the runes in slots 0 and 1 (the law runes from the last bank
         * slot), then Camorra's piece in a slot the busts had held. The coins and the torch are stock.
         */
        val CARRIED_AFTER_CAMORRA: List<Pair<String, Int>> =
            VORKATH_RUNES.reversed() + listOf("dragonkin_key_zeah" to 1)
        val LEFT_AFTER_CAMORRA = listOf("dragonkin_key_zeah")

        /** The maze's food, eaten below [StrictWalkDs2MazeTest.EAT_BELOW] hitpoints. */
        const val MAZE_FOOD = "shark"

        /**
         * The Karamjan piece: a fare to Karamja (Catherby's charters to Brimhaven and Musa Point are 480, charter.tsv;
         * 100 over), an axe and a machete for the Kharazi border (JungleCutting), 17 sharks. With the runes that is 22
         * slots: the border's logs (0 to 2 a cut, a slot each) and the piece fit.
         */
        val TO_KARAMJA = listOf("coins" to 580, "bronze_axe" to 1, "machette" to 1, MAZE_FOOD to 17)

        /**
         * What the border's cuts leave (JungleCutting: 0 to 2 logs a cut), stocked: the next visit deposits however many
         * there are onto their own slot (noted, as Feature.NotedGathering hands them over: the bank un-notes a deposit, and KitBank counts a stock item's note as stock), and its carried list (stock left out) needs no count of them.
         */
        val CUT_LEFTOVERS = listOf("logs" to 2)

        /** One cut through the Kharazi border: [loc] at [at], cut from [from], landing on [lands] (JungleCutting.farSide). */
        data class Cut(val loc: String, val at: CoordGrid, val from: CoordGrid, val lands: CoordGrid)

        /** The border's north side, on the way from Brimhaven, above the Karamjan Temple's cave. */
        val BORDER_NORTH = CoordGrid(2939, 2943, 0)

        /**
         * The fewest cuts from [BORDER_NORTH] into the jungle (RfdWaysTest.wayThrough's planning, read off the map): a
         * 2x2 tree, which puts the player on the tile just past it (a bush's), then the tree south of that.
         */
        val BORDER_CUTS =
            listOf(
                Cut("kharazi_jungle_tree2", CoordGrid(2938, 2941, 0), BORDER_NORTH, CoordGrid(2939, 2940, 0)),
                Cut("kharazi_jungle_tree1", CoordGrid(2939, 2939, 0), CoordGrid(2939, 2940, 0), CoordGrid(2939, 2938, 0)),
            )

        /**
         * Into the bank after the temple, in pack order: the runes as the Karamjan visit took them, then the Karamjan piece.
         * Quest items come back from the last bank slot down, so a pair comes back the other way round from how it went
         * in: in law, air (after Camorra), out air, law (run 52157635621). The order matters: a deposit puts quest items
         * after the stock in the order carried, and the later visits' clicks are worked out from those slots.
         */
        val CARRIED_AFTER_KARAMJA: List<Pair<String, Int>> =
            VORKATH_RUNES + listOf("dragonkin_key_karam" to 1)

        const val PENDANT_AFTER_THREE = "necklace_of_digsite_2"
        const val PENDANT_AFTER_FOUR = "necklace_of_digsite_1"

        /**
         * The forge's and the vault's quest items, back from the bank: the runes, the pendant (two Rubs left), the four
         * pieces and Ungael's ancient key. They come out from the last bank slot down (an emptied slot closes up, so a
         * deposit goes last): the Karamjan piece, the runes just put in (law, air: in as air, law), Camorra's and Tristan's pieces, the
         * ancient key and Ungael's piece, the pendant: slots 0 to 7.
         */
        val TO_FORGE_QUEST: List<Pair<String, Int>> =
            VORKATH_RUNES +
                listOf(
                    PENDANT_AFTER_TWO to 1,
                    "dragonkin_key_frem" to 1,
                    "dragonkin_key_mory" to 1,
                    "dragonkin_key_zeah" to 1,
                    "dragonkin_key_karam" to 1,
                    "ancient_cavern_key" to 1,
                )

        /**
         * The forge's stock: the hammer for the anvil, Fire Wave's fire and blood runes (1 blood, 5 fire, 5 air; its air
         * runes are carried), an antifire for the cavern's mithril dragons (the ward is worn), 10 sharks. One cast's runes:
         * no cast takes runes while infinite runes are on (MagicRuneManager.attemptCast, the default), as for the grand
         * ship's Earth Wave; the fire runes serve Varrock's teleport after. With the quest items, 22 slots.
         */
        val TO_FORGE = listOf("hammer" to 1, "firerune" to 5, "bloodrune" to 1, VorkathStrictRouteTest.ANTIFIRE to 1, MAZE_FOOD to 10)

        /**
         * Into the bank after the vault, in pack order: the four pieces became the key (gone into the doors), the ancient
         * key went into the mithril door; the law and air runes stay in slots 1 and 2, the pendant in slot 7.
         */
        val CARRIED_AFTER_VAULT: List<Pair<String, Int>> = VORKATH_RUNES.reversed() + listOf(PENDANT_AFTER_FOUR to 1)

        /**
         * The wreck's food: Ds2WreckPlaythroughTest's, for its three dragons. With the runes, 22 slots: the voyage's four
         * crates need four free.
         */
        val TO_WRECK = listOf(Ds2WreckPlaythroughTest.FOOD to Ds2WreckPlaythroughTest.FOOD_COUNT)
        /** The bank's top-up before each of the last three trips: a prayer potion (4 doses) and food. */
        const val TOP_UP_PRAYER = "prayerrestore"
        const val TOP_UP_FOOD = 4
        val TOP_UP: List<Pair<String, Int>> = listOf("4dose$TOP_UP_PRAYER" to 1, Ds2WreckPlaythroughTest.FOOD to TOP_UP_FOOD)
        /** The wreck chapter's worn kit (Ds2WreckPlaythroughTest.GEAR), in wear order, the weapon last. */
        val WRECK_KIT: List<Pair<String, Int>> = (Ds2WreckPlaythroughTest.GEAR.armour + Ds2WreckPlaythroughTest.GEAR.weapon).map { it to 1 }

        /**
         * Into the bank after the wreck, in pack order: the runes as the voyage's visit took them (in as law, air after the
         * vault, so the air slot was the higher and air came out first). The voyage's paste, potions and water container
         * are dropped and destroyed before it (the bank won't take them); the hammer is stock.
         */
        val CARRIED_AFTER_WRECK: List<Pair<String, Int>> = VORKATH_RUNES
        /** The destroy box (ProtectedAccess.confirmDestroy: components.confirmdestroy_pbutton) and its Yes (subcomponent 1). */
        const val DESTROY_CONFIRM = "confirmdestroy:universe"
        const val DESTROY_YES = 1

        /** The waves' worn kit (Ds2GrandShipPlaythroughTest.WAVE_GEAR) in wear order, the bolts last with their count. */
        val WAVE_ONE_KIT: List<Pair<String, Int>> =
            Ds2GrandShipPlaythroughTest.WORN.map { it to 1 } + listOf(checkNotNull(Ds2GrandShipPlaythroughTest.WAVE_GEAR.ammo) to CombatGear.AMMO)
        /** 28 slots: the runes, the four potions, the waves test's 22 food. */
        val WAVE_ONE_PACK: List<Pair<String, Int>> =
            Ds2GrandShipPlaythroughTest.WAVE_PACK.map { it to 1 } +
                listOf(Ds2GrandShipPlaythroughTest.WAVE_GEAR.food to Ds2GrandShipPlaythroughTest.WAVE_ONE_FOOD)

        /** The runes, out to the restock: law first (the higher bank slot when they were taken back). */
        val WAVE_CARRIED: List<Pair<String, Int>> = VORKATH_RUNES.reversed()
        /** The second wave's worn kit (Ahrim's, the smoke battlestaff), in wear order. */
        val WAVE_TWO_KIT: List<Pair<String, Int>> = Ds2GrandShipPlaythroughTest.WAVE_TWO_WORN.map { it to 1 }
        /**
         * The law runes alone for the second wave: the smoke battlestaff gives the air runes, so Camelot's teleport after
         * the wave needs one slot. The waves test's pack fills 28 without it: one anglerfish fewer here.
         */
        val LAW_ONLY: List<Pair<String, Int>> = VORKATH_RUNES.filter { it.first == "lawrune" }
        val WAVE_TWO_PACK_WITH_LAW: List<Pair<String, Int>> =
            Ds2GrandShipPlaythroughTest.WAVE_TWO_PACK.map { (name, n) -> if (name == Ds2GrandShipPlaythroughTest.WAVE_GEAR.food) name to n - 1 else name to n }

        /** Galvek's worn kit (GalvekFightTest.PART_V: GEAR's armour and crossbow), in wear order, the bolts last. */
        val GALVEK_KIT: List<Pair<String, Int>> =
            (GalvekFightTest.GEAR.armour + GalvekFightTest.GEAR.weapon).map { it to 1 } +
                listOf(checkNotNull(GalvekFightTest.GEAR.ammo) to CombatGear.AMMO)
        /**
         * The fare to Alec after the fight: Catherby's charter to Corsair Cove (charter.tsv, 1000), the Wiki's way to the
         * Myths' Guild ("Charter ship - to Corsair Cove and run west"); Castle Wars has no way on foot to it.
         */
        const val CORSAIR_FARE = 1000
        /** The brews left out of Galvek's pack for the law and air runes and the coins. */
        const val GALVEK_BREWS_OUT = 3

        /** Wiki "Mythical cape": 10,000 coins from Jack, in the Myths' Guild's top floor store. */
        const val MYTHICAL_CAPE = "mythical_cape"
        const val CAPE_PRICE = 10_000

        /**
         * The Myths' Guild (Ds2MythsGuildTest's locs and tiles): the barrier south of Alec, the stairs up (south-east
         * corner) and the middle stairs to the top floor (LadderFallback climbs them), Jack's spawn there, the Mythic
         * Statue and the basement's ladder back up, the basement's barrier to Ponts' side; the basement's walk, 85 tiles
         * on the live map, with a waypoint.
         */
        const val GUILD_BARRIER = "ds2_guild_bridge_entrance"
        val GUILD_BARRIER_AT = CoordGrid(2457, 2861, 0)
        val GUILD_OUTSIDE = CoordGrid(2457, 2862, 0)
        val GUILD_INSIDE = CoordGrid(2457, 2860, 0)
        const val GUILD_STAIRS = "ds2_guild_stairs_up"
        val GUILD_STAIRS_AT = CoordGrid(2455, 2836, 0)
        val GUILD_FLOOR_ONE = CoordGrid(2457, 2840, 1)
        const val GUILD_MID_STAIRS = "ds2_guild_mid_stairs"
        val GUILD_MID_STAIRS_AT = CoordGrid(2450, 2847, 1)
        val GUILD_FLOOR_TWO = CoordGrid(2450, 2848, 2)
        /** LadderFallback lands beside the paired stairs: within this of the floor's tile at their foot. */
        const val STAIRS_LANDING = 5
        val JACK = CoordGrid(2451, 2847, 2)
        const val GUILD_STATUE = "ds2_guild_statue_entrance"
        val GUILD_STATUE_AT = CoordGrid(2456, 2846, 0)
        val GUILD_STATUE_DOWN = CoordGrid(1937, 9010, 1)
        val GUILD_LADDER_OUT = CoordGrid(2457, 2849, 0)
        const val BASEMENT_LADDER = "ds2_guild_dungeon_ladder"
        val BASEMENT_LADDER_AT = CoordGrid(1937, 9009, 1)
        const val BASEMENT_BARRIER = "ds2_guild_dungeon_entrance"
        val BASEMENT_BARRIER_AT = CoordGrid(1968, 8986, 1)
        val BASEMENT_SIDE = CoordGrid(1967, 8986, 1)
        val PONTS_SIDE = CoordGrid(1969, 8986, 1)
        val BASEMENT_WAY = CoordGrid(1946, 8989, 1)

        /**
         * Waypoints on the long walks to the leaders and to Rellekka (the strict walker's reach is about 96 tiles): tiles
         * of the way on foot on the live map (doors opened, no multiloc rows), about a third to half way along.
         */
        val FALADOR_ROAD = listOf(CoordGrid(3097, 3421, 0), CoordGrid(2966, 3380, 0))
        val ARDOUGNE_ROAD = CoordGrid(2641, 3415, 0)
        val RELLEKKA_ROAD = CoordGrid(2659, 3559, 0)
        /**
         * Part V's pack (GalvekFightTest.packPartV): the set's sharks and the prayer potions (PART_V.pack), the extended
         * antifire, a ranging potion, brews, restores; the fare. 28 slots with the law and air runes: three brews fewer than
         * the chapter's 16 make room for the runes and the coins (the Wiki's "remaining slots" are brews and restores).
         */
        val GALVEK_PACK: List<Pair<String, Int>> =
            listOf(
                GalvekFightTest.GEAR.food to CombatGear.FOOD,
                "4doseprayerrestore" to GalvekFightTest.PART_V.restores,
                GalvekFightTest.EXTENDED_ANTIFIRE to 1,
                GalvekFightTest.RANGING_POTION to 1,
                "4dose${Brews().brew}" to GalvekFightTest.BREWS - GALVEK_BREWS_OUT,
                "4dose${Brews().restore}" to GalvekFightTest.SUPER_RESTORES,
                "coins" to CORSAIR_FARE + CAPE_PRICE,
            )
        /**
         * The grand ship's and Galvek's bank stock: the waves test's own (gear, bolts, runes, each potion at every dose, food)
         * and Galvek's kit and pack apart, each with one to spare: what a fight brings back is counted on by no visit.
         */
        val END_STOCK: List<Pair<String, Int>> =
            Ds2GrandShipPlaythroughTest.BANK_STOCK + listOf(Ds2GrandShipPlaythroughTest.WAVE_GEAR.food to WAVE_ONE_PACK.last().second) +
                (GALVEK_KIT + GALVEK_PACK).map { (name, n) -> name to n + 1 }

        /** The whirlpool in the lake above Baxtorian Falls (map), the shore tile north of it, its search radius. */
        val WHIRLPOOL = CoordGrid(2512, 3508, 0)
        val WHIRLPOOL_SHORE = CoordGrid(2512, 3511, 0)
        /** The Barbarian Outpost's gate road: the long walk from Seers' in two. */
        val BARBARIAN_OUTPOST = CoordGrid(2536, 3572, 0)
        const val WHIRLPOOL_REACH = 3
        /** BarbarianWhirlpool's landing in the Ancient Cavern. */
        val CAVERN_ARRIVAL = CoordGrid(1768, 5366, 1)
        /** The orb room's door (ds2_mithril_door). */
        val ORB_ROOM_DOOR = CoordGrid(1555, 4875, 0)
        /** The forge's three dragon heads and where each is cast at from: open tiles reached from the orb room's door (the chapter test's west and east tiles, which it teleports to, are blocked on the map). */
        val FORGE_HEADS = listOf(Triple("ds2_dragon_head_west", -1, 0), Triple("ds2_dragon_head_north", -2, 0), Triple("ds2_dragon_head_east", -1, 0))

        /** Printed at each chapter's relog: the quest's stage and the four pieces' varbits. */
        val RELOG_VARBITS = listOf("ds2", "ds2_mory", "ds2_zeah", "ds2_karam", "ds2_frem")

        /** The Karamjan Temple's stairs up (the chapter test's). */
        val MAZE_STAIRS = CoordGrid(2846, 9293, 0)

        val VARROCK_LANDING = CoordGrid(3213, 3424, 0)
        /** Mort Myre's gate from Canifis's side (NatureSpirit.swampGate; PostQuestPassagesTest). */
        const val SWAMP_GATE = "mortmyre_metalgateclosed_l"
        val SWAMP_GATE_AT = CoordGrid(3444, 3458, 0)

        /** One fewer than the route kit's 16 (VorkathStrictRouteTest.KIT), for the lab's third find. */
        const val VORKATH_FOOD = 15

        /** The lab's three finds: the notes, the key piece and the ancient cavern key. */
        const val LAB_FINDS = 3

        /**
         * What a fight leaves of the pack's potions, stocked so it stacks onto slots already there (KitBank): every
         * smaller dose and the empty vial, each never taken.
         */
        val POTION_LEFTOVERS: List<Pair<String, Int>> =
            ((1..3).flatMap { listOf("${it}doseprayerrestore", "${VorkathStrictRouteTest.VENOM_CURE}$it", "${it}dose4antidragon") } +
                "vial_empty").map { it to 2 }

        val VORKATH_PACK: List<Pair<String, Int>> =
            listOf(
                VorkathStrictRouteTest.GEAR.food to VORKATH_FOOD,
                "4doseprayerrestore" to VorkathStrictRouteTest.KIT.restores,
                VorkathStrictRouteTest.VENOM_CURE + "4" to VorkathStrictRouteTest.VENOM_CURE_POTIONS,
                VorkathStrictRouteTest.ANTIFIRE to VorkathStrictRouteTest.ANTIFIRES,
            ) + VorkathStrictRouteTest.CRUMBLE_RUNES.filter { it.first != "airrune" }

        /**
         * The bank, stocked once with what a player buys or fetches again: each line with one spare that stays. Every
         * visit's take is added up, since a visit counts on nothing coming back.
         */
        val BANK_STOCK: List<Pair<String, Int>> =
            (BOAT_KIT + TO_SOPHANEM + ROBERT_WORN.map { it to 1 } + TO_LUNAR_ISLE +
                VORKATH_WORN.map { it to (if (it == VorkathStrictRouteTest.GEAR.ammo) CombatGear.AMMO else 1) } + VORKATH_PACK +
                TO_TRISTAN + TO_CAMORRA + TO_KARAMJA + TO_FORGE + WRECK_KIT + TO_WRECK + TOP_UP + TOP_UP + TOP_UP + END_STOCK)
                .groupBy({ it.first }, { it.second })
                .map { (obj, counts) -> obj to counts.sum() + 1 }
                .let { stock -> stock + (POTION_LEFTOVERS + CUT_LEFTOVERS).filter { left -> stock.none { it.first == left.first } } }

        /**
         * What the player carries into Seers' bank after chapter 2, in pack order and then worn: the fare is paid, the
         * notes took its slot, the pendant has one Rub less; the seal took the scimitar's slot once it was worn.
         */
        val CARRIED_AT_SEERS =
            listOf(
                "bronze_pickaxe" to 1,
                "ds2_crandor_notes" to 1,
                PENDANT_AFTER_ONE to 1,
                *RUNES.toTypedArray(),
                SEAL to 1,
                CATSPEAK to 1,
                SPAWN_WEAPON to 1,
            )

        /** Left in the bank: the pickaxe and the whip have done their part; the seal and amulet wait for chapter 4. */
        val LEFT_AT_SEERS = listOf("bronze_pickaxe", SPAWN_WEAPON, SEAL, CATSPEAK)

        /**
         * Into the bank after chapter 3, in pack order (the hammer and saw are stock): the diary in the first plank's slot,
         * then what the first visit gave back from its last bank slot down, the pendant with two Rubs less.
         */
        val CARRIED_AFTER_LITHKREN =
            listOf(
                "lithkren_diary" to 1,
                "waterrune" to 1,
                "airrune" to RUNES.first { it.first == "airrune" }.second,
                "lawrune" to RUNES.first { it.first == "lawrune" }.second,
                PENDANT_AFTER_TWO to 1,
                "ds2_crandor_notes" to 1,
            )
        val LEFT_AFTER_LITHKREN = listOf("lithkren_diary", PENDANT_AFTER_TWO, "ds2_crandor_notes")

        /**
         * Into the bank after the Sphinx: the ring with one charge less, the runes as taken (last bank slot first), the
         * amulet worn; the coins and the pass are spent.
         */
        val CARRIED_AFTER_SPHINX =
            listOf(
                "ring_of_dueling_7" to 1,
                "lawrune" to RUNES.first { it.first == "lawrune" }.second,
                "airrune" to RUNES.first { it.first == "airrune" }.second,
                "waterrune" to 1,
                CATSPEAK to 1,
            )
        const val MB = 1024L * 1024L

        /** The digsite pendant's Fossil Island tile (jewellery.tsv) and its landing spread (telejumpNear). */
        val FOSSIL_PENDANT = CoordGrid(3763, 3869, 1)
        const val PENDANT_RADIUS = 2

        /** DS1's wall between the Karamja volcano dungeon and Crandor's: on the south edge of its tile, Karamja south. */
        const val HIDDEN_WALL = "dragonsecretdoor"
        val WALL = CoordGrid(2836, 9600, 0)
        val WALL_SOUTH = CoordGrid(2836, 9599, 0)
    }
}
