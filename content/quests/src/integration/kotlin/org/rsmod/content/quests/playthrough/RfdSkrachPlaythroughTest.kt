package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.stat.firemakingLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.playthrough.RfdPrerequisites.rfdPrerequisites
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre.Companion.RFD_OGRE
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * Recipe for Disaster: Freeing Skrach Uglogwee, per the OSRS Wiki walkthrough: Inspect Skrach,
 * Rantz at his cave, the tree he kicks over (axe twice into a boat), his arrow on Karamja, a
 * skewered chompy cooked on a fire by it (Cooking), Fycie and Bugs's boat back, the balloon toad,
 * a Jubbly bird (shot with the ogre bow), plucked, cooked on Rantz's spit and used on Skrach.
 *
 * Not driven: making the fire (placed), smithing the spit and hunting the chompy (given), the swamp gas
 * and bloated toad (Big Chompy's, given).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdSkrachPlaythroughTest {
    @Test
    fun GameTestState.`freeing skrach uglogwee playthrough`() =
        runPlaythrough(
            playthrough(RFD_OGRE, RfdOgre::class, RecipeForDisaster::class, Cooking::class) {
                combat = true
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                rfdPrerequisites()
                skrachSteps()
            }
        )

    @Test
    fun GameTestState.`a jubbly the player did not pluck cooks but does not count`() =
        runPlaythrough(
            playthrough(RFD_OGRE, RfdOgre::class, RecipeForDisaster::class, Cooking::class) {
                combat = true
                setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                setLevel("cooking", 99)
                forceState(RfdOgre.TOLD_JUBBLY)
                huntJubbly()
                // As if this one was bought: the quest never saw it plucked.
                forceState(RfdOgre.TOLD_JUBBLY)
                pinRandom(99) // the burn roll: none at 99 Cooking anyway
                useOnLoc("100_jubbly_meat_raw", "chompybird_spitroast_empty", near = SPIT, radius = 4, expectDialogue = true)
                expectCarrying("100_jubbly_meat_cooked")
                expectState(RfdOgre.TOLD_JUBBLY)

                standAt(DINING, teleport = true)
                useOnLoc("100_jubbly_meat_cooked", "hundred_ogre_base", near = STATUE, radius = 1)
                expectMessage("You need to cook your own jubbly meat to set Skrach free.")
                expectCarrying("100_jubbly_meat_cooked")
            }
        )

    /** Wiki: "Jubblies have to be killed with a Ogre Bow or Comp Ogre Bow". */
    @Test
    fun GameTestState.`a sword does not hurt a jubbly`() =
        againstJubbly(HitType.Melee, gearUp = { putOn(CombatGear.LOW_MELEE) }) {
            var ticks = 0
            fightUntil("100_jubbly_bird", "$SWORD_TICKS ticks of the sword are over", CombatStats.LOW, at = HUNT.translate(1, 0), spawned = true) { _, _ ->
                ++ticks >= SWORD_TICKS
            }
        }

    @Test
    fun GameTestState.`a spell does not hurt a jubbly, not even with the ogre bow in hand`() =
        againstJubbly(
            HitType.Magic,
            gearUp = {
                give("ogre_bow")
                putOn(CombatGear.LOW_MAGIC, weapon = "ogre_bow")
            },
        ) {
            windStrikes("100_jubbly_bird")
        }

    /** A lured Jubbly is still whole after [attack], which sent it several hits of [type]. */
    private fun GameTestState.againstJubbly(
        type: HitType,
        gearUp: PlaythroughBuilder.() -> Unit,
        attack: PlaythroughBuilder.() -> Unit,
    ) =
        FinaleHits.recorded { hits ->
            runPlaythrough(
                playthrough(RFD_OGRE, RfdOgre::class, RecipeForDisaster::class, Cooking::class) {
                    combat = true
                    setVarbit("hundred_main_quest_var", RecipeForDisaster.FROZEN)
                    forceState(RfdOgre.TOLD_JUBBLY)
                    gearUp()
                    give("100_jubbly_balloon_toad_brown")
                    standAt(HUNT, teleport = true)
                    heldOp("100_jubbly_balloon_toad_brown", "Drop")
                    idle(12)
                    attack()
                    expectNpc("100_jubbly_bird", near = HUNT.translate(1, 0))
                    server("no hit did damage") {
                        val sent = hits.atNpcs.filter { it.type == type }.map { it.damage }
                        assertTrue(sent.size >= MIN_HITS && sent.all { it == 0 }, "$type hits on the Jubbly: $sent")
                        assertTrue(type.name.lowercase() in hits.landedAtNpcs, "no $type attack landed, so none was cut to 0")
                        assertTrue(hits.all.isEmpty(), "the Jubbly fought back: ${hits.all}")
                    }
                }
            )
        }

    internal companion object {
        private const val SWORD_TICKS = 60
        const val MIN_HITS = 5
        private const val CASTS = 9 // More outlast the chompy's 100 ticks.

        /** Casts Wind Strike at [npc] [CASTS] times. */
        fun PlaythroughBuilder.windStrikes(npc: String) {
            give("airrune", CASTS)
            give("mindrune", CASTS)
            repeat(CASTS) {
                castOnNpcFrom("magic_spellbook:wind_strike", npc, dx = -3, dz = 0)
                idle(5)
            }
        }

        /** The whole part, with its prerequisites done; also played by RfdFullPlaythroughTest. */
        fun PlaythroughBuilder.skrachSteps() {
            standAt(DINING, teleport = true)
            // Wiki: the levels aren't needed to start, only for the two cooks below. Set here, after
            // the strict run's first logins.
            setLevel("cooking", 40)
            setLevel("firemaking", 19)
            locOp(
                "hundred_ogre_base",
                "Inspect",
                near = STATUE,
                radius = 1,
                options = listOf("Yes, I'm sure I can get some Jubbly Chompy.", "Oh Ok then, I guess I'll talk to Rantz."),
                expectDialogue = true,
            )
            expectState(RfdOgre.SKRACH_INSPECTED)

            talk("rantz", at = RANTZ, options = listOf("I'm trying to free Skrach, can you help?", "Ok, I'll do it."))
            expectState(RfdOgre.AGREED)

            talk("100_rantz_multi_npc", at = TREE_RANTZ, options = listOf("Ok, here I am...I guess this is the watery place? What now?"))
            expectState(RfdOgre.TREE_DOWN)
            give("bronze_axe")
            useOnLoc("bronze_axe", "100_jubbly_multi_push_tree", near = TREE, radius = 3, expectDialogue = true)
            expectState(RfdOgre.TRIMMED)
            useOnLoc("bronze_axe", "100_jubbly_multi_push_tree", near = TREE, radius = 3, expectDialogue = true)
            expectState(RfdOgre.HOLLOWED)
            talk("100_rantz_multi_npc", at = TREE_RANTZ, options = listOf("Ok, the boat's ready, now tell me how to get a Jubbly?"))
            expectState(RfdOgre.ARROW_SHOT)

            // Karamja: a fire by Rantz's arrow, the skewered chompy on it (0: the cook succeeds).
            standAt(BEACH, teleport = true)
            placeLoc("fire", at = FIRE)
            give("spit_iron")
            give("raw_chompy")
            useOnHeld("spit_iron", "raw_chompy")
            idle(3)
            expectCarrying("spit_skewered_chompy")
            server("still 19 Firemaking") { assertEquals(19, it.firemakingLvl) }
            useOnLoc("spit_skewered_chompy", "fire", near = FIRE, radius = 1)
            expectMessage("You need a Firemaking level of 20 to cook on an iron spit.")
            expectState(RfdOgre.ARROW_SHOT)
            setLevel("firemaking", 20)
            setLevel("cooking", 99)
            pinRandom(0)
            useOnLoc("spit_skewered_chompy", "fire", near = FIRE, radius = 1)
            idle(6) // one item cooks in 4 ticks
            expectState(RfdOgre.CHOMPY_COOKED)
            npcOp("100_jubbly_multi_boat_karamja", "Board", at = BOAT, options = listOf("Yes please, I'll get a lift back with you."))
            expectState(RfdOgre.RETURNED)

            talk("100_rantz_multi_npc", at = TREE_RANTZ, options = listOf("Ok, now tell me how to get Jubbly!"))
            expectState(RfdOgre.TOLD_JUBBLY)

            huntJubbly()
            setLevel("cooking", 40)
            useOnLoc("100_jubbly_meat_raw", "chompybird_spitroast_empty", near = SPIT, radius = 4)
            expectMessage("You need a Cooking level of 41 to cook Jubbly.")
            expectState(RfdOgre.JUBBLY_PLUCKED)
            setLevel("cooking", 99)
            pinRandom(99) // the burn roll: none at 99 Cooking anyway
            useOnLoc("100_jubbly_meat_raw", "chompybird_spitroast_empty", near = SPIT, radius = 4, expectDialogue = true)
            expectState(RfdOgre.JUBBLY_COOKED)

            standAt(DINING, teleport = true)
            useOnLoc("100_jubbly_meat_cooked", "hundred_ogre_base", near = STATUE, radius = 1, expectDialogue = true)
            expectComplete()
        }

        /** Mines the rock, makes the balloon toad, kills the Jubbly bird it lures and plucks it. */
        private fun PlaythroughBuilder.huntJubbly() {
            locOp("swamp_rock1", "Mine", near = ROCK, radius = 1)
            expectMessage("You need a pickaxe to mine this rock.")
            give("bronze_pickaxe")
            locOp("swamp_rock1", "Mine", near = ROCK, radius = 1)
            idle(5)
            expectCarrying("swamprocks1")
            give("filled_ogre_bellow3")
            give("bloated_toad")
            give("ball_of_wool")
            pinRandom(0) // the brown balloon toad
            useOnHeld("filled_ogre_bellow3", "bloated_toad")
            expectCarrying("100_jubbly_balloon_toad_brown")
            expectNotCarrying("swamprocks1")
            give("ogre_bow")
            give("ogre_arrow", 50)
            putOn(CombatGear.LOW_RANGED, weapon = "ogre_bow", ammo = "ogre_arrow")
            standAt(HUNT, teleport = true)
            heldOp("100_jubbly_balloon_toad_brown", "Drop")
            idle(12)
            fightToDeath("100_jubbly_bird", CombatStats.LOW, at = HUNT.translate(1, 0), spawned = true)
            server("the Jubbly never fought back") { assertEquals(CombatStats.LOW.hitpoints, it.hitpoints) }
            expectNpc("100_jubbly_bird_dead", near = HUNT.translate(1, 0))
            npcOp("100_jubbly_bird_dead", "Pluck", at = HUNT.translate(1, 0), expectDialogue = false)
            expectCarrying("100_jubbly_meat_raw")
            expectState(RfdOgre.JUBBLY_PLUCKED)
        }

        val STATUE = CoordGrid(1864, 5329, 0)
        val DINING = CoordGrid(1863, 5327, 0)
        val RANTZ = coords("0_41_46_6_37")
        val TREE_RANTZ = coords("0_41_46_25_20")
        val TREE = CoordGrid(2653, 2963, 0)
        val BEACH = CoordGrid(2760, 3084, 0)
        val FIRE = CoordGrid(2761, 3084, 0)
        val BOAT = coords("0_43_48_6_13")
        val HUNT = CoordGrid(2648, 2968, 0)
        val SPIT = CoordGrid(2630, 2990, 0)
        /** Quest Helper's getRock. */
        val ROCK = CoordGrid(2567, 2960, 0)
    }
}
