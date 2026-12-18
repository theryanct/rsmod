package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.shadesofmortton.MorttonPyres
import org.rsmod.content.quests.shadesofmortton.MorttonTemple
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton
import org.rsmod.content.quests.shadesofmortton.ShadesOfMortton.Companion.SHADES_OF_MORTTON
import org.rsmod.plugin.scripts.PluginScript

/**
 * Shades of Mort'ton, one step per OSRS Wiki Quick guide step, 0 to complete in one test, in these
 * segments:
 * - the start (shelf, smashed table, diary);
 * - Serum 207 to Ulsquire's temple talk;
 * - the first temple repair and Ulsquire's olive oil;
 * - repairing the temple to 100%, lighting the altar and sacred oil (wall decay steered);
 * - the pyre to the end.
 *
 * Razmire and Ulsquire spawn afflicted (`*_afflicted`); a Serum 207 dose turns them into the cured
 * type for a while. Not driven: the Loar Shade fights (their kill events are published; the
 * remains are given), Razmire's stores (shop interface; supplies are given) and collecting the
 * random pyre reward from the stand.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ShadesOfMorttonPlaythroughTest {
    /** 0 to complete: the segments below back to back, the start to burning a shade. */
    @Test
    fun GameTestState.`shades of mortton playthrough`() =
        runPlaythrough(
            playthrough(SHADES_OF_MORTTON, *SCRIPTS) {
                completeOtherQuest(PRIEST_IN_PERIL)
                // The ruined house in the south-west of Mort'ton: the shelf and the smashed table.
                locOp("shades_experimentshelf", "Search", near = HOUSE, expectDialogue = true)
                expectCarrying("serum_book")
                locOp("shades_experimenttable", "Search", near = HOUSE, expectDialogue = true)
                expectCarrying("unidentified_tarromin", 2)
                expectCarrying("unidentified_rogues_purse")
                heldOp("serum_book", "Read", options = listOf("Yes."), expectDialogue = true)
                expectState(ShadesOfMortton.READ)
                // Two Serum 207: tarromin potion (unf) + ashes, 15 Herblore.
                setLevel("herblore", 15)
                give("tarrominvial", 2)
                give("ashes", 2)
                useOnHeld("tarrominvial", "ashes")
                expectState(ShadesOfMortton.MADE_SERUM)
                expectCarrying("mort_serum3", 2)
                expectNotCarrying("tarrominvial")
                // A dose on Razmire in the general store; he asks for five Loar Shades.
                useOnNpc(
                    "mort_serum3",
                    "razmire_keelgan_afflicted",
                    at = RAZMIRE,
                    options =
                        listOf(
                            "What are all these shadowy creatures?",
                            "Yes, I'll dispatch those dark and evil creatures.",
                        ),
                )
                expectState(ShadesOfMortton.KILLS)
                expectCarrying("mort_serum2")
                // Five Loar Shades (kill events) and their remains (given).
                repeat(ShadesOfMortton.KILLS_NEEDED) { npcKilled("shade_level1", at = SHADE) }
                expectState(ShadesOfMortton.KILLS_DONE)
                give("shade_bones1", 5)
                // Back to Razmire with the remains: he takes two and opens his stores.
                talk("razmire_keelgan_afflicted", options = listOf("Ok, thanks."))
                expectState(ShadesOfMortton.GAVE_RAZMIRE)
                expectCarrying("shade_bones1", 3)
                // Serum on Ulsquire, east of the store: he takes a remains to study.
                useOnNpc("mort_serum3", "ulsquire_shauncy_afflicted", at = ULSQUIRE)
                expectState(ShadesOfMortton.SHOWED_ULSQUIRE)
                expectCarrying("shade_bones1", 2)
                // Ask him about the remains and the temple.
                talk(
                    "ulsquire_shauncy_afflicted",
                    options =
                        listOf(
                            "What did you find out about the remains?",
                            "What can you tell me about that temple?",
                            "Ok, thanks",
                        ),
                )
                expectState(ShadesOfMortton.TEMPLE)
                // One set of materials (a timber beam, a limestone brick, five swamp paste), bought
                // at Razmire's Builders Merchants (his op4; the cured Razmire still stands in the
                // store). Coins are a supply: the store's prices aren't under test.
                setLevel("crafting", 20)
                give("hammer")
                give("coins", 20_000)
                buyMaterials(sets = 1)
                locOp("templewall_base", "Repair|Reinforce", near = FIRST_WALL, radius = 0)
                expectState(ShadesOfMortton.REPAIRED)
                expectNotCarrying("timberbeam")
                // Ulsquire (cured again) hands over olive oil for the sacred flame.
                give("mort_serum3")
                useOnNpc(
                    "mort_serum3",
                    "ulsquire_shauncy_afflicted",
                    at = ULSQUIRE,
                    options = listOf("What should I do when the temple is built?", "Ok, thanks."),
                )
                expectCarrying("oliveoil3")
                expectState(ShadesOfMortton.REPAIRED)
                // The earlier segments' leftovers banked: the repairs need ~20 free slots.
                server("bank the leftovers") { p -> p.inv.fillNulls() }
                // The walls decay while the player is at the temple: every 30 ticks a random
                // standing piece (MorttonTemple.decayWalls, a player soft timer: a step roll) loses 2 of its 10 stages. Read as 0,
                // each decay hits the lowest-index standing piece and the repairs run from the
                // last piece to the first, so piece 0 is repaired last (the step reaching 100%).
                fillRandom(0)
                // The broken altar into the test world first (the map holds it, but the runner
                // only copies a loc in when a step targets it by its own name), so the temple's
                // altar changes (broken -> unlit -> lit) land on it.
                placeLoc("templefire_altar_nofire_broken", at = ALTAR)
                setLevel("crafting", 20)
                setLevel("firemaking", 5)
                give("hammer")
                give("tinderbox")
                give("oliveoil3")
                // About 70 repairs at 0.5% each (45 to build, the rest after decay): nine sets,
                // bought at Razmire's Builders Merchants.
                give("coins", 20_000)
                buyMaterials(sets = 9)
                // Each piece by any of its stage locs (the script swaps base -> _1 .. _10).
                fun stages(base: String) = (listOf("${base}_base") + (1..10).map { "${base}_$it" }).joinToString("|")
                val pieces = WALLS.map { stages("templewall") to it } +
                    CORNERS.map { stages("templewallcorner") to it }
                val (firstType, firstAt) = pieces.first()
                // A Repair carries on to full (10 stages, 4 a step). First pass, last piece to
                // first.
                for ((type, at) in pieces.reversed()) {
                    locOp(type, "Repair|Reinforce", near = at, radius = 0)
                }
                // Second pass: piece 0 takes every decay now (all stand), so it is topped up
                // after every two pieces and never falls to 0; it is repaired last.
                for ((n, piece) in pieces.drop(1).reversed().withIndex()) {
                    locOp(piece.first, "Repair|Reinforce", near = piece.second, radius = 0)
                    if (n % 2 == 1) locOp(firstType, "Repair|Reinforce", near = firstAt, radius = 0)
                }
                locOp(firstType, "Repair|Reinforce", near = firstAt, radius = 0)
                expectState(ShadesOfMortton.REPAIRED)
                useOnLoc("tinderbox", "templefire_altar_nofire", near = ALTAR, radius = 0)
                useOnLoc("oliveoil3", "templefire_altar", near = ALTAR, radius = 0)
                expectState(ShadesOfMortton.SACRED)
                expectCarrying("sacred_oil3")
                // The wall-decay pins the repairs didn't use must not steer the pyre's reward roll.
                clearPins()
                setLevel("firemaking", 5)
                give("sacred_oil4")
                give("logs")
                give("shade_bones1")
                give("tinderbox")
                // Sacred oil on a log: a pyre log.
                useOnHeld("sacred_oil4", "logs")
                expectState(ShadesOfMortton.PYRE_LOGS)
                expectCarrying("logs_pyre")
                expectNotCarrying("logs")
                // A funeral pyre west of the store: the pyre log, then the remains, then light it.
                useOnLoc("logs_pyre", "temple_pyre", near = PYRE)
                expectState(ShadesOfMortton.LOGS_ON_PYRE)
                expectNotCarrying("logs_pyre")
                useOnLoc("shade_bones1", "temple_pyre_logs", near = PYRE)
                expectState(ShadesOfMortton.REMAINS_ON_PYRE)
                expectNotCarrying("shade_bones1")
                useOnLoc("tinderbox", "temple_pyre_bones_logs", near = PYRE)
                expectState(ShadesOfMortton.BURNED)
                // Serum 208 on Ulsquire: he hears the spirit is at rest.
                give("mort_serum_perm3")
                useOnNpc("mort_serum_perm3", "ulsquire_shauncy_afflicted", at = ULSQUIRE)
                expectComplete()
                expectCarrying("mort_serum_perm2")
            }
        )

    /**
     * [sets] repair sets (a beam, a brick, five paste) from Razmire's Builders Merchants. His store
     * ops are on the cured type, and a dose of Serum 207 cures him only for CURE_TICKS: a slow run
     * (InterruptionTest's closes) outlasts the first cure, so a fresh dose comes first, as a player
     * whose cure wore off would. "Ok, thanks." leaves his store menu.
     */
    private fun PlaythroughBuilder.buyMaterials(sets: Int) {
        val store = "Trade-Builders-Store"
        give("mort_serum3")
        useOnNpc("mort_serum3", "razmire_keelgan_afflicted", at = RAZMIRE, options = listOf("Ok, thanks."))
        buyFrom("razmire_keelgan_afflicted", "timberbeam", sets, at = RAZMIRE, op = store)
        buyFrom("razmire_keelgan_afflicted", "limestonebrick", sets, at = RAZMIRE, op = store)
        buyFrom("razmire_keelgan_afflicted", "swamppaste", 5 * sets, at = RAZMIRE, op = store)
        expectCarrying("timberbeam", sets)
        expectCarrying("limestonebrick", sets)
        expectCarrying("swamppaste", 5 * sets)
    }

    private companion object {
        val SCRIPTS: Array<KClass<out PluginScript>> =
            // ShopScript: the store's buy button (Razmire's Builders Merchants materials).
            arrayOf(
                ShadesOfMortton::class,
                MorttonTemple::class,
                MorttonPyres::class,
                org.rsmod.api.shops.ShopScript::class,
            )

        /** Wiki "Smashed table (Mort'ton)" (3482,3278), in the start house. */
        val HOUSE = coords("0_54_51_26_14")
        val RAZMIRE = coords("0_54_51_33_32")
        val ULSQUIRE = coords("0_54_51_40_26")
        /** A Loar Shade world spawn. */
        val SHADE = coords("0_54_51_18_16")
        /** `MorttonTemple.ALTAR` (3506,3316) and its wall pieces. */
        val ALTAR = coords("0_54_51_50_52")
        val FIRST_WALL = coords("0_54_51_48_51")
        val WALLS =
            listOf(
                "0_54_51_48_51",
                "0_54_51_48_52",
                "0_54_51_48_53",
                "0_54_51_49_50",
                "0_54_51_49_54",
                "0_54_51_50_54",
                "0_54_51_51_50",
                "0_54_51_51_54",
                "0_54_51_52_51",
                "0_54_51_52_52",
                "0_54_51_52_53",
            ).map(::coords)
        val CORNERS =
            listOf("0_54_51_48_50", "0_54_51_48_54", "0_54_51_52_50", "0_54_51_52_54").map(::coords)
        /** Queued test-random zeros (the temple segment rolls nothing else; capacity 128). */
        /** Wiki "Funeral Pyre": the group around (3465,3282). */
        val PYRE = coords("0_54_51_9_18")
    }
}
