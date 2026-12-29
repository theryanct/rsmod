package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setSkillXpOverride
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy.Companion.GHOSTS_AHOY
import org.rsmod.content.quests.ghostsahoy.GhostsAhoyBook
import org.rsmod.content.quests.ghostsahoy.GhostsAhoyManual
import org.rsmod.content.quests.ghostsahoy.GhostsAhoyRobes
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.restlessghost.RestlessGhost
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Ghosts Ahoy, one step per OSRS Wiki Quick guide step: Velorina, Necrovarus, the old crone's milky
 * nettle tea, the Book of Haricanto (toy boat, map scraps, Dragontooth Island), the translation
 * manual (Ak-Haranu and Robin), the Robes of Necrovarus (bedsheet, petition, bone key, tomb), the
 * crone's enchantment, Necrovarus commanded and Velorina's Ectophial.
 *
 * The ghostspeak amulet is earned where OSRS hands it out: Father Urhney, during The Restless
 * Ghost ([amuletFromUrhney]; that quest is then marked complete). The shipwreck flag's colours
 * are rolled (three `random.of(1, 3)`) the first time the old man checks the toy boat: pinned all
 * red, the boat is dyed red and traded for his chest key. Robin's Runedraw games are played, with
 * each bag's shuffle seed pinned.
 *
 * Random parts the runner can't drive are set up, each marked TODO: the stepping-rock falls (1 in
 * 5 per jump), the ghost villagers' signature rolls, and the giant lobster (GhostsAhoyBook only
 * counts the lobster it spawned; `npcKilled` spawns its own).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GhostsAhoyPlaythroughTest {
    @Test
    fun GameTestState.`ghosts ahoy playthrough`() =
        runPlaythrough(
            playthrough(GHOSTS_AHOY, *SCRIPTS) {
                toRobes()
                // Using the spell 1: the old crone takes the three materials, enchants the amulet.
                talk("ahoy_crone")
                expectState(GhostsAhoy.ENCHANTED)
                materialsTaken()
                ending()
            }
        )

    /** Interruption: closing the crone's hand-in keeps the materials; talking again takes them. */
    @Test
    fun GameTestState.`ghosts ahoy close the crone hand-in then talk again`() =
        runPlaythrough(
            playthrough(GHOSTS_AHOY, *SCRIPTS) {
                toRobes()
                talkAndClose("ahoy_crone", closeAfter = 1)
                expectState(GhostsAhoy.REMEMBERED)
                expectCarrying("ahoy_book_of_haricanto")
                expectCarrying("ahoy_translation_manual")
                expectCarrying("ahoy_robes_of_necrovarus")
                talk("ahoy_crone")
                expectState(GhostsAhoy.ENCHANTED)
                materialsTaken()
            }
        )

    /**
     * Requirement: Velorina starts the quest only after Priest in Peril and The Restless Ghost
     * (Quick guide: "Full completion of The Restless Ghost is required to start the quest"); the
     * 25 Agility and 20 Cooking are needed later, not to start.
     */
    @Test
    fun GameTestState.`ghosts ahoy needs its requirements`() =
        runPlaythrough(
            playthrough(GHOSTS_AHOY, *SCRIPTS) {
                // The Restless Ghost only started: Father Urhney's amulet, the quest not complete.
                setOtherQuestState(RESTLESS_GHOST, RestlessGhost.STARTED)
                talkUrhney()
                wear("amulet_of_ghostspeak")
                completeOtherQuest(PRIEST_IN_PERIL)
                setLevel("agility", 25)
                setLevel("cooking", 20)
                // Without The Restless Ghost complete: a message, no quest.
                npcOp("ahoy_velorina", "Talk-to", at = VELORINA, expectDialogue = false)
                expectState(0)
                completeOtherQuest(RESTLESS_GHOST)
                talk("ahoy_velorina", options = VELORINA_START)
                expectState(GhostsAhoy.STARTED)
            }
        )

    /** Beginning the quest through the robes: all three of the crone's materials carried. */
    private fun PlaythroughBuilder.toRobes() {
        // Requirements: Priest in Peril, The Restless Ghost, 25 Agility, 20 Cooking.
        completeOtherQuest(PRIEST_IN_PERIL)
        amuletFromUrhney()
        // Brought (Quick guide "Items required": 31 ecto-tokens): the captain's 25 are given at
        // his step; the other 6 pay the town barrier's 2-token toll on the way in (Quick guide
        // "Pay 2 ecto-tokens"). Two more for the last way in, from Necrovarus's temple back to Velorina: the Quick
        // guide's 31 run out one toll short on this route (strict run 52155014341 step 112, "You need 2 ecto-tokens to
        // pass through the barrier.").
        give("ectotoken", 8)
        setLevel("agility", 25)
        setLevel("cooking", 20)
        // The test player is a bare Player(), every stat 1: one fall on the stepping rocks (1-3, GhostsAhoyBook) killed
        // it (strict run 52148031609 step 51). A player of this quest fights the level 32 giant lobster.
        setLevel("hitpoints", HITPOINTS)
        wear("amulet_of_ghostspeak")
        // Beginning 2-4: Velorina, Necrovarus at the Ectofuntus, Velorina again.
        talk("ahoy_velorina", at = VELORINA, options = VELORINA_START)
        expectState(GhostsAhoy.STARTED)
        talk("ahoy_necrovarus", at = NECROVARUS)
        expectState(GhostsAhoy.REFUSED)
        talk("ahoy_velorina", options = listOf("Do you know where this woman can be found?"))
        expectState(GhostsAhoy.DISCIPLE)
        // The old crone 1-4: nettle tea (brewing is Cooking's), her special cup, then milky tea.
        give("bowl_nettletea_milky")
        talk("ahoy_crone", at = CRONE)
        expectCarrying("chinacup_empty")
        useOnHeld("bowl_nettletea_milky", "chinacup_empty")
        expectCarrying("chinacup_of_nettletea_milky")
        talk(
            "ahoy_crone",
            options = listOf("You are doing so much for me - is there anything I can do for you?"),
        )
        expectState(GhostsAhoy.REMEMBERED)
        expectCarrying("ahoy_toy_boat")
        book()
        manual()
        robes()
    }

    /** The book of Haricanto: the toy boat, three map scraps and the dig on Dragontooth Island. */
    private fun PlaythroughBuilder.book() {
        // Repair the model ship: the needle on it (silk, thread and a knife carried).
        give("silk")
        give("needle")
        give("thread")
        give("knife")
        useOnHeld("needle", "ahoy_toy_boat")
        expectCarrying("ahoy_toy_boat_repaired")
        expectNotCarrying("silk")
        // Dye the flag: a dye on the boat asks which part.
        give("reddye")
        useOnHeld("reddye", "ahoy_toy_boat_repaired", options = listOf("Top half"))
        expectNotCarrying("reddye")
        give("reddye")
        useOnHeld("reddye", "ahoy_toy_boat_repaired", options = listOf("Skull emblem"))
        give("reddye")
        useOnHeld("reddye", "ahoy_toy_boat_repaired", options = listOf("Bottom half"))
        // The old man on the shipwreck: his check of the boat rolls the shipwreck flag's three
        // colours (GhostsAhoyBook.target, random.of(1, 3) per part: 1 = red), pinned all red to
        // match the boat. He takes it and hands over his chest key.
        pinRandom(1, 1, 1)
        talk("ahoy_oldman", at = OLD_MAN, options = listOf("Is this your toy boat?"))
        expectVarbit("ahoy_subquest_toyboat", GhostsAhoy.BOAT_RETURNED)
        expectNotCarrying("ahoy_toy_boat_repaired")
        expectCarrying("ahoy_chest_key")
        // The key on the captain's office chest: the first map scrap.
        locOp("ahoy_chest_locked", "Open", near = OFFICE_CHEST, radius = 2)
        expectCarrying("ahoy_map_scrap_1")
        // The lower-deck chest: a giant lobster appears; killed, the chest holds a scrap.
        locOp("ahoy_chest_closed", "Open", near = LOBSTER_CHEST, radius = 2)
        // TODO: lobsterKilled only counts the lobster GhostsAhoyBook spawned (identity check), and
        // npcKilled spawns its own: set the kill flag instead.
        setVarbit("ahoy_killed_lobster", 1)
        locOp("ahoy_chest_closed", "Open", near = LOBSTER_CHEST, radius = 2)
        expectCarrying("ahoy_map_scrap_3")
        // The gangplank out to the rocky island, then the chest at its end.
        locOp("ahoy_gangplank_shipwreck_on", "Cross", near = GANGPLANK, radius = 4)
        expectNear(ROCKS_SIDE)
        // TODO: each Jump-To falls 1 in 5 (random, no move): stand by the island's chest instead.
        standAt(ISLAND_CHEST_SIDE)
        locOp("ahoy_chest_closed", "Open", near = ISLAND_CHEST, radius = 2)
        expectCarrying("ahoy_map_scrap_2")
        // Fit the pieces together.
        useOnHeld("ahoy_map_scrap_1", "ahoy_map_scrap_2")
        expectCarrying("ahoy_map_complete")
        expectNotCarrying("ahoy_map_scrap_3")
        // The ghost captain on the docks rows you to Dragontooth Island for 25 ecto-tokens.
        // Tolls left over from the barrier stay carried (the runner only walks through it in
        // strict mode), so the captain's fare is checked as exactly 25 taken. The walk into town
        // comes first: its 2-token toll at the barrier is not the captain's (strict run 52149197672
        // step 61 counted 27).
        standAt(INSIDE_WEST_GATE)
        give("ectotoken", 25)
        var tokens = 0
        server("ecto-tokens before the fare") { tokens = ectoTokens(it) }
        talk(
            "ahoy_ghost_captain_1",
            at = CAPTAIN,
            options = listOf("Okay, here's 25 ectotokens. Let's go."),
        )
        server("the captain took 25 ecto-tokens") {
            val paid = tokens - ectoTokens(it)
            check(paid == 25) { "paid $paid ecto-tokens, expected 25" }
        }
        expectNear(ISLAND_LANDING, radius = 5)
        // Dig at the treasure's spot (GhostsAhoyBook BOOK_X/BOOK_Z) with the map carried.
        give("spade")
        standAt(BOOK_SPOT)
        heldOp("spade", "Dig", expectDialogue = true)
        expectCarrying("ahoy_book_of_haricanto")
        // Back to the docks: the 25 paid "for the return trip" (Wiki "Dragontooth Island": "there and back for 25
        // ecto-tokens"), so the island's captain charges nothing.
        var tokensBack = 0
        server("ecto-tokens before the way back") { tokensBack = ectoTokens(it) }
        talk("ahoy_ghost_captain_2", at = ISLAND_CAPTAIN, options = listOf("Can you take me back to Phasmatys, now?"))
        expectNear(DOCK_LANDING, radius = 2)
        server("the way back was free") {
            check(ectoTokens(it) == tokensBack) { "paid ${tokensBack - ectoTokens(it)} ecto-tokens for the way back" }
        }
    }

    /** The translation manual: Ak-Haranu's oak longbow, signed by Robin. */
    private fun PlaythroughBuilder.manual() {
        talk(
            "ahoy_akharanu",
            at = AKHARANU,
            options = listOf("Okay, wait here - I'll get you your bow."),
        )
        expectVarbit("ahoy_subquest_bow", 1)
        // Robin's Runedraw: each game's bag is shuffled from random.of(0, Int.MAX_VALUE - 1). Seed
        // 54 (java.util.Random) puts a 6 first and the Death rune second, so you draw once and
        // Robin draws Death. Two wins leave him owing 100 and he signs the bow.
        give("oak_longbow")
        give("coins", 2 * 25)
        pinRandom(54, 54)
        talk(
            "ahoy_robin",
            at = ROBIN,
            options =
                listOf(
                    "Yes, I'll give you a game.",
                    "Draw a rune (you have 0 points).",
                    "Yes, I'll give you a game.",
                    "Draw a rune (you have 0 points).",
                ),
        )
        expectNotCarrying("oak_longbow")
        expectVarbit("ahoy_subquest_bow", 2)
        expectCarrying("oak_longbow_signed")
        talk("ahoy_akharanu")
        expectCarrying("ahoy_translation_manual")
        expectNotCarrying("oak_longbow_signed")
        expectVarbit("ahoy_subquest_bow", 3)
    }

    /** The robes: bedsheet, slime, Gravingas's petition, the bone key and Necrovarus's coffin. */
    private fun PlaythroughBuilder.robes() {
        talk(
            "ahoy_ghost_innkeeper",
            at = INNKEEPER,
            options = listOf("Do you have any jobs I can do?", "Yes, I'd be delighted."),
        )
        expectCarrying("ahoy_bedsheet")
        give("bucket_ectoplasm")
        useOnHeld("ahoy_bedsheet", "bucket_ectoplasm")
        expectCarrying("ahoy_bedsheetgreen")
        wear("ahoy_bedsheetgreen")
        talk(
            "ahoy_ghost_protestor",
            at = GRAVINGAS,
            options = listOf("After hearing Velorina's story I will be happy to help out."),
        )
        expectCarrying("ahoy_petition")
        // One villager, wearing the slimy bedsheet (signs, asks a bribe or refuses at random).
        // (talkVillager returns before any dialogue when the player has no uuid.)
        npcOp("ahoy_ghost_villager", "Talk-to", at = VILLAGER, expectDialogue = false)
        // TODO: the villagers' answers are random rolls: set the ten signatures.
        setVarbit("ahoy_signaturecounter", 10)
        // Necrovarus's temple is outside the town, past the north barrier, and the barriers refuse the bedsheet
        // (PortPhasmatys "You can't pass the barriers of Port Phasmatys while wearing the bedsheet."; strict run
        // 52151354035 step 94). The signatures are got, so it comes off.
        unequip("ahoy_bedsheetgreen")
        talk("ahoy_necrovarus")
        expectCarrying("ahoy_bone_key")
        expectNotCarrying("ahoy_petition")
        // The key on the temple's upstairs door, then his coffin.
        useOnLoc("ahoy_bone_key", "ahoy_harbour_door", near = TOMB_DOOR, radius = 1)
        expectVarbit("ahoy_templedoor_unlocked", 1)
        locOp("ahoy_coffin", "Open", near = TOMB_DOOR, radius = 6)
        locOp("ahoy_coffin_open", "Search", near = TOMB_DOOR, radius = 6)
        expectCarrying("ahoy_robes_of_necrovarus")
    }

    /** Using the spell 2-4: Necrovarus commanded, then Velorina's Ectophial. */
    private fun PlaythroughBuilder.ending() {
        talk(
            "ahoy_necrovarus",
            options = listOf("Let any ghost who so wishes pass on into the next world."),
        )
        expectState(GhostsAhoy.COMMANDED)
        var prayerBefore = 0
        // The reward runs through the normal rated path (Ryan 12-08). Prayer defaults to 1x since
        // rsmod-backlog#117, but a player may set their own rate, so the test pins 1x itself.
        server("prayer xp before, 1x prayer") {
            it.setSkillXpOverride(stats.prayer, 1.0)
            prayerBefore = it.statMap.getFineXP(stats.prayer)
        }
        talk("ahoy_velorina")
        expectComplete()
        expectCarrying("ectophial")
        // Wiki {{Quest rewards}}: 2,400 Prayer XP (B2-22; fine xp is tenths, 1x rates).
        server("2,400 prayer xp") {
            assertEquals(24000, it.statMap.getFineXP(stats.prayer) - prayerBefore)
        }
    }

    /**
     * The Restless Ghost's Quick guide 2 (as in F2pPlaythroughTest): with that quest started,
     * Father Urhney hands over the ghostspeak amulet; then it is marked complete (a requirement).
     */
    private fun PlaythroughBuilder.amuletFromUrhney() {
        setOtherQuestState(RESTLESS_GHOST, RestlessGhost.STARTED)
        talkUrhney()
        completeOtherQuest(RESTLESS_GHOST)
    }

    private fun PlaythroughBuilder.talkUrhney() {
        talk(
            "father_urhney",
            at = URHNEY,
            options = listOf("Father Aereck sent me to talk to you.", "He's got a ghost haunting his graveyard."),
        )
        expectCarrying("amulet_of_ghostspeak")
    }

    private fun ectoTokens(player: Player): Int {
        val id = PlaythroughNames.obj("ectotoken")
        return player.inv.objs.sumOf { o -> if (o?.id == id) o.count else 0 }
    }

    private fun PlaythroughBuilder.materialsTaken() {
        expectNotCarrying("ahoy_book_of_haricanto")
        expectNotCarrying("ahoy_translation_manual")
        expectNotCarrying("ahoy_robes_of_necrovarus")
    }

    internal companion object {
        /** Our estimate for a player who can kill the level 32 giant lobster (not a Wiki number). */
        const val HITPOINTS = 30
        /** Robin's spawn (quests npcs.toml `ahoy_robin` 0_57_54_28_38). */
        val ROBIN = CoordGrid(3676, 3494, 0)
        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                GhostsAhoy::class,
                GhostsAhoyBook::class,
                GhostsAhoyManual::class,
                GhostsAhoyRobes::class,
                SpadeDig::class,
                // Father Urhney's ghostspeak amulet.
                RestlessGhost::class,
            )

        val VELORINA_START = listOf("Why, what is the matter?", "No - could you tell me?", "Yes.")

        val VELORINA = coords("0_57_54_30_54")
        val NECROVARUS = coords("0_57_54_12_60")
        val CRONE = coords("0_54_55_7_38")
        val GRAVINGAS = coords("0_57_54_12_43")
        val VILLAGER = coords("0_57_54_16_38")
        val INNKEEPER = coords("0_57_54_32_42")
        val AKHARANU = coords("0_57_54_42_41")
        val CAPTAIN = coords("0_57_54_56_31")
        /** The town side of the west gate's energy barrier (loc_transports.tsv ahoy_town_barrier 3651,3486 -> 3653,3486). */
        val INSIDE_WEST_GATE = CoordGrid(3653, 3486, 0)
        /** The old man's spawn on the shipwreck (quests npcs.toml `ahoy_oldman` 1_56_55_35_23). */
        val OLD_MAN = coords("1_56_55_35_23")
        /** Father Urhney's world spawn in Lumbridge Swamp (as F2pPlaythroughTest's Restless Ghost). */
        val URHNEY = coords("0_49_49_10_38")

        /** GhostsAhoyBook's chest coords (the scraps are keyed on them). */
        val OFFICE_CHEST = CoordGrid(3619, 3545, 1)
        val LOBSTER_CHEST = CoordGrid(3618, 3542, 0)
        /** The map holds the island chest on level 0. */
        val ISLAND_CHEST = CoordGrid(3606, 3564, 0)
        val ISLAND_CHEST_SIDE = CoordGrid(3606, 3563, 0)
        /** Between GhostsAhoyBook's DECK_SIDE (3605,3545,1) and ROCKS_SIDE (3605,3548,0). */
        val GANGPLANK = CoordGrid(3605, 3547, 1)
        val ROCKS_SIDE = CoordGrid(3605, 3548, 0)
        val ISLAND_LANDING = CoordGrid(3791, 3558, 0)
        /** The island captain's spawn (quests npcs.toml `ahoy_ghost_captain_2` 0_59_55_15_39). */
        val ISLAND_CAPTAIN = coords("0_59_55_15_39")
        /** GhostsAhoyBook.DOCK_LANDING, where the way back puts you. */
        val DOCK_LANDING = CoordGrid(3703, 3487, 0)
        val BOOK_SPOT = CoordGrid(3803, 3529, 0)
        /** GhostsAhoyRobes.TOMB_DOOR, the temple's upstairs door. */
        val TOMB_DOOR = CoordGrid(3656, 3514, 1)
    }
}
