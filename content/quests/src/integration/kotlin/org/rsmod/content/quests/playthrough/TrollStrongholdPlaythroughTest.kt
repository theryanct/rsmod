package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.trollstronghold.TrollStronghold
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.map.CoordGrid

/**
 * Troll Stronghold, one step per OSRS Wiki Quick guide step: Denulth, Dad in the arena, the north
 * gate, the troll pass, the stronghold's cave door, a general's prison key, the stairs down to the
 * prison door, Twig and Berry's cell keys, both cells, the secret exit and Dunstan. Loc coords are
 * the real map's (the runner takes the closest loc of that name).
 *
 * Dad is fought for real with the low melee set, until he gives up and the player leaves him (his fight in all
 * its parts: DadFightTest). The other fights aren't simulated (`npcKilled`); the Wiki allows killing Twig and Berry instead of a
 * pickpocket (the pickpocket rolls up to 95%, and a failure wakes the guard). The climbing boots are bought first, as
 * Quest Helper does, because the walk to the arena climbs the rocks (rsmod-backlog#1395).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TrollStrongholdPlaythroughTest {
    @Test
    fun GameTestState.`troll stronghold playthrough`() =
        runPlaythrough(
            playthrough(TROLL_STRONGHOLD, TrollStronghold::class) {
                combat = true
                prerequisites()
                toFreed()
                // Quick guide: out through the secret exit, then Dunstan in Burthorpe.
                locOp("troll_stronghold_exit", "Open", near = BACK_EXIT, radius = 2)
                expectVarbit("troll_opened_back_exit", 1)
                expectNear(CoordGrid(2827, 3646, 0), radius = 0)
                talk("death_smithy", at = DUNSTAN)
                expectComplete()
                expectCarrying("law_talisman")
            }
        )

    /** Interruption: walking off from Dunstan's reward keeps the quest open; talking again ends it. */
    @Test
    fun GameTestState.`troll stronghold close at dunstan then talk again`() =
        runPlaythrough(
            playthrough(TROLL_STRONGHOLD, TrollStronghold::class) {
                combat = true
                prerequisites()
                toFreed()
                talkAndClose("death_smithy", closeAfter = 1, at = DUNSTAN)
                expectState(TrollStronghold.FREED)
                expectNotCarrying("law_talisman")
                talk("death_smithy")
                expectComplete()
                expectCarrying("law_talisman")
            }
        )

    /**
     * Requirements: Denulth has nothing to say about Godric before Death Plateau, and the climbing
     * rocks turn you back below 15 Agility (boots bought from Tenzing and worn).
     *
     * TODO: the allowed side of the rocks (15 Agility) rolls a 1 in 10 slip the runner can't
     * drive, and Twig's pickpocket at 30 Thieving rolls 60%; only the blocked sides are asserted.
     */
    @Test
    fun GameTestState.`troll stronghold requirements`() =
        runPlaythrough(
            playthrough(TROLL_STRONGHOLD, TrollStronghold::class) {
                npcOp("death_ig_commander", "Talk-to", at = DENULTH, expectDialogue = false)
                expectState(0)
                completeOtherQuest(DEATH_PLATEAU)
                start()
                // Tenzing sells the climbing boots for 12 coins (TrollStronghold.BOOTS_PRICE). His
                // menu loops ("Was there anything else?"), so the chat is closed two pages after
                // the purchase.
                give("coins", 12)
                talk(
                    "death_sherpa",
                    at = TENZING,
                    options = listOf("Can I buy some Climbing boots?", "OK, sounds good."),
                    closeAt = CloseAt.AfterPages(2),
                )
                expectCarrying("death_climbingboots")
                expectNotCarrying("coins")
                wear("death_climbingboots")
                setLevel("agility", 14)
                locOp(ROCKS, "Climb", near = ROCK, radius = 1, from = ROCK_WEST)
                expectNear(ROCK_WEST, radius = 0)
                setLevel("thieving", 29)
                npcOp("troll_prison_guard1", "Pickpocket", at = TWIG, expectDialogue = false)
                expectNotCarrying("troll_key_godric")
            }
        )

    /** The quest's requirements (Wiki): Death Plateau, and 15 Agility for the climbing rocks on the way to the arena. */
    private fun PlaythroughBuilder.prerequisites() {
        completeOtherQuest(DEATH_PLATEAU)
        setLevel("agility", AGILITY)
    }

    /**
     * Quest Helper's first steps (getCoinsOrBoots, buyClimbingBoots): climbing boots from Tenzing for 12 coins
     * (TrollStronghold.BOOTS_PRICE), worn. Every climbing rock on the way to the arena needs them (rsmod-backlog#1395).
     * His menu loops ("Was there anything else?"), so the chat is closed two pages after the purchase.
     */
    private fun PlaythroughBuilder.buyBoots() {
        give("coins", 12)
        talk(
            "death_sherpa",
            at = TENZING,
            options = listOf("Can I buy some Climbing boots?", "OK, sounds good."),
            closeAt = CloseAt.AfterPages(2),
        )
        expectCarrying("death_climbingboots")
        wear("death_climbingboots")
    }

    /** Quick guide 1: Denulth, south of the Burthorpe teleport. */
    private fun PlaythroughBuilder.start() {
        talk(
            "death_ig_commander",
            at = DENULTH,
            options = listOf("How goes your fight with the trolls?", "Yes."),
        )
        expectState(TrollStronghold.STARTED)
    }

    /** Quick guide 1-10: from Denulth to both prisoners freed. */
    private fun PlaythroughBuilder.toFreed() {
        start()
        // Quick guide 2: the climbing boots, then the stile and the climbing rocks on the way to the arena (the
        // walker takes them: rsmod-backlog#1395).
        buyBoots()
        // Quick guide 3-4: Dad, the arena's champion, then the north gate.
        // Wiki: "Fight Dad until he gives up"; then he begs, and leaving him is enough.
        putOn(CombatGear.LOW_MELEE)
        give(CombatGear.LOW_MELEE.food, DAD_FOOD)
        fightUntil("troll_champion", "Dad gives up", CombatStats.LOW, at = DAD, maxTicks = DAD_TICKS, food = CombatGear.LOW_MELEE.food,
            then = listOf("I'll be going now.")) { player, _ ->
            player.questState(TROLL_STRONGHOLD) >= TrollStronghold.DAD
        }
        expectState(TrollStronghold.DAD)
        locOp("troll_stronghold_arena_exit_left", "Open", near = ARENA_GATE, radius = 1, side = Side.South)
        // Quick guide 5: through the troll pass.
        locOp("troll_pass_entrance", "Enter", near = PASS_SOUTH, radius = 1)
        expectNear(CoordGrid(2907, 10019, 0), radius = 0)
        locOp("troll_pass_exit", "Exit", near = PASS_NORTH_EXIT, radius = 1)
        expectNear(CoordGrid(2908, 3653, 0), radius = 0)
        // Quick guide 6: into the stronghold.
        locOp("troll_stronghold_door", "Enter", near = STRONGHOLD_DOOR, radius = 1)
        expectVarbit("troll_entered_stronghold", 1)
        expectNear(CoordGrid(2837, 10090, 2), radius = 0)
        // Quick guide 7: a troll general drops the prison key.
        npcKilled("troll_general", at = GENERAL)
        pickUp("troll_key_prison", near = GENERAL, radius = 2)
        expectCarrying("troll_key_prison")
        // Quick guide 8: down to the kitchen floor, the prison door, and down to the jail.
        locOp("troll_stronghold_stairstop", "Climb-down", near = TOP_STAIRS, radius = 1)
        expectNear(CoordGrid(2843, 10106, 1), radius = 0)
        locOp("troll_stronghold_prison_door_closed", "Unlock", near = PRISON_DOOR, radius = 1, side = Side.West)
        expectState(TrollStronghold.PRISON)
        locOp("troll_stronghold_stairstop", "Climb-down", near = JAIL_STAIRS, radius = 1)
        expectNear(CoordGrid(2851, 10107, 0), radius = 0)
        // Quick guide 9: Twig and Berry's cell keys, then both cells.
        npcKilled("troll_prison_guard1", at = TWIG)
        pickUp("troll_key_godric", near = TWIG, radius = 2)
        npcKilled("troll_prison_guard2", at = BERRY)
        pickUp("troll_key_eadgar", near = BERRY, radius = 2)
        locOp("troll_celldoor_godric", "Unlock", near = GODRIC_CELL, radius = 1)
        expectState(TrollStronghold.FREED)
        expectNotCarrying("troll_key_godric")
        locOp("troll_celldoor_eadgar", "Unlock", near = EADGAR_CELL, radius = 1)
        expectVarbit("troll_freed_eadgar", 1)
        expectNotCarrying("troll_key_eadgar")
    }

    private companion object {
        /** World spawns (`death_ig_commander`, `death_smithy`, quests `npcs.toml`). */
        val DENULTH = coords("0_45_55_16_8")
        /** Tenzing's world spawn (npcs_members_infobox.toml, `death_sherpa`): (2821,3556). */
        val TENZING = coords("0_44_55_5_36")
        val DUNSTAN = coords("0_45_55_39_54")
        val DAD = coords("0_45_56_31_28")
        /** Lobsters on top of the set's 3, and the ticks the low set takes at most. */
        const val DAD_FOOD = 12
        /** The quest's Agility requirement (Wiki; TrollStronghold.AGILITY_LEVEL). */
        const val AGILITY = 15
        const val DAD_TICKS = 1500
        val TWIG = coords("0_44_157_16_31")
        val BERRY = coords("0_44_157_16_35")
        /** The general by the stronghold's top-floor counter (world spawn). */
        val GENERAL = CoordGrid(2831, 10086, 2)
        /** Real map locs. */
        val ARENA_GATE = CoordGrid(2916, 3629, 0)
        val PASS_SOUTH = CoordGrid(2903, 3644, 0)
        val PASS_NORTH_EXIT = CoordGrid(2906, 10036, 0)
        val STRONGHOLD_DOOR = CoordGrid(2839, 3689, 0)
        val TOP_STAIRS = CoordGrid(2843, 10108, 2)
        val PRISON_DOOR = CoordGrid(2848, 10107, 1)
        val JAIL_STAIRS = CoordGrid(2852, 10107, 1)
        val GODRIC_CELL = CoordGrid(2832, 10078, 0)
        val EADGAR_CELL = CoordGrid(2832, 10082, 0)
        val BACK_EXIT = CoordGrid(2823, 10048, 0)
        /** The westmost climbing rock north of Death Plateau and the ground west of it. */
        const val ROCKS = "troll_climbingrocks"
        val ROCK = CoordGrid(2821, 3635, 0)
        val ROCK_WEST = CoordGrid(2820, 3635, 0)
    }
}
