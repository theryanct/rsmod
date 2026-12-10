package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.ethicallyacquiredantiquities.EthicallyAcquiredAntiquities
import org.rsmod.content.quests.ethicallyacquiredantiquities.EthicallyAcquiredAntiquities.Companion.ETHICALLY_ACQUIRED_ANTIQUITIES
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.map.CoordGrid

/**
 * Ethically Acquired Antiquities, one step per OSRS Wiki Quick guide step: the empty display, Curator
 * Herminius, the tools and the display, the three visitors, Regulus Cento, the trader crew's favour
 * (declined, then taken), Artima's favour (declined, then taken), the sails back, Port Sarim's crew,
 * Betty's notes, Curator Haig Halen, his pocket, the storeroom, the crates, the Shame-o-meter to 100%
 * (only raising options picked), Haig's story, Herminius' reward.
 *
 * States are the real `eaa` values (Quest Helper's). Rewards are deltas: +1 QP, 6,000 Thieving xp
 * (times its rate), +5,000 coins. The shame round's random offers are answered with the Wiki's
 * "increase shame" list in lenient mode (the first offered one is picked). A second test fails the
 * interrogation with the lowering options only: the meter drops and Haig sends the player away.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough, and
 * the lenient flag is global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EthicallyAcquiredAntiquitiesPlaythroughTest {
    @Test
    fun GameTestState.`ethically acquired antiquities playthrough`() =
        runPlaythrough(
            playthrough(ETHICALLY_ACQUIRED_ANTIQUITIES, EthicallyAcquiredAntiquities::class) {
                var qpBefore = 0
                var xpBefore = 0
                var coinsBefore = 0
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                completeOtherQuest(SHIELD_OF_ARRAV)
                setLevel("thieving", THIEVING_LEVEL)

                // The Grand Museum.
                locOp(DISPLAY, "Inspect", near = DISPLAY_AT, radius = 2, options = listOf("Yes."))
                expectState(EthicallyAcquiredAntiquities.STARTED)
                talk(HERMINIUS, at = HERMINIUS_AT, options = listOf("Could you tell me more about that empty display?"))
                expectState(EthicallyAcquiredAntiquities.INVESTIGATE)
                locOp("eaa_tools", "Investigate", near = TOOLS_AT, radius = 2, expectDialogue = true)
                expectVarbit("eaa_investigated_tools", 1)
                locOp(DISPLAY, "Inspect", near = DISPLAY_AT, radius = 2, expectDialogue = true)
                expectState(EthicallyAcquiredAntiquities.VISITORS)

                // A citizen, an academic and a tourist; the third saw the thief.
                talk("varlamore_citizen_rich_f_3", at = CoordGrid(1713, 3166, 0))
                talk("fortis_academic_01", at = CoordGrid(1706, 3164, 0))
                expectState(EthicallyAcquiredAntiquities.VISITORS)
                talk("varlamore_tourist_f_2", at = CoordGrid(1708, 3161, 0))
                expectHeard("towards where they have those big birds.")
                expectState(EthicallyAcquiredAntiquities.VISITORS_ASKED)

                talk(REGULUS, at = REGULUS_AT, options = listOf("Have you seen anybody suspicious around?"))
                expectState(EthicallyAcquiredAntiquities.REGULUS_ASKED)

                // The trader crew's favour: declined, then taken.
                talk(FORTIS_CREW, at = FORTIS_CREW_AT, options = listOf("Have you seen a man with a case?", "Not right now."))
                expectState(EthicallyAcquiredAntiquities.REGULUS_ASKED)
                expectHeard("Then I don't know anything about a man with a case.")
                talk(FORTIS_CREW, at = FORTIS_CREW_AT, options = listOf("Have you seen a man with a case?", "Sure. What do you need?"))
                expectState(EthicallyAcquiredAntiquities.SAILS)
                expectCarrying("eaa_tattered_sail")

                // Artima's favour: declined, then taken.
                talk(ARTIMA, at = ARTIMA_AT, options = listOf("I was hoping for some help.", "Maybe later."))
                expectState(EthicallyAcquiredAntiquities.SAILS)
                talk(ARTIMA, at = ARTIMA_AT, options = listOf("So about those sails...", "Go on then."))
                expectState(EthicallyAcquiredAntiquities.SAILS_FIXED)
                expectCarrying("eaa_fixed_sail")
                expectNotCarrying("eaa_tattered_sail")
                talk(FORTIS_CREW, at = FORTIS_CREW_AT, options = listOf("So, about that man with the case."))
                expectState(EthicallyAcquiredAntiquities.SARIM_CREW)
                expectNotCarrying("eaa_fixed_sail")

                // Port Sarim and Betty.
                standAt(SARIM_CREW_AT, teleport = true)
                talk(SARIM_CREW, at = SARIM_CREW_AT, options = listOf("Have you seen a grey-haired man with a case?"))
                expectState(EthicallyAcquiredAntiquities.NOTES_ASKED)
                talk("betty", at = BETTY_AT, options = listOf("Have you seen a grey-haired man with a case?"))
                expectState(EthicallyAcquiredAntiquities.NOTES)
                expectCarrying("eaa_rune_order")
                heldOp("eaa_rune_order", "Inspect")
                expectHeard("One that lets me travel, but not fight.")
                expectState(EthicallyAcquiredAntiquities.HAIG_NEXT)

                // The Varrock Museum: Haig, his pocket, the storeroom.
                standAt(HAIG_AT, teleport = true)
                talk(HAIG, at = HAIG_AT, options = listOf("I'm looking for Xerna's Diadem."))
                expectState(EthicallyAcquiredAntiquities.HAIG_MET)
                npcOp(HAIG, "Pickpocket", at = HAIG_AT)
                expectCarrying("eaa_store_room_key")
                locOp("vm_store_room_door", "Open", near = DOOR_AT, radius = 2)
                expectState(EthicallyAcquiredAntiquities.STOREROOM)
                locOp("eaa_large_crates", "Search", near = CRATES_AT, radius = 2, expectDialogue = true)
                expectState(EthicallyAcquiredAntiquities.STOREROOM)
                locOp("eaa_large_crate", "Search", near = CRATE_AT, radius = 2, expectDialogue = true)
                expectState(EthicallyAcquiredAntiquities.DIADEM_FOUND)
                expectCarrying("eaa_diadem")

                // The Shame-o-meter: only the Wiki's raising options.
                server("lenient: the first offered raising option") { PlaythroughMode.lenientOptions = true }
                talk(HAIG, at = HAIG_AT, options = listOf(DIADEM_OPTION) + EthicallyAcquiredAntiquities.SHAME_RAISES)
                server("strict again") { PlaythroughMode.lenientOptions = false }
                expectVarbit("eaa_shame", EthicallyAcquiredAntiquities.SHAME_MAX)
                expectHeard("I didn't steal anything! These are ethically acquired antiquities!")
                expectState(EthicallyAcquiredAntiquities.HERMINIUS_DONE)
                expectNotCarrying("eaa_diadem")

                // Back to Herminius.
                standAt(HERMINIUS_AT, teleport = true)
                server("before completion") {
                    it.syncQuestPoints()
                    qpBefore = it.questPoints
                    xpBefore = it.statMap.getXP(stats.thieving)
                    coinsBefore = it.inv.objs.sumOf { o -> if (o?.id == objs.coins.id) o.count else 0 }
                }
                talk(HERMINIUS, at = HERMINIUS_AT, options = listOf("About that empty display..."))
                expectComplete()
                server("rewards: 1 quest point, 6,000 thieving xp, 5,000 coins") {
                    it.syncQuestPoints()
                    check(it.questPoints - qpBefore == 1) { "qp +${it.questPoints - qpBefore}" }
                    val expected = (6_000 * it.skillXpRate(stats.thieving) * it.globalXpRate).toInt()
                    val gained = it.statMap.getXP(stats.thieving) - xpBefore
                    check(gained == expected) { "thieving +$gained xp, expected $expected" }
                    val coins = it.inv.objs.sumOf { o -> if (o?.id == objs.coins.id) o.count else 0 } - coinsBefore
                    check(coins == 5_000) { "coins +$coins" }
                }
            }
        )

    /** Only lowering options: the meter drops, Haig has had enough, and the player can try again. */
    @Test
    fun GameTestState.`the shame-o-meter can fail`() =
        runPlaythrough(
            playthrough(ETHICALLY_ACQUIRED_ANTIQUITIES, EthicallyAcquiredAntiquities::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                completeOtherQuest(SHIELD_OF_ARRAV)
                setLevel("thieving", THIEVING_LEVEL)
                forceState(EthicallyAcquiredAntiquities.SHAMING)
                setVarbit("eaa_shame", 60)
                standAt(HAIG_AT, teleport = true)
                server("lenient: lowering options") { PlaythroughMode.lenientOptions = true }
                talk(HAIG, at = HAIG_AT, options = listOf(DIADEM_OPTION) + LOWERS)
                server("strict again") { PlaythroughMode.lenientOptions = false }
                expectHeard("I've had enough of this little shame game of yours!")
                expectVarbit("eaa_shame", 0)
                expectState(EthicallyAcquiredAntiquities.SHAMING)
            }
        )

    /** Without Thieving 25 (or the two quests) the display only shows its refusal. */
    @Test
    fun GameTestState.`ethically acquired antiquities requirements`() =
        runPlaythrough(
            playthrough(ETHICALLY_ACQUIRED_ANTIQUITIES, EthicallyAcquiredAntiquities::class) {
                completeOtherQuest(CHILDREN_OF_THE_SUN)
                completeOtherQuest(SHIELD_OF_ARRAV)
                setLevel("thieving", THIEVING_LEVEL - 1)
                locOp(DISPLAY, "Inspect", near = DISPLAY_AT, radius = 2, expectDialogue = true)
                expectHeard("You do not meet all of the requirements to start")
                expectState(0)
                setLevel("thieving", THIEVING_LEVEL)
                locOp(DISPLAY, "Inspect", near = DISPLAY_AT, radius = 2, options = listOf("Yes."))
                expectState(EthicallyAcquiredAntiquities.STARTED)
            }
        )

    private companion object {
        const val THIEVING_LEVEL = 25
        const val DISPLAY = "civitas_museum_display_diadem"
        const val HERMINIUS = "fortis_museum_curator"
        const val REGULUS = "vmq2_quetzal_keeper_fortis"
        const val FORTIS_CREW = "sailing_transport_trader_stan_crew_woman2_fortis"
        const val SARIM_CREW = "sailing_transport_trader_stan_crew_woman2_portkhazard"
        const val ARTIMA = "fortis_shop_crafting"
        const val HAIG = "curator"
        const val DIADEM_OPTION = "I found Xerna's Diadem..."

        /** Wiki "Options which decrease shame". */
        val LOWERS =
            listOf(
                "Do you even have room to display this artefact?",
                "Don't you have enough artefacts of your own?",
                "Have you no respect for your colleagues in Varlamore?",
                "How do you explain the other stolen artefacts you have in storage?",
                "How do you sleep at night?",
                "I'm sick of your excuses!",
                "Is the artefact really safer here?",
                "This artefact doesn't belong to you! It belongs to Varlamore!",
                "This could destroy your reputation! Everyone will think you're a thief!",
                "What if I came into your house and stole your stuff?",
                "What if it's cursed?! It could be dangerous!",
                "What if Varlamore finds out what you've done?",
                "What makes you think you know better?",
                "Why don't you just cooperate with Varlamore?",
                "Why should you decide who gets to keep their artefacts?",
                "You don't even have room to display it! It's just sitting in storage!",
                "You should be ashamed of yourself.",
                "You should return all these artefacts. It's the only right thing to do.",
                "You're not preserving anything. You're just a thief.",
                "You're nothing but a common thief!",
                "You've ruined Varlamore's museum.",
                "You've stolen from several other museums, too!",
            )

        // Quest Helper steps / the spawn files.
        val DISPLAY_AT = CoordGrid(1721, 3165, 0)
        val TOOLS_AT = CoordGrid(1722, 3167, 0)
        val HERMINIUS_AT = CoordGrid(1712, 3163, 0)
        val REGULUS_AT = CoordGrid(1700, 3143, 0)
        val FORTIS_CREW_AT = CoordGrid(1742, 3133, 0)
        val ARTIMA_AT = CoordGrid(1766, 3101, 0)
        val SARIM_CREW_AT = CoordGrid(3039, 3193, 0)
        val BETTY_AT = CoordGrid(3013, 3259, 0)
        val HAIG_AT = CoordGrid(3257, 3449, 0)
        val DOOR_AT = CoordGrid(3266, 3456, 0)
        val CRATE_AT = CoordGrid(3266, 3458, 0)
        val CRATES_AT = CoordGrid(3267, 3458, 0)
    }
}
