package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.player.isInCombat
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.map.zone.ZoneKey
import org.rsmod.content.bosses.toolkit.BossHitRulesScript
import org.rsmod.content.generic.locs.ladders.DungeonLadderScript
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.generic.locs.water.WaterSources
import org.rsmod.content.quests.dragonslayer2.Ds2Dream
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.totc.TailOfTwoCats
import org.rsmod.content.quests.dragonslayer2.Ds2Crypt
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.dragonslayer2.Ds2Leaders
import org.rsmod.content.quests.dragonslayer2.Ds2Maze
import org.rsmod.content.quests.dragonslayer2.Ds2Gujuo
import org.rsmod.content.quests.dragonslayer2.Ds2Vault
import org.rsmod.content.quests.dragonslayer2.Ds2Keys
import org.rsmod.content.quests.taleoftherighteous.TotrPrison
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism
import org.rsmod.content.quests.ghostsahoy.GhostsAhoyRobes
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism.Companion.ANIMAL_MAGNETISM
import org.rsmod.content.quests.bonevoyage.BoneVoyage.Companion.BONE_VOYAGE
import org.rsmod.content.quests.clientofkourend.ClientOfKourend
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.fremenniktrials.FremennikTrials
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2FossilMap
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy.Companion.GHOSTS_AHOY
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.content.other.pets.PetHooks
import org.rsmod.content.other.pets.Pets
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.totc.TailOfTwoCats.Companion.TOTC
import org.rsmod.content.travel.desert.MagicCarpets
import org.rsmod.content.travel.desert.ShantayPass
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Dragon Slayer II, chapter 1 (Wiki walkthrough "Starting off"): Alec Kincade refuses without the
 * requirements, then starts it; Dallas Jones at Musa Point, then in Elvarg's lair; the blockage
 * (Investigate, then mined with a pickaxe); the dragonkin laboratory's scene; the machinery's notes;
 * the mural lets the Spawn out (killed); the mural again; Dallas sends you to Fossil Island.
 *
 * Chapter 2 ("The House on the Hill"): Dallas in the basement; the 24 map pieces from the two stone
 * chests, the fungi, the hook briar and the mushtree (handed to Dallas on the way); the map puzzle
 * (a fixed layout two turns from solved: Rotate-right and Rotate-left); "Finishing the map".
 *
 * Chapter 3 ("To Lithkren!"): Jardric at the museum camp; the rowboat built on the west coast
 * ("Not yet.", then "I'm ready." with Dallas); Lithkren's stairs, trapdoor and staircase down to
 * Dallas at the Ancient Doors; the charred skeleton's diary, read; Dallas sends you to find Bob.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DragonSlayerIIPlaythroughTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    @AfterEach
    fun resetMap() {
        Ds2FossilMap.testLayout = null
        DragonSlayerII.Ds2Release.open = false
        PlaythroughMode.reset()
    }

    /** The release gate (manager 2026-12-13): a qualified player can't start while it is off. */
    @Test
    fun GameTestState.`dragon slayer ii start is refused while the release gate is off`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                DragonSlayerII.Ds2Release.open = false
                standAt(ALEC.translate(0, -1), teleport = true)
                requirements()
                // The gate's line is authored either way (no Wiki line): the spec says it as Alec's chat, since a
                // talk rule speaks through a section or an authored line, never a bare game message.
                talk("alec_kincade", at = ALEC)
                expectHeard("I have nothing for you right now.")
                expectState(0)
            }
        )

    @Test
    fun GameTestState.`dragon slayer ii chapter 1`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                // Real player-vs-npc combat for the Spawn (b229).
                combat = true
                // Without the requirements: Alec turns you away.
                standAt(ALEC.translate(0, -1), teleport = true)
                talk("alec_kincade", at = ALEC, options = listOf("How can I gain access to the Guild?"))
                expectHeard("You do not meet all of the requirements to start the Dragon Slayer II quest.")
                expectState(0)

                // The requirements (Wiki): quests, skills, 200 QP and Otto's pyre lesson.
                requirements()

                talk("alec_kincade", at = ALEC, options = listOf("How can I gain access to the Guild?", "Yes."))
                expectHeard("Head to Karamja Wines, Spirits, and Beers at Musa Point.")
                expectState(DragonSlayerII.STARTED)

                standAt(DALLAS_MUSA.translate(0, -1), teleport = true)
                talk("dallas_jones_musa", at = DALLAS_MUSA, options = listOf("Yes I know it well."))
                expectHeard("Meet me in Elvarg's Lair beneath Crandor when you're ready to begin.")
                expectState(DragonSlayerII.LAIR)

                standAt(DALLAS_LAIR.translate(0, -1), teleport = true)
                talk("dallas_jones_crandor_lair", at = DALLAS_LAIR)
                expectHeard("Elvarg's attack on Crandor is a bit of an anomaly. We're here to work out why.")
                expectState(DragonSlayerII.LOOK_AROUND)

                // The blockage: Investigate, then mine through it (a pickaxe first).
                locOp("dragon_slayer_mine_tunnel_right", "Investigate", near = BLOCKAGE)
                expectState(DragonSlayerII.BLOCKAGE)
                talk("dallas_jones_crandor_lair", at = DALLAS_LAIR, options = listOf("Let's talk about the investigation."))
                expectHeard("Good work. I'm afraid you'll need to be the one to do the mining.")
                locOp("dragon_slayer_mine_tunnel_right", "Mine", near = BLOCKAGE)
                expectMessage("You need a pickaxe to mine through the blockage.")
                expectState(DragonSlayerII.BLOCKAGE)
                give("bronze_pickaxe")
                locOp("dragon_slayer_mine_tunnel_right", "Mine", near = BLOCKAGE)
                expectState(DragonSlayerII.TUNNEL)

                // The laboratory.
                locOp("dragon_slayer_mine_tunnel_right", "Enter", near = BLOCKAGE, expectDialogue = true)
                expectHeard("Goodness me! What is this place?")
                expectNear(DragonSlayerII.LAB_ARRIVAL, radius = 2, walkable = true)
                expectState(DragonSlayerII.LAB_FOUND)
                locOp("crandor_lab_machine_notes", "Inspect", near = MACHINERY, expectDialogue = true)
                expectHeard("You find some notes next to the machinery.")
                expectCarrying("ds2_crandor_notes")

                // The mural lets the Spawn out of the strange egg, and it strikes first; killed, the mural again.
                setCombatStats(CombatStats.END_GAME)
                give("dragon_scimitar")
                wear("dragon_scimitar")
                locOp("crandor_lab_birthing_pool_mural", "Investigate", near = MURAL)
                expectState(DragonSlayerII.SPAWN)
                // The real fight (b229): the game's own Spawn, fought to death.
                fightToDeath("strange_spawn", CombatStats.END_GAME, at = DragonSlayerII.SPAWN_AT, spawned = true)
                expectState(DragonSlayerII.SPAWN_KILLED)
                talk("dallas_jones_crandor_lab", at = DALLAS_LAB)
                expectHeard("What was that creature?")
                locOp("crandor_lab_birthing_pool_mural", "Investigate", near = MURAL, expectDialogue = true)
                expectHeard("The mural has images of dragons and fungi along with the word 'Lithkren'.")
                expectState(DragonSlayerII.MURAL_SEEN)

                talk("dallas_jones_crandor_lab", at = DALLAS_LAB)
                expectHeard("Of course! Fossil Island!")
                expectState(DragonSlayerII.FOSSIL)
                talk("dallas_jones_crandor_lab", at = DALLAS_LAB)
                expectHeard("It looks like we've found everything here.")
            }
        )

    @Test
    fun GameTestState.`dragon slayer ii chapter 2`() {
        // Solved but for two pieces' turns: slot 0 a quarter left (Rotate-right fixes it), slot 1 a
        // quarter right (Rotate-left).
        Ds2FossilMap.testLayout =
            Ds2FossilMap.solved().also {
                it.angles[0] = 3
                it.angles[1] = 1
            }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.FOSSIL)

                // The basement (where the trapdoor lands).
                standAt(BASEMENT, teleport = true)
                talk("dallas_jones_fossil_island", at = DALLAS_HOUSE)
                expectHeard("Good luck. Once you have all of the pieces, bring them here and we'll see about putting this map together.")
                expectState(DragonSlayerII.PIECES)

                // The basement's chest: five pieces, handed to Dallas.
                locOp("ds2_map_chest_1", "Search", near = CHEST_1)
                expectMessage("You find 5 map pieces.")
                expectCarrying("fossil_map_piece_a1")
                talk("dallas_jones_fossil_island", at = DALLAS_HOUSE, options = listOf("Let's talk about the investigation."))
                expectHeard("Not yet. We have 19 pieces left to find. I suspect they'll either be in this building or very close by.")
                expectNotCarrying("fossil_map_piece_a1")
                expectVarbit("fossil_map_piece_a1", 1)
                locOp("ds2_map_chest_1", "Search", near = CHEST_1)
                expectMessage("You find nothing else of interest.")

                // Upstairs, then outside.
                locOp("fossil_dkl_trapdoor_ladder", "Climb-up", near = LADDER)
                expectLevel(1)
                locOp("ds2_map_chest_2", "Search", near = CHEST_2)
                expectMessage("You find 3 map pieces.")
                locOp("fossil_dkl_staircase_top", "Descend", near = STAIRS_TOP)
                expectLevel(0)
                locOp("ds2_map_fungi", "Search", near = FUNGI)
                expectMessage("You find 4 map pieces.")
                locOp("ds2_map_bush", "Search", near = BRIAR)
                expectMessage("You find 7 map pieces.")
                locOp("ds2_map_tree", "Search", near = MUSHTREE)
                expectMessage("You find 5 map pieces.")
                expectCarrying("fossil_map_piece_f6")

                // Back down to Dallas with the rest.
                locOp("fossil_dkl_staircase", "Climb", near = STAIRS)
                expectLevel(1)
                locOp("fossil_dkl_trapdoor_open", "Climb-down", near = TRAPDOOR)
                expectLevel(0)
                talk(
                    "dallas_jones_fossil_island",
                    at = DALLAS_HOUSE,
                    options = listOf("Let's talk about the investigation.", "Not right now."),
                )
                expectHeard("Now then, shall we see about finishing this map?")
                expectNotCarrying("fossil_map_piece_f6")
                expectVarbit("fossil_map_piece_f6", 1)
                expectState(DragonSlayerII.PUZZLE)

                // The puzzle, from the grid.
                locOp("fossil_dragonkin_map", "Complete", near = MAP)
                ifButton("ds2_fossil_map:grid", sub = 0, op = 1)
                expectState(DragonSlayerII.PUZZLE)
                ifButton("ds2_fossil_map:grid", sub = 1, op = 2)
                expectState(DragonSlayerII.MAP_SOLVED)

                talk("dallas_jones_fossil_island", at = DALLAS_HOUSE)
                expectHeard("I do believe you've got it! Yes, we should be able to find Lithkren now.")
                expectState(DragonSlayerII.JARDRIC)
                talk("dallas_jones_fossil_island", at = DALLAS_HOUSE)
                expectHeard("We'll need a boat to get to Lithkren. Jardric should be able to help us. See if you can find him. He should be somewhere on the island.")
            }
        )
    }

    @Test
    fun GameTestState.`dragon slayer ii chapter 3`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.JARDRIC)

                standAt(JARDRIC_CAMP.translate(0, -1), teleport = true)
                talk("jardric_camp", at = JARDRIC_CAMP)
                expectHeard("There should be a good spot to build the boat on the west side of the island, near the mushroom forest.")
                expectState(DragonSlayerII.BUILD_BOAT)

                // The rowboat space: nothing to build with, then Jardric's list.
                standAt(DragonSlayerII.FOSSIL_LANDING, teleport = true)
                locOp("fossil_rowboat_lithkren", "Build", near = ROWBOAT)
                expectMessage("You need a hammer, a saw, 8 oak planks, 10 swamp paste, 12 nails to build the boat.")
                talk("jardric_boat", at = JARDRIC_BOAT)
                expectHeard("Hello again. This should be a good place to build the boat.")
                give("hammer")
                give("poh_saw")
                give("plank_oak", 8)
                give("swamppaste", 10)
                give("nails_iron", 12)
                locOp("fossil_rowboat_lithkren", "Build", near = ROWBOAT, expectDialogue = true, options = listOf("Not yet."))
                expectHeard("Well don't take too long. We've had to wait years for this. I don't want to wait much longer.")
                expectState(DragonSlayerII.BOAT_BUILT)
                expectNotCarrying("plank_oak")
                expectNotCarrying("nails_iron")
                talk("dallas_jones_fossil_boat", at = DALLAS_BOAT, options = listOf("I'm ready."))
                expectHeard("Look at this place! I'm going to explore and see what I can find.")
                expectNear(DragonSlayerII.LITHKREN_LANDING, radius = 2)
                expectState(DragonSlayerII.DOORS)

                // Lithkren: up the courtyard stairs, down the trapdoor, down the north staircase.
                locOp("ds2_lithkren_surface_staircase_1", "Climb-up", near = LITHKREN_STAIRS)
                expectLevel(1)
                locOp("ds2_lithkren_surface_trapdoor_1", "Climb-down", near = LITHKREN_TRAPDOOR)
                expectLevel(0)
                locOp("ds2_lithkren_surface_staircase_down", "Climb-down", near = LITHKREN_STAIRS_DOWN)
                expectNear(LITHKREN_DUNGEON, radius = 3)

                talk("dallas_jones_dungeon", at = DALLAS_DOORS)
                expectHeard("Well a keyhole isn't much good if there isn't a key. We should look around and see if there are any clues nearby.")
                expectState(DragonSlayerII.LOOK_AROUND_DOORS)
                talk("dallas_jones_dungeon", at = DALLAS_DOORS)
                expectHeard("Me neither.")

                locOp("lithkren_dungeon_skeleton", "Search", near = SKELETON, expectDialogue = true)
                expectHeard("You find an old book next to the skeleton.")
                expectCarrying("lithkren_diary")
                expectState(DragonSlayerII.DIARY_FOUND)
                talk("dallas_jones_dungeon", at = DALLAS_DOORS)
                expectHeard("Well read it and see what it says. It could well contain the information we need.")
                heldOp("lithkren_diary", "Read", expectDialogue = true)
                expectState(DragonSlayerII.DIARY_READ)
                talk("dallas_jones_dungeon", at = DALLAS_DOORS)
                expectHeard("This is all very confusing. You go find this cat of yours. I need to sit down and clear my head of all this weirdness.")
                expectState(DragonSlayerII.FIND_BOB)
                talk("dallas_jones_dungeon", at = DALLAS_DOORS)
                expectHeard("Well keep at it. We need to get through these doors.")
            }
        )

    /** Chapter 4 (90 -> 125): Bob, the Sphinx, the Oneiromancer, the potion, the dream and Robert. */
    @Test
    fun GameTestState.`dragon slayer ii chapter 4`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CH4_SCRIPTS) {
                combat = true
                requirements()
                setVarbit("ds2", DragonSlayerII.FIND_BOB)

                // Bob at A Tail of Two Cats' Catherby spot: he talks to a catspeak amulet.
                give("twocats_amuletofcatspeak")
                wear("twocats_amuletofcatspeak")
                talk("death_growncat_black", at = Ds2Dream.BOB_SPOT, scripted = true)
                expectHeard("Well that all sounds great to me")
                expectState(DragonSlayerII.SOPHANEM)
                talk("death_growncat_black", at = Ds2Dream.BOB_SPOT, scripted = true)
                expectHeard("I'm on my way to Sophanem to see the Sphinx.")

                // Wiki Dragon Slayer II quick guide ("Bob the Cat"): "Travel to Sophanem", with coins for the
                // magic carpet. AUTHORED routing (no source names the legs; Wiki "Magic carpet" gives the
                // stops): walk to the Shantay Pass carpet, ride it to Pollnivneach, walk to the south
                // carpet and ride it to Sophanem, all real in-server actions (200 coins a ride).
                // The Shantay Pass gate takes one Shantay pass (Wiki "Shantay pass (item)": 5 coins from Shantay).
                give("shantay_pass")
                give("coins", 400)
                talk("magic_carpet_seller1", at = SHANTAY_CARPET, options = listOf("Yes please.", "I want to travel to Pollnivneach."))
                talk("magic_carpet_seller3", at = POLLNIVNEACH_CARPET, options = listOf("Yes please.", "I want to travel to Sophanem."))

                // The Sphinx: cats talk to the player from here on, amulet or not.
                talk("ics_little_sphinx", at = SPHINX, options = listOf("Ask the Sphinx for help with Bob's memories."))
                expectHeard("You feel a strange tingling as the Sphinx casts her enchantment upon you.")
                expectState(DragonSlayerII.ONEIROMANCER)

                // Wiki quick guide: "Head to Lunar Isle ... bring your Seal of Passage". In-server route
                // (Lunar Diplomacy's own): Lokar Searunner at Rellekka sails to Pirates' Cove, and Captain
                // Bentley sails on to Lunar Isle (Transcript:Lokar Searunner, Transcript:Captain Bentley);
                // the landing tiles are that quest's authored ones (lunar_diplomacy.toml).
                // AUTHORED routing: no source names these legs for Dragon Slayer II. The gives (Shantay
                // pass 5 coins, coins, the Seal of Passage) are accepted shortcuts, as the Wiki names them.
                // Lunar Diplomacy is complete through Dream Mentor, not a Dragon Slayer II requirement itself.
                give("lunar_seal_of_passage")
                talk("lunar_fremennik_pirate_1op", at = LOKAR, options = listOf("Go now."))
                talk("lunar_pirate_captain_1op", at = BENTLEY)

                // The Oneiromancer (Bob beside her): the shared dream, and a dream vial.
                // Lunar Diplomacy is loaded here too, so the Oneiromancer opens the quest chooser in every mode (not speakAbout: plain runs).
                talk("lunar_oneiromancer", at = ONEIROMANCER, options = listOf("Speak about Dragon Slayer II", "No thanks."))
                expectHeard("Here's a vial for your potion. Good luck.")
                expectCarrying("dream_vial_empty")
                expectState(DragonSlayerII.POTION)

                // The Potion of Shared Dreaming (Dream Mentor's recipe, taken at ds2 105).
                standAt(BY_SINK, teleport = true)
                useOnLoc("dream_vial_empty", "lunar_moonclan_sink_small", near = SINK, radius = 2)
                idle(3)
                expectCarrying("dream_vial_water")
                give("eadgar_goutweed_herb")
                useOnHeld("eadgar_goutweed_herb", "dream_vial_water")
                expectCarrying("dream_vial_weed")
                give("astralrune")
                give("hammer")
                useOnHeld("hammer", "astralrune")
                expectCarrying("dream_astral_shards")
                give("pestle_and_mortar")
                useOnHeld("pestle_and_mortar", "dream_astral_shards")
                expectCarrying("dream_groundastral")
                useOnHeld("dream_groundastral", "dream_vial_weed")
                expectCarrying("dream_vial_full")

                // The Ceremonial Brazier: lit, Bob there, the potion into the flames.
                give("tinderbox")
                standAt(BY_BRAZIER_TILE, teleport = true)
                useOnLoc("tinderbox", "lunar_moonclan_brazier_multi", near = BRAZIER, radius = 2)
                expectVarbit("lunar_brazier_lit", 1)
                talk("death_growncat_black_lunar", at = Ds2Dream.BY_BRAZIER)
                expectHeard("Good stuff. Add the potion to the brazier and we can begin.")
                useOnLoc("dream_vial_full", "lunar_moonclan_brazier_multi", near = BRAZIER, radius = 2, options = listOf("Yes."))
                expectNear(Ds2Dream.DREAM_ENTRY, 2)
                expectNotCarrying("dream_vial_full")
                expectState(DragonSlayerII.IN_DREAM)

                // Bob's dream: Bob and Not Bob, then through the barrier to the guardian.
                talk("death_growncat_black_dream", at = DREAM_BOB)
                expectHeard("Looks like it's up to me then. Wish me luck.")
                expectState(DragonSlayerII.ROBERT)
                talk("not_bob", at = DREAM_NOT_BOB)
                expectHeard("Pass through the barrier and defeat the guardian.")
                // Kitted before the barrier (beyond it he is on the player at once, and a Wear click waits for his fight).
                // The real fight: Protect from Missiles (his ranged max hit is 34, Wiki), sharks below half, and behind a
                // pillar from his Strong Arrow (RobertPillarHide).
                setCombatStats(CombatStats.END_GAME)
                // Wiki "Robert the Strong": "Crush attacks work the best, as his crush defence is the lowest" (60, slash
                // 180: a bare whip hit 19% and lost). The end game melee armour with an inquisitor's mace, none of it behind
                // a quest. Piety is left out: it wants King's Ransom, which Dragon Slayer II doesn't.
                for (obj in ROBERT_KIT.armour + ROBERT_KIT.weapon) {
                    give(obj)
                    wear(obj)
                }
                give(ROBERT_KIT.food, 20)
                locOp("ds2_dream_barrier", "Pass-through", near = BARRIER, radius = 10)
                pray("protect_from_missiles")
                server("Robert the Strong is beaten, hiding from his Strong Arrow") { _ ->
                    val scope = checkNotNull(world)
                    val robert =
                        scope.npcRepo.findAll(ZoneKey.from(Ds2Dream.ROBERT_AT), 2).filter { it.type.internalName == "dream_robert_combat" && it.hitpoints > 0 }.toList()
                    check(robert.size == 1) { "want one Robert near ${Ds2Dream.ROBERT_AT}, found ${robert.map { it.coords }}" }
                    val hide = RobertPillarHide(scope, robert[0], collision)
                    val fight = RealFight(scope, food = ROBERT_KIT.food, react = hide::react)
                    val previous = CombatHooks.listener
                    CombatHooks.listener = hide
                    try {
                        fight.fight(robert[0], "protect_from_missiles", maxTicks = 1500)
                    } finally {
                        CombatHooks.listener = previous
                        println("ROBERT-FIGHT ${fight.result}; ${hide.strongArrows} strong arrows, ${hide.hides} hides, highest hit ${hide.highest}")
                    }
                    check(hide.hides == hide.strongArrows) { "${hide.strongArrows} strong arrows, ${hide.hides} hides" }
                    check(hide.highest < STRONG_ARROW_MIN) { "a hit of ${hide.highest} got through: a strong arrow reached the hidden player" }
                }
                // No dialogue on his death (the kill hook wakes you by the brazier): let the death sequence end.
                idle(10)
                expectState(DragonSlayerII.ROBERT_KILLED)
                expectNear(Ds2Dream.BY_BRAZIER, 2)

                // Bob's memories, then the key pieces.
                talk("death_growncat_black_lunar", at = Ds2Dream.BY_BRAZIER)
                expectHeard("Don't worry, I'll be careful.")
                expectState(DragonSlayerII.MEMORIES)
                talk("death_growncat_black_lunar", at = Ds2Dream.BY_BRAZIER)
                expectHeard("Could you remind me where those key pieces are?")
                expectState(DragonSlayerII.KEYS)
            }
        ) {
            world = this
        }
    }

    /**
     * rsmod-backlog#1299: saved in Bob's dream after Robert's death (115, the win scene's move to the brazier never
     * came), a login brings the player out to the brazier.
     */
    @Test
    fun GameTestState.`dragon slayer ii a login in the dream after robert's death wakes by the brazier`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CH4_SCRIPTS) {
                // The move under test: a login in the dream's map square after his death lands by the brazier.
                expectLoginRelocation(
                    DREAM_SQUARE_X,
                    DREAM_SQUARE_Z,
                    Ds2Dream.BY_BRAZIER,
                    "rsmod-backlog#1299: a login in the dream after Robert's death wakes by the brazier",
                    level = Ds2Dream.DREAM_ENTRY.level,
                )
                setVarbit("ds2", DragonSlayerII.ROBERT_KILLED)
                standAt(Ds2Dream.DREAM_ENTRY, teleport = true)
                relog()
                expectNear(Ds2Dream.BY_BRAZIER, 2)
                expectState(DragonSlayerII.ROBERT_KILLED)
            }
        )

    /** rsmod-backlog#1299's other side: before his death (111) a login leaves the player in the dream. */
    @Test
    fun GameTestState.`dragon slayer ii a login in the dream before robert's death stays in the dream`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CH4_SCRIPTS) {
                setVarbit("ds2", DragonSlayerII.ROBERT)
                standAt(Ds2Dream.DREAM_ENTRY, teleport = true)
                relog()
                expectNear(Ds2Dream.DREAM_ENTRY, 2)
                expectState(DragonSlayerII.ROBERT)
            }
        )

    /**
     * The way out of Bob's dream (Wiki "Dragon Slayer II/Quick guide": "leave to prepare by using the giant history book
     * at the entrance, then rejoin the fight at any time by talking to Bob again"): out by the book to the brazier, and
     * back in through Bob, the fight still ahead.
     */
    @Test
    fun GameTestState.`dragon slayer ii the history book leaves the dream and bob takes the player back in`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CH4_SCRIPTS) {
                setVarbit("ds2", DragonSlayerII.ROBERT)
                standAt(Ds2Dream.DREAM_ENTRY, teleport = true)
                locOp("ds2_dream_plinth", "Read", near = Ds2Dream.DREAM_ENTRY, radius = 10)
                expectNear(Ds2Dream.BY_BRAZIER, 2)
                expectState(DragonSlayerII.ROBERT)
                talk("death_growncat_black_lunar", at = Ds2Dream.BY_BRAZIER, options = listOf("Yes."))
                expectNear(Ds2Dream.DREAM_ENTRY, 2)
                expectState(DragonSlayerII.ROBERT)
            }
        )

    /** The same way out and back in before Bob and Not Bob have spoken (110): the state stays 110. */
    @Test
    fun GameTestState.`dragon slayer ii the history book before the talk in the dream keeps the dream ahead`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CH4_SCRIPTS) {
                setVarbit("ds2", DragonSlayerII.IN_DREAM)
                standAt(Ds2Dream.DREAM_ENTRY, teleport = true)
                locOp("ds2_dream_plinth", "Read", near = Ds2Dream.DREAM_ENTRY, radius = 10)
                expectNear(Ds2Dream.BY_BRAZIER, 2)
                expectState(DragonSlayerII.IN_DREAM)
                talk("death_growncat_black_lunar", at = Ds2Dream.BY_BRAZIER, options = listOf("Yes."))
                expectNear(Ds2Dream.DREAM_ENTRY, 2)
                expectState(DragonSlayerII.IN_DREAM)
            }
        )

    /** Tristan's (Morytania) key piece: Reldo, the census, Sarah Corvo, Ava's locator orb, the dig. */
    @Test
    fun GameTestState.`dragon slayer ii tristan's key piece`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *KEY_SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.KEYS)

                talk("reldo_normal", at = RELDO, options = listOf("Ask about Tristan."))
                expectHeard("It's red if I remember right.")
                expectVarbit("ds2_mory", Ds2Keys.RELDO)
                locOp("ds2_varrock_bookcase", "Search", near = BOOKCASE, expectDialogue = true)
                expectHeard("You find an interesting looking book.")
                expectCarrying("ds2_tristan_book")
                talk("reldo_normal", at = RELDO, options = listOf("Ask about Tristan."))
                expectHeard("Perhaps you'll find what you're looking for")
                expectNotCarrying("ds2_tristan_book")
                expectVarbit("ds2_mory", Ds2Keys.RELDO_READ)

                give("amulet_of_ghostspeak")
                wear("amulet_of_ghostspeak")
                talk("sarah_corvo", at = SARAH)
                expectHeard("Time for me to visit Draynor Manor.")
                expectVarbit("ds2_mory", Ds2Keys.SARAH)

                talk("anma_assistant", at = AVA, options = listOf("I need your help with a key piece."))
                expectHeard("Use a glassblowing pipe to craft a glass orb")
                expectVarbit("ds2_mory", Ds2Keys.AVA)
                give("glassblowingpipe")
                give("dragonstone")
                give("molten_glass", 2)
                useOnHeld("glassblowingpipe", "dragonstone")
                expectCarrying("ds2_orb_inert")
                talk("anma_assistant", at = AVA, options = listOf("I need your help with a key piece."))
                expectHeard("Ava gives you the finished locator orb.")
                expectCarrying("ds2_orb")
                expectVarbit("ds2_mory", Ds2Keys.ORB)

                // Mort Myre: the piece at the Wiki's first spot (the random pick pinned), found by the orb.
                setVarbit("ds2_mory_coord", 1)
                standAt(Ds2Keys.DIG_SPOTS[0].translateX(-8), teleport = true)
                heldOp("ds2_orb", "Feel")
                expectMessage("The locator orb is unstable and hurts you as you use it.")
                expectMessage("The orb pulls you to the east.")
                standAt(Ds2Keys.DIG_SPOTS[0], teleport = true)
                heldOp("ds2_orb", "Feel")
                expectMessage("The key piece must be buried right here.")
                give("spade")
                heldOp("spade", "Dig")
                expectCarrying("dragonkin_key_mory")
                expectVarbit("ds2_mory", Ds2Keys.PIECE)
            }
        )

    /**
     * Camorra's lead-in (Wiki: optional): Veos -> Istoria -> Imerominia, each "again" line after its first answer, and
     * ds2_zeah only ever raised (5 / 10 / 15, authored); Amelia still starts the piece at 20.
     */
    @Test
    fun GameTestState.`dragon slayer ii camorra lead-in`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CRYPT_SCRIPTS, ClientOfKourend::class, TotrPrison::class) {
                requirements()
                setVarbit("ds2", DragonSlayerII.KEYS)

                talk("veos", at = VEOS_PISC, options = listOf("Have you ever heard of Camorra?"))
                expectHeard("Talk to Archeio in the Arceuus Library. He can take you there.")
                expectVarbit("ds2_zeah", 5)
                talk("veos", at = VEOS_PISC, options = listOf("Have you ever heard of Camorra?"))
                expectHeard("I'm afraid not. Did you try the Library Historical Archive?")
                expectVarbit("ds2_zeah", 5)

                // Her ordinary topics during the lead-in: her own talk answers them.
                talk("raidquest_library_historian", at = ISTORIA, options = listOf("What do you do here?", "What do you do here?", "Goodbye."))
                expectHeard("I'm the chief historian and curator of the Library Historical Archive.")
                expectVarbit("ds2_zeah", 5)
                talk("raidquest_library_historian", at = ISTORIA, options = listOf("Do you know anything about Camorra?", "Goodbye."))
                expectHeard("perhaps Imerominia could help you?")
                expectVarbit("ds2_zeah", 10)

                talk("raidquest_library_horologist", at = IMEROMINIA, options = listOf("Have you ever heard of Camorra?"))
                expectHeard("Hosidius and Shayzien were the two cities founded during the Dragonkin Conflicts.")
                expectVarbit("ds2_zeah", 15)
                talk("raidquest_library_horologist", at = IMEROMINIA, options = listOf("Have you ever heard of Camorra?"))
                expectHeard("I have not. Did you try talking to the Hosidius and Shayzien historians about her.")
                // Veos's "again" doesn't lower it.
                talk("veos", at = VEOS_PISC, options = listOf("Have you ever heard of Camorra?"))
                expectVarbit("ds2_zeah", 15)

                talk("shayzien_historian", at = AMELIA)
                expectVarbit("ds2_zeah", Ds2Crypt.AMELIA)
            }
        )

    /**
     * The lead-in's "Can you take me somewhere?" is Veos's boat (VeosTravel.askAndSail, as his own talk): nothing for a
     * player without X Marks the Spot, then his own two places from Port Piscarilius.
     */
    @Test
    fun GameTestState.`dragon slayer ii veos's boat during the lead-in`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CRYPT_SCRIPTS, ClientOfKourend::class) {
                requirements()
                setVarbit("ds2", DragonSlayerII.KEYS)
                talk("veos", at = VEOS_PISC, options = listOf("Can you take me somewhere?"))
                expectNotHeard("Land's End")
                expectNear(VEOS_PISC, radius = 4)
                completeOtherQuest(X_MARKS_THE_SPOT)
                talk("veos", at = VEOS_PISC, options = listOf("Can you take me somewhere?", "Land's End"))
                expectMessage("The ship arrives at Land's End.")
                expectNear(CoordGrid(1495, 3403, 0), radius = 4)
                // His other place from Piscarilius is Port Sarim, as his own talk offers.
                talk("veos", at = VEOS_PISC, options = listOf("Can you take me somewhere?", "Port Sarim"))
                expectMessage("The ship arrives at Port Sarim.")
                expectNear(CoordGrid(3054, 3252, 0), radius = 4)
            }
        )

    /**
     * Each ordinary option the lead-in and the leaders hand to the npc's own talk says something: Istoria's (her
     * visible form's talk), Imerominia's (her standard conversation, also with no quest), Brundt's (his talk after
     * the Trials, which Lunar Diplomacy's chain needs).
     */
    @Test
    fun GameTestState.`dragon slayer ii ordinary options reach the npc's own talk`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CRYPT_SCRIPTS, Ds2Leaders::class, TotrPrison::class, FremennikTrials::class) {
                talk("raidquest_library_horologist", at = IMEROMINIA, options = listOf("Horologist? What does that mean?", "Goodbye."))
                expectHeard("Horology is the study and measurement of time.")
                requirements()
                completeOtherQuest(FREMENNIK_TRIALS)
                setVarbit("ds2", DragonSlayerII.KEYS)
                // The lead-in menu's "What is this place?" opens her own talk, whose menu asks it again.
                talk("raidquest_library_historian", at = ISTORIA, options = listOf("What is this place?", "What is this place?", "None"))
                expectHeard("Here you'll find historical documents and texts from all eras of Great Kourend's history")
                expectVarbit("ds2_zeah", 0)
                // Imerominia's "Horologist?" in both lead-in sections (ds2_zeah 0 and 15): her standard talk answers it.
                for (zeah in listOf(0, 15)) {
                    setVarbit("ds2_zeah", zeah)
                    talk(
                        "raidquest_library_horologist",
                        at = IMEROMINIA,
                        options = listOf("Horologist? What does that mean?", "Horologist? What does that mean?", "Goodbye."),
                    )
                    expectHeard("Horology is the study and measurement of time.")
                    expectVarbit("ds2_zeah", zeah)
                }
                setVarbit("ds2_zeah", 0)
                setVarbit("ds2", DragonSlayerII.RECRUIT)
                setVarbit("ds2_brundt", 1)
                talk("viking_brundt_child", at = BRUNDT, options = listOf("Ask about a Seal of Passage."))
                expectHeard("It is always good to see a fellow Fremennik in the longhall.")
                expectVarbit("ds2_brundt", 1)
            }
        )

    /** Camorra's (Kourend) key piece: Amelia, the Shayzien Crypts, the bust riddle (one wrong try), the tomb. */
    @Test
    fun GameTestState.`dragon slayer ii camorra's key piece`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CRYPT_SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.KEYS)

                talk("hosidius_historian", at = JONATHAN)
                expectHeard("The early Hosidius settlers were all pacificts.")
                talk("shayzien_historian", at = AMELIA)
                expectHeard("You'll find the entrance to the crypts in the Graveyard of Heroes")
                expectVarbit("ds2_zeah", Ds2Crypt.AMELIA)

                // No light: turned away. Then down through the three floors (Wiki route).
                locOp("ds2_tomb_entry", "Enter", near = CRYPT_ENTRY, expectDialogue = true)
                expectHeard("You'll need a light source")
                // An unlit candle isn't a light source (checker: no name-matching).
                give("unlit_candle")
                locOp("ds2_tomb_entry", "Enter", near = CRYPT_ENTRY, expectDialogue = true)
                expectHeard("You'll need a light source")
                give("torch_lit")
                cryptDown()

                // The plaque; the riddle pinned to a seating (the first: Tristan, Camorra, Aivas, Robert N/E/S/W).
                setVarp("ds2_crypt_riddle", 1)
                locOp("ds2_tombstone_camorra", "Inspect", near = TOMB, expectDialogue = true)
                expectHeard("You remove the plaque, revealing a second inscription.")
                // The plaque runs over several pages: one clue line on one page.
                expectHeard("Karville sat at the north of the table")
                expectVarbit("ds2_zeah", Ds2Crypt.PLAQUE)

                // A wrong seating (Tristan and Camorra swapped): back to the top floor, a new riddle.
                placeBusts(listOf("camorra", "tristan", "aivas", "robert"))
                expectNear(Ds2Crypt.CRYPT_TOP, radius = 2, walkable = true)
                expectVarbit("ds2_plinth_north", 0)
                cryptDown()
                setVarp("ds2_crypt_riddle", 1)
                locOp("ds2_tombstone_camorra", "Inspect", near = TOMB, expectDialogue = true)
                placeBusts(listOf("tristan", "camorra", "aivas", "robert"))
                expectVarbit("ds2_zeah", Ds2Crypt.OPENED)

                locOp("ds2_tombstone_camorra", "Search", near = TOMB, expectDialogue = true)
                expectCarrying("dragonkin_key_zeah")
                expectVarbit("ds2_zeah", Ds2Crypt.PIECE)
                locOp("ds2_tomb_exit", "Climb-up", near = CRYPT_EXIT, radius = 60)
                expectNear(Ds2Crypt.SURFACE, radius = 2, walkable = true)
            }
        )

    /** The player's own pet cat (the pets' cat check) has its transcript line at the Sphinx; without one, none. */
    @Test
    fun GameTestState.`dragon slayer ii a pet cat's line at the sphinx`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CH4_SCRIPTS, Pets::class) {
                requirements()
                setVarbit("ds2", DragonSlayerII.SOPHANEM)
                give("ics_little_amulet_of_catspeak")
                wear("ics_little_amulet_of_catspeak")
                give("growncatobject")
                standAt(SPHINX.translate(0, -2), teleport = true)
                heldOp("growncatobject", "Drop", expectDialogue = false)
                idle(2)
                talk("ics_little_sphinx", at = SPHINX, options = listOf("Ask the Sphinx for help with Bob's memories."))
                expectHeard("More walking? Why don't we ever get a nice easy teleport for these things?")
                expectState(DragonSlayerII.ONEIROMANCER)
            }
        )

    /**
     * The Sphinx's enchantment reaches every cat (the pets' check, which the other quests' cat talk reads too):
     * before it, without an amulet, no cat talks; after it, the player's own cat answers with no amulet worn.
     */
    @Test
    fun GameTestState.`dragon slayer ii cats talk without the amulet after the sphinx`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CH4_SCRIPTS, Pets::class) {
                requirements()
                setVarbit("ds2", DragonSlayerII.SOPHANEM)
                server("no amulet and no enchantment: cats don't talk") { check(!PetHooks.talksToCats(it)) { "cats talk before the Sphinx" } }
                setVarbit("ds2", DragonSlayerII.ONEIROMANCER)
                server("the Sphinx's enchantment: cats talk") { check(PetHooks.talksToCats(it)) { "no cat talk after the Sphinx" } }
                give("growncatobject")
                standAt(SPHINX.translate(0, -2), teleport = true)
                heldOp("growncatobject", "Drop", expectDialogue = false)
                idle(2)
                talk("growncat", at = SPHINX.translate(0, -2), options = listOf("How old are you now?"), scripted = true, closeAt = CloseAt.AfterPages(2))
                expectHeard("I'm not too old, and not too young. In fact I think I'm just right.")
            }
        )

    /**
     * Gujuo's temple hint (Legends' Gujuo, called with the bullroarer in the Kharazi Jungle): the first answer, then the
     * "again" one; Legends' own lost-totem option stays hidden (shown only before the guild).
     */
    @Test
    fun GameTestState.`dragon slayer ii gujuo's temple hint`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *MAZE_SCRIPTS, LegendsQuest::class) {
                requirements()
                setVarbit("ds2", DragonSlayerII.KEYS)
                give("bullroarer")
                standAt(MAZE_CAVE, teleport = true)
                // The swing refuses while in combat ("You're a bit too busy..."); a fresh world's map clock is still
                // inside combat_activecombat_delay of lastcombat 0, with no hit taken. The log line shows it.
                server("combat before the wait") { player ->
                    println("GUJUO-COMBAT before: inCombat=${player.isInCombat()} lastcombat=${player.vars[varps.lastcombat]}")
                }
                idle(10)
                server("out of combat after the wait") { player -> check(!player.isInCombat()) { "still in combat" } }
                // His other topics answer with Legends' lines.
                heldOp(
                    "bullroarer",
                    "Swing",
                    expectDialogue = true,
                    options = listOf("Do you have any news?", "Where are all your people?", "I'm looking for an ancient temple.", "Okay, thanks for your help."),
                )
                expectHeard("None at all! Everything is fine now, thanks to you.")
                expectHeard("Rest assured, you will always be a friend of the Kharazi.")
                expectHeard("There's an old dungeon in the south east corner of the jungle.")
                expectHeard("You're more than welcome, Bwana.")
                expectVarbit("ds2_karam", Ds2Gujuo.ASKED)
                // "Gujuo disappears...": he is gone until the bullroarer calls him again.
                expectNpc("gujuo", MAZE_CAVE, radius = 12, present = false)
                heldOp("bullroarer", "Swing", expectDialogue = true, options = listOf("I'm looking for an ancient temple.", "Okay, thanks for your help."))
                expectHeard("Did you try that dungeon in the south east corner of the jungle, Bwana?")
                expectNpc("gujuo", MAZE_CAVE, radius = 12, present = false)
                expectVarbit("ds2_karam", Ds2Gujuo.ASKED)
            }
        )

    @Test
    fun GameTestState.`dragon slayer ii karamjan key piece`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *MAZE_SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.KEYS)
                // Past the trap odds (authored: none fail by 90).
                setLevel("agility", 99)
                setLevel("thieving", 99)

                locOp("ds2_maze_entrance", "Enter", near = MAZE_CAVE)
                expectNear(Ds2Maze.INSIDE, radius = 2, walkable = true)
                // A blocking trap: over it to the far side.
                standAt(CoordGrid(2835, 9274, 0), teleport = true)
                locOp("ds2_agility_trap_ns", "Climb-over", near = CoordGrid(2835, 9273, 0), radius = 1, from = CoordGrid(2835, 9274, 0))
                expectMessage("You climb over the trap.")
                expectNear(CoordGrid(2835, 9272, 0), radius = 0)
                // A spike trap: disabled.
                standAt(CoordGrid(2846, 9273, 0), teleport = true)
                locOp("ds2_thieving_trap_ns", "Disable", near = CoordGrid(2846, 9272, 0), radius = 1)
                expectMessage("You disable the trap.")

                // The walk to the centre: StrictWalkDs2MazeTest.
                standAt(Ds2Maze.BY_CENTRE, teleport = true)
                locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
                expectCarrying("dragonkin_key_karam")
                expectVarbit("ds2_karam", Ds2Maze.PIECE)
                // One piece per player: the key plinth again (a save from before the piece's varbit) gives no second.
                setVarbit("ds2_karam", 0)
                locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
                expectMessage("You already have this key piece.")
                server("one Karamjan piece, not two") { player -> check(karamPieces(player) == 1) { "${karamPieces(player)} pieces" } }
                setVarbit("ds2_karam", Ds2Maze.PIECE)
                // The plinths now link the centre and the entrance (Wiki).
                locOp("ds2_maze_plinth_middle", "Activate", near = Ds2Maze.CENTRE_PLINTH)
                expectNear(Ds2Maze.INSIDE, radius = 2, walkable = true)
                // A lost piece (Wiki destroy: "recover it from the Karamjan Temple"): the entrance plinth to the centre,
                // the centre plinth hands it back, once.
                server("the piece is lost") { player -> for (i in player.inv.indices) if (player.inv[i]?.id == PlaythroughNames.obj("dragonkin_key_karam")) player.inv[i] = null }
                locOp("ds2_maze_plinth_entry", "Activate", near = Ds2Maze.ENTRY_PLINTH)
                expectNear(Ds2Maze.BY_CENTRE, radius = 1, walkable = true)
                locOp("ds2_maze_plinth_middle", "Activate", near = Ds2Maze.CENTRE_PLINTH)
                expectMessage("You recover the dragon key piece from the plinth.")
                expectCarrying("dragonkin_key_karam")
                locOp("ds2_maze_plinth_middle", "Activate", near = Ds2Maze.CENTRE_PLINTH)
                server("still one piece") { player -> check(karamPieces(player) == 1) { "${karamPieces(player)} pieces" } }
                expectNear(Ds2Maze.INSIDE, radius = 2, walkable = true)
                locOp("ds2_karamja_maze_staircase", "Climb-up", near = CoordGrid(2846, 9293, 0))
                expectNear(Ds2Maze.OUTSIDE, radius = 2, walkable = true)
            }
        )

    /** Finishing up (205 -> complete): Alec hears everything; Galvek's battle (its own item) is staged. */
    @Test
    fun GameTestState.`dragon slayer ii finishing up`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.FINISHING)
                talk("alec_kincade", at = ALEC, options = listOf("Let's talk about my quest."))
                expectHeard("You tell Alec about your quest and all that you discovered.")
                expectState(DragonSlayerII.COMPLETE)
            }
        )

    /** A World United (155 -> 170): Roald, the three leaders, the meeting, Bob outside. */
    @Test
    fun GameTestState.`dragon slayer ii a world united`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *LEADER_SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.SEE_ROALD)
                talk("king_roald", at = ROALD, options = listOf("Talk about the dragon threat."))
                expectHeard("I'm here to talk about dragons.")
                expectState(DragonSlayerII.RECRUIT)
                talk("sir_amik_varze", at = AMIK, options = listOf("Talk about the dragon threat."))
                expectHeard("Very well, I shall head to Varrock. Thank you for passing on this message.")
                expectVarbit("ds2_amik", 1)
                talk("kinglathas_vis", at = LATHAS, options = listOf("Talk about the dragon threat."))
                expectHeard("An alliance with King Roald? Interesting. We have no quarrel with Misthalin. I accept.")
                expectVarbit("ds2_lathas", 1)
                talk("viking_brundt_child", at = BRUNDT, options = listOf("Ask about the dragon threat."))
                expectHeard("Pah! Outerlanders and their meetings. I will attend, but this better not take long. We have dragons to kill!")
                expectState(DragonSlayerII.LEADERS_GATHERED)
                // The journal's steps are pinned to their states (161: the dining room, Quick guide step 66).
                journalSays("enter the dining room north of the throne room")
                talk("king_roald", at = ROALD, options = listOf("Talk about the dragon threat."))
                expectHeard("Good work gathering the other leaders. The meeting will begin shortly. Head into the dining room when you are ready.")
                talk("death_growncat_black_child", at = Ds2Leaders.BOB_AT, scripted = true)
                expectHeard("It's not the dragons I'm worried about")
                locOp("ds2_varrock_door", "Open", near = Ds2Leaders.DINING_DOOR, radius = 1, expectDialogue = true, options = listOf("It's a good plan."))
                expectHeard("Good luck to us all.")
                // The meeting stops at Bob's word (until), with the meeting's own Roald (its [interact.speakers]).
                expectNotHeard("Hello, Bob.")
                expectChathead("ds2_meeting_king_roald")
                expectNear(Ds2Leaders.OUTSIDE_DINING, radius = 1)
                expectState(DragonSlayerII.MEETING_DONE)
                journalSays("Make sure to talk to Bob after exiting the dining room.")
                talk("death_growncat_black_child", at = Ds2Leaders.BOB_AT, scripted = true)
                expectHeard("So Galvek must die?")
                // Outside it goes on from the line after Bob's word (from).
                expectHeard("Hello, Bob.")
                expectState(DragonSlayerII.TO_THE_FLEET)
            }
        )

    /** The forge (ds2 130 -> 135), then the Ultimate Weapon: the Ancient Doors, the vault scene, Bob and Jardric (-> 155). */
    @Test
    fun GameTestState.`dragon slayer ii forging the key`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *VAULT_SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.FORGE)
                setLevel("magic", 99)
                // Ungael's lab chest (Vorkath's branch) gives the ancient key: staged here.
                for (obj in listOf("ancient_cavern_key", "dragonkin_key_frem", "dragonkin_key_zeah", "dragonkin_key_mory", "dragonkin_key_karam", "hammer")) give(obj)
                give("airrune", 15)
                give("bloodrune", 3)
                give("staff_of_fire")
                wear("staff_of_fire")
                standAt(Ds2Forge.OUTSIDE_DOOR, teleport = true)
                locOp("brut_mithril_door", "Open", near = CAVERN_DOOR, radius = 1)
                expectNear(Ds2Forge.ORB_ROOM, radius = 1)
                expectNotCarrying("ancient_cavern_key")
                expectVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
                // The anvil stays cold until all three heads are lit.
                for ((head, dx, dz) in listOf(Triple("ds2_dragon_head_west", 2, 0), Triple("ds2_dragon_head_north", -2, 0), Triple("ds2_dragon_head_east", -2, 0))) {
                    castOnNpcFrom("magic_spellbook:fire_wave", head, dx = dx, dz = dz)
                    expectMessage("The dragon head roars into life.")
                }
                expectVarbit("ds2_dragon_head_west", 1)
                expectVarbit("ds2_dragon_head_north", 1)
                expectVarbit("ds2_dragon_head_east", 1)
                locOp("ds2_mithril_door", "Open", near = CoordGrid(1555, 4875, 0), radius = 1)
                expectNear(Ds2Forge.OUTSIDE_DOOR, radius = 1)
                // Back down past the dragons and up the forge's rough hewn steps.
                standAt(CoordGrid(1744, 5324, 0), teleport = true)
                locOp("ds2_forge_stairs_bottom", "Climb-up", near = FORGE_STEPS, radius = 1)
                expectNear(Ds2Forge.FORGE_TOP, radius = 1)
                standAt(Ds2Forge.BY_ANVIL, teleport = true)
                useOnLoc("dragonkin_key_zeah", "ds2_ac_forge_anvil", near = FORGE_ANVIL, radius = 1, options = listOf("Yes"))
                expectHeard("You successfully remake the key.")
                expectCarrying("dragonkin_key")
                expectNotCarrying("dragonkin_key_karam")
                expectState(DragonSlayerII.KEY_FORGED)

                // The Ultimate Weapon: back to Lithkren's Ancient Doors (the boat and stairs are chapter 3's).
                standAt(DALLAS_DOORS.translate(1, 0), teleport = true)
                talk("dallas_jones_dungeon", at = DALLAS_DOORS)
                expectHeard("Well no point waiting around. Let's get these doors open.")
                locOp("ds2_lithkren_dungeon_vault_door", "Unlock", near = ANCIENT_DOORS, radius = 3)
                expectState(DragonSlayerII.DOORS_OPEN)
                expectNotCarrying("dragonkin_key")
                locOp("ds2_lithkren_dungeon_vault_door", "Enter", near = ANCIENT_DOORS, radius = 3)
                expectNear(Ds2Vault.VAULT_ENTRY, radius = 1)
                talk("dallas_jones_vault", at = DALLAS_VAULT)
                expectHeard("Humanity is a disease. You have just unleashed the cure.")
                expectHeard("We'd better go!")
                // The vault half stops at Bob's line (until); the talk's own speakers show the vault's Dallas.
                expectNotHeard("What's happening?")
                expectChathead("dallas_jones_vault")
                expectState(DragonSlayerII.BOB_ESCAPED)
                expectNear(Ds2Vault.ESCAPED_TO, radius = 1)
                talk("death_growncat_black_child", at = Ds2Vault.BOB_OUTSIDE, scripted = true)
                expectHeard("King Roald commands one of the largest armies in the world. He's probably a good starting point.")
                expectHeard("Bob and Jardric depart.")
                // Outside, the scene goes on from the line after Bob's (from), Jardric as the scene's own.
                expectHeard("What's happening?")
                expectChathead("jardric_lithkren")
                expectState(DragonSlayerII.SEE_ROALD)
            }
        )

    /** All four pieces (the Ungael one staged: Vorkath's fight is its own item): Dallas and Bob send you to forge the key. */
    @Test
    fun GameTestState.`dragon slayer ii four pieces then forge`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.ALL_PIECES)
                for ((varbit, value) in listOf("ds2_mory" to 55, "ds2_zeah" to 35, "ds2_karam" to 20, "ds2_frem" to 35)) setVarbit(varbit, value)
                talk("dallas_jones_dungeon", at = DALLAS_DOORS)
                expectHeard("I've managed to recover the four key pieces, but I still need to reforge the key.")
                expectHeard("guarded by some dragons made of solid mithril")
                expectState(DragonSlayerII.FORGE)
            }
        )

    /**
     * An account saved at any stage of chapters 1-3 carries on: at each stage (0-85) the stage's talk is closed at its
     * first page and the player relogs, and the stage is unchanged; then the stage's own step moves it on.
     */
    @Test
    fun GameTestState.`dragon slayer ii every stage of chapter 1 carries on after a closed chat and a relog`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                standAt(ALEC.translate(0, -1), teleport = true)
                requirements()
                carriesOn(0, "alec_kincade", ALEC, DragonSlayerII.STARTED, listOf("How can I gain access to the Guild?", "Yes."))
                standAt(DALLAS_MUSA.translate(0, -1), teleport = true)
                carriesOn(DragonSlayerII.STARTED, "dallas_jones_musa", DALLAS_MUSA, DragonSlayerII.LAIR, listOf("Yes I know it well."))
                standAt(DALLAS_LAIR.translate(0, -1), teleport = true)
                carriesOn(DragonSlayerII.LAIR, "dallas_jones_crandor_lair", DALLAS_LAIR, DragonSlayerII.LOOK_AROUND)
                closedAndRelogged(DragonSlayerII.LOOK_AROUND, "dallas_jones_crandor_lair", DALLAS_LAIR)
                locOp("dragon_slayer_mine_tunnel_right", "Investigate", near = BLOCKAGE)
                expectState(DragonSlayerII.BLOCKAGE)
                closedAndRelogged(DragonSlayerII.BLOCKAGE, "dallas_jones_crandor_lair", DALLAS_LAIR)
                give("bronze_pickaxe")
                locOp("dragon_slayer_mine_tunnel_right", "Mine", near = BLOCKAGE)
                expectState(DragonSlayerII.TUNNEL)
                closedAndRelogged(DragonSlayerII.TUNNEL, "dallas_jones_crandor_lair", DALLAS_LAIR)
                locOp("dragon_slayer_mine_tunnel_right", "Enter", near = BLOCKAGE, expectDialogue = true)
                expectState(DragonSlayerII.LAB_FOUND)
                closedAndRelogged(DragonSlayerII.SPAWN_KILLED, "dallas_jones_crandor_lab", DALLAS_LAB)
                locOp("crandor_lab_birthing_pool_mural", "Investigate", near = MURAL, expectDialogue = true)
                expectState(DragonSlayerII.MURAL_SEEN)
                carriesOn(DragonSlayerII.MURAL_SEEN, "dallas_jones_crandor_lab", DALLAS_LAB, DragonSlayerII.FOSSIL)
                // Last: the mural lets the Spawn out (its fight and a relog mid-fight are chapter 1's).
                closedAndRelogged(DragonSlayerII.LAB_FOUND, "dallas_jones_crandor_lab", DALLAS_LAB)
                locOp("crandor_lab_birthing_pool_mural", "Investigate", near = MURAL)
                expectState(DragonSlayerII.SPAWN)
            }
        )

    @Test
    fun GameTestState.`dragon slayer ii every stage of chapters 2 and 3 carries on after a closed chat and a relog`() {
        Ds2FossilMap.testLayout =
            Ds2FossilMap.solved().also {
                it.angles[0] = 3
                it.angles[1] = 1
            }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                requirements()
                standAt(BASEMENT, teleport = true)
                carriesOn(DragonSlayerII.FOSSIL, "dallas_jones_fossil_island", DALLAS_HOUSE, DragonSlayerII.PIECES)
                closedAndRelogged(DragonSlayerII.PIECES, "dallas_jones_fossil_island", DALLAS_HOUSE)
                locOp("ds2_map_chest_1", "Search", near = CHEST_1)
                expectMessage("You find 5 map pieces.")
                closedAndRelogged(DragonSlayerII.PUZZLE, "dallas_jones_fossil_island", DALLAS_HOUSE)
                // Closed after "Let's do it!", then "Not right now.": the map stays shut.
                talk("dallas_jones_fossil_island", at = DALLAS_HOUSE, options = listOf("Let's do it!"), closeAt = CloseAt.AfterPages(0))
                talk("dallas_jones_fossil_island", at = DALLAS_HOUSE, options = listOf("Not right now."))
                expectHeard("Fair enough. Let me know when you're ready.")
                server("the map stays shut", keepModal = true) { player -> check(player.ui.modals.isEmpty()) { "a modal is open: ${player.ui.modals}" } }
                // 45's step: "Let's do it!" opens the map once the chat ends (after the player's own line).
                talk("dallas_jones_fossil_island", at = DALLAS_HOUSE, options = listOf("Let's do it!"))
                expectHeard("Let's do it!")
                ifButton("ds2_fossil_map:grid", sub = 0, op = 1)
                ifButton("ds2_fossil_map:grid", sub = 1, op = 2)
                expectState(DragonSlayerII.MAP_SOLVED)
                carriesOn(DragonSlayerII.MAP_SOLVED, "dallas_jones_fossil_island", DALLAS_HOUSE, DragonSlayerII.JARDRIC)
                standAt(JARDRIC_CAMP.translate(0, -1), teleport = true)
                carriesOn(DragonSlayerII.JARDRIC, "jardric_camp", JARDRIC_CAMP, DragonSlayerII.BUILD_BOAT)
                standAt(DragonSlayerII.FOSSIL_LANDING, teleport = true)
                closedAndRelogged(DragonSlayerII.BUILD_BOAT, "jardric_boat", JARDRIC_BOAT)
                give("hammer")
                give("poh_saw")
                give("plank_oak", 8)
                give("swamppaste", 10)
                give("nails_iron", 12)
                locOp("fossil_rowboat_lithkren", "Build", near = ROWBOAT, expectDialogue = true, options = listOf("Not yet."))
                expectState(DragonSlayerII.BOAT_BUILT)
                carriesOn(DragonSlayerII.BOAT_BUILT, "dallas_jones_fossil_boat", DALLAS_BOAT, DragonSlayerII.DOORS, listOf("I'm ready."))
                standAt(DALLAS_DOORS.translate(1, 0), teleport = true)
                carriesOn(DragonSlayerII.DOORS, "dallas_jones_dungeon", DALLAS_DOORS, DragonSlayerII.LOOK_AROUND_DOORS)
                closedAndRelogged(DragonSlayerII.LOOK_AROUND_DOORS, "dallas_jones_dungeon", DALLAS_DOORS)
                locOp("lithkren_dungeon_skeleton", "Search", near = SKELETON, expectDialogue = true)
                expectState(DragonSlayerII.DIARY_FOUND)
                closedAndRelogged(DragonSlayerII.DIARY_FOUND, "dallas_jones_dungeon", DALLAS_DOORS)
                heldOp("lithkren_diary", "Read", expectDialogue = true)
                expectState(DragonSlayerII.DIARY_READ)
                carriesOn(DragonSlayerII.DIARY_READ, "dallas_jones_dungeon", DALLAS_DOORS, DragonSlayerII.FIND_BOB)
            }
        )
    }

    /** Chapter 4's talks (90-125; the potion and the dream, 105-111, are the dream item's) the same way. */
    @Test
    fun GameTestState.`dragon slayer ii every stage of chapter 4 carries on after a closed chat and a relog`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *CH4_SCRIPTS) {
                requirements()
                give("twocats_amuletofcatspeak")
                wear("twocats_amuletofcatspeak")
                carriesOn(DragonSlayerII.FIND_BOB, "death_growncat_black", Ds2Dream.BOB_SPOT, DragonSlayerII.SOPHANEM, scripted = true)
                closedAndRelogged(DragonSlayerII.SOPHANEM, "death_growncat_black", Ds2Dream.BOB_SPOT, scripted = true)
                // 95's own step: the Sphinx (the carpet ride there is chapter 4's).
                standAt(SPHINX.translate(0, -1), teleport = true)
                talk("ics_little_sphinx", at = SPHINX, options = listOf("Ask the Sphinx for help with Bob's memories."))
                expectState(DragonSlayerII.ONEIROMANCER)
                // The Moon Clan speaks only to a Seal of Passage (as chapter 4 brings it).
                give("lunar_seal_of_passage")
                standAt(ONEIROMANCER.translate(0, -1), teleport = true)
                carriesOn(DragonSlayerII.ONEIROMANCER, "lunar_oneiromancer", ONEIROMANCER, DragonSlayerII.POTION, listOf("Speak about Dragon Slayer II", "No thanks."))
                standAt(BY_BRAZIER_TILE, teleport = true)
                carriesOn(DragonSlayerII.ROBERT_KILLED, "death_growncat_black_lunar", Ds2Dream.BY_BRAZIER, DragonSlayerII.MEMORIES)
                carriesOn(DragonSlayerII.MEMORIES, "death_growncat_black_lunar", Ds2Dream.BY_BRAZIER, DragonSlayerII.KEYS)
            }
        )

    /**
     * The key pieces (125-129): at each count the stage's talk is closed at its first page and the player relogs, and the
     * count is unchanged; then a piece of its own moves it on (the maze's plinth, Camorra's tomb, Tristan's dig). The
     * Ungael piece is staged first: its fight is Vorkath's item.
     */
    @Test
    fun GameTestState.`dragon slayer ii every count of the key pieces carries on after a closed chat and a relog`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *PIECE_SCRIPTS) {
                requirements()
                closedAndRelogged(DragonSlayerII.KEYS, "reldo_normal", RELDO)
                talk("reldo_normal", at = RELDO, options = listOf("Ask about Tristan."))
                expectVarbit("ds2_mory", Ds2Keys.RELDO)
                setVarbit("ds2_mory", 0)
                setVarbit("ds2_frem", 35)
                closedAndRelogged(DragonSlayerII.ONE_PIECE, "reldo_normal", RELDO)
                // 126's step: the maze's centre plinth (its traps are the piece's own test).
                standAt(Ds2Maze.BY_CENTRE, teleport = true)
                locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
                expectCarrying("dragonkin_key_karam")
                expectState(DragonSlayerII.TWO_PIECES)
                closedAndRelogged(DragonSlayerII.TWO_PIECES, "shayzien_historian", AMELIA)
                // 127's step: Camorra's tomb, opened (the riddle is the piece's own test).
                setVarbit("ds2_zeah", Ds2Crypt.OPENED)
                give("torch_lit")
                // Inside Camorra's doors, where the crypt's way down ends.
                standAt(CoordGrid(1504, 9943, 1), teleport = true)
                locOp("ds2_tombstone_camorra", "Search", near = TOMB, expectDialogue = true)
                expectCarrying("dragonkin_key_zeah")
                expectState(DragonSlayerII.THREE_PIECES)
                closedAndRelogged(DragonSlayerII.THREE_PIECES, "reldo_normal", RELDO)
                // 128's step: Tristan's piece dug up (the orb's search is the piece's own test).
                setVarbit("ds2_mory", Ds2Keys.ORB)
                setVarbit("ds2_mory_coord", 1)
                standAt(Ds2Keys.DIG_SPOTS[0], teleport = true)
                give("spade")
                heldOp("spade", "Dig")
                expectCarrying("dragonkin_key_mory")
                expectState(DragonSlayerII.ALL_PIECES)
                standAt(DALLAS_DOORS.translate(1, 0), teleport = true)
                carriesOn(DragonSlayerII.ALL_PIECES, "dallas_jones_dungeon", DALLAS_DOORS, DragonSlayerII.FORGE)
            }
        )

    /** 125-129's journal: the first piece in the Quick guide's order not yet found, the ones before it done. */
    @Test
    fun GameTestState.`dragon slayer ii's journal shows the found key pieces as done`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.KEYS)
                journalSays("collect the four parts of the key")
                // Found out of the guide's order (Camorra's first): the maze is still the step.
                setVarbit("ds2_zeah", Ds2Crypt.PIECE)
                setVarbit("ds2", DragonSlayerII.ONE_PIECE)
                journalSays("Kharazi Jungle")
                setVarbit("ds2_karam", Ds2Maze.PIECE)
                setVarbit("ds2", DragonSlayerII.TWO_PIECES)
                journalSays("Varrock Castle")
                journalNotSays("Kharazi Jungle")
                setVarbit("ds2_mory", Ds2Keys.PIECE)
                setVarbit("ds2", DragonSlayerII.THREE_PIECES)
                journalSays("the dragonkin fortress")
                journalNotSays("Varrock Castle")
            }
        )

    /**
     * The forge to the fleet (130-170): each stage's talk closed (after the topic where the topic moves the stage), a
     * relog, then the stage's own step. Bob and Jardric are temp npcs a logout takes away: right after each relog, before
     * any talk (a scripted one would stage them), the login has them back.
     */
    @Test
    fun GameTestState.`dragon slayer ii every stage from the forge to the fleet carries on after a closed chat and a relog`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *FLEET_SCRIPTS) {
                requirements()
                standAt(DALLAS_DOORS.translate(1, 0), teleport = true)
                closedAndRelogged(DragonSlayerII.FORGE, "dallas_jones_dungeon", DALLAS_DOORS)
                // 130's step: the key remade at the forge (its doors and the heads' fire are the forge's own test).
                for (obj in listOf("dragonkin_key_frem", "dragonkin_key_zeah", "dragonkin_key_mory", "dragonkin_key_karam", "hammer")) give(obj)
                for (head in listOf("ds2_dragon_head_west", "ds2_dragon_head_north", "ds2_dragon_head_east")) setVarbit(head, 1)
                standAt(Ds2Forge.BY_ANVIL, teleport = true)
                useOnLoc("dragonkin_key_zeah", "ds2_ac_forge_anvil", near = FORGE_ANVIL, radius = 1, options = listOf("Yes"))
                expectCarrying("dragonkin_key")
                expectState(DragonSlayerII.KEY_FORGED)
                standAt(DALLAS_DOORS.translate(1, 0), teleport = true)
                closedAndRelogged(DragonSlayerII.KEY_FORGED, "dallas_jones_dungeon", DALLAS_DOORS)
                locOp("ds2_lithkren_dungeon_vault_door", "Unlock", near = ANCIENT_DOORS, radius = 3)
                expectState(DragonSlayerII.DOORS_OPEN)
                locOp("ds2_lithkren_dungeon_vault_door", "Enter", near = ANCIENT_DOORS, radius = 3)
                carriesOn(DragonSlayerII.DOORS_OPEN, "dallas_jones_vault", DALLAS_VAULT, DragonSlayerII.BOB_ESCAPED)
                // 150: without Ds2Vault's onPlayerLogin (spawnEscaped) nobody would be outside after the relog.
                relogged(DragonSlayerII.BOB_ESCAPED)
                expectNpc("death_growncat_black_child", Ds2Vault.BOB_OUTSIDE, radius = 2)
                expectNpc("jardric_lithkren", Ds2Vault.JARDRIC_OUTSIDE, radius = 2)
                carriesOn(DragonSlayerII.BOB_ESCAPED, "death_growncat_black_child", Ds2Vault.BOB_OUTSIDE, DragonSlayerII.SEE_ROALD, scripted = true)
                standAt(ROALD.translate(0, -1), teleport = true)
                // 155: closed after the topic, which moves the stage at once.
                setVarbit("ds2", DragonSlayerII.SEE_ROALD)
                talkAndClose("king_roald", closeAfter = 2, options = listOf("Talk about the dragon threat."), at = ROALD)
                expectState(DragonSlayerII.RECRUIT)
                relog()
                expectState(DragonSlayerII.RECRUIT)
                closedAndRelogged(DragonSlayerII.RECRUIT, "sir_amik_varze", AMIK)
                talk("sir_amik_varze", at = AMIK, options = listOf("Talk about the dragon threat."))
                expectVarbit("ds2_amik", 1)
                setVarbit("ds2_lathas", 1)
                talk("viking_brundt_child", at = BRUNDT, options = listOf("Ask about the dragon threat."))
                expectState(DragonSlayerII.LEADERS_GATHERED)
                // 161: without Ds2Leaders' onPlayerLogin (company.bring) Bob and Jardric would be gone after the relog.
                relogged(DragonSlayerII.LEADERS_GATHERED)
                expectNpc("death_growncat_black_child", Ds2Leaders.BOB_AT, radius = 2)
                expectNpc("jardric_lithkren", Ds2Leaders.JARDRIC_AT, radius = 2)
                standAt(ROALD.translate(0, -1), teleport = true)
                closedAndRelogged(DragonSlayerII.LEADERS_GATHERED, "king_roald", ROALD)
                locOp("ds2_varrock_door", "Open", near = Ds2Leaders.DINING_DOOR, radius = 1, expectDialogue = true, options = listOf("It's a good plan."))
                expectState(DragonSlayerII.MEETING_DONE)
                // 165: the same login line puts Bob back (Jardric left with the meeting).
                relogged(DragonSlayerII.MEETING_DONE)
                expectNpc("death_growncat_black_child", Ds2Leaders.BOB_AT, radius = 2)
                expectNpc("jardric_lithkren", Ds2Leaders.JARDRIC_AT, radius = 2, present = false)
                carriesOn(DragonSlayerII.MEETING_DONE, "death_growncat_black_child", Ds2Leaders.BOB_AT, DragonSlayerII.TO_THE_FLEET, scripted = true)
                // 170: the fleet is the next part's; a relog keeps the stage, and Bob stays gone.
                relogged(DragonSlayerII.TO_THE_FLEET)
                expectState(DragonSlayerII.TO_THE_FLEET)
                expectNpc("death_growncat_black_child", Ds2Leaders.BOB_AT, radius = 2, present = false)
            }
        )

    /**
     * 160 -> 161 at the third leader's topic, whichever leader is the last and however early the chat is closed after
     * it; an account left at 160 with all three agreed moves on at the login, or at Amik's, Brundt's or Roald's talk.
     */
    @Test
    fun GameTestState.`dragon slayer ii gathers the leaders whichever chat is closed last`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *LEADER_SCRIPTS) {
                requirements()
                val leaders =
                    listOf(
                        Triple("sir_amik_varze", "ds2_amik", AMIK) to "Talk about the dragon threat.",
                        Triple("kinglathas_vis", "ds2_lathas", LATHAS) to "Talk about the dragon threat.",
                        Triple("viking_brundt_child", "ds2_brundt", BRUNDT) to "Ask about the dragon threat.",
                    )
                for ((last, topic) in leaders) {
                    val (npc, varbit, at) = last
                    for ((other, _) in leaders) setVarbit(other.second, if (other == last) 0 else 1)
                    // The relog at 160 takes any earlier Bob away.
                    relogged(DragonSlayerII.RECRUIT)
                    expectNpc("death_growncat_black_child", Ds2Leaders.BOB_AT, radius = 2, present = false)
                    talkAndClose(npc, closeAfter = 2, options = listOf(topic), at = at)
                    expectVarbit(varbit, 1)
                    expectState(DragonSlayerII.LEADERS_GATHERED)
                    expectNpc("death_growncat_black_child", Ds2Leaders.BOB_AT, radius = 2)
                    expectNpc("jardric_lithkren", Ds2Leaders.JARDRIC_AT, radius = 2)
                }
                // An account saved at 160 with all three agreed (the old after-the-chat gathering): the login moves it
                // on (a declared relog: the plain relog check would call that move a loss).
                setVarbit("ds2_brundt", 0)
                setVarbit("ds2", DragonSlayerII.RECRUIT)
                setVarbit("ds2_brundt", 1)
                expectState(DragonSlayerII.RECRUIT)
                relogHere()
                expectState(DragonSlayerII.LEADERS_GATHERED)
                // The talks: the third agreement set while at 160 (no relog between), then each talk moves it on.
                for ((npc, at, heard) in listOf(
                    Triple("sir_amik_varze", AMIK, "I will be leaving for Varrock soon."),
                    Triple("viking_brundt_child", BRUNDT, "I shall be heading there soon"),
                    Triple("king_roald", ROALD, "Good work gathering the other leaders."),
                )) {
                    setVarbit("ds2_brundt", 0)
                    setVarbit("ds2", DragonSlayerII.RECRUIT)
                    setVarbit("ds2_brundt", 1)
                    expectState(DragonSlayerII.RECRUIT)
                    talk(npc, at = at, options = listOf(if (npc == "viking_brundt_child") "Ask about the dragon threat." else "Talk about the dragon threat."))
                    expectHeard(heard)
                    expectState(DragonSlayerII.LEADERS_GATHERED)
                }
                // 165 after Bob's lifetime ran out online: Roald brings him back.
                setVarbit("ds2", DragonSlayerII.MEETING_DONE)
                idle(Ds2Leaders.LIFETIME + 1)
                expectNpc("death_growncat_black_child", Ds2Leaders.BOB_AT, radius = 2, present = false)
                talk("king_roald", at = ROALD, options = listOf("Talk about the dragon threat."))
                expectHeard("Speak to Torfinn in Rellekka when you are ready")
                expectNpc("death_growncat_black_child", Ds2Leaders.BOB_AT, radius = 2)
            }
        )

    /** How many Karamjan key pieces [player] holds. */
    private fun karamPieces(player: org.rsmod.game.entity.Player): Int {
        val piece = PlaythroughNames.obj("dragonkin_key_karam")
        return player.inv.indices.sumOf { i -> player.inv[i]?.takeIf { it.id == piece }?.count ?: 0 }
    }

    /** At [state] after a relog (the login's own spawns run, nothing else yet). */
    private fun PlaythroughBuilder.relogged(state: Int) {
        setVarbit("ds2", state)
        relog()
        expectState(state)
    }

    /** At [state]: [npc]'s talk closed at its first page or menu, a relog, and the stage is still [state]. */
    private fun PlaythroughBuilder.closedAndRelogged(state: Int, npc: String, at: CoordGrid, scripted: Boolean = false) {
        setVarbit("ds2", state)
        // talk (not talkAndClose): a scripted npc is the quest's live spawn, clicked as it stands (talkAndClose would
        // stage a second one that outlives every relog).
        talk(npc, at = at, scripted = scripted, closeAt = CloseAt.AfterPages(0))
        expectState(state)
        relog()
        expectState(state)
    }

    /** [closedAndRelogged], then [npc]'s whole talk moves the stage on to [next]. */
    private fun PlaythroughBuilder.carriesOn(state: Int, npc: String, at: CoordGrid, next: Int, options: List<String> = emptyList(), scripted: Boolean = false) {
        closedAndRelogged(state, npc, at, scripted)
        talk(npc, at = at, options = options, scripted = scripted)
        expectState(next)
    }

    /** The entrance to the bottom floor and through Camorra's doors (Wiki: NE ladder, then far east). */
    private fun PlaythroughBuilder.cryptDown() {
        locOp("ds2_tomb_entry", "Enter", near = CRYPT_ENTRY)
        expectNear(Ds2Crypt.CRYPT_TOP, radius = 2, walkable = true)
        locOp("ds2_tomb_ladder_top_right", "Climb-down", near = CoordGrid(1524, 9967, 3), radius = 60)
        locOp("ds2_tomb_ladder_top", "Climb-down", near = CoordGrid(1528, 9950, 2), radius = 30)
        locOp("ds2_tomb_door_camorra_l", "Open", near = CoordGrid(1504, 9944, 1), radius = 40)
        expectNear(CoordGrid(1504, 9943, 1), radius = 2)
    }

    /** Takes each bust from its corner and places them north, east, south, west. */
    private fun PlaythroughBuilder.placeBusts(order: List<String>) {
        for (hero in order) locOp("ds2_tomb_bust_$hero", "Take", near = TOMB, radius = 6)
        for ((hero, plinth) in order.zip(listOf("north", "east", "south", "west"))) {
            useOnLoc("ds2_bust_$hero", "ds2_tomb_plinth_$plinth", near = TOMB, radius = 6)
        }
    }

    private fun PlaythroughBuilder.journalSays(text: String) {
        server("the journal: $text") { player ->
            val shown = QuestJournalText.currentText(player, DRAGON_SLAYER_II.listRow)
            check(text in shown) { "the journal says: $shown" }
        }
    }

    private fun PlaythroughBuilder.journalNotSays(text: String) {
        server("the journal no longer: $text") { player ->
            val shown = QuestJournalText.currentText(player, DRAGON_SLAYER_II.listRow)
            check(text !in shown) { "the journal still says: $shown" }
        }
    }

    internal companion object {
        /** The Wiki's requirements: quests, skills, 200 QP, A Tail of Two Cats and Otto's pyre lesson. */
        internal fun PlaythroughBuilder.requirements() {
            // Icthlarin's Little Helper: A Tail of Two Cats needs it, and the carpet to Sophanem checks it.
            for (quest in listOf(LEGENDS_QUEST, DREAM_MENTOR, ANIMAL_MAGNETISM, GHOSTS_AHOY, BONE_VOYAGE, CLIENT_OF_KOUREND, ICTHLARINS_LITTLE_HELPER, LunarDiplomacy.LUNAR_DIPLOMACY, TOTC)) {
                completeOtherQuest(quest)
            }
            // TODO(final): Otto's pyre lesson through Barbarian Training's own steps, not set.
            setVarbit("brut_craft_ship", 1)
            for ((stat, level) in SKILLS) setLevel(stat, level)
            setQuestPoints(DragonSlayerII.REQUIRED_QP)
        }
        /**
         * The Spawn's kill needs the npc hit/death scripts (NpcKilledEvent, TempSpawns' onKilled). The
         * climbs (the fossil ladder and stairs, Lithkren's stairs and trapdoor) are TransportFallback's rows
         * and DungeonLadderScript's handlers; without them a click only worked when an earlier test in
         * the shard had left them bound ("Nothing interesting happens").
         */
        val SCRIPTS = arrayOf<KClass<out PluginScript>>(DragonSlayerII::class, TempSpawnsScript::class, NpcHitScript::class, NpcDeathScript::class, DungeonLadderScript::class, TransportFallback::class)

        /**
         * Chapter 4 adds Bob (A Tail of Two Cats), the potion (Dream Mentor's spec) and the dream; BossHitRulesScript lets
         * Protect from Missiles take only half of Robert's arrows (his spec's prayer_blocks), as the game's server does:
         * without it the fight is against an easier Robert, whose arrows the prayer takes whole.
         */
        val CH4_SCRIPTS =
            SCRIPTS + arrayOf(Ds2Dream::class, TailOfTwoCats::class, DreamMentor::class, WaterSources::class, MagicCarpets::class, ShantayPass::class, LunarDiplomacy::class, BossHitRulesScript::class)

        val CRYPT_SCRIPTS = SCRIPTS + arrayOf(Ds2Crypt::class)
        val MAZE_SCRIPTS = SCRIPTS + arrayOf(Ds2Maze::class)
        val UNGAEL_SCRIPTS = SCRIPTS + arrayOf(Ds2Ungael::class)
        val TORFINN = CoordGrid(2641, 3697, 0) // Wiki
        val UNGAEL_LAB_DOOR = CoordGrid(2249, 4078, 0) // Quest Helper
        const val UNGAEL_ENTER = "Enter"
        val FORGE_SCRIPTS = SCRIPTS + arrayOf(Ds2Forge::class)
        val VAULT_SCRIPTS = SCRIPTS + arrayOf(Ds2Forge::class, Ds2Vault::class)
        // A World United plays from the spec (DragonSlayerII binds it).
        val LEADER_SCRIPTS = SCRIPTS + arrayOf(Ds2Leaders::class)
        val ROALD = CoordGrid(3222, 3473, 0) // Quest Helper
        val AMIK = CoordGrid(2962, 3338, 2) // Quest Helper
        val LATHAS = CoordGrid(2578, 3293, 1) // Quest Helper
        val BRUNDT = CoordGrid(2658, 3666, 0) // Quest Helper
        val ANCIENT_DOORS = CoordGrid(3550, 10425, 0) // Quest Helper
        val DALLAS_VAULT = CoordGrid(1566, 5099, 0) // Quest Helper
        val CAVERN_DOOR = CoordGrid(1759, 5343, 1) // map
        val FORGE_STEPS = CoordGrid(1744, 5323, 0) // map
        val FORGE_ANVIL = CoordGrid(1748, 5288, 1) // Quest Helper
        val MAZE_CAVE = CoordGrid(2943, 2894, 0) // map
        val JONATHAN = CoordGrid(1751, 3588, 0) // infobox spawn
        val AMELIA = CoordGrid(1540, 3543, 0) // infobox spawn
        val VEOS_PISC = coords("0_28_57_32_42") // the quests' spawn (Client of Kourend)
        val ISTORIA = coords("0_24_159_16_48") // the quests' spawn (Tale of the Righteous)
        val IMEROMINIA = coords("0_24_159_14_54") // Wiki map
        val CRYPT_ENTRY = CoordGrid(1483, 3548, 0) // Wiki
        val CRYPT_EXIT = CoordGrid(1483, 9950, 3) // map
        val TOMB = CoordGrid(1503, 9938, 1) // map

        /** The key pieces: the Tristan piece's npcs, the census bookcase and the spade. */
        val KEY_SCRIPTS = SCRIPTS + arrayOf(Ds2Keys::class, AnimalMagnetism::class, GhostsAhoyRobes::class, SpadeDig::class)
        /** The four pieces' own scripts (the key pieces' stages). */
        val PIECE_SCRIPTS = KEY_SCRIPTS + arrayOf(Ds2Crypt::class, Ds2Maze::class)
        /** The forge, the vault and A World United (the forge to the fleet). */
        val FLEET_SCRIPTS = SCRIPTS + arrayOf(Ds2Forge::class, Ds2Vault::class, Ds2Leaders::class)
        val RELDO = CoordGrid(3209, 3492, 0) // Quest Helper
        val BOOKCASE = CoordGrid(3211, 3495, 0) // Wiki
        val SARAH = CoordGrid(3675, 3469, 0) // infobox spawn
        val AVA = CoordGrid(3093, 3357, 0) // Quest Helper

        val SPHINX = CoordGrid(3297, 2785, 0)
        /** MagicCarpets.Station's Rug Merchant spawns (Wiki "Magic carpet"). */
        val SHANTAY_CARPET = CoordGrid(3311, 3109, 0)
        val LOKAR = CoordGrid(2621, 3694, 0) // infobox spawn (npcs_members_infobox.toml, Lokar Searunner)
        val BENTLEY = CoordGrid(2222, 3796, 2) // infobox spawn
        val POLLNIVNEACH_CARPET = CoordGrid(3348, 2942, 0)
        val ONEIROMANCER = CoordGrid(2151, 3868, 0) // Quest Helper
        val SINK = CoordGrid(2076, 3899, 0)
        val BY_SINK = CoordGrid(2076, 3898, 0)
        val BRAZIER = CoordGrid(2072, 3911, 0)
        val BY_BRAZIER_TILE = CoordGrid(2072, 3909, 0) // Dream Mentor's
        val DREAM_BOB = CoordGrid(1824, 5209, 2)
        val DREAM_NOT_BOB = CoordGrid(1826, 5209, 2)
        val BARRIER = CoordGrid(1824, 5216, 2)
        /** The dream's map square (Ds2Dream: a login in it after his death wakes by the brazier). */
        val DREAM_SQUARE_X = 1792..1855
        val DREAM_SQUARE_Z = 5184..5247
        /** Wiki "Robert the Strong": crush works best; armour against his arrows; food. Anglerfish: as other end game kits. */
        val ROBERT_KIT =
            CombatGear(
                "end game crush",
                CombatStats.END_GAME,
                weapon = "inquisitors_mace",
                armour = CombatGear.END_GAME_MELEE.armour,
                food = "anglerfish",
            )
        /** specs/robert_the_strong.toml: his Strong Arrow hits 50 to 60, none of his other hits that much. */
        const val STRONG_ARROW_MIN = 50

        val ALEC = CoordGrid(2457, 2868, 0)
        val DALLAS_MUSA = CoordGrid(2920, 3145, 0)
        val DALLAS_LAIR = CoordGrid(2856, 9645, 0)
        val DALLAS_LAB = CoordGrid(2868, 9677, 0)
        val BLOCKAGE = CoordGrid(2860, 9648, 0)
        val MACHINERY = CoordGrid(2872, 9675, 0)
        val MURAL = CoordGrid(2866, 9680, 0)

        // The House on the Hill (transports: Shortest Path's data; locs: the rev 243 map).
        val BASEMENT = CoordGrid(3768, 3868, 0)
        val DALLAS_HOUSE = CoordGrid(3762, 3868, 0)
        val CHEST_1 = CoordGrid(3764, 3872, 0)
        val MAP = CoordGrid(3763, 3868, 0)
        val LADDER = CoordGrid(3767, 3866, 0)
        val TRAPDOOR = CoordGrid(3767, 3866, 1)
        val CHEST_2 = CoordGrid(3766, 3873, 1)
        val STAIRS_TOP = CoordGrid(3754, 3868, 1)
        val STAIRS = CoordGrid(3754, 3868, 0)
        val FUNGI = CoordGrid(3755, 3873, 0)
        val BRIAR = CoordGrid(3764, 3861, 0)
        val MUSHTREE = CoordGrid(3790, 3876, 0)

        // To Lithkren (Quest Helper's tiles; transports: Shortest Path's data).
        val JARDRIC_CAMP = CoordGrid(3719, 3812, 0)
        val ROWBOAT = CoordGrid(3658, 3848, 0)
        val JARDRIC_BOAT = CoordGrid(3661, 3851, 0)
        val DALLAS_BOAT = CoordGrid(3663, 3849, 0)
        val LITHKREN_STAIRS = CoordGrid(3559, 4004, 0)
        val LITHKREN_TRAPDOOR = CoordGrid(3555, 3999, 1)
        val LITHKREN_STAIRS_DOWN = CoordGrid(3555, 4004, 0)
        val LITHKREN_DUNGEON = CoordGrid(3549, 10448, 0)
        val DALLAS_DOORS = CoordGrid(3549, 10419, 0)
        val SKELETON = CoordGrid(3555, 10419, 0)
        val SKILLS =
            listOf(
                "magic" to 75,
                "smithing" to 70,
                "mining" to 68,
                "crafting" to 62,
                "agility" to 60,
                "thieving" to 60,
                "construction" to 50,
                "hitpoints" to 50,
            )
    }
}
