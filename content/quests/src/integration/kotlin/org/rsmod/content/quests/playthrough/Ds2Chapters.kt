package org.rsmod.content.quests.playthrough

import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.Ds2Crypt
import org.rsmod.content.quests.dragonslayer2.Ds2Dream
import org.rsmod.content.quests.dragonslayer2.Ds2Keys
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.map.CoordGrid
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BARRIER
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BENTLEY
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BRAZIER
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BY_BRAZIER_TILE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DREAM_BOB
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DREAM_NOT_BOB
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LOKAR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ONEIROMANCER
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.POLLNIVNEACH_CARPET
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ROBERT_KIT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.SHANTAY_CARPET
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.SINK
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.SPHINX
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.STRONG_ARROW_MIN
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ALEC
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BLOCKAGE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BRIAR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BRUNDT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.CHEST_1
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.CHEST_2
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_BOAT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_DOORS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_HOUSE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_LAB
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_LAIR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_MUSA
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.FUNGI
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.JARDRIC_BOAT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.JARDRIC_CAMP
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LADDER
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_DUNGEON
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_STAIRS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_STAIRS_DOWN
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.LITHKREN_TRAPDOOR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MACHINERY
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MAP
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MURAL
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.MUSHTREE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ROWBOAT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.SKELETON
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.STAIRS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.STAIRS_TOP
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.TRAPDOOR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.TORFINN
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.UNGAEL_ENTER
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.UNGAEL_LAB_DOOR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.AMELIA
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.AVA
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.BOOKCASE
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.CRYPT_ENTRY
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.CRYPT_EXIT
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.TOMB
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.RELDO
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.SARAH
import org.rsmod.content.quests.playthrough.Ds2Picks.cryptRiddle
import org.rsmod.content.quests.playthrough.Ds2Picks.fossilMap
import org.rsmod.content.quests.playthrough.Ds2Picks.tristanDig

/**
 * Dragon Slayer II's chapter steps, from where each part starts to where it ends: shared by the chapter tests in
 * [DragonSlayerIIPlaythroughTest] (each with its own start, the stage set and the player put there) and the whole
 * quest's playthrough ([Ds2WholeQuestPlaythroughTest]: the player travels there and brings what the step needs).
 * `staged = true` is the chapter test's way: the item is handed over where the step needs it, after the refusal
 * without it. `staged = false`: the player already carries it, brought from the bank or earned before.
 */
internal object Ds2Chapters {
    /** Chapter 1: Alec Kincade, the requirements met, starts the quest. */
    fun PlaythroughBuilder.alecStarts() {
        talk("alec_kincade", at = ALEC, options = listOf("How can I gain access to the Guild?", "Yes."))
        expectHeard("Head to Karamja Wines, Spirits, and Beers at Musa Point.")
        expectState(DragonSlayerII.STARTED)
    }

    /** Chapter 1: Dallas Jones at Musa Point. */
    fun PlaythroughBuilder.dallasAtMusa() {
        talk("dallas_jones_musa", at = DALLAS_MUSA, options = listOf("Yes I know it well."))
        expectHeard("Meet me in Elvarg's Lair beneath Crandor when you're ready to begin.")
        expectState(DragonSlayerII.LAIR)
    }

    /** Chapter 1: Dallas in Elvarg's lair, the blockage (Investigate, then mined) and the laboratory's notes. */
    fun PlaythroughBuilder.lairToLab(staged: Boolean) {
        talk("dallas_jones_crandor_lair", at = DALLAS_LAIR)
        expectHeard("Elvarg's attack on Crandor is a bit of an anomaly. We're here to work out why.")
        expectState(DragonSlayerII.LOOK_AROUND)

        // The blockage: Investigate, then mine through it (a pickaxe first).
        locOp("dragon_slayer_mine_tunnel_right", "Investigate", near = BLOCKAGE)
        expectState(DragonSlayerII.BLOCKAGE)
        talk("dallas_jones_crandor_lair", at = DALLAS_LAIR, options = listOf("Let's talk about the investigation."))
        expectHeard("Good work. I'm afraid you'll need to be the one to do the mining.")
        if (staged) {
            locOp("dragon_slayer_mine_tunnel_right", "Mine", near = BLOCKAGE)
            expectMessage("You need a pickaxe to mine through the blockage.")
            expectState(DragonSlayerII.BLOCKAGE)
            give("bronze_pickaxe")
        }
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
    }

    /** Chapter 1: the mural lets the Spawn out (fought to death), the mural again, Dallas sends you to Fossil Island. */
    fun PlaythroughBuilder.spawnAndMural(staged: Boolean) {
        // The mural lets the Spawn out of the strange egg, and it strikes first; killed, the mural again.
        if (staged) {
            setCombatStats(CombatStats.END_GAME)
            give(SPAWN_WEAPON)
            wear(SPAWN_WEAPON)
        }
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

    /**
     * Chapter 2, from the basement: Dallas, the 24 map pieces (handed to him on the way), the puzzle as the game
     * shuffled it, "Finishing the map".
     */
    fun PlaythroughBuilder.houseOnTheHill(world: () -> GameTestScope, mapLocs: LocRegistry?) {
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

        // The puzzle as the game shuffled it (a random pick), from the grid.
        locOp("fossil_dragonkin_map", "Complete", near = MAP)
        fossilMap(world, mapLocs)
        expectState(DragonSlayerII.MAP_SOLVED)

        talk("dallas_jones_fossil_island", at = DALLAS_HOUSE)
        expectHeard("I do believe you've got it! Yes, we should be able to find Lithkren now.")
        expectState(DragonSlayerII.JARDRIC)
        talk("dallas_jones_fossil_island", at = DALLAS_HOUSE)
        expectHeard("We'll need a boat to get to Lithkren. Jardric should be able to help us. See if you can find him. He should be somewhere on the island.")
    }

    /** Chapter 3: Jardric at the museum camp. */
    fun PlaythroughBuilder.jardricAtCamp() {
        talk("jardric_camp", at = JARDRIC_CAMP)
        expectHeard("There should be a good spot to build the boat on the west side of the island, near the mushroom forest.")
        expectState(DragonSlayerII.BUILD_BOAT)
    }

    /** The rowboat's materials (Jardric's list): a hammer, a saw, 8 oak planks, 10 swamp paste, 12 nails. */
    val BOAT_KIT = listOf("hammer" to 1, "poh_saw" to 1, "plank_oak" to 8, "swamppaste" to 10, "nails_iron" to 12)

    /** Chapter 3: the rowboat built at its space ("Not yet.", then "I'm ready." with Dallas) and rowed to Lithkren. */
    fun PlaythroughBuilder.rowboatToLithkren(staged: Boolean) {
        // The rowboat space: nothing to build with, then Jardric's list.
        if (staged) {
            locOp("fossil_rowboat_lithkren", "Build", near = ROWBOAT)
            expectMessage("You need a hammer, a saw, 8 oak planks, 10 swamp paste, 12 nails to build the boat.")
        }
        talk("jardric_boat", at = JARDRIC_BOAT)
        expectHeard("Hello again. This should be a good place to build the boat.")
        if (staged) for ((obj, count) in BOAT_KIT) give(obj, count)
        locOp("fossil_rowboat_lithkren", "Build", near = ROWBOAT, expectDialogue = true, options = listOf("Not yet."))
        expectHeard("Well don't take too long. We've had to wait years for this. I don't want to wait much longer.")
        expectState(DragonSlayerII.BOAT_BUILT)
        expectNotCarrying("plank_oak")
        expectNotCarrying("nails_iron")
        talk("dallas_jones_fossil_boat", at = DALLAS_BOAT, options = listOf("I'm ready."))
        expectHeard("Look at this place! I'm going to explore and see what I can find.")
        expectNear(DragonSlayerII.LITHKREN_LANDING, radius = 2)
        expectState(DragonSlayerII.DOORS)
    }

    /** Chapter 3: Lithkren's way down, Dallas at the Ancient Doors, the charred skeleton's diary; Dallas sends you to Bob. */
    fun PlaythroughBuilder.lithkrenDoors() {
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

    /** Chapter 4: Bob at A Tail of Two Cats' Catherby spot; he talks to a worn catspeak amulet. */
    fun PlaythroughBuilder.bobAtCatherby() {
        talk("death_growncat_black", at = Ds2Dream.BOB_SPOT, scripted = true)
        expectHeard("Well that all sounds great to me")
        expectState(DragonSlayerII.SOPHANEM)
        talk("death_growncat_black", at = Ds2Dream.BOB_SPOT, scripted = true)
        expectHeard("I'm on my way to Sophanem to see the Sphinx.")
    }

    /**
     * Chapter 4: Wiki Dragon Slayer II quick guide ("Bob the Cat"): "Travel to Sophanem", with coins for the magic carpet.
     * AUTHORED routing (no source names the legs; Wiki "Magic carpet" gives the stops): the Shantay Pass carpet to
     * Pollnivneach, then the south carpet to Sophanem, all real in-server actions (200 coins a ride). The Shantay Pass
     * gate takes one Shantay pass (Wiki "Shantay pass (item)": 5 coins from Shantay).
     */
    fun PlaythroughBuilder.carpetsToSophanem() {
        talk("magic_carpet_seller1", at = SHANTAY_CARPET, options = listOf("Yes please.", "I want to travel to Pollnivneach."))
        talk("magic_carpet_seller3", at = POLLNIVNEACH_CARPET, options = listOf("Yes please.", "I want to travel to Sophanem."))
    }

    /** Chapter 4: the Sphinx; cats talk to the player from here on, amulet or not. */
    fun PlaythroughBuilder.sphinx() {
        talk("ics_little_sphinx", at = SPHINX, options = listOf("Ask the Sphinx for help with Bob's memories."))
        expectHeard("You feel a strange tingling as the Sphinx casts her enchantment upon you.")
        expectState(DragonSlayerII.ONEIROMANCER)
    }

    /**
     * Chapter 4: Wiki quick guide: "Head to Lunar Isle ... bring your Seal of Passage". In-server route (Lunar Diplomacy's
     * own): Lokar Searunner at Rellekka sails to Pirates' Cove, and Captain Bentley sails on to Lunar Isle
     * (Transcript:Lokar Searunner, Transcript:Captain Bentley); the landing tiles are that quest's authored ones
     * (lunar_diplomacy.toml). AUTHORED routing: no source names these legs for Dragon Slayer II.
     */
    fun PlaythroughBuilder.boatsToLunarIsle() {
        talk("lunar_fremennik_pirate_1op", at = LOKAR, options = listOf("Go now."))
        talk("lunar_pirate_captain_1op", at = BENTLEY)
    }

    /**
     * Chapter 4: the Oneiromancer (Bob beside her): the shared dream, and a dream vial. Lunar Diplomacy is loaded too, so
     * she opens the quest chooser in every mode (not speakAbout: plain runs).
     */
    fun PlaythroughBuilder.oneiromancer() {
        talk("lunar_oneiromancer", at = ONEIROMANCER, options = listOf("Speak about Dragon Slayer II", "No thanks."))
        expectHeard("Here's a vial for your potion. Good luck.")
        expectCarrying("dream_vial_empty")
        expectState(DragonSlayerII.POTION)
    }

    /**
     * Chapter 4: the Potion of Shared Dreaming (Dream Mentor's recipe, taken at ds2 105), from the sink by [BY_SINK]
     * (the player there). Staged: each ingredient and tool handed over where it is used.
     */
    fun PlaythroughBuilder.potion(staged: Boolean) {
        useOnLoc("dream_vial_empty", "lunar_moonclan_sink_small", near = SINK, radius = 2)
        idle(3)
        expectCarrying("dream_vial_water")
        if (staged) give("eadgar_goutweed_herb")
        useOnHeld("eadgar_goutweed_herb", "dream_vial_water")
        expectCarrying("dream_vial_weed")
        if (staged) give("astralrune")
        if (staged) give("hammer")
        useOnHeld("hammer", "astralrune")
        expectCarrying("dream_astral_shards")
        if (staged) give("pestle_and_mortar")
        useOnHeld("pestle_and_mortar", "dream_astral_shards")
        expectCarrying("dream_groundastral")
        useOnHeld("dream_groundastral", "dream_vial_weed")
        expectCarrying("dream_vial_full")
    }

    /** Chapter 4: the Ceremonial Brazier lit, Bob there, the potion into the flames: into Bob's dream. */
    fun PlaythroughBuilder.brazierToDream(staged: Boolean) {
        if (staged) give("tinderbox")
        standAt(BY_BRAZIER_TILE, teleport = staged)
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
    }

    /**
     * Chapter 4: Robert the Strong, the real fight: Protect from Missiles (his ranged max hit is 34, Wiki), food below
     * half, and behind a pillar from his Strong Arrow (RobertPillarHide). Staged: kitted before the barrier (beyond it he
     * is on the player at once, and a Wear click waits for his fight); not staged, the kit is already worn.
     */
    fun PlaythroughBuilder.robert(world: () -> GameTestScope, collision: CollisionFlagMap, staged: Boolean) {
        if (staged) {
            setCombatStats(CombatStats.END_GAME)
            // Wiki "Robert the Strong": "Crush attacks work the best, as his crush defence is the lowest" (60, slash
            // 180: a bare whip hit 19% and lost). The end game melee armour with an inquisitor's mace, none of it behind
            // a quest. Piety is left out: it wants King's Ransom, which Dragon Slayer II doesn't.
            for (obj in ROBERT_KIT.armour + ROBERT_KIT.weapon) {
                give(obj)
                wear(obj)
            }
            give(ROBERT_KIT.food, ROBERT_FOOD)
        }
        locOp("ds2_dream_barrier", "Pass-through", near = BARRIER, radius = 10)
        pray("protect_from_missiles")
        server("Robert the Strong is beaten, hiding from his Strong Arrow") { _ ->
            val scope = world()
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
    }

    /** Chapter 4: Bob's memories by the brazier, then the key pieces. */
    fun PlaythroughBuilder.bobsMemories() {
        talk("death_growncat_black_lunar", at = Ds2Dream.BY_BRAZIER)
        expectHeard("Don't worry, I'll be careful.")
        expectState(DragonSlayerII.MEMORIES)
        talk("death_growncat_black_lunar", at = Ds2Dream.BY_BRAZIER)
        expectHeard("Could you remind me where those key pieces are?")
        expectState(DragonSlayerII.KEYS)
    }

    /**
     * The Fremennik key piece: Brundt in his longhall, then Torfinn's boat to Ungael. Staged: the player is put by each
     * of them; not staged, walked there.
     */
    fun PlaythroughBuilder.brundtToUngael(staged: Boolean) {
        standAt(BRUNDT.translate(0, -1), teleport = staged)
        // Every live script: his Lunar Diplomacy and Fremennik Trials talks are offered too, so the quest is picked first.
        talk("viking_brundt_child", at = BRUNDT, options = listOf("Speak about Dragon Slayer II", "Ask about the dragonkin fortress."))
        expectHeard("Go see Torfinn on the docks. He can take you to Ungael.")
        expectVarbit("ds2_frem", Ds2Ungael.TALKED)
        standAt(TORFINN.translate(0, -1), teleport = staged)
        talk("torfinn_no_travel", at = TORFINN, options = listOf("I'm ready."))
        expectNear(Ds2Ungael.ARRIVAL, radius = 2)
    }

    /**
     * The quest's Vorkath, fought for real in his crater (VorkathStrictRouteTest's kit, Wiki "Vorkath/Strategies"), and
     * out over the north ice chunks to the lab side. Staged: the kit packed here, before the chunks (inside he is on the player at once); not
     * staged, it is worn and carried already.
     */
    fun PlaythroughBuilder.questVorkath(world: () -> GameTestScope, floor: Set<CoordGrid>, crumble: ComponentType, staged: Boolean) {
        // No auto-retaliate and the crossbow's Rapid: the strategy's settings.
        setVarp("option_nodef", 1)
        if (staged) {
            with(VorkathStrictRouteTest.KIT) { pack() }
            give(VorkathStrictRouteTest.VENOM_CURE + "4", VorkathStrictRouteTest.VENOM_CURE_POTIONS)
            give(VorkathStrictRouteTest.ANTIFIRE, VorkathStrictRouteTest.ANTIFIRES)
            for ((rune, count) in VorkathStrictRouteTest.CRUMBLE_RUNES) give(rune, count)
        }
        setVarp("com_mode", VorkathStrictRouteTest.RAPID)
        heldOp(VorkathStrictRouteTest.ANTIFIRE, "Drink")
        locOp(VorkathStrictRouteTest.CHUNKS, "Climb-over", near = VorkathStrictRouteTest.CHUNKS_AT, radius = 0)
        expectNear(Ds2Ungael.CRATER_LAND, radius = 0, walkable = true)
        server("the quest's Vorkath, awake, killed as a player kills him") { _ ->
            val fought = VorkathStrictRouteTest.fightQuestVorkath(world(), floor, crumble)
            println("WON-FIGHT vorkath_quest: $fought; the kit of VorkathStrictRouteTest")
        }
        idle(10)
        expectVarbit("ds2_frem", Ds2Ungael.DEFEATED)
        // Wiki: "Once he is defeated, move past him to the north-west to find a Dragonkin laboratory": out over the
        // north ice chunks, whose Climb-over the cache shows from here on.
        climbNorth(out = true)
    }

    /** The crater's north ice chunks (specs/vorkath.toml [[arena.ways]]): out onto the lab side, or in onto the floor. */
    fun PlaythroughBuilder.climbNorth(out: Boolean) {
        locOp(NORTH_CHUNKS, "Climb-over", near = NORTH_CHUNKS_AT, radius = 0)
        expectNear(if (out) NORTH_OUT else NORTH_LAND, radius = 1, walkable = true)
    }

    /** The north ice chunks (a multiloc: Climb-over from ds2_frem 30), where the map has them, and their two landings. */
    const val NORTH_CHUNKS = "ungael_crater_exit"
    val NORTH_CHUNKS_AT = CoordGrid(2272, 4077, 0)
    val NORTH_LAND = CoordGrid(2272, 4076, 0)
    val NORTH_OUT = CoordGrid(2272, 4078, 0)

    /**
     * Past him, the laboratory: a note, then the lever, the door and the chest with the key piece and the ancient cavern
     * key. Staged: the player is put by each; not staged, walked there.
     */
    fun PlaythroughBuilder.ungaelLab(staged: Boolean) {
        // The entrance's west side, where the lab lets the player out (its 3x3 covers the tile south of the door).
        standAt(Ds2Ungael.LAB_OUT, teleport = staged)
        locOp("ungael_lab_entrance", UNGAEL_ENTER, near = UNGAEL_LAB_DOOR)
        expectNear(Ds2Ungael.LAB_IN, radius = 2)
        // East of the notes' machine (turned, it runs north-south over the tile north of its corner).
        standAt(CoordGrid(2255, 10466, 0), teleport = staged)
        locOp("ungael_lab_machine_notes", "Inspect", near = CoordGrid(2254, 10465, 0), radius = 1)
        expectCarrying("ds2_ungael_notes_1")
        standAt(CoordGrid(2260, 10463, 0), teleport = staged)
        locOp("ungael_lab_lever_off", "Pull", near = CoordGrid(2260, 10464, 0), radius = 1)
        standAt(CoordGrid(2287, 10465, 0), teleport = staged)
        locOp("ungael_lab_door", "Open", near = CoordGrid(2288, 10465, 0), radius = 1)
        standAt(CoordGrid(2292, 10465, 0), teleport = staged)
        locOp("ungael_lab_chest_open_quest", "Search", near = CoordGrid(2292, 10466, 0), radius = 1)
        expectCarrying("dragonkin_key_frem")
        expectCarrying("ancient_cavern_key")
        expectVarbit("ds2_frem", Ds2Ungael.PIECE)
        expectState(DragonSlayerII.KEYS + 1)
    }

    /** Tristan's piece, first steps: Reldo in Varrock's palace library, the census bookcase, Reldo again. */
    fun PlaythroughBuilder.reldoAndCensus() {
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
    }

    /** Sarah Corvo in Port Phasmatys, with the amulet of ghostspeak worn. */
    fun PlaythroughBuilder.sarahCorvo() {
        talk("sarah_corvo", at = SARAH)
        expectHeard("Time for me to visit Draynor Manor.")
        expectVarbit("ds2_mory", Ds2Keys.SARAH)
    }

    /** Ava in Draynor Manor: her instructions, then the orb blown from the dragonstone and handed over. */
    fun PlaythroughBuilder.avaInstructions() {
        talk("anma_assistant", at = AVA, options = listOf("I need your help with a key piece."))
        expectHeard("Use a glassblowing pipe to craft a glass orb")
        expectVarbit("ds2_mory", Ds2Keys.AVA)
    }

    /** The orb blown (the pipe on the dragonstone, the molten glass carried) and finished by Ava. */
    fun PlaythroughBuilder.avaOrb() {
        useOnHeld("glassblowingpipe", "dragonstone")
        expectCarrying("ds2_orb_inert")
        talk("anma_assistant", at = AVA, options = listOf("I need your help with a key piece."))
        expectHeard("Ava gives you the finished locator orb.")
        expectCarrying("ds2_orb")
        expectVarbit("ds2_mory", Ds2Keys.ORB)
    }

    /** Tristan's dig, with the spade carried and the player inside the swamp: the piece where the game picked it. */
    fun PlaythroughBuilder.tristanPiece(world: () -> GameTestScope, mapLocs: LocRegistry?, flags: CollisionFlagMap) {
        tristanDig(world, mapLocs, flags)
        expectCarrying("dragonkin_key_mory")
        expectVarbit("ds2_mory", Ds2Keys.PIECE)
    }

    /** The crypt's entrance to the bottom floor and through Camorra's doors (Wiki: NE ladder, then far east). */
    fun PlaythroughBuilder.cryptDown() {
        locOp("ds2_tomb_entry", "Enter", near = CRYPT_ENTRY)
        expectNear(Ds2Crypt.CRYPT_TOP, radius = 2, walkable = true)
        locOp("ds2_tomb_ladder_top_right", "Climb-down", near = CoordGrid(1524, 9967, 3), radius = 60)
        locOp("ds2_tomb_ladder_top", "Climb-down", near = CoordGrid(1528, 9950, 2), radius = 30)
        locOp("ds2_tomb_door_camorra_l", "Open", near = CoordGrid(1504, 9944, 1), radius = 40)
        expectNear(CoordGrid(1504, 9943, 1), radius = 2)
    }

    /**
     * Camorra's piece, a light source carried: Amelia in Shayzien, the crypt walked down, the plaque's riddle as the
     * game picked it, the tomb searched and the crypt left by its exit ladder.
     */
    fun PlaythroughBuilder.camorraPiece(world: () -> GameTestScope, mapLocs: LocRegistry?) {
        talk("shayzien_historian", at = AMELIA)
        expectHeard("You'll find the entrance to the crypts in the Graveyard of Heroes")
        expectVarbit("ds2_zeah", Ds2Crypt.AMELIA)
        cryptDown()
        cryptRiddle(world, mapLocs)
        expectVarbit("ds2_zeah", Ds2Crypt.OPENED)
        locOp("ds2_tombstone_camorra", "Search", near = TOMB, expectDialogue = true)
        expectCarrying("dragonkin_key_zeah")
        expectVarbit("ds2_zeah", Ds2Crypt.PIECE)
        locOp("ds2_tomb_exit", "Climb-up", near = CRYPT_EXIT, radius = 60)
        expectNear(Ds2Crypt.SURFACE, radius = 2, walkable = true)
    }

    /** The Spawn's weapon: a whip, behind no quest (a dragon scimitar wants Monkey Madness I). */
    const val SPAWN_WEAPON = "abyssal_whip"

    /** Robert's food: the chapter's 20. */
    const val ROBERT_FOOD = 20
}
