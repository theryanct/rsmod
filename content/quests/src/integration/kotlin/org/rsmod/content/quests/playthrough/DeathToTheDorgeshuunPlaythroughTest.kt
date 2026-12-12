package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setSkillXpOverride
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.dttd.DttdTesting
import org.rsmod.content.quests.framework.blocks.FollowersScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.losttribe.LostTribe.Companion.LOST_TRIBE
import org.rsmod.content.quests.onesmallfavour.OsfWorld
import org.rsmod.content.quests.tearsofguthix.TearsMinigameTesting
import org.rsmod.content.quests.tearsofguthix.TearsOfGuthix
import org.rsmod.map.CoordGrid

/**
 * Death to the Dorgeshuun, start to finish, one block per Quest Helper stage (`dttd_main` 0-13):
 * Mistag's favour, Zanik and the robes, the tour of Lumbridge, the H.A.M. hideout, the storeroom,
 * the cell and Zanik's body, Juna and the tears, the water mill and Sigmund.
 *
 * Zanik follows for most of it and any jump the quest reads as a teleport sends her home, so her
 * legs are covered in short hops ([hop]) rather than one teleport. Two rolls a playthrough can't
 * steer are fixed by test-only switches: the tears' streams ([TearsMinigameTesting.allBlue]) and
 * the storeroom patrol's direction ([DttdTesting.patrolAway]).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DeathToTheDorgeshuunPlaythroughTest {
    @Test
    fun GameTestState.`death to the dorgeshuun start to finish`() =
        runPlaythrough(
            playthrough(
                DTTD,
                DeathToTheDorgeshuun::class,
                TearsOfGuthix::class,
                OsfWorld::class,
                TempSpawnsScript::class,
                FollowersScript::class,
            ) {
                server("test switches on") {
                    TearsMinigameTesting.allBlue = true
                    DttdTesting.patrolAway = true
                }
                completeOtherQuest(LOST_TRIBE)
                setLevel("agility", 23)
                setLevel("thieving", 23)
                setLevel("hitpoints", 99)

                // 0 -> 1: Mistag's favour.
                // After the three pages that follow "Yes.", the transcript returns to his menu: close there.
                talk("lost_tribe_mistag", at = MISTAG, options = listOf("What is this favour?", "Yes."), closeAt = CloseAt.AfterPages(3))
                expectState(DeathToTheDorgeshuun.STARTED)

                // 1 -> 2 -> 3: Zanik in the cellar, then two sets of robes.
                standAt(CELLAR, teleport = true)
                // "Yes, I'm {player}!": the test player's display name is empty.
                talk("dttd_zanik_cellar", at = ZANIK, options = listOf("Yes, I'm !", "OK"))
                expectState(DeathToTheDorgeshuun.MET_ZANIK)
                for (piece in HAM_SET) give(piece, 2)
                talk("dttd_zanik_cellar", at = ZANIK)
                expectState(DeathToTheDorgeshuun.TOUR)
                for (piece in HAM_SET) wear(piece)
                idle(2)

                // 3: the tour (Zanik follows: short hops only; a ladder's level jump is allowed).
                standAt(KEEP_FLOOR, teleport = true)
                standAt(DUKE_ROOM, teleport = true)
                idle(2)
                talk("duke_of_lumbridge", at = DUKE, options = speakAbout("Death to the Dorgeshuun") + listOf("Tell me about the treaty."))
                expectVarbit("dttd_tour_duke", 1)
                standAt(KEEP_FLOOR, teleport = true)
                hop(KEEP_FLOOR, KEEP_DOOR)
                // Out of the keep: "Walking outside the castle".
                standAt(OUTSIDE, teleport = true, expectDialogue = true)
                hop(OUTSIDE, MAN_SPOT)
                // Zanik walks after the hops (the tour only answers with her within 8 tiles).
                idle(8)
                talk("man2", at = MAN)
                expectVarbit("dttd_tour_citizens", 1)
                expectVarbit("dttd_zanik_in_cellar", 0) // bisect (CI 48033494403): after the man
                hop(MAN_SPOT, CHURCH)
                expectVarbit("dttd_zanik_in_cellar", 0) // bisect (CI 48033494403): after the hops to the church
                // Zanik walks after the hops (the tour only answers with her within 8 tiles).
                idle(8)
                expectVarbit("dttd_zanik_in_cellar", 0) // bisect (CI 48033494403): before Aereck
                talk("father_aereck", at = AERECK, options = speakAbout("Death to the Dorgeshuun") + listOf("Bye."))
                expectVarbit("dttd_tour_priest", 1)
                expectVarbit("dttd_zanik_in_cellar", 0) // bisect (CI 48029141357): after Aereck
                // West bank only: x=3241 north of 3228 is the River Lum, where Zanik can't follow
                // (she was stranded at 3236,3231; CI 48125243199 / 48129137024).
                for (hopTo in listOf(CoordGrid(3241, 3214, 0), CoordGrid(3235, 3220, 0), GOBLIN_EDGE)) {
                    standAt(hopTo, teleport = true)
                    idle(2)
                    expectVarbit("dttd_zanik_in_cellar", 0) // bisect: each hop toward the forest
                }
                // Diagnostics for the goblin scene (CI 48025555736): each gate of the tour tick.
                expectVarbit("dttd_zanik_in_cellar", 0)
                expectVarbit("dttd_tour_edge_warned", 0)
                expectNpc("dttd_zanik_follower", near = GOBLIN_EDGE, radius = 8)
                // The goblin Zanik reacts to (the runner only stages npcs a step talks to): worldNpc
                // puts it on its real toml spawn, east of the river (CI 48181700013: the old west-bank
                // tile was 11 tiles from any goblin spawn, so the check found none).
                worldNpc("goblin_unarmed_melee_1", GOBLINS)
                expectNpc("goblin_unarmed_melee_1", near = GOBLINS, radius = 6)
                // Over the Lumbridge bridge in hops of 12 tiles or less, Zanik following each one: a
                // longer jump sends her back to the cellar (CI 48186908473: edge -> watch was 16).
                for (hopTo in listOf(CoordGrid(3240, 3226, 0), CoordGrid(3249, 3226, 0), CoordGrid(3247, 3236, 0))) {
                    standAt(hopTo, teleport = true)
                    idle(4)
                    expectVarbit("dttd_zanik_in_cellar", 0) // bisect: each hop over the bridge
                }
                standAt(GOBLIN_WATCH, expectDialogue = true)
                expectVarbit("dttd_tour_goblins", 1)
                hop(GOBLIN_WATCH, SHOP_DOOR)
                // Zanik walks after the hops (the tour only answers with her within 8 tiles).
                idle(8)
                talk("generalshopkeeper1", at = SHOPKEEPER, options = listOf("Yes please. What are you selling?"))
                expectVarbit("dttd_tour_shop", 1)
                expectNotHeard("Zanik has gone back to the Lumbridge Castle cellar.") // CI 48125243199
                idle(1)
                talk("dttd_zanik_follower", options = listOf("Have you seen enough of Lumbridge yet?", "Yes please!"))
                expectState(DeathToTheDorgeshuun.TOLD_MARK)
                idle(2)

                // 4: the H.A.M. hideout: the deacon, Johanhus, the rubble, the trapdoor.
                // The talk walks the player to Zanik, who trails at the corner east of the shop (CI
                // 48221021239: talked at 3236,3230), so the hop starts there: from SHOP_DOOR its first
                // leg was a 26-tile jump and the tour's teleport check rightly sent her home.
                expectNpc("dttd_zanik_follower", near = ZANIK_TRAIL, radius = 6)
                hop(ZANIK_TRAIL, HAM_TOP)
                idle(4)
                expectNpc("dttd_zanik_follower", near = HAM_TOP, radius = 8) // bisect (CI 48083871437 step 91)
                locOp("osf_trapdoor_closed", "Open", near = HAM_TRAPDOOR)
                idle(3)
                standAt(HAM_INSIDE, teleport = true)
                idle(4)
                expectNpc("dttd_zanik_follower_ham", near = HAM_INSIDE, radius = 8) // bisect: through the trapdoor
                hop(HAM_INSIDE, NEAR_JOHANHUS)
                // Zanik walks after the hops (a follower within 10 tiles walks, not teleports); Johanhus
                // only takes the quest line with her within 8 (zanikInHideout).
                idle(6)
                expectNotHeard("Zanik has gone back to the Lumbridge Castle cellar.")
                expectNpc("dttd_zanik_follower_ham", near = NEAR_JOHANHUS, radius = 8)
                talk("favour_johanhus_ulsbrecht", at = JOHANHUS, options = listOf("Are you planning to do anything about the cave goblins?", "That's good."))
                expectVarbit("dttd_tour_ham_johanhus", 1)
                // The walk in passes the deacon (the hop's sixth leg lands 2 tiles from him), so Zanik's
                // "Walking near the HAM Deacon" has already played (focused 48223329800 step 175).
                standAt(BY_DEACON, teleport = true)
                expectVarbit("dttd_tour_ham_deacon", 1)
                standAt(BY_RUBBLE, teleport = true, expectDialogue = true)
                expectVarbit("dttd_ham_trapdoor_state", 1)
                locOp("dttd_ham_trapdoor_closed", "Pick-lock", near = HAM_STORE_TRAPDOOR) // two messages, no dialogue (focused 48224379062)
                expectState(DeathToTheDorgeshuun.STOREROOM)

                // 5: the storeroom.
                // The first guard spots you on the way in (his warning, three tiles off the ladder).
                locOp("dttd_ham_trapdoor_open", "Climb-down", near = HAM_STORE_TRAPDOOR) // the guard speaks once you step off (next step)
                expectNpc("dttd_zanik_follower_ham", near = STOREROOM_LANDING, radius = 4) // Zanik down with you (diag 48259365255: she was in Lumbridge by the 4th guard)
                standAt(BEHIND_GUARD_1, teleport = true)
                // From the west tile: the game wants you past him (x < his), and a plain approach paths to his south side (diag run 48229094069).
                talk("dttd_ham_guard_1", at = GUARD_1, from = BEHIND_GUARD_1)
                expectVarbit("dttd_guard_1_dead", 1)
                expectNpc("dttd_zanik_follower_ham", near = BEHIND_GUARD_1, radius = 6)
                locOp("dttd_cave_walls_cracked", "Squeeze-through", near = CRACK_SOUTH, radius = 1)
                expectNear(CRACK_SOUTH, 0)
                expectNpc("dttd_zanik_follower_ham", near = CRACK_SOUTH, radius = 1) // she squeezes through with you
                standAt(CRACK_NORTH, teleport = true)
                // from = the crack's own tile: without it the approach picked the far side (5195) and the squeeze
                // sent you back south (diag 48240404637: squeeze from=2569,5195 -> 5194). Wall locs are two-sided.
                locOp("dttd_cave_walls_cracked", "Squeeze-through", near = CRACK_NORTH, radius = 1, from = CRACK_NORTH)
                expectNear(CRACK_NORTH.translate(0, 1), 0)
                expectNpc("dttd_zanik_follower_ham", near = CRACK_NORTH.translate(0, 1), radius = 1) // she squeezes through with you (diag 8fbb8f5fd: left at 2566,5193)
                hop(CRACK_NORTH.translate(0, 1), BY_GUARD_2)
                talk("dttd_ham_guard_2", at = GUARD_2, options = listOf("Now!"))
                expectVarbit("dttd_guard_2_dead", 1)
                expectVarbit("dttd_guard_3_dead", 1)
                expectNpc("dttd_zanik_follower_ham", near = BY_GUARD_2, radius = 8)
                // The east guard (Wiki): stop just before he can see you with Zanik next to you, then run east and
                // south; he follows and Zanik shoots him as he passes. No "Wait here." (the Wiki: she won't shoot).
                hop(BY_GUARD_2, CORRIDOR_STOP)
                idle(2)
                expectState(DeathToTheDorgeshuun.STOREROOM)
                expectVarbit("dttd_guard_2_dead", 1)
                expectNpc("dttd_zanik_follower_ham", near = CORRIDOR_STOP, radius = 1) // next to you
                standAt(LURE_4_A, expectDialogue = true) // walked, 2 south of the corridor mouth: Zanik shoots him
                expectVarbit("dttd_guard_4_dead", 1)
                // The final guard: Zanik waits in the north-east, you come at him from the west.
                hop(LURE_4_A, NE_SPOT)
                idle(2)
                // From the south, inside the x=2577 passage (x=2578 is the wall-face column: "I can't reach that!").
                npcOpFrom("dttd_zanik_follower_ham", "Talk-to", dx = 0, dz = -1, options = listOf("Wait here."), expectDialogue = true)
                hop(NE_SPOT, CORRIDOR_EAST)
                hop(CORRIDOR_EAST, CORRIDOR_WEST)
                standAt(WEST_APPROACH, teleport = true, expectDialogue = true)
                expectVarbit("dttd_guard_5_dead", 1)
                locOp("poordoor_double_inner", "Open", near = MEETING_DOOR, expectDialogue = true)
                expectState(DeathToTheDorgeshuun.ZANIK_KILLED)

                // 6: out of the cell, Zanik's body to Juna.
                talk("favour_jimmy", at = JIMMY)
                locOp("favour_prisondoor", "Pick-lock", near = CELL_DOOR)
                standAt(HAM_LADDER_FOOT, teleport = true)
                locOp("osf_ham_ladder", "Climb-up", near = HAM_LADDER)
                locOp("dttd_zanik_dead_body", "Inspect", near = CORPSE, expectDialogue = true)
                expectCarrying("dttd_dead_zanik")
                // The test world only gets real map locs once the runner targets them, and Juna's quest run
                // scans the cave for its weeping walls ("The tears are not flowing right now.": CI
                // 48328389596). This locOp only primes the runner's map-loc loading (live has the whole
                // map; the runner has no zone-preload option). Collect-from outside a run does nothing.
                locOp("tog_weepingwall", "Collect-from", near = WEEPING_WALL, radius = 12, expectDialogue = false)
                standAt(JUNA_LEDGE, teleport = true)
                // "No." first: the body changes hands (6 -> 7) and the runner's state-change relog happens
                // outside the cave. Logging out mid-Tears ends the run (as in OSRS), so a relog inside
                // the timed run is a harness artifact (CI on 1505bd59f); "Yes." on the second talk
                // starts the run with no state change, so no relog fires there.
                locOp("tog_juna_1op", "Talk-to", near = JUNA, radius = 6, expectDialogue = true, options = listOf("No."))
                expectNotCarrying("dttd_dead_zanik")
                expectState(DeathToTheDorgeshuun.JUNA_TEARS)
                locOp("tog_juna_1op", "Talk-to", near = JUNA, radius = 6, expectDialogue = true, options = listOf("Yes."))

                // 7 -> 8: twenty tears (every stream blue: see the class doc).
                locOpFor(
                    "tog_weepingwall",
                    "Collect-from",
                    near = WEEPING_WALL,
                    radius = 12,
                    ticks = 120,
                    untilDesc = "Zanik revived (8)",
                    until = { it.questState(DTTD) >= DeathToTheDorgeshuun.ZANIK_STORY },
                )

                // 8 -> 9: Zanik in the cellar, off to the mill.
                standAt(CELLAR, teleport = true)
                talk("dttd_zanik_cellar", at = ZANIK, options = listOf("Let's go!"))
                expectState(DeathToTheDorgeshuun.MILL)
                standAt(KEEP_FLOOR, teleport = true)
                hop(KEEP_FLOOR, KEEP_DOOR)
                hop(KEEP_DOOR, MILL_CRATES)
                idle(2)

                // 9 -> 10: into a crate, down the trapdoor.
                locOp(
                    "dttd_machine_crate_open_with_lid",
                    "Search",
                    near = EMPTY_CRATE,
                    radius = 2,
                    expectDialogue = true,
                    options = listOf("I don't know, what are you thinking?", "Good idea."),
                )
                expectCarrying("dttd_zanik_crate")
                locOp("dttd_mill_trapdoor_open", "Go-down", near = MILL_TRAPDOOR, expectDialogue = true)
                expectState(DeathToTheDorgeshuun.SIGMUND)

                // 10 -> 11 -> 12 -> 13: Sigmund, the drill, the tunnel.
                killSpawned("dttd_sigmund_melee", near = SIGMUND)
                idle(3)
                expectState(DeathToTheDorgeshuun.SMASH)
                locOp("dttd_drilling_machine", "Smash", near = DRILL, expectDialogue = true)
                expectState(DeathToTheDorgeshuun.EXIT)
                // Rule 10: a baseline just before the reward (the storeroom can give Thieving xp), at 1x.
                var thievingBefore = 0
                var rangedBefore = 0
                var qpBefore = 0
                server("reward baseline at 1x") {
                    it.setSkillXpOverride(stats.thieving, 1.0)
                    it.setSkillXpOverride(stats.ranged, 1.0)
                    thievingBefore = it.statMap.getFineXP(stats.thieving)
                    rangedBefore = it.statMap.getFineXP(stats.ranged)
                    it.syncQuestPoints() // the setup's prereqs count too; completion recomputes
                    qpBefore = it.questPoints
                }
                locOp("dttd_cave_entrance_millside_blocked", "Unblock", near = TUNNEL, expectDialogue = true)
                expectComplete()
                // Wiki rewards: 1 Quest point, 2,000 Thieving and 2,000 Ranged xp.
                server("rewards: 1 QP, 2,000 Thieving, 2,000 Ranged") {
                    assertEquals(1, it.questPoints - qpBefore)
                    assertEquals(20_000, it.statMap.getFineXP(stats.thieving) - thievingBefore)
                    assertEquals(20_000, it.statMap.getFineXP(stats.ranged) - rangedBefore)
                }
                // Mistag's and Kazgar's Watermill op show from Lost Tribe's post-DttD stage.
                expectVarbit("lost_tribe_quest", 12)
                // Rewards: Dorgesh-Kaan's door in the mines now opens.
                locOp("cave_goblin_city_doorr", "Open", near = CITY_DOOR, radius = 2)
                expectNear(CITY_ENTRANCE, 1)
                server("test switches off") {
                    TearsMinigameTesting.allBlue = false
                    DttdTesting.patrolAway = false
                }
            }
        )

    /**
     * Wiki rewards gate: Dorgesh-Kaan's door and the water wheel tunnel (Mistag's Watermill) stay
     * shut until the quest is done, then open. Before, Mistag shows his 2-op form (no Watermill:
     * `lost_tribe_quest` 11); the quest's end moves Lost Tribe to 12 (the main playthrough checks that; set here).
     */
    @Test
    fun GameTestState.`dorgesh-kaan door and the water wheel tunnel open only with the quest`() =
        runPlaythrough(
            playthrough(DTTD, DeathToTheDorgeshuun::class, OsfWorld::class, TempSpawnsScript::class, FollowersScript::class) {
                completeOtherQuest(LOST_TRIBE)
                // Before: both refuse, and the player stays put.
                locOp("cave_goblin_city_doorr", "Open", near = CITY_DOOR, radius = 2, expectDialogue = false)
                expectMessage("The door is locked.")
                expectNear(CITY_DOOR, 3)
                expectVarbit("lost_tribe_quest", 11)
                // After: the door lets you into the city and Mistag shows the way to the tunnel.
                forceState(DeathToTheDorgeshuun.COMPLETE)
                setVarbit("lost_tribe_quest", 12)
                npcOp("lost_tribe_mistag", "Watermill", at = MISTAG, expectDialogue = false)
                expectNear(DeathToTheDorgeshuun.WATERMILL_TUNNEL, 2)
                standAt(CITY_DOOR.translate(0, 1), teleport = true)
                locOp("cave_goblin_city_doorr", "Open", near = CITY_DOOR, radius = 2, expectDialogue = false)
                expectNear(CITY_ENTRANCE, 1)
            }
        )

    private companion object {
        /** Steps of at most [HOP] tiles: under the quest's teleport check (12 a tick). */
        const val HOP = 8

        val HAM_SET = listOf("ham_shirt", "ham_robe", "ham_hood", "ham_cloak", "ham_badge", "ham_gloves", "ham_boots")

        val MISTAG = CoordGrid(3320, 9615, 0)
        val CELLAR = CoordGrid(3210, 9620, 0)
        val ZANIK = CoordGrid(3212, 9620, 0)
        val KEEP_FLOOR = CoordGrid(3210, 3220, 0)
        val DUKE_ROOM = CoordGrid(3210, 3221, 1)
        val DUKE = CoordGrid(3210, 3224, 1)
        val KEEP_DOOR = CoordGrid(3215, 3219, 0)
        val OUTSIDE = CoordGrid(3220, 3219, 0)
        val MAN_SPOT = CoordGrid(3233, 3219, 0)
        val MAN = CoordGrid(3235, 3219, 0)
        val CHURCH = CoordGrid(3242, 3208, 0)
        val AERECK = CoordGrid(3244, 3206, 0)
        /** 12 tiles (one walk-sized step) south of the goblin spawn: out of GOBLIN_RANGE even after it wanders. */
        /** West bank, 7 tiles from the staged goblin (out of the tour's 6-tile goblin range). */
        val GOBLIN_EDGE = CoordGrid(3233, 3226, 0)
        /** The goblin_unarmed_melee_1 spawn east of the River Lum (Lumbridge npcs.toml 0_50_50_41_44). */
        val GOBLINS = CoordGrid(3241, 3244, 0)
        /** Where the player meets it (2 tiles south; floor decor only in the cache map). */
        val GOBLIN_WATCH = CoordGrid(3241, 3242, 0)
        val SHOP_DOOR = CoordGrid(3213, 3246, 0)
        val ZANIK_TRAIL = CoordGrid(3236, 3230, 0)
        val SHOPKEEPER = CoordGrid(3209, 3247, 0)
        val HAM_TOP = CoordGrid(3166, 3251, 0)
        val HAM_TRAPDOOR = CoordGrid(3166, 3252, 0)
        val HAM_INSIDE = CoordGrid(3149, 9652, 0)
        val NEAR_JOHANHUS = CoordGrid(3170, 9620, 0)
        val JOHANHUS = CoordGrid(3172, 9620, 0)
        val BY_DEACON = CoordGrid(3166, 9626, 0)
        val BY_RUBBLE = CoordGrid(3166, 9624, 0)
        val HAM_STORE_TRAPDOOR = CoordGrid(3166, 9622, 0)
        val STOREROOM_LANDING = CoordGrid(2568, 5186, 0)
        val BEHIND_GUARD_1 = CoordGrid(2569, 5189, 0)
        val GUARD_1 = CoordGrid(2570, 5189, 0)
        val CRACK_SOUTH = CoordGrid(2569, 5190, 0)
        val CRACK_NORTH = CoordGrid(2569, 5194, 0)
        val BY_GUARD_2 = CoordGrid(2566, 5193, 0)
        val GUARD_2 = CoordGrid(2566, 5192, 0)
        val CORRIDOR_STOP = CoordGrid(2571, 5195, 0) // 7 from guard 4: just out of his sight
        val LURE_4_A = CoordGrid(2577, 5193, 0)
        val NE_SPOT = CoordGrid(2577, 5200, 0)
        val CORRIDOR_EAST = CoordGrid(2577, 5195, 0)
        val CORRIDOR_WEST = CoordGrid(2566, 5195, 0)
        val WEST_APPROACH = CoordGrid(2566, 5199, 0)
        val MEETING_DOOR = CoordGrid(2571, 5204, 0)
        val JIMMY = CoordGrid(3184, 9610, 0)
        val CELL_DOOR = CoordGrid(3183, 9611, 0)
        val HAM_LADDER_FOOT = CoordGrid(3150, 9652, 0)
        val HAM_LADDER = CoordGrid(3149, 9653, 0)
        val CORPSE = CoordGrid(3161, 3245, 0)
        val JUNA_LEDGE = CoordGrid(3248, 9516, 2)
        val JUNA = CoordGrid(3252, 9516, 2)
        val WEEPING_WALL = CoordGrid(3257, 9517, 2)
        val MILL_CRATES = CoordGrid(3228, 3281, 0)
        val EMPTY_CRATE = CoordGrid(3228, 3280, 0)
        val MILL_TRAPDOOR = CoordGrid(3230, 3286, 0)
        val SIGMUND = CoordGrid(2001, 5088, 0)
        val DRILL = CoordGrid(1997, 5087, 0)
        val TUNNEL = CoordGrid(3245, 9661, 0)
        val CITY_DOOR = CoordGrid(3317, 9601, 0)
        val CITY_ENTRANCE = CoordGrid(2747, 5374, 0)
    }
}

/** Short teleports from [from] to [to] (each under the quest's teleport check), ending on [to]. */
private fun PlaythroughBuilder.hop(from: CoordGrid, to: CoordGrid) {
    // Legs of 4 tiles, 2 ticks each: run speed (2 tiles a tick). The tour's teleport check samples on
    // a timer that a dialogue holds, and then allows only what a runner covers in the gap; 8-tile legs
    // outran that after the shop story (CI 48212371636 step 109: 46 tiles too fast, Zanik sent home).
    val steps = (maxOf(kotlin.math.abs(to.x - from.x), kotlin.math.abs(to.z - from.z)) + 3) / 4
    for (i in 1..steps) {
        val x = from.x + (to.x - from.x) * i / steps
        val z = from.z + (to.z - from.z) * i / steps
        standAt(CoordGrid(x, z, to.level), teleport = true)
        // A follower walks: give her a moment each leg so she keeps up (CI 48125243199: Zanik was
        // left behind at 3236,3231 and the next long jump sent her back to the cellar).
        idle(2)
    }
}
