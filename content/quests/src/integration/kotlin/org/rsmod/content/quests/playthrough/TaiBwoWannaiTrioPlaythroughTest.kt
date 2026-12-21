package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.taibwowannaitrio.TaiBwoWannaiTrio
import org.rsmod.content.quests.taibwowannaitrio.TaiBwoWannaiTrio.Companion.TAI_BWO_WANNAI_TRIO

/**
 * Tai Bwo Wannai Trio, one step per OSRS Wiki Quick guide step (DoD full runner: state 0 to
 * complete). Npc spots are the world spawns (the brothers' multinpc bases, forwarded by the quest).
 *
 * Given, not played: the 20 raw karambwanji (net fishing), the poorly cooked karambwan (cooking a
 * raw one before Tinsay's lesson: the Cooking module isn't loaded here), the iron spear, the
 * 4-dose agility potion, the monkey corpse, and the joke foods' ingredients (banana, Karamjan rum,
 * seaweed, jogre bones). Every combination and hand-in is the quest's own, and both karambwan
 * vessels are Lubufu's (the apprenticeship, then his lost-vessel chat).
 */
@Execution(ExecutionMode.SAME_THREAD)
class TaiBwoWannaiTrioPlaythroughTest {
    @Test
    fun GameTestState.`tai bwo wannai trio playthrough`() =
        runPlaythrough(
            playthrough(TAI_BWO_WANNAI_TRIO, TaiBwoWannaiTrio::class) {
                // Requirements: Jungle Potion; 15 Agility, 30 Cooking, 5 Fishing (karambwan
                // fishing at 65 is the reward), 30 Firemaking for the jogre bones.
                completeOtherQuest(JUNGLE_POTION)
                setLevel("agility", 15)
                setLevel("cooking", 30)
                setLevel("fishing", 65)
                setLevel("firemaking", 30)
                // Quick guide 1: Timfraku, upstairs in the north-west hut.
                talk(
                    "tbwt_timfraku",
                    at = TIMFRAKU,
                    options =
                        listOf("I am a roving adventurer.", "Trufitus sent me.", "Your gratitude is all I deserve.", "Yes."),
                )
                expectState(TaiBwoWannaiTrio.STARTED)
                expectJournal("Talk to Lubufu")
                // Quick guide 2: Lubufu on the Brimhaven shore wants 20 raw karambwanji.
                talk("tbwt_lubufu", at = LUBUFU, options = listOf("Who are you?"))
                talk(
                    "tbwt_lubufu",
                    options =
                        listOf(
                            "Talk about him...",
                            "How old are you?",
                            "I could help collect the bait.",
                            "You sound like you could do with the help.",
                        ),
                )
                expectJournal("give him 20 raw karambwanji")
                give("tbwt_raw_karambwanji", 21)
                talk("tbwt_lubufu")
                expectJournal("accept his offer")
                talk("tbwt_lubufu", options = listOf("What do you use to catch Karambwan?", "Yes!"))
                expectState(TaiBwoWannaiTrio.TAUGHT)
                expectJournal("baited vessel on Tiadeche")
                expectCarrying("tbwt_karambwan_vessel")
                // Quick guide 3: Tiadeche catches a karambwan with a loaded vessel.
                talk("tbwt_tiadeche_multinpc_shore", at = TIADECHE, options = listOf("Is there anything I can do to help?"))
                useOnHeld("tbwt_karambwan_vessel", "tbwt_raw_karambwanji")
                expectCarrying("tbwt_karambwan_vessel_loaded_with_karambwanji")
                useOnNpc("tbwt_karambwan_vessel_loaded_with_karambwanji", "tbwt_tiadeche_multinpc_shore", options = listOf("Yes"), at = TIADECHE)
                expectCarrying("tbwt_raw_karambwan")
                expectJournal("Go to Tamayu")
                // Tiadeche kept the loaded vessel; Lubufu hands his apprentice another ("Subsequent
                // dialogue with Lubufu"), wanted later for Tinsay. Asked for here, on the way back
                // from the shore, before the trip south to Cairn Isle.
                expectNotCarrying("tbwt_karambwan_vessel")
                talk(
                    "tbwt_lubufu",
                    at = LUBUFU,
                    options = listOf("Actually, I've lost my Karambwan vessel.", "... a shark ate it!"),
                )
                expectCarrying("tbwt_karambwan_vessel")
                // Quick guide 4: the karambwan cooked poorly (given), ground into paste, on a spear.
                give("tbwt_poorly_cooked_karambwan")
                give("pestle_and_mortar")
                give("iron_spear")
                useOnHeld("pestle_and_mortar", "tbwt_poorly_cooked_karambwan")
                expectCarrying("tbwt_poisonous_karambwan_paste")
                useOnHeld("tbwt_poisonous_karambwan_paste", "iron_spear")
                expectCarrying("tbwt_iron_spear_kp")
                // Quick guide 5: Tamayu and the Shaikahan: the agility potion and the kp spear.
                talk("tbwt_tamayu_multinpc_jungle", at = TAMAYU)
                talk("tbwt_tamayu_multinpc_jungle", options = listOf("When will you succeed?", "Yes"))
                expectJournal("karambwan-poisoned spear on him")
                give("4dose1agility")
                useOnNpc("4dose1agility", "tbwt_tamayu_multinpc_jungle", at = TAMAYU)
                useOnNpc("tbwt_iron_spear_kp", "tbwt_tamayu_multinpc_jungle", at = TAMAYU)
                expectJournal("watch him kill")
                // Join his next hunt with both: he slays the Shaikahan (Tamayu home: state 3).
                talk("tbwt_tamayu_multinpc_jungle", options = listOf("Take me on your next hunt for the Shaikahan."))
                expectState(3)
                expectJournal("Kill a nearby monkey")
                // He skins a monkey corpse for the sandwich.
                give("tbwt_monkey_corpse")
                useOnNpc("tbwt_monkey_corpse", "tbwt_tamayu_multinpc_jungle", at = TAMAYU)
                expectCarrying("tbwt_monkey_skin")
                expectJournal("seaweed on the skin")
                // Quick guide 6: Tinsay on Cairn Isle: rum, a sandwich, marinated jogre bones.
                talk("tbwt_tinsay_multinpc_island", at = TINSAY)
                give("banana")
                give("knife")
                give("karamja_rum")
                useOnHeld("knife", "banana")
                useOnHeld("tbwt_sliced_banana", "karamja_rum")
                talk("tbwt_tinsay_multinpc_island", options = listOf("Yes."))
                give("seaweed")
                useOnHeld("seaweed", "tbwt_monkey_skin")
                talk("tbwt_tinsay_multinpc_island", options = listOf("Yes."))
                expectJournal("Talk to Tinsay")
                give("tbwt_jogre_bones")
                give("tinderbox")
                useOnHeld("tinderbox", "tbwt_jogre_bones")
                // The 20 went to Lubufu and one into the vessel: one more for the paste.
                give("tbwt_raw_karambwanji")
                useOnHeld("pestle_and_mortar", "tbwt_raw_karambwanji")
                useOnHeld("tbwt_raw_karambwanji_paste", "tbwt_burnt_jogre_bones")
                // Cooked on a fire: "You marinate the burnt bones perfectly."
                placeLoc("fire", at = TINSAY_FIRE)
                useOnLoc("tbwt_burnt_jogre_bones_in_raw_karambwanji_paste", "fire", near = TINSAY_FIRE, radius = 2)
                expectCarrying("tbwt_burnt_jogre_bones_marinated_in_karambwanji")
                talk("tbwt_tinsay_multinpc_island", options = listOf("Yes."))
                expectJournal("remaining karambwan vessel")
                // Lubufu's replacement vessel on Tinsay: his crafting manual, for Tiadeche.
                useOnNpc("tbwt_karambwan_vessel", "tbwt_tinsay_multinpc_island", at = TINSAY)
                expectCarrying("tbwt_crafting_manual")
                expectJournal("use the manual on him")
                useOnNpc("tbwt_crafting_manual", "tbwt_tiadeche_multinpc_shore", at = TIADECHE)
                expectState(TaiBwoWannaiTrio.ALL_HOME)
                expectJournal("Return to Timfraku")
                // Quick guide 7: back to Timfraku.
                talk("tbwt_timfraku", at = TIMFRAKU, options = listOf("Eternal gratitude accepted."))
                expectComplete()
            }
        )

    /** Tamayu first: the log goes on naming Tiadeche, who is still to be helped. */
    @Test
    fun GameTestState.`the log names the brother who is left`() =
        runPlaythrough(
            playthrough(TAI_BWO_WANNAI_TRIO, TaiBwoWannaiTrio::class) {
                forceState(TaiBwoWannaiTrio.TAUGHT)
                talk("tbwt_tamayu_multinpc_jungle", at = TAMAYU)
                talk("tbwt_tamayu_multinpc_jungle", options = listOf("When will you succeed?", "Yes"))
                give("4dose1agility")
                give("tbwt_iron_spear_kp")
                useOnNpc("4dose1agility", "tbwt_tamayu_multinpc_jungle", at = TAMAYU)
                useOnNpc("tbwt_iron_spear_kp", "tbwt_tamayu_multinpc_jungle", at = TAMAYU)
                talk("tbwt_tamayu_multinpc_jungle", options = listOf("Take me on your next hunt for the Shaikahan."))
                expectState(3)
                expectJournal("baited vessel on Tiadeche")
            }
        )

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, TAI_BWO_WANNAI_TRIO.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) { "journal current line is '$current', expected '$text'" }
        }
    }

    private companion object {
        val TIMFRAKU = coords("1_43_48_31_16")
        val LUBUFU = coords("0_43_49_13_33")
        val TIADECHE = coords("0_45_48_32_46")
        val TAMAYU = coords("0_44_47_22_36")
        val TINSAY = coords("0_43_46_16_31")
        /** A fire placed by Tinsay on Cairn Isle (the marinade cooks on any heat source). */
        val TINSAY_FIRE = coords("0_43_46_18_31")
    }
}
