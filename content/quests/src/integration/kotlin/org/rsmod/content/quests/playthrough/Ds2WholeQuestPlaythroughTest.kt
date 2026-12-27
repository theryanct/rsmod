package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2FossilMap
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse.Companion.EADGARS_RUSE
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.plaguecity.PlagueCity.Companion.PLAGUE_CITY
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.ALEC
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_LAIR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.DALLAS_MUSA
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.JARDRIC_CAMP
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.TRAPDOOR
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.requirements
import org.rsmod.content.quests.playthrough.Ds2Chapters.BOAT_KIT
import org.rsmod.content.quests.playthrough.Ds2Chapters.alecStarts
import org.rsmod.content.quests.playthrough.Ds2Chapters.dallasAtMusa
import org.rsmod.content.quests.playthrough.Ds2Chapters.houseOnTheHill
import org.rsmod.content.quests.playthrough.Ds2Chapters.jardricAtCamp
import org.rsmod.content.quests.playthrough.Ds2Chapters.lairToLab
import org.rsmod.content.quests.playthrough.Ds2Chapters.lithkrenDoors
import org.rsmod.content.quests.playthrough.Ds2Chapters.rowboatToLithkren
import org.rsmod.content.quests.playthrough.Ds2Chapters.spawnAndMural
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.CAMELOT_AIR
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.CAMELOT_LANDING
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.SEERS_BANK
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.SEERS_BOOTH
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.SEERS_BOOTH_RADIUS
import org.rsmod.content.quests.playthrough.Ds2GrandShipPlaythroughTest.Companion.TELEPORT_TICKS
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT
import org.rsmod.map.CoordGrid

/**
 * Dragon Slayer II played from its start, one chapter after another, in strict mode: every step walked to with the
 * engine's route finder, the travel between chapters a player's own (boats, a digsite pendant, a spell; no move by
 * the test), and only what a player brings: the supplies below, carried from the start or banked, and what the quest
 * itself hands over. The chapter tests in [DragonSlayerIIPlaythroughTest] play the same steps ([Ds2Chapters]) from a
 * stage set by hand, for quick fault finding; this one is the quest the strict report plays.
 *
 * The account: every quest Dragon Slayer II asks for and every quest those ask for (their own start checks), complete;
 * the other skills at the quest's requirement; the combat stats at the end-game set its fights were reviewed on.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2WholeQuestPlaythroughTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    @AfterEach
    fun resetMap() {
        Ds2FossilMap.testLayout = null
        DragonSlayerII.Ds2Release.open = false
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`dragon slayer ii from the start`() {
        PlaythroughMode.strict = true
        // No teleport the player wasn't given: the walker grants none, every teleport is cast from carried runes.
        PlaythroughMode.walkTeleports = false
        val started = System.nanoTime()
        var world: GameTestScope? = null
        val mapLocs = realMapLocs()
        val bank = KitBank(BANK_STOCK, cacheTypes.invs[invs.bank]) { checkNotNull(world) }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *DragonSlayerIIPlaythroughTest.SCRIPTS) {
                combat = true
                strictStart = ALEC.translate(0, -1)
                account()
                brought()
                with(bank) { stockBank() }

                // Chapter 1: Alec, then Dallas at Musa Point (the boat from Port Sarim), then in Elvarg's lair (the
                // Karamja volcano and the hidden wall), the laboratory and the Spawn.
                alecStarts()
                ifButton("magic_spellbook:falador_teleport")
                idle(TELEPORT_TICKS)
                expectNear(FALADOR_LANDING, radius = 2)
                standAt(DALLAS_MUSA.translate(0, -1))
                dallasAtMusa()
                locOp(HIDDEN_WALL, "Open", near = WALL, radius = 1, from = WALL_SOUTH)
                expectNear(WALL, radius = 0)
                standAt(DALLAS_LAIR.translate(0, -1))
                lairToLab(staged = false)
                spawnAndMural(staged = false)

                // Chapter 2: the digsite pendant to Fossil Island (the House on the Hill's upper floor), down its trapdoor
                // to Dallas in the basement.
                toFossilIsland(DIGSITE_PENDANT)
                locOp("fossil_dkl_trapdoor_open", "Climb-down", near = TRAPDOOR)
                expectLevel(0)
                houseOnTheHill({ checkNotNull(world) }, mapLocs)

                // Chapter 3: the rowboat's materials come from the bank (the map's pieces leave no room for them on the
                // way): Camelot's teleport, Seers' booth, the pendant back to the island, a walk to Jardric's camp.
                ifButton("magic_spellbook:camelot_teleport")
                idle(TELEPORT_TICKS)
                expectNear(CAMELOT_LANDING, radius = 1)
                standAt(SEERS_BANK)
                with(bank) {
                    visit(
                        SEERS_BOOTH,
                        SEERS_BANK,
                        "the rowboat's materials",
                        radius = SEERS_BOOTH_RADIUS,
                        // In pack order, then worn. The teleport's runes are still carried: no cast takes runes while
                        // infinite runes are on (MagicRuneManager.attemptCast, the default).
                        carried = CARRIED_AT_SEERS,
                        take = BOAT_KIT + CARRIED_AT_SEERS.filter { it.first !in LEFT_AT_SEERS },
                        leave = LEFT_AT_SEERS,
                    )
                }
                toFossilIsland(PENDANT_AFTER_ONE)
                standAt(JARDRIC_CAMP.translate(0, -1))
                jardricAtCamp()
                rowboatToLithkren(staged = false)
                lithkrenDoors()

                runReadings(started)
            }
        ) {
            world = this
        }
    }

    internal companion object {
        /** The quests Dragon Slayer II's own requirements ask for, by their start checks (and their specs' requirements). */
        val PREREQUISITES =
            listOf(
                // Legends' Quest
                FAMILY_CREST, HEROES_QUEST, SHILO_VILLAGE, UNDERGROUND_PASS, WATERFALL_QUEST,
                // Heroes' Quest
                SHIELD_OF_ARRAV, LOST_CITY, MERLINS_CRYSTAL, DRAGON_SLAYER,
                // Shilo Village, Jungle Potion; Underground Pass, Biohazard
                JUNGLE_POTION, DRUIDIC_RITUAL, BIOHAZARD, PLAGUE_CITY,
                // Lunar Diplomacy and Dream Mentor; Eadgar's Ruse, Troll Stronghold
                FREMENNIK_TRIALS, RUNE_MYSTERIES, EADGARS_RUSE, TROLL_STRONGHOLD, DEATH_PLATEAU,
                // Animal Magnetism, Ghosts Ahoy
                ERNEST, PRIEST_IN_PERIL, RESTLESS_GHOST,
                // Bone Voyage; Client of Kourend; Icthlarin's Little Helper
                DIG_SITE, X_MARKS_THE_SPOT, GERTRUDES_CAT,
            )

        /** The account at the start: the whole requirement tree complete, the requirement skills, end-game combat. */
        fun PlaythroughBuilder.account() {
            for (quest in PREREQUISITES) completeOtherQuest(quest)
            requirements()
            setCombatStats(CombatStats.END_GAME)
        }

        /**
         * What the player brings to the start, bought or banked beforehand (each "granted" line is in the report): the
         * boat's fare to Karamja, a pickaxe for the lair's blockage, a digsite pendant for Fossil Island (Bone Voyage's
         * destination), the runes for Falador's teleport (towards Port Sarim) and Camelot's (to the bank), a weapon for the
         * Spawn (worn).
         */
        fun PlaythroughBuilder.brought() {
            give("bronze_pickaxe")
            give("coins", SARIM_FARE)
            give(DIGSITE_PENDANT)
            for ((rune, count) in RUNES) give(rune, count)
            give("dragon_scimitar")
            wear("dragon_scimitar")
        }

        /**
         * Fossil Island by the digsite pendant's Rub ([pendant]: its charges now): it lands on the House on the Hill's
         * upper floor (jewellery.tsv), Bone Voyage done.
         */
        fun PlaythroughBuilder.toFossilIsland(pendant: String) {
            heldOp(pendant, "Rub", options = listOf("Fossil Island"))
            expectNear(FOSSIL_PENDANT, radius = PENDANT_RADIUS)
        }

        /** The run's time and the heap so far, for the time limit and the 4096 MB heap. */
        fun PlaythroughBuilder.runReadings(started: Long) {
            server("the run's time and heap") { _ ->
                val rt = Runtime.getRuntime()
                val usedMb = (rt.totalMemory() - rt.freeMemory()) / MB
                println("DS2-WHOLE readings: ${(System.nanoTime() - started) / 1_000_000} ms, heap used $usedMb MB of ${rt.maxMemory() / MB} MB")
            }
        }

        /** The Port Sarim seamen's fare (PiratesTreasure's FARE). */
        const val SARIM_FARE = 30
        const val DIGSITE_PENDANT = "necklace_of_digsite_5"
        const val PENDANT_AFTER_ONE = "necklace_of_digsite_4"

        /**
         * Falador's teleport (1 law, 3 air, 1 water) and Camelot's (1 law, 5 air), StrictTransports' costs. No cast takes
         * runes while infinite runes are on (MagicRuneManager.attemptCast, the default), so these stay carried.
         */
        val RUNES = listOf("lawrune" to 2, "airrune" to 3 + CAMELOT_AIR, "waterrune" to 1)
        val FALADOR_LANDING = CoordGrid(2964, 3378, 0)

        /** The bank, stocked once: the rowboat's materials, each with one spare that stays. */
        val BANK_STOCK = BOAT_KIT.map { (obj, count) -> obj to count + 1 }

        /**
         * What the player carries into Seers' bank after chapter 2, in pack order and then worn: the fare is paid, the
         * notes took its slot, the pendant has one Rub less.
         */
        val CARRIED_AT_SEERS =
            listOf(
                "bronze_pickaxe" to 1,
                "ds2_crandor_notes" to 1,
                PENDANT_AFTER_ONE to 1,
                *RUNES.toTypedArray(),
                "dragon_scimitar" to 1,
            )

        /** Left in the bank: the pickaxe and the scimitar have done their part. */
        val LEFT_AT_SEERS = listOf("bronze_pickaxe", "dragon_scimitar")
        const val MB = 1024L * 1024L

        /** The digsite pendant's Fossil Island tile (jewellery.tsv) and its landing spread (telejumpNear). */
        val FOSSIL_PENDANT = CoordGrid(3763, 3869, 1)
        const val PENDANT_RADIUS = 2

        /** DS1's wall between the Karamja volcano dungeon and Crandor's: on the south edge of its tile, Karamja south. */
        const val HIDDEN_WALL = "dragonsecretdoor"
        val WALL = CoordGrid(2836, 9600, 0)
        val WALL_SOUTH = CoordGrid(2836, 9599, 0)
    }
}
