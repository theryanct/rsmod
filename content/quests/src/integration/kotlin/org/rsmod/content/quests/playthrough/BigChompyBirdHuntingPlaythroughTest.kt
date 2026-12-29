package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.bigchompy.BigChompy
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.playthrough.RfdSkrachPlaythroughTest.Companion.MIN_HITS
import org.rsmod.content.quests.playthrough.RfdSkrachPlaythroughTest.Companion.windStrikes
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * Big Chompy Bird Hunting, one step per OSRS Wiki Quick guide step: Rantz's 'stabbers', the bellows
 * and a bloated toad, the bait, his ogre bow, a chompy and the seasoned roast. Rantz is spawned as
 * the world's `rantz` multinpc base (the quest binds its two children). Rantz's chest is unlocked
 * with the rock lift pinned to succeed.
 *
 * Not driven: fletching the ogre arrows (given, with Bugs' and Fycie's tools/feathers skipped);
 * the first bait's 1 in 4 failed lure (forced to "Rantz missed" if it failed); the ingredient picks (all six ingredients are carried, the spit takes the three the
 * player was assigned).
 *
 * Requirements: the quest code only gates the spit-roast on 30 Cooking (Fletching 5 and Ranged 30
 * are skilling/equip gates outside the quest), so that is the requirement test.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BigChompyBirdHuntingPlaythroughTest {
    @Test
    fun GameTestState.`big chompy bird hunting playthrough`() =
        runPlaythrough(
            playthrough(BIG_CHOMPY, BigChompy::class) {
                combat = true
                toCook(realLure = true)
                setLevel("cooking", 30)
                cookAndHandIn()
            }
        ) {
            // Every roll the test random hands out reads 1: the lure's 1-in-4 failure
            // (`random.of(0, 3) == 0`, BigChompy.placeBait) doesn't come up, so Rantz's miss
            // (state 40) is played, not forced.
            random.fill(1, SEEDED_ROLLS)
        }

    /**
     * Interruption: closing at "Rantz takes six ogre arrows off you." and talking again must end
     * with the arrows handed in exactly once (not lost, not kept with the stage advanced).
     */
    @Test
    fun GameTestState.`big chompy close at the arrow hand-in then talk again`() =
        runPlaythrough(
            playthrough(BIG_CHOMPY, BigChompy::class) {
                talk("rantz", at = RANTZ, options = listOf("Yes."))
                expectState(BigChompy.STARTED)
                give("ogre_arrow", 6)
                talk("rantz", closeAt = CloseAt.Box)
                talk("rantz", options = listOf("Ok, thanks."))
                expectState(BigChompy.ARROWS)
                expectNotCarrying("ogre_arrow")
            }
        )

    /**
     * Requirement: the spit-roast refuses at 29 Cooking and cooks the seasoned chompy at 30. This is
     * the test strict plays (the most steps), so it is seeded like the playthrough above: the real
     * lure and its fill / clearPins run in strict too (rsmod-backlog#1092).
     */
    @Test
    fun GameTestState.`big chompy spit roast needs cooking 30`() =
        runPlaythrough(
            playthrough(BIG_CHOMPY, BigChompy::class) {
                combat = true
                toCook(realLure = true)
                setLevel("cooking", 29)
                useOnLoc("raw_chompy", "chompybird_spitroast_empty", near = SPIT, radius = 4)
                expectCarrying("raw_chompy")
                expectNotCarrying("cooked_s_chompy")
                expectState(BigChompy.COOK)
                setLevel("cooking", 30)
                cookAndHandIn()
            }
        ) {
            // As the playthrough above: every roll reads 1, so the lure's 1-in-4 failure doesn't come up.
            random.fill(1, SEEDED_ROLLS)
        }

    /** Ogre arrows can "only be fired from ogre bows" (Wiki), and an ogre bow fires no ordinary arrow. */
    @Test
    fun GameTestState.`an ogre bow refuses iron arrows`() =
        runPlaythrough(
            playthrough(BIG_CHOMPY, BigChompy::class) {
                combat = true
                toBow()
                give("iron_arrow", 10)
                wear("iron_arrow")
                lureChompy()
                npcOp("chompybird", "Attack", at = CHOMPY, expectDialogue = false)
                expectMessage("You can't use that ammo with your bow.")
            }
        )

    /** Wiki: the comp ogre bow fires ogre arrows too; here it refuses an iron arrow and then kills the bird with ogre arrows. */
    @Test
    fun GameTestState.`a comp ogre bow refuses iron arrows and kills a chompy with ogre arrows`() =
        runPlaythrough(
            playthrough(BIG_CHOMPY, BigChompy::class) {
                combat = true
                toBow()
                give("zogre_bow")
                wear("zogre_bow")
                give("iron_arrow", 10)
                wear("iron_arrow")
                lureChompy()
                npcOp("chompybird", "Attack", at = CHOMPY, expectDialogue = false)
                expectMessage("You can't use that ammo with your bow.")
                give("ogre_arrow", 50)
                wear("ogre_arrow")
                fightToDeath("chompybird", CombatStats.LOW, at = CHOMPY, spawned = true)
                expectState(BigChompy.KILLED)
            }
        )

    /** Wiki: "They cannot be killed with melee or Magic." */
    @Test
    fun GameTestState.`a sword does not hurt a chompy`() =
        againstChompy(HitType.Melee) {
            toBow()
            putOn(CombatGear.LOW_MELEE)
            lureChompy()
            var ticks = 0
            fightUntil("chompybird", "$SWORD_TICKS ticks of the sword are over", CombatStats.LOW, at = CHOMPY, spawned = true) { _, _ ->
                ++ticks >= SWORD_TICKS
            }
        }

    @Test
    fun GameTestState.`a spell does not hurt a chompy, not even with the ogre bow in hand`() =
        againstChompy(HitType.Magic) {
            toBow(gear = CombatGear.LOW_MAGIC)
            lureChompy()
            windStrikes("chompybird")
        }

    /** The chompy is still whole after [attack], which sent it several hits of [type]. */
    private fun GameTestState.againstChompy(type: HitType, attack: PlaythroughBuilder.() -> Unit) =
        FinaleHits.recorded { hits ->
            runPlaythrough(
                playthrough(BIG_CHOMPY, BigChompy::class) {
                    combat = true
                    attack()
                    expectNpc("chompybird", near = CHOMPY)
                    server("no hit did damage") {
                        val sent = hits.atNpcs.filter { it.type == type }.map { it.damage }
                        assertTrue(sent.size >= MIN_HITS && sent.all { it == 0 }, "$type hits on the chompy: $sent")
                        assertTrue(type.name.lowercase() in hits.landedAtNpcs, "no $type attack landed, so none was cut to 0")
                        assertTrue(hits.all.isEmpty(), "the chompy fought back: ${hits.all}")
                    }
                }
            )
        }

    /** Another toad, put down in the clearing; the lure's 1 in 4 failure is pinned away. */
    private fun PlaythroughBuilder.lureChompy() {
        npcOp("toad", "Inflate", at = TOAD)
        expectCarrying("bloated_toad")
        standAt(BAIT_CENTRE)
        pinRandom(1)
        heldOp("bloated_toad", "Drop")
        idle(6)
        expectNpc("chompybird", near = CHOMPY)
    }

    /** Quick guide up to Rantz lending his ogre bow (state BOW), which is then worn. */
    private fun PlaythroughBuilder.toBow(realLure: Boolean = false, gear: CombatGear = CombatGear.LOW_RANGED) {
        // Quick guide 1: Rantz, south of Gu'Tanoth.
        talk("rantz", at = RANTZ, options = listOf("Yes."))
        expectState(BigChompy.STARTED)
        // Quick guide 2-3: six ogre arrows (fletched with Bugs' tools and Fycie's feathers).
        give("ogre_arrow", 6)
        talk("rantz", options = listOf("Ok, thanks."))
        expectState(BigChompy.ARROWS)
        expectNotCarrying("ogre_arrow")
        // Quick guide 4: the bellows from Rantz's chest (2638,9398). Lifting the rock off it fails on
        // random.of(0, 2) == 0: pinned to lift.
        pinRandom(1)
        locOp("chompybird_chest", "Unlock", near = RANTZ_CHEST, radius = 2)
        locOp("chompybird_chest_open", "Search", near = RANTZ_CHEST, radius = 2)
        expectCarrying("empty_ogre_bellows")
        // Quick guide 5: fill them at the swamp bubbles, then inflate a swamp toad.
        useOnLoc("empty_ogre_bellows", "swampbubbles", near = BUBBLES, radius = 12)
        expectCarrying("filled_ogre_bellow3")
        npcOp("toad", "Inflate", at = TOAD)
        expectCarrying("bloated_toad")
        expectCarrying("filled_ogre_bellow2")
        // Quick guide 6: show Rantz the toad; he points out the clearing.
        talk("rantz")
        expectState(BigChompy.SPOT)
        // Quick guide 7: drop the toad in the clearing; Rantz shoots and misses.
        standAt(BAIT_CENTRE)
        heldOp("bloated_toad", "Drop")
        expectNotCarrying("bloated_toad")
        if (realLure) {
            // Rantz shoots at the chompy the bait drew and misses.
            expectState(BigChompy.MISSED)
            expectJournal("After Rantz fires his bow, talk to him to receive an ogre bow.")
        } else {
            // The lure fails 1 time in 4 (BigChompy.placeBait; the other tests don't seed the
            // test random): past that roll.
            forceState(BigChompy.MISSED)
        }
        // The fill (every roll reads 1) was for the lure's roll only: the pluck's of(10, 25)
        // feathers is out of its range, and a fill that outlives its roll fails the strict check.
        clearPins()
        // Quick guide 8: offer to shoot; Rantz lends his ogre bow.
        talk(
            "rantz",
            options =
                listOf(
                    "Come on, let me have a go...",
                    "I'm actually quite strong... please let me try.",
                ),
        )
        expectState(BigChompy.BOW)
        expectCarrying("ogre_bow")
        putOn(gear, weapon = "ogre_bow")
    }

    /** Quick guide up to Rantz asking for the chompy cooked (state COOK, raw chompy carried). */
    private fun PlaythroughBuilder.toCook(realLure: Boolean = false) {
        toBow(realLure)
        // Quick guide 9: kill a chompy (ogre bow) and pluck it.
        give("ogre_arrow", 50)
        wear("ogre_arrow")
        lureChompy()
        fightToDeath("chompybird", CombatStats.LOW, at = CHOMPY, spawned = true)
        server("the chompy never fought back") { assertEquals(CombatStats.LOW.hitpoints, it.hitpoints) }
        expectState(BigChompy.KILLED)
        expectNpc("chompybird_dead", near = CHOMPY)
        npcOp("chompybird_dead", "Pluck", at = CHOMPY, expectDialogue = false)
        expectCarrying("raw_chompy")
        // Quick guide 10: Rantz wants it cooked with the family's ingredients.
        talk("rantz")
        expectState(BigChompy.COOK)
        for (ingredient in INGREDIENTS) give(ingredient)
    }

    /** Quick guide 11-12: the spit north of Rantz, then the seasoned chompy to Rantz. */
    private fun PlaythroughBuilder.cookAndHandIn() {
        useOnLoc("raw_chompy", "chompybird_spitroast_empty", near = SPIT, radius = 4)
        expectNotCarrying("raw_chompy")
        expectCarrying("cooked_s_chompy")
        talk("rantz")
        expectComplete()
        expectNotCarrying("cooked_s_chompy")
        // After the quest: Transcript:Rantz's hat talk (no kill count yet: "no new hats").
        talk("rantz", options = listOf("What are the hats like?", "How do I get a hat?", "Ok, thanks."))
    }

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, BIG_CHOMPY.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private companion object {
        /** The test random's sequence capacity (GameTestScope.VariableGameRandom). */
        const val SEEDED_ROLLS = 128
        const val SWORD_TICKS = 60

        /** npcs_members_infobox.toml (Wiki 2630,2981). */
        val RANTZ = coords("0_41_46_6_37")
        /** The swamp toad spawn nearest the bubbles (quests npcs.toml: 2593,2962). */
        val TOAD = coords("0_40_46_33_18")
        /**
         * The southern end of the swamp pond south-west of Rantz (Wiki; toads 2594-2604,2962-2971):
         * the shore tile south of the bubbles at 2598,2963. The old 2598,2964 picked 2598,2965, out
         * in the pond with water on every side ("not reachable by the player", Wiki Swamp bubbles).
         */
        val BUBBLES = CoordGrid(2598, 2962, 0)
        /** Quest Helper's chest step (tools/quest-check/qh_steps.tsv, bigchompybirdhunting). */
        val RANTZ_CHEST = CoordGrid(2638, 9398, 0)
        /** BigChompy.BAIT_CENTRE: the clearing south of Rantz. */
        val BAIT_CENTRE = CoordGrid(2632, 2968, 0)
        val CHOMPY = CoordGrid(2633, 2968, 0)
        /** The ogre spit-roast north of Rantz (Wiki ObjectLocLine 2630,2990). */
        val SPIT = CoordGrid(2630, 2990, 0)
        val INGREDIENTS =
            listOf("potato", "onion", "tomato", "doogleleaves", "equa_leaves", "cabbage")
    }
}
