package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.map.CoordGrid

/**
 * The Grand Tree, one step per OSRS Wiki Quick guide step: King Narnode's bark sample, Hazelmere's
 * scroll and its translation, Glough, Charlie, Glough's journal and the arrest, Errdo's glider to
 * Karamja, the shipyard password and the Foreman's lumber order, Anita's key and the invasion
 * plans, the TUZO twigs in the watchtower, the black demon and the last Daconia rock. Npcs stand
 * at their world spawns (multinpc bases); loc coords are the Wiki map's (Glough's cupboard at
 * 2476,3465 L1) or the quest's own anchors (watchtower top 2486,3464 L2, tunnel 2491,9864).
 *
 * Not driven: the black demon fight (its kill event is published). The Daconia root, which the
 * King picks at random from 12, is pinned to the largeroot_gnome at 2443,9878 and searched.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GrandTreePlaythroughTest {
    @Test
    fun GameTestState.`grand tree playthrough`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class, TempSpawnsScript::class) {
                toRock()
                // Saving the Tree: the rock back to the King.
                talk(KING_TUNNEL_NPC, at = TUNNEL_KING)
                expectComplete()
                expectNotCarrying("grandtree_daconiarock")
            }
        )

    /**
     * Interruption: closing at the Daconia hand-in box still completes the quest (the rock and
     * the reward go together; the tunnel King is then gone).
     */
    @Test
    fun GameTestState.`grand tree close at the daconia hand-in`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class, TempSpawnsScript::class) {
                toRock()
                talk(KING_TUNNEL_NPC, at = TUNNEL_KING, closeAt = CloseAt.Box)
                expectComplete()
                expectNotCarrying("grandtree_daconiarock")
            }
        )

    /**
     * Before the quest no quest wants Errdo or Anita: Errdo refuses humans, Anita "is busy
     * cleaning" (Wiki). Each is followed by the real way back down: the Grand Tree's ladders
     * (2466,3495, planes 3 to 0) from Errdo's platform, the spiral stairs (2389,3513) out of
     * Anita's upstairs; each climb's plane change is checked before the next step moves on.
     * Their own test: the strict runner finds no route down from either spot, so in the main
     * playthrough they would block every step after.
     */
    @Test
    fun GameTestState.`grand tree errdo and anita before the quest`() =
        runPlaythrough(
            // The ladders and stairs are the generic loc scripts', the set strict runs.
            playthrough(GRAND_TREE, GrandTree::class, TempSpawnsScript::class, *STRICT_LOC_SCRIPTS.toTypedArray()) {
                talk("pilot_grand_tree", at = ERRDO, options = listOf("I'll leave you to it."))
                expectState(0)
                locOp("grandtree_laddertop", "Climb-down", near = LADDER_3, radius = 0)
                expectLevel(2)
                locOp("grandtree_laddermiddle_top", "Climb-down", near = LADDER_2, radius = 0)
                expectLevel(1)
                locOp("grandtree_laddermiddle_bottom", "Climb-down", near = LADDER_1, radius = 0)
                expectLevel(0)
                talk("grandtree_anita", at = ANITA)
                expectState(0)
                locOp("spiralstairstop_wooden", "Climb-down", near = ANITA_STAIRS, radius = 0)
                expectLevel(0)
            }
        )

    /** Requirement: below 25 Agility the watchtower tree in Glough's house refuses the climb. */
    @Test
    fun GameTestState.`grand tree watchtower blocked at 24 agility`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class, TempSpawnsScript::class) {
                setLevel("agility", 24)
                locOp("grandtree_climbtree", "Climb-up", near = GLOUGH_HOUSE, radius = 10)
                expectLevel(1)
            }
        )

    /** Requirement: at 25 Agility the watchtower tree climbs up to the pillars. */
    @Test
    fun GameTestState.`grand tree watchtower allowed at 25 agility`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class, TempSpawnsScript::class) {
                setLevel("agility", 25)
                locOp("grandtree_climbtree", "Climb-up", near = GLOUGH_HOUSE, radius = 10)
                expectLevel(2)
            }
        )

    /** Quick guide up to holding the last Daconia rock (state 150). */
    private fun PlaythroughBuilder.toRock() {
        setLevel("agility", 25)
        // Errdo's and Anita's talks before the quest: their own test, above.
        // Getting started: the King (bark sample + translation book), then Hazelmere.
        talk(KING, at = KING_SPAWN, options = listOf("You seem worried, what's up?", "Yes."))
        expectState(GrandTree.STARTED)
        expectCarrying("grandtree_barksample")
        expectCarrying("grandtree_translationbook")
        talk("grandtree_hazelmere_multi", at = HAZELMERE)
        expectState(GrandTree.HAZELMERE)
        expectNotCarrying("grandtree_barksample")
        expectCarrying("grandtree_scroll")
        // Glough: the translation to the King, then Glough in his house.
        talk(KING, options = TRANSLATION)
        expectState(GrandTree.TRANSLATED)
        talk("grandtree_glough", at = GLOUGH)
        expectState(GrandTree.GLOUGH)
        // Investigation: the King sends you to Charlie in the top-floor cell; the King again is optional.
        talk(KING)
        expectState(GrandTree.CHARLIE)
        talk("grandtree_charlie_multi", at = CHARLIE)
        expectState(GrandTree.INTERROGATED)
        talk(KING)
        expectState(GrandTree.INTERROGATED)
        locOp("grandtree_cupboardclosed", "Open", near = CUPBOARD, radius = 4)
        expectCarrying("grandtree_journal")
        expectState(GrandTree.JOURNAL)
        // Glough has you arrested; Charlie gives the password, the King lets you out (70 -> 80).
        talk("grandtree_glough")
        expectState(GrandTree.FREED)
        // Errdo's glider on top of the Grand Tree crashes in Karamja (no state: OSRS stays at 80).
        talk("pilot_grand_tree", at = ERRDO, options = listOf("Take me to Karamja please!"))
        expectState(GrandTree.FREED)
        expectNear(CRASH_SITE, 3)
        // Karamja: the shipyard gate (from the west, outside), then the Foreman.
        standAt(OUTSIDE_GATE)
        locOp(
            "grandtree_fencegate_l",
            "Open",
            near = SHIPYARD_GATE,
            radius = 4,
            options = listOf("Glough sent me.", "Ka.", "Lu.", "Min."),
            expectDialogue = true,
        )
        talk(
            "grandtree_foreman",
            at = FOREMAN,
            options =
                listOf("Sadly his wife is no longer with us!", "He loves worm holes.", "Anita."),
        )
        expectState(GrandTree.ORDER)
        expectCarrying("grandtree_order")
        // The King doubts the order (no state); Charlie points to Anita (QH 90 -> 100).
        talk(KING)
        expectState(GrandTree.ORDER)
        talk("grandtree_charlie_multi")
        expectState(GrandTree.CHEST)
        // Tuzo: Anita's key, Glough's chest (100 -> 110), the plans to the King (110 -> 120).
        talk("grandtree_anita", at = ANITA, options = listOf("I suppose so."))
        expectCarrying("grandtree_gloughskey")
        expectState(GrandTree.CHEST)
        locOp("grandtree_chestclosed", "Open", near = CUPBOARD, radius = 8, expectDialogue = true)
        expectCarrying("grandtree_invasionplans")
        expectNotCarrying("grandtree_gloughskey")
        expectState(GrandTree.PLANS)
        talk(KING)
        expectNotCarrying("grandtree_invasionplans")
        for (twig in TWIGS) expectCarrying("grandtree_twig$twig")
        expectState(GrandTree.TWIGS)
        // The Foreman, long after the order: "too busy to talk" (Wiki), no silent Talk-to, no state change.
        talk("grandtree_foreman", at = FOREMAN)
        expectState(GrandTree.TWIGS)
        // The watchtower: T, U, Z, O on the four pillars opens the trapdoor.
        locOp("grandtree_climbtree", "Climb-up", near = GLOUGH_HOUSE, radius = 10)
        expectLevel(2)
        for (twig in TWIGS) {
            useOnLoc("grandtree_twig$twig", "grandtree_pillar$twig", near = TOWER_TOP, radius = 8)
            expectNotCarrying("grandtree_twig$twig")
        }
        expectState(GrandTree.TRAPDOOR)
        // The black demon: Glough's speech, then the fight (kill event only).
        locOp(
            "grandtree_trapdoortoweropen",
            "Climb-down",
            near = TOWER_TOP,
            radius = 8,
            expectDialogue = true,
        )
        expectNear(TUNNEL_ARRIVAL, 3)
        npcKilled("grandtree_blackdemon", at = DEMON_SPOT, scripted = true)
        expectState(GrandTree.DEMON)
        // The King by the tunnel ladder sends you after the last rock. The root holding it is
        // random.of(0, 11) into GrandTree.ROOTS: pinned to 6, the largeroot_gnome at (2443,9878).
        pinRandom(6)
        talk(KING_TUNNEL_NPC, at = TUNNEL_KING)
        expectState(GrandTree.ROCK)
        locOp("largeroot_gnome", "Search", near = DACONIA_ROOT, radius = 1, expectDialogue = true)
        expectCarrying("grandtree_daconiarock")
    }

    /** Glough's speech cut off by a logout brings no demon; closed by the player it brings one, and only one. */
    @Test
    fun GameTestState.`grand tree the demon comes when his speech is closed`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class, TempSpawnsScript::class) {
                val demon = "grandtree_blackdemon"
                forceState(GrandTree.TRAPDOOR)
                timedRun("the test logs out itself, in mid-speech") {
                    locOp("grandtree_trapdoortoweropen", "Climb-down", near = TOWER_TOP, radius = 8, settle = false)
                    idle(4)
                    relogHere(restart = false)
                    expectNpc(demon, near = DEMON_SPOT, radius = 16, present = false)
                    locOp(
                        "grandtree_trapdoortoweropen",
                        "Climb-down",
                        near = TOWER_TOP,
                        radius = 8,
                        expectDialogue = true,
                        closeAt = CloseAt.AfterPages(0),
                    )
                    expectNpc(demon, near = DEMON_SPOT, radius = 16)
                    // Down once more while he is there: no second one.
                    locOp("grandtree_trapdoortoweropen", "Climb-down", near = TOWER_TOP, radius = 8)
                    killSpawned(demon, near = DEMON_SPOT, radius = 16)
                    expectState(GrandTree.DEMON)
                    expectNpc(demon, near = DEMON_SPOT, radius = 16, present = false)
                }
            }
        )

    private companion object {
        val DACONIA_ROOT = CoordGrid(2443, 9878, 0)
        /** The world spawn (multinpc base) in the Grand Tree. */
        const val KING = "grandtree_narnode_2ops"
        /** The King the quest spawns in the tunnel. */
        const val KING_TUNNEL_NPC = "grandtree_narnode_1op"

        val KING_SPAWN = coords("0_38_54_34_40")
        val HAZELMERE = coords("1_41_48_54_14")
        val GLOUGH = coords("1_38_54_46_7")
        val CHARLIE = coords("3_38_54_32_39")
        val ERRDO = coords("3_38_54_33_45")
        val FOREMAN = coords("0_46_47_55_35")
        val ANITA = coords("1_37_54_22_58")
        /** The Grand Tree's ladders down, one per plane on 2466,3495 (real map locs). */
        val LADDER_3 = CoordGrid(2466, 3495, 3)
        val LADDER_2 = CoordGrid(2466, 3495, 2)
        val LADDER_1 = CoordGrid(2466, 3495, 1)
        /** The spiral stairs down from Anita's upstairs (real map `spiralstairstop_wooden`). */
        val ANITA_STAIRS = CoordGrid(2389, 3513, 1)

        /** Glough's cupboard (Wiki map, plane 1); his chest is in the same room. */
        val CUPBOARD = CoordGrid(2476, 3465, 1)
        /** Glough's house (Wiki map 2477,3463 L1): the watchtower tree is on its east side. */
        val GLOUGH_HOUSE = CoordGrid(2480, 3463, 1)
        /** The watchtower top (where the tunnel ladder leads up, GrandTree.TOWER_TOP). */
        val TOWER_TOP = CoordGrid(2486, 3464, 2)
        val TUNNEL_ARRIVAL = CoordGrid(2491, 9864, 0)
        val DEMON_SPOT = CoordGrid(2482, 9864, 0)
        val TUNNEL_KING = CoordGrid(2464, 9897, 0)
        /** Errdo's crash site west of the Karamja shipyard (GrandTree.CRASH_SITE). */
        val CRASH_SITE = CoordGrid(2917, 3053, 0)
        /** The shipyard gate on Karamja (west fence, by the gate worker's spawn 2944,3040). */
        val SHIPYARD_GATE = CoordGrid(2945, 3040, 0)
        val OUTSIDE_GATE = CoordGrid(2941, 3040, 0)

        val TWIGS = listOf("t", "u", "z", "o")

        /** Quick guide: I think so, None, None, King's seal, Daconia rocks, kill the tree. */
        val TRANSLATION =
            listOf(
                "I think so!",
                "None of the above.",
                "None of the above.",
                "A man came to me with the King's seal.",
                "I gave the man Daconia rocks.",
                "And Daconia rocks will kill the tree!",
            )
    }
}
