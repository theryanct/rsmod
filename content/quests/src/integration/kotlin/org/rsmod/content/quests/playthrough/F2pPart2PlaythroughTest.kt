package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.doricsquest.DoricsQuest
import org.rsmod.content.quests.doricsquest.DoricsQuest.Companion.DORICS_QUEST
import org.rsmod.content.quests.dragonslayer.DragonSlayer
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * More F2P quests played from scratch, in the order a new player meets them (Doric's Quest, Dragon
 * Slayer I, Below Ice Mountain, Romeo & Juliet, Demon Slayer): one step per OSRS Wiki Quick guide
 * step. Npc coords are the world spawns (`npcs.toml`); option labels are the menus the quest's
 * transcript shows. Each quest also closes one conversation mid-chat and re-talks (no lost items,
 * no stall).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class F2pPart2PlaythroughTest {
    @Test
    fun GameTestState.`dorics quest playthrough`() =
        runPlaythrough(
            playthrough(DORICS_QUEST, DoricsQuest::class) {
                val doric = coords("0_46_53_8_60")
                // Interruption: close the first chat right after the opening menu. Nothing starts.
                talkAndClose(
                    "doric",
                    closeAfter = 2,
                    at = doric,
                    options = listOf("I wanted to use your anvils."),
                )
                expectState(0)
                // Quick guide: talk to Doric north of Falador and agree to fetch the materials.
                // He hands over a bronze pickaxe ("Take this pickaxe with you").
                talk(
                    "doric",
                    options =
                        listOf(
                            "I wanted to use your anvils.",
                            "Yes.",
                            "Certainly, I'll be right back!",
                        ),
                )
                expectState(DoricsQuest.STARTED)
                expectCarrying("bronze_pickaxe")
                // Empty-handed: he repeats the list, the quest stays where it is.
                talk("doric", options = listOf("Where can I find those?"))
                expectState(DoricsQuest.STARTED)
                expectCarrying("bronze_pickaxe")
                // Quick guide: 6 clay, 4 copper ore, 2 iron ore (un-noted), then hand them in.
                give("clay", 6)
                give("copper_ore", 4)
                give("iron_ore", 2)
                talk("doric")
                expectComplete()
                expectNotCarrying("clay")
                expectNotCarrying("copper_ore")
                expectNotCarrying("iron_ore")
                expectCarrying("coins", 180)
            }
        )

    /** Dragon Slayer I, the Quick guide end to end. */
    @Test
    fun GameTestState.`dragon slayer playthrough`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER, *DS1_SCRIPTS) {
                // Beginning 1: the Guildmaster in the Champions' Guild.
                talk(
                    "guildmaster",
                    at = GUILDMASTER,
                    options = listOf("Can I have a quest?", "Yes."),
                )
                expectState(DragonSlayer.TO_OZIACH)
                // Interruption: close Oziach's chat after his first question. Nothing changes.
                talkAndClose(
                    "oziach",
                    closeAfter = 3,
                    at = OZIACH,
                    options = listOf("Can you sell me a rune platebody?"),
                )
                expectState(DragonSlayer.TO_OZIACH)
                // Beginning 2: Oziach in Edgeville sets the task.
                talk(
                    "oziach",
                    options =
                        listOf(
                            "Can you sell me a rune platebody?",
                            "The Guildmaster of the Champions' Guild told me.",
                            "I thought you were going to give me a quest.",
                            "A dragon, that sounds like fun.",
                        ),
                )
                expectState(DragonSlayer.TASK)
                // Beginning 3: back to the Guildmaster. Ask about all three map pieces (Melzar's
                // gives the maze key), the ship and the dragon's breath, then leave.
                talk("guildmaster", options = GUILDMASTER_BRIEFING)
                expectState(DragonSlayer.EXPLAINED)
                expectCarrying("melzarkey")
                shieldThroughBoat()
                voyageToOziach()
            }
        )

    /**
     * Dragon Slayer I from the Guildmaster's briefing on (state 3, all five topics asked): the
     * shield, the map pieces, the boat and Ned. Runs the later steps even while the full route
     * stops earlier.
     */
    @Test
    fun GameTestState.`dragon slayer from the map pieces`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER, *DS1_SCRIPTS) {
                // The briefing (see the full route): its topics set these varbits and the state.
                forceState(DragonSlayer.EXPLAINED)
                for (topic in listOf("melzar", "oracle", "wormbrain", "ship", "shield")) {
                    setVarbit("dragonslayer_instructions_$topic", 1)
                }
                give("melzarkey")
                shieldThroughBoat()
                voyageToOziach()
            }
        )

    /** Dragon Slayer I from the beach on Crandor (state 8): Elvarg and the hand-in. */
    @Test
    fun GameTestState.`dragon slayer from crandor`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER, *DS1_SCRIPTS) {
                // Where the voyage cutscene ends (see the full route).
                forceState(DragonSlayer.WRECKED)
                elvargToOziach()
            }
        )

    private companion object {
        val DS1_SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                DragonSlayer::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )

        val GUILDMASTER = coords("0_49_52_55_32")
        val OZIACH = coords("0_47_54_62_61")
        val DUKE = coords("1_50_50_10_24")
        val ORACLE = coords("0_47_54_3_45")
        val WORMBRAIN = coords("0_47_49_6_53")
        val KLARENSE = coords("0_47_50_38_4")
        val NED = coords("0_48_50_27_59")
        val NED_ON_SHIP = coords("1_47_50_37_7")
        val ELVARG = coords("0_44_150_36_37")

        /* Loc tiles (cache map). */
        val MELZAR_DOOR = CoordGrid(2941, 3248, 0)
        val GREEN_DOOR = CoordGrid(2936, 9655, 0)
        val MAZE_CHEST = CoordGrid(2935, 9657, 0)
        val MAGIC_DOOR = CoordGrid(3050, 9839, 0)
        val ORACLE_CHEST = CoordGrid(3057, 9841, 0)
        val GANGPLANK = CoordGrid(3047, 3205, 1)
        val DECK_LADDER = CoordGrid(3049, 3208, 1)
        val SHIP_HOLE = CoordGrid(3047, 9639, 1)

        val GUILDMASTER_BRIEFING =
            listOf(
                "I talked to Oziach...",
                "Where can I find a map to Crandor?",
                "Where is Melzar's map piece?",
                "Where is Thalzar's map piece?",
                "Where is Lozar's map piece?",
                "What kind of ship do I need?",
                "How can I protect myself from the dragon's breath?",
                "Okay, I'll get going!",
            )

        /** Dragon Slayer I from the briefing (state 3) to Ned hired (state 7). */
        fun PlaythroughBuilder.shieldThroughBoat() {
            // Beginning 4: Duke Horacio hands over the anti-dragon shield.
            talk(
                "duke_of_lumbridge",
                at = DUKE,
                options =
                    listOf(
                        "I seek a shield that will protect me from dragonbreath.",
                        "Elvarg, the dragon of Crandor island!",
                        "Yes",
                        "So, are you going to give me the shield or not?",
                    ),
            )
            expectState(DragonSlayer.EXPLAINED)
            expectCarrying("antidragonbreathshield")
            // Thalzar's piece: the Oracle's riddle, the four items on the magic door, the chest.
            talk(
                "oracle",
                at = ORACLE,
                options = listOf("I seek a piece of the map to the island of Crandor."),
            )
            for (item in listOf("silk", "lobster_pot", "bowl_unfired", "wizards_mind_bomb")) {
                give(item)
                useOnLoc(item, "dragon_slayer_qip_magic_door", near = MAGIC_DOOR, radius = 2)
                expectNotCarrying(item)
            }
            locOp("dragon_slayer_qip_magic_door", "Open", near = MAGIC_DOOR, radius = 2)
            locOp(
                "oraclechestshut",
                "Open",
                near = ORACLE_CHEST,
                radius = 2,
                expectDialogue = true,
            )
            expectCarrying("mappart2")
            // Melzar's piece: the maze door (maze key), the green door (the lesser demon's key,
            // which the door eats), the chest. The maze fights drop their keys on the floor.
            locOp("melzardoor", "Open", near = MELZAR_DOOR, radius = 2)
            expectCarrying("melzarkey")
            give("greenkey")
            locOp("greendoor", "Open", near = GREEN_DOOR, radius = 2)
            expectNotCarrying("greenkey")
            locOp("funchestshut", "Open", near = MAZE_CHEST, radius = 2, expectDialogue = true)
            expectCarrying("mappart1")
            // Lozar's piece: pay Wormbrain in the Port Sarim jail 10,000 coins.
            give("coins", 10000)
            talk(
                "wormbrain",
                at = WORMBRAIN,
                options =
                    listOf(
                        "I believe you've got a piece of map that I need.",
                        "I suppose I could pay you for the map piece...",
                        "Alright then, 10,000 it is.",
                    ),
            )
            expectCarrying("mappart3")
            expectNotCarrying("coins")
            // Combine the three pieces.
            useOnHeld("mappart1", "mappart2", expectDialogue = true)
            expectCarrying("dragonmap")
            expectNotCarrying("mappart1")
            expectNotCarrying("mappart2")
            expectNotCarrying("mappart3")
            // Obtaining a boat: Klarense sells the Lady Lumbridge for 2,000 coins.
            give("coins", 2000)
            talk(
                "klarense",
                at = KLARENSE,
                options = listOf("I'd like to buy her.", "Yep, sounds good."),
            )
            expectNotCarrying("coins")
            // Board, climb down and patch the hole with three planks (30 steel nails each).
            locOp("dragonshipgangplank_on", "Cross", near = GANGPLANK, radius = 3)
            locOp("dragonshipladdertop", "Climb-down", near = DECK_LADDER, radius = 3)
            give("hammer")
            repeat(3) {
                give("woodplank")
                give("nails", 30)
                locOp(
                    "dragonslayer_shiphole",
                    "Repair",
                    near = SHIP_HOLE,
                    radius = 3,
                    expectDialogue = true,
                )
                expectNotCarrying("woodplank")
                expectNotCarrying("nails")
            }
            expectVarbit("dragonslayer_ship_fullyfixed", 1)
            // Ned in Draynor Village takes the map and agrees to captain her.
            talk(
                "ned",
                at = NED,
                options = listOf("You're a sailor? Could you take me to Crandor?"),
            )
            expectState(DragonSlayer.NED_HIRED)
            expectNotCarrying("dragonmap")
            expectCarrying("antidragonbreathshield")
        }

        /** Captain Ned on the ship (state 7) through the voyage to the hand-in. */
        fun PlaythroughBuilder.voyageToOziach() {
            // The fight 1: board the repaired ship and tell Captain Ned to sail (the voyage
            // cutscene ends on Crandor's beach).
            talk("dragonslayer_ned_on_ship", at = NED_ON_SHIP, options = listOf("Yes, let's go!"))
            expectState(DragonSlayer.WRECKED)
            elvargToOziach()
        }

        /** Elvarg (state 8) to the hand-in at Oziach. */
        fun PlaythroughBuilder.elvargToOziach() {
            // The fight 2: kill Elvarg; her head goes straight into the inventory.
            kill("elvarg", at = ELVARG)
            expectState(DragonSlayer.ELVARG_DEAD)
            expectCarrying("dragon_slayer_qip_elvargs_head")
            // Finishing up: Oziach in Edgeville.
            talk("oziach", at = OZIACH)
            expectComplete()
        }
    }
}
