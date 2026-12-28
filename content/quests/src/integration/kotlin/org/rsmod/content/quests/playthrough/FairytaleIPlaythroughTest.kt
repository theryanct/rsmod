package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fairytale1.FairytaleI
import org.rsmod.content.quests.fairytale1.FairytaleI.Companion.FAIRYTALE_I
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.map.CoordGrid

/**
 * Fairytale I - Growing Pains, one step per OSRS Wiki Quick guide step: Martin and five gardeners,
 * the Fairy Godfather, Fairy Nuff, Zandar, the Draynor skull for Malignius, the Nature Spirit's
 * magic secateurs, the Tanglefoot and the Queen's secateurs back to the Godfather.
 *
 * Npcs are their world spawns: the Godfather is the `fairy_godfather_multi` base (the quest binds
 * its `fairy_godfather` child), the gardeners are the Quick guide's (Elstan) plus four others the
 * quest lists. Malignius's three ceremony items are a random run of the Wiki's list: the test sets
 * them (`fairy_nature_item1..3` = 1, 2, 3: white berries, a Mort Myre pear, a Mort Myre stem).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FairytaleIPlaythroughTest {
    @Test
    fun GameTestState.`fairytale i playthrough`() =
        runPlaythrough(
            playthrough(FAIRYTALE_I, FairytaleI::class, TempSpawnsScript::class, SpadeDig::class) {
                toTanglefootKilled()
                // Battle the Tanglefoot 5: the Godfather takes the Queen's secateurs.
                talk("fairy_godfather_multi")
                expectComplete()
                expectNotCarrying("fairy_queen_secateurs")
            }
        )

    /** Interruption: closing the Godfather's hand-in keeps the secateurs; talking again ends it. */
    @Test
    fun GameTestState.`fairytale i close the godfather hand-in then talk again`() =
        runPlaythrough(
            playthrough(FAIRYTALE_I, FairytaleI::class, TempSpawnsScript::class, SpadeDig::class) {
                toTanglefootKilled()
                talkAndClose("fairy_godfather_multi", closeAfter = 1)
                expectState(FairytaleI.KILLED)
                expectCarrying("fairy_queen_secateurs")
                talk("fairy_godfather_multi")
                expectComplete()
                expectNotCarrying("fairy_queen_secateurs")
            }
        )

    /** Martin won't start it without both Lost City and Nature Spirit; with both he does. */
    @Test
    fun GameTestState.`fairytale i needs lost city and nature spirit`() =
        runPlaythrough(
            playthrough(FAIRYTALE_I, FairytaleI::class, TempSpawnsScript::class) {
                talk("martin_the_master_farmer", at = MARTIN)
                expectState(0)
                completeOtherQuest(LOST_CITY)
                talk("martin_the_master_farmer")
                expectState(0)
                completeOtherQuest(NATURE_SPIRIT)
                talk("martin_the_master_farmer", options = MARTIN_START)
                expectState(FairytaleI.STARTED)
                // Zandar is wanted only with the symptoms list: otherwise his ordinary talk, and staying
                // teleports you to the Lumbridge Swamp (Shortest Path: 2906 3336 2 -> 3217 3176 0).
                talk("zandar_horfyre", at = ZANDAR, options = listOf("No, I think I'll stay for a bit."))
                expectState(FairytaleI.STARTED)
                expectNear(coords("0_50_49_17_40"), 3)
            }
        )

    private fun PlaythroughBuilder.toTanglefootKilled() {
        // Requirements: Lost City and Nature Spirit, and Nature Spirit's own (Priest in Peril, The Restless Ghost), as a
        // real player who can start it has them: without Priest in Peril Morytania's gate stays locked.
        completeOtherQuest(LOST_CITY)
        completeOtherQuest(PRIEST_IN_PERIL)
        completeOtherQuest(RESTLESS_GHOST)
        completeOtherQuest(NATURE_SPIRIT)
        // Starting out 1: Martin the Master Gardener in Draynor.
        talk("martin_the_master_farmer", at = MARTIN, options = MARTIN_START)
        expectState(FairytaleI.STARTED)
        // Starting out 2: five members of the Group of Advanced Gardeners.
        for ((gardener, at) in GARDENERS) talk(gardener, at = at, options = listOf(MEMBER))
        // Starting out 3: back to Martin.
        talk("martin_the_master_farmer", options = listOf("Ask about the quest."))
        expectState(FairytaleI.GODFATHER)
        // Trouble in Zanaris 2: the Fairy Godfather in the throne room.
        talk("fairy_godfather_multi", at = GODFATHER, options = listOf("Where's the Fairy Queen?"))
        expectState(FairytaleI.NUFF)
        // Trouble in Zanaris 3: Fairy Nuff, north of the bank: the symptoms list.
        talk("fairy_nuff", at = NUFF)
        expectState(FairytaleI.LIST)
        expectCarrying("fairy_symptoms_list")
        // Trouble in Zanaris 4: Zandar Horfyre, top of the Dark Wizards' Tower.
        talk("zandar_horfyre", at = ZANDAR)
        expectState(FairytaleI.ZANDAR)
        expectNotCarrying("fairy_symptoms_list")
        // Magic Secateurs 1: the Draynor skull from the grave behind the manor.
        give("spade")
        standAt(GRAVE_SIDE)
        heldOp("spade", "Dig", expectDialogue = true)
        expectCarrying("fairy_skull")
        // Malignius Mortifer, north-west of Port Sarim: the skull for the ceremony items.
        talk(
            "elemental_wizard_boss",
            at = MALIGNIUS,
            options = listOf("I need help with fighting a Tanglefoot."),
        )
        expectState(FairytaleI.ITEMS)
        expectNotCarrying("fairy_skull")
        // The three items are a random run of the list: fix them (1-3) and gather them.
        setVarbit("fairy_nature_item1", 1)
        setVarbit("fairy_nature_item2", 2)
        setVarbit("fairy_nature_item3", 3)
        for (item in CEREMONY_ITEMS) give(item)
        give("secateurs")
        // Magic Secateurs 3: the Nature Spirit in the grotto, wearing a ghostspeak amulet.
        give("amulet_of_ghostspeak")
        wear("amulet_of_ghostspeak")
        talk("filliman_tarlock_ns", at = SPIRIT)
        expectState(FairytaleI.SECATEURS)
        expectCarrying("fairy_enchanted_secateurs")
        expectNotCarrying("secateurs")
        for (item in CEREMONY_ITEMS) expectNotCarrying(item)
        // Battle the Tanglefoot 2-3: squeeze through the gap west of the Cosmic Altar (from the
        // east side) and defeat the Tanglefoot with the magic secateurs wielded.
        wear("fairy_enchanted_secateurs")
        // FairytaleI.squeezeGap picks the side by the player's x: start east of the gap.
        standAt(GROVE_OUTSIDE)
        locOp("fairy_wall_tangle_door_open", "Squeeze-through", near = GAP, radius = 4)
        expectNear(GROVE_INSIDE)
        // The fight isn't under test (only magic secateurs hurt it): its kill event.
        npcKilled("fairy_tanglefoot", at = TANGLEFOOT, scripted = true)
        expectState(FairytaleI.KILLED)
        // Battle the Tanglefoot 4: the Queen's secateurs it drops.
        pickUp("fairy_queen_secateurs", near = TANGLEFOOT, radius = 3)
        expectCarrying("fairy_queen_secateurs")
    }

    private companion object {
        val MARTIN = coords("0_48_50_6_58")
        val GODFATHER = coords("0_38_69_15_12")
        val NUFF = coords("0_36_69_51_40")
        val ZANDAR = coords("2_45_52_28_7")
        val MALIGNIUS = coords("0_46_51_46_4")
        val SPIRIT = coords("0_53_152_49_10")
        /** One tile east of the grave mound (3106,3382): FairytaleI digs within 1 of it. */
        val GRAVE_SIDE = CoordGrid(3107, 3382, 0)
        /** The gap between FairytaleI's GROVE_OUTSIDE (2401,4380) and GROVE_INSIDE (2396,4379). */
        val GAP = CoordGrid(2399, 4380, 0)
        val GROVE_OUTSIDE = CoordGrid(2401, 4380, 0)
        val GROVE_INSIDE = CoordGrid(2396, 4379, 0)
        /** FairytaleI.TANGLEFOOT_SPOT, at the end of the shady grove. */
        val TANGLEFOOT = CoordGrid(2375, 4392, 0)

        const val MEMBER = "Are you a member of the Group of Advanced Gardeners?"
        val MARTIN_START = listOf("Ask about the quest.", "Anything I can help with?", "Yes.")

        /** World spawns of five Group of Advanced Gardeners members. */
        val GARDENERS =
            listOf(
                "elstan" to coords("0_47_51_45_41"),
                "dantaera" to coords("0_43_54_58_8"),
                "kragen" to coords("0_41_52_43_47"),
                "lyra" to coords("0_56_55_16_4"),
                "francis" to coords("0_43_52_63_8"),
            )

        /** Entries 1-3 of the Wiki's "Blessed secateurs" list (FtObjs.ceremony). */
        val CEREMONY_ITEMS = listOf("white_berries", "mortmyrepear", "mortmyrebuddingstem")
    }
}
